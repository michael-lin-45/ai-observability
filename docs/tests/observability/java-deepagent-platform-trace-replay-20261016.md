# Java DeepAgent Hosted Egress 到隔离平台 Trace / Replay 测试方案与用例

## 1. 目的、依据与状态

依据 80 v0.2 与实施计划 java-deepagent-platform-trace-replay-1016.md。验证真实 hosted DeepAgent 的 OTLP spans 与真实 SessionEvent 是否进入同一个隔离 system，并能由用户授权的观测平台 UI 查询、回放及在所有进程停机后只读对账。

本测试件是新增专项，不改变正式验收总数 164 / 41 / 24，不增加正式 PASS，不替代 DEE-09 原有 same-session 判据，也不签手机银行 UI、金融 receipt、失败/取消、Studio 或 OTLP/protobuf 原生接收。

状态：2026-10-16 Run 07 完成，DEE-PLAT-01..10 专项10/10 PASS。完整 hosted egress、隔离平台和 Collector、真实观测台 UI、权限负例、lost-ACK重试与停机后只读对账均实际执行。源码闭包沿用 00 R-51/OJ-DD-14 锁定的 Core 0.1.16/930、Runtime 0.1.3、Ext 0.1.2，dependency tree 与关键制品 SHA 已核验。共享9090/9092/8765运行前后均无监听，本轮恢复后的历史数据库未连接。正式验收仍为164/41/24，不增加正式 PASS。

## 2. 核心取证合同

- 真实 Agent A、Agent B、loopback 确定性模型与 A2A 记录代理来自当前 DeepAgent egress 示例；Agent B 不开启 SessionEvent producer。
- Agent A 的 OTLP/protobuf 指向本轮 Collector，由 Collector 以仓库已有 JSON exporter 转发至隔离平台。平台查询出的 Span 数大于零才证明持久 Trace。
- Agent A 的 SessionEventOutbox 使用新的 SQLite 文件。其出站端点指向 loopback 测试代理；代理在内存中只解析 event_id、producer、session_id、turn_id、sequence、trace_id、event_type、业务终态，再把原请求透明转发给隔离平台。
- 禁止 SQLite reader SELECT event_json；禁止把请求体、safe projection、提示词、响应正文、Bearer 或原始响应写入日志、manifest、截图或报告。
- Outbox 停机后只投影 event_id、session_id、sequence_no、delivery status、attempt 等独立列；producer 来自本次配置。代理生成的 allowlist manifest 与 Inbox / Fact 联合核对余下身份。
- 测试只使用不同 conversationId；同 sid 第二请求被拒绝不视为本案失败，也不能用本案代签同 sid。
- 图定义缺失时应显示 collected spans 与 WAITING_SOURCE；不得按 span 时间、Span 父链或出现顺序推断业务路径。

## 3. 一次性运行前置条件

1. 记录 agent-core-java、agent-runtime-java、agent-solution 的 revision、工作树差异摘要、依赖版本和最终制品 SHA-256。当前闭包基线按 00 R-51/OJ-DD-14 锁定为干净 Core `v0.1.16`/`origin/930`，Runtime `0.1.3` 与 solution/Ext `0.1.2` 使用其 manifest 已记录的源码快照。
2. 使用 run 专属 Maven 仓构建与执行；本轮真实闭包 `source-closure-20261016-09` 已通过。若后续源码或依赖选中版本改变、来源不明的 m2 制品无法排除，状态仍为 BLOCKED，不启动平台。
3. 为 backend、UI、Redis、Collector OTLP、Collector health、Agent A/B、A2A proxy、模型 fixture 分配新的 loopback 端口。确保与共享 9090、9092、8765 不冲突且无 fallback。
4. 新建唯一 tmp/test run root，包含 H2、Redis 目录、SQLite Outbox、Collector config、日志、脱敏 manifest 与 Playwright output。不得清理或复用旧 run root。
5. 为临时数据库生成管理员凭据和 machine token，只注入当前进程环境；manifest 只能写“已注入”，不保存值。
6. 仅在隔离 H2 中登记 deepagent-e2e 和 deepagent-e2e-producer，并将 service.name deepagent-e2e-agent-a 指向同一 system。
7. 如果无法获得本机独立 Redis、测试 Collector、临时身份或可隔离浏览器服务，标记相关用例 BLOCKED，不连接共享手工栈。

