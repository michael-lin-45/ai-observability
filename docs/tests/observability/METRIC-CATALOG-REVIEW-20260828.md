# 可观测指标字典（84 项）完整核对清单

> 生成: 2026-08-28 | 供主人逐项核对 | 源: `src/main/resources/observability/metric-catalog-v1.yaml`（catalog_version: 2026-08-25.1）
> 数据源分类: **A**=Agent 内部已埋(治理通道) / **B**=Agent 内部可埋(待排期) / **C**=前端 UI 埋点(mobile-ai-bank-ui track.ts) / **D**=OTel javaagent 自动(无需埋) / **E**=backend 直写 / **F**=外部系统(评测/数仓,当前 WAITING) / **G**=查询平面派生(需先补组件定义)

## 一、逐项清单

### 用户使用与交互漏斗（USG，12 项）
| ID | 名称 | instrument | 状态 | 数据源 | 说明 |
|---|---|---|---|---|---|
| USG-002 | 页面访问 PV | COUNTER | AVAILABLE | **C 已接** | track.ts `mbank_page_view` |
| USG-001 | 访问用户数 | COUNTER | AVAILABLE | C 已接 | 查询平面按 userId 去重 |
| USG-011 | 分渠道用户数 | COUNTER | AVAILABLE | C 已接 | 去重 + channel 维度 |
| USG-016 | 人均页面访问 | DERIVED | AVAILABLE | G | 组件=USG-002/USG-001 |
| USG-017 | 人均提问数 | DERIVED | AVAILABLE | G | 组件=提问次数/用户数 |
| USG-008 | 新增用户数 | COUNTER | AVAILABLE | C 需补 | UI 首次出现 userId 判新 |
| USG-006 | 访问到提问转化率 | DERIVED | AVAILABLE | G+C | 组件=USG-002/提问事件 |
| USG-010 | 月留存率 | DERIVED | AVAILABLE | **F 数仓** | 当前无月粒度数据，建议改 WAITING_EXTERNAL |
| USG-009 | 7日留存率 | DERIVED | AVAILABLE | **F 数仓** | 同上，建议改 WAITING |
| USG-014 | 会话完成率 | DERIVED | AVAILABLE | G | 组件=completed/total（sessions 表已算，建议接 ConversionFunnel 同源） |
| USG-015 | 会话中断率 | DERIVED | AVAILABLE | G | 组件=INTERRUPTED/total |
| USG-007 | 渗透率 | DERIVED | WAITING_EXTERNAL | F | 需总用户基数 |

### 运行监控（RUN，14 项）
| ID | 名称 | instrument | 状态 | 数据源 | 说明 |
|---|---|---|---|---|---|
| AGT-001* | Agent 轮次数 | COUNTER | AVAILABLE | **A 已埋** | BankController 入口 |
| RUN-002 | 轮次服务端耗时 | TIMER | AVAILABLE | **A 已埋** | JSON 分支 finally |
| RUN-001 | 轮次客户端耗时 | TIMER | AVAILABLE | **A 已埋** | 同点（近似=服务端） |
| RUN-003 | 首可见内容耗时 | TIMER | AVAILABLE | **A 已埋** | pipeline 首 chunk doOnNext |
| RUN-025 | 文本轮耗时 | TIMER | AVAILABLE | **A 已埋** | 同 RUN-002（非多模态全量） |
| RUN-026 | 多模态轮耗时 | TIMER | AVAILABLE | **B** | 当前无多模态流量，有流量后埋 |
| RUN-017 | 并发轮次 | GAUGE | AVAILABLE | **A 已埋** | activeTurns gauge |
| RUN-004 | 首 chunk 时间(TTFT) | TIMER | AVAILABLE | **D 自动** | gen_ai.* javaagent 自动 |
| RUN-005 | LLM 操作耗时 | TIMER | AVAILABLE | **D 自动** | gen_ai.client.operation.duration |
| RUN-011 | token 用量(input) | HISTOGRAM | AVAILABLE | **D 自动** | gen_ai.client.token.usage |
| RUN-012 | token 用量(output) | HISTOGRAM | AVAILABLE | **D 自动** | 同上 ⚠️ 与 RUN-011 canonical_name 相同（见问题⑤） |
| RUN-014 | token 总量 | DERIVED | AVAILABLE | G | 组件=llm.token.input/output（已有原生） |
| RUN-024 | 每轮 token | DERIVED | AVAILABLE | G | 组件同上 |
| RUN-021 | 多模态每轮 token | DERIVED | AVAILABLE | **F/B** | 无多模态流量 |
| RUN-006 | DB 操作耗时 | TIMER | AVAILABLE | **D 待验证** | javaagent JDBC instrumentation 是否启用需验证 |
| RUN-007 | RAG rerank 耗时 | TIMER | AVAILABLE | **B** | ObsReRanker 有语义点，待埋 |
| RUN-015 | 上下文截断率 | DERIVED | AVAILABLE | **G+缺组件** | ⚠️ 问题②：缺"截断次数"组件 |
| RUN-016 | 上下文超限失败率 | DERIVED | AVAILABLE | **G+缺组件** | ⚠️ 同问题② |

