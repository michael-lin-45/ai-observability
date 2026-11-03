#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""P10 / FE-11：同数据双栈只读对比器（不 mock fetch、不注入页面、不触发资金）。

职责边界（79 §7）：
* **只比较规范值**：金额十进制、币种、产品名、风险、收益率、空值、排序。
* **展示格式可以不同**（千分位、货币符号、空格、百分号），但解析后必须相等。
* **差异必须在报告里点名并给出两侧来源**；比较器里**没有忽略表**，加忽略即视为作弊。
* 夹具带版本与 SHA：两侧消费的夹具 SHA 不一致 ⇒ 直接 FAIL，不比较数据。

输入：两份「该栈实际返回」的 JSON（`{stack, fixtureSha256, account, risk, products}`），
以及夹具文件。输出 verdict + 逐字段差异。退出码 0=PASS，1=有差异，2=无法判定（夹具/输入不完整）。

用法：
  python -X utf8 test/observability/jiuwen_dual_stack_compare.py \
      --fixture test/observability/fixtures/jiuwen_dual_stack_fixture.json \
      --legacy legacy.json --jiuwen jiuwen.json [--report out.json]

本器只做离线对比（N9-FE01/FE02）。真实 API+DOM 的原生腿（N9-FE03/FE04）必须有自有窗口，
不在本器能力范围内，也不由本器的绿替代。
"""

from __future__ import annotations

import argparse
import hashlib
import json
import re
import sys
from decimal import Decimal, InvalidOperation
from pathlib import Path

PASS, RED, UNDECIDED = "PASS", "RED", "UNDECIDED"

# Display-only noise: thousands separators, spaces, currency glyphs, full-width punctuation.
_NOISE = re.compile(r"[\s,\u00a0\u3000¥￥$]")
_NUMBER = re.compile(r"^-?\d+(?:\.\d+)?$")

AMOUNT_FIELDS = ("balance", "availableBalance", "minAmount")
RATE_FIELD = "annualRatePct"


def fixture_sha(body: dict) -> str:
    """SHA of the fixture body with the self-referencing digest removed."""
    payload = {key: value for key, value in body.items() if key != "sha256"}
    canonical = json.dumps(payload, ensure_ascii=False, sort_keys=True, separators=(",", ":"))
    return hashlib.sha256(canonical.encode("utf-8")).hexdigest()


def canonical_amount(raw, currency_side):
    """Exact decimal value of a displayed amount; never rounds, never guesses.

    Returns ``(Decimal|None, problem|None)``. ``None`` keeps null distinct from zero.
    """
    if raw is None:
        return None, None
    if isinstance(raw, bool) or isinstance(raw, (dict, list)):
        return None, "NOT_A_SCALAR"
    if isinstance(raw, (int, float)):
        text = repr(raw) if isinstance(raw, float) else str(raw)
    else:
        text = str(raw)
    text = _NOISE.sub("", text)
    if not _NUMBER.match(text):
        return None, "UNPARSEABLE_AMOUNT"
    try:
        return Decimal(text), None
    except InvalidOperation:
        return None, "UNPARSEABLE_AMOUNT"


def canonical_rate(raw, unit):
    """Percent rate normalised to percent points.

    ``unit`` is the field the stack declares; a missing/ambiguous unit is reported rather
    than assumed, because assuming is exactly how a 100x error slips through.
    """
    if raw is None:
        return None, None
    if isinstance(raw, bool) or isinstance(raw, (dict, list)):
        return None, "NOT_A_SCALAR"
    text = _NOISE.sub("", str(raw)).replace("%", "")
    if not _NUMBER.match(text):
        return None, "UNPARSEABLE_RATE"
    try:
        value = Decimal(text)
    except InvalidOperation:
        return None, "UNPARSEABLE_RATE"
    declared = (unit or "").strip().lower()
    if declared in ("pct", "percent", "%", "percent_points"):
        return value, None
    if declared in ("ratio", "decimal", "fraction"):
        return value * Decimal(100), None
    return value, "AMBIGUOUS_UNIT"


def canonical_currency(raw):
    if raw is None:
        return None
    return str(raw).strip().upper()


def _scalar(value):
    if value is None:
        return ("null",)
    if isinstance(value, bool):
        return ("bool", value)
    if isinstance(value, (int, float, Decimal)):
        return ("num", str(value))
    return ("str", str(value))


STACKS = ("legacy", "jiuwen")


def compare(fixture: dict, sides: dict) -> dict:
    """Field-level comparison of two stacks consuming one fixture."""
    problems: list[dict] = []
    checks: list[dict] = []

    expected_sha = fixture.get("sha256")
    computed_sha = fixture_sha(fixture)
    if expected_sha != computed_sha:
        problems.append({"field": "fixture.sha256", "reason": "FIXTURE_DIGEST_MISMATCH",
                         "legacy": expected_sha, "jiuwen": computed_sha})
        return _report(RED, problems, checks, fixture, expected_sha)

    for stack in STACKS:
        declared = (sides.get(stack) or {}).get("fixtureSha256")
        if declared != computed_sha:
            problems.append({"field": f"{stack}.fixtureSha256", "reason": "SIDE_FIXTURE_MISMATCH",
                             "legacy": computed_sha, "jiuwen": declared})
    if problems:
        return _report(RED, problems, checks, fixture, computed_sha)

    # The shared fixture is an oracle, not merely a digest claimed by both sides.
    # Reject shared omissions and shared wrong values before side-to-side comparison.
    def canonical(field, value, item):
        if field == "currency":
            return canonical_currency(value), None
        if field in AMOUNT_FIELDS:
            return canonical_amount(value, field)
        if field == RATE_FIELD:
            return canonical_rate(value, item.get("annualRateUnit", "pct"))
        return _scalar(value), None

    malformed = False
    for stack in ("legacy", "jiuwen"):
        side = sides.get(stack) or {}
        for section in ("account", "risk"):
            value = side.get(section)
            if not isinstance(value, dict):
                problems.append({"field": f"{stack}.{section}", "reason": "MISSING_REQUIRED_SECTION"})
                malformed = True
                continue
            for field, expected in fixture[section].items():
                if field not in value:
                    problems.append({"field": f"{stack}.{section}.{field}", "reason": "MISSING_REQUIRED_FIELD"})
                elif canonical(field, value[field], value) != canonical(field, expected, fixture[section]):
                    problems.append({"field": f"{stack}.{section}.{field}", "reason": "FIXTURE_VALUE_MISMATCH"})
        products = side.get("products")
        if not isinstance(products, list) or any(not isinstance(item, dict) for item in products):
            problems.append({"field": f"{stack}.products", "reason": "MISSING_REQUIRED_SECTION"})
            malformed = True
            continue
        ids = [item.get("id") for item in products]
        expected_ids = [item["id"] for item in fixture["products"]]
        if len(ids) != len(set(str(item) for item in ids)):
            problems.append({"field": f"{stack}.products", "reason": "DUPLICATE_PRODUCT_ID"})
        if ids != expected_ids:
            problems.append({"field": f"{stack}.products", "reason": "FIXTURE_PRODUCT_SET_OR_ORDER_MISMATCH"})
        by_id = {item.get("id"): item for item in products if isinstance(item.get("id"), str)}
        for expected in fixture["products"]:
            item = by_id.get(expected["id"], {})
            for field, expected_value in expected.items():
                if field not in item:
                    problems.append({"field": f"{stack}.products[{expected['id']}].{field}", "reason": "MISSING_REQUIRED_FIELD"})
                elif canonical(field, item[field], item) != canonical(field, expected_value, expected):
                    problems.append({"field": f"{stack}.products[{expected['id']}].{field}", "reason": "FIXTURE_VALUE_MISMATCH"})
    if malformed:
        return _report(RED, problems, checks, fixture, computed_sha)

    # account / risk scalars
    for section in ("account", "risk"):
        left = (sides["legacy"] or {}).get(section) or {}
        right = (sides["jiuwen"] or {}).get(section) or {}
        for field in sorted(set(left) | set(right)):
            key = f"{section}.{field}"
            if field == "currency":
                lv, lc = canonical_currency(left.get(field)), None
                rv, rc = canonical_currency(right.get(field)), None
            elif field in AMOUNT_FIELDS or field in ("total", "value"):
                lv, lc = canonical_amount(left.get(field), section)
                rv, rc = canonical_amount(right.get(field), section)
            else:
                lv, lc = _scalar(left.get(field)), None
                rv, rc = _scalar(right.get(field)), None
            checks.append({"field": key})
            if lc or rc:
                problems.append({"field": key, "reason": lc or rc,
                                 "legacy": left.get(field), "jiuwen": right.get(field)})
                continue
            if field not in left:
                problems.append({"field": key, "reason": "FIELD_ONLY_ON_JIUWEN",
                                 "legacy": "<missing>", "jiuwen": right.get(field)})
            elif field not in right:
                problems.append({"field": key, "reason": "FIELD_ONLY_ON_LEGACY",
                                 "legacy": left.get(field), "jiuwen": "<missing>"})
            elif lv != rv:
                # null is a real value: it must never be silently read as zero or absent
                if (lv is None) != (rv is None):
                    other = rv if lv is None else lv
                    reason = "NULL_VS_ZERO" if other == Decimal(0) else "NULL_VS_VALUE"
                else:
                    reason = "VALUE_MISMATCH"
                problems.append({"field": key, "reason": reason,
                                 "legacy": left.get(field), "jiuwen": right.get(field)})

    # products: canonical id order + per-field values
    left_products = (sides["legacy"] or {}).get("products") or []
    right_products = (sides["jiuwen"] or {}).get("products") or []
    left_order = [str(item.get("id")) for item in left_products]
    right_order = [str(item.get("id")) for item in right_products]
    checks.append({"field": "products.order"})
    if left_order != right_order:
        problems.append({"field": "products.order", "reason": "ORDER_MISMATCH",
                         "legacy": left_order, "jiuwen": right_order})
    if set(left_order) != set(right_order):
        problems.append({"field": "products.idSet", "reason": "PRODUCT_SET_MISMATCH",
                         "legacy": sorted(set(left_order)), "jiuwen": sorted(set(right_order))})

    left_by_id = {str(item.get("id")): item for item in left_products}
    right_by_id = {str(item.get("id")): item for item in right_products}
    for product_id in sorted(set(left_by_id) & set(right_by_id)):
        left_item, right_item = left_by_id[product_id], right_by_id[product_id]
        for field in sorted(set(left_item) | set(right_item)):
            if field == "annualRateUnit":
                # A representation declaration consumed by canonical_rate; comparing "pct"
                # against "ratio" as values would report a false difference.
                continue
            key = f"products[{product_id}].{field}"
            checks.append({"field": key})
            if field == "currency":
                lv, lc = canonical_currency(left_item.get(field)), None
                rv, rc = canonical_currency(right_item.get(field)), None
            elif field in AMOUNT_FIELDS:
                lv, lc = canonical_amount(left_item.get(field), field)
                rv, rc = canonical_amount(right_item.get(field), field)
            elif field == RATE_FIELD:
                # unit is declared per side next to the rate; absent unit is AMBIGUOUS_UNIT
                lv, lc = canonical_rate(left_item.get(field), left_item.get("annualRateUnit"))
                rv, rc = canonical_rate(right_item.get(field), right_item.get("annualRateUnit"))
            else:
                lv, lc = _scalar(left_item.get(field)), None
                rv, rc = _scalar(right_item.get(field)), None
            if lc or rc:
                problems.append({"field": key, "reason": lc or rc,
                                 "legacy": left_item.get(field), "jiuwen": right_item.get(field)})
                continue
            if field not in left_item:
                problems.append({"field": key, "reason": "FIELD_ONLY_ON_JIUWEN",
                                 "legacy": "<missing>", "jiuwen": right_item.get(field)})
            elif field not in right_item:
                problems.append({"field": key, "reason": "FIELD_ONLY_ON_LEGACY",
                                 "legacy": left_item.get(field), "jiuwen": "<missing>"})
            elif lv != rv:
                problems.append({"field": key, "reason": "VALUE_MISMATCH",
                                 "legacy": left_item.get(field), "jiuwen": right_item.get(field)})

    return _report(RED if problems else PASS, problems, checks, fixture, computed_sha)


def _report(verdict, problems, checks, fixture, sha):
    return {
        "verdict": verdict,
        "fixtureId": fixture.get("fixtureId"),
        "fixtureSha256": sha,
        "fieldsCompared": len(checks),
        "problems": problems,
        "problemCount": len(problems),
        "note": "规范值比较；展示格式差异不计差异，任何字段差异都点名两侧来源",
    }


def load(path):
    return json.loads(Path(path).read_text(encoding="utf-8"))


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--fixture", required=True)
    parser.add_argument("--legacy", required=True)
    parser.add_argument("--jiuwen", required=True)
    parser.add_argument("--report")
    args = parser.parse_args(argv)

    try:
        fixture = load(args.fixture)
        sides = {"legacy": load(args.legacy), "jiuwen": load(args.jiuwen)}
    except (OSError, json.JSONDecodeError) as broken:
        print(json.dumps({"verdict": UNDECIDED, "reason": str(broken)}, ensure_ascii=False))
        return 2

    report = compare(fixture, sides)
    body = json.dumps(report, ensure_ascii=False, indent=2)
    if args.report:
        Path(args.report).write_text(body, encoding="utf-8")
    print(body)
    return 0 if report["verdict"] == PASS else 1


if __name__ == "__main__":
    sys.exit(main())
