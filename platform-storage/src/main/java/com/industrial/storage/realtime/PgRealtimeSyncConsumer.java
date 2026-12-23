package com.industrial.storage.realtime;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.industrial.common.model.TagDataBatch;
import com.industrial.common.model.TagValue;
import com.industrial.pipeline.TagDataConsumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 每 10 秒将最新实时快照低频批量同步至 PostgreSQL tag_realtime 表。
 */
@Component
public class PgRealtimeSyncConsumer implements TagDataConsumer {
    private static final Logger log = LoggerFactory.getLogger(PgRealtimeSyncConsumer.class);

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;
    private final Map<String, TagValue> latestByTag = new ConcurrentHashMap<>();
    private final Set<String> dirtyTagIds = ConcurrentHashMap.newKeySet();

    public PgRealtimeSyncConsumer(JdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    @Override
    public String consumerName() {
        return "pg-realtime-sync";
    }

    @Override
    public void onTagData(TagDataBatch batch) {
        for (TagValue tv : batch.values()) {
            if (isValidUuid(tv.tagId())) {
                latestByTag.put(tv.tagId(), tv);
                dirtyTagIds.add(tv.tagId());
            }
        }
    }

    @Scheduled(fixedDelay = 10_000L)
    public void flushToPostgres() {
        if (dirtyTagIds.isEmpty()) {
            return;
        }
        List<String> flushedIds = new ArrayList<>();
        List<TagValue> snapshot = new ArrayList<>();
        for (String id : dirtyTagIds) {
            TagValue tv = latestByTag.get(id);
            if (tv != null) {
                flushedIds.add(id);
                snapshot.add(tv);
            } else {
                dirtyTagIds.remove(id);
            }
        }
        if (snapshot.isEmpty()) {
            return;
        }
        try {
            jdbc.batchUpdate(
                """
                INSERT INTO tag_realtime (tag_id, raw_value, engineering_value, value_type, quality, source_timestamp, received_timestamp, error_code, updated_at)
                VALUES (?, ?::jsonb, ?::jsonb, ?, ?, ?, ?, ?, now())
                ON CONFLICT (tag_id) DO UPDATE SET
                    raw_value = EXCLUDED.raw_value,
                    engineering_value = EXCLUDED.engineering_value,
                    value_type = EXCLUDED.value_type,
                    quality = EXCLUDED.quality,
                    source_timestamp = EXCLUDED.source_timestamp,
                    received_timestamp = EXCLUDED.received_timestamp,
                    error_code = EXCLUDED.error_code,
                    updated_at = now()
                """,
                snapshot,
                200,
                (ps, tv) -> {
                    ps.setObject(1, UUID.fromString(tv.tagId()));
                    ps.setString(2, toJson(tv.rawValue()));
                    ps.setString(3, toJson(tv.engineeringValue()));
                    ps.setString(4, tv.valueType().name());
                    ps.setString(5, tv.quality().name());
                    ps.setTimestamp(6, tv.sourceTimestamp() == null ? null : Timestamp.from(tv.sourceTimestamp()));
                    ps.setTimestamp(7, Timestamp.from(tv.receivedTimestamp()));
                    ps.setString(8, tv.errorCode());
                }
            );
            flushedIds.forEach(dirtyTagIds::remove);
        } catch (Exception e) {
            log.warn("PG tag_realtime periodic flush failed: {}", e.getMessage());
        }
    }

    private String toJson(Object val) {
        if (val == null) {
            return null;
        }
        if (val instanceof Number n && !Double.isFinite(n.doubleValue())) {
            return "null";
        }
        try {
            return objectMapper.writeValueAsString(val);
        } catch (Exception e) {
            return null;
        }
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
}
