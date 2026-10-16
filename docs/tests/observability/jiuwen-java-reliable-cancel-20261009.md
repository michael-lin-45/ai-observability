# Jiuwen Java可靠取消、任务隔离与共享RAG补正验证（1009）

## 结论与边界

dev-jiuwen原地接续，保留其他作者dirty、不提交推送。本包实际完成活动Task取消→SQLite可靠事件→平台终态、同session不同task的turn隔离、取消/完成/错误竞态及迟到完成保护；独立整包审查发现的共享raw RAG跨系统/源系列P1另补反例修复。Java日志出口、正式完整逐案与生产外部门未关闭。

最新原Demo HTTP/SSE、活动取消/隔离、协议负例、当前仓新增Demo页面→平台canonical回放共5/5，最终run=java-original-20261009-024532（50.1s、exit0）；021659/023251成功轮保历史。新版平台normal栈manual-20261009-021116，原Swarm业务与四角色5/5、五页七Tab1/1；固定数据库/账号沿用。恢复旧S-21并补强闸门/EOF判据后重新全量/install、Demo重包、双SHA及真实5例，终检见§5。

正式仍OJ94=26 PASS/53 NOT_RUN/15 BLOCKED，T0135=29 PASS/97 NOT_RUN/9 BLOCKED；55/150/24，174未签案不是174代码缺陷。SP8仅8 BACKEND_PROBE_PASS。新增单测与纵切片附原OJ-JAVA/OJ-SESSION/OJ-E2E、TC-SYS/KEY等ID，不新增正式ID，不降低全案判据。

## 1. 文件与修改原因

| 仓与文件 | 原因/行为 |
|---|---|
| runtime：A2AAgentExecutor.java | 原context级取消会旁路影响其他任务；改task级活动标记及compare-remove、锁内终态仲裁。外部无活动stream明确不可取消，取消入队成功才提交本地flag；执行侧投递失败经专用marker、同task/context原queue新emitter补偿FAILED，持续失败显式传播 |
| runtime：QueryMvcController.java、QueryWebFluxController.java、QueryStreamTermination.java | 实测正常SSE却写SESSION_CANCELLED：completion/dispose不是取消。原子区分ACTIVE/COMPLETED/FAILED/CANCELLED，正常/失败先终结再资源关闭；真实断连仍取消 |
| runtime：app测试application.properties | 两轮旧dump指向Tomcat通配关闭时NetworkInterface.isUp0阻滞；测试随机端口绑定127.0.0.1，生产地址/优雅停机和Surefire超时不改 |
| runtime：static/index.html、DemoBalancePageTest.java | 当前本地新增Demo页面的回放链接漏/obs，真实浏览器失败后修正；不称官方原Java前端，不改其他作者余额功能 |
| solution：SessionEventOutcome、Observer、OtelJiuwenCoreAgentHandler、JavaSessionEventBridge、SessionEventOutbox | 明确CANCELLED终态及可信task turn；保boolean兼容、稳定body/event/turn与SQLite恢复。Observer同步转发/仲裁，入队失败不得伪取消；query只认返回QueryResponse顶层_cancel，正文不扫描 |
| solution：SessionEventCancellationContractTest、ConcurrencyLimitedParallelE2EIntegrationTest | 真实handler/SQLite/并发/投递失败反例；恢复旧S-21禁用测试，活动Task→SDK CANCELED→配额释放→新请求真实result，不以HTTP200代签 |
| 平台：SessionMaterializer.java、SessionReplaySemanticsTest.java | 同turn或无新task完成的SESSION_COMPLETED不能覆盖取消；真实新turn仍可完成session，保事实不全局first-wins |
| 平台：OtlpParserService、SqlMetricQueryAdapter、RawRagSourceIdentityTest | 独立P1：raw RAG分支漏systemKey与私有源digest；贯通并按源独立累计/reset。QLT-011补NULL/digest累计同窗拒算，旧事实不猜修，窗口切出后恢复 |
| 本仓runner/fixtures/E2E | 显式openai provider确保实际进入受控HTTP模型；SDK1 SSE包络/CRLF真实解析；核PID+精确startUtc+exe并独立清理每个自有进程，不能记空exe或盲杀端口；模型按实际started而非固定延时证明活跃 |

SDK1.0.0.Final、runtime0.1.3、core实际.16、solution0.1.2不升级。Studio仍后端轨A，不构建/启动其前端；Java无上游graph definition，不从span顺序猜路径图。

