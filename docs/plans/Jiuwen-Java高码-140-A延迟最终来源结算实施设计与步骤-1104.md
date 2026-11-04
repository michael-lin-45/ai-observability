# 140-A 延迟最终来源结算实施设计与步骤

> 后续141已完成此处列出的新Source候选/原生子门，详141报告；本文件140-A原收官范围和运行断点仍作为历史保留，119整体T6及资金未因该子门自动签收。

依据：主人已明确“按推荐A继续施工”；并追加两项硬约束。本文件细化已选140方案，不再次请求例行批准。沿原79/119/P161及140核对报告。单Agent在原主线及现有R/S检出施工，不新worktree/Agent，不碰外包UI/gateway、默认M2、原manifest、现役数据或旧pending。

> **当前停止点（2026-11-05）**：T1至T5按本单元源码/组件和现有银行合同限定PASS；T6新完整候选/Source-v2原生/H2最终投影仍NOT_RUN。下方开发和Full A至E断点为历史，现行回执以末节及140-A整改报告为准。正式净变化0。

## 目标和结构

显式启用新来源策略时，技术性远端处理中不冻结为1.1用户等待；保留同一producer/session/turn直到实际Root仲裁结束，沿原freeze→本地Outbox commit→receipt/fence→清理顺序只结算一次。真实用户等待、普通完成/失败及既有默认行为保留。沿用当前Runtime Redis受保护Root存储及恢复周期，不另选存储栈。

开工基线W c7288ed4、R cf789aec、S13030d858、Core ac367478；当前源以末次回执为准。139b仅作为旧候选/原件，不改写来签新代码。新R/S源、class、JAR、依赖和候选各分层取证。Source1.1 envelope/eventId算法不改；私有Root输入snapshot显式升级，旧version1冻结快照只按旧语义恢复，不把历史等待翻成完成。

## 硬门（不可弱化）

1. **只凭私有typed状态与持久身份。** 技术等待证据只能在真实callback客户端观察到运行中的SDK Task时由服务内生成，绑定实际远端Task/context、dispatch、batch和原Source身份；不取公有metadata、普通Map、日志/提示文案。任意INPUT_REQUIRED/AUTH_REQUIRED不能作为技术等待凭证。真实用户中断与技术运行状态分开验证；SDK锁定版本原件用于判定，不升级SDK。
2. **等待无上界不能变成孤儿pending。** 原身份、创建时刻、绝对诊断期限和恢复引用先持久化，HTTP返回/进程退出不使它只剩内存Future。未结算来源保持Root pin，不能因TTL/正常删除丢失。现有恢复周期按页限额扫描；预算到期只CAS写持久DIAGNOSTIC_ONLY及原因/身份/期限/恢复线索，不能构造取消、完成、失败或资金回滚结论。断流/超时不改变执行结论，也不能重执行body。

每Root只保留有界记录，扫描每页沿既有32条预算，最多持有一个页游标；诊断期限默认5分钟、只允许正值且有最大24小时，恢复不重置原期限。这是诊断提醒预算，不是执行等待上限；到期后真实等待仍可持续，不自动结束、取消或回滚。未决记录保留到有可信Root结论与来源receipt或人工裁决，不通过删除/TTL制造“无pending”。单记录继续受原192 KiB Root envelope限制、证明集合128及扫描预算约束；实查Root存储没有全域未决Root数量上限，不能把在途/realm容量冒充永久pending容量。全域容量治理不在此伪报已具备；本轮必须验证持久诊断可检索、未决pin不丢失及受控退出，不能用无界静态Map或无限阻塞线程替代。

## 具体接口与责任

