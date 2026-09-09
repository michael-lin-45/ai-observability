# 0830V10 可观测体系全量整改设计规格

文档版本：v1.2（最终验收版）
首次编制：2026-08-30
本次修订：2026-09-03
状态：本地整改完成；最终验收**条件通过**
执行位置：当前 `dev-obs` 工作区；联调客户端 `D:\GitHub\mobile-ai-bank-ui`
原始基线提交：`cc752c7`
本次盘点提交：`4ad32b3`
关闭提交：`4b8bb5f`

> 本文是需求、架构、工程合同和验收基线。文件级 RED→GREEN 步骤见配套实施计划；独立复测方法见 0830V10 测试说明书和测试用例。旧的 0826 测试资产继续作为历史 Trace/DEMO 回归资料，其中 84/78 项目录、5 秒刷新和自动模拟值兜底等预期已被本文取代。

## 1. 目标

以 `docs/specs/AI_Agent可观测指标体系_整合_0830V10.xlsx` 为业务口径基线，修复指标字典、运行时目录、采集、存储、查询、前端展示和安全边界之间的不一致，同时处理当前已复现的非指标缺陷及整改中发现的新问题。

完成后必须满足以下结果：

- 95 项指标由同一份版本化目录驱动 Agent、观测后端和前端，不再保留 84/78 项硬编码。
- “指标实时监控”能查询全部当前可展示指标，并区分目录状态、接入状态、数据健康和业务阈值状态。
- 已有数据的指标按字典口径计算；没有权威数据源的指标明确显示结构化等待状态，不生成伪造数值。
- 模型凭据、异常日志和 OTLP attributes 的三项已复现安全缺陷关闭并有行为回归测试。
- 既有 OTel、Outbox/Kafka、Session Replay 和 Trace 能力保持兼容，不做推倒式重建。
- 根模块、观测后端、前端、Prometheus 配置、API、浏览器页面和修订工作簿均有可重复的验收证据。

## 2. 当前基线与根因

原始基线提交 `cc752c7` 虽然声明完成“0830V10 指标埋点落地”，运行时仍加载 `2026-08-25.1` 的 84 项目录。监控页仅查询 `REALTIME_MAP` 中的少数 ID，并固定使用 6 小时查询范围；`AVAILABLE` 但无值的卡片被归入绿色状态，接口整体失败时的模拟值还会参与页面状态计算。后续章节的“整改进度”记录了这些基线问题当前已修、重开或待复测的状态。

原始基线的三项安全缺陷均已由定向测试复现：配置含非空模型凭据 fallback；日志过滤器没有检查 ThrowableProxy 消息和原因链；OTLP 日志 attributes 手工拼接 JSON 且没有长度上限。截至 `4ad32b3`，仓库内实现和定向回归已经完成；外部凭据轮换、历史受控日志清理以及当前本地凭据的提交前检查仍是运维/交付动作。

## 3. 方案选择

采用“合同驱动的增量整改”：先关闭安全缺陷，再将 V10 目录变为单一事实源，在现有 governed query、Prometheus→SQL fallback 和持久化事件平面上补齐数据状态与缺失实现，最后修正前端和非指标问题。

不采用以下方案：

- 重建整套可观测系统：会扩大回归面并威胁已可用的 Trace、Outbox/Kafka 和 Session Replay。
- 只修页面或填充演示值：会把数据源缺失伪装成正常，无法证明指标正确性。
- 将业务、安全和评测事件全部塞进 OTel Metrics：这些事实需要可审计、可重放的持久化事件语义，不能依赖采样遥测。

## 4. 总体架构

### 4.1 单一目录合同

原始 `0830V10.xlsx` 保持只读。修订工作簿以独立文件输出，记录经审核确认的 D7 视图同步、评估规范和阈值表述修正。按用户补充的数据血缘，目录生成器先以 D1-D7 的 95 个唯一指标行作为定义来源，再与公式汇总的「指标字典」ID 集合和「指标主数据」元数据对账；GOV 16 行保留工作簿现有静态例外并做专门一致性校验。生成的 YAML 写入源文件名、SHA-256、目录版本和语义映射版本。

Agent 与观测后端可以保留各自的语言内加载器，但必须消费同一份 YAML、校验同一 schema，并由跨模块合同测试验证字段和值完全一致。前端只消费后端目录接口，不维护第二份指标清单。

每个目录条目至少提供：

- 稳定 `metricId`、`canonicalMetricId`、名称、D1-D7 维度和二级维度；
- 语义类型、仪表类型、单位、聚合方式、分子、分母和允许标签；
- 目录实现状态、实现优先级、业务优先级；
- 数据平面、数据源、采集方式、责任域和安全级别；
- 安全指标分类与视图层级；
- 目标/阈值、阈值证据状态、新鲜度要求和语义映射版本。

旧 ID 通过 `canonicalMetricId`/alias 兼容历史数据。不得重新编号已有指标，也不得让 alias 产生第二份物理时间序列。

### 4.2 数据平面

保留三类数据平面，并禁止相互冒充：

1. 技术遥测平面：OTel/OTLP/Prometheus/SQL 聚合，承载 Trace、运行性能和可直接观测的计数、时延、分布。
2. 持久化事件平面：Outbox/Kafka/数据库，承载会话回放、业务曝光/点击/提交/办结、安全拦截和审计事件。
3. 评测与外部平面：离线评测、人工复核、业务系统和安全平台适配器，承载质量、合规与外部结果。

实时采集必须带显式稳定指标身份，或者能由唯一的 canonical name 与 fixed tags 无歧义解析。重复标签、仪表类型冲突和高基数/敏感标签在入口拒绝。派生指标只在目录声明的分子、分母和窗口均可用时计算；分母为零或源不完整时返回无数据状态，不输出 0% 或 100%。

### 4.3 查询与状态合同

沿用现有 governed query 和 Prometheus→SQL fallback，新增批量查询能力，避免浏览器对 95 项发起无界并发请求。请求携带指标 ID、起止时间、步长和受目录约束的标签；响应按指标 ID 返回点列、当前值、来源、源更新时间、新鲜度和状态。

目录状态与数据状态是两个独立轴：

- 目录状态描述实现承诺：`AVAILABLE`、`PROXY`、`ALIAS`、`WAITING_SOURCE`、`WAITING_EVALUATION`、`WAITING_EXTERNAL`。
- 数据状态描述本次查询事实：`FRESH`、`NO_DATA`、`STALE`、`WAITING_SOURCE`、`WAITING_EVALUATION`、`WAITING_EXTERNAL`、`UNAVAILABLE`、`NOT_IMPLEMENTED`。沿用现有 `FRESH` 名称，避免把目录状态 `AVAILABLE` 与本次查询有新鲜数据混为一谈。
- 阈值状态只在有有效当前值和有证据的阈值时计算：`OK`、`WARN`、`RISK`；其他情况不进入健康计数。

Prometheus 不可用时可以回退 SQL，但响应必须保留 `sql-fallback` 来源。两个数据源都无值时返回原始等待/不可用语义，不能因 fallback 失败而变成绿色健康。

### 4.4 前端监控页

页面按后端目录动态渲染，默认展示目录定义的生产视图层级；低优先级和诊断/派生项保留可筛选入口。时间选择器的 1h、6h、24h 必须真实驱动 `from/to`，切换后重新查询当前可见指标。

页面展示四组互不混淆的统计：

- 已有新鲜数据；
- 无数据或数据陈旧；
- 查询源不可用；
- 待评测、待外部输入或尚未实现。

“正常/预警/异常”只统计可计算阈值状态。`AVAILABLE` 但无值显示“暂无数据”或“待接入”，不得使用绿色健康条。模拟数据若保留，只能作为显式演示模式，不参与任何真实统计，也不能在接口故障时自动替换真实页面状态。

单位、精度、方向和目标来自目录，不再依赖 `REALTIME_MAP` 作为业务口径。旧 realtime VO 仅作为兼容快照，不能覆盖 governed query 返回的更权威状态。

### 4.5 事件与埋点闭环

HTTP JSON 与 SSE 必须产生对称的请求开始、首响应、结束、失败/取消事件。RUN-001 客户端端到端时延以浏览器发起到最终完成为准；服务端时延和模型首 token 保持独立指标。

业务漏斗必须由实际页面和服务调用产生曝光、点击、提交、成功/失败和办结事件，并通过幂等键进入 Outbox。`D:\GitHub\mobile-ai-bank-ui` 是本次可用的 mobile 模拟客户端，用于产生真实客户端请求、SSE 消费、端到端时延、页面访问和点击证据；它不能证明真实银行核心系统办结，相关结果仍保持等待外部业务源。该客户端当前存在用户未提交改动，整改必须在其上增量兼容，不覆盖或回退。安全事件必须记录策略域、规则 ID、动作、复核结果和处置状态，但不得记录原始敏感提示词、回复或客户身份。离线评测与生产拦截事件保留各自分母，不互相派生。

### 4.6 安全整改

- 删除所有模型 API key 的非空默认值；本地、测试和部署通过环境变量或显式测试配置注入。配置合同测试只报告变量名和位置，不回显值。
- 日志过滤器递归检查 ThrowableProxy 的消息和原因链。由于过滤器无法安全重写异常代理，发现内容型/敏感负载时拒绝整条事件；安全的异常类型与非内容消息继续保留以支持排障。
- OTLP attributes 使用 JSON 序列化器构造受控对象，并在持久化前执行确定性、UTF-8 安全的长度限制。截断结果必须仍是合法 JSON，并带 `attributes_truncated=true` 之类的非敏感标志。
- 所有新增指标标签和事件字段继续经过现有分类与高基数限制；原始 prompt、response、graph state、账号、卡号和凭据禁止进入遥测属性。

已进入历史或外部日志的凭据无法靠代码清除。代码修复完成后，交付清单必须明确要求在对应模型提供方完成轮换/吊销，并清理受控日志副本。

## 5. 兼容与迁移

