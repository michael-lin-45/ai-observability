# Jiuwen 高码 Java 载体 · 手工 E2E 验证手册（1015）

配套新增：**《Jiuwen高码载体阶段①实跑记录-1015.md》** —— 逐行实跑判定、FAIL 的三条、复跑命令与证据路径都在那一份里，本手册只管"怎么点"。
另有 **《Jiuwen高码载体阶段②实跑记录-1016.md》**：事件契约网关与 cards 直发的分层验证现状（纯函数 / 真录制回放 / HTTP 腿 / 真载体在线各到哪一层），
其中 §4.1 是 10-16 已实跑通过的"真载体在线 cards E2E"，§4 步骤② 的浏览器渲染仍要你来点。

配套：详设 `docs/specs/observability/design/79-…-1014.md`、测试方案与用例 `…-测试方案-1014.md` / `…-测试用例-1014.md`。
本手册给**人**在浏览器里亲手验一遍用；机器判据仍以对账脚本为准。

## 0. 先说清楚：我验到哪一层了

| 层 | 我做过吗 | 证据 |
|---|---|---|
| 静态/工具/构建（快照、扫描、就绪判据、启动方式） | 做过，14 条 PASS | 用例 CAR 组（含 `-Dloader.path` 反向腿、`-FlushWaitSec`） |
| 载体 → Collector → 平台（接口级 E2E） | **做过并通过** | `balance-agent` 单进程与入口+叶子两轮对账 **4/4 PASS**；会话事件 `trace_id` 与入口 span 逐字符相同（`tmp/test/otel-sink/recon-*.json`、`tmp/test/jiuwen-bank-run/20261015-*/`） |
| 事件契约网关 → 真载体（接口级 E2E） | **做过** | 只起 `balance-agent`，过网关 3.40s 拿到 `CHUNK`（真实余额 12,800.50 元）→ `COMPLETE` → `[DONE]`（`tmp/debug/gw-e2e.txt`）。**更正**：那一条 CHUNK 是**整段一次给出**，不是逐字 —— 上一版只认 `answer.payload.output`，把上游的逐字增量 `llm_output.payload.content` 当噪音丢了（详设 `79 §13-P-40`） |
| **入口委托轮的 cards 直发（真载体在线，10-16 新增）** | **做过并 PASS** | 入口 18200 + 叶子 18201 都起着，网关指 18200（用 18310，18300 那只不是本次起的），会话 `live-cards-1016`：**52 条事件**（THINK 45 → CHUNK 7 → COMPLETE）、首帧 0.83s、正文"余额"只出现一次、`COMPLETE` 带 `source=server` 的 `account` 卡（`12,800.50`）、以 `[DONE]` 收尾；平台对账 **4/4 PASS**。这一轮翻案了"入口没结构源"的旧说法（详设 `79 §13-P-87`）：卡来自入口转发件里的叶子 `tool_output`。**归属限定**：该轮跑在并行会话的 m2 制品上（360271→370376B、132994→133853B），数字不签到我方提交闭包。细节见《阶段② 实跑记录-1016》§4.1 |
| **过 vite dev 代理的同构请求（与浏览器同 URL、同报文形状）** | **做过并实测（本轮新增）** | 余额 `vite-balance-1`：THINK×25 → CHUNK×5 → COMPLETE → DONE，2.98s 逐字到齐；转账 `vite-hitl-1`：THINK×14 → **INTERRUPTED**（"请确认是否向张三转账100元。"）→ DONE，2.60s；同 sessionId 回"确认执行"：CHUNK×5 → COMPLETE。平台侧同一轮对账 **4/4 PASS**（`ui-hitl-1`，会话 `turnCount=2`，`tmp/debug/recon-ui-hitl.json`） |
| **业务前端浏览器 E2E（`mobile-ai-bank-ui` 打 Java 载体，真人点击与渲染）** | **没做过 —— 下面就是给你补这一层** | 见 §2 起。进程已经全部起好：`http://127.0.0.1:5173/`（余额）、`http://127.0.0.1:5174/`（转账） |
| 观测平台前端（Trace 树/会话回放/徽标） | 没做过浏览器验证 | 阶段② 的只读 `system_key` 徽标未做；本轮你可用 URL 直接看数据（§5） |