### 智能体效能（AGT，7 项）
| ID | 名称 | instrument | 状态 | 数据源 | 说明 |
|---|---|---|---|---|---|
| AGT-016 | skill 调用次数 | COUNTER | AVAILABLE | **A 已埋** | SKILL 意图轮次口径 |
| AGT-017 | skill 耗时 | TIMER | AVAILABLE | **A 已埋** | 同上 |
| AGT-002 | run 成功率 | DERIVED | AVAILABLE | G | 组件=成功轮次/总轮次 |
| AGT-018 | skill 成功率 | DERIVED | AVAILABLE | G | 组件=skill 成功/调用 |
| AGT-019 | skill 加载失败率 | DERIVED | AVAILABLE | **B 受限** | SkillScanner 是框架内部类，钩子受限 |
| AGT-004 | 任务完成率 | DERIVED | WAITING_EXTERNAL | F | 需任务定义 |
| （AGT-003/005-015 未在字典中出现，编号有空洞） | | | | ⚠️ 问题⑥ | |

### 可靠性（REL，9 项）
| ID | 名称 | instrument | 状态 | 数据源 | 说明 |
|---|---|---|---|---|---|
| REL-016 | HTTP 请求计数 | COUNTER | AVAILABLE | **A 已埋** | chat 入口 |
| REL-005 | HTTP 错误率 | DERIVED | AVAILABLE | **G+缺组件** | ⚠️ 问题②：缺"HTTP 错误计数"组件 |
| REL-003 | 业务成功率 | DERIVED | AVAILABLE | **G+缺组件** | 同上 |
| REL-001 | 请求速率峰值 | DERIVED/GAUGE | AVAILABLE | G | 查询平面从 REL-016 序列算 |
| REL-018 | 模型调用错误率 | DERIVED | AVAILABLE | **G+缺组件** | 组件=llm.error.count（已有原生，但非 catalog id） |
| REL-006 | 服务可用性 SLI | GAUGE | AVAILABLE | **B/E** | 需定义"可用"判定（健康检查成功率?） |
| REL-007 | 服务可用时长 | GAUGE | AVAILABLE | **B/E** | 同上 |
| REL-015 | 依赖调用耗时 | TIMER | AVAILABLE | **D/B** | gen_ai 已覆盖 LLM 依赖；MCP/DB 待埋 |
| REL-010/011 | 事件/恢复时长 | - | WAITING_EXTERNAL | F | 告警系统对接 |

### 体验质量（QLT，17 项）
| ID | 名称 | instrument | 状态 | 数据源 | 说明 |
|---|---|---|---|---|---|
| QLT-021 | 点赞率 | DERIVED | AVAILABLE | **E 可做** | SatisfactionController 在 backend，直写组件 counter |
| QLT-022 | 点踩率 | DERIVED | AVAILABLE | **E 可做** | 同上 |
| QLT-023 | 反馈覆盖率 | DERIVED | AVAILABLE | **E 可做** | 反馈轮次/总轮次 |
| QLT-024 | 低置信率 | DERIVED | AVAILABLE | **G+缺组件** | ⚠️ 问题②：DomainRouter confidence<阈值计数未定义 |
| QLT-011 | RAG 空结果率 | DERIVED | AVAILABLE | **G+缺组件** | ObsDocumentRetriever 有语义点；⚠️ 问题④ |
| QLT-027 | 兜底拒绝率 | DERIVED | AVAILABLE | **G+缺组件** | |
| QLT-003 | 意图准确率 | DERIVED | WAITING_EVALUATION | F | 需 ground truth |
| QLT-014/025/026 | 上下文/文本/多模态准确率 | - | WAITING_EVALUATION | F | 同上 |
| QLT-018/019/020/027 | 兜底准确/误杀/泄漏/拒绝 | - | WAITING_EVALUATION | F | 同上 |
| QLT-007/008/010 | RAG 检索精确/召回/NDCG | - | WAITING_EVALUATION | F | 同上 |
| QLT-028/013/016 | 忠实度/扎根性/幻觉率 | - | WAITING_EVALUATION | F | 同上 |
| QLT-004 | 多模态解析成功率 | - | PROXY | F | 代理解析口径 |

