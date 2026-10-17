# 80 Java DeepAgent Hosted Egress 与平台 Trace / Replay 隔离式 E2E 方案

| 项 | 内容 |
|---|---|
| 状态 | 2026-10-16 Run 07 已完成隔离式 hosted DeepAgent 到平台 Trace / Replay 整链；DEE-PLAT-01..10 专项10/10 PASS。正式164/41/24与其他独立门不变 |
| 依据 | 00 现行口径；72 §N.26.5；79 §7、§8、§10、§13；DEE-09 现有专项报告与测试方案 |
| 目标 | 把真实 hosted DeepAgent A2A 请求、平台持久 Trace、可靠 Session Replay 和停机后身份对账连成一条可复跑证据链 |
| 版本 | v0.2，2026-10-16 |

## 1. 目标与成功口径

现有 DeepAgent hosted egress E2E 已启动真实 Agent A / Agent B 服务，以本地确定性模型和记录型 A2A 代理证明实际远端请求、并发屏障和下游 traceparent。当前测试里的 /v1/traces 只回空成功响应，不保存 Span，因此尚未证明平台 Trace 或 Session Replay。

本包只补这段集成缺口。成功必须同时满足：

1. 真实 DeepAgent A 请求产生的 OTLP spans 经受控 Collector 进入一次性观测平台实例，并可从平台 Trace 查询得到。
2. 同一次 Agent A 调用由 agent-core-ext 的 SessionEventOutbox 持久化终态事件，再通过机器身份写入平台 Inbox / Fact，并可在 Session Replay 查询。
3. Event 的 session_id 与该次请求的 conversationId 一致；Event 的 trace_id 必须与平台已落库 Trace 一致。不得由测试夹具补造关联字段。
4. 真实观测平台 UI 通过浏览器展示 Trace 详情与 Session Replay。仅 API、单测、Collector accepted 计数或 HTTP 200 均不能代替此项。
5. 全部自有进程停止后，只读核对 Outbox → Inbox → Fact 的事件身份和终态，且不读取或输出原始事件 JSON、提示词或响应正文。

本包为补充技术 E2E，不改变正式验收总数 164 / 41 / 24，不增加正式 PASS，也不关闭 DEE-09 的 same-session 并发、失败或取消判据。

## 2. 已核实现状与边界

| 事实 | 已核实现状 | 对本包的约束 |
|---|---|---|
| Hosted DeepAgent E2E | Agent A / B、确定性 loopback 模型及 A2A 代理均为真实 HTTP 服务；当前用例覆盖不同 conversationId | 沿用不同 conversationId，不把它冒充 same-session 并发 |
| Trace出口 | E2E 把 Agent A 的 OTLP HTTP exporter 指向测试内空响应端点；Span 没有进入平台 | 替换为空间隔离的 Collector + 平台实例，验证持久查询 |
| 平台接收 | 当前 OtlpV1Receiver 接受 application/json；仓库已有 Collector 0.156.0 JSON exporter 配置 | 本包用 Collector 将 Java OTLP/protobuf 转为平台现有 JSON 接口；不提前声称原生 protobuf 接收已完成 |
| 可靠事件 | agent-core-ext 有 opt-in JavaSessionEventAutoConfiguration、SQLite SessionEventOutbox 和 SessionEventStreamObserver；默认关闭。当前 outbox 表的独立列为 event_id、session_id、sequence_no、delivery status、attempt、时间与 lease 信息；producer 取自实例配置，turn_id、trace_id、event_type 和业务终态位于 event_json | 仅在 Agent A 测试进程显式启用，并使用本次运行专属 SQLite 文件；禁止为补齐证据而查询或输出 event_json，改由测试内存代理从真实出站请求提取白名单身份字段并透明转发 |
| 事件身份 | ext handler 从 ServeRequest.conversationId 取 sessionId，并从该请求的 OTel binding 取 traceId | 必须用实际产生的值；任一为空或不匹配即失败，不在平台侧回填 |
| 事件唯一性 | ext handler 有单请求终态保护；平台业务数据要求幂等，但实际链可能有多个观测 handler | 以源 Outbox 与平台 Fact 的精确数量和 event_id 检查重复，不能只断言“至少一条” |
| 认证和授权 | OTLP 与 SessionEvent 是 Bearer 机器入口；Trace / Session 查询使用浏览器用户权限和系统 ACL | 机器 token 限制到临时测试系统；UI 使用隔离库中的临时人类账号 |
| 图运行视图 | DeepAgent 示例当前没有经证据确认的 graph.definition | 可展示 collected spans；动态图保持 WAITING_SOURCE，不按 span 时间或父链推断业务路径 |
| 代码来源 | 现有 E2E 解析的 Core 版本与本机源码 checkout 不一致；ext 依赖也出现过其他会话制品 | 先对齐源码、依赖版本和制品摘要；不能对齐就 BLOCKED，不以旧 m2 制品签最新源码 |
| 业务 UI | 该 A2A DeepAgent 示例是 hosted HTTP 服务，不是银行手机业务前端 | 本包只验真实 hosted HTTP 业务服务及真实观测台 UI，不宣称完成手机银行前端业务验收 |

