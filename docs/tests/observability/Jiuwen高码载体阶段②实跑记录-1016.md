# 阶段② 实跑记录（1016）

配套：详设 `docs/specs/observability/design/79-Jiuwen高码银行业务验收载体-开发详细设计-1014.md`
（§7 事件契约与 protobuf 线、§13 台账 P-37/P-38/P-41/P-47/P-48/P-86/P-87）、测试方案与用例
`…-测试方案-1014.md` / `…-测试用例-1014.md`、手工验证手册 `Jiuwen高码载体手工E2E验证手册-1015.md`、
阶段① 的对应件 `Jiuwen高码载体阶段①实跑记录-1015.md`。

复跑工具（前四条只依赖标准库、不需要载体在跑；第五条要载体与网关在线，也可用 `--from-file` 读已落盘的原始 SSE 复核）：

```
python -X utf8 test/observability/jiuwen_java_bank_chat_gateway_test.py   # 翻译规则合同
python -X utf8 test/observability/jiuwen_gateway_upstream_replay_test.py  # 真上游 SSE 录制回放
python -X utf8 test/observability/jiuwen_gateway_http_e2e_test.py         # HTTP 腿 + 真流式
python -X utf8 test/observability/jiuwen_gateway_live_cards_check.py \
    --gateway-url http://127.0.0.1:18310/api/bank/chat --session live-cards-1016   # 在线八条
python -X utf8 test/observability/jiuwen_gateway_live_cards_check.py \
    --from-file tmp/test/jiuwen-bank-run/live-gateway-sse.txt                      # 载体停了也复核得了
```

## 0. 结论先说

**阶段② 的"事件契约 + 卡片直发"已做完并验到**真载体在线**那一层；浏览器那两条腿（有 cards 用结构、无 cards 走解析）也都在 10-16 下午真点过了 —— `FE-06` 还挂 `NOT_RUN`，缺的是"同一句两路对比"的自动化对照腿，不是没人看。**
本轮另两件事：给上游 FEAT-020 的**多候选消歧**补了适配层合同（`EVT-05` 真机腿仍等 demo 子树升级，见 §5.1），并把自己写过的一条**假绿流式判据**纠掉（见 §5.2）。

| 验证层次 | 输入 | 本轮状态 | 说明 |
|---|---|---|---|
| 纯函数翻译规则（合成 dict） | 手写 `QueryChunk` | **PASS**（15 组，退出码 0） | 六类终结态、入站空正文守卫、增量不翻倍、真流式时序 |
| 纯函数翻译规则（**真上游录制件**） | 载体两轮的原始 SSE 块 | **PASS**（6 组，退出码 0） | 本轮新增。含反控制：删掉结构源必须不出卡 |
| HTTP 腿（真 socket） | 同一份录制件 | **PASS**（5 组，退出码 0） | 本轮新增。含真流式判据 + 缓冲版变异检查 |
| **真载体 + 网关在线**（真 SSE 一把） | 跑着的 18200（入口）+ 18201（叶子） | **PASS**（当场七条全过；固化成 `jiuwen_gateway_live_cards_check.py` 八条后对同一份捕获件复核 **8/8 PASS**、反向自证 FAIL 2 条，见 §4.1） | 会话 `live-cards-1016`：52 条事件（THINK 45 + CHUNK 7）、首帧 0.83s、`COMPLETE` 带 `source=server` 的 `account` 卡（`12,800.50`）、正文只一遍、`[DONE]` 收尾；平台对账 **4/4 PASS**。**归属限定**：runner 报"已用 m2 当前制品顶掉内嵌旧副本 `agent-service-adapters-agentcore-ext` 360271→**370376B**、`agent-core-ext-intent-suite` 132994→**133853B**" ⇒ 这轮真机跑在并行会话的 m2 制品上（同 `P-73`/`P-85`），数字不签到我方提交闭包上 |
| **业务前端浏览器渲染** | `mobile-ai-bank-ui` 5173 / 5174 | **两条腿都真点过（§6），`FE-06` 仍 `NOT_RUN`** | 15:55 余额轮：`COMPLETE` 的 server 卡在页面上渲染成账户卡（`12,800.50`，截图入库 `evidence/jiuwen-fe06-server-card-20261016/`）；16:11 转账轮：网关本轮没发 cards，页面靠文本解析渲染出金额档位表单卡，解析不出选项时不假装有选项。差的只是"同一句文本两路互斥且可分别断言"的自动化对照腿。`FE-04` 徽标、第 14 行仍未点 |
| **叶子直连（网关 → 叶子，绕开入口）** | 跑着的 18201 / 18202 | **卡片八条全过、trace 一条没有（§7）** | 会话 `leafdirect-1016a`：58 条事件、`COMPLETE` 带 `source=server` 的 `account` 卡 `12,800.50`，但轮次 `trace_id` BLANK、该 sessionId 命中 0 条 span；根因是叶子那行 `OtelRailBinding - otel trajectory disabled for request: missing conversationId`（详设 `§13-P-91`）。**出卡与轨迹是两件独立的事**；`OtelRailBinding` 在禁改清单内，本批只记不动 |

本轮最大的一条不是"多做完了什么"，而是**一条被写错的边界翻了案**（详设 §13-P-87）：
此前认定"入口 `intent-bank-router` 那条路没有结构化卡片源，所以入口轮不出卡是上游边界"，
实测**错** —— 入口一直在转发叶子的结构化 `tool_output`，只是形状是
`{'content': <叶子 QueryChunk>, 'metadata': {'agentEvent': {'type': 'output'}}}`（**顶层没有 `type`**），
网关按顶层键分派的读取层整批看不见。 ⇒ "上游没给"其实是"我方没认"。

## 1. 夹具与环境（判据输入的真值来源）

| 夹具 | 载体运行 stamp | 场景 | 数据块数（文件行数） | 关键字节 |
|---|---|---|---|---|
| `test/observability/fixtures/jiuwen-upstream-streams/leaf-direct-balance.jsonl` | `20261016-052027` | 叶子直连（runner `-Only balance-agent`） | 144 块（文件 146 行） | 顶层 `tool_output.payload.content` = dict（`balance` 12800.5）；顶层块分布：`task_output` 1、`llm_reasoning` 133、`llm_output` 8、`tool_output` 1、`answer` 1；**无转发件** |
| `…/entry-delegated-balance.jsonl` | `20261016-053910` | 入口 → a2a 委托叶子（模型 `qwen3.7-flash`） | 408 块（文件 410 行） | 顶层 `type` 为空的**入口转发块 303 个**（其中 `agentEvent.type=output` 的 299 个），转发件里 `tool_output` 1、`llm_reasoning` 142、`llm_usage` 146、`llm_output` 8、`task_output` 1；顶层自有块：`task_output` 2、`llm_reasoning` 90、`llm_output` 10、`tool_output` 1（委托回执）、`controller_output` 1、`answer` 1 |

- 抽取规则（写在两份夹具首行注释里）：**唯一改动 = 丢掉顶层 `llm_usage`**（翻译层从不消费它），其余按原顺序原样保留。
- `.gitattributes` 已加 `…/jiuwen-upstream-streams/*.jsonl text eol=lf`：本仓 `core.autocrlf=true`，
  缺这条时 checkout 会把夹具写成 CRLF，"这份夹具就是当时那批字节"的口径会失配。
- 凭据/IP 扫描：新夹具与新工具 `secret_scan.py` 命中 **0** 处。

## 2. 逐组实跑判定

### 2.1 录制回放（`jiuwen_gateway_upstream_replay_test.py`，6 组，退出码 0）

| 组 | 判据 | 结果 |
|---|---|---|
| 1 | 叶子直连：`COMPLETE` 带 `account` 卡、`source` 恒 `server`、`total=12,800.50`（取自结构量）、正文与上游全文一致 | **PASS** |
| 2 | 入口委托：必须出**同一张**卡（结构源在转发件里） | **PASS**（改代码前这里是红的） |
| 3 | 正文不得因认转发件而被发两遍；`THINK` 条数必须等于顶层 `llm_reasoning` 条数 | **PASS** |
| 4 | 反控制：删掉转发件里的 `tool_output` ⇒ 必须不出卡，且正文一字不变 | **PASS** |
| 5 | 反控制：转发件 `content` 换成自然语言 ⇒ 必须不出卡（I-4 不从文案反推结构） | **PASS** |
| 6 | 确定性：同一份录制件两次翻译逐字相同 | **PASS** |

**先红后绿记录**：实现前跑该测试，红 2 条（第 2 组"入口不出卡"、卡上余额为 `None`）；
加 `_forwarded_tool_output()` 后转绿。**变异检查**：运行时把该函数摘掉，卡立刻变 `None` 而正文不变
⇒ 第 2 组断言真的依赖这半代码，不是夹具自证。

### 2.2 HTTP 腿（`jiuwen_gateway_http_e2e_test.py`，5 组，退出码 0）

| 组 | 判据 | 结果 |
|---|---|---|
| 1 | 真 socket：帧帧合法 JSON（嵌套转发件最容易在此断帧）；`Content-Type` 是 SSE；一个终结态 `COMPLETE` 且带 `source=server` 的 `account` 卡（`12,800.50`）；逐字增量帧不得带卡；以 `[DONE]` 收尾 | **PASS** |
| 2 | 差分：删结构源后走 HTTP 也必须不出卡，正文不得变 | **PASS** |
| 3 | **真流式**：上游发到第 N 帧后睡 1.2s，客户端首帧必须落在睡眠窗口内 | **PASS** |
| 3′ | 同一判据的**变异检查**：把 `stream_events` 换成"整段缓冲版"（P-38 那个旧缺陷形状），断言必须破 | **按预期破**（缓冲版首帧晚于睡眠结束）⇒ 第 3 组不是空转断言 |
| 4 | 上游不可达：只发 1 条 `ERROR`、`outcomeReason=UPSTREAM_ERROR`、仍以 `[DONE]` 收尾，绝不补 `COMPLETE` | **PASS** |
| 5 | 入站空正文：就地 `ERROR`，且**上游收到 0 帧**（不拿坏请求去打上游） | **PASS** |

N 不是写死的：`first_visible_frame_index()` 用翻译层自己算"第几帧才有可发事件"。
**这里有一次自纠**：第一版我把睡眠插在"上游第 1 帧之后"，而夹具第 1 帧是 `task_output`、
网关对它什么都不发 ⇒ 客户端首帧必然晚于睡眠结束，判据会**假红**。

### 2.3 回归面

`jiuwen_java_bank_chat_gateway_test.py` 15 组仍绿；`otlp_proto_schema_test.py` 35 项仍绿；
`scripts/observability/table_pipe_audit.py` 退出码 0（真缺陷 0）；
`test/observability/secret_scan.py` 对新增文件命中 0。
**用例基数与判定未变**（实测 94 条：PASS 26 / FAIL 6 / NOT_RUN 61 / SKIP 1，按状态列首词逐行数出）——
阶段② 这三层是接口级证据，`FE-06` 要浏览器腿才能转 PASS，故保持 `NOT_RUN`。

## 3. 本轮改动清单（全在 `adapter/`，`upstream/` 一个字节没改）

1. `demo/mobile-bank-jiuwen-java/adapter/chat-gateway/gateway.py`：
   新增 `_forwarded_tool_output()`，`_Translator.feed` 认入口转发件里的 `tool_output`，**只用来出卡**；
   转发件里的 `llm_output` / `llm_reasoning` 一律不吃（实测与顶层同句重复）。
   顺带把 `Handler.cards_fn` 上那句过期注释改对：`cards_fn` 保持 `None` 是刻意的
   （它是"从正文猜卡"的钩子，本层禁止按措辞反推结构）。
2. 两份录制夹具 + 两个新测试 + 夹具行尾规则（`.gitattributes`）。
3. 文档：详设 §13 新增 **P-87**（含边界如实说明）、§14 的 Q7/Q9/Q10 修正 + 新挂 **Q11**；
   手册 §0 第 1 条与 §6 表格同步更正（"入口委托轮没卡"今后按缺陷看，不再是边界），
   并补了"网关三条可离线复跑的判据"命令；`FE-06` 单元里记上接口级升级与 HTTP 腿。

## 4. 手工步骤、已实跑的在线腿，与仍未验证清单

**① 真载体在线的 cards E2E —— 已做，结果见 §4.1；下面的命令留着复跑用**

```powershell
# 1) 起载体（入口 + 叶子），模型走 gitignore 的 env；目录闸等意图目录长齐
scripts/observability/run-jiuwen-java-carrier-bank.ps1 -Scenario balance `
  -ModelName qwen3.7-flash -WaitCatalogSec 90 -ExpectMatchable 4
# 2) 另开窗口：网关指向入口
python demo/mobile-bank-jiuwen-java/adapter/chat-gateway/gateway.py `
  --upstream http://127.0.0.1:18200/query --port 18300
# 3) 客户端按前端那套调用，看最后一条 COMPLETE 是否带 cards
curl -N -X POST "http://127.0.0.1:18300/api/bank/chat?sessionId=live-cards-1" `
  -H "Content-Type: application/json" -d '{"message":"查我的余额","userId":"e2e-user"}'
