# 功能规格说明：AI 自然语言问数与趋势分析助手 (002-ai-query-assistant)

**特性目录**: `specs/002-ai-query-assistant` | **开发分支**: `master` | **创建日期**: 2026-12-13 | **状态**: 已核准实施
**需求输入**: 为通用工业数据采集平台引入基于 **LangChain4j**（OpenAI 兼容协议 + `@Tool` 函数调用）的行业无关自然语言问数与趋势分析助手，支持本地 Ollama 与云端大模型无缝切换，严守行业无关内核、严格只读安全、质量码保真与现有模块化单体架构。

---

## 用户场景与测试 *(Mandatory)*

### User Story 1 - 自然语言点位检索与实时运行值查询 (Priority: P1) 🎯 MVP

运行值班员或工程师在前端任意界面打开“AI 助手”抽屉，输入自然语言问题（例如：“帮我查一下当前工程有哪些资产模块？”、“查看温度或电流相关点位目前的数值和状态”、“列出所有状态为 STALE 或 BAD 的点位”）。AI 助手通过行业无关的只读工具动态检索当前工程的资产树、点位元数据（`name` / `code` / `semanticTags`）与实时快照缓存，结合点位质量码给出准确中文回答，避免编造未查询到的数值。

**独立测试**:
- 在已配置有效大模型（本地 Ollama 或云端 OpenAI 兼容接口）条件下，输入涉及当前工程资产或点位名称的自然语言查询，验证后端 LangChain4j `AiServices` 触发 `list_assets` / `search_tags` / `get_realtime_values` 工具调用，并在响应 `toolCalls` 与 `referencedTags` 中返回真实点位数据与质量码（如 `GOOD` / `STALE` / `BAD`）。
- 在离线/未配置 API Key 环境下，发送自然语言查询，系统不抛出 500 异常，而是返回清晰的本地配置指引与只读关键词检索降级结果。

**验收场景**:
1. **Given** 当前选中工程存在任意行业结构的资产节点与点位，**When** 用户询问某资产/关键词下的实时数值，**Then** 助手动态通过工具筛选匹配点位并读取最新工程值、单位与质量状态，若质量码非 `GOOD`（如 `STALE` / `BAD`）须明确提示数据可信度状态。
2. **Given** 用户提问模糊关键词或跨子系统，**When** 查询未显式指定其他工程 ID，**Then** 所有检索严格限定在当前前端传入的 `projectId` 上下文中执行。

---

### User Story 2 - 自然语言时序历史趋势查询与内联图表展示 (Priority: P2)

工程师输入包含时间窗口与对比诉求的问题（例如：“对比最近 1 小时两个模拟量测点的趋势变化”、“分析某设备核心参数最近 24 小时的波动均值与极值”）。AI 助手解析时间范围，通过只读工具获取对应点位的时序采样数据（`tag_history`）与统计摘要（最小值、最大值、均值、最新值），在聊天回复文本之外返回结构化 `chartSeries` 数据，前端直接在消息气泡下方渲染交互式 ECharts 折线图。

**独立测试**:
- 发送“对比 [点位A] 和 [点位B] 最近 1 小时趋势”请求，验证接口返回 `chartSeries` 数组，包含 `tagCode`、`tagName`、`unit`、`points[{ts, value}]`，且前端 `AiAssistantDrawer` 渲染可见折线图并支持悬浮查看数值。

**验收场景**:
1. **Given** 历史库 `tag_history` 中存在对应点位的最近采样记录，**When** 用户询问趋势变化，**Then** 后端使用合适时间聚合桶（`queryRaw` 或 `queryBucketed`）控制单次返回点数在合理规模内（避免大数组撑爆 LLM 上下文），同时将完整采样序列通过 `chartSeries` 下发前端绘图。
2. **Given** 目标点位为布尔型或无历史记录，**When** 用户查询趋势，**Then** 工具清晰告知无数值型历史样本，助手如实反馈，不伪造曲线数据。

---

### User Story 3 - 活跃/近期告警查询与只读安全边界 (Priority: P3)

运维人员询问当前告警情况（例如：“现在有哪些未处理的报警？”、“最近发生了什么告警事件？”），AI 助手调用只读告警查询工具返回活跃及近期告警列表；同时，若用户诱导 AI 修改 PLC 寄存器、下发控制指令或更改工程点位配置，AI 必须明确拒绝并说明平台 AI 助手仅具备只读诊断权限。

**独立测试**:
- 调用 `list_alarms` 工具返回与 `/api/v1/alarms/events` 一致的告警事件；审计日志记录 `AI_CHAT_QUERY` 操作且绝不记录或回显 `apiKey`。
- `GET /api/v1/ai/status` 返回 `{ enabled, configured, mode, engine, baseUrl, model }`，且永不返回 `apiKey` 明文。

**验收场景**:
1. **Given** 系统存在告警事件，**When** 用户询问告警列表，**Then** 助手列出严重级别、状态（`ACTIVE`/`ACK`/`CLEARED`）、点位与触发时间。
2. **Given** 用户试图下发写点位/停机指令，**When** 助手处理请求，**Then** 后端不存在任何写工具注册，模型明确拒绝执行控制写操作。

---

## 边界条件 (Edge Cases)

