# obs-ingest-token 统一方案（2026-10-22）

> 2026-10-22 补充版：**本轮仅完善文档，未按补充方案改代码、改凭据或启停服务**。当前施工入口为 §0 与 §9，详细合同以设计 81 为准。
> 前置结论：这几个变量都**不是 LLM API key**；`BANK_OBS_INGEST_URL` 定目的地，token 走 `Authorization` 头，**不拼进 URL**。

## 0. 当前入口与历史边界

本方案选择 **A：保留后端当前接受的凭据，解除消费端错误的 64hex 假设**。不把 `obs_` 前缀或历史长度固定成新协议，不因格式要求改走 B 轮换。运行目标是否仍接受该值，必须在执行时重新核验，不能使用历史 PID/200 结果代替。

- [81 · 共享摄入令牌统一与启动前校验 · 开发详细设计](../specs/observability/design/81-共享摄入令牌统一与启动前校验-开发详细设计-1022.md)：接口、状态机、迁移清单、并发初始化、进程/文件边界及问题跟踪。
- [测试方案与用例](../tests/observability/obs-ingest-token统一-测试方案与用例-1022.md)：分层环境、逐例步骤、断言、执行命令和证据，63 个专项编号，当前均未按补充方案执行。
- [验收报告模板](../tests/observability/obs-ingest-token统一-验收报告模板-1022.md)：执行后新建实际报告，模板不表示通过。
- 本文件 §9：按任务施工与交付顺序。先完成可隔离的工作，共享切换留到实际批准窗口。

**以下 §1～§8 保留 AI-3 原方案及阶段记录，属于历史文本，不能直接当当前施工清单或验收结论。** 其中“只有六处 Python”“identity/privacy 来自上游”“标准 start 顺序正确即可代表 restart”“安全性不变/两路已完整通过”及“仍等待 A/B 决策”等表述，已由设计 81 §1、§7、§10 和本文件 §9 校正。旧冻结报告和原证据不回填成新结果。

## 1. 现状（已逐处核实源码）

| 位置 | 行为 | 问题 |
|---|---|---|
| `observability/scripts/start-observability-stack.ps1:50` | `if (环境变量为空 && 文件存在) 读文件` | **环境变量非空时跳过文件**，继承旧值会让客户端与后端不一致 |
| `scripts/observability/restart-jiuwen-manual-stack.ps1:361` | `[guid]::NewGuid()`×2 **每次生成新值**，写 `tmp/test/jiuwen-manual-durable/ingest.local.txt` | **每次重启换令牌**；且写的是**另一份文件** |
| `adapters/openjiuwen-python/bank_obs/session_sink.py:325` | 会话事件走 `Authorization: Bearer <BANK_OBS_INGEST_TOKEN>` | 与 OTLP 是**两条独立上报路径** |
| `test/observability/fixtures/native-reconciliation-collector.yaml:10` | OTLP 三信号走 `Bearer ${env:OBS_E2E_INGEST_TOKEN}` | **只改 BANK 变量不会让 metrics/traces/logs 同步恢复** |
| `scripts/observability/run-b1-task6.ps1:75` | 隔离实例自生成临时令牌 + 自有库 | 合理，应保留 |
| `security/IngestTokenFilter.java:41` | 构造时注入单个 token | **改文件不会让运行中的后端自动生效**，轮换需统一安排 |

**⇒ 根因不是"少一个变量"，而是"共享环境存在两套凭据来源 + 环境变量覆盖规则不一致"。**

## 2. 目标

1. **共享环境只有一个权威文件**：`observability/backend/data/obs-ingest-token.txt`。
2. **普通启动/重启只读不写**：不随机生成、不覆盖。
3. **文件缺失或为空 → 明确失败**；初始化是**显式动作**。
4. **继承的旧环境变量不再覆盖文件**；启动器把文件值**显式注入**各子进程。
5. **隔离实例仍用自己的临时令牌**，且**不得覆盖共享文件**。

## 3. 设计

### 3.1 统一读取（单一职责）

新增 `scripts/observability/Resolve-IngestToken.ps1`，导出：

```powershell
function Resolve-IngestToken {
    param([string]$RepoRoot, [switch]$AllowMissing)
    # 1) 只认权威文件：observability/backend/data/obs-ingest-token.txt
    # 2) 缺失/空 → throw（除 -AllowMissing 返回 $null）
    # 3) 若发现继承的 $env:OBS_INGEST_TOKEN 与文件值不一致 → 打警告并以文件为准
    # 4) 返回 Trim 后的值；绝不打印正文
}
```

