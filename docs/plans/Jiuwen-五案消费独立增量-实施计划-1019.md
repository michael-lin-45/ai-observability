# Jiuwen五案消费独立增量实施计划

> **1022最新接续：** [总控§11.12](Jiuwen-Java高码16案连续执行总控-1020.md)、[短提示词](Jiuwen-Java高码全遗留闭环-下发提示词-1022.md)及审核§16。四树ac367478/1113ee1c/e52853a10/2d3c72d；旧COMPLETED误判与生产缺invocation已修，A1 70、Runtime app727含7跳过实跑exit0。Task0/1及已修身份/槽不重做，原Task4新codec/MAC/Task真持久化/四承载、Task5根接纳/Agent resume继续施工，不能把旧错误回退当作新来源正控完成。D1/原94状态不变，下方旧状态留历史。

> **1020末次修补后的调度入口（本段覆盖下方旧“下一步Task1 RED”状态）：** Task0检出/私有仓构建/依赖准入已完成；Task1已有GREEN及返修，当前Core `9e97d9a8`、Runtime `cfe79156`，下一步为一次行为复核后Task2–9，不重建已存在类型。最新两笔报告的32/15定向结果不代完整功能。统一连续任务、配方修正和限次模型对照见[16案连续执行总控](Jiuwen-Java高码16案连续执行总控-1020.md)；新增Meter/思考持久/可信交互为另列增量，需用户下发配套提示词后才实施。本文件详细模块/Task文件表继续有效，下方进度保留历史。

> **执行方式：** 获准后由当前会话按 `superpowers:executing-plans` 逐任务实施，步骤采用RED→GREEN→提交准出。**2026-10-20 晚：Task 0 已获批量准并完成（只建检出，未开 Task 6 / Task 7）。** 结果保留线已独立提交，CR-12 按「无仅实验侧稳定失败」口径达成（附基线既有 `c6`/`b7`），C1–C5 证据齐备。消费线检出已建于 `D:/GitHub/closures/bank-result-consumer-1019/`。**下一项是 Task 1 的 RED**；Task 6 / Task 7 仍在源侧 Task 1–5 之后。

**目标：** 贯通真实银行工具/确认结果、源Span终结、验签A2A业务投影、唯一根结算及原API/UI；只按真实证据关闭原五案，不扩大最小Core保留包或Workflow包。

**架构：** 独立消费线承接完整Core308d7bb、Runtime5839b98、solution7de1c14及结果保留已提交增量。业务投影采集独立于OTel；A2A扩展未验真只缺源，不改变根状态；平台复用P161的Inbox/Fact/投影和既有查询ACL。

**技术栈：** 既有Java17/Maven/JUnit、原生A2A服务、SQLite Session Outbox、平台H2和React/Vitest/Playwright，不新增中间件。

**依据：** [已确认消费合同](../specs/observability/design/79-银行工具业务结果消费与跨A2A合同-1019.md)及其§12本轮裁决、[五案配套测试](../tests/observability/Jiuwen-五案业务结果消费-测试设计与用例-1019.md)、[结果保留计划](Jiuwen-Core结构化工具结果保留-实施计划-1019.md)、[源锁](../reviews/observability/evidence/jiuwen-core-baseline-1019/source-lock.json)。

## 1. 全局约束与准入

