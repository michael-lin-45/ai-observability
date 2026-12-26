# 信用卡四域联调（里程碑 A）

本目录用于 Windows 本机合成数据演示。平台与应用工作树同级，三份业务仓由 CARD_REPOS 定位。所有进程只监听 127.0.0.1，使用 29600 至 29629 范围内的专用端口。请勿放入行内数据或输入真实身份信息。手机端问题会发送至已配置的外部模型。

## 启动前

- 按本仓要求构建 observability/backend，在 observability/frontend 和同级 service-app-demo/demo/mobile-bank-ui 运行 npm ci。后台使用 PATH 中的 Java 17。PATH 还需有 redis-server、node、Python 3.12 和 Maven。Python 依赖为 PyYAML 和 psutil。
- CARD_WORK 默认为两棵工作树同级的 run。使用独立的新目录，先建仅当前 Windows 用户可访问的 private 子目录。不要复用共享 H2、Redis、Prometheus 或已有部署目录。将 JDK 21 放在 CARD_WORK/jdk-21*/，Maven 本地库放在 CARD_WORK/m2，需有 com.h2database:h2:2.3.232。
- CARD_TOOLS 指向含 otelcol-contrib.exe、opentelemetry-javaagent.jar 和 prometheus-*/prometheus.exe 的目录。CARD_REPOS 默认为 D:/GitHub。BANK_LOCAL_CONFIG 指向受限的手机银行 application-local.yml。只读 models.domain.api-key，模型名和服务地址从同级应用仓 mobile-bank-spring-ai 的 application.yml 读取。请先核对服务地址。不要把密钥写进命令行或版本库。
- 用 JDK 21 构建三仓。中控根目录执行 mvn clean package -DskipTests，bank-life 根目录执行 mvn clean package，桩仓根目录执行 mvn clean package。使用隔离的 Maven 库时加上 "-Dmaven.repo.local=$env:CARD_WORK/m2"。需事先具备项目依赖。启动时将各仓 target 制品复制到运行区并输出 SHA-256。构建后恢复 PATH 中的 Java 17。

## 运行与复核

在本目录执行下列命令。首次启动会在独立 H2 自动建表后短暂停止本实例，注册一个系统及一个会话生产者，随后重新启动。保留 data、registered、private 和 promdata 的对应关系。登录脚本处理首次改密，密码保存在 private/admin。仅限本地开发。

```powershell
$env:PYTHONUTF8='1'
python -B stack.py platform
python -B stack.py login
python -B services.py all
```

手机端 http://127.0.0.1:29615 ，观测平台 http://127.0.0.1:29605/login ，账号 cardadmin。请使用上述 IP，网关校验浏览器来源。系统标识 credit-card-jiuwen-java。Redis 在 29601，后端在 29600，Collector HTTP 在 29608，Prometheus 在 29610，中控、权益、桩和网关依次使用 29611 至 29614。

浏览器脚本需要 PW_CORE 指向已安装的 playwright-core，可用 CARD_CHROME 指定 Chromium 可执行文件。phone 会调用真实模型并覆盖运行区最近一次的截图与 ui-turns.json。其余命令复查该次请求。等 Collector 导出、Prometheus 抓取和洞察快照更新后再检查。当前页应包含刚生成的样例，过期数据需调整查询时间窗。verify.py 使用断言，请勿开启 Python 优化模式。

```powershell
node browser.cjs phone
node browser.cjs catalog session trace logs insight
python -B verify.py
```

停止时仅操作当前运行区记录的 PID，进程创建时间不符会拒绝操作。启动前确认端口空闲。

```powershell
python -B stack.py stop phone gateway intent points-mall marketing-activities local-deal domain-mock rights mock platform-ui prometheus collector backend redis
```

### 四域配置与流式模型验证

将 CARD_BANK_LIFE_BUILD 指向已构建四域的 bank-life 工作树。CARD_BANK_LIFE_ENV 可覆盖默认的 bank-life/deployment/env.local。services.py all 默认启动四域，扩展域端口为 29626–29628，周边 Mock 为 29629。只运行权益时在启动前设 CARD_ENABLE_EXTRA_DOMAINS=false。已有本演示实例应先停止对应进程。

本地配置填入 EMBEDDING_API_KEY 和 REC_API_KEY。本演示的两个模型网关使用同一密钥。ES_PRODUCT_INDEX、ES_VECTOR_INDEX、ES_TRADITIONAL_PRODUCT_INDEX 均使用 point_products_embed_new，可按实际数据源分别覆盖。两套桩使用同一个合成用户 card_demo，余额接口返回这张演示卡的合成积分。商品、优惠和活动从配置的 ES 索引查询。测试只读业务查询。

测试模型流式输出时，在启动前设 LLM_STREAM_ENABLED=true。以下命令生成四域手机样本，并用平台读取接口校验会话、Trace、日志、指标和洞察。

```powershell
node browser.cjs domains
python -B verify_domains.py
node browser.cjs domains-obs
```

