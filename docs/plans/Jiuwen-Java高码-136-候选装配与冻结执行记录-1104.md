# 136：当前闭包候选装配与冻结（1104）

## 施工边界

135已闭的源码/组件及银行六矩阵不重做。136消费119 T6第4步，先补核对发现的生产具名Bindings装配缺口，再按真实输入建立当前闭包候选。新候选不能继承M38旧后台/UI/Redis的签收结论，也不调用会创建worktree的旧prepare入口。

七要素：

1. ID：136 / P02 / B118-044制品部分；既有119 T5具名Bindings合同的部署适配。
2. 责任层：S部署透明适配、W候选构建及证据工具；不接管外包UI/gateway功能。
3. 来源：W实际HEAD `7fffc47719de421cd8621f78263ecc876463e5d2`，生产接收 `0d3b5f9b1794386fe7473334a070e62187bd7d41`；R `f2222959896e59dfaf0dda63d391662c6b675ba3`；S `0ce0e55ede8a63d61cc81be29a22b00f2145f107`；Core `ac36747815034ea49af25e66f4887544a9be3696`；U `a62187c61de41743b73fe9dd460559f0af61ddb9`。实际依赖从135合格私仓真实复制，禁止写默认M2及旧仓。
4. 可失败判据：默认不安装Bindings；显式新profile得到具名受控Bindings；缺引用、未知字段、重复目标/服务对、无v1声明、配置引用错误须拒绝；不能用测试Bean替生产装配。候选中实际源码、构建输入、JAR及内嵌依赖、配置、launcher与manifest必须一致，否则不得签制品。
5. 直接回归：新增部署装配正负控，必要S透明caller/Root SDK/装配合同；S新装配影响后续候选及必要银行回归，扩大理由为真实生产装配变化。R135源码未变的已闭目标不因文档更新重跑；候选既定fresh构建质量门保留。
6. 原生准出：新自有候选、配置和数据下完成受限确认/取消、实际body/钱/Core/Outbox及既定原生门后才可签native；136制品结论不替代这些门。
7. 停止点：当前候选制品及配置可审查；原生与资金窗口另记实际run，不操作旧pending、不改旧manifest、现役实例或数据。缺必要来源如实保留，不降断言。

## 用例、profile、资源与集合

- 用例：P02受限转账确认/取消，以及119 B118-044当前T6链路。准备的profile为既有consumer-restricted-recovery-v1、bank-trace-root-fact-binding-v1与本轮显式durable-push部署配置的组合；保留Core/资金许可及原money profile，不沿用旧pending。
- 业务服务：以当前S银行POM核定的intent、balance、transfer、wealth-advisor、wealth-purchase、general-assistant六个runtime；这不是全项目永久六支范围。W上游八runtime另属其POM范围，不缩成六支。
- 依赖/辅助：当前平台backend、mobile UI、observability UI、gateway、collector、mock reranker、自有Redis及既有launcher；辅助进程单列，不计业务runtime。冻结前逐项固定实际路径与哈希。
- launcher：沿当前consumer-native及recovery/trace overlay，六业务角色完整选择；verify-only先验。durable-push显式enabled、bindings-ref、角色/requireCallback、受控peer/协议/密钥环境变量引用由本轮部署配置提供，默认配置不启用。
- 冻结：六fat JAR、关键内嵌R/S/Core/A1依赖、当前backend、两个UI构建、gateway/collector/reranker与launcher/配置输入。真实复制到 `tmp/test/releases/<releaseId>/`，create-only；公开manifest另存本轮精选证据，不包含秘密。数据/日志/临时文件在独立run目录。

## 最小适配设计与测试方案

S ext新增默认关闭的部署自动装配，排在R A2AAutoConfiguration之前；既有bank-common不引入Runtime App依赖。受信任的Spring部署属性绑定目标、Domain、Peer、v1协议和环境变量名称，转换成现有DurablePushBindings及PushKeyProvider.environment。适配器不创造密钥、不选业务许可、不改网络payload、不开始worker；真实prepare/start/ready/close由原R生命周期完成。

绑定使用独立前缀和严格未知字段检查；显式开启必须与R durable-push开关及指定bean引用一致。重复目标/服务对、空集合或非v1协议均拒绝。密钥值只从受控环境引用解析，绝不写入配置属性、报告或异常。注册/关闭默认、有效装配、引用错配、坏配置和环境引用拒绝为直接测试；首个注册缺口先运行失败断言，再补生产代码。已有组件首跑绿合法，不修改生产制造失败。

## 可复用与未完成

可复用：135源/组件与当前银行合同报告及原件；M38仅其原版本N01–N05，不能签当前候选。旧candidate工具固定旧support并创建worktree，须先修正或使用create-only真实源码快照入口。

