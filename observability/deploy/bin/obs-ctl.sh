#!/usr/bin/env bash
set -euo pipefail

root=/opt/observability
set -a
. "$root/config/obs.env"
set +a
units=(obs-backend.service otelcol.service)
if [[ "${OBS_METRIC_QUERY_SOURCE:-sql}" == prometheus ]]; then units+=(prometheus.service); fi
gateway="${OBS_GATEWAY_URL:-http://127.0.0.1}"
gateway="${gateway%/}"
entry=/
if [[ "$(cat "$root/config/nginx-mode")" == subpath ]]; then entry=/obs/; fi

check() {
  local unit
  systemctl is-active --quiet nginx.service || return 1
  for unit in "${units[@]}"; do
    systemctl is-active --quiet "$unit" || return 1
    [[ "$(systemctl show -p NRestarts --value "$unit")" == 0 ]] || return 1
  done
  curl -fsS --max-time 5 http://127.0.0.1:9092/actuator/health/readiness | grep -Eq '"status"[[:space:]]*:[[:space:]]*"UP"' || return 1
  curl -fsS --max-time 5 http://127.0.0.1:13133/health >/dev/null || return 1
  if [[ "${OBS_METRIC_QUERY_SOURCE:-sql}" == prometheus ]]; then
    curl -fsS --max-time 5 http://127.0.0.1:9091/-/ready >/dev/null || return 1
  fi
  [[ "$(curl -sS --max-time 5 -o /dev/null -w '%{http_code}' "$gateway$entry")" == 200 ]] || return 1
  [[ "$(curl -sS --max-time 5 -o /dev/null -w '%{http_code}' "$gateway/health")" == 200 ]]
}

verify() {
  local deadline=$((SECONDS + 240))
  until check; do
    if ((SECONDS >= deadline)); then echo 'Platform readiness failed' >&2; exit 1; fi
    sleep 2
  done
  sleep 15
  check
  echo 'Platform readiness verified twice'
}

case "${1:-verify}" in
  verify) verify ;;
  start|restart)
    nginx -t
    systemctl start nginx.service
    systemctl reload nginx.service
    if [[ "${OBS_METRIC_QUERY_SOURCE:-sql}" != prometheus ]]; then systemctl stop prometheus.service; fi
    systemctl "$1" "${units[@]}"
    verify ;;
  stop) systemctl stop prometheus.service otelcol.service obs-backend.service ;;
  *) echo 'Usage: obs-ctl.sh {start|restart|stop|verify}' >&2; exit 2 ;;
esac
