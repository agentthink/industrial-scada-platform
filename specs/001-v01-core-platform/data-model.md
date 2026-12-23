# 数据模型摘要: V0.1 通用工业数据平台

完整 PostgreSQL/TimescaleDB 建表语句见 [通用工业数据平台_V1.0_技术架构基线.md](file:///D:/work/industrial-platform/通用工业数据平台_V1.0_技术架构基线.md) 第 7.2 节，并将固化为 Flyway `V1__init_schema.sql`。

## 核心实体关系

```text
sys_project (1) ──< asset_node (N, 自关联树形资产结构)
sys_project (1) ──< device_instance (N) >── asset_node (0..1)
device_instance (1) ──< data_source (N)
data_source (1) ──< collect_group (N)
sys_project (1) ──< tag_definition (N) >── asset_node (0..1)
tag_definition (1) ──< tag_binding (N, 通过部分唯一索引限制最多 1 个启用绑定) >── data_source & collect_group
tag_definition (1) ──< tag_realtime (0..1)
tag_definition (1) ──< tag_history (N, TimescaleDB 超表)
tag_definition (1) ──< alarm_rule (N) ──< alarm_event (N)
tag_definition (1) ──< counter_definition (N) ──< counter_snapshot (1)
tag_definition (1) ──< maintenance_item (N) ──< maintenance_record (N)
sys_project (1) ──< project_config_version (N)
sys_project (0..1) ──< audit_log (N)
```

## 关键约束与状态规则

1. **Tag 来源类型（`tag_source_type`）**：`DEVICE`、`COUNTER`、`DERIVED`（V0.2）、`CONSTANT`、`MANUAL`。
2. **单启用绑定约束**：通过 `uq_tag_one_enabled_binding ON tag_binding(tag_id) WHERE enabled = true` 保证。
3. **质量码枚举**：`GOOD`、`UNCERTAIN`、`BAD`、`COMM_LOST`、`TIMEOUT`、`STALE`、`DISABLED`。
4. **连接状态机**：`IDLE -> CONNECTING -> CONNECTED <-> READING -> DISCONNECTED -> BACKOFF -> CONNECTING`。
5. **物理化历史数值列**：数值与布尔型（`0/1`）统一写入 `numeric_value double precision`；仅字符串/复杂类型使用 `text_value` / `extra_value jsonb`。
6. **行业无关扩展**：`semantic_tags`、`metadata` 与 `dimensions` 均采用 `jsonb` 存储，按需建 GIN 索引。
