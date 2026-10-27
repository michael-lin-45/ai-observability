# Jiuwen Java高码：十九轮实施复审与纠偏

日期：2026-10-27。审查源码：W a4cdac8、Runtime b11bd7d2、Solution c4ecbd95a、Core ac367478。范围：复核本批十九轮记录、当前源码、候选文件与运行进程、原生日志，并执行隔离诊断。未改生产代码、未启停服务、未写共享业务库。本件是79剩余九案详设的复审子件，不扩大正式94分母。

## 1. 结论与当前进度

推进缓慢的主要原因是实验与发布控制失效、把推断当根因，以及缺少补丁对应的确定性回归。跨模块和异步结算确实复杂，但现有机制已经提供大部分需要的能力，不应继续以增加旁路补丁解决未经证明的缺口。

正式用例本次重新计数：**94 = 84 PASS / 3 FAIL / 6 NOT_RUN / 1 SKIP**。原16项已闭7项、余9项；P1回执问题是新增缺陷，不在94中另占一行。除SCT-04外还有8个正式案，不是7个。SCT-05、SCT-06保持FAIL，不能因本批没运行改成NOT_RUN。已签EVT-06、SCT-08及五图不重做、不撤账；新观察单独登记，不用本批测试数代正式签收。

| 对象 | 当前判断 | 仍需完成 |
|---|---|---|
| P1结算回执 | OPEN；原生有真实append链路故障，既有补丁未证明必要或充分 | 不可变进程基线、真实协调器故障恢复与回执CAS测试 |
| SCT-04 | FAIL；原生Tool Span OK现象有效，但“没有ordinal/Evidence”的解释错误 | 真实应用实例策略接线、原生精确Tool ERROR、Trace与Replay |
| SCT-06 | FAIL | 原确认/活动checkpoint跨进程恢复，不重跑已提交副作用 |
| SCT-05 | FAIL，G-R01局部来源门 | 真实拒办/分类来源，不能用取消或REMOTE错误替代 |
| CAR-11、EVT-10、EVT-12、SCT-03、SCT-14、FE-11 | NOT_RUN，保留已有局部基线 | 按各原判据完成升级、唯一owner、指标目录、可信卡片、双栈 |
| F终局 | 未关闭 | 来源锁、适用外部门、整包审核、启停验证与回退 |

## 2. 本次证据与可复跑范围

精选证据：[audit-summary.json](../../tests/observability/evidence/jiuwen-19round-review-1027/audit-summary.json)。诊断脚本：[jiuwen_n9_review_probes.py](../../../test/observability/jiuwen_n9_review_probes.py)。原始输出在`tmp/test/jiuwen-19round-review-1027/`，不入库。脚本读取既有测试XML的依赖路径，在新目录编译探针；不替代clean模块回归。`--expect-ext-policy false`表示重现装配差异，退出0不是该功能通过；修复后应改为true做RED→GREEN。

本次四组隔离探针均退出0：最小真实自动配置上下文、原A2A轨query/stream、真实本地SQLite边界四种故障/投递情形（故障探针以当前请求快照在同一JVM恢复，未持久化TaskStore）、实际fat jar冷JVM SQLite取序号。另取不含c4补丁的旧Ext运行原轨query/stream，均保留ordinal、Evidence、当前Tool Span身份、HTTP父链及ERROR。没有运行本批整包fresh，也未以这些结果关闭任何正式案。

## 3. 需要立即纠正的发现

### RV31-01：运行中的六包被覆盖，不能声称“同一制品”的竞争复现（P1）

六个Java进程启动时间为本地03:47:34至03:48:35；对应运行路径中的六个jar最后写入时间为03:53:12至03:53:14。根进程PID7096；诊断提交b11bd7d2在03:51:37，晚于根进程启动。各PID、文件SHA和时间已入精选证据。

磁盘新jar的SHA不能证明运行中的JVM已加载新类。类行号变化也不能证明整套产物一致。已有类可保留旧字节，尚未加载的嵌套依赖则可能遇到文件变动。因此`ACK_UNCLAIMED=0`不能证明新增调用或整个committed回调未执行；更不能据此判1702为死代码。这里尚未dump运行类，不声称覆盖已解释所有失败。

后续必须创建新release目录，禁止原地覆盖或重写清单。冷启后锁定PID、启动命令、源码、完整文件及嵌套依赖SHA、数据源；启动后文件发生变化则整个取证窗口作废。旧窗口只能作为现象证据。

