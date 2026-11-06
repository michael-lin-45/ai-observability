# 150 T4 生产交接准入来源与最小身份方案

> **150 T4-DISPATCH 当前停止点（1106）** 150 T4-DISPATCH 的 C-13 显式 v2 SDK 持久交接与恢复调度在 Java 执行侧及隔离银行合同范围完成。Runtime App Full 2062 项，4 个 JDK 17 条件 SKIP，零失败和错误。银行回归 204 项及六矩阵独立构建 42 项全部通过，完整六矩阵 6 PASS，封装 JAR 冷窗 7 PASS。 C-12 投影、C-13 执行侧和原持久 Root Source 出口均可供 Java 消费。公开 bank HTTP、gateway 和 UI 由 C-11 原 owner 接线。A 系列、新候选、原生及实际资金 NOT_RUN。正式 94 保持 85 PASS / 2 FAIL / 6 NOT_RUN / 1 SKIP。AGT-020 WAITING_SOURCE。

> **T4-AUTH最终回执**：150 T4-AUTH在已批准A范围内源码/身份组件及SessionAccess组合消费限定通过：新增Demo caller校验、永久新会话owner/创建引用及原C-12/C-13请求级消费，普通读不补owner，旧会话不追认。最终fresh13类155项零F/E/skip、actual0；新JAR真实执行创建/原重放/撤销拒绝，8个新增class实际装载绑定。104 main class中旧96字节不变，装配/POM/依赖/R/S/Core不变；真实AOF冷副本守恒，105个累计PID/birth离场。首轮编译1保留，私仓复制中断原exit未采集、续作独立核齐无覆盖。正式94仍85 PASS/2 FAIL/6 NOT_RUN/1 SKIP，AGT-020 WAITING_SOURCE；新候选/native/实际资金NOT_RUN。 身份来源A已选择且Java身份组件已交付，无需重问；实际部署凭据与C-11公开HTTP/UI/gateway由原owner受控接线，当前公开准入/A系列仍BLOCKED。唯一下一主线单元为T4原SDK持久交接/恢复：原子保存唯一受理与dispatch intent，绑定原Root/Leaf/private input，经原handler交接；发送或准入未知不盲重发，不复进body。142 Leaf来源A/B仍未选，149-R01已闭结果保持。

> 1105用户已明确选择A：批准隔离Demo银行身份域，受控预配caller凭据与新会话归属，不改旧认证。该来源选择已生效，无需重复询问；下文“待选择/pending”均为此前历史。当前先完成149-R01在途完整回归与资源离场，再依本文件A的边界实施验证器/持久归属消费合同及T4交接。批准不等于实现、凭据发布或生产准入验收通过；C-11实际接线仍归原外包owner。

## 已批准A的下一施工单元：T4-AUTH

149-R01收官后，先在当前A1实现独立Java验证器、同Runtime Redis持久归属及现有SessionAccess组合消费，不接管外包HTTP/UI/gateway。问题是C-12/C-13当前只有请求级SessionAccess端口，缺可信caller和持久owner；既有T1/T2/T3及T4-SOURCE结论仍按各自候选复用，身份来源选择不等于这些门已用新生产实现重验。

验证器仅消费部署者显式预配的摘要/issuer/subject/credentialVersion/启停/有效期；原始opaque凭据只来自实际请求受控通道，每次请求重核当前配置，撤销不因幂等缓存绕过。不提供默认可用caller，不读取现有LLM、embedding或观测凭据。组件返回受控失败码，由原C-11接线映射未认证/跨归属响应；客户端身份头、session_id及binding_token不授身份。配置更新由部署者受控来源提供，不新增公开管理入口或在报告中创建凭据。

显式新会话创建才生成server session并在独立命名空间原子create-only建立owner。创建请求引用若需重放，只能返回原创建事实/同owner，不补写旧session；未知写先读取原事实，不能猜未创建或覆盖。普通读/决定/重放只requireOwner，缺失、坏结构、跨system/caller、临时TTL、源不可读拒绝；不迁移或追认旧无owner会话。持久owner是准入事实，不代替Root/Leaf、原money claim或Source结算。

