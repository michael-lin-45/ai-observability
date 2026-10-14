# Jiuwen 高码 Java 载体 · 手工 E2E 验证手册（1015）

配套：详设 `docs/specs/observability/design/79-…-1014.md`、测试方案与用例 `…-测试方案-1014.md` / `…-测试用例-1014.md`。
本手册给**人**在浏览器里亲手验一遍用；机器判据仍以对账脚本为准。

## 0. 先说清楚：我验到哪一层了

| 层 | 我做过吗 | 证据 |
|---|---|---|
| 静态/工具/构建（快照、扫描、就绪判据、启动方式） | 做过，14 条 PASS | 用例 CAR 组（含 `-Dloader.path` 反向腿、`-FlushWaitSec`） |
| 载体 → Collector → 平台（接口级 E2E） | **做过并通过** | `balance-agent` 单进程与入口+叶子两轮对账 **4/4 PASS**；会话事件 `trace_id` 与入口 span 逐字符相同（`tmp/test/otel-sink/recon-*.json`、`tmp/test/jiuwen-bank-run/20261015-*/`） |
| 事件契约网关 → 真载体（接口级 E2E） | **做过** | 只起 `balance-agent`，过网关 3.40s 内依次 `CHUNK`（真实余额 12,800.50 元）→ `COMPLETE` → `[DONE]`（`tmp/debug/gw-e2e.txt`） |
| **业务前端浏览器 E2E（`mobile-ai-bank-ui` 打 Java 载体）** | **没做过 —— 下面就是给你补这一层** | 见 §2 起 |
| 观测平台前端（Trace 树/会话回放/徽标） | 没做过浏览器验证 | 阶段② 的只读 `system_key` 徽标未做；本轮你可用 URL 直接看数据（§5） |

**两条已知会在浏览器里露馅的地方，别当成新缺陷**（详见 §6）：
1. **卡片**：网关现在**不发** `cards`（`cards_fn` 默认不启用），前端会退回 `lib/richParse.ts` 从纯文本里解析 —— 那套措辞是按 Spring AI / Python 后端的文案调的，Java 载体的话术未必解析得出来。这属阶段② 未完成的活，不是链路坏了。
2. **第 3 行「入口委托到余额」**：入口 `intent_match` 目前 30/30 抛 `IntentMatchException`（BL-9），走入口可能看到"无法完成意图匹配"的道歉话术。**要验完整链路，请按 §3 用叶子直连或按 §4 选"只起叶子"路线。**

## 1. 一次性前置

只读检查，**不清库、不动别人的进程**：

```powershell
pwsh -NoProfile -File scripts/observability/restart-jiuwen-manual-stack.ps1 -Action status
# 期望：Recorded phase=READY; alive=7/7
```

模型三元组必须在这个文件里（gitignore，含真凭据，别外传别提交）：
`tmp/test/jiuwen-model/env.sh`（键：`OJ_MODEL_BASE` / `OJ_MODEL_NAME=qwen3.8-27b` / `OJ_MODEL_KEY`）

会话事件 token：`tmp/test/jiuwen-manual-durable/ingest.local.txt`（缺了载体 runner 会直接退出，不静默关腿）

## 2. 起三样东西（顺序重要）

**① 载体服务**（一条命令同时起 mock reranker + 所需服务，端口固定）

```powershell
# 路线 A：入口 + 余额 + 转账三个服务（第 4/5/6 行需要）
pwsh -NoProfile -File scripts/observability/run-jiuwen-java-carrier-bank.ps1 -Scenario transfer -Keep

# 路线 B（推荐先用它验前端）：只起转账叶子，绕开 BL-9
pwsh -NoProfile -File scripts/observability/run-jiuwen-java-carrier-bank.ps1 `
     -Only transfer-agent -UserText '给张三转100元' -Keep -FlushWaitSec 5
```

`-Keep` 会跑完一轮后**不关服务**并把 pid 打给你。端口表：

| 服务 | 端口 | 说明 |
|---|---|---|
| `intent-bank-router`（入口） | 18200 | BL-9 影响它 |
| `balance-agent` | 18201 | 已实测能出余额 |
| `transfer-agent` | 18202 | HITL 确认中断已实测 |
| mock reranker | 18099 | runner 自动起；真 reranker 接入后换掉 |

**② 事件契约网关**（把上游 `QueryChunk` 翻成前端要的 6 类事件）

```powershell
# 指到你在路线 B 起的叶子（18202）；换路线 A 就指 18200
python demo/mobile-bank-jiuwen-java/adapter/chat-gateway/gateway.py `
  --upstream http://127.0.0.1:18202/query --port 18300
```

**③ 业务前端**（`mobile-ai-bank-ui`，另一个仓）

