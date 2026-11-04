# P02 持久push投递测试方案与用例（118，1103）

> **141限定收官（2026-11-05）**：修复S银行旧构造器丢来源模式/预算及A1两个SPI透传后，A1完整fresh384项、六SUT完整fresh66项、银行39项及六矩阵全部通过。候选B manifest `3e7e7fcc9c5948d7ad6385837ed668fac378f30f4e18bf88a551fab786f503d1`，native-05及独立后验真实0；私有Root9版、7次未结算预算诊断，原producer/session/turn及绝对期限不变，未提前Outbox，不假取消/完成/资金回滚；最终同turn唯一TURN_COMPLETED/SENT，H2会话/轮次及精确事件匹配，原Source私有Root键0，自有13进程/17端点离场。R/Core/S扩展未变门按原同源证据复用，失败native-01至04及冻结入口错误均保留，不拼签。权威为141执行记录、141报告及evidence/jiuwen-source-native-141-1105。正式净变化0，94仍85 PASS / 2 FAIL / 6 NOT_RUN / 1 SKIP，AGT-020 WAITING_SOURCE，目录发布延期。停止在本条无资金Source-v2原生；唯一下一独立单元为受限转账确认/取消前置，先核版本/profile/operation/attempt/钱/Core原件，不向旧pending盲确认；119整体T6及资金/P11等未签。

> **140-A限定收官（2026-11-05）**：源码/组件及当前银行合同 PASS。R `1c5b80639645301553a811ff3ad3cf8c96f27b80`、S `36e0f38269d4967ab755ccf1effe6e617d386ad1`；Runtime Full F 2459项（11 SKIP）、S Full F2 920项（4 SKIP）、common35/A1 382/六SUT64，均真实exit0、0F/E。现存Runtime去重并集111族、S透明层18族及class/JAR/加载来源已核。银行B完整六矩阵全PASS、driver0，补清退对象/错误/自有遗留均0；银行A资源门失败与Full A至E原件保留，不拼签。判断只来自私有typed状态及持久身份，公有字段/文案/任意INPUT_REQUIRED不授权限且有能判红负控；超时/断流只持久诊断，原身份/绝对期限/恢复引用保持pin，不假取消、完成或资金回滚。默认LEGACY，新模式显式启用。实施权威为140-A实施设计，准出原件见140-A整改报告及 `docs/tests/observability/evidence/jiuwen-source-140a-1104/`。唯一下一步为独立的新完整候选与Source-v2隔离原生单元；新候选/native/H2最终投影/资金NOT_RUN。正式净变化0，94仍85 PASS / 2 FAIL / 6 NOT_RUN / 1 SKIP，AGT-020 WAITING_SOURCE，目录发布延期。下方历轮运行断点均是历史。


> **140历史只读阶段（已由140-A取代，139限定结论保留）**：140只读合同核对完成、生产方案待主人裁决：139同context初流INPUT_REQUIRED、后续Root/Leaf Task COMPLETED；源1.1等待事件SENT/attempt1，H2会话和轮次均waiting_user。冻结事件ID按producer/session/turn确定，内部callback保留旧事件；当前同源S已执行8项RootSettlementOutboxRestart测试明确内部callback不发新完成。因此不是重投遗漏，不能覆写旧事实或伪造第二用户轮。技术等待与真实用户等待的来源边界需新显式合同；推荐A延迟唯一最终输入结算，B为独立Root生命周期来源。140最终只读审计actual0/4.312秒，两库SHA及139manifest未变，四关键类来源绑定通过；首轮审计误判system-out actual1保留。未改R/S/Core/银行生产，未重跑Full、建候选或开业务服务，资金NOT_RUN。正式净变化0，94仍85 PASS/2 FAIL/6 NOT_RUN/1 SKIP，AGT-020 WAITING_SOURCE。唯一下一步是主人选择140方案后冻结细化接口与实施范围；不重问Redis/H2/138归档选择，不碰旧pending。

> **139现行（覆盖下方旧停止点）**：139限定收官：显式v2完整候选B及一场全新只读原生通过；common35/A1 382/六SUT64和最终工具78项actual0，复用已闭138 R/S及136未变平台。B manifest 36caa3176e5d4c6d324812644d46b6055ac35399aee3041740a01ba82f53e314；六fat JAR、41关键内嵌/实际加载绑定、851全部内嵌依赖位置、71 XML、完整BODY四次读回，冻结目录无新增/丢失/漂移。native-05 driver0/465.750秒，Root/Leaf均COMPLETED、归档13335/11217字节且CLOSED，Work DELIVERED、ACK原件及注册后新来源精确ID持久化通过；13自有进程/17端点离场。A–D失败及首次后验失败保留，不拼签；source事件当前仅TURN_WAITING_USER，不签异步平台终态或资金。正式净变化0，94仍85 PASS/2 FAIL/6 NOT_RUN/1 SKIP，AGT-020 WAITING_SOURCE。唯一下一步140：先核异步Root完成后的平台终态来源合同与同身份原件，资金确认/取消另单元，先核版本/profile/op/attempt/钱/Core；不碰旧pending。

> **138-A现行限定收官（覆盖下方施工断点）**：138-A源码/组件与当前银行合同限定收官：R最终源锁cf789aec443cb7e42ecd87e6a346307e51776196（生产修复d87526d，后续仅测试补强），Runtime完整fresh2431项/0F/E/11SKIP，实际106族并集逐族非零XML；S完整914项/4SKIP、必要透明层17族、intent7项及银行39项，均actual0。当前新闭包显式v2银行六矩阵全PASS，源/依赖/class/JAR/配置/命令/exit/XML/起止及资源离场已核。前三Full FAIL与所有开发失败保持，不拼签。正式净变化0，94仍85 PASS/2 FAIL/6 NOT_RUN/1 SKIP，AGT-020 WAITING_SOURCE。新候选/原生/资金NOT_RUN。唯一下一步139独立新候选与无资金原生（显式v2、完整冻结含spec、实际加载、新输入/注册后采集）；不重做135/136，不碰旧pending，不自动激活或推远端。 详[138报告](./Jiuwen-Java高码-138-A过程帧归档与当前银行合同报告-1104.md)。

> **135现行限定收官**：135源码/组件与当前银行合同限定收官：修复worker遗漏的对象顺序原bytes误判，Rf2222959896e59dfaf0dda63d391662c6b675ba3（1生产件/1测试件），S0ce0e55/Core ac367478不改；最终新源Runtime103源码族1564项（1560 PASS/4 SKIP）、S17类116项、S intent装配7项及银行6类39项，零F/E、actual0；新R闭包银行六矩阵全部PASS、driver actual0。旧AOF五绿一红、S首次ERROR及fixture错误原件保留，不拼失败Full。源/依赖/class/JAR/加载来源/起止/资源终核齐；候选/native/B118-044后半NOT_RUN，正式94仍85 PASS/2 FAIL/6 NOT_RUN/1 SKIP，AGT-020 WAITING_SOURCE。 详[135报告](./Jiuwen-Java高码-135-T6完整同源fresh与当前银行合同报告-1103.md)。下方施工发现/未执行为历史，候选/native独立。


> **1103总体复核（134之后，仅文档）**：总体进展、P01–P14余项、外包实际交付与需讨论方案，以[总体进展与遗留方案复核](../../plans/Jiuwen-Java高码-总体进展与遗留方案复核-1103.md)为当前摘要。P02已到134，135完整旧/新同源fresh及必要S新依赖回归仍待执行，候选/native另门；外部半量已有代码及返工，尚未主线接收。正式94仍85 PASS / 2 FAIL / 6 NOT_RUN / 1 SKIP，AGT-020 WAITING_SOURCE。下方按日期保留的107暂停、早期待选型、外包“未施工/全部完成”等只描述历史时点，不能覆盖本摘要；本轮未改生产、未执行135或合并外包。

> 134 T6-C对象成员顺序误判源码/组件及银行目标收官：R 63be299d375ac7ef2151d40161ec59608da2e313（2生产件、1测试件）本地比较只忽略JSON对象排列，原冻结bytes/ID/SHA/MAC/时间不改；Source原字节双读和ACK/current-head不减，真实内容/数组/类型/数字词法变化仍拒。目标58项2F原件保留；最终R同源fresh12类478项、0F/E/skip，1426.406947秒；银行clean test6类39项、0F/E/skip及完整网络6场景全部PASS，driver actual0。133的双owner FAIL/AOF NOT_RUN保持历史，不追认旧候选。T6第1步仅源码/组件勾选；完整旧/新去重fresh总门、候选/native仍未签，正式85 PASS/2 FAIL/6 NOT_RUN/1 SKIP及AGT-020 WAITING_SOURCE不变。 唯一下一步：135按119 T6第2步展开实际存在的Runtime旧/新测试族并集并去重，列清单/来源/依赖后执行完整同源fresh，同时用新R闭包完成必要S透明层相关fresh；不以134的12类子集或133旧S结果拼总门。核134可复用的同源银行六矩阵及配置，只有真实输入变化才必要重跑；候选/native另单元，不新Agent/worktree、不清理/改旧manifest、不操作现役或历史HOLD、不push。详[134报告](./Jiuwen-Java高码-P02持久push-T6C双owner冻结字节比较修复报告-1103.md)。下方133及更早为历史，保留其FAIL/NOT_RUN/SKIP。


> 133 T6-B Root身份绑定源码/组件限定收官，银行矩阵未通过：R d81769eef4e5f9eaddd59e6f67d942c556a119bf（1生产件、2测试件）从真实typed identity保留闭schema的原SDK坐标并拒冲突；R final fresh40类729项=725 PASS/4 SKIP、0F/E，980.299739秒；恢复直接回归3类100项、S17类116项及银行6类39项均零F/E/skip。银行网络4 PASS（503、Leaf冷启、Root冷启、丢回执）/1 FAIL（双owner Work HOLD/SOURCE、HTTP0）/1 NOT_RUN（AOF整链），driver actual1；全源/依赖/加载来源原件稳定，未拼接失败Full。新默认Redis工具Memurai4.1.2（Redis API7.2.5），固定D:/Tools/Redis/bin；Lua/TIME/SCAN/AOF工具冷启PASS，旧服务/数据未迁移。T6四步仍零勾，完整旧/新去重总门、候选/native未签；正式85 PASS/2 FAIL/6 NOT_RUN/1 SKIP、AGT-020 WAITING_SOURCE及117历史失败保持。 唯一下一步：134先定位并裁定双owner的SOURCE HOLD：复用133 bank-final-fresh-2原件，以R d81769e、S db428f31、Core ac367478及实际新私仓/JAR SHA为起点；比较原Task/journal/source与冻结payload，区分生产、测试或依赖问题，不预设框架/Redis归因，不由fixture补source或放松HOLD。修复后按119完成同源完整矩阵及原T6旧/新去重fresh总门；同时纠正driver银行Maven入口为既定clean test并展开核对真实selector。候选/native另单元，不新Agent/worktree、清理、激活或push。详[133报告](./Jiuwen-Java高码-P02持久push-T6B银行网络与Root输入绑定报告-1103.md)。下方132及更早为历史断点，保留FAIL/NOT_RUN/SKIP。


> 132 T6-A S接入源码/组件限定收官：修复OTel caller对peer/catalog两项显式能力透传，保留本地trace及原SDK资源；真实R MVC/SDK加S工厂、透明store及SQLite原行完成普通/hosted组件正负控。目标3+4项通过；最终同源fresh 17类116项、0F/E/skip、Maven actual0，209.353444秒，S6422源/5202依赖稳定。S db428f31a8cced7d1b06efebe1e7a2dee68a8552（1生产件、2测试件）；R fe9eb151/Core ac367478未改。仅复制私仓中受控Runtime依赖install，原N仓不改；未install S/改银行载体/跑完整网络/新候选/native/push。T6四步仍未勾，T4银行body/资金/Core仍NOT_RUN；117两FAIL-OPEN/三actual1、正式85 PASS/2 FAIL/6 NOT_RUN/1 SKIP及AGT-020 WAITING_SOURCE不变。 唯一下一步：133继续119 T6银行网络driver：以R fe9eb151、S db428f31a8cced7d1b06efebe1e7a2dee68a8552、Core ac367478为核对起点，复用只读132依赖原件，在新的自有输出/复制私仓受控构建S包；只给BankJointRecoveryProcess加新模式受控装配和只读探针，验证真实银行body/资金/Core与503/Leaf冷启/Root冷启/丢回执/双owner/AOF完整矩阵。冻结候选/native另门，不新Agent/worktree，不覆盖132制品/依赖，不自动激活/push。详[132报告](Jiuwen-Java高码-P02持久push-T6A真实S透明链与RootSDK组件报告-1103.md)。下方131及更早为历史断点，保留FAIL/NOT_RUN/SKIP。

> 131 T5-B自动装配源码/组件限定收官：A2AProperties默认关闭、命名受控Bindings、ordinary/hosted prepare/start/ready/回调/关闭与第二目标回滚接线完成；22装配目标及2实际SDK网络绑定目标通过。最终同源fresh 39类699项=695 PASS/4 SKIP、0F/E，Maven actual0，405.170124秒，860源/5202私仓文件稳定；R fe9eb151ff68c8637191481ba775d30d8867c504（14生产件、2测试件），S e1ce9db0/Core ac367478不变。T5四步仅源码/组件勾选；T4第1步及T6真实S Root SDK/银行body/资金/Core、完整网络矩阵/候选/native仍NOT_RUN。117两FAIL-OPEN/三actual1、正式85 PASS/2 FAIL/6 NOT_RUN/1 SKIP和AGT-020 WAITING_SOURCE不变。 唯一下一步：132按119 T6接入真实银行网络验证driver：核实际R/S/Core与私仓闭包，真实S输入边界/透明caller能力及银行body/资金/Core原件；新矩阵503/Leaf与Root冷启/丢回执/双owner/AOF恢复。先核公开链及必要S适配，不用测试许可补成功；本轮不自动建候选/激活/native/worktree/Agent/push。详[131报告](Jiuwen-Java高码-P02持久push-T5B自动装配与回滚组件报告-1103.md)。下方130及更早为历史断点，保留原FAIL/NOT_RUN/SKIP。

