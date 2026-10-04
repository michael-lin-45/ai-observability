# 原生Jiuwen事件到平台对账报告（2026-10-04）

## 1. 结论与范围

**Swarm原始前端正常回合的纵向对账已通过；完整AI业务验收仍未收口。** 不替代Finance receipt、客户Collector、真实生产身份/ACL、Studio或Java矩阵。其余任务见`docs/reviews/observability/jiuwen-remaining-work-inventory-20261004.md`：不含本包19必做（一期17+后续生产2）、3条件项，另LangChain/LangGraph与Dify两阶段。

本轮沿用平台dev-jiuwen@7eeb703及既有dirty成果；上游Swarm dev-stable@f38d72ba17、实际SDK来自Swarm .venv site-packages的openjiuwen0.1.16。不fetch/切上游分支/升级共享依赖；Collector实际0.156.0。正常回合从**原始Swarm UI**输入、经真实Gateway/AgentServer/DeepAgent和真实Rail执行。本机确定性模型是外部LLM依赖替身，不mock UI/WS/runtime、没有真实银行转账。Studio原前端未启动，backend-only轨A裁决不变。

第5轮：`tmp/test/jiuwen-task6/20261004-234418-9e993e0d`；驱动日志`tmp/test/jiuwen-resume-20261004/native-reconciliation-run5.log`。Playwright **1/1，46.6s用例，1.1m套件，进程exit0**。完整源/事实/查询/页面链由一个长用例覆盖，不把它拆算成多条正式PASS。

## 2. 原生事实逐层对账

| 层 | 实际结果 | 判据与精选证据 |
|---|---|---|
| 原始UI/WS | 输入无工具/无交易指令；NATIVE_UI_OK及实际chat.final | native-source-turn.png；不是“测试向平台发两条fixture” |
| 源持久事件 | TURN_STARTED、TURN_COMPLETED两事件，sequence1/2，同turn，同session/producer/trace | source-events.json，event ID精确相同；不是预热session |
| 可靠重试 | start初次平台202，但代理回源503；真实重试平台200 duplicate，源SENT/attempt2；complete202、SENT | actual-ack-retries.json；代理只记录ID/状态，不fake成功ACK |
| 平台facts | 当前实际session恰好2行；全部15字段与源相符，可信system=native-jiuwen | platform-facts.json；occurred_at按DB实际时区转Instant，精度差不超1ms；nullable如实null，safe_projection实际空对象 |
| 会话/turn/API | 精确三元组查到1个会话、1轮COMPLETED，trace一致 | 实际Session API及native-platform-replay.png，无裸sid取最近一行 |
| Trace/API/UI | 同一trace树9 spans，有实际父子；业务瀑布2条，OTHER7条；缺graph definition明确无图 | native-platform-waterfall.png、native-platform-run-view.png；树与瀑布不同集合是现行业务过滤合同，不从span顺序猜图 |
| 日志/API/UI | 实际source生命周期日志2条：TURN_STARTED/COMPLETED，均同一trace且native-jiuwen归属 | native-platform-logs.json、native-platform-log-query.png；真实Collector出口→平台，非测试注入日志 |

本轮session=`web_1a1079b595a_f97f7c2f406b`，trace=`16d2949cbd09d6fa552621adf21be1b8`，producer=`native-jiuwen-e2e`，系统=`native-jiuwen`。事件集合：`evt_f7adc1b8-8d07-4636-ba4e-6507f8ee30ee`、`evt_08df737e-99a6-4ca0-a8b6-d5c9ecaa45a2`。机器token、管理员口令/cookie未进入精选证据。

## 3. 实际发现及修改文件

1. **上游真实缺陷/OJD-62**：预热注册后新Agent不装Rail，用户UI完成但outbox只有预热两行。上游`D:/GitHub/jiuwenswarm/jiuwenswarm/agents/harness/common/plugins/rail_manager.py`改注册状态按Agent弱引用保存，await前捕获原目标/集合；同实例幂等、回绑不重复、不改UI。新增上游`tests/unit_tests/agentserver/test_rail_manager_instance_registration.py`两行为反例：2F→与租户隔离共5/5，exit0。原始RED带默认全仓coverage报告耗时628.22s；5条GREEN关闭coverage报表但未排除选定测试，7.21s。未声称Swarm整仓全量通过。
2. **源身份保护**：`adapters/openjiuwen-python/bank_obs/session_sink.py`不再默认unknown-session，缺/空身份在序列留号及事件写入前拒绝；三例真实RED 3F+1PASS→4/4，exit0。
3. **真实日志接线**：个人版原生audit门控no-op，三信号provider就绪不等于有日志。上述公共SessionSink在真实事件持久化成功后发官方OTLP生命周期日志，使用实际span context，仅边界类型/身份，不通配转发原应用Python日志或提示词正文。日志失败不回滚事件，fact重试不重发日志。真实LoggerProvider/内存exporter+SQLite行为RED1F→adapter无排除7/7，exit0，包含关闭/失败容错及可靠重启原有用例。日志仍是可丢遥测，不是durable receipt真值。
4. **测试/运行安全**：H2 Shell list实测是空行分记录，修reader并加1/1节点测试；时间显式保DB偏移，不把本地timestamp加Z。官方host协议枚举为http（实际HTTP protobuf），先前http/protobuf造成无导出，改运行配置及三信号有效配置检查，不改SDK。native runner额外强校验JDBC为该run独立文件库，防止仅凭fresh标记向别的DB登记producer；行为RED1F→2/2，exit0。源码文件及方法见执行合同、runner和可复跑test。

