#!/usr/bin/env bash
set -euo pipefail

# 在客户离线 Linux 服务器导入镜像并启动基础服务
TAR_FILE="${1:-./offline-images/industrial-images.tar}"
if [ ! -f "$TAR_FILE" ]; then
  echo "Error: $TAR_FILE not found"
  exit 1
fi

echo "Loading offline Docker images..."
docker load -i "$TAR_FILE"
echo "Starting services..."
docker compose -f "$(dirname "$0")/../docker-compose.yml" up -d
echo "Services started."