| 层 | 施工落点 | 约束 |
|---|---|---|
| R spec | ServeInputBoundary可选延迟钩子；既有ServeInputSettlementPersistence的默认false私有typed延迟方法 | 默认false、旧实现/构造兼容；网络JSON不能装配权限，权限必须再核持久Source身份 |
| R客户端 | RemoteCallOutcome的JsonIgnore私有技术等待证据及A2ARemoteAgentClient生成点 | WORKING/SUBMITTED与真正INPUT_REQUIRED/AUTH_REQUIRED分开；不靠文案标志，不把新字段放进模型可见输出 |
| R协调器/mapper | Member私有证据、受保护shadow持久化/恢复、原身份核对后发放typed权限 | 只有当前Root存储版本/真实batch/member/dispatch及Source身份匹配能延迟；不能由请求metadata造shadow或选择身份；早到已接纳终态胜过旧pending |
| R结算/恢复 | RootInputInvocation在freeze前调用可选钩子；Root私有snapshot pin及现有周期的诊断页 | 不返回假receipt，不绕completeResume/receipt CAS；最终callback按原身份恢复未冻结边界，先落来源再清理 |
| S来源适配 | InputTurnBoundaryFactory新私有snapshot策略、JavaSessionEventProperties/AutoConfiguration显式开关与预算 | 默认旧语义；新模式要求真实durable Root能力，否则启动/准入受控拒绝；恢复旧已冻结等待不迁移 |
| W载体 | source profile、诊断回归、后续新候选/原生 | 六服务集合按实际POM/profile；资金始终独立，先版本/profile/operation/attempt/钱/Core再开窗口 |

代码中最终名称/签名随真实现有接口一致，不用源码草案冒实际完成。若真实实现发现上述既有容量或生命周期不足，先补与原风险直接对应的门并记录，不删门或将未知伪装终态。

## 测试矩阵和实施步骤

- [x] T1 私有技术等待证据与持久身份：先RED覆盖真实WORKING技术等待；负控公有字段/同文案/任意INPUT_REQUIRED/AUTH_REQUIRED/跨context、task、batch、dispatch及过期owner均不能延迟；旧构造/JSON不泄漏新证据。
- [x] T2 新来源策略与唯一结算：新模式技术等待0条假用户等待，最终同turn/event1条完成；真正用户追问仍1条等待，普通完成/失败/实际取消及默认关闭兼容；旧v1冻结不翻案。
- [x] T3 持久恢复/诊断：进程对象丢弃及Redis冷启恢复原身份/期限；期限前/恰到期/超期，断流、超时只诊断；pin/TTL/删除、双owner、append/ACK/receipt CAS/删除崩溃窗不丢身份、不假结算、不重复body；恢复循环停止与资源离场。
- [x] T4 直接P161/RootSettlement/push及S透明层/银行合同，原清单按实际变更去重。各失败真实exit/完整XML保留，不拼旧Full。
- [x] T5 稳定后的新源fresh与受控install；R/S按实际POM的create-only源码快照和native clean输出，完整根fixture、私仓首尾、源/class/JAR/命令/exit/时间绑定。原138/139不签新闭包。
- [ ] T6 新完整候选与隔离新输入native：同context核初流、最终Root/Leaf、Work/ACK、source Outbox/H2唯一事件、实际类加载/预算诊断及资源离场。资金NOT_RUN。

正式94不自动变化；AGT-020 WAITING_SOURCE。各阶段先记录实际回执，再勾选，不用执行次数充缺陷数或完成度。当前T1至T5已完成同源fresh和当前银行合同；未进行新完整候选或Source-v2原生签收。

## 问题处理及跟踪

2026-11-04：锁定SDK 1.0.0.Final的实际javap表明INPUT_REQUIRED/AUTH_REQUIRED并非final且为interrupted；不能把“非final”直接当纯技术处理中。该分支必须有可判红负控。现行freezeResumeSettlement/validSettlementReceipt与snapshot白名单均保留为硬门，不以null或缺省值绕过。

## 140-A 实际接口与开关（覆盖前述候选命名）

私有host通道为既有 `ServeInputSettlementPersistence.deferRemoteWait(snapshot)`，默认false；公开HTTP/JSON不能装配该transient接口。R协调器只从真实 `PinnedRootShadowStore.View` 重读私有Root，解码封闭typed成员证据，核原Source身份、parent/batch/member/dispatch、远端Task/context、当前continuation执行身份，再CAS。S在freeze之前请求此通道，成功才延迟；无假receipt、无按文字回退的捷径。业务结果验证包装必须保留同一内存凭证，不由公有字段重建。Gson/Jackson均不得输出或恢复凭证。

