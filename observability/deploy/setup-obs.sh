#!/usr/bin/env bash
set -euo pipefail

stage="$(cd -- "$(dirname -- "$0")" && pwd)"
root=/opt/observability
mode=standalone
if [[ $# == 2 && "$1" == --mode ]]; then mode="$2"; elif [[ $# != 0 ]]; then
  echo "Usage: sudo bash setup-obs.sh [--mode standalone|subpath]" >&2
  exit 2
fi
case "$mode" in standalone|subpath) ;; *) exit 2 ;; esac
[[ "$(id -u)" == 0 ]]
(cd "$stage" && sha256sum -c SHA256SUMS)
for command in java nginx systemctl tar curl; do command -v "$command" >/dev/null; done

id obsapp >/dev/null 2>&1 || useradd --system --home-dir "$root" --shell /sbin/nologin obsapp
install -d -m 0755 "$root/releases" "$root/config"
install -d -m 0750 -o obsapp -g "$(id -gn obsapp)" "$root/data" "$root/data/h2" "$root/data/prometheus"

release="$(mktemp -d "$root/releases/platform-XXXXXXXX")"
chmod 0755 "$release"
cp -a "$stage/." "$release/"
tar -xzf "$stage"/otel-collector/otelcol-contrib_*.tar.gz -C "$release/otel-collector" otelcol-contrib
tar -xzf "$stage"/prometheus/prometheus-*.tar.gz -C "$release/prometheus" \
  --wildcards --strip-components=1 '*/prometheus'
chmod 0755 "$release"/bin/*.sh "$release/otel-collector/otelcol-contrib" "$release/prometheus/prometheus"

config="$root/config/obs.env"
if [[ ! -f "$config" ]]; then
  install -o root -g "$(id -gn obsapp)" -m 0640 "$stage/env/obs.env.example" "$config"
fi
printf '%s\n' "$mode" > "$root/config/nginx-mode"
install -d -m 0755 /etc/nginx/conf.d /etc/nginx/obs-bank.d
install -m 0644 "$stage/nginx/obs-zones.conf" /etc/nginx/conf.d/00-obs-zones.conf
if [[ "$mode" == standalone ]]; then
  install -m 0644 "$stage/nginx/obs-standalone.conf" /etc/nginx/conf.d/obs-standalone.conf
  rm -f /etc/nginx/obs-bank.d/obs-subpath.inc
else
  install -m 0644 "$stage/nginx/obs-subpath.conf" /etc/nginx/obs-bank.d/obs-subpath.inc
  rm -f /etc/nginx/conf.d/obs-standalone.conf
fi

install -m 0644 "$stage"/systemd/*.service /etc/systemd/system/
ln -s "$release" "$root/.current-$$"
mv -Tf "$root/.current-$$" "$root/current"
nginx -t
systemctl daemon-reload
echo "Installed $release. Configure $config and run sudo $root/current/bin/obs-ctl.sh restart."