## 2. RED/GREEN与失败轮

1. source取消合同初始5F；query错误夹具默认raw_cancel会被base归一正文，原失败不能证明协议取消，改真实受支持hook后10例1F（SESSION_CANCELLED期望但TURN_COMPLETED）→相关21/21。另补raw正文负例，不能扫描字符串来取消。
2. executor活动隔离初始4例3F/1E→定向58/58，入队失败/重复外部取消追加2F。平台20例2F→Replay/Ingest相关28/28。
3. 独立复审observer ERROR与实际cancel/complete交错：同步callback及delegate真实取消优先；后续执行侧入队失败、WebFlux正常/error dispose合计11例4F→52/52；source CANCEL转发抛错11例1F→相关22/22。再补真实subscriber撤销正例和3终态状态测试纳入最终全量。
4. raw RAG真实JSON→H2→QLT-011：5例5F→6套66/66；归属、资源/scope/原属性分系列、重复、独立baseline/reset、混代拒算/恢复及DELTA正例。999全量无排除/0skip，不将其他作者新增测试数全部归本包。
5. 原Demo失败实测均留tmp：011920的1PASS/3FAIL为默认demo-balance绕过受控模型；013025的3PASS/1FAIL为SDK包络解析错误；013424的3PASS/1FAIL为父span尚未出口时过早断言，改等待实际父链齐全，不造父；014605的4PASS/1FAIL为漏/obs；015508的4PASS/1FAIL为正常SSE误取消的真实回归；021659最终5/5。无输出或编译错误不计功能RED。
6. runner/模型/账本24例首轮23PASS/1超时：测试在HTTP依赖实际进入前release，固定0.2秒不是活跃证明。改先arm、等待health.model_started且future仍阻塞，再release，两个回合独立；复跑24/24。不是只放宽时间忽略断言。

原日志均在tmp/test/jiuwen-task6。日志可能含依赖/测试属性，只提精选安全业务证据，不入库整份JUnit properties、dump、Cookie、凭据或storageState。

## 3. 真实终态对账

最终活动回合：session java-dcc7f27f-1419-49e9-9c8e-bb2ed2f5bd0b；task 13f5c67d-08b7-424c-98dc-bce717490d83确有WORKING且受控模型已开始，CancelTask/GetTask及SSE为CANCELED。释放依赖后的迟到回调落SESSION_CANCELLED/CANCELLED，可靠turn_id等于该SDK task ID。

同context下一task c546b213-97fb-4d44-915c-20c83b883978实际运行；再次取消旧task返回不可取消，新任务仍WORKING，释放后COMPLETED。源2=平台事实2，两个turn分别取消/完成；平台浏览器已检查取消标签、无伪助手成功正文。此原生对账为先后两个任务；同时活动同context的精确隔离由真实线程/observer单测证明，不能说原Demo已验两个并行Task。

正常HTTP/SSE各1源=1事实=1turn，3span、父子链齐全、Replay问答同文。Java logs真实查询各0，token缺源仍缺数，图定义缺源有明确降级。这不是银行交易receipt或模型质量测试，也不证明远端模型计算被CancelTask瞬间强制终止。

截图：[取消回放](evidence/jiuwen-java-reliable-cancel-20261009/java-native-cancel-replay.png)、[当前Demo平台回放](evidence/jiuwen-java-reliable-cancel-20261009/java-current-demo-ui-platform.png)。作者实际看过这两张；显示系统java-jiuwen/producer java-jiuwen-e2e、取消状态或NATIVE_UI_OK，unknown用户与Token缺数不伪补。

## 4. 独立审查与遗留

[独立整包/专项审核](../../reviews/observability/jiuwen-independent-whole-review-20261009.md)覆盖主平台、适配、runner与指定测试。复审实际编译类及真实SDK队列，不启停服务/写DB：原取消竞态、typed query、平台覆盖、execution-side入队失败及raw RAG P1在当前源码/指定测试范围关闭，无新阻断性P0/P1/P2；不签整包Ready或生产批准。

下一批仍需：Java真实OTLP日志出口及同任务上下文/平台API/UI/ACL关联；原Demo同时活动多任务而非本轮先后隔离；无活动stream/同步query外部取消合同、INPUT_REQUIRED与可靠等待语义；callback前崩溃与持续基础设施故障；原生RAG和历史污染/复合AnyValue canonical；完整150 NOT_RUN按原案取证。全量green/独立代码审查不能冲抵这些门。