允许：本计划、新增S部署适配及直接测试、W候选工具与其合同测试、本轮独占快照/缓存/输出/证据。禁止：用户AGENTS/.cursor暂存或覆盖、Core/UI/gateway功能改动、共享仓写入、旧数据及旧manifest变更、自动合并/push、新Agent/worktree。

当前：定位/准备进行中；装配测试、候选构建/冻结、native均NOT_RUN。正式账本保持94：85 PASS / 2 FAIL / 6 NOT_RUN / 1 SKIP，AGT-020 WAITING_SOURCE，目录发布延期。

## 装配前置回执

S已限定提交 `2fbbe3f5dbb532301a9c94c6bf1dfef67e22feb9`，3件（1生产类、1测试类、1自动装配注册资源）。R/Core/UI未改。注册缺口首跑1项FAIL、actual1、54.112663秒；补齐后目标9项PASS、actual0、133.071874秒。最终相关同源fresh18类125项，零F/E/SKIP、actual0、186.032804秒；6426源文件、5202依赖文件首尾相同，自有进程离场。原件在 `D:/GitHub/closures/r37-p02-sdk-durability-1102/p136-1104/` 的registration-red、deployment-target、solution-related-fresh。加载原件使用class-origins.json.deployment.json及既有caller/root-sdk后缀，不把runner摘要中的null当成无加载证据。

候选工具改造对应原准出：snapshot模式真实复制R/S/Core、不新增worktree；保留用户规则的首尾SHA而不暂存；旧模式兼容但本轮不调用。当前平台在原五阶段之后、冻结之前fresh构建，完整复制两个UI的构建资产、预览运行依赖及Node执行文件，原生控制器仅在明确frozen-build模式选择构建资产入口，旧候选选择保持原样。现有UI代理语义和功能源码不改；部署入口不加载源码配置或.env，不重建、不写冻结资产，运行缓存/数据留自有目录。首批工具相关66项及UI传输1项已通过，后续以稳定源最终回执为准。

扩大理由：新S部署装配及当前候选实际输入不同于M38；必须走既定新候选fresh质量门并验证真实打包、依赖/资源装载。135的同源R组件和银行矩阵保留其范围，不签新启用profile/native。候选构建与冻结仍未完成，正式净变化0。


## 第一次候选构建失败与处置

W工具源3e8efe01344cbfa3ff4a953a615461af6ad084f3，S生产装配2fbbe3f5。create-only准备actual0、325.469秒，根D:/GitHub/closures/j136-1104。Runtime独立完整阶段actual0、1425.172秒，2411项零F/E/11SKIP（spec121、common88含2SKIP、agentcore215含5SKIP、app1987含4SKIP）；跳过为6项JDK17虚线程、4项Docker Redis IT、1项缺外部MCP server-path，条件原样保留。

S完整模块首跑912项1FAIL/0ERROR/4SKIP，actual1；整体候选流程actual1、1715.609秒，A1/银行/平台/冻结未执行。失败为DurablePushRootSdkAssemblyTest普通Root正控，SDK返回FAILED，栈定位TerminalDeliveryEventQueue.bind第85行等待超时。原件在该根evidence/ext及temp/junit-11645667194881993950，未覆盖。原AOF的WORKING事件时间19:15:30.7469499Z，按TTL7200秒和PXAT还原持久落点19:15:32.787Z；独立SQLite原行为PENDING/TURN_FAILED。原Full在状态断言处中止，未单独记录handler.calls，不把后续负控计数冒充该次观察。

补受控延迟：真实SDK WORKING CAS成功、独立raw store读回WORKING后，仅延迟其返回2200毫秒；2000预算生产拒绝、body0、原Outbox TURN_FAILED；5000预算生产完成、body1、原Outbox TURN_COMPLETED。目标2及加强后完整两类15项均actual0、零F/E/SKIP，原件p136-1104/root-bootstrap-delay-controls及root-bootstrap-fixture-final-target。S仅测试提交13030d858（完整SHA按新源锁），装配/Outbox正控显式5000，2秒负控保留；R生产默认2000与durability门不改。

下一尝试必须完整重跑S及所有未执行阶段，绝不复用失败S Full加定向绿。Runtime为已独立成功且不依赖S的完整子门：先严格核相同R/Core源、实际classpath依赖、工具、原命令/真实exit/XML/源首尾、已退出进程及class/JAR字节，合格才可真实复制复用；复用记录明确原时间窗与新复制时间，不声称新执行或原整体候选已通过。任何不满足即不得复用。新根D:/GitHub/closures/j136b-1104、新源快照及S fresh输出，不修改第一次preflight/manifest/Full原件。后续原生和资金门保持独立，尚未启用。


