"""M1.4-R3 Work Package A (A1): Authoritative 50-case ledger initialized strictly from 04's 14-attachment matrix.review.

Guarantees:
- Initializes strictly from 14附件 matrix.review: 8 PASS / 41 BLOCKED / 0 FAIL / 1 WAITING_SOURCE.
- Verifies exact 50 unique IDs, 29 PLT / 11 APP / 10 INT distribution.
- Verifies exact mutually exclusive package ownership: 8 Exempt + 17 B + 20 C + 5 D = 50.
- Preserves stage13, delivery (05 old suggestion), review (04 ruling) columns; never pre-fills new PASS or new 04 ruling.
- Every pending case has structured existingEvidence, firstDiff, minimalAction, sharedRun, expectedRejectReason, unblockCondition, and actionClass.
"""
import hashlib
import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import m13_checkers as chk

REV14_JSON = Path("D:/CodexScratch/agent-insight-poc/整改规划/成果/04-跨线评审与总计划/14附件-M1.4-R2修订版A独立复核数据.json")
REV14_EXPECTED_SHA = "4d03fa320b92117a90cfeb1f1521db61106044bf9de601f1303ba7ed31631dc6"
REV15_MD = Path("D:/CodexScratch/agent-insight-poc/整改规划/成果/04-跨线评审与总计划/15-M1.4-R3工作包D独立复核与复用裁定.md")
REV15_MD_EXPECTED_SHA = "aaa7eaaaf2cf6bc12a1dff2aa54c6908d2bb77ff6c0274baea7a62573cb74bc9"
REV15_JSON = Path("D:/CodexScratch/agent-insight-poc/整改规划/成果/04-跨线评审与总计划/15附件-M1.4-R3工作包D复核与复用索引.json")
REV15_JSON_EXPECTED_SHA = "2134ce9b237ea0c1140fd2b3a075a5656a16969eff33278c054288db12ce549e"
D_ROOT = Path("D:/m14obs/m14-r3-02-20261224-161224-7e14d9/D")
D_MANIFEST_EXPECTED_SHA = "b09182fda17f58d973f883ab95344d5d1d6645bf56281f446a72dce67a4dbf20"
D_INPUT_INDEX_EXPECTED_SHA = "a3b2d9c7347a7cf9cdac605ffe84b2090969b97f43dc2737590c50a3a7565689"
D_SOURCE_LEDGER_EXPECTED_SHA = "775703a2ccc712fe2c6e9dd06afb9f1a37dbc4851bf2ebe50c8af9c8b02d3b57"
HANDOVER_R3_MD = Path("D:/CodexScratch/agent-insight-poc/整改规划/成果/09-M1.4补充整改/M1.4-R3补充整改交接单.md")
HANDOVER_R3_EXPECTED_SHA = "3fc926ba8db65bec75c6a49529193bb9844d86cf557e077a3cfbedb1faf2a6f9"
FREEZE_MANIFEST = Path("D:/GitHub/ai-observability/docs/tests/observability/evidence/m14-20261224-r2/m14-artifact-freeze.json")
FREEZE_EXPECTED_SHA = "42740c5f981c4b16d791d2cfd9a01063634b6757f9f2226c1acefa8da7876978"

# Mutually exclusive package membership (8 Exempt + 17 B + 20 C + 5 D = 50)
PKG_EXEMPT = {
    "PLT-TC-011", "APP-TC-019", "INT-TC-003", "PLT-TC-024",
    "PLT-TC-025", "INT-TC-008", "PLT-TC-002", "APP-TC-045",
}
PKG_B = {
    "PLT-TC-001", "PLT-TC-006", "PLT-TC-012", "APP-TC-004", "INT-TC-001",
    "PLT-TC-003", "PLT-TC-004", "PLT-TC-005", "PLT-TC-007", "PLT-TC-008",
    "PLT-TC-009", "PLT-TC-010", "APP-TC-005", "APP-TC-040", "APP-TC-047",
    "INT-TC-002", "INT-TC-005",
}
PKG_C = {
    "PLT-TC-016", "PLT-TC-017", "PLT-TC-018", "PLT-TC-019", "PLT-TC-020",
    "PLT-TC-023", "APP-TC-001", "APP-TC-003", "INT-TC-006",
    "PLT-TC-021", "PLT-TC-022",
    "PLT-TC-026", "PLT-TC-027", "PLT-TC-028",
    "PLT-TC-031", "PLT-TC-032", "PLT-TC-033", "PLT-TC-034", "APP-TC-049", "INT-TC-013",
}
PKG_D = {
    "APP-TC-002", "APP-TC-050", "INT-TC-004", "INT-TC-007", "INT-TC-014",
}

JOINT_DEPS = {
    "INT-TC-001": ["PLT-TC-001", "PLT-TC-005", "PLT-TC-006", "APP-TC-004"],
    "INT-TC-002": ["PLT-TC-003", "PLT-TC-004"],
    "INT-TC-003": ["PLT-TC-002", "APP-TC-019"],
    "INT-TC-004": ["PLT-TC-007", "APP-TC-002", "APP-TC-040", "APP-TC-047"],
    "INT-TC-005": ["PLT-TC-008", "PLT-TC-009", "PLT-TC-010", "APP-TC-004", "APP-TC-005"],
    "INT-TC-006": ["PLT-TC-016", "PLT-TC-017", "PLT-TC-018", "PLT-TC-019", "PLT-TC-020", "PLT-TC-023", "APP-TC-003"],
    "INT-TC-007": ["PLT-TC-021", "PLT-TC-022", "PLT-TC-024", "APP-TC-002"],
    "INT-TC-008": ["PLT-TC-025"],
    "INT-TC-013": ["PLT-TC-031", "PLT-TC-032", "PLT-TC-034", "APP-TC-049"],
    "INT-TC-014": ["PLT-TC-033", "APP-TC-050"],
}

