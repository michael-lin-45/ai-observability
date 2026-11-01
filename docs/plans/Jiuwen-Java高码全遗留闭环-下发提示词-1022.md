# Jiuwen Java高码全遗留闭环 · 完整下发提示词（1022）

> 本文件是给AI-3的可复制指令。**本次编制/审核不启动施工；只有用户将下方正文实际下发，才授权新增范围。** 下发后按已审合同持续执行，不再每修一个方法就等用户回复。原1020提示词保留历史，以本版及总控§11为接续入口。

## 当前接续短指令（1022合批提交后）

接续本批Runtime `1113ee1c`、platform `2d3c72d`，先读审核§16/总控§11.12及本批验证报告；旧COMPLETED误判和生产缺invocation已修，不重做。Core ac367478、solution e52853a10不变。

继续原Task4→5：统一codec/MAC及来源/profile正控→终态前Task冻结持久化→真实存储重启/四承载同字节→原根四接纳/Agent resume；再receiver-first接Task6/7。补原确认跨输入及hosted OTel-off，不把内存映射当持久化，也不让未验真扩展制造根失败。

不逐方法停问、不重跑33模型或逐修补重包；沿用私有仓、保库及原owner，按新XML/实际退出回写同一看板。94仍77/3/13/1，只有重大合同/安全选择再问。

## 可完整下发的正文

请连续完成Jiuwen Java高码与可观测平台的剩余能力开发、测试和验收。我批准按下列既有合同、总控§11及本指令有边界地实施，包括消费链、M/P/I独立增量、Workflow独立模式、共用余案及最终交付。不要每完成一个类、一个测试或一次提交就停下来问我是否继续；也不要把当前剩余范围缩成“R6、S2、六包冻结”。

### 一、目标、权威与接续方式

先读以下现行入口，旧“未批/尚未创建/下一步Task1 RED”按00及最新记录辨认历史，不从头重做：

1. `D:/GitHub/mobile-ai-bank-demo/AGENTS.md`
2. `D:/GitHub/mobile-ai-bank-demo/docs/specs/observability/design/00-现行口径与作废条款索引-0922.md`
3. `D:/GitHub/mobile-ai-bank-demo/docs/plans/Jiuwen-Java高码16案连续执行总控-1020.md`，优先§11。
4. `D:/GitHub/mobile-ai-bank-demo/docs/specs/observability/design/79-银行工具业务结果消费与跨A2A合同-1019.md`及其消费实施计划、测试件。
5. `D:/GitHub/mobile-ai-bank-demo/docs/specs/observability/design/79-Java高码连续收口补充合同-1020.md`及连续收口测试矩阵。
6. `D:/GitHub/mobile-ai-bank-demo/docs/plans/Jiuwen-Workflow原生图模式-实施计划-1019.md`及其已审详设/16条内部测试。
7. `D:/GitHub/mobile-ai-bank-demo/docs/reviews/observability/Jiuwen-Java高码Task1至3进度及执行策略审核-1021.md`最新§13；旧章节保留历史。总控§11.10与同一遗留看板给出接续；S2生产装配/Tracer已有，不按L01旧误判再造owner。

目标是“原手机UI→真实Java业务/工具→可靠事件与遥测→平台事实/API→原Replay、树/瀑布/运行图、指标、日志”完整闭环，不是增加单测数量。正式94的文档起点为77 PASS/3 FAIL/13 NOT_RUN/1 SKIP，先用计数器实测；全部16未决按总控§11.4逐子门取证。P161专项26目前1 PASS/25 NOT_RUN，单独补签；80/229不并入94，也不借此指令扩做其全部外部门。

允许在本地任务范围内改代码、测试、构建、安装到各线私有仓、登记owned测试producer、初始化owned测试身份、安排原生窗口并本地提交。此指令也批准按既有设计创建尚未存在的Workflow闭包、实施已设计的M/P/I包与CAR-11独立升级验证。**不授权推远端、真实资金交易、新风控规则、新指标公式/目录ID、同sid并发或排队、跨框架其他大包。**

### 二、先核真实状态，保留正确成果

消费线在 `D:/GitHub/closures/bank-result-consumer-1019/`。1022最新审核四树Core `743fcf6c`、Runtime `bc045ac1`、solution `f66fe4eca`、platform `d2d5459`，基线harness `012d06c71`。开工核实际完整HEAD/tree/status、最新进度和已启动进程；若已有后续提交则从真实断点续接，不倒回本段SHA或覆盖新增成果。保留所有非本任务WIP。

