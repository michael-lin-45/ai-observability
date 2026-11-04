#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""P06 / EVT-10：真实 SDK Span 源集合 → collector → ingest → persistence 的逐 ID 差分器。

为什么需要它（79 §5 / 测试件 §4 N9-MT06）：
* 既有 R35 平台 oracle 与「五轮都绿」只证明平台侧自洽，**不能**证明 SDK 真实出口的
  那批 span 身份一路没丢、没多、没被过滤掉却用总数抵消。
* 所以本器唯一的判定依据是 **Span ID 集合的逐 ID 差分**，不是总数相等。
  总数相等但 ID 不同、多发一条又少一条互相抵消，都必须判红。

输入是四份「原件」，不是本器自己造的数据：
  export     真实 SDK exporter 落盘的 span（OTLP JSON，或已抽取的 {spanId: meta} 映射）
  collector  collector 实际收到的 span
  ingest     平台 ingest 后可见的 span
  persist    持久层（H2/库/API）最终可见的 span
另可传 `--adapter-scope` 声明 adapter 自有 scope：该 scope 在**同一边界**上新增任何 span
都算增量 > 0（EVT-10 的 adapter 增量恒 0）。

判定分类（每个 span ID 一条，逐 ID 归因，不做数量抵消）：
  MISSING_AT_COLLECTOR / MISSING_AT_INGEST / MISSING_AT_PERSISTENCE   身份在后续层消失
  DUPLICATE_ID            同一 Span ID 在同一层出现多次
  UNEXPECTED_ID           后续层出现 export 里没有的 ID（多发、串 run、未登记）
  RUN_MISMATCH            span 的 run 标识与本次 run 不符
  FILTERED_UNAPPROVED     被过滤但过滤规则不在已批准清单里
  FILTERED_APPROVED       被已批准过滤规则拦下（记录但不算缺陷）
  ADAPTER_SPAN_INCREMENT  adapter 自有 scope 在同边界新增 span

退出码：0 = 无缺陷且覆盖到四层；1 = 有缺陷；2 = 输入不完整/无法判定（如实报未证，不当通过）。

用法：
  python -X utf8 test/observability/jiuwen_sdk_span_source_diff.py \
      --export a.json --collector b.json --ingest c.json --persist d.json \
      --run-id <runId> [--approved-filter RULE ...] [--adapter-scope bank.adapter] \
      [--report out.json]
