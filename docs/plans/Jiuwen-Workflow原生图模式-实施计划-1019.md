# Jiuwen 原生 Workflow 银行业务模式实施计划

> **1022接续：** 详设/原模块计划继续有效，独立Workflow目录本轮实核仍未建立；可连续实施的完整指令更新为[1022全遗留提示词](Jiuwen-Java高码全遗留闭环-下发提示词-1022.md)。用户实际下发后按总控§11 D4接续，不重复送审同一设计；仍不混消费Core补丁、共享历史库或其他WIP。本轮只更新调度文档，不建立闭包或运行构建。

> **连续执行入口补记（1020）：** 详设已经批准，闭包尚未创建；下方“等待设计确认/未授权施工”保留各节点历史。用户下发[连续执行提示词](Jiuwen-Java高码连续执行-下发提示词-1020.md)后才授权本计划Task -1至8。新调度以[16案连续总控](Jiuwen-Java高码16案连续执行总控-1020.md)为准：独立未改Core/repository、只读余额理财、平台改动明确commit汇入单一集成树，不改原DeepAgent或冻结结果线，五案真跑前仍NOT_RUN。

> **执行约束：** 本文件是分任务实施计划，不是施工授权。只有用户审阅本计划并明确说“开始实施”后，才可执行任务 0；随后按任务顺序施工并逐项留证。当前状态为设计已通过、计划待审，本计划本身不授权创建闭包、改代码、构建、安装或启动服务。

**目标：** 新增一个独立、真实执行的只读 Workflow 银行模式，以余额查询与理财推荐承接原生图定义和多轮运行证据；保留现有 DeepAgent 服务、入口及已采集调用视图。

**方案：** 启动时冻结不可变`WorkflowPlan`注册表，同一个计划对象同时供Core Workflow编译执行和规范化图定义导出使用；每个run编译新的执行实例绑定独立context，不跨请求复用可变Workflow。新模式使用独立Java服务、网关、producer和可靠图发布台账；不从Span顺序推断图，不拆父Span伪造顶层run。

**技术栈：** Java 17、openJiuwen Core Workflow API、Runtime 0.1.3、solution 0.1.2、Spring Boot 4 服务依赖、Python 标准库网关、React/Vite/Vitest、现有 Graph Topology/Run API 与 OTLP 归档。

**依据：** [已通过的 Workflow 详细设计](../specs/observability/design/79-原生图构建期定义-设计草案-1019.md)、[Core 与 Workflow 测试设计](../tests/observability/Jiuwen-Core结果与Workflow模式-测试设计及用例-1019.md)、[Jiuwen 高码验收用例](../tests/observability/Jiuwen高码银行业务验收载体-测试用例-1014.md)。

## 全局约束

