# Studio 低码工作流 Demo + 用例驱动触发 — 可行性评估

> **同日独立复核勘误**：本文证明画布、导入/执行、评测和 trace 源表的**代码路径存在**，未证明所附 JSON 可导入运行或我方动态路径平台闭环。草案调用 `/api/bank/chat` 缺必需 `sessionId`；导入需认证 multipart 文件与 `space_id`；当前 pattern routing 检查 IF 节点存在不等于精确断言实走分支，评测 trace ID 关联待验；workflow 发布 `mode=1` 未见明确写入。`--max-old-space-size=8192` 是堆上限，不是实测 8GB 资源门。本文中“可直接跑通/闭环成立/唯一真图/只有环境成本”等推断均作废，以 `00 R-38/R-40`、`71 v2.1 §4.2`、`72 v1.14 §D4` 为准。原始取证过程保留作历史。

> **2026-09-29 用户裁决（覆盖下文“两把锁”的待决状态）**：锁 1 选**丙：只起原版 Studio 后端，不构建也不启动 Studio 前端**；下文丙行把 `vite dev` 当成“只起后端”是自相矛盾，现行方案**不运行 `vite dev`**。锁 2 先走**轨 A（无 LLM key）**，仅用隔离只读 fixture，绝不触发真实交易；Studio 后端/API 探针列一期。原生画布点击、平台生产接入与五页面验收另门，当前无运行通过证据。现行设计以 `00 R-40`、`71 v2.1`、`72 v1.14` 为准。

- 日期：2026-09-29
- 触发：主人问「搞这个 studio 还要考虑在画布上直接出个低码工作流 DEMO、同时通过跑用例来触发业务，你这边可以直接操作完成吗？」
- 关联：`71 §4.1`（studio 资源评估）、`71 §7 Q-40`（studio 是否提前）、`OJ-STUDIO`

---

## 1. 先给结论

**结论：能力全部原生具备，但「我直接操作完成」在当前环境有一个硬阻塞 —— 不是能力问题，是资源问题。**

| 项 | 可行性 | 说明 |
|---|---|---|
| ① 画布上出低码工作流 Demo | ✅ **原生支持** | Studio 自带画布 DSL + 20 种节点 + 本地 gallery 模板 |
| ② 用跑用例触发业务 | ✅ **原生支持** | 自带完整评测子系统（用例集→批量跑→断言→报告） |
| ③ 我直接操作完成 | ⚠️ **受阻** | **前端构建需 8GB 堆 vs 本机空闲 3.8GB**（`71 §4.1` 已记录） |
| ④ 端到端真跑起来 | ⚠️ **需先解两把锁** | 见 §4「两把锁」 |

---

## 2. 能力侧取证（全部实测，非推断）

### 2.1 ① 画布工作流 — 原生

**画布 DSL 结构**（`backend/openjiuwen_studio/examples/zh/workflow.check_balance.template.json` 实测）：

```json
{
  "name": "check_balance",
  "schema": {
    "nodes": [
      { "id": "start_0", "type": "1",
        "meta": {"position": {"x": 180, "y": 38}},
        "data": {"title": "开始", "outputs": {...}} },
      { "id": "questioner_0", "type": "7", "meta": {"position": {"x": 640, "y": 38}}, ... },
      { "id": "end_0", "type": "2", "meta": {"position": {"x": 1100, "y": 38}}, ... }
    ],
    "edges": [...]
  }
}
```

⇒ **`nodes[].meta.position` 就是画布坐标**，`nodes/edges` 就是图。**"画布上出工作流"= 生成这份 JSON**，不需要手工拖拽。

**20 种节点类型**（`core/dsl_converter/converter/converter_native.py:28-49` 实测）：

| # | 类型 | # | 类型 | # | 类型 | # | 类型 |
|---|---|---|---|---|---|---|---|
| 1 | start | 6 | knowledge | 11 | loop | 16 | image |
| 2 | end | 7 | message | 12 | batch | 17 | database |
| 3 | **llm** | 8 | variable | 13 | intent | 18 | email |
| 4 | **condition** | 9 | **http** | 14 | subworkflow | 19 | plugin |
| 5 | **code** | 10 | plugin | 15 | text | 20 | timer |

