# Jiuwen Workflow 执行、发布修复与原生实连（1025）

**1025末次正式状态：五图已完成原生逐案签收，94=82 PASS/3 FAIL/8 NOT_RUN/1 SKIP。** 详§12。下方77/3/13/1及“尚待”是此前阶段保留，不能覆盖本补记；十一DeepAgent/公共案及F整包继续，不宣称整体完成。

## 1. 结论与范围

按1024总方案§5实施W1/W2/W3，并完成统一平台上的第一批原生证据。正式94仍为77 PASS、3 FAIL、13 NOT_RUN、1 SKIP；本报告不以模块测试或两条成功输入批量关闭五图/十一业务案。

W1/W2的统一执行、实际交接因果、父子run隔离、账户/风险分支、单一可信输入边界、冻结全文后发布、ACK丢失恢复、revision回填和有界停止均已实现。W3已通过真实模型和原手机UI，进入平台事实、原API、结构树/瀑布/运行视图与Replay。C1、两线最终冻结及正式逐案总对账继续开放。

## 2. 源码与制品

Workflow隔离分支：`codex/jiuwen-workflow-repair-1025`；提交e4ee251、2cb1b7b、928f54a、3ccfce0。8f7c233仅补GRF-07测试入口的新命名空间及精确导出oracle。

Core锁308d7bb，原版0.1.16；Runtime5839b98；Solution98cb45619（包含已提交POM属性化）。三棵树未修改；仅Workflow私有repository解析，不覆盖默认M2。

本线原版Core制品SHA为`106fd86ea6d73161248658b445aab6e01650755e54b7d3345c4df750ec07d16b`，源码target、本线repository、运行fat jar内嵌三者相同。它与消费线基线的0a57fff1指纹分账，不能用另一线的制品指纹给本线签收。

运行Workflow服务从已提交3ccfce0树clean package，内嵌恰好一个`agent-core-java-0.1.16.jar`；外层SHA为`76947adec7df531fcd883040ac6217ffc702668e9b23dfe598d46025dad3ec53`。完整清单在本轮`workflow-artifact-manifest.json`。

统一平台检出在`C:/Users/Administrator/.codex/worktrees/jiuwen-integrated-1025/mobile-ai-bank-demo`，以消费平台007541c为基，保留业务结果/THINK/可信点击/字段治理，合入Workflow图视图eb151e1及本轮源码。生产集成提交5fb3b25；后续a6dc641仅增加对应GRF-07测试。未以Workflow旧平台覆盖消费平台后端/前端。

1025最终部署补记：平台源码推进至4de1d9e（字段投影及TTFT审核返修），103例fresh/package后已部署本轮副本，并完成真实API/三视图/两轮Replay及GRF-07再次回读。Backend SHA为`bcff05d655b32253a333841dc82490958d7d34e26219af1400ebff45053c7314`。上段5fb3b25指首次实连集成，不是最终后端制品。

## 3. 本批实际修复

| 部分 | 实现与验证 |
|---|---|
| 执行/因果 | 一个pipeline实际编译执行；每次节点执行独立ID；只接受真实token claim作为前驱；子图按run独立冻结、绑定真实父节点 |
| 业务分支 | 余额账户白名单、未知账户拒绝；风险R2/R3校验、真实产品过滤；不支持风险不执行工具；不改BankTools、不增加资金调用 |
| 图发布 | SQLite事务保存规范定义、运行请求、完整净化证据和摘要；恢复不重建执行；ACK必须有效；409为冲突；revision使用API响应；启动/停止与重试有界 |
| 原生Agent | 两只读Workflow工具；真实Core Model API；服务器固定模式；无工具/拒绝/提供商异常分别受控，不回落预设答案；最终展示实际工具结果 |
| 原生观测 | 复用OtelRailBinding和OtelJsonAgentHandler；无状态分发到请求租约；共享一个provider；并发UUID/session/turn/trace隔离，冲突不覆盖其他owner |
| 网关 | 独立审核发现60秒缓冲导致手机断流；修为默认210秒可配置预算、逐段SSE flush、头前504及头后传输错误；不伪造业务完成 |
| 可靠事件 | 实连准备发现旧路径错误；从`/api/v1/session-events`改为平台现行`/api/v1/sessions/events`；测试先证平台收到0条，再修到1条并使用真实ACK合同 |

