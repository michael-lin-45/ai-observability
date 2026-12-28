#!/usr/bin/env bash
set -euo pipefail

root=/opt/observability
if [[ -z "${OBS_INGEST_TOKEN:-}" ]]; then echo "Configure the platform ingestion credential in obs.env" >&2; exit 2; fi
if (( ${#OBS_INGEST_TOKEN} < 32 )); then echo 'Ingestion credential is too short' >&2; exit 2; fi
export OBS_BACKEND_BIND_ADDRESS=127.0.0.1 SERVER_PORT=9090
export MANAGEMENT_SERVER_ADDRESS=127.0.0.1 MANAGEMENT_SERVER_PORT=9092
export MANAGEMENT_ENDPOINT_HEALTH_PROBES_ENABLED=true MANAGEMENT_HEALTH_REDIS_ENABLED=false
export SPRING_DATASOURCE_URL="jdbc:h2:file:$root/data/h2/observability;MODE=MySQL;DATABASE_TO_LOWER=TRUE"
export OBS_METRIC_QUERY_SOURCE="${OBS_METRIC_QUERY_SOURCE:-sql}"
export OBS_PROMETHEUS_URL=http://127.0.0.1:9091
export OBS_AI_INSIGHTS_ENABLED="${OBS_AI_INSIGHTS_ENABLED:-true}"
export OBS_PROMETHEUS_ENABLED=false
if [[ "$OBS_METRIC_QUERY_SOURCE" == prometheus ]]; then export OBS_PROMETHEUS_ENABLED=true; fi
release="$(readlink -f "$root/current")"
jar="$release/observability-backend.jar"
expected="$(awk '$2 == "observability-backend.jar" { print $1 }' "$release/SHA256SUMS")"
if [[ -z "$expected" ]] || ! printf '%s  %s\n' "$expected" "$jar" | sha256sum -c --status; then
  echo 'Backend release verification failed' >&2
  exit 2
fi
# Only the Linux deployment reads this option. No eval or shell expansion.
opts="${OBS_JVM_OPTS:--Xms256m -Xmx768m}"
[[ "$opts" != *$'\n'* && "$opts" != *$'\r'* ]] || exit 2
read -r -a jvm_opts <<< "$opts"
heap_max=0
for arg in "${jvm_opts[@]}"; do
  if [[ "$arg" =~ ^-Xm[sx][1-9][0-9]*[mMgG]$ ]]; then
    if [[ "$arg" == -Xmx* ]]; then ((heap_max+=1)); fi
  elif [[ ! "$arg" =~ ^-XX:\+Use(G1|Parallel|Serial|Z)GC$ ]]; then
    echo 'Invalid OBS_JVM_OPTS. See deploy/env/obs.env.example' >&2
    exit 2
  fi
done
if (( heap_max != 1 )); then echo 'OBS_JVM_OPTS must specify one -Xmx' >&2; exit 2; fi
exec java "${jvm_opts[@]}" -Dfile.encoding=UTF-8 -jar "$jar"
