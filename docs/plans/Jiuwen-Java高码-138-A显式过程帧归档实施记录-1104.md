# 138-A 显式过程帧归档实施记录（1104）

> 当前：138-A源码/组件与当前银行合同限定收官：R最终源锁cf789aec443cb7e42ecd87e6a346307e51776196（生产修复d87526d，后续仅测试补强），Runtime完整fresh2431项/0F/E/11SKIP，实际106族并集逐族非零XML；S完整914项/4SKIP、必要透明层17族、intent7项及银行39项，均actual0。当前新闭包显式v2银行六矩阵全PASS，源/依赖/class/JAR/配置/命令/exit/XML/起止及资源离场已核。前三Full FAIL与所有开发失败保持，不拼签。正式净变化0，94仍85 PASS/2 FAIL/6 NOT_RUN/1 SKIP，AGT-020 WAITING_SOURCE。新候选/原生/资金NOT_RUN。唯一下一步139独立新候选与无资金原生（显式v2、完整冻结含spec、实际加载、新输入/注册后采集）；不重做135/136，不碰旧pending，不自动激活或推远端。

按主人已选A在当前会话顺序执行；使用writing-plans/执行计划/TDD/完成前验证，不创建Agent或worktree。设计方向不再重复请示。

**目标：** 显式启用新版SDK归档时，可信Core过程帧继续实时通知，终态Task不累积过程artifact/history；完整业务BODY及未知数据保留，128 KiB上限不变。

## 七要素与源码/资源

ID138/P02，责任Runtime适配及SDK归档策略。W956921b、R f2222959896e59dfaf0dda63d391662c6b675ba3，R实际目录D:/GitHub/closures/r37-sp-runtime-1030、分支codex/r37-sp-restricted-recovery，开工clean；S13030d85/Coreac367478/UIa62187c6保持只读。真实依赖来自136已锁的私仓，复制到本单元自有仓后核完整清单，不写默认M2或外包仓。137-B旧候选/数据/FAIL不改。

可失败判据：同类长流式进程在显式新策略下，SDK终态完整业务BODY不变、过程帧不留在artifact/history/终态metadata中；未知Map或未知OutputSchema不因type同名被删除。旧默认与既有SDK合同不变；上限之外的真实业务BODY仍按原合同HOLD，不调cap、不伪造幂等或body许可。

直接门为Core原始事件分类、实际SDK事件处理器/TaskStore终态原件及普通/hosted生产配置绑定；相关回归为完整旧/新Runtime P02族、相关Core handler族、S透明caller和银行query/stream/cancel，真实依赖变化后完整六矩阵。稳定后最终create-only源码快照/实际POM clean test，完整argv/exit/XML/起止/来源SHA。候选/native新单元，不在本源码组件报告跨层签收；资金/Core许可仍独立。正式94与AGT-020不变。

允许修改R的QueryChunk衍生类型、JiuwenCoreAgentHandler、A2AProperties、新StreamArchivePolicy、A2AAgentExecutor及普通/hosted装配和对应测试。必要S只在实际透明性缺口被证实时另列文件与原因；不改Core、业务UI/gateway功能。W仅本计划/79/00/119/测试报告及必要回归脚本。用户规则和外包70文件不暂存；现役实例与旧数据不碰，磁盘只盘点不清理。

## 接口与兼容合同

