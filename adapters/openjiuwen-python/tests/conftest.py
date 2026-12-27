"""Exercise the legacy registry only on hosts that actually provide it."""

import pytest


@pytest.fixture
def legacy_telemetry():
    try:
        import jiuwenswarm.telemetry as telemetry
    except ModuleNotFoundError as exc:
        if exc.name not in {"jiuwenswarm", "jiuwenswarm.telemetry"}:
            raise
        return None
    return telemetry if callable(getattr(telemetry, "get_telemetry_runtime", None)) else None
