"""Authoritative 50-case M1 denominator table aligned 1:1 with 04's review 11 §5.

Strictly enforces:
- Total = 50 distinct case IDs (no range compression, no extra/missing IDs).
- PLT = 29 (PLT-TC-001..012, 016..028, 031..034)
- APP = 11 (APP-TC-001..005, 019, 040, 045, 047, 049, 050)
- INT = 10 (INT-TC-001..008, 013, 014)
- Historical 04 verdicts from 11 §5: 12 PASS, 36 BLOCKED, 1 FAIL, 1 WAITING_SOURCE.
"""

CASES_50 = [
    # PLT (29)
    {"id": "PLT-TC-001", "prefix": "PLT", "hist": "BLOCKED", "group": "G2", "owner": "01/05", "summary": "首抓前20笔/10 Trace、连续原始20/20、冷读、趋势与授权页面"},
    {"id": "PLT-TC-002", "prefix": "PLT", "hist": "PASS", "group": "G1", "owner": "01/05", "summary": "独立145行逐行复算与固定批单批核对"},
    {"id": "PLT-TC-003", "prefix": "PLT", "hist": "BLOCKED", "group": "G1", "owner": "01/05", "summary": "银行A 10060/4=2515装载、同窗趋势隔离与刷新后独立网络"},
    {"id": "PLT-TC-004", "prefix": "PLT", "hist": "BLOCKED", "group": "G1", "owner": "01/05", "summary": "银行B 累计9947/4=2486.75、热冷对应与刷新后独立网络"},
    {"id": "PLT-TC-005", "prefix": "PLT", "hist": "BLOCKED", "group": "G1", "owner": "01/05", "summary": "同键Redis脏值免疫、47行失配1行WAITING_EVALUATION/隐藏/恢复、无清单/显式零/外部等待"},
    {"id": "PLT-TC-006", "prefix": "PLT", "hist": "FAIL", "group": "G2", "owner": "01/05", "summary": "在线metric_fact不可读降级UNAVAILABLE(单查/批查/中英页面+刷新)及恢复9；Prom 15s相位/跳抓/重启新样本"},
    {"id": "PLT-TC-007", "prefix": "PLT", "hist": "BLOCKED", "group": "G1", "owner": "01/05", "summary": "DF主答3846->9493、8轮16调用、重复读净增0与版本对应"},
    {"id": "PLT-TC-008", "prefix": "PLT", "hist": "PASS", "group": "G1", "owner": "01/05", "summary": "DF原群8/证零14/撤回6核心分窗与未受理对照"},
    {"id": "PLT-TC-009", "prefix": "PLT", "hist": "BLOCKED", "group": "G1", "owner": "01/05", "summary": "加权100/4=25、零分母、10/1与90/3反序及缺失刷新"},
    {"id": "PLT-TC-010", "prefix": "PLT", "hist": "PASS", "group": "G1", "owner": "01/05", "summary": "分钟峰0.1、仅五分钟无峰、仅左界单批和双页无值"},
    {"id": "PLT-TC-011", "prefix": "PLT", "hist": "PASS", "group": "G2", "owner": "01/05", "summary": "真实合成Token方向点三代10/3/13/13/1->开桶排除->12/4/16/8/2、独立峰值1/60与12视图刷新"},
    {"id": "PLT-TC-012", "prefix": "PLT", "hist": "PASS", "group": "G2", "owner": "01/05", "summary": "缺序119/120s未封、补齐6、变版屏障与迟到再封"},
    {"id": "PLT-TC-016", "prefix": "PLT", "hist": "BLOCKED", "group": "G3", "owner": "01/05", "summary": "三处错名/错单位拒绝与修正批双编码双出口"},
    {"id": "PLT-TC-017", "prefix": "PLT", "hist": "BLOCKED", "group": "G3", "owner": "01/05", "summary": "负桶/少桶/界序/坏桶和/非有限/混合/修正与规则输入"},
    {"id": "PLT-TC-018", "prefix": "PLT", "hist": "BLOCKED", "group": "G3", "owner": "01/05", "summary": "2500ms/3、1000含上界桶、累计心跳与空分布"},
    {"id": "PLT-TC-019", "prefix": "PLT", "hist": "BLOCKED", "group": "G3", "owner": "01/05", "summary": "真实累计入口5->8、2->4净12、首点未知、下降隔离与新基线恢复"},
    {"id": "PLT-TC-020", "prefix": "PLT", "hist": "BLOCKED", "group": "G3", "owner": "01/05", "summary": "小数、精度、缺方向与显式零逐键去向"},
    {"id": "PLT-TC-021", "prefix": "PLT", "hist": "PASS", "group": "G4", "owner": "01/05", "summary": "并发1收19重、改值/仅改版冲突保7、更正9及重放版本不变"},
    {"id": "PLT-TC-022", "prefix": "PLT", "hist": "BLOCKED", "group": "G4", "owner": "01/05", "summary": "乱序业务失败、同事件互换序号、同序换事件、Span原终态冷读与授权冲突查询"},
    {"id": "PLT-TC-023", "prefix": "PLT", "hist": "BLOCKED", "group": "G3", "owner": "01/05", "summary": "独立2+1部分响应、零拒告警及摘要无键核协议与收据"},
    {"id": "PLT-TC-024", "prefix": "PLT", "hist": "BLOCKED", "group": "G4", "owner": "01/05", "summary": "提交前503零收据、提交后实测失响应/断连30s、9键持久与同库重启按键查账重放净10"},
    {"id": "PLT-TC-025", "prefix": "PLT", "hist": "PASS", "group": "G4", "owner": "01/05", "summary": "429/503/400/409/部分确认响应分类、预算与成功转发"},
    {"id": "PLT-TC-026", "prefix": "PLT", "hist": "BLOCKED", "group": "G5", "owner": "01/05", "summary": "#1-#14四未知一等待及#5完成前后、真实消费者等待排除与分母成员"},
    {"id": "PLT-TC-027", "prefix": "PLT", "hist": "PASS", "group": "G5", "owner": "01/05", "summary": "双序列表、根子关系与#13/#14中英恢复徽标"},
    {"id": "PLT-TC-028", "prefix": "PLT", "hist": "BLOCKED", "group": "G5", "owner": "01/05", "summary": "迟到取消、业务失败、同一对象环回SSE截断关联与未完成不计成功"},
    {"id": "PLT-TC-031", "prefix": "PLT", "hist": "PASS", "group": "G6", "owner": "01/05", "summary": "双域同短号各4条子集、403/404、空授权与未注册写负控"},
    {"id": "PLT-TC-032", "prefix": "PLT", "hist": "BLOCKED", "group": "G6", "owner": "01/05", "summary": "真实隔离Redis同会话18->7->18->空授权403覆盖列表/详情/单批指标/旧页/令牌/公式/日志/导出/缓存/拒绝账"},
    {"id": "PLT-TC-033", "prefix": "PLT", "hist": "BLOCKED", "group": "G6", "owner": "01/05", "summary": "节点名/展示/事件128/256/8192字节边界、允许正控、受限哨兵全介质零泄露"},
    {"id": "PLT-TC-034", "prefix": "PLT", "hist": "BLOCKED", "group": "G6", "owner": "01/05", "summary": "同系统双应用混放禁开、分流与伪造写隔离"},
    # APP (11)
    {"id": "APP-TC-001", "prefix": "APP", "hist": "BLOCKED", "group": "G3", "owner": "02/05", "summary": "独立同键采样200/20/0、两节点、重放净增0与鉴权拒绝明细"},
    {"id": "APP-TC-002", "prefix": "APP", "hist": "BLOCKED", "group": "G3", "owner": "02/05", "summary": "主副源顺逆序与冲突、合法父键未到暂挂决定与未入账证据"},
    {"id": "APP-TC-003", "prefix": "APP", "hist": "BLOCKED", "group": "G3", "owner": "02/05", "summary": "JSON/Proto×直连/冻结Collector各3合法2异常、18逻辑点/36路径逐键归属"},
    {"id": "APP-TC-004", "prefix": "APP", "hist": "BLOCKED", "group": "G2", "owner": "02/05", "summary": "UTC午夜、五分钟右端、右端后1ms与1ns、三窗各一及先1、3后补2"},
    {"id": "APP-TC-005", "prefix": "APP", "hist": "BLOCKED", "group": "G1", "owner": "02/05", "summary": "90/9、峰0.1与撤回保留，补缺失刷新及空窗页面"},
    {"id": "APP-TC-019", "prefix": "APP", "hist": "PASS", "group": "G1", "owner": "02/05", "summary": "LC3固定轨14+6与别名反例（旧回调FAIL留后续）"},
    {"id": "APP-TC-040", "prefix": "APP", "hist": "BLOCKED", "group": "G1", "owner": "02/05", "summary": "DF八轮方向与分版、固定逆序/重复读净增0"},
    {"id": "APP-TC-045", "prefix": "APP", "hist": "PASS", "group": "G1", "owner": "02/05", "summary": "历史固定五成一败结论保留"},
    {"id": "APP-TC-047", "prefix": "APP", "hist": "BLOCKED", "group": "G1", "owner": "02/05", "summary": "DF分窗8/6/14、原群/证零分母与旧值失效见证"},
    {"id": "APP-TC-049", "prefix": "APP", "hist": "BLOCKED", "group": "G6", "owner": "02/05", "summary": "双应用双主体各两轮、详情/导出/缓存与同前缀正控"},
    {"id": "APP-TC-050", "prefix": "APP", "hist": "WAITING_SOURCE", "group": "G3/G6", "owner": "02", "summary": "02同消息发前白名单与首盘、受限值零泄露与合法边界（只读仓缺口另列）"},
    # INT (10)
    {"id": "INT-TC-001", "prefix": "INT", "hist": "BLOCKED", "group": "G2", "owner": "04/05", "summary": "固定闭桶与故障联合：复用PLT-001/005/006与APP-004"},
    {"id": "INT-TC-002", "prefix": "INT", "hist": "BLOCKED", "group": "G1", "owner": "04/05", "summary": "双银行固定窗联合：复用PLT-003/004"},
    {"id": "INT-TC-003", "prefix": "INT", "hist": "PASS", "group": "G1", "owner": "04/05", "summary": "LC3固定轨及别名反例联合：复用APP-019"},
    {"id": "INT-TC-004", "prefix": "INT", "hist": "BLOCKED", "group": "G1", "owner": "04/05", "summary": "DF主答与标题联合：复用PLT-007、APP-040/047及合法无父见证"},
    {"id": "INT-TC-005", "prefix": "INT", "hist": "BLOCKED", "group": "G1", "owner": "04/05", "summary": "公式与15版刷新层联合：复用PLT-009、APP-004/005"},
    {"id": "INT-TC-006", "prefix": "INT", "hist": "BLOCKED", "group": "G3", "owner": "04/05", "summary": "双编码双路、部分响应与真实累计联合：复用PLT-016..020/023与APP-001/003"},
    {"id": "INT-TC-007", "prefix": "INT", "hist": "BLOCKED", "group": "G4", "owner": "04/05", "summary": "事务与恢复联合：复用PLT-021/022/024与APP-002"},
    {"id": "INT-TC-008", "prefix": "INT", "hist": "BLOCKED", "group": "G4", "owner": "04/05", "summary": "同一25键经退避恢复与查账对应联合：复用PLT-025"},
    {"id": "INT-TC-013", "prefix": "INT", "hist": "BLOCKED", "group": "G6", "owner": "04/05", "summary": "同会话多入口权限与双应用隔离联合：复用PLT-031/032/034与APP-049"},
    {"id": "INT-TC-014", "prefix": "INT", "hist": "BLOCKED", "group": "G6", "owner": "04/05", "summary": "发前脱敏首盘与平台介质预算联合：复用PLT-033与APP-050"},
]