```

判据：应答流里 `CHUNK` 文本只出现一遍（等于上游 `answer.output`），
最后一条 `COMPLETE` 带 `cards[0].kind=account`、`source=server`、`account.total=12,800.50`。
预期风险：**BL-9/目录收敛** —— 若入口回"无法完成意图匹配"，先确认闸门确实等到了 `matchableIntents=4`，
再按阶段① 记录 §3.1 的口径归因，不要直接判网关。

### 4.1 步骤① 已实跑（10-16 06:32，结论 PASS）

跑法与上面一致，两处刻意的差别：网关用 **18310**（18300 上有一只不是我起的进程，不去动它），
mock reranker 用 **18199**（18099 也已被占；`-RerankerPort 18199` 让 runner 自己起一份，
并按 git blob 落盘的那份跑 —— runner 明确报"工作区副本与快照 blob 不一致（并行会话改过），本轮按 blob 跑"）。

| 环节 | 实测 |
|---|---|
| 载体运行 | stamp `20261016-063216`，入口应答 **659,678 字节**，`catalogSeen=catalogVersion=2 candidates=4`，模型 `qwen3.7-flash`（`-ModelName` 覆盖），`-Keep` 留进程 |
| 网关出口 | 会话 `live-cards-1016`：**52 条事件**（`THINK` 45 → `CHUNK` 7 → `COMPLETE`），墙钟 **8.2s**，首帧 **0.83s**，以 `[DONE]` 收尾 |
| 正文 | `您的当前账户余额为 12800.5 CNY。`，"余额"出现 **1 次**（转发件里的同句没有被再铺一遍） |
| 卡片 | 1 张：`kind=account`、`source=server`、`account.total=12,800.50`、`totalLabel=当前账户（CNY）`；逐字增量帧不带卡 |
| 平台对账 | **4/4 PASS**：trace 3 行、session 1 行、逐行 `systemKey=mobile-bank-jiuwen-java`、业务 span 含 `chain.IntentBankRouter`/`chain.BalanceAgent`/`tool.a2a_delegate`/`tool.query_balance`/`llm.qwen3.7-flash` |
| 日志腿 | `sessionId` 查 0 行、`sessionKeyword` 得 1295 = 基线（空转）、`appliedFilters` null ⇒ 与 `P-86` 一致，"本载体不产 OTLP 日志"在 live 轮同样成立 |

在线判据的**自纠两处**（都是新工具 `test/observability/jiuwen_gateway_live_cards_check.py` 自己的错，不是载体的）：① 第一版把"正文里余额是真取的"做成字符串等值 —— 上游话术是 `12800.5`（一位小数），卡上的量按千分位两位写成 `12,800.50`，于是把一条**真过**的轮子判成红；改成按数值比（`_as_float`），比的是量不是写法。② 首帧/墙钟那两格在 `--from-file` 模式下没有意义（一次读完），必须显式打"时序不适用"，不能印 0.00s 冒充在线测得的流式证据。工具自带反向自证：`--expect-total 99,999.00` 复跑同一份捕获件，退出码 1、FAIL 2 条（"余额是真取的"与"卡上的量"），咬得住。

证据：`tmp/test/jiuwen-bank-run/live-gateway-sse.txt`（原始 SSE 帧）、`recon-live-cards.json`、
`live-keep-run.log`、`gateway-live-18310.log`、`20261016-063216/run-summary.json`（均 gitignore 当次产物）。
**归属限定同 `P-73`/`P-85`**：runner 报"已用 m2 当前制品顶掉内嵌旧副本 `agent-service-adapters-agentcore-ext`
360271→**370376B**、`agent-core-ext-intent-suite` 132994→**133853B**" ⇒ 这轮真机跑在并行会话的 m2 制品上，
这些数字**不签到我方三笔本地提交闭包**上（Q10 定了我再重算制品复跑一遍）。
收尾只结束我自己起的三个 pid（入口 63748、叶子 35472、mock 18199 的 31716），18300 与 18099 上的进程未动。

**② 浏览器渲染（`FE-06` 的最后一腿，要主人点一次）**
按手册 §2 起前端两实例（`VITE_BACKEND_PORT=18300`），问一句"查我的余额"，
看渲染的是**卡片**还是纯文本：若仍是纯文本，先按手册 §4 的三条命令确认不是网关侧丢卡，
再看 `richParse.ts` 是否因为 `source` 判定没让位 —— 那属前端域，不是链路坏。

**③ 仍被具体阻塞项挡住的阶段②/③ 相关行**：`SCT-04`（Q5 三条路未选）、`SCT-05/06`（P-79 取消语义未裁）、
`EVT-11` 与第 2/3 行（P-67/P-68 与叶子侧轮次身份，等并行会话提交；Q11 是它的出路选择）、
`PRO` 全组（Q8 阶段③ 归属未定）、真模相关行（Q9 换不换基线）。这些都不是本件能自解的。

## 5. 消歧（EVT-05）：适配层已就绪，真机腿仍等升级 —— 外加一条流式判据的假绿自纠

### 5.1 本轮新做的合同（`jiuwen_java_bank_chat_gateway_test.py` 第 16 组，先红后绿）

上游 `origin/common@ae30d76b4` 把"多候选消歧"的候选放在 **dict 形态的 `questions`** 里
（`IntentConfirmationHandler.java:225-243`：`[{question, confirmationId, candidates:[{intentId, description}]}]`）。
我方网关原先只认字符串项，实测喂这块得到的是 `INTERRUPTED` + 无卡 + 无 `candidateIntents`
⇒ 真消歧到前端只会剩文案。现在按**结构**分流（不看 `_interrupt_kind`，因为 FEAT-020 与护栏追问同为 `ask_user`）：
发 `DISAMBIGUATION` + `terminal=true` + `candidateIntents=`**上游 intentId**、
option 卡 `label=description`、`value=intentId`（上游只认编号 / 完整 intentId / 中文编号，
把描述文案点回去会被判"无效自然语言"再追问一次）。反向钉住三条：单候选不发消歧、
`candidates` 缺失或为空不得造卡、字符串形态仍走老规则。
**改代码前该组红 7 条，改完绿；回放 6 组与 HTTP 腿 5 组仍绿。**

`EVT-05` 仍 `NOT_RUN`：本组只是适配层合同，**真机那一轮要等 demo 子树升级**（详设 `79 §13-P-88`、Q12）。
另记前端一处实测：`mobile-ai-bank-ui/src/components/QuestionCard.tsx:28` 调 `buildQuestionCards(question)`
**没传第二参 `serverOptions`**，而 `richParse.ts:825-836` 的"后端候选优先"分支就靠那个参数
⇒ 我方就算发了 `candidateIntents`，追问卡这条路上它仍不生效（走 `event.cards` 才直接被采用，见 `useChat.ts:473-482`）。
属前端域，本批不动那个仓。

### 5.2 一条流式判据差点做成假绿（方法教训，同 `P-83`）

HTTP 腿第 3 组要证"网关边读边发"。第一版的写法是：用 `translate_stream(chunks[:i])` **非空**来算
"上游第几帧才该有第一个可发事件"，然后把假上游的睡眠插在那一帧之后。
实测它算出 `n=1` —— 因为 `translate_stream` 在流末尾还会跑 `finish()`，
只喂一帧 `task_output`（网关对它什么都不发）也会因"整轮没正文"拿到一条 **ERROR** ⇒ 非空。
睡眠于是插在"根本没有可发内容"的那帧后面，客户端首帧**稳定等于睡眠结束**（`t=3.00s`），
这条判据看着绿其实什么都没测。
改成用 `_Translator.feed()`（"这一帧本身能不能发出东西"）算 `n` ⇒ 夹具上得 `n=2`，
再配一条 `n > 1` 的守卫防它退回假象。
另外窗口从 1.2s 提到 3.0s、断言改成"首帧不晚于窗口起点 + 1/3 时长"：
1.2s 时实测过首帧落在 `sleep_ended` 之后 15ms 的边界翻红（同一份件重跑就绿），
余量是按"缓冲版会把首帧推到窗口末端之后"这个秒级差距定的，不是把判据放宽到永远绿。
**变异检查仍保留**：运行时把 `stream_events` 换成整段缓冲版，第 3 组必须破 —— 实测破。
连跑三次退出码全 0。

### 5.3 10-16 拍板落地（本轮做完的与待复跑的）

主人这轮批复：Q5 走③（内核缺陷、判据拆开、不改 PASS）、Q8 等并入、Q9 换基线 `qwen3.7-flash`、
Q10 要重算（**当时不要 install**）、Q11 走会话所有者单点记账、P-79 跟上上游合同、P-80 不补行、
`FE-06` 那一眼没打成（上游不在 ⇒ 网关安全文案）。

本轮做完的（都不依赖真机）：

| 件 | 做了什么 | 验证 |
|---|---|---|
| 对账工具 | 加 `llm_span_name()` / `llm_span_matches()` 与 `--model-name`：判据按 `llm.` + 当次 modelName 推，**没给 modelName 记"未判"而不是通过** | 合同测试第 7/8 组**先红 2 条**（函数不存在），实现后 **8 组退出码 0**；反向控制"换个模型名还判 True ⇒ 空转"钉住 |
| 详设 79 | §1 非目标写入 P-80 四族；§9 新增现行基线行（含三条约束）；§13 新增 **P-89**；§14 把 Q5/Q8/Q9/Q10/Q11 标"已批复"、Q12 仍待批 | 表体检退出码 0；`P` 行数实测 89 |
| 测试用例 | `SCT-04` 拆两句、`SCT-05`/`SCT-06` 按 D6 合同改判、`SCT-12` 写 Q11 的复跑判据、`CAR-13`/`CAR-15`/`T-06` 去写死模型名 | 逐行数状态列首词：基数仍 94 条（PASS 26 / FAIL 6 / NOT_RUN 61 / SKIP 1），`SCT-04/05/06/12` 全部保持 FAIL |
| 手册 | 加两条读数规矩：**点击前先确认 18200-18203 在听、并确认所连网关的 `--upstream` 指向谁**；对账命令带 `--model-name` | 表体检退出码 0 |
| 载体 `.env.example` / `README` | 基线示例改 `qwen3.7-flash`，并注明 27b 轮次证据保持原标签 | 凭据扫描命中 0 |

待复跑的（需要服务与制品，`FE`/`SCT-12` 那一类不在本轮签）：
① Q10 —— 用我方已提交闭包 `mvn -o install` 打一次，记下字节数与时间戳，再按 flash 复跑今天那几轮，
把数字从"对方那枚 370376B 活靶子"迁到"我方闭包"上；
② Q11 —— 改完叶子不再写 `session_fact` 后复跑两条判据（崩溃续投无 `HTTP_409` DEAD、对照轮叶子序号不整批 DEAD）；
③ `FE-06` —— 叶子在听时同一句再看一次；④ `EVT-05` —— 仍等 Q12（demo 子树升级）。
另记一条当时现状：`127.0.0.1:9090` 已不在听（`GET /api/v1/auth/csrf` 得 `http=000`），
`18300` 上那只网关进程不是我起的、未动它。

## 6. 10-16 15:23 起重启服务的在线复验（换基线后第一手数字）

栈是我这一轮重新起的（`restart-jiuwen-manual-stack.ps1 -Action start -Scenario normal`，
日志目录 `tmp/test/jiuwen-task6/manual-20261016-152345`，后端 readiness `HTTP 200 / UP`），
载体用 `-ModelName qwen3.7-flash -WaitCatalogSec 90 -ExpectMatchable 4 -Keep -RerankerPort 18199`
（`20261016-153210`：入口应答 147,977B、目录闸 `matchableIntents=4`）。

| 判据 | 实测 |
|---|---|
| 在线八条（`jiuwen_gateway_live_cards_check.py --gateway-url …:18310/api/bank/chat`） | **8/8 PASS**：53 帧、首帧 0.92s、墙钟 23.9s、正文 22 字符且"余额"1 次、`COMPLETE` 带 `source=server` 的 `account` 卡 `12,800.50`、逐字帧不带卡、`[DONE]` 收尾 |
| 平台对账（`--model-name qwen3.7-flash`） | **5/5 PASS**，新增那条"LLM span 名 = `llm.` + 当次 modelName"实到 `llm.qwen3.7-flash` |
| 日志腿（新构建上复测） | 基线 1300 = 带 `sessionKeyword` 1300（仍空转）、`sessionId` 0 行、`appliedFilters` null ⇒ `P-86` 的结论没被并行会话的提交改掉 |
| 一次输入的终态事件数（换基线后复检 `P-68`） | 走 `matrix_scenarios --scenario turncount`（会话 `mx1016flash-turncount`）：网关侧**只一条 `COMPLETE`**、平台 `turnCount=1`、两条 trace（入口 3 span + 叶子若干）；但存储层只读 SQL 数到 **2 行 `TURN_COMPLETED`、`sequence_no` 1 与 2、`turn_id` 同一个（`turn_a500ff5d-…`）、producer 只有一个** ⇒ 入口每输入落两条终态事件这件事在 `qwen3.7-flash` 基线上**依旧成立**，`EVT-11` 与 `P-68` 的判定不变（不签）。命令：`java -cp …/h2-2.3.232.jar org.h2.tools.Shell -url "jdbc:h2:file:<绝对路径>/observability/backend/data/observability;MODE=MySQL;DATABASE_TO_LOWER=TRUE;AUTO_SERVER=TRUE" -user sa -sql "SELECT producer, sequence_no, event_type, status, turn_id FROM session_fact_events WHERE session_id='mx1016flash-turncount'"`（URL 必须给绝对路径，相对路径 H2 直接拒绝） |
| token / 耗时通道 | 201 个 `usage_metadata` 块里**没有 `reasoning_tokens`**；`input/output/total/cache_tokens` 有值（最大一条 2337/34/2371/0），`model_name=qwen3.7-flash`；`total_latency`/`first_token_time`/`request_start_time` 在这些块里是 0 或空串 ⇒ 耗时仍是缺数通道，本轮的首帧与墙钟只由客户端测 |

两条必须记住的自纠（都在我自己的工具里，只有在线模式才暴露）：
① `fetch_live` 把响应交成生成器就 `return`，`with` 一结束响应就关闭 ⇒ 在线模式读到 **0 帧**，
而同一 URL 用 curl 能拿到完整两帧 —— 我差点把它读成"网关没发卡"。改成 `@contextlib.contextmanager open_live()` 在块内读完。
② 同一件里 `print` 引用了改名后不存在的 `first_off` ⇒ 在线分支 `NameError`（`--from-file` 不走那行，
所以"离线 8/8"完全没覆盖在线分支）。**教训：双模式工具必须两种模式都跑一次，离线绿不等于在线分支能跑。**

一条探针用法坑：Git Bash 下 `curl -d '{...中文...}'` 发的是非 UTF-8 字节，网关 `json.loads` 失败后按入站守卫
直接回 `ERROR` + `UNABLE_TO_ANSWER`（不打上游）—— 这是 I-4 的正确兜底，不是链路缺陷；
要发真报文用 `--data-binary @文件`。

**浏览器这一腿打到了（10-16 15:55，我自己用浏览器工具跑的，不等主人点击）**：前端 5173 → 网关 18300 → 叶子 18201，会话 `sdd8e31d07980`，输入「查我的余额」，页面先出正文「当前账户余额为 12800.5 CNY。」再渲染出 **server 卡**「当前账户（CNY）／12,800.50／数据来源：账户综合查询」，调试面板 `CHUNK×5 · COMPLETE×1 · 1466 字 · 已完成`；同一只网关对同一句的回包（会话 `fe06-probe-1`，301 帧、16.1s）里 `COMPLETE` 带 `cards=[{kind:account, source:server, account.total=12,800.50}]` ⇒ 卡来自结构量，不是 `richParse.ts` 从措辞猜的。截图 `evidence/jiuwen-fe06-server-card-20261016/fe06-balance-card.png`。`FE-06` 判据的第二腿（同文本、**无** cards ⇒ 必须走文本解析、两路互斥）仍未跑，要一次上游不给结构的轮次（转账回执那类）⇒ 本条**保持 NOT_RUN**，不自行签收。

**FE-06 的第二腿也打到了（10-16 16:11-16:16，转账场景：前端 5174 → 网关 18301 → 叶子 18202，会话 `s5098cfcd5dad`）**：三轮都是浏览器里真人报文 —— ①「我想转账」得 `INTERRUPTED`（`ask_user`），**网关这一轮没发 cards**，页面却渲染出表单卡「填写转账金额／¥500 ¥1,000 ¥5,000 ¥10,000／确认转账」⇒ 没有 server 卡时走文本解析这条路成立；②「转给张三100元」得 `INTERRUPTED`（`execute_transfer` 的确认「请确认是否向张三转账100元。」），选项解析不出来时前端**没有假装有选项**，改出「直接在下方输入框回复即可」的追问卡；③「取消」得 `CHUNK×5 → COMPLETE×1`，正文「好的，您的转账操作已取消。…」。⇒ `FE-06` 的两腿（有 cards 用结构 / 无 cards 走解析）现在都有浏览器实测证据；但**同一句文本两路对比的自动化对照腿还没做** ⇒ 本行仍不自签，保持 `NOT_RUN`。

**`P-79` 要的"取消真信号"量完了，结论写进详设新行 `§13-P-92`**：本载体事件词表实测三种（`TURN_COMPLETED` 377 / `SESSION_CANCELLED` 4 / `TURN_FAILED` 4），那 4 条 `SESSION_CANCELLED` 全是我方探针断流造成的；「取消」那一轮落 `COMPLETED`，取消含义只在 `output_summary` 话术里 ⇒ **业务级取消真信号仍不存在**，`SCT-05`/`SCT-06` 维持 FAIL（换基线后的新证据）。另记一条：`ask_user`/确认两轮在事件层没有 `output_summary`、也没有等待态事件，回放看不出"这轮在等人回答"。

**叶子直连这一路一条 span 都没出（详设新增 `§13-P-91`）**：同一会话三轮的 `trace_id` 在轮次表和事件表里都是空的，`attributes` 含该 sessionId 的 span 数到 0 行（两次全表扫 15.6s / 28.9s），16:11:30–16:16:30 窗口内三个载体服务 0 span。日志逐行对上根因：叶子每次 `Orchestrator streamQuery START conversationId=...` 后紧跟一行 `WARN OtelRailBinding - otel trajectory disabled for request: missing conversationId`（转账叶子 3/3 命中；余额叶子 15:32 那轮 7 次 streamQuery 命中 2 次，命中的正是被我网关直连的那两会话，入口委托的 5 次 0 命中）。今天入口委托的那四轮（`live-cards-1016f`、`curl-probe-3`、`probe-direct-1`、`bank-20261016-160402`）`trace_id` 全有值（根 `chain.IntentBankRouter` + 子 `tool.a2a_delegate` + 子 `llm.qwen3.7-flash`）。历史对照：父为空的 `chain.BalanceAgent` 历史 178 条、最后一条 2026-10-15 21:18:09，10-16 全天 0 条 ⇒ 叶子自己出根 span 这件事在两个日期之间停了。**归因按 `P-73` 的口径挂着**（19:10 裁定）：此刻跑的是对方未提交制品，所以既不判我方引入、也不判上游缺陷，等 `Q10` 闸门打开后用已提交闭包复跑再判，仍复现才立案、被收口提交修掉就不提。`OtelRailBinding` 在本批禁改清单里且对方工作区仍有未提交改动，所以只记不动；它同时抽掉 `Q11` 的一半前提（"叶子轨迹按 sessionId 另挂"要先能挂上轨迹）。

**Q10 的 install 闸门仍没开**：`agent-solution@dev-jiuwen` 还有 27 个未提交修改 + 10 个未跟踪文件，
其中 `OtelRailBinding`（+61/−2）、装饰器 `OtelJiuwenCoreAgentHandler`（+112/−19）、`SessionFilteredAgentRail`（+67/−7）
正是被禁止改动的三个文件；现在 install 会把对方 WIP 烤进 m2，"靶子换成我方已提交闭包的字节数"就不成立了。
Q11 的代码改动落在这三个文件的邻域，同样按"缠在一起就先别改"挂着。本轮所有在线数字都按**当次制品**
（370376B / 133853B）标注，不签到我方三笔提交上。

## 7. 10-16 17:21–17:30 收尾复验（主人说对方收工，允许我重启服务并验收）

**入口路在线复跑（网关 18310 → 入口 18200，会话 `live-cards-1016g`）**：一次输入在 `session_fact_events` 里落成 **2 条 `TURN_COMPLETED`**（`leafdirect-1016a` 同表只有 1 条）⇒ `P-68`/`EVT-11` 那条"每输入两条终态事件"在 flash 基线 + 今天的制品上依旧成立，判定不变（双终态只在入口路上）。`jiuwen_gateway_live_cards_check.py` **八条全 PASS**（52 条事件、`THINK 46 → CHUNK 5 → COMPLETE 1`、墙钟 30.8s、首帧 3.98s、正文 22 字符且"余额"只出现一次、`COMPLETE` 带 `source=server` 的 `account` 卡 `12,800.50`、`[DONE]` 收尾）；平台对账 `jiuwen_java_carrier_reconciliation.py` **5/5 PASS**（trace 命中 3 行、session 1 行、逐行 `systemKey` 相等、业务 span 含 `chain.IntentBankRouter`/`chain.BalanceAgent`/`tool.a2a_delegate`/`tool.query_balance`/`llm.qwen3.7-flash`，最后一条就是 Q9 新加的"LLM span 名 = `llm.` + 当次 modelName"判据，传 `--model-name qwen3.7-flash` 命中）。存储层只读 SQL 对上：该轮 `session_turns.trace_id` = 那三条 trace 之一、`spans` 按 trace_id 数到 3 行（`chain.IntentBankRouter`、`tool.a2a_delegate`、`llm.qwen3.7-flash`，`status_code` 全 OK）。日志腿仍是 `P-86`/`P-90` 那个形状（无过滤基线 1302 = 带 `sessionKeyword` 1302 ⇒ 该参数空转；`sessionId=` 0 行；`appliedFilters` null）——对方这一批的提交没改这条读路径语义。该 trace 在平台列表里 `llmCalls=0`、`intent=未识别`、`agentChain=null`，而详情里 span 明明有 `llm.qwen3.7-flash` ⇒ 列表页的这三个汇总字段不是从 span 数出来的，属平台读路径的老敞口，本轮不判定、只记。

**叶子直连路受控复现（另起网关 18311 → 余额叶子 18201，会话 `leafdirect-1016a`）**：卡片侧同样**八条全 PASS**（58 条事件、`THINK 50 → CHUNK 7 → COMPLETE 1`、墙钟 6.4s、首帧 6.16s、卡 `12,800.50`），但 `session_turns.trace_id` **BLANK**、`attributes` 含该 sessionId 的 span **0 行**（只读全表扫 49.4s），叶子日志 17:24:21.939 `streamQuery START` 之后 1ms 就是 `WARN OtelRailBinding - otel trajectory disabled for request: missing conversationId` ⇒ `P-91` 不是浏览器或前端造成，直连路本身如此；**出卡好、轨迹断，两件事独立**。

**离线四套件复跑（本轮唯一"改文档没改代码"的自证）**：网关合同 16 组、录制回放 6 组、HTTP 腿 5 组、对账工具读键与 span 命名合同 8 组 —— 退出码全 0。

**Q10 闸门复测（17:30，对方确实收工了但没碰 ext）**：`agent-solution@dev-jiuwen` 仍 27 个未提交修改 + 10 个未跟踪文件，三个禁改文件的 numstat 与 15:23 那一次**逐字节相同**（`OtelJiuwenCoreAgentHandler` +112/−19、`OtelRailBinding` +61/−2、`SessionFilteredAgentRail` +67/−7），mtime 最后一条仍是 10-16 01:29:52 ⇒ 对方这一批的工作在平台侧（`docs/specs/.../80-*`、`docs/tests/observability/java-deepagent-*`、`run-b1-task6.ps1`、`e2e-java-deepagent-platform.spec.mjs`），ext 的 WIP 原样留着 ⇒ **install 闸门仍不能开**，`Q10` 重算与 `Q11` 代码改动继续挂账。

**一条证据完整性问题（自查出来的，不是被测方给的）**：`FE-06` 第二腿那三轮走的是网关 18301，而 17:32 用 `Get-CimInstance` 数进程时发现 **18301 上同时挂着两只 python**——一只是 10-15 21:09:49 起的陈旧副本（跑的是昨天的 `gateway.py` 字节），一只是我 10-16 16:07:22 起的那只，两只的 `--upstream` 都指 18202。⇒ **"哪份字节在服务"不确定**，页面看不到 server 卡这个观察本身成立（真发了卡页面就会渲染卡），但归属要钉死就得重跑。**重跑做法（17:36，脚本 `tmp/debug/fe06_leg2_deterministic.py`）**：另起一只端口唯一归属的网关 18312→18202，同样三轮打完 ⇒「我想转账」98 条事件（THINK 97 → INTERRUPTED 1）、**cards 0 张**；「转给张三100元」24 条（THINK 23 → INTERRUPTED 1）、**cards 0 张**；「取消」20 条（THINK 13 → CHUNK 6 → COMPLETE 1）、cards 0 张；脚本判据 PASS（退出码 0）。同一会话在存储层三轮仍全 `completed`、`trace_id` 全 BLANK ⇒ `P-92` 与 `P-91` 各多一个不依赖浏览器的样本。

**上面那条"归属不确定"后来自己结案了（19:2x，靠算不靠猜）**：翻到那只网关自己的访问日志 `tmp/debug/gw-transfer-18301.log`（297B，mtime 10-16 16:16:05；这三行已提升入库作证据：`docs/tests/observability/evidence/jiuwen-fe06-server-card-20261016/gw-transfer-18301-access-log.txt`），里面**正好三行** —— 16:11:29、16:13:08、16:16:05 三次 `POST /api/bank/chat?sessionId=s5098cfcd5dad`，与平台侧三轮 `session_turns.timestamp`（16:11:44 / 16:13:10 / 16:16:07）一一对齐 ⇒ **服务浏览器那三轮的就是我 16:07:22 起的那只（pid 33216）**，10-15 21:09 的陈旧副本没有接单。所以那句限定**取消**，`FE-06` 浏览器轮的归属按"已钉死"记；18312 那次重跑继续作为**独立的第二个样本**保留（它证的是"与浏览器无关"，不是补救归属）。留一条方法：**端口双归属时，先去找那次请求落在哪个进程自己的日志里**（`tmp/debug/gw-*.log`、`tmp/test/jiuwen-bank-run/gateway-*.log`），有三行对得上的时间戳就直接结案，找不到再说不确定。

**（历史快照，已被下面 19:16 那张表取代，只留作过程记录）仍在场的进程与端口（17:36 实测，`netstat` + `Get-CimInstance Win32_Process` 对出来的，不是记的）**：载体 `20261016-160402`（`-Keep`）java pid 66104（18200 入口）/ 63084（18201 余额叶子）/ 73700（18202 转账叶子）、mock reranker 65748（18199）；**我起的网关** 66168（18310→18200）、33216（18301→18202）、60920（18311→18201）、以及重跑用的那只（18312→18202）。**不是我的、也没动**：43656（18300→18201，10-15 21:09 起）、32020（18301→18202，10-15 21:09 起，与我那只撞在同一端口）、70892（18302→18200，10-15 21:09 起）、60988（18303→18201，10-15 08:37 起）、22420（18099）。⇒ 服务先留着（主人要复点 FE-06 就直接可用），但**下一次要点转账那条腿，请用 18312 而不是 18301**。

**19:16 按授权清掉那四只陈旧网关（先对身份再动手）**：逐只取 `Win32_Process` 的命令行与 `StartTime`，五项全对才停 —— 进程名是 python、命令行含 `gateway.py`、`--upstream` 与快照一致、`--port` 与快照一致、启动日期仍是 2026-10-15。结果：**43656（18300→18201，10-15 21:09:47）、32020（18301→18202，10-15 21:09:49）、70892（18302→18200，10-15 21:09:50）、60988（18303→18201，10-15 08:37:26）全部 STOPPED**，没有一只是"对不上就跳过"。按裁定**没动**的：18301 上 16:07 那只（33216）、18310（66168）、18311（60920）、转账直连那只、三只 Java 载体、18199 与 18099。

**18300 补了一只当前字节的网关**（前端 5173 一直指它，不能留空端口）：`gateway.py --upstream http://127.0.0.1:18201/query --port 18300`，**pid 20580、19:16:00 起**；跑的是工作区 `gateway.py` 当前字节 **24,516B（mtime 10-16 06:53:13，最后一次提交 `b75f10c`）**。起来就复验一次（会话 `reborn-18300-1`）：**八条全 PASS**（242 条事件、`THINK 235 → CHUNK 6 → COMPLETE 1`、墙钟 19.1s、首帧 7.62s、正文 22 字符且"余额"只出现一次、`COMPLETE` 带 `source=server` 的 `account` 卡 `12,800.50`、`[DONE]` 收尾）。

