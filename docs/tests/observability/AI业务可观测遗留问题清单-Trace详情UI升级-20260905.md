# AI 业务可观测 · Trace 详情 UI 升级（TVD v2.0）遗留问题与待确认清单

> 版本：v1.2（0906——全部待解决项补充建议解决方案；B-3 深化）
> 分支：`feat/trace-detail-tvd-v2`
> 状态标注：✅ 已解决 / 💬 已答复（无需改动）/ ⏳ 待讨论（**本版均已附建议方案**）/ 📌 待后端或 Agent 组
> 关联：整合方案《docs/design/observability/10-结构树与会话路径-整合方案-0906.md》（P0/P1/P2 分期）

## A. 需求理解

| # | 问题 | 状态 | 建议解决方案 |
|---|---|---|---|
| A-1 | 「除了 TRACE」壳层换肤范围 | ⏳ | **建议**：维持现状（全页面壳层海军蓝）。理由：DEMO 壳层本身即海军蓝、TVD 抽屉打开时全屏覆盖，视觉已统一；若确需链路列表页保留旧壳层，改动仅 AppLayout 一处条件样式（0.5h），可随时回退 |
| A-2 | 「页面跳转3个月」语义 | ✅ | 已确认=按钮/超链接正确性，E2E 080/081/082/083 覆盖 |

## B. 数据契约

| # | 问题 | 状态 | 建议解决方案 |
|---|---|---|---|
| B-1 | SpanNodeVO 无起点字段 | 📌 | **建议**：分两步。短期维持现状（waterfallSpans.startOffsetMs 关联 + HTTP/DB 回退父起点，已上线）；中期后端在 `SpanNodeVO` 增加 `startOffsetMs`（TraceQueryService 已算出 traceStartMs，顺手填充），前端删除关联/回退逻辑。收益：消除近似值，改动 ~0.5 天 |
| B-2 | E2E 首响口径（RUN-003） | ✅ | 已实现（后端 e2eFirstMs）。遗留尾巴见 D-6（Agent 重启后新数据才有原始时间戳） |
| **B-3** | **图定义层数据缺失** | 📌 | **观点：B-3 不是画静态拓扑的"前置障碍"，它就是方案 P1 的工作内容本身**——静态拓扑的唯一数据来源就是 Agent 端的图定义，而图结构在 `GraphRunner` 构建处是**静态已知**的，不需要运行时推导。解法四步（详见整合方案 §P1）：①Agent 在 GRAPH_RUN span 写 `graph.definition` 属性（nodes/edges/cond JSON，随首个图 span 一次性上报，~0.5-1d）；②`DataClassificationPolicy` 白名单豁免该 key（同 llm.first_token_time，~0.1d）；③后端 TraceDetailVO 增加 `graphDefinition` 透传（~0.5d）；④前端拓扑渲染+未执行灰显+回放点亮，无定义自动降级执行链（~1-2d，复用已上线画布/回放器）。**总计约 3-4 天，跨端一次排期可关闭 B-3** |
| B-3-1 | （合并入 B-3） | 📌 | 同上；补充：gseg 历史 Run 卡（B-3 衍生）建议放 P2，依赖续跑链（resume_of）数据 |
| B-5 | 成本字段缺失 | 📌 | **建议**：①后端按模型单价表计算（PRICE 表放 application.yml 或字典表，tokenBreakdown×单价，随 TraceDetailVO 下发 `costUsd`）；②前端 mt 页签成本格直接取值，头部维持不展示（0904 裁决）。工作量 ~0.5-1 天；单价表维护责任需产品确认 |
| B-6 | raw 原文权限接口缺失 | 📌 | **建议**：维持 rawReserve 关闭态（现状合规）；若产品确需原文查看，走独立需求——后端 IAM 鉴权 + 审计日志的原文查询接口（`/traces/{id}/raw?attr=ai.io.prompt`），前端 readmodal 接入，预计 2-3 天，**需安全评审** |
| B-7 | （新增）Agent 端 L0/L1 命名槽位（L1-LLM1/LLM2）语义未文档化 | 📌 | **建议**：Agent 组补一页埋点命名说明（层级:模型名、槽位用途），或改为语义化 operationName（如 `L1:intent-llm`）——前端按 `getSpanPresentation` 自动跟随，无需改动 |

