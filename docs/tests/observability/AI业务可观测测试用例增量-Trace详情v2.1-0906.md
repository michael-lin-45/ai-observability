# 测试用例增量 v2.1 — Trace 详情（图定义层 P1 / 降级链 / P0 项）

> 版本：v1.7（0907 九轮：四场景路径对照，见测试方案《Trace场景路径对照-0907》与设计《12-场景代码流…》）
> 版本：v1.6（0906 七轮：SYSTEM 卡高、去触发标、默认状态着色、skip 边、occ 回放、上一条）；v1.5（0906 六轮：END 横箭、续跑入口、菱形居中、回放含 LLM、瀑布轴对齐、列表 E2E/L2/操作列）；v1.4（0906 五轮：SYSTEM 显式组消息、单 END、前置 L0/L1、共用 midX、副标题仅图例、展开藏 badge）；v1.3 四轮：flatten 并列、慢标 ≥2s、LLM 竖向、caller-LLM、IO 三区、总 token）；v1.2 三轮；v1.1 二轮整改加厚；v1.0 为 P1 增量，v2.0 用例（0905）保留作回归基线。
> 基线修订：TC-REG-091 改写（无定义不合成未执行节点；有定义允许画出未占用节点）；
> TC-TVD-035「慢 TOP-5 降透明」**作废**（四轮改为默认关、≥2s 阈值）。
> 二轮覆盖：Agent 父 span 拆分、图节点 IO、采集/脱敏解耦、分层 DAG、compact 溢出、旧 trace wrap。
> 三轮覆盖：L0 信封栈、span 改名、RUN-003 分 transport、e2eFirstMs 不用 LLM TTFT、默认仅业务步骤、prod redact。
> 四轮覆盖：CHAT `L1-ChatService`、flatten 并列、慢标阈值、IO 空区/去重、运行视图 LLM 竖向、extract SYSTEM、caller-LLM 命名、总 token。
> 五轮覆盖：ChatPromptComposer SYSTEM 进 instructions；parsePromptMessages 保留非空 SYSTEM；定义拓扑单 END / 前置 L0/L1 / 扇出 midX / 条件边仅已触发；副标题仅图例；展开藏 badge。
> 七轮覆盖：Inspector 消息卡固定高度；去掉已触发/未触发；默认按状态着色且开关点亮/置灰；续跑 skip 边不与 extractParams→paramRouter 重叠；回放按 occ；抽屉上一条/下一条。
> 六轮覆盖：END 横箭、续跑层入口、菱形居中且条件标签不落在路由顶、回放含 LLM、瀑布轴宽=时间列、列表 E2E/最终 L2/操作列。

## UT 增量（vitest）