### RV31-02：漏查了真实本地append故障，不能只盯ACK分支（P1）

原根日志`consumer-native-1027/intent.log`第2908–2927行：

```text
NoClassDefFoundError: org/sqlite/core/SafeStmtPtr$SafePtrLongFunction
JDBC3ResultSet.getLong
SessionEventOutbox.nextSequence → appendOnce
InputTurnBoundaryFactory$Boundary.retrySettlement → finishDurably
RootInputInvocation.settle → Orchestrator.streamQuery
Caused by: ClassNotFoundException
```

这条链会在真实本地append处中断，发生在committed之前。它是Error，不是“finishDurably返回null”的证据；当前RootInputInvocation的RuntimeException捕获也不能据此当成已处理。不可未经取证改成吞Throwable或伪造回执。

当前磁盘六包的SQLite依赖SHA一致、ZIP校验通过且目标类存在；实际根fat jar用冷JVM启动后，目标类加载和内存表getLong均通过。因此不是简单“当前包缺类”，也不能由现有数据断言SQLite锁竞争。先以不可变冷启动验证类加载，再用该故障签名做确定性恢复测试。

### RV31-03：最新“消除有冻结、无回执”方案破坏两阶段结算（P0设计风险）

禁止按第十八/十九轮建议，在frozen时发回执，或将frozen改成不持久化原冻结内容。“有PREPARED、无回执”本来就是必须能够恢复的崩溃窗口。

正确顺序固定为：持久原turn与不可变冻结内容 → 本地Outbox appendOnce真正提交 → 取得eventId/sequence → 按event/digest/执行身份CAS确认 → 允许COMPLETED及精确清理。不能将远端202/401当成本地durable回执，也不能把SQLite和TaskStore描述成天然同一事务。

当前源码已有缺回执恢复入口：协调器recoverResumeContinuation在无continuation但有冻结快照时，可恢复边界并retrySettlement，再acknowledgeUnclaimedSettlement。必须测试这个路径实际可达且不再执行Agent。append前失败保留PREPARED；append后ACK丢失用同一eventId及同一冻结内容重试，返回同一sequence，只留一条本地事件。不得删除pending守卫、放宽digest或claim。

### RV31-04：续接结果已有ordinal和保留证据，Core新采集方案依据不成立（P1）

Core AbilityManager的单工具和流式railed执行在before前发布本attempt序号；`_skip_tool`结果分支同样调用`ToolResultEvidenceCollector.captureResolvedToolResult`。拒绝/续接结果不等于“无ordinal、无Evidence”。成功不写失败证据是既有规则。

实际原Ext+A2A轨query/stream探针，在移除c4所在新Ext、改用旧不可变Ext后仍通过原有精确身份、证据及ERROR断言。这里证明机制存在，不冒充真实银行应用配置已验证。不要在BaseInterruptRail另取号或重复采集，避免再次破坏P5一次身份。

### RV31-05：c4ecbd95a在常规回调顺序中无效，且绕开策略设计（P1）

新helper在A2ADelegateRail.resolveInterrupt的before阶段取`_otel_tool_span`。BaseInterruptRail优先级90，OtelRail及SessionFiltered包装为0，before按高到低执行；当前Tool槽要到OtelRail.beforeToolCall才创建。隔离探针在更早的91钩子验证此时槽不存在。该helper通常无对象可改，编译成功不等于覆盖目标缺陷。

即使未来改变顺序让它拿到槽，它仍直接读raw Map并写私有Span状态，没有受信实例profile与宿主AND门、当前ordinal保留证据匹配。不能因构建成本低就说与Core证据方案语义等价。应做补丁保留/撤回对照后，独立撤回无必要补丁；不是先把它上线试到绿。

### RV31-06：自建Ext实例的策略接线确有可复现差异（P1，修点待真实应用回归确认）

生产OtelAgentHandlerDecorationAutoConfiguration只装饰精确JiuwenCoreAgentHandler类；自建JiuwenCoreAgentExtHandler被跳过。Ext普通实例profile默认LEGACY关闭；hosted有另一条设置路径。银行IntentAgentApplication自建Ext，静态未见普通实例profile setter。

同一最小真实自动配置上下文、相同开启属性下：普通Handler策略true，自建Ext策略false。将诊断预期改成“Ext应开启”后明确断言失败（exit 1），是装配RED而非编译失败。最终business terminal还要实例profile与宿主总门AND。这个差异可以解释“有失败证据但Tool仍OK”的一类情况，但本次没有读取运行根实例有效profile，不能宣称它是现场唯一根因。

