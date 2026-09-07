# Observability ingest

Collector 只走 **OTLP/HTTP JSON**：

- `POST /v1/traces`
- `POST /v1/metrics`
- `POST /v1/logs`

`observability/otel-collector/config.yaml` 的 `otlp_http/json_backend` 已是 `encoding: json`。  
`POST /api/v1/{traces,metrics,logs}` 已返回 HTTP 410，不要再配这条重复入口。
