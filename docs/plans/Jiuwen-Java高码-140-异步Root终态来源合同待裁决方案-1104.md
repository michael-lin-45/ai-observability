# 140 异步 Root 终态来源合同待裁决方案

> **现行裁决：主人已选A并授权继续施工；140-A已限定通过源码/组件及当前银行合同。** “待裁决/获选前”条款仅为原方案历史；现行接口、两条硬约束与测试进度以《140-A延迟最终来源结算实施设计与步骤-1104》为准。B未选，不新增独立Root生命周期协议。
历史状态（c7288ed4，现由已批准140-A实施及限定报告取代）：**当时根因与旧合同已核，尚未改生产。** 本文沿79/119/P161附属，不改正式案分母。139的限定候选/SDK/来源接纳结论保留，不能扩大为平台异步终态完成。

## 1. 已证明的边界

139b同一全新输入context `821638e8-bf46-407d-87a6-7c5a9cf91182`，用户输入message `0a175b5f-7722-47b4-9a14-0b9023729ee1`。初次SDK流以INPUT_REQUIRED结束，随后Root/Leaf Task都COMPLETED，Work DELIVERED、ACK已证；公开GetTask完整BODY与归档相等。这不是平台已有完成事实的证据。

源SQLite只有一条schema1.1、TURN_WAITING_USER/WAITING_USER，SENT、attempt1、无last_error。producer为mobile-bank-jiuwen-java-e2e，turn `2d30389c-13a8-4ef1-878c-391d1a2eba25`，event `c6877df94bdb360f4fbe2db0e11fbd9a536f1b8825430eefd9a2097c4aef6cd7`。来源output_summary精确对应Runtime固定技术等待说明，不是根据自由文本猜状态。H2事实同身份同事件；sessions与session_turns均waiting_user、turn_count=1。140只读核验源库/平台库SHA前后相同。

实际加载的R/S类及源锁相符：R cf789aec、S13030d858、Core ac367478均未变；139b manifest仍36caa3176e5d4c6d324812644d46b6055ac35399aee3041740a01ba82f53e314。没有新的native输入、重投、候选、服务启动或资金动作。

## 2. 根因与不能采用的补法

1. R `A2ARemoteAgentClient.completeTaskOutcome`在callback模式收到尚未最终完成的远端结果时，构造INPUT_REQUIRED和技术等待结果返回。它使上层请求可退出，但不能证明真实需要用户答复。
2. R `RootInputInvocation`按外层已接受仲裁结算；S `InputTurnBoundaryFactory.freeze`把WAITING_INPUT映成TURN_WAITING_USER，首次冻结后保留同一envelope。
3. P161 §4/§5明确每个输入一次可靠结算；eventId按producer/session/turn的UTF-8长度前缀计算，与event_type/status无关；晚到相反结算是冲突，不能覆盖旧事件。S `SessionEventOutbox.appendOnce`也显式拒绝同身份矛盾内容。
4. 当前S已执行测试 `RootSettlementOutboxRestartTest.waitingInputKeepsItsFrozenEventWhileANewExternalInputGetsANewTurn`明确要求：内部callback后仍只有原等待事件、完成事件为0；新外部输入才有新turn和完成事件。138同源S Full914中该类8项零F/E/SKIP，原XML已核，并非140重新执行。
5. 平台精确支持既有版本/事件词表，不能从SDK查询、日志文案或晚到时间反写事实。由此不是再等一次worker或重发HTTP即可修复的投递遗漏；现行输入轮不覆盖跨请求的异步Root生命周期。

因此不采用：改139旧事件、伪造第二个用户turn、同eventId改成COMPLETED、仅在平台查询时读Task后补算、把任意INPUT_REQUIRED都改成完成、按技术说明文字决定延迟。更不能把SDK完成推为资金已成功。

P161原文“只有明确需要用户回答才是WAITING_USER”与当前技术等待包装之间存在语义缺口；既有callback回归又要求冻结事件不变。直接翻转旧测试或补发同轮完成会改变原合同，不能作为普通两行修复施工。

## 3. 两个可选方向