> 130 T5-A生命周期核心源码/组件限定收官：显式DurablePushRuntime、能力检查、准入/双client I/O门及SDK/Redis父guard完成；最终同源fresh 17类533项，529 PASS / 0失败 / 0错误 / 4 SKIP，Maven actual0、外层包装actual1（4项SKIP已核实），346.037104秒。857源/5202依赖稳定；Ree58b929cdcea66e9f82e39e96e034aef63c16fb（7生产件、1测试件），S e1ce9db0/Core ac367478不变。仅组件Bundle.ready，未签默认/ordinary/hosted完整部署ready；T5四步骤仍未勾，T4第1步银行body/资金/Core及T6/native仍NOT_RUN。未改A2AProperties/自动装配/默认Bean，未install/新候选/push。117两FAIL-OPEN/三actual1、正式85 PASS / 2 FAIL / 6 NOT_RUN / 1 SKIP及AGT-020 WAITING_SOURCE不变。 唯一下一步：按131继续119 T5-B：A2AProperties默认关闭配置、A2AAutoConfiguration/HostedRuntimeAssembler及生命周期发布接线；显式共享realm client与scoped状态client，验证真实普通/hosted组合ready、第二目标失败逆序回滚及opaque wrapper；之后T6完整候选/native补真实银行body/资金/Core原件。不新Agent/worktree/push。本核心组件收官后停止。详[130报告](Jiuwen-Java高码-P02持久push-T5A生命周期核心组件报告-1103.md)。下方129及更早为历史断点，保留FAIL/NOT_RUN/原件。

> 129 T4源码/HTTP组件限定收官：有界HTTP客户端、持久worker及受控普通/hosted回调分支完成；最终同源fresh 18类496项，0失败/0错误/0跳过，actual0，372.330092秒。855源/5202依赖稳定；Rdc135e1ef7109d555765c0540d34924da1dc8592（8生产件、2测试件），S e1ce9db0/Core ac367478不变。T4第2–4步仅源码/组件勾选，第1步真实银行body/资金/Core原件缺失，继续未勾选/NOT_RUN。无install/默认装配/新候选/native/push。117两个FAIL-OPEN/三场actual1、正式85 PASS / 2 FAIL / 6 NOT_RUN / 1 SKIP和AGT-020 WAITING_SOURCE不变。 唯一下一步：按119 T5实现DurablePushRuntime/A2AProperties显式默认关闭装配、ordinary/hosted ready及父级资源关闭guard；T6完整候选另须真实银行body/资金/Core原件，原T4该项NOT_RUN保留。不新Agent/worktree/push。本组件收官后停止。详[129报告](Jiuwen-Java高码-P02持久push-T4HTTP投递与接纳回执组件报告-1103.md)。下方128及更早为历史断点，保留FAIL/NOT_RUN/原件。

> 128 T3-G限定收官：非阻塞SDK sender及ACK发现到freeze调度完成源码/组件门；119 T3组合最终同源fresh 33类770项、0失败/0错误/0跳过、actual0，479.497248秒。850源码输入/5202依赖稳定，244已证自有进程身份离场，另208个归属未证或外部观察项；R c27455cb2b54160274049a3a20ddb3c5cde46ff6（2新生产件+1新测试件+1既有测试修正），S e1ce9db0/Core ac367478未改。T3四个源码/组件步骤完成，未默认装配/完整自动恢复ready；无install/真实交付worker/新候选/native/push，T4–T6仍NOT_RUN。117两个FAIL-OPEN/三场actual1及正式85 PASS / 2 FAIL / 6 NOT_RUN / 1 SKIP、AGT-020 WAITING_SOURCE不变。 唯一下一步：按119 T4实现DurablePushHttpClient/DurablePushDeliveryWorker及回调controller显式新协议分支，验证真实503恢复、丢回执及同ID同字节重投；T5装配/生命周期及T6银行native仍另门。复用已闭子门，不新Agent/worktree/push。本模块收官后停止。详[128报告](Jiuwen-Java高码-P02持久push-T3G非阻塞sender与冻结调度组件报告-1103.md)。下方127及更早为历史断点，保留原件和FAIL/NOT_RUN。

> 127 T3-F限定收官：持久Work及Redis时间lease/fence完成源码/组件门；最终同源fresh八类358项、0失败/0错误/0跳过、actual0，202.470514秒。847源码输入/5202依赖稳定，262观测进程离场；R a1933d6d4fe95a995755d789ceae791bb09282b1（3生产件+1测试件），S e1ce9db0/Core ac367478未改。无install/默认装配/sender/HTTP/新候选/native/push；非阻塞sender及完整T3–T6仍NOT_RUN。117两个FAIL-OPEN/三场actual1和正式85 PASS / 2 FAIL / 6 NOT_RUN / 1 SKIP、AGT-020 WAITING_SOURCE不变。 唯一下一步：按119 T3接入非阻塞DurablePushNotificationSender及受控的发现到freeze调度，验证实际SDK sender返回后ACK可继续产生；SDK线程不等ACK、不HTTP。之后再进入T4真实交付。复用已闭子门，不新Agent/worktree/push。本模块收官后停止。详[127报告](Jiuwen-Java高码-P02持久push-T3F持久工作与租约组件报告-1103.md)。下方126及更早为历史断点，保留原件与FAIL/NOT_RUN。

> 126 T3-E限定收官：只读ACK源有界发现完成源码/组件门；最终同源fresh六类189项、0失败/0错误/0跳过、actual0，198.687439秒。844源码输入/5202依赖稳定，156观测进程离场；R e7320007b0089397e4113fc4cb041603749f14b8（1生产件+1测试件），S e1ce9db0/Core ac367478未改。无install/默认装配/HTTP/新候选/native/push；Work/lease/fence/sender及完整T3仍NOT_RUN。117两个FAIL-OPEN/三场actual1和正式85 PASS / 2 FAIL / 6 NOT_RUN / 1 SKIP、AGT-020 WAITING_SOURCE不变。 唯一下一步：按119 T3实现PushWorkJournal/RedisPushWorkJournal：消费真实Confirmation与精确ConfigBinding冻结同字节工作，落持久attempt/nextAt及Redis时间lease/fence CAS；之后接非阻塞sender。复用已闭子门，不新Agent/worktree/push。本模块收官后停止。详[126报告](Jiuwen-Java高码-P02持久push-T3E有界源发现组件报告-1103.md)。下方125及更早均为历史断点，保留FAIL/NOT_RUN与原件。

> 125 T3-D限定收官：SDK只读兼容投影/公开配置边界及客户端受控callback完成源码/组件门；最终同源fresh 20类515项、0失败/0错误/0跳过、actual0，246.519841秒。842源码输入/5202依赖稳定，193观测进程离场；R 75640ff8a613d4e2a7162c207bea5f65e2890967（7生产件+4测试件），S e1ce9db0/Core ac367478未改。无install/默认装配/新候选/native/push；有界ACK发现、Work/sender及完整T3仍NOT_RUN。117两个FAIL-OPEN/三场actual1和正式85 PASS / 2 FAIL / 6 NOT_RUN / 1 SKIP、AGT-020 WAITING_SOURCE不变。 唯一下一步：按119 T3实现PushSourceDiscovery，只读有界发现新epoch已ACK且有精确配置绑定的真实来源，再衔接持久Work/lease/fence及非阻塞sender；复用已闭子门，不新Agent/worktree/push。 本模块收官后停止。详[125报告](Jiuwen-Java高码-P02持久push-T3D兼容与客户端组件报告-1103.md)。下方124及更早停止点均为历史，保留原件及FAIL/NOT_RUN。

> 124 T3-C限定收官：真实SDK私有入口/真实输入绑定/receiver容量及continuation配置继承完成源码/组件门；最终同源fresh 11类408项、0失败/0错误/0跳过、actual0，203.130788秒。838源码输入/5202私仓文件稳定，127观测进程离场；R 6cf8007406b781b77f29979e2f52ec4acdf452ce（8生产件+3测试件），S e1ce9db0/Core ac367478未改。无install/默认装配/现役服务升级/新候选/native/push；SDK setInfo兼容与client受控callback分支、发现/Work/sender及完整T3仍NOT_RUN。117两个FAIL-OPEN/三场actual1及正式85 PASS / 2 FAIL / 6 NOT_RUN / 1 SKIP、AGT-020 WAITING_SOURCE不变。 唯一下一步：按119 T3完成SDK PushNotificationConfigStore兼容适配及A2ARemoteAgentClient受控callbackFor分支，明确迟到setInfo/多输入投影与冲突拒绝；随后衔接ACK源发现、持久Work及非阻塞sender。复用已闭子门，不新Agent/worktree/push。 本模块收官后停止。详[124报告](Jiuwen-Java高码-P02持久push-T3C入口准入组件报告-1103.md)。下方123及更早停止点均为历史，保留原件和FAIL/NOT_RUN。

> 123 T3-B限定收官：持久配置及realm容量存储源码/组件通过，最终同源fresh五类211项、0失败/0错误/0跳过、Maven actual0（156.609535秒）；836源/5202私仓文件稳定，169观测进程离场。R 118c7d4e5d6d3ae6da9ba29e1a2126440e088b62（5文件：3个生产件、2个测试件）；S e1ce9db0/Core ac367478不变。无install/默认装配/现役Redis升级/新候选/native/push。旧Redis写前REFUSED，实际部署能力仍待T5核验；SDK真实入口/receiver前置准入尚未接，原T3四步骤不勾选。117两个FAIL-OPEN/三场actual1、正式85 PASS / 2 FAIL / 6 NOT_RUN / 1 SKIP、AGT-020 WAITING_SOURCE不变。 唯一下一步：按119 T3接入真实SDK入口及新输入/continuation的配置准入、receiver容量与实际setInfo/client合同；先核真实输入能力，存储DTO不得当body许可。后续再衔接ACK源发现、持久工作和非阻塞sender；不重做已闭T1/T2/T3-A/T3-B，不新Agent/worktree/push。 本模块完成后停止。详[123报告](Jiuwen-Java高码-P02持久push-T3B配置容量组件报告-1103.md)。下方122及更早停止点均为历史，保留原失败与原件。

> 122 T3-A限定收官：只读真实ACK源资格模块已完成源码/组件门，最终同源fresh 306项、0失败/0错误/0跳过、actual exit0；833源/5202私仓文件首尾稳定，67观测进程离场。R bb9ed7e198bbacbc24eaeb96e7568378ef75b5e6（5文件），S e1ce9db0/Core ac367478未改；不install/候选/默认装配/native/push。完整T3配置绑定、ACK源发现、工作/sender和receiver容量仍NOT_RUN，原四步未勾选；117两个FAIL-OPEN、三场actual1及正式85/2/6/1、AGT-020 WAITING_SOURCE不变。 唯一下一步：按119 T3继续配置reservation/真实输入绑定与receiver容量前置准入，再衔接有界源发现、持久工作及非阻塞sender；不重做已闭T1/T2/T3-A，不新Agent/worktree/push。本独立模块收官后停止。 详[122报告](Jiuwen-Java高码-P02持久push-T3A源资格组件报告-1103.md)。下方121及更早停止点均为历史，保留FAIL/NOT_RUN及原件；先核R实际HEAD、源码/私仓及资源所有权，用户AGENTS不暂存。
> 121限定收官：119 T2真实Root接纳/同键保留/回执导出恢复及S透明能力已完成源码与组件门。Runtime最终fresh 324项、Solution最终fresh 69项，均0失败/0错误/0跳过、actual exit 0；受控install仅写N私仓，5202文件中15条变化（3个JAR及12个元数据）。R 51bab83f353f9bef5328d82b925c2afd49c18760、S e1ce9db033b884b9878144f00405bb30124354fc，W仅限定文档/补丁证据。没有新候选/装配激活/native/远端push；117两个FAIL-OPEN及三场actual1、正式85 PASS / 2 FAIL / 6 NOT_RUN / 1 SKIP和AGT-020 WAITING_SOURCE不变。 唯一下一步：按已批准119 T3实现配置绑定、真实ACK源资格与持久工作（包括receiver容量准入依赖）；T4–T6及T5生命周期正控仍NOT_RUN。本独立T2单元收官后停止，不自行启动T3、不新Agent/worktree、不推远端。 详[121报告](Jiuwen-Java高码-P02持久push-T2Root接纳组件报告-1103.md)；以下120现行及118/119阶段状态为历史，不覆盖本次T2组件结果。
> 120现行：120限定收官：119 T1协议/身份组件已实现，Runtime提交5db4bc0e5134b77132426db7f610667f9e1a687a（五个新增生产类、一个测试类）。最终同源fresh PushProtocolTest实际113项、0失败/0错误/0跳过、Maven exit 0，墙钟123.599秒；823源/5202私仓文件首尾稳定，加载来源和owned进程离场已核。只关闭T1源码/组件门，未接默认装配、网络、持久工作或Root接纳；未install/新候选/native，117两个FAIL-OPEN及三场actual1保留，正式85/2/6/1及AGT020 WAITING_SOURCE不变。 [120报告](Jiuwen-Java高码-P02持久push-T1协议组件报告-1103.md)记录实际清单；下文“44族全NOT_RUN”为118/119历史阶段。当前B118-004/014/022/024/034仅协议子断言PASS，五个完整族未关闭，其余39族NOT_RUN。

状态：设计态，全部44个用例族NOT_RUN。主人已选择复用Runtime Redis；完整设计尚待评审。本件没有执行产品测试，也不改变117的FAIL-OPEN、三场actual1或正式账本。

119现行：118完整设计已获“继续下一步”接续确认，进入《P02持久push接口与分步施工计划-1103》。本件44族状态仍全NOT_RUN；下文历史待评审措辞不覆盖119接续。B118-002明确本地角色/受控协议声明，B118-028补dispatch义务pin，B118-044构建口径以实际POM及119 T6为准，未降低原生/正式门。

## 1. 权威、目标和七要素

设计以[118开发设计](../../specs/observability/design/79-P02持久push投递-开发设计-1103.md)为准，特别是§4配置先于body、§5只读源发现、§6原子接纳/pin/导出和wire合同。当前生产来源为R72c34f9d34b549a47e2797deb51fa5d3574da196、S e56c9daed9160c9903d71fbaaa962afb823af15b、Core ac36747815034ea49af25e66f4887544a9be3696；W起点e052276b9edddc9c3541b90b9b2f9394e41f8ab5。引用117报告/精选原件，不把旧SDK ACK当新工作或回执。

