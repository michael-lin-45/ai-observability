# P09 已有业务结果与卡片关联差分（1104）

问题 ID：P09-LINK-READ-1104。只读已有 Session 投影，不新增办理写接口，也不把浏览器点击写成成功。

## 已有

`business_result` 的封闭合同是 schema_version 1。一条 operation 已有 operation_id、tool_call_id、attempt、tool_name、outcome、result_code、code_source、receipt_kind、receipt、confirmation_wait_ms、confirmation_decision。外层 business_result_state 为 AVAILABLE 或 WAITING_SOURCE。

绑定卡只在 `BankBoundCardBoundary` 上签发 interaction、card_id、flow_id、card_kind。平台绑定入口只保存展示和点击。

## 缺失

投影里没有办理启动，也不能从终态倒推开始时间。绑定事件没有 operation_id，卡片身份也不是 tool_call_id。同名工具不能拿来猜关联。

`WorkflowBankChatController` 在文本摘要之外，只有工具结果里已经同时带有 `card_id` 和 `operation_id` 时才把这张卡放进 SSE。缺任一个都不补。余额查询结果本身仍只是文本。`BankBoundCardBoundary` 签发 `card_id` 时保留 payload 上原来的 `operation_id`。

工作流模块没有改用 `BankBoundCardBoundaryFactory`。它和 business-result 不是同一条 Core 依赖。`observe` 这条服务流在业务结果模块里：工厂默认从当前调用已登记的操作表抄 `operation_id`，没有登记就不补，已有的 id 不覆盖。调用结束会清掉这张线程上的表。

## 直接测试

工作流 `WorkflowToolCardsTest` 3 项，退出码 0。边界用例 `existingOperationIdStaysBesideTheMintedCardId` 单独执行，found=1，failed=0。整模块测试编译被一份无关的未跟踪 `BankJointRecoveryProcess` 挡住，那次失败不计入本单元。

## 运行时包装

银行根应用 `BankBoundCardConfiguration` 已经在 `open` 之前把 `InputTurnBoundaryFactory` 交给 `BankBoundCardBoundaryFactory`。它调用的是四参构造。这个构造现在读取当前调用的登记表。用例 `theFactoryTheBankRuntimeBuildsReadsTheCurrentRegistration` found=1 failed=0。运行中的 intent runtime 仍解析已安装的 `business-result` 0.1.2，这次源码还没进那份 jar。

## 私有重建

`business-result` 0.1.2 安装到 `D:/GitHub/closures/r37-closure70-1103-cache/m2-workflow/repository`，SHA256 `310263599B71407DCBF4F921BE61F8525C6F30481C385E3284768671DC9C398F`，含 `RegisteredOperationIds`。intent runtime 打包进同一私有缓存，fat jar SHA256 `C11842420FA6203A0711FD0A56AB9A0BA5F2747948BB8B522793233F12F8E0F7`。其中的 `BOOT-INF/lib/business-result-0.1.2.jar` 与上面的 SHA 相同，并含 `BankBoundCardBoundaryFactory`。没有写入默认 M2，也没有写入观测缓存。当时这只是构建产物。下面这一节才是后来的一次进程。

## 私有进程

2026-11-04 08:57:49 用上面那份 fat jar 启动了一次 intent。工作目录是新建的 `tmp/test/jiuwen-task6/p09-intent-open-a612dd8-b`，只监听 `127.0.0.1:18320`。进程命令行包含该 jar 路径。PID 33204 是这次启动的快照。

启动日志写明 `bank bound-card boundary installed`，producer 为 `bank-vertical-root`，systemKey 为 `mobile-bank-jiuwen-java`，binding 为 off。Tomcat 在该端口起来，`IntentAgentApplication` 启动完成。Agent Card 返回 200。

随后对 `/v1/query` 发了一次会话 `p09-intent-open`，HTTP 200。编排器记下了这次 query。模型地址是本机占位，连接失败，任务失败，输出里能看到连接失败。这不是办理成功。

这次堆里有 1 个 `BankBoundCardBoundaryFactory`，以及四参构造带上的操作号查找。会话 outbox 在该运行目录里有 1 行 `TURN_COMPLETED`，producer 为 `bank-vertical-root`，session 为 `p09-intent-open`，事件 status 为 `COMPLETED`，耗时 658 毫秒，outbox 行本身仍是 `PENDING`。这是输入轮结束，不是业务回执。binding 为 off，请求在工具结果出现前就失败了，所以没有 `bound-card boundary attached`。

更早的目录 `p09-intent-open-a612dd8` 在端口监听前就停了，不算这次证明。进程已按命令行身份停止，18320 的监听数回到 0。没有写共享库、默认 M2 或观测缓存。正式账本不变。

下一步当时是让一次真实工具输出流过这条边界。结果写在下面的「观察登记」。

## 观察登记

问题 ID：P09-OBSERVE-COPY-1104。责任层是框架适配。意图根进程装边界，余额叶子进程跑 `query_balance` 并在自己的线程上登记操作号。两边不共享线程。

