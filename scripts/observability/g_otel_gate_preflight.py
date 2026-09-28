#!/usr/bin/env python3
"""Fail-closed, read-only G-OTEL-1 configuration preflight.

This checks rendered Collector configuration and effective OTLP endpoint
configuration. It deliberately does not claim G-OTEL-1 acceptance: a real
trace and metric must still be observed in the platform before the gate passes.
"""

from __future__ import annotations

import argparse
import re
import subprocess
import sys
from pathlib import Path
from typing import Iterable


SIGNAL_ENV_KEYS = {
    signal: f"OTEL_EXPORTER_OTLP_{signal}_ENDPOINT"
    for signal in ("TRACES", "METRICS", "LOGS")
}
GENERIC_ENDPOINT_KEY = "OTEL_EXPORTER_OTLP_ENDPOINT"


def _without_comment(line: str) -> str:
    return re.sub(r"\s+#.*$", "", line).rstrip()


def _indent(line: str) -> int:
    return len(line) - len(line.lstrip(" "))


def _top_level_section(lines: list[str], section: str) -> tuple[int, int] | None:
    start = None
    for index, line in enumerate(lines):
        if re.match(rf"^{re.escape(section)}:\s*(?:#.*)?$", _without_comment(line)):
            start = index
            break
    if start is None:
        return None

    end = len(lines)
    for index in range(start + 1, len(lines)):
        current = _without_comment(lines[index])
        if current.strip() and _indent(current) == 0 and re.match(r"^[A-Za-z0-9_.-]+:", current):
            end = index
            break
    return start, end


def _parse_list_value(lines: list[str], index: int, key_indent: int, raw_value: str) -> set[str]:
    value = raw_value.strip()
    if value.startswith("[") and value.endswith("]"):
        return {
            item.strip().strip("\"'")
            for item in value[1:-1].split(",")
            if item.strip()
        }
    if value:
        return {value.strip("\"'")}

    values: set[str] = set()
    for line in lines[index + 1 :]:
        clean = _without_comment(line)
        if clean.strip() and _indent(clean) <= key_indent:
            break
        match = re.match(r"^\s*-\s*([^\s#]+)", clean)
        if match:
            values.add(match.group(1).strip("\"'"))
    return values


def _pipeline_exporters(config_text: str) -> tuple[dict[str, set[str]], list[str]]:
    lines = config_text.splitlines()
    issues: list[str] = []
    service_section = _top_level_section(lines, "service")
    if service_section is None:
        return {}, ["Collector config is missing top-level service section"]

    service_start, service_end = service_section
    pipelines_index = None
    for index in range(service_start + 1, service_end):
        clean = _without_comment(lines[index])
        if clean.strip() and re.match(r"^\s+pipelines:\s*$", clean):
            pipelines_index = index
            break
    if pipelines_index is None:
        return {}, ["Collector config is missing service.pipelines"]

    pipelines_indent = _indent(_without_comment(lines[pipelines_index]))
    pipeline_indent: int | None = None
    result: dict[str, set[str]] = {}
    current_pipeline: str | None = None
    current_pipeline_indent = -1
    for index in range(pipelines_index + 1, service_end):
        clean = _without_comment(lines[index])
        if not clean.strip():
            continue
        current_indent = _indent(clean)
        if current_indent <= pipelines_indent:
            break
        if pipeline_indent is None:
            pipeline_indent = current_indent
        if current_indent == pipeline_indent:
            match = re.match(r"^\s*([A-Za-z0-9_.-]+):\s*(?:#.*)?$", clean)
            if match:
                current_pipeline = match.group(1)
                current_pipeline_indent = current_indent
                result.setdefault(current_pipeline, set())
            continue
        if current_pipeline is None or current_indent <= current_pipeline_indent:
            continue
        exporter_match = re.match(r"^\s*exporters:\s*(.*?)\s*$", clean)
        if exporter_match:
            result[current_pipeline].update(
                _parse_list_value(lines[:service_end], index, current_indent, exporter_match.group(1))
            )

    if not result:
        issues.append("Collector config has no parseable service.pipelines entries")
    for signal in ("traces", "metrics"):
        if signal not in result:
            issues.append(f"Collector service.pipelines is missing {signal}")
        elif not result[signal]:
            issues.append(f"Collector {signal} pipeline has no exporters")
    return result, issues


