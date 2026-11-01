# Jiuwen 1024 收口总方案与 Workflow 实现复核

日期：2026-10-24。范围：主仓提交 25cbb6d 的总方案、00、79、总控、看板、正式94，以及两个隔离闭包的实际代码和已留证材料。此次为只读代码/证据核对与文档补正，没有运行模型、重启服务、改生产代码或调整正式验收状态。

## 1. 结论

架构方向继续采用：中立SPI、部署适配、同一不可变计划编译/导出、单一输入记账者、受信业务结果、独立图发布台账、统一平台。已有成功路径与归档证据有效。

但不能采用“主体能力全部建成、只差WF-04”的结论，也不能直接执行原总方案§3。当前代码仍有发布可靠性、执行因果、请求归属和业务分支的实质缺口；这些应先修，再接真实模型，最后冻结和逐案验收。

正式计数已在本轮复算：94 = 77 PASS / 3 FAIL / 13 NOT_RUN / 1 SKIP。3 FAIL为SCT-04/05/06。组件、真实工具、原UI成功路径、真实模型、原案全判据分别记证据，不互相代签。

## 2. 可确认的进展与边界

| 分支 | 已有实现/证据 | 当前准确判断 |
|---|---|---|
| T12与HTTP/H2 | 原轮冻结、原Outbox回执、恢复收尾；真实HTTP和文件H2重开证据 | 已有隔离集成验证，继续复用，不重新当作零起点 |
| 包B业务纵切片 | 签名A2A、原根、Outbox、事实/API、原Replay组件；前轮四返修已提交 | 具有确定性跨进程整链证据，原生模型/手机业务整案未由此签收 |
| 包C | Meter/映射、THINK摘要、交互签发/受理、场景差分等已有增量 | 看板§11.6–11.9仍明确缺工具计数目录、交互实际接线/授权查询、真实双跑/DOM等，不能概括全部完成 |
| Workflow | 未改Core闭包、同构线性计划、真实BankTools、真实子图、token组件、UI业务响应 | 原生业务成功路径可用；与已审条件分支/身份/可靠发布合同仍有差距 |
| GRF-07 | 真实编译执行、OTLP归档、重启后授权回读材料 | 保留尺寸/归档正向证据，完善制品/数据身份索引后按原案核签，不代其余四图案 |
| 最终交付 | 两条线已有代码提交和历史测试 | 两线最终制品/共同平台SHA、原生16案、完整影响面回归和最终独立审核尚未统一收口 |

本轮核到的消费线为Core ac367478、Runtime 3a76e138、Solution 1e576606a、Platform 007541c；Workflow线为Core 308d7bbf、Runtime 5839b98c、Solution 98cb45619、Platform 92d6c6a。后续实施先重新记录完整SHA及工作树状态，不把本表短SHA当永恒冻结值。

## 3. 实现与证据中的必须补正项

### RV24-01 / P1：OTLP开启时绕过原图发布流水线

代码：Workflow闭包 workflow-bank/WorkflowBankChatController.java:114–140。graphTracer非空时直接compileObserved、execute、endSpan，传入的新evidence/claim列表随后丢弃；只有else才调用pipeline.handle。因此OTLP开启和“journal→graph API发布”当前是两条互斥生产路径。此前分别跑通两段不能证明同一个chat请求贯通两段。

修法：chat统一调用同一个pipeline；由pipeline在同一scope中执行一次并同时负责Span生命周期、证据冻结与发布。OTLP关闭只关闭Span外发。测试应在真实chat入口分别开启/关闭OTLP，断言工具一次执行、同一run的journal/API、开启时同run的OTLP均存在；只启动一次也应能同时成立。

### RV24-02 / P1：图台账没有持久化重投正文，重启后不能恢复交付

代码：GraphEvidenceJournal.java:38–52仅保存身份、结束时间和totalSteps。WorkflowBankPipeline.java:126–135重启扫描向publisher传null executions；publisher因此永远返回EVIDENCE_INCOMPLETE。GraphPublishContractTest.restartedPublisherResumesPendingFromTheJournal则在重开后用executions(totalSteps)重新制造明细，未走生产恢复路径。

