# 通用工业数据平台 V0.1 私有化部署与运维手册

## 1. 在线环境快速启动

```bash
cd deploy
# 启动 TimescaleDB + Redis（如需内置 EMQX 或 Modbus 模拟器，追加 --profile mqtt --profile sim）
docker compose --profile mqtt --profile sim up -d
```

## 2. 离线环境安装

1. 在联网机器运行：`./deploy/scripts/save-images.sh ./offline-images`
2. 将 `deploy/`、`offline-images/industrial-images.tar` 及后端 JAR / 前端静态包拷贝至目标服务器；
3. 在目标服务器运行：`./deploy/scripts/load-images.sh ./offline-images/industrial-images.tar`；
4. 启动后端：`java -jar platform-bootstrap-0.1.0-SNAPSHOT.jar`（通过环境变量设置 `DB_PASSWORD`、`PLATFORM_MASTER_KEY`、`PLATFORM_JWT_SECRET`）。

## 3. 备份与恢复

- **备份**：`./deploy/scripts/backup.sh ./backups`
- **恢复**：`./deploy/scripts/restore.sh ./backups/industrial_platform_YYYYMMDD_HHMMSS.dump`
- **回滚**：升级前务必先执行备份；若新版本配置发布异常，可通过 `/api/v1/projects/{projectId}/config/versions/{versionNo}/rollback` 一键回滚至任意历史快照。
