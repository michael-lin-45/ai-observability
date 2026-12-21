# Jiuwen五案消费合同与三份实施计划独立评审（1019）

状态：**独立评审记录，未执行构建、未跑测试、未改生产代码**。仅阅读已提交的 Core `308d7bb`、Runtime `5839b98`、solution `7de1c14` 源码及本轮合同/计划/测试/索引文档。正式94仍为77 PASS、3 FAIL、13 NOT_RUN、1 SKIP；本件不新增正式编号，不改变任何签收状态。

评审对象：

- [银行工具业务结果消费与跨A2A合同](../../specs/observability/design/79-银行工具业务结果消费与跨A2A合同-1019.md)
- [五案业务结果消费测试设计与用例](../../tests/observability/Jiuwen-五案业务结果消费-测试设计与用例-1019.md)
- [五案消费独立增量实施计划](../../plans/Jiuwen-五案消费独立增量-实施计划-1019.md)
- [Core结构化工具结果保留实施计划](../../plans/Jiuwen-Core结构化工具结果保留-实施计划-1019.md)
- [Workflow原生图模式实施计划](../../plans/Jiuwen-Workflow原生图模式-实施计划-1019.md)
- [余16案方案覆盖与补充计划](../../plans/Jiuwen-余16案方案覆盖与补充计划-1019.md)
- [Core兼容基线比选与闭包源锁定](Jiuwen-Core兼容基线比选与闭包源锁定-1019.md)及 `source-lock.json`
- [00现行口径与作废条款索引](../../specs/observability/design/00-现行口径与作废条款索引-0922.md)

## 1. 结论摘要

**方向正确，但当前不能开工。** 合同把“真实工具/确认结果 → 源Span → 验签A2A → 唯一根结算 → 1.1可靠投影 → API/UI”这条链拆得比较干净，也守住了三条底线：不编造成功码、不把验签失败改根状态、不用D6取消代签拒办。这些判断我认同。

但对照实际源码后，存在 **5个P0施工阻断**，不是“实现时注意一下”能解决的（其中P0-5是文档口径项，已于1020文档修改关闭；P0-1至P0-4仍是施工阻断）：

1. **确认轨观察点不成立**：`ConfirmationRail` 是 `final` 类，合同和计划里写的“适配子类调用super后观察决定”无法编译；而且上游转账/理财应用是在自己的 `@Bean` 里直接 `new ConfirmationRail(...)`，A1 没有现成注入点。
2. **业务失败候选会被根接纳路径覆盖**：`DeferredSettlement.accept`、`A2AAgentExecutor` 的阻塞/流式收口、`RootInputInvocation.finish` 都可能用 `COMPLETED` 覆盖业务 `FAILED`；合同只写了“由原失败路径接纳”，没有把这三条路径的优先级写死。
3. **操作身份与累积器生命周期缺失**：`operationId` 谁生成、何时生成、确认与执行如何合并、重放时 `RejectResult.toolResult` 被字符串化后如何识别、重启后等待起点在哪，合同只有原则，没有可施工的载体与状态机。
4. **采集点没落到叶子进程**：真实`query_balance`/`execute_transfer`/`purchase_wealth`和确认轨都在各自叶子运行时里；入口的`a2a_delegate`只看得到叶子的文本回答，看不到原始工具结果。A1只有一个模块，计划没有给出balance/transfer/wealth-purchase各叶子如何装配包装器。
5. **00索引与正文冲突**：00 仍写“五案合同送审”“Workflow使用未改Core 0.1.17”，而合同§12和源锁报告已确认“已裁决”“0.1.16”。按 AGENTS.md 的冲突裁决顺序（00优先），施工者会读到错误口径。

此外有 **16项P1缺口**，主要集中在平台嵌套投影的脱敏/规范化、A2A签名密钥与规范化、Span钩子传递载体、两套BankTools版本、日志与Span原文泄露、投影DTO字段不完整、银行策略放错层，以及测试用例缺少“根接纳优先级矩阵”和“确认轨重放”两组。详见§4、§5。

**建议：先做文档一致性修正和合同勘误，再补测试用例，最后才批准Task 0。** 不建议现在用“计划已完整”直接开工。

## 2. 评审方法

- 以合同§12的裁决（成功码、独立消费增量、拒办/分类挂账、完整源锁）为基线，逐条对照合同§3至§8、测试设计§2至§5、三份计划的Task 0至Task 9。
- 对每个“已存在/已支持”的断言，直接读锁定提交的源码核实，而不是读工作区脏树或旧文档。重点核实了：
  - Core `308d7bb` 的 `BaseInterruptRail`、`RejectResult`、`OtelRail`、`OtelAgentHandler`、`AbilityManager`、`OtelTracerConfig`。
  - Runtime `5839b98` 的 `RootInputInvocation`、`DeferredSettlement`、`A2AAgentExecutor`、`RemoteInvocationBatchMapper`、`RemoteCallOutcome`、`A2ARemoteAgentClient`。
  - solution `7de1c14` 的 `BankInterruptRails`、`TransferAgentApplication`、`InputTurnBoundaryFactory`、`SessionEventProjection`。
  - 平台 P161 `9103b785` 的 `SessionEventIngestService`、`SafeProjectionMasking`、`SessionEnvelopeCanonicalizer`、`SessionEventIngestController`。
- 未运行Maven、未启动服务、未写库；表中“已核实”只代表静态源码事实，不代表构建或运行通过。

## 3. P0 施工阻断

### P0-1 确认轨是 final，A1 没有注入点

**事实：**

- `BankInterruptRails.ConfirmationRail` 声明为 `public static final class`，见 `demo/mobile-bank-jiuwen-java/upstream/bank-intent-acceptance-demo/bank-demo-common/src/main/java/com/openjiuwen/example/bankintent/agent/BankInterruptRails.java:77`。
- 上游转账应用在自己的 `@Bean` 里直接构造它：`transfer-agent-runtime/.../TransferAgentApplication.java:51`；理财购买同理。
- 合同§2表写“适配子类可调用super后观察真实决定”，计划Task 2写“ObservedConfirmationRail调用原super”。这两句在Java里都不成立，`final` 类不能被继承。

**影响：**

- SCT-05/SCT-06 的“真实approve/reject来源”没有落点；如果强行改成复制词表，就违反“不复制词表”的合同约束。
- 即使改成包装器，上游应用也不会自动使用包装器：工具列表和rail列表都是上游应用自己 `new` 出来的，A1 没有合同批准的现成注入点或工厂替换点。

**建议：**

