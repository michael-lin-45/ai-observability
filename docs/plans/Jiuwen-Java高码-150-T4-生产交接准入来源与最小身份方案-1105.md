# 150 T4 生产交接准入来源与最小身份方案

状态：来源/合同核对；生产交接与新身份域NOT_RUN，待用户身份来源选择。起点W22a8164e，R618b525b、Sff114c92、Coreac367478；规则2026-11-05.r2。保留T1/T2/T3已闭组件，不重做Full、不启原生/资金或长驻服务。

## 已核落点与不得复用的来源

C-13 Java原受理/claim已交付，但尚无生产dispatcher。TerminalDeliveryRecoveryDispatcher实际只把已封存终态重新交给SDK持久化，明确不调用agent/body，不能拿它派发ACCEPTED。A2ATaskContinuation只接受现有原内部恢复继续请求，并依赖其原执行CAS/状态；不能把银行外部确认伪装INTERNAL_CALLBACK。

原SdkDeliveryInputIdentity在真实post-prepare准入时产生SDK input UUID；S InputTurnBoundaryFactory.open产生真实Source turn UUID。它们不是外部Message.messageId/requestId，不能拿客户端消息ID、C-13 receiptId或查询结果补造。TerminalDeliveryInputBinding仅在原typed identity打开后register真实journal；Handle是投递坐标，不授body权。BankRootWaitingCallReader要求真实typed Root中断+持久原owner，BankPendingTransferReader要求真实typed Leaf等待/carrier/registry；公有INPUT_REQUIRED/Task/文案不足。

C-11当前没有可复用的银行caller凭据验证器及caller→session持久事实。OBSSESSION/观测AuthUser只代表观测权限，ingest为服务凭据，binding_token仅观测；不能作为新银行执行授权。Root producer/session/turn也不是caller。

## 建议A：隔离Demo银行身份域（待用户批准）

只适用于DEMO_SIMULATION部署，独立于观测与真实银行。由部署者受控预配每个caller的高熵opaque bearer；服务端仅保存凭据摘要及issuer/subject/credentialVersion、启停、有效期配置，不在报告/日志/源码存秘密。不设默认可用凭据、不从session_id或X-User认人；缺失/坏凭据拒绝401，跨归属拒绝403，撤销后后续读/写/重放均拒绝。配置来源与首批caller由部署者明确，原application-local配置及LLM/embedding key不用于该域。

唯一已认证会话创建边界在生成新server session时，以既有批准Runtime Redis的独立bank caller-session namespace原子create-only持久owner：system/session→issuer/subject/创建请求引用/owner合同版本。普通读、首次访问、重放不可创建或改写owner。旧无owner会话拒绝，不迁移、不追认；源不可读或结构坏则拒绝。新索引只是银行准入事实，不建立第二业务/资金结算权威。

最小消费合同：BankCallerVerifier.verify(实际请求凭据)返回可信主体；BankSessionOwnership.requireOwner(主体,system,session)只读校验；createNewSession仅真实创建边界可调用。每次外部请求的C-11接线组合后注入SessionAccess，顺序保持auth+owner→持久决定重放→miss核原投影。gateway由原外包owner受控透传Authorization；不签名/验签观测token，不接收任意身份头自证。业务完成后/原凭据撤销后不允许免auth查缓存回执。

本选择只确立来源/最小实现合同，不默认启实际服务、签发/发布生产凭据或办理资金。主线负责验证器与持久归属消费合同；原外包owner负责bank接收/UI/gateway接线，不并发写其文件。测试使用独立临时caller/Redis与新会话，验证真实校验/跨用户/撤销/冷恢复，不改旧认证或数据。

## 备选B：复用既有银行身份提供方

由用户提供真实银行IdP/受控验证器的来源引用、issuer/audience/subject命名、凭据有效性/撤销语义、服务端接入边界；主线先核可复用性再确定适配，不索取明文密钥到聊天。会话owner仍由唯一已认证创建边界持久建立，旧无owner不追认。未取得来源前保持WAITING_SOURCE，不把观测登录提升为银行权限。

## T4持久交接实施边界（不依赖身份形态的共同合同）

