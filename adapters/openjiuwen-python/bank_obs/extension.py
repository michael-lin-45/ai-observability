"""Register the observability provider through JiuwenSwarm's ExtensionLoader."""

from __future__ import annotations

from .config import load_config


class ProviderUnavailable(RuntimeError):
    """The host cannot install the bank's three-signal provider."""


def require_provider(registry=None):
    """Check the installed host at preflight or the actual registry at load time."""
    try:
        if registry is None:
            from jiuwenswarm.extensions.registry import ExtensionRegistry

            registry = ExtensionRegistry
        if not callable(getattr(registry, "register_telemetry_provider", None)):
            raise ProviderUnavailable("Host lacks register_telemetry_provider for G-OTEL-1")
        from .provider_ext import BankTelemetryProviderExtension
    except ImportError as exc:
        raise ProviderUnavailable(
            f"G-OTEL-1 provider dependency unavailable: {exc.name}"
        ) from exc
    return BankTelemetryProviderExtension


async def register_extensions(registry):
    # Gateway-only hosts can still load the Rail without enabling OTLP.
    if not callable(getattr(registry, "register_telemetry_provider", None)) and not load_config().otel_enabled:
        return None
    provider = require_provider(registry)
    extension = provider()
    await extension.initialize(None)
    registry.register_telemetry_provider(extension)
    return extension