- Core完整base `308d7bbfc2b2f8365e4dd47d8694c8c34fb18c31`，真实版本0.1.16；Runtime `5839b98cbc22c580b147d09b245abbbbdeefe7a4`；solution `7de1c14ebb3d43a6af7e9dec6f078af54cb7dc53`。不抽f9fc268文件、不带未提交OtelRail，静态import不代构建。
- 结果保留线仍`0.1.17-obs-tool-result-1`且manifest明示base0.1.16；只保存进程内结果，不加成功码、A2A、Span或可靠投影。Workflow用未改原0.1.16，不带本线或结果补丁。
- 本线目录`D:/GitHub/closures/bank-result-consumer-1019/`**已建立（Task 0，1020）**，下设core/runtime/solution/platform/repository/evidence。**坐标规则（1020 冻结）**：Task 0/1 阶段沿用结果保留线已提交的 `0.1.17-obs-tool-result-1`；**首次把本线 Core 生产修改装进制品时，必须按已批准合同改用 `0.1.17-obs-bank-consumer-1`**，并同步提交 runtime / solution 的依赖引用；**不得覆盖结果保留坐标、不得装为原 0.1.16**，不使用默认M2/其他闭包的OpenJiuwen制品。
- 正式构建只认00基线BOM：Core `308d7bb`原0.1.16、Runtime `5839b98`、solution `7de1c14`、平台 `9103b785`；case snapshot、上游develop、其他实验坐标不得混入本线classpath。
- 930 `OtelRail` 的实例字段root span并发串链不在Task 3顺手修：继续“每请求新建rail”并用`OJ-JAVA-07`守门；要移植develop `9ea84299`的按请求存放，单开Core补丁，manifest写base+patch，不并入本消费包。
- 平台能力输入固定为已提交P161树`9103b7857f085a928957b854594c8f638e1007c1`；主工作区86eb44c旧1.0不是接收能力基线。文档交付仍留dev-jiuwen，获准施工的新实现commit届时分别记录，不用base SHA冒作修后制品SHA。
- `BankTools`与`demo/*/upstream/`只读。余额仅在真实注册query_balance原始COMPLETED、合法数值/币种且无ok=false冲突时形成TOOL_STATUS等价码；API/回放同时显示来源及DEMO，不能编SUCCESS或交易结果码。
- `openjiuwen.business_result`只验签后采信，**两类出路必须分开（1020 合同对齐，见 79 §4.2/§7.2 与 00 R-97）**：
  1. **缺源**——无扩展、坏签名、绑定失败、版本不支持、**验签通过且未超限但语义不成立（`INVALID_EXTENSION`）** ⇒ 本机验证器写 `business_result_state=WAITING_SOURCE` + 对应 reason，**轮次照常物化、根终态不动**；reason 不从载荷照抄，客户端自称 `AVAILABLE` 不采信。
  2. **形状类**——**未知字段、`operations` 数量超限、对象或单事件容量超限** ⇒ 在 materialize 前**拒收或隔离**，**不记 `WAITING_SOURCE`、不自造 reason、不产生 UNKNOWN**（reason 枚举里没有「超限」）。
  无正文恢复；真实工具/传输失败与原根仲裁保持独立。
- 入口唯一Session记账者，入口owner时叶子Session Outbox不建；内部resume/callback/查询不open。D6根可COMPLETED、操作CANCELLED，不发TYPE_CANCEL/SESSION_CANCELLED，不改运行时取消率。
- 真根取消仍原1.0及既定Header，无Header纯旧1.0含SEC-03规则不变。新1.1拒收/隔离/等待及带Header取消UNKNOWN sessions零新增。
- 真实拒办及分类指标继续挂账，不改SCT-05子判据。94仍77 PASS/3 FAIL/13 NOT_RUN/1 SKIP；所有检查是原案子检查，不进入26、CR/WF、80或229分母。
- 不启停服务、不触库或改ACL；这些是未来执行阶段的任务描述。原工作区用户修改、既有制品、共享历史库、密码库保留。

## 2. 模块、父POM与构建范围（已核固定提交，未构建）

下表是**允许的实际模块范围**，不是声称构建通过。`-am`只带入本reactor真实依赖，必须记录最终解析模块；其他reactor的父POM/依赖显式按顺序发布到本线repository。solution不存在`common/agent-runtime-ext-java/agent-service-adapters/pom.xml`，禁止按该路径执行。

| 组 | 仓内POM/模块选择器 | 作用与排除 |
|---|---|---|
| C1 | Core `core/pom.xml`，独立模块`agent-core-java` | 本线自己的结果保留及源终结消费增量，实验坐标明确；不改agentteams支路、不借memory/retrieval全集构建 |
| R1 | Runtime根`pom.xml`，`service/agent-service-spec` | 新中立业务结果DTO/server-only上下文，不引Core/OTel/SQLite到spec |
| R2 | 同根，`service/agent-service-app` | A2A Task编解码/验真、实际远端结果和唯一根仲裁；父`service`及adapters-common是实际依赖 |
| R3 | 同根，`service/agent-service-adapters/agent-service-adapters-agentcore` | 回归普通/流式/hosted请求上下文转交；无必要不改handler生产逻辑 |
| S1 | solution `common/agent-core-ext-java/pom.xml`，tool-guardrail、react-rails、intent-suite三个叶子 | 按原目录全名`agent-core-ext-tool-guardrail`、`agent-core-ext-react-rails`、`agent-core-ext-intent-suite`选择，核意图友好失败输出与真实码；不引Studio模块 |
| S2 | solution `common/agent-runtime-ext-java/pom.xml`，`agent-service-spec-ext`、`agent-service-adapters/agent-service-adapters-agentcore-ext` | 实际ExtHandler、OtelRailBinding、远端观测、根可靠冻结；不建agentscope、versatile、bus全家桶 |
| B1 | solution `common/example/bank-intent-acceptance-demo/pom.xml`完整8模块 | bank-demo-common、intent-agent-runtime、balance-agent-runtime、transfer-agent-runtime、wealth-advisor-agent-runtime、wealth-purchase-agent-runtime、general-assistant-agent-runtime、acceptance-tests；上游银行源码不改 |
| A1 | 平台树`demo/mobile-bank-jiuwen-java/adapter/business-result/pom.xml`（拟新建） | 我方注册工具包装/确认rail观察和Demo能力配置，引用已提交BankTools，不修改upstream或整个原手机UI |
| P1 | 平台`observability/backend/pom.xml` | P161接收/规范化/受权查询最小增量，无新事实库、无默认真值回填 |
| U1 | 平台`observability/frontend/package.json` | normalizer、原回放/会话明细及测试；保留树、瀑布、动态图语义，不造图 |