能判红的直接门包括真实凭据校验、跨caller/system、撤销后读/写/重放、有效期边界、重复/坏配置、未知创建回执、并发create-only和原Redis冷恢复；组合门必须实际走auth+owner→决定重放→仅miss核原投影。测试仅独立临时caller/新Redis/新会话；不修改现有认证或资金数据。先定向新组件及受影响C-12/C-13回归，按真实装配/依赖变化确定当前银行必要门，create-only源副本和fresh实际POM输出；不因新身份库强跑无关全栈，也不把fixture作为已接线生产入口。

本单元停止在身份组件与消费合同，C-11接线由原owner交付，生产原SDK持久交接/恢复T4仍须绑定原typed input、Root/Leaf与执行claim另行完成。新身份域无实际部署/凭据发布；native/资金/正式94不因该组件变化升级。输出/源HEAD/依赖/命令/exit/XML/时间和资源归属在开工时核定，不套用149-R01尚在运行的结果。

状态：用户已批准身份来源A，T4-AUTH身份组件及SessionAccess消费限定PASS；公开C-11及生产T4交接仍NOT_DELIVERED，不再等待A/B选择。此前来源子门的历史起点W22a8164e，R618b525b、Sff114c92、Coreac367478；规则2026-11-05.r2。保留T1/T2/T3已闭组件，不重做Full、不启原生/资金或长驻服务。

## 已核落点与不得复用的来源

C-13 Java原受理/claim已交付，但尚无生产dispatcher。TerminalDeliveryRecoveryDispatcher实际只把已封存终态重新交给SDK持久化，明确不调用agent/body，不能拿它派发ACCEPTED。A2ATaskContinuation只接受现有原内部恢复继续请求，并依赖其原执行CAS/状态；不能把银行外部确认伪装INTERNAL_CALLBACK。

原SdkDeliveryInputIdentity在真实post-prepare准入时产生SDK input UUID；S InputTurnBoundaryFactory.open产生真实Source turn UUID。它们不是外部Message.messageId/requestId，不能拿客户端消息ID、C-13 receiptId或查询结果补造。TerminalDeliveryInputBinding仅在原typed identity打开后register真实journal；Handle是投递坐标，不授body权。BankRootWaitingCallReader要求真实typed Root中断+持久原owner，BankPendingTransferReader要求真实typed Leaf等待/carrier/registry；公有INPUT_REQUIRED/Task/文案不足。

C-11当前没有可复用的银行caller凭据验证器及caller→session持久事实。OBSSESSION/观测AuthUser只代表观测权限，ingest为服务凭据，binding_token仅观测；不能作为新银行执行授权。Root producer/session/turn也不是caller。

## 已批准A：隔离Demo银行身份域（1105用户选择）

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


## 149-R01收官后的接续

149-R01来源结算断点在源码/App组件/当前银行合同范围限定通过：Rb119b5e0保留同一私有FAILED封存见证，入队抛错后仅一次调用原Source回调，原运输异常仍抛出。最终定向3类42、App完整2050（0F/E、4个JDK17条件SKIP）、银行六类40均actual0；新闭包银行六矩阵及独立八HTTP窗全PASS，八冷读通过。SDK原FAILED/ACK和真实WRITE一次、同原input/turn的TURN_FAILED/receipt、body0、原PREPARED/WAITING守恒及源/依赖/装载/资源离场已核。旧149的4 FAIL/4 PASS、首次定向2F和临时负控采集缺口保历史，不拼签。正式94仍85 PASS/2 FAIL/6 NOT_RUN/1 SKIP，AGT-020 WAITING_SOURCE，native/资金NOT_RUN。

