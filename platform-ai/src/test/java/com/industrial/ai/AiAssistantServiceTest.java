package com.industrial.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.industrial.ai.config.AiProperties;
import com.industrial.ai.model.AiModels.AiStatusResponse;
import com.industrial.ai.model.AiModels.ChatRequest;
import com.industrial.ai.model.AiModels.ChatResponse;
import com.industrial.ai.service.AiAssistantService;
import com.industrial.alarm.AlarmQueryService;
import com.industrial.common.model.QualityCode;
import com.industrial.common.model.TagValue;
import com.industrial.common.model.ValueType;
import com.industrial.management.model.ManagementModels.AssetNodeDto;
import com.industrial.management.model.ManagementModels.ProjectDto;
import com.industrial.management.model.ManagementModels.TagDefinitionDto;
import com.industrial.management.service.ManagementService;
import com.industrial.security.AuditLogService;
import com.industrial.storage.history.HistoryQueryRepository;
import com.industrial.storage.history.HistoryQueryRepository.AggregatedPoint;
import com.industrial.tag.InMemoryTagCache;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.response.ChatResponseMetadata;
import dev.langchain4j.model.output.FinishReason;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AiAssistantServiceTest {

    private final UUID projectId = UUID.randomUUID();
    private final UUID assetId = UUID.randomUUID();
    private final UUID tagId = UUID.randomUUID();

    private ManagementService managementService;
    private InMemoryTagCache tagCache;
    private HistoryQueryRepository historyQueryRepo;
    private AlarmQueryService alarmQueryService;
    private AuditLogService auditLogService;

    @BeforeEach
    void setUp() {
        managementService = mock(ManagementService.class);
        tagCache = new InMemoryTagCache();
        historyQueryRepo = mock(HistoryQueryRepository.class);
        alarmQueryService = mock(AlarmQueryService.class);
        auditLogService = mock(AuditLogService.class);

        when(managementService.getProject(projectId)).thenReturn(new ProjectDto(
            projectId, "demo-boiler", "热力站监控工程", "通用测试工程", "ACTIVE", 1L, Instant.now(), Instant.now()
        ));
        when(managementService.listAssets(projectId)).thenReturn(List.of(
            new AssetNodeDto(assetId, projectId, null, "boiler-1", "1号供热锅炉", "BOILER", 1, "{}")
        ));
        when(managementService.listTags(projectId)).thenReturn(List.of(
            new TagDefinitionDto(
                tagId, projectId, assetId, "boiler_pressure", "锅炉蒸汽压力",
                "主汽包压力", "DIRECT", "FLOAT32", "MPa", "[\"压力\"]", "{}",
                true, true, true
            )
        ));
        tagCache.put(new TagValue(
            tagId.toString(), 1.25, 1.25, ValueType.FLOAT32, QualityCode.GOOD, Instant.now(), Instant.now(), "ds-1", null
        ));
    }

    @Test
    void statusNeverExposesApiKey() {
        AiProperties props = new AiProperties();
        props.setEnabled(true);
        props.setBaseUrl("https://api.example.com/v1");
        props.setApiKey("sk-super-secret-key");
        props.setModel("deepseek-chat");

        AiAssistantService service = new AiAssistantService(
            props, managementService, tagCache, historyQueryRepo, alarmQueryService, auditLogService, null, new ObjectMapper()
        );

        AiStatusResponse status = service.status();
        assertTrue(status.configured());
        assertEquals("LLM", status.mode());
        assertEquals("deepseek-chat", status.model());
        assertFalse(status.toString().contains("sk-super-secret-key"));
    }

    @Test
    void localFallbackHandlesTrendQueryAndAudits() {
        AiProperties props = new AiProperties();
        props.setEnabled(false);

        Instant b1 = Instant.parse("2026-12-13T10:00:00Z");
        when(historyQueryRepo.queryBucketed(eq(tagId), any(), any(), anyLong())).thenReturn(List.of(
            new AggregatedPoint(b1, 1.22, 1.18, 1.26, 12)
        ));

        AiAssistantService service = new AiAssistantService(
            props, managementService, tagCache, historyQueryRepo, alarmQueryService, auditLogService, null, new ObjectMapper()
        );

        ChatResponse resp = service.chat(new ChatRequest(projectId, "对比最近1小时压力趋势变化", List.of()));
        assertEquals("LOCAL_FALLBACK", resp.mode());
        assertFalse(resp.chartSeries().isEmpty());
        assertEquals("boiler_pressure", resp.chartSeries().get(0).tagCode());
        verify(auditLogService).record(eq(projectId), isNull(), eq("USER"), eq("AI_CHAT_QUERY"), eq("PROJECT"), eq(projectId.toString()), anyString());
    }

    @Test
    void langChain4jToolCallingExecutesPlatformToolsAndCollectsTraces() {
        AiProperties props = new AiProperties();
        props.setEnabled(true);
        props.setBaseUrl("http://localhost:11434/v1");
        props.setModel("qwen2.5:7b");

        AtomicInteger round = new AtomicInteger(0);
        ChatModel fakeModel = new ChatModel() {
            @Override
            public dev.langchain4j.model.chat.response.ChatResponse chat(
                dev.langchain4j.model.chat.request.ChatRequest request
            ) {
                int step = round.getAndIncrement();
                if (step == 0) {
                    ToolExecutionRequest toolReq = ToolExecutionRequest.builder()
                        .id("call-1")
                        .name("searchTags")
                        .arguments("{\"keyword\":\"压力\"}")
                        .build();
                    return dev.langchain4j.model.chat.response.ChatResponse.builder()
                        .aiMessage(AiMessage.from(toolReq))
                        .metadata(ChatResponseMetadata.builder().finishReason(FinishReason.TOOL_EXECUTION).build())
                        .build();
                }
                return dev.langchain4j.model.chat.response.ChatResponse.builder()
                    .aiMessage(AiMessage.from("当前 1号供热锅炉 的锅炉蒸汽压力为 1.25 MPa，数据质量正常（GOOD）。"))
                    .metadata(ChatResponseMetadata.builder().finishReason(FinishReason.STOP).build())
                    .build();
            }
        };

        AiAssistantService service = new AiAssistantService(
            props, managementService, tagCache, historyQueryRepo, alarmQueryService,
            auditLogService, null, new ObjectMapper(), p -> fakeModel
        );

        ChatResponse resp = service.chat(new ChatRequest(projectId, "现在锅炉压力是多少？", List.of()));
        assertEquals("LLM", resp.mode());
        assertTrue(resp.reply().contains("1.25 MPa"));
        assertEquals(1, resp.toolCalls().size());
        assertEquals("searchTags", resp.toolCalls().get(0).name());
        assertEquals(1, resp.referencedTags().size());
        assertEquals("boiler_pressure", resp.referencedTags().get(0).tagCode());
    }
}