1. 合同和计划把“子类”改为“**组合包装器**”：新建一个 `AgentRail`，持有原 `ConfirmationRail` 实例，`beforeToolCall` 先调用 `delegate.beforeToolCall(ctx)`，再从 `ctx.getExtra().get("_skip_tool")`、`ToolCallInputs.getToolResult()`、以及“无异常且未skip”推断approve/reject/interrupt。`BaseInterruptRail.getToolNames()` 是public，可用于判断该工具是否归本rail管。
2. A1 采用**共享库 + `BusinessResultAutoConfiguration`**：在三个叶子进程启动时包装工具与rail，复用`bank-demo-common`和原`ConfirmationRail`；`upstream/`应用源码不改。若某叶子无法在不改upstream的前提下包装，Task 2先红并单独裁决，不得退回复制确认词表。**1020最终裁决：不采用“各叶子自建adapter-hosted运行时”的第二方案。**
3. 如果坚持在原进程内替换，只能走 `@Primary`/`BeanDefinitionRegistryPostProcessor` 之类的高风险覆盖，必须单列测试和回滚方案；不建议作为首选。
4. 增加“重放”测试：`BaseInterruptRail.toSettledDecision` 会把 `RejectResult.toolResult` 用 `String.valueOf` 存成字符串（`BaseInterruptRail.java:276-303`），重放时 `getToolResult()` 不再是Map。包装器不能假设永远是 `Map.of("status","CANCELLED")`，必须用“已冻结投影/operation registry”去重，而不是重新解析字符串。

### P0-2 业务失败候选会被三条根接纳路径覆盖

**事实：**

- `RootInputInvocation.finish` 的优先级是：`downstream.executionOutcome()` → 执行取消 → `failed` → 取消请求 → waiting → completed（`RootInputInvocation.java:125-141`）。只要 `executionOutcome()` 返回 `COMPLETED`，业务失败候选没有入口。
- `DeferredSettlement.accept(state, failure)` 用调用方传入的 `state` 直接构造 `ServeRootResult`（`RootInputInvocation.java:59-63`）；pending里的业务候选状态不会被保留。
- `A2AAgentExecutor` 阻塞路径在普通Map结果上无条件 `accept(COMPLETED)`（`A2AAgentExecutor.java:491-493`）；流式路径的 `executionOutcome()` 只看 `active.cancelled`、`verdict.interrupted`、`verdict.failed`、`verdict.completed`（`:354-359`），业务 `FAILED` 不会自动变成 `verdict.failed`。
- `RemoteInvocationBatchMapper.callbackOutcome` 还有一个“非终态但有正文就提升为COMPLETED”的逻辑（`:178-180`），会把某些未终态Task当成完成。

**影响：**

- SCT-04/EVT-06 最关键的“真实工具失败 → 根FAILED → API outcome=error”可能被静默签成COMPLETED；平台侧即使收到业务 `FAILED`，根事实仍是completed，UI会出现“业务失败但本轮完成”的自相矛盾。
- 测试设计里的“根竞争”只写了“原仲裁先接纳结果有效”，没有逐条列出上述三条路径的优先级，容易漏测。

**建议：**

在合同§5增加一张**根接纳优先级矩阵**，并落到代码和测试：

| 场景 | 期望 |
|---|---|
| 原Runtime已接纳取消/失败/等待 | 原结论优先，业务候选不得覆盖 |
| `executionOutcome()` 返回COMPLETED，业务候选FAILED | 业务候选必须在 `finish` 前被原失败路径接纳；不得静默COMPLETED |
| `DeferredSettlement.accept(COMPLETED)` 且pending为FAILED | accept必须消费业务候选，不能只用传入state |
| 流式已发CHUNK，业务候选FAILED | 不得先COMPLETE再ERROR；按原TYPE_ERROR路径在完成前收口 |
| waiting与业务FAILED同时出现 | WAITING_INPUT优先，不提前报失败 |
| 真实运行时取消与业务CANCELLED同时出现 | 原1.0 SESSION_CANCELLED优先，不追加1.1第二终态 |
| 无confirmed root result | 不结算，不伪造ERROR/COMPLETED |

对应测试：`BR-02`（见§5）。这组测试必须在Task 5之前写RED，不能等Task 8原生窗口才发现。

### P0-3 操作身份与累积器生命周期缺失

**事实：**

- 合同§3.2定义了 `BusinessOperationResult`、`BusinessResultAccumulator`，但没有说累积器放在哪、谁创建、谁销毁、跨A2A如何转交。
- 合同§7.1要求“同一操作同一尝试既有确认决定又有执行结果时，在冻结前合并为一个条目”，但没有定义确认与执行如何关联。
- 建议以确认轨第一次 `resolveInterrupt` 返回 `InterruptResult`（等待）作为“操作开始”的时点；如果等到工具执行时才生成 `operationId`，确认决定和执行结果就会是两个操作。
- `BaseInterruptRail` 的重放路径会把 `RejectResult.toolResult` 字符串化（见P0-1），说明“重放时重新观察决定”不可靠，必须有已冻结的投影/操作状态。
- 合同要求“跨重启只用已持久的受信时间”，但没有说等待起始时刻存在哪个Task状态字段。

**影响：**

- SCT-06 的“确认+执行合并为一条”“确认通过但工具失败仍保留CONFIRMED”“取消0次执行”这些判据没有可靠实现基础。
- SCT-03 的“一次操作经多个内存复制/流终帧/远端Task查询身份稳定”也无法保证。

**建议：**

1. 增加**服务端操作注册表**（request-scoped，必要时持久到Task状态）：
   - 第一次对该 `toolCallId` 的 `resolveInterrupt`（`resumeInput == null`）时生成 `operationId`，记录 `toolName`、`toolCallId`、`attempt=1`、确认开始时刻。
   - approve/reject 复用同一 `operationId`；reject 生成一条 `CANCELLED` 操作；approve 后的真实工具执行复用同一 `operationId`，执行结果与确认决定在冻结前合并。
   - 重放/重投只读已冻结条目，不重新生成、不覆盖。
2. 明确**累积器载体**：本地执行放在 `ServeRequest` 的server-only业务槽（R1新增），通过session env传给adapter工具/rail；A2A叶子把快照冻结进Task状态，入口从验签扩展重建。禁止从客户端metadata或模型回答恢复。
3. 定义**银行执行profile**：工具名 → required/optional，以及“同一operation的哪些尝试可视为恢复”。未知工具/未知关系记 `WAITING_SOURCE`，不猜。
4. 持久化等待起点和确认决定：至少在Task状态/interrupt上下文里保留 `confirmationRef`、`startedAt`、`decision`；重启后缺这些字段就不签SCT-06，不填0。

对应测试：`BR-03`。

### P0-4 采集点没落到叶子进程

**事实：**

- `BankTools.balance()` 在 `balance-agent-runtime` 里注册；`BankTools.transfer()` 在 `transfer-agent-runtime`；`BankTools.wealthPurchase()` 在 `wealth-purchase-agent-runtime`。确认轨也分别在 transfer/wealth-purchase 的 `@Bean` 里构造。
- 入口 Runtime 侧调用的是 `a2a_delegate`，它拿到的是远端 Task 的文本结果；原始 `status=COMPLETED`、`CANCELLED`、`ok=false+code` 只在叶子进程里出现。
- 消费计划 A1 只有一个模块 `demo/mobile-bank-jiuwen-java/adapter/business-result`，Task 2 只写“注册工具包装/确认rail观察”，没有写 balance/transfer/wealth-purchase 三个叶子各自如何装配。

**影响：**

- 如果只在入口包装 `a2a_delegate`，SCT-03 看不到余额原始结果，SCT-05/06 看不到确认决定；合同§3.3的“真实工具出口/真实确认决定”无法成立。
- 如果只做一个共享库但只在一个叶子接入，只能覆盖一个叶子；多叶子场景会退回“从文本猜”，直接违反合同。

