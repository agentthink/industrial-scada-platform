package com.industrial.ai.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.industrial.ai.model.AiModels.ChartPointDto;
import com.industrial.ai.model.AiModels.ChartSeriesDto;
import com.industrial.ai.model.AiModels.ReferencedTagDto;
import com.industrial.alarm.AlarmQueryService;
import com.industrial.alarm.AlarmQueryService.AlarmEventDto;
import com.industrial.common.model.QualityCode;
import com.industrial.common.model.TagValue;
import com.industrial.management.model.ManagementModels.AssetNodeDto;
import com.industrial.management.model.ManagementModels.TagDefinitionDto;
import com.industrial.management.service.ManagementService;
import com.industrial.storage.history.HistoryQueryRepository;
import com.industrial.storage.history.HistoryQueryRepository.AggregatedPoint;
import com.industrial.storage.history.HistoryQueryRepository.HistoryPoint;
import com.industrial.tag.InMemoryTagCache;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * 行业无关的只读平台分析工具集（单次请求作用域）。
 * 严禁任何写入 PLC、更改工程配置或操作报警状态的副作用方法。
 */
public class PlatformQueryTools {
    private static final int DEFAULT_TAG_SEARCH_LIMIT = 20;
    private static final int MAX_TAG_SEARCH_LIMIT = 30;
    private static final int MAX_REALTIME_BATCH = 20;
    private static final int MAX_HISTORY_TAGS = 6;
    private static final int MAX_CHART_POINTS_PER_SERIES = 120;
    private static final int DEFAULT_HISTORY_MINUTES = 60;
    private static final int MAX_HISTORY_MINUTES = 10_080;

    private final UUID projectId;
    private final ManagementService managementService;
    private final InMemoryTagCache tagCache;
    private final HistoryQueryRepository historyQueryRepo;
    private final AlarmQueryService alarmQueryService;
    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    private final Map<String, ReferencedTagDto> referencedTags = new LinkedHashMap<>();
    private final Map<String, ChartSeriesDto> chartSeries = new LinkedHashMap<>();

    private List<AssetNodeDto> cachedAssets;
    private List<TagDefinitionDto> cachedTags;
    private Map<UUID, String> cachedAssetPaths;