- Workflow闭包使用完整930 Core `308d7bbfc2b2f8365e4dd47d8694c8c34fb18c31`，保持其真实原版0.1.16；Runtime5839b98、solution7de1c14不变，完整值见source-lock.json。旧“未改Core0.1.17”已作废，不把新base伪装成其他版本。
- Workflow 闭包为 `D:/GitHub/closures/bank-workflow-1019/`，分别放置 `core/`、`runtime/`、`solution/`、`platform/`、`repository/` 和 `evidence/`。其私有 Maven 仓不得与 `core-tool-result-1019`、P161、默认 `~/.m2` 共用。
- `platform/` 是施工获准后从 `mobile-ai-bank-demo` 的 `dev-jiuwen` 创建的干净检出；记录真实提交/tree ID，不复制脏文档或源代码 WIP。Workflow 实现仅放在 `demo/mobile-bank-jiuwen-java/adapter/workflow-bank/`，禁止改 `demo/*/upstream/`。
- `D:/GitHub/mobile-ai-bank-ui` 当前检出为 `3ffd3ab` 且有用户未提交修改；E2E前记录最新HEAD/status，仅读取和运行，不覆盖、不清理、不提交该检出。旧路径mobile-bank-ai-ui作废。
- 保持 DeepAgent 进程与 `/api/bank/chat` 原样。新网关默认端口 `18410`，新 Java 应用默认端口 `18411`，独立原生 UI 默认端口 `18477`。启动前核验监听进程及端口归属；任何显式覆盖都须记录，禁止停止身份不明的监听进程。
- 业务系统固定为 `mobile-bank-jiuwen-java`，可信 producer 固定为 `mobile-bank-jiuwen-java-workflow`，服务名为 `bank-workflow-readonly`。客户端 metadata 不得选择模式、系统、producer、graph 或 run 身份。
- 仅调用 `BankTools.balance()` 与 `BankTools.wealthRecommendation()`；不调用转账或购买，不造结果、不构造第二份手写图、不拆父 Span。DeepAgent 的 `/api/bank/chat` 保持既有行为。
- 定义与执行必须消费同一个不可变 `WorkflowPlan`。没有执行证据的节点保持未知；子图不是第二个顶层 run。
- GRF-07 只允许一个由相同构建器生成、真实编译并真实执行的超长边界样本，明确标记 `EXECUTABLE_BOUNDARY_FIXTURE`，并走完导出、OTLP、平台归档和授权哈希回读。它不能代表余额/理财业务图，也不能签 GRF-01、GRF-05、GRF-10 或 SCT-13。两张普通业务图不得为超过 8192 限制而填充无业务意义的文字。
- **Workflow Core 必须保持未修改0.1.16**：不引入结果保留/消费补丁，也不引入 develop 的 root span/回调修复；若未来要引入任何Core patch，单开实验线并重写manifest，不进本闭包。
- 观测平台统一使用 9090/8765，密码库沿用现行共享密码库。测试数据只能写入本轮自有隔离库；保留共享历史库及其 ACL。
- 正式 94 条仍为 77 PASS / 3 FAIL / 13 NOT_RUN / 1 SKIP；各既有用例仅在其自身证据闭环后更新。本计划不新增正式编号，也不以夹具签收原生场景。
- 设计批准不等于施工批准；只有用户单独明确授权后，才能创建闭包、改代码、构建、安装或启动服务。

## 实施审核重点

- 执行编译和规范化导出必须以同一 `WorkflowPlan` 为输入，图 revision 和 content hash 也从该对象计算。
- 模型必须真实调用注册的 Workflow 工具；关键词路由、预设响应或两个固定答案都不能证明两个顶层 Workflow run。
- 边必须来自真实数据交接 token，且绑定 run/from/to；静态邻接、时间戳、`sourceIds` 或 Span 顺序都不能生成业务边。
- 子 run、异步线程切换和并行会话必须维持请求身份，并保证每个 Workflow、LLM 和工具边界仅有一个埋点 owner。
- 发布失败、ACK 丢失、进程崩溃、重复 hash 和内容冲突都不得误报完成或覆盖历史事实；没有执行证据的节点继续保持未知。

---

## 任务 -1：核对重新冻结的完整源码

1019用户已确认源锁改为308d7bb原0.1.16，Runtime5839b98/solution7de1c14不变。Workflow只使用未修改原Core，结果保留/Span/A2A消费补丁均不带；默认M2不写，不抽旧f9fc268别名文件、不混OtelRail WIP。本轮只补计划，任务0/0.5都未执行。

### 实际模块与RED/GREEN依赖门

| 阶段 | 本线POM/模块 | RED/GREEN或准出 |
|---|---|---|
| W0-Core | Core `core/pom.xml`独立模块 | 完整原308d7bb测试/安装仅本线repo；effective版本0.1.16、源码无补丁；不能用import检查或另一线jar代替 |
| W0-Runtime | 根`pom.xml`选择`service/agent-service-app`、`service/agent-service-adapters/agent-service-adapters-agentcore`及真实依赖 | 父service/adapters、spec、adapters-common准入，Core只0.1.16，先完成原组合基线，不将编译故障冒功能RED |
| W0-Core-ext | `common/agent-core-ext-java/pom.xml`选择tool-guardrail、react-rails、intent-suite三个完整agent-core-ext模块 | 本线依赖及基线测试，排除Studio模块；不得借结果保留仓补依赖 |
| W0-Runtime-ext | `common/agent-runtime-ext-java/pom.xml`选择`agent-service-spec-ext`、`agent-service-adapters/agent-service-adapters-agentcore-ext` | 核字面版本→属性引用的依赖检查先RED后GREEN；不存在中间adapters父POM，不按该路径构建 |
| W0-Bank | `common/example/bank-intent-acceptance-demo/pom.xml`选择`bank-demo-common`及父 | 只引用未修改BankTools，余额/理财真实返回；不把转账服务当Workflow业务 |
| W1-Adapter | `platform/demo/mobile-bank-jiuwen-java/adapter/workflow-bank/pom.xml`拟新增独立模块 | 任务1 WF05/16→任务2 WF01/06→任务3 WF02/03→任务4 WF07/08/09/15→任务5 WF10/11/12/13的定向RED/GREEN；真实模型WF04与原生腿最后合批 |
| W2-UI | `platform/observability/frontend/package.json`及原手机UI只读运行 | 任务6 WF14真实祖先关系先RED后GREEN；完整UI/build只在同一最终源码一次；任务7/8跑五案原生门 |

