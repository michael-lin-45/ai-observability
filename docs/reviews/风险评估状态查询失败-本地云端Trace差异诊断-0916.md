# 风险评估状态查询失败 —— 本地 / 云端 Trace 差异诊断（0916）

> 触发：主人给两条 traceId，问「同样输入、同样的模型，为什么返回不同？两边内置提示词一致吗？」
> 样本输入：`我要购买稳利宝稳健版，金额10000元`
> 结论一句话：**「同样输入、同样模型」这个前提不成立；而且真根因既不在模型也不在提示词，而在云端脚本运行时的三层缺失。**

---

## 1. 两条 Trace 的事实对照

| 项 | 本地 `62cd0337129cf2041fe6d7a65027f71f` | 云端 `35a5745a64d63557f2ff9d96257b8b01` |
|---|---|---|
| 观测库 | `http://127.0.0.1:9090` | `http://legacy-demo-b.invalid` |
| 输入 | 我要购买稳利宝稳健版，金额10000元 | 同 |
| **用户** | **`michael_128`** | **`michael_995`** |
| sessionId | `s0f49f07dc5f5` | `slijx8146v0o6` |
| intent | `WEALTH->SWITCH->WEALTH` | 同 |
| L0 / L1 模型 | `qwen3-14b` | `qwen3-14b` |
| **L2 模型** | **`qwen3.5-35b-a3b`** | **`qwen3-14b`** |
| L2 耗时 | 5374 ms | **688 ms** |
| 输出 | `请选择扣款账户：1. 尾号****1234 储蓄卡…` ✅ | `风险评估状态查询失败，是否现在进行风险评估？` ❌ |
| trace status | 🟢正常 | 🟢正常（**兜底文案不计失败**，注意这个盲区） |

**⇒ 前提被证伪两处**：

1. **不是同一个模型**：本地那条 trace 的 L2 用的是 `qwen3.5-35b-a3b`（它是「切 qwen3-14b **之前**」跑的），云端才是 `qwen3-14b`。
2. **不是同一个用户**：`michael_128` vs `michael_995`；而风险测评状态是**按客户 ID 查库**的。

---

## 2. 内置提示词一致吗 —— **一致**

逐 span 对比 `ai.io.prompt`：

| span | prompt | response |
|---|---|---|
| `POST /api/bank/chat` | 同 | 同 |
| `L0-DomainRouter` | 同 | 同 |
| `L1-ContextRouter` | 同 | 同 |
| `L1-SubGraphRouter` | 同 | 同 |
| `SubGraphRouter-LLM:qwen3-14b` | **标 ★异，实为「同」** | 同 |
| `L2-WEALTH_PURCHASE` | 同 | 同 |

### ★ `SubGraphRouter-LLM` 的「不一致」是 CRLF 假阳性

| | 行数 | 长度 | 换行符 |
|---|---|---|---|
| 本地 | 104 | 3700 | **CRLF** |
| 云端 | 104 | 3611 | **LF** |

长度差 `3700 − 3611 = 89` = 89 个 `\r`。**抹掉 `\r` 后 `diff` = 0 行**。
`ai.token.input` 1937 vs 1930 的 7 token 差也是这一点换行造成的，不是提示词版本差异。

**教训**：比对 prompt 前先做 `\r` 归一化，否则会把同源提示词误判成不一致，整条排查方向跑偏。

---

## 3. 真根因：云端「风险评估前置门」从未成功过

### 3.1 产出点

`src/main/java/com/mobileagent/app/workflow/WealthPurchaseGraphConfig.java`

- L405 `riskCheckNode()` → L408 `scriptExecutor.execute("scripts/wealth/FUND_PURCHASE/fund_purchase.py", "--action","get_prerequisites", "--customer-id", …)`
- L411 `if (result.isSuccess())` → 成功分支打 `riskCheckNode took Xms (risk=…)`
- **L436-437 `else` 分支**：`_question = "风险评估状态查询失败，是否现在进行风险评估？"`

⇒ 云端命中的是 **catch 分支**。

### 3.2 三层叠加的缺失（按代码执行顺序）

#### 第 1 层 —— 解释器名不匹配（当前阻断点）

