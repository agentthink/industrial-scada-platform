<!--
同步影响报告 (Sync Impact Report):
- 版本变更: 1.0.0 -> 1.0.1 (中文化修订)
- 修改原则: 将原则 I–V 及约束/治理章节完整本地化为中文
- 新增章节: 无
- 删除章节: 无
- 待办事项: 无
-->

# 通用工业数据平台 (Industrial Platform) 项目宪章

## 核心原则

### I. 行业无关内核与配置优先（Industry-Agnostic Kernel & Configuration-First）

平台内核必须（MUST）保持 100% 行业无关。任何特定行业的业务概念（如门机、包装线、暖通空调工艺流程等）严禁硬编码进核心数据库表结构、驱动 SPI 或数据管线消费者中。所有业务层级必须通过 `Asset` 资产树建模，多维分类通过 `Tag.semantic_tags` / `dimensions` 表达，行业业务逻辑通过通用原语（累计器 Counter、事件帧 Event Frame、维保项 Maintenance Item、组态视图 JSON Schema 与行业模板包）配置化实现。

### II. 严格自上而下的模块化单体与驱动隔离（Modular Monolith & Driver Isolation）

模块依赖方向必须（MUST）严格自上而下（`web -> application -> management/tag -> pipeline -> storage/alarm/mqtt`，`collector -> driver-api`）。`platform-driver-api` 严禁依赖 Spring MVC、数据库、报警或组态模块。协议驱动严禁持有业务 `Tag` 状态，也严禁直接写入存储、Redis 或 WebSocket。每个 `DataSource` 必须拥有独立隔离的驱动实例、连接状态与生命周期，严禁跨设备共享可变连接对象。

### III. 数据质量保真与管线隔离（Data Quality, Fidelity & Pipeline Isolation）

每个采集点位必须（MUST）显式携带 `rawValue`、`engineeringValue`、`valueType`、`quality`（`GOOD`、`UNCERTAIN`、`BAD`、`COMM_LOST`、`TIMEOUT`、`STALE`、`DISABLED`）、`sourceTimestamp` 与 `receivedTimestamp`。通信失败或 `null` 值严禁被强制转换为 `0` 或伪装成 `GOOD`。采集线程必须通过有界队列与慢消费者（历史落库、MQTT 发布、报警评估）隔离，并具备明确的溢出策略与可观测指标。

### IV. 默认安全与全链路可审计（Safety-by-Default & Full Auditability）

V0.1 阶段默认关闭（MUST）通用 PLC 写入能力；未来任何写控制能力必须通过显式权限、联锁校验、白名单与审计控制。`DataSource` 敏感凭证必须加密落库且严禁明文打印到日志。所有配置变更、发布、回滚、驱动启停与报警确认操作必须写入不可变审计日志。配置发布必须先校验通过并生成不可变版本快照，支持随时回滚。

### V. 运维简洁性与私有化交付就绪（Operational Simplicity & On-Premise Readiness）

V0.1 必须（MUST）作为单机可部署的模块化单体交付，底层依托 PostgreSQL 16+（含 TimescaleDB）、Redis（异步快照同步）与可选内置 EMQX，避免过早引入微服务或分布式消息中间件（Kafka/RocketMQ）。采集调度（`Group`）、历史落库策略（`History Policy`）与前端刷新节流必须保持解耦。所有功能在接入现场真实 PLC 之前，必须先通过协议模拟器完成端到端闭环验证。

## 技术栈与工程约束

- **V0.1 目标规模**：单项目 1~20 台设备、500~5,000 个 Tag、主流采集周期 500ms~1s、历史保留 1 年。
- **后端技术栈**：JDK 21、Spring Boot 3.3+、Spring JDBC / jOOQ、基于 PLC4X / Netty 的 Modbus TCP 与西门子 S7 驱动、进程内 Caffeine 热路径缓存、EasyExcel 标准扁平表格批量导入。
- **数据库与时序存储**：单实例 PostgreSQL 16+ + TimescaleDB（`tag_history` 超表，物理化 `numeric_value` 列，7 天 Chunk、列式压缩与保留策略；不支持插件时降级为原生按月分区）。Flyway/Liquibase 数据库迁移必须保持事务性与可追溯性。
- **前端技术栈**：Vue 3、TypeScript、Vite、Element Plus、ECharts、`vue-grid-layout`。
- **协议地址规范**：Modbus 统一采用 `前缀:0-based偏移`（`HR:0`、`COIL:0`、`IR:0`、`DI:0`）；S7 采用标准块语法（`DB1.DBX0.0`、`DB1.DBD4`、`M0.0`）；适配层支持 `%MX`、`%MW`、`%IX`、`%QX` 等 IEC 61131-3 地址映射。

## 开发工作流与质量门禁

- **分支模型（Git Flow）**：采用 `master`（生产发布基线）、`develop`（集成分支）、`feature/*`（特性开发，如 `feature/001-v01-core-platform`）、`release/*`（预发布测试与修复）与 `hotfix/*`（线上紧急缺陷修复）分离模型。
- **规格驱动交付**：所有里程碑均遵循 `.specify/` 与 `specs/` 下的 `宪章 -> 规格 -> 计划 -> 任务 -> 实施` 流程。
- **测试与验收**：驱动 SPI、地址解析器、工程值转换/死区/质量码状态机、管线背压必须具备单元测试；端到端采集至存储/WebSocket/MQTT 闭环必须在 Docker 化的 Modbus/S7 模拟器上验证通过后再进行现场试点。
- **代码质量**：杜绝重复逻辑，提取公共辅助类；保持现有文档与注释完整性。

## 治理规则

本宪章效力高于任何临时性实现决策。任何修订均需更新 `.specify/memory/constitution.md`，按语义化版本规则递增版本号（`MAJOR`：原则移除或重定义；`MINOR`：新增原则或实质性扩展；`PATCH`：措辞澄清或中文化调整），并在文件顶部附带同步影响报告。所有架构评审、设计方案与代码合并均须核验对原则 I–V 的遵循情况；若存在合理例外，必须记录于架构决策记录（ADR）中。

**版本**: 1.0.1 | **批准日期**: 2026-11-28 | **最近修订**: 2026-11-29
