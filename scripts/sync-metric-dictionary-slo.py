#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""把目录 YAML 的 SLO 契约字段回灌进指标字典（H2 metric_catalog_*）。

背景：运行时真值是 classpath 的 metric-catalog-v1.yaml，指标字典是管理侧镜像。
2026-09-13 首轮 SLO 补齐后，字典草稿里仍留着旧的 / 未回流的值（如 QLT-022 的
8%/10% 与 unit=条回答 错配），必须回灌，避免"两套说法"。

回灌字段（每个指标 6 个）：target / targetStatus / thresholdOperator /
warningThreshold / riskThreshold / direction —— 全部以 YAML 为准。

流程：导出 DRAFT 整表 → 改写 完整定义JSON → import/validate → import/commit → publish

用法：
    python scripts/sync-metric-dictionary-slo.py            # dry-run，只预检不落库
    python scripts/sync-metric-dictionary-slo.py --commit   # 预检通过后提交并发布
"""

from __future__ import annotations

import argparse
import io
import json
import os
import re
import sys
import urllib.request
import uuid

import openpyxl

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
YAML_PATH = os.path.join(ROOT, "src", "main", "resources", "observability", "metric-catalog-v1.yaml")
ARTIFACT_DIR = os.path.join(ROOT, "tmp", "test", "slo-round1")
API = os.environ.get("OBS_API_BASE_URL", "http://127.0.0.1:9090/api/v1")

SYNC_FIELDS = (
    "target",
    "targetStatus",
    "thresholdOperator",
    "warningThreshold",
    "riskThreshold",
    "direction",
)

# 语义等价但字面不同的写法：字典里 ThresholdOperator 枚举序列化成 "NONE"，
# 而 YAML 里空算子写 ""。归一化后相等就不改写，避免 80 行无意义 churn。
EQUIVALENT = {"thresholdOperator": {"NONE": "", "": ""}}


def normalize_value(field: str, value) -> str:
    raw = "" if value is None else str(value)
    return EQUIVALENT.get(field, {}).get(raw, raw)
DICTIONARY_SHEET = "指标字典"
XLSX_MIME = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

# 本地服务必须绕开系统代理，否则 Clash 会把 127.0.0.1 也拦掉。
OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))


def read_yaml_contract(path: str = YAML_PATH) -> dict[str, dict[str, str]]:
    """按 '  - id: "XXX"' 切块，只取契约字段；不做 YAML 依赖。"""
    snake_fields = {to_snake(field) for field in SYNC_FIELDS}
    text = io.open(path, encoding="utf-8").read()
    contracts: dict[str, dict[str, str]] = {}
    current: dict[str, str] | None = None
    for line in text.split("\n"):
        match = re.match(r'^  - id: "([A-Z]{3}-\d{3})"\s*$', line)
        if match:
            current = {}
            contracts[match.group(1)] = current
            continue
        if current is None:
            continue
        match = re.match(r'^    ([a-z_]+): "(.*)"\s*$', line)
        if match and match.group(1) in snake_fields:
            current[to_snake_key(match.group(1))] = match.group(2)
    if len(contracts) != 95:
        raise SystemExit(f"expected 95 metrics in {path}, got {len(contracts)}")
    return contracts


def to_snake(camel: str) -> str:
    return re.sub(r"(?<!^)(?=[A-Z])", "_", camel).lower()


def to_snake_key(snake: str) -> str:
    parts = snake.split("_")
    return parts[0] + "".join(p.title() for p in parts[1:])


def http_json(method: str, url: str, payload=None):
    data = None
    headers = {"Accept": "application/json"}
    if payload is not None:
        data = json.dumps(payload).encode("utf-8")
        headers["Content-Type"] = "application/json; charset=UTF-8"
    request = urllib.request.Request(url, data=data, headers=headers, method=method)
    with OPENER.open(request, timeout=60) as response:
        return json.loads(response.read().decode("utf-8"))


def http_get_bytes(url: str) -> bytes:
    request = urllib.request.Request(url, headers={"Accept": XLSX_MIME}, method="GET")
    with OPENER.open(request, timeout=120) as response:
        return response.read()


def http_post_multipart(url: str, field: str, filename: str, blob: bytes):
    boundary = "----sloSync" + uuid.uuid4().hex
    head = (
        f"--{boundary}\r\n"
        f'Content-Disposition: form-data; name="{field}"; filename="{filename}"\r\n'
        f"Content-Type: {XLSX_MIME}\r\n\r\n"
    ).encode("utf-8")
    tail = f"\r\n--{boundary}--\r\n".encode("utf-8")
    request = urllib.request.Request(
        url,
        data=head + blob + tail,
        headers={
            "Content-Type": f"multipart/form-data; boundary={boundary}",
            "Accept": "application/json",
        },
        method="POST",
    )
    with OPENER.open(request, timeout=180) as response:
        return json.loads(response.read().decode("utf-8"))


def find_header_row(sheet) -> int:
    for row in range(1, min(sheet.max_row, 10) + 1):
        values = [sheet.cell(row, c).value for c in range(1, sheet.max_column + 1)]
        if any(isinstance(v, str) and v.strip() == "指标ID" for v in values):
            return row
    raise SystemExit("指标ID header not found in exported dictionary")


def patch_workbook(blob: bytes, contracts: dict[str, dict[str, str]]):
    workbook = openpyxl.load_workbook(io.BytesIO(blob))
    sheet = workbook[DICTIONARY_SHEET]
    header = find_header_row(sheet)
    headers = {}
    for column in range(1, sheet.max_column + 1):
        value = sheet.cell(header, column).value
        if isinstance(value, str) and value.strip():
            headers[value.strip()] = column
    id_column = headers["指标ID"]
    payload_column = headers["完整定义JSON"]

    changed: list[str] = []
    for row in range(header + 1, sheet.max_row + 1):
        metric_id = sheet.cell(row, id_column).value
        if not isinstance(metric_id, str) or not metric_id.strip():
            continue
        metric_id = metric_id.strip()
        contract = contracts.get(metric_id)
        if contract is None:
            raise SystemExit(f"metric {metric_id} exists in dictionary but not in YAML")
        raw = sheet.cell(row, payload_column).value
        payload = json.loads(raw) if isinstance(raw, str) and raw.strip() else {}
        before = {field: normalize_value(field, payload.get(field)) for field in SYNC_FIELDS}
        after = {field: normalize_value(field, contract[field]) for field in SYNC_FIELDS}
        if before != after:
            changed.append(metric_id)
            for field in SYNC_FIELDS:
                if before[field] != after[field]:
                    payload[field] = contract[field]
        sheet.cell(row, payload_column).value = json.dumps(payload, ensure_ascii=False)

    output = io.BytesIO()
    workbook.save(output)
    return output.getvalue(), changed


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--commit", action="store_true", help="预检通过后提交草稿并发布")
    parser.add_argument(
        "--summary",
        default="SLO 首轮补齐：字典与目录 YAML 2026-09-13.2 对齐",
    )
    args = parser.parse_args()

    os.makedirs(ARTIFACT_DIR, exist_ok=True)
    contracts = read_yaml_contract()

    draft_meta = http_json("GET", f"{API}/metric-dictionary/entries?page=0&size=1")["data"]
    revision = draft_meta["revision"]
    version_code = draft_meta["versionCode"]
    print(f"draft = {version_code} (revision {revision})")

    blob = http_get_bytes(f"{API}/metric-dictionary/export.xlsx?version=DRAFT")
    exported = os.path.join(ARTIFACT_DIR, f"draft-export-{version_code}.xlsx")
    with open(exported, "wb") as handle:
        handle.write(blob)
    print(f"exported {len(blob)} bytes -> {os.path.relpath(exported, ROOT)}")

    patched, changed = patch_workbook(blob, contracts)
    patched_path = os.path.join(ARTIFACT_DIR, f"draft-slo-synced-{version_code}.xlsx")
    with open(patched_path, "wb") as handle:
        handle.write(patched)
    print(f"patched rows = {len(changed)} -> {os.path.relpath(patched_path, ROOT)}")
    print("changed ids:", ", ".join(changed) if changed else "(none)")

    preview = http_post_multipart(
        f"{API}/metric-dictionary/import/validate?revision={revision}",
        "file",
        os.path.basename(patched_path),
        patched,
    )["data"]
    print(f"precheck: rows={preview['rows']} errors={len(preview['errors'])} "
          f"warnings={len(preview['warnings'])}")
    for issue in preview["errors"]:
        print(f"  ERROR {issue.get('code')} {issue.get('metricId')} {issue.get('message')}")
    for issue in preview["warnings"][:20]:
        print(f"  WARN  {issue.get('code')} {issue.get('metricId')} {issue.get('message')}")
    print("diff:", json.dumps(preview.get("diff"), ensure_ascii=False)[:2000])
    if preview["errors"]:
        print("precheck failed; nothing committed")
        return 1

    if not args.commit:
        print("dry-run only (pass --commit to commit and publish)")
        return 0

    if changed:
        job_id = preview["jobId"]
        committed = http_json(
            "POST", f"{API}/metric-dictionary/import/{job_id}/commit", {"revision": revision}
        )["data"]
        publish_revision = committed["revision"]
        print(f"committed -> revision {publish_revision}")
    else:
        # 幂等：草稿已与 YAML 对齐时不再制造新版本，直接发布当前草稿。
        publish_revision = revision
        print("draft already matches the YAML contract; publishing as-is")

    published = http_json(
        "POST",
        f"{API}/metric-dictionary/publish",
        {"revision": publish_revision, "changeSummary": args.summary},
    )["data"]
    print(f"published -> {json.dumps(published, ensure_ascii=False)[:400]}")

    active = http_json("GET", f"{API}/metric-dictionary/versions")["data"]
    for version in active[:3]:
        print(f"  {version['versionCode']} {version['state']} rows={version['rowCount']}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
