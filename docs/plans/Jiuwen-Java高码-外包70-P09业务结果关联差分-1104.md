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

`business-result` 0.1.2 安装到 `D:/GitHub/closures/r37-closure70-1103-cache/m2-workflow/repository`，SHA256 `310263599B71407DCBF4F921BE61F8525C6F30481C385E3284768671DC9C398F`，含 `RegisteredOperationIds`。intent runtime 打包进同一私有缓存，fat jar SHA256 `C11842420FA6203A0711FD0A56AB9A0BA5F2747948BB8B522793233F12F8E0F7`。其中的 `BOOT-INF/lib/business-result-0.1.2.jar` 与上面的 SHA 相同，并含 `BankBoundCardBoundaryFactory`。没有写入默认 M2，也没有写入观测缓存。这是构建产物，不是一次已启动的银行进程。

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