24 BLOCKED重新按逐ID JSON实测分组（不是凭包名估计）：

| 阻断组 | 数量 | ID与解除条件 |
|---|---|---|
| Finance真实终态 | 3 | OJ-E2E-03、OJ-LIFE-02/03；可控金融测试环境/账号及业务操作授权、receipt/SSE/fact逐项对账 |
| 客户Collector部署 | 10 | OJ-PY-02与TC-GATE-01..09；客户生效配置/版本/hash、可测环境与三信号/治理证据，本机不能代签 |
| 可选外部Trace Sink | 5 | OJ-SINK-02..06；隔离可控Tempo/Langfuse及Secret引用、故障不阻断/治理先行，不默认外发ReliableFact |
| Studio生产接入 | 6 | OJ-STUDIO-01..06；只读同构生产DB/可信身份、workflow mode1及query/UI整链，mode0无session不伪补；仍不启Studio前端 |

合计24；[全部174未签ID与解除条件](evidence/jiuwen-fourpack-20261008/formal-remaining-cases.json)仍可查，条目/判定本包未改。通用生产ACL/TLS/用户归属是另行交付门，不把它们额外计入上述24。下一执行顺序：真实Java日志先补，再按现行用例逐ID筛取本地可执行正反例/浏览器与DB证据；满足整案才改账本，其余保NOT_RUN。上述四组所需环境未具备时保持BLOCKED，不用夹具或模型文本解除。

## 5. 最终构建、制品与运行状态

| 组件 | 最终tests / failures / errors / skipped | 实际通过 / XML | 终检 |
|---|---|---|---|
| runtime app | 696 / 0 / 0 / 7 | 689 / 118 | 无排除install exit0；test loopback后无JVM退出超时警告 |
| solution extension | 487 / 0 / 0 / 5 | 482 / 77 | 无排除install exit0；旧S-21已执行，不再按旧无路由理由跳过 |
| Java Demo | 14 / 0 / 0 / 0 | 14 / 9 | forceCreation package exit0；内嵌app/extension均匹配最新安装制品 |
| 平台backend | 999 / 0 / 0 / 0 | 999 / 186 | 无排除package exit0；982基线新增17，本包8/其他作者9，不冒领 |
| 本仓runner/模型/账本 | 24 / 0 / 0 / 0 | 24 / 不适用 | 最终复跑exit0；首轮固定延时竞态1超时保历史 |

最终制品轮次java-original-20261009-024532：5/5、50.1s、runner exit0；Demo SHA 876b1b2f1ad31b1b1c30b2bbaac388affd3899b6f9c9f5d02483f770b509913a，extension SHA 709d26e137b6c23a2dd0daf5f26cd866e41454b99909a74834283a3fdeb5f9cd，app SHA f9425305913a92862bcf332a014e0f388fc151c0c74c9f829c029ec1d43e1acc。来源与内嵌路径见[制品证据](evidence/jiuwen-java-reliable-cancel-20261009/artifact-provenance.json)。此前成功轮与失败轮不覆盖最终制品记录。

app7跳过为JDK17虚拟线程4与Redis3；extension5为Redis1、另起平台端点专项1、未启用SkillHub外部依赖3。它们不是PASS，也不是全部Redis；恢复S-21后的487/5skip覆盖前轮487/6skip。实际无输出或未取退出码不作为成功。原Swarm四角色/正常链5/5与五页七Tab1/1对应新backend，未改前端不重签843历史全量。

末次独立审核补强S-21：原finally先release再quota0会掩蔽未取消工作者，reader.ready=false也不证明EOF；旧023251成功轮不是最后判据。改真实活动permit=1、闸门仍关闭时读取CANCELED且真实EOF、quota0及新请求result，finally仅清理；读worker也有界退休。定向1/1、最终全量487/5skip/77 XML exit0，独立核取消方法实际执行1.297秒。后续Demo与5例末次记录以本节最终轮次为准。

JVM结论只指退出超时关闭：新全量无30秒强退警告/退出线程.dump。历史及本轮Windows跨盘Boot Manifest绝对classpath的dumpstream提示仍存在（other has different root），不是退出线程转储，不称所有warning/dumpstream为0、不盲改argLine隐藏。

