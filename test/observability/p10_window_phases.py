#!/usr/bin/env python3
"""P10 窗口三段执行器：开接缝 → 跑对照 → 恢复 false，每段落独立证据。

--mode offline（本轮可跑）用 JVM 读取器完成三段，可离线自检：
  1. open    开关置 true 并校验两栈读取器装载到夹具值
  2. compare 两栈读取结果与夹具逐字段对照（READER 级；FE-11 真实对照仍 NOT_RUN）
  3. restore 开关恢复 false，并证明行为回到原状（读取器不加载 + 原硬编码字面量在位）

--mode window 需要真实开窗批准与 launch 钩子；本脚本不内置启动命令，未接钩子一律拒绝，
避免被误当成「窗口已跑过」。

证据：tmp/test/p10-window-phases-1107/phase-evidence.json
退出码：0 三段全 PASS；1 有阶段失败；2 参数/环境错误或 window 模式被拒绝。
"""

from __future__ import annotations

import argparse
import hashlib
import json
import subprocess
import sys
from datetime import datetime, timezone
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import p10_seam_selfcheck as seam  # noqa: E402

REPO = seam.REPO
ALLOWED_ROOT = seam.ALLOWED_ROOT
WORK = REPO / "tmp" / "test" / "p10-window-phases-1107"
DATASET = WORK / "dataset" / "dataset.json"
OUT = WORK / "phase-evidence.json"
FIXTURE = seam.FIXTURE

# 每栈读取器字段数：account 4（balance/availableBalance/currency/accountLabel）+ 3 产品 × 6 = 22。
READER_FIELDS_PER_STACK = 22

ORIGINAL_LITERALS = {
    "legacy": {
        "markers": ['new BigDecimal("328650.00")', 'new BigDecimal("78650.00")', 'case "激进" ->'],
        "fallback": "if (p10Fixture != null)",
    },
    "jiuwen": {
        "markers": ["12800.50D", '"2.8%"', '"3.6%"'],
        "fallback": "if (fixture == null)",
    },
}


def now() -> str:
    return datetime.now(timezone.utc).isoformat(timespec="seconds")


