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
