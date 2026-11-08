# D81 指标来源分流：单轮耗时与整Root终态待裁决方案

2026-11-09（Asia/Singapore）。状态WAITING_DECISION；这是可审查方案，生产/Spec/R/S/A1/目录/查询均未修改，所有新增源准出NOT_RUN。现行00/79、目录及D77拒算合同继续有效，不先施工新协议。依据1109接续§四4：新Root终态合同需要大选型时，先形成方案与负控、记录决策，等待期间推进独立项。D78/D79原生与D80直接依赖门已完成，未重开旧子门。

## 已确认的边界

1. 当前目录RUN-002的canonical是ai.agent.turn.server.duration、TIMER/ms，定义为服务收到请求至服务端最终响应完成、不含客户端渲染。它是单轮，不是整个SDK Root Task耗时或终态计数；00的R-74已禁止把错误计数塞进该Timer。
2. D79真实同一Root Task收到2个用户输入、2个私有turn/event；开始计数为1。业务演示成功/原SDK COMPLETED不等于已具有整Root指标来源。原始OTLP/H2/API/页都保持AGT-002及REL-005 NO_DATA，RUN-002未发。
3. S InputTurnBoundaryFactory普通新Boundary有本地单调起点，恢复未冻结时明确省略duration。这个局部计时本身不证明目录要求的HTTP最终响应完成，不能直接拿safe_projection或AOF时间差发RUN-002。
4. D77同系统/同agent的其它单轮completed/error/cancelled不得借成Root成功率，当前准确后端包仍适用该已闭负控，不重复111项。

## 选项A：先补现有单轮RUN-002来源（推荐）

目标是既有目录单轮语义，保持AGT-001 Root Task开始定义和AGT-002整Root缺源拒算。R负责原手机/query服务入口的私有typed admission与实际响应完成身份；S只交真实可用计时/恢复缺源信息，不能把恢复本地新起点冒原入场。A1独立默认关闭writer；不复用三路已交writer owner，不加Task/input指标标签。

第一施工门先固定原HTTP/SDK源的起点和最终响应完成端点及不可伪造来源配对，再补最小接口；没有可信原起点的恢复轮不发Timer、不补0。等待用户的回复轮可正常结束本次服务交互，但不能因此认定整个Root结束。断流、超时、进程停止只诊断，不能冒业务取消/完成。所有结果映射从原私有typed结果和实际响应边界来，不从文本/公有Task/日志猜。

输出沿RUN-002原TIMER/ms、allowed_tags及聚合。REL-005只能在源完整性适用时计算，发现只有部分输入有终态/计时要继续NO_DATA，不能因有一个completed便给其它缺源输入补异常0。跨桶、重放、恢复及部分缺源是必要负控。AGT-002继续NO_DATA，Root结算另案，不改目录或把现有单轮Timer扩为Root。

代价与收益：不新增目录ID或持久生命周期平面，先改善单轮耗时及可证异常来源；不会让整Root成功率出现数字。新R/S/Spec/A1闭包若变，按影响完整门、旧R/S缺省关ABI和新候选原生再跑；不借旧七问签新源。

## 选项B：优先新增整Root生命周期来源合同

必须与RUN-002独立建源，至少明确私有(system,agent,sourceOwner,task)出生→最终结果的关联、原SDK真实持久迁移/唯一来源/重放与崩溃漏点策略。输入轮、内部callback、等待用户都不能当新的Task或终态。无可靠原始起点时只考虑结果事实，不制造耗时。

不允许直接把Task终态计数映射RUN-002；如要新增COUNTER目录项或私有生命周期事实协议，应先登记稳定ID/信号合同、跨桶与同Task配对、AGT-002的分子/分母及部分观测拒算规则，并同步00/79/用例/SQL；Prom完整协议仍P10原owner负责。开始在桶1、结果在桶2不能用同桶数量巧合或同agent其它Task相除，更不能在指标标签加入Task ID来解决。

代价与收益：能面向真正的Root执行成功率，但包含新目录/事实协议或派生口径决策，范围明显大于A。只有目录、来源与配对方案通过后才做完整实现；不先改一半writer/查询再补合同。单轮RUN-002仍另案。

## 负控与当前执行状态

| 控制 | 当前证据/状态 | 新源必要判红 |
|---|---|---|
| 同Root两输入开始1 | D79真实原生PASS限定，绑定AOF/OTLP/H2/API/页 | 不得变成开始2或终态2 |
| 业务演示COMPLETED而指标缺源 | D79 NO_DATA保护实际通过 | 不得由演示回执/公有Task补AGT-002百分比 |
| 单轮终态借整Root | D77准确后端已闭，限定复用 | 同/异agent completed/error/cancelled都不能借证 |
| 恢复缺原时钟 | D55/S现行保守缺源合同复用 | 不得补0、重设起点、取AOF时间差或当新HTTP请求 |
| 跨桶/部分完成/其它Task配对 | 新合同NOT_RUN | 无可信配对保NO_DATA，不用同桶统计伪造完整分子 |
| 断流/等待/超时/停止 | 原合同保留，新源NOT_RUN | 不得映射业务cancel/complete/rollback |
| 出口503/第二owner/错producer | 新源NOT_RUN | 业务不重跑、不影响三路旧writer，来源错配拒绝 |

选择A只批准上述单轮合同施工，不顺势批准B的新目录或Root生命周期平面；选择B须先完成其具体配对/目录准入和负控。缺Java产品/RAG、P06 spec、真实THINK/Replay、Core外部smoke继续各自WAITING_SOURCE/BLOCKED，不拿A或B替代。正式94及四场景PARTIAL不变。

只读表征实际exit0：[characterization.json](../tests/observability/evidence/jiuwen-m1-d81-1109/characterization.json)。当前D79确为1 Root/2输入，一轮有duration/另一轮缺原duration，业务演示COMPLETED但AGT-002/REL-005仍NO_DATA，RUN-002事实0；当前后端逐SHA等于D77原包。此负控只证明原保护/语义分流，不签任何新生产源。已向用户发A/B选择请求；答复前新接口/目录/查询施工NOT_RUN，不改00/79现行合同。

续作决定（用户“继续后续任务”）：按前文推荐A推进，B不在本轮批准范围。D82先做原SDK手机/query私有时钟及真实传输完成来源，默认未安装/不发指标；S现有duration不冒HTTP完成，整Root成功率仍NO_DATA。新source/组件/闭包门逐项独立，原WAITING_DECISION不再作A线全局停止点。