| 用例 | 验证点 | 结果 |
|---|---|---|
| UT-DEF-01 | parseGraphDefinition 合法 JSON → nodes/edges 结构化，条件边保留映射 | ✅ |
| UT-DEF-02 | 非法/截断/空 JSON → null 降级 | ✅ |
| UT-DEF-03 | executedNodeSequence 时序去重（仅 GRAPH_NODE 计入） | ✅ |
| UT-CHAIN-01 | buildBusinessChain：HTTP/DB 折叠徽章、业务 kind 保留 | ✅ |
| UT-TOPO-01 | 有 graphDefinition：未执行节点渲染 + **无**「已触发/未触发」+ 点击未执行不选中 | |
| UT-TOPO-02 | 定义拓扑 SVG **不含** ASK_RECEIVER / 已触发 / 未触发 | |
| UT-CHAIN-02 | 无 GRAPH_RUN trace 渲染业务步骤链；纯系统调用空态 | ✅ |
| UT-C2-01 | 树循环组默认折叠（rep twisty 展开/收起） | ✅ |
| UT-WRAP-01 | LLM parent=HTTP 且 `agent.layer=L0` → 虚拟父 `L0-DomainRouter`，LLM 成为其子 | ✅ |
| UT-WRAP-02 | HTTP 下已有 sibling `agent.router L0`（旧名）时，把 LLM 挂到该 sibling，不另造虚拟父 | ✅ |
| UT-WRAP-03 | LLM parent 已是 `agent.router` / `L0-DomainRouter` / 图节点 → 不 wrap | ✅ |
| UT-WRAP-04 | `agent.layer=L1-LLM1` + ContextRouter → 虚拟父 `L1-ContextRouter`；L1-LLM2 → `L1-SubGraphRouter` | ✅ |
| UT-LAY-01 | Transfer 定义图：extractParams 与 paramRouter **同 y**（水平边） | ✅ |
| UT-LAY-02 | paramRouter 四路扇出边 path 互不重合（lane offset） | ✅ |
| UT-LAY-03 | 仅 paramRouter `isRouter=true`；askReceiver/askAmount 矩形（cond 目标=2） | ✅ |
| UT-CMP-01 | `shouldCompactTree`：行数×38 未超视口 → false；超出 → true | ✅ |
| UT-IOE-01 | `ioEmptyReason`：图节点文案不含「治理开关」；LLM 文案含采集/prompt | ✅ |
| UT-IOE-02 | `projectIo` 默认不脱敏；`redactUserData:true` 才掩码手机号 | ✅ |
| UT-E2E-01 | TC-TVD-007：有后端 `e2eFirstMs` 用之；无该字段 **不** 回退 `ttftMs`/`ttft`，值为 null（头部 `—`） | ✅ |
| UT-BIZ-01 | `TraceDetailDrawer` 默认 `businessFilterOn=true`；按钮「显示全部」；点后文案「仅业务步骤」 | ✅ |
| UT-FLAT-01 | keep-open 树：L1-SubGraphRouter 与 TransferGraph 与 L0-DomainRouter **同 parent**；L0 children 不含 Graph/L1 | ✅ |
| UT-FLAT-02 | CHAT：L1-ChatService 与 L0 同 parent；L1 下挂本层 LLM | ✅ |
| UT-SLOW-01 | 默认 `slowMark=false` 无「慢」徽标；打开后 2000ms 标「慢」、1600ms 不标 | ✅ |
| UT-SLOW-02 | 含慢×N = 子树 ≥2s 节点数（不含自身）；文案含「≥2s」 | ✅ |
| UT-IO-01 | parsePromptMessages：空 SYSTEM/空白消息不进分区；与当前 USER 同文的历史 USER 不进 CONTEXT | ✅ |
| UT-IO-02 | IoTab：空区 DOM 不渲染（无 tvd-io-system / 无空 CONTEXT） | ✅ |
| UT-CHAIN-03 | 09-A 水平 items 仅 agent/graph/node；LLM 在 llmBranches 不在水平链 | ✅ |
| UT-GRAPH-01 | START 箭头 y = 首节点盒子中线；存在 END 入边箭头（tvd-g-end-arrow） | ✅ |
| UT-TOK-01 | 结构树/对象头只显示总 token，不含 ↑↓；用量表有「总 tokens」行 | ✅ |
| UT-LAY-04 | paramRouter 四路前向扇出 `midX` 相同（竖槽共用） | ✅ |
| UT-LAY-05 | `layoutDefinitionGraph` 返回单一 `end` 锚点 | ✅ |
| UT-TOPO-03 | 有 L0/L1 的 transfer：定义图 nodes 在 extractParams 之前含层入口 | ✅ |
| UT-GRAPH-02 | 副标题仅 KIND 图例，不含节点名；有 llmBranches 时无 `tvd-g-badge` | ✅ |
| UT-IO-03 | parsePromptMessages：非空 SYSTEM（含 `\r\n`）进入 system 区 | ✅ |
| UT-END-01 | `endJoinPath` 跨行末段水平；同行与 START 同构 | ✅ |
| UT-LAY-06 | 续跑：L1 **仍对接** extractParams（unused），另有 skip 到 occ[0] | |
| UT-REPLAY-01 | `buildReplaySteps` 含 `type=llm` | ✅ |
| UT-LOC-01 | 瀑布视图无「在瀑布中定位」；运行视图有 | ✅ |
| UT-WF-01 | barGeom(493,780,1880) 终点 = 1273/1880 | ✅ |
| UT-LIST-BE-01 | 列表 durationMs = HTTP 根时长；Agents=`TransferGraph` / `ChatService` | ✅ |
| UT-MSG-01 | Inspector 消息卡带 `tvd-msgc` 固定高度类 | |
| UT-TGL-01 | 默认按状态着色按钮 `on`；展开原子步骤默认 `on`（0910 改，原 `off`） | |
| UT-LAY-07 | 续跑 occ 从 askReceiver 起：L1 skip 边抬高，extractParams→paramRouter 仅一条 | |
| UT-REPLAY-02 | 回放边序 = L0→L1→askReceiver→paramRouter→executeTransfer（含 CONTINUE 回边） | |
| UT-NAV-01 | 抽屉头部上一条/下一条；当前列表首条上一条 disabled | |
| UT-LAY-08 | layout 返回 cluster 包住定义节点、不含层入口 | |
| UT-LAY-09 | CONTINUE 回边 `d` 落到菱形顶角（to.y）而非右顶点 | |
| UT-LLM-03 | `displayLlmTitle('ContextRouter-LLM:qwen3')` → `qwen3` | |
| UT-CTX-01 | `pairContextTurns`：USER+ASSISTANT 合成第 N 轮 | |
| UT-ZOOM-01 | 缩放步进 10%：100%→110%→120%；反向 → 回 100%；夹在 60%–160% | 0910 增 |
| UT-GSET-01 | 图设置会话缓存：改缩放 + 关「展开原子步骤」→ 切瀑布 TAB → 回运行视图，两项保持不回退默认 | 0910 增 |
| UT-GSET-02 | 会话边界：换 trace（上一条/下一条）后缩放/展开回到默认（100%/开） | 0910 增 |