用户已明确批准150-T4身份来源A：隔离Demo银行身份域、受控预配caller凭据与新会话归属，不改旧认证，无需重问。唯一下一施工为既有150-T4计划的T4-AUTH身份组件与SessionAccess消费合同；主线不接管外包C-11 HTTP/UI/gateway接线，生产T4交接/恢复及公开准入仍NOT_DELIVERED。142 Leaf来源A/B仍未选。

## T4-AUTH开工边界（1105，已批准A内实施）

起点W3d7b35391f63ba3c4b0a8ce65c9a751c9a27cfee，Rb119b5e0/Sff114c92/Coreac367478。责任为BankDemoCallerVerifier、BankDemoSessionOwnership、BankDemoSessionAccess及精确测试；不改外包HTTP/UI/gateway、旧认证、现有自动装配或数据。生产入口仍default-off；真实凭据来源由部署者预配的摘要catalog提供，无默认caller，不在本轮创建实际部署凭据。

唯一写入口createNewSession内部生成server session；原子保存owner与认证caller的创建请求引用，重复创建只读回原owner/session。普通requireOwner/SessionAccess无写权限。凭据每次由实际请求受控supplier交入并重核当前catalog/启停/有效期，owner按system+session严格持久核验；新凭据同issuer/subject可按受控轮换继续使用原新会话，不追认旧会话。未知创建回执只读原引用/owner，不盲重写；坏结构/TTL/不完整映射拒绝。无调用body/Source/money的权限。

判红包括实际鉴权/跨用户与system、撤销后合法重放、有效期、重复digest、普通读补owner、未知创建回执、两创建者、持久事实损坏/TTL、冷AOF原事实守恒；组合实际C-12/C-13原端口，auth/owner必须早于决定重放/原投影读取。测试身份仅本轮随机临时值，不记录秘密；自有Redis串行/AOF always/PID+birth+真实退出。

输出C:/Jiuwen/builds/p09-150-auth-1105，独立私有复制仓和create-only A1源副本、实际POM fresh target。149-R01私仓和默认M2不写，Runtime/S/Core不重建，149-R01 App Full按不变源/JAR复用；新身份类/受影响C-12/C-13与必要SDK类完整回归，以实际XML定集合。只有现有生产class/装配真实变化才扩银行六矩阵，未接线的认证不能由旧六矩阵代签。停止在新身份组件与SessionAccess消费合同；C-11公开接线及T4派发仍另门，正式94、AGT-020、原生/资金保持。


## T4-AUTH最终回执与原owner消费接口

150 T4-AUTH在已批准A范围内源码/身份组件及SessionAccess组合消费限定通过：新增Demo caller校验、永久新会话owner/创建引用及原C-12/C-13请求级消费，普通读不补owner，旧会话不追认。最终fresh13类155项零F/E/skip、actual0；新JAR真实执行创建/原重放/撤销拒绝，8个新增class实际装载绑定。104 main class中旧96字节不变，装配/POM/依赖/R/S/Core不变；真实AOF冷副本守恒，105个累计PID/birth离场。首轮编译1保留，私仓复制中断原exit未采集、续作独立核齐无覆盖。正式94仍85 PASS/2 FAIL/6 NOT_RUN/1 SKIP，AGT-020 WAITING_SOURCE；新候选/native/实际资金NOT_RUN。

身份来源A已选择且Java身份组件已交付，无需重问；实际部署凭据与C-11公开HTTP/UI/gateway由原owner受控接线，当前公开准入/A系列仍BLOCKED。唯一下一主线单元为T4原SDK持久交接/恢复：原子保存唯一受理与dispatch intent，绑定原Root/Leaf/private input，经原handler交接；发送或准入未知不盲重发，不复进body。142 Leaf来源A/B仍未选，149-R01已闭结果保持。

