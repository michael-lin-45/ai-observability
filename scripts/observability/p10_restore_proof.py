#!/usr/bin/env python3
"""P10 开关恢复证明（restore proof）：开关开/关两次采集的对照判定。

背景：上一轮「关窗后开关开/关输出相同」，无法据此证明开关生效，只能记 NOT_OBSERVABLE。
本脚本把判定标准写死成可复核的形式，避免再用「输出相同」当结论：

  可观测口径（OBSERVABLE）
    开关开：某个问答的输出里出现夹具期望值（如 12345.67）
    开关关：同一问答成功完成，输出不含该夹具值，且有已登记的演示回退值
    ⇒ 开关在进程输出层可被区分，恢复成立

  NOT_OBSERVABLE
    开关开/关两次都输出同一组值（都含或不含夹具值）
    ⇒ 该栈输出不依赖开关，无法用输出差异证明开关生效；
      此时必须同时给出「为什么本质上无法证」以及「需要什么改造才能变成可观测」

  FAIL_NOT_WIRED
    开关开也没有夹具值 ⇒ 前置改造（SSOT/接缝）未生效，恢复证明无从谈起

  NOT_RUN
    任一采集件缺失 ⇒ 未跑，不推断

模式：
  plan       输出采集与对照计划（不起进程）
  compare    --on <dir> --off <dir> 对照，写 restore-proof.json
  selfcheck  用合成样例验证判定分支（不读真实采集件）

采集件命名与 p10_pl_evidence.py 一致：
  legacy: legacy-chat-balance*.json / raw-legacy-balance*.json
  jiuwen: jiuwen-chat-balance*.sse / raw-jiuwen-balance*.sse
"""

from __future__ import annotations

import argparse
import hashlib
import json
import re
import sys
from datetime import datetime, timezone
from pathlib import Path

from p10_pl_evidence import load_capture_receipt
from p10_verify_capture import CAPTURE_SCHEMA_V1, CAPTURE_SCHEMA_V2, check_body, checks

SCHEMA = "p10-restore-proof-v1"

PROBES = [
    {
        "id": "balance",
        "stack": "legacy",
        "question": "查询余额",
        "pattern": ["legacy-chat-balance*.json", "raw-legacy-balance*.json"],
        "expectFixture": ["12345.67"],
        "demoValues": ["328650.00", "328,650.00"],
    },
    {
        "id": "balance",
        "stack": "jiuwen",
        "question": "查询余额",
        "pattern": ["jiuwen-chat-balance*.sse", "raw-jiuwen-balance*.sse"],
        "expectFixture": ["12345.67"],
        "demoValues": ["328650.00", "328,650.00"],
    },
    {
        "id": "wealth",
        "stack": "legacy",
        "question": "推荐理财产品",
        "pattern": ["legacy-chat-wealth*.json", "raw-legacy-wealth*turn*.json"],
        "expectFixture": ["稳健增利A", "增强收益C"],
        "demoValues": ["稳利宝", "汇添富"],
    },
    {
        "id": "wealth",
        "stack": "jiuwen",
        "question": "推荐理财产品",
        "pattern": ["jiuwen-chat-wealth*.sse", "raw-jiuwen-wealth*.sse"],
        "expectFixture": ["稳健增利A", "增强收益C"],
        "demoValues": ["稳利宝", "汇添富"],
    },
]

CRITERION = (
    "OBSERVABLE 需同时满足：开窗采集含夹具期望值，关窗采集不含该夹具值且回到演示值；"
    "两次一致则只能记 NOT_OBSERVABLE，并附本质原因与改造前提"
)


def answer_text(raw: bytes, name: str, session: str | None = None) -> str | None:
    if name.endswith(".sse"):
        frames = [json.loads(line[5:].strip()) for line in raw.decode("utf-8").splitlines()
                  if line.startswith("data:") and line[5:].strip() != "[DONE]"]
        if session is None and frames:
            session = frames[-1].get("session_id")
        if not isinstance(session, str) or not session.strip() or not check_body(raw, name, "COMPLETED", session):
            return None
        bodies = [frame for frame in frames if frame.get("type") in {"CHUNK", "COMPLETE"}]
    else:
        if not check_body(raw, name, "COMPLETED", None):
            return None
        bodies = [json.loads(raw)]
    parts = [body["content"] for body in bodies if isinstance(body.get("content"), str)]
    parts.extend(json.dumps(body["cards"], ensure_ascii=False) for body in bodies if isinstance(body.get("cards"), list))
    return "\n".join(parts)


