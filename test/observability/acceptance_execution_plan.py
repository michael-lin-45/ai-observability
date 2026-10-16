"""Reviewed execution routes, not verdicts. Unknown IDs must be reviewed explicitly."""
from __future__ import annotations

from copy import deepcopy


def _route(readiness, workstream, entry, action, evidence, dependencies=()):
    return dict(readiness=readiness, workstream=workstream, entryPoint=entry,
                action=action, evidenceRequired=evidence, dependencies=list(dependencies),
                executionResult='UNASSESSED')


PROFILES = {
    'bom': _route('LOCAL', 'L1', 'test/observability/test_openjiuwen_compatibility_bom.py',
                  '四组合正确/错配及 commit-only 变化分别建隔离 fixture，核实际四元组和退出码；不升级当前 SDK。',
                  '四组合/错配启动记录、schema hash、commit 前后四元组；单个正常探针不代全案。'),
    'py': _route('LOCAL', 'L2', 'test/observability/e2e-native-jiuwen-reconciliation.spec.mjs',
                 '沿原 Swarm 前端触发无资金副作用业务，逐条核原案缺项；保源出站→可靠事实→SQL/API→五页关联。',
                 '原应用轮次 ID、agent/tool/LLM/terminal、稳定 fact ref 与各页/指标原始值；采样不代可靠事实。'),
    'java': _route('LOCAL', 'L2', 'test/observability/e2e-java-jiuwen-original.spec.mjs',
                   '保 .16/930 制品，按原案补三键/PII/语义/运维量负例；Java 本地 Demo 不冒称官方前端。',
                   '原服务 HTTP/SSE、三键与 kind 对照、工具/模型正文及源/SQL/API/UI；缺项补专门 fixture。'),
    'compare': _route('LOCAL', 'L2', 'test/observability/e2e-jiuwen-page-matrix.spec.mjs',
                      '对照 Python/Java 等价输入，显式比较 canonical 字段及 provenance；旧手机银行仅按原案需求回归，不重演全部历史。',
                      '双源轮次/相同语义字段差异表、授权系统隔离、五页往返；已有单源绿不代双源。'),
    'ui': _route('LOCAL', 'L2', 'test/observability/e2e-system-scope.spec.mjs',
                 '补对应非空页/窄屏/深链/返回/缺信号 fixture；从服务端 meta 到页面逐项验证，不只等页面加载。',
                 'URL/授权集合、SQL/API oracle、内容和布局截图；NOT_IMPLEMENTED/WAITING_SOURCE 原因准确。'),
    'ingest': _route('LOCAL', 'L3', 'observability/backend/src/test/java/com/observability',
                     '在隔离 H2 与自有后端补原案三信号/身份/冲突/台账/回放完整断言，真实 HTTP、库和查询联验。',
                     '原案全部正反样本、ACK/拒收/隔离原因、真实 SQL 与 API；mock 或已有单测只作切片。'),
    'identity_alias': _route('LOCAL', 'L3', 'docs/specs/observability/design/72-openJiuwen七仓AI业务可观测整合-开发详细设计-0927.md',
                             '按N.30.4公共normalizer/schema alias及持久隔离已实现，真实RED后定向39和默认fresh1120通过；下一步原生Python/Java兼容及部署后整链，再按原案完整判定。',
                             'CONFLICTING_SESSION_ALIAS台账/明确拒收、冲突项零业务投影、同值归一/重试幂等；原生Python/Java兼容证据。'),
    'identity_flavor': _route('LOCAL', 'L3', 'docs/specs/observability/design/72-openJiuwen七仓AI业务可观测整合-开发详细设计-0927.md',
                              '按N.30.4允许组合、完整受治理raw隔离、元数据/secret/保留期及失败5xx已实补，定向39和fresh1120通过；下一步原生应用兼容/部署后隔离边界，不以BOM代整案。',
                              '错配quarantine含受治理原始结构/非PII、digest/ref/原因，重试幂等/跨系统ACL/PII负例；仅摘要或日志不够。'),
    'identity_counter': _route('LOCAL', 'L3', 'observability/backend/src/main/java/com/observability/metrics/MetricRejectionLedger.java',
                               'N.30.3治理counter已实补并按真实registry/管理HTTP COUNT 0→0→1→1及fresh1091完整签SYS06；后续包保该正反控制回归，不把原台账切片当成唯一证据。',
                               'obs.metric.unmapped.count确实注册且可读取；合法未知service不增、已知service未知metric精确增1，flush/retry不重计；SQL/HTTP对应。'),
    'insight': _route('LOCAL', 'L3', 'test/observability/e2e-jiuwen-page-matrix.spec.mjs',
                      '隔离配置注入 LLM 不可用/非法 JSON/秘密或 trajectory；核降级、稳定引用及业务写操作为零。',
                      '脱敏后的 LLM 请求与降级原因、结论 fact ref、业务配置/交易/Agent 写调用和前后摘要；不输出秘密。'),
    'metric': _route('LOCAL', 'L3', 'observability/backend/src/test/java/com/observability/metrics',
                     '按原案固定样本逐项核目录/profile/单位/alias/拒收原因；重启行为在隔离进程验证。',
                     '输入→disposition→metric_fact/台账→readiness/UI 明细；合法零与缺数分离，保原版本。'),
    'mapping_compare': _route('LOCAL', 'L3', 'observability/backend/src/test/java/com/observability/metrics/catalog/OpenJiuwenMetricReconciliationTest.java',
                              '旧路径与 profile 对相同固定输入双跑；逐96目录列出可比/缺源和差异，不以 native 新源对账代旧新路径对账。',
                              '原/新路径实际输出、96条逐 ID 对账 CSV、映射变体/alias/缺 type 正反例。'),
    'collector': _route('LOCAL_DEPENDENCY', 'L3', 'test/observability/fixtures/native-reconciliation-collector.yaml',
                        '使用自有隔离 Collector/Redis，补同源 canary、RE2 validate、环境 insert 或失败重试；不故障注入共享库。',
                        '配置 validate 退出码、同 canary 三信号源/库/Redis/查询值及重试/台账；不替客户 G-OTEL-1。',
                        ('本地 Collector 二进制/隔离端口；涉及摘要须隔离 Redis',)),
    'legacy': _route('LOCAL', 'L2', 'test/observability/e2e-jiuwen-page-matrix.spec.mjs',
                     '新建可控手机银行轮次或复跑现行 UI 全套，对原案作新旧比较；不清恢复历史，不默认授权真实交易。',
                     'V3 同口径对账/既有 E2E 完整结果、Trace 视觉和大屏；历史单例兼容不代全流程。'),
    'cache': _route('LOCAL_DEPENDENCY', 'L3', 'observability/backend/src/test/java/com/observability/metrics/CachedMetricQueryServiceTest.java',
                    '隔离启用 Redis 连续同参/跨系统请求，读取实际 key/hit/聚合桶；SQL-only 手工栈不能签缓存。',
                    'A/B 同指标数值、system 前缀、第二次命中、metrics_agg；不污染共享缓存。',
                    ('隔离 Redis；明确启用缓存的测试 profile',)),
    'prom': _route('LOCAL_DEPENDENCY', 'L3', 'observability/backend/src/test/java/com/observability/metrics/MetricQueryAdapterContractTest.java',
                   '另起隔离 Prometheus/SQL 同窗源；补 recording rules/换代窗口/告警和双 adapter 比较，不能拿 SQL-only 代签。',
                   'promtool check、实际 PromQL/SQL 同身份同窗口结果、换代/负样本/告警证据。',
                   ('本地 Prometheus/promtool 与 recording rules；双 adapter 实际数据',)),
    'release': _route('LOCAL_DEPENDENCY', 'L5', 'docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md',
                      '集成冻结后逐项执行依赖树、Collector/promtool、泄露 canary、双 profile API；所有子门完整才签。',
                      '原发布门逐项退出码/新制品 SHA/泄露检查与 API 差异；不从 Maven 单独绿色推整门。',
                      ('本地 Collector/Prometheus 工具与集成冻结快照',)),
    'hygiene': _route('LOCAL', 'L5', 'test/observability/jiuwen_delivery_artifacts_test.py',
                      '冻结交付范围后扫描配置/日志/精选证据，秘密和真实部署地址不得出库；先人工复核误报，不能只扫源码。',
                      '逐文件扫描范围/规则版本/脱敏结果/文件SHA；不把本机localhost占位符当生产内网凭据，也不输出命中原文。'),
    'mysql_deferred': _route('LOCAL_DEPENDENCY', 'L1', 'observability/backend/src/test/java/com/observability/ingest/SystemResolverSystemCodeTest.java',
                             '先核 H2 显式列种子/NULL 唯一性；MySQL 一致性按用户延期保未验，不安装以凑全绿。',
                             'H2 正反例与种子实际落位；MySQL 真实结果另列，不用 H2 代签。',
                             ('MySQL 演练用户已延期；全案仍含该条件',)),
    'migration': _route('LOCAL', 'L3', 'observability/backend/src/test/java/com/observability/session/SessionIdentityMigrationTest.java',
                        '仅对副本/隔离旧库核复合身份碰撞、回滚拒绝或幂等；不在共享库重跑破坏性迁移。',
                        '迁移前后内容/主键摘要、冲突 SQL 或二次0变更；保原库。'),
    'contract_scope': _route('LOCAL', 'L1', 'observability/backend/src/test/java/com/observability/security/SystemScopeHttpContractTest.java',
                             '1011已按I-14同步原案：真实HTTP核403、可读拒绝原因且零全集回退；对象详情仍同形404，不放宽授权。',
                             '00/72/用例同批一致性、已有可读数据时未知systemKey的真实403负例。'),
    'contract_history': _route('LOCAL', 'L1', 'docs/tests/observability/恢复历史库最小兼容修复-20261010.md',
                               '1011已限定原案前置：原单系统旧库fixture可归mbank；混合恢复库按可靠身份保值，严禁批量改归属。仅测隔离副本。',
                               '原SpringAI旧库迁移fixture与混合库保归属/内容守恒；不按日期猜system。'),
    'studio': _route('PHASE2', 'L1', 'observability/backend/src/test/java/com/observability/studio',
                     '一期轨A已完成不重装；可补源/游标/schema/PII合同，但生产通道需共享query/UI接线及实际源DB，不以SP探针代正式案。',
                     '生产同构mode/status/schema、源DB→共享API/UI/ACL、游标/重启/正文治理；合同fixture仅部分证据。',
                     ('Studio生产DB/schema/允许业务入口；尚缺共享查询/UI整链；后续阶段',)),
    'finance': _route('EXTERNAL', 'L2', 'docs/tests/observability/jiuwen-external-gates-readiness-20261011.md',
                      '等可控Finance环境及交易授权；原Rail/SSE/receipt→可靠事件→平台终态完整对账，不以LLM文字/HTTP200或BankTools stub代成功。',
                      '真实沙箱receipt/失败取消定义与源/事实/SQL/API/UI逐轮对账。',
                      ('用户提供Finance/icbc沙箱、账号与明确交易授权',)),
    'customer': _route('EXTERNAL', 'L3', 'docs/tests/observability/jiuwen-external-gates-readiness-20261011.md',
                       '客户提供实际YAML/ConfigMap、端点及探针权限后逐信号核G-OTEL-1；可先准备本地反例但不代客户签。',
                       '实际部署配置/validate、effective endpoint、源canary/平台可见/保原日志管道及同源掩码。',
                       ('客户Collector实例/配置/网络TLS/允许变更范围',)),
    'sink': _route('EXTERNAL', 'L3', 'docs/tests/observability/jiuwen-external-gates-readiness-20261011.md',
                   '先决定本期是否启用及可控实例，再核fan-out/单sink故障/PII/版本/深链；ReliableFact不默认外发。',
                   '同trace identity本地一次/两个sink回执、降级ledger、掩码与实际深链；不把模拟sink算客户通过。',
                   ('用户选择可选能力并提供或授权本地自建Tempo/Langfuse实例',)),
    'sink_disabled': _route('LOCAL', 'L3', 'test/observability/e2e-native-jiuwen-reconciliation.spec.mjs',
                            '保持全部external sink disabled，记录外发目标/调用为0，同时跑原生完整链及五页；不能只看配置disabled。',
                            '外发网络观测、完整本地trace/metric/log/fact/五页面同轮证据。'),
    'performance': _route('LOCAL', 'L4', 'observability/backend/src/test/java/com/observability/ingest',
                          '隔离同进程/同批1000span、固定payload预热后交替开启/关闭掩码；保原<=20%判据与所有失败轮次。',
                          '逐轮原始时长、样本配置/机器暂停情况、同数值基线和增幅；不能以操作量计数或冷洞察代签。'),
}


