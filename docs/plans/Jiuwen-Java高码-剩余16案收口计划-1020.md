# Jiuwen Java 高码 · 剩余 16 案收口计划（2026-10-20）

> **本页下方环境PID、模型额度和阶段状态是当次历史实测，不代表当前运行态。** 1020末次修补后，Task0已完成；Task1已有GREEN及返修；Workflow设计已批准、施工闭包未建。旧“Task0未批”“Workflow模式未确认”“下一步只剩模型”不再作为现行调度。请从[16案连续执行总控](Jiuwen-Java高码16案连续执行总控-1020.md)及配套合同/测试矩阵接续，先复核新修补与实际启动配方，再沿主链施工，不反复跑旧单测代功能。本文原生记录保留，未取得新原案证据前仍77/3/13/1。

## 0. 先回答"还有多少个"

正式 94 条实测计数：**77 PASS / 3 FAIL / 13 NOT_RUN / 1 SKIP**。
⇒ **剩 16 条**（不含 SCT-07 的 SKIP）：

| 分组 | 用例 | 数量 |
|---|---|---|
| 既有 FAIL | SCT-04、SCT-05、SCT-06 | 3 |
| 未跑 · 单栈可执行 | SCT-03、EVT-06、SCT-08、EVT-10 | 4 |
| 未跑 · 治理/指标/双栈 | EVT-12、SCT-14、FE-11 | 3 |
| 未跑 · 升级与原生图 | CAR-11、GRF-01、GRF-05、GRF-07、GRF-10、SCT-13 | 6 |

另有两个**独立台账**，不计入 94：
- P161 专项 26 案：**1/25 已过**；
- 银行高码消费线（Core 结果落地到银行）：Task 0 未批、5 案未开。

## 1. 本轮环境实测（决定能不能跑）

| 项 | 实测 | 影响 |
|---|---|---|
| 模型端点 | `qwen3.7-flash` **403**；仅 **`qwen3.8-flash` 200** | 已把 `tmp/test/jiuwen-model/env.sh` 切到 `qwen3.8-flash`；不切则所有真模型轮次必失败 |
| 观测后端 | 9090/9092 在听（PID 18024） | 可用 |
| 观测前端 | 8765 在听（PID 21688） | 可用 |
| Collector | 4317/4318 **空闲** | 若走"先 OTLP 无预灌"类判据需先起 |
| Prometheus | 9091 空闲 | 指标页真值可能缺 |
| 18202 | 被 10-17 遗留 java（PID 7956）占用 | 转账叶子起不来；余额链路不受影响 |

## 2. 分批收口计划

### B1 环境就绪（本轮已完成大半）

| 动作 | 状态 |
|---|---|
| 模型切换到 `qwen3.8-flash` 并实测 200 | ✅ |
| 余额链路真实一轮（18200 入口 + 18201 叶子） | 本轮执行 |
| 清理 18202 遗留进程（需主人确认，属"现有进程"） | ⏸ 待确认 |
| 起 Collector（4317/4318） | ⏸ 视 B3 需要 |

### B2 单栈可跑批（4 案，建议先做）

| 用例 | 判据要点 | 前置 | 产出 |
|---|---|---|---|
| **SCT-03** | 真实 `query_balance`；`COMPLETED` 作为业务码等价源；DEMO/来源回放；Meter | 载体 + 平台 + 真模型 | trace/session 行、工具耗时与 LLM 耗时分离、回放截图 |
| **EVT-06** | A2A 验真；根 `TURN_FAILED`；API `outcome=error`；不许按话术派生 | 载体 + 运行期停叶子 | 失败链 trace + API outcome + 日志 |
| **SCT-08** | THINK/CHUNK 不互冒；TTFT 可得；持久投影 | 网关 + 原手机 UI | 原始事件时序 + 首字时刻 + Replay 字段 |
| **EVT-10** | 原 DeepAgent Span 唯一 owner；五轮真实 tool-call；adapter 零重复 | 载体连跑五轮 | 五轮 trace + SQL 计数差值 |

执行顺序：SCT-03 → EVT-10 → EVT-06 → SCT-08（后两者要故障注入与 UI，放后面）。