- 问题/责任：P02 Runtime网络失败重投与进程重启持久恢复；不转嫁给银行body或平台事实库。
- 可失败判据：503后只恢复接收端即自动发送原字节；只重启Leaf恢复同一工作；Root接纳后丢响应/崩溃可重放真实回执；任何故障均不重进原Agent/工具/资金body或伪造Root提交证明。
- 允许资源：后续经批准才在R及W测试载体实现；S仅透明能力确有需求时单列。当前118仅文档/实际SDK只读核时序。Core、upstream、默认M2、外部R107缓存、现役Redis/DB及历史pending不动。
- 直接回归：受影响的SDK输入/终态/journal、sender/receiver、Root callback/continuation、普通/hosted装配与关闭族，按实际修改去重，不机械相加历史测试数量。
- 原生准出：稳定后默认新时间戳fresh，私仓真实依赖/class、冻结完整运行集合和规定原生；P01只复用旧M38冻结候选/配置/输入，不扩签新源。
- 停止点：118设计与用例交付后停评审；实现后各层结果分别报告，正式案不得自动转签。

## 2. 夹具、故障和证据

夹具仅在真实存储/网络边界注入故障、独立计数和读取原件。只能在已核真实身份且归本轮的进程/Redis/SQLite/输出上操作。故障窗口以实际调用或持久写入到达为触发，不用固定sleep猜CAS完成。不能由fixture先return/HOLD、伪造claim/EXECUTING witness、构造资金许可、写假Task终态或调用第二次sender来证明自动恢复。

每运行绑定源首尾SHA、实际SDK/依赖及加载类、配置受控引用/epoch、完整命令与真实exit、实际起止/耗时、XML/日志/请求计数、原Task/journal/work/Root证明/receipt及原Core/资金许可/body计数。Redis中取证脱敏，不抓全环境或含秘密proof头。需要冷重启时使用自有AOF部署及同卷，区分进程重启、Redis重启和断电保证；不修改现役Redis。

未知提交要用真实“提交已发生但响应丢失”和“提交未发生”两分支，不用mock业务判定。并发门使用实际独立客户端/进程及原子结果；HTTP故障代理只延迟、503、断连或丢响应，不代sender重发。源/配置在HTTP已发后变化只说明未知交付，不能凭计数宣称请求从未发生。

## 3. 用例族（44个，完整族均未关闭；120部分协议子断言已执行）

以下每行是一个合同用例族；其中显式列出的分支实施时必须分别展开，44不是JUnit执行数、缺陷数或新增正式案数。每族状态均为NOT_RUN。

- B118-001：NOT_RUN。默认关闭及旧peer/普通旧callback行为保持；新模式未启用不生成工作、不暗升旧pending，旧模式不获得可靠交付声明。
- B118-002：NOT_RUN。按SENDER/RECEIVER/BOTH本地角色检查eval、有限分页、guardClose、strict真实TaskStore/原子Root保留能力及受控服务对协议声明，缺必需项启动失败；不降级内存/全量scan/本地锁。启动不依赖远端在线；实际旧peer由HTTP结果HOLD，不能因远端503拒绝Leaf重启或假报已送达。
- B118-003：NOT_RUN。配置reservation/真实绑定前后写失败、未知提交双分支及容量满；未确认绑定时实际body计数0；未知票据仍占用且读回裁决，不双准入。
- B118-004：NOT_RUN。裸凭据、userinfo、秘密query、公有metadata伪造reservation/owner/route拒绝；持久原件和日志无秘密，不能只靠扫描0证明。
- B118-005：NOT_RUN。冻结configVersion与路由；轮换/撤销不重绑旧工作或改字节，按受控key版本策略验证；同task不同输入隔离。
- B118-006：NOT_RUN。真实SDK setInfo早到/迟到/相同重复/冲突及交错；只投影已受控绑定版本，不能按taskId取最近输入。
- B118-007：NOT_RUN。真实内部callback下一代仅经continuation执行CAS交接并领取新票据；伪metadata、旧代次和无执行来源不能继承配置或再入body。
- B118-008：NOT_RUN。仅COMPLETED/FAILED可资格确认；WORKING、INPUT_REQUIRED、CANCELED、缺终态及历史epoch分别零网络；不擅改既有取消合同。
- B118-009：NOT_RUN。真实SDK显式inline时序TaskStore→sender body→processed，sender登记后立即归还、ACK可继续产生；默认及自有异步executor另核ACK可先于延迟sender body且无hint仍发现；阻塞HTTP不能占SDK事件线程。原“默认inline”前提作废，见128实际依赖字节码补证。
- B118-010：NOT_RUN。Task持久失败、仅缓存命中、processed来源不符或SDK ACK缺失时不冻结READY/不发HTTP；push不写SDK ACK/Task。
- B118-011：NOT_RUN。Task已写但sender未调用、ACK已写但工作未登记两个真实崩溃窗；只重启发送端后有界发现生成同一工作，不再调用业务。
- B118-012：NOT_RUN。SEALED未ACK先走原SDK恢复的noop push，再由独立ACK源发现补投；OPEN/未知副作用不重跑body，不把SDK恢复直接计网络送达。
- B118-013：NOT_RUN。真实源缺失、损坏、错generation/digest/marker或配置绑定缺失均HOLD；零HTTP/零业务恢复，原source保持。
- B118-014：NOT_RUN。配置/work/acceptance/proof/receipt逐字段缺失、错类型、bool冒整数、null、额外字段、重复JSON键、错SHA及尺寸边界；合法正控通过，非法不得被解释成许可。
- B118-015：NOT_RUN。有界分页、重复页、空页/游标、重启游标、外域/旧epoch/其它hosted目标；不会全量物化后过滤，重复发现仅一冻结工作且不永久饿死其它目标。
- B118-016：NOT_RUN。realm票据竞争不超配额，跨键绑定未知保守占位；未决及HOLD不逐出。body前拒新容量与body后超大payload投递HOLD分别核实际body，不能假称后者业务未发生。
- B118-017：NOT_RUN。enqueue/冻结/claim提交响应丢失双分支及重复唤醒，读回原ID/版本，不重建body/时间戳、不覆盖异字节工作。
- B118-018：NOT_RUN。两个worker/进程租约竞争、过期接管和迟到fence；可有网络重复但旧owner不能写新进度/ACK，实际Core/资金body仍单次。
- B118-019：NOT_RUN。真实503后只恢复接收端，持久nextAt/attempt按退避自动重投；所有HTTP body和deliveryId逐字节一致，不由driver第二次调用sender。
- B118-020：NOT_RUN。超时、EOF和Root已接纳但HTTP回执丢失；同ID重试重放持久接纳回执，Root成员应用/资金/工具不重复。
- B118-021：NOT_RUN。空或未签2xx、旧accepted JSON、未知schema、404、409、410及重定向均不DELIVERED；503/429及网络未知按预算分类，禁止自动降级签成功。
- B118-022：NOT_RUN。请求及回执逐项错route/peer/source/owner/epoch/key/purpose/MAC/hash/ID/保留窗和时钟；按完整元组独立算deliveryId，跨agent/route/epoch相同task不得撞ID。恒时校验原语与字段绑定均核对，错误回执不改变发送完成状态。
- B118-023：NOT_RUN。发现后/claim前/HTTP前源或配置变化零发送并HOLD；请求已发后变化单列未知交付，不伪称跨存储读与HTTP原子，不绑新Task。
- B118-024：NOT_RUN。同deliveryId异payload或源配置冲突返回409且零Root变更；合法重复只读原证明，不能覆盖receipt。
- B118-025：NOT_RUN。Root停在RECEIVED后崩溃，重复/重启不能回ACCEPTED；经真实公开入口继续核绑定和原子提交。
- B118-026：NOT_RUN。Root成员结果、APPLIED证明、dispatch-needed和pin在同一次真实shadow CAS；失败/未知提交双分支读原件，fixture不补证明。展开active/early/nonactive及直接RPC结果/callback先后交错；未持久绑定只503待绑定，不以buffer或内存batch签接纳，active沿原Core路径不另起body。
- B118-027：NOT_RUN。APPLIED后submit前崩溃，重复HTTP和启动发现均能再次请求受控continuation；实际Core claim/EXECUTING CAS为单次业务准入依据，不保留COMPLETED即永不再调度的漏洞。
- B118-028：NOT_RUN。receipt导出失败/响应丢失时shadow证明仍pin；已导出但dispatch尚无真实持久消费证据时也保留义务/pin。所有TTL、更新、删除、透明装饰、successor和回退写路径不能丢证明；未确认导出不能回成功，submit返回不冒消费证明。
- B118-029：NOT_RUN。导出完成后HTTP前崩溃、Root已结算/原shadow已删除和Root冷重启，均能重放原tombstone回执；不能从Task终态猜证明。
- B118-030：NOT_RUN。tombstone缺失/损坏/异摘要/过期与保留边界，拒绝伪造ACK；重复导出冻结原acceptedAt/retainUntil/MAC，不延长或重签另一份结果。
- B118-031：NOT_RUN。错parent/batch/member/委派、旧输入、取消、待裁决及跨sid/realm混投分别按原合同隔离；不凭notificationId或同sid择最近任务。
- B118-032：NOT_RUN。新传输认证合法而旧业务MAC非法时保留WAITING_SOURCE/拒采投影及原Task控制语义；传输认证非法则新模式Root写入前拒绝，旧模式不暗增准入条件。
- B118-033：NOT_RUN。发送/接收自有Redis AOF冷重启以及Leaf/Root进程重启后，配置、work、APPLIED pin和receipt首尾原件可恢复；不以mtime或默认内存Redis冒durability。
- B118-034：NOT_RUN。key引用撤销/轮换/过期、无权限引用及异常脱敏；不把凭据落入Task、配置镜像、工作、回执、日志或报告。
- B118-035：NOT_RUN。ordinary与多个hosted target的realm/路由/config/扫描/租约隔离，实际加载模块与受控配置对应；不能借共享Redis串工作。
- B118-036：NOT_RUN。普通装配启停/ready、缺能力和source/config保留不满足deadline时启动拒绝，默认关闭兼容；不能端口开即宣称worker ready。
- B118-037：NOT_RUN。hosted第二目标初始化失败回滚第一目标worker/guard，原owned资源可再关闭；不泄线程/Redis租约或影响其它target。
- B118-038：NOT_RUN。关闭时阻塞HTTP/RedisIO、在途租约、超时及再次close；先停admission再等IO，超时仍STOPPING，不伪CLOSED或提前释放共享Redis。
- B118-039：NOT_RUN。attempt/deadline/认证/容量HOLD与EXPIRED保留原件；受控人工重试需明确同工作/同源资格，不新业务op、不自动删除未决票据。
- B118-040：NOT_RUN。新epoch不补旧pending；停止worker后隔离回退，旧二进制不能覆写带未导出证明的新shadow；不改旧manifest/冻结包或清理队列。
- B118-041：NOT_RUN。真实银行SDK query自动callback使非active Root原等待经原CAS到新代ACK；Leaf原body1、同资金许可CONSUMED、原Core/事实身份闭合，不能只核HTTP200。
- B118-042：NOT_RUN。真实银行SDK stream/原queue与在途取消合同，核原回执和最终持久结论；已进入body的场景不伪签body0，迟到通知不越原取消/恢复边界。
- B118-043：NOT_RUN。真实银行网络矩阵分别展开503恢复、Leaf冷启、Root冷启、接纳后丢ACK、双owner；每场完整同源同输入记录，不拼不同失败/旧Full作一次PASS。
- B118-044：NOT_RUN。最终fresh/实际私仓jar及内嵌类、完整冻结集合、launcher/profile/实际进程与输入同源核验；新候选规定原生及正式案独立裁决，保留所有FAIL/BLOCKED/NOT_RUN/SKIP和旧P01范围。

## 4. 执行顺序、必要门与结论格式

设计批准后才编排实现。先配置/源资格/原子存储的目标正负控，再真实sender/receiver与Root提交恢复，随后普通/hosted生命周期与银行真实HTTP。目标首绿合法，不为造RED改生产。针对实际改变的R/S/W源选择相关合同并给清单、源/依赖/配置首尾SHA、命令/真实exit、skip条件和耗时；重复或扩大必须说明变化、失败、未排除风险或既定门。

稳定后R及受影响模块走默认新时间戳构建目录的最终同源fresh，依赖解析/安装只用本线已核所有权的私仓及独立temp/output；受控install前后逐项记录。不能用固定增量目录或旧jar签收。然后按批准原生用例及部署profile核POM、必需/依赖/辅助服务、launcher参数、实际冻结/运行集合，完成新release及实际进程来源门。当前118不执行这些步骤，也不因文档HEAD变化重建M38。

报告按生产修复、测试与证据补强、正式案净变化三栏；源码/组件/artifact/运行/原生/正式分层。117旧三场actual1和两个FAIL-OPEN作为历史保留，新实现须新运行闭对应门。44族全为NOT_RUN，原94案仍85 PASS / 2 FAIL / 6 NOT_RUN / 1 SKIP，AGT-020 WAITING_SOURCE；不将设计族自动加入正式94分母。

## 120 T1执行回写（仅协议子断言）

PushProtocolTest最终113项/0失败/0错误/0跳过，actual0，123.599111秒。B118-004的受控URI/裸凭据拒绝、014的封闭schema/重复键/整数/尺寸、022的完整身份元组/请求及回执签名、024的同ID异字节在协议摘要绑定层拒绝、034的受控key引用/版本/瞬时授权分别执行T1组件正负控。024的HTTP409、零Root变更与重复读原证明仍NOT_RUN；004/034在真实持久原件与部署轮换的检查也未运行。各族剩余真实源资格、持久工作、HTTP、Root导出及部署恢复未运行，不能整族转PASS。113是参数化执行条目，44是合同族，正式94分母不变。最初编译基线、三次红结果及最终fresh分别保留；SDK错形状夹具扇出不计生产缺陷数。

源/依赖/类及JAR/进程身份/命令exit/XML清单见120报告与evidence/r37-p02-push-protocol-1103；未安装新Runtime闭包，不把旧私仓签为新实现。T2从Root真实Redis单键接纳与proof/dispatch pin开始，保持fixture只注故障、计数和读原件。


## 121 T2补充判据（组件收官，完整族仍未签收）

