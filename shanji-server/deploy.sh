#!/usr/bin/env bash
# 闪记服务端一键部署（Git Bash / WSL）
# 用法: bash deploy.sh [ssh-key] [user@host]
# 前置：本地已安装 mvn + ssh/scp，远端 /opt/shanji 已存在 Dockerfile 与 compose
set -euo pipefail

KEY="${1:-D:/broswerDownlode/_baobao.pem}"
HOST="${2:-root@8.148.21.121}"
TAG="shanji-server:v127"

cd "$(dirname "$0")"

echo "== [1/3] 本地打包 =="
mvn -q -DskipTests package
ls -lh target/shanji-server-1.0.0.jar

echo "== [2/3] 上传 jar =="
scp -i "$KEY" -o StrictHostKeyChecking=no target/shanji-server-1.0.0.jar "$HOST:/opt/shanji/app.jar"

echo "== [3/3] 远端重建镜像并重启 =="
ssh -i "$KEY" -o StrictHostKeyChecking=no "$HOST" "
  cd /opt/shanji &&
  docker build -t $TAG . &&
  sed -i 's/shanji-server:v12[0-9]/$TAG/' docker-compose.override.yml &&
  docker compose up -d --no-deps app &&
  sleep 15 &&
  docker ps --format '{{.Names}} {{.Status}}' &&
  docker logs --tail 20 shanji-app
"

echo "== 完成：https://<host>:8080/api/health 应返回 status=UP =="
