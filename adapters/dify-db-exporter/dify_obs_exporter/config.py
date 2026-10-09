"""Explicit settings for the Dify DB exporter.

Every required value is read here. A missing value is a loud warning that keeps
the exporter closed (session sink off / no start), never a silent drop and never
a guessed default. Mirrors the shape of ``bank_obs_lc/config.py`` (58 §A0).
"""

from __future__ import annotations

import os
from dataclasses import dataclass, field

# Server window this exporter was built against. DB schema drift is caught by
# schema_check.py; this version lock is the first line of defence (73 §8 DFY8).
REQUIRES_DIFY = ">=1.17,<1.18"

# Dify CE defaults OTEL_SAMPLING_RATE to 0.1 (ParentBased TraceIdRatioBased), so
# 90% of traces are dropped and ENABLE_OTEL is off by default. The exporter does
# not read traces, but it asserts the server value so a misconfiguration is loud
# instead of looking like "the app has no traffic".
DIFY_SERVER_FLAG_EXPECTED = {
    "ENABLE_OTEL": "true",
    "OTEL_SAMPLING_RATE": "1.0",
}

CURSOR_LOOKBACK_SECONDS_DEFAULT = 1800
BATCH_LIMIT_DEFAULT = 500
FIXED_SERVICE_NAME = "credit-mall-dify-exporter"


def _flag(value: str | None, default: str = "false") -> bool:
    return (default if value is None else str(value)).strip().lower() in {
        "1",
        "true",
        "yes",
        "on",
    }


def validate_server_flags(server_env: dict[str, str]) -> list[str]:
    """Return problems for the Dify server-side telemetry flags.

    ``server_env`` is the deployment manifest of the Dify CE instance, not this
    process' environment. Callers feed it from the compose file / deployment doc.
    """
    problems: list[str] = []
    enable = server_env.get("ENABLE_OTEL")
    if not _flag(enable, "false"):
        problems.append("ENABLE_OTEL is not enabled (default false, must be true)")
    rate = str(server_env.get("OTEL_SAMPLING_RATE", "0.1")).strip()
    if rate not in {"1", "1.0", "1.00"}:
        problems.append(
            f"OTEL_SAMPLING_RATE={rate} is not 1.0 "
            "(CE default 0.1 drops 90% of traces)"
        )
    return problems


@dataclass
class DifyExporterConfig:
    pg_dsn: str = ""
    otlp_endpoint: str = "http://127.0.0.1:4318"
    service_name: str = FIXED_SERVICE_NAME
    cursor_lookback_seconds: int = CURSOR_LOOKBACK_SECONDS_DEFAULT
    batch_limit: int = BATCH_LIMIT_DEFAULT
    mask_enabled: bool = True
    session_sink_url: str = ""
    session_sink_token: str = ""
    warnings: list[str] = field(default_factory=list)

    @property
    def can_start(self) -> bool:
        """A puller without a read-only DSN must refuse to start."""
        return bool(self.pg_dsn)

    @property
    def session_sink_ready(self) -> bool:
        return bool(self.session_sink_url and self.session_sink_token)

    def note_gaps(self) -> None:
        if not self.pg_dsn:
            self.warnings.append("DIFY_PG_DSN missing; exporter cannot start")
        if not self.session_sink_ready:
            self.warnings.append(
                "BANK_DFY_SESSION_SINK_URL/TOKEN missing; session sink closed"
            )
        if not self.mask_enabled:
            self.warnings.append(
                "BANK_DFY_MASK_ENABLED is false; bodies would leave unmasked"
            )
        if self.service_name != FIXED_SERVICE_NAME:
            self.warnings.append(
                f"DIFY_EXPORTER_SERVICE={self.service_name} "
                f"should be {FIXED_SERVICE_NAME} to stay distinct from Dify itself"
            )


def load_config(env: dict[str, str] | None = None) -> DifyExporterConfig:
    source = os.environ if env is None else env
    cfg = DifyExporterConfig(
        pg_dsn=source.get("DIFY_PG_DSN", ""),
        otlp_endpoint=source.get("OTEL_EXPORTER_OTLP_ENDPOINT", "http://127.0.0.1:4318"),
        service_name=source.get("DIFY_EXPORTER_SERVICE", FIXED_SERVICE_NAME),
        cursor_lookback_seconds=int(
            source.get("BANK_DFY_CURSOR_LOOKBACK", str(CURSOR_LOOKBACK_SECONDS_DEFAULT))
        ),
        batch_limit=int(source.get("BANK_DFY_BATCH_LIMIT", str(BATCH_LIMIT_DEFAULT))),
        mask_enabled=_flag(source.get("BANK_DFY_MASK_ENABLED"), "true"),
        session_sink_url=source.get("BANK_DFY_SESSION_SINK_URL", "").rstrip("/"),
        session_sink_token=source.get("BANK_DFY_SESSION_SINK_TOKEN", ""),
    )
    cfg.note_gaps()
    return cfg