**规则**：
- **返回值只进环境变量，不进命令行、不进日志**。
- 发现不一致时**只告警不自动改文件**（避免两个启动器互相覆盖）。

### 3.2 变量名保持不变，由启动器按用途分发

| 使用方 | 注入变量 |
|---|---|
| 后端、标准 collector | `OBS_INGEST_TOKEN` |
| native collector（OTLP 三信号） | `OBS_E2E_INGEST_TOKEN` |
| native Python 会话事件发送器 | `BANK_OBS_INGEST_TOKEN` |
| Java 会话事件发送器 | `OPENJIUWEN_SERVICE_OTEL_SESSION_EVENTS_TOKEN` |

**两条上报路径都要覆盖**：只注入 `BANK_OBS_INGEST_TOKEN` 不会让 OTLP 恢复，反之亦然。

### 3.3 隔离实例的边界

| 场景 | 用哪份凭据 |
|---|---|
| 连接**共享**后端 | 共享权威文件 |
| 启动**完全自有**的隔离后端（`run-b1-task6.ps1` 等） | 本轮临时令牌，自有库、自有目录 |
| 隔离运行期间 | **不得写共享文件**；结束后**不得把临时值留在共享启动环境** |

## 4. 迁移清单

### 4.1 第一批（启动器，本轮改）

| 文件 | 改法 |
|---|---|
| `observability/scripts/start-observability-stack.ps1` | 第 50 行改为调用 `Resolve-IngestToken`；**不再因环境变量非空而跳过文件**；不一致只告警 |
| `scripts/observability/restart-jiuwen-manual-stack.ps1` | 删除 `NewGuid` 生成；改读共享文件；不再写 `ingest.local.txt`；四个变量统一注入 |

### 4.2 第二批（脚本类读取点）

| 文件 | 说明 |
|---|---|
| `scripts/observability/verify-jiuwen-manual-stack.ps1:37` | 改读共享文件 |
| `test/observability/run-t0-admission.ps1:37` | 同上 |

### 4.3 第三批（测试类读取点，**暂缓**）

`test/observability/` 下 5+ 处（`sec06_sec07_cross_system_scope.py:59`、`sec03_unregistered_producer_ledger.py:40`、`otlp_slow_body_probe.py:187`、`otlp_json_naming_probe.py:159`、`jiuwen_java_row10_cross_system_probe.py:134`、`grf07_definition_hash_readback.py:29`、`grf03_grf06_probe_fixtures.py:47`）。

**暂缓理由**：这些是**正在进行的 JIUWEN 验收**所用探针，改动会影响他人任务。**待该验收结束后按同一读取函数迁移。**

### 4.4 不迁移

- `docs/**` 里的示例（文档，不改脚本行为）。
- `run-b1-task6.ps1`、`run-native-jiuwen-reconciliation.ps1` 的**临时令牌**（隔离实例，保留）。

## 5. 验收标准（对应主人列的六条）

1. 标准栈与手工栈切换、普通重启后，**令牌不变**。
2. **继承旧环境变量**时，客户端仍取得**指定文件**的值。
3. **缺文件、凭据不匹配**时，**失败前不停止现有服务**。
4. **隔离运行前后，共享文件不变**（比对 hash）。
5. 正确令牌下，**三种 OTLP 信号 + 会话事件**都能接收与查询；错误令牌仍被拒绝。
6. **日志与命令行不输出令牌正文**。

## 6. 风险

| 风险 | 处置 |
|---|---|
| 改启动器影响正在跑的 JIUWEN 验收 | 脚本只在**启动时**执行，改文件不影响运行中进程；但**不重启**该验收 |
| 测试类读取点未迁移导致旧文件被删后报错 | **本轮不删 `ingest.local.txt`**，迁移完再删 |
| 两个启动器同时初始化产生不同值 | 初始化走**原子创建**（`FileMode.CreateNew`），失败即复用现有值 |
| 令牌轮换 | **本次不做自动轮换**，也不加多令牌认证；显式轮换需统一安排后端与全部发送端 |

## 7. 落地记录

### 7.1 已完成（第一批）

