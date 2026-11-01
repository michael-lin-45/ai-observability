# AI洞察 · 主链入库与Ready复核（2026-10-26）

本轮审核两份R126实施报告，并读取当前源码及既有落盘证据。**结论：入库已取得实质进展；T13/R2只能认部分通过，Ready及DIAG整门仍有判定缺口。九格、排空和精确业务对账是原合同必需项，不能降为不阻断签收的“深化”。**

本轮未运行Maven、探针或浏览器，未启停服务、连接数据库、操作共享事实或修改记忆。下述5/5、9/9和7/7均为既有输出的审核，不是本轮新跑结果。18份输入的路径/SHA及安全摘要见[review-facts.json](../../tests/observability/evidence/ai-insight-main-ready-review-20261026/review-facts.json)。不把新的审核意见写回原JSON以改变历史。

## 1. 可以保留的进展

| 项目 | 可认定事实 | 验收边界 |
|---|---|---|
| 启动失败归因 | 已转向检查bootstrap和端口异常，不再用关闭日志直接归因他方 | 新撤回JSON仍把9092误写为19092；须按原日志逐轮订正，不作“他方从未干扰”的全称推论 |
| 三路配置 | T13源码显式会话出口19090，Java Agent使用已登记mobile-ai-bank-agent；Micrometer目标14318 | 每路真实Resource和最终system_key仍须分别对账，配置字符串不能替运行输入 |
| 实际入库 | r2-20261026-145110保存计数为spans91、logs299、metric_fact13、session_fact_events2 | 是成功接收/持久化的阶段证据，不是正式ING整例或完整业务成功 |
| 会话事件 | 已存查询中s1、s2两个精确sessionId各1行，system_key均mbank-demo | 还缺eventId、事件类型、sequence、Outbox发送状态和业务终态的贯通 |
| 生命周期 | target-20261026-063651保存XML为5例、0失败/错误/跳过，stdout含阻塞期间readiness503 OUT_OF_SERVICE | 503只是打印；测试5例绿不能证明所有必需Ready断言已存在 |
| 诊断故障 | 故障已移到诊断支路；保存日志9项PASS，主链含故障及对照的观测保留 | 生产者腿编号、严格读取、精确ID和导入可信性仍欠；不续签DIAG-06整例 |

## 2. 必须纠正的判断与遗漏

### 2.1 P1：7/7不满足两条完成业务及精确主链门

原始`traffic.json`两条均HTTP200；s1保存前缀为COMPLETED，s2为**INTERRUPTED**，正在询问投资期限。两条answer都只存160字符，完整JSON不可复核。T13第145行仅检查`sessions.Count == 2`，即便两个请求都异常也可能签局部绿。

INTERRUPTED是合法等待态，不自动判产品故障，但不满足本轮“两条完成只读业务”的正向合同。应沿已有只读用例补齐真实追问，或选择已支持且输入齐全的只读用例；保存可校验的完整安全响应结构/终态与内容摘要，禁止截断后再当合法JSON，禁止捏造终态或假模型回执。若正文敏感，原文只在受控当次产物，普通证据只提升批准字段、摘要和SHA。

`reconciliation-queries.json`中的91条按**service_name**分组，不能由此得“system_key零UNKNOWN”，更不能推logs/metrics全正确。70个trace和51条关联log是宽窗口集合，不证明两个业务请求各自的SERVER trace/log。13条metric_fact未分目录指标/内部操作数，也未核本轮身份、值、时间、源指纹。T13第209–211行只将spans和logs总数大于零作为成功条件，metrics和会话计数仅打印；SQLite存在、文件有字节同样不能代替事件和三信号对账。

### 2.2 P1：Ready实测有价值，但测试与执行入口尚未闭合

生命周期测试第738–739行取得并打印阻塞期503，却没有断言状态/正文；第742行仍等待总体health，第746行核Ready标记；`waitForReadinessReady`没有在这条主断言中使用。正常/重启各轮也多沿总体health路径，T13第66–76行仍只等Started。

