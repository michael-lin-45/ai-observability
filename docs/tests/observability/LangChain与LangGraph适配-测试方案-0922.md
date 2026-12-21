# LangChain 与 LangGraph 适配 · 测试方案（二期）

> **WP-10.2 入口更新**　原适配器目录单独承担商城全部检查的描述已失效。按[测试入口](../../../scripts/split/README.md)分别运行 P-langchain、A-langchain 和 joint.py --mall。业务图的真实 Runnable、推荐、Send 和恢复转入 demo/credit-mall-langchain/tests/test_graph.py，适配器保留真实 SDK 回调计时。禁用业务链和实际图路由发布由联合入口验证。 原案编号和实链路判据不变。

| 项 | 值 |
|---|---|
| 文档类型 | 测试方案（`docs/tests/observability/`） |
| 版本 | v1.2 / 2026-10-03（保留 2026-09-22 基线；v1.2 同步 `57/58 v1.2` 版本复核） |
| 被测设计 | `57`（总体）+ `58`（详设）+ 一期交付的 T0 能力（`55`/`56`） |
| 用例清单 | 同目录 `LangChain与LangGraph适配-测试用例-0922.md`（**140 条 / 14 组**，达 `plan §6` ≥120 下限） |
| 对应计划 | `docs/plans/LangChain系与openJiuwen双框架适配实施计划-20260922.md` T1-T4、G-L1~G-L5 |
| 前置 | 一期 G1/G2 已过（多系统并存、profile 机制、台账、档④ 掩码、拆列与失败降级）。`57` §9 的 LC-Q1～Q4 **仍待批复**；未批复项按方案 §10 标「未执行」，不得当成已批 |
| 状态 | 已有 2026-09-22 离线契约报告及 2026-09-29 本地锁定 SDK 增量；**140 条未逐案准出**，Collector/平台/五页面 E2E 尚未验收 |

> 不预填"通过"。未跑项在报告中写"未执行 + 阻塞原因"，不得空缺、不得以"未覆盖即通过"处理。

---

## 1. 测试目标

| # | 目标 | 判据 |
|---|---|---|
| T-1 | **补齐 LangChain 缺失的三条通道**（metrics / session / logs） | 三处同一 `traceId` 可互跳；指标全部有目录身份 |
| T-2 | **同源互证**：recorder 指标 vs span 属性派生值 | 逐指标数值相等，容差 0；不翻倍（`58 §G-1`） |
| T-3 | **拓扑两路合流**：静态骨架 ⊕ 实测节点 | 5 种路径形态逐条对上；不可判处诚实标注 |
| T-4 | **档④ 双向正确** | PII 4 类无残留 **且** 正文/姓名/19 位数字不被误处理 |
| T-5 | **不污染一期** | openJiuwen 与 LangChain 同库并存互不串；96 条目录存量口径无损 |
| T-6 | **诚实缺数** | `RUN-004`、`AGT-016~018`、无明细时的 `RUN-013/015` 为 `NOT_IMPLEMENTED`/`WAITING_*`，无 0 值卡片 |

## 2. 环境

| 组件 | 版本/来源 | 备注 |
|---|---|---|
| LangChain 系 | `requirements.lock`：langgraph 1.2.9 / langsmith 0.13.0 / langchain-core 1.6.4 | 当前锁只含这三个直接依赖；历史轮曾取证 langsmith 0.9.8，但它不是本轮运行版本；与 profile `requires_versions` 一致（CFG-09 断言）。★2026-10-03 复核（`57 §9 LC-Q5`）：上游最新 1.2.12 / 0.14.4 / 1.6.5，**本轮不升**；0.14.x 因 OTel 导出连续变更（prompt/completion JSON 字符串化）须作独立升级探针，探针须加"0.14 序列化兼容"专项（`58 §H DD-L12`）并重跑 G-L2 + MAP 组 |
| 载体 | `demo/credit-mall-langchain/graph_app.py`（主版）+ `chain_app.py`（真实 `RunnableSequence` 对照） | 本地 SDK 可跑条件边/`Send`/interrupt/子图；RAG 因 LC-Q2 未批复不接，8 个 `credit_*` 事件仅字典未映射，不等于业务通道通过 |
| 双模 | `FAKE_LLM=1` 离线确定性；`=0` 真模型 | **两轨都必须跑**，各覆盖用例见 §7 |
| 平台 | 一期已交付形态（`55`/`56`） | Collector 0.156.0 / Prometheus 3.14 / H2(MySQL 模式) / Redis db6 |
| 注册 | `obs_system` 一行（`resource_service_names=["credit-mall-lc-agent"]`）+ `obs_system_producer` + `langchain-v1.yaml` | 缺任一 ⇒ 全落 `UNKNOWN`（CFG-03 反向用例） |
| 敏感串 | 复用 `test/observability/fixtures/redaction-canary.json` 并扩 LangChain 通道 | 4 类 PII |

