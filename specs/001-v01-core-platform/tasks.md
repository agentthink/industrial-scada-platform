# 实施任务清单: V0.1 通用工业数据平台核心闭环

**输入**: 设计文档 `/specs/001-v01-core-platform/`

**前置条件**: `plan.md`、`spec.md`、`research.md`、`data-model.md`、`contracts/api-and-events.md`

## Phase 1: 工程初始化（共享基础设施）

**目标**: 搭建 Maven 多模块骨架、Vue 3 前端骨架与本地 Docker 仿真环境

- [x] T001 创建根工程 `pom.xml`，配置 JDK 21、Spring Boot 3.3+ BOM 与全量子模块声明（`pom.xml`）
- [x] T002 [P] 创建全部后端 Maven 子模块骨架与 `pom.xml`（`platform-common`、`platform-driver-api`、`platform-driver-modbus`、`platform-driver-s7`、`platform-connection`、`platform-collector`、`platform-tag`、`platform-pipeline`、`platform-storage`、`platform-alarm`、`platform-stats`、`platform-mqtt`、`platform-management`、`platform-security`、`platform-application`、`platform-web`、`platform-bootstrap`）
- [x] T003 [P] 编写 `deploy/docker-compose.yml`，编排 PostgreSQL 16 + TimescaleDB、Redis、EMQX 及 Modbus/S7 模拟器容器（`deploy/docker-compose.yml`）
- [x] T004 [P] 初始化 Vue 3 + TypeScript + Vite + Element Plus + ECharts + `vue-grid-layout` 前端工程（`frontend/package.json`）

---

## Phase 2: 基础底座（阻塞性前置条件）

**⚠️ 关键门禁**: 所有 User Story 开发前必须完成本阶段

- [x] T005 编写 Flyway `V1__init_schema.sql`，建全核心业务表、部分唯一索引 `uq_tag_one_enabled_binding`、物理化 `tag_history` 及 TimescaleDB 超表/压缩/保留策略（`platform-bootstrap/src/main/resources/db/migration/V1__init_schema.sql`）
- [x] T006 [P] 实现 `ValueType`、`QualityCode`、`TagValue`、`TagDataBatch` 及统一异常体系（`platform-common/src/main/java/com/industrial/common/`）
- [x] T007 [P] 定义驱动 SPI：`IndustrialDriver`、`DriverDescriptor`、`DriverConfig`、`ReadAddress`、`ReadItemResult`、`ReadBatchResult` 与 `ConnectionState`（`platform-driver-api/src/main/java/com/industrial/driver/api/`）
- [x] T008 实现 JWT 认证、RBAC 权限、`DataSource` 凭证加解密工具与 `AuditLogService`（`platform-security/src/main/java/com/industrial/security/`）
- [x] T009 配置 Spring Boot 启动入口、全局异常处理、脱敏日志与 `application.yml`（`platform-bootstrap/src/main/java/com/industrial/bootstrap/`）

**检查点**: 数据库迁移、SPI 契约、公共值模型与安全审计就绪，可并行推进各 User Story

---

## Phase 3: User Story 1 - 工程配置建模、批量导入与版本发布 (Priority: P1) 🎯 MVP

**目标**: 完成 Project/Asset/Device/DataSource/Group/Tag/Binding CRUD、标准扁平表格批量导入及配置版本校验/发布/回滚

**独立验收**: 导入 100+ 点位标准 Excel 表格并发布 V1 快照，修改后发布 V2 并回滚至 V1，导出导入跨项目复用配置

