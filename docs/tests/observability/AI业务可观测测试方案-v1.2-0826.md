# AI 业务可观测测试方案 v1.2

日期：2026-08-26  
对象：AI 业务可观测一期 DEMO 与生产 readiness 设计  
依据：总体规格 v1.2（含 §14.4 指标实时监控页面规格、v1.2 Trace 链路可视化统一方案）、Session 最终 ADR、开发设计包、修订指标工作簿

> **v1.2 变更说明（2026-08-26）**：在 v1.1 基础上新增「Trace 链路可视化统一（三视图）」测试范围，配套新增用例组 §8.2 TRC-VIS（见《AI业务可观测测试用例-v1.2-0826.md》）。新增范围对应规格《AI业务可观测落地设计规格-v1.2-Trace链路可视化统一-0826.md》验收标准 A1–A8：语义 span_kind（11 值）、Span 树/瀑布图/Graph 视图三视图、span 级 IO 受控投影（SessionTurn 回填）、瀑布图语义过滤与标签、SKILL 契约先行。v1.1-0826 原文件保留不动。

## 1. 测试目标

验证会话回放、Graph 三级链路、84 项指标治理、日志、告警、AI 洞察、Redis 热缓存以及 Prometheus/无 Prometheus 双路径；重点证明可靠性边界、安全边界和数据口径，而不只验证页面能显示。

## 2. 范围

### 2.1 一期范围

- SessionEvent、事务 Outbox、Dispatcher、Inbox、Materializer、重放与 Session→Trace 联查；
- Graph Run→实际 Node→原子调用三级 Span、异步上下文和中断/恢复语义；
- **Trace 链路可视化统一（v1.2）**：span_kind 11 值规范化（normalizeSpanKind 契约）、Trace 详情三视图（Span 树默认/瀑布图/Graph 视图）Tab 结构、span 级 IO 受控投影（`ai.io.*` 属性与 GRAPH_RUN 根 span 的 SessionTurn 轮次回填）、瀑布图语义 spanKind 过滤与语义标签、Graph 视图按 run 分段只显示实际执行 Node、DEMO v25.5 与前端 8765 图例一致性（徽章文案/色板/状态色）、SKILL 展示先行（埋点后补，不伪造数据）；
- 84 个指标目录、类型化 Recorder、标准/自定义指标、六个灰色低优先级、24 个待数据源状态；
- OTel Java Agent/Collector，Prometheus 热查询，SQL adapter，Redis 降级；
- 结构化日志、最小告警、证据型 AI 洞察；
- 自研 UI 六大能力和桌面端主要视图；
- **指标实时监控页面（/catalog）**：路由/菜单、78 有效指标默认视图、D1–D7 维度与二级维度筛选、名称/ID/口径搜索、三种排序、时间范围切换、5s 轮询、指标卡片信息完整性、详情下钻、WAITING_* 数据诚实性状态、`GET /api/v1/metrics/catalog` 接口契约（84/78 项）、接口失败「模拟数据」兜底标注；
- Prompt/Response/Graph State 默认不进 Span/普通日志，受控 Payload 访问审计；
- `demo-prom`、`demo-sql` 与生产配置/方言 readiness。

### 2.2 不在一期功能验收内

- Grafana 页面、Alertmanager 高级路由、完整日志平台；
- 真实 Kafka/Flink 集群与银行消息平台联调；
- 未接入的外部裁判 LLM/人工标注系统；
- 银行尚未选定的信创数据库产品级 HA 演练；
- 一年全量真实数据压测；
- 生产端（Core）`skill:` span 埋点发射与 `ai.io.*` 属性发射（UI/契约先行，埋点列入后续迭代）。上述项目进入生产 readiness 或后续专项测试。

## 3. 测试分层

