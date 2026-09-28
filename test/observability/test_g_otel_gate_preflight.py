import unittest
import sys
from pathlib import Path
import subprocess
import tempfile

sys.path.insert(0, str(Path(__file__).resolve().parents[2]))

from scripts.observability.g_otel_gate_preflight import (
    validate_collector_config,
    validate_config_map,
    validate_signal_endpoints,
)


EXPECTED_EXPORTER = "https://obs.example.internal/otlp"
EXPECTED_SIGNAL = "http://otel-collector.openjiuwen.svc:4318"
REPO_ROOT = Path(__file__).resolve().parents[2]
OTELCOL = REPO_ROOT / "observability" / "otelcol-contrib.exe"


VALID_CONFIG = f"""receivers:
  otlp:
    protocols:
      http:
        endpoint: 0.0.0.0:4318
exporters:
  otlphttp/platform:
    endpoint: {EXPECTED_EXPORTER}
    encoding: json
  otlphttp/loki:
    endpoint: http://loki.monitoring.svc:3100/otlp
    encoding: json
service:
  pipelines:
    traces:
      receivers: [otlp]
      exporters: [otlphttp/platform]
    metrics:
      receivers: [otlp]
      exporters: [otlphttp/platform]
    logs:
      receivers: [otlp]
      exporters: [otlphttp/loki]
"""


def config_map_for(collector_config):
    indented = "\n".join(
        f"    {line}" if line else "" for line in collector_config.rstrip().splitlines()
    )
    return f"""apiVersion: v1
kind: ConfigMap
metadata:
  name: openjiuwen-otel
data:
  otel-collector-config.yaml: |
{indented}
"""


class GOtelGatePreflightTest(unittest.TestCase):
    def test_accepts_complete_config_with_backend_and_loki_routes(self):
        issues = validate_collector_config(VALID_CONFIG, EXPECTED_EXPORTER)

        self.assertEqual([], issues)

    def test_rejects_logs_only_pipeline_and_names_missing_signals(self):
        logs_only = VALID_CONFIG.replace(
            "    traces:\n      receivers: [otlp]\n      exporters: [otlphttp/platform]\n"
            "    metrics:\n      receivers: [otlp]\n      exporters: [otlphttp/platform]\n",
            "",
        )

        issues = validate_collector_config(logs_only, EXPECTED_EXPORTER)

        self.assertTrue(any("traces" in issue for issue in issues), issues)
        self.assertTrue(any("metrics" in issue for issue in issues), issues)

    def test_rejects_trace_and_metric_exporters_that_do_not_reach_expected_ingress(self):
        wrong_exporter = VALID_CONFIG.replace(
            EXPECTED_EXPORTER, "https://third-party.example/otlp"
        )

        issues = validate_collector_config(wrong_exporter, EXPECTED_EXPORTER)

        self.assertTrue(any("traces" in issue and "endpoint" in issue for issue in issues), issues)
        self.assertTrue(any("metrics" in issue and "endpoint" in issue for issue in issues), issues)

    def test_rejects_config_map_without_both_otel_pipelines(self):
        logs_only = VALID_CONFIG.replace(
            "    traces:\n      receivers: [otlp]\n      exporters: [otlphttp/platform]\n"
            "    metrics:\n      receivers: [otlp]\n      exporters: [otlphttp/platform]\n",
            "",
        )

        issues = validate_config_map(config_map_for(logs_only), EXPECTED_EXPORTER)

        self.assertTrue(any("ConfigMap" in issue and "traces" in issue for issue in issues), issues)
        self.assertTrue(any("ConfigMap" in issue and "metrics" in issue for issue in issues), issues)

    def test_accepts_config_map_with_both_pipelines_and_preserved_loki_route(self):
        issues = validate_config_map(config_map_for(VALID_CONFIG), EXPECTED_EXPORTER)

        self.assertEqual([], issues)

    def test_rejects_partial_or_divergent_signal_endpoint_override(self):
        partial = {
            "OTEL_EXPORTER_OTLP_TRACES_ENDPOINT": EXPECTED_SIGNAL,
        }
        divergent = {
            "OTEL_EXPORTER_OTLP_TRACES_ENDPOINT": EXPECTED_SIGNAL,
            "OTEL_EXPORTER_OTLP_METRICS_ENDPOINT": "http://other-collector:4318",
            "OTEL_EXPORTER_OTLP_LOGS_ENDPOINT": EXPECTED_SIGNAL,
        }

        partial_issues = validate_signal_endpoints(partial, EXPECTED_SIGNAL)
        divergent_issues = validate_signal_endpoints(divergent, EXPECTED_SIGNAL)

        self.assertTrue(any("METRICS" in issue and "LOGS" in issue for issue in partial_issues), partial_issues)
        self.assertTrue(any("METRICS" in issue for issue in divergent_issues), divergent_issues)

    def test_accepts_three_explicit_signal_endpoints_at_same_expected_collector(self):
        endpoints = {
            f"OTEL_EXPORTER_OTLP_{signal}_ENDPOINT": EXPECTED_SIGNAL
            for signal in ("TRACES", "METRICS", "LOGS")
        }

        self.assertEqual([], validate_signal_endpoints(endpoints, EXPECTED_SIGNAL))

    def test_accepts_common_endpoint_when_all_signals_inherit_the_same_value(self):
        endpoints = {"OTEL_EXPORTER_OTLP_ENDPOINT": EXPECTED_SIGNAL}

        self.assertEqual([], validate_signal_endpoints(endpoints, EXPECTED_SIGNAL))

    def test_requires_json_encoding_on_the_platform_direct_exporter(self):
        protobuf_exporter = VALID_CONFIG.replace("    encoding: json\n", "", 1)

        issues = validate_collector_config(protobuf_exporter, EXPECTED_EXPORTER)

        self.assertTrue(any("encoding: json" in issue for issue in issues), issues)

    @unittest.skipUnless(OTELCOL.is_file(), "repo-local otelcol-contrib is not available")
    def test_cli_runs_collector_validation_and_reports_preflight_not_final_acceptance(self):
        with tempfile.TemporaryDirectory(prefix="g-otel-preflight-") as temp_dir:
            directory = Path(temp_dir)
            config_path = directory / "collector.yaml"
            config_map_path = directory / "configmap.yaml"
            endpoints_path = directory / "signal-endpoints.env"
            config_path.write_text(VALID_CONFIG, encoding="utf-8")
            config_map_path.write_text(config_map_for(VALID_CONFIG), encoding="utf-8")
            endpoints_path.write_text(
                "OTEL_EXPORTER_OTLP_ENDPOINT=" + EXPECTED_SIGNAL + "\n", encoding="utf-8"
            )
            command = [
                sys.executable,
                str(REPO_ROOT / "scripts" / "observability" / "g_otel_gate_preflight.py"),
                "--config",
                str(config_path),
                "--configmap",
                str(config_map_path),
                "--otelcol",
                str(OTELCOL),
                "--expected-exporter-endpoint",
                EXPECTED_EXPORTER,
                "--expected-signal-endpoint",
                EXPECTED_SIGNAL,
                "--signal-endpoints-file",
                str(endpoints_path),
            ]

            result = subprocess.run(command, check=False, capture_output=True, text=True, timeout=90)

        self.assertEqual(0, result.returncode, result.stdout + result.stderr)
        self.assertIn("CONFIG PREFLIGHT: PASS", result.stdout)
        self.assertIn("not final gate acceptance", result.stdout)
        self.assertNotIn("obs.example.internal", result.stdout + result.stderr)


if __name__ == "__main__":
    unittest.main()
