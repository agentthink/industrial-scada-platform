# 实施计划：AI 自然语言问数与趋势分析助手 (002-ai-query-assistant)

**开发分支**: `master` | **日期**: 2026-12-13 | **规格**: [spec.md](./spec.md)

**输入**: `/specs/002-ai-query-assistant/spec.md`

---

## 摘要 (Summary)

在 `industrial-platform` 现有 17 模块架构基础上新增可插拔模块 `platform-ai`，引入 **LangChain4j (`1.5.0`)** 作为统一 LLM 编排与 `@Tool` 函数调用引擎，遵循自上而下模块化单体依赖约束，通过 `OpenAiChatModel` 对接标准 OpenAI `/chat/completions` 协议，实现云端大模型（DeepSeek / Qwen / Gemini 兼容网关等）与本地 **Ollama** 的零代码切换。系统完全保持**行业无关**：所有工具在请求级 `projectId` 上下文内动态查询通用资产树、点位语义标签、实时快照/数据库备存、历史时序表及告警事件，并在前端 `App.vue` 增加“AI 助手”侧滑抽屉与多系列 ECharts 趋势图内联渲染。

---

## 技术上下文 (Technical Context)

- **语言与版本**: Java 17 (Spring Boot 3.3.5) / TypeScript + Vue 3.5.12 + Element Plus + ECharts
- **AI 框架**: **LangChain4j 1.5.0** (`dev.langchain4j:langchain4j-bom:1.5.0`, `langchain4j`, `langchain4j-open-ai`) —— 编程式构建 `OpenAiChatModel` + `AiServices`（支持热配置、请求级上下文隔离与平滑衔接 Spec 003 的 RAG / `PgVectorEmbeddingStore`）
- **只读数据源**:
  - `ManagementService` (`platform-management`): `listProjects`, `listAssets`, `listTags`
  - `InMemoryTagCache` (`platform-tag`) + `JdbcTemplate` 降级查询 `tag_realtime` 表
  - `HistoryQueryRepository` (`platform-storage`): `queryRaw` / `queryBucketed`
  - `AlarmQueryService` (`platform-alarm`): `listEvents`
  - `AuditLogService` (`platform-security`): 记录 `AI_CHAT_QUERY` 只读审计（不含凭据）
- **配置方式**: `platform.ai.*`（`application.yml` / `application-local.yml` / 环境变量），支持无 Key / 断网时的本地规则检索降级
- **测试工具**: JUnit 5 + Mockito；前端 `vue-tsc -b && vite build`

---

## 宪章合规审查 (Constitution Check)

| 原则 | 检查结果 | 说明 |
| :--- | :---: | :--- |
| **I. 行业无关内核与配置驱动** | ✅ PASS | 工具通过当前 `projectId` 动态探索 `asset_node` 资产树、`tag_definition.semantic_tags`、点位名称/编码/单位，无任何行业或设备类型硬编码。 |
| **II. 严格自上而下模块化单体** | ✅ PASS | `platform-web` -> `platform-ai` -> `platform-management / platform-tag / platform-storage / platform-alarm / platform-security -> platform-common`。`platform-ai` 不反向依赖 `web/bootstrap/collector/driver-*`。 |
| **III. 数据质量保真与管线隔离** | ✅ PASS | AI 工具透传 `quality`（`GOOD`/`BAD`/`STALE`/`UNCERTAIN`）与时间戳，系统提示词严禁忽略异常质量码；历史查询仅面向只读仓储，不干扰采集热路径。 |
| **IV. 默认只读安全与全量审计** | ✅ PASS | 仅向 LangChain4j 注册只读 `@Tool` 方法，不存在任何写接口；`apiKey` 仅服务端内存使用，永不在接口或审计中暴露。 |
| **V. 运维极简与单机/内网就绪** | ✅ PASS | 通过 `OpenAiChatModel.baseUrl` 一行配置即接本地 Ollama，无网络/未配模型时自动降级本地检索。 |

---

## 项目结构与变更范围 (Project Structure)

```text
pom.xml                                          # 引入 langchain4j-bom:1.5.0、注册 platform-ai 模块
platform-ai/
├── pom.xml                                      # 新建 LangChain4j AI 模块
├── src/main/java/com/industrial/ai/
│   ├── config/AiProperties.java                 # @ConfigurationProperties("platform.ai")
│   ├── model/AiModels.java                      # ChatRequest, ChatResponse, ChartSeriesDto, ToolTraceDto 等
│   ├── tools/PlatformQueryTools.java            # LangChain4j @Tool/@P 只读工具集与请求级 chartSeries 采集
│   └── service/AiAssistantService.java          # LangChain4j OpenAiChatModel/AiServices 编排、审计与本地降级
└── src/test/java/com/industrial/ai/
    ├── PlatformQueryToolsTest.java              # 5 个 @Tool 检索、质量码保真、历史降采样与通用性测试
    └── AiAssistantServiceTest.java              # LangChain4j 编排、ToolExecution 提取、离线/异常降级测试

platform-web/pom.xml                             # 引入 platform-ai
platform-web/src/main/java/com/industrial/web/controller/
└── AiAssistantController.java                   # GET /api/v1/ai/status, POST /api/v1/ai/chat

platform-bootstrap/src/main/resources/
└── application.yml                              # 增加 platform.ai 默认配置节

frontend/src/
├── api/platform.ts                              # 新增 aiStatus / aiChat 接口与 TS 类型
├── components/AiAssistantDrawer.vue             # 行业无关通用 AI 助手抽屉、快捷问题、轨迹与 ECharts 折线图
└── App.vue                                      # 顶栏增加“AI 助手”入口并挂载抽屉（联动 currentProjectId）
```