## C. 交互/视觉

| # | 问题 | 状态 | 建议解决方案 |
|---|---|---|---|
| C-1 | 行高 38px vs 27px | ✅ | 已按用户裁决 compact 27px |
| C-2 | 循环组兄弟行 vs demo 折叠 | ⏳ | **建议**：维持现状（代表行+轮次 TAB）；P1 定义层回边（「循环 ×N」回环）上线后再评估是否合并形态——届时折叠语义由图定义天然表达 |
| C-3 | 占 E2E 首响 | ✅ | 已移除，mt 对齐 DEMO |
| C-4 | ROOT 固定 GRAPH_RUN | ✅ | 已实现 |
| C-5 | nsub 生成规则 | 💬 | `KIND 徽章 · nodeId` 像素级截断（0905 已修超框）；长期语义文案随 P1 图定义的 `label` 字段下发（节点副标改用定义层 label，如「参数提取」） |
| C-6 | gseg 后 ESC 补层 | 📌 | 随 P2-2（gseg）实现时补 ESC 层 3，规格 §7.2 已预留 |
| C-7 | 精简+图视图组合 | ✅ | 已按 demo setPreset 实现（lean=pane 随树宽） |
| C-8 | （新增）结构树 HTTP/DB 噪声 | ⏳ | **建议**：P0-4「业务步骤过滤」开关（结构列头一键折叠系统 span），随整合方案 P0 实施 |

## D. 工程与流程

| # | 问题 | 状态 | 建议解决方案 |
|---|---|---|---|
| D-1 | 根级 playwright.config.js 双配置 | 💬 | 维持；两份配置同步维护已写入注释 |
| D-2 | e2e-metrics-monitor 7/9 既有失败（目录 78→31） | 📌 | **建议**：由指标展示配置负责人更新该 spec 断言（78→31 或改为读 catalog 数量动态断言，后者免维护） |
| D-3 | trace:open 断链 | ✅ | 已接通 |
| D-4 | 旧 TraceDetailModal 删除 | ✅ | 已完成 |
| D-5 | 规格回写义务 | ⏳ | **建议**：方案定稿后统一回写规格 v2.1，待回写清单：①行高 27px（C-1）；②lean=pane 随树宽（C-7）；③E2E 首响=RUN-003 口径（B-2）；④输入页签 SYSTEM/CONTEXT 分区（E-1）；⑤结构树宽度自适应与灰显语义（0905 修复）；⑥mt 页签结构（§6.2） |
| D-6 | RUN-003 精确值需 Agent 重启 | 📌 | **建议**：后端已生效；Agent 在下次部署窗口重启（重启后新 trace 的 `llm.first_token_time` 未打码，e2eFirstMs 正常计算；历史 trace 保持回退 ttftMs） |
| D-7 | 重路由 spanId 重复 | ✅ | 已去重 |
| D-8 | graph 回放顺序 | ✅ | 已按起点时序排序 |
| D-9 | （新增）并行工作流共存 | 💬 | 仓库存在指标展示配置工作流的未提交改动；本工作流提交时按文件名单精确 add（已执行两次核对） |

## E. 内容增强

| # | 问题 | 状态 | 建议解决方案 |
|---|---|---|---|
| E-1 | 输入页签 SYSTEM/CONTEXT/当前输入分区 | ✅ | 已实现 |
| E-2 | 记忆消息无来源标记 | 📌 | **建议**：Agent 在 MemorySessionManager 注入消息时加来源前缀（`[MEMORY]`）或消息属性标记，`promptToText` 词典同步；前端解析器加 `MEMORY` role → CONTEXT 区内独立「记忆」子分组（前端已预留扩展点，0.5d） |
| E-3 | （新增）"空壳" GRAPH_NODE 观察项 | 💬 | 实测 39 条含图 trace：34 个节点原子调用正确挂载，58 个空壳多为本质无子调用（paramRouter 3ms、中断流程末节点）——父子传播正常；若后续发现"语义上应有子调用却为空"的节点，再核查 `GraphTraceLifecycleListener` 的 Context 传播（Grok 提出的风险点，暂不立项） |
