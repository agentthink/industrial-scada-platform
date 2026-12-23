# 接口与工具契约：AI 自然语言问数助手 (Spec 002)

## 1. REST API 契约

### 1.1 `GET /api/v1/ai/status`
查询 AI 助手启用状态、引擎类型与脱敏配置信息（严禁返回 `apiKey`）。

**Response 200 JSON**:
```json
{
  "enabled": true,
  "configured": true,
  "mode": "LLM",
  "engine": "LangChain4j (OpenAI-Compatible)",
  "baseUrl": "http://localhost:11434/v1",
  "model": "qwen2.5:7b"
}
```
> 当未配置模型或关闭 LLM 时，`mode` 为 `"LOCAL_FALLBACK"`，系统仍可提供本地只读关键词检索。

---

### 1.2 `POST /api/v1/ai/chat`
提交自然语言问题并在当前工程上下文内通过 LangChain4j `AiServices` 完成只读 `@Tool` 分析。

**Request JSON**:
```json
{
  "projectId": "11111111-1111-1111-1111-111111111111",
  "question": "帮我看看当前工程有哪些资产，以及各核心模拟量最近1小时的趋势",
  "history": [
    { "role": "user", "content": "..." },
    { "role": "assistant", "content": "..." }
  ]
}
```

**Response 200 JSON**:
```json
{
  "reply": "...",
  "mode": "LLM",
  "model": "qwen2.5:7b",
  "latencyMs": 842,
  "toolCalls": [
    { "name": "listAssets", "arguments": "{}", "summary": "返回资产树节点统计" },
    { "name": "queryTagHistory", "arguments": "{\"tagCodes\":[\"...\"],\"minutesBack\":60}", "summary": "返回趋势系列" }
  ],
  "referencedTags": [
    {
      "tagId": "...",
      "tagCode": "...",
      "tagName": "...",
      "unit": "...",
      "value": 38.73,
      "quality": "GOOD",
      "timestamp": "2026-12-13T13:10:00Z"
    }
  ],
  "chartSeries": [
    {
      "tagId": "...",
      "tagCode": "...",
      "tagName": "...",
      "unit": "...",
      "points": [
        { "ts": "2026-12-13T12:10:00Z", "value": 41.2 },
        { "ts": "2026-12-13T12:11:00Z", "value": 39.5 }
      ]
    }
  ]
}
```

---

## 2. LangChain4j `@Tool` 只读工具契约

| `@Tool` 方法 | 参数 (`@P`) | 返回摘要内容 | 安全与限制 |
| :--- | :--- | :--- | :--- |
| `listAssets` | 无（`projectId` 由会话工具实例锁定） | 资产树完整层级路径（动态拼接 `parentId`）及每节点点位数统计 | 只读，按 `sortNo` 排序 |
| `searchTags` | `keyword?`, `assetKeyword?`, `semanticTag?`, `valueType?`, `limit?` | 点位清单（`tagId`, `tagCode`, `tagName`, `assetPath`, `valueType`, `unit`, `semanticTags`, `currentValue`, `quality`） | `limit` 上限 30，避免上下文溢出 |
| `getRealtimeValues` | `tagCodes` (上限 20) | 最新实时值、单位、`quality`、`sourceTimestamp`、`receivedTimestamp`、`errorCode` | `InMemoryTagCache` 优先，缺失时查 `tag_realtime` |
| `queryTagHistory` | `tagCodes` (上限 6), `minutesBack?` (默认 60, 最大 10080) | 向 LLM 返回统计摘要（`count`, `min`, `max`, `avg`, `latest`），向请求上下文 `chartSeries` 注入降采样曲线点 | 根据时间跨度自动选择原始点或分桶聚合，单序列 <= 120 点 |
| `listAlarms` | `status?` (`ACTIVE`/`ACK`/`CLEARED`), `limit?` (默认 20, 上限 50) | 告警事件列表含点位名称/编码、级别、消息、状态与发生时间 | 只读，严禁自动确认或清除告警 |