def capture_context(captures: Path, run: str, expected_switch: bool, *, strict=False):
    # A historical capture may predate the recorded startup metadata.
    root = captures.parent.parent if captures.parent.name == "evidence" else captures.parent
    meta_path = root / "run-meta.json"
    if meta_path.is_file():
        meta = json.loads(meta_path.read_bytes())
        if (Path(meta["runRoot"]).resolve(strict=True) != root
                or meta.get("fixtureEnabled") is not expected_switch
                or (run and meta.get("runId") != run)):
            raise ValueError("capture metadata does not match the requested switch side or run")
        run = meta["runId"]
        witness = {"mode": "recorded", "runId": run, "fixtureEnabled": expected_switch}
    else:
        if strict:
            raise ValueError("recorded ON/OFF switch metadata is required")
        witness = {"mode": "unbound"}
    receipt = captures / "pl-capture-receipt.json"
    binding = None
    if receipt.is_file():
        receipt_bytes = receipt.read_bytes()
        schema = json.loads(receipt_bytes).get("schema")
        if schema != CAPTURE_SCHEMA_V1:
            if schema != CAPTURE_SCHEMA_V2 or not expected_switch or witness["mode"] != "recorded":
                raise ValueError("v2 capture must belong to the recorded ON window")
            if captures not in {root / "evidence", root / "evidence" / "business-capture"}:
                raise ValueError("v2 capture must belong to the window evidence directory")
            _, binding = load_capture_receipt(root, captures, run, require_v2=True)
            if receipt.read_bytes() != receipt_bytes:
                raise ValueError("v2 receipt changed during verification")
            witness["captureReceipt"] = {
                "path": str(receipt), "sha256": hashlib.sha256(receipt_bytes).hexdigest(), "schema": schema,
            }
    if strict and expected_switch and binding is None:
        raise ValueError("strict restore comparison requires an ON v2 receipt")
    return run, witness, binding


def select_answer(captures: Path, probe: dict, run: str, binding):
    session = None
    if binding is None:
        paths = sorted({path for pattern in probe["pattern"] for path in captures.glob(pattern)
                        if not run or run in path.name})
        expected_sha = None
    else:
        name = f"{probe['stack']}-chat-{probe['id']}"
        if name == "legacy-chat-wealth":
            name += "-turn3"
        filename, session = next((filename, session) for key, filename, session, _ in checks(run) if key == name)
        path = captures / filename
        item = binding[path]
        paths = [path]
        expected_sha = item["sha256"]
    if not paths:
        return None, {"path": None, "sha256": None, "status": "MISSING"}
    inspected, valid = [], []
    for path in paths:
        raw = path.read_bytes()
        digest = hashlib.sha256(raw).hexdigest()
        if expected_sha and (digest != expected_sha or path.resolve(strict=True) != path):
            raise ValueError("v2 response path or bytes changed after verification")
        try:
            text = answer_text(raw, path.name, session) if binding is None or item["status"] == 200 else None
        except (ValueError, TypeError, AttributeError, KeyError):
            text = None
        proof = {"path": str(path), "sha256": digest, "status": "COMPLETED" if text is not None else "INCOMPLETE"}
        inspected.append(proof)
        if text is not None:
            valid.append((text, proof))
    if len(valid) == 1:
        return valid[0]
    return None, {"path": None, "sha256": None, "status": "AMBIGUOUS" if valid else "INCOMPLETE",
                  "candidates": inspected}


def contains(text: str, tokens: list[str]) -> list[str]:
    """金额做千分位归一后再匹配（12,345.67 与 12345.67 视为同一个值）。"""
    body = text.replace(",", "").replace("，", "")
    hits = []
    for token in tokens:
        expected = token.replace(",", "").replace("，", "")
        if re.fullmatch(r"\d+(?:\.\d+)?", expected):
            matched = re.search(rf"(?<![\d.+-]){re.escape(expected)}(?![\d.])", body)
        else:
            matched = expected in body
        if matched:
            hits.append(token)
    return hits


