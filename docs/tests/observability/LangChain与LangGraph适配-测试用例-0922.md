# LangChain 与 LangGraph 适配 · 测试用例（二期）

| 项 | 值 |
|---|---|
| 配套 | 方案 `LangChain与LangGraph适配-测试方案-0922.md` · 设计 `57`/`58` |
| 规模 | **140 条 / 14 组**；在原稿 137 条上增加 MET-15、TRC-13、TRC-14 |
| 约定 | 「预期」即判据；**禁止用"无异常"替代具体断言**。双轨覆盖见方案 §7（token/时延类数值断言只跑真模轨） |
| 状态 | 未执行 |

---

## 一、配置与版本锁（TC-CFG）

| ID | 前置 | 步骤 | 预期 | 级 |
|---|---|---|---|---|
| CFG-01 | `BANK_LC_ENABLED=false` | 跑 Demo 一条完整链 | 回调与 sink 全 no-op；无指标、无会话事件；**业务照常成功** | P0 |
| CFG-02 | 三包按 `requirements.lock` 安装 | 启动 + 跑一轮 | 启动日志打印三包实际版本，与 lock 一致 | P1 |
| CFG-03 | **未注册** `obs_system`（缺 `credit-mall-lc-agent`） | 发一轮数据 | 全部落 `system_key='UNKNOWN'` 且台账 `UNREGISTERED_SYSTEM` 计数 +1；**0 条**进入其他系统 | P0 |
| CFG-04 | `LANGSMITH_TRACING_MODE=otel` | 抓 Collector 入口 | 只见 OTLP traces；无 langsmith 上报（说明模式生效） | P1 |
| CFG-05 | 部署清单里写 legacy 键（`LANGSMITH_OTEL_ENABLED`） | 启动 | 部署校验脚本报失败（新键唯一，legacy 键禁用） | P2 |
| CFG-06 | 不设 `LANGSMITH_TRACING_SAMPLING_RATE` | 跑 200 条 | 200 条 trace 全到（默认 100%）；清单仍显式写 1.0 并断言 | P0 |
| CFG-07 | `LANGSMITH_HIDE_INPUTS=true`（误配） | 跑一轮 | 正文为空 ⇒ **判缺陷**（档④ 要求保留）；健康检查/报告须显示该键被禁 | P1 |
| CFG-08 | `OTEL_SERVICE_NAME` 与注册值不一致 | 发数据 | 落 `UNKNOWN`（不猜测归属，I-1） | P1 |
| CFG-09 | 改 `requirements.lock` 使其不满足 profile `requires_versions` | 启动 | **启动失败**并指出不满足项 | P1 |
| CFG-10 | `BANK_LC_INGEST_TOKEN` 缺失 | 跑一轮 | sink 失败关闭 + 显式告警，不静默丢弃；业务不受影响 | P2 |

## 二、指标 recorder（TC-MET）