| 文件 | 改动 | 状态 |
|---|---|---|
| `scripts/observability/Resolve-IngestToken.ps1` | **新增**：`Resolve-IngestToken`（只认权威文件、缺失即抛错、继承值不一致只告警）+ `Initialize-IngestToken`（`FileMode.CreateNew` 原子创建，已存在则复用） | ✅ 语法通过，实测返回长度 52 |
| `observability/scripts/start-observability-stack.ps1` | 第 50 行那 4 行改为点源 + `Resolve-IngestToken`；**不再因环境变量非空而跳过文件** | ✅ 语法通过 |
| `scripts/observability/restart-jiuwen-manual-stack.ps1` | 删除 `NewGuid`×2 生成与写 `ingest.local.txt`，改读权威文件；同步更新过时注释 | ✅ 语法通过，`$ingestFile` 无残留 |

### 7.2 已完成（第二批：4 处令牌校验与读取点）

| 文件 | 改动 |
|---|---|
| `scripts/observability/verify-jiuwen-manual-stack.ps1` | 读取点改 `Resolve-IngestToken`（含 dot-source）；64 位校验放宽 |
| `test/observability/run-t0-admission.ps1` | 同上 |
| `scripts/observability/verify-jiuwen-graph-privacy.ps1` | 仅放宽校验（其令牌来自上游环境变量） |
| `scripts/observability/verify-jiuwen-identity-native.ps1` | 同上 |

**三处未动（不是令牌校验，别误改）**：

- `scripts/observability/jiuwen-bank-artifacts.ps1:103` —— `^([A-Fa-f0-9]{64})  (.+)$` 是**SHA256 vendor manifest** 校验；
- `test/observability/grf09_partial_execution_probe.py:158` —— `content_hash` 校验；
- `test/observability/jiuwen_carrier_preflight.py:245` —— `sha256` 校验。

### 7.3 格式决策：统一到 `obs_`（选项 A）

**理由**：共享后端当前认的就是权威文件里的 `obs_` 值（长度 52）。选 A **无需重启共享后端**；选 B 要停机重写令牌并同步全部发送端，风险与成本都更高。

**代价与处置**：4 处令牌校验由 `^[a-f0-9]{64}$` 放宽为「**非空且长度 ≥ 32**」。安全性不变——令牌仍只从权威文件读，只是不再假定它是 64 位十六进制。

**旧文件 `ingest.local.txt` 暂不删除**：还有 6 处 Python 探针在读（见 §7.4），删了会让它们直接失败。

### 7.4 第三批（测试类读取点）

`test/observability/` 下 6 处 Python 探针仍读旧文件，**未改**：①它们的 64 位校验同样不兼容；②它们正被 JIUWEN 验收使用。**待 §7.3 决策后统一迁移。**

## 8. 下一步

> **历史安排，已失效。** 当前不再等待 A/B 格式选择；不执行本节原来的“迁完第三批就删旧文件”，以 §9 的完整迁移和退役门为准。

1. **等主人指定共享值**（`obs_` 还是 64 位）——这决定 §7.3 走 A 还是 B。
2. 决策后：按选项改对应校验点 → 迁移第三批探针 → 删旧文件。
3. 验收六条（§5）在决策后才能跑完整。

## 9. 当前实施计划（文档已细化，待执行）

> 执行者按任务顺序实施本包；由执行者自身逐任务自检，不预设需要额外子代理。所有新增代码路径是施工目标，本轮没有创建这些脚本。用户本轮要求“细化后我再执行”，不构成此刻代码开工或共享启停授权。

**Goal：** 共享凭据一个来源，普通重启不换值，文件/目标不符先失败，并以实际发送器新数据和授权查询完成验收。

**Architecture：** 公共读取和只读快照负责文件来源；启动前检查负责实例身份与实际接受值；各启动器显式按用途分发。Shared 与 Owned 不互相回退；用自有假服务先验证危险顺序，再分通道验证真实链路。

**Tech Stack：** 现有 PowerShell 7、Python、观测后端和 Collector；沿用现有载体及模型 fixture，不升级依赖或鉴权协议。

**Spec：** 设计 81 v1.0；测试按同批测试方案与用例。目录/变量/函数签名和安全错误码直接取设计，不由各消费端自行定义。

### 9.1 全局约束和重点反例