精选证据目录43个文件，XML仅保套件/用例/跳过理由、不提升properties；Java正常HTTP/SSE/取消/页面与新Swarm源/fact/页面证据均来自本轮。正常栈保持READY7/7，验收runner自有19304/19312已按PID/精确startUtc/exe清理，不删旧库/历史证据、不停止交接栈。表格/账本/秘密扫描及最终独立S-21复核结果追加于本节末，不据此代签日志或生产。

末次独立签字：只读复核真实JAR的构建/安装/内嵌三方散列、487/5skip XML/S21全部3方法及024532的5/5/source/fact/Replay，允许签可靠取消子包及恢复S-21，无新增阻断问题。明确排除日志、原生同时并行、银行receipt、229整案与生产，见[独立审核末节](../../reviews/observability/jiuwen-independent-whole-review-20261009.md)。

卫生终检：table_pipe_audit真缺陷0/exit0；验收账本四套自洽/exit0（只是基数与结构，不是全案PASS）；43证据含报告33个文本文件按本机实际凭据/token及私钥/JWT/Bearer模式扫描0命中，未提升登录state/原JUnit properties。19304/19312无监听、normal READY7/7，最终app/extension/Demo fork退出超时警告0；三仓git diff --check exit0仅换行提示。分支dev-jiuwen/HEAD9349d43保dirty，不提交推送、不删除旧库或历史证据。

## 6. 复跑方法

无需重装环境。先用PowerShell7从主平台目录执行，账号/token只读本机ignored文件，勿发到聊天。不要同时手工或让其他AI启停这些端口。

```powershell
cd D:\GitHub\mobile-ai-bank-demo
pwsh -NoProfile -File scripts/observability/restart-jiuwen-manual-stack.ps1 -Action status
```

若尚未READY，用[四形态手册](openJiuwen四种形态手工验收-1006.md)的启动方法，不手工kill占用者；本轮正常栈留下运行。源码变更先runtime app install再solution extension install，再Demo强制重包；即使只有测试变更也保双散列守卫。

```powershell
cd D:\GitHub\agent-runtime-java
mvn -f service/agent-service-app/pom.xml install
cd D:\GitHub\agent-solution
mvn -f common/agent-runtime-ext-java/agent-service-adapters/agent-service-adapters-agentcore-ext/pom.xml install
cd D:\GitHub\agent-runtime-java
mvn -f service/agent-service-demo/pom.xml -Dmaven.jar.forceCreation=true package
cd D:\GitHub\mobile-ai-bank-demo
pwsh -NoProfile -File scripts/observability/verify-jiuwen-java-demo.ps1 -ActiveCancellation
pwsh -NoProfile -File scripts/observability/verify-jiuwen-manual-stack.ps1 -Scenario normal
```

Java runner只占用自有19304/19312并结束后核身份停止；正常18766/18767/19091和19310不停止。脚本在测试中真实打开当前Java Demo页面发请求并点击平台链接，不只探活。若需手工保持Java服务另用手册，不把验收runner结束后的19304视作还在运行。

## 8. 2026-10-15 Java可靠性E2E离线预检

仅补测可靠性测试底座，不签原生E2E：ACK丢失代理、Java runner身份/制品守卫、事件对账合同及native reconciliation runner的5个pytest文件合计25/25通过；runtime取消/协议/查询7类测试53/53通过，extension事件/投影/限额并发6类测试45/45通过。活动取消/并行、崩溃前后和原Java UI 3个Playwright spec通过`node --check`，`verify-jiuwen-java-demo.ps1` PowerShell AST为0错误。选中三组共123/123通过，无失败/错误/跳过；精选摘要在`tmp/test/java-reliability-preflight-20261015.log`。

真实E2E未运行：当前共享观测端口9090/8765由共用平台栈占用，脚本通过`manual-current.json`取得backend URL并把服务事件与OTLP送入该栈；可靠崩溃测试会实际写入Outbox/Inbox/Fact并读取Replay。为避免在未隔离的平台上制造新记录，本轮只运行本地/临时测试fixture，没有启动Java Demo、独立ACK proxy、Collector或模型，也未连接共享平台。solution完整`-am` reactor曾先被不相关的`agent-core-ext-intent-suite`格式门挡住；不改动该文件，直接对目标extension模块离线运行，45/45通过。JaCoCo有class/execution-data mismatch警告，不据此报覆盖率。原生同时并行、非流式跨会话隔离、硬进程终止后可靠事件恢复仍待隔离平台实际执行；本预检不改变此前正式账本与Java子包判定。
