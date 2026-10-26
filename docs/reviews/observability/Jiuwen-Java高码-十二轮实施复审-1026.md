# Jiuwen Java高码十二轮实施复审（1026）

## 1. 结论与范围

本次为用户要求的代码、证据与方案复审，不改生产代码、不构建安装、不启停服务、不新增模型调用。使用评审接收与系统化调试流程，核对实际提交、原合同、只读SQLite、当前manifest和网关反例。

有效进展可保留：M1普通停叶子路径已到原UI真实ERROR；确认通过的三输入及独立等待事实已取得；M4真实THINK摘要已从源到Outbox/API/Replay。不能据此认定M2取消/活动任务恢复已通过，不能把十二轮数量或组件测试数当成原16案关闭数。

正式94实际复算仍82 PASS/4 FAIL/7 NOT_RUN/1 SKIP；原16未决关闭五图5案，剩11案。当前新增工作没有正式PASS增量。SCT-04、EVT-06仍有确认续接停机假完成；SCT-06仍缺结构化取消、可信等待和真实恢复；SCT-05真实拒办独立挂账。

## 2. 主要发现

### RV26-01 / P1：不能把“未伪造取消”判作“取消腿通过”

只读root-outbox证明sxfer292956623第三输入为TURN_COMPLETED、WAITING_SOURCE、operations为空；这只能证明没有伪造，不能证明用户取消已被正确观测。79合同已要求真实CANCELLED操作及CONFIRMATION_STATUS；不是可选增强，不需要重新请用户批准是否实现。交易完成后再要求取消的NO_EXTENSION可作为反向控制，不能称“拒办方向通过”，更不能替风控拒办。

源码已有BankInterruptRails.ConfirmationRail.resolveInterrupt对原NEGATIVE集合返回精确status=CANCELLED。没有证据支持“上游从未提供取消机制”；需要核实际输入是否进入原pending确认、是否走叶子原rail、受信capture是否跨输入恢复、是否只由根LLM回答。禁止补自定义取消词表或从回答“已取消”反推结构量。观察层决定枚举当前是CONFIRMED/REJECTED/INTENT_CHANGED，操作outcome/resultCode才是CANCELLED；不要混写confirmationDecision。

### RV26-02 / P1：最新“ObservedConfirmationRail.afterToolCall修复二”不能照做

实际ObservedConfirmationRail只覆盖beforeToolCall，包装的是transfer和wealth-purchase叶子原确认轨；根IntentAgentApplication的rails没有它。BusinessResultRail也只处理已登记本地工具，a2a_delegate不是本地成功绑定。不能因为叶子确认轨能记录取消，就假定该处有根委托失败的toolCallId、dispatchOperationId和attempt。

此外，原始工具Map包含ok=false及REMOTE前缀不等于可信Runtime传输失败。仅据此写REMOTE_ERROR_CODE会混淆既有两条受信通道：验签后的远端业务扩展，或本机Runtime在已登记dispatch上产生的传输失败。必须证明来源和完整委托绑定；客户端metadata、普通工具输出、模型正文/JSON不具备这个资格。

方向应为：先在真实确认续接通路定位可信RemoteCallOutcome/本机dispatch异常如何变成工具envelope，并核已有BusinessResultContext/capture的传递；在Runtime/solution的既有桥接处、根冻结前补受信失败投影。沿用已有服务端dispatch操作身份，不能借叶子execute_transfer的业务operationId代替根调度身份。再由原BusinessResultFailures与根仲裁决定FAILED。具体落点须由定向失败测试证明，当前不宣布已锁定某个类。

### RV26-03 / P1：M2-R1根因多次改口，尚缺真实路径的确定性RED

确认后停机原始wire仍是友好CHUNK+COMPLETE，SQLite也无业务操作，症状确定。但“必定是先冻结后聚合的时序问题”和“完全不进入batch失败链”不能同时作为已证结论。当前mapper对error会设置member FAILED，resolution先调用VerifiedBusinessResultAggregation.apply，再构造toolResult；因此应先证明原生路径到底经过哪一条桥，以及同一ServeRequest上capture/context有没有丢失，不能仅由工具Map倒推执行路径。