1. spec新增final CoreProgressQueryChunk，仍继承QueryChunk且外层type保持chunk，默认序列化不增加可由请求选择归档的字段。只由受信Java适配代码创建；普通JSON反序列化QueryChunk、任意业务Map的同名type不取得该身份。
2. handler只对原始Core OutputSchema分类。已核Core ReActAgent实际生产：llm_reasoning的payload闭形为task_id/content/result_type，content为String；llm_usage闭形为task_id/usage_metadata/result_type，usage_metadata为真实UsageMetadata对象。result_type必须answer。额外/未知字段、普通Map、未知type、TraceSchema、llm_output和业务终态一律原完整归档，不递归搜type删BODY。
3. A2AProperties.stream-archive-version枚举ALL_ARTIFACTS_V1（默认）与BUSINESS_ARTIFACTS_V2（显式启用）。普通及hosted装配都传给executor，不接受模型metadata切换；未知值绑定失败，null拒绝。旧构造器保持默认。
4. 新策略对可信过程帧发送标准TaskStatusUpdateEvent/WORKING，message为空，原完整过程envelope位于固定metadata槽openjiuwen.stream.progress.v1，带明确版本和OPEN状态。实际SDK TaskManager会将旧status.message追加history，因此禁止把过程帧放message；metadata同槽覆盖，只保留最新过程帧，不累计列表。
5. 实际SDK仍按原单写者处理上述WORKING事件，不旁路TaskStore/队列。采用生产者事件队列透明包装：在完成、失败、取消、INPUT_REQUIRED的同一条终态事件内加入同槽CLOSED且无payload标记，然后交原TerminalDelivery队列封存/持久化；默认旧版不包装。最终metadata仅留固定版本/CLOSED，不留帧、不删其他metadata。异常、外部取消及补偿也经过该边界，已封存/复制/恢复条目绝不重写。原先先发CLOSED WORKING再发终态的设计作废：清除写失败而终态成功会留下OPEN内容，不能靠两个异步写假设原子性。
6. 当前SDK客户端事件观察者已将TaskStatusUpdateEvent原样交给onStatus，S透明层已有此接口；本单元先以实际入口证明，不为新策略改变业务成功/回调等待的判定。旧消费者需明确采用新版本过程通知合同，不能声称原artifact事件类型完全不变。
7. 原业务artifact、嵌套BODY、未知数据、终态身份/错误/交互信息、ACK/freeze原bytes/源头双读/配置/lease/fence保持；终态封存后只发送封存bytes。真实push payload或完整业务结果超过原投递上限仍拒绝/HOLD，不截断；128 KiB不是新增通用SDK过程帧限额，过程流沿现有SDK传输边界，不在本单元声称已另建大快照预算。

## 顺序施工与测试

- [x] 目标测试先行：受信OutputSchema与伪造同名业务Map/未知嵌套数据分类；实际SDK大量过程帧与终态store读回、默认旧行为对照、完成/失败/交互/取消/异常清除、普通与hosted配置绑定。
- [x] 首次目标RED记录实际失败点；只实现最小策略和装配，目标/直接相关回归转绿。覆盖补门首跑绿合法，不改生产制造RED。
- [x] 定点自审归档语义、生命周期、真实SDK history与metadata行为，未知输入不得误删；记录源/依赖/fixture变化，稳定生产提交后最终同源fresh。
- [x] 展开旧/新实际必要族，执行完整Runtime及必要S/银行当前依赖合同和六网络矩阵；失败Full不拼接。出源码/组件报告，候选/native独立。

## 初始定位原件

137真实Task/Work/SSE类型计数与失败回执已入137报告及证据目录。138原件根tmp/test/p02-stream-138-1104；实际SDK1.0.0.Final的javap核到TaskManager会追加旧status.message进history、metadata同名putAll，作为本设计必要依据；不是凭SDK一般印象。Java/私仓/POM实际来源随每次命令绑定。工具定位中一次误猜AgentEmitter包名失败后已按原源码import修正，属于入口错误，不作产品RED。

定位开始未有连续timer，先前耗时未知；后续每段写实际起止/墙钟，CPU/计费未知。当前未改生产、未启动任何138服务。


## 目标阶段记录

私有准备真实复制861源码输入和8399依赖文件，168.003秒，源副本和私仓逐文件相同；8399为本次实际私仓数量，不用旧5202数字。Core分类目标首跑1项1FAIL/0ERROR，真实Maven1、87.798秒，断言原QueryChunk缺受信过程身份，XML已提升到该次独占输出。

一次普通Win32长路径复制handler失败，随后shell误继续启动了不完整的green尝试；已按实际脚本/唯一stage/PID+birth核定自有进程树并停止，不能作GREEN，原件classification-copy-error保留。改用已验证filesystem_path读取/复制，不机械重试引号。后续只在开发副本迭代，不用于签收。

Core分类开发迭代green-2：1项0F/E/SKIP、Maven0、136.212秒，私仓未变；运行中曾同步了无关app测试/版本API脚手架进开发副本，导致全树sourceUnchanged=false。该结果只用于TDD定位，不作同源签收；后续稳定后全新快照一次覆盖两个模块，不拼此绿。今后只在当前命令结束后同步开发副本。

SDK归档目标RED：7项6FAIL/0ERROR/0SKIP，真实Maven1，墙钟5427.161秒；五终态缺900条新过程通知，大BODY首artifact仍旧过程帧（版本参数仅API脚手架未接策略），默认旧行为对照PASS。单项XML执行仅约0.2至4.3秒；长墙钟的其余原因未采连续证据，CPU/计费未知，不编造解释。原XML/log保留。已最小接入新策略、五终态/异常/外部取消清除及普通/hosted版本装配，开始直接GREEN。