源：意图 fat jar SHA256 `C11842420FA6203A0711FD0A56AB9A0BA5F2747948BB8B522793233F12F8E0F7`。余额 jar 用解决方案树里已有的 `balance-agent-runtime/target/bank-balance-agent-runtime-0.1.2.jar`，不是本轮新冻结。模型是私有副本，只把 `intent_match` 的参数名改成活工具要求的 `semantic`；原 fixture 用 `query`，活工具直接失败。reranker 是既有 mock。绑定密钥只在运行目录 yaml。

2026-11-04 09:18 这次私有栈听在 `127.0.0.1` 的 18091、18093、18321、18322。意图日志写明边界已安装，binding 为 on。会话 `p09-observe` 的 `/v1/query` 返回 HTTP 200。意图选中 `a2a:balance-agent:query_balance`，叶子打出 `BANK_DEMO_EXECUTION tool=query_balance`。意图侧 `a2a_delegate` 的结果是带 balance 字段、status 为 COMPLETED 的结构化 map。公开正文 166 字符，含 balance 这个词，不含 `card_id`、`operation_id`、`interaction`。

边界调试日志只有安装那一行，没有 attached、declined 或 saw chunk。这次真实工具输出没有进入 `BankBoundCardBoundary.observe`，所以登记表没有被抄到卡片上。叶子上的登记和根上的边界也不在同一个进程。这不是办理成功。

更早两次同目录前缀的启动没有形成这次证据：一次参数没有传进进程，一次绑定 yaml 被折行后意图没有起来。进程已按命令行身份停止。正式账本不变。

下一步仍不是办理四步。要让 `observe` 抄登记表，根上的流必须先出现 `tool_output` 信封，并且登记表和这次观察在同一个线程。当前这条非流式查询把工具结果收成了助手文本。

## 流式信封

问题 ID：P09-STREAM-ENVELOPE-1104。同一套私有栈，只把 `/v1/query` 改成 `stream=true`。运行目录 `tmp/test/jiuwen-task6/p09-observe-stream-4ad9026`。2026-11-04 09:25 启动，binding 为 on。会话 `p09-observe-stream` 返回 HTTP 200。叶子再次执行了 `query_balance`。

流里有 24 个事件。其中一条 `tool_output` 的 payload 是 `query_balance`，`card_kind` 为 account，带 `card_id`，interaction 前缀是 `OBS_INTERACTION_BINDING_V1`，没有 `operation_id`。边界调试写了 attached，以及三次拒绝：`NOT_TOOL_OUTPUT`（chunk）、`CONTENT_NOT_STRUCTURED`、`NOT_TOOL_OUTPUT`（remote_agent_output）。成功签发的那条没有单独的调试行。观察发生在 `query-sse-pump-1`，工具执行发生在 `react-agent-stream-2`。登记表在余额进程的调用线程上，不在这条泵线程上。

这是一张余额账户卡的展示绑定，不是办理成功。进程已按命令行身份停止。正式账本不变。

下一步当时是把操作号送到根上的卡片。结果写在下面的「操作号随结果带走」。

## 操作号随结果带走

问题 ID：P09-CARRY-OP-1104。核心组 `tool_output` 时只放 `task_id`、`tool_name`、`tool_call_id` 和 `content`，银行代码插不进 payload。登记在叶子调用线程，观察在根的 `query-sse-pump`。所以叶子在工具返回前，把已登记的操作号放进结果 map；根上的边界把它挪到 payload，并从卡片正文里去掉，卡片摘要不因此改变。payload 上原来就有的操作号不动。

`BankBoundCardBoundaryTest` 与 `RegisteredOperationStampTest` 一起执行，found=28，failed=0。这是定向类，不是模块全量，整模块测试编译仍会被未跟踪的 `BankJointRecoveryProcess` 挡住。

私有 jar：business-result SHA256 `E5D094D0D1F10901BFFC872EDA812B3C4730D0AFFD000FC444B75963B63FBD54`。意图 fat jar SHA256 `CC4827F07D150CE3605FB2D805D0EAA597AD9AC192F2EA50F0CAEFB44DD519C1`。余额 fat jar SHA256 `21C7E7C2ED2B062C18E225BB92ADC862598BD76159C209F92A25D297DF46B911`。两份 fat jar 内嵌的 business-result 都是上面那个 SHA。转账和理财购买的源也接了同一层包装，这两份 jar 本轮没有重打。

2026-11-04 11:14 用这两份新 jar 再跑了一次 `stream=true`，会话 `p09-carry`，HTTP 200，叶子执行了 `query_balance`。这条账户卡的 payload 含 `operation_id`，前缀是 `op-`，正文键只有 account、balance、currency、handledBy、status。仍是余额展示卡，不是办理成功。进程已停。正式账本不变。

## 投影对账

问题 ID：P09-LINK-OP-1104。同一对私有 jar。余额进程打开 session-events、input-turns 和 `bank.business-result.projection-enabled`，outbox 只写在 `tmp/test/jiuwen-task6/p09-link-960fbf1`。2026-11-04 11:30 会话 `p09-link` 的流式查询返回 HTTP 200，叶子执行了 `query_balance`。

