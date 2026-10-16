# Jiuwen 原生身份兼容与保库部署验收（2026-10-12）

## 当前状态

本包收口，正式84 PASS /121 NOT_RUN /24 BLOCKED（229，不增号）；仅OJ-IDENT-03/04本轮新签。OJ29/50/15、T055/71/9；145未签=92本地+13本地依赖+22Studio生产后续+18真实外门。按00、72 N.29/N.30.4、identity-normalization-1011末节执行；不升级SDK，不改原始业务事实/十五字段事件，不做资金交易或启动Studio前端。仅自有7进程启停，Spring AI未被启停。下文首轮失败及施工时“待”保过程，以本节和末次结果为准。

## 末次执行结果与证据索引

| 项 | 本轮结果 | 边界 |
|---|---|---|
| 后端源码回归 | 默认fresh1123/1123，0F0E0skip，10:48，exit0 | target-20261011-164219；实际部署另默认fresh230637 |
| 前端修后 | 105文件898/898，272.34s；build exit0，2m7s | 500kB chunk警告保留；当前栈仍Vite dev，不称生产包性能 |
| 原Swarm完整入口 | manual070632/browser072300末次15/15 exit0 | 四角色/业务5、页面七Tab1、完整5m指标1、SQL2、六页撤权6 |
| 原Java本地Demo | java-original071430正常8/8、崩溃前后各1/1 exit0 | HTTP/SSE、非流式/同会话并行、活跃取消隔离、日志ACL、DemoUI；仅持久终态ACK丢失恢复 |
| 部署身份与保留失败Trace | identity-contract073139，3/3，17.9s，exit0 | 两身份负例/正控制分轨，同一原Trace/API/UI，不靠换样本掩盖失败 |
| 环境恢复与观察器 | runner成功/异常2/2，health分类器1/1 | 替身只用于外部退出码，不冒充业务；仅精确health非业务 |
| 冷端 | 首HTTP8228ms、DOM12495ms、七Tab16038ms | 测量功能1/1，性能OPEN，不称物理冷盘/生产SLO |

新Swarm session `web_1a12d3bfc18_40aa294597ce`，trace `2a8551b32b498d70891c1152c1c65d77`：源2=fact2、真实ACK丢失重投去重、7span/4瀑布/1模型/2日志。完整指标窗口UTC `2026-10-11T23:09:19.868Z`至`23:14:19.868Z`，1080源点/76核对/0差异；末次复跑重核同一冻结5m窗口，不称第二个新连续窗口。本机Collector/模型不代客户Collector或生产LLM/银行receipt。Java/Swarm没有上游图定义时仅原始已采集父调用关系，不猜动态业务路径。

最终只读finalverified：822会话/1651轮次、431510span、749日志、78462指标、2119可靠事实；历史604/1405及两摘要与保库前相同，旧业务未重演。48隔离均预期identity-deployment-contract负例，非contract隔离0；测试正常事实/登录/测试账号追加不称“整库不变”。迁移checkpoint COMPLETED。

精选原件见[evidence目录](evidence/jiuwen-identity-native-20261012/manifest.json)及[末次补充清单](evidence/jiuwen-identity-native-20261012/manifest-final.json)：两个manifest保存来源/字节数/SHA256，不覆盖原失败或较早样本。当前[完整未签矩阵](../../reviews/observability/jiuwen-acceptance-workplan-20261011.md)由账本重新生成，分类不代PASS。两身份负例虽是合成部署合同，完整签收另以原Swarm/Java兼容对账核无误拒。

交付复核：两manifest共35份原件/副本哈希、字节及JSON匹配；20条验收工具测试、四账本自洽、health分类器1/1及环境生命周期2/2 exit0。文档表格真缺陷0，git diff --check exit0（仅LF/CRLF提示）。当前status READY7/7、Java19304监听0；无本包提交/推送，保留其他LangChain工作区改动。

## 本包新增问题闭环

- 原列表517ms/详情null：同一有效耗时解析及nullable列表，原span/起止/父边不改。先后端RED、fresh1123、实际保留同Trace复验，不把取消异步尾部直接判成物理时钟故障。
- 瀑布内部fallback1被显示成测量轴：真实组件4例3F和同Trace页面2PASS/1FAIL后修；不可用轴禁数字/比例条/相对首响线，保原值Inspector/结构选择。161定向→898全量/build→同Trace页面3/3及正常Java矩阵通过；合法0仍0。
- 首六页撤权5PASS/1FAIL：/traces/health只返回可达性UP被观察器误分类，精确排除此路径后其余业务门原样，实际6/6。首次整套exit1保留，不倒写全绿。
- runner环境污染：真实RED14处，首GREEN仍把原不存在变量置空字符串；改显式删除后成功/异常2/2，最新独立pwsh实际3/3。未输出变量值/凭证。