## Agent / 观测后端 UT

| 用例 | 验证点 | 结果 |
|---|---|---|
| UT-RTR-01 | `openRouterSpan("L0","DomainRouter")` 产出父 `L0-DomainRouter`，随后 LLM span 的 parent 为该父 | ✅ |
| UT-RTR-02 | `commitIntent` 结束**当前**父 span 并写入 intent / routing.mode / `ai.io.response`；L1 commit **不** `remove` 掉下层 L0 | ✅ |
| UT-RTR-03 | 确定性路径：信封由 wrapL0/`openRouterSpan` 打开；`annotateIntent` 写 `[USER]` prompt 与 domain response，不 end；无 LLM 子节点 | ✅ |
| UT-RTR-04 | 栈：L0 打开后 L1 `openRouterSpan`+`commitIntent`，L0 仍 `isRecording()`；其后 Graph span parent = L0 | ✅ |
| UT-RTR-05 | 命名：L1-LLM1+ContextRouter → `L1-ContextRouter`；L1-LLM2+SubGraphRouter → `L1-SubGraphRouter` | ✅ |
| UT-GIO-01 | 图节点 `after` 把 `transfer.receiver`/`amount` 写入 `ai.io.prompt`/`ai.io.response`（及 graph.node.input/output） | ✅ |
| UT-GIO-02 | EXECUTION_ID 等内部键不进精简 IO | ✅ |
| UT-SET-01 | 无 prod profile：`redactUserData` 默认 false；set true 后 GET 返回 true | ✅ |
| UT-SET-02 | TraceQueryService：开关关时 IO 原文；开时掩码手机号 | ✅ |
| UT-SET-03 | 模拟 prod 默认：`obs.redact-user-data=true` → `isRedactUserData()` true | ✅ |
| UT-CFG-01 | Demo `application.yml` `include-prompt/include-completion: true`；Java 无绑定默认仍 false | ✅ |
| UT-RUN-01 | SSE：`instrument(..., SSE)` 在首个可见 CHUNK 记 RUN-003；THINK/REROUTE 不计 | ✅ |
| UT-RUN-02 | JSON：`instrument(..., JSON)` 在 flux **完成**时记 RUN-003（=总时长），不在首个 CHUNK 记 | ✅ |
| UT-E2E-BE-01 | `TraceQueryService`：L0 上 `e2e.first_visible_time` → `e2eFirstMs`；**不要**用全 trace 最早 `llm.first_token_time` | ✅ |
| UT-KIND-01 | `L0-DomainRouter` / `L1-ContextRouter` / 旧 `agent.router L0` → spanKind AGENT | ✅ |
| UT-RTR-06 | `openRouterSpan("L1","ChatService")` 产出 `L1-ChatService` | |
| UT-LLM-01 | `ObsChatModel` 在 `agent.name=extractParams` 时 span 名为 `extractParams-LLM:{model}`，不含 `L0:` | |
| UT-LLM-02 | `promptToText`：SystemMessage + UserMessage → `ai.io.prompt` 含 `[SYSTEM]` 与 `[USER]` | |
| UT-GIO-03 | 图节点 before 期间 `AgentSpanContext.get().getAgentName()==nodeId`；after pop 不 clear L0 信封 | |
| UT-EXT-01 | `callExtractModel` 发给 ChatModel 的 Prompt 含 SYSTEM + USER（用户原话在 USER） | |
| UT-KIND-02 | `extractParams-LLM:qwen` / `ChatService-LLM:qwen` → GEN_AI；`L1-ChatService` → AGENT | |
| UT-SYS-01 | `ChatPromptComposer.compose`：列表首位 SYSTEM、末位 USER，中间 history | ✅ |
| UT-SYS-02 | ChatService `.messages(all)` 含 SYSTEM（银行助手），不再 `.system()+.messages()` | ✅ |