新来源开关与138的Task归档v2互不代替：仅受控Root显式配置 `openjiuwen.service.otel.session-events.input-turns.source-mode=DELAY_REMOTE_FINAL_V2`，默认 `LEGACY`；诊断预算键 `input-turns.diagnostic-budget` 默认5分钟、正毫秒至24小时。source snapshot version2保存原created_at/diagnostic_at，冷启和配置改大均不重置。version1冻结事件只按旧语义恢复；不搬历史事实。

超出等待预算由既有DurablePushRuntime恢复周期另用scanner-owned游标逐页最多32条，写私有 `DIAGNOSTIC_ONLY / WAIT_BUDGET_EXCEEDED / RETAIN_ORIGINAL_ROOT`。只改诊断元数据，不调用finish/append/取消/业务handler/资金补偿；未结算来源继续pin，无TTL/普通删除。未决Source身份及期限不能在CAS replacement中被删除、替换或重置。终态仍须实际Root仲裁、原Source Outbox commit和receipt/fence后释放。

## 施工回执与尚未完成

开发目录 `C:/j140a-1104` 是独立真实副本与私仓，非worktree、非签收冻结；原139私仓8399文件逐项复制核SHA，准备184.938秒。C/D空间须在下一大复制前重核。所有Maven命令离线且显式指向该私仓，按实际native target构建；没有给R/S传无效构建目录参数。

- t1-red：actual1，3项因缺私有接口报NoSuchMethodException，XML和命令保留；不是编译失败，也不计生产缺陷数。
- t1-green：Maven actual0，13项零F/E/SKIP；回执验证器因要求suite写短名而后置拒绝。保留原result，不伪改整体exit；后续改完整suite名。
- source-v2-target-01：actual1，新增测试Map泛型断言编译失败；未执行新用例。已修测试，原失败保留。
- source-v2-target-02：actual0 /184.656秒，4类18项零F/E/SKIP，源码快照本次构建期间稳定、ownedStillRunning为空。此后又补业务包装凭证保留及更多身份负控，不拿该旧绿签后续源码。
- source-v2-related-03：执行中，含补后的公有字段/同文案/INPUT_REQUIRED/AUTH_REQUIRED/跨context、持久batch/member/dispatch/task、Source身份、owner负控，以及原RootSettlement/生命周期相关合同。不得提前判PASS。
- S SourceV2BoundaryTest与RootSettlementOutboxRestartTest新增v2真实私有Root、签名push、Redis冷启、到期诊断、同turn唯一最终Outbox合同已写，尚未跑；不作为成功结论。

唯一下一步是完成当前R相关回归与S目标链，按实际失败修复；稳定后再做最终同源fresh和银行当前合同，然后独立完整候选/native。T1至T6整体仍未勾选，正式案净变化0，资金NOT_RUN。

## 2026-11-04 当前源码与新增负控回执

R已提交 `47009e891f71f006948dc1786f8941f3be59b7f6`（19文件），S已提交 `fe9babc63ceab4d85a4a741b2f41b61c7adc6821`（6文件）；均原目录/分支、仅本轮Java文件，Core及银行源码未改。没有push或合并。用户AGENTS/.cursor及外包文件未暂存。

- related-03 actual1 /254.985秒，154项中旧Redis能力负控缺启动参数而失败；已按真实测试签名补 `jiuwen.config.unsupported.redis.executable`，不降低能力判据。
- related-04 actual0 /330.391秒，154项零F/E/SKIP；随后补传输未知及I/O前持久化，不签后续源码。
- transport-diagnostic-red-05 actual1 /181.375秒：14个独立场景中timeout/disconnect两个负控观察Root handler进入2次，是真实可判红缺口。新私有typed传输诊断仅由实际future错误生成，绑定原dispatch/Source；不从public resultCategory推断。无可信结果时不向Root投递一次“失败结果”后再次执行handler。
- related-06 actual0 /230.422秒，168项零F/E/SKIP，owned离场；S target-07 actual1为测试把Receipt当PendingAcceptance的编译错误，保留。S target-08 actual0 /171.672秒，33项零F/E/SKIP，含真实Redis冷启、受控签名push和原turn唯一最终Outbox。它们是开发目标门，不是最终fresh。
- public-prose-mutant-09：只在可变C开发副本故意接入被禁止的文案启发式，3项中2项负控实际FAIL、无ERROR，Maven1；命中预期后恢复原源码SHA，未install私仓。不能用该目录遗留class签收。该校准对应硬约束1，不改原生产源码制造RED。
- final-target-10：actual0 /177.906秒；构建目录残留其它suite XML，result里的168不是本次执行数量。本次控制台/显式selector仅新3类22项全部通过；最终fresh须无旧XML并逐族核对，不能拿开发目录扫描总数签收。开发JaCoCo合并旧执行数据告警保留，不据此签覆盖率。

