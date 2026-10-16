# Java DeepAgent 派生 Session 与远端委派请求隔离施工验证报告（2026-10-16）

## 结论

请求级上下文隔离的本地实现、定向合同测试、扩展模块全量回归及Core默认单测全量已完成；扩展fresh全量551例、0失败/0错误/5跳过，Core默认fresh全量12938例、0失败/0错误/140跳过，均为BUILD SUCCESS且Maven退出码0。另有真实hosted Agent A/B的loopback A2A egress切片1/1：不同conversation请求在模型wire真实重叠，并逐请求验证下游实际traceparent。DEE-09整体状态现为BLOCKED而非NOT_RUN：原same-sid尝试被Core活动session guard拒绝第二task loop，且无平台Trace/Replay或失败/取消清理；当前测试解析Core 0.1.16，不等同Core 0.1.17 checkout的全源码矩阵。本包仍未整体验收通过。

正式验收仍为164/41/24，TC-REG-03不变；本包不增加正式PASS。

## 实施内容

- `agent-core-java/core/.../DeepAgentSession.java`：构造器接收Map配置时复制默认env并合并请求env；`setEnvs`防御性复制，避免派生Session丢失请求标识或共享可变Map。
- `agent-solution/.../SessionFilteredAgentRail.java`：hosted回调要求Rail绑定可信request identity，且Session携带相同env；缺失/不匹配时拒绝采集。Hosted路径按请求存储上下文，不新写会话级旧槽。
- `agent-solution/.../EgressContextStash.java`：新增conversation与request identity双键上下文，支持精确查找/清理；清理一个请求时保留并发sibling。
- `agent-solution/.../OtelRemoteAgentCallerDecorator.java`：hosted只允许精确request identity查找，不回退会话槽或bridge；调用实际网络delegate前剥离内部marker。
- `agent-runtime-java/.../RemoteInvocationBatchMapper.java`：将内部marker列入resume快照保留键，防止进入持久化恢复数据；普通metadata继续保留。
- Handler端用可信当前Trace的traceId/spanId重建marker，覆盖客户端伪值；没有可信载体则移除伪marker。

## RED / GREEN 与验证证据

| 范围 | RED证据 | GREEN结果 | 限定 |
|---|---|---|---|
| Core派生Session | `DeepAgentSessionTest`先断言父请求env，旧代码仅返回默认env，1例失败 | `mvn -o -pl core '-Dtest=DeepAgentSessionTest' test`：1/1，BUILD SUCCESS | 只证明checkout Core合同 |
| agent-solution扩展 | 缺request identity回退与旧槽清理测试先见红；并发双请求、未知身份、handler伪造marker有定向覆盖 | 合批9类测试：58/58，0F/0E/0skip，BUILD SUCCESS | 不等于真实下游请求 |
| agent-runtime-java | resume snapshot遗漏marker与普通metadata边界补断言 | Mapper及Coordinator：69/69，BUILD SUCCESS | 本地Runtime模块定向测试 |
| agent-core-ext全模块 | 未以完整模块终态作为本包GREEN | fresh重跑551例，0 failure、0 error、5 skipped | Maven进程exit 0，BUILD SUCCESS；完整日志 `tmp/test/agent-core-ext-full-20261016.log` |
| agent-core-java全模块 | 先前Core结果未形成有效全量结论 | 默认fresh Core全量12938例、0 failure、0 error、140 skipped、BUILD SUCCESS/exit0 | 受控进程环境下复跑；默认命令排除system-test。DEE-09不同conversation的真实hosted egress切片已通过；same-sid、Trace/Replay与失败/取消仍未闭 |
| Hosted DeepAgent真实远端E2E | 初始缺少受控endpoint，后以loopback Agent A/B、确定性模型和记录型A2A代理补跑不同conversation切片 | 部分通过；DEE-09整体BLOCKED | 不用外部密钥/计费模型；通过范围不包含same-sid、平台Trace/Replay及失败/取消 |

扩展模块fresh全量命令：

