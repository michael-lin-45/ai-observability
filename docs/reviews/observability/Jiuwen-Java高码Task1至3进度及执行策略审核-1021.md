# Jiuwen Java 高码 Task1–3 · 进度与执行策略审核

> **最新为本页末尾§16（2026-10-22接管修补），四树ac367478/1113ee1c/e52853a10/2d3c72d；§1–15保留节点历史。** §15指出的旧COMPLETED误判与生产缺invocation已修；Runtime app 727含7跳过、A1 70均实际退出0。新MAC/来源正控、真实Task持久化及Agent resume仍待原Task4/5，不将本批模块回归签成D1或原生案例通过。

> 2026-10-21；范围为AI-3提供的Task2/Task3报告、当前已提交源码、现存测试XML、验收入口及私有仓安装包。**审核记录，不是新的实施授权或合同变更。** 本轮未改生产代码、原进度文件、服务、数据库或制品，未运行LLM/Maven；不以读到旧XML替代本轮重跑。

## 1. 结论与真实进度

**总体技术方向可继续，不必重选闭包；但不宜直接把Task2验收入口/组件全签完，再顺序堆Task4。** 应先纠正下列合同偏差，并建立最小本地执行闭环。Task3报告主动说明尚未生效是准确的；“已完成Task1–3”不准确。

| 项目 | 核到的事实 | 审核结论 |
|---|---|---|
| P0 | 六包/序列化等有产出；启动脚本、harness树、manifest键仍不一致 | 部分完成，完整验收入口未准出 |
| Task1 | Runtime中立类型及返修已提交，本轮未重新执行其测试 | 保留原类型GREEN记录；不是整链验收 |
| Task2 | A1代码已提交；现存XML为8+6+3、零失败 | 有组件成果，但有合同偏差需返修；未接真实Agent，不算可交付业务能力 |
| Task3 | 最小决策链已提交；现存XML6条、零失败；无生产recordFailure调用 | 第一部分就位，功能未完成；不能以此撤SCT-04失败 |
| 正式94 | 计数器本轮实际退出0 | 77 PASS / 3 FAIL / 13 NOT_RUN / 1 SKIP，仍16未决 |

检查时四树均无未提交修改：Core `09813651976a70f895dc2bd0b1953caf1b6c5b58`；Runtime `beeaaaa9`；solution `9db684f3b`；platform `c6bdba3`。工作区干净和提交可以定位是优点，**不等于安装包已含该HEAD或功能已准出**。

## 2. 必须返修的六组问题

### R1 / P1：P0启动配方仍没有使用新harness，manifest键也不匹配

源码证据（路径相对 `D:/GitHub/closures/bank-result-consumer-1019/`）：

- `baseline/run-baseline-acceptance.ps1:49` 将demo设为 `baseline/solution/common/example/bank-intent-acceptance-demo`；该树HEAD仍是 `7de1c14eb`。
- 该树 `acceptance-tests/pom.xml:51–57` 仍是旧分组表达式，`support/SutStack.java:143` 仍拼旧版本文件名，不读取 `sut.manifest`。
- 新manifest逻辑提交 `ce1d1a4c1` 位于另一棵消费线 `solution/`，并未被上述脚本选中。
- `baseline/gen_sut_manifest.py` 和实际 `baseline/sut-manifest.json` 的键是 `intent-agent-runtime`、`balance-agent-runtime` 等；新harness却用 `bank-intent-agent-runtime`、`bank-balance-agent-runtime` 等artifactId查找，六项均不匹配。
- `.ps1:106` 仍执行根reactor `package`；注释“只编译测试，不重打SUT”与命令不符。
- 校验循环未强制精确六模块集合，内嵌SHA主要比较manifest声明值；不能据其固定打印的“6/6”证明全部启动/校验行为。

**修正：** 两侧用同一已提交测试harness，SUT只由冻结manifest选择；使用消费线已修分组/harness，不改冻结基线源码及六包。manifest键统一artifactId并校验精确六项，强制指定基线SHA，校验实际ZIP内唯一Core而不是只信声明。仅构建测试侧，不再根reactor重包；实际进程启动路径/hash再核一次。

**最低RED/GREEN：** 选中错误harness应失败；键名错一项/少一项/错innerSHA应失败；正确manifest路径直启且无target回退；实际33个方法ID/排manual、每轮新XML和真实退出。先做无模型harness负控，不为此再跑整套33例LLM。

### R2 / P1：真实意图变更会被误判成取消，测试替身掩盖缺陷

`ObservedConfirmationRail.java:115–140` 先判断skip，再用键名含 `intentchange` 判断意图变化；否则一律REJECTED。

真实 `IntentChangeSignal.of(...)` 返回 `status=INTENT_CHANGED`、`latestSemantic` 和可选message，**没有这样的键名**。`BankInterruptRails.ConfirmationRail` 确实返回该真实信号。因此新观察器会把真实意图变更判为REJECTED，违反“意图变更不记业务取消”。

`BankConfirmationDecisionTest` 的替身却造出 `intentChange=true`，只证明适配器和自造夹具一致；没有覆盖真实delegate。原基类还会把settled reject结果保存成String并在重放时恢复，当前判据对String同样无能为力。

**修正：** Map用上游明确结构判据；只有真实确认轨的精确 `status=CANCELLED` 才产业务取消。其他skip、未知拒绝、坏结构不可默认取消。重放读服务端已冻结的决定/操作登记，不解析普通回答或任意Map.toString猜状态。

**最低RED/GREEN：** 用原final `ConfirmationRail` 经组合包装，实际“等待→确认/取消/新意图/再次追问”；真实 `IntentChangeSignal.of(...)`；settled重复/恢复；未知skip不得取消。组件桩保留作局部控制，但不能代这组合同测试。

### R3 / P1：receipt复制原工具全文，类型与枚举不符已审合同

`BankBusinessResultProjector.java:80–81` 将真实结果全部复制到receipt。真实余额结果含account，转账结果含recipient；现有测试甚至要求receipt含account。此时尚未接线，**不能断言已经外泄**，但继续接A2A前必须修正。

合同《79-银行工具业务结果消费与跨A2A合同-1019》§7.1明确：receipt不能携带账号、姓名或原工具全文；余额只支持balance/currency；演示资金工具只支持amount/currency及transferId/purchaseId。source形成投影时就治理，不等平台兜底。

`BankBusinessResultBindings.java:60–66` 还使用 `DEMO_TRANSFER_RECEIPT`、`DEMO_PURCHASE_RECEIPT`、`DEMO_RECOMMENDATION`；合同只批准 `DEMO_QUERY_RESULT` / `DEMO_SIMULATION_RESULT`。若以后validator严格按合同实现，新组件的转账/购买投影会被拒绝。

另：当前必填只验非null，不能拒绝字符串金额、NaN/Infinity、空币种等；不能据此宣称满足数值合同。

**修正：** 按工具白名单逐字段构造receipt；保持BankTools真实返回不改；演示资金结果用已批准枚举，推荐类不临时创造新receiptKind。金额/余额只收有限数值且守精度，币种/演示单号作对应字段验证，真实0仍合法。

**最低RED/GREEN：** 使用真实BankTools输出；receipt不含account/recipient/handledBy/额外secret canary；所有kind严格落白名单；非法数值/缺值不AVAILABLE，合法0正控。修正新测试里“应包含account”等与合同相反的预期，这是纠错，不是放宽94判据。

### R4 / P1：waitMs测到的是本次回调耗时，不是真实用户等待

`ObservedConfirmationRail.java:95–109` 在每次ctx缺起点时先写 `System.nanoTime()`，delegate返回后立刻求差。因此“起点缺失返回null”分支在正常调用中被新起点掩盖，可产生接近0的假等待。

当前起点写在tool child `ctx.extra`。`AbilityManager` 为每次调用复制extra，合并仅处理steering/settled/forceFinish；`ReActAgent.collectToolInterrupts` 保存中断request与settled决定，不保存这个自定义起点。恢复创建新回调时起点无法代表上一次实际询问时刻。

**修正：** 第一次真实中断时，将等待起点和operation关联记入可信操作状态；恢复读取，不重新初始化成恢复时刻。没有可信起点则null/缺源。单调时钟只在同进程时钟域计算，跨进程恢复不能相减两个JVM的nanoTime；无可信跨重启依据时不得假0。

**最低RED/GREEN：** 同sid的两个独立回调/输入，经真实中断→受控时钟前移→恢复；断言真实等待；missing start、倒退、跨重启时钟域分别负控。无需sleep数秒，可用受控时钟，原生窗口再核一次。

### R5 / P1：operation身份与attempt尚不符合合同，不能等到网络层再决定

`BusinessResultRail.java:63–72` 在afterToolCall才生成新operationId，并将attempt硬编码为1。同一回调重放生成新操作，确认前/确认后无法复用同一个operation；真实重试也不会保留实际尝试号。实例级sequence也不是请求/操作关联机制。

合同§3要求：实际操作开始前生成ID，首次确认中断就登记；确认、取消、执行复用；重放不新建；尝试来自真实执行。当前Task1的 `BusinessResultContext` 只是不可变projection包装，本身没有提供该活跃登记能力。

**修正：** 先补最小受信操作登记与sink，再接组件。内存累积与A2A持久化是两层，不必等网络签名全部完成才能定义/验证本地操作身份。登记由真实服务端边界创建，scope绑定当前请求/服务端Task及操作，不是全局Spring单例，也不按裸sid查最近条。跨等待输入保留可信operation关联，下一输入仍用新turnId。

**最低RED/GREEN：** 确认前后同operation、重复callback不增条、真实重试得不同attempt、不同任务/系统不串、同操作确认+执行冻结为一条尝试。回调次数不自动等于真实执行次数。完整Task持久/重启恢复仍在Task4补齐。

### R6 / P1：Task3需接真实生产链，不能继续只增加决策对象测试

源码搜索确认 `OtelSpanState.recordFailure` 没有相关生产调用；现有6测试直接给state塞码或构造decision，且使用 `Span.getInvalid()`。没有调用真实rail→handler→exporter，不能证明“友好完成不会把失败覆成OK”已经生效。

报告的“TraceAgentSpan没有status字段”需纠正：`TraceAgentSpan.java:16` 继承 tracer `Span`，父类 `Span.java:31/449/459` 已有status/getStatus/setStatus。getStatus相关代码在handler，不应据此另造一个公共status字段。

但既有status不自动成为可信业务失败证据。`OtelAgentHandler` 有自己的 `OtelAgentSpanManager`，以invokeId关联 `OtelSpanState`；必须在真正on_plugin_end/endAndPop之前，把真实回调得出的最小决策送到同一个state。可按已审合同使用不序列化的瞬时控制槽/显式内部控制路径；不复制完整ToolResultEvidence，不绕开真实绑定，也不读取平台话术补状态。

**最低RED/GREEN：** 真tool结果 `ok=false`+非空code，经历完整生产绑定回调后由测试exporter检查最终SpanData ERROR；成功正控、重复结束一次、跨请求/并行隔离、force-finish、已有ERROR不降级。A2A规划/dispatch/结果应用不同阶段分别验，不能事后改已结束规划Span。

安装物也有独立事实：当前私有仓消费Core jar中**没有** `NativeToolTerminalResolver.class`（该包安装时间早于Task3测试/提交）。这可以是正常中途状态，但后续模块使用前必须从最终已提交源码重新构建安装，并核jar内容/hash，不能只凭相同坐标宣称含最新修补。

## 3. 次级问题（顺手解决，不另起一轮架构评审）

