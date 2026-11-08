# D74 请求计数与共享原SDK入场来源

2026-11-08，W c61e8db、R42c3a57f、S4519f783；规则2026-11-05.r2。档4：A1条件装配、独立指标出口及平台真实wire组件验证。沿D73下一单元，不重审项目，不重做D71/D72已闭子门。

目标：REL-016 `ai.agent.http.request.count`，unit=1，只计原SDK私有typed受理见证且新持久input登记。默认关闭，显式SDK_USER_REQUEST_V1；只Root/固定部署tuple，不由HTTP200、公开metadata、日志、任意INPUT_REQUIRED或journal总数授予计数。恢复/重放不加，不发AGT-001/RUN-002/成功率，不把入场当Run开始或终态。

D74-DEC-01：兼容既有UserHandoffMetricBinding bean类型，内部成为唯一入场owner；旧handoff开关开时由旧配置创建，可附加请求writer；仅请求开时新配置创建同一类型owner。四种开关组合及反向配置注册次序必须稳定，绝不两个BPP争同一Runtime观察者。不新增R API/Redis schema或迁移。
D74-DEC-02：`bank.user-request-metrics.enabled=false`/缺省不创建请求writer；启用需source-version=SDK_USER_REQUEST_V1及system-key/service-name/producer-id/source-agent-id/source-producer/endpoint。两writer分别保留scope和producer/resource、都DELTA；共用source tuple必须一致，先全部校验再分配SDK资源。request scope=openjiuwen.user.request.v1，只加agent_id固定标签，不伪报未见证的HTTP endpoint，不加session/turn高基数。
D74-DEC-03：writer故障彼此隔离，不影响原业务。相同持久input只新登记时观察，不承诺崩溃/传输exactly-once或恢复回填；disabled/错误版本/错tuple/缺Root/第二Root/混旧Runtime须可判。默认关闭不能触发新API链接或网络SDK分配；保留旧handoff诊断与scope语义。
D74-DEC-04：指定SQL权威路径验证实际原始OTLP→metric_fact/MetricQueryPort；D73缺终态拒算必须继续有效，不能因新REL-016把REL-005变成假0。REL-001可按原1m数据派生，AGT-002缺Run来源仍NO_DATA。Prometheus D73-P01原规则仍OPEN，未改未跑，不签双路径。

来源：R/App本轮沿D71已验证冻结JAR；Core/Spec/Ext/Common沿D57A-v2精确SHA，Core外部smoke缺源BLOCKED/NOT_RUN，不改或提交Core。真实POM/create-only源码snapshot/fresh输出，补根目录HandoffKeyword单源fixture；私有Maven可写head/只读tail，不写默认M2。

可失败判据：真实SDK query/stream新输入5条→REL-016=5，关键词3条→BUS-001=3；假typed、回复/metadata改词、人工智能不构造额外请求；只要真实新输入仍计请求。重放0、不同新输入另计；flags独立/唯一Root/版本及来源拒绝/出口503与资源离场。原9项handoff、已有模型meter和银行HTTP合同完整相关类回归；平台用真实命名原文与新请求来源负控、D73完整类及SQL授权/读预算回归。

允许文件：A1上述装配/共享绑定/OwnedMeter/metadata、必要新测试、平台新wire测试及D73相关测试复用，本计划/报告/精选证据与总表/问题表/00/79增量；E:/Jiuwen-d74-user-request-1108私有输出，E:/Jiuwen-d74-originals-1108原件。用户规则/config/MetricFact原改动不覆盖/暂存，不自动合外包、不起新agent、不推远端。

停止点：A1源码/打包组件和真实wire/H2合同。新六银行依赖闭包/平台新JAR/七问新native和页面需下一独立单元；不拼D72旧包绿。正式94不变、AGT-020 WAITING_SOURCE、四场景PARTIAL。清理仅本轮独立构建副本，先独立留存/逐SHA再直接删；自动审核拒绝即保留，D67/D68/D72/D73已拒路径不重试。

## 本轮结果与D60新增约束

最终A1完整9类54项、平台完整13类104项零F/E/SKIP；原始5新输入→REL-016=5，关键词3→BUS-001=3，旧R四flags对照通过。源码/打包/wire/H2限定交付，新银行闭包/部署/页面另D75。用户D60补充核现行源码/原件后补数值、缓存、第10单位负控，并将真实ECharts隔离测试加强为完整合法17字段，最终当前UI6文件82项零失败/跳过；没有新D60原生执行。先前54项2F/2E及首UI82原件保留，未拼签。清理自动审批拒绝，删除0B，不绕过。详[报告](../tests/observability/Jiuwen-Java高码-M1-D74请求计数共享入场与D60补充核对报告-1108.md)。

D74-DEC-05：响应用户D60新增说明，按当前源码SHA复用适用证据；补JSON number/缓存硬约定及第10类单位负控。发现原图表负控不完整，改为先验完整17字段AVAILABLE再验真实图源隔离；不改D60生产、不由离线数学冒原生运行，不抹既有隔离入口证据。
