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


# ---- 运行证明门：不止字段非空，还要绑定 stack/run/制品/进程/响应摘要 ----

def runtime_stack(directory: Path, stack: str, *, run_id=None,
                  start="2026-11-05T10:00:00+08:00", exit_code=0,
                  empty_manifest=False, empty_response=False, rewrite_response=False,
                  corrupt_artifact=False, corrupt_process=False, manifest_sha=None,
                  manifest_fixture_sha=FILE_SHA) -> dict:
    """构造一栈独立的运行原件与证明；每个负控只改一处，保持其余字段可核。"""
    directory.mkdir(parents=True, exist_ok=True)
    run_id = run_id or f"run-{stack}"
    artifact = directory / f"{stack}-artifact.bin"
    artifact.write_bytes(f"{stack}-artifact-bytes".encode("utf-8"))
    artifact_sha = fixture_file_sha256(artifact)

    raw = directory / f"{stack}-response.json"
    original_response = json.dumps({"stack": stack, "ok": True}, sort_keys=True).encode("utf-8")
    raw.write_bytes(original_response)
    response_sha = fixture_file_sha256(raw)
    if rewrite_response:
        # 声明摘要记录的是原始响应，原件随后被改写，摘要必须对不上。
        raw.write_text(json.dumps({"stack": stack, "ok": False}, sort_keys=True), encoding="utf-8")
    if empty_response:
        raw.write_bytes(b"")

    process_id = 7000 + (0 if stack == "legacy" else 1)
    manifest = {
        "stack": stack, "runId": run_id, "release": "release-r37",
        "artifactId": artifact.name, "artifactSha256": artifact_sha,
        "processId": process_id, "processStartUtc": start,
        "responseSha256": response_sha, "fixtureSha256": manifest_fixture_sha,
    }
    if corrupt_artifact:
        # 证明与 manifest 一致地声明了一个不存在的制品摘要，真实字节仍是另一份。
        manifest["artifactSha256"] = "0" * 64
        artifact_sha = "0" * 64
    manifest_path = directory / f"{stack}-manifest.json"
    manifest_path.write_bytes(b"" if empty_manifest
                              else json.dumps(manifest, ensure_ascii=False, sort_keys=True,
                                              indent=2).encode("utf-8"))

    proof = {
        "stack": stack, "runId": run_id, "release": "release-r37",
        "manifestPath": str(manifest_path),
        "manifestSha256": manifest_sha or fixture_file_sha256(manifest_path),
        "artifactPath": str(artifact), "artifactSha256": artifact_sha,
        "processId": process_id + (100 if corrupt_process else 0),
        "processStartUtc": start,
        "rawResponsePath": str(raw), "rawResponseSha256": response_sha,
        "exitCode": exit_code,
    }
    return proof


def runtime_pair(directory: Path, **overrides) -> dict:
    return {"legacy": {"runtimeProof": runtime_stack(directory, "legacy", **overrides)},
            "jiuwen": {"runtimeProof": runtime_stack(directory, "jiuwen", **overrides)}}


def freeze_test_artifacts(directory: Path, proofs: dict) -> Path:
    artifacts = {}
    for stack, role in (("legacy", "legacy-backend"), ("jiuwen", "workflow-backend")):
        proof = proofs[stack]["runtimeProof"]
        artifacts[role] = {"path": proof["artifactPath"], "sha256": proof["artifactSha256"],
                           "independentFile": True}
    path = directory / "prelaunch-manifest.json"
    path.write_text(json.dumps({"artifacts": artifacts}), encoding="utf-8")
    return path


def anchored_pairing(proofs: dict, prelaunch: Path) -> dict:
    return require_runtime_pairing(proofs, fixture_path=FIXTURE_PATH,
                                   prelaunch_manifest_path=prelaunch,
                                   prelaunch_manifest_sha256=fixture_file_sha256(prelaunch))


def case_a16():
    """正控：两栈各自绑定原件、制品、进程与响应摘要，才释放运行态。"""
    with tempfile.TemporaryDirectory(prefix="p10-runtime-ok-") as tmp:
        directory = Path(tmp)
        proofs = runtime_pair(directory)
        report = anchored_pairing(proofs, freeze_test_artifacts(directory, proofs))
    return report, PASS, set(), lambda r: r["runtimeReleased"] is True and r["verdict"] == PASS


