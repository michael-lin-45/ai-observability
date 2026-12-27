"""Provider registration is optional only when telemetry is disabled."""

import asyncio
from pathlib import Path
import sys

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from bank_obs.extension import ProviderUnavailable, register_extensions
from bank_obs.preflight import assess


def test_gateway_without_provider_hook_can_load_only_with_telemetry_off(monkeypatch):
    registry = object()
    monkeypatch.setenv("OTEL_ENABLED", "false")
    assert asyncio.run(register_extensions(registry)) is None
    monkeypatch.setenv("OTEL_ENABLED", "true")
    with pytest.raises(ProviderUnavailable, match="register_telemetry_provider"):
        asyncio.run(register_extensions(registry))


def test_preflight_requires_provider_even_with_valid_switches(monkeypatch):
    monkeypatch.setenv("OTEL_ENABLED", "true")
    monkeypatch.setenv("OTEL_EXPORTER_TYPE", "otlp")
    monkeypatch.setenv("OTEL_SAMPLE_RATE", "1")
    monkeypatch.setenv("OTEL_REDACT_PROMPTS", "false")
    monkeypatch.setenv("OTEL_REDACT_COMPLETIONS", "false")
    # A missing dependency in an otherwise installed SDK must also block.
    monkeypatch.setitem(sys.modules, "jiuwenswarm.extensions.registry", None)
    report = assess()
    assert report["blocked"]
    assert report["reason"] == "TELEMETRY_PROVIDER_UNAVAILABLE"
    assert not report["platform_has_no_data"]
