# Jiuwen Core结果保留与Workflow模式：测试设计及用例（1019，待审，未执行）

本件是设计审阅配套，不是跑测报告。所有CR/WF检查均未执行；它们不是新的正式银行用例，不进入94或P161的26分母。正式仍77 PASS/3 FAIL/13 NOT_RUN/1 SKIP，SCT-04/05/06与GRF-01/05/07/10、SCT-13的原状态不变。

设计依据：79-Core结果合同（范围已确认）、79-Core接口签名设计、79-Core独立闭包设计、79-原生图构建期定义详设（后三件待审）。两条闭包分开、测试模型/真实模型分开、旧证据不被新测试覆盖。当前不创建Java测试源、不执行Maven、不启动服务。

## 1. 测试分层与证据门

1. 固定已提交树上先写功能反例，真实RED后最小实现；编译错误/路径错误不能冒功能RED。
2. Core检查实际AbilityManager、ReAct和DeepAgent公开返回/stream，包含确认rail；不只反射private normalize函数。Workflow检查真实Core Workflow编译与执行、真实输入输出数据映射，不用纯mock图执行器。
3. 受控HTTP/模型夹具仅用于负控制和合同回归；正式多意图原生门使用真实支持tool-call的模型及原手机UI，不能用两个预制响应代签。
4. 运行证据包括固定提交/POM、命令实际退出、新输出XML、skip范围、jar/classpath SHA、源journal/ACK/SQL/API/DOM。文档静态扫描通过不计功能PASS。
5. 自动化只接新owned库，先核完整机器摄入目标、原UI埋点代理目标及非owned origin拒发；不清共享历史，不重置既有管理员，不在配方/命令行存口令。

## 2. Core检查表（拟新增，均未执行）

| 检查 | 真实触发与断言 | 对应边界 |
|---|---|---|
| CR-01 | 普通工具真实返回Boolean.FALSE及非空code；公开ReAct.invoke保留精确字段，正文及旧Map键值不变 | 不补假码 |
| CR-02 | 银行ConfirmationRail实际拒绝，工具execute计数为0、rail产生CANCELLED；invoke证据在，但根状态/可靠取消事件不新增 | 取消来自轨结果而非话术 |
| CR-03 | 正常结束/force-finish各走流式、非流式；ReAct→DeepAgent→round/final_result→公开返回证据一致，原终帧计数和result_type不变 | 四路径不漏 |
| CR-04 | 用户metadata、输入Map、模型普通回答都含相同字段；没有真实工具/轨结果，getter和read返回空 | 不信模型JSON |
| CR-05 | ok为字符串false、缺码、空白码、code非String、普通含取消措辞；均不造失败/取消记录，旧原值不改 | 类型/缺数 |
| CR-06 | 真实失败与CANCELLED同时出现，只保留两组原字段，不仲裁整个根取消；正常工具只返回成功不造失败 | 局部不升级根 |
| CR-07 | 并行两工具逆序完成、相同工具名；各toolCallId/ordinal/agent归属正确；不按完成时间重排 | 并发归属 |
| CR-08 | 工具真实重试、DeepAgent多个内部round；真实执行均保留，包装复制只去同invocationId/ordinal，不增加P161外部输入轮 | 去重不吞事实 |
| CR-09 | 同sid下一用户输入新invoke、另一sid并行；无前轮/跨会话证据泄漏，子context初始化不清父集合 | 请求局部生命周期 |
| CR-10 | 原工具Map在返回后被改、callback替换invoke_result；不可变快照不受影响，既有JSON序列化及工具消息不新增字段 | 兼容与别名 |
| CR-11 | 真实TaskLoopEventHandler各Map复制及OutputSchema终帧抽取路径；附加通道仍在，不更改同sid拒绝/队列/调度 | 不只白名单 |
| CR-12 | 新私有闭包完整Core及消费者回归；旧1.0取消、能力Header/P161等待、单owner/叶子无Outbox保持；不据组件绿改SCT三案 | 回归与准出分账 |

测试落点建议：Core `core/src/test/java/com/openjiuwen/core/singleagent/ToolResultEvidenceTest.java`、`.../agents/ReActAgentToolResultEvidenceTest.java`、`.../harness/deep_agent/DeepAgentToolResultEvidenceTest.java`及task_loop复制检查；银行真实确认轨夹具在新独立solution测试树，不改原upstream。实际类名/包与输入树对齐后提交，不能覆盖已有同名测试。