## 4. 测试与审核证据

根目录：`D:/GitHub/mobile-ai-bank-demo/tmp/test/jiuwen-workflow-repair-20261025/`。

| 证据 | 结果/层级 |
|---|---|
| baseline-online.log | 原模块23/23；首次离线缺插件的失败保留，未作为产品失败 |
| fresh1-xml、fresh4-xml | W1/W2两次完整模块34/34、43/43，对应提交检查点 |
| w3-fresh3.log | 57/57，0失败/错误/跳过，实际Maven exit0 |
| event-route-red.log、event-route-green.log | 公开chat真实HTTP投递的路径RED→GREEN；不只检查本地Outbox |
| final-workflow-package.log | 最终生产树clean package；57/57，Maven exit0 |
| gateway_stream_test.py与原gateway_contract_test.py | 4条流式/超时控制及既有透传/拒绝/路由合同通过 |
| integrated-frontend-test.log | 118文件、1024/1024、exit0；初次无界并行因内存压力主动停止，原日志保留，重跑限定2 worker |
| integrated-frontend-build.log | build成功，exit0；chunk尺寸警告保留 |
| 独立只读源码审核 | 核源码/源锁/测试，发现网关P1并修复；不等同最终原生整包审核 |
| field-projection-combined-red.log | C1详情投影27例中3条实际RED，零时长/turn链接/安全定义均按预期暴露 |
| field-ttft-review-red.log、field-ttft-review-green.log | 独立审核P2转可执行负控：3条TTFT下界误升级RED；返修后相关47/47绿，数值/公式保持 |
| field-projection-final-fresh-package.log | 修正树4de1d9e，默认新时间戳目录；11 XML共103/103、0失败/错误/跳过，Maven exit0并package成功；不拿固定目录调试结果签收 |

## 5. 原手机UI真实模型与平台对账

模型`qwen3.7-flash-2026-07-15`，预检200，后续两次输入均用同一型号；非模型桩。凭据来自本地忽略配置，运行时只注入环境，不写报告/命令行/原始网络证据。

原手机UI18477→网关18410→Workflow18411；平台9090/8765、Collector4317。手机UI只读运行，未改其源码。

同会话`s9d45415bc4d9`：

| 原生输入 | 可核证据 |
|---|---|
| 查余额并推荐R2理财 | trace133780992303ebc48a988f7bda96258d；两个顶层run加一个子run；实际执行6/6/4节点；余额12800.5 CNY；理财仅稳盈90天/R2/2.8%；LLM Span2、Workflow Tool各1；平台共25 Span |
| 只查余额 | trace295ce316346809e12d12c91e5064638e；只增加余额run，6节点；无新增理财或子run；LLM Span2、Tool1；平台12 Span |

两个可信turn分别为771b0f80-b871-43f6-a262-1f6d56fc1c2f、dc603c1a-53c6-4a46-84b1-a41a29c4d46a。两条Outbox均SENT，平台恰好两条TURN_COMPLETED事实；不按多图增加输入轮。四条图发布记录均PUBLISHED；平台run/execution与本地冻结记录对应。UNKNOWN会话仍0。

精选截图：[手机两输入](evidence/jiuwen-workflow-native-1025/mobile-two-inputs.png)、[结构树与瀑布](evidence/jiuwen-workflow-native-1025/trace-initial.png)、[运行视图](evidence/jiuwen-workflow-native-1025/graph-view.png)、[原Replay](evidence/jiuwen-workflow-native-1025/replay.png)。完整当次原始证据仍留tmp/test，精选证据目录不含口令、cookie或认证状态。

既有jiuwen-admin账号登录200，未重置口令/ACL。原Session详情与Trace API均200；页面验证结构树、瀑布、16个实际节点的运行视图/单步、三图父子结构及原Replay。截图与DOM、API、SQL分别在native目录及native-platform-evidence.txt；登录不保存storageState/trace或密码。

## 6. 数据与运行边界

本次9090使用共享历史H2的**本轮自有副本**，不是共享库原件。离线复制时验证源文件大小/mtime稳定，并比较完整SHA；初始文件1662914560字节，清单native-db-copy.json。历史账号、授权及业务历史沿用副本；本轮未清库、未改共享数据、未重置任何账号。