## 3. 分层

| 层 | 手法 | 说明 |
|---|---|---|
| L1 单元（Python） | recorder 计数/token 跳过逻辑、repr 解析、HITL 关联器、拓扑 revision；**必须另跑锁定 SDK 的真实 `get_graph(xray=True)`、`Command(resume)`、并发 `Send` 与纯 LangChain Runnable**，不可用源码 AST 断言代替 | `adapters/langchain-py/tests/test_contracts.py` + `test_live_langgraph.py`；后者缺 SDK 时 skip 不构成通过 |
| L2 单元（Java） | profile 加载校验（`reject` 键、forbidden 冲突）、`GraphTopologyPort` upsert | 复用 `56 §B4` 用例族 |
| L3 接口 | `/api/v1/sessions/events`、业务事件入口、`/v1/*` 与 `/api/v1/*` 双 OTLP 入口 | LangSmith 是 proto-http，验证我方入口兼容 |
| L4 E2E | Demo → Collector → 中台 → 现有总览/指标/会话/链路/日志五页面 | Playwright + 剧本；L1 通过不替代本层 |
| L5 对账 | recorder ↔ span 属性 ↔ 我方 `metric_fact` 三方逐指标比对 | 主证据，产出矩阵 CSV |
| L6 回归 | 一期双系统 + 96 条目录 + 既有 E2E | 防互相打坏 |

## 4. 关键测试数据与已知不确定项

- **PL-1（必须先实测再定案）**：fake LLM 是否产 `usage_metadata`。首日实测并写入本节；若否 → token 组（MET-04~07）**只跑真模轨**，报告写"离线未覆盖"，**不得**用 fake 轨产 0 值冒充通过。
- **5 种路径形态样本**：顺序 / 条件边（积分足与不足两条）/ `Send` 扇出（3 商品并行）/ `interrupt` 中断-恢复 / 子图嵌套。每种至少 3 次重复以覆盖并发先后不可判定情形。
- **canary**：每条正文含 1 个手机号 + 1 个卡号 + 1 个 19 位订单号 + 1 个姓名（后者两个必须**不被掩**）。
- **拓扑过近似样本**：锁定版真实 `get_graph(xray=True).to_json()` 只有 `conditional=true`，不含源 `path_map`；发布清单必须显式给 `conditional_routes` 并逐边比对。故意删一路或声明错误 target，断言 `ConditionalEdgeUndeclared`（LC9），不可从节点顺序推断已走路径。

## 5. 量化判据

| # | 判据 | 阈值 |
|---|---|---|
| Q1 同源互证 | recorder ↔ span 派生 ↔ `metric_fact` | 差异 0；`operation.count` 增量 == LLM span 数 |
| Q2 会话隔离 | 两用户各 3 轮 | 2 session / 6 turn；**不得并成 1**（LC3） |
| Q3 HITL | 中断-恢复 | 恢复轮 `resume_of_graph_run_id` 指回被中断轮；`(graph_run_id, task_id)` 去重不误判 |
| Q4 拓扑 | 5 形态 | 骨架 ∩ 实测逐条对上；PULL 边显示"来源未采集"；同 step 并列 |
| Q5 档④ | 4 类 PII × 通道 | 明文残留 0；正文/姓名/订单号误处理 0 |
| Q6 准入 | `metric_id IS NULL` 业务入库 | 0；`UNMAPPED` 名单与设计清单一一对应 |
| Q7 缺数诚实 | 不可得指标 | 100% 显示徽标与原因，0 值卡片数 = 0 |
| Q8 不串系统 | 双系统查询 | 各系统结果集互斥且计数与来源侧一致 |
| Q9 存量 | 96 条目录 + 既有 E2E | 无损、全绿 |
| Q10 丢样 | 压测 500 span + 2000 点/请求 | 无静默丢弃；队列打满必须产出丢弃计数（LC6） |

## 5A. 与 `60` §12 验收口径的映射（**不另起一套判据**）

`60` §12 已给出四功能跨框架验收口径，本方案与其关系是**细化而非另立**：

