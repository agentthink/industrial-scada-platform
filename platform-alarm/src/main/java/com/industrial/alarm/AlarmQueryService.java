package com.industrial.alarm;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 报警查询、人工确认与多维统计服务。
 */
@Service
public class AlarmQueryService {
    private final JdbcTemplate jdbc;

    public record AlarmEventDto(
        UUID id,
        UUID projectId,
        UUID ruleId,
        UUID tagId,
        String category,
        String dimensionsJson,
        String severity,
        String message,
        String status,
        Instant occurredAt,
        Instant recoveredAt,
        Integer durationSeconds,
        Instant acknowledgedAt
    ) {}

    public record AlarmStatRow(
        String category,
        String severity,
        long eventCount,
        Double avgDurationSeconds
    ) {}

    public AlarmQueryService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<AlarmEventDto> listEvents(UUID projectId, String status, int limit) {
        int safeLimit = Math.min(Math.max(1, limit), 1000);
        if (status != null && !status.isBlank()) {
            return jdbc.query(
                "SELECT * FROM alarm_event WHERE project_id = ? AND status = ? ORDER BY occurred_at DESC LIMIT ?",
                (rs, i) -> mapRow(rs),
                projectId, status.toUpperCase(), safeLimit
            );
        }
        return jdbc.query(
            "SELECT * FROM alarm_event WHERE project_id = ? ORDER BY occurred_at DESC LIMIT ?",
            (rs, i) -> mapRow(rs),
            projectId, safeLimit
        );
    }

    public void acknowledge(UUID eventId, UUID actorId) {
        jdbc.update(
            "UPDATE alarm_event SET acknowledged_at = now(), acknowledged_by = ?, status = CASE WHEN status = 'ACTIVE' THEN 'ACK' ELSE status END WHERE id = ?",
            actorId, eventId
        );
    }

    public List<AlarmStatRow> statsByCategory(UUID projectId, Instant from, Instant to) {
        return jdbc.query(
            """
            SELECT COALESCE(category, 'UNCATEGORIZED') AS cat,
                   severity,
                   COUNT(*) AS cnt,
                   AVG(duration_seconds) AS avg_dur
            FROM alarm_event
            WHERE project_id = ? AND occurred_at >= ? AND occurred_at <= ?
            GROUP BY COALESCE(category, 'UNCATEGORIZED'), severity
            ORDER BY cnt DESC
            """,
            (rs, i) -> new AlarmStatRow(
                rs.getString("cat"),
                rs.getString("severity"),
                rs.getLong("cnt"),
                rs.getObject("avg_dur") == null ? null : rs.getDouble("avg_dur")
            ),
            projectId, Timestamp.from(from), Timestamp.from(to)
        );
    }

    private static AlarmEventDto mapRow(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new AlarmEventDto(
            rs.getObject("id", UUID.class),
            rs.getObject("project_id", UUID.class),
            rs.getObject("rule_id", UUID.class),
            rs.getObject("tag_id", UUID.class),
            rs.getString("category"),
            rs.getString("dimensions"),
            rs.getString("severity"),
            rs.getString("message"),
            rs.getString("status"),
            rs.getTimestamp("occurred_at").toInstant(),
            toInstant(rs.getTimestamp("recovered_at")),
            rs.getObject("duration_seconds") == null ? null : rs.getInt("duration_seconds"),
            toInstant(rs.getTimestamp("acknowledged_at"))
        );
    }

    private static Instant toInstant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }
}