### B3 治理/指标/双栈批（3 案）

| 用例 | 卡点 | 需要什么 |
|---|---|---|
| EVT-12 | 原生 Meter 样本、`metric_fact` 真值 | 上游 Meter 信号 + Collector；当前 `metric_fact=0`，先证信号存在 |
| SCT-14 | 服务端来源绑定、原 UI 真实卡片、计数差分 | 受信来源通道（公共 SDK 目前无） |
| FE-11 | 同一份账户/产品输入经**两栈页面** | Spring AI 栈 + Jiuwen 栈同时起，双 UI 截图 |

### B4 升级与原生图批（6 案）— **未获批，不能开工**

- CAR-11：需"新精确闭包构建 + 整目录升级差分 + 阶段①原生回归"，且不能用 Workflow 新模式替代；
- GRF-01/05/07/10、SCT-13：需**真实构建期图定义**（Workflow 运行模式）；当前银行载体是 DeepAgent，新模式未获确认。

⇒ 这 6 案**不是工作量问题，是范围未批**。要先拿到"是否引入 Workflow 运行模式/是否执行 CAR-11 升级"的裁决。

### B5 三 FAIL（SCT-04/05/06）

共同前置：**把 Core 结果保留（本闭包 `0.1.17-obs-tool-result-1`）消费到银行载体**——即消费线 Task 0 + 5 案。
本闭包已具备：CR-01~CR-11 全绿、C2/C3/C4 全绿、C5 缺真实凭据未执行。
⇒ 三 FAIL 的解锁顺序：消费线 Task 0（需主人批）→ 银行工具结果贯通 → SCT-04/05/06 复跑。

## 3. 本轮实际执行（已跑）

| 步骤 | 结果 |
|---|---|
| 模型探测 | `qwen3.7-flash` 403 / **`qwen3.8-flash` 200** / `qwen3.6-plus` 403 / `qwen3.7-plus` 403 |
| 切换 env.sh | 已切 `qwen3.8-flash`（原 qwen3.7-flash 已失效） |
| 上游 demo 构建 | `mvn -o -B -DskipTests package` exit=0、122s，六个 fat jar 就绪 |
| 余额链路第 1 轮 | exit=0；HTTP 200 / 8973B；session `bank-20261020-071735`；平台对账 **5/5 PASS**（trace 1 行、session 1 行、systemKey 正确、span=`chain.IntentBankRouter`/`llm.qwen3.8-flash`/`tool.intent_match`） |
| 余额链路第 2 轮（加目录闸） | exit=0；HTTP 200 / 10150B；session `bank-20261020-072024`；目录 `catalogVersion=2 matchableIntents=4`，但 **agentCards 只有 transfer-agent 一张** |
| 路由结果 | 两轮 `intent_match` 均返回 **`status=FALLBACK` → `UNMATCHED`**，没有产生 `a2a_delegate`，因此**没有 query_balance**，SCT-03 不成立 |

### 3.1 第 3 轮：目录闸改 5 后跑通真实余额链路

关键修正：`-ExpectMatchable 4` 会被「3 个内置意图 + transfer 卡」凑满，**balance 卡还没进目录闸就放行了**；
改为 `-ExpectMatchable 5 -WaitCatalogSec 60` 后，目录到 5 条才打轮次。

| 项 | 实测 |
|---|---|
| 命令 | `run-jiuwen-java-carrier-bank.ps1 -Scenario balance -FlushWaitSec 45 -ModelName qwen3.8-flash -WaitCatalogSec 60 -ExpectMatchable 5 -UserText "查我的余额"` |
| 目录闸 | `matchableIntents=5（门槛 5）` |
| 应答 | HTTP 200 / **55,980 字节**，正文含「当前账户余额」 |
| 工具 | `a2a_delegate`×3、`query_balance`×2 |
| session | `bank-20261020-072313` |
| 平台对账 | **5/5 PASS**：trace 3 行、session 1 行、systemKey 逐行正确 |
| 业务 span | `chain.BalanceAgent`、`chain.IntentBankRouter`、`llm.qwen3.8-flash`、`tool.a2a_delegate`、`tool.query_balance`（展平 7 个，kind 含 GEN_AI/HTTP/OTHER/TOOL） |