    public PlatformQueryTools(
        UUID projectId,
        ManagementService managementService,
        InMemoryTagCache tagCache,
        HistoryQueryRepository historyQueryRepo,
        AlarmQueryService alarmQueryService,
        JdbcTemplate jdbcTemplate,
        ObjectMapper objectMapper
    ) {
        this.projectId = Objects.requireNonNull(projectId, "projectId is required");
        this.managementService = managementService;
        this.tagCache = tagCache;
        this.historyQueryRepo = historyQueryRepo;
        this.alarmQueryService = alarmQueryService;
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    @Tool("List the asset hierarchy tree and tag count per asset node in the active industrial project.")
    public String listAssets() {
        List<AssetNodeDto> assets = getAssets();
        List<TagDefinitionDto> tags = getTags();
        Map<UUID, String> paths = getAssetPaths();

        Map<UUID, Long> tagCountByAsset = new HashMap<>();
        long unassignedCount = 0;
        for (TagDefinitionDto tag : tags) {
            if (tag.assetId() == null) {
                unassignedCount++;
            } else {
                tagCountByAsset.merge(tag.assetId(), 1L, Long::sum);
            }
        }

        List<Map<String, Object>> nodes = new ArrayList<>();
        for (AssetNodeDto asset : assets) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("assetCode", asset.assetCode());
            item.put("assetName", asset.assetName());
            item.put("assetType", asset.assetType());
            item.put("assetPath", paths.getOrDefault(asset.id(), asset.assetName()));
            item.put("tagCount", tagCountByAsset.getOrDefault(asset.id(), 0L));
            nodes.add(item);
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("assetCount", nodes.size());
        payload.put("totalTags", tags.size());
        payload.put("unassignedTags", unassignedCount);
        payload.put("assets", nodes);
        return toJson(payload);
    }

    @Tool("Search tags in the active project by keyword, asset path keyword, semantic tag, or value type, including latest live values and quality codes.")
    public String searchTags(
        @P(value = "Keyword matching tagCode, tagName, description, or assetPath", required = false) String keyword,
        @P(value = "Substring matching the asset path or asset name", required = false) String assetKeyword,
        @P(value = "Substring matching semantic tags JSON metadata", required = false) String semanticTag,
        @P(value = "Value type filter, e.g. FLOAT32, INT16, BOOLEAN, or ANALOG for all numeric tags", required = false) String valueType,
        @P(value = "Maximum results to return (default 20, max 30)", required = false) Integer limit
    ) {
        int safeLimit = limit == null ? DEFAULT_TAG_SEARCH_LIMIT : Math.min(Math.max(1, limit), MAX_TAG_SEARCH_LIMIT);
        List<TagDefinitionDto> tags = getTags();
        Map<UUID, String> paths = getAssetPaths();

        String kw = normalizeFilter(keyword);
        String assetKw = normalizeFilter(assetKeyword);
        String semKw = normalizeFilter(semanticTag);
        String typeKw = normalizeFilter(valueType);

        List<TagDefinitionDto> matched = new ArrayList<>();
        for (TagDefinitionDto tag : tags) {
            String assetPath = tag.assetId() == null ? "" : paths.getOrDefault(tag.assetId(), "");
            if (!matchesKeyword(tag, assetPath, kw)) {
                continue;
            }
            if (!assetKw.isEmpty() && !assetPath.toLowerCase(Locale.ROOT).contains(assetKw)) {
                continue;
            }
            if (!semKw.isEmpty() && !safeLower(tag.semanticTagsJson()).contains(semKw)) {
                continue;
            }
            if (!matchesValueType(tag.valueType(), typeKw)) {
                continue;
            }
            matched.add(tag);
        }

        List<TagDefinitionDto> slice = matched.stream().limit(safeLimit).toList();
        Map<UUID, SnapshotEntry> snapshots = loadSnapshots(slice);

        List<Map<String, Object>> rows = new ArrayList<>(slice.size());
        for (TagDefinitionDto tag : slice) {
            String assetPath = tag.assetId() == null ? "" : paths.getOrDefault(tag.assetId(), "");
            SnapshotEntry snap = snapshots.getOrDefault(tag.id(), SnapshotEntry.uninitialized());
            recordReferencedTag(tag, assetPath, snap);

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("tagId", tag.id().toString());
            row.put("tagCode", tag.tagCode());
            row.put("tagName", tag.tagName());
            row.put("assetPath", assetPath);
            row.put("valueType", tag.valueType());
            row.put("unit", tag.unit());
            row.put("semanticTags", tag.semanticTagsJson());
            row.put("currentValue", snap.value());
            row.put("quality", snap.quality());
            row.put("timestamp", snap.timestamp());
            rows.add(row);
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("totalMatched", matched.size());
        payload.put("returnedCount", rows.size());
        payload.put("tags", rows);
        return toJson(payload);
    }

    @Tool("Get latest live engineering values, units, quality codes, and timestamps for specified tagCodes or tagIds (up to 20).")
    public String getRealtimeValues(
        @P("List of tagCode or tagId strings to inspect") List<String> tagCodes
    ) {
        if (tagCodes == null || tagCodes.isEmpty()) {
            return toJson(Map.of("error", "tagCodes must not be empty", "tags", List.of()));
        }

        List<TagDefinitionDto> resolved = resolveTags(tagCodes, MAX_REALTIME_BATCH);
        Map<UUID, String> paths = getAssetPaths();
        Map<UUID, SnapshotEntry> snapshots = loadSnapshots(resolved);

        List<Map<String, Object>> items = new ArrayList<>();
        for (TagDefinitionDto tag : resolved) {
            String assetPath = tag.assetId() == null ? "" : paths.getOrDefault(tag.assetId(), "");
            SnapshotEntry snap = snapshots.getOrDefault(tag.id(), SnapshotEntry.uninitialized());
            recordReferencedTag(tag, assetPath, snap);

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("tagCode", tag.tagCode());
            item.put("tagName", tag.tagName());
            item.put("assetPath", assetPath);
            item.put("unit", tag.unit());
            item.put("value", snap.value());
            item.put("quality", snap.quality());
            item.put("timestamp", snap.timestamp());
            item.put("errorCode", snap.errorCode());
            items.add(item);
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("requestedCount", tagCodes.size());
        payload.put("resolvedCount", items.size());
        payload.put("tags", items);
        return toJson(payload);
    }

    @Tool("Query historical time-series statistics for up to 6 numeric tags over the past N minutes and populate chart curves for the UI.")
    public String queryTagHistory(
        @P("List of tagCode or tagId strings to query history for") List<String> tagCodes,
        @P(value = "Lookback window in minutes (default 60, max 10080)", required = false) Integer minutesBack
    ) {
        if (tagCodes == null || tagCodes.isEmpty()) {
            return toJson(Map.of("error", "tagCodes must not be empty", "series", List.of()));
        }

        int safeMinutes = minutesBack == null
            ? DEFAULT_HISTORY_MINUTES
            : Math.min(Math.max(1, minutesBack), MAX_HISTORY_MINUTES);
        Instant to = Instant.now();
        Instant from = to.minus(safeMinutes, ChronoUnit.MINUTES);

        List<TagDefinitionDto> resolved = resolveTags(tagCodes, MAX_HISTORY_TAGS);
        List<Map<String, Object>> summaries = new ArrayList<>();

        for (TagDefinitionDto tag : resolved) {
            List<ChartPointDto> points = fetchHistorySeries(tag.id(), from, to, safeMinutes);
            List<ChartPointDto> chartPoints = downsample(points, MAX_CHART_POINTS_PER_SERIES);

            if (!chartPoints.isEmpty()) {
                chartSeries.put(
                    tag.id().toString(),
                    new ChartSeriesDto(tag.id().toString(), tag.tagCode(), tag.tagName(), tag.unit(), chartPoints)
                );
            }

            summaries.add(buildHistorySummary(tag, chartPoints, safeMinutes));
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("minutesBack", safeMinutes);
        payload.put("from", from.toString());
        payload.put("to", to.toString());
        payload.put("series", summaries);
        return toJson(payload);
    }

    @Tool("List active or recent alarm events in the active project with resolved tag names and severity.")
    public String listAlarms(
        @P(value = "Optional status filter: ACTIVE, ACK, or CLEARED", required = false) String status,
        @P(value = "Maximum number of events (default 20, max 50)", required = false) Integer limit
    ) {
        int safeLimit = limit == null ? 20 : Math.min(Math.max(1, limit), 50);
        List<AlarmEventDto> events = alarmQueryService.listEvents(projectId, status, safeLimit);

        Map<UUID, TagDefinitionDto> tagById = new HashMap<>();
        for (TagDefinitionDto tag : getTags()) {
            tagById.put(tag.id(), tag);
        }

        List<Map<String, Object>> rows = new ArrayList<>(events.size());
        for (AlarmEventDto ev : events) {
            TagDefinitionDto tag = ev.tagId() == null ? null : tagById.get(ev.tagId());
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("eventId", ev.id().toString());
            row.put("tagCode", tag == null ? null : tag.tagCode());
            row.put("tagName", tag == null ? null : tag.tagName());
            row.put("category", ev.category());
            row.put("severity", ev.severity());
            row.put("status", ev.status());
            row.put("message", ev.message());
            row.put("occurredAt", ev.occurredAt() == null ? null : ev.occurredAt().toString());
            row.put("recoveredAt", ev.recoveredAt() == null ? null : ev.recoveredAt().toString());
            rows.add(row);
        }

        return toJson(Map.of("count", rows.size(), "alarms", rows));
    }

    public List<ReferencedTagDto> getReferencedTags() {
        return List.copyOf(referencedTags.values());
    }

    public List<ChartSeriesDto> getChartSeries() {
        return List.copyOf(chartSeries.values());
    }

    public List<AssetNodeDto> getAssets() {
        if (cachedAssets == null) {
            cachedAssets = managementService.listAssets(projectId);
        }
        return cachedAssets;
    }

    public List<TagDefinitionDto> getTags() {
        if (cachedTags == null) {
            cachedTags = managementService.listTags(projectId);
        }
        return cachedTags;
    }

    public Map<UUID, String> getAssetPaths() {
        if (cachedAssetPaths == null) {
            cachedAssetPaths = buildAssetPaths(getAssets());
        }
        return cachedAssetPaths;
    }

    private List<TagDefinitionDto> resolveTags(List<String> identifiers, int maxCount) {
        List<TagDefinitionDto> allTags = getTags();
        Map<String, TagDefinitionDto> byCode = new HashMap<>();
        Map<String, TagDefinitionDto> byId = new HashMap<>();
        for (TagDefinitionDto t : allTags) {
            if (t.tagCode() != null) {
                byCode.put(t.tagCode().toLowerCase(Locale.ROOT), t);
            }
            byId.put(t.id().toString().toLowerCase(Locale.ROOT), t);
        }

        List<TagDefinitionDto> resolved = new ArrayList<>();
        Set<UUID> seen = new HashSet<>();
        for (String raw : identifiers) {
            if (raw == null || raw.isBlank()) {
                continue;
            }
            String key = raw.trim().toLowerCase(Locale.ROOT);
            TagDefinitionDto found = byCode.getOrDefault(key, byId.get(key));
            if (found != null && seen.add(found.id())) {
                resolved.add(found);
                if (resolved.size() >= maxCount) {
                    break;
                }
            }
        }
        return resolved;
    }

    private List<ChartPointDto> fetchHistorySeries(UUID tagId, Instant from, Instant to, int minutesBack) {
        if (minutesBack > 30) {
            long bucketSeconds = Math.max(10L, (minutesBack * 60L) / 90L);
            List<AggregatedPoint> buckets = historyQueryRepo.queryBucketed(tagId, from, to, bucketSeconds);
            if (!buckets.isEmpty()) {
                List<ChartPointDto> out = new ArrayList<>(buckets.size());
                for (AggregatedPoint b : buckets) {
                    if (b.avgValue() != null) {
                        out.add(new ChartPointDto(b.bucket().toString(), round(b.avgValue())));
                    }
                }
                if (!out.isEmpty()) {
                    return out;
                }
            }
        }

        List<HistoryPoint> raw = historyQueryRepo.queryRaw(tagId, from, to, 2000);
        if (raw.size() >= 2000) {
            long bucketSeconds = Math.max(5L, (minutesBack * 60L) / 90L);
            List<AggregatedPoint> buckets = historyQueryRepo.queryBucketed(tagId, from, to, bucketSeconds);
            if (!buckets.isEmpty()) {
                List<ChartPointDto> out = new ArrayList<>(buckets.size());
                for (AggregatedPoint b : buckets) {
                    if (b.avgValue() != null) {
                        out.add(new ChartPointDto(b.bucket().toString(), round(b.avgValue())));
                    }
                }
                if (!out.isEmpty()) {
                    return out;
                }
            }
        }
        List<ChartPointDto> out = new ArrayList<>();
        for (HistoryPoint p : raw) {
            if (p.numericValue() != null) {
                out.add(new ChartPointDto(p.timestamp().toString(), round(p.numericValue())));
            }
        }
        return out;
    }

    private Map<String, Object> buildHistorySummary(
        TagDefinitionDto tag,
        List<ChartPointDto> points,
        int minutesBack
    ) {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("tagCode", tag.tagCode());
        summary.put("tagName", tag.tagName());
        summary.put("unit", tag.unit());
        summary.put("minutesBack", minutesBack);
        summary.put("sampleCount", points.size());
        if (points.isEmpty()) {
            summary.put("note", "No numeric history samples found in this time window");
            return summary;
        }

        double min = Double.POSITIVE_INFINITY;
        double max = Double.NEGATIVE_INFINITY;
        double sum = 0.0;
        for (ChartPointDto p : points) {
            double v = p.value();
            min = Math.min(min, v);
            max = Math.max(max, v);
            sum += v;
        }
        summary.put("min", round(min));
        summary.put("max", round(max));
        summary.put("avg", round(sum / points.size()));
        summary.put("firstValue", points.get(0).value());
        summary.put("firstTimestamp", points.get(0).ts());
        summary.put("latestValue", points.get(points.size() - 1).value());
        summary.put("latestTimestamp", points.get(points.size() - 1).ts());
        return summary;
    }

    private Map<UUID, SnapshotEntry> loadSnapshots(List<TagDefinitionDto> tags) {
        Map<UUID, SnapshotEntry> result = new HashMap<>();
        List<UUID> missingFromCache = new ArrayList<>();

        for (TagDefinitionDto tag : tags) {
            Optional<TagValue> cached = tagCache == null ? Optional.empty() : tagCache.get(tag.id().toString());
            if (cached.isPresent()) {
                TagValue tv = cached.get();
                Instant ts = tv.sourceTimestamp() != null ? tv.sourceTimestamp() : tv.receivedTimestamp();
                result.put(tag.id(), new SnapshotEntry(
                    tv.engineeringValue(),
                    tv.quality() == null ? QualityCode.UNCERTAIN.name() : tv.quality().name(),
                    ts == null ? null : ts.toString(),
                    tv.errorCode()
                ));
            } else {
                missingFromCache.add(tag.id());
            }
        }

        if (!missingFromCache.isEmpty() && jdbcTemplate != null) {
            loadFromDbRealtime(missingFromCache, result);
        }
        return result;
    }

    private void loadFromDbRealtime(List<UUID> tagIds, Map<UUID, SnapshotEntry> target) {
        String placeholders = String.join(",", Collections.nCopies(tagIds.size(), "?"));
        String sql = "SELECT tag_id, engineering_value, quality, source_timestamp, received_timestamp, error_code " +
            "FROM tag_realtime WHERE tag_id IN (" + placeholders + ")";
        try {
            jdbcTemplate.query(sql, rs -> {
                UUID id = rs.getObject("tag_id", UUID.class);
                Object parsedVal = parseJsonValue(rs.getString("engineering_value"));
                java.sql.Timestamp srcTs = rs.getTimestamp("source_timestamp");
                java.sql.Timestamp rcvTs = rs.getTimestamp("received_timestamp");
                Instant ts = srcTs != null ? srcTs.toInstant() : (rcvTs != null ? rcvTs.toInstant() : null);
                String quality = rs.getString("quality");
                target.put(id, new SnapshotEntry(
                    parsedVal,
                    quality == null ? QualityCode.STALE.name() : quality,
                    ts == null ? null : ts.toString(),
                    rs.getString("error_code")
                ));
            }, tagIds.toArray());
        } catch (Exception ignored) {
            // 仅作缓存缺失时的只读降级，不阻断主查询
        }
    }

    private Object parseJsonValue(String json) {
        if (json == null || json.isBlank() || "null".equals(json)) {
            return null;
        }
        try {
            return objectMapper.readValue(json, Object.class);
        } catch (Exception e) {
            return json;
        }
    }

    private void recordReferencedTag(TagDefinitionDto tag, String assetPath, SnapshotEntry snap) {
        referencedTags.put(
            tag.id().toString(),
            new ReferencedTagDto(
                tag.id().toString(),
                tag.tagCode(),
                tag.tagName(),
                assetPath,
                tag.unit(),
                snap.value(),
                snap.quality(),
                snap.timestamp()
            )
        );
    }

    private static Map<UUID, String> buildAssetPaths(List<AssetNodeDto> assets) {
        Map<UUID, AssetNodeDto> byId = new HashMap<>();
        for (AssetNodeDto a : assets) {
            byId.put(a.id(), a);
        }
        Map<UUID, String> paths = new HashMap<>();
        for (AssetNodeDto a : assets) {
            paths.put(a.id(), resolvePath(a.id(), byId, new HashSet<>()));
        }
        return paths;
    }

    private static String resolvePath(UUID id, Map<UUID, AssetNodeDto> byId, Set<UUID> visiting) {
        AssetNodeDto node = byId.get(id);
        if (node == null || !visiting.add(id)) {
            return "";
        }
        if (node.parentId() == null || !byId.containsKey(node.parentId())) {
            return node.assetName();
        }
        String parentPath = resolvePath(node.parentId(), byId, visiting);
        return parentPath.isEmpty() ? node.assetName() : parentPath + "/" + node.assetName();
    }

    private static boolean matchesKeyword(TagDefinitionDto tag, String assetPath, String kw) {
        if (kw.isEmpty()) {
            return true;
        }
        return safeLower(tag.tagCode()).contains(kw)
            || safeLower(tag.tagName()).contains(kw)
            || safeLower(tag.description()).contains(kw)
            || safeLower(assetPath).contains(kw);
    }

    private static boolean matchesValueType(String actualType, String filterType) {
        if (filterType.isEmpty()) {
            return true;
        }
        String normActual = safeLower(actualType);
        if ("analog".equals(filterType) || "numeric".equals(filterType) || "模拟量".equals(filterType)) {
            return !normActual.contains("bool") && !normActual.contains("string");
        }
        if ("开关量".equals(filterType) || "digital".equals(filterType)) {
            return normActual.contains("bool");
        }
        return normActual.contains(filterType);
    }

    private static List<ChartPointDto> downsample(List<ChartPointDto> source, int maxPoints) {
        if (source.size() <= maxPoints) {
            return source;
        }
        List<ChartPointDto> sampled = new ArrayList<>(maxPoints);
        double step = (double) (source.size() - 1) / (maxPoints - 1);
        for (int i = 0; i < maxPoints; i++) {
            int idx = Math.min(source.size() - 1, (int) Math.round(i * step));
            sampled.add(source.get(idx));
        }
        return sampled;
    }

    private static double round(double val) {
        return Math.round(val * 100.0) / 100.0;
    }

    private static String normalizeFilter(String input) {
        return input == null ? "" : input.trim().toLowerCase(Locale.ROOT);
    }

    private static String safeLower(String input) {
        return input == null ? "" : input.toLowerCase(Locale.ROOT);
    }

    private String toJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception e) {
            return "{}";
        }
    }

    private record SnapshotEntry(Object value, String quality, String timestamp, String errorCode) {
        static SnapshotEntry uninitialized() {
            return new SnapshotEntry(null, QualityCode.STALE.name(), null, null);
        }
    }
}
