# Jiuwen Java 高码 · 十三轮接续实施复审（1026）

本报告审核的是“十二轮复审后”新增的十三轮接续记录，区别于前一份《十二轮实施复审》。现行施工接力计划§10、补测§10和本报告优先于过程记录里的重复推断；不撤销已证的原生正样本，不改94原判据。正式命令复算：82 PASS / 4 FAIL / 7 NOT_RUN / 1 SKIP；原16未决关闭5图案，余11。

## 1. 本轮核实范围与结论

核实际四树、提交差异、原确认轨、当前coordinator测试、orchestrator调用链及M4测试；重跑gateway契约、一个coordinator诊断测试及7个capture测试。未改生产代码、未install、未重建六SUT、未启停服务、未调用模型、未改共享数据库。本轮运行只作诊断/定向证据，不是最终fresh或正式整案验收。此前原生证据按前报告保留，本次未重放。

**结论：gateway修补有效；M4多了一条真实的组件负控；M2-R1尚未被当前RED复现。慢的主要原因已是测试入口/状态前置错误及重复猜测，不能归因于缺IDE、缺模型或不存在的审批门。**

## 2. 关键问题

### R27-01 / P1：当前RED停在许可前置，未到失败聚合

当前Runtime `26f4d427` 实跑 `confirmResumeTransportFailureSynthesizesRemoteFailureOp`：1 test / 1 failure / 0 errors，Maven实际exit 1。XML与源码逐行核对，失败在 **1108行 `claimCoreResume(resume, resolution.batchId()).isTrue()`**；`coordinator.resume`位于1114行，`projection.isAvailable`在1124行，均未到达。

第一次远端返回INPUT_REQUIRED，shadow由生产保存为WAITING_INPUT。`claimCoreResume`有意只接READY_TO_RESUME：应先把外部确认投递给待确认成员，成员结算后才申请根Agent续跑许可。当前测试把“用户回复叶子确认”与“远端结果齐备后根续跑”两阶段倒置。**不得放宽claim守卫、手工改shadow为READY、注入Member FAILED或伪造metadata来让测试通过。** 当前失败不证明transportFailure门未满足、merge失败、callback时序或member永远不到FAILED。

测试还有后续语义不一致：辅助`batch(...)`把工具名写为`tool-call-confirm`，profile/failureCandidate却只识别`a2a_delegate`。必须先使注册工具/dispatch身份与实际路径一致，否则后续即使成功也不能解释原生部署行为。

当前RED可保留为“夹具未完成/前置失败”历史，不可列作M2-R1故障复现。Runtime当前含提交的失败测试，不具备可发布准出。

### R27-02 / P1：metadata guard结论过度外推

真实 `A2AEnabledServeOrchestrator.tryResumePending` **直接调用** `batchCoordinator.resume`；同步的`syncResumePending`同样直接调用。guard针对已有`runtime.remoteToolResults`和batchId的内部根续跑请求，避免二次投递已完成远端结果；不能推导成“确认路径不走coordinator.resume”。

应区分：外部确认输入 → 恢复WAITING_INPUT成员并投递；远端完成/失败 → 结果映射和受信Context；内部根请求已带结果 → guard跳过再次投递 → 原Handler/rail消费结果 → 唯一结算。原生是否另有inline路径须用真实入口证据定位，不靠删metadata试错。

### R27-03 / P1：isResolved“独立缺陷已修”证据不足

当前resume先`batchMapper.restore`；该方法返回 **new RemoteInvocationBatch**。`isResolved`是未持久化的实例boolean，默认false；新实例也带新completion future。因此“首次batch的true直接带到恢复batch”与当前源码不符。`23c52883`确实加入无条件reset，但尚无独立前后对照测试证明生产需要重新注册同一已结算对象。

若确有同对象复用路径，必须同时证明completion生命周期、迟到callback与新轮隔离；单独reset boolean可能重新放行旧回调，不能凭静态注释宣布修好。下一步以独立RED决定保留/调整或单独撤去，不能连带改原生失败判据。`553ab387`是报告中的历史引用，当前HEAD并非该提交；当前可追溯变更是23c52883中的5行，禁止在记录中混用。