def _exporter_settings(config_text: str) -> dict[str, dict[str, str]]:
    lines = config_text.splitlines()
    section = _top_level_section(lines, "exporters")
    if section is None:
        return {}
    start, end = section
    entries: dict[str, dict[str, str]] = {}
    entry_indent: int | None = None
    current: str | None = None
    current_indent = -1
    for line in lines[start + 1 : end]:
        clean = _without_comment(line)
        if not clean.strip():
            continue
        current_indent = _indent(clean)
        if entry_indent is None:
            entry_indent = current_indent
        if current_indent == entry_indent:
            match = re.match(r"^\s*([^\s:]+):\s*(?:#.*)?$", clean)
            if match:
                current = match.group(1).strip("\"'")
                entries[current] = {}
            continue
        if current is None or current_indent <= entry_indent:
            continue
        setting = re.match(r"^\s*(endpoint|encoding):\s*(.*?)\s*$", clean)
        if setting:
            entries[current][setting.group(1)] = setting.group(2).strip().strip("\"'")
    return entries


def _normalized_endpoint(value: str | None) -> str:
    return (value or "").strip().strip("\"'").rstrip("/").casefold()


def validate_collector_config(config_text: str, expected_exporter_endpoint: str) -> list[str]:
    pipelines, issues = _pipeline_exporters(config_text)
    exporters = _exporter_settings(config_text)
    expected = _normalized_endpoint(expected_exporter_endpoint)

    for signal in ("traces", "metrics"):
        refs = pipelines.get(signal, set())
        matching = [
            name
            for name in refs
            if _normalized_endpoint(exporters.get(name, {}).get("endpoint")) == expected
        ]
        if not matching:
            if refs and any(name not in exporters for name in refs):
                issues.append(f"Collector {signal} pipeline references an exporter without a parseable endpoint")
            else:
                issues.append(f"Collector {signal} pipeline has no exporter endpoint matching the expected ingress")
            continue
        for name in matching:
            encoding = exporters[name].get("encoding", "").casefold()
            if encoding != "json":
                issues.append(f"Collector {signal} exporter {name} must explicitly use encoding: json")

    log_refs = pipelines.get("logs", set())
    if not log_refs:
        issues.append("Collector logs pipeline is missing or has no exporters; preserve the existing Loki route")
    elif not any(
        "loki" in name.casefold()
        or "loki" in exporters.get(name, {}).get("endpoint", "").casefold()
        for name in log_refs
    ):
        issues.append("Collector logs pipeline does not retain a Loki exporter route")
    return issues


def _embedded_collector_configs(config_map_text: str) -> list[str]:
    lines = config_map_text.splitlines()
    configs: list[str] = []
    for index, line in enumerate(lines):
        clean = _without_comment(line)
        if not re.match(r"^\s*[^:]+:\s*\|[-+]?\s*$", clean):
            continue
        block_indent = _indent(clean)
        block: list[str] = []
        for body_line in lines[index + 1 :]:
            if body_line.strip() and _indent(body_line) <= block_indent:
                break
            block.append(body_line)
        nonblank_indents = [_indent(item) for item in block if item.strip()]
        if not nonblank_indents:
            continue
        dedent_by = min(nonblank_indents)
        candidate = "\n".join(item[dedent_by:] if item.strip() else "" for item in block)
        if re.search(r"^service:\s*$", candidate, re.MULTILINE) and re.search(
            r"^\s+pipelines:\s*$", candidate, re.MULTILINE
        ):
            configs.append(candidate)
    return configs


def validate_config_map(config_map_text: str, expected_exporter_endpoint: str) -> list[str]:
    embedded = _embedded_collector_configs(config_map_text)
    if not embedded:
        return ["ConfigMap has no parseable embedded Collector config block"]
    issues: list[str] = []
    for config_index, config in enumerate(embedded, start=1):
        for issue in validate_collector_config(config, expected_exporter_endpoint):
            issues.append(f"ConfigMap config #{config_index}: {issue.removeprefix('Collector ')}")
    return issues


