# 手机银行助手迁移 openJiuwen：观测落地测试用例

日期：2026-09-21  
状态：待评审（未执行）  
配套：`手机银行助手迁移openJiuwen-观测测试方案-0921.md`（同目录）  
设计依据：`docs/specs/observability/design/51/52-...-0921.md`  
执行纪律：结果只填实测值；证据落 `tmp/test/`，报告引用的精选证据才提升到 `docs/tests/observability/evidence/`

优先级：**P0 = 阻塞交付**（含全部合规用例）、P1 = 阶段内必修、P2 = 记录排期

---

## 一、扩展装载（TC-EXT）

| ID | 前置 | 步骤 | 预期 | 级 |
|---|---|---|---|---|
| EXT-01 | `bank_obs/` 已置于 workspace extensions 目录 | 调 `RailManager.import_extension("<abs>/bank_obs")` | 返回成功；`list_extensions()` 含 `bank_obs`；`extensions_config.json` 落盘 | P1 |
| EXT-02 | EXT-01 通过 | `set_agent_instance(agent)` → `toggle_extension("bank_obs", True)` → `hot_reload_rail("bank_obs", True)` | 无异常；`get_registered_rail_names()` 含 `bank_obs`；实际执行了 `agent.register_rail(...)` | P0 |
| EXT-03 | 同上 | 发一次请求，dump span 属性 | 出现 `agent.layer`、`turn.id`；Resource 出现 `app.id`、`deployment.environment.name`（**值非 `demo`**） | P0 |
| **EXT-04** | 把 `rail.py` 里 `priority: int = 30` 改成 `priority = 30` | 重新 import + reload | **被识别为 50**（对方正则要求类型注解）⇒ 用例目的是固化这一陷阱；正式代码必须保留注解写法 | P1 |
| EXT-05 | 把类名改为 `BankGovernedHook`（不以 Rail 结尾） | 重新 import | `import_extension` 或装载**明确失败并给出可读错误**；业务进程不受影响 | P1 |
| EXT-06 | 文件夹名改为 `bank-obs`（含连字符） | 调 `import_extension` | 抛"必须是有效英文标识符"，不落盘 | P2 |
| EXT-07 | `BANK_OBS_ENABLED=false` | 发请求 | rail 与 sink 全 no-op；无治理属性；无会话事件；业务正常 | P1 |
| EXT-08 | provider 扩展已注册 | 检查 `init_providers` 走向 | 走扩展分支而非默认；`ProviderBundle` 通过对方类型与 Resource 冲突校验 | P1 |
| EXT-09 | 扩展未注册 | 启动 AgentServer | 回落对方默认 provider，业务与对方原生遥测均正常（**我方扩展缺失不得影响对方**） | P0 |
| EXT-10 | 我方回调已注册（namespace `bank.obs.governance`） | 检查执行顺序断言（仿对方 `validate_core_ordering()`） | 顺序为 core(0) → enrichment(OUTPUT=+100) → bank_obs；顺序错乱时**显式失败**而非静默 | P1 |

## 二、OTLP 链路（TC-OTLP）

| ID | 前置 | 步骤 | 预期 | 级 |
|---|---|---|---|---|
| OTLP-01 | G0 通过 | 跑剧本 S1 | collector 收到 traces/metrics/logs 三信号；中台 `spans`/`metric_fact`/`logs` 各有记录 | P0 |
| OTLP-02 | 同上 | 用同一 traceId 在三处查询 | 三处 traceId 一致，可互相跳转 | P0 |
| OTLP-03 | 对方 endpoint 误配为直连 `:9090/v1/traces`（protobuf） | 发请求 | **返回 415**，且我方日志有明确原因 ⇒ 证明"必须经 collector"这条约束可被检出 | P1 |
| OTLP-04 | 双角色环境 | 分别由 gateway 与 agentserver 触发请求 | **两侧都有数据**；缺一侧即判环境不合格 | P0 |
| OTLP-05 | `OTEL_ENABLED=false` | 发请求 | 无任何遥测；业务正常；我方页面显示"无数据"而非报错 | P1 |
| OTLP-06 | 检查 collector 配置 | 审阅生效配置 | **无 `debug` exporter**；无对方默认密钥；`encoding: json` 指向 9090 | P0 |