ROUTES = {}


def _assign(profile, stem, numbers):
    for number in numbers:
        case_id = f'{stem}-{number:02d}'
        if case_id in ROUTES:
            raise ValueError(f'duplicate route: {case_id}')
        ROUTES[case_id] = profile


for _profile, _stem, _numbers in (
    ('bom', 'OJ-BOM', (4, 5)), ('studio', 'OJ-BOM', (6,)),
    ('py', 'OJ-E2E', (1,)), ('java', 'OJ-E2E', (2,)), ('finance', 'OJ-E2E', (3,)),
    ('compare', 'OJ-E2E', (4,)), ('ui', 'OJ-E2E', (5, 6)),
    ('ingest', 'OJ-IDENT', (2,)), ('identity_alias', 'OJ-IDENT', (3,)), ('identity_flavor', 'OJ-IDENT', (4,)),
    ('insight', 'OJ-INSIGHT', (3, 4, 5, 6)),
    ('java', 'OJ-JAVA', (2, 3, 4, 6)), ('compare', 'OJ-JAVA', (5,)),
    ('finance', 'OJ-LIFE', (2, 3)), ('ingest', 'OJ-LIFE', (5, 6)),
    ('ingest', 'OJ-LOG', (3, 4, 6)), ('ui', 'OJ-LOG', (5,)),
    ('metric', 'OJ-METRIC', (3, 5, 6)), ('py', 'OJ-PY', (1, 3, 4, 5, 6)),
    ('customer', 'OJ-PY', (2,)), ('hygiene', 'OJ-SEC', (4,)),
    ('ingest', 'OJ-SEC', (5,)), ('collector', 'OJ-SEC', (6,)),
    ('ingest', 'OJ-SESSION', (3, 6)), ('py', 'OJ-SESSION', (5,)),
    ('sink_disabled', 'OJ-SINK', (1,)), ('sink', 'OJ-SINK', (2, 3, 4, 5, 6)),
    ('studio', 'OJ-STUDIO', (1, 2, 3, 4, 5, 6)),
    ('ui', 'OJ-TOPO', (1, 2, 3, 4, 5, 6)), ('ui', 'OJ-TRACE', (1, 2, 3, 4, 5, 6)),
    ('ingest', 'TC-ADM', (1, 4)), ('ingest', 'TC-CODE', (1, 2, 5, 6, 7)),
    ('mysql_deferred', 'TC-CODE', (8,)), ('ingest', 'TC-FP', (4,)),
    ('migration', 'TC-FP', (5,)), ('cache', 'TC-FP', (6,)),
    ('customer', 'TC-GATE', tuple(range(1, 10))), ('metric', 'TC-KEY', (8, 9, 10)),
    ('studio', 'TC-LCSEC', (1, 2, 3, 4, 6, 7, 8)),
    ('mapping_compare', 'TC-MAPE', (1, 2, 3, 4, 6, 7, 8)),
    ('metric', 'TC-MAPV', (5, 6, 7)), ('studio', 'TC-MODE', tuple(range(1, 9))),
    ('ingest', 'TC-QRY', (1, 8, 9)), ('prom', 'TC-QRY', (2, 3)),
    ('cache', 'TC-QRY', (4,)), ('contract_scope', 'TC-QRY', (6,)),
    ('legacy', 'TC-REG', (1, 3)), ('prom', 'TC-REG', (4,)), ('release', 'TC-REG', (5,)),
    ('ingest', 'TC-SEC', (1, 2, 3, 4, 5, 7, 9, 10, 11)), ('collector', 'TC-SEC', (6, 8)),
    ('prom', 'TC-SKEW', (1,)), ('ingest', 'TC-SKEW', (6, 7, 8)),
    ('collector', 'TC-STO', (5,)), ('performance', 'TC-STO', (8,)),
    ('ingest', 'TC-SYS', (2, 3, 4, 5, 10)), ('identity_counter', 'TC-SYS', (6,)), ('collector', 'TC-SYS', (8,)),
    ('contract_history', 'TC-SYS', (11,)), ('migration', 'TC-SYS', (12,)),
    ('ui', 'TC-UI', (1, 2, 3, 4, 6)),
):
    _assign(_profile, _stem, _numbers)


def plan_for(case_id: str) -> dict:
    if case_id not in ROUTES:
        raise ValueError(f'unclassified acceptance case: {case_id}; review before execution')
    result = deepcopy(PROFILES[ROUTES[case_id]])
    result['profile'] = ROUTES[case_id]
    return result