Java生产接口：BankDemoCallerVerifier(deploymentKind,systemKey,catalogSnapshotSupplier,clock)及verify(实际请求头)；BankDemoSessionOwnership(redis,verifier,clock)的createNewSession(实际请求头,创建请求引用)只生成新server session，requireOwner(实际请求头,session)只读；BankDemoSessionAccess(ownership,实际请求头supplier)直接实现原SessionAccess。caller DTO或任意身份头不能作为owner写入授权。supplier须由C-11原owner绑定受控配置/实际请求，不从客户端JSON或观测token认人；本库无默认bean或公开管理入口。

预配catalog仅保存digest/issuer/subject/credentialVersion/启停/有效期，显式Demo和system域；最多1024条，opaque采用43–128位Base64URL字符，部署者生成高熵值。owner与创建引用合同version1，私有JSON字符串元组SHA键，记录不超过16KiB且TTL=-1。Kind只供原C-11 owner映射响应，本轮没有HTTP状态验收；坏源/结构/版本/TTL拒绝，未知创建回执不再写。实际部署caller由部署者预配，未把本轮临时身份发布到生效配置。

targeted-01编译actual1/测试0，无XML，移除错误的App生产依赖借用后，targeted-02新两类20方法actual0；regression-final同源13类155方法0F/E/skip、actual0。实包核验独立排除target/classes，8个身份class从实际JAR加载，创建/原重放/撤销拒绝通过；JAR44908e03708bc7773b1d1c492097f744e92db07e6778f3b7594be8d37a60d354。旧96 main class/装配/依赖不变，新8；R/S/Core和原149-R01闭门不重开，不套旧六矩阵签认证。源码/class/JAR/XML/命令/真实exit/UTC及105个累计PID/birth离场见本轮报告与evidence。私仓复制原进程退出未采集，续作核8399文件已齐、补拷0，父仓未写。停止在组件消费合同，生产T4持久交接/恢复、公开C-11及A系列仍有后续门。


1106接续收官：1105施工单元原测试/UTC记录保留，不因跨日改写；最终质量检查在1106接续，本地接收以实际commit回执为准。未推送，旧认证、用户配置与外包在途文件不暂存。


## 150 T4-ROOT收官与下一步（1106）

150 T4-ROOT原持久Source只读SPI/DTO、银行鉴权消费组件及当前银行合同限定通过：Spec123项，S定向78及Full934项（4条件SKIP），银行18类189项、六类40项均零F/E；完整六矩阵6 PASS、12份原Source裁定读取一致，实际JAR另一JVM冷读一致。正式94不变，AGT-020 WAITING_SOURCE；新候选/native/实际资金NOT_RUN。 权威为150接收/施工记录、《Jiuwen-Java高码-P09原持久Root裁定只读出口与银行合同报告-1106》及evidence/jiuwen-p09-root-decision-port-150-root-1106。

C-12投影与C-13受理/原claim Java组件已交付；C-13生产SDK持久交接/恢复调度仍未交付，公开HTTP/UI/gateway由C-11原owner接线，A系列未签。下一优先T4-DISPATCH：原子受理+dispatch intent，绑定真实private Root/Leaf及post-prepare SDK/Source身份；发送或准入未知持久诊断、不盲重发、不复进body。身份A已批准不重问，142 Leaf来源A/B仍未选。

R=c774df931e55081fb737616f3219714342bc389f；S=a25d90877f95c90fa798daae48dde7fad4e09de2；Core=ac36747815034ea49af25e66f4887544a9be3696只读。W生产起点b8101c37762b2b8523baab5d2c5528a7282c2c5a；本批W提交后再记commit，不伪称未提交HEAD。构建根C:/Jiuwen/builds/p09-150-root-port-1106，独立私仓8399文件、父仓不写。规则2026-11-05.r2；用户规则/配置及外包WIP保留。


## C-11公开入口接线交付清单（1106）

