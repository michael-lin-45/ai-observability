# Jiuwen Java 高码连续收口 · 测试方案与矩阵

> **1022最新返修补正：** 当前见总控§11.12、审核§16及《Jiuwen-Task4前置兼容与身份修补-验证报告-1022》。仍39个唯一CW、不新增94/26；旧COMPLETED/metadata兼容及生产缺身份负控已RED→GREEN，Runtime app727含7跳过、A1 70实际exit0，只补CW-P06/A04的相应子门。新签名/来源正控、真Task持久化/四承载和Agent resume仍待，不签D1或整包fresh。

> 2026-10-20；设计件，**未执行**。关联《Jiuwen-Java高码16案连续执行总控-1020》《79-Java高码连续收口补充合同-1020》及既有消费/Workflow测试件。以下 CW 编号为本批子检查，不新增94条正式分母；表内所有项初始 `NOT_RUN`，已有相近单测结果不直接替代。

## 1. 环境、数据与证据规则

- 两闭包分仓；消费新坐标、Workflow未改Core，effective POM/classpath、源码/制品/hash均入manifest。
- 所有故障注入、迁移、口令和新业务事实只在owned库；共享历史库备份保留，不清UNKNOWN。平台统一9090/8765；需要隔离验证时明确物理端口和代理，不能把旁路当默认入口已验证。
- 原手机UI验证业务输入/卡片；观测平台UI验证Replay、指标、树、瀑布、动态路径、日志。HTTP200或生成卡片不是整案PASS。
- 记录场景SHA、模型全名、服务PID/实际制品路径、scope、起止、请求/turn/trace及内部对账关联；秘密不写任何报告或命令行。
- 每次正式测试新run目录及新XML；核实际Maven退出和XML内容/时间/选中方法。文本改扩展名不是XML；旧XML不重命名伪装成本轮。
- 本地平台签收用默认新时间戳输出，上游只对确已核实的本线模块clean；固定调试目录不得签收。全量只在最终源码做一次，变更后按影响面补测。

## 2. P0：最新修补与制品/验收入口

| 编号 | 类型 | 步骤/输入 | 必须断言 |
|---|---|---|---|
| CW-P01 | 源码/报告复核 | 解析新修补commit、Core32/Runtime15报告及对应XML | 计数来自新XML而非报告文本；缺退出/时间关联单列证据不足，不直接算失败或PASS |
| CW-P02 | 序列化负控 | evidence及新capture填canary，按真实请求/响应/上下文JSON与toString；伪造JSON/metadata/嵌套capture及attempt控制钩子 | server-only getter/字段有实际保护，JSON及日志均不含canary；不恢复capture/策略，控制回调不出线；未知字段策略不盖掉要验行为 |
| CW-P03 | 执行/帧身份 | 真实stream多批/并行、barrier反序、线程安全sink；同时测prepared生产与复用ctx的低级入口，记录参数/槽/before/body/after | 首attempt按本次显式预分配号统一发布，不能复用ctx旧号或在body另分首次号；真实retry在下一before前换号；帧index独立。不据反射三红推断生产没分配 |
| CW-P04 | 去重负控 | 同toolCallId多批/真实RetryRequest；记录before/body/保持器/after/复制；stream/non-stream、跨invoke同号、同operation两attempt及冲突 | 每attempt完整身份一致；专断言重试证据不是首轮闭包常量，首次after仍是本次retry index；清pending不额外推进执行计数。真FAILED/原码/TOOL_CODE及COMPLETED/COMPLETED/TOOL_STATUS；冲突不被finally吞后仍AVAILABLE；DeepAgent同验 |
| CW-P05 | 不可变/类型 | 构造后改原嵌套集合；注入可变非JSON、环、超深、非有限数 | 快照不变，非法值受控拒绝，无栈溢出/无限循环；合法0保留 |
| CW-P06 | Profile/请求恢复 | 公开query/streamQuery走真实受信工厂到单参rail回读，不暴露runnerSession后直调Agent代入口；单开business-result/三观测关；同capture两个invocation各ordinal0、原确认两输入/内部resume/Task与并发；生产缺invocation/缺当前ordinal | 两次真实执行都保留，内部以invocationId+ordinal、外层operation+attempt；缺完整身份不认领或推进attempt，补齐后首次仍1且重复只一条。registry/累积器/profile同源，缺源不兜底；独立装配不依赖OTel，Task只存DTO，新turn另开，不从JSON/current/最近sid补 |
| CW-P07 | 依赖门 | 新坐标提交后安装，逐模块effective POM/classpath及six jars内嵌检查 | 只有本线Core坐标/路径；spec无Core合法；默认M2/冻结结果线没有写入 |
| CW-P08 | 配方RED/GREEN | 错角色/精确六键/唯一路径/真实ZIP/内Core数量、内外SHA缺失或不符；正确两侧控制 | 启动前失败；三方指纹一致；不回退target、不重建冻结基线；已修护栏保留，最终manifest源码提交必须与包一致 |
| CW-P09 | harness启动路径 | 同一已提交harness按manifest启动两侧；监听实际JVM和runtime-info | 启动路径/hash就是被核验的六包；目标非旧硬编码版本；无根reactor重包 |
| CW-P10 | 分组负控 | 固定feat-020排manual；另跑空组/非目标组干跑 | 实际方法集合与33基准一致；feat-043不混入；0选中不能PASS；GROUPS不作脚本变量 |
| CW-P11 | A/B有效性 | 同模型同harness/配置/33方法，最多两组配对 | 每轮制品/退出/新XML/模型清晰；旧C5裁决、基线既有失败、实验差异分开；不写33例全绿 |