- B118-025：实际公开RPC-first到Root结算/后继batch，首个push尚未到达；真实原绑定必须保留。请求到达前无APPLIED；到达后真实CAS接纳并导出，不重跑Root/Leaf业务。父Task完成本身不授补签；只有先前持久期待及本次真实VerifiedPush可触发新提交。
- B118-026/028：旧batch期待跨后继、全部写者及冷启保存；旧请求只记原proof，不改当前batch结果。已导出但未消费仍pin；shouldResume=false及submit成功均不能清消费。真实Core execution单胜或事实回执同源核验后才解消费义务。
- B118-027/029：非resume冻结事实前后、实际事实已写但Root回执CAS响应未知/进程离场；准备摘要不是消费，冷启须真实源读回，不能套旧WAITING回执。原件缺失/腐坏不修复成功；真实回执字段和MAC固定重放。
- B118-030..032：Root SDK父身份、producer/owner、当前或原期待成员与委派精确匹配；两个相同remote Task的不同Root不得按扫描第一条接纳。普通SDK公有TaskID/metadata不能进入Root新namespace；reset先核Root义务，不先清Core/SDK。
- B118-016及T3/T5关联：receiver期待容量需执行前准入、持久保留/UNKNOWN读回及受控释放；sender opt-out不伪称receiver无义务。缺能力拒绝ready，单记录192KiB及128项边界不得靠驱逐未决凑绿。

实跑阶段及红绿只说明相应组件，113/129等执行次数不冒充44族整体关闭。Root真实SDK/银行与当前候选native仍按T6及后续候选单元原门，不因本修订重复旧M38 P01。


121后续分支：B118-032/T5生命周期须补全义务关闭且原事实结算/continuation终结后reset可完成的正控，与现有有义务时拒绝reset负控成对；当前只签T2负控/存储解除pin，运行装配正控NOT_RUN。B118-016 receiver容量准入仍T3/T5必要项，无push发送opt-out不能绕开接收容量。

121结果：121限定收官：119 T2真实Root接纳/同键保留/回执导出恢复及S透明能力已完成源码与组件门。Runtime最终fresh 324项、Solution最终fresh 69项，均0失败/0错误/0跳过、actual exit 0；受控install仅写N私仓，5202文件中15条变化（3个JAR及12个元数据）。R 51bab83f353f9bef5328d82b925c2afd49c18760、S e1ce9db033b884b9878144f00405bb30124354fc，W仅限定文档/补丁证据。没有新候选/装配激活/native/远端push；117两个FAIL-OPEN及三场actual1、正式85 PASS / 2 FAIL / 6 NOT_RUN / 1 SKIP和AGT-020 WAITING_SOURCE不变。 新存储14/Root17及S新增真实SQLite分支等子断言通过；44个合同族不整族转签，B118-016接收容量、真实HTTP/ACK/worker/装配及native部分仍NOT_RUN。唯一下一步：按已批准119 T3实现配置绑定、真实ACK源资格与持久工作（包括receiver容量准入依赖）；T4–T6及T5生命周期正控仍NOT_RUN。本独立T2单元收官后停止，不自行启动T3、不新Agent/worktree、不推远端。 详[121报告](Jiuwen-Java高码-P02持久push-T2Root接纳组件报告-1103.md)。


## 122 T3-A子断言（来源模块通过，完整族未签）

新增ConfirmedPushSourceTest，用真实自有AOF Redis和原SDK processor写终态，原verifyAndAcknowledge生成ACK；断言COMPLETED/FAILED正控及OPEN/SEALED/其余终态、历史head/代次/身份/摘要/marker/Task丢失/UTF-8与重复字段、原始读故障和两次读中变化。fixture只故障/计数/读原件，独立dump及TTL/命令计数核新能力不写SDK/journal/租约，不用fixture制造最终态或先行拒绝。

Confirmation拷贝与非公开构造边界明确；其存在不等于配置绑定、投递READY或HTTP许可。沿B118-008/010/013/014的来源子断言展开；44族编号与完整族NOT_RUN不变。缓存命中但实际原Redis缺失须无确认，真实源变化不能返回旧快照。

122执行结果：122 T3-A限定收官：只读真实ACK源资格模块已完成源码/组件门，最终同源fresh 306项、0失败/0错误/0跳过、actual exit0；833源/5202私仓文件首尾稳定，67观测进程离场。R bb9ed7e198bbacbc24eaeb96e7568378ef75b5e6（5文件），S e1ce9db0/Core ac367478未改；不install/候选/默认装配/native/push。完整T3配置绑定、ACK源发现、工作/sender和receiver容量仍NOT_RUN，原四步未勾选；117两个FAIL-OPEN、三场actual1及正式85/2/6/1、AGT-020 WAITING_SOURCE不变。 原SDK history read/get/ACK正文未改，typed-current重复字段负控已修；DUMP排列的oracle缺陷与真实产品缺口分别留证，Confirmation不当配置或metric_fact证明。唯一下一步：按119 T3继续配置reservation/真实输入绑定与receiver容量前置准入，再衔接有界源发现、持久工作及非阻塞sender；不重做已闭T1/T2/T3-A，不新Agent/worktree/push。本独立模块收官后停止。


## 123 T3-B存储子断言（限定收官）

沿B118-003/005/014/016/017以真实自有AOF Redis覆盖合法reserve/bind/read、同ID稳定时间/不可变配置、跨input/generation隔离、两客户端并发同realm配额、sender/receiver共享、hosted scoped task copy而共享realm、两阶段各停点/未知响应的已写与未写分支、仅单端copy不可读成已绑定、坏schema/type/UTF8/复制摘要、跨域/旧epoch/错role/配置冲突、quota profile不符、期限回收与intent永久占位/重启保留。夹具只注故障/计数/读原件，存储测试不拿伪body guard证明业务已保护。

五分钟到期边界可对已创建自有ticket注入过期时刻（created/expiry同时平移、保持合法间隔），这只是期限故障注入，不冒称真实等待五分钟或生产时钟可变。禁止为测试加更短生产TTL开关。完整44族及原T3四步不因此关闭。

123 兼容性处置（新发现）：实际自有旧版Redis在Lua TIME后写入报非确定性错误，首轮23项6失败/16错误保留。沿用原Redis TIME及单键原子时间判据，不退回本机时钟；所有本组件写脚本须先成功启用effects replication，不支持时写前REFUSED。能力始于Redis 3.2，测试使用私有Windows移植版（具体版本见下）执行，并对原3.0.504实进程验证零写拒绝。二进制来源/SHA另存本轮原件；不升级或验证现役Redis、不宣称Windows移植版等同部署候选。T5 ready还必须核实际Redis能力、保留及持久化profile，旧部署为明确未满足前置条件；当前只签存储组件。依据：https://redis.io/docs/latest/develop/programmability/eval-intro/ 。

123收官回写：123 T3-B限定收官：持久配置及realm容量存储源码/组件通过，最终同源fresh五类211项、0失败/0错误/0跳过、Maven actual0（156.609535秒）；836源/5202私仓文件稳定，169观测进程离场。R 118c7d4e5d6d3ae6da9ba29e1a2126440e088b62（5文件：3个生产件、2个测试件）；S e1ce9db0/Core ac367478不变。无install/默认装配/现役Redis升级/新候选/native/push。旧Redis写前REFUSED，实际部署能力仍待T5核验；SDK真实入口/receiver前置准入尚未接，原T3四步骤不勾选。117两个FAIL-OPEN/三场actual1、正式85 PASS / 2 FAIL / 6 NOT_RUN / 1 SKIP、AGT-020 WAITING_SOURCE不变。 唯一下一步：按119 T3接入真实SDK入口及新输入/continuation的配置准入、receiver容量与实际setInfo/client合同；先核真实输入能力，存储DTO不得当body许可。后续再衔接ACK源发现、持久工作和非阻塞sender；不重做已闭T1/T2/T3-A/T3-B，不新Agent/worktree/push。 详[123报告](Jiuwen-Java高码-P02持久push-T3B配置容量组件报告-1103.md)。

123私有移植测试版本：

5.0.14.1

## 124 T3-C真实入口配置准入（限定收官）
沿119 T3先闭独立入口模块：DurablePushIngress原ServerCallContext私有Scope跨线程，核原Message/config后消费；真实InputBinding registration及callback continuation CAS产生代次，配置/receiver两端绑定并在beforeHandler再读确认。无原入口/跨域/错消息/未知持久结果不得进body，不改原Core/SDK执行许可。receiver在Root opt-out时仍需独立容量；ReceiverBinding新增senderOptOut，由私有RECEIVER_OPTOUT票据目的固定，绝不把missing sender当opt-out。普通Receiver仍false，旧三参数构造保留；原未激活私有格式的旧epoch不迁移、不借新值补历史。新模式仍只显式组件调用，实际部署Redis能力T5另核。
本单元范围及真实源/七要素/资源/可失败判据见P02执行记录124和tmp/test/p02-push-ingress-124-1103/progress.md。完整T3四步不勾选；SDK迟到setInfo兼容投影及真实客户端callbackFor适配下一独立适配单元继续，不把本入口通过签成完整新模式。无worker/HTTP/装配/native/正式转签。测试覆盖真实SDK跨线程、新/既有输入、独立接收配额、持久未知/腐坏/身份错配及原callback执行来源；最终同源fresh按直接影响范围展开。收官后停止。

124收官回写：124 T3-C限定收官：真实SDK私有入口/真实输入绑定/receiver容量及continuation配置继承完成源码/组件门；最终同源fresh 11类408项、0失败/0错误/0跳过、actual0，203.130788秒。838源码输入/5202私仓文件稳定，127观测进程离场；R 6cf8007406b781b77f29979e2f52ec4acdf452ce（8生产件+3测试件），S e1ce9db0/Core ac367478未改。无install/默认装配/现役服务升级/新候选/native/push；SDK setInfo兼容与client受控callback分支、发现/Work/sender及完整T3仍NOT_RUN。117两个FAIL-OPEN/三场actual1及正式85 PASS / 2 FAIL / 6 NOT_RUN / 1 SKIP、AGT-020 WAITING_SOURCE不变。 唯一下一步：按119 T3完成SDK PushNotificationConfigStore兼容适配及A2ARemoteAgentClient受控callbackFor分支，明确迟到setInfo/多输入投影与冲突拒绝；随后衔接ACK源发现、持久Work及非阻塞sender。复用已闭子门，不新Agent/worktree/push。 详[124报告](Jiuwen-Java高码-P02持久push-T3C入口准入组件报告-1103.md)。

## 125 T3-D SDK兼容投影与受控客户端（限定收官）
实版SDK字节码显示既有Task流式分支可在RequestContext/agent之前setInfo（原件在tmp/test/p02-push-sdk-adapter-125-1103）。新适配器的setInfo只能校验受控模板及已有绑定投影，绝不创建/覆盖：MISSING仅给SDK返回无凭据模板，不发布记录，不授body；公开onCreate先要求已有匹配投影，避免HTTP假成功。损坏/IO不得当missing。实际原注册/receiver双端绑定后，由私有Ingress发布task/configVersion到首个明确ConfigBinding的不可变投影，同版本异peer冲突；跨generation同peer可复用，但不能据此推当前输入/发送许可。
投影manifest及描述符在现有task配置hash内，单键原子创建，同版本只读回；每Task最多32版本，以有界SDK无分页protocol map及兼容列表为由，禁止无限HGETALL。读取逐条复核原ConfigBinding及manifest，冷实例可读、不修复坏旧copy；分页按version排序并绑定固定domain/task、有限页及checksum，游标不是授权/快照或drain证明。支持实版1.0（默认null解析1.0），其它协议拒绝，不承诺旧版适配；delete明确不支持，不能删除bound义务。
原A2ARemoteAgentClient新增显式ControlledPushPeers分支，实际prepareCall使用callbackFor(remoteAgent)固定URL/config.id，拒未登记peer并忽略公有callback metadata；旧构造/旧分支保留。默认装配不变，不启worker、不install/native，原T3四步不勾。七要素/源/允许文件/准出见执行记录125及本轮ledger；本SDK适配独立单元完成后停止，后续有界ACK发现/持久工作/sender仍未实现。

125问题处置补充：实际SDK列表pageToken及配置id可为空字符串，分别按无游标和未指定版本处理；多版本不得默认选择。合法并发新增其它版本不应否定原投影，双读须保留原字段/字节而容许单调新增。公开配置操作用SDK公开onGetTask存在性读取，不误用只准继续发送的validateRequestedTask去拒终态。客户端实际wire输出空token默认值，原Parser明确将blank归absence；无非空凭据及公有hint不泄露判据保留。新模式privateScope在任何写/SDK history前拒params及Message metadata中的已识别runtime.a2a.callbackToken，防旧公有凭据提示进入历史；不改旧模式，不声称过滤任意业务文本中的秘密。SDK兼容版本列表不得作为旧HttpPushNotificationSender的当前投递配置，T5仍要求新sender闭包。

125收官回写：125 T3-D限定收官：SDK只读兼容投影/公开配置边界及客户端受控callback完成源码/组件门；最终同源fresh 20类515项、0失败/0错误/0跳过、actual0，246.519841秒。842源码输入/5202依赖稳定，193观测进程离场；R 75640ff8a613d4e2a7162c207bea5f65e2890967（7生产件+4测试件），S e1ce9db0/Core ac367478未改。无install/默认装配/新候选/native/push；有界ACK发现、Work/sender及完整T3仍NOT_RUN。117两个FAIL-OPEN/三场actual1和正式85 PASS / 2 FAIL / 6 NOT_RUN / 1 SKIP、AGT-020 WAITING_SOURCE不变。 唯一下一步：按119 T3实现PushSourceDiscovery，只读有界发现新epoch已ACK且有精确配置绑定的真实来源，再衔接持久Work/lease/fence及非阻塞sender；复用已闭子门，不新Agent/worktree/push。 详[125报告](Jiuwen-Java高码-P02持久push-T3D兼容与客户端组件报告-1103.md)。

