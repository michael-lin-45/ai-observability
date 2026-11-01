# Jiuwen Java高码接力实施与验收计划（1026）

> 1027现行入口：正式94已为84/3/6/1，原16闭7余9。后续按《Jiuwen-Java高码-剩余九案-分包实施计划-1027》及79剩余九案详设、65项N9测试执行；本文82/4/7/1与剩11段落为历史，已证据不重做。

**现行接续：以本件§13及《七轮取消出口与恢复复审》为准；Ext失败传播原生正证据保留，取消先核真实wire输出，禁止无证A2A入口初始化/重冻结。**

**十二轮复审现行：执行顺序与状态以§9和专门复审报告为准；本计划此前“93可准出、只剩重启、取消可选”等引用不得据过程报告直接成立。正式94仍82/4/7/1。**

## 1. 当前结论与唯一入口

承接1024总方案§5.6。本次按用户要求停止新增施工并交接；先读00索引，再读本计划、1026生产装配实跑报告和剩余十一案补测用例。历史1022、1023记录保留，不作为当前源码或服务状态。

原16案已关闭5案：GRF-01、GRF-05、GRF-07、GRF-10、SCT-13。正式94命令复算：82 PASS、4 FAIL、7 NOT_RUN、1 SKIP。本轮EVT-06由NOT_RUN改FAIL；剩余11案中没有新增PASS；余额整链已真跑，但不能替代SCT-03的指标子门或其他失败/恢复判据。26专项、80/229不变。

这不是从零重做：Workflow同构执行/因果/持久发布/真模/三视图已签；P161/T12、签名与恢复、平台接收和结果查询已有基础。最新问题主要是生产装配、部署profile与原生验收仍不一致，组件绿色曾掩盖这一差异。

## 2. 源码与制品锁

| 对象 | 当前位置/版本 | 注意 |
|---|---|---|
| 本轮主施工树 | C:/Users/Administrator/.codex/worktrees/jiuwen-integrated-1025/mobile-ai-bank-demo；分支codex/jiuwen-integrated-1025 | 继续在此施工；主仓dev-jiuwen既有WIP不清理、不整体覆盖 |
| 本轮最新源码修补 | 200fd14 | A1 required委托失败profile、修正HTTP夹具、启动器补projection-enabled；只有7项定向GREEN，尚未全量/安装/打包/原生复验 |
| 消费Core | D:/GitHub/closures/bank-result-consumer-1019/core；ac367478 | 坐标0.1.17-obs-bank-consumer-1；sourceVersion=0.1.16；本轮未改 |
| 消费Runtime | 同闭包runtime；872a192d | 生产签名装配及两项审核P1已修；844 tests/0F0E/22 skipped/135新XML/exit0 |
| 消费Solution | 同闭包solution；69031335f | 五叶子显式纳入既有ext；已clean构建六SUT |
| 旧closure/platform | bank-result-consumer-1019/platform | 不是当前统一平台源，禁止回到旧树继续改平台 |
| 当前运行后台 | fa20815；SHA f8482227de15aa419c3d36558e7e7fd33166909cc6146bcf9023b7480884302b | 9090，使用本轮自有历史H2副本；源码后续A1变化不等于后台要重打 |
| 当前已冻消费六包 | 战役consumer-deployment-freeze/sut-manifest-experiment.json | Runtime872a、Solution6903、A1输入平台60ac870；不含200fd14修补，不能用来签修后失败链 |
| Workflow | bank-workflow-1019/platform生产3ccfce0、测试8f7c233；Core308d7bb | 原版0.1.16，独立repository；不混消费Core，五案不重做 |

消费Core内嵌SHA必须为8b3028f01c1141ee33445df460b136d35eabe20587c2eb113e210ccf3577f390；Workflow原Core为106fd86ea6d73161248658b445aab6e01650755e54b7d3345c4df750ec07d16b。两者不是同一角色。所有构建继续私有repository，不写默认M2，不从旧target或热替换lib冒充新冻结。