| ID | 前置 | 步骤 | 预期 | 级 |
|---|---|---|---|---|
| MET-01 | Demo 一次调用含 2 次 LLM | 读 `gen_ai.client.operation.count` 增量 | **恰为 2**（LangSmith 不产 metrics ⇒ 无翻倍；单记录方 LC7） | **P0** |
| MET-02 | 同一次调用 | span 数 vs 指标计数交叉核验 | 两者相等（同源互证 Q1） | **P0** |
| MET-03 | LLM 抛错（超时） | 检查 error 计数与 duration | `error.count` +1 且带 `error.type`；duration 仍入库（不因错误漏点） | P0 |
| MET-04 | **真模轨** | 一次真实调用 | `RUN-011`/`RUN-012` 数值 == span 属性 `gen_ai.usage.input_tokens`/`output_tokens` 聚合值 | **P0** |
| MET-05 | 同上 | 模型返回 cache/reasoning 明细时 | 明细作为 `gen_ai.token.type` 子维度入库，不合并进 input/output | P1 |
| MET-06 | **fake 轨**（无 usage） | 跑一轮 | recorder **不产 0 值点**，改记 `metric_observation_skipped(reason=usage_missing)`；UI 该指标显示 `WAITING_SOURCE`，**不得显示 0**（PL-1 + I-4） | **P0** |
| MET-07 | 同上 | 检查 CI 断言规则 | fake 轨若产出 token 数值断言 ⇒ CI 失败（防假绿） | P1 |
| MET-08 | 工具成功 + 工具失败各 1 | 检查 `AGT-020/021/022` | 三族数值与 span 一致；失败项带 `gen_ai.tool.name` | P0 |
| MET-09 | 配置字典里的业务事件各触发 1 次 | 查映射 | 事件有目录身份，或在未登记时进 `UNMAPPED` 台账。**0 条**写成 `BUS-012` / `USG-001` / `QLT-*` | P0 |
| MET-15 | recorder 导出时长直方图，单位秒 | 查大屏 RUN-005 与 `metric_fact` | 展示为毫秒量级的耗时，**不得出现 1000 倍**（1.2 秒显示成 1.2 或 1200000 都算失败）。只进 `metric_fact`、大屏仍空 ⇒ 记缺陷（recording rule 未绑定） | **P0** |
| MET-10 | 标签基数 | 放开箱维度（如把 `node` 全量塞标签） | recorder 侧丢弃 + 告警；`MAX_QUERY_TAGS=8`/`MAX_TAG_VALUE_LENGTH=128` 不被突破 | P1 |
| MET-11 | 未登记目录 ID 的指标名 | 启动 | profile 加载失败（引用不存在 ID） | P1 |
| MET-12 | 成本价表缺失某模型 | 触发调用 | 成本指标 `WAITING_EXTERNAL`，不以 0 计价；有告警日志 | P2 |
| MET-13 | 15s 导出周期 | 连续 100 次调用后查 `metric_fact` | 无丢点；累计 == 100 | P0 |
| MET-14 | `ai.agent.model.call.count` 一期未登记（BL-LC2） | 跑该用例 | 允许标"未执行/阻塞"，**不得**用近似 ID 顶替 | P2 |

## 三、映射 profile 与 repr 解析（TC-MAP）

| ID | 前置 | 步骤 | 预期 | 级 |
|---|---|---|---|---|
| MAP-01 | 含 `langsmith.metadata.*` 前缀的属性 | 归一后查询 | 前缀剥离生效，命中我方逻辑键（provider/model/session/user/turn） | P0 |
| MAP-02 | 同时带 `gen_ai.system` 与 `gen_ai.provider.name` | 归一 | 两者都映射到 `provider`；值冲突时按 profile 规则处理并告警，不静默取一 | P1 |
| MAP-03 | `langgraph_triggers` 值 `"('branch:to:node_b',)"` | 解析 | 得到 `["branch:to:node_b"]`（**不走 `json.loads`**，LC4） | **P0** |
| MAP-04 | `langgraph_path` 值 `"('__pregel_pull__','node_a')"` | 解析 | 得到两段元组；能判出 PULL/PUSH 类型 | P0 |
| MAP-05 | 构造非法 repr（缺引号） | 解析 | 回落原字符串 + 记 `VALUE_FORMAT_FALLBACK`；**不抛异常、不中断摄入** | P1 |
| MAP-06 | profile 内 `forbidden_metrics: [RUN-004]` 且 `match_rules` 也映射 RUN-004 | 启动 | 加载失败（自相矛盾） | P1 |
| MAP-07 | `alias_groups.session.reject` 含 `langsmith.trace.session_id` | 启动 | 若有人把它配成 session 来源 → 加载失败（LC3 硬拒） | **P0** |
| MAP-08 | 纯 LangChain 版（无 LangGraph） | 查询节点级视图 | L1 视图 `NOT_IMPLEMENTED`，提示"该来源无节点元数据"；L0/L2 正常 | P0 |
| MAP-09 | LangGraph 版同一次请求 | 查询 | 5 个键全部可见（step/node/triggers/path/checkpoint_ns） | P1 |
| MAP-10 | 未映射指标名（如 `langchain.foo.count`） | 摄入 | 落台账 `UNMAPPED`，业务入库侧无脏数据 | P0 |
| MAP-11 | profile 热改（运行时编辑 YAML） | 查询 | **不生效**（C-3 不发版不生效）；日志无 reload | P2 |
| MAP-12 | `semantic_mapping_version` | 查健康端点与任一指标响应 `meta` | 两处可见且一致 | P2 |

