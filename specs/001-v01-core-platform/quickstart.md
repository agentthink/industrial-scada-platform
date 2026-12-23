# 快速启动与端到端验收指南

## 前置依赖
- JDK 21、Maven 3.9+、Node.js 20+
- Docker 与 Docker Compose（用于运行 PostgreSQL 16 + TimescaleDB、Redis、EMQX 及 Modbus/S7 模拟器）

## V0.1 端到端验收场景

1. **基础设施启动**：通过 `deploy/docker-compose.yml` 启动 PG+TimescaleDB、Redis、EMQX 与 Modbus/S7 模拟器，确认 Flyway 自动建表及 TimescaleDB Hypertable 初始化成功。
2. **表格导入与版本发布（US1）**：上传包含 100+ 点位（覆盖 Modbus 与 S7）的标准扁平 Excel 模板，验证逐行校验拦截，发布 V1 快照；修改后发布 V2 并回滚至 V1。
3. **隔离采集与质量码（US2）**：同时启动双模拟器采集；在同批中注入 1 个非法地址（验证同批其他点位保持 `GOOD`，非法点位单点报 `BAD`）；停止 Modbus 模拟器容器（验证 2 个周期内转为 `COMM_LOST`）；重启模拟器（验证自动退避重连并恢复 `GOOD`）。
4. **管线隔离与出站（US3）**：订阅 WebSocket 验证实时推送；验证 `tag_history` 死区过滤与 60s 心跳补存；停止 EMQX（验证本地有界磁盘队列缓存），恢复 EMQX（验证按原 `messageId` 幂等补发）。
5. **报警、累计器与维保（US4）**：触发阈值报警并恢复（验证 `duration_seconds` 计算）；验证条件计时/边沿计数累计器重启后状态恢复；触发 80% 维保预警并执行复位留痕。
6. **组态运行态与备份恢复（US5）**：在 Vue 前端加载视图配置 JSON 验证实时联动渲染；执行备份脚本、清空数据库并执行恢复脚本，验证项目与历史数据完整还原。
