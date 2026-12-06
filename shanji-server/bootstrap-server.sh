#!/usr/bin/env bash
# 闪记服务端首次初始化（全新 Alibaba Cloud Linux 4 / RHEL 系）
# 用法（在服务器 root 下执行）: bash bootstrap-server.sh
set -euo pipefail

echo "== [1/6] 安装 MySQL 8 + JDK =="
dnf install -y mysql-server java-25-alibaba-dragonwell-headless
systemctl enable --now mysqld

echo "== [2/6] 建库建用户 =="
mysql -uroot <<'SQL'
CREATE DATABASE IF NOT EXISTS shanji CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE USER IF NOT EXISTS 'shanji'@'localhost' IDENTIFIED BY 'shanji123';
GRANT ALL PRIVILEGES ON shanji.* TO 'shanji'@'localhost';
FLUSH PRIVILEGES;
SQL

echo "== [3/6] MySQL 只绑本机 =="
mkdir -p /etc/my.cnf.d
printf "[mysqld]\nbind-address=127.0.0.1\nmysqlx-bind-address=127.0.0.1\n" > /etc/my.cnf.d/99-bind.cnf
systemctl restart mysqld

echo "== [4/6] 部署目录 =="
mkdir -p /opt/shanji
# app.jar 由 deploy.sh 上传

# v1.30 N1 收尾：shanji.service 里写了 EnvironmentFile= 却没有创建这个文件，
# systemd 在 EnvironmentFile 缺文件时会直接拒绝启动（新机 100% 起不来）。
# 这里幂等创建：目录 700、文件 600；文件已存在就原样保留，绝不覆盖已有密钥。
echo "== [5/6] 初始化 /etc/shanji/env（幂等，不覆盖已有密钥）=="
mkdir -p /etc/shanji
chmod 700 /etc/shanji
if [ -f /etc/shanji/env ]; then
  echo "   /etc/shanji/env 已存在：保留原有内容（不覆盖已有密钥）"
else
  # 优先 openssl（云主机自带）；万一没有则退回 /dev/urandom，保证 64 个十六进制字符 = 32 字节熵
  if command -v openssl >/dev/null 2>&1; then
    JWT_SECRET_NEW="$(openssl rand -hex 32)"
  else
    JWT_SECRET_NEW="$(head -c 32 /dev/urandom | od -An -tx1 | tr -d ' \n')"
  fi
  # 子 shell 内 umask 077：先保证新建文件不可能被其他人读到，再显式 chmod 600
  (
    umask 077
    {
      echo "JWT_SECRET=${JWT_SECRET_NEW}"
      echo "GLM_API_KEY="
    } > /etc/shanji/env
  )
  unset JWT_SECRET_NEW
  echo "   已生成 64 字符 JWT_SECRET（GLM_API_KEY= 留作占位，按需填写）"
fi
chmod 600 /etc/shanji/env

echo "== [6/6] 写 systemd 服务 =="
cat > /etc/systemd/system/shanji.service <<'UNIT'
[Unit]
Description=Shanji Server
After=network-online.target mysqld.service
Wants=network-online.target

[Service]
Type=simple
WorkingDirectory=/opt/shanji
Environment=MYSQL_HOST=localhost
Environment=MYSQL_PORT=3306
Environment=MYSQL_DB=shanji
Environment=MYSQL_USER=shanji
Environment=MYSQL_PASSWORD=shanji123
# v1.30 N1：前面的 "-" 表示文件不存在时只警告、不阻断启动；
# 正常路径下该文件由本脚本 [5/6] 生成，包含 JWT_SECRET 与 GLM_API_KEY。
EnvironmentFile=-/etc/shanji/env
Environment=GLM_BASE_URL=https://api.deepseek.com
Environment=GLM_MODEL=deepseek-flash
ExecStart=/usr/bin/java -Xmx320m -Djava.net.preferIPv4Stack=true -jar /opt/shanji/app.jar
Restart=always
RestartSec=5

[Install]
WantedBy=multi-user.target
UNIT
systemctl daemon-reload
systemctl enable shanji

echo "== 初始化完成：上传 app.jar 后 systemctl start shanji =="