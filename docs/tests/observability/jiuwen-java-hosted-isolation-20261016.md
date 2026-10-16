# Java 非默认 hosted 请求观察隔离验证（2026-10-16）

限定完成：非默认`JiuwenCoreAgentExtHandler`改用可信请求Span及独立Session请求标识，保留实例本地观察协作者；取消后复用活动Rail有界退休。新行为反例7项全红后，相关定向67/67、扩展全量545项（540通过、5跳过、0失败/错误、81份当次XML）。默认原Demo八案本轮8/8；真实hosted示例定向补跑2/2，退出码0。不是同一次10/10。正式164 PASS / 41 NOT_RUN / 24 BLOCKED不增签。

## 入口与复跑

设计：72 N.26.3；计划`docs/plans/jiuwen-resume-20261004/java-hosted-request-isolation-1015.md`。

```powershell
# 全包：默认原UI八案，再跑hosted两案
pwsh -NoProfile -File scripts/observability/run-jiuwen-java-reliability-isolated.ps1 -HostedJar D:/GitHub/agent-solution/common/example/multi_react_travel_hosted_demo/target/multi-react-travel-hosted-demo-0.1.1.jar

# 只重跑hosted：仍建新独立平台/库，不复用共享服务
pwsh -NoProfile -File scripts/observability/run-jiuwen-java-reliability-isolated.ps1 -HostedOnly -HostedJar D:/GitHub/agent-solution/common/example/multi_react_travel_hosted_demo/target/multi-react-travel-hosted-demo-0.1.1.jar
```

两个入口均先核真实JAR及内嵌extension/app/spec/base-adapter四SHA；缺失hosted制品、HostedOnly未给制品、未知参数均前置拒绝。默认入口的session-event开关/producer/outbox显式传参，不依赖终端残留配置。随机管理员及口令仅进程环境，通过真实API改密；写入目标只限本轮owned H2。真实hosted示例来自`agent-solution/common/example/multi_react_travel_hosted_demo`，是原生ReActAgent HTTP/A2A服务，没有业务UI；默认原Demo UI回归与平台回放截图不能冒称hosted业务UI。模型是受控loopback依赖，不是真客户Provider或银行。

## 问题、修复与保留的失败

1. 开工17输入核对仅`OtelRailBinding.java`变化，已退回旧API，默认handler因缺4参数重载编译失败。保留`java-hosted-baseline-red-20261015.log`，恢复请求重载/退休后既有25/25通过。上包报告仍是当时制品事实，不是漂移后源码可编译证明。
2. Ext原实现通过conversation桥取父Span；AgentManager又是可选的，不能认为所有Ext入口都天然per-Task隔离。7项实际行为RED命中query/stream借foreign父Span、缺失/invalid载体借桥、旧/query借ambient、独立Session标识缺失及取消提前注销。修复后67/67。
3. hosted只用可信`ServeRequest.observationContext`，缺失/无效不借桥/ambient；内部请求标识来自有效Trace/Span，仅写请求Session配置，不从客户端metadata取。`request-context`快照开关关闭不关闭安全隔离。非hosted旧/query无HTTP载体时保独立chain root，不伪接HTTP。保持guardrail、工具、Agent生命周期、实例egress/audit/carrier与原终态合同。
4. 入口反例发现旧PowerShell非高级脚本会忽略未知参数，首次错误地起了owned Task6编译树；已按PID/path/创建时间回收，保留`20261016-000153-7f5722cf`，未到业务测试阶段、未涉及共享服务。安全RED补不存在JavaRoot后再证预期缺项；加入CmdletBinding拒绝未知参数。初次超时不是通过。
5. 首轮`20261016-001111-f976ad87`默认八案8/8；hosted HTTP/SSE通过，取消案的源终态/父链/Replay已通过，但最后错误断言turnId等于taskId。Ext既有澄清合同为每用户输入mint独立turn，多轮可共用Task；不能为让测试绿而改成task身份。按显式请求Trace对账原Task、源turn及平台后，补跑`20261016-002356-8b20b70e`两案2/2，原失败保留。

## 实跑与停机对账

