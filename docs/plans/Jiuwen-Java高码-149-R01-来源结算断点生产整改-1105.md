# 149-R01 来源结算断点生产整改

当前施工；规则2026-11-05.r2。W起点76765d8a，R618b525b/Sff114c92/Coreac367478。C-11身份选择仍pending，本独立P04缺口不依赖该选择，不建立新银行身份域。原149八案4FAIL/4PASS保留历史，T1/T2/T3及T4-SOURCE已闭子门不重做。

问题/责任：149-R01，Runtime A2A失败仲裁与原Source回调。真实149原件显示TerminalDeliveryEventQueue已完成原输入sealAndClaim，delegate.enqueue抛错使A2AAgentExecutor.failAndDrain跳过accepted.run，SDK恢复FAILED/ACK但本确认turn无Source receipt。不能简单把回调移到emitter.fail之前，也不能无条件finally补FAILED；这会绕过原终态仲裁或给冲突/未知封存造来源。

修复合同：Queue仅在原journal sealAndClaim确实返回且原Handle/封存typed event和当前发出的完整事件相等后保存私有封存见证。failAndDrain在入队抛错时，只有同一Queue/原输入已封存FAILED、message逐规范字节匹配，才执行同一次原accepted回调，随后仍抛原运输异常。封存未知/失败、legacy公有FAILED、已封存取消/完成或不同failure message不补来源。原Source DeferredSettlement负责producer/session/turn与真实receipt的唯一结算，不新建Source权威、不读公有Task/日志猜结论，不改lease/钱/Core或重进body。

允许R A2AAgentExecutor、TerminalDeliveryEventQueue及其精确测试；W只改必要driver兼容当前fresh闭包及本计划/报告/00/79/总用例/停点/证据。R/S/Core既有规则/他人改动保持，不接管外包UI/gateway。先真实Redis队列正负控+原Source顺序/迟到错误回归，再当前受影响App实际POM fresh完整模块（无-am，复用逐SHA源锁不变的Spec/Common/Adapter）与当前A1必要银行合同。新R app制品必须真实构建、私仓受控install；必要银行完整八enqueue窗及六SDK矩阵以新当前闭包重跑，不能以旧Full/新子集拼签。新候选/native/实际资金仍独立NOT_RUN。

判红：真实入队before/after故障原Source仍缺receipt；封存失败/不同终态/public伪造也触发FAILED来源；回调或封存不匹配/重复使第二事件；真实body非0或原PREPARED/WAITING被改；新构件/实际加载/命令/exit/XML/起止与资源离场不能绑定。原149的两fault×query/stream及两healthy/two default全部独立新窗口完整执行。profile含现行Legacy与Source-v2的既有相关门，完整P04/正式案不因本限定门升级。

输出C:/Jiuwen/builds/p04-149-r01-1105，create-only源码快照/私仓/fresh native target，补原根隐式fixtures。父147/后续私仓与默认M2只读不写；串行Maven/银行/JVM，记录真实PID/birth/退出。只停已证归属资源，无新Agent/worktree/自动合并/push。不操作旧pending或现役DB，LLM/embedding配置不动。

停止在本来源断点源码/组件与当前银行合同；正式94仍85 PASS/2 FAIL/6 NOT_RUN/1 SKIP，AGT-020 WAITING_SOURCE；142 A/B未选、C-11来源待定及生产T4未交付保持。定位/文档未连续计时，CPU/计费未知；运行阶段实际墙钟另记。

1105在途更新：用户已明确批准150-T4身份来源A（隔离Demo银行身份域/受控预配caller/新会话归属，旧认证不改）。此前“C-11待选择”保历史；本单元运行及Source结论不依赖该新增身份域，完成本单元后再接续150-T4独立施工。不据批准代签C-11接线或生产准入。

## 实施回执（本节为在途，最终以收官报告为准）

R本地提交b119b5e0c6d8d9bf242a30ca3230e72995db191a，四个自有文件，未push。原typed seal+完整事件匹配后一次性领取FAILED见证；public FAILED、取消/完成/INPUT_REQUIRED、不同message、未知seal回执和重复领取不补Source。原运输异常保留，原Source DeferredSettlement继续负责唯一持久receipt；无新资金或业务权威。

targeted-01真实42/2F/0E/0skip、exit1保留：重复调用先被SDK自身终态保护拒绝，测试对队列报错文案的预期不正确。修正为新emitter访问同一Queue，直接验证见证只能消费一次；targeted-02当前完整42/0F/0E/0skip、exit0/51.890秒。final-source full-01实际POM clean install：2050条（2046执行、4个JDK21虚拟线程门在JDK17下SKIP）、0F/E，exit0/1037.922秒；194完整XML、394生产class与实际JAR逐字节一致，只有两处class相较父闭包变化。父私仓/源码稳定及1029个累计观察PID/birth离场通过，该数字不是并发进程数或CPU用量。新JAR摘要07cd0a1ead7612ed797781bbea5e1cbb38fac1ff9a456ba41839967054c1cf83，仅该依赖坐标改变。

银行本轮fresh六类40项零F/E/skip已完成，六矩阵仍在运行，未以部分绿签完整六矩阵；八HTTP入队窗口尚未运行。所有原件在C:/Jiuwen/builds/p04-149-r01-1105，当前不升级149-R01准出或正式案状态。fixture只在实际eval之后读原Redis Source snapshot/receipt并记原字节/摘要，不注入判决或claim，不改变default-off生产行为。Python只读判据现有11方法全绿，完整Source身份/owner/frozen fact负控包含其中。


## 149-R01最终回执（覆盖此前在途状态，不改原149结果）

149-R01来源结算断点在源码/App组件/当前银行合同范围限定通过：Rb119b5e0保留同一私有FAILED封存见证，入队抛错后仅一次调用原Source回调，原运输异常仍抛出。最终定向3类42、App完整2050（0F/E、4个JDK17条件SKIP）、银行六类40均actual0；新闭包银行六矩阵及独立八HTTP窗全PASS，八冷读通过。SDK原FAILED/ACK和真实WRITE一次、同原input/turn的TURN_FAILED/receipt、body0、原PREPARED/WAITING守恒及源/依赖/装载/资源离场已核。旧149的4 FAIL/4 PASS、首次定向2F和临时负控采集缺口保历史，不拼签。正式94仍85 PASS/2 FAIL/6 NOT_RUN/1 SKIP，AGT-020 WAITING_SOURCE，native/资金NOT_RUN。

用户已明确批准150-T4身份来源A：隔离Demo银行身份域、受控预配caller凭据与新会话归属，不改旧认证，无需重问。唯一下一施工为既有150-T4计划的T4-AUTH身份组件与SessionAccess消费合同；主线不接管外包C-11 HTTP/UI/gateway接线，生产T4交接/恢复及公开准入仍NOT_DELIVERED。142 Leaf来源A/B仍未选。

报告及evidence/jiuwen-p04-source-settlement-149-r01-1105记录完整命令/exit/UTC/206完整XML、原JAR、713成员无损归档与各SHA。银行driver422.860秒，八HTTP295.750秒，冷读12.938秒；1518条实际装载记录及累计1213个PID/birth离场核验通过，非并发数/CPU。原“六矩阵运行中/八窗NOT_RUN”仅为此前开工快照。