LLM_STREAM_ENABLED 只在验证流式推理时打开。扩展域仅在收到对应的真实推荐帧时展示推荐列表。可用 CARD_DOMAIN_ES_URL 和 CARD_DOMAIN_FIXTURE_EMBEDDING_URL 指向本地联调桩，后者启用时使用合成向量并关闭本地优惠的专用推荐模型。SenseNova 正文模型仍使用原有接入。切换已有进程前停止本演示的对应进程。

从指标目录打开 RUN-004 详情，可以查看含 business_type 标签的时序最新值和 P95。四域都提供整轮 LLM Token 回执、业务图定义和执行证据。积分余额纯查询完整执行且没有模型调用时记录 0。在 Trace 的 GEN_AI 节点核对 gen_ai.client.operation.time_to_first_chunk（毫秒）。时序按窗口聚合，逐调用值以 Span 为准。

### 积分商城向量召回回归

启用四域和 LLM_STREAM_ENABLED=true，使用演示商品 ES 索引与真实向量接口。确认没有其他积分商城请求正在运行，以便按 JVM 对账直方图增量。复用本目录已有的 CARD_WORK、CARD_TOOLS 和 PW_CORE 配置。

```powershell
python -B verify_points_vector.py
```

脚本先用真实商品索引核对「体重计」关键词为零命中，再从手机银行点击「积分商城有体重计可以用积分换吗？」并检查商品卡片。验收需在同一条 Trace 的积分商城入口下依次找到 ES 关键词查询、Embedding 和 ES 向量查询，三个调用均返回 HTTP 200。模型节点的 TTFT 样本数与时延总和必须分别等于本轮 Prometheus 直方图增量，并在指标查询中看到积分商城 RUN-004 的新数据。冷启动时，脚本先做一轮预热以建立直方图基线。

每次运行在 CARD_WORK 下新建 points-vector-* 目录，保存页面截图、直方图基线、会话和 Trace 标识及 verified.json 对账记录。报告同时记录 Trace 整体技术状态，验收要求手机入口成功并核对有效的 TTFT 样本。

### Trace 业务终态复查

信用卡四域沿用 card-gateway 的会话终态。平台从已登记的入口根 Span 取同系统、生产者、会话、轮次和 Trace 的坐标，核对持久化终态事件及物化轮次。缺事件、身份冲突、重复根或终态不一致时，业务状态保持等待来源。此投影不扩展会话内容的读取范围。技术状态按原有 Span 规则展示。

- 从手机银行点击「积分商城有体重计可以用积分换吗？」执行积分商城向量回归，Trace 详情应显示业务已完成。技术状态取实际调用结果。
- 选择同一轮商品已返回、辅助模型实际返回 HTTP 502 的 Trace。详情应同时显示业务已完成和技术状态 ERROR。展开 HTTP 调用可核对失败 Span 与 502 状态。
- 提交一条未返回商品且网关已结算为失败的积分查询。核对会话回放与 Trace 详情均为业务失败，同时保留技术状态和原始 Span。
- 用 `node browser.cjs domains` 生成四域样例，再运行 `python -B verify_domains.py`。四域各轮均需通过会话、Trace 和业务终态对账。


## 采集边界

- 各 JVM 用 Java Agent 采集 HTTP，网关透传 traceparent。中控补充调度 Span，四域在统一模型客户端记录耗时与实际 usage。启用 CARD_USAGE_RECEIPT 后，仅在模型用量完整时发送轮次用量回执。不要对未知用量填零。
- 网关汇聚中控 SSE，向手机返回含分组的完成帧和结束标记。会话摘要经 sessions/events 写入。根 Span、轮次结果日志与请求计数走 OTLP。中控、四个业务域和桩进程使用显式 OTel 应用日志，只导出 SSE 调度、请求审计、接口路径和耗时等字段，不转储标准输出。CARD_APP_LOGS 启用本机请求追踪，CARD_MOCK_ORIGIN 限制会话头只送至指定本机桩。专用 Collector 只为本系统带会话及轮次的演示服务指定唯一的会话生产者 card-gateway，保留日志来源。多生产者环境不能照搬。手机端上报页面访问、实际可见提示问、按轮渲染和主动取消。网关返回整包答案时记录首次可见内容耗时。模型首次输出时延单独由流式模型客户端采集。
- 在合成模式启用 CARD_DEMO_MODEL_IO 后，仅在权益会话上下文中采集最后一条用户消息和公开模型回答的脱敏截断预览。排除系统提示、请求头、推理字段。该开关不得在真实客户数据上使用。图节点在分支通过条件后才开始计时，覆盖外层权益工作流，不含静态全图和每个子工作流内部步骤。
- 额外计量服务端轮次耗时、请求结果、实际权益工作流启动、周边 HTTP 耗时和模型生命周期。平台根据原始操作数计算比率，不能用 Span 或历史会话填充缺失的计数。先等完整采集窗，再复查洞察和指标。
- SQLite 存轮次序号、访问与曝光标识、请求结算状态和待投递记录。会话最多尝试四次，导出结果不明确的遥测保留待查，避免计数翻倍。不能用投递成功替代平台查询。检查 private/delivery.db 的 pending 表时只读记录数，勿导出载荷。
- MOCK_DEMO_CARDS 仅为 card_demo 返回合成绑卡，权益取桩仓样例。中控外部内容安全开关关闭，权益服务安全接口指向本地桩。此演示没有验证行内数据库、生产鉴权或完整脱敏。