| 范围 | 当前证据与结果 |
|---|---|
| 默认原UI、HTTP、SSE | 首轮3/3，当前上游Demo页面真实提交、canonical平台回放、三视图/日志原断言 |
| 默认活动取消、同sid双Task、跨sid非流式 | 首轮3/3，模型wire计数2、仅目标Task取消、各自Trace及可靠轮次/日志 |
| 默认持久终态ACK丢失硬终止/重启 | 首轮前后各1/1，稳定eventId/sequence/payload及唯一事实/receipt；非银行receipt |
| hosted双实例同sid HTTP非流式/SSE | 补跑1/1，两个请求在模型真实重叠，指定Trace各自拥有HTTP/chain/GEN_AI及闭合父链；平台同会话两独立turn |
| hosted双实例同sid仅取消A | 补跑1/1，A/B均working、模型计数2，A取消时B仍working并最终完成；源/平台CANCELLED与COMPLETED分别属于请求Trace，turn与原Task通过该Trace对账；平台页面实见两轮取消/完成 |
| 首轮停机后完整对账 | SQLite mode=ro；owned H2 IFEXISTS、仅SELECT（不称连接级只读）。14源SENT=14 Inbox PROCESSED=14 Fact，event/producer/session/sequence/turn/trace/type/status逐字段一致，10会话/14 Trace |
| 补跑停机后完整对账 | 4源=4 Inbox=4 Fact同样逐字段一致，2会话/4 Trace；两轮数据库独立，不合并统计成一库18条 |
| 清理和共享保护 | 首轮8个已记录PID/path/startUTC身份均已结束；补跑4个源服务身份均已结束，自有平台19090/18765释放（补跑未提前记录平台子PID，不冒称6个身份全核）。9090 PID60920、8765 PID46420及manual-current SHA均同；两轮hosted JAR及四依赖SHA相同 |

模块无排除全量安装成功；默认Demo与hosted示例强制重新打包成功。Runtime仅Demo打包跳过测试，不声明整个Runtime测试全绿。545较上包537增加8，其中本包新类7项，另1项是原有Ext SessionEvent测试的输入差异，不全部归本包。5项跳过仍为Redis hosted专项1、独立平台probe1、SkillHub3，不算通过。

runner/模型合同首轮18/18，补HostedOnly前置门后runner5/5；未再次重复无改动的模型套件。合计当前相关合同19项有证据，但不是一次19项运行。补跑期间短暂尝试增加同实例用例，发现浏览器已加载原两案后即撤回；未执行/未计该新增案，也不主张测试spec在全时段冻结。最终执行的两案与当前文件一致；产品源码和制品未改。

## 文件、边界与下一步

上游agent-solution修改：`OtelRailBinding.java`恢复兼容请求绑定/退休并增加带实例依赖的7参数重载；`JiuwenCoreAgentExtHandler.java`改精确父Span、独立Session标识及缺源处理；新增`JiuwenCoreAgentExtHandlerRequestObservationTest.java`。没有改agent-core-java或上游示例源文件。

本仓修改三个Java Task6 runner、hosted原生E2E及runner合同；平台生产查询、前端组件、共享库均无需改动。测试原始产物在上述两个ignored run目录；精选证据见[evidence/jiuwen-java-hosted-isolation-20261016](evidence/jiuwen-java-hosted-isolation-20261016/)。没有提交或推送。

本包作者复核不代独立整分支审核。真实hosted同实例同sid并发、DeepAgent派生回调/远端委托egress并发、无HTTP载体旧/query并发未作本轮原生验收；合成回调和跨实例证据不能代签。hosted自定义执行边界日志未在本包新增，默认Java日志继续沿八案回归；未发布graph.definition仍collected/WAITING_SOURCE，不按span顺序猜路径。真实银行receipt、客户环境门、完整TC-REG-03及性能/最终独立审核仍OPEN。

收尾检查：精选实测36件（manifest及35件数据文件），35个SHA逐项核验通过；精选加本报告/专项计划38件扫描零命中。另扫两个runner、hosted spec和计划时有3处静态规则命中，逐条为已有本地模型测试常量、环境token引用和新增同一本地模型测试常量，不含真实凭据；不把该源码扫描说成零命中。表格列数体检真缺陷0，四账本自洽，相关diff whitespace检查退出0。当前21输入快照收尾SHA无变化；此为收尾快照核对，不替代前述全时段冻结缺项。已目视原Demo真实回复/平台深链及hosted平台两轮取消/完成截图。没有部署共享栈、提交或推送。
