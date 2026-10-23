# Jiuwen Java高码16案 · 审核后分批下发指令（1023）

> 执行者使用已审实施计划和RED→GREEN流程。本文件是原1020总控及1022提示词的**断点补充**，不是新的总体方案；编制本文件不代表本审核会话获准改生产代码。用户下发某包才构成该包指令。旧SHA仅用于追溯，开工先核当前HEAD，保留后续提交和WIP。

**目标：** 将剩余正式16案推进到真实Jiuwen原生UI、平台事实/API/Replay及遥测整链验收，不再按单个类/开关拆交付。

**架构：** 保持消费闭包、Workflow闭包分离；Runtime通过中立SPI对接既有solution可靠结算owner；复用原观测台。遥测与可靠业务事实分轨，图定义来自真实构建执行模型。

**基线：** 消费线`D:/GitHub/closures/bank-result-consumer-1019`；已核Core ac367478、Runtime 34531ffc、solution 0361dd3fb、platform e6462a7。正式94复算77/3/13/1；26/80/229不并账。

**参考：** 先读00、原1020总控、79业务结果消费合同及实施/测试件；最新事实看《Jiuwen-Task5恢复与Capture-独立审核-1023》§7。原1022提示词的旧缺陷不得整段重新施工。

## 一、共同边界与节奏

- 沿原消费线分支/私有仓，不修改冻结结果保留线、默认m2或只读upstream；不清共享历史库。Workflow独立闭包及producer，不覆盖DeepAgent入口。
- 不改纯旧1.0/SEC-03兼容、运行时取消语义、ACL、指标公式和94分母。新能力身份/拒收/等待及取消Header路径UNKNOWN零新增。
- 不增加新风控/真实交易来凑PASS；无来源保持准确缺源。外部动作exactly-once、自动重跑等重大语义变更先审。
- 每包内部按RED→最小GREEN→定向回归→本地提交连续做；只在重大合同/安全选择处提问，不完成一个方法就停。状态更新写同一看板，失败保留。
- 源码未稳定不逐提交重包六SUT、不反复跑33模型案；正式验收使用fresh产物、新XML、真实退出。最终原生窗口才以冻结六包和实际进程内嵌SHA取证。
- 原生窗口共用相同输入/trace/turn证据但按每行所有判据分别签；单测数量不当正式PASS数量。四skip说明逐个保留，不能改名后当通过。

## 二、六个工作包及对应范围

| 包 | 可验交付 | 正式案例关系 |
|---|---|---|
| A 可靠地基收口 | 原子CAS、真实执行准入与持久结算恢复、非空capture/确认重启 | 五案的共同前置，不直接改状态 |
| B 业务纵向链 | 验真A2A→唯一根结算→receiver/事实/API/Replay | SCT-03/04/05/06、EVT-06实现主体 |
| C 共用能力 | 升级、Span/Meter、思考、卡片、两栈数据对齐 | CAR-11、EVT-10/12、SCT-08/14、FE-11；含SCT-03指标子门 |
| D 独立Workflow | 两条只读真实业务Workflow及独立大定义执行边界样本 | GRF-01/05/07/10、SCT-13 |
| E 合并原生验收 | 冻结制品，DeepAgent十一案窗口与Workflow五案窗口分别实跑 | 尽可能关闭全部16行；SCT-05缺源则保留FAIL |
| F 最终交付 | 全量fresh、独立审核、逐案对账、启动/验证/回退手册 | 不新增分母、不以报告代功能 |

A→B→C→E为DeepAgent主链；D可独立安排，不作为DeepAgent十一案等待前提。F在两线最终制品和实际覆盖确定后执行。

## 三、可直接复制的提示词

### 包A接续断点（efc1bd8e现行，9caa0052保留历史）

**后续现行断点（efc1bd8e，见独立审核§9）：** 下方9caa提示词中的F08两GET及F09无token放行已经修补，不重复施工；补两GET窗口的正式回归、真实两coordinator公开入口重叠证据即可。优先完成T12，再进入Task6/7生产。包B 59条仅是旧P161基线，新业务投影receiver/API/Replay仍待实现；不能写“接收能力已就绪”。

