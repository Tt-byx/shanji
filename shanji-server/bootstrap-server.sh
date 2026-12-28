#!/usr/bin/env bash
# Fresh, dedicated Alibaba Cloud Linux 4 instance only. For updates use deploy.sh.
set -euo pipefail
cd "$(dirname "$0")"
umask 077
ip=${1:?Pass the public IPv4 address}
python3 -c 'import ipaddress,sys; ipaddress.IPv4Address(sys.argv[1])' "$ip"
if [ -e /etc/systemd/system/shanji.service ] || [ -e /etc/shanji/env ]; then
  echo 'Existing installation detected. Keep /etc/shanji/env and use deploy.sh.' >&2
  exit 1
fi
dnf install -y mysql-server java-25-alibaba-dragonwell-headless openssl nginx
install -d -m 755 /etc/my.cnf.d
printf '[mysqld]\nbind-address=127.0.0.1\nmysqlx-bind-address=127.0.0.1\n' > /etc/my.cnf.d/99-bind.cnf
chmod 644 /etc/my.cnf.d/99-bind.cnf
systemctl enable --now mysqld
systemctl restart mysqld
test "$(mysql -Nse "SELECT COUNT(*) FROM mysql.user WHERE User='shanji'")" = 0
install -d -m 755 /opt/shanji
bash ops/prepare.sh "$ip"
dbpass="$(openssl rand -hex 32)Aa8!"
jwt=$(openssl rand -hex 32)
cat > /etc/shanji/env <<ENV
MYSQL_HOST=127.0.0.1
MYSQL_PORT=3306
MYSQL_DB=shanji
MYSQL_USER=shanji
MYSQL_PASSWORD=$dbpass
JWT_SECRET=$jwt
GLM_API_KEY=
REGISTRATION_ENABLED=true
ENV
chmod 600 /etc/shanji/env
mysql <<SQL
CREATE DATABASE IF NOT EXISTS shanji CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE USER 'shanji'@'localhost' IDENTIFIED BY '$dbpass';
GRANT ALL PRIVILEGES ON shanji.* TO 'shanji'@'localhost';
SQL
unset dbpass jwt
install -m 644 ops/shanji.service /etc/systemd/system/shanji.service
systemctl daemon-reload
systemctl enable shanji shanji-edge
systemctl enable --now shanji-renew.timer
echo 'Deploy the JAR, register your first account, then set REGISTRATION_ENABLED=false and restart shanji.'
echo 'Copy only /etc/shanji-tls/issuer.pem by SSH to shanji-android/server-ca.pem.'