修法：第一次外发前，在同一SQLite事务冻结规范定义、实际执行条目、父子/请求身份、原finishedAt、数量与payload摘要。恢复器只读冻结正文重投，不能重新运行工作流取得明细，也不能用当前BankWorkflowPlans重算旧正文。增加有界扫描、退避、生命周期停止和幂等ACK。

异常路径也要保留已经产生的真实失败/部分执行证据。当前handle异常时不写journal，不能把“有部分证据”概括为“没有真实证据”。业务失败与交付完成是不同状态；不因缺末节点伪造完整成功。

### RV24-03 / P1：真实token没有决定发布的边，子run被压进父run

代码：WorkflowBankPipeline.java:67采集claims但发布时未使用；:107–116把evidence列表相邻节点串为predecessor。ObservedWorkflowNode的NodeEvidence只有runId/nodeId等，没有独立执行ID；子图与父图共用evidence列表，发布却统一写scope.runId及scope.runId+nodeId。

后果：线程/子图交错会产生不存在的跨图边；父run可能包含不属于父定义的catalog-start等节点；重复nodeId可能碰撞执行身份。余额线性三节点成功不能排除此类错误。

修法：真实节点进入时分配executionId；token绑定run和真实from执行，claim成功才形成前驱证据。按run分组发布，子run关联实际父node执行；缺token不填前驱。现平台ExecutionInput只有executionId/nodeId/predecessorNodeId/index，外发只用这些已有字段；更细父执行关系先保存在源台账及已有Trace父链，不声称平台保存了不存在的字段。

### RV24-04 / P1：已审分支与风险过滤未实现，不能认定GRF-05判据齐备

代码：WorkflowPlan.Kind仅START/TOOL/SUB_WORKFLOW/END，PlanEdge仅from/to；compiler一律addConnection并拒绝全部多入边。BankWorkflowPlans余额为三节点直线，理财为工具+子图直线，未实现validate_account、条件选择、排他汇合、validate_risk/filter_risk。

已审79原生图详设§5明确要求：余额已知/不支持账户分支；低风险默认只保留原工具真实R2；不支持风险走明确分支；推荐子图真实执行。当前演示返回R2和R3两项，不能代签该低风险业务合同。原P1-4不是“只剩小尾项”，应恢复为施工前置。

修法：在同一WorkflowPlan中增加明确条件表和编译/导出支持，允许已验证互斥汇合，仍拒绝并行join。用真实Core条件连接和原BankTools验证选中支执行，未选支保持未知；不为了缩短任务删除原判据。

### RV24-05 / P1：请求身份和可靠Replay尚未接通

代码：chat接收的sid只用于线程名称；pipeline及OTLP分支均把runId当sessionId，并自行构造turn-runId，traceId为null。ObservedGraphTracer没有把新GRAPH_RUN Span设为工作流执行的当前Context。模块生产路径未装配原InputTurnBoundaryFactory/单一Session Outbox。

因此当前手机UI有业务回复、平台有graph表，不等于“同输入的Trace/两图/可靠Replay四方可关联”。五案证据索引对SCT-13写材料齐备过满。

修法：在服务端外部输入接纳点创建请求Context，贯穿真实session、可信turn和OTel Context；每输入只open一次原输入边界，两顶层Workflow共用该输入身份，子图继承。复用Workflow固定Solution树已有InputTurnBoundaryFactory与SessionEventOutbox；需要新增跨模块公共接口时先写清BOM和接口，不默混消费Core补丁。OTLP关闭仍有可靠事实；Context跨worker显式传递。

### RV24-06 / P1：新提示词漏掉正式16案的十一案分支

原§3只列WF-04、五图回写和P1-6/P2尾。没有可执行的DeepAgent五业务案、包C六案和P161影响面队列。“SCT-04/05/06状态不变”只适用于证据未齐的当前节点，不能成为禁止后续真机复验的永久指令。

五图即使全部通过，正式账本也只会成为82 PASS / 3 FAIL / 8 NOT_RUN / 1 SKIP，仍有十一行。应明确五业务案、六公共案、五图案的逐行责任及证据门，SCT-05真实拒办/分类仍按原合同挂账。

### RV24-07 / P2：WF-04-A..E不足以驱动当前实现闭环