此前本助手首包原轨测试手工调用setObservationProfile(true)，绕过生产接线，未覆盖这一差异；这也是本轮遗漏，必须补真实应用组合根测试。优先由部署组合根注入受信typed ObservationProfile，覆盖默认关/开/关、显式策略、普通与hosted优先级；若改通用自动配置，先证明不覆盖应用显式设置。不从请求metadata开启。

### RV31-07：1702补丁没有目标RED，零日志不能判必要或充分（P1验证缺口）

Runtime自b6d37145到当前b11bd7d2只新增主代码与诊断，没有新增对应测试。ack重复调用本身受claim/receipt/CAS约束，但“不会破坏fencing”不等于“解决真实路径”。本轮不直接撤补丁，也不维持“P1已关闭”：用真实协调器与真实边界的故障矩阵做有/无补丁对照，无独立必要性则单独回退。

3个不同真实模型会话中1个失败，只证明该窗口出现混合结果；没有相同路径、可控调度及运行字节锁，不能证明竞争。5/5只能作为冒烟，不能代替fault injection或双coordinator barrier。

### RV31-08：最初两条补投500仍未闭环（P1待定性）

换新H2或新sid能继续取证，不会关闭原两条事件500。保留原eventId、规范化内容摘要与库身份，取堆栈/约束及原Inbox/Fact；用同一内容重投证明幂等，异内容走受控409，非法合同受控4xx，失败零新增。不要清库、重置账号或将所有500预设为二选一；还可能是其他持久层错误。

### RV31-09：进度、源锁和环境判定混在一起（P2）

legacy harness提交不能替代W实际A1或backend来源；磁盘manifest不能锁JVM；UI局部文件hash不能代表dirty整树。端口OPEN只证监听，不能证本地Outbox、登记、token、collector接收及Replay就绪。本次只读探测8765未监听，历史“全窗口可用”不是当前承诺。

工具目录G-M01与拒办G-R01仍是局部门。P1/SCT04不应阻止M3其余负控、可信卡片/双栈夹具、CAR私有stage扫描；也不能把旧基线反复计作本轮新增交付。

## 4. 十九轮逐批核定

| 轮 | 可保留成果 | 必须纠正或未闭部分 |
|---|---|---|
| 1 | clean纠正旧thin jar、行为与平台缺口分开 | 500原事件未闭；不能仅凭磁盘类hash锁运行PID |
| 2 | token/producer/collector问题具体化 | 本地durable与远端投递混淆，P1初判作废 |
| 3 | SENT反证远端失败归因 | 尚未证明无continuation是全部触发条件 |
| 4 | 未放宽digest是正确的 | 未生成目标RED；不能继续只靠阅读猜静默出口 |
| 5 | 列出受控诊断分支有用 | 日志计划没有落地执行，不算新根因证据 |
| 6 | 产物嵌入核对可保留 | 无RED先补调用，未验先要求提交不符合必要回归顺序 |
| 7 | 某会话双腿继续通过有效 | 一次通过不足以关闭P1；构建/manifest临时改写不应成为发布流程 |
| 8 | dispatch ERROR与Tool OK是有效缺陷现象 | 尚未证明缺ordinal/Evidence，不应直接指定Core补采 |
| 9 | Tool父链、trace范围明确 | 把判错条件不满足推成“没有证据”属于越推 |
| 10 | 方法落点说明便于复核 | “无需再读代码”不成立；既有skip采集没有核全 |
| 11 | c4只有compile记录，诚实标未验 | 为少重建改选方案，跳过设计/RED；回调时机与策略门漏查 |
| 12 | 第二轮异常保留而未强签 | 新结果要求重新打开P1，不能继续当已关闭；需完整堆栈 |
| 13 | 承认补丁不充分正确 | 行号变化不证明所有loaded类一致；混合结果不等于竞争 |
| 14 | 没把未完成写完成正确 | 其余正式8案不是7；SCT05/06不可降成NOT_RUN |
| 15 | 受控ACK诊断可保留 | compile无目标回归；未锁进程字节之前诊断输出不可信 |
| 16 | 两轮通过只是样本，未翻账正确 | ACK无输出不能推出matched=true或completeResume已写回执 |
| 17 | 保留失败样本正确 | 无ACK不能推出committed未执行或1702死代码；忽略类加载失败 |
| 18 | 未强签正确 | 假回执/删冻结方案禁止实施；5/5不证明恢复安全 |
| 19 | 无新增独立样本 | 重复第18轮结论，不能算新诊断进展；同样的危险方案作废 |