- 不删除现有 API；`/metrics/realtime`、单项 `/metrics/query` 和旧目录字段继续可用。
- 新增批量查询端点和目录字段，旧前端消费者忽略新增字段时仍可工作。
- 历史 84 项数据通过 canonical/alias 解析到 V10 ID；无法无歧义映射的数据保留原记录并标记不可归属，不静默改写。
- 现有 Redis 是热层而非权威存储；fallback 只影响读取路径，不改变事实来源。
- 数据库 schema 变更使用幂等迁移，修复 H2 索引/初始化问题时兼容已有本地数据。

## 6. 错误处理与可运维性

批量查询按指标返回局部失败，单项失败不导致整页进入模拟模式。后端日志只记录安全的错误类型、指标 ID 和来源，不记录查询值、凭据或原始内容。缓存键包含目录版本、指标 ID、窗口和受控标签；目录升级后旧缓存自然失效。

采集、查询和物化链路暴露自身的健康与延迟，但这些平台健康信号不得被当成业务指标值。页面提供重试、来源和更新时间，使“没上报”“已陈旧”“数据源故障”“待外部系统”可区分。

## 7. 非指标缺陷处理

本次范围包含基线已知的根模块/后端失败测试、H2 schema 或索引问题、前端 Vite 配置弃用告警和测试环境 canvas 告警。整改过程中发现的新问题只有在满足以下任一条件时纳入：影响安全、数据正确性、既有核心流程、构建/测试或本次验收。与目标无关的美化和大规模重构不纳入。

脆弱的源码字符串计数测试改为行为测试；不得为了让旧测试通过而复制无意义代码或降低安全门槛。

## 8. 测试与验收

每个行为修复执行 RED→GREEN：先用最小失败测试证明缺陷，再写最小实现，再运行局部和相关回归测试。

最低验收集合：

- 根模块：配置安全、日志脱敏、目录加载、指标记录、JSON/SSE 与业务事件测试；完整 `mvn test`。
- 观测后端：OTLP ingest、目录合同、批量查询、Prometheus/SQL fallback、派生公式、状态/新鲜度、数据库迁移；完整 `mvn test`。
- 前端：95 项目录、时间窗、批量查询、状态计数、模拟隔离、详情弹窗、键盘可访问性；完整单测与生产构建。
- 配置与集成：Prometheus/Collector 配置校验、关键 API 冒烟和端到端事件落库。
- Mobile 客户端：在保留现有未提交改动的前提下完成 TypeScript/build 验证，真实调用后台 JSON/SSE，校验客户端首响/终态、会话、页面访问和点击事件的幂等落库。
- 浏览器：同时启动 mobile 客户端与可观测平台，检查真实业务交互到指标页的闭环，以及指标页所有维度、范围切换、空态/异常/等待态、详情、控制台和横向溢出。
- 工作簿：结构、公式、D7 视图和修订说明程序化校验，并进行渲染/Excel 视觉检查。

通过标准不是“测试数变绿”本身，而是关键页面、API、存储记录和目录口径相互一致。最终证据矩阵逐项列出指标 ID、实现路径、数据源、状态、测试和仍需外部系统完成的动作。

## 9. 交付物

- 本设计规格和后续实施计划；
- 不覆盖原件的 0830V10 修订工作簿；
- 95 项版本化运行时目录及生成/合同校验；
- 安全、采集、存储、查询、前端与事件实现；
- 自动化测试、验证脚本和浏览器截图；
- 最终整改报告，包括已关闭问题、新发现并解决的问题、外部凭据轮换事项和仍受外部数据源约束的指标。

## 10. 执行顺序

执行顺序固定为：P0 安全 → 工作簿与 95 项目录 → 查询/派生数据面 → 监控页 → SSE/业务事件 → 非指标缺陷 → 全量与浏览器验收。任何阶段发现安全或数据错误时先修复并回归，再进入下一阶段；外部数据源不可用不阻塞本地合同落地，但必须保留诚实等待状态。

## 11. 文档权威性、完成定义与配套资产

### 11.1 适用对象

开发人员应通过本文理解整改目标、组件边界、数据合同、修改方法和验收门槛。测试人员即使没有参与开发，也应能结合配套测试文档独立搭建环境、准备数据、执行用例并输出报告。

本文不重复实施计划中的每个 2–5 分钟编码步骤。四类文档的职责如下：

| 文档 | 职责 | 不应包含 |
|---|---|---|
| 本设计规格 | 需求、架构、接口/状态合同、工作包、验收与进度 | 临时排障输出、密钥、逐行代码补丁 |
| `docs/plans/2026-08-30-observability-v10-full-remediation.md` | 文件责任、RED→GREEN 步骤、命令、提交边界 | 虚构的测试结果 |
| `docs/tests/observability/AI业务可观测0830V10全量整改测试说明书-v1.0-0902.md` | 环境、数据、策略、执行顺序、判定和报告方法 | 把“目标自动化”写成“已通过” |
| `docs/tests/observability/AI业务可观测0830V10全量整改测试用例-v1.0-0902.md` | 逐项前置、输入、步骤、预期、证据 | 模糊的“测试正常” |
| `docs/tests/observability/AI业务可观测0830V10全量整改阶段测试报告-20260902.md` | 当前实际结果、限制、缺陷和证据 | 未执行项目的通过结论 |

### 11.2 开发完成与最终验收分开判定

“代码已实现”只表示实现和自动化合同存在；“最终验收通过”还必须满足：

1. 当前工作树完整测试为零失败，不能只引用新增 RED 前的绿色报告。
2. 95 项目录生成结果与整改工作簿哈希一致。
3. Prometheus、SQL、事件投影和 UI 使用同一指标语义，不重复、不伪造。
4. mobile 真实调用 Agent 的 JSON/SSE 链路可用，客户端事件落库并在查询中可见。
5. 观测 UI 与 mobile UI 完成真实浏览器交互、可访问性、控制台和布局验收。
6. 对外部评测、核心业务和安全平台的缺失明确列为外部待接入。
7. 阶段报告中的 FAIL、BLOCKED 和 NOT_RUN 全部关闭，或由责任人书面接受。

## 12. 工作簿、目录与 D7 工程合同

### 12.1 工作簿优先级

指标定义和争议裁决按以下优先级执行：

1. D1-D7 是 95 项指标的原始定义页，是 ID、名称、口径、数据平面和实施语义的第一来源。
2. “指标字典”主要通过公式投影 D1-D7，是汇总视图；必须与 D1-D7 的 ID 集合一致，但不能在公式缓存异常时反向覆盖原始定义。
3. “指标主数据”补充仪表、单位、标签、桶和语义映射。GOV 16 项在该页缺失是工作簿现有静态例外，生成器必须显式校验并从 D7/字典补足。
4. “评估规范”“变更说明”等页提供治理说明，不产生运行时测量值。

### 12.2 原件、整改件与校验值

| 文件 | 用途 | SHA-256 |
|---|---|---|
| `docs/specs/AI_Agent可观测指标体系_整合_0830V10.xlsx` | 只读原始基线，不覆盖 | `D945C940CDE40BDF136C8F8CB3B3199F3EF7A95BFDDBE02736A21612C624E969` |
| `docs/specs/AI_Agent可观测指标体系_整合_0830V10_整改版.xlsx` | 目录生成和验收输入 | `C9A24B6AC6A722B11E6C086D973E52BD27C85ABDF86E99D98E227581B88C4CA8` |

整改件保留 2933 个公式。自动校验必须检查：公式数量、缓存公式错误、`#REF!`、未加引号的中文跨页引用、D1-D7 的 95 个唯一 ID、D7 16 项结构以及原件哈希不变。

### 12.3 运行时目录字段

每项至少包含：

- 身份：`metricId`、`canonicalMetricId`、`displayName`、`canonicalName`、legacy canonical names；
- 分类：D1-D7 `dimension`、`dimensionName`、`subDimension`、`sourceSheet`；
- 计算：`semanticType`、`instrument`、`unit`、`displayUnit`、`aggregation`、`numerator`、`denominator`；
- 采集：`dataPlane`、`dataSource`、`collection`、`allowedTags`、`fixedTags`、桶和百分位；
- 治理：实施状态、实施/业务优先级、安全级别、责任域、证据模式、新鲜度；
- 阈值：`targetStatus`、结构化比较符、warning/risk、方向；
- 派生：源 ID、公式和最小样本；
- D7：安全分类、治理层级和展示层级。

YAML 是生成物，不能手工改完后绕过工作簿和生成器。Agent 与 backend 可保留各自 loader，但合同测试必须验证 95 个 ID、canonical ID、单位、状态、层级和源 SHA 一致。

### 12.4 五个独立状态轴

| 轴 | 允许值 | 解释 |
|---|---|---|
| 目录实施状态 | AVAILABLE、PROXY、ALIAS、WAITING_SOURCE、WAITING_EVALUATION、WAITING_EXTERNAL | 是否承诺存在可查询实现 |
| 查询数据状态 | FRESH、NO_DATA、STALE、WAITING_SOURCE、WAITING_EVALUATION、WAITING_EXTERNAL、NOT_IMPLEMENTED、UNAVAILABLE | 本次窗口查询事实 |
| 阈值状态 | OK、WARN、RISK、UNKNOWN | 值相对有证据阈值的结论 |
| 目标证据状态 | ACTIVE、WAITING_SOURCE、DIRECTIONAL、UNSET | 阈值本身是否可执行 |
| 展示状态 | 正常、预警、异常、数据新鲜、暂无数据、陈旧、等待、不可用 | UI 文案和颜色 |

目录 AVAILABLE 不代表当前窗口有数据；查询 FRESH 也不代表阈值 OK。只有“FRESH + 有有限数值 + ACTIVE 阈值 + OK/WARN/RISK”才进入健康统计。

整改前 checked-in 目录分布为 AVAILABLE 61、PROXY 1、WAITING_EVALUATION 22、WAITING_EXTERNAL 11（生成器对未登记 ID 默认 AVAILABLE 所致）。RUN-024/REL-006 与 BUS-002/003 四项先被证实必须降级：前两项改为 `WAITING_SOURCE`，后两项因依赖尚不存在的外部客服/交易 adapter 改为 `WAITING_EXTERNAL`。