**这一轮证明了**：真模型 → 入口 → a2a 委托 → 余额叶子 → 工具执行 → OTLP → 平台，全链贯通。

**但 SCT-03 仍不签**，因为它还有三个子判据未取证：
1. `COMPLETED` 作为业务码的等价口径（需看工具 span 属性/原始结果）；
2. DEMO/来源回放（Replay 页面的来源字段）；
3. Meter（指标真值；当前 Collector/Prometheus 未起，`metric_fact=0`）。

### 3.2 已定位的阻断（按重要性）

1. **余额卡注册时序**：`ExpectMatchable=4` 不等于"余额卡已到"，必须用 5；这是本轮最大发现，直接决定余额链路能不能跑。
2. **18202 被 10-17 遗留进程占用**（PID 7956）⇒ `-Scenario both/transfer` 起不来，转账腿（SCT-05/06、EVT-06）无法验证。
3. **Collector/Prometheus 未起** ⇒ EVT-12/SCT-14 的指标真值链路暂不可验。

### 3.3 本轮状态

- 94 计数器不变：**77 / 3 / 13 / 1**（未签任何案）。
- 但 SCT-03 已从"未跑"推进到"**主链路证据齐、差 3 个子判据**"，是 16 案里最接近可签的一条。



## 4. 建议的下一步（需主人裁决两项）

1. **18202 遗留进程**（PID 7956，10-17 起）是否可停？不停则转账/取消类（SCT-05/06、EVT-06 的转账腿）只能换端口或不做。
2. **B4 六案**是否现在批"Workflow 运行模式 + CAR-11 升级"？不批则这 6 案无法推进，剩余可做的是 10 案（B2+B3+B5）。

按可执行性排序：**B2（4 案）→ B5（3 案，依赖消费线批准）→ B3（3 案）→ B4（6 案，待批）**。


---

## 5. 按主人 1020 裁决执行的结果

### 5.1 18202 遗留进程（已按三条件核对后停止）

| 条件 | 实测 |
|---|---|
| 监听 18202 | ✅ |
| 命令行为转账叶子 Java | ✅ `...TransferAgentApplication --server.port=18202` |
| 启动时间仍是 10-17 遗留 | ✅ `10/17/2026 19:39:00` |
| PID 是否为 7956 | ✅ 一致 |

处理后：`18202 free`；`9090/9092` 仍是原 PID 18024，未受影响；余额载体端口本来就是空闲。

### 5.2 运行说明（已改）

`Jiuwen高码载体手工E2E验证手册-1015.md` §2 已把目录闸更正为
`-WaitCatalogSec 60 -ExpectMatchable 5`，并写明原因（4 会被 3 内置 + transfer 卡凑满）与模型事实
（qwen3.7-flash 已 403，仅 qwen3.8-flash 可用；旧证据保留原标签不改写）。

### 5.3 SCT-03：三个子判据只齐 1 个，保持 NOT_RUN

| 子判据 | 实测 | 结论 |
|---|---|---|
| 工具原始 `COMPLETED` | `tool.query_balance` 的 `gen_ai.tool.output` = `{"handledBy":"balance-agent","balance":12800.5,"currency":"CNY","status":"COMPLETED"}` | ✅ |
| `TOOL_STATUS` | 工具 span 属性只有 `gen_ai.tool.input/name/output`，**无 `TOOL_STATUS`** | ❌ |
| 回放来源 + DEMO 标记 | `GET /api/v1/sessions/{id}` 的键里只有 `producer/systemKey/channel/tokenSource`，**无 source/DEMO/replay 字段** | ❌ |
| Meter | Collector/Prometheus 未起，`metric_fact=0` | ❌ |

证据：`tmp/test/jiuwen-manual-durable/sct03-probe-1020.json`。

### 5.4 EVT-10：五轮 span 唯一 owner 检查（证据已取）

连跑 5 轮（全部 exit=0、`qwen3.8-flash`），每轮结构完全一致：

