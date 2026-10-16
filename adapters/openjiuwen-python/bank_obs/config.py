"""Bank observability configuration for the installable Jiuwen adapter.

Telemetry stays off unless the process explicitly sets OTEL_ENABLED.
Sampling stays 1.0. Prompt/completion redaction stays false (tier-4 keeps body text).
"""

from __future__ import annotations

import os
from dataclasses import dataclass
from pathlib import Path


def _flag(name: str, default: str) -> bool:
    return os.environ.get(name, default).strip().lower() in {"1", "true", "yes", "on"}


@dataclass(frozen=True)
class BankObsConfig:
    otel_enabled: bool
    exporter_type: str
    service_name: str
    sample_rate: float
    redact_prompts: bool
    redact_completions: bool
    log_messages: bool
    ingest_url: str
    ingest_token: str
    producer: str
    outbox_path: str
    capture_context: bool = False

    @property
    def telemetry_ready(self) -> bool:
        return self.otel_enabled and self.exporter_type == "otlp" and self.sample_rate == 1.0 and not self.redact_prompts and not self.redact_completions


def load_config() -> BankObsConfig:
    raw_rate = os.environ.get("OTEL_SAMPLE_RATE", "1.0")
    try:
        sample_rate = float(raw_rate)
    except ValueError:
        sample_rate = 1.0
    sample_rate = max(0.0, min(1.0, sample_rate))
    return BankObsConfig(
        otel_enabled=_flag("OTEL_ENABLED", "false"),
        exporter_type=os.environ.get("OTEL_EXPORTER_TYPE", "none"),
        service_name=os.environ.get("OTEL_SERVICE_NAME", "jiuwenclaw"),
        sample_rate=sample_rate,
        redact_prompts=_flag("OTEL_REDACT_PROMPTS", "false"),
        redact_completions=_flag("OTEL_REDACT_COMPLETIONS", "false"),
        log_messages=_flag("OTEL_LOG_MESSAGES", "true"),
        ingest_url=os.environ.get("BANK_OBS_INGEST_URL", "http://127.0.0.1:9090").rstrip("/"),
        ingest_token=os.environ.get("BANK_OBS_INGEST_TOKEN", ""),
        producer=os.environ.get("BANK_OBS_PRODUCER", "jiuwenswarm-mobile-bank-agent"),
        capture_context=_flag("BANK_OBS_CAPTURE_CONTEXT", "false"),
        outbox_path=str(
            Path(
                os.environ.get(
                    "BANK_OBS_OUTBOX_PATH",
                    str(Path.home() / ".jiuwenswarm" / "bank_obs_outbox.db"),
                )
            ).expanduser()
        ),
    )
