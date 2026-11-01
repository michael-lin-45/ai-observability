# Jiuwen七仓最新同步与基线策略评估（1019）

状态：**只读 fetch 与源码核对，未切分支、未合并、未构建、未改工作区**。本件回答三个问题：七仓最新代码对可观测方案有没有帮助；为什么AI分析总在换分支/提交；现有分支能力不够时能不能小改上游。

## 1. 结论摘要

1. **七仓 fetch 完成，Java交付基线不需要换。** `origin/930` 仍是 `308d7bb`，没有被上游改写；Runtime `5839b98`、solution `7de1c14` 是我们自己的 `codex/p161-input-turns` 本地提交，不在上游分支上，fetch 不会“更新”它们。
2. **上游 develop 有两个值得借鉴的信号，但不能直接换基线。** Core Java `origin/develop` 已把 `OtelRail` 的 root span 从实例字段改为 `ctx.getExtra()`（修掉930线的并发串链缺陷），并且已有确认轨 `approve/reject/interrupt` API；但它是 0.1.17，和我们的 Runtime 0.1.3/solution 0.1.2 不是一套，直接换会重演 R-36 的 160 error。
3. **上线只认一张基线表。** Java高码现役编译基线固定为：Core `308d7bb`（原0.1.16）、Runtime `5839b98`、solution `7de1c14`、平台 `P161 9103b785`；结果保留/消费/Workflow是三个独立增量，不按用例切版本。AI分析里出现的其他提交，是“上游发布线、我们的P161本地提交、用例快照、实验坐标”四类，必须分开标注。
4. **上游可以小改，但不能改在 `upstream/` 里。** 正确做法是 adapter优先；必须改上游时，用独立fork/分支+最小patch+固定base commit+patch commit+manifest+回归，把它登记成“上游base+patch”的自定义基线；Workflow线明确要求未修改0.1.16，不能偷偷打patch。

## 2. 七仓 fetch 结果

| 仓 | 本地当前 | 远端最新 | 与锁定基线的关系 | 对可观测方案的影响 |
|---|---|---|---|---|
| agent-core-java | `dev-jiuwen` f9fc268 | `origin/develop` 9ea84299；`origin/930` 仍308d7bb | 锁定308d7bb在origin/930，未被改写；develop是0.1.17另一条线 | **有帮助但不能直接用**：develop的`OtelRail`已按请求存root span，修掉930并发串链；确认轨API齐全；另有回调实例本地化、结构化工具结果摘要、流式finish_reason修复 |
| agent-runtime-java | `dev-jiuwen` 2e8be0d | `origin/develop` 79ea437b；`origin/0.1.3` 84491bb | 锁定5839b98在本地`codex/p161-input-turns`，不在远端分支 | 有A2A中断helper继承、lease tracker泄漏、stream registry清理、超时分级/运行预算；**没有**business_result扩展 |
| agent-solution | `dev-jiuwen` ef72956 | `origin/main` 12735f553（v0.1.2） | 锁定7de1c14在本地`codex/p161-input-turns`，领先main 32个提交且分叉 | 上游main无新提交；P161输入轮/根冻结仍以7de1c14为准，不能换main |
| agent-core（Python） | `dev-stable` 8089b291 | `origin/dev-stable` 0362885b6；新tag v0.1.17.post1/v0.1.18.post1 | Python线独立，不与Java混 | 主要是bugfix/生命周期；一条`trajectory span结束回调去除deepcopy热路径`对Python可观测性能有帮助 |
| agent-runtime（Python） | `develop` bcc6b66 | `origin/develop` d82f88d | Python线独立 | 多为部署/Redis/session adapter TTL，不直接改可观测契约 |
| jiuwenswarm | `dev-stable` 78e1617 | `origin/dev-stable` dbecb6bb7 | Python/Swarm线独立 | **最有参考价值的一条**：`fix(telemetry): 解除遥测截断限制——SpanLimits上限/消息截断参数化/OTLP下本地jsonl fan-out`，对8192/4096截断问题有借鉴 |
| agent-studio | `develop` ba3826e | `origin/develop` ba3826e | 无更新 | 一期探针仍钉ba3826e，不受影响 |

补充：`agent-solution` 的 `origin/main` 是 v0.1.2 12735f553；`7de1c14` 是P161本地提交，和main分叉。`agent-runtime-java` 的 `5839b98` 同样是本地P161提交，远端`origin/0.1.3`是84491bb。**这两个“锁定版本”不是上游release，不能拿`git fetch`去更新。**

