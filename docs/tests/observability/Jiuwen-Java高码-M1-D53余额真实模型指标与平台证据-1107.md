# M1-D53 余额真实模型指标与平台证据（1107）

D53补齐当前实验银行余额叶的真实云模型指标来源，以及原字节进入打包平台、SQL/API和实际页面的证据。**不签手机入口、Root持久会话、四场景整体或Core外部smoke**。本轮无生产代码修改、无Core提交、无远端推送。

## 生产修复与配置范围

复用D51原件中的balance单JAR，SHA b88f67204ed8f8de35c904889e15290b878cb99fc9f496296d2ac28f42c508d7；Core/R/S/A1四个内嵌输入逐SHA相同。不是clean HEAD正式候选，沿用其未提交Core实验边界。显式启用既有GENAI_MODEL_V1及bank.business-result；interval=1000ms，不修改默认关闭行为。仅新隔离会话，读取本地配置的SenseNova凭据到进程内，模型sensenova-6.8-flash-lite，HTTP与Java系统代理关闭，未启VPN或LLM代理。

从实际JVM class-load记录定位六个Model/A1/Ext关键类到该JAR内嵌来源并核class条目SHA；不把JAR存在当成加载。平台复用D48原件SHA fe0d1e15cd8b62c453e9e4d5f802b3befd4ccc8a9336d89916139b984070986e。新冷库副本来自D32只读基准，原件SHA保持ab8ef0029552c2dc03493f35777e476c8abd4eb3a6f319b3b4096f65a64ac283。D36与D48 schema.sql只有CRLF差异，规范化SQL完全相同，无schema变更或数据迁移；未写原库/旧认证。UI读取副本原测试身份，CORS仅显式允许本窗127.0.0.1:19358，保留鉴权/CSRF。

## 测试与证据补强

阶段与范围分别记录，不合成旧Full或旧H01签收：

| 阶段 | 实际对象及结果 |
| --- | --- |
| 银行run-02 | 实际余额叶原SDK SendMessage、新context，Task TASK_STATE_COMPLETED；真实query_balance一次，BODY返回12,800.50元，两次实际云模型调用；driver exit0/15.203秒。 |
| 原始SDK信号 | 同Trace 3828712264874189392acf5d07dcea7d，5 Span含2 LLM、1 tool、1 chain、1 SERVER，执行日志开始/终止各1；canonical scope openjiuwen.gen_ai.model.v1，unit=s。 |
| 独立platform-02 | 原8份OTLP字节按原顺序投递到打包后端，无Collector或字段/时间改写。受控token、SQL、认证query/Trace详情/日志钻取通过；driver exit0/60.781秒。 |
| 指标守恒 | 源最终累计count=2、sum=4.1675025秒；API窗口count=2、sum=4167.5025ms、mean=2083.75125ms。5份累计快照形成5行metric_fact、查询归并为1点；不是5次调用。再次投同一末帧未增量。 |
| 停机SQL | 新5 Span与2执行日志逐ID齐，scope/原始纳秒对象等于SDK源；旧行完整保留。新session_fact_events=0、新session_turns=0，旧2+2行不借签本轮。 |
| ui-03 | 真实Edge/冻结D42完整平台页，截图2083.8ms、单点、无前值、STALE/UNKNOWN，新鲜度1341秒；原sourceUpdatedAt不改。driver及CLI步骤exit0，75.672秒。 |

唯一关联context=d53-balance-051c86a542134b20，SDK Task=f2573251-d408-49ee-8ec5-c14589759a2b；日志turn.id等于该Task。Trace详情按真实权限可读，日志按同Trace钻取。平台技术状态OK、businessStatus UNKNOWN/WAITING_SOURCE、完整性NOT_PROVEN及missingParentCount=0独立保留，不用公开Task状态改写私有Root终态。

