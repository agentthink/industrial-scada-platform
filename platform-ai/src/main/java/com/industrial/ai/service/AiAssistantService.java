package com.industrial.ai.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.industrial.ai.config.AiProperties;
import com.industrial.ai.model.AiModels.*;
import com.industrial.ai.tools.PlatformQueryTools;
import com.industrial.alarm.AlarmQueryService;
import com.industrial.common.exception.PlatformException;
import com.industrial.management.model.ManagementModels.ProjectDto;
import com.industrial.management.service.ManagementService;
import com.industrial.security.AuditLogService;
import com.industrial.storage.history.HistoryQueryRepository;
import com.industrial.tag.InMemoryTagCache;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.memory.ChatMemory;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.service.AiServices;
import dev.langchain4j.service.Result;
import dev.langchain4j.service.tool.ToolExecution;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.time.Duration;
import java.util.*;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 基于 LangChain4j 的工业数据平台自然语言问数与趋势分析助手。
 * 支持 OpenAI 兼容协议（本地 Ollama / 云端模型）及无配置/离线时的本地只读检索降级。
 */
@Service
public class AiAssistantService {
    private static final Logger log = LoggerFactory.getLogger(AiAssistantService.class);
    private static final String ENGINE_NAME = "LangChain4j (OpenAI-Compatible)";
    private static final int MAX_HISTORY_TURNS = 10;
    private static final Pattern TOKEN_PATTERN = Pattern.compile("[\\p{IsHan}A-Za-z0-9_\\-]{2,}");
    private static final Set<String> STOP_WORDS = Set.of(
        "查询", "查看", "看看", "帮我", "请问", "目前", "当前", "现在", "最近", "趋势",
        "曲线", "对比", "分析", "多少", "什么", "哪些", "状态", "情况", "数据", "点位",
        "工程", "小时", "分钟", "今天", "所有", "一下", "是不是", "有没有"
    );

    private final AiProperties properties;
    private final ManagementService managementService;
    private final InMemoryTagCache tagCache;
    private final HistoryQueryRepository historyQueryRepo;
    private final AlarmQueryService alarmQueryService;
    private final AuditLogService auditLogService;
    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final Function<AiProperties, ChatModel> chatModelFactory;
    private final Map<String, ChatModel> modelCache = new java.util.concurrent.ConcurrentHashMap<>();

    interface QueryAssistantAgent {
        Result<String> chat(String userMessage);
    }

    @Autowired
    public AiAssistantService(
        AiProperties properties,
        ManagementService managementService,
        InMemoryTagCache tagCache,
        HistoryQueryRepository historyQueryRepo,
        AlarmQueryService alarmQueryService,
        AuditLogService auditLogService,
        JdbcTemplate jdbcTemplate,
        ObjectMapper objectMapper
    ) {
        this(
            properties,
            managementService,
            tagCache,
            historyQueryRepo,
            alarmQueryService,
            auditLogService,
            jdbcTemplate,
            objectMapper,
            AiAssistantService::buildOpenAiChatModel
        );
    }

    public AiAssistantService(
        AiProperties properties,
        ManagementService managementService,
        InMemoryTagCache tagCache,
        HistoryQueryRepository historyQueryRepo,
        AlarmQueryService alarmQueryService,
        AuditLogService auditLogService,
        JdbcTemplate jdbcTemplate,
        ObjectMapper objectMapper,
        Function<AiProperties, ChatModel> chatModelFactory
    ) {
        this.properties = properties;
        this.managementService = managementService;
        this.tagCache = tagCache;
        this.historyQueryRepo = historyQueryRepo;
        this.alarmQueryService = alarmQueryService;
        this.auditLogService = auditLogService;
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
        this.chatModelFactory = chatModelFactory;
    }

    public AiStatusResponse status() {
        boolean configured = isLlmReady();
        return new AiStatusResponse(
            properties.isEnabled(),
            configured,
            configured ? "LLM" : "LOCAL_FALLBACK",
            ENGINE_NAME,
            properties.getBaseUrl(),
            properties.getModel()
        );
    }

