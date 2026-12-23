package com.industrial.driver.s7;

import com.industrial.common.model.QualityCode;
import com.industrial.common.model.ValueType;
import com.industrial.driver.api.*;
import org.apache.plc4x.java.api.PlcConnection;
import org.apache.plc4x.java.api.PlcDriverManager;
import org.apache.plc4x.java.api.messages.PlcReadRequest;
import org.apache.plc4x.java.api.messages.PlcReadResponse;
import org.apache.plc4x.java.api.types.PlcResponseCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 西门子 S7 协议驱动实现（每个 DataSource 独立实例）。
 */
public class SiemensS7Driver implements IndustrialDriver {
    private static final Logger log = LoggerFactory.getLogger(SiemensS7Driver.class);

    public static final String DRIVER_ID = "siemens-s7";
    private static final DriverDescriptor DESCRIPTOR = new DriverDescriptor(
        DRIVER_ID,
        "Siemens S7 Driver",
        "0.1.0",
        Set.of("S7"),
        Set.of(ValueType.BOOLEAN, ValueType.INT16, ValueType.INT32, ValueType.FLOAT32, ValueType.FLOAT64, ValueType.STRING),
        true,
        false,
        false
    );

    private DriverConfig config;
    private volatile ConnectionState state = ConnectionState.IDLE;
    private volatile PlcConnection connection;
    private volatile Instant lastSuccessTime;
    private final AtomicLong totalReads = new AtomicLong();
    private final AtomicLong failedReads = new AtomicLong();

    @Override
    public DriverDescriptor descriptor() {
        return DESCRIPTOR;
    }

    @Override
    public void initialize(DriverConfig config) {
        this.config = Objects.requireNonNull(config, "DriverConfig must not be null");
        this.state = ConnectionState.IDLE;
    }

    @Override
    public synchronized ConnectionResult connect() {
        if (config == null) {
            return ConnectionResult.failure("NOT_INITIALIZED", "Driver not initialized");
        }
        disconnect();
        this.state = ConnectionState.CONNECTING;
        try {
            Map<String, Object> props = config.connectionProperties() != null ? config.connectionProperties() : Map.of();
            String host = String.valueOf(props.getOrDefault("host", "127.0.0.1"));
            int rack = Integer.parseInt(String.valueOf(props.getOrDefault("rack", 0)));
            int slot = Integer.parseInt(String.valueOf(props.getOrDefault("slot", 1)));
            String url = String.format("s7://%s?remote-rack=%d&remote-slot=%d", host, rack, slot);

            this.connection = PlcDriverManager.getDefault().getConnectionManager().getConnection(url);
            if (!connection.isConnected()) {
                connection.connect();
            }
            this.state = ConnectionState.CONNECTED;
            return ConnectionResult.ok();
        } catch (Exception e) {
            if (this.connection != null) {
                try {
                    this.connection.close();
                } catch (Exception ignored) {
                    // ignore close failure on failed connect
                }
                this.connection = null;
            }
            this.state = ConnectionState.DISCONNECTED;
            log.warn("S7 connect failed for dataSource={}: {}", config.dataSourceId(), e.getMessage());
            return ConnectionResult.failure("S7_CONNECT_FAILED", e.getMessage());
        }
    }

    @Override
    public ConnectionState getConnectionState() {
        return state;
    }

