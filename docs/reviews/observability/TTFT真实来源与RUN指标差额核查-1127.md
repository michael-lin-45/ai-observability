# TTFT真实来源与RUN指标差额核查（2026-11-27）

TTFT缺口不是现Core完全没有流式API：固定Core已有Model.stream，FF适配已有真实dispatch/MeasuredIterator钩子。当前四业务使用invoke整包响应，未采真实provider首Token；同步完成触发firstOutput可能混入同名指标，不能补成真TTFT。

| 记录域 | 实际结果 | 范围 |
| --- | --- | --- |
| 生产修复 | 本次未改生产代码、依赖、协议、平台或服务 | A3只读核查；后续默认关闭的内部单次stream适配另派，不属于已完成结果 |
| 证据补强 | 固定E65/1BA两包216依赖核同；Core/FF/3E字节码及四场景既有HTTP字段定位完成 | 审计脚本exit0只证明核查，不是原生或E2E通过 |
| 正式案净变化 | 更正指标编号及“始终无数据”的表述，明确源/投影/聚合各自缺口 | D64-T01与OBS-4SIG仍PARTIAL；不回填旧轮或推算首Token |

RUN001是客户端总耗时；RUN002是ai.agent.turn.server.duration；RUN003是服务端首个可见业务内容；RUN004才是gen_ai.client.operation.time_to_first_chunk。模型dispatch到首有效文本、请求root到模型首输出、业务CHUNK和SSE首字节是不同分母。

四场景Trace/Session的TTFT证据均NOT_RECEIVED。旧DTO中的下界数字不能晋级。现存30分钟RUN004页面已显示8305.4ms，RUN005同值；因此不能再说RUN004始终NO_DATA，也不能据相等证明单点来源。聚合值的真实首Token语义和逐轮归属均未证。

首缺在银行provider-stream采样。当前FF同步whenComplete也调用firstOutput；应保非流式duration/usage，阻止将整包完成延迟计作真首Token。Core无需为此先升级，Session3E无需为了展示同Trace首输出先扩自由Map合同。

平台还有两项独立接缝：Trace的证据晋级与Session当前固定null的TTFT投影；Prom RUN004只有value联合GenAI秒源，count/sum/分位仍仅旧Spring源，且未排除streaming=false。真实样本到达也不会自动全部闭环。

RUN002的NO_DATA独立保留：SDK_QUERY_HTTP_TURN_V1现有接线是/query、/v1/query，手机Workflow自行处理SSE，不能因SDK类存在就说已接通。尚未穷尽其运行链，不归因平台丢点。

A1已安排A3私有准备默认关的单请求provider stream聚合为原完整响应，并核真实usage、分片JSON/工具调用、同P05/OTel、预算与取消；A2仅私有补RUN004完整统计/单位/有效streaming来源与去重规则。两项不等浏览器授权、不发真实模型/业务请求、不动现役；具体Span字段先交A1对齐后再接平台投影。

[完整原始审计与接口建议](../../tests/observability/evidence/ttft-source-audit-1127/HANDOFF.md) · [逐文件SHA与原件索引](../../tests/observability/evidence/ttft-source-audit-1127/manifest.json)。源事实以固定候选及原HTTP为准，后续实施结果另记。


<a id="ttft-source-1127"></a>
### 1127 TTFT有效首输出源合同与接线

本节限定D64-T01/TTFT-SOURCE-AUDIT本轮接线，不代表整案通过。Core0.1.17及Session3E不升级，旧FF不覆盖。当前consumer准出源锁为owned-sdk/bank-provider-stream-ttft-1127/server-turn-source-01，genai坐标`0.1.2-bank-workflow-server-turn-20261127-01`、JAR7B3F6129…17B3E6F；03与569/E0BE为已保留历史构建基点，组件/运行证据各按原候选签。实际运行仍以对应启动绑定/报告为准，不能由HEAD推定。