- `NativeToolTerminalDecision`当前只拒绝空status，任意非空未知值仍可创建；按精确UNSET/OK/ERROR校验。受控码至少依合同限长/准入，不等于任意非空字符串。
- `BusinessResultAutoConfiguration` 当前 `matchIfMissing=true`，与补充合同“新增能力默认关”的灰度方向不一致；接线时改显式启用，测试开/关/未配置三组合。当前只建projector bean，不代表rails/sink已经装好。
- 包装确认轨时保持真实优先级/注册关系，不把delegate和wrapper同时注册导致重复调用；验证与OTel终结顺序。不能依靠列表位置偶然正确。
- AI-3的task_plan仍显示P0 IN_PROGRESS、后项PENDING，progress却写P0完成/Task3部分；同一run应同步，不用多个不同版本的“完成”口径。

## 4. 建议下一步：不重写总体方案，改成下面顺序

1. **先纠正进度与P0配方**：P0完整入口待准出；Task2需返修；Task3第一部分。harness/manifest用无模型负控验证，暂不跑33例对照。
2. **Task2返修合批**：R2/R3/R4/R5分别先RED，补真实确认轨与字段白名单；现有测试中错误预期同时改正。不重做已有Task1类型，不改BankTools，不回写冻结结果线。
3. **补最小本地操作登记/请求级sink与叶子装配**：可叫Task2接线子项或Task4前置，不增正式分母。原确认轨、结果观察、实际工具执行能在同一真实Agent链中走通；成功/等待/取消/真实失败用确定性模型桩驱动即可，不需真模额度。
4. **完成Task3真实终结RED/GREEN**：已有state/decision保留；不要再停在无生产写入的消费点。若本地rail失败路径不依赖叶子业务sink，可与前一步交叉推进，但准出必须含最终导出的SpanData。
5. **再完成Task4→5→6→7**：A2A验签/持久恢复、唯一根仲裁、平台接收及Replay。跨A2A、跨重启和原生多输入只在这些实际完成后签。
6. **统一源码/制品后一次原生合批窗口**：真实余额/运行期失败/确认取消/owner/日志按原计划共享证据；模型A/B仍限次。某个条件门缺失继续其他独立工作，不为了再次报组件绿色重跑全包。

此顺序是对已审合同的补齐，不要求重新审批同一方案或再次询问“要不要继续Task3”。若实现者尚无整包执行授权，仍按用户实际授权范围推进；本审核记录本身不替代授权。

## 5. 验收、缺口与本轮边界

本次发现应纳入AI-3原run的问题跟踪和方案/测试同步；**不删原17/6绿色证据，也不把它们写成完整功能通过**。R2/R3中测错形状/错期望的测试要明确标历史缺陷，并由新RED/GREEN补证。

94正式状态不变：SCT-04/05/06仍FAIL。真实拒办/分类、工具计数目录和独立审核等既有门仍按总控分账，不因本次审核又增出一套正式案例。实现后回报应说明R1–R6各自闭合证据，而不是只给新的单测总数。

本记录使用源码静态确定性核查、现存XML解析、manifest模块集合比对及安装jar内容核查；未宣称完成真实用户操作、全量构建、quota验证或功能复跑。

## 6. 返修复核：platform f55cfae / a42574c

### 6.1 复核范围和结论

四主树仍为Core `09813651`、Runtime `beeaaaa9`、solution `9db684f3b`、platform `a42574c`，检查时均干净。另一个 `baseline/solution` 仍是 `7de1c14eb`，只有SutStack未提交修改。不能把它称为“同一份已提交harness”。

本轮解析A1现存XML，确有投影10、确认7、registry7、rail3，合计27条零失败；**未重新运行Maven，不能据这些单测推出真实恢复/幂等/两侧对照已经通过**。

| 原问题 | 本轮确认的进展 | 准出判断 |
|---|---|---|
| R1 | manifest六键现已精确匹配；脚本改test-compile、增加Side；基线SutStack改过 | 部分修复；分组、提交输入和A/B制品选择仍未闭合 |
| R2 | 官方INTENT_CHANGED判据、精确CANCELLED、未知skip不猜取消 | 原错误判据已修；真实确认轨/settled恢复仍待集成，不解析String猜码 |
| R3 | receipt字段白名单、两个批准kind、取消推荐投影、数值有限性 | 原主要缺陷已修，不再重做此部分；完整字段值域由定向负控/validator继续验 |
| R4 | 有保存waitStart的registry对象 | 未关闭：真实父子/恢复生命周期没接上，且回调仍先重设起点 |
| R5 | 移除rail实例计数器，新增registry | 未关闭：结果对象地址不等于执行身份，重复回调仍投sink，非确认操作仍事后登记 |
| R6 | 无新生产实现，报告如实说明未做 | 继续Task3，但不能缩成一个本地工具错误用例 |

### 6.2 R4：把时间从extra挪到extra里的对象，还没解决生命周期

新 `BusinessOperationRegistry.of(ctx)` 在当前ctx没有registry时直接创建并放到该ctx的extra。当前生产调用点只有两个rail的工具回调；没有受信入口在父请求上预先创建/绑定，也没有跨输入从服务端Task状态恢复的路径。

Core的 `buildToolCallbackContext` 使用 `copyToolExtra` 复制父extra；后续只合并steering/settled/forceFinish。**在child回调里新建的registry不会因此自动进入父请求或下一输入**。直接在单个registry上连续调用markWaitStart的7条测试不能覆盖这条断点。

同时 `ObservedConfirmationRail:101–106` 仍在delegate前无条件调用markWaitStart，而不是只在第一次真实中断时建立起点。新恢复回调拿到新registry后照样从恢复时刻计时，missing-start仍可能被掩盖。

**必须修：** trusted请求边界创建和绑定活跃registry，确认等待的operation/decision由可信Task持久或显式恢复；rail只获取绑定，不因缺失就临时生成一个看似有效的身份。缺可信起点保持null；不得用裸sid最近记录补。真实中断发生才建立等待起点。跨进程没有同一时钟域时不能直接恢复nanoTime。

### 6.3 R5：结果对象身份与真实执行身份不同；幂等还没实现

`BusinessOperationRegistry.markFirstProjectionFor` 用 `lastResult == result` 判断重复。这至少有三种反例：

- 两次真实执行可返回同一个缓存对象，被误合并；
- 同一次结果经复制/恢复可得到新对象，被误认成新attempt；
- 顺序A、B、再迟到A时，只记住lastResult=B，会把旧A又计成新attempt。

`BusinessResultRail:68–73` 即便 `firstProjection=false`，仍调用projector和sink。**不增加attempt不等于“不重复投影”**：同一回调两次会得到同operation/attempt的两条sink记录。并行情况下“判重”和“递增”是两个独立步骤，也没有原子认领执行的门。

另外余额等非确认工具只有afterToolCall中register；该rail没有beforeToolCall实现，仍不满足“操作开始前登记”。空toolCallId被并入`<unknown>`，同scope下不同坏输入可能共用operation；未知工具名冲突也没有绑定校验。缺失身份应受控拒绝/缺源，不应用哨兵键制造可信关联。

**必须修：** 使用服务端真实执行身份，至少关联invocationId和executionOrdinal，不用对象地址或回调次数代替；begin/record/freeze按该身份原子幂等。operation在真实调用/首次确认中断前登记；后续真实attempt从执行记录取得。已完成操作和同一attempt的重复回调只返回/复用冻结结果，不重复发sink。确认决定、执行结果、等待恢复之间使用同一可信operation关联。

这属于已审合同的实现补齐，不要为“新对象就是重试”修改合同或现有Core证据身份。若需要增加内部桥，先写明哪一层创建、怎样传播、怎样恢复和释放，再做真实链路RED；不扩成新的公共身份协议。

### 6.4 本轮无模型组件探针（不是正式验收）

本轮用既有A1测试报告内classpath执行一次Java源码模式探针，**没有修改产品源码、运行Maven或LLM、调用工具/业务服务**。探针在 `tmp/test/jiuwen-r1-r6-followup-20261021/RegistryReviewProbe.java`。父子extra复制部分是对已核Core算法的组件反例，不冒充完整ReAct中断恢复E2E。

观察结果：

```text
PARENT_HAS_REGISTRY=false
SAME_REGISTRY_AFTER_NEW_CHILD=false
SAME_OPERATION_AFTER_NEW_CHILD=false
RECOVERED_WAIT_MS=null
REGISTRY_CREATED_BEFORE_TOOL=false
SINK_SIZE_AFTER_SAME_CALLBACK_TWICE=2
SINK_ATTEMPTS=[1, 1]
SAME_OBJECT_TRUE_RETRY_CLASSIFIED_NEW=false
OLDER_OBJECT_REPLAY_CLASSIFIED_NEW=true
```

探针exit0表示正常输出了上述缺陷现象，**不是产品测试PASS**。当前27绿未覆盖这些反例；须把对应行为写成真正期望断言，先RED再GREEN。

### 6.5 R1：Side不能只切测试源码目录，默认两侧仍是同一套基线SUT

新脚本 `run-baseline-acceptance.ps1` 的Side只切demo/harness目录；默认manifest仍固定为 `baseline/sut-manifest.json`，repo也仍固定为 `baseline/repository`。实际manifest的sutDir是 `baseline/sut-artifacts`、Core版本是原版0.1.16。因此不显式覆盖manifest的experiment模式仍会启动同一份基线六包；**换测试目录不等于换SUT**。

此外基线侧只复制了SutStack，POM仍保留旧分组表达式。当前“新harness已同步”只是未提交测试文件和编译结果，不是冻结的同一测试输入。test-compile成功不证明选中33方法，也不证明起了正确实验包。

**最小收口：** 只维护一个已提交harness/POM；使用两个冻结SUT manifest，显式要求baseline/experiment角色及各自预期outer/inner SHA，不允许两侧角色相异却实际六包全相同。baseline严格保持指定原Core SHA；experiment指向已提交消费Core制品。两侧可共用相同测试harness依赖，不能用Side名暗示其SUT版本。修正并验证分组，0方法/旧报告不能PASS。

精确六项的“生成目录检查”与“读取任意输入manifest时的校验”应区分：目前生成器拒绝额外jar是进展，但读取已存在manifest仍须校验六键、唯一Core、对应角色的实际指纹，不能只相信其自报expected值。配方/生成器应放到可追溯的提交或审核冻结清单，而不是仅保存在闭包根旁；不再临时搬动或改冻结结果线的源文件。

### 6.6 R2与R3：保留已修对的部分，不用全盘返工

R2不把未知skip或settled String猜成取消是正确的fail-closed行为。下一步是从服务端冻结的confirmation/operation记录恢复真实决定，而不是把String解析成“看起来可信”的Map；当前测试仍以FixedRail为主，需一组原final ConfirmationRail的真实等待/续接合同控制。

R3主要隐私/枚举/有限数缺陷已纠正。后续validator仍需精确值域（有效币种、演示单号、有界精度等），但不应为了这些再跑一轮33例模型对照。正确的receipt白名单及现有10条测试保留，在同一组件包补必要负控即可。

### 6.7 R6范围补正与下一步合批

认可“真实invoke→rail→handler→InMemorySpanExporter，先RED后GREEN”的第一步。仓内已有 `ConftestOtel` 和 `OtelAgentHandlerTest`，可复用，不必再建一套exporter基础设施。

但R6不是只有这一条：原Task3明确包含force-finish后最终ERROR、已有错误不降级、重复结束一次、跨请求/并行隔离、规划/派发/结果应用分离，以及Future正常返回但远端失败时的dispatch ERROR。现有 `OtelRemoteAgentCallerDecorator.endCompleted` 对正常完成Future仍只写completed，不检查真实失败的RemoteCallOutcome；只修Core本地rail无法覆盖这一腿。根可靠结算仍归Task5，不能拿Span错误替它签收。

