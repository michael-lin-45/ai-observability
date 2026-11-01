# Ext修复后七轮实施与取消出口复审（1026）

现行：本件C30-01..06、1026接力/补测§13。此前§12仍作为历史和不变式；正式94实测82 PASS/4 FAIL/7 NOT_RUN/1 SKIP，原16闭5余11。本次只审核、独立JVM诊断及只读Outbox/保存SSE，不修改生产、不启停服务、不安装、不调用模型，不写共享业务库。

## 1. 有效交付应保留

solution17d1bc8b0补上真实Ext prepare入口，singleton/managed/已有快照三支测试不是原生整案，但修补方向被原生结果支持。只读root-outbox-rv26.db：rv26b1和rv26q1各3条，sequence1/2=WAITING_USER、3=FAILED，末轮AVAILABLE且操作FAILED/REMOTE_UNAVAILABLE/REMOTE_ERROR_CODE，所有6条SENT。保存b3.txt有CHUNK1/ERROR1、码REMOTE_UNAVAILABLE、COMPLETE0。

rv26c1同库3条，前两条WAITING_USER，末轮COMPLETED/WAITING_SOURCE/NO_EXTENSION、operations空，3条SENT。它证明取消业务投影缺失，不能证明capture必为null、确认轨必已写取消、或丢失只能在某一个出口。零资金执行仍应凭完整工具计数/审计范围证明，缺日志与模型文案本身不足以证明执行次数。

M4 f1ed1ec0f确实把迟到注入放在B观察期间、freeze之前，属于有效确定性交错；保留该边界/Outbox证据，公开Handler双turn仍另列未证。query失败HTTP500不应伪装成SSE ERROR，原记录区分正确；此处未重新调用HTTP。

## 2. 已证P1：内部REJECTED泄漏为非法wire枚举（C30-01）

ObservedConfirmationRail在精确取消时构造业务操作，outcome/resultCode=CANCELLED、source=CONFIRMATION_STATUS，但confirmationDecision使用decision.name()，值为 **REJECTED**；registry元信息也按内部decision记录。现有BankConfirmationDecisionTest甚至断言业务entry.confirmationDecision()==REJECTED，因此组件绿把不合wire的值固化了。

BusinessResultExtensionCodec.encode会调用decode执行语义校验；confirmation_decision只允许CONFIRMED/CANCELLED。Solution的BusinessResultProjectionEncoder也同样拒绝REJECTED。支持CANCELLED outcome/codeSource不等于支持当前真实操作的全部字段。

本轮独立JVM用真实ObservedConfirmationRail、既有精确取消post-state夹具及真实codec：rail确实产生1条取消，confirmationDecision=REJECTED，codec抛IllegalArgumentException；保持身份/attempt/结果/码源/空回执，仅把confirmationDecision换CANCELLED，同投影编码成功。javac exit0，目标合同断言exit1。该探针证明跨模块协议缺陷，不预签它就是rv26c1全部根因。

BusinessResultTaskTransport.terminal会捕获编码/签名异常，quarantined后返回不带该扩展的原Task消息。叶端transfer-restart.log在18:21:05有Business result withheld before publication: IllegalArgumentException；根日志没有这条并不能排除叶端扣留。该警告无Task身份，尚需源Task/请求绑定与投影摘要关联，不能只凭时间断唯一因果。

**修法**：保留原确认轨REJECTED内部决定，在业务投影/可恢复元信息出口显式映射为合同CANCELLED；CONFIRMED保持，INTENT_CHANGED不冒取消。不要把REJECTED加入线协议/平台白名单，不造成功receipt。补真实rail→capture→codec→签名Task→验签→根投影跨模块RED/GREEN，而不是继续只跑各自codec枚举样本。

## 3. 第七轮拟改A2A入口的前提错误（C30-02 / P1）

A2AAgentExecutor并非直接调Handler：executeStreaming调用orchestrator.streamQuery（314行），executeQuery调用orchestrator.query（490行）；A2AAutoConfiguration/HostedRuntimeAssembler注入的也是ServeOrchestrator。A2AEnabledServeOrchestrator及DefaultServeOrchestrator都会prepareTask后再调Handler。