2026-09-02 已完成 12.6 的 95 行实现证据审计并重新生成目录。**最终冻结分布为 AVAILABLE 22、PROXY 0、WAITING_SOURCE 36、WAITING_EVALUATION 23、WAITING_EXTERNAL 14，合计 95**。相比四项修正后的阶段性候选（57/1/2/22/13），另有 35 项"伪 AVAILABLE/PROXY"被降级：包括仅有 collection 描述或 DTO 的外部依赖项、缺少真实分母或生产者的派生项（如 QLT-004 代理口径降级为 WAITING_EVALUATION、BUS-019 缺独立分母降级为 WAITING_SOURCE）。该分布由 `tools/observability/metric-implementation-evidence.tsv` 逐 ID 驱动，`MetricImplementationEvidenceContractTest` 与生成器双重校验，任何状态变更必须先修订证据清单。

### 12.5 D7 分类与展示

D7 保留 16 个稳定 ID，不通过删行或重编号实现精简：

| 轴 | 分布 | 作用 |
|---|---:|---|
| 安全分类 | 通用安全围栏 11、共享安全治理 3、业务合规判定器 1、运行时授权控制 1 | 区分发现和执行责任 |
| 治理层级 | core 10、diag 5、derived 1 | 区分核心、诊断和派生 |
| 展示层级 | top KPI 8、risk child 3、governance drawer 4、derived hidden 1 | 控制页面信息密度 |

安全围栏负责黄赌毒、提示注入、敏感信息和通用银行安全策略。业务智能体负责产品/流程语义，例如不得承诺“保本、必赚钱”；它可产生合规发现，但不能自行批准高权限动作。运行时授权必须由独立控制面执行。

GOV-004 是离线评测漏放率，GOV-013/GOV-014 是生产实时攻击/有害内容事件。三者主题相关但分母和数据平面不同；可以在 UI 同主题呈现，但不可互算或共用阈值。

### 12.6 AVAILABLE 实现证据覆盖门禁

生成器当前对未进入少量人工 registry 的指标默认返回 `AVAILABLE`。因此“YAML 能加载、查询返回 NO_DATA”不能证明指标已接入。最终目录冻结前，95 行证据矩阵必须对每个 `AVAILABLE` 或 `PROXY` 指标给出以下至少一种可执行链路：

1. 直接埋点：实际调用点、受治理 recorder、基础仪表名、允许标签和单元测试；
2. 标准遥测映射：OTel/Micrometer 原始字段到 metric ID 的确定映射、单位转换和 fixture；
3. 业务事件投影：事件生产端、schema/幂等键、projector、事实存储和查询测试；
4. Prometheus 规则：每个基础序列的真实生产者、分子/分母与字典一致、rule test；
5. SQL/外部 adapter：实际实现类、外部字段合同、时间/去重/归因规则和 adapter test；
6. 派生：所有源 ID 均具备上述证据，公式、零分母、最小样本和状态传播受测。

只有 collection 字符串、DTO、测试手工注入点或前端卡片，不算生产链路。证据不足时必须按责任域改为 `WAITING_SOURCE`、`WAITING_EVALUATION` 或 `WAITING_EXTERNAL`；不得为了减少“待接入”数量，把 `NO_DATA`、点击意图或近似序列包装成 AVAILABLE。

BUS-002/003 是本门禁已确认的反例：两者声明 `ExternalBusinessEventAdapter` 和客服/交易/故障系统回传，但仓库中没有该 adapter。BUS-003 现有规则还以 intent-recognized 充当“具备自助解决资格的有效会话”分母，并引用无运行时生产者的 fallback/chitchat 基础计数器，必须移除。客户端 `mbank_human_click` 即使接线，也只证明点击意图，不能证明有效客服接入或合格转兜底会话。

## 13. 采集、存储与查询的详细合同

### 13.1 Agent 轮次生命周期

`TurnLifecycleMetrics` 包装 JSON 与 SSE 共用的 `Flux<StreamChunk>`。每次订阅：

| 指标 | 触发点 | 约束 |
|---|---|---|
| RUN-017 活跃轮次 | 订阅 +1，终止 -1 | complete/error/cancel 均执行，不能小于 0 |
| RUN-003 首个用户可见响应 | 首个带内容的 CHUNK/COMPLETE/INTERRUPTED/DISAMBIGUATION/ERROR | THINK/REROUTE 不算；每轮一次 |
| RUN-002 服务端轮次耗时 | 订阅到终止 | result=completed/error/cancelled |
| RUN-025 文本交互耗时 | 客户端终态时延事件（`mbank_turn_client_timing`，modality=text） | 必须用客户端边界，绝不复用服务端 RUN-002；不能替代 RUN-001 |

RUN-001 必须由 mobile 在 fetch 前开始、终态 UI paint 后结束。Agent 不能用 controller 阻塞耗时、模型首 token 或服务端 COMPLETE 冒充客户端 E2E。

### 13.2 LLM 与技术遥测

`ObsChatModel` 记录受目录约束的调用、Token、时延和异常类别，业务标签只在非空时附加。默认不记录 prompt/completion；`getDefaultOptions()` 保留底层模型的 provider-specific options。

技术指标经 Micrometer 产生 `ai.metric.id/kind` 受控标签，Collector 归一化后进入 Prometheus/OTLP。Prometheus Timer 秒值统一转成目录毫秒；比例在 backend 保持 0–1，前端依据 `displayUnit=%` 乘 100。

采集入口拒绝：未声明指标/仪表、非 allowed tags、敏感/高基数字段、alias 生成第二物理序列，以及 WAITING_SOURCE/WAITING_EVALUATION/WAITING_EXTERNAL 的实时冒充值。

### 13.3 Mobile 业务事件

入口为 `POST /api/v1/business-events`。当前受控事件和可证明事实：

| event_type | 必填字段 | 可直接证明的事实 |
|---|---|---|
| `mbank_page_view` | `page` | 页面浏览；投影 USG-002 |
| `mbank_session_start` | `session_id` | 会话开始；不自动等同 UV/留存 |
| `mbank_online_heartbeat` | `session_id` | 一个心跳；活跃仍需窗口聚合 |
| `mbank_question_submit` | `session_id` | 主动提问；投影 USG-003 |
| `mbank_card_click` | `card_type` | 卡片点击；投影 BUS-007 |
| `mbank_human_click` | `source` | 转人工入口点击；不等同接通/有效转接 |
| `mbank_turn_client_timing` | `duration_ms` 0..3600000、`result` | 客户端终态时延；投影 RUN-001 |

事件可带 event/session/trace/user ID、agent、source、channel、page、app version、endpoint 和 ts，但禁止问题正文、回答正文和客户敏感标识。

mobile SDK 为每个逻辑事件生成稳定 event ID，对同一请求最多重试一次且复用该 ID。数据库以 event ID 唯一约束抵抗并发重复；重复不得再次投影。埋点失败不阻断产品动作，但通过只含计数和状态的 diagnostics 暴露。

当前 mobile 尚无 `mbank_human_click` 调用点；这是产品交互事件接线缺口，但补齐后仍只留在事件平面。BUS-001/002/003 必须等待客服/交易系统返回“已接入、接入类型、有效会话资格”等权威事实后才能物化。

### 13.4 SSE 终态

Agent 发送端和 mobile 解析端都必须满足：

- COMPLETE、ERROR、`[DONE]`、网络错误、timeout 和 abort 只触发一个终态；
- 浏览器断开时取消上游订阅；
- INTERRUPTED/DISAMBIGUATION 是等待用户状态，不能因流结束就标成最终业务完成；
- completed/error/cancelled 均结束 RUN-001 计时；
- 重复 `[DONE]` 或 COMPLETE + stream close 不得重复 `onDone`、事件或计时。

### 13.5 存储、物化与初始化

Prometheus 是热查询层；backend 通过 OTLP adapter 把受治理事实写入 metric fact/聚合表，SQL 是可审计 fallback。历史 canonical names 通过 alias 归属同一 ID，并按时间和来源去重。

业务事件在事务中先以幂等键落库，再投影指标。需要跨系统可靠交付的 Session、安全、评测和业务事件继续使用 Outbox/Kafka/Inbox/Materializer；Redis 仅为热层。

数据库初始化只创建 schema 和默认规则，不能自动插入“业务已发生”的事实。清理、warmup 和告警调度必须在 schema 初始化/ApplicationReady 后运行。

### 13.6 OTLP attributes 与日志安全

OTLP 日志 attributes 进入存储前必须：按 key 排序；最多 256 属性；key 最多 128 code points；字符串值最多 512 code points；整体最多 8192 UTF-8 bytes；删减时写 `__truncated__=true`；任意结果保持合法 JSON。

日志默认不记录 prompt、completion、graph state 和完整 HTTP body。过滤器检查格式化文本、Throwable cause 和 suppressed 链；发现内容型/敏感 payload 时拒绝整条事件。

### 13.7 查询 API

| API | 用途 | V10 角色 |
|---|---|---|
| `GET /api/v1/metrics/catalog?includeLow=true&envelope=true` | 95 项、目录版本、源 SHA | 前端目录唯一入口 |
| `GET /api/v1/metrics/query` | 单项受治理查询 | 详情、兼容和排障 |
| `POST /api/v1/metrics/query/batch` | 1–95 项批量查询 | 监控页主取数路径 |
| realtime/history/trend | 旧消费者兼容 | 不能驱动 V10 全量页 |

批量请求字段为 `metricIds/from/to/step`。约束：ID 去重后 1–95、最大 24h、当前 step 固定 5m、最大并发 8、输出保持请求顺序。非法信封整体 400；单项源异常只把该项标为 UNAVAILABLE。

每项响应必须包含 `metricId/canonicalName/window/points/status/sourceUpdatedAt/freshnessSeconds/source/thresholdStatus`。source 至少区分 prometheus、sql、sql-fallback、catalog、derived 和 batch-query。

### 13.8 Prometheus→SQL fallback、派生和阈值

Prometheus 返回 UNAVAILABLE、WAITING_SOURCE 或 NO_DATA 时才尝试 SQL。SQL 有有效事实则 source=`sql-fallback`；双方都无事实时保留更准确的等待/无数据状态；STALE 不能被空 SQL 覆盖。

