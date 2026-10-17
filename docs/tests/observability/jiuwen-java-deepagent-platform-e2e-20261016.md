# Java DeepAgent Hosted Egress 到隔离平台 Trace / Replay 执行报告

## 1. 结论

Run 07 已完成隔离式 Java DeepAgent hosted egress 到平台 Trace / Replay 整链。Task 1–5 完成，DEE-PLAT-01..10 专项10/10 PASS：真实 Agent A/B hosted 请求、Collector持久Trace、SessionEvent Outbox、ACL负例、观测台真实 UI、无图定义反例、lost-ACK重试与停机后只读对账均实际通过。共享9090/9092/8765在运行前后均无监听；本轮没有连接恢复后的历史库。正式验收仍为164/41/24，不增加正式PASS。

用户于2026-10-16明确授权释放共享端口并尽快完成验证。本报告记录该授权范围内的隔离测试；所有服务和数据仍限定在唯一run root，不将授权扩展到共享历史库或正式账本。

## 2. 实现与测试证据

- 新增 `test/observability/run-deepagent-platform-e2e.ps1`，提供一次性 run root、Core/Runtime/solution 源快照 manifest、版本兼容核对，以及只读 listener fail-closed 检查。
- 新增 `test/observability/deepagent-platform-runner.test.mjs`。首次 runner RED 为 4/4；实现初版后 GREEN 4/4；加入 dependency tree 与真实 egress JAR 编译闭包合同后最终执行为 8/8，exit 0。
- 八个行为合同覆盖重复 run id 不覆盖已有证据、附加端口被占用时拒绝且不停止 listener、Core 版本 pin 不一致时不启动服务、manifest 和命令输出不包含进程密码/token，以及依赖树选中版本一致、冲突版本拒绝、JSON CLI 和合成仓/fake Maven 闭包构建与源 JAR 哈希。
- 依赖树解析、BuildSourceClosure 合成 Git/fake Maven 合同继续保留；本轮又以真实源码和 run-owned Maven 仓构建 Core、Runtime、Ext 及 DeepAgent egress 测试依赖。真实 dependency tree SHA 与三个 selected source artifact SHA 已生成并与源码版本闭合，不再把真实闭包描述成未运行。
- egress A/B 的可执行 Spring Boot JAR 在 testCompile 中不能作为普通类路径依赖。新增合同先 RED，再要求依赖 reactor 执行 `clean install` 并设置 `spring-boot.repackage.skip=true`；真实 egress reactor BUILD SUCCESS，实际隔离 JAR 的应用类位于普通包路径而非 `BOOT-INF/classes`。该构建用 `-DskipTests`，只证明源码/测试编译依赖闭合，不代表运行 E2E 用例。
- BuildSourceClosure 只写本 run 的 Maven 仓且不启动服务，不要求共享端口空闲；实际服务阶段必须通过隔离与端口前置门。最初共享服务预检失败为历史状态，已由用户授权释放后的 Run 07 前后端口空闲检查取代。
- RED→GREEN 的端口用例仅对测试临时监听器做连接确认，未连接共享端口。

## 3. 真实来源与前置门结果

源码及隔离制品 manifest：`tmp/test/java-deepagent-platform/source-closure-20261016-09/source-manifest.json`。选择干净 Core `v0.1.16`/`origin/930`（revision `308d7bbfc2b2f8365e4dd47d8694c8c34fb18c31`）；Runtime 与 solution 的 dirty 源快照及差异摘要也记录于同一 manifest。

| 源仓 | Revision | Source version | 工作树 | 结果 |
|---|---|---|---|---|
| agent-core-java | 308d7bbfc2b2f8365e4dd47d8694c8c34fb18c31 | 0.1.16 | clean detached worktree | PASS |
| agent-runtime-java | 2e8be0d50d7b076b8d761adffda33122564aaa70 | 0.1.3 | dirty 35 entries，SHA 1069322efbd81ef4aef5c2eaf2a419d16f3e96c1fd102c536f5908ffed744ba2 | PASS |
| agent-solution | b74d4254d6c15453c30350d33931366ba1d3f3da | 0.1.2，Ext 0.1.2 | dirty 41 entries，SHA 4bad5239d955200caa640b622d3fa172f718eb332886847be7d42c95b0747d1f | PASS |

真实闭包命令：

~~~powershell
pwsh -NoLogo -NoProfile -NonInteractive -File test/observability/run-deepagent-platform-e2e.ps1 -AgentCoreJavaRoot D:/GitHub/agent-core-java-deepagent-e2e-core-016-20261016 -RunId source-closure-20261016-09 -BuildSourceClosure
~~~