父Handler的query先求值runnerSession(request)再executeAgent；streamQuery同样在executeAgentStreaming前求值runnerSession。runnerSession内解析capture并构造请求session env。确认轨beforeToolCall是Agent执行中的回调，不可能在这段Handler session构造之前运行。REJECTED跳过的是资金工具body，不是Agent和runnerSession。

因此“取消前拦截导致Agent没跑、runnerSession没执行、必须在A2AAgentExecutor新建capture”的链条不成立。暂停这个生产提案；若某实际部署另有自定义orchestrator/旧jar，须先锁实例/制品再说明，而不能拿该猜测改通用入口。

## 4. 第三至六轮的错误排除与边界（C30-03 / P1）

- 根侧NO_EXTENSION不能反推null、不同capture或根本没执行rail；还可能是叶端操作为空、无绑定、被codec扣留、根未收到/验签不通过。先验codec合法集合不等于真实输出能编码。
- INPUT_REQUIRED时冻结属于一次已接纳输入的Execution；bind每次新建Execution，第六轮跨输入复用旧frozen的假设被第七轮静态纠正是对的。**不得允许同Execution重新冻结**：同一次签名终态不可变、异终态冲突必须保留；下次真实输入应新建Execution/绑定。无成功回执与是否重冻无关。
- 根不能在缺失远端签名扩展时，凭本地rail/回答补叶端CANCELLED。应在叶端产生受信结构、签名发布，根验签聚合；无源保持缺源，不用跨边界合成取消。
- identityHashCode只能作同JVM定位线索，不是跨进程/恢复身份，也不保证唯一。应连同sid、Task、toolCall、服务端operation/attempt、请求/Execution来源、projection摘要与binding校验结果对齐；可用测试isSameAs，不能用裸hash定因果。
- 修后原生新案例用新sid/新pending链，保留rv26c1旧失败；同旧sid“取消”已消费后重发不等于原pending恢复。精确重放必须沿原绑定返回相同回执，不得改写旧事实。

## 5. 恢复测试尚未覆盖指定风险（C30-04 / P1）

09612068真实验证的是“手工CANCELLED capture + 恢复的verifiedBusinessContext失败贡献”可合并。原scopedCapture未实现snapshot，snapshot中没有真实非空BankBusinessResultCapture的registry/confirmation/frozen/claimed内容；next的取消capture也是手工构造。

它没有测试prepare创建空capture后、batchMapper.restore再回灌真实captureSnapshot，factory.restore是否会被已有capture短路。**11/11保留为合并组件证据，不能称完整恢复顺序门已闭。** 用真实A1 capture.snapshot及真实prepare→restore→后续Handler路径做非空状态前后比较；确认operationId/attempt/confirmation/claimed/frozen都在，不仅两个outcome出现。如出现遮蔽再修受信恢复边界，不预设要覆盖所有已有capture。

17d resolveTaskCapture还宽泛吞掉factory.create等RuntimeException，不只是坏snapshot。补“factory创建失败/坏恢复/重复prepare/同sid busy”行为测试，区分准确缺源和入口应失败，核不会在prepare与runnerSession重复创建或掩盖编程错误；不先把所有异常归为snapshot拒绝。旧owner token和资源清理回归不能由3个happy-path取代。


### C30-05 / P2：M4保留活动交错证据，公开链独立补

f1ed测试实际把A迟到放在B未freeze时，修正有效。它是确定性边界/Outbox交错，不应重新退回“没有任何负控”；公开Handler如何给同sid两次请求绑定各自observer仍需测试。按SCT08原判据合并已有真实THINK/缺源Replay证据，独立收口，不等取消、拒办或指标目录。

### C30-06 / P2：发布证据层级与冻结

当前新增原生证据中，本轮直接核的是保存gateway SSE及root Outbox，未新验平台库、Trace或手机DOM；不能把SSE脚本当手机页面截图。按原案需要补API/Replay/真实DOM，不额外制造模型轮次。18210独立root不等于共享叶故障隔离；最终核当前A1/ext/runtime/launcher/gateway/UI/backend分角色SHA，不据旧私仓版本号当新修补已上线。