运行时派生仅支持：

- `RATIO`：恰好两个源，均 FRESH，分母非零，样本达标；
- `ONE_MINUS_RATIO`：恰好一个 FRESH 比例源。

源缺失、等待、陈旧、零分母或样本不足时返回相应状态，不输出 0 或 100%。RUN-024 和 REL-006 不满足此合同，必须等待专用事件源；BUS-003 缺少外部合格会话分子/分母，也不得继续使用 intent 识别次数近似。

阈值只有 targetStatus=ACTIVE 且 warning/risk/operator 完整时才计算；WAITING_SOURCE、DIRECTIONAL、UNSET 一律 UNKNOWN。

## 14. “指标实时监控”页面详细设计

### 14.1 加载和刷新

1. 请求包含 LOW 的 95 项 envelope 目录。
2. 根据 1h/6h/24h 生成精确 ISO 时间窗，step=5m。
3. 无论默认视图是否精简，网络层都一次查询全部 95 ID。
4. 按 metric ID 合并目录和结果；缺项生成 UNAVAILABLE 空结果，不生成数值。
5. 每 60 秒刷新；切换时间窗或重试立即发新请求。

### 14.2 默认生产视图与全量字典

“查询全量”和“展示精简”必须同时成立：

- 默认生产视图隐藏 implementationPriority=LOW 的 6 项，用户可切换全量字典。
- D7 默认突出 top KPI 8；risk child 3 保留关联入口；governance drawer 4 收入“治理诊断”；derived hidden 1 仅全量模式显示。
- D1-D6 保留维度、二级维度、状态、名称/ID/口径搜索。
- 页面同时显示“已查询 95/95”和“当前展示 N 项”，避免把精简误解为未接入。

当前代码已查询并渲染 95 项，但尚未消费 `displayTier/governanceTier`，本项已重新打开。

### 14.3 状态与健康统计

| 数据事实 | 页面表现 | 健康统计 |
|---|---|---|
| FRESH + 有值 + OK/WARN/RISK | 正常/预警/异常 | 计入阈值桶 |
| FRESH + 有值 + UNKNOWN | 数据新鲜 | 不算正常 |
| NO_DATA | 暂无数据、灰、值 `—` | 不计入 |
| STALE | 数据陈旧、橙、旧趋势带警告 | 不计入 |
| WAITING_* | 待数据源/待评测/需外部输入 | 不计入 |
| NOT_IMPLEMENTED | 尚未实现 | 不计入；最终应无已知误分类 |
| UNAVAILABLE | 查询不可用、红、可重试 | 不计入 |

### 14.4 聚合、多维和交互

- 百分比展示乘 100，后端值不变；
- Counter/COUNT/Sum 可在同时间点受控求和；Timer 有 count/sum 时加权平均；max/min/avg 只按目录声明；
- 率值或多维序列缺少分子分母/权重时不聚合，显示“多个维度序列”，要求按允许标签下钻；
- 卡片支持 Enter/Space 打开详情，关闭后焦点回原卡；
- 详情显示口径、分子/分母、来源、更新时间、新鲜度、时间窗、状态、阈值和依赖；
- 响应式布局不得横向裁切，浏览器控制台 error 为 0。

## 15. 凭据、兼容、故障与回滚

### 15.1 凭据

可提交的 `application.yml` 不允许非空 fallback 或明文凭据。真实联调通过环境变量、秘密管理或本地不提交覆盖配置注入。错误只打印逻辑配置名，不打印值、URL query 或请求正文。2026-09-02 起本地联调统一使用 `spring.config.import: optional:file:./config/application-local.yml` 注入真实密钥（该文件已被 .gitignore 排除），`application.yml` 中全部 `models.*.api-key` 保持空默认；生产/CI 仍走环境变量。

用户本地 QWEN 联调凭据现存放于 `config/application-local.yml`（.gitignore 排除，`git check-ignore` 验证生效），`application.yml` 保持零明文回退。本轮不读取或复制值。最终提交前必须确认密钥没有 staged/committed，并执行旧凭据轮换和受控日志清理检查。

### 15.2 兼容和故障

- 不删除旧实时/历史/趋势和单项 API；新字段向后兼容。
- 历史数据经 canonical/alias 读取，不静默改写。
- 目录版本和源 SHA 进入 cache key。
- Collector/Prometheus/Redis/backend 不可用不应阻断 Agent 核心业务；按事实降级。
- 批量查询局部失败不触发整页模拟模式。
- 事件投递失败不阻断点击/聊天，但 diagnostics 必须可查。
- 外部 LLM 真实测试与确定性门禁分离，单独报告。

### 15.3 回滚

每个任务保持小提交。回滚代码时不删除原/整改工作簿、历史事件或用户 mobile 修改。目录回滚必须同步 YAML、两个 loader 和前端合同，不能只回滚一层。

## 16. 工作包：目标、修改方法、测试方法和验收

| 工作包 | 目标 | 主要修改方法 | 测试方法 | 验收要求 |
|---|---|---|---|---|
| WP-01 安全 | 关闭凭据/日志/attributes 泄露 | 空 fallback、fail-fast、递归异常过滤、受限 JSON | 配置解析、canary、超长/Unicode JSON | 零明文 fallback；JSON ≤8192 bytes；错误不回显值 |
| WP-02 工作簿/目录 | 95 项唯一事实源 | 原件保留、整改件、生成器、schema 2.0、双 loader | 哈希/公式/95 ID/D7/parity | 原件不变；目录可重复生成；总数 95 |
| WP-03 查询 | 诚实状态和受控计算 | batch、8 并发、fallback、派生/阈值/新鲜度 | controller/service/adapter tests | 无值非 0；局部隔离；源/时间/状态齐全 |
| WP-04 Prom/SQL | 身份、单位、历史兼容 | 标签归一、毫秒转换、legacy 去重 | promtool + adapter fixtures | 每维唯一序列；无 transport label；不以 confidence 冒充准确率 |
| WP-05 监控页 | 95 项取数与精简展示 | envelope+batch、状态模型、视图层级、详情/键盘 | Vitest + 浏览器 | 查询 95/95；默认层级正确；无模拟值；交互通过 |
| WP-06 生命周期 | JSON/SSE 一致、RUN-001 归客户端 | Flux wrapper、SSE guard、mobile timing | JUnit/Vitest + 中断/取消 E2E | 每轮开闭一次；取消回收；RUN-001 来自客户端 |
| WP-07 事件 | 真实页面/点击/提交/时延 | mobile SDK、稳定 ID、validation、projector | SDK、controller、幂等、DB/query | 重试不重复；失败可诊断；只投影可证明指标 |
| WP-08 非指标 | 清除构建/运行阻塞 | 路由、schema、startup、tooling、chunk | 定向 + 全量 test/build | 冷启动无竞态；构建无错误；业务合同不回退 |
| WP-09 来源/状态审计 | 修正四项已证实错误并审完所有 AVAILABLE | RUN-024/REL-006 等待源；BUS-002/003 等外部；逐项证据矩阵；删除近似规则 | 当前 RED→GREEN、producer/rule 静态合同、promtool、live API | 四项诚实等待；所有 AVAILABLE 有生产链路；无对应近似规则 |
| WP-10 最终验收 | 真实闭环和证据 | QWEN/三端启动、browser、95 矩阵、报告 | 一键脚本 + 浏览器/人工 | 当前树全绿；真实事件可见；BLOCKED/NOT_RUN 有结论 |

每个工作包都必须记录输入、步骤、预期、实际、证据和缺陷编号，不能用“测试正常”代替。

## 17. 测试策略、主入口与验收门槛

### 17.1 测试分层

1. 静态治理：工作簿、目录、配置、安全开关、schema、Prometheus。
2. 单元：状态机、聚合、派生、阈值、脱敏、SSE/计时幂等。
3. 组件/契约：loader parity、controller、repository、adapter、React model。
4. 集成：OTLP→fact、Business Event→projector→query、fallback、冷启动。
5. 三端 E2E：mobile→Agent→Collector/backend→monitor。
6. 故障：Prometheus/Redis/Collector/backend/provider 停止、重复、乱序和断开。
7. 浏览器：真实交互、可访问性、布局、console 和截图。
8. 安全：canary、密钥形态、内容/标签/异常链扫描。

### 17.2 自动化主入口

`tools/verify-observability.ps1` 必须验证：95 项、整改 SHA、原件 SHA、2933 公式、生成器 parity、root/backend/frontend 测试、frontend build、Prometheus rules、backend health，以及 95 项 1h/6h/24h 批量响应字段和状态。

`tools/verify-observability.tests.ps1` 必须证明主脚本在目录数量漂移等负向情况下会失败。脚本 exit 0 不代表每项有实时数据；报告必须附状态分布。

### 17.3 P0 门槛

- 工作簿/目录 95 项及哈希/公式一致；
- 当前工作树 root/backend/frontend/mobile test/build 零失败；
- RUN-024/REL-006 为 WAITING_SOURCE，BUS-002/003 为 WAITING_EXTERNAL；所有 AVAILABLE/PROXY 通过实现证据覆盖门禁；Prometheus 无已知错误近似，live API 无已知误分类 NOT_IMPLEMENTED；
- JSON/SSE completed/error/cancelled exactly-once；
- 事件幂等，RUN-001 真实来自客户端；
- canary 零泄漏，凭据未提交；
- NO_DATA/STALE/WAITING/UNAVAILABLE 不显示为 0 或正常。

### 17.4 P1 门槛

- 生产/全量视图和 D7 层级展示；
- 1h/6h/24h、搜索、维度、状态、详情和重试；
- 键盘、焦点、无横向裁切、console error=0；
- fallback、冷启动和依赖故障不阻断主业务；
- 95 行证据矩阵完整。

等待项可以保留，但必须具备状态、数据源/责任域、所需事件合同、接入测试和页面解释；它们不能被写成“指标值已验证”。目前已知下限为 22 项 WAITING_EVALUATION、修正后的 13 项 WAITING_EXTERNAL 和 2 项 WAITING_SOURCE，最终数量以 95 项证据审计后的冻结矩阵为准。

## 18. 整改进度