EXPECTED_PLT_IDS = (
    {f"PLT-TC-{i:03d}" for i in range(1, 13)}
    | {f"PLT-TC-{i:03d}" for i in range(16, 29)}
    | {f"PLT-TC-{i:03d}" for i in range(31, 35)}
)
EXPECTED_APP_IDS = {
    "APP-TC-001", "APP-TC-002", "APP-TC-003", "APP-TC-004", "APP-TC-005",
    "APP-TC-019", "APP-TC-040", "APP-TC-045", "APP-TC-047", "APP-TC-049", "APP-TC-050",
}
EXPECTED_INT_IDS = {f"INT-TC-{i:03d}" for i in range(1, 9)} | {"INT-TC-013", "INT-TC-014"}


def assert_50_case_denominator(cases=CASES_50) -> dict:
    ids = [c["id"] for c in cases]
    assert len(ids) == 50, f"Expected 50 rows, got {len(ids)}"
    assert len(set(ids)) == 50, "Duplicate case IDs found"
    plt_ids = {c["id"] for c in cases if c["prefix"] == "PLT"}
    app_ids = {c["id"] for c in cases if c["prefix"] == "APP"}
    int_ids = {c["id"] for c in cases if c["prefix"] == "INT"}
    assert plt_ids == EXPECTED_PLT_IDS, f"PLT set mismatch: {plt_ids ^ EXPECTED_PLT_IDS}"
    assert app_ids == EXPECTED_APP_IDS, f"APP set mismatch: {app_ids ^ EXPECTED_APP_IDS}"
    assert int_ids == EXPECTED_INT_IDS, f"INT set mismatch: {int_ids ^ EXPECTED_INT_IDS}"
    hist_counts = {}
    for c in cases:
        hist_counts[c["hist"]] = hist_counts.get(c["hist"], 0) + 1
    assert hist_counts == {"PASS": 12, "BLOCKED": 36, "FAIL": 1, "WAITING_SOURCE": 1}, (
        f"Historical 11 §5 verdict counts mismatch: {hist_counts}"
    )
    return {
        "total": len(ids),
        "plt": len(plt_ids),
        "app": len(app_ids),
        "int": len(int_ids),
        "historicalCounts": hist_counts,
    }


if __name__ == "__main__":
    print(assert_50_case_denominator())