## 3. 尚未完成的七个收口包

六个功能收口包对应11正式案；第七包F属于整项目准出，不在94分母内。

| 包 | 正式案 | 当前缺口 | 准出 |
|---|---|---|---|
| M1失败传播 | SCT-04、EVT-06 | 原生已登记余额叶子停机，业务对象FAILED/REMOTE_UNAVAILABLE，但根TURN_COMPLETED、UI COMPLETE；200fd14已定向修正，尚未新包真跑 | 根/Task/Outbox/Fact/API/Replay/UI错误同码；无假完成、无重复结算 |
| M2确认与恢复 | SCT-05、SCT-06 | 确认、取消、等待跨输入与真实重启；SCT05真实拒办来源仍缺 | 真实取消结构量、同操作身份、真实确认等待；拒办独立取证，不以D6取消代签 |
| M3计数与owner | SCT-03、EVT-10、EVT-12 | 余额真值已到Replay；工具目录/单owner Meter、五轮Span oracle及真实模型指标未完成 | 目录ID/单位/来源/消费者清楚，工具与模型计数/耗时区分，唯一owner逐轮对账 |
| M4思考回放 | SCT-08 | 原UI有真实THINK，可靠事件presentation目前null；生产自动配置仍四参factory，五参presentation能力未接 | 默认关的受信开关和真实时序/安全投影、Replay；TTFT缺源诚实，不保存完整内部推理 |
| M5交互与双栈 | SCT-14、FE-11 | 旧匿名事件已202隔离，不能算可信点击；签名产卡/点击/funnel与8080同数据双栈未真跑 | 真实可点击卡与binding、受权漏斗完整/缺步负控；同数据API和DOM对比 |
| M6升级 | CAR-11 | 有比选/快照/差分工具，完整升级、原生回归、回滚未签 | 已批准兼容整目录升级，扫描、完整差异、复跑与回滚；不抽文件，不只证明脚本能发现差异 |
| M7终局F | 无新增正式编号 | 最终fresh、真实依赖/有效冷端性能、整包独立审核、启停/登录/验证/回退手册 | 源码/制品/进程/数据/DOM锁一致；逐案报告与条件门明确 |

SCT-07继续SKIP。SCT-05拒办源、SCT-03目录是局部条件门，不阻塞M1/M4/M5等。无预先承诺全部11本地可清零；确认源缺失和目录选择应给证据后再裁决。

## 4. 接力第一包：立即执行，避免再拆成getter级任务

### 4.1 先保全与核对

读取战役 progress.md、native-profile-green.log、deployment-final-fresh-xml/summary.json和本计划。核git状态与实际进程；本次定向Maven已实际exit0，没有待接续的构建。所有代码改动已提交200fd14；文档由本交接批另提交。用户允许服务协调，仍须核PID/端口/启动时间/制品，勿杀Codex工具进程。

### 4.2 收完200fd14，不重写已绿基础

真实业务故障根因：Runtime对真实委托产出tool_name=a2a_delegate，原A1部署profile仅登记query_balance等三个本地工具。旧HTTP纵切片把委托名写成query_balance，误盖缺口。现只增加a2a_delegate的required失败策略且只接受REMOTE_ERROR_CODE，不将其加入本地工具成功/receipt白名单；未知工具、坏签名和业务取消仍不升级根失败。

已证：原生失败保留；6项policy+1项真HTTP纵切片，RED两失败→GREEN7/7。仍需：