当前运行资源、PID/日志/启动时间在native/owned-processes.json。仅本轮测试worker因资源竞争被停止；其他服务没有因为本批被无差别结束。后续共库正式部署仍须备份、角色制品核验和保库启停。

## 7. 本轮新发现及待完成

| 项 | 当前判断与下一步 |
|---|---|
| 原手机UI公共埋点500 | 已真实复现；匿名旧入口构造BusinessEvent未赋systemKey，但现行表为非空。不能把前端自报systemKey视作授权，也不能默认冒认mbank-demo。C1须按既有可信binding/隔离策略补真实HTTP库测试，先明确旧匿名链的兼容处理，再修，不以改DDL允许空值偷过 |
| 字段证据徽标 | C1已复现三条RED并修正turn traceId/duration/已安全解析定义。独立审核另发现TTFT下界误升级，a71a1e4未部署；补3条TTFT RED并移除本包TTFT升级，最终4de1d9e fresh103全绿并冻结。缺失/负数/敏感图不升级，不改公式；真实TTFT来源区分仍OPEN |
| 子图异步时序提示 | 当前真实child可能晚于父节点方法返回；页面出现“时钟疑似偏移”。需核原始纳秒及异步生命周期，再判断展示归因，不扩大父Span时长伪造同步执行 |
| GRF-07 | 本轮子门通过：投前SQL0；真实构建/执行/OTLP；15315字节定义在真实后端重启前后授权回读完全相同，SHA707d08da开头；普通超长属性带截断标记，匿名读取401。IT实际1/1、exit0；不代两业务图或完整五图签收 |
| 正式五图及十一案 | 逐行仍核原判据；消费六SUT最终冻结、公共owner/指标/THINK/点击/双栈/升级及最终整包审核继续总方案§5，不因本批成功样本清零 |

## 8. 接续顺序

先完成本轮GRF-07及重启回读索引、冻结证据与文档。随后集中处理C1的公共埋点和字段投影实际缺陷，复用已有消费结果/可信交互通道；合批跑消费六SUT与十一案。最后统一平台版本执行E1/F、回写正式账本并交付保库启停/验证/回退手册。需要真实拒办来源的SCT-05子门继续保持条件门，不用确认取消代签。


## 9. 消费六SUT新制品冻结（1025）

E1重新核对发现原清单仍是旧Core/Runtime/Solution引用，已保留历史版本，不能继续当当前制品证明。脚本提交solution `82e1d57e`：生成器取四棵干净树真实完整HEAD，源角色锁更新为已批准消费Core；启动入口纠正检出/私有仓路径。生成器源追溯2条测试先RED后GREEN。

七阶段私有仓顺序clean构建实际退出均0，使用skipTests只证明制品构建。六个SUT复制到target之外，不受后续重打覆盖。Core坐标为 `0.1.17-obs-bank-consumer-1`，sourceVersion为 `0.1.16`；Core SHA为 `8b3028f01c1141ee33445df460b136d35eabe20587c2eb113e210ccf3577f390`。Workflow原Core角色仍独立，不相互代用。

源输入：Core `ac367478`、Runtime `3a76e138`、solution `82e1d57e`、平台A1构建输入 `4de1d9e`。本批后续公共隔离改动不在这个A1制品里，也不改变A1源码；最终平台后端另有自己的提交/制品锁。

| 制品 | 外层SHA-256 |
|---|---|
| bank-intent-agent-runtime | `eab8b763a22356fa275f6761bff70ab96ddd45c5a68baafc55dd8be89b28024b` |
| bank-balance-agent-runtime | `bf74d74df609cdb11c21065d9864212c951b900af9ab6e40df69fe3bbeefb7fc` |
| bank-transfer-agent-runtime | `1c64f8c5d2e71ffb43809bbb09f2a62ff9d9804c9d3f2b704ce675d7bac6096d` |
| bank-wealth-advisor-agent-runtime | `422d1b17d7fdfee481caf7f0cb3fc1bd7a0844ea62ea256fb41b245a8ebb75ef` |
| bank-wealth-purchase-agent-runtime | `ba70ab7afd8a110c46a390b8e5c24837513cac83ca9b72aefeb90e37c0131a42` |
| bank-general-assistant-agent-runtime | `64a864214ffc9f5447de39fb280c368b2c774a508565ce41d4ab565255fa06c4` |

