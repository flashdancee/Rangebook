#!/bin/sh
# Certbot deploy hook. Caddy can read its own leaf key, never the DNS token.
set -eu
umask 077
host=$(cat /etc/letsencrypt/rangebook/hostname)
[ "$RENEWED_DOMAINS" = "$host" ] || exit 0
[ "$RENEWED_LINEAGE" = "/etc/letsencrypt/live/$host" ] || exit 1
src=$RENEWED_LINEAGE
dest=/etc/caddy/rangebook-tls
openssl verify -verify_hostname "$host" -untrusted "$src/chain.pem" "$src/cert.pem"
install -d -o root -g caddy -m 0750 "$dest"
install -o root -g caddy -m 0640 "$src/fullchain.pem" "$dest/fullchain.new"
install -o root -g caddy -m 0640 "$src/privkey.pem" "$dest/privkey.new"
mv -f "$dest/fullchain.new" "$dest/fullchain.pem"
mv -f "$dest/privkey.new" "$dest/privkey.pem"
if grep -q '/etc/caddy/rangebook-tls/fullchain.pem' /etc/caddy/Caddyfile; then
    runuser -u caddy -- /usr/bin/caddy validate --config /etc/caddy/Caddyfile
    systemctl reload caddy
fi
