package com.industrial.connection;

import com.industrial.common.model.QualityCode;
import com.industrial.driver.api.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 数据源独立连接管理器：维护每个 DataSource 的连接生命周期、状态机与指数退避+抖动重连。
 */
@Service
public class ConnectionManager {
    private static final Logger log = LoggerFactory.getLogger(ConnectionManager.class);
    private static final long BASE_BACKOFF_MS = 1_000L;
    private static final long MAX_BACKOFF_MS = 60_000L;

    private final DriverRegistry driverRegistry;
    private final Map<String, ManagedConnection> connections = new ConcurrentHashMap<>();

    public ConnectionManager(DriverRegistry driverRegistry) {
        this.driverRegistry = driverRegistry;
    }

    public void registerOrReload(String driverId, DriverConfig config) {
        IndustrialDriver driver = driverRegistry.createDriver(driverId);
        driver.initialize(config);
        ManagedConnection mc = new ManagedConnection(driver, config);
        connections.compute(config.dataSourceId(), (id, prev) -> {
            closeQuietly(prev, id);
            return mc;
        });
        synchronized (mc) {
            attemptConnect(mc);
        }
    }

    public void remove(String dataSourceId) {
        connections.computeIfPresent(dataSourceId, (id, prev) -> {
            closeQuietly(prev, id);
            return null;
        });
    }

    private void closeQuietly(ManagedConnection prev, String dataSourceId) {
        if (prev == null) {
            return;
        }
        synchronized (prev) {
            try {
                prev.driver.close();
            } catch (Exception e) {
                log.debug("Error closing driver for dataSource={}", dataSourceId, e);
            }
        }
    }

    public ReadBatchResult readBatch(String dataSourceId, List<ReadAddress> addresses) {
        ManagedConnection mc = connections.get(dataSourceId);
        if (mc == null) {
            return errorBatch(addresses, QualityCode.DISABLED, "DATASOURCE_NOT_ACTIVE", "DataSource is not registered");
        }

        synchronized (mc) {
            ConnectionState state = mc.driver.getConnectionState();
            if (state != ConnectionState.CONNECTED && state != ConnectionState.READING) {
                if (Instant.now().isBefore(mc.nextRetryAt)) {
                    return errorBatch(addresses, QualityCode.COMM_LOST, "BACKOFF", "Waiting for reconnect backoff");
                }
                ConnectionResult connRes = attemptConnect(mc);
                if (!connRes.success()) {
                    return errorBatch(addresses, QualityCode.COMM_LOST, connRes.errorCode(), connRes.errorMessage());
                }
            }

            ReadBatchResult result = mc.driver.readBatch(addresses);
            if (mc.driver.getConnectionState() == ConnectionState.DISCONNECTED) {
                scheduleBackoff(mc);
            }
            return result;
        }
    }

    public DriverDiagnostics getDiagnostics(String dataSourceId) {
        ManagedConnection mc = connections.get(dataSourceId);
        return mc == null ? DriverDiagnostics.empty() : mc.driver.diagnostics();
    }

    private ConnectionResult attemptConnect(ManagedConnection mc) {
        ConnectionResult res = mc.driver.connect();
        if (res.success()) {
            mc.reconnectAttempts.set(0);
            mc.nextRetryAt = Instant.EPOCH;
            log.info("Connected dataSource={}", mc.config.dataSourceId());
        } else {
            scheduleBackoff(mc);
        }
        return res;
    }

    private void scheduleBackoff(ManagedConnection mc) {
        int attempt = mc.reconnectAttempts.getAndIncrement();
        long expDelay = Math.min(MAX_BACKOFF_MS, BASE_BACKOFF_MS << Math.min(attempt, 6));
        long jitter = ThreadLocalRandom.current().nextLong(0, 500);
        mc.nextRetryAt = Instant.now().plusMillis(expDelay + jitter);
        log.debug("Scheduled reconnect backoff for dataSource={} in {}ms (attempt={})",
            mc.config.dataSourceId(), expDelay + jitter, attempt + 1);
    }

    private static ReadBatchResult errorBatch(
        List<ReadAddress> addresses,
        QualityCode quality,
        String code,
        String msg
    ) {
        Instant now = Instant.now();
        List<ReadItemResult> items = addresses.stream()
            .map(a -> new ReadItemResult(a.bindingId(), null, a.expectedType(), quality, null, code, msg))
            .toList();
        return new ReadBatchResult(now, items, Duration.ZERO);
    }

    private static final class ManagedConnection {
        final IndustrialDriver driver;
        final DriverConfig config;
        final AtomicInteger reconnectAttempts = new AtomicInteger(0);
        volatile Instant nextRetryAt = Instant.EPOCH;

        ManagedConnection(IndustrialDriver driver, DriverConfig config) {
            this.driver = driver;
            this.config = config;
        }
    }
}