## 四、会话与身份（TC-SES）

| ID | 前置 | 步骤 | 预期 | 级 |
|---|---|---|---|---|
| SES-01 | 两用户各 3 轮（`metadata` 带 session/user/turn） | 打开会话回放 | 恰 2 session / 6 turn | **P0** |
| SES-02 | 故意不设 `config.metadata.session_id`，仅靠 LangSmith project | 查源端事件/告警与平台会话 | **不得**把 project 当 session，也不得把多个无身份轮次发成同一个 `UNKNOWN` 会话；拒发并记可见告警/台账，不得伪造业务 session。🚫 历史预期“落 `UNKNOWN` 会话并计数”作废（2026-09-29，对齐 `00` I-4） | **P0** |
| SES-03 | 同一 session 乱序到达（turn3 先于 turn2） | 回放 | 序号可重放不乱；冲突进 `SEQUENCE_CONFLICT` 隔离不覆盖 | P1 |
| SES-04 | 同 `event_id` 重发 | 摄入 | 幂等，无重复轮次 | P0 |
| SES-05 | 15 字段 snake_case 契约 | 抓包比对 DTO | 字段名与类型逐一对齐（不新增必传字段） | P1 |
| SES-06 | 超长 `safe_projection` | 摄入 | 进 quarantine/DEAD 不重投，不阻塞后续 | P1 |
| SES-07 | 身份字段 | 查 span 与会话 | 用户为**稳定哈希**（同用户两次相同），可筛选下钻 | P0 |
| SES-08 | 双 `session_id` 来源（`gen_ai.conversation.id` 与 `langsmith.metadata.session_id`） | 查询 | 按 profile 优先级取值且结果一致无歧义 | P1 |
| SES-09 | 中台停机 60s 后恢复 | 继续跑 | 本地队列补投成功、序号不重号、无 DEAD | P1 |
| SES-10 | 并发 20 会话 | 回放 | 会话不串轮次；`trace_id` 不交叉（跨请求串号是本仓历史缺陷类型） | **P0** |
| SES-11 | `graph_id` 缺省（子图内） | 摄入 | 不抛错；`graph_id` 取所属图名或 `assistant_id` | P2 |
| SES-12 | 事件与 trace 关联 | 从会话跳链路 | 每轮可跳到对应 traceId | P1 |

## 五、HITL 中断与恢复（TC-HIT）

| ID | 前置 | 步骤 | 预期 | 级 |
|---|---|---|---|---|
| HIT-01 | `interrupt()` 触发 | 检查事件 | 产生 `TURN_COMPLETED`（挂起态）并记录 `(thread_id, checkpoint_ns, graph_run_id)` 映射 | P0 |
| HIT-02 | `Command(resume=...)` 恢复 | 查新 run | 新 run 有**新 traceId**（LangGraph 行为，非缺陷），且 `resume_of_graph_run_id` 指回被中断轮 | **P0** |
| HIT-03 | 回放页 | 点击跳转 | 可从恢复轮跳回被中断轮（跨 trace 关联可用） | P0 |
| HIT-04 | 恢复后重跑同一节点 | 检查 `task_id` | `task_id` 与中断前**相同**（确定性哈希）；去重键为 `(graph_run_id, task_id)` ⇒ 不误判为重复事件 | **P0** |
| HIT-05 | 恢复映射表丢失（清 sqlite） | 跑恢复 | 降级为"独立会话轮"，**不抛错**，并记告警 | P1 |
| HIT-06 | 同一 thread 连续两次中断-恢复 | 查询 | 链路按 resume 指针可串成一条会话时间线 | P1 |
| HIT-07 | 指标侧 | 核对 HITL 场景计数 | LLM 调用数只计真实发生的调用，不因重跑同一节点翻倍 | **P0** |
| HIT-08 | 会话事件 `sequence` | 中断-恢复全程 | 序号单调、无空洞、无重复 | P1 |