## 第二次候选平台Full失败与下一次范围

j136b-1104五个Java子门：Runtime复用原完整2411项（0F/E、11SKIP）；S完整914项（0F/E、4SKIP）；bank-common35、A1 382、six-suts64均0F/E/SKIP、真实exit0。平台后端完整1771项，3FAIL/5ERROR/20SKIP，真实exit1；整个命令2026-11-03T19:58:14.690333Z至20:27:22.129673Z，1747.438秒；observer-3所属299进程均已离场。旧summary保留complete:false，未冻结。

缺输入包括当前Collector与Prometheus配置、权威指标工作簿、实际上游固定遥测清单和固定92afed9 schema对象。修复快照输入，历史schema仍用原硬编码SHA校验；仅测试允许显式已导出的原Git blob，不增加新Git目录，不读写现役DB。上游清单只读实际文件，绑定SHA/commit/blob，沿原显式清单属性；不能据此签AGT-020。另一个FAIL为后端仍固定8条、当前A1已实际输出9个唯一场景，新增source-think-local-stream。测试同步完整场景身份、THINK/BODY顺序、WAITING_SOURCE/NO_EXTENSION及正文脱敏断言，仍验证真实HTTP入库/重启/授权/幂等，未修改生产实现。

裁决：不事后补造已失败流水线的producer output-attestation。j136b在平台失败前未到达该采集点；第三次使用新根j136c-1104及当前源码完整运行最终流水线。R复用仍按原严格独立整门资格；S/A1/银行的整体fresh虽已绿，此次重跑理由是完成现行producer的同源输出基准与最终整流水线门，不拼失败Full加定向绿。先跑上述失败点直接回归，再重跑完整后端Full。native与资金仍NOT_RUN。


直接回归：j136-target-1104真实create-only工作字节副本，backend全部main/test源码重编；6个失败相关类共50项、0F/E/SKIP、actual0。真实输入首尾一致，原件evidence/actual-exit.json、result.json和xml。另核旧consumer launcher要求Git工作树，本轮snapshot无.git必然拒绝；增加显式snapshot来源锁（preflight真实复制入release/source-lock.json、SHA写baseline），逐份校验R/S/Core完整源码字节及commit绑定，旧worktree模式保持原Git校验。来源锁或源码被改须拒绝，不创建新Git目录，不声称这是运行加载证明。新门对应原§5.2/5.4和原launcher来源校验，非新增验收范围。工具对应目标先红缺verify_sources，再绿。


## 第三次候选后置依赖拒绝与严格整门复用

W164a977源的j136c-1104整体actual1，20:44:36.913156Z至21:16:16.216930Z，1899.297秒；observer-4共324条观察、离场0存活。R原整门复用、S914、common35、A1 382、six-suts64均独立完整通过；backend完整1771项0F/E/20SKIP、actual0、1206.766秒，真实post-Full JAR/722 class-resource/96内嵌依赖SHA和完整XML已由原producer保存；两UI build也均actual0。整体在UI后verify_inputs以PLATFORM_DEPENDENCY_SNAPSHOT_DRIFT拒绝，未冻结，不改旧summary。

原件platform-c-dependency-drift.json只显示mobile两个文件变化：.cache/tsc-node/tsconfig.node.tsbuildinfo及.cache/tsc-node/vite.config.js。当前已锁定tsconfig.node.json明确composite、outDir及tsBuildInfoFile均指向node_modules/.cache/tsc-node，include仅vite.config.ts；build明确tsc -b后vite build。官方TypeScript文档亦将tsbuildinfo定义为编译缓存；不能把这一个已声明生成目录混作不可变依赖，也不能宽泛排除全部.cache。修复：原Node依赖树仍完整首尾核验；仅此声明目录不复制进新snapshot，库payload的完整文件集及SHA仍须相同，非声明目录新增/改动均拒绝；新UI须真正fresh生成编译输出并另记SHA。不改UI/gateway功能源码。

裁决：允许新producer根j136d-1104严格核定复用C的成功完整Java/Backend门及同字节产物，R仍独立核原Runtime门。生产Java、完整POM/资源/fixture、实际classpath JAR、Java/Maven/Redis及Core源未变；C的backend已在失败前留下真实post-Full制品基准。因此不重跑未受TypeScript输出分类影响的后端20分钟Full，也不重灌已闭源/组件。资格核验必须检查来源commit/工作字节、真实整门命令（不能带定向/skip）、exit/cleanup/进程birth、源首尾、完整XML/日志、实际依赖和主class/JAR/内嵌依赖；任一变化不得复用。复制必须create-only真实副本。保留原执行时间与C整体FAIL，D记录新的复用核定和自身producer输出基准，绝不事后伪造C缺失的global attestation。新UI完整fresh及最后复制/读回/原consumer门仍须执行，不能用失败S/Backend Full或定向绿拼签。