### 最终判定（2026-09-03 17:45）

| 判定轴 | 结论 | 依据 |
|---|---|---|
| 本地开发项 | **完成** | 本章无开放「开发中」项；P0 缺陷 V10-DEF-001–005、FLT-009/010、E2E-006/REL-005 已关 |
| 当前工作树全量回归 | **PASS** | 2026-09-03 17:39–17:45：root 40 套件/126 用例、backend 54 套件/193 用例、frontend 10 文件/59 用例 + build、mobile 3 文件/5 用例 + lint + build，全部 0 失败/0 错误、exit 0 |
| 目录/Prometheus/live API | **PASS** | `tools/verify-observability.ps1 -SkipBuild` exit 0；95 项、SHA `c9a24b6…`、promtool 37+3、无 NOT_IMPLEMENTED |
| 浏览器 P0 主路径 | **PASS** | 观测前端截图 7 张；mobile E2E-002/005/006/007/009，含 `mob-04-error.png` |
| 外部权威源 | **WAITING_*** | 冻结分布 WAITING_SOURCE 36、WAITING_EVALUATION 23、WAITING_EXTERNAL 14；不伪造值 |
| 最终验收 | **条件通过** | 条件见下；完整签字记录见 `docs/tests/observability/AI业务可观测0830V10全量整改最终测试报告-20260903.md` |

条件（书面接受，不阻塞本地整改关闭）：

1. P0 现场故障演练 FLT-001/003/005 本轮未再停进程实操，沿用既有降级合同与自动化，不把未演练写成已通过。
2. P0 E2E-003（转账缺参→INTERRUPTED→resume）本轮未再跑浏览器，确定性路由/checkpoint 由 root JUnit 覆盖。
3. P1 E2E-004（财富合规话术）未作为独立浏览器用例再跑；监控页 P0/P1 浏览器走查已覆盖来源/新鲜度/详情（覆盖 E2E-008 主要观察点）。
4. 模型提供方密钥轮换仍是交付运维项；仓库内 `application.yml` 为空默认，密钥仅在 gitignored 本地文件。
5. AVAILABLE 指标的 1h FRESH/STALE/NO_DATA 随窗口滑动，不是实施状态变化；17:41 verifier 为 FRESH 10 / NO_DATA 5 / STALE 7。

### 状态定义

| 状态 | 定义 |
|---|---|
| 已完成 | 实现已落地且存在对应自动化或静态证据；仍须进入最终全量回归 |
| 开发中 | 已有 RED、部分实现或正在补文档，尚未达到本项验收 |
| 待开发 | 设计明确，尚未开始或需要重新打开 |
| 待复测 | 实现存在，但环境/配置改变后需重跑 |
| BLOCKED | 受当前工具或外部环境阻断，不能用替代证据冒充 |
| 外部待接入 | 本地合同完成，但权威源不在当前仓库 |

### 已完成