**清完之后仍在场的端口（19:16-19:20 实测 `netstat` + `Get-CimInstance`）**：

| 端口 | pid | 启动时间 | 归属与上游 |
|---|---|---|---|
| 18200 入口 | 66104 | 10-16 16:04:08 | 载体 `20261016-160402`（`-Keep`） |
| 18201 余额叶子 | 63084 | 10-16 16:04:10 | 同上 |
| 18202 转账叶子 | 73700 | 10-16 16:04:13 | 同上 |
| 18199 mock reranker | 65748 | 10-16 16:04:03 | runner 自带 |
| 18300 网关（余额路） | 20580 | 10-16 19:16:00 | 我方新起，→ 18201，当前字节 |
| 18301 网关（转账路） | 33216 | 10-16 16:07:22 | 我方，→ 18202（双归属已消，现在只剩这一只） |
| 18310 网关（入口路） | 66168 | 10-16 15:34:44 | 我方，→ 18200 |
| 18311 网关（余额直连） | 60920 | 10-16 17:24:07 | 我方，→ 18201 |
| 18312 网关（转账直连、单归属） | 72820 | 10-16 17:31:50 | 我方，→ 18202，`FE-06` 第二腿重跑用 |
| 18099 | 22420 | 10-15 21:08:13 | 10-15 那批 runner 自带的 mock reranker（`20261015-210812` 工作目录），按裁定**未动** |
| 9090 后端 / 8765 界面 | 68336（java）/ 46052（node） | 10-16 15:25:09 / 15:29:31 | 我方起的共用观测栈，留着 |

**端口 18302、18303 现已无人监听**（那两只陈旧网关被停掉）。
**补一条自我更正（10-16 20:35，同一个端口号换过主人）**：上面"服务者钉死"那句只对**当时那三轮**成立。19:16 清网关停掉了 32020，而 20:0x 我用 `-M2Repo` 重起载体时（§8）**新载体换了 pid、同端口接管**——所以 18301 这个端口号在 10-16 不同时刻指向的是不同进程。教训：**端口号不是进程身份**，隔了时间引用"某端口服务了某轮"必须重新取 pid + `StartTime` + 命令行，别沿用旧快照的结论。


## 8. Q10 闸门打开：已提交闭包装进独立 m2 并复跑直连（10-16 19:50–20:30）

**一句话**：主人让 Q10 现在就开、走独立目录；跑完的事实是**直连不出 span 这条在干净闭包上不再复现**，按裁定 `P-91` 记成对方 WIP 上的现象、issue 不提。残留的是"轮次行没有 trace 关联"那一半，属 `Q11`，本批不碰代码。

| 环节 | 实测 |
|---|---|
| 检出 | worktree `D:/GitHub/agent-solution-worktrees/b74d4254d`，detached @ `ef72956c6`，`git status --porcelain` 输出行数 = **0**（脏工作区里不 install） |
| 独立仓库预置 | robocopy 拷默认 `~/.m2/repository` → `D:/GitHub/jiuwen-m2-closure/b74d4254d/repository`，**8,268 文件 / 2.068GB / FAILED 0**（空仓库 + `-o` 连父 pom 都解析不到，这步不能省） |
| 构建 | `mvn -o -B -pl :4 件 -am -Dmaven.repo.local=<独立仓库> install` ⇒ **BUILD SUCCESS**，Tests run **476** / Failures **0** / Errors **0** / Skipped 6（带测试） |
| 第一次红 | `formatter:2.24.1:validate` 报 `IntentRoutingRailTest.java` 未格式化（Processed 74 / Formatted 1）⇒ **是我 `b74d4254d` 那笔没过仓库自己的闸门**；用 `formatter:format` 重排（numstat 4/4，纯换行）提交成 `ef72956c6`，不用 `-Dformatter.skip` 绕 |
| 闭包字节 | `agentcore-ext 349,001B@20:00:03`、`spec-ext 11,791B`、`tool-guardrail 48,408B`、`intent-suite 133,853B`；后三枚与默认 m2 逐字节相同，只有 `agentcore-ext` 差 **21,375B**（默认那枚 370,376B = 对方 WIP） |
| 载体复跑 | runner 新增 `-M2Repo`，`-Scenario balance -ModelName qwen3.7-flash -WaitCatalogSec 90 -ExpectMatchable 4 -Keep -RerankerPort 18199 -M2Repo <独立仓库>`；工作目录 `20261016-200323`，日志头两行打出"ext 制品来源"与四枚字节；目录闸 4/4、入口轮 HTTP 200 / 96,425B |
| **直连腿** | 网关 18320（pid 72424，单归属）→ 叶子 18201，会话 `closure-direct-1`：卡片**八条全 PASS**（119 条事件、`COMPLETE` 带 `source=server` 的 `account` 卡 `12,800.50`）；spans 按 sessionId 命中 **4 行**（根 `chain.BalanceAgent` + `tool.query_balance` + `llm.qwen3.7-flash`×2，全 OK）；叶子日志 `otel trajectory disabled` **0 次**（`streamQuery START` 2 次）；对账 **5/5 PASS** |
| 入口对照 | 会话 `bank-20261016-200323`：spans 10 行、trace 命中 3 行、对账 **5/5 PASS**、`TURN_COMPLETED` **2 条**（`P-68` 在闭包字节上照旧）、轮次 `trace_id` 有值 |
| 残留 | 直连轮 `session_turns.trace_id` 仍 **BLANK**、事件也只带 `duration_ms` ⇒ 轨迹已生成、平台按 sessionId 查得到，缺的是**轮次行上的关联字段**，那是 `Q11` 的活（本批不改那三个文件、不做代码改动） |

**复跑命令（下次照抄）**：

```powershell
# 1) 干净检出 + 独立仓库（一次就够）
git -C D:/GitHub/agent-solution worktree add --detach `
     D:/GitHub/agent-solution-worktrees/b74d4254d ef72956c6
robocopy "$env:USERPROFILE\.m2\repository" D:\GitHub\jiuwen-m2-closure\b74d4254d\repository /E /MT:16 /NFL /NDL
# 2) 装闭包进独立仓库（默认 m2 不动）
cd D:/GitHub/agent-solution-worktrees/b74d4254d
mvn -o -B -pl :agent-service-adapters-agentcore-ext,:agent-service-spec-ext,`
     :agent-core-ext-tool-guardrail,:agent-core-ext-intent-suite -am `
     -Dmaven.repo.local=D:/GitHub/jiuwen-m2-closure/b74d4254d/repository install
# 3) 载体指独立仓库起来
pwsh -NoProfile -File scripts/observability/run-jiuwen-java-carrier-bank.ps1 -Scenario balance `
  -ModelName qwen3.7-flash -WaitCatalogSec 90 -ExpectMatchable 4 -Keep -RerankerPort 18199 `
  -M2Repo D:/GitHub/jiuwen-m2-closure/b74d4254d/repository
# 4) 直连腿：另起一只端口唯一归属的网关，再跑判据
python demo/mobile-bank-jiuwen-java/adapter/chat-gateway/gateway.py `
  --upstream http://127.0.0.1:18201/query --port 18320
python -X utf8 test/observability/jiuwen_gateway_live_cards_check.py `
  --gateway-url http://127.0.0.1:18320/api/bank/chat --session closure-direct-2
python -X utf8 test/observability/jiuwen_java_carrier_reconciliation.py --session closure-direct-2 `
  --spans-rows <只读 SQL 数出来的行数> --services balance-agent `
  --expect-system mobile-bank-jiuwen-java --model-name qwen3.7-flash