保留R1、白名单、容器/预绑定、before新号、env读取及取消三元组成果。当前P5仍是ctx新号/保持器旧号；capture可JSON恢复/进入日志、无生产创建和独立session条件；取消attempt0/CONFIRMATION receipt仍不合合同。A1现存55绿不代这些缺口。S2普通装饰handler漏传策略，hosted反读全局开关，四条getter测试不等请求profile/实际exporter。先按总控11.10同批补正，不只跑一条手工bind。

创建或接续同一个 `tmp/test/jiuwen-java-continuous-<runId>/` 的task_plan、findings、progress和逐案验收表。首次列出D1–D5、16行、P161控制及其他Java相关OPEN的对应关系；其他账本外门明确列范围外，不静默漏掉。随后直接做第一个未通过的门，不再只复述计划。

### 三、D1——一次完成执行身份、请求生命周期及真实Span终结

1. 统一`invocationId + executionOrdinal`：743的before/body新号成果保留；当前保持器仍捕获首轮局部常量，实证ctx1/证据0，补stream/non-stream真实失败与复制RED/GREEN，同attempt所有出口用同一已发布身份。原RailExecutor会setRetryAttempt/递增，撤“永远0”误判；清pending不推进执行次数，工具attempt钩子限定生命周期且JSON不可见。首次输入预分配、retry新号、帧index独立，不重复给三个入口叠加分配器。
2. registry/累积器由受信请求/Task载体拥有并精确传播。保留正常父extra共享的成果，去掉缺绑定时回落rail实例current/最近sid的机制；缺可信绑定就受控拒绝/缺源。跨等待输入保留operation/confirmation引用，新输入仍新turnId，内部invoke不能重置业务操作。可以前置实现Task4载体，不因编号形成互相等待。
3. 一次写齐实链RED：invoke/stream、多批、相同toolCallId重新执行、真实工具异常后由onToolException请求RetryRequest并验证body实际重跑、复制和迟到A/B/A、不同invocation同序号、原final确认rail等待→确认/取消、新输入恢复。不能只手工设置身份或调用claim。
4. 用barrier/latch和线程安全测试sink证明并行重叠、反序完成，再测不同sid/请求/Task/producer、取消/失败与迟到回调、绑定释放和持久恢复。Core同sid活动任务拒绝不变，不为测并发修改它。
5. 复用S2已有AutoConfiguration/实际ExtHandler与普通装饰handler→OtelRailBinding→SessionFilteredAgentRail→OtelRail→OtelJsonAgentHandler。补普通叶子旧bind固定false，hosted不得读legacy全局开关作实例策略；配置最多是总门，当前受信实例/profile仍决定请求策略。两实例相反配置、未知profile、并发/释放同验。框架Tracer已存在，不在叶子常驻第二rail/provider；原构造器仅新增判据no-op。读已保留精确证据而非末端Map，友好改写/反向伪失败、Tool Span父链/次数/status/end一次、关闭非空、stream/force-finish均验证。
6. S2明确区分规划、实际dispatch和结果应用。正常完成Future但RemoteCallOutcome失败的dispatch须结束前正确标错；不改已end规划Span，不新造重复Tool/LLM Span。坏签名缺业务扩展仍缺源，不因验签问题制造根失败；根HTTP终态仍按D2的唯一仲裁。

在同一交付包内按子项RED→最小GREEN→本地提交，最后合批定向回归。不要先要求所有实链测试绿后才接registry，也不要只做一个本地失败Span就宣布Task3完成。

验证分三层：先程序化走两个真实handler的公开query/streamQuery、现有原生Tracer/注册JSON handler及SDK exporter，不必起完整Spring服务，但不可手动bind绕开真实入口；再小型配置上下文验属性/条件/Bean/装饰器；最终D5仍跑原生Boot+手机UI。关闭态必须有精确非空Tool Span且保留原异常ERROR，不能用“没任何ERROR”空集合通过。OtelTracerConfig在Core扩展，createProvider签名看现有OtelSdkFactory；bindRequest属OtelRuntimeSupport，不再凭名字猜。

### 四、D2——贯通Task4至7的可靠业务纵向链

严格按既有消费计划落实，不只改平台展示：

