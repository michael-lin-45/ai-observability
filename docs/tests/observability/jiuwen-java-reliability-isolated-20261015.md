# Java 原生可靠性隔离整包验证（2026-10-15）

最终限定完成：默认Java高码handler请求级Rail隔离与取消退休修复，定向25/25；扩展全量537项（532通过、5跳过、0失败/错误），最终原生8/8、runner退出码0。停机后完整对账10源=10 Inbox=10 Fact，8会话/10 Trace；并发日志源4=库4=API4。正式164 PASS / 41 NOT_RUN / 24 BLOCKED不增签，OJ-JAVA-07仅补强证据。下文待完成与失败均为阶段历史，最终以本报告末节为准。

## 范围、入口及测试说明

设计依据为72 N.26.2与`docs/plans/jiuwen-resume-20261004/java-request-rail-isolation-1015.md`。执行：

```powershell
pwsh -NoProfile -File scripts/observability/run-jiuwen-java-reliability-isolated.ps1
```

入口创建本轮随机管理员并通过真实API改密，使用专属H2、后端19090、UI18765；Java、Collector、模型和ACK代理使用自有动态loopback端口。用户共用平台9090/8765及manual-current不作为测试目标。运行结束后按PID、可执行路径、启动UTC回收Java/Collector/模型/代理；Task6回收自有后端/UI进程树。原始证据位于ignored `tmp/test/jiuwen-task6/<run>`。

Java UI来自agent-runtime-java当前仓的Demo页面；模型是本地受控HTTP依赖。此次验证链路、任务隔离和持久事件恢复，不证明真实客户LLM质量或银行receipt。

| 子案 | 操作与必要判据 |
|---|---|
| UI | 当前Demo页面提交查询，点击canonical回放链接，在本轮隔离UI看到同session结果；浏览器只将固定8765深链映射到本轮UI |
| HTTP / SSE | 两种原生入口分别对账SQLite源事件、平台事实、Replay、相同Trace、三视图及日志 |
| 活动取消 | 模型真实请求被持有，Task working后取消，终态CANCELLED；旧task不能取消同session的下一Task，后者完成；源/库/API日志4条逐turn核对 |
| 同会话并发 | 两个真实A2A Task同时working、模型计数2后只取消一个；两条事件分别CANCELLED/COMPLETED，distinct trace、各自闭合父链和GEN_AI、Replay两turn及独立日志 |
| 跨会话非流式并发 | 两个HTTP请求同时到达模型，放行后各自完成；源/事实/输入/Trace一一对应，Span ID不重复 |
| 崩溃前 | 原生请求终态已持久化，平台已收事件而代理扣留ACK，SQLite仍PENDING，保存eventId/sequence/payload SHA |
| 崩溃后 | 校验进程身份后强终止、同制品同SQLite重启；eventId/sequence/payload SHA稳定，平台唯一事实、最终200 receipt、源SENT、Replay完成且保留输出 |

## 阶段证据和问题处理

- 基础run `20261015-195815-c03280ae`：UI/HTTP/SSE 3/3，崩溃前后各1/1，合计5/5。原生并发当时未纳入，不外推。
- 扩大run `20261015-201908-3b1ada82`：UI/HTTP/SSE 3/3；活动取消与跨会话非流式通过，同会话并发失败，因阶段硬门未进入崩溃测试。保留原失败。
- 同sid并发源Outbox两条SENT、模型计数2、Task不同、event traceId不同；H2中两组chain/llm Span落在第二个HTTP Trace。根因：conversation桥取父Span被覆盖，且两条sessionId过滤Rail交叉命中。
- 新反例首轮因新请求级构造器未提供而编译失败，增加兼容构造后行为RED为19例3F/0E，分别命中重复hook、错误标识接受、Session标识缺失。修正后定向23/23、0F/0E/0skip。日志`java-request-rail-red-20261015.log`、`java-request-rail-red-behavior-20261015.log`、`java-request-rail-green-20261015.log`保留。
- 全量首次命令未给带点的Maven属性加引号，PowerShell将其误传为lifecycle phase，未执行测试；原失败保留。重跑命令已将`-Dmaven.jar.forceCreation=true`整体引用。
- 请求级第一修后run `20261015-221656-d6e56eb7`：原UI/HTTP/SSE 3/3、活动取消与跨会话非流式通过，同sid并发仍失败；已保存的Trace证明模型Span回到自己的traceId，但chain父Span缺失。直接close过早注销Rail，Core后台AFTER_INVOKE收尾回调丢失。新增生命周期反例5例1F/0E复现；补修后定向25/25、0F/0E。请求级活动Rail延后到所属AFTER_INVOKE注销，缺回调最多60秒daemon兜底，取消不等待，晚回调幂等；Core已编译的回调分发使用快照，可在回调中移除注册。第二次全量和整包继续执行，原失败保留。