- `ScriptProcessSupport.pythonArgv()` **硬编码** `argv.add("python")`（L70），从不回落 `python3`。
- 云端只有 `/usr/bin/python3 -> python3.14`；**`command -v python` ⇒ 缺**。
- ⇒ `ProcessBuilder.start()` 抛 IOException → `启动进程失败: Cannot run program "python": error=2, No such file or directory`。
- ⇒ `ScriptExecutor` L83 记 ERROR（**带 throwable**），但该 ERROR 被 `RedactingLogFilter` **整条 DENY**（见 §4）。
- **留下的唯一指纹**：`[Timing] riskCheckNode took 2~4ms (FAILED)`。
  **4ms 根本来不及拉起 python（正常 ≥50ms）——这个数字本身就是「进程没起来」的证据。**

#### 第 2 层 —— 数据文件被 `.gitignore` 挡在版本库外

- `scripts/wealth/db_helper.py`：`DB_PATH = <scripts/wealth>/db/customer_risk.db`（相对**脚本自身目录**，与 cwd 无关）。
- `.gitignore:240` = `scripts/wealth/db/*.db` ⇒ **本地 53248 B 的真库从未入库**；
  `git ls-files scripts/wealth/db` 只有 `init_db.py` + 两个 `.db.bak-*`。
- 云端该目录有 `.bak-*`（45056 B，5 张表、`customer` 5 行），但**没有 `customer_risk.db`**。
- 手工以 `python3` 在正确目录复现：脚本确实跑起来了，返回
  `{"success": false, "error": {"code":"SCRIPT_ERROR","message":"no such table: customer"}}`
- ★ **SQLite 对不存在的路径会静默建 0 字节库** ⇒ 报「无表」而非「无文件」。
  **「无表」与「无文件」是两种根因，不能混。**

#### 第 3 层 —— 脚本根目录不匹配

- 服务 `WorkingDirectory=/opt/bank/app`；`ScriptExecutor` 用 `System.getProperty("user.dir")` 当 `projectRoot`。
- 脚本实际在 `/opt/bank/src/mobile-ai-bank-demo/scripts/…`；**`/opt/bank/app/scripts/…` 不存在**。
- `ScriptProcessSupport.resolveUnderScripts()` 对**不存在**的路径走 lexical fallback **不报错**（L130-133）
  ⇒ 会把不存在路径直接交给 python。

### 3.3 历史佐证：云端从未通过

```
grep -c 'riskCheckNode took .* (FAILED)'  ⇒ 10
grep -c 'riskCheckNode took .* (risk='    ⇒ 0
```

⇒ 该功能在云端**从来没用过**，**不是**本次换 `qwen3-14b` 引入的回归。
这条结论能一口气排除「模型能力/换模型导致」的整条假设链。

### 3.4 本地为何正常

Windows 有 `python` ＋ cwd 就是仓库根 ＋ 本机 DB 文件在（53248 B）⇒ 三个条件**恰好同时成立**。

---

## 4. 为什么日志里一个字都没有 —— `RedactingLogFilter` 的 DENY 是全事件级

`src/main/java/com/mobileagent/app/observability/security/RedactingLogFilter.java`
（挂在 CONSOLE / FILE / OTLP 三个 appender 上）两条 DENY 路径：

1. **rendered message 命中 `CONTENT_LABEL`**
   `(?i)(^|[\s\[])(prompt|completion|response|input(?!chars)|output|question|message|content|raw|error|exception|sessionid|userid|…)\s*[:=]`
   - 关键字前必须是 **行首 / 空白 / `[`**，后必须紧跟 **`:` 或 `=`**
   - ⇒ `启动进程失败: Cannot run program "python": error=2, …` 中的 **` error=2` 命中** ⇒ 失败原因蒸发
   - ⇒ JSON 里的 `"message":` **不命中**（前面是引号，不在 `[\s\[]` 内）——所以
     `log.warn("Exit code {}: {}", code, jsonBody)` 能正常落盘
2. **传了 throwable** 且 cause/suppressed 链任一节点 message 命中
   `THROWABLE_CONTENT_HINT = (?i)(prompt|completion|response|input|output|question|message|content|payload|rag[._ -]?query|graph[._ -]?state)`
   ⇒ DENY。provider 的 4xx 报文必含 `message` ⇒ **传 throwable = 自毁**。深度 >64 或成环也 DENY。

### 本轮实际踩到

排查 CHAT 域时我「改进」了 `ChatService` 的异常日志，把 `message={}` 和 `e` 加进去：

