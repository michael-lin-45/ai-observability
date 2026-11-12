# Jiuwen Java 可观测移植可行性与 DeepSeek 分界复核

> 1112 增量已补入[§8 最新调研与最终取舍](#research-sync-1112)；前文统计保留原采集时点，当前状态以主线总表为准。

日期：2026-11-12。范围：用户给出的两轮 DeepSeek 回答、上游与自建分界表、5 条 issue 草稿、任务总表及当前适配源码。没有启动服务、调用模型、改运行配置、发布 issue 或修改生产代码。本轮为源码／既有证据审查，新运行验证均为 **NOT_RUN**。

## 1. 决策结论

**Java Jiuwen 与 Spring AI/SAA 的原生可观测差距，不等于我方平台无法移植。已有适配和历史实跑证明部分能力可实现；但目前不能承诺“全部事实已齐、所有差距均可从 span 补齐、只差社区两条合同”。**

建议继续当前的进程内采集适配＋独立可靠事实通道＋共享平台消费路线。不要将其整体改为 span 派生，也不要把现有 WAITING_SOURCE 一律改成待社区实现。需要改变的是任务分流、来源准入和验证顺序，尚无证据要求推倒平台架构。

三种交付承诺必须分开：

| 承诺 | 当前判断 | 验收边界 |
|---|---|---|
| 我方适配版功能可用：指标、会话、Trace 四视图、日志 | 有可行基础，部分已有实跑；未完成全范围签收 | 同候选、同源、同轮的原件到页面；逐项核准入与来源，不能按功能名称一概打勾 |
| 使用未经我方修改的社区 SDK 即完整对等 | 尚不能成立 | Java 通用 AI Metrics、部分日志关联及契约存在缺口；我方 adapter 和私有 SDK 改动不能记作社区原生能力 |
| 全部执行事实、可靠终态、任意恢复／回放与原生计量等价 | 未证实，若缺真实生产接缝就会阻塞 | Trace 采样、丢失、异常终止、恢复身份、供应商缺字段、真实业务规则均须单独解决 |

**当前 33 条 WAITING_SOURCE/BLOCKED 中，没有哪一整条已被本轮证明为“只能等社区发版、我方不存在合规适配路径”。这不是证明没有上游缺口。** P05 原生 THINK/Replay、P06 独立 SDK 见证、P07 真实执行计量等仍有来源门；核实当前 SDK 无必要接缝且扩展不可达后，才将对应子项标为待 SDK 改动，并选择本地小补丁或等待上游。

逐项处置见[任务分流与止损清单](../../plans/Jiuwen-Java可观测移植-任务分流与止损清单-1112.md)。它增加处置标签，不替换原验收状态。

## 2. 本次核对的实际输入

- 工作树：`D:/GitHub/worktrees/mobile-ai-bank-demo-integration-1101`；开始核对时分支 `codex/jiuwen-mainline-1101`，HEAD `08be955cb62ef6032f5714f8ddccaabfe44419f4`。工作树已有大量并发改动，本轮不清理、不回退、不提交这些改动。
- Excel `Jiuwen-Java高码-任务总表.xlsx` 只读解包，`全量工作项` 的第 5～509 行共 505 条。状态列为 F，正式案状态另在 Q，不能混算。
- 505＝262 PASS＋145 待核实＋38 PARTIAL＋21 NOT_RUN＋19 WAITING_SOURCE＋14 BLOCKED＋5 FAIL＋1 SKIP。DeepSeek 所列主要数字正确，但口述遗漏了 5 FAIL 和 1 SKIP。
- 记录域为：221 工作项、94 正式案、180 历史问题、4 场景索引、6 专题索引。33 条缺源／阻塞＝25 条工作项＋8 条历史问题。既不是 33 个独立功能，也不是当前全部未完成项。
- 221 工作项中，147 PASS、32 PARTIAL、14 NOT_RUN、19 WAITING_SOURCE、6 BLOCKED、3 FAIL；74 条未闭工作项＝上述 25 条＋另外 49 条。分流计划同时覆盖另外 49 条和索引域；历史域的 143 条待核实不自动成为当前施工阻塞。
- Excel `使用说明!A3` 明确 Markdown 为来源、Excel 定期镜像。当前 Markdown 已有 `WF-GENAI-CORE-API-01`、W8 时间线及 D97 后续来源项，不能只据 Excel 33 条制定全部路线。
- 社区 Java 源码采用 `agent-core-java@4bc28f747af3f78c44b9b3162bfeac21e2bd69b2`；Python 对照 `d11a35662793fd047bf09c1060d2b00ecf72d20a`；Swarm 对照 dev-stable `a793d6cc1948ebda2e64b9c99e5088919c2dac86`、develop `b338268b1ca3e7cd83c95c783b2754af1fdcc44e`。这些社区 ref 的事实不自动适用于我方固定候选及内嵌依赖。
- DeepSeek 5 个 issue 与分界表保留原文。本轮的审核限制覆盖“可直接提交”的建议，不将草稿视为已向社区提交或获承诺。

## 3. DeepSeek 哪些判断正确，哪些不能采纳

| 观点 | 裁定 | 决策影响 |
|---|---|---|
| Java 原生能力较弱，所以移植不了 | 该推论确实不成立 | 可以继续适配；不等于全范围已可签收 |
| 进程内从未产生／输出的事实，外部不能补出 | 原则正确，但不是唯一约束 | 还要核事实的含义、身份、覆盖、采样、持久性、精度和使用权限 |
| Java Token、缓存 Token、成本、图节点“事实层全齐” | 过度概括 | 有条件写入属性的代码，不等于当前候选每次调用均携带它们 |
| 指标都能从 span 派生，四视图不依赖 MeterProvider | 前半不成立；后半在架构上成立 | 图形展示与 Metrics 管线分开；诊断派生不能冒充原始全量计量 |
| 只缺 Meter、OTel Logs、rewind/fork | 不成立 | 日志身份、业务边、恢复见证、发布兼容和实际接缝仍有缺口；状态回退也不能交给观测平台模拟 |
| 只有 R1/R6 必须上游，其余一律不阻塞 | 不成立 | 上游承诺与交付阻塞是两个轴。可固定版本自建映射；相反，缺执行事实可能真阻塞 |
| Studio 闭环、平台 ACL、企业聚合不能向上游提 | 对我方平台职责的判断部分正确，但“不能提”过强 | 我方平台自行交付；Studio/Swarm 自身产品能力仍可向各自维护仓提需求；尚无“上游明确不做”的证据 |
| 全部绕法无前置、立刻可做 | 不成立 | 至少先确认加载版本、接缝可用、唯一 owner、真实字段和采样／丢弃条件 |
| 不要 fork，javaagent 成本低一个量级 | 无成本数据，不采纳绝对结论 | 先公开扩展与包装；必要的小型 SDK 接缝补丁可隔离维护并上游化，不能由 agent 自动生成领域事实 |
| 阻塞大多是缺证据，不应全报社区 | 方向正确，逐项归类有错 | R07 是供应商来源，142-W 是协议传播，L-05 是历史安全风险；P07-LAT 不对应 Token 类型 issue |

### 3.1 Token 与成本：有字段承载，不保证有真实值

`OtelAgentHandler.java:869–890,903–930,1022–1033` 先解析 response 中的 Usage，再设置 Token。流式调用扫描尾部 chunk，未找到 Usage 返回空。缓存字段只在值为正时写；成本直接取已有 Usage／Map，**没有在 exporter 中计算价格，缺成本不填零**（`1050–1100`）。

因此可以说“Java 有 Usage／成本的可观测承载路径”，不能说“所有模型适配都提供了成本”“我方已有真实账单成本”，更不能凭 Spring AI 文档没有同名成本属性宣布领先。供应商未给出的字段若要估算，必须另有模型价格版本、币种、时间和估算标识。

### 3.2 运行图：定义图、调用树与实际业务边不同

`SemConv.java:209` 的完整键是 `openjiuwen.workflow.component.id`。`OtelWorkflowHandler.java:173–195` 从 metadata 取值，缺值可写空串；`279–282` 另外写 parent 与 source IDs。常量存在不是每个事件有值的证明。

DSL 拓扑＋已观测节点可构造“定义图上的已观测节点”视图。**不能仅凭节点先后或 parent_span_id 推导实际业务跳转边**。条件分支、并行、循环、重试、恢复必须有对应身份与边事实。缺边时可显示调用树／已观测 span 森林和缺失说明，不把所有可能的 DSL 边涂成已执行。这是视图能力边界，不是放弃动态链路。

### 3.3 派生指标可用，但有严格的来源前提

OTel spanmetrics 官方说明统计的是接收到的 span 数、错误和起止差值，默认并不是任意 Token 属性的聚合器。Token／成本等需要额外规则或我方 projector。head sampling 已丢的 span 不会到 Collector；tail sampling 前派生只能避免其后续丢弃，不能恢复之前已丢的事实。概率加权可产生估计，也不能恢复逐请求身份或证明出生队列完整。

此外还要处理：一个模型调用的多层 span、stream chunk、重试／重投、Reader 累计快照、SDK epoch、Counter reset、失败时缺 Usage、终态未 end、时间钟域。没有去重、覆盖和 owner，派生出来的数字可能很好看但含义错误。

**用途边界：** 有来源和覆盖标识的诊断统计可继续做；P07 原真实工具执行计数、原 GenAI 耗时和 `NativeMeterSource → reader/exporter → metric_fact → MetricQueryPort` 的既定准出不能静默换成 span 计数。若改口径，须形成单独获准的定义与用例，保留旧案缺口。

### 3.4 Collector Logs 不能修复不存在或已错误的日志

Collector 可采集已产生的结构化日志；不要求 AI SDK 自建 Logs 后端。但它不能恢复未写日志的事实，不能凭 session ID 准确反推每条日志的真实 trace ID，也不能从已截断／已脱敏内容恢复原文。两个 Core 的部分日志关联错误仍应向上游修复并在适配范围补正确上下文。

### 3.5 rewind/fork 不等于会话录像

观测平台负责历史轨迹与保留模式。执行引擎负责 checkpoint、恢复、状态回退／分叉的可用接缝和语义，应用负责外部副作用。不能由 UI 重放或重新投递数据伪造引擎 rewind，也不能用“这是平台职责”撤回 SDK 恢复契约需求。

## 4. 5 条 issue 的提交前审核

**五份草稿均不宜原文直接提交。不是全部结论都错，而是证据强度、影响范围或修复方案需要收紧。**

| 草稿 | 保留的事实 | 必须修正 | 建议处置／目标仓 |
|---|---|---|---|
| ISSUE-01 同名工具必串 span | `OtelSpanContext` 确有 name-keyed LIFO；回调可取得 ToolCall ID | 忽略了 ThreadLocal 和实际调度。`AbilityManager:583–608` 按 lane 在线程运行，`692–701` 每个调用内部包 BEFORE/body/AFTER；普通两 worker 并行不共用同一个栈。所列交错序列尚未证明在公开入口可达 | `agent-core-java`：先验证嵌套、回调线程切换、超时／取消与 name rewrite。可提关联契约询问／增强，未复现前不能标 P0 已证 Bug；FIFO 不是正确修复 |
| ISSUE-02 token Counter 是漏改／P07-LAT 根因 | 该旧指标名在 v1.37 约定为 Histogram；Counter 本身不保存单次分布 | 当前开发约定另有 Usage Counter 与单次分布 Histogram，须固定版本。TTFT 为 Histogram 不证明 Token Counter 是漏改；重复计量不是 Counter 独有。Token 分位数不等于耗时分位数，Swarm 不等于我方 Java owner | `jiuwenswarm`：改为语义版本与分布覆盖需求；不得据此挂起／关闭 Java P07-LAT；不建议未分 token.type 就将输入输出合计写作旧标准的记录方式 |
| ISSUE-03 5 标签必致 550 万序列／OOM | session/user 等可造成高基数，值得治理 | 同一 session 通常只对应一个 user/app，不能直接乘所有标签的域大小当实际序列数。应统计实际出现的联合组合。移动到 Resource 也不必然消除后端序列维度 | `jiuwenswarm`：保留默认标签、限额与压测诉求。优先在 SDK View 聚合前过滤；Collector 删标签还要验证累计量／分片合并，不能仅删键后把冲突流当正确聚合 |
| ISSUE-04 目录消失等于发布退化 | 两个固定 ref 的文件／能力形态不同可证 | 没有目录不等于整个 develop 无等价能力；尚未逐 release 验承诺和迁移说明，不能预先宣布违反发版合同 | `jiuwenswarm`：发布矩阵／迁移合同询问。列出确切 ref 和实际替代路径；不要声称所有 tag 退化或是 Java 交付的必等项 |
| ISSUE-05 默认值差异等于同时泄露／无 semconv 版本 | 两条采集路径的内容默认策略不同，值得统一说明；语言间默认值并非简单相反 | 配置类并存不证明同进程实际双启。需核启用选择与实际内容；旧 Python ref 应更新。版本可以在 instrumentation scope/schema URL/文档声明，不必强制根 span 自定义字段 | 两个 Core 分别提：语义版本与兼容、内容策略作为独立需求；日志 trace_id/session_id 混用另列已证问题，不能被这五条遗漏 |

`gen_ai.tool.id` 是模型工具调用标识，不自动等于跨重试／恢复的物理执行唯一键。以它替换 name 也需要明确 invocation、attempt、执行序号、缺 ID 行为、生命周期清理和跨线程传播。不能把原 P07 的执行唯一性合同缩成“有一个字符串 ID”。

## 5. 任务处置：社区原生化与我方交付分开

### 5.1 可以登记为“社区原生化待实现／待修”的能力

以下承接前一轮 OJ 编号，均为**本地拟提交，未发 issue、无上游时间承诺**。这个标签描述社区原版，不是对原任务状态的改签。

| 能力 | 目标仓 | 我方并行路径 | 是否必须全项目等它 |
|---|---|---|---|
| OJ-02：通用 Java AI Metrics 内建埋点、宿主装配诊断 | agent-core-java；装配协同 agent-solution | 真实模型／工具边界适配＋我方 Meter/Reader；已有代码先核装载与真实出数 | 否；适配版与社区原生版分开记 |
| OJ-03：部分日志 trace_id 取 session ID | agent-core-java；Python 对应仓另提 | 在可控宿主日志接缝保留真实 trace/span/session；Collector 仅采集已有正确字段 | 否；无法修正的路径不得宣称日志关联完整 |
| OJ-06/07：语义版本、内建指标与扩展合同 | 两 Core | 固定 commit＋我方版本映射与来源配置，不伪称上游承诺 | 否；升级前必须有兼容证据 |
| OJ-08：图执行供数及恢复后的执行关联合同 | 两 Core | 复用已存在 Workflow、checkpoint、真实回调；缺业务边则明确不完整 | 对缺事实的具体强承诺可能阻塞，不是全部四视图阻塞 |
| OJ-13/14：运行层可靠事件接缝及装配可复用 | agent-runtime-java、agent-solution；Core 提供必要 hook | 本地具名 Runtime/SDK 小补丁及可靠 outbox，沿已批准 D89/D97 合同 | 可以提前开发；需要源锁、ABI 和升级退出计划 |

Swarm 22 项的类型、标签和分支一致性仍可提给 Swarm，但它们不是当前 Java 银行 SDK/Runtime 的统一根因，不能把 Java 工作项挂到 Swarm 修复发布日期上。

### 5.2 先做哪些，先停哪些

1. **先核候选与最小接缝。** 使用当前总表的真实装载、ABI 和 owner 原件；若已证明 API 缺失／编译失败，停止相同假设的反复整栈测试，转 SDK/adapter 小单元。
2. **先闭已有进程内计量。** `GenAiModelMeter`、`NativeModelMeterObservation.actualProvider`、`WorkflowGenAiOwner`、工具执行观察已有代码；它们的存在不是已部署证明。按当前已批准模型最小批及原准出验证，不另起一个全新 span projector 替换它们。
3. **继续 D89/D97 的可靠事实。** SDK Root、会话终态、HTTP 完成、Trace end、资金成功分别取真源；不能因社区缺 Meter 就停掉可靠 outbox，也不能用 span status 把缺终态补成成功。
4. **暂停无前置的母项复跑。** P06 缺 spec/独立 ledger，不再用五轮 span 行数自证；P07 缺 owner/桶语义，不再只看 UI 有数；P05 缺原生 THINK/Replay 与五层同轮，不做“完整通过”复跑。
5. **保留供应商与业务缺源。** R07/R08、P08、历史 P13 不能通过框架改名、模型生成、模拟规则或另跑一窗替补原始来源。可另做清楚标注的示例，不能签原案。

## 6. 对方案与用例的影响

本轮不推翻 L0 双路径、`metric_fact`、H2 Demo 权威、`MetricQueryPort` 与 WAITING 口径。技术遥测、真实计量、可靠生命周期事实、供应商内容、业务真值仍分层。新增的是：

- 每项开工先记录“社区原生／我方进程内适配／span 派生／业务事实”的真实来源，不把组件所属仓当实际运行身份。
- 每项执行只有一个准入卡：候选、真实接缝、owner、必要原件、可失败判据、停止条件。缺前置先补相应接缝／证据，不先开整栈再临时找源。
- 对已有子门按同源影响分析复用；新测试只补采样、去重、图边、恢复计时和来源等价等实际风险，不重复证明文件存在。
- 补充用例见[来源准入与等价性补充用例](../../tests/observability/Jiuwen-Java可观测移植-来源准入与等价性补充用例-1112.md)。新用例均 NOT_RUN；不新增正式 94 分母，也不取消原 P05/P06/P07/P10 等门。

如果未来决定把“原生全量计量”改成“采样 Trace 估计统计”，或把“实际执行边”改成“定义图已观测节点”，那是产品／验收承诺变化，应单独裁决并同步设计与用例；**本轮没有作这种替换。**

## 7. 证据、命令与局限

### 本地证据

- [原 DeepSeek 分界表](../../plans/可观测能力上游与自建分界-1112.md)及[五个 issue 草稿目录](../../plans/upstream-issues/)：仅作为审核输入。
- [当前 Markdown 总表](../../plans/2026-10-05-遗留任务总表.md)、[当前执行方案](../../plans/Jiuwen-Java高码-主线并发执行方案-1110.md)；Excel 为其镜像快照。
- [P07 原 GenAI owner 核对](../../tests/observability/Jiuwen-Java高码-P07原GenAI-owner核对报告-1103.md)：旧冻结包的事实，不能用最新社区源码反向补签。
- [D54 实跑及 D54-T01 计时缺口](../../tests/observability/Jiuwen-Java高码-M1-D54同Root余额四信号实验报告-1107.md)：曾有真实模型 count4 和四信号限定证据；恢复前后同钟起点仍不足。本轮没有重新执行该窗口或重新验收全部历史原件。
- [P06 oracle 配套交接](../../plans/Jiuwen-Java高码-P06-EVT10-oracle配套交接-1107.md)：先验 spec 和独立执行账本不得由平台结果倒造。
- [D89/D97 已批准实施合同与后续限定结果](../../plans/Jiuwen-Java高码-M1-D89整Root可靠事实与出生队列成功率待决合同-1109.md)：不能只读其保留的历史 PROPOSED 段，忽略顶部已批准与后续交付。
- 源码：`demo/mobile-bank-jiuwen-java/adapter/business-result/src/main/java/com/bankdemo/jiuwen/result/meter/{GenAiModelMeter,NativeModelMeterObservation,NativeExecutionMeterRail,NativeMeterSource}.java`；`adapter/workflow-bank/.../WorkflowGenAiOwner.java`。工作树源码的存在只作实现层依据，实际装载必须另证。
- 本轮私有读取与计数记录：`tmp/test/obs-feasibility-review-1112/{workbook-read,current-task-context}.json`，保留原输入 SHA 和原行；不作为运行验收原件。

### 直接官方来源

- [Span Metrics Connector](https://github.com/open-telemetry/opentelemetry-collector-contrib/blob/main/connector/spanmetricsconnector/README.md)：R.E.D 基于收到的 span；不能由此推定 Token 自定义派生、事实完整或我方部署版本已包含最新功能。
- [OTel GenAI metrics v1.37](https://github.com/open-telemetry/semantic-conventions/blob/v1.37.0/docs/gen-ai/gen-ai-metrics.md)：旧 token.usage 的 Histogram 定义与版本迁移要求。
- [GenAI Token metrics 开发约定](https://github.com/open-telemetry/semantic-conventions-genai/blob/main/docs/gen-ai/gen-ai-token-metrics.md)：Usage Counter 与单次分布 Histogram 分开。开发约定不自动成为当前 SDK 的已采用合同。
- [OTel Metrics SDK：Views 与属性过滤](https://opentelemetry.io/docs/specs/otel/metrics/sdk/)、[Collector 变换](https://opentelemetry.io/docs/collector/transforming-telemetry/)：过滤、聚合、基数与 Collector 配置是不同问题。
- [Java 社区仓](https://gitcode.com/openJiuwen/agent-core-java)：实际 origin 为 GitCode，本轮由本地 Git 读取固定 commit。`core/src/main/java/com/openjiuwen/core/singleagent/AbilityManager.java`、同 commit 的 `agentteams/observability/{OtelSpanContext,ObservabilityRail}.java` 与 `extensions/tracerotel/{OtelAgentHandler,OtelWorkflowHandler,SemConv}.java`。定位以本报告完整 SHA 与路径为准，不以其他镜像 HEAD 代替。

执行：只读 XLSX ZIP/XML 解析与计数、`git show` 固定 commit 源码、定向 `git grep`、本地文件与官方文档读取。表格解析、固定源码读取退出 0；grep 无匹配退出 1 不解释成整个产品没有该能力。一次 Python stdout 编码与首次列定位已修正，最终按真实 F/Q 列统计；一次错误仓目录读取失败后改用实际 `openjiuwen-agent-core` 路径。标注脚本首次表格列数假设不符时退出 1 且未写入，纠正后 25 条标注退出 0。受影响文档的 `table_pipe_audit.py` 退出 0、真缺陷行 0；交付检查核原状态／原字段守恒、74 条分流无遗漏、18 条 NOT_RUN 与本地链接；Excel 原 SHA 未变，原镜像周期保留。未跑新构建、并发工具复现、实际导出或新 E2E，不改任何正式状态。

<a id="research-sync-1112"></a>
## 8. 1112 最新调研同步与最终取舍

票号 OBS-RESEARCH-SYNC-1112。用户要求把进一步核实的情况同步到本报告、分流清单和补充用例，并交主 Agent-1 更新任务总表与优先级。本节补充、收紧前文口径，不代表社区已接受需求、当前部署已升级或正式案已通过。

### 8.1 基线与证据层次

社区能力冻结到 **2026-11-11 23:59:59，UTC+8**，按分支第一父链复核，不纳入 11 月 12 日才合入的提交。以下是 Git 提交时间，不是远端推送时间。

| 主体／分支 | 固定 commit | 11 月 11 日提交时间（UTC+8） |
|---|---|---|
| Core Python develop | d11a35662793fd047bf09c1060d2b00ecf72d20a | 18:49:36 |
| Core Java develop | 4bc28f747af3f78c44b9b3162bfeac21e2bd69b2 | 17:20:06 |
| Studio studio-2.0-dev | 7210caa674658e37d354e8389337380a2fb667e8 | 21:56:22 |
| Swarm develop | b338268b1ca3e7cd83c95c783b2754af1fdcc44e | 21:50:14 |
| Swarm dev-stable | a793d6cc1948ebda2e64b9c99e5088919c2dac86 | 16:25:21 |

我方平台另按 11 月 12 日读取时的当前工作树核实现：codex/jiuwen-mainline-1101，读取时 HEAD 231bcc3，含并发未提交改动。这个 SHA 不冻结工作树全部字节，也不能补签旧银行候选。前文 Excel 数字、74 条分流和 94 正式案均保留原采集时点；当前状态以主 Agent-1 的 Markdown 总表为准。

### 8.2 能力维度与已纠正结论

| 项目 | 本次最终口径 | 对任务的影响 |
|---|---|---|
| Trace 采集与关联 | 提供调用记录、父子关系和上下文；导出、持久化、查询是不同环节 | 不把笼统埋点、Trace 和遥测导出重复计为独立缺口 |
| 路径还原供数 | SDK 提供节点执行、真实关系及循环／并行／重试事实，平台负责投影与绘图 | 无 Graph 也可依真实事件还原；parent span 和时间顺序不自动等于业务边 |
| 历史查询与执行恢复 | 历史 Trace 查询归存储／消费产品；checkpoint、恢复、分叉属于运行控制 | 不要求 SDK 自建查询平台或动态图界面；既有恢复门不撤销，但不作为可观测评分 |
| 原生与自定义指标 | 内置 AI Metrics、业务自定义接入、消息／Span Usage 分开评价 | Python 缺完整原生通用 Metrics；Java 3 个 offload Counter 不覆盖通用 AI 计量。Token 字段不证明标准指标已上报 |
| 自定义指标接入 | Python 业务／回调数据需接计量 SDK；Java 已用 Meter API，宿主仍需有效 Provider、Reader／Exporter 与出口 | 这些是接入工作，不等于不能扩展。正常宿主 Provider 模式不是 Bug；装配不自动产生所有领域指标 |
| Core 日志身份 | Python 缺省 trace_id 路径取 session ID；Java 部分 MDC trace_id 也取 session ID | 保留 **OJ-03／P0 issue**。有日志但关联可能错误；适配只取真实上下文，Collector 不猜 Trace |
| LangChain／LangGraph | callbacks、run_id／parent_run_id 及既有追踪集成提供运行关联 | 撤回因需配外部后端就给 Trace 关联降级的宽泛结论；Usage 回调统计不等于标准 Metrics 管线，不按产品定位强行等价评分 |
| Studio 统计／查询／展示 | SpanInfo、客户端声明和页面资源只证明所见实现；随仓 runtime 与文档已有 OTLP→Jaeger 路径 | 仅字段／接口层／模型层不能直接当功能缺口。字段不证明原生报表存在，未定位代码也不证明产品必缺；报表不凭字段评分，闭环按 OJ-09 核 |
| Swarm 日志 | develop 有文件／滚动日志，默认 Collector 仅配 traces；dev-stable 另有 OTel Logs | 撤回没有日志的暗示；应用日志、OTel Logs 出口及企业检索分开，不跨分支补分 |
| Swarm Trace 出口 | 已有 OTLP gRPC／HTTP、标准 OTLP JSON file exporter 与逐行补发工具 | 不提从零增加 OTLP 的重复需求；继续复用既有出口 |
| 内容治理 | 本轮不设独立内容脱敏评分，不要求框架内置银行专用脱敏引擎 | 不新增同义建设任务；既有采集权限、内容保护和安全合同保留 |

日志源码：Python openjiuwen/core/common/logging/base_impl.py:172–175；Java core/src/main/java/com/openjiuwen/core/common/logging/defaults/DefaultLogger.java:314。字段赋值错误有直接源码证据，本轮未在当前候选运行复现；普通同名工具并发错配仍按 §4 的可达性要求核实，不能合并成已证 Bug。

### 8.3 排除 ZIP；标准接口增强不是当前全局前置

同一 Swarm commit 的 TrajectoryPanel.tsx:1593–1636、trajectoryClient.ts:128–145 和 server/trajectory/host.py:371–378 已接通会话 ZIP 下载，撤回此前仅有查询接口、没有文件导出的表述。归档含 header、record、blob、sequence、usage 等外层结构，不是一个原样可投递的 OTLP 请求。**用户已明确忽略 ZIP**：不建设其解析器、不增加验证门、不设为平台接入依赖。

同一 commit 的 deploy/observability/README.md 已说明实时 OTLP、标准 OTLP JSON 文件与补发；agents/harness/observability_runtime.py 提供 exporter 配置。因此新增 **OJ-17／P1：标准历史轨迹回取／补发与字段契约**，主仓 jiuwenswarm、必要时 Core 协同，复用既有通道。OJ-01～16 保留，现 **17 条需求：8 条 P0、9 条 P1**。OJ-17 不是原 R17，也不是自动增加正式分母的新工作项。

OJ-17 验收方向：指定历史 Session／Trace 可受权回取或向配置的接收端补发标准 OTLP JSON／Protobuf，保留原始 ID、时戳、状态及必要扩展属性；明确内容引用映射、版本、分页、重试／去重和不完整标识。先复用 file exporter／上传工具；标准传输不消除业务语义映射，也不补出未采集的边或流帧。

我方当前源码中 OtlpV1Receiver、OTLPReceiverController、NormalizedOtlpIngest 有 OTLP HTTP JSON／Protobuf 摄入；schema.sql、SpanRepository、TraceQueryController、TraceExplorerPage 已有 Span 存储及历史列表／详情查询。单 Trace 展示是查询粒度，不等于没有历史查询。未见 Swarm ZIP 专用导入器；指标字典 XLSX 解包和 HTTP gzip 解压不算轨迹归档导入。本轮未执行 ZIP、OTLP 新实包或产品 E2E。

### 8.4 交主 Agent-1 的调表原则

1. 保留用户既定 **Java 高码→Python 高码→Swarm→Studio** 顺序。当前 Java 的真实模型／工具计量、日志身份、路径供数及入库查询与授权消费优先；银行仅作必要验证载体。
2. OJ-03 登记社区待修问题，本地合法接缝可先修上下文。OJ-01／02／07 原生指标与扩展增强不等于当前所有指标等待社区，仍沿原唯一 owner 路线验证真实出数。
3. Trace 关联、路径供数和历史查询分责；无 Graph 不直接挂起路径，缺业务边不以定义图或父子关系补造。
4. OJ-09／Studio、OJ-17／Swarm 留在后续产品阶段，不成为当前 Java 全局前置。已有 OTLP、查询和日志不再立从零建设项；只补实际接缝、集成与证明。
5. WAITING_SOURCE／BLOCKED、正式状态和运行票原样保留。缺先验 spec、独立 ledger、owner 或同轮钟域时只补源／接缝，不能凭矩阵或 span 派生改签。

### 8.5 本次同步范围

仅更新三份文档并交主 Agent-1 接收；不修改共享总表／Excel、主计划、生产代码、配置或端口，不发社区 issue，不启动服务／模型。新增 OBS-MIG-19～25，细化 10／14／18，现 **25 条，全部 NOT_RUN**；不改正式 94 分母。固定 git show、定向检索和当前平台源码只作静态证据，不写运行 PASS。文档自检记录存于 tmp/test/obs-doc-sync-1112/。
