#!/usr/bin/env bash
set -euo pipefail

stage="$(cd -- "$(dirname -- "$0")" && pwd)"
root=/opt/observability
mode=standalone
check_only=false
if [[ $# == 1 && "${1:-}" == --check ]]; then
  check_only=true
elif [[ $# == 2 && "$1" == --mode ]]; then mode="$2"; elif [[ $# != 0 ]]; then
  echo "Usage: sudo bash setup-obs.sh [--mode standalone|subpath | --check]" >&2
  exit 2
fi
case "$mode" in standalone|subpath) ;; *) exit 2 ;; esac
for command in java nginx systemctl tar curl sha256sum; do
  command -v "$command" >/dev/null || { echo "Missing deployment dependency: $command" >&2; exit 2; }
done
case "$(uname -m)" in
  aarch64|arm64) bundle_arch=arm64 ;;
  x86_64|amd64) bundle_arch=amd64 ;;
  *) echo "Unsupported platform architecture: $(uname -m)" >&2; exit 2 ;;
esac
shopt -s nullglob
collector=("$stage"/otel-collector/otelcol-contrib_*_linux_"${bundle_arch}".tar.gz)
prometheus=("$stage"/prometheus/prometheus-*.linux-"${bundle_arch}".tar.gz)
if [[ "${#collector[@]}" != 1 || "${#prometheus[@]}" != 1 ]]; then
  echo "This bundle must contain one Collector and one Prometheus archive for $bundle_arch." >&2
  exit 2
fi
(cd "$stage" && sha256sum -c SHA256SUMS)
systemctl show --property=SystemState --value >/dev/null
if $check_only; then
  echo "Platform bundle and host prerequisites verified for $bundle_arch."
  exit 0
fi
[[ "$(id -u)" == 0 ]] || { echo 'Root is required to install the services.' >&2; exit 2; }

id obsapp >/dev/null 2>&1 || useradd --system --home-dir "$root" --shell /sbin/nologin obsapp
install -d -m 0755 "$root/releases" "$root/config"
install -d -m 0750 -o obsapp -g "$(id -gn obsapp)" "$root/data" "$root/data/h2" "$root/data/prometheus"

release="$(mktemp -d "$root/releases/platform-XXXXXXXX")"
chmod 0755 "$release"
cp -a "$stage/." "$release/"
tar -xzf "${collector[0]}" -C "$release/otel-collector" otelcol-contrib
tar -xzf "${prometheus[0]}" -C "$release/prometheus" \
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