同一受信Execution的签名冻结门、已闭T12、历史Outbox均保持。最终生产变化后一次相关fresh和必要原生窗口即可，不在取消链每层小测后重复全量/六包重建。完整fresh与独立审核/回退手册仍属F，不用845/641旧target结果代新包。

## 6. 七轮逐批审核

| 轮 | 有效产出 | 错误/遗留 |
|---|---|---|
| 1 | Ext修补+原生流式失败正控，三轮事实保留 | 单元3支不代busy/坏恢复；SCT04 Span/Trace/Replay未齐 |
| 2 | query原生失败正控、局部Context合并测试 | 完整capture快照恢复顺序尚未覆盖 |
| 3 | M4活动B交错有效；取消缺源如实保留 | 收到叶Task及rail单测不证明本次rail已写；根缺源不能本地补远端取消 |
| 4 | codec支持合法取消枚举成立 | 未检查实际confirmationDecision=REJECTED，不能排除契约出口 |
| 5 | 找到Task发布读取capture位置 | 由根NO_EXTENSION推不同capture不成立；hash不是充分证据 |
| 6 | Execution内冻结逻辑读到了 | 错当跨输入共享，允许重冻提案违反不可变签名门 |
| 7 | 纠正Execution每次bind新建正确 | A2A直调Handler/取消在runnerSession前拦截均与调用链冲突，不能据此改A2A入口 |

第4至7轮主要反复提出“一行日志即可”，但实际没有取得目标层证据；没有新证据不能称“最后/唯一修点”。这些属于可继续施工，不需新批复、IDE或再开一次会话。

## 7. 当前交付与下一包

| 包/原案 | 当前状态 | 剩余最小准出 |
|---|---|---|
| M1失败传播 / EVT06 | 普通停机及确认续接原生query/stream已有正证据 | 最终源锁/原UI材料与原判据审核，可独立签，不等SCT05拒办 |
| SCT04 | 根失败整链已有原生证据 | 精确失败Tool Span ERROR、Trace详情/Replay，最终包一致 |
| SCT06 | 确认等待事实有效，取消投影仍FAIL | 合同内取消出口修补、真实签名链、等待/恢复及原页面分别验证 |
| SCT05 | 真实拒办/分类源仍缺 | 条件门单挂，不能用取消/停机代签 |
| M4 / SCT08 | 主链原生、边界活动交错有效 | 公开Handler同sid双turn与现有证据合并，独立收口 |
| M3 / SCT03 EVT10 EVT12 | 源Meter/owner/目录未签 | 按原源导出/平台对账与目录计划施工 |
| M5 / SCT14 FE11 | 未签 | 可信产卡点击漏斗、8080同数据DOM |
| M6 / CAR11，F | 未签 | 升级差分/回退、最终必要fresh/完整角色锁/独立审核及手册 |

顺序：先把真实rail取消条目送进codec写确定性RED→显式映射CANCELLED→真实Task签名/验签/根聚合GREEN，同时补真实capture恢复顺序；补M4公开Handler与SCT04精确Span/Replay。最后统一必要clean/新目录fresh和新冻结，一次原生集中验，避免每一小步重复打六包。保原冻结冲突门/可信通道/T12/词表/取消率/共享库。

当前没有证据要求扩大合同或新增取消类型。根本架构继续可用，主要需要补适配出口和跨模块测试，而不是另起一套A2A前置初始化。

## 8. 短下发提示词

按1026计划§13执行。暂停“A2A入口预建capture/允许重冻结/根缺扩展本地补取消”。已实测真实ObservedConfirmationRail把confirmationDecision写REJECTED，codec拒绝；映射合同CANCELLED后同投影可编码。先rail→codec→签名Task→根验签聚合RED/GREEN，保原内部决策与wire白名单。补非空真实captureSnapshot的prepare先/恢复后负控、M4公开Handler双turn和SCT04精确Span/Replay；最后一次必要fresh/完整角色源锁/新冻结/新sid原UI验收。82/4/7/1按原案逐条签，不等无关拒办门。

证据：精选codec-probe.json、native-summary.json；底层日志/脚本在自有cancel-codec-review目录。probe为局部RED，不能当原生根因唯一证明；本轮未运行全量或改服务。
