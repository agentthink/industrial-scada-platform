# 实施计划: V0.1 通用工业数据平台核心闭环

**分支**: `001-v01-core-platform` | **日期**: 2026-11-29 | **规格**: [spec.md](file:///D:/work/industrial-platform/specs/001-v01-core-platform/spec.md)

**输入**: 功能规格说明 `/specs/001-v01-core-platform/spec.md`

## 摘要

构建面向客户现场私有化部署的通用工业数据平台 V0.1 核心闭环：采用 **Java 模块化单体（JDK 21 + Spring Boot 3.3+）+ Vue 3 前端 + PostgreSQL 16/TimescaleDB + Redis + 可选 EMQX**，建立 `DataSource → Group → Binding → TagValue → Pipeline → Consumer` 稳定数据内核，覆盖 Modbus TCP / 西门子 S7 隔离采集、质量码流转、混合历史存储、WebSocket 实时推送、MQTT 出站、通用阈值报警、通用累计器/维保寿命追踪以及预置组态 Runtime 与离线交付。

## 技术上下文

**开发语言与版本**: Java 21（后端），TypeScript 5.x + Vue 3.4+（前端）

**核心依赖**:
- 后端：Spring Boot 3.3+、Spring JDBC / jOOQ、Flyway、Caffeine、Spring Data Redis、Eclipse Paho / HiveMQ MQTT Client、Apache PLC4X / Netty（Modbus TCP 与 S7 驱动）、EasyExcel、Jackson、Spring Security（JWT）
- 前端：Vite、Element Plus、ECharts、`vue-grid-layout`、Pinia

**存储方案**:
- 关系配置与历史时序：PostgreSQL 16+ + TimescaleDB 扩展（`tag_history` 超表，物理化 `numeric_value` 列，7 天 Chunk、列式压缩与自动过期清理；无插件环境降级为原生按月分区）
- 热路径实时缓存：进程内 Caffeine / `ConcurrentHashMap`（采集/报警/WebSocket/统计的权威热路径）+ 异步批量同步 Redis + 10s 低频同步 PG `tag_realtime`
- MQTT 离线缓存：本地有界磁盘队列（默认上限 500MB / 24h）

**测试手段**: JUnit 5、Mockito、Testcontainers（PostgreSQL/TimescaleDB、Redis）、Docker 化 Modbus/S7 模拟器、Vitest

**目标运行平台**: Linux 服务器 / 工控机（Docker Compose 离线部署），Windows/Linux 本地开发环境

**项目形态**: Web 应用（Java Maven 多模块单体后端 + Vue 3 SPA 前端）

**性能目标**: 单项目 1~20 台设备、500~5,000 个 Tag、500ms~1s 主流采集周期、调度准点率 ≥ 99%、7 天历史趋势查询 < 2s

**约束条件**: 单机私有化部署；严格自上而下模块依赖；V0.1 PLC 默认只读；有界消费队列隔离（慢消费者不阻塞采集）；内核 0% 行业定制逻辑

**工程规模**: 17 个 Maven 子模块（含启动器与业务模块）+ 1 个 Vue 前端工程 + `deploy/` 离线交付包

## 宪章合规性检查

- [x] **原则 I（行业无关内核）**：核心表与模块仅使用 `Asset`、`Tag.semantic_tags`、`Counter`、`MaintenanceItem` 与 `dimensions jsonb`，无任何行业专有表或字段。
- [x] **原则 II（模块化单体与驱动隔离）**：`platform-driver-api` 零 Spring MVC/DB/UI 依赖；每个 `DataSource` 独立持有驱动实例。
- [x] **原则 III（数据质量与管线隔离）**：`TagValue` 强制包含 `QualityCode` 与双时间戳；`History`/`Alarm`/`MQTT`/`WebSocket` 通过有界队列与采集线程隔离。
- [x] **原则 IV（默认安全与审计）**：V0.1 默认关闭 PLC 写入；凭证加密存储；REST/WS/MQTT 鉴权；`audit_log` 记录关键变更与发布。
- [x] **原则 V（运维简洁与私有化就绪）**：单实例 PG+TimescaleDB、进程内事件总线、先过模拟器闭环再试点真实 PLC。

## 工程目录结构

### 文档目录（当前特性）

```text
specs/001-v01-core-platform/
├── plan.md              # 本实施计划
├── research.md          # Phase 0 技术选型调研结论
├── data-model.md        # Phase 1 领域实体与 DDL 摘要
├── quickstart.md        # Phase 1 端到端模拟器验收指南
├── contracts/           # Phase 1 SPI、REST、WS、MQTT 契约
│   └── api-and-events.md
└── tasks.md             # Phase 2 可执行任务清单
```

### 源码目录（仓库根目录）

```text
industrial-platform/
├── pom.xml                      # 父工程 POM（JDK 21、Spring Boot 3.3 BOM）
├── platform-bootstrap/          # Spring Boot 启动入口、装配、Flyway、全局配置
├── platform-common/             # 通用值模型、ValueType、QualityCode、异常定义
├── platform-security/           # 用户、角色、JWT 鉴权、凭证加解密、audit_log
├── platform-management/         # 项目、资产、设备、数据源、Tag、表格导入、版本快照
├── platform-driver-api/         # IndustrialDriver SPI、ReadBatchResult、DriverDescriptor
├── platform-driver-s7/          # 西门子 S7 协议驱动实现
├── platform-driver-modbus/      # Modbus TCP 协议驱动实现
├── platform-connection/         # 连接管理、驱动注册表、指数退避重连状态机
├── platform-collector/          # Group 调度器、有界采集线程池、Binding 解析
├── platform-tag/                # Tag 注册表、工程值转换/死区、进程内 Tag 缓存
├── platform-pipeline/           # TagDataBatch、进程内事件总线、有界消费队列
├── platform-storage/            # Redis 异步同步、TimescaleDB 历史读写与保留清理
├── platform-alarm/              # 报警规则评估、报警生命周期事件、多维统计
├── platform-stats/              # 通用累计器（条件计时/边沿计数）与维保寿命追踪
├── platform-mqtt/               # MQTT 出站发布、有界磁盘缓存、标准 JSON 契约
├── platform-application/        # 趋势查询、视图 JSON Schema 校验、运行态与诊断 API
├── platform-web/                # REST 控制器、WebSocket 订阅推送处理器
├── frontend/                    # Vue 3 + TS + Vite + Element Plus + ECharts + vue-grid-layout
└── deploy/                      # docker-compose.yml、模拟器配置、离线打包与备份恢复脚本
```

## 复杂度跟踪

无宪章违规项，全部设计符合单机模块化单体简洁性原则。
