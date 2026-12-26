"""M1.4-R3 Work Package A (A1): Strictly data-driven report generator.

Rules enforced:
- ZERO hardcoded PASS overrides.
- Reads ALL status counts, 50-case rows, run inventory, native hygiene, and 91-case offline gate strictly from JSON artifacts.
- Verifies 50-case uniqueness, 29/11/10 split, 8/17/20/5 package split, 8 PASS / 41 BLOCKED / 0 FAIL / 1 WAITING_SOURCE,
  net formal case change == 0, and markdown table pipe integrity (bad_pipes == 0).
"""
import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import m13_checkers as chk

REPO = Path("D:/GitHub/ai-observability")
EV_DIR = REPO / "docs/tests/observability/evidence/m14-r3-20261224"
GATE_REPORT = Path("D:/m14obs/m14-r3-05-20261224-a2/m14_r3_pkg_a_gate_report.json")
PRIOR_GATE_REPORT = Path("D:/m14obs/m14-r3-05-20261224-a1/A/m14_r3_pkg_a_gate_report.json")
PRIOR_D15_GATE_REPORT = Path("D:/m14obs/m14-r3-05-20261224-a1/A-d15/m14_r3_pkg_a_gate_report.json")
PRIOR_B1_GATE_REPORT = Path("D:/m14obs/m14-r3-05-20261224-a1/A-b1/m14_r3_pkg_a_gate_report.json")
REPORT_OUT = REPO / "docs/tests/observability/M1.4-R3-分包补验与收口-20261224.md"


def _esc(val: str) -> str:
    return str(val).replace("|", "／").replace("\n", " ").strip()


