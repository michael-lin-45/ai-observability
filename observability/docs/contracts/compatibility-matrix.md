# Platform integration compatibility

| Component | Version | Scope |
| --- | --- | --- |
| observability-backend | 0.1.0-SNAPSHOT | WP-5. Use the release manifest for binary identity. |
| metric-catalog | 2026-12-28.2 | 101 entries including low priority |
| events-schema | 1.0.0 | Session 1.0, input extension 1.1, trusted v1 business events |
| adapters/dify-db-exporter | 0.1.0 | Source declaration |
| adapters/langchain-py | 0.1.0 | Source declaration |
| adapters/langchain4j-otel | 0.1.0-SNAPSHOT | Source declaration |
| adapters/openjiuwen-python | 0.1.0 | Source declaration |

The catalog `content_sha256` is `d19aadb93db961aa8749162c500d354815e5ae060e8f3aea761598daada24160`. Read `contentSha256` from `GET /api/v1/metrics/catalog?includeLow=true&envelope=true`. The YAML source digest is separate. Adapter versions describe the source baseline. Per-adapter runtime certification requires its own evidence.

All 17 v1 business events accept the exact `app_` aliases listed in the schema. The server canonicalizes before validation and persistence. Historical `mbank_` rows remain readable. Reuse event IDs on retries. Settled turns also use system, producer and turn identity. Send a result and all three closure fields together. Send card click, flow start and successful completion with correlated IDs. Use opaque user IDs.

The schema covers the public integration subset. Session projection allowlists, version-specific execution identity, producer registration, previously admitted visits, cross-event references, and permissions are additionally enforced at runtime. A 200 business response can contain an application error. Treat WAITING_SOURCE, NO_DATA and permission failures separately from zero. The demo seed flag affects registration only.

During startup or shutdown the ingestion filter can return HTTP 503 (NOT_READY) after authentication. Keep the original payload and event IDs, then retry with backoff when the platform is ready. An authentication failure requires credential review.