## E2E 增量（Playwright，真实栈）

| 用例 | 验证点 | 结果 |
|---|---|---|
| E2E-090 | 有 graphDefinition trace：拓扑渲染、图定义快照徽标、展开原子步骤开关、**无**已触发/未触发文案、点击未执行不选中 | |
| E2E-091 | 短树默认无 `compact` class；胖 GRAPH_RUN 允许溢出 compact。结构树默认仅业务步骤（按钮「显示全部」，HTTP/DB 行隐藏） | 0909 改：与 v2.1 溢出规则对齐 |
| E2E-092 | 若存在 trace `3a66f49b…`：运行视图仅一个菱形（paramRouter）；瀑布能识别 `L0-DomainRouter` 或旧名 `agent.router L0` | ✅ |
| E2E-093 | 若存在 trace `7e9b4798…`：瀑布 LLM 不直接挂 HTTP（有 router 父，虚拟新名或旧名）；Inspector 空态不含「治理开关关闭」 | ✅ |
| E2E-094 | 旧转账 `266a2e84…`：flatten 后 L0/L1/Graph 并列（同 parent）；慢标默认无徽标 | ✅ |
| E2E-095 | 新 CHAT（重启后）：可见 `L1-ChatService`；L0/L1 **LLM** 输入含 SYSTEM（银行助手/L0 规则） | ✅ Playwright 点旧 `cc5cbfc8…` LLM；API 新 `4e1563f7…` DomainRouter-LLM / ChatService-LLM 有 `[SYSTEM]` |
| E2E-096 | 新转账：图节点 LLM 名含 nodeId 且不含 `L0:`；extract 输入有 SYSTEM | |
| E2E-097 | 转账定义拓扑：单一 END；extractParams 前有 L0 与 L1；条件边无 ASK_RECEIVER、无已触发/未触发 | |
| E2E-098 | CHAT 运行视图 END 入边有横轴；输入 TAB 无重复「输入」；回放经过 LLM 附属 | |
| E2E-099 | 瀑布条 data-start/data-dur 与「起点 +s / 耗时 d / E2E」对齐；瀑布视图无定位按钮 | |
| E2E-100 | 续跑定义拓扑：extractParams 灰色未执行；L1 **虚线对接** extractParams，另有 skip 到本轮 occ[0]；菱形标题居中、无已触发文案 | |
| E2E-101 | Trace 列表：表头居中、操作列「查看」、Agents 为 L2 名、耗时=详情 E2E | |
| E2E-102 | 续跑 `8941b041…`：extractParams 灰且左侧有 L1 对接；TransferGraph 虚线框；L1→askReceiver skip 不与 extract→param 共线；回放不点亮 extract→param；Inspector CONTEXT 为轮次表；上一条/下一条可见 | |
| E2E-103 | 图设置三参数（0910）：「展开原子步骤」默认 on；放大两次 = 120%（10% 步进）；切瀑布 TAB 再回运行视图，120% 与开关状态保持 | 0910 增 |
| E2E-SC-T | SC-T-A：T01 首轮对象含 L0、L1-SubGraphRouter、TransferGraph 虚线框、extractParams、paramRouter、executeTransfer；occ 不跳过 extractParams；箭头 marker 沿 path | ✅ `3baba4aa…` |
| E2E-SC-T-B | SC-T-B：转账1000元 extract 已跑、askReceiver 灰、无 executeTransfer；L1→extractParams | ✅ `07acd085…` |
| E2E-SC-T-C | SC-T-C：FOLLOW 灰 extract 对接 L1、skip 到 askReceiver、CONTINUE 回边 | ✅ `8941b041…`（对照；本轮「李白」为 SWITCH） |
| E2E-SC-W | SC-W：W01 含 L0、L1-SubGraphRouter、WealthFilterGraph 虚线框、extractParams、paramRouter、executeWealthFilter | ✅ `7a7f354a…` |
| E2E-SC-C | SC-C：C02 含 L0 与 L1-ChatService；无 GRAPH_RUN；09-A 无 tvd-g-cluster | ✅ `bf9fb926…` |
| E2E-SC-H | SC-H：H01 输入含转人工；无 L1-ChatService；无 GRAPH_RUN | ✅ `0fa10829…` |