## 三、指标映射（TC-MAP）

| ID | 步骤 | 预期 | 级 |
|---|---|---|---|
| MAP-01 | 跑 S1，查 `gen_ai.client.token.usage` | 落 RUN-011（input）与 RUN-012（output），标签 `gen_ai.token.type` 保留 | P0 |
| MAP-02 | 查 `gen_ai.client.operation.duration` | 落 RUN-005，类型为 histogram，桶完整（**不得出现 SUMMARY 挤掉 HISTOGRAM**） | P0 |
| MAP-03 | 跑 S3 流式 | `gen_ai.client.token.first_token_duration` 落 RUN-004 | P0 |
| MAP-04 | 查 `jiuwenclaw.request.count` / `.error.count` / `.duration` | 分别落 REL-016 / REL-005 / REL-001 | P1 |
| MAP-05 | 触发工具调用与工具报错（S1/S5） | `gen_ai.tool.*` 三条落对应 AGT 新条目 | P1 |
| MAP-06 | 触发技能加载 | `gen_ai.skill.*` 落 AGT-016/017/018，**长期 WAITING_SOURCE 转为有数** | P1 |
| MAP-07 | 触发含 cache/reasoning 的模型调用 | token 子类按裁决落 RUN-011/012 的子维度，**不合并、不丢弃、不产生 null-ID** | P0 |
| MAP-08 | 查 `jiuwenclaw.session.*` 与 `queue.*` | 落库且可在告警规则中选用（会话卡死、队列深度） | P2 |
| MAP-09 | 统计 21 条 `METRIC_SPECS` 的最终归属 | ≥14 条可查；其余在字典页显示真实状态；**无任何一条"看起来有数其实是 0"** | P0 |

## 四、准入断言（TC-ADM）

| ID | 步骤 | 预期 | 级 |
|---|---|---|---|
| ADM-01 | 构造一个 catalog 已治理但 `resolveMetricId` 返回 null 的指标（如未登记的 token 子类） | **不入库**；`obs.metric.unmapped.count` +1；有 WARN 日志 | P0 |
| ADM-02 | 全量跑完后查库 | `SELECT COUNT(*) FROM metric_fact WHERE metric_id IS NULL` = **0** | P0 |
| ADM-03 | 携带 `ai.metric.id` 属性的 datapoint | 以显式 ID 为准，优先于名称推断 | P1 |
| ADM-04 | CI 检查 | 存在断言用例覆盖 ADM-02，防回归 | P1 |

## 五、脱敏与合规（TC-SEC）— 全组 P0

矩阵（**2026-09-22 随档④改版**，权威口径见 `55 §4.4` / `56 §D0.1`）：**4 类敏感个人信息**（身份证号 / 手机号 / 银行卡号 / API 密钥）× 4 通路（span 属性 / span 事件 / OTLP 日志正文 / 会话事件 `safe_projection`）= 16 组注入；**另加 3 组反向断言**（正文必须原文可见、姓名地址不被处理、19 位订单号不被误掩）。**其他内容一律不脱敏**是本档的硬要求，过度脱敏同样是缺陷。