## 126 T3-E ACK源有界发现（限定收官）
七要素：问题126/117持久push缺口；责任层Runtime框架适配；R起点75640ff8、S e1ce9db0/Core ac367478只读、实际私仓N/repository；目标为真实当前ACK且精确新epoch配置才可出候选，错误/IO不能假空成功；直接回归新PushSourceDiscoveryTest、ConfirmedPushSourceTest、PushConfigBindingTest、TerminalDeliveryRecoveryDiscoveryTest、TerminalDeliveryCommitVerifierTest及Journal合同；最终同源fresh仅该直接合同，原生与完整T3后续；本发现模块收官后停止。
允许仅R新增push/PushSourceDiscovery.java及对应测试；W方案/用例/进展/报告/移交与精选证据。无新Agent/worktree/install/默认装配/HTTP/远端push；N/p126独占输出，N/repository沿用已核私仓。旧恢复扫描跳过ACK规则不改。
接口落实：page(Optional<SourceCursor>,budget)每次最多一次SCAN，budget为1..32，服务器页最多256键；超限拒绝而不截断，有限pending排空后继续SCAN，重复页合法。游标为不可伪造且实例绑定的内存位置，重启从空游标重新扫，不证明快照/drain或送达。ACK指针仅作候选定位，真实ConfirmedPushSource与精确input ConfigBinding及registry重新验证后才产Candidate；兼容SDK投影绝不作当前输入。扫描/读取不可用显式UNAVAILABLE并保留可重放位置，损坏明确分类，不当缺源。配置读后再次核源及同一配置，仍是有限多次观察非跨键事务，不授body/HTTP许可。大页/历史/外域/错epoch不会无限回扫。
用例先行：真实SDK处理器提交并原verifier ACK+实际Redis双端ConfigBinding正控；OPEN/SEALED/非投递终态、缺源/坏源/历史头、缺配置/旧epoch/其它owner及realm、配置读取期间头移动、scan/源/config故障；重复空页及非零游标、countHint超预算页buffer、实例游标隔离、不可用重试不丢键、冷实例重扫、只读原件/命令计数，零全量scan/写/HTTP。B118-008/010/011/012/013/014/015仅发现子断言，不整族转PASS。

126收官回写：126 T3-E限定收官：只读ACK源有界发现完成源码/组件门；最终同源fresh六类189项、0失败/0错误/0跳过、actual0，198.687439秒。844源码输入/5202依赖稳定，156观测进程离场；R e7320007b0089397e4113fc4cb041603749f14b8（1生产件+1测试件），S e1ce9db0/Core ac367478未改。无install/默认装配/HTTP/新候选/native/push；Work/lease/fence/sender及完整T3仍NOT_RUN。117两个FAIL-OPEN/三场actual1和正式85 PASS / 2 FAIL / 6 NOT_RUN / 1 SKIP、AGT-020 WAITING_SOURCE不变。 唯一下一步：按119 T3实现PushWorkJournal/RedisPushWorkJournal：消费真实Confirmation与精确ConfigBinding冻结同字节工作，落持久attempt/nextAt及Redis时间lease/fence CAS；之后接非阻塞sender。复用已闭子门，不新Agent/worktree/push。详[126报告](Jiuwen-Java高码-P02持久push-T3E有界源发现组件报告-1103.md)。

## 127 T3-F持久Work/lease/fence（限定收官）
七要素：127/117可靠push缺口；Runtime框架适配；R e7320007/S e1ce9db0/Core ac367478，W399794d，实际私仓N/repository；判据为真实当前ACK及精确绑定才冻结，重复原字节/原时间不变，单胜lease+过期fence不得写回，未知先原件读回；回归新PushWorkJournalTest与Protocol/Source/Discovery/Config/Journal/Verifier直接合同；最终同源fresh仅本单元相关集合，完整HTTP/native后续；Work独立模块完成即停。
允许R新增PushWorkJournal.java、RedisPushWorkJournal.java、相邻PushWorkJournalTest.java及PushProtocol的Lease/Attempt类型；W本轮方案/用例/进展/报告/索引/交接/精选证据。S/Core只读，N/p127为新独占输出，N/repository为既有本线私仓；无新Agent/worktree/install/默认装配/sender/HTTP/native/push，不动原AGENTS修改。
Ruling：以完整域hash+deliveryId的一工作一Redis hash替代建议的task-route聚合hash，因为既定read(WorkId)无task坐标，避免建立第二索引；真实ConfigBinding每input固定唯一peer，冻结必须重新核原源及双端绑定，继续占同一realm票据，不造另一全局计数/不宣称额外原子配额。错误代价为更多独立键；有限SCAN仍可发现，未决/HOLD/EXPIRED无TTL/驱逐，不自动释放票据。
Ruling：增加只读inspect(WorkId)进度视图，以表达无法生成合法FrozenWork的超限HOLD。read仅返回冻结DTO，超限HOLD没有FrozenWork时MISSING不表示键不存在；inspect和duePage保留独立HOLD诊断。合法payload<=128KiB、完整私有record<=192KiB；不得截断或造成功payload。代价是新增只读API，不能授body/HTTP许可。
profile：交付期限显式Duration(正且<=1小时)、maxAttempts显式1..8，lease正且<=30秒；退避基准1秒/封顶60秒，以已领取次数指数下限+有界确定抖动/建议delay计算。attempts是持久领取次数（含领取后崩溃），不冒HTTP次数。Redis TIME决定created/deadline/leaseUntil/nextAt；写前启用既有effects replication能力，旧Redis拒绝而不降本地钟。work存profile/record/checksum三字段，严格schema/UTF8/重复键/类型/精确整数/摘要/身份/状态不变式；SHA1用于损坏检测非admin认证。
冻结重新核Confirmation当前原Task及ConfigBinding/registry，首写固定payload/ID/时间，未知仅读回；claim只在due及过期lease后单键raw CAS，version/fence/attempt单调，源丢失/变更HOLD，IO拒绝领取不清工作；失效owner不得complete/recordAttempt，完成必须对应原FrozenWork且实际VerifiedReceipt再认证，不能由DTO自证Root业务结算。交付是Root传输接纳非业务完成。recordAttempt持久RETRY_WAIT/HOLD/EXPIRED，deadline/预算耗尽终止新领取但保留义务。duePage至多一次SCAN、budget1..32/server最多256，游标实例绑定，IO可重放，完成仅位置非drain。
先行用例：真实SDK processor与原ACK+真实双端绑定冻结；重复/未知两分支/跨实例竞争/重启AOF；丢源/坏源/改代次/配置变化/旧epoch；lease竞争/过期接管/迟到结果拒绝；实际MAC回执正负控；持久nextAt/预算/deadline；超限HOLD和原票据；损坏字段/类型/重复键/checksum/TTL/额外字段；有限页/重复/空游标/IO重放/hosted隔离/零SDK写。覆盖B118相关子断言，不整族转PASS，不重跑业务body。

127施工补充：私有记录补claimedAtMillis，Redis领取时写入、结果转移时清零；独立检查租约1..30000毫秒及claim发生于created至deadline内。单字段增加leaseUntil且重算checksum的负控先红（实际1）后修；不改原wire整数规则，私有记录显式允许零/空初态，拒bool/小数/数值字符串/重复键。

127收官回写：127 T3-F限定收官：持久Work及Redis时间lease/fence完成源码/组件门；最终同源fresh八类358项、0失败/0错误/0跳过、actual0，202.470514秒。847源码输入/5202依赖稳定，262观测进程离场；R a1933d6d4fe95a995755d789ceae791bb09282b1（3生产件+1测试件），S e1ce9db0/Core ac367478未改。无install/默认装配/sender/HTTP/新候选/native/push；非阻塞sender及完整T3–T6仍NOT_RUN。117两个FAIL-OPEN/三场actual1和正式85 PASS / 2 FAIL / 6 NOT_RUN / 1 SKIP、AGT-020 WAITING_SOURCE不变。 唯一下一步：按119 T3接入非阻塞DurablePushNotificationSender及受控的发现到freeze调度，验证实际SDK sender返回后ACK可继续产生；SDK线程不等ACK、不HTTP。之后再进入T4真实交付。复用已闭子门，不新Agent/worktree/push。详[127报告](Jiuwen-Java高码-P02持久push-T3F持久工作与租约组件报告-1103.md)。

## 128 T3-G非阻塞sender/发现冻结调度（限定收官）
七要素：128/117持久push缺口；Runtime适配；R a1933d6d、W5b5f315，S e1ce9db0/Core ac367478只读，N/repository实际私仓；可失败判据为SDK线程无Redis/ACK等待/HTTP，真实SDK显式push inline时sender返回后原processed/ACK继续，默认/自有异步另核ACK可先完成且不依赖hint；独立单线程将真实ACK及精确配置冻结且错误不伪成功；直接回归新DurablePushNotificationSenderTest及119原T3固定选择器展开；稳定后一次最终同源fresh，原生/HTTP准出后续；本sender/发现冻结单元收官后停止，不开T4。
允许R新增push/DurablePushNotificationSender.java、DurablePushFreezeLoop.java及相邻DurablePushNotificationSenderTest.java；另允许既有TerminalDeliveryEventQueueTest.java修正真实Redis可见性与post-write计数的观察同步并增加确定性回归，生产原ACK不改。W方案/用例/计划/报告/索引/双移交及精选证据。无新Agent/worktree/install/默认装配/真实交付worker/新候选/native/push；N/p128独占输出，N/repository沿用私仓，用户AGENTS不暂存。
接口：DurablePushNotificationSender实现实版PushNotificationSender，只筛terminal Task后调用本loop的无I/OrequestWake，不接任意可阻塞Runnable，不保Task/metadata/凭据或按task找最近输入。DurablePushFreezeLoop显式Settings(enabled,budget,intervalMillis,shutdownWaitMillis)，构造不读库/不启线程；runOnce有限一页，start显式单一受控daemon线程，周期扫描不依赖hint；wake只有合并bit，无无界queue/common pool/每工作线程。关闭先拒新signal/扫描/冻结，再等已接纳I/O，超时STOPPING可reclose，不关闭借用Redis或中断借用runOnce线程，T5资源guard/ordinary-hosted总装配另门。
Ruling：SDK hint仅优化时延，不是CANDIDATE/READY持久证据；丢hint及冷实例由本域原ACK及精确配置周期重扫弥合。代价是最高一个扫描周期的空闲发现时延，不能据signal数报工作/业务/交付数。wake可提早tick但最小50毫秒节流，周期50..60000毫秒，budget1..32、close10..5000毫秒。
Ruling：freeze未知/拒绝/冲突记录逐项非成功并推进有限页，在下一完整扫描轮重读真实源重试，不让单坏项永久堵住其它任务；scan本身UNAVAILABLE保留scanner返回的可重放位置。代价是失败项等待下一轮且依赖既定源/配置保留profile；不证drain/原子快照/任意exactly-once。
先行用例：真实SDK strict公开query/stream、handler inline/异步真实输入+配置，显式push inline时sender阶段SEALED/原Task已持久但ACK尚后，返回后ACK及freeze，SPI body计数不当资金/Core证据；堵freeze/Redis时sender独立线程仍返回且零I/O/HTTP；真正terminal持久失败SEALED→原recovery noop→ACK→新发现冻结，不重入handler；ACK无work的AOF停启+新loop无hint恢复；重复/空/坏页及跨任务公平、未知freeze后下一轮读回、实际hosted隔离、周期/唤醒合并/并发BUSY、STOPPING超时与reclose/借用线程不被interrupt。HTTP trap仅负控零请求及其独立正对照，不作T4成功回执。
最终必要门：119 T3中PushConfigBindingTest/PushSourceDiscoveryTest/PushWorkJournalTest/DurablePushInputTest及全部TerminalDelivery*、SdkTerminalFencedTaskStoreTest、ConditionalTaskStore*、A2ATaskContinuationTest、A2ARemoteAgentClient*，另本新族、ConfirmedPushSourceTest及SDK config adapter合同。理由是本轮跨接真实SDK sender/processed/恢复与此前独立存储子门，执行既定T3组合组件门；不扩大为全平台/S/Core/银行native。原T1协议未变可核同源复用127，正式44族/94账本不因组件绿自动签收。

128测试中跟踪：首轮T3 Full 767项0F/1E/0skip、actual1，旧Work测试@BeforeEach自有Redis启动10秒门超时，实际该项746.115秒，进程创建至首日志约745秒；未到达Work断言，具体环境原因未知。保留原Full，生产/夹具超时不改；新建同源fresh-recheck按完整33类必要门重验，不拼旧Full与目标绿。

128问题处理及追踪：第二完整Full 767项2F/0E/0skip、actual1保留。安装SDK四参构造默认异步派发，不能由dispatch先于processed推断sender body先于ACK；显式inline四组合保留SEALED断言，另两项对默认/自有executor注入sender延迟，核实际ACK先完成、无hint发现冻结后sender仍只hint。旧EventQueue计数在真实Redis写入返回后才加1，读Task不能充当post-write计数屏障；确定性RED后改为同时等待实际终态和两个计数1，未删单次写入断言。直接两类55项全绿。新最终完整fresh-verified涵盖全部33选择器，之前Full不拼绿。
128取证修正：旧observer把PID复用后的WPS后代误归本轮，旧记录保留，单列second-full-ownership-reconciliation.json；新运行仅stage命令及预期工具匹配才计owned，核PID和birth，不操作外部进程。唯一下一步仍以本单元完成后停止为界。

128收官回写：128 T3-G限定收官：非阻塞SDK sender及ACK发现到freeze调度完成源码/组件门；119 T3组合最终同源fresh 33类770项、0失败/0错误/0跳过、actual0，479.497248秒。850源码输入/5202依赖稳定，244已证自有进程身份离场，另208个归属未证或外部观察项；R c27455cb2b54160274049a3a20ddb3c5cde46ff6（2新生产件+1新测试件+1既有测试修正），S e1ce9db0/Core ac367478未改。T3四个源码/组件步骤完成，未默认装配/完整自动恢复ready；无install/真实交付worker/新候选/native/push，T4–T6仍NOT_RUN。117两个FAIL-OPEN/三场actual1及正式85 PASS / 2 FAIL / 6 NOT_RUN / 1 SKIP、AGT-020 WAITING_SOURCE不变。 唯一下一步：按119 T4实现DurablePushHttpClient/DurablePushDeliveryWorker及回调controller显式新协议分支，验证真实503恢复、丢回执及同ID同字节重投；T5装配/生命周期及T6银行native仍另门。复用已闭子门，不新Agent/worktree/push。详[128报告](Jiuwen-Java高码-P02持久push-T3G非阻塞sender与冻结调度组件报告-1103.md)。

