# Jiuwen 包C基线与实施缺口审核（2026-10-23）

## 1. 结论与审核范围

本轮75/19/4三批日志均有0 failure/error、0 skipped及BUILD SUCCESS，旧功能回归有效；没有新增生产代码、没有正式原生整案PASS的报告边界正确。但**用例归属、去重计数及阻塞解释存在错误**，目前只能称“若干共享组件基线核验”，不能称包C开发完成或只剩环境窗口。

本审核读取主仓00、正式94用例、原1020总控和连续收口补充合同，并核对消费闭包platform的实际测试源码、日志，以及原手机UI中现有测试和可复跑脚本。本轮不重跑Maven/模型、不改生产代码、不启停服务。

## 2. 必须纠正的证据归属与数字

### C-R01：CAR-11误用了指标目录测试

正式CAR-11要求在独立验证目标整目录更换Jiuwen业务载体上游快照，验证adapter无逐文件手工合并，并重跑阶段①场景、逐项diff链路形状。`MetricCatalogContentDiffTest`的源码明确是设计75的YAML与DB ACTIVE指标目录差异；ReleaseGate/Semantics也是指标治理测试；LegacyMetricDualRun则是平台旧/新解析器差分。它们不能证明业务载体升级的任何已列子门。

所以CAR-11正式仍NOT_RUN，不能把这19条记为其PARTIAL依据。回归结果保留到指标目录/兼容性证据，不作废也不借名签载体能力。只有实际源锁选择、完整快照生成/扫描、manifest、adapter编译兼容和回滚/差分准备等证据，才可登记为CAR-11相应准备子项。

### C-R02：98为执行次数，不是98个不同测试

`LegacyMetricDualRunAcceptanceTest`的5条同时出现在`c-shared-baseline.log`和`c-catalog-baseline.log`。按本轮同一测试类及日志执行数合并，75+19+4中重复5条，去重为93条；其中一部分并非包C专项合同测试。不得累计成98个独立能力点，也不能累加为正式94的通过数。

### C-R03：EVT-10/12的基线不等同源owner验证

- TraceGraphSpanProjection/SpanCandidateProjection证明平台已有span读/投影逻辑，不证明demo adapter在五轮真实调用里新增LLM/Tool span为0。要检验的是**产出者**及执行oracle，不是查询页能画树。
- LegacyMetricDualRunAcceptanceTest比较历史parser与当前parser，在同一catalog/store对人工给定OTLP样本的解析结果；其源码注释和oldPath/newPath已明确。它不是Jiuwen tracerotel与我方原生Meter两路**源产出**的对账。
- EVT-12“双owner”是要排除的冲突，不是实现目标。允许双路采集对照，只有已裁决一路进入metric_fact；另一条显式诊断排除。若源根本没有某一路Meter，准确证明缺源，不造第二路；单位、temporality、samples/sum/buckets逐项验，不用Span推counter。

### C-R04：SCT-03和漏斗的旧测试不代表源链已齐

ToolStatsServiceTest注释及实现为mock MetricsAggRepository后派生统计，SpanDurationNormalizerTest为已有时长归一；它们不证明真实工具边界已产生计数/耗时、落治理事实并被页面消费。原SCT-03完整行还依赖包B的业务回执/码来源，不能用4条统计测试关闭。

ConversionFunnelServiceTest只有emptyWindow用例，断言旧接口无session时count=0/rate=0。BusinessEventFunnelQuery另有NO_DATA等有效旧查询用例，但两者都不能单独证明新卡片缺步、可信展示/点击和原页面的缺源语义正确。空窗口真实零与来源缺失必须区分，不要为了新用例直接把合法零一律改null。

## 3. 六案不需要同一套全服务同时运行

正式判据和原总控已拆两次业务窗口；只有FE-11需要同数据的两栈对比，其他案例按本轮必要入口/叶子运行即可。CAR-11需要基线与候选顺序比较，不要求同时跑两份完整Jiuwen；EVT-10需五轮，不能外推所有其他案也需五轮或持续模型配额；SCT-08已有真实reasoning钩子历史证据，缺可靠投影不能统称LLM不可得。

本次只读抽查：8080、9090、8765、18310及18200–18204未见监听，可用物理内存约3.2GiB。它说明有关栈未运行、资源需做预算，**不证明必要服务不能启动，也不证明全六包并发一定可用**。本审核没有试启动或探模型额度，不替实施者保证环境就绪。实施方若报告阻塞，应给出owned配方/制品缺项、实际预检结果和具体资源/端口/模型原因；不能只写“没有窗口”后停止本地开发。若内存不足，按已审模式分阶段起必要服务，不清共享库或停无关进程。

## 4. 当前可独立实施的工作