**建议：**

在合同§3.2或实施计划Task 2增加**采集点矩阵**：

| 进程 | 采集点 | 产物 |
|---|---|---|
| balance-agent-runtime | `query_balance` 工具包装 | 余额成功/失败投影 |
| transfer-agent-runtime | `execute_transfer` 工具包装 + `ConfirmationRail` 包装 | 确认决定、等待耗时、转账回执/失败 |
| wealth-purchase-agent-runtime | `purchase_wealth` 工具包装 + `ConfirmationRail` 包装 | 确认决定、等待耗时、购买回执/失败 |
| wealth-advisor-agent-runtime | `recommend_wealth` 工具包装（可选，本期成功白名单未含） | 如需要再单列，不默认造成功 |
| entry Runtime | `a2a_delegate` 远端失败 + 批成员聚合 | 远端错误码/业务投影消费 |

A1以**共享库**形式被balance/transfer/wealth-purchase三个叶子依赖，由`BusinessResultAutoConfiguration`在启动时包装；不采用adapter-hosted第二方案，`upstream/`应用不改。每个进程都要记录实际依赖的 BankTools 版本和classpath。测试必须分别在每个叶子进程验证原始结果，不能用入口文本代替。

### P0-5 00索引与正文冲突

**事实：**

- 00 第5行仍写五案合同“均为送审设计、未实施”“这些新增选择待用户审阅”；第110行写“送审入口”；第1230行写“设计送审不算实现增量”。
- 合同§12明确写“以下已确认，不再重复请求同一合同裁决”；用户本轮也明确说“已把批准的接口……写回”。
- 00 第116行仍写“Workflow使用未改Core `0.1.17`”，而源锁报告和合同§12已改为 `308d7bb` 原 `0.1.16`；同页第3行又写0.1.16，前后矛盾。
- 00 第114行说“下两段中的Core0.1.17表述已由上方授权源重锁更新”，但第116行并没有更新。
- 00 第435行把“当前1.1可直接接任意嵌套业务投影”列为作废，这是对的；但没有同时登记“白名单 `business_result` 是唯一例外”，施工者可能理解为所有嵌套都禁止。

**影响：**

按 AGENTS.md §4 的冲突裁决顺序，00 索引优先级最高。施工者（含AI agent）先读00，会得到“合同未确认、Workflow用0.1.17”的错误前提，直接导致POM、闭包和测试基线选错。

**建议（必须与合同勘误同批完成）：**

1. 00 §1 把五案合同状态从“送审”改为“**已确认、未实施**”，并摘要§12三条裁决。
2. 00 §1 第116行把 `0.1.17` 改为 `0.1.16`；删除“固定输入API阻断先裁决”，改为“308d7bb静态API门已过、构建门待验”。
3. 00 §2 增加两条现行口径：
   - “`business_result_code=SUCCESS` 作为成功默认值”作废；成功用原始 `COMPLETED` + `TOOL_STATUS` + `DEMO`。
   - “1.1可接任意嵌套对象”继续作废；“仅 `safe_projection.business_result` schema1 为白名单例外”为现行。
4. 00 §6 增加1019本批变更记录，写明合同确认、源锁0.1.16、五案仍未实施。
5. 02接口契约§2.2“只允许标量/短枚举”需要加一条“除可选 `business_result` 白名单对象外”，否则与79合同冲突。

## 4. P1 设计缺口

| 编号 | 缺口 | 事实与影响 | 建议 |
|---|---|---|---|
| P1-1 | 平台嵌套投影的脱敏被绕过 | P161 `SafeProjectionMasking.mask` 只处理String/Number；`Map` 会原样放入safe（`text == null` 分支）。nested `receipt` 里的字符串不会被脱敏。 | Task 6 必须把 `SafeProjectionMasking` 纳入改动清单，递归处理对象/数组；新增“嵌套secret/PII”负控。 |
| P1-2 | 规范化只排了顶层键 | `SessionEnvelopeCanonicalizer.projection` 只对顶层用TreeMap；nested receipt 键顺序不同会产生不同字节，同ID重投可能误判409。 | 递归规范化对象键，数组保持原序；用“嵌套键换序同ID幂等、值变409”测试。 |
| P1-3 | 单事件64KiB与批量1MiB冲突 | 平台实际限制是批量100条/1MiB（`SessionEventIngestController`），64KiB是public ingest路径的限制，不是1.1单事件既有规则；100条×24KiB对象必然超1MiB。 | 明确64KiB是**新增发送侧单事件上限**，不是接收器既有规则；补“一条超大事件拖垮整批”的负控，或改为逐事件隔离。 |
| P1-4 | `business_result_code=COMPLETED` 标量无人消费 | 平台后端/前端目前只把 `business_result_code` 放在白名单，没有任何读取点；写入成功码会让未来消费者无法区分“成功等价码”和“失败码”。 | 成功不写旧标量，或只在失败/取消时写；若保留，必须在02契约写明“该字段可为成功等价码且需配合codeSource”，并加旧UI不误判测试。 |
| P1-5 | A2A签名密钥与规范化未落地 | 合同要求HMAC-SHA-256、keyId轮换、禁用重复键/非有限数字，但没有密钥下发/轮换/吊销的具体载体；没有跨实现的canonical JSON测试向量。 | 明确密钥只从环境/密码库注入，启动缺失即fail-closed；指定规范化算法（建议RFC 8785 JCS或等价精确规则），加黄金向量。 |
| P1-6 | 响应签名未覆盖TaskState | 合同签名绑定schemaVersion、caller/source、delegationId、remoteTaskId、结果正文、请求摘要，但没有绑定TaskState；签名的COMPLETED扩展可以挂在FAILED Task上。 | 把TaskState/终态事件类型纳入签名；加“签名正文与TaskState矛盾”负控。 |
| P1-7 | 流式status事件的metadata被丢 | `A2ARemoteAgentClient.handleOutcomeTask` 重建 `TaskStatusUpdateEvent` 时传 `Map.of()`（`:702`）；只读事件metadata会看不到扩展。 | 新codec必须从Task对象读，不从重建事件读；加“Task有扩展、status事件metadata为空”测试。 |
| P1-8 | Span钩子传递载体未定义 | `OtelAgentHandler.onPluginEnd` 只收 `TraceAgentSpan` 和outputs，不收 `AgentCallbackContext`；合同说“SessionFilteredAgentRail绑定解析器”，但没有说解析器如何到handler。`TraceAgentSpan` 的瞬时槽需要显式忽略序列化。 | 明确用 `TraceAgentSpan` transient槽或per-trace registry；证明 `snapshot()` 不丢、序列化不输出、并发请求不串。 |
| P1-9 | 两套BankTools版本不一致 | solution锁定提交`7de1c14`的银行Demo是8模块，`BankTools`只有balance/transfer/wealth等，没有debit/credit；平台`demo/mobile-bank-jiuwen-java/upstream`快照是10模块，含`replaceDebitCard`/`replaceCreditCard`。计划B1按8模块建solution闭包是对的，但A1若引用平台快照的BankTools，就是另一份源码。EVT-05回归用平台载体，不能用solution闭包代签。 | 明确A1/B1各自依赖哪份`BankTools`及版本；adapter只依赖balance/transfer/purchase等稳定子集；EVT-05回归用平台载体单列；不要把两份同名类混进同一classpath。 |
| P1-10 | 日志与Span原文泄露 | `BankTools.audited` 以INFO打印完整结果（含account/recipient/amount/transferId）；`OtelRail.afterToolCall` 把整个toolResult放进outputs，`OtelAgentHandler.onPluginEnd` 写入 `GEN_AI_TOOL_OUTPUT`。合同只约束新日志，未处理既有路径。 | 增加日志/Span输出脱敏测试；至少确认验收证据不采集原文，或在adapter加logback过滤器；不要把“无敏感正文”写成已满足。 |
| P1-11 | OTel关闭/双owner未测 | 合同要求业务投影不依赖OTel；但 `BankBusinessSettlementPolicy` 计划装在 `JiuwenCoreAgentExtHandler`，该handler可能与OTel装配同生命周期。银行包默认是否同时注册tracerotel和agentteams两套owner也未核实。 | 加“OTel extension关闭仍结算”“双owner启动fail-fast”“采样0仍写可靠事实”三条测试；Task 3/5各一条。 |
| P1-12 | Workflow 8192前可能先被4096截断 | `OtelTracerConfig.maxAttrLength` 默认4096；`RedactionUtils.truncate` 按字符substring。GRF-07要求超过8192的完整定义，若走 `TraceAgentSpan` 属性会先截断。 | WF-12增加“源SDK导出前属性长度>8192且未被截断”“中文/emoji边界不产生半个码点”；明确走 `graph.definition` 原始OTel属性或调大maxAttrLength。 |
| P1-13 | CAR-11目标提交未固定 | 余16案计划§3.1只说“拟升级solution提交”，没有写目标commit/tree；EVT-05记录上游在`common@ae30d76b4`才补debit/credit候选。 | CAR-11单列目标commit/tree及与7de1c14的关系；若升级则重冻源锁，不与本线混用。 |
| P1-14 | 文档漂移 | 接口签名§1.1仍写“确认轨基类API在固定Core中缺失”，未加“历史备注”；CR/WF测试§4仍写五条“还需消费合同”；Workflow详设文件名仍是“草案”。 | 按AGENTS.md加失效标记/改名；在00 §2登记。 |
| P1-15 | 投影DTO与JSON字段不一致 | 合同§3.2的 `BusinessOperationResult` 没有 `scope` 和 `summary`，但§7.1的JSON有；`BusinessResultSnapshot` 未定义。购买回执白名单没有 `product`，UI无法说明买了什么。另外A2A扩展的 `schemaVersion=1` 与事件 `schema_version=1.1` 是两个版本号，代码里必须分开命名。 | 明确DTO/快照/JSON三层字段映射；`scope` 只允许DEMO；`summary` 写在快照层；购买回执建议放行 `product`（非敏感）并加测试；扩展版本与事件版本分开命名。 |
| P1-16 | 银行策略放在泛化solution模块 | 计划Task 5把 `BankBusinessSettlementPolicy` 放进 `agent-service-adapters-agentcore-ext`（泛化solution模块），但required/optional和银行工具名是银行专属规则；泛化模块不能反向依赖bank demo，计划也没有定义profile注入SPI。 | 要么把银行策略放回adapter/bank-demo-common，要么在solution定义中立的 `BusinessOperationProfile` SPI，由adapter注入；加一条“无profile时WAITING_SOURCE、不猜required”的测试。 |