本轮**平台中后端、平台前端生产代码均未改**；没有拿前一轮899/816/19充作本轮新全量。新生产改动只公共Python源sink与上述Swarm最小注册修复。

## 4. 失败轮次留档

| 轮次 | run | 真实失败点与处理 |
|---|---|---|
| 1 | 20261004-225140-29e9742c | 原UI成功、当前source事件0；仅预热事件存在，修上游实例注册，不能关闭预热掩盖 |
| 2 | 20261004-231153-3c1e23b2 | 当前source两事件已SENT、ACK去重已证；H2 reader错误读成0记录，修实际list解析；该轮协议配置无Trace导出，不签完整 |
| 3 | 20261004-232247-f1edef2f | source/facts15字段、Session/Trace通过，错误要求9树=2瀑布；按现行过滤合同校正oracle，同时真实root/model缺语义作为缺口保留 |
| 4 | 20261004-233205-4b3805e9 | 回放/瀑布/无图页面已证，日志实际0，定位个人版no-op，不补发合成日志；按真实source boundary补接线 |
| 5 | 20261004-234418-9e993e0d | 全纵切片1/1 exit0；不签完整正文/模型语义/其他业务矩阵 |

其他辅助误用：系统python没有pytest，第一次adapter回归未运行（exit1），改已安装Swarm .venv后执行；Context7官方文档resolve成功但docs两次fetch failed，emit接口按本机实际SDK源码/签名及行为测试核对，不凭旧记忆猜参数。首个缺凭据安全用例在新switch之前亦通过，是保留fail-safe表征，不称新功能RED。

## 5. 复跑准备及方法

前提：平台后端Maven/JDK17/H2缓存、平台frontend node_modules与根Playwright Chromium；Swarm原.venv及原frontend node_modules；本机`observability/otelcol-contrib.exe`。不用用户生产DB，不需要真实模型/银行凭据。管理员username/password通过本次进程env提供；不要写入文件、命令行参数或报告。

```powershell
# 当前进程先安全设置 OBS_E2E_ADMIN_USERNAME / OBS_E2E_ADMIN_PASSWORD
pwsh -NoProfile -File scripts/observability/run-b1-task6.ps1 -NativeReconciliation -BackendPort 19091 -UiPort 18766
```

runner自动完成：新独立H2→后台启动当前后端→迁移COMPLETED检查→原平台Vite→真实API引导与一次改密→native系统/producer登记→新Swarm工作区→真实RailManager导入并启用bank_obs→原provider→Collector/本机模型/丢ACK代理→`python -m jiuwenswarm.app`→原Swarm frontend `npm run dev -- --host 127.0.0.1`→真实Playwright→停止本次创建进程树。每次新run，不覆盖旧DB/工作区。现有端口占用直接拒绝，不盲杀。

端口：平台19091/18766；Swarm Agent19301/Gateway19302/Web WS19303/HTTP19305/原UI18767；模型19310；ACK代理19311；Collector OTLP19318/内部指标19320。原UI正常步骤：工作页输入无工具/无交易指令，等待NATIVE_UI_OK和真实chat.final；若有引导按原UI“更多→我知道了→工作”完成，不能用DOM隐藏遮罩。随后平台会话按三元组查Replay，打开实际Trace看树/瀑布/无图，再以同session精确查日志。

自动化主体：`test/observability/e2e-native-jiuwen-reconciliation.spec.mjs`；源工作区初始化/只读快照：`fixtures/prepare_native_reconciliation.py`；故障代理：`fixtures/native_event_ack_proxy.py`。runner在结束时清理自有服务，因此该入口是验收运行而非长期演示服务；长期交付/各载体完整手册仍为R18，不以本页替代。

## 6. R00内部未闭项与准出边界

- 安全正文投影为空：只证明事件边界/轮次回放，没有完整输入/输出/intent/user/业务结果。不能用模型生成摘要填真值；后续从真实源显式映射并遵循档④治理。
- Trace树9、业务瀑布2、OTHER7：root与llm.call缺模型/语义属性，当前原UI没有完整模型瀑布，不能从名字猜。需源端补标准kind/模型字段并重跑，通用上下文span仍可保OTHER。无graph definition是来源能力边界，不是猜动态路径的授权。
- 现场Replay对缺token与轮次耗时显示0，**不是测得0**。需R11/R13补源状态/nullable与共享展示缺数语义；目前不签指标完整可用。
- 原生失败/取消/进程重启/采样0、真实工具业务结果、任意有状态Rail跨Agent隔离尚未本包实跑；单测sink重启不代签原生进程重启。Finance权威业务终态另R01、Java另R02/R03，禁止以正常Agent回合COMPLETED冒充银行成功。
- 本机Collector只证明协议/出口链，未实测客户G-OTEL-1、生产内容脱敏、外部部署。整包独立审查/重构和94/135/SP8逐案准出仍开放。

精选证据目录：`docs/tests/observability/evidence/jiuwen-native-reconciliation-20261004/`。完整DB、响应、失败截图、日志仍留tmp/test。没有手动删除数据、没有真实银行写操作、没有提交/推送或合并旧分支。

交付整理复核：精选10个文件逐项确认存在；本次11个验收端口无剩余监听。Markdown列数体检0真缺陷、四套账本自洽检查exit0，不更改逐案判定。证据提升第一次多行PowerShell管道未执行循环，改UTF-8 .ps1实跑并验证10文件后才记交付；不以无输出当成功。