卡片 payload 有 1 个 `operation_id`，前缀是 `op-`。叶子 outbox 有 1 行，投影操作是 `query_balance`，outcome 为 COMPLETED，code_source 为 TOOL_STATUS，result_code 为 COMPLETED，receipt_kind 为 DEMO_QUERY_RESULT。这个操作号和卡片上的是同一个。按已有读法，这是余额查询，不是办理成功。

进程已按命令行身份停止。正式账本不变。转账和理财购买的 jar 仍未重打。

## 转账与购买打包

问题 ID：P09-LEAF-JARS-1104。源已经把 `RegisteredOperationStamp` 套在转账和理财购买工具上。本单元只把这两份 fat jar 打进私有缓存，并核对内嵌 business-result。没有启动，没有执行转账或购买。

2026-11-04 11:34 至 11:35，`clean package` 跳过测试。转账 fat jar SHA256 `25BE1FEB5C23E137CD809EB5D639C8F2B76B59A466E5C8CF7294CA0451B5D6B5`，路径 `builds/56cc1c1/transfer`。理财购买 fat jar SHA256 `CE8F47243DAF3ACAF8BF19C21E13FF157935CE637218D5B75D310A35D9892276`，路径 `builds/56cc1c1/wealth-purchase`。两份内嵌的 business-result 都是 `E5D094D0D1F10901BFFC872EDA812B3C4730D0AFFD000FC444B75963B63FBD54`，含 `RegisteredOperationStamp`。两个应用类的字节码都引用了这个包装。正式账本不变。

## 叶子启动

问题 ID：P09-LEAF-BOOT-1104。用上面两份私有 jar 各启动一次，`bank.business-result.enabled=true`。没有发送转账或购买请求。

2026-11-04 11:38，工作目录 `tmp/test/jiuwen-task6/p09-leaf-boot-52e7a74`。转账听 `127.0.0.1:18331`，约 9.4 秒启动完成。理财购买听 `127.0.0.1:18332`，约 9.2 秒启动完成。两次堆直方图都看到 `RegisteredOperationStamp`。进程已按命令行身份停止。正式账本不变。

## 转账确认停住

问题 ID：P09-TRANSFER-HOLD-1104。用已打包的转账私有 jar，加一个只会对指定转账句返回 `execute_transfer` 的确定性模型。不回复确认。

2026-11-04 11:42，转账进程约 17 秒启动。会话 `p09-transfer-hold` 的流式查询返回 HTTP 200，正文 2263 字符。正文有确认打断和 `ask_user`，有「请确认」，没有 `card_id`、`operation_id`、`card_kind`、`transferId` 或 `DEMO_SIMULATION`。日志没有 `BANK_DEMO_EXECUTION tool=execute_transfer`。工具本体没有执行。进程已按命令行身份停止。正式账本不变。

## 本单元读法

`TrustedOperationReading` 规定：

| 读到的事实 | 结论 |
| --- | --- |
| 卡片没有 operation_id | 不关联 |
| 两边 operation_id 不同 | 拒绝 |
| receipt_kind 为 DEMO_QUERY_RESULT | 余额查询，不是办理成功 |
| confirmation_decision 为 CONFIRMED 且 outcome 不是带模拟回执的 COMPLETED | 不是成功 |
| outcome、code_source、result_code、confirmation_decision 都是 CANCELLED 或 CONFIRMATION_STATUS 所要求的取消 | 业务取消 |
| 只有 TOOL_STATUS 完成且 receipt_kind 为 DEMO_SIMULATION_RESULT | 业务成功 |

根运行取消、客户端 EOF 和会话中断不在这张表里，不能串成业务取消。

## 直接测试

```powershell
./mvnw.cmd -o -s D:/GitHub/closures/r37-closure70-1103-cache/m2-9f6f3c5/settings.xml -Dobservability.build.dir=D:/GitHub/closures/r37-closure70-1103-cache/builds/2ce6141/link-read -Dtest=TrustedOperationReadingTest test
```

退出码 0。`TrustedOperationReadingTest` 3 项，0 失败，0.306 秒。这是定向测试，不是后端全量 fresh，也不是银行网关已经把边界卡片送到页面。

# 设计增补（1104 P09-A，实施前口径）

问题 ID：P09-FUNNEL-DESIGN-1104。责任层：框架适配（bank 组合边界 + 平台绑定入口 + 观测漏斗），不触及 Core、`upstream/`、主线 claim/BODY/资金/SDK 恢复/唯一 Root 结算。

本节把「办理四步漏斗」从口头上的一句“未闭”改写成可施工的事件合同，并固定测试编号。以下所有判据都以**生产公开入口 + 独立持久证据**为准；卡片点击、确认打断、客户端 EOF、会话中断都不是业务事实来源。

## A1 四步漏斗事件合同（start / confirm / cancel / success）

四步只描述**同一个 operation 的生命周期**，共同键是 `session + operation_id + attempt`。卡片身份 `card_id`/`flow_id` 不是关联键；同名工具更不是。每一步只有一个合法触发源，缺该源就整步不产事件，不得用别的步骤反推。