- [x] T010 [P] [US1] 实现 `Project`、`AssetNode`、`DeviceInstance`、`DataSource`、`CollectGroup`、`TagDefinition` 与 `TagBinding` jOOQ/JDBC 仓储层（`platform-management/src/main/java/com/industrial/management/repository/`）
- [x] T011 [US1] 实现配置管理 CRUD 服务，包含 `DataSource` 凭证脱敏与参数校验（`platform-management/src/main/java/com/industrial/management/service/`）
- [x] T012 [US1] 基于 EasyExcel 实现标准扁平化 Excel/CSV 导入器（`StandardTagImporter`），支持逐行预校验与资产/采集组/Tag/Binding 自动创建（`platform-management/src/main/java/com/industrial/management/importer/StandardTagImporter.java`）
- [x] T013 [US1] 实现 `ConfigVersionService`：配置校验、不可变版本快照发布、回滚、JSON 导入导出及 `ConfigChangedEvent` 发布（`platform-management/src/main/java/com/industrial/management/service/ConfigVersionService.java`）
- [x] T014 [US1] 暴露工程拓扑、`/tags/import` 与 `/config/validate|publish|versions|rollback|export|import` REST 接口（`platform-web/src/main/java/com/industrial/web/controller/ManagementController.java`）

---

## Phase 4: User Story 2 - 多协议设备隔离采集与数据质量流转 (Priority: P1)

**目标**: 实现 Modbus TCP 与西门子 S7 隔离驱动、连接状态机、Group 调度采集、工程值转换与局部热更新

**独立验收**: 连接 Modbus 与 S7 模拟器验证正常采集、单点异常隔离、断线转 `COMM_LOST` 与自动重连恢复 `GOOD`

- [x] T015 [P] [US2] 实现 `ModbusTcpDriver`，支持 `HR:0`/`COIL:0`/`IR:0`/`DI:0`（0-based）及 `%MX`/`%MW` 映射，保证批量读取单点错误隔离（`platform-driver-modbus/src/main/java/com/industrial/driver/modbus/ModbusTcpDriver.java`）
- [x] T016 [P] [US2] 实现 `SiemensS7Driver`，支持 `DB`/`M`/`I`/`Q` 标准块语法与 IEC 映射，保证批量读取单点错误隔离（`platform-driver-s7/src/main/java/com/industrial/driver/s7/SiemensS7Driver.java`）
- [x] T017 [US2] 实现 `DriverRegistry`、隔离的 `ConnectionManager` 状态机及指数退避+随机抖动重连机制（`platform-connection/src/main/java/com/industrial/connection/`）
- [x] T018 [US2] 实现 `BindingResolver`、`ValueConverter`（倍率/偏移/死区）与进程内 `InMemoryTagCache`（Caffeine）（`platform-tag/src/main/java/com/industrial/tag/`）
- [x] T019 [US2] 实现 `GroupScheduler`、有界采集线程池、周期超限保护及 `ConfigChangedEvent` 局部热重载监听（`platform-collector/src/main/java/com/industrial/collector/`）

---

## Phase 5: User Story 3 - 实时监控推送、混合历史落库与外部发布 (Priority: P1)

**目标**: 实现有界消费隔离管线、Redis 异步快照、TimescaleDB 混合历史落库、WebSocket 实时订阅与 MQTT 出站缓存

**独立验收**: 5,000 点位持续采集下验证慢消费者不阻塞采集、WebSocket 节流推送、死区+60s心跳落库与 MQTT 断网缓存补发

- [x] T020 [US3] 实现 `TagDataPipeline`，为每个消费者配置独立有界 `ArrayBlockingQueue`、溢出策略与积压监控指标（`platform-pipeline/src/main/java/com/industrial/pipeline/`）
- [x] T021 [P] [US3] 实现异步 `RedisRealtimeSyncConsumer` 与 10s 周期 `PgRealtimeSyncTask`（`platform-storage/src/main/java/com/industrial/storage/realtime/`）
- [x] T022 [P] [US3] 实现 `HistoryStorageConsumer`（死区 + 质量码/布尔变化 + 60s 心跳兜底 + 批量写入）与 TimescaleDB `HistoryQueryRepository`（`platform-storage/src/main/java/com/industrial/storage/history/`）
- [x] T023 [P] [US3] 实现 `MqttOutboundPublisher`、Topic 构建器、标准 JSON 契约与本地有界磁盘离线队列（500MB/24h）（`platform-mqtt/src/main/java/com/industrial/mqtt/`）
- [x] T024 [US3] 实现带项目/Tag 权限校验与前端节流合并的 `WebSocketSubscriptionHandler`（`platform-web/src/main/java/com/industrial/web/ws/WebSocketSubscriptionHandler.java`）