    public ChatResponse chat(ChatRequest request) {
        if (request == null || request.projectId() == null) {
            throw new PlatformException("AI_INVALID_REQUEST", "projectId is required");
        }
        if (request.question() == null || request.question().isBlank()) {
            throw new PlatformException("AI_INVALID_REQUEST", "question must not be blank");
        }
        if (request.question().length() > 2000) {
            throw new PlatformException("AI_INVALID_REQUEST", "question must not exceed 2000 characters");
        }

        long startedAt = System.currentTimeMillis();
        ProjectDto project = managementService.getProject(request.projectId());
        PlatformQueryTools tools = new PlatformQueryTools(
            request.projectId(),
            managementService,
            tagCache,
            historyQueryRepo,
            alarmQueryService,
            jdbcTemplate,
            objectMapper
        );

        ChatResponse response;
        if (!isLlmReady()) {
            response = runLocalFallback(request.question(), project, tools, startedAt, null);
        } else {
            try {
                response = runWithLangChain4j(request, project, tools, startedAt);
            } catch (Exception e) {
                log.warn("LangChain4j invocation failed, falling back to local query mode: {}", e.getMessage());
                response = runLocalFallback(request.question(), project, tools, startedAt, "大模型服务暂不可用");
            }
        }

        recordAudit(request.projectId(), response);
        return response;
    }

    private ChatResponse runWithLangChain4j(
        ChatRequest request,
        ProjectDto project,
        PlatformQueryTools tools,
        long startedAt
    ) {
        ChatModel model = getOrCreateChatModel(properties);
        ChatMemory memory = MessageWindowChatMemory.withMaxMessages(MAX_HISTORY_TURNS * 2 + 2);
        memory.add(SystemMessage.from(buildSystemPrompt(project)));

        if (request.history() != null) {
            int start = Math.max(0, request.history().size() - MAX_HISTORY_TURNS);
            for (int i = start; i < request.history().size(); i++) {
                ChatMessageItem item = request.history().get(i);
                if (item == null || item.content() == null || item.content().isBlank()) {
                    continue;
                }
                if ("assistant".equalsIgnoreCase(item.role())) {
                    memory.add(AiMessage.from(item.content()));
                } else {
                    memory.add(UserMessage.from(item.content()));
                }
            }
        }

        QueryAssistantAgent agent = AiServices.builder(QueryAssistantAgent.class)
            .chatModel(model)
            .chatMemory(memory)
            .tools(tools)
            .maxSequentialToolsInvocations(Math.max(1, properties.getMaxToolRounds()))
            .build();

        Result<String> result = agent.chat(request.question().trim());
        List<ToolTraceDto> traces = toToolTraces(result.toolExecutions());
        long elapsed = System.currentTimeMillis() - startedAt;

        return new ChatResponse(
            result.content(),
            "LLM",
            properties.getModel(),
            elapsed,
            traces,
            tools.getReferencedTags(),
            tools.getChartSeries()
        );
    }