| 步骤 | 唯一触发源 | 必备字段 | 判定条件（可判红） |
| --- | --- | --- | --- |
| start | `BusinessOperationRegistry` 为本次写入工具（transfer / wealth-purchase）登记的真实 operation，登记发生在工具体执行前 | systemKey、producer、sessionId、turnId、operation_id、tool_name、attempt=1、started_at | 只认登记表里真实存在的 operation；无登记、无 turn、无 producer 一律不出 start。卡片点击、`shown`、确认提示文本都不能产 start |
| confirm | `ObservedConfirmationRail` 对同一 operation 观察到的确认决定 `CONFIRMED` | operation_id、attempt、confirmation_decision=CONFIRMED、confirmation_wait_ms（真实毫秒）、decided_at | 只有真实等待结束后用户确认才成立；没有 `confirmation_wait_ms` 不给 confirm。`CONFIRMED` 只是元数据，**不等于成功** |
| cancel | 确认轨自身给出的取消决定 `CANCELLED` | operation_id、attempt、outcome=CANCELLED、result_code=CANCELLED、code_source=CONFIRMATION_STATUS、confirmation_decision=CANCELLED、confirmation_wait_ms | 必须四个字段同时为 CANCELLED 且码源是 CONFIRMATION_STATUS；取消要求该操作**无资金移动记录**。根运行取消、客户端 EOF、会话中断、HTTP 断连都不进 cancel |
| success | 真实工具结果经 `BankBusinessResultProjector` 产出的投影 | operation_id、attempt、outcome=COMPLETED、result_code=COMPLETED、code_source=TOOL_STATUS、receipt_kind=DEMO_SIMULATION_RESULT、receipt（amount/currency/transferId 或 purchaseId） | 四个状态字段同时成立且回执为模拟结果；缺任一不算成功。`receipt_kind=DEMO_QUERY_RESULT` 只算余额查询；确认了但 outcome 不是带模拟回执的 COMPLETED，判非成功 |

四点补充：

1. `attempt` 取真实执行记录，不按界面次数累加；同 operation 的第二次真实执行才允许 attempt=2。
2. 卡片 `operation_id` 与投影 `operation_id` 必须相等（`TrustedOperationReading.link` 的 LINKED）。卡片缺 id 记 UNLINKED；两边不相等记 REJECTED，不得“就近匹配”。
3. start 与 success 之间允许跨轮确认（用户隔一轮回复），但 `session + operation_id` 必须相同；跨 session 一律拒绝。
4. 余额 `query_balance` 永不出 start/success；它只有 `DEMO_QUERY_RESULT` 的查询事实。

## A2 可信 key → 授权身份映射

绑定 token 只证明“持有 key 的服务端签过这份 payload”，不证明“它可以代表任意系统写入”。现行映射规则如下，实施与用例都按这条判：

1. 每个 `keyId` 在平台配置里必须绑定**唯一** `IssuerScope(systemKey, producer)`；key 集合与 scope 集合必须一一对应，多一个或少一个都在启动期拒绝。
2. 验签通过后，payload 的 `systemKey`/`producer` 必须与该 key 的 `IssuerScope` 完全相等；不相等抛 `UnregisteredException`（403），不是 401。
3. `producer` 还必须能由 `SystemDirectory` 解析回同一个 `systemKey`，且该系统状态精确为 `ACTIVE`；撤权（系统非 ACTIVE 或 producer 归属变化）后同一 token 立即 403。
4. `keyId` 未知 → 401；签名比对失败（篡改）→ 401；payload 字段集不等于 12 个固定字段、`schema` 不是字符串 `"1"`、数值字段不是整型 → 400。
5. 绑定密钥与 A2A 密钥相互独立，走既有配置引用；密钥、完整 token、`nonce` 都不进日志、URL、标签、报告正文。

## A3 长流卡片绑定 token 寿命规则（自签发 `issuedAt` 起算）

现行 token 寿命是**自签发时间 `issuedAt` 起 300 秒**（默认值），平台侧允许 30 秒时钟偏移，单 token 长度上限 4096。**计时起点是签发时间，不是卡片首展时间**；长流下必须区分三种情况：

| 情形 | 规则 | 页面与漏斗可见结果 |
| --- | --- | --- |
| 首展时间落在 `issuedAt` + 300 秒（含 30 秒偏移）以内 | 正常 `shown`，随后 `clicked` 可用 | 卡片正常，BUS-017 只在该卡属于搜索结果卡时计数 |
| 首展发生在 `issuedAt` + 300 秒（含 30 秒偏移）之后（长流） | token 已过期，**不得静默重签**同一次展示 | 卡片照常渲染但**不带可用绑定**；`shown`/`clicked` 均为 0，并记 `BOUND_INTERACTION_EXPIRED` 诊断（HTTP 403 / 40301，不含 token 内容） |
| 同一卡片在同一 turn 重放 | 复用同一 binding 与同一 nonce，不新增计数 | 一次展示只计一次；重复 chunk 不再 `shown` |
| 同内容卡片出现在**新的 turn** | 允许按新 turn 重新签发 | 新 turn 的第一展才计 `shown` |