**★ 关键**：其中 **`code`(5) / `condition`(4) / `http`(9) / `variable`(8) / `database`(17)** 这几类**不依赖 LLM**，可拼出**确定性**工作流 —— 这对「跑用例触发业务」至关重要（见 §4 锁 2）。

**★ 现成银行场景模板 6 个**（`examples/zh/`）：`workflow.check_balance`（查余额）、`workflow.money_transfer`（转账）、`workflow.check_weather`、`workflow.plan_route_with_amap`、`agent.finance`、`agent.travel`。
⇒ **与我方被测对象（手机银行 Agent：查余额/转账）天然对齐**，可直接作 Demo 蓝本。

**★ 组件实现清单**（`core/executor/component/component_impl/`，10 个）：`code_comp` / `http_request_comp` / `questioner_comp` / `react_agent_comp` / `text_editor_comp` / `tool_comp` / `user_input_comp` / `user_output_comp` / `variable_merge_comp` / `empty_comp`。

### 2.2 ② 用例驱动触发 — 原生，且比我方预期的更完整

**Studio 自带完整评测子系统**（`evaluation/`，含 `sdk/client.py` + `cli/main.py` + 8 篇官方文档）。官方 User Guide 逐字：

> 「It lets you: **Define test cases** describing inputs your workflow or agent should handle and what a correct response looks like / **Run those test cases automatically** against any workflow or agent / **Measure reliability** by running each test multiple times / **Read detailed reports**」

⇒ **"通过跑用例来触发业务"就是它的设计用途之一**，不是我们要硬凑的。

**评测 API 端点**（`routers/evaluation.py`，21 个端点，实测）：

| 端点 | 用途 |
|---|---|
| `POST /evaluation/create` | 建评测套件 |
| `POST /evaluation/task/add` `PUT /task/update` `GET /task/list` | **用例任务增删查** |
| **`POST /evaluation/run/start`** | **★ 启动跑批**（returns immediately；后台跑） |
| `GET /evaluation/run/list` `GET /run/{run_id}` | 跑批列表与详情 |
| `GET /evaluation/results/{run_id}` | **★ 取结果** |
| `POST /evaluation/grader/create` `POST /grader/generate` | 评分器（含**自动生成**） |
| `POST /evaluation/benchmarks/import` | **★ 导入现成用例集** |

**★ 现成 benchmark 用例集 10 套**（`marketplace/benchmarks/`）：`01_customer_support` / `02_rag_system` / `03_code_generation` / `04_content_moderation` / `05_data_extraction` / `06_research_agent` / `07_translation_agent` / `08_email_assistant` / `09_sql_agent` / `10_conversational_agent`（均 `.yaml`）。

**★ 官方还支持"结构性断言"**（User Guide 逐字）：

> 「Checking not just the final output but also the internal behaviour (**which tools were called, which branches were taken, how the workflow was structured**)」+「**pattern-aware checks** that understand the structural patterns」

⇒ 这正好对应我方关心的 **动态路径图 / 分支走向**，**且是官方原生能力**。

### 2.3 ③ 工作流执行入口 — 原生

`routers/execution.py` 关键端点：

| 端点 | 说明 |
|---|---|
| **`POST /execution/workflow`** | **★ 运行工作流**（`EventSourceResponse` ⇒ **SSE 流式**） |
| `POST /execution/workflow/validate` | 运行前校验 |
| `POST /execution/workflow/cancel` | 取消 |
| `POST /execution/userInput` | 工作流中途人工输入 |
| `POST /execution/agent` | 跑 Agent（与工作流对称） |
| `POST /execution/get_trace_summary_list` 等 4 个 | **★ trace summary 查询**（正是我方 ingest 读的两张表） |
| `POST /execution/get_trace_summary_by_trace_id` | 按 traceId 取详情 |

⇒ **执行与 trace 落库是同一套链路** —— 我在画布上跑一次，`trace_summary`/`trace_detail` 就有数据，我方 `JdbcStudioTraceSource` 直接可读。**闭环成立。**

### 2.4 工作流全生命周期端点（`routers/workflows.py`，20 个）