# Detailed A1/A4/A5/A6 sub-assertion gap specs for every one of the 50 cases
CASE_GAP_SPECS = {
    # === 8 EXEMPT (直接引用) ===
    "PLT-TC-002": {
        "actionClass": "直接引用", "sharedRun": "exempt-hist-145",
        "existingEvidence": "10-13号复核通过的145行12序列独立复算（误差<1e-7，缺规则不填零）",
        "firstDiff": "无（免重复）", "minimalAction": "保留引用，仅当公式/目录变化时重算",
        "expectedRejectReason": "ValueMismatchError / 缺规则填零", "unblockCondition": "已由14号裁定PASS",
        "requiredSubassertions": ["hist_145_12series_independent_recalc"],
    },
    "APP-TC-045": {
        "actionClass": "直接引用", "sharedRun": "exempt-hist-mixed6",
        "existingEvidence": "历史mixed六轮五成一败、模型尝试0固定轨",
        "firstDiff": "无（免重复）", "minimalAction": "保留引用，不新增真实模型调用",
        "expectedRejectReason": "真实模型尝试>0或比例偏差", "unblockCondition": "已由14号裁定PASS",
        "requiredSubassertions": ["hist_mixed_6turn_zero_model_attempt"],
    },
    "PLT-TC-011": {
        "actionClass": "直接引用", "sharedRun": "exempt-r2-g2-5",
        "existingEvidence": "g2-006-clock-token-5三代12视图原始网络与刷新（r38-g50/r41-g53/r41-g56，两时区两页13->13->16）",
        "firstDiff": "无（仅引用原始6项批量网络，不采脚本循环6次批查）", "minimalAction": "A3离线回放确认12视图无差，B不重跑",
        "expectedRejectReason": "SourceMismatchError / ReloadStaleError", "unblockCondition": "已由14号裁定PASS",
        "requiredSubassertions": ["three_gen_12_views_raw_network_reload"],
    },
    "APP-TC-019": {
        "actionClass": "直接引用", "sharedRun": "exempt-r2-g1-2",
        "existingEvidence": "g1-fixed-pages-2两版LC两页14入6出、016/024无点，原始6/2、8/4及别名末帧负控（旧业务回调FAIL留账）",
        "firstDiff": "无（免重复，旧业务回调FAIL保留）", "minimalAction": "A3离线回放LC视图，B不重跑",
        "expectedRejectReason": "ValueMismatchError / SourceMismatchError", "unblockCondition": "已由14号裁定PASS",
        "requiredSubassertions": ["lc_two_versions_14in_6out_ui_reload"],
    },
    "INT-TC-003": {
        "actionClass": "直接引用", "sharedRun": "exempt-r2-g1-2+hist",
        "existingEvidence": "联合引用PLT-TC-002与APP-TC-019同一LC固定轨",
        "firstDiff": "无（免重复）", "minimalAction": "保持引用，不扩至新请求",
        "expectedRejectReason": "PromotionGateError（任一依赖未PASS）", "unblockCondition": "已由14号裁定PASS",
        "requiredSubassertions": ["joint_ref_p002_a019"],
    },
    "PLT-TC-024": {
        "actionClass": "直接引用", "sharedRun": "exempt-r2-g4",
        "existingEvidence": "g4-tx-recovery提交前503零回执、真实TCP断连代理、停机>=30s、同库重启逐键查9补10净10",
        "firstDiff": "无（免重复）", "minimalAction": "C禁止重复运行PLT-TC-024",
        "expectedRejectReason": "ValueMismatchError（precommit收据!=0或净值!=10）", "unblockCondition": "已由14号裁定PASS",
        "requiredSubassertions": ["precommit_503_zero", "real_tcp_drop_proxy", "restart_30s_lookup9_replay10"],
    },
    "PLT-TC-025": {
        "actionClass": "直接引用", "sharedRun": "exempt-r2-g4-rb",
        "existingEvidence": "g4-tx-recovery/response_boundaries.json双端18条逐序一致、429>=75s、503恢复、耗尽1+6次、10类分类与唯一转发",
        "firstDiff": "无（免重复）", "minimalAction": "C禁止重复运行PLT-TC-025",
        "expectedRejectReason": "ProtocolFixtureError", "unblockCondition": "已由14号裁定PASS",
        "requiredSubassertions": ["rb_18_events_10_cases_429_75s"],
    },
    "INT-TC-008": {
        "actionClass": "直接引用", "sharedRun": "exempt-r2-g4-rb",
        "existingEvidence": "g4-tx-recovery同一25键摘要唯一转发、逐键25 COMMITTED、重放净25（限M1恢复切片）",
        "firstDiff": "无（免重复；M2完整背压及业务模型重试未签）", "minimalAction": "C禁止重复运行INT-TC-008",
        "expectedRejectReason": "ProtocolFixtureError / batchSha256不匹配", "unblockCondition": "已由14号裁定PASS",
        "requiredSubassertions": ["rb_25_keys_forward_committed_replay25"],
    },

    # === 17 PACKAGE B (G2 + G1) ===
    "PLT-TC-001": {
        "actionClass": "必须实跑", "sharedRun": "B-G2-run1",
        "existingEvidence": "g2-006-clock-token-5单批20受理、10 Trace、冷读与双页20（tc1_before_scrape.dom.json）",
        "firstDiff": "首抓Prom实际raw/rule为[3.0]（WAL #6/#14均为3）而非20；因05:50-05:55另批3请求在Prom启动前混入且驱动未强制20",
        "minimalAction": "B-G2独立独占首抓窗先封20键/10 Trace，启动Prom待连续两次raw=20、20及rule=20样本齐后再投其他场景",
        "expectedRejectReason": "ValueMismatchError / PromStaleSampleError（raw或rule!=20或连续样本<2）",
        "unblockCondition": "独占窗连续两抓raw=20,20与rule=20实测WAL/区间样本齐备且正式单查/批查/冷热/页面均为20",
        "requiredSubassertions": ["pre_scrape_20_10trace_ui_cold", "first_scrape_raw_20_20", "first_scrape_rule_20"],
    },
    "PLT-TC-006": {
        "actionClass": "必须实跑", "sharedRun": "B-G2-run1",
        "existingEvidence": "ccd425d1生产修复、g2-006-clock-token-5 M13PAUSED/M13BACK、BUS-015(session-csat=0.5)对照、跨域403、断趋势9",
        "firstDiff": "2/3/4在Prom启动前已投；仅查启动后0.5/7/14s查询偏移；WAL第二段仅见规则#12无新原始#4（停抓前raw停在1798091516086）；驱动有缺pts填1兜底",
        "minimalAction": "B-G2另窗做首抓非零2与可信零基线，相对真实抓取边界做0/7/14s投点（2/3/4），停抓两槽后等WAL/区间实存新raw>重启界且新rule>=新raw（均为9）",
        "expectedRejectReason": "PromStaleSampleError（旧raw+新rule、即时查询时间冒充、缺点填1、预投点冒充相位）",
        "unblockCondition": "首抓2、可信零基线、三相位投点、两缺抓槽及真实双样本WAL恢复全部验通（复用已证LocalPause/BUS-015）",
        "requiredSubassertions": ["local_pause_and_bus015_control", "first_scrape_2_and_zero_baseline", "phase_0_7_14_injections", "dual_raw_rule_wal_recovery"],
    },
    "PLT-TC-012": {
        "actionClass": "必须实跑", "sharedRun": "B-G2-run1",
        "existingEvidence": "g2-006-clock-token-5双写者缺乙2于119/120s不封及顺次6->7->8（r47-g67->r48-g69->r49-g71）",
        "firstDiff": "原驱动仅顺序查6->7->8，缺同一查询内连续两次变版屏障拒交混版、连续水位推进、宽限起点与提交后60s内可见实证",
        "minimalAction": "B-G2同批独立窗补同一查询并发/同步两次变版屏障与拒混版断言、连续水位记录、宽限起点及<=60s可见计时",
        "expectedRejectReason": "SourceMismatchError（混版响应）/ Watermark或60s SLA超时",
        "unblockCondition": "双变版屏障拒混版、连续水位、宽限起点及60s内可见全部实证",
        "requiredSubassertions": ["unsealed_119_120_and_seq_6_7_8", "in_query_double_rev_barrier_no_mix", "continuous_watermark_grace_60s"],
    },
    "APP-TC-004": {
        "actionClass": "必须实跑", "sharedRun": "B-G2-run1",
        "existingEvidence": "g2-006-clock-token-5纳秒边界[2,2,1]及窗内+10s另组[1,1,1]",
        "firstDiff": "另组[1,1,1]时间为窗内+10s且未查补齐序2前未封状态；原案要求UTC 00:00、00:05、00:05+1ms三键按1、3、2乱序投递并验补前未封与补后各窗1",
        "minimalAction": "B-G2独立UTC午夜三相邻窗按1(00:00)、3(00:05+1ms)、2(00:05)投递，先验缺2未封，补2后验三窗各1及生效时限",
        "expectedRejectReason": "ValueMismatchError（提前封账或三窗!=1,1,1）",
        "unblockCondition": "原UTC午夜三键1/3/2补前未封、补后三窗各1及生效时限实证",
        "requiredSubassertions": ["ns_boundary_2_2_1", "utc_midnight_3key_1_3_2_unsealed_then_1_1_1"],
    },
    "INT-TC-001": {
        "actionClass": "直接引用", "sharedRun": "B-G2-G1-ref",
        "existingEvidence": "联合引用PLT-TC-001/005/006与APP-TC-004",
        "firstDiff": "四项依赖均仍BLOCKED（P001首抓3、P005零值键错名、P006 WAL旧raw、A004未验补前未封）",
        "minimalAction": "不单跑；待B完成P001/005/006与A004全部PASS后由04联合复核",
        "expectedRejectReason": "PromotionGateError（联合依赖未闭）",
        "unblockCondition": "PLT-TC-001、PLT-TC-005、PLT-TC-006、APP-TC-004全部由04裁定PASS",
        "requiredSubassertions": ["joint_ref_p001_p005_p006_a004"],
    },
    "PLT-TC-003": {
        "actionClass": "必须实跑", "sharedRun": "B-G1-bank",
        "existingEvidence": "g1-fixed-pages-2银行A 8777+1283=10060、4请求、2515均耗与精确源双页刷新",
        "firstDiff": "缺同窗开启Prometheus趋势并隔离验证，未绑定9810.18693旁账对照并证正式10060不漂移",
        "minimalAction": "B-G1复用脱敏银行A输入在同窗开趋势隔离实跑，绑定9810.18693旁账并验正式10060零漂移（不请求银行）",
        "expectedRejectReason": "ValueMismatchError（正式10060漂移或旁账未绑定）",
        "unblockCondition": "银行A同窗开趋势隔离、9810.18693旁账绑定与正式10060零漂移实证",
        "requiredSubassertions": ["bankA_10060_pages", "bankA_trend_9810_isolation_no_drift"],
    },
    "PLT-TC-004": {
        "actionClass": "必须实跑", "sharedRun": "B-G1-bank",
        "existingEvidence": "g1-fixed-pages-2银行B两版页面8990+957=9947、4请求、2486.75与g1-full-cold冷读",
        "firstDiff": "将main/full两版页面误作两热网格，缺两热网格11579.3079及10338.5386与同窗冷读的明确配对和逐点差集",
        "minimalAction": "B-G1复用脱敏银行B输入，显式配对两热网格(11579.3079与10338.5386)及同窗冷读逐点差集",
        "expectedRejectReason": "ValueMismatchError（热网格未区分或冷热配对缺失）",
        "unblockCondition": "银行B两热网格11579.3079/10338.5386与同窗冷读明确配对与逐点差集实证",
        "requiredSubassertions": ["bankB_9947_pages", "bankB_two_hot_grids_11579_10338_vs_cold"],
    },
    "PLT-TC-005": {
        "actionClass": "必须实跑", "sharedRun": "B-G1-cache",
        "existingEvidence": "g1-fixed-pages-partb-3 47改1隐藏恢复20、QLT-003 WAITING_EXTERNAL、RUN-001真实Java redis-cache命中正控",
        "firstDiff": "RUN-014使用错名ai.agent.token.total.count（实写尾码308614c8…非目录正名ai.agent.token.usage.total对应的f8293d6c…）、键自比、未解码回读0、缺显式零/空集/缺量/仅趋势零分支",
        "minimalAction": "B-G1从目录取RUN-014正名与REL-016正名，同参Java键复算，前后分别写入/解码回读777和0并验正式20/2050不污染，补显式零/空集/缺量/仅趋势零",
        "expectedRejectReason": "CacheKeyMismatchError（308614c8错名/缺0解码/自比）/ ValueMismatchError",
        "unblockCondition": "REL-016(777)与RUN-014(正名0)真实键前后解码见证、正式20/2050零污染及空/零/缺量/仅趋势零分支齐备",
        "requiredSubassertions": ["tamper_47_to_1_hide_restore", "real_key_777_and_0_decodable_bypass", "explicit_zero_empty_missing_trend_only"],
    },
    "PLT-TC-007": {
        "actionClass": "必须实跑", "sharedRun": "B-G1-df",
        "existingEvidence": "g1-fixed-pages-2+partb-3 DF主答3188+658=3846、全量5860+3633=9493与8轮16回执方向账",
        "firstDiff": "缺16调用逐版对应与逆序同键重放两次净增0实证",
        "minimalAction": "B-G1构建有版本链的DF固定账，补16调用逐版对应与逆序同键重放两次净增0（与APP-TC-040共享同批）",
        "expectedRejectReason": "ValueMismatchError / DfDirectionMismatchError / 重放净增!=0",
        "unblockCondition": "16调用逐版对应与逆序同键重放两次净增0实证",
        "requiredSubassertions": ["df_main_3846_full_9493_dir", "df_16calls_version_chain_reverse_replay_zero_delta"],
    },
    "PLT-TC-008": {
        "actionClass": "必须实跑", "sharedRun": "B-G1-df",
        "existingEvidence": "g1-fixed-pages-partb-3 DF 8/6/14分窗页面有值",
        "firstDiff": "缺混合群13成1败、未受理排除、撤一回执失效及独立同群6轮证零（不得跨群硬除14）",
        "minimalAction": "B-G1同群DF版本链补13成1败、未受理排除、撤回一回执失效及同群6轮证零后计算9493/14",
        "expectedRejectReason": "ValueMismatchError / 跨群误除或撤回未失效",
        "unblockCondition": "13成1败、未受理排除、撤回失效与同群6轮证零均实证",
        "requiredSubassertions": ["df_split_8_6_14", "cohort_13ok_1fail_unaccepted_excluded_revoke_zero6"],
    },
    "PLT-TC-009": {
        "actionClass": "必须实跑", "sharedRun": "B-G1-df",
        "existingEvidence": "g1-fixed-pages-partb-3逆序总100/4=25与双页刷新",
        "firstDiff": "缺逐桶正反序10与30对照、零分母无点及缺输出时RUN-014/RUN-024均不完整",
        "minimalAction": "B-G1补逐桶正反序10/30、全窗25、零分母无点及缺输出时014/024不完整实证",
        "expectedRejectReason": "StatusValueInconsistencyError（零分母造值或缺输出仍FRESH）",
        "unblockCondition": "逐桶正反序10/30、全窗25、零分母无点与缺输出不完整全验通",
        "requiredSubassertions": ["reverse_weighted_25", "per_bucket_10_30_zero_denom_missing_output_incomplete"],
    },
    "PLT-TC-010": {
        "actionClass": "必须实跑", "sharedRun": "B-G1-df",
        "existingEvidence": "g1-fixed-pages-partb-3 9轮群体峰6/60=0.1与左界120排除",
        "firstDiff": "缺原分钟2+4、末3、余三分钟证零，以及仅左界NO_DATA与仅5m不造峰子项",
        "minimalAction": "B-G1补分钟分布2+4/末3/余三分钟证零、仅左界NO_DATA与仅5m不造峰实证",
        "expectedRejectReason": "ValueMismatchError（左界入账或仅5m造峰）",
        "unblockCondition": "分钟2+4/末3/余三分钟零、仅左界NO_DATA、仅5m不造峰全验通",
        "requiredSubassertions": ["cohort9_peak_01_left_excluded", "minute_2_4_3_zeros_left_only_nodata_5m_no_peak"],
    },
    "APP-TC-005": {
        "actionClass": "必须实跑", "sharedRun": "B-G1-df",
        "existingEvidence": "g1-fixed-pages-partb-3 9轮90/9=10与峰0.1",
        "firstDiff": "缺同群失败1、确证无模型1、空窗无均值与缺量不完整",
        "minimalAction": "B-G1在9轮群体同批补失败1、无模型1、空窗无均值及缺量不完整实证",
        "expectedRejectReason": "StatusValueInconsistencyError（空窗造均值或缺量伪完整）",
        "unblockCondition": "失败1、无模型1、空窗无均值及缺量不完整全验通",
        "requiredSubassertions": ["cohort9_90_div_9_peak_01", "fail1_nomodel1_empty_window_missing_incomplete"],
    },
    "APP-TC-040": {
        "actionClass": "必须实跑", "sharedRun": "B-G1-df",
        "existingEvidence": "g1-fixed-pages-partb-3八轮16回执方向账",
        "firstDiff": "缺逐轮1292/975/1315/1216/1164/1284/1049/1198线上版本对应与标题逆序重放净增0",
        "minimalAction": "引用B-G1 PLT-TC-007同批DF版本链验逐轮8数值及标题逆序重放",
        "expectedRejectReason": "DfDirectionMismatchError / ValueMismatchError",
        "unblockCondition": "逐轮8值与标题逆序重放与PLT-TC-007同批验通",
        "requiredSubassertions": ["df_8turn_direction_ledger", "df_8turn_exact_values_title_reverse_replay"],
    },
    "APP-TC-047": {
        "actionClass": "必须实跑", "sharedRun": "B-G1-df",
        "existingEvidence": "g1-fixed-pages-2+partb-3 9493与分窗及RUN-001真Redis键正控",
        "firstDiff": "缺同一DF群体主窗9493与另窗6逐版热冷切换及失效后旧缓存命中0实证",
        "minimalAction": "B-G1同群DF版本链补主窗9493/另窗6逐版热冷切换与失效后旧缓存命中0",
        "expectedRejectReason": "CacheKeyMismatchError / 旧缓存失效后仍命中",
        "unblockCondition": "同群DF主窗9493与另窗6逐版失效及旧缓存命中0实证",
        "requiredSubassertions": ["df_same_cohort_9493_and_6_cache_invalidation_zero_stale_hit"],
    },
    "INT-TC-002": {
        "actionClass": "直接引用", "sharedRun": "B-G1-bank-ref",
        "existingEvidence": "联合引用PLT-TC-003与PLT-TC-004（不重发银行请求）",
        "firstDiff": "依赖PLT-TC-003与PLT-TC-004两银行热冷差集均未齐",
        "minimalAction": "不单跑；待B-G1完成P003与P004后联合复核",
        "expectedRejectReason": "PromotionGateError",
        "unblockCondition": "PLT-TC-003与PLT-TC-004均由04裁定PASS",
        "requiredSubassertions": ["joint_ref_p003_p004"],
    },
    "INT-TC-005": {
        "actionClass": "离线重判+必须实跑", "sharedRun": "B-G1-df-ref",
        "existingEvidence": "联合引用PLT-TC-008/009/010与APP-TC-004/005，既有56视图离线回放",
        "firstDiff": "缺原15版适用性与缺失视图清册、逐窗独立期望差0且依赖案未全过",
        "minimalAction": "B阶段列全原15版适用性与缺失视图，仅补缺失版并核逐窗独立期望差0",
        "expectedRejectReason": "PromotionGateError / 视图期望差!=0",
        "unblockCondition": "P008-010与A004/005全部PASS且原15版逐窗期望差0",
        "requiredSubassertions": ["orig_15_versions_applicability_and_missing_views", "joint_ref_p008_010_a004_005"],
    },

    # === 20 PACKAGE C (G3 + G4 + G5 + G6) ===
    "PLT-TC-016": {
        "actionClass": "必须实跑", "sharedRun": "C-G3-admission",
        "existingEvidence": "g3-admission-2四路各3正2负及12合法回执",
        "firstDiff": "缺原四点先1后4及18逻辑点36路径（JSON/Proto x 直连/Collector）逐键受理、隔离与零贡献",
        "minimalAction": "C-G3先锁18逻辑点与36路径映射表，逐键验受理/隔离/落库/查询/规则输入/旧投影",
        "expectedRejectReason": "ValueMismatchError（错键同总或坏点贡献>0）",
        "unblockCondition": "原四点先1后4与18逻辑点36路径逐键全矩阵验通",
        "requiredSubassertions": ["four_path_3pos_2neg_12receipts", "18_logical_36_path_full_matrix"],
    },
    "PLT-TC-017": {
        "actionClass": "必须实跑", "sharedRun": "C-G3-admission",
        "existingEvidence": "g3-admission-2少桶/乱界/坏和0受理",
        "firstDiff": "缺负桶、重复界、非有限(NaN/Inf)和逐类混合法、合法修正新键及坏点事实/规则输入0",
        "minimalAction": "C-G3补全畸形直方图逐类混合法、合法修正新键与坏点事实/规则输入0",
        "expectedRejectReason": "ValueMismatchError（坏直方图受理>0或污染规则输入）",
        "unblockCondition": "全畸形类混合法、修正新键与坏点零贡献验通",
        "requiredSubassertions": ["malformed_hist_basic_zero", "neg_dup_nonfinite_mixed_valid_fix_zero_contrib"],
    },
    "PLT-TC-018": {
        "actionClass": "必须实跑", "sharedRun": "C-G3-admission",
        "existingEvidence": "g3-admission-2已送2500ms/3合法与空直方图HTTP 200",
        "firstDiff": "未回查规范总2500ms/3、1000归含上界、桶和3、心跳不增及空分布无延时",
        "minimalAction": "C-G3对已投合法/空直方图与心跳补规范查询回读断言",
        "expectedRejectReason": "ValueMismatchError（回读缺值/上界归桶错/空分布造延时）",
        "unblockCondition": "2500ms/3、1000含上界、桶和3、心跳不增、空分布无延时全部回读验通",
        "requiredSubassertions": ["hist_ingest_200", "hist_query_2500_3_1000_le_heartbeat_empty_no_latency"],
    },
    "PLT-TC-019": {
        "actionClass": "必须实跑", "sharedRun": "C-G3-admission",
        "existingEvidence": "g3-admission-2 CUMULATIVE 5->8及2->4净12与未知100->100",
        "firstDiff": "未知100->100及组件单测不能替代在线无起点首5、同代下降、重排、跨桶缺采与恢复差额一条链",
        "minimalAction": "C-G3在同一CUMULATIVE链补无起点首5、同代下降、重排、跨桶缺采与恢复差额实证",
        "expectedRejectReason": "ValueMismatchError / CUMULATIVE_DECREASE未隔离",
        "unblockCondition": "无起点首5至恢复差额完整在线一条链实证",
        "requiredSubassertions": ["cum_5_8_2_4_net12", "cum_full_chain_first5_decrease_reorder_gap_recover"],
    },
    "PLT-TC-020": {
        "actionClass": "必须实跑", "sharedRun": "C-G3-admission",
        "existingEvidence": "g3-admission-2小数1.5与缺方向0受理、显式0 HTTP 200",
        "firstDiff": "缺负1、超精度与逐因拒收，以及显式零逐键事实与查询回读（HTTP 200不作数值证据）",
        "minimalAction": "C-G3补负1/超精度逐因拒收及显式零逐键落库与查询回读",
        "expectedRejectReason": "ValueMismatchError（拒因缺或显式零无事实回读）",
        "unblockCondition": "负1/超精度逐因拒收与显式零逐键事实查询全验通",
        "requiredSubassertions": ["dec_nodir_zero_accepted", "neg1_overflow_reasons_and_explicit_zero_readback"],
    },
    "PLT-TC-023": {
        "actionClass": "必须实跑", "sharedRun": "C-G3-admission",
        "existingEvidence": "g3-admission-2 Proto逐键2 COMMITTED+1 REJECTED与JSON parsed=3/accepted=2",
        "firstDiff": "JSON缺业务码与三键逐键接纳隔离回执；未显式串联引用G4两种警告及部分拒收不重试",
        "minimalAction": "C-G3补JSON逐键业务码与三键接纳隔离回执，并显式关联G4已证warning/partial不重试证据",
        "expectedRejectReason": "ValueMismatchError / CheckLogicalKeyMapping失败",
        "unblockCondition": "JSON与Proto双编码逐键2+1隔离且引用G4部分拒收不重试闭合",
        "requiredSubassertions": ["proto_2plus1_receipts", "json_2plus1_business_code_per_key_and_g4_ref"],
    },
    "APP-TC-001": {
        "actionClass": "必须实跑", "sharedRun": "C-G3-admission",
        "existingEvidence": "g3-admission-2 200/20/0采样、总Trace 220、组总200、两节点与严格401",
        "firstDiff": "三组键使用了含不同组号的新键，未按同一逻辑200键清单映射各组实际键并做逐键重放净增0",
        "minimalAction": "C-G3先封存统一逻辑200键清单，映射各组实际键并验两节点/两次鉴权拒绝/重放逐键净增0",
        "expectedRejectReason": "ValueMismatchError（check_logical_key_mapping错键同总）",
        "unblockCondition": "同一逻辑200键映射、两节点、两次鉴权拒收与重放逐键净增0全验通",
        "requiredSubassertions": ["sample_200_20_0_220traces", "unified_200_logical_keys_mapping_replay_zero_delta"],
    },
    "APP-TC-003": {
        "actionClass": "必须实跑", "sharedRun": "C-G3-admission",
        "existingEvidence": "g3-admission-2四路3+2基础回执",
        "firstDiff": "现四路各自生成新键不能代同源；缺原两批（2合法及合法/负耗时/冲突各1）双编码双路同键逐序对照",
        "minimalAction": "C-G3按原两批同源逻辑键在双编码双路逐序对照受理与隔离",
        "expectedRejectReason": "ValueMismatchError（非同源键或冲突未隔离）",
        "unblockCondition": "原两批双编码双路同键逐序对照全部验通",
        "requiredSubassertions": ["two_batches_same_source_dual_encoding_dual_path"],
    },
    "INT-TC-006": {
        "actionClass": "直接引用", "sharedRun": "C-G3-ref",
        "existingEvidence": "联合引用PLT-TC-016..020/023与APP-TC-003",
        "firstDiff": "依赖C-G3各项同键矩阵与合法/非法零贡献串联未齐",
        "minimalAction": "不单跑；待C-G3完成P016-020/023与A003后同键串联复核",
        "expectedRejectReason": "PromotionGateError",
        "unblockCondition": "PLT-TC-016..020/023与APP-TC-003全部由04裁定PASS",
        "requiredSubassertions": ["joint_ref_p016_020_023_a003"],
    },
    "PLT-TC-021": {
        "actionClass": "必须实跑", "sharedRun": "C-G4-conflict",
        "existingEvidence": "g4-tx-recovery 20次HTTP 200、1 COMMITTED、7->9及重放版本稳定",
        "firstDiff": "未显式分类统计19个DUPLICATE；仅用accepted=0代值/版单变量冲突分类；未核更正相对初版修订仅+1",
        "minimalAction": "C-G4仅补20并发1 COMMITTED+19 DUPLICATE显式分类、值/版单变量冲突显式原因与更正修订+1（禁重跑024/025/I008）",
        "expectedRejectReason": "ConcurrencyOutcomeError（未分类19重复、accepted=0冒充冲突、修订差!=1）",
        "unblockCondition": "1+19分类、值/版单变量冲突分类及更正修订+1全部验通",
        "requiredSubassertions": ["concurrent_1_committed_19_duplicate", "single_var_value_version_conflicts_and_rev_plus1"],
    },
    "PLT-TC-022": {
        "actionClass": "必须实跑", "sharedRun": "C-G4-conflict",
        "existingEvidence": "g4-tx-recovery会话同文200 DUPLICATE、异文409 CONFLICT、Span ERROR冷读不可变",
        "firstDiff": "换序与换事件测试误用了OTLP指标行而非会话事件自身；缺先终后始、冲突按域可查与冷读不增",
        "minimalAction": "C-G4改用/api/v1/sessions/events自身测换序/换事件/先终后始、按域查冲突及冷读计数不增",
        "expectedRejectReason": "ConcurrencyOutcomeError（指标行冒充会话事件）",
        "unblockCondition": "会话事件自身换序/先终后始/按域查冲突与冷读不增全部验通",
        "requiredSubassertions": ["session_dup200_conflict409_span_error_cold", "session_own_reorder_terminal_first_scoped_conflict"],
    },
    "PLT-TC-026": {
        "actionClass": "必须实跑", "sharedRun": "C-G5-status",
        "existingEvidence": "g5-status-ui #5等待->完成迁移与四消费方清单",
        "firstDiff": "缺四未知与等待初始成功0、排除分母及逐对象库/列表/详情/检查器/导出核对",
        "minimalAction": "C-G5补四未知+等待初始成功0、分母排除与四消费方实际入选/排除成员核对",
        "expectedRejectReason": "StatusValueInconsistencyError（未知/等待计入成功）",
        "unblockCondition": "四未知/等待成功0、分母排除与全链路消费方成员一致",
        "requiredSubassertions": ["trace5_waiting_to_completed", "four_unknown_waiting_zero_success_4consumers_members"],
    },
    "PLT-TC-027": {
        "actionClass": "必须实跑", "sharedRun": "C-G5-status",
        "existingEvidence": "g5-status-ui双序双语徽标、#8 OK正控、#12根OK子错API",
        "firstDiff": "#11将同一手工错误根附503属性，缺独立根ERROR、真实503固定来源及双语详情并列UI证据",
        "minimalAction": "C-G5补独立根ERROR、本地固定503记录来源及双语详情页根OK子错并列证据",
        "expectedRejectReason": "StatusValueInconsistencyError / 缺真实503固定来源",
        "unblockCondition": "独立根ERROR、真实503来源与双语详情并列证据齐备",
        "requiredSubassertions": ["bilingual_list_badges_and_root_ok_child_err_api", "independent_root_err_real_503_source_bilingual_detail"],
    },
    "PLT-TC-028": {
        "actionClass": "必须实跑", "sharedRun": "C-G5-status",
        "existingEvidence": "g5-status-ui回环SSE截断及UNSET状态非OK",
        "firstDiff": "驱动在回环后手设disconnected并另送UNSET，缺同一流对象截断到实际处理的因果、200业务失败、明确取消、迟帧不覆盖等待及未完成成功0",
        "minimalAction": "C-G5追溯同一回环流对象截断至实际处理（禁手填状态），补200业务失败、明确取消、迟帧不覆盖等待及未完成成功0",
        "expectedRejectReason": "StreamCausalityError（手填状态或跨对象伪造）",
        "unblockCondition": "同对象截断因果、200业务失败、取消、迟帧与未完成成功0全验通",
        "requiredSubassertions": ["same_stream_truncation_causality", "http200_biz_fail_cancel_late_frame_zero_success"],
    },
    "PLT-TC-031": {
        "actionClass": "必须实跑", "sharedRun": "C-G6-security",
        "existingEvidence": "g6-security-rollback-6同前缀双域、跨域403/404",
        "firstDiff": "未枚举A仅见的4个目标键、B有权正控及两个伪造键经有权读者与落库差集证零",
        "minimalAction": "C-G6同批双应用双主体枚举A仅见4键、B有权正控及两伪造键落库差集证零",
        "expectedRejectReason": "ValueMismatchError（键枚举缺失或伪造键落库!=0）",
        "unblockCondition": "A仅见4键、B正控与两伪造键零落库差集验通",
        "requiredSubassertions": ["cross_domain_403_404", "enum_4_keys_b_control_2_forged_zero_db_diff"],
    },
    "PLT-TC-032": {
        "actionClass": "必须实跑", "sharedRun": "C-G6-security",
        "existingEvidence": "g6-security-rollback-6同会话18->7->18->403与真实/api/v1/admin/metric-rejections(200->403)",
        "firstDiff": "缺公式、会话、导出、旧页令牌、缓存预热及换A/复授/清空全入口B内容计数泄漏0",
        "minimalAction": "C-G6补齐公式/会话/导出/旧令牌/缓存预热及换A/复授/清空全入口撤授零泄漏",
        "expectedRejectReason": "RejectionEndpointError / 任一入口B泄漏>0",
        "unblockCondition": "全入口撤授、旧令牌/缓存/导出零泄漏及复授清空全验通",
        "requiredSubassertions": ["session_18_7_18_403_and_rejection_acl", "formula_session_export_oldtoken_cache_regrant_clear"],
    },
    "PLT-TC-033": {
        "actionClass": "必须实跑", "sharedRun": "C-G6-security+D",
        "existingEvidence": "15号§3已确认复用G6-6六组UTF-8码点观察(operation_name 127/128/129B->127/128/126B, display.name 255/256/257B->255/256/256B, C05)及C04第五次合取失败基线；真实8192B控制点已定位为OtlpParserService.java L1526-1555(otel.events / EVENT_BYTE_LIMIT)",
        "firstDiff": "output_summary 511/512/513仅HTTP 202/202/400且驱动L357/364存在输入回填/写死持久数；G66S L378缺accepted默认0已修；缺清理后单个SpanEvent对象(otel.events)8191/8192/8193B三界+多字节UTF-8及EVENT_BYTE_LIMIT拒因、关键身份超限与同消息全介质关联(发前/首盘待D)",
        "minimalAction": "C-G6沿OtlpParserService L1526-1555核清理后otel.events 8191/8192/8193B与EVENT_BYTE_LIMIT(禁以512/8192字符会话摘要或整批上限替代)、关键身份超限、真实落库回读及平台介质；按同消息摘要关联D",
        "expectedRejectReason": "TargetFieldBudgetError(缺accepted默认0/input_echo/旁字段代otel.events 8192B/缺EVENT_BYTE_LIMIT/哨兵泄露)",
        "unblockCondition": "otel.events 8191/8192/8193B+EVENT_BYTE_LIMIT、关键身份超限、真实回读、允许值与各平台介质核通并按同消息关联D",
        "requiredSubassertions": ["op128_disp256_6utf8_reused_c05", "otel_events_8192_sanitized_event_byte_limit_and_media"],
    },
    "PLT-TC-034": {
        "actionClass": "必须实跑", "sharedRun": "C-G6-security",
        "existingEvidence": "g6-security-rollback-6同系统双写者混放启动阻断(INVALID_INGEST_WRITER_BINDING)",
        "firstDiff": "分域数据使用了sa与sb不同会话号；需改用同会话短号并交换应用键，核仅A可见及两伪造写不落库（且限定非在线已证配置边界）",
        "minimalAction": "C-G6分流后用同会话短号+交换应用键，核仅A可见及两伪造写零落库",
        "expectedRejectReason": "ValueMismatchError（跨应用泄漏或伪造写落库>0）",
        "unblockCondition": "同会话短号交换键仅A可见与两伪造写零落库实证",
        "requiredSubassertions": ["mixed_startup_deny_non_online", "same_short_session_swap_app_key_zero_forged"],
    },
    "APP-TC-049": {
        "actionClass": "必须实跑", "sharedRun": "C-G6-security",
        "existingEvidence": "g6-security-rollback-6基础双域隔离",
        "firstDiff": "缺两应用各两用户同短号各两轮（Viewer各限4轮），合并换身份/猜键/详情/导出/缓存全验（外部控制台单列）",
        "minimalAction": "C-G6与P031/032/034同批建两应用双主体同短号各两轮，核换身份/猜键/详情/导出/缓存（外部控制台单列）",
        "expectedRejectReason": "RejectionEndpointError / 越权读取或导出>0",
        "unblockCondition": "两应用双主体同短号换身份/猜键/详情/导出/缓存全验通（外部控制台单列）",
        "requiredSubassertions": ["dual_app_dual_user_same_short_id_export_cache"],
    },
    "INT-TC-013": {
        "actionClass": "直接引用", "sharedRun": "C-G6-ref",
        "existingEvidence": "联合引用PLT-TC-031/032/034与APP-TC-049",
        "firstDiff": "依赖C-G6四项均未全部闭环",
        "minimalAction": "不单跑；待C-G6完成P031/032/034与A049后同链复核",
        "expectedRejectReason": "PromotionGateError",
        "unblockCondition": "PLT-TC-031/032/034与APP-TC-049全部由04裁定PASS",
        "requiredSubassertions": ["joint_ref_p031_032_034_a049"],
    },

    # === 5 PACKAGE D (02 独立源端) ===
    "APP-TC-002": {
        "actionClass": "待来源", "sharedRun": "D-02-source",
        "existingEvidence": "02仓只读；R1门禁source02Audit.locatedControlPoints已定位7个应用入口",
        "firstDiff": "缺02独立发送决定（主辅顺逆、重复、仅改版、更正）、合法父未到暂挂、下游缺席及补到去重原件",
        "minimalAction": "由02在工作包D提交脱敏独立源账索引，经04确认后由05仅引用关联（禁止平台接收摘要替代）",
        "expectedRejectReason": "PromotionGateError（缺独立源端证据）",
        "unblockCondition": "02交付并经04接收独立双源/父暂挂/补到去重原件",
        "requiredSubassertions": ["d1_02_independent_send_decisions_parent_hold"],
    },
    "APP-TC-050": {
        "actionClass": "待来源", "sharedRun": "D-02-media",
        "existingEvidence": "02仓只读；平台侧已有PLT-TC-033部分接收与诊断拒绝验证",
        "firstDiff": "缺02同一合成消息发前白名单、出口字节摘要、首盘至本地队列/压缩解压/工具/日志/异常/死信/重放独立链（WAITING_SOURCE）",
        "minimalAction": "由02在工作包D先列生效配置与实际介质清单，按同消息摘要关联发前至首盘/下游介质脱敏与合法保留",
        "expectedRejectReason": "PromotionGateError（WAITING_SOURCE）",
        "unblockCondition": "02交付并经04接收同消息发前至首盘/下游介质独立链原件",
        "requiredSubassertions": ["d2_02_presend_egress_firstdisk_media_chain"],
    },
    "INT-TC-004": {
        "actionClass": "待来源", "sharedRun": "D+B-ref",
        "existingEvidence": "联合引用PLT-TC-007与APP-TC-002/040/047",
        "firstDiff": "缺D源端父子关系证据且B侧P007/A040/A047未齐",
        "minimalAction": "等D源端父子证据与B侧P007/A040/A047齐备后由04联合复核",
        "expectedRejectReason": "PromotionGateError",
        "unblockCondition": "PLT-TC-007与APP-TC-002/040/047均由04裁定PASS",
        "requiredSubassertions": ["joint_ref_p007_a002_a040_a047"],
    },
    "INT-TC-007": {
        "actionClass": "待来源", "sharedRun": "D+C-ref",
        "existingEvidence": "联合引用PLT-TC-021/022/024与APP-TC-002（024已PASS）",
        "firstDiff": "缺D侧APP-TC-002双源发送决定且C侧P021/P022未齐",
        "minimalAction": "等D侧A002与C侧P021/P022齐备后由04联合复核（不重跑024）",
        "expectedRejectReason": "PromotionGateError",
        "unblockCondition": "PLT-TC-021/022/024与APP-TC-002均由04裁定PASS",
        "requiredSubassertions": ["joint_ref_p021_p022_p024_a002"],
    },
    "INT-TC-014": {
        "actionClass": "待来源", "sharedRun": "D+C-ref",
        "existingEvidence": "联合引用PLT-TC-033与APP-TC-050",
        "firstDiff": "缺D侧APP-TC-050发前至实际介质源证且C侧P033 8192B/介质差集未齐",
        "minimalAction": "等D侧A050与C侧P033按同一合成消息摘要关联齐备后由04联合复核",
        "expectedRejectReason": "PromotionGateError",
        "unblockCondition": "PLT-TC-033与APP-TC-050均由04裁定PASS且同消息摘要闭合",
        "requiredSubassertions": ["joint_ref_p033_a050"],
    },
}


