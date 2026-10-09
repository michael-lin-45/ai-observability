# Jiuwen 原生源合同与新版原UI对账（2026-10-05）

## 1. 范围与当前结论

这是R00接续，不是Task7、OJ94/T0135/SP8整包验收。用户要求优先原生业务事件到平台对账，本轮沿用dev-jiuwen，不切分支、不提交推送、不创建子代理，保留其他作者在途改动。实际基线平台9349d43、Swarm dev-stable/78e161752e4a9db4f8bcd28b5b178cff76a4217a、core dev-stable/8089b291d。

源终态、durable正文掩码、重投身份、有界关闭与新版按session绑定的反例已修；去掉不可靠模型补值、补正旧registry兼容后，当前core产物下adapter全目录24/24。平台Trace结构化属性解析反例3失败0错误，修后定向96/96，最新后端无排除全量917/917、175份XML、BUILD SUCCESS；运行器安全/可入库检查4/4，均退出码0。原UI第六轮加强模型语义和父链闭合后1/1、exit0，正常回合纵切片已收口，R00完整业务矩阵仍未完成。平台生产仅本包修改Trace属性解析切面，保其他作者kind/分页；917包含当前工作区其他作者新增测试，不把全部增量算成本包，不重签旧前端816/平台19。

本机确定性模型只代替外部模型依赖，原始Swarm UI、Gateway/AgentServer、Rail/SQLite、实际平台、Collector和浏览器都实际运行。不是Finance权威交易receipt、真实模型质量、客户Collector或生产ACL/TLS验收。

## 2. RED → GREEN证据

当次目录：`tmp/test/jiuwen-resume-20261005/`。日志保留失败原文，不用第二次结果覆盖第一次。

| 检查 | 有效RED与问题 | GREEN与边界 |
|---|---|---|
| 外层终态、取消、源掩码、持久producer | source-contract-red2.log：8失败、0错误、exit1。首轮6失败2通过中内层ctx缺session，补真实session后重跑，不拿弱夹具当充分证明 | 模型尝试异常不再重复TURN_FAILED；真实SDK lifecycle取消finally输出CANCELLED；四类字符串先掩码再截断；重投header取body |
| worker关库时ACK竞态 | close-red.log：1失败、exit1；第一轮20通过但线程警告，不接受假绿 | adapter-green2.log：21通过、exit0；停止新领取，在途ACK落库后worker finally关库，close等待最多4秒 |
| 隔离SDK产物门 | overlay-red.log中的新增用例1失败、exit1；旧runner未拒绝外部overlay路径便进入登记 | runner-green.log：3通过、exit0；仅接受本仓tmp/test内0.1.16 metadata及package，校验先于登记/启动 |
| 新版run-root按session绑定 | root-red.log：1失败、exit1；真实SDK注册双root，source trace仍NULL | adapter-current-core2.log：22通过、exit0；双session跨任务正确绑定，解绑迟到owner不借唯一外国root |
| 混合属性与OTLP事件查询 | trace-structured-red.log：3失败、0错误、exit1；事件数组导致chat/model/identity全部丢失 | trace-structured-green.log：96通过、0失败/错误/跳过、BUILD SUCCESS、exit0；含新增4例及既有Trace/OTLP/Jiuwen |
| 禁止进程模型覆盖实际请求 | model-stamping-red.log：1失败、exit1，actual-request-model被process-default覆盖 | 去掉外层latest-name和MODEL_NAME补模型，adapter-current-core3.log：23/23 exit0 |
| 新API存在时的旧registry兼容 | legacy-binding-red.log：1失败、exit1；新registry无当前owner导致旧host精确绑定未被读取 | adapter-current-core4.log：24/24 exit0；先core精确owner，再旧registry同session，两个都没有不借外国current span |
| 复跑脚本可交付 | runner-tracking-red.log：1失败、exit1；原生runner被全仓ps1忽略规则排除 | .gitignore仅加此单文件例外；runner-green2.log：4/4 exit0，不开放tmp调试脚本 |

后端全量：`backend-full.log`，917通过、0失败/错误/跳过，exit0；构建目录`tmp/test/maven-targets/observability-backend/target-20261005-024727`，逐XML实测175份/917例，未排除任何测试。测试期开发安全配置警告保留；不是生产部署验收。

adapter绿色日志有四条上游弃用警告，未隐藏；最新没有关库后台线程异常。24条单测不是24条正式验收ID。源单测取消、恢复配置和采样0不等于原UI取消、真实进程重启和采样0端到端已验。

## 3. SDK产物与真实失败轮次

