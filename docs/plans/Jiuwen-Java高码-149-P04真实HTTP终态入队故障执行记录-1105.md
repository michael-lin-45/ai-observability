# 149 P04真实HTTP终态入队故障

规则2026-11-05.r2。W起点d061d20558f4ac092a47f66231f6f52b48a4c216；R618b525b405cd93b0b320f47dd1ffe811702aa0c、Sff114c92fdeff01f0fbd3de5fc6ff764718f884f、Coreac36747815034ea49af25e66f4887544a9be3696。责任层为测试故障注入/证据；生产是否有缺陷由实际结果判定。

## 单元与可失败判据

沿79§11.30.89“enqueue之前”及148停止点，补真实Root HTTP两窗：原终态尚未交原SDK queue即拒绝；真实委托enqueueItem返回后丢其回执。原25方法组件门保留，不重跑M18/M28/M29。SDK保存、保存后丢ACK与148客户端响应丢失不是同一个点位。

实际SDK 1.0.0.Final javap已核：DefaultRequestHandler.agentExecutor是非final私有AgentExecutor，execute/cancel参数为RequestContext、AgentEmitter；生产TerminalDeliveryEventQueue先sealAndClaim再向delegate.enqueueItem投TerminalDeliveryQueueItem。测试helper只在初始化后包装原SDK executor，execute仍委托原A2AAgentExecutor，替换的emitter只包队列；原owner bean、cancel、TaskStore及业务决策不改。队列其余方法全转发，并保留真实MainQueue parent供生产drain反射读取。

注入只认真实TerminalDeliveryEventQueue.enqueueItem调用栈、包私有typed TerminalDeliveryQueueItem、其原Handle/Claim及readCurrent FOUND/SEALED原event；固定本轮sid/Task、system/agent/owner/generation2。不能从日志、任意INPUT_REQUIRED或公有Map判决。helper只读journal/原SDK store、记计数并抛I/O式异常；不改lease/ACK/Task/许可，不伪造生产HOLD/失败/恢复或幂等回执。before不委托；after先真实委托返回，enqueue返回不冒SDK已耐久。

七要素：问题149；责任测试/HTTP-SDK边界；源与实际依赖沿147合格JAR/真实XML CP并重新核集合及SHA；准出为两窗query/stream四案及两健康、两默认关闭对照共八场景，原生产恢复须同原event/head/generation/source完成SDK FAILED/ACK，不重跑body；直接回归为新判据负控、fresh javac两测试源和八HTTP/停服冷副本审计；原生门本轮NOT_RUN；停止于本当前组件/银行HTTP合同报告，不签完整P04或正式94。

## 输入、资源及回归理由

允许改BankJointRecoveryProcess测试载体（默认无新配置不依赖helper）、test/observability新helper/驱动/负控、149记录/报告/精选证据及00/79/总用例/接续入口。不改上游快照、R/S/Core/A1生产。实际POM不变，147全App2042及银行39/六矩阵只复用同源资格；本轮测试载体改变，fresh javac当前载体与helper，不伪称已跑新A1 Full。必要扩测：两healthy验证包装透明；两default验证无新配置时可独立编译/启动且原SDK executor未替换。若生产依赖真变再按影响补fresh/JAR/完整相关门。

辅助：独占Redis、Root/叶JVM、原本机push callback relay及测试driver；不启UI/gateway/平台或资金原生窗。输出C:/Jiuwen/builds/p04-149-1105，create-only源码/编译/数据/日志目录。147私仓、默认M2、旧manifest与现役数据不写；只停本轮句柄/PID+创建时间已证进程，不碰历史pending、旧库或他人端口。默认/新helper实际装载类及SDK executor类型须各自记录。

先正常等待/PREPARED，arm固定本轮Root Task；停本轮叶后只发一次新测试确认触发原REMOTE_UNAVAILABLE。在queue故障日志出现即独立记录SDK/journal及I/O，不将队列返回、HTTP200、空queue或cache当耐久。等待生产原lease/恢复，不由fixture提前expire、强写FAILED/ACK或发第二业务输入。最终body0、原许可bytes/TTL=-1、原WAITING事实前缀及原封存event保持；Core/Outbox结果单独核，缺失保留FAIL-OPEN。

Spring BPP接口沿find-docs取得的最近版本7.0.5官方说明采用static Bean/接口返回，不提前注入业务bean；实际7.0.8由现私仓/运行类核，不升级。正式94仍85 PASS/2 FAIL/6 NOT_RUN/1 SKIP，AGT-020 WAITING_SOURCE、142 A/B及资金/原生未签。无新Agent/worktree/push/自动合并；用户规则/配置和外包WIP不暂存。定位/文档未连续计时，CPU/计费未知，命令阶段记实际墙钟和exit。

## 首探针与判据修正

首轮probe-before实际监督exit1；before-query墙钟62.015秒，清退错误0。真实private SEALED/REJECT_BEFORE已命中且未委托SDK，但Python把实际SDK JsonUtil输出的`{"task":{...}}`联合包装当裸Task，KeyError id；这是设施失败，不计产品PASS/FAIL。原源码三文件与日志保存在first-probe-source、evidence/first-probe-python-source.json及probe-before，不追写缺失的现场快照。