[原始输入/JAR](evidence/jiuwen-m1-balance-genai-1107/inputs.json) · [实际类来源](evidence/jiuwen-m1-balance-genai-1107/runtime-class-binding.json) · [分层核验](evidence/jiuwen-m1-balance-genai-1107/verification.json) · [银行真实退出](evidence/jiuwen-m1-balance-genai-1107/bank-actual-exit.json) · [平台真实退出](evidence/jiuwen-m1-balance-genai-1107/platform-actual-exit.json) · [Trace详情](evidence/jiuwen-m1-balance-genai-1107/trace-detail.json) · [日志钻取](evidence/jiuwen-m1-balance-genai-1107/logs-by-trace-response.json) · [页面](evidence/jiuwen-m1-balance-genai-1107/bank-run005.png)。完整命令、JVM参数、PID/出生时间、起止及实际服务退出分列各receipt；服务在观察后由本owner终止，JVM退出1不伪写0或业务取消，driver exit单列。

失败保留：bank run-01在Root专用桥配置下HTTP503，响应body未采集，不补造更细判据；改为余额自身SDK入口后只签叶模型来源。platform-01已接收但立即强停后的冷读少留近期Span/日志，不签持久门，也未独立归因H2机制；新平台完整窗先读同Trace/日志，等待正常写入沉降，再以停机SQL实测判定。ui-01受CORS拒403；ui-02 state-load超时、资源守卫记BUILD_CLEANUP_FAILED和暂留13340，后验按同出生时间核实离场，不回改原失败回执；ui-03新独立浏览器会话采用临时上下文认证后完成。失败原件不删除或拼签。

执行原命令如下，过程驱动源码与实际输出按归档原件核；构建读取库/decoder已清理，重跑必须生成新输出并重编译，不直接执行这些旧目录。

```powershell
python -X utf8 E:/Jiuwen-d53-balance-metrics-1107/window.py run-02
python -X utf8 E:/Jiuwen-d53-balance-metrics-1107/platform.py platform-02
python -X utf8 E:/Jiuwen-d53-balance-metrics-1107/ui-r03.py
```

## 正式案净变化与资源

四信号限定：指标实际来源及SQL/API/页面通过；Trace和日志通过原字节/HTTP/停机SQL，未补其页面操作；会话事实NOT_RUN。原手机余额H01与本独立叶会话不同，禁止用本样本反填旧4×4矩阵。四场景仍PARTIAL，七条人工手工NOT_RUN，产品来源/其它角色真实模型覆盖及Root完整闭环另续。正式94仍85 PASS / 2 FAIL / 6 NOT_RUN / 1 SKIP，净变化0，AGT-020 WAITING_SOURCE；Core外部smoke仍BLOCKED/执行NOT_RUN。P05/P06截至12:03:51Z窄核无新原件，外包HEAD仍ecdf2a5；不重开collector根因实验。

172文件原件保留在E:/Jiuwen-d53-originals-1107/bank-sdk-wire-platform-and-failures.zip，6,574,854字节，SHA ac95418af7045175428da2db4a7117b147a8f131b5f2dccbd53b353ef60c5402。已逐SHA校验；原始银行wire、失败/SQL/H2/过程源码及截图保留。临时Cookie状态、认证代码与Cookie回显不进入证据包，结束后已清理，不复制API凭据。

清理仅新D53编译class、JAR读取解包、浏览器/JVM缓存及临时认证文件。class目录分别11,780/3,344字节，读取库5,001,235字节，缓存6,657,620字节、临时认证2,549字节，共11,676,528字节直接删除；E删除阶段可用量观测增加11,821,056字节，非独占净释放。原cleanup聚合字段为null，独立按已验证target行相加，不改原回执。第一次reparse预检因嵌套数组失败、未开始删除；修正后清理exit0。C/D删除0，D52被拒目录不动；所有自有PID已核离场、19354–19358无监听，原JAR/基准库SHA不变。[原件索引](evidence/jiuwen-m1-balance-genai-1107/originals-index.json) · [清理原回执](evidence/jiuwen-m1-balance-genai-1107/cleanup-receipt.json) · [独立聚合](evidence/jiuwen-m1-balance-genai-1107/cleanup-verified.json) · [终核](evidence/jiuwen-m1-balance-genai-1107/final-verification.json)。

下一步仍优先补同一Root入场会话内的银行真实指标、会话与其Trace/日志页面，不把本单叶样本当成四场景完成；新Core正式提交仍等待外部smoke来源。