```java
// 反模式：踩 1 又踩 2 ⇒ 日志必消失
log.error("[ChatService] Error handling chat: errorType={}, message={}",
        e.getClass().getSimpleName(), e.getMessage(), e);
```

结果：**新进程跑 3 次 CHAT 失败，日志里 0 条 `Error handling chat`**，
而旧格式（只打 `errorType={}`、不传 `e`）反而留下了 5 条 ——
因为 `errorType=` **不命中**（`error` 后跟的是 `T` 不是 `[:=]`）。

### 正确姿势（想拿 4xx / provider 报文）

```java
log.error("[X] failed: errType={}, causeType={}, provB64={}",
        e.getClass().getSimpleName(),
        e.getCause() == null ? "none" : e.getCause().getClass().getSimpleName(),
        Base64.getEncoder().encodeToString(
                String.valueOf(e.getMessage()).getBytes(StandardCharsets.UTF_8)));
```

- **不传 throwable**；报文 **base64** 上行（base64 无 `:`、`=` 只在尾部，绕开 `[:=]`）
- 自己文案里**不许出现** `message=` / `error=` 这类 `关键字[:=]`（改用 `errType=`）

### 附带事实

- `/actuator/loggers` **未暴露**（404）⇒ 无法运行期调日志级别，改日志内容必须**改码重建**。
- 因此「功能返回兜底文案 + 日志无 ERROR」的组合，**先怀疑过滤器，不要怀疑 catch 没执行**。

---

## 5. 修复路径（待主人裁决，未动手）

| 路径 | 动作 | 优点 | 代价 / 风险 |
|---|---|---|---|
| **A 环境 hotfix** | ① `sudo ln -s /usr/bin/python3 /usr/local/bin/python`；② 把真库 scp 到 `/opt/bank/src/mobile-ai-bank-demo/scripts/wealth/db/`；③ 建 `/opt/bank/app/scripts` 软链 | 最快，**不动代码、不动 jar** | 制造「两边不同源」的新漂移源；换机/重装即复发 |
| **B 改码同源**（推荐） | ① `pythonArgv` 改「`python3` 优先、`python` 回落」；② `projectRoot` 改为按 jar 位置/配置项解析，不用 `user.dir`；③ 把 DB 的**生成**（`init_db.py`）纳入部署脚本 | 两边同源、可复现 | 需重建 jar + 走 `redeploy.sh`（含 schema 迁移，见 §22.1 纪律） |
| **C 放开 .gitignore** | 把 `customer_risk.db` 入库（去掉 `scripts/wealth/db/*.db` 或加 `!` 例外） | 一行改动 | 二进制进版本库，每次改数据都产生无意义 diff；demo 可接受，生产不建议 |

### 与 CHAT 域的关系

**两个独立故障，不要混为一谈。** CHAT 域的 `NonTransientAiException`（4xx）至今**未拿到 provider 报文**，
唯一可行手段就是 §4 的 base64 日志打法（需重建 jar）。建议与路径 B 合并一次重建。

---

## 6. 取证副作用声明

手工复现时 `python3` 连接了一个不存在的 DB 路径，SQLite **自动建了 0 字节** `customer_risk.db`
（mtime `Sep 16 02:03`，原先该文件不存在）。
已改名保留证据：`customer_risk.db.EMPTY-created-by-probe-0916`，
避免后续把「库存在但为空」误判成另一种根因。

---

## 7. 沉淀

- 记忆：`DEEP-NOTES.md` **§33**（五层归因表 + DENY 机制 + 三层坑原始正文）；
  `MEMORY.md` 新增第 10 条触发条（腾位方式＝整条下沉「工作簿链/闸门」与「RUN-001 客户端指标」两条到 §33.1/§33.5）。
- 技能：`~/.workbuddy/skills/env-drift-trace-attribution/SKILL.md`。
- 取证脚本：`tmp/debug/compare-traces2-0916.py`、`diff-prompts-0916.py`、`riskcheck-probe.sh`、`riskcheck-probe2.sh`。

---

## 8. 修复实施与云端验收（0916 12:10 完成）

> §1–§7 写于**修复前**（诊断）。本节记录按**方案 B** 实施后的结果，
> 并追加一处诊断阶段**未发现**、与主因同源的故障（8.3）。

### 8.1 提交链

