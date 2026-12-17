#!/usr/bin/env bash
set -euo pipefail
dir=/opt/observability/current/prometheus
exec "$dir/prometheus" --config.file="$dir/prometheus.yml" \
  --storage.tsdb.path=/opt/observability/data/prometheus --web.listen-address=127.0.0.1:9091
