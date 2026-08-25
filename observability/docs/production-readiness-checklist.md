# 生产准备检查清单

> DEMO 已通过 Task 11 端到端验收，但 DEMO 通过 ≠ 生产已具备。
> 以下 DEC-01..DEC-09 必须由银行决策并落地后才能宣称生产就绪。当前全部为 OPEN，不得对外宣称"生产已具备"。

| 编号 | 决策项 | 当前状态 | 阻塞生产 | 建议负责人 | 建议到期 | 风险与备注 |
|---|---|---|---|---|---|---|
| DEC-01 | 国产数据库类型、版本、HA、备份窗口 | OPEN | 是 | 银行数据平台主管 + 信创 DB 厂商 | 客户选型后 4 周 | DEMO 用 H2 文件库；MetricFact/SessionEvent schema 已声明方言可移植性，但信创 DB 唯一/事务/并发抢占/LOB/时间类型必须专项验收（对应测试用例 PROD-001） |
| DEC-02 | Prometheus 形态：仅旁路 / Thanos / Mimir | OPEN | 否（仅影响热监控） | 可观测平台主管 | 投产前 2 周 | DEMO 用单机 Prometheus 3.13；权威指标走 SQL MetricFact，Prometheus 故障不阻断查询（MET-013 已验证） |
| DEC-03 | Kafka/Flink 是否由银行平台统一提供 | OPEN | 是（启用前） | 银行消息平台主管 | 客户选型后 6 周 | DEMO 用可靠 HTTP Dispatcher；生产切 HA MQ/CDC 并按条件启用 Flink。**未决策前不安装 Kafka/Flink** |
| DEC-04 | Session/日志/Trace 的 1 年留存与删除审批 | OPEN | 是 | 安全/合规主管 + 数据治理 | 投产前 4 周 | 留存策略与销毁审批见 `retention-capacity-template.md`；DEMO 不做长期留存演练 |
| DEC-05 | Prompt/Response/Graph State 脱敏白名单安全评审 | OPEN | 是 | 安全/合规主管 | 投产前 4 周 | DEMO 默认 `include-prompt=false`，且 Collector `transform/redact` 删除敏感属性；生产前需对白名单字段做正式安全评审 |
| DEC-06 | 外部评测系统 EvaluationLabelEvent 接入（QLT-025 验证） | OPEN | 否（影响 QLT 指标） | AI 质量主管 + 评测系统 Owner | 投产后 8 周 | QLT-025 等评测类指标在 DEMO 中 `status=WAITING_SOURCE`，UI 显式"待外部评测数据"badge，不伪算数值 |
| DEC-07 | 交易/业务系统 ExternalBusinessEvent 接入（BUS-020 对账） | OPEN | 否（影响业务类指标） | 业务系统 Owner + 数据平台 | 投产后 8 周 | BUS 类外部事件指标在 DEMO 中 `status=WAITING_EXTERNAL`，待业务系统接入后对账 |
| DEC-08 | Collector/Redis/指标源故障演练（客户环境） | OPEN | 是 | SRE + 银行运维 | 投产前 2 周 | DEMO 已在单机环境验证降级矩阵（MET-013/016、SES-016/017）；客户环境需复演 HA 切换、RPO/RTO 对账 |
| DEC-09 | 告警通知渠道、值班组、Runbook 演练 | OPEN | 是 | SRE + 安全运营 | 投产前 2 周 | DEMO 仅产出告警规则（alert-rules.yml，3 条）；通知渠道/值班 rotation/Runbook 演练须在客户环境完成 |

## 已完成的 DEMO 侧准备（不替代生产决策）

- 版本锁：`docs/specs/observability-version-lock.md` 已记录 Spring Boot 3.5.5、Spring AI 1.1.2、SAA Graph 1.1.2.0/Agent 1.1.2.2、Micrometer 1.15.3、OTel API 1.49.0、Java Agent 2.28.1、Collector 0.156.0、Prometheus 3.13、Node 24.16、Vitest 4.1.10。
- 安全基线：`application.yml` 已无硬编码模型 API Key fallback；`ObservabilityProperties` 默认 `include-prompt/include-completion/include-graph-state=false`；生产 profile 显式开启敏感内容需审批（CFG-002）。
- Collector 权威 pipeline：`memory_limiter` 首位、无 `tail_sampling`、`transform/redact` 删除 `gen_ai.prompt/completion`、`ai.io.prompt/response`、`rag.query`、`exception.message`、`ai.agent.graph.state` 及 password/secret/api_key/auth 正则匹配键。
- 指标治理：84 项 catalog 唯一 ID、6 个灰色 LOW 优先级、24 个 WAITING_* 状态显式标记、BUS-019→QLT-011 别名、RUN-011/012 用 `gen_ai.token.type` 区分。
- 故障降级：Redis `CachedMetricQueryService` 已加 `op-timeout`（默认 250ms）有界超时 + 30s 失败冷却；Collector/Prometheus 故障不阻断 Session Outbox 与权威 SQL 查询。
- UI 安全：5 个 canary 在 Span/Metric Tag/普通日志/HTTP transport 中静态扫描零命中；前端 `maskSensitiveText` 浏览器侧兜底脱敏。

## 不得宣称的事项

- DEMO 用 H2 + 单机 Prometheus + 单机 Redis，不等同于生产 HA、信创数据库、权限/KMS、一年留存和灾备通过。
- Kafka/Flink 在 DEC-03 决策前不安装、不启用。
- QLT-025/外部评测类指标在 DEC-06 接入前不允许数值化呈现。
