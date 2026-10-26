# prepareTask三轮实施与Ext覆盖链复核（1026）

现行接续：本报告C29-01..05、1026计划/补测§12。已读00后更新，不改94原判据；正式82/4/7/1保持。本次只读源码及独立JVM诊断，未改生产/安装制品/调用Agent/模型/HTTP/数据库，未启停任何服务。

## 1. 确认的新遗漏：父类修复被真实Ext入口覆盖（C29-01 / P1）

Runtime efc8a6b7给JiuwenCoreAgentHandler.prepareTask增加resolveBusinessResultCapture。Solution b3fee7130的真实根入口JiuwenCoreAgentExtHandler自己覆盖prepareTask（638行）：单例agentManager==null时直接Optional.empty；managed路径做acquire/cache/token后返回；所有分支均未调用父类prepareTask或capture解析。

因此“root jar内嵌父类有prepareTask”不证明虚方法分派会执行它。新父类测试只new JiuwenCoreAgentHandler，未覆盖Ext。新装配测试执行query后才断capture，也不能证明聚合前已经存在。

**独立实测**：用现有私仓/编译输出的同一class path，两个真实Handler绑定同一个受信factory，仅执行prepareTask，不调用Agent：BASE_CAPTURE_BOUND=true；EXT_CAPTURE_BOUND=false；javac exit0，Java探针exit1，失败断言为real Ext override bypasses capture preparation。Runtime efc8a6b7、Solution b3fee7130。精选result.json只记布尔、提交与退出，不包含凭据/classpath全文或业务数据。

该探针证明具体生命周期遗漏，未宣称M2-R1整案已修或所有原生缺源均由它引起。原生18210当时是否持同一实例、实际capture/Context/成员状态仍须下述整链精确对齐。

## 2. 三轮判断复核

| 轮 | 有效结果 | 应纠正 |
|---|---|---|
| 第一轮 | 提前准备capture在批次聚合前具有合理性；父类RED/GREEN有效 | 编排测试手工setBusinessResultCapture并直接调用Failures.apply，不能证prepareTask装配或真实根冻结；没有覆盖Ext override，不得签真实根修复 |
| 第二轮 | 新包复跑仍假完成是有效否证，确认不能签 | 否证父类补丁在原生路径有效，不等于提前capture方向错误；A2ADelegateRail源码就是产生中断，不能用排除法宣布同步无批次，更不能锁定往rail raw失败分支补受信操作 |
| 第三轮 | 新日志表明中断/协调器参与，撤回第二轮结论正确 | 日志汇总次数不能单独证明同一失败输入完整路径；新增Ext override遗漏已可先用确定性测试验证，不必再泛列两个猜测 |

### C29-02 / P1：目前扩展测试仍绕过了待验机制

efc8a6b7修改的A2AEnabledServeOrchestratorTest仍mock AgentHandler；first/second均手工setBusinessResultCapture，最后显式调用BusinessResultFailures.apply(COMPLETED)。它证明已有capture时的聚合与纯归约可用，不能证明实际prepareTask生成capture、恢复跨请求携带、生产RootInputInvocation执行该归约，或唯一Outbox事实。40/97不应冒充这些未执行边界。

### C29-03 / P1：不要把Rail的reject误解为业务拒办/执行失败

当前A2ADelegateRail.resolveInterrupt：非空resumeInput直接reject(resumeInput)，首次调用校验后interrupt(...agentName...)；没有报告第二轮声称的同步远程调用/自行组友好文案。恢复reject用于把已有远端结果交还工具链，不能从日志“rejected resumed invocation”推风控拒办、运行取消或丢失。

不在该rail按Map或REMOTE前缀新增失败来源；现有Runtime可信dispatch失败→Context→根仲裁仍是施工方向。若后续整链证明另一路inline桥，按真实首丢失边界处理，不预设唯一修点。

### C29-04 / P2：诊断要覆盖完整冻结链