## 3. 方案比较与裁决

| 方案 | 做法 | 取舍 |
|---|---|---|
| A，推荐 | 实际 Java exporter → 独立 Collector → 现有 JSON ingest → 隔离平台库；SessionEvent 继续走 durable Outbox 直达机器入口 | 复用现有协议桥与两条数据平面；不改平台生产解析代码；足以证明落库和 UI |
| B | 先把平台改成原生接收 OTLP/protobuf，再直接投递 | 与 79 阶段③重叠，当前接收器仍为 JSON；扩大范围并引入摄入层并行修改冲突，本包不选 |
| C | 保留测试空端点或使用内存 fixture | 运行快，但不能证明平台持久化、系统归属、ACL、Replay 或 UI，本包拒绝作为验收证据 |

裁决：先走 A。Collector 配置由测试 harness 在 tmp/test 下按实际随机端口生成，不修改仓库中的共享配置。原生 protobuf 接收器仍由 79 的独立施工门负责。

## 4. 隔离架构

数据流：

- 真实 hosted Agent A → OTLP/protobuf → 本次专属 Collector → OTLP/JSON + 临时 Bearer → 一次性观测平台实例。
- 真实 Agent A SessionEventOutbox（SQLite）→ loopback 测试记录代理（只在内存中提取白名单元数据，不保存原始请求体）→ JSON + 临时 Bearer → 一次性观测平台实例。
- 隔离平台的 Trace / Replay API → 真实观测台 UI → Playwright 浏览器验收。

所有应用仅绑定 127.0.0.1。平台 HTTP、管理端口、Collector 接收端口、Collector 健康端口、UI 端口均在运行开始前分配并记录；明确排除共享 9090、9092、8765 及历史 H2 / SQLite。不得让 Collector、Agent 或 UI fallback 到共享端口。

隔离实例配置要求：

- H2 文件、Redis 数据目录、SessionEventOutbox SQLite、Collector 配置与日志全部位于本次唯一的 tmp/test run 目录。
- 若平台读路径需要 Redis，使用独立 Redis 端口和目录；若本机无法提供隔离实例，则前置探针记 BLOCKED，不连共享 Redis。
- 机器 token 仅通过进程环境注入，允许系统集合只含本次临时 system_key；不得写入日志、命令回显、截图或入库文件。
- 平台 UI 用户与权限仅在临时数据库创建；Trace 与 Replay 的查询权限分别按现有权限码及 system ACL 验证。
- 所有 PID、端口、绝对工作目录、源码 revision、关键制品 SHA-256 在运行报告中记录；敏感值只记“已注入”，绝不记值。

## 5. 身份与数据链合同