```text
接续efc1bd8e之后的实际HEAD，先读1023独立审核§9与§8.4。保留F08/F09修补，仅补真实两协调器query/stream重叠、Agent计数及对应回归；连续完成T12原轮/冻结内容恢复、Deferred仲裁后回执、全部清理门、回执绑定与故障注入，同包补原确认重启、精确Tool Span和hosted OTel-off。
通过后直接按原Task6→7实现新的business_result validator、递归治理/规范化、事实/API与原Replay，再做余额成功及失败/确认取消/等待/恢复纵切片。现有59条只算旧P161基线，不算新receiver已就绪。T12期间可准备后续RED和对账脚本，不提前开放新外发、不另建Outbox。按整包持续施工，重大合同选择才问；源码稳定再统一fresh/冻结/原生验收，不逐修补重复跑旧全量，不预签94。
```

> **历史断点（9caa0052，已由上方efc1bd8e接续覆盖）：** 下方保留当时的§8指令和`rv-latest-review.log`复现关系，不再据此重复修复F08/F09。本补正不更改原合同/正式判据，也不由本审核代替用户授权实施。

```text
先读1023独立审核§8，继续当前包A。F08不能关闭：跨store兜底先readTask再readRaw，已复现覆盖/删除新Task；改为一次raw读取同时供语义校验和Lua原子比较。T03不能关闭：已有EXECUTING直接true会向第二协调器再发执行许可；补同admission重投及公开query/stream重叠RED，保留合法内部resume与禁止执行中自动重跑。
随后不要只移动completeResume：一次补T12原turn/冻结envelope持久恢复、DeferredSettlement仲裁后durable回执，以及normal/stream abort/parent-final等全部清理门。新能力绑定正确回执后才清理，旧null默认路径兼容；失败/ACK丢失按原eventId补提交，不重跑工具。五故障位、原确认真实重启、精确Tool Span和hosted OTel-off合批补测，再相关fresh。沿原私有仓与owner连续施工，重大合同选择才问，不预签94、不逐字段重包。
```

### A：先修可靠地基，不再等待Core结算API

```text
接续消费闭包真实HEAD，先读1023独立审核§7，连续完成包A。先将Redis短锁CAS丢更新复现提升正式RED，再修成对普通save/delete同样有效的原子条件写/删，保留JSON语义等价和TTL/索引；两store真实Redis竞争及重启一起回归。
补T03最后一次检查返回后暂停/接管的竞争，落实持久执行认领；已执行或无法证明未执行的不因租约到期重跑，ABANDONED保留claim。T12复用Runtime ServeInputBoundary与solution InputTurnBoundaryFactory/SessionEventOutbox.appendOnce，不等Core新建API；先在原合同补中立durable确认和待结算恢复设计，再按审批边界实施。覆盖执行/冻结/append/ACK/COMPLETED/删shadow各故障位，不丢事实、不重记、不重跑工具。
同包补非空capture和原确认真实重启、hosted OTel-off及精确恢复Tool Span。只做定向和相关fresh回归，不逐字段重打六包，不预签94；遇重大安全/协议选型才停审。
```

包A准出：不再有CAS覆盖/误删；最后检查后的交错有明确安全行为；可靠提交有持久确认；崩溃恢复仅补结算/清理而非重跑已执行业务；原有源Task四承载证据保留。未完成项必须准确保留OPEN，不能改名移出本门。

### B：一次把真实业务结果接到原Replay

**1024收口（包B已完成，报告为准）：** 纵切片主体贯通、四条审核返修闭合、三树提交（runtime 至 `c29dac87`、solution `e18e4fe90`、platform `dc29e7e`）、独立审核 P0=0/P1 已修/P2×6 挂账 79 §13.13。终态回归 spec 87/87、app 829/0F/0E/4（Redis）、backend 选组+跨进程 87/87、前端 1015/1015。**剩余即包E原生腿**：真模/原手机 UI 五态、传输停用失败（含 REMOTE_ERROR_CODE 无生产者挂账）、8080 双栈（FE-11 属包C）。详《Jiuwen业务结果纵切片-实施与验收报告-1024》与看板 §十一。

**1024最新接续（已被上方收口覆盖，保留作过程记录；纵切片主体已通，剩返修收口；看板§十一为准）：** 下方"最新接续（platform 6320db0/4942eb8）"段中"当前仍漏合法TOOL_CODE/REMOTE_ERROR_CODE/CONFIRMATION_STATUS且误收DEMO来源"及包A段的"包B 59条仅是旧P161基线，新业务投影receiver/API/Replay仍待实现"均已过时：TOOL_CODE/REMOTE_ERROR_CODE/CONFIRMATION_STATUS 已收，DEMO 已拒，数值规范化与完整事件字节门已接；receiver/API/原Replay 已实现并在跨 JVM 隔离对账贯通（runtime `fb233d78` 四提交 + solution `6a7fde983` + platform 21 文件在途）。**剩余**：三条返修（坏 MAC 代理重跑、恢复原因退化 GREEN、本地失败候选保留 GREEN）、platform/runtime/solution 在途提交、S2 条件重启显式补跑、独立审核核收、正式报告。桩模型路由不签 94 原案，原生五态留包E。