- 唯一开关`bank.provider-stream-message.enabled`缺省false。on时内部一次provider stream聚合为原完整AssistantMessage，外部手机SSE/工具/Mock结果不变；不同步fallback重发。off保留原invoke/parser。on时非null parser请求前明确拒绝；当前四场景null。TRANSFER/WEALTH通用角色仅on时显式retry0，routing/product原0保持。
- A3拥有银行owner/factory/Host/必要调用预算接线与genai依赖锁；A2拥有平台受控来源解析及Trace/Session投影。银行同1119源码、现有E侧Maven缓存，新唯一GAV可验证缺省不存在后单点安装；禁止新私仓/旧坐标覆写。共享Git索引由A1写，不回退他人dirty。
- Engine由同一银行owner持有并有界关闭；每次调用取实际角色wall剩余预算，不把header timeout当wall预算、不缓存上一轮剩余值。保持同P05/OTel和真实modelExecutionId；Agent模式还必须保持真实Agent身份，Workflow模式按下述显式调用来源校验。释放/取消/物理关闭分层记录，不把线程cancel当任意供应商任务停止。

07:12来源身份补充：569/E0BE组件只证明原Agent模式，不能证明当前独立Workflow L2；真实分级L2没有调用SDK Agent入口，缺Agent时不准补造Agent身份。保留原Agent模式及其全部校验，另准备显式Workflow来源模式：由银行owner在本次真实模型调用lease内选择，严格绑定原P05、实际正在记录的模型Span、真实dispatch及同一meter生成的modelExecutionId。模式不能由客户端metadata、自由属性或全局“允许空Agent”开启；现有Agent若冲突不能静默退到Workflow模式。缺少本轮lease/P05/Span或跨轮冲突均省略witness，业务结果保持。仅传播真实存在且同input的Agent，嵌套/并发/退出必须恢复原上下文；不为缺失Agent制造身份。

新模式须用新唯一genai坐标，569与E0BE原件保留；九属性、首有效事件和时钟/平台投影语义不变。先以实际Core图及内存iterator验证无Agent的真实Workflow调用、meter同ID、缺失/冲突/跨轮及恢复，再冻结候选另排银行窗口。当前银行仍1BA，未替换、无新增真实输入；07:10–07:35未用输入预留释放，不把旧直调fixture Agent门扩成四场景READY。

首有效输出合同为`PROVIDER_STREAM_FIRST_EFFECTIVE_OUTPUT_V1`。TEXT=非blank普通可见文本；TOOL_CALL=非blank工具名/参数片段。空/仅id-index/metadata/usage/reasoning不计。witness与native histogram用同事件同一时刻，不将工具输出标成文本Token。指标只保现有低基数维度。

银行仅在有效、正在记录的**本次实际模型Span**写以下属性。typed witness中的SpanContext/P05必须与目标模型Span及本次session/turn/request一致；不写根/图Span替代。模型名沿实际gen_ai.request.model核同，缺身份或冲突只省略证据，不破坏业务。

| Span属性 | 类型与含义 |
| --- | --- |
| bank.model.first_output.source | 固定源版本字符串 |
| bank.model.first_output.kind | TEXT或TOOL_CALL |
| bank.model.execution_id | 实际owner生成的modelExecutionId，不另造ID |
| bank.model.dispatch.epoch_ns | 正整数long，真实dispatch时钟基点 |
| bank.model.first_output.epoch_ns | 正整数long，dispatchEpoch+elapsed |
| bank.model.time_to_first_output_ns | 非负整数long，firstMono-dispatchMono |
| bank.model.first_output.session_id | 同本轮P05 session |
| bank.model.first_output.turn_id | 同本轮P05 turn |
| bank.model.first_output.request_id | 同本轮P05 request |

不输出monotonic绝对值/模型正文/凭据；不写legacy llm.first_token_time或Session自由Map。若回调时目标Span已结束/身份不明，不回填其他Span，不伪造可用值。

