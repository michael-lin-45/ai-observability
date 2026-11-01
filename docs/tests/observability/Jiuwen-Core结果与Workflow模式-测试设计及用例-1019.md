# Jiuwen Core结果保留与Workflow模式：测试设计及用例（1019，设计已批准，未执行）

> 1101整合注：本件保留原阶段合同/记录；旧“当前/下一步/未实施”不构成本轮任务。现行权威见00，本轮只做分支整合与gitignore，不做遗留功能。


本件是设计审阅配套，不是跑测报告。所有CR/WF检查均未执行；它们不是新的正式银行用例，不进入94或P161的26分母。正式仍77 PASS/3 FAIL/13 NOT_RUN/1 SKIP，SCT-04/05/06与GRF-01/05/07/10、SCT-13的原状态不变。

设计依据：79-Core结果合同、已批准的Core接口签名与独立闭包设计、已批准的Workflow详设。两条闭包分开、测试模型/真实模型分开、旧证据不被新测试覆盖。用户已允许G-07边界profile仅承担GRF-07尺寸压力腿；CR/WF检查仍未执行，本轮不创建Java测试源、不执行Maven、不启动服务。

## 1. 测试分层与证据门

1019消费层测试指向：五条业务消费案另见[五案业务结果消费测试设计](Jiuwen-五案业务结果消费-测试设计与用例-1019.md)，合同及完整源锁已获用户确认，当前只补模块/RED-GREEN计划。它们不增加本件CR12/WF16，不改变Core保留的JSON不外传边界，也不自动获准施工；源保留测试不能代替Span/根终态/跨A2A或真实码/指标验收。

1019源重锁前置：按用户授权比选，完整Core改为930308d7bb，原版本0.1.16，Runtime5839b98/solution7de1c14不变；源清单SOURCE_LOCKED_BUILD_PENDING。原f9fc268冲突已从源锁排除，构建门仍未执行。结果线沿用自定义0.1.17-obs-tool-result-1并明示base0.1.16，Workflow用未改原0.1.16。collector改接真实ToolExecutionEntry，普通/流式railed执行与skip分支均测。三个固定仓无Wrapper，冻结本机Maven；RED/GREEN各先提交再构建，编译RED不代功能RED，C5显式example-acceptance及非零选中用例。

1. 固定已提交树上先写功能反例，真实RED后最小实现；编译错误/路径错误不能冒功能RED。
2. Core检查实际AbilityManager、ReAct和DeepAgent公开返回/stream，包含确认rail；不只反射private normalize函数。Workflow检查真实Core Workflow编译与执行、真实输入输出数据映射，不用纯mock图执行器。
3. 受控HTTP/模型夹具仅用于负控制和合同回归；正式多意图原生门使用真实支持tool-call的模型及原手机UI，不能用两个预制响应代签。
4. 运行证据包括固定提交/POM、命令实际退出、新输出XML、skip范围、jar/classpath SHA、源journal/ACK/SQL/API/DOM。文档静态扫描通过不计功能PASS。
5. 自动化只接新owned库，先核完整机器摄入目标、原UI埋点代理目标及非owned origin拒发；不清共享历史，不重置既有管理员，不在配方/命令行存口令。

## 2. Core检查表（拟新增，均未执行）

| 检查 | 真实触发与断言 | 对应边界 |
|---|---|---|
| CR-01 | 普通工具真实返回Boolean.FALSE及非空code；公开ReAct.invoke保留精确字段，正文及旧Map键值不变 | 不补假码 |
| CR-02 | 输入API阻断解除后用银行ConfirmationRail实际拒绝，工具execute计数为0、rail产生CANCELLED；invoke证据在，但根状态/可靠取消事件不新增；不得用伪rail代实际轨签此项 | 取消来自轨结果而非话术 |
| CR-03 | 正常结束/force-finish各走流式、非流式；ReAct→DeepAgent→round/final_result→公开返回证据一致，原终帧计数和result_type不变 | 四路径不漏 |
| CR-04 | 用户metadata、输入Map、模型普通回答都含相同字段；没有真实工具/轨结果，getter和read返回空 | 不信模型JSON |
| CR-05 | ok为字符串false、缺码、空白码、code非String、普通含取消措辞；均不造失败/取消记录，旧原值不改 | 类型/缺数 |
| CR-06 | 真实失败与CANCELLED同时出现，只保留两组原字段，不仲裁整个根取消；正常工具只返回成功不造失败 | 局部不升级根 |
| CR-07 | 并行两工具逆序完成、相同工具名；各toolCallId/ordinal/agent归属正确；不按完成时间重排 | 并发归属 |
| CR-08 | 工具真实重试、DeepAgent多个内部round；真实执行均保留，包装复制只去同invocationId/ordinal，不增加P161外部输入轮 | 去重不吞事实 |
| CR-09 | 同sid下一用户输入新invoke、另一sid并行；无前轮/跨会话证据泄漏，子context初始化不清父集合 | 请求局部生命周期 |
| CR-10 | 原工具Map返回后被改、callback替换invoke_result；快照不受影响；callback getter和carrier均JsonIgnore，新通道不向原JSON/日志增加证据内容，旧消息/帧数不变 | 兼容与别名 |
| CR-11 | CoreTaskLoopEventExecutor的castMap/processing/completion DataFrame/iteration复制，再经TaskLoopEventHandler的future/getLastResult/normalizeMap及终帧；内存carrier不丢，JSON往返不恢复；不改同sid/调度 | 不只白名单 |
| CR-12 | 新私有闭包完整Core及消费者回归；旧1.0取消、能力Header/P161等待、单owner/叶子无Outbox保持；不据组件绿改SCT三案 | 回归与准出分账 |