1. 在原HTTP纵切片新增source-transport-down-stream，实际使用a2a_delegate，保留query腿。现测试循环八场景，停机腿仍只有query；加stream后更新所有总数断言/源事件清单，不能只改循环。断根FAILED、真实码、单Outbox/回执、无COMPLETE/无假成功。
2. 以生产BankBusinessResultCaptureFactory为profile，覆盖optional失败不杀根、同操作重试成功恢复、其他操作成功不掩失败、UNKNOWN/坏MAC无失败候选、取消非根失败、a2a_delegate的本地TOOL_CODE不采信。
3. 开启vertical条件执行A1全量clean install并读实际退出/XML；本次仅7定向，不冒称全量。若改Runtime才补其对应fresh；不重复已绿844或前端1024而不解决新问题。
4. 源提交后clean重打六SUT，冻结到新目录（如consumer-profile-freeze-1026），不得覆盖当前两套旧冻结。六包要内嵌新A1；逐包核Core、Runtime/ext/A1私有库SHA、精确六模块、角色、源提交及凭据。
5. 新窗口跑原UI余额成功+注册后真实停叶子失败，Outbox→Inbox/Fact SQL→授权API→原Replay/三视图/日志逐行核；再按原判据决定EVT06/SCT04。对停机有失败对象但根完成必须继续判失败。

已有可复跑入口：

~~~powershell
powershell -NoProfile -File D:/GitHub/mobile-ai-bank-demo/tmp/test/jiuwen-workflow-repair-20261025/test-native-profile.ps1 -Label handoff-full -Full
powershell -NoProfile -File D:/GitHub/mobile-ai-bank-demo/tmp/test/jiuwen-workflow-repair-20261025/build-deployment-suts.ps1 -Phase package
~~~

第一条clean install含vertical开关，第二条-DskipTests只证明构建。这些是本轮临时执行器，最终可重复测试/运维入口应按仓约定提升到test或scripts。正式冻结用solution/scripts/baseline-acceptance现有生成器/校验器；战役deployment_freeze_consumer_suts.py硬编码输出为旧目录，必须先改成新目录副本，不能直接覆盖。

生产启动器为主施工树 scripts/observability/start-jiuwen-consumer-native.py；传新manifest、独立data-dir、closure-root及vault-root。它核精确六包/当前源/内外SHA，再直接java -jar；默认模型qwen3.7-flash-2026-07-15，mock仅reranker。开source时根必须同时启用business-result、projection-enabled、input-turn和唯一session-events；叶子明确session-events=false。密钥仅受控环境/私有文件，不经命令行；token/账号沿用权威库。新轮次新sid，原数据和失败证据保留。

### 4.3 同一稳定窗口集中收M2–M5

先核每个待办的真实生产装配，尤其presentation五参factory、Meter exporter、可信产卡binding。缺口先补设计/负控/代码，再同窗口合跑余额、停机、确认/取消/等待/重启、五轮owner与指标、THINK、点击漏斗及8080对照。不要继续只复跑旧validator/mapper基线，不用合成ToolSpan或夹具receipt签原生案。Redis门在新Runtime默认fresh中有条件跳过，需有界自有真实Redis窗口启用原测试，不能称844全绿已覆盖。

## 5. 测试与方案完整性要求

详细补测见《Jiuwen-Java高码-剩余十一案补测用例-1026》。测试要标来源（组件/真实HTTP/真实存储重启/模型/原UI/正式案），记录期望与实际、退出码、新XML、角色锁与source SHA。失败、SKIP、休眠污染样本都保留；有值证据与真实TTFT来源分开。

尚须核对但不先当已证缺陷：wealth-advisor/purchase/general资源名是否已在本轮系统注册并可解析；不能给UNKNOWN授业务权限。银行日志仍有上游演示认证/完整请求观察文本，不能原样提升仓库，真实秘密扫描通过也不等于日志治理签收。异步子run时序提示不得靠拉长父耗时消除。

## 6. 服务与数据库：交接时刻

| 服务 | 状态 | 说明 |
|---|---|---|
| 平台9090/8765、Collector4317/4318 | 运行且核自有六角色身份通过 | backend PID31464/fa20815；管理9092同进程 |
| Workflow18411/18410/原UI18477 | 运行 | 已签五图；本批未重跑既有两轮模型 |
| 新银行六Java18200–18205及reranker18099 | 已停 | 本轮故障/修补为释放资源主动停自有进程；不能说高码银行当前可直接验 |
| 银行gateway18310、原UI18478 | 运行但Java上游已停 | 先新包恢复Java后再操作；不要据前端端口可达称业务就绪 |

