# Prometheus 热层与 Metric Fact 查询契约

版本：v1.0（2026-08-25）
适用：一期 DEMO、无 Prometheus 降级、生产 HA 方案评审

## 1. 结论与边界

Prometheus 是一期默认推荐的**可替换热指标层**，用于 5 分钟滚动窗口、Histogram P50/P95/P99、短周期趋势和告警。它不是算力统计、审计举证或一年留存的权威数据源。

权威链路与热链路并行：

```text
应用 Micrometer / Spring AI Observation
              |
              v OTLP
      OpenTelemetry Collector
          |                |
          |                +--> Prometheus exporter :9464 --> Prometheus :9091
          |                                             (热查询/告警，可替换)
          v OTLP/HTTP
 observability backend --> MetricIngestPort --> metric_fact / 生产信创 DB
                                      (权威事实，不依赖 remote-write)
```

Session、Trace、日志、Payload 和业务事件均不以 Prometheus 为存储；Session 继续采用事务 Outbox/事件事实流。

## 2. 稳定接口

业务层只认识以下端口，不认识 PromQL：

- `MetricIngestPort.ingest(MetricObservation)`：按 SHA-256 `fingerprint` 原子幂等写权威事实，返回 `INSERTED`/`DUPLICATE`；
- `MetricQueryPort.query(MetricQuery)`：Prometheus 与 SQL 实现返回同一契约；
- `GET /api/v1/metrics/query`：参数为 `metricId`、`from`、`to`、`step`，维度使用 `tag.<name>=<value>`；`canonicalName` 仅为兼容参数且必须与目录一致；
- `OBS_METRIC_QUERY_SOURCE=prometheus|sql`：切换查询源，不改变采集、UI 或告警上层接口。

返回必须包含：

- 稳定 `metricId` 与 `canonicalName`；
- `window`、时序点、value/count/sum/P50/P95/P99；
- `status`：`FRESH`、`STALE`、`WAITING_SOURCE`、`NOT_IMPLEMENTED`、`UNAVAILABLE`；
- `sourceUpdatedAt`、`freshnessSeconds` 和 `source`。

`WAITING_SOURCE`、`NOT_IMPLEMENTED` 或 `UNAVAILABLE` 不得被转换为数值 0。

## 3. OTLP 到权威事实

应用侧受治理 Recorder 自动增加两个内部低基数标签：

- `ai.metric.id=<指标字典稳定 ID>`；
- `ai.metric.kind=counter|gauge|timer|distribution_summary`。

调用方不能传入或覆盖这两个标签。Collector 会把标签规范化为 `ai_metric_id` 和 `ai_metric_kind`，供 recording rule 使用；写入 `metric_fact` 时移除这些内部标签，`metric_id` 使用独立列保存。

后端再次加载同一份生成目录并 fail-closed 校验 ID、canonical name、Instrument、单位、固定标签和允许标签。未知 ID、ID/名称冲突和 Instrument 冲突不得进入权威事实；非白名单 datapoint attribute 直接丢弃。目录状态为 `WAITING_EXTERNAL` 或 `WAITING_EVALUATION` 的指标禁止通过实时 OTLP 写成 `FRESH`，其数据只能由后续外部评测/业务结果适配器按专用契约接入。查询窗口一期只开放 5m，单次范围上限 24h，禁止浏览器构造 PromQL 或无界 SQL 查询。

OTLP Histogram 按 `Metric.unit` 到目录单位做显式转换：`s -> ms`，不再依赖名称后缀猜测，因此 RUN-004 `time_to_first_chunk` 与 RUN-005 都正确换算。权威层保存原始 OTLP temporality、累计 epoch、bucket counts 和 bounds；`agg_window=raw` 表示原始事实，不把进程 uptime 伪装成 1m/5m 窗口。

SQL adapter 查询时按标签序列重建 5m 滚动窗口：DELTA 直接求和；CUMULATIVE 计算相邻样本差并识别进程重启/计数器回零；Histogram 先合并 bucket delta，再计算 count/sum/平均值和 P50/P95/P99。这样无 Prometheus 模式与 Prometheus `increase/rate/histogram_quantile` 使用同类统计语义。

权威事实必须先于旧 Redis/H2 兼容副作用写入。后端先遍历整批 OTLP datapoint 写入 `metric_fact`，任一权威写失败都会在产生兼容副作用前向 `/v1/metrics` 传播 5xx，由 Collector 有界重试；先前已成功的事实依靠 datapoint fingerprint 返回 `DUPLICATE`，重试可继续补齐后续事实。

整批权威写完成后，后端对序列化 OTLP 批次只计算 SHA-256（不保存原始 Payload），并以 `metric_ingest_batch.fingerprint` 唯一键竞争一次兼容写资格。只有首次 claim 才更新 Redis 和旧 `metrics_agg`；响应丢失或部分成功后的重复导出不会再次累计旧计数。该闸门提供的是非权威兼容链路的 **at-most-once**，不是跨 Redis/SQL 的分布式事务：claim 后若进程崩溃，旧缓存可能少写，但权威 `metric_fact` 不受影响，查询可回退 SQL。批次 claim 可在超过 Collector 最大重试/排队周期并保留安全裕量后清理，生产保留策略必须配置化。