测试落点：Core `core/src/test/java/com/openjiuwen/core/singleagent/ToolResultEvidenceTest.java`及其agents测试；DeepAgent/task_loop位于`core/src/test/java/com/openjiuwen/harness/`，没有core.harness这一包段。银行真实确认轨测试在独立solution树，输入阻断解除前不以替代实现签CR-02，不改原upstream、不覆盖已有测试。

## 3. Workflow检查表（拟新增，均未执行）

| 检查 | 操作与判据 | 原案关联 |
|---|---|---|
| WF-01 | 启动冻结同一不可变WorkflowPlan编译和导出；每run独立Core执行实例、hash不含run身份；中文/转义/条件/childGraphId golden与平台canonical一致，对象键排序但数组不重排 | GRF-01/05 |
| WF-02 | 余额真实调用BankTools.balance及原UI；一顶层run、源真实节点/平台事实/API/DOM对账 | GRF-01 |
| WF-03 | 推荐真实子Workflow调用BankTools.wealthRecommendation；有实际父node执行和child run，模型里childGraphId可解析，不能计为第二顶层 | GRF-05、SCT-13 |
| WF-04 | 真实模型一句多意图，确实调用两个Workflow工具、两个真正顶层invoke；Trace同请求、两定义各自匹配，Replay有真实编排证据 | GRF-10、SCT-13 |
| WF-05 | 原DeepAgent仍旧入口；新完整runtime-info路由返回固定mode/指纹及system_key，原手机UI徽标可见；伪mode不能跨入口，少owner登记则新模式拒绝就绪且不发事件/图 | 模式隔离 |
| WF-06 | 互斥汇合成功、另一支映射null且无token/执行事实；错误/重复/未知目标、环、并行join和旧compiled snapshot拒绝；不静默删边 | GRF-05 |
| WF-07 | Vertex sourceIds为空，ObservedWorkflowNode仍从Core实际数据映射取得私有交接token；有效from/to/run三元证据齐。静态相邻但无token时边UNKNOWN | 不从Span猜 |
| WF-08 | 伪造、跨run、重复token及多前驱；不伪造路径、不任取第一个，记录缺源；token不出Workflow到LLM/SSE/日志，异常后registry清理，普通业务结果不造成功 | 边证据负控 |
| WF-09 | 两会话并行、子图交错、线程切换；run/node/parent与可信请求Context对应，不用全局最后sessionId；一个边界一个Span | 隔离及owner |
| WF-10 | 漏节点/丢ACK/崩溃及本地journal写失败，不发完整final；未知不标未执行；finishedAt为冻结真实结束时间，延迟ACK不改它，totalSteps为实际执行条目数；不把交付完整当业务成功 | 原GRF-09回归、SCT-13 |
| WF-11 | 断网/5xx退避、ACK丢失重投、重启、同hash定义/旧run重放；401/403/确定性400/422隔离、409不换runId；journal与旧事实守恒 | 现行78 |
| WF-12 | EXECUTABLE_BOUNDARY_FIXTURE真实构建/执行/导出，超过8192字符；新graph/hash先证库内无定义、暂缓topology API、先真实OTLP归档workflow_snapshot；owned平台重启清内存后授权全文逐字节/hash一致；仅预灌或缓存成功的负控不得签 | 仅GRF-07尺寸压力腿，仍待实跑；**并核源SDK导出前属性未被4096/8192截断、中文/emoji边界不产生半个码点** |
| WF-13 | 定义无模型名/prompt/账户canary；图API只测机器scope/登记system拒绝及跨系统用户读取；owner缺登记在可信启动预检/既有1.1事件门拒绝且UNKNOWN零新增，不伪称图端点校验producer；旧SEC03保留 | GRF-05、安全回归 |
| WF-14 | 真实祖先链父图→node→子图与两独立root分别分流；保留旧GRF03/06/09及旧Spring树/瀑布/动态图行为，缺父链不猜 | 最小UI修正 |
| WF-15 | 采样0无替代Trace，可靠输入轮仍单owner；多run详情缺Span时不冒完整。采样1才做本期五案页面整链 | 采样不代事实 |
| WF-16 | 新模式停用/启动失败不影响旧进程/共享库；原UI业务与obs-api两目标都经owned预检，硬编码9090未覆盖时拒发；全部历史/ACL守恒，密码不出命令行 | 运行回退 |