- 先按总控§11.7/§11.10修完地基：受信ServeRequest/Task拥有中立server-only capture SPI，补JsonIgnore及日志/equals排除、JSON/metadata注入负控；不以transient或Object setter自称可信。入口真建/恢复，registry/累积器/profile同源，经实际handler/session env/生产单参rail执行回读。有效capture纳入增强层显式session条件，保留super，不全局改基类默认false，不靠OTel开启；缺绑定不new DEMO兜底，内部invoke/恢复不重置。Task仅存受治理快照/关联，R1不依赖A1/Core。
- 累积器保存同一operation的各attempt，内部完整执行身份幂等；同operation+attempt不同内容受控冲突，真实恢复不按最后条猜。以生产单参rail从ServeRequest回读验证，不用两参外部sink代替；两输入确认、内部invoke/重启恢复、并发和迟到回调必须覆盖。

- 三叶子关态原ConfirmationRail修补保留；开态写同一受信capture。6bdd/d9af的server operation与取消三元组保留，继续修attemptOf新登记为0及receiptKind仍CONFIRMATION；取消引用登记合法业务attempt，工具执行次数0，不硬编码1或假执行，receiver不扩枚举。CONFIRMED/等待时间冻结并进入后续真实成功/失败条目，INTENT_CHANGED非取消。补真实ok=false的失败投影，不只返回empty；测试失败source用TOOL_CODE，成功原码COMPLETED/TOOL_STATUS。日志仅诊断，不恢复真值，不改BankTools/词表/upstream。
- A2A请求/响应签名绑定当前真实delegation、Task、调用方/来源、状态与规范化正文；stream/non-stream、push/查询和持久恢复走统一codec。真实HTTP/A2A测试覆盖坏MAC、轮换/吊销、跨系统/Task、迟到/冲突、重启及部分投影。只传批准的业务投影，不传ToolResultEvidence。
- 原Runtime四条接纳路径消费required真实失败，不被COMPLETED或迟到结果覆写；optional失败/真实恢复/等待/运行时取消按已审优先级。实际JiuwenCoreAgentExtHandler入口open一次，原根owner一次freeze/appendOnce；入口owner时叶子Session Outbox不建。
- 平台receiver先准入，再开放source新增外发：精确1.1能力、嵌套白名单/容量/递归脱敏、规范化幂等和同ID异内容409；UNKNOWN、旧1.0/Header、ACL与复合身份全部负控。坏签名等五种缺源与形状超限的拒收/隔离按合同分开，不混reason。纯旧SEC-03的202/UNKNOWN正控制放独立owned兼容库，不污染新能力UNKNOWN零增及守卫重启库，也不清旧行来通过守卫。
- 既有BANK_DEMO_EXECUTION日志、GEN_AI_TOOL_OUTPUT/OJ_AGENT_OUTPUTS也按已审合同做源端治理；账号/姓名/秘密canary不得因新receipt已过滤就从旧日志或Span旁路泄露。保留受控失败码/关联，不改只读BankTools，不复制完整工具结果到新诊断日志。
- 原API/SessionService/normalizer/Replay显示操作、码来源、DEMO、确认/取消、等待耗时和准确缺源状态；重启可重建、跨系统/producer不越权。仍复用原列表、详情、深链和Trace三视图，不重做一套控制台。

准出要有真实结果→Task投影冻结→签名A2A及验真→原根结算→Outbox/Inbox/Fact→API/DOM的链，不以Java对象或sink绿色代替。先做一条余额成功纵切片，但不绕任何信任/仲裁边界，再补失败/确认取消/等待及四种承载。源侧完成后再接收/投影/UI准出，部署顺序receiver-first，绝不绕过原身份/ACL。

### 五、D3——合并补齐六项共用能力

- **M/Meter、EVT-12及SCT-03计数门：** 原生执行钩子、统一执行身份、真实ms/桶/temporality及唯一owner；执行oracle→OTLP/Collector→metric_fact→MetricQueryPort→指标页逐项对账。另一通道真实没有实现就显式NOT_IMPLEMENTED/不入库，不伪造第二路，不按Span数量生成counter。先查现行工具计数目录，有真实ID才映射；缺目录提交治理提案，不造ID/改公式，继续其他任务。
- **EVT-10：** 同一冻结制品连续五轮，必须有投前SQL与投后scope/span增量以及实际执行oracle，证明adapter不重复产LLM/Tool Span，不能只数名称。
- **P/SCT-08：** 真实THINK/正文与正文首字时序，经唯一owner冻结有界安全摘要，重启后API和原Replay能区分。默认不持久化完整推理原文，不把BODY改THINK，不以总耗时冒TTFT。
- **I/SCT-14：** 真实server产卡时签发有限交互绑定；原手机UI实际展示/点击；复合归属、并发幂等/冲突、迁移回退、授权后聚合与漏斗逐步对账。点击不产生业务成功/根终态，缺步/分母缺失不假0；旧公共摄入兼容不变。
- **FE-11：** 自行安排8080 Spring与Jiuwen双栈窗口，两原UI共读同一版本场景，核账户/产品原响应与DOM数字，不改单边样本凑相等。
- **CAR-11：** 独立升级case snapshot整目录替换三个上游目录，凭据/内网信息扫描、版权/双hash/diff和原DeepAgent阶段①回归。不能默换已冻结release_base，不抽文件、不拿Workflow代升级证明；找不到完整兼容提交就列源锁决策，不让其他工作停住。

