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

本器离线对比（N9-FE01/FE02）。传入 --runtime-admission 时，先用开窗前清单及
--prelaunch-sha256 核两栈 runtimeProof 的实际制品，再做字段对比。真实 API+DOM 的
原生腿（N9-FE03/FE04）必须有自有窗口和原件。
"""

from __future__ import annotations

import argparse
import hashlib
import json
import re
import sys
from datetime import datetime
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


def fixture_file_sha256(path) -> str:
    """SHA-256 of the fixture file bytes, independent of the normalized body digest."""
    return hashlib.sha256(Path(path).read_bytes()).hexdigest()


def compare_normalized_digest(body: dict) -> str:
    """去自引用 body 的规范化摘要；不得与 fixture_file_sha256 混用为同一判据。"""
    return fixture_sha(body)


def _parse_timestamp(value) -> tuple[float | None, str | None]:
    """客户端时间戳 → epoch 毫秒；缺时区不按 UTC 猜测，直接返回问题码。

    数字（含数字字符串）是绝对 epoch 毫秒，不需要时区；ISO-8601 字符串必须显式带
    时区偏移或 ``Z``，否则 ``MISSING_TIMEZONE``，不得隐式补 UTC。
    """
    if isinstance(value, (int, float)) and not isinstance(value, bool):
        return float(value), None
    if not isinstance(value, str):
        return None, "UNPARSEABLE_TIMESTAMP"
    text = value.strip()
    if not text:
        return None, "UNPARSEABLE_TIMESTAMP"
    if re.fullmatch(r"-?\d+(?:\.\d+)?", text):
        return float(text), None
    try:
        parsed = datetime.fromisoformat(text.replace("Z", "+00:00"))
    except ValueError:
        return None, "UNPARSEABLE_TIMESTAMP"
    if parsed.tzinfo is None:
        return None, "MISSING_TIMEZONE"
    return parsed.timestamp() * 1000.0, None


def to_epoch_ms(value):
    """兼容入口：只返回毫秒；缺时区或无法解析均返回 None（原因见 ``_parse_timestamp``）。"""
    return _parse_timestamp(value)[0]


def compare_api_timestamp(left_value, right_value, tolerance_ms: int = 200) -> dict:
    """API↔API 时间容差（默认 200ms）；双方都必须显式带时区或同一 epoch 基准。"""
    left, left_problem = _parse_timestamp(left_value)
    right, right_problem = _parse_timestamp(right_value)
    problem = left_problem or right_problem
    if problem:
        return {"result": UNDECIDED, "reason": problem,
                "left": left_value, "right": right_value, "toleranceMs": tolerance_ms}
    delta = abs(left - right)
    return {"result": PASS if delta <= tolerance_ms else RED,
            "deltaMs": delta, "toleranceMs": tolerance_ms}


def compare_api_dom_timestamp(api_value, dom_value, tolerance_ms: int = 1500) -> dict:
    """同栈 API↔DOM 渲染时间容差（默认 1500ms），不是跨栈比较。"""
    api, api_problem = _parse_timestamp(api_value)
    dom, dom_problem = _parse_timestamp(dom_value)
    problem = api_problem or dom_problem
    if problem:
        return {"result": UNDECIDED, "reason": problem,
                "api": api_value, "dom": dom_value, "toleranceMs": tolerance_ms}
    delta = abs(api - dom)
    return {"result": PASS if delta <= tolerance_ms else RED,
            "deltaMs": delta, "toleranceMs": tolerance_ms}


DOM_FIELDS = ("cardType", "title", "amount", "button", "entry", "completed")
DOM_SOURCE_OK = ("fetch", "api", "real")


def compare_dom(api: dict, dom: dict) -> dict:
    """API 卡片与 DOM 卡片一一对应；来源、缺卡、重复、顺序、多余字段都单独判红。"""
    reasons: list[str] = []
    details: list[dict] = []
    source = (dom or {}).get("source")
    if source not in DOM_SOURCE_OK:
        reasons.append("MOCK_DOM")
    api_cards = list((api or {}).get("cards") or [])
    dom_cards = list((dom or {}).get("cards") or [])
    # 空卡 / 空卡集会天然“一一对应”，从而假绿；这里先独立判红。
    if not api_cards and not dom_cards:
        reasons.append("EMPTY_CARD_SET")
        details.append({"side": "both", "index": -1, "card": []})
    for side_label, cards in (("api", api_cards), ("dom", dom_cards)):
        for index, card in enumerate(cards):
            if not isinstance(card, dict) or not card or not str(card.get("id") or "").strip():
                reasons.append("EMPTY_CARD")
                details.append({"side": side_label, "index": index, "card": card})
    api_ids = [str(card.get("id")) if isinstance(card, dict) else "" for card in api_cards]
    dom_ids = [str(card.get("id")) if isinstance(card, dict) else "" for card in dom_cards]
    if len(dom_ids) != len(set(dom_ids)):
        reasons.append("CARD_DUPLICATE")
    if dom_ids != api_ids:
        if set(api_ids) - set(dom_ids):
            reasons.append("MISSING_DOM")
        if set(dom_ids) - set(api_ids):
            reasons.append("EXTRA_DOM_FIELD")
        if set(dom_ids) == set(api_ids) and dom_ids != api_ids:
            reasons.append("CARD_ORDER")
    dom_by_id = {str(card.get("id")): card for card in dom_cards if isinstance(card, dict)}
    for api_card in api_cards:
        if not isinstance(api_card, dict):
            continue
        card_id = str(api_card.get("id"))
        dom_card = dom_by_id.get(card_id)
        if dom_card is None:
            continue
        for field in sorted(set(dom_card) - set(api_card)):
            reasons.append("EXTRA_DOM_FIELD")
            details.append({"card": card_id, "field": field})
        for field in DOM_FIELDS:
            if field not in api_card:
                continue
            if field not in dom_card:
                reasons.append("MISSING_DOM_FIELD")
                details.append({"card": card_id, "field": field})
            elif field == "amount":
                api_value, api_problem = canonical_amount(api_card[field], field)
                dom_value, dom_problem = canonical_amount(dom_card[field], field)
                if api_problem or dom_problem or api_value != dom_value:
                    reasons.append("VALUE_MISMATCH")
                    details.append({"card": card_id, "field": field,
                                    "api": api_card[field], "dom": dom_card[field]})
            elif _scalar(api_card[field]) != _scalar(dom_card[field]):
                reasons.append("VALUE_MISMATCH")
                details.append({"card": card_id, "field": field,
                                "api": api_card[field], "dom": dom_card[field]})
    return {"verdict": RED if reasons else PASS,
            "reasons": sorted(set(reasons)), "details": details}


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
PRELAUNCH_ROLES = {"legacy": "legacy-backend", "jiuwen": "workflow-backend"}

COMPONENT_ONLY = "COMPONENT_ONLY"
ORIGINAL_MISSING = "ORIGINAL_MISSING"
ORIGINAL_UNREADABLE = "ORIGINAL_UNREADABLE"
SHA_MISMATCH = "SHA_MISMATCH"
INVALID_START_TIME = "INVALID_START_TIME"
EXIT_CODE_NONZERO = "EXIT_CODE_NONZERO"
MANIFEST_EMPTY = "MANIFEST_EMPTY"
MANIFEST_SCHEMA_INVALID = "MANIFEST_SCHEMA_INVALID"
STACK_MISMATCH = "STACK_MISMATCH"
RUN_RELEASE_MISMATCH = "RUN_RELEASE_MISMATCH"
ARTIFACT_MISMATCH = "ARTIFACT_MISMATCH"
PROCESS_MISMATCH = "PROCESS_MISMATCH"
EMPTY_RESPONSE = "EMPTY_RESPONSE"
RESPONSE_DIGEST_MISMATCH = "RESPONSE_DIGEST_MISMATCH"
SHARED_ORIGINAL = "SHARED_ORIGINAL"

# 运行证明必须把 stack / run-release / 制品 / 进程 / 响应摘要各自绑定，字段非空不算证明。
RUNTIME_PROOF_FIELDS = ("stack", "runId", "release", "manifestPath", "manifestSha256",
                        "artifactPath", "artifactSha256", "processId", "processStartUtc",
                        "rawResponsePath", "rawResponseSha256", "exitCode")
MANIFEST_FIELDS = ("stack", "runId", "release", "artifactSha256", "processId",
                   "processStartUtc", "responseSha256", "fixtureSha256")
# 原件不存在/为空不是“证据造假”，而是还没有原件：判 UNDECIDED，不自证成 FAIL。
SOFT_RUNTIME_REASONS = (COMPONENT_ONLY, ORIGINAL_MISSING, ORIGINAL_UNREADABLE, MANIFEST_EMPTY)


def _sha256_bytes(payload: bytes) -> str:
    return hashlib.sha256(payload).hexdigest()


def _read_original(proof: dict, field: str, stack: str) -> tuple[bytes | None, dict | None]:
    path = Path(str(proof.get(field)))
    if not path.is_file():
        return None, {"stack": stack, "reason": ORIGINAL_MISSING, "field": field,
                      "path": str(proof.get(field))}
    try:
        return path.read_bytes(), None
    except OSError:
        return None, {"stack": stack, "reason": ORIGINAL_UNREADABLE, "field": field,
                      "path": str(proof.get(field))}


def _verify_runtime_proof(proof: dict, stack: str, fixture_digest: str | None) -> dict | None:
    """真核一条运行证明；返回问题项，``None`` 表示通过。

    一条证明要同时绑定：stack、run/release、实际制品字节、进程身份、原始响应字节。
    只是字段非空不够；空 manifest、空响应、摘要不符都不得释放运行态。
    """
    missing = [field for field in RUNTIME_PROOF_FIELDS if proof.get(field) in (None, "")]
    if missing:
        return {"stack": stack, "reason": COMPONENT_ONLY, "missing": missing}

    if proof.get("stack") != stack:
        return {"stack": stack, "reason": STACK_MISMATCH, "expected": stack,
                "actual": proof.get("stack")}

    manifest_bytes, problem = _read_original(proof, "manifestPath", stack)
    if problem:
        return problem
    artifact_bytes, problem = _read_original(proof, "artifactPath", stack)
    if problem:
        return problem
    response_bytes, problem = _read_original(proof, "rawResponsePath", stack)
    if problem:
        return problem

    if _sha256_bytes(manifest_bytes) != str(proof.get("manifestSha256") or "").strip().lower():
        return {"stack": stack, "reason": SHA_MISMATCH,
                "declared": proof.get("manifestSha256"),
                "actual": _sha256_bytes(manifest_bytes)}

    if not manifest_bytes.strip():
        return {"stack": stack, "reason": MANIFEST_EMPTY, "path": str(proof.get("manifestPath"))}
    try:
        manifest = json.loads(manifest_bytes.decode("utf-8"))
    except (UnicodeDecodeError, json.JSONDecodeError) as invalid:
        return {"stack": stack, "reason": MANIFEST_SCHEMA_INVALID, "detail": str(invalid)}
    if not isinstance(manifest, dict):
        return {"stack": stack, "reason": MANIFEST_SCHEMA_INVALID, "detail": "manifest 不是对象"}
    missing_fields = [field for field in MANIFEST_FIELDS if manifest.get(field) in (None, "")]
    if missing_fields:
        return {"stack": stack, "reason": MANIFEST_SCHEMA_INVALID, "missing": missing_fields}

    if manifest.get("stack") != stack:
        return {"stack": stack, "reason": STACK_MISMATCH, "expected": stack,
                "actual": manifest.get("stack")}
    if fixture_digest is not None and manifest.get("fixtureSha256") != fixture_digest:
        return {"stack": stack, "reason": "FIXTURE_FILE_DRIFT", "field": "manifest.fixtureSha256",
                "expected": fixture_digest, "actual": manifest.get("fixtureSha256")}
    if (str(manifest.get("runId")) != str(proof.get("runId"))
            or str(manifest.get("release")) != str(proof.get("release"))):
        return {"stack": stack, "reason": RUN_RELEASE_MISMATCH,
                "manifest": {"runId": manifest.get("runId"), "release": manifest.get("release")},
                "proof": {"runId": proof.get("runId"), "release": proof.get("release")}}

    artifact_actual = _sha256_bytes(artifact_bytes)
    artifact_declared = str(proof.get("artifactSha256") or "").strip().lower()
    if artifact_actual != artifact_declared \
            or str(manifest.get("artifactSha256") or "").strip().lower() != artifact_declared:
        return {"stack": stack, "reason": ARTIFACT_MISMATCH,
                "declared": {"proof": artifact_declared,
                             "manifest": manifest.get("artifactSha256")},
                "actual": artifact_actual}

    _, time_problem = _parse_timestamp(proof.get("processStartUtc"))
    if time_problem:
        return {"stack": stack, "reason": INVALID_START_TIME, "detail": time_problem,
                "value": proof.get("processStartUtc")}
    if (str(manifest.get("processId")) != str(proof.get("processId"))
            or str(manifest.get("processStartUtc")) != str(proof.get("processStartUtc"))):
        return {"stack": stack, "reason": PROCESS_MISMATCH,
                "manifest": {"processId": manifest.get("processId"),
                             "processStartUtc": manifest.get("processStartUtc")},
                "proof": {"processId": proof.get("processId"),
                          "processStartUtc": proof.get("processStartUtc")}}

    response_actual = _sha256_bytes(response_bytes)
    response_declared = str(proof.get("rawResponseSha256") or "").strip().lower()
    if not response_bytes.strip():
        return {"stack": stack, "reason": EMPTY_RESPONSE,
                "path": str(proof.get("rawResponsePath"))}
    if response_actual != response_declared \
            or str(manifest.get("responseSha256") or "").strip().lower() != response_declared:
        return {"stack": stack, "reason": RESPONSE_DIGEST_MISMATCH,
                "declared": {"proof": response_declared,
                             "manifest": manifest.get("responseSha256")},
                "actual": response_actual}

    exit_code = proof.get("exitCode")
    if isinstance(exit_code, bool) or not isinstance(exit_code, int) or exit_code != 0:
        return {"stack": stack, "reason": EXIT_CODE_NONZERO, "value": exit_code}
    return None


def _shared_originals(left: dict, right: dict, stack_left: str, stack_right: str) -> list[dict]:
    """两栈必须各自绑定本轮原件；共用同一份 manifest/制品/响应/run 不算两栈运行。"""
    shared = []
    for field in ("manifestPath", "artifactPath", "rawResponsePath", "runId"):
        left_value, right_value = str(left[field]), str(right[field])
        try:
            same = (left_value == right_value if field == "runId"
                    else Path(left_value).samefile(right_value))
        except OSError:
            shared.append({"reason": ORIGINAL_UNREADABLE, "field": field,
                           "stacks": [stack_left, stack_right]})
            continue
        if same:
            shared.append({"reason": SHARED_ORIGINAL, "field": field,
                           "stacks": [stack_left, stack_right], "value": left_value})
    return shared


def _verify_prelaunch_binding(proofs: dict, manifest_path: Path, manifest_sha256: str) -> list[dict]:
    original, problem = _read_original({"prelaunchManifestPath": manifest_path}, "prelaunchManifestPath", "pair")
    if problem:
        return [problem]

    actual_sha256 = _sha256_bytes(original)
    if actual_sha256 != manifest_sha256.lower():
        return [{"reason": SHA_MISMATCH, "field": "prelaunchManifestPath",
                 "declared": manifest_sha256, "actual": actual_sha256}]

    try:
        artifacts = json.loads(original)["artifacts"]
        expected = {stack: artifacts[role] for stack, role in PRELAUNCH_ROLES.items()}
        for entry in expected.values():
            if (not Path(entry["path"]).is_absolute() or not re.fullmatch(r"[0-9a-f]{64}", entry["sha256"])
                    or entry.get("independentFile") is not True):
                raise ValueError("expected independent artifact path and SHA-256")
    except (KeyError, TypeError, UnicodeDecodeError, ValueError) as invalid:
        return [{"reason": MANIFEST_SCHEMA_INVALID, "field": "prelaunchManifestPath", "detail": str(invalid)}]

    problems = []
    for stack, proof in proofs.items():
        frozen = expected[stack]
        actual = {"path": proof["artifactPath"], "sha256": proof["artifactSha256"].strip().lower()}
        if Path(actual["path"]) != Path(frozen["path"]) or actual["sha256"] != frozen["sha256"]:
            problems.append({"reason": "SOURCE_UNBOUND", "stack": stack, "field": "artifact",
                             "expected": {"path": frozen["path"], "sha256": frozen["sha256"]}, "actual": actual})
    return problems


def require_runtime_pairing(evidence: dict, *, fixture_path: Path | None = None,
                            prelaunch_manifest_path: Path | None = None,
                            prelaunch_manifest_sha256: str | None = None) -> dict:
    """运行态准入入口：组件层结果不得被当成真实双栈结论。

    两栈都给出可核验的本轮运行证明（各自绑定 stack、run/release、实际制品、进程与
    原始响应摘要）才释放运行态。纯组件结果没有这些字段，必然被判 ``COMPONENT_ONLY``；
    原件缺失/空 manifest 判 ``UNDECIDED``（还没跑，不是失败自证），其余不符判红。
    运行态须给独立夹具原件，两个 manifest 均须匹配该文件的字节摘要。
    开窗前清单和独立记录的清单 SHA 必须绑定两栈实际制品路径及字节。
    """
    problems: list[dict] = []
    fixture_digest = None
    if fixture_path is not None:
        original, problem = _read_original({"fixturePath": fixture_path}, "fixturePath", "pair")
        if problem:
            problems.append(problem)
        elif not original.strip():
            problems.append({"reason": ORIGINAL_UNREADABLE, "field": "fixturePath", "path": str(fixture_path)})
        else:
            fixture_digest = _sha256_bytes(original)
    verified: dict[str, dict] = {}
    for stack in STACKS:
        proof = ((evidence or {}).get(stack) or {}).get("runtimeProof") or {}
        problem = _verify_runtime_proof(proof, stack, fixture_digest)
        if problem:
            problems.append(problem)
        else:
            verified[stack] = proof
    if not problems and len(verified) == 2:
        problems.extend(_shared_originals(verified["legacy"], verified["jiuwen"],
                                          "legacy", "jiuwen"))
        if not problems:
            missing = [name for name, value in (
                ("fixturePath", fixture_digest), ("prelaunchManifestPath", prelaunch_manifest_path),
                ("prelaunchManifestSha256", prelaunch_manifest_sha256),
            ) if not value]
            if missing:
                problems.append({"reason": COMPONENT_ONLY, "missing": missing})
            else:
                problems.extend(_verify_prelaunch_binding(verified, prelaunch_manifest_path, prelaunch_manifest_sha256))
    if not problems:
        return {"verdict": PASS, "groupReasons": [], "problems": [], "runtimeReleased": True}
    reasons = sorted({problem["reason"] for problem in problems})
    verdict = UNDECIDED if all(reason in SOFT_RUNTIME_REASONS for reason in reasons) else RED
    return {"verdict": verdict, "groupReasons": reasons,
            "problems": problems, "runtimeReleased": False}


def compare(fixture: dict, sides: dict, *, fixture_file_sha256: str | None = None,
            ignored_fields: list[str] | None = None) -> dict:
    """Field-level comparison of two stacks consuming one fixture.

    ``fixture_file_sha256`` 是夹具文件字节哈希，与 ``compare_normalized_digest`` 分开记录；
    ``ignored_fields`` 只用来拒绝“配置忽略缺失字段”，比较器本身不提供静默忽略能力。
    """
    problems: list[dict] = []
    checks: list[dict] = []
    group_reasons: list[str] = []

    expected_sha = fixture.get("sha256")
    computed_sha = fixture_sha(fixture)
    if expected_sha != computed_sha:
        problems.append({"field": "fixture.sha256", "reason": "FIXTURE_DIGEST_MISMATCH",
                         "legacy": expected_sha, "jiuwen": computed_sha})
        return _report(RED, problems, checks, fixture, expected_sha,
                       fixture_file_sha256, group_reasons)

    # 夹具文件字节与每侧声明的消费证明必须一致；摘要一致不代表消费了同一文件。
    if fixture_file_sha256 is not None:
        for stack in STACKS:
            declared_file = (sides.get(stack) or {}).get("fixtureFileSha256")
            if declared_file != fixture_file_sha256:
                problems.append({"field": f"{stack}.fixtureFileSha256", "reason": "FIXTURE_FILE_DRIFT",
                                 "legacy": fixture_file_sha256, "jiuwen": declared_file})
        if problems:
            group_reasons.append("FIXTURE_FILE_DRIFT")
            return _report(RED, problems, checks, fixture, computed_sha,
                           fixture_file_sha256, group_reasons)

    for stack in STACKS:
        declared = (sides.get(stack) or {}).get("fixtureSha256")
        if declared != computed_sha:
            problems.append({"field": f"{stack}.fixtureSha256", "reason": "SIDE_FIXTURE_MISMATCH",
                             "legacy": computed_sha, "jiuwen": declared})

    # 来源必须逐侧显式绑定：字段缺失不是「没声明」，而是没有来源证明，直接判红。
    source_problems = []
    for stack in STACKS:
        side = sides.get(stack) or {}
        bound = side.get("sourceBound")
        artifact = side.get("artifactSource")
        if bound is not True:
            source_problems.append({
                "field": f"{stack}.sourceBound",
                "reason": "SOURCE_UNBOUND_MISSING" if bound is None else "SOURCE_UNBOUND",
                "legacy": side.get("sourceBound"), "jiuwen": side.get("artifactSource")})
        if not artifact:
            source_problems.append({"field": f"{stack}.artifactSource",
                                    "reason": "SOURCE_UNBOUND_MISSING",
                                    "legacy": side.get("sourceBound"), "jiuwen": None})
        elif str(artifact).strip().lower() in ("stub", "mock", "stale"):
            source_problems.append({"field": f"{stack}.artifactSource",
                                    "reason": "SOURCE_UNBOUND",
                                    "legacy": side.get("sourceBound"), "jiuwen": artifact})
    if source_problems:
        problems.extend(source_problems)
        group_reasons.append("SOURCE_UNBOUND")
        return _report(RED, problems, checks, fixture, computed_sha,
                       fixture_file_sha256, group_reasons)
    if problems:
        return _report(RED, problems, checks, fixture, computed_sha,
                       fixture_file_sha256, group_reasons)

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

    ignored = set(ignored_fields or [])
    expected_views: dict[str, dict] = {}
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
                key = f"{section}.{field}"
                if field not in value:
                    reason = "UNAPPROVED_MISSING" if key in ignored else "MISSING_REQUIRED_FIELD"
                    problems.append({"field": f"{stack}.{key}", "reason": reason, "expected": expected})
                    if reason == "UNAPPROVED_MISSING":
                        group_reasons.append("UNAPPROVED_MISSING")
                else:
                    actual = value[field]
                    ok = canonical(field, actual, value) == canonical(field, expected, fixture[section])
                    expected_views.setdefault(key, {})[stack] = {
                        "expected": expected, "actual": actual, "ok": ok,
                        "canonical": canonical(field, actual, value),
                    }
                    if not ok:
                        problems.append({"field": f"{stack}.{key}", "reason": "FIXTURE_VALUE_MISMATCH",
                                         "legacy": expected, "jiuwen": actual})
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
                key = f"products[{expected['id']}].{field}"
                if field not in item:
                    reason = "UNAPPROVED_MISSING" if key in ignored else "MISSING_REQUIRED_FIELD"
                    problems.append({"field": f"{stack}.{key}", "reason": reason, "expected": expected_value})
                    if reason == "UNAPPROVED_MISSING":
                        group_reasons.append("UNAPPROVED_MISSING")
                else:
                    actual = item[field]
                    ok = canonical(field, actual, item) == canonical(field, expected_value, expected)
                    expected_views.setdefault(key, {})[stack] = {
                        "expected": expected_value, "actual": actual, "ok": ok,
                        "canonical": canonical(field, actual, item),
                    }
                    if not ok:
                        problems.append({"field": f"{stack}.{key}", "reason": "FIXTURE_VALUE_MISMATCH",
                                         "legacy": expected_value, "jiuwen": actual})

    # 两侧都等于同一个错误值：字段级虽 EQUAL，但组级必须单独判红，不得当 PASS。
    for key, views in expected_views.items():
        left, right = views.get("legacy"), views.get("jiuwen")
        if not left or not right or left["ok"] or right["ok"]:
            continue
        if left["canonical"] == right["canonical"]:
            group_reasons.append("SHARED_WRONG_VALUE")
            problems.append({"field": key, "reason": "SHARED_WRONG_VALUE",
                             "legacy": left["actual"], "jiuwen": right["actual"],
                             "expected": left["expected"]})

    if malformed:
        return _report(RED, problems, checks, fixture, computed_sha,
                       fixture_file_sha256, group_reasons)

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

    return _report(RED if problems else PASS, problems, checks, fixture, computed_sha,
                   fixture_file_sha256, group_reasons)


def _report(verdict, problems, checks, fixture, sha,
            fixture_file_sha256=None, group_reasons=None):
    return {
        "verdict": verdict,
        "fixtureId": fixture.get("fixtureId"),
        "fixtureFileSha256": fixture_file_sha256,
        "compareNormalizedDigest": sha,
        "fixtureSha256": sha,
        "groupReasons": sorted(set(group_reasons or [])),
        "fieldsCompared": len(checks),
        "problems": problems,
        "problemCount": len(problems),
        "note": "规范值比较；夹具文件字节与规范化摘要分开，任何字段差异都点名两侧来源",
    }


def load(path):
    return json.loads(Path(path).read_text(encoding="utf-8"))


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--fixture", required=True)
    parser.add_argument("--legacy", required=True)
    parser.add_argument("--jiuwen", required=True)
    parser.add_argument("--report")
    parser.add_argument("--runtime-admission", action="store_true", help="verify both runtime proofs before comparing fields")
    parser.add_argument("--prelaunch-manifest", type=Path)
    parser.add_argument("--prelaunch-sha256")
    args = parser.parse_args(argv)
    if (args.prelaunch_manifest or args.prelaunch_sha256) and not args.runtime_admission:
        parser.error("prelaunch arguments require --runtime-admission")

    try:
        fixture = load(args.fixture)
        sides = {"legacy": load(args.legacy), "jiuwen": load(args.jiuwen)}
        file_digest = fixture_file_sha256(args.fixture)
    except (OSError, json.JSONDecodeError) as broken:
        print(json.dumps({"verdict": UNDECIDED, "reason": str(broken)}, ensure_ascii=False))
        return 2

    admission = None
    if args.runtime_admission:
        admission = require_runtime_pairing(sides, fixture_path=Path(args.fixture),
                                            prelaunch_manifest_path=args.prelaunch_manifest,
                                            prelaunch_manifest_sha256=args.prelaunch_sha256)
    if admission is not None and not admission["runtimeReleased"]:
        report = {**admission, "fieldsCompared": 0}
    else:
        report = compare(fixture, sides, fixture_file_sha256=file_digest)
        if admission is not None:
            report["runtimeAdmission"] = admission
    body = json.dumps(report, ensure_ascii=False, indent=2)
    if args.report:
        Path(args.report).write_text(body, encoding="utf-8")
    print(body)
    return {PASS: 0, RED: 1, UNDECIDED: 2}[report["verdict"]]


if __name__ == "__main__":
    sys.exit(main())
