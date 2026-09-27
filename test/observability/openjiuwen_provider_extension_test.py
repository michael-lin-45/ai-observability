"""Exercise the provider adapter against the checked-out JiuwenSwarm SDK."""

from __future__ import annotations

import subprocess
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
JIUWEN_ROOT = ROOT.parent / "jiuwenswarm"
JIUWEN_PYTHON = JIUWEN_ROOT / ".venv" / "Scripts" / "python.exe"


class OpenJiuwenProviderExtensionTest(unittest.TestCase):
    def test_provider_extension_is_instantiable_and_delegates_default_bundle(self) -> None:
        if not JIUWEN_PYTHON.exists():
            self.skipTest("jiuwenswarm virtual environment is not available")

        script = "\n".join(
            [
                "import os, sys",
                f"sys.path.insert(0, {str(ROOT / 'adapters' / 'openjiuwen-python')!r})",
                f"sys.path.insert(0, {str(JIUWEN_ROOT)!r})",
                "from bank_obs.provider_ext import BankTelemetryProviderExtension",
                "from jiuwenswarm.extensions.sdk.telemetry_provider import TelemetryProviderExtension",
                "from jiuwenswarm.telemetry.config import TelemetryConfig",
                "assert issubclass(BankTelemetryProviderExtension, TelemetryProviderExtension)",
                "provider = BankTelemetryProviderExtension()",
                "assert provider.build_providers(TelemetryConfig()) is None",
                "ready = TelemetryConfig(enabled=True, traces_exporter='otlp', metrics_exporter='otlp', logs_exporter='otlp', sample_rate=1.0, redact_prompts=False, redact_completions=False, log_messages=True)",
                "assert provider.build_providers(ready) is None",
                "partial = TelemetryConfig(enabled=True, traces_exporter='otlp', metrics_exporter='none', logs_exporter='otlp', sample_rate=1.0, redact_prompts=False, redact_completions=False, log_messages=True)",
                "try:",
                "    provider.build_providers(partial)",
                "except ValueError as exc:",
                "    assert 'metrics' in str(exc).lower()",
                "else:",
                "    raise AssertionError('partial signal pipeline must fail closed')",
                "os.environ['OTEL_SAMPLE_RATE'] = 'not-a-rate'",
                "try:",
                "    provider.build_providers(ready)",
                "except ValueError as exc:",
                "    assert 'OTEL_SAMPLE_RATE' in str(exc)",
                "else:",
                "    raise AssertionError('malformed raw sample rate must fail closed')",
                "finally:",
                "    os.environ.pop('OTEL_SAMPLE_RATE', None)",
                "print('PROVIDER_EXTENSION_OK')",
            ]
        )
        result = subprocess.run(
            [str(JIUWEN_PYTHON), "-c", script],
            capture_output=True,
            text=True,
            timeout=45,
            check=False,
        )
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertIn("PROVIDER_EXTENSION_OK", result.stdout)

    def test_extension_loader_registers_provider_from_the_packaged_extension_root(self) -> None:
        if not JIUWEN_PYTHON.exists():
            self.skipTest("jiuwenswarm virtual environment is not available")

        extension_root = ROOT / "adapters" / "openjiuwen-python" / "bank_obs"
        script = "\n".join(
            [
                "import asyncio, sys",
                f"sys.path.insert(0, {str(ROOT / 'adapters' / 'openjiuwen-python')!r})",
                f"sys.path.insert(0, {str(JIUWEN_ROOT)!r})",
                "from types import SimpleNamespace",
                "from pathlib import Path",
                "from jiuwenswarm.extensions.loader import ExtensionLoader",
                "from jiuwenswarm.extensions.registry import ExtensionRegistry",
                "from jiuwenswarm.extensions.sdk.telemetry_provider import TelemetryProviderExtension",
                "registry = ExtensionRegistry(callback_framework=None, config={}, logger=SimpleNamespace(warning=lambda *_: None))",
                "loader = ExtensionLoader(registry)",
                f"loaded = asyncio.run(loader.load_extension(Path({str(extension_root)!r})))",
                "assert isinstance(loaded, TelemetryProviderExtension)",
                "assert registry.get_telemetry_provider_extension() is loaded",
                "print('PROVIDER_REGISTERED_OK')",
            ]
        )
        result = subprocess.run(
            [str(JIUWEN_PYTHON), "-c", script],
            capture_output=True,
            text=True,
            timeout=45,
            check=False,
        )
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertIn("PROVIDER_REGISTERED_OK", result.stdout)


if __name__ == "__main__":
    unittest.main()