建议下一轮集中做：

1. R1只补无模型配方/选组/角色与指纹门，暂不消耗33例模型预算。
2. R4/R5先固定“可信registry创建/传播/恢复”与“真实执行身份”两个内部桥，并在真实Agent生命周期写RED；同一包补sink幂等、操作开始前登记、真实确认轨控制。
3. R6先本地工具+exporter一腿转绿，再补S2 dispatch/结果应用及结束/隔离控制；不要把第一条绿色写成整个Task3完成。
4. 最终源码提交后再完整构建安装消费制品、核effective POM/classpath和内嵌SHA；继续Task4/5/6/7，不重新选源、不回灌冻结结果线、不为这些确定性缺陷重跑模型。

本次只追加审核，不修改AI-3进度或正式合同判据。正式账本本轮复算仍94=77 PASS/3 FAIL/13 NOT_RUN/1 SKIP。正确状态应为“R2/R3主缺陷已修，R1部分完成，R4/R5生命周期与身份未准出，R6未实施”，不是“只剩R6”。

## 7. 最新三批复核：可以继续，但下一步须覆盖真实生命周期

### 7.1 已确认的进展，不全盘返工

本轮检查四主树及基线solution均干净：Core `b3ff44e2`、Runtime `beeaaaa9`、solution `9db684f3b`、platform `8f6ecf5`；基线solution `012d06c71`。基线与实验的acceptance POM、SutStack文件SHA逐个相同，harness提交/分组同步确有完成。

读取现存XML：A1为投影10、确认7、登记8、rail5，共30条零失败；Core终结对象6、exporter4，共10条零失败。**本轮没有重新执行这些测试**。这支持“组件修补已有成果”，不等于真实invoke/stream、恢复或并行已过。

值得保留：重复回调认领失败直接return；空toolCallId拒绝；beforeToolCall开始登记；等待起点只在真实ToolInterruptException中建立；approve未实际中断时waitMs=null。R6报告承认未闭合也是正确的，比把4条反射式导出测试签成E2E准确。

### 7.2 R1 / P1：两项新增负控仍被误放行

本轮仅调用已有PS1的VerifyOnly，不编译、不启动SUT、不跑模型、不接数据库。两项均应拒绝，实测却exit0：

| 负控 | 实际输出 | 说明 |
|---|---|---|
| Side=experiment，显式传真实baseline manifest | 6/6通过，Core为原基线指纹 | Side未约束角色，仍可把基线当实验 |
| 恰好六个错误模块名，六项均指向同一非JAR文本，内嵌SHA填写自报预期 | 6/6通过 | 只有数量检查；没有实际ZIP/唯一Core校验，也没有精确六键及路径去重 |

原始输出与负控文件在 `tmp/test/jiuwen-r6-production-review-20261021/`。这是预检缺陷，不是“业务启动也通过”：Java SutStack的 `requireFromManifest` **确实另行读取ZIP并比对内嵌SHA**，这一正确实现保留；但它仍从同一manifest取得预期值，没有独立绑定本次baseline/experiment的源锁。

源码位置：`baseline/run-baseline-acceptance.ps1:89–122`只数6项、比较manifest自报embeddedCoreSha256与baseline.coreSha256；不会打开ZIP。缺manifest时调用生成器也未传对应Side/实验源锁。`gen_sut_manifest.py:107–117`对实验仍写原版Core/Runtime/solution元数据与基线sutDir，实际实验path却指target；不能把此清单称为正确冻结BOM。

**最小修正：** 共用一个严格校验器；精确六artifactId、六唯一制品路径、实际ZIP里唯一Core及其SHA必验且不得省略。启动入口以独立源锁绑定角色、实验坐标和预期Core SHA，不由待验证manifest自证；实验不得接受基线六包。缺角色manifest明确失败，或显式按该角色源锁生成，不能静默按基线默认重建。生成器写真实提交/版本/用途，最终实验六包冻结到target之外，并把配方纳入可追溯提交。

合批负控至少含：错误角色、六键中换错一键、缺项/多项、重复路径、非ZIP、缺内嵌SHA、唯一Core不满足、改自报SHA但真实内嵌不符。已有正确双侧核验及四项控制保留，不为这组再消耗33例模型预算。

### 7.3 R4/R5 / P1：身份桥漏流式，生命周期仍断，内部重试尚未区分

**第一处是确定的漏接。** `AbilityManager.java:471`只在非流式 `executePreparedToolCall` 写 `currentToolExecutionOrdinal`。流式的 `executePreparedToolCallWithStreaming:1446–1461`直接进入RailExecutor，没有写该槽。`BusinessResultRail:75–79`在序号为null时return，所以这条生产流式分支会跳过投影。现有rail测试用 `ctx.setCurrentToolExecutionOrdinal(...)` 手工补值，不能证明内核真的传播了。

**第二处是原生命周期问题仍在。** `BusinessOperationRegistry.of:69–76`仍在工具child extra惰性创建，生产调用点仍仅三个工具rail位置；没有父请求预绑定。Core仍是child复制父extra，合并只处理steering/settled/forceFinish。因此跨工具批次、等待后新输入或恢复并不会自动共享该registry。`claimExecution`与frozen映射也只有int序号，没有invocationId；“每invocation新registry”的注释不能代替绑定证明。若为保留operation而恢复同一个registry，新invocation从0起的序号又会与旧执行碰撞。

**第三处需纳入本次真实重试RED，不要只测再次模型发起调用。** ordinal在进入 `executePreparedToolCall` 时分配一次；`RailExecutor.execute:53–103`可在其内部处理RetryRequest多次执行body，但闭包一直捕获同一个ordinal。当前claim在投影有效之前完成；一次异常/无投影后的重试可能被旧claim拦掉。不同ReAct批次各调用一次，与这一内核重试分支不是同一个测试。

**修正边界：** 完整内部身份为invocationId+executionOrdinal；在每次真实执行开始前分配，重复采集/复制沿用，真正重试新分配，帧序仍用独立batchIndex。request/Task拥有registry，工具child只获取受信绑定；operation、确认决定与等待起点显式保留/恢复，不按裸sid查最近条、不从metadata补。该绑定可与Task4的累积器前置一起施工，**不要求先完成Task4全包才可开始Task4，也不提前把R4/R5签完**。缺可信绑定就缺源/拒绝，不能在after回调事后补造开始登记。

最低实链控制合批：真实invoke和stream、两批工具、相同toolCallId的真实重试、RailExecutor内部RetryRequest、同一执行复制/迟到A-B-A、两个invocation同ordinal互不合并、原final确认轨等待→新输入恢复、并行两工具身份/attempt/sink不串。用确定性模型桩与受控时钟即可，不需LLM或长sleep。Task4再补持久化/跨JVM恢复；没有同一时钟域的nanoTime不得相减。

### 7.4 R6 / P1：不能用手工state补齐来证明生产链；新增判据也须受控绑定

已有4条exporter测试反射创建/push `OtelSpanState`、手动 `recordFailure`，能证明handler结束消费，不证明生产rail/tracer绑定。下一条若照报告“调afterToolCall后，在测试中用同一TraceAgentSpan再构造state”，仍会绕过真实 `beforeToolCall → on_plugin_start → startAndPush → bind → on_plugin_end`。

**正确下一步：** 保留组件测试，新增生产链测试；由真实Agent invoke/stream及正常注册的Tracer/OtelRail/OtelAgentHandler自己创建和结束state，测试仅注入模型桩、工具结果和exporter。至少集成测试也必须走真实start/trigger/bind，不在测试里反射塞state或失败码。未修实现/隔离父提交先见到预期RED，修后GREEN；不在冻结树上临时删代码、不把编译错误当这条行为RED。

这里没有证据支持“snapshot让绑定必断”：`TraceAgentHandler`向writer发snapshot，但分派扩展handler仍传原span。因此不要求无依据重写整套Tracer。真正需修/证明的是：

1. **默认旧行为。** 合同§6.1明确原构造器无解析器时no-op、由受信请求绑定银行策略；现在 `OtelRail:268–309`对所有使用原构造器的工具硬编码读Map并判错，未检查业务能力开关/请求profile。只要本来启用OTel，新增业务终结规则就自动生效，不能用“OTel本来opt-in”替代新增能力默认关。
2. **读取真实执行证据，不读可改写的末端Map猜。** 目前isBusinessFailure读取最低优先级after回调的ToolCallInputs.toolResult；在此之前别的rail可改写友好结果。真实工具失败已由Core在body出口保留，终结钩子应按精确执行身份取最小受信决策并锁住ERROR；反向也不能把后续rail合成的失败Map冒充真实工具失败。不得把完整证据或工具全文塞进Span。
3. **R6不止本地一条。** 失败后友好/force-finish、已有ERROR不降级、重复end一次、真实并行/跨请求隔离、成功及停用回退都要覆盖。两个顺序手造span不能签并行隔离。S2 `OtelRemoteAgentCallerDecorator:112–117/228–235`正常完成Future仍不看失败outcome直接记completed；dispatch及结果应用两腿尚未实现/验收，不能因Core工具Span转绿关闭整Task3。

业务CANCELLED不升级根运行时取消、不新增取消事件、不改取消率；A2A坏签名/无扩展仍WAITING_SOURCE，失败标记不从回答正文建立。根仲裁仍在Task5，不用Span终态替可靠业务事实。

### 7.5 建议一次合批继续，不再逐个小步骤求批

**可让AI-3继续，但应下发“闭合本轮真实链包”，而不是只批准它原文那一条手工测试。** 不另起总体方案、不换基线、不重跑已正确的白名单/中立类型包。

1. 一次补齐R1严格预检及负控；修正清单角色/元数据。
2. 合并处理执行身份全分支/真实重试和registry受信父绑定。把原final确认轨的真实生命周期测试写在这里；持久恢复作为Task4前置继续，不因任务编号拆散关联修补。
3. 同批按已审默认no-op/请求绑定合同接R6；真实生产start→end导出、force-finish、隔离与S2两腿一起做定向RED/GREEN。暂时未完成S2可以明确写“本地腿完成”，不能签Task3全部完成。
4. 最后提交后从已提交树完整构建安装到本线私有仓，重冻实验六包及inner/outer/source指纹；再做一次合批定向回归，保留新XML/真实退出，不用相同坐标代替制品内容证明。
5. 继续Task4→5→6→7纵向链及原生逐案。既定模型对照放到可跑完整链的固定制品窗口，沿用限次策略，不为上述确定性缺陷反复消耗33例。真正需要扩大合同/改源锁时再提问；本次均是既有合同的实现补齐。

AI-3须同时同步现有task_plan/progress、缺陷跟踪和制品清单；影响设计权威时按AGENTS同步00，不再保留“只剩R6”作为现行状态。**本记录不改合同、不授予新范围、不修改AI-3工作区。**

### 7.6 本轮验证与正式账本

本轮只做源码/提交/文件指纹/现存XML核查，以及两类只读VerifyOnly负控；未跑Maven、模型、服务启停或数据库，也未改生产代码。VerifyOnly两类缺陷均正常返回exit0，明确是**错误放行证据**，不是产品PASS。

正式计数器本轮实跑exit0：**94=77 PASS/3 FAIL/13 NOT_RUN/1 SKIP**。SCT-04/05/06仍FAIL；16未决不因Core/A1组件测试增加而减少。新内部测试不增加正式94分母。

## 8. f375805e8 / e3a65497：认可主修补，补齐小护栏后直接合批继续

### 8.1 已实核的进展