Workflow源码及测试放本仓隔离实施检出中的`demo/mobile-bank-jiuwen-java/adapter/workflow-bank/src/main`、`src/test`，可复跑跨进程/原UI测试放本仓`test/observability/`，当次产物`tmp/test/`，报告精选再入docs/tests/evidence。两条实施计划另存`docs/plans/`；本轮不执行计划。

## 4. 原正式行如何回写

余16条全覆盖深度见《Jiuwen-余16案方案覆盖与补充计划-1019》。五图案已有专项详设；六条其他补测/整改见该计划§3；SCT-04/05/06、EVT-06、SCT-03五条的消费合同已按用户裁决确认，按[五案业务结果消费测试设计](Jiuwen-五案业务结果消费-测试设计与用例-1019.md)继续；不将Core只保留失败/取消字段误称成功业务码与跨A2A已实现。所有项目均可提前写方案，只有执行前提尚未闭合。

本轮只在SCT-04/05/06和五图案旁补“按哪份新设计继续”的说明，状态不改。CR测试全绿也只签Core保留能力；要改SCT三FAIL，后续必须实际银行应用看见结构化结果及各自原业务码/取消/Span/Replay判据。

五图案仍须逐案实跑后才可签；G-07已批准边界profile仅用于GRF-07大定义压力腿。CR/WF绿色不改变94分母、不关闭SCT-04/05/06，P161的26、80、229均不因本件变化。

## 5. 设计自审与实施门

> 1024复核：本节及上方“未实施”是1019节点历史。最新实现与缺口以79原生图详设§14、1024总方案§5及下方§6为准；原WF-01..16判据继续有效，不能只按测试类同名或数量宣布全部通过。

## 6. 1024复核后的必补可验证用例

1025补充（仍归原WR-04/06/09/10/12）：按79原生图详设§14.6验证请求级原生Agent观测。真实ReActAgent加模型桩执行两只读Workflow，原生Model调用与既有LLM Span逐次对账，工具Span各一份；两个请求用barrier真实重叠，逐native tracer UUID/session/turn/trace断言隔离。新分发handler的setTraceId不得保留最近请求，登记冲突不得覆盖别人，关闭只撤销自己的租约和登记。之后真实模型及原UI另补，不以模型桩签WF-04或正式94。

以下WR为原WF和94的子门，不增加正式分母。状态均为本次审阅发现后的待实现/待补证，不因本文落盘成为PASS。每条记录最终源码/制品/配置SHA，原始响应或冻结正文、SQL和DOM证据；出错保留实际退出码。

