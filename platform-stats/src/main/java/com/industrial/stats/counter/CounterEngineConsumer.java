package com.industrial.stats.counter;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.industrial.common.model.QualityCode;
import com.industrial.common.model.TagDataBatch;
import com.industrial.common.model.TagValue;
import com.industrial.common.model.ValueType;
import com.industrial.pipeline.TagDataConsumer;
import com.industrial.tag.InMemoryTagCache;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 行业无关的通用累计器引擎：
 * - DURATION_WHILE：条件满足时累计时长（秒）；
 * - EDGE_COUNT：条件从 false->true 跳变时计数 +1；
 * - DELTA_SUM：条件满足时累加源 Tag 的正向增量。
 * 内存实时更新，每 10 秒刷盘至 counter_snapshot，服务重启自动恢复。
 */
@Component
public class CounterEngineConsumer implements TagDataConsumer {
    private static final Logger log = LoggerFactory.getLogger(CounterEngineConsumer.class);

    public enum CounterType { DURATION_WHILE, EDGE_COUNT, DELTA_SUM }

    private record CounterDef(
        UUID id,
        UUID projectId,
        UUID outputTagId,
        String counterCode,
        String counterName,
        CounterType type,
        String conditionTagId,
        String operator,
        double expectedValue,
        UUID sourceTagId
    ) {}

    private static final class CounterRuntime {
        final CounterDef def;
        double accumulatedValue;
        boolean lastConditionMet;
        Double lastSourceValue;
        Instant lastUpdateTime;
        boolean dirty;
        long version;

        CounterRuntime(CounterDef def, double val, boolean lastMet, Double lastSrc, Instant lastTime) {
            this.def = def;
            this.accumulatedValue = val;
            this.lastConditionMet = lastMet;
            this.lastSourceValue = lastSrc;
            this.lastUpdateTime = lastTime;
        }
    }

    private final JdbcTemplate jdbc;
    private final InMemoryTagCache tagCache;
    private final ObjectMapper objectMapper;
    private final Map<UUID, CounterRuntime> runtimes = new ConcurrentHashMap<>();
    private volatile Map<String, List<CounterRuntime>> byTriggerTag = Map.of();

    public CounterEngineConsumer(JdbcTemplate jdbc, InMemoryTagCache tagCache, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.tagCache = tagCache;
        this.objectMapper = objectMapper;
    }

    @PostConstruct
    public void initAndRestore() {
        try {
            List<CounterRuntime> loaded = jdbc.query(
                """
                SELECT d.id, d.project_id, d.output_tag_id, d.counter_code, d.counter_name, d.counter_type,
                       d.condition_config::text, d.source_tag_id,
                       COALESCE(s.accumulated_value, 0) AS acc,
                       COALESCE(s.last_condition_met, false) AS last_met,
                       s.last_source_value,
                       COALESCE(s.last_update_time, now()) AS last_ts
                FROM counter_definition d
                LEFT JOIN counter_snapshot s ON d.id = s.counter_id
                WHERE d.enabled = true
                """,
                (rs, i) -> {
                    JsonNode cond = parseJson(rs.getString("condition_config"));
                    CounterDef def = new CounterDef(
                        rs.getObject("id", UUID.class),
                        rs.getObject("project_id", UUID.class),
                        rs.getObject("output_tag_id", UUID.class),
                        rs.getString("counter_code"),
                        rs.getString("counter_name"),
                        CounterType.valueOf(rs.getString("counter_type")),
                        cond.path("tagId").asText(""),
                        cond.path("operator").asText("EQ").toUpperCase(),
                        cond.path("value").asDouble(1.0),
                        rs.getObject("source_tag_id", UUID.class)
                    );
                    Double lastSrc = rs.getObject("last_source_value") == null ? null : rs.getDouble("last_source_value");
                    return new CounterRuntime(
                        def,
                        rs.getDouble("acc"),
                        rs.getBoolean("last_met"),
                        lastSrc,
                        rs.getTimestamp("last_ts").toInstant()
                    );
                }
            );
            Map<String, List<CounterRuntime>> index = new HashMap<>();
            for (CounterRuntime rt : loaded) {
                runtimes.put(rt.def.id(), rt);
                if (!rt.def.conditionTagId().isEmpty()) {
                    index.computeIfAbsent(rt.def.conditionTagId(), k -> new ArrayList<>()).add(rt);
                }
            }
            this.byTriggerTag = index;
            log.info("Loaded {} counter definitions", loaded.size());
        } catch (Exception e) {
            log.warn("Failed to restore counters on startup: {}", e.getMessage());
        }
    }

    @Override
    public String consumerName() {
        return "counter-engine";
    }

    private record SnapshotRow(
        CounterRuntime runtime,
        UUID counterId,
        double accumulatedValue,
        boolean lastConditionMet,
        Double lastSourceValue,
        Instant lastUpdateTime,
        long version
    ) {}

    @Override
    public void onTagData(TagDataBatch batch) {
        if (byTriggerTag.isEmpty()) {
            return;
        }
        Map<String, TagValue> batchByTagId = new HashMap<>(batch.values().size());
        for (TagValue tv : batch.values()) {
            batchByTagId.put(tv.tagId(), tv);
        }
        for (TagValue tv : batch.values()) {
            if (tv.quality() != QualityCode.GOOD || tv.engineeringValue() == null) {
                continue;
            }
            List<CounterRuntime> list = byTriggerTag.get(tv.tagId());
            if (list == null) {
                continue;
            }
            for (CounterRuntime rt : list) {
                updateCounter(rt, tv, batchByTagId);
            }
        }
    }

