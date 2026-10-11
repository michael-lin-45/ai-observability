# Jiuwen 下一包：耗时真值、窗口性能与存储失败验证（1011）

当前阶段：本包限定开发/部署/回归已完成，默认fresh后端1079/1079、前端892/892及build、Java原Demo5/5、完整T0末次11/11均exit0；新增四案签收后正式71 PASS/134 NOT_RUN/24 BLOCKED。不是229案或性能整包签收。分支dev-jiuwen，保留既有dirty修改、共享历史库和旧失败证据，未提交推送。

## 1. 开发边界与变更

- TraceDetailVO的durationMs/totalDurationMs改为可空，增加durationStatus/durationReason；可信无父根优先，否则仅完整正序非偏移业务窗可以形成包络。缺数/全偏移返回null与WAITING_SOURCE/CLOCK_SKEW，有效零仍AVAILABLE/0。技术孤儿不是可信根。
- SpanDurationNormalizer仍保留既有超上限校正，但合法零、缺数、负数不得借技术子节点升级为测量。原偏移时间/负值不变。
- 前端normalizer、TVD模型、页头与瀑布标题分离可空测量和非负几何，无法测量显示不可用，不显示伪0ms。
- SQL按请求建SeriesIndex，二分(start,end]和每来源基线；不跨请求缓存、不减少96目录、授权/维度/derived operands/reset/混代或STALE判据。
- 存储故障测试使用独立mem H2和真实随机端口HTTP/JPA，容忍false/true及两个入口；共享库不改开关、不注故障。

## 2. RED、定向与源码回归

运行原始证据均在tmp/test/jiuwen-task6，正式摘要及精选证据另存本报告同名evidence目录。

| 证据 | 实际结果 | 范围 |
|---|---|---|
| nextpack-ui-red2-1011.log → nextpack-ui-green-1011.log | 7例2F → 7通过 | nullable E2E归一/模型/标题，不代真实页面 |
| nextpack-backend-red2-1011.log | 13例4F/0E | 3耗时反例及读预算2602436 |
| nextpack-backend-green-1011.log | 30例1F，预算62961超60000 | 保留失败、不放宽预算 |
| nextpack-backend-green2-1011.log | 32/32、exit0 | 索引5397、真实H2指标及存储HTTP切片 |
| nextpack-review-red-1011.log | 23例5F/0E | 独立复核新增5反例全命中 |
| nextpack-review-green-1011.log | 41例1F | E2E已null，节点primitive兼容0与测试范围不符，改验证原实体不造值 |
| nextpack-review-green2-1011.log | 43/43、exit0 | 20详情、3归一化、17真实H2指标、1预算、2预热功能 |
| nextpack-backend-full-1011.log | 默认fresh1072例1F/0E、exit1 | 预热1秒异步观察超时；实际线程有完成日志，不能签全绿 |
| nextpack-backend-full2-1011.log | 默认fresh1079/1079、197 XML、0F/0E/0skip、exit0、07:33 | target-20261011-054817；包含完整正文比较的真实HTTP/H2存储两档矩阵 |
| nextpack-frontend-full-1011.log | 104文件892/892、exit0 | 不排除用例；2786.81s，保留本轮实际耗时 |
| nextpack-frontend-build-1011.log | build41.47s、exit0 | chunk超过500kB警告保留，不是构建错误 |

后端签收命令必须默认fresh：在observability/backend运行 ./mvnw.cmd -o test。定向固定目录不能作为签收证据。预热测试改等待真实调用触发，不是预热业务全部完成，也不放宽任何生产/页面性能门。

## 3. 实际部署、原生应用、冷端与逐案

默认全量通过后，旧7进程按记录身份停止，数据库/日志保留；manual-20261011-135644实际READY7/7，统一9090/8765及原Swarm18767。新JVM先零scan冷端1/1、原SwarmUI真实任务与四角色登录5/5、五页面/七Tab1/1、重建计时1/1；接续指标首轮失败，随后单独补跑native1、SQL2、六面撤权6全部通过。首命令不是17/17全绿：8通过/1失败后停止，补跑9通过，失败保留。