    private ChatResponse runLocalFallback(
        String question,
        ProjectDto project,
        PlatformQueryTools tools,
        long startedAt,
        String errorHint
    ) {
        List<ToolTraceDto> traces = new ArrayList<>();
        String lower = question.toLowerCase(Locale.ROOT);
        StringBuilder reply = new StringBuilder();

        if (containsAny(lower, "告警", "报警", "故障", "alarm", "fault")) {
            String alarmJson = tools.listAlarms(null, 15);
            traces.add(new ToolTraceDto("listAlarms", "{\"limit\":15}", "查询工程近期告警事件"));
            reply.append(formatAlarmFallback(project, alarmJson));
        } else if (containsAny(lower, "资产", "目录", "结构", "设备", "asset")) {
            String assetsJson = tools.listAssets();
            traces.add(new ToolTraceDto("listAssets", "{}", "读取工程资产组织结构"));
            reply.append(formatAssetsFallback(project, assetsJson));
        } else {
            List<String> keywords = extractKeywords(question);
            boolean wantsTrend = containsAny(lower, "趋势", "历史", "曲线", "波动", "对比", "trend", "history");
            String searchKeyword = keywords.isEmpty() ? null : keywords.get(0);
            String valueTypeFilter = wantsTrend ? "ANALOG" : null;

            tools.searchTags(searchKeyword, null, null, valueTypeFilter, wantsTrend ? 4 : 10);
            if (tools.getReferencedTags().isEmpty() && searchKeyword != null) {
                tools.searchTags(null, null, null, valueTypeFilter, wantsTrend ? 4 : 10);
            }
            traces.add(new ToolTraceDto(
                "searchTags",
                toCompactJson(Map.of("keyword", searchKeyword == null ? "" : searchKeyword)),
                "匹配点位 " + tools.getReferencedTags().size() + " 个"
            ));

            if (wantsTrend && !tools.getReferencedTags().isEmpty()) {
                List<String> codes = tools.getReferencedTags().stream()
                    .limit(4)
                    .map(ReferencedTagDto::tagCode)
                    .toList();
                int minutes = containsAny(lower, "24小时", "一天", "24h") ? 1440 : 60;
                String historyJson = tools.queryTagHistory(codes, minutes);
                traces.add(new ToolTraceDto(
                    "queryTagHistory",
                    toCompactJson(Map.of("tagCodes", codes, "minutesBack", minutes)),
                    "提取 " + tools.getChartSeries().size() + " 条历史趋势曲线"
                ));
                reply.append(formatHistoryFallback(project, tools, historyJson));
            } else {
                reply.append(formatTagFallback(project, tools));
            }
        }

        reply.append("\n\n---\n");
        if (errorHint != null && !errorHint.isBlank()) {
            reply.append("> 注：大模型调用异常（").append(errorHint).append("），已自动切换为**本地只读检索降级模式**。");
        } else {
            reply.append("> 提示：当前运行于**本地只读检索降级模式**。如需启用完整自然语言推理，请在 `application-local.yml` 或环境变量设置 `PLATFORM_AI_ENABLED=true`，并配置本地 Ollama（`http://localhost:11434/v1`）或兼容 OpenAI 的云端模型。");
        }

        return new ChatResponse(
            reply.toString(),
            "LOCAL_FALLBACK",
            "local-rule-engine",
            System.currentTimeMillis() - startedAt,
            traces,
            tools.getReferencedTags(),
            tools.getChartSeries()
        );
    }

    private String formatAssetsFallback(ProjectDto project, String assetsJson) {
        try {
            Map<String, Object> parsed = parseJsonMap(assetsJson);
            List<?> assets = parsed.get("assets") instanceof List<?> list ? list : List.of();
            StringBuilder sb = new StringBuilder();
            sb.append("工程 **").append(project.projectName()).append("** 共有 **")
                .append(parsed.get("assetCount")).append("** 个资产节点，总计 **")
                .append(parsed.get("totalTags")).append("** 个测点：\n");
            int count = 0;
            for (Object item : assets) {
                if (item instanceof Map<?, ?> m && count++ < 15) {
                    sb.append("- `").append(m.get("assetPath")).append("`（测点数：")
                        .append(m.get("tagCount")).append("）\n");
                }
            }
            return sb.toString();
        } catch (Exception e) {
            return "已读取工程 **" + project.projectName() + "** 的资产结构。";
        }
    }

    private String formatAlarmFallback(ProjectDto project, String alarmJson) {
        try {
            Map<String, Object> parsed = parseJsonMap(alarmJson);
            List<?> alarms = parsed.get("alarms") instanceof List<?> list ? list : List.of();
            if (alarms.isEmpty()) {
                return "工程 **" + project.projectName() + "** 近期暂无告警事件记录。";
            }
            StringBuilder sb = new StringBuilder();
            sb.append("工程 **").append(project.projectName()).append("** 近期查询到 **")
                .append(alarms.size()).append("** 条告警事件：\n");
            for (Object item : alarms) {
                if (item instanceof Map<?, ?> m) {
                    sb.append("- [").append(m.get("status")).append(" / ").append(m.get("severity")).append("] ")
                        .append(m.get("tagName") == null ? m.get("tagCode") : m.get("tagName"))
                        .append("：").append(m.get("message")).append("\n");
                }
            }
            return sb.toString();
        } catch (Exception e) {
            return "已查询工程 **" + project.projectName() + "** 的告警记录。";
        }
    }

