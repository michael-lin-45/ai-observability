# Jiuwen Core 结构化工具结果保留实施计划

> **执行约束：** 本计划用于逐任务实施。只有用户审阅本计划并明确说“开始实施”后，才可以执行 Task 0。执行时按 `superpowers:executing-plans` 逐项推进。**当前状态：Task 0未执行，结果保留线尚无独立提交/CR12/C1至C5证据；消费线Task 0以此为前置，未产生前不能创建消费线检出。**

**目标：** 让 Core 的 ReAct、DeepAgent 及 task-loop 结果链保留真实工具失败和确认轨取消信号，同时保持旧响应内容、Map 键和协议不变。

**方案：** 在实际工具/确认轨结果产生处采集请求局部、不可变的 `ToolResultEvidence`，通过进程内 Map 兼容附加通道贯穿 ReAct、DeepAgent 和 task-loop 复制点；不序列化、不新增 A2A 字段。Core、Runtime、solution 从已批准提交创建独立闭包，使用专用 Maven 仓和新 Core 坐标 `0.1.17-obs-tool-result-1`。

**技术栈：** Java 17、经版本/SHA预检的本机Maven、JUnit、Jackson兼容性测试、openJiuwen Core ReAct/DeepAgent、Runtime与solution reactor。三个固定仓均没有Maven Wrapper。

**依据：** [Core 接口签名设计](../specs/observability/design/79-Core结构化工具结果保留-接口签名设计-1019.md)、[独立闭包设计](../specs/observability/design/79-Core结构化工具结果保留-独立闭包设计-1019.md)、[CR/WF 测试设计](../tests/observability/Jiuwen-Core结果与Workflow模式-测试设计及用例-1019.md)。

## 全局约束

- 1019用户已确认五案消费合同及完整源锁，但只许补模块/RED/GREEN计划；不得加入成功码、Span状态、根策略或A2A字段到本最小保留计划。结果线组件绿仅是五案前置，消费实施另见[独立计划](Jiuwen-五案消费独立增量-实施计划-1019.md)，不开工。
- Core基线：`308d7bbfc2b2f8365e4dd47d8694c8c34fb18c31`，完整930源/原0.1.16；Runtime：`5839b98cbc22c580b147d09b245abbbbdeefe7a4`；solution：`7de1c14ebb3d43a6af7e9dec6f078af54cb7dc53`。见本次source-lock.json，不再使用f9fc268。
- Core 制品唯一坐标为 `com.openjiuwen:agent-core-java:0.1.17-obs-tool-result-1`；不得把修复版伪装为 `0.1.16`，不得覆盖默认 `~/.m2`。
- **930 root span 并发缺陷不在本包修**：继续每请求新建 rail，并用 `OJ-JAVA-07` 守门；若要移植 develop `9ea84299` 的“root span按请求存放”，单开 Core 补丁，manifest 写 base `308d7bb` + patch，不并入本结果保留包，也不带进 Workflow。
- 专用 Maven 仓为 `D:/GitHub/closures/core-tool-result-1019/repository`；每条 Maven 命令显式传入该路径，不将凭据或 Maven settings 复制进闭包。
- 不带入现有 Core、Runtime、solution 工作区中的未提交内容；不改 `upstream/`、P161协议、A2A、运行时取消率、Span映射或指标公式；不混入 Workflow 闭包。
- 失败证据只接受实际工具结果中的精确 `Boolean.FALSE` 与非空 `code`；取消只接受可信工具/确认轨结果中精确的 `CANCELLED`。
- 不从话术、用户输入、metadata、任意 Map、事件、Span、日志或序列化 JSON 推断证据。单个工具取消不升级为根任务取消。
- SCT-04/05/06 在后续原生银行整链复跑通过前继续 FAIL；Core 组件测试不改正式94案账本。
- 本计划只供审阅。闭包创建、改代码、构建、私有安装、服务启动及正式用例签收各有独立门。

## 审核重点

- 值类型不匹配或缺码：只接受精确布尔值 `false` 和非空字符串 `code`，不得把字符串 `"false"` 或推测的错误码转成事实。
- 确认轨可以在未调用资金工具时返回可信 `CANCELLED`；保留该结果不改根任务结算。
- 普通返回、force-finish、流式终帧、callback替换及DeepAgent外层/round复制均需保留证据，旧JSON与帧数不变。
- 并行工具和真实重试保留各自调用身份与序号；包装层只去重相同 `invocationId + ordinal` 的复制件。
- 证据不得跨请求、会话或callback泄漏，也不得进入日志、Span、序列化内容或普通用户输入。