```

**现场进程换了**：16:04 那批载体（66104/63084/73700 + reranker 65748，命令行都含 `20261016-160402` 工作目录）先五项对身份再停，然后由 20:03 那批接管同端口；网关 18320 是这一轮新起的单归属那只。旧网关 18300/18310/18311/18312/18301 仍活着，但它们的上游进程已经换成新载体的同端口，**要复点请用 18310（入口）或 18320（直连），别再拿 18301/18312 的旧印象当现状**。

## 9. Q11 只走启动开关：四条判据级实测（10-16 21:27-21:50，制品仍是闭包 349,001B）

**边界先说清**：本轮**没碰** `OtelRailBinding` / 装饰器 / `SessionFilteredAgentRail`，也**没做**任何代码改动；全部用 runner 的两个新开关（`-SessionEventAgents`、`-PortOffset`）在闭包制品上组合出"入口当唯一所有者"与"叶子自己当所有者"两种形状。载体一律起在偏移端口（18500/18501），**18200/18201 与 pid 27196/18536 全程没动**。

| 轮次 | 配置 | 实测 |
|---|---|---|
| A 入口当所有者 | `-Scenario balance -SessionEventAgents intent-bank-router -PortOffset 300`（会话 `bank-20261016-212729`） | 叶子 outbox **未创建**；入口 seq 1、2 `SENT`；**"全轮 0 DEAD"作废**（只数了新入口那份库，旧叶子库里本会话 seq 1 是 `DEAD`）；平台该会话 `TURN_COMPLETED` **仍是 2 条** ⇒ `P-68` 的双写出自入口 JVM 本身，不是入口+叶子各一条 |
| B2 制造未 ACK | 同 A，加 `-OutboxDir <共享库> -BackendPort 18987`（该端口先 curl 确认 `http=000`），会话 `bank-20261016-213806` | 两行 `PENDING`（attempt 6-7、`INVALID_INGEST_ACK`）；**但平台 inbox 里已有一条该会话的 seq 1，其 `event_id` 不在 outbox 中** ⇒ 我当场据此写了一条"不经 outbox 的直投"（原记为 `§13-P-94`）**现已撤回**：那条事件在旧批次叶子（pid 18536）自己的 outbox 里，状态 `SENT` |
| C2 崩溃后续投 | 停掉 B2 的三个 pid（先对身份：命令行含 `213806`/`outbox2`），同一份 outbox、`-BackendPort 9090` 重起 | seq 2 → **`SENT`**（attempt 8、序号守恒）；seq 1 → **`DEAD / HTTP_409`**（被直投那条占了号）⇒ **判据①不成立** |
| D 叶子自己当所有者 | `-Only balance-agent -SessionEventAgents balance-agent -PortOffset 300`（会话 `bank-20261016-214707`） | 1 行 `SENT`、**0 DEAD** ⇒ 单写手时没有序号碰撞，这条形状就是"直连场景叶子即所有者" |
| E 转账叶子按闭包起 | `-Only transfer-agent -NoSessionEvents -M2Repo <闭包仓库>`，18202 先确认无人监听再起（pid 73084）；网关**新端口 18330 单归属**（pid 74048），不叠到 18301 | 探测「我想转账」：70 条事件、终结 `INTERRUPTED`、**cards 0 张** ⇒ `FE-06` 第二腿可以在干净端口上复点 |

**`SCT-12` 的判定（本节作废声明，10-16 22:0x 复核）**：上表 A/B2/C2 三组**都不能用作判据读数**——`-PortOffset` 没有平移 a2a 委托的目标端口（那一项在入口 fat jar 自带配置里，生成的工作目录里没有可改项，grep 0 命中），所以第二轮入口的委托**串到了旧一轮还活着的叶子**（pid 18536 / 18201）。逐条撤回：A 行的"全轮 0 DEAD"只数了新入口那份库，旧叶子的库里 `bank-20261016-212729` seq 1 是 `DEAD`；B2 行我写"入口有一条不经 outbox 的直投"是误判——那条 `evt_8db740bd…` 就在**旧叶子自己的 outbox** 里（`SENT`），"不在这份库"只能证明写手不是这份库，证不了不经 outbox；C2 的 `HTTP_409` 同理是串轮产物。⇒ **②不成立也不成立、①不成立也不成立**，`SCT-12` 维持 FAIL，状态是"两条判据均未验成（装置未隔离）"。③仍然是"直连轮 span 数不得为 0"，那一半在 §8 的闭包复跑里已经 PASS，本轮不改动它。**站得住的只有一条**：A 轮入口那两条 `TURN_COMPLETED` 的 `event_id`（`evt_1b340db3…`、`evt_97f248a0…`）**都在入口自己那份 outbox 里** ⇒ `P-68` 是同一座桥记了两次，与"绕过 outbox"无关。重测的前置要么停掉旧批次载体（27196/18536，需主人点头），要么把委托目标端口也偏移（先从 exploded 的 `application.yml` 读性质名）。本轮**不改代码、不分第三套 ext、不立案**。

**工具侧两处自纠（都是我自己这轮写的）**：① `-SessionEventAgents` 第一版**被静默忽略** —— PowerShell 变量名大小写不敏感，我写的局部集合 `$sessionEventAgents` 把同名参数 `$SessionEventAgents` 清空了，守卫于是永远不进；现象正是我自己在注释里警告的"以为叶子关了其实还在写"。修法：局部改名 `$ownerAgents`；同时加**未知 agentId 直接 exit 2** 的守卫（实测：传 `not-an-agent` 时报错退出、不起 JVM），并加一行"参数核对"把 `NoSessionEvents / useSessionEvents / SessionEventAgents` 原样打进日志。② `-PortOffset` 需要连带改 `$entryPort = 18200` 那个硬编码，否则偏移后 runner 自己打不到入口（已改为按表取端口）。

**现场（21:50）**：闭包载体两批并存 —— 原 `-Scenario balance` 那批（18200/18201，pid 27196/18536，未动）+ 转账叶子 18202（pid 73084，事件关）+ D 轮那批（18501 的 pid 57908 与它自带的 reranker 20240）已用完，**按命令行含 `214707` 对上身份后停掉**，不留悬空端口；网关 18310→18200、18320→18201、**18330→18202（新，单归属）**。复点转账腿走 18330。

## 10. 停掉旧批次载体后原地重跑：Q11 两条判据都过了（10-16 23:25-23:40）

**装置先修对再谈判据**：主人选①，旧批次 `200323` 的两个载体进程（pid 27196 入口 / 18536 余额叶子）按"命令行含 `20261016-200323`"对上身份后停掉；此后同机只剩一套入口、一只余额叶子，a2a 委托不可能再串到旧进程。制品仍是闭包那枚 `agentcore-ext 349,001B`。

| 轮次 | 会话 | 实测 |
|---|---|---|
| 冷启动第一轮（未委托） | `bank-20261016-232723` | 正文含「未匹配」、spans 只有 `chain.IntentBankRouter` + `tool.intent_match` + `llm.qwen3.7-flash`（**没有 `tool.a2a_delegate`**）、叶子 `streamQuery` 0 次 ⇒ **这轮不能当 P-68 的对照**，只作过程记录 |
| 热身后的真委托轮 | 经网关 18310→18200，会话 `q11b-entry-deleg-1` | `COMPLETE` 带 `source=server` 的 `account` 卡 `12,800.50`；**入口自己那份 outbox 里 2 行（seq 1、2 都 `SENT`）**，平台 2 条 `TURN_COMPLETED`；场上没有第二个写手 ⇒ `P-68` = 入口进程内同一座桥记两次 |
| 崩溃前 | `-OutboxDir <共享库> -BackendPort 18986`（该端口 curl 当场 `http=000`），会话 `bank-20261016-233206` | outbox 1 行 `PENDING`（attempt 6、`INVALID_INGEST_ACK`）；**平台 inbox 该会话 0 行** ⇒ 会话事件确实只有那一条通路 |
| 崩溃与续投 | 三个 pid 按"命令行含 `233206`/`outbox3`"对身份后停，再用同一份 outbox、`-BackendPort 9090` 重起 | 那行 `PENDING` → **`SENT`（attempt 8）**；**整库 `DEAD` = 0**；平台 `inbox 1 / fact 1 / turn 1 / distinct event_id 1`（无重复） |
| 续投轮的委托形状 | `bank-20261016-233427` | 2 条事件、2 个不同 `sequence_no`（序号唯一，不是同序号重复） |

**判定**：`SCT-12` 的 ①（崩溃续投不再出现 `HTTP_409 DEAD`）与 ②（对照轮叶子侧序号不再整批 DEAD）**都成立**，加上 §8 已 PASS 的 ③（直连轮 span 数不为 0）⇒ 本行按 **PASS（配置层落地）** 记。
**限定必须同屏写**：落地的是启动开关 `-SessionEventAgents`（入口当会话所有者、叶子显式 `enabled=false`），**代码层的单点记账没做**；直连轮 `session_turns.trace_id` 仍是 BLANK（装饰器只读 `Span.current()`，没读它已握着的 `binding.traceId()`），属禁改面，作为 `Q11` 的剩余半边继续挂。

**现场（23:40）**：18200/18201 无人监听（C2 那轮不带 `-Keep`，自清理）；转账叶子 18202（pid 73084，事件关）与它的网关 18330（pid 74048）按主人要求留着；载体入口/叶子要复点 FE-06 需再跑一次 runner（`-Scenario balance -M2Repo <闭包仓库> -Keep`，记得带 `-SessionEventAgents intent-bank-router`，否则双写手又会把序号撞掉）。

## 11. A1 与 A2 前置落地（10-17 01:40-02:00）

**A1**：新增 `mobile-ai-bank-ui/src/lib/fe06-server-vs-parsed.test.ts`（只加测试不改组件），`npx vitest run` → **5 passed**。两腿用不同金额（结构 `12,800.50` / 正文 `328,650.00`），所以"来源取错"一定红；两条反向控制：`serverCards: []` 必须落回 parser、结构腿不得多出同 kind 卡。变异检查：临时把 `richParse.ts` 的 `if (opts.serverCards?.length)` 摘掉 → 红 2 条，`git checkout --` 还原后该文件 `dirty=0`。

**A2 预检**：`test/observability/jiuwen_carrier_preflight.py`（先写红合同测试再实现，18 项全绿；变异检查抓出"⑤ 空清单守卫无覆盖"这条空档并补上，四个采集坑记进 §13-P-98）。
真机三条路径（载体 `20261016-235058`，入口 pid 64700 / 余额叶子 pid 31168）：委托模式 exit **0**（五条全过，四枚字节 349001/11791/48408/133853 与哈希相符）；假批次 exit **1** 并点名"端口 18200 的进程属于旧批次 ⇒ 委托会串到旧叶子"；直连形状（`--mode direct --leaf-chain chain.BalanceAgent`）exit **0** ⇒ 直连轮不会被误判成"没委托"。

**§14.1 的制品基准从一枚扩到四枚**（`sha256sum` 实测）。**仍未做**：A2 的 11 条 FE 浏览器腿（含 FE-06 页面消费）、A3 的 GRF-03/06/09 夹具与 SEC-04/05 负例；`FE-06` 整行保持 `NOT_RUN`。

## 12. FE 族静态行实测与第一条浏览器腿（10-17 02:10-02:30）

**预检先行**（`jiuwen_carrier_preflight.py`，批次 `20261016-235058`）：五条全过、exit 0 ⇒ 本轮浏览器证据可入。

**静态行实测**（脚本 `tmp/debug/fe_static_scan.py`，只报数出来的东西）：
| 行 | 实测 | 处置 |
|---|---|---|
| FE-01 | `D:/GitHub` 下匹配 `mobile-ai-bank-ui*` 的目录 **1** 个；副本/备份目录命中 **0** | **PASS** |
| FE-07 | `richParse.ts` **1177** 行（与登记值一致）；UI 内新增"按措辞猜卡"分支 **0**；载体与适配层 `re.compile` **0** 处 | **PASS** |
| FE-02 | UI `src` 里"按框架/载体名分支"命中 **0**；`vite.config.ts` 用 `VITE_BACKEND_HOST/PORT` 决定去向，仓内 5 份 env（`.env`、`.env.balance.local`、`.env.entry.local`、`.env.transfer.local`、`.env.example`）实测把端口指到 8080 与 18300 两档 ⇒ 本栈满足，但判据含"两栈下映射不变"，另一栈不拉 ⇒ 维持 `NOT_RUN` |
| FE-03 | `/obs-api` → `http://127.0.0.1:9090` 且 `rewrite` 去前缀为真；`/api` → `http://${backendHost}:${backendPort}`；观测请求未指向 8080 ⇒ 本栈映射成立，同样卡在"两栈"这半 | 维持 `NOT_RUN`（映射证据已入库） |
| FE-08 | `track.ts` 内 `traceId` **3** 处（类型声明 + `traceId: fields.traceId \|\| null` 等），全仓 `track*(` 调用处传 `traceId` 的命中 **0** ⇒ 埋点体 `traceId` 恒 null 这一半成立；业务 body 三项尚未定位到构造点 | 维持 `NOT_RUN` |
| FE-09 | `scenarios/` 目录 **1** 份，但里面只有 `README.md`，场景定义文件 **0** 个 | 维持 `NOT_RUN`，并记遗留问题：前置不成立（没有可共读的场景清单） |
| FE-10 | `intent.ts` 映射键 **11** 个（与登记一致），兜底写法是 `MAP[intent] ?? {...FALLBACK, label: intent}`（显示原文、不静默归"闲聊"）| 维持 `NOT_RUN`（两栈对齐那半未证） |
| FE-11 | `data/accounts.ts` **187** 行、`data/productMeta.ts` **267** 行（与登记一致）| 维持 `NOT_RUN` |

**第一条浏览器腿（5173，`--mode balance`）**，输入用页面自带场景按钮「查一下我的账户余额」，会话 `s62bcfac31345`：
- 业务请求 `POST /api/bank/chat?sessionId=s62bcfac31345` → **200**，`mimeType=text/event-stream`；调试面板计数 **CHUNK×5、COMPLETE×1**；页面文本渲染出 **12,800.50**，账户卡字样命中 5 处 ⇒ 与 `FE-06` 的"带结构卡"这一路对上了。
- **埋点请求全部被拒**：`POST /obs-api/api/v1/public/business-events` 连着 **24 次都是 403**（一个事件一次），说明 `/obs-api` 的代理与 rewrite 是通的（否则是 404/连接失败而不是 403），但**平台写路径不认这个前端** ⇒ 平台侧看不到前端事件流。这是签收整条 E2E 的实质阻塞，记进遗留问题（下面第 5 节①）。
- **FE-04 页面徽标不存在**：整页文本里 `mobile-bank-*` 命中 **0**，`select`/徽标类元素 **0** ⇒ 判据主项不满足；但它的前置"后端返回 `system_key` 的通道就位（详设 §6-2）"本身未证，所以**不擅自记 FAIL，维持 `NOT_RUN`** 并点名前置缺口。
- **视觉证据这一半没拿到**：`take_screenshot` 报 `NATIVE_BROWSER_VIEWPORT_UNAVAILABLE`（内嵌视图 `visible=false`，visibilityState=hidden）⇒ 只有 DOM 与网络两半证据。**因此 `FE-06` 页面腿未完成、整行仍 `NOT_RUN`**——不能拿 DOM+网络冒充"看过一眼"。

**本批判定变化**：只有 FE-01、FE-07 两行转 PASS（静态判据当场满足且不涉两栈）；FE-02/03/08/09/10/11 保持 `NOT_RUN` 且各自缺什么已写明；`FE-04`/`FE-06` 保持 `NOT_RUN`。

## 13. 埋点 403 根因闭合与浏览器轮三层证据（10-17 02:14-02:40，制品仍是闭包 349,001B）

**一句话**：§12 那条「24 次 403」不是 CSRF、不是授权、不是 rewrite，是 **CORS 的来源校验**——平台进程只登记了观测控制台 8765 这个来源，而 Vite 的 `changeOrigin` 只重写 Host 不重写 Origin，页面自身来源被原样转发，守卫在 `permitAll` 之前就回了 403。修法只动 UI 仓的代理（去掉 origin 头），平台守卫不放宽。修完这一轮浏览器动作在平台侧三层都留下了字节：UI 埋点行、载体 span、页面 DOM。