| 方向 | 来源语义 | 优点 | 代价与约束 |
|---|---|---|---|
| **A：技术等待延迟唯一最终输入结算（推荐）** | 新受控profile用可信内部状态区分remote pending和真实用户等待。纯技术等待不冻结成1.1用户等待；持久保留原身份和未结算上下文，实际Root仲裁结束后才结算该输入一次 | 保留现有1.1事件词表、单输入唯一结算和现有平台接纳合同；不引入另一条同轮相反事件 | 需延长来源边界到跨HTTP/callback恢复生命周期；等待期间可能没有该输入的1.1结算事实，不能伪造平台已完成或待用户答复。必须验证receipt、ACK及崩溃窗口，不能让来源延迟阻塞SDK线程 |
| **B：新增独立Root生命周期来源协议** | 新显式版本描述技术等待及Root最终结算，关联原输入而不伪造新用户轮；与输入结算事件的关系另行冻结为协议 | 可让平台在异步处理中和结束时均看到真实Root阶段 | 扩展R/S源Outbox、平台校验/幂等/投影、授权与恢复；新namespace/eventId/顺序/fence必须完整设计。旧1.1不改写，新协议不得混入用户轮数或资金成功统计 |

两者都保持既有默认关闭/旧行为兼容；必须显式启用，不迁移历史事实，不改旧manifest、旧认证或旧pending。已批准的Runtime Redis、独立H2、138归档v2不重新选型。B不授权主线接管外包UI/gateway；如需消费端新能力，要整协议明确责任后交付接口，不拆成两人各半。

## 4. A若获选，施工边界与不变式

- 只对可信协调器/受控callback模式实际产生的技术等待启用；判断来自私有typed状态及持久身份，不能来自模型文案、公有metadata、伪造callback或任意INPUT_REQUIRED。真实用户追问仍立即按旧1.1结算WAITING_USER。
- 保留producer/session/turn、原输入安全捕获、trace、parentTask、真实operation/attempt/owner及必要fence；不为内部callback再mint turn。未冻结来源是独立持久状态，不冒充已取得本地Outbox receipt。
- 既有Root结算顺序、源码冻结/本地Outbox commit/receipt确认/清理门不删除。技术等待不构造假receipt；恢复只读回原身份及未决状态，最终依据实际Root仲裁，而非仅Leaf完成、HTTP200、body包装器或日志。
- 同一身份唯一最终事件；双owner、重启、append前后/ACK丢失/receipt CAS丢失/删除前后都不重执行银行body，不分配第二eventId。真实失败/取消和新外部输入仍遵循既有仲裁；断流/超时不冒充执行取消或资金回滚。
- Root用户等待已合法冻结、金融副作用未知、HELD/ADJUDICATION、缺身份/版本/来源的分支继续按原合同保守处理，不能借新profile补签旧数据。
- 新A profile下等待期间未产生1.1结算时，平台仅允许已有真实诊断/缺数语义；本单元不要求UI/gateway新增功能，也不把其页面状态作为来源验收真值。

拟影响区：R `A2ARemoteAgentClient`、`RootInputInvocation`、`A2AEnabledServeOrchestrator`/`RemoteInvocationBatchCoordinator`的私有来源等待/恢复接线及必要DTO；S `InputTurnBoundaryFactory`/装配与相关测试；W受控profile、诊断/验收工具及文档。具体签名和最终允许文件在获选后按实际调用链冻结，不能先改生产再补设计。

## 5. 获选后的测试与准出

原源门先适用性核验，不重做未变135/136/138/139。若R/S源码或依赖变化：目标正负控→直接P161/RootSettlement/持久push及银行合同→稳定后最终同源fresh→新完整候选/隔离新输入原生。不能用旧Full与新定向绿拼签。

必需正负控：技术等待不发假用户等待；真正用户追问仍一条等待；普通同步完成/失败/取消兼容；公有字段/文本伪造无效；同一输入多个callback/双owner/丢ACK/冷重启不重跑body；新外部输入独立turn；未知副作用保留；完整BODY/v2归档/128 KiB/SDK取消合同不退。原生按同一新context核SDK Task、Work/ACK、来源Outbox、H2事实/投影及实际加载与资源离场。

资金确认/取消另单元，先核版本、profile、operation/attempt和钱/Core事实。140本次只读核对与方案不签这些门；正式94仍85 PASS / 2 FAIL / 6 NOT_RUN / 1 SKIP，AGT-020 WAITING_SOURCE。

## 6. 问题处理及跟踪

- 140只读审计首轮actual1是审计脚本把JUnit的正常system-out子节点误当失败；未执行生产测试或写库。定点核XML真实failure/error/skipped均0后修正审计条件，完整重核actual0/4.312秒，原失败保留。
- 原生139的技术等待说明、冻结来源及H2投影为当轮事实，不修改。140不把这个缺口归咎R/S框架；它是现行异步根/输入来源语义未覆盖的接口问题。
- 本轮方案待主人按“新大选型才对齐”裁决。没有选择前，生产修复、新候选、新native及资金均NOT_RUN；现有源码/组件及139限定结果不撤回、不扩大。