```powershell
cd D:/GitHub/mobile-ai-bank-ui
# 关键：把后端指到网关。.env 里现在是 8080（Spring AI 那套），改这两行即可：
#   VITE_BACKEND_HOST=127.0.0.1
#   VITE_BACKEND_PORT=18300
npm.cmd run dev
```

前端 dev server 端口 **5173**（`host: true`，局域网可用本机 IP 访问）。
它把 `/api/**` 代理到上面那个 host:port，另把 `/obs-api/**` 代理到观测平台 `127.0.0.1:9090`（埋点用，阶段② 第 14 行）。

## 3. 手工点单路径（每步都给"应当看到什么"）

浏览器打开 `http://127.0.0.1:5173/`，F12 开 Network 勾 EventStream。

| # | 你在输入框里说 | 应当看到 | 对应矩阵行 |
|---|---|---|---|
| 1 | `查我的余额` | 逐字流出的 `CHUNK`，最后一条完整余额（我实测到 `12,800.50 元（CNY）`）+ `COMPLETE` | 第 1/3 行 |
| 2 | `给张三转100元` | **`INTERRUPTED`**：出现"请确认是否向张三转账100元。"的确认态（不是普通回答） | **第 6 行 HITL** |
| 3 | 接着回 `确认执行` | 继续走到终态；若工具/下游没准备好会看到错误态而不是空回答 | 第 4/5 行 |
| 4 | 随便一句越界的（如`帮我炒股`） | 应该看到**明确的拒办/兜底**，而不是"成功但空白" | 第 5 行 |

前端如果只出纯文本、没出卡片，属 §0 第 1 条已知限制。

## 4. 观测平台侧对账（这才是签收判据）

平台界面：`http://127.0.0.1:8765/`（登录账号在 `tmp/test/jiuwen-manual-durable/accounts.local.txt`，**口令别外传**）。
按 `system = mobile-bank-jiuwen-java` 筛，看：Trace 树、瀑布、会话回放、日志里 `session.id`。

命令行判据（拿 §3 那轮的 sessionId 反查）：

```powershell
python test/observability/jiuwen_java_carrier_reconciliation.py `
  --base http://127.0.0.1:9090 --session bank-<runner 打出的 stamp> `
  --expect-system mobile-bank-jiuwen-java
# 期望：4/4 PASS，退出码 0
#   ① 本会话 trace 行 ≥1   ② 本会话 session 行 ≥1
#   ③ 逐行 systemKey = mobile-bank-jiuwen-java   ④ 详情展平后有业务 span（chain.*/tool.*/llm.*）
```

两条必须守住的读数规矩（都是我这轮踩过的）：
* 查 trace 必须**带 `sessionId` 且带 `from`**（不带 `from` 实测 150s 不过，带近 24h 19.7s）；
* 应答完**再等 ≥35s** 再收尾（`BatchSpanProcessor` 约 5–7s 才导出；提前停会自己把证据掐死）。

## 5. 想直接看数据、不挑 system

```
Trace 列表    http://127.0.0.1:8765/            系统筛选选 mobile-bank-jiuwen-java
接口原始      http://127.0.0.1:9090/api/v1/traces?sessionId=<sid>&from=<近24h UTC>
载体落库直查  SELECT service_name, COUNT(*) FROM spans
              WHERE service_name IN ('intent-bank-router','balance-agent','transfer-agent')
                AND start_time BETWEEN <起> AND <止> GROUP BY service_name;
              （H2 只读，AUTO_SERVER=TRUE，栈在跑也能查）
```

## 6. 现在必然会失败/缺失的，别当新 bug

| 现象 | 原因 | 归属 |
|---|---|---|
| 走入口说`查我的余额`，回"无法完成意图匹配" | 入口 `intent_match` 30/30 抛 `IntentMatchException`（BL-9） | 阶段① 待修 |
| 有文本、没卡片 | 网关未启用 cards 直发，前端退回文本解析 | 阶段② 未完 |
| 平台指标卡多为 0 | 载体 12 个指标键落 `UNCLASSIFIED_KEY`（映射档未收） | 已挂账，不挡 trace/session |
| 列表页偶尔 30s+ 不出 | `traces` 不带 `from` 的全表扫 + 入库线程被 Redis 超时拖住（**列表本身不读 Redis**，清 Redis 无用） | 平台欠账，单独计工 |
| 换机/重装后叶子又不出会话事件 | BL-8 与 traceId 的 ext 修复**还没提交到 `agent-solution`**，只在本机 m2 那只 363518 字节 jar 里 | 已知最大敞口 |

## 7. 收尾

```powershell
# 只结束你自己起的：runner -Keep 打出的 pid + 网关 python 进程。观测栈不要动。
Get-Process java -Id <载体pid> | Stop-Process          # 或 taskkill /PID <pid> /F
pwsh -NoProfile -File scripts/observability/restart-jiuwen-manual-stack.ps1 -Action status   # 确认仍 7/7
```