P01–P10不消耗完整真模预算；启动/选组干跑可用测试替身，但要标HARNESS_ONLY，不用其签业务。P11配额失败则保留原错，转无模型队列，不持续重复探测。

## 3. A：消费主链的必测门

详细逐类断言沿用《Jiuwen-五案业务结果消费-测试设计与用例-1019》，下表是连续施工不可跳过的集成层。

| 编号 | 关联阶段 | 正向与负控 | 对账/结论 |
|---|---|---|---|
| CW-A01 | Task2 | 真query_balance原COMPLETED、合法0；ok=false/缺字段/未注册/模型伪JSON；三个叶子共享装配开/关 | 默认关态保留原业务确认rail，但无观察wrapper/新计时/新日志sink/投影外发；开启才采受信结果，TOOL_STATUS和DEMO同显；不改BankTools |
| CW-A02 | Task2/5 | 生产wrapper/capture原确认等待续接，另会话取消/意图变更；新登记未执行/重复、真实成功和ok=false失败 | 同一server operation/confirmation及合法正attempt，不为取消冒工具执行；receiptKind不得CONFIRMATION。CONFIRMED/等待元信息进入后续实际条目，不只日志；取消三元组正确、无成功receipt/运行取消；原词表不改 |
| CW-A03 | Task3 | 三层验证沿原：两个公开handler及hosted、配置上下文、最终原生UI；retry精确第二attempt，真实工具失败后after force-finish，barrier并发/反序/释放 | 不以getter或普通handler代Ext/hosted；每attempt精确Tool Span/parent/count/status/end一次，任一ERROR不代最终失败。before跳body控制单列；并发必须真实重叠、汇总异常及无存活线程/迟到串扰。停用非空并保留原异常ERROR；dispatch/等待/mapper-resume应用均验证 |
| CW-A04 | Task4 | 真实HTTP四承载及合法MAC；新模式关闭/纯旧COMPLETED响应/仅旧error metadata、无扩展/坏MAC/旧绑定/版本/TaskState冲突 | 旧decoder对象不等新业务验签；新消费仅受信来源/能力/profile进入失败候选，纯旧规则不默认改变；真实传输/原失败独立保留，缺源不制造根失败，形状超限另拒收 |
| CW-A05 | Task4/5 | 同sid不同task、迟到push/查询、已有TaskStore真实写入后进程重启恢复、四承载同字节、SDK关/采样0 | 内存snapshot/restore/resolution测试不代持久化/Agent resume；终态前冻结并持久，再发布；不新open/跨任务、不重跑工具，入口唯一owner、叶子Outbox不建 |
| CW-A06 | Task5 | required失败、optional失败、真实恢复、部分结果、真实运行取消 | 原仲裁四接纳路径一致；不被晚COMPLETED覆盖，不以业务取消计运行取消率 |
| CW-A07 | Task6/源治理 | 同ID键重排、值变更、17操作、24KiB/64KiB/批1MiB边界、嵌套秘密及旧日志/Span账号姓名canary | 同义幂等、异内容409；逐事件隔离不吞合法同批；receipt及BANK_DEMO_EXECUTION/GEN_AI_TOOL_OUTPUT/OJ_AGENT_OUTPUTS无旁路泄露 |
| CW-A08 | Task6 | 未登记/拒收/隔离/合法等待/带Header旧取消；纯旧无Header1.0用独立owned兼容库对照 | 新能力各腿UNKNOWN增量0及同库守卫重启；旧SEC-03原202/UNKNOWN不收紧、不污染新库或清旧行凑绿 |
| CW-A09 | Task7 | 受权详情/深链/列表；同sid两producer及未授权系统 | API/DOM复合身份一致；缺源重启仍在；DEMO与来源同显，不由旧status伪业务成功 |
| CW-A10 | Task8 | 先注册叶子，再运行期停服务，从原UI发委托失败，随后恢复 | 真实REMOTE_UNAVAILABLE等源、ERROR、根TURN_FAILED/API error/Replay与日志同一轮；只启动失败不代运行期失败 |