| ID | 注入位置 | 断言 |
|---|---|---|
| SEC-01..05 | 银行卡号，分别注入 4 通路 + "工具返回自由文本" | 落库后 `spans.attributes`、`spans.events`、`logs.message`、`logs.attributes`、`sessions`/`session_turns` 相关列**均无原文**；掩码形态符合策略（如 `****1234`） |
| SEC-06..09 | 身份证 / 手机号 / API Key，各走 4 通路 | 同上（掩码形态符合 `56 §D0.1`：身份证前3后4、手机号前3后4、密钥整体 `[REDACTED_KEY]`） |
| SEC-10 | 卡号放在 `gen_ai.tool.result`（自由文本值，键名不含敏感词） | **必须被值级扫描命中并掩码** ⇒ 专项验证"只匹配键名"的老缺口已补 |
| **SEC-11** | **档④ 反向：不得误配成全量替换** | 部署清单必须 `OTEL_REDACT_PROMPTS=False`、`OTEL_REDACT_COMPLETIONS=False`、`OTEL_LOG_MESSAGES=True`；**若有人设为 true 即判缺陷**（对方 redact 是"全有或全无"，开了会把正文整体替换成 `[REDACTED]`，与档④冲突）；`gen_ai.input.messages.count`/`.total_length` 不受影响 |
| **SEC-12** | **档④ 主口径：正文保留 + PII 掩码** | 一条不含 PII 的正常业务对话，其 `gen_ai.input.messages`/`output.messages`/`tool.result`/`system_instructions` **完整入库并在链路详情内容页原文可见**；含 PII 的只有 PII 段被掩；`ai.io.prompt`/`ai.io.response` 已在 `redaction-policy-v1.yaml` 白名单且不被 `.*prompt.*` deny 命中；Collector 生效配置中**不存在**正文类 `delete_key` |
| SEC-13 | 事件通道现状确认 | ① 事件属性仍按现状被丢弃（`OtlpParserService:629-634` 只序列化 name+time），②`persist-span-events=false`；③Collector **不再有** `delete_matching_keys(span.events.attributes, …)` 之类档①语句 ⇒ 三者缺一即为配置漂移 |
| SEC-14 | 依赖默认值检查 | 部署清单显式写出 `OTEL_ENABLED`、`OTEL_EXPORTER_TYPE`、`OTEL_SERVICE_NAME`、`OTEL_SAMPLE_RATE=1.0` 与 `OTEL_LOG_MESSAGES`/`OTEL_REDACT_*` 的**档④取值**；**不存在依赖对方默认值的项** |
| SEC-15 | 密钥 | `BANK_OBS_ID_TOKEN_KEY` 两侧一致；报告与日志中不出现密钥值 |
| **SEC-16** | 未知形态长数字串（不符合手机号/身份证/银行卡任一形态，如 20 位随机数字） | **档④ 口径：原样保留、不掩不丢**，只在台账/UI 不参与聚合；原"按策略掩码或丢弃"的要求随档④作废（过度处理会毁掉订单号等诊断信息） |
| **SEC-17** | **反向：非 PII 不被处理** | 姓名、住址、邮箱注入后**原样保留**（本期不在 PII 清单）；此项失败说明实现过度脱敏 |
| **SEC-18** | **反向：数字串不误伤** | 19 位订单号 / 流水号 / 时间戳 / 金额小数 **不被掩**（边界断言生效）；仅符合手机号 / 身份证 / 银行卡形态者被掩 |

> **G2 判据**：SEC-01..16 全绿。任一失败即禁止交付。

## 六、身份与租户（TC-ID）

| ID | 步骤 | 预期 | 级 |
|---|---|---|---|
| ID-01 | 跑 S1，查 span 属性 | `user.id` 为**稳定哈希**，非原文；`jiuwenclaw.user.id`/`domain.id`/`app.id` 别名键已删一份 | P0 |
| ID-02 | 同一用户跑两次 | 两次哈希值**相同**（可关联） | P0 |
| ID-03 | 用哈希后的 userId 在日志页与链路页筛选 | **筛选仍可用**（不得因脱敏而丢失下钻能力） | P0 |
| ID-04 | 会话键三并存（`langfuse.session.id` / `gen_ai.conversation.id` / `jiuwenclaw.session.id`） | 按既定权威键优先级取值；结果一致不歧义 | P1 |
| ID-05 | metrics 管线 | datapoint 上身份键仍被删除（控基数），与 traces 侧策略不同且**两侧都符合设计** | P1 |
| ID-06 | 多系统并存（同时跑 PoC Agent 与既有 Spring AI 应用） | 两侧数据按 `app.id`/`service.name` 可区分；`deployment.environment.name` 为各自真值，**无一被覆盖成 `demo`** | P0 |

## 七、存储与容量（TC-STO）

| ID | 步骤 | 预期 | 级 |
|---|---|---|---|
| STO-01 | 跑 S7（单属性 >10KB + 多事件） | 完整入库不报错；列类型已扩；若触发截断则 `attributes_truncated=true` | P0 |
| STO-02 | 查库确认 events 与 attributes 分列 | 两列独立；`otel.events` 不再挤占 attributes 列 | P1 |
| STO-03 | 连续 500 条含内容 span | 无插入失败、无静默丢行（对比 collector 侧计数） | P0 |
| STO-04 | 迁移幂等 | 重启中台两次，`schema.sql` 的 ALTER 不报错、不重复改列 | P1 |