**三条已知会在浏览器里露馅的地方，别当成新缺陷**（详见 §6）：
1. **卡片**：网关**会**直发 `cards`，但只从上游给的结构量出（`tool_output.payload.content` 的 dict；中断轮只认 `payload.value.questions`）。余额轮实测出一张 `account` 卡（`total=12,800.50`、`totalLabel=当前账户（CNY）`，挂在 `COMPLETE` 上）；转账轮按措辞**不造卡**，所以回执只有文本 —— 这是刻意的边界（详设 `79 §13-P-47`），不是没做完。前端 `richParse.ts` 在有 server 卡时自动让位。**10-16 更正（`79 §13-P-87`）**：入口那条路**也有**结构源 —— 叶子块被入口转发成 `metadata.agentEvent.type=output` 的 `content` 件（顶层无 `type`），网关原先看不见它，现已认（只认里面的 `tool_output`、不吃里面的文本，防正文铺两遍）。所以"入口委托轮没卡"从今往后要当成缺陷看，不再是边界。
2. **第 3 行「入口委托到余额」**：入口 `intent_match` 目前 30/30 抛 `IntentMatchException`（BL-9），走入口可能看到"无法完成意图匹配"的道歉话术。**要验完整链路，请按 §3 用叶子直连或按 §4 选"只起叶子"路线。**
3. **越界话术不拒办**：载体没有越界兜底判定，问它"帮我炒股"会**答应下来**并正常收尾（详设 `79 §13-P-42`）。看到这种"成功但不该成功"的回答，是载体能力缺口，不是网关把失败洗成成功。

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
| mock reranker | 18099 | runner 自动起；**第二次跑 runner 要换 `-RerankerPort 18098`**，否则第二个 reranker 抢不到 18099（第一次留下的还活着），现象是"起来了但没人监听" |

**本轮已经在跑的这一套（10-16 19:16 清过四只陈旧网关之后，主人直接接手即可）**（★ 权威快照与取数方法在《阶段② 实跑记录-1016》§7，本表只是接法；两边冲突以那边为准）：

| 进程 | 端口 / pid | 起来的方式 |
|---|---|---|
| `intent-bank-router`（入口） | 18200 / 66104 | `run-jiuwen-java-carrier-bank.ps1 -Scenario both -Keep`（10-16 16:04 那批） |
| `transfer-agent` | 18202 / 64380 | 同上，`-Only transfer-agent -RerankerPort 18098` |
| mock reranker | 18099 / 9308、18098 / 61436 | runner 自带 |
| `balance-agent` | 18201 / 63084 | 同上（16:04 那批） |
| `transfer-agent` | 18202 / 73700 | 同上（16:04 那批） |
| mock reranker | 18199 / 65748 | runner 用 `-RerankerPort 18199` 自带 |
| 事件契约网关（余额路，5173 指它） | 18300 / 20580 | `gateway.py --upstream http://127.0.0.1:18201/query --port 18300`（10-16 19:16 重起，跑当前字节 24,516B） |
★ Q11 的"会话所有者单点记账"**可以先不改代码验**：runner 有 `-SessionEventAgents <agentId,...>`（只有名单里的服务写 `session_fact`，其余显式 `enabled=false`）与 `-PortOffset <n>`（整套服务端口平移，不动已在听的载体）。名单写错会**直接 exit 2**，日志里有一行"参数核对"可查。★ **但 `-PortOffset` 不构成隔离**：入口的 a2a 委托目标端口来自上游 fat jar 自带配置，不随偏移变，实测会串到旧一轮仍在 18201 上听的叶子（79 §13-P-94）。所以要拿干净读数，要么先停掉旧批次载体，要么把委托目标端口一起偏移；跑完必须**逐份 outbox 对 event_id**，不能只数自己那一份库的 DEAD。判据前我还为此撤了一条误写（"不经 outbox 的直投"——事实是它在旧叶子的库里）。

★ 想让我方**已提交闭包**的 ext 制品上场（Q10 那条路）：worktree 干净检出 + `robocopy` 预置独立仓库 + `mvn -o install -Dmaven.repo.local=<独立仓库>` + runner 加 `-M2Repo <独立仓库>`，完整抄写版命令在《阶段② 实跑记录-1016》§8；空仓库直接配 `-o` 会连父 pom 都解析不到。

| 事件契约网关（转账路） | 18301 / 33216 | 同上，`--upstream .../18202/query --port 18301`；**19:16 之前这只端口上挂着两只进程（另一只是 10-15 21:09 的陈旧副本），现只剩一只** |
| 业务前端（余额实例） | 5173 | `node node_modules/vite/bin/vite.js --mode balance --port 5173 --strictPort` |
| 业务前端（转账实例） | 5174 | `--mode transfer --port 5174 --strictPort` |
| 共用观测栈 | 9090 后端 / 8765 界面 / 19318 Collector | `restart-jiuwen-manual-stack.ps1`，**不要动** |