所有阶段均用本线私有仓、已提交树；Task0.5基线不等于新业务GREEN。精确WF编号仍以原16条检查表为准，不新增正式94编号；边界样本只签GRF-07压力腿。真实节点边、OTLP归档重启回读仍按原详设，消费合同不改变这些要求。

用户授权本次比选后完整锁定930308d7bb，静态API/import门已通过，后续构建门仍待执行。来源见比选报告及source-lock.json；原f9fc268冲突仅保留历史。Task 0开始时核full SHA/tree/POM SHA，不复制个别源文件，不混旧Core jar，不借结果保留仓；未到实施阶段不创建目录。

后续RED测试状态和GREEN实现状态均先在新检出提交再构建；新增类型编译RED与功能RED分别留证。本轮仍只审核文档。

## 任务 0：冻结 Workflow 闭包输入并建立干净施工树

**位置：** 仅在用户审阅计划并明确授权施工后创建 `D:/GitHub/closures/bank-workflow-1019/{core,runtime,solution,platform,repository,evidence}`。

**输入与产出：** 输入为已批准的 Core、Runtime、solution 提交及施工开始时 `dev-jiuwen` 的 HEAD；产出为记录完整 commit/tree ID 和干净状态的闭包清单。

- [ ] 核实三个上游提交及选定 `dev-jiuwen` 提交均可解析，记录完整 commit 与 tree hash。
- [ ] 从固定提交创建干净独立检出，不复制未提交文件；创建前核验目标目录与分支身份，若路径已占用则选新的唯一后缀并记录。
- [ ] 创建只供本闭包使用的私有 Maven 仓；不得复制私有凭据/settings 或预装 OpenJiuwen 制品。
- [ ] 确认Core仍是选定930原0.1.16，Workflow闭包没有结果保留补丁；绝不靠改POM把其称为原生0.1.17。

**通过条件：** 四份源码检出均干净并与清单一致；尚未构建、安装或启动服务。

## 任务 0.5：先构建本线独立依赖闭包

- [ ] 读取固定POM并记录模块选择器、版本属性及真实reactor依赖；Runtime/solution原Core0.1.16属性本已匹配，只核不造空改动；将runtime-ext字面量改已有属性引用并先提交。
- [ ] 使用本线未改Core依次构建Core独立模块、Runtime app/spec/adapters、solution必要ext以及bank-demo-common；每阶段测试/安装均只用本线repository，不借另一条线已构建的OpenJiuwen制品。
- [ ] 三个仓没有Wrapper；核准并冻结本机Maven绝对路径、版本与SHA，显式`-f`和本线maven.repo.local。当前核实路径为`D:/Program Files/apache-maven-3.9.16/bin/mvn.cmd`，本轮未执行。
- [ ] 上游新输出用已解析核实的新闭包模块target执行clean；不传上游不存在的observability.build.dir。记录真实退出、fresh XML、effective POM、dependency tree和classpath。

**通过条件：** 本线仅解析未改930 Core0.1.16，依赖都来自可追溯的已提交源码和本线私有仓；实际编译门未通过不得进入新模块功能RED。

## 任务 1：新增隔离 Workflow 模块、服务和网关合同

**文件：**

- 新增 `platform/demo/mobile-bank-jiuwen-java/adapter/workflow-bank/pom.xml`
- 新增 `platform/demo/mobile-bank-jiuwen-java/adapter/workflow-bank/src/main/java/com/bankdemo/jiuwen/workflow/WorkflowBankApplication.java`
- 新增 `platform/demo/mobile-bank-jiuwen-java/adapter/workflow-bank/gateway.py`
- 新增同模块 Java 与 gateway 合同测试

**接口：** 服务端固定模式`WORKFLOW_BANK_READ_ONLY`；API为`/api/jiuwen/workflow-bank/chat`和`/api/jiuwen/workflow-bank/runtime-info`。runtime-info的徽标字段精确为`system_key`，原UI fetchRuntimeSystemKey只读取此键；mode/producer/闭包指纹只来自服务端配置。