共享Swarm .venv内openjiuwen也标0.1.16，但direct_url来源为d4ae18195ca841f8963cf509102745caac98f842，缺当前Swarm导入的TODO_GENERATION_TOKEN_SESSION_KEY。版本号相同不能替代commit/产物取证。

1. run1=`20261005-095227-44023450`：native-reconciliation-run1.log，exit1；在原生服务启动时因缺SDK API失败。没有回滚Swarm或修改共享site-packages。
2. 当前core实际uv build成功exit0，产物`core-wheel/openjiuwen-0.1.16-py3-none-any.whl`，SHA256=`c1d000a7e332937644f1879573fc066acefd6e641f67fb0d9aa5b47909ee3e54`。uv --target安装在Windows PE资源更新失败（core-overlay-install.log，exit1）；失败目标保留。可信本地wheel解包到新的core-overlay2，运行器仅用PYTHONPATH，不依赖wheel内CLI launcher。
3. run2=`20261005-100336-8bbac808`：native-reconciliation-run2.log，exit1；原UI实际完成，两源事件、丢ACK后SENT、平台事实和turn正文断言已过，断在trace_id=NULL。不能把这些通过子判据写成整条E2E成功。
4. run3=`20261005-101716-d41b4960`：native-reconciliation-run3.log，exit1。同trace守恒已过，新增模型语义断言失败。独立H2 SELECT只查长度/键位置，两个模型行长度13629/20499，均有chat/model和otel.events，查询却空；已确认平台字符串Map解析遇数组失败，不是源没发。错误原始截图/数据库留存。删除Rail latest-name和进程模型名补值，不能用该伪span单测签真实模型。
5. run4=`20261005-103519-b575d158`：native-reconciliation-run4.log，exit1。API只有两条Gateway span，原断言仅等任意span到达便查模型；AgentServer独立BatchSpanProcessor尚未发送就提前失败并清理服务。修正为45秒内轮询实际chat语义到达，不固定睡眠、不降低模型/父子/瀑布判据；保留失败证据，不因此回退解析修复。
6. run5=`20261005-104207-ea65037f`：native-reconciliation-run5.log，1/1、exit0；源事实2/turn1，正文、chat/model/GEN_AI、瀑布4、日志2及原页面已过。API初始只收到AgentServer5条，后续独立DB SELECT核最终Gateway2条亦在，同trace最终7条。不是丢span，原始快照为中间态，保留不改写成7；测试再强化45秒内等模型语义及全部父引用闭合，用run6作最终证据。
7. run6=`20261005-105417-a0e42158`：后端全量结束后串行执行，native-reconciliation-run6.log，1/1、exit0（37.6秒）。45秒内同时等实际chat语义和本夹具全部非空parent引用闭合再留证：2个源事件与2个事实、15字段及可信system一致、1 turn、丢ACK重投去重；7 spans、业务瀑布4、模型语义1、OTHER3、真实生命周期日志2。当前SDK实际导入core-overlay2，正常输入/输出在原UI和平台Replay均可见。无graph definition保留“无图定义”，不猜路径。

每轮独立H2库和native-workspace保留于`tmp/test/jiuwen-task6/<run>/`。`native-core-provenance.json`记录实际导入module路径、版本、TODO API和overlay请求；最终轮实际路径为core-overlay2。core仅原有uv.lock脏，上游RailManager实例注册修复沿用上一包，未在本轮再次改上游。

### 最终精选证据

目录：[evidence/jiuwen-native-source-contract-20261005](evidence/jiuwen-native-source-contract-20261005/README.md)。实测13件：8份JSON与5张原页面截图。来源是run6，不以run5中间快照替代最终数据。

- [对账汇总](evidence/jiuwen-native-source-contract-20261005/reconciliation-summary.json)、source-events/platform-facts/session-projection：同一原生回合的源事实、平台事实与查询投影。
- actual-ack-retries：真实consumer先202、代理丢ACK回503、源重投获duplicate200；不是mock投递。
- native-trace/native-platform-logs/native-core-provenance：父子集合、模型原生语义、同trace日志及实际SDK产物路径。
- native-source-turn/native-platform-replay/native-platform-waterfall/native-platform-run-view/native-platform-log-query五张PNG均已人工查看。Replay仍显示缺源token/轮次耗时为0及“规则模式”，这是待整改项而非测得0；会话事件区间和Trace E2E窗口不能未经定义强行等同。Run View如实无图定义。