五树检查时均干净：Core `e3a65497`、solution `f375805e8`、Runtime `beeaaaa9`、platform `8f6ecf5`、基线solution `012d06c71`。已提交的三个脚本与baseline运行副本逐文件SHA相同，入口确实调用新校验器，不是只把正确函数放在未使用目录。

本轮重跑严格校验：正确baseline和experiment各exit0；上轮“experiment接基线”“六错名接非JAR文本”经真实PS1入口均被拒绝。PS1以异常退出1，内部校验器规定失败退出2，二者都是有效拒绝，不应混报入口也一定为2。**独立角色锁、精确六键、实际ZIP及唯一Core校验已成立，不重复返工这一部分。**

Core流式方法也已真实发布ordinal。现存XML确有9+4+6=19条零失败，但本轮未重跑Maven；它们仍不能代替真实stream→rail→sink断言。AI-3对其余未闭合项的列举基本准确。

### 8.2 R1再补两个小护栏，不另起一轮方案

新 `validate_sut_manifest.py` 在读取外层SHA后仅当非空才比较；entry的 `embeddedCoreSha256`完全未参与校验。本轮在正确baseline manifest副本上分别改变一类字段，其他条件不变：

| 控制 | 期望 | 实测 | 结论 |
|---|---|---|---|
| 正确baseline/experiment | 通过 | 均exit0 | 保留 |
| 删除六项sha256 | 拒绝 | exit0、ok=true | 外层冻结指纹可被省略 |
| 六项embeddedCoreSha256改全0 | 拒绝 | exit0、ok=true | 清单与真实ZIP不一致仍签预检 |

这不是“又回到了不读ZIP”：新校验器确实已检查真实内嵌Core与角色锁。缺的是**清单字段必须完整、彼此及与真实制品一致**。Java SutStack启动时对缺外层SHA/错误内嵌声明还会另行拒绝，不能据此声称坏包已经启动；但预检与启动的结论必须统一。

最小补齐：path、sha256、embeddedCore、embeddedCoreSha256按已用schema必填且类型/格式正确；外层SHA必须64hex且等于实际外层；entry内嵌声明、实际唯一Core名称/哈希、角色锁一致。补缺失、空串、null、畸形哈希、entry内嵌错值的无模型控制，直接并入下一包，不为此再跑33例模型测试。负控与原输出在 `tmp/test/jiuwen-r6-production-review-20261021/r1-f375805e8-followup.md`。

### 8.3 实验包仍是旧输入，不能用硬编码提交名补成新制品

实验清单新写 `coreCommit=b3ff44e2`，内嵌SHA却仍是 `e87b1dd6…`。本轮只读检查一个真实实验fat JAR：其中 `OtelSpanState.class` **没有**b3ff44e2新增的 `bindTraceSpan`；当前私有仓Core为 `623d6f60…`，已有该方法。说明旧fat JAR不含该新实现，清单填上新提交名并没有证明它来自该提交。不是私有仓install失败，也不能仅靠版本坐标判断。

生成器目前把实验提交写成常量，sutDir仍落在基线目录，实际path却落target。下一次正式冻结应由真实构建输入/产物证明生成完整提交、角色、坐标、路径、inner/outer指纹；不能从“现在HEAD”回填旧包源码来源。旧包准确源码若无法证明，先标明来源未核，不冒称b3ff44e2。

**这不阻止继续本地RED/GREEN，也不要求每修一处就重打六包。** 等本批源码提交后统一完整构建一次，冻结实验六包到target之外，同批更新独立角色源锁和清单，再用于原生/模型验收。基线六包及指定原SHA不动，默认Maven仓不写入。

### 8.4 下一步执行策略

认可“先写真实流式、两批、同toolCallId重试、内部RetryRequest的RED”，但**不要先要求这组全GREEN、再接registry**：多批sink和真实恢复本就依赖受信父请求绑定。应一次定义这组端到端期望，再将执行身份、重试分配、registry绑定/传播/恢复作为同包修补，按子项逐个RED→GREEN、最后合批回归。

推荐继续顺序：

1. 并入8.2的小校验补丁；旧两项负控不再反复审。
2. 真实执行/请求生命周期包：完整二元身份、流式/非流式、内部重试、原确认轨等待与恢复、复制幂等、并行隔离。缺身份的受控拒绝仍保留，不在测试中手工补身份来替代生产传播。
3. R6按§7.4完成默认no-op/受信策略、真实start/trigger/bind/end、force-finish和隔离，再补S2 dispatch/结果应用。未完成的腿明确挂账，不把本地腿称为Task3全过。
4. 一次提交后构建/指纹冻结，再继续Task4–7的持久恢复、根仲裁、接收/回放及逐案原生验证；受信registry属于Task4前置的部分可提前合并，不受编号机械限制。

不用再因上述已审范围逐步求批；遇到新合同选型/越界时再提出。保持现有方案、测试及进度同批同步，不再增加一套正式分母。

本轮仍仅审核，未改产品源码、服务或数据库，未运行模型/Maven。正式计数器实跑仍 **94=77 PASS/3 FAIL/13 NOT_RUN/1 SKIP**。

## 9. 1022三轮报告与全部遗留复核

### 9.1 已核实的成果和当前快照

四主树均干净：Core `98f193e5c89a3770f5cc57f02fbb5396dbe9b27a`（含82e005e7）、Runtime `beeaaaa9345b0e14847842090fe7edecb6e07356`、solution `6354c144db8ce0d85455882424d9c1ab8d063216`、platform `7b97e6ac0fd04e032c23be559d7ae1d3fad423f4`；基线solution仍012d06c71。Workflow目录实核未建立。接续时如有新提交，应核真实断点，不回退本快照。

读取现存XML确为投影10、确认7、登记9、rail5、RealPath6，共37条零失败；本轮未重跑Maven。这些有真实局部成果：父beforeInvoke放registry、invoke/stream/多批/同id再执行/顺序多invoke及双工具都比旧组件桩更近生产，不应全盘重做。

R1的两个§8小缺陷已由solution6354c144d修复。本轮对缺outer SHA与错entry内嵌SHA的原负控重验均被拒绝、ok=false；PowerShell工具外层退出为1，不把Python源码约定2混报为外层实测。默认OtelRail()转false也已在98f193e5提交，不能继续报“所有原构造器默认硬启”。旧实验清单/六包溯源问题仍存在，应在最终统一构建时处理。

### 9.2 P1：内核重试未实链验证，临时键不等于已审统一身份

`BusinessOperationRegistryTest.kernelRetryGetsNewIdentity`只直接断言claimExecution(7,0)、claimExecution(7,1)，不创建RetryRequest、不触发RailExecutor、也不调用真实工具body。它是有用的组件测试，但不能据此宣布“内核重试已闭合”。

当前adapter的claim/freeze改成ordinal加retryAttempt，既无invocationId，也没同步Core保持器/复制器的执行身份。已审补充合同§2明确：invocationId+executionOrdinal，真正重试在真实执行前得新ordinal，重复采集/复制沿用旧号。**此临时实现不自动改掉合同**；应统一内核真实执行开始点、证据保持/复制及A1/Meter/终结消费，然后用真实异常→onToolException请求重试→body再次执行的控制证明，不用两次模型发工具调用替代。

### 9.3 P1：父传播已改善，实例回落仍不能签完整请求与恢复

BusinessResultRail.beforeInvoke现在把registry放入父extra，Core正常复制child时能共享，这一点应认可；不能再笼统指控所有正常并发都必然共用current。

但registryOf在缺绑定时仍回落rail实例current，迟到/孤立回调可能拿到后一次invoke的registry；beforeInvoke每次重置也不能保留原确认等待操作、同Task下一输入或内部invoke的关联。批准合同要求受信ServeRequest业务槽/Task持久状态承接，operation与confirmation复用、新turn另开；不能把“串行正确”当完整准出，也不能以“属于Task4”从剩余清单删除此门。作为D1/D2共同的Task4前置一次实现即可，不另立方案。

报告的“ctx无公开getSession”不成立：源码AgentCallbackContext有Lombok @Data，当前私有jar经javap实际输出public Session getSession()。应该检查真实字节码，不以文本搜索无方法体作API缺失结论；但有session也不允许按裸sid缓存归属。

### 9.4 并行与R6的正确范围

同批双工具确实进入并行runner，默认maxParallelToolCalls为3，不能误报它完全不经过并行。当前用例只核两条/两个toolCallId/operationId不重复；未用barrier证明重叠、未测反序完成/异常/跨请求/恢复，且接收器是ArrayList。保留此局部成果，补线程安全接收与确定性重叠控制后再签完整隔离；同sid活动任务拒绝仍不改。

98f193e5只修默认no-op，现存10条旧终结测试不证明true分支的真实绑定。启用时仍读末端可改写Map，没有完整已保留证据/精确执行身份消费及生产start/bind/end断言；S2 dispatch和结果应用仍待。根仲裁/可靠事实更不由这组Span测试代替。第三轮报告对这些未完成项的说明准确，但其“还剩三件”只能描述Task3附近，不能概括Java高码全局。

### 9.5 全部遗留与下发指令

正式94本轮计数器实跑仍77 PASS/3 FAIL/13 NOT_RUN/1 SKIP；原16未决一个未关闭。另解析P161表为26个唯一ID、1 PASS/25 NOT_RUN，单独补签，不进入94分母。

完整队列已经并入[原总控§11](../../plans/Jiuwen-Java高码16案连续执行总控-1020.md)：D1执行/生命周期/Span、D2受信A2A至可靠Replay纵向链、D3指标/THINK/交互及共用六案、D4独立Workflow五案、D5原生验收/26补签/fresh/冻结/独立审核/手册。原详细合同、模块范围和判据不重新设计；新的[1022完整下发提示词](../../plans/Jiuwen-Java高码全遗留闭环-下发提示词-1022.md)可一次授权该队列，是否下发仍由用户决定。

SCT05真拒办/分类源、SCT03工具目录治理是否缺失、模型配额及独立审阅是真实条件门；其余本地工作不能统称等待外部。不能承诺本地必清零16；先完成可做部分，未满足整行继续原状态。80同sid、Studio、Finance真实receipt及229客户环境外门不借本次扩大范围。

本轮只更新审核、总控/提示词及配套测试/索引；没有修改四树生产代码、运行Maven/LLM、启停服务或改数据库。

## 10. 1022末次六段报告复核：已有成果可保留，D1/D2尚未准出

### 10.1 实际进度，不重复累计报告

报告答1与答4是同一修补，答2/3是更早节点，不能按出现次序重复累计。实核四树均干净：Core `fbcaa4fd8a1315c8526b70631f6be90f4e6e5b24`、Runtime `beeaaaa9345b0e14847842090fe7edecb6e07356`、solution `d08abed33ad8bb2c4cd570e6565efa5e736d8456`、platform `e3ddd64cc1aa31377096cfc5ab31c8fa338fbaa2`；基线harness仍`012d06c71`。没有重选源锁，也没有创建Workflow闭包。

| 范围 | 已核实成果 | 尚不能宣称 |
|---|---|---|
| 执行与registry | Core1448de5e把真实body重跑分配新号；A1去掉rail实例current回落；已增加真实RetryRequest和barrier并行测试 | 统一身份的所有消费者、等待/Task恢复、并发请求隐私隔离已完成 |
| R6本地腿 | fbcaa4fd新增真实ReAct→rail→Tracer→handler→exporter的3条非流式测试，不再全靠反射push | force-finish、原始证据抗改写、实际服务入口、stream及跨请求全通过 |
| S2 dispatch | a610225b4在Future正常完成时检查remoteFailure，方向正确 | commit自己明确只有compile、无单测；结果应用腿也未完成，不能签S2 |
| D2起步 | 累积器4条；三个叶子引用A1；启动类共享累积器已删除 | 请求/Task持久桥、原确认轨采集、A2A验真、根仲裁、平台接收和Replay已通 |
| 原生账本 | 本轮计数器实际exit0，94=77 PASS/3 FAIL/13 NOT_RUN/1 SKIP | 16未决关闭任何一案；不使用D1“6.5/7”或D2“3/9”代表正式验收进度 |

