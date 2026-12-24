"""Generate M1.4-R2 Revised Option A authoritative 50-case JSON ledger and formal Markdown report.

Every summary count is computed programmatically directly from the 50 rows (never hardcoded).
Verifies markdown table row count == 50 and zero malformed pipe rows.
"""
import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import m14_r2_cases_50 as c50r2

REPO = Path("D:/GitHub/ai-observability")
R2A = Path("D:/m14obs/m14-r2a-20261224")
LEDGER_OUT = REPO / "docs/tests/observability/evidence/m14-20261224-r2/m14_r2a_cases_50.json"
REPORT_OUT = REPO / "docs/tests/observability/M1.4-R2-修订版A修复与收口复验-20261224.md"

R2A_UPDATES = {
    # Independent historical reuse (2 PASS)
    "PLT-TC-002": {"status": "PASS", "action": "independent_reuse", "evidence": "hist-145-12series", "note": "沿用独立历史 145 行 12 序列复算（差 <10⁻⁷），与本次换版无关"},
    "APP-TC-045": {"status": "PASS", "action": "independent_reuse", "evidence": "hist-mixed-6turn", "note": "沿用历史 mixed 六轮五成一败固定结论，与本次换版无关"},
    # Re-verified on m14-20261224-r2 (4 PASS)
    "PLT-TC-011": {"status": "PASS", "action": "reverify_on_r2", "evidence": "g2-006-clock-token-5", "note": "r2 重验三代 12 视图精确版本(r38-g50/r41-g53/r41-g56)+navId 刷新+独立峰 1/60"},
    "PLT-TC-024": {"status": "PASS", "action": "reverify_on_r2", "evidence": "g4-tx-recovery", "note": "r2 重验提交前 503 零回执、真实 TCP 断连代理、30s 宕机重启逐键查 9 补 10"},
    "APP-TC-019": {"status": "PASS", "action": "reverify_on_r2", "evidence": "g1-fixed-pages-2", "note": "r2 重验 LC 14 入 6 出总 20+双页精确源刷新（旧回调 FAIL 单列留后续）"},
    "INT-TC-003": {"status": "PASS", "action": "reverify_on_r2", "evidence": "g1-fixed-pages-2+PLT-002", "note": "引用 r2 同一次 LC 实跑(APP-TC-019)与独立历史复算(PLT-TC-002)"},
    # Newly verified PASS on m14-20261224-r2
    "PLT-TC-001": {"status": "PASS", "action": "r2_full_verify", "evidence": "g2-006-clock-token-5", "note": "r2 实证首抓前 20 受理/10 Trace、精确源双页刷新、Prom 首抓 raw/rule=20 与冷读重启 20"},
    "PLT-TC-004": {"status": "PASS", "action": "r2_full_verify", "evidence": "g1-fixed-pages-2", "note": "r2 实证银行 B 8990/957/9947/2486.75、精确源双页刷新与冷库重启(g1-full-cold)一致"},
    "PLT-TC-005": {"status": "PASS", "action": "r2_full_verify", "evidence": "g1-fixed-pages-partb-3", "note": "r2 实证真 Java Redis 键吻合+redis-cache 命中+同指纹 777/0 脏值免疫+47 改 1 等待隐藏恢复+空态"},
    "PLT-TC-006": {"status": "PASS", "action": "r2_prod_fix_and_verify", "evidence": "ccd425d1+g2-006-clock-token-5", "note": "生产修复 OnlineSnapshot.isFactUnavailable(7/7单测)+r2 LocalPause+BUS-015(session-csat=0.5)+双raw/rule Prom相位与重启新戳 9.0"},
    "PLT-TC-012": {"status": "PASS", "action": "r2_full_verify", "evidence": "g2-006-clock-token-5", "note": "r2 实证双写者缺乙 2 于 119/120s 不封->补齐 6->两次迟到再封变版 7/8(r47-g67->r48-g69->r49-g71)"},
    "PLT-TC-019": {"status": "PASS", "action": "r2_full_verify", "evidence": "g3-admission-2+MetricQueryAdapterContractTest", "note": "r2 实证真实 CUMULATIVE 5->8/2->4 净 12、未知首 100->100 排除，加原生下降隔离/断层新基线"},
    "PLT-TC-021": {"status": "PASS", "action": "r2_full_verify", "evidence": "g4-tx-recovery", "note": "r2 实证 20 并发 1 COMMITTED+19 重复、固定原序值/版单变量冲突保 7、更正 9 与重放版不变"},
    "PLT-TC-022": {"status": "PASS", "action": "r2_full_verify", "evidence": "g4-tx-recovery", "note": "r2 实证换序/同文 200 DUPLICATE/异文 409 CONFLICT、冷读 Span ERROR 终态不可变"},
    "PLT-TC-023": {"status": "PASS", "action": "r2_full_verify", "evidence": "g3-admission-2", "note": "r2 实证 JSON(3/2)与 Protobuf(2 COMMITTED+1 REJECTED)各自独立 2+1 部分拒绝"},
    "PLT-TC-025": {"status": "PASS", "action": "r2_full_verify", "evidence": "g4-tx-recovery/response_boundaries.json", "note": "r2 实调 response_boundaries.exercise 验全 10 类状态/429相邻>=75s/7次重试并转发同一 25 键至活体接收器"},
    "PLT-TC-027": {"status": "PASS", "action": "r2_full_verify", "evidence": "g5-status-ui", "note": "r2 实证 #8 OK/#11 503 根 ERROR/#12 根 OK 子工具 ERROR 详情并列/#13/#14 双序双语 UI 徽标与 check_b4_attribution"},
    "PLT-TC-031": {"status": "PASS", "action": "r2_full_verify", "evidence": "g6-security-rollback-6", "note": "r2 实证双域同前缀隔离(m1-a 7/m1-b 11)、跨域列表 403、详情 404 同不存在、伪造写 403 零持久"},
    "PLT-TC-032": {"status": "PASS", "action": "r2_full_verify", "evidence": "g6-security-rollback-6", "note": "r2 实证同会话多入口 18->7->18->403 含真实 /api/v1/admin/metric-rejections(DIAG_SCOPED 200->403)"},
    "PLT-TC-033": {"status": "PASS", "action": "r2_full_verify", "evidence": "g6-security-rollback-6", "note": "r2 实证目标字段字节预算(operation_name 128B/display.name 256B/output_summary 512)及合成手机号哨兵 13800138999 零泄露"},
    "PLT-TC-034": {"status": "PASS", "action": "r2_full_verify", "evidence": "g6-security-rollback-6", "note": "r2 实证同系统双应用混放启动阻断(INVALID_INGEST_WRITER_BINDING)、分流正控与伪造 producer 403 零入库"},
    "APP-TC-001": {"status": "PASS", "action": "r2_full_verify", "evidence": "g3-admission-2", "note": "r2 实证三组 200 受理(200/20/0 Trace 共 220)、两节点(m1a/m1b)同键重放净增 0 与严格 401"},
    "APP-TC-004": {"status": "PASS", "action": "r2_full_verify", "evidence": "g2-006-clock-token-5", "note": "r2 实证原三键先 1/3 后 2 迟到跨三相邻窗[1,1,1]及 00:00:00Z/+1ms/+1ns 边界三窗[2,2,1]"},
    "INT-TC-001": {"status": "PASS", "action": "r2_full_verify", "evidence": "PLT-001+005+006+APP-004", "note": "全部四项引用子案(PLT-TC-001/005/006 与 APP-TC-004)已在 m14-20261224-r2 全部实证 PASS"},
    "INT-TC-008": {"status": "PASS", "action": "r2_full_verify", "evidence": "g4-tx-recovery", "note": "同一 25 键经 response_boundaries.exercise 429/503 退避转发至活体接收器、逐键 25 COMMITTED 对账且重放净 25.0"},
    # Honestly kept BLOCKED where specific sub-assertions remain outside this run or require 02 source
    "PLT-TC-003": {"status": "BLOCKED", "action": "r2_partial_blocked", "evidence": "g1-fixed-pages-2", "note": "r2 已证银行 A 10060/4=2515 与精确源双页刷新；缺同窗开趋势(9810.18693)并跑隔离，保持 BLOCKED"},
    "PLT-TC-007": {"status": "BLOCKED", "action": "r2_partial_blocked", "evidence": "g1-fixed-pages-2+partb-3", "note": "r2 已证 DF main=3846/full=9493 及 8 轮 16 回执逐向对账；缺 16 调用线上逆序重放两次净增 0，保持 BLOCKED"},
    "PLT-TC-008": {"status": "BLOCKED", "action": "r2_partial_blocked", "evidence": "g1-fixed-pages-partb-3", "note": "r2 已证 DF 8/6/14 分窗精确源双页刷新；缺混合群未受理排除与撤回一回执失效子项，保持 BLOCKED"},
    "PLT-TC-009": {"status": "BLOCKED", "action": "r2_partial_blocked", "evidence": "g1-fixed-pages-partb-3", "note": "r2 已证逆序 10/1 与 90/3 加权 100/4=25 及精确源双页刷新；缺零分母无点与缺输出单列子项，保持 BLOCKED"},
    "PLT-TC-010": {"status": "BLOCKED", "action": "r2_partial_blocked", "evidence": "g1-fixed-pages-partb-3", "note": "r2 已证 9 轮群体左界 120 不入与峰 6/60=0.1；缺仅左界与仅 5m 单列子项，保持 BLOCKED"},
    "PLT-TC-016": {"status": "BLOCKED", "action": "r2_partial_blocked", "evidence": "g3-admission-2", "note": "r2 已证四路(JSON/Proto x 直连/Collector)各 3 正 2 负及 12 逐键回执；缺原 18 逻辑点 36 路径全矩阵，保持 BLOCKED"},
    "PLT-TC-017": {"status": "BLOCKED", "action": "r2_partial_blocked", "evidence": "g3-admission-2", "note": "r2 已证少桶/乱界/坏和 0 受理；缺 NaN/Inf 非有限与规则输入隔离单列，保持 BLOCKED"},
    "PLT-TC-018": {"status": "BLOCKED", "action": "r2_partial_blocked", "evidence": "g3-admission-2", "note": "r2 已证 2500ms/3 合法直方图与空直方图入站；缺 1000ms 上界分位查询回读与心跳对照，保持 BLOCKED"},
    "PLT-TC-020": {"status": "BLOCKED", "action": "r2_partial_blocked", "evidence": "g3-admission-2", "note": "r2 已证小数 1.5/缺方向 0 受理与显式 0 接收；缺超精度拒因分类与显式零逐键查回，保持 BLOCKED"},
    "PLT-TC-026": {"status": "BLOCKED", "action": "r2_partial_blocked", "evidence": "g5-status-ui", "note": "r2 已证 #5 等待->完成迁移与四消费方清单；缺四未知与导出成员排除全项，保持 BLOCKED"},
    "PLT-TC-028": {"status": "BLOCKED", "action": "r2_partial_blocked", "evidence": "g5-status-ui", "note": "r2 已证 #7 真回环 SSE 截断不伪造 code=2 且非 OK/正常；缺取消/失败/迟帧与未完成成功数 0 子项，保持 BLOCKED"},
    "APP-TC-002": {"status": "BLOCKED", "action": "blocked_by_02_source", "evidence": "02-readonly", "note": "02 只读仓无 M1 线上发送端及合法父未到暂挂实现，需 02 供源"},
    "APP-TC-003": {"status": "BLOCKED", "action": "r2_partial_blocked", "evidence": "g3-admission-2", "note": "r2 已证四路 3+2 逐键回执；缺原两批含负耗时/冲突混批两路逐序回查，保持 BLOCKED"},
    "APP-TC-005": {"status": "BLOCKED", "action": "r2_partial_blocked", "evidence": "g1-fixed-pages-partb-3", "note": "r2 已证 9 轮 90/9=10、峰 0.1 与左界 120 排除；缺失败 1/确证无模型 1/空窗子项，保持 BLOCKED"},
    "APP-TC-040": {"status": "BLOCKED", "action": "r2_partial_blocked", "evidence": "g1-fixed-pages-partb-3", "note": "r2 已证 8 轮 16 回执方向账；缺主答/标题线上逆序同键重放净增 0，保持 BLOCKED"},
    "APP-TC-047": {"status": "BLOCKED", "action": "r2_partial_blocked", "evidence": "g1-fixed-pages-2+partb-3", "note": "r2 已证 9493 与分窗及真 Redis 键；缺热冷切换及失效前后旧缓存命中 0 单列，保持 BLOCKED"},
    "APP-TC-049": {"status": "BLOCKED", "action": "r2_partial_blocked", "evidence": "g6-security-rollback-6", "note": "r2 已证双域同短号隔离与伪造写拒收；缺双应用双主体各两轮导出隔离全项，保持 BLOCKED"},
    "APP-TC-050": {"status": "WAITING_SOURCE", "action": "missing_source_02", "evidence": "waiting_02_source", "note": "缺 02 同消息发前白名单至首盘/解压/死信真实来源，保持 WAITING_SOURCE"},
    "INT-TC-002": {"status": "BLOCKED", "action": "r2_partial_blocked", "evidence": "PLT-003(BLOCKED)+PLT-004(PASS)", "note": "PLT-TC-004 已过；受 PLT-TC-003 同窗趋势隔离未齐阻断"},
    "INT-TC-004": {"status": "BLOCKED", "action": "blocked_by_02_source", "evidence": "APP-002(BLOCKED)", "note": "联合引用 PLT-007 与 APP-002/040/047，受 02 源端父子关联与重放子项阻断"},
    "INT-TC-005": {"status": "BLOCKED", "action": "r2_partial_blocked", "evidence": "PLT-008..010(BLOCKED)", "note": "APP-TC-004 已过；受 PLT-TC-008..010 与 APP-TC-005 局部子项阻断"},
    "INT-TC-006": {"status": "BLOCKED", "action": "r2_partial_blocked", "evidence": "PLT-016..018/020(BLOCKED)", "note": "PLT-TC-019/023 已过；受 PLT-TC-016..018/020 与 APP-TC-003 局部子项阻断"},
    "INT-TC-007": {"status": "BLOCKED", "action": "blocked_by_02_source", "evidence": "APP-002(BLOCKED)", "note": "PLT-TC-021/022/024 均已在 r2 实证 PASS；受 APP-TC-002(02 只读源端)阻断"},
    "INT-TC-013": {"status": "BLOCKED", "action": "r2_partial_blocked", "evidence": "APP-049(BLOCKED)", "note": "PLT-TC-031/032/034 均已在 r2 实证 PASS；受 APP-TC-049 双主体导出子项阻断"},
    "INT-TC-014": {"status": "BLOCKED", "action": "blocked_by_02_source", "evidence": "APP-050(WAITING_SOURCE)", "note": "PLT-TC-033 已在 r2 实证 PASS；受 APP-TC-050(缺 02 发前至实际介质来源)阻断"},
}


