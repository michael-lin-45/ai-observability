# D73 请求分母与终态缺源拒绝补零

2026-11-08，W f21989a/R42c3a57f/S4519f783，规则2026-11-05.r2。承接D72，只定点查原SDK计数来源与派生查询，不重审整个项目。责任：共享平台SQL派生；档3局部正确性修复。初始源、保护SHA在E:/Jiuwen-d73-terminal-coverage-1108/intake.json。

发现：AGT-002真实分母是AGT-001，不是REL-016；REL-005分母是REL-016。现行RecordingRuleDerivedQuery在分母有数、RUN-002完全缺源时把分子补0；两条既有测试还明确认可这种假0，必须先纠正，再开放新计数来源。原SDK受理私有见证适合REL-016；AGT-001需run开始身份而不能直接以全部journal/HTTP/叶子当Run。D72的10条journal覆盖7用户会话不构成10开始。

D73-DEC-01：本单元先修比率假0，不新发REL-016/AGT-001或成功/错误终态。新增计数与原入场owner共享接缝留下一独立单元，禁止两个owner抢配同一pipeline。
D73-DEC-02：仅当同一授权system、相同求值bucket有真实RUN-002已知其它终态样本时，缺所求result可按观测结果为0；终态完全缺源、异系统、错bucket、未知result或仅value无count不得补0。真实非零比率与原显式0保持；NO_DATA不变成成功/取消/金融终态。不改目录metric_id/单位/公式/目录版本。
D73-DEC-03：异常/取消仅作SDK执行观察，不能冒充业务或资金结论。覆盖证据的STALE/时间必须进入派生元数据，不用新分母掩盖旧终态陈旧。REL-018及其它派生规则语义不顺带改。

可判红：分母有数且无任何RUN-002时，AGT-002/REL-005必须NO_DATA/空点；同system同bucket真实其它终态可得到0；shifted/foreign/unknown不能借证；真实分子/分母及越界拒算仍成立。先以原生产复现，再最小改动；测试用真实H2和生产SQL端口独立核落库，fixture仅构造缺源/负控，不伪造生产数据。

验证：RecordingRuleDerivedQuery完整类、真实SQL/H2缺源负控与ScopeRetention；随后相关SQL查询/派生服务/目录/原BUS-001原文回归，按实际POM fresh/create-only输出、根目录catalog隐式fixture、私有Maven head及只读tails，精确记录所有命令/XML/真实exit/源SHA/起止。只保留本单元源/组件结论；新平台JAR部署/页面、七问新native均NOT_RUN，不借D72旧包签新源。

允许文件：上述生产派生类、对应测试及新增H2组件测试、本计划/报告/精选证据、总表/问题表/00/79本轮增量；E盘本单元私有输出。用户规则、配置、MetricFact原改动不覆盖/不暂存。原件独立归档校验后只对本轮可重建目录进行一次安全清理，若自动审核拒绝立即保留，不绕过；D67/D68/D72已拒清理不重试。正式94不变、AGT-020 WAITING_SOURCE；外部Core smoke仍BLOCKED/NOT_RUN，不提交Core、不起原生资金窗、不推远端。

## 当前结果

原生产干净RED13项2F/0E；最终SQL相关12类98项零F/E/SKIP，fresh classes仅1个生产class变化。源码/组件限定交付，新部署/页面NOT_RUN。D73-P01：Prometheus规则仍同类补零，未改未跑，保留P10完整owner；仅SQL路径已修。清理自动审核拒绝，58,105,900B副本保留/删除0。详[报告](../tests/observability/Jiuwen-Java高码-M1-D73终态缺源比率拒绝补零报告-1108.md)。下一D74只收敛REL-016与原BUS-001共享私有入场owner，不冒发Run/终态。