实际PID以战役native/owned-processes.json、consumer-native/owned-processes.json及stopped-before-profile-fix.json核对，不盲用文档PID。主共享库 D:/GitHub/mobile-ai-bank-demo/observability/backend/data/observability.mv.db 未改；当前9090用战役native/db/observability副本，已有备份，不重置密码/ACL/业务事实。新银行的outbox、5对HMAC、坏例和成功例均保留在consumer-native。不要删除或把私有key文件放入提交。

## 7. 证据与复用

战役根：D:/GitHub/mobile-ai-bank-demo/tmp/test/jiuwen-workflow-repair-20261025。

- 五图：1025实连报告§12、workflow-case-oracles、GRF07精确三元组读回/SQL及原UI截图，正式已签不重做。
- 生产装配：deployment-review-red/green、deployment-runtime-final-fresh.log及135新XML、consumer-deployment-freeze，Runtime及Solution源码已提交。
- 原余额成功：consumer-native/balance-mobile-input.json、balance-native-wire、balance-root-outbox与root-outbox-after-projection、balance-session-api、balance-trace-api、balance-replay-dom/截图。
- 停叶子失败：consumer-native/stopped-leaf-*；event 22e0e6538fa7faf019dc3a1adea1270728429f6d51ab1898d6e748692195dc3e。旧包真实误完成证据不能改写。
- 最新修补：native-profile-red-unit.log、native-profile-red-http.log、native-profile-green.log。后者真实7/7，无skip；本批未安装新A1，未新包原生复验。
- 首次漏projection开关保留balance-without-projection-flag；浏览器初次helper误把生产/obs前缀用于本地Vite导致首页回落，已按实际/session路由修正并只读复验，没有为此改前端或重跑模型。

## 8. 可直接下发的短提示词

### 总体接力

~~~text
按00和《Jiuwen-Java高码-接力实施与验收计划-1026》接手，在jiuwen-integrated-1025施工，先核200fd14及两闭包/实际服务状态。先收M1：补停机流式负控→A1全量→新六包冻结→原UI停叶子整链；再同窗口合跑M2–M5，之后M6/F。五图已签不重做，P161/T12不重写。逐案按1026补测表取证回写94，保留真实拒办/目录局部门。可自主协调服务，保共享库/凭据/旧证据，不按模块绿预签。
~~~

### 业务接力

~~~text
按1026计划§4.2和补测BR-01..08收200fd14，重点真实a2a_delegate停机根FAILED/UI ERROR/同原码、确认取消恢复。当前六Java已停，旧manifest不含新A1。补stream停机后全量、clean冻新包再原UI取证；只在重大合同选择时问，不停在组件绿。
~~~

### 公共能力与交付接力

~~~text
按1026计划M3–M7和对应补测表，先核生产Meter/presentation/可信点击装配，再复用稳定原生窗口合验五轮Span与指标、THINK回放、签名卡片漏斗和8080同数据。升级整目录单列回归/回滚；最后fresh、有效冷端性能、独立整包审核及手册。保留缺源与条件门，不用匿名202或旧基线签通过。
~~~


## 9. 十二轮复审后现行执行方案（覆盖旧进度，不撤销有效证据）

以《Jiuwen-Java高码-十二轮实施复审-1026》RV26-01..09为准。正式82/4/7/1不变，原16闭5余11。M1普通停机、M2确认通过、M4真实摘要回放有效；M2取消不能PASS，确认等待实际null，普通重启新会话不等于活动Task恢复。旧段落所列六Java已停仅为上次交接快照；本次只读端口检查transfer18202仍停、其他五银行Java在线，Workflow三口未监听。当前后台b0944c0f不是旧fa20815，须重新锁实际源/制品/数据库，不据旧PID启停。

### 9.1 先做一个确定性修复包，再一次冻结/原生窗口