| 工作 | 结果 | 代表提交/证据 |
|---|---|---|
| 凭据 fallback、日志原因链、OTLP attributes | 实现和定向测试完成 | `5de4868`、`5893ad5` |
| 整改工作簿和 95 项目录 | 原件保留、schema 2.0、双 loader | `f76a653`、`4d3fd37`；静态验证 exit 0 |
| batch、状态、阈值、派生、fallback、身份迁移 | 主合同完成 | `22893c6`、`ecda225` |
| 监控页 envelope+batch、诚实状态、多维保护 | 核心取数完成 | `dce47bf`；frontend 47/47 |
| JSON/SSE 生命周期、mobile 事件、backend 投影 | 自动化合同完成 | `d8afbce`、`02a0acf` |
| 路由、H2、构建、启动竞态和运行告警 | 已修复 | `16b0b15`、`791e653`、`c8e0246`、`4ad32b3` |
| 工作簿/目录静态复核 | 95 项、2933 公式、SHA/parity 通过 | 2026-09-01 |
| 观测前端复测 | 10 files/47 tests、build exit 0 | 2026-09-01 |
| mobile 复测 | 3 files/5 tests、lint、build exit 0 | 2026-09-01 |
| Prometheus 当前基线 | 34 recording + 3 alert、rule tests 通过 | RUN-024 与 BUS-003 规则均待删，非最终数 |
| V10 阶段文档/测试资产 | 设计 v1.1、实施计划、测试说明书、116 个唯一用例、阶段报告已落盘 | 文档校验脚本通过；`git diff --check` 通过 |
| RUN-024/REL-006 等待源修正（Task 9A） | 生成器 registry、两端 `WAITING_SOURCE` 枚举与查询短路、RUN-024 近似规则删除；root 28/28、backend 12/12 聚焦全绿 | 2026-09-02；`MetricCatalogContractTest`、`MetricsQueryServiceGovernedQueryTest` |
| BUS-002/003 等待外部修正（Task 9C） | 两项 `WAITING_EXTERNAL`、BUS-003 近似规则与 fixture 删除、human-click 保持事件平面；聚焦测试全绿 | 2026-09-02；`BusinessEventMetricProjectorTest` |
| 95 项实现证据清单与 fail-closed 生成器（Task 9C） | `tools/observability/metric-implementation-evidence.tsv` 95 行；生成器拒绝缺失/重复/未知行，状态完全由证据驱动；目录冻结分布 AVAILABLE 22、WAITING_SOURCE 36、WAITING_EVALUATION 23、WAITING_EXTERNAL 14 | 2026-09-02；`MetricImplementationEvidenceContractTest`、`MetricCatalogGeneratorEvidenceValidationTest`（含 7 组负向场景）、静态 verifier exit 0 |
| 派生规则真实分母修正 | REL-016/018、AGT-002、REL-001、REL-005、QLT-011 改用有真实生产者的分母/分子；删除 RUN-024、BUS-003 后 recording rules 为 37、alert 3，promtool check/test 全过 | 2026-09-02；`PrometheusGovernedMetricRuleContractTest` |
| 监控页生产/全量视图与 D7 层级（Task 9B） | 网络仍一次查询 95 ID；生产视图默认隐藏 LOW 6 项与 D7 derived hidden 1 项，治理抽屉 4 项收入"治理诊断"折叠区；页面显示"已查询 95/95 · 当前展示 N 项"；可切换全量字典 | 2026-09-02；`metricMonitorModel.test.js` 13/13、`MetricsMonitorPage.test.jsx` 12/12、全套 57/57、`npm run build` exit 0 |
| verifier 环境鲁棒性 | `tools/verify-observability.ps1` 生成器调用优先使用 `JAVA_HOME` 的 JDK，避免 PATH 指向无 `jdk.compiler` 的 JRE（TRAE 内置运行时）导致 source-file 模式失败 | 2026-09-02；静态 verifier 复跑 exit 0 |
| 全量回归第二轮（四端零失败） | 修复第一轮 5 个失败后当前树全量重跑：root 40 套件/124 用例、backend 54 套件/192 用例均 0 失败/0 错误/0 跳过、exit 0；mobile 3 文件/5 用例 + lint + build exit 0；frontend 10 文件/57 用例 + build exit 0（第一轮已绿且此后无前端改动） | 2026-09-02 19:20；surefire 报告 `target-20260902-111703`（root）、`observability/backend/target-20260902-111704`（backend）；第一轮 5 失败对应契约测试在全量中复绿：`ObservabilityConfigurationTest` 8/8、`MetricIdentityMigrationTest` 4/4、`BusinessEventMetricQueryIntegrationTest` 2/2、`BusinessEventMetricProjectorTest` 3/3 |
| live API 冻结目录复核 | 以冻结目录重启 backend 后 `tools/verify-observability.ps1 -SkipBuild` exit 0：目录 API 95 项、实现状态 AVAILABLE 22 / WAITING_SOURCE 36 / WAITING_EVALUATION 23 / WAITING_EXTERNAL 14、源 SHA 与整改工作簿一致（catalog 2026-08-30.10）；1h/6h/24h batch 三窗分布均为 NO_DATA 22、WAITING_SOURCE 36、WAITING_EVALUATION 23、WAITING_EXTERNAL 14，无 NOT_IMPLEMENTED（旧快照为 2）；promtool 37 recording + 3 alert 及 rule tests 全过；工作簿 2933 公式与目录再生 parity 通过 | 2026-09-02 19:45–19:47；backend jar `observability/backend/target-20260902-114309`（PID 46236，工作目录保持 `observability\backend` 以延续 H2 数据），运行日志 `observability/backend/backend-run-20260902-1945.*.log` |
| 最终 95 行证据矩阵（REP-001/006） | `docs/tests/observability/AI业务可观测0830V10指标实现证据矩阵-20260902.md` + `.csv`（UTF-8 BOM）：每 ID 一行，含目录状态、数据平面、生产者/投影路径、查询链路、source 信号、测试证据、外部依赖、缺失合同、live 1h 状态；目录与证据清单状态逐项一致性校验通过（不一致即失败）；头部含 REP-006 三套分布对照（历史/冻结/live） | 2026-09-02 19:53；生成脚本 `tools/observability/generate-evidence-matrix.ps1`（`EVIDENCE_MATRIX_OK rows=95`，支持 `-SkipLive` 离线再生） |
| 真实 QWEN E2E：E2E-001 JSON + E2E-002 SSE（API 层）+ 事件闭环 | 用户本地凭据（`config/application-local.yml`）注入生效（主应用 19:58 重启后健康 UP）。JSON 模式（session `e2e-qwen-json-200610`，"你好，请介绍一下你能做什么"）返回 `status=COMPLETED`、`intent=CHAT`、内容正常；SSE 模式（session `e2e-qwen-sse-200621`，"什么是风险等级"）流序为 keepalive → 恰 1 个终结 COMPLETE（`terminal=true`、`streamingComplete=false` 即非流式 Graph 带 content 的终结 chunk）→ `data:[DONE]`，符合 StreamChunk"一个 Flux 有且仅有 1 个终结 chunk"契约；路由链路正常（DomainRouter 初判 WEALTH → SubGraphRouter 判 UNKNOWN 域外 → REROUTE #1 → CHAT 兜底应答）。日志安全：`mobile-agent.20260902-195800.log` 扫描 `sk-`/`api-key`/`Bearer`/讯飞（xinghuo/iflytek/xfyun/spark-api/bigmodel/dashscope）均无命中，session 事件投递可见（HTTP 202）。事件闭环：两次调用的 session（`turnCount=1`、`tokenInput` 343/329、status=completed）与 trace（intent=CHAT、agentChain=L0→L1、statusCode=OK、TTFT 859/1889ms）均经 collector 落 H2 可查；1h/6h/24h batch 数据状态分布均变为 FRESH 11、NO_DATA 11、WAITING_SOURCE 36、WAITING_EVALUATION 23、WAITING_EXTERNAL 14 | 2026-09-02 20:00–20:12；`GET /api/v1/sessions?limit=5`、`GET /api/v1/traces?limit=5`、`POST /api/v1/metrics/query/batch`；E2E-002 的"UI 完整、client timing delivered"与 E2E-007~009 客户端事件验收仍待浏览器（见"真实浏览器验收"） |
| 空直方图桶显示为 0 的前后端一致性修复（浏览器预验收发现） | 浏览器预验收发现 TIMER 类指标在无样本窗口显示"当前值 0.0 毫秒、窗口变化 ↓100%"（误导性 0，如 RUN-005）。根因两端：前端 `pointValue()` 把 count=0/sum=0 的空桶当作有效展示值 0；后端 `SqlMetricQueryAdapter.freeze()` 对 count=0 的直方图窗口产出 value=0.0 并回退 latest 分位值，而 Prometheus recording rule 对空窗省略 mean/quantile 序列（即 null），两适配器契约分歧。修复（TDD）：前端 count/sum 仅在非 0 时作为展示值，空桶读作 null、当前值取最后真实样本；后端空直方图窗口 value/p50/p95/p99 一律返回 null（count/sum 诚实保持 0），与 Prometheus 行为一致 | 2026-09-02/03；新增契约测试 `bothAdaptersReportEmptyHistogramWindowsAsNullValueInsteadOfZero`（先 RED：SQL 0.0 vs Prometheus null）+ 前端 2 用例（空桶 null、尾随空桶当前值取最后真实样本）；GREEN 后全量回归：backend 193/193（BUILD SUCCESS）、frontend 59/59 + build exit 0 |
| 空桶修复 live API + UI 双重复验 | live API：以含修复源码重启 backend 后，RUN-005 在覆盖昨晚 QWEN 流量的 13h 窗口返回 5 个真实样本点（12:06/12:11Z）+ 60 个空桶点全部 `value=null`、`p95=null`（count/sum 诚实为 0），修复前为误导性 `value=0.0`。UI 层（见"观测前端真实浏览器验收"）：RUN-005 详情当前值 1382.3 毫秒（最后真实样本）、窗口变化 ↓50.8%（非 ↓100%）、数据状态"陈旧 UNKNOWN"并显示"以下为陈旧数据，请勿作为当前健康结论"警示 | 2026-09-03 10:35–11:20；`POST /api/v1/metrics/query/batch`（RUN-005 13h 窗口逐点核对）+ 浏览器截图 `obs-04-run005-detail-24h.png` |
| 观测前端真实浏览器验收（P0/P1） | localhost URL policy 阻塞已解除（127.0.0.1 直连）。Dashboard：正常渲染、console 0 error。`/catalog`：页面显示"已查询 95 / 95 · 当前展示 88 项 · 命中 88 个"（生产视图默认隐藏 LOW 6 项 + D7 派生隐藏 1 项，网络一次查询 95 ID 符合 14.2 设计）；切换"全量字典"后展示 95 项。RUN-005 详情空桶复验见上行。治理诊断折叠区（D7）：GOV-001/006/007/009 等待态显示"待数据源/待评测"类字样，未出现"正常"或数值（诚实等待，不冒充）。Trace 浏览：列表 96 条（含今日新流量），第一条（e2e-qwen-sse-200621，CHAT，3.77s，TTFT 1889ms）详情弹窗 Span 树 5 节点（SERVER `POST /api/bank/chat` → GEN_AI `L0:qwen3-30b-a3b`(429ms) + CLIENT POST(416ms) → GEN_AI `L1:qwen3-30b-a3b`(2.27s) + CLIENT POST(2.23s)）、瀑布图条形与耗时对应、IO 卡片显示输入"什么是风险等级"与完整输出、agentChain L0 → L1。console error 仅 1 条（`[API] Request failed: 500`，产生于 backend 宕机窗口的环境事件期间，backend 恢复后复验无新增，非产品缺陷）；warning 2 条（React Router v7 弃用提示，可忽略） | 2026-09-03 11:05–12:05；截图 `docs/tests/observability/evidence/20260903-browser/obs-01-dashboard.png`、`obs-02-catalog-default.png`、`obs-04-run005-detail-24h.png`、`obs-06-catalog-full-mode.png`、`obs-07-governance-drawer.png`、`obs-08-trace-explorer.png`、`obs-09-trace-detail.png`（共 7 张） |
| mobile UI 真实浏览器验收（E2E-002/005/006/007/009） | E2E-002（P0）正常对话 UI 层 PASS：输入"什么是风险等级"发送，约 3.5s 流式回复（117 字）完整中文段落、人机气泡布局正常、无 JSON 原文/SSE 裸文本、console 无 error。E2E-006（P0）停止/取消 PASS：生成中点击"停止"按钮（发送按钮变形），流立即中断、UI 约 3.5s 恢复可输入、显示"[已中断]"提示、无残留加载态。E2E-005（P1）输入校验 PASS：空输入时发送按钮禁用；错误路径（Agent 错误响应的 UI 展示）尚未完成——已向 `e2e-005-error-path` session 发送空白消息（Agent 返回 500 + `StreamChunk.error("Message cannot be empty")`），但该错误遥测因 collector 故障（见"待复测"）可能未入 Prometheus，且 UI 层错误气泡截图待 collector 恢复后补拍（`mob-04-error.png` 缺）。E2E-007（P0）客户端事件上报 PASS：Network 面板确认多个 `POST /obs-api/api/v1/business-events` 全部成功（202/200），事件数与操作对应（发送、完成、中断、页面 PV、心跳）。E2E-009（P1）StrictMode PASS：`main.jsx` 确认 React.StrictMode 包裹，未见双执行异常（心跳定时器 setup→cleanup→setup 兼容设计生效） | 2026-09-03 11:20–12:00；截图 `mob-01-home.png`、`mob-02-chat-reply.png`、`mob-03-stop.png`、`mob-05-network-events.png`（共 4 张，`mob-04-error.png` 待 E2E-005 补齐） |
| 客户端业务事件链指标激活（10/11 FRESH） | 浏览器真实交互流量（页面 PV、提问、停止、业务 Tab 卡片点击、聊天、RAG 检索）激活了原 11 项 NO_DATA 客户端指标中的 10 项：USG-002（PV）、USG-003（提问）、RUN-001（客户端终态时延直方图）、RUN-006（RAG 向量检索耗时，sql-fallback）、RUN-007（RAG 重排耗时，prometheus）、RUN-025（客户端边界时延，与 RUN-001 双写）、AGT-002（成功 Run 比，prometheus 派生）、REL-001（峰值 TPS，prometheus 派生）、QLT-011（无有效检索结果率 = 1，模拟数据全未命中的正确计算）、BUS-007（业务引导办理，mbank_card_click）。剩余 REL-005（服务异常率）需 RUN-002 error 分子，错误流量已发送但因 collector 故障未确认入库。发现并确认 BUS-007 埋点边界（待用户核对）：聊天页快捷指令卡片走 `onAnswer` 不上报 card_click，仅业务 Tab（转账/理财）`onQuickSend` 路径调用 `trackClick`——与"业务引导办理次数"口径一致（聊天快捷提问不算业务引导），验收时须知只有业务 Tab 卡片可激活 BUS-007 | 2026-09-03 11:20–12:11；`POST /api/v1/metrics/query/batch` 逐项核对（source 含 sql-fallback 与 prometheus 双路径）；卡片点击：理财 Tab"查收益/产品推荐"+ 转账 Tab"转账 1000 元"；RAG：dev profile 下 `/api/v1/rag/retrieve` 4 次成功（retrievedCount=3、hitRate=0、latency 2–32ms） |
| 运行环境修复与验证（Prometheus 规则重载、LLM 凭据、RAG 端点） | ① Prometheus 派生规则未加载定位与修复：AGT-002/REL-001/REL-005/QLT-011 派生序列缺失，根因是 9091 进程为 2026-08-29 启动（运行 5 天），加载的是整改前的旧规则文件；启动脚本探活"端口已监听即跳过"导致用户 09-03 重启全栈时 Prometheus 未随新规则重启。手动重启 Prometheus（同参数 `--config.file prometheus\prometheus.yml`）后 37+2 条规则全量加载（含 5 条派生），AGT-002/REL-001/QLT-011 随流量变 FRESH；REL-016 依赖序列 label 集核对无 `ai_metric_id` 匹配问题（此前担心的向量除法失配不存在，`sum without` 列表正确）。② LLM 凭据复验：用户重启全栈时未传 api-key，本地凭据文件 `config/application-local.yml` 注入生效（10 个 QWEN 模型全部以 `qwen3-30b-a3b` 端点初始化），真实调用返回 `status=COMPLETED`、`intent=CHAT`、回复正常；日志 `mobile-agent.20260903-105135.log` 密钥扫描 clean。③ RagController 为 `@Profile("dev")` + `observability.rag.reference.enabled` 双开关（默认 404），以 `--spring.profiles.active=dev --observability.rag.reference.enabled=true` 重启 agent 激活诊断端点后完成 RAG 流量验证 | 2026-09-03 10:51–12:00；`GET /api/v1/rules`（重启前后对比：旧进程仅 10+27 条窗口规则 → 新进程含 5 条派生）、`GET http://127.0.0.1:8080/api/v1/rag/retrieve`、`GET /actuator/health` |
| Agent OTLP `http/protobuf→4318`（FLT-009） | 根因是 Java agent 2.x 默认 HTTP/protobuf 打到 gRPC 4317，**不是 collector 故障**。脚本钉 `protocol=http/protobuf` + `endpoint=4318`；第一次重启因 `Start-Process` 把 `--spring.profiles.active=dev` 拆成 Maven CLI 选项而秒退，改为 `SPRING_PROFILES_ACTIVE`/`SERVER_PORT`/`OBSERVABILITY_RAG_REFERENCE_ENABLED` 环境变量后 13:08 拉起。运行态：JVM 确认 4318、新日志无 `Failed to export`、聊天 `e2e-otlp-4318-1308` COMPLETED/CHAT、collector HTTP accepted spans 65267→65307 且 refused=0、traces 13:09 CHAT/OK 入库。`.gitignore` 增加 `!observability/scripts/*.ps1`，启动脚本可随任务提交 | 2026-09-03 12:40 定位 / 12:58 续做 / 13:08 验证；`start-observability-stack.ps1`、`tools/verify-observability.tests.ps1` |
| Prometheus 规则文件新于进程时自动重启（FLT-010） | 用户要求改为自动重启，避免整改期间改规则不生效。`Start-Component` 在 9091 已监听但进程 StartTime 早于 `recording-rules.yml`/`prometheus.yml` mtime 时 Stop-Process 再拉起。合同先 RED（仍 WARN-only、无 Stop-Process）后 GREEN。运行态 16:34：touch 规则文件后 `-Component prometheus` 打印 `[RESTART]`，PID 37544→45208，`GET /api/v1/rules` 为 37 recording + 3 alert。顺带修复 restart 脚本：空 `-AgentApiKey` 与 `-StartAgent:$StartAgent` 字符串 splatting 会让 Windows PowerShell 直接参数绑定失败 | 2026-09-03 16:34–17:05；`start-observability-stack.ps1`、`restart-observability-stack.ps1`、`verify-observability.tests.ps1` |
| E2E-006 错误路径 UI + REL-005 FRESH | 空输入不能当错误分子。劫持 `CHAT_BASE_URL` 指向环回端口被运行时策略拦截后，改为 dev 令牌 `__e2e006_provider_error__`（`observability.e2e.force-error-token`，启动脚本注入）：接受轮次仍记 AGT-001/REL-016，经 `turnLifecycleMetrics.instrument()` 发出与 ChatService 相同的 `StreamChunk.error("聊天服务暂时不可用，请稍后重试")`。TDD：`forceErrorTokenOpensTurnLifecycleAsErrorWithoutCallingDomainRouter` 先 RED（无字段）后 GREEN。运行态：JSON 753ms `status=ERROR`；浏览器 SID 100888 错误气泡 + 调试面板「出错」0.5s；截图 `mob-04-error.png`；17:17 证据矩阵 REL-005=`FRESH`。随后 JSON `hello` 3.3s `COMPLETED/CHAT`。17:41 verifier 窗口滑动后 1h FRESH 降至 10，属新鲜度而非回归 | 2026-09-03 17:08–17:17；`BankController.java`、`BankControllerObservabilityTest`、`mob-04-error.png` |
| 关闭前提交与最终四端回归 | 提交 `4b8bb5f`（规则自动重启、E2E-006 令牌、截图、证据矩阵 live 列）。17:39–17:45 当前树全量：root 126、backend 193、frontend 59+build、mobile 5+lint+build，全部 exit 0；`verify-observability.ps1 -SkipBuild` exit 0 | 2026-09-03 17:45；最终报告 `AI业务可观测0830V10全量整改最终测试报告-20260903.md` |