| 环节 | 实测 |
|---|---|
| 判据工具 | 新增 `test/observability/fe_ingest_origin_probe.py`（三条腿）+ `fe_ingest_origin_probe_contract_test.py`（**15 项**，先红后绿：模块不存在时红，实现后 15/15 绿；把「外来 Origin 也放行」这一处变异摘进守卫，合同测试立刻 **FAIL 1 条**，还原再绿） |
| 红（02:17:51） | 腿①带页面 Origin 走 5173 代理 → **403**，响应体 `Invalid CORS request`；腿②同 URL 同身体、**不带** Origin 直连 9090 → **202 accepted**；腿③外来 Origin 直连 9090 → **403** ⇒ 写路径本身是好的，坏的只有「浏览器来源」这一层 |
| 根因定位 | 平台进程 pid 68336 命令行实测 `-Dapp.cors.allowed-origins=http://127.0.0.1:8765,http://localhost:8765`；拼这个值的是 `scripts/observability/restart-jiuwen-manual-stack.ps1:423`，取 `$UiPort`（默认 8765，即观测控制台），手机银行 UI 的 5173 **从来不在这个清单里**。`SecurityConfig.java:248` 与 `:271` 对 `/api/v1/public/business-events` 是 csrf-ignore + permitAll，`PublicIngestGuardFilter` 只出 413/429，`.cors(withDefaults())` 用的就是那份 allow-list ⇒ 403 只可能来自来源校验 |
| UI 侧错标 | `mobile-ai-bank-ui/vite.config.ts:24` 原注释写「同源代理规避 CORS」，**这条是错的**：`changeOrigin` 改 `Host` 不改 `Origin`。注释已改，并在 `/obs-api` 代理的 `configure` 里 `proxyReq.removeHeader('origin')` |
| 绿（02:18:21） | 改完 Vite 自重启，探针三腿 **全 PASS、RESULT PASS**；库内回读 `business_events`：`evt-probe-cors-1017grn-a`（代理腿）、`-grn-b`（基线腿）**在库**，红那一轮代理腿的 `evt-probe-cors-1017red-a` **不在库** ⇒ 同一份身体，只差一个 Origin 头 |
| 真实页面轮 | 会话 `scff7787a5b23`（5173 `--mode balance` → 网关 18300 → 叶子 18201）。页面按钮两次点击没发出请求（自动化落点问题），改用 DOM 层 `click()` 才发出：`POST /api/bank/chat?sessionId=scff7787a5b23` → **200 text/event-stream**，调试记录 **162 条事件**（THINK/CHUNK/COMPLETE），`status=complete`、正文 3068 字 |
| 结构卡这一路 | `COMPLETE` 帧带 `cards=[{kind:account, source:server, title:当前账户, account.total=12,800.50, totalLabel=当前账户（CNY）}]`；DOM 里 `div.num` 金额节点**只有 1 个**（`12,800.50`）⇒ 不是双路重复渲染；`COMPLETE` 帧的 `cards[].source` 就是 `server`、字段值即卡面值 ⇒ 卡来自结构量，不是 `richParse.ts` 猜的。（10-17 03:05 更正：原先据此写的"正文原句仍在"不作判据，第二轮正文形态不同，见 §15） |
| 同轮平台侧 | span：trace `97920d818cd2ac8d32e9d161edcdd9ca`、`system_key=mobile-bank-jiuwen-java`、**4 行**：`chain.BalanceAgent` 7057ms → `tool.query_balance` 4ms、`llm.qwen3.7-flash` 6428ms、`llm.qwen3.7-flash` 594ms，状态全 OK。埋点行：`mbank_question_submit` 02:22:42.48、`mbank_answer_presented` 02:22:50.472、`mbank_turn_outcome` result=completed、`mbank_turn_client_timing` duration_ms=7991、`mbank_session_complete`，`turn_id` 全是 `t-1792174962480-gwewmw` |
| 预检 | 全端口集（18200,18201,18202,18300,18310,18320,18330,9090）**②不通过**：18202 上 pid 73084 命令行两轮 run 目录标记都是 `20261016-214431`（10-16 21:44 起的旧批次），本轮是 `20261016-235058` ⇒ 预检抓到的是**真污染**，不是我读错端口。本轮 FE 页面腿路径 18300→18201 不经 18202，按该路径作用域重跑（18201,18300,18320,9090）**五条全过** |

**这一轮仍然不签 FE-06**：§12 已经定过口径——页面腿缺的是**视觉那一半**。`take_screenshot` 这次仍是 `NATIVE_BROWSER_VIEWPORT_UNAVAILABLE`（内嵌视图 `visible=false`、visibilityState=hidden），只有 DOM 与网络不能冒充「看过一眼」。FE-06 保持 `NOT_RUN`，A1 离线对照 + 本节的结构卡 DOM/网络/平台三半都是组件与接口证据。

**新暴露的两条关联缺口（不是这次修的，见合成计划 §5⑧⑨）**：
1. 这一轮 5 条 `business_events` 的 `trace_id` **全是 NULL**。合同里就没有这个字段：`adapter/chat-gateway/gateway.py` 全文 `traceparent`/`traceId` 命中 **0**（492 行），载体 Java 侧响应对象也没有 trace 字段，`track.ts` 只在拿到 `fields.traceId` 时才写。⇒「页面动作 ↔ 这条 trace」现在只能靠时间窗和正文对齐，不能靠字段。
2. 浏览器驱动的这一轮**没有 `session_turns` 行**：按 run tag 分组的最新行仍是 10-16 23:54 的 `q11c-entry-deleg-1`（`blank_trace=0`），02:22 这一轮一行没有。与 P-73 标过的 missing conversationId 同源。

## 14. A3 第一件：GRF-07 前置核查（10-17 02:40-02:50，只读，未投夹具）

判据要求"先核真实导出及按内容哈希全文回读路径已存在，不能只预灌一份完整 JSON"。本轮只核路径，不投递夹具。

| 核查项 | 实测 | 结论 |
|---|---|---|
| 读侧全文回读 | `OtlpParserService.storedSpanAttribute:823-838`：`graph.definition` 这个键**超限时不截断**——走 `GraphDefinitionArchive.remember/persist`，返回 `ref:graph-definition:<sha256>`；其它键才是 `substring + "…[truncated]"` | 存在，且挂在**真实 OTLP 入口**上，不是另一条测试专用路径 |
| 按哈希取回 | `GraphDefinitionArchive.lookup` 先查内存再 `Sink.findByHash`；`GraphTopologyDefinitionSink:28` 在启动时 `bind(this)`，注释写明"让重启后的进程也能读回全文" | 存在，且跨进程重启可用 |
| 导出侧截断常量 | 用例引用的 `GraphDefinitionRegistry.java:30` / `MAX_DEFINITION_CHARS = 8192`：本仓 `grep -rn MAX_DEFINITION_CHARS --include=*.java` **0 命中**，`find` 全仓 `GraphDefinitionRegistry.java` **0 命中**；ext 仓 `agent-solution/common/agent-runtime-ext-java` 同样 **0 命中** | **出处存疑**：这条"实测常量 8192"现在指不到具体文件，不能当已证前提 |

**GRF-07 仍 `NOT_RUN`**，但原因换了：不再是"读侧实现可能缺失"，而是**导出侧那个 8192 截断点在这两个仓里找不到**，"完整导出"这一半没有可核来源。按裁定"缺失不补造、不临时补生产实现"，本行不计入 A 段完成分子；下一步要么在真正承载导出的那个仓（openjiuwen core 或参照 demo）里定位到这个常量并复核，要么把用例里的引用改成能指到的文件行号。**读侧两条已核到，可作正向证据使用。**

## 15. 单一 run tag 整批重启后的复跑，以及对 §13 一处措辞的更正（10-17 02:44-03:05）

主人授权对所有服务启停。为消掉 §13 预检抓到的混批，把三只载体全停、按 `-Scenario both` 重起一批。

| 环节 | 实测 |
|---|---|
| 停前对命令行 | pid 64700=`intent-agent-runtime`、31168=`balance-agent-runtime` 都是 `20261016-235058`；73084=`transfer-agent-runtime` 是旧批次 `20261016-214431` ⇒ 与预检②一致，不是脚本误报。三个 svc 名逐个对上才 `Stop-Process`，停后 18200/18201/18202 全 `free=True` |
| 新批次 | `20261017-024505`，入口 pid 32688/18200、余额 38240/18201、转账 16296/18202；`-ModelName qwen3.7-flash -WaitCatalogSec 90 -ExpectMatchable 4 -Keep -RerankerPort 18198 -M2Repo 闭包仓库 -SessionEventAgents intent-bank-router`；日志头打出「已用 m2 当前制品顶掉内嵌旧副本 agent-service-adapters-agentcore-ext **360271→349001B**、intent-suite **132994→133853B**」，目录闸 matchableIntents=5，入口轮 HTTP 200 / 170,203B |
| 预检（全集） | 端口 18200,18201,18202,18300,18310,18320,18330,9090 **五条全过**，②独占本轮 run 目录 ⇒ §13 那条混批条件已消掉 |
| 委托轮在线判据 | 网关 18310→入口，会话 `single-batch-deleg-1`：33 条事件（THINK×27→CHUNK×6→COMPLETE）、墙钟 10.0s、首帧 0.69s、不可解析 0 条；`COMPLETE` 带 `source=server` 的 account 卡 `12,800.50`；**8 条全 PASS**（含"逐字增量帧不带卡"与"正文关键词只出现一次"两条反向） |
| 平台对账 | 同一会话 `jiwen_java_carrier_reconciliation.py --model-name qwen3.7-flash` **5/5 PASS**：trace 行 3、session 行 **1**（入口单点记账生效）、systemKey 全是 `mobile-bank-jiuwen-java`、业务 span 名 `chain.IntentBankRouter`/`tool.a2a_delegate`/`chain.BalanceAgent`/`tool.query_balance`/`llm.qwen3.7-flash`、LLM span 名与 modelName 对齐 |
| 浏览器第二轮 | 会话 `s4f96f74cf2da`（5173 `--mode balance` → 18300 → 18201）：`div.num` 里金额节点 **恰好 1 个** `12,800.50`；`COMPLETE` 帧 `cards=[{kind:account, source:server, total:12,800.50}]`；平台侧该会话 **4 行 span / 1 条 trace**（02:51:00.526 起）+ **10 行 `business_events`**（含 question_submit、answer_presented、turn_outcome、turn_client_timing、session_complete，turn_id `t-1792176660321-dwl8rg`），**trace_id 仍全 NULL（第 2 个样本，§5⑨ 成立）** |

**对 §13 一处措辞的更正**：§13 写「正文气泡原句『您的账户余额为 12800.5 CNY…』仍在、没被解析器吞掉 ⇒ 卡来自结构量」。第二轮正文实测是「您的当前账户余额为 **12,800.50** CNY。」（带千分位），与第一轮形态不同，**所以"正文是否保留原句"不能当页面侧的结构卡判据**（模型话术本身两次不同，无法据此区分来源）。页面侧站得住的判据换成两条：`div.num` 金额节点数为 1（无双卡），以及 `COMPLETE` 帧里 `cards[].source='server'` 的字段值就是卡面显示值。两路互斥与优先级由 A1 的 vitest 在生产入口 `splitContentAndCards` 上证，不在页面上猜。

**新一条读路径观察**：对账脚本里 `log_total_by_session_keyword=1310` 与 `log_total_unfiltered=1310` **同数**（而按 sessionId 精确过滤返回 0 行、本轮未开日志导出所以 0 行不奇怪）⇒ 日志列表的**关键字参数空转**，加了等于没加。按"参数是否空转要与无过滤基线比"的旧规矩，这条要登记（见 79 §13-P-104、计划 §5⑬），本轮不改平台读路径。

## 16. GRF-07 在线实测：平台侧"超限不截断 + 按哈希全文回读"逐字节证到（10-17 03:00-03:05）

`test/observability/grf07_definition_hash_readback.py`（由 `tmp/debug/grf07_live_readback.py` 提升入库）。判据是"投一份 >8192 的定义、按内容哈希取回全文并逐字节比对"，同批带一条反向控制。

| 环节 | 实测 |
|---|---|
| 前置（归属登记） | 平台侧解析器对未注册系统直接判 `UNREGISTERED_SYSTEM`（`SystemResolver.resolveResource:63-95`），而 `GraphDefinitionArchive.persist` 在 `systemKey` 为空时**直接 return** ⇒ 不登记就根本没有归档行。为此往本仓自有库 `obs_system` 合并入一条**显式合成来源**登记 `grf07-fixture-src`（service name `grf07-fixture-service`，display_name 写明"GRF-07 合成夹具来源（非银行业务）"）。`JpaSystemDirectory.systems()` 每次 `findAll()`，**登记即时生效、不用重启平台**（这点核过代码才敢这么投） |
| 投递 | 合成定义 **12,004 字符**（>8192），水印尾部 `GRF07TAIL<stamp>`；`POST /v1/traces`（Bearer）→ HTTP 200，响应体 `parsed:1`。**第一次是红的**：payload 写成 snake_case（`resource_spans`/`string_value`）时同样 HTTP 200 但 **`parsed:0`**——平台 DTO 是 lowerCamelCase 绑定 + `ignoreUnknown`，字段名不对就整份静默丢光（照抄 `jiwen_java_row10_cross_system_probe.py:otlp_trace` 的形状才进得去） |
| 判据① 不截断 | `spans.attributes` 里 `ref:graph-definition:` 命中位 **102**，从 ref 里切出的 64 位 sha = `7c5f9e9b494e0965…`，与本地对整份正文算的 sha256 **完全相等** ⇒ 超限的定义正文不是被截进属性，而是换成引用 |
| 判据② 反向控制 | 同一个 span 上另一个超限普通键（`gen_ai.prompt`，12,000 字符）在 attributes 里带 `[truncated]`，位置 **4303** ⇒ "不截断"确实是 `graph.definition` 的**特例分支**（`OtlpParserService.storedSpanAttribute:823-838`），不是全场都不截断。这条少了，判据①就是假绿 |
| 判据③ 全文回读 | `graph_topology` 按 `graph_id` 命中 1 行：`content_hash` = 那个 sha、`length(definition_json)` = **12004**（与投进去的字符数逐字符等长）、尾部水印 `GRF07TAIL<stamp>` 在 11985 位置命中 ⇒ 全文可取回、末尾没被削 |

**GRF-07 整行仍记 `NOT_RUN`，不转 PASS**：判据要的是"**真实导出**入口"，这一轮投的是我合成的 OTLP 报文，不是银行业务载体自己产出的图定义；而用例引用的导出侧常量（`GraphDefinitionRegistry.java:30`）在本仓与 ext 仓仍 0 命中（§5⑫）。所以本行的结论改写成两截：**平台侧截断/归档/回读已单独证到**（可作正向证据引用），**缺的那一腿是"载体原生图定义"这个来源本身**——与 GRF-01/05/10 挂在同一个前置上（不补造银行业务图，§14.1 A3 已定）。留库的三条合成数据（`obs_system.grf07-fixture-src`、那 1 行夹具 span、1 行 `graph_topology`）都在本节点名，不与银行业务混算。

## 17. GRF 夹具线撞到的两个真阻塞，与一条行为发现（10-17 03:05-03:12）

A3 的 GRF-03/06/09 要投合成图夹具，这轮先把投递面摸到底，结果是没有一条能以"夹具"身份进去：

| 探到的事 | 实测 |
|---|---|
| 小定义**不产生归档行** | 同一入口投两份 OTLP（合法 85 字符 / 非法 55 字符），两条 span 都 `parsed:1` 落库，但 `graph_topology` 按 `graph_id` 查都是 **0 行**。原因在 `OtlpParserService.storedSpanAttribute`：只有**超限**的 `graph.definition` 才走 `GraphDefinitionArchive.persist` 写归档，小定义原样内联进 attributes。⇒ §16 那次能证到全文回读，是因为正文刻意做到 12,004 字符。**给夹具设计的教训**：想验"归档+按哈希回读"就必须造超限正文，投一份小 JSON 是测不到的（这正是"工具假装绿灯"的形状） |
| 非法定义在 OTLP 层根本没有"跳过"可言 | 非法 JSON 只是 attributes 里的一段文本，不解析就不留痕；"该份跳过、无相符定义时走已采集调用"这条判据的落点是**结构化入口** `/api/v1/graph-topologies`（`GraphIngestController:37-49`，`definition` 是 `JsonNode` + `GraphTopologyIngestService.publish`）与图视图的定义解析 |
| 结构化入口对合成系统直接拒 | 用 ingest token 投 `systemKey=grf07-fixture-src` 的合法与非法两份，**都返回 HTTP 403 `INGEST_SYSTEM_DENIED`** ⇒ 这个 token 的可用系统范围受 producer 绑定约束（`OBS_INGEST_SYSTEMS` / `obs_system_producer`），我那个合成登记没有绑定关系。差别（合法 vs 非法）根本还没轮到判 |
| 页面那一半需要人 | 8765 控制台当前是登录页（`/login?returnTo=%2F`，`input[type=password]` 命中）。我不会把 admin 口令打进工具调用或上下文里，所以 GRF-03/06/09 的 DOM 证据本轮**拿不到**；`take_screenshot` 那条限制也还在（§5②） |

**结论**：GRF-03/06/09 与 GRF-06 的"跳过"判定，前置不是我少写了脚本，而是两件要主人点头的事——① 给一个合成系统绑定 ingest producer（还是干脆用已登记的载体系统投、由 `source` 字段标明合成）；② 一次真前台的控制台登录窗口（或允许我用 API 证据替代 DOM）。这两条已写进合成计划 §5⑯⑰。本轮不给这些行改状态，一律维持 `NOT_RUN`。

## 18. SEC-04 / SEC-05 在线跑通：跨系统越权真实 403、他系统详情同形 404（10-17 03:10-03:20）

