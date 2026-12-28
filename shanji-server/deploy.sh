#!/usr/bin/env bash
# TLS deployment. Host key must already be trusted by the operator.
set -euo pipefail
cd "$(dirname "$0")"
key=${1:?Pass SSH identity path}
host=${2:?Pass user@host}
opts=(-4 -i "$key" -o BatchMode=yes -o StrictHostKeyChecking=yes)
mvn -B package
jar=target/shanji-server-1.0.0.jar
sum=$(sha256sum "$jar" | cut -d' ' -f1)
ssh "${opts[@]}" "$host" 'test -s /etc/shanji/env && test -s /etc/shanji-tls/issuer.pem && test -s /etc/shanji-tls/address && test -d /opt/shanji'
scp "${opts[@]}" "$jar" "$host:/opt/shanji/$sum.stage"
ssh "${opts[@]}" "$host" "bash -se -- $sum" <<'REMOTE'
set -euo pipefail
umask 077
cd /opt/shanji
exec 8>/run/shanji-deploy.lock
flock -n 8
echo "$1  $1.stage" | sha256sum -c -
archive=$(mktemp -d /opt/shanji/backup.XXXXXXXX)
mysqldump --single-transaction --quick --no-tablespaces --set-gtid-purged=OFF shanji | gzip > "$archive/db.sql.gz"
gzip -t "$archive/db.sql.gz"
if test -s app.jar; then cp -p app.jar "$archive/app.jar"; fi
ip=$(cat /etc/shanji-tls/address)
chown root:shanji "$1.stage"
chmod 640 "$1.stage"
mv -T "$1.stage" app.jar
if systemctl restart shanji && systemctl start shanji-edge; then
  for n in $(seq 1 75); do
    if curl -fsS --noproxy '*' --connect-to "$ip:8080:127.0.0.1:8080" --cacert /etc/shanji-tls/issuer.pem \
          --max-time 3 "https://$ip:8080/api/health" 2>/dev/null | grep -q UP; then
      echo "HTTPS healthy. Backup retained in $archive"
      exit 0
    fi
    sleep 1
  done
fi
if test -s "$archive/app.jar"; then
  cp -p "$archive/app.jar" "$archive/revert.stage"
  mv -T "$archive/revert.stage" app.jar
  systemctl restart shanji
fi
echo "Health check failed. Verify database compatibility before restoring $archive" >&2
exit 1
REMOTE
