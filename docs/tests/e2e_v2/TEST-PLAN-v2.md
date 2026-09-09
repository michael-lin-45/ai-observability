# 可观测平台 E2E 测试计划 v2（按模块）

> 版本: v2.0 | 日期: 2026-08-28 | 执行脚本: `test/e2e_v2/e2e_v2.py`
> 前置: 全栈 5 组件在线（Agent:8080 / backend:9090 / frontend:8765 / prometheus:9091 / collector:4317-18）
> **数据真实性红线（所有用例通用断言）**:
> - 禁止占位假值: `p50Latency==1000.0 且 p95Latency==1000.0`（直方图空桶 bug 已修复，出现即 FAIL）
> - 禁止 unknown 污染: AI 洞察 llm 维度不得出现 `model=unknown`；agent 维度不得出现模型名行
> - 禁止误导性 0 值: 会话时长 0 应显示 `<1s`（秒级精度语义）
> - 兜底透明: realtime VO 的 `fallbackMetrics` 必须如实列出兜底字段

## M1 大屏（DashboardPage）

| 用例 | 断言 |
|---|---|
| M1-01 realtime 接口可用 | GET /metrics/realtime 200，耗时 < 3s（预热后） |
| M1-02 请求计数真实 | requestCount > 0（种子数据后） |
| M1-03 意图分布非空 | intentDistribution 至少含 CHAT/BILL/TRANSFER/WEALTH 之一且值 > 0 |
| M1-04 分位值非假值 | NOT (p50==p95==1000.0)；ttftP50 > 0 |
| M1-05 兜底透明 | fallbackMetrics 为数组；出现即代表该字段为兜底值（前端应有角标） |
| M1-06 Agent 调用计数 | l0Calls > 0 且 l1Calls > 0（L2 视场景） |

## M2 会话（SessionViewerPage）

| 用例 | 断言 |
|---|---|
| M2-01 列表可查 | GET /sessions?page=0&size=20 → 200, totalElements ≥ 30 |
| M2-02 种子会话在列 | content 中存在 biz- 前缀 sessionId ≥ 25 个 |
| M2-03 行数据完整 | 每行: sessionId 非空、turnCount ≥ 1、status ∈ {completed,interrupted,active} |
| M2-04 时长无 0ms 误导 | duration==0 的行在前端显示 `<1s`（秒级精度语义），禁止 "0ms" 字样 |
| M2-05 详情轮次一致 | GET /sessions/{id} 的 turns 数 == 列表 turnCount |
| M2-06 满意度独立 | 对会话 A 提交 👍 后，会话 B 的评价按钮仍可点（前端 state 按 sessionId 隔离） |
| M2-07 满意度落库 | POST /ai/satisfaction 后 GET 详情，satisfactionRating 变更 |

## M3 Trace（TraceExplorerPage）

| 用例 | 断言 |
|---|---|
| M3-01 列表可查 | GET /traces 200, totalElements > 0 |
| M3-02 详情结构 | GET /traces/{id}: spanTree 非空、waterfallSpans 非空、ioInput/ioOutput 存在 |
| M3-03 治理报文可见 | 新近 trace 的 GEN_AI span ioPrompt 非空（include-prompt=true 治理通道） |
| M3-04 耗时字段真实 | durationMs > 0；ttftMs ≥ 0 |
| M3-05 模型名正确 | GEN_AI span 名称/属性含当前模型名（qwen3.5-flash-2026-02-23），无旧模型残留于新增数据 |

## M4 日志（LogViewerPage）

| 用例 | 断言 |
|---|---|
| M4-01 列表可查 | GET /logs 200 |
| M4-02 traceId 关联 | 用 M3 的 traceId 过滤 /logs?traceId= → 命中 ≥ 0（有日志则校验字段完整） |

## M5 AI 洞察（AIInsightsPage 七 TAB）

| 用例 | 断言 |
|---|---|
| M5-01 Agent 性能-模型 TAB | GET /ai/agent-performance?dimension=llm: 无 model=unknown 行；含 qwen3.5-flash-2026-02-23 |
| M5-02 Agent 性能-Agent TAB | dimension=agent: 行名 ∈ {L0,L1,L2,ChatService,DomainRouter,SubGraphRouter,ContextRouter}，无模型名行 |
| M5-03 转化漏斗单调 | 五阶段 count 单调不增: 进入≥意图≥业务路由≥业务执行≥业务完成，且 路由>0 |
| M5-04 意图混淆矩阵 | GET /ai/confusion-matrix 200 且含 8 个意图码 |
| M5-05 Token 成本 | GET /ai/token-cost 200 |
| M5-06 工具统计 | GET /ai/tool-stats 200 |
| M5-07 满意度数据 | GET /ai/satisfaction 200 |

## M6 指标（MetricsMonitorPage）

| 用例 | 断言 |
|---|---|
| M6-01 字典完整 | GET /metrics/catalog ≥ 78 项 |
| M6-02 实时映射有值 | 9 项已接线指标（RUN-002/004/011/012, AGT-001, USG-002, REL-005, QLT-003, BUS-001）value 非 null |
| M6-03 未接线诚实标注 | 未接线项 status 标"待接入"且 value 为空（数据诚实设计） |
| M6-04 Prometheus 数据源 | GET :9091/api/v1/label/__name__/values 含 workbuddy_* ≥ 100 个 |

## M7 告警（AlertRulesPage）

| 用例 | 断言 |
|---|---|
| M7-01 规则列表 | GET /alerts/rules 200 |
| M7-02 事件列表 | GET /alerts/events 200 |

## M8 基础与治理

| 用例 | 断言 |
|---|---|
| M8-01 模型生效 | 启动日志 ModelConfig model=当前配置模型；chat 正常返回 |
| M8-02 health 全绿 | backend /health、collector :13133/health、prometheus :9091/-/ready |
| M8-03 设置聚合 | GET /api/v1/settings 200 且含 collection+storage |