### 业务价值（BUS，9 项）
| ID | 名称 | instrument | 状态 | 数据源 | 说明 |
|---|---|---|---|---|---|
| BUS-002 | 闲聊/兜底计数 | COUNTER | AVAILABLE | **A 已埋** | CHAT 轮次计数 |
| BUS-012 | 转化率 | DERIVED | AVAILABLE | G | **ConversionFunnelService 已实现同源逻辑**（35→20 漏斗），建议接同一数据源 |
| BUS-007/008 | 按钮点击次数/率 | COUNTER | AVAILABLE | C 需补 | track.ts trackClick 待接入具体按钮 |
| BUS-009 | 流程发起用户数 | COUNTER | AVAILABLE | C 需补 | 转账/理财流程发起事件 |
| BUS-017 | 结果卡片点击率 | DERIVED | AVAILABLE | C 需补 | 结果卡片点击事件 |
| BUS-001 | 转人工数 | COUNTER | WAITING_EXTERNAL | **可改** | ⚠️ 问题③：Agent 有转人工触发机制（关键词检测），建议改 AVAILABLE 并由 Agent 埋点 |
| BUS-015 | 服务满意度 CSAT | DISTRIBUTION_SUMMARY | AVAILABLE | **E 可做** | sessions.satisfaction_rating 已有数据 |
| BUS-018/020 | 引导数/业务完成率 | - | WAITING_EXTERNAL | F | |

### 安全治理（GOV，6 项）
| ID | 名称 | instrument | 状态 | 数据源 | 说明 |
|---|---|---|---|---|---|
| GOV-001 | 安全拦截次数 | COUNTER | AVAILABLE | **问题③** | ⚠️ 当前系统无拦截器实现，定义悬空 |
| GOV-006 | 脱敏成功率 | DERIVED | AVAILABLE | **B/E** | RedactionService 有执行点（backend log filter + span 属性脱敏），可埋 |
| GOV-002~005 | 拦截正确/误报/漏报/PII泄漏 | - | WAITING_EVALUATION | F | 需评测集 |

## 二、字典定义问题清单（需要主人裁决）

**问题① DERIVED 项的分子分母未结构化（影响 ~15 项）**
yml 的 `numerator`/`denominator` 是纯文字描述（如"完成会话数"），不含组件指标 ID。后端无法自动派生。
**建议**：yml 增加结构化字段 `derived_from: ["<组件ID>", "<组件ID>"]`，组件可以是 catalog 内 id 或原生指标名；DERIVED 查询时后端按引用自动计算。

**问题② 组件 counter 在字典中无条目（影响 RUN-015/016、REL-003/005/018、QLT-011/024/027 等）**
派生率需要"截断次数/低置信次数/HTTP 错误次数/RAG 空结果次数"等组件计数器，但这些组件本身不在字典里 → Agent 埋点时没有合法 metricId（治理通道会拒绝未注册 id）。
**建议**：为每个 DERIVED 率项补充两个组件子项（如 `RUN-015a 上下文截断次数`），或允许"虚拟组件"（仅上报不打字典展示位）。

**问题③ GOV-001 / BUS-001 定义与实现脱节**
GOV-001"安全拦截次数"：当前系统没有任何拦截器（MCP 工具调用只有属性脱敏，无动作拦截）→ 无埋点载体。BUS-001"转人工数"标 WAITING_EXTERNAL，但 Agent 实际有转人工触发机制（关键词检测）→ 应改 AVAILABLE 由 Agent 埋。
**建议**：GOV-001 定义中明确拦截动作的实现载体（哪个组件的哪个判定），或暂标 WAITING；BUS-001 改 AVAILABLE。

**问题④ canonical_name 重复：BUS-019 与 QLT-011 同名**
两者都是 `ai.agent.rag.retrieval.empty.result.rate`。后端 `resolveByNameAndFixedTags` 要求候选唯一，重复名会触发 "Metric identity is absent or ambiguous" 拒绝查询。
**建议**：BUS-019 改为真正的 ALIAS 引用（`alias_of: QLT-011`），canonical_name 置空或加后缀。

**问题⑤ canonical_name 重复：RUN-011 与 RUN-012 同名**
两者都是 `gen_ai.client.token.usage`（input/output 靠 tag 区分）。若 fixed_tags 未声明（如 `token_type: input/output`），查询同样会 ambiguous。
**建议**：确认两条定义都带 fixed_tags `{usage_type: input}` / `{usage_type: output}`，且 Agent 上报侧真的带这个 tag。

**问题⑥ 编号空洞**
AGT-003/005-015、RUN-008-010/013/018-020/022-023 等编号在字典中缺失（84 项但编号到 GOV-006）。若是历史删除请忽略；若需要补录请提供定义。

**问题⑦ instrument 与语义不匹配的隐患**
QLT-024 等 RATIO 项若被直接 `recordValue(rate)` 上报（绕过派生），会把瞬时率当样本存入直方图，跨窗口聚合语义错误。**约定**：RATIO 项只允许派生平面计算，Agent 只埋分子/分母 counter。

## 三、埋点统计

- **已接（有真实数据）**: A 类 10 项（Agent 治理埋点）+ D 类 4 项（javaagent 自动）≈ **14 项**
- **UI 埋点已就绪**: C 类 4 项（track.ts 已上报，待 UI 跑流量验证）
- **可快速补**: B 类 3 项（RUN-007 rerank、GOV-006 脱敏、BUS-001 转人工）+ E 类 3 项（QLT-021/022/023 backend 直写）
- **需先补字典定义**: G 类 ~13 项（DERIVED，问题①②）
- **外部依赖**: F 类 22 项（评测/数仓）
