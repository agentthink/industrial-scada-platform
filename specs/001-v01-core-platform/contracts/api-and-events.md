# 接口契约摘要: V0.1 通用工业数据平台

## 1. 驱动 SPI (`platform-driver-api`)

- `IndustrialDriver`：`descriptor()`、`initialize(DriverConfig)`、`connect()`、`getConnectionState()`、`readBatch(List<ReadAddress>)`、`write(...)`（V0.1 默认禁用）、`diagnostics()`、`disconnect()`。
- 核心契约：`readBatch` 必须为每个请求的 `bindingId` 返回对应的 `ReadItemResult`；单点异常绝不允许导致整批结果丢失。

## 2. REST API (`platform-web`)

- **工程拓扑与导入**：
  - `GET/POST /api/v1/projects`
  - `GET/POST/PUT/DELETE /api/v1/projects/{projectId}/assets`
  - `GET/POST/PUT/DELETE /api/v1/projects/{projectId}/devices`
  - `GET/POST/PUT/DELETE /api/v1/projects/{projectId}/datasources`
  - `GET/POST/PUT/DELETE /api/v1/projects/{projectId}/groups`
  - `GET/POST/PUT/DELETE /api/v1/projects/{projectId}/tags`
  - `POST /api/v1/projects/{projectId}/tags/import`（标准扁平 Excel/CSV 批量导入，支持预校验）
  - `GET/POST/PUT/DELETE /api/v1/projects/{projectId}/bindings`
- **配置生命周期**：
  - `POST /api/v1/projects/{projectId}/config/validate`
  - `POST /api/v1/projects/{projectId}/config/publish`
  - `GET /api/v1/projects/{projectId}/config/versions`
  - `POST /api/v1/projects/{projectId}/config/versions/{versionNo}/rollback`
  - `GET/POST /api/v1/projects/{projectId}/config/export|import`
- **数据、报警、统计与维保**：
  - `GET /api/v1/tags/{tagId}/realtime`
  - `GET /api/v1/tags/{tagId}/history?from=&to=&interval=`
  - `GET /api/v1/alarms/events`、`POST /api/v1/alarms/events/{id}/ack`、`GET /api/v1/alarms/stats`
  - `GET/POST /api/v1/projects/{projectId}/counters`
  - `GET/POST /api/v1/projects/{projectId}/maintenance/items`、`POST .../reset`
  - `GET/POST /api/v1/views`（基于 JSON Schema Draft 2020-12 校验）

## 3. WebSocket 实时订阅协议

- 客户端鉴权后发送 `SUBSCRIBE`：`{"type":"SUBSCRIBE","requestId":"...","projectId":"...","tagIds":[...]}`。
- 服务端节流推送 `TAG_DATA`：`{"type":"TAG_DATA","requestId":"...","timestamp":"...","values":[{"tagId":"...","value":35.6,"quality":"GOOD","receivedTimestamp":"..."}]}`。

## 4. MQTT 出站契约

- Topic 规范：
  - `industrial/v1/{tenantId}/{projectId}/datasources/{dataSourceId}/groups/{groupId}/telemetry`
  - `industrial/v1/{tenantId}/{projectId}/tags/{tagId}/state`（Retain）
  - `industrial/v1/{tenantId}/{projectId}/alarms/events`（QoS 1）
  - `industrial/v1/{tenantId}/{projectId}/platform/status`（Retain）
- Payload 必须包含 `schemaVersion`、`messageId`（用于下游幂等去重）、UTC ISO-8601 `timestamp`、`quality`、`rawValue`、`engineeringValue`。