1. 不改真实 token 值、不新增自动轮换、不放开机器写入口。任何真正轮换另案协调全部发送端。
2. `stop/status` 不要求 token；`start/restart/reuse` 的副作用之前必须完成适用检查。标准**外层 restart** 不能遗漏。
3. 共享文件不存在时不得用旧文件/环境“兼容”；无授权/改密门与机器 401 分开排查。
4. 只结束本轮或窗口明确允许且身份匹配的进程；不按端口、进程名盲杀，不复制活跃共享 H2。
5. 保留 unrelated dirty 工作；执行前固定本包文件集合。历史记录不改为 PASS，63 专项编号不增加其他验收分母。

重点覆盖：缺文件外层仍 stop；文件有值但后端拒绝；初始化者遇到半写/锁竞争；旧文件仍在导致静默回退；422 delivered 被误算正常成功。对应 S02/S05、U16/U18、M04、E11 必须保留失败负控制及修后证据。

### T0 · 固定现场、输入与本包边界

**文件：** 本计划、设计 81、测试件；只读核对 `git status`、81 §6/§7 的源码和当前入口，不改它们。

**接口：** 消费当前工作树及历史证据；产出 `tmp/test/ingest-token/<runId>/baseline.json`、最新读取点清单、精确文件范围和活动任务释放表。清单不能含 token、cookie、账号口令或环境全集。

- [ ] 记录本包源码及差异 hash，区分当前工作树和实际运行制品。原 helper 被忽略等事实重新核验。
- [ ] 重扫旧路径，逐一映射 81 M01～M15；新增读点补入设计/用例，不机械照抄 15 这个历史计数。
- [ ] 列明活动任务会继续读取的文件、对应 M 编号和释放条件；未释放标 WAITING_ACTIVE_RUN。可在独立检出准备，不能覆盖活动任务入口。
- [ ] 固定 Owned 所需二进制/制品、模型 fixture、自有端口与库。资源不足记具体 BLOCKED，不把所有离线合同也挂起。

**完成判据：** 输入身份可复核、迁移范围无遗漏、没有共享进程/凭据变更。T0 本身不签运行时验收。

### T1 · 公共读取、初始化及可交付测试

**文件：** 修改并跟踪 `scripts/observability/Resolve-IngestToken.ps1`；新增 `scripts/observability/initialize-ingest-token.ps1`、`test/observability/ingest_token_support.py`、`ingest-token-contracts.tests.ps1`、`test_ingest_token_support.py`、`run-ingest-token-contracts.ps1`、`fixtures/ingest-token/`；`.gitignore` 仅加精确源码例外。

**接口：** 实现设计 81 §3 的 Assert/Resolve/OpenSnapshot/Initialize 和 Python resolve 接口，返回值及错误码必须一致。产出供 T2/T3 使用的公共模块和 U 组测试。

- [ ] 先写 U04～U18 的失败断言，尤其 U05 明确 EMPTY、U16 竞争同值、U18 超时有界；保存原实现失败原因，不接受“任意抛错”。
- [ ] 运行 unit 并确认新断言对旧实现能检出问题。已有正确分支继续保留原通过结果，不强求所有旧例变红。
- [ ] 实施严格读取、AllowMissing 边界、快照句柄、初始化锁及完整发布；显式 CLI 接住返回值；Python 使用同向量。
- [ ] 跑 U01～U20、U19/D03 的输出负控制、D04 的失败退出码验证；测试脚本不能只打印 FAIL 却 exit 0。
- [ ] 确认新源码可纳入提交，真实文件/tmp/data 仍被忽略。函数返回的秘密不写临时 JSON，也不用于拼接 shell 命令。

```powershell
pwsh -NoProfile -File test/observability/run-ingest-token-contracts.ps1 -Suite unit -OutputRoot tmp/test/ingest-token/t1
python -m unittest discover -s test/observability -p test_ingest_token_support.py -v
```

**完成判据：** U 组全部符合，失败/阻塞退出码可信；此时不代表后端接受凭据。测试需跟踪入库，不只留 ignored 临时脚本。

### T2 · 目标预检和两个完整启动调用链

**文件：** 新增 `scripts/observability/IngestLaunchPreflight.ps1`；修改标准 start、标准外层 restart、手工 restart；扩展 S 组测试和假后端/假 stop/start。

**接口：** 消费 T1 快照，产出设计 81 §4 的 LaunchContext/AssertBackendCredential/Close 接口。标准外层 stop/start 期间持有文件快照，子进程不得改来源。