A1现存XML为10+7+8+4+7+9+2=47条零失败；Core当前目标XML为生产链3条零失败。本轮没有重跑Maven，不能把这些旧输出称为本轮fresh；叶子compile不等于真实装配/取消/隔离通过。原P161、80、229分账不变。

### 10.2 P1：累积器按operationId去重，确定丢失真实后续尝试

`platform/demo/mobile-bank-jiuwen-java/adapter/business-result/.../BusinessResultAccumulator.java:69–78`遇同operationId直接return。合同§7.1明确一条是**操作尝试**，同operation允许多个attempt，组合唯一；失败后真实成功重试要保留失败Span及两次尝试，再由根策略按可信恢复关系裁决，不能 first-write-wins。

本轮以现有编译类执行组件诊断：同操作attempt1 FAILED、attempt2 COMPLETED，得到`ATTEMPTS_RETAINED=1`、`OUTCOMES=[1:FAILED]`。这是可复现缺陷，不是理论风险。现有`duplicateOperationIdIsIgnored`仅重复相同attempt，不能证明跨attempt语义正确；应修断言而非把现合同改成仅留首条。

**修法：** 以受信执行身份去重回调，向外冻结的条目按operationId+attempt唯一；精确重复只一条，相同条目键但内容不同受控冲突，不静默吞掉。保留attempt1/2与真实confirmation引用，summary由已审profile和可信恢复关系推导，不按首条/末条/出现过任意false定根。数量/容量界限在冻结及codec/receiver各自校验，超限不任意截去失败，也不伪AVAILABLE。

### 10.3 P1：去掉单例是必要修补，按invoke重建仍不是受信请求/Task生命周期

`BusinessResultRail.beforeInvoke:72–75`无条件new registry及`BusinessResultAccumulator("DEMO")`，会覆盖已由上层预绑定的实例。组件诊断实际输出`BOUND_ACCUMULATOR_PRESERVED=false`、新实例size0。它防住了启动类共享容器，但内部invoke、下一输入确认、Task恢复都可能丢operation/等待关联；Runtime当前`BusinessResultContext`也只包一个不可变projection，无法回读rail持有的活跃实例。

**修法：** 受信ServeRequest/Task边界创建或恢复本次业务capture，业务槽与session env只传同一进程内绑定；rail仅取用，不替换、不按sid全局缓存、不以缺绑定为由new兜底。新turn仍由P161产生；等待关联通过精确Task保存，新输入不覆盖旧等待事实。当前registry的claim/freeze仍只有Integer ordinal；一旦跨invoke恢复同registry，就必须同时带invocationId，不能依赖“每invoke清空”避免冲突。

spec仍只用中立DTO/SPI；活跃A1累积器不得成为spec依赖，也不得通过JSON/metadata/buildInputs反序列化。可为现有server-only上下文增加最小capture接口/只读snapshot供给并保留旧factory兼容，在A1实现活跃部分；冻结Task只保存受治理DTO/关联，不序列化活跃Java对象。测试必须用单参生产rail，经ServeRequest读取同一投影；当前RealPath均走双参外部sink，绕过了新生产累积器。

### 10.4 P1：三叶子只是手工接了执行rail，原确认观测与可回退装配未接

`TransferAgentApplication:52–58`、wealth-purchase对应处仍是原`ConfirmationRail`加`BusinessResultRail`；没有`ObservedConfirmationRail`实例。后者代码存在但未入生产，前者after遇`_skip_tool`就return，因此不能采到D6确认取消/等待时间。`BusinessResultAutoConfiguration:25`还用matchIfMissing=true，且只造projector Bean；叶子手工new projector/rail，关闭该AutoConfiguration也关闭不了实际rail。这与合同§3.2的共享装配和receiver-first/source默认关闭不符。

**修法：** 按已审共享库装配包装实际handler/Agent上的原final确认rail，观察同一delegate，不复制词表、不并存重复执行的原rail和wrapper。按回调真实priority而非List位置验证；CONFIRMED只是确认字段，结果仍来自后续真实执行，取消保留CONFIRMATION_STATUS且资金工具0执行。统一受控feature/profile gate，默认关闭、旧构造/旧请求无变化，服务启停不改BankTools/upstream。两参sink留组件用途，不能替生产入口验收。

### 10.5 P1：D1不只是“结果应用腿待确认”，真实终结策略尚未接入服务生产绑定

1. `OtelRail.afterToolCall:285–321`仍读取可被其他rail改写的末端ToolCallInputs Map，不按保持器的精确执行证据给控制决策。失败被友好Map替换会漏报，成功被另一个rail造失败Map又可误报；三条直通工具测试没有覆盖这两种负控。
2. `OtelRailBinding:110/117`实际请求入口仍new OtelRail()，即关闭新判据。测试中显式new OtelRail(true)不证明受信服务profile已开启。默认no-op应保留，只为已登记的新能力请求绑定策略，SDK关闭不影响可靠业务结果。
3. 新ProductionTest只看exporter总体包含任意ERROR；成功只看不含ERROR，停用甚至不要求导出非空。应精确断言本次Tool Span的身份/parent/状态/条数，停用也必须产生同一真实工具Span，以免“整条观测断了”假绿。补stream、友好/force-finish、已有ERROR、并发请求、重试与end一次；每一失败尝试保留ERROR不等于根任务必失败。
4. S2新dispatch分支需要真实RemoteCallOutcome加exporter正负控制；等待不写completed，业务取消不提升运行取消，原错误信息不全量拼进新诊断属性。结果应用腿须走真实RemoteInvocationBatchMapper/内部resume和实际TOOL终结，不只新建一个测试span或补改已end规划span。

Core1448de5e“真实重试新号”的方向正确，但目前submit处仍预分配ordinal，body又next一次：before回调拿预分配号，after拿另一个号；并行body竞争分配又丢了合同§2“按输入顺序预分配”的语义。修为首attempt复用预分配身份，真实RetryRequest在下一次attempt的before/body边界统一换新号，采集/复制/rail/Meter/终结都读同一身份，帧batchIndex独立；不把“数字不要求连续”偷换成“同次执行可以两个号”。真实重试测试已可用，补核每次执行的身份和attempt，不重做成手工claim。

### 10.6 Session通道已可落地，不要全局改默认或继续停在API猜测

已从本线源码核对：

- 基类`JiuwenCoreAgentHandler.runnerSession:622–628`确有String快捷路，默认`useRequestScopedSession=false`必须保留。
- **实际ExtHandler:648–669已覆写**：requestContextEnabled或observesRequest时走显式session；另OtelJiuwenCoreAgentHandler也有自己的开启条件。因此“没人开启”只适用于未增强的基类情形，不能代表实际银行链。
- `AgentSessionApi.getEnv(String):135–136`读config env；`BaseSession.config().getEnv(...)`是另一实际类型的读取点。`getState()`读持久state，不是env。组件诊断`ENV_SAME_OBJECT=true`、`STATE_IS_ENV=false`。
- `ReActAgent.invoke:1027–1034`、`invokeForStream:1699–1706`均先将session写ctx，再触发BEFORE_INVOKE。**无需等真模型确认这两个API。**

最小路线：在现有受信增强/共享装配层给本能力请求增加env绑定；显式session条件为现有条件或“本请求业务capture有效”，与OTel开关解耦。保持super.requestSessionEnvs及原请求/观测/hosted registrar，不重建Agent/丢原装饰器；rail按实际session类型读取指定server-only env并校验owner，再传给工具child extra。没有可信绑定就缺源/不投影，绝不从客户端输入对象或裸sid补。原默认基类不改true，客户端不能通过一个boolean或metadata开启。

### 10.7 下一步合成三个交付包，仍沿D1–D5而非继续拆成每日小步

**第一包：D1/D2地基和装配（确定性，无模型）。** 同时补attempt保留、request/Task capture、确认rail包装、default-off和准确执行身份；覆盖真正生产单参rail、原final确认等待/确认/取消、两输入operation保持与新turn、内部invoke/恢复、并发/迟到/清理、JSON注入、OTel关闭/采样0。保留旧47/3成果，只补漏测及修正已证伪断言。接口/测试先同步原计划，再RED/GREEN，不以“getEnv未知”或任意凌晨预算当外部门。

**第二包：D2签名纵向链。** 先走一条余额成功的完整路径：真实工具→受治理Task投影冻结→统一签名codec→Runtime验真→原根四路接纳→可靠Outbox→receiver→API/DOM；随后同包扩失败/取消/等待、stream/non-stream/push/query、Task重启/幂等/409/UNKNOWN/ACL。不是先把内存projection直接发平台或网关双写。与第一包交叉的S2应用腿在本包闭合，D1至此才可完整准出。原合同已经规定的密钥/HMAC/JCS不是新选型，源外发仍receiver-first。

**第三包：D3/D4可做能力→统一冻结→D5合批原生验收。** 既有M/P/I、8080双栈、CAR-11和独立Workflow设计均已有范围、文件/测试门，不重新设计、不等一张表全绿才推进独立任务。真拒办/分类源、治理工具计数ID、模型额度和非实现者审核仍是条件门：写明依赖和所需材料，不造数/规则/回执或改判据。Workflow目录目前仍未建，五图案未因D1组件结果关闭。

D1/D2可交叉前置carrier，但不跳过Task5原仲裁；接收/UI部署仍receiver-first。六包在进入原生窗口前统一从已提交树clean构建冻结一次，不每修一个类重包。原生窗口共享证据、逐案断言；不因上下文/预算结束把未实施叫完成。详细施工已补原消费Task4、总控§11及1022下发提示词，CW仍39项，94/26分母不变。

### 10.8 本轮核验边界

本轮是审核/计划补正：只读git/源码/现存XML，运行正式94计数器及现有编译类小型组件诊断；后者正常exit0表示诊断执行完毕，其两条缺陷输出**不是产品PASS**。当次源在`tmp/test/jiuwen-d2-bridge-review-20261022/ReviewProbe.java`，不纳入正式用例分母。不改四树源码/原AI-3进度文件/制品，不跑Maven/LLM，不启停、不改数据库。文档体检结果见同目录progress；真实功能准出仍须实施者后续新证据。

## 11. ea101f43等六点返修复核：两项组件改善，不能签四项全完成

### 11.1 当前证据与六项裁定

四树实核均干净：Core `ea101f43b97f3572c7f48b2f8c3799326ed2072e`、Runtime `beeaaaa9345b0e14847842090fe7edecb6e07356`、solution `9eb4533ebef5fbbcace374cf0417efd5a0b4fd73`、platform `11bbe77b8264475a812b8f2a3bfbdb366a0c1274`。现存A1 XML确为10+7+8+6+8+9+2=50条零失败；当前Core目标XML有CrossBatch9、RealPath4、Production3。均为现存输出，本轮没有重跑Maven或把它们签fresh。