    private void updateCounter(CounterRuntime rt, TagValue tv, Map<String, TagValue> batchByTagId) {
        synchronized (rt) {
            Instant now = tv.receivedTimestamp();
            boolean met = evaluateCondition(rt.def, tv.engineeringValue());

            switch (rt.def.type()) {
                case DURATION_WHILE -> {
                    if (met && rt.lastConditionMet && now.isAfter(rt.lastUpdateTime)) {
                        double sec = Duration.between(rt.lastUpdateTime, now).toMillis() / 1000.0;
                        // 防止服务长时间停机恢复后的单次异常大跨度累加（上限 60 秒）
                        if (sec <= 60.0) {
                            rt.accumulatedValue += sec;
                        }
                    }
                }
                case EDGE_COUNT -> {
                    if (met && !rt.lastConditionMet) {
                        rt.accumulatedValue += 1.0;
                    }
                }
                case DELTA_SUM -> {
                    if (rt.def.sourceTagId() != null) {
                        String srcKey = rt.def.sourceTagId().toString();
                        Optional<TagValue> src = Optional.ofNullable(batchByTagId.get(srcKey))
                            .or(() -> tagCache.get(srcKey));
                        if (src.isPresent() && src.get().isGood() && src.get().engineeringValue() instanceof Number n) {
                            double cur = n.doubleValue();
                            if (met && rt.lastSourceValue != null && cur > rt.lastSourceValue) {
                                rt.accumulatedValue += (cur - rt.lastSourceValue);
                            }
                            rt.lastSourceValue = cur;
                        }
                    }
                }
            }

            rt.lastConditionMet = met;
            rt.lastUpdateTime = now;
            rt.version++;
            rt.dirty = true;

            if (rt.def.outputTagId() != null) {
                tagCache.put(new TagValue(
                    rt.def.outputTagId().toString(),
                    rt.accumulatedValue,
                    rt.accumulatedValue,
                    ValueType.FLOAT64,
                    QualityCode.GOOD,
                    now,
                    now,
                    "counter-engine",
                    null
                ));
            }
        }
    }

    @Scheduled(fixedDelay = 10_000L)
    @PreDestroy
    public void flushSnapshots() {
        List<SnapshotRow> snapshots = new ArrayList<>();
        for (CounterRuntime rt : runtimes.values()) {
            synchronized (rt) {
                if (rt.dirty) {
                    snapshots.add(new SnapshotRow(
                        rt,
                        rt.def.id(),
                        rt.accumulatedValue,
                        rt.lastConditionMet,
                        rt.lastSourceValue,
                        rt.lastUpdateTime,
                        rt.version
                    ));
                }
            }
        }
        if (snapshots.isEmpty()) {
            return;
        }
        try {
            jdbc.batchUpdate(
                """
                INSERT INTO counter_snapshot (counter_id, accumulated_value, last_condition_met, last_source_value, last_update_time, updated_at)
                VALUES (?, ?, ?, ?, ?, now())
                ON CONFLICT (counter_id) DO UPDATE SET
                    accumulated_value = EXCLUDED.accumulated_value,
                    last_condition_met = EXCLUDED.last_condition_met,
                    last_source_value = EXCLUDED.last_source_value,
                    last_update_time = EXCLUDED.last_update_time,
                    updated_at = now()
                """,
                snapshots,
                100,
                (ps, row) -> {
                    ps.setObject(1, row.counterId());
                    ps.setDouble(2, row.accumulatedValue());
                    ps.setBoolean(3, row.lastConditionMet());
                    if (row.lastSourceValue() != null) {
                        ps.setDouble(4, row.lastSourceValue());
                    } else {
                        ps.setNull(4, java.sql.Types.DOUBLE);
                    }
                    ps.setTimestamp(5, Timestamp.from(row.lastUpdateTime()));
                }
            );
            for (SnapshotRow row : snapshots) {
                synchronized (row.runtime()) {
                    if (row.runtime().version == row.version()) {
                        row.runtime().dirty = false;
                    }
                }
            }
        } catch (Exception e) {
            log.warn("Failed to flush counter snapshots: {}", e.getMessage());
        }
    }

    private static boolean evaluateCondition(CounterDef def, Object val) {
        double num;
        if (val instanceof Boolean b) {
            num = b ? 1.0 : 0.0;
        } else if (val instanceof Number n) {
            num = n.doubleValue();
            if (!Double.isFinite(num)) {
                return false;
            }
        } else {
            return false;
        }
        return switch (def.operator()) {
            case "EQ" -> Double.compare(num, def.expectedValue()) == 0;
            case "NEQ" -> Double.compare(num, def.expectedValue()) != 0;
            case "GT" -> num > def.expectedValue();
            case "GTE" -> num >= def.expectedValue();
            case "LT" -> num < def.expectedValue();
            default -> false;
        };
    }

    private JsonNode parseJson(String json) {
        try {
            return objectMapper.readTree(json);
        } catch (Exception e) {
            return objectMapper.createObjectNode();
        }
    }
}