"""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

LAYERS = ("export", "collector", "ingest", "persist")
LAYER_LABEL = {
    "export": "SDK_EXPORT",
    "collector": "COLLECTOR",
    "ingest": "INGEST",
    "persist": "PERSISTENCE",
}

PASS = "PASS"
RED = "RED"
UNDECIDED = "UNDECIDED"


def _iter_otlp_spans(payload):
    """Yield span dicts from an OTLP/JSON trace export (resourceSpans shape)."""
    for resource in payload.get("resourceSpans", []) or []:
        for scope in resource.get("scopeSpans", []) or []:
            scope_name = (scope.get("scope") or {}).get("name")
            for span in scope.get("spans", []) or []:
                span = dict(span)
                span.setdefault("_scope", scope_name)
                yield span


def _flatten_records(items):
    """Expand tap ledger records ({"label":..,"spans":[...]}) into plain span dicts."""
    out = []
    for item in items:
        if isinstance(item, dict) and isinstance(item.get("spans"), list):
            out.extend(item["spans"])
        else:
            out.append(item)
    return out


def normalize(raw, layer):
    """Return {spanId: [entry, ...]} plus per-id metadata.

    ``raw`` is either an OTLP/JSON document, a tap ledger record set (one JSON
    object per export with a ``spans`` array), a list of span dicts, or an already
    extracted ``{spanId: meta}`` mapping. Repeated IDs are preserved so duplicates
    stay visible instead of being silently collapsed by a dict.
    """
    spans = {}
    if isinstance(raw, dict) and raw.get("resourceSpans") is not None:
        entries = list(_iter_otlp_spans(raw))
    elif isinstance(raw, dict) and isinstance(raw.get("spans"), list):
        entries = _flatten_records([raw])
    elif isinstance(raw, dict):
        # already-extracted mapping: {spanId: meta|list[meta]}
        for span_id, meta in raw.items():
            items = meta if isinstance(meta, list) else [meta]
            for item in items:
                entry = dict(item) if isinstance(item, dict) else {"value": item}
                entry.setdefault("spanId", span_id)
                entry["_layer"] = layer
                spans.setdefault(span_id, []).append(entry)
        return spans
    elif isinstance(raw, list):
        entries = _flatten_records(raw)
    else:
        raise ValueError(f"unsupported span source for layer {layer}: {type(raw)!r}")

    flat = []
    for entry in entries:
        if isinstance(entry, list):
            flat.extend(entry)
        else:
            flat.append(entry)
    for entry in flat:
        if not isinstance(entry, dict):
            continue
        span_id = entry.get("spanId") or entry.get("span_id") or entry.get("id")
        if not span_id:
            # A span without identity cannot be reconciled; keep it visible.
            span_id = "<no-span-id>"
        entry = dict(entry)
        entry["_layer"] = layer
        spans.setdefault(str(span_id), []).append(entry)
    return spans


def _attr_map(entry):
    """Attributes arrive either as a flat dict or as OTLP [{key, value:{stringValue}}]."""
    attrs = entry.get("attributes")
    if isinstance(attrs, dict):
        return attrs
    if isinstance(attrs, list):
        out = {}
        for item in attrs:
            if not isinstance(item, dict):
                continue
            key = item.get("key")
            value = item.get("value")
            if isinstance(value, dict):
                for candidate in ("stringValue", "intValue", "doubleValue", "boolValue"):
                    if value.get(candidate) is not None:
                        out[key] = value[candidate]
                        break
                else:
                    if value.get("arrayValue") is not None:
                        out[key] = value["arrayValue"]
            elif value is not None:
                out[key] = value
        return out
    return {}


def _run_of(entry):
    for key in ("runId", "run_id", "turnId", "turn_id", "batchId", "batch_id",
                "session.id", "session_id", "conversation_id", "conversationId"):
        value = entry.get(key)
        if value:
            return str(value)
    attrs = _attr_map(entry)
    for key in ("run.id", "run_id", "turn.id", "turn_id", "batch.id",
                "session.id", "session_id", "conversation_id", "conversation.id"):
        if attrs.get(key):
            return str(attrs[key])
    return None


def _filter_rule(entry):
    for key in ("filteredBy", "filtered_by", "dropRule", "drop_rule", "filterReason"):
        value = entry.get(key)
        if value:
            return str(value)
    attrs = _attr_map(entry)
    for key in ("filter.rule", "drop.rule", "sampler.rule"):
        if attrs.get(key):
            return str(attrs[key])
    return None


def _scope_of(entry):
    scope = entry.get("_scope") or entry.get("scope") or entry.get("instrumentationScope")
    if isinstance(scope, dict):
        scope = scope.get("name")
    if not scope:
        attrs = _attr_map(entry)
        scope = attrs.get("otel.scope.name") or attrs.get("scope.name")
    return str(scope) if scope else None


def classify(export, collector, ingest, persist, run_id=None,
             approved_filters=(), adapter_scope=None):
    """Per-ID reconciliation of one run across the four layers.

    A layer argument of ``None`` means *that layer was not provided* (cannot decide);
    an empty list/object means *provided, and genuinely empty* — which is a real
    result, not a missing input.

    Returns a report dict; ``verdict`` is PASS only when all four layers were
    provided, the SDK source actually carried spans, and no defect was found.
    Total-count equality is never used as a verdict.
    """
    provided = {"export": export is not None, "collector": collector is not None,
                "ingest": ingest is not None, "persist": persist is not None}
    layers = {
        "export": normalize(export if export is not None else [], "export"),
        "collector": normalize(collector if collector is not None else [], "collector"),
        "ingest": normalize(ingest if ingest is not None else [], "ingest"),
        "persist": normalize(persist if persist is not None else [], "persist"),
    }
    approved = {str(rule) for rule in approved_filters}
    findings = []
    per_id = {}

    all_ids = set()
    for spans in layers.values():
        all_ids.update(spans)

    for span_id in sorted(all_ids):
        record = {"spanId": span_id, "layers": {}, "status": PASS, "reasons": []}
        for layer in LAYERS:
            record["layers"][layer] = len(layers[layer].get(span_id, ()))

        # duplicates inside one layer
        for layer in LAYERS:
            count = record["layers"][layer]
            if count > 1:
                record["reasons"].append(f"DUPLICATE_ID@{LAYER_LABEL[layer]}:{count}")

        export_entries = layers["export"].get(span_id, ())
        present_export = bool(export_entries)

        if not span_id or span_id == "<no-span-id>":
            record["reasons"].append("MISSING_SPAN_ID")
        source_trace = next((str(item.get("traceId") or item.get("trace_id"))
                             for item in export_entries if item.get("traceId") or item.get("trace_id")), None)
        source_run = str(run_id) if run_id else next((_run_of(item) for item in export_entries if _run_of(item)), None)
        for identity_layer in LAYERS:
            for item in layers[identity_layer].get(span_id, ()):
                actual_run = _run_of(item)
                if actual_run and source_run and actual_run != source_run and identity_layer != "export":
                    record["reasons"].append(f"RUN_MISMATCH@{actual_run}@{LAYER_LABEL[identity_layer]}")
                actual_trace = item.get("traceId") or item.get("trace_id")
                if source_trace and str(actual_trace) != source_trace:
                    record["reasons"].append(f"TRACE_MISMATCH@{LAYER_LABEL[identity_layer]}")

        if present_export:
            # a real SDK source span must survive every downstream layer
            for layer in ("collector", "ingest", "persist"):
                if record["layers"][layer] == 0:
                    record["reasons"].append(f"MISSING_AT_{LAYER_LABEL[layer]}")
            if run_id:
                for entry in export_entries:
                    run = _run_of(entry)
                    if run and run != str(run_id):
                        record["reasons"].append(f"RUN_MISMATCH@{run}")
                        break
            # Filter attribution: an approved rule only explains a drop that happened
            # *at the SDK export itself*. If the span already reached the collector and
            # vanished later, a sampling rule cannot excuse it.
            if record["layers"]["persist"] == 0:
                rule = None
                for entry in export_entries:
                    rule = _filter_rule(entry)
                    if rule:
                        break
                dropped_at_source = record["layers"]["collector"] == 0
                if rule and rule in approved:
                    record["reasons"].append(f"FILTERED_APPROVED:{rule}")
                    if dropped_at_source:
                        record["reasons"] = [reason for reason in record["reasons"]
                                             if not reason.startswith("MISSING_AT_")]
                    else:
                        record["reasons"].append("APPROVED_RULE_DOES_NOT_EXPLAIN_LATER_LOSS")
                elif rule:
                    record["reasons"].append(f"FILTERED_UNAPPROVED:{rule}")
        else:
            # downstream-only IDs are multi-sends, cross-run leakage or unregistered spans
            if record["layers"]["collector"] or record["layers"]["ingest"] or record["layers"]["persist"]:
                record["reasons"].append("UNEXPECTED_ID")
            if run_id:
                for layer in ("collector", "ingest", "persist"):
                    for entry in layers[layer].get(span_id, ()):
                        run = _run_of(entry)
                        if run and run != str(run_id):
                            record["reasons"].append(f"RUN_MISMATCH@{run}@{LAYER_LABEL[layer]}")
                            break

        blocking = [reason for reason in record["reasons"]
                    if not reason.startswith("FILTERED_APPROVED")]
        record["status"] = RED if blocking else PASS
        per_id[span_id] = record
        if blocking:
            findings.append({"spanId": span_id, "reasons": record["reasons"],
                             "counts": record["layers"]})

    # adapter scope must not add spans at this boundary (EVT-10 increment 0);
    # one span id is one increment even when it is visible in several layers
    adapter_hits = []
    if adapter_scope:
        aggregated = {}
        for layer in LAYERS:
            for span_id, entries in layers[layer].items():
                for entry in entries:
                    if _scope_of(entry) == adapter_scope:
                        aggregated.setdefault(span_id, []).append(LAYER_LABEL[layer])
        for span_id, seen in sorted(aggregated.items()):
            adapter_hits.append({"spanId": span_id, "layers": sorted(set(seen))})
        for hit in adapter_hits:
            findings.append({"spanId": hit["spanId"],
                             "reasons": [f"ADAPTER_SPAN_INCREMENT@{','.join(hit['layers'])}"],
                             "counts": {}})

    missing_layers = [layer for layer in LAYERS if not provided[layer]]
    downstream_has_spans = any(layers[layer] for layer in ("collector", "ingest", "persist"))
    if missing_layers:
        verdict = UNDECIDED
        summary = ("missing layer input: " + ",".join(LAYER_LABEL[layer] for layer in missing_layers))
    elif not layers["export"]:
        # Zero-span source is not proof of anything: with downstream spans it is a
        # real defect (spans appeared without a source), otherwise it is UNDECIDED.
        if downstream_has_spans:
            verdict = RED
            summary = "sdk source carried no span while downstream layers did"
        else:
            verdict = UNDECIDED
            summary = "sdk source carried no span; zero-sample is not evidence"
    elif findings:
        verdict = RED
        summary = f"{len(findings)} per-id defect(s)"
    else:
        verdict = PASS
        summary = "every SDK span id reached persistence with no extra id"

    totals = {layer: sum(len(entries) for entries in layers[layer].values()) for layer in LAYERS}
    return {
        "verdict": verdict,
        "summary": summary,
        "runId": run_id,
        "totals": totals,
        "layersProvided": provided,
        # kept for reading only: equal totals never decide the verdict
        "totalsAreEqual": len(set(totals.values())) == 1,
        "distinctIds": {layer: len(layers[layer]) for layer in LAYERS},
        "findings": findings,
        "perId": per_id,
        "adapterScope": adapter_scope,
        "adapterHits": adapter_hits,
        "approvedFilters": sorted(approved),
    }


def _load(path):
    text = Path(path).read_text(encoding="utf-8")
    try:
        return json.loads(text)
    except json.JSONDecodeError:
        # Tap ledgers and collector JSONL are one JSON document per line.
        records = []
        for line in text.splitlines():
            stripped = line.strip()
            if stripped:
                records.append(json.loads(stripped))
        return records


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--export", required=True)
    parser.add_argument("--collector", required=True)
    parser.add_argument("--ingest", required=True)
    parser.add_argument("--persist", required=True)
    parser.add_argument("--run-id")
    parser.add_argument("--approved-filter", action="append", default=[])
    parser.add_argument("--adapter-scope")
    parser.add_argument("--report")
    args = parser.parse_args(argv)

    report = classify(
        _load(args.export), _load(args.collector), _load(args.ingest), _load(args.persist),
        run_id=args.run_id, approved_filters=args.approved_filter, adapter_scope=args.adapter_scope)

    body = json.dumps(report, ensure_ascii=False, indent=2)
    if args.report:
        Path(args.report).write_text(body, encoding="utf-8")
    print(body)

    if report["verdict"] == PASS:
        return 0
    if report["verdict"] == UNDECIDED:
        return 2
    return 1


if __name__ == "__main__":
    sys.exit(main())