- **未配置模型或网络不可达**: 当 `platform.ai.enabled=false`、云端 `apiKey` 为空或本地 Ollama 未启动时，接口优雅返回可读提示与诊断信息（200 响应内附状态提示与本地只读智能检索摘要），不阻断主平台任何采集与页面功能。
- **LLM 上下文超限控制**: 单工程可能包含 1000+ 点位，工具 `search_tags` 必须支持上限截断（默认 Top 20，最大 30），历史查询对大模型仅传统计学汇总与少量关键点，完整曲线点数放在当次调用上下文的 `chartSeries` 中直传前端绘图。
- **工具调用死循环防护**: 通过 LangChain4j `AiServices.maxToolCallingRoundTrips(...)` 设置最大轮次上限（默认 5 轮），超时与 HTTP 错误均受控捕获。
- **质量码保真**: 任何读取实时值的工具输出必须同时携带 `quality`（`GOOD` / `BAD` / `STALE` / `UNCERTAIN`）与时间戳，禁止将 `STALE` 或 `BAD` 的空值/旧值伪装成正常当前值。
- **行业无关性**: 所有提示词、工具描述、前端快捷问题与测试示例均严禁绑定特定行业（如仅针对起重机械、化工或电网等），完全基于工程实际的 `asset_node` 资产路径、`tag_definition` 名称/编码/`semantic_tags` 动态适配任何接入的工业项目。

---

## 功能需求 *(Mandatory)*

- **FR-001**: 系统必须通过配置属性 `platform.ai.*`（`enabled`, `base-url`, `api-key`, `model`, `timeout-seconds`, `max-tool-rounds`, `temperature`）结合 **LangChain4j `OpenAiChatModel`** 支持任意兼容 OpenAI `/chat/completions` 协议的大模型服务（本地 Ollama `http://localhost:11434/v1`、DeepSeek、Qwen、Gemini OpenAI 兼容网关等），切换模型仅需修改配置或环境变量，无需改代码。
- **FR-002**: 后端新增独立可插拔模块 `platform-ai`，基于 **LangChain4j 1.5.x (`dev.langchain4j:langchain4j` + `langchain4j-open-ai`)** 构建，严守宪章第二条自上而下依赖规范：仅允许依赖 `platform-common`、`platform-management`、`platform-tag`、`platform-storage`、`platform-alarm`、`platform-security`，严禁直接依赖采集驱动或上层 Web 模块。
- **FR-003**: `platform-ai` 注册且仅注册以下基于 `@Tool` 的行业无关只读分析工具（严禁任何写库/写 PLC 工具）：
  - `listAssets()`: 获取当前工程资产组织树路径及各资产节点下的点位数统计。
  - `searchTags(keyword, assetKeyword, semanticTag, valueType, limit)`: 按关键词、资产路径、语义标签、数据类型动态检索点位元数据及实时快照。
  - `getRealtimeValues(tagCodes)`: 批量获取指定点位的实时工程值、单位、质量码与时间戳（缓存优先，缺失时查 `tag_realtime`）。
  - `queryTagHistory(tagCodes, minutesBack)`: 查询点位在时间窗口内的历史统计与降采样时序数据，并将绘图系列登记到请求级上下文 `chartSeries`。
  - `listAlarms(status, limit)`: 查询工程活跃/近期告警事件。
- **FR-004**: 后端在 `platform-web` 提供 `GET /api/v1/ai/status` 与 `POST /api/v1/ai/chat`，所有敏感凭据（`apiKey`）严禁在响应体与审计日志中回显。
- **FR-005**: 每次 AI 对话请求记录不可变审计日志（`AI_CHAT_QUERY`），仅记录工程 ID、模式、提问摘要、工具调用名清单与耗时，不记录敏感密钥。
- **FR-006**: 前端在 `App.vue` 顶部操作区增加非侵入式“AI 助手”入口按钮，点击打开侧滑抽屉 `AiAssistantDrawer.vue`；抽屉自动绑定当前全局 `currentProjectId`，提供**完全通用化**的预设快捷提问标签、工具调用轨迹展示、以及对 `chartSeries` 自动渲染 ECharts 交互趋势图。
- **FR-007**: 当大模型尚未配置、被禁用或连接超时失败时，后端自动降级为只读本地检索（Local Fallback Summary），基于资产与点位元数据关键词匹配返回工程真实数据与明确的配置引导。

---

## 成功标准 *(Mandatory)*

### 可量化结果

- **SC-001**: 模块划分与依赖检查 100% 符合宪章 Principle I–V，`platform-ai` 无任何跨层逆向依赖，且 `platform-ai` 禁用或无外部 API Key 时主平台核心采集/监控零回归。
- **SC-002**: `platform-ai` 单元测试覆盖全部 5 个 `@Tool` 只读工具逻辑、质量码保真输出、LangChain4j `AiServices` 编排与工具轨迹收集、以及离线降级模式。
- **SC-003**: 前端 TypeScript 类型检查与 Vite 生产构建（`vue-tsc -b && vite build`）零报错通过，暗色工控与浅色工控双主题下 AI 抽屉样式清晰可读。
- **SC-004**: 文档完备性：具备符合 spec-kit 规范的 `spec.md`、`plan.md`、`contracts/ai-api.md`、`tasks.md`。

---

## 假设与范围边界

- **本次范围 (Spec 002)**: 基于 LangChain4j 的行业无关自然语言问数、实时状态问答、历史趋势查询+图表联动、活跃告警查询、OpenAI 兼容接入与优雅降级。
- **后续演进 (Spec 003)**: 基于 LangChain4j Embedding/DocumentSplitter + PostgreSQL `pgvector` / 混合检索的设备说明书知识库（RAG）以及历史相似故障告警根因分析（RCA），将在下一阶段独立规划。