新增必要文件StreamArchiveEventQueue，仅在已准入的executeAdmitted之后包装，位于TerminalDeliveryEventQueue外侧；SDK terminal CAS仍由AgentEmitter原方法执行，包装在journal seal之前合并关闭metadata。既有源队列身份/排空检查只解开该受控透明层；外部取消/失败补偿重新装饰，恢复不改旧封存原件。该调整解决原“两个异步写”真实故障风险，不新增选型、不改已选A方向。


组件阶段补记：原非原子清除版本7项开发目标0、149.392秒，源码/私仓稳定，仅作为已废实现的开发记录。原子包装首次编译失败45.564秒，实际测试执行0；开发汇总误读取旧7项XML，另存reporter-correction指明，不改原回执、不将旧绿计为本次。已修汇总：必须本轮日志出现Running、XML与命令前SHA不同才计数；缺目标显式失败。SDK非公开类型编译问题改为公开enqueueEvent，enqueueItem只透传；API按实际1.0.0.Final javap，Context7官方当前1.3文档仅辅助，不能替代本轮真实JAR。

原子目标第二轮72项1FAIL/0ERROR，actual1、346.849秒：8项实际SDK归档与3项真实Spring普通/hosted装配全通过，61项durable类中新增900帧案例在原测试辅助5秒内仍SEALED，其余通过。未拼旧绿收官。无该Task的持久化错误日志，但缺ACK/队列原行；新诊断仅把新增案例独立有界观察到30秒并采journal/Task/queue原行，不改生产timeout/lease/ACK；待原件决定是夹具预算或生产失败。历史5秒FAIL保持。新增Root同类核验，原普通/root组件结果不互代。

ACK诊断2项实际0，145.319秒、源/私仓稳定：Leaf观察队列805→16在7.280秒仍逐步排空；Root823→88在5.061秒排空，随后两项均独立ACK原行通过，终态Task与封存事件CLOSED且完整未知BODY保留。原5秒FAIL属该新增900帧夹具观察预算不足；不改生产等待/lease。新辅助30秒只读观察记录队列/Task/journal，最终fresh记录真实ACK耗时。另补真实SDK外部取消入口（1帧验证独立取消接线，不替代900帧大流正控），不扩签资金取消。

必要银行关联扩展：本轮R真实闭包已变，六矩阵完整新跑；为验证新profile而不是只回归默认旧版，允许W的BankJointRecoveryProcess测试载体与jiuwen_bank_sdk_durable_push.py增加受控归档版本参数/实际属性和原Task读回，默认v1保持。仅fixture输入/只读验证，不改银行业务许可或由fixture决定幂等/成功。新v2矩阵必须从生产Task原件核CLOSED，缺标记拒签；旧六JUnit合同仍单独按当前R闭包fresh。

最终直接15项目标首轮actual1/190.729秒，1 ERROR来自新增只读队列采样：取消API已经返回CANCELED、终态后QueueManager.get返回null，而采样器只捕获NoTaskQueueException。修改仅让已离场队列记录-1，Task/journal/CLOSED原判据不减；无生产修复。源/私仓稳定，原XML保留。完整15项目标另轮重跑，不拼旧绿。


稳定源码R已本地提交2ddfb77d82598e40e78d9e5238c2af865891b02d（8生产件、4测试件、1公开契约文档）；最终直接15项0F/E/SKIP，Maven0、109.575秒，源码与私仓稳定。当前root/runtime为create-only真实快照，原POM/native target的完整clean install正在执行；不把定向绿当总门。私仓仅本轮自有repository。S13030d85真实快照6426文件已准备，尚未在新R闭包下执行；Core JAR与136冻结基准SHA一致且Coreac367478未变，复用而不重建。银行工具新增4项错误版本/缺CLOSED/不改原BODY负控通过。

允许的R公开文档为documents/zh/2.开发指南/A2A/出站委派与流式规则.md，随本次协议版本一起更新。后续候选冻结须将spec JAR/CoreProgressQueryChunk纳入关键内嵌依赖和实际类加载来源；136/137旧候选不改，新native仍独立。

银行工具4项重跑只为补原先未落盘的完整命令/起止/真实exit回执，原因及新原件bank-tool-gate/receipt.json已保存，不增加缺陷关闭数。主线仅提交本轮测试工具和执行断点，Runtime完整fresh仍在跑，不提前签PASS。


## 完整fresh第一轮FAIL与取消定位

