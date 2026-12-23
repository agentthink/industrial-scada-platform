package com.industrial.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.industrial.ai.tools.PlatformQueryTools;
import com.industrial.alarm.AlarmQueryService;
import com.industrial.alarm.AlarmQueryService.AlarmEventDto;
import com.industrial.common.model.QualityCode;
import com.industrial.common.model.TagValue;
import com.industrial.common.model.ValueType;
import com.industrial.management.model.ManagementModels.AssetNodeDto;
import com.industrial.management.model.ManagementModels.TagDefinitionDto;
import com.industrial.management.service.ManagementService;
import com.industrial.storage.history.HistoryQueryRepository;
import com.industrial.storage.history.HistoryQueryRepository.HistoryPoint;
import com.industrial.tag.InMemoryTagCache;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PlatformQueryToolsTest {

    private final UUID projectId = UUID.randomUUID();
    private final UUID rootAssetId = UUID.randomUUID();
    private final UUID chillerAssetId = UUID.randomUUID();
    private final UUID tempTagId = UUID.randomUUID();
    private final UUID statusTagId = UUID.randomUUID();

    private ManagementService managementService;
    private InMemoryTagCache tagCache;
    private HistoryQueryRepository historyQueryRepo;
    private AlarmQueryService alarmQueryService;
    private PlatformQueryTools tools;

    @BeforeEach
    void setUp() {
        managementService = mock(ManagementService.class);
        tagCache = new InMemoryTagCache();
        historyQueryRepo = mock(HistoryQueryRepository.class);
        alarmQueryService = mock(AlarmQueryService.class);

        when(managementService.listAssets(projectId)).thenReturn(List.of(
            new AssetNodeDto(rootAssetId, projectId, null, "plant-a", "A号厂区", "PLANT", 1, "{}"),
            new AssetNodeDto(chillerAssetId, projectId, rootAssetId, "chiller-1", "1号制冷机组", "UNIT", 2, "{}")
        ));

        when(managementService.listTags(projectId)).thenReturn(List.of(
            new TagDefinitionDto(
                tempTagId, projectId, chillerAssetId, "chiller_temp_out", "冷冻水出水温度",
                "出水温度传感器", "DIRECT", "FLOAT32", "℃", "[\"温度\",\"制冷\"]", "{}",
                true, true, true
            ),
            new TagDefinitionDto(
                statusTagId, projectId, chillerAssetId, "chiller_fault", "压缩机过载故障",
                "开关量报警", "DIRECT", "BOOLEAN", "", "[\"故障\"]", "{}",
                true, true, true
            )
        ));

        tools = new PlatformQueryTools(
            projectId,
            managementService,
            tagCache,
            historyQueryRepo,
            alarmQueryService,
            null,
            new ObjectMapper()
        );
    }

    @Test
    void listAssetsBuildsIndustryAgnosticTreePaths() {
        String json = tools.listAssets();
        assertTrue(json.contains("A号厂区/1号制冷机组"));
        assertTrue(json.contains("\"totalTags\":2"));
    }

    @Test
    void searchTagsPreservesQualityCodesAndFiltersAnalog() {
        Instant now = Instant.parse("2026-12-13T10:00:00Z");
        tagCache.put(new TagValue(
            tempTagId.toString(), 7.2, 7.2, ValueType.FLOAT32, QualityCode.GOOD, now, now, "ds-1", null
        ));
        tagCache.put(new TagValue(
            statusTagId.toString(), false, false, ValueType.BOOLEAN, QualityCode.STALE, now, now, "ds-1", "TIMEOUT"
        ));

        String analogJson = tools.searchTags(null, "制冷", null, "ANALOG", 10);
        assertTrue(analogJson.contains("chiller_temp_out"));
        assertTrue(analogJson.contains("\"quality\":\"GOOD\""));
        assertFalse(analogJson.contains("chiller_fault"));

        String realtimeJson = tools.getRealtimeValues(List.of("chiller_fault"));
        assertTrue(realtimeJson.contains("\"quality\":\"STALE\""));
        assertEquals(2, tools.getReferencedTags().size());
    }

    @Test
    void queryTagHistoryPopulatesChartSeriesAndSummary() {
        Instant t1 = Instant.parse("2026-12-13T09:50:00Z");
        Instant t2 = Instant.parse("2026-12-13T09:55:00Z");
        when(historyQueryRepo.queryRaw(eq(tempTagId), any(), any(), anyInt())).thenReturn(List.of(
            new HistoryPoint(t1, 6.8, null, "GOOD"),
            new HistoryPoint(t2, 7.4, null, "GOOD")
        ));

        String json = tools.queryTagHistory(List.of("chiller_temp_out"), 15);
        assertTrue(json.contains("\"sampleCount\":2"));
        assertTrue(json.contains("\"min\":6.8"));
        assertTrue(json.contains("\"max\":7.4"));
        assertEquals(1, tools.getChartSeries().size());
        assertEquals(2, tools.getChartSeries().get(0).points().size());
    }

    @Test
    void listAlarmsResolvesHumanReadableTagMetadata() {
        when(alarmQueryService.listEvents(projectId, "ACTIVE", 20)).thenReturn(List.of(
            new AlarmEventDto(
                UUID.randomUUID(), projectId, UUID.randomUUID(), statusTagId,
                "FAULT", "{}", "HIGH", "压缩机过载跳闸", "ACTIVE",
                Instant.parse("2026-12-13T09:58:00Z"), null, null, null
            )
        ));

        String json = tools.listAlarms("ACTIVE", 20);
        assertTrue(json.contains("压缩机过载故障"));
        assertTrue(json.contains("压缩机过载跳闸"));
    }
}