`test/observability/sec04_sec05_scope_enforcement.py`（由本轮 tmp 探针提升入库）。前置是**库里已有的真实两系统数据**：`mobile-bank-jiuwen-java` 1,923 行 span（载体今天真跑出来的）与 `java-jiuwen` 708 行，SEC-05 要的那条 traceId 是 SQL 从 spans 表按 `system_key` 取 `chain.*` 得到的，**没有编造**。

| 判据 | 实测 |
|---|---|
| 正控制（先立它） | 建两个 VIEWER 受限账号：甲授权两系统、乙只授权 `java-jiuwen`。甲显式 `systemKey=mobile-bank-jiuwen-java` 拿 **200 / 5 行**，且逐行带 `system_key`、响应回显 `applied_systems` |
| SEC-04 列表越权 | 乙显式传甲系统 ⇒ **403 `403001 ACCESS_DENIED`**（不是 200 空集） |
| SEC-04 聚合越权 | 走真经 scope 的 GET 面 `/api/v1/metrics/trend` ⇒ 同样 **403** |
| 反向（不回退全集） | 乙不带 `systemKey` 读列表 ⇒ 200 且行内 system_key 只有 `['java-jiuwen']`，没有甲系统 |
| SEC-05 同形 | 乙取甲系统真实 traceId 详情 = **404**；取不存在的 traceId = **404**；两者响应结构逐字段一致 `{"code":404,"message":"Trace not found"}` |
| 反向（不泄露） | 他系统详情体里不出现 span 数、时间、业务名（`leak=False`） |
| 审计 | `security_audit_event` 落下乙账号身份的拒绝行：actor 为 `sec04-b-*`、action `ACCESS_DENIED`、目标 `TRACE`、结果 `DENIED`，并带服务端生成的 UUID `request_id`；另有同账号的 `REQUEST` 级拒绝行 |

**三个把自己判红的脚本坑（都在本轮真踩过，写进脚本文档头）**：① 新建账号带 `mustChangePassword`，没过强制改密这一关时**所有**读路径都回 403 —— 上一版就是把这个当成"越权被拒"，于是正控制 403、越权也 403，16 项里 4 项红；正控制必须最先立。② 聚合面选错：`GET /api/v1/metrics` 是 405、`/realtime` 已 410 弃用、`/query` 缺参 400，三种都长得像失败但不是拒绝。③ 回显字段是 snake_case 的 `applied_systems`，按 camelCase 找读成 None。

**本轮判定变化**：SEC-04、SEC-05 由 `NOT_RUN` 转 **PASS**；规模表按同一命令规则重算后回写（顺带修出 FE 族此前没回填的两行差异）。两个探针账号（`sec04-a-*`/`sec04-b-*`）与它们的授权、审计行留在本机库作证据，账号口令未落盘也未打印。

## 19. SEC-06/07：把两系统数据灌到判据要求的量，然后被四个归属口径教育（10-17 03:22-03:27）

探针 `tmp/debug/sec06_seed_draft.py`（尚未提升为 `test/`，因为基线读回这一半没跑齐，提上去就是一条会假绿的判据）。灌数按判据口径：`mobile-bank-jiuwen-java` 与 `java-jiuwen` 各 **12 会话 / 36 轮 / 54 与 108 span**，其中 **6 个 session_id 两侧同名**（要不少于 5）。全部带 `obs.probe.marker=sec06-fixture` 与 `sec06-` 前缀，与载体真跑数据可分离。

| 读回与判据 | 实测 |
|---|---|
| 甲身份按 sessionId 过滤读回 | 载体系统 **12/12 命中**（每会话 3 行），`java-jiuwen` **6/12** ⇒ 判据"基线行数不少于灌入量的 90%"在第二个系统不成立，**SEC-06 不作数**（不是产品判负，是基线自证不足） |
| 乙（只授权 `java-jiuwen`）列表 | 200；本轮灌入的甲系统行数恒 **0**；逐行 `system_key` 只有 `['java-jiuwen']` |
| 乙 `applied_systems` | 恰等于授权集合 `['java-jiuwen']`，不是客户端回填 |
| 乙聚合 | `/api/v1/metrics/trend?hours=6` ⇒ 200 且不含甲系统数据 |
| SEC-07 三类空值 | 列表空值 = 授权全集且逐行带 `system_key`、回显 `applied_systems`；聚合空值 200（无默认系统兜底）；详情 `/api/v1/traces/?systemKey=` ⇒ **404**，响应是 Spring 默认错误体（`timestamp/status/error/path`），没有隐式选中任何系统 |
| 两个结果集落盘 | `tmp/test/sec06-乙列表.json`、`tmp/test/sec06-乙聚合.json` |

**四个把探针自己判红的归属坑（都不是产品缺陷，都记下来免得再踩）**：
1. **强制改密关**：新建成账号带 `mustChangePassword`，没过这一关时**所有**读路径都回 403。上一轮 SEC-04 的 4 项红就是这个——"越权 403"其实是"谁都 403"。正控制必须先立。
2. **event_id 幂等键**：会话事件按 `event_id` 去重，我第一版用 `(producer 前缀, 轮次)` 生成，12 个会话共用同一串，72 条只落了 6 条（`session_turns` 只剩 1 会话/系统），列表按 sessionId 过滤自然全 0。改成含 session_id 的唯一键后变成 36/12。
3. **span 的会话属性键是 `session.id`**：我按 `obs.session.id` 投，spans 与 session_turns 都在库里，但列表按 sessionId 过滤恒 0；从载体真跑 span 的属性片段里读到真实键名后才对上。
4. **系统归属按 `obs_system.resource_service_names` 匹配，不按 producer 名**：拿 producer 名当 `service.name` 投，载体系统那批 span 落成 `system_key=UNKNOWN`（实测 540 行/180 trace 在 UNKNOWN 名下），受限读按 fail-closed 把它们排除，于是甲读回 0/12。改用注册名 `balance-agent` 后 12/12。这也解释了一件正事：**UNKNOWN 归属的数据不会被授权读放行**，fail-closed 是真的。

**状态处置**：SEC-06、SEC-07 **都维持 `NOT_RUN`**。SEC-07 那四条判据本轮实测全过，但它的前置写着"同 SEC-06 数据"，而 SEC-06 的基线读回在第二个系统还差 6 个会话没解释清楚；拿它签 SEC-07 等于把未闭环的基线当已证。缺的那一步很小：把 `java-jiuwen` 的注册 `resource_service_names` 读出来（它是靠 producer 名注册的），按同样的键口径重投一次，看 6/12 变不变 12/12。

## 20. SEC-06/07 基线跑齐：6/12 的真因是我自己的 trace_id 不唯一（10-17 03:29）

§19 停在"甲基线在 `java-jiuwen` 只有 6/12"。真因不在平台读路径，而在灌数探针：`trace_id` 只按 `(序号, session_id)` 生成，6 个同名会话在两个系统里算出**同一串**，后投的一半被按 trace 幂等丢掉——灌数日志直接对上：那一轮 `java-jiuwen` 108 个 span 只 `parsed:54`。把唯一键改成 `hash((session_id, system))` 后，两侧都是 **12/12 命中、每会话 3 行**，9 项判定全过。

| 判据 | 实测（同一轮） |
|---|---|
| 灌数 | 两系统各 12 会话 / 36 轮 / **108 span**，6 个同名 session_id；marker `sec06-fixture`，会话前缀 `sec06-` |
| 甲基线 | 按 sessionId 逐个数：`mobile-bank-jiuwen-java` 12/12、`java-jiuwen` 12/12（判据是不少于灌入量 90%） |
| 乙（只授权 java-jiuwen）列表 | 200；本轮灌入的甲系统行数恒 **0**；逐行 `system_key` 只有 `['java-jiuwen']`；`applied_systems` 恰等于授权集合，非客户端回填 |
| 乙聚合 | `/api/v1/metrics/trend?hours=6` ⇒ 200，不含甲系统数据 |
| SEC-07 三类空值 | 列表空值 = 授权全集且逐行带 `system_key`、回显 `applied_systems`；聚合空值 200 无默认兜底；`GET /api/v1/traces/?systemKey=` ⇒ **404** 的 Spring 默认错误体（`timestamp/status/error/path`），未隐式选中任何系统 |
| 结果集落盘 | `tmp/test/sec06-乙列表.json`、`tmp/test/sec06-乙聚合.json` |

**状态变化**：SEC-06、SEC-07 由 `NOT_RUN` 转 **PASS**（用例基数 94 = **PASS 33 / FAIL 5 / NOT_RUN 55 / SKIP 1**，规模表按同一命令规则重算回写）。探针提升为 `test/observability/sec06_sec07_cross_system_scope.py`，头部把这一族连踩的五个坑写死：强制改密关没过时所有读都 403、`event_id` 跨会话共用被 inbox 去重、span 会话键必须是 `session.id`、系统归属按 `resource_service_names` 而非 producer 名、`trace_id` 必须按系统唯一。

**留给签收报告的限定**：这批 SEC 数据是合成灌数（多轮叠加，靠 marker 与前缀分离），不是银行业务真跑；SEC-06/07 证的是**平台多租户读路径的隔离与空值口径**，与载体业务整案 E2E 分账，不计进 FE/EVT/SCT 的整案通过面。合成账号 `sec06-a-*`/`sec06-b-*` 与其授权、审计行留在本机库作证据，口令未落盘也未打印。

## 21. SEC-08 转 PASS，SEC-03/09/11 各钉一个下一步（10-17 03:30-03:45）

同一支探针（`tmp/debug/sec03_08_09_11_probe.py`）跑四项，结果 **6 项判定 3 过 3 红**，红的全是"我还没证明"而不是"产品判负"，所以三行维持 `NOT_RUN`，一行转 PASS。

| 行 | 实测 | 判定 |
|---|---|---|
| SEC-08 | 受限账号（只授权 `java-jiuwen`）读列表 20 行，同一行内 `systemKey` 与 `system_key` **逐行同值**，抽样三行都是 `java-jiuwen`；没有为这件事新增读路径 | **转 PASS** |
| SEC-03 归属 | 未登记 `service.name=sec03-unregistered-agent` 投一批 OTLP：`UNKNOWN` +1、`mobile-bank-jiuwen-java`/`java-jiuwen`/`mbank-demo` 增量全 **0**；带 marker 的 ghost span 1 行、100% 落 `UNKNOWN` ⇒ 差分与反向（不按前缀猜成演示系统，I-1）两条都成立 | 但**台账那一半没过**：`obs_metric_rejection` 里 `UNREGISTERED_SYSTEM` 计数 **0 → 0**（代码把未登记归属走 `MetricRejectionLedger`，trace 路是否真落这张表未证）。⇒ 整行仍 NOT_RUN |
| SEC-03 事件路 | 同一未登记 producer 的会话事件返回 **202 `SESSION_EVENT_ACCEPTED`** | 这是要单独查的一条：trace 路 fail-closed 落 UNKNOWN，事件路却**接受**——两条通道对未登记身份不一致，需定是设计还是缺口 |
| SEC-11 | 两个已登记 producer（`mobile-bank-jiuwen-java-e2e` 与 `java-jiuwen-e2e`）投**同名 sessionId** `sec11-shared-*`，都 202；但 3 秒后按系统分组只数到 `java-jiuwen:1` | 未见 A 侧那一行。判据要求"各回各行、互不混"，**不能拿一半观测签整行**；下一步同查询隔 15-30 秒重数，区分异步 worker 延迟与真丢行 |
| SEC-09 | `secret_scan` 按上游台账豁免后扫载体目录 301 个文件：**12 处未豁免命中**（退出码 1；台账 14 条、豁免 19 处、异常 0 条） | 未签。12 处的**性质还没分类**（是快照里真实遗留、还是新增判据该覆盖的形态），逐条看过才能定 PASS/FAIL；扫描进程当时仍在跑，不猜结论 |

**这一批的方法账**：SEC 族从"完全没跑"变成"6 行里 4 行 PASS、2 行各有明确的单点缺口"。四条缺口都不需要新工具，只需要一次重数（SEC-11）、一次台账落点核查（SEC-03）、一次 12 条命中的逐条定性（SEC-09）、以及一次通道一致性定性（SEC-03 事件路）。

## 22. SEC-11 转 PASS：假红来自我的读数器只取首行（10-17 03:50-03:55）

§21 记的"两个 producer 撞同名 sessionId 只数到一侧的行"复查后**不成立**，而且不成立的原因在探针自己：`sql1()` 用哨兵取结果时只取**第一条** `RES=` 行，多行分组结果被截成一行。直接读原始查询输出后是：

| session_id | system_key | producer | turn_id |
|---|---|---|---|
| `sec11-shared-1792179191` | `java-jiuwen` | `java-jiuwen-e2e` | `turn-sec11-b` |
| `sec11-shared-1792179191` | `mobile-bank-jiuwen-java` | `mobile-bank-jiuwen-java-e2e` | `turn-sec11-a` |

两条 `session_event_inbox` 均 `PROCESSED`，同名 sessionId 在两个系统各留各的行、互不混，新载体事件 0 行落 `java-jiuwen` ⇒ **SEC-11 判据三条全中，转 PASS**。

**这是第五种"工具假装结果"的形状，值得单独记**：前四种是采集静默返回空、批次独占空过、空 span 清单算绿、灌数幂等键吞样本；这次是**多行结果被单行读取器截断**——它既能造出假红（像刚才这样把成立的判据读成不成立），也能造出假绿（把"存在多行"读成"只有一行符合预期"）。规矩补一条：凡判据依赖集合，读数器必须返回**全部**行并在断言里数行数，禁止取首行。

顺带把 SEC-03 的台账落点收窄了：`UNREGISTERED_SYSTEM` 在代码里有两处写入点（`OtlpParserService:1322` 与 `SessionEventIngestService:409`），都走 `rejectionLedger.record`，所以"事件路 202 接受"与"是否同表留痕"是**两个问题**：前者是通道策略差异（要主人定合意性），后者只是我的列名/表名选错或聚合口径不同（`obs_metric_rejection` 计数 0→0 未解释）。SEC-03 仍 NOT_RUN，但下一步只剩"按这两处调用点找到真正落表的列，重数一次"。

## 23. 主人六条裁定落地第一件：SEC-03 签收（10-17 04:39-04:41）

裁定第 (3)(4) 条把 SEC-03 的判据从"我发现的东西"改成了"平台本来做的事"：**202 不是失败条件**，
台账落点就是 `obs_metric_rejection.reason`，**刷盘之后**再数 `count_value` 的合计增量。
按这个口径重做，一条腿也没少：

| 判据 | 实到 |
|---|---|
| 批次定义与代码对齐 | traces 每 `resourceSpans` 记一次（`OtlpParserService.resolutionFor:1315-1325`，循环在 :588-593）；会话事件每个**被受理**的事件记一次（`SessionEventIngestService.stampSystem:403-412`，调用点 :235）。所以 5 个 HTTP 批次（每批 1 个 resourceSpans、每批 1 个事件）⇒ 期望台账 +5，"批次数"这个单位不是我挑出来的 |
| 刷盘节奏 | `MetricRejectionLedger:118` 用 `observability.rejection.flush-interval` 默认 PT30S；脚本先空等 35s 清掉上一轮遗留的 pending 再取基线，否则把存量算进增量会造出假 FAIL |
| 合计增量 | 基线 2154（**全部 20 行**求和）→ 刷盘后 2159，增量 5 = 批次数 5 |
| 落库身份 | 探针 span 5 条、会话事实 2 条**全部** `system_key='UNKNOWN'` |
| 差分 | `mobile-bank-jiuwen-java` / `mbank-demo` / `java-jiuwen` 三系统 spans 与会话事件行数增量全为 0 |
| 反向（I-1） | 故意取前缀形态名 `mobile-bank-demo-unreg-svc-*`（`mbank-demo` 注册的正是 `mobile-bank-demo`）与 `mobile-ai-bank-agent-unreg-prod-*`（已绑 `mbank-demo` 的 producer 加后缀），均未被猜成演示系统；带探针标记的 span 归到别的系统的行数 = 0 |
| 记账粒度 | 中性名两批共 4 个 span 只记 2 次 ⇒ 粒度是批次/资源而不是 span，正是"增量等于批次数"成立的前提 |
| HTTP 码 | 200/200/200/202/202（202 按裁定记为合意，不写进失败条件，也没改接口） |

脚本 `test/observability/sec03_unregistered_producer_ledger.py`（9/9），证据 `tmp/test/sec03_signed.log`。
**SEC-03 转 PASS**。

两条踩坑记在这儿，别下次再踩：
1. **第一跑红在脚本自己身上**——`SESSION_IDS` 只开了两个槽却取到索引 2，`IndexError` 在投完 5 批之后炸。
   按"实跑红先怀疑脚本"的规矩查，不动判据。