## 129 T4真实HTTP投递与接纳回执（源码/HTTP组件限定收官）
七要素：129/117持久push交付缺口；Runtime适配层；W48ae7a9、Rc27455cb，Se1ce9db0/Coreac367478只读，N=D:/GitHub/closures/r37-p02-sdk-durability-1102及N/repository私仓，已安装Runtime仍121；可失败判据为真实503/断回执后worker持久退避并同ID同字节自动重投，仅原Root真实APPLIED及匹配签名Receipt可DELIVERED，源/配置前置变化零HTTP，错回执/协议冲突HOLD；直接回归DurablePushHttpDeliveryTest和119 T4四旧族，必要相关T1/T2/T3实际消费者回归，稳定后最终同源fresh；原生及完整ready仍T5–T6，本轮不签；完整T4独立单元收官停止，不开T5。
允许R新增push/DurablePushHttpClient、DurablePushDeliveryWorker及控制器显式新协议适配，最小必要接口扩展须先记录；新增DurablePushHttpDeliveryTest并按真实边界增加相关合同。W更新方案/用例/计划/索引/报告/双移交/精选证据。S/Core只读，无新Agent/worktree/install/默认装配/新候选/native/push/清理/现役服务操作；N/p129独占输出与自有测试Redis/回环HTTP，不借默认M2或外部仓。
复用边界：128默认关闭及源/配置/freeze子门，T2 Root真实接纳/回执机制；修改实际依赖者按影响重验，不拼旧Full。保留117两FAIL-OPEN/三场actual1、94正式账本及AGT020 WAITING_SOURCE；所有历史Full失败原样保留。用户AGENTS.md及他人.cursor规则未提交修改不动。
Pre-flight：T3 Work提供Lease及持久attempt/nextAt/fence，worker消费必须在HTTP紧前重读源、精确ConfigBinding及实际lease；T2服务提供ReadResult<Receipt>，controller只认证/选已绑定部署路由/映射状态，不替Root生成APPLIED；T1签名/字节算法保持，若错误类型精化涉及T1则增加T1必要门。真实HTTP故障夹具只切可用/断响应/计数，不重发、不替生产HOLD/重试。

129接口裁决：新增PushWorkJournal.validateForSend(Lease,Duration minimumWindow)为只读实际源/配置/租约紧前复核；旧claim不能证明签名/凭据查找后仍有效。Redis实现用真实TIME和当前版本/fence/owner、原配置及源字节再核，返回不授body/重放许可；HTTP结束后再核，不把跨网络读回当原子。最小窗口覆盖HTTP总期限和5秒清理余量；不足零HTTP，原lease只待持久attempt或过期，不提前解锁在途请求。代价为额外只读Redis开销。
129接口裁决：Controller新receiveCallback(byte[],request)保留原始HTTP字节；既有handleCallback(String,request)仅保留旧直接调用兼容，HTTP注解迁至bytes入口。显式DurablePushCallbackRoutes按可信普通/hosted路由绑定实际Root服务及验证器，并与实际selected handler身份一致；三参默认构造无新profile。已有部署profile的新模式拒缺proof，未启profile收到新协议标记返回501，不将新请求误入旧去重表。T5负责实际Bean/属性与资源guard，不在此默认启用。
129测试准出：真实HTTP桥只原样转发到Spring MockMvc映射/生产controller，可注503、断响应、延迟/限速响应和记录字节；真实Root coordinator、原SDK终态/ACK、实际Redis工作和回执库。Root/SPI调用计数只组件证据，不造银行资金/Core原件，相关正式验收仍T6 NOT_RUN。先测首个503→自动tick重投正控及错回执负控，再实现API，不人为破坏旧生产制造RED。

129实现纠偏：首个行为运行12项中2正控FAIL，真实HTTP到controller被旧capability gate的HttpPushNotificationSender类型限制挡成501。显式新profile本身才是新分支准入，不能借旧sender实例宣告新ready；移除新分支对旧capability gate的依赖，旧分支原gate不变，T5完整启动核验仍必须先于发布新Endpoint。

129实际库行为RED：OkHttp 4即使retryOnConnectionFailure=false，503+Retry-After:0仍在一次send内暗重发，真实HTTP计数2而工作attempt1。新增确定性用例捕获；网络拦截层先检查原响应头8KiB上限，再将503的库内Retry-After固定为既定1秒下限以阻止隐式follow-up，503实际状态/负载不改；429保持原值由worker解析。只有持久journal驱动下一次请求，原Retry-After不作签收证据。代价为503立即重投意图被既定退避profile约束，不新增重试器。
测试夹具修正：首个Root成功运行11/12，剩余失败为误将所有Redis键（含应变更的Work/Root）当SDK源不变；改为精确核原Task和原terminal journal两份原件，仍独立核Root proof/Receipt及Work进度，不删源码只读断言。

129三项边界负控：正确hosted常量后，普通proof可在同Root hosted别名被200接纳（correct-route-red），因此认证后须再核实际requestURI等于受控Peer rawPath，公有query拒绝、selected handler与Root服务身份相同。传输入口改为HttpServletRequest有限readNBytes，新增模式128KiB体/8KiB头写前拒绝，旧直接String入口与默认模式保持；不等byte[]全读再判断。过期/版本错误在MAC验证之后区分410，错MAC始终403；这是T1错误类型精化，不改wire字段/MAC算法，T1必须重验。

129签收边界：51项已闭HTTP/SDK/Root存储组件子断言；原T4第一步中的真实银行body、资金及Core原件当前没有，本轮不伪造/不转签。保留该完整步骤未勾选、明确NOT_RUN；T4其它已实际执行的源码/组件步骤可按原件勾选。本轮不启新候选/native，后续T5装配与T6完整冻结银行链路仍需提供同候选真实原件，原准出没有删除或改弱。129停止点是完整HTTP投递组件，不宣称完整T4业务/正式验收结束。

129真实407负控：12分支中仅407被库转换为IOException，worker误按NETWORK退避。已在网络层保留实际已见407的永久认证拒绝语义，关闭响应后返回受控407结果并HOLD/AUTH；不靠异常消息正则判业务，不丢Root/SDK原件。408实测无隐藏重发。

129限定收官回写：129 T4源码/HTTP组件限定收官：有界HTTP客户端、持久worker及受控普通/hosted回调分支完成；最终同源fresh 18类496项，0失败/0错误/0跳过，actual0，372.330092秒。855源/5202依赖稳定；Rdc135e1ef7109d555765c0540d34924da1dc8592（8生产件、2测试件），S e1ce9db0/Core ac367478不变。T4第2–4步仅源码/组件勾选，第1步真实银行body/资金/Core原件缺失，继续未勾选/NOT_RUN。无install/默认装配/新候选/native/push。117两个FAIL-OPEN/三场actual1、正式85 PASS / 2 FAIL / 6 NOT_RUN / 1 SKIP和AGT-020 WAITING_SOURCE不变。 唯一下一步：按119 T5实现DurablePushRuntime/A2AProperties显式默认关闭装配、ordinary/hosted ready及父级资源关闭guard；T6完整候选另须真实银行body/资金/Core原件，原T4该项NOT_RUN保留。不新Agent/worktree/push。详[129报告](Jiuwen-Java高码-P02持久push-T4HTTP投递与接纳回执组件报告-1103.md)。

## 130 T5-A持久push生命周期核心（源码/组件限定收官）
七要素：130/117自动恢复与关闭缺口；Runtime适配层；Wb64b18b、Rdc135e1，S e1ce9db0/Core ac367478只读，N=D:/GitHub/closures/r37-p02-sdk-durability-1102，私仓N/repository，已安装Runtime仍121；可失败判据为显式NEW/RUNNING/STOPPING/CLOSED、原严格pipeline及实际存储/分页/guard/key/角色/保留能力检查后才ready，关闭先拒新准入/claim/scan、等待实际已发HTTP/Redis/SDK恢复后再释放guard，超时STOPPING/reclose；目标DurablePushRuntimeTest及直接源/Work/Ingress/Root/close guard消费者，稳定后最终同源fresh；完整ordinary/hosted自动装配/rollback及原生仍后续；本生命周期核心独立单元收官停止。
允许R新增push/DurablePushRuntime与其私有I/O生命周期门，必要只读pipeline保留/Root视图身份接口及Ingress准入门；新增DurablePushRuntimeTest。W方案/用例/计划/索引/报告/双移交与证据。现阶段不改A2AAutoConfiguration、HostedRuntimeAssembler/Coordinator、A2AProperties、S/Core或默认Bean，不install/新Agent/worktree/新候选/native/push/清理/现役操作。N/p130独占输出及测试Redis/回环HTTP。
Pre-flight：T1–T4组件没有统一关闭者；需要真实strict SDK恢复器、source/freeze、HTTP worker及Root恢复共同受父级SDK/Redis guard约束，不能仅关新HTTPclient就称CLOSED。130先完整显式生命周期Bundle，下一单元131消费其prepare store/ingress/sender/endpoint接线ordinary/hosted与配置发布；T5四步骤本轮不整步勾选，也不提前签完整ready。
裁决：只跟踪实际I/O与已接纳任务，不无限等待已arm但未consume的私有scope；stop后其consume/bind/beforeHandler必须在I/O和body前拒绝，保留已持久配置票据。自有已发HTTP可在STOPPING内结束并持久裁决，borrowed资源/父级guard未全部释放不得报CLOSED。完整SDK业务线程与共享生命周期的组合门仍131，不把本组件绿扩大为默认部署能力。
复用：129 HTTP协议/真实Root/源/Work组件，但凡新增直接消费者按影响复验。117两FAIL-OPEN/三actual1及94正式账本/AGT020不转签；T4真实银行body/资金/Core原件NOT_RUN，T6完整候选后补，不删门。用户AGENTS及.cursor规则修改不暂存。

130启动门RED：startup-gates-red 10项/2F，未绑定真实SDK owner仍能ready、接收角色缺Root虽拒启但停在NEW。已把真实owner/Root检查纳入同一启动任务与失败回滚边界；starting标志及任务登记在同一锁内，避免stop夹在两者之间留下永远starting（后者为静态审查修正，不冒称已捕获该竞态RED）。失败原异常保留，所有已注册guard仍需真实释放才CLOSED。

130扩展负控：20项19绿，wrongLocalAgent用同一Root视图绑定错agent未拒绝；已加localAgentId与实际Root域身份同核。startup-witness-red单项FAIL：Lua成功回执而独立探针见证缺失仍ready。现只对本轮create-only唯一probe做真实hash写读、临时字符串nonce、独立GET读回及条件删除/确认，TIME形态与30秒clock profile也核；探针仅自有键/60秒TTL，不接历史Task/Work，不用返回OK自证。真实服务能力验证与业务执行许可分离，未知即拒ready。

130实现错误追踪：runtime-core-green实为21项6F，后续24项目标有同源7F，均在新probe读回；当前RuntimeRedisClient.get(String)实际SPI返回Object，Jedis实现返回byte[]。nonce被错误直接与byte[]对象比较，现仅接受String/byte[]并按UTF-8精确核nonce，不弱化断言。组内方法名green只是目录名，原actual1不改；后续以真实退出和原件判结果。

130 scoped-quota-red单项FAIL：把scoped状态client也用于realm admission导致两个target各占1票、总容量1却双准入。改显式双client：状态/Task/Work按target scoped，realm admission由明确共享client提供；两个client均真实probe并分别注册close guard，不反射剥wrapper找全局client。兼容构造仅支持unscoped，已知Scoped要求显式realm引用。共享容量和独立关闭用真实ScopedRuntimeRedisClient/原Redis数据判，不由fixture先HOLD，完整Hosted装配与第二目标回滚仍131。

130动态ready负控初记（证据解释已由下一条纠正，不能单独作为行为RED）：26目标全绿后，额外child-loop-red验证必需SDK/source恢复loop致命退出，actual1。现ready同时核自有调度及必需子loop实际活性，下一调度/实际I/O门发现缺失即撤ready并STOPPING，拒新准入/领取，已接纳任务保留受控收尾许可。SDK/source独立快照可读，不把周期数/ready冒业务drain；这些快照非原子跨库证明。

130动态loop负控证据纠正：child-loop-red的actual1原因为故障同时击中freeze裸线程，Awaitility捕获其uncaught Error，不能据此声称已复现ready残留；原件不改。已将IO故障限定到真正SDK ScheduledThreadPoolExecutor自有恢复线程（只注故障，不替生产停机），使用改正夹具对旧编译Runtime单独复验，明确为历史类诊断，不作当前源码签收。新实现的动态ready修正在此前为静态发现；后续以原断言真正失败及当前同源fresh为准。

130限定收官回写：130 T5-A生命周期核心源码/组件限定收官：显式DurablePushRuntime、能力检查、准入/双client I/O门及SDK/Redis父guard完成；最终同源fresh 17类533项，529 PASS / 0失败 / 0错误 / 4 SKIP，Maven actual0、外层包装actual1（4项SKIP已核实），346.037104秒。857源/5202依赖稳定；Ree58b929cdcea66e9f82e39e96e034aef63c16fb（7生产件、1测试件），S e1ce9db0/Core ac367478不变。仅组件Bundle.ready，未签默认/ordinary/hosted完整部署ready；T5四步骤仍未勾，T4第1步银行body/资金/Core及T6/native仍NOT_RUN。未改A2AProperties/自动装配/默认Bean，未install/新候选/push。117两FAIL-OPEN/三actual1、正式85 PASS / 2 FAIL / 6 NOT_RUN / 1 SKIP及AGT-020 WAITING_SOURCE不变。 唯一下一步：按131继续119 T5-B：A2AProperties默认关闭配置、A2AAutoConfiguration/HostedRuntimeAssembler及生命周期发布接线；显式共享realm client与scoped状态client，验证真实普通/hosted组合ready、第二目标失败逆序回滚及opaque wrapper；之后T6完整候选/native补真实银行body/资金/Core原件。不新Agent/worktree/push。详[130报告](Jiuwen-Java高码-P02持久push-T5A生命周期核心组件报告-1103.md)。