- [ ] 先固化 S02：原入口逐字节副本配假 stop/start，缺文件却 stop=1 应 FAIL；记录源 SHA，不执行真实 stop。
- [ ] 添加 S05～S10，假后端接受 A、fixture 文件放 B；断言失败前 stop/launch/DB/状态覆盖均 0。
- [ ] 实现目标身份、状态/地址一致、禁止代理/跳转的空 metrics 探活；冷启动在新后端就绪后确认再启动发送器。
- [ ] 把标准外层 preflight 放在调用 stop 之前；手工保留显式 stop/status 例外；Environment.Exit 前显式释放并恢复环境。
- [ ] 跑 S01～S16，核哨兵存活、句柄释放、父环境恢复、query-source/profile/库/端口不漂移。仅改源码行序而无行为测试不能关闭 F01/F02。

```powershell
pwsh -NoProfile -File test/observability/run-ingest-token-contracts.ps1 -Suite startup -OutputRoot tmp/test/ingest-token/t2
```

**完成判据：** 缺失、不匹配、不明目标和不可验证均先失败；正确目标按顺序启动。此任务不需要改真实共享凭据或重启共享后端。

### T3 · 迁移全部消费端并保留原语义

**文件：** 设计 81 §7 的 M01～M15，以及已部分迁移的 verify-manual/run-t0；两个 Java 启动器增加明确 Shared/Owned 状态参数。必要时按 81 §8.2 补 fast 显式 A 分支对现成模型 fixture 的注入，不改 upstream 或 B 默认。

**接口：** PS 消费 T1/T2；Python 消费公共 resolve。Shared 来源固定；Owned 只能显式使用本轮根及目标匹配的状态文件。

- [ ] 对 8 个 PS、7 个 Python 分别先写读取/分发合同：原网络、DB、launch 都用 mock；当前仍取旧文件的分支应被检出。
- [ ] 按已释放批次逐文件迁移。identity/privacy 必须替换直接读取，不能再写“仅放宽校验”；Java 两个启动器缺凭据时明确失败，不静默关闭事件。
- [ ] 保留 row10 参数兼容并限制任意换源；替换默认值、TOKEN_FILE 常量和末行读取，不改原跨系统判据。
- [ ] 回归 `jiuwen-bank-artifacts.ps1`、`grf09_partial_execution_probe.py`、`jiuwen_carrier_preflight.py` 的 SHA256/hash 验证；保持原 UNKNOWN/202/403、隐私、图合同。
- [ ] 使用 M01～M06 逐项核对；未释放或未重跑的原业务验证仍标明状态。此阶段旧文件保留，不写双份文件“临时同步”作为长期解法。

```powershell
pwsh -NoProfile -File test/observability/run-ingest-token-contracts.ps1 -Suite migration -OutputRoot tmp/test/ingest-token/t3
```

**完成判据：** 适用旧读取清零，逐文件合同通过；活动任务释放/原受影响回归有明确结果。不是只迁移 6 个 Python 就结束。

### T4 · Owned 真链路和 P1-A 独立复验

**文件：** 新增 `test/observability/run-ingest-token-e2e.ps1` 及所需 fixture；使用实际后端、Collector、native/Java/Spring 发送器。新测试修改仅在本包列出的 runner/fixture 内，不改业务上游。

**接口：** 消费 T1～T3 和已确认的真实制品来源，产出 E01～E13、P01～P03 的逐例身份、状态、落库/查询和进程证据。依赖缺失必须给出文件/制品/端口及解除条件。

- [ ] 先跑 Preflight，确认自有新库和各端口、实际制品、所需模型 fixture；不能将“已生成脚本”当环境通过。
- [ ] 启自有后端，证明空 metrics 探活不产生业务事实；登记自有系统/producer、自有查询账号正常改密。
- [ ] 按测试 E01～E09 分别跑两个 Collector 出口三信号及各会话发送器；必须实际启动链分发，不手工塞 token 绕过。
- [ ] 跑 E10～E12 的全部入口反例、422/207 分类与幂等；记录完整事件标识。只看 delivered 不算正常落库。
- [ ] 跑 E13 两轮自有重启、新 PID 接受同值及共享 hash/mtime/父环境守恒；只读对账后回收自有进程。
- [ ] P1-A 先证改密门，再用 false 的正常账号测有限范围；仍 403 时按拒绝层定位，不预判 principal。
- [ ] 业务 400 或 fast fixture 不兼容时写具体 blocker 到 81 §10 和实际报告；不捏造编码根因，不扩大成新业务/模型工程，不用别的发送器代签。