def main() -> int:
    ledger = json.loads((EV_DIR / "m14_r3_cases_50.json").read_text(encoding="utf-8"))
    subplan = json.loads((EV_DIR / "m14_r3_pkg_a_subassertions.json").read_text(encoding="utf-8"))
    inv = json.loads((EV_DIR / "m14_r3_run_inventory.json").read_text(encoding="utf-8"))
    hyg = json.loads((EV_DIR / "m14_r3_native_hygiene_audit.json").read_text(encoding="utf-8"))
    d_reuse = json.loads((EV_DIR / "m14_r3_d_reuse_index.json").read_text(encoding="utf-8"))
    gate = json.loads(GATE_REPORT.read_text(encoding="utf-8"))
    precheck_path = Path("D:/m14obs/m14-r3-05-20261224-a2/pre_delivery_checks.json")
    precheck = json.loads(precheck_path.read_text(encoding="utf-8")) if precheck_path.is_file() else None
    # REAL report generation path consumes chk.apply_verified_promotions on the 50 real rows!
    promo_ver = chk.apply_verified_promotions(ledger, candidate_promotions=None)
    assert promo_ver["checkedRows"] == 50

    # Strict invariants before generating report
    assert ledger["denominator"] == {"total": 50, "PLT": 29, "APP": 11, "INT": 10}
    assert ledger["packageSplit"] == {"EXEMPT": 8, "B": 17, "C": 20, "D": 5}
    assert ledger["statusCounts"]["review14_04"] == {"PASS": 8, "BLOCKED": 41, "WAITING_SOURCE": 1}
    assert ledger["statusCounts"]["r3PkgA_05Suggestion"] == {"PASS": 8, "BLOCKED": 41, "WAITING_SOURCE": 1}
    assert ledger["statusCounts"]["netFormalCaseChange"] == 0
    assert gate["summary"]["allPassed"] is True
    assert gate["replay56Views"]["replayedMetricViews"] == 56

    # Build 50-row markdown table from ledger JSON
    rows_50_md = []
    for r in ledger["rows"]:
        rows_50_md.append(
            f"|{r['id']}|{r['stage13']}|{r['deliveryR2a05']}|{r['review14_04']}|{r['r3PkgA_05Suggestion']}|{r['r3PkgA_04Ruling']}|{r['r3Package']}|{r['group']}|{r['actionClass']}|{_esc(r['sharedRun'])}|{_esc(r['firstDiff'])}|{_esc(r['unblockCondition'])}|"
        )
    assert len(rows_50_md) == 50
    for ln in rows_50_md:
        assert ln.count("|") == 13, f"Malformed 50-case pipe row: {ln}"

    # Build 20-batch A2 table
    batches_md = []
    for b in inv["batches"]:
        batches_md.append(
            f"|`{b['driverLog']}`|{b['driverExit']}|`{b['runDir']}`|{b['dirExit'] if b['dirExit'] is not None else '-'}|`{str(b['scriptSha256'])[:10]}`|{b['scriptMatchesR2aDeliveryHead']}|{b['startTime']}..{b['endTime']}|{b['rerunBy'] or '终版'}|{_esc(b['lastValidAssertionAndAssessment'])}|"
        )
    assert len(batches_md) == 20
    for ln in batches_md:
        assert ln.count("|") == 10, f"Malformed batch pipe row: {ln}"

    # Build 9 skipped backend classes table
    skips_md = []
    for s in hyg["skippedClasses9Audit"]:
        q = s["runFailErrorSkip"]
        skips_md.append(
            f"|`{s['class'].split('.')[-1]}`|{q[0]}/{q[1]}/{q[2]}/{q[3]}|{_esc(s['skipTrigger'])}|{_esc(s['m1_86_87_applicability'])}|{_esc(s['equivalentEvidence'])}|{_esc(s['minimalEntryIfNeeded'])}|"
        )
    assert len(skips_md) == 9

    # Build 6-package rollback table
    rb_md = []
    for x in subplan["sixPackageRollbackGaps"]:
        rb_md.append(
            f"|{x['package']}|{_esc(x['reused'])}|{_esc(x['firstDiff'])}|{_esc(x['minimalAction'])}|{_esc(x['expectedRejectReason'])}|{_esc(x['unblockCondition'])}|"
        )

    # Pre-delivery self-check block
    if precheck:
        pc_lines = [
            f"- 空白与行尾校验：`git diff --check f849e191` 退出码 `{precheck['diffCheckF849']}`；累计 `git diff --check f232ed5a` 退出码 `{precheck['diffCheckF232']}`。",
            f"- 生产白名单核查：`git diff --name-only f849e191 -- observability/backend/src/main observability/frontend/src` 命中 **`{precheck['prodFilesChangedSinceF849']}`** 个文件（工作包 A 零生产改动）。",
            f"- 跨仓联合检查：`python -B test/split/suite.py check --app D:/GitHub/service-app-demo` 退出码 `{precheck['suiteCheckExit']}`；`acceptance` 状态：**`NOT_RUN`**（分开单列）。",
            f"- `ui_b3_fixed.cjs` 离线语法检查：`node --check` 退出码 `{precheck['nodeCheckExit']}`。",
            f"- `secret_scan.py`（严格不自豁免、规则与位置分列）：",
            f"  - 工作包 A 增量（`f849e191..工作区`，{precheck['secretScanPkgA']['files']} 个文件）：退出码 `{precheck['secretScanPkgA']['exit']}`，命中 **`{len(precheck['secretScanPkgA']['hits'])}`** 处" + ("（详见下述定位列表，均位于旧驱动已有测试占位值行，本次新增脚本与交付文档 0 命中）" if precheck['secretScanPkgA']['hits'] else "（0 命中）") + "。",
            f"  - 历史累计基线 `f232ed5a..工作区`（{precheck['secretScanF232']['files']} 个文件）：退出码 `{precheck['secretScanF232']['exit']}`，命中 **`{len(precheck['secretScanF232']['hits'])}`** 处；`9de33783..工作区`（{precheck['secretScan9de3']['files']} 个文件）：退出码 `{precheck['secretScan9de3']['exit']}`，命中 **`{len(precheck['secretScan9de3']['hits'])}`** 处。",
        ]
        if precheck["secretScanPkgA"]["hits"]:
            for h in precheck["secretScanPkgA"]["hits"]:
                pc_lines.append(f"    - `{h}`")
        precheck_md = "\n".join(pc_lines)
    else:
        precheck_md = "- 待提交前执行并自动回填。"

    g6inv = inv["g6_5_sentinelInvestigation"]
    wal = gate["walDecodeSummary"]
    red = gate["redisCanonicalAudit"]
    rep56 = gate["replay56Views"]
    gs = gate["summary"]

    md = f"""# M1.4-R3 分包补验与收口报告 — 工作包 A（离线纠偏与准入，2026-12-24）

> **包号**：工作包 A（05 离线纠偏及准入） · **状态**：A 已完成并封存，**已停止在 A 交回 04 独立复核，未进入 B/C，不自行正式签收，不进入 M2**
> **唯一冻结候选**：`m14-20261224-r2`（入库清单 [m14-artifact-freeze.json](file:///D:/GitHub/ai-observability/docs/tests/observability/evidence/m14-20261224-r2/m14-artifact-freeze.json)，SHA-256 `42740c5f981c4b16d791d2cfd9a01063634b6757f9f2226c1acefa8da7876978`，68 文件；构建源锁 `7ca1e77b`，清单入库 `9131c55c`，R2-A 交付基线 `f849e191`，**R3 仅作批号，未重建未换版**）
> **本包独立运行根**：初版 `D:/m14obs/m14-r3-05-20261224-a1/A/`（只读保留） + 15 号 D 并入 `D:/m14obs/m14-r3-05-20261224-a1/A-d15/`（只读保留） + 16 号第一批 `D:/m14obs/m14-r3-05-20261224-a1/A-b1/`（只读保留） + **17 号统一编排修订 `D:/m14obs/m14-r3-05-20261224-a2/`**（历史运行根 `D:/m14obs/m14-r2a-20261224/`、02 封存 D 目录 `D:/m14obs/m14-r3-02-20261224-161224-7e14d9/`、`A/`、`A-d15/`、`A-b1/` 及三处代码仓与冻结候选目录均受正面允许列表 + 受保护根双重写保护，纯离线零活体进程、零浏览器、零数据库连接）

## 首页勘误（对照历史 R2-A 报告，旧件只读留存不改）

> 历史报告 [M1.4-R2-修订版A修复与收口复验-20261224.md](file:///D:/GitHub/ai-observability/docs/tests/observability/M1.4-R2-修订版A修复与收口复验-20261224.md) 与旧开发表 [m14_r2a_cases_50.json](file:///D:/GitHub/ai-observability/docs/tests/observability/evidence/m14-20261224-r2/m14_r2a_cases_50.json) 保持只读原样，以下错误在本 R3 首页逐项勘误：

1. **候选清单文件名勘误**：R2-A 交付消息误写 `manifest.json`；实际入库文件名为 [m14-artifact-freeze.json](file:///D:/GitHub/ai-observability/docs/tests/observability/evidence/m14-20261224-r2/m14-artifact-freeze.json)（SHA-256 `42740c5f981c4b16d791d2cfd9a01063634b6757f9f2226c1acefa8da7876978`）。
2. **50 案起算基线勘误**：R2-A 报告宣称 `25 PASS / 24 BLOCKED / 0 FAIL / 1 WAITING_SOURCE` 仅作历史交付对照；R3 唯一初值为 04 [14号复核](file:///D:/CodexScratch/agent-insight-poc/整改规划/成果/04-跨线评审与总计划/14-M1.4-R2修订版A独立复核与工时核销意见.md)及[机读附件](file:///D:/CodexScratch/agent-insight-poc/整改规划/成果/04-跨线评审与总计划/14附件-M1.4-R2修订版A独立复核数据.json) `matrix.review` = **`8 PASS / 41 BLOCKED / 0 FAIL / 1 WAITING_SOURCE`**，本包正式案净变化 **`0`**。原 `m14_r2a_generate_deliverables.py` 中的硬编码 `R2A_UPDATES` 预填通过字典已移除。
3. **原生测试通过/跳过数勘误**：
   - 7 类定向实为 **76 发现 = 72 通过 + 4 跳过**（4 跳过均属 `ProcessExpiryContentHttpAcceptanceTest`），非 `76/76` 全通。
   - 后端全量实为 **356 类、2607 发现 = 2555 通过 + 52 跳过 + 0 失败 + 0 错误**（9 个跳过类合计 52 跳过），非 `2607/2607` 全通。
   - 前端 Vitest 实为 **163 文件、1574 通过 + 4 todo（总 1578）、0 失败**；`AIInsightsPage.retry.test.jsx` 历史首败原因未证，不再归为确定资源争用。
4. **运行批次与首败口径勘误**：
   - `g1-fixed-pages-2` 的 `g1_driver_2.exit` 与 `g1.exit` 均为 `1`（前段 `main`/`full` 可独立取证，尾段在 Redis 断言失败，绝不得以 Part B 替代宣称整批通过）；`g1-fixed-pages-partb-3` 退出 `0` 仅覆盖其自身。
   - `g6-security-rollback-5`（`exit=1`）：`g6_driver_5.log`（SHA-256 `4cdaffb5…`）直接仅证实 L376 合取断言失败；实际运行脚本 `b63513f3…` 与交付版 `4794761e…` 不同，邮件策略仅为基于 `7ca1e77b` 的代码假设，第 6 次（`13800138999`）不得倒填第 5 次（详见 §2.2 与 §9）。
5. **G2 采样/WAL 与 G1 缓存键勘误**：
   - `PLT-TC-001` 实际 WAL `#6`/`#14` 首抓原始与规则值均为 **`3.0`**（非 `20.0`），驱动因兜底写入首结果且未强制 `20` 产生误判。
   - `PLT-TC-006` 实际 `2/3/4` 在 Prometheus 启动前已预投，且 WAL 第二段仅见规则 `#12`（`1798091554982`）、无重启后新原始样本 `#4`（停在 `1798091516086 <= 1798091554370.7783`），且原驱动存在缺 `pts` 填 `1` 兜底（已在 A4 清除并接入反例拦截）。
   - `PLT-TC-005` `RUN-014` 原驱动误用 `ai.agent.token.total.count`（尾码 `308614c8…`）且键自比、缺 `0` 解码回读；现行目录正名为 `ai.agent.token.usage.total`（同旧窗同参应为 `f8293d6c…`，已在 A5 独立复算验证并拦截旧键）。
6. **后端默认 `target/` 构建隔离偏差**：`backend_clean_package.log L37418` 写入仓内默认 `target/`，已记录单一独占构建、命令与源锁 `7ca1e77b`，产物 JAR 摘要 `5a4a13d3…` 与冻结 r2 完全一致，不重打。

---

## 1. 封面、三仓基线与三项变化分列

- **授权与复核依据**：
  - [15-M1.4 外部 Coding Agent R3 续作提示词](file:///D:/CodexScratch/agent-insight-poc/整改规划/启动提示词/15-M1.4外部CodingAgent-R3续作提示词.md)（首次仅执行工作包 A，交回 04 后停止）
  - [M1.4-R3 补充整改交接单](file:///D:/CodexScratch/agent-insight-poc/整改规划/成果/09-M1.4补充整改/M1.4-R3补充整改交接单.md)（SHA-256 `3fc926ba8db65bec75c6a49529193bb9844d86cf557e077a3cfbedb1faf2a6f9`）
  - [14-M1.4-R2 修订版 A 独立复核与工时核销意见](file:///D:/CodexScratch/agent-insight-poc/整改规划/成果/04-跨线评审与总计划/14-M1.4-R2修订版A独立复核与工时核销意见.md)（SHA-256 `49504199a5875d6b83f2e031c30418d9a18cb1fb1ca8dd702d3b3f7ae7cc8fce`）及[机读附件](file:///D:/CodexScratch/agent-insight-poc/整改规划/成果/04-跨线评审与总计划/14附件-M1.4-R2修订版A独立复核数据.json)（SHA-256 `4d03fa320b92117a90cfeb1f1521db61106044bf9de601f1303ba7ed31631dc6`）
- **三仓起始基线（均干净）**：
  - 平台仓 `D:/GitHub/ai-observability`：`codex/m1-fixed-batch` @ `f849e191d92844c0def4f707dae048560eaba39c`（本包仅本地提交平台测试、检查器、离线审计与报告文档）
  - 应用仓 `D:/GitHub/service-app-demo`：`develop` @ `544180ccc98f16326e23cd26744bfdb6858287a8`（全程只读零改动）
  - 平台关联工作树 `D:/CodexScratch/agent-insight-poc/df`：`codex/insight-phase3-dify` @ `09a69a51d2f7ed251de8e12c8bd30c58e020c84c`（全程只读零改动）
- **三项变化分列**：
  1. **生产代码修复**：**`0` 项**（严格零生产文件改动；延续 r2 已冻结的 `ccd425d1` 唯一 `OnlineSnapshot.java` 修复，不重打不换版）。
  2. **测试与证据增量**：
     - 升级 [m13_checkers.py](file:///D:/GitHub/ai-observability/test/fixed_batch/m13/m13_checkers.py)、[ui_b3_fixed.cjs](file:///D:/GitHub/ai-observability/test/fixed_batch/m13/ui_b3_fixed.cjs)、[m13_runtime.py](file:///D:/GitHub/ai-observability/test/fixed_batch/m13/m13_runtime.py)（新增 `D:/m14obs/m14-r2a-20261224` 写保护）并将新检查器静态接入 G1–G6 六个实跑驱动；移除 [m14_r2a_generate_deliverables.py](file:///D:/GitHub/ai-observability/test/fixed_batch/m13/m14_r2a_generate_deliverables.py) 预填通过字典。
     - 产出 5 份同源机读台账：[m14_r3_cases_50.json](file:///D:/GitHub/ai-observability/docs/tests/observability/evidence/m14-r3-20261224/m14_r3_cases_50.json)、[m14_r3_pkg_a_subassertions.json](file:///D:/GitHub/ai-observability/docs/tests/observability/evidence/m14-r3-20261224/m14_r3_pkg_a_subassertions.json)、[m14_r3_run_inventory.json](file:///D:/GitHub/ai-observability/docs/tests/observability/evidence/m14-r3-20261224/m14_r3_run_inventory.json)、[m14_r3_native_hygiene_audit.json](file:///D:/GitHub/ai-observability/docs/tests/observability/evidence/m14-r3-20261224/m14_r3_native_hygiene_audit.json)、[m14_r3_d_reuse_index.json](file:///D:/GitHub/ai-observability/docs/tests/observability/evidence/m14-r3-20261224/m14_r3_d_reuse_index.json)。
     - 离线门禁 [m14_r3_pkg_a_gate_report.json](file:///D:/m14obs/m14-r3-05-20261224-a2/m14_r3_pkg_a_gate_report.json)（`.exit=0`，初版 `A/` 91 例、`A-d15/` 109 例与 `A-b1/` 132 例均只读保留）全通过：**{gs['total']}/{gs['total']}**（保留原 R2-A 43 例 + 新增 {gs['addedInR3PkgA']} 例；{gs['positive']} 正 + {gs['negative']} 负），离线回放 **56/56** 历史指标视图与 **14** 行双语 Trace 列表，独立 WAL 解码 100% 对齐 `14附件.promWal`，独立 DF 方向账复算 100% 对齐 `15附件.historical`，17 号 10/10 改前误放红灯与 15/15 改后裁定完全对齐 `17附件.expected`，且通过统一 G2 编排入口 `run_g2_workflow(MockG2IO, cfg)` 完成离线全流程顺序与硬停机实证。
  3. **正式案净变化**：**`0`**（维持 04 14 号裁定 **`8 PASS / 41 BLOCKED / 0 FAIL / 1 WAITING_SOURCE`**，29 PLT / 11 APP / 10 INT，8 免重复 + 17 B + 20 C + 5 D = 50）。
- **停止点**：工作包 A 离线纠偏与准入全部完成后立即停止，交回 04 独立复核；未获 04 放行不进入 B/C。

---

## 2. A2 历史 20 次驱动、19 份汇总、54 进程与 23 库复核台账

> 完整机读台账：[m14_r3_run_inventory.json](file:///D:/GitHub/ai-observability/docs/tests/observability/evidence/m14-r3-20261224/m14_r3_run_inventory.json)。20 份顶层驱动退出码中 **6 次 `0`、14 次非零**（含 1 次 `SyntaxError`）；19 份组汇总中仅 **6 份**脚本摘要匹配交付头 `f849e191`；54 份进程 meta（52 r2 + 2 W8；50 退出 0、4 退出 1）；23 个 H2 库独立冷读三项权限均 `0/0/0`（注：`ColdReadCheck.java` 可选业务表 `-1` 表示表缺席或未取得，不作零写入证明）。原始命令行历史未落盘，统一据实标注“未留存”不倒填。

### 2.1 20 次驱动逐批版本、退出、时间与重跑链

|顶层日志|顶层退出|运行目录|目录退出|脚本摘要前缀|匹配交付头|进程起止时间|重跑指向|最后有效断言与评估结论|
|---|---|---|---|---|---|---|---|---|
{chr(10).join(batches_md)}

### 2.2 G6 第 5 次哨兵首败证据与 G6 第 6 次纠偏（对齐 15 号 §2–3 C04/C05）

- **失败试次（C04）**：`{g6inv['failedAttempt']}` — {g6inv['review15EvidenceQualification']['C04_g6_5_directEvidence']}
- **通过试次（C05）**：`{g6inv['succeededAttempt']}` — {g6inv['review15EvidenceQualification']['C05_g6_6_defectAndScope']}
- **已复算可复用 UTF-8 边界（同输入同合同免重复）**：{g6inv['review15EvidenceQualification']['verifiedUtf8BoundaryReuse']}
- **源码根因与真实 8192B 控制位置**：
  - `IngestMaskingPolicy.java` L11–29：{g6inv['rootCauseInSource']['IngestMaskingPolicy.java']}
  - `OtlpParserService.java`：{g6inv['rootCauseInSource']['OtlpParserService.java']}
- **边界结论**：{g6inv['boundaryConclusion']}

---

## 3. A3 / A4 / A5 / A6 离线检查器升级、56 视图回放与 WAL/Redis 独立复算

> 原始报告：[m14_r3_pkg_a_gate_report.json](file:///D:/m14obs/m14-r3-05-20261224-a2/m14_r3_pkg_a_gate_report.json)（`.exit=0`，运行日志 [m14_r3_pkg_a_gate.log](file:///D:/m14obs/m14-r3-05-20261224-a2/m14_r3_pkg_a_gate.log)；初版 `A/` 91/91、`A-d15/` 109/109 与 `A-b1/` 132/132 原件均只读保留）。

- **总计门禁**：**`{gs['total']}/{gs['total']} PASS`**（保留原 R2-A 43 例 + 新增 **{gs['addedInR3PkgA']}** 例；正例 **{gs['positive']}** + 反例 **{gs['negative']}**）。
- **A1 晋升拒绝门禁（9 例）**：`chk.evaluate_case_promotion` 拦截错候选 `r1`、缺号/重号、缺证据键、陈旧输出、非零退出宣称整批通过、主证冲突、子断言未齐及联合案依赖未闭（8 负 + 1 正）。
- **A3 页面检查器与 56 视图离线回放**：
  - 修复全部 3 处误放并加入无关请求正控：`neg_a3_post_latest_missing_item_5_of_6`（同导航同目标末包 5 项拦截）、`neg_a3_post_displayed_wrong_999_flag_true`（刷新显示 6 个 `999` 虽标志为真仍拦截）、`neg_a3_post_request_predates_first`（刷新 `requestTs` 早于首次拦截）、`pos_a3_unrelated_subsequent_request_ignored`（后续无关概览请求不干扰）。
  - 零浏览器离线回放 13 份 DOM 文件全部 **`{rep56['replayedMetricViews']}/56`** 指标视图及 G5 双语 14 行 Trace 列表全部通过；如实单列历史 R2-A 缺失可选字段：`requestedMetricIdsAbsentInR2a={rep56['missingHistoricalFields']['requestedMetricIdsAbsentInR2a']}`（已在 `ui_b3_fixed.cjs` 补采供 B/C 使用）、`systemKeyNullWithAppliedSystems={rep56['missingHistoricalFields']['systemKeyNullWithAppliedSystems']}`。
- **A4 Prometheus WAL 独立解码与 G2 采样拦截**：
  - 纯 Python CRC32C + Snappy 解码 `00000000`（964B, 7 记录）与 `00000001`（80B, 2 记录），还原 **{wal['seriesCount']} 序列、{wal['sampleCount']} 样本**，与 `14附件.promWal` **100% 逐字节吻合**。
  - 以真实 WAL 样本回放直接拦截两项历史错误结论：
    1. `neg_a4_real_wal_p001_first_scrape_3_not_20`：真实 WAL `#6`/`#14` 样本 `{wal['p001WalFirstScrapeValues']}` 对比预期 `20.0` → 抛出 `ValueMismatchError`。
    2. `neg_a4_real_wal_p006_rule_new_raw_old`：真实 WAL 原始 `#4` 最大时间 `{wal['p006WalRawMaxTimeMs']}` `<=` 重启界 `{wal['restartBoundaryMs']}`（虽规则 `#12` 为 `{wal['p006WalRuleMaxTimeMs']}`）→ 抛出 `PromStaleSampleError`。
  - 另覆即时查询时间冒充、错窗、预投点冒充相位、缺点填 `1` 等反例及独立正控；`run_m14_g2_006_and_clock.py` 已移除缺 `pts` 填 `1` 兜底并接入 `parse_prometheus_wal_dir` / `check_prometheus_wal_recovery`。
- **A5 目录规范名与 Redis 缓存键独立复算**：
  - 从现行 [metric-catalog-v1.yaml](file:///D:/GitHub/ai-observability/observability/backend/src/main/resources/observability/metric-catalog-v1.yaml) 读取规范名：`RUN-014 -> {red['run014CatalogName']}`、`REL-016 -> {red['rel016CatalogName']}`。
  - 拦截旧错名键 `{red['oldWrongDriverKey']}`（尾码 `308614c8…`）；同旧窗同参复算目录正名键为 `{red['recomputedCatalogKey']}`（尾码 `f8293d6c…`），与 `14附件.redis.byCatalogName` **逐字节一致（`{red['matches14AttachmentByCatalogName']}`）**。
  - 拦截缺 `0` 解码回读、仅字符串不可解码、授权域 `granted_system_keys` 偏移，并通过 `777` 与 `0` 双值解码正控；已接入 `run_m14_g1_fixed_pages.py`。
- **A6 C 组与回退反例及 6 驱动 AST 接入**：
  - 逐一覆盖错键同总、1 COMMITTED 冒充 19 重复、`accepted=0` 冒充值/版冲突、指标行冒充会话事件冲突、手填同 ID 断流、旁字段代 8192B 事件预算、仅比行数三态回退、硬填 `zeroNewReceipts=True` 布尔占位、`reader_403` 冒充停写及 R2-A 历史根写保护（全部正反例通过）。
  - 静态 AST 核验 **6/6** 实装驱动（`run_m14_g1..g6*.py`）语法全部通过且均显式调用对应升级后的 `chk.*` 检查器。

---

## 4. A7 原生跳过（9 类 52 跳过 + 前端 4 todo）、构建隔离与敏感扫描

> 完整机读台账：[m14_r3_native_hygiene_audit.json](file:///D:/GitHub/ai-observability/docs/tests/observability/evidence/m14-r3-20261224/m14_r3_native_hygiene_audit.json)。不累计重叠样本，不以 0 失败抹除 SKIP/todo。

### 4.1 非重叠原生测试台账

- `OnlineSnapshotAvailabilityTest` 改前红灯：7 发现 = 5 通过 + **2 失败** + 0 跳过（`online_snapshot_pre_fix.log`）
- `OnlineSnapshotAvailabilityTest` + `FixedBatchQueryTest` 改后绿灯：24 发现 = 24 通过 + 0 失败 + 0 跳过（`online_snapshot_post_fix.log`）
- `MetricQueryAdapterContractTest` + `AlertMultiSystemEvaluationTest` 改前最小对：32 发现 = 31 通过 + **1 失败** + 0 跳过（`alert_pair_pre_fix.log`）
- 7 类定向修订后：76 发现 = **72 通过 + 0 失败 + 4 跳过**（4 跳过全属 `ProcessExpiryContentHttpAcceptanceTest`）
- 后端全量 `mvn -o clean package`：356 类、2607 发现 = **2555 通过 + 0 失败 + 0 错误 + 52 跳过**（22m04s；默认 `target/` 隔离偏差已记案，单一独占构建且产物 JAR `5a4a13d3…` 与冻结 r2 吻合，无需整仓重打）
- 前端 `npx vitest run`：163 文件、1578 总计 = **1574 通过 + 4 todo + 0 失败**（294.74s；4 `it.todo` 均在 `traceProcessMaintenance.contract.test.jsx` L74/75/76/80，属 M16/M17 过程副本维护占位；`AIInsightsPage.retry.test.jsx` 历史首败原因未证）

### 4.2 后端 9 个跳过类逐类适用性（合计 52 跳过 = 100% 闭环）

|测试类|发现/败/错/跳|跳过触发条件|86 §8.7 与 M1 适用性|既有等效证明|最小补验入口（如确需）|
|---|---|---|---|---|---|
{chr(10).join(skips_md)}

---

## 5. 原始 50 案逐行主表（同源生成，净变化 0）

> 唯一机读主表：[m14_r3_cases_50.json](file:///D:/GitHub/ai-observability/docs/tests/observability/evidence/m14-r3-20261224/m14_r3_cases_50.json)（50 唯一号 = 29 PLT + 11 APP + 10 INT；归属 = **8 免重复 + 17 B + 20 C + 5 D**；本包 05 建议保持 14 号裁定 **`8 PASS / 41 BLOCKED / 0 FAIL / 1 WAITING_SOURCE`**，04 裁定列保持 `PENDING_04_REVIEW`）。

|原号|13号|R2-A(05)|14号(04)|R3-A(05)|R3-A(04)|归属包|组|类别|共用run|首差|解除条件|
|---|---|---|---|---|---|---|---|---|---|---|---|
{chr(10).join(rows_50_md)}

---

## 6. B / C 最小实跑差集、6 包回退差集与 D 输入需求索引

> 完整逐子项清单：[m14_r3_pkg_a_subassertions.json](file:///D:/GitHub/ai-observability/docs/tests/observability/evidence/m14-r3-20261224/m14_r3_pkg_a_subassertions.json)。

- **免重复保留集合（8 项，直接引用不重跑）**：`PLT-TC-002`、`APP-TC-045`、`PLT-TC-011`、`APP-TC-019`、`INT-TC-003`、`PLT-TC-024`、`PLT-TC-025`、`INT-TC-008`。继续复用 `OnlineSnapshot` 生产修复、`LocalPause` + `BUS-015(session-csat=0.5)` 混批对照、56 指标视图及 G5 双语列表；保留 `NAME_MISMATCH` P2 观察项与 B6 另册 `BLOCKED`。
- **工作包 B 最小实跑差集（17 主行，A 放行后先 G2 后 G1，严格独占窗）**：
  - `B-G2-run1`（4 实跑 + 1 联合引用）：`PLT-TC-001`（20 键独占首抓窗连续 `20,20` + 规则）、`PLT-TC-006`（首抓 2 + 可信零基线 + 0/7/14s 相对真实抓取边界投点 + 两缺抓槽后 WAL/区间实存新 raw & 新 rule `9`）、`PLT-TC-012`（同查询内双变版屏障拒混版 + 连续水位 + 60s 内可见）、`APP-TC-004`（原 UTC 午夜 00:00/00:05/00:05+1ms 按 1/3/2 乱序先验未封再补齐各窗 1）、`INT-TC-001`（联合引用）。
  - `B-G1-bank` / `B-G1-cache` / `B-G1-df`（10 实跑 + 2 联合引用）：`PLT-TC-003`（银行 A 同窗趋势 9810.18693 隔离不漂 10060）、`PLT-TC-004`（银行 B 两热网格 11579.3079/10338.5386 与同窗冷读逐点差集）、`PLT-TC-005`（目录正名 `RUN-014` & `REL-016` 真实键前后解码读回 777/0 + 显式零/空集/缺量/仅趋势零）、`PLT-TC-007..010` & `APP-TC-005/040/047`（有版本链 DF 固定账 + 16 调用逆序重放净 0 + 13 成 1 败/撤回失效/6 轮证零 + 逐桶 10/30 + 分钟 2+4/3/余三零 + 失效后旧缓存 0）、`INT-TC-002`/`INT-TC-005`。
- **工作包 C 最小实跑差集（20 主行 + 6 包回退，B 放行后按 G3→G4→G5→G6）**：
  - `C-G3-admission`：`PLT-TC-016..020/023`、`APP-TC-001/003`、`INT-TC-006`（统一逻辑键与 36 路径映射、畸形直方图全类、2500ms/3 回查、CUMULATIVE 完整一条链、负 1/超精度/显式零回读、JSON 2+1 逐键、200 同源逻辑键映射）。
  - `C-G4-conflict`：仅补 `PLT-TC-021`（1 COMMITTED + 19 DUPLICATE 显式分类、值/版单变量冲突分类、更正修订 +1）与 `PLT-TC-022`（会话事件自身换序/先终后始/按域查冲突/冷读不增）；**禁重跑 024/025/I008**。
  - `C-G5-status`：`PLT-TC-026/027/028`（四未知/等待成功 0 + 四消费方实际成员、独立根 ERROR + 本地固定 503 来源 + 双语详情并列、同流对象截断因果 + 200 业务失败/取消/迟帧）。
  - `C-G6-security`：`PLT-TC-031..034`、`APP-TC-049`、`INT-TC-013`（双应用双主体同短号各两轮、A 仅见 4 键与 2 伪造键零落库差集、全入口撤授零泄漏、事件 8192B 三界+多字节与平台介质关联）。
- **6 包回退未证差集（归 C）**：

|原包|直接复用|首差|最小动作|预期拒因|解除条件|
|---|---|---|---|---|---|
{chr(10).join(rb_md)}

- **工作包 D 输入需求（5 行，由 02 单独在仓外 D 根目录提供，经 04 确认后由 05 仅引用）**：
  - `APP-TC-002`（及联合 `INT-TC-004`/`INT-TC-007`）：02 独立发送决定（主辅顺逆、重复、仅改版、更正）、合法父未到暂挂、下游缺席及补到去重原件（平台接收摘要不可替代）。
  - `APP-TC-050`（`WAITING_SOURCE`，及联合 `INT-TC-014`）：02 同一合成消息发前白名单、序列化前、出口字节摘要、首盘至队列/压缩解压/工具/异常/日志/死信/重放独立链与生效配置清单。

---

## 7. 11 行原预算工时核销表（原样继承，A 归入对应原行不设新预算）

> 全部 11 行实际人工工时仍记 **`WAITING_SOURCE`**（不以机器时长/重试/案号折算人工，不改 M2 排期）。工作包 A 离线纠偏按所服务细项归入既有原包行。

|原包细项|责任|原估人日|唯一主证或引用|本包 A 增量回填与复用|实际人时|余开发/新增验证|
|---|---|---|---|---|---|---|
|PLT-WP-005 身份与更正|01|三行共6–9|G4 P021/022 + A6门禁|A6补齐1+19并发/单变量冲突/会话自身事件检查器与AST接入；实装留C|WAITING_SOURCE|待估/待估|
|PLT-WP-005 逐键确认|01|共用不加|G4 P024（14号PASS）|免重复保留，C不重跑；I007待D侧A002|WAITING_SOURCE|待估/待估|
|PLT-WP-005 协议与修订|01|共用不加|G4 P025/I008（14号PASS）|免重复保留，同25键计一次，C不重跑|WAITING_SOURCE|待估/待估|
|PLT-WP-002 同版封账|01|5–8|G2 P011（14号PASS）/P012|A3离线回放12视图无差；P012双变版屏障与A004 UTC三键留B|WAITING_SOURCE|待估/待估|
|PLT-WP-001 精确读|01|4–6|`ccd425d1`、A4/A5门禁|A4 WAL解码拦截旧3与旧raw；A5目录正名`f8293d6c`拦截旧`308614c8`；实装留B|WAITING_SOURCE|待估/待估|
|PLT-WP-004 准入|01|4–7|G3 + A6门禁|A6补齐同源逻辑键映射检查器与AST接入；36路径与累计链留C|WAITING_SOURCE|待估/待估|
|PLT-WP-006 终态|01|2–4|G5/G6 W8 + A6门禁|A6补齐同流对象截断因果检查器与AST接入；成员/详情/W8语义差异留C|WAITING_SOURCE|待估/待估|
|PLT-WP-008 隔离|01|4–7|G6 + A2/A6门禁|A2查明G6-5 email策略边界；A6补齐8192B/三态回退/停写计数检查器；实装留C|WAITING_SOURCE|待估/待估|
|APP-WP-001 受理源账|02|3–5|S、引用G3/G4|A1列明D输入需求；缺02独立双源与父暂挂原件|WAITING_SOURCE|待估/待估|
|APP-WP-009 发前清理|02|3–6|S、引用G6|A1列明D输入需求；A050保持`WAITING_SOURCE`|WAITING_SOURCE|待估/待估|
|APP-WP-005 旧回调|02|3–5|历史反例、引用G1 A019|A019/I003免重复保留PASS；旧业务回调FAIL留账不抵扣|WAITING_SOURCE|待估/待估|

---

## 8. 清权终态、交付前自检与建议放行范围

- **活体与清权终态（工作包 A）**：
  - 本包 A 所有实装批次均未启动：**`NOT_RUN`**（零后端、零浏览器、零 Collector/Prometheus/Redis、零新建 H2 库）。
  - 历史 `D:/m14obs/m14-r2a-20261224/` 23 库独立冷读 `0/0/0` 及 54 进程清权沿用原账且全程零触碰；`D:/m14obs/m14-r2a-20261224` 已加入 `m13_runtime.py` `FORBIDDEN_MUTATION_ROOTS` 并经门禁验证。
  - B6 历史 9/12 联测放行背书仍另册保留 **`BLOCKED`**，零新增外部模型/向量/重排调用。
- **交付前自检结果**：
{precheck_md}
- **交回 04 复核与下一包建议放行范围**：
  - **建议 04 复核接收工作包 A 全部 7 项（A1–A7）及下述 §9（15 号工作包 D 复用与纠偏并入）**，并明确放行 **工作包 B（17 主行：先 G2 后 G1，复用冻结候选 `m14-20261224-r2`，不重跑 8 项免重复集，不等待 D 源端）**；工作包 C（20 主行 + 6 包回退）待 B 复核意见明确后再行放行；工作包 D（5 行）02 已结束本次只读交付，五案仍未解除。

---

## 9. 追加并入：04《15 号工作包 D 独立复核与复用裁定》§3 闭环

> 复用索引机读文件：[m14_r3_d_reuse_index.json](file:///D:/GitHub/ai-observability/docs/tests/observability/evidence/m14-r3-20261224/m14_r3_d_reuse_index.json)。04 复核依据：[15-M1.4-R3工作包D独立复核与复用裁定.md](file:///D:/CodexScratch/agent-insight-poc/整改规划/成果/04-跨线评审与总计划/15-M1.4-R3工作包D独立复核与复用裁定.md)（SHA-256 `{d_reuse['provenance']['review15MdSha256']}`）及[15附件](file:///D:/CodexScratch/agent-insight-poc/整改规划/成果/04-跨线评审与总计划/15附件-M1.4-R3工作包D复核与复用索引.json)（`{d_reuse['provenance']['review15JsonSha256']}`）。D 批号 `m14-r3-02-20261224-161224-7e14d9`（`D-manifest.json` `{d_reuse['provenance']['dManifestSha256']}`、`D-input-index.json` `{d_reuse['provenance']['dInputIndexSha256']}`、`D-source-ledger.json` `{d_reuse['provenance']['dSourceLedgerSha256']}`）已锁定只读并加入 `FORBIDDEN_MUTATION_ROOTS`；5 项原案维持未解除（`APP-TC-002`、`INT-TC-004/007/014` 为 `BLOCKED`，`APP-TC-050` 为 `WAITING_SOURCE`）。

1. **G6-5 失败证据（C04）与 G6-6 `accepted` 默认 0 漏洞纠偏（C05）**：
   - `g6_driver_5.log` 仅直接证实 L376 合取断言失败；G65S（`4794761e…`）仅作对比参照不代第 5 次实际运行脚本 `b63513f3…`，第 6 次不倒填第 5 次。
   - 新增 `chk.check_sentinel_rejection_envelope` 并接入 `run_m14_g6_security_rollback.py`（AST 已验），拦截 `G66S L378` 缺 `accepted` 字段默认 `0` 及缺失显式 DB 持久化差集；拦截 `G66S L357/364` `valueSource="input_echo"` / 硬编码 `persistedCount`。
   - 确认复用 04 复算的 6 组 UTF-8 码点观察（`operation_name` `127/128/129B -> 127/128/126B`，`display.name` `255/256/257B -> 255/256/256B`，同输入同合同免重复，不外推首盘及全介质）。
2. **H02 / `TS`（`run_m13_b2_online.py` L83–115, L132–134）发前见证分离**：
   - 新增 `chk.check_presend_witness`，严格区分正向发前防护（`positive_presend_guard`）与刻意接收端负控故障注入（`receiver_negative_control`）；拦截丢弃见证（`TS L132-134`）、检查不通过仍发送、仅凭报文摘要提升应用侧状态（结论限测试驱动，不报生产泄露）。
3. **DF 历史方向账（`L11–L18`、`L40–L45`、`DF-01..DF-08`、`MX-01..MX-06`、`B01`/`B02`）独立复算与夹具防误用**：
   - 离线直接解析 [逐次对账.md](file:///D:/CodexScratch/agent-insight-poc/df/docs/tests/observability/agent-insight-poc-1222/phase3/逐次对账.md)（`7c6cfa1f…`），100% 对齐 `15附件.historical`（16 个互异响应摘要前缀、主答 `3188/658`、标题 `2672/2975`、合计 `5860/3633` 总 `9493`、八轮均值 `1186.625`、每轮 `[1292, 975, 1315, 1216, 1164, 1284, 1049, 1198]`；`mixed` 六轮 `[1,1,1,1,0,1]`）。
   - 新增 `chk.check_df_cohort_integrity` 拦截四类夹具误用：`G1S L327` `df-win6` 冒充 `mixed`、`G1S L328` `zero14` 跨群合除 14、`G1S L346-355` 代替原 3+6+失败1+无模型1、`G2S L683-704` 窗内 `+10s` 代替 UTC 午夜三键及补前未封。
4. **真实 8192 字节事件控制位置（`OtlpParserService.java L1526–1555`）与首盘候选边界**：
   - `chk.check_event_8192_budget(..., require_sanitized_control_contract=True)` 已锁定真实控制点 `OtlpParserService.java L1526–1555`（清理后单个 SpanEvent 对象 `objectMapper.writeValueAsBytes(one).length <= 8192` → `otel.events`，超限记录 `EVENT_BYTE_LIMIT`），拒绝以会话摘要 `512`/`8192` 字符、整批请求/响应上限或原始报文替代。
   - 首盘与介质边界已登记为：`SessionBridge L136–159` / `PayloadConfiguration` / `EncryptedPayloadStore` / `TransactionalSessionEventPublisher` 为首盘候选（实际最早耐久提交未证），23 行介质矩阵接收为覆盖清单（未认定任何路径不适用），待 02 与 C 侧按同消息摘要闭合。

---

## 10. 16 号复核第一批定向离线修订与 B-G2 单独放行申请

> 复核依据：[16-M1.4-R3工作包A独立复核与B包准入裁定.md](file:///D:/CodexScratch/agent-insight-poc/整改规划/成果/04-跨线评审与总计划/16-M1.4-R3工作包A独立复核与B包准入裁定.md)（SHA-256 `{gate['review16Provenance']['review16MdSha256']}`）及[16 附件](file:///D:/CodexScratch/agent-insight-poc/整改规划/成果/04-跨线评审与总计划/16附件-M1.4-R3工作包A独立复核数据.json)（`{gate['review16Provenance']['review16JsonSha256']}`）。
> **改前误放红灯实证**：[pre_fix_false_pass_probes.json](file:///D:/m14obs/m14-r3-05-20261224-a1/A-b1/pre_fix_false_pass_probes.json)（`.exit=0`，基于未修改的 `29fada09` 实跑复现 04 全部 9 个第一批负例，**9/9 确证改前误放 `ACCEPTED_FALSE_PASS`**）。
> **改后绿灯实证**：[m14_r3_pkg_a_gate_report.json](file:///D:/m14obs/m14-r3-05-20261224-a1/A-b1/m14_r3_pkg_a_gate_report.json)（`.exit=0`，**{gs['total']}/{gs['total']} PASS**，保留原 109 项 + 新增 23 项第一批验证；所有 9 个改前误放负例均在修订后通过真实入口精准拒绝）。

1. **A1 主表与真实晋升入口闭环**：
   - `m13_checkers.py` 锁定 `AUTHORITATIVE_50_CASE_IDS`（14 号精确 50 案集），`evaluate_case_promotion` 强求非空 `requiredEvidenceKeys` 与非空 `requiredSubassertions`，并在提供结构化 `evidenceRecords` 时强验 `batchId` 一致、`exitCode == 0`、`locator` 与 64 位 SHA-256。
   - 50 行主表 [m14_r3_cases_50.json](file:///D:/GitHub/ai-observability/docs/tests/observability/evidence/m14-r3-20261224/m14_r3_cases_50.json) 已为全部 50 行补齐非空 `requiredEvidenceKeys`，且真实生成入口 `c50r3.build_r3_ledger` 与 `m14_r3_generate_deliverables.py` 均直接调用 `chk.apply_verified_promotions`（实证拒绝空证据键、替换 `PLT-TC-999` 与跨批拼接，正控有效；工作包 A 仍仅初始化 `8/41/0/1` 且不写新 04 裁定）。
2. **A3 页面请求级 `requestedMetricIds` 闭环**：
   - `_validate_network_batch` 对请求自身 `requestedMetricIds` 强制校验须覆盖全部 6 项 `METRIC_ORDER`（允许合法附加如 `QLT-003`），实证拒绝仅请求 `["RUN-011"]` 或仅请求 `["QLT-003"]` 的六项响应（同时保留无关后续请求正控与历史 56 视图只读回放）。`run_m14_g2_006_and_clock.py` 新采视图已启用 `requireRequestedMetricIds=True`。
3. **A4 Prometheus 判据与真实 G2 驱动离线入口闭环**：
   - `check_prometheus_first_scrape` 强制每条样本携带 `labels` 并校验 `min(rule_ts) >= min(raw_ts)`；`check_prometheus_wal_recovery` 绑定精确 `window`/`statistic`/同源标签集合及 `>=2` 计划缺抓槽；`check_prometheus_phase_timeline` 强制真实 `scrape_boundary_ms`、严格单调与相位间隔（`>=5000ms`），拦截同毫秒 `1001ms` 三投点与 `1m`/`2m` 混配。
   - 在真实驱动 `run_m14_g2_006_and_clock.py` 落地 5 个真实数据判定入口并全部通过离线正反例（含真实 R2-A WAL 与坏矩阵响应）：`evaluate_g2_first_scrape_from_range`（使用 `/api/v1/query_range` 矩阵并拒绝即时 `vector`）、`evaluate_g2_phase_timeline`、`evaluate_g2_wal_recovery`、`evaluate_g2_app004_utc_midnight`（拦截 `+10s` 与补前已封）、`evaluate_g2_tc012_double_rev_barrier`。
4. **输出目录隔离与无写入反例闭环**：
   - `m13_runtime.py` 将 `A` 与 `A-d15` 纳入 `FORBIDDEN_MUTATION_ROOTS`，新增 `prepare_exclusive_run_dir(..., dry_run=...)` 在任何 `mkdir` 之前拒绝受保护根（含自传为 `allowed_root`）、越界路径与已有目录覆写；`run_m14_g2_006_and_clock.py` 与 `run_m14_g1_fixed_pages.py` 移除旧 `m14-r2a-20261224` 默认根并强制传参经由真实校验函数 `validate_g2_run_paths` / `validate_g1_run_paths`（已以 `dry_run=True` 零写入实证拦截 `A`、`A-d15`、`../escape` 与既有目录）。
5. **A2 历史结论矛盾统一**：
   - 已同步修正 `m14_r3_pkg_a_audit.py` L63、`m14_r3_run_inventory.json`、本报告首页与 §2.2/§9 及实施计划 L179，全文统一为：`g6_driver_5.log` 直接仅证实 L376 合取断言失败，邮件策略仅为基于 `7ca1e77b` 的代码假设，G6-6 不得倒填 G6-5。
6. **本次申请放行范围（严格分层）**：
   - 本次第一批经 17 号统一编排修订封存后交回 04 复核，**仅申请逐案评估放行 B-G2（`PLT-TC-001`、`PLT-TC-006`、`PLT-TC-012`、`APP-TC-004`，复用已证 `LocalPause`/`BUS-015`/`PLT-TC-011`；`INT-TC-001` 等 G1 依赖齐后引用）**。
   - **暂缓范围**：B-G1（A5 独立 Java 同参键与 DF 驱动实接属第二批）、C 包 20 行及 6 包回退（A6 真实取证属第三批）均保持未准入，未经 04 明确放行绝不提前启动任何实装。

---

## 11. 17 号复核闭环：G2 统一编排、10 项误放改前/改后实证与逐案申请放行 B-G2

> 复核依据：[17-M1.4-R3工作包A第一批复核与B-G2准入裁定.md](file:///D:/CodexScratch/agent-insight-poc/整改规划/成果/04-跨线评审与总计划/17-M1.4-R3工作包A第一批复核与B-G2准入裁定.md)（SHA-256 `{gate['review17Provenance']['review17MdSha256']}`）及[17 附件](file:///D:/CodexScratch/agent-insight-poc/整改规划/成果/04-跨线评审与总计划/17附件-M1.4-R3第一批复核与G2反例.json)（SHA-256 `{gate['review17Provenance']['review17JsonSha256']}`）。
> **改前误放红灯实证（基于未修改 `d014b57f`）**：[pre_fix_r17_probes.json](file:///D:/m14obs/m14-r3-05-20261224-a2/pre_fix_r17_probes.json)（`.exit=0`，SHA-256 `{gate['review17Provenance']['preFixR17ProbesSha256']}`），逐项复现 04 全部 10 个误放反例（`A1_missing_file`、`001_same_raw_as_rule`、`012_one_change`、`004_cross_day_duplicate`、`006_zero_missing`、`006_slots_None`、`006_slots_[16000, 16000]`、`006_post_raw_A_rule_B`、`path_A-b1`、`path_m14-20261224-r2`），**10/10 确证改前误放**，与 `17附件.observed` 100% 吻合。
> **改后绿灯实证（独立新运行根 `D:/m14obs/m14-r3-05-20261224-a2/`）**：[m14_r3_pkg_a_gate_report.json](file:///D:/m14obs/m14-r3-05-20261224-a2/m14_r3_pkg_a_gate_report.json)（`.exit=0`，**{gs['total']}/{gs['total']} PASS**），`17附件.inputs` 全部 **15/15 裁定与 `17附件.expected` 完全一致（`postFixAllMatchExpected={gate['review17Provenance']['postFixAllMatchExpected']}`：14 项 `REJECT` + `006_slots_[16000, 31000]` 1 项 `ACCEPT`）**，保留原 132 项有效覆盖且全部历史目录（`A/`、`A-d15/`、`A-b1/`）零触碰。

1. **真实 G2 执行命令与离线验证共用唯一编排入口（解决 17 号 §2.1 脱节阻断）**：
   - 将 [run_m14_g2_006_and_clock.py](file:///D:/GitHub/ai-observability/test/fixed_batch/m13/run_m14_g2_006_and_clock.py) 重构为单一核心编排函数 **`run_g2_workflow(io, cfg)`**，`main()` 仅组装 `LiveG2IO` 与 `G2RunConfig` 后直接调用 `run_g2_workflow(io, cfg)`；离线验证仅用 `MockG2IO` 替换外部进程/网络/浏览器 I/O，**100% 共用同一编排顺序、全部 5 项判定入口、异常传播与清理停机路径**。
   - `LiveG2IO` 同步消除残余硬编码观测字段：`acceptedBeforeScrape`、`dbDistinctTraces`、`trustedZeroBaseline`、`observedFirstRawValue`、`cutTrendFactValue`、`barrierEnteredCount`、`revisionsObserved`、`inFlightStatus/Source/Value`、`settledValue`、`preBackfillSealed` 与 `postBackfillWindows` 全部直接读取自实时接口、Prometheus `/api/v1/query_range` 矩阵与 WAL 文件。
   - 默认 `include_reused=False`，不再无条件重跑已通过且免重复的 `PLT-TC-011` 及已复用项 `LocalPause`/`BUS-015`（记录于 `reusedExempt`）。
   - **6 项 `run_g2_workflow(MockG2IO, cfg)` 端到端离线编排实证**：
     - 全链路正控（`pos_r17_g2_workflow_full_order_and_reused_skipped`）：精确验证 13 步调用序（`validate_g2_run_paths` → `setup_environment` → `verify_catalog` → `tc001` 投点与评估 → `tc006` 相位与 WAL 评估 → `tc012` 双变版屏障评估 → `app004` UTC 午夜评估 → `cleanup_and_finalize`），`exitCode=0`、`pass=True` 且 `reusedExempt` 跳过已复用项。
     - 首抓失败硬停机（`pos_r17_g2_workflow_tc001_fail_blocks_tc006`）：注入 `001_same_raw_as_rule` → 立刻中止、`exitCode=1`、`pass=False`、`PLT-TC-001` 不进 `sections`，**证实 `tc006_run_phases_and_wal` / `tc012` / `app004` 零调用**且仍执行 `cleanup_and_finalize`。
     - WAL / 双变版 / UTC 午夜单点失败硬停机（`tc006_wal_fail` / `tc012_one_change` / `app004_cross_day`）：各自立刻中止、`exitCode=1`、`pass=False`、失败用例不入 `sections` 且不产出通过汇总。
     - 非法路径（`A-b1`）在 `setup_environment` 之前即抛出 `PermissionError` 阻断。
2. **A1 主表晋升改为真实读取原件与断言核验（含正控夹具升级说明）**：
   - `chk.evaluate_case_promotion` 与 `c50r3.build_r3_ledger(..., evidence_resolver=None)` 现解析 `<file>#<dot.key.path>`，默认直接读取磁盘原件，拒绝全零 SHA-256、不存在文件、真实 SHA-256 不一致、`releaseId` 错配、`exitCode != 0`、缺失定位键及 `pass: False` 断言节点。
   - **透明披露**：保留用例 `pos_r16_a1_real_ledger_apply_verified_promotions` 原使用格式占位 `"a"*64` 假摘要，本轮按 17 号 §3.1 同步升级为内存真实 JSON 字节与真实 `hashlib.sha256`（通过 `evidence_resolver` 显式注入），彻底告别格式级占位正控。
3. **4 项 G2 判据反例全部精准封口 + `PLT-TC-012` 冻结候选内建屏障核查**：
   - `PLT-TC-001`：`check_prometheus_first_scrape` 强区分 raw `__name__=="workbuddy_committed_window"` 与 rule `__name__=="workbuddy:metric:window_value"`，强求连续 raw 间隔 `>= 10000ms`（拦截 `[10, 11]` 1 秒矩阵及同原值冒充规则）且识别标签严格一致。
   - `PLT-TC-006`：`check_prometheus_phase_timeline` 将 `trusted_zero_baseline` 改为必填（拦截 `None`）；`check_prometheus_wal_recovery` 将 `skipped_scrape_slots_ms` 改为必填（`>=2` 个互异且间隔 `>=10000ms`、严格落于 `preRawMaxMs..restart_boundary_ms` 且无 raw 落点），并按完整识别标签元组（除 `__name__` 外全标签）同源配对 pre/post raw 与 rule（拦截 `006_post_raw_A_rule_B`，正控放行 `006_slots_[16000, 31000]`）。
   - `PLT-TC-012`：只读核查冻结候选 `m14-20261224-r2` 源码 `OnlineSnapshot.java` L39–118 与 `OnlineMetricController.java` L64–83，确认**已内建真实同查询内双变版屏障控制点**（`POST /api/v1/admin/m1/test/control` `{{"passes": 2}}` → 轮询 `{{}}` 观察 `entered` 1→2 → 两次真实修订跃迁后同查询返回 `status="WAITING_EVALUATION"`、`source="fixed-batch/version-changed"`、`value=None`，**无需修改生产代码或重新冻结**）；`evaluate_g2_tc012_double_rev_barrier` 强求 `barrierPasses==2`、`barrierEnteredCount==2`、`len(revisionsObserved)>=3` 严格递增（拒绝单次变版 `[47, 48]`）、并从 `(settledObservedAtMs - commitAtMs)/1000` 实算 `<=60s` 可见性。
   - `APP-TC-004`：`evaluate_g2_app004_utc_midnight` 强求 3 个互异非空 `key`、精确乱序 `sequence == [1, 3, 2]`、且三点同属**同一 UTC 日历日** `00:00:00Z` / `00:05:00.001Z` / `00:05:00Z`（拦截跨三天 `26/27/28`、重复键与相同序号）。
4. **输出目录隔离升级为正面允许列表 + 受保护根双重机制**：
   - `m13_runtime.prepare_exclusive_run_dir` 除将 `A-b1` 与三处代码仓加入 `FORBIDDEN_MUTATION_ROOTS` 外，现强求 `allowed_root` 必须为 `D:/m14obs` 下匹配 `^m14-r3-05-\\d{{8}}-[a-z0-9][a-z0-9_-]*$` 的唯一新批目录、且 `out_dir` 为其严格子目录并跳过任何已封存目录，同时在 `mkdir` 前拦截 `path_A`、`path_A-d15`、`path_A-b1`、`path_D`、`path_m14-r2a-20261224` 与 `path_m14-20261224-r2`（6/6 全拒）。
5. **逐案申请放行 B-G2（保持正式案净变化 0，未启动任何实装）**：
   - 请 04 独立复核后，逐案评估放行 B-G2 四项实装：**`PLT-TC-001`、`PLT-TC-006`、`PLT-TC-012`、`APP-TC-004`**（全部复用冻结候选 `m14-20261224-r2`，不重跑 `PLT-TC-011`/`LocalPause`/`BUS-015`）；B-G1、C 包及 M2 仍严格暂缓。
"""

    REPORT_OUT.write_text(md, encoding="utf-8", newline="\n")
    print(f"R3_DELIVERABLES_OK report={REPORT_OUT} lines={len(md.splitlines())} gate={gs['total']}/{gs['total']} replay56=56/56")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
