#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""P10 12 条组件用例（5 正 7 负）。

证明的是比较器与双栈对照契约能判红/判绿，不是任何一次真实双栈运行通过：
* 正控：同夹具文件字节、同业务规范值、时间容差、API↔DOM 一一对应、重复请求不增卡。
* 负控：夹具漂移、来源未绑定、忽略缺失、两侧同错值、mock DOM、缺卡、重复/乱序。
* 真实 8080 原栈 + Jiuwen 栈的原生运行记 NOT_RUN，本套件不启动任何服务。
"""

from __future__ import annotations

import argparse
import copy
import json
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "test" / "observability"))

from jiuwen_dual_stack_compare import (  # noqa: E402
    PASS, RED, UNDECIDED, compare, compare_api_dom_timestamp, compare_api_timestamp,
    compare_dom, compare_normalized_digest, fixture_file_sha256, fixture_sha,
    require_runtime_pairing,
)
from jiuwen_dual_stack_compare_test import (  # noqa: E402
    FILE_SHA, FIXTURE, FIXTURE_PATH, SHA, jiuwen_side, legacy_side,
)

FAIL = "FAIL"


def api_cards():
    cards = []
    for product in FIXTURE["products"]:
        cards.append({
            "id": product["id"], "cardType": "product", "title": product["name"],
            "amount": product["minAmount"], "button": "申请", "entry": "详情",
            "completed": False,
        })
    return {"cards": cards}


def dom_cards(source="fetch", cards=None):
    return {"source": source,
            "cards": copy.deepcopy(api_cards()["cards"] if cards is None else cards)}


def run_compare(sides=None, *, fixture=None, file_sha=None, ignored=None):
    return compare(fixture or copy.deepcopy(FIXTURE),
                   sides or {"legacy": legacy_side(), "jiuwen": jiuwen_side()},
                   fixture_file_sha256=FILE_SHA if file_sha is None else file_sha,
                   ignored_fields=ignored)


def write_variant(body, directory: Path) -> tuple[str, str, dict]:
    """写独立夹具副本并返回（文件字节哈希、去自引用规范化摘要、落盘后 body）。"""
    digest = fixture_sha(body)
    body = {**body, "sha256": digest}
    path = directory / "fixture-variant.json"
    path.write_text(json.dumps(body, ensure_ascii=False, sort_keys=True, indent=2), encoding="utf-8")
    return fixture_file_sha256(path), digest, body


def case_a01():
    report = run_compare()
    return report, PASS, set(), lambda r: (
        r["fixtureFileSha256"] == FILE_SHA
        and r["compareNormalizedDigest"] == SHA
        and "fixtureFileSha256" in r and "compareNormalizedDigest" in r
    )


def case_a02():
    report = run_compare()
    required = ["account.balance", "account.availableBalance", "risk.assessmentNote"]
    return report, PASS, set(), lambda r: (
        r["verdict"] == PASS
        and r["fieldsCompared"] >= 10
        and all(any(hit.startswith(name) for hit in required) for name in ["account"])
        and len(r["problems"]) == 0
    )


def case_a03():
    api_left = "2026-11-05T10:00:00.000+08:00"
    api_right = "2026-11-05T02:00:00.150Z"
    api_delta = compare_api_timestamp(api_left, api_right, 200)
    api_over = compare_api_timestamp(api_left, "2026-11-05T02:00:00.250Z", 200)
    dom_pass_a = compare_api_dom_timestamp(api_left, "2026-11-05T10:00:01.200+08:00", 1500)
    dom_pass_b = compare_api_dom_timestamp("2026-11-05T10:00:01.200+08:00", api_left, 1500)
    dom_over = compare_api_dom_timestamp(api_left, "2026-11-05T10:00:01.800+08:00", 1500)
    report = {"verdict": PASS, "api": api_delta, "apiOver": api_over, "domA": dom_pass_a,
              "domB": dom_pass_b, "domOver": dom_over}
    return report, PASS, set(), lambda r: (
        r["api"]["result"] == PASS and r["apiOver"]["result"] == RED
        and r["domA"]["result"] == PASS and r["domB"]["result"] == PASS
        and r["domOver"]["result"] == RED
    )


def case_a04():
    report = compare_dom(api_cards(), dom_cards())
    return report, PASS, set(), lambda r: r["verdict"] == PASS and not r["reasons"]


def case_a05():
    first = run_compare()
    second = run_compare()
    cards = dom_cards()
    repeat = compare_dom(api_cards(), cards)
    ids = [card["id"] for card in cards["cards"]]
    return {"verdict": PASS, "first": first, "second": second, "repeat": repeat,
            "ids": ids}, PASS, set(), lambda r: (
        r["first"]["verdict"] == PASS and r["second"]["verdict"] == PASS
        and r["repeat"]["verdict"] == PASS
        and len(r["ids"]) == len(set(r["ids"]))
    )


def case_a06():
    with tempfile.TemporaryDirectory(prefix="p10-drift-") as tmp:
        path = Path(tmp) / "fixture-copy.json"
        path.write_text(json.dumps(FIXTURE, ensure_ascii=False, sort_keys=True, indent=2), encoding="utf-8")
        copy_file_sha = fixture_file_sha256(path)
        sides = {"legacy": legacy_side(), "jiuwen": jiuwen_side()}
        sides["jiuwen"]["fixtureFileSha256"] = copy_file_sha
        report = compare(copy.deepcopy(FIXTURE), sides, fixture_file_sha256=FILE_SHA)
    return report, RED, {"FIXTURE_FILE_DRIFT"}, lambda r: (
        "FIXTURE_FILE_DRIFT" in r["groupReasons"]
        and r["compareNormalizedDigest"] == SHA
        and copy_file_sha != FILE_SHA
    )


def case_a07():
    sides = {"legacy": legacy_side(), "jiuwen": jiuwen_side()}
    sides["jiuwen"].update({"sourceBound": False, "artifactSource": "stub"})
    report = compare(copy.deepcopy(FIXTURE), sides, fixture_file_sha256=FILE_SHA)
    return report, RED, {"SOURCE_UNBOUND"}, lambda r: "SOURCE_UNBOUND" in r["groupReasons"]


def case_a08_v1():
    sides = {"legacy": legacy_side(), "jiuwen": jiuwen_side()}
    for side in sides.values():
        side["risk"].pop("assessmentNote", None)
    report = compare(copy.deepcopy(FIXTURE), sides, fixture_file_sha256=FILE_SHA,
                     ignored_fields=["risk.assessmentNote"])
    return report, RED, {"UNAPPROVED_MISSING"}, lambda r: (
        "UNAPPROVED_MISSING" in r["groupReasons"]
        and any(p["reason"] == "UNAPPROVED_MISSING" for p in r["problems"])
    )


def case_a08_v2():
    with tempfile.TemporaryDirectory(prefix="p10-shared-wrong-") as tmp:
        variant = copy.deepcopy(FIXTURE)
        variant["account"]["balance"] = "99999.99"
        file_sha, digest, written = write_variant(variant, Path(tmp))
        sides = {"legacy": legacy_side(), "jiuwen": jiuwen_side()}
        for side in sides.values():
            side["fixtureSha256"] = digest
            side["fixtureFileSha256"] = file_sha
        report = compare(written, sides, fixture_file_sha256=file_sha)
    return report, RED, {"SHARED_WRONG_VALUE"}, lambda r: (
        "SHARED_WRONG_VALUE" in r["groupReasons"]
        and any(p["reason"] == "SHARED_WRONG_VALUE" for p in r["problems"])
        and r["verdict"] == RED
    )


def case_a09():
    report = compare_dom(api_cards(), dom_cards(source="mock"))
    return report, RED, {"MOCK_DOM"}, lambda r: "MOCK_DOM" in r["reasons"]


def case_a10():
    report = compare_dom(api_cards(), dom_cards(cards=[]))
    return report, RED, {"MISSING_DOM"}, lambda r: "MISSING_DOM" in r["reasons"]


def case_a11():
    cards = api_cards()["cards"]
    duplicated = copy.deepcopy(cards) + [copy.deepcopy(cards[0])]
    reversed_cards = list(reversed(copy.deepcopy(cards)))
    dup = compare_dom(api_cards(), dom_cards(cards=duplicated))
    order = compare_dom(api_cards(), dom_cards(cards=reversed_cards))
    report = {"verdict": RED, "duplicate": dup, "order": order}
    return report, RED, {"CARD_DUPLICATE", "CARD_ORDER"}, lambda r: (
        "CARD_DUPLICATE" in r["duplicate"]["reasons"]
        and "CARD_ORDER" in r["order"]["reasons"]
    )


def case_a12():
    """组件层结果提交给运行态准入入口：入口必须拒绝，不得自证。"""
    component = run_compare()
    assert component["verdict"] == PASS
    # 组件结果只有字段结论，没有两栈运行证明；准入入口必须把它挡在运行态之外。
    report = require_runtime_pairing({
        "legacy": {"runtimeProof": {"componentVerdict": component["verdict"]}},
        "jiuwen": {"runtimeProof": {"componentVerdict": component["verdict"]}},
    })
    return report, UNDECIDED, {"COMPONENT_ONLY"}, lambda r: (
        r["runtimeReleased"] is False
        and any(problem["reason"] == "COMPONENT_ONLY" for problem in r["problems"])
    )


def case_a13():
    """两侧各放一个空卡对象时，DOM 一一对应会假绿；空卡必须单独判红。"""
    empty_cards = compare_dom({"cards": [{}]}, {"source": "fetch", "cards": [{}]})
    return empty_cards, RED, {"EMPTY_CARD"}, lambda r: "EMPTY_CARD" in r["reasons"]


def case_a14():
    """无时区 ISO 时间不得被隐式当 UTC；缺时区必须 UNDECIDED。"""
    api = compare_api_timestamp("2026-11-05T10:00:00.000", "2026-11-05T02:00:00.000Z", 200)
    dom = compare_api_dom_timestamp("2026-11-05T10:00:00.000",
                                    "2026-11-05T10:00:01.000+08:00", 1500)
    report = {"verdict": UNDECIDED, "reasons": ["MISSING_TIMEZONE"],
              "api": api, "dom": dom}
    return report, UNDECIDED, {"MISSING_TIMEZONE"}, lambda r: (
        r["api"]["reason"] == "MISSING_TIMEZONE" and r["dom"]["reason"] == "MISSING_TIMEZONE"
    )


def case_a15():
    """两侧都删掉 sourceBound / artifactSource：无来源证明即判红。"""
    sides = {"legacy": legacy_side(), "jiuwen": jiuwen_side()}
    for side in sides.values():
        side.pop("sourceBound", None)
        side.pop("artifactSource", None)
    report = compare(copy.deepcopy(FIXTURE), sides, fixture_file_sha256=FILE_SHA)
    return report, RED, {"SOURCE_UNBOUND"}, lambda r: (
        "SOURCE_UNBOUND" in r["groupReasons"]
        and any(problem["reason"] == "SOURCE_UNBOUND_MISSING" for problem in r["problems"])
    )


# ---- 运行证明门：不止字段非空，还要能核原件 ----

def runtime_proof(directory: Path, *, sha="auto", start="2026-11-05T10:00:00+08:00",
                  exit_code=0) -> dict:
    manifest = directory / "manifest.json"
    raw = directory / "raw-response.json"
    manifest.write_text('{"run":"p10"}', encoding="utf-8")
    raw.write_text('{"ok":true}', encoding="utf-8")
    actual = fixture_file_sha256(manifest)
    return {"manifestPath": str(manifest),
            "manifestSha256": actual if sha == "auto" else sha,
            "processStartUtc": start, "exitCode": exit_code,
            "rawResponsePath": str(raw)}


def _pair(proof):
    return {"legacy": {"runtimeProof": proof}, "jiuwen": {"runtimeProof": dict(proof)}}


def case_a16():
    """正控：原件可读、SHA 与字节相符、启动时间带时区、退出码 0 才释放运行态。"""
    with tempfile.TemporaryDirectory(prefix="p10-runtime-ok-") as tmp:
        report = require_runtime_pairing(_pair(runtime_proof(Path(tmp))))
    return report, PASS, set(), lambda r: r["runtimeReleased"] is True and r["verdict"] == PASS


def case_a17():
    """负控：原件路径不存在 → 还没跑过，UNDECIDED，不用 FAIL 自证。"""
    with tempfile.TemporaryDirectory(prefix="p10-runtime-missing-") as tmp:
        proof = {"manifestPath": str(Path(tmp) / "manifest.json"),
                 "manifestSha256": "0" * 64,
                 "processStartUtc": "2026-11-05T10:00:00+08:00",
                 "exitCode": 0, "rawResponsePath": str(Path(tmp) / "raw.json")}
        report = require_runtime_pairing(_pair(proof))
    return report, UNDECIDED, {"ORIGINAL_MISSING"}, lambda r: (
        r["runtimeReleased"] is False
        and any(problem["reason"] == "ORIGINAL_MISSING" for problem in r["problems"]))


def case_a18():
    """负控：声明的 SHA 与原件字节不符，不得只看字段非空。"""
    with tempfile.TemporaryDirectory(prefix="p10-runtime-sha-") as tmp:
        report = require_runtime_pairing(_pair(runtime_proof(Path(tmp), sha="0" * 64)))
    return report, RED, {"SHA_MISMATCH"}, lambda r: (
        r["runtimeReleased"] is False
        and any(problem["reason"] == "SHA_MISMATCH" for problem in r["problems"]))


def case_a19():
    """负控：启动时间不带时区，不得隐式按 UTC 解释。"""
    with tempfile.TemporaryDirectory(prefix="p10-runtime-time-") as tmp:
        report = require_runtime_pairing(
            _pair(runtime_proof(Path(tmp), start="2026-11-05T10:00:00")))
    return report, RED, {"INVALID_START_TIME"}, lambda r: (
        r["runtimeReleased"] is False
        and any(problem["reason"] == "INVALID_START_TIME" for problem in r["problems"]))


def case_a20():
    """负控：进程退出码非 0 的运行不算运行证明。"""
    with tempfile.TemporaryDirectory(prefix="p10-runtime-exit-") as tmp:
        report = require_runtime_pairing(_pair(runtime_proof(Path(tmp), exit_code=1)))
    return report, RED, {"EXIT_CODE_NONZERO"}, lambda r: (
        r["runtimeReleased"] is False
        and any(problem["reason"] == "EXIT_CODE_NONZERO" for problem in r["problems"]))


CASES = [
    ("P10-A01", "positive", case_a01, PASS, set()),
    ("P10-A02", "positive", case_a02, PASS, set()),
    ("P10-A03", "positive", case_a03, PASS, set()),
    ("P10-A04", "positive", case_a04, PASS, set()),
    ("P10-A05", "positive", case_a05, PASS, set()),
    ("P10-A06", "negative", case_a06, RED, {"FIXTURE_FILE_DRIFT"}),
    ("P10-A07", "negative", case_a07, RED, {"SOURCE_UNBOUND"}),
    ("P10-A08-v1", "negative", case_a08_v1, RED, {"UNAPPROVED_MISSING"}),
    ("P10-A08-v2", "negative", case_a08_v2, RED, {"SHARED_WRONG_VALUE"}),
    ("P10-A09", "negative", case_a09, RED, {"MOCK_DOM"}),
    ("P10-A10", "negative", case_a10, RED, {"MISSING_DOM"}),
    ("P10-A11", "negative", case_a11, RED, {"CARD_DUPLICATE", "CARD_ORDER"}),
    ("P10-A12", "negative", case_a12, UNDECIDED, {"COMPONENT_ONLY"}),
    ("P10-A13", "negative", case_a13, RED, {"EMPTY_CARD"}),
    ("P10-A14", "negative", case_a14, UNDECIDED, {"MISSING_TIMEZONE"}),
    ("P10-A15", "negative", case_a15, RED, {"SOURCE_UNBOUND"}),
    ("P10-A16", "positive", case_a16, PASS, set()),
    ("P10-A17", "negative", case_a17, UNDECIDED, {"ORIGINAL_MISSING"}),
    ("P10-A18", "negative", case_a18, RED, {"SHA_MISMATCH"}),
    ("P10-A19", "negative", case_a19, RED, {"INVALID_START_TIME"}),
    ("P10-A20", "negative", case_a20, RED, {"EXIT_CODE_NONZERO"}),
]


def run_all():
    results = []
    for case_id, kind, builder, expected, expected_reasons in CASES:
        try:
            report, expected_verdict, required_reasons, invariant = builder()
            actual = report.get("verdict")
            reasons = set(report.get("groupReasons") or [])
            if isinstance(report, dict) and "reasons" in report and isinstance(report["reasons"], list):
                reasons.update(report["reasons"])
            if isinstance(report, dict) and "duplicate" in report:
                reasons.update(report["duplicate"].get("reasons") or [])
                reasons.update(report["order"].get("reasons") or [])
            matched = actual == expected and expected_reasons.issubset(reasons)
            invariant_ok = bool(invariant(report))
            case_pass = matched and invariant_ok
            results.append({
                "id": case_id, "kind": kind, "expected": expected, "actual": actual,
                "expectedReasons": sorted(expected_reasons), "reasons": sorted(reasons),
                "invariant": invariant_ok, "caseVerdict": PASS if case_pass else FAIL,
            })
        except Exception as error:
            results.append({"id": case_id, "kind": kind, "expected": expected,
                            "actual": "ERROR", "reasons": [type(error).__name__],
                            "invariant": False, "caseVerdict": FAIL})
    return results


def summarize(results):
    return {
        "suite": "p10-dual-stack-component",
        "total": len(results),
        "casePass": sum(1 for item in results if item["caseVerdict"] == PASS),
        "caseFail": sum(1 for item in results if item["caseVerdict"] != PASS),
        "suiteUndecided": sum(1 for item in results
                              if item["kind"] == "positive" and item["actual"] == UNDECIDED),
        "failed": sum(1 for item in results if item["caseVerdict"] != PASS),
        "blocked": 0,
        "evidenceLayer": "COMPONENT",
        "runtime": "NOT_RUN",
        "results": results,
    }


def main(argv=None):
    parser = argparse.ArgumentParser(description="P10 component suite")
    parser.add_argument("--out", help="write JSON summary to this path")
    args = parser.parse_args(argv)

    results = run_all()
    summary = summarize(results)
    for item in results:
        print(f'{item["id"]:<12} {item["caseVerdict"]:<4} 期望={item["expected"]:<10} 实际={item["actual"]:<10} 原因={",".join(item["reasons"])}')
    print(f'\n合计 {summary["total"]}：用例 PASS={summary["casePass"]} FAIL={summary["caseFail"]} '
          f'正控无定论={summary["suiteUndecided"]} 层级={summary["evidenceLayer"]} 运行态={summary["runtime"]}')
    if args.out:
        Path(args.out).parent.mkdir(parents=True, exist_ok=True)
        Path(args.out).write_text(json.dumps(summary, ensure_ascii=False, indent=2), encoding="utf-8")
    return 0 if summary["caseFail"] == 0 else 1


if __name__ == "__main__":
    sys.exit(main())