```powershell
pwsh -NoProfile -File test/observability/run-ingest-token-e2e.ps1 -Phase Preflight -OutputRoot tmp/test/ingest-token/t4
pwsh -NoProfile -File test/observability/run-ingest-token-e2e.ps1 -Phase Owned -OutputRoot tmp/test/ingest-token/t4
```

**完成判据：** Owned 及 P 组按真实结果逐项签；有 BLOCKED 时列明发送器/子场景，不能写全部链路通过。Owned 通过不自动准许共享启停。

### T5 · 整包回归、交付和可审查报告

**文件：** 本包精确源码/测试集合、计划、81、测试件、索引；新建实际测试报告。不要整体添加工作树中的他人改动或真实配置。

**接口：** 汇总 U/S/M/D、Owned、P 的实际证据，产出可检出的提交集合及按模板填写的报告，Shared 部分保持未执行。

- [ ] 完整跑合同 all、Python 合同、各受影响原回归，保存每个 exit code 和实际 JSON；没有新问题不无意义重复整轮。
- [ ] D01 用独立临时索引生成精确文件集合的拟交付 tree 并导出，核 helper 和新测试存在，不改用户真实索引；实际提交产生后对其 tree 复核。只看本机 git status 不够，也不能把拟交付树说成已提交。
- [ ] D03 用 canary 捕获正常/异常/初始化/并发/子启动全部输出和 argv；静态秘密扫描针对精确交付文件，误报逐项核，不放宽规则。
- [ ] 校验文档链接、用例唯一性/数量及表格；同步索引权威和问题表。报告只引实际存在证据。
- [ ] 若共享窗口未到，交付状态明确写“本地/Owned 已完成，E14 与旧文件退役未闭”；不称整个 token 统一已收口。

```powershell
pwsh -NoProfile -File test/observability/run-ingest-token-contracts.ps1 -Suite all -OutputRoot tmp/test/ingest-token/t5
python scripts/observability/table_pipe_audit.py
```

**完成判据：** 可审查、可复跑、可新检出的交付；所有未过项明确且有负责人角色/解除条件。语法检查不能替代本包行为测试。

### T6 · 共享窗口切换、恢复与旧文件退役

**文件：** 使用已验收的启动器和 E2E Shared 入口；只在 `tmp/test/ingest-token/` 新建窗口 manifest、实际证据和报告，不修改真实凭据值。

**前置：** 用户/实际环境负责人已确定窗口；T1～T5 的本地门通过；活动任务释放；记录窗口时实际实例、全部发送端和旧/新状态。另须满足 [AI洞察遗留整改计划 §9](AI洞察-遗留问题与技术方案-1022.md) 的初始化保护/保库门，核 SchemaInitializer/schema 的种子与 MERGE 对所有已有系统/producer 的影响；未满足则本阶段 BLOCKED，不在 token 包顺手修改初始化或别名。历史 PID 26032 等不作为本次操作对象。

- [ ] 窗口开始前比对原查询源/库、端口、目标和文件基线；空探针失败则退出，不尝试自动换值或停服务。
- [ ] 根据测试 E14 标准→手工→标准串行切换并各普通重启一次；不同时运行两套共享库后端。每步前后核同值、实际新 PID 和各通道本系统新数据。
- [ ] 全部活跃发送端确认恢复。任一步失败停止后续切换，保留证据；在窗口原授权范围内恢复原已核对启动方式，继续使用同一凭据，不清库、不自动 B 轮换。
- [ ] 满足 81 §7 全部退役门后才删除旧文件，记录 hash/mtime/所有原读取点状态；否则继续保留并明确剩余 M/E 编号。
- [ ] 填写实际报告，更新问题表和本计划完成状态；P1-A、原业务正式案和洞察性能仍独立分账。

**完成判据：** E14 全部子检查通过、适用消费端迁移与交付闭合、旧文件按门退役，才关闭原六条 token 验收。任何真实凭据变化需求都退出本流程，另走协调轮换。

### 9.2 本轮文档自检和交接

本次文档完成后验证：用例编号唯一性及分组数、所有新增相对链接、任务/接口/用例覆盖、改动集合和表格列数；执行秘密扫描。仅这些文档检查可以记为本轮通过，T0～T6 的生产/运行测试仍未执行。

执行者从 T0 开始，按任务的 RED→实现→GREEN 保存证据。遇到依赖先完成独立任务；无须为了测不匹配修改共享文件。完整详细设计和用例已在 §0 链接，格式路线已固定为 A。