首受理需原子保存唯一决定与派发意图，冻结原Leaf binding、原Root typed owner、服务端请求引用和确定选择；重放不重新派发或补队列。Root目标必须由真实private shadow/typed等待核出，不从client补Root Task，不把Root turn与业务attempt混用。

派发经原RequestHandler/SDK当前输入路径，不能直接调用工具。派发意图不是SDK input，真正SDK/Source身份要在原准入后、原handler/body前绑定；若现接口不暴露所需坐标，才增加server-only typed回调，不能依赖ThreadLocal跨异线程或public metadata。后台owner每页/周期/退出有界，READY可首次派发；已claim/可能发送但缺可核结果则持久未知/诊断，不盲重发或伪造完成。已封存终态可复用原TerminalDeliveryRecoveryDispatcher，且仅恢复投递、不重进body。C-13原money claim继续承担资金体单赢家。

必须留能判红负控：相同SDK Message ID是否复用同一真实准入身份；受理与派发意图原子性；受理后未发送、发送/SDK准入后、body返回前后的冷恢复；双owner；无private源/公有伪造/跨Root-Leaf；真实body入口与原claim/结果一致；timeout/EOF不变取消/成功/回滚。没有真实输入identity/claim来源不能靠旧Full或fixture拼签。

## 当前执行单元与停止点

当前独立子门T4-SOURCE：定点核上述现有SDK/Source代码，补相同Message ID的真实SDK准入负控（不发送确认/取消、不进入资金体），保完整命令/exit/XML/原件与资源离场。只改该测试及本计划/00/79/总用例/启动停止点，不改生产或外包入口，不用默认M2/父私仓，不新Agent/worktree。

依据用户原指令“新大选型、必要来源缺失或数据迁移才对齐”：A是新增产品身份域，B需要真实来源，均不能由继续任务自动推定。须用户在A/B中选择后才实施依赖该来源的生产准入；不因无回复默认批准。已批准Runtime Redis/H2/归档v2/140-A不重问。正式94仍85 PASS/2 FAIL/6 NOT_RUN/1 SKIP，AGT-020 WAITING_SOURCE；149-R01 FAIL-OPEN、142来源A/B及A系列BLOCKED不变。

直接回归选择：本次只新增/调整BankSdkConfirmationDeliveryTest内固定Message ID入口，完整重跑该类现存4个query/stream确认/取消组件正控及新增1个身份负控（以实际XML核数）；旧4控只使用自有DEMO组件，不是原生/真实资金窗。新增负控自身不发送确认/取消、body预期0。生产源码/POM/依赖不变，不重做T3的130项/完整六矩阵，不把旧数加成新Full。


## T4-SOURCE实测回执

实际SDK五方法全0F/E/skip、Maven actual0；新固定Message ID负控产生两份不同的真实journal binding/input/source、generation1→2，body/commit均0，原PREPARED bytes不变。这只说明当前部署不以Message ID复用真实输入，不泛化为所有SDK版本/场景。新私仓/源副本/native target，完整命令/24.937秒监督墙钟/XML与原件已采集；实际CP160依赖逐SHA同T3，96个main class完全同T3，生产0。T3/Runtime/S Full和银行六矩阵不重跑，历史数字不拼本轮。

额外核到现有私有通路：A2AMessageContext.INPUT_CONTEXT_STATE_KEY从ServerCallContext state带入inputTurnContext，A2AProtocolAdapter传给ServeRequest；该字段JSON-ignored。后续优先通过这条现有通路保留真实原ServeInputBoundary/经原factory恢复的snapshot，不默认新增R/S协议，不使用ThreadLocal或公有metadata。仍须证明原身份对应真正被接纳的银行输入，并由真实private Root/Leaf源绑定；创建新的Factory.open不能冒作恢复原input，只有相同Message ID也不能证明源已保存。

本来源子门不实现认证或生产持久交接，也未建立任何caller凭据/owner事实；身份域选择仍pending，没有因等待时间自动批准。原生、资金、新候选、生产恢复调度NOT_RUN/NOT_DELIVERED。下一依赖动作是用户选择本文件A/B后落实验证器与owner消费合同，再由原owner完成C-11接线、主线完成T4交接；其余已批准且不依赖新身份源的独立缺口可另单元推进。