| 项 | 实测（每轮相同） |
|---|---|
| trace 数 | 3（入口规划腿 / 余额叶子腿 / 入口作答腿） |
| span 总数 | 11 |
| `llm.qwen3.8-flash` | 4，分别挂在入口规划、余额叶子（2 次）、入口作答三个不同父节点下 |
| `tool.*` | `a2a_delegate` 1、`query_balance` 1 —— 与实际执行次数 1:1 |
| 其它 | `chain.IntentBankRouter`×2（分属两个 trace）、`chain.BalanceAgent`×1、`sub_agent.dispatch`×1、`http.request`×1 |
| adapter 重复 | **未发现**：`llm.*` / `tool.*` 只有 runtime 一套，无第二套命名 |

证据：`tmp/test/jiuwen-manual-durable/evt10-analysis.json`、`evt10-run1..5.log`。
**说明**：本案原判据还要求"投递前后 SQL 计数为 oracle"，本轮未取 SQL 计数，故只登记"span owner 检查通过"，不改状态。

### 5.5 EVT-06：运行期停叶子的取证（证据已取，不改 PASS）

- 起载体（入口 18200 + 余额 18201）→ 运行期 `Stop-Process` 停掉余额叶子 → 用新会话 `evt06-1020-01` 发请求。
- 入口路由到 `a2a:balance...`，随后审计轨记录真实失败码：

```
BANK_DEMO_TOOL_RESULT tool=a2a_delegate result={ok=false, code=REMOTE_UNAVAILABLE,
  message=ConnectException, remoteAgentId=balance-agent}
```

- 未观察到根 `TURN_FAILED`（仍缺），A2A 验真也在消费线里 ⇒ **按裁决不改 PASS**，只作运行期失败取证。
- 取证后已清理本轮载体进程，`18200/18201/18202` 均释放，平台 9090/9092 未动。

### 5.6 本轮未做（按裁决）

- SCT-08：需网关 + 原手机 UI（5174），本轮时间不够，未采；
- B5、消费线闭包、CAR-11、FE-11 第二套 Spring AI 栈：**未做**；
- EVT-12、SCT-14：等 Collector 与指标真值单独开；
- Workflow 五案：等 `bank-workflow-1019` 单独批 Task 0。


---

## 6. SCT-08 取证（2026-10-20，按主人口径：网关 + 回放两侧）

### 6.1 先排除一个污染：18300 上有 10-17 的遗留网关

首轮把网关起在 18300，随后发现该端口上原本就挂着一只 **10-17 19:41 启动的遗留网关**（`--upstream http://127.0.0.1:18201/query`）。
Windows 的 `SO_REUSEADDR` 允许两个进程同时 bind 同一端口 ⇒ **无法确定是哪份字节在服务**，首轮数据（3.6s、5 CHUNK、无 THINK）不可用。

按手册既定规则（FE-06 第二腿的做法）**改用唯一归属端口 18312 重跑**，并先用 `netstat` 确认 `listeners on 18312: 1`。
**18300 后续（11:51 由主人处理）**：旧 PID 20196（10-17 19:41）已停，现由 **PID 34424（10-20 11:51 启动）独占**，命令行仍是
`gateway.py --upstream http://127.0.0.1:18201/query --port 18300`。但 18201 当前未启动，**发到 18300 的请求到不了业务**。

### 6.2 网关侧证据（有效轮，session `sct08-1020-02`）

| 项 | 实测 |
|---|---|
| 模型 | `qwen3.8-flash` |
| 入口 | 18200，目录闸 `ExpectMatchable 5`（`matchableIntents=5`） |
| HTTP | 200 |
| 总耗时 | **13.084 s** |
| 首个 THINK | **5.366 s** |
| 首个 CHUNK（TTFT） | **12.636 s** |
| 事件数 | THINK **15** 段、CHUNK **10** 段、COMPLETE 1 |
| 分段结论 | THINK 与 CHUNK 是两种独立事件类型，且首 THINK 与首 CHUNK 相隔 **7.27 s**，**互不冒充** |

证据：`tmp/test/jiuwen-manual-durable/sct08-gateway-timeline.json`、`sct08-gateway-stream.txt`。

### 6.3 平台回放侧证据（同一 session）