## 六、链路视图与层级（TC-TRC）

| ID | 前置 | 步骤 | 预期 | 级 |
|---|---|---|---|---|
| TRC-01 | LangGraph 一次完整请求 | 打开链路详情 | 根 span 为图执行，子层为 node → chat/tool | P0 |
| TRC-02 | 子图嵌套场景 | 检查层级 | 层级按 `checkpoint_ns` 的 `\|` 分层判定，**不依赖 span parent**（LC5） | **P0** |
| TRC-03 | 人为丢弃父 span（模拟 stale 回收） | 查询 | 子 span 仍归到正确层级或标"孤儿 span 计数 +1"，不静默错挂 | P1 |
| TRC-04 | 同一超步 3 个并行节点 | 渲染 | **并列展示**；不得按开始时间画成串行（I-4） | **P0** |
| TRC-05 | span 时长 | 与指标比对 | 时长来自 span start/end，与 `RUN-005` 分布一致（±分位算法容差内） | P1 |
| TRC-06 | TTFT | 查看详情 | 显示"本来源不可得（`new_token` 事件被导出器过滤）"，**不显示 0/不显示估算** | P0 |
| TRC-07 | 属性面板 | 检查 LangGraph 分组 | 5 键以列表形态呈现（非裸 repr 字符串） | P2 |
| TRC-08 | 正文页 | 打开内容 | 原文可见，仅 PII 段掩码（档④） | **P0** |
| TRC-09 | 错误 span | 检查 | `StatusCode.ERROR` + exception event 可见；错误分类落 `error.type` | P1 |
| TRC-10 | 双入口 | 分别经 `/api/v1/*` 与 `/v1/*` 注入 | 行为一致（LangSmith proto-http 被 Collector 正确转 JSON 到后端） | P1 |
| **TRC-11** | kind 判定（`58` §D-0） | 含 tool 与 agent 的请求，另加一条健康检查 span | 工具与 Agent **出现在瀑布上**。健康检查等未识别 kind **不进瀑布**，结构树上标「类型未识别」，不从树上消失 | **P0** |
| **TRC-12** | 工具键 | span 上只有 `gen_ai.tool.name` | 工具名取到；结构树不是 `other` | **P0** |
| **TRC-13** | 输入页（`60` §0 N6） | span 只有 JSON 形态的 `gen_ai.input.messages`，没有 `[USER]` 行 | 输入页能分出角色或至少展示这段 JSON。不得空白，也不得只显示「无可展示」 | **P0** |
| **TRC-14** | 用量页 | span 只有 `gen_ai.usage.input_tokens` / `output_tokens`，没有 `ai.token.*` | 用量页数字与属性一致，不得全空 | **P0** |

## 七、拓扑两路合流（TC-TOP）

