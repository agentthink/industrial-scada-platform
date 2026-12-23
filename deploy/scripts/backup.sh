#!/usr/bin/env bash
set -euo pipefail

# 数据库全量备份脚本（含配置、版本快照、历史超表与审计日志）
BACKUP_DIR="${1:-./backups}"
TS="$(date +%Y%m%d_%H%M%S)"
mkdir -p "$BACKUP_DIR"

OUT_FILE="$BACKUP_DIR/industrial_platform_${TS}.dump"
echo "Backing up PostgreSQL/TimescaleDB to $OUT_FILE ..."
docker exec industrial-timescaledb pg_dump -U industrial -Fc industrial_platform > "$OUT_FILE"
echo "Backup complete: $OUT_FILE"