要点：token 到期**不是错误**，是“该次展示无法被证明”的缺源状态；不得为了让漏斗非零而延长 TTL、回填时间戳或重签旧 turn 的绑定。token 寿命的实测方式是用真实长流（首字后暂停超过 TTL）观察 `shown` 计数保持 0，并核平台无新增 business 行。

**v3 定性（2026-11-05）**：`binding_token` 是**观测凭证**，只授 `shown`/`clicked`。它缺失或过期**只**导致观测事件被拒（`BOUND_INTERACTION_EXPIRED` / 401），**不得**阻止合法的业务确认/取消；业务续跑另做调用者鉴权 + 会话归属校验（见 §A8）。

## A4 gateway token 口径

gateway（`adapter/chat-gateway/gateway.py`）只搬运后端签发的 opaque `interaction`，不生成、不验签、不改写、不补身份：

1. 卡片身份去重时**排除** `interaction`；两张只在 token 上不同的卡是同一张卡。
2. token 只随卡片下行到页面；**不得**写进可靠业务 receipt、Replay 正文、session 事件正文或日志。
3. `shown`/`clicked` 由 U 侧 POST 到既有 bound 端点，不走旧 `trackEvent` 补漏斗步骤；旧 `trackEvent` 保留为诊断。
4. 拒收（签名错、未知 key、过期、跨系统 producer、字段类型错、动作非法、篡改）时，business 事件、inbox、漏斗、UNKNOWN 台账**均无新增行**；同 ID 同内容可重试回放，同 ID 异内容 409，并发不泄露唯一约束错误。
5. gateway 自身的“卡片透传”不等于“卡片已到页面”：页面证据必须来自真实流 + DOM，不由 gateway 日志替代。
6. **v3 补充**：gateway 可以纯转发确认/取消路由，但**实际接收边界必须完成调用者鉴权与会话归属校验**；仅凭知道 `session_id` 不得续跑，也不得把 `binding_token` 当业务准入。

## A5 BUS-017 排除账户卡与交易卡

BUS-017 = 搜索结果卡片的点击率，目录合同是 `ResultCardImpressionEvent` + `ResultCardClickEvent`，并携带 `search_id`、`card_id`、`exposure_id`。现行口径：

1. 进入 BUS-017 的事件必须同时具备 `search_id`、`card_id`、`exposure_id` 三者；缺 `exposure_id` 不允许回退到 `turn_id` 或裸 `card_id`。
2. **账户卡（`card_kind=account`，含 `balance`）一律不进 BUS-017**；它属于余额查询展示，不是搜索结果卡。
3. **交易/办理结果卡（`card_kind=spec`，含 amount + 收款方或产品）也不进 BUS-017**；它归办理漏斗（start/confirm/cancel/success）与自有卡片口径。
4. 被排除的事件照常入库、不删行，等待各自漏斗；不得为了凑分母把它们并入 BUS-017。
5. “50% 可见比例”需要独立曝光来源；当前源码没有该来源时保持 `WAITING_SOURCE`，不得由 clicked 反推 shown、不得把 0 当真实比例。

### 11-30 Phase 1 搜索卡签名接入

- `OBS_INTERACTION_BINDING_V2.` 沿用绑定入口和 `shown` / `clicked` 动作。搜索产物签名包含 `searchId`、`cardId`、`exposureId`、`cardType` 及从 0 起的 `position`。验收要求浏览器实际看到卡片后提交曝光。购买按钮点击关联同一已持久化曝光。重复请求复用事件 ID，内容冲突拒收。
- 服务端为每栈单独注入键与固定 system/producer 归属。平台验签后再次从 `SystemDirectory` 核对 ACTIVE 系统及 producer 归属。V1 仍服务旧卡及原动作契约。详情打开当前走匿名隔离路径。
- 点击证明可见推荐卡上的购买意图。办理事实继续沿 A1 的实际操作身份独立核验。P09-A13 的新候选真实分母由 Phase 1 实跑记录裁定。

## A6 测试编号（固定，逐条可判红）

本单元用例统一前缀 `P09-A`，编号一经发布不再复用：