当前bank持久Span可能没有resource producer属性。本轮producer可复用BankInputExecutionIdentity受保护根与TraceRootFactBinding已批准system→producer映射，必须有完整受保护根、模型实际祖先链及根session.id/input.turn.id/input.request.id与9键相等，再与Session producer匹配。显式producer若冲突不覆盖；未知系统、缺/冲突根或映射、断链/循环均保持未知。仅此bank本域复用，不作ALL业务源的producer默认推断，也不改采集/schema。

本轮沿用实现的dispatch基点由单调clock与Instant.now()顺序采样，epoch按秒乘1e9加nano编码；不是毫秒截断，也不承诺物理纳秒精度。OTel Span epoch可能来自另一校准基点，因此不额外要求dispatch不早于模型Span.start或first不晚于Span.end，不添加任意容差。只按本合同的精确内部时钟关系与身份、请求时间轴结果非负验证；明确clockSkew异常沿既有政策，不能由微小跨钟排序猜出。

A2按精确source/kind/实际模型Span及上述身份验证来源；epoch/elapsed用整数精确解析，不以JS浮点修补，验证firstEpoch-dispatchEpoch=elapsed，坏单位/负数/缺项/未知版本不晋级证据。无效来源仍保普通OTLP及原图/Trace，缺数不补零。首输出后失败不抹已发生的首事件，状态另判。

模型TTFT=dispatch→首有效输出；RUN004沿秒histogram，sum/value/分位换ms，count不换。Trace现有请求时间轴TTFT保持root→既有选择的最终实际模型首输出，明确起点/来源；不得把模型elapsed直接填为请求elapsed，最终模型缺证据不能借更早模型补。Session按同system/producer/session/turn/trace复用已验证Trace来源，无需改3E事件合同。Spring既有接法保留，不据此改写历史数值。

银行/后端可独立做必要源码、制品及受控回环门；不启动被拒的私有前端/浏览器，不以现役页面替代绕过该拒绝。真实供应商/UI四案等固定候选与启动资源核齐后另排，使用正常预置、共用DB/产品/RAG；不要求无关RAW/性能先齐。当前14路径已先接后端7源f2523f9，前端7仍未应用，旧完整14补丁不得再整包叠加。


<a id="server-turn-source-1127"></a>
### 1127 RUN002/003 服务端业务轮次来源裁决（实施未运行）

以当前Spring `TurnLifecycleMetrics.instrument` 的defer/doOnNext/doFinally及`BankController`内层订阅为业务对照。它在boundedElastic调度后的内层订阅开始，先于buildChatPipeline；不是Servlet HTTP受理时刻，也不是容器最终响应结束。此前建议的HTTP受理到容器完成、实际帧write/flush或浏览器收到属于更强且不同的观察层，本轮不加入RUN002/003准入。

独立来源固定`WORKFLOW_SERVER_TURN_V1`，OTel scope固定`openjiuwen.workflow.server.turn.v1`，delta histogram/ms；由唯一`WorkflowServerTurnMetricsOwner`持有，配置`workflow.bank.server-turn-metrics.enabled`默认false。优先复用3E身份封印/通用observer及现有metrics导出底座，不冒充受限ROOT来源`SDK_QUERY_HTTP_TURN_V1`、不复制SDK或引入service-app、不给Root/Agent补身份。新scope/导出资格及下游映射须按实际门验证，不能因为record调用存在就声称目录已收到。