方向合理，但A把每run执行数写死为3，和理财父图/子图、待补条件分支不兼容；入口“加mode=agent”没有配置来源/选择优先级；ModelClient描述未落到固定Core真实API；没有覆盖并行请求、同输入共同身份、工具未调用、只读白名单、模型内部重试、取消/超时、断网重投。

固定Core可用入口已核：Model(ModelClientConfig, ModelRequestConfig)，ReActAgent.setLlm(Model)；连接配置为apiBase/apiKey/clientProvider，请求配置modelName。后续设计须按这些真实类型接线。mode采用启动期服务端配置，不从请求体切换。模型成功调用两种工具是判据，不强求恰好两次模型HTTP请求；执行数量从实际选中分支oracle计算。

已有endpoint/key配置只证明注入来源，不能证明额度/tool-call能力。模型拒绝、不调工具、提供商403和传输超时要分别记录，不能统称MODEL_UNAVAILABLE或算成功。

### RV24-08 / P2：冻结与失败基线仍需治理

Workflow清单W0-Core记录4088 tests、1F/7E/5 skipped，后续skipTests安装只证明制品构建，不使这些失败变绿。“均属环境”需要定向复核证据或明确例外裁决。

消费六SUT与Workflow服务是两种不同发布BOM。消费实验包应匹配它自己的最终提交、实验坐标和角色源锁；Workflow必须保持未改Core0.1.16并冻结自己的服务、网关和UI。不能把Workflow Core改成消费坐标来追求“6/6 DIFF归零”；比较对象是各自角色的预期指纹。

现有证据索引以叙述为主，部分run写省略号。最终应补完整ID、source/artifact/config SHA、数据文件身份、采集时间、原始响应/SQL/DOM路径和逐子门断言。已知共享库探针不清理；本次未重跑归档或登录。

## 4. 下一步顺序与详细落点

1. **W1执行/发布统一**：先修RV24-01/03/04/05。改WorkflowBankChatController、WorkflowBankPipeline、WorkflowRunScope、ObservedWorkflowNode、WorkflowPlan/Compiler/Exporter和BankWorkflowPlans。新增WorkflowRequestContext，承载接纳后的session/turn/OTel Context；pipeline.handle增加该上下文参数。独立run必须沿用同一输入身份。
2. **W2持久恢复**：修RV24-02及publisher收尾。GraphEvidenceJournal保存冻结definition和executions全文；GraphPublisher.Transport改返回status及有界响应体，记录服务端revision；恢复从台账重发相同正文。冲突保持原身份，终态不重跑；退避有上限，关闭时等待线程退出。
3. **W3真实模型**：新增WorkflowAgentHost，只注册两种只读Workflow工具，调用W1统一pipeline；真实Model按固定Core类型装配。先跑确定性能力/拒绝/并发负控，再进行小规模真模与原手机UI采证。
4. **C1公共能力收尾**：将看板明确未完的Meter目录/双跑、THINK原UI、可信交互的真实产卡/网关/点击/授权漏斗、FE-11同数据DOM、CAR-11实际载体升级回归补齐。已有组件测试和源文件字节恒等证据继续复用；FE-11现有数字差异必须被解决或保持不通过，不能以“差异已记录”签一致。
5. **E1两线冻结与集中原生窗口**：分别冻结消费六SUT、Workflow服务/网关及两者共用的平台UI版本，核实际启动路径。按五业务案+六公共案+五图案运行，复用同轮证据但每行单独核判据。真实停叶子须先注册后停；失败后恢复card再跑后案。
6. **F交付**：只在最后源码变化后做一次必要完整fresh；记录Core失败例、外部skip、ACL/旧协议/UNKNOWN及P161影响面；非实现者独立整包审核、最终逐案证据和保库启停/登录/回退手册。

W1/W2通过后再把WF-04接入生产；C1离线/组件任务可独立推进。六SUT无需在每个小提交后重建。SCT-05真实拒办源仍是业务输入条件；工具目录先形成具体治理提案，不将“选ID”当其他开发的总阻塞。原要求是独立审核，不能无依据升级为必须人类批准才可继续。

## 5. 验证设计

补充测试见原《Jiuwen-Core结果与Workflow模式-测试设计及用例-1019》§6；原WF-01..16不被新增编号取代。全部为原案子门，不增加正式94分母。

审阅本报告后按总方案§5.3的短提示词下发；原§3留作历史，停止直接照抄。