Runtime额外父链为根`pom.xml`、`service/pom.xml`、`service/agent-service-adapters/pom.xml`；solution父链为根`pom.xml`、`common/agent-core-ext-java/pom.xml`、`common/agent-runtime-ext-java/pom.xml`和银行示例父POM。其他父依赖只可按锁定树及effective reactor确认，不按目录猜测。

**叶子进程装配矩阵（1020补，必须逐进程实现，不能只做一个入口adapter）**

| 进程 | 包装对象 | 产出与负控 |
|---|---|---|
| balance-agent-runtime | `query_balance`工具 | 余额成功/失败投影；未注册工具/缺数值/缺币种不造成功 |
| transfer-agent-runtime | `execute_transfer`工具 + `ConfirmationRail`组合包装 | 确认决定、等待耗时、转账回执/失败；取消0次执行 |
| wealth-purchase-agent-runtime | `purchase_wealth`工具 + `ConfirmationRail`组合包装 | 确认决定、等待耗时、购买回执/失败；取消0次执行 |
| entry Runtime | `a2a_delegate`远端失败 + 批成员聚合 | 远端错误码/业务投影消费；不解析叶子文本 |

A1以**共享库**形式被balance/transfer/wealth-purchase三个叶子依赖；由`BusinessResultAutoConfiguration`在叶子启动时包装AgentHandler的工具与rail，`demo/*/upstream/`应用源码不改。**不再采用“各叶子自建adapter-hosted等价运行时”的第二方案**；若某叶子无法在不改upstream的前提下完成包装，Task 2先红并单独裁决，不得退回复制确认词表。每个叶子都必须有“包装器未启用/工具未注册不产生成功投影”的负控。

结果线依旧C1→C2 Runtime→C3 core-ext→C4 runtime-ext→C5银行验收。消费线按C1/R1/R2/R3→S1/S2→B1→A1→P1/U1验证；receiver/query部署须先于打开A1新投影。Workflow独立重建自己的原Core及Runtime/ext/bank-demo-common，不借本线安装物。

## 3. 精确文件根与测试命令约定

为避免重复长路径，以下前缀与相对路径拼接后就是施工清单；**不是省略待查的`...`**：

| 前缀 | 在本线对应检出中的完整相对目录 |
|---|---|
| CJ/CT | core仓`core/src/main/java/com/openjiuwen/`及`core/src/test/java/com/openjiuwen/` |
| RS/RT | runtime仓`service/agent-service-spec/src/main/java/com/openjiuwen/service/spec/`及同模块`src/test/java/com/openjiuwen/service/spec/` |
| RA/RAT | runtime仓`service/agent-service-app/src/main/java/com/openjiuwen/service/app/`及同模块`src/test/java/com/openjiuwen/service/app/` |
| SE/SET | solution仓`common/agent-runtime-ext-java/agent-service-adapters/agent-service-adapters-agentcore-ext/src/main/java/com/openjiuwen/service/adapters/agentcore/ext/`及同模块test包 |
| AJ/AT | platform仓`demo/mobile-bank-jiuwen-java/adapter/business-result/src/main/java/com/bankdemo/jiuwen/result/`及同模块test包 |
| PJ/PT | platform仓`observability/backend/src/main/java/com/observability/`及同模块test包 |
| UI | platform仓`observability/frontend/src/` |

所有以下测试类是**拟新增**，不得描述为已经存在或通过。每Task统一步骤：①写该Task列出的RED断言并提交；②新输出运行测试、核失败确为预期行为；③最小实现并提交；④相同范围GREEN、核新XML与实际退出；⑤冻结本Task边界。新增类型未定义导致的编译RED单列，不能代替实际公开链路功能RED。

上游三个仓无Wrapper，执行阶段预检并冻结`D:/Program Files/apache-maven-3.9.16/bin/mvn.cmd`及JDK/SHA。每条Maven命令显式`-f`和`-Dmaven.repo.local=D:/GitHub/closures/bank-result-consumer-1019/repository`；不传上游不存在的observability.build.dir。定向`-Dtest`使用下列类名；reactor父模块允许无测试，目标叶子必须实际选中、XML测试数大于0。正式证据为全新输出/clean install后的退出与XML，不能拿固定调试目录签收。平台P1用默认时间戳输出；U1使用现有npm test/build。