## 5. 测试用例补充

以下用例是对现有五案测试设计的**子检查补充**，不新增94分母。建议编号 `BR-xx`，在测试报告中逐条引用证据。

| 编号 | 对应合同 | 场景 | 必须断言 | 优先级 |
|---|---|---|---|---|
| BR-01 | §3.3、§5 | 确认轨包装：approve、reject、intent-change、继续追问四种输入；首次决定与settled-decision重放各一次 | 工具执行次数分别为1、0、0、0；只有reject(CANCELLED)生成业务取消；intent-change不生成CANCELLED；重放不重复生成条目；`RejectResult` 为Map和String两种形态都不误判 | P0 |
| BR-02 | §5 | 根接纳优先级矩阵（7行，见P0-2表） | 原取消/失败/等待优先；业务FAILED不被COMPLETED覆盖；流式不先COMPLETE后ERROR；A2A deferred不丢候选；无confirmed root不结算 | P0 |
| BR-03 | §3.2、§7.1 | 操作身份：确认+执行合并、reject单条、approve+工具失败、同工具两次调用、重试attempt、重启后恢复 | 每操作恰好一个最终条目；approve+失败保留CONFIRMED+FAILED；同工具两次不合并；attempt递增且唯一；客户端operationId/toolCallId被忽略；重启缺源不造成功 | P0 |
| BR-04 | §4.2 | A2A签名规范化与密钥：嵌套键换序、数组换序、1.0 vs 1、-0.0、NFC/NFD、重复键、NaN/Infinity、超深/超长；keyId轮换/吊销/未知 | 只有当前服务对+当前绑定+规范字节一致才Verified；坏MAC/错key/未知版本/旧绑定全部WAITING_SOURCE；签名正文与TaskState矛盾拒收；密钥不出现在仓库/日志/命令行 | P0 |
| BR-05 | §7.2、§8 | 平台嵌套投影：receipt字符串含secret/PII、嵌套键换序、16/17操作、24KiB/64KiB边界、100条批量中一条超大 | 递归脱敏无绕过；嵌套换序同ID幂等、值变409；超限拒收/隔离且不产生UNKNOWN；一条超大不静默丢其他事件 | P0 |
| BR-06 | §6 | Span终结：UNSET/OK/ERROR、重复回调、错误后正常end、错Span身份、并发请求、LLM不受影响、采样0/SDK关、双owner | 只end一次；ERROR不被后续OK覆盖；别的请求/LLM Span不被污染；无OTel仍结算；双owner启动失败或明确排除 | P1 |
| BR-07 | §3.3 | 成功白名单：0余额、负余额、currency小写/未知、status小写、balance字符串、ok=false+COMPLETED、未注册工具、recommend_wealth成功 | 只有精确COMPLETED+合法数值+CNY+注册工具才投影；0是合法值不是缺数；负余额按约定处理；其他不造成功 | P1 |
| BR-08 | §7.1、§8 | UI语义：业务取消 vs 运行时取消、确认通过 vs 已执行、MIXED、WAITING_SOURCE、DEMO/codeSource | 列表/详情/回放/深链一致；不显示“交易完成”；不把业务取消计入运行时取消率；缺源不显示0/空串 | P1 |
| BR-09 | §8 | 指标：工具计数、Span数、采样0、缺Meter | 工具计数来自Meter且与实际调用一致；不按Span数反推；缺Meter显示WAITING_SOURCE/NOT_RECEIVED；不新增取消/拒办公式 | P1 |
| BR-10 | §7.2 | 接收器兼容：旧receiver 422/202、新receiver旧source、回滚后新对象、旧UI | 不把拒收当SENT；不删字段重发；旧事实不重写；新对象不被旧UI渲染成成功 | P1 |
| BR-11 | Workflow §5 | GRF-07边界：8192/8193字符、中文/emoji、UTF-8字节、源SDK未截断、OTLP先于API、重启回读、409冲突、ACK丢失 | 完整正文逐字节/哈希一致；源属性未先截断；仅预灌/内存成功不签；普通业务图不被填充 | P1 |
| BR-12 | 余16案§3.1 | CAR-11：目标commit、两套BankTools版本、整目录差分、EVT-05回归 | 目标tree/SHA固定；A1/B1各依赖哪份BankTools写清；debit/credit候选只在平台载体验；零差异目录登记；不以单目录替换 | P1 |