1. 给gateway新error分支加畸形failure/code、任意error文案、重复终态负控；outcomeReason保留既有受控枚举，真实失败码放已批准字段，并同步原UI类型，不以可显示代合同通过。
2. 复现真实确认续接+停叶子：使用真实ExtHandler/原IntentRoutingRail/SDK、模型桩和已登记dispatch。记录各边界的turn/Task/batch/operation、member状态、capture/context存在性和冻结先后，不预塞受信结果。先让相同失败稳定RED，再按证据决定修Runtime批聚合携带、resume请求拷贝还是另一路inline桥。
3. 不直接给ObservedConfirmationRail增加a2a_delegate raw-Map分支：它当前在叶子确认前路径，不持有根调度身份；仅REMOTE前缀也不能授予REMOTE_ERROR_CODE来源。受信失败须来自原Runtime dispatch异常或验签结果，经已有server-only Context进根仲裁，保留原码和完整身份。
4. 取消是已批合同义务，不是新增强审批。原ConfirmationRail已返回精确CANCELLED，先定位为什么原pending取消没经过该轨/未保留post-state。保留确认词表、BankTools、根取消事件和取消率，不能从话术补取消。等待计时真实可得才计，缺起点继续缺源，不能把null签通过。
5. 对77e78a86新增catch，先补其独立故障测试再判断必要性；没有需要则分提交撤去，不把87基线绿当无害证明，不改已闭T12顺序。
6. 此包与M4可交错推进：M4加capture-on plain-body、两turn迟到/freeze隔离负控，复用已有真实THINK时序，独立核SCT08，不等拒办/指标目录。

### 9.2 新准出

定向失败先证→必要模块完整fresh→源提交→按不可变新目录冻结一版（包括Core/Runtime/Solution/平台A1、gateway和launcher）→原UI一次集中验证普通与确认续接停机、确认/真实取消/等待、恢复故障窗口。原业务操作与根dispatch身份分层；副作用可能已执行时沿EXECUTING/ABANDONED，不盲重跑。原失败记录保留，同一旧sid重发确认不自动等价于安全恢复。

冻结清单必须补当前A1的平台源提交；007541ce的harnessCommit不是替代。启动器开关WIP需核后单独提交，不能在源锁时掩去。后台当前为target中的b0944c0f，须保存不可变副本、实际源锁及启动数据源；不自动改运行实例。93项XML可保留，但MAVEN_EXIT为空的日志不算完整构建准出，补退出证据或在最终变化后补一次fresh。

### 9.3 其余包不等待无关门

M3保留五成功sid但重做参数/排除项记录；源导出span粒度与平台/传播链对账后才签owner，两个trace不是两个span。M5可信卡片点击及8080同数据、M6整目录升级继续独立进行。SCT05真实拒办与SCT03目录各保留局部门。最终F核全部实际运行角色及新后台影响面，保留历史五图，不无理由重跑模型。

### 9.4 可下发短提示词

按00、1026接力计划§9及《十二轮实施复审》修RV26-01..09。先做真实确认续接失败的确定性RED，按受信dispatch/验签结果补现有Context桥接；不要在leaf确认rail按REMOTE前缀造失败。同步修gateway枚举/畸形输入，取消按原合同补结构量。M4独立补plain-body/双turn迟到负控；确定性绿后一次fresh/完整源锁新冻结/原UI集中验收，再推M3/M5/M6/F。82/4/7/1逐案原判据回写；不改T12、词表、取消率或共享库。


## 10. 十三轮接续复审后现行施工（覆盖§9的错误进度解释）

以《十三轮接续复审》R27-01..08为准；82/4/7/1不变，原16闭5余11。当前测试红在claim前置，不是已复现业务失败；isResolved reset未被证明必要；取消原词表已在原ConfirmationRail，不能再设关键字/prompt审批二选一。

### 10.1 正确的故障复现与修法选择