- [ ] 先写WF-05/WF-16 RED：固定mode、完整runtime-info路由及system_key徽标、与原入口隔离、拒绝伪mode/system/producer/runId、干净关闭、DeepAgent独立；目标平台主机的受信脚本以只读JDBC核producer→system实际登记并产无凭据清单，少登记/错库则不就绪、不投事件或图；不臆造producer查询API或把库口令交业务服务。
- [ ] 新增 Java 17 / Spring Boot 4 兼容模块，不继承观测平台 Spring Boot 3 parent。
- [ ] 实现独立 Java 服务与 Python SSE 适配网关；默认端口为 18411、18410，启动配置中的 UI 默认端口为 18477。
- [ ] 浏览器启动前验证 runtime-info，并记录解析后的进程、命令行、端口和上游；不得停止身份不明的监听进程。
- [ ] RED→GREEN 后提交模块与路由合同。

**通过条件：** 新 runtime-info 返回服务端固定的模式、producer、system 与闭包指纹；原 DeepAgent 入口及进程不变。

## 任务 2：单一不可变计划同时编译执行与导出

**文件：**

- 新增 `.../workflow/BankWorkflowPlans.java`
- 新增 `.../workflow/WorkflowPlan.java`
- 新增 `.../workflow/WorkflowPlanCompiler.java`
- 新增 `.../workflow/WorkflowDefinitionExporter.java`
- 新增 `.../workflow/WorkflowPlanCompilerTest.java`

**接口：** 按已通过详设实现 `CompiledBankWorkflow compile(WorkflowPlan plan, WorkflowRunContext run)`、`String canonicalDefinition(WorkflowPlan plan)` 和 `WorkflowOutput execute(CompiledBankWorkflow compiled, Map<String,Object> businessInput)`。

- [ ] 先写 WF-01/WF-06 RED，断言编译图和导出节点、边、分支、子图引用、hash、revision 都源自同一不可变计划。
- [ ] 加入非法目标、重复目标、环/并行join、旧compiled snapshot及prompt/model/credential canary负控；排他汇合允许，真实执行验证另一支值为null、只消费选中支token。两并行请求的plan hash相同、run和执行实例不同。
- [ ] 从计划编译真实 Core `Workflow` 及组件；规范图 JSON 也从同一计划导出。
- [ ] 对不支持模型在执行前拒绝；不得静默丢边或另写一份手工定义 JSON。
- [ ] RED→GREEN 后提交。

**通过条件：** 不存在独立于执行定义的手写图 JSON；规范字节与 hash 和 Core 执行模型一致。

## 任务 3：实现两条真实只读业务图及真实工具调用

**文件：**

- 修改 `.../workflow/BankWorkflowPlans.java`
- 新增 `.../workflow/WorkflowBankHandler.java`
- 新增 `.../workflow/BalanceWorkflowTest.java`、`WealthWorkflowTest.java`、`WorkflowBankHandlerTest.java`

**接口：** 余额流程调用固定 `BankTools.balance()`；理财流程调用 `BankTools.wealthRecommendation()` 和真实子 Workflow；只有真实工具调用模型可调用已注册的 Workflow 工具。

- [ ] 先写WF-02/WF-03，并预备WF-04真实模型腿：已知及不支持demo账户、实际余额输出、风险校验、真实推荐输出、子run parentage和无合格产品；低层夹具只签组件，不代WF-04。
- [ ] 按已批准详设新增余额图和真实业务分支；不得依据文本推断成功。
- [ ] 新增理财推荐图与真实 `bank.wealth.catalog.v1` 子 Workflow；低风险输出必须筛选真实 R2 结果，不得编造产品。
- [ ] 为两个 Workflow 注册模型工具调用；不支持意图应明确返回不支持或缺少输入，不得回落到 DeepAgent。
- [ ] RED→GREEN 后提交。

**通过条件：** 单元/组件测试使用已提交的 BankTools 实现；GRF-10 仍必须用真实工具调用模型及原生手机 UI 验证。

## 任务 4：证明真实节点交接、运行身份及单一埋点 owner

**文件：**