- RUN002沿`ai.agent.turn.server.duration`、ms，起点为已admit业务轮真实开始，终点为该业务流真实terminal；起点尽量对应Spring内层订阅：在worker启动执行时捕获本地单调时钟，原factory/request/boundary身份校验通过后才允许产点。校验/建边界的顺序差额必须披露，不扩大成包含Servlet前处理/调度排队的HTTP总时长。
- RUN003沿`ai.agent.turn.first.visible.content.duration`、ms，同一起点到首次发布可见业务内容。分类与Spring相同：CHUNK/COMPLETE非blank content，INTERRUPTED/DISAMBIGUATION非blank question，ERROR非blank errorMessage；THINK/REROUTE、header、keepalive、空文本、[DONE]及provider metadata/usage不计。该源只证明服务端业务发布，不证明帧写出、浏览器接收或渲染。
- logical ERROR锁存优先结果error；正常业务流结束为completed，真实producer/downstream取消才为cancelled。业务“取消转账”文本不等于流取消，IOException或异常文字不能推断用户abort。终态与取消/错误竞争至多一次；容器通知可作为真实终止的辅助来源，不能在已结算后重复记录或把较晚容器完成替代业务terminal。
- 首内容至多一次，无内容不补0、不用总耗时补首出。先首出后失败保已发生事件，终结后拒绝迟到首出；缺/冲突身份省略观测而不改变原业务结果。只用现有治理低基数维度，不把session/turn/request/trace加入metric标签。

A4仅私有准备新owner/事件分类/单结算及精准Controller接缝，必要组件门与审计归档独立交付；当前不改共享Controller/POM/GenAI源、不与A3同模块构建并行、不混入其TTFT候选，不启服务或发请求。3E已经有ServeInputBoundary.observe和TurnPresentationCapture，缺的是上述外层轮次source接线，不能再写“SDK完全没有首内容钩子”。源→导出→接收/查询/UI均分别NOT_RUN；D64-T01/OBS-4SIG保持PARTIAL。

07:35导出接缝：A4仅私有准备OwnedSdkNativeMeterSource固定workflowServerTurnOtlp工厂，委托既有同scope/delta导出实现及原生命周期，不复制provider/reader。原带scope构造实际为package-private，早期private表述按javap更正。此源码不混A3当前03/TTFT候选，不并行安装冲突坐标，待其收口后单点整合；原31组件门不代表新scope或导出准入。A2仅私有核已有通用接收/映射/查询资格，ALL不收窄、不新增银行来源白名单，A4仍为接线/E2E唯一owner。

RUN003标签裁决：保持现有目录allowed_tags，本轮不新增result/endpoint；新源RUN003不输出或按其过滤。RUN002可用其已有治理result/endpoint。两指标不为共用builder混带标签，resource系统归属仍保留；Prom与Fact必须按同一实际受支持维度比较，不把丢标签后的结果冒称同维度。A2已证的新scope入库/查询及规则组件均为合成输入，实际A4 MetricData、Collector转换与真实业务仍分别待核。


07:45固定接收：03 producer `5B7BEEB37FF0A7102144E041AC21E30E497BA8FB38E4278F01F5DB0ED22E89F7`、银行BCD82A56…B3EC2E34，14文件已收649239c。新GAV为`0.1.2-bank-workflow-stream-ttft-20261127-03`；实际77生产源/216依赖及共享prompts核同。原Agent20组、Workflow21组、正常Maven28与实际包15方法各按本域通过，不相加为正式案数。02发现首次错误dispatch未消耗Admission，已撤回准出；03在首个实际dispatch先单次claim再核身份，无dispatch不造owner，旧569/02及首失败保留。

此处只签源码/组件/制品。A3获07:50–08:30银行/手机最小替换及四案唯一执行窗口、07:58 READY检查点；原1BA/data回退保留，共享平台EA289/Prom5C6B不变。新包真实供应商/UI四案尚NOT_RUN，A4轮次source未并入，前端7与被拒页面动作仍未执行。

治理属性补充：A4原两批实际组件MetricData无治理ID/kind，EA289可按canonical入库，但现Prom通用timer规则需要治理标签。本轮新源复用Spring MicrometerMetricRecorder的受控点属性`ai.metric.id=RUN-002`或`RUN-003`、`ai.metric.kind=timer`，各自固定匹配canonical；原键为点分形式，Prom转换后才下划线，不把二者当新业务过滤维度。RUN003仍无result/endpoint，原两批保留、新批另冻，不改Collector/规则/目录，不据组件推定Collector转换完成。