## 首批 22 项指标

- 仅在本机合成环境使用固定用户 card_demo。浏览器不能指定系统、生产者、用户身份、技术状态或兜底原因。访问和曝光经网关转发，成功受理的提问触发推荐问点击。客户端绘制后回执关联本轮，技术结算与用户可见结果分别入库。
- CARD_TURN_RECEIPT 仅为本机权益进程开启，传递受控枚举。缺推理回执时记录缺口，不推断已进入模型。权益查询无有效结果与未绑卡、模型匹配异常、依赖错误分别处理。传输使用原有本地待发送队列，增量计数遇到不确定响应不重放。隔离演示环境不承诺生产级可靠送达。
- 运行 python -B -m unittest test_card_events 复核去重、越权、取消与失败。用浏览器访问手机页面，点击两条推荐问，在新会话中输入包含明确转人工意图的信用卡权益问题，再在另一会话中主动停止一次。可并行发起查询查看瞬时并发。
- 等到最后一轮所在的 5 分钟窗口关闭后运行 python -B verify_metrics.py START END。参数为 UTC ISO 时间，区间应覆盖全部动作且长度为 5 分钟整数倍。脚本核对逐项查询及最新 24 小时快照，在 CARD_WORK 写出 first22.json。没有转人工正样例时 BUS-001 允许无数据，脚本会据实报告该缺口。
- 用 node browser.cjs first22 检查指标全景。它读取 first22.json，在本机选中信用卡系统并切换到全量字典，记录 22 项的显示值和状态到 first22-ui.json。页面使用最近 24 小时，固定查询区间和页面的样本总体可能不同。
- 历史复查使用 python -B verify_metrics.py START END --historical，保留已有 first22.json，另存 first22-historical.json。要求 22 项均有有限点值，可为 FRESH 或 STALE。此模式仅列出实时洞察状态，不把实时快照当作历史快照。

## 运行视图复查

本机四域启用 CARD_GRAPH_RECEIPT，通过内部事件投递外层业务定义和阶段前驱。网关按精确版本绑定运行，回执不传给手机。更新前产生的旧 Trace 保持原状。用 node browser.cjs phone 生成两轮正常权益查询，等两次 graph accepted 和 Span 到达后执行以下命令。浏览器复查第三个参数为可选的历史无定义样本，仅适用于同一结构的本机历史请求。

```powershell
python -B -m unittest test_card_graph test_card_events
python -B verify_graph.py
$turns = Get-Content "$env:CARD_WORK/ui-turns.json" -Raw | ConvertFrom-Json
node graph_views.cjs $turns[1].trace
```

verify_graph.py 可另传 ui-turns.json 文件路径，核对平台返回的图版本、执行、模型输入输出及父子关系。graph_views.cjs 在 CARD_WORK 写出按 Trace 命名的截图及全图 PNG。执行验证无需修改或补录历史。


于同一手机银行会话验收四域时，可为浏览器设置单独的 CARD_WORK 输出目录，再执行 node browser.cjs domains。恢复原运行区的 CARD_WORK 后，把输出目录传给 verify_domain_runs.py 和 domain_run_views.cjs。脚本逐轮对账两个用量字段的和、检查实际节点与前驱，并截图会话和运行视图。验证模型调用缺少用量的样本时，可给 verify_domain_runs.py 传 --allow-incomplete，要求对应的轮次和会话用量保留缺数。

### 模型分账与子图复查

- 在 AI 洞察选择两个系统，核对模型调用请求只发出所选的 `systemKeys`，返回的 `applied_systems` 与选择一致。混用单选、多选参数应拒绝。生成、向量、重排、推荐按调用类型分组，摘要的 `COLLECTED_CALLS` 只表示已采集调用，不能代替正式指标或费用。
- 轮次的中控与业务模型 Token 取自唯一入口的完整回执。核对两项之和与总量，并与会话轮次记录交叉核对。缺失或矛盾时保留缺数，不能把辅助调用重复计入生成用量。
- 进入动态子图再返回父图，检查选中节点、缩放与播放进度。导出时复核权限，只能下载当前子图。权限撤销或校验失败均不能下载。
- 联调脚本 `verify_card_b_e2e.cjs` 必须显式指定独立的 `CARD_WORK`。组件回归见 `CardAuxModelContractTest`、`ModelTokenSplitTest`、`AuxModelUi.test.jsx`、`TraceDetailDrawer.subgraphCanvas.test.jsx` 和 `GraphRunView.exportAccess.test.jsx`。联调还需配套应用仓的手机端及业务依赖。