| ID | 前置 | 步骤 | 预期 | 级 |
|---|---|---|---|---|
| TOP-01 | 启动时上报 `get_graph(xray=True).to_json()` | 查 `graph_topology` | 节点/边齐全，条件边 `conditional=true`；`revision` 单调 | P0 |
| TOP-02 | 顺序形态请求 | 合流结果 | 实线路径 = 声明边的子集，无"来源未采集"标记 | P0 |
| TOP-03 | 条件边（积分足） | 合流 | 走的那条实线；未走的那条淡灰；**源节点靠骨架推断并明确标注推断来源** | **P0** |
| TOP-04 | `Send` 扇出 3 商品 | 合流 | 三条动态边**由 trace 直接判出**（PUSH 内嵌生产者路径），非推断 | **P0** |
| TOP-05 | 子图 | 合流 | `xray=True` 展开后子图节点可见，层级正确 | P1 |
| TOP-06 | 未写 `path_map` 的条件边 | 上报 | `assert_all_conditional_edges_declared` **抛错**、发布失败（LC9） | **P0** |
| TOP-07 | 上报两次（图未变） | 查询 | `revision` 幂等，不产生重复拓扑行 | P1 |
| TOP-08 | 拓扑缺失（未上报） | 打开路径图 | 降级为"仅实测节点序列"视图 + 显式提示，不空白不报错 | P1 |
| TOP-09 | PULL 边无源节点 | 展示 | 该边显示"来源未采集"而非伪造指向 | **P0** |
| TOP-10 | Server 模式（`BANK_LC_TOPOLOGY_MODE=server_api`，BL-LC5 未批） | — | 标"未执行/阻塞"，不得以 static_api 结果顶替 | P2 |
| TOP-11 | 拓扑与实测节点矛盾（图说 A→B，实测只到 A） | 合流 | 以实测为准标"未走"，并记差异告警，不静默二选一 | P1 |
| TOP-12 | `graph_id` 与 Demo 版本 | 核对 | 每次发布带版本，前端显示所用拓扑版本 | P2 |

> **2026-09-29 执行层补充，不新增用例/不改变 140 条基数**：TOP-01/TOP-05 先在锁定 SDK 上实跑 `build_app().get_graph(xray=True).to_json()`，再核 DB 与 UI；实际 JSON 不带 `path_map`，所以 TOP-06 同时覆盖显式 `conditional_routes` 缺失/目标不符的拒绝。HIT-02 的本地 `Command(resume)` 只证明运行时可恢复，仍须验证新 traceId、`resume_of_graph_run_id` 与回放跳转。SES-02 缺业务 `metadata.session_id` 时应拒发并告警，不得生成公共 `UNKNOWN` 会话；LangSmith project 键仍不可代替。只有载体本地测试通过时，上述完整用例都只能标「部分」。

## 八、档④ 双向内容策略（TC-SEC，全组 P0 为主）

| ID | 步骤 | 预期 | 级 |
|---|---|---|---|
| SEC-01 | 手机号注入 span 属性（正文键） | `138****5678`，无原文 | **P0** |
| SEC-02 | 身份证注入 | 前3后4，中间 `*` | **P0** |
| SEC-03 | 银行卡注入 | 前4后4（`56 §D0.1`），无原文 | **P0** |
| SEC-04 | API Key 注入 | 整体 `[REDACTED_KEY]` | **P0** |
| SEC-05 | 同上走 OTLP 日志正文 | 掩码后入库 | **P0** |
| SEC-06 | 走会话事件 `safe_projection` | 无 PII 原文 | **P0** |
| SEC-07 | **工具返回自由文本含卡号**（键名不含敏感词） | 值级扫描命中并掩码 | **P0** |
| SEC-08 | **绕过 Collector 直连 9090** | L-c 独立生效，掩码结果与过 Collector **完全一致**（规则同源） | **P0** |
| SEC-09 | Redis recent log 摘要通道 | 摘要为掩码后内容（不得留前 200 字符明文） | **P0** |
| SEC-10 | **反向：正文保留** | 不含 PII 的业务对话在 `gen_ai.input/output.messages`、`tool.call.result` **完整入库且 UI 原文可见** | **P0** |
| SEC-11 | **反向：非 PII 不处理** | 姓名、住址、邮箱原样保留 | **P0** |
| SEC-12 | **反向：数字串不误伤** | 19 位订单号/流水号/时间戳/金额不被掩（边界断言） | **P0** |

## 九、准入与台账（TC-ADM）