| 层次 | 重点 | 主要技术 |
|---|---|---|
| 静态/治理 | 版本、目录 checksum、禁用配置、DDL 可移植性 | 配置解析、schema/catalog contract |
| 单元 | 状态机、脱敏、指标类型、规则、百分位、span_kind 规范化、瀑布图语义过滤、IO 回填 | JUnit 5、Vitest，固定 fixture |
| 组件 | Repository/Service/Controller、UI adapter、SpanTree/GraphExecutionView/WaterfallChart 渲染 | Spring slice/full context、Testing Library |
| 契约 | SessionEvent、OTLP、Prom/SQL 同响应、span_kind 枚举（11 值） | 固定 JSON、共享 adapter contract |
| 集成 | Outbox 事务、HTTP 重试、Inbox 幂等、Redis 回源、Trace 详情 API（spanTree/waterfallSpans/IO 字段） | 文件 H2、临时端口、可控 stub |
| 端到端 | Agent→Session/Trace/Metric/Log→UI、Trace 三视图人工走查 | PowerShell 启停脚本、Playwright |
| 故障 | 组件停止、重复/乱序、恢复、积压 | 进程控制、故障注入、对账 |
| 安全 | 泄露 canary、越权、审计、注入、span IO 投影脱敏 | Span/Log/Tag 扫描、API 负向测试 |
| 性能 | 采集开销、Dispatcher 吞吐、查询 P95、基数 | 固定 workload、JFR/指标、容量采样 |

## 4. 环境矩阵

| 环境 | 组件 | 用途 |
|---|---|---|
| `unit` | 无外部 LLM/Prom/Redis | 每次提交门禁，必须可重复 |
| `demo-prom` | Agent、backend、Collector、Prometheus、Redis、frontend | 默认演示和热指标验收、Trace 三视图运行时验证 |
| `demo-sql` | Agent、backend、Collector、Redis、frontend | 无 Prometheus 解耦验收 |
| `fault` | 与 demo 相同，可独立停止组件 | 恢复、积压、降级、幂等 |
| `prod-adapter` | 目标信创 DB/银行 MQ/安全设施 | 客户选型后专项验收 |

外部 LLM 集成测试与主单元门禁隔离；路由/Graph 可观测验收使用确定性 fake ChatModel，不让供应商超时或模型漂移破坏回归结论。

## 5. 测试数据

固定 fixture：

- `transfer-interrupt`：`extractParams → paramRouter → askReceiver`，结果 WAITING_USER；
- `transfer-resume-success`：新 Graph Run 完成，Link 前一次 run；
- `graph-semantic-trace`（v1.2 新增）：HTTP 根 → `agent.graph.run bank.transfer`（GRAPH_RUN）→ `agent.graph.node route/extractParams`（GRAPH_NODE）→ `llm:qwen-max`（GEN_AI，`gen_ai.request.model` 属性）→ `RAG:retrieve`（RAG，`rag.doc.count`）→ `MCP:queryRate`（MCP，`mcp.tool.name`）→ `tool.guardrail`（TOOL）；配套 SessionTurn 轮次（userMessage/aiResponse）验证 IO 回填；
- `model-failure`、`tool-failure`、`collector-down`、`backend-down`；
- `duplicate-session-event`、`out-of-order-session-event`、`unknown-schema`；
- `evaluation-waiting-source`；
- 泄露 canary：测试卡号 `6222021234567890`、手机号 `13812345678`、证件号 `110101199001011234`、Prompt 标记 `PROMPT_CANARY_7F21`、Response 标记 `RESPONSE_CANARY_9C42`。

测试数据仅为合成数据；禁止使用真实银行客户数据、生产凭证或可逆的真实标识。

## 6. 准入条件

- 规格、Session ADR、开发设计和指标修订工作簿已版本化；
- v1.2 Trace 可视化规格及其前端/后端实现合入（TraceDetailModal 三视图、GraphExecutionView、SpanTree IO 面板、TraceQueryService 语义投影）；
- JDK/Node/Collector/Prometheus 版本可识别；
- 单元测试可在无外部 LLM 密钥条件下运行；
- 三端既有基线已记录，历史失败不与本轮回归混淆；
- 每个功能有确定性 fixture、预期 API 或数据库断言。

