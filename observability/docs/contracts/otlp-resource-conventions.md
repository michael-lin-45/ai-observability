# OTLP resource identity v1

Export OTLP/HTTP JSON or Protobuf to `/v1/traces`, `/v1/metrics` and `/v1/logs`. The backend also accepts the `/api/v1/` aliases. Supply the ingestion bearer token at the collector. Keep secrets and end-user content out of resource attributes.

## Registration

Use one nonblank string per attribute. Send `service.name` on each resource. For a new system use a stable `obs.system.key` and `producer.id` as well. Authenticated discovery is insert-only and requires the ALL scope. Restrict subsequent writers to their own system. A scoped token cannot register a new producer. Grant console readers access through `/api/v1/admin/system-scope`. Read back `/api/v1/auth/me` before querying.

```json
{"resource":{"attributes":[
  {"key":"service.name","value":{"stringValue":"support-api"}},
  {"key":"obs.system.key","value":{"stringValue":"customer-service-agent"}},
  {"key":"producer.id","value":{"stringValue":"support-runtime"}},
  {"key":"deployment.environment.name","value":{"stringValue":"demo"}}
]}}
```

System identifiers start with an ASCII alphanumeric and may also contain dots, underscores and hyphens. Producer identifiers may also contain colons and slashes. Both are limited to 64 characters. UNKNOWN is reserved.

## Existing clients

- The legacy resource key `system_key` remains supported. When both names occur their values must match. A declared producer must resolve to the claimed owner. Existing producer registrations cannot be reassigned by telemetry.
- An already registered producer, upstream `system_code` or unique registered service alias can resolve legacy telemetry without an explicit key. Ambiguous aliases require a matching deployment environment. Put identity on the resource. A span attribute cannot grant access.
- Missing credentials return 401. Invalid, unregistered or conflicting resource ownership is rejected before facts are written. Inspect the identity quarantine and the metric rejection ledger. Duplicate identity attributes are invalid. Correct the registration before retrying.
- Use distinct trace and span identifiers and retain the same identifiers on retries. For token counters include `gen_ai.token.type` (input or output), time, start time, unit and resource instance. Verify the scoped metric result and its availability separately from transport acknowledgement.