## 131 T5-B ordinary/hosted自动装配（源码/组件限定收官）
七要素：问题131/117启动恢复和关闭；责任Runtime适配；W12cb67b/R ee58b929，S e1ce9db0/Core ac367478只读，N私仓repository和N/p131独占输出。可失败判据：默认关闭无新worker；显式启用后由真实最终store、真实SDK owner/Root、实际Redis/key/父guard完成后原生命周期发布ready；hosted第二目标失败全部未发布、逆序停本轮worker/handler且父共享资源未被过早释放；实际阻塞I/O超时STOPPING可reclose。目标新HostedDurablePushTest+原DurablePushRuntimeTest，直接普通/hosted装配、生命周期、回调/remote及close guard；稳定后一次同源fresh新快照，源/依赖/真实exit/XML/SKIP逐项留存。原生准出仍T6/独立候选，不借本组件绿签银行body/资金/Core。完成本装配单元后停止。
允许R配置、A2A/AgentService/HostedAutoConfiguration、hosted assembler/coordinator/catalog、默认生命周期及必要push deployment/routes与受控remote caller适配、新测试；W方案/用例/索引/报告/移交/证据。无新Agent/worktree/install/push/现役操作/清理，保留W AGENTS与终端规则未提交修改。
Pre-flight：130核心要求在SDK owner绑定前prepare最终store，接收角色Root绑定后启动；旧SDK recovery生命周期必须在新模式下退让（由Bundle持有同一恢复loop），否则重复owner。Ready由原InitPhaseExecutor beforeReady及HostedCoordinator publish承担，不由bean创建或测试自行markReady。
Ruling: 配置以durablePush.bindingsRef明确引用immutable DurablePushBindings部署Bean，含每目标真实ControlledPushPeers、KeyProvider引用及完整v1声明；角色/required/capacity/间隔/清理预算由A2AProperties显式新子树提供，roles按固定agent覆盖。避免把秘密值或重复身份表放YAML；实际pipeline与ControlledPushPeers身份必须一致，缺目标/Bean/透明能力拒启。代价是部署需提供一个受控bindings Bean；没有自动猜测/反射剥壳。
Ruling: 使用现有R/W工作树和私仓，无新Agent；最终单独作者自审，不冒独立评审。源码/组件与正式案继续分层。

新增16项首跑5F：controller真实Bean因仍选旧3参构造未注入routes，2F真实路由501；第二目标故障fixture重复注册同名Bindings，未运行回滚（非产品RED）；短保留负控误注册第二middleware，仅测歧义，已改同一Bean的受控ttl参数。另2F为探索性真实Root SDK调用缺S提供的生产InputTurnBoundaryFactory（DELIVERY_INPUT_PROFILE_MISMATCH，业务body未进入），属于依赖/证据缺口而非允许绕过的保护。R无S依赖，未用mock工厂/测试许可制造完成；131只在实际Ingress/Redis边界核无push Root的receiver容量/opt-out，真实Root SDK+银行body仍明确T6 NOT_RUN，原失败日志及编译测试源保留，不追认为PASS。

131限定收官回写：131 T5-B自动装配源码/组件限定收官：A2AProperties默认关闭、命名受控Bindings、ordinary/hosted prepare/start/ready/回调/关闭与第二目标回滚接线完成；22装配目标及2实际SDK网络绑定目标通过。最终同源fresh 39类699项=695 PASS/4 SKIP、0F/E，Maven actual0，405.170124秒，860源/5202私仓文件稳定；R fe9eb151ff68c8637191481ba775d30d8867c504（14生产件、2测试件），S e1ce9db0/Core ac367478不变。T5四步仅源码/组件勾选；T4第1步及T6真实S Root SDK/银行body/资金/Core、完整网络矩阵/候选/native仍NOT_RUN。117两FAIL-OPEN/三actual1、正式85 PASS/2 FAIL/6 NOT_RUN/1 SKIP和AGT-020 WAITING_SOURCE不变。 唯一下一步：132按119 T6接入真实银行网络验证driver：核实际R/S/Core与私仓闭包，真实S输入边界/透明caller能力及银行body/资金/Core原件；新矩阵503/Leaf与Root冷启/丢回执/双owner/AOF恢复。先核公开链及必要S适配，不用测试许可补成功；本轮不自动建候选/激活/native/worktree/Agent/push。详[131报告](Jiuwen-Java高码-P02持久push-T5B自动装配与回滚组件报告-1103.md)。

## 132 T6-A S透明caller与Root公开入口（源码/组件限定收官）
七要素：132/131真实S接入缺口；责任Solution透明适配与验证；W b4db72b、R fe9eb151、S e1ce9db0、Core ac367478，实际源/分支见start-heads；N/repository只读私仓及N/p132独占输出。可失败判据：真实S OTel decorator必须保持peer/catalog双向绑定、原业务绑定/观测上下文/共享SDK资源，不默退metadata；真实R Controller加S InputTurnBoundaryFactory及SQLite Outbox，【132初记，后文已作废：经原SDK严格Root公开入口只准原持久结算后返回】；现行按SDK接受和独立持久原行分层核验，缺工厂仍在body前拒绝。直接回归新caller HTTP及Root普通/hosted公开入口/无factory负控、既有S caller/session/透明store与相关R合同。稳定后最终S同源fresh，实际R依赖来源前后SHA绑定。无银行money/Core结论，完整银行网络/AOF/候选/native仍后续；本独立S接入单元收官停止，唯一随后T6银行driver。
允许S OtelRemoteAgentCallerDecorator及必要最小透明能力测试、新真实Root SDK组装测试；R/Core和W银行测试载体暂只读。W方案/用例/索引/报告/移交与精选证据。无Agent/worktree/install/私仓写/push/现役操作/候选/native/清理，不纳用户AGENTS/.cursor未提交修改。
Pre-flight: 131添加RemoteAgentCaller显式peer capability，S OTel decorator继承默认拒绝；缺bindCatalog同样阻断有效目录组合。Root SDK真实HTTP入口由R A2aJsonRpcController把S工厂置入内部ServerCallContext，131直接调SDK且无工厂只能拒绝；本轮验证该完整公开链，不用测试设置私有状态或mock业务许可补成功。
Ruling: 将132作为T6银行driver的独立前置适配单元先闭合；银行body/资金/Core与完整网络矩阵仍NOT_RUN，不把S组件调用/Outbox行当银行执行。代价是后续133仍须受控构建实际依赖并运行银行公开链。
Ruling: 复用现有N私仓只读依赖，迭代目标用131已核R classes +实际S全部生产源；正式S fresh使用create-only源码快照和实际POM，并在快照局部依赖覆盖目录装入131已绑定R模块真实classes/jar，仅限测试类路径，不改默认M2或N私仓。先核实际Maven依赖策略后记录精确做法，不能拿121旧Runtime签当前适配。

依赖裁决更新：为实际S POM消费131 Runtime，已在N/p132/repository真实复制原私仓5202文件（2499030386字节），C盘可用4056702976/D盘72344338432字节，全部构建temp放D盘；原N/repository仍只读首尾SHA稳定。不采用类路径临时覆盖冒正式依赖。create-only R源快照860文件，用实际POM -DskipTests install仅改自有复制仓15条（3JAR及元数据），73条点名Runtime类观测（去重51个类）与131已测class同SHA，R源码不变；actual0/142.729753秒，无新测试声明。迟后有限观察2个已证自有工具PID/birth已退出，不冒全时段进程史。没有默认M2写入/覆盖旧产物/新候选。
caller-binding-red 3项2F，实际S wrapper继承默认拒peer/catelog；两方法透明转发并保持tracer/carrier/bridge/stash，caller-binding-fixed 3项0F，实际R SDK/HTTP及parent span断言通过。不向未知delegate授予能力。

Root owner对齐后的target 4项2F：一个SQL立即查询空、稍后原SQLite确有1条；另一项夹具错写TURN_FINISHED，实际FrozenInputSettlement v1.1完成事件固定TURN_COMPLETED。核R RootInputInvocation说明是原SDK实际结果接受后的deferred settlement，不承诺同步在HTTP前完成。原131/119未要求此新时序，132初记“持久结算后返回”是过强自造判据，作废：改为SDK结果与5秒有界独立SQL原行分别核验，不修改生产时序/身份保护；缺factory仍要求body0/row0。此修改不推断银行资金/Core或原生、不中和任何原准出。
执行顺序错误：未先读完owner-fixed失败就提前启动17类fresh，solution-fresh-final实际116项3F/0E/0skip、actual1；保留为失败Full，不能拼旧target绿。3F为两个Root夹具时序/事件名及caller future.get完成早于whenComplete span导出的观察竞争；caller增加3秒有界读真实span导出，不改生产决定。源/依赖稳定，原件保留。测试源变更后必须整份17类fresh重跑，不拼旧Full。

132限定收官回写：132 T6-A S接入源码/组件限定收官：修复OTel caller对peer/catalog两项显式能力透传，保留本地trace及原SDK资源；真实R MVC/SDK加S工厂、透明store及SQLite原行完成普通/hosted组件正负控。目标3+4项通过；最终同源fresh 17类116项、0F/E/skip、Maven actual0，209.353444秒，S6422源/5202依赖稳定。S db428f31a8cced7d1b06efebe1e7a2dee68a8552（1生产件、2测试件）；R fe9eb151/Core ac367478未改。仅复制私仓中受控Runtime依赖install，原N仓不改；未install S/改银行载体/跑完整网络/新候选/native/push。T6四步仍未勾，T4银行body/资金/Core仍NOT_RUN；117两FAIL-OPEN/三actual1、正式85 PASS/2 FAIL/6 NOT_RUN/1 SKIP及AGT-020 WAITING_SOURCE不变。 唯一下一步：133继续119 T6银行网络driver：以R fe9eb151、S db428f31a8cced7d1b06efebe1e7a2dee68a8552、Core ac367478为核对起点，复用只读132依赖原件，在新的自有输出/复制私仓受控构建S包；只给BankJointRecoveryProcess加新模式受控装配和只读探针，验证真实银行body/资金/Core与503/Leaf冷启/Root冷启/丢回执/双owner/AOF完整矩阵。冻结候选/native另门，不新Agent/worktree，不覆盖132制品/依赖，不自动激活/push。详[132报告](Jiuwen-Java高码-P02持久push-T6A真实S透明链与RootSDK组件报告-1103.md)。


## 133 现场问题处理与跟踪（历史，以133限定收官为准）

银行真实公开SDK链出现503恢复后Root409：Leaf body一次、money CONSUMED、严格journal ACK与Work持久RETRY_WAIT已有原件；Root原批次缺sdkInput，不能判银行链通过。ROOT typed admission只登记journal而未保存与之同源的SDK坐标，SDK_ONLY已有该保护。修复只允许从已验证ServeInputIdentity加部署坐标生成闭schema不可变快照；与原快照不一致须在journal/body前拒绝，不能由public metadata、随机新身份或测试预填补成功。新增ROOT原身份正控及冲突快照负控，保留真实银行409失败，随后目标/相关R模块/final同源fresh和重新装入本轮独占私仓，再跑银行完整矩阵；正式案不转签。

133环境插入项由主人明确授权：安装Windows原生Memurai Developer4.1.2（Redis API7.2.5），固定D:/Tools/Redis/bin/redis-server.exe。MSI SHA/签名、Lua/TIME写入、SCAN、AOF冷启恢复均已验证，旧Redis服务及数据保持不变。此工具安装通过不等于银行/Runtime/原生验收通过；开发版连续运行10天需重启，不用于生产。


## 133 限定收官与保留事项

133 T6-B Root身份绑定源码/组件限定收官，银行矩阵未通过：R d81769eef4e5f9eaddd59e6f67d942c556a119bf（1生产件、2测试件）从真实typed identity保留闭schema的原SDK坐标并拒冲突；R final fresh40类729项=725 PASS/4 SKIP、0F/E，980.299739秒；恢复直接回归3类100项、S17类116项及银行6类39项均零F/E/skip。银行网络4 PASS（503、Leaf冷启、Root冷启、丢回执）/1 FAIL（双owner Work HOLD/SOURCE、HTTP0）/1 NOT_RUN（AOF整链），driver actual1；全源/依赖/加载来源原件稳定，未拼接失败Full。新默认Redis工具Memurai4.1.2（Redis API7.2.5），固定D:/Tools/Redis/bin；Lua/TIME/SCAN/AOF工具冷启PASS，旧服务/数据未迁移。T6四步仍零勾，完整旧/新去重总门、候选/native未签；正式85 PASS/2 FAIL/6 NOT_RUN/1 SKIP、AGT-020 WAITING_SOURCE及117历史失败保持。

Root缺sdkInput的原409、错误claim等值断言及第一次相关fresh旧null断言失败均保留；新相关fresh独立通过。双owner真实HOLD/SOURCE尚未归因，AOF整链NOT_RUN，完整T6旧/新去重fresh/clean test总门、候选/native仍必须补，不能以本轮40类集合签其总门。原44族账本不自动改签。唯一下一步：134先定位并裁定双owner的SOURCE HOLD：复用133 bank-final-fresh-2原件，以R d81769e、S db428f31、Core ac367478及实际新私仓/JAR SHA为起点；比较原Task/journal/source与冻结payload，区分生产、测试或依赖问题，不预设框架/Redis归因，不由fixture补source或放松HOLD。修复后按119完成同源完整矩阵及原T6旧/新去重fresh总门；同时纠正driver银行Maven入口为既定clean test并展开核对真实selector。候选/native另单元，不新Agent/worktree、清理、激活或push。


## 134 对象成员顺序与冻结原件（开工历史，以下述收官为准）

133双owner失败已由新JVM只读探针区分：真实Source均FOUND，冻结payload与重序列化payload JSON内容相同但字节顺序不同。本地比较须忽略对象成员排列，不忽略数组顺序、真实字段/值、数字词法或类型；不能改变线上冻结bytes/ID/SHA/MAC，不能改旧HOLD状态。增加重复freeze返回原件、claim/validate不误HOLD正控，保留异内容源CONFLICT/HOLD与重复键/边界负控。133原失败不追认通过。生产范围R codec/journal两件，夹具只注入观察到的成员顺序表示差异及真实内容负控；真实双JVM银行目标另核，不由夹具判业务保护。


## 134限定收官与适用性

134 T6-C对象成员顺序误判源码/组件及银行目标收官：R 63be299d375ac7ef2151d40161ec59608da2e313（2生产件、1测试件）本地比较只忽略JSON对象排列，原冻结bytes/ID/SHA/MAC/时间不改；Source原字节双读和ACK/current-head不减，真实内容/数组/类型/数字词法变化仍拒。目标58项2F原件保留；最终R同源fresh12类478项、0F/E/skip，1426.406947秒；银行clean test6类39项、0F/E/skip及完整网络6场景全部PASS，driver actual0。133的双owner FAIL/AOF NOT_RUN保持历史，不追认旧候选。T6第1步仅源码/组件勾选；完整旧/新去重fresh总门、候选/native仍未签，正式85 PASS/2 FAIL/6 NOT_RUN/1 SKIP及AGT-020 WAITING_SOURCE不变。

