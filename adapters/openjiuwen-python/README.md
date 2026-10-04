# OpenJiuwen Python observability adapter

This package is installed alongside the existing `jiuwenswarm` runtime. The
`bank_obs` directory is both a `RailManager.import_extension` rail folder and
an `ExtensionLoader` provider-extension root (`extension.yaml` + `extension.py`).
It does not fork or patch upstream source. Upstream `TelemetryConfig` continues
to own OTLP exporter creation.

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

Native validation found the host RailManager reused tenant-wide registration
state across prewarm/session Agent instances. The local upstream fix and its
behavior tests are recorded in `docs/plans/jiuwen-resume-20261004/native-reconciliation-design.md`
in the platform repository. The adapter does not patch that host automatically.
The pinned host provider uses protocol value `http` for OTLP/HTTP protobuf;
do not substitute the SDK-wide spelling `http/protobuf` for this host enum.

Build from this directory with `uv build`. Install the built wheel into the
JiuwenSwarm environment and configure its `extensions.extension_dirs` to
include the parent directory containing `bank_obs`; import the same directory
as the `bank_obs` Rail extension. Do not install an OpenJiuwen runtime
dependency from this package; the host runtime provides its own compatible
SDK.