这些增量按现有M/P/I合同及CW矩阵实现，不塞回冻结Core结果保留包；源码完成后与D2共用一个原生业务窗口采证。

### 六、D4——建立独立Workflow模式，关闭五条原生图案

批准从已锁完整Core `308d7bb`（未修改原0.1.16）、Runtime `5839b98`、solution `7de1c14`创建/接续 `D:/GitHub/closures/bank-workflow-1019/`，独立repository，不借消费线或默认M2的OpenJiuwen二进制。按照既有Workflow计划Task-1至8执行，先构建本线依赖闭包，再功能RED/GREEN。

只做真实只读余额/理财两图，同一个不可变WorkflowPlan同时编译执行和导出；保留DeepAgent原入口。producer固定`mobile-bank-jiuwen-java-workflow`，新网关18410、Java18411、UI18477。平台仍共用同一9090/8765入口/密码库，平台增量通过明确commit进入单一干净集成树。

真实节点交接token、run/node/子图身份及可靠发布/ACK/重启均按既有合同；未收到节点保持未知，不从span/时间/静态邻接猜边，不拆父span冒两个顶层。真模型调用两个注册Workflow工具，原UI与定义/运行视图/Replay同轮对账。

覆盖GRF-01、GRF-05、GRF-07、GRF-10、SCT-13。GRF-07只用同构建器真实编译执行的EXECUTABLE_BOUNDARY_FIXTURE，先OTLP、无API预灌、超过8192字符、持久归档及owned重启授权全文/hash回读；不向普通业务图灌填充文字，不代另外四案。Workflow Core不打消费补丁，不新增真实资金工具。

### 七、D5——一次合批原生验收、P161补签、冻结回交

1. D1至D3实现稳定并提交后，在进入原生窗口前一次clean构建消费制品、冻结六包到target之外，生成真实构建来源。commit/坐标/模块/effective POM/classpath/inner和outer SHA/实际JVM启动路径一致，独立角色锁同批更新。不能给旧e87包填新HEAD冒作新制品，也不能实验/基线同一套包。冻结基线指定原SHA不重打。
2. DeepAgent窗口合并采证：成功及五轮owner→确认/取消→THINK/真实卡片点击→先注册叶子再运行期停服的失败→恢复/重启→8080双栈。故障后核准确Agent ID/卡片恢复，不只盯目录总数。一次输入可共享原始证据，但每案独立断言，不能一张截图批量签案。
3. Workflow独立窗口：真实余额、理财子图、多意图与GRF-07边界；原手机UI跑业务，观测平台UI跑Replay、非空树/瀑布/运行图、指标和日志。HTTP200、卡片显示、单测或手填图不代原生验收。
4. P161-C01至C25按原26行逐条补证，C26已有35输入原证据保留原制品/版本，不为填表重复35次LLM，不拿旧证据给新制品自动签收。本次输入边界相关的等待/续接、真实运行取消、owner/重投/重启/UNKNOWN/ACL/回退回归并入上述窗口与确定性测试，不另起相同窗口。26账本独立回写。
5. 完成最终已提交源码的完整fresh：平台用默认新时间戳输出，上游只clean已核实本线模块，前端完整测试/build。Maven/安装/共享服务串行；同SHA已完整通过的报告不为凑数重跑，变更后补影响面并保留最终完整门。共享平台最终集成锁定唯一SHA；Workflow若后合入平台/UI变更，对DeepAgent受影响原案补验，不能两套后端轮流覆盖或把不同源码拼成同轮证据。明确实际退出、fresh XML、非零选中、skip和失败来源，不把旧XML或部分输出签绿；测试JVM退出超时仍未通过，留线程/进程诊断并修复，不能强杀后拿已有XML签成功。
6. 性能按原案冷/热与阈值跑，不擅改阈值/缓存；休眠/卡顿时长样本不签性能。做源开关、receiver先后、旧请求、保库迁移/回退和服务启停/登录/恢复检查。回退不删事实、不退ACL、不改原根状态。
7. 安排非实现者独立审核：diff、协议/信任、身份/取消、图真实性、指标owner、来源-制品一致、密钥/ACL/UNKNOWN和回滚。作者自审不能替代；确实没有独立审阅工具/人员则交完整review packet并标AWAITING_INDEPENDENT_REVIEW，不冒称通过，不阻止其余测试。