结果 exit 0。Core、Runtime、Ext、DeepAgent egress dependency reactor 与 Maven `dependency:tree` 均 BUILD SUCCESS。dependency tree SHA-256 为 `fc32295558c31024b615f8a28e3476484b06287e9b19e726204fe4c77e5e2e60`；选中 Core 0.1.16 SHA `24902113f4229a125461e7869806063e0297babdf303b432e4a02c3dbeb7de96`、`agent-service-app` 0.1.3 SHA `ed69d22c906aff836b4100e34160530dc20c1c61c99126942b41b624c6199175`、Ext 0.1.2 SHA `755325ca7b42b47ed53b78ee0aa72fb7abdbfdbd07d0f9e739808120bbab5bdd`，均与清单内选中源制品哈希及版本相同。日志和依赖树均保留在 run root。Egress reactor 使用 `clean install -DskipTests -Dspring-boot.repackage.skip=true`：testCompile 已执行但测试方法被跳过；该路径只用于编译闭包，不是 hosted E2E 通过证据。Agent A/B jar 已核验为普通 classpath JAR，类位于根包路径。

先前 `source-closure-20261016-01/05` 在 dirty Core 0.1.17 上按 Runtime/DeepAgent 固定 0.1.16 声明失败；该诊断快照由 00 R-51/OJ-DD-14 指定的 `.16/930` clean worktree 真实闭包取代，不再是当前源码状态。旧记录保留用于溯源，未通过修改 Runtime 或示例版本绕过。

最新服务隔离预检命令：

~~~powershell
pwsh -NoLogo -NoProfile -NonInteractive -File test/observability/run-deepagent-platform-e2e.ps1 -AgentCoreJavaRoot D:/GitHub/agent-core-java-deepagent-e2e-core-016-20261016 -RunId service-preflight-20261016-11 -PreflightOnly
~~~

该早期预检 exit 1：9090 已有 listener，fail-closed。只读快照为 9090/9092 属 PID 60920、8765 属 PID 46420；当时没有连接或停止这些进程，manifest 记 `serviceStart=NOT_STARTED`。此阻塞记录保留为历史；用户随后授权释放共享端口，Run 07 另用新run id完成全链，并在运行前后确认共享端口为空。

## 4. 专项逐案状态

| 用例 | 状态 | 证据/原因 |
|---|---|---|
| DEE-PLAT-01 | PASS | 源闭包、隔离H2/Redis/Outbox/Collector、随机端口、进程归属与前后共享端口检查均通过；owned进程停机确认 |
| DEE-PLAT-02 | PASS | 两个真实 hosted Agent 完成不同conversation请求；loopback模型wire和A2A代理实证请求及traceparent对应 |
| DEE-PLAT-03 | PASS | 平台API读取到2条持久Trace与6个Span |
| DEE-PLAT-04 | PASS | 2条真实Agent A终态事件的session/turn/sequence/trace/type/status与平台Trace及临时system/producer归属相符 |
| DEE-PLAT-05 | PASS | 2条Outbox对应2条Inbox和2条Fact，lost-ACK重试无重复事实 |
| DEE-PLAT-06 | PASS | 授权viewer可查询；无scope、匿名和machine token的人类查询均拒绝且不泄漏对象 |
| DEE-PLAT-07 | PASS | Playwright真实登录观测台，Trace/Session页面与本轮数据一致，截图及脱敏证据已留存 |
| DEE-PLAT-08 | PASS | 缺graph.definition时页面显示collected spans与`WAITING_SOURCE`，未推断动态业务路径 |
| DEE-PLAT-09 | PASS | 一次真实出站事件经代理经历503后以相同event_id重试，Outbox最终SENT |
| DEE-PLAT-10 | PASS | 停机后H2与SQLite只读对账通过；2 Outbox=2 Inbox=2 Fact，2 Trace/6 Span，重试1次；`event_json_read=false` |

## 5. 继续条件

1. 本专项 Task 1–5 与 DEE-PLAT-01..10 已完成；如源码revision或依赖选择改变，必须使用新run id重建，不得使用默认m2。
2. 不再有本专项共享端口阻塞；后续复跑仍须只读核验共享端口并使用全新run id，不复用Run 07数据目录。
3. 本报告不签DEE-09 same-session、Agent失败/取消/崩溃可靠性、Finance真实receipt、Studio生产查询链、原生protobuf接收、正式164/41/24或TC-REG-03。

## 6. Run 07 最终执行摘要

- Run root：`tmp/test/java-deepagent-platform/deepagent-platform-full-20261016-07/`。完整命令见实施计划和测试方案。
- `full-e2e-status.json` 为 `PASS`；source closure、platform/collector/java/ui 和 outbox/inbox/fact/trace reconciliation 均 PASS。Java hosted Maven、Playwright、Task6、H2 safe snapshot、post-stop reconciliation exit code 均为0。
- 平台侧事实：2条Trace、6个Span、2条Inbox、2条Fact；Outbox有2行，其中1条经历lost-ACK retry，retry event最终SENT。Reconciliation记录 `event_json_read=false`。
- 真实页面证据在run root的`playwright/`，包括Trace detail、Session Replay、无图定义视图截图与脱敏evidence JSON。不得从截图或日志复制敏感event body。
- `task6-owned-processes.json`中本轮owned进程均`stop_verified=true`、`remaining_count=0`；Collector `live-process-evidence.json`记录日志密钥扫描PASS及共享端口运行前后空闲。结束后的只读监听检查也未发现9090/9092/8765 listener。
- 早期Run 01–06的失败诊断保持在各自tmp/test目录，既未删改也未被最终Run 07覆盖。
