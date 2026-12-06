#!/usr/bin/env bash
# 闪记服务端部署（2026-12-06 起：原生 systemd，不再用 Docker）
# 用法: bash deploy.sh [ssh-key] [user@host]
# 前置：远端已按 bootstrap 装好 MySQL 8 + JDK21+，/opt/shanji/app.jar 与 shanji.service 已存在
set -euo pipefail

KEY="${1:-D:/broswerDownlode/_baobao.pem}"
HOST="${2:-root@8.148.21.121}"

cd "$(dirname "$0")"

echo "== [1/3] 本地打包 =="
mvn -q -DskipTests package
ls -lh target/shanji-server-1.0.0.jar

echo "== [2/3] 上传 jar =="
scp -4 -i "$KEY" -o StrictHostKeyChecking=no target/shanji-server-1.0.0.jar "$HOST:/opt/shanji/app.jar"

echo "== [3/3] 重启服务并自检 =="
ssh -4 -i "$KEY" -o StrictHostKeyChecking=no "$HOST" "
  chown root:root /opt/shanji/app.jar &&
  systemctl restart shanji &&
  sleep 20 &&
  systemctl is-active shanji &&
  curl -s http://127.0.0.1:8080/api/health && echo
"

echo "== 完成：http://<host>:8080/api/health 应返回 status=UP =="