## 4. M/P/I：补充能力测试

| 编号 | 包 | 输入与步骤 | 通过门 |
|---|---|---|---|
| CW-M01 | Meter | 相同执行重复callback、真实重试、并行、采样0；SDK整体关另腿 | finish一次/重试另计；不依赖Span；SDK关诚实缺源，不声称导出成功 |
| CW-M02 | Meter | LLM成功/实际provider错误/零样本窗口，投前后raw与DB | ms及桶/temporality对齐；只有一owner入fact，另一明确诊断排除/NOT_IMPLEMENTED；不静默假0 |
| CW-M03 | Meter治理 | 查目录ID、精确映射、MetricQueryPort与DOM | LLM按现行RUN-005；工具计数无真实ID不得造AVAILABLE/幽灵ID，子门仍OPEN |
| CW-M04 | owner | 同冻结制品5轮真实工具调用，保存投前SQL与投后scope差值 | adapter LLM/tool Span增量0，tracerotel对应真实执行；不能只按span名称猜owner |
| CW-P12 | presentation | 有真实THINK→正文时序；无reasoning正文负控 | 两原UI行为和安全摘要回放区分；BODY不转THINK，first_body不拿首个THINK/总耗时代替 |
| CW-P13 | presentation | capture跨线程/旧turn迟到、截断、非法kind/字段、重复投递、重启 | 当前turn单owner；容量显式truncated；坏形状物化前拦；事实/API/DOM重启一致，UNKNOWN0 |
| CW-I01 | 绑定安全 | 合法卡片；伪造system/producer/turn、坏MAC、过期、吊销、无登记 | 只真实server turn受理；不覆盖客户端身份；不新增UNKNOWN；旧公共路兼容 |
| CW-I02 | 幂等 | 同绑定impression/click各并发重投；同ID变内容 | 各至多一次，重复同receipt，冲突409；不是exists后竞态双写 |
| CW-I03 | 迁移/ACL | owned旧库副本，加列重复迁移、旧NULL、两系统同sid | 旧事实主键/内容/时间/ACL不变；新行完整归属；查询先scope再聚合，旧行不擅认领 |
| CW-I04 | 原生点击 | 原手机UI展示/点击真实卡片，故意漏一步；读摄入、DB/API/漏斗DOM | 来源绑定、delta及轮数可差分；缺分母/缺步不假0，click不发业务成功或根终态 |

## 5. Workflow及其他原案窗口

Workflow完整16条内部检查仍以既有CR/WF测试件为准，不重复改编号或子门。以下只规定本次如何合批、什么不能代签。