def sha256_of(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def original_literals_state() -> dict:
    legacy = seam.read_text(seam.LEGACY_SERVICE)
    jiuwen = seam.read_text(seam.JIUWEN_TOOLS)
    state = {}
    for stack, spec in ORIGINAL_LITERALS.items():
        text = legacy if stack == "legacy" else jiuwen
        state[stack] = {
            "markers": {marker: (marker in text) for marker in spec["markers"]},
            "fallbackBranch": spec["fallback"] in text,
        }
    legacy_ok = all(state["legacy"]["markers"].values()) and state["legacy"]["fallbackBranch"]
    jiuwen_ok = all(state["jiuwen"]["markers"].values()) and state["jiuwen"]["fallbackBranch"]
    return {"stacks": state, "legacyOk": legacy_ok, "jiuwenOk": jiuwen_ok,
            "allOk": legacy_ok and jiuwen_ok}


def run_offline(work: Path, dataset: Path) -> tuple[list[dict], dict, list[str]]:
    fixture = json.loads(FIXTURE.read_text(encoding="utf-8"))
    phases: list[dict] = []
    failures: list[str] = []

    legacy_classes = seam.compile_pair(
        work, seam.LEGACY_HELPER, "WindowLegacy", "com.mobileagent.app.fixture.P10FixtureDataset",
        "classes-legacy"
    )
    jiuwen_classes = seam.compile_pair(
        work, seam.JIUWEN_HELPER, "WindowJiuwen", "com.openjiuwen.example.bankintent.agent.P10FixtureDataset",
        "classes-jiuwen"
    )
    dataset_sha = sha256_of(dataset)

    # ---------- 阶段 1：open ----------
    entered = now()
    problems: list[str] = []
    open_switch = {"legacy": True, "jiuwen": True, "source": "JVM 系统属性 / 环境变量"}
    legacy_on = seam.run_driver(
        legacy_classes, "WindowLegacy", ["configured"],
        props={"p10.fixture.enabled": "true", "p10.fixture.dataset-path": str(dataset)},
    )
    jiuwen_on = seam.run_driver(
        jiuwen_classes, "WindowJiuwen", ["configured"],
        env_extra={"P10_FIXTURE_ENABLED": "true", "P10_FIXTURE_DATASET": str(dataset)},
    )
    for name, payload in (("legacy", legacy_on), ("jiuwen", jiuwen_on)):
        if not payload.get("loaded"):
            problems.append(f"{name} 打开后未加载")
            continue
        problems.extend(f"{name}: {item}" for item in seam.compare_fixture(payload, fixture))
    phases.append({
        "phase": "open",
        "enteredAt": entered,
        "finishedAt": now(),
        "switch": open_switch,
        "dataset": {"path": str(dataset), "sha256": dataset_sha,
                    "insideTmpTest": True, "expectationSource": "fixture"},
        "checksExecuted": READER_FIELDS_PER_STACK * 2,
        "compareItemsExecuted": READER_FIELDS_PER_STACK * 2,
        "verdict": "PASS" if not problems else "FAIL",
        "detail": "; ".join(problems) or "两栈读取器打开后与夹具逐字段一致",
    })
    if problems:
        failures.extend(f"open: {item}" for item in problems)

    # ---------- 阶段 2：compare ----------
    entered = now()
    cross_problems: list[str] = []
    for key in ("balance", "availableBalance", "currency", "accountLabel"):
        if legacy_on.get(key) != jiuwen_on.get(key):
            cross_problems.append(f"{key} 两栈不一致：{legacy_on.get(key)} vs {jiuwen_on.get(key)}")
    legacy_products = legacy_on.get("products") or []
    jiuwen_products = jiuwen_on.get("products") or []
    if len(legacy_products) != len(jiuwen_products):
        cross_problems.append("产品条数两栈不一致")
    else:
        for index, (left, right) in enumerate(zip(legacy_products, jiuwen_products)):
            for key in ("id", "name", "currency", "minAmount", "annualRatePct", "risk"):
                if left.get(key) != right.get(key):
                    cross_problems.append(f"products[{index}].{key} 两栈不一致")
    phases.append({
        "phase": "compare",
        "enteredAt": entered,
        "finishedAt": now(),
        "switch": {"legacy": True, "jiuwen": True, "source": "同 open 阶段"},
        "scope": "READER_LEVEL",
        "expectedSource": "fixture",
        "checksExecuted": READER_FIELDS_PER_STACK * 2,
        "compareItemsExecuted": READER_FIELDS_PER_STACK * 2,
        "crossStackItemsExecuted": READER_FIELDS_PER_STACK,
        "fe11": "NOT_RUN",
        "verdict": "PASS" if not cross_problems else "FAIL",
        "detail": "; ".join(cross_problems) or "两栈读取器逐字段一致，且均与夹具一致（FE-11 真实对照未执行）",
    })
    if cross_problems:
        failures.extend(f"compare: {item}" for item in cross_problems)

    # ---------- 阶段 3：restore ----------
    entered = now()
    restore_problems: list[str] = []
    legacy_off = seam.run_driver(
        legacy_classes, "WindowLegacy", ["configured"],
        props={"p10.fixture.enabled": "false", "p10.fixture.dataset-path": str(dataset)},
    )
    jiuwen_off = seam.run_driver(
        jiuwen_classes, "WindowJiuwen", ["configured"],
        env_extra={"P10_FIXTURE_ENABLED": "false", "P10_FIXTURE_DATASET": str(dataset)},
    )
    for name, payload in (("legacy", legacy_off), ("jiuwen", jiuwen_off)):
        if payload.get("loaded") is not False:
            restore_problems.append(f"{name} 恢复后仍加载数据集")
        if payload.get("error"):
            restore_problems.append(f"{name} 恢复后报错：{payload.get('error')}")
    literals = original_literals_state()
    if not literals["allOk"]:
        restore_problems.append("恢复后原硬编码字面量/分支缺失")
    phases.append({
        "phase": "restore",
        "enteredAt": entered,
        "finishedAt": now(),
        "switch": {"legacy": False, "jiuwen": False, "source": "系统属性 / 环境变量均置 false"},
        "checksExecuted": 2 + sum(len(spec["markers"]) + 1 for spec in ORIGINAL_LITERALS.values()),
        "compareItemsExecuted": 0,
        "behaviorProof": {
            "readerLoaded": {"legacy": legacy_off.get("loaded"), "jiuwen": jiuwen_off.get("loaded")},
            "originalLiteralsPresent": literals["allOk"],
            "fallbackBranchIntact": literals["legacyOk"] and literals["jiuwenOk"],
            "rule": "恢复后行为回到原状 = 读取器不加载（走原分支）+ 原硬编码字面量与回退分支在位；两者缺一不可",
            "processLevel": "NOT_RUN（需开窗后对运行进程实测）",
        },
        "verdict": "PASS" if not restore_problems else "FAIL",
        "detail": "; ".join(restore_problems) or "开关恢复 false，读取器不加载，原字面量与回退分支在位",
    })
    if restore_problems:
        failures.extend(f"restore: {item}" for item in restore_problems)

    restore_proof = {
        "switchAfter": False,
        "readerLoaded": {"legacy": legacy_off.get("loaded"), "jiuwen": jiuwen_off.get("loaded")},
        "originalLiteralsPresent": literals["allOk"],
        "literals": literals["stacks"],
    }
    return phases, restore_proof, failures


def main() -> int:
    parser = argparse.ArgumentParser(description="P10 窗口三段执行器")
    parser.add_argument("--mode", choices=("offline", "window"), default="offline")
    parser.add_argument("--seed", default="",
                        help="可选：复制一份已装载的 dataset.json 到 tmp/test 再打开；缺省由夹具临时生成")
    parser.add_argument("--out", default=str(OUT))
    parser.add_argument("--confirm-run", action="store_true",
                        help="窗口模式显式确认；不传时只做离线校验，绝不起进程")
    parser.add_argument("--launcher", default="scripts/observability/p10-dual-stack-window.ps1")
    parser.add_argument("--run-id", default="")
    parser.add_argument("--fixture-dataset", default="")
    args = parser.parse_args()

    if args.mode == "window":
        # 窗口模式委托给启动器：默认只 validate（不起进程），只有 --confirm-run 才真开窗。
        launcher = Path(args.launcher)
        if not launcher.is_absolute():
            launcher = seam.REPO / launcher
        if not launcher.is_file():
            print(json.dumps({
                "status": "REFUSED", "code": "WINDOW_LAUNCHER_MISSING",
                "detail": f"启动器不存在：{launcher}",
            }, ensure_ascii=False))
            return 2
        cmd = ["pwsh", "-NoProfile", "-File", str(launcher), "-Mode", "window"]
        if args.run_id:
            cmd += ["-RunId", args.run_id]
        if args.fixture_dataset:
            cmd += ["-FixtureDataset", args.fixture_dataset]
        if not args.confirm_run:
            validate = ["pwsh", "-NoProfile", "-File", str(launcher), "-Mode", "validate"]
            proc = subprocess.run(validate, capture_output=True, text=True, encoding="utf-8")
            try:
                validation = json.loads(proc.stdout)
            except json.JSONDecodeError:
                validation = {"verdict": "UNPARSED", "raw": proc.stdout[:400]}
            print(json.dumps({
                "status": "REFUSED", "code": "WINDOW_CONFIRM_REQUIRED",
                "detail": "未传 --confirm-run：只做了启动器离线校验，未启动任何进程。",
                "launcherValidate": validation,
            }, ensure_ascii=False))
            return 2
        cmd.append("-ConfirmRun")
        proc = subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8")
        print(json.dumps({
            "status": "LAUNCHED" if proc.returncode == 0 else "FAILED",
            "exitCode": proc.returncode,
            "stdout": proc.stdout[-2000:],
            "stderr": proc.stderr[-2000:],
        }, ensure_ascii=False))
        return proc.returncode

    try:
        out_path = seam.ensure_inside_tmp_test(Path(args.out), "--out")
        work = seam.ensure_inside_tmp_test(WORK, "工作目录")
        materialized = False
        if args.seed:
            dataset = seam.ensure_inside_tmp_test(Path(args.seed), "--seed")
            if not dataset.is_file():
                raise seam.CheckError(f"数据集不存在：{dataset}")
        else:
            dataset = seam.ensure_inside_tmp_test(DATASET, "临时数据集")
            seam.materialize_dataset(dataset)
            materialized = True
    except seam.CheckError as exc:
        print(f"ERROR {exc}", file=sys.stderr)
        return 2

    work.mkdir(parents=True, exist_ok=True)
    try:
        phases, restore_proof, failures = run_offline(work, dataset)
    except seam.CheckError as exc:
        print(f"ERROR {exc}", file=sys.stderr)
        return 2

    verdict = "PASS" if not failures else "FAIL"
    evidence = {
        "schema": "p10-window-phases-v1",
        "mode": "offline",
        "createdAt": now(),
        "phases": phases,
        "restoreProof": restore_proof,
        "verdict": verdict,
        "failures": failures,
        "fe11": "NOT_RUN",
        "scopeLimit": "三段在 READER 级成立；真实栈进程与 FE-11 字段对照仍未执行（NOT_RUN），"
                      "不得把本证据当作窗口已通过。",
    }
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(evidence, ensure_ascii=False, indent=2), encoding="utf-8")

    if materialized:
        dataset.unlink(missing_ok=True)
        try:
            dataset.parent.rmdir()
        except OSError:
            pass

    for phase in phases:
        print(f"[{'PASS' if phase['verdict'] == 'PASS' else 'FAIL'}] {phase['phase']}: {phase['detail']}")
    print(f"verdict={verdict} failures={len(failures)} out={out_path}")
    return 0 if not failures else 1


if __name__ == "__main__":
    sys.exit(main())