命令模板仅供获准后执行，**本轮未运行**：

```powershell
& 'D:/Program Files/apache-maven-3.9.16/bin/mvn.cmd' -o '-Dmaven.repo.local=D:/GitHub/closures/bank-result-consumer-1019/repository' -f 'D:/GitHub/closures/bank-result-consumer-1019/runtime/service/agent-service-spec/pom.xml' '-Dtest=BusinessResultProjectionContractTest' test
```

其他定向测试以对应表列独立模块POM和测试类替换，父/依赖必须已由Task0在本线安装。正式完整回归不带`-Dtest`；B1显式`example-acceptance`并核非零选中，manual/外部依赖跳过单列，不把默认全skip算通过。

## 4. 审核重点

1. 新业务能力未验真只缺源，不得制造根失败或成功：由Task1/Task4/Task5/Task7共同断言。
2. 真实工具`ok=false`与COMPLETED冲突、合法0和未注册工具：Task2逐项正反控制，绝不改BankTools。
3. Span在实际终结者关闭前判ERROR，规划/派发/结果应用不能混用：Task3核导出的终态和end次数。
4. 部分投影、跨任务回调、幂等对象重排与旧1.0共存：Task4/Task6防串账、防覆盖、防UNKNOWN。
5. 真实确认取消与运行时取消分离，拒办源没到不减判据：Task2/Task5/Task8核工具次数、原取消计数和未签子门。

## Task 0：获准后才建独立检出与输入基线

**模块/文件：** 新线core/runtime/solution/platform四个检出及repository/evidence；各POM和manifest。**已建立（1020）。**

**当前状态（1020 晚）：已获批量准，Task 0 只建检出、未开 Task 6 / Task 7。** 结果保留线已独立提交并有 CR-12（附基线既有 `c6`/`b7`）与 C1–C5 证据，故本门放行。

- [x] 先核完整source-lock及原树状态；结果保留实现必须已独立审阅、提交且有CR12/C1至C5证据，记录精确增量commit，未产生时停在此门，不能从脏树install。
  > 记录：core `5caec55e`、runtime `50603dff`、solution `09e11c8e`、platform `9103b785`（P161）；祖先/增量提交见 `bank-result-consumer-1019/manifest.md §3`。
- [x] 用户批准本计划并明确开工后才创建四检出，Core只承接已批准结果保留提交加本线后续观测增量；Workflow和原结果线不修改。
  > 记录：`D:/GitHub/closures/bank-result-consumer-1019/` 四检出已建，均落本线分支 `line/bank-result-consumer-1019`；原结果保留线源码零改动。
- [x] Task0输入基线沿用已提交结果坐标，Runtime/solution属性统一，runtime-ext硬编码已属性化；manifest写sourceVersion=0.1.16及完整祖先/增量commit。**此勾选不表示新消费坐标已经提交或安装；首次将本线生产修改装包前必须完成下一门。**
  > 记录：`runtime/pom.xml` 的 `agent-core.version`、`solution/pom.xml` 的 `agent-core-java.version` 均为 `0.1.17-obs-tool-result-1`；`agent-runtime-ext` 两处均为 `${agent-core-java.version}`，字面量 0 处（由结果保留线已提交的 `2f1031f` 承接，本线无需再提交）；manifest 已写 `sourceVersion=0.1.16`。
- [ ] 本线首次生产修改制品准入：提交 `0.1.17-obs-bank-consumer-1` 与所有实际依赖引用；effective POM/classpath及内嵌Core只认本线来源，禁止覆盖结果坐标。
- [x] 按§2构建输入基线至A1前的依赖，收actual reactor/effective POM/classpath；不得从其他repo复制OpenJiuwen二进制补洞。基线失败不是新功能RED。
  > 记录：本线 Core 自建并安装至本线 `repository/`；Runtime spec/app/adapters、solution core-ext×3、runtime-ext×2、B1 八模块逐级 `install` 全部 `BUILD SUCCESS`；effective POM 与 classpath 已落 `bank-result-consumer-1019/evidence/`；未从其他 repo 复制任何 OpenJiuwen 二进制（`com/openjiuwen` 全部本线自建）。
  > ⚠ **准确表述**：以上 `install` 均带 `-DskipTests`，因此结论是「**检出、私有仓构建及依赖准入完成**」，**不等于业务回归通过**；业务回归是 Task 1 起各 Task 的定向测试与最终验收的事。

**准出：** 四树干净、实际三元组链接测试有据、只有本线Core坐标；基线静态import绿不能勾选该Task。