## 手工/截图验收（P0/P1/P2 全量）

| 截图 | 验收点 |
|---|---|
| 12-topology-definition | TransferGraph 定义拓扑：6 定义节点、未执行 #fafafa（askAmount/cancelExecution 等）、paramRouter 金色菱形、未走边虚线、**无**已触发/未触发文字、执行链点亮 |
| 13-chain-degraded | 无定义旧 trace：09-A 业务步骤链（L0-DomainRouter 或 agent.router L0 → L1 → TransferGraph → extractParams → LLM → paramRouter → executeTransfer），HTTP ×1 折叠徽章，「业务步骤链」模式徽标 |
| 14-bizfilter | 结构树默认仅业务步骤（隐藏 HTTP/DB 行）；按钮可切「显示全部」 |

## 回归基线

- 前端 UT：vitest（tvdModel + TraceDetailDrawer + TraceSemanticViews）；
- Agent：`AgentSpanContextRouterSpanTest` + `GraphTraceLifecycleListenerTest` + `ObservabilityConfigurationTest` + `TurnLifecycleMetricsTest`；
- 观测后端：`SettingsRedactTest` + `TraceGraphSpanProjectionTest` + `TraceWaterfallSemanticTest`；
- E2E：E2E-091/092/093 在 8765/9090 上（重启 Agent 8080 + 观测 9090 后验新 trace）。

## 旧 trace vs 新 trace

| 能力 | 旧 trace（已入库） | 新 trace（采集开 + 信封 keep-open 后） |
|---|---|---|
| L0/L1 入口包住 LLM | 前端 `wrapAgentLayers` 虚拟父（新名，兼容旧 sibling） | Agent 原生 `L0-DomainRouter` keep-open + `L1-ChatService`/`L1-*Router`；**展示树 flatten 并列** |
| LLM 名 | 可能 `L0:qwen`（图节点下也如此） | `{caller}-LLM:{model}`，图节点 caller=nodeId |
| LLM SYSTEM/CONTEXT/USER | 无（当时 include-prompt=false）或 SYSTEM 缺失、USER 双份 | 有 SYSTEM；CONTEXT 去重当前 USER；extract 新流量 SYSTEM+USER（旧 extract 仍整段 USER） |
| 图节点 IO | 无 | 精简 JSON |
| 确定性 L0 无 LLM | 可解释（文档/Inspector 提示） | 同左 + 信封包住 Graph，时长=整轮 |
| E2E 首响 | 无 `e2e.first_visible_time` → 头部 `—` | JSON=L0 时长；SSE=首可见 chunk；≠ 第一个 LLM TTFT |
| 运行视图分层/菱形规则 | 纯前端，旧定义快照即可验 | 同左 |
| 脱敏 badge | 随设置页开关，与 trace 新旧无关 | Demo 默认关；prod profile 默认开 |