技术纳秒属性的编码保护：3e3b1f8仅豁免既有表中dispatch.epoch_ns、first_output.epoch_ns、time_to_first_output_ns三个精确bank.model键的合法十进制signed-long编码；epoch大于0、elapsed可0，正文/普通或近似key/坏编码沿原脱敏。入库与读取共用判据，不把掩码还原、不改变身份/整数时钟/clock异常晋级政策。9049候选74受影响门及实际包14调用只签各自范围；历史转账原值与产品原父子时钟仍未捕，四案3a7c324整体PARTIAL。后端单次装载窗口另记，不冒称历史两轮会自动恢复。

RUN002/003装配接收：095dc2a已收8 consumer路径及5件owned-source归档，B2CDFA候选正常Maven35、实际Boot嵌套22方法与工厂13门各限定通过；215依赖同BCD82，仅genai改为新01，producer39类同03。启动与真实出口仍需分层。R4脱敏9049已于08:30单次装载，唯一普通TEST属性接收验证exact ns保真/普通phone仍遮，当前privacy=false未改变；privacy=true读取分支仅组件已证，不据历史mask或产品clock未决反签。


Collector累计转换补充：runtime19两预定业务轮后，同一新scope/labels的Prom histogram count仍为1、sum被次批覆盖，SQL查询FRESH不代表Prom累计正确。现EB83配置将原DELTA同时送JSON backend与Prom exporter，尚无delta到累计转换。A2仅私有核同binary支持后拆Prom专用转换支路：JSON后端保原DELTA与单次输出，Prom支路才转累计，原CUMULATIVE/GAUGE不重复累加；ALL来源不加bank/system/scope白名单。必须用实际Collector测试证明分支复制/单位/buckets/独立series与原traces/logs不变，不从合成PromQL序列推定。

现役切换另排，保原配置/原binary回退。已有错误Prom历史与此前两银行轮不回放、不重写；转换缓存从切换后实际输入建立，不能凭新服务启动补造过去总量。受控TEST来源验证与银行真实来源分别签；原上游ACK未捕仍不从下游反填，窗口rate/increase及切换初始基线不冒充逐轮计数。

查询有效性补充：runtime19后续QueryPort虽返回FRESH，timer point的value/分位为null、观察count为0，不能视作正常可用统计。A4独立私有核既有Prom adapter与合法fallback：NaN/空统计不得补0或混拼SQL字段；真实counter/gauge的0与正观察count下的0耗时仍是合法值。按现有缺数状态/原因处理无有效timer观察窗口，不增RUN白名单或新目录字段，不从FRESH字样代签源转换。原SQL正值、后续坏Prom响应分别保留，Collector累计转换与查询状态修复是独立子门。


内部父时钟接收：39a15f6仅修改银行OwnedSpanContexts、ObservedGraphTracer、ProductInterpretationModel及4测试；F91193B0…ED82B01A与B2CDFA的216依赖及其它生产资源全同。仅内部图节点private ContextKey携带真实父句柄与精确tracer owner；完整SpanContext身份相符、父仍recording且owner匹配才供SpanBuilder临时使用，业务current/对外with与alias保持原行为。缺/foreign/结束父或不同tracer/provider不借句柄，不用容差或删除clock标志修表象。

同SDK受控Core组件已证明alias可能使父子各建AnchoredClock、产生结束顺序正确但严格区间越界；F911正常Maven42及实际Boot42方法只签组件/制品，不冒历史eaf重现。provider九键的独立单调/epoch关系及平台clock异常政策不变，新的真实产品运行待另排。nested子run晚闭是另一生命周期缺口，未在本修复实现。