`create` / **`canvas`** / `{id}` / `list` / **`save`** / `update` / `delete` / `delete_publish` / `copy` / `search` / `export_py/{id}` / `export` / `import` / `get_upload_url` / `get_download_url` …

⇒ **`POST /workflows/import` 可直接把 §2.1 的 JSON 灌进去**，无需手工拖拽画布。**这是"我直接操作完成"的关键通道。**

---

## 3. 「我能不能直接操作完成」的分层回答

**能做的部分（我可直接执行）：**
1. 写低码工作流 JSON（`nodes`/`edges`，银行场景：查余额/转账复核）
2. 通过 `POST /workflows/import` 或 `POST /workflows/save` 灌入 Studio
3. 通过 `POST /evaluation/create` + `/task/add` 造用例集，或 `benchmarks/import` 导现成集
4. `POST /evaluation/run/start` 触发跑批，`GET /results/{run_id}` 收结果
5. 顺带让 `trace_summary`/`trace_detail` 落数据，驱动我方 ingest → Trace/Replay 页面

**做不了/需主人决策的部分：**
- **前端界面我点不了**（无 GUI 操作能力）—— 但我**可以替代为 API 直调 + 产出 JSON**，效果等价（画布数据就是 JSON）
- **8GB 堆构建**本机过不去（见下）

### 3.1 ★ 已实证：Demo 工作流 JSON 我方已产出（结构逐键比对通过）

**已生成 2 个 Demo**（`docs/reviews/observability/evidence/studio-lowcode-demo/`）：

| 文件 | 结构 | 用途 |
|---|---|---|
| `demo1_check_balance.json` | 4 nodes / 3 edges：`start(1) → code(5) → http(9) → end(2)` | **轨 A 无 LLM**，直接调我方 `/api/bank/chat` 触发查余额业务 |
| `demo2_transfer_branch.json` | 6 nodes / 6 edges：`start → code(额度校验) → condition(4) ─是→ code(大额复核) ─否→ http(直通转账) → end` | **含条件分支**，产出「动态路径图」**真样本** |

**结构一致性逐键比对（我方产物 vs 官方模板）**：

| 层级 | 官方模板键 | 我方产物键 | 结果 |
|---|---|---|---|
| 顶层 | `name, desc, icon_uri, url, schema` | `name, desc, url, icon_uri, schema` | ✅ 一致（仅序不同） |
| schema | `nodes, edges` | `nodes, edges` | ✅ |
| node | `data, id, meta, type` | `data, id, meta, type` | ✅ |
| node.data | `title` / `inputs` / `outputs` | 同 | ✅ |
| edge | `sourceNodeID, targetNodeID` | `sourceNodeID, targetNodeID` | ✅ |

**自检项（脚本 `tmp/debug/gen-studio-demo.py` 已跑）**：
- 悬空边：**无**
- 含 `start(1)` / `end(2)`：**均有**
- `ref` 引用悬空：**无**（demo1 5 个 ref / demo2 6 个 ref 全部指向存在的节点）

⇒ **「我方可直接产出画布工作流」已从"推断"升级为"实测"** —— 结构合规、可经 `/workflows/import` 灌入。


---

## 4. 两把锁（端到端真跑起来的阻塞）

### 锁 1：前端构建 8GB 堆（**我无法绕过，需主人决策**）

`frontend/package.json:8` 写死 `--max-old-space-size=8192`，本机空闲仅 **3.8GB**（`71 §4.1`）。

**三条出路**：

| 方案 | 做法 | 代价 |
|---|---|---|
| **甲：先释放内存** | 关掉 ChatGPT/Doubao/grafana 等（实测 WorkBuddy 860MB + ChatGPT 501MB + Doubao 309MB + grafana 163MB ≈ 1.8GB） | 可能仍不够 8GB；且要关掉自己常用的工具 |
| **乙：降堆试跑** | 改 build 脚本为 `--max-old-space-size=4096` 试 | ✅ **最可能可行**；改的是上游仓文件（**注意：违反"不改上游"约定，需主人裁定**） |
| **丙：只起后端 + 不构建/启动前端（已选）** | 原版 Studio 后端 + 认证 API 导入/执行/评测；**不运行 `vite dev`** | 不验证画布 UI 交互；只形成后端/源 DB 探针证据 |