| ID | 步骤 | 预期 | 级 |
|---|---|---|---|
| ADM-01 | 全场景跑完后查 `metric_id IS NULL` 业务入库 | 0 行 | **P0** |
| ADM-02 | 未映射名 3 个 | 台账 3 行、`count_value` 与实际点数一致 | P0 |
| ADM-03 | 同一未映射名 1000 点 | 聚合为 1 行、`count_value=1000`（不逐点插行） | P0 |
| ADM-04 | LangChain 特有 instrument（如 `langchain.*`） | 全部可见于台账 top-N，不静默 | P1 |
| ADM-05 | instrument 类型与目录不符（COUNTER 发成 GAUGE） | `INSTRUMENT_MISMATCH` 台账 + 同批正常点照入 | P1 |
| ADM-06 | 目录状态为 `WAITING_*` 的指标被发来 | `NON_REALTIME_STATUS`，不落 `metric_fact` | P1 |
| ADM-07 | 台账 `detail` 含敏感值检查 | 用带 PII 的未映射名触发拒收 ⇒ `detail`/`sample_hash` **不含原值** | **P0** |
| ADM-08 | 台账不阻塞摄入 | 台账库写入失败时业务指标仍入库，仅告警 | P1 |

## 十、日志通道（TC-LOG）

| ID | 步骤 | 预期 | 级 |
|---|---|---|---|
| LOG-01 | 应用侧 OTLP logs 发到 Collector | 中台 `logs` 有记录且带 `trace_id`/`span_id` | P0 |
| LOG-02 | 从日志跳 trace | 可跳到对应链路 | P1 |
| LOG-03 | 关闭 logs 通道（降级方案） | 由 `exception` event 派生的错误条目存在且标"派生"，相关指标 `WAITING_SOURCE` | P1 |
| LOG-04 | 日志正文含 PII | 掩码后入库 | **P0** |
| LOG-05 | 级别归一 | `severity` → 我方 level 一致（无未映射级别静默丢弃） | P2 |
| LOG-06 | LangGraph Server `lg_api_*`（未拍板 BL-LC5） | 未执行；若接入必须单列命名空间、不进业务大屏 | P2 |

## 十一、双系统并存（TC-DUAL）

| ID | 步骤 | 预期 | 级 |
|---|---|---|---|
| DUAL-01 | openJiuwen 与 LangChain 同时灌一轮 | 两系统数据按 `system_key` 完全隔离 | **P0** |
| DUAL-02 | 两系统发同指标同窗口同值 | `metric_fact` 得 2 行（复合唯一键），互不覆盖 | **P0** |
| DUAL-03 | 不带 `systemKey` 查询 | 返回两系统合并且每行带归属；与带 key 查询结果并集一致 | P0 |
| DUAL-04 | `deployment.environment.name` | 两系统各保留自身值，无一方被覆写为 `demo` | **P0** |
| DUAL-05 | Redis 缓存 | key 含 systemKey，两系统不串缓存 | P1 |
| DUAL-06 | 目录版本 | 两系统默认同版本；`catalog_version` 在响应中可见 | P2 |
| DUAL-07 | 权限隔离（无权用户访问他系统） | **本期未执行**（BL-LC4，G-SEC） | P1 |
| DUAL-08 | 前端系统切换器 | **本期未执行**（同上）；后端 API 层覆盖即可 | P2 |

## 十二、性能与丢样（TC-PRF）

| ID | 步骤 | 预期 | 级 |
|---|---|---|---|
| PRF-01 | 500 span + 2000 指标点/请求，连压 10 分钟 | 端到端无静默丢弃；`parsed/failed/partial` 与实际一致 | P1 |
| PRF-02 | 调小 `max_queue_size` 逼溢出 | **产出丢弃计数并告警**，不得静默（LC6） | **P0** |
| PRF-03 | recorder 开启 vs 关闭 | 业务请求耗时增幅 ≤15%（真模轨测） | P1 |
| PRF-04 | 导出周期 15s | 指标可见延迟 ≤20s 且稳定 | P2 |
| PRF-05 | 时延分布 | 真模轨下 P50/P95 与手测同量级（无 1000× 级异常，`SpanDurationNormalizer` 不误伤） | P1 |
| PRF-06 | 20 并发会话 | 无 traceId 交叉、无 span 丢失 | P1 |

## 十三、负向与容错（TC-NEG）

