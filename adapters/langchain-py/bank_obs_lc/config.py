"""Explicit settings. Missing ingest token is a loud failure, not a silent drop."""

from __future__ import annotations

import os
from dataclasses import dataclass, field

LEGACY_KEYS = ("LANGSMITH_OTEL_ENABLED", "LANGSMITH_OTEL_ONLY")
TRACE_SESSION_KEY = "langsmith.trace.session_id"
REQUIRES = {
    "langgraph": ">=1.2,<2",
    "langsmith": ">=0.9",
    "langchain_core": ">=1.6,<2",
}


def _flag(value: str | None, default: str) -> bool:
    return (default if value is None else value).strip().lower() in {"1", "true", "yes", "on"}


def _version_tuple(text: str) -> tuple[int, ...]:
    parts: list[int] = []
    for piece in text.split("."):
        digits = ""
        for ch in piece:
            if ch.isdigit():
                digits += ch
            else:
                break
        parts.append(int(digits or "0"))
    return tuple(parts)


def satisfies(spec: str, version: str) -> bool:
    current = _version_tuple(version)
    for clause in spec.split(","):
        clause = clause.strip()
        if clause.startswith(">="):
            if current < _version_tuple(clause[2:]):
                return False
        elif clause.startswith("<"):
            if current >= _version_tuple(clause[1:]):
                return False
        elif clause.startswith("=="):
            if current != _version_tuple(clause[2:]):
                return False
        else:
            return False
    return True


def unmet_requirements(installed: dict[str, str], requires: dict[str, str] | None = None) -> list[str]:
    spec = requires or REQUIRES
    missing = []
    for name, constraint in spec.items():
        found = installed.get(name)
        if not found or not satisfies(constraint, found):
            missing.append(f"{name} {constraint} (found {found or 'absent'})")
    return missing


def validate_manifest(env: dict[str, str]) -> list[str]:
    problems = []
    for key in LEGACY_KEYS:
        if str(env.get(key, "")).strip():
            problems.append(key)
    if _flag(env.get("LANGSMITH_HIDE_INPUTS"), "false"):
        problems.append("LANGSMITH_HIDE_INPUTS")
    if _flag(env.get("LANGSMITH_HIDE_OUTPUTS"), "false"):
        problems.append("LANGSMITH_HIDE_OUTPUTS")
    return problems


@dataclass
class BankLcConfig:
    enabled: bool = True
    tracing_mode: str = "otel"
    project: str = ""
    endpoint: str = "http://127.0.0.1:4318"
    service_name: str = "credit-mall-lc-agent"
    resource_attributes: str = "deployment.environment.name=credit-mall,app.id=credit-mall"
    sampling_rate: float = 1.0
    span_queue_size: int = 8192
    hide_inputs: bool = False
    hide_outputs: bool = False
    ingest_url: str = ""
    ingest_token: str = ""
    topology_mode: str = "static_api"
    producer: str = "credit-mall-lc-agent"
    warnings: list[str] = field(default_factory=list)

    @property
    def ingest_ready(self) -> bool:
        return bool(self.ingest_url and self.ingest_token)

    def note_ingest_gap(self) -> None:
        if self.enabled and not self.ingest_token:
            self.warnings.append("BANK_LC_INGEST_TOKEN missing; session sink closed")


def load_config(env: dict[str, str] | None = None) -> BankLcConfig:
    source = os.environ if env is None else env
    raw_rate = source.get("LANGSMITH_TRACING_SAMPLING_RATE", "1.0")
    try:
        sampling = float(raw_rate)
    except ValueError:
        sampling = 1.0
    cfg = BankLcConfig(
        enabled=_flag(source.get("BANK_LC_ENABLED"), "true"),
        tracing_mode=source.get("LANGSMITH_TRACING_MODE", "otel"),
        project=source.get("LANGSMITH_PROJECT", ""),
        endpoint=source.get("OTEL_EXPORTER_OTLP_ENDPOINT", "http://127.0.0.1:4318"),
        service_name=source.get("OTEL_SERVICE_NAME", "credit-mall-lc-agent"),
        resource_attributes=source.get(
            "OTEL_RESOURCE_ATTRIBUTES",
            "deployment.environment.name=credit-mall,app.id=credit-mall",
        ),
        sampling_rate=sampling,
        span_queue_size=int(source.get("BANK_LC_SPAN_QUEUE_SIZE", "8192")),
        hide_inputs=_flag(source.get("LANGSMITH_HIDE_INPUTS"), "false"),
        hide_outputs=_flag(source.get("LANGSMITH_HIDE_OUTPUTS"), "false"),
        ingest_url=source.get("BANK_LC_INGEST_URL", "").rstrip("/"),
        ingest_token=source.get("BANK_LC_INGEST_TOKEN", ""),
        topology_mode=source.get("BANK_LC_TOPOLOGY_MODE", "static_api"),
        producer=source.get("BANK_LC_PRODUCER", "credit-mall-lc-agent"),
    )
    cfg.warnings.extend(validate_manifest(dict(source)))
    cfg.note_ingest_gap()
    if cfg.topology_mode == "server_api":
        cfg.warnings.append("LC-Q4 server_api is not approved")
    return cfg