| 项 | 实测 |
|---|---|
| 会话 | 1 turn，`aiMessage` = 最终正文（含 12,800.50） |
| `ttftMs` | **null** ⇒ 平台侧 TTFT = `NOT_IMPLEMENTED`（**未用 durationMs 1197 填充**） |
| `payloadAvailable` | **false** |
| 思考字段 | **不存在**：`thinking` / `reasoning` / `reasoningContent` / `thought` 均无 |
| trace | `traceId` 已挂，3 条 trace、span 含 `chain.IntentBankRouter` / `chain.BalanceAgent` / `tool.a2a_delegate` / `tool.query_balance` / `llm.qwen3.8-flash` |

⇒ **回放只能看到最终 `aiMessage`，看不出思考流与正文是两段**。

### 6.4 判定：SCT-08 保持 NOT_RUN

缺的字段（按主人要求逐条记下）：

| 缺失项 | 影响 |
|---|---|
| `thinking` / `reasoning` / `reasoningContent`（或等价的思考事件数组） | 回放无法区分思考流与正文 |
| `ttftMs` 恒 `null` | 平台侧 TTFT 不可得，只能记 `NOT_IMPLEMENTED` |
| `payloadAvailable = false` | 无 payload 可展开，思考事件即使上报也无处呈现 |
| `source` / `DEMO`（附带发现） | SCT-03 的"来源 + DEMO 标记"同样取不到 |

**网关侧是可用的**（THINK/CHUNK 分段、TTFT 实测 12.636s），**平台侧缺字段**，所以按裁决**不签 SCT-08**。

### 6.5 本轮边界

未签 SCT-03 / EVT-06 / EVT-10；未起 8080；未建消费线；未建 Workflow 闭包。
本轮启动的网关（18312）与载体（18200/18201）已全部停止；18300 的 10-17 遗留网关未动；9090/9092 仍为原 PID 18024。


### 6.6 当前环境状态（2026-10-20 11:56 实测）

| 端口 | 状态 | 说明 |
|---|---|---|
| 18300 | **PID 34424**（python，10-20 11:51:54 启动） | 新网关独占；上游指向 18201；旧 PID 20196 已停 |
| 18200 / 18201 / 18202 | **均 free** | 载体未起；18300 的请求到不了业务 |
| 9090 / 9092 | PID 18024（10-17 18:36:55） | 观测平台，未动 |

⇒ 要打余额轮次，**必须先起 18201**（余额叶子）；若要验入口路由，还需 18200。
18300 这只新网关本身可用，但 upstream 指向叶子，直接打它只能验证叶子路径、验不了入口与目录闸。


### 6.7 入口链复跑（2026-10-20 11:59，18200 + 18201 同时起）

命令要点：`-Scenario balance -Keep -ModelName qwen3.8-flash -WaitCatalogSec 60 -ExpectMatchable 5`，
随后直接向入口 `POST /query`（新会话 `sct03-1020-03`），等 40s 导出后核对。

| 项 | 实测 |
|---|---|
| HTTP | 200，正文 52,307 字节，**15.35 s** |
| trace | 3 条；span 含 `chain.IntentBankRouter`、`chain.BalanceAgent`、`tool.a2a_delegate`、`tool.query_balance`、`llm.qwen3.8-flash`、`sub_agent.dispatch`、`http.request` |
| `tool.query_balance` 输出 | `{"handledBy":"balance-agent","balance":12800.5,"currency":"CNY","status":"COMPLETED"}` ✅ |
| `TOOL_STATUS` | 两个工具 span 的属性里 **均为 0 命中** ❌（只有 `gen_ai.tool.input/name/output`） |
| 会话字段 | 含 `producer/systemKey/channel/tokenSource`；**无 source / DEMO / replay** ❌ |
| `ttftMs` / `payloadAvailable` | `null` / `false`（与 SCT-08 同一缺口） |
| Meter | Collector 未起，`metric_fact=0` ❌ |

**判定不变**：SCT-03 仍为 NOT_RUN（子判据 1/3）。本轮仅再次确认：
余额工具原始结果是 `COMPLETED`，但平台既没有 `TOOL_STATUS`，也没有来源/DEMO 标记，Meter 也缺。

清理：本轮起的 18200/18201 已停；18300 的网关（PID 34424）未动；9090/9092 仍 PID 18024。