| ID | 步骤 | 预期 | 级 |
|---|---|---|---|
| NEG-01 | Collector 停机 60s | Demo 业务正常；遥测有界丢失并有告警；恢复后不炸库 | P1 |
| NEG-02 | protobuf 直连 JSON-only 入口 | 返回 415 且日志原因明确（证明"必须经 Collector"可检出） | P2 |
| NEG-03 | 畸形 OTLP JSON | 逐条拒绝 + 台账，**不整批失败**（I-3） | P1 |
| NEG-04 | 单属性 >32K | 该 span 仍入库（拆列/CLOB），批次不失败 | P0 |
| NEG-05 | 事件属性被丢弃的现状 | 确认无旁路把事件属性写进 `attributes`（B-1 现状） | P1 |
| NEG-06 | profile 引用未知 ID | 启动失败（快速失败优于静默丢数据） | P1 |
| NEG-07 | `usage_metadata=None` 且 `token=0` 混淆 | 两者区分：`None` 跳过；真 0 才产点（防 PL-1 假绿） | **P0** |
| NEG-08 | LangSmith SDK 升级到未验证版本 | `requires_versions` 拦住或告警，不静默换语义 | P1 |

## 十四、存量回归（TC-REG）

| ID | 步骤 | 预期 | 级 |
|---|---|---|---|
| REG-01 | 一期 openJiuwen 用例全量复跑 | 全绿（新框架接入不得打坏旧框架） | **P0** |
| REG-02 | 96 条目录取数双跑 | 与 T0 基线一致，差异 0 | **P0** |
| REG-03 | 手机银行 Demo 全链 | 表现与接入前一致 | P0 |
| REG-04 | 前端 Vitest + Playwright 全量 | 全绿 | P1 |
| REG-05 | 发布门禁（`04 §8`） | collector `validate`、`promtool check`、canary 扫描、双 profile API 契约对比全过 | P1 |
| REG-06 | 不可得标注 | `NOT_IMPLEMENTED`/`WAITING_*` 无渲染为 0 的情况（跨两系统抽查） | P1 |
| **REG-07** | `60` V-屏：每个 `system_key` 的 **13 张主卡** | 可亮卡片集合与 `60` §3 一致；不可亮者显示状态而非 0 | **P0** |
| **REG-08** | `60` V-页签：五大页签逐一打开 | 五页签均可打开；**事件页在 B-1 关闭时是"未采集"空态而非编造内容** | P1 |
| **REG-09** | `60` V-洞察：本期不测洞察新规则 | 旧洞察页可打开、不因二期改动报错；无新增伪结论 | P2 |

---

## 附：用例统计与门禁映射

| 组 | 条数 | 关联门 |
|---|---:|---|
| TC-CFG | 10 | G-L1 |
| TC-MET | 15 | **G-L2（同源互证硬门）** |
| TC-MAP | 12 | G-L2 |
| TC-SES | 12 | G-L2 |
| TC-HIT | 8 | G-L2/G-L3 |
| TC-TRC | 14（kind、工具键、JSON 正文、usage token） | G-L3 |
| TC-TOP | 12 | **G-L3（拓扑合流硬门）** |
| TC-SEC | 12（4 类 PII × 通道 + 3 条反向，全组 P0） | **G-L4 = G2（合规硬门）** |
| TC-ADM | 8 | G-L2 |
| TC-LOG | 6 | G-L2 |
| TC-DUAL | 8 | **G-L5（不污染一期）** |
| TC-PRF | 6 | G-L5 |
| TC-NEG | 8 | G-L2/G-L5 |
| TC-REG | 9（含 `60` §12 的 V-屏 / V-页签 / V-洞察 三条） | G-L5 |
| **合计** | **140** | |

**准出**：P0 全绿 + G-L1~G-L5 全过 + Q1-Q10 量化判据达成 + 报告落 `docs/tests/observability/`（**状态不得预填"通过"**）。因 BL-LC2/LC3/LC4/LC5 未执行的用例（MET-14、TOP-10、LOG-06、DUAL-07/08 等）必须在报告逐条列名并写明阻塞归属；**真模轨未跑前，MET-04/05 与 PRF-03/05 不得判为通过**。