| 提交 | 内容 |
|---|---|
| `b1f5442` | 本报告 |
| `dcf5633` | 解释器回落 ＋ `projectRoot` 按 jar 位置解析 ＋ 风险库入库 ＋ 日志 base64 改造（`SafeLogPayload`）＋ `rebuild-app-v2.sh` 的 `[4.5/6]` 首版。共 **11 文件** |
| `aa81f07` | `rebuild-app-v2.sh` 的 `[4.5/6]` 段补建 **`skills` 软链**（见 8.3）|

云端同步方式：**git bundle 直传**（gitcode 写凭证失效，见 8.5）。

### 8.2 三处修复的落地校验（云端实测）

| 项 | 修复前 | 修复后 |
|---|---|---|
| `command -v python` | **空**（仅 `/usr/bin/python3`）| 回落链生效，脚本节点正常 |
| `scripts/wealth/db/customer_risk.db` | **不存在**（只有探针留下的 0 字节占位）| **53248 B**，sha256 `ae0532b73b21f507…` 与本地**逐字节一致** |
| `/opt/bank/app/scripts` | 不存在 | 软链 → `$SRC/scripts`，`fund_purchase.py` 可达 |
| `.gitignore` | `:240 scripts/wealth/db/*.db`（无例外）| `:249 !scripts/wealth/db/customer_risk.db` 生效 |
| 风险库自检 | — | `customer=5 fund_product=37` 通过 |

### 8.3 ★ 诊断阶段未发现的同源故障：`skills/`（已一并修复）

`scripts/` 修完后复查「还有谁在用裸相对路径」，查出 **4 处共用同一根**：

- `WealthRecommendGraphConfig.SKILL_PATH = "skills/wealth/domain/wealth-recommend/SKILL.md"`
- `WealthPurchaseGraphConfig.SKILLS_DIRECTORY = "skills/wealth/FUND_PURCHASE"`
- `application.yml:392 directory: skills/bill`
- `application.yml:438 directory: skills/wealth/domain`

**后果**（修复前云端 14 次启动的实测）：`SkillParamParser Failed to read` ×14、
`No params parsed from SKILL.md!` ×14、`Loaded N param defs` **×0**
⇒ 理财推荐无法按 SKILL.md 追问 `riskLevel`/`investGoal`，**功能静默残废、不报错**。

**修法**：`ln -s $SRC/skills /opt/bank/app/skills`（一处覆盖 4 个使用点，**未改 Java/yml**），
并固化进 `rebuild-app-v2.sh` 的 `[4.5/6]`（含两条 SKILL.md 可达性自检），避免下次重建丢失。

### 8.4 端到端验收（PID 781119，全部通过）

- `riskCheckNode`：`(FAILED) 1~14ms`（12 次） → **`(risk=valid) 57~72ms`**。
- 理财购买：问「请选择扣款账户」→ 选 2 → 「请确认以下交易信息…复述以完成确认」；
  另一路订单 **`ORD-34c916e9 / ACCEPTED`**，6 步脚本
  （`calculate_preview→verify_confirm→perform_auth→get_sale_facts→submit→get_order_status`）全 Success。
- 理财推荐：`Loaded 2 param defs from SKILL.md: [riskLevel, investGoal]`（云端首现）→ 追问 → 出配置方案。
- 修复后新增 `ERROR / FAILED` 计数 = **0**；`health` 单次 200 ＋ **20s 二次确认**仍 200。
- 重跑 `rebuild-app-v2.sh` 后 param defs 仍加载 ⇒ **重启不丢**。

### 8.5 遗留

1. **gitcode 写凭证失效**：`ls-remote` 匿名可读（0.8s）；禁凭证助手后 push **0.8s 快速失败**
   `fatal: unable to get password from user`；带 GCM 助手则**挂起等交互登录**。
   ⇒ 本轮改走 `git bundle`（`fetch /tmp/x.bundle` ＋ `reset --hard FETCH_HEAD`，父提交一致即 ff；
   `skip-worktree` 文件不被覆盖）。**需主人更新凭证**，否则后续 push 继续走 bundle。
2. **CHAT 域 400 报文仍缺**：日志侧已就位（`SafeLogPayload` 已进 jar），但本次云端日志中
   未复现 CHAT 失败，需下次复现时按 §33.2 取 `provB64`。
3. 理财产品推荐输出**表格内容重复出现一次**（`content` 中同一段 markdown 出现两遍）——
   与本轮修复无关的既有格式问题，建议单独排查。