def case_a17():
    """负控：原件路径不存在 → 还没跑过，UNDECIDED，不用 FAIL 自证。"""
    with tempfile.TemporaryDirectory(prefix="p10-runtime-missing-") as tmp:
        missing = str(Path(tmp) / "absent.bin")
        proofs = {}
        for stack in ("legacy", "jiuwen"):
            proof = runtime_stack(Path(tmp), stack)
            for field in ("manifestPath", "artifactPath", "rawResponsePath"):
                proof[field] = missing
            proofs[stack] = {"runtimeProof": proof}
        report = require_runtime_pairing(proofs)
    return report, UNDECIDED, {"ORIGINAL_MISSING"}, lambda r: (
        r["runtimeReleased"] is False
        and any(problem["reason"] == "ORIGINAL_MISSING" for problem in r["problems"]))


def case_a18():
    """负控：声明的 SHA 与原件字节不符，不得只看字段非空。"""
    with tempfile.TemporaryDirectory(prefix="p10-runtime-sha-") as tmp:
        report = require_runtime_pairing(runtime_pair(Path(tmp), manifest_sha="0" * 64))
    return report, RED, {"SHA_MISMATCH"}, lambda r: (
        r["runtimeReleased"] is False
        and any(problem["reason"] == "SHA_MISMATCH" for problem in r["problems"]))


def case_a19():
    """负控：启动时间不带时区，不得隐式按 UTC 解释。"""
    with tempfile.TemporaryDirectory(prefix="p10-runtime-time-") as tmp:
        report = require_runtime_pairing(
            runtime_pair(Path(tmp), start="2026-11-05T10:00:00"))
    return report, RED, {"INVALID_START_TIME"}, lambda r: (
        r["runtimeReleased"] is False
        and any(problem["reason"] == "INVALID_START_TIME" for problem in r["problems"]))


def case_a20():
    """负控：进程退出码非 0 的运行不算运行证明。"""
    with tempfile.TemporaryDirectory(prefix="p10-runtime-exit-") as tmp:
        report = require_runtime_pairing(runtime_pair(Path(tmp), exit_code=1))
    return report, RED, {"EXIT_CODE_NONZERO"}, lambda r: (
        r["runtimeReleased"] is False
        and any(problem["reason"] == "EXIT_CODE_NONZERO" for problem in r["problems"]))


def case_a21():
    """负控：空 manifest（0 字节）不得释放运行态，判 UNDECIDED。"""
    with tempfile.TemporaryDirectory(prefix="p10-runtime-empty-manifest-") as tmp:
        report = require_runtime_pairing(runtime_pair(Path(tmp), empty_manifest=True))
    return report, UNDECIDED, {"MANIFEST_EMPTY"}, lambda r: (
        r["runtimeReleased"] is False
        and any(problem["reason"] == "MANIFEST_EMPTY" for problem in r["problems"]))


def case_a22():
    """负控：空响应不得释放运行态，判 RED。"""
    with tempfile.TemporaryDirectory(prefix="p10-runtime-empty-response-") as tmp:
        report = require_runtime_pairing(runtime_pair(Path(tmp), empty_response=True))
    return report, RED, {"EMPTY_RESPONSE"}, lambda r: (
        r["runtimeReleased"] is False
        and any(problem["reason"] == "EMPTY_RESPONSE" for problem in r["problems"]))


def case_a23():
    """负控：原件响应被改写后摘要不符，不得放行。"""
    with tempfile.TemporaryDirectory(prefix="p10-runtime-rewritten-") as tmp:
        report = require_runtime_pairing(runtime_pair(Path(tmp), rewrite_response=True))
    return report, RED, {"RESPONSE_DIGEST_MISMATCH"}, lambda r: (
        r["runtimeReleased"] is False
        and any(problem["reason"] == "RESPONSE_DIGEST_MISMATCH" for problem in r["problems"]))


