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

Build from this directory with `uv build`. Install the built wheel into the
JiuwenSwarm environment and configure its `extensions.extension_dirs` to
include the parent directory containing `bank_obs`; import the same directory
as the `bank_obs` Rail extension. Do not install an OpenJiuwen runtime
dependency from this package; the host runtime provides its own compatible
SDK.
