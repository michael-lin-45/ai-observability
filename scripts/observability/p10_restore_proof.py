#!/usr/bin/env python3
"""P10 开关恢复证明（restore proof）：开关开/关两次采集的对照判定。

背景：上一轮「关窗后开关开/关输出相同」，无法据此证明开关生效，只能记 NOT_OBSERVABLE。
本脚本把判定标准写死成可复核的形式，避免再用「输出相同」当结论：

  可观测口径（OBSERVABLE）
    开关开：某个问答的输出里出现夹具期望值（如 12345.67）
    开关关：同一问答的输出里不出现该夹具值（回到内置演示值）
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
  selfcheck  用合成样例验证三种判定分支（不读真实采集件）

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


def sha256(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def read_text(path: Path) -> str:
    raw = path.read_text(encoding="utf-8", errors="replace")
    if path.suffix.lower() == ".sse":
        chunks = []
        for line in raw.splitlines():
            line = line.strip()
            if not line.startswith("data:"):
                continue
            payload = line[5:].strip()
            try:
                obj = json.loads(payload)
            except json.JSONDecodeError:
                continue
            if isinstance(obj, dict) and isinstance(obj.get("content"), str):
                chunks.append(obj["content"])
        return "\n".join(chunks) if chunks else raw
    try:
        obj = json.loads(raw)
        return json.dumps(obj, ensure_ascii=False)
    except json.JSONDecodeError:
        return raw


def find(captures: Path, patterns: list[str], run: str) -> Path | None:
    hits: list[Path] = []
    for pattern in patterns:
        hits.extend(sorted(captures.glob(pattern)))
    if run:
        hits = [p for p in hits if run in p.name]
    if not hits:
        return None
    return max(hits, key=lambda p: p.stat().st_size)


def contains(text: str, tokens: list[str]) -> list[str]:
    """金额做千分位归一后再匹配（12,345.67 与 12345.67 视为同一个值）。"""
    body = text.replace(",", "").replace("，", "")
    hits = []
    for token in tokens:
        if token.replace(",", "").replace("，", "") in body:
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
    if on_fix and not off_fix:
        identical = recorded["textsIdentical"]
        if identical:
            return {
                "verdict": "NOT_OBSERVABLE",
                "reasonCode": "IDENTICAL_TEXT",
                "reason": "开/关两次文本完全一致，无法用输出差异证明开关（需先排除采集串用同一份文件）",
                "evidence": recorded,
            }
        return {
            "verdict": "OBSERVABLE",
            "reason": "开窗输出夹具值、关窗不再输出夹具值，开关在输出层可区分",
            "evidence": recorded,
        }
    return {"verdict": "NOT_OBSERVABLE", "reasonCode": "UNCLASSIFIED", "reason": "未能归类", "evidence": recorded}


def compare(args) -> int:
    on_dir, off_dir = Path(args.on).resolve(), Path(args.off).resolve()
    for d in (on_dir, off_dir):
        if not d.is_dir():
            print(f"ERROR 采集目录不存在：{d}", file=sys.stderr)
            return 2
    probes = []
    for probe in PROBES:
        on_path = find(on_dir, probe["pattern"], args.run)
        off_path = find(off_dir, probe["pattern"], args.run)
        on_text = read_text(on_path) if on_path else None
        off_text = read_text(off_path) if off_path else None
        result = judge(probe, on_text, off_text)
        result.update({
            "id": probe["id"], "stack": probe["stack"], "question": probe["question"],
            "on": {"path": str(on_path) if on_path else None, "sha256": sha256(on_path) if on_path else None},
            "off": {"path": str(off_path) if off_path else None, "sha256": sha256(off_path) if off_path else None},
        })
        probes.append(result)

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
        "probes": probes,
        "summary": {"verdict": overall, "counts": summary, "note": "任一 probe 非 OBSERVABLE 时整体不能算恢复成立"},
    }
    out = Path(args.out) if args.out else on_dir / "restore-proof.json"
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(json.dumps(doc, ensure_ascii=False, indent=2), encoding="utf-8")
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
    parser.add_argument("--run", default="", help="只取文件名含该 runId 的采集件")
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