> **准出达成（1020）**：四树 0 修改 / 0 未跟踪（构建后复核仍干净）；依赖 Core 的 8 个目标模块唯一解析 `0.1.17-obs-tool-result-1` 且 classpath 指向本线仓；无 Core 的 spec/app/spec-ext 属设计约束。证据见 `bank-result-consumer-1019/manifest.md §6`。
> **本轮只到 Task 0**：**未开 Task 6 / Task 7**，下一项是 **Task 1 的 RED**。SCT-03/04/05/06 均未改状态；Workflow 闭包未建。

## Task 1：Runtime中立结果类型及缺源表示

**模块/文件：** R1；新RS`dto/BusinessOperationResult.java`、`dto/BusinessResultProjection.java`、`spi/BusinessResultContext.java`、`spi/BusinessOperationProfile.java`；RS`dto/ServeRequest.java`增加独立server-only业务槽，不复用P161身份/Span槽。新RT`BusinessResultProjectionContractTest.java`。

**接口：** projection包含已验证操作快照、AVAILABLE/WAITING_SOURCE与受控reason；业务context仅由服务端执行边界创建，JSON不可恢复。`ToolResultEvidence`不放入这些Runtime DTO，不让spec依赖Core/OTel。

- [ ] RED：原结果无业务投影；DTO能力合同验证序列化不能恢复业务context，push/查询不生成turn；空数组成功、未知state/reason、来源不完整却AVAILABLE均拒绝；profile缺失/未知工具不猜required，记WAITING_SOURCE。
- [ ] GREEN：落实合同字段/容量，`business_result_state/reason`只能本机生成；同上下文跨异步安全快照，普通旧请求无新字段时保持原输出。
- [ ] 提交并运行R1定向、新XML非零；安装已测spec仅到本线repo供后续模块编译。

## Task 2：真实工具成功与D6确认/取消投影

**模块/文件：** A1新AJ`BankBusinessResultProjector.java`、`BankBusinessResultBindings.java`、`ObservedConfirmationRail.java`（组合包装器，不继承）、`BusinessResultAutoConfiguration.java`；新AT`BankBusinessResultProjectorTest.java`、`BankConfirmationDecisionTest.java`。BankTools/BankInterruptRails只引用，不改原文件；各叶子按§2装配矩阵接入。

**接口：** 按合同§3 fromExecutedTool/fromConfirmation及不可变累积器，绑定实际执行记录；`ObservedConfirmationRail`持有原`ConfirmationRail`，调用原rail的`beforeToolCall`后观察post-state（`_skip_tool`、`ToolCallInputs.getToolResult()`、无异常且未skip推断approve/reject/interrupt），不继承final类、不复制词表；重放只读已冻结操作登记，不解析字符串。

- [ ] RED：真实query_balance原COMPLETED可投影；模型/metadata同名结果、未注册工具、缺数值/币种、ok=false冲突均不成功，合法0正控；演示代码不等银行交易码。
- [ ] RED：原确认rail真实approve/reject及再追问，确认只执行一次、取消0次；intent-change不生成CANCELLED；等待时间有真实起止，缺时刻/时钟倒退不造0；不能从“取消”普通话术生成标记；approve后工具失败保留CONFIRMED+FAILED；`RejectResult`为Map和String两种重放形态都不误判。
- [ ] GREEN：只在真实执行出口及原rail决定观察，OTel关闭仍工作；原工具返回及原确认词表保持，确认通过和工具最终执行分别记录。
- [ ] 提交后A1定向GREEN；不因该组件通过签SCT-03/05/06。

## Task 3：独立源Span终结消费，不改保留包

**模块/文件：** C1改CJ`extensions/tracerotel/OtelRail.java`、`extensions/tracerotel/OtelAgentHandler.java`及必要的`core/session/tracer/TraceAgentSpan.java`瞬时控制槽；新CJ`extensions/tracerotel/NativeToolTerminalResolver.java`、`extensions/tracerotel/NativeToolTerminalDecision.java`。S2改SE`middleware/otel/OtelRailBinding.java`、`middleware/otel/SessionFilteredAgentRail.java`、`middleware/otel/egress/OtelRemoteAgentCallerDecorator.java`。新CT`extensions/tracerotel/OtelBusinessTerminalTest.java`、SET`middleware/otel/BusinessSpanOwnerTest.java`。

**接口：** resolver读可信回调并给UNSET/OK/ERROR及受控码；handler在原end前消费最小决策。若需要TraceAgentSpan瞬时槽，必须显式忽略序列化，只传控制决策不传完整证据/业务对象。原构造器默认no-op，旧Span路径不改。