### 八、服务、模型、安全和停止条件

允许自行启停已确认属于本任务的相关服务并安排双栈窗口；先记PID/命令行/配方/库路径和恢复方法。平台统一9090/8765、同一密码库。迁移/故障/新事实/测试身份只在owned库或共享库的自有副本，业务和遥测代理全部指向该目标；使用默认共享端口时先保留备份、保持原库不写、结束恢复原配方。不得清Session/Trace/UNKNOWN、重置共享口令、停止身份不明进程或绕过策略拒绝。

Core最小结果证据不出进程/日志/Span/可靠事件；A2A坏签名/无扩展只WAITING_SOURCE，业务取消不升运行取消，不发新取消类型或改取消率。真根取消仍既定旧1.0及Header，纯旧无Header的SEC-03受理规则不改。新能力拒收/隔离/合法等待/带Header取消UNKNOWN增量须0，不关启动守卫凑绿。

原结果保留线、默认M2、只读upstream和他方UI/WIP不动；生产UI需要修改时从已提交树建隔离检出，不打包脏源码冒充已提交树。主仓保持dev-jiuwen，闭包分支保留，显式本地提交本任务文件，回交commit清单，不批量提交他方改动，不自动推远端。

模型先一次廉价探测，优先沿用`qwen3.7-flash-2026-07-15`；不可用则有限试此前批准备选并另建run记录。A/B同模型、同harness、同33方法，最多两组配对，不反复跑到绿、不混模型统计、不购买配额。确定性执行/协议/SQL/UI测试先做；配额不可用转无模型任务。CR-12既有裁决保留，c6/b7基线既有，不写33全绿；新消费制品不能借旧裁决直接准出。

SCT-05缺真实拒办/分类源仍FAIL，不编规则/码、不用D6取消代签；SCT-03缺工具治理计数仍未过。可做部分照常完成，条件门单列，不承诺本地必能清零16案。Studio、Finance真实receipt、80的同sid并发/排队、229客户环境外门不在本次扩建范围，相关影响面要回归，不擅自改判据或签通过。

只有重大合同/协议/安全边界、新业务规则/指标口径、库归属不明或需要新权限时才停对应变更问我，并给出最小选择题。其他独立任务继续；一般小缺陷直接按合同RED/GREEN并同步设计、测试、问题跟踪和00。不要因一次构建、单方法提交或任意“6–8小时预算到点”人为结束整包。

### 九、汇报和最终交付

每个D交付门报告“哪些原案子门已满足、缺什么证据、接下来具体做什么”，不要只报新增多少单测。更新同一run进度及既有文档，不再新起一套相互矛盾的Task编号；源码/原案结果变化才发实质进展。工具/上下文硬限制时保存已测提交、未测改动、当前进程/库/制品、可直接继续的命令，不把中断写成完成。

同一遗留看板保留关闭项/提交/证据，不“解决即删”；覆盖D1–D5引用。SCT03/05属于94，分别NOT_RUN/FAIL，不误挂P161或一律FAIL；P16126独立。L01“无生产绑定”已作废，不继续依它施工。

最终交付：两闭包完整manifest与源码-制品证明、原案16行及P161逐案证据/计数、完整fresh与独立审核报告、已解决与真实剩余条件、原手机UI和统一观测入口的启动/停止/登录/验证/故障恢复手册。SCT-05等仍有条件门时，明确“本地可实施部分完成、全案尚未满足”，不得宣称Java高码全部验收完成。

现在从实际进度第一个未准出的交付门接续，持续推进上述可做工作。首次简要说明真实输入与当前交付门后直接实施，不再等我逐小步说继续。

---

## 编制核验说明（不属于已执行结果）

本提示词覆盖总控§11的D1–D5和原16案，另列P16125未签控制与其他账本边界；未新增正式用例编号。编制本文件没有授权自身执行上述代码、服务或数据库变更。最新审计见审核§13与总控§11.10，功能通过仅认后续实际证据。
