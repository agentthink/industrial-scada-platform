# 通用工业数据平台 (Industrial Data Platform)

[![License](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](LICENSE)
[![Java](https://img.shields.io/badge/Java-17%2B-orange.svg)](pom.xml)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.3.5-brightgreen.svg)](pom.xml)
[![Vue](https://img.shields.io/badge/Vue-3.5-42b883.svg)](frontend/package.json)

[English](README.en.md) | 简体中文

## 项目简介

**通用工业数据平台**是一个**行业无关**的工业设备数据采集、时序存储、告警维保与组态监控平台。平台采用模块化单体（Modular Monolith）架构与 SPI 驱动隔离机制，支持多协议 PLC 接入、高吞吐管线异步分发、标准 Excel 点表导入、配置版本快照回滚以及运行/工程双模式 Web 控制台，适用于离散制造、港口机械、过程工业及私有化离线交付场景。

## 核心特性

- **行业无关内核与配置优先**：平台核心不硬编码任何行业设备，通过标准扁平化 Excel（资产路径、语义标签、数据源、采集分组、Tag 编码、物理地址、缩放/偏移等）即可快速建模上线；异构点表可通过外置脚本（如 `deploy/scripts/convert_crane_excel.py`）适配转换。
- **多协议驱动与 Modbus 块聚合分包**：基于 Apache PLC4X 与标准 SPI（`IndustrialDriver`）实现 `Modbus TCP` 与 `Siemens S7` 驱动；Modbus 驱动内置连续寄存器块聚合分包（`maxGapWords` / `maxPacketWords`）、支持 `%MX` 按保持寄存器字内位解包（`iecMxAsHoldingBit`），并对异常地址进行隔离保护。
- **全链路质量码保真**：内置 `GOOD`（正常）、`STALE`（未更新）、`COMM_LOST`（通信中断）、`TIMEOUT`（读取超时）、`BAD`（点位异常）、`DISABLED`（已停用）质量码体系，前端提供直观中文状态标签与图例说明。
- **混合存储与异步管线**：采集数据通过内存异步管线并发投递至 PostgreSQL / TimescaleDB（历史时序）、Redis（实时缓存）、WebSocket 推送、告警评估、通用累计器/维保追踪与 MQTT 断网续传队列。
- **配置版本快照与一键回滚**：支持校验、发布配置快照（`config/publish`）及历史版本一键回滚（`config/versions/{versionNo}/rollback`）。
- **双模式工业风前端**：采用深海蓝顶栏切换 **「运行工作台」**（资产运行监控、组态画面、实时趋势、报警与维保）与 **「工程配置」**（点表与资产模型、设备与数据源、组态设计器、发布与管线诊断），支持浅色工控风与深空暗黑 SCADA 模式一键切换。
- **AI 智能问数与趋势分析助手（LangChain4j）**：内置行业无关只读分析引擎（支持本地 Ollama 及兼容 OpenAI 协议的云端模型零代码切换，未配置模型时自动降级为本地只读检索），支持自然语言资产排查、实时数值与质量码诊断、告警查询及内联 ECharts 历史趋势曲线绘制。

## 界面预览

### 1. 资产运行监控（深空暗黑 SCADA 模式）
按资产拓扑树自动聚合点位，支持语义标签过滤、微仪表模拟量卡片、开关量指示墙与实时趋势联动：

![资产运行监控](docs/images/asset-monitor.jpg)

### 2. 多点位实时与历史趋势对比（浅色工控风）
左侧按资产筛选并多选点位，右侧联动 ECharts 展示实时与历史时序曲线：

![实时与历史趋势](docs/images/trends-light.jpg)

### 3. 点表与资产模型管理
支持标准 Excel 批量导入、资产树层级浏览、WebSocket 实时工程值回显、中文分页检索与中文状态图例：

![点表与资产模型](docs/images/tags-browser.png)

### 4. 设备数据源与版本发布回滚
管理协议数据源与采集调度组，支持配置校验、热发布与历史版本一键回滚：

![设备与数据源](docs/images/devices-config.jpg)

### 5. 数据管线消费链路诊断
实时观测 `pg-realtime-sync`、`redis-realtime-sync`、`history-storage`、`mqtt-outbound`、`counter-engine`、`websocket-push`、`alarm-evaluator` 7 条消费链路的队列积压与吞吐：

![发布与管线诊断](docs/images/pipeline-diagnostics.png)

### 6. AI 智能问数与趋势分析助手（LangChain4j）
点击顶栏 **「✦ AI 助手」** 即可针对当前工程执行自然语言资产排查、实时质量码诊断、告警查询与 ECharts 历史趋势曲线绘制（未配置大模型时自动启用本地只读检索降级）：

![AI 智能问数助手](docs/images/ai-assistant.png)

## 模块架构（18 个 Maven 模块 + 前端）

```text
├── platform-common/             # 核心领域模型（TagValue、QualityCode、ValueType 等）
├── platform-driver-api/         # 驱动 SPI 接口规范（IndustrialDriver、ReadBatchResult 等）
├── platform-driver-modbus/      # Modbus TCP 驱动（块聚合分包、位解包、地址隔离）
├── platform-driver-s7/          # 西门子 S7 协议驱动
├── platform-connection/         # 驱动注册中心与连接生命周期管理
├── platform-tag/                # 内存 Tag 缓存与工程值缩放转换（ValueConverter）
├── platform-pipeline/           # 异步多消费者数据分发管线与背压监控
├── platform-collector/          # 按采集分组调度的并发采集引擎
├── platform-storage/            # PostgreSQL / TimescaleDB 时序持久化与 Redis 实时同步
├── platform-alarm/              # 阈值/状态告警评估与事件确认
├── platform-stats/              # 通用累计器（Counter）与设备维保寿命追踪
├── platform-mqtt/               # MQTT 出站发布与本地磁盘断网缓存
├── platform-security/           # JWT 认证、凭证加密与全链路审计日志
├── platform-management/         # 工程/资产/数据源/点表管理、Excel 导入与配置版本发布
├── platform-application/        # 运行态视图配置与业务编排服务
├── platform-ai/                 # LangChain4j 只读 AI 问数、Tool Calling 与趋势分析引擎
├── platform-web/                # RESTful API 与 WebSocket 实时订阅端点（/ws/telemetry）
├── platform-bootstrap/          # Spring Boot 启动入口、Flyway 迁移与指标暴露
├── frontend/                    # Vue 3 + TypeScript + Element Plus + ECharts 前端
└── deploy/                      # Docker 部署编排、备份恢复脚本、转换与仿真工具
```

## 快速开始

### 前置依赖

- **JDK 17+**
- **Maven 3.8+**
- **Node.js 18+**
- **PostgreSQL 14+**（推荐搭配 **TimescaleDB**）
- **Redis 6+**
- **Python 3.10+**（可选，用于运行标准点表转换脚本或内置 Modbus TCP 仿真器）

### 1. 准备数据库与本地配置

创建数据库 `industrial_platform` 后，可通过环境变量或新建 git 忽略的 `platform-bootstrap/src/main/resources/application-local.yml` 覆盖默认配置（参见 `application.yml`）：

```yaml
spring:
  datasource:
    url: jdbc:postgresql://localhost:5432/industrial_platform
    username: postgres
    password: your_password
  data:
    redis:
      host: localhost
      port: 6379
```

> 首次启动后端时，Flyway 会自动执行 `platform-bootstrap/src/main/resources/db/migration` 下的建表迁移。

### 2. 启动后端

```bash
# 编译全量模块
mvn clean install -DskipTests

# 启动 Spring Boot 主程序（默认端口 8080）
cd platform-bootstrap
mvn spring-boot:run
```

### 3. 启动前端

```bash
cd frontend
npm install
npm run dev
```

浏览器访问 `http://localhost:5173`（前端 Vite 代理会将 `/api` 与 `/ws` 转发至 `http://localhost:8080`）。

### 4. 无硬件快速体验（内置仿真器 + 标准点表）

如果没有真实 PLC，可直接用仓库自带的零依赖 Modbus TCP 仿真器联调：

```bash
# 1. 启动本地 Modbus TCP 仿真器（监听 127.0.0.1:5020）
python deploy/scripts/modbus_sim.py --host 127.0.0.1 --port 5020
```

随后在前端 **工程配置** 中创建工程、设备与 `MODBUS_TCP` 数据源（`127.0.0.1:5020`，如需 `%MX` 字内解包可配置 `iecMxAsHoldingBit: true`），导入 `deploy/samples/crane-standard-tags.xlsx` 并发布配置，即可在 **运行工作台 -> 资产运行监控** 中查看实时数据与趋势曲线。

### 5. 开启 AI 智能问数助手（可选）

平台默认以**本地只读检索降级模式**启动（`platform.ai.enabled: false`），点击顶栏 **「✦ AI 助手」** 即可检索资产、点位与近期趋势。如需开启完整大模型推理，可在 `application-local.yml` 或环境变量中配置任意 OpenAI 兼容服务：

```yaml
platform:
  ai:
    enabled: true
    # 本地 Ollama 示例：http://localhost:11434/v1（免 API Key）
    # 云端模型示例（如 DeepSeek）：https://api.deepseek.com/v1
    base-url: http://localhost:11434/v1
    api-key: ${PLATFORM_AI_API_KEY:}
    model: qwen2.5:7b
```

### 6. Docker 部署与运维

私有化及离线打包脚本位于 `deploy/`，详见 [deploy/README.md](deploy/README.md)。

## 开源协议

本项目基于 [Apache License 2.0](LICENSE) 协议开源。