1. 保存26f4d427及现有失败/XML，不按旧行号讲述新失败。把当前coordinator用例标夹具未完成；修工具名与profile一致，不手工申请根resume许可来替代用户确认投递。
2. 优先在现有A2AEnabledServeOrchestrator测试设施造两次外部输入。第一次通过真实协调器/Caller返回INPUT_REQUIRED；第二次用户确认进入query或streamQuery，确认消息交给同一pending成员时Caller的第二次调用failedFuture(ConnectException)。在测试末断Caller次数=2、第二次请求带原remoteTaskId/正确toolCallId，不需要IDE、真模型或先造HTTP服务器。
3. 严格区分外部确认与内部根续跑：WAITING_INPUT先恢复远端成员；产出结果后才READY_TO_RESUME→admitContinuation→内部Handler。metadata guard保持，不能删以绕路。各边界断言shadow状态、member状态/category、dispatchOperationId、capture/context存在性、冻结前后摘要；不输出真实业务内容。
4. 轻量链可定位边界，但其mock Handler不能签原bank rail。随后用真实ExtHandler/原IntentRoutingRail/SDK+模型桩接同一故障输入，再复用HTTP纵切片叶子桩INPUT_REQUIRED模式及确定性停机。query/stream均应见失败先证；按首个真实丢失边界修受信Runtime/solution桥，禁止Map前缀赋予来源、禁止mock Member盖住目标行为。若轻量链已绿，向真实Handler层上移，不能硬造一个红。
5. 修后断根FAILED、真实码、单根Outbox/Fact、UI ERROR且无COMPLETE；非required/关闭profile/原成功/坏签名保持各自合同，不泛改intent-suite所有友好文案。两协调器、重复/迟到callback、原T12/fencing语义不回退。
6. reset和77e catch另各给独立失败场景/对照，不能靠M2红间接证明。restore新batch默认false；若没有同对象安全复用需求则分提交撤去reset。catch储存异常注入检查事实和shadow守恒；无必要则独立撤去。保留历史尝试，不能称无害。

### 10.2 原取消与M4独立收口

- 取消：原NEGATIVE集合不改。真实pending上下文经公开入口送“取消”，记录身份与原ConfirmationRail REJECTED post-state；断零资金执行、同一业务operation真实CANCELLED/CONFIRMATION_STATUS，根可以COMPLETED、不发运行取消。若未到叶子则修已有路由/恢复；若已到则修capture桥；不先新增关键词或改prompt。已完成后再取消只作反向，不代拒办。
- M4：保留0931b53c9的7项组件绿与原生正样本；补公开handler/真实boundary observer同sid A/B，A冻结/B活动时A迟到事件不得进B，A规范投影与Outbox不变，B自己的真事件可落。启用capture的plain-body经同条公开链只BODY无THINK，关态另证。按已有SCT08判据合并证据独立回写，不等M2全部通过、不新加真模性能门。
- gateway有效加固保留；补真实失败码集合与TS/nullable合同一致，原UI仓提交或精确补丁指纹必须进入最终源锁，不谎称d7f提交包含UI。

### 10.3 一次准出与后续包

定向正确失败→必要修复GREEN→相关层fresh与实际exit/XML→提交完整源→新不可变目录冻结六包/A1/runtime/ext/UI/gateway/launcher及实际backend→集中原生验普通/确认停机、原取消/等待/恢复/M4。现运行六包不自动包含新源提交。重启窗口采用可控故障点区分执行前/执行中/已执行未ACK；执行不明沿EXECUTING/ABANDONED处理，禁止盲重做资金工具。

M3、M5、M6继续各自既定方案，无模型/拒办/目录局部门以外不得虚构全局阻塞。每工作包交付端到端行为证据或明确外部缺项，不反复重复累计旧成果。F最后统一独立审核/94复算/回退手册，不无理由重复已签五图模型。

### 10.4 短下发提示词

