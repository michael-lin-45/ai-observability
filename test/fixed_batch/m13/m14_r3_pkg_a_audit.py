"""M1.4-R3 Work Package A (A2 & A7): Pure read-only audit of historical R2-A runs, G1/G6 logs, native skips, build isolation, and secret_scan.

Strictly read-only against D:/m14obs/m14-r2a-20261224/ and repo sources.
Writes ONLY:
- docs/tests/observability/evidence/m14-r3-20261224/m14_r3_run_inventory.json
- docs/tests/observability/evidence/m14-r3-20261224/m14_r3_native_hygiene_audit.json
"""
import datetime as dt
import hashlib
import json
import re
from pathlib import Path

REPO = Path("D:/GitHub/ai-observability")
R2A = Path("D:/m14obs/m14-r2a-20261224")
REV14_JSON = Path("D:/CodexScratch/agent-insight-poc/整改规划/成果/04-跨线评审与总计划/14附件-M1.4-R2修订版A独立复核数据.json")
OUT_DIR = REPO / "docs/tests/observability/evidence/m14-r3-20261224"


def _sha256(p: Path) -> str:
    return hashlib.sha256(p.read_bytes()).hexdigest()


def _mtime_iso(p: Path) -> str:
    return dt.datetime.fromtimestamp(p.stat().st_mtime, dt.timezone(dt.timedelta(hours=9))).isoformat(timespec="seconds")


def _extract_last_error(log_path: Path) -> str:
    if not log_path.is_file():
        return "未留存"
    lines = [l.rstrip() for l in log_path.read_text(encoding="utf-8", errors="replace").splitlines() if l.strip()]
    if not lines:
        return "(空日志)"
    return " | ".join(lines[-3:])[:320]


