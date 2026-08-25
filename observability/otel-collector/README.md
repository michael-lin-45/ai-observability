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
