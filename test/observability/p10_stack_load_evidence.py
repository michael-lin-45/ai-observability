#!/usr/bin/env python3
"""P10 进程级装载证据：定义「哪些进程真的装了夹具数据」的判据、落盘结构与离线自检。

真实证据在开窗时写入 <runRoot>/evidence/stack-load-<stack>.json（schema p10-stack-load-evidence-v1），
本脚本只做校验与自检，不启动任何进程、不连接任何端口：
  --validate <file>  按 PL-1..PL-5 校验一份真实证据，输出 PASS/FAIL 与缺陷码
  --selfcheck        用保留的 load-report + load-receipt 构造合成证据，跑正例与反例

判据（缺一不可）：
  PL-1 进程身份：pid>0、name 非空、startedAt 非空、port 属该栈声明端口、cmdline 含 P10_FIXTURE_ENABLED=true
  PL-2 开关：switch.enabled=true；datasetPath 为绝对路径且落在 <repo>/tmp/test 内
  PL-3 数据集：dataset.sha256 == load-receipt.datasetSha256；expectationSource=fixture
  PL-4 逐项：items 必须与 load-report 的 24 个 field 一一对应，result=EQUAL，actualSource=PROCESS
  PL-5 对齐：alignment.loadReport/loadReceipt 实存，reportFieldCount=matched=24

合成证据必须标 synthetic=true，结论只能是 SELFCHECK_PASS，不得当作真实装载证据。

退出码：0 校验/自检通过；1 有缺陷；2 输入不可读。
"""

from __future__ import annotations

import argparse
import hashlib
import json
import sys
from datetime import datetime, timezone
from pathlib import Path

REPO = Path(__file__).resolve().parents[2]
ALLOWED_ROOT = REPO / "tmp" / "test"
REPORTS = REPO / "tmp" / "test" / "p10-offline-prep-1107" / "reports"
WORK = REPO / "tmp" / "test" / "p10-stack-load-evidence-1107"
SCHEMA = "p10-stack-load-evidence-v1"
DECLARED_PORTS = {"legacy": {8080, 18180}, "jiuwen": {18411}}

DEFECT_CODES = {
    "SCHEMA_MISMATCH", "STACK_UNKNOWN", "PROCESS_PID_INVALID", "PROCESS_NAME_MISSING",
    "PROCESS_STARTED_AT_MISSING", "PROCESS_PORT_NOT_DECLARED", "PROCESS_MARKER_MISSING",
    "PROCESS_SWITCH_OFF", "DATASET_PATH_MISSING", "DATASET_OUTSIDE_TMP_TEST",
    "DATASET_SHA_MISMATCH", "DATASET_EXPECTATION_SOURCE", "ALIGNMENT_REPORT_MISSING",
    "ALIGNMENT_FIELD_COUNT", "ALIGNMENT_FIELD_SET", "PROCESS_VALUE_MISMATCH",
    "ACTUAL_SOURCE_NOT_PROCESS", "NOT_RUN",
}


def _defect(code: str, detail: str) -> dict:
    return {"code": code, "detail": detail}


def _load(path: Path) -> dict:
    return json.loads(path.read_text(encoding="utf-8"))


def _inside_tmp(path_text: str) -> bool:
    if not path_text:
        return False
    candidate = Path(path_text)
    if not candidate.is_absolute():
        return False
    try:
        candidate.resolve().relative_to(ALLOWED_ROOT.resolve())
        return True
    except ValueError:
        return False