---

## Phase 6: User Story 4 - 通用阈值报警、累计统计与维保寿命追踪 (Priority: P2)

**目标**: 实现阈值报警生命周期与多维统计、行业无关通用累计器（条件计时/边沿计数）与维保寿命预警/复位

**独立验收**: 验证报警触发/恢复时长/确认、重启后累计器状态恢复、维保 80% 预警与复位清零记录

- [x] T025 [P] [US4] 实现 `AlarmEvaluatorConsumer`（阈值/死区评估、自动恢复与 `duration_seconds` 计算、`category`/`dimensions` 维度支持）与 `AlarmQueryService`（`platform-alarm/src/main/java/com/industrial/alarm/`）
- [x] T026 [P] [US4] 实现 `CounterEngineConsumer`（`DURATION_WHILE`、`EDGE_COUNT`、`DELTA_SUM`）、10s `counter_snapshot` 刷盘与启动恢复（`platform-stats/src/main/java/com/industrial/stats/counter/`）
- [x] T027 [US4] 实现 `MaintenanceEvaluator`（基于 `standard_limit` 与 `base_offset` 的寿命百分比预警/报警）与维保复位留痕流程（`platform-stats/src/main/java/com/industrial/stats/maintenance/`）
- [x] T028 [US4] 暴露 `/alarms/events`、`/alarms/stats`、`/counters` 与 `/maintenance/items` REST 接口（`platform-web/src/main/java/com/industrial/web/controller/OperationsController.java`）

---

## Phase 7: User Story 5 - 预置组态视图渲染、安全审计与离线私有化交付 (Priority: P2)

**目标**: 实现视图 JSON Schema 校验与 Vue 预置监控组件渲染，以及一键离线部署、初始化、备份恢复脚本

**独立验收**: 通过视图 JSON 渲染监控页并联动实时数据，在离线环境执行一键部署与数据库/配置备份恢复演练

- [x] T029 [P] [US5] 实现视图 JSON Schema（Draft 2020-12）结构与语义校验器及运行态/诊断 API（`platform-application/src/main/java/com/industrial/application/`）
- [x] T030 [P] [US5] 开发 Vue 3 预置运行态组件（`tag-value`、`tag-status`、`trend`、`alarm-list`、`device-status`）与基础管理页面（`frontend/src/`）
- [x] T031 [US5] 编写离线 Docker 镜像导出导入脚本、数据库/配置备份恢复脚本与安装回滚运维手册（`deploy/`）

---

## Phase 8: 质量加固与整体验收

- [x] T032 [P] 补充地址解析器、`ValueConverter`、质量码状态机与 `CounterEngineConsumer` 单元测试（各模块 `src/test/java/`）
- [x] T033 [P] 接入 Actuator/Prometheus 监控指标（DataSource 状态、Group 周期超限、队列积压、DB 写入耗时）（`platform-bootstrap/`）
- [ ] T034 按 `specs/001-v01-core-platform/quickstart.md` 执行完整模拟器端到端验收测试（待本地安装 Maven 与 Docker 后执行）

## 依赖关系与执行策略

- **执行顺序**：`Phase 1` → `Phase 2` → `Phase 3 (US1)` → `Phase 4 (US2)` → `Phase 5 (US3)` → `Phase 6 (US4)` 与 `Phase 7 (US5)`（可并行） → `Phase 8`。
- **MVP 范围**：`Phase 1 ~ Phase 5`（T001–T024）即可交付完整可用的 `采集 → 管线 → 实时/历史/MQTT` 核心闭环。