I/O前持久化已补：新模式即使caller没有业务结果绑定，也先保存原Source身份/绝对期限/dispatch并pin，再进入真实remote call；进程在I/O期间离场仍有可诊断的原件。网络超时/断流进入独立私有typed诊断，不授技术等待或body权限，Root不重入，Source不落假最终事实。普通排队未投递拒绝与未知远端副作用仍分层，不把“未发出”冒充“已回滚”。

新final目录 `D:/GitHub/closures/j140-1104` 正在从上述干净提交create-only导出，补完整根fixture、独立私仓与fresh native输出；C开发产物和前述绿不拼签。恢复了一个本轮自己引入的纯换行差异到已记录原SHA，不碰他人改动。当前尚无140最终fresh/银行总门、新候选/native或正式案结论。

按原主线边界，本施工单元最终停在源码/组件与当前银行合同；新完整候选、原生和资金为后续独立单元。上方T6是后续所需门，不在本单元用组件结果代签。

## Full A中断与当前唯一下一步

原 `D:/GitHub/closures/j140-1104/evidence/runtime-fresh/` 日志在新测试附近停止，无result、无真实exit；2026-11-04 13:00 UTC后核实没有匹配该轮目录的Java/Redis实例。历史子进程exit未知，不补造0或1，原log/已生成原件全部保留。独立 `interruption-observation.json` 记录UNKNOWN，不写一个冒充最终回执的result。

当前R源仍47009e89、S仍fe9babc63且干净；新create-only源码快照 `runtime-b`、新native target输出，完整Full B重跑。`continuation-config.json` 固定路径；`continuation-launch.json` 记录隐藏测试入口PID及出生时间/脚本SHA；`continuation-events.jsonl` 记录阶段起止；每阶段先保存完整invocation，后保存真实exit/XML。不是新Agent，也不接触现役服务。

唯一下一步：核该入口实际身份与Full B回执。只有B完整0才依次执行S full、银行common/A1/六SUT fresh，再执行新闭包银行六矩阵。失败就停在真实失败处处理；不能以旧Full A加新定向绿拼签。新候选、原生及资金另单元，正式94与AGT-020不变。

## 兼容性缺口及Full B受控停止

独立负控发现47009e89的TechnicalCallbackWait在显式Source v2之外也解码任意非空快照：旧SPI允许的不透明componentInput快照会抛SOURCE_WAIT_EVIDENCE_INVALID。`C:/j140a-1104/opaque-legacy-probe/run2/actual-exit.json` 为真实Java1；不是推测或夹具伪造业务决定。修复限定只在明确Source v2时构建该记录，并补v1/不透明/错mode负控及v2正控。独立生产类重编后的同反例Java0，原件保留；相关JUnit执行中。

Full B因此已不适用于纠正后的源码。按已登记PID出生时间、入口脚本SHA和真实Maven主进程参数核所有权后，仅终止自有Maven；原owner完成子进程清退，stage真实exit1 /1868.250秒、ownedStillRunning为空。Maven主进程单独观测15与包装器最终1分开记录。终止发生时JUnit XML计数尚未闭合，严格XML检查拒绝XML_CASE_COUNTER_MISMATCH，没有伪造result或改旧XML。后续S/银行未启动，第二入口已因失败条件退出。

纠正后R必须新提交、新create-only快照和完整Full C；不以B的部分XML加定向绿拼签。不触及已批准选型、现役/旧pending或默认M2。


## Full C当前回执（2026-11-04）

旧不透明快照缺口已在R `f8f622c3e5e7fb248b44d75c7d3845f2cb496ea0` 修复并本地提交；S仍 `fe9babc63ceab4d85a4a741b2f41b61c7adc6821`，二者干净。新增TechnicalCallbackWaitVersionTest明确旧v1、不透明及错mode忽略，显式v2仍要求真实凭证及原身份。开发目标11真实Maven0，225.062秒，本次4类24项通过；旧开发XML扫描总数不作为本次执行数。

