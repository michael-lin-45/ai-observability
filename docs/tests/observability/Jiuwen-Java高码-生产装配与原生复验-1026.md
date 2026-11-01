# Jiuwen Java高码生产装配与原生复验（1026交接）

**本报告是前次交接快照；后续十二轮的现行判断见《Jiuwen-Java高码-十二轮实施复审-1026》及接力计划§9。正式82/4/7/1不变；不把本页旧停态/PID用于当前服务操作。**

## 1. 正式进展

前期16案已关5图案，正式94实际复算82 PASS/4 FAIL/7 NOT_RUN/1 SKIP。四FAIL为SCT-04/05/06、EVT-06；七NOT_RUN为CAR-11、EVT-10/12、SCT-03/08/14、FE-11。本报告将EVT-06原生失败回写FAIL，其他案不改；不增加PASS。最终交接入口为1026接力计划。

## 2. 本批已完成

| 交付 | 实际证据 | 判定层级 |
|---|---|---|
| 默认关闭的生产签名装配 | Runtime2d7704a9：受控64KiB描述符、系统环境key、原KeyRegistry/Verifier/Task/RemoteTransport，真实A2A自动配置消费 | 组件/装配 |
| 独立审核两P1返修 | Primary混配及yes/on/1角色歧义，先RED再修872a192d；61定向0F0E | 修补已证，非原生案 |
| Runtime最终clean install | 844 tests/0F0E/22 skipped/135新XML/实际exit0；日志deployment-runtime-final-fresh.log | 全量模块层 |
| 六包真实依赖 | Solution69031335f五叶子纳入原ext，clean package exit0；六包内嵌Core同8b3028f0，私有Runtime/ext匹配，资源真实凭据比对0，角色/缺模块/错SHA负控 | 构建/制品准入 |
| 六服务实际启动 | 原根与五叶子各自Java进程，真实目录发现5叶子；原UI18478→gateway18310→root18200 | 原生装配已跑 |
| 余额新业务结果 | 原手机UI真实模型输入，根Outbox SENT，平台授权API和原Replay同显DEMO/TOOL_STATUS/余额 | 业务成功子链 |

22项skip拆分：A2AExecutionResourcesCapacityTest4、BusinessResultDurableTransportTest3、RedisTaskStoreCasTest2、HostedRedisIsolationTest3、BusinessResultTaskRecoveryTest9、ResumeContinuationRedisRestartTest1。不能写844项全执行通过，也不拿默认跳过代真实Redis。

## 3. 两次余额输入，失败与修正均保留

第一次sid=sd8ffa0e48d67，模型真实返回余额，Outbox事件06ef3bffc015adfab0120b3d44b55ac7fbf31a905a28588f3feae549bafc474b为SENT，但无business_result。原因是启动器漏启独立bank.business-result.projection-enabled。该失败证据保留consumer-native/balance-without-projection-flag，不事后改写。

补启动配方，仅核身份后重启自有root，沿用同包/密钥/Outbox，再以新sid输入：

- sid=s78c57adf74ed；trace=f565a254eb8002d3971ffe4034657e3b。
- event=1f8743e9ee89fb4dcfe933a16f3d016b8044759b948d2352cd1dad79fd81b315，SENT、TURN_COMPLETED。
- projection AVAILABLE，query_balance、attempt1、COMPLETED/TOOL_STATUS，DEMO_QUERY_RESULT，余额12800.5 CNY；无账号receipt。
- 授权session及trace接口均200，原Replay显示DEMO查询结果与TOOL_STATUS；原手机UI有真实余额结果。

这里已证Outbox提交/投递、API和原Replay；Inbox/Fact原文逐行SQL、叶子Task四承载、工具计数/耗时和新A1包回归仍须补，不据此签SCT03。浏览器helper曾误用生产/obs前缀及原始receiptKind文字作DOM定位，已按实际Vite/session与中文标签修正，只读重验通过；未为此改UI或重跑模型。

## 4. 真实停机发现的新P1与当前修补

先完成真实目录登记，再停止本轮balance PID24396，原UI再次查询：

- sid=sf1484570e97a；event=22e0e6538fa7faf019dc3a1adea1270728429f6d51ab1898d6e748692195dc3e。
- 已有可信business_result：a2a_delegate、FAILED、REMOTE_UNAVAILABLE、REMOTE_ERROR_CODE。
- 根却TURN_COMPLETED，原UI只有CHUNK和COMPLETE，ERROR=0。故EVT06/SCT04仍未通过。

根因：默认部署profile没有a2a_delegate的required失败要求；旧HTTP夹具用query_balance充当委托名，掩盖真实缺口。200fd14增加部署失败策略且只接受REMOTE_ERROR_CODE，不加委托本地成功/receipt绑定；修正真实HTTP夹具工具名。policy+HTTP先红2失败，再绿7 tests/0F0E/0skip/exit0（native-profile-green.log）。HTTP内含八个业务场景，仍只有query停机腿，不能说stream已经覆盖。

**未做**：A1完整clean回归/安装、修后六包冻结、停机stream补测、修后原生复验；未独立审核这次profile小包。200fd14源码已提交，当前冻结包仍不含该修补。不能把旧包拿来“修后验收”。

## 5. 运行及保全状态

平台9090/8765、Collector4317/4318、Workflow18411/18410/原UI18477仍运行，六角色身份核验成功。新银行六Java和reranker为释放资源已停；gateway18310及UI18478还在线，但上游已停，不是可验业务状态。停进程清单在consumer-native/stopped-before-profile-fix.json；没有盲杀其他服务、没有改系统安全策略。

共享历史DB未改；运行的是native/db副本。原认证、ACL和业务事实未重置。默认M2未安装；所有Java构建使用消费私有repository。原上游只读快照未改，Workflow未混入消费Core。HMAC私有文件不入库、不进命令行，不直接提升原始日志/请求体。

## 6. 源及交接

统一施工树为codex/jiuwen-integrated-1025，源码修补200fd14；消费Runtime872a192d、Solution69031335f、Coreac367478。正在运行的后台仍fa20815；仅A1变化不等于必须再重打后台。主仓dev-jiuwen其他WIP保留。

下一步按1026接力计划§4.2：先补停机stream的正确夹具与断言、A1全量、新六包冻结，再原UI故障复验；之后同窗口集中收剩余业务/公共案。五图不重做，不再只重复receiver基线。整体仍有六功能包与F终局，具体判据见补测用例。