    @Override
    public synchronized ReadBatchResult readBatch(List<ReadAddress> addresses) {
        Instant started = Instant.now();
        totalReads.incrementAndGet();

        if (connection == null || !connection.isConnected()) {
            state = ConnectionState.DISCONNECTED;
            failedReads.incrementAndGet();
            List<ReadItemResult> items = addresses.stream()
                .map(a -> new ReadItemResult(a.bindingId(), null, a.expectedType(), QualityCode.COMM_LOST, null, "COMM_LOST", "S7 connection is not open"))
                .toList();
            return new ReadBatchResult(Instant.now(), items, Duration.between(started, Instant.now()));
        }

        state = ConnectionState.READING;
        Map<String, ReadAddress> validTags = new LinkedHashMap<>();
        Map<String, ReadItemResult> preErrors = new HashMap<>();

        for (ReadAddress addr : addresses) {
            try {
                S7AddressParser.toPlc4xTag(addr.address(), addr.expectedType());
                validTags.put(addr.bindingId(), addr);
            } catch (Exception e) {
                preErrors.put(addr.bindingId(), new ReadItemResult(
                    addr.bindingId(), null, addr.expectedType(), QualityCode.BAD, null, "INVALID_ADDRESS", e.getMessage()
                ));
            }
        }

        List<ReadItemResult> results = new ArrayList<>(addresses.size());
        PlcReadResponse response = null;
        String batchErrorCode = null;
        String batchErrorMsg = null;

        if (!validTags.isEmpty()) {
            try {
                PlcReadRequest.Builder builder = connection.readRequestBuilder();
                for (ReadAddress addr : validTags.values()) {
                    builder.addTagAddress(addr.bindingId(), S7AddressParser.toPlc4xTag(addr.address(), addr.expectedType()));
                }
                long timeoutMs = config.readTimeout() != null ? config.readTimeout().toMillis() : 3000L;
                response = builder.build().execute().get(timeoutMs, TimeUnit.MILLISECONDS);
                lastSuccessTime = Instant.now();
                state = ConnectionState.CONNECTED;
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                failedReads.incrementAndGet();
                state = ConnectionState.DISCONNECTED;
                batchErrorCode = "INTERRUPTED";
                batchErrorMsg = "S7 read interrupted";
            } catch (java.util.concurrent.TimeoutException te) {
                failedReads.incrementAndGet();
                state = ConnectionState.CONNECTED;
                batchErrorCode = "READ_TIMEOUT";
                batchErrorMsg = "S7 read timed out";
            } catch (Exception e) {
                failedReads.incrementAndGet();
                state = ConnectionState.DISCONNECTED;
                batchErrorCode = "COMM_LOST";
                batchErrorMsg = e.getMessage();
            }
        } else {
            state = ConnectionState.CONNECTED;
        }

        for (ReadAddress addr : addresses) {
            if (preErrors.containsKey(addr.bindingId())) {
                results.add(preErrors.get(addr.bindingId()));
                continue;
            }
            if (response == null) {
                QualityCode q = "READ_TIMEOUT".equals(batchErrorCode) ? QualityCode.TIMEOUT : QualityCode.COMM_LOST;
                results.add(new ReadItemResult(addr.bindingId(), null, addr.expectedType(), q, null, batchErrorCode, batchErrorMsg));
                continue;
            }
            PlcResponseCode code = response.getResponseCode(addr.bindingId());
            if (code == PlcResponseCode.OK) {
                results.add(new ReadItemResult(addr.bindingId(), response.getObject(addr.bindingId()), addr.expectedType(), QualityCode.GOOD, null, null, null));
            } else {
                String codeName = code == null ? "NULL_RESPONSE" : code.name();
                results.add(new ReadItemResult(
                    addr.bindingId(), null, addr.expectedType(), QualityCode.BAD, null,
                    "PLC_" + codeName, "S7 item read failed: " + codeName
                ));
            }
        }

        Instant finished = Instant.now();
        return new ReadBatchResult(finished, results, Duration.between(started, finished));
    }

    @Override
    public DriverDiagnostics diagnostics() {
        return new DriverDiagnostics(state, lastSuccessTime, totalReads.get(), failedReads.get(), Map.of("driver", DRIVER_ID));
    }

    @Override
    public synchronized void disconnect() {
        if (connection != null) {
            try {
                connection.close();
            } catch (Exception ignored) {
            } finally {
                connection = null;
            }
        }
        state = ConnectionState.IDLE;
    }
}
