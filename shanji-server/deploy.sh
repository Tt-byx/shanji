#!/usr/bin/env bash
# 闪记服务端部署（2026-12-06 起：原生 systemd，不再用 Docker）
# 用法: bash deploy.sh [ssh-key] [user@host]
# 前置：远端已按 bootstrap 装好 MySQL 8 + JDK21+，/opt/shanji/app.jar 与 shanji.service 已存在
set -euo pipefail

KEY="${1:-D:/broswerDownlode/_baobao.pem}"
HOST="${2:-root@8.148.21.121}"

cd "$(dirname "$0")"

echo "== [1/4] 本地打包 =="
mvn -q -DskipTests package
ls -lh target/shanji-server-1.0.0.jar

# v1.30 N1 收尾（可选项）：上传前确认远端 /etc/shanji/env 存在。
# 只有当文件**不存在**时才创建并生成 JWT_SECRET；已存在则一个字节都不动——
# 覆盖它等于把所有登录态一起废掉，还可能把运维手工填的 GLM_API_KEY 冲掉。
# 边界情况：文件存在但缺 JWT_SECRET 行时，这里只告警不自动追加（自动改写已有文件的格式风险更大），
# 需要人工补一行 JWT_SECRET=$(openssl rand -hex 32)，否则服务重启会因缺密钥启动失败。
echo "== [2/4] 远端密钥文件检查（只在缺失时创建，绝不覆盖已有文件）=="
ssh -4 -i "$KEY" -o StrictHostKeyChecking=no "$HOST" '
  if [ -f /etc/shanji/env ]; then
    echo "   /etc/shanji/env 已存在：保持原样（不覆盖已有密钥）"
    if ! grep -q "^JWT_SECRET=." /etc/shanji/env; then
      echo "   [警告] 该文件缺少非空 JWT_SECRET= 行，请手工补一行：JWT_SECRET=<openssl rand -hex 32 的输出>"
    fi
  else
    echo "   /etc/shanji/env 缺失：生成新 JWT_SECRET（GLM_API_KEY= 留空占位）"
    mkdir -p /etc/shanji && chmod 700 /etc/shanji
    if command -v openssl >/dev/null 2>&1; then
      S="$(openssl rand -hex 32)"
    else
      S="$(head -c 32 /dev/urandom | od -An -tx1 | tr -d " \n")"
    fi
    ( umask 077; { printf "JWT_SECRET=%s\n" "$S"; printf "GLM_API_KEY=\n"; } > /etc/shanji/env )
    chmod 600 /etc/shanji/env
    unset S
  fi
  test -s /etc/shanji/env
'

echo "== [3/4] 上传 jar =="
scp -4 -i "$KEY" -o StrictHostKeyChecking=no target/shanji-server-1.0.0.jar "$HOST:/opt/shanji/app.jar"

echo "== [4/4] 重启服务并自检 =="
ssh -4 -i "$KEY" -o StrictHostKeyChecking=no "$HOST" "
  chown root:root /opt/shanji/app.jar &&
  systemctl restart shanji &&
  sleep 20 &&
  systemctl is-active shanji &&
  curl -s http://127.0.0.1:8080/api/health && echo
"

echo "== 完成：http://<host>:8080/api/health 应返回 status=UP =="