1. 测试使用显式临时 system_key，例如 deepagent-e2e；该映射只存在于本次隔离数据库，不污染 mobile-bank-jiuwen-java、java-jiuwen 或其他真实系统注册。
2. Agent A 的 service.name 与 SessionEvent producer 均显式设置为本包登记值，分别注册到同一临时 system_key。Agent B 只按当前 E2E 的职责运行；除非独立确认其产生事件，否则不启用第二个 SessionEvent producer。
3. 每个测试请求使用不可猜测的合成 conversationId。并发时为每个请求分配不同 conversationId；同一 conversationId 的并发仍受 Core active-session guard 限制，不在本包变更语义。
4. SessionEvent 必须由真实 Agent A handler 生成，保留原生 event_id、turn_id、sequence、trace_id、status。trace_id 为空、非 32 位或与平台 Span 不匹配时失败。
5. Collector traces pipeline 不做 tail sampling。验收时以平台持久查询为准；Collector received / sent 计数只作辅助诊断。
6. 平台应恰有一条对应的终态 Fact。源 Outbox 因重试产生多次投递时，event_id 保持稳定，Inbox / Fact 不重复。已知重复终态风险由精确计数用例守住。
7. 当前 Outbox 的 event_json 是唯一包含 turn_id、trace_id、event_type 和业务终态的持久字段；严禁 SELECT、打印或复制它。测试记录代理只从真实 SessionEvent HTTP 请求体中提取 event_id、producer、session_id、turn_id、sequence、trace_id、event_type、业务终态等白名单字段到进程内存，并原样转发请求；只将白名单投影写入 run manifest。
8. 停机后 SQLite 只读查询限于 event_id、session_id、sequence_no、投递 status、attempt 等独立列；producer 使用本次 Agent A 配置值。业务事件身份与终态由运行期白名单记录、平台 Inbox / Fact 逐字段核对。不得因现有 SQLite 表没有独立 trace_id 列而回退读取 event_json。
9. 若没有真实 graph.definition，Trace 三视图明确保留原始 collected spans；业务动态路径显示 WAITING_SOURCE。Span 父子关系只表示技术调用层次。

## 6. 执行阶段与停止条件

### 阶段 0：输入来源与环境前置

- 固定 agent-core-java、agent-runtime-java、agent-solution 中本次 E2E 要使用的源码 revision / 工作树差异摘要及 Maven 依赖版本。
- 从源码闭包构建本次 ext 与运行时制品，并记录 SHA-256；不得复用来源不明的 m2 jar。
- 验证本机可创建一次性 H2、一次性 Redis、Collector、浏览器 UI 运行目录和临时凭据。
- 版本不兼容、源码无法重建、隔离 Redis 不可用、需要真实云模型或任何服务准备触及共享数据时立即停止，状态记 BLOCKED。

### 阶段 1：隔离平台与 Collector

- 为平台准备新 H2、新 Redis、新临时人类用户、临时 system / producer 注册。
- 启动平台在已分配的随机端口，并用健康检查、登录和权限探针证明是本次 PID 与本次数据库。
- 从现有 config.yaml 生成一次性 Collector 配置，只替换本次绑定地址、端口、平台 endpoint 与临时 token。
- 运行 Collector config validate；确认 exporter 的路径、认证和 JSON encoding 正确，然后启动 Collector。

### 阶段 2：真实 hosted DeepAgent 调用

- 启动 Agent A / B 及确定性 loopback 模型和 A2A 记录代理；不访问公网模型。
- Agent A 显式启用 OTel 和 Java SessionEvent，OTel 指向本次 Collector，SessionEvent endpoint 指向本次 loopback 记录代理；代理透明转发到平台 /api/v1/sessions/events，并把 allowlist 元数据写入仅含身份字段的运行 manifest。Outbox 路径位于本次 run 目录。
- 沿用现有真实 HTTP hosted egress 用例，执行至少两个不同 conversationId 的并发调用；保留模型 wire 屏障、实际 A2A 请求、下游 traceparent 断言。
- 等待 Collector 队列排空和 Outbox 获得有效 ACK；超出有界预算则保留失败证据，不无限等待。

### 阶段 3：真实平台 API 与 UI 核验

- API 检查：Trace 列表和详情按临时 system ACL 查询，Span 数大于零，Trace ID 与源事件 trace_id 一致。
- API 检查：Session Replay 按同一临时 system_key 与 session_id 查询，终态、turn_id 和 event_id 与源 Outbox 一致。
- 权限反例：未登录、无 Trace 权限、无 Session 权限、无临时 system 授权的请求不得获得对象数据。
- 真实浏览器登录隔离平台 UI，打开 Trace 详情及 Session Replay；保存脱敏 DOM/截图证据。不得以 API 成功代替页面渲染。
- 动态路径反例：无 graph.definition 时不得显示推断路径或回放节点。

### 阶段 4：停机与只读对账

- 按 PID、启动路径和本次 run id 停止本包拥有的 UI、Agent A/B、Collector、平台及 Redis。
- 所有源进程停止后，SQLite 仅查询 event_id、session_id、sequence_no、delivery status 与 attempt；运行 manifest 提供代理从真实出站请求观察到的白名单字段，再与平台 Inbox、Fact 做逐字段对账。不得读取 SQLite event_json。
- 复核共享 9090、9092、8765、历史 H2 和既有手工栈进程标识未变化。
- 任何查询无法保证不读出完整 payload 时，宁可将该对账项记 BLOCKED，不扩大读取范围。