新增 RED 前最近一次完整绿色报告为 root 111/111、backend 190/190；该基线已被 2026-09-02 第二轮全量回归（当前树四端零失败，见上表）取代。

### 全量回归第一轮失败根因与修复（2026-09-02）

第一轮全量回归（16:31/16:32）backend 192 用例失败 4 个、root 124 用例失败 1 个；frontend 57/57 与 build 已绿，mobile 未跑。五个失败全部定位为确定性问题，无环境干扰（失败测试均使用独立内存 H2，且当时无 java 进程占用端口）：

| 失败 | 根因 | 修复 | 验证 |
|---|---|---|---|
| `MetricIdentityMigrationTest` 2 个（Expected size: 1 but was: 0） | 证据冻结把 GOV-001 降级 `WAITING_SOURCE`、BUS-003 降级 `WAITING_EXTERNAL` 后，`SqlMetricQueryAdapter.query()` 顶部的目录闸门在查询事实之前短路，历史名兼容（`physicalCanonicalNames` 过滤）与双写去重（`deduplicateFacts`）逻辑执行不到。全部 8 个带 `legacy_canonical_names` 的指标均为 WAITING_*，测试无法改用 AVAILABLE 指标 | `SqlMetricQueryAdapter.query()` 改为 data-first：先按物理名（含 legacy）查事实并去重，有事实则正常返回；无事实时目录状态为 WAITING_* 则返回该等待状态（比 NO_DATA 更准确），否则 NO_DATA。服务层 `MetricsQueryService` 的 catalogState 短路保持不变，生产 UI 流对 WAITING_* 指标依旧零查询 | 聚焦复跑 Migration/GovernedQuery/AdapterContract/Wiring/BusinessEventIntegration 5 类全绿 |
| `BusinessEventMetricQueryIntegrationTest` 2 个（count 1→2、2→4） | 投影器按既定口径对每个客户端时延事件双写 RUN-001+RUN-025（`BusinessEventMetricProjectorTest` 已断言 `containsExactly("RUN-001","RUN-025")`），集成测试的 `repository.count()` 断言未同步；且原查询范围 `to=OBSERVED_AT+60s` 配合 5m 步长会使同一事实在两个评估点各出一点，`singleElement` 在 count 修复后仍会失败 | 行数断言改为 2/4；查询范围收到 `OBSERVED_AT`；补 RUN-025 查询断言（count/sum 与 RUN-001 对称，FRESH/sql） | 同上 |
| root `ObservabilityConfigurationTest.applicationConfigurationDoesNotContainFallbackModelCredentials` | 为本地 QWEN 联调，`application.yml` 的 10 个 `models.*.api-key` 被填回非空默认值，违反 4.6 零明文回退合同 | 本地文件方案（用户 2026-09-02 决策）：`application.yml` 全部改空默认 `${X:}` 并新增 `spring.config.import: optional:file:./config/application-local.yml`；真实密钥移入 `config/application-local.yml`（.gitignore 新增规则，`git check-ignore` 验证生效）；启动免参数体验不变。已核实 HEAD 提交中 10 个 api-key 均为空默认、密钥未进入 git 历史；在模型提供方轮换密钥仍是交付前必须的运维动作 | 聚焦契约测试绿 |

同步发现并修正的文档矛盾：13.1 表格原将 RUN-025 写为“文本交互服务端耗时/同一服务端轮次”，与目录定义（客户端边界“从用户请求发出到获得完整响应”）、投影器实现和 09-02 评审决策冲突；已改为客户端终态时延事件口径（`mbank_turn_client_timing`，modality=text）。RUN-025 的 GREEN 验证另确认一处字典边界差异：其 V10 允许标签不含 result/modality/endpoint，后端按定义过滤这些标签属预期行为，数值与来源本身正确，故不扩大字典口径；测试改为断言 RUN-001 保留其允许标签、RUN-025 仅保留合法标签，继续防止服务端耗时混入客户端时延。data-first 行为与 13.8“SQL 有有效事实则 source=sql-fallback、双方都无事实时保留更准确的等待/无数据状态”一致。

第二轮全量回归结果（修复后当前树，2026-09-02 19:15–19:20）：root 40 套件/124 用例、backend 54 套件/192 用例均 0 失败/0 错误/0 跳过，exit 0；mobile 3 文件/5 用例 + lint + build 全部 exit 0；frontend 第一轮 57/57 + build 已绿且此后无前端代码改动，结论有效。第一轮 5 个失败对应的契约测试在本轮全量中复绿（`ObservabilityConfigurationTest` 8/8、`MetricIdentityMigrationTest` 4/4、`BusinessEventMetricQueryIntegrationTest` 2/2、`BusinessEventMetricProjectorTest` 3/3）。为规避 Windows 文件锁，两轮回归均使用时间戳构建目录，第二轮报告位于 `target-20260902-111703`（root）与 `observability/backend/target-20260902-111704`（backend）。

环境记录：2026-09-02 下午 TRAE toolhost 生命周期阻塞导致 Shell 长时间不可用（两个后台 mvn 任务失败后触发），整改进度因此中断一次；用户重启 TRAE WORK 客户端后已实测恢复（Shell 正常执行、后台任务通知恢复），非仓库问题。2026-09-02 20:04 用户再次重启客户端后复测：Shell（PowerShell 7.6.5）正常，卡死期间积压的后台任务输出已补 flush——其 EXIT=1 正是下述目录竞争问题（当时已换新时间戳重跑变绿），无需处理。回归期间另有一次并发后台任务使用同一秒的时间戳作构建目录，其中一个 mvn 进程在 resources 阶段失去目录创建竞争而 EXIT=1（`Cannot create resource output directory ... target-20260902-111427\classes`）；换新时间戳重跑即绿，非代码问题，后续并发跑 mvn 须保证构建目录时间戳唯一。

环境事件记录（2026-09-03，均非仓库代码问题）：