```powershell
mvn -o -pl common/agent-runtime-ext-java/agent-service-adapters/agent-service-adapters-agentcore-ext test
```

扩展定向命令：

```powershell
mvn -o -pl common/agent-runtime-ext-java/agent-service-adapters/agent-service-adapters-agentcore-ext '-Dtest=EgressContextStashTest,SessionFilteredAgentRailTest,OtelRemoteAgentCallerDecoratorTest,JiuwenCoreAgentExtHandlerRequestObservationTest,HttpRequestSpanFilterTest,HostedExtAssemblyTest,HostedObservationHttpTest,OtelContractTreeTest,TraceparentPropagationTest' '-Dsurefire.failIfNoSpecifiedTests=false' test
```

Runtime定向命令：

```powershell
mvn -o -pl service/agent-service-app '-Dtest=RemoteInvocationBatchMapperTest,RemoteInvocationBatchCoordinatorTest' '-Dsurefire.failIfNoSpecifiedTests=false' test
```

## 仍未证明的事项（2026-10-16补测后）

1. same-sid远端委派并发。Core `DeepAgent.startTaskLoopRuntime`拒绝已活动session的第二个task loop；现需裁决改入口队列/串行合同，或改造Core支持同sid并发。
2. 平台Trace/Replay闭合，以及远端失败、取消、超时、异步收尾下真实清理与可靠身份对账。当前loopback OTLP接收端返回空成功，不储存Span。
3. E2E版本矩阵对齐。当前Surefire classpath含Core 0.1.16；本机Core checkout 0.1.17替换曾发生MemoryProvider二进制不兼容错误，尚未验证Runtime/Ext与最新Core源码完整组合。

## 安全与环境边界

本轮没有启动计费模型请求，没有触碰共享观测平台9090/8765、恢复H2、真实交易/receipt或用户历史数据；没有提交或推送Git。七仓及两个Java仓有大量既存dirty状态，本报告只归因于本包列明的目标文件，不覆盖其他改动。

## 2026-10-16 Core回归安全补记

以上“没有启动计费模型请求”仅描述本报告原始DeepAgent定向/扩展测试与DEE-09未运行的阶段快照，现由本节更正：后续为刷新Core全量结果执行`mvn -o -pl core test`时，`TeamRailCompatibilityTest.teamAgentShouldExposeSessionAndEventListenerStateLikePython`触发真实ReAct/OpenAI请求路径，日志出现三次HTTP 502重试。请求是否到达外部provider无法从保留日志证明；没有观察到成功响应。发现后停止本轮自有Maven/Surefire进程，不再无隔离重跑。没有读取凭据值。此次全量运行缺Maven BUILD汇总，不签全量结果。

排除该测试后的安全目标组fresh结果：228项、8失败、0错误、4跳过；`DeepAgentSessionTest`通过。八个失败是Windows根路径/仓库发现、Bash/Python parity、timeout输出及no_proxy既有测试；之前全量曾有的`LogManagerTest` ClassCastException未在该目标组复现。详细日志在ignored `tmp/test/agent-core-core-risk-targeted-20261016.log`。Core完整回归以及真实hosted DeepAgent委派并发E2E仍未签；后者还需要能核验下游实际traceparent的受控远端endpoint。正式164/41/24和TC-REG-03不变。

下一步需提供可控本地OpenAI兼容端点，或安排受控测试provider，再从本地双并发测试推进原生E2E；Core模块全量需在隔离工作区重跑并持久记录退出码。正式逐案状态在这些证据完成前保持不变。

## 2026-10-16 模型调用隔离后的Core默认回归（历史快照，已由下节校正）

更正上述安全补记的“当前全量被中止”状态：触发默认ReAct的TeamRail兼容测试现已注入固定内存ModelClient，定向类6/6、BUILD SUCCESS、exit0。随后默认Core全模块`mvn -o -pl core test`完整结束，12938例、7失败、0错误、140跳过、Maven exit1；本轮未观察到HTTP 502/provider重试。失败是5个仓库外判据（本机`C:\.git`存在且Git根为`C:/`，故这些测试的无仓库祖先前提不成立）、Bash grep退出语义和no_proxy代理合同；超时输出失败本轮通过。Core全量门仍OPEN，真实hosted DeepAgent E2E仍需要可观测实际下游traceparent的受控loopback endpoint。Maven Surefire结果见`D:\GitHub\agent-core-java\core\target\surefire-reports`；正式164/41/24及TC-REG-03不变。