## 7. 补充验收用例

以下 DEE-PLAT 用例只属于本专项，不改变正式账本的分母或判据。

| ID | 场景 | 通过条件 |
|---|---|---|
| DEE-PLAT-01 | 运行隔离 | 所有进程、端口、数据库和 token 均归属于唯一 run；共享服务未触碰 |
| DEE-PLAT-02 | hosted 真实出口 | 模型 wire 并发栅栏及 A2A 记录代理证明实际请求；无外网模型调用 |
| DEE-PLAT-03 | Trace 持久化 | Collector 配置校验通过，平台 Trace API 可查到源请求生成的非空 Span |
| DEE-PLAT-04 | SessionEvent 来源 | Agent A 真实 Outbox 存在终态事件，conversationId、trace_id 与请求和 Trace 一致 |
| DEE-PLAT-05 | 终态唯一与幂等 | 每个回合仅一个源终态事件和一个平台 Fact；重复 ACK / 重试不复制 Inbox 或 Fact |
| DEE-PLAT-06 | 同系统关联与 ACL | Trace 与 Replay 同归临时 system_key；未授权查询拒绝且不泄露对象 |
| DEE-PLAT-07 | 浏览器验收 | 真实观测台页面显示本次 Trace 详情和 Replay 终态，可由页面定位到同一会话 |
| DEE-PLAT-08 | 无图定义反例 | 没有 graph.definition 时只显示采集调用，不推断动态图路径 |
| DEE-PLAT-09 | Outbox 重试 | 临时制造一次机器入口不可达；事件留在 Outbox 并在恢复后以稳定 event_id 成功投递 |
| DEE-PLAT-10 | 停机后对账 | SQLite 仅读独立身份列；真实出站代理 manifest 与平台 Inbox、Fact 的身份集合一一对应；不读不留 event_json 或原始请求体 |

## 8. 范围外与遗留门

- DEE-09 same-session 同 sid 并发仍 BLOCKED；本包只用不同 conversationId，不调整 Core task-loop 语义。
- DeepAgent 上游失败、用户取消、超时及异常收尾继续留在独立可靠性包；本包只覆盖成功链和 SessionEvent 投递重试。
- bank-intent 高码完整业务前端、手机 UI、交易 receipt、Finance Rail / SSE 不由本包签收。
- 图定义导出与动态业务路径属于 79 / 77 专项；本包只有“不误推断”反例。
- OTLP/protobuf 原生平台接收器仍属 79 阶段③；本包的 Collector 转 JSON 不代签它。
- Core .16 / .17、Runtime、Ext 源码版本闭包未核齐时，不以旧制品 E2E 结果代表当前七仓源码。
- 失败、取消、超时、同 sid 语义或独立代码审核均不得因本包 Trace / Replay 通过而关闭。

## 9. 回滚与数据治理

本包不迁移或修改既有库，不写共享 H2 / Redis，不写共享平台端口。每次 run 使用独立目录和临时账号、token、身份注册。清理只允许在精确验证 run 根路径与 PID 所属后进行；证据先按选择清单脱敏保留，其余本次临时库和日志在确认报告完成后可回收。不得对工作区、tmp/test 根目录或用户历史数据执行递归清理。

如果后续实施发现需改平台摄入、数据模型、ACL、Trace UI 或 Session Replay 生产代码，立即停在该设计边界，更新本方案、00 索引、测试方案和用例，经用户重新评审后再施工。

## 10. 本次方案自审

- 范围：限真实 hosted egress 到隔离平台 Trace / Replay；未把银行业务 UI、protobuf 原生接收和 same-session 并发混入本包。
- 证据：已区分 Collector 接收计数与平台持久查询，区分真实 Outbox 与人为构造事件。已核实 SQLite outbox 的 trace_id / turn_id 不在独立列中，故使用真实 HTTP 出站代理做内存 allowlist 投影，不读 event_json。
- 身份：明确 session_id 与 trace_id 是不同身份，只有 Event 中真实 trace_id 可建立关联；防重复、跨系统和 unknown 归属都有失败门。
- 安全：禁止共享库、共享端口、真实模型凭据和完整 payload 进入测试输出。
- 初始阻塞状态：源码/制品版本闭包已按 00 R-51/OJ-DD-14 通过；共享服务 PreflightOnly 曾因 9090/9092/8765 监听阻断。该历史状态已由 §12 的 Run 07 结果取代。
- 授权状态：2026-10-16 用户明确允许释放共享端口并尽快验证；Run 07 启动前只读检查时共享端口已空闲，因此无需终止任何共享监听。随后仅使用独立随机端口、run-owned H2/Redis/Maven 仓与临时身份执行。未触碰恢复历史库；没有扩大正式账本或其他用例范围。

