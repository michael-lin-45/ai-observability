#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""P06 / EVT-10：把四层原件拼起来，再交给逐 ID 差分器判定。

这个脚本只做「装配」，不做判定，也不补任何缺失层：
  export    tapA 台账（SDK 导出套接字线抓，protobuf 解析后的 span 身份）
  collector otelcol 的 file exporter（collector 实际导出的 OTLP/JSON 行）
  ingest    tapB 台账（collector 交给平台、平台真正收到的那一批）
  persist   平台 H2 `spans` 表（CSV 导出；由调用方在**停栈之后**导出，避免库锁）

任何一层文件缺失 → 该层传 None，差分器判 UNDECIDED（如实报未证），绝不拿别的层顶替。
台账里出现 parseError（无法解析的导出体）也直接算缺陷，不当作「没有 span」。

用法：
  python -X utf8 test/observability/p06_span_layers_collect.py \
      --dir tmp/test/window-1102/p06-layers \
      --spans-csv tmp/test/window-1102/p06-layers/spans.csv \
      --run-id <sessionId> [--adapter-scope bank.adapter] \
      [--report report.json]

多轮正式复算必须声明预期 session。省略时即使收到的轮次自身齐全，组合也不得 PASS：
  python -X utf8 test/observability/p06_span_layers_collect.py \
      --group-by-session --dirs <round-a>,<round-b> \
      --spans-csv <spans.csv> \
      --expected-sessions <session-a>,<session-b>
