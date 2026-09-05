# 测试用例增量 v2.1 — Trace 详情（图定义层 P1 / 降级链 / P0 项）

> 版本：v1.0（0906）；v2.0 用例（0905）保留作回归基线，本文件仅列增量与语义修订。
> 基线修订：TC-REG-091 改写（无定义不合成未执行节点；有定义允许画出未占用节点）；
> TC-TVD-035「慢 TOP-5 降透明」**作废**（改为仅徽标）。

## UT 增量（vitest）

| 用例 | 验证点 | 结果 |
|---|---|---|
| UT-DEF-01 | parseGraphDefinition 合法 JSON → nodes/edges 结构化，条件边保留映射 | ✅ |
| UT-DEF-02 | 非法/截断/空 JSON → null 降级 | ✅ |
| UT-DEF-03 | executedNodeSequence 时序去重（仅 GRAPH_NODE 计入） | ✅ |
| UT-CHAIN-01 | buildBusinessChain：HTTP/DB 折叠徽章、业务 kind 保留 | ✅ |
| UT-TOPO-01 | 有 graphDefinition：未执行节点渲染 + 条件边「已触发/未触发」+ 点击未执行不选中 | ✅ |
| UT-CHAIN-02 | 无 GRAPH_RUN trace 渲染业务步骤链；纯系统调用空态 | ✅ |
| UT-C2-01 | 树循环组默认折叠（rep twisty 展开/收起） | ✅ |

## E2E 增量（Playwright，真实栈）

| 用例 | 验证点 | 结果 |
|---|---|---|
| E2E-090 | 有 graphDefinition trace：拓扑渲染、图定义快照徽标、展开原子步骤开关、已触发/未触发标注、点击未执行不选中 | ✅（8/8 套件内） |

## 手工/截图验收（P0/P1/P2 全量）

| 截图 | 验收点 |
|---|---|
| 12-topology-definition | TransferGraph 定义拓扑：6 定义节点、未执行 #fafafa（askReceiver/askAmount/cancelExecution）、paramRouter 金色菱形、条件边 ALL_GOOD·已触发（金）/ASK_RECEIVER·ASK_AMOUNT·CANCEL·未触发（双行标注无重叠 U2）、执行链点亮 |
| 13-chain-degraded | 无定义旧 trace：09-A 业务步骤链（agent.router L0 → L1-LLM2 → TransferGraph → extractParams → LLM → paramRouter → executeTransfer），HTTP ×1 折叠徽章，「业务步骤链」模式徽标 |
| 14-bizfilter | 结构树业务步骤过滤开关（隐藏 HTTP/DB 行） |

## 回归基线

- 前端 UT：121/121（v2.0 基线 110 + 增量 11，其中 2 条旧断言按新语义改写）；
- 后端：TraceQuery 相关 20/20；
- E2E：e2e-trace-detail-tvd 8/8 + e2e-observability 冒烟 2/2。