Full C启动前逐项核runtime-c与solution源码扫描集合及Git跟踪字节，无漂移。隐藏入口在2026-11-04T14:29:14.903728Z启动，逐阶段ledger为 `D:/GitHub/closures/j140-1104/evidence/continuation-c-events.jsonl`；实际入口脚本SHA、进程出生时刻在 `continuation-c-launch.json`，核验后确认所有权。后置入口只读等待五阶段完整通过，然后核class/JAR/当前族清单和银行新闭包，记录于postbuild-c系列回执；没有两个Maven并发写同一私仓。

唯一下一步：等待并核Full C完整回执，再依序完成S full、common/A1/六SUT及当前银行六矩阵。A/B原件全部保留，均不可签收。新候选/native/资金不在此单元。


## 后续真实模型配置（主人2026-11-04追加）

真实生成模型改用 `https://token.sensenova.cn` 与 `sensenova-6.8-flash-lite`，密钥仅从本树 `config/application-local.yml` 受控读取，不复制到报告、命令或入库证据。已核实际默认入口是 `src/main/resources/application.yml`，生成模型各组的默认值已匹配上述选择。`models.rag-embedding` 与 `rag` 原配置保持；不向embedding套用生成模型配置。后续新native单元须显式核模型参数及实际加载值，不能沿启动器旧默认或环境覆盖；本轮无真实远端模型调用，不把静态核对写成可用性PASS。


## Full C/D失败与Full E现行停止点（2026-11-05）

Full C完整Maven退出1 /2535.875秒，自有进程离场。两类失败：旧OwnedPushRedis在正常关闭未完成后超时；新CallbackPendingAuthorityTest提前写占旧PushProtocolTest的create-only class-origins.json。旧协议AfterAll异常使该XML声明/实际case计数不一致，严格汇总拒绝，不修改原XML，不伪造result。所有原XML仍在runtime-c实际target，已归档部分也保留。

R `7dcb977c7b19337d3f174b92098441bb56d455d2`、S `36e0f38269d4967ab755ccf1effe6e617d386ad1` 修正测试回执命名，并让清退异常也关闭连接池。目标12 R 118项/185.750秒、S 4项实际通过；目标13原发送器30项实际通过。均是开发门，不签最终source。

Full D再次观察到匹配的自有Redis进程在shutdown返回后存活，原正常退出期限内未完成；强制清退成功且连接池关闭。它已不适用于下一修正，按登记身份仅停止自有Maven；实际退出1 /1515.406秒，自有进程全部离场，原受控停止和完整失败suite保留。不能归因生产Root，也不能以一次定向绿把它抹掉。

当前实际Jedis 7.0.0字节码表明shutdown吞掉回复阶段JedisConnectionException；方法返回不构成退出证明。原失败具体底层原因仍UNKNOWN。清退修正只在测试资源层：先关闭连接池，原有正常退出等待预算内反复重读实际server PID后才重发关闭请求；连接操作有界，最终仍核真实退出码。超时/强退仍失败，不改成绿色。该辅助门直接对应原§5.4/§6资源离场风险。新增OwnedPushRedisCleanupTest只注丢包、计数和读真实INFO，覆盖丢首个关闭命令后真实正常退出、全部丢包仍红且离场、身份不符零关闭请求；不替业务决定。

目标14本次3类8项真实通过，含上述3项及原失败HTTP方法1项、原发送器方法4参数；C开发目录旧XML扫描总数无效。R最终测试修正提交 `ffa6cc8025f19ff470ed512dfd871d1d515932dc`，S仍36e0f382。生产Java自f8f622c3/fe9babc63以后未改，后续提交只改测试/证据。

Full E从新create-only `runtime-e`（874个Git跟踪输入）与已核未构建的同源 `solution-d` 开始，私仓仍仅本轮D目录，前序Maven均已离场。启动2026-11-04T16:02:29.9652656Z，即新加坡时间11月5日00:02:29；入口回执及逐阶段ledger为continuation-e/postbuild-e系列，脚本SHA/出生时刻均已重核。当前唯一下一步：核Full E完整R/S/common/A1/六SUT与实际class/JAR/族清单，再执行当前银行六矩阵；完成后只签源码/组件及现有银行合同。新候选/Source-v2 native/资金仍独立NOT_RUN。