---

## Task -1：完整源锁核验门（已完成静态比选，构建待验）

本轮用户明确确认Core308d7bb原0.1.16、Runtime5839b98、solution7de1c14源锁；f9fc268别名文件不抽、OtelRail WIP不带。以下是已审闭包输入变更后的计划补充，不授权创建检出。manifest必须同时写真实sourceVersion=0.1.16与实验坐标0.1.17-obs-tool-result-1。

### 模块清单与RED/GREEN安排补齐

| 次序 | 实际POM/选择器 | 本包验证，不扩大范围 |
|---|---|---|
| C1 | Core `core/pom.xml`独立模块 | Task1采集CR01/02/04/05/06/07、Task2返回CR03/10、Task3复制CR08/09/11，Task6核CR12准出；每组RED提交→失败取证→GREEN提交→新XML |
| C2 | Runtime根`pom.xml`，`service/agent-service-app`及`service/agent-service-adapters/agent-service-adapters-agentcore`，连同`-am`真实依赖 | 依赖只含spec、adapters-common和父链；普通/流式、同sid策略、P161等待/取消回归，不增加业务消费 |
| C3 | solution `common/agent-core-ext-java/pom.xml`，`agent-core-ext-tool-guardrail`、`agent-core-ext-react-rails`、`agent-core-ext-intent-suite` | 确认轨API、友好失败结果及最小carrier兼容；不引Studio DSL |
| C4 | solution `common/agent-runtime-ext-java/pom.xml`，`agent-service-spec-ext`、`agent-service-adapters/agent-service-adapters-agentcore-ext` | 原ExtHandler、单owner/P161输入回归；父POM字面Core版本改属性引用并提交，不改Span/A2A/可靠词表 |
| C5 | solution `common/example/bank-intent-acceptance-demo/pom.xml`完整8模块 | bank-demo-common、intent-agent-runtime、balance-agent-runtime、transfer-agent-runtime、wealth-advisor-agent-runtime、wealth-purchase-agent-runtime、general-assistant-agent-runtime、acceptance-tests；显式example-acceptance，manual缺外部依赖不假签 |

solution没有`common/agent-runtime-ext-java/agent-service-adapters/pom.xml`，不得向不存在的父POM发构建；使用runtime-ext根直接选择叶子。Task4依赖检查先RED，改属性/字面量并提交后GREEN；Task5仅在最终已提交树合批C1至C5完整fresh，不每条CR重跑全链。所有构建在获准后，模块/测试清单不是构建结果。

用户已授权比选并重冻输入，选择完整930308d7bb，原f9fc268的API不匹配保留历史但不再带入此源锁。静态120个显式import未缺类型、确认轨四API存在；不等于构建或运行通过。Task 0获准执行时必须核full SHA/tree/POM SHA，结果实验坐标仍0.1.17-obs-tool-result-1，manifest明确上游base0.1.16。不得用旧jar补齐未过的链接门。

所有RED/GREEN状态先在独立检出提交再测试，失败保留其commit和退出结果，修复另提交。新API不存在引起的编译失败单记合同RED；功能RED使用基线已有公开API触发并断言证据缺失，二者不互代。正式构建和任何install均只认已提交树。

## Task 0：冻结输入并建立独立 Core 闭包

**位置：** 仅在用户批准实施后创建 `D:/GitHub/closures/core-tool-result-1019/{core,runtime,solution,repository,evidence}`。

**产出：** 记录完整提交/tree ID、初始工作区状态、Maven坐标和私有仓路径的清单。

- [ ] 核实三个固定提交均存在，记录完整 SHA 和 tree ID。
- [ ] 从固定提交创建干净检出，不复制任何未提交或未跟踪文件。
- [ ] 记录基线 POM 版本和依赖引用，确认没有选择默认 Maven 仓或旧闭包仓。
- [ ] 目标目录或分支若已存在，先核实身份并另选唯一后缀，不能覆盖。

**通过条件：** 三个检出干净且与输入清单一致；尚未构建；私有 Maven 仓只属于本闭包。

## Task 1：为证据类型和可信采集规则先写 RED