限定独立源码复核无新增Critical/Important，ENV项已闭；多根/多L0等列表详情配对与正值父子比例控制两个Minor仅回归防护，仍待补测。见[限定独立复核](../../reviews/observability/jiuwen-identity-native-clock-review-20261012.md)，不是229整包冻结审核。

## 保库与新制品

共享9090/8765，数据库为observability/backend/data/observability.mv.db；统一密码库不变，retention强制0。旧manual20261011-135644身份核7/7后精确停止；9090/9092无监听、H2无锁后冷备804483072字节。源/备份SHA256均`9D2FCD75F878DE8427136D8DD1815E5B7CB2D26333482D8497EFD0B9738732F1`，备份在tmp/test/jiuwen-task6/identity-native-20261012/backup/observability.mv.db。

新manual20261012-001035 READY7/7、readiness200/UP，启动明确retention=0。实际Java参数文件回溯加载默认fresh `target-20261011-161040/classes`，normalizer class SHA256为`B74B027AA0E3C365D07AE5B39B04E20791AC9E34246D5BB43A6B7BEC53312F04`，不拿旧栈签新实现。参数文件而非完整命令行取证，认证环境不输出。

before/deployed关键表sessions802、turns1627、spans430946、metric70536、facts2092不减少；日志681→682为新服务启动。旧库原无隔离表，新表已创建且空。<2026-09-24会话604、轮次1405的逐行摘要不变；账号62/角色62及全行摘要在部署后、登录前相同。实际测试登录会更新登录字段，Java ACL负例会新增测试账号，不把这些正常写入伪称部署损坏或“全库完全不变”。历史只做兼容/守恒，不重验Spring AI业务。

## 原生与部署实测

第二次部署前保库（07:06）：自有7树停止后通过只读连接正常关闭残留H2 file lock，未删除锁/业务数据。stoppedclock记录811会话/1638轮次/431411span/711日志/77908指标/2104事实/18条此前负例隔离；历史604/1405及账号摘要同preclock。正式第二冷备`backup-clock-verified/observability.mv.db`为851599360字节，源/备份SHA256同为`4C71CA182E1E58B7371EFA7D80021F98FDA505C059E14E5A9F6DADB496EA5CAA`。第一次stdin逐句执行遇throw仍续行产生的backup-clock不作为正式证据；新ps1 fail-fast重备通过，原件保留。之后默认fresh start，无增量参数；新栈及冷端/原生结果继续下节补录。

- 第一套Swarm9检查全部exit0：四角色+原Swarm业务5，五页七Tab1，实际完整5m指标1，部署SQL2。session `web_1a12bbdd0b8_ef6a7608f53b`、trace `1e48f7548e67d365c9234f6706abc6ef`；源2=facts2，真实丢ACK重试去重；7span/4瀑布/1模型/2日志。实际alias同值canonical及带层级来源provenance可读，无图定义仅已采集调用，不猜路径。
- 完整指标窗口`2026-10-11T16:13:27.287Z`至`16:18:27.287Z`（UTC）：1084源点、78匹配、0差异；源真实跨to后冻结查询，样本/桶/单位及batch与GET同验。不用本机Collector代客户门。
- Java第一套java-original-20261012-001907：8检查7PASS/1FAIL；UI、HTTP/SSE、非流式并行、活跃取消、日志/ACL通过，同会话并行在耗时oracle失败。门禁未进入crash-before/after，不能记为本轮通过。Swarm及Java实测后隔离表均0，身份新逻辑未误拒原生。
- 部署身份三信号/双HTTP入口重投2/2，拒收每信号一条隔离、正常表零写、受治理完整resource/scope/item、未来结构/secret治理以及合法正控制均核SQL。metrics不把私有session/provenance落公共tags，正控制核model、RUN-011值7、source_series_key及两入口重试不增事实；不把合成OTLP负例冒称原生业务。

## 新缺陷、失败保留与整改

修后部署manual20261012-070632 READY7/7，实际JVM57628加载默认fresh target-20261011-230637，normalizer SHA同上；TraceQueryService SHA为`BF453AA14C876F6F84946AA966154EB761B5BA705B261440058FEDA8F85AEF62`，TraceListVO为`1B1D63BDA70A2ED903BB0A875CDD0763ED10437ACC07C2A0D1F20BD9D83F6965`。clockdeployed与stoppedclock所有关键表/历史/账号摘要一致，保留期0。首次provenance仅匹配带引号argfile失败，支持实际无引号形式后只读取得，不输出完整命令行。