## 八、时间性与新鲜度（TC-TMP）

| ID | 步骤 | 预期 | 级 |
|---|---|---|---|
| TMP-01 | 对方 Counter 为 CUMULATIVE，持续上报但**值不变** 5 分钟 | 我方计数**不虚涨**（`applyCounterDelta` 按序列键换算）；`MetricDataStatus` 判为 `STALE` 而非 `FRESH` | P0 |
| TMP-02 | histogram 路径（`operation.duration`） | 分位与桶统计正确，无重复累加 | P1 |
| TMP-03 | 重启对方 AgentServer | 累计计数归零后我方不出现负增量或异常尖峰 | P1 |

## 九、会话回放（TC-SES）

| ID | 步骤 | 预期 | 级 |
|---|---|---|---|
| SES-01 | 跑 S1 | 会话页出现该会话与 1 个轮次；字段来自 `POST /api/v1/sessions/events`（snake_case 契约） | P0 |
| SES-02 | 跑 S2（HITL 挂起→恢复） | 两个轮次；`resume_of_graph_run_id` 或等价字段体现恢复关系；**trace 不断链**（同一 traceId 或显式关联） | P0 |
| SES-03 | 校验幂等 | 同一 `event_id` 重投 3 次 | 只落一条；无重复轮次 | P0 |
| SES-04 | 序号 | 同会话事件 `sequence` 单调；重启 sink 后不重号 | P0 |
| SES-05 | 跑 S8（中台断 60s） | 本地 SQLite 队列落盘；恢复后补投成功；无 `DEAD`；业务无感 | P0 |
| SES-06 | 毒消息（构造 400：超长 `safe_projection`） | 进 `DEAD` **不重试**、不堵塞后续；有告警计数；**整轮会话不因单事件失败而消失** | P0 |
| SES-07 | `event_type` 取值 | 全部落在我方 `SessionEventType` 枚举内；无未知类型被静默忽略 | P1 |
| SES-08 | 内容档位一致性 | 回放显示的对话内容与**档④**一致：正文**原文可见**、仅 PII 段为掩码形态（`55 §4.4` / `56 §D0.1`）；出现整段 `[REDACTED]` 或正文缺失即为错档实现 | P0 |

## 十、日志查询（TC-LOG）

| ID | 步骤 | 预期 | 级 |
|---|---|---|---|
| LOG-01 | 跑 S1，查日志页 | 有记录；`level`/`service_name`/`message`/`timestamp` 正常 | P0 |
| LOG-02 | 五种筛选（时间/level/traceId/userId/sessionId/关键词） | 逐项可用；traceId 可跳链路详情 | P1 |
| LOG-03 | 企业版形态（logs 原本只进 Loki） | 改出口后我方也收到；**Loki 侧不受影响**（双出口并存） | P1 |
| LOG-04 | 审计语义（UA/EVT + SUBMDL/PROC/RSPCD） | 本期至少可在 attributes 中查看；结构化列若未做，页面**不得显示为空或误导** | P2 |
| LOG-05 | 超长异常堆栈 | 入库成功（`attributes` 为 TEXT，参照既有迁移），不被 22001 拒写 | P1 |

## 十一、链路视图（TC-TRC）

| ID | 步骤 | 预期 | 级 |
|---|---|---|---|
| TRC-01 | S1 打开链路详情 | **结构树**正确显示 agent → LLM → tool 父子层级 | P0 |
| TRC-02 | 同上 | **瀑布图**时长与占比正确，总和不超过根 span 时长 | P0 |
| TRC-03 | 同上 | **多属性 TAB** 显示 `gen_ai.*` 分组：模型、token 五类、上下文六段、工具、技能 | P1 |
| TRC-04 | 同上 | **动态路径图**显示明确降级提示（"ReAct 执行模型，无图定义"），**不空白、不报错、不伪造拓扑** | P0 |
| TRC-05 | 类型徽标 | LLM/工具/agent 分类正确（`gen_ai.span.type` 或我方推导），**未被我方覆盖对方 span kind** | P1 |
| TRC-06 | S3 流式 | TTFT 在详情页可见且与指标 RUN-004 一致 | P1 |
| TRC-07 | S10 并发 20 会话 | 各 trace 不串号；`agent.layer` 不串层 | P0 |
| TRC-08 | 内容页 | 与**档④**一致：正文原文可见、PII 段掩码；**不得**出现"内容未采集"（那是档①的表现，属实现错误） | P0 |