## 11. 实施状态与问题跟踪（2026-10-16）

- Task 1 行为合同 RED→GREEN：`node --test test/observability/deepagent-platform-runner.test.mjs` 为 8/8 PASS、exit 0。覆盖 run id 不覆盖既有证据、端口占用 fail-closed 且不停止 listener、版本不匹配不启服务、manifest 无凭据、dependency tree 选中版本校验及冲突拒绝、CLI JSON、合成仓闭包/哈希和 egress reactor 先 clean 再 skip Spring Boot repackaging 的测试编译路径。
- 当前有效源码选择按 `00` R-51/OJ-DD-14：干净 detached `v0.1.16`/`origin/930`，Core revision `308d7bbfc2b2f8365e4dd47d8694c8c34fb18c31`，工作树 clean。Runtime `2e8be0d50d7b076b8d761adffda33122564aaa70`、source 0.1.3，dirty 35 项，工作树差异 SHA `1069322efbd81ef4aef5c2eaf2a419d16f3e96c1fd102c536f5908ffed744ba2`；solution `b74d4254d6c15453c30350d33931366ba1d3f3da`、source/Ext 0.1.2，dirty 41 项，差异 SHA `4bad5239d955200caa640b622d3fa172f718eb332886847be7d42c95b0747d1f`。两个 dirty checkout 仅作为已记录源码输入读取和构建，未改写其文件。
- `source-closure-20261016-09` 的真实 BuildSourceClosure 为 exit 0：Core、Runtime、Ext、DeepAgent egress 依赖 reactor 与 dependency:tree 均 BUILD SUCCESS；隔离 Maven 仓内选中 Core 0.1.16、`agent-service-app` 0.1.3、agentcore Ext 0.1.2，并与源码版本闭合。dependency tree SHA 为 `fc32295558c31024b615f8a28e3476484b06287e9b19e726204fe4c77e5e2e60`；三个 selected source artifact SHA 为 Core `24902113f4229a125461e7869806063e0297babdf303b432e4a02c3dbeb7de96`、Runtime `ed69d22c906aff836b4100e34160530dc20c1c61c99126942b41b624c6199175`、Ext `755325ca7b42b47ed53b78ee0aa72fb7abdbfdbd07d0f9e739808120bbab5bdd`。完整清单、依赖树和日志在该唯一 run root。
- egress 测试模块此前因 Agent A/B 可执行 Boot JAR 将应用类放在 `BOOT-INF/classes` 而无法 testCompile。合同测试先 RED 证明旧流程失败，再要求 dependency reactor 执行 `clean install` 并在该 reactor 上设 `spring-boot.repackage.skip=true`；最终真实 Agent A、Agent B、egress 测试 reactor 全部 BUILD SUCCESS，实际 Agent A/B 制品为普通 classpath JAR，应用 `.class` 位于根包路径。此项只证明源与测试依赖可构建，不代表运行 hosted E2E 或平台。
- 服务预检最新运行 `service-preflight-20261016-11` exit 1，因共享 9090 已监听 fail-closed。9090/9092 为 PID 60920，8765 为 PID 46420；无连接、停机、数据访问或服务启动，manifest 为 `serviceStart=NOT_STARTED`。旧 `.17` mismatch 记录与 `source-closure-01/05` 是较早诊断快照，已由按权威锁定 `.16/930` 后的真实闭包结果取代，不再作为当前源码闭包判据。
- 历史状态（共享端口释放前）：Task 1 的源码/制品闭包 PASS，服务预检 BLOCKED；DEE-PLAT-01 整体 `BLOCKED`，DEE-PLAT-02 至 DEE-PLAT-10 为 `NOT_RUN`。此段由 §12 后续实跑取代，不代表最终结果。
- 历史门槛：共享监听由所有者正常停止后再做隔离整链；该门槛已于 Run 07 前满足并在运行前后双重核实。不得终止不属于本轮的 PID，也不得复用历史 H2/Redis。