**文件：**

- 新增 `core/src/test/java/com/openjiuwen/core/singleagent/ToolResultEvidenceTest.java`
- 新增 `core/src/test/java/com/openjiuwen/core/singleagent/AbilityManagerToolResultEvidenceTest.java`
- 新增设计中规定的证据record/carrier/collector生产文件。
- 测试930真实railedExecuteSingleToolCall、railedExecuteStreamSingleToolCall的原始工具结果及可信skip分支；旧develop的executeAfterBeforeToolCall/skippedResult不适用。

**接口：** ToolResultEvidence最小字段、carrier和只读context getter不变；内部collector从930真实AbilityManager.ToolExecutionEntry采集，覆盖普通/流式与可信skip。buildToolCallbackContext构造完成后绑定collector，不新增initializeLoop重置。

- [ ] 写 CR-01/02/04/05/06/07：精确布尔类型、非空码、精确 `CANCELLED`、确认轨时资金工具调用数为0、伪造metadata/回答不产生证据、失败和取消两组字段独立保留、两个并行工具逆序完成但 toolCallId/ordinal/agent 归属不变。
- [ ] 提交RED测试状态后跑Core定向测试；功能RED确认失败原因是证据未产生或不可信输入被接受。新接口编译RED单列，路径错误不算功能RED。
- [ ] 实现不可变证据值、请求局部收集器、子context绑定、稳定 invocation/ordinal 身份及真实采集点。
- [ ] 提交最小实现后重跑定向测试，确认正反控制通过且旧工具结果未变；若仍失败则修复后新提交再测。
- [ ] 记录RED/GREEN的不同commit和新XML，未提交树不构建或安装。

**验收命令：** 预检并冻结本机Maven可执行文件，当前只读核实为`D:/Program Files/apache-maven-3.9.16/bin/mvn.cmd`；使用该绝对路径、独立Core POM的`-f`及`-Dmaven.repo.local=D:/GitHub/closures/core-tool-result-1019/repository`。首次合同测试与正式回归清理已核实的新闭包模块target以取得新XML，不使用上游不存在的observability.build.dir参数。本轮未运行命令。

## Task 2：贯穿 ReAct 普通与流式输出

**文件：**

- 修改 `core/src/main/java/com/openjiuwen/core/singleagent/agents/ReActAgent.java`
- 新增 `core/src/main/java/com/openjiuwen/core/singleagent/internal/ToolResultOutputs.java`
- 新增 `core/src/test/java/com/openjiuwen/core/singleagent/agents/ReActAgentToolResultEvidenceTest.java`

**接口：** 消费 callback context 的证据快照，按已批准签名生成 Map 兼容的进程内carrier。

- [ ] 写 CR-03/10：普通与force-finish、流式与非流式、`AFTER_INVOKE`替换、不可变快照、旧Map相等、JSON相等、旧帧数与result_type不变。
- [ ] 通过真实公开 ReAct 路径确认测试先因carrier丢失而失败。
- [ ] 在既有返回和终帧路径转交证据；在callback替换之后附加，不改变旧Map条目。
- [ ] 检查序列化不输出证据字段，普通Map/JSON不能被识别成可信carrier。
- [ ] RED测试和GREEN实现分别先提交后执行，记录两次结果。

**通过条件：** CR-03/10在公开API上通过；旧JSON键值、正文及帧数逐项不变。

## Task 3：贯穿 DeepAgent 与 task-loop 结果复制

**文件：**

- 修改 `core/src/main/java/com/openjiuwen/harness/deep_agent/DeepAgent.java`
- 修改 `core/src/main/java/com/openjiuwen/harness/task_loop/CoreTaskLoopEventExecutor.java`，仅结果Map复制
- 修改 `core/src/main/java/com/openjiuwen/harness/task_loop/TaskLoopEventHandler.java`
- 新增 `core/src/test/java/com/openjiuwen/harness/deep_agent/DeepAgentToolResultEvidenceTest.java`
- 在 `core/src/test/java/com/openjiuwen/harness/task_loop/` 增加结果复制测试。

**接口：** 调用 `ToolResultOutputs.read/copyPreservingEvidence/attach`，在round与外层Map之间转交相同的invoke证据。