| 原六点 | 本轮实核 | 裁定 |
|---|---|---|
| 1 attempt丢失 | 容器已按operation+attempt，精确重复幂等、异内容异常；现有编译类诊断真正FAILED→COMPLETED两条均在 | 容器缺陷修补认可；新增测试helper字段错位需纠正；冲突经真实回调也须受控可见 |
| 2 覆盖预绑定 | 诊断same-instance=true且原条目保留 | “不覆盖”小缺陷已修；仍由rail补new，ServeRequest/Task/env桥未做，生命周期未签 |
| 3 确认装配 | wrapper已注册，但sink仅ObservationSinks.log；没有确认结果→业务capture链 | 部分完成；编译和打日志不代确认投影 |
| 4 默认关闭 | AutoConfiguration默认已false，执行rail受开关控制；两个确认wrapper却仍无条件装配 | 部分完成；停用仍新采集，未达完整回退 |
| 5 执行序号 | 试改回退，未保存候选diff；“生产入口没有预分配”与源码及同轮日志矛盾 | 未修；先纠正根因再改，不重复叠加分配器 |
| 6 实际Span/S2 | 没有本批生产/测试增量 | 原门保留，不因前几项组件绿而关闭 |

正式94计数器本轮仍77 PASS/3 FAIL/13 NOT_RUN/1 SKIP；16未决0新增关闭。既有P161/80/229不动。

### 11.2 新测试语义需补正，不撤销正确容器改动

`BusinessResultAccumulatorTest.attempt:23–27`把record的outcome硬编码成COMPLETED，将传入的outcome放到resultCode，最后的参数则被用作codeSource。所谓“FAILED/REMOTE_UNAVAILABLE”的第一条实际上是outcome=COMPLETED、resultCode=FAILED、codeSource=REMOTE_UNAVAILABLE；当前只断言attempt1/2存在，所以50绿没有验证报告所称的真实失败字段。

**直接补正：** helper显式接收outcome/resultCode/codeSource；失败条为FAILED、原非空失败码、TOOL_CODE，成功条为COMPLETED、COMPLETED、TOOL_STATUS。断言逐条所有关键字段、顺序或可信attempt关系、旧快照不变。不要改容器回operationId单键，不把失败码当codeSource。原组件冲突异常可保留，但要补经真实rail回调的冲突控制：RailExecutor在finally会捕获after异常写日志，不能仅凭assertThrows就宣称冲突已被可靠隔离、不能让capture无声保AVAILABLE。冲突应锁在capture状态并阻断该扩展受信冻结，具体拒收/隔离沿原合同，不新增根失败或自造reason。

### 11.3 确认sink和开关必须同包接通，不从日志重建业务事实

`ObservationSinks.java:14–17`写“平台后面读这些事实”，实现32–36却只有日志输出。此路线不成立：日志不是可靠确认/业务结果来源；合同要求原确认决定→受信请求/Task capture→签名A2A→原根可靠事实。诊断日志可以保留受控枚举/关联，但不能承担投影真值。

transfer/wealth启动类57–63无条件注册ObservedConfirmationRail及日志sink；开关只控制64–65的BusinessResultRail。因此默认关闭仍运行观察、创建registry/计时/新日志。正确装配是：关闭时保留**原ConfirmationRail**及其原行为；开启时由受控共享装配以wrapper替代这一个delegate注册，并把确认决定及等待引用写入同一业务capture，不同时运行wrapper和原rail。CONFIRMED不产生成功receipt，后续真实执行才产生；取消生成批准的业务CANCELLED/CONFIRMATION_STATUS，资金工具执行0次，不生成运行取消。

“只补缺”也不是最终可信载体：beforeInvoke仍创建新registry/accumulator，不能取代原计划中的ServeRequest/Task拥有和env传递；containsKey也不校验类型/owner。应先接受信carrier，再仅获取绑定，原确认跨输入恢复/新turn/OTel关闭/迟到回调一并验。不要把P2小断言通过写成整个请求生命周期已闭合。

### 11.4 P5的根因推断不成立：先区分显式参数与ctx旧槽

**已确认生产预分配存在：** AbilityManager单工具457、并行提交1300、流式单工具1447均调用ctx.nextToolExecutionOrdinal；prepared方法471/1463在回调前发布。当前body814/1520再分新号是另一件问题，不代表上游没有分配。

**三条失败不是生产同批反例：** CrossBatchTest的helper112–133反射直调低级railed方法，每次传ctx.nextToolExecutionOrdinal，跳过prepared的ctx发布步骤并复用同一个ctx。core-p5t.log同轮RealPath4条通过，失败集中于这三条组件测试；其中两个还是跨批，不是“同批两个工具”。

本轮现有编译类诊断走相同低级入口，输出：第一次传参0、ctx旧槽null、body后1；第二次传参2、ctx旧槽1、body后3。传入参数本来不同，复用ctx旧槽会与本次ordinal参数混淆。**候选改动未保存，不能据此宣称已证明该次精确错误语句；但“生产调用方没有预分配唯一号”的结论已被否定。** 不应据此重写已存在的三个分配点或把错误前提继续写成代码事实。

最小后续：保存候选diff/新XML/调用参数，再以显式ordinal作为本次首attempt身份；每次进入低级执行边界先同步ctx槽，真实内核重试在下一attempt的BEFORE_TOOL_CALL之前换号，body/采集/after沿用，不在body又为首次分配一次。保证低级组件入口与正常prepared路径同一契约。可为RailExecutor增加本范围受控的attempt前置钩子、旧入口默认no-op，不改无关调用点。检验首attempt输入顺序、每次before/body/after一致、stream帧序、真实retry新号及跨invoke完整身份；三条组件用例保留，修入口契约，不删断言或硬改成数量预期1。

### 11.5 直接下发的合批续接

不重做R1/Task0/中立类型，不再“每补一个编译就签一项”。继续同一个地基包：

1. 修helper并断言真实失败/成功字段；保留已正确容器与预绑定小修。
2. 将受信ServeRequest/Task/env载体、确认业务sink及**完整开关**一起完成；关闭保留原确认rail，开启写同capture；做原delegate两输入确认/取消、等待/恢复和单参生产rail回读，不从日志反推。
3. 按11.4修低级入口参数/ctx发布与retry时机，先保存实际RED，不改已有生产分配器来“补不存在的前置”。与上述载体测试合批覆盖并发/跨invoke完整身份，不能只用那三条组件做唯一门。
4. R6/S2真实绑定、stream/force-finish/精确Tool Span/隔离与dispatch/结果应用继续原计划；与D2 Task4–7纵向链串行打通。载体不是“P6之后才做”的尾项，避免再形成编号循环。
5. 六包等源码稳定进入原生窗口前统一冻结，当前只做定向新XML/真实退出，不重跑33例或重复重包。原94/26及真实拒办等条件门不变。

本轮只做审核、组件诊断及文档补正；当次材料在`tmp/test/jiuwen-d2-bridge-review-20261022/review-2/`，没有改四树生产代码、运行Maven/LLM、启停或改库。P5回退是保留可运行现场的合理动作，**回退理由不自动等于根因已证实**。

## 12. 41c2ee1a接续复核：保留首次复用成果，纠正“无生产装配”及确认合同偏差

### 12.1 快照及认可项

实核Core `41c2ee1ac2218094b4ef7d138ce747d5ba188c6d`、Runtime `beeaaaa9345b0e14847842090fe7edecb6e07356`、solution `6b7941c32b38ba824d4d5c0952fb1ae7884d7025`、platform `de09c0a6532e4c160a9b38d8549f7278a2b2579e`均干净。首attempt不再无条件另分号、组件helper补prepared发布，方向正确；solution关闭新能力时已回到原ConfirmationRail，不再无条件观察。容器保留attempt和不覆盖预绑定的修补继续保留，不重做。

**但不能把P5整项改完成。** 当前13条只证明已覆盖的跨批/复制/真实ReAct入口，不包含下述retry before时序；D1仍未准出。本轮没有重跑Maven/LLM或原生服务，不用现存XML冒本轮fresh。

### 12.2 P1：S2生产绑定存在，不能据检索遗漏在叶子另装

以消费线源码为准，搜索必须含`solution/common/agent-runtime-ext-java`；普通rg受忽略规则影响时用显式路径及`--no-ignore`。只搜Runtime和examples不能证明整个solution没有绑定。

| 实际位置 | 已有职责 |
|---|---|
| S2 `agentfw/JiuwenCoreAgentExtHandler.java:300/337/377–394` | stream/query请求中bind/close OtelRailBinding；hosted/普通依赖分别绑定 |
| S2 `middleware/otel/OtelAgentHandlerDecorationAutoConfiguration.java:30–63` | 按OTel/session-events/logs开关装饰普通JiuwenCoreAgentHandler，保留原Agent及registrar |
| S2 `middleware/otel/OtelJiuwenCoreAgentHandler.java:79/103/181–187` | 装饰后的请求入口按身份建立临时绑定 |
| S2 `middleware/otel/OtelRailBinding.java:110–125` | 实际注册SessionFilteredAgentRail，其delegate是new OtelRail()；结束负责卸载 |
| Core `session/internal/AgentSession.java:77–79` | 创建并init框架内部Tracer；AgentSessionApi包装它 |
| Core `extensions/tracerotel/OtelRail.java:411–418` | getInner().tracer()拆包装读取，不仅限直接BaseSession |
| S2 `middleware/otel/OtelAgentRegistrar.java:37–42`、`OtelJsonAgentHandler.java:29` | 注册继承Core OtelAgentHandler的实际JSON导出处理器，接原SDK tracer |

“默认no-op”仅指新增业务终结判据关闭，**不表示原OtelRail整条遥测不工作**。准确现状是已有生产装配，但当前delegate未绑定新业务策略；具体某个叶子是否真正经过自动装饰，仍需实际classpath/Bean/条件/请求身份/exporter证据，不能由“源码有”直接签运行通过。

**后续不需要先改Runtime session构造合同。** 先沿实际AutoConfiguration→handler→request binding→SessionFilteredAgentRail→OtelRail→现有OtelJsonAgentHandler验证；在受信请求profile向既有binding传入最小策略，原入口默认no-op。测试用实际AgentSessionApi/原生Tracer和现有注册处理器，覆盖stream/non-stream、关闭仍有真实非空Tool Span、ERROR及身份/父链/次数、释放/异常隔离。不在三个叶子再常驻注册rail、另造provider或重复导出Span；SDK/handler未注册时诚实记录未导出，不把它当“无原生Tracer”。

### 12.3 P1：真实内核重试仍在body才更新身份，before观察的是旧值

41c2ee1a修改的是`railedExecute*`的body：retryAttempt>0时在body内next。`RailExecutor.java:57–63`则先fire BEFORE_TOOL_CALL再进body，因此重试before仍用上一attempt序号。新请求profile/registry/Span若在before绑定身份，就会与本次采集/after不一致。

本轮现有Core编译类的真实RetryRequest组件诊断（prepared方法、真实工具第一次异常、onToolException请求retry）实际exit0，工具body两次，记录：`before:0 → body:0 → after:0 → before:0 → body:1 → after:1`。探针仅作定位，不是13条的补签；明确证实首次已一致、重试仍不一致。

修法仍按§11.4及总控§11.8：在每attempt的before触发之前确定身份，首次使用预分配参数，真实retry换号；body不再换同次身份。为执行器做最小受控前置扩展且保留旧入口行为，用同一次真实RetryRequest断言before/body/after及采集/复制/A1/Meter一致，stream同验；不能只验最终条数或将“首次已修”写成P5全完成。ea101f43旧“调用方没预分配”注释也须明确作废，避免源码继续误导。

### 12.4 P1：新确认capture自造身份/枚举，不能作为可靠业务条目发送

de09c0a的方向由“只打日志”转为写capture是正确的，但`ObservedConfirmationRail.java:118–121`实际生成：operationId=toolCallId加#confirm、attempt固定1、outcome/resultCode=decision.name、codeSource=CONFIRMATION、receiptKind=CONFIRMATION。它没有复用registry已生成的server operation，且CONFIRMED/REJECTED/INTENT_CHANGED不等于合同业务outcome，CONFIRMATION也不是获准的codeSource/receiptKind。