完整冷端1/1（browser-20261012-070953/cold）：新应用与空浏览器、SQL缓存关闭、8授权系统、96目录、七Tab同快照、首次scan0→1。首HTTP8228ms、首DOM12495ms、七Tab16038ms；热71/52ms、主动重建7498ms。比旧七Tab14728ms更慢，保全部样本，性能仍OPEN；功能测量通过不等于生产SLO或物理冷盘通过。独立限定review为0Critical/0Important、2Minor，另见jiuwen-identity-native-clock-review-20261012，不代最终整包审核。

实际取消trace `e46d0ed0142c190f715efe6196fb2141` 的HTTP根517ms，chain结束晚24ms，原parser标记CLOCK_SKEW_OUT_OF_ORDER。详情null/UNAVAILABLE/CLOCK_SKEW，列表却517ms。保守越界判据不变，不臆断物理时钟错误，不修改原span父边/起止/数值；列表/详情共用有效耗时解析，列表可空Long+状态/原因，页面显式不可用。合法0优先，负根不能借技术子补总耗时。

后端有效RED12例3F/0E（偏移正根、合法0覆盖、负根借技术子）；UI有效RED5例1F。首修后扩大50例3E为测试裸ObjectMapper无法序列化Instant，改真实DTO getter而非改生产判据，末次默认fresh50/50、0F0E0skip、exit0。前端定向5/5、全量104文件894/894、exit0，build成功1m24s（保500kB chunk警告）。默认fresh backend target-20261011-164219全量1123/1123、0F0E0skip、10:48、exit0（00:53完成）；重部署及原生复跑尚待。

原保留失败trace在旧后端再次真实复验：identity-contract-20261012-004141为2PASS/1FAIL，明确命中列表517而非null，不能靠新生成恰不越界样本掩盖旧缺陷。新入口及测试可复跑，未保存认证头、cookie或口令。

身份脚本初两轮均是oracle错误：run1把/v1发到只代理/api的Vite而404；run2错误要求metrics保留私有session标签。修为backend真实入口及公共tags合同后run3为2/2；保失败目录，不计产品RED。所有当次产物在tmp/test/jiuwen-task6/identity-native-20261012及被点名原栈/Java目录，不删除历史证据。

## 复跑入口

在D:/GitHub/mobile-ai-bank-demo，先确认当前栈归属，再运行。start与restart会启停登记的7进程，不碰其他进程，但仍须避免用户同时手工启停。

```powershell
pwsh -NoProfile -File scripts/observability/restart-jiuwen-manual-stack.ps1 -Action status
pwsh -NoProfile -File scripts/observability/verify-jiuwen-manual-stack.ps1 -VerifyMetrics -VerifyNativeRevocation
pwsh -NoProfile -File scripts/observability/verify-jiuwen-java-demo.ps1 -CaptureLogs -ActiveCancellation -ReliableCrash
pwsh -NoProfile -File scripts/observability/verify-jiuwen-identity-native.ps1 -RetainedClockTrace e46d0ed0142c190f715efe6196fb2141
```

原Swarm前端http://127.0.0.1:18767/；平台http://127.0.0.1:8765/；Java本机Demo验收脚本暂起19304并在结束后按身份停止。账号仅从tmp/test/jiuwen-manual-durable/accounts.local.txt读取，不把口令贴进聊天。负例会追加带唯一marker的隔离/合法测试事实，不清库。RetainedClockTrace必须是真实存在且有越界标记的原生Trace；不传时只跑身份两案，不冒称重验旧失败。

## 尚未签收

两身份整案、修后新部署与本包Java矩阵已闭；冷端性能（最新16.038s）、两个回归防护Minor、其余正式121 NOT_RUN及最终冻结整包独立审核仍待。24 BLOCKED仍18真实外部+6Studio生产后续；不能把24全部称为目前完全不可施工，Studio本地准备可推进但生产签收需真实条件。首次Java7/1、首撤权5/1、各RED与oracle错误均保留，不以末次绿色覆盖历史。

当前可人工验收：平台8765与原Swarm18767已保留运行，使用私有账号文件登录，按上述session/trace筛选，检查回放、结构树/瀑布原值、collected调用图及日志；无图定义不应出现推测业务路径。Java19304由脚本临时启动并自动停，当前不是常驻入口。若需重启先status核归属、避免与本轮/其他手工并发启停；不要删除data或改retention。下一有限包先补两个Minor，再按既定请求内授权批读/一次解码优化冷端，随后逐案/冻结审核；不把本报告作为全平台准出。
