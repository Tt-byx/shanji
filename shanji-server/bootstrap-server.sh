#!/usr/bin/env bash
# 闪记服务端首次初始化（全新 Alibaba Cloud Linux 4 / RHEL 系）
# 用法（在服务器 root 下执行）: bash bootstrap-server.sh
set -euo pipefail

echo "== [1/5] 安装 MySQL 8 + JDK =="
dnf install -y mysql-server java-25-alibaba-dragonwell-headless
systemctl enable --now mysqld

echo "== [2/5] 建库建用户 =="
mysql -uroot <<'SQL'
CREATE DATABASE IF NOT EXISTS shanji CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE USER IF NOT EXISTS 'shanji'@'localhost' IDENTIFIED BY 'shanji123';
GRANT ALL PRIVILEGES ON shanji.* TO 'shanji'@'localhost';
FLUSH PRIVILEGES;
SQL

echo "== [3/5] MySQL 只绑本机 =="
mkdir -p /etc/my.cnf.d
printf "[mysqld]\nbind-address=127.0.0.1\nmysqlx-bind-address=127.0.0.1\n" > /etc/my.cnf.d/99-bind.cnf
systemctl restart mysqld

echo "== [4/5] 部署目录 =="
mkdir -p /opt/shanji
# app.jar 由 deploy.sh 上传

echo "== [5/5] 写 systemd 服务 =="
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
Environment=JWT_SECRET=CHANGE_ME_TO_A_LONG_RANDOM_STRING
Environment=GLM_API_KEY=CHANGE_ME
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