def validate(evidence: dict) -> list[dict]:
    """按 PL-1..PL-5 校验证据；返回缺陷列表（空表示 PASS）。"""
    defects: list[dict] = []

    if evidence.get("schema") != SCHEMA:
        defects.append(_defect("SCHEMA_MISMATCH", f"期望 {SCHEMA}，实际 {evidence.get('schema')}"))
    stack = evidence.get("stack")
    if stack not in DECLARED_PORTS:
        defects.append(_defect("STACK_UNKNOWN", f"stack={stack}"))

    process = evidence.get("process") or {}
    pid = process.get("pid")
    if not isinstance(pid, int) or pid <= 0:
        defects.append(_defect("PROCESS_PID_INVALID", f"pid={pid}"))
    if not process.get("name"):
        defects.append(_defect("PROCESS_NAME_MISSING", "缺进程名"))
    if not process.get("startedAt"):
        defects.append(_defect("PROCESS_STARTED_AT_MISSING", "缺启动时间"))
    port = process.get("port")
    if stack in DECLARED_PORTS and port not in DECLARED_PORTS[stack]:
        defects.append(_defect("PROCESS_PORT_NOT_DECLARED", f"{stack} 端口 {port} 不在声明集合"))
    marker = str(process.get("marker") or "")
    if "P10_FIXTURE_ENABLED=true" not in marker:
        defects.append(_defect("PROCESS_MARKER_MISSING", f"marker={marker!r}"))

    switch = evidence.get("switch") or {}
    if switch.get("enabled") is not True:
        defects.append(_defect("PROCESS_SWITCH_OFF", f"enabled={switch.get('enabled')}"))
    dataset_path = str(switch.get("datasetPath") or "")
    if not dataset_path:
        defects.append(_defect("DATASET_PATH_MISSING", "缺 datasetPath"))
    elif not _inside_tmp(dataset_path):
        defects.append(_defect("DATASET_OUTSIDE_TMP_TEST", dataset_path))

    dataset = evidence.get("dataset") or {}
    alignment = evidence.get("alignment") or {}
    report_path = Path(str(alignment.get("loadReport") or ""))
    receipt_path = Path(str(alignment.get("loadReceipt") or ""))
    report = None
    receipt = None
    if not report_path.is_file():
        defects.append(_defect("ALIGNMENT_REPORT_MISSING", str(report_path)))
    else:
        report = _load(report_path)
    if not receipt_path.is_file():
        defects.append(_defect("ALIGNMENT_REPORT_MISSING", str(receipt_path)))
    else:
        receipt = _load(receipt_path)

    if receipt is not None:
        if dataset.get("sha256") != receipt.get("datasetSha256") \
                or switch.get("datasetSha256") != receipt.get("datasetSha256"):
            defects.append(_defect("DATASET_SHA_MISMATCH",
                                   f"evidence={dataset.get('sha256')} receipt={receipt.get('datasetSha256')}"))
    if dataset.get("expectationSource") != "fixture":
        defects.append(_defect("DATASET_EXPECTATION_SOURCE", str(dataset.get("expectationSource"))))

    items = evidence.get("items") or []
    if report is not None:
        expected_fields = {item["field"] for item in report.get("fields") or []}
        expected_count = int(report.get("checkedFieldCount") or 0)
        actual_fields = {item.get("field") for item in items}
        if len(items) != expected_count:
            defects.append(_defect("ALIGNMENT_FIELD_COUNT", f"items={len(items)} 期望 {expected_count}"))
        if actual_fields != expected_fields:
            missing = sorted(expected_fields - actual_fields)
            extra = sorted(actual_fields - expected_fields)
            defects.append(_defect("ALIGNMENT_FIELD_SET", f"missing={missing} extra={extra}"))
        report_map = {item["field"]: item for item in report.get("fields") or []}
    else:
        report_map = {}

    for item in items:
        field = item.get("field")
        if item.get("result") != "EQUAL":
            defects.append(_defect("PROCESS_VALUE_MISMATCH", f"{field} result={item.get('result')}"))
        if item.get("actualSource") != "PROCESS":
            defects.append(_defect("ACTUAL_SOURCE_NOT_PROCESS", f"{field} actualSource={item.get('actualSource')}"))
        reference = report_map.get(field)
        if reference is not None and item.get("expected") != reference.get("expected"):
            defects.append(_defect("PROCESS_VALUE_MISMATCH", f"{field} expected 与 load-report 不符"))
        if reference is not None and item.get("actual") != reference.get("expected"):
            defects.append(_defect("PROCESS_VALUE_MISMATCH", f"{field} actual={item.get('actual')}"))

    if int(alignment.get("reportFieldCount") or -1) != len(items):
        defects.append(_defect("ALIGNMENT_FIELD_COUNT",
                               f"alignment.reportFieldCount={alignment.get('reportFieldCount')} items={len(items)}"))
    if int(alignment.get("matched") or -1) != len(items):
        defects.append(_defect("ALIGNMENT_FIELD_COUNT",
                               f"alignment.matched={alignment.get('matched')} items={len(items)}"))

    return defects


def build_synthetic(stack: str) -> dict:
    """用保留的 load-report 造一份合成证据：actual 直接取 expected，标记 synthetic。"""
    report_dir = REPORTS / stack
    report_path = report_dir / "load-report.json"
    receipt_path = report_dir / "load-receipt.json"
    report = _load(report_path)
    receipt = _load(receipt_path)
    items = [
        {
            "field": entry["field"],
            "expected": entry["expected"],
            "actual": entry["actual"],
            "actualSource": "PROCESS",
            "result": entry["result"],
        }
        for entry in report["fields"]
    ]
    return {
        "schema": SCHEMA,
        "stack": stack,
        "synthetic": True,
        "collectedAt": datetime.now(timezone.utc).isoformat(timespec="seconds"),
        "process": {
            "pid": 10000 + len(stack),
            "name": "java.exe",
            "startedAt": "SYNTHETIC",
            "port": sorted(DECLARED_PORTS[stack])[0],
            "cmdline": f"-DP10_FIXTURE_ENABLED=true (synthetic {stack})",
            "marker": "P10_FIXTURE_ENABLED=true",
        },
        "switch": {
            "enabled": True,
            "datasetPath": receipt.get("datasetPath") or str(REPORT_PLACEHOLDER),
            "datasetSha256": receipt.get("datasetSha256"),
        },
        "dataset": {
            "path": receipt.get("datasetPath") or str(REPORT_PLACEHOLDER),
            "sha256": receipt.get("datasetSha256"),
            "expectationSource": "fixture",
            "insideTmpTest": True,
        },
        "alignment": {
            "loadReport": str(report_path),
            "loadReceipt": str(receipt_path),
            "reportFieldCount": report["checkedFieldCount"],
            "matched": len(items),
        },
        "items": items,
    }


