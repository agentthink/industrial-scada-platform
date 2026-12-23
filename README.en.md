# Industrial Data Platform

[![License](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](LICENSE)
[![Java](https://img.shields.io/badge/Java-17%2B-orange.svg)](pom.xml)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.3.5-brightgreen.svg)](pom.xml)
[![Vue](https://img.shields.io/badge/Vue-3.5-42b883.svg)](frontend/package.json)

English | [简体中文](README.md)

## Overview

**Industrial Data Platform** is an **industry-agnostic** modular platform for industrial PLC data acquisition, time-series storage, alarm & maintenance tracking, and SCADA monitoring. Built on a Modular Monolith architecture with an SPI-isolated driver layer, it supports multi-protocol device connectivity, asynchronous multi-consumer pipelines, flat Excel tag bulk-import, versioned config snapshots with rollback, and a dual-mode Vue 3 console.

## Key Features

- **Industry-Agnostic Core & Config-First Modeling**: No industry-specific logic in the platform core. Model any facility using asset trees, semantic tags, collection groups, and standard flat Excel sheets (external adapter scripts such as `deploy/scripts/convert_crane_excel.py` handle custom vendor templates).
- **SPI Drivers & Modbus Block Aggregation**: Built-in `Modbus TCP` and `Siemens S7` drivers via Apache PLC4X and `IndustrialDriver` SPI. Supports contiguous register block planning (`maxGapWords` / `maxPacketWords`), `%MX` bit-in-word unpacking (`iecMxAsHoldingBit`), and isolated invalid-address error handling.
- **End-to-End Data Quality Tracking**: Preserves `GOOD`, `STALE`, `COMM_LOST`, `TIMEOUT`, `BAD`, and `DISABLED` quality codes from driver acquisition through WebSocket push and storage.
- **Hybrid Storage & Async Pipeline**: Fans out collected batches concurrently to PostgreSQL / TimescaleDB (history), Redis (live cache), WebSocket telemetry push (`/ws/telemetry`), alarm evaluation, runtime counters/maintenance tracking, and MQTT outbound with bounded disk buffering.
- **Versioned Config Snapshots & Rollback**: Validate, publish (`config/publish`), and roll back project configurations (`config/versions/{versionNo}/rollback`).
- **Dual-Mode Industrial Web UI**: Top-bar switcher separating **Runtime Workspace** (Asset Monitor, SCADA Canvas, Trends, Alarms & Maintenance) from **Engineering Gateway** (Tags & Assets, Devices & DataSources, Canvas Designer, Pipeline Diagnostics), with light industrial-blue and dark SCADA themes.
- **AI Query & Trend Assistant (LangChain4j)**: Built-in industry-agnostic read-only analysis engine supporting seamless switching between local Ollama and OpenAI-compatible cloud models (with automatic local rule-based fallback), enabling natural-language asset discovery, live value/quality inspection, alarm querying, and inline ECharts trend rendering.

## Screenshots

### 1. Asset Runtime Monitor (Dark SCADA Theme)
Automatically aggregates tags by asset topology, with semantic tag filtering, micro-gauge analog cards, grouped LED status walls, and live trend charts:

![Asset Runtime Monitor](docs/images/asset-monitor.jpg)

### 2. Multi-Tag Real-Time & Historical Trends (Light Industrial Theme)
Filter by asset and select multiple tags for synchronized ECharts time-series comparison:

![Real-Time and Historical Trends](docs/images/trends-light.jpg)

### 3. Tag Browser & Asset Model
Bulk import flat Excel sheets, browse asset hierarchies, paginate large tag tables, and inspect live engineering values and quality states:

![Tag Browser](docs/images/tags-browser.png)

### 4. Devices, DataSources & Versioned Releases
Manage protocol datasources and collection groups with config validation, hot publish, and one-click rollback:

![Devices and Config Releases](docs/images/devices-config.jpg)

### 5. Pipeline Consumer Diagnostics
Monitor queue depth, processed batches, and dropped batches across all 7 async pipeline consumers:

![Pipeline Diagnostics](docs/images/pipeline-diagnostics.png)

### 6. AI Query & Trend Assistant (LangChain4j)
Open **「✦ AI 助手」** from the topbar to ask natural-language questions about the active project, inspect tool execution traces and live tag quality badges, and render inline ECharts multi-series trends (with automatic local read-only fallback when no LLM is configured):

![AI Query Assistant](docs/images/ai-assistant.png)

## Architecture (18 Maven Modules + Frontend)

```text
├── platform-common/             # Core models (TagValue, QualityCode, ValueType, etc.)
├── platform-driver-api/         # Driver SPI contracts (IndustrialDriver, ReadBatchResult)
├── platform-driver-modbus/      # Modbus TCP driver with block aggregation & bit unpacking
├── platform-driver-s7/          # Siemens S7 driver
├── platform-connection/         # Driver registry & connection lifecycle management
├── platform-tag/                # In-memory live cache & engineering scaling (ValueConverter)
├── platform-pipeline/           # Async multi-consumer data pipeline
├── platform-collector/          # Group-scheduled concurrent polling engine
├── platform-storage/            # PostgreSQL / TimescaleDB history & Redis sync
├── platform-alarm/              # Alarm evaluation & acknowledgement
├── platform-stats/              # Generic runtime counters & maintenance tracking
├── platform-mqtt/               # MQTT outbound publisher & disk buffer
├── platform-security/           # JWT auth, credential encryption & audit logging
├── platform-management/         # Project/Asset/Tag management, Excel import & config versioning
├── platform-application/        # Runtime view configuration service
├── platform-ai/                 # LangChain4j read-only AI query, tool-calling & trend engine
├── platform-web/                # REST APIs & WebSocket endpoint (/ws/telemetry)
├── platform-bootstrap/          # Spring Boot entrypoint & Flyway migrations
├── frontend/                    # Vue 3 + TypeScript + Element Plus + ECharts UI
└── deploy/                      # Docker compose, backup/restore, adapter & simulator scripts
```

## Quick Start

### Prerequisites

- **JDK 17+**
- **Maven 3.8+**
- **Node.js 18+**
- **PostgreSQL 14+** (TimescaleDB recommended)
- **Redis 6+**
- **Python 3.10+** (optional, for adapter scripts and the built-in Modbus TCP simulator)

### 1. Database & Local Config

Create a PostgreSQL database named `industrial_platform`, then configure connection settings via environment variables or a git-ignored `platform-bootstrap/src/main/resources/application-local.yml`:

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

Flyway automatically runs database migrations under `platform-bootstrap/src/main/resources/db/migration` on startup.

### 2. Start Backend

```bash
mvn clean install -DskipTests
cd platform-bootstrap
mvn spring-boot:run
```

Backend listens on port `8080` by default.

### 3. Start Frontend

```bash
cd frontend
npm install
npm run dev
```

Open `http://localhost:5173`.

### 4. Test Without Hardware (Built-in Simulator)

```bash
python deploy/scripts/modbus_sim.py --host 127.0.0.1 --port 5020
```

Create a project, device, and `MODBUS_TCP` datasource (`127.0.0.1:5020`) in **Engineering Gateway**, import `deploy/samples/crane-standard-tags.xlsx`, publish the config, and switch to **Runtime Workspace -> Asset Monitor** to view live values and trends.

### 5. Enable AI Query Assistant (Optional)

The platform starts in **local read-only fallback mode** by default (`platform.ai.enabled: false`), allowing immediate tag/asset search and trend lookup via **「✦ AI 助手」**. To enable full LLM reasoning, configure any OpenAI-compatible provider in `application-local.yml` or environment variables:

```yaml
platform:
  ai:
    enabled: true
    # Local Ollama: http://localhost:11434/v1 (no API key needed)
    # Cloud API (e.g. DeepSeek): https://api.deepseek.com/v1
    base-url: http://localhost:11434/v1
    api-key: ${PLATFORM_AI_API_KEY:}
    model: qwen2.5:7b
```

### 6. Docker Deployment

See [deploy/README.md](deploy/README.md) for containerized and offline deployment instructions.

## License

Licensed under the [Apache License 2.0](LICENSE).