按00、1026接力计划§10及《十三轮接续复审》执行。当前RED红在1108行claim前置，先按WAITING_INPUT→外部确认投叶子→结果齐备→根续跑顺序重建orchestrator两输入query/stream测试，再接真实ExtHandler/原rail/SDK，按首个证实的丢失边界修受信桥。不要放宽claim、删metadata guard、注入FAILED Member；isResolved reset和77e catch各补独立证据或分提交撤去。原取消沿已有ConfirmationRail补结构量；M4补同sid双turn真实观察器隔离并独立签收。确定性绿后一次fresh/完整源锁新冻结/原UI集中验，再推M3/M5/M6/F。82/4/7/1只按原案证据回写，保T12、词表、取消率、共享库。


## 11. 两阶段测试后接续：核实际根装配，禁止错翻案

以《两阶段测试与根装配复核》C28-01..05为准。966a两输入流式编排结果传递已证、reset/catch回退合理；不能扩成Runtime整体无缺陷。当前18200 PID31116已带business-result.enabled/projection-enabled=true，root jar有A1及两层自动配置imports，“只差加开关”尚未成立。

下一包：实际factory/Handler绑定→外部与内部请求capture/context/scope/profile→聚合后/冻结前失败候选，记录第一丢失边界；用真实ExtHandler/原rail+模型桩补query/stream确定性链，修已证点。M4补B活动未冻结时A迟到及公开Handler双turn；原pending取消仍按既定合同。生产变更后才一次必要fresh/完整角色源锁/不可变包/原UI集中验。

全量845/641（含4/7 skip）是有效运行，不是clean重新编译；源锁007541ce是legacy角色，当前A1/backend来自integration，须分角色和内嵌hash。Runtime主源等价只免对应代码重打，不自动免其他角色锁。UI两文件hash只锁契约补丁，不代表整棵dirty UI。

停叶失败首先审EVT06/SCT04，SCT04仍需Tool Span/Trace/Replay；不代SCT05拒办，不代SCT06取消/等待/恢复。82/4/7/1不变。

短提示词：按1026计划§11核根实际capture装配，别重复添加已有true开关。先真实Handler/原rail的query+stream确定性失败链定位factory/request/context/freeze第一丢失点，修后单根FAILED同码；补原取消及M4活动双turn。一次必要fresh和完整角色源锁后集中原UI验，按EVT06/SCT04、SCT06各自判据回写，SCT05缺源单挂。保T12、词表、取消率、共享库。


## 12. prepareTask与Ext覆盖链接续（覆盖第一/二轮根因推断）

以《prepareTask与Ext覆盖链复核》C29-01..05为准。efc父类提前准备capture的局部修复有效，但真实JiuwenCoreAgentExtHandler.prepareTask自己覆盖且不super，singleton直接空返回；本轮独立JVM证明base capture=true、Ext=false。不是锁定rail同步调用，更不能给A2ADelegateRail按raw Map增加来源。

先真实Ext单例及managed/hosted prepare RED→复用父类/幂等helper准备（请求准入后、聚合前）→生产query/stream两输入真实工厂/原rail→候选/冻结/单Outbox；测试不得预set capture或直接Failures.apply代替生产仲裁。保同sid忙拒、token所有权、准备失败释放本次资源、既有/恢复capture优先/恢复失败不造空。

最终定向绿后一次必要fresh、新不可变角色冻结、18210原UI及精确Tool Span/Trace/Replay；与18200共享transfer的停叶会影响两入口，记录时段。M4活动B及原取消继续，SCT05缺源不代签。正式82/4/7/1不变。短下发提示词见本轮复核§4。


## 13. Ext修复后取消出口收口（现行）

以《七轮取消出口与恢复复审》C30-01..06为准。原生rv26b1/rv26q1各两WAITING_USER+一FAILED/AVAILABLE/REMOTE_ERROR_CODE，SENT证据保留；rv26c1仍无结构量。新独立JVM已复现真实rail的confirmationDecision=REJECTED被codec拒绝，改合同CANCELLED同投影可编码。先修业务投影映射和跨模块测试，不能扩wire白名单。