全部内嵌OpenJiuwen依赖逐件与本线私有仓比较相同；三个要求装配A1的叶子内嵌business-result也匹配。六包资源不含实际模型密钥/摄入token或检测到的明文key模式。独立validator及真实PowerShell入口VerifyOnly退出0；正确清单控制+错误角色/换键/缺项/多项/重复路径/非ZIP/外SHA/自报CoreSHA/源Core提交九拒绝均符合预期。

运行证据：`tmp/test/jiuwen-workflow-repair-20261025/consumer-freeze/` 的build-inputs、七份日志、sut-manifest-experiment、embedded-private-artifact-audit、adapter-audit、negative-control-results、resource-hygiene。这些是构建/准入证据，不是33例全绿、原生启动或正式94条签收；未重跑模型对照。


## 10. 旧匿名公共埋点隔离实装与原UI复核

用户已明确批准隔离旧事件。设计与Q01–Q08先写入《Jiuwen-旧匿名业务埋点隔离-1025》，00同步四项口径后施工。行为RED实测1失败（旧accepted而非quarantined）；改成独立元数据聚合台账，最多16种已校验事件类型，只保存固定原因/接收计数/服务器时间，无原文和任何客户端身份。公开POST成功隔离202，故障503，既有字段/容量/速率守卫不变；管理员只读GET须OBS_ADMIN_DIAGNOSTICS。既有签名binding路径、业务表约束和ACL不改。

实现提交 `fe7ec9d908d12cf8316539e23192062dca077847`。定向5/5（含真实文件H2重开、二次schema、双实例40次并发、拒绝伪身份/未知类型、故障503、事实零写），相关回归60/60。首个46例组合1失败来自合法反馈夹具hash不满足既有64hex约束，已修夹具，未放宽授权规则；原失败保留。独立只读代码审核未发现本范围可执行问题，不代最终整项目审核。

已提交树默认时间戳目录 `target-20261025-141729` 完成fresh package：195 tests/0F/0E/0skip，22份新XML，实际Maven exit0。后端冻结SHA `cf7d523a03e3635d1d4edd2955e88c1b29c0716f87c86b98d5e96b61591b87a2`。这是公共隔离包部署时的后端；当前后端以§12为准。

中断后探活确认旧窗口服务均已退出；未杀未知进程。对已验证的本轮历史库副本离线备份并核SHA后恢复自有服务，未修改共享库原件、用户口令或ACL。当前端点仍9090/8765、Workflow18411/18410、原手机UI18477、Collector4317。

| 原生检查 | 实测 |
|---|---|
| 相同旧事件投递两次 | 两次202/quarantined，只记两次诊断接收 |
| 伪造system_key | HTTP400，不冒认业务身份 |
| 管理诊断权限 | 匿名401，现有管理员200；普通权限403已由真实登录链回归证明 |
| 原手机UI | 实际浏览器加载，7次旧埋点被隔离；无LLM新输入 |
| 表对账 | business_events18657、answer_presented903、sessions1323、Fact3187、Inbox3187、metrics_agg0，投递及原UI前后相同；UNKNOWN会话0 |
| 既有样本保持 | 原两轮Session/API/Replay、Trace三视图仍可查；GRF07重启后15315字节再读hash707d08da相同，匿名401/普通属性截断负控有效 |

台账的received_count是接收次数，不能拿来算唯一业务事件或漏斗。旧匿名answer-presented不再创建父记录，未有可信展示来源的反馈不可因此伪造；已有合法反馈路径的正反回归保持。SCT-14真实签名产卡点击未由本批代签。

证据：本轮public-quarantine-red/green/regression/regression2/final-fresh日志，public-final-fresh-xml；native/public-quarantine-http-reconciliation、public-quarantine-browser、public-original-ui-zero-business-delta及原UI截图；native/db-before-public/manifest记录副本备份。没有把固定目录回归当fresh证据。

## 11. 五图逐案补证（尚待逐案审阅与正式回写）

单图原生Trace与多意图原生Trace均再次打开结构树/瀑布和运行视图。source journal中的节点执行ID、实际接受边及其目标执行ID与API逐项一致；每run内联定义与构建冻结正文逐字相同，不含模型名/系统提示词。单图显示7定义节点、6实际执行，未收到的分支节点为UNKNOWN且不标未执行；多图显示两顶层加一真实子run、16实际节点，复合推断虚线提示保留。父子run及父执行ID均匹配真实源记录。两轮Replay/Trace链接和DEMO真实工具输出保留，无模型重跑。