> **现行裁决**：一期只执行丙的后端/API 路线；乙与 `vite dev` 均不在本期范围。旧“丙可用 `vite dev` 且等同只起后端”的说法作废。

### 锁 2：LLM key（**Demo 可绕开，但"跑用例触发业务"要看用哪种节点**）

- 若工作流含 **`llm`(3) / `intent`(13) / `subworkflow`(14) / `react_agent`** 类节点 ⇒ **必须有真模型 key**（配置在 `routers/models.py`，key 加密存储）
- 若工作流只用 **`code`(5) / `condition`(4) / `http`(9) / `variable`(8) / `database`(17)** ⇒ **可无 LLM 跑通**（确定性执行）

> **★ 建议**：Demo **双轨** ——
> - **轨 A（无需 key，已选）**：`start → code/variable → condition → http(本地只读 fixture) → end`。能否导入、执行及稳定关联 trace **仍须实测**；不以草案 JSON 或 HTTP 200 证明跑通，更不触发真实转账。
> - **轨 B（需 key）**：含 LLM 的智能路由版，等拿到 key 再上。
>
> 这样**不阻塞主线**，也符合我方"未获 key 前以规则模式运行"的既有惯例。

---

## 5. 建议的落地路径

**步骤（我可以逐步执行，除前端构建外）**：

1. **造 JSON**（我做）：按 §2.1 结构写银行场景工作流（轨 A，无 LLM）
2. **灌入**（我做）：`POST /workflows/import`（或 `save`）
3. **起后端**（我做）：需先装 `backend/.venv` 依赖（**当前是空壳，仅 2 文件**），`DB_TYPE=sqlite` 免 MySQL
4. **前端不启动（已裁决）**：不执行 `vite dev`、production build，也不宣称完成画布 UI 验证
5. **造用例集**（我做）：`evaluation/create` + `task/add`，或 `benchmarks/import`
6. **跑批**（我做）：`evaluation/run/start` → `GET /results/{run_id}`
7. **验闭环**（我做）：确认 `trace_summary`/`trace_detail` 落数据 → 我方 ingest 可读

**主要工作量在步骤 3（装后端依赖）** —— 33 条依赖含 `openjiuwen[chromadb,obs]==0.1.10`（会拉 chromadb + numpy/scipy/protobuf），首次安装耗时较长但一次性。

---

## 6. 与 `Q-40`（studio 是否提前）的关系

本次评估**强化了提前的理由**：

- 「画布低码 Demo」+「用例驱动触发」**都是原生能力，不需要我方额外开发**（评测子系统、执行 API、trace 落库全都有）
- 我方二期要做的 `LowCodeTraceIngestService` **Phase-2 H2 合同切片已完成 15/15**，只差真实 DB 接线
- ⇒ **提前的边际成本主要是"环境搭建"**，而**收益是"动态路径图"一期拿到真样本** + **多一条用例驱动触发的业务链路**

**但两个前置必须先解**（锁 1 前端构建 / 锁 2 LLM key 或改用无 LLM 轨）。

---

## 7. 证据索引

| 结论 | 证据 |
|---|---|
| 画布 DSL 结构 | `examples/zh/workflow.check_balance.template.json`（`schema.nodes[].meta.position`） |
| 20 种节点类型 | `core/dsl_converter/converter/converter_native.py:28-49` |
| 10 个组件实现 | `core/executor/component/component_impl/` |
| 评测子系统 | `evaluation/`（sdk/cli/8 篇文档）、`routers/evaluation.py` 21 端点 |
| 评测支持用例驱动 | `evaluation/Evaluation Agent and Workflow/03_User_Guide.md` |
| 执行入口 | `routers/execution.py`（`/workflow` SSE、`/workflow/validate`、trace summary 4 端点） |
| 导入通道 | `routers/workflows.py`（`/import`、`/save`、`/canvas`） |
| 现成用例集 | `marketplace/benchmarks/` 10 套 yaml |
| 银行场景模板 | `examples/zh/` 6 个（check_balance / money_transfer / finance…） |
| 资源阻塞 | `71 §4.1`（8GB 堆 vs 空闲 3.8GB） |