R2ddfb77的完整fresh实际2426项、0FAIL/1ERROR/11SKIP，Runtime真实exit1；app2001项中新增活动取消案例报WORKING不可取消。原Runtime目录/XML/日志保留，S仍NOT_RUN。包装器finally误用create-only write覆盖初始进度摘要而产生FileExistsError，另存build-summary-failure-correction，不改原结果；真实Maven失败先于包装器错误。

按systematic-debugging核本轮实际SDK1.0.0.Final字节码：DefaultRequestHandler.onCancelTask调用真实agent.cancel后，ResultAggregator.consumeAndBreakOnInterrupt在blocking模式收到任意首个事件也提前返回；若取消tap先接到在途WORKING，就将该Task当取消结果而抛TaskNotCancelableError。这不是取消body重试许可。新增确定性故障注入：真实生产cancel已执行后，仅注入同样SDK首答错误；原始durable/Task原件决定是否能补读答复。未接受取消的拒绝必须继续报错；待ACK/原件未核定不得答CANCELED。不修改Core/银行资金许可，不向旧pending重发。


取消补门RED 1 ERROR/actual1/55.687秒（真实生产cancel后SDK早答故障注入）；最小修复后关联85项0F/E/SKIP、actual0/148.640秒，开发源码/私仓稳定。新增三项：早答后必须取得同次ACK原件、未接受取消仍拒绝、真实terminal写阻塞时超时不得答成功；另保留原SDK公开活动取消案例。新增R允许件TerminalDeliveryPipeline/TerminalDeliveryRequestHandler只将既有completion-timeout传到读回，不重发、不写Task；公开文档同步。R d87526d新源已提交，runtime-final2为create-only源码/native target，完整clean install重新执行，原Full FAIL不追认。后续S全ext、intent装配与银行六矩阵必须用此R新闭包，不复用旧R绿。


## 第二轮Full失败与测试生命周期补强

runtime-final2实际2429项、0FAIL/1ERROR/11SKIP，Maven1、1382.531秒，sourceStable=true、cleanupErrors空/ownedStillRunning空。新取消/归档/装配在该轮分别66/8/3项零F/E；唯一ERROR是既有ResumeContinuationRedisRestartTest在startRedis等待PONG10秒，发生在重启后、业务恢复执行之前。原XML和Redis日志保留于second-full-error-primary；不能称新取消实现失败，也不签总门。

原fixture stopRedis忽略waitFor(10秒)返回值并丢弃Process句柄，无法证明旧实例已退出再启动。原记录没有该wait返回值或连续OS启动观测，故不能断言“旧进程重叠”或“OS慢启动”是此次唯一原因。只补该测试生命周期：等待自有原Process真实退出、核exit0，超过30秒则仅清理该自有句柄并让用例失败、不得重启；启动PONG观察预算30秒，增加PID/birth、ready/exit/墙钟原件。生产代码/超时/lease/Redis配置均不改。该用例为既有T6冷重启必要门，不新增产品门或签任意副作用一次。

必要重跑为该真实冷重启目标，随后R新test源提交+runtime-final3新create-only快照完整Full；原runtime和runtime-final2失败目录、原回执、私仓差异保留，不重用输出、不拼目标绿。S/intent/银行仍NOT_RUN。允许R新增修改仅该ResumeContinuationRedisRestartTest测试件；不是变更共享Redis选型或迁移数据。


冷重启目标1项0F/E/SKIP、actual0/101.065秒，源码/私仓稳定；两次实际Redis ready分别2414/733毫秒、两次graceful exit0分别529/607毫秒。只证明本次实际生命周期，不反推前次未知原因。R测试补强提交2107fc7cd685a61710023027969b44ee148ed48e；正在新runtime-final3完整fresh，S/银行继续等该门，前两轮Full FAIL不追认。


## 第三轮Full失败与期限/次数用例分离

runtime-final3实际2429项、0FAIL/1ERROR/11SKIP，actual1/1257.891秒，sourceStable=true，自有资源已离场。冷重启在此Full已通过（真实ready131/251ms，graceful exit0 1314/1151ms）；唯一ERROR是PushWorkJournalTest.attemptBudgetAndDeadlineStopNewLeasesWithoutDeletingWork第124行未记录status便取Optional。冷AOF按PID+实际启动时间定位（同PID旧实例日志另保留，不凭PID混认），证明真实READY后CLAIM为IN_FLIGHT/attempt1/fence1，租约只有50ms、deadline2000ms。原件缺最终read时间/status，不能断言唯一原因，但原测试把正控可用性寄于超短lease，生产正确拒绝过期读回也会报无说明NoSuchElement。