休眠影响：用户确认期间确有休眠/暂停或明显卡顿。原始导出14:04:19.656～14:20:38.066空档978410ms，首完整5m边界等待345秒失败（实际17.1分钟）。同一不可变窗口05:59:40.135Z～06:04:40.135Z真实越界后，在metrics/native/closed-window-retry另存补跑831源点/63匹配/0失败，sourceWindowClosedBeforeQuery=true；没有缩窗/放宽等待或数值断言。只签已采集源→事实/数值正确，不由此签未暂停连续采集稳定性，亦不新增OJ指标正式PASS。

Java run143853原仓当前Demo5/5、1.1m、exit0：原页面→可靠事件/事实→同Trace/Replay，HTTP与SSE、取消身份负例及真实本地Collector日志→SQL/API/UI/撤权。当前仓前端是本地补充的Demo，不是官方Java前端或真实银行receipt；本轮未重跑上一包执行中取消/并行/崩溃全矩阵，不扩签生产可靠性。

完整T0首轮10 PASS/1 FAIL、exit1：ADM-02独立SQL在30305ms读到精确1/2/3，超过原30秒门。first_seen_at约28994ms只代表flush取时，不证明提交完成。旧探针每轮新启Java进程，最后两次读为29082/30303ms，存在边界观察粒度问题；保留原JSON和失败截图。补单JVM只读JDBC/准备语句100ms循环，启动/连接/查询均含首投递30秒预算，查询完成超门仍失败，不触发admin flush、不改生产PT30S。独立临时H2先4例2F→4/4（真实可见、精确计数、过期门、拒绝SQL注入），补强错误计数确实被读取后最终4/4。末次完整T0 11/11、1.8m、exit0，ADM-02为17409ms，之后API同值/他域空；这不反证首轮原事务一定在30秒内，不证明任意负载均满足PT30S固定延迟。

同轮实际Trace详情JSON两耗时null/UNAVAILABLE/CLOCK_SKEW、页头和瀑布标题不可用、原span -1000ms及时间/父边保持；SKEW-04注入前25→26，授权范围SQL/API=26，原平台卡片实际显示“因时钟偏移剔除26条”。精选截图已人工查看，不以组件测试代真实页面。

冷端记录第一请求至响应头、首屏DOM、七Tab落定；96项、授权全集、SQL、缓存关闭及同快照/scan0→1不变。前包7967/10200/14673ms不删除；本包不能只选更快样本，不外推生产P95或物理磁盘冷。

本轮休眠前冷端：6659/10910/14728ms，完整96项、相同8授权系统、SQL、无Redis命中，首次scan0→1，热49/87ms、主动refresh4932ms。最后scan2是主动refresh后，不混作首次扫描。HTTP较旧样本快，但七Tab未实质改善，性能问题仍OPEN；操作量5397不能代14秒整页收口。Vite冷模块/@vite/client等首次约1s、各Tab累计约3.7s仅是资源/交互观测，不等于因果归因或生产包性能。

优化后受控线程采样1/1、21.3s、exit0，实际取得17份Thread.print，样本见deduplicateFacts排序（6次顶部Comparator）、JSON解码、Hibernate实体加载/H2读取；未把“没采到某函数”当成完全消除。采样时三个主动重建6565/3624/3870ms、热28～36ms，均96项；有jcmd开销、非新JVM首次请求、范围仅native，不与授权全集冷端混作改善证据/P95。下一轮优先请求内授权数据批读/一次去重及解码复用，保源系列基线/legacy-keyed切换/混代/时效/derived/ACL；然后生产包前端冷模块与七Tab请求拆解。先加真实DB数值对等及读取/解析预算反例，再默认full、无暂停新栈冷端；不得缩目录、缩系统/窗口或跨请求放宽缓存身份来提速。

## 4. 当前账本与遗留

本包执行前历史67 PASS/138 NOT_RUN/24 BLOCKED（OJ94/T0135）。本次只回写TC-STO-03/04/06及TC-SKEW-04四个原案；重生成保留全部135条既有判定，只读重算为71 PASS/134 NOT_RUN/24 BLOCKED：OJ26/53/15，T045/81/9，总229不变。ADM-02更新复测证据但不新增PASS；LC140/SP8独立，不揉入229。账本自洽检查四套均exit0，完整余案见同名evidence/acceptance-remaining.json，不从1079个源码测试换算正式案。