## 修改文件与原因

agent-solution采集扩展：`OtelJiuwenCoreAgentHandler.java`使用可信请求Span，独立请求Session env携带标识；`OtelRailBinding.java`新增兼容重载及取消后的有界退休；`SessionFilteredAgentRail.java`请求级双重匹配及活动invoke计数。三个对应测试文件补回归。无需修改agent-core-java、平台业务查询或共享数据库。

本仓：Java Task6 runner串接既有并发3案，受控模型cancel/defer模式，增加Collector源日志文件出口；原Java UI E2E只在浏览器将canonical深链转入owned UI，产品链接仍为8765。并发用例补每turn日志对账与提前保存源/事实证据。

## 尚未签收的边界

最终8案、新扩展无排除全量、重新打包指纹和清理复核已由下方执行补记关闭。没有terminal落盘的任意业务中途崩溃恢复、遥测无损、真实银行receipt、其他旧Rail/hosted扩展路径并发及完整原18文件102案、最终独立整分支审核均不由本包代签。

## 最终执行与精选证据

最终run：`tmp/test/jiuwen-task6/20261015-223725-059d9694`。原Demo UI/HTTP/SSE 3/3，活动取消/同会话并发/跨会话非流式3/3，ACK丢失持久终态崩溃前后各1/1；外层退出码0，四份Playwright last-run均passed。

- Extension无排除全量：537项、0F/0E/5skip；按当次执行日志匹配80份XML重算，532项实际通过。5项跳过为HostedTrajectoryRedisTest 1、独立平台probe 1、SkillHub 3，不算通过。定向25/25，runner/模型合同16/16。日志分别为ignored `java-rail-retirement-full-20261015.log`、`java-rail-retirement-green-20261015.log`。Runtime只对Demo强制重包，不声明Runtime全量测试绿。
- 并发两Task在release前均working且模型wire计数2；取消A、B完成。两Trace各一个GEN_AI，父链闭合且不交叉；列表/detail耗时分别等于各自HTTP root。可靠事件与两turn、每turn开始/终态日志均匹配。
- 硬终止前终态已落盘、代理返回503而平台已接受；重启后仍是同eventId/sequence/payload SHA，最终源SENT、平台单事实、Replay completed并保留输出。源attempt=6、代理最后backend/source均200，重试未新增事实。
- 停机后补查：SQLite mode=ro；H2沿AUTO_SERVER/IFEXISTS只执行SELECT，不称连接级只读。10条Outbox全SENT，10条Inbox全PROCESSED，10条Fact身份/序号/turn/trace/终态逐项相同；8会话、10 Trace。并发源日志与重新读取的DB日志、已验API日志各4条，trace/span/turn/message/outcome/service逐字段一致。一次性取证脚本为ignored `tmp/test/java-rail-retirement-poststop-1015.mjs`，正式可复跑8案仍由上述runner负责。
- 清理：7个自有PID/path/startUTC身份均已结束；19090/18765释放。9090 PID60920、8765 PID46420及manual-current SHA与运行前相同；本包17个源码/测试输入SHA无变化。没有部署到共享栈。
- 目视已核原Demo回复、同sid两turn不同Trace及取消/完成状态、结构树/瀑布、无定义collected运行图。原生未发布graph.definition，运行图保持WAITING_SOURCE，不作已执行业务路径验收。

精选目录：[evidence/jiuwen-java-reliability-isolated-20261015](evidence/jiuwen-java-reliability-isolated-20261015/)，实测34件（含manifest，清单校验33件数据文件）。`build-results.json`、四份last-run、制品指纹、两轮失败、源码清单、停机复核与完整对账、关键页面均保留；manifest记录精选文件SHA。报告外原始SQLite/H2、日志及失败截图仍在ignored运行目录。表格列数体检真缺陷0、四账本自洽；精选与本包报告/计划共36件秘密扫描命中0。

作者复核结论：本次修复限定默认`OtelJiuwenCoreAgentHandler`路径。另一路`JiuwenCoreAgentExtHandler.bindOtel`仍有通过conversation桥选择父Span的代码；其每Task独立Agent降低共享Rail交叉，但精确请求父Span及取消收尾尚未在本包实跑，列入下一包核验，不以本次默认路径8/8覆盖。最终独立整分支审核仍待；没有提交或推送本包。
