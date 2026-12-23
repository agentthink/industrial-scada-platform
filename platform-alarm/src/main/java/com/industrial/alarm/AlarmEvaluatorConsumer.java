package com.industrial.alarm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.industrial.common.model.QualityCode;
import com.industrial.common.model.TagDataBatch;
import com.industrial.common.model.TagValue;
import com.industrial.pipeline.TagDataConsumer;
import jakarta.annotation.PostConstruct;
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
 * 通用阈值报警评估消费者：
 * - 仅在 QualityCode == GOOD 时评估阈值与回差死区；
 * - 支持自动触发、自动恢复并计算 duration_seconds，支持任意 category 与 dimensions jsonb 维度。
 */
@Component
public class AlarmEvaluatorConsumer implements TagDataConsumer {
    private static final Logger log = LoggerFactory.getLogger(AlarmEvaluatorConsumer.class);

    private record RuleDef(
        UUID id,
        UUID projectId,
        UUID tagId,
        String ruleCode,
        String ruleName,
        String category,
        String dimensionsJson,
        String severity,
        String type,
        double threshold,
        double deadband
    ) {}

    private record ActiveAlarm(UUID eventId, Instant occurredAt) {}

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;
    private volatile Map<String, List<RuleDef>> rulesByTagId = Map.of();
    private final Map<UUID, ActiveAlarm> activeByRule = new ConcurrentHashMap<>();

    private volatile boolean activeAlarmsLoaded = false;

    public AlarmEvaluatorConsumer(JdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    @PostConstruct
    public void init() {
        loadActiveAlarms();
        reloadRules();
    }

    private void loadActiveAlarms() {
        try {
            List<Map.Entry<UUID, ActiveAlarm>> rows = jdbc.query(
                """
                SELECT DISTINCT ON (rule_id) rule_id, id, occurred_at
                FROM alarm_event
                WHERE rule_id IS NOT NULL AND status IN ('ACTIVE', 'ACK') AND recovered_at IS NULL
                ORDER BY rule_id, occurred_at DESC
                """,
                (rs, i) -> Map.entry(
                    rs.getObject("rule_id", UUID.class),
                    new ActiveAlarm(rs.getObject("id", UUID.class), rs.getTimestamp("occurred_at").toInstant())
                )
            );
            for (Map.Entry<UUID, ActiveAlarm> e : rows) {
                activeByRule.putIfAbsent(e.getKey(), e.getValue());
            }
            activeAlarmsLoaded = true;
        } catch (Exception e) {
            log.warn("Failed to restore active alarms on startup: {}", e.getMessage());
        }
    }

    @Scheduled(fixedDelay = 30_000L)
    public void reloadRules() {
        if (!activeAlarmsLoaded) {
            loadActiveAlarms();
        }
        try {
            List<RuleDef> list = jdbc.query(
                "SELECT id, project_id, tag_id, rule_code, rule_name, category, dimensions::text, condition_config::text, severity FROM alarm_rule WHERE enabled = true",
                (rs, i) -> {
                    String condJson = rs.getString("condition_config");
                    JsonNode node = parseJson(condJson);
                    return new RuleDef(
                        rs.getObject("id", UUID.class),
                        rs.getObject("project_id", UUID.class),
                        rs.getObject("tag_id", UUID.class),
                        rs.getString("rule_code"),
                        rs.getString("rule_name"),
                        rs.getString("category"),
                        rs.getString("dimensions"),
                        rs.getString("severity"),
                        node.path("type").asText("HI").toUpperCase(),
                        node.path("threshold").asDouble(0.0),
                        node.path("deadband").asDouble(0.0)
                    );
                }
            );
            Map<String, List<RuleDef>> grouped = new HashMap<>();
            Set<UUID> activeRuleIds = new HashSet<>();
            for (RuleDef r : list) {
                grouped.computeIfAbsent(r.tagId().toString(), k -> new ArrayList<>()).add(r);
                activeRuleIds.add(r.id());
            }
            this.rulesByTagId = grouped;
            activeByRule.keySet().retainAll(activeRuleIds);
        } catch (Exception e) {
            log.warn("Failed to reload alarm rules: {}", e.getMessage());
        }
    }

    @Override
    public String consumerName() {
        return "alarm-evaluator";
    }

    @Override
    public void onTagData(TagDataBatch batch) {
        for (TagValue tv : batch.values()) {
            if (tv.quality() != QualityCode.GOOD || tv.engineeringValue() == null) {
                continue;
            }
            List<RuleDef> rules = rulesByTagId.get(tv.tagId());
            if (rules == null || rules.isEmpty()) {
                continue;
            }
            Double val = toDouble(tv.engineeringValue());
            if (val == null) {
                continue;
            }
            for (RuleDef rule : rules) {
                evaluateRule(rule, val, tv.receivedTimestamp());
            }
        }
    }

    private void evaluateRule(RuleDef rule, double value, Instant ts) {
        ActiveAlarm active = activeByRule.get(rule.id());
        if (active == null) {
            if (isViolated(rule, value)) {
                UUID eventId = UUID.randomUUID();
                String msg = String.format("%s triggered: value=%.4f, threshold=%.4f", rule.ruleName(), value, rule.threshold());
                String valueSnapshot = Double.isFinite(value) ? ("{\"value\":" + value + "}") : "{\"value\":null}";
                jdbc.update(
                    """
                    INSERT INTO alarm_event (id, project_id, rule_id, tag_id, event_type, category, dimensions, severity, message, value_snapshot, occurred_at, status)
                    VALUES (?, ?, ?, ?, 'THRESHOLD', ?, ?::jsonb, ?, ?, ?::jsonb, ?, 'ACTIVE')
                    """,
                    eventId, rule.projectId(), rule.id(), rule.tagId(),
                    rule.category(), rule.dimensionsJson() == null ? "{}" : rule.dimensionsJson(),
                    rule.severity(), msg, valueSnapshot, Timestamp.from(ts)
                );
                activeByRule.put(rule.id(), new ActiveAlarm(eventId, ts));
            }
        } else if (isRecovered(rule, value)) {
            int durationSec = (int) Math.max(0L, Duration.between(active.occurredAt(), ts).getSeconds());
            jdbc.update(
                "UPDATE alarm_event SET recovered_at = ?, duration_seconds = ?, status = 'RECOVERED' WHERE id = ?",
                Timestamp.from(ts), durationSec, active.eventId()
            );
            activeByRule.remove(rule.id());
        }
    }

    private static boolean isViolated(RuleDef r, double v) {
        return switch (r.type()) {
            case "HI", "HIHI" -> v > r.threshold();
            case "LO", "LOLO" -> v < r.threshold();
            case "EQ" -> Double.compare(v, r.threshold()) == 0;
            default -> false;
        };
    }

    private static boolean isRecovered(RuleDef r, double v) {
        return switch (r.type()) {
            case "HI", "HIHI" -> v <= (r.threshold() - r.deadband());
            case "LO", "LOLO" -> v >= (r.threshold() + r.deadband());
            case "EQ" -> Double.compare(v, r.threshold()) != 0;
            default -> true;
        };
    }

    private JsonNode parseJson(String json) {
        try {
            return objectMapper.readTree(json);
        } catch (Exception e) {
            return objectMapper.createObjectNode();
        }
    }

    private static Double toDouble(Object v) {
        if (v instanceof Boolean b) return b ? 1.0 : 0.0;
        if (v instanceof Number n) return n.doubleValue();
        return null;
    }
}