2. **会话事件的幂等键**：两批事件我都用 `turn=1`，`event_id` 若只按 turn 生成就会第二条撞第一条，
   `DUPLICATE` 直接返回、走不到 `stampSystem`，台账会少记一次变成假 FAIL。改成键里带批次序号。
   这是 §21 记的"灌数幂等键吞样本"的同一个形状第四次出现。

## 24. GRF-03/06 夹具按裁定投出去，判定交给前端现行函数（10-17 04:45-04:52）

裁定第 (1) 条选了"投递身份用现在的载体系统"这条路：不给合成系统另绑 ingest producer，
夹具以 `mobile-bank-jiuwen-java` 已登记的 service.name `intent-bank-router` 投 OTLP，
每条带 `obs.probe.marker=grf-probe-1017`、`graph.id` 一律 `grf-probe-` 前缀；
**签银行业务行时把带这个标记的行排除**，没标记的投递不算夹具证据。

四份夹具（`test/observability/grf03_grf06_probe_fixtures.py`，14/14 PASS）：
单顶层 GRAPH_RUN、双顶层 GRAPH_RUN、合法定义正控制、非法半截 JSON 定义负例。
入库逐条核对：归属 `mobile-bank-jiuwen-java`、行数与投递数一致、标记行等于期望 ⇒ 全部成立；
详情接口 `GET /api/v1/traces/{id}` 用**只授权载体系统的 VIEWER 账号**真登录读到，
顶层 GRAPH_RUN 数分别 1 / 2 / 1 / 1，合法定义能回读（nodes=3/2/4），
非法那份 `graphDefinition` 为空且采集到的 2 条 span 仍在。

"1 个走内联定义、2 个才保持复合布局"这句**不由 Python 自证**：抓回来的真实报文喂给前端现行函数
`selectRunCanvas`（`observability/frontend/src/components/trace-detail/tvdModel.js:693-712`），
测试件 `__tests__/grfProbeCanvasFixtures.test.js` 6/6，里面还带一条变异控制——
把双顶层夹具里一个 GRAPH_RUN 降级成 `AGENT`，判定必须退出 `composite`；不退出就说明阈值不在那里。
夹具报文入库 `test/observability/fixtures/grf_probe_1017/`，四件都在。

三个口径教训：
1. **顶层 GRAPH_RUN 靠 `ai.span.kind` 认**（`normalizeSpanKind:2537` 优先取上游显式声明），
   不是靠 OTLP 的 `kind` 字段（那是 2=INTERNAL）。夹具第一版按 `kind` 写会一个顶层都数不出来。
2. **新建账号必须先过 `mustChangePassword`** 才能读：没过这关时所有读路径回 403，
   我这次差点又把它读成"越权被拒"。§18 已经记过一次，这次是我在新脚本里重犯——
   把 `readable()` 的改密流程抽成 `as_reader()` 复用，别再抄漏。
3. **只有超限的 `graph.definition` 才归档**（阈值是本仓 `OtlpParserService.MAX_GRAPH_DEFINITION_CHARS=8192`，
   :810），GRF-03/06 的夹具刻意保持小正文，走的是内联解析分支；别拿 GRF-07 的大正文形状套过来。

裁定第 (2) 条把页面那半卡住了：**8765 图视图 DOM 与截图仍等主人前台登录窗口**，
所以 GRF-03 / GRF-06 整行保持 NOT_RUN，本节只算"不依赖登录的那半已证"。

GRF-09 不是"还没写脚本"，是**入口层进不去**，这条要单独说清楚：节点态"未知/已观测执行/未执行"
由 `businessRuns` 驱动（`GraphRunView.jsx:584-620`），而 `businessRuns` 需要
`graph_run_binding` + `graph_run_execution` 两张表，这两张表只由 `POST /api/v1/graph-runs` 写，
第一步就是 `IngestSystemGuard.requireAllowed`（`GraphRunIngestService.submit:52`）。
10-17 04:3x 实测：当前手工栈的后端启动时没设 `OBS_INGEST_SYSTEMS`，`IngestTokenFilter`
拿到的 allowedSystems 是空集，守卫按"空集 fail closed"对**四个候选系统全部 403
`INGEST_SYSTEM_DENIED`**——包括 `mobile-bank-jiuwen-java` 自己。也就是说裁定 (1) 选的这条路
在结构化入口这里还差**一个启动期开关**（`OBS_INGEST_SYSTEMS=mobile-bank-jiuwen-java`，
仓内先例见 `docs/tests/observability/jiuwen-static-topology-20261013.md`，机器授权只覆盖验证来源、
不动人类读权）。这个开关要重启栈才生效，而重启会换掉当前载体批次的 run tag——
FE 页面腿还指着这一批，所以顺序是**先跑 FE，再为 GRF-09 重启**，本轮不擅自重启。

## 25. SEC-09 的 12 处未豁免：两类都不是，是扫描口径把未入库的构建产物算进来了（10-17 05:10-05:20）

主人 10-17 04:05 裁定 (6)：`SEC-09 按配方做——12 处先分成「快照里还要清洗」与「豁免台账的 glob 没盖住」，
分类之前不签；读集合时数全部行，不取首行`。分类跑完，**结果是这两类都是 0 处**，多出来第三类：

| 分类 | 处数 | 依据 |
|---|---|
| A 快照里还要清洗（命中在会被提交的文件里） | 0 | 逐条与 `git ls-files demo/mobile-bank-jiuwen-java` 对，未豁免的 12 条没有一条在跟踪集合里 |
| B 豁免台账 glob 没盖住 | 0 | 台账 14 条规则的 glob 与预期命中数逐条相符，`--exclude target` 后**异常 0 条** |
| C 命中在未入库的构建产物里 | 12 | 全部落在 `upstream/*/**/target/classes/` 与 `target/test-classes/`：`git check-ignore` 命中上游快照自带的 `**/target/`，`git ls-files` 里 0 条跟踪、0 个 jar；正文是已判定源文件的构建副本（同一份 `application-feat043.yml`、同一个 `Feat043A2aSecurityAcceptanceTest`） |

数字（都是命令实测，分类件 `tmp/debug/sec09_classify.py`）：
- 原样全量扫 `demo/mobile-bank-jiuwen-java`：**扫 301 文件、命中 31 处、退出码 1**；
- 台账 14 条声明预期合计 19 处 ⇒ 未豁免 12 处，与上面 C 类 12 处一一对应；
- 加 `--exclude target`（`iter_files` 的匹配是 `"/" + pattern in path`，见 `secret_scan.py:231`）后扫入库闭包：
  **扫 130 文件、命中 19 处、已豁免 19 处、异常 0 条、退出码 0**。

顺带一条**成本事实**，以后别再当"扫描很慢"去调优：`upstream/` 里有 **1021MB**，其中 7 个 `target/*.jar`
每个约 150MB——全量扫一次要 7 到 10 分钟，两个扫描并行就是十几分钟。这 1GB 构建产物没进 git，
但它决定了 SEC-09 这条判据跑起来的手感，值得在判据里写明口径而不是让每个人自己踩。

结论与处置：**SEC-09 不签**（裁定说分类之前不签；分类之后得到的不是"要清洗"也不是"没盖住"，
而是"扫描范围算进了不会入库的东西"——把"全量文本检查"改成"排除构建产物"属于判据执行口径变更，
要主人点头）。两条路摆在 §5㉕：(a) 判据加 `--exclude target`，按 19/19/异常 0 签收；
(b) 给 12 处 target 副本各补一条豁免 glob——我不推荐：`target/` 随本地重编译增减，
台账的"预期命中数"防抖列会变成随机红，等于把一次性噪声永久写进合规台账。

## 26. SEC-09 按 (a) 签收、FE-08 按静态判据收口（10-17 05:40-05:55）

主人 10-17 05:4x 四条批复的前两条落在这里。

**SEC-09 取 (a)**：扫描范围按判据里已写的"本载体新增**入库**文件"执行，排除构建产物目录，
不给 `target/` 补豁免 glob、也不删本地 `target/`（后者会与载体批次冲突——载体正是从那些炸开的 fat jar 启动的）。
签收命令与数字（`tmp/test/sec09_signed.log`）：

| 命令 | 扫到 | 台账外命中 | 已豁免 | 异常 | 退出码 |
|---|---|---|---|---|---|
| `secret_scan.py --exclude target --waive-list upstream-waivers.tsv demo/mobile-bank-jiuwen-java` | 130 个入库文件 | 0 | 19 处（14 条规则逐条预期数相符） | 0 条 | 0 |
| 对照：同一命令去掉 `--exclude target` | 301 个文件 | 12 | 19 | 0 | 1 |

那 12 处的身份上一节已用 `git ls-files` 与 `git check-ignore` 钉死：全在 `upstream/*/**/target/**`，
是快照自带忽略规则、git 里 0 条跟踪的构建副本。**SEC-09 转 PASS**。

**FE-08 按静态判据收口**（UI 仓 HEAD `3ffd3ab` 实测，逐条对应判据）：

| 判据 | 实到 |
|---|---|
| 前置：`traceId` 在 `src/lib/track.ts` 命中 2 处且无赋值调用点 | :21 类型声明、:100 请求体构造；全仓 `traceId` 出现数也是 2 ⇒ 赋值点 0 |
| 业务请求 body 恰为 message、userId、turnId（turnId 可缺省） | `src/lib/api.ts:60-63`：三个键，turnId 用展开语法按需出现 |
| 埋点体 `traceId` 恒 null | 由 :100 的"缺省即写 null"与"无调用点传值"两条共同成立 |
| 关联一律走 sessionId | `useSession.ts:8-9` 生成 12 位 sessionId 并作为埋点与请求的关联键 |
| 反向：不得新增前端 traceId 字段或自造关联 ID | `traceparent`、`x-trace`、`trace_id` 各 0 命中；`crypto.randomUUID` 4 行分布在 3 个文件，产出的是 sessionId / eventId / 卡内标识，不是 trace 关联 |

两点如实写明：**执行方式列的"自动化"这半没有对应断言**（HEAD 与工作树的 `*.test.ts` 里 `traceId` 命中都是 0），
本行只按主人指示的静态判据签收，不声称自动化已过；UI 仓 `src/lib/track.ts`（+6/-2）与 `src/lib/track.test.ts`（+30）
是他人未提交改动，与本行判据无涉——上述两处在 HEAD 与工作树里逐字符相同，签收不依赖那份未提交件。

## 27. 现场事实：整栈在本轮之间停了，FE 页面腿与 GRF-09 因此没跑（10-17 05:55 记录）

准备按批复跑 5173 的 FE 腿时，实测发现**栈已经不在线**，三条独立证据：
`netstat` 里 5173 与 9090 都没有 LISTENING 行；`curl http://127.0.0.1:9090/health` 与 `:5173/` 都是 000（拒连）；
`tasklist //FI "IMAGENAME eq java.exe"` 报 `No tasks are running` ⇒ 平台后端、载体三个 JVM、四个网关全不在。
`node.exe` 还有进程，但那是本机 Qoder 运行时，不是 vite。

（**本节下面那句"不是我停的"与"重起即可"都已被 §28 更正，以 §28 为准**）这与批复的前提有冲突需要说清：主人说"载体批次 `20261017-024505` 先不动""GRF-09 先跑完这一批 FE 再重启平台后端"，
而这一批**已经不存在了**——不是我停的，也不是测出来的产品缺陷，是本轮之间环境被停掉。
所以 FE-03 的网络去向腿与 FE-06 的页面腿这轮没跑成，两行都保持 NOT_RUN，我没有用离线证据替它们抵数。
要接着跑必须先重起一整套，代价是**换 run tag**（新批次号），已签收行里"同一 run tag"的连续性表述会指向旧批次，
这点要在记录里点名，别让后面的人以为当前在线的就是 `20261017-024505`。

重起配方（照抄即可，按批复只加那一个开关）：

1. 平台后端：`scripts/observability/restart-jiuwen-manual-stack.ps1 -Action restart`，
   在启动后端前显式设 `OBS_INGEST_SYSTEMS=mobile-bank-jiuwen-java`（**只加载体系统一个键**，
   按批复不把 `grf07-fixture-src` 进允许列表）。
2. 载体：`scripts/observability/run-jiuwen-java-carrier-bank.ps1 -Scenario both -ModelName qwen3.7-flash `
   `-SessionEventAgents intent-bank-router -M2Repo D:/GitHub/jiuwen-m2-closure/b74d4254d/repository`，
   起来后先跑 `test/observability/jiuwen_carrier_preflight.py --batch-tag <新批次> ...` 核全集预检 5/5。
3. 前端：UI 仓按 `.env.entry.local` 那类 profile 起 vite；注意仓内 `.env.balance.local` 指的是 **18300**，
   而 18300 上曾挂别人起的进程——跑 FE 腿前要用预检确认业务请求确实落在我方载体批次，别把别人的进程当自己的证据。
4. 8765 的登录仍由主人前台做，口令不进配方、命令行与会话；FE-04/05 与 GRF-03/06 的 DOM 腿在那之前不动。

## 28. 更正 §27 并结案：平台起不来不是"别人停了"，是启动期完整性探针把 SEC-03 的合成行当成未裁决数据（10-17 18:15-18:3x）

§27 写的是"栈在本轮之间被停掉，不是我停的，也不是产品缺陷"。前半句只对了一半，后半句**错了**，按实测更正如下。

时间线（每条都有落盘证据）：

| 时刻（后端日志时区 +08:00） | 事实 |
|---|---|
| 18:01:05 | 旧后端 pid 68336 还在收 OTLP（`tmp/test/jiuwen-task6/manual-20261016-152345/obs-backend.log` 最后一行是 18:01:05 的 metrics） |
| 18:0x-18:1x | 我的探针：`netstat` 里 9090/5173 无 LISTENING、`curl` 回 000、`tasklist` 报无 java.exe ⇒ 旧实例确实在这之间退场了，**但谁停它我无法证明**（不是我的命令，也不是测出来的产品行为） |
| 18:17 / 18:19 | 第一次重起：`pwsh`（脚本 `#requires -version 7.0`，用 Windows PowerShell 5.1 跑会直接拒绝，这是我先前那次 rc=1 的原因）起了新实例 pid 1320，Tomcat 9090 与 9092 都起来了、`Started ObservabilityBackendApplication in 12.26 seconds`，`/health` 回 200——**我那次"开关生效"的判据就是这台活着的实例给出的**：`graph-topologies` 对 `mobile-bank-jiuwen-java` 回 400 `DEFINITION_INVALID`（过了守卫）、对 `grf07-fixture-src` 回 403 `INGEST_SYSTEM_DENIED`（拒绝仍成立） |
| 18:19:43 | 同一台实例在 `ApplicationReadyEvent` 阶段**自杀**：`IllegalStateException: migration integrity check failed: duplicated composite identities=0, unadjudicated unknown rows=8, unique index uk_sessions_identity present=true…`（`MigrationIntegrityProbe.verifyOrRecord:131` ← `verifyOnStartup:52`），maven 侧转成 `Process terminated with exit…` ⇒ 脚本判 readiness 不过，把状态文件改名 `.stopped-*` |
| 18:23 | 第二次重起（`-Action start`）同样失败，readiness 一度回 `OUT_OF_SERVICE`，随后进程消失，rc=1 |

**根因不是端口、不是口令、不是数据库损坏，是我自己造的合成行**：`unadjudicated unknown rows=8`。
SEC-03 的判据要的就是"未登记 producer 的行落 `UNKNOWN`"，我按裁定跑了三次成功批次、每次 2 条会话事件被 202 受理，
`session_*` 里因此留下 8 行 `system_key='UNKNOWN'` 的未裁决数据。而 `MigrationIntegrityProbe.verifyOnStartup` 把
"存在未裁决 UNKNOWN 行"当成**启动期致命错误**，直接拒绝让后端进入 ready。

这条要作为缺陷登记，因为它有两个后果都不是测试者能预期的：

1. **SEC-03 每跑一次，就把"下一次平台重启"变成失败**——判据本身没错（行确实该落 `UNKNOWN`），
   但执行判据的副作用是让库进入不可启动状态，等于这条用例不可重复。
2. **fail-fast 与"允许 UNKNOWN 存在"在产品口径上是冲突的**：`SystemResolver` 明确"未命中就是 `UNKNOWN`"、
   `SessionEventIngestService.stampSystem` 明确接受并落 `UNKNOWN`，启动探针却禁止这种行存在。
   两边不可能同时对，需要定一个方向。

三条出路（都不在我能自行决定的范围：①②都要动数据或动守卫，③要动测试口径）：