## 12. Task 2–5 实施与验收结果（2026-10-16）

### 12.1 本轮执行范围与隔离

- 唯一完整运行：`deepagent-platform-full-20261016-07`。运行证据根目录为 `tmp/test/java-deepagent-platform/deepagent-platform-full-20261016-07/`；源码闭包仍引用 `source-closure-20261016-09`，版本为 Core 0.1.16、Runtime 0.1.3、Ext 0.1.2，使用 run-owned Maven 仓，未退回默认 m2。
- 用户授权后释放了共享监听；Runner 汇总记录 `shared_ports_stopped_before=true` 与 `shared_ports_stopped_after=true`。另在结束后只读检查确认 9090、9092、8765 均无监听。恢复后的历史数据库没有作为本次运行库或查询目标。
- Task6、Collector、Maven hosted egress、Playwright、H2 snapshot 与 post-stop reconciliation 退出码均为 0；`full-e2e-status.json` 总状态 `PASS`。本轮所有自有进程 `stop_verified=true`、`remaining_count=0`；Collector 日志密钥扫描 `PASS`。

### 12.2 DEE-PLAT 逐案结果

| 用例 | 状态 | 实际证据 |
|---|---|---|
| DEE-PLAT-01 | PASS | Core/Runtime/Ext 版本与源制品 SHA 闭合；隔离 H2、Redis、Outbox、Collector 与随机 loopback 端口；共享端口运行前后为空；停机后无本轮进程残留 |
| DEE-PLAT-02 | PASS | 两个真实 hosted Agent 经 loopback 确定性模型和 A2A 记录代理完成两个不同 conversation 请求；真实 traceparent 和下游请求对应；无公网模型调用 |
| DEE-PLAT-03 | PASS | 平台 Trace 查询有2条真实 Trace、合计6个持久 Span；Collector accepted 不是唯一证据 |
| DEE-PLAT-04 | PASS | Agent A 真实 Outbox 产生两个终态事件；event/session/turn/sequence/trace/type/status 经内存 allowlist 与平台同 Trace 关联 |
| DEE-PLAT-05 | PASS | 两个源终态事实分别对应唯一 Inbox 与 Fact；其中一条执行 lost-ACK 重试，重复请求被幂等处理 |
| DEE-PLAT-06 | PASS | 临时授权 viewer 能查本 system；无 scope viewer、匿名用户与 machine token 均不能读取人类 Trace/Replay 查询对象 |
| DEE-PLAT-07 | PASS | Playwright 实际登录观测台并打开 Trace、Session Replay；保存本轮截图及脱敏 evidence JSON |
| DEE-PLAT-08 | PASS | 真实详情视图在缺 graph.definition 时显示已采集 spans 与 `WAITING_SOURCE`；未把 span 顺序或 parent chain 推断为业务路径 |
| DEE-PLAT-09 | PASS | 平台首次 ACK 被代理转换为一次503，随后相同 event_id 重试；Outbox 最终 SENT，平台无重复 Inbox/Fact |
| DEE-PLAT-10 | PASS | 停机后只读 SQLite 独立列与白名单 manifest，并对 H2 Inbox/Fact/Trace；2 Outbox = 2 Inbox = 2 Fact，2 Trace、6 Span、1 retry；`event_json_read=false` |

逐案摘要和入口、源码哈希、浏览器证据、对账摘要见[执行报告](../../../tests/observability/jiuwen-java-deepagent-platform-e2e-20261016.md)及[测试方案](../../../tests/observability/java-deepagent-platform-trace-replay-20261016.md)。失败的早期 run 01–06 均原样保留在 `tmp/test`，不以最终 Run 07 覆盖或删除。

### 12.3 本包外遗留与签收边界

- DEE-09 原案要求的 same-session 判据仍独立；本包只证明不同 conversation 的 hosted egress，不更改 Core 对同 sid task-loop 的既有语义。
- Agent 失败、真实用户取消/崩溃可靠性，金融业务 receipt 与真实交易后端，Studio 生产 DB/查询链，原生 OTLP/protobuf 平台接收，以及正式整包 164/41/24 和最终独立审核不在本专项签收范围。
- 不新增正式验收 PASS，不改变 TC-REG-03 状态。本专项只关闭 80 定义的 DEE-PLAT-01..10 隔离技术验收。