### R27-04 / P1：取消搜索仍漏原确认轨，不应新增词表审批

`BankInterruptRails`在bank-demo-common中明确有NEGATIVE集合，包含“取消”；`ConfirmationRail.resolveInterrupt`对否定输入返回精确`status=CANCELLED`。intent-suite没词表不等于银行确认链没词表。根LLM本轮未调用工具仅说明本轮没有送达原pending确认，尚未证明原因是prompt。

继续沿同sid、pendingId、remoteTaskId、toolCallId、服务端operation/attempt、capture快照逐边界查原输入是否送到叶子/原rail，以及REJECTED post-state是否进入capture。保留原词表/BankTools/根取消协议；不新增根前关键字旁路，也不从回答文本推取消。结构化CANCELLED是既定SCT06/79要求，不是待用户再次裁决的增强。真实风控拒办仍为SCT05局部门。

### R27-05 / P2：M4新增负控有效，但只覆盖单capture

solution `0931b53c9`新增一条测试；本轮实际重跑7/7，exit0。测试只有一个capture，证明冻结后observe不再写，plain-body既有测试也有效。没有turn B、没有公开handler/真实observer间迟到路由，也只比较segment数量，不能声称完整双turn隔离/冻结对象深不可变已证。

补公开handler或真实边界观察器：同sid连续A/B，保留A观察器；A冻结后B活动，向A投迟到THINK/BODY，断A规范冻结字节与Outbox行不变，B不含迟到A数据；B真实THINK仍能正常入自己的事实。capture-on plain-body走同条公开链。只读复用既有原生THINK→Replay正样本，TTFT缺源不互抄。无需再等M2或盲跑模型；补齐后独立复核SCT08。

### R27-06 / P2：gateway主要修补可接受，UI交付未全冻结

`d7f18ca`修正failure/code类型、业务码与outcomeReason分离、done后抑制终态；本轮完整Python契约exit0，新增断言确在执行。属于有效修补，不重做。报告“UI类型同步已提交”不准确：原UI仓`src/types/chat.ts`仍为未提交改动，不能由worktree该提交替代。

gateway接收全部有界大写码，UI仅列有限REMOTE码，仍遗漏如REMOTE_PROTOCOL_ERROR或真实TOOL_CODE；畸形时wire输出businessResultCode=null，类型只可选非null。按现有批准的真实码字段统一wire/runtime/TS类型，选择安全省略无码字段或明确nullable；负控加入协议错误码/原工具码/无码/多终态，记录UI自己的提交或精确WIP补丁hash。正则只做形状校验，不赋予码任何业务授权/验真能力。

### R27-07 / P2：catch未被独立验证，“防御性无害”仍不成立

`77e78a86`新增catch在后续十三轮中没有新增独立故障测试。`acceptVerified`能按batch替换不代表存储失败时的冻结/清理/副作用安全。包标题写“补测试”而实际只有评估和重启gateway，不能签该项。复用现有store故障注入测异常发生点、根失败、shadow/已提交事实守恒；无需求或无法证明则单独撤去，不重写T12。

### R27-08 / P2：工作组织、源锁及服务证据

“叶子桩需INPUT_REQUIRED/动态失效”是可实现的测试工作，不是外部BLOCKED；“无IDE”不阻止调用计数器、assertion description、TaskStore快照、受限内存probe和可控future/barrier。不得mock/手改目标Member去证明生产会生成该Member。

先做轻量orchestrator两输入组件链，不必等HTTP叶子服务器改造；随后复用真实ExtHandler/原IntentRoutingRail/SDK补整链，再接既有HTTP纵切片。运行内部状态只保留身份/状态/存在性，不打印密钥、完整业务参数或reasoning。当前closure/runtime源已到26f4d427，但六包仍锁旧Runtime；编译测试不等于运行生效。启动端口可达也不等于新代码加载、profile正确或业务成功。

## 3. 逐轮审核