def build_a2_run_inventory(rev14: dict) -> dict:
    runs_dir = R2A / "runs"
    exits_map = rev14["exits"]
    drivers_by_path = {d["path"]: d for d in rev14["drivers"]}
    metas = rev14["meta"]

    # Map top-level driver logs to their corresponding run directory & lineage
    driver_specs = [
        ("g1_driver", "runs/g1-fixed-pages", "G1", "g1_driver_2", "G1首次整批，main/full后因man_rev_by_sys同systemKey覆盖致SourceMismatchError退出1"),
        ("g1_driver_2", "runs/g1-fixed-pages-2", "G1", "g1_driver_partb_3", "G1第二次整批退出1（g1_driver_2.exit=1, g1.exit=1）；前段main(10视图)/full(10视图)及bankB冷读有独立原始DOM与网络可复核，尾段Part B在Redis DB6/超时断言失败，绝不得宣称整批通过"),
        ("g1_driver_partb", None, "G1-PartB", "g1_driver_partb_2", "无独立运行目录；Python SyntaxError(run_m14_g1_fixed_pages.py L136)立即退出1"),
        ("g1_driver_partb_2", "runs/g1-fixed-pages-partb-2", "G1-PartB", "g1_driver_partb_3", "Part B第2次退出1；RUN-001二次查询未命中redis-cache(OBS_METRIC_CACHE_OP_TIMEOUT/DB配置)"),
        ("g1_driver_partb_3", "runs/g1-fixed-pages-partb-3", "G1-PartB", None, "Part B第3次退出0（仅覆盖Part B自身：RUN-001真Java键、47改1隐藏恢复、DF/逆序/9轮；RUN-014错用旧名ai.agent.token.total.count已在A5纠偏）"),
        ("g2_driver", "runs/g2-006-clock-token", "G2", "g2_driver_2", "G2第1次退出1；/metrics/catalog缺?envelope=true致catalog_version断言失败"),
        ("g2_driver_2", "runs/g2-006-clock-token-2", "G2", "g2_driver_3", "G2第2次退出1；混淆manifest YAML文件摘要(b11c0258)与运行态header sourceSha256(13433b79)"),
        ("g2_driver_3", "runs/g2-006-clock-token-3", "G2", "g2_driver_4", "G2第3次退出1；m13_checkers窗口ISO字符串比较拒绝JS .000Z vs Python Z"),
        ("g2_driver_4", "runs/g2-006-clock-token-4", "G2", "g2_driver_5", "G2第4次退出1；BUS-015 sessions时间写成UTC而非Asia/Shanghai致control metric状态不匹配"),
        ("g2_driver_5", "runs/g2-006-clock-token-5", "G2", None, "G2第5次退出0；P011(12视图)与LocalPause/BUS-015可复用，P001首抓实为3且P006 WAL缺重启后新raw留B补验"),
        ("g3_driver", "runs/g3-admission", "G3", "g3_driver_2", "G3第1次退出1；Proto 2+1坏点写outcome=REJECTED回执，原断言误判bad_cnt==0"),
        ("g3_driver_2", "runs/g3-admission-2", "G3", None, "G3第2次退出0；四路3+2基础回执、CUMULATIVE 12与Proto 2+1可用，同源逻辑键全矩阵留C"),
        ("g4_driver", "runs/g4-tx-recovery", "G4", None, "G4唯一运行退出0；PLT-TC-024/025及INT-TC-008已由14号裁定PASS免重复，P021/022剩余冲突子项留C"),
        ("g5_driver", "runs/g5-status-ui", "G5", None, "G5唯一运行退出0；双序双语徽标及根OK子错API可复用，#7同对象因果/#11真503来源/四消费方成员留C"),
        ("g6_driver", "runs/g6-security-rollback", "G6", "g6_driver_2", "G6第1次退出1；m1-a双写者混放触发INVALID_INGEST_WRITER_BINDING早期启动失败"),
        ("g6_driver_2", "runs/g6-security-rollback-2", "G6", "g6_driver_3", "G6第2次退出1；SUPER_ADMIN绕过obs_user_system_scope致/admin/metric-rejections撤销仍200"),
        ("g6_driver_3", "runs/g6-security-rollback-3", "G6", "g6_driver_4", "G6第3次退出1；建DIAG_SCOPED角色SQL缺auth_role(system_role,version)非空列"),
        ("g6_driver_4", "runs/g6-security-rollback-4", "G6", "g6_driver_5", "G6第4次退出1；auth_role_permission列名应为permission_code"),
        ("g6_driver_5", "runs/g6-security-rollback-5", "G6", "g6_driver_6", "G6第5次退出1（L376 assert accepted==0失败）；根因已查明：发送user.email=sentinel_leak_check@secret.test，而IngestMaskingPolicy Tier-4明确不脱敏email(仅SECRET/NATIONAL_ID/PHONE/BANK_CARD)，故OtlpParserService.wouldMaskText返回false并accepted=1"),
        ("g6_driver_6", "runs/g6-security-rollback-6", "G6", None, "G6第6次退出0；改发手机哨兵user.contact=13800138999触发RESTRICTED_METRIC_FIELD(accepted=0、诊断拒绝账零泄露)，完成6包回退与W8 4态基线；事件8192B与三态回退补齐留C"),
    ]

    top_exits = {k: v for k, v in exits_map.items() if k.startswith("runs/") and "_driver" in k}
    assert len(top_exits) == 20, f"Expected 20 top driver exits, got {len(top_exits)}"
    zero_exits = sum(1 for v in top_exits.values() if v == 0)
    nonzero_exits = sum(1 for v in top_exits.values() if v != 0)
    assert (zero_exits, nonzero_exits) == (6, 14)

    batch_records = []
    for drv_name, run_rel, group, rerun_by, note in driver_specs:
        log_path = runs_dir / f"{drv_name}.log"
        exit_key = f"runs/{drv_name}.exit"
        exit_code = exits_map[exit_key]
        summary_rel = None
        summary_info = None
        dir_exit = None
        start_ts = "未留存"
        end_ts = _mtime_iso(log_path) if log_path.is_file() else "未留存"
        if run_rel is not None:
            run_dir = R2A / run_rel
            cands = list(run_dir.glob("*_summary.json"))
            if cands:
                summary_rel = f"{run_rel}/{cands[0].name}"
                summary_info = drivers_by_path.get(summary_rel)
            exit_cands = list(run_dir.glob("*.exit"))
            if exit_cands:
                dir_exit = exits_map.get(f"{run_rel}/{exit_cands[0].name}")
            rel_metas = [m for m in metas if m["file"].startswith(run_rel + "/")]
            if rel_metas:
                start_ts = min(m["start"] for m in rel_metas)
                end_ts = max(m["end"] for m in rel_metas)

        batch_records.append({
            "driverLog": f"runs/{drv_name}.log",
            "driverExitKey": exit_key,
            "driverExit": exit_code,
            "runDir": run_rel or "无（语法错误未建目录）",
            "dirExit": dir_exit,
            "group": group,
            "summaryPath": summary_rel or "未生成",
            "summarySha256": summary_info["sha256"] if summary_info else "未留存",
            "scriptSha256": summary_info["script"] if summary_info else "未留存",
            "scriptMatchesR2aDeliveryHead": summary_info["scriptMatchesHead"] if summary_info else False,
            "checkerMatchesR2aDeliveryHead": summary_info["checkerMatchesHead"] if summary_info else None,
            "uiMatchesR2aDeliveryHead": summary_info["uiMatchesHead"] if summary_info else None,
            "originalCliCommand": "未留存（历史R2-A汇总未落盘原始命令行；R3新驱动已补记录）",
            "startTime": start_ts,
            "endTime": end_ts,
            "rerunBy": rerun_by,
            "logTail": _extract_last_error(log_path),
            "lastValidAssertionAndAssessment": note,
        })

    # Verify summary count == 19 and matching delivery script count == 6
    matched_summaries = sum(1 for d in rev14["drivers"] if d["scriptMatchesHead"])
    assert len(rev14["drivers"]) == 19 and matched_summaries == 6

    g6_5_investigation = {
        "failedAttempt": "runs/g6-security-rollback-5 (g6_driver_5.exit=1, scriptSha256=b63513f3cebd4a3a305b838cc6c1251c906001887535f6a4d6de9b6cbf15427c)",
        "succeededAttempt": "runs/g6-security-rollback-6 (g6_driver_6.exit=0, scriptSha256=4794761ed03df0d6954d46d0d39c08ff57d95b206e168d311d3adb25126871b2)",
        "review15EvidenceQualification": {
            "C04_g6_5_directEvidence": "g6_driver_5.log (SHA-256 4cdaffb5…) 直接仅能证实 L376 合取断言 `assert st_sent == 200 and json.loads(body_sent).get('data', {}).get('accepted', 0) == 0` 失败；D 交付中登记的 G65S (4794761e…) 为交付头对比版，不替代第 5 次原运行脚本 b63513f3…，第 6 次不得倒填第 5 次。",
            "C05_g6_6_defectAndScope": "G66S L378 `.get('accepted', 0)` 将缺失 accepted 字段默认视作 0，已在本次 A 包改为 `chk.check_sentinel_rejection_envelope`（强求 HTTP 200、显式业务包络整数 accepted==0、显式持久化差集 0 与逐键拒因）；C05 末条严格限定为局部观察，不得外推为确证全介质零接纳或无泄露。",
            "verifiedUtf8BoundaryReuse": "04 在 15 号 §3 已独立复算 G6-6 六组完整码点前缀与摘要：operation_name 127/128/129B -> 留存 127/128/126B；display.name 255/256/257B -> 留存 255/256/256B（同输入同合同免重复，不外推首盘及全介质）；output_summary 511/512/513 仅有 HTTP 202/202/400 且驱动 L357/364 存在输入回填/写死持久数。",
        },
        "g6_5_codeMechanismNote": {"attributeKey": "user.email (per 7ca1e77b)", "attributeValue": "sentinel_leak_check@secret.test", "observedBehavior": "assert accepted==0 failed at L376"},
        "g6_6_payload": {"attributeKey": "user.contact", "attributeValue": "13800138999", "observedBehavior": "HTTP 200, accepted=0, rejected as RESTRICTED_METRIC_FIELD, 0 leak in /api/v1/admin/metric-rejections (local observation only)"},
        "rootCauseInSource": {
            "IngestMaskingPolicy.java": "L11-29 javadoc & ORDER = List.of(SECRET, NATIONAL_ID, PHONE, BANK_CARD): explicitly states 'Only phone, national id, bank card and API key material is rewritten. Names, addresses, emails and long order numbers stay intact.'",
            "OtlpParserService.java": "L521-535 rejectRestrictedMetricField() calls IngestMaskingPolicy.wouldMaskText(); L1526-1555 enforces 8192-byte sanitized single SpanEvent JSON limit -> 'otel.events' / 'EVENT_BYTE_LIMIT'.",
        },
        "boundaryConclusion": "G6-5首败直证为合取断言失败（代码机制上7ca1e77b使用Tier-4放行的email，不得以G6-6倒填G6-5）；G6-6 L378缺accepted默认0漏洞已在检查器闭合；C05末条仅作局部观察，不推断真实泄露亦不代替发前与全介质核查。",
    }

    return {
        "schemaVersion": "m1.4-r3-run-inventory.v1",
        "evidenceRoot": "D:/m14obs/m14-r2a-20261224",
        "counts": {
            "topDriverExitsTotal": 20,
            "topDriverExitsZero": zero_exits,
            "topDriverExitsNonZero": nonzero_exits,
            "groupSummariesTotal": len(rev14["drivers"]),
            "groupSummariesMatchingDeliveryHead": matched_summaries,
            "processMetasTotal": len(metas),
            "processMetasR2": sum(1 for m in metas if not m["w8"]),
            "processMetasW8": sum(1 for m in metas if m["w8"]),
            "processMetasExitZero": sum(1 for m in metas if m["exit"] == 0),
            "processMetasExitOne": sum(1 for m in metas if m["exit"] == 1),
            "h2DbsColdAuditedZero": len(rev14["dbReadbacks"]),
        },
        "coldReadSemanticsNote": "ColdReadCheck.java中可选业务表查询返回-1表示表不存在或未取得，绝不可作为零写入证明；权限三项(enabledUsers/systemScopes/allUserRoles)均为真实0/0/0。",
        "g6_5_sentinelInvestigation": g6_5_investigation,
        "batches": batch_records,
    }


