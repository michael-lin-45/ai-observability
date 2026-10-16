# Java DeepAgent 派生 Session 与远端委派隔离：测试方案与用例（2026-10-16）

## 1. 目标与判定边界

验证 DeepAgent 派生 `DeepAgentSession` 保留父请求环境，Java hosted 同 conversation 的远端委派按服务端可信 request identity 隔离父 Span、清理范围和持久化边界。此方案不改变 A2A conversation/task 语义，不新增正式验收 ID，不触碰共享平台服务或历史数据库。

本地 GREEN 只证明适配器/Runtime/Core 的合同。Hosted DeepAgent真实模型委派并发、远端服务实际接收的 traceparent、原生失败/取消及完整平台 Trace/Replay 仍需受控下游 E2E，不由单测或模块测试代签。

## 2. 测试用例

| ID | 场景 | 关键断言 | 状态/证据 |
|---|---|---|---|
| DEE-01 | DeepAgent派生Session构造 | 父请求env与默认env可读；构造入参及派生实例Map独立 | RED后GREEN；Core 1/1 |
| DEE-02 | DeepAgentSession显式setEnvs | 传入Map后再修改原Map，不改变Session持有的env | Core定向测试覆盖 |
| DEE-03 | 同sid双远端请求交错 | 两个可信request identity映射各自parent context，不互相覆盖；delegate不见内部marker | 扩展并发测试包含；扩展定向58/58 |
| DEE-04 | Hosted回调缺少可信request identity | 不调用采集delegate，不写会话级stash，不借ambient/session上下文 | RED后GREEN；扩展定向58/58 |
| DEE-05 | 显式未知request identity | 不匹配其他请求或会话级legacy上下文，缺父Span关闭失败 | 扩展定向测试覆盖 |
| DEE-06 | 请求A清理、请求B仍活动 | 只移除A；B可继续解析；所有scoped sibling排空后才清理兼容旧会话槽 | RED后GREEN；扩展定向58/58 |
| DEE-07 | 客户端伪造同名marker或可信载体缺失 | 服务端身份覆盖伪值；无可信身份则移除，不信任请求metadata | 扩展handler测试覆盖；扩展定向58/58 |
| DEE-08 | 远端调用和resume snapshot边界 | marker在本地Runtime到adapter间可用；实际网络delegate与持久化snapshot均不含marker；普通metadata保留 | Runtime定向69/69；扩展定向58/58 |
| DEE-09 | hosted DeepAgent真实远端并发 | 两个同sid请求真实重叠；模型wire与traceparent逐请求匹配；Trace/Replay闭合，失败/取消清理不串线 | BLOCKED，部分不同sid切片已通过：两个不同conversation的真实hosted A2A loopback E2E 1/1，模型请求重叠且下游traceparent逐请求映射正确；原same-sid尝试被Core活动session guard拒绝第二loop，且平台Trace/Replay、失败/取消未验。见第7节；不得把跨sid结果代签原案 |
| DEE-10 | 完整模块回归 | Core与agent-core-ext默认Maven测试保留输出、exit code、Surefire总数和skip | 扩展551例0F0E5skip、BUILD SUCCESS/exit0；Core默认fresh全量12938例、0F/0E/140skip、BUILD SUCCESS/exit0。默认命令排除system-test。历史7F结果由后续受控环境复测取代，详下方最新校正；DEE-09整体仍BLOCKED |

## 3. 定向验证命令

在各仓根目录执行，验收全量必须保存命令退出码及控制台日志；固定增量输出目录不得作正式签收证据。

```powershell
# D:\GitHub\agent-core-java
mvn -o -pl core '-Dtest=DeepAgentSessionTest' test

# D:\GitHub\agent-solution
mvn -o -pl common/agent-runtime-ext-java/agent-service-adapters/agent-service-adapters-agentcore-ext '-Dtest=EgressContextStashTest,SessionFilteredAgentRailTest,OtelRemoteAgentCallerDecoratorTest,JiuwenCoreAgentExtHandlerRequestObservationTest,HttpRequestSpanFilterTest,HostedExtAssemblyTest,HostedObservationHttpTest,OtelContractTreeTest,TraceparentPropagationTest' '-Dsurefire.failIfNoSpecifiedTests=false' test

# D:\GitHub\agent-runtime-java
mvn -o -pl service/agent-service-app '-Dtest=RemoteInvocationBatchMapperTest,RemoteInvocationBatchCoordinatorTest' '-Dsurefire.failIfNoSpecifiedTests=false' test
```

