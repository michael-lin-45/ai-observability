# Redis 弹性缓存与降级契约

版本：v1.0（2026-08-25）

适用：一期 DEMO、无 Prometheus 降级、生产 HA 方案评审

## 1. 定位

Redis 仅是受治理指标查询的短周期加速层，不是指标、Session、Trace、日志或审计数据的权威来源。权威指标仍写入 `metric_fact`；Prometheus 不可用时仍可查询 SQL，Redis 不可用时不得改变查询结果的正确性。

```text
UI / Alert / Insight
        |
        v
CachedMetricQueryService -- hit --> Redis（可丢、短 TTL）
        |
        +-- miss / Redis down --> PrometheusMetricQueryAdapter
                                      |
                                      +-- unavailable / waiting --> SqlMetricQueryAdapter
                                                                        |
                                                                        v
                                                                 metric_fact（权威）
```

## 2. 缓存契约

- Redis key：`${namespace}:metrics:query:${sha256(query)}`；query 摘要覆盖稳定指标 ID、规范名、起止时间、窗口和按 key 排序的标签。
- 未显式提交 `to` 的滚动查询按 `default-window-alignment` 向下取整，同一轮询周期复用同一 key；显式历史起止时间保持精确。
- key 中不得出现模型、用户、会话、Prompt 或标签明文；缓存 Value 仍按遥测数据安全等级管理。
- 默认 TTL 为 1 分钟，单条最大 256 KiB；均可通过环境变量覆盖。
- 只缓存带非空数据点、`sourceUpdatedAt` 且状态为 `FRESH`/`STALE` 的结果。
- `WAITING_SOURCE`、`NOT_IMPLEMENTED`、`UNAVAILABLE` 和空结果不缓存，避免短期故障或待外部接入状态被固化。
- 命中后重新按当前时间计算 `freshnessSeconds`；过新鲜度阈值自动转为 `STALE`，不得把旧值伪装成实时值。
- 返回 `source=redis-cache`，上层可以明确显示数据来源；底层原始来源仍由下一次未命中查询重新判定。
- Redis 连接、反序列化或写入失败均旁路缓存，不吞掉 Prometheus/SQL 查询异常，也不使权威写入失败。
- Redis 读失败后，本次请求不再尝试写入，并在本机进入短暂冷却；冷却期查询直接访问真实数据源，避免每次请求重复叠加连接超时。
- 同一 backend 实例内、同一 query key 的并发 miss 使用 single-flight，只允许一个源查询和一次回填；这不是跨实例分布式锁。

## 3. 配置与隔离

| 配置 | DEMO 默认 | 生产要求 |
|---|---|---|
| `OBS_REDIS_DATABASE` | `6` | 使用银行统一分配的实例/逻辑库，不得默认共用业务 DB 0 |
| `OBS_REDIS_NAMESPACE` | `workbuddy:obs:v1:demo` | 至少包含产品、环境、版本；蓝绿环境分别命名 |
| `OBS_METRIC_CACHE_ENABLED` | `true` | 客户拒绝 Redis 或故障演练时可设为 `false`，Bean 不装配 |
| `OBS_METRIC_CACHE_TTL` | `PT1M` | 按查询频率与新鲜度 SLO 评审 |
| `OBS_METRIC_CACHE_WINDOW_ALIGNMENT` | `PT1M` | 一般与 TTL/recording rule 周期一致，避免轮询 key 爆炸 |
| `OBS_METRIC_CACHE_FAILURE_COOLDOWN` | `PT30S` | 结合 Redis 故障恢复时间和源查询容量评审 |
| `OBS_METRIC_CACHE_MAX_ENTRY_BYTES` | `262144` | 结合 Redis 内存配额、淘汰策略和大 key 标准评审 |
| `OBS_REDIS_CONNECT_TIMEOUT` | `250ms` | 首次建连上限；必须独立配置，不能依赖 Lettuce 默认值 |
| `OBS_REDIS_TIMEOUT` | `250ms` | Redis 命令上限；必须显著小于接口超时预算 |

生产 Redis 应采用客户批准的 HA 形态、TLS/认证、ACL、审计和容量告警。缓存、旧实时指标、Trace/Log 最近列表和告警抑制统一经 `ObservabilityRedisKeys` 生成，不能出现旁路的硬编码 `obs:*`。缓存 key 版本升级时通过 namespace 切换，不执行全库删除。不得使用 `KEYS *` 作为业务查询或清理方式。

## 4. 故障矩阵

| Redis | Prometheus | SQL/MetricFact | 返回行为 |
|---|---|---|---|
| 命中且新鲜 | 任意 | 任意 | 返回 `FRESH / redis-cache` |
| 命中但过期 | 任意 | 任意 | 返回 `STALE / redis-cache`，UI 必须显示陈旧状态 |
| 未命中/故障 | 正常 | 正常 | 返回 Prometheus，并 best-effort 回填缓存 |
| 未命中/故障 | 故障/待源 | 正常 | 返回 `sql-fallback`，并 best-effort 回填缓存 |
| 未命中/故障 | 故障 | 故障 | 返回明确不可用/上游错误，禁止伪造 0 |

## 5. 旧 Redis 快照兼容层

`RedisH2SyncService` 暂时保留，仅为现有 `getRealtime()` 大屏旧接口提供迁移期兼容，不属于新的受治理查询链路。它不能替代 `metric_fact`，也不能被视为生产审计归档。

待 Task 10 前台全部切换到稳定 ID 的 `/api/v1/metrics/query` 并完成同屏口径验收后，再通过独立配置默认关闭该同步服务；删除前必须确认告警、AI 洞察和历史趋势没有依赖旧 snapshot 表。

## 6. 验证要求

- cache miss：调用数据源并按 TTL 写入版本化 key；
- cache hit：不调用数据源，来源标记为 `redis-cache`；
- 陈旧缓存：重新计算新鲜度并返回 `STALE`；
- Redis 读写故障：仍返回 Prometheus 或 SQL 的真实结果；
- 默认滚动轮询：同一对齐周期命中相同 query key；
- 黑洞式故障：读失败后跳过写并进入冷却，不在每次请求叠加两次超时；
- 并发 miss：同一 backend 实例只执行一次源查询；
- 等待外部接入/不可用结果：不得写缓存；
- key 命名空间：指标、Trace/Log 与告警抑制均不得回退到无环境隔离的 `obs:*` 或共享 DB 0。

这些是 Task 8 的聚焦验收项，不等于一期完整《测试报告》。