- 新增 `.../workflow/ObservedWorkflowNode.java`
- 新增 `.../workflow/WorkflowRunScope.java`
- 新增 `.../workflow/EdgeTransferRegistry.java`
- 新增 `.../workflow/WorkflowExecutionEvidenceTest.java`

**接口：** 每个节点执行都有 run 级 execution ID；边证据要求一次性 token 绑定真实 `from`、选中 `to` 和 run ID。服务端生成的 `WorkflowRunContext` 承载 system/producer/session/input-turn/trace/run/parent 身份。

- [ ] 先写 WF-07/08/09/15 RED：真实映射数据交接、空 `sourceIds`、伪造/重放/跨 run token、并行会话、异步线程切换、子图 parentage、关闭采样。
- [ ] 包装真实 Core 可执行节点与 Workflow 调用；只在真实执行边界记录 GRAPH_NODE/GRAPH_RUN。
- [ ] 本进程的 Workflow 图只由适配器包装层埋点；LLM/工具继续由现有 tracerotel owner 埋点。若检测到 Workflow owner 重复则启动失败，不清除全局 handlers。
- [ ] 外发业务结果、prompt、SSE、日志及台账前移除私有 token；所有完成/异常路径释放单 run registry。
- [ ] RED→GREEN 后提交。

**通过条件：** 静态邻接和 Span 时间戳都不生成边；缺少证据继续为未知；不存在重复 Workflow/LLM/tool Span。

## 任务 5：可靠发布图定义与运行，并取得 GRF-07 边界证据

**文件：**

- 新增 `.../workflow/GraphEvidenceJournal.java`
- 新增 `.../workflow/GraphPublisher.java`
- 新增 `.../workflow/GraphPublisherTest.java`、`GraphDefinitionBoundaryTest.java`
- 新增 schema，仅限新 adapter 模块自己的可靠图发布台账

**接口：** 幂等调用 `/api/v1/graph-topologies` 与 `/api/v1/graph-runs`；图发布台账独立于 P161 Session Outbox。

- [ ] 先写 WF-10/11/12/13 RED：ACK 丢失、崩溃/重启、重试、重复 hash、409、错误 system/producer、UNKNOWN 不增、缺节点及不得假完成；WF-12专门核真实边界样本/OTLP归档/重启回读。
- [ ] 实现持久pending/ACK状态与稳定身份。来源封账时冻结真实finishedAt及执行条目数，全部实际条目ACK后才发布该final；ACK时间不替换执行结束时间，缺条目不完整。按现有API四字段ExecutionInput发送，不假设服务端保存前驱executionId。
- [ ] 用相同 compiler/exporter 生成并真实执行 GRF-07 边界配置，标注 `sampleOrigin=EXECUTABLE_BOUNDARY_FIXTURE`。
- [ ] GRF-07使用投递前不存在的graphId/hash；暂停该样本topology API发布，先走真实OTLP并核完整正文、字符数超过8192及UTF-8字节数，**并核源SDK导出前属性未被4096/8192截断、中文/emoji边界不产生半个码点**，再核span ref与workflow_snapshot持久行。只重启本轮owned平台清静态缓存后，以授权API回读逐字节/哈希一致，之后才恢复本样本常规publisher；仅预灌/API/内存成功均不得签。
- [ ] canonical golden覆盖中文、转义、条件边与childGraphId；对象键递归排序、数组保原顺序；revision取API响应。401/403、确定性400/422隔离，409保留原身份，网络/5xx退避重投；另测普通超长attribute截断反控。
- [ ] 证明边界配置不修改余额/理财业务计划，且不能用于签 GRF-01/05/10/SCT-13。
- [ ] RED→GREEN 后提交。

**通过条件：** 发布可靠且幂等、无双写；GRF-07 只有在整条边界证据链闭环后才可由 NOT_RUN 更新。

## 任务 6：修正 Trace UI 最小祖先关系

**文件：**

- 修改 `observability/frontend/src/components/trace-detail/tvdModel.js`
- 修改 `observability/frontend/src/components/trace-detail/GraphRunView.jsx`
- 修改/新增 `observability/frontend/src/components/trace-detail/__tests__/tvdModel.test.js`
- 新增 `observability/frontend/src/components/trace-detail/__tests__/GraphRunView.*.test.jsx` 定向覆盖

**接口：** 保留可选 `childGraphId`，以唯一真实祖先分类器选择顶层 run；只渲染服务端/来源确证的业务边。