本轮结果：Core 1/1、扩展定向58/58、Runtime定向69/69通过。Core与扩展模块全量状态见专项报告，未满足全量exit证据的不得标为全绿。

不同conversation hosted A2A egress E2E复跑命令（在`D:\GitHub\agent-solution`）：

```powershell
mvn -o -f common/example/agentcore-ext-deepagent-remote-a2a-demo/pom.xml -pl egress-e2e-test -am '-Dtest=DeepAgentRemoteEgressHttpE2eTest' '-Dsurefire.failIfNoSpecifiedTests=false' clean test
```

结果1/1、0失败/0错误/0跳过、BUILD SUCCESS、Maven exit0。该测试只签不同conversation的真实hosted A2A egress切片；不改第4节same-sid正式专项要求。

运行前依赖：此E2E reactor不包含Core、Runtime adapter或agent-core-ext源码模块，当前结果从本机Maven仓解析`agent-core-java:0.1.16`、Runtime adapter `0.1.3`及Ext `0.1.2`。另一台机器须先提供相同且彼此兼容的Maven制品；不得仅把Core替换为0.1.17后宣称已测最新源码，因为该组合当前有`MemoryProvider`二进制不兼容。

## 4. 原生 E2E 前置条件

1. 使用本地受控OpenAI兼容服务或用户安排的可控模型provider；必须能记录每个下游请求实际收到的 `traceparent`，不可只断言本地header构造。
2. 两个请求使用相同conversationId且同一hosted Agent实例，以栅栏确保模型wire请求真实重叠；分配不同可信HTTP traceparent及request identity。
3. 逐请求对比HTTP根、Agent chain、模型调用Span、远端请求、Outbox/Inbox/Fact（若本场景触发业务事件）及Replay；正常、异常、取消后分别确认不串线和仅清理自身状态。
4. 停止owned进程，核对测试数据与共享9090/8765、历史H2完全隔离；没有控制端点、隔离环境或合法凭据时记NOT_RUN/BLOCKED，不发送真实外部调用。

## 5. 状态

本测试件不新增正式用例编号，不改变正式164/41/24、TC-REG-03或整包门状态。DEE-10默认模块单测回归已关闭；system-test不在该默认命令内。DEE-09已有不同conversation的hosted真实egress切片，但same-sid、平台Trace/Replay、失败/取消清理仍BLOCKED，详见[专项报告](jiuwen-java-deepagent-egress-20261016.md)和[计划](../../plans/jiuwen-resume-20261004/java-deepagent-egress-1016.md)。

### Core模型隔离后的默认全量复测（历史快照，已由下节校正，2026-10-16）

将`TeamRailCompatibilityTest.teamAgentShouldExposeSessionAndEventListenerStateLikePython`于`deliverInput`前注入固定内存ModelClient；该类6/6、BUILD SUCCESS/exit0。随后默认Core全模块测试完成，12938例、7失败、0错误、140跳过、Maven exit1；未观察到原先的HTTP 502/provider重试。失败为CLI无标记目录、LSP无根、GitPython/Git/WorktreeManager仓库外判定、Bash grep退出语义及no_proxy代理合同。只读核验`C:\.git`存在且Git根为`C:/`，因此前五项“无仓库祖先”的前提在此环境不成立；timeout输出失败本轮通过。Surefire文件见`D:\GitHub\agent-core-java\core\target\surefire-reports`；正式164/41/24与TC-REG-03不变。以上仅为当时环境快照，不是现行Core默认全量结论。

### Core默认fresh全量受控复测校正（2026-10-16）