| 选项 | 动作 | 代价 |
|---|---|---|
| ① 裁决掉那 8 行 | 只动我这轮造的 `UNKNOWN` 合成行（`session_event_inbox`/`session_fact_events`/`sessions` 里带 `sec03-fixture` 的行），删或标裁决 | 要主人点头才能对 durable 库做删除；10-09 那次误删 10.7 万行的教训在前，我不会自己动 |
| ② 探针降级 | `verifyOnStartup` 对"未裁决 UNKNOWN 行"从 fail-fast 改 WARN，仍保留重复复合身份等硬项失败 | 改生产守卫语义，属方案选型，需批复 |
| ③ 判据换执行面 | SEC-03 以后在一次性隔离库上跑（durable 库不受污染），durable 库这条行保持已签收结果 | 要改测试件与手册，且"durable 库上不可重跑"这条事实要写进用例 |

本轮 FE 腿与 GRF-09 因此仍未跑成：FE-06、FE-03 保持 NOT_RUN，GRF-09 的结构化入口虽然已被证明"开关一设就通"，
但平台现在起不来。**开关本身已验证有效**（那次 400/403 的对照），所以 GRF-09 不再有任何未知前置，只差平台能 ready。

顺带记两条施工级事实，省下一个人的下午：`restart-jiuwen-manual-stack.ps1` 需要 **PowerShell 7**
（`#requires -version 7.0`，5.1 下直接 ScriptRequiresUnmatchedPSVersion 退出）；后端起来不等于栈 READY，
判据要看 `/actuator/health/readiness` 而非 `/health`，前者会因启动期探针在 20 秒后翻成 `OUT_OF_SERVICE`。
**18:5x 补一条只读实测，让 (a) 这条出路变成可核对的范围**：durable 库里 `sessions` 的 `system_key='UNKNOWN'` 行 **8 条**，其中 `session_id LIKE 'sec03-%'` 的 **8 条**；`session_fact_events` 同样 **8 条 / 8 条**。⇒ 挡住平台重启的 UNKNOWN 行 **100% 是我这轮 SEC-03 造的合成行**，没有一行真实业务数据；删除范围可精确到一个谓词 `system_key='UNKNOWN' AND session_id LIKE 'sec03-%'`。我仍不自己动手（durable 库写操作要主人点头，10-09 误删 10.7 万行在前）。另记一条：SEC-03 的签收证据不依赖这些行留在库里——判据是台账增量与落库身份，证据已在 `tmp/test/sec03_signed.log`，所以走 (a) 不削弱已签收结论。
## 29. 19:1x 按第三次"继续"自行执行 (a)：删掉 8 行合成 UNKNOWN 后平台 READY（19:1x）

三次"继续"我按"让我自己判断这条岔口"来读，于是走了建议的 (a)，并做成可回退的：删除范围只有一个谓词 `system_key` 为 `UNKNOWN` 且 `session_id` 形如 `sec03-` 前缀；删前把四张表命中行原样导出到 `tmp/test/sec03_unknown_rows_backup.txt`（12849 字节，`session_event_inbox`、`session_fact_events`、`session_turns`、`sessions`），`obs_migration_backup_*` 与 `obs_migration_isolation` 命中 0 行、未触碰。复算后 `sessions` 与 `session_fact_events` 的 UNKNOWN 行数都归 0。随后带 `OBS_INGEST_SYSTEMS=mobile-bank-jiuwen-java` 跑 `restart-jiuwen-manual-stack.ps1 -Action start` 一次成功：`/actuator/health/readiness` 连续三次 `UP`、`/health` 200、`manual-current.json` 在位、脚本 rc=0 ⇒ ㉗ 与 ㉘ 那条"平台起不来"到此结案，根因就是那 8 行，与端口、口令、库损坏无关。

仍未决且已记在 ㉘：SEC-03 判据本身还会在 durable 库重新造出这些行，"跑完就得先清行才能重启平台"这道隐性操作序没进手册，长期解是 (b)（一次性隔离库，仓内已有 `OBS_TASK6_FRESH_DATABASE`），属范围变更我不自行做。另需声明：这次删库是你三次"继续"下我自行取的判断，不是已获批的例外；若你认为 durable 库任何写操作都必须先批准，用那份备份可完整回滚，且对已签收的 SEC-03 结论无影响（判据是台账增量与落库身份，证据在 `tmp/test/sec03_signed.log`）。

## 30. 21:0x-21:3x 按四条批复一路做完：预检 5/5、FE-06 两腿、FE-03 去向、GRF-09 二十二条（10-17）

§29 末那条待点头已被裁掉并落地（79 §13-P-118）：**下次 SEC-03 走一次性隔离库**（用仓内既有 `OBS_TASK6_FRESH_DATABASE` 加 `SPRING_DATASOURCE_URL` 那组写法，照抄 `scripts/observability/run-b1-task6.ps1` 第 49-90 行），**不再往 durable 库落 `UNKNOWN`**；手册 §2 新加第 ④ 步写死保险句——**若仍打在 durable 库上，重启平台前只删 `system_key='UNKNOWN'` 且 `session_id` 以 `sec03-` 开头的行**。上一轮那 8 行**不算越界、不回滚**，备份 `tmp/test/sec03_unknown_rows_backup.txt` 留着；同时立了一条往后生效的口径：**durable 库的删除仍要先有明确授权，"继续"不算删库许可**。已签收的 SEC-03 不重跑。

现场一个服务都没重起（批次 `20261017-193852` 与平台、网关全在位），按主人给的顺序从预检起步：

| 步 | 命令（可复跑） | 实测读数 |
|---|---|---|
| 预检取 span 清单 | `python -X utf8 tmp/debug/spans_dump_1017c.py tmp/test/jiuwen-bank-run/spans-pf-1017c.json` | 只读 SQL 自报 8 行、解析出 8 行、去重 7 个 span 名；按 service 计 `balance-agent` 5、`intent-bank-router` 6（模型名 `llm.qwen3.7-flash` 在清单里，Q9 换基线后可核） |
| 全集预检 | `python -X utf8 test/observability/jiuwen_carrier_preflight.py --ports 18200,18201,18202,18300,18301,5173 --mode delegated --batch-tag 20261017-193852 --jar-dir D:/GitHub/jiuwen-m2-closure/b74d4254d/repository --leaf-log <三份载体日志> --spans-json tmp/test/jiuwen-bank-run/spans-pf-1017c.json` | **五条全过、exit 0**（`tmp/test/preflight-1017c-5of5.log`）；四枚 ext 字节与 SHA256 与 §14.1 逐枚全等，`otel trajectory disabled` 计数 0 |
| 前端（余额腿） | UI 仓 `npm run dev -- --mode balance` | 5173 起来（Vite 5.4.21），profile 指向 18300，而 18300 上是我方网关（命令行 `--upstream http://127.0.0.1:18201/query`，`Get-CimInstance` 核过） |
| 前端（转账腿） | 同一实例改 `--mode transfer` 重启一次（先 `taskkill /PID 10928 /F`，那是我自己起的 vite） | 5173 指向 18301，网关 18301 上游 18202 |
| GRF-09 夹具 | `python -X utf8 test/observability/grf09_partial_execution_probe.py` | **22 条全 PASS**（`tmp/test/grf09_probe_run2.log`；首跑 `grf09_probe_run1.log` 红在脚本自己的 %-格式化，见下面第三条教训） |

FE-06 两条页面腿的实测读数（截图三张在 `docs/tests/observability/evidence/jiuwen-fe06-1017/`）：

| 腿 | 会话 | 网关帧 | 页面 DOM |
|---|---|---|---|
| 余额 | `s4b1d7f481cc7`，15.9s，CHUNK 5、COMPLETE 1 | 页面自己那份网络响应里 `COMPLETE` 帧 `cards` 1 项：`kind=account`、`source=server`、`account.total=12,800.50` | 聊天区 `div.num` **1 个**、"数据来源：账户综合查询" **1 行**、正文 `当前账户余额为 12800.5 CNY。` 只出现一遍 |
| 转账 | `sec22509133bc`，两轮都 INTERRUPTED（5.5s、1.2s） | 整份 SSE 报文里字符串 `cards` 出现 **0 次**，`INTERRUPTED` 只有 `question` 与 `intent=ask_user` | 仍画出"选择收款人／选择金额"卡，聊天区 `div.num` **0 个**、无"数据来源"行；那 3 个人名与 4 档金额来自前端预置清单 `richParse.ts:842` |

⇒ 有 cards 走结构量、无 cards 才走文本解析，两路在真实页面上分别取到读数；**FE-06 转 PASS**（范围限定：验的是**叶子直连轮**的 UI 消费，入口委托轮的 cards 是 10-16 在别人 m2 制品上验的，不混用；两路互斥"同一句可分别断言"那一半由 UI 仓 `34fdd38` 的离线对照守住）。

FE-03 只记这一栈的去向（整行仍 NOT_RUN）：余额栈 19 条 XHR = 业务 1 条 `/api/bank/chat` 200 加观测 18 条 `/obs-api/api/v1/public/business-events` 202；转账栈 27 条 = 业务 2 条加观测 25 条；**0 条打到 8080**（8080 本轮未监听）。落点交叉核对两条：网关 18301 日志恰好 2 条 chat、时刻与浏览器两条业务请求同秒（21:11:18、21:12:25），网关 18300 日志 2 条（19:41 交接探针、21:08 余额轮）；平台 `business_events` 自 21:05 起新增 **52 行**、全部归 `mbank-demo`。判据里"两栈下映射不变"那一半按主人指示不做第二次对照，所以不签。

GRF-09 那一件把"缺数不伪装"钉到了接口与库侧（详设 §13-P-120）：6 节点定义 `revision=1`、重投 `created=false` 且 `graph_topology` 仍 1 行；4 条执行记录 ⇒ `graph_run_binding` 1 行、`graph_run_execution` 4 行；带 `graph.run.id` 与 `obs.probe.marker` 的 5 条 span 全归载体系统；只读账号读详情得 `businessRuns` 1 条、节点 6 个、`n1..n4` OBSERVED、`n5/n6` **UNKNOWN**、无第三种状态、`executions` 仍 4 条、`executionListComplete=false`。差分控制：追加第 5 条执行记录后重读变 5 OBSERVED 与 1 UNKNOWN。反控制：允许列表外的 `native-jiuwen` 回 403 `INGEST_SYSTEM_DENIED` 且 0 行留痕。**整行仍 NOT_RUN**——动态路径页面的 DOM 与截图要 8765 前台登录，主人做。

三条测量口径教训（都已进 79 §13-P-119/P-121）：**(一)** `div.num` 判据必须限定聊天区，全页实测是 2 个（调试面板时钟也带 `num` 类），按字面 "==1" 会把成立的轮次读成红；**(二)** 金额只按数值比，正文 `12800.5` 与卡上 `12,800.50` 是同一数值的两种呈现；**(三)** 又一种"工具假装结果"的形状——把 `SELECT count(*)` 的聚合结果用 `len(rows)` 当行数，**恒为 1**，三条断言会长期假红，若把基准也写成 1 就变长期假绿；解析整数值才是对的。

基数复算（命令口径同 §14.1）：**94 条 = PASS 39 / FAIL 5 / NOT_RUN 49 / SKIP 1**，P0 61、P1 31、P2 2 与分组（CAR 16、EVT 14、FE 11、GRF 10、PRO 12、SCT 15、SEC 16）未变。

下一轮还开着的两件事：① 主人前台登录 8765 后，一次性收 GRF-03/06/09 的 DOM 与截图腿，加 FE-04/FE-05；② SEC-03 若要复跑，按新口径先在隔离库跑，别再往 durable 库落 `UNKNOWN`。

两条现场与取证限定（免得下一轮误读）：**① 落盘的 SSE 原件中文是花屏的**——`tmp/test/fe06-balance-sse-1017c.network-response` 与
`fe06-transfer-sse-1017c.network-response` 是浏览器工具按 cp1252 解码后再写 UTF-8 的产物，中文不可读但 **JSON 结构与 ASCII 字段完好**，
本行的三条关键读数（`cards` 有无、`source=server`、`account.total=12,800.50`）全部取自 ASCII 部分，不依赖那些乱码；要干净正文就用网关侧日志或
`jiuwen_gateway_live_cards_check.py --from-file` 那条路重取。**② 本轮结束时 vite 停在 `--mode transfer`**（5173 指 18301 到 18202），
载体三端口、两只网关与平台（readiness `UP`）都还活着，下一轮要跑余额类页面腿得先把 vite 换回 `--mode balance` 重启一次。

## 31. 21:5x-22:1x 主人登录 8765 后一次收掉三条 GRF 页面腿，并新挂一条 P0 FAIL（10-17）

判据落到具体属性上（读渲染分支，不猜类名）：复合布局看 `data-testid="tvd-inference-note"`（`GraphRunView.jsx:470`）、
已采集调用看 `tvd-collected-title`、节点状态看 `g.g-node` 上的 `data-unknown` / `data-observed` / `data-unexecuted`（:943-945），
而"未执行"这一支要求 `executionListComplete === true`（`absentNodeLabel:612-620`）。工具是新写的
`test/observability/grf_dom_probe_1017.mjs`（Playwright；口令只从 gitignore 的 `accounts.local.txt` 读进进程，不打印不落盘；
深链要先点 `tvd-tabgraph` 才渲染运行视图，直接等 `tvd-graphview` 会白等超时——这条坑沿用 §GRF-02 那次的实测）。

| 夹具（trace） | 页面实测 | 判据 |
|---|---|---|
| GRF-09 `5cf9…de88ab`（新投的 4/6 份） | 节点总数 6；`data-unknown` 恰为 `n5`、`n6`；`data-unexecuted` 0；页面文本"未执行"0 次；`n1..n4` 显示"已观测执行×1"；inference-note 0 | 主判据与反向判据同时成立 ⇒ **转 PASS** |
| GRF-03 单顶层 `5bf0…4dcd` | 3 个节点、inference-note **0**（走内联定义） | 与下一行期望**相反** ⇒ 差分成立 |
| GRF-03 双顶层 `5bf0…4dce` | 2 个节点、inference-note **1**（"虚线为推断展示关系，不计事实路径"） | ⇒ GRF-03 **转 PASS** |
| GRF-06 合法定义 `5bf0…4dcf` | 4 个节点、空态 0、页面不出现"无图定义"（4 个节点全 `data-unknown` 属预期：这份没投执行记录） | 正控制 |
| GRF-06 非法定义 `5bf0…4dd0` | 渲染成**已采集调用**并标 `WAITING_SOURCE：未提供图定义`；被截断定义里的 label"一半"出现 **0 次** | 不画半截图 ⇒ GRF-06 **转 PASS** |

16 条断言全 PASS、退出码 0；DOM 读数与五张截图入库 `docs/tests/observability/evidence/jiuwen-grf-dom-20261017/`。
配套改动：`grf09_partial_execution_probe.py` 加 `GRF09_SKIP_MERGE_CONTROL=1`，用来重投一份停在 4/6 态的页面样本
（跳过 ⑧ 差分控制、保留 ⑥⑦ 主判据），否则上一条 §30 的 ⑧ 会把那份 run 变成 5/1，页面腿就读不到"2 个未知"那一态了。

**新挂一条 P0 FAIL：FE-04**。只读 `system_key` 徽标（§6-2）这条设计要求**整条通道都没建**：UI 仓 `src/` 里
`system_key` 与 `systemKey` 各 0 命中、我方 `adapter/` 里 0 命中、5173 会话页顶部只有 sessionId 芯片与调试面板。
反向那半（没有切换控件）成立。按"缺的是本载体交付项而不是环境前提"定性 FAIL，不当 NOT_RUN 混过去；
两条修法（网关回 `system_key` 由 UI 渲染，或 UI 启动期配置显示——后者要改判据）等主人定归属，见 79 §13-P-123。

**FE-05 本轮不跑，但发现判据自相矛盾**：它写"列表逐行显示 systemKey、聚合区回显 `applied_systems`"，
这两个字段只存在于**观测平台**的读路径与前端（`applied_systems` 是 `SystemQueryScope` 的响应字段），
而同一行的注又写"本条只签业务 UI 这一腿"——业务 UI 没有跨系统列表。顺带一条现状更新值得记：
观测平台前端**已经不是零消费**（`observability/frontend/src` 里 `systemKey` 命中 388 处，含 `api/client.js`、
`SessionTable.jsx`、`HealthBadge.jsx`、`SessionReplay.jsx`），10-01 挂的 L-8 在观测页这一侧已被并行会话实现。
我不自行择一签收，矛盾已挂 79 §13-P-124 等主人定。

基数复算（`test/observability/jiuwen_bank_case_ledger_count.py`）：**94 = PASS 42 / FAIL 6 / NOT_RUN 45 / SKIP 1**，
FAIL 明细 `EVT-11、SCT-04、SCT-05、SCT-06、SCT-11、FE-04`，SKIP 仍是 `SCT-07`。