只补原测试件：次数门使用合法30秒lease和真实NETWORK失败输入，由生产recordAttempt判断BUDGET；deadline单独等待真实Redis TIME越过冻结期限再由生产CLAIM判断DEADLINE；新增CAS后真实延迟120ms的50ms lease读回负控，生产必须拒绝过期lease，不改原件/HOLD/幂等业务决定。原80ms旧fence用例改为真实5秒lease并观察Redis TIME越界，避免盲sleep。生产代码/lease/128 KiB均不改。源码族仍106，不用历史执行数凑门。

首次开发命令编译失败19.189秒，实际测试0，RuntimeRedisClient.eval的keys实际为List而非数组，已查真实接口签名改List.of；NETWORK失败输入按已有协议delay1000ms，不改变生产backoff。该失败不是产品RED，原回执/无旧XML计入均保留。修后执行该完整相关类，再新test源提交/runtime-final4完整fresh，前三轮Full FAIL不拼接；S/银行仍NOT_RUN。


期限/次数相关类第二次开发命令61项1 FAIL/0ERROR、actual1/203.419秒，源/私仓稳定。真实deadline与延迟读回负控已分别返回REFUSED，后者RedisNow1793770387949超过leaseUntil1793770387862；仅旧policyAndLeaseLimits负控被本次宽替换误把非法NETWORK delay0改成1000，属于测试编辑失误。已按唯一完整assert前缀恢复原0，生产不改，完整相关类另轮重跑，不拼前61项的局部绿。原编译失败、该FAIL与原XML保留。


相关完整类第三次61项0F/E/SKIP、actual0/166.159秒，源码/私仓稳定，真实deadline和延迟读回均由生产返回REFUSED。R测试补强已提交cf789aec443cb7e42ecd87e6a346307e51776196，106族源锁重新按该源固定，runtime-final4新快照完整fresh开始；前三Full保持FAIL，S/intent/银行仍等该必要门。


第四轮Runtime完整fresh已PASS：2431项0F/E/11SKIP、actual0，墙钟1173.906秒；583个class与本轮JAR绑定，受控安装差异18，sourceStable=true、资源离场/cleanupErrors空。前三Full FAIL保持。当前controller已按新R完整S ext执行，intent/银行随后仍待，不提前签138总门。实际qualified源Rcf789aec；生产源d87526d不再改。


S首轮完整914项0F/1E/4SKIP、actual1/251.532秒，HostedTrajectoryRedisTest SAVE失败；真实Redis日志指临时RDB无法创建，native路径265字符（目录250），D/C仍有13.342/8.449 GiB。不是据此判S生产缺陷；改用D:/GitHub/closures/j138s-1104/source全新短源码快照，源码S13030d85不变，实际POM/native target，完整S重跑914项0F/E/4SKIP、actual0，188class/JAR一致、受控install差异3。原长路径失败目录/原件保留，初次短快照父目录遗漏在测试前失败也保留，补目录后才执行；不改S测试或生产，不复用失败Full。

R合格源/依赖未变，因此不重复R。新S闭包intent7项及银行六类39项均actual0，银行v2完整六矩阵全部PASS、driver0，source/deps/driver/隐式fixture/probe稳定，真实进程离场。最终逐族XML/来源与用户规则审计正在执行；新候选/native/资金不在138签收。


## 最终限定收官与唯一下一步

138-A源码/组件与当前银行合同限定收官：R最终源锁cf789aec443cb7e42ecd87e6a346307e51776196（生产修复d87526d，后续仅测试补强），Runtime完整fresh2431项/0F/E/11SKIP，实际106族并集逐族非零XML；S完整914项/4SKIP、必要透明层17族、intent7项及银行39项，均actual0。当前新闭包显式v2银行六矩阵全PASS，源/依赖/class/JAR/配置/命令/exit/XML/起止及资源离场已核。前三Full FAIL与所有开发失败保持，不拼签。正式净变化0，94仍85 PASS/2 FAIL/6 NOT_RUN/1 SKIP，AGT-020 WAITING_SOURCE。新候选/原生/资金NOT_RUN。唯一下一步139独立新候选与无资金原生（显式v2、完整冻结含spec、实际加载、新输入/注册后采集）；不重做135/136，不碰旧pending，不自动激活或推远端。

前三Full及开发失败原件保留，R/S/Core源锁与原始命令/exit/XML/class/JAR见138报告和tmp/test/p02-stream-138-1104/evidence/qualification-summary.json。定位与早期文档编辑未连续计时，未知；最终各命令墙钟按原回执，不推CPU/计费。未迁移/打开旧H2、未改旧认证或旧manifest，用户规则和外包70文件保持。