| 事件 | 时间 | 影响 | 处置 |
|---|---|---|---|
| 电脑睡眠杀进程 | 09-03 凌晨（推断） | 昨晚以 toolhost job 启动的 backend/agent 与以 WMI 启动的三个服务全部消失（backend 日志无 shutdown 记录、进程树被硬杀）；夜里 00:41 曾观察 backend 首次消失，当时误判为 toolhost 进程树清理 | 用户 10:51 以 `start-observability-stack.ps1` 重启全栈；WMI 启动的进程随宿主 PowerShell 窗口被用户手动关闭而终止属正常 |
| toolhost job 进程树清理 | 09-03 00:41（首次观察） | 经 toolhost 后台 job 启动的 spring-boot:run 进程在 job 超时/完成后随进程树被回收，服务中途消失且无日志痕迹 | 长驻服务改用 WMI `Win32_Process.Create`（独立进程树）启动，脱离 toolhost 生命周期；用户知晓后接受手动关闭窗口的管理方式 |
| Prometheus 探活跳过 | 09-03 上午发现 / 16:34 改为自动重启 | 9091 进程为 08-29 启动（旧规则运行 5 天），AGT-002/REL-001/REL-005/QLT-011 派生序列缺失；stack 脚本探活"端口已监听即跳过"，用户 10:51 重启全栈未刷新其规则 | 用户要求改为自动重启。`Start-Component` 在 prometheus 端口已就绪但进程 StartTime 早于 `recording-rules.yml`/`prometheus.yml` mtime 时 Stop-Process 再拉起，不再只 WARN。合同：`verify-observability.tests.ps1`（先 RED：WARN-only + 无 Stop-Process）。运行态 16:34：touch 规则文件后 `-Component prometheus` 打印 `[RESTART]`，PID 37544→45208，`GET /api/v1/rules` 为 37 recording + 3 alert。用例 FLT-010。 |
| collector OTLP 导出故障 | 09-03 12:13 起持续，12:40 定位，13:08 关闭 | agent OTel exporter 报 `Failed to export spans/metrics/logs`（4317），collector 表面健康 | **不是 collector 故障**。Java agent `http/protobuf` 曾打到 gRPC 4317。脚本钉 4318 后导出失败消失。见 FLT-009。 |
| Agent 启动脚本 Maven 参数拆分 | 09-03 13:01 | 为验证 4318 重启 agent 时 mvnw 秒退：`Unrecognized option: --spring.profiles.active=dev`。8080 被 stop 后未能拉起 | **新问题**：`Start-Process` 把 `-Dspring-boot.run.arguments=--server.port=8080 --spring.profiles.active=dev ...` 按空格拆开，且 javaagent 路径外层双引号截断 `-D` 值。已改为 `SPRING_PROFILES_ACTIVE`/`SERVER_PORT`/`OBSERVABILITY_RAG_REFERENCE_ENABLED` 走环境变量，去掉 javaagent 多余引号。脚本合同 GREEN 后重新拉起 agent |
| 空白 JSON 聊天返回 500 | 09-03 16:20 复测 E2E-006 时发现 | `BankController` 空输入 JSON 分支未设 `Content-Type`，内容协商命中 SSE produces 导致 500，而不是返回 `Message cannot be empty` | TDD：`blankMessageDoesNotOpenTurnLifecycleOrCountAcceptedTurns` 先 RED（contentType null）后 GREEN；空输入仍不走 `instrument()`/`REL-016`，故不能激活 REL-005。 |
| LLM 凭据注入复验 | 09-03 10:51–11:00 | 用户重启全栈未传 api-key，验证本地凭据文件机制 | `config/application-local.yml` 注入生效（10 个 QWEN 模型初始化），真实调用 COMPLETED/CHAT，日志密钥扫描 clean |

### 开发中

无。

### 待开发或重新打开

无本地开发项。P1 E2E-004 财富合规话术与 FLT 现场停进程演练不在本轮关闭范围，已写入最终报告「条件」。

### 待复测、受阻与外部待接入

| 项目 | 状态 | 说明 |
|---|---|---|
| mobile→Agent→backend→monitor | 完成（2026-09-03 17:14） | 全链路以真实浏览器流量验证。REL-005 已由令牌错误轮次激活为 FRESH（prometheus）。空输入仍不走 `instrument()`，不能当错误分子。 |
| 真实浏览器验收 | 完成（2026-09-03 17:13，条件见最终报告） | 观测前端 P0/P1 通过（截图 7 张）；mobile E2E-002、E2E-005 停止、E2E-006 错误气泡（`mob-04-error.png`）、E2E-007/009 通过。E2E-003/FLT 停进程未本轮实操。 |
| collector OTLP 导出故障 | 已关闭（2026-09-03 13:08） | 已用 FLT-009 运行态关闭：agent 打 4318 后导出失败消失，新 trace/metrics 进入 collector。不是 collector 进程问题，无需重启 collector。 |
| 凭据提交安全 | 已复验（2026-09-03 `4b8bb5f`） | staged 扫描无真实 `sk-`/Bearer 凭据；`application.yml` 保持空默认；密钥仅 gitignored 本地文件。提供方轮换仍是交付运维，不是仓库缺陷 |
| 评测/外部指标 | 外部待接入 | 冻结分布 WAITING_EVALUATION 23、WAITING_EXTERNAL 14（含 BUS-002/003）；本地只验合同，不伪造值 |
| RUN-024/REL-006 权威源 | 待专用源 | 成功任务 Token 归因事件、五条件可用性事件 |
| BUS-002/003 权威源 | 外部待接入 | 客服/交易系统的有效接入、会话资格、转接原因与归因事件；点击不能替代 |
| 95 项最终分布快照 | 已重跑（2026-09-03 17:17） | catalog 95、version `2026-08-30.10`、SHA `c9a24b6…`、实现状态 22/36/23/14。证据矩阵 live 1h：**FRESH 17、NO_DATA 3、STALE 2**、WAITING_* 73；REL-005 为 FRESH。6h：FRESH 11、NO_DATA 1（REL-018）、STALE 10（17:14 窗，恢复聊天前）。24h：FRESH 11、STALE 11、NO_DATA 0。WAITING_* 保持冻结值，无 NOT_IMPLEMENTED。 |

### 当前运行态快照

2026-09-02 19:45 起，backend 以冻结目录重启（jar `observability/backend/target-20260902-114309`，catalog 2026-08-30.10，工作目录保持 `observability\backend` 延续 H2 数据）。`tools/verify-observability.ps1 -SkipBuild` exit 0，95 项 1h/6h/24h live 快照：

| 时间窗 | 状态分布 |
|---|---|
| 1h | NO_DATA 22、WAITING_SOURCE 36、WAITING_EVALUATION 23、WAITING_EXTERNAL 14 |
| 6h | 同 1h |
| 24h | 同 1h |

目录 API 实现状态分布与冻结值一致（AVAILABLE 22、WAITING_SOURCE 36、WAITING_EVALUATION 23、WAITING_EXTERNAL 14），无误分类 NOT_IMPLEMENTED；BUS-002/003 已计入 WAITING_EXTERNAL（旧快照 11 → 14）。22 个 AVAILABLE 指标窗口内无生产者活动，诚实显示 NO_DATA（真实 QWEN/三端 E2E 尚未重跑）。旧快照中 24h 的 8 个 STALE 属于被证据审计降级为 WAITING_* 的指标，生产查询流按目录状态短路后不再返回其历史事实，属预期行为。

（2026-09-02 20:00 起，真实 QWEN 流量进入后的最新分布）1h/6h/24h batch 数据状态均为 **FRESH 11、NO_DATA 11、WAITING_SOURCE 36、WAITING_EVALUATION 23、WAITING_EXTERNAL 14**：11 个服务端/LLM 遥测指标被激活（RUN-002/003/004/005/011/012/014/017、AGT-001、REL-016/018），其余 11 个 AVAILABLE 指标依赖 mobile 客户端业务事件（USG-002/003、RUN-001/006/007/025、AGT-002、REL-001/005、QLT-011、BUS-007），在浏览器验收补齐客户端事件前保持诚实 NO_DATA。上表 19:45 的 NO_DATA 22 为 QWEN 流量进入前的基线。

（2026-09-03 17:17，E2E-006/REL-005 关闭后）证据矩阵 live 1h：**FRESH 17、NO_DATA 3、STALE 2、WAITING_SOURCE 36、WAITING_EVALUATION 23、WAITING_EXTERNAL 14**。REL-005 为 FRESH。6h/24h 在恢复聊天前为 FRESH 11（含 REL-005），WAITING_* 同冻结值，无 NOT_IMPLEMENTED。

历史快照（2026-09-01，旧目录运行时，已被上表取代）：

| 时间窗 | 状态分布 |
|---|---|
| 1h | NO_DATA 60、NOT_IMPLEMENTED 2、WAITING_EVALUATION 22、WAITING_EXTERNAL 11 |
| 6h | NO_DATA 59、STALE 1、NOT_IMPLEMENTED 2、WAITING_EVALUATION 22、WAITING_EXTERNAL 11 |
| 24h | NO_DATA 52、STALE 8、NOT_IMPLEMENTED 2、WAITING_EVALUATION 22、WAITING_EXTERNAL 11 |

该历史快照当时证明的 RUN-024/REL-006 误分类（NOT_IMPLEMENTED 2）与 BUS-002/003 错误归类问题，均已在 2026-09-02 新快照中消除。

### 后续顺序

1–9. 均已完成，见「已完成」与「最终判定」。
10. （已完成 `4b8bb5f`）只提交本任务文件；截图 `docs/tests/observability/evidence/20260903-browser/` 已入库；用户 HTML、密钥、讯飞备份、`outputs/` 未纳入。
11. （已完成 2026-09-03 17:45）secret 复验、`verify-observability.ps1 -SkipBuild`、promtool、当前树四端全量回归均 exit 0。最终测试报告已出具。外部 WAITING_* 按合同保持。

## 19. 变更控制

修改指标 ID、口径、分母、数据平面、分类、状态、阈值、责任域或展示层级时，必须：

1. 先修改并审核工作簿原始定义页；
2. 保留原件，生成清晰命名的新整改版本；
3. 重新生成目录，不手改 YAML；
4. 更新两个 loader、前端合同和测试用例；
5. 运行静态、全量、API 和页面验收；
6. 报告变更前后分布、迁移影响和外部依赖。

没有以上证据的“页面看起来正常”或“测试数变绿”均不构成验收。

## 20. 问题处理及跟踪记录（0909 可用性盘点）

现行证据 TSV 为 AVAILABLE 33 / WAITING_SOURCE 26 / WAITING_EVALUATION 23 / WAITING_EXTERNAL 13，与 §18 冻结的 22/36/23/14 不同，以 TSV 为准。

能技术性上线的缺陷与波次见《15-指标可用性盘点与上线方案-0909》。未圈定波次前不改目录状态、不改查询窗口。意图 miss 见《14》14-7。
