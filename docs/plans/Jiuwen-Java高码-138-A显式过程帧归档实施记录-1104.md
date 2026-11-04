# 138-A 显式过程帧归档实施记录（1104）

> 当前：A已获批且R已本地提交2ddfb77，完整fresh/S/银行未签收；新生产者事件包装改为公开enqueueEvent，原enqueueItem（含封存/复制条目）原样透传，不引用SDK非公开LocalEventQueueItem。完整当前目标为archive-atomic-target-2，原编译FAIL和旧XML误计数更正均保留。不得把先前7项开发绿签新原子终态版本。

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
7. 原业务artifact、嵌套BODY、未知数据、终态身份/错误/交互信息、ACK/freeze原bytes/源头双读/配置/lease/fence保持；终态封存后只发送封存bytes。单帧或完整业务结果真正超限仍拒绝/HOLD，不截断。

## 顺序施工与测试

- [x] 目标测试先行：受信OutputSchema与伪造同名业务Map/未知嵌套数据分类；实际SDK大量过程帧与终态store读回、默认旧行为对照、完成/失败/交互/取消/异常清除、普通与hosted配置绑定。
- [x] 首次目标RED记录实际失败点；只实现最小策略和装配，目标/直接相关回归转绿。覆盖补门首跑绿合法，不改生产制造RED。
- [ ] 定点自审归档语义、生命周期、真实SDK history与metadata行为，未知输入不得误删；记录源/依赖/fixture变化，稳定生产提交后最终同源fresh。
- [ ] 展开旧/新实际必要族，执行完整Runtime及必要S/银行当前依赖合同和六网络矩阵；失败Full不拼接。出源码/组件报告，候选/native独立。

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