IntentRoutingRail.afterToolCall确实将ok=false转forceFinish answer，并标Span ERROR。这是一个已证消费点，但Span ERROR不等于可靠业务事实。改成直接抛异常的A方案也不能自动补齐受信业务对象与操作身份；B方案延迟冻结不是唯一替代。可以保留安全友好错误文案，同时用可信失败候选产生ERROR/FAILED，无需全局改变intent-suite旧默认行为。

Runtime77e78a86仅在settlement异常catch再次apply(batch)，没有新增对应RED测试，原生复跑也失败。87项基线绿不能证明“此补丁无害”。本次不擅自回退；后续若找不到独立需要及故障位验证，应在单独提交移除，而不是继续叠加猜测性兜底。不重写已闭T12冻结/appendOnce时序。

### RV26-04 / P1：新gateway分支存在类型与枚举合同问题

只读纯函数探针复现：

| 输入 | 当前实际 |
|---|---|
| 正常error和REMOTE_UNAVAILABLE | ERROR同码，但outcomeReason也变为REMOTE_UNAVAILABLE |
| failure为字符串 | AttributeError |
| failure.code为对象 | TypeError |
| error为任意文字 | 原文被当outcomeReason透出 |

原手机UI的outcomeReason受控枚举没有REMOTE_UNAVAILABLE；businessResultCode的TypeScript类型目前也只有SUCCESS/ACCEPTED，与79已批准的真实失败码消费不一致。网关保留ERROR同码修正，但须校验failure对象与code类型/长度，原始code放批准的业务码字段；outcomeReason继续受控，例如UPSTREAM_ERROR，不把任意诊断文字当原因码。畸形来源以安全ERROR退化，不抛异常、不附加COMPLETE、不输出raw detail。同步UI类型/运行期消费和正反控，不能只靠JS界面暂时能渲染。

既有17组gateway测试本次退出0，仍未覆盖上述反例，正说明原测试绿不完整。本次只取证，没有改生产行为。

### RV26-05 / P1：确认等待和重启证据被表述过满

sxfer92956331末轮execute_transfer有CONFIRMED及DEMO回执，但confirmation_wait_ms实际null。它是诚实缺源，不能叫“真实等待计时已通过”。需要验证原确认起点能否跨外部输入恢复；不跨进程保存nanoTime、不填0或用总耗时冒确认等待。

balance重启后新sid成功证明服务可恢复，不证明原活动Task/原turn继续。当前“kill transfer后再发确认”发生在执行前，不是执行中途崩溃；必须区分dispatch前、已开始未执行、副作用已完成但ACK丢失等窗口。模拟资金执行也不能自动重发确认承诺不重复；EXECUTING/ABANDONED与人工裁决策略继续沿原合同。

### RV26-06 / P2：M4链路真实进展成立，负控与签收范围需补齐

源码46ca7ea2及原样本s61c36483bcec确认：presentation默认关闭、根显式开启；独立llm_reasoning只保存固定摘要/offset；API和原Replay本来已有消费者，不需要重写Task7。这项更正有效。

旧轮Fact没有presentation、页面不显示THINK，是读侧缺数负控；它不等于“capture开启且source只有plain body”负控。跨turn迟到事件属于原请求隔离不变式，应补实际公开handler/观察器上的确定性双turn测试，不必反复等待模型额度或新性能窗口。已有原生THINK/BODY真实offset可复用；TTFT保持NOT_RECEIVED、正文首字独立显示符合分层口径，不新增“必须先拿模型TTFT才能签”的门。补原判据相关负控后再单独核SCT08，不能让它无限等M2。

### RV26-07 / P2：五轮trace文件不是Span owner oracle

JSON实际含7行：五个成功sid各2条trace，另有s1792950690和字面--out两行traceCount=0。五个成功样本仍可复用，但整体文件不能无条件PASS，须修参数解析并把排除项及原因显式列出。

每轮两trace不证明适配Span增量为0，也不证明LLM/Tool边界唯一owner。须按spanId/parentSpanId、instrumentation scope、service、kind逐项对账源导出与平台入库，并检查root/leaf的传播和因果关联；不能把trace数当span数。此处先不判“两trace必错”，但若传播断裂，须另记缺陷，不能用数量恒定代签EVT10。EVT12的Meter两路更未因此通过。