## 5. 后续执行顺序与停止猜测的门

1. **先修实验基础，不重写结算协议。** 封存旧日志/manifest；新目录create-only，冷JVM用实际fat jar验证SQLite类与取号。禁止覆盖运行包。启动失败或文件变化即停止该窗口取证。不要为了打印两行日志反复整链构建。
2. **一次性补确定性目标回归。** 真实银行应用组合根与自动配置，不手设profile；原A2A query/stream断ordinal/Evidence/有效profile/同一Tool Span。真实协调器与本地Outbox断PREPARED、append、receipt、CAS、恢复；可控barrier替代模型随机等待。新增R31用例见配套测试件。
3. **只改实证失败点。** 配置接线RED成立后补部署策略；1702/c4各做A/B对照，无必要单独回退。若不可变新进程仍出现LinkageError，先查完整类路径/嵌套依赖来源，不以吞异常或弱化guard掩盖。若local append成功而receipt CAS丢失，修同一冻结恢复及身份校验，不伪造回执。
4. **一次相关fresh、一次新冻结。** Core无变更不重造Core机制；R/S/A1按实际影响做新输出目录构建、skip单列。六包从同一私库基线构建，生成器直接输出契约化清单，禁止手改schema或覆盖旧release。锁实际backend/UI/gateway/launcher、库身份，不输出凭据。
5. **集中原生判定SCT04。** 普通/确认停叶、query/stream、新成功对照；每输入一次结算、前waiting保留；精确当前结果应用Tool Span为ERROR、唯一spanId/父链/trace正确，dispatch保持ERROR，成功/其余span未被污染；原Trace与Replay一致。只齐原判据才翻SCT04。
6. **独立包继续。** SCT06真实活动恢复；M3源owner与五轮计数；M5可信卡片/双栈；CAR整目录升级回退。500事件回放独立闭环。G-R01/G-M01挂局部来源门，最后F整包签收。

## 6. 可直接下发的短指令

> 按十九轮复审及79详设补记执行。先封存被运行中覆盖的1027窗口，创建不可变新release，核真实fat jar SQLite取号。用实际银行Ext自动配置、不手设profile，补query/stream原A2A证据与策略测试；补真实协调器PREPARED→本地appendOnce→receipt CAS→恢复故障矩阵。禁止在frozen发回执、删除冻结内容或放宽digest/claim。按RED只修一个证实边界，分别对照并撤回无必要的1702/c4补丁，再做一次相关fresh/六包新冻结与原UI Tool ERROR/Trace/Replay验收。原两条500同事件补投独立关闭；其余八案及F按计划继续，94不凭测试数翻账。

## 7. 本批检查与复跑入口

四组隔离诊断退出0，开启策略正向预期退出1并命中Ext=false；当前/旧Ext原轨query与stream对照均通过。表格列数体检0真缺陷，新增文件敏感扫描0命中，diff空白检查通过；正式94重新计数，65项N9与13项R31均无重复ID。这些检查不代替生产修复后的clean回归。对全部修改文档追加扫描另有4处既有命中（旧字段说明、鉴权示例与环境变量示例），逐行与HEAD比对均为本批前文本，未打印值；不将整套历史文档宣称为扫描零命中。

在本工作树复跑（须有相应A1既有测试XML和当前Ext编译输出；换输出目录，路径不含凭据）：

```powershell
C:/Python312/python.exe test/observability/jiuwen_n9_review_probes.py --classpath-xml demo/mobile-bank-jiuwen-java/adapter/business-result/target/surefire-reports/TEST-com.bankdemo.jiuwen.result.BankRootAssemblyForensicsTest.xml --ext-root D:/GitHub/closures/bank-result-consumer-1019/solution/common/agent-runtime-ext-java/agent-service-adapters/agent-service-adapters-agentcore-ext --fat-jar D:/GitHub/mobile-ai-bank-demo/tmp/test/jiuwen-workflow-repair-20261025/consumer-profile-freeze-1027/sut-artifacts/bank-intent-agent-runtime-0.1.2.jar --output tmp/test/jiuwen-19round-review-1027/new-run --expect-ext-policy false
```

修复策略装配后使用`--expect-ext-policy true`；上述false只复现问题，不表示准出。脚本只创建新测试目录与私有SQLite库，不接模型、不操作存活进程或共享库。真实协调器跨JVM持久恢复未被本脚本证明。