"""

from __future__ import annotations

import argparse
import csv
import io
import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

from jiuwen_sdk_span_source_diff import classify  # noqa: E402

LEDGER_FILES = {
    "export": "export-tap.jsonl",
    "ingest": "ingest-tap.jsonl",
}
COLLECTOR_FILE = "collector-traces.jsonl"


def _read_jsonl(path: Path):
    records = []
    with io.open(path, encoding="utf-8") as handle:
        for line in handle:
            line = line.strip()
            if line:
                records.append(json.loads(line))
    return records


def _tap_layer(path: Path):
    """Tap ledger → (span entries, parse errors). Keeps duplicates visible."""
    spans = []
    errors = []
    for record in _read_jsonl(path):
        if record.get("parseError"):
            errors.append({"label": record.get("label"), "parseError": record.get("parseError")})
        for span in record.get("spans") or []:
            entry = dict(span)
            entry.setdefault("_scope", span.get("_scope"))
            spans.append(entry)
    return spans, errors


def _otlp_value(value):
    """OTLP/JSON AnyValue → plain value (string/bool/int/double), else None."""
    if not isinstance(value, dict):
        return None
    for key, plain in (("stringValue", str), ("boolValue", bool), ("intValue", int),
                       ("doubleValue", float)):
        if key in value:
            return value[key]
    return None


def _collector_layer(path: Path):
    """otelcol file exporter writes one OTLP/JSON document per line.

    Attributes arrive as a KeyValue list here (that is the wire shape), so they are
    flattened to a dict: the session attribution and the scope check both read them.
    """
    spans = []
    for record in _read_jsonl(path):
        for resource in record.get("resourceSpans") or []:
            service = None
            for attribute in ((resource.get("resource") or {}).get("attributes") or []):
                if attribute.get("key") == "service.name":
                    service = _otlp_value(attribute.get("value"))
            for scope in resource.get("scopeSpans") or []:
                scope_name = (scope.get("scope") or {}).get("name")
                for span in scope.get("spans") or []:
                    entry = dict(span)
                    entry["_scope"] = scope_name
                    entry["serviceName"] = service
                    attributes = {}
                    for attribute in span.get("attributes") or []:
                        key = attribute.get("key")
                        if key:
                            attributes[key] = _otlp_value(attribute.get("value"))
                    entry["attributes"] = attributes
                    spans.append(entry)
    return spans


def _persist_layer(path: Path):
    """H2 `spans` rows exported as CSV: the durable truth, nothing inferred."""
    spans = []
    with io.open(path, encoding="utf-8", newline="") as handle:
        for row in csv.DictReader(handle):
            spans.append({
                "spanId": (row.get("SPAN_ID") or row.get("span_id") or "").strip(),
                "traceId": (row.get("TRACE_ID") or row.get("trace_id") or "").strip(),
                "parentSpanId": (row.get("PARENT_SPAN_ID") or row.get("parent_span_id") or "").strip(),
                "name": row.get("OPERATION_NAME") or row.get("operation_name"),
                "serviceName": row.get("SERVICE_NAME") or row.get("service_name"),
            })
    return spans


def collect(directory: Path, spans_csv: Path | None, run_id: str | None = None,
            adapter_scope: str | None = None, allowed_scopes=None,
            adapter_scope_prefix: str | None = None):
    layers = {}
    notes = []
    for layer, name in LEDGER_FILES.items():
        path = directory / name
        if path.exists():
            spans, errors = _tap_layer(path)
            layers[layer] = spans
            for error in errors:
                notes.append(f"{layer} parseError: {error['parseError']}")
        else:
            layers[layer] = None
            notes.append(f"{layer} ledger missing: {path}")

    collector_path = directory / COLLECTOR_FILE
    if collector_path.exists():
        layers["collector"] = _collector_layer(collector_path)
    else:
        layers["collector"] = None
        notes.append(f"collector file missing: {collector_path}")

    if spans_csv is not None and spans_csv.exists():
        rows = _persist_layer(spans_csv)
        # The observability DB is a shared, long-lived database: it carries earlier runs.
        # Scope the persist layer to the trace ids this run actually exported, and say
        # how many historical rows were left out, so the number stays auditable instead
        # of silently disappearing. A span that was exported but never persisted is
        # still reported as MISSING_AT_PERSISTENCE, because absence is the signal.
        trace_scope = {str(entry.get("traceId")) for entry in (layers.get("export") or [])
                       if entry.get("traceId")}
        if trace_scope:
            kept = [row for row in rows if str(row.get("traceId")) in trace_scope]
            notes.append(f"persist scoped to {len(trace_scope)} exported trace id(s): "
                         f"kept {len(kept)} of {len(rows)} rows")
            layers["persist"] = kept
        else:
            notes.append("persist not scoped: export layer carried no trace id")
            layers["persist"] = rows
    else:
        layers["persist"] = None
        notes.append(f"persist csv missing: {spans_csv}")

    report = classify(layers["export"], layers["collector"], layers["ingest"], layers["persist"],
                      run_id=run_id, adapter_scope=adapter_scope,
                      allowed_scopes=allowed_scopes or (),
                      adapter_scope_prefix=adapter_scope_prefix)
    report["layerCounts"] = {layer: (None if value is None else len(value)) for layer, value in layers.items()}
    report["notes"] = notes
    blockers = [note for note in notes if "parseError" in note]
    if blockers:
        # A readable span set must not hide an unreadable sibling record.
        report["verdict"] = "RED"
        report["blockers"] = blockers
        report["summary"] = "parseError blocked the round"
        report.setdefault("findings", [])
        for blocker in blockers:
            report["findings"].append({"spanId": None, "reasons": ["PARSE_ERROR"], "detail": blocker})
    return report


SESSION_ATTR = "session.id"


def _session_of(entry):
    attributes = entry.get("attributes") or {}
    if isinstance(attributes, dict):
        return attributes.get(SESSION_ATTR)
    return None


def _trace_ids(spans):
    return {str(entry.get("traceId")) for entry in spans if entry.get("traceId")}


def _overall_verdict(reports, blockers, expected_declared):
    if blockers or any(report.get("verdict") == "RED" for report in reports.values()):
        return "RED"
    # Received sessions alone cannot prove the planned rounds were all present.
    if not expected_declared:
        return "UNDECIDED"
    if not reports or any(report.get("verdict") != "PASS" for report in reports.values()):
        return "UNDECIDED"
    return "PASS"


def collect_by_session(directories, spans_csv: Path | None, adapter_scope: str | None = None,
                       expected_sessions=None, allowed_scopes=None,
                       adapter_scope_prefix: str | None = None):
    """Group every layer by the span's own ``session.id``.

    The session set is the union of export, collector and ingest. A round that exists
    only downstream, a span with no session, a parse error, a missing ledger in a
    requested directory, or an expected session that never appears all block the
    combined verdict. Historical persist rows whose trace never appears in those
    sessions stay in the note; they are not a new defect.
    """
    export, ingest, collector = [], [], []
    notes = []
    blockers = []
    for directory in directories:
        directory = Path(directory)
        for target, name in ((export, LEDGER_FILES["export"]), (ingest, LEDGER_FILES["ingest"])):
            path = directory / name
            if path.exists():
                spans, errors = _tap_layer(path)
                target.extend(spans)
                for error in errors:
                    message = f"{path.name} parseError: {error['parseError']}"
                    notes.append(message)
                    blockers.append(message)
            else:
                message = f"ledger missing: {path}"
                notes.append(message)
                blockers.append(message)
        collector_path = directory / COLLECTOR_FILE
        if collector_path.exists():
            collector.extend(_collector_layer(collector_path))
        else:
            message = f"collector file missing: {collector_path}"
            notes.append(message)
            blockers.append(message)

    def group(spans):
        grouped = {}
        unattributed = []
        for entry in spans:
            session = _session_of(entry)
            if not session:
                unattributed.append(entry)
                continue
            grouped.setdefault(str(session), []).append(entry)
        return grouped, unattributed

    export_by_session, export_unattributed = group(export)
    ingest_by_session, ingest_unattributed = group(ingest)
    collector_by_session, collector_unattributed = group(collector)
    for label, rows in (("export", export_unattributed), ("ingest", ingest_unattributed),
                        ("collector", collector_unattributed)):
        if rows:
            message = f"{len(rows)} {label} span(s) carry no {SESSION_ATTR} and cannot be attributed"
            notes.append(message)
            blockers.append(message)

    session_traces = {}
    for grouped in (export_by_session, collector_by_session, ingest_by_session):
        for session, spans in grouped.items():
            session_traces.setdefault(session, set()).update(_trace_ids(spans))

    persist_rows = _persist_layer(Path(spans_csv)) if spans_csv and Path(spans_csv).exists() else None
    if spans_csv is not None and not Path(spans_csv).exists():
        message = f"persist csv missing: {spans_csv}"
        notes.append(message)
        blockers.append(message)
    if persist_rows is not None:
        attributed = set()
        for traces in session_traces.values():
            attributed.update(traces)
        kept = sum(1 for row in persist_rows if str(row.get("traceId")) in attributed)
        notes.append(f"persist scoped to {len(attributed)} attributed trace id(s): "
                     f"kept {kept} of {len(persist_rows)} rows")

    declared = [str(item).strip() for item in (expected_sessions or []) if str(item).strip()]
    if len(declared) != len(set(declared)):
        blockers.append("DUPLICATE_EXPECTED_SESSION")
    if declared:
        for extra in sorted(set(session_traces) - set(declared)):
            blockers.append(f"UNEXPECTED_SESSION:{extra}")
    reports = {}
    for session in declared:
        if session in session_traces:
            continue
        message = f"MISSING_ROUND:{session}"
        notes.append(message)
        blockers.append(message)
        reports[session] = {
            "verdict": "RED",
            "summary": "expected round has no span in any layer",
            "sessionId": session,
            "findings": [{"spanId": None, "reasons": ["MISSING_ROUND"], "counts": {}}],
            "layerCounts": {"export": 0, "collector": 0, "ingest": 0, "persist": 0},
            "notes": notes,
        }

    for session in sorted(session_traces):
        traces = session_traces[session]
        persist = None
        if persist_rows is not None:
            persist = [row for row in persist_rows if str(row.get("traceId")) in traces]
        report = classify(export_by_session.get(session, []),
                          collector_by_session.get(session, []),
                          ingest_by_session.get(session, []),
                          persist, run_id=session, adapter_scope=adapter_scope,
                          allowed_scopes=allowed_scopes or (),
                          adapter_scope_prefix=adapter_scope_prefix)
        report["sessionId"] = session
        report["layerCounts"] = {
            "export": len(export_by_session.get(session, [])),
            "collector": len(collector_by_session.get(session, [])),
            "ingest": len(ingest_by_session.get(session, [])),
            "persist": None if persist is None else len(persist),
        }
        report["notes"] = notes
        reports[session] = report
    expected_declared = bool([str(item) for item in (expected_sessions or []) if str(item).strip()])
    if not expected_declared:
        notes.append("expected sessions were not declared; received sessions cannot prove the round set")
    return {
        "verdict": _overall_verdict(reports, blockers, expected_declared),
        "reports": reports,
        "notes": notes,
        "blockers": blockers,
    }


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--dir", default=None, help="single capture directory (one run)")
    parser.add_argument("--dirs", default=None, help="comma separated capture dirs (--group-by-session)")
    parser.add_argument("--group-by-session", action="store_true",
                        help="attribute every layer by span attribute session.id instead of by time window")
    parser.add_argument("--out-dir", default=None, help="write one report per session here")
    parser.add_argument("--spans-csv", default=None)
    parser.add_argument("--run-id", default=None)
    parser.add_argument("--adapter-scope", default=None)
    parser.add_argument("--report", default=None)
    parser.add_argument("--expected-sessions", default=None,
                        help="comma separated session ids; a missing one blocks the run")
    parser.add_argument("--allowed-scope", action="append", default=[],
                        help="SDK span scope from the frozen inventory; repeatable")
    parser.add_argument("--adapter-scope-prefix", default=None)
    args = parser.parse_args(argv)

    spans_csv = Path(args.spans_csv) if args.spans_csv else None

    if args.group_by_session:
        if not args.dirs:
            parser.error("--group-by-session requires --dirs")
        directories = [Path(part) for part in args.dirs.split(",") if part.strip()]
        expected = None
        if args.expected_sessions:
            expected = [part.strip() for part in args.expected_sessions.split(",") if part.strip()]
        result = collect_by_session(directories, spans_csv, args.adapter_scope, expected,
                                    allowed_scopes=args.allowed_scope,
                                    adapter_scope_prefix=args.adapter_scope_prefix)
        out_dir = Path(args.out_dir) if args.out_dir else None
        if out_dir:
            out_dir.mkdir(parents=True, exist_ok=True)
        summary = {}
        for session, report in result["reports"].items():
            summary[session] = {
                "verdict": report["verdict"],
                "layerCounts": report["layerCounts"],
                "findings": len(report.get("findings") or []),
            }
            if out_dir:
                (out_dir / f"{session}.json").write_text(
                    json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        combined = {
            "verdict": result["verdict"],
            "sessions": summary,
            "notes": result["notes"],
            "blockers": result["blockers"],
        }
        if out_dir:
            (out_dir / "summary.json").write_text(
                json.dumps(combined, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        print(json.dumps(combined, ensure_ascii=False, indent=2))
        return 0 if result["verdict"] == "PASS" else 1

    if not args.dir:
        parser.error("--dir is required unless --group-by-session is used")
    directory = Path(args.dir)
    report = collect(directory, spans_csv, args.run_id, args.adapter_scope,
                     allowed_scopes=args.allowed_scope,
                     adapter_scope_prefix=args.adapter_scope_prefix)

    if args.report:
        Path(args.report).write_text(
            json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(report, ensure_ascii=False, indent=2)[:4000])
    return 0 if report["verdict"] == "PASS" else 1


if __name__ == "__main__":
    sys.exit(main())