一次记录同一system/producer/sid/turn/parentTask/batch/toolCall/dispatchOperation身份，附实际handler类型与prepare进入/退出、factory/capture/context存在性、capture.scope、成员state/category及verified/binding状态、aggregation后的projection/quarantine、Failures.candidate、根freeze/appendOnce回执。只保受控码/摘要和server身份，不增加完整请求、工具结果或reasoning日志。

capture非空是在实际聚合request上的条件，不是装配factory非空；若该request.capture非空，则apply.enabled的第一项必true，无须再猜enabled。若projection有效但candidate空，核真实部署required profile/工具名；若candidate有效但根COMPLETED，核真实RootInputInvocation冻结读取对象和时序。不要用友好文案推成员状态。

### C29-05 / P2：新根隔离不等于共享叶子故障隔离

18210根/18311网关及独立outbox可以保留为自有发布窗口，但同用18202 transfer，停叶会同时影响18200委托能力。现有服务启停已获授权，无需重问；如实记录共享依赖及停启时段，不能写“原窗口完全不受影响”。新进程/内嵌类存在不是完整角色源锁，实际内嵌ext及父类SHA仍应核。

## 3. 下一包可执行修法与判据

1. 先在真实ExtHandler测试写RED：无预置capture、只设受信factory，单例prepareTask返回前request.capture必须存在；现有本轮探针已证当前失败。再覆盖managed/hosted入口，保留原同sid busy拒绝、所有者token和completeTask资源释放。
2. 让Ext生命周期复用父类capture准备或同一幂等helper，不能另建factory/capture。singleton和managed均覆盖；安排在已接受请求且聚合前。若在acquire后准备且factory抛错，必须释放本次已获资源；不得用空/外来token释放别人的Agent。已有/恢复capture优先，恢复失败不得新建空capture。
恢复时序补测：coordinator.resume中的batchMapper.restore会把持久captureSnapshot放回请求；它位于prepareTask之后。不能只加super就假定恢复安全。必须实际测新外部确认prepare→批次快照回灌→内部Agent续跑，证明提前创建不会让“已有capture优先”遮掉应恢复的operation/confirmation/frozen状态。该风险尚未实测，不先定为新缺陷；若复现，在同一受信恢复边界解决，不并行造第二capture。

3. 通过生产Orchestrator调用真实ExtHandler（不在测试前set capture）验证query/stream两输入；保留原BankDemoAgentFactory/HarnessFactory与动态intent_match→a2a_delegate、原叶子确认轨。只替换模型输出/可控远端传输，根FAILED同码、当前turn单Outbox，前轮WAITING_USER保留；实际失败候选和freeze由生产边界消费，不以测试手动Failures.apply代替。
4. 在同一确定性包补恢复/既有capture、不带factory/profile关态、hosted busy及准备失败资源清理、重复/迟到结果。只先跑受影响定向与必要模块；最终生产变化完成后一次fresh/不可变新冻结/18210原UI复验与Tool Span/Trace/Replay。原生仍红则按C29-04数据继续，不再以排除法锁定新位置。
5. M4活动B迟到/公开Handler双turn、原pending取消继续；SCT05拒办缺源单挂。EVT06/SCT04、SCT06、SCT08各按原判据，不因父类或Ext测试绿预签。

## 4. 短下发提示词

按1026计划§12先修真实ExtHandler.prepareTask覆盖遗漏：父类已准备capture，但Ext单例/managed分支都绕过父类，本轮独立JVM已证base=true/ext=false。先Ext真实入口RED，再复用幂等准备，保同sid/token/失败释放和恢复不造空capture。通过生产query/stream两输入和真实DeepAgent工厂/原rail验证聚合→候选→根冻结→单Outbox，不手工set capture/调用归约冒覆盖。定向绿后一次必要fresh/新冻结/18210原UI与Tool Span/Replay验收；不往A2ADelegateRail按Map补受信失败，82/4/7/1逐案原判据签。
