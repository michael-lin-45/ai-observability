"""Fail closed when bank telemetry is not explicitly enabled.

A blocked probe names the switch. It must not be reported as an empty platform.
"""

from __future__ import annotations

from .config import BankObsConfig, load_config
from .extension import ProviderUnavailable, require_provider


def assess(config: BankObsConfig | None = None) -> dict:
    cfg = config if config is not None else load_config()
    if cfg.telemetry_ready:
        try:
            require_provider()
        except ProviderUnavailable as exc:
            return {
                "blocked": True,
                "switch": "register_telemetry_provider",
                "reason": "TELEMETRY_PROVIDER_UNAVAILABLE",
                "message": str(exc),
                "platform_has_no_data": False,
            }
        return {
            "blocked": False,
            "switch": "OTEL_ENABLED",
            "reason": None,
            "message": "Telemetry switches and host provider API available. Verify signal delivery separately.",
            "platform_has_no_data": False,
        }
    missing = ["OTEL_ENABLED"] if not cfg.otel_enabled else []
    if cfg.otel_enabled and cfg.exporter_type != "otlp":
        missing.append("OTEL_EXPORTER_TYPE=otlp")
    if cfg.otel_enabled and cfg.sample_rate != 1.0:
        missing.append("OTEL_SAMPLE_RATE=1.0")
    if cfg.redact_prompts:
        missing.append("OTEL_REDACT_PROMPTS=false")
    if cfg.redact_completions:
        missing.append("OTEL_REDACT_COMPLETIONS=false")
    named = ", ".join(missing) if missing else "OTEL_ENABLED"
    return {
        "blocked": True,
        "switch": "OTEL_ENABLED",
        "reason": "TELEMETRY_SWITCH_OFF",
        "message": f"Preflight blocked until {named} is set. Do not report this as platform has no data.",
        "platform_has_no_data": False,
    }