**不要为了让它接收而放宽平台枚举。** 确认通过只冻结确认元信息，不能新增“成功业务结果”；后续真实工具条目附加CONFIRMED/实际wait。精确原取消结果对应业务CANCELLED、resultCode=CANCELLED、codeSource=CONFIRMATION_STATUS，复用同一server operation/confirmation，资金工具0执行，无成功receipt；INTENT_CHANGED不当取消。attempt取真实登记，不按每次wrapper回调加1或硬编码；没有工具执行不增加工具执行计数。直接修现有capture/registry/confirmation组合，Task持久与可信env仍按原合同，不从日志或模型toolCallId补业务身份。

测试也需值语义补正：d850947已纠正helper字段位置，但`BusinessResultAccumulatorTest:79–94`仍给失败TOOL_STATUS、成功OK。对应原案的正控制应为FAILED/原非空码/TOOL_CODE和COMPLETED/COMPLETED/TOOL_STATUS；不能凭“字段不再错位”声称获准业务码已验证。容器实现不回退，修同一组用例即可。

### 12.5 遗留清单的归属与连续下一步

新《Jiuwen-Java高码-遗留问题跟踪-1022》可作为执行看板，但不能替代总控D1–D5或正式94/26。应保留已解决项及提交/证据，不“解决即删”；L-01改成“现有S2受信策略绑定/实际生效待验”，不再写框架没有装配。L-03结果应用Tool Span与Task5唯一根仲裁分开，不能在P6顺手改根终态。SCT-03/05是正式94原案，不是P161；SCT03仍NOT_RUN、SCT05仍FAIL。D3/M/P/I、Workflow五案、D5/P161/fresh/独立审核不能从看板消失。

**下一个合批直接做三项：** 1) retry-before身份＋真实时序RED/GREEN；2) 同一可信capture/原确认决定按已审字段投影、修测试值；3) 沿上表既有S2绑定补策略及实际AgentSessionApi/exporter验证。carrier前置和这些工作并行于任务依赖组织，不先制造一个“找不到装配所以需新合同”的门。随后原Task4–7签名、Task恢复、唯一根、receiver/Replay仍完整执行；默认关/receiver-first、保库、原生验收及分母不变。

当次只读与诊断证据在`tmp/test/jiuwen-d2-bridge-review-20261022/review-3/`；本轮不改四树生产/制品、不跑Maven/LLM、不启停或改库。只更新原文档口径与执行清单，不能据此增加正式PASS。

## 13. 八轮接续复核：方向保留，但不能只补手工exporter后准出

### 13.1 快照与认可的进展

核消费四树Core `743fcf6c780c`、Runtime `bc045ac12445`、solution `f66fe4eca723`、platform `d2d5459a46a0`均干净。A1现存7份真实XML合计55项、0F/0E；这是读取既有报告，不是本轮fresh。新attempt-start钩子确实把第二次before换成新号，env读取使用实际API、原确认取消三元组、旧重载默认false和deactivate清标志均有实质改善。保留成果，不回滚到旧闭包或从头重做。

**但仍有五组P1/准出阻塞。** 本轮使用两个受控Java组件探针，不走LLM/HTTP/DB；原案计数器实际exit0，94仍77 PASS/3 FAIL/13 NOT_RUN/1 SKIP。D1未准出，L-01只完成部分接线，不是“只剩任意一条exporter断言”。

### 13.2 P1：before/body新号已一致，Core证据却仍写旧号

`AbilityManager.java:812–840`及`:1518–1549`的钩子更新ctx，但body捕获局部常量`executionOrdinal = ordinal`，四处capture仍传这个首轮值。组件探针真实工具第一次异常、第二次返回结构化失败，实际body2次；生命周期为首轮0/0/0、重试1/1/1，最终**CURRENT_ORDINAL=1而CAPTURED_ORDINAL=0**。现有retry测试只断言before不重复/成功sink大小，漏掉保持器身份，所以55绿不能覆盖此缺陷。

每attempt只生成一份完整身份，before/body/保持器/after/复制一致；body使用本attempt已发布的值，不再闭包捕获首轮常量。初次按输入预分配、重试换号、帧batchIndex独立仍是原合同。stream/non-stream及精确失败证据一起测，不仅最终成功条数。

另纠正“retryAttempt以前永远0”：原RailExecutor已有`setRetryAttempt(attempt)`及catch内`attempt++`，不能因为字段初值0忽略执行器。新consumeRetryRequest自增还使首轮after提前读到1；本轮诊断已实见。重试计数由执行器单一负责，清pending不等于发生一次执行；attempt-start控制钩子要限定工具作用域、生命周期及JSON不可见，不让其他rail执行复用陈旧回调。

### 13.3 P1：capture尚非受信通道，isSameAs不是ServeRequest端到端

Runtime `ServeRequest.java:53/159–167`的新Object字段只有transient，缺原三个server-only槽已有的JsonIgnore、ToString.Exclude、EqualsAndHashCode.Exclude。对当前编译类的实际ObjectMapper探针：**JSON_CAPTURE_PRESENT=true、JSON_CAPTURE_ACCEPTED=true、TOSTRING_CAPTURE_PRESENT=true**。这证明槽可被JSON恢复/暴露及日志带出；不等同已证明外部能构造A1受信实例，后者仍有类型检查，但合同边界已破坏。不能靠“字段叫capture/Java transient”保证安全。

搜索Runtime service、solution common和A1的Java源码，setter只有定义，无生产创建调用。基类`:625–645`仍可走card-backed String快捷路；两个增强handler条件只看OTel/原requestContext，不看有效capture。因此新增env put不代表入口会调用它；OTel关闭时尤其不能保证可靠业务采集。

A1 `BusinessResultRail.java:95–108`仍缺源new DEMO累积器，registry也另new；env只送累积器，不能解决跨内部invoke/等待恢复的操作关联或跨invocation同ordinal碰撞。新测试只手工向BaseSession env放对象并isSameAs，没有经过ServeRequest、实际handler或生产单参rail执行回读。

按原§11.7完成中立server-only capture SPI/槽，由受信入口创建或恢复，同一绑定拥有registry、累积器及profile；只在有效capture时走请求session扩展，不全局改基类默认false，也不依赖OTel enabled。缺绑定受控缺源，不创建可信兜底。加JSON/metadata/日志负控，并用实际handler、生产单参rail、真实工具和ServeRequest回读证明stream/non-stream及SDK关仍成立；Task恢复仍在D2持久化门内，不提前签。

### 13.4 P1：取消三元组正确，但attempt=0和CONFIRMATION回执仍越界

`ObservedConfirmationRail.java:120–123`仍写receiptKind=CONFIRMATION；`BusinessOperationRegistry.java:136–138`在新登记、未执行时返回0。新取消测试只验三元组/ID，没验这两字段。组件探针得到**REGISTERED_UNEXECUTED_ATTEMPT=0**，该条甚至能被snapshot标成AVAILABLE；不能为此放宽接收端枚举或接受非法attempt。

在server登记/恢复时确定合法业务操作尝试，确认取消引用该记录；不硬编码1、不靠取消调用beginAttempt冒一次工具执行，实际工具执行计数仍0。取消没有成功receipt，使用合同允许的空回执表示；CONFIRMED/等待耗时须冻结进同一操作元信息，后续真实执行结果带出，不能仅写ObservationSinks日志。补原final确认轨两次输入、确认后实际成功/失败、取消零执行和重放幂等。A1投影器目前`:63–65`遇真实ok=false直接empty，失败投影也是未完成项，不要在D2只接一条成功管道后漏掉。

### 13.5 P1：S2“进程开关”不等于受信请求profile，且两入口一漏一越界

`OtelJiuwenCoreAgentHandler.java:181–187`仍调旧四参bind，而`OtelRailBinding.java:77–101`最终固定false。银行普通叶子用的装饰handler因此未因新配置开启业务终结规则；手动调用OtelRuntimeSupport.bindRequest绕过这一真实漏接会把它测绿。

反向，`JiuwenCoreAgentExtHandler.java:386–396`包括hosted分支都读取静态OtelRuntimeSupport.businessTerminal。全局配置不是该实例/请求的银行profile；一个上下文activate/deactivate可影响其他hosted实例。四条测试只验静态getter，不验证配置Bean、普通叶子、实际ExtHandler或exporter。默认false与清零正确，但不能因此宣称实例隔离、请求策略或运行期全回退已验证；已创建的rail持有final策略，不会因清静态字段自动改变。

把现有boolean最多保留为宿主总开关，真正策略由受信实例/profile绑定到当前请求，未知profile默认no-op；hosted不得退回legacy全局槽。普通装饰handler与ExtHandler/hosted都要覆盖，保留原requestIdentity/父Span/registrar/close。Core `OtelRail.java:285–321`仍读末端可变Map，不是已保留精确执行证据，友好force-finish仍可能抹掉失败，反向伪失败也可能误报；原合同抗改写门不撤。

### 13.6 Spring与下一批：三层证据合批，不再猜API或只查含ERROR

openJiuwen是业务引擎，Spring是现有载体启动/装配外壳；不是Spring AI。**SDK/exporter集成测试不必启动完整Spring服务，但手动activate/bind/invoke不能代生产handler/Bean装配验收。** 可程序化构造真实ExtHandler/装饰handler走公开query/streamQuery，不需要为第一层测试强起完整服务器；再用小型配置上下文验证默认/开/关/条件与实际handler类型；最终D5仍跑原Boot载体及手机UI。

本地签名已核：OtelSdkFactory导入`com.openjiuwen.extensions.tracerotel.OtelTracerConfig`，createProvider有三参及四参重载；bindRequest在OtelRuntimeSupport，不在OtelRailBinding。原生Tracer与SDK/provider之间还要走已有OtelAgentRegistrar/OtelJsonAgentHandler；只new provider不代表接进框架导出。

下一批一次交付：**先§13.2–13.4地基与合同RED/GREEN，再§13.5双入口/实例策略，最后同批做真实handler→原生Tracer→原注册导出链**。精准匹配本次Tool Span的工具名/trace/parent/count/status/end一次；关闭态必须有同一真实非空Tool Span，非“没有任何ERROR就PASS”。保留原异常ERROR语义；覆盖友好改写/反向伪失败、stream/non-stream、force-finish、重试、多批、并行与两实例相反配置、释放及S2 dispatch/结果应用两腿。测试provider只属测试并按finally flush/close，不在生产装第二owner。

这批无须重跑33例模型或每提交重打六包；通过后接原Task4→5→6→7签名可靠纵向链及D3–D5，不把全部遗留缩为本节。正式原案、真实拒办/工具目录条件门、P161独立账本不变。诊断源码和摘要在`tmp/test/jiuwen-d2-bridge-review-20261022/review-4/`；本轮未改生产、安装制品、启停服务、跑LLM或改库。

## 14. 合批提交复核：认可修补，可以进Task4→5，但不是只余L-03

### 14.1 本批确有实质产出，不重开已经修对的Core/槽/字段问题

实际四树为Core `76b10914423b`、Runtime `a8937fcaddaa`、solution `0b6ade25eda3`、platform `3c9086a4cf3d`，均干净。核日志有Core26、R1槽4、A1 63、S2合批18及BUILD SUCCESS；这是核AI-3已有证据，**非本轮独立完整回归**。S2末轮为9+6+3，旧8条是中间节点；看板只修统计文字，不能因此否定已执行的9条。