存储03/04/06证据是默认fresh全量中的两档真实TCP/JSON/JPA/H2测试（25.752s和15.089s），不是mock；每档双入口分别999正常+1超长失败并重放，normal行保持999、PERSIST_FAILED 1→2。false请求500不承诺999原子回滚；true200/parsed999/failed1/partialtrue，重放parsed0。首次/重放/非法400/空合法200的完整正文逐项相等，仅去传输path/timestamp。断言摘要storage-http-summary.json；不复制含运行属性的原JUnit正文、不向共享库注故障。

24外门仍Finance3、客户Collector10、三方Sink5、Studio生产6。本地隔离故障不代客户Collector、生产DB/身份或外部金融receipt签收。

- STO05真实Collector部分失败重试行为、STO08脱敏短路性能尚待，不用本包HTTP测试代签。
- 剩余SKEW/查询/配置等按remaining导出逐案，仍须全部原判据。
- 节点SpanNodeVO缺数仍primitive兼容0，本包只签详情总耗时nullable、零与缺数分离；后续若扩展节点全链nullable需独立设计和回归。
- QRY06旧用例400/空集与当前查询fail-closed403存在判据差异，未趁性能包修改权限合同或直接改签；须核最新权威后同批同步用例/索引。
- 独立窄复核原3Important源码关闭，审核者未跑测试/平台；整包审核快照及生产门不自动改成零问题。详jiuwen-nextpack-duration-review-20261011。

- 当前两项增强：详情nullable E2E限定完成；SQL窗口复杂度优化完成，但端到端性能OPEN。主机暂停后的指标数值补跑通过，不签未暂停连续采集稳定性。
- 可复跑入口与余案守恒检查5/5及3/3；错误的根目录unittest模块调用出现1个导入错误保留，改正确文件入口后通过，不修改被测代码掩盖。新增JDBC探针使用已有Java17/H2，不安装依赖、无共享库写操作。

## 5. 复跑方法

在仓库根PowerShell7执行；只停止已登记且身份核对一致的自有进程，共享库保留。不要与其他人同时启停同一栈。

```powershell
pwsh -NoProfile -File scripts/observability/restart-jiuwen-manual-stack.ps1 -Action restart -Scenario normal -CaptureMetrics
pwsh -NoProfile -File scripts/observability/verify-jiuwen-manual-stack.ps1 -MeasureColdInsight -MeasureInsightLatency -VerifyMetrics -VerifyNativeRevocation
pwsh -NoProfile -File scripts/observability/verify-jiuwen-java-demo.ps1 -CaptureLogs
pwsh -NoProfile -File test/observability/run-t0-admission.ps1
python test/observability/acceptance_remaining.py --output tmp/test/jiuwen-task6/nextpack-remaining.json
python scripts/observability/table_pipe_audit.py
```

凭证由既有私密账号库读取，不抄到报告/命令行。冷端必须重启后首先执行，不能先访问洞察预热。

证据入口：[验证摘要](evidence/jiuwen-nextpack-clock-storage-performance-20261011/verification-summary.json)、[存储断言摘要](evidence/jiuwen-nextpack-clock-storage-performance-20261011/storage-http-summary.json)、[完整余案](evidence/jiuwen-nextpack-clock-storage-performance-20261011/acceptance-remaining.json)。真实日志仍在tmp/test/jiuwen-task6，各失败轮次不删；原报告/审核快照不覆盖。本轮最终交付卫生与READY核验见末次检查结果，不由报告生成即视为通过。

末次交付核验：精选证据实际25件，规则秘密扫描0命中，私密账号库/机器token原值逐字比对0命中（不打印秘密）；table_pipe_audit真缺陷0、git diff --check退出0、四套账本自洽检查退出0。新Java只读探针和Node用例均未被gitignore排除（git check-ignore无命中、退出1为预期）；当前分支dev-jiuwen及全部既有dirty修改保留，normal manual135644状态READY7/7，9090/8765/原Swarm18767可用。无提交、推送、清库或生产Collector/Sink/金融交易操作。
