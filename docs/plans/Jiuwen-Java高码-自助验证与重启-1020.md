# Jiuwen Java 高码：自助验证、重启与 Spring AI 对比（2026-10-20）

> 依据：`docs/tests/observability/Jiuwen高码载体手工E2E验证手册-1015.md`（下称"1015 手册"）+ 本机实测端口/进程 + 仓内源码。
> 本文只写"照着做"的步骤，判据细节仍以 1015 手册为准。

## 0. 本机当前状态（2026-10-20 07:10 实测）

| 端口 | 状态 | 说明 |
|---|---|---|
| 9090 / 9092 | **在听**（PID 18024，java，10-17 18:36 起） | 观测后端 |
| 8765 | **在听**（PID 21688，node） | 观测前端 |
| 4317 / 4318 | **空闲** | OTel Collector 没起 |
| 9091 | 空闲 | Prometheus 没起 |
| 18200/18201/18203/18204 | **空闲** | Jiuwen 载体没起 |
| 18202 | **被占**（PID 7956，java） | 10-17 遗留的 transfer-agent（旧闭包），不是本轮起的 |

⇒ 现在的状态是"观测平台活着、载体没起"。手工验证第一步要从起载体开始。

## 1. 手工验证：四步

### 第 1 步：确认观测栈状态（只读）

```powershell
pwsh -NoProfile -File scripts/observability/restart-jiuwen-manual-stack.ps1 -Action status
```

期望：`Recorded phase=READY; alive=...`。这一步**不清库、不动别人进程**。

若显示未就绪，再执行第 4 节的"重启观测栈"。

### 第 2 步：起 Jiuwen Java 载体（按需选路线）

**路线 A（验入口路由，三服务）**

```powershell
pwsh -NoProfile -File scripts/observability/run-jiuwen-java-carrier-bank.ps1 -Scenario transfer -Keep
```

**路线 B（先验前端，只起转账叶子，绕开入口 BL-9）**

```powershell
pwsh -NoProfile -File scripts/observability/run-jiuwen-java-carrier-bank.ps1 `
     -Only transfer-agent -UserText '给张三转100元' -Keep -FlushWaitSec 5
```

- `-Keep` = 跑完不关服务，并把 pid 打给你。
- 端口固定：入口 18200 / 余额 18201 / 转账 18202 / mock reranker 18099。
- **第二次跑 runner 必须换 `-RerankerPort 18098`**，否则 18099 被上一轮占着，现象是"起来了但没人监听"。
- ⚠️ 本机 18202 目前被 10-17 的遗留进程占着。要跑 transfer 叶子，先确认那只（PID 7956）能不能停；不停就只能改端口偏移（`-PortOffset`），但**偏移不构成隔离**（入口委托目标端口不随偏移变），读数据时会串到旧叶子。

### 第 3 步：起事件契约网关（前端要它才有点单界面）

```powershell
python demo/mobile-bank-jiuwen-java/adapter/chat-gateway/gateway.py `
  --upstream http://127.0.0.1:18202/query --port 18300
```

- 路线 A 就把 `--upstream` 指到 18200。
- 前端（另一个仓 `mobile-ai-bank-ui`）：`node node_modules/vite/bin/vite.js --mode transfer --port 5174 --strictPort`，`.env.transfer.local` 里 `VITE_BACKEND_PORT=18301`（或 18300，与网关一致）。
- 点单路径与"应当看到什么"：1015 手册 §3 的四行表（余额 5 条 CHUNK、转账出 INTERRUPTED、回"确认"才 COMPLETE）。

### 第 4 步：平台对账（这才是判据）

浏览器打开 `http://127.0.0.1:8765/`，按 `system = mobile-bank-jiuwen-java` 筛。

命令行判据（sessionId 从 F12 的 `/api/bank/chat?sessionId=…` 复制）：

```powershell
python test/observability/jiuwen_java_carrier_reconciliation.py `
  --base http://127.0.0.1:9090 --session <sessionId> `
  --expect-system mobile-bank-jiuwen-java --model-name <本轮模型名>