独立复用现编译类的P5真实RetryRequest探针exit0：首轮before/body/after均0、retry计数均0；重试均1，CURRENT_ORDINAL=1、CAPTURED_ORDINAL=1。Core局部常量、清pending自增与钩子生命周期问题已按原合同修复，**L06的Core修补可保留关闭**。capture中立SPI/JSON与日志排除、取消合法首次尝试/空回执、确认元信息及FAILED/TOOL_CODE分支也已落实，不再重复§13旧缺陷。

### 14.2 P1：A1恢复capture仍按裸ordinal去重，第二个invocation丢结果

`BusinessOperationRegistry.java:70–73/99–100/195–212`仍是Set<Integer>及Map<Integer,...>；`BusinessResultRail.afterToolCall`以ordinal查冻/认领。capture虽共享了registry/累积器，却可能跨内部invoke或受信恢复；新invocation的ordinal又从0开始，旧条目被当作本次“已冻结”。注释“每invocation新registry”与实际capture恢复目标冲突。

本轮`RestoredCaptureProbe.java`走真实公开`JiuwenCoreAgentHandler.query`，确定性内存Model、LocalFunction各执行两次；第二次明确复用受信恢复capture，不用裸sid查找、不走外部metadata。实际exit0：**REAL_EXECUTIONS=2、SAME_CAPTURE=true、OPERATIONS_RETAINED=1，仅owned-call-a**。这不代原生UI验收，但足以证明恢复路径会漏第二条操作。不能只在Task恢复时清registry，否则又破确认operation/幂等。

内部幂等/冻结改为已批准的`invocationId + executionOrdinal`，业务条目仍operationId+attempt；如成功路径需读取内核invocation身份，只补最小server-only只读桥，不加外部协议字段。补同capture跨invoke各ordinal0、相同toolCallId真实重试、同执行复制、迟到A/B/A及确认恢复。此项属于L04/D2恢复共同门，**不反复重开已修好的Core P5**。

### 14.3 P1/验收：capture三条并没有经过公开handler，OTel关态自动装配仍漏测

`BusinessResultTrustedCaptureRealPathTest.java:58–66/144–174`通过子类暴露runnerSession，再直接agent.invoke/stream，且手工set工厂。因此它证明“session扩展点→生产单参rail→capture”而非“真实公开query/streamQuery入口已装好”。方法名/报告要降回准确范围，不删除这些有用测试。

生产工厂注入目前在S2 OtelAutoConfiguration及OtelAgentHandlerDecorationAutoConfiguration；后者`:32–34`只由OTel/session-events/logs三个条件触发。配置测试默认腿只断未装饰，没断factory。**单开bank.business-result、三观测开关全关**以及真实应用声明ExtHandler的自动接线需补配置门；可靠业务capture不得以启OTel绕过。沿原中立工厂增补独立受控装配/实际部署接线，保持旧handler业务行为，不为注入capture常驻第二Otel rail。

### 14.4 P1/验收：S2九条只覆盖普通装饰handler，数条断言弱于标题

- `OtelBusinessTerminalRealPathTest.java:148–151`统一new普通OtelJiuwenCoreAgentHandler；没有真实ExtHandler或hosted公开入口。ObservationProfileBindingTest仅检查这些对象的getter，不能替代Ext/hosted exporter链；配置测试只覆盖普通BPP。L01可记“实现及普通入口部分验证”，不能双入口全部关闭。
- retry测试`:341–345`只断两Span且任一ERROR；第一次抛异常原本就会ERROR，因此第二个结构化失败若误OK也能绿。须把每个Span和本次真实attempt对应，明确断最终失败Span的身份/parent/status，不以任一ERROR代替。
- force-finish测试`:349–369`在before跳过body，只验非空/hasEnded；它不是“真实失败后友好force-finish仍保ERROR”。保留提前终止控制，另补真正工具已执行/失败保留/after force-finish，断其Tool Span仍ERROR且end一次。
- 并发测试`:426–431`仅start两个线程再join，没有重叠barrier、线程退出及异常汇总控制；不能证明真实重叠/释放/迟到隔离。补latch/barrier、反序完成、Future异常传播及join后无存活，各请求精确Span计数与父链；既有ERROR不降级、重复end也保留原判据。

宿主总门AND可保留为总门，但“hosted根本不读全局静态”表述不准确：ExtHandler的effectiveBusinessTerminal仍读它。正确约束是**实例策略不能由全局值替代**；后续实例/上下文隔离测试以实际行为验证，不为文字再造一套全局配置。

### 14.5 接续裁决：进Task4→5是合理依赖组织，不是D1唯一待补证明

L03随Task5结果应用/内部resume验证合理，**“保留证据自然覆盖”只是待证假设**。真实派发失败/返回应用可能在force-finish之前无已执行Tool，跨A2A还要验签及Runtime投影接纳；先用真实RemoteCallOutcome→mapper→内部resume写RED，再按合同修，不能用本地query_balance失败代签。dispatch旧修的正常Future失败/等待及异常分支也补明确导出证据。

下一批不再拆成逐方法询问：1) 完整身份及公开入口/自动装配先红后绿；2) 补真实Ext/hosted和强化上列Span断言；3) 同包Task4统一codec/签名/Task持久及四承载，Task5原根接纳与结果应用；4) receiver-first后原Task6/7→事实/API/Replay。前置与Task4/5可以组织在同包，不为D1章号先后互等，但第一条恢复结果都未保全时不冻结最终签名样本。

执行看板L06记Core修补完成；L04部分完成、恢复完整身份/真入口仍OPEN；L07字段组件完成、原确认跨输入恢复门归D2；L01部分完成、L02未完整准出、L03仍OPEN。五项一律CLOSED及“D1只剩L03”不采用。正式94仍按计数器，P161等分账，不能因本轮模块绿新增PASS。

当次诊断在`tmp/test/jiuwen-d2-bridge-review-20261022/review-5/`。本轮未修改生产、安装或Maven/LLM、未启停服务或改库。最终需把新XML/实际退出/源码指纹归档，不把易变化target目录当永久证据；本次读取S2 target XML有不可用项，未据此伪造独立复跑结论。

## 15. Task4→5前置复核：地基已收敛，新增mapper规则尚有来源/兼容门

### 15.1 认可本批进展，不重修旧缺陷

实际四树Core `ac3674781503`、Runtime `54442e02d1a5`、solution `e52853a10738`、platform `f15d83a74178`均干净。核到A1 68、S2 23、mapper30、Core26日志及BUILD SUCCESS，L03 RED明确为expected FAILED/actual COMPLETED；本轮只是核原日志/XML，未独立跑完整Maven回归。

独立复用现编译类、同一公开handler恢复探针实际exit0：**REAL_EXECUTIONS=2、SAME_CAPTURE=true、OPERATIONS_RETAINED=2**，两call均保留。invocation只读桥与组合键已修上轮问题；公开query/streamQuery回读、独立于OTel的capture BPP、Ext/hosted公开query及最终失败Span/after force-finish/barrier并发均已有对应实现/断言。保留成果，不再按§14旧断点重做。

### 15.2 P1：mapper的新FAILED候选尚未区分新验真业务结果与旧error metadata

Runtime `RemoteInvocationBatchMapper.java:162–172`对任何COMPLETED+非空remoteFailure都改FAILED；但`:195–197`的callbackOutcome、`A2ARemoteAgentClient.java:691/706/792–793`仍从旧`openjiuwen.error` metadata解码该字段。`A2aErrorMetadata.decodeValue`只是读code/numericCode/retryable，不是本次服务对签名/Task绑定验证器。Java描述符不自动证明新业务扩展已经验真。

本轮探针构造**只有旧error metadata**的COMPLETED Task，经真实callbackOutcome→applyOutcome，实际exit0：BUSINESS_RESULT_EXTENSION_PRESENT=false、REMOTE_TASK_STATE=COMPLETED、OLD_ERROR_DESCRIPTOR_DECODED=true、MEMBER_STATE=FAILED。对照本批diff，旧COMPLETED分支原会保留COMPLETED。因此新规则也作用于旧组合；此证据不声称网络攻击已可达，也不否定独立真实传输/原Task失败，只定位新消费来源/兼容门尚未建立。

按79合同§4.2/§5及消费Task4/5补RED：新模式关闭、纯旧响应、无业务扩展、坏MAC/错Task/旧绑定/未知版本、仅旧error键或伪造metadata均不能被误当新业务失败候选。原Runtime真实异常/已接纳失败独立保留；不能因为新扩展缺源制造TYPE_ERROR/TURN_FAILED。旧decoder不在本包顺手收紧，新的消费分支须绑定明确受信来源/已启能力及profile，TaskState/required/恢复关系按原合同判断。**若确实要全局改变纯旧COMPLETED+error语义，先单列裁决，不默认扩权。** 本轮不实施修正。

### 15.3 报告及接续顺序补正

1. 当前恢复测试只调用mapper.snapshot、mapper.restore与mapper.resolution，证明内存Map往返及恢复映射；**不是磁盘Task持久化/进程重启，也不是Agent侧resume Tool Span**。改称“快照/恢复映射通过”，原开放项保留。
2. Task4原要求终态前冻结投影并写Task状态，四承载重查同字节。codec可先做，但冻结/持久化应和签名/四承载一包闭环，不能先签四承载再留Task5补存储；Task5负责原根四接纳路径/结果应用与唯一结算。
3. A1生产若缺invocationId仍应受控跳过，不以空字符串legacy桶替代完整身份；组件专用重载留测试，不能因此放宽生产。此为原完整身份约束，不重造分配器。

可以继续Task4→5：**来源/兼容RED→统一codec与MAC绑定→原Task冻结/真实存储重启→四承载→原根/Agent resume→receiver-first及Task6/7事实/API/Replay**。不重跑33模型或逐提交重包；hosted OTel-off、Task恢复身份、原确认跨输入及Agent resume继续OPEN，列表实际四项不是三项；看板重复§六更为历史§六/当前§七，不新造功能任务。

当次材料`tmp/test/jiuwen-d2-bridge-review-20261022/review-6/`。本轮未改生产/制品、未跑Maven/LLM、未启停或改库/认证、未提交推送；组件诊断不签原生整案，正式94/P161/80/229分账。

## 16. 执行器中断后的本批接管（1022）

用户要求本批由本会话实施，后续交回AI-3。保留AI-3四份WIP后完成§15修补；并未把当前范围扩成签名/恢复/receiver全链已完成。

- Runtime `1113ee1c`：纯旧COMPLETED不因旧error描述符改FAILED；真实FAILED/等待/异常路径保留。测试经过真实callback旧decoder，另有未验真业务metadata及恢复映射负控。
- platform `2d3c72d`：生产缺invocation先拒绝，不消耗attempt或冻结空桶；补合法身份后首次仍1且重复只一条。确认正控撤掉空sink，使用内核分配器及生产单参rail回读。
- RED：Runtime32条2F、A1定向16条1F，均命中预期旧缺陷；恢复修正后A1全量70/9XML/exit0，Runtime app全量727/120XML/exit0，其中7条条件跳过，不计通过。详[本批报告](../../tests/observability/Jiuwen-Task4前置兼容与身份修补-验证报告-1022.md)。
- 另有本批差异的只读独立静态复核，无返工项；不是整包最终独立审核。第一轮PowerShell因JVM stderr警告中断的部分日志保留，未算产品FAIL或PASS。

**接续不变：** 旧协议误判门已过，新来源正控还未实现。Task4统一codec/MAC/绑定、终态前Task冻结及真实存储重启、四承载同字节，Task5再补原根与Agent resume；hosted OTel-off、原确认跨输入等沿原队列。未重跑33模型、未改Core/solution、未动共享历史库或启停服务。正式94复算仍77/3/13/1，D1仍未准出。