def validate_signal_endpoints(settings: dict[str, str], expected_endpoint: str) -> list[str]:
    normalized_settings = {key.strip(): value.strip() for key, value in settings.items()}
    generic = normalized_settings.get(GENERIC_ENDPOINT_KEY)
    expected = _normalized_endpoint(expected_endpoint)
    effective: dict[str, str] = {}
    for signal, env_key in SIGNAL_ENV_KEYS.items():
        value = normalized_settings.get(env_key) or generic
        if value:
            effective[signal] = value

    missing = [signal for signal in SIGNAL_ENV_KEYS if signal not in effective]
    issues: list[str] = []
    if missing:
        issues.append(
            "Effective OTLP endpoint evidence is missing for signals: " + ", ".join(missing)
        )
    divergent = [
        signal
        for signal, value in effective.items()
        if _normalized_endpoint(value) != expected
    ]
    if divergent:
        issues.append(
            "Effective OTLP endpoint does not match the required shared Collector for signals: "
            + ", ".join(divergent)
        )
    return issues


def _read_endpoint_projection(path: Path) -> tuple[dict[str, str], list[str]]:
    try:
        contents = path.read_text(encoding="utf-8")
    except OSError:
        return {}, ["Cannot read the endpoint-only environment projection"]
    allowed = set(SIGNAL_ENV_KEYS.values()) | {GENERIC_ENDPOINT_KEY}
    values: dict[str, str] = {}
    for raw_line in contents.splitlines():
        line = raw_line.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        key, value = line.split("=", 1)
        key = key.strip()
        if key not in allowed:
            continue
        value = value.strip().strip("\"'")
        if key in values and _normalized_endpoint(values[key]) != _normalized_endpoint(value):
            return {}, [f"Endpoint projection contains conflicting duplicate key {key}"]
        values[key] = value
    return values, []


def _run_collector_validate(executable: Path, config_path: Path) -> str | None:
    if not executable.is_file():
        return "otelcol-contrib executable was not found"
    if not config_path.is_file():
        return "Collector config file was not found"
    try:
        result = subprocess.run(
            [str(executable), "validate", "--config", str(config_path)],
            check=False,
            capture_output=True,
            text=True,
            timeout=60,
        )
    except (OSError, subprocess.TimeoutExpired):
        return "otelcol-contrib validate could not complete"
    if result.returncode != 0:
        return f"otelcol-contrib validate failed with exit code {result.returncode}"
    return None


def _read_utf8(path: Path, label: str) -> tuple[str | None, str | None]:
    try:
        return path.read_text(encoding="utf-8"), None
    except OSError:
        return None, f"Cannot read {label}"


def _build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--config", required=True, type=Path, help="Rendered, concrete Collector YAML")
    parser.add_argument("--configmap", required=True, type=Path, help="Rendered ConfigMap YAML containing Collector config")
    parser.add_argument("--otelcol", required=True, type=Path, help="Path to otelcol-contrib executable")
    parser.add_argument("--expected-exporter-endpoint", required=True, help="Required downstream platform ingress")
    parser.add_argument("--expected-signal-endpoint", required=True, help="Required shared application-to-Collector endpoint")
    parser.add_argument(
        "--signal-endpoints-file",
        required=True,
        type=Path,
        help="Endpoint-only projection containing only OTEL_EXPORTER_OTLP_* endpoint variables",
    )
    return parser


def main(argv: Iterable[str] | None = None) -> int:
    args = _build_parser().parse_args(argv)
    issues: list[str] = []
    config_text, error = _read_utf8(args.config, "Collector config")
    if error:
        issues.append(error)
    elif config_text is not None:
        issues.extend(validate_collector_config(config_text, args.expected_exporter_endpoint))

    config_map_text, error = _read_utf8(args.configmap, "rendered ConfigMap")
    if error:
        issues.append(error)
    elif config_map_text is not None:
        issues.extend(validate_config_map(config_map_text, args.expected_exporter_endpoint))

    endpoint_settings, endpoint_errors = _read_endpoint_projection(args.signal_endpoints_file)
    issues.extend(endpoint_errors)
    if not endpoint_errors:
        issues.extend(validate_signal_endpoints(endpoint_settings, args.expected_signal_endpoint))

    collector_error = _run_collector_validate(args.otelcol, args.config)
    if collector_error:
        issues.append(collector_error)

    if issues:
        print("G-OTEL-1 CONFIG PREFLIGHT: BLOCKED")
        for issue in issues:
            print(f"- {issue}")
        return 1

    print("G-OTEL-1 CONFIG PREFLIGHT: PASS")
    print("This is not final gate acceptance: observe a real trace and metric in the platform before enabling OTEL.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
