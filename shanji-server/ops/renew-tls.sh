#!/usr/bin/env bash
# IP 专用私有 CA 只供闪记客户端使用。根证书更新需要先更新客户端，绝不静默替换。
set -euo pipefail
umask 077
cd /etc/shanji-tls
exec 9>renew.lock
flock -n 9 || exit 0
ip=$(cat address)
python3 -c 'import ipaddress,sys; ipaddress.IPv4Address(sys.argv[1])' "$ip"
if [ "${1:-}" = init ] && [ ! -e issuer.key ] && [ ! -e issuer.pem ]; then
  openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:prime256v1 -sha256 -nodes -days 3650 \
    -keyout issuer.key -out issuer.pem -subj "/CN=Shanji App Private CA" \
    -addext 'basicConstraints=critical,CA:true,pathlen:0' \
    -addext 'keyUsage=critical,keyCertSign,cRLSign' \
    -addext "nameConstraints=critical,permitted;IP:$ip/255.255.255.255"
fi
test -s issuer.key && test -s issuer.pem
openssl x509 -in issuer.pem -checkend 34560000 -noout >/dev/null || { echo "Update the app's trust anchor before CA expiry" >&2; exit 1; }
if [ "${1:-}" != force ] && [ -s server.pem ] && [ -s server.key ] &&
   openssl x509 -in server.pem -checkend 5184000 -noout >/dev/null &&
   openssl verify -CAfile issuer.pem -purpose sslserver -verify_ip "$ip" server.pem >/dev/null; then
  exit 0
fi
work=$(mktemp -d .renew.XXXXXXXX)
trap 'rm -f "$work/key" "$work/csr" "$work/ext" "$work/cert" "$work/oldkey" "$work/oldcert"; rmdir "$work"' EXIT
openssl req -new -newkey ec -pkeyopt ec_paramgen_curve:prime256v1 -nodes -keyout "$work/key" \
    -out "$work/csr" -subj "/CN=$ip"
cat > "$work/ext" <<EOF
basicConstraints=critical,CA:false
keyUsage=critical,digitalSignature
extendedKeyUsage=serverAuth
subjectAltName=IP:$ip
subjectKeyIdentifier=hash
authorityKeyIdentifier=keyid,issuer
EOF
openssl x509 -req -in "$work/csr" -CA issuer.pem -CAkey issuer.key -set_serial "0x$(openssl rand -hex 16)" \
    -days 365 -sha256 -extfile "$work/ext" -out "$work/cert"
openssl verify -CAfile issuer.pem -purpose sslserver -verify_ip "$ip" "$work/cert"
if [ -s server.key ] && [ -s server.pem ]; then
  cp -p server.key "$work/oldkey"
  cp -p server.pem "$work/oldcert"
fi
install -m 640 -o root -g nginx "$work/key" server.key
install -m 640 -o root -g nginx "$work/cert" server.pem
if systemctl is-active -q shanji-edge; then
  if ! systemctl reload shanji-edge; then
    cp -p "$work/oldkey" server.key
    cp -p "$work/oldcert" server.pem
    exit 1
  fi
fi