归属：C-11公开bank HTTP入口、gateway凭据通路及UI消费由外包原owner单写；主线提供已批准A的BankDemoCallerVerifier、BankDemoSessionOwnership、BankDemoSessionAccess和执行侧C-12/C-13/Root Java能力。主线不代写对方入口、不发布实际凭据、不启现役服务。T4-DISPATCH 的 Java 执行侧已随本轮原件交付。公开接线以原 owner 在自身入口上的真实验证为准。

1. 原owner在隔离Demo部署受控配置调用者凭据目录与systemKey，保持无缺省放行；gateway转发真实请求Authorization到bank入口，不用OBSSESSION、观测binding_token或客户端身份头替代。实际凭据只走部署配置，不进报告、测试证据或响应。
2. 仅真实会话创建入口调用BankDemoSessionOwnership.createNewSession；新会话和创建引用原子持久化。后续C-12/C-13/Root读取、首次决定、同决定重放都从当前请求取Authorization，调用BankDemoSessionAccess.authenticateAndAuthorize及其持久requireOwner路径；不补登旧会话。后台worker不读取请求线程凭据，不把凭据写进intent。
3. C-12按session调用BankPendingTransferQueries.read，透出原Leaf标识/operation/attempt/version；C-13调用执行侧BankTransferDecisions.submit，顺序固定为auth+owner→原回执重放→miss核投影版本。真实v2接线须由固定Root/Leaf源装配ServePendingInputTargetQuery、原RequestHandler/Source factory与SdkUserInputDispatcher、同Runtime Redis和原Source只读port；由服务生命周期启动/停止同一BankTransferDispatches owner。公开HTTP响应只映射受理与回执，不在控制器重发原确认或执行body。
4. 普通Root查询用BankRootDecisionQueries读取原producer/session/turn；按C-13业务tuple查询时调用鉴权的BankTransferDispatches.inspect，只返回实际准入绑定的rootInput与原Source状态。缺回执WAITING_SOURCE；发送未知保诊断，不从HTTP200、任意INPUT_REQUIRED、消息ID或ACCEPTED补结果。
5. 完成标准：真凭据及真实会话归属贯通bank/gateway；无凭据/撤销/跨会话即使命中旧回执也拒绝；同决定保首回执且不新增SDK输入，异决定冲突，旧版本只在miss拒绝；记录SDK原准入/Source原回执与真实body计数，取消成功行0；超时/断流/冷重启不重新执行、不假造取消或资金结果。公开A系列在自身候选与实际入口证据齐备后另签。

可并行：原owner准备隔离配置、gateway透传、C-12与Root读口联调。C-13 的接线可以消费已准出的 T4-DISPATCH Java 组件。公开开放仍须完成原 owner 的 C-11 装配与负控。只能整理证据：历史无owner会话、旧pending和未批准原生/实际资金窗口。身份来源A已批准，无须再选身份域；142 Leaf来源A/B不混同。

## 150 T4-DISPATCH 交付回执（1106）

150 T4-DISPATCH 的 C-13 显式 v2 SDK 持久交接与恢复调度在 Java 执行侧及隔离银行合同范围完成。Runtime App Full 2062 项，4 个 JDK 17 条件 SKIP，零失败和错误。银行回归 204 项及六矩阵独立构建 42 项全部通过，完整六矩阵 6 PASS，封装 JAR 冷窗 7 PASS。 C-12 投影、C-13 执行侧和原持久 Root Source 出口均可供 Java 消费。公开 bank HTTP、gateway 和 UI 由 C-11 原 owner 接线。A 系列、新候选、原生及实际资金 NOT_RUN。正式 94 保持 85 PASS / 2 FAIL / 6 NOT_RUN / 1 SKIP。AGT-020 WAITING_SOURCE。

W 实施提交 `cc40493093ac908f0af845c218141ecf9cab9225`，R `dec0ddc467e65a6ca28df180144319767cb34caf`。详见[交付报告](../tests/observability/Jiuwen-Java高码-P09-C13持久SDK交接与冷恢复合同报告-1106.md)。