补充说明：

- BR-01 的“replay String形态”来自 `BaseInterruptRail.toSettledDecision`，现有CR-02/测试设计都没有覆盖，建议同时补到Core测试设计。
- BR-02 的7行矩阵是当前测试设计最大的空白；如果不补，SCT-04/EVT-06 很可能出现“组件绿、根仍completed”的假绿。
- BR-04 的密钥测试要包含“启动时缺key直接拒绝开启新能力”，不能等运行期才发现。
- BR-05 的批量测试要区分“单事件拒收”和“整批400”，否则一条坏事件会拖垮99条好事件。

## 6. 三份实施计划的逐项问题

### 6.1 Core结果保留计划

1. **8模块本身正确，但要注意两套载体**：solution `7de1c14` 的银行Demo确实是8模块；平台 `upstream` 快照是10模块（多debit/credit）。C5按8模块建solution闭包没有错，但A1若引用平台快照的BankTools就是另一份源码；不要在同一classpath混用，也不要用solution闭包代签EVT-05（见P1-9）。
2. **确认轨措辞错误**：合同§2和Task 2的`ObservedConfirmationRail`都写“调用super”，暗示可以继承 `ConfirmationRail`；实际是final类，必须改为组合包装器。
3. **重放未覆盖**：CR-02只测“实际拒绝”，没有测settled-decision重放后的String toolResult；这会让SCT-05在续接轮误判。
4. **`TraceAgentSpan` 瞬时槽**：Task 3提到“必要时”加槽，但没有给出“snapshot不丢、序列化不输出、并发不串”的验证；建议单列一条RED。
5. **`OtelTracerConfig.maxAttrLength=4096`**：如果GRF-07/Workflow定义走属性，必须在Core计划里显式说明调大或绕开；否则Workflow的8192测试会先被Core截断。
6. **基线构建门**：Task -1只做了静态import；建议在Task 0.5增加“compile-only”门，先证明三元组能编译，再进入功能RED。计划已经说“构建失败不是功能RED”，但没有把compile-only单列成门。
7. **坐标命名**：`0.1.17-obs-tool-result-1` 的源码base是0.1.16；如果尚未发布，建议改为 `0.1.16-obs-tool-result-1`，否则每个消费者都要读manifest才能不误解。

### 6.2 Workflow计划

1. **00中的0.1.17残留**：计划本身已写0.1.16，但00第116行仍写0.1.17；开工前必须修00（见P0-5）。
2. **8192前截断**：见P1-12；WF-12要加“源SDK未截断”断言。
3. **模块范围**：solution `7de1c14` 的银行Demo是8模块；W0-Bank只选`bank-demo-common`及父，本身可以，任务3的余额/理财工具都在该模块。不要为了debit/credit去引平台10模块快照；若任务3需要额外工具，单列并说明来源。
4. **Spring Boot 4**：银行demo是4.0.7，平台是3.5.5；新服务用Boot 4与银行一致，但与观测平台不同。建议明确“新服务只依赖平台API，不继承平台parent”，并加依赖树冲突测试（Jackson/OTel/A2A SDK）。
5. **UI代理**：原手机UI的`/obs-api`固定9090；计划要求临时代理覆盖。要明确“不改脏源码”的具体做法（Vite proxy配置/环境变量/启动参数），否则Task 7会卡在“不能改UI源码”。
6. **Graph发布台账**：`GraphEvidenceJournal` 用独立schema，但计划没有说数据库/迁移/清理；补一条“台账与P161 Outbox物理隔离、重启不丢、不双写”的测试。
7. **GRF-07普通图隔离**：计划已写“不填充业务文字”，但WF-12要加“普通余额/理财图的定义hash不受边界profile影响”的反向断言。

### 6.3 五案消费计划

1. **A1注入点**：见P0-1/P0-4；Task 2的文件清单只有投影器和包装rail，没有“如何替换上游工具/rail”的装配文件/配置，也没有balance/transfer/wealth-purchase三叶子的装配矩阵。
2. **根接纳路径**：Task 5只列`RootInputInvocation`“需要时改”，没有列`A2AAgentExecutor`阻塞/流式的`accept(COMPLETED)`和`executionOutcome()`；这两处不改，业务FAILED会被覆盖（P0-2）。
3. **累积器载体**：Task 1加`ServeRequest` server-only槽，但没有说adapter工具/rail如何读取、如何跨A2A转交；Task 2的`BankBusinessResultBindings`需要明确。
4. **平台脱敏/规范化**：Task 6文件清单没有`SafeProjectionMasking`；Task 6/7的测试也没有嵌套secret/嵌套键序（P1-1/P1-2）。
5. **批量上限**：Task 6没有“一条超大事件拖垮整批”的测试（P1-3）。
6. **8模块**：B1按solution `7de1c14`写8模块是对的；但要明确A1引用的是平台快照的BankTools（10模块版本）还是solution闭包的BankTools，二者不能混用（P1-9）。
7. **开关**：合同说“receiver先升级再开source投影开关”，但计划没有给开关名、默认值、能力探测和fail-closed行为；补一条配置合同。
8. **Secret**：HMAC key的注入/轮换/扫描没有任务项；补到Task 4/8。

## 7. 待定问题建议

### 7.1 Core基线：308d7bb是否可用

**建议：保留308d7bb，但先过compile-only门，并修正坐标名。**

- 静态核实：308d7bb的`BaseInterruptRail`、`RejectResult`、`ApproveResult`、`InterruptResult` 都在，确认轨API齐全；此前“基类API缺失”是f9fc268的历史结论。
- 但静态import不等于方法重载/泛型/链接兼容；Task 0.5先用冻结的Maven绝对路径跑一次compile-only，失败就记录具体符号，不进入功能RED。
- `0.1.17-obs-tool-result-1` 的base是0.1.16；如果尚未发布，改成`0.1.16-obs-tool-result-1`更不容易误导。若已引用，保留但在POM/manifest/README三处写明`sourceVersion=0.1.16`。
- 不建议为了“版本更高”回到f9fc268/develop tip；确认轨API断层是硬阻断。

### 7.2 成功码：COMPLETED等价码

**建议：同意，但不要把成功码写进旧标量。**