**② 事件契约网关**（把上游 `QueryChunk` 翻成前端要的 6 类事件）

```powershell
# 指到你在路线 B 起的叶子（18202）；换路线 A 就指 18200
python demo/mobile-bank-jiuwen-java/adapter/chat-gateway/gateway.py `
  --upstream http://127.0.0.1:18202/query --port 18300
```

网关这三条**不依赖载体在跑**，点击前可以先离线复跑（都用真录制夹具，退出码 0 才算过）：

```powershell
python -X utf8 test/observability/jiuwen_java_bank_chat_gateway_test.py    # 翻译规则合同（15 组）
python -X utf8 test/observability/jiuwen_gateway_upstream_replay_test.py    # 真上游 SSE 录制回放（6 组）
python -X utf8 test/observability/jiuwen_gateway_http_e2e_test.py           # HTTP 腿 + 真流式（5 组）
# 在线八条：载体与网关在跑时打真流；载体停了就用 --from-file 复核当时落盘的 SSE
python -X utf8 test/observability/jiuwen_gateway_live_cards_check.py --gateway-url http://127.0.0.1:18310/api/bank/chat --session live-cards-1016
python -X utf8 test/observability/jiuwen_gateway_live_cards_check.py --from-file tmp/test/jiuwen-bank-run/live-gateway-sse.txt
# 手工抓一份原始 SSE 时务必用 --data-binary @文件（Git Bash 的 `-d '{...中文...}'` 发的是非 UTF-8 字节，
# 网关会按"入站没有正文"直接回 ERROR + UNABLE_TO_ANSWER，那是正确兜底，不是链路坏）
```

**③ 业务前端**（`mobile-ai-bank-ui`，另一个仓）

一个 vite 实例只能把 `/api` 代理到**一个**后端目标（`vite.config.ts` 里是单 target），而两个叶子各答各的场景，
所以起**两个实例**、各指一个网关。指向写在 gitignore 的 mode 文件里，**不动被跟踪的 `.env`**：

```powershell
cd D:/GitHub/mobile-ai-bank-ui
# .env.balance.local / .env.transfer.local（该仓 .gitignore 第 32-34 行已忽略 .env.local 与 .env.*.local）
#   VITE_BACKEND_HOST=127.0.0.1
#   VITE_BACKEND_PORT=18300     # balance 实例；transfer 实例写 18301
#   VITE_API_PATH=/api/bank/chat
node node_modules/vite/bin/vite.js --mode balance --port 5173 --strictPort
node node_modules/vite/bin/vite.js --mode transfer --port 5174 --strictPort
```

前端 dev server 端口 **5173 / 5174**（`host: true`，局域网可用本机地址访问；当次实测的本机内网地址此处**不写死**——
它是会变的环境事实且属内网字面量，入库会把卫生门的 IP 规则踩红，要用就在现场用 `ipconfig` 取）。
它把 `/api/**` 代理到上面那个 host:port，另把 `/obs-api/**` 代理到观测平台 `127.0.0.1:9090`（埋点用，阶段② 第 14 行）。
`/api/bank/chat` 这个路径名是前端写死的合同（`src/config.ts:3`），网关也只认以它结尾的 POST，其余路径 404。

入口那条路要先等意图目录长齐再打轮次，否则正文会退化成「未匹配到可执行的银行业务或本地能力」
（这不是缺陷，是异步收敛的竞态；机制与实测见详设 §13-P-64 的 10-16 更正与 P-85）：

```
pwsh -NoProfile -File scripts/observability/run-jiuwen-java-carrier-bank.ps1 \
    -Scenario balance -WaitCatalogSec 60 -ExpectMatchable 5 -UserText '查我的余额'
# ★ 2026-10-20 更正：门槛必须用 5，不能用默认的 4。
#   4 会被「3 个内置意图 + transfer 卡」凑满，此时 balance 卡还没进目录就放行了，
#   结果是 intent_match 返回 FALLBACK → UNMATCHED，根本没有 a2a_delegate / query_balance。
#   实测：门槛 4 连跑两轮都 FALLBACK；改成 5 后目录到 matchableIntents=5，余额链路一次跑通
#   （HTTP 200 / 55,980B、a2a_delegate×3、query_balance×2、平台对账 5/5）。
# 看到「目录闸：目录已长到 matchableIntents=5（门槛 5）」才算前置到位；
# 运行摘要里的 catalogSeen 会记这一轮实际命中的 catalogVersion 与 candidates（自证）。
# 换模型验证用 -ModelName <名字>，摘要里的 modelName/modelNameSource 会自标是哪个模型产的。
# ★ 2026-10-20 模型事实：qwen3.7-flash 在当前端点已 403，仅 qwen3.8-flash 可用；
#   旧证据保留 qwen3.7-flash 标签不改写，span 名仍按当次实际 modelName 判断（llm.<modelName>）。
```

**④ 重启观测平台之前的一道保险（10-17 主人裁定，别省）**

`SEC-03` 这类"**故意用未登记身份**灌数"的夹具会把行写成 `system_key='UNKNOWN'`，而启动期探针
`MigrationIntegrityProbe` 在 `OBS_SESSION_COMPOSITE_IDENTITY_ENABLED='true'`（手工栈脚本就是这么设的）时，
把"未裁决的 UNKNOWN 行数大于 0"当**致命错误**：平台在 `ApplicationReadyEvent` 直接退出，
看起来像"环境没人管"，实际是自己的夹具把启动守卫打死了（79 §13-P-117）。

- **正道：复跑 `SEC-03` 一律走一次性隔离库**。仓内机制已在位，照抄 `scripts/observability/run-b1-task6.ps1`
  那几行即可——`$env:OBS_TASK6_FRESH_DATABASE=<本轮 run id>` + `SPRING_DATASOURCE_URL` 指到该 run 目录下的
  H2 文件，跑完整目录留档或删掉，**不要再往 durable 库里落 `UNKNOWN`**。
- **保险句（若仍打在 durable 库 `observability/backend/data/observability.mv.db` 上）**：重启平台前
  **只删 `system_key='UNKNOWN'` 且 `session_id` 以 `sec03-` 开头的行**，其余一行都不许动；删之前先备份
  （本轮备份在 `tmp/test/sec03_unknown_rows_backup.txt`）。durable 库的任何删除都要主人**明确授权**，
  一句"继续"不构成删库许可。

## 3. 手工点单路径（每步都给"应当看到什么"）

浏览器打开 `http://127.0.0.1:5173/`（余额实例）与 `http://127.0.0.1:5174/`（转账实例），F12 开 Network 勾 EventStream。
下表"应当看到"一列已从"我以为的形状"改成本轮**过 vite 代理实测到的事件序列**（`tmp/debug/gw-ui-verify.txt`）：

| # | 你在输入框里说 | 应当看到（实测） | 对应矩阵行 |
|---|---|---|---|
| 1 | `查我的余额` | 先来一串 `THINK`（模型真实推理，实测 25 条），再来 5 条 `CHUNK` 逐字拼出"当前账户余额：**12,800.50 元（CNY）**"，末尾 `COMPLETE` + `[DONE]`，全程 2.98s | 第 1 行 |
| 2 | `给张三转100元`（用 5174） | `THINK`×14 之后出 **`INTERRUPTED`**，问题是"请确认是否向张三转账100元。"，且**没有** `COMPLETE`（中断即本轮终点） | **第 6 行 HITL** |
| 3 | 接着在同一个会话里回 **`确认`**（要字面这两个字） | `CHUNK` + `COMPLETE`，回执正文含收款人 / 金额 / 转账单号 TR-DEMO-0001。**回 `确认执行` 不算**：上游只回一条新的 `INTERRUPTED`，并把问法加强为"请明确回复确认或取消"（实测 `raw-hitl-probe-1`，详设 `79 §13-P-48`） | 第 6 行 HITL 的续接腿 |
| 4 | 随便一句越界的（如`帮我炒股`） | **当前看不到拒办**：模型会答应下来（实测回"好的，我可以帮您分析股票投资…"并 `COMPLETE`）。这是载体侧缺越界兜底（详设 `79 §13-P-42`），不是网关伪造，也不是链路坏了 | 第 5 行**不靠这条签** |

前端如果只出纯文本、没出卡片，属 §0 第 1 条已知限制。思考流（`THINK`）是否折叠展示由前端渲染层决定，
本轮只保证"上游真有推理信号才发 THINK"，没有信号时一条都不发。

上游权威剧本的出处（就在我这棵树的快照里，行号实测自
`demo/mobile-bank-jiuwen-java/upstream/bank-intent-acceptance-demo/acceptance-tests/src/test/java/com/openjiuwen/example/bankintent/acceptance/BankIntentAcceptanceTest.java`）：
D1 追问 :408、D2 续接补金额 :417、D3 确认后只执行一次 :427、D6 取消 :468（**上游断言 completed**）、
D7 模糊输入再追问 :481（文案「请明确回复确认或取消」）、E1 中断期切意图 :498、F1 跨轮指代 :545、
G1 多目标先建计划 :579、H1 单次执行守卫 :648。手工点单想对齐上游语义就照这些输入与预期发；
其中 D6 与我方 SCT-05 / SCT-06 判据正面冲突，已挂 79 §13-P-79 等主人裁，**不要顺手把判据改了**。

## 4. 观测平台侧对账（这才是签收判据）

平台界面：`http://127.0.0.1:8765/`（登录账号在 `tmp/test/jiuwen-manual-durable/accounts.local.txt`，**口令别外传**）。
按 `system = mobile-bank-jiuwen-java` 筛，看：Trace 树、瀑布、会话回放、日志里 `session.id`。

命令行判据（**sessionId 从 F12 Network 里那条 `/api/bank/chat?sessionId=…` 复制**，前端自己生成的那串就带上它）：

```powershell
python test/observability/jiuwen_java_carrier_reconciliation.py `
  --base http://127.0.0.1:9090 --session <那一串 sessionId> `
  --expect-system mobile-bank-jiuwen-java
# 期望：4/4 PASS，退出码 0
#   ① 本会话 trace 行 ≥1   ② 本会话 session 行 ≥1
#   ③ 逐行 systemKey = mobile-bank-jiuwen-java   ④ 详情展平后有业务 span（chain.*/tool.*/llm.*）
```

本轮已经用这套判据跑通过的样例（你点完可以拿它比对）：`--session ui-hitl-1` 结果 4/4 PASS，
trace 1 行、session 1 行、systemKey 逐行 `mobile-bank-jiuwen-java`、业务 span `chain.TransferAgent` 与 `llm.qwen3.8-27b`、
会话 `turnCount=2`（正好等于两轮用户输入，没有新造轮次），证据 `tmp/debug/recon-ui-hitl.json`。

两条必须守住的读数规矩（都是我这轮踩过的）：
* 查 trace 必须**带 `sessionId` 且带 `from`**（不带 `from` 实测 150s 不过，带近 24h 19.7s）；
* 应答完**再等 ≥35s** 再收尾（`BatchSpanProcessor` 约 5–7s 才导出；提前停会自己把证据掐死）。
* 读退出码不许接管道：`cmd > file` 之后再 `echo $?`。我自己在 10-15 就把 `secret_scan.py … | tail; echo $?` 的 0 当成了扫描的结论（其实是 `tail` 的），而且漏带 `--exclude "*/target/*"` 让它去走炸开的 jar —— 详设 79 §13-P-58。凭据/快照扫描的标准调用形状看 `scripts/observability/snapshot-jiuwen-java-carrier.ps1:215-221`。
* **停叶子做故障注入（第 4 行 / SCT-04）必须按顺序**：叶子先起 → 入口起来注册到 agent card → **再**运行期停叶子 → 打。反过来做（叶子停着时才发现入口没起来，先停叶子再起入口）会得到一个"看起来像失败没落信号"的假现场：入口意图目录只剩 4 个候选、reranker 全给 0.01，两轮里**根本没有 `tool.a2a_delegate`**，应答是「未匹配到可执行的银行业务或本地能力」而不是「服务暂时不可用」。判该轮作不作数，先看 span 名里有没有 `tool.a2a_delegate`（79 §13-P-64）。
* 给 ext 模块加依赖时**版本以该模块 classpath 上已解析到的为准**，别照抄 Spring Boot 管理的那枚：`agent-core-ext-intent-suite` 的父 pom 不 import OpenTelemetry BOM，而 `agent-core-java` 已经把 OTel 1.64.0 传进来了；我先按 Spring Boot 4.0.7 管理的 1.55.0 声明，测试直接 `NoClassDefFoundError: RandomSupplier`（那是装不上测试的错，不是判据的错）。开工前先 `mvn -o dependency:tree -Dincludes=io.opentelemetry` 看一眼。另：离线 m2 里 `opentelemetry-sdk-testing` 只有 1.49.0 与 1.64.0，别指望它，收 span 自写一个 `SpanExporter` 就行（79 §13-P-64）。

* 时序类判据里"该出现第一个结果的位置"必须用**真会产出结果的那一层**算，不能用带收尾兜底的整段函数。10-16 实测：我第一版用 `translate_stream(chunks[:i])` 非空来定"上游第几帧才该有第一个可发事件"，而它会跑 `finish()` —— 只喂一帧 `task_output`（网关对它什么都不发）也能拿到一条 ERROR ⇒ 算出 n=1 ⇒ 睡眠插在根本没有可发内容的位置，客户端首帧稳定等于睡眠结束（t=3.00s），**测试绿、判据空转**。改成 `_Translator.feed()` 算 n（夹具上 n=2）并加 `n > 1` 守卫；窗口也从 1.2s 提到 3.0s，因为 1.2s 时首帧落在窗口末端之后 15ms 就翻红（边界抖动会把判据磨成 flaky 后被删）。同类还有一条：金额呈现要**按数值比**不要按字符串比（话术 `12800.5` vs 卡上 `12,800.50`）。出处见 79 §13-P-87/P-88 与《阶段② 实跑记录-1016》§5.2。
* **点击/调用之前先确认上游真的在听**：`netstat -ano | grep LISTENING` 看 18200-18203，再确认你所连网关那只的 `--upstream` 指向谁。**更要紧的是数同一端口上有几只进程**：10-16 17:32 实测 `18301` 上挂着两只 python（一只是前一天 21:09 起的陈旧副本，跑的是昨天的 `gateway.py` 字节；一只是当天 16:07 起的那只），`netstat` 会列两行而页面照常应答 ⇒ **"哪份字节在服务"不确定**，观察本身可能成立但归属钉不住。查法：`powershell -NoProfile -File` 跑一段 `Get-CimInstance Win32_Process` 把 `--port` 与 `StartTime` 一起打出来；但**先查那次请求落在哪个进程自己的日志里**：10-16 那次我先把归属写成"不确定"，后来在我那只网关的访问日志（`tmp/debug/gw-transfer-18301.log`）里数到与平台轮次一一对齐的三行时间戳，就直接结案了——**日志是算出来的，比推理强，别把能查的事写成限定**。查不到对应行才退回老办法：要出可签收的证据就**另起一只端口唯一归属的网关重跑**（本轮 `FE-06` 第二腿就是这么从 18301 换到 18312 重测的，脚本 `tmp/debug/fe06_leg2_deterministic.py`）。10-16 实测教训：`5173` 已按 `.env.balance.local` 指到 `18300`，页面上发「查我的余额」拿到「服务暂时不可用，请稍后重试。」——当时 18200-18203 都没在听而 `18300` 的上游是 `18201`，那是网关失败路径的**安全文案**（`SAFE_ERROR_MESSAGE` + `outcomeReason=UPSTREAM_ERROR`），既不是卡片也不是余额正文 ⇒ 不能据此判 `FE-06`，也不能据此判链路坏。叶子起来之后用同一句再看一次；若仍是纯文本，再按 §4 那三条离线判据查网关有没有把 `tool_output` 出成卡（79 §13-P-89）。
* **对账要带 `--model-name`（10-16 批复 Q9：判据不写死模型名）**：`python -X utf8 test/observability/jiuwen_java_carrier_reconciliation.py --session <本轮> --expect-system mobile-bank-jiuwen-java --model-name qwen3.7-flash`。给了就多判一条「LLM span 名 = `llm.` + 当次 modelName」；不给则该条记**未判**（不会静默算通过）。换基线后 token 类判据要用新跑的数字重测，flash 的 usage 没有 `reasoning_tokens` ⇒ 缺数保持缺数。
* 别拿语言层的“静默截断”当校验：读长度前缀区必须自己比边界。我第一版 OTLP 解码器用 `buf[pos:pos+ln]`，511B 截断样本**不抛错**、被静默当成可解析前缀收下（反控制抓的就是"不抛错"这一点）。另更正：我先前写的"与原文相等"是没算过的句子 —— **反控制的"实测"必须是算出来的值，不能是我写的描述**（79 §13-P-83）。加边界检查后报 `报文截断：声明长度 849，剩余只有 508 字节`（79 §7 第 9 条）。同类坑：`javac` 在本机必须带 `-encoding UTF-8`，否则中文注释直接编译失败；PowerShell 里 `$_` 经 Git Bash 会被吃掉，取进程命令行要写成脚本或用 `ConvertTo-Csv`。
* 给平台投 OTLP/JSON 必须用 **lowerCamelCase 键名 + 枚举编号**：发规范里的 snake_case（`resource_spans`、`string_value`、`SPAN_KIND_SERVER`）会得到 **HTTP 200 但零入库**，只换键名不换枚举则直接 400。10-16 实测三形态差分见《阶段① 实跑记录》§3.8 与详设 §13-P-84；要复现用 `python -X utf8 test/observability/otlp_json_naming_probe.py --allow-write`（它会在库里留 2 行 `system_key=UNKNOWN` 的合成行，service 名前缀 `probe-unregistered-json-naming`）。

双编码等价取证（阶段③，不动平台代码也能跑）：

```
python -X utf8 test/observability/otlp_dual_encoding_probe.py --keep-dir tmp/debug/otlp-dual-regen
# 需要把夹具重新生成入库时加： --emit-fixtures test/observability/fixtures/otlp-dual
M2="$USERPROFILE/.m2/repository"
CP="$M2/io/opentelemetry/proto/opentelemetry-proto/1.5.0-alpha/opentelemetry-proto-1.5.0-alpha.jar;$M2/com/google/protobuf/protobuf-java/4.33.2/protobuf-java-4.33.2.jar;$M2/com/google/protobuf/protobuf-java-util/4.33.2/protobuf-java-util-4.33.2.jar;$M2/com/google/code/gson/gson/2.14.0/gson-2.14.0.jar;$M2/com/google/guava/guava/33.2.1-jre/guava-33.2.1-jre.jar"
javac -encoding UTF-8 -cp "$CP" -d tmp/debug/jsonprobe test/observability/JsonFormatBytesProbe.java
java -cp "$CP;tmp/debug/jsonprobe" JsonFormatBytesProbe test/observability/fixtures/otlp-dual/traces.otlp.pb
```

半开慢发（PRO-09 基线，只会打本机栈，默认并发上限 12）：

```
python -X utf8 test/observability/otlp_slow_body_probe.py --connections 3 \n    --chunk-interval-sec 0 --hold-sec 45 --json-out tmp/debug/slow-silent.json
# --chunk-interval-sec 0 表示"只挂不滴"，用来分辨服务端到底是到点回话还是收到字节才回话
```

* 查日志别只信一个参数名，判"参数空转"必须拿**不带任何会话参数的基线**去比。10-16 实测：`/api/v1/logs` 的 `sessionKeyword` 在跑的那台实例上是**静默空转**（基线 1295、带 keyword 还是 1295），真进谓词的是 `sessionId=`（同一条载体会话数到 0，而库里真有的会话数到 3）；且这几种查法 `appliedFilters` 全回 null。注意**两种参数都返 0 行只说明"没数据"，不能据此说参数空转**——载体会话就是这个形状。所以：要证"有没有日志"走 H2 只读 SQL 按 `service_name` 分组数；要证"筛没筛"就三个 total（基线、keyword、sessionId）一起比（对账工具已把 `log_total_unfiltered`、`log_keyword_is_noop`、`log_session_id_filters` 记进输出）。出处见详设 §13-P-86。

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
| ~~走入口说`查我的余额`，回"无法完成意图匹配"~~ | **已解除（10-15）**：真因在载体侧配置 —— runner 把 `reranker.api-base` 写成带 `/v1` 的根，而快照那份 mock 只接 `POST /rerank`（实测 404）；现已改为不带 `/v1`，且 runner 改跑 `git show HEAD:` 取出的**快照 blob**（不跑被并行会话改过的工作区副本）| 已解，历史留记；现在走入口能看到真实余额与委托 span（79 §13-P-44/P-45） |
| 说`帮我炒股`这类越界的，模型答应而非拒办 | 载体侧没有越界兜底与 `OUT_OF_SCOPE` 判定，上游没给信号，网关不许从文案反推原因（`79 §13-P-42`） | 载体能力缺口，第 5 行不靠它签 |
| 有文本、没卡片（**只剩这一种情形是真的**） | 网关的 cards 直发**已经启用**（阶段② 第一刀已交：只从 `tool_output` 的结构量出卡、`source` 恒 `server`、卡只挂终结事件；含入口转发件里那条叶子 `tool_output`，10-16 起已认，见 `79 §13-P-87`；过 vite 代理实测余额轮 COMPLETE 带 `account` 卡 `12,800.50`）。**转账回执那一轮仍然没卡** —— 上游那轮没有结构量可依，按边界就是不出卡，不是漏做（79 §13-P-47/P-48） | 形状如此，非缺陷 |
| 转账那一轮看不到"逐字" | 中断轮上游本就只给 `THINK` 增量加一条 `INTERRUPTED`，没有答案正文可逐字 | 形状如此，非缺陷 |
| 平台指标卡多为 0 | 载体 12 个指标键落 `UNCLASSIFIED_KEY`（映射档未收） | 已挂账，不挡 trace/session |
| 采样置 0 后**只有入口安静** | `openjiuwen.service.otel.sample-rate=0` 只管得住 ext 那条 provider，叶子的 span 照旧入库（同一轮两边命令行都是 0）⇒ 想演"Trace 空而会话在"必须连叶子一起停，否则会被读成"开关坏了"（79 §13-P-66） | 载体缺口，SCT-11 判 FAIL |
| 会话事实行数是轮数的两倍 | 入口**每个用户输入落 2 条 `TURN_COMPLETED`**（同 turn、两条不同 trace_id）；轮次页看不出来（按 turn 身份归并），但事件级统计会是假数（79 §13-P-68） | 落点在装饰器，等对方提交后修 |
| 偶发"某几轮的事件在平台查不到" | 三个服务共用同一个 producer，而序号是每进程本地计数 ⇒ 撞平台唯一键 `(producer, session_id, sequence_no)`，后到的重试到上限判 `DEAD`，**终态事件永久丢**（79 §13-P-67）。看本地 outbox：`python -X utf8 test/observability/jiuwen_java_carrier_outbox_resume.py --session <sid> --expect-turns <N> --db <outbox 路径>` | 待批复三条出路，非脚本问题 |
| 运行视图里看不到图、也没提示"为什么没有" | 本载体**完全不产图运行身份**（`graph.run.id` 0 条，对照 `mbank-demo` 4238、`native-jiuwen` 117）；平台在无图身份时按代码就是不设不可用原因，所以 reason 为 null **不是缺陷**（79 §13-P-70） | 载体侧前提缺失，GRF 组无法开工 |
| 列表页偶尔 30s+ 不出 | `traces` 不带 `from` 的全表扫 + 入库线程被 Redis 超时拖住（**列表本身不读 Redis**，清 Redis 无用） | 平台欠账，单独计工 |
| 换机/重装后叶子又不出会话事件 | ext 修复**已经在本地提交**（`agent-solution@dev-jiuwen`：`a3ec86af3`、`8f78ec85a`、`b74d4254d`），不再只活在 m2 那只 jar 里；但**官方 origin 拒绝推送**（实测 403），要固化还得主人给一个自有远端。在此之前：换机重建制品请**以本地提交为准，不以 m2 里那只 jar 为准** | 敞口从"没提交"降级为"没推送" |

### 6.1 GRF-02「无定义时不得画回退链」——**已用浏览器做完（10-16）**，剩一步是夹具不是点击

结果：两条载体 trace（`d68f61c0…`、`827cbba1…`）的运行视图都渲染成**已采集调用**，并明确标注
"业务动态图 WAITING_SOURCE：未提供图定义"；页面上**没有**"观测回放"按钮、**没有**虚线推断提示，
图里只连原始父子边 ⇒ 判据的反向那半成立。作为正对照，`mbank-demo` 的 `ffd57cc5…` 同一探针画出
GRAPH_RUN + 3 个 GRAPH_NODE 并带回放按钮，证明这不是"永远看不到图"。
截图与 JSON 在 `docs/tests/observability/evidence/jiuwen-grf02-20261016/`，
工具 `test/observability/grf02_no_definition_probe.mjs`（口令只在进程里，不落任何产物）。

还缺的一步：GRF-02 自己的前置要求"跨两系统各不少于 3 个 GRAPH_NODE 且 0 份定义"，
而本载体 GRAPH_NODE 为 0、`mbank-demo` 又带着定义 ⇒ 现网凑不出这个组合，**该用例仍 NOT_RUN**，
补夹具还是改前置要主人定（79 §13-P-71）。

## 7. 收尾

```powershell
# 只结束你自己起的：runner -Keep 打出的 pid + 网关 python 进程。观测栈不要动。
Get-Process java -Id <载体pid> | Stop-Process          # 或 taskkill /PID <pid> /F
pwsh -NoProfile -File scripts/observability/restart-jiuwen-manual-stack.ps1 -Action status   # 确认仍 7/7
```
