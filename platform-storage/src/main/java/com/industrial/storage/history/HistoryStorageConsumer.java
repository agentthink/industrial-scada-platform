package com.industrial.storage.history;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.industrial.common.model.QualityCode;
import com.industrial.common.model.TagDataBatch;
import com.industrial.common.model.TagValue;
import com.industrial.common.model.ValueType;
import com.industrial.pipeline.TagDataConsumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 历史数据存储消费者：
 * 采用混合存储策略（质量码/布尔/字符串变化必存；数值型变化超死区存；超过最大静默心跳时间补存一条）
 * 并批量写入物理化 numeric_value 列的 TimescaleDB 超表。
 */
@Component
public class HistoryStorageConsumer implements TagDataConsumer {
    private static final Logger log = LoggerFactory.getLogger(HistoryStorageConsumer.class);

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;
    private final long heartbeatSeconds;
    private final int batchSize;
    private final double defaultDeadband;
    private final Map<String, LastStored> lastStoredMap = new ConcurrentHashMap<>();

    public HistoryStorageConsumer(
        JdbcTemplate jdbc,
        ObjectMapper objectMapper,
        @Value("${platform.history.heartbeat-seconds:60}") long heartbeatSeconds,
        @Value("${platform.history.batch-size:500}") int batchSize,
        @Value("${platform.history.default-deadband:0.0}") double defaultDeadband
    ) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
        this.heartbeatSeconds = heartbeatSeconds;
        this.batchSize = Math.max(50, batchSize);
        this.defaultDeadband = defaultDeadband;
    }

    @Override
    public String consumerName() {
        return "history-storage";
    }

    @Override
    public void onTagData(TagDataBatch batch) {
        List<TagValue> toPersist = new ArrayList<>();
        Map<String, LastStored> batchLatest = new HashMap<>();
        for (TagValue tv : batch.values()) {
            if (!isValidUuid(tv.tagId())) {
                log.debug("Skipping history persistence for non-UUID tagId={}", tv.tagId());
                continue;
            }
            LastStored prev = batchLatest.getOrDefault(tv.tagId(), lastStoredMap.get(tv.tagId()));
            if (shouldPersist(tv, prev)) {
                toPersist.add(tv);
                batchLatest.put(tv.tagId(), new LastStored(tv.engineeringValue(), tv.quality(), tv.receivedTimestamp()));
            }
        }
        if (toPersist.isEmpty()) {
            return;
        }
        try {
            jdbc.batchUpdate(
                """
                INSERT INTO tag_history (tag_id, received_timestamp, source_timestamp, numeric_value, text_value, extra_value, value_type, quality)
                VALUES (?, ?, ?, ?, ?, ?::jsonb, ?, ?)
                ON CONFLICT (tag_id, received_timestamp) DO NOTHING
                """,
                toPersist,
                batchSize,
                (ps, tv) -> {
                    ps.setObject(1, UUID.fromString(tv.tagId()));
                    ps.setTimestamp(2, Timestamp.from(tv.receivedTimestamp()));
                    ps.setTimestamp(3, tv.sourceTimestamp() == null ? null : Timestamp.from(tv.sourceTimestamp()));
                    Double num = extractNumeric(tv);
                    if (num != null) {
                        ps.setDouble(4, num);
                    } else {
                        ps.setNull(4, java.sql.Types.DOUBLE);
                    }
                    ps.setString(5, extractText(tv));
                    ps.setString(6, extractExtraJson(tv));
                    ps.setString(7, tv.valueType().name());
                    ps.setString(8, tv.quality().name());
                }
            );
            for (TagValue tv : toPersist) {
                lastStoredMap.put(tv.tagId(), new LastStored(tv.engineeringValue(), tv.quality(), tv.receivedTimestamp()));
            }
        } catch (Exception e) {
            log.error("Batch insert into tag_history failed (count={}): {}", toPersist.size(), e.getMessage());
        }
    }

    private boolean shouldPersist(TagValue tv, LastStored prev) {
        if (prev == null) {
            return true;
        }
        if (prev.quality() != tv.quality()) {
            return true;
        }
        Instant now = tv.receivedTimestamp();
        if (Duration.between(prev.timestamp(), now).getSeconds() >= heartbeatSeconds) {
            return true;
        }
        Object curVal = tv.engineeringValue();
        Object oldVal = prev.value();
        if (curVal == null || oldVal == null) {
            return !Objects.equals(curVal, oldVal);
        }
        if (curVal instanceof Number n1 && oldVal instanceof Number n2 && tv.valueType() != ValueType.BOOLEAN) {
            double d1 = n1.doubleValue();
            double d2 = n2.doubleValue();
            if (!Double.isFinite(d1) || !Double.isFinite(d2)) {
                return Double.compare(d1, d2) != 0;
            }
            return Math.abs(d1 - d2) > defaultDeadband;
        }
        return !Objects.equals(curVal, oldVal);
    }

    private static boolean isValidUuid(String raw) {
        if (raw == null || raw.isBlank()) {
            return false;
        }
        try {
            UUID.fromString(raw);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static Double extractNumeric(TagValue tv) {
        if (tv.quality() != QualityCode.GOOD || tv.engineeringValue() == null) {
            return null;
        }
        Object v = tv.engineeringValue();
        if (v instanceof Boolean b) {
            return b ? 1.0 : 0.0;
        }
        if (v instanceof Number n) {
            return n.doubleValue();
        }
        return null;
    }

    private static String extractText(TagValue tv) {
        if (tv.valueType() == ValueType.STRING && tv.engineeringValue() != null) {
            return tv.engineeringValue().toString();
        }
        return null;
    }

    private String extractExtraJson(TagValue tv) {
        if (tv.valueType() == ValueType.JSON && tv.engineeringValue() != null) {
            try {
                return objectMapper.writeValueAsString(tv.engineeringValue());
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    private record LastStored(Object value, QualityCode quality, Instant timestamp) {}
}