## 7. 退出条件

一期功能验收必须同时满足：

1. 本轮 P0/P1 自动化用例 100% 通过；P2 缺陷有书面接受人和规避方案；
2. Session 重复、乱序、回滚、断线、重启恢复、重建全部通过；
3. 两个固定 Graph fixture 的 Span 树、瀑布、状态和父子关系通过且无重复 owner；
4. v1.2 验收标准 A1–A8 全部通过：三视图可达、11 种语义徽章、IO 投影回填、真实 trace 瀑布图非空、Graph 视图只显示实际执行 Node、中断业务状态色、后端/前端全量回归通过；
5. 泄露 canary 在 Span、Metric Tag、普通 Log、HTTP transport log 中零命中（含 span IO 投影渲染路径）；
6. 84 个 ID 唯一且状态分布、灰色优先级和别名规则与批准目录一致；
7. `demo-prom` 和 `demo-sql` 的规范化 Metric API 契约一致；
8. Collector、backend、Prometheus、Redis 单点故障不阻断 Agent 主流程和 Session 本地 Outbox；
9. frontend 自动化、构建和六个页面截图审视通过；
10. Collector/Prometheus 配置由真实二进制工具验证；
11. 正式《测试报告》包含命令、版本、日志/截图/数据证据及未决风险。

## 8. 缺陷级别

| 级别 | 定义 | 示例 |
|---|---|---|
| S0 阻断 | 审计事实丢失、严重敏感数据泄露、主交易被可观测故障阻断 | Outbox 事务丢事件、完整卡号进 Span |
| S1 严重 | 核心口径错误或不可恢复 | 重复 Turn、未执行 Node 出现在 Trace、P95 伪算、span IO 投影泄露未脱敏原文 |
| S2 一般 | 有规避路径但影响主要体验/诊断 | 筛选翻页丢失、Redis 降级状态错误、瀑布图语义徽章缺失 |
| S3 轻微 | 文案、非关键样式或非阻塞警告 | badge 对齐、bundle warning、DEMO 与前端色板细微差异 |

S0/S1 未关闭不得通过一期验收。

## 9. 基线已知问题（开发前）

| 编号 | 证据 | 处理原则 |
|---|---|---|
| BASE-001 | 主应用 57 tests 中 17 个 `IntegrationFlowTest` 失败；外部 LLM 超时/503/结果漂移 | 与确定性门禁隔离；不计为本轮回归，但正式外部联调前必须重测 |
| BASE-002 | 现有日志输出完整输入、模型原始响应和 Session HTTP body | P0 安全修复；修复后 canary 零命中 |
| BASE-003 | 现有指标记录路径出现空 Counter 告警 | P0 可诊断性修复或安全 no-op，加入测试 |
| BASE-004 | backend 41 tests 中 4 个 TTFT 测试失败 | 单独修复并回归；新增 Graph Trace 不得扩大失败集 |
| BASE-005 | frontend 46/46 通过；构建主包约 2.22 MB | 一期非阻断，记录性能优化项 |
| BASE-006 | backend 测试日志存在 H2 建索引报错：`ToolCall` 实体 `@Index(columnList="toolName, timestamp")` 生成未加引号 `timestamp`，`idx_mcp_name` 创建失败（Hibernate 容错继续） | 既有问题、非阻断；列入后续 schema 治理（columnList 用引号列名或改名 `created_at`） |

## 10. 证据与报告

自动化结果、Collector/promtool 输出、API fixture、数据库行数/唯一约束验证、泄露扫描、故障时间线、截图和性能采样统一保存到 `output/audit/observability/<run-id>/`，不写入源码目录。最终报告引用证据路径和 checksum，不复制敏感正文。
