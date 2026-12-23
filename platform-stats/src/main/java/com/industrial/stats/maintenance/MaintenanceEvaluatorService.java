package com.industrial.stats.maintenance;

import com.industrial.common.exception.PlatformException;
import com.industrial.common.model.TagValue;
import com.industrial.tag.InMemoryTagCache;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * 通用维保寿命追踪服务：绑定任意数值型 Tag、计算消耗比例与预警状态，支持维保复位与偏移留痕。
 */
@Service
public class MaintenanceEvaluatorService {
    private final JdbcTemplate jdbc;
    private final InMemoryTagCache tagCache;

    public record MaintenanceStatusDto(
        UUID id,
        String itemCode,
        String itemName,
        UUID metricTagId,
        String unit,
        double standardLimit,
        double baseOffset,
        double currentMetricValue,
        double consumedValue,
        double consumedPct,
        String healthStatus
    ) {}

    public MaintenanceEvaluatorService(JdbcTemplate jdbc, InMemoryTagCache tagCache) {
        this.jdbc = jdbc;
        this.tagCache = tagCache;
    }

    public List<MaintenanceStatusDto> listStatuses(UUID projectId) {
        return jdbc.query(
            "SELECT * FROM maintenance_item WHERE project_id = ? AND enabled = true ORDER BY item_code",
            (rs, i) -> {
                UUID id = rs.getObject("id", UUID.class);
                UUID metricTagId = rs.getObject("metric_tag_id", UUID.class);
                double standardLimit = rs.getDouble("standard_limit");
                double baseOffset = rs.getDouble("base_offset");
                double warnPct = rs.getBigDecimal("warning_pct").doubleValue();
                double alarmPct = rs.getBigDecimal("alarm_pct").doubleValue();

                double currentVal = tagCache.get(metricTagId.toString())
                    .map(TagValue::engineeringValue)
                    .filter(Number.class::isInstance)
                    .map(v -> ((Number) v).doubleValue())
                    .orElse(baseOffset);

                double consumed = Math.max(0.0, currentVal - baseOffset);
                double pct = standardLimit > 0 ? (consumed / standardLimit) : 0.0;
                String status = pct >= alarmPct ? "ALARM" : (pct >= warnPct ? "WARNING" : "NORMAL");

                return new MaintenanceStatusDto(
                    id,
                    rs.getString("item_code"),
                    rs.getString("item_name"),
                    metricTagId,
                    rs.getString("unit"),
                    standardLimit,
                    baseOffset,
                    currentVal,
                    consumed,
                    pct,
                    status
                );
            },
            projectId
        );
    }

    @Transactional
    public void resetItem(UUID projectId, UUID itemId, String actionType, UUID actorId, String notes) {
        UUID metricTagId = jdbc.query(
            "SELECT metric_tag_id FROM maintenance_item WHERE id = ? AND project_id = ?",
            (rs, i) -> rs.getObject("metric_tag_id", UUID.class),
            itemId, projectId
        ).stream().findFirst().orElseThrow(() ->
            new PlatformException("MAINT_ITEM_NOT_FOUND", "Maintenance item not found: " + itemId)
        );

        double currentVal = resolveCurrentMetricValue(metricTagId);

        jdbc.update("UPDATE maintenance_item SET base_offset = ?, updated_at = now() WHERE id = ?", currentVal, itemId);
        jdbc.update(
            """
            INSERT INTO maintenance_record (id, project_id, item_id, action_type, metric_value_before, base_offset_after, performed_by, notes)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            """,
            UUID.randomUUID(), projectId, itemId,
            actionType == null ? "RESET" : actionType.toUpperCase(),
            currentVal, currentVal, actorId, notes
        );
    }

    private double resolveCurrentMetricValue(UUID metricTagId) {
        Double fromCache = tagCache.get(metricTagId.toString())
            .map(TagValue::engineeringValue)
            .filter(Number.class::isInstance)
            .map(v -> ((Number) v).doubleValue())
            .orElse(null);
        if (fromCache != null) {
            return fromCache;
        }

        List<String> rtRows = jdbc.query(
            "SELECT engineering_value::text AS val FROM tag_realtime WHERE tag_id = ?",
            (rs, i) -> rs.getString("val"),
            metricTagId
        );
        if (!rtRows.isEmpty() && rtRows.get(0) != null) {
            try {
                return Double.parseDouble(rtRows.get(0).trim());
            } catch (NumberFormatException ignored) {
                // fall through to counter snapshot check
            }
        }

        List<Double> counterRows = jdbc.query(
            """
            SELECT s.accumulated_value
            FROM counter_definition d
            JOIN counter_snapshot s ON d.id = s.counter_id
            WHERE d.output_tag_id = ?
            LIMIT 1
            """,
            (rs, i) -> rs.getDouble("accumulated_value"),
            metricTagId
        );
        if (!counterRows.isEmpty()) {
            return counterRows.get(0);
        }

        throw new PlatformException(
            "MAINT_METRIC_UNAVAILABLE",
            "Current metric value unavailable for tag " + metricTagId + "; cannot reset maintenance baseline safely"
        );
    }
}