- [ ] RED：友好force-finish后最终导出SpanData仍错误；onPluginEnd/endAndPop不能把先前真实错误覆为OK；重复回调end一次，不影响另请求/LLM。
- [ ] RED：真实中断/派发/结果应用区分，已结束规划Span不可被补改；Future正常完成但远端实际失败时dispatch在结束前ERROR，等待不伪成功。
- [ ] GREEN：只改本线真实绑定owner，不换agentteams栈、不在demo再造Tool/LLM Span；失败控制码治理，不输出完整ToolResultEvidence。
- [ ] 提交后C1/S2定向GREEN；SDK关闭/采样0时业务投影仍有效，Span不能控制可靠真值。

## Task 4：A2A验签、Task持久与恢复

**载体前置（与D1合包，不跳过下列A2A门）：** 按总控§11.7先将受信capture绑定ServeRequest server-only槽，经现有handler requestSessionEnvs传到Agent；rail只获取同一实例，不在beforeInvoke替换。AgentSessionApi实际API为getEnv，BaseSession为config().getEnv，不用getState读env；实际ExtHandler已按请求上下文/观察条件开启显式session，本能力只增加受信opt-in，不全局改基类默认false。R1活跃capture只用中立SPI，Task持久保存受治理快照/operation/confirmation关联，不保存A1/Core活对象；相同operation的不同attempt全部保留，回调内部去重用完整执行身份。三叶子须经共享装配包装原确认rail、默认关闭且可回退，不以手工new执行rail冒充AutoConfiguration已完成。对应RED及文件责任已列总控§11.7包一，先对单参生产rail和原确认delegate实链验收。

返修补正：容器多attempt和不覆盖小项已有实现，不重做；但new-if-missing不代受信边界。关闭能力时保留原确认delegate，不装观察wrapper；开启时确认结果写同一capture，不用ObservationSinks日志给平台恢复真值。新增helper须真正构造FAILED/原非空码/TOOL_CODE，不能字段错位仍只数条数。P5低级入口与生产prepared入口契约及修补范围依总控§11.8，不能用三条组件红反推生产未预分配。

**模块/文件：** R2改RA`controller/a2a/A2AAgentExecutor.java`、`controller/a2a/client/A2ARemoteAgentClient.java`、`controller/a2a/client/RemoteCallOutcome.java`、`orchestrator/RemoteInvocationBatchMapper.java`、`orchestrator/RemoteInvocationBatchCoordinator.java`；新RA`controller/a2a/BusinessResultExtensionCodec.java`、`controller/a2a/BusinessResultLinkVerifier.java`、`controller/a2a/BusinessResultKeyRegistry.java`、`controller/a2a/BusinessResultCanonicalizer.java`。新RAT`controller/a2a/BusinessResultA2aContractTest.java`、`orchestrator/BusinessResultTaskRecoveryTest.java`。

**接口：** 扩展键openjiuwen.business_result精确schema1；服务对签名绑定当前delegation/task/request摘要，验证成功才Verified。RemoteCallOutcome新增可选中立投影、保留旧构造入口；Task终态/push/query统一codec，不解析TextPart。密钥只从受控环境/密码库注入，启动缺失即fail-closed；keyId轮换允许旧key重叠期、吊销立即失效；canonical JSON采用RFC 8785 JCS或等价精确规则；签名同时绑定TaskState/终态事件类型，签名正文与TaskState矛盾时拒收业务投影。

- [ ] RED：真实HTTP/A2A流/非流；合法MAC可验证，坏MAC/错key/无扩展/未知版本/旧绑定均WAITING_SOURCE，原根COMPLETED不因此FAILED；不从正文补码/金额、不新增UNKNOWN。
- [ ] RED：canonical JSON黄金向量（嵌套键序、数组序、`1.0`与`1`、`-0.0`、NFC/NFD、重复键、NaN/Infinity）；keyId轮换/吊销/未知key；签名正文与TaskState矛盾拒收；缺key启动fail-closed。
- [ ] RED：同sid不同task、同toolCallId跨系统、旧回调迟到、重复/冲突响应；只当前真实绑定有效。部分验证只保存可信条目、不填全轮成功码。
- [ ] GREEN：服务对配置/密钥不当身份字段，来源以配置认证结果为准；冻结投影写原Task状态，恢复读同冻结字节，不重跑工具、不创建叶子Session Outbox。
- [ ] 提交后R2定向GREEN；恢复/安全测试实际走统一Task序列化路径，不只测Java对象。

## Task 5：唯一根策略与可靠冻结

**模块/文件：** S2改SE`agentfw/JiuwenCoreAgentExtHandler.java`、`middleware/otel/session/InputTurnBoundaryFactory.java`、`middleware/otel/session/SessionEventProjection.java`；新SE`middleware/otel/session/BankBusinessSettlementPolicy.java`（仅adapter注入的profile实现，不放银行规则硬编码）、`middleware/otel/session/BusinessResultProjectionEncoder.java`、`middleware/otel/session/BusinessOperationRegistry.java`。R2必须改RA`input/RootInputInvocation.java`及`controller/a2a/A2AAgentExecutor.java`的阻塞/流式接纳点，不新建第二仲裁者。新SET`middleware/otel/session/BusinessResultSettlementTest.java`。

