# M1 双写者趋势运行说明

本轮 M1 的趋势入口为后端制品内的已提交事实窗口。选择下列三份配置作为一组。不要与通用演示脚本混用，通用脚本仍会启动原始指标扇出。所有进程绑定回环地址。使用独立运行目录、全新已初始化的固定批库和空的 Prometheus 数据目录，禁止沿用旧趋势存储。

1. 平台使用 application-m1-committed.yml，设置 SPRING_PROFILES_ACTIVE=m1-committed，SERVER_ADDRESS 和 MANAGEMENT_SERVER_ADDRESS 为 127.0.0.1，端口分别为 19860、19861。按原平台流程登记两域服务及同名生产者。OBS_INGEST_SYSTEMS 显式列出两域，OBS_INGEST_WRITERS 逐项填写后台写者凭据的小写 SHA-256 摘要、系统、生产者，字段用冒号分隔，项用逗号分隔。共享采集身份不得复用于绑定身份。禁止在此库上关闭固定批准入后继续写入。
2. Collector 0.156.0 加载 ../otel-collector/config-m1-committed.yaml。给两个 OTLP HTTP 入口 19870、19871 分配独立 EDGE_A、EDGE_B，向后端分别使用 WRITER_A、WRITER_B。每个入口只转发指标，Trace 和日志走平台原有受限接口。启动前用同一进程环境执行 otelcol-contrib validate。禁用内部队列与重试，传输失败必须回查发送账。Collector 成功响应不会逐点传递后端部分拒收信息。
3. 后端另设 OBS_TREND_CREDENTIAL。将同值注入受限运行目录的 m1-scrape.credential，仅给负责抓取的账号读权限。所有凭据独立使用至少 32 个随机字节，可编码为十六进制。禁止把凭据放进仓库或启动参数。Prometheus 3.14.0 以该目录的 prometheus-m1-committed.yml 启动，同目录放 recording-m1-committed.yml，监听 127.0.0.1:19864。只抓取 127.0.0.1:19872/metrics。监控面及 TSDB 必须保持隔离。
4. 核查 up、workbuddy:committed:points、workbuddy:metric:window_value 以及平台授权查询 source。只在 source 为 prometheus 时判热路通过。相同窗口的重复抓取不能相加。暂停抓取时等待至少一个抓取及一个评估周期确认规则不再发布。既有历史时序不会被抹除。若 SQL 适配器报告不可用、检测到重复标签或写者撤销，整次抓取失败。空窗无样本。
5. 回退先停本组投递和抓评，停用专用配置并撤销抓取凭据。以相同绑定及固定批准入、SQL 查询模式重启本组后端，核对事实指纹摘要、读权限和端口。保留证据，不恢复存在未准入路径的原始扇出。

该配置只覆盖 M1 四项原始指标的五分钟滚动统计，未替换生产告警、全目录、HA 或其他框架的部署。一个抓取周期有每域每指标一次 SQL 窗口读取和至多一次行数查询，需在扩容前评估读取成本。