def judge(probe: dict, on_text: str | None, off_text: str | None) -> dict:
    if on_text is None or off_text is None:
        missing = []
        if on_text is None:
            missing.append("on")
        if off_text is None:
            missing.append("off")
        return {
            "verdict": "NOT_RUN",
            "reasonCode": "CAPTURE_MISSING",
            "reason": f"缺少{'/'.join(missing)}采集件，未做对照（不推断开关行为）",
        }
    on_fix = contains(on_text, probe["expectFixture"])
    off_fix = contains(off_text, probe["expectFixture"])
    on_demo = contains(on_text, probe["demoValues"])
    off_demo = contains(off_text, probe["demoValues"])
    recorded = {
        "onFixtureTokens": on_fix, "offFixtureTokens": off_fix,
        "onDemoTokens": on_demo, "offDemoTokens": off_demo,
        "onSha256": hashlib.sha256(on_text.encode("utf-8")).hexdigest(),
        "offSha256": hashlib.sha256(off_text.encode("utf-8")).hexdigest(),
        "textsIdentical": on_text.strip() == off_text.strip(),
    }
    # 先判「两次输出一致」：一致就一律 NOT_OBSERVABLE（这是用户裁决的口径），
    # 但要把本质原因写清楚（接缝未生效 / 固定文案 / 沿用同一份采集件）。
    if recorded["textsIdentical"]:
        cause = (
            "开关开本身就没有夹具值 ⇒ 接缝/SSOT 未在该问答生效，开关只能证明「没起作用」"
            if not on_fix else
            "开/关都输出夹具值 ⇒ 关窗路径仍读夹具数据，开关在输出层不可区分"
        )
        return {
            "verdict": "NOT_OBSERVABLE",
            "reasonCode": "IDENTICAL_OUTPUT",
            "reason": f"开/关两次输出完全一致；{cause}",
            "evidence": recorded,
        }
    if not on_fix:
        return {
            "verdict": "FAIL_NOT_WIRED",
            "reasonCode": "SWITCH_ON_WITHOUT_FIXTURE",
            "reason": "开关开时输出不含夹具期望值（前置接缝/SSOT 未在该问答生效），恢复无从证明",
            "evidence": recorded,
        }
    if off_fix:
        return {
            "verdict": "NOT_OBSERVABLE",
            "reasonCode": "SWITCH_OFF_STILL_FIXTURE",
            "reason": (
                "开关关时仍输出夹具值，开关未改变该问答的输出；"
                "本质原因：该问答输出并不依赖开关（固定文案/缓存/预置数据），"
                "要变成可观测必须先让关窗路径回落到与夹具不同的演示数据"
            ),
            "evidence": recorded,
        }
    if not off_demo:
        return {
            "verdict": "NOT_OBSERVABLE",
            "reasonCode": "OFF_FALLBACK_NOT_WITNESSED",
            "reason": "关窗不含夹具值，但未见已登记的演示回退值",
            "evidence": recorded,
        }
    return {
        "verdict": "OBSERVABLE",
        "reason": "开窗输出夹具值，关窗输出不同且命中演示回退值",
        "evidence": recorded,
    }