## 3. 对可观测方案的具体帮助

### 3.1 可直接借鉴：Core develop 的 root span 按请求存放

- 930线 `OtelRail` 用实例字段 `private TraceAgentSpan rootSpan` 存根span，同一rail实例并发请求会互相覆盖；R-51已把它列为显式挂账，并要求`OJ-JAVA-07`守门、禁止串行冒充通过。
- 远端 `origin/develop` 的 `OtelRail` 已改为把root span放进 `ctx.getExtra()`（`OTEL_ROOT_SPAN_KEY`），每个请求独立。
- **建议**：不换整条基线，但在我们Task 3的“独立源Span终结消费”增量里**一并移植这个按请求存放的最小修复**，或者明确保留“每请求新建rail”的规避并继续跑OJ-JAVA-07。前者更干净，后者要继续承担并发串链风险。无论哪种，都要在manifest里写清“上游base 0.1.16 + 本线补丁”，不能声称是未修改的0.1.16。

### 3.2 可借鉴：Core develop 的确认轨 API 形态

- `origin/develop` 的 `InterruptDecision` 是 `sealed interface`，`BaseInterruptRail` 有 `approve/reject/interrupt/resolveInterrupt`；930是抽象类+子类getter。两者都能支撑银行确认轨，但**形态不同，不能直接把develop的类塞进930**。
- 这说明我们的方向（真实确认决定可观察）与上游演进一致；但当前基线930已经有`RejectResult.getToolResult()`，够用。**不要为了“上游有了”而换0.1.17。**

### 3.3 可借鉴：A2A中断helper与stream清理

- Runtime Java develop 有 `fix: inherit core interruption helpers in A2A demo`（7f67281a）、A2A lease tracker泄漏修复、stream registry清理、超时分级/运行预算。
- 这些对SCT-06/A2A稳定性有参考价值，但**没有**我们需要的`openjiuwen.business_result`验签扩展、业务投影或根结算策略。换develop不会自动解决P0-2/P0-4，反而会丢掉P161的本地提交。

### 3.4 可借鉴：jiuwenswarm 解除遥测截断

- `jiuwenswarm` 的 `c408211929` 把 `SpanLimits` 上限、消息截断参数化，并支持OTLP下本地jsonl fan-out。这正好对应我们GRF-07“定义超过8192不能被SDK/Collector先截断”的痛点。
- 但它是Python/Swarm线，**不能直接用到Java Core**；可作为“上游同类问题怎么解”的参考，或在Python/Studio线单独评估升级。Java线仍要自己确认`OtelTracerConfig.maxAttrLength`和平台`graph.definition`归档路径。

### 3.5 没有帮助的部分

- 七仓最新代码里**没有**直接可用的“业务结果保留/业务取消/拒办分类/跨A2A受信投影”实现；这些仍是我们自己的消费增量。
- 上游develop的修复不能替代我们的合同勘误：`ConfirmationRail`仍是final、根接纳仍可能COMPLETED覆盖、叶子采集点仍没装配。

## 4. 上线到底用哪个版本编译

### 4.1 唯一Java高码编译基线

| 线 | 编译/上线基线 | 用途 | 不能混入 |
|---|---|---|---|
| Java高码现役（DeepAgent银行） | Core `308d7bb`（原0.1.16）；Runtime `5839b98`；solution `7de1c14`；平台 `P161 9103b785` | 现役银行Demo、94验收、P161输入轮 | 不混develop 0.1.17、不混f9fc268、不混其他用例快照 |
| Core结果保留实验线 | Core `0.1.17-obs-tool-result-1`（base 0.1.16） | 只保留进程内失败/取消证据 | 不加成功码/A2A/Span/可靠投影；不覆盖默认M2的0.1.16 |
| 五案消费实验线 | Core `0.1.17-obs-bank-consumer-1`（base结果保留线） | Span终结/A2A验签/根结算/1.1投影 | 不并入结果保留包；不与Workflow共用制品 |
| Workflow线 | 未修改Core `0.1.16` + Runtime `5839b98` + solution `7de1c14` | 原生图只读余额/理财 | 不带结果保留/消费补丁；不打Core patch |
| Python高码线 | 另行锁定（当前本地8089b291，最新0362885b6仅评估） | Python银行可观测 | 不与Java混编 |
| Studio低码线 | `develop@ba3826e` | 一期探针 | 不构建/不启动Studio前端 |
| 平台 | `P161 9103b785` / `dev-jiuwen` | 接收器/查询/UI | 主工作区86eb44c旧1.0不是接收能力基线 |

