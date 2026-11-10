#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""P10 双栈离线预检：只读合同、夹具与路径，不开栈、不监听端口、不启服务进程。

职责：
* 校验 `fixtures/p10_dual_stack_contract.json` 的同数据源标识、字段分区、允许差异与开栈前置清单；
* 复算 `fixture_file_sha256` 与夹具自引用摘要，确认夹具未被手改；
* 核对合同字段名与比较器实现常量一致（防止「表里写一套、代码跑另一套」）；
* `--check-ports` 只做一次 netstat 只读快照，不做绑定；
* `--launch` 一律拒绝：真实开栈入口本轮不实现，窗口由用户统一排期。

退出码：0 全部通过；1 有缺陷；2 输入不可读/无法解析。

用法：
  python -X utf8 test/observability/p10_offline_preflight.py \
      [--contract test/observability/fixtures/p10_dual_stack_contract.json] \
      [--run-root tmp/test/p10-window-A-<runId>] [--check-ports] [--out <json>]
"""

from __future__ import annotations

import argparse
import hashlib
import json
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "test" / "observability"))

from jiuwen_dual_stack_compare import (  # noqa: E402
    AMOUNT_FIELDS, DOM_FIELDS, RATE_FIELD, fixture_file_sha256, fixture_sha,
)

CONTRACT_SCHEMA = "p10-dual-stack-contract-v1"
PARTICIPATION_VALUES = {"fixture-fixed", "schema-probe", "runtime-evidence",
                        "recorded-not-compared"}
RULE_VALUES = {"exact", "fixture_equal", "intra_side_only", "decimal_equal_no_round",
               "decimal_equal_no_round_unit_normalized", "distinct",
               "whitespace_normalized_exact", "tolerance", "order_sensitive",
               "one_to_one_with_api", "intra_side_required",
               "intra_side_monotonic_per_request", "normalized_equal", "exact_count",
               "not_compared"}
# P05 最小字段契约 §2 的身份键集合；P10 合同不得少键，也不得把运行时 ID 当跨栈相等项。
P05_IDENTITY_KEYS = {"session_id", "turn_id", "request_id", "trace_id", "attempt_id",
                     "trace_sampled", "event_seq"}
FORBIDDEN_PORTS = {6379}


def _defect(code: str, detail: str, **extra) -> dict:
    return {"code": code, "detail": detail, **extra}


def _expand_ports(raw) -> set[int]:
    """'18500-18507' / '19190,19191' / 18411 → 端口集合；非法写法抛 ValueError。"""
    text = str(raw).strip()
    ports: set[int] = set()
    for token in text.split(","):
        token = token.strip()
        if not token:
            raise ValueError(f"空端口项: {raw!r}")
        if "-" in token:
            start, end = token.split("-", 1)
            low, high = int(start), int(end)
            if low >= high or high - low > 32:
                raise ValueError(f"端口区间非法: {token}")
            ports.update(range(low, high + 1))
        else:
            ports.add(int(token))
    return ports


def _port_snapshot() -> dict:
    try:
        output = subprocess.run(["netstat", "-ano"], capture_output=True, text=True,
                                timeout=20, check=False).stdout
    except (OSError, subprocess.SubprocessError) as error:
        return {"status": "NOT_RUN", "detail": str(error), "listeners": []}
    listeners = []
    seen = set()
    for line in output.splitlines():
        parts = line.split()
        if len(parts) >= 5 and parts[3].upper() == "LISTENING" and ":" in parts[1]:
            try:
                port = int(parts[1].rsplit(":", 1)[1])
            except ValueError:
                continue
            key = (port, parts[4])
            if key in seen:
                continue
            seen.add(key)
            listeners.append({"port": port, "pid": parts[4]})
    return {"status": "READONLY_SNAPSHOT", "listeners": listeners}


def _memory_free_mb() -> dict:
    if sys.platform != "win32":
        return {"status": "NOT_RUN", "detail": "仅 Windows 读取"}
    try:
        import ctypes

        class MemoryStatusEx(ctypes.Structure):
            _fields_ = [("dwLength", ctypes.c_ulong), ("dwMemoryLoad", ctypes.c_ulong),
                        ("ullTotalPhys", ctypes.c_ulonglong), ("ullAvailPhys", ctypes.c_ulonglong),
                        ("ullTotalPageFile", ctypes.c_ulonglong), ("ullAvailPageFile", ctypes.c_ulonglong),
                        ("ullTotalVirtual", ctypes.c_ulonglong), ("ullAvailVirtual", ctypes.c_ulonglong),
                        ("ullAvailExtendedVirtual", ctypes.c_ulonglong)]

        status = MemoryStatusEx()
        status.dwLength = ctypes.sizeof(MemoryStatusEx)
        if not ctypes.windll.kernel32.GlobalMemoryStatusEx(ctypes.byref(status)):
            return {"status": "NOT_RUN", "detail": "GlobalMemoryStatusEx 失败"}
        return {"status": "READONLY_SNAPSHOT",
                "totalMB": int(status.ullTotalPhys // (1024 * 1024)),
                "freeMB": int(status.ullAvailPhys // (1024 * 1024))}
    except Exception as error:  # noqa: BLE001 - 只记录，不改变判定
        return {"status": "NOT_RUN", "detail": f"{type(error).__name__}: {error}"}


def check_contract(repo: Path, contract_path: Path, run_root: str | None,
                   check_ports: bool, load_report_dir: str | None = None) -> dict:
    defects: list[dict] = []
    contract: dict = {}
    try:
        contract = json.loads(contract_path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as broken:
        defects.append(_defect("CONTRACT_UNREADABLE", str(broken)))
        return {"verdict": "FAIL", "defects": defects, "contract": None}

    if contract.get("schema") != CONTRACT_SCHEMA:
        defects.append(_defect("CONTRACT_SCHEMA", f"期望 {CONTRACT_SCHEMA}，实际 {contract.get('schema')}"))
    if contract.get("case") != "FE-11":
        defects.append(_defect("CASE_MISMATCH", f"case={contract.get('case')}"))

    source = contract.get("sameDataSource") or {}
    fixture_decl = source.get("fixture") or {}
    fixture_path = repo / str(fixture_decl.get("path") or "")
    if not fixture_path.is_file():
        defects.append(_defect("FIXTURE_MISSING", str(fixture_path)))
        fixture_body = None
    else:
        actual_file_sha = fixture_file_sha256(fixture_path)
        if actual_file_sha != fixture_decl.get("fixtureFileSha256"):
            defects.append(_defect(
                "FIXTURE_REPIN_REQUIRED",
                "夹具文件字节与合同钉住摘要不一致；改夹具必须同批更新合同与定稿文档",
                pinned=fixture_decl.get("fixtureFileSha256"), actual=actual_file_sha))
        try:
            fixture_body = json.loads(fixture_path.read_text(encoding="utf-8"))
        except json.JSONDecodeError as broken:
            defects.append(_defect("FIXTURE_UNREADABLE", str(broken)))
            fixture_body = None

    if fixture_body is not None:
        declared_digest = fixture_body.get("sha256")
        if fixture_sha(fixture_body) != declared_digest:
            defects.append(_defect("FIXTURE_SELF_DIGEST", "自引用 sha256 与规范化摘要不符"))
        if declared_digest and fixture_decl.get("fixtureFileSha256") \
                and declared_digest == fixture_decl.get("fixtureFileSha256"):
            defects.append(_defect("DIGEST_CONFLATED", "文件字节哈希与规范化摘要被写成同一个值"))
        if fixture_body.get("fixtureId") != fixture_decl.get("fixtureId"):
            defects.append(_defect("FIXTURE_ID", f"fixtureId={fixture_body.get('fixtureId')}"))
        counts = fixture_decl.get("recordCount") or {}
        if counts.get("account") != 1 or counts.get("risk") != 1:
            defects.append(_defect("RECORD_COUNT_SHAPE", "account/risk 段计数声明应为 1"))
        if counts.get("products") != len(fixture_body.get("products") or []):
            defects.append(_defect("RECORD_COUNT_PRODUCTS",
                                   f"声明 {counts.get('products')}，实际 {len(fixture_body.get('products') or [])}"))

    identities = source.get("identities") or []
    ids = {item.get("id") for item in identities}
    for required in ("fixture_file_sha256", "fixture_dataset_id", "record_count",
                     "compare_normalized_digest", "round_run_id", "release_binding"):
        if required not in ids:
            defects.append(_defect("IDENTITY_MISSING", required))
    for item in identities:
        if not item.get("how"):
            defects.append(_defect("IDENTITY_NO_METHOD", str(item.get("id"))))
        if item.get("id") == "compare_normalized_digest" and not item.get("notForSameSource"):
            defects.append(_defect("DIGEST_ROLE", "compare_normalized_digest 未标 notForSameSource"))
        if item.get("id") == "fixture_file_sha256" and item.get("notForSameSource"):
            defects.append(_defect("DIGEST_ROLE", "fixture_file_sha256 被错标为不作为同源判据"))

    loading = source.get("datasetLoading") or {}
    if not loading.get("finding"):
        defects.append(_defect("DATASET_FINDING_MISSING", "未记录数据源分歧事实"))
    if loading.get("decision") != "load-fixture":
        defects.append(_defect("DATASET_DECISION", f"方案 A 未定稿: decision={loading.get('decision')}"))
    if not loading.get("decidedAt") or not loading.get("decisionEvidence"):
        defects.append(_defect("DATASET_DECISION_EVIDENCE", "定案缺日期或依据"))
    boundary = loading.get("expectationBoundary") or {}
    if boundary.get("rule") != "预期只从夹具取":
        defects.append(_defect("EXPECTATION_BOUNDARY", "未写死「预期只从夹具取」"))
    if boundary.get("allowedSources") != ["test/observability/fixtures/jiuwen_dual_stack_fixture.json"]:
        defects.append(_defect("EXPECTATION_SOURCE", f"预期来源应唯一为夹具: {boundary.get('allowedSources')}"))
    if len(boundary.get("forbidden") or []) < 4:
        defects.append(_defect("EXPECTATION_FORBIDDEN", "禁止回填/反推/同错认绿至少 4 条"))
    plan = loading.get("loadPlan") or {}
    for stack in ("legacy", "jiuwen"):
        entry = plan.get(stack) or {}
        for key in ("artifactPath", "receiptPath", "loader", "readBack",
                    "nonEmptyPolicy", "repeatPolicy", "atomicity", "mismatchGate"):
            if not entry.get(key):
                defects.append(_defect("LOAD_PLAN_INCOMPLETE", f"{stack} 缺 {key}"))
        if entry.get("mismatchGate", "").find("FIXTURE_LOAD_MISMATCH") < 0:
            defects.append(_defect("LOAD_GATE", f"{stack} 未把 FIXTURE_LOAD_MISMATCH 作为进门闸"))
    verification = loading.get("verification") or {}
    if verification.get("verdicts") != ["PASS", "FIXTURE_LOAD_MISMATCH"]:
        defects.append(_defect("LOAD_VERDICTS", "装载校验结论集必须为 PASS / FIXTURE_LOAD_MISMATCH"))
    if len(verification.get("fieldRules") or []) < 4:
        defects.append(_defect("LOAD_FIELD_RULES", "逐字段核验规则少于 4 条"))
    if verification.get("stackDbLoaded") is not False:
        defects.append(_defect("LOAD_SCOPE_CLAIM", "本轮不得声称栈内库已装载"))
    seams = loading.get("stackSeams") or []
    if not seams:
        defects.append(_defect("STACK_SEAM_MISSING", "未登记栈内库接缝缺口"))
    for seam in seams:
        if seam.get("status") not in {"seam-required", "mapping-gap", "implemented"}:
            defects.append(_defect("STACK_SEAM_STATUS", f"{seam.get('stack')}={seam.get('status')}"))
        if seam.get("status") != "implemented" and seam.get("approved") is True:
            defects.append(_defect("STACK_SEAM_UNVERIFIED", f"{seam.get('stack')} 标已批准但无实现"))
        if not seam.get("evidence"):
            defects.append(_defect("STACK_SEAM_EVIDENCE", f"{seam.get('stack')} 缺证据"))

    # ---- C22 接缝开关约束（默认关闭/只读/仅 tmp/test/收尾恢复）----
    toggle = loading.get("seamToggle") or {}
    if not toggle:
        defects.append(_defect("SEAM_TOGGLE_MISSING", "缺 seamToggle 约束块"))
    else:
        if toggle.get("defaultEnabled") is not False:
            defects.append(_defect("SEAM_TOGGLE_DEFAULT",
                                   f"开关默认必须为 false: {toggle.get('defaultEnabled')}"))
        if toggle.get("allowedRoot") != "tmp/test":
            defects.append(_defect("SEAM_TOGGLE_ROOT", f"数据目录根必须是 tmp/test: {toggle.get('allowedRoot')}"))
        if toggle.get("readOnly") is not True:
            defects.append(_defect("SEAM_TOGGLE_READONLY", "接缝必须声明只读"))
        if toggle.get("restoreOnTeardown") is not True:
            defects.append(_defect("SEAM_TOGGLE_RESTORE", "窗口收尾必须恢复 false"))
        if not toggle.get("evidence"):
            defects.append(_defect("SEAM_TOGGLE_EVIDENCE", "缺开关动作证据路径"))
        switch_names = toggle.get("switchNames") or {}
        for stack in ("legacy", "jiuwen"):
            if not switch_names.get(stack):
                defects.append(_defect("SEAM_TOGGLE_SWITCH", f"{stack} 缺开关名"))
        if len(toggle.get("forbidden") or []) < 3:
            defects.append(_defect("SEAM_TOGGLE_FORBIDDEN", "禁止项少于 3 条"))
        if not str(toggle.get("selfCheck") or "").strip():
            defects.append(_defect("SEAM_TOGGLE_SELFCHECK", "缺自证脚本路径"))
        elif not (repo / str(toggle.get("selfCheck"))).is_file():
            defects.append(_defect("SEAM_TOGGLE_SELFCHECK_MISSING", str(toggle.get("selfCheck"))))

    # ---- C23 窗口三段（开 → 对照 → 恢复）----
    phases = loading.get("windowPhases") or {}
    if not phases:
        defects.append(_defect("WINDOW_PHASES_MISSING", "缺 windowPhases 段"))
    else:
        declared = phases.get("phases") or []
        if declared != ["open", "compare", "restore"]:
            defects.append(_defect("WINDOW_PHASES_ORDER", f"阶段必须为 open/compare/restore: {declared}"))
        for key in ("enteredAt", "finishedAt", "switch", "compareItemsExecuted"):
            if key not in (phases.get("evidencePerPhase") or []):
                defects.append(_defect("WINDOW_PHASE_EVIDENCE", f"缺每阶段证据字段 {key}"))
        for key in ("readerLoaded", "originalLiteralsPresent", "fallbackBranchIntact"):
            if key not in (phases.get("restoreProofRequired") or []):
                defects.append(_defect("WINDOW_RESTORE_PROOF", f"恢复证明缺 {key}"))
        script = str(phases.get("script") or "")
        if not script or not (repo / script).is_file():
            defects.append(_defect("WINDOW_PHASES_SCRIPT_MISSING", script))
        if phases.get("windowMode") != "IMPLEMENTED_CONFIRM_REQUIRED":
            defects.append(_defect("WINDOW_MODE_STATUS", f"窗口模式必须为 IMPLEMENTED_CONFIRM_REQUIRED: {phases.get('windowMode')}"))
        launcher = str(phases.get("launcher") or "")
        if not launcher or not (repo / launcher).is_file():
            defects.append(_defect("WINDOW_LAUNCHER_MISSING", launcher))
        helpers = str(phases.get("launcherHelpers") or "")
        if helpers and not (repo / helpers).is_file():
            defects.append(_defect("WINDOW_LAUNCHER_HELPERS_MISSING", helpers))
        if phases.get("confirmSwitch") != "-ConfirmRun":
            defects.append(_defect("WINDOW_CONFIRM_SWITCH", str(phases.get("confirmSwitch"))))
        if phases.get("defaultStartsProcesses") is not False:
            defects.append(_defect("WINDOW_DEFAULT_STARTS", f"默认路径必须不起进程: {phases.get('defaultStartsProcesses')}"))
        selfcheck = str(phases.get("offlineSelfcheck") or "")
        if not selfcheck or not (repo / selfcheck).is_file():
            defects.append(_defect("WINDOW_SELFCHECK_MISSING", selfcheck))
        else:
            try:
                sc = json.loads((repo / selfcheck).read_text(encoding="utf-8"))
            except json.JSONDecodeError as exc:
                defects.append(_defect("WINDOW_SELFCHECK_BROKEN", str(exc)))
            else:
                if sc.get("verdict") != "SELFCHECK_PASS":
                    defects.append(_defect("WINDOW_SELFCHECK_VERDICT", str(sc.get("verdict"))))
                if sc.get("runtime") != "NOT_RUN":
                    defects.append(_defect("WINDOW_SELFCHECK_RUNTIME", str(sc.get("runtime"))))
        if phases.get("fe11") != "NOT_RUN":
            defects.append(_defect("WINDOW_FE11_STATUS", f"FE-11 未执行时必须为 NOT_RUN: {phases.get('fe11')}"))

    # ---- C24 进程级装载证据判据与对齐 ----
    stack_load = loading.get("processLoadEvidence") or {}
    if not stack_load:
        defects.append(_defect("STACK_LOAD_EVIDENCE_MISSING", "缺 processLoadEvidence 段"))
    else:
        if stack_load.get("schema") != "p10-stack-load-evidence-v1":
            defects.append(_defect("STACK_LOAD_SCHEMA", str(stack_load.get("schema"))))
        if list(stack_load.get("requiredCriteria") or []) != ["PL-1", "PL-2", "PL-3", "PL-4", "PL-5"]:
            defects.append(_defect("STACK_LOAD_CRITERIA", "判据必须为 PL-1..PL-5"))
        if stack_load.get("itemCount") != 24:
            defects.append(_defect("STACK_LOAD_ITEM_COUNT", f"itemCount 必须为 24: {stack_load.get('itemCount')}"))
        if stack_load.get("alignmentSource") != "load-report.json checkedFieldCount":
            defects.append(_defect("STACK_LOAD_ALIGNMENT", str(stack_load.get("alignmentSource"))))
        if stack_load.get("actualSource") != "PROCESS":
            defects.append(_defect("STACK_LOAD_SOURCE", "实际值必须来自 PROCESS"))
        if stack_load.get("syntheticVerdict") != "SELFCHECK_PASS":
            defects.append(_defect("STACK_LOAD_SYNTHETIC", "合成证据结论必须单列为 SELFCHECK_PASS"))
        if stack_load.get("runtime") != "NOT_RUN":
            defects.append(_defect("STACK_LOAD_RUNTIME", f"进程级装载未执行时必须为 NOT_RUN: {stack_load.get('runtime')}"))
        script = str(stack_load.get("script") or "")
        if not script or not (repo / script).is_file():
            defects.append(_defect("STACK_LOAD_SCRIPT_MISSING", script))
        template = str(stack_load.get("evidencePathTemplate") or "")
        if "<runId>" not in template or "<stack>" not in template:
            defects.append(_defect("STACK_LOAD_PATH_TEMPLATE", template))

    # ---- 字段分区 ----
    partitions = contract.get("partitions") or []
    partition_ids = [item.get("id") for item in partitions]
    if len(partition_ids) != len(set(partition_ids)):
        defects.append(_defect("PARTITION_DUPLICATE", str(partition_ids)))
    field_owner: dict[str, str] = {}
    compared_fields: dict[str, str] = {}
    for partition in partitions:
        partition_id = str(partition.get("id"))
        field_owner = {}
        if not partition.get("source") or not partition.get("comparator"):
            defects.append(_defect("PARTITION_INCOMPLETE",
                                   f"{partition.get('id')} 缺 source/comparator"))
        for group in partition.get("groups") or []:
            participation = group.get("participation")
            rule = group.get("rule")
            if participation not in PARTICIPATION_VALUES:
                defects.append(_defect("GROUP_PARTICIPATION", f"{group.get('id')}={participation}"))
            if rule not in RULE_VALUES:
                defects.append(_defect("GROUP_RULE", f"{group.get('id')}={rule}"))
            if participation == "recorded-not-compared" and rule != "not_compared":
                defects.append(_defect("GROUP_RULE_MISMATCH", f"{group.get('id')} 只记录却声明规则 {rule}"))
            fields = group.get("fields") or []
            if not fields:
                defects.append(_defect("GROUP_EMPTY", f"{group.get('id')} 无字段"))
            for field in fields:
                if field in field_owner:
                    defects.append(_defect("FIELD_DUPLICATE",
                                           f"{field} 在 {partition_id} 内同时属于 "
                                           f"{field_owner[field]} 与 {group.get('id')}"))
                field_owner[field] = str(group.get("id"))
                if participation != "recorded-not-compared":
                    compared_fields[f"{partition_id}:{field}"] = str(group.get("id"))

    # ---- 与比较器实现对齐（表不能脱离代码）----
    api_fields = set()
    for partition in partitions:
        if partition.get("id") == "api":
            for group in partition.get("groups") or []:
                api_fields.update(group.get("fields") or [])
    for field in AMOUNT_FIELDS:
        if field not in {name.split(".", 1)[-1] for name in api_fields}:
            defects.append(_defect("CONTRACT_CODE_DRIFT", f"比较器金额字段 {field} 未进合同 api 分区"))
    if not any(name.endswith(RATE_FIELD) for name in api_fields):
        defects.append(_defect("CONTRACT_CODE_DRIFT", f"缺收益率字段 {RATE_FIELD}"))
    missing_dom = [field for field in DOM_FIELDS
                   if field not in {name for name in api_fields} and field not in
                   {f for p in partitions if p.get("id") == "dom"
                    for g in p.get("groups") or [] for f in g.get("fields") or []}]
    if missing_dom:
        defects.append(_defect("CONTRACT_CODE_DRIFT", f"DOM 字段未覆盖: {missing_dom}"))

    # ---- 身份键 ----
    identity_partition = next((p for p in partitions if p.get("id") == "identity"), None)
    identity_fields = set()
    if identity_partition:
        for group in identity_partition.get("groups") or []:
            identity_fields.update(group.get("fields") or [])
    missing_keys = sorted(P05_IDENTITY_KEYS - identity_fields)
    if missing_keys:
        defects.append(_defect("IDENTITY_KEY_MISSING", ",".join(missing_keys)))
    runtime_group = None
    for partition in partitions:
        for group in partition.get("groups") or []:
            if group.get("id") == "runtimeIdentity":
                runtime_group = group
    if runtime_group is None:
        defects.append(_defect("RUNTIME_IDENTITY_GROUP", "缺 runtimeIdentity 组"))
    elif runtime_group.get("rule") != "intra_side_only":
        defects.append(_defect("RUNTIME_IDENTITY_RULE", runtime_group.get("rule")))

    # ---- 允许差异 ----
    allowed = contract.get("allowedDifferences") or []
    if not allowed:
        defects.append(_defect("ALLOWED_EMPTY", "必须显式列出允许差异"))
    for item in allowed:
        for key in ("id", "scope", "reason", "verification"):
            if not item.get(key):
                defects.append(_defect("ALLOWED_INCOMPLETE", f"{item.get('id')} 缺 {key}"))
        if item.get("ignoreField") is True:
            defects.append(_defect("ALLOWED_IGNORES_FIELD", f"{item.get('id')} 以忽略字段实现"))
        scope = str(item.get("scope"))
        if scope in field_owner and item.get("normalization") is not True:
            defects.append(_defect("ALLOWED_WITHOUT_NORMALIZATION",
                                   f"{item.get('id')} 作用在字段组 {scope} 却未声明归一化/容差依据"))
    never = contract.get("neverAllowed") or []
    if len(never) < 5:
        defects.append(_defect("NEVER_ALLOWED_THIN", "禁止项少于 5 条"))

    # ---- 开栈前置 ----
    ports = (contract.get("prelaunch") or {}).get("ports") or {}
    seen: dict[int, str] = {}
    for section in ("legacyStack", "jiuwenStack", "notStarted"):
        for item in ports.get(section) or []:
            try:
                expanded = _expand_ports(item.get("port"))
            except (TypeError, ValueError) as broken:
                defects.append(_defect("PORT_SYNTAX", f"{item.get('port')}: {broken}"))
                continue
            for port in sorted(expanded):
                if port in FORBIDDEN_PORTS:
                    defects.append(_defect("PORT_FORBIDDEN", f"{section} 声明了 {port}"))
                if port in seen:
                    defects.append(_defect("PORT_DUPLICATE", f"{port} 在 {seen[port]} 与 {section} 重复"))
                seen[port] = section
    shared = [item for item in (ports.get("jiuwenStack") or []) if item.get("sharedWithP05")]
    if not shared:
        defects.append(_defect("PORT_SHARED_MISSING", "未声明与 P05 共用端口"))
    if (contract.get("prelaunch") or {}).get("serialization") is None:
        defects.append(_defect("SERIALIZATION_MISSING", "缺串行约束"))

    directories = (contract.get("prelaunch") or {}).get("directories") or []
    paths = [item.get("path") for item in directories]
    if len(paths) != len(set(paths)):
        defects.append(_defect("DIR_DUPLICATE", str(paths)))
    if not any(str(path).endswith("/lock") for path in paths):
        defects.append(_defect("DIR_LOCK_MISSING", "缺窗口所有权锁目录"))
    for item in directories:
        if "tmp/test/" not in str(item.get("path")):
            defects.append(_defect("DIR_OUTSIDE_TMP", f"{item.get('path')} 不在 tmp/test"))
        if item.get("createOnly") is not True:
            defects.append(_defect("DIR_NOT_CREATE_ONLY", str(item.get("path"))))
    if not any(str(path).endswith("/m2") for path in paths):
        defects.append(_defect("DIR_PRIVATE_M2_MISSING", "缺私有 Maven 仓目录，构建会写用户 ~/.m2"))

    memory = (contract.get("prelaunch") or {}).get("memory") or {}
    thresholds = memory.get("thresholds") or {}
    before, after = thresholds.get("beforeWindowFreeMB"), thresholds.get("afterEachLayerFreeMB")
    if not isinstance(before, int) or not isinstance(after, int) or before <= after or after <= 0:
        defects.append(_defect("MEMORY_THRESHOLD", f"before={before} after={after}"))

    if run_root:
        root_path = Path(run_root)
        if not root_path.is_absolute():
            root_path = repo / root_path
        if root_path.exists():
            defects.append(_defect("RUN_DIR_EXISTS", f"create-only 拒绝复用: {root_path}"))
        elif "tmp/test/" not in str(root_path).replace("\\", "/"):
            defects.append(_defect("RUN_DIR_OUTSIDE_TMP", str(root_path)))

    snapshot = {"status": "NOT_RUN"}
    if check_ports:
        snapshot = _port_snapshot()
        if snapshot["status"] == "READONLY_SNAPSHOT":
            occupied = {item["port"] for item in snapshot["listeners"]}
            snapshot["declaredOccupied"] = sorted(occupied & seen.keys())
            snapshot["forbiddenOccupied"] = sorted(occupied & FORBIDDEN_PORTS)
            snapshot["p05SharedOccupied"] = sorted(
                occupied & {int(item["port"]) for item in shared
                            if str(item.get("port")).isdigit()})

    memory_snapshot = _memory_free_mb()
    if memory_snapshot.get("status") == "READONLY_SNAPSHOT" and isinstance(before, int):
        memory_snapshot["belowBeforeWindowThreshold"] = \
            memory_snapshot.get("freeMB", 0) < before

    load_reports = {"status": "NOT_RUN"}
    if load_report_dir:
        base = Path(load_report_dir)
        if not base.is_absolute():
            base = repo / base
        load_reports = {"status": "READONLY", "dir": str(base), "targets": {}}
        for stack in ("legacy", "jiuwen"):
            report_path = base / stack / "load-report.json"
            if not report_path.is_file():
                load_reports["targets"][stack] = {"status": "MISSING"}
                defects.append(_defect("FIXTURE_LOAD_MISMATCH",
                                       f"{stack} 缺装载校验报告: {report_path}"))
                continue
            try:
                payload = json.loads(report_path.read_text(encoding="utf-8"))
            except (OSError, json.JSONDecodeError) as broken:
                load_reports["targets"][stack] = {"status": "UNREADABLE"}
                defects.append(_defect("FIXTURE_LOAD_MISMATCH", f"{stack} 报告不可读: {broken}"))
                continue
            verdict = payload.get("verdict")
            load_reports["targets"][stack] = {
                "report": str(report_path), "verdict": verdict,
                "mismatchCount": payload.get("mismatchCount"),
                "checkedFieldCount": payload.get("checkedFieldCount"),
                "seamStatus": payload.get("seamStatus"),
            }
            if verdict != "PASS" or payload.get("mismatchCount") != 0:
                defects.append(_defect("FIXTURE_LOAD_MISMATCH",
                                       f"{stack} 装载校验非 PASS: {verdict} "
                                       f"mismatch={payload.get('mismatchCount')}"))
            fixture_sha_in_report = (payload.get("fixture") or {}).get("fixtureFileSha256")
            if fixture_sha_in_report != fixture_decl.get("fixtureFileSha256"):
                defects.append(_defect("FIXTURE_LOAD_MISMATCH",
                                       f"{stack} 报告夹具哈希与合同不一致"))

    return {
        "verdict": "FAIL" if defects else "PASS",
        "defects": defects,
        "contract": {
            "path": str(contract_path),
            "case": contract.get("case"),
            "fixtureFileSha256": fixture_decl.get("fixtureFileSha256"),
            "partitions": partition_ids,
            "comparedFieldCount": len(compared_fields),
            "allowedDifferenceCount": len(allowed),
        },
        "portSnapshot": snapshot,
        "memorySnapshot": memory_snapshot,
        "loadReports": load_reports,
        "runtime": "NOT_RUN",
    }


def main(argv=None):
    parser = argparse.ArgumentParser(description="P10 offline preflight")
    parser.add_argument("--contract", default=str(ROOT / "test" / "observability" / "fixtures"
                                                  / "p10_dual_stack_contract.json"))
    parser.add_argument("--repo", default=str(ROOT))
    parser.add_argument("--run-root", help="本轮 run 根目录；create-only 校验用")
    parser.add_argument("--check-ports", action="store_true", help="只读端口快照，不做绑定")
    parser.add_argument("--load-report", help="装载校验报告目录（含 legacy/jiuwen 子目录）")
    parser.add_argument("--launch", action="store_true", help="真实开栈；本轮不实现")
    parser.add_argument("--out", help="把预检摘要写入该 JSON 文件")
    args = parser.parse_args(argv)

    if args.launch:
        report = {"verdict": "FAIL", "runtime": "NOT_RUN",
                  "defects": [_defect("LAUNCH_NOT_IMPLEMENTED_OFFLINE_PREP",
                                      "离线准备轮不提供开栈入口；窗口由用户统一排期")]}
        body = json.dumps(report, ensure_ascii=False, indent=2)
        print(body)
        if args.out:
            Path(args.out).write_text(body, encoding="utf-8")
        return 1

    contract_path = Path(args.contract)
    if not contract_path.is_absolute():
        contract_path = Path(args.repo) / contract_path
    report = check_contract(Path(args.repo), contract_path, args.run_root, args.check_ports,
                            args.load_report)

    body = json.dumps(report, ensure_ascii=False, indent=2)
    if args.out:
        Path(args.out).write_text(body, encoding="utf-8")
    print(body)
    return 0 if report["verdict"] == "PASS" else 1


if __name__ == "__main__":
    sys.exit(main())
