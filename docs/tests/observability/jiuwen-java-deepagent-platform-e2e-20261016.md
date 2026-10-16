# Java DeepAgent Hosted Egress 到隔离平台 Trace / Replay 执行报告

## 1. 结论

Task 1 的真实源码/制品闭包现已按 00 R-51/OJ-DD-14 通过：采用干净 Core v0.1.16/930，Core、Runtime 0.1.3、Ext 0.1.2 与 DeepAgent egress 测试依赖在隔离 Maven 仓均 BUILD SUCCESS，dependency tree 和关键制品 SHA 已核验。但共享服务预检仍因 9090/9092/8765 有既存监听而失败关闭。DEE-PLAT-01 整体 `BLOCKED`；DEE-PLAT-02 至 DEE-PLAT-10 为 `NOT_RUN`。没有启动 backend、UI、Redis、Collector、Agent 或浏览器，没有触碰共享观测栈。正式验收仍为 164/41/24，不增加 PASS。

用户于 2026-10-16 指示“继续下一包”，本报告按该指示施工前置门；不将该授权解释为允许绕过版本闭包、默认 m2 隔离或共享服务保护。

## 2. 实现与测试证据

- 新增 `test/observability/run-deepagent-platform-e2e.ps1`，提供一次性 run root、Core/Runtime/solution 源快照 manifest、版本兼容核对，以及只读 listener fail-closed 检查。
- 新增 `test/observability/deepagent-platform-runner.test.mjs`。首次 runner RED 为 4/4；实现初版后 GREEN 4/4；加入 dependency tree 与真实 egress JAR 编译闭包合同后最终执行为 8/8，exit 0。
- 八个行为合同覆盖重复 run id 不覆盖已有证据、附加端口被占用时拒绝且不停止 listener、Core 版本 pin 不一致时不启动服务、manifest 和命令输出不包含进程密码/token，以及依赖树选中版本一致、冲突版本拒绝、JSON CLI 和合成仓/fake Maven 闭包构建与源 JAR 哈希。
- 依赖树解析、BuildSourceClosure 合成 Git/fake Maven 合同继续保留；本轮又以真实源码和 run-owned Maven 仓构建 Core、Runtime、Ext 及 DeepAgent egress 测试依赖。真实 dependency tree SHA 与三个 selected source artifact SHA 已生成并与源码版本闭合，不再把真实闭包描述成未运行。
- egress A/B 的可执行 Spring Boot JAR 在 testCompile 中不能作为普通类路径依赖。新增合同先 RED，再要求依赖 reactor 执行 `clean install` 并设置 `spring-boot.repackage.skip=true`；真实 egress reactor BUILD SUCCESS，实际隔离 JAR 的应用类位于普通包路径而非 `BOOT-INF/classes`。该构建用 `-DskipTests`，只证明源码/测试编译依赖闭合，不代表运行 E2E 用例。
- BuildSourceClosure 只写本 run 的 Maven 仓且不启动服务，不要求共享端口空闲；实际服务阶段仍必须先通过 PreflightOnly。最新共享服务预检仍未通过。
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

结果 exit 1：9090 已有 listener，fail-closed。只读快照为 9090/9092 属 PID 60920、8765 属 PID 46420；没有连接或停止这些进程，manifest 记 `serviceStart=NOT_STARTED`。source closure 可独立成功，不代表服务隔离门已经通过。

## 4. 专项逐案状态

| 用例 | 状态 | 证据/原因 |
|---|---|---|
| DEE-PLAT-01 | BLOCKED | 真实源码和制品闭包 PASS；共享服务 PreflightOnly 因9090/9092/8765 listener 未通过，未进入隔离平台启动 |
| DEE-PLAT-02 | NOT_RUN | Agent hosted 实跑未启动 |
| DEE-PLAT-03 | NOT_RUN | Collector 与平台 Trace 未启动 |
| DEE-PLAT-04 | NOT_RUN | 未生成真实 SessionEvent 出站 |
| DEE-PLAT-05 | NOT_RUN | 未对 Outbox/Inbox/Fact 计数 |
| DEE-PLAT-06 | NOT_RUN | 未运行用户 ACL/API 对照 |
| DEE-PLAT-07 | NOT_RUN | 未启动浏览器 UI |
| DEE-PLAT-08 | NOT_RUN | 无本次真实 Trace 可验证图定义缺失表现 |
| DEE-PLAT-09 | NOT_RUN | 未制造真实 503 或重试 |
| DEE-PLAT-10 | NOT_RUN | 未停机对账；没有读取 `event_json` |

## 5. 继续条件

1. 当前源码组合及真实 dependency tree/SHA 闭包已通过；若源 revision 或依赖选择有变化，须用新的 run id 重新构建，不得使用默认 m2。
2. 等共享 9090/9092/8765 的所有者正常停止服务后，再只读核验端口/PID并运行 PreflightOnly；本包不替用户关闭共享服务。
3. 只有服务 PreflightOnly 通过后才继续 Task 2–5 的真实 HTTP、平台 Trace/Replay、权限、浏览器 UI 与停机后对账。在此之前 DEE-PLAT-01 保持 BLOCKED，其余为 NOT_RUN。
