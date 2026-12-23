# 任务清单：AI 自然语言问数与趋势分析助手 (002-ai-query-assistant)

**输入**: `specs/002-ai-query-assistant/` (`spec.md`, `plan.md`, `contracts/ai-api.md`)

---

## Phase 1: 模块脚手架与 LangChain4j 集成 (Setup & Foundational)

- [x] T001 在根目录 `pom.xml` 引入 `langchain4j-bom:1.5.0` 与 `<module>platform-ai</module>`，新建 `platform-ai/pom.xml`（依赖 `langchain4j`、`langchain4j-open-ai` 及下层只读模块），并将 `platform-ai` 接入 `platform-web/pom.xml`
- [x] T002 实现配置绑定类 `platform-ai/src/main/java/com/industrial/ai/config/AiProperties.java`（及 `AiConfig.java`）并在 `platform-bootstrap/src/main/resources/application.yml` 增加 `platform.ai.*` 默认配置
- [x] T003 [P] 定义 AI 模块请求/响应/工具轨迹/图表序列 DTO `platform-ai/src/main/java/com/industrial/ai/model/AiModels.java`

---

## Phase 2: 行业无关 LangChain4j 只读 `@Tool` 工具链与服务编排

- [x] T004 [US1][US2][US3] 实现 `platform-ai/src/main/java/com/industrial/ai/tools/PlatformQueryTools.java`，通过 `@Tool` / `@P` 暴露 `listAssets`、`searchTags`、`getRealtimeValues`（缓存+`tag_realtime` 降级与质量码保真）、`queryTagHistory`（统计汇总+`chartSeries` 采集）和 `listAlarms`
- [x] T005 [US1][US2][US3] 实现 `platform-ai/src/main/java/com/industrial/ai/service/AiAssistantService.java`，通过 LangChain4j `OpenAiChatModel` + `AiServices`（支持对话历史注入、`maxSequentialToolsInvocations`、`Result<String>.toolExecutions()` 提取）、只读审计日志与无模型/断网下的本地检索降级
- [x] T006 [US1][US2][US3] 实现 `platform-web/src/main/java/com/industrial/web/controller/AiAssistantController.java`，暴露 `GET /api/v1/ai/status` 与 `POST /api/v1/ai/chat`

---

## Phase 3: 前端通用型 AI 助手抽屉与 ECharts 图表联动

- [x] T007 [US1][US2] 在 `frontend/src/api/platform.ts` 中新增 `aiStatus`、`aiChat` 方法及相关 TypeScript 类型定义
- [x] T008 [US1][US2][US3] 创建 `frontend/src/components/AiAssistantDrawer.vue` 与 `AiTrendChart.vue`，实现行业无关预设快捷提问、工具调用轨迹标签、点位质量芯片展示及多系列 `chartSeries` 的 ECharts 自适应深/浅色折线图渲染
- [x] T009 [US1] 修改 `frontend/src/App.vue`，在顶部工具栏增加“AI 助手”入口并挂载 `AiAssistantDrawer`（绑定 `currentProjectId` 与当前主题模式）

---

## Phase 4: 验证与交付 (Verification)

- [x] T010 [P] 编写单元测试 `PlatformQueryToolsTest.java` 与 `AiAssistantServiceTest.java`
- [x] T011 执行前后端编译/构建与测试验证并记录结果
