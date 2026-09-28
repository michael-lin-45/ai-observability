"""Register the observability provider through JiuwenSwarm's ExtensionLoader."""

from __future__ import annotations

from .provider_ext import BankTelemetryProviderExtension


async def register_extensions(registry):
    extension = BankTelemetryProviderExtension()
    await extension.initialize(None)
    registry.register_telemetry_provider(extension)
    return extension