追加脚本首轮曾误要求external.executionListComplete=true，已查回79“未收到节点始终未知”的现行合同，撤掉该错误准则，不改生产Assembler；新脚本反向断言false/UNKNOWN/无未执行，不把运输ACK当负事实。原失败记录保留。

结果见native/workflow-case-oracles及single/multi-formal-trace/DOM/结构瀑布/图截图。本节先记录完整证据，正式94在逐案审阅并回写前不自动变化。真实异步子run超出父方法Span的既有CLOCK_SKEW_OUT_OF_ORDER提示仍留观察项，不拉长父耗时造对齐；TTFT真实来源区分、DeepAgent十一案和F整包回归/审核仍OPEN。


## 12. 五图正式签收与当前冻结（1025末次）

专门三元组GET已按既有GRF07合同补齐，原文与解码后双重治理、TRACE_READ与当前系统范围双门、精确三元组查找、错域/错图/错hash/坏定义统一404、匿名401、不修改DB。独立审核发现的Unicode敏感文本绕过已RED/GREEN修正。首次接口fresh117后原生大图回读404，Java探针证明源emoji转义原15315字节与二次canonical14915字节不同；改为只返回与既有hash匹配的原字节（发布路径兼容候选也须可解析并匹配），不改定义或重签hash。新增真实仓库UTF-8字节正控及两种hash下手机号/模拟key负控，36/36通过。

最终提交`fa20815d2e328595cde71480412aaa5bdfc72615`，默认时间戳fresh package118/0F/0E/0skip、11新XML、Maven实际exit0；后台SHA `f8482227de15aa419c3d36558e7e7fd33166909cc6146bcf9023b7480884302b`。源/制品/进程和端点已核对，六服务身份检查通过；本轮自有H2副本9090/8765及Workflow18411/18410/18477均恢复，原共享DB大小/mtime仍相同，未重置认证/ACL。六消费SUT冻结仍见§9，不混用Workflow原Core角色。

| 正式案 | 签收依据 | 状态 |
|---|---|---|
| GRF-01 | 原手机UI真实余额，单顶层run/内联构建定义；journal执行ID/实际边与API逐项一致，结构树/瀑布/运行视图实际可见，7定义/6已观测/1UNKNOWN/0未执行 | PASS |
| GRF-05 | 真实节点/边/routes/childGraphId四要素、定义原文/hash一致；无模型/提示词；真实子run绑定准确父run及父execution | PASS |
| GRF-07 | 新namespace投前0；同构建器实际编译执行边界profile，真实OTLP先行；9565 Java字符/15315UTF-8字节；workflow_snapshot持久行，重启后Trace与专门三元组接口逐字节/hash相同；匿名401、错误三元组404、普通键截断；半JSON共享负控沿用已签GRF06实际页面证据 | PASS |
| GRF-10 | 同一句真实tool-call多意图恰2顶层加1子run；两个run各自定义，原UI复合布局同GRF03合同，虚线只标推断关系不变成事实边 | PASS |
| SCT-13 | 同真实多意图及父子身份，16实际节点、执行ID/因果边逐项对账；原Replay保留两轮输入、DEMO实际工具结果和Trace链接，未收到不标未执行、缺源不按Span猜图 | PASS |

独立证据审核已核前四案及GRF07主链，专门API修正后实际回读补齐最后门：HTTP200/source=workflow_snapshot/15315原字节/hash707d08da；改system/graph/hash三反控各404。原两轮未重跑模型，本批未伪造真实资金回执或消费线结果。正式计数器实际复算82/3/8/1，五案仅更新状态与证据指针，判据不降，26/80/229不动。

精选证据扩展为workflow-case-oracles、single/multi结构瀑布/图截图、scoped readback及workflow_snapshot SQL、最新backend/Workflow manifest；原完整运行文件仍在ignored战役目录。独立整项目F审核、全量fresh、性能/冷端、十一剩余案仍OPEN；异步子run时序提示不通过拉长父耗时处理，TTFT真实来源区分也不由本包假造。
