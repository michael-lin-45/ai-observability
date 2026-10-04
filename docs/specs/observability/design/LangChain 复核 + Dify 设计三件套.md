## 交付总结：LangChain 复核 + Dify 设计三件套

### 一、交付清单（7 份文件）

| 文件 | 动作 | 版本 |
|---|---|---|
| [57-LangChain与LangGraph业务系统适配-总体设计-0922.md](file:///D:/GitHub/mobile-ai-bank-demo/docs/specs/observability/design/57-LangChain与LangGraph业务系统适配-总体设计-0922.md) | 更新 | v1.2 |
| [58-…开发详细设计-0922.md](file:///D:/GitHub/mobile-ai-bank-demo/docs/specs/observability/design/58-LangChain与LangGraph业务系统适配-开发详细设计-0922.md) | 更新 | v1.2 |
| [LangChain与LangGraph适配-测试方案-0922.md](file:///D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/LangChain与LangGraph适配-测试方案-0922.md) | 更新 | v1.2 |
| [73-Dify业务系统适配-总体设计-1003.md](file:///D:/GitHub/mobile-ai-bank-demo/docs/specs/observability/design/73-Dify业务系统适配-总体设计-1003.md) | **新建** | v1.0 |
| [74-Dify业务系统适配-开发详细设计-1003.md](file:///D:/GitHub/mobile-ai-bank-demo/docs/specs/observability/design/74-Dify业务系统适配-开发详细设计-1003.md) | **新建** | v1.0 |
| [Dify适配-测试方案-1003.md](file:///D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/Dify适配-测试方案-1003.md) | **新建** | v1.0（132 条用例/14 组） |
| [Dify适配-测试用例-1003.md](file:///D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/Dify适配-测试用例-1003.md) | **新建** | v1.0 |
| 00 索引 / 60 / 53 | 登记更新 | 00 登记三件套、60 升 v1.4（Dify“只跟踪”改指针注）、53 §6.4 加差异注 |

### 二、评审结论

**LangChain 侧（更新而非重写）**：原设计 13 条关键事实中 11 条获社区证实，整体合理。v1.2 补入三项新发现：
- langsmith **0.14.x 连续变更** OTel 导出（prompt/completion JSON 字符串化）⇒ 新增 LC-Q5：三包锁定 1.2.9/0.13.0/1.6.4 不升级，0.14 作独立探针（DD-L12）
- **semconv 键漂移**（genai 语义约定迁独立仓）⇒ 新增 LC10：alias_groups 双写长期化（DD-L13）
- 新机会登记：TTFT 标准命名、trace_policy、LangGraph 指标栈迁移（LCD-9~11）

**Dify 侧（全新架构）**：与 LangChain 的问题相反——LangChain 缺通道须自建 recorder；**Dify 数据最全但事实库在它的 PostgreSQL**。核心路线：
- 指标真源 = **DB 投影**（messages/feedbacks/node_executions/workflow_runs 四表 → 只读游标拉取器 → canonical 语义名投影，复用 langchain-v1 同一 match_rules 链，目录映射零新增）
- OTel trace 只做交叉核验；注意 **采样率默认 0.1 陷阱**（须显式置 1.0）
- `gen_ai.span.kind`（Dify）vs `gen_ai.span.type`（LangSmith）**键名联合判定**，互不误伤
- **双路掩码**：DB 数据不过 Collector，拉取器内同源常量掩码（否则破 I-5）；CE 版无进程内脱敏
- 会话键：conversation_id 作 Dify 内聚键 + 通道 D 网关上报 (biz_session_id, conversation_id) 映射

### 三、待您裁决（对应要求 3，可直接讨论）

| # | 事项 | 我的建议 |
|---|---|---|
| LC-Q5 | LangChain 三包是否升级（上游已 1.2.12/0.14.4/1.6.5） | **不升**，先锁版本收口二期 |
| DFY-Q1 | Dify 取数走 DB 直读 vs Console API | **DB 直读**（只读账号+schema 门检），Console API 留作旁证 |
| DFY-Q2 | conversation_id 作会话键 + 通道 D 网关映射 | 按建议方案（拒绝把业务会话塞 user 字段） |
| DFY-Q3 | RUN-004 TTFT（1.17.0 新增 GenAI TTFT span） | 先探针 PL-D-1 实测属性形态，再定接不接 |
| DFY-Q4 | Dify 的 http.server.* 基础设施指标 | 不接（非 AI 语义，目录外） |
| DFY-Q5 | QLT 反馈指标族借 message_feedbacks 点亮 | 接——全项目**唯一真实用户反馈真源** |
| DFY-Q6 | 三期排期 | 串行：先收口 LangChain 二期，Dify 随后（工作量 38-58pd 设计 + 22-33pd 测试） |

### 四、挂账实测项（开跑前必须回填）

- **DFYD-1**：Dify PG 四表键名/列名须在真实实例 D1 阶段实测回填（schema 4-7 周级漂移，未回填前 L3 以上不开跑）
- **PL-D-1**：TTFT span 属性形态探针
- **DD-L12~14**：0.14.x 升级探针时验（序列化兼容、semconv 枚举 18 项双写、trace_policy）

以上裁决项确认后即可进入下一阶段；若对 DFY-Q1/Q2 的架构取舍有不同意见，我们先讨论再动文档。