## 4. 批量运行方式

实际完整运行命令：

~~~powershell
pwsh -NoProfile -File test/observability/run-deepagent-platform-e2e.ps1 `
  -AgentCoreJavaRoot D:/GitHub/agent-core-java-deepagent-e2e-core-016-20261016 `
  -AgentRuntimeJavaRoot D:/GitHub/agent-runtime-java `
  -AgentSolutionRoot D:/GitHub/agent-solution `
  -RunId deepagent-platform-full-20261016-07 `
  -ExpectedCoreVersion 0.1.16 `
  -SourceClosureRepository D:/GitHub/mobile-ai-bank-demo/tmp/test/java-deepagent-platform/task2-hosted-final-20261016-01/maven-repository `
  -RunFullE2E
~~~

运行入口内部负责平台、Redis、Collector、run 专属 Maven 本地仓、Java hosted E2E、单 worker Playwright 与停机后的只读对账。正式验收只执行入口命令一次，不再人工重复运行 Java 和 Playwright 子命令。只有定位失败时才使用专项报告记录的子命令复测；不得用默认 m2 替代 run Maven 仓。入口保留每个子命令的原始 exit code、完整 Maven summary、Playwright summary 和 post-stop reconciliation 结果。系统休眠、暂停或明显卡顿样本保留失败，不用于性能判断。

## 5. 专项用例

| ID | 场景 | 操作与关键断言 | 通过标准 | 状态 |
|---|---|---|---|---|
| DEE-PLAT-01 | 一次性隔离与制品闭包 | 检查 run id、所有服务 PID/工作目录、loopback ports、独立 H2/Redis/Outbox、source revisions、依赖版本与 artifact hashes；探测共享端口及共享栈前后状态 | 仅本次拥有的路径与进程变化；无共享库和共享端口写入；版本闭包确证，不合格则 FAIL-CLOSED | PASS：Run 07 前后共享端口均空，隔离资源和源码闭包有效，自有进程全部停止 |
| DEE-PLAT-02 | Hosted 真实出口 | 通过真实 Agent A 请求两条不同 conversationId；本地模型 wire 同步栅栏与 A2A 代理记录实际请求及下游 traceparent | 两个模型 wire 实际重叠，两条真实 A2A 请求到达 Agent B，traceparent 的 traceId 逐请求匹配且 spanId 是非零子级；无公网模型调用 | PASS：两个真实请求通过 loopback 模型与 A2A 代理 |
| DEE-PLAT-03 | Trace 持久化 | Agent A OTLP 发至本轮 Collector，等待 Collector 排空后按 Trace ID 查询隔离平台 | 平台 Trace API 返回源请求生成的非空 Span；service/system 归属正确、父链闭合；Collector accepted 不单独算通过 | PASS：平台持久化2条 Trace、6个 Span |
| DEE-PLAT-04 | SessionEvent 来源及同 Trace 关联 | 从真实 Agent A 生成并发送 terminal SessionEvent；记录代理只保留字段白名单并透明转发 | 每条事件的 session_id 等于真实 conversationId；trace_id 与平台 Trace 一致；producer/system 为临时登记值；任何关联字段不得由 fixture 补造 | PASS：2条真实 Agent A 终态事件与 session/trace/producer/system 身份闭合 |
| DEE-PLAT-05 | 唯一终态与幂等 | 对每条真实会话统计 Outbox 行、代理观察到的 event_id、Inbox 与 Fact；使用重复请求/ACK 反例验证平台去重 | 每回合恰有一个源终态事件与一个 Fact；相同 event_id 的重试不产生第二个 Inbox 或 Fact | PASS：2 Outbox、2 Inbox、2 Fact；lost-ACK 重试未产生重复事实 |
| DEE-PLAT-06 | 系统 ACL 和查询边界 | 临时授权 viewer 查询临时 system；另建无该 system scope 的 viewer，并从匿名上下文及 machine token 尝试调用人类 Trace/Replay 查询 | 有授权 viewer 可见；无授权或匿名请求依现有拒绝语义且对象字段不泄漏；machine token 不获得人类查询权限 | PASS：授权 viewer 可查；无 scope、匿名及 machine token 查询均拒绝且无对象泄漏 |
| DEE-PLAT-07 | 真实平台页面 | 使用 Playwright 登录隔离 UI，打开 Trace detail、waterfall 与 canonical Session Replay 深链 | 页面显示同一 system、session、producer、trace、terminal event；关键 DOM 与截图证据都来自本次运行 | PASS：Playwright 实际页面1/1，保存本轮 Trace/Replay 截图与脱敏证据 |
| DEE-PLAT-08 | 无 graph.definition 反例 | 在真实 Trace Run View 查看没有 graph.definition 的采集数据 | 页面显示已采集调用与 WAITING_SOURCE；不存在推断业务 step、虚构回放节点、业务 start/end arrow 或时间序列拼接路径 | PASS：页面显示 `WAITING_SOURCE` 与 collected spans，无合成路径 |
| DEE-PLAT-09 | Outbox 可靠重试 | 记录代理对一条真实事件第一次返回 503，随后恢复原样转发平台；继续监测 run 内 SQLite 状态与 ACK | event_id 重试保持稳定；attempt 增长且最终 Outbox 为 SENT；平台仅有一个 Inbox 与一个 Fact | PASS：1条 lost-ACK 重试，同一 event_id 后续 SENT，平台仍单条 Inbox/Fact |
| DEE-PLAT-10 | 所有进程停机后对账 | 停 Agent、Collector、backend/UI 与 Redis；SQLite 只读独立列，读取代理白名单 manifest，并只读查询本轮 H2 Inbox/Fact | event_id 集合一一对应，session、sequence、turn、trace、event type、terminal status、producer、system 全部一致；SQL 未读取 event_json，证据没有完整请求体 | PASS：停机后2 Outbox=2 Inbox=2 Fact，2 Trace/6 Span；`event_json_read=false` |

## 6. 证据文件与拒签条件

过程输出留在唯一的 tmp/test run root：source-manifest.json、ports-and-pids.json、agent-identity-manifest.json、collector.log、backend/UI/Redis 日志、Playwright trace、截图、poststop-reconciliation.json 与 exit-code 清单。允许提升进 docs/tests/observability/evidence 的内容仅限必要且脱敏的页面截图和摘要矩阵；不提升 token、原始 Event body、提示词或响应体。

以下任一情况均不得签 PASS：Core/Runtime/Ext 来源无法闭合；任何进程连共享 9090/9092/8765；Trace 只有 Collector 成功计数而平台未落库；事件由 fixture 构造而非 Agent A handler 产生；Outbox terminal event 重复或没有 ACK；UI 未真实打开；scope 负例能读到对象；读取了 event_json；动态路径由父链或时间补画；结果只有 HTTP 200、单测或 API 结果而无浏览器证据。

最终报告必须分别标记 PASS、FAIL、BLOCKED、NOT_RUN；任何没有实际运行的项仍为 NOT_RUN 或有证据的 BLOCKED，不把计划或单测写成真实验收通过。Run 07 原始摘要在 `tmp/test/java-deepagent-platform/deepagent-platform-full-20261016-07/full-e2e-status.json`，逐案报告见 `docs/tests/observability/jiuwen-java-deepagent-platform-e2e-20261016.md`。早期 Run 01–06 的失败证据保留且未删除。正式账本分母不变。