**接口：** source policy输出原根失败候选；finish仅由原Runtime实际接纳后触发。根状态及business_result/state/reason同一次freeze/appendOnce，重投不重算。**根接纳优先级按合同§5**：业务FAILED必须在`RootInputInvocation.finish`、`DeferredSettlement.accept`、`A2AAgentExecutor`阻塞/流式四条路径进入原失败路径，不得被`accept(COMPLETED)`或`executionOutcome()==COMPLETED`覆盖；waiting/真实取消优先。操作注册表与银行profile由adapter注入，solution只消费中立SPI。

- [ ] RED：required真实失败最终一次TURN_FAILED/outcome=error；optional失败/真实恢复不误杀根；未验签只WAITING_SOURCE，不制造TYPE_ERROR或业务失败。
- [ ] RED：`RootInputInvocation.finish`、`DeferredSettlement.accept`、`A2AAgentExecutor`阻塞/流式四条路径，业务FAILED均不被COMPLETED覆盖；waiting/真实取消优先；无confirmed root不结算。
- [ ] RED：D6根COMPLETED/操作CANCELLED、资金工具0执行、无TYPE_CANCEL/SESSION_CANCELLED/取消率变化；一成一败保留MIXED，等待outcome_reason仅WAITING_USER。
- [ ] RED：entry唯一记账、leaf不建Outbox、直连自身owner一次；stream/non-stream/hosted/动态目标、callback/查询无新open；旧根取消Header/冻结重试回归。
- [ ] GREEN：输入身份仍P161 server-only；已接纳取消/等待/失败不被晚到候选覆盖。所有版本/开关按原兼容边界，可靠采集独立于OTel。
- [ ] 提交后S2/R2相关定向GREEN；不靠平台改根状态补source缺陷。

## Task 6：平台接收、规范化幂等及UNKNOWN守门

**模块/文件：** P1改PJ`session/SessionEventIngestService.java`、`session/SessionEnvelopeCanonicalizer.java`、`session/SessionMaterializer.java`、`ingest/SafeProjectionMasking.java`；新PJ`session/BusinessResultProjectionValidator.java`；新PT`session/SessionBusinessResultContractTest.java`。

**接口：** 仅1.1新增可选business_result及受控state/reason；旧1.0及无能力旧1.1保持；现有Fact CLOB存储，非法形状先拒收/隔离，禁止提前materialize UNKNOWN。嵌套`business_result`必须递归脱敏、递归键排序（数组保序）；64KiB是发送侧单事件上限，100条批量仍受1MiB约束，一条超大不得拖垮整批。

- [ ] RED：合法对象、受控WAITING_SOURCE、部分投影、未知字段/超限、真实0/精度、原字段标量限制；AVAILABLE不可缺完整已验证对象，坏扩展字段不能写进可信结果。
- [ ] RED：嵌套receipt字符串含secret/PII递归脱敏；嵌套键换序同ID幂等；17操作/24KiB/64KiB边界；100条批量中一条超大不静默丢其他事件。
- [ ] RED：同ID重排对象键幂等、任一业务值/缺源原因变化409、跨版本双序/并发；UNKNOWN对拒收/隔离/合法等待/带Header旧取消均零增量。
- [ ] RED：纯旧无Header1.0的SEC-03仍原202/UNKNOWN；启动守卫保持，不因本能力收紧旧路径或清库。
- [ ] GREEN：新对象写前治理/递归规范化、尺寸检查及版本限定validator，不扩大任意nested JSON；source真实终态保持，不由属性派生失败。
- [ ] 提交后P1定向GREEN、owned重建/重启事实守恒；receiver先准入再允许source打开可选投影。

## Task 7：完整查询与原API/UI回放

**模块/文件：** P1改PJ`service/SessionService.java`，新PT`service/SessionBusinessResultQueryTest.java`；U1改UI`api/normalizers.js`、`components/SessionReplay.jsx`、`components/SessionDetailModal.jsx`，新UI`api/__tests__/businessResult.test.js`、`components/__tests__/SessionReplay.businessResult.test.jsx`。

**接口：** 原受权轮详情并列返回businessResult及availability/reason，不以旧businessOutcome=status假作新业务结果。businessResult至少含`scope`、`summary`、`operations`；state/reason从可靠事实可重建；成功不写旧`business_result_code`或标legacy；列表/详情及深链复合身份不改。