| 编号 | 判据摘要 | 允许首跑绿 |
| --- | --- | --- |
| P09-A01 | 真实转账：确认后工具真实执行，投影 outcome=COMPLETED、code_source=TOOL_STATUS、result_code=COMPLETED、receipt_kind=DEMO_SIMULATION_RESULT，且与卡片 operation_id 同为 LINKED | 是（生产路径首跑绿合法） |
| P09-A02 | 同一次转账的 session/operation_id/attempt 在卡片 payload 与投影行上完全一致；任一不一致判 REJECTED | 是 |
| P09-A03 | 真实取消：四字段 CANCELLED + 码源 CONFIRMATION_STATUS，且该 operation 无资金移动记录 | 是 |
| P09-A04 | 负控：不发 clicked，BUS-009/BUS-018/BUS-012 全为 0（不得出现“缺步用别的步补”） | 否（必须先红后绿） |
| P09-A05 | 负控：确认但投影 outcome 不是带模拟回执的 COMPLETED → 判非成功，success 计数 0 | 否 |
| P09-A06 | 负控：重放（同 ID 同内容）回放不新增行；同 ID 异内容 409 | 否 |
| P09-A07 | 负控：篡改 payload / 未知 key → 401；撤权 / 跨系统 producer / 过期 → 403 或 Expired 语义；均无新增 business 行 | 否 |
| P09-A08 | 负控：客户端 EOF、会话中断、HTTP 断连**不等于**业务取消，cancel 计数 0 | 否 |
| P09-A09 | 负控：旧页面缺 token → `shown`=0、`clicked`=0 | 否 |
| P09-A10 | 负控：桩注入 interaction 必须判红（真实流未产卡时不得出现任何绑定卡片事件） | 否 |
| P09-A11 | 真实流卡片到页面：DOM 里的卡由真实 `tool_output` 经 `BankBoundCardBoundary` 贴出，card_id/flow_id/operation_id 可核，桩路径判红 | 是（真实路径） |
| P09-A12 | 长流首展落在 `issuedAt` + 300 秒之外：shown=0 且有 `BOUND_INTERACTION_EXPIRED` 诊断，无静默重签 | 是 |
| P09-A13 | BUS-017 排除：账户卡与交易结果卡事件入库但不进 BUS-017 分子分母；缺 exposure_id 不回退 | 是（负控需先红） |

## A7 问题处理及跟踪记录