**历史接续（platform 6320db0/4942eb8，独立审核§11；缺陷部分已被1024覆盖）：** §10中的wire/16条/完整身份及字符串遮罩已修，不从旧缺陷重做。当前仍漏合法TOOL_CODE/REMOTE_ERROR_CODE/CONFIRMATION_STATUS且误收DEMO来源；business_result数值绕过normalize，完整事件容量误按safe_projection计。service5条只覆盖余额等子项，HTTP/重启/完整五态仍未验。下方e2b7500段保留历史，不代表当前源码仍是旧wire。

```text
按1023独立审核§11继续同一receiver收口包，保留已修wire/16条/身份/字符串遮罩。先补来源枚举与组合、业务对象递归十进制规范化及完整事件字节门；成功/工具失败/远端失败/确认取消/部分缺源五类金样本一次补齐，不把DEMO当code_source。
合批验证真实HTTP→Inbox/Fact、同义数值/键序幂等与异内容409、文件H2重开守恒、登记/身份/ACL/UNKNOWN零增和旧分支/Header兼容；源码稳定后相关fresh一次。source保持关闭，receiver门通过后直接推进原T12完整恢复/回执/清理门与故障注入，再接API/原Replay和原生五态，不再停在重复余额基线。沿原owner/私有仓，重大合同选择才问，不预签94。
```

**历史断点（platform e2b7500，已由上方6320db0/4942eb8接续覆盖）：** 当时已有validator但不满足已审wire合同，模块状态应为“已实现、合同未过”，不签PASS。当时实现拒绝正确schema_version/snake_case，错误要求内层state/reason，并放行17条操作、缺身份/虚构来源、非法attempt及receipt数值/字段。旧59条和新4条不覆盖这些合同。保留此段供追溯，不据此重复修已改正的代码。

```text
接续当前HEAD，先读1023独立审核§10。按原79§7修正新receiver：schema_version与snake_case、外层state/reason、最多16条和字节容量、完整操作与部分可信结果、receipt白名单/有限数、递归写前治理及规范化。把合同金样本与已复现负控提升正式RED，再验证实际摄入/Fact重读/幂等409/UNKNOWN零新增，旧59条另作兼容。source保持关闭。
随后连续完成T12原轮/冻结持久恢复、Deferred仲裁后回执、全部清理门和故障注入，再接Task7 API/原Replay与原生五态纵切片。沿既有唯一owner，不新建Outbox、不改合同迎合实现、不预签94；重大合同/安全选择才问，源码稳定再统一fresh/冻结。
```

```text
包A通过后，沿原Task4→5→6→7一次完成包B。保留已有codec/HMAC/Task四承载，不重造。部署按receiver-first，先完成平台精确能力/白名单/容量/复合身份/ACL/规范化幂等，同ID异内容409及UNKNOWN零新增，再开放源外发。
先贯通真实余额结果→签名A2A验真→原根唯一freeze/appendOnce→Outbox/平台事实→API→原Replay，再补真实失败、确认通过、业务取消、等待和恢复。DEMO与码来源同显；坏MAC/缺扩展只按原合同缺源，不从正文补，不制造根失败。审计旧日志/Span旁路脱敏，入口owner时叶子session Outbox不建。
做真实HTTP和持久重启对账，复用现有列表/详情/三视图/日志，不造新控制台。完成整个纵切片后一起回归、提交和更新看板；真实模型原生验收留最终合并窗口。
```

包B准出：原五案的受控结果确实可落事实和被原API/UI消费，失败/取消/缺源不混淆。SCT-05真实拒办/分类仍单独保留来源门，不由D6代签；SCT-03指标门由C完成。

### C：合批补齐其余六案及指标子门

**1023基线审核补正：** 先读《Jiuwen-包C基线与实施缺口审核-1023》。75/19/4是旧测试执行次数，重复LegacyDualRun5条，按类合并93；指标catalog测试不归CAR-11，旧/新parser差分不代Jiuwen两路源Meter。不得把所有本地实现停在“缺原生窗口”；原生签收和确定性开发分开。已有UI跟踪/时序/字典测试、快照/preflight/原生指标脚本先复用，不按同名新建；源身份/用例适用范围实核后再使用。

