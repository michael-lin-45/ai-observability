# Jiuwen Java 高码 P06 / EVT-10 执行形态扩展与 spec 草案（草案·待冻结）

> **状态：草案·待冻结（DRAFT / NOT FROZEN）。** 本文件不构成合同，不改变任何已冻结制品、验收账本或 94 案状态。
> EVT-10 仍为 `NOT_RUN`；本草案未产生任何新运行数字，所有数字均引自既有原件（路径随文标注）。
> 起草日期：2026-11-08。**2026-11-08 已接收主线裁决（路线 B）；本稿为接收修订版，仍不具备正式冻结条件。**
> 冻结须主线评审后另起「EVT-10 spec v1（冻结）」并登记 sha256；本草案不作冻结输入。

---

## 0. 为什么要起草：四处判据错位

| # | 事实（原件） | 后果 |
|---|---|---|
| 1 | 用例原文：EVT-10 判据是「适配层产出 span 增量恒为 0」，**没有** identity/attempt/phase 任何槽位 | [测试用例-1014.md:120](file:///d:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102/docs/tests/observability/Jiuwen高码银行业务验收载体-测试用例-1014.md#L120) |
| 2 | oracle harness 实际按**四槽**判（`identity/attempt/phase/service` + `instrumentation_scope`），并要求 spec 先冻结 | [jiuwen_evt10_span_oracle.py:57-96](file:///d:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102/test/observability/jiuwen_evt10_span_oracle.py#L57-L96)（`SLOT_FIELDS`/`EXEC_FIELDS`/`SPEC_FIELDS`、必填、`Counter(phase)` 相等） |
| 3 | 原方案明写「Workflow 包装器的 GRAPH_RUN/NODE 另有 owner，不混进本案零重复判据」 | [余16案方案覆盖与补充计划-1019.md](file:///d:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102/docs/plans/Jiuwen-余16案方案覆盖与补充计划-1019.md) §3.2 |
| 4 | 主线裁决理由：现行详设 79 §11.30 已要求 `identity/attempt/phase/service` + `instrumentation_scope` 对账；四槽另立案会**拆开既有合同** | 79 §11.30 在 integration 工作树 1027 版；本工作树 79（1014 版）grep `instrumentation_scope`/`11.30` 均 0 命中（2026-11-08 只读核） |

⇒ 现网真实情况：**用例行判「adapter 增量 0」，harness 判「四槽对账」，两者从未在同一份冻结文本里对齐**；所以 harness 永远 `NOT_RUN/spec-missing`，而主线若按旧用例行验收，又只会得到「adapter 增量 0 待复验」。**只冻结 spec 而不改用例行 = 制造双判据。**

据既有五轮实测（`tmp/test/evt10-window/evt10-1107d-20261108-163358/`）：场景为「查我的余额」，工具 `query_balance`，35 个属性键中 `bank.operation*`/`attempt`/`phase` 命中 0；账本 `Binding` 构造强制 `toolName=="execute_transfer"`（[BankMoneyExecutionStore.java:87](file:///d:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102/demo/mobile-bank-jiuwen-java/adapter/business-result/src/main/java/com/bankdemo/jiuwen/result/BankMoneyExecutionStore.java#L87)）。

### 0.1 主线裁决接收记录（2026-11-08）

| # | 裁决 | 本稿落实位置 | 遗留 |
|---|---|---|---|
| 1 | **采用路线 B**；「adapter Span 增量 0」与「四槽逐行对账」两条断言同时保留 | §2.2 路线 B、§4 | — |
| 2 | 只给**既有 SDK Tool Span 加可信属性**；**不得新建 adapter Span 再算作 SDK owner**；`bank.operation.*` 是属性名，**不能按前缀判定采集 owner** | §2.1、§2.2、§4 | 采集 owner 判据仍按 `instrumentation_scope`，非属性前缀 |
| 3 | 同意三个属性名纳入**版本化合同**，但须先定语义：identity 唯一来源、attempt 所属业务域、phase 产生边界；**禁止缺值用 `toolCallId`/会话号/`UNKNOWN` 凑齐**；属性映射是**观测契约，不授予执行或重试权限** | §1.2、§3 ②、§6 | 语义三条待主线定稿（§6 Q1-Q3） |
| 4 | 转账装配缺口确认存在，但「upstream 零命中」**不能单独证明最终进程装配**；接收时须核 handler / capture factory / 观察 rail / body 包装 / 新 JAR 真实加载 | §2.4（新增）、§3 ⑥ | 实核在冻结接收时做，不在本轮 |
| 5 | 五轮方案须调整后再冻：r3 重试须符合真实合同、副作用未知不得再执行；r4 改独立子门、零行须排除漏采/采样/分页；r5 区分业务幂等与证据负控 | §1.4、§2.3、§3 ⑤ | r3 重试合同归属待裁（§6 Q4） |
| 6 | 同批修订清单补 **00 现行口径索引**，并**检查测试方案的 owner 描述**；新 manifest 在真实构建冻结时生成，**不提前改旧清单** | §5 | — |
| 7 | **事实更正**：现行 harness **没有** phase 三值白名单；`validate_spec` 接受 `UNKNOWN`、`server`、`execute`，只拒空 spec ⇒ 「三值合法集合」只能作**提案**，须明确适用范围并补正负控 | §1.2 | 需 oracle 改版才生效 |

---

## 1. `expected_executions` 与 `phases` 词表草案

### 1.1 spec 文件形态（每轮一份，不得共用）

oracle 的 `trace_id` 是**单值**，五轮各自一条 trace，故 **五轮 = 五份 spec**（文件名 `<runId>-spec.json`）。共用一份会导致 trace 不符直接 RED。字段就按 harness 现有必填键写，不另造：

```json
{
  "schema_version": 2,
  "trace_id": "<该轮 traceId，取自 export-tap.jsonl>",
  "unit": "epoch_ns",
  "external_parent_ids": [],
  "phases": [["execute", 1]],
  "expected_executions": [
    { "identity": "op-1", "attempt": 1, "phase": "execute",
      "service": "transfer-agent", "instrumentation_scope": "openjiuwen.tracer.otel" }
  ]
}
```

字段约束（逐条对应当前源码，`validate_spec` 是**精确键集**，多一键即 `spec: missing or unknown key`）：顶层只允许 `schema_version/trace_id/unit/phases/expected_executions/external_parent_ids` 六键，**不存在**顶层 `service`；`schema_version=2` 且必须是 int；`unit ∈ {iso, epoch_s, epoch_ms, epoch_ns}`；`phases` 必须是 `[[phase, count], ...]` 的**列表**（不是对象），`count` 为 >0 的 int 且 phase 不得重复；`trace_id` 必填非空；`expected_executions` 每条精确五键 `identity/attempt/phase/service/instrumentation_scope`，`attempt` 为 ≥1 的 int，四槽组合不得重复；`Counter(phase)` 必须与 `phases` 相等。

### 1.2 `phases` 词表 —— **提案，不是现行校验**

**先认事实（主线合成探针 + 本稿对源码复核）：当前 `validate_spec` 对 phase 取值只做两件事**——非空文本、同轮不重复（[jiuwen_evt10_span_oracle.py:81](file:///d:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102/test/observability/jiuwen_evt10_span_oracle.py#L81)）。因此 `UNKNOWN`、`server`、`execute` 都**会被接受**；`validate_spec` 虽拒空 spec，但**就 phase 取值而言不存在白名单，合法词表在代码里没有落地**。本稿以下内容全部是**提案**。

| phase | 语义 | 可观测来源 |
|---|---|---|
| `execute` | 工具 body 正常返回（账本终态 CONSUMED） | `NativeBodyObservation.record()` 的 `returned=true` 分支 |
| `execute_error` | 工具 body 抛错（账本终态 CANCELLED/未消费） | 同上 `threw=true` 分支 |
| `rejected` | 未进入 body 即被拒（前置校验/确认缺席），不产生执行 | 账本 `ObservationState.UNKNOWN` 且无 body 记录 |

**提案的适用范围（须写进冻结文本）**：仅约束 EVT-10 spec v1 与其投影生产者；不改其他用例、不改 `status_code` 判据、不改 oracle 对 `service`/`instrumentation_scope` 的现行校验。

**若要实施，须同时补三条正负控（缺一不可）**：
1. **正控**：`execute`/`execute_error`/`rejected` 三值各自有真实样本可生成行，且 `phases` 计数相等；
2. **负控**：词表外取值（至少含 `UNKNOWN`、`server`、空串）必须被拒，并给出**稳定 reason code**；不得静默归并到三值之一；
3. **边界**：`rejected` 只允许用于「未进 body」；缺数只能缺行，**不得**用 `UNKNOWN`/`NOT_IMPLEMENTED` 充当 phase 语义。

> 注意区分：`normalize` 对 `status_code` 有 `{UNSET, OK, ERROR}` 白名单（[同文件:109](file:///d:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102/test/observability/jiuwen_evt10_span_oracle.py#L109)），那是**另一条既有校验**，不能拿来证明 phase 有白名单。

### 1.3 槽位空/非空（"空值算不算通过"的口径）

| 槽位 | 必须非空 | 允许为空 | 空值判定 |
|---|---|---|---|
| `identity` | 每一行 | — | 空 = RED（现行 `all(text(...))` 校验即拒） |
| `attempt` | 每一行 | — | 缺失/0/非整数 = RED（现行） |
| `phase` | 每一行 | — | 非空即过（**现行**）；词表外 = RED 属**提案**（§1.2） |
| `service` | 每一行 | — | 空 = RED（现行）；取值须来自资源/运行时真实值，不由前缀猜 owner |
| `instrumentation_scope` | 每一行 | — | 空 = RED（现行）；须与 spec 声明逐行相等（[同文件:116](file:///d:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102/test/observability/jiuwen_evt10_span_oracle.py#L116)） |
| 整轮 `expected_executions` | — | — | 现行**不接受空**（`:84` `spec: execution manifest missing`）；`phases` 也不接受空（`:76`）；`normalize` 拒空 rows（`:100`）⇒ 空轮在现有 oracle 下**无法判 PASS**，只能走 §1.4 r4 的独立子门 |

### 1.4 五轮受控差异矩阵（主线裁定后修订）

| 轮 | 场景 | 期望执行 | `phases` | 关键断言 |
|---|---|---|---|---|
| r1 | 转账成功，首次投递 | 1 条：`identity=op-1, attempt=1, execute`（`service=transfer-agent`） | `[["execute",1]]` | 行集合不得出现第 2 条；adapter Span 增量仍为 0 |
| r2 | 同 r1 再发一次（新 session，一致性控制） | 1 条：`op-2, attempt=1, execute` | `[["execute",1]]` | 与 r1 结构逐键相等（trace/时间/identity 除外） |
| r3 | 首次 body 失败 → 重试（**须按真实重试合同分两档**） | 3a：`op-3, attempt=1, execute_error` + `op-3, attempt=2, execute`（`[["execute",1],["execute_error",1]]`）；3b：仅 `op-3, attempt=1, execute_error`（`[["execute_error",1]]`） | 见左 | 3a **仅当**工具/账本合同明确「该失败副作用确定未发生、可安全重试」；3b 用于**副作用未知**，**禁止**为覆盖 attempt=2 而再次执行；两档不得互代 |
| r4 | **独立子门**：确认缺席、body 零执行 | 独立 spec 文件，`expected_executions` 按子门口径单列 | 见 §1.4 注 2 | 保留原五轮非空对账要求；零行必须同时排除①漏采②采样丢弃③分页遗漏；**不得**直接放开空集合当 PASS |
| r5 | 同业务身份重复投递（业务幂等 vs 证据负控，**分层**） | 业务层：1 条 `op-5, attempt=1, execute` + 二次投递**不得产生第 2 条执行行**（允许返回已有回执） | `[["execute",1]]` | 核心断言是**原 body/副作用不再执行**，不是「行数为 1」；「重复执行槽被 oracle 拒绝」只作**证据负控**（`:113` `duplicate execution`），不能替代业务幂等验证 |

> **注 1（r3）**：若账本/工具合同未给出「失败后副作用状态」的确定语义，本轮只能按 3b 冻结；3a 须等合同补齐后才启用。重试权属不在本草案授予范围（§0.1 第 3 条）。
> **注 2（r4）**：现有 oracle 拒绝空集合，故 r4 **不能**写成 `expected_executions: []` + `phases: []`。可行路径二选一：(a) oracle 增「声明为空子门」模式并配三条排除判据；(b) 把 r4 作为**同轮内的独立断言**（同 trace 内工具 Span 数为 0、非工具 Span 存在、`adapter` 增量为 0、采样率=1 有原件），spec 仍按非空五轮冻结。推荐 (b)，它不需要放开空集合。
> **注 3（r5）**：`normalize` 的 `duplicate execution (serial or overlapping)`（`:113`）只能证明「证据里没出现重复执行槽」；业务幂等必须另证「工具 body 第二次未被调用」（账本/工具调用计数 + 投递前后差分），两层证据分开挂。

差异落在 **attempt 序列、phase 分布、条数**三处；r4 与 r5 的差异还落在**子门/层次**，不会退化成「五轮一致」。

---

## 2. 场景改造方案：从「查余额」到「能写账本的转账」

### 2.1 硬约束（先说不能做什么）

- `execute_transfer` **不在** balance-agent 的工具集；账本 `Binding` 也只在 `execute_transfer` 上生效。
- 冻结 release `jiuwen-p06d-1106-20261106-052500` 的 `notIncluded` 原文为「observability UI、bank UI、Swarm、debit/credit/wealth-advisor/general-assistant、workflow-bank 载体」——**transfer 不在排除名单内**，只说明可纳入候选，**不代表原生门已满足**；真正约束是 `executionInputsBaseline.roles` 只有 balance/intent 相关项、release 内容不含 transfer jar。
- 复用缓存 `r37-closure70-1103-cache/builds/687cf11` 只有 `bank-balance-agent-runtime-0.1.2.jar` 与 `bank-intent-agent-runtime-0.1.2.jar`，**没有** transfer/credit/debit 运行时。
- 但 **transfer 运行时并非不存在**（2026-11-08 只读取证，未启动）：
  - 本工作树 upstream 有源码模块 [`transfer-agent-runtime`](file:///d:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102/demo/mobile-bank-jiuwen-java/upstream/bank-intent-acceptance-demo/transfer-agent-runtime)，其 `target/bank-transfer-agent-runtime-0.1.2.jar` 为 **152,222,616 B**（mtime `2026-11-02 21:20`）——**开发构建目录产物**；
  - 仓外 closures 有多枚同名制品（`D:/GitHub/closures/bank-result-consumer-1019/baseline/sut-artifacts/` **152,236,488 B**、`releases/r36-money-candidate-1030/sut-artifacts/` **153,688,486 B**、`baseline/repository/.../0.1.2/` **152,246,489 B**）；
  - 以上**均不在** P06 冻结 release 内，且开发构建目录产物按 [07 签收硬停](file:///d:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102/.trae/rules/obs-signoff.md) 不得用于签收 ⇒ 即使用就地源码，也必须重新构建并**新冻 release**。
- 该模块 registry 已含 `execute_transfer`（`BankTools.transfer()` + `BankDemoAgentFactory`，见 [TransferAgentApplication.java:48-53](file:///d:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102/demo/mobile-bank-jiuwen-java/upstream/bank-intent-acceptance-demo/transfer-agent-runtime/src/main/java/com/openjiuwen/example/bankintent/transfer/runtime/TransferAgentApplication.java#L48-L53)），默认端口 **18202**（`server.port: ${TRANSFER_AGENT_PORT:18202}`，同模块 `application.yml` 第 2 行）；agent 名 `transfer-agent`。
- **源码缺口**：上游该类直接 `new ConfirmationRail(...)`；`upstream/` 内对 `BusinessResultCaptureFactory` / `ObservedConfirmationRail` **0 命中**（2026-11-08 只读 grep）⇒ 必须在 demo adapter 侧补装配。**但零命中不等于最终进程已装/未装**，见 §2.4。
- **采集 owner 判据**：`bank.operation.*` 只是属性名。判 owner 看 `instrumentation_scope`（现行为 `openjiuwen.tracer.otel`）与真实加载链；**不得**按属性前缀推断 owner，**不得**新建 adapter Span 再算作 SDK owner。spec 层已直接拒绝这类推断（`:71` 报错文本 `legacy owner inference rejected`），不需要新增判据。
- 原方案禁止把 Workflow 的 `GRAPH_RUN/NODE` owner 混进 EVT-10 零重复判据（§0 第 3 条）。

⇒ 「把 balance-agent 的输入换成转账」做不到；必须引入**含 `execute_transfer` 的 agent 运行时**（DeepAgent + HITL 确认，非 workflow），并**同时**补 demo 侧装配（§3 ①b），否则只能拿到工具 Span、拿不到可对账的 identity/attempt/phase。

### 2.2 路线（主线已定 B；A 保留为对照）

**路线 B（已裁决采用）：EVT-10 扩形态，「adapter 增量 0」+「四槽对账」双断言**
- 新增 `transfer-agent` 运行时进 release（源码在本工作树 upstream，但须**重建**并进新冻 release；不得用 `target/` 或 closures 里的历史 jar）；`executionForm` 加该进程；端口用上游默认 **18202**（须核 FREE，本草案未实测）；`executionInputsBaseline.roles` 增该 jar。
- **demo 侧装配**（§3 ①b）：新增同构启动单元，用 `ObservedConfirmationRail` 委托原轨 + 生效 `BankBusinessResultCaptureFactory`；`upstream/` 零修改（CAR-03 要求其 diff 恒为空）。
- 属性写在**既有 SDK Tool Span**上：`Span.current().setAttribute(...)`，**不新建 Span**。
- 判据保留「adapter 增量 0」为子断言（不删原反向门），新增四槽逐行对账。
- 坏处：必须重写用例行与 94 台账描述；release 面变大（多一个运行时 + 一个应用类）。

**路线 A（未采用，仅留档）**：EVT-10 保持原判据，四槽另立案（R35-E 系）。主线已否决：会拆开 79 §11.30 既有合同（§0 第 4 条）。

### 2.3 五轮内容差异怎么落地

| 轮 | fixture 侧动作 | 是否需改 fixture 程序 |
|---|---|---|
| r1 | 转账提示词 → 确认 → 成功 | 需要 transfer 侧成功脚本与 fixture-model 回应；本仓 `test/observability/fixtures/transfer-success.json` 是 **workflow** 形态（`expectedSpanKinds` 为 `GRAPH_RUN/BUSINESS_NODE/SPRING_AI_CALL`），不可直接复用 |
| r2 | 同 r1 再发一次（新 session） | 否 |
| r3 | 首次注入工具失败；**先定副作用语义**，再决定是否走 attempt=2（§1.4 注 1） | 是（需 agent 侧重试语义与账本状态判定） |
| r4 | 只发转账提示词，确认缺席 | 否（子门按 §1.4 注 2 的 (b) 路径实现） |
| r5 | 同业务身份重复投递（幂等），并另挂证据负控 | 是（需能重复投递同一 operationId，且能读工具调用计数） |

> **取证记录（2026-11-08，只读，未起任何服务）**：`ls -l` 读 upstream `transfer-agent-runtime/target/` 与 closures `bank-result-consumer-1019/{baseline,sut-artifacts,releases/r36-money-candidate-1030}` 的字节数/mtime；`Grep` 在 `demo/mobile-bank-jiuwen-java/upstream` 搜 `BusinessResultCaptureFactory|ObservedConfirmationRail` 得 0 命中；`Read` 读 `TransferAgentApplication.java`、`transfer-agent-runtime/src/main/resources/application.yml`、`p06_sdk_scope_inventory.json` 第 6 行、冻结 manifest 第 6 行、本地 oracle 源码 40-170 行；`Read` 读用例行 114/116/120。本草案未启动任何进程、未核端口、未构建。

### 2.4 接收时必须实核的装配链（对应裁决第 4 条）

「`upstream/` 零命中」只证明**快照源码里没有引用**，不能证明最终进程装了或没装。冻结接收时须逐项留原件：

1. **handler**：进程内 `AgentHandler` 实例类型（`JiuwenCoreAgentHandler`）与其 `getBusinessResultCaptureFactory()` 返回值非 null；
2. **capture factory**：`BankBusinessResultCaptureFactory` 是否真被装载（bean 名/类型 + 条件属性 `bank.business-result.enabled=true` 的真实取值）；
3. **观察 rail**：`ObservedConfirmationRail` 是否真挂在 agent 上（`deep.getAgent().registerRail(...)` 或等价装配点），且委托的是上游 `ConfirmationRail`；
4. **body 包装**：`NativeBodyObservation.over(...)` 是否真包住 `execute_transfer` 的 `LocalFunction`；
5. **JAR 加载**：进程实际 classpath 里的 transfer jar 路径 + SHA256，与冻结 manifest 逐字节一致（不核哈希不得声称进程加载的是哪份代码）。

以上 5 项任一缺失，即使四槽对账能跑出数字，也**不得**签 EVT-10。

---

## 3. 依赖与顺序（含权限归属）

| 序 | 依赖 | 内容 | 归属 | 是否新冻 release |
|---|---|---|---|---|
| ⓪ | 属性语义定稿 | identity 唯一来源、attempt 所属业务域、phase 产生边界；禁缺值用 `toolCallId`/会话号/`UNKNOWN` 凑齐；映射**不授予执行或重试权限** | **主线定稿** | 否（合同条款） |
| ① | 执行形态扩展 | 引入含 `execute_transfer` 的 agent 运行时 + 端口 + 网关路由 + `executionForm` 重生成 | 运行时由**主线/产品**提供；P06 测试侧重生成清单 | **是**（新 release，旧 manifest 不动） |
| ①b | demo 侧 transfer 装配 | 新增同构启动单元：`ObservedConfirmationRail` 委托上游 `ConfirmationRail` + `BankBusinessResultCaptureFactory` 生效；`upstream/` 零修改 | **本线可写**（1 个应用类 + 1 处 rail 装配），算新载体，须主线认可 | **是**（随 ①） |
| ② | ledger→Span 属性绑定 | `NativeBodyObservation` 新增 `writeSpanIdentity`（约 30 行，`Span.current().setAttribute`）；**只加属性，不新建 Span**；属性名 `bank.operation.identity/attempt/phase` 须依 ⓪ | **本线可写**，但须随 ① 一起新冻 | **是** |
| ③ | spec 冻结 | 本草案 §1 → EVT-10 spec v1，含五份/批（逐轮 trace）与 r4 子门口径 | **主线评审冻结** | 否（文档，但须与 ① 同批生效） |
| ④ | 投影生产者 | `<runId>-platform.json` / `<runId>-source.json` 生成器 + attribute→slot 映射；只投影工具 span，排除 chain/http/llm | **P06 测试侧可写**，映射须依 ③ | 否 |
| ⑤ | 采集判据补强 | ①r4 子门的漏采/采样/分页排除判据（§1.4 注 2）②r3 副作用语义门③r5 业务幂等与证据负控分层 | P06 测试侧写判据，主线确认 | 否 |
| ⑥ | 装配实核 | §2.4 五项原件（handler/factory/rail/body/JAR 哈希） | 冻结接收时由 P06 测试侧出原件，主线核 | 否 |

前置顺序：⓪（语义）→ ①（运行时）→ ①b（装配）→ ②（绑定）→ 新 release → ④（投影）→ ③（spec 冻结，须在平台读取之前）→ ⑥（装配实核）→ 跑五轮。⑤ 与 ③ 并行。

---

## 4. 风险：改动执行形态对既有 94 案的影响

| 风险 | 影响面（有原件） | 处置 |
|---|---|---|
| 与 EVT-10 原判据冲突 | 用例行只要求「adapter 增量 0」，加四槽等于改判据 | 冻结时**同批**改用例行 120，不能只冻 spec（见 §5） |
| 与「不混 Workflow owner」冲突 | 原方案 §3.2 明写排除 workflow owner | 路线 B 只能用 DeepAgent 系 transfer/credit/debit；若唯一实现是 workflow-bank，则只能回退路线 A |
| **按前缀判 owner** | `bank.operation.*` 是属性名；`sdkScopeInventory` 的 owner 判据是 `scope`/`instrumentation_scope` | 判 owner 一律看 `instrumentation_scope` + 真实加载链；**禁止**用属性前缀推断；**禁止**新建 adapter Span 充当 SDK owner |
| **空集合放开** | r4 若写成 `expected_executions: []`，现有 oracle 直接拒（`:84`），且会掩盖漏采/采样/分页遗漏 | 采用 §1.4 注 2 的 (b)：同轮内独立断言 + 三条排除判据，不放开空集合 |
| **重试越权** | 属性映射不授予重试权限；副作用未知时重试会造成二次扣款 | r3 按 3a/3b 分档，3b 禁 attempt=2；重试合同由主线定（§6 Q4） |
| 依赖 balance-agent 的条目 | EVT-10（行 120）以 balance-agent 为唯一载体；EVT-06（行 116）用 balance 停叶证据；EVT-04（行 114）的既有 PASS 证据是**真实转账 HITL**（`intent=execute_transfer`、question「请确认是否向张三转账100元。」、同 sessionId 第 2 轮确认 → COMPLETE），载体是网关/原手机 UI 链路，**不是** P06 balance-agent 栈 | 路线 B 只新增载体、不删 balance-agent，故 EVT-10/EVT-06 原证据不作废，但 EVT-10 行须重写判据并重新挂证据。EVT-04 不受新增 transfer 进程影响；若日后用新栈重跑 EVT-04，须单独挂证据、不以本案代签 |
| 上游不可改 | 上游 `TransferAgentApplication` 硬编码 `new ConfirmationRail(...)`；`upstream/` 对 adapter 类 0 命中 | 必须走 §3 ①b 的 demo 侧单元，不得改 `upstream/`（CAR-03 要求其 diff 恒为空） |
| 装配未实核 | 零命中 ≠ 最终进程已装；§2.4 五项未核 | 冻结接收时逐项留原件；缺一项不签 EVT-10 |
| 端口占用 | transfer 上游默认 `18202`；本草案**未核**该端口当前 FREE，也未核与 EVT-04/其他原生批次是否重叠 | 开窗前按既有资源纪律逐个核端口与 java 进程；冲突则换端口并写进新 release 端口表 |
| adapter 增量语义 | 新属性写在 `bank.*`，只加属性不加 span；`sdkScopeInventory` 出现 `bank-workflow` 时按 adapter-increment 计 | 若引入 workflow-bank，`excluded[bank-workflow].reason` 失效须重生成；路线 B（DeepAgent 系）不受影响 |
| 采集层容量 | H2 `spans.ATTRIBUTES` 增 3 个短属性，长度风险低（未实测，标注未验证） | 冻结前用同型五轮核一次属性落库完整 |
| 状态误升 | 五轮跑过 ≠ EVT-10 PASS | 本草案不改账本；EVT-10 保持 `NOT_RUN`，只有双断言 PASS 且 §2.4 五项齐才谈状态 |

---

## 5. 设计文档与用例联动清单（否则主线会按旧判据验收而报错）

**现状：这项设计变化除本草案外没有任何正式/冻结文本记载，用例也未变更。** 若直接冻结 spec 而不改下列条目，主线会按旧行 120 验收（「adapter 增量 0」），与 harness 的四槽判据并存 = 双判据。

| 需同步的文件 | 位置/内容 | 何时改 |
|---|---|---|
| 测试用例-1014 | [行 120 EVT-10](file:///d:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102/docs/tests/observability/Jiuwen高码银行业务验收载体-测试用例-1014.md#L120)：判据改为「adapter 增量 0 + 四槽对账」，写明五轮差异矩阵、r4 子门口径与 r5 双层证据 | 路线 B 冻结时同批 |
| **00 现行口径索引** | `docs/specs/observability/design/00-现行口径与作废条款索引-0922.md`：现存唯一 EVT-10 条目在**行 3374**，内容是「1030 EVT-10 转 PASS、94=86/2/5/1」；而本工作树用例头部与账本现行均为「已撤回为 `NOT_RUN`、94=85/2/6/1」⇒ 索引**未同步撤回**。冻结时同批补「撤回 + 现行 NOT_RUN + spec 未冻结」条目与新指针（**本轮不改该文件**，它当前已被他人改动） | 冻结时同批 |
| **测试方案-1014 的 owner 描述** | [测试方案行 85](file:///d:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102/docs/tests/observability/Jiuwen高码银行业务验收载体-测试方案-1014.md#L85)「一个边界一个 owner」仍写「适配层只改事件形状不产 span…EVT-10（适配层 span 增量恒 0）」；[行 106](file:///d:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102/docs/tests/observability/Jiuwen高码银行业务验收载体-测试方案-1014.md#L106) 反向断言示例同口径。须补「四槽对账 + 属性不授权」表述，并检查全篇 owner 措辞 | 冻结时同批 |
| 总体进展与遗留方案复核-1103 | [行 17](file:///d:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102/docs/plans/Jiuwen-Java高码-总体进展与遗留方案复核-1103.md#L17) 台账中 EVT-10 描述（仍 `NOT_RUN`） | 冻结后更新描述，状态不变 |
| 余16案方案覆盖与补充计划-1019 | §3.2 EVT-10 定义（禁止混 Workflow owner） | 路线 B 需补「双断言 + 四槽」表述 |
| 详设 79 §11.30 | **在 integration 工作树 1027 版**（本工作树 1014 版无此节） | 冻结时补一节指向本 spec；改稿以 1027 版为准 |
| `test/observability/p06_sdk_scope_inventory.json` | `executionForm` 增载体；`excluded` 重评 `bank-workflow`；新 release 内嵌新 sha256 | 路线 B 冻结时 |
| P06 原生 driver 资源合同-1103 | 新增端口/进程角色/资源门条目（路线 B） | 同上 |
| 新 release manifest | 登记新运行时 jar、`executionInputsBaseline.roles`、新端口；**在真实构建、冻结时生成，不提前改旧清单** | 冻结时新建，**不改** `052500` |

**不改的东西**：`jiuwen-p06d-1106-20261106-052500/manifest.json` 一个字节不动；94 案分母与状态不动；EVT-10 保持 `NOT_RUN`。

---

## 6. 冻结前必须先答的问题（留给主线）

1. **identity 的唯一来源**是什么？（operationId / 账本 binding digest / 其他）——禁缺值用 `toolCallId` 或会话号凑齐。
2. **attempt 所属业务域**：attempt 计数属账本、工具调用还是会话？跨进程/重启如何续编？
3. **phase 的产生边界**：`execute`/`execute_error`/`rejected` 由哪一层写（`NativeBodyObservation` 还是账本终态）？谁保证与 `status_code` 不矛盾？
4. **r3 的重试合同归属**：谁定义「失败后副作用是否已发生、能否安全重试」？合同未定前 r3 只按 3b 冻结。
5. **r4 子门形态**：采用 §1.4 注 2 的 (b)（同轮内独立断言，不改 oracle 空集合规则），还是 (a)（oracle 增声明为空模式）？
6. **transfer 运行时来源**：本工作树 upstream 就地重建，还是取 `D:/GitHub/closures/bank-result-consumer-1019/` 某批已发布制品（须写明 commit/批次）？两者都须新冻 release。
7. 属性名 `bank.operation.identity/attempt/phase` 作为版本化合同的最终词表确认（含版本号与生效范围）。