- `BankTools.balance` 的真实返回确实是`status=COMPLETED`、`balance=12800.50D`、`currency=CNY`，没有成功code；用`COMPLETED + TOOL_STATUS + DEMO`是诚实的等价方案。
- 但`business_result_code`目前在平台没有任何消费点（只有摄入白名单），写`COMPLETED`只会制造“未来消费者把它当失败码”的风险。建议成功不写旧标量，或把旧标量标记为legacy且只在失败/取消时写。
- UI必须同时显示`codeSource=TOOL_STATUS`和`DEMO`；不要只显示“COMPLETED”，否则用户会以为是银行交易成功。
- 购买回执目前只允许amount/currency/purchaseId，没有`product`；建议放行`product`（产品名非敏感），否则“买什么”只能从回答正文里猜。

### 7.3 真实拒办与分类指标

**建议：本期继续挂账，不放宽SCT-05判据。**

- 现有`BankTools`/`ConfirmationRail`没有真实风控拒办规则；D6的`CANCELLED`是用户取消，不是拒办。用取消代签会直接违反SCT-05原判据。
- 如果业务方要求本期关闭SCT-05，唯一诚实的做法是新增一个**服务端演示风控规则**（例如转账金额超过阈值时在adapter返回`BANK_RISK_REJECTED`，不执行资金工具），并把它作为独立范围、独立用例、独立证据；不要把它说成“真实银行风控”。
- 分类指标同理：不要新增/复用`SESSION_CANCELLED`公式；UI可以从`businessResult`展示分类，指标保持`WAITING_SOURCE`，等目录治理有正式定义再补。
- 这样SCT-05整行仍FAIL是预期结果，不是方案失败；报告里写清“D6取消子腿可过、拒办/分类子门缺源”。

### 7.4 A2A HMAC

**建议：保留HMAC，但先定密钥与规范化，否则不要开启。**

- 密钥：每对服务一个keyId，只从环境/密码库注入；启动时缺key直接fail-closed，不自动生成、不写仓库/日志/命令行；轮换允许旧key在重叠期有效，吊销立即失效。
- 规范化：建议直接用RFC 8785 JCS或明确的等价规则；不要只写“对象键排序、十进制规范化”就让两端各自实现。加黄金向量（嵌套键序、数组序、1.0 vs 1、-0.0、NFC/NFD、重复键、NaN/Infinity）。
- 签名范围：把TaskState和终态事件类型也签进去；否则签名的COMPLETED可以挂在FAILED Task上。
- 失败语义：验签失败/缺扩展继续`WAITING_SOURCE`，不改根状态；但“未配置key”应拒绝启动新能力，而不是运行期每条都WAITING_SOURCE。

### 7.5 确认轨观察方式

**建议：改为组合包装器，并明确A1宿主。**

- 不要试图继承final类；包装器调用原rail，观察post-state；重放时用已冻结投影去重，不解析字符串。
- A1用**共享库 + `BusinessResultAutoConfiguration`**包装三个叶子；不采用adapter-hosted第二方案，`upstream/`不改；若某叶子无法包装，Task 2先红并单独裁决。
- 补BR-01/BR-03两组测试后再开工。

### 7.6 根结算与操作身份

**建议：先补合同§5优先级矩阵和§3.2操作注册表，再谈Task 5。**

- 这两项是“实现时再想”会直接导致返工的地方；尤其是`DeferredSettlement.accept`和`A2AAgentExecutor`的`COMPLETED`硬编码。
- 操作注册表的最小字段：`operationId`、`toolCallId`、`attempt`、`toolName`、`confirmationRef`、`startedAt`、`decision`、`frozen`。
- 恢复关系：只接受“同一toolCallId + attempt递增”或执行器显式生成的operation token；不按工具名+参数猜，不按回答“已恢复”猜。

### 7.7 文档一致性

**建议：把00修正作为开工前第一个Task（Task -0.5），不放进施工Task里。**

- 00 §1/§2/§3/§6同批改；02契约加嵌套例外；接口签名§1.1加历史标记；CR/WF测试§4更新；Workflow详设文件名/状态更新。
- 改完跑 `python scripts/observability/table_pipe_audit.py`，确认0真缺陷；再让施工者读00。

## 8. 建议的下一步

1. **先修文档，不动代码**：00索引、02契约、接口签名历史标记、CR/WF测试§4、三份计划的两套BankTools版本和final类措辞。
2. **合同勘误**：§2/§3.2/§5/§7.1补“叶子采集点矩阵、包装器、操作注册表、根接纳优先级、scope/summary字段、旧标量策略”；§4.2补密钥/规范化/TaskState签名。
3. **补测试**：把BR-01至BR-05写进五案测试设计，BR-06至BR-12按优先级排；不新增94分母。
4. **计划更新**：A1注入点、`SafeProjectionMasking`、批量上限、开关、密钥任务、CAR-11目标commit。
5. **用户审阅后再批准Task 0**：批准前不创建闭包、不构建、不启停服务。
6. **Task 0.5 compile-only**：三元组先编译；通过后再写功能RED。

## 9. 证据与核对记录

本件引用的关键源码位置（均为锁定提交，不是工作区脏树）：

| 事实 | 位置 |
|---|---|
| 确认轨是final类 | `BankInterruptRails.java:77` |
| 上游直接new确认轨 | `TransferAgentApplication.java:51` |
| 重放把RejectResult字符串化 | Core `BaseInterruptRail.java:276-303` |
| 根finish优先级 | Runtime `RootInputInvocation.java:125-141` |
| DeferredSettlement用传入state覆盖 | Runtime `RootInputInvocation.java:59-63` |
| 阻塞路径无条件COMPLETED | Runtime `A2AAgentExecutor.java:491-493` |
| 流式executionOutcome只看verdict | Runtime `A2AAgentExecutor.java:354-359` |
| 非终态正文提升COMPLETED | Runtime `RemoteInvocationBatchMapper.java:178-180` |
| 流式status事件metadata为空 | Runtime `A2ARemoteAgentClient.java:702` |
| Span end无条件OK | Core `OtelAgentHandler.java:146-156` |
| toolResult进Span输出 | Core `OtelRail.java:252-275` |
| maxAttrLength默认4096 | Core `OtelTracerConfig.java` builder |
| 平台8192/1MiB限制 | `OtlpParserService.java:810-811`、`SessionEventIngestController` |
| 嵌套Map不脱敏 | P161 `SafeProjectionMasking.mask` |
| 只排顶层键 | P161 `SessionEnvelopeCanonicalizer.projection` |
| 两套BankTools版本 | solution `7de1c14` 的`bank-intent-acceptance-demo/pom.xml` 8模块；平台 `upstream` 快照10模块 |
| 00残留0.1.17/送审 | 00第5、110、116、1230行 |

核对命令（只读，未构建）：

```bash
git -C D:/GitHub/agent-core-java show 308d7bb:core/src/main/java/com/openjiuwen/harness/rails/interrupt/BaseInterruptRail.java
git -C D:/GitHub/agent-core-java show 308d7bb:core/src/main/java/com/openjiuwen/extensions/tracerotel/OtelAgentHandler.java
git -C D:/GitHub/agent-runtime-java show 5839b98:service/agent-service-app/src/main/java/com/openjiuwen/service/app/input/RootInputInvocation.java
git -C D:/GitHub/agent-runtime-java show 5839b98:service/agent-service-app/src/main/java/com/openjiuwen/service/app/controller/a2a/A2AAgentExecutor.java
git -C D:/GitHub/agent-runtime-java show 5839b98:service/agent-service-app/src/main/java/com/openjiuwen/service/app/orchestrator/RemoteInvocationBatchMapper.java
git -C D:/GitHub/agent-solution show 7de1c14:common/example/bank-intent-acceptance-demo/bank-demo-common/src/main/java/com/openjiuwen/example/bankintent/agent/BankInterruptRails.java
git -C D:/GitHub/p161-obs show 9103b785:observability/backend/src/main/java/com/observability/ingest/SafeProjectionMasking.java
```

