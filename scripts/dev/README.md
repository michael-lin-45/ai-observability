# 联合启动的观测默认配置

[scripts/dev/observation.defaults](./observation.defaults) 随可观测仓版本管理。使用[联合工作区](../split/README.md)的 start-all.ps1、start-all.sh，或使用 test/card_a 的 stack.py、services.py 时，直接读取这份文件。新工作树无需复制导出开关。独立启动业务 JAR、专项测试和外部部署脚本不自动读取此文件。

每行使用「作用域 空格 变量名=值」。all 为通用设置，spring、jw、rag、card 分别对应 Spring AI、Jiuwen 工作流、共享检索和信用卡服务。文件只放非敏感默认值，不写凭据。@http@ 代表采集器的 OTLP HTTP 根地址。start-all 从 OTEL_HTTP_PORT 读取端口，Jiuwen 图追踪另用 OTEL_GRPC_PORT。不要把 HTTP 日志发到 gRPC 端口。

- Spring AI 用 otel 日志配置和 Micrometer 业务指标，关闭 Java Agent 对 Micrometer 的重复桥接。
- Jiuwen 同时加载日志组件、开启工作流日志、原生指标和服务端轮次观测。仅设置通用日志导出开关无法启用工作流日志。模型指标和图追踪使用启动器已有的应用参数。
- 信用卡用应用日志，关闭重复的 Java Agent 日志桥接。四域通过 CARD_USAGE_RECEIPT 向网关独立上报推理状态和可核实的用量。权益域已有的详细回执优先。
- Python 联调入口 spring、jw、rag 传入 OTEL_EXPORTER_OTLP_ENDPOINT 即加载默认值。专项测试可以显式覆盖。新增启动器应复用 observation_environment，避免复制环境变量清单。

## 验证

在可观测仓根目录运行以下命令。

~~~powershell
pwsh.exe -NoProfile -File test/split/launch-env.tests.ps1
python -B test/card_a/test_observation_defaults.py
python test/split/suite.py check --app ../service-app-demo
~~~

运行验证时，分别发起账户查询、产品解读和信用卡各域请求。固定同一个起止时间和账号，核对日志查询的各系统条数与授权汇总。核对大屏 AGT-002 的样本数、成功数及新请求对应的 Trace。若日志为空，检查日志组件和 Collector 日志管线。若轮次指标为空，检查网关回执与结算记录。TTFT 还需有效流式样本及完成采样的时间桶。不要将缺失样本填为零。

## 模型直连与范围回归

观测联合启动的业务进程默认清除 HTTP、HTTPS、ALL 代理并设置 NO_PROXY 和 JVM 直连选项。该设置作用于业务子进程的全部出站请求，包括模型与 ES。不更改操作系统代理，不改变应用自身显式指定的反向代理路由。模型密钥仍由接入环境传入。

统一后台使用独立的 JVM 参数，避免继承演示进程的小堆和串行垃圾回收配置。跨系统测试参见[授权系统切换基线](../../test/scope_switch/README.md)。