以上7失败结果由后续fresh受控复测取代：进程级`TEMP/TMP`设为`D:\temp`，本机Git Bash目录加入`PATH`，设置`NO_PROXY`合同并清空代理变量；未修改系统安全策略或Git配置。`LogManagerTest`测试夹具显式登记`common`测试logger，解决全量组合静态Logger类型强转错误。默认fresh `mvn -o -pl core test`完整结束，12938例、0失败、0错误、140跳过、BUILD SUCCESS、Maven exit0；默认命令排除system-test。五项路径/仓库边界测试通过把JUnit临时目录移出`C:\.git`祖先范围复测，不表示Git根语义或产品运行代码改变。该门只关闭Core默认单测回归，不替代DEE-09 hosted真实远端egress并发与失败/取消清理，也不改变正式164/41/24及TC-REG-03。全量日志见`D:\GitHub\agent-core-java\core\target\core-full-suite-controlled-env-final-20261016.log`；本轮fresh复跑控制台终态再次得到相同汇总。

## 6. 早期Core全量回归安全补记（历史快照，2026-10-16）

新鲜全量命令`mvn -o -pl core test`运行到`TeamRailCompatibilityTest.teamAgentShouldExposeSessionAndEventListenerStateLikePython`时，测试触发真实ReAct/OpenAI请求路径并记录三次HTTP 502重试。无法证明endpoint为本地stub后，已停止本轮自有Maven/Surefire进程；日志没有Maven BUILD汇总，PowerShell外层打印的0不作为完整退出码。该测试组不满足模型隔离要求，后续不无隔离重跑Core全量。

排除模型调用路径后，fresh安全目标组执行228项，8失败、0错误、4跳过；新增`DeepAgentSessionTest`通过。Windows根路径/仓库发现、Bash/Python parity、timeout输出及no_proxy四类共8个既有失败复现；之前全量里的`LogManagerTest` ClassCastException未在目标组合复现，根因待证。该组只用于诊断，不替代Core全量门；修复或stub路径后再以完整Maven终态验收。运行记录保存在忽略目录`tmp/test/agent-core-full-retry-20261016.log`及`tmp/test/agent-core-core-risk-targeted-20261016.log`。

## 7. 2026-10-16 hosted loopback E2E补测与BLOCKED原因

新增测试模块为`D:\GitHub\agent-solution\common\example\agentcore-ext-deepagent-remote-a2a-demo\egress-e2e-test`。在该仓根目录运行第3节给出的`clean test`命令，完整清理并重建父聚合、Agent A、Agent B及E2E测试模块；最终`Tests run: 1, Failures: 0, Errors: 0, Skipped: 0`，reactor `BUILD SUCCESS`，Maven exit0。Surefire文件：

- `D:\GitHub\agent-solution\common\example\agentcore-ext-deepagent-remote-a2a-demo\egress-e2e-test\target\surefire-reports\com.openjiuwen.example.agentcoreext.deepagent.e2e.DeepAgentRemoteEgressHttpE2eTest.txt`
- `D:\GitHub\agent-solution\common\example\agentcore-ext-deepagent-remote-a2a-demo\egress-e2e-test\target\surefire-reports\TEST-com.openjiuwen.example.agentcoreext.deepagent.e2e.DeepAgentRemoteEgressHttpE2eTest.xml`

测试启动两个真实hosted Agent应用和一个loopback A2A记录代理；固定本地OpenAI兼容端点以两个模型wire调用同时抵达栅栏证明它们重叠。每个case都由相异conversationId触发。测试断言两个A2A请求全部到达真实Agent B，traceparent traceId分别匹配其HTTP入站根、spanId均为新非零子span，contextId/case对应，内部request marker未出现在下游正文。模型和Agent服务均只绑定127.0.0.1，不请求外部provider。OTLP接收端仅返回空成功响应，不持久化Span，因此不构成平台Trace/Replay证据。

同sid尝试仅有一条请求进入模型wire；Core `DeepAgent.startTaskLoopRuntime`对已活动session抛`IllegalStateException`拒绝第二个task loop。当前约束是拒绝，不是排队或串行保证。DEE-09的same-sid原判据不改，需用户裁决是否把入口排队/串行设为新的专项合同，或继续改造Core以支持same-sid并发。当前不同sid用例不能代签same-sid。失败/取消清理与平台Trace/Replay也未跑。

此E2E解析Core 0.1.16、Runtime adapter 0.1.3和Ext 0.1.2；当前Core checkout为0.1.17。强制替换Core到0.1.17曾触发`IncompatibleClassChangeError`（MemoryProvider二进制形态与Runtime已编译适配器不一致），因此最新源码版本矩阵尚未对齐。正式164/41/24及TC-REG-03不变。
