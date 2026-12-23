# 技术调研与架构决策: V0.1 通用工业数据平台

## 1. 时序与配置存储选型
- **决策**：单实例 PostgreSQL 16+ + TimescaleDB 扩展（`tag_history` 超表，物理化 `numeric_value double precision`、`text_value text`、`extra_value jsonb`，7 天 Chunk，按 `tag_id` 分段列式压缩，365 天保留策略；无插件环境降级为原生按月分区）。
- **理由**：私有化现场单库即可兼顾事务配置、JSONB 检索与高压缩比时序存储，显著降低交付与备份运维成本。
- **备选方案对比**：PG + TDengine（双库运维负担较重，适合十万点以上超大规模）；MySQL（无时序压缩、不支持部分唯一索引与 DDL 事务）。

## 2. 热路径实时缓存
- **决策**：进程内 Caffeine / `ConcurrentHashMap` 作为采集、报警、统计与 WebSocket 推送的权威热路径；异步批量同步至 Redis（供重启恢复与多端共享），并每 10s 低频同步至 PG `tag_realtime`。
- **理由**：5,000 点位 @ 500ms 采集下实现亚毫秒级无锁读取，避免每次采集批次产生网络往返开销。
- **备选方案**：每批直写 Redis（热路径网络延迟高，不利于高频采集）。

## 3. 协议驱动与地址规范
- **决策**：`platform-driver-api` 定义自有 `IndustrialDriver` SPI，底层基于 Apache PLC4X / Netty 实现 Modbus TCP（`HR:0`/`COIL:0`/`IR:0`/`DI:0`，0-based）与西门子 S7（`DB1.DBX0.0`/`DB1.DBD4`/`M0.0`），并在适配层兼容 `%MX`/`%MW`/`%IX`/`%QX` 等 IEC 61131-3 地址映射。
- **理由**：彻底隔离协议差异与业务模型，并在 `readBatch` 内保证单点失败不影响同批其他点位。

## 4. 管线隔离与混合历史策略
- **决策**：为每个慢消费者（`History`、`Alarm`、`MQTT`、`Stats`）配置独立有界 `ArrayBlockingQueue` 及溢出监控指标；`History Consumer` 采用混合落库策略（质量码/布尔/字符串变化必存；数值型超死区存 + 60s 心跳兜底；支持单 Tag 覆盖）。
- **理由**：防止慢磁盘或外部网络抖动拖垮 PLC 采集线程，同时将冗余历史写入量降低 80% 以上。

## 5. 配置热更新机制
- **决策**：配置发布校验通过并生成 `project_config_version` 不可变快照后，发布内部 `ConfigChangedEvent`，按受影响的 `dataSourceIds` / `groupIds` 粒度局部热重载。
- **理由**：现场调试增改点位时，不中断其他在线设备的正常采集。