session=`web_1a109ff07bf_6bb48b9910ff`，trace=`16adf98583c791cc7f466b46d430cbe0`，system=`native-jiuwen`，producer=`native-jiuwen-e2e`。fixture没有外部未观测parent；本次闭链断言不得机械用于含远程未知parent的一般生产Trace。

## 4. 可复跑方法

PowerShell7运行，凭据只放进程环境，不写脚本/报告。先确认独立端口空闲；运行器遇已有监听拒绝，不盲杀他人服务。构建或解包SDK时使用新的验收目录，不覆盖旧产物或共享.venv。

```powershell
uv build D:/GitHub/openjiuwen-agent-core --wheel --python D:/GitHub/jiuwenswarm/.venv/Scripts/python.exe --no-python-downloads --out-dir D:/GitHub/mobile-ai-bank-demo/tmp/test/your-new-run/core-wheel
D:/GitHub/jiuwenswarm/.venv/Scripts/python.exe -m zipfile -e D:/GitHub/mobile-ai-bank-demo/tmp/test/your-new-run/core-wheel/openjiuwen-0.1.16-py3-none-any.whl D:/GitHub/mobile-ai-bank-demo/tmp/test/your-new-run/core-overlay
$env:JIUWEN_NATIVE_CORE_OVERLAY='D:/GitHub/mobile-ai-bank-demo/tmp/test/your-new-run/core-overlay'
$env:PYTHONPATH=$env:JIUWEN_NATIVE_CORE_OVERLAY
D:/GitHub/jiuwenswarm/.venv/Scripts/python.exe -X utf8 -m pytest adapters/openjiuwen-python/tests -q -o addopts=
# OBS_E2E_ADMIN_USERNAME / OBS_E2E_ADMIN_PASSWORD由执行人设置，不落盘。
pwsh -NoProfile -File scripts/observability/run-b1-task6.ps1 -BackendPort 19091 -UiPort 18766 -NativeReconciliation
```

运行器先启动隔离平台/真实认证改密，再准备原始Swarm工作区、Collector和本机模型/丢ACK代理，启动原始应用前端；测试通过原UI发送无工具/无交易输入，不向平台补造事件。对账检查源event集合与平台15字段、可信system、同turn/trace、真实正文回放、结构树/业务瀑布、无定义不猜路径和日志。停止只针对运行器创建的进程树，独立库和证据不删。

安全前置检查：`python test/observability/native_reconciliation_runner_test.py`。完整运行方法仍需R18逐载体汇编，本节不代表Java/Studio/Finance交付手册已完成。

## 5. 仍未闭环

- 原UI失败、取消、真正source进程重启、采样0及工具/多Agent矩阵；有状态Rail缓存通用隔离未证明。本轮正文是短文本白名单投影，512截断以外的长正文/文件/引用payload尚不证明完整持久回放。
- SessionMaterializer把缺失token/轮次耗时投影成0；SessionService又把NULL补0，前端已有缺数分支不能补救错误数值。SESSION_CANCELLED当前只变session状态、未关闭对应turn。需独立RED与后端/原UI回归，不以源单测代签。
- Rail模型latest-name/进程MODEL_NAME补值已移除，adapter24/24，run6已验证当前SDK正常回合的原生chat/model语义及GEN_AI/瀑布；不据此证明旧SDK、多模型路由与并发回调均正确。
- Trace token breakdown还单独使用字符串Map读取，合法事件数组下可能丢失已有token；与未提供值被Session投影补0是两个缺口，纳入R11下一包反例，不用本轮chat语义修复代签token准确性。
- Java并发隔离与原应用矩阵、Studio一期backend-only轨A仍需推进；Studio Demo已被其他复核发现schema错误，须按ComponentType与官方模板重生成，不直接运行错误夹具。
- 外部Finance receipt、客户G-OTEL-1和生产ACL/TLS仍需可控环境。MySQL按用户新裁决延期，不是本期必做。

全量去重清单见`docs/reviews/observability/jiuwen-remaining-work-inventory-20261004.md`，本报告不改正式账本整案判定。

## 6. 收尾检查

最终证据实测8 JSON/5 PNG；精选文本与报告按档④四类模式、私钥标识和当前运行时凭据检查无命中，五张PNG另已查看。此检查不等于通用生产PII认证。运行器退出后11个本次独立端口均无监听，未停止他人进程，库/失败轮次保留。`table_pipe_audit.py`真缺陷0、`acceptance_ledger.py --check`自洽（OJ94/T0135/SP8/LC140）、`git diff --check`exit0；CRLF转换告警保留。验证日志`tmp/test/jiuwen-resume-20261005/final-evidence-check.log`。无提交推送，其他作者在途文件保留。