def case_a24():
    """负控：制品摘要与进程身份对不上，两栈各报一条，不得放行。"""
    with tempfile.TemporaryDirectory(prefix="p10-runtime-artifact-") as tmp:
        report = require_runtime_pairing({
            "legacy": {"runtimeProof": runtime_stack(Path(tmp), "legacy", corrupt_artifact=True)},
            "jiuwen": {"runtimeProof": runtime_stack(Path(tmp), "jiuwen", corrupt_process=True)},
        })
    return report, RED, {"ARTIFACT_MISMATCH", "PROCESS_MISMATCH"}, lambda r: (
        r["runtimeReleased"] is False
        and "ARTIFACT_MISMATCH" in r["groupReasons"]
        and "PROCESS_MISMATCH" in r["groupReasons"])


def case_runtime_fixture_rehash():
    with tempfile.TemporaryDirectory(prefix="p10-runtime-fixture-") as tmp:
        proofs = runtime_pair(Path(tmp), manifest_fixture_sha=SHA)
        report = require_runtime_pairing(proofs, fixture_path=FIXTURE_PATH)
    return report, RED, {"FIXTURE_FILE_DRIFT"}, lambda r: (
        not r["runtimeReleased"] and {p["stack"] for p in r["problems"]} == {"legacy", "jiuwen"}
    )


def case_runtime_fixture_missing():
    with tempfile.TemporaryDirectory(prefix="p10-runtime-no-fixture-") as tmp:
        directory = Path(tmp)
        proofs = runtime_pair(directory)
        prelaunch = freeze_test_artifacts(directory, proofs)
        report = require_runtime_pairing(proofs, prelaunch_manifest_path=prelaunch,
                                         prelaunch_manifest_sha256=fixture_file_sha256(prelaunch))
    return report, UNDECIDED, {"COMPONENT_ONLY"}, lambda r: (
        not r["runtimeReleased"] and r["problems"] == [{"reason": "COMPONENT_ONLY", "missing": ["fixturePath"]}]
    )


def case_runtime_old_artifact():
    """Old bytes, runtime proof and run manifest all agree; prelaunch still rejects."""
    with tempfile.TemporaryDirectory(prefix="p10-runtime-old-artifact-") as tmp:
        directory = Path(tmp)
        proofs = runtime_pair(directory / "frozen")
        prelaunch = freeze_test_artifacts(directory, proofs)
        stale = proofs["jiuwen"]["runtimeProof"]
        artifact = Path(stale["artifactPath"])
        artifact.write_bytes(b"prior verified build")
        stale["artifactSha256"] = fixture_file_sha256(artifact)
        manifest = Path(stale["manifestPath"])
        content = json.loads(manifest.read_bytes())
        content["artifactSha256"] = stale["artifactSha256"]
        manifest.write_text(json.dumps(content), encoding="utf-8")
        stale["manifestSha256"] = fixture_file_sha256(manifest)
        report = anchored_pairing(proofs, prelaunch)
    return report, RED, {"SOURCE_UNBOUND"}, lambda r: (
        not r["runtimeReleased"] and len(r["problems"]) == 1
        and r["problems"][0]["stack"] == "jiuwen"
        and r["problems"][0]["actual"]["path"] == r["problems"][0]["expected"]["path"]
        and r["problems"][0]["actual"]["sha256"] != r["problems"][0]["expected"]["sha256"]
    )


def case_runtime_artifact_path():
    with tempfile.TemporaryDirectory(prefix="p10-runtime-artifact-path-") as tmp:
        directory = Path(tmp)
        proofs = runtime_pair(directory / "frozen")
        prelaunch = freeze_test_artifacts(directory, proofs)
        same_bytes = directory / "different-location.bin"
        proof = proofs["jiuwen"]["runtimeProof"]
        same_bytes.write_bytes(Path(proof["artifactPath"]).read_bytes())
        proof["artifactPath"] = str(same_bytes)
        report = anchored_pairing(proofs, prelaunch)
    return report, RED, {"SOURCE_UNBOUND"}, lambda r: (
        not r["runtimeReleased"] and r["problems"][0]["actual"]["sha256"] == r["problems"][0]["expected"]["sha256"]
    )