主人已更新本树application-local.yml的embedding key；已只核models.rag-embedding.api-key存在，不输出值。RAG/embedding的endpoint/model保持application.yml原配置；实际生成模型及密钥来源按上节约束，用户application.yml、local密钥和ali副本均不纳入本轮暂存。


## 在途规则接收与embedding条件验证（2026-11-05）

本单元继续既有批准设计/准出，接收规则2026-11-05.r1，内容身份4acebea9b5aa36cbc3ed7e21a4dfb99d70138d0f2a5115e52c89535118dbe3cd；规则来源文件未由本任务修改或暂存。后续新增单元按新规则分档，不用规则更新缩减当前必要门。

用户新增备用embedding xop3qwen8bembedding，完整接口为https://maas-api.cn-huabei-1.xf-yun.com/v2/embeddings，密钥只读config/application-local - RAG.yml。条件是原qwen embedding不可用才切换。已用更新local key对现行模型发一个合成文本请求：2026-11-04T16:48:40.970697Z至16:48:41.365861Z，HTTP200、1024维有限向量，0.391秒；原件tmp/test/rag-embedding-provider-1105/current-provider-connectivity.json，无密钥或向量原文。当前不切备用，不改生产或缓存向量。现RagBusinessConfiguration固定embeddingsPath为/v1/embeddings；未来切备用需base origin与/v2/embeddings分配，不把完整URL再拼/v1。HTTP探测不是应用装配或真实RAG查询签收。


## Full F现行进度与失败E（2026-11-05）

Full E完整真实Maven1 /2374.688秒，8项清退超时及1项SDK_BLOCKING_RESPONSE_TIMEOUT，owned离场；不签收、不拼目标绿。接收端失败原AOF只读核得Task COMPLETED与原terminal ACKNOWLEDGED，原件哈希索引独立保存，不据此冒充原响应成功。该DurablePushInput夹具把完成等待设为2秒，实际生产装配默认300秒；调整仅此准入/持久身份夹具为10秒，专门阻塞响应/首响应判据不改、生产代码不改。

隔离观测对空库与失败fixture冷副本各4次关闭，实际退出均0，1.047至2.656秒；原失败fixture字节未变。夹具Jedis回复窗口只有1秒，早于既有10秒正常退出预算。新增延迟关闭连接反例目标15实际Maven1、1 FAIL/0 ERROR，明确判红；改为将回复等待设为原退出预算剩余时间，不新增正常退出时长，也不把强退判绿。目标16的4个资源故障用例和34个原准入用例实际38项通过；全丢命令及身份不符的预期失败仍由测试捕获，负控强退不伪记正常退出。

当前R提交1c5b80639645301553a811ff3ad3cf8c96f27b80，S仍36e0f38269d4967ab755ccf1effe6e617d386ad1；R/S干净，最近提交仅测试。新runtime-f create-only快照启动完整Runtime Full，真实起始2026-11-04T17:25:42.6274263Z；continuation-f系列回执固定入口SHA/出生时刻，当前尚未判PASS。

发现一次性后续脚本把S目录误写为agent-runtime-fxt-java；该拼写不影响正在执行的Runtime Full。原入口错误回执保留，S未启动Maven。纠正后的resume-stages-f2必须先核Runtime完整0及原入口退出，才从实际POM目录以solution-fresh-f2全量构建S，之后common/A1/六SUT及审计和银行六矩阵。只复用完整通过且源/依赖/命令未变的Runtime模块Full；失败Full不复用，S从未构建的同源solution-d全新输出开始。

规则版本已接收2026-11-05.r2（source-sha256 9ae4529cdc1cca0cb3a0372e0f95f69c288967e045576dbcdc8d7eaffad93460）。本在途单元保留原合同，不追补流程或缩减准出；规则文件和用户模型配置均不纳入暂存。当前唯一下一步：核Runtime Full F，再依上述顺序完成其它同源模块和银行合同；新候选/native/资金仍NOT_RUN。