统一语义为：Started阶段先于Runner；全部Runner完成后发布ApplicationReadyEvent，随后发布ReadinessState.ACCEPTING_TRAFFIC。**“ACCEPTING_TRAFFIC随Web服务器启动，不等Runner”应撤回。** 总体health是否体现readiness取决于实际健康贡献器/分组，不能推广“health200必等于所有Runner完成”。官方依据：[SpringApplication事件顺序](https://docs.spring.io/spring-boot/3.5/reference/features/spring-application.html#features.spring-application.application-events-and-listeners)、[生命周期与探针状态](https://docs.spring.io/spring-boot/3.5/reference/actuator/endpoints.html#actuator.endpoints.kubernetes-probes.lifecycle)。本轮经Context7解析并查询3.5文档，项目POM为3.5.5；具体行为继续由锁定制品的负控制验证，不升级依赖。

改为确定性阻塞屏障：确认阻塞Runner已进入且未释放，在该期间断言readiness503/OUT_OF_SERVICE、Ready标记缺席；释放后限时断言readiness200/UP、Ready标记及适用的安全业务GET。把同一就绪判据接入实际T13，bootstrap失败/端口冲突/仅Started均不得继续发业务。用受控假readiness始终200、组缺失/坏正文等反例证伪；TCP和总体health只作辅证。不要用固定45秒睡眠推测自己仍处阻塞窗口。

### 2.3 P1：诊断支路位置已改对，但9/9和严格导入仍不足

1. `diag06-fault-round.py:130`参数顺序为leg_id、case_id，第189行反向传入，实际产生case=collector-contained、legId=AIC-DIAG-06；日志也显示PASS AIC-DIAG-06。现导入器期待collector-contained，当前生产者和导入者不兼容，必须经同入口复测。
2. 第91–106行读取器只对缺文件/JSON语法报错；空文件、全空白、非对象JSON仍可不记错，且UTF-8用errors=replace。不能以此声称严格证据读取已全闭。
3. 无泄漏仅搜随机payload串；主链存在用全文子串及固定control-payload，对照未核诊断支路。日志只找fault/invalid/error宽词，配置名即可命中。须返回本轮唯一traceId/spanId，按OTLP结构核主/诊断各自目标、正常对照及允许字段；本轮特定运行错误应有明确语句/processor关联，旧标记或无关错误不得代签。故障原始语句/响应可能含载荷，普通归档只放合成标记和脱敏摘要。
4. `probe_diag.py:655–662`只检查预期腿是子集、无重复及非空faultPayloadValue；没有逐腿要求case和status正确，不要求精确集合，没有runId/SHA绑定，也未消费真实子进程退出。verdict=PASS夹一条FAIL仍可能被导入。非空随机串不等于“本轮身份”。
5. 就绪失败调用Python Popen不存在的destroyForcibly；需用该运行时有效清理入口，并在失败也产出结构化非零结果。缺失故障结果保持NOT_RUN，存在坏结果必须FAIL。

诊断转换propagate导致receiver503而主链仍有副本，应如实分账；不能泛化为传输层无影响。补重复投送/重试的身份对账，不能把主链重试多份算成更多业务请求。

### 2.4 P1：排空、异常收尾和当前制品仍有实现缺口

初读快照（SHA见审核摘要）第172行`collectorStopped`恒真表达式仍在，与§5.26“已修”相反；该值也没有形成完整退出门。固定等15秒、CloseMainWindow、进程退出都不证明SDK/Micrometer、可靠Outbox和Collector已排空。当前脚本没有外层try/finally，失败分支return后无统一清理，最终没有按失败结果退出非零；关闭异常仅打印，H2工具双流顺序读且不检查查询退出码，库URL无IFEXISTS。

脚本还硬编码旧目录jar，未冻结当前class/resource与T13实际jar兼容关系；run目录Force允许重用，预检漏Agent及配置实际占用的端口，ledger仅PID和记录时间，环境未按原状态恢复，管理员/运维凭据硬编码。均属原R126-03/11/15必需项，复用已验证的共用库完成，避免再造并行简化runner。

先停业务产流，核待发事件及flush，保持后端可接收直至Collector完成导出；采队列、发送失败/丢弃差值及后端精确落库结果。关库确认后才离线JDBC读账。平台无实际可验证的优雅停止能力时该腿保持非PASS，并提出最小补口设计；不得把强停或CloseMainWindow包装成SIGTERM/已flush。

### 2.4.1 收尾并发修改复核（不覆写初读快照）

审核期间另一处将T13脚本由240行改为268行，收尾读取的SHA为`a76b2e0b6bad61b02d4d65dc8917e9cb4be714f5ebeee19ead6a5c456eccbf4f`。本审核没有修改它。该版已删除恒真collectorStopped、增加最终非零及作废轮继续收尾，并把计数/文件存在改称子证据，这是有效修正，前述初读问题不可再当作“收尾版仍未删除”。两版绑定见审核JSON；本次未执行该新版。

**该版仍不能签排空：** 第174行搜整份Collector日志`Exporter.*(completed或Sent或shutdown)`，可能命中本轮较早批次，无队列基线/目标批次/SDK或Outbox条件；检查排空时Agent还在运行，不能证明产流已停止。第189行Agent停止用固定true，无论是否强杀；第194/197行只核Collector已退出，强杀也可局部PASS。等待过后强杀不等于优雅flush。第75行新增的是总体health，仍不是直接readiness组断言；Count2/160字符响应、完整finally/身份环境、精确四域对账及九格仍欠。最终非零只能约束已正确实现的断言，不能补偿判据误绿。后续以这一组剩余缺口施工，勿重复修已删除的恒真表达式。

### 2.5 P2：时间列断言和撤回材料仍需收窄

时间列当前isNotEqualTo只证明“变了”，倒退也能过，不是报告中的方向断言。按已确认种子合同设远过去的夹具哨兵与启动前后边界，核实际精度下不倒退且在本轮范围；该保持的created_at不变。producer的created_at仍把actual复制进expected，需按各写入者的明确合同分别核，不能按测试结果豁免所有行或扩大MERGE改动范围。

撤回JSON引用“Port9092alreadyinuse”，却解释为19092冲突自有手工栈；只按原日志确认9092，不猜占用者。默认会话9090配置和返回202不能单独证实具体接收实例，原事件按ID只读核接收方仍是OPEN。已知自身失败已能解释的轮次不得再归因JIUWEN，但这不等于证明“JIUWEN从未干扰任何进程”。不重演历史停进程，不动他方服务。

## 3. 下一步实施顺序与准出

1. **先修工具与反例，不重复搭栈。** 冻结当下源码、制品、配置和run；复用正式runner/lib的Owned身份、环境恢复、双流有界工具及退出聚合。补Count2但HTTP错误/INTERRUPTED、metrics或event缺失、恒真退出、缺finally、错制品/旧结果等行为RED，再GREEN。未Ready拒投业务，非零/缺腿不得整例绿。
2. **补Ready与DIAG的定向门。** 用可控阻塞/释放覆盖503→200，实际T13消费同门；DIAG改正case/legId，严格结构和逐腿状态/同runSHA/真实exit，故障与对照精确ID核主诊断两路。先离线坏输入反例，再一次独立故障轮，不靠日志宽词或旧9/9签收。
3. **一个受控主链窗口完成精确业务验收。** 启动前冻结两条已有只读业务及预期合法终态；真实补齐追问。分业务trace/log、分目录metric及内部操作数、分可靠event/Outbox四类对账，system_key分别核mbank-demo并检查本轮UNKNOWN。SDK/scope与Resource保留最小身份白名单；指标按真实聚合合同核时间/源指纹，不要求通用traceId，也不造业务标记高基数标签。
4. **同一合格版本补九格、排空和正式聚合。** 三信号各正确/无/错token，共九格独立载荷及身份；正向解析/实际入库，负向401且raw精确零新增；先冻结负向前基线，处理合法晚到和固定桶。聚合不可定位时保留NOT_RUN直至原始事实可核。实际排空、关闭、逐层退出失败不能由其它绿项冲抵。更新原50案逐必需腿，不把局部7或9当正式数量。
5. **手工独立验与最终fresh。** 原交付启动入口按环境安全输入凭据，CSRF/form/me/改密重登和普通账号授权，以及真实浏览器终态按S126补齐；手机银行UI、RootBank和openJiuwen Java载体分账。最新改动稳定后一次默认时间戳全量；旧1358/1361及本轮5例输出均保留但不代当前全量。共享T6、TOK-E14及性能/TTL/预取权限不扩。

所有后续施工均受现有用户授权和资源交接约束；本次审核不自动开工。实施入口为[主计划§15.11](../../plans/AI洞察-遗留问题与技术方案-1022.md#aic-main-ready-next-1026)、[82§20](../../specs/observability/design/82-AI洞察后续收口-详细设计-1024.md#aic-main-ready-design-1026)、[测试§28](../../tests/observability/AI洞察-遗留整改-测试方案与用例-1022.md#aic-main-ready-cases-1026)。原S126授权/页面及Q2–Q4未闭门继续，不因本次主链阶段成功消失。