def case_runtime_prelaunch_missing():
    with tempfile.TemporaryDirectory(prefix="p10-runtime-prelaunch-missing-") as tmp:
        report = require_runtime_pairing(runtime_pair(Path(tmp)), fixture_path=FIXTURE_PATH)
    return report, UNDECIDED, {"COMPONENT_ONLY"}, lambda r: (
        not r["runtimeReleased"] and r["problems"][0]["missing"] == ["prelaunchManifestPath", "prelaunchManifestSha256"]
    )


def case_runtime_prelaunch_rehash():
    with tempfile.TemporaryDirectory(prefix="p10-runtime-prelaunch-rehash-") as tmp:
        directory = Path(tmp)
        proofs = runtime_pair(directory)
        prelaunch = freeze_test_artifacts(directory, proofs)
        pinned = fixture_file_sha256(prelaunch)
        prelaunch.write_bytes(prelaunch.read_bytes() + b"\n")
        report = require_runtime_pairing(proofs, fixture_path=FIXTURE_PATH,
                                         prelaunch_manifest_path=prelaunch, prelaunch_manifest_sha256=pinned)
    return report, RED, {"SHA_MISMATCH"}, lambda r: (
        not r["runtimeReleased"] and r["problems"][0]["field"] == "prelaunchManifestPath"
    )


def case_runtime_shared_response_alias():
    with tempfile.TemporaryDirectory(prefix="p10-runtime-shared-") as tmp:
        root = Path(tmp)
        proofs = runtime_pair(root)
        legacy = proofs["legacy"]["runtimeProof"]
        jiuwen = proofs["jiuwen"]["runtimeProof"]
        alias = root / "response-alias.json"
        alias.hardlink_to(Path(legacy["rawResponsePath"]))
        jiuwen.update(rawResponsePath=str(alias), rawResponseSha256=legacy["rawResponseSha256"])
        manifest_path = Path(jiuwen["manifestPath"])
        manifest = json.loads(manifest_path.read_bytes())
        manifest["responseSha256"] = jiuwen["rawResponseSha256"]
        manifest_path.write_text(json.dumps(manifest), encoding="utf-8")
        jiuwen["manifestSha256"] = fixture_file_sha256(manifest_path)
        report = require_runtime_pairing(proofs, fixture_path=FIXTURE_PATH)
    return report, RED, {"SHARED_ORIGINAL"}, lambda r: (
        not r["runtimeReleased"] and {p["field"] for p in r["problems"]} == {"rawResponsePath"}
    )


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
    ("P10-A21", "negative", case_a21, UNDECIDED, {"MANIFEST_EMPTY"}),
    ("P10-A22", "negative", case_a22, RED, {"EMPTY_RESPONSE"}),
    ("P10-A23", "negative", case_a23, RED, {"RESPONSE_DIGEST_MISMATCH"}),
    ("P10-A24", "negative", case_a24, RED, {"ARTIFACT_MISMATCH", "PROCESS_MISMATCH"}),
    ("P10-C-FIXTURE-REHASH", "negative", case_runtime_fixture_rehash, RED, {"FIXTURE_FILE_DRIFT"}),
    ("P10-C-FIXTURE-MISSING", "negative", case_runtime_fixture_missing, UNDECIDED, {"COMPONENT_ONLY"}),
    ("P10-C-SHARED-RESPONSE-ALIAS", "negative", case_runtime_shared_response_alias, RED, {"SHARED_ORIGINAL"}),
    ("P10-C-OLD-ARTIFACT", "negative", case_runtime_old_artifact, RED, {"SOURCE_UNBOUND"}),
    ("P10-C-ARTIFACT-PATH", "negative", case_runtime_artifact_path, RED, {"SOURCE_UNBOUND"}),
    ("P10-C-PRELAUNCH-MISSING", "negative", case_runtime_prelaunch_missing, UNDECIDED, {"COMPONENT_ONLY"}),
    ("P10-C-PRELAUNCH-REHASH", "negative", case_runtime_prelaunch_rehash, RED, {"SHA_MISMATCH"}),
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