- [ ] RED：余额码来源TOOL_STATUS与DEMO同时可见；取消显示本轮结束/业务已取消未执行，确认通过不等交易成功；一成一败/部分缺源不伪全成功。
- [ ] RED：`scope=DEMO`、`summary`与operations一致；成功不写旧标量或标legacy；旧UI不把业务取消当运行时取消，也不把确认通过当交易成功。
- [ ] RED：坏签名/无扩展同轮持久、重启后API/DOM仍WAITING_SOURCE；未授权系统/同sid多producer不可读，无原文猜测，UNKNOWN不混普通业务列表。
- [ ] GREEN：复用原页面组件，缺源与EVT-09三态一致；不新增图定义、边或金融receipt，不改旧会话status含义。
- [ ] 提交后P1/U1定向GREEN，再一次完整前端测试/build；后续未改相同源码则最终报告引用，不重复全量。

## Task 8：获准后一次原生窗口合批采证

**模块/文件：** A1、原手机UI及本线owned平台；新可复跑`test/observability/jiuwen_business_result_e2e.spec.js`和`test/observability/jiuwen_business_result_reconcile.py`，当次输出仅tmp/test。

- [ ] 先核receiver、registry、服务对验签、classpaths、业务/遥测全部owned目标；只从既有密码库读秘密、不打印，不借原手机UI脏源码改业务。
- [ ] 同一冻结制品跑真实余额、叶子已注册后运行期停服的真实失败、确认、另会话取消；一次采Outbox→Inbox/Fact→API/DOM及Span/Meter/日志，逐案核门，共用证据不等于合并判据。
- [ ] 合批补采样0/SDK关、流/非流、恢复/幂等/旧兼容；根运行取消仅复用既有路径，不新增取消类型。所有故障恢复后核card，不能让后案失去委托前置。
- [ ] SCT-05真实拒办及分类指标无源仍挂账，不改子判据；SCT-06只有两条真实链与回放完整才可改状态。无真机证据三FAIL保持，不能靠组件测试撤签。

## Task 9：完整fresh、冻结及独立审核

- [ ] 从最终已提交树串行完成C1、R1/R2/R3、S1/S2、B1、A1和P1的完整fresh；B1验收profile选中非零，外部skip逐项登记。U1同SHA报告可复用。
- [ ] 核实际退出、新XML、完整effective POM、依赖树和jar/classpath SHA；清理仅限解析核实的新闭包模块target。默认M2、原运行闭包/用户WIP/共享历史库不变。
- [ ] 独立审核确认最小Core包未扩、Workflow原Core未改、消费单独制品；source状态/坏签名缺源/根仲裁/UNKNOWN/ACL/秘密无越界。
- [ ] 测试报告按原五案逐子门给证据，重算94，保持拒办/分类欠源、26/CR/WF/80/229分账；不得以静态检查或合同确认签功能PASS。

## 5. 原案与任务对应/批次准出

| 原案 | 承接Task | 未满足时处理 |
|---|---|---|
| SCT-03 | 1、2、3、4、5、6、7、8、9 | 缺真实query_balance原状态、DEMO/来源、工具Meter或两UI对账仍NOT_RUN |
| SCT-04 | 3、4、5、6、7、8、9 | 必须真实运行期失败、TOOL终态ERROR及Replay ERROR，组件绿不撤FAIL |
| EVT-06 | 4、5、6、7、8、9 | 真实失败码及outcome=error未齐仍NOT_RUN，验签缺源不可冒业务失败样本 |
| SCT-05 | 2、4、5、6、7、8、9 | D6可证明取消子腿；真实拒办/分类源欠缺继续挂账，不整行PASS |
| SCT-06 | 2、4、5、6、7、8、9 | 真实确认/取消各一链、次数/等待/回放完整才签，未真跑仍FAIL |

减少重复：每Task只定向RED/GREEN，组件接口联调按模块合批；Task8一次原生窗口采适用多案，Task9一次最终完整回归。只有源码/配置/输入变化或失败才复跑影响面；休眠/暂停期间耗时不签性能。当前所有Task未执行，计划完整不等于允许开工。

## 6. 问题跟踪与本次交付状态

- 已处理：验签/缺扩展不误改根失败；补持久WAITING_SOURCE及部分结果；实际module/父POM核对；Core源锁/实验坐标/Workflow未改版明确。
- 继续挂账：真实拒办源、分类指标，均不改SCT-05原判据；新增消费实现commit与制品只能获准施工后产生，当前不伪填。
- 本轮只交付模块清单与RED/GREEN计划、合同裁决同步及文档检查；没有创建检出、改生产代码、构建、安装、启动服务或改库。

请审阅本计划。只有明确批准实施后，才进入Task0；不把“D6可以施工”的合同范围确认解读为本轮已获开工许可。