| 编号 | 问题 | 处置 |
| --- | --- | --- |
| P09-P-01 | `p09-link-960fbf1/balance/outbox.db` 唯一行是 PENDING / INVALID_INGEST_ACK / attempt=3，只能证明叶子投影，不证明平台接纳 | 本轮补真 ACK，报告给平台库行原件，不再写“有 1 行” |
| P09-P-02 | 堆直方图只在脚本 stdout，未落盘 | 本轮 `jcmd GC.class_histogram` 输出写文件进证据目录 |
| P09-P-03 | 余额 leaf 用的是解决方案树既有 `target` jar，不是本轮冻结 | 本轮建 release，真实复制到 `tmp/test/releases/<releaseId>/`，manifest 含外层与关键内嵌依赖 SHA256，另存证据目录，并从冻结目录启动 |
| P09-P-04 | 工作流模块曾以“被未跟踪 `BankJointRecoveryProcess` 挡住”为由不跑模块级 fresh | 该类已不存在、树 clean；本轮补模块级 fresh 并记真实 exit |
| P09-P-05 | P09 两份 1103 报告属不同 run，易被拼成矛盾链 | 在标题/范围标注各自 run 与覆盖边界，保留原 NOT_RUN 表述 |
| P09-P-06 | 办理四步从未闭合，历史表述易被读成“已办理” | 以 A1 合同重写；四步未实测前一律记 NOT_RUN，不追认 |
| P09-P-07 | 长流 token 首展未复现过期 | 以 A3 + P09-A12 单独取证；未取证前该门 NOT_RUN |
| P09-P-08 | 工作流模块未改用 `BankBoundCardBoundaryFactory`（全树仅 business-result 模块有） | 属框架适配层，可在本树改；触及 Core/SPI 签名则按停止点停手 |
| P09-P-09 | BUS-017 曾用 bare card_id 或 turn_id 兜底，导致余额卡进入点击率 | 以 A5 排除；事件保留，不删行 |
| P09-P-10 | （1104 实施补充）`p09-link` 旧行无法确认平台接纳：生产者 `balance-agent` 未在 `obs_system_producer` 登记，且 `session-events.endpoint=http://127.0.0.1:9/unused` 指向无监听端口（按配置请求到不了平台）。`INVALID_INGEST_ACK` 是发送方侧统一失败码，含义是**发送方尚未确认接纳**，**不是**「平台拒收」或「平台未落库」 | 旧行保持 PENDING 不动、不重投、不改状态补成已接纳；判定平台是否落库必须按 event ID 核对实际响应与平台事实行（`session_event_inbox` / `session_fact_events`），不能只看 outbox 的 `last_error`。新 run `p09-ack-1104-20261104-195828` 用已登记生产者 `mobile-bank-jiuwen-java-e2e` + 可达平台，`SENT/attempt=1` 并落平台库行。两 run 的 operation_id 不同，禁止拼链 |
| P09-P-11 | （1104 实施补充）后端 jar 直接启动会在 93s 后 `Application run failed: bootstrap administrator credentials are missing or invalid`（首次尝试平台端口开着但进程已退，造成“假 ACK 失败”） | 启动必须同时给 `OBS_BOOTSTRAP_ADMIN_USERNAME` 与 `OBS_BOOTSTRAP_ADMIN_PASSWORD`；就绪判定改为等日志 `Started ObservabilityBackendApplication` 且进程存活，不再只看端口 |
| P09-P-12 | （1104 实施补充）同一生产者写 intent 与 balance 会让同会话同 sequence 撞 `uk_session_fact_sequence` | 按 Q11 单点记账：本 run 关闭 intent 的 `session-events.enabled`，balance 为唯一 owner；正式多 owner 场景按 `SessionEventAgents` 分配 |
| P09-P-13 | （1104 实施补充）H2 Shell 打印 CLOB 会显示 “data is partially truncated”，截断后的 `safe_projection_json` 不能当原件 | 用 `CSVWRITE` 导出整行 CSV 作为原件（注意 CSV 为 GBK 编码）；Shell 输出只作台账核对 |
| P09-P-14 | （1104 实施补充）工作流模块 fresh 真实失败：`WorkflowAgentTelemetryTest` 2 errors（`NoSuchMethodError: OtelRail.<init>(boolean)`、`MODEL_UNAVAILABLE`） | **已修（本树适配层）**：`workflow-bank/pom.xml` 的 `agent-core-java` 从 `0.1.16` 改为 `0.1.17-obs-bank-consumer-1`，与 `business-result` 适配层及四份 runtime 内嵌版本对齐；重跑 `clean test` → 60 tests / 0 failure / 0 error / exit 0。`MODEL_UNAVAILABLE` 同一根因（旧 core 无 `(boolean)` 构造），修后一并消失，不单列环境缺陷 |
| P09-P-15 | （1104 实施补充）上述 P09-P-14 的 pom 版本变更属**影响制品的输入变化**，使 release `jiuwen-p09a-1104-20261104-192808` 对 workflow 模块失效；若沿用旧 manifest 签 workflow 即误签 | 原 manifest **不改写**（`manifestUntouched: true`），失效另册登记（`release-invalidation-1104.md` + `manifest-invalidation-1104.json`）；workflow 侧结论不得引用该 release，要签须新建 release ID 并重算外层与内嵌 SHA256 |
| P09-P-16 | （1104 实施补充）测试用例原写诊断码 `BOUND_CARD_TOKEN_EXPIRED`，生产实际返回 `BOUND_INTERACTION_EXPIRED`（HTTP 403 / 40301）；A12 的浏览器侧 >300s 首展也**未复现** | 按实际码修正用例判绿条件（改文档，不改生产）；A12 只记「组件 PASS / 运行态 FAIL-OPEN」，不写「已修」。残留风险：token 在 turn 起点集中签发，长流晚到卡片会成批被过期拒绝（计 0），端到端未验证 |
| P09-P-17 | （1104 实施补充）A13 的「50% 可见比例」只有夹具造数（`searchResultExposuresInOneTurnStaySeparate` 的 0.5），无真实搜索曝光来源 | 组件层判据成立（三键齐全才计入、缺 `exposure_id` 不回落 `turn_id` 或裸 `card_id`），但**真实来源照实标缺**；报告不得引用 0.5 作实测比例，运行态记 FAIL-OPEN |
| P09-P-18 | （1104 表述纠正）把 outbox 的 `last_error=INVALID_INGEST_ACK` 误读为「平台拒收」或「平台绝未落库」。发现方式：外部审核指出该措辞越权——错误码只反映发送侧，报告却写成平台侧结论 | 正确读法：该码表示**发送方尚未确认接纳**（sending side has not received an acceptance acknowledgement）；判定平台是否落库必须**按 event ID 核对实际响应与平台事实行**（`session_event_inbox` / `session_fact_events`），不能只看 outbox 的 `last_error`。已有 `PENDING` 原件保留原状，**不得再次发送或改状态补成「已接纳」**。仅表述与读法修正，无新增执行证据 |
| P09-P-19 | （1105 合同修订）v2 把 `binding_token` 当业务准入，并接受「知道 `session_id` 即可续跑」；与主人 O1 裁定冲突 | 合同升 v3（v2 原文保留在附录 A）：token 仅观测（`shown`/`clicked`），业务续跑须调用者鉴权 + 会话归属；`operation_id`/`attempt` 唯一生成权归 leaf，Root 只读受控投影；幂等改为 `(session, operation, attempt)` 单决定。A 系列状态不变 |
| P09-P-20 | （1105 外部复核修正）v3 四处不闭环：① C-06′ 统一「结算行仍 1 条」，把 `CANCEL` 胜出也计 1 条；② 合法重放未写校验顺序，可被「旧视图」再拒；③ EOF 被读成禁止已受理操作完成；④ 前置只列 C-11/C-12，漏 C-13 | 合同升 v3.1：① `CONFIRM` 胜出 1 条 / `CANCEL` 胜出 **0 条** 分开写；② 校验顺序固定「先判幂等命中 → 返原结果 → 不重判视图新鲜度」（后经 P09-P-21 细化为三级）；③ EOF ≠ 取消，仅尚无有效确认者禁止成功结算；④ C-11/C-12/C-13 三条**并列**前置，各配可失败判据；⑤ 新增 §9 身份与观测边界；⑥ `00` 索引同步列为**交付未完成项**（合同 §8.1）。执行侧工单见 `docs/plans/Jiuwen-Java高码-P09执行侧工单-C11C12C13-1105.md`。A 系列状态不变 |
| P09-P-21 | （1105 主 agent 复核）① 工单只写「先判幂等命中」，缺鉴权前置，可形成「缓存回执旁路」；② 工单开头「外包不实现三项」与 C-11 责任归属矛盾；③ 「只剩主线 C-12/C-13、外包无活」判断不成立；④ `00` 索引在合同 §8.1 被锁死成「只改两行」 | ① 顺序固定为 **鉴权 + 归属 → 幂等 → 投影**，合法重放只免投影新鲜度，新增 C-14′/N-11-06（无凭据但命中幂等必须 401/403）；② 工单改为按项分工（C-11 外包先行、C-12/C-13 交主线）；③ 撤回该判断，C-11 列外包三项先行（落点定位、凭据复用、归属来源）；④ §8.1 改为按议题检查四处（现行权威/作废条文/不变式/变更记录）。另产《主线接收请求》 |