    private String formatTagFallback(ProjectDto project, PlatformQueryTools tools) {
        List<ReferencedTagDto> tags = tools.getReferencedTags();
        if (tags.isEmpty()) {
            return "工程 **" + project.projectName() + "** 下未检索到匹配的点位，请尝试更换关键词或先查看资产列表。";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("工程 **").append(project.projectName()).append("** 检索到 **")
            .append(tags.size()).append("** 个相关测点（见下方点位标签与实时值）：\n");
        for (ReferencedTagDto t : tags) {
            sb.append("- **").append(t.tagName()).append("** (`").append(t.tagCode()).append("`)");
            if (t.assetPath() != null && !t.assetPath().isBlank()) {
                sb.append(" [").append(t.assetPath()).append("]");
            }
            sb.append("：当前值 `").append(t.value() == null ? "--" : t.value()).append("`");
            if (t.unit() != null && !t.unit().isBlank()) {
                sb.append(" ").append(t.unit());
            }
            sb.append("，质量状态：`").append(t.quality()).append("`\n");
        }
        return sb.toString();
    }

    private String formatHistoryFallback(ProjectDto project, PlatformQueryTools tools, String historyJson) {
        StringBuilder sb = new StringBuilder();
        sb.append("工程 **").append(project.projectName()).append("** 已检索相关模拟量测点的历史趋势");
        if (tools.getChartSeries().isEmpty()) {
            sb.append("，但当前时间窗口内暂无数值型历史样本。");
            return sb.toString();
        }
        sb.append("，并已在下方生成趋势折线图：\n");
        try {
            Map<String, Object> parsed = parseJsonMap(historyJson);
            List<?> series = parsed.get("series") instanceof List<?> list ? list : List.of();
            for (Object item : series) {
                if (item instanceof Map<?, ?> m && m.get("min") != null) {
                    sb.append("- **").append(m.get("tagName")).append("**：样本 ")
                        .append(m.get("sampleCount")).append(" 条，最小 `").append(m.get("min"))
                        .append("`，最大 `").append(m.get("max"))
                        .append("`，均值 `").append(m.get("avg"))
                        .append("`，最新 `").append(m.get("latestValue")).append("`\n");
                }
            }
        } catch (Exception ignored) {
            // ignore formatting fallback
        }
        return sb.toString();
    }

    private boolean isLlmReady() {
        if (!properties.isEnabled()) {
            return false;
        }
        if (properties.getBaseUrl() == null || properties.getBaseUrl().isBlank()) {
            return false;
        }
        if (properties.getModel() == null || properties.getModel().isBlank()) {
            return false;
        }
        boolean hasKey = properties.getApiKey() != null && !properties.getApiKey().isBlank();
        return hasKey || isLocalEndpoint(properties.getBaseUrl());
    }

    private ChatModel getOrCreateChatModel(AiProperties props) {
        String key = String.join("|",
            String.valueOf(props.getBaseUrl()),
            String.valueOf(props.getApiKey()),
            String.valueOf(props.getModel()),
            String.valueOf(props.getTimeoutSeconds()),
            String.valueOf(props.getTemperature())
        );
        return modelCache.computeIfAbsent(key, ignored -> chatModelFactory.apply(props));
    }

    private static ChatModel buildOpenAiChatModel(AiProperties props) {
        String resolvedKey = (props.getApiKey() == null || props.getApiKey().isBlank())
            ? "ollama"
            : props.getApiKey().trim();
        return OpenAiChatModel.builder()
            .baseUrl(props.getBaseUrl().trim())
            .apiKey(resolvedKey)
            .modelName(props.getModel().trim())
            .temperature(props.getTemperature())
            .timeout(Duration.ofSeconds(Math.max(5, props.getTimeoutSeconds())))
            .maxRetries(1)
            .build();
    }

    private static boolean isLocalEndpoint(String url) {
        try {
            URI uri = URI.create(url.trim());
            String host = uri.getHost();
            return "localhost".equalsIgnoreCase(host)
                || "127.0.0.1".equals(host)
                || "::1".equals(host);
        } catch (Exception e) {
            return false;
        }
    }

    private static String sanitizePromptField(String raw) {
        if (raw == null) {
            return "";
        }
        String cleaned = raw.replaceAll("[\\r\\n]+", " ").trim();
        return cleaned.length() > 100 ? cleaned.substring(0, 100) : cleaned;
    }

    private static String buildSystemPrompt(ProjectDto project) {
        return """
            你是通用工业数据与 SCADA 监控平台的只读智能分析助手。
            当前工程名称：%s（工程编码：%s，ID：%s）。

            必须严格遵守以下规则：
            1. 行业无关：不要预先假设工程属于任何特定行业；先通过 listAssets / searchTags 了解当前工程实际的资产结构、测点名称、编码、单位与语义标签。
            2. 数据保真：所有数值、单位与趋势结论必须来自工具返回的真实结果，严禁编造或猜测试数。必须明确说明点位质量码（如 GOOD 表示正常，STALE 表示未更新/过期，BAD/COMM_LOST/TIMEOUT 表示采集异常）。
            3. 趋势展示：当用户询问历史变化、波动或对比趋势时，调用 queryTagHistory 获取统计摘要，并向用户说明下方将自动渲染折线图。
            4. 严格只读安全：你没有任何修改 PLC、控制设备、更改点位配置或确认告警的能力；遇到控制指令要求时，必须明确拒绝并说明仅支持只读查询与诊断。
            5. 用简洁清晰的中文回答。
            """.formatted(
                sanitizePromptField(project.projectName()),
                sanitizePromptField(project.projectCode()),
                project.id()
            );
    }

    private List<ToolTraceDto> toToolTraces(List<ToolExecution> executions) {
        if (executions == null || executions.isEmpty()) {
            return List.of();
        }
        List<ToolTraceDto> traces = new ArrayList<>(executions.size());
        for (ToolExecution te : executions) {
            String name = te.request() == null ? "unknown" : te.request().name();
            String args = te.request() == null ? "{}" : te.request().arguments();
            String resultPreview = te.result() == null ? "" :
                (te.result().length() > 140 ? te.result().substring(0, 140) + "..." : te.result());
            traces.add(new ToolTraceDto(name, args, resultPreview));
        }
        return traces;
    }

    private void recordAudit(UUID projectId, ChatResponse response) {
        if (auditLogService == null) {
            return;
        }
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("mode", response.mode());
        detail.put("model", response.model());
        detail.put("latencyMs", response.latencyMs());
        detail.put("toolNames", response.toolCalls().stream().map(ToolTraceDto::name).toList());
        detail.put("referencedTagCount", response.referencedTags().size());
        detail.put("chartSeriesCount", response.chartSeries().size());
        auditLogService.record(projectId, null, "USER", "AI_CHAT_QUERY", "PROJECT", projectId.toString(), toCompactJson(detail));
    }

    private static List<String> extractKeywords(String question) {
        List<String> tokens = new ArrayList<>();
        Matcher matcher = TOKEN_PATTERN.matcher(question);
        while (matcher.find()) {
            String token = matcher.group();
            if (!STOP_WORDS.contains(token) && token.length() <= 32) {
                tokens.add(token);
            }
        }
        return tokens;
    }

    private static boolean containsAny(String haystack, String... needles) {
        for (String n : needles) {
            if (haystack.contains(n)) {
                return true;
            }
        }
        return false;
    }

    private Map<String, Object> parseJsonMap(String json) throws Exception {
        return objectMapper.readValue(json, new TypeReference<>() {});
    }

    private String toCompactJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception e) {
            return "{}";
        }
    }
}