## 2026-10-16 Core默认fresh全量受控复测（覆盖上述历史快照）

默认fresh `mvn -o -pl core test`重新完整结束：12938例、0失败、0错误、140跳过、BUILD SUCCESS、Maven exit0；本次复跑未包含`system-test`。复测使用进程级`TEMP/TMP=D:\temp`、本机Git Bash加入`PATH`、`NO_PROXY`合同及清空代理变量；没有修改系统安全策略、Git配置或产品运行代码。五项路径/仓库边界失败通过将JUnit临时目录放在`C:\.git`祖先范围之外复测，不改变Git仓库根语义。另在`LogManagerTest`初始化fixture后显式登记`common`测试logger，解决全量组合静态状态被其他logger初始化影响而发生的类型强转错误；该变更仅在测试代码。结果与[Core回归补记](../../plans/jiuwen-resume-20261004/core-full-suite-safety-1016.md)、72 N.26.5及00索引一致。DEE-10默认单测回归门关闭；不同conversation的hosted egress loopback切片已通过，但same-sid、平台Trace/Replay及失败/取消清理仍BLOCKED，正式164/41/24、TC-REG-03保持不变。

## 2026-10-16 hosted loopback egress E2E补记

测试源码位于`D:\GitHub\agent-solution\common\example\agentcore-ext-deepagent-remote-a2a-demo\egress-e2e-test\src\test\java\com\openjiuwen\example\agentcoreext\deepagent\e2e\DeepAgentRemoteEgressHttpE2eTest.java`。在`D:\GitHub\agent-solution`运行：

```powershell
mvn -o -f common/example/agentcore-ext-deepagent-remote-a2a-demo/pom.xml -pl egress-e2e-test -am '-Dtest=DeepAgentRemoteEgressHttpE2eTest' '-Dsurefire.failIfNoSpecifiedTests=false' clean test
```

Fresh clean reactor结果1/1、0失败/0错误/0跳过、BUILD SUCCESS、exit0。用例启动真实hosted Agent A及B，并由Agent A向记录型loopback HTTP代理发起A2A调用；代理再将请求转给Agent B。两个不同conversation请求同轮进入本地确定性模型端点，双请求屏障证明model wire重叠。断言两条A2A请求各自到达、traceparent traceId与对应入站HTTP根一致且spanId新建非零、contextId与case一致、内部`openjiuwen.otel.request_id`不出现在远端请求正文；两个外层HTTP都成功返回。

该example reactor不包含Core、Runtime adapter或Ext源码模块；本次fresh clean只重建了Agent A/B与测试模块，依赖从本机Maven仓解析Core 0.1.16、Runtime adapter 0.1.3、Ext 0.1.2。跨机器复跑需先准备一致制品；版本不对齐时不能把该结果称为当前七仓最新源码的全链通过。

此结果只证明不同conversation下的真实hosted egress切片。DEE-09原案same-sid仍BLOCKED：同sid试跑只有一个请求进入模型wire，Core显式活动session集合拒绝第二loop。当前源码行为是fail-fast，不应推称排队/串行。需要用户对目标语义裁决后再扩大实现。loopback `/v1/traces`返回空protobuf，不保存Span；测试没连共享平台、恢复H2，也没有跑失败/取消、平台Trace/Replay或可靠事件对账。当前E2E依赖Core 0.1.16（Runtime adapter 0.1.3、Ext 0.1.2），与本机Core 0.1.17 checkout版本不一致；强制0.1.17发生MemoryProvider二进制不兼容，须先对齐版本再签最新源码组合。正式164/41/24与TC-REG-03保持不变。
