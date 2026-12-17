#!/usr/bin/env bash
set -euo pipefail
dir=/opt/observability/current/otel-collector
exec "$dir/otelcol-contrib" --config "$dir/config-demo.yaml"