6个只读独立JVM均合法Source，4个重序列化bytes异于原件、2个相同，全部JSON内容相同。生产比较采用原codec有界拒重复解析，保持数值词法与数组/类型/全字段；不是改线上v1编码或清旧HOLD。当前新六矩阵通过不能追认133历史，也不能签119完整旧/新Full/候选/native；44族正式状态不自动改写。唯一下一步：135按119 T6第2步展开实际存在的Runtime旧/新测试族并集并去重，列清单/来源/依赖后执行完整同源fresh，同时用新R闭包完成必要S透明层相关fresh；不以134的12类子集或133旧S结果拼总门。核134可复用的同源银行六矩阵及配置，只有真实输入变化才必要重跑；候选/native另单元，不新Agent/worktree、不清理/改旧manifest、不操作现役或历史HOLD、不push。

## 134之后测试状态复核（1103，仅文档）

本轮没有新执行或转签44族。134限定Runtime12类478、银行6类39及六场景不能顶替119 T6最终旧/新并集；133旧S116不签当前R组合。135须展开实际存在选择器、去重、核目标非零执行及实际skip，并保留源/依赖/加载与fresh输出/真实exit。候选/native后续另门，历史FAIL/NOT_RUN/SKIP保留，正式净变化0。

## 135 worker来源比较遗漏（施工）

## 135追加施工：worker遗漏的原字节比较

银行当前完整六矩阵实际5 PASS/1 FAIL，driver actual1；AOF报BANK_AUTO_ROOT_NOT_COMPLETED，Work HOLD/SOURCE，真实Leaf COMPLETED、DEMO body一次，Root仍INPUT_REQUIRED/Core pending。原件不改、不重发确认。两个独立只读JVM在AOF真实副本上均Source FOUND、源身份相等、原Task双读bytes相等、现行strictPayloadContentEqual=true；只是重新序列化对象顺序异同。原AOF前后SHA稳定，探针不claim或解除HOLD。

根因定位：DurablePushDeliveryWorker.tick发前检查仍Arrays.equals(refreeze.payload, frozen.payload)；134只修codec/journal两处，遗漏worker。责任Runtime本地来源判断；不归因S、模型、Redis数据迁移或银行body。最小设计：worker改用134既有samePayloadContent，保原SourceRef、源双读/ACK/current-head、config、lease/fence、冻结bytes/ID/SHA/MAC/时间、真实值/类型/数组/数字词法拒绝不变；不修复旧HOLD记录。

允许新增修改R两个文件：DurablePushDeliveryWorker.java与DurablePushHttpDeliveryTest.java。目标负控沿真实Redis ACK/config/work、公开worker tick、实际HTTP/Root接纳原件：只注入已观察的对象成员排列表示，原生产下须HTTP0/HOLD而正控期望完整送达；修后必须发首次持久原bytes，合法Receipt/原Root proof，并确认Source/journal原件不改；真实内容改变仍拒绝。不是fixture自行放行业务。

验证与停止点：目标RED→修后目标及直接worker/journal/codec合同→生产稳定后重新完整103源码族同源fresh，不能拼旧1562绿；新R受控私仓install与class字节绑定，必要S17族跟新闭包fresh；当前银行六族/六网络矩阵完整新跑。只重跑真实受新R影响的门，不重做UI/后台/原生。旧S ERROR和当前AOF FAIL原样保留；最终源码/组件和银行合同报告后停止，候选/native独立。原Runtime63be299完整绿仅签旧源，追加生产修复后不作新源完整门。

## 135 worker最小修复及完整同源限定收官

135源码/组件与当前银行合同限定收官：修复worker遗漏的对象顺序原bytes误判，Rf2222959896e59dfaf0dda63d391662c6b675ba3（1生产件/1测试件），S0ce0e55/Core ac367478不改；最终新源Runtime103源码族1564项（1560 PASS/4 SKIP）、S17类116项、S intent装配7项及银行6类39项，零F/E、actual0；新R闭包银行六矩阵全部PASS、driver actual0。旧AOF五绿一红、S首次ERROR及fixture错误原件保留，不拼失败Full。源/依赖/class/JAR/加载来源/起止/资源终核齐；候选/native/B118-044后半NOT_RUN，正式94仍85 PASS/2 FAIL/6 NOT_RUN/1 SKIP，AGT-020 WAITING_SOURCE。

唯一下一步：独立候选单元先实例化批准用例与profile、必需/依赖/辅助进程、launcher选择参数和完整冻结集合，再按原必要门推进受限转账确认/取消及native；本轮停止，不自动建候选或启动资金窗口。历史失败、SKIP及缺源均不改签。


## 137实际原生与138选择（当前接续）

137已完成隔离原生运行记录但整体未准出：B部署/六SUT启动/24实际类加载/新库认证与注册PASS，同版本新身份非流式SDK后续COMPLETED；流式Leaf 779 artifact/282486字节触发128 KiB HOLD，Root未完成，CancelTask返回-32002；源事件两条DEAD/400，注册后新输入NOT_RUN。自有13进程已停止、17端点无监听、原owner未变。正式94及AGT-020/资金不变。

主人已明确选择138方案A：可信过程帧与完整业务结果归档分离，显式版本启用；128 KiB、未知BODY保留、默认旧行为及旧HOLD不改。唯一下一步先完成138接口/兼容测试设计，沿实际R闭包施工，再按影响范围fresh及新候选/native；不重做135/136，不自动签资金。 T6源码组件勾选保持原范围，完整原生/资金后半不补勾。具体137矩阵/命令/exit/原件以137隔离原生报告为准。


## B118-044 / 138-A 组件补门（不增加正式案分母）

本节为既有T6完整fresh子断言，不是新增正式案。判据对应138已批准A与真实SDK归档/取消风险；首轮Full 2426中1 ERROR保留，不能拼目标绿签总门。实际命令、source/JAR/配置、XML、时间和离场随138报告绑定。

| 子断言 | 可失败判据与直接入口 | 当前范围 |
|---|---|---|
| 138-A01 | Core原始闭形reasoning/usage取得typed身份；伪Map、额外字段、子类与未知BODY保留 | Core分类目标 |
| 138-A02 | 默认旧版900帧仍归档artifact，不被请求metadata暗改版本 | 实际SDK/TaskStore |
| 138-A03 | 显式新版900过程帧仍可观察，终态仅完整业务/未知BODY，history不累积过程 | 实际SDK/TaskStore |
| 138-A04 | 完成、失败、异常、INPUT_REQUIRED与取消同一终态CLOSED无frame | 五终态及封存原件 |
| 138-A05 | 150k真实业务BODY保留，128 KiB投递上限不调大、不截断 | SDK大BODY与原cap合同 |
| 138-A06 | 普通/hosted受控配置实际生效，未知枚举启动失败；wire反序列化不取得typed身份 | Spring装配及序列化 |
| 138-A07 | Leaf及Root各900帧，真实Redis原Task与sealed journal同源CLOSED/ACK，未知嵌套BODY完整 | 原durable pipeline |
| 138-A08 | 活动CancelTask走原bound队列；在途WORKING早答只能凭同次取消的ACK原件解决 | SDK取消入口与确定性早答故障 |
| 138-A09 | 未接受取消仍拒绝；真实terminal写阻塞时超时不返回CANCELED，不重发 | 真实生产cancel/Redis写故障 |
| 138-A10 | 106实际源码族同轮Full有非零XML；新R/S/银行JAR与加载绑定，六网络矩阵按显式v2完整执行 | 当前fresh总门，执行中 |

夹具只注故障、计数和读原件。新增30秒仅为900帧组件观察预算，不改变生产lease/ACK等待；取消读回用既有completion-timeout配置。禁止根据HTTP200或重复confirm签body/资金。


## 138-A 最终准出与问题跟踪

138-A源码/组件与当前银行合同限定收官：R最终源锁cf789aec443cb7e42ecd87e6a346307e51776196（生产修复d87526d，后续仅测试补强），Runtime完整fresh2431项/0F/E/11SKIP，实际106族并集逐族非零XML；S完整914项/4SKIP、必要透明层17族、intent7项及银行39项，均actual0。当前新闭包显式v2银行六矩阵全PASS，源/依赖/class/JAR/配置/命令/exit/XML/起止及资源离场已核。前三Full FAIL与所有开发失败保持，不拼签。正式净变化0，94仍85 PASS/2 FAIL/6 NOT_RUN/1 SKIP，AGT-020 WAITING_SOURCE。新候选/原生/资金NOT_RUN。唯一下一步139独立新候选与无资金原生（显式v2、完整冻结含spec、实际加载、新输入/注册后采集）；不重做135/136，不碰旧pending，不自动激活或推远端。

受信Core类型/闭形、默认旧版与显式v2、终态同event CLOSED后seal、完整未知BODY及原128 KiB保持；活动取消只凭同次ACK和原Task双读答复。T11自有进程真实退出、次数/期限与过期读回的测试补强均随新Full核验；不改生产lease或伪造业务决定。完整当前结果、原失败与SKIP条件以138报告和原回执为准。原“待细化/执行中/Full失败”均为对应历史阶段，不改成通过；T6原生/资金后半不补勾。


## 39.139 候选与无资金原生限定收官

139限定收官：显式v2完整候选B及一场全新只读原生通过；common35/A1 382/六SUT64和最终工具78项actual0，复用已闭138 R/S及136未变平台。B manifest 36caa3176e5d4c6d324812644d46b6055ac35399aee3041740a01ba82f53e314；六fat JAR、41关键内嵌/实际加载绑定、851全部内嵌依赖位置、71 XML、完整BODY四次读回，冻结目录无新增/丢失/漂移。native-05 driver0/465.750秒，Root/Leaf均COMPLETED、归档13335/11217字节且CLOSED，Work DELIVERED、ACK原件及注册后新来源精确ID持久化通过；13自有进程/17端点离场。A–D失败及首次后验失败保留，不拼签；source事件当前仅TURN_WAITING_USER，不签异步平台终态或资金。正式净变化0，94仍85 PASS/2 FAIL/6 NOT_RUN/1 SKIP，AGT-020 WAITING_SOURCE。唯一下一步140：先核异步Root完成后的平台终态来源合同与同身份原件，资金确认/取消另单元，先核版本/profile/op/attempt/钱/Core；不碰旧pending。

详139报告、source/manifest与原始命令/exit/XML/资源回执；不增加正式案分母，不回写历史失败。


## 39.140 来源核对与待裁决

140只读合同核对完成、生产方案待主人裁决：139同context初流INPUT_REQUIRED、后续Root/Leaf Task COMPLETED；源1.1等待事件SENT/attempt1，H2会话和轮次均waiting_user。冻结事件ID按producer/session/turn确定，内部callback保留旧事件；当前同源S已执行8项RootSettlementOutboxRestart测试明确内部callback不发新完成。因此不是重投遗漏，不能覆写旧事实或伪造第二用户轮。技术等待与真实用户等待的来源边界需新显式合同；推荐A延迟唯一最终输入结算，B为独立Root生命周期来源。140最终只读审计actual0/4.312秒，两库SHA及139manifest未变，四关键类来源绑定通过；首轮审计误判system-out actual1保留。未改R/S/Core/银行生产，未重跑Full、建候选或开业务服务，资金NOT_RUN。正式净变化0，94仍85 PASS/2 FAIL/6 NOT_RUN/1 SKIP，AGT-020 WAITING_SOURCE。唯一下一步是主人选择140方案后冻结细化接口与实施范围；不重问Redis/H2/138归档选择，不碰旧pending。

裁决入口：docs/plans/Jiuwen-Java高码-140-异步Root终态来源合同待裁决方案-1104.md；只读证据及方案与报告沿140，不增加正式分母。

## 140-A 两项硬约束的可失败矩阵

沿原P02/119，不增正式分母；本表为新增Source合同的组件判据。实际源码R 47009e89、S fe9babc63；新来源显式DELAY_REMOTE_FINAL_V2，旧LEGACY及snapshot v1兼容保留。

| 子门 | 正控及负控 | 能判红的结果 | 当前边界 |
|---|---|---|---|
| 140-A T1 私有判断 | 真实SDK WORKING/SUBMITTED；公有字段/同文案/任意INPUT_REQUIRED/AUTH_REQUIRED/JSON伪造；跨context、task、batch、member、dispatch、Source及owner | 无合法typed凭证和持久身份不得延迟；公有文字启发式校准实际触发2个FAIL | 开发目标通过；仍须最终同源fresh |
| 140-A T2 唯一来源 | 真正用户等待与普通终态；v2未冻结原turn跨Redis冷启、签名push及Outbox；v1已冻结等待不翻案 | 技术等待不得造用户等待事实；内部回调不得mint第二turn，最终同原身份只落一次事件 | S目标33项含实际冷启链通过；最终Full待回执 |
| 140-A T3 持久诊断 | I/O前保存身份/期限/dispatch；期限前、到期、超期、重启不重置；超时/断流与删除、TTL、receipt负控 | 不得再次进入Root handler，不得伪造终态/回滚或清除原pending；无可信receipt持续pin | 超时/断流旧实现曾实际Root进入2次，修后目标通过；非资金body证明 |
| 140-A T4 相关及当前银行合同 | Root结算/fence/持久push生命周期；S装配透明层；当前R/S闭包的银行六矩阵 | 源/依赖/class/JAR/配置/完整命令/exit/XML/资源必须同源可核 | Full A中断，保留；fresh B及后续串行，不拼签 |

5分钟是诊断提醒预算，真实等待可继续；预算配置上限24小时也不是取消或资金回滚期限。诊断只写私有Root，Source 1.1尚无可信结算时不能编造平台完成状态。单Root原192 KiB与有界扫描沿用，不宣称已具备全域pending数量治理。


141新增银行装配覆盖：A1工厂能力true/false不降级；open/restore透传同一Root及委托true/false，不调用freeze/finish代替；S真实Spring银行工厂保留Source-v2 snapshot与1234ms原绝对预算，缺少/歧义恢复能力启动拒绝。native-02 Source仍TURN_WAITING_USER且私有v2观察0，判FAIL；修正后须新候选、全新输入完整原生，不用SDK完成或旧候选反签。
