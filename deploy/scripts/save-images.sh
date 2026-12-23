#!/usr/bin/env bash
set -euo pipefail

# 在有网环境导出离线 Docker 镜像包
OUT_DIR="${1:-./offline-images}"
mkdir -p "$OUT_DIR"

IMAGES=(
  "timescale/timescaledb:latest-pg16"
  "redis:7-alpine"
  "emqx/emqx:5.8.0"
  "oitc/modbus-server:latest"
)

for img in "${IMAGES[@]}"; do
  echo "Pulling $img ..."
  docker pull "$img"
done

echo "Saving images to $OUT_DIR/industrial-images.tar ..."
docker save -o "$OUT_DIR/industrial-images.tar" "${IMAGES[@]}"
echo "Done."