def compare(args) -> int:
    on_dir, off_dir = Path(args.on).resolve(), Path(args.off).resolve()
    for d in (on_dir, off_dir):
        if not d.is_dir():
            print(f"ERROR 采集目录不存在：{d}", file=sys.stderr)
            return 2
    if on_dir == off_dir:
        print("ERROR 开窗和关窗必须使用不同的采集目录", file=sys.stderr)
        return 2
    probes = []
    try:
        on_run, on_switch, on_binding = capture_context(on_dir, args.on_run or args.run, True, strict=args.require_v2)
        off_run, off_switch, off_binding = capture_context(off_dir, args.off_run or args.run, False, strict=args.require_v2)
        if args.require_v2 and on_run == off_run:
            raise ValueError("strict restore comparison requires distinct ON/OFF run IDs")
        for probe in PROBES:
            on_text, on = select_answer(on_dir, probe, on_run, on_binding)
            off_text, off = select_answer(off_dir, probe, off_run, off_binding)
            statuses = (on["status"], off["status"])
            if "MISSING" in statuses:
                result = judge(probe, on_text, off_text)
            elif "AMBIGUOUS" in statuses or "INCOMPLETE" in statuses:
                result = {
                    "verdict": "NOT_OBSERVABLE",
                    "reasonCode": "CAPTURE_AMBIGUOUS" if "AMBIGUOUS" in statuses else "RESPONSE_NOT_COMPLETED",
                    "reason": "开关对照需要每侧各一条已完成的业务响应",
                }
            else:
                result = judge(probe, on_text, off_text)
            result.update(id=probe["id"], stack=probe["stack"], question=probe["question"], on=on, off=off)
            probes.append(result)
    except (OSError, ValueError, TypeError, AttributeError, KeyError) as exc:
        print(f"ERROR {exc}", file=sys.stderr)
        return 2

    summary = {}
    for p in probes:
        summary[p["verdict"]] = summary.get(p["verdict"], 0) + 1
    overall = "OBSERVABLE" if all(p["verdict"] == "OBSERVABLE" for p in probes) else (
        "NOT_RUN" if any(p["verdict"] == "NOT_RUN" for p in probes) else "NOT_OBSERVABLE"
    )
    doc = {
        "schema": SCHEMA,
        "observedAt": datetime.now(timezone.utc).isoformat(timespec="seconds"),
        "observableCriterion": CRITERION,
        "onCaptures": str(on_dir), "offCaptures": str(off_dir),
        "scope": "recorded-v2-on-and-raw-off" if args.require_v2 else "diagnostic-comparison",
        "switchWitness": {"on": on_switch, "off": off_switch},
        "probes": probes,
        "summary": {"verdict": overall, "counts": summary, "note": "任一 probe 非 OBSERVABLE 时整体不能算恢复成立"},
    }
    out = Path(args.out) if args.out else on_dir / "restore-proof.json"
    out.parent.mkdir(parents=True, exist_ok=True)
    try:
        with out.open("x", encoding="utf-8") as stream:
            json.dump(doc, stream, ensure_ascii=False, indent=2)
            stream.write("\n")
    except OSError as exc:
        print(f"ERROR {exc}", file=sys.stderr)
        return 2
    print(json.dumps({"verdict": overall, "counts": summary, "out": str(out)}, ensure_ascii=False))
    return 0


def plan(args) -> int:
    doc = {
        "schema": "p10-restore-plan-v1",
        "generatedAt": datetime.now(timezone.utc).isoformat(timespec="seconds"),
        "observableCriterion": CRITERION,
        "steps": [
            {"step": 1, "action": "开窗（开关开）",
             "command": "pwsh -File scripts/observability/p10-dual-stack-window.ps1 -Mode window -ConfirmRun -LegacyJar <jar> -FixtureDataset <dataset> -CaptureDom",
             "artifacts": ["evidence/dom/*.json", "captures/legacy-chat-balance*.json", "captures/jiuwen-chat-balance*.sse"]},
            {"step": 2, "action": "固定请求采集（同一问句、同一 session 前缀）",
             "artifacts": ["captures/*-chat-*.{json,sse}"]},
            {"step": 3, "action": "回收本窗进程（逐 PID 记录后停止自家进程）",
             "artifacts": ["evidence/recycle-receipt.json"]},
            {"step": 4, "action": "开窗（开关关）",
             "command": "pwsh -File scripts/observability/p10-dual-stack-window.ps1 -Mode window -ConfirmRun -SwitchOff -LegacyJar <jar>",
             "note": "不传 -FixtureDataset；进程环境 P10_FIXTURE_ENABLED=false（见 owners.json envWitness）"},
            {"step": 5, "action": "同问句再采集一次",
             "artifacts": ["off-captures/*-chat-*.{json,sse}"]},
            {"step": 6, "action": "对照判定",
             "command": "python scripts/observability/p10_restore_proof.py --mode compare --on <captures> --off <off-captures>"},
        ],
        "probes": PROBES,
    }
    out = Path(args.out) if args.out else Path("tmp/test/p10-dual-stack-window-1108/restore/restore-plan.json")
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(json.dumps(doc, ensure_ascii=False, indent=2), encoding="utf-8")
    print(json.dumps({"mode": "plan", "out": str(out), "probes": len(PROBES)}, ensure_ascii=False))
    return 0