## 十二、大屏与告警（TC-DASH）

| ID | 步骤 | 预期 | 级 |
|---|---|---|---|
| DASH-01 | 打开总览大屏 | **≥8 张卡有数据**；其余显示真实状态徽标，**无一渲染为 0** | P0 |
| DASH-02 | 核对卡片集合 | 含 RUN-004/005/011/012（开箱可亮）与 REL-001/005/016、AGT-002、USG-001/003 中至少 4 项 | P1 |
| DASH-03 | RAG/满意度/漏斗类卡 | 显示 `NOT_IMPLEMENTED`/`WAITING_SOURCE`，不显示假曲线 | P0 |
| DASH-04 | 触发 S5 工具报错 | 告警规则命中并产生事件；阈值来自字典配置 | P1 |
| DASH-05 | 新增告警项 | 会话卡死（`session.stuck`）与队列深度（`queue.depth`）可被选为告警对象并触发 | P2 |
| DASH-06 | 换卡为配置操作 | 通过管理台"展示配置"页调整卡片，**无需改代码**即生效 | P2 |

## 十三、负向与容错（TC-NEG）

| ID | 场景 | 预期 | 级 |
|---|---|---|---|
| NEG-01 | rail 加载失败（改坏语法） | 业务正常；显式告警；`bank_obs_rail_loaded=0`；**不静默** | P0 |
| NEG-02 | `BANK_OBS_INGEST_TOKEN` 缺失 | sink 失败关闭并告警，不匿名投递 | P0 |
| NEG-03 | 中台返回 5xx 持续 5 分钟 | 退避重试；恢复后补投；无丢事件（对比本地队列计数） | P0 |
| NEG-04 | collector 不可达 | 对方 Batch 队列按 SDK 行为丢弃 ⇒ **记录实测丢弃量**，作为"我方 Outbox 贡献"的证据；业务不受影响 | P1 |
| NEG-05 | 单 Agent 模式（无 team_span） | rail 双路取根 span 成功；若都取不到则跳过并计数，**不抛异常** | P0 |
| NEG-06 | 上游 `agent-core` 版本变化（模拟改属性名） | 映射失效被 `obs.metric.unmapped.count` 检出，**不是静默全空** | P1 |
| NEG-07 | 扩展被 `toggle_extension(false)` | 治理属性与会话事件停止；对方原生遥测**继续正常** | P1 |

## 十四、存量回归（TC-REG）

| ID | 范围 | 预期 | 级 |
|---|---|---|---|
| REG-01 | 现有 Spring AI 手机银行链路 e2e（`test/observability/`） | 无新增失败 | P0 |
| REG-02 | 既有 `config-demo.yaml` 管道 | 新增专用管道**不影响**既有脱敏与降噪行为 | P0 |
| REG-03 | 既有指标目录与发布闸门 | 新增条目走完整流程；`MetricCompatibilityGuard` 无告警 | P0 |
| REG-04 | 既有会话/业务事件/满意度链路 | 行为不变（本次不改其生产端） | P1 |
| REG-05 | RBAC 与登录 | 新增页面无越权；匿名访问仍被拒 | P1 |

---

## 附：用例统计与门禁映射

| 组 | 条数 | 关联门 |
|---|---|---|
| TC-EXT | 10 | G0 |
| TC-OTLP | 6 | G1 |
| TC-MAP | 9 | G3 |
| TC-ADM | 4 | G3 |
| TC-SEC | 18（含 4 类 PII × 6 通路 = 24 组注入 + 4 条反向/现状断言，随档④改版） | **G2（硬门）** |
| TC-ID | 6 | G2/G3 |
| TC-STO | 4 | G1 |
| TC-TMP | 3 | G5 |
| TC-SES | 8 | G4 |
| TC-LOG | 5 | G4 |
| TC-TRC | 8 | G4 |
| TC-DASH | 6 | G4 |
| TC-NEG | 7 | G0/G2 |
| TC-REG | 5 | G5 |
| **合计** | **99** | |

**准出**：P0 全绿 + G0..G5 全过 + 报告落 `docs/tests/observability/`（状态不得预填"通过"）。