## 3. Workflow检查表（拟新增，均未执行）

| 检查 | 操作与判据 | 原案关联 |
|---|---|---|
| WF-01 | 同一个不可变WorkflowPlan编译和导出；graph/node/edge/branch/subgraph完全一致，定义hash与平台canonicalization一致；无第二份手写图 | GRF-01/05 |
| WF-02 | 余额真实调用BankTools.balance及原UI；一顶层run、源真实节点/平台事实/API/DOM对账 | GRF-01 |
| WF-03 | 推荐真实子Workflow调用BankTools.wealthRecommendation；有实际父node执行和child run，模型里childGraphId可解析，不能计为第二顶层 | GRF-05、SCT-13 |
| WF-04 | 真实模型一句多意图，确实调用两个Workflow工具、两个真正顶层invoke；Trace同请求、两定义各自匹配，Replay有真实编排证据 | GRF-10、SCT-13 |
| WF-05 | 原DeepAgent同输入仍走旧入口，无新增定义；请求伪mode不能跨入口，新runtime-info固定mode与指纹 | 模式隔离 |
| WF-06 | 互斥分支、错误目标、重复目标、未知节点、模型更改后未重新编译；明确拒绝坏模型，不静默删边；实际交接才点亮边 | GRF-05 |
| WF-07 | Vertex sourceIds为空，ObservedWorkflowNode仍从Core实际数据映射取得私有交接token；有效from/to/run三元证据齐。静态相邻但无token时边UNKNOWN | 不从Span猜 |
| WF-08 | 伪造、跨run、重复token及多前驱；不伪造路径、不任取第一个，记录缺源；token不出Workflow到LLM/SSE/日志，异常后registry清理，普通业务结果不造成功 | 边证据负控 |
| WF-09 | 两会话并行、子图交错、线程切换；run/node/parent与可信请求Context对应，不用全局最后sessionId；一个边界一个Span | 隔离及owner |
| WF-10 | 故意漏节点/丢ACK/进程崩溃；不发完整final，UI未知节点不标未执行；finishedAt/totalSteps不是定义节点数 | 原GRF-09回归、SCT-13 |
| WF-11 | 发布失败/断网/重启、同hash重复定义、run旧快照重放、409冲突；journal保待投且旧事实守恒，不清表或换runId掩盖 | 现行78 |
| WF-12 | G-07确认后运行真实可执行的大定义边界profile，完整导出经OTLP入库/按hash取回，canonical字节及hash三方相同；普通超长键反控 | GRF-07，未裁决不签 |
| WF-13 | 模型名/prompt/敏感账户canary不进入定义；机器scope错系统、未登记producer拒绝且UNKNOWN零新增；用户无权查询别系统 | GRF-05、安全回归 |
| WF-14 | 真实祖先链父图→node→子图与两独立root分别分流；保留旧GRF03/06/09及旧Spring树/瀑布/动态图行为，缺父链不猜 | 最小UI修正 |
| WF-15 | 采样0无替代Trace，可靠输入轮仍单owner；多run详情缺Span时不冒完整。采样1才做本期五案页面整链 | 采样不代事实 |
| WF-16 | 新模式停用/启动失败不影响旧DeepAgent和共享库；唯新服务退出，历史事实/登记/ACL守恒，密码同库但不出命令行 | 运行回退 |

Workflow源码及测试放新`adapter/workflow-bank/src/main`、`src/test`，可复跑跨进程/原UI测试放本仓`test/observability/`，当次产物`tmp/test/`，报告精选再入docs/tests/evidence。执行脚本与详细逐任务计划待设计确认后给出，不在本轮偷跑。

## 4. 原正式行如何回写

本轮只在SCT-04/05/06和五图案旁补“按哪份新设计继续”的说明，状态不改。CR测试全绿也只签Core保留能力；要改SCT三FAIL，后续必须实际银行应用看见结构化结果及各自原业务码/取消/Span/Replay判据。

五图案详细设计获批且原生实跑后才逐条签；WF12边界夹具是否满足GRF07的大定义压力腿，须G-07明确裁决。P16126、80、229均不因本件变化。

## 5. 设计自审与待决事项

已将无sourceIds、全局handler归属、字面量版本、Map复制、子图误计顶层及完整性误判纳入负控制。尚待本轮审阅：Core8字段及进程内carrier边界、两个独立闭包版本/POM变化、Workflow只读业务/独立入口和G-07边界样本。没有实施测试结果，不输出功能PASS或构建兼容结论。