文档体检：`python scripts/observability/table_pipe_audit.py` 退出码0，真缺陷0；本件未运行Maven、未启动服务、未改数据库、未改ACL、未创建闭包。

## 10. 23:39复核增量

本轮按主人要求，以AI-2评审意见和AI-1修改后的最新文档再核对一遍。**最新文档的修改时间是23:01至23:03，与本件23:37评审读取的版本一致；AI-1的修改没有关闭下列P0（00只更新了顶部一段，后面仍冲突）。**

| 上轮结论 | 最新状态 | 复核依据 |
|---|---|---|
| P0-1 确认轨是final、A1无注入点 | **仍未关闭** | 合同§2第35行仍写“适配子类可调用super”；消费计划Task 2第106行仍写“ObservedConfirmationRail调用原super”；`BankInterruptRails.java:77` 仍是final |
| P0-2 业务FAILED被根接纳覆盖 | **仍未关闭** | Task 4虽改了`A2AAgentExecutor`，但RED只写“原根COMPLETED不因验签失败变FAILED”，没有覆盖`accept(COMPLETED)`/`executionOutcome()`与业务FAILED的优先级；Task 5的RED也没有这组 |
| P0-3 操作身份/累积器生命周期 | **仍未关闭** | Task 2只写“不可变累积器”，没有operation registry、确认与执行合并、重放String形态、重启等待起点 |
| P0-4 采集点没落到叶子进程 | **仍未关闭** | Task 2仍只有单个A1模块；没有balance/transfer/wealth-purchase三叶子的装配矩阵；`BankTools`仍只被引用、未被替换 |
| P0-5 00索引与正文冲突 | **已按1020文档修改关闭** | 00第5/110/116/1230行已改为“已确认/0.1.16”，第116段加历史备注；§2新增R-94/R-95/R-96；补基线BOM表。代码/构建仍未实施 |

**需要修正我上轮的一处判断：**

- 上轮P1-9把“计划写8模块”当成与平台10模块不一致。复核后确认：**solution锁定提交`7de1c14`的银行Demo确实是8模块，计划B1写8模块没有错**；平台`upstream`快照是10模块、多debit/credit，是另一份载体。真正要防的是**两套BankTools不能混进同一classpath**，以及不能用solution 8模块闭包代签EVT-05。本件§4 P1-9和§6已按此修正。
- 补充一条上轮没展开的P1-16：`BankBusinessSettlementPolicy`放在泛化solution模块，但required/optional是银行专属规则，缺少profile注入SPI；这会和P0-3的“银行执行profile”一起返工。

**对AI-1“已修正”的核对：**

- “验签失败或缺扩展只记WAITING_SOURCE、不改变根终态”在合同§4.2和§12本来就已经写明，本轮没有新增实现合同；它关掉的是“验签失败被误当根失败”的风险，不是我上轮P0-2的“业务FAILED被COMPLETED覆盖”。
- “源锁SHA/POM核对、文档列数和94条计数检查通过”属于文档/源锁卫生，不能证明`ConfirmationRail`可观察、根接纳路径可承载业务失败、叶子采集点存在；这些仍是施工阻断。
- “测试设计已同步”我核对过：测试设计仍是22:58版本，没有BR-01至BR-05这五组；我上轮的测试补充建议仍成立。

**对AI-2评审意见的判断：**

AI-2同意的三点（COMPLETED等价码、独立消费增量、拒办/分类挂账）我**没有异议**；源锁308d7bb/5839b98/7de1c14我也认可。但AI-2审的是“这三个决定和源锁能不能一起通过”，没有审“合同能不能按现有源码施工”。我上轮的P0不是反对这三个决定，而是指出**决定正确、落点不成立**：确认轨不能继承、根接纳会覆盖、叶子采集点没装配、00还写错版本。因此AI-2的结论可以作为**方向批准**，但不能替代施工前的合同勘误。

**本轮复核结论：**

- **P0-1至P0-4全部仍然成立**，AI-1的修改没有关闭任何一个；**P0-5已通过1020文档修改关闭**（代码/构建仍未实施）。
- 我上轮的P1-9判断需要修正（8模块不是计划错误，是两套载体），其余P1仍成立；新增P1-16；P1文档项已在1020同批修入合同/计划/00。
- 建议不变：先修文档（已做），再批准Task 0；当前状态仍是“合同方向已确认、实施合同未闭合（P0-1至P0-4）”。

## 11. 对AI-2复核意见的复核与优化建议（10-20 00:14）

**总判断：AI-2的复核合理，方向一致。** 它确认了5个P0、确认Task 0不批、确认Java基线不换、确认上游小改只能走fork+patch。四步“先只改文档”的顺序也对：先修索引/过时句子，再改包装器，再写装配矩阵/操作注册表/根优先级/profile，最后补BR-01至BR-05并先红。没有原则性分歧。

### 11.1 同意的点

- **5个P0成立，Task 0不批。** 确认轨final、00双口径、根接纳覆盖、操作身份、叶子采集点，AI-2都核到了源码/文档层（其中P0-5文档项已于1020关闭）。
- **8模块判断修正成立。** solution `7de1c14` 是8模块；平台`upstream`快照多debit/credit是另一份载体；两套`BankTools`不能同classpath，8模块闭包不能代签EVT-05。
- **`BankBusinessSettlementPolicy`不能先放泛化solution。** required/optional是银行规则，应与操作注册表一起做成可注入profile；这与P0-3/P1-16一致。
- **root span先不放进Task 3。** AI-2选择930继续用“每请求新建rail”规避+`OJ-JAVA-07`守门，比在Task 3顺手改Core更稳；真要移植就单开Core补丁，manifest写base+patch，不叫未修改0.1.16，也不进Workflow。
- **上线编译只认一组。** Core `308d7bb`、Runtime `5839b98`、solution `7de1c14`、平台 `9103b785`；`5839b98`/`7de1c14`是本地P161提交，fetch不会更新。其余是证据快照/实验坐标/上游develop，不混入。
- **上游小改不改`upstream/`。** 能包装的放adapter；必须改时独立检出+最小patch+自定义坐标+manifest；当前P0-1/P0-2/P0-4不是上游能力问题。

### 11.2 建议的优化：四步不变，但同一批把P1文档项一起修

AI-2的四步只覆盖了P0和BR-01至BR-05；如果只按这四步改，下面这些**同文档的P1**会在下一轮再返工。建议在“只改文档”这一批里一并处理：

