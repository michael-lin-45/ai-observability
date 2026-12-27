# OpenJiuwen Python observability adapter

Install this package alongside the existing `jiuwenswarm` runtime. Import
`bank_obs` with `RailManager.import_extension` for session events and span
attribution. Provider registration depends on the host API.

| Host capability | Provider behavior |
| --- | --- |
| JiuwenSwarm with `register_telemetry_provider` and the provider SDK | Load `extension.yaml` and `extension.py` through `ExtensionLoader`. Host `TelemetryConfig` owns OTLP exporter creation. |
| WorkSwarm 0.2.10 and 0.2.11 with Gateway | With telemetry off, the loader returns no provider and the Rail works independently. With telemetry requested, registration raises `ProviderUnavailable` and `bank_obs.preflight.assess()` blocks even when the switches look valid. |

Treat a blocked preflight as a deployment failure for three-signal workloads.
Gateway tracing alone cannot verify metrics or logs. Use a host with the
provider API for those workloads. The adapter never installs a second global
provider or silently enables data export.

Telemetry remains opt-in. Enable `OTEL_ENABLED` and configure all three signal
pipelines, sampling, and content policy through the runtime's supported
configuration. Run the G-OTEL-1 preflight before accepting traffic. Session
events are reliable facts and are not inferred from sampled spans.

The sink refuses missing/blank session identity rather than inventing
`unknown-session`. After a new event is durably queued, it emits a best-effort
OTLP lifecycle log carrying only the actual event/session/turn/producer IDs
and boundary type, using the real span context. It does not forward all host
logs or prompt bodies. Log failure cannot undo the fact; retrying a fact does
not emit another lifecycle log. These logs are telemetry, not receipt truth.

Durable projection strings are tier-4 value-masked **before** SQLite persistence
and then bounded to 512 characters, including explicitly supplied projections.
The SessionEvent path does not traverse the Collector. Model-attempt exceptions
are diagnostic only: the outer invoke owns the final COMPLETED/FAILED/CANCELLED
event. Retry headers retain the persisted producer even after configuration
changes. Closing the sink stops new delivery; an in-flight worker keeps its DB
until the current ACK has been persisted, with bounded caller waiting.

Current core run roots are resolved by concrete session via its run registry;
when it has no matching owner, the legacy host registry is checked for that
same session, including SDKs without the new API. A late callback
must not borrow a different live session's root. The rail stamps only the invoke
boundary: model name/type comes from the real SDK model callback, never the
process MODEL_NAME or a latest-span-name lookup.

Native validation found the host RailManager reused tenant-wide registration
state across prewarm/session Agent instances. The local upstream fix and its
behavior tests are recorded in `docs/plans/jiuwen-resume-20261004/native-reconciliation-design.md`
in the platform repository. The adapter does not patch that host automatically.
The pinned host provider uses protocol value `http` for OTLP/HTTP protobuf;
do not substitute the SDK-wide spelling `http/protobuf` for this host enum.

Build from this directory with `uv build`. Install the built wheel into the
JiuwenSwarm environment. On a provider-capable host configure
`extensions.extension_dirs` to include the parent directory containing
`bank_obs`. Import the `bank_obs` folder itself as the Rail extension.
Do not install an OpenJiuwen runtime
dependency from this package; the host runtime provides its own compatible
SDK.