A2AAgentExecutor实际调orchestrator，后者prepareTask；runnerSession在Agent/确认轨前执行。第七轮“没有prepare、取消轨先于runnerSession”的根因作废，暂停改A2A入口。Execution每bind新建，不允许为取消重写同Execution已冻签名；根缺签名不可凭话术/本地rail补叶取消。

下一包一体完成：真实rail取消→codec→Task签名→根验签/聚合RED/GREEN；非空真实captureSnapshot在prepare之后回灌的恢复检查（09612068只证手工capture+verifiedContext合并）；M4公开Handler双turn、SCT04精确Tool Span/Trace/Replay。取证比较完整身份/投影摘要，不只capture hash。新原生用新sid，旧rv26c1保留。

完成这些生产变化后一次必要fresh/角色源锁/不可变新包/原UI集中验，逐案签EVT06/SCT04、SCT06、SCT08；SCT05拒办单挂，M3/M5/M6/F继续。82/4/7/1不变。短提示词见本轮复审§8。

### 13.1 本批恢复顺序修正（施工记录）

真实Ext公开query两输入用例已在第二轮证实：prepareTask先新建空capture，resume后才回灌非空captureSnapshot，既有实例优先导致操作身份丢失。修法限定Runtime中立层：prepareTask前从本agent持久WAITING_INPUT shadow暂存server-only快照；校验shadow键、parentTaskId、batchId、父Task及conversation/context一致。已有活跃capture或快照优先，部署受信factory负责校验及恢复；不解析银行registry结构、不新建旁路工厂、不改原turn结算和执行许可。

验证包括真实非空registry/attempt/confirmation/claimed/frozen/accumulator恢复；无父Task、跨context、跨agent、错误parent、错误state不得提供快照；既有capture/快照不覆盖。query与stream共用prepare前置，分别由公开链与Runtime回归取证。取消出口已按REJECTED内部观察、CANCELLED业务协议修正，原生新sid三输入已见AVAILABLE/CANCELLED/CONFIRMATION_STATUS，不据此预签恢复整案。

独立复核补正：预取与resume实际读取之间必须绑定本次局部canonical shadow指纹，指纹不进协议/SPI/全局变量。仅父Task=INPUT_REQUIRED可预取；变化或删除、父Task失效时拒绝BUSINESS_RESULT_CAPTURE_STALE，Agent不得进入。四个真实Ext query/stream变更/删除负控先RED 4F后GREEN 4/4；正常两腿恢复2/2。M4公开链3/3为真实Ext+生产boundary+Outbox，迟到块在旧observer边界由测试tap注入，不扩称真实ReAct异步源故障。


## 1027本批收口与现行断点

以《Jiuwen-Java高码-取消出口与恢复顺序实施报告-1027》为准：取消映射8f66819、真实恢复/竞争用例5b6da27、Runtime115acd02、Solution50dd5aa37/cc96b1548。EVT-06普通/确认停叶原手机UI同码ERROR无COMPLETE；SCT-08公开Handler活动双turn/plain-body/off及新冻结原Replay整合签收。94命令复算84 PASS/3 FAIL/6 NOT_RUN/1 SKIP，原16闭7余9。上方82/4/7/1为历史阶段，保留旧证据。

取消第三轮已AVAILABLE/CANCELLED/CONFIRMATION_STATUS且无成功回执，SCT-06仍保留完整等待/活动Task恢复门。当前失败trace只证sub_agent.dispatch=ERROR，不是精确TOOL，SCT-04不签。SCT-05真实拒办/分类源单挂。下一批先核原DeepAgent结果应用的Tool Span，再推进SCT06、M3/M5/M6和F，不重做五图/Outbox。候选根18210+五叶18201–18205来自新冻结；原18200停止，18310/18311均指18210，原UI18478与平台/collector等共14口已核。backend同字节/原H2，UI dirty来源边界见源锁，不能冒称整包源码已冻结。