| `60` §12 | 本方案判据 | 用例组 |
|---|---|---|
| V-屏 | Q5/Q7 + REG-07（每 `system_key` 的 13 张主卡，不可亮者非 0） | TC-REG、TC-MET |
| V-指标 | Q1 同源互证 + Q6 准入（LangChain 侧对应"recorder ↔ span ↔ `metric_fact` 三方一致"） | TC-MET、TC-ADM |
| V-回放 | Q2 会话隔离 + Q5 档④（正文可见、PII 掩码） | TC-SES、TC-SEC |
| V-树与瀑布 | Q4 + TRC-11/12（kind 与工具键改造；并发不画串行） | TC-TRC |
| V-路径 | Q4 拓扑五形态 + TOP-06（`path_map` 断言）+ TOP-09（PULL 边诚实标注） | TC-TOP |
| V-页签 | REG-08（五页签 + 事件页空态不编造） | TC-REG |
| V-日志 | Q1 + LOG-01~06（log 通道未通前为空态） | TC-LOG |
| V-隔离 | Q8 双系统不串数 | TC-DUAL |
| V-洞察 | REG-09（本期不测新规则，只要求旧页不坏） | TC-REG |

> 结论口径统一引用 `60` §12 的编号（V-*），本方案 Q1-Q10 只是其在 LangChain 侧的可执行化；测试报告同时标注两套编号，避免出现"两套验收各说各话"。

## 6. 缺陷分级

| 级别 | 定义 |
|---|---|
| **P0** | 指标翻倍或缺半；会话并成一个；PII 明文入库 **或** 正文被过度删除；两系统串数；不可得指标显示为 0 |
| P1 | 拓扑形态对不上；HITL 未串联；repr 解析崩溃；队列丢弃无告警；profile 校验未拦住错误配置 |
| P2 | 徽标文案、悬浮提示、性能在阈值边缘 |

**返工规则**：P0/P1 修复后**重跑该组全量**，不接受只回归失败用例。

## 7. 双轨覆盖约定

| 组 | fake 轨 | 真模轨 |
|---|---|---|
| CFG / MAP / TRC / TOP / SEC / ADM / DUAL / NEG / REG | ✅ 必跑（CI 门禁） | 抽样 |
| MET-04~07（token）、PRF（时延分布与并发） | 结构断言可跑，**数值断言不跑** | ✅ 必跑 |
| HITL 恢复轮 | ✅ | ✅ |

> 目的：既让 CI 离线可跑，又不给"token=0 假通过"留通道（`plan §11 PL-1`）。

## 8. 执行纪律与产物

1. 每轮跑测前恢复 H2 基线备份；脚本入 `scripts/`，产物入 `tmp/test/`（gitignore）。
2. 原始响应、失败截图、对账 CSV → `tmp/test/`；报告点名的证据再拷进 `docs/tests/observability/…/evidence/`。
3. 可复跑脚本与夹具入 `test/observability/langchain/`（含 `requirements.lock` 与 canary 生成器）。
4. 每条用例记录：三包版本、`semantic_mapping_version`、`catalog_version`、`profile` 名、实际结果、证据路径。
5. 报告中逐条标注双轨覆盖情况；未跑项写"未执行"并说明阻塞（如真模型额度未到位）。

## 9. 工作量

| 阶段 | 内容 | pd |
|---|---|---|
| 准备 | 双轨 harness、对账三方脚本、canary 扩展、拓扑基线快照 | 5-7 |
| L1-L2 | 单元与契约（约 70 条） | 7-9 |
| L3-L4 | 接口 + E2E + 前端（约 45 条） | 7-10 |
| L5 | 三方对账与偏差归因 | 4-6 |
| L6 | 双系统回归与存量无损 | 2-3 |
| 报告 | 汇总、缺陷跟踪、复验 | 3-5 |
| **合计** | | **28-40** |

## 10. 阻塞项

| # | 阻塞 | 归属 |
|---|---|---|
| BL-LC1 | 一期 T0（G1/G2）未交付 | 等待一期 |
| BL-LC2 | `DD-L1`：`ai.agent.model.call.count` 目录 ID 未登记 ⇒ `MAP-*` 中该指标用例只能标"未执行" | 一期目录发布 |
| BL-LC3 | 真模型额度/网关未就绪 ⇒ 真模轨（token、时延分布）不可跑 | 等待环境 |
| BL-LC4 | RBAC 未闭环（G-SEC）⇒ 系统切换器权限类用例（DUAL-07/08）不执行 | 等待主人 |
| BL-LC5 | `57 §9 LC-Q4` 未拍板 ⇒ Server 模式（`lg_api_*`、`/assistants/{id}/graph`）不测 | 等待拍板 |