### RV26-08 / P1：冻结角色与运行后台溯源缺口

当前六包外层SHA与manifest相符、Core仍6/6为8b3028，Runtime77e78/solution46ca7也记录；但是baseline缺platformCommit，反而harnessCommit指旧closure/platform的007541ce。新A1来自主施工树，不能以旧harness字段代替A1源锁。并且launcher的presentation开关仍未提交，本轮保留其WIP、不擅自暂存或覆盖。

复核时9090实际PID12692，运行target-20261025-180252中的包，SHA b0944c0f3d575b85becc6dde3e2606bf3449fbcfd88d9a9129fc022846947d8a，已经不是旧fa20815冻结包。该jar同时包含business receiver、精确graph查询和public隔离类，但未找到本轮对应有效XML，datasource也不能仅由命令行解析。需补最终源提交/构建日志/不可变副本/包SHA/实际数据库的对应关系。旧fa208本身早已含业务receiver，不能无旧/新包及响应体证据就把INVALID_INGEST_ACK一概归因为“旧包无receiver”。不据此自动撤销历史五图证据，但当前发布不能借旧后台测试作整包签收。

manifest曾指target而导致锁文件、后改冻结副本是正确修正；反复覆盖同名冻结目录却会丢失历史闭包，后续每版新目录、源锁和hash都保留。

### RV26-09 / P2：测试与守护进程的证据分层

现A1 target中确有15 XML合计93 tests/0F0E/0skip，不能说没有测试；但点名的native-profile-handoff-full2.log只有13字节的MAVEN_EXIT=，没有数值、构建正文或最终成功。保留XML，补原始退出证据；无法补时在最终相关变化后fresh一次，不为修文档反复重跑。

两个supervisor脚本只是启动后sleep，没有child轮询/重启/故障传播/回收策略。可称常驻父进程，不可称已验证自动守护或崩溃恢复。运维可重复脚本与测试应入scripts/test，tmp只留本轮产物；避免轮次结束又丢进程或启动多个父进程。

## 3. 十二轮逐轮判断

| 轮次 | 保留的有效工作 | 需要纠正/尚欠 |
|---|---|---|
| 1 | query/stream停机夹具、新六包、gateway原UI ERROR | 单条SENT不证明全故障位幂等；“旧receiver”根因未充分锁包；gateway契约需RV26-04 |
| 2 | balance真重启和五成功sid | 是服务重启后新输入，不是活动Task恢复；平台trace计数不能代源owner |
| 3 | M4受信开关与真实reasoning识别、冻结路径修正 | API/Replay缺实现判断错误；新闭包覆盖旧目录和source锁不完整 |
| 4 | 正确发现既有API/Replay消费者，保留真实DOM | 以后先读调用链再提新增Task7，避免重复造消费者 |
| 5 | 旧Fact缺presentation的读侧负控、TTFT分层 | 不能等价于capture-on的plain-body及双turn迟到测试 |
| 6 | 三外部输入、两等待事实、CONFIRMED及DEMO回执 | 等待ms为null；没有证明取消、原活动任务恢复或执行中故障 |
| 7 | 完成后取消不造新操作的反向样本 | 确认前取消缺CANCELLED，不能判PASS或“可选增强” |
| 8 | 发现取消未到精确post-state，保持不猜语义正确 | 原确认rail已有CANCELLED机制，不能直接结论需新intent词表 |
| 9 | 确认后停机假完成新故障真实有效 | 拟直接在rail制造REMOTE_ERROR_CODE还缺受信来源及所在层证明 |
| 10 | 原账本未预签正确 | 混入早期A/B/T12历史，不能当本轮交付；表中“证据齐”与M2-R1仍FAIL矛盾 |
| 11 | 定位forceFinish消费点有效 | 时序根因未证；A/B不是唯一选择，不应全局改旧intent失败语义 |
| 12 | 承认77e补丁未修原生故障正确 | 不能把“无新增测试的防御性聚合”称无害，也不能直接跳到错误leaf观察点 |

## 4. 当前进展与执行优先级

