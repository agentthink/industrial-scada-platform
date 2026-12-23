package com.industrial.web.controller;

import com.industrial.alarm.AlarmQueryService;
import com.industrial.alarm.AlarmQueryService.AlarmEventDto;
import com.industrial.alarm.AlarmQueryService.AlarmStatRow;
import com.industrial.common.exception.PlatformException;
import com.industrial.common.model.TagValue;
import com.industrial.stats.maintenance.MaintenanceEvaluatorService;
import com.industrial.stats.maintenance.MaintenanceEvaluatorService.MaintenanceStatusDto;
import com.industrial.storage.history.HistoryQueryRepository;
import com.industrial.tag.InMemoryTagCache;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 实时数据、历史趋势、报警运维、累计器与维保寿命 REST 接口。
 */
@RestController
@RequestMapping("/api/v1")
public class OperationsController {
    private final InMemoryTagCache tagCache;
    private final HistoryQueryRepository historyQueryRepo;
    private final AlarmQueryService alarmQueryService;
    private final MaintenanceEvaluatorService maintenanceService;
    private final JdbcTemplate jdbc;

    public OperationsController(
        InMemoryTagCache tagCache,
        HistoryQueryRepository historyQueryRepo,
        AlarmQueryService alarmQueryService,
        MaintenanceEvaluatorService maintenanceService,
        JdbcTemplate jdbc
    ) {
        this.tagCache = tagCache;
        this.historyQueryRepo = historyQueryRepo;
        this.alarmQueryService = alarmQueryService;
        this.maintenanceService = maintenanceService;
        this.jdbc = jdbc;
    }

    public record ResetMaintenanceRequest(String actionType, String notes) {}

    @GetMapping("/tags/{tagId}/realtime")
    public TagValue getRealtime(@PathVariable String tagId) {
        return tagCache.get(tagId).orElse(null);
    }

    @GetMapping("/tags/{tagId}/history")
    public Object getHistory(
        @PathVariable UUID tagId,
        @RequestParam(required = false) Instant from,
        @RequestParam(required = false) Instant to,
        @RequestParam(required = false) Long bucketSeconds,
        @RequestParam(defaultValue = "2000") int limit
    ) {
        Instant end = to == null ? Instant.now() : to;
        Instant start = from == null ? end.minus(1, ChronoUnit.HOURS) : from;
        if (start.isAfter(end)) {
            throw new PlatformException("INVALID_TIME_RANGE", "'from' must not be after 'to'");
        }
        int safeLimit = Math.min(Math.max(1, limit), 10_000);
        if (bucketSeconds != null && bucketSeconds > 0) {
            return historyQueryRepo.queryBucketed(tagId, start, end, bucketSeconds);
        }
        return historyQueryRepo.queryRaw(tagId, start, end, safeLimit);
    }

    @GetMapping("/alarms/events")
    public List<AlarmEventDto> listAlarms(
        @RequestParam UUID projectId,
        @RequestParam(required = false) String status,
        @RequestParam(defaultValue = "200") int limit
    ) {
        int safeLimit = Math.min(Math.max(1, limit), 1000);
        return alarmQueryService.listEvents(projectId, status, safeLimit);
    }

    @PostMapping("/alarms/events/{eventId}/ack")
    public Map<String, String> ackAlarm(@PathVariable UUID eventId) {
        alarmQueryService.acknowledge(eventId, null);
        return Map.of("status", "ACK");
    }

    @GetMapping("/alarms/stats")
    public List<AlarmStatRow> alarmStats(
        @RequestParam UUID projectId,
        @RequestParam(required = false) Instant from,
        @RequestParam(required = false) Instant to
    ) {
        Instant end = to == null ? Instant.now() : to;
        Instant start = from == null ? end.minus(7, ChronoUnit.DAYS) : from;
        if (start.isAfter(end)) {
            throw new PlatformException("INVALID_TIME_RANGE", "'from' must not be after 'to'");
        }
        return alarmQueryService.statsByCategory(projectId, start, end);
    }

    @GetMapping("/projects/{projectId}/counters")
    public List<Map<String, Object>> listCounters(@PathVariable UUID projectId) {
        return jdbc.queryForList(
            """
            SELECT d.id, d.counter_code, d.counter_name, d.counter_type, d.unit,
                   COALESCE(s.accumulated_value, 0) AS accumulated_value,
                   s.last_update_time
            FROM counter_definition d
            LEFT JOIN counter_snapshot s ON d.id = s.counter_id
            WHERE d.project_id = ?
            ORDER BY d.counter_code
            """,
            projectId
        );
    }

    @GetMapping("/projects/{projectId}/maintenance/items")
    public List<MaintenanceStatusDto> listMaintenance(@PathVariable UUID projectId) {
        return maintenanceService.listStatuses(projectId);
    }

    @PostMapping("/projects/{projectId}/maintenance/items/{itemId}/reset")
    public Map<String, String> resetMaintenance(
        @PathVariable UUID projectId,
        @PathVariable UUID itemId,
        @RequestBody(required = false) ResetMaintenanceRequest req
    ) {
        String action = req == null ? "RESET" : req.actionType();
        String notes = req == null ? null : req.notes();
        maintenanceService.resetItem(projectId, itemId, action, null, notes);
        return Map.of("status", "RESET_OK");
    }
}