| 编号 | 入口与输入/故障位 | 可核断言与证据 | 原门 |
|---|---|---|---|
| WR-01 | 真实chat分别配置OTLP开/关，同一真实余额调用 | 两种均仅执行工具一次、生成journal及平台run；开态另有相同runId的OTLP归档；关闭Span不关闭可靠输入事实 | WF-02/10/15 |
| WR-02 | 冻结后未发、topology ACK后、run提交ACK丢失三个位置关闭并重开journal/发布器 | 不提供任何新executions、不重跑工具，台账自己恢复相同规范正文/摘要/runId/finishedAt/数量，200等价幂等；网络故障保持pending，有界退避，关停线程退出 | WF-10/11 |
| WR-03 | 正常token、缺token、伪造/跨run/重放token；令真实并发完成顺序与拓扑顺序不同 | 前驱只来自accepted claim；无证据为UNKNOWN；数组相邻不造边；token原文不进入台账/SSE/LLM/日志 | WF-07/08 |
| WR-04 | 两个理财请求真实重叠，父子nodeId相同并交错完成 | 每个节点executionId唯一，父run只含父定义节点，子run绑定实际父node；不出现跨run前驱，子图不增加顶层run计数 | WF-03/09/14 |
| WR-05 | 余额已知/未知账户、理财低风险/不支持风险及无匹配产品 | 选中分支真实执行，未选分支不执行不产生token；默认低风险仅真实R2，拒绝分支无查询或购买副作用；定义与实际分支同源，排他汇合正常、并行join拒绝 | WF-01/03/06 |
| WR-06 | 同session两个外部输入，以及一个输入执行余额+理财 | 前者两个可信turn，后者open/可靠终态各一次且两个顶层run共用session/turn/trace；子图继承身份；内部重入不加轮；重开后API/Replay仍能关联 | WF-04/09/15 |
| WR-07 | 真工具抛错及Core返回非COMPLETED WorkflowOutput；已有前序执行 | SSE/Span/可靠终态不误报成功；已执行部分证据可持久回读，未知节点不写未执行；失败run的交付ACK不等同业务成功 | WF-08/10 |
| WR-08 | 401/403/确定性400/422、500、run同内容200和异内容409、响应revision不同 | 确定性拒绝隔离，409不换ID不计PUBLISHED，500待重投；记录API返回revision；缺少/非法响应不能自行宣布成功，全部内容来自已冻结正文 | WF-10/11/13 |
| WR-09 | 服务端agent/deterministic两种启动配置，客户端注入mode/system/producer/graph/run | 启动配置唯一决定执行方式，非法配置拒绝启动或就绪；客户端不能改模式或身份；原DeepAgent入口独立 | WF-05/16 |
| WR-10 | 真实模型单意图、多意图、无工具、未注册/资金类工具调用、额度/网络失败 | 单意图只对应一图，多意图实际两个Workflow工具并产生两顶层run；不强求两次模型HTTP；未调工具不签图；只读白名单拒绝转账/购买；额度失败不回退确定性结果，模型拒绝不伪装网络失败 | WF-04-A/B/C扩展 |
| WR-11 | 原手机UI发多意图，同轮打开Trace树/瀑布/运行视图及Replay | 两定义各自hash对应、父子归属正确；Task/Outbox/Fact/API/DOM同session和turn，可靠编排证据可重读；不能以两次独立UI输入代一次多意图；DEMO和来源标识可见 | WF-04-D、GRF-10、SCT-13 |
| WR-12 | canary、采样0、坏owner/跨系统；GRF07新命名空间；最终制品检查 | 秘密/token不外泄；采样0无替代Span但可靠事实不丢；授权拒绝且UNKNOWN零增；GRF07先证无定义/禁API预灌再OTLP归档、重启授权全文hash相同；两BOM指纹各自匹配，旧Core红例和skip如实登记 | WF-04-E/12/13/15/16 |

WF-04原A中“execution各三行”作废：条目数由同一WorkflowPlan的实际选中节点oracle产生，理财父图和子图分开计数；不能用固定3掩盖子图/分支。原C的提供商不可用可用MODEL_UNAVAILABLE表示；模型拒绝或没有工具调用必须按实际来源区别。A..E与WR-09..12共同组成本次真模验收设计。

可复跑测试应覆盖公开chat→生产pipeline→真实Core→journal→真实HTTP平台，而不是在重启测试中补造execution列表。源/发布层用模型桩先固化RED/GREEN；原生模型和UI部分另记录条件门，不把skip或静态检查算PASS。

1025实施证据见《Jiuwen-Workflow执行发布修复与原生实连-1025》：WR-01..10已有源侧组合证据，真实模型两输入补WR-06/10/11的多图、单图与原手机/平台页面腿。WR-12的GRF-07使用投前空命名空间、同构真实执行导出oracle、普通键截断反控和重启授权回读；未齐前不标正式GRF-07通过。网关另补四条分段/超时控制；公开chat的可靠投递断言须检查平台实际路径收到一条且有效ACK，不能仅断本地Outbox有行。C1公共埋点500和缺源徽标问题记报告§7并追加真实HTTP库/页面回归；94分母及原正式状态不变。

**1019历史备注（1024现行实施/补验状态见§6及复核报告，不以此段判断当前未开工）：** 已将无sourceIds、全局handler归属、字面量版本、Map复制、子图误计顶层及完整性误判纳入负控制；以上设计均已获用户批准。没有实施测试结果，不输出功能PASS或构建兼容结论。下一门是审阅两份实施计划并明确开工。