| 模块 | 本次复核状态 | 下一步 |
|---|---|---|
| 五图 | 正式PASS保留 | 当前后台发布影响面补核，不重跑旧两轮模型 |
| M1 / EVT06、SCT04 | 普通停机子链已证；确认续接停机仍FAIL | 先RV26-02/03的真实路径RED及受信桥接，非直接加leaf rail |
| M2 / SCT05、SCT06 | 确认/等待事实子项；取消、计时及真实活动恢复未闭 | 原pending确认完整链；CANCELLED为必需；拒办源仍条件门 |
| M3 / SCT03、EVT10/12 | 读侧五成功样本；源owner/Meter/目录未闭 | 复用样本补span导出与入库oracle，目录/生产exporter先核 |
| M4 / SCT08 | 真实源→Replay主链已证，接近可独立签 | capture-on plain-body、双turn迟到/freeze、真实时序与缺TTFT分层负控 |
| M5 / SCT14、FE11 | 未闭 | 签名产卡/点击与授权漏斗、8080同数据实际DOM；匿名202不能代业务 |
| M6 / CAR11 | 未闭 | 整目录升级、源锁、差分及回滚 |
| F | 未闭 | 实际运行闭包/后台源锁、必要fresh、性能有效窗口、独立整包审核与手册 |

优先包A：把gateway契约负控、M2-R1确定性路径和取消链路根因合并处理；过程中M4可独立补少量负控签收，不等真实拒办/目录。代码确定性GREEN后才一次性打包冻结，再集中原UI双失败路径、确认/取消与恢复窗口；不要每个猜想都重打六包、耗模型。

## 5. 下一包可施工的方法与验收点

1. 先追真实确认续接：原输入/turn、pending confirmation、dispatch、member outcome、verified context、resume request、Agent回调、根freeze逐点取非敏感身份/状态。测试用真实ExtHandler、原IntentRoutingRail、SDK loopback和模型桩，不手工预塞成功业务对象；原生失败保留。
2. 先使“确认续接+ConnectException+friendly forceFinish”稳定RED，断根上下文已/未有失败候选及最终冻结结果。若走batch，核mapper.applyOutcome与resolution；若走另一inline桥，修该桥的受信描述符携带。不能再补一个碰不到的catch。
3. 对接已有BusinessResultContext/Failures，保留真实服务对/dispatch身份和原码；签名缺失/坏MAC不能变REMOTE业务失败，optional不杀根；晚到结果不改已冻结轮。不新建Outbox、不改取消率、不把全局forceFinish等于错误。
4. 对取消，使用原NEGATIVE/RejectResult及真实pending确认，不改BankTools或词表；查为什么根提前文本结束或恢复丢post-state。要求execute_transfer/purchase零执行、原operation和确认元信息可追，根可COMPLETED但业务CANCELLED；完成后再取消继续不伪造操作。
5. 补下一节对应测试后做受影响模块fresh，私有仓构建；必要时移除未证的77e兜底，分提交。新冻结目录记录Core/Runtime/Solution/平台A1/网关和launcher版本，actual jar及当前datasource；再原UI集中核双失败、确认/取消、活动恢复。

现不需要用户再裁决“取消结构量是否必需”或“选A/B哪一条”；这些受现行合同约束。只有核实存在新的公开SPI/协议/业务语义选择时才提出具体设计请求。

## 6. 本次只读取证与限制

战役review-12rounds-1026/read-only-probe.json保存纯函数反例、oracle实际行、去正文的Outbox状态和六包hash审计；backend-identity.json记录实际运行包；a1-existing-xml-audit.json记录93例的XML而不补造退出码。既有gateway17组本次实际exit0，附加反例仍复现问题。

复核端口：9090/8765/Collector、五个银行Java、reranker、gateway18310和原UI18478监听；transfer18202未监听，Workflow18410/18411/18477也未监听。仅端口不等于业务就绪；本次不改这些进程。当前数据源需依据实际启动环境核实，本次SQLite严格只读，没有写共享数据库。

工作树HEAD2bd12bf，Runtime77e78a86、Solution46ca7ea2、Coreac367478；保留未提交launcher presentation开关，未代他人提交代码。本次只更新评审/方案/用例/看板/00，不改变正式94状态。