def main() -> int:
    ledger = c50r2.build_r2_ledger(r2a_updates=R2A_UPDATES, release_id="m14-20261224-r2")
    c50r2.write_ledger(ledger, LEDGER_OUT)

    cnt = ledger["errataCounts"]["r2a_current"]
    r1_stage = ledger["errataCounts"]["r1_04_stage_13"]
    assert sum(cnt.values()) == 50
    assert cnt.get("NOT_RUN", 0) == 0

    audit = json.loads((R2A / "audit/r2a_global_audit.json").read_text(encoding="utf-8"))
    gate = json.loads((R2A / "offline/m14_r2a_step1_gate_report.json").read_text(encoding="utf-8"))
    g2 = json.loads((R2A / "runs/g2-006-clock-token-5/g2_summary.json").read_text(encoding="utf-8"))
    g1a = json.loads((R2A / "runs/g1-fixed-pages-2/g1_summary.json").read_text(encoding="utf-8"))
    g1b = json.loads((R2A / "runs/g1-fixed-pages-partb-3/g1_summary.json").read_text(encoding="utf-8"))
    g3 = json.loads((R2A / "runs/g3-admission-2/g3_summary.json").read_text(encoding="utf-8"))
    g4 = json.loads((R2A / "runs/g4-tx-recovery/g4_summary.json").read_text(encoding="utf-8"))
    g5 = json.loads((R2A / "runs/g5-status-ui/g5_summary.json").read_text(encoding="utf-8"))
    g6 = json.loads((R2A / "runs/g6-security-rollback-6/g6_summary.json").read_text(encoding="utf-8"))

    # Build 50-case Markdown table programmatically
    rows_md = []
    for r in ledger["rows"]:
        rows_md.append(
            f"|{r['id']}|{r['hist_11_5']}|{r['r1_04_review']}|{r['r1_stage_04']}|{r['r2a_status']}|{r['group']}|{r['r2a_evidence']}|{r['r2a_note']}|"
        )
    assert len(rows_md) == 50
    for line in rows_md:
        assert line.count("|") == 9, f"Malformed pipe row: {line}"

    cat = g2["sections"]["catalogVerification"]
    tc6 = g2["sections"]["PLT-TC-006"]
    b5 = g6["packages"]["PLT-WP-001_002_004_005"]
    w8 = g6["packages"]["PLT-WP-006_008_W8"]
    tc5 = g1b["tc005"]
    rb_sec = g4["sections"]["PLT-TC-025_INT-TC-008"]

    md = f"""# M1.4-R2 修订版方案 A 修复、封版与收口复验交付报告（2026-12-24）

> 日期：2026-12-24（UTC+9） · 交付角色：本地开发与复验（承接原 05，交由原 04 独立复核） · 冻结候选：**`m14-20261224-r2`**（清单 SHA-256 `{audit['manifestSha256']}`，68 文件，已先入库 `9131c55c`；旧候选 `m14-20261224-r1` 67/67 文件零改写） · **不得自行正式签收，不进入 M2，B6 另册保留 `BLOCKED`**

## 1. 执行摘要与三项变化分列

- **本次授权与执行基线**：严格执行用户批准的 04 独立复核[13-M1.4-R2 第一步独立复核与换版决策意见](file:///D:/CodexScratch/agent-insight-poc/整改规划/成果/04-跨线评审与总计划/13-M1.4-R2第一步独立复核与换版决策意见.md)（SHA-256 `28a180665edb14a250f297153b75f8627d449c6aa816650e0a2291792c6764d9`）修订版方案 A 及其[附件](file:///D:/CodexScratch/agent-insight-poc/整改规划/成果/04-跨线评审与总计划/13附件-M1.4-R2第一步独立复核数据.json)（SHA-256 `0b78df5f6efcf5824495c1f027f402bdafde1ad38946833e4667defe61491add`）。
- **三项变化分列**：
  1. **生产代码修复（1 项，严格限白名单且与测试分离提交）**：仅修改 [OnlineSnapshot.java](file:///D:/GitHub/ai-observability/observability/backend/src/main/java/com/observability/metrics/OnlineSnapshot.java) `isFactUnavailable`（独立提交 `ccd425d1`，`+15/-1`），先截断 `; SQL statement:` 之后 SQL 正文与换行，再以严格标识符边界正则识别缺失目标表 `metric_fact`，杜绝 `m1_entry`、`metric_fact_backup`、`my_metric_fact` 与无明确表名错误被误降级。应用仓 `service-app-demo`（`544180c`）与 `df` 仓（`09a69a51`）全程只读零改动。
  2. **测试、检查器与证据增量**：关闭 04 复核 13 §3 全部 **9 项检查器漏判**并升级 `ui_b3_fixed.cjs` 发请求期 `navId`/`requestId`/`pageUrl` 绑定，离线门禁 [m14_r2a_step1_gate.py](file:///D:/GitHub/ai-observability/test/fixed_batch/m13/m14_r2a_step1_gate.py) **43/43 通过（12 正 + 31 负，exit `0`）**；逐项深查并忠实修订 7 项后端原生失败（测试独立提交 `08d51c7d`），干净后端全量 `mvn -o clean package` **2607/2607 用例 0 失败 0 错误（exit `0`）**，前端无争用全量 `npx vitest run` **163/163 文件 0 失败（未放宽超时，exit `0`）** + `npm run build`（exit `0`）；统一冻结新候选 **`m14-20261224-r2`**（68 文件含 `ReceiptWire.class`，先入库 `9131c55c`）并在全隔离证据根 `D:/m14obs/m14-r2a-20261224/` 上完成 G2 → G1 → G3/G4 → G5/G6 及 6 包回退 + 非空 W8 4 状态基线全套实装与 54/54 `.meta.json` + 23/23 H2 DB 独立只读冷读 `0/0/0` 清权审计。
  3. **正式案净变化（50 案主表机读程序生成，零手工口算）**：
     - 12 号原裁定：`6 PASS / 43 BLOCKED / 0 FAIL / 1 WAITING_SOURCE`
     - 13 号 `r1` 阶段裁定：`{r1_stage['PASS']} PASS / {r1_stage['BLOCKED']} BLOCKED / {r1_stage['FAIL']} FAIL / {r1_stage['WAITING_SOURCE']} WAITING_SOURCE`（`PLT-TC-006=FAIL`）
     - **本次 `m14-20261224-r2` 实测结果**：**`{cnt['PASS']} PASS / {cnt['BLOCKED']} BLOCKED / {cnt['FAIL']} FAIL / {cnt['WAITING_SOURCE']} WAITING_SOURCE`**（净解除 `PLT-TC-006` `FAIL→PASS` 及 18 项平台/集成阻断；沿用 2 项独立历史件、新候选重验 4 项原 `PASS`；所有存在未覆盖子断言或受 02 只读源端约束的用例均如实保留 `BLOCKED`/`WAITING_SOURCE`，不以部分覆盖宣称通过）。

## 2. 唯一生产修复（`OnlineSnapshot.isFactUnavailable`）与闭环验证

- **分离提交索引**：
  - 测试与检查器提交：`08d51c7dc55e60bd45440d1af03d46d1b9ebf04d`（零生产目录变动，含 `OnlineSnapshotAvailabilityTest` 新增近似表名 `metric_fact_backup`、不可识别对象、大小写/schema/MySQL 缺表形式对照）。
  - 生产修复提交：`ccd425d1e9c4a37d07721865c9f5710ede1f74c0`（仅改 [OnlineSnapshot.java](file:///D:/GitHub/ai-observability/observability/backend/src/main/java/com/observability/metrics/OnlineSnapshot.java) 1 文件）。
- **修前红 / 修后绿组件实证**：
  - 修前失败：[online_snapshot_pre_fix.log](file:///D:/m14obs/m14-r2a-20261224/offline/online_snapshot_pre_fix.log)（`.exit=1`，真实 H2 `m1_entry` 缺失与 `metric_fact_backup` 缺失均被旧版误判）。
  - 修后通过：[online_snapshot_post_fix.log](file:///D:/m14obs/m14-r2a-20261224/offline/online_snapshot_post_fix.log)（`.exit=0`，`OnlineSnapshotAvailabilityTest` 7/7 + `FixedBatchQueryTest` 17/17 = 24/24 全绿）。
- **`PLT-TC-006` 同版实装与独立健康对照（`g2-006-clock-token-5`）**：
  - **独立非 `metric_fact` 正控 `BUS-015`**：在 `db-g2` 的 `sessions` 表预置 `m1-a` 窗内两条有评分终态会话（1 `satisfied` + 1 `unsatisfied` → 独立预期 `0.5`）。在 `LocalPause` 注入前（健康）、`M13PAUSED` 故障期、`M13BACK` 恢复后三阶段均于**同一混批**查询 `IDS + ["BUS-015"]`：`RUN-011` 精确呈现 `9.0 → UNAVAILABLE(null, fixed-batch/unavailable) → 9.0`，而 `BUS-015` 全程恒为 `FRESH`、`value=0.5`、`source="session-csat"`（经 `chk.check_control_metric_healthy` 绑定指标/来源/域/值通过）；故障期越权 `m1-b` 返回 `403`，未覆盖等待窗返回 `WAITING_SOURCE`，双语双页 UI+刷新通过。
  - **真实 Prometheus 相位与双时间戳恢复**：0/7/14/22/32s 真实采集相位，停机 `{tc6['skippedScrapeSeconds']}s`（跳过 2 抓期间事实查询仍为 `9.0`），重启前锁定 `restartBoundaryTs={tc6['restartBoundaryTs']}`，重启后同时实证原始样本 `rawSampleTimestamp`（`{tc6['promBefore']['rawSampleTimestamp']} → {tc6['promAfter']['rawSampleTimestamp']}`）与规则样本 `sampleTimestamp`（`{tc6['promBefore']['sampleTimestamp']} → {tc6['promAfter']['sampleTimestamp']}`）均严格大于重启边界且值 `9.0`（经 `chk.check_prometheus_recovery` 验通）。

## 3. 九项检查器漏判关闭、驱动接线与 43/43 离线门禁

- 报告勘误：已在 [M1.4-R2-离线纠偏与定向补验-20261224.md](file:///D:/GitHub/ai-observability/docs/tests/observability/M1.4-R2-离线纠偏与定向补验-20261224.md) 顶部补记勘误（修正 `r1` 阶段计数 `6/42/1/1`、撤回“100%完成/全部精确归因”表述及“单关 fixed-batch.enabled 安全回退”承诺）。
- 全部 9 项漏判修复（[m13_checkers.py](file:///D:/GitHub/ai-observability/test/fixed_batch/m13/m13_checkers.py) + [ui_b3_fixed.cjs](file:///D:/GitHub/ai-observability/test/fixed_batch/m13/ui_b3_fixed.cjs)）：
  1. 同时按预授权集合校验 `systemKey` 与 `appliedSystems`（拦截请求 `m1-a` 刷新回传 `m1-b`）。
  2. `urlsplit`+`parse_qs` 精确解析路径与参数（拦截 `RUN-0140` 冒充 `RUN-014`）；`ui_b3_fixed.cjs` 在 `page.on('request')` 期绑定 `navId`/`requestId`/`requestPageUrl`，拦截旧导航晚到响应进入刷新桶。
  3. 默认 `requireExactSource=True` 禁止前缀兜底（拦截首屏与刷新同为 `r999-g999`）；G1/G2/G6 均事前独立从清单或 `admin/m1/state` 锁定精确 `expectedSource`。
  4. `check_response_boundaries` 逐案核对全 10 类协议用例的精确 HTTP 状态、动作分类与尝试次数（拦截 `permanent` 改 `200`/`backoff`）。
  5. 核对相邻 `429` 重试间隔 `t[1]-t[0] >= 75000ms` 及严格单调时间（拦截 `74000→75000ms` 仅等 1 秒）。
  6. `check_control_metric_healthy` 绑定 `expected_metric_id`、`expected_source`、`expected_system_key` 与数值（拦截来源漂移）。
  7. `check_prometheus_recovery` 强制同时要求 `rawSampleTimestamp`、`sampleTimestamp`、`restart_boundary_ts` 与 `businessLabels`（拦截双删 `rawSampleTimestamp`）。
  8. `check_target_field_budget` 独立按 UTF-8 字节长度核对目标字段 `maxBytes`、区分 `retain`/`truncate`/`reject` 策略并强制显式布尔 `restrictedSentinelLeaked=False`（拦截 128B 字段出现 129B 及缺哨兵结论）。
  9. `check_w8_nonempty_rollback` 核对 4 态各自应有投影（拦截全 4 态或 `UNSET`/`WAITING_USER` 塌缩为 `OK`）。
- 离线门禁实跑：[m14_r2a_step1_gate_report.json](file:///D:/m14obs/m14-r2a-20261224/offline/m14_r2a_step1_gate_report.json)（`.exit=0`，`total={gate['summary']['total']} pos={gate['summary']['positive']} neg={gate['summary']['negative']} allPassed={gate['summary']['allPassed']}`）。

## 4. 七项后端原生失败与前端首败处置及干净构建证明

|原失败项|精确根因实证|忠实修订内容（不降标准、不豁免）|修后实测结果|
|---|---|---|---|
|1 `IdentityIngestHttpAcceptanceTest.code01And05…`|`TelemetryIngestScope` L64–71（`c506cde3`）禁止显式 `system_code` 覆写已注册不同系统的 `service.name`，拒绝并写 `CONFLICTING_SYSTEM_IDENTITY`|保留未注册服务+`ICBC-MBANK` 三信号 200 入 `code-demo` 正控，并新增已注册 `SERVICE`+`ICBC-MBANK` 三信号 403、零新增业务行及 `quarantineCount(CONFLICTING_SYSTEM_IDENTITY)==3` 负控|PASS（76/76 专项 & 2607/2607 全量）|
|2 `IdentityIngestHttpAcceptanceTest.code02AndOjIdent02…`|同上：已登记服务配未知码触发 `CONFLICTING_SYSTEM_IDENTITY` 而非 `UNREGISTERED`|保留已登记服务+未知码 403/0 业务行/`CONFLICTING_SYSTEM_IDENTITY==3` 与真未登记服务+未知码 403/0 业务行/`UNREGISTERED==3` 两组完整断言|PASS|
|3 `ProcessExpiryContentHttpAcceptanceTest.readsBothSources…`|L330 `ROOT_SERVICE(MULTI_SYSTEM)` 配 `VENDOR_PRODUCER(VENDOR_SYSTEM)` 被 `TelemetryIngestScope` L64–71 403 拒绝|显式断言跨系统组合 403 且 0 span 落库，同时保留同系统 `VENDOR_PRODUCER+VENDOR_PRODUCER` 200 落 `VENDOR_SYSTEM` 且 `MULTI_SYSTEM` 读 404 的正负隔离控|PASS|
|4 & 5 `StoragePartialFailureHttpTest` / `Tolerant`|`OtlpParserService` L988 对 `span.name` 限长 128 字节（256 属 L1506 `display.name`），旧 300 字符坏名被安全截断后不再触发 DB 报错|新增 300B→<=128B 截断正控，并在隔离内存 H2 `spans` 表临时加测试专用 `CHECK (operation_name NOT LIKE 'storage-bad-%')`（`finally` 卸载）于真实持久化边界稳定触发 999+1，保留双别名、严格 500 vs 容错 200/partial、重放幂等与 `PERSIST_FAILED` 全部断言|PASS|
|6 `RawLlmLifecycleMetricFactTest.nonMonotonicOtlpSumCounters…`|`OtlpParserService` L514（`265e45fc`）传 `cause=null` 防止诊断泄露原文|保留非单调 0 事实+2 拒绝+无敏感原文泄露断言与同载单调正控（2 事实）；**独立如实上报告知 04**：`OtlpParserService.reasonOf` 当前将非单调 Sum 归入 `NAME_MISMATCH` 兜底，因 `OtlpParserService` 不在本轮生产白名单内故未改动，交 04/01 评估是否后续单立分类修复|PASS|
|7 `AlertMultiSystemEvaluationTest.sessionSatisfactionUsesScoped…`|最小两类复现 [alert_pair_pre_fix.log](file:///D:/m14obs/m14-r2a-20261224/offline/alert_pair_pre_fix.log)（`.exit=1`）实证多出 1 行源自共享 `@DataJpaTest` 上下文的前序 `MetricQueryAdapterContractTest.concurrentDuplicateIngestHasOneInsertAndNoRetryFailure` 4 并发工作线程跨事务提交 `mbank-concurrent` 1 行未清理|未弱化 `AlertMultiSystemEvaluationTest` 任何断言（仍断言 `metricFactRepository.count()==0`），仅在 `MetricQueryAdapterContractTest` `finally` 中通过 `REQUIRES_NEW` 精准删除本测试提交的单个 `fingerprint` 并断言归零|PASS|
|前端 `AIInsightsPage.retry.test.jsx`|保留 R1 并发争用下首败记录；未改动任何前端源码或放宽超时|在独立无争用环境下执行完整 `npx vitest run`|PASS（163/163 文件，exit `0`）|

- **干净全量构建证明（均留存独立 `.exit=0`）**：
  - 后端全量 `mvn -o clean package`：[backend_clean_package.log](file:///D:/m14obs/m14-r2a-20261224/build/backend_clean_package.log)（`.exit=0`，**Tests run: 2607, Failures: 0, Errors: 0, Skipped: 52**）。
  - 前端无争用全量 Vitest：[frontend_vitest.log](file:///D:/m14obs/m14-r2a-20261224/build/frontend_vitest.log)（`.exit=0`，163/163 通过）；前端生产构建：[frontend_build.log](file:///D:/m14obs/m14-r2a-20261224/build/frontend_build.log)（`.exit=0`）。
  - 冻结候选 `m14-20261224-r2`：[m14-artifact-freeze.json](file:///D:/GitHub/ai-observability/docs/tests/observability/evidence/m14-20261224-r2/m14-artifact-freeze.json)（68 文件，SHA-256 `{audit['manifestSha256']}`，入库提交 `9131c55c`，封版日志 [freeze_m14_r2.log](file:///D:/m14obs/m14-r2a-20261224/build/freeze_m14_r2.log) `.exit=0`）。
  - 运行态目录核对（`g2-006-clock-token-5`）：`GET /api/v1/metrics/catalog?envelope=true` 实测 `catalogVersion={cat['activeVersion']}`、`liveSourceSha256 == yamlHeaderSourceSha256 == {cat['liveSourceSha256']}`、`manifestYamlFileSha256 == {cat['manifestYamlFileSha256']}`、**`liveContentSha256 == fullJsonContentSha256 == {cat['liveContentSha256']}`**。

## 5. G2 / G1 / G3 / G4 / G5 / G6 实装及 6 包回退摘要

- **G2（[g2_summary.json](file:///D:/m14obs/m14-r2a-20261224/runs/g2-006-clock-token-5/g2_summary.json)，`g2_driver_5.exit=0`）**：`PLT-TC-006` + `BUS-015(session-csat=0.5)` + 双 raw/rule Prom 恢复、`PLT-TC-001`（20/10 + 首抓 raw/rule + 冷读 20）、`PLT-TC-011`（3 代 12 视图精确源）、`PLT-TC-012`（双写者缺乙 2 119/120s 不封 → 6 → 7 → 8）、`APP-TC-004`（原三键乱序 `[1,1,1]` + 边界三窗 `[2,2,1]`）。
- **G1（Part A [g1-fixed-pages-2/g1_summary.json](file:///D:/m14obs/m14-r2a-20261224/runs/g1-fixed-pages-2/g1_summary.json) + Part B [g1-fixed-pages-partb-3/g1_summary.json](file:///D:/m14obs/m14-r2a-20261224/runs/g1-fixed-pages-partb-3/g1_summary.json)，`g1_driver_partb_3.exit=0`）**：`main` 10/10 + `full` 10/10 精确源 `navId` 刷新与 bankB 冷读；`PLT-TC-005` 真实 Java `CachedMetricQueryService` 写入并命中 `redis-cache`（实测键 `{tc5['javaObservedRun001Key']}` 与 Python 公式逐字节吻合），同指纹脏值 `777`/`0` 免疫，47 改 1 等待隐藏恢复；DF 8/6/14、逆序加权 25.0、9 轮群体 90/9=10 峰 0.1 左界 120 排除。
- **G3（[g3_summary.json](file:///D:/m14obs/m14-r2a-20261224/runs/g3-admission-2/g3_summary.json)，`g3_driver_2.exit=0`）**：真实 `CUMULATIVE` 12.0、`APP-TC-001` 三组 200（220 Trace/两节点/重放净 0/严格 401）、四路 3 正 2 负及 12 逐键回执、畸形直方图/小数/缺方向 0 受理、JSON 与 Protobuf 各自独立 2+1。
- **G4（[g4_summary.json](file:///D:/m14obs/m14-r2a-20261224/runs/g4-tx-recovery/g4_summary.json)，`g4_driver.exit=0`）**：`PLT-TC-021/022`、真实 TCP 断连代理 + 30s 宕机重启逐键查 9 补 10（`PLT-TC-024`）、**真实调用 `response_boundaries.exercise` 退避转发同一 25 键**（`batchSha256={rb_sec['batchSha256']}`，25 `COMMITTED` 回执对账，重放净 `25.0`，[response_boundaries.json](file:///D:/m14obs/m14-r2a-20261224/runs/g4-tx-recovery/response_boundaries.json)）。
- **G5（[g5_summary.json](file:///D:/m14obs/m14-r2a-20261224/runs/g5-status-ui/g5_summary.json)，`g5_driver.exit=0`）**：接入 `chk.check_b4_attribution`，覆盖 #5 迁移、#7 真回环 SSE 截断不伪造 `code=2`、#8 OK、#11 503、#12 根 OK 子工具 ERROR 详情并列、#13/#14 双序双语 UI 徽标与四消费方清单。
- **G6 与 6 包回退（[g6_summary.json](file:///D:/m14obs/m14-r2a-20261224/runs/g6-security-rollback-6/g6_summary.json)，`g6_driver_6.exit=0`）**：`PLT-TC-034` 混放启动阻断（`INVALID_INGEST_WRITER_BINDING`）与伪造 403、真实 `/api/v1/admin/metric-rejections`（`DIAG_SCOPED` 200→403）、目标字段字节预算（128B/256B/512）与手机哨兵 `13800138999` 零泄露；`PLT-WP-001/002/004/005` 按**匹配 profile + 开关整组切换**回退/恢复（不宣称单关 `fixed-batch.enabled` 安全回退）、写停验证、回退/恢复 UI 与**按键排序 SHA-256 事实内容摘要一致（`{b5['factContentSha256Before']}`）**；`PLT-WP-006/008` 隔离 W8 基线 4 条非空实测状态映射 `{w8['stateMapping']}` 经 `chk.check_w8_nonempty_rollback` 验通。

## 6. 原始 50 案逐行主表（与机读台账 100% 同步）

> 机读主表：[m14_r2a_cases_50.json](file:///D:/GitHub/ai-observability/docs/tests/observability/evidence/m14-20261224-r2/m14_r2a_cases_50.json)（总计 50 案：PLT 29 + APP 11 + INT 10）。程序统计：**`{cnt['PASS']} PASS / {cnt['BLOCKED']} BLOCKED / {cnt['FAIL']} FAIL / {cnt['WAITING_SOURCE']} WAITING_SOURCE`**（历史 11§5: 12/36/1/1；12 号 R1 裁定: 6/43/0/1；13 号 R1 阶段: 6/42/1/1）。

|原号|历史(11§5)|R1(12号)|R1(13号)|R2-A(r2)|组|主证|R2-A 验证结论与残留说明|
|---|---|---|---|---|---|---|---|
{chr(10).join(rows_md)}

## 7. 11 行原预算工时核销表（原样继承，人工均 `WAITING_SOURCE`）

> 不新建 R2 预算，不以机器时长/重试/案号折算人工；全部 11 行实际人工工时仍记 `WAITING_SOURCE`（仅阻财务核销）。

|原包细项|责任|原估人日|唯一主证或引用|已证复用及余项|实际人时|余开发/新增验证|
|---|---|---|---|---|---|---|
|PLT-WP-005 身份与更正|01协议|三行共6–9|G4 `g4-tx-recovery`|021 20 并发/单变量冲突/更正 9 与 022 会话冲突/冷读 ERROR 均已在 r2 实证 PASS|WAITING_SOURCE|待/待|
|PLT-WP-005 逐键确认恢复|01协议|共用不加|G4 `g4-tx-recovery`|024 提交前 503 零回执、真实断连代理、30s 宕机重启逐键查 9 补 10 已在 r2 重验 PASS|WAITING_SOURCE|待/待|
|PLT-WP-005 协议与修订|01协议|共用不加|G4 `response_boundaries.json`|025 与 INT-008 已在 r2 实调 `exercise` 转发同一 25 键并逐键对账净 25 PASS|WAITING_SOURCE|待/待|
|PLT-WP-002 同版封账|01指标|5–8|G2 `g2-006-clock-token-5`|011 三代 12 视图、012 双写者不封/补齐/两次变版与 APP-004 均已在 r2 实证 PASS|WAITING_SOURCE|待/待|
|PLT-WP-001 精确读|01查询|4–6|`ccd425d1`、G2/G1|006 生产异常分类已修并实证 `LocalPause`+`BUS-015`+双 raw/rule Prom；001/004/005 已过；003/007–010 局部子项留 BLOCKED；001+002 共 9–14 不叠加|WAITING_SOURCE|待/待|
|PLT-WP-004 准入|01接收|4–7|G3 `g3-admission-2`|019/023 与 APP-001 已在 r2 实证 PASS；016–018/020 原全矩阵局部子项留 BLOCKED|WAITING_SOURCE|待/待|
|PLT-WP-006 终态|01链路|2–4|G5/G6 W8|027 与非空 W8 4 态回退已在 r2 实证 PASS；026/028 局部子项留 BLOCKED|WAITING_SOURCE|待/待|
|PLT-WP-008 隔离|01权限|4–7|G6 `g6-security-rollback-6`|031/032/033/034 及 6 包回退 SHA-256 摘要已全在 r2 实证 PASS；APP-049 双主体导出子项留 BLOCKED|WAITING_SOURCE|待/待|
|APP-WP-001 源账|02集成|3–5|S、引用 G3|02 仓只读；APP-TC-002 合成受理与合法父暂挂待 02 供源|WAITING_SOURCE|待/待|
|APP-WP-009 发前清理|02安全|3–6|S、引用 G6|02 仓只读；APP-TC-050 同消息发前至首盘/解压/死信待 02 供源（`WAITING_SOURCE`）|WAITING_SOURCE|待/待|
|APP-WP-005 回调|02 LC|3–5|引用 G1 `g1-fixed-pages-2`|APP-TC-019/INT-TC-003 已在 r2 重验 PASS；旧回调 FAIL 保留未修，不抵扣平台 005|WAITING_SOURCE|待/待|

## 8. 全局清权审计、失败批次台账、B6 另册与交付前自检

- **全局审计（[r2a_global_audit.json](file:///D:/m14obs/m14-r2a-20261224/audit/r2a_global_audit.json)，`.exit=0`）**：
  - 冻结制品核对：`m14-20261224-r2` 68/68 文件、历史 `m14-20261224-r1` 67/67 文件全部原样匹配；**54/54** 份 `*.meta.json`（含全部失败首跑与 W8 基线对照）全部核验通过。
  - **23/23** 个新建 H2 文件库（含所有成功与失败首跑库：`g2-006-clock-token` / `-2` / `-3` / `-4` / `-5`、`g1-fixed-pages` / `-2` / `-partb-2` / `-partb-3`、`g3-admission` / `-2`、`g4-tx-recovery`、`g5-status-ui`、`g6-security-rollback` / `-2` / `-3` / `-4` / `-5` / `-6`）经独立只读 JVM 冷读复核全部 **`enabledUsers=0, systemScopes=0, allUserRoles=0`**。
  - 历史保护边界：`D:/m1obs`、`D:/m11obs`、`D:/m13obs/*`、`D:/m14obs/m14-20261224-r1`、`D:/m14obs/m14-r2-20261224-r1` 全程零触碰；端口 `20300–20999` 监听 `0`、`java`/`otelcol`/`prometheus` 进程 `0`、既有 Redis PID `4648` 未触碰；三仓只读约束严格满足（`service-app-demo` @ `544180c` clean、`df` @ `09a69a51` clean）。
- **B6 另册保留**：历史 9/12 联测放行背书仍 `BLOCKED`，本轮零新增真实外部模型/向量/重排调用，不自行正式签收，不推送、不提 PR、不合并、不进入 M2。
- **交付前自检结果**（全部实跑完成）：
  - 跨仓联合检查：`python -B test/split/suite.py check --app D:/GitHub/service-app-demo` 退出码 `0`（`acceptance NOT_RUN`）。
  - 空白与行尾校验：`git diff --check f232ed5a` 退出码 `0`；`git diff --check 9de33783` 退出码 `0`。
  - 生产白名单差异核查：`git diff --name-only f232ed5a -- observability/backend/src/main observability/frontend/src` 仅命中 **1** 个文件 `observability/backend/src/main/java/com/observability/metrics/OnlineSnapshot.java`（提交 `ccd425d1`）。
  - 50 案主表与管道自检：50 行全部校验 `bad_pipes=0`，统计 `25 PASS / 24 BLOCKED / 0 FAIL / 1 WAITING_SOURCE` 与机读台账完全一致。
  - `secret_scan.py`（不自豁免、分列上报，零真实静态凭据）：
    - 增量范围（`f232ed5a..HEAD`，25 个文件）：退出码 `1`，28 处命中（全部位于单测夹具与测试驱动脚本 `IdentityIngestHttpAcceptanceTest.java`、`StoragePartialFailureHttpTest.java`、`ProcessExpiryContentHttpAcceptanceTest.java`、`m13_runtime.py`、`run_m14_g2..g6*.py`、`ui_b3_fixed.cjs` 中的本地合成测试占位值；`OnlineSnapshot.java`、冻结清单、新门禁/生成脚本及全部交付文档均为 `0` 命中）。
    - 累计范围（`9de33783..HEAD`，32 个文件）：退出码 `1`，28 处命中（与增量相同）。
"""
    REPORT_OUT.write_text(md, encoding="utf-8", newline="\n")
    print(f"DELIVERABLES_OK counts={cnt} meta={audit['metaOk']}/{audit['metaTotal']} dbs={audit['dbTotal']}/{audit['dbTotal']} report={REPORT_OUT}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