| 文档 | 同一批应补的P1（1020已执行） |
|---|---|
| 合同§3.2 | `BusinessOperationResult` 的 `scope`/`summary` 字段、`BusinessResultSnapshot` 定义、操作注册表/累积器载体 |
| 合同§4.2 | HMAC密钥下发/轮换/吊销、canonical JSON规则与黄金向量、签名覆盖TaskState |
| 合同§5 | 根接纳优先级矩阵必须列全 `RootInputInvocation.finish`、`DeferredSettlement.accept`、`A2AAgentExecutor`阻塞/流式三条路径 |
| 合同§7.2 | 嵌套`business_result`的递归脱敏、递归键排序、64KiB发送侧上限与1MiB批量上限的关系 |
| 合同§8 | 既有`BANK_DEMO_EXECUTION`日志与`GEN_AI_TOOL_OUTPUT`的脱敏边界；成功不写旧`business_result_code`或标legacy |
| 消费计划Task 4/5/6/7 | Task 6加`SafeProjectionMasking`；Task 4加密钥/轮换；Task 5加profile SPI；Task 7加`scope`/`summary`与旧标量策略 |
| 00索引 | 第5/110/116/1230行双口径；§2补“`business_result_code=SUCCESS`作废、白名单嵌套例外”；加基线BOM表 |

理由：这些P1和P0改的是同一批段落/同一批Task；分两轮会让“合同刚送审又发现字段没定义”，拖慢整体。**这不是扩大施工范围，只是把文档一次改完整。**

### 11.3 建议的优化：包装器/叶子矩阵写到“哪个进程”

AI-2说“新运行时在adapter里重装工具和rail，upstream不动”，方向对，但需要落到进程级，否则Task 2还是会写出一个“单模块观察三个叶子”的假方案。建议合同/计划直接写：

| 进程 | 包装对象 | 产出 |
|---|---|---|
| balance-agent-runtime | `query_balance`工具 | 余额成功/失败投影 |
| transfer-agent-runtime | `execute_transfer`工具+`ConfirmationRail`包装 | 确认决定、等待耗时、转账回执/失败 |
| wealth-purchase-agent-runtime | `purchase_wealth`工具+`ConfirmationRail`包装 | 确认决定、等待耗时、购买回执/失败 |
| entry Runtime | `a2a_delegate`远端失败+批成员聚合 | 远端错误码/业务投影消费 |

同时写明：包装器是组合不是继承；重放只读已冻结操作登记，不解析字符串；每个叶子都要有“无包装/未注册工具不产生成功投影”的负控。

### 11.4 建议的优化：BR-01至BR-05写成可执行断言

AI-2要求“必须有根接纳优先级和确认轨重放”，同意；但RED要能直接写，建议把这五组的最小断言固定为：

- **BR-01**：approve/reject/intent-change/继续追问四种输入；工具执行1/0/0/0；只有reject(CANCELLED)生成业务取消；Map和String两种`RejectResult`都不误判；重放不重复条目。
- **BR-02**：`RootInputInvocation.finish`、`DeferredSettlement.accept`、`A2AAgentExecutor`阻塞/流式四条路径，业务FAILED都不能被COMPLETED覆盖；waiting/真实取消优先；无confirmed root不结算。
- **BR-03**：确认+执行合并一条；reject单条；approve+工具失败保留CONFIRMED+FAILED；同工具两次不合并；attempt递增唯一；重启缺源不造成功。
- **BR-04**：嵌套键序/数组序/1.0 vs 1/-0.0/NFC-NFD/重复键/NaN-Infinity；坏MAC/错key/未知版本/旧绑定全WAITING_SOURCE；签名与TaskState矛盾拒收。
- **BR-05**：嵌套secret/PII递归脱敏；嵌套键换序幂等；16/17操作边界；一条超大事件不拖垮整批。

### 11.5 结论

AI-2的复核**合理**，不需要改方向；需要做的是**范围优化**：四步照做，但把§11.2的P1文档项并进同一批，把§11.3的叶子矩阵和§11.4的可执行断言写死。**1020已按此执行完毕**（见§12），下一步是送审；P0-1至P0-4仍未实现，Task 0仍不批。

## 12. 1020文档修改执行记录

主人明确“按这个改文档”后，已按§11的范围执行，**只改文档，未改代码、未创建检出、未构建、未安装**。

| 文件 | 本次修改 |
|---|---|
| `00-现行口径与作废条款索引-0922.md` | 第5段改“已确认、未实施”；补基线BOM表；第116段加历史备注并注明0.1.17作废、现行为原0.1.16；§2新增R-94/R-95/R-96；§6加1020变更记录 |
| `79-银行工具业务结果消费与跨A2A合同-1019.md` | 确认轨改组合包装器；补叶子采集矩阵/操作注册表/累积器载体/银行profile；补根接纳优先级七条；补HMAC密钥/轮换/canonical JSON/TaskState签名；补嵌套脱敏/递归规范化/64KiB与1MiB关系；补日志Span脱敏；§12加1020勘误 |
| `Jiuwen-五案业务结果消费-测试设计与用例-1019.md` | 新增§4.1 BR-01至BR-05五组P0子检查及可执行断言 |
| `Jiuwen-五案消费独立增量-实施计划-1019.md` | 加基线BOM约束、root span不在Task 3、叶子装配矩阵；Task 2改组合包装器并补重放/approve失败；Task 4加密钥/canonical/TaskState；Task 5补四条根接纳路径/操作注册表/profile SPI；Task 6加SafeProjectionMasking/递归规范化/批量边界；Task 7加scope/summary/旧标量 |
| `Jiuwen-Core结构化工具结果保留-实施计划-1019.md` | 加“930 root span并发缺陷不在本包修；要移植单开Core补丁”约束 |
| `Jiuwen-Workflow原生图模式-实施计划-1019.md` | 加“Workflow Core保持未修改0.1.16、不引入任何Core patch”；GRF-07加源SDK未截断/中文emoji边界 |
| `79-Core结构化工具结果保留-接口签名设计-1019.md` | §1.1“基类API缺失”加历史备注，指向§1.2现行308d7bb |
| `02-接口与事件契约.md` | safe_projection加business_result白名单嵌套例外；SUCCESS示例改COMPLETED并加R-94注 |
| `Jiuwen-余16案方案覆盖与补充计划-1019.md` | “状态为送审”改“已按用户裁决确认、未实施” |
| `Jiuwen-Core结果与Workflow模式-测试设计及用例-1019.md` | §4“五条还需消费合同”改为“合同已确认，按五案测试设计继续” |

检查：`python scripts/observability/table_pipe_audit.py` 退出码0、真缺陷0。正式94仍77/3/13/1；**P0-1至P0-4仍未实施，P0-5文档项已关闭，Task 0未批**。

**1020 00:45 复核通过后的收口**：10份文档已由用户复核通过；基线BOM确认为唯一编译表。按用户要求再收三处：①A1收成“共享库 + `BusinessResultAutoConfiguration` 包装三个叶子”，不再保留“各叶子自建运行时”第二方案，`upstream/`应用不改；②BR-01明确必须打在真实`ConfirmationRail`实例上，包装器不另抄词表；③BR-02按合同§5七条顺序逐条写死；④Task 0加“结果保留线尚无独立提交/CR12/C1至C5证据”的当前阻断，消费线检出不能创建，下一步先完成结果保留线自己的RED。
