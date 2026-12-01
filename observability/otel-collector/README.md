# OpenTelemetry Collector Contrib 0.156.0

本目录使用已实测的 `otelcol-contrib` 0.156.0。二进制受 `.gitignore` 管理，不提交到 Git；版本和 SHA-256 见 `docs/specs/observability-version-lock.md`。

配置文件：

- `config.yaml`：默认本地配置；
- `config-demo.yaml`：一期 `demo-prom` 明确配置；
- `config-prod-ha.example.yaml`：生产轮廓示例，必须由银行环境覆盖 endpoint、安全和容量参数。

验证：

```powershell
.\otelcol-contrib.exe --version
.\otelcol-contrib.exe validate --config config-demo.yaml
```

权威 Trace/Metric/Log pipeline 不使用 tail sampling。Session/业务审计事件不经过 Collector，而由事务 Outbox 可靠传输。


## DELTA 指标与 Prometheus 累计支路

`config.yaml` 与 `config-demo.yaml` 将 metrics 分成两个支路：后端 JSON 支路沿原掩码、资源处理与批处理保存来源 temporality；Prometheus 支路额外使用 `deltatocumulative/prometheus`，把 DELTA 转为累计后再导出。原 CUMULATIVE 与 GAUGE 不重复累加，traces/logs、安全设置及全部业务源接收范围保持原配置。

部署前置是二进制必须包含 `deltatocumulative` processor。已验证版本为本目录锁定的 `otelcol-contrib 0.156.0`（该组件 metrics 为 Alpha），可用 `otelcol-contrib.exe components` 核组件，再按上方命令 validate。缺组件的发行版不能直接使用此配置；这里不自动安装、升级或替换二进制。默认本地入口使用 `config.yaml`；`p10-dual-stack-window.ps1` 未显式传 `CollectorConfig` 时使用 `config-demo.yaml`。

该 processor 的状态在内存，默认无样本5分钟后淘汰；Collector 重启或淘汰会出现流重置边界，不能据此承诺持久累计。JSON 后端的 DELTA 事实保持原合同。`config-prod-ha.example.yaml` 及其它专题配置未随本次修改，须按各自部署拓扑单独核定，不能用本机恢复配置覆盖。

## 1119 手工栈的 Spring 工具计数

手工启动器在 `config-demo.yaml` 后加载 `config-demo-spring-tool-metrics.yaml`。其中的 `127.0.0.1:4319/v1/metrics` 只接收 Spring Javaagent 的 `ai.tool.execution.total`，并校验 scope `mobilebank.spring.tool-execution`、系统 `mbank-demo` 与生产者 `mobile-ai-bank-agent`。后端 JSON 保留原聚合时态和整数计数，Prometheus 使用独立的累计支路。Spring Micrometer 继续通过 `4318` 发送业务指标。

```powershell
.\otelcol-contrib.exe validate --config config-demo.yaml --config config-demo-spring-tool-metrics.yaml
```
