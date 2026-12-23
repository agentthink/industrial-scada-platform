package com.industrial.collector;

import com.industrial.common.model.TagDataBatch;
import com.industrial.common.model.TagValue;
import com.industrial.common.model.ValueType;
import com.industrial.connection.ConnectionManager;
import com.industrial.driver.api.ReadAddress;
import com.industrial.driver.api.ReadBatchResult;
import com.industrial.driver.api.ReadItemResult;
import com.industrial.pipeline.TagDataPublisher;
import com.industrial.tag.InMemoryTagCache;
import com.industrial.tag.ValueConverter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import jakarta.annotation.PreDestroy;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 采集组调度器：使用有界线程池与单组防重入保护，保证慢设备或周期超限不会堆积任务。
 */
@Service
public class GroupScheduler {
    private static final Logger log = LoggerFactory.getLogger(GroupScheduler.class);

    public record ScheduledBinding(
        String bindingId,
        String tagId,
        String address,
        ValueType valueType,
        BigDecimal scale,
        BigDecimal offset
    ) {}

    public record GroupTaskConfig(
        String projectId,
        String dataSourceId,
        String groupId,
        int scanIntervalMs,
        int maxBatchSize,
        List<ScheduledBinding> bindings
    ) {}

    private final ConnectionManager connectionManager;
    private final InMemoryTagCache tagCache;
    private final TagDataPublisher publisher;
    private final ScheduledExecutorService scheduler;
    private final Map<String, ScheduledGroupHandle> activeGroups = new ConcurrentHashMap<>();

    public GroupScheduler(
        ConnectionManager connectionManager,
        InMemoryTagCache tagCache,
        TagDataPublisher publisher,
        @Value("${platform.collector.core-pool-size:8}") int poolSize
    ) {
        this.connectionManager = connectionManager;
        this.tagCache = tagCache;
        this.publisher = publisher;
        this.scheduler = Executors.newScheduledThreadPool(Math.max(2, poolSize));
    }

    public synchronized void scheduleOrReplace(GroupTaskConfig config) {
        stopGroup(config.groupId());
        if (config.bindings() == null || config.bindings().isEmpty()) {
            return;
        }
        ScheduledGroupHandle handle = new ScheduledGroupHandle(config);
        activeGroups.put(config.groupId(), handle);
        handle.future = scheduler.scheduleAtFixedRate(
            () -> executeCycle(handle),
            0,
            Math.max(50, config.scanIntervalMs()),
            TimeUnit.MILLISECONDS
        );
        log.info("Scheduled group={} dataSource={} interval={}ms bindings={}",
            config.groupId(), config.dataSourceId(), config.scanIntervalMs(), config.bindings().size());
    }

    public synchronized void stopGroup(String groupId) {
        ScheduledGroupHandle prev = activeGroups.remove(groupId);
        if (prev != null && prev.future != null) {
            prev.future.cancel(false);
        }
    }

    public long getCycleOverruns(String groupId) {
        ScheduledGroupHandle handle = activeGroups.get(groupId);
        return handle == null ? 0L : handle.overruns.get();
    }

    private void executeCycle(ScheduledGroupHandle handle) {
        if (!handle.running.compareAndSet(false, true)) {
            handle.overruns.incrementAndGet();
            log.warn("Group cycle overrun skipped: group={}", handle.config.groupId());
            return;
        }
        try {
            GroupTaskConfig cfg = handle.config;
            int batchSize = Math.max(1, cfg.maxBatchSize());
            List<ScheduledBinding> all = cfg.bindings();

            for (int start = 0; start < all.size(); start += batchSize) {
                List<ScheduledBinding> slice = all.subList(start, Math.min(start + batchSize, all.size()));
                List<ReadAddress> readAddresses = slice.stream()
                    .map(b -> new ReadAddress(b.bindingId(), b.address(), b.valueType(), Map.of()))
                    .toList();

                ReadBatchResult batchResult = connectionManager.readBatch(cfg.dataSourceId(), readAddresses);
                Map<String, ReadItemResult> byBinding = new HashMap<>(batchResult.items().size());
                for (ReadItemResult item : batchResult.items()) {
                    byBinding.put(item.bindingId(), item);
                }

                List<TagValue> tagValues = new ArrayList<>(slice.size());
                for (ScheduledBinding b : slice) {
                    ReadItemResult item = byBinding.get(b.bindingId());
                    if (item != null) {
                        TagValue tv = ValueConverter.convert(
                            b.tagId(), cfg.dataSourceId(), b.valueType(), b.scale(), b.offset(),
                            item, batchResult.receivedTimestamp()
                        );
                        tagCache.put(tv);
                        tagValues.add(tv);
                    }
                }

                if (!tagValues.isEmpty()) {
                    publisher.publish(new TagDataBatch(
                        cfg.projectId(),
                        cfg.dataSourceId(),
                        cfg.groupId(),
                        batchResult.receivedTimestamp(),
                        tagValues
                    ));
                }
            }
        } catch (Exception e) {
            log.error("Unexpected error in collector cycle for group={}", handle.config.groupId(), e);
        } finally {
            handle.running.set(false);
        }
    }

    @PreDestroy
    public void shutdown() {
        scheduler.shutdownNow();
    }

    private static final class ScheduledGroupHandle {
        final GroupTaskConfig config;
        final AtomicBoolean running = new AtomicBoolean(false);
        final AtomicLong overruns = new AtomicLong(0);
        volatile ScheduledFuture<?> future;

        ScheduledGroupHandle(GroupTaskConfig config) {
            this.config = config;
        }
    }
}
