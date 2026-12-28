# Prometheus 热指标层（可替换）

一期 DEMO 推荐 Prometheus 3.13.2 LTS。官方 Windows archive SHA-256 为
`ebd97831d80be097eed54af257816ca7fa93cc67682bdcf94d44057b17cde6ad`。它只负责短周期查询、标准化窗口计算和告警；
`metric_fact`/生产 Kafka-Flink-信创 DB 才是统计与审计权威源，禁止依赖 remote-write 做兜底归档。

本机启动（PowerShell）：

```powershell
.\runtime\prometheus.exe `
  --config.file=.\prometheus.yml `
  --web.listen-address=127.0.0.1:9091 `
  --storage.tsdb.path=.\data `
  --storage.tsdb.retention.time=24h
```

校验：

```powershell
.\runtime\promtool.exe check config .\prometheus.yml
.\runtime\promtool.exe test rules .\rule-tests.yml
```

不使用 Prometheus 时设置 `OBS_METRIC_QUERY_SOURCE=sql`；应用、会话、Trace 和权威指标写入路径均无需修改。

`runtime/` 和 `data/` 是本机资产，不提交 Git。生产必须改用受管 HA Prometheus/Thanos/Mimir，
或完全使用 SQL/Flink 查询 adapter；不得把本目录的单机 TSDB 当作生产权威存储。

REL-018 的权威查询使用同一授权范围内的 OTLP 开始和失败原始计数。Prometheus 规则用于采集诊断，活跃的计数序列都需要具有窗口左侧样本。缺少失败计数序列或其基线时，诊断规则保持空窗。
