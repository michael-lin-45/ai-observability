"""Use JiuwenSwarm's standard providers after deployment config is loaded."""

from __future__ import annotations

import math
import os

from jiuwenswarm.extensions.sdk.telemetry_provider import TelemetryProviderExtension
from jiuwenswarm.extensions.types import ExtensionConfig
from jiuwenswarm.telemetry.config import TelemetryConfig


class BankTelemetryProviderExtension(TelemetryProviderExtension):
    """Delegate provider creation to the host's signal-specific OTLP config."""

    async def initialize(self, config: ExtensionConfig) -> None:
        # The host's telemetry configuration owns enablement and data egress.
        del config

    def build_providers(self, cfg: TelemetryConfig):
        if not cfg.enabled:
            return None

        missing = [
            signal
            for signal in ("traces", "metrics", "logs")
            if str(getattr(cfg, f"{signal}_exporter", "none")).strip().lower() != "otlp"
        ]
        if cfg.sample_rate != 1.0:
            missing.append("sample_rate=1.0")
        raw_sample_rate = os.getenv("OTEL_SAMPLE_RATE")
        if raw_sample_rate is not None and raw_sample_rate.strip():
            try:
                parsed_sample_rate = float(raw_sample_rate.strip())
            except ValueError:
                missing.append("OTEL_SAMPLE_RATE")
            else:
                if not math.isfinite(parsed_sample_rate) or parsed_sample_rate != 1.0:
                    missing.append("OTEL_SAMPLE_RATE=1.0")
        if cfg.redact_prompts or cfg.redact_completions:
            missing.append("prompt/completion redaction must remain disabled before governed masking")
        if not cfg.log_messages:
            missing.append("log_messages")
        if missing:
            raise ValueError("incomplete G-OTEL-1 profile: " + ", ".join(missing))

        # None asks JiuwenSwarm to build its standard providers from this config.
        return None