```text
按1020总控和连续收口补充合同完成包C，不再只做恢复链。逐项完成CAR-11整目录升级差分、EVT-10原生Span唯一owner、EVT-12真实Meter双跑、SCT-08安全THINK回放与真实时序、SCT-14可信卡片展示/点击持久幂等漏斗、FE-11双栈账户/产品同数据。先盘点已实现部分，只补缺口，不修改BankTools数字、指标公式或业务判据。
把SCT-03工具计数与耗时分离一起接通；Meter不得按Span造，点击不得当业务成功。CAR-11保持case_snapshot和release_base区分；为最终窗口备好同数据场景和自动对账脚本。设计缺项先同步原设计/测试，重大选择才问；代码/定向/提交合批完成，不为每项单开模型整轮。
```

包C准出：六行各有可执行场景、预期值及证据采集脚本，新增功能实际接原页面；不是仅补文档或测试空集合。

### D：独立完成五条原生图案

```text
按已审Workflow详设独立完成包D，先核实际闭包是否已有，勿重复创建。固定经审批的未打结果保留补丁Core/Runtime/solution源锁，单独私有仓、producer和不冲突端口；不改DeepAgent和upstream。
同一WorkflowPlan真实构建并执行余额/理财推荐两条只读业务，定义与执行一致，经OTLP→平台归档/重启回读→原运行视图验证GRF-01/05/10、SCT-13；多顶层必须是真实独立run。GRF-07另用同构建器真实执行的大定义样本并标EXECUTABLE_BOUNDARY_FIXTURE，只签超长定义，不代其他四案。禁止按Span顺序造图、填文字凑大小或假装未收到节点未执行。
实现/测试/原生页面取证连续完成，五案逐条全判据签收，不把Workflow当DeepAgent验收前置。
```

### E：冻结一次，集中跑原生十一案及五图

```text
包B/C源码稳定后统一clean构建并保存六SUT；更新实验角色源锁和manifest，逐包核内外SHA、启动脚本路径、实际运行进程制品一致，旧证据冻结保留，不手工改manifest放行。原模型对照只按既定准出需求补跑，不反复全33；原生窗口固定有额度模型，不混算休眠性能样本。
开启原Jiuwen手机UI与观测台，集中完成余额成功、先注册后停叶子的真实失败、确认通过/取消/等待恢复、五轮Span/Meter、THINK、真实卡片点击；同时开8080两栈同数据差分及CAR-11升级回归。Outbox/Task/Fact/API/DOM/精确Span/日志按同一身份整案对账。
Workflow另用其独立制品和原生页面窗口验五图。逐行满足94原判据才更新状态；SCT-05真实拒办和分类若仍无来源，明确FAIL及待裁决点，不用确认取消代签。执行完复算94并给出每行证据索引。
```

### F：最后整包审核与可交付手册

```text
基于最终提交/冻结制品做包F：相关Core/Runtime/solution/platform/前端完整fresh回归，记录实际退出、新XML和所有skip；不得固定输出目录冒充fresh。复测身份/ACL、旧1.0兼容与新能力UNKNOWN零增、故障恢复/重复投递以及原生UI关键链。
再做独立整包代码审核；修复审核问题后复跑受影响层，不把全部原生模型案无差别再跑。保持94、P161/80/229分账，输出正式逐案证据、剩余缺口及责任/前提，并更新00现行首部和作废项、原设计/总控/看板。
给用户交付统一平台及Jiuwen各服务的保库启动/停止/登录、模型与凭据配置、逐步验证、预期页面、失败排查和回滚手册。没有真实拒办源或其他未满足门就如实列未签，不宣称16全清。
```

## 四、进度与停止条件

- [ ] A：CAS、T03、T12及非空capture/确认恢复证据完整。
- [ ] B：Task4–7业务纵向链可实际消费。
- [ ] C：六项共用能力与SCT-03指标子门实现完成。
- [ ] D：独立Workflow五案实现及原生证据齐备。
- [ ] E：冻结制品，十一案与五图分别逐案验收。
- [ ] F：最终fresh、独立审核及用户手册交付。

以上都不是由本审核预签。若某前提不满足，继续不依赖它的工作，并只集中报告确需裁决的事项：真实拒办/分类来源、重大执行安全语义、模型全部不可用或缺失真实环境。不能把已有中立SPI适配工作误判为外部Core阻塞，也不能靠放宽原行判据降低未决数。