| 编号 | 窗口 | 必须执行 | 不可替代的证据 |
|---|---|---|---|
| CW-W01 | 原生余额图 | 同plan真实编译执行/导出；单顶层run | 原UI输入、真实工具、OTLP/graph API/SQL及观测平台三视图，不是手填JSON |
| CW-W02 | 原生理财图 | 分支/子图真实执行、定义无模型名/prompt/秘密 | child归属正确，不拆父span冒顶层；未收到节点未知 |
| CW-W03 | 原生多意图 | 真模型一次调用两个注册Workflow工具 | 正好两个真实顶层run，各定义/边/回放齐；不能固定路由两个答案 |
| CW-W04 | GRF-07边界 | 相同构建器EXECUTABLE_BOUNDARY_FIXTURE，先OTLP无API预灌，owned重启 | 源未截断、超过8192字符、持久行、授权回读全文/hash一致；不代另外四案 |
| CW-C01 | 双栈8080 | 同一版本场景在Spring和Jiuwen两UI触发账户/产品卡 | 两实际后端/前端、输入SHA、原响应及DOM逐字段同值；字典对不上应报FAIL |
| CW-C02 | CAR升级 | 新目标三个目录完整快照、扫描/版权/二次SHA、阶段①原DeepAgent | 逐目录diff、adapter无手工合上游、原业务链回归；Workflow不代 |
| CW-C03 | 最终回归/冻结 | 最终已提交源码fresh后端/依赖/前端build、已有图页面、P161影响面、原案冷端性能与保库回退 | 源码/制品/角色指纹/实际启动一致，不给旧包填新HEAD；实际退出/新XML/非零/skip；不改性能阈值，统一URL登录/启停/恢复可复跑 |
| CW-C04 | 独立审核 | 交review packet给非实现者，对diff/安全/证据/回滚审查 | 作者自审单列；无独立审阅不能写最终独立审核通过 |

## 6. 原生合批配方与正式回写

第一窗口按总控§6：成功和owner基线先采，再确认/取消、思考/交互、运行期失败、恢复和双栈；故障后核所有Agent卡片已恢复再跑下案。第二窗口固定Workflow源锁，专跑真实图和边界。运行期休眠/暂停造成的时长样本保留为无效性能证据，不用于性能PASS；功能证据是否完整另按各案判据判断。

每个原案报告列：原状态、子判据、source事实、可靠事实/telemetry、API、原手机UI、观测UI、负控、结论及证据路径。不能先批量改PASS再找证据。SCT-05真实拒办/分类缺源继续FAIL；SCT-03缺工具治理计数仍NOT_RUN，即使其他子门已绿。

## 7. 计划变更与风险记录

| 编号 | 风险/变化 | 测试处理 |
|---|---|---|
| CT-01 | 最新32/15绿不覆盖完整协议/页面 | P0只复核新修补，业务集成用A/M/P/I门另测 |
| CT-02 | 校验A包却启动B包 | P08/P09负控强制同manifest启动；未过不运行真模 |
| CT-03 | 反复33例消耗数小时 | P11最多两配对，差异不隐去；其余测试先确定性 |
| CT-04 | 新能力开关/旧请求兼容漂移 | 各包做source关、receiver新/旧组合，能力不就绪不ACK；旧路径不收紧 |
| CT-05 | 三条旧FAIL被“部分好转”撤签 | 原判据逐子门全部满足才改；拒办源不足显式留门 |

本轮仅新增测试设计；未运行这里的用例，不根据表格完整性宣称功能通过。

1022末次审核诊断不代CW签收：现有编译类实测同操作attempt1失败/attempt2成功仅留一条、beforeInvoke覆盖预绑定；env用getEnv保持同对象而getState不是env。对应RED/GREEN并入CW-P03/P04/P06及CW-A01/A02/A03/A05，保持39个CW；确切断点、文件和实际观测见审核§10及总控§11.7。

上述末次是§10历史诊断，已修容器不重做。八轮后以审核§13/总控§11.10为准：本轮两Java组件探针及正式计数器实际exit0，定位缺陷不签CW或原案通过；精确输出在review-4。55现存GREEN缺少新负控，后续需先RED后GREEN及实际新XML。

当前接续以审核§14/总控§11.11为准，上段为review-4节点历史。review-5的Core探针已CURRENT=CAPTURED=1；另一公开handler受信恢复探针两次真实执行只保留一条，归CW-P06补完整身份。现有63/18绿保留，CW完整恢复与实链门不预签，不新增编号。

当前以审核§15及总控11.11末尾为准，review-5缺陷已经review-6新编译类复核消除。另实证无business_result的旧COMPLETED+error进入新FAILED分支，纳入CW-A04新旧模式/来源负控；恢复Map往返与真存储/重启在CW-A05分证。39个CW编号保持。