修正只接受精确task联合包装，增加拒绝裸对象/空task/多余字段负控；7方法真实exit0/0.766秒。probe-before-v2独立fresh编译和全新数据重跑，监督exit1/169.813秒，场景112.828秒；输入/源码/三源根稳定、资源已清退。该轮SDK确由原SEALED事件恢复FAILED/ACK，真实WRITE仅一次整数1/OK，随后INPUT_SETTLEMENT_TIMEOUT；属于来源结算缺口，不能用SDK恢复绿签整案。v2三Python源码另存probe-v2-source及对应manifest。

定点源码显示A2AAgentExecutor.failAndDrain先emitter.fail后accepted.run；enqueue异常跳过后者，DeferredSettlement未获已接纳Root结论。TerminalDeliveryRecoveryDispatcher仅恢复原SDK持久化，不执行来源边界或业务体。final-http在当前新完整源上独立重跑全部八场景，逐案保留失败后继续其它隔离场景；SDK恢复快照、private Root/Core观察、来源事实及许可在后续断言前落盘。不修改生产掩盖首轮失败，不以旧25方法或probe拼签最终八案。

## 最终八案取证及停止点

149故障取证完成、来源结算准出FAIL-OPEN：7方法判据actual0；最终独立八HTTP场景4 PASS/4 FAIL，driver实际exit1。四故障均命中原私有入队边界，SDK恢复同原FAILED/ACK且真实终态WRITE一次，但原确认输入未形成TURN_FAILED/来源receipt；两healthy及两default-off对照均PASS。八案body0、唯一PREPARED原bytes/TTL=-1、原WAITING事实保持；八冷读与原件SHA/资源离场通过只证观测结果，不把审计0翻成产品绿。生产0，仅fresh javac当前测试载体/helper，147同源生产资格复用，Maven/新候选/native/资金NOT_RUN，正式94净变化0。权威为149执行记录、P04真实HTTP入队故障与来源结算缺口报告及evidence/jiuwen-p04-enqueue-149-1105。

| 场景 | 结果 | SDK恢复 | Root来源事实数 | 秒 |
|---|---|---|---|---|
| before-query | FAIL | 原FAILED/ACK，单WRITE | 1 | 125.250 |
| before-stream | FAIL | 原FAILED/ACK，单WRITE | 1 | 114.672 |
| after-query | FAIL | 原FAILED/ACK，单WRITE | 1 | 78.469 |
| after-stream | FAIL | 原FAILED/ACK，单WRITE | 1 | 82.484 |
| healthy-query | PASS | 原FAILED/ACK，单WRITE | 2 | 67.234 |
| healthy-stream | PASS | 原FAILED/ACK，单WRITE | 2 | 84.188 |
| default-query | PASS | 原FAILED/ACK，单WRITE | 2 | 75.985 |
| default-stream | PASS | 原FAILED/ACK，单WRITE | 2 | 74.641 |

下一独立源码单元150按新转交授权接续P09 C-12/C-13及原Root裁定只读出口：先核BankPendingTransferReader和ServeInputBoundary.finishDurably/ServeInputSettlementReceipt/snapshot，复用原身份、执行claim与回执，C-11仍外包先行，不接管UI/gateway。149来源结算断点另记149-R01 FAIL-OPEN：整改必须绑定原private typed终态、producer/session/turn、SDK input、continuation/execution及owner/fence，恢复不重执行body；不能由公有SDK状态/日志/任意INPUT_REQUIRED反造权限，超时/断流不变取消、完成或资金回滚。生产或闭包改变后按影响做必要同源fresh、JAR与银行合同，不拼149/旧Full签新源。142 A/B仍未选；P04整案、P11/P12、原生与资金不代签。

原件、完整命令及真实exit以本轮报告和evidence/jiuwen-p04-enqueue-149-1105为准。规则2026-11-05.r2；原阶段失败、设施错误及NOT_RUN保留，不重新签135等已闭子门。


## 149-R01最终回执（覆盖此前在途状态，不改原149结果）

149-R01来源结算断点在源码/App组件/当前银行合同范围限定通过：Rb119b5e0保留同一私有FAILED封存见证，入队抛错后仅一次调用原Source回调，原运输异常仍抛出。最终定向3类42、App完整2050（0F/E、4个JDK17条件SKIP）、银行六类40均actual0；新闭包银行六矩阵及独立八HTTP窗全PASS，八冷读通过。SDK原FAILED/ACK和真实WRITE一次、同原input/turn的TURN_FAILED/receipt、body0、原PREPARED/WAITING守恒及源/依赖/装载/资源离场已核。旧149的4 FAIL/4 PASS、首次定向2F和临时负控采集缺口保历史，不拼签。正式94仍85 PASS/2 FAIL/6 NOT_RUN/1 SKIP，AGT-020 WAITING_SOURCE，native/资金NOT_RUN。

用户已明确批准150-T4身份来源A：隔离Demo银行身份域、受控预配caller凭据与新会话归属，不改旧认证，无需重问。唯一下一施工为既有150-T4计划的T4-AUTH身份组件与SessionAccess消费合同；主线不接管外包C-11 HTTP/UI/gateway接线，生产T4交接/恢复及公开准入仍NOT_DELIVERED。142 Leaf来源A/B仍未选。

报告及evidence/jiuwen-p04-source-settlement-149-r01-1105记录完整命令/exit/UTC/206完整XML、原JAR、713成员无损归档与各SHA。银行driver422.860秒，八HTTP295.750秒，冷读12.938秒；1518条实际装载记录及累计1213个PID/birth离场核验通过，非并发数/CPU。原“六矩阵运行中/八窗NOT_RUN”仅为此前开工快照。
