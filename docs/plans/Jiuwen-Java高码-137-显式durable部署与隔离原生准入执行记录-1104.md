# Jiuwen Java高码137：显式durable部署与隔离原生准入执行记录（1104）

沿136基础候选继续，135/136既闭门不重做。137仅完成显式部署配置、完整隔离运行集合及无资金准入/必要查询，受限资金确认/取消另独立窗口；不把ready或query组件结果转签资金/Core或正式案。

## 七要素及允许范围

1. ID：137，消费119 T6及B118-044后半的部署前置；责任为框架适配/部署装配，不改Core或业务许可。
2. 源：W5033e844a3ef303a0ad96dc26bf46cec8885c50c，136 producer c68/verification3d；R f2222959896e59dfaf0dda63d391662c6b675ba3，S13030d858547decaf55580f33380f7188e614cf3（生产2fbbe3f5），Coreac36747815034ea49af25e66f4887544a9be3696，UIa62187c61de41743b73fe9dd460559f0af61ddb9。实际artifact/source锁以136报告及manifest为准。
3. 可失败判据：profile严格SHA/字段/完整角色与受控peer/epoch/环境引用；默认模式不启用；未知或重复端点/非loopback/遗留覆写拒绝；实际端口/进程/路径/加载与新冻结输入不符即拒绝。不得靠测试Bean装配生产、不用文本execute_transfer或HTTP200证明body。
4. 直接回归：部署profile/端口映射正负控，现有生命周期/控制/幂等启动回执与frozen UI代理语义；改必要部署helper按实际影响回归。Java/Core/backend/业务UI不改则不重复原完整模块Full，复用前核同字节与source/依赖。
5. 原生准出：新release与受控配置启动完整六SUT及平台/辅助；实际进程路径/classpath、外/内SHA、配置/完整命令（秘密受控引用）、起止/exit、ready和结束后制品未变/资源离场齐全。端口OPEN不代ready，ready不代真实query/stream/取消或资金。
6. 停止点：无资金准入及本单元真实查询边界；资金窗口未获本单元PASS，不向旧pending确认。必要来源缺失、大选型或真实数据迁移才对齐；已有继续授权不重问。
7. 允许：本计划、00/79/119/总用例及本轮报告，scripts/observability的部署入口/原生控制及frozen UI部署参数、对应test/observability合同；新137真实复制release、私有输出/日志/数据。禁止：用户规则、外包UI/gateway功能、R/S/Core生产、共享M2/外包私仓、旧manifest/旧数据、未知进程启停、Agent/worktree/push/自动合并。

## 用例、profile、资源与集合四事实

- 用例/profile：P02显式durable普通runtime部署及原生准入；本轮money disabled。Root intent为RECEIVER/ROOT，五Leaf为SENDER/SDK_ONLY；source system为mobile-bank-jiuwen-java，agent以实际spring.application.name和terminal-delivery.agent-id匹配，owner受控固定；realm和enableEpoch为本新运行签定的坐标，复跑保持同profile，新epoch不得扫旧输入。Root端每Leaf一个受控ServicePair，v1/回调URL/版本/独立request、receipt、authorization引用全部服务器配置确定，不从模型metadata选择。需对实际POM/YAML和R部署prepare入口逐项核验后实例化。
- 必需服务：intent、balance、transfer、wealth-advisor、wealth-purchase、general-assistant。辅助/依赖：backend、gateway、两UI、collector、Redis、mock reranker和controller分列。当前S银行POM为六runtime+common+acceptance；W上游另八runtime，不混淆验收集合。
- 端点：候选映射reranker18099，六SUT18200–18205，gateway18310，backend19090，collector14317/14318，mobile18478，obsUI18765，Redis16381；collector辅助19464/23133/18887，共17项。均loopback，不占bank-i18n的9090/4317/4318或现役5173；即时预检不等租约，启动前重查并绑定实际PID/birth。
- 冻结/启动：以136完整副本为来源，六fat JAR/关键库/backend/UI/runtime/工具字节未变则严格复用；新部署helper/profile影响制品须另建137 release与独立manifest，不改136。完整配置与source锁随新release固定；从冻结路径启动，缓存/DB/Outbox/AOF/日志/密钥在独立137数据目录，秘密不进报告/manifest。profile不能授予资金执行许可。

## 已核来源与实际差异

136已知恢复入口只接original-wait/Redis，未开启新durable目标。生产S已有默认关DeploymentAutoConfiguration；普通部署每进程仅一个Target，R按terminal-delivery.agent-id选择，必须terminal-delivery及recovery同时开启；Domain为realm/system/agent/owner/enableEpoch，Peer为受控回调/协议/凭据及密钥引用。先用该实际合同，不猜tenant字段或注测试Bean。