- [ ] 写CR-08/09/11：多round、真实重试、同会话下一输入、新会话并行、子context初始化、OutputSchema终帧抽取；覆盖Executor的castMap/processing与completion DataFrame/iteration结果复制，再覆盖handler的future/getLastResult/normalizeMap；同时断言内存可读、序列化不可读。
- [ ] 确认公开DeepAgent/task-loop路径因复制丢失证据而先红。
- [ ] 只改结果复制；保留所有真实重试，仅对相同 `invocationId + ordinal` 包装复制去重。
- [ ] 断言同sid拒绝、队列、调度、旧输出及外部输入轮数均未变化。
- [ ] RED测试和GREEN实现分别先提交后执行，记录两次结果。

**通过条件：** CR-08/09/11在公开返回链通过；调度与同sid策略不变。

## Task 4：固定新坐标并对齐 Runtime/solution POM

**文件：**

- 仅修改隔离Core检出的 `core/pom.xml` 新版本声明。
- 对齐 Runtime 的 `agent-core.version` 属性和获批C2 reactor依赖。
- 对齐 solution 的 `agent-core-java.version`，将 `common/agent-runtime-ext-java/pom.xml` 写死版本改为该属性。

- [ ] 写依赖解析检查：任何消费者不得解析 Core `0.1.16`、多个Core版本或私有仓之外的Core制品。
- [ ] 确认检查先在原属性/字面量不一致处失败。
- [ ] 按设计改POM并在对应隔离检出提交。
- [ ] 生成 effective POM、dependency tree、最终应用classpath；核实字面量已消失且只解析一个Core坐标。

**通过条件：** C2至C5均只解析 `0.1.17-obs-tool-result-1`；不能只靠命令行 `-D`掩盖POM字面量。

## Task 5：按C1至C5构建完整 Core 与消费者

**产物：** 只写入独立闭包私有仓与新构建目录。

- [ ] 完整运行Core模块测试；通过后只将已提交、已测Core制品安装到私有仓。
- [ ] 运行Runtime C2 reactor：`service/agent-service-app`、`service/agent-service-adapters/agent-service-adapters-agentcore`及实际reactor依赖，启用测试。
- [ ] 运行solution C3、C4模块及实际依赖，然后完整运行C5 `bank-intent-acceptance-demo` acceptance-tests reactor；必须显式启用`example-acceptance` profile，核对example.acceptance.skip已false、选中类/用例数和新XML。默认feat-020与manual排除分开记录，外部依赖未就绪不得硬签manual。
- [ ] 每阶段记录实际命令、进程退出码、新XML、skip原因、effective POM、dependency tree及jar/classpath SHA；保留失败和修复证据。
- [ ] 不跳测试；Maven进程未退出或只看到末尾 `BUILD SUCCESS` 不算整体通过。

**命令约束：** 使用冻结的Maven绝对路径，每次显式传`-f`及`-Dmaven.repo.local=D:/GitHub/closures/core-tool-result-1019/repository`；从固定POM核模块选择器、profile和test groups，不使用skipTests代验收。只允许清理新闭包经解析核实的模块target，旧仓、默认M2及共享库不动。

## Task 6：冻结并独立审核 Core 闭包

**产物：** 在 `D:/GitHub/closures/core-tool-result-1019/evidence/` 保存闭包清单和报告；只有实际证据生成后才回写关联测试报告。

- [ ] 对照新鲜测试报告、POM、依赖树、制品及最终classpath核对CR-01..CR-12。
- [ ] 确认默认 `~/.m2`、旧闭包、共享库、现有WIP检出和原服务配置不变。
- [ ] 独立复核字段来源、异步复制、callback替换、序列化和测试覆盖。
- [ ] Core组件结果单独报告；SCT-04/05/06须等原生银行消费者及Replay/Span证据，不由Core组件绿灯改判。

**通过条件：** 闭包清单可复现且独立审核完成；没有声称Core单测关闭正式94案。

## 审阅门

减少重复跑测：每次改动先做对应CR定向测试并按阶段保存RED/GREEN日志/XML后再清理本线target；最终已提交树一次完整Core及C1至C5回归，审核只有发现变更/失败才复跑影响范围。相同已冻结源码和制品的报告可用于同一范围多个验收点，不因换文档而重跑整套。

这份文件仅为实施计划，闭包尚未创建、实现尚未开始。请先审阅本计划；收到明确“开始实施”后才进入Task 0。