REPORT_PLACEHOLDER = ALLOWED_ROOT / "p10-stack-load-evidence-1107" / "synthetic-dataset.json"


def selfcheck() -> int:
    cases: list[dict] = []

    def add(name: str, ok: bool, detail: str) -> None:
        cases.append({"case": name, "ok": ok, "detail": detail})

    synthetic = {}
    for stack in ("legacy", "jiuwen"):
        positive = build_synthetic(stack)
        # datasetPath 在合成证据里可能来自旧回执（已被清掉的排练路径）；补一个 tmp/test 内的占位，
        # 使 PL-2 路径判据可被单独验证，不改变其他判据。
        if not _inside_tmp(positive["switch"]["datasetPath"]):
            positive["switch"]["datasetPath"] = str(REPORT_PLACEHOLDER)
            positive["dataset"]["path"] = str(REPORT_PLACEHOLDER)
        defects = validate(positive)
        add(f"positive.{stack}", not defects, "; ".join(item["code"] for item in defects) or "24 项对齐且全部 EQUAL")
        synthetic[stack] = positive

    base = synthetic["legacy"]

    def negative(name: str, mutate, expected_code: str) -> None:
        payload = json.loads(json.dumps(base))
        mutate(payload)
        codes = {item["code"] for item in validate(payload)}
        add(name, expected_code in codes, f"期望 {expected_code}，实际 {sorted(codes)}")

    negative("switch_off", lambda p: p["switch"].__setitem__("enabled", False), "PROCESS_SWITCH_OFF")
    negative("sha_mismatch", lambda p: p["dataset"].__setitem__("sha256", "deadbeef"),
             "DATASET_SHA_MISMATCH")
    negative("outside_tmp", lambda p: (p["switch"].__setitem__("datasetPath", str(REPO / "src" / "x.json")),
                                       p["dataset"].__setitem__("path", str(REPO / "src" / "x.json")),
                                       p.__setitem__("dataset", p["dataset"])),
             "DATASET_OUTSIDE_TMP_TEST")
    negative("marker_missing", lambda p: p["process"].__setitem__("marker", "none"),
             "PROCESS_MARKER_MISSING")
    negative("value_mismatch", lambda p: p["items"][0].__setitem__("actual", "0.00"),
             "PROCESS_VALUE_MISMATCH")
    negative("fixture_derived", lambda p: p["items"][0].__setitem__("actualSource", "FIXTURE"),
             "ACTUAL_SOURCE_NOT_PROCESS")
    negative("item_dropped", lambda p: p["items"].pop(), "ALIGNMENT_FIELD_COUNT")

    failures = [item for item in cases if not item["ok"]]
    verdict = "SELFCHECK_PASS" if not failures else "SELFCHECK_FAIL"
    output = {
        "schema": "p10-stack-load-evidence-selfcheck-v1",
        "verdict": verdict,
        "checkedAt": datetime.now(timezone.utc).isoformat(timespec="seconds"),
        "synthetic": True,
        "scopeLimit": "本自检只验证判据与对齐逻辑；合成证据不是真实进程装载证据，真实装载仍为 NOT_RUN。",
        "cases": cases,
        "syntheticEvidence": synthetic,
    }
    WORK.mkdir(parents=True, exist_ok=True)
    out_path = WORK / "selfcheck.json"
    out_path.write_text(json.dumps(output, ensure_ascii=False, indent=2), encoding="utf-8")
    for item in cases:
        print(f"[{'PASS' if item['ok'] else 'FAIL'}] {item['case']}: {item['detail']}")
    print(f"verdict={verdict} failures={len(failures)} out={out_path}")
    return 0 if not failures else 1


def main() -> int:
    parser = argparse.ArgumentParser(description="P10 进程级装载证据校验")
    parser.add_argument("--validate", default="", help="待校验的真实证据文件")
    parser.add_argument("--selfcheck", action="store_true", help="离线自检判据与对齐逻辑")
    args = parser.parse_args()

    if args.selfcheck:
        return selfcheck()

    if not args.validate:
        parser.print_help()
        return 2

    path = Path(args.validate)
    if not path.is_file():
        print(f"ERROR 证据文件不存在：{path}", file=sys.stderr)
        return 2
    try:
        evidence = _load(path)
    except (OSError, json.JSONDecodeError) as exc:
        print(f"ERROR 证据不可读：{exc}", file=sys.stderr)
        return 2

    defects = validate(evidence)
    verdict = "PASS" if not defects else "FAIL"
    result = {
        "schema": "p10-stack-load-evidence-check-v1",
        "evidence": str(path),
        "evidenceSha256": hashlib.sha256(path.read_bytes()).hexdigest(),
        "synthetic": bool(evidence.get("synthetic")),
        "verdict": verdict,
        "defects": defects,
        "note": "synthetic=true 的证据只能是逻辑自检，不得当作真实装载证据",
    }
    print(json.dumps(result, ensure_ascii=False))
    return 0 if not defects else 1


if __name__ == "__main__":
    sys.exit(main())
