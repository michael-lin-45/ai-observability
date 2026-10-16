"""Fail closed when bank telemetry is not explicitly enabled.

A blocked probe names the switch. It must not be reported as an empty platform.
"""

from __future__ import annotations

from .config import BankObsConfig, load_config


def assess(config: BankObsConfig | None = None) -> dict:
    cfg = config if config is not None else load_config()
    if cfg.telemetry_ready:
        return {
            "blocked": False,
            "switch": "OTEL_ENABLED",
            "reason": None,
            "message": "Telemetry preflight passed.",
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