暂未映射稳定 ID 的原生指标仍可进入旧兼容表和 Prometheus，但不会伪造 `metric_fact.metric_id`。需要纳入正式口径时，必须先在指标目录建立 ID/语义映射。

## 4. metric_fact 逻辑模型

关键字段：

| 字段 | 说明 |
|---|---|
| `fingerprint` | 事实唯一键，防 Collector 重试导致重复 |
| `metric_id` / `canonical_name` | 指标治理标识与物理序列名 |
| `window_start` / `window_end` / `agg_window` | OTLP 累计 epoch、观测时刻与 `raw` 事实标识 |
| `metric_value` / `sample_count` / `sample_sum` | 基础统计 |
| `p50` / `p95` / `p99` | Histogram 分位数 |
| `instrument_type` / `temporality` | Counter/Gauge/Timer/Distribution 与 DELTA/CUMULATIVE/GAUGE |
| `bucket_counts_json` / `explicit_bounds_json` | 可重算跨窗口分位数的原始 Histogram 事实 |
| `tags_json` | 可移植文本；不依赖 MySQL/PG JSON 类型 |
| `source` / `status` / `observed_at` / `ingested_at` | 来源、状态和新鲜度证据 |

`metric_ingest_batch` 只保存 64 位批次 SHA-256 与 `claimed_at`，用于旧兼容链路幂等；不存 Prompt、Response、Graph State、标签明文或 OTLP 原文，也不是指标审计事实表。

当前 `schema.sql` 明确是 DEMO H2 DDL，其中 `AUTO_INCREMENT`、`CLOB`、`IF NOT EXISTS` 不是跨库承诺。生产替换国产数据库时，JPA Repository/SQL adapter 是方言边界；目标信创数据库确定后必须提供该数据库专用迁移脚本、并发唯一键测试和执行计划基线。未选定目标数据库前，此项保持生产准入待决策，不能以 H2 测试宣称国产数据库兼容。若由 Flink 预聚合，可写入同一逻辑模型或提供等价 `MetricQueryPort`。

## 5. Prometheus 记录规则

一期规则输出统一物理名：

```text
workbuddy:metric:window_value{
  metric_id="RUN-005",
  window="5m",
  statistic="value|count|sum|p50|p95|p99",
  instrument="timer"
}
```

规则基于 `ai_metric_kind` 区分仪表类型：

- Timer：rate/increase + `histogram_quantile`，最终统一为毫秒；
- Counter：5m increase；
- Gauge：当前聚合值；
- DistributionSummary：平均值和 P95，不做毫秒换算。

Prometheus adapter 只允许稳定 ID、窗口和已校验标签，负责生成固定模板 PromQL；浏览器不能提交任意 PromQL。

## 6. 运行模式

| 模式 | 默认查询 | 权威写入 | 适用 |
|---|---|---|---|
| `demo-prom` | Prometheus，故障时 SQL fallback | H2 `metric_fact` | 快速验证 84 项采集/计算/展示契约 |
| `demo-sql` | SQL | H2 `metric_fact` | 客户明确拒绝 Prometheus |
| `prod-ha` | HA Prometheus/Thanos/Mimir 或 SQL/Flink adapter | Kafka/Flink/信创 DB | 全量生产与一年留存 |

本地 Prometheus 必须绑定 `127.0.0.1:9091`、保留 24 小时并视为可丢热缓存。生产不得沿用单机 TSDB；Prometheus 路线需采用客户批准的 HA 形态，否则切换 SQL/Flink adapter。

DEMO backend 默认同样绑定 `127.0.0.1`，以限制绕过 Collector 直接提交未脱敏 OTLP 的入口。生产跨主机部署必须显式配置监听地址，并由银行基础设施提供防火墙白名单和 mTLS/网关认证；不得直接暴露 `/v1/*` 到普通业务网或公网。

## 7. 已验证证据

- Prometheus 3.13.2 LTS archive SHA-256：`ebd97831d80be097eed54af257816ca7fa93cc67682bdcf94d44057b17cde6ad`；
- `promtool check config`：10 条 recording rules、3 条 alerts 通过；
- `promtool test rules`：平均耗时、5m count、P95 数值用例通过；
- Collector 0.156.0 三份配置 `validate` 通过；
- 真实 OTLP 探针确认 exporter 输出 `_seconds_bucket/_sum/_count`，并保留规范化 `ai_metric_id`、`ai_metric_kind`；
- Java adapter contract、HTTP matrix 解析、DEMO H2 DDL 幂等、datapoint/batch fingerprint 唯一约束测试通过；
- 长时间运行的 CUMULATIVE Counter、Histogram bucket delta、重启回零、RUN-004 秒到毫秒、datapoint/批次并发重复写、整批部分失败重试不重复兼容副作用、外部指标在有/无 `ai.metric.id` 时均拒绝实时写入，都有固定数据测试；
- Prometheus 多模型同一时刻的序列按完整业务标签隔离，不再互相覆盖。

以上是 Task 7 的聚焦证据，不等于一期全量《测试报告》；完整 E2E、故障演练和 UI 截图验收仍须在最终测试阶段执行。
