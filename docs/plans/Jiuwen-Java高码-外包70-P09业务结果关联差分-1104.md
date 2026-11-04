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