def build_a7_native_hygiene_audit(rev14: dict) -> dict:
    # 1. Exact non-overlapping native counts (NEVER double-count targeted 76 into full 2607!)
    seven = rev14["seven"]
    all_be = rev14["all"]
    targeted_os = rev14["targeted"]
    before_os = rev14["before"]
    pair_alert = rev14["pair"]

    assert seven["runFailErrorSkip"] == [76, 0, 0, 4]
    assert all_be["runFailErrorSkip"] == [2607, 0, 0, 52]

    # Inspect exact frontend 4 it.todo lines
    fe_todos = []
    todo_file = REPO / "observability/frontend/src/pages/__tests__/traceProcessMaintenance.contract.test.jsx"
    for idx, line in enumerate(todo_file.read_text(encoding="utf-8").splitlines(), 1):
        if ".todo(" in line:
            fe_todos.append({
                "file": "observability/frontend/src/pages/__tests__/traceProcessMaintenance.contract.test.jsx",
                "line": idx,
                "title": line.strip(),
                "m1Applicability": "不属M1固定批/可观测主线（属M16/M17到期过程副本维护契约占位），保留todo不伪造PASS",
            })
    assert len(fe_todos) == 4

    # Audit all 9 skipped backend test classes from rev14['all']['selected'] (sum of skips == 52!)
    skipped_classes_spec = [
        {
            "class": "com.observability.ingest.MbankAliasOldConfigJarAcceptanceTest",
            "runFailErrorSkip": all_be["selected"]["com.observability.ingest.MbankAliasOldConfigJarAcceptanceTest"],
            "skipTrigger": "Assumptions.assumeTrue(LEGACY_CONTROL != null && freshJar != null) — 缺外部旧版对照JAR参数",
            "m1_86_87_applicability": "旧配置/别名JAR历史对照门，非M1.4-R3核心切片；r2候选JAR摘要5a4a13d3已独立锁定",
            "equivalentEvidence": "m14-artifact-freeze.json 68文件哈希锁定 + IdentityIngestHttpAcceptanceTest(20/20)",
            "minimalEntryIfNeeded": "无需M1重跑；如需回归旧版别名兼容，提供LEGACY_CONTROL后单跑该类",
        },
        {
            "class": "com.observability.metrics.GenAiActualWireFactTest",
            "runFailErrorSkip": all_be["selected"]["com.observability.metrics.GenAiActualWireFactTest"],
            "skipTrigger": "@EnabledIfSystemProperty(named='bank.genai.wire.fixture', matches='.+') — 需银行实际线源回放夹具",
            "m1_86_87_applicability": "属02/银行真实线源回放门（86 §8.7外部输入），非纯平台离线构建门",
            "equivalentEvidence": "平台侧由RawLlmLifecycleMetricFactTest(7/7)及G3/G1覆盖；银行线源归D与历史脱敏输入",
            "minimalEntryIfNeeded": "如02提供脱敏wire fixture，仅需 `-Dbank.genai.wire.fixture=<path> -Dtest=GenAiActualWireFactTest`",
        },
        {
            "class": "com.observability.metrics.RootTaskStartActualWireFactTest",
            "runFailErrorSkip": all_be["selected"]["com.observability.metrics.RootTaskStartActualWireFactTest"],
            "skipTrigger": "@EnabledIfSystemProperty(named='bank.run-start.wire.fixture', matches='.+')",
            "m1_86_87_applicability": "属银行真实线源回放门，不阻M1.4-R3平台离线/隔离补验",
            "equivalentEvidence": "平台生命周期解析由MetricQueryAdapterContractTest(23/23)+G3覆盖",
            "minimalEntryIfNeeded": "提供 `-Dbank.run-start.wire.fixture=<path>` 后定向单跑该类",
        },
        {
            "class": "com.observability.metrics.UserHandoffActualWireFactTest",
            "runFailErrorSkip": all_be["selected"]["com.observability.metrics.UserHandoffActualWireFactTest"],
            "skipTrigger": "@EnabledIfSystemProperty(named='bank.handoff.wire.fixture', matches='.+')",
            "m1_86_87_applicability": "属银行人工转接真实线源回放门，非M1固定批/Token核心切片",
            "equivalentEvidence": "平台准入与映射由FixedBatchQueryTest(17/17)+G3覆盖",
            "minimalEntryIfNeeded": "提供 `-Dbank.handoff.wire.fixture=<path>` 后定向单跑该类",
        },
        {
            "class": "com.observability.metrics.UserRequestActualWireFactTest",
            "runFailErrorSkip": all_be["selected"]["com.observability.metrics.UserRequestActualWireFactTest"],
            "skipTrigger": "@EnabledIfSystemProperty(named='bank.request.wire.fixture', matches='.+')",
            "m1_86_87_applicability": "属银行用户请求真实线源回放门，非纯平台构建门",
            "equivalentEvidence": "平台请求计量由G2/G1/G3覆盖；银行输入由历史脱敏输入复用",
            "minimalEntryIfNeeded": "提供 `-Dbank.request.wire.fixture=<path>` 后定向单跑该类",
        },
        {
            "class": "com.observability.process.ProcessExpiryContentHttpAcceptanceTest",
            "runFailErrorSkip": all_be["selected"]["com.observability.process.ProcessExpiryContentHttpAcceptanceTest"],
            "skipTrigger": "Assumptions.assumeTrue(input != null / cpFile != null) — 15项中11项已过，4项需隔离真实源回放输入或根测试classpath",
            "m1_86_87_applicability": "11项HTTP同源/跨系统权限与到期内容测试已全通过；4项跳过属M16外部真实源回放，不阻M1.4-R3",
            "equivalentEvidence": "同类11/15 HTTP验收方法已在7类定向与全量均通过",
            "minimalEntryIfNeeded": "无需M1补跑；若需M16实源回放，注入外部replay input单跑该类",
        },
        {
            "class": "com.observability.session.BankNativeMeterPipelineAcceptanceTest",
            "runFailErrorSkip": all_be["selected"]["com.observability.session.BankNativeMeterPipelineAcceptanceTest"],
            "skipTrigger": "Assumptions.assumeTrue(external != null) — 72项中62项已过，10项需外部owned meter/model pipeline实采输入",
            "m1_86_87_applicability": "62项平台原生活体管道已全通过；10项跳过依赖银行真实模型外部输入（受禁真实模型调用约束）",
            "equivalentEvidence": "同类62/72方法通过 + 历史脱敏银行A/B固定轨",
            "minimalEntryIfNeeded": "严禁为消SKIP新增真实模型调用；保留SKIP并单列",
        },
        {
            "class": "com.observability.session.SessionBusinessResultSourceHttpTest",
            "runFailErrorSkip": all_be["selected"]["com.observability.session.SessionBusinessResultSourceHttpTest"],
            "skipTrigger": "@EnabledIfSystemProperty(named='bank.business-result.vertical.enabled', matches='true')",
            "m1_86_87_applicability": "属银行纵向业务结果垂直联动开关门，非M1默认离线构建门",
            "equivalentEvidence": "G2已实证独立BUS-015(session-csat=0.5)在metric_fact故障前后保持FRESH",
            "minimalEntryIfNeeded": "无需M1重跑；如需银行垂直回归，传 `-Dbank.business-result.vertical.enabled=true` 单跑",
        },
        {
            "class": "com.observability.session.SessionOutboxWorkerHttpAcceptanceTest",
            "runFailErrorSkip": all_be["selected"]["com.observability.session.SessionOutboxWorkerHttpAcceptanceTest"],
            "skipTrigger": "Assumptions.assumeTrue(external != null) — 9项均需外部historical14/B1/B2/W3-2A/carrier中断清册",
            "m1_86_87_applicability": "属银行Outbox外部载体中断回放门（86 §8.7外部清册），非M1.4-R3核心切片",
            "equivalentEvidence": "平台会话事件幂等/冲突/终态由G4/G5及C-G4会话自身事件补验覆盖",
            "minimalEntryIfNeeded": "需02/载体提供对应外部manifest时定向单跑，不要求整仓重建",
        },
    ]
    total_skips_accounted = sum(c["runFailErrorSkip"][3] for c in skipped_classes_spec)
    assert total_skips_accounted == 52, f"Expected 52 skips across 9 classes, got {total_skips_accounted}"

    # Build isolation deviation (default target/ in backend_clean_package.log L37418)
    build_isolation_deviation = {
        "logPath": "D:/m14obs/m14-r2a-20261224/build/backend_clean_package.log",
        "logLine": 37418,
        "observedPath": "D:/GitHub/ai-observability/observability/backend/target/observability-backend-0.0.1-SNAPSHOT.jar",
        "deviationDescription": "R2-A全量打包执行 `mvn -o clean package` 时未将 `-Dproject.build.directory` 重定向至新运行根，直接写入仓内默认 target/ 目录。",
        "verifiedExclusivityAndBinding": {
            "singleExclusiveBuilder": True,
            "sourceCommit": "7ca1e77b5f01b4d96cffd05eca03e59e81bd4fc2",
            "builtJarSha256": rev14["freeze"]["jarSha256"],
            "matchesFrozenR2": rev14["builtJarMatch"],
            "command": "mvn -o clean package",
            "rebuildRequired": False,
        },
    }

    # Secret scan exact inventory from rev14 (28 hits in f232ed5a and 9de33783; NO self-waiving!)
    def _parse_hits(hit_list: list[str]) -> list[dict]:
        parsed = []
        for h in hit_list:
            m = re.match(r"^(.+?):(\d+)\s+\[([^\]]+)\]$", h.strip())
            if m:
                fp, ln, rule = m.group(1).replace("\\", "/"), int(m.group(2)), m.group(3)
                is_test_only = fp.startswith("observability/backend/src/test/") or fp.startswith("test/")
                parsed.append({
                    "file": fp, "line": ln, "rule": rule,
                    "scope": "test-fixture-or-driver" if is_test_only else "OTHER_CHECK_REQUIRED",
                    "waivedBy05": False,
                })
        return parsed

    hits_f232 = _parse_hits(rev14["secretScan"]["f232ed5a"]["hits"])
    hits_9de3 = _parse_hits(rev14["secretScan"]["9de33783"]["hits"])
    assert len(hits_f232) == 28 and len(hits_9de3) == 28

    return {
        "schemaVersion": "m1.4-r3-native-hygiene-audit.v1",
        "nonOverlappingNativeSummary": {
            "onlineSnapshotPreFix": {"classes": before_os["classes"], "run": 7, "passed": 5, "failed": 2, "errors": 0, "skipped": 0, "log": before_os["path"]},
            "onlineSnapshotPostFix": {"classes": targeted_os["classes"], "run": 24, "passed": 24, "failed": 0, "errors": 0, "skipped": 0, "log": targeted_os["path"]},
            "alertPairPreFix": {"classes": pair_alert["classes"], "run": 32, "passed": 31, "failed": 1, "errors": 0, "skipped": 0, "log": pair_alert["path"]},
            "sevenTargetedClasses": {"classes": seven["classes"], "run": 76, "passed": 72, "failed": 0, "errors": 0, "skipped": 4, "skipDetail": "全部4跳过均属ProcessExpiryContentHttpAcceptanceTest", "log": seven["path"]},
            "backendFullCleanPackage": {"classes": all_be["classes"], "run": 2607, "passed": 2555, "failed": 0, "errors": 0, "skipped": 52, "duration": "22m04s", "log": all_be["path"]},
            "frontendVitest": {"files": 163, "total": 1578, "passed": 1574, "failed": 0, "todo": 4, "durationSec": 294.74, "retryTestNote": "AIInsightsPage.retry.test.jsx未改代码原样通过；历史首败原因未获确定性证明，不归为确定资源争用", "log": "build/frontend_vitest.log"},
        },
        "skippedClasses9Audit": skipped_classes_spec,
        "frontendTodos4Audit": fe_todos,
        "buildIsolationDeviation": build_isolation_deviation,
        "historicalSecretScan": {
            "policy": "严格不自批豁免；仅作脱敏定位与规则分列，由04独立复核处置",
            "f232ed5a_to_f849e191": {"exit": 1, "filesScanned": 25, "hitCount": len(hits_f232), "hits": hits_f232},
            "9de33783_to_f849e191": {"exit": 1, "filesScanned": 32, "hitCount": len(hits_9de3), "hits": hits_9de3},
        },
    }


def main() -> int:
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    rev14 = json.loads(REV14_JSON.read_text(encoding="utf-8"))
    inv = build_a2_run_inventory(rev14)
    hyg = build_a7_native_hygiene_audit(rev14)
    (OUT_DIR / "m14_r3_run_inventory.json").write_text(json.dumps(inv, indent=2, ensure_ascii=False) + "\n", encoding="utf-8", newline="\n")
    (OUT_DIR / "m14_r3_native_hygiene_audit.json").write_text(json.dumps(hyg, indent=2, ensure_ascii=False) + "\n", encoding="utf-8", newline="\n")
    print(f"R3_AUDIT_OK batches={len(inv['batches'])} metas={inv['counts']['processMetasTotal']} dbs={inv['counts']['h2DbsColdAuditedZero']} skips_accounted=52 fe_todos=4")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
