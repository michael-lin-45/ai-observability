# 可观测 DEMO 运行手册

## 启动顺序

1. 启动 `observability/backend`，默认端口 `9090`。
2. 启动 `observability/frontend`，默认端口 `8765`。
3. 试点使用 Prometheus 时执行 `scripts/run-demo-prom.ps1`；不使用 Prometheus 时执行 `scripts/run-demo-sql.ps1` 并将 `OBS_PROMETHEUS_ENABLED=false`、`OBS_METRICS_SOURCE=sql` 注入后端。
4. 执行 `scripts/verify-observability.ps1` 检查健康、会话、Trace、告警、AI 洞察和前台入口。

## 故障处置

- Redis 不可用：查询侧自动降级到 SQL；不要把 Redis 当作会话权威存储。`CachedMetricQueryService` 已对单次 Redis 读/写加上 `observability.metrics.cache.op-timeout`（默认 250ms）的有界超时，即便 OS TCP SYN 重传不受 connect-timeout 约束（如 Windows 黑洞 IP）也能快速降级，并触发 30s 失败冷却窗口，期间后续请求直接走 source。
- Collector 不可用：应用继续写入 Session/Event Outbox；恢复后按事件 ID 幂等重放。
- Prometheus 不可用：Trace、Session、日志和权威指标仍从 SQL/事件链路读取；Prometheus 只承担热监控旁路。`OBS_METRIC_QUERY_SOURCE=sql` 切换到 `demo-sql` profile 后无需重启应用代码。
- 发现完整 Prompt/Response 进入 Span：立即停用相关 Listener 配置，检查白名单和脱敏审计日志。

## 数据边界

Session Replay、业务事件和审计日志走持久化事件平面；OTLP Trace/Metrics/Logs 走 telemetry 平面。采样只影响分析副本，不影响审计留底。