## A8 确认/取消入口合同 v3.1（O1）修订落点（2026-11-05，含 1105 外部复核修正）

主人裁定选 **O1（O2/O3 不采用）**，合同由 v2 升 v3、再按 1105 外部复核升 v3.1（v2 原文完整保留在该文件附录 A）。A1–A7 中需补强或改写的落点如下；**不改任何 A 用例编号，也不改既有 BLOCKED/NOT_RUN 状态**。

| 条款 | v2 / 旧读法 | v3 现行 | 影响用例 |
| --- | --- | --- | --- |
| 身份生成权 | 扩两个白名单字段即可；Root 可从结算视图重新取号 | `operation_id`/`attempt` **唯一由 leaf 生成**；Root 只读取并保存受控投影，不重算、不成为第二个权威写者 | A02、A06 |
| 取号时点 | 等终态结算行产生后才取得操作身份 | 确认前必须能读到 leaf 的**待确认操作视图**（session、leaf Task、operation、attempt、version） | A01、A02 |
| 投影绑定 | 三键一致即可 | **五项绑定 + 版本**；缺失/过期/不一致 → 拒绝续跑（409 语义），不猜值 | A02、A06、A09 |
| `binding_token` | 能力凭据、承担准入；缺失即拒 | **观测凭证**，仅授 `shown`/`clicked`；缺失/过期只拒观测，不阻合法业务确认/取消 | A07、A09、A12 |
| 准入鉴权 | 与 `/api/bank/chat` 同一域（无鉴权）；知道 `session_id` 即可续跑 | **调用者鉴权 + 会话归属校验**；gateway 可纯转发，接收边界必须验授权 | A01、A03、A07 |
| 幂等 | 四元组含 `choice`；同键异内容 409 | 幂等域 `(session, operation, attempt)`；同决定重放返原结果；`CONFIRM`/`CANCEL` 竞争仅一胜、后到不二次进工具体；**不承诺外部 exactly-once** | A06 |
| 结算行数（1105 修正） | 统一按「仍 1 条」计 | `CONFIRM` 胜出 → 成功结算 **1 条**；`CANCEL` 胜出 → 成功结算 **0 条**（余额/流水零移动）。两条判据分开写，不得合并成「仍 1 条」 | A03、A06 |
| 重放校验顺序（1105 修正） | 未写；重放可能被「旧视图」再拒 | **三级不可交换**：① 调用者鉴权 + 会话归属 → ② 幂等重放判定 → ③ 未命中才校验五项投影。②命中返原受理/结果（`200`，`replayed=true`），**只免投影新鲜度**；①失败一律 `401`/`403`，不得因幂等命中返回原结果（禁止缓存回执旁路）。`projection_version` 事后变化不得改判 `409` | A06 |
| EOF 语义（1105 修正） | 断连被当作禁止成功 | EOF ≠ 取消；**已取得有效确认/已受理**的操作断连后**允许正常完成**（`CONFIRM` 1 条 / `CANCEL` 0 条）；仅**尚无有效确认**者断连后不得落成功结算 | A08 |
| 投影权限边界 | 未写 | 公有投影字段不授执行权，也不得改变 140-A 私有技术等待判据 | A02、A05 |
| 实现所有权 | 未写 | 原操作身份扩展由**主线执行侧所有者**实现；外包只消费稳定接口，不并发改同一文件 | 全部（实施前置） |
| 执行前置（三条并列） | 只把 C-11/C-12 当前置 | C-11（鉴权/归属）、C-12（待确认身份投影）、C-13（单决定竞争与重放顺序）**同级并列，缺一不可验收** | 全部（实施前置） |

**状态影响**：A01–A10 仍 **BLOCKED**（入口、鉴权、待确认视图均未落地）；A11 仍 **NOT_RUN**；A12/A13 仍「组件 PASS / 运行态 FAIL-OPEN」。A07 的期望改为**两腿**——观测被拒 **且** 同一合法业务确认/取消仍成功；旧「缺 token 即拒业务」不得再用于判绿。前置清单与负控见 `docs/plans/Jiuwen-Java高码-P09执行侧工单-C11C12C13-1105.md`；交主线部分见 `docs/plans/Jiuwen-Java高码-P09主线接收请求-C12C13与Root裁定出口-1105.md`；`00` 索引 P09 段尚未同步，属**交付未完成项**（合同 §8.1），不构成豁免。



