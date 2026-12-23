#!/usr/bin/env bash
set -euo pipefail

# 数据库恢复脚本
DUMP_FILE="${1:-}"
if [ -z "$DUMP_FILE" ] || [ ! -f "$DUMP_FILE" ]; then
  echo "Usage: $0 <path-to-dump-file>"
  exit 1
fi

echo "Restoring database from $DUMP_FILE ..."
cat "$DUMP_FILE" | docker exec -i industrial-timescaledb pg_restore -U industrial -d industrial_platform --clean --if-exists
echo "Restore complete."