来源：https://www.typescriptlang.org/tsconfig/tsBuildInfoFile.html 及 https://www.typescriptlang.org/tsconfig/outDir.html 。负控：源码/原XML/真实exit/依赖库被改须拒绝；已声明编译输出缺席旧snapshot并重生成合法。候选/原生/正式状态仍未签，账本94不变。


第四次准备j136d-1104实际已于21:48:11.061216Z正常完成，actual0，468.641秒（开始21:40:22.427085Z）；计划终止时PID已自然退出，NoSuchProcess发生在terminate之前，未执行终止，不写成中止。完整复用资格首次通过，原执行门和产物均仍来自C/A，不增加测试执行次数。发现新资格工具对跨XML重复classpath JAR重复读SHA，测试两份XML同一Jar实际读2次先红；按同一次核验内规范路径去重后1次，所有源/依赖/前后核定判据仍在。只改资格工具与直接测试，不改生产、POM、UI、旧回执。为锁定新工具，使用新E准备根j136e-1104，复用D已合格私仓字节及C成功完整门；D原preflight/actual0保留，不改旧source锁。


## E完整输入基准与原certify门恢复

E准备actual0/374.125秒，21:51:32.151969Z..21:57:46.265196Z。E producer21:59:20.599538Z..22:07:18.284580Z，actual1/477.688秒；source/依赖首尾和当前平台后置核验已通过，两UI无旧tsc缓存完整构建actual0（mobile3资产、3声明编译输出；obs46资产）。五整门/后端按真实原时间窗复用。E已真实采集after-five-successful-fresh-stages-before-freeze基准：output-attestation.json SHA256为2f3ab6a0ec49f51be80bd5317f2014a1b448b46008dfdd01aeffd9d4107b9d91；原summary平台/source-after/完整阶段回执均在。最终因外部release路径缺父目录而FileNotFound，freezer未创建release，observer5共39条/alive0。E整体1保留，不回改。

沿现有certify入口补当前snapshot合同，不造并行签收口径：保持必须存在原producer基准并逐文件核字节；补齐当前Runtime五个必要suite与S具名部署suite（旧worktree模式仍原合同）；仅允许已提交的验证器和文档变更，生产变更必须拒绝，用户规则原SHA仍保留。snapshot必须引用E实际当前platform，真实复制UI资产及运行依赖；不退用M38的旧平台/UI。补release父目录准备，目标目录仍create-only拒覆盖。独立certification-summary记录原E pipelineComplete:false、原summary/OAT SHA、compile/verification commit及本次完整命令/实际exit/起止/资源，不把校验证明当新测试或实际运行态。

直接负控先红：旧入口不支持snapshot必要suite参数、无验证器变更限定pin；补齐后对应29工具项绿。未补造C缺失基准；仅E已真实存在基准可进入此恢复门。artifact/native仍未签，等实际冻结及原consumer.verify-only回执。


## 136基础制品子门限定收官

136基础制品子门限定PASS：release jiuwen-p02-136-1104，同源certify actual0/470.469秒，原consumer.verify-only actual0/7.969秒、资源离场；R完整2411复用原A，S914/common35/A1 382/六SUT64/backend完整1771复用成功C整门与同字节产物，跳过11/4/20逐项保留。E两UI无旧tsc缓存fresh、当前后台/六fat JAR/关键内嵌依赖/24978 UI运行依赖/Node及完整support真实冻结。E原producer1和A/B/C失败不改写；原E真实OAT 2f3ab6a0...107b9d91用于独立certification，compile c68c0e9、verification 3d490b0分记。新durable启用profile、实际加载/native/B118-044后半与资金确认/取消仍NOT_RUN；正式94仍85 PASS/2 FAIL/6 NOT_RUN/1 SKIP，AGT-020 WAITING_SOURCE。

来源与完整原件见[136报告](../tests/observability/Jiuwen-Java高码-136-当前闭包候选装配与冻结报告-1104.md)及evidence/jiuwen-p02-136-1104；原始closures/制品/数据库未获清理授权。工具源码之外未改UI/gateway功能或资金许可；无新Agent/worktree/push/自动合并。后续唯一下一步：独立137固定启用部署profile/实际资源与源锁，补受控durable配置及必要launcher输入；影响制品则另建release，随后新自有窗口做原生和受限确认/取消真实body/钱/Core/Outbox证据，不触旧pending。