# 期望 4/4 PASS、退出码 0
```

四条：① trace 行 ≥1 ② session 行 ≥1 ③ 逐行 systemKey 正确 ④ 详情展平后有业务 span（`chain.*` / `tool.*` / `llm.*`）。

## 2. 重启：先分清"两个栈"

| 要重启什么 | 用哪个脚本 | 管什么 |
|---|---|---|
| **观测平台**（9090 + 8765 + Collector，可选 swarm） | `scripts/observability/restart-jiuwen-manual-stack.ps1` | obs-backend、obs-frontend、collector、（可选）jiuwenswarm 后端与 web |
| **产品观测栈**（含 prometheus / agent 组件） | `observability/scripts/restart-observability-stack.ps1` | 按 `-Component`：collector / prometheus / backend / agent / frontend |
| **Jiuwen 载体**（18200-18202） | `run-jiuwen-java-carrier-bank.ps1`（不带 `-Keep` 就是跑完即停） | 六个业务服务 + mock reranker |

**只重启观测平台**：

```powershell
pwsh -NoProfile -File scripts/observability/restart-jiuwen-manual-stack.ps1 -Action restart
# 或 stop / start / status
```

**注意三条（都是踩过的）**：
1. **不要用 `restart-observability-stack.ps1` 做局部重启**做局部重启——组件参数在 restart 路径上会被忽略（`restart-observability-stack.ps1` 的 `-Component` 只做兼容、永远全栈）。
2. 脚本打印 `[READY]` 是**假信号**，必须自己轮询 `http://127.0.0.1:9092/actuator/health` 到 `UP`。
3. PowerShell 会话结束会连带回收子进程：**要服务长期活着，必须在本会话的后台任务里托管**，不能用一次性 `pwsh -File` 起完就关窗口。

## 3. 与 Spring AI 高码的能力差异

两边都是"Java 高码"，但**框架给的东西不一样**，我方补的东西也不一样。

| 能力 | Spring AI 高码（本仓 `src/main/java/com/mobileagent`） | Jiuwen Java 高码（agent-core-java + runtime + solution） |
|---|---|---|
| LLM span | Spring AI 有 Micrometer observation；我方再包一层 `ObsChatModel` 补 `ai.io.prompt/response` | 框架 OTel rail **原生**产 `llm.*` span，含 token/耗时 |
| 工具 span | Spring AI 有 tool calling observation；MCP 要自己写 `McpToolCallback` | 框架原生 `tool.*`，含 `tool.a2a_delegate` 跨 agent 委托 |
| Agent / 轮次 / 编排 | **框架没有**，靠我方 `AgentTracers` + `GraphTraceLifecycleListener` 手写图层 span | 框架原生 agent / task / team span，rail 有 11 个钩子 |
| 会话与事实 | 无原生概念，靠 `SessionBridge` 自己桥 | 有 session 事件通道（`/api/v1/sessions/events`，需 ingest token），写 outbox 保证不丢 |
| 业务指标 | 我方 `MetricsRegistry` / `TurnLifecycleMetrics` 手动埋，走 OTLP metrics（delta） | **框架不产业务 metrics**；载体只发 traces + session events，指标要靠 agent-solution 运维指标或从 trace 派生 |
| 语义约定 | `spring.ai.*` + 自定义 `mobile-ai-bank*` tracer 名 | `gen_ai.*` / `chain.*`，与平台 disposition 表对齐 |
| 工具失败/取消 | 要在 advisor 或 tool 回调里自己埋 | 框架 rail 钩子可直接取；**本包已补 `ToolResultEvidence`**（只认精确 false+code 或 CANCELLED） |
| 白盒成本 | 每个新能力都要写新 tracer + 包装类，随业务膨胀 | 框架覆盖大部分语义，我方只补"业务真值" |

**一句话**：Spring AI 强在模型/工具抽象与生态，**但 agent 级语义要自己造**；Jiuwen 强在编排语义原生可观测，**但业务指标与业务结果要自己补**（后者正是本包 `0.1.17-obs-tool-result-1` 在做的）。

## 4. 常见"假失败"（别当新 bug）

1. **不带 `from` 查 trace** 会 150s 超时（带近 24h 约 20s）。
2. **应答后立刻停服务** → BatchSpanProcessor 还没导出（约 5–7s），证据被自己掐死；至少等 35s。
3. **Git Bash 里 `-d '{...中文...}'`** 发的是非 UTF-8 字节，网关按"无正文"回 ERROR，那是正确兜底。
4. **同一端口挂着两只网关**时，页面照常应答但你不知道哪份字节在服务 —— 先查进程启动时间，再查访问日志。
5. **`SERVER__PORT` 环境变量**（本机 55012）会被 Spring 当成 `server.port`，覆盖测试里的 `server.port=0` —— 起服务/跑测试前先清掉。