def selfcheck(args) -> int:
    out_dir = Path(args.out or "tmp/test/p10-dual-stack-window-1108/restore/selfcheck").resolve()
    out_dir.mkdir(parents=True, exist_ok=True)
    on_dir, off_dir = out_dir / "on", out_dir / "off"
    on_dir.mkdir(exist_ok=True)
    off_dir.mkdir(exist_ok=True)

    legacy_probe = PROBES[0]
    cases = [
        ("observable", '{"content":"总资产 12,345.67 可用余额 12,000.00"}', '{"content":"总资产 328,650.00"}', "OBSERVABLE"),
        ("identical_no_fixture", '{"content":"总资产 328,650.00"}', '{"content":"总资产 328,650.00"}', "NOT_OBSERVABLE"),
        ("identical_both_fixture", '{"content":"12,345.67"}', '{"content":"12,345.67"}', "NOT_OBSERVABLE"),
        ("on_not_wired", '{"content":"总资产 328,650.00"}', '{"content":"服务暂不可用"}', "FAIL_NOT_WIRED"),
        ("off_fallback_missing", "总资产 12345.67", "总资产 42.00", "NOT_OBSERVABLE"),
        ("numeric_substring", "总资产 912345.67", "总资产 328650.00", "FAIL_NOT_WIRED"),
    ]
    failures = []
    for name, on_text, off_text, expected in cases:
        (on_dir / f"legacy-chat-balance-{name}.json").write_text(on_text, encoding="utf-8")
        (off_dir / f"legacy-chat-balance-{name}.json").write_text(off_text, encoding="utf-8")
        got = judge(legacy_probe, on_text, off_text)["verdict"]
        if got != expected:
            failures.append({"case": name, "expected": expected, "got": got})
        print(f"[selfcheck] {name}: expected={expected} got={got} {'OK' if got == expected else 'MISMATCH'}")

    missing = judge(legacy_probe, None, "x")
    if missing["verdict"] != "NOT_RUN":
        failures.append({"case": "missing", "expected": "NOT_RUN", "got": missing["verdict"]})
    print(f"[selfcheck] missing: expected=NOT_RUN got={missing['verdict']} {'OK' if missing['verdict'] == 'NOT_RUN' else 'MISMATCH'}")

    result = {"schema": "p10-restore-selfcheck-v1", "out": str(out_dir),
              "cases": len(cases) + 1, "failures": failures, "verdict": "PASS" if not failures else "FAIL"}
    (out_dir / "selfcheck-result.json").write_text(json.dumps(result, ensure_ascii=False, indent=2), encoding="utf-8")
    print(json.dumps(result, ensure_ascii=False))
    return 0 if not failures else 1


def main() -> int:
    parser = argparse.ArgumentParser(description="P10 开关恢复证明")
    parser.add_argument("--mode", choices=["plan", "compare", "selfcheck"], default="plan")
    parser.add_argument("--on", default="")
    parser.add_argument("--off", default="")
    parser.add_argument("--out", default="")
    parser.add_argument("--run", default="", help="历史用法，两侧共用文件名过滤")
    parser.add_argument("--on-run", default="", help="开窗 runId")
    parser.add_argument("--off-run", default="", help="关窗 runId")
    parser.add_argument("--require-v2", action="store_true",
                        help="require a v2 ON receipt and recorded ON/OFF switches (compare only)")
    args = parser.parse_args()
    if args.mode == "compare":
        if not args.on or not args.off:
            print("ERROR compare 需要 --on 与 --off", file=sys.stderr)
            return 2
        return compare(args)
    if args.mode == "selfcheck":
        return selfcheck(args)
    return plan(args)


if __name__ == "__main__":
    sys.exit(main())