| 轮 | 可保留产出 | 需要纠正 |
|---|---|---|
| 1 | gateway类型/原因/终态加固 | UI类型实际未提交，原生加载另证 |
| 2 | 新测试尝试、launcher提交 | 非真实原确认链，无模型桩；当前RED前置即失败 |
| 3 | reset改动真实存在 | 尚未证明新batch会继承旧isResolved，不能称第一根因修好 |
| 4 | 无新的故障闭环 | 重复三候选不是运行时证据 |
| 5 | 测试历史可追溯 | amend后需锁真实HEAD；新XML定位具体行，不能复用旧行含义 |
| 6 | 识别M4可独立做合理 | 缺IDE不构成技术阻塞；未实施不应称BLOCKED |
| 7 | 单capture late-event负控7/7 | 不等于两turn公开链隔离；plain-body为既有组件测试 |
| 8 | 识别metadata guard存在 | guard被错误外推，tryResumePending仍直接调resume |
| 9 | 已识别HTTP夹具需改造 | 只有计划无RED，轻量orchestrator链可先做 |
| 10 | gateway重启记录保留 | 端口不能单独证明加载；catch没有独立故障测试 |
| 11 | 修测试输入有价值 | 本轮新跑停在claim，非projection；无需IDE才能取证 |
| 12 | 未预签原案是正确纪律 | 测试未完成是OPEN/IN_PROGRESS，不是外部依赖阻塞 |
| 13 | transfer重启是环境推进 | 原确认词表被漏搜；关键字/prompt二选一不成立；HEAD26f与a56报告冲突以实树为准 |

## 4. 当前进展与接续顺序

| 包 | 当前可签范围 | 剩余准出 |
|---|---|---|
| M1/M2 | 普通停机原生链、确认和等待事实有效 | 确认续接停机、真实结构取消/等待计时、活动恢复；EVT06/SCT04/SCT06仍FAIL |
| M3 | 五轮平台读侧有效子样本 | 源span/Meter唯一owner、指标目录、两路对账；SCT03/EVT10/12仍NOT_RUN |
| M4 | 源→Fact/API/Replay正样本、单capture7项有效 | 两turn公开链隔离/启用态plain-body与证据合并，SCT08仍NOT_RUN，可独立收口 |
| M5 | 既有可信binding基础保留 | 实际产卡/点击/授权漏斗、8080同数据DOM；SCT14/FE11未签 |
| M6 | 既有升级差分证据保留 | 整体源锁/应跑回归与回退矩阵；CAR11未签 |
| F | 五图既有正式PASS不重做 | 最终提交→必要fresh→完整新冻结→集中原生窗口→独立整包审核/手册 |

11个未决中4 FAIL为EVT06、SCT04、SCT05、SCT06；7 NOT_RUN为CAR11、EVT10、EVT12、SCT03、SCT08、SCT14、FE11。SCT05真实拒办/分类缺源仅阻塞自身；不能拿取消请求被拒代签。当前端口观察见精选audit.json，仅为监听快照；不继承报告旧PID，也不据此签正式案。

下一批准出是“正确复现并修复M2-R1与原pending取消，M4独立闭环”，不是又一轮猜第二条件。详细步骤与短提示词见1026计划§10；专项用例见补测§10。保持受信来源、唯一根结算、独立私仓、不改upstream/共享库；不为测试放宽安全门。

## 5. 本轮验证证据

- gateway完整契约：本轮exit0，仍显示旧‘17组’汇总文本，不据该标签猜实际断言数。
- coordinator当前测试：exit1；1/1失败，精确1108行claim前置。初次Maven命令未引号包裹带点属性而在生命周期解析失败，已保留coordinator-current.log；修正命令后coordinator-current2.log才是本次测试证据。
- M4 capture：本轮7/7，exit0，m4-current.log。未install任何制品。
- 正式94计数器：exit0，82/4/7/1。
- 精选：docs/tests/observability/evidence/jiuwen-followup-review-1026/audit.json。原始日志在自有review-followup-1026目录，不提交凭据/XML完整properties或业务原文。

文档验收：table_pipe_audit实际exit0、真缺陷0；git diff --check通过。6件秘密扫描exit0、未豁免0，沿用精确文件的一条历史R-64指标公式误报豁免，未修改扫描器或扩大规则豁免。主仓00中其他AI洞察主题增量独立保留，仅增加本主题补记，不覆盖其现行权威。