read-only资源快照2026-11-03T22:35:57.828705Z：bank-i18n collector PID20240 birth1793719962.0321016占4317/4318，Node20664占5173，Java20692占9090；命令仅记SHA及安全路径，未启停。原件tmp/test/p02-deployment-137-1104/preparation-resource-snapshot.json。选择端点的后续实际预检见selected-port-preflight.json；本轮尚未启动任何服务。

## 测试与执行状态（开工历史，以文末最终断点为准）

设计/定点来源核验进行中；工具回归/137新release/原生均NOT_RUN。后续实现先目标正负控，完整必要helper回归，冻结读回，再原生。端点参数仅部署适配，不接管UI/gateway功能。正式94=85PASS/2FAIL/6NOT_RUN/1SKIP、AGT-020 WAITING_SOURCE保持，目录发布延期。P03/P04/P11/P12/P08/P13不借本单元跨层签收。

补实测：原候选obsUI8765由PID8932占用，已核birth/exe/命令SHA，未启停；改18765后完整映射即时预检无冲突，见selected-port-preflight-2.json。原首次冲突记录不覆盖。各角色agent ID按actual-agent-identities.json实际Spring应用名确定，不能猜别名。


## 数据基线待对齐（不阻止独立部署工具）

现行native controller只接受已有H2副本，缺OWNED_DATABASE_COPY会拒绝。已沿M38原回执定位M35冷库D:/GitHub/closures/r37-c04-m35-native-1101/db/observability.mv.db，实际SHA仍e0cac6ccd0cd173587fa94e877b596bb971b8039e28b78a31554c997a765f114，当前Java open-files未观察到占用；未复制、未打开为数据库或迁移。M38 backend schema SHA9b50ac985a51089187d678ba8b776ffb4daad0adbd2a055b9988dedf390657f3，136为8be7e57cfc0c1a998f0245b8bc22f8024b197e180af8163df30c24fcaba4f831。

依主人“数据迁移才对齐”已异步询问：新建完全隔离H2测试库（推荐；不搬历史事实、不改旧认证）或对该冷库的新副本受控迁移。数据库初始化/复制/启动等待选择，不把超时当批准；端点、配置源锁与部署校验可独立继续。原件database-source-qualification.json。

部署细化：以普通生产Target而非测试Bean配置Root RECEIVER/ROOT、Leaf SENDER/SDK_ONLY，v1 Leaf->Root单向服务对；Root回调为Root实际HTTP端点/a2a/push-notifications/callback，按Leaf分开request/receipt/authorization引用，不共享明文。每进程单Target，local.agent匹配实际Spring应用名及terminal-delivery.agent-id，system/owner/enableEpoch与持久来源一致。严格启用terminal-delivery/recovery/durable-push/deployment并固定bindings-ref；默认关闭保持。输入durable等待预算显式5000ms（现行允许范围，理由为136已证冷路径2秒不稳定），不改R默认2000ms。所有新值和秘密来源必须先服务器侧固定，模型metadata不能选择。

端点映射随新manifest的SHA声明固定，只接受loopback端口、完整角色、范围及唯一性；新source-helper仅在有声明时使用，旧release保持原默认。UI预览只增加受控本地代理目标部署参数，不改功能源码；collector配置按新端点冻结，原库/旧服务不动。

## 1104准备阶段断点（历史，已由最终准备断点取代）

目标工具及相关回归Python55、Node2，全部actual0；仅工具合同PASS。详见docs/tests/observability/Jiuwen-Java高码-137-部署准备阶段回执-1104.md与精选原件jiuwen-p02-137-1104-preparation。未创建137release/密钥值或启动服务，旧136锁/用户规则未变。

定点读取实际冻结collector后发现14项映射尚缺三个辅助端点9464/13133/8887，均由bank-i18n PID20240占用；完整资源集合仍FAIL-OPEN，启动前须纳入声明和新隔离collector配置。Java仍有旧硬编码入口，须绑定136实际工具链；durable生成器尚未接入生产加载。上述缺口不可由当前工具绿覆盖。

数据库策略仍等待已提出的选择；本轮未复制/打开/迁移数据库。唯一下一步：落实数据基线并修正完整端点/Java/collector/受控durable加载，再新release/实际绑定与隔离原生。资金窗口仍独立NOT_RUN，不重做135/136。

## 1104最终准备断点（取代上一准备状态）

已补17项端点及collector辅助19464/23133/18887，预览即时无冲突；实际冻结collector validate0，配置保留处理器/认证引用/pipeline。snapshot Java按源锁实际路径与二进制SHA选择，版本命令0；新manifest的durable profile、generator、collector须同SHA受控绑定，资金仍false且互斥。