### 4.2 为什么AI分析总在提不同提交

不是“每个用例都要换版本”，而是四类版本被混在一句话里：

1. **上游发布线**：`origin/930`、`origin/0.1.3`、`origin/main`、Python `dev-stable`。用于回答“上游现在是什么”。
2. **我们的本地提交**：Runtime `5839b98`、solution `7de1c14`，在`codex/p161-input-turns`分支上，不在上游；用于P161输入轮/根冻结。
3. **用例快照**：CAR-11的升级候选`common@ae30d76b4`、EVT-05的多候选平台快照、Studio探针`ba3826e`、Python最新tip。用于产生证据，不是发布基线。
4. **实验坐标**：`0.1.17-obs-tool-result-1`、`0.1.17-obs-bank-consumer-1`。用于隔离我们的补丁，不冒充上游0.1.17。

**规则建议**：在00索引或计划里加一张“基线BOM”表，每行写`repo / release_base_commit / local_patch_commit / experimental_coordinate / used_by`；所有正式构建只允许解析release_base+已登记patch。用例快照必须写`purpose`和`snapshot_id`，并在报告里注明“本案使用快照X，不代表发布基线”。这样就不会出现“同一个产品，不同用例不同版本”的混乱。

## 5. 上游能不能小改

**可以，但不要改在 `upstream/` 里。** 本仓约定`demo/*/upstream/`只读、升级=整目录替换；就地改会破坏“上游可整体替换”的能力，也会让后续CAR-11差分失真。

建议按这个顺序：

1. **Adapter优先**：能在`demo/*/adapter/`或`adapters/`里包装/配置解决的，不改上游。当前P0-1的确认轨包装、P0-4的叶子采集点，都应该先在adapter层做。
2. **Fork+最小patch**：adapter确实做不到时，建独立fork/分支，固定base commit，只改必要文件；记录`base_commit + patch_commit + diff + tests`。制品用自定义坐标（如`0.1.17-obs-...`），manifest写“上游base+patch”，不能叫“未修改0.1.16”。
3. **Workflow线例外**：设计明确要求未修改0.1.16，不能打patch；缺能力就用adapter包装或另立实验线，不能偷偷改Core。
4. **银行UI例外**：`D:/GitHub/mobile-ai-bank-ui` 有用户未提交修改，不能就地改；用独立fork/副本或薄代理，保留原UI作基线。
5. **准入门槛**：patch必须小、可测试、可上游化；没有“去掉patch就红”的测试不合并；全量回归不过不签收。

**对当前P0的判断**：P0-1/P0-2/P0-4不是“上游缺能力”，而是我们自己的装配/根结算/采集点没设计好。改上游UI或框架不会自动解决它们；最快的路是把adapter包装、根接纳优先级、叶子采集矩阵补进合同，而不是等上游发版。

## 6. 建议的下一步

1. **Java基线不换**：继续用308d7bb/5839b98/7de1c14；develop 9ea84299只作参考，不作编译基线。
2. **把root span按请求存放的最小修复纳入Task 3**，或明确保留每请求新建rail的规避并跑OJ-JAVA-07；manifest写清base+patch。
3. **在00/计划加基线BOM表**，区分release_base、local_patch、experimental_coordinate、case_snapshot。
4. **jiuwenswarm的遥测截断修复**只在Python/Studio线评估，不混Java。
5. **上游小改走fork+patch**，不改`upstream/`；Workflow Core保持未修改0.1.16。
6. **当前P0仍按上轮评审先修合同/计划/测试**，不要用“换上游版本”绕过。

## 7. 证据

- fetch命令：对七仓执行`git fetch origin --prune --tags`，只更新远端引用，未切分支、未合并、未改工作区。
- 关键SHA：Core Java `origin/930=308d7bb`、`origin/develop=9ea84299`；Runtime Java `origin/0.1.3=84491bb`、`origin/develop=79ea437b`；solution `origin/main=12735f553`；Python Core `origin/dev-stable=0362885b6`；Python Runtime `origin/develop=d82f88d`；jiuwenswarm `origin/dev-stable=dbecb6bb7`；Studio `origin/develop=ba3826e`。
- 关键提交：`7f67281a`（Runtime A2A中断helper）、`c408211929`（Swarm遥测截断）、`338a0b271`（Python Core trajectory span性能）。
- 未运行Maven、未启动服务、未写库、未改ACL。