- [ ] 按WF-14增加三级 parent-graph→node→child-graph RED fixture，断言当前直接 parent 选择会错分子图。
- [ ] 修正共享祖先分类与 `childGraphId` 解析；不得从 `parentSpanId`、兄弟顺序、时间戳或单独的 childGraphId 推导边。
- [ ] 运行完整 `observability/frontend` Vitest 和生产构建，保存实际退出码及新鲜输出。
- [ ] 回归 GRF-03/06/09 页面探针及现有 Spring 树、瀑布、动态路径测试。

**通过条件：** 在 `observability/frontend` 执行 `npm run test` 与 `npm run build` 均退出 0，且记录新鲜报告与真实退出码。

## 任务 7：通过原生手机 UI 跑独立整链

**位置：** 使用原始`D:/GitHub/mobile-ai-bank-ui`，不修改其脏工作区；运行新的隔离Java服务/网关并使用本轮自有测试库。计划编写时该UI为`3ffd3ab`，App/MessageBubble/QuestionCard/StatusBar/api/track及测试有用户未提交修改；E2E前记录其实际HEAD/status，全部视作用户所有。银行输入和卡片在此UI验，树/瀑布/运行图在观测平台UI验。

- [ ] 新增自有启动/预检脚本及可复跑owned目标检查：原UI的/obs-api固定代理9090，必须以本轮临时独立代理配置覆盖至owned平台，验证业务与遥测所有目标均在owned白名单；不改脏源码、不向共享9090发探测写请求。
- [ ] 配置VITE_API_PATH为Workflow路径、VITE_BACKEND_HOST/PORT为新网关18410，UI使用18477；提交前验证`/api/jiuwen/workflow-bank/runtime-info`及原UI只读system_key徽标。
- [ ] 验证真实余额输入生成一个顶层Workflow、精确导出定义、来源执行行与平台graph run；原手机UI业务结果及观测平台树/瀑布/运行图的Trace/session/节点证据对齐。
- [ ] 验证一次理财请求在推荐节点下生成真实 child run，不生成第二个顶层 run。
- [ ] 使用真实支持工具调用的配置模型提交一次多意图请求，证明正好调用两个顶层 Workflow；定义、单条请求 Trace、Replay 事实及平台 API/SQL/DOM 对账一致。
- [ ] 确认原 DeepAgent `/api/bank/chat` 仍从其独立进程工作。runtime-info、fixture、单测或仅生成卡片都不能作为业务成功证据。
- [ ] 保持共享历史业务事实、UNKNOWN 行、producer ACL 与管理员凭据不变；凭据只从现有密码库读取且不得打印。

**通过条件：** 证据贯通 UI 输入、真实 runtime 调用、来源台账/ACK、平台 API/SQL 与原生 UI 渲染。测试夹具不得签收原生案例。

## 任务 8：全量回归、正式用例回写与独立审核

**仅在证据生成后更新：** 原有 GRF-01/05/07/10/SCT-13 五条用例、现行 94 案报告及 Workflow 闭包证据报告。

- [ ] 从新鲜构建输出运行新模块测试及完整验收/回归，记录真实进程退出、最新 XML、skip 原因、依赖树和制品指纹。
- [ ] 五条原生用例使用同一冻结 Workflow 闭包逐案验证并分别留证，不互相代签。
- [ ] 用仓库台账工具核对 94 个唯一编号并重算状态；其他未跑项及三个 SCT FAIL 不得随意改变，除非各自原生标准通过。
- [ ] 审核源码差异中的 upstream 改动、共享库写入、埋点重复 owner、凭据、伪造图边和意外后端变更。
- [ ] 完成独立审核并发布闭包/测试报告；不得仅凭设计批准改正式用例状态。

**通过条件：** 只有各自证据完整的五个原有用例行才更新；本计划不改变正式用例数量，也不改 P161/80/229 台账。

## 计划审阅门

减少重复跑测：分任务定向RED/GREEN并保留每阶段日志/XML；同一冻结制品的一次真实多意图输入可采集适用五案的共同原始证据，各案分别核标准。任务6若已在最终同源码SHA完成前端全量与build、此后未修改前端，则任务8引用该报告；发现修改/失败才补影响范围，最后一次完整模块回归及独立审核保留。

本文件仅为可审阅实施计划，Workflow 闭包尚未创建。请先审阅计划；收到单独明确的“开始实施”后，才可执行任务 0。