最终Python59/Node2 actual0；实际Spring离线六角色绑定0，篡改Root坐标负控1，24次关键class读回匹配136外/内JAR。只有组件绑定/准备PASS，完整Runtime/native/资金不转签。原55+2及14端点缺口记录保留为历史，现以137准备阶段回执和source-checkpoint-current为准。尚未创建137release/密钥值、打开数据库或启动137服务；七个离线探针结束，ownedJavaAlive为空。

唯一下一步为数据库策略选择后，新137冻结/实际加载/无资金原生窗口。旧数据与认证不改，现役owner不动，135/136不重做。

## 继续指令后的数据策略裁决与执行范围

主人继续指令后沿已推荐的新建完全隔离测试库方案推进。本计划已允许新137自有数据；新库只创建本轮测试身份/系统种子，不搬旧事实，也不改旧认证。此前把所有数据库动作均挂起是过宽解释，“迁移才对齐”仍约束旧库副本迁移；本轮没有迁移动作，不以等待时间当批准。

本次新增fresh开关仅允许数据目录内不存在的数据库，existing路径不接收bootstrap；启动前核全部17端点/冻结/source，bootstrap仅送新backend，不传播SUT。新库单进程访问不启AUTO_SERVER，避免额外H2监听；数据与日志在本轮自有目录，原库只读不打开。先目标负控/正控，再必要工具回归、完整新release、真实加载/ready/无资金query，按原停止点收尾。

## 137-A实际运行与137-B必要修正

新H2方案已获主人明确选择。137-A派生e266344，真实复制352.453秒、exit0，6 SUT/14辅助制品/49 UI资产/24978运行依赖；Java/backend/UI字节与136同源复用。native-01因错误vault根缺token在子服务启动前exit1，新库未建。native-02改既有D:/GitHub/mobile-ai-bank-demo凭据vault，模型base显式从当前W配置受控引用，原模型不改；模型可用性200只记独立检查。新库bootstrap/必改密码/新密码登录、后台公开health及六SUT readiness通过。

实际只读session7af312f8-31f0-4224-8d76-3ca3779dc005经UI代理/gateway/Root到wealth-advisor，HTTP200但SSE ERROR/UPSTREAM_ERROR；Leaf生产策略以-32602拒绝callbackUrl。本轮配置漏了callback-allowed-hosts，R默认拒绝loopback正常，不能归为R缺陷或放宽全局。A保留FAIL-OPEN，未向旧会话重发，13个自有子进程已按控制回执停止，supervisor操作性终止真实15；不改失败原件。

B仅补受控声明127.0.0.1（其余回环/非HTTP负控仍拒绝），受控环境/命令不能覆盖；现有离线生产绑定探针增加真实callback policy正负控，不注测试业务决定。另核A的reranker实际从已锁源码快照启动而非release支持目录，B改固定冻结路径；为原§5.4实际加载来源，B在每个Java incarnation启用独立class-load日志，重启不覆盖旧日志。两项只改部署helper，不改R/S/Core/业务UI/gateway源码。

B需新release及新数据/native-03完整重跑ready/query/加载/资源离场，不用A ready拼B定向绿。A原Leaf日志带测试鉴权字段，精选只取协议错误行/原件SHA，原始日志留自有受控输出，不复制明文凭据到报告。新库或旧账户均无迁移；正式94、AGT-020及资金NOT_RUN不变。


## 137运行终点与138裁决

137已完成隔离原生运行记录但整体未准出：B部署/六SUT启动/24实际类加载/新库认证与注册PASS，同版本新身份非流式SDK后续COMPLETED；流式Leaf 779 artifact/282486字节触发128 KiB HOLD，Root未完成，CancelTask返回-32002；源事件两条DEAD/400，注册后新输入NOT_RUN。自有13进程已停止、17端点无监听、原owner未变。正式94及AGT-020/资金不变。

主人已明确选择138方案A：可信过程帧与完整业务结果归档分离，显式版本启用；128 KiB、未知BODY保留、默认旧行为及旧HOLD不改。唯一下一步先完成138接口/兼容测试设计，沿实际R闭包施工，再按影响范围fresh及新候选/native；不重做135/136，不自动签资金。

详[137报告](../tests/observability/Jiuwen-Java高码-137-隔离原生运行与超限遗留报告-1104.md)及[138方案](Jiuwen-Java高码-138-流式Task超限处置待裁决方案-1104.md)。 137-B manifest50488e06，部署源19954dc；不改原候选/失败回执，后续源变即新候选。