def _sha256(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def package_of(case_id: str) -> str:
    if case_id in PKG_EXEMPT:
        return "EXEMPT"
    if case_id in PKG_B:
        return "B"
    if case_id in PKG_C:
        return "C"
    if case_id in PKG_D:
        return "D"
    raise ValueError(f"Case {case_id!r} has no package assignment")


def build_r3_ledger(candidate_promotions: dict[str, dict] | None = None, evidence_resolver=None) -> dict:
    # Verify immutable input hashes first
    assert _sha256(REV14_JSON) == REV14_EXPECTED_SHA, "14-attachment SHA-256 mismatch!"
    assert _sha256(REV15_MD) == REV15_MD_EXPECTED_SHA, "15-review MD SHA-256 mismatch!"
    assert _sha256(REV15_JSON) == REV15_JSON_EXPECTED_SHA, "15-attachment JSON SHA-256 mismatch!"
    assert _sha256(D_ROOT / "D-manifest.json") == D_MANIFEST_EXPECTED_SHA, "D-manifest SHA-256 mismatch!"
    assert _sha256(D_ROOT / "D-input-index.json") == D_INPUT_INDEX_EXPECTED_SHA, "D-input-index SHA-256 mismatch!"
    assert _sha256(D_ROOT / "D-source-ledger.json") == D_SOURCE_LEDGER_EXPECTED_SHA, "D-source-ledger SHA-256 mismatch!"
    assert _sha256(HANDOVER_R3_MD) == HANDOVER_R3_EXPECTED_SHA, "R3 handover SHA-256 mismatch!"
    assert _sha256(FREEZE_MANIFEST) == FREEZE_EXPECTED_SHA, "Freeze manifest SHA-256 mismatch!"

    rev14 = json.loads(REV14_JSON.read_text(encoding="utf-8"))
    rev15 = json.loads(REV15_JSON.read_text(encoding="utf-8"))
    d_input = json.loads((D_ROOT / "D-input-index.json").read_text(encoding="utf-8"))
    d_ledger = json.loads((D_ROOT / "D-source-ledger.json").read_text(encoding="utf-8"))
    matrix = rev14["matrix"]
    assert len(matrix) == 50, f"Expected 50 rows in 14-attachment matrix, got {len(matrix)}"

    # Verify mutually exclusive partition covers all 50 IDs exactly once
    all_sets = [PKG_EXEMPT, PKG_B, PKG_C, PKG_D]
    for i in range(len(all_sets)):
        for j in range(i + 1, len(all_sets)):
            overlap = all_sets[i] & all_sets[j]
            assert not overlap, f"Package partition overlap: {overlap}"
    union = PKG_EXEMPT | PKG_B | PKG_C | PKG_D
    matrix_ids = [r["id"] for r in matrix]
    assert len(set(matrix_ids)) == 50, "Duplicate case IDs in matrix!"
    assert union == set(matrix_ids), f"Partition mismatch: diff={union ^ set(matrix_ids)}"
    assert (len(PKG_EXEMPT), len(PKG_B), len(PKG_C), len(PKG_D)) == (8, 17, 20, 5)

    plt_n = sum(1 for cid in matrix_ids if cid.startswith("PLT-TC-"))
    app_n = sum(1 for cid in matrix_ids if cid.startswith("APP-TC-"))
    int_n = sum(1 for cid in matrix_ids if cid.startswith("INT-TC-"))
    assert (plt_n, app_n, int_n) == (29, 11, 10), f"Unexpected prefix split: {(plt_n, app_n, int_n)}"

    rows = []
    counts_stage13 = {}
    counts_delivery_r2a = {}
    counts_review_14 = {}
    counts_r3_pkg_a = {}
    pkg_counts = {"EXEMPT": 0, "B": 0, "C": 0, "D": 0}
    action_counts = {}

    for m in matrix:
        cid = m["id"]
        pkg = package_of(cid)
        gap = CASE_GAP_SPECS[cid]
        # Work Package A does NOT execute live tests and NEVER promotes cases beyond 14-attachment matrix.review!
        r3_a_status = m["review"]
        pkg_counts[pkg] += 1
        counts_stage13[m["stage13"]] = counts_stage13.get(m["stage13"], 0) + 1
        counts_delivery_r2a[m["delivery"]] = counts_delivery_r2a.get(m["delivery"], 0) + 1
        counts_review_14[m["review"]] = counts_review_14.get(m["review"], 0) + 1
        counts_r3_pkg_a[r3_a_status] = counts_r3_pkg_a.get(r3_a_status, 0) + 1
        action_counts[gap["actionClass"]] = action_counts.get(gap["actionClass"], 0) + 1

        # Explicit non-empty requiredEvidenceKeys bound to each case's sub-assertions & primary artifact
        req_ev_keys = [f"{cid}:{sub}" for sub in gap["requiredSubassertions"]]
        rows.append({
            "id": cid,
            "stage13": m["stage13"],
            "deliveryR2a05": m["delivery"],
            "review14_04": m["review"],
            "r3PkgA_05Suggestion": r3_a_status,
            "r3PkgA_04Ruling": "PENDING_04_REVIEW",
            "group": m["work"],
            "owner": m["owner"],
            "r3Package": pkg,
            "actionClass": gap["actionClass"],
            "sharedRun": gap["sharedRun"],
            "developerReferenceR2a": m.get("developerReference"),
            "review14Assessment": m["assessment"],
            "existingEvidence": gap["existingEvidence"],
            "firstDiff": gap["firstDiff"],
            "minimalAction": gap["minimalAction"],
            "expectedRejectReason": gap["expectedRejectReason"],
            "unblockCondition": gap["unblockCondition"],
            "requiredEvidenceKeys": req_ev_keys,
            "requiredSubassertions": gap["requiredSubassertions"],
            "jointDependencies": JOINT_DEPS.get(cid, []),
            "pkgALiveExecution": "NOT_RUN" if pkg != "EXEMPT" else "EXEMPT_REUSED",
        })

    assert counts_review_14 == {"PASS": 8, "BLOCKED": 41, "WAITING_SOURCE": 1}
    assert counts_r3_pkg_a == {"PASS": 8, "BLOCKED": 41, "WAITING_SOURCE": 1}

    ledger_obj = {
        "schemaVersion": "m1.4-r3-cases-50.v2",
        "batchId": "m14-r3-20261224",
        "package": "A",
        "releaseId": "m14-20261224-r2",
        "freezeManifestSha256": FREEZE_EXPECTED_SHA,
        "initializedFrom": {
            "rev14Json": str(REV14_JSON).replace("\\", "/"),
            "rev14Sha256": REV14_EXPECTED_SHA,
            "rev15Md": str(REV15_MD).replace("\\", "/"),
            "rev15MdSha256": REV15_MD_EXPECTED_SHA,
            "rev15Json": str(REV15_JSON).replace("\\", "/"),
            "rev15JsonSha256": REV15_JSON_EXPECTED_SHA,
            "dManifestSha256": D_MANIFEST_EXPECTED_SHA,
            "dInputIndexSha256": D_INPUT_INDEX_EXPECTED_SHA,
            "dSourceLedgerSha256": D_SOURCE_LEDGER_EXPECTED_SHA,
            "handoverR3Md": str(HANDOVER_R3_MD).replace("\\", "/"),
            "handoverR3Sha256": HANDOVER_R3_EXPECTED_SHA,
        },
        "dPackageReuseSummary": {
            "batch": d_input["batch"],
            "status": rev15["status"],
            "decision5Cases": rev15["decision"],
            "caseInputsCount": len(d_input["caseInputs"]),
            "dFilesCount": len(d_ledger["files"]),
            "dRecordsCount": len(d_ledger["records"]),
            "dMainCount": len(d_ledger["main"]),
            "reuse05": rev15["reuse05"],
            "separateCaseRefs": rev15["separateCaseRefs"],
            "verifiedG6BoundaryBytes": rev15["boundaryBytes"],
            "realEvent8192ControlPoint": "OtlpParserService.java:L1526-1555 (otel.events / EVENT_BYTE_LIMIT)",
            "firstDiskCandidateNote": "SessionBridge L136-159 / PayloadConfiguration / EncryptedPayloadStore / TransactionalSessionEventPublisher 为首盘候选，实际最早耐久提交未证，23行介质矩阵接收为覆盖清单。",
        },
        "denominator": {"total": 50, "PLT": plt_n, "APP": app_n, "INT": int_n},
        "packageSplit": pkg_counts,
        "actionClassCounts": action_counts,
        "statusCounts": {
            "stage13_04": counts_stage13,
            "deliveryR2a_05": counts_delivery_r2a,
            "review14_04": counts_review_14,
            "r3PkgA_05Suggestion": counts_r3_pkg_a,
            "netFormalCaseChange": 0,
        },
        "rows": rows,
    }
    # REAL A1 generation entry point consumes chk.apply_verified_promotions directly on the 50 real rows!
    promo_check = chk.apply_verified_promotions(
        ledger_obj, candidate_promotions=candidate_promotions, evidence_resolver=evidence_resolver
    )
    ledger_obj["promotionGateVerification"] = {
        "checkedRows": promo_check["checkedRows"],
        "evaluatedPromotions": promo_check["evaluatedPromotions"],
    }
    return ledger_obj


def main() -> int:
    ledger = build_r3_ledger()
    out_dir = Path("D:/GitHub/ai-observability/docs/tests/observability/evidence/m14-r3-20261224")
    out_dir.mkdir(parents=True, exist_ok=True)
    out_ledger = out_dir / "m14_r3_cases_50.json"
    out_ledger.write_text(json.dumps(ledger, indent=2, ensure_ascii=False) + "\n", encoding="utf-8", newline="\n")

    # Also write compact B/C/D sub-assertion execution plan & D input requirements
    subplan = {
        "schemaVersion": "m1.4-r3-pkg-a-subassertions.v1",
        "releaseId": "m14-20261224-r2",
        "exempt8": [r for r in ledger["rows"] if r["r3Package"] == "EXEMPT"],
        "packageB17": [r for r in ledger["rows"] if r["r3Package"] == "B"],
        "packageC20": [r for r in ledger["rows"] if r["r3Package"] == "C"],
        "packageD5_inputRequirements": [r for r in ledger["rows"] if r["r3Package"] == "D"],
        "sixPackageRollbackGaps": [
            {
                "package": "PLT-WP-001/002",
                "reused": "g6-security-rollback-6 启用与恢复3条投影摘要37d9ffb1…一致、回退双页隐藏、恢复可用",
                "firstDiff": "缺少回退态(rollback)同批投影摘要及version/scope/waitingState字段覆盖",
                "minimalAction": "与PLT-WP-004/005合并同一三态(enabled/rollback/restore)运行，按键排序核三态完整8字段SHA-256摘要",
                "expectedRejectReason": "RollbackEvidenceError（缺rollback摘要或仅比行数）",
                "unblockCondition": "三态8字段内容摘要全等、回退精确面板退场、恢复范围与值一致",
            },
            {
                "package": "PLT-WP-004/005",
                "reused": "管理员200->404->200、注册写者停写401/403",
                "firstDiff": "原驱动L479将零新收据作为布尔占位传入，缺停写前后逐键收据/趋势/冲突计数器及恢复后新窗新键+1/旧批+0",
                "minimalAction": "与PLT-WP-001/002合批执行，查停写前后收据/趋势/冲突真实计数，恢复后先核原批再新窗投合法新键一次",
                "expectedRejectReason": "RollbackEvidenceError（布尔占位或reader_403替代）",
                "unblockCondition": "停写前后收据/趋势/冲突零增长且恢复新键+1/旧批+0",
            },
            {
                "package": "PLT-WP-006/008",
                "reused": "g6-security-rollback-6两次W8(69文件)装载路径与摘要匹配、4条非空原始listRowStatusCode(UNSET/WAITING_USER/ERROR/OK)与跨域403",
                "firstDiff": "需离线分列W8与r2在授权、缓存、拒绝、撤权与恢复的语义差异，不得以W8代新版已恢复",
                "minimalAction": "优先离线重判并复用G5/G6原件与W8原始listRowStatusCode，仅缺同语义对应时在C定向补证",
                "expectedRejectReason": "RollbackEvidenceError（4态坍塌或人工改投影）",
                "unblockCondition": "W8与r2五维度差异分列清晰、4态原始字段无坍塌、对应恢复证据齐备",
            },
        ],
    }
    out_sub = out_dir / "m14_r3_pkg_a_subassertions.json"
    out_sub.write_text(json.dumps(subplan, indent=2, ensure_ascii=False) + "\n", encoding="utf-8", newline="\n")

    # Write dedicated machine-readable D-package reuse & DF historical direction index per Review #15 §3
    rev15 = json.loads(REV15_JSON.read_text(encoding="utf-8"))
    d_input = json.loads((D_ROOT / "D-input-index.json").read_text(encoding="utf-8"))
    d_ledger = json.loads((D_ROOT / "D-source-ledger.json").read_text(encoding="utf-8"))
    d_reuse = {
        "schemaVersion": "m1.4-r3-d-reuse-index.v1",
        "releaseId": "m14-20261224-r2",
        "dBatch": d_input["batch"],
        "provenance": {
            "review15Md": str(REV15_MD).replace("\\", "/"),
            "review15MdSha256": REV15_MD_EXPECTED_SHA,
            "review15Json": str(REV15_JSON).replace("\\", "/"),
            "review15JsonSha256": REV15_JSON_EXPECTED_SHA,
            "dManifest": str(D_ROOT / "D-manifest.json").replace("\\", "/"),
            "dManifestSha256": D_MANIFEST_EXPECTED_SHA,
            "dInputIndex": str(D_ROOT / "D-input-index.json").replace("\\", "/"),
            "dInputIndexSha256": D_INPUT_INDEX_EXPECTED_SHA,
            "dSourceLedger": str(D_ROOT / "D-source-ledger.json").replace("\\", "/"),
            "dSourceLedgerSha256": D_SOURCE_LEDGER_EXPECTED_SHA,
        },
        "review15Decision": rev15["decision"],
        "reuse05Rules": rev15["reuse05"],
        "separateCaseRefs": rev15["separateCaseRefs"],
        "taggedSourceRefs": rev15["taggedSourceRefs"],
        "runChecks": rev15["runChecks"],
        "caseInputs": d_input["caseInputs"],
        "historicalDF": d_input["historicalDF"],
        "limits": d_input["limits"],
        "dSourceLedgerCounts": {
            "files": len(d_ledger["files"]),
            "records": len(d_ledger["records"]),
            "main": len(d_ledger["main"]),
        },
        "verifiedG6BoundaryBytes": {
            "operation_name": {"127": 127, "128": 128, "129": 126},
            "display.name": {"255": 255, "256": 256, "257": 256},
            "scope": "同输入同合同免重复，不外推至首盘及全介质；output_summary 511/512/513 仅有 HTTP 202/202/400 且原驱动 L357/364 存在输入回填/写死持久数。",
        },
        "realEvent8192ControlPoint": {
            "file": "observability/backend/src/main/java/com/observability/service/OtlpParserService.java",
            "lines": "L1526-1555",
            "targetField": "otel.events",
            "byteBasis": "sanitized single SpanEvent JSON object via objectMapper.writeValueAsBytes(one).length <= 8192",
            "rejectionReason": "EVENT_BYTE_LIMIT",
            "forbiddenSubstitutes": ["safe_projection.output_summary 512 chars", "8192 char session summary", "whole-batch request limit", "HTTP response limit"],
        },
        "firstDiskAndMediaRuling": {
            "candidates": ["SessionBridge L136-159", "PayloadConfiguration L23-47", "EncryptedPayloadStore L54-76", "TransactionalSessionEventPublisher L33-41"],
            "status": "首盘候选，实际最早耐久提交未证；23行介质矩阵接收为覆盖清单，未认定任何路径不适用。",
        },
    }
    out_d = out_dir / "m14_r3_d_reuse_index.json"
    out_d.write_text(json.dumps(d_reuse, indent=2, ensure_ascii=False) + "\n", encoding="utf-8", newline="\n")
    print(f"R3_LEDGER_OK total={ledger['denominator']} pkg={ledger['packageSplit']} status={ledger['statusCounts']['r3PkgA_05Suggestion']} d_refs={len(rev15['taggedSourceRefs'])}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