| 工作流 | 已有基础及应复用处 | 本地交付及后续原生门 |
|---|---|---|
| M：Meter及工具统计 | 已有OTLP解析/事实查询和`e2e-jiuwen-native-metric-dual-run.spec.mjs`等；后者部分源身份固定为native-jiuwen，不能不改场景就充当Java银行证据 | 依79补充合同M包核实际源owner及等价实现；缺则补NativeExecutionMeter和源装配、映射/桶/重复回调/采样0/异常/无样本确定性测试；原生再验同一次逻辑调用两路及唯一入库，SCT-03指标子门同采证 |
| P：THINK/正文及TTFT | 原网关真实reasoning事件和原Replay组件；原手机UI已有clientTurnTiming等测试 | 真实源事件→有界安全摘要/offset→原唯一冻结→Fact→API→Replay，receiver与UI均补；缺源/跨turn迟到/重启/首正文时间/总时长负控，不能只加纯后端用例或从话术造THINK |
| I：可信交互与漏斗 | 手机UI已有track/cardTracking/businessFlowTracking测试及公共摄入/查询 | 先验证实际server产卡绑定及幂等的等价实现；缺则补签发/验证/归属/过期与伪造控制，再接实际展示/点击及UI缺步可得性；不只在浏览器加裸track，不把点击当业务成功 |
| CAR-11：上游升级 | 已有snapshot-jiuwen-java-carrier.ps1、upstream_remote_drift.py、artifacts及preflight脚本 | 复用并补显式已提交源锁、凭据扫描、完整导出、case_snapshot与release_base隔离、manifest/adapter编译/恢复和链路diff；默认rev不可替代源锁。原生顺序跑基线/候选，而非先写一套新的破坏性覆盖/回滚脚本 |
| FE-11：同数据卡片差分 | 手机UI已有accounts/productMeta字典，productMeta.test.ts及chat/card相关测试；原双代理浏览器脚本在位 | 输出同场景/账户/产品数据hash与逐字段期望，核两栈各自实际响应/卡片路径；组件测试及差分脚本先绿，最终再起8080和Jiuwen各自必要服务，以真实DOM验收 |
| EVT-10：Span owner | 既有生产handler/exporter与原五轮采样/对账脚本 | 先确定adapter/tracerotel边界、两路span生产计数与重复注册负控，程序化真Agent+桩模型验证；最终原生五轮增量oracle签案。不把平台span查询测试或空span集合代来源验证 |

上述文件名以既有代码及原合同为定位入口；不能单凭拟新增类名不存在就断言等价能力全无。实施时先给出实际类/方法与逐项用例映射，已有实现直接复用，缺实现再RED→GREEN；不重造全套平台。

## 5. 依赖、施工与原生签收分开

- P/I真实可靠turn绑定、P的冻结落可靠事实依赖A-T12/B的接口或准入；现在可先写模块实现和受控接口测试，完成后保持功能关闭，不提前打开新外发。若具体生产Task顺序仍受用户批准门约束，先补RED/设计并优先T12，不擅改门。
- M的源Meter/正确映射、CAR-11离线快照与编译兼容、FE-11同数据/组件差分和EVT-10源span负控，不应因T12或未运行的原生窗口一律停工。
- 合同测试可以使用明确标识的源事件/OTLP/卡片输入，不冒充真模/原生UI/真实receipt；它们的作用是推动实现，不是替代正式验收。拒绝伪造PASS不等于拒绝开发确定性测试。
- 复用既有干净检出/私有仓及owned库；原手机UI若有他人WIP，先核实际提交/隔离输入，不覆盖。脚本与测试复跑输入进scripts/test，当次结果进tmp/test。

## 6. 下发指令与准出

```text
按《Jiuwen-包C基线与实施缺口审核-1023》继续包C，不再只跑旧基线。先纠正CAR-11误用指标目录测试、98次执行含5次重复的统计，以及LegacyDualRun不是Jiuwen源双路Meter的归属。
按已审M/P/I合同合批完成仍缺的源Meter/映射、安全THINK持久回放、服务端绑定卡片交互及漏斗；已有实现先映射证据再复用，不止补几个测试。同步准备CAR-11真实上游快照/编译/链路diff与FE-11同数据组件/响应差分，复用现有脚本和UI测试，不重造。
每项交付实现提交、有效RED/GREEN、源到查询/DOM的定向证据及原生脚本。依赖T12的部分按已审顺序衔接，功能保持关闭；不依赖它的连续完成。原生阶段自行预检并按owned保库配方分批启动必要服务，只有FE-11需要双栈；报出具体阻塞，不统称无窗口。不开空集合放行，不改94判据；源码稳定再一次冻结并集中原生签收，重大合同/安全选择才问。
```

包C下一交付不再以“75/19/4既有测试绿”为结果，应包括：实际能力与文件/方法清单、差距的生产实现与提交、各案的本地子门证据、可执行的原生输入/断言/对账脚本、明确依赖和下一次必要服务窗口。正式六案及SCT-03整行仍按原判据签，当前未因本审核新增PASS。

## 7. 本轮核验

- 实核三个日志的测试范围及成功摘要；本次未重跑，不声称新测试通过。
- 未启动服务/模型/数据库、未修改四棵生产源码或原手机UI；只更新审核记录与接续提示词。
- 正式94另用既有计数器复算，结果和表格体检见本轮工具输出。