## 140-A 最终回执与停止点（2026-11-05，取代全部运行中断点）

R为1c5b80639645301553a811ff3ad3cf8c96f27b80，S为36e0f38269d4967ab755ccf1effe6e617d386ad1；Core ac367478只读复用，W A1为c7288ed4的Git原件及完整根fixture。R/S按实际POM，create-only源码快照与全新native target，只有本轮D私仓。Runtime Full F完整2459项（11 SKIP）/1679.453秒，S Full F2完整920项（4 SKIP）/346.078秒；common35/26.860秒、A1 382/326.734秒、六SUT64/79.235秒全部真实0且零F/E。Runtime完整通过后，S曾因路径拼写错误在Maven前被拒绝，属于NOT_RUN；纠正后才完整执行S及后续模块，不重跑已完整通过且未变的R，不拼接失败Full。

实际Runtime去重111族与S透明18族逐项当前XML，R/S各8处class加载观测绑定全新class和JAR；443份XML原件逐文件SHA与完整命令/源锁/配置/实际exit/起止均入索引。父C私仓首尾一致。当前15项JUnit跳过条件保留，不能与正式案1 SKIP混算。

### 问题处理及跟踪记录：银行离场门

银行A完整六场业务判据PASS、driver0，但外层实际回执含DESCENDANTS_LEFT_AFTER_SUCCESS，因此资源门FAIL，不签收。原回执只有PID/出生时间，没有补清退名称及父链，历史额外清退归属UNKNOWN，不反向补造。独立A1退出路径未复现遗留。主线验证器补充逐条活父子边/出生时间，拒绝陈旧PPID与观察中父PID复用；记录ownershipWitnesses、rejectedParentEdges和cleanupTargets。读取权限失败保留真实exit但拒签。33项工具测试通过，含真实自有孙进程清退及可判红负控；不改外包P06/UI/gateway。该辅助门对应原§5.4与§6资源所有权风险。

银行B在新输出、同一合格R/S/Core/A1闭包完整重跑六矩阵：503、leaf-cold、root-cold、lost-receipt、dual-owner、aof-cold全PASS，driver实际0/607.563秒，补清退对象0、清退错误0、自有遗留0，源/依赖/驱动/fixture/probe首尾稳定。仅复用已完整通过的同源Java模块；不复用银行A的业务绿拼签B。六矩阵为Legacy Source + BUSINESS_ARTIFACTS_V2现合同，不能签Source-v2原生或资金。银行B构建39项真实0/140.860秒。

### 最终判定与唯一下一步

T1私有typed/持久身份、T2显式唯一结算、T3持久诊断/pin与恢复、T4直接回归/现银行合同、T5同源fresh/实际加载均在源码/组件边界PASS。公有文案校准与未知传输、旧不透明快照及清退回复预算均有真实可判红原件；A至E失败/中断和银行A拒签全部保留。报告见docs/tests/observability/Jiuwen-Java高码-140-A私有来源延迟与诊断整改报告-1104.md，精选证据见同目录evidence/jiuwen-source-140a-1104；完整原件仍保留D:/GitHub/closures/j140-1104和j140-bank-b-1105，未清理。

停止于源码/组件和当前银行合同。T6以及新完整候选、显式Source-v2隔离原生、H2最终投影均NOT_RUN，为唯一下一独立单元；资金另单元，先核版本/profile/operation/attempt/钱/Core，不向旧pending盲确认。P11升级回退未签，不允许旧版覆盖v2未决数据；全域pending数量上限未在本单元实现或签收。正式94仍85 PASS / 2 FAIL / 6 NOT_RUN / 1 SKIP，AGT-020 WAITING_SOURCE，目录发布延期，净变化0。

用户最新规则接收2026-11-05.r2，source-sha256 8d56f9345aaaeeb6af088c554cb8e355be79886b9206d5c07980d7d4c377857b；不覆盖或暂存AGENTS、.cursor、.gitattributes、模型配置/密钥及其它用户/外包改动。生成模型后续按用户指定SenseNova配置；当前qwen embedding更新key后探测HTTP200、1024维有限向量，备用切换条件未触发，不迁移向量数据。本轮墙钟以真实回执为准，未采集定位/文档CPU或计费，不补造。
