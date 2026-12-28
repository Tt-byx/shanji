#!/usr/bin/env bash
# 在专用服务器上准备 TLS 和非特权账号。此步骤不会切换端口或重启服务。
set -euo pipefail
cd "$(dirname "$0")"
umask 077
if ! id shanji >/dev/null 2>&1; then
  useradd --system --user-group --shell /sbin/nologin --home-dir /nonexistent shanji
fi
test "$(id -u shanji)" -ne 0
install -d -m 700 /etc/shanji
install -d -m 710 -g nginx /etc/shanji-tls
if [ -s /etc/shanji-tls/address ]; then
  test "$(cat /etc/shanji-tls/address)" = "$1"
else
  echo "$1" > /etc/shanji-tls/address
fi
install -m 700 renew-tls.sh /usr/local/sbin/shanji-renew
python3 -c 'import ipaddress,sys; ipaddress.IPv4Address(sys.argv[1])' "$1"
sed -e "s/server_name _;/server_name $1;/" -e 's/Host $host:/Host $server_name:/' shanji-edge.conf > /etc/shanji-edge.conf
chmod 644 /etc/shanji-edge.conf
install -m 644 shanji-edge.service shanji-renew.service shanji-renew.timer /etc/systemd/system/
/usr/local/sbin/shanji-renew init
systemctl daemon-reload
systemd-analyze verify shanji.service shanji-edge.service shanji-renew.timer shanji-renew.service
openssl x509 -in /etc/shanji-tls/server.pem -noout -dates -ext subjectAltName
openssl x509 -in /etc/shanji-tls/issuer.pem -noout -fingerprint -sha256
