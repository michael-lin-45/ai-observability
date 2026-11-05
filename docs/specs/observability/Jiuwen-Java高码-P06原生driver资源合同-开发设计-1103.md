# P06 原生 driver 资源合同（1103 专项修订稿）

状态：外包 70 第一施工单元的开发设计。本文是专项修订稿，不修改 `00` 索引、`79`、总用例或正式账本。那些文件由主线单写。

本单元只建立可失败的 run 资源合同。不复制、不运行旧分支上的 `run-p06-five-rounds.ps1` 与 `start-p06-span-layers.ps1`，不启动平台、agent、gateway、collector 或 UI。

## 1. 独立单元

| 项 | 内容 |
| --- | --- |
| 问题 ID | P06-DRV-RES-1103 |
| 责任层 | 框架适配侧的采集驱动资源合同（工具层）。不改业务协议，不改模型或执行许可 |
| 当前源 | W `codex/jiuwen-closure70-1103` = `0d3b5f9b1794386fe7473334a070e62187bd7d41`。S `0ce0e55ede8a63d61cc81be29a22b00f2145f107`。U `a62187c61de41743b73fe9dd460559f0af61ddb9`。R 与 Core 本单元不检出、不修改 |
| 可失败判据 | 路径已存在、端口已有监听、启动失败、清理首错、PID 出生时间不符，五类都必须得到 RED。RED 时不删除已有字节，不停止非本轮登记的进程 |
| 直接回归 | `test/observability/p06_run_resource_test.ps1`。不重跑已接收的 P06 Python 对账，那些源文件本单元不改 |
| 原生准出 | NOT_RUN。四层 Span 原件、冻结目录启动和正式案都不在本单元 |
| 停止点 | 直接工具合同有真实退出码后，只列出原生窗口缺口。不启栈，不把历史五轮拼成候选 |

允许修改的文件：

- `docs/specs/observability/Jiuwen-Java高码-P06原生driver资源合同-开发设计-1103.md`
- `docs/tests/observability/Jiuwen-Java高码-P06原生driver资源合同-测试方案与用例-1103.md`
- `docs/tests/observability/Jiuwen-Java高码-P06原生driver资源合同-直接工具报告-1103.md`
- `docs/plans/Jiuwen-Java高码-外包70-P06资源合同进度-1103.md`
- `test/observability/p06_run_resource.ps1`
- `test/observability/p06_run_resource_test.ps1`

可写输出只在 `D:/GitHub/closures/r37-closure70-1103-cache`。默认 M2、主线私仓、旧 `r37-observation-1102-cache` 和共享 `node_modules` 不写。

## 2. 已核对的源事实

2026-11-03 在 W 工作树执行 `git cat-file -e 0d3b5f9b1794386fe7473334a070e62187bd7d41:<path>`：

| 路径 | 退出码 |
| --- | --- |
| `test/observability/p06_span_layers_collect.py` | 0，对象存在 |
| `test/observability/OtlpTraceTap.java` | 128，不在本基线 |
| `test/observability/fixtures/native-span-layers-collector.yaml` | 128，不在本基线 |
| `test/observability/start-p06-span-layers.ps1` | 128，不在本基线 |
| `test/observability/run-p06-five-rounds.ps1` | 128，不在本基线 |

旧分支 `codex/jiuwen-observation-closure-1102` 仍指向 `f393fc46b7a6190b204c0c3d0b89391b4e0760c1`，没有被 reset。被拒启动器只留在该分支历史中。审查结论是：它们按端口停止进程，并删除已有 ledger。本设计不把那两份脚本拷进新基线。

同一仓库里的 `scripts/observability/restart-jiuwen-manual-stack.ps1` 已有另一套约定：端口占用则退出且不结束占用者；停止前用 PID、可执行路径和启动时间核对。本单元不调用该脚本，也不把它的默认端口当成当前空闲事实。P06 新合同单独落地，供以后的采集启动器调用。

## 3. 行为合同

入口是库 `test/observability/p06_run_resource.ps1`。直接执行该文件只说明它是库并返回退出码 2，不启动任何进程。

**唯一的真实顺序**（§3.7、§5 与用例的注入缝都按这一套实现，不得另立「先取所有权」的变体）：

1. **端口预检（不建目录）**：只读查询声明的监听端口。`Get-NetTCPConnection` 在没有匹配监听时会以“No matching MSFT_NetTCPConnection”报错，这表示零监听，可以继续。其它查询错误视同不能证明空闲，结果为 RED，原因 `port-check-failed`。已有监听则 RED，原因 `port-occupied`，带上占用 PID。到这里为止**不创建目录、不写任何文件、不停止任何进程**。
2. **路径校验**：解析后的 run 路径必须严格位于调用方给出的允许根目录之内，且路径上不能通过 reparse point 逃出该根（根外记 `path-outside-root`，Junction 逃出记 `path-escape`）。run 路径已存在则 RED，原因 `path-exists`。不打开、不改写、不删除其中的文件。父层不存在记 `parent-missing`，不连带造父层。
3. **建目录（create-only，这一步就是窗口所有权锁）**：只有前两步通过才创建目录。创建使用不覆盖的 `New-Item`，不带强制覆盖；目录已存在即拒绝（同第 2 步的 `path-exists`）。所有权锁的实体是「目录创建成功」这一事件本身，不是后面写的任何文件。
4. **立即写 `evidence-marker.txt`**：目录创建成功后、任何进程启动之前立即写入本轮 marker。marker 是「本轮窗口已经开过」的现场标记，失败与清理都不删除它；它写在本轮 run 目录，**不属于可复用 release**。
5. **逐层启动**：启动只接受本次 `Start-Process -PassThru` 返回的进程对象。登记内容是 PID、可执行路径、UTC 启动时间，以及内存中的该进程对象。启动抛错、进程在拿到身份前退出、或身份不完整，结果为 RED，原因 `startup-failed`。已经登记成功的进程按第 4 节清理。身份不完整时只对仍持有的那个进程对象做停止尝试，不按端口寻找替身。
6. **全部就绪后写 `ownership.json`**：所有层都通过「监听 PID 属本轮登记表 + 该层自身就绪」核验之后，才用 `FileMode.CreateNew` 写 `ownership.json`。它是**完成标记，不是锁**；已存在即失败，原因 `ownership-exists`，不截断旧内容。中途失败不写该文件。清理不删除该文件，也不删除 marker。

**续跑入口（`-Resume`）**：第 3–6 步的顺序使「预置 `ownership.json` 再走成功初始化」必然先命中 `path-exists`，故 `ownership-exists` 在全新初始化入口上**不可达**。为让它可达，同一个库另定义**唯一**可续跑入口：`Invoke-P06StartSequence -Resume`。它要求目录已存在且 marker 存在，允许继续未完成的启动；若 `ownership.json` 已存在（说明上一轮已完成）则拒绝续跑并返回 `ownership-exists`，不截断、不覆盖。因此 `P06-RES-13` 的注入缝改为 `-Resume`，**不并入 `P06-RES-01`**：并入会把固定编号从 30 条压到 29 条，与已实测核对的 30 条口径冲突，且 `path-exists` 与「已完成轮次拒绝续跑」是两件事，混在一起会丢掉后者的判据。

`-Resume` 的检查顺序与边界（2026-11-04 B1 实施后定，2026-11-05 增补 run 目录互斥，全部在公开入口可达）：

1. 路径解析：根外 `path-outside-root`、Junction 逃出 `path-escape`（沿用第 2 步）。
2. run 目录不存在 `run-missing`；目录存在但无 `evidence-marker.txt` 记 `marker-missing`。两者都**不创建目录、不写 marker、不启动任一层**。
3. **取得 run 生命周期互斥句柄**：`OpenOrCreate` + `FileShare.None` 打开 run 目录的兄弟锁文件 `<run 目录名>.run-lock.json`（初启、续跑、真实 launcher、C driver 共用同一文件与同一 holder 语义），取得后**保持打开到本轮回收结束**，不在端口预检或启动前释放。目录 + marker 存在**不等于**独占；两个续跑者、或初启与续跑之间必须在这里分出唯一持有者。初启在**建目录之前**取锁，因此续跑持锁期间初启不得创建目录。
   - 句柄已被另一存活续跑者持有：`resume-busy`，RED，不预检、不启动、不写 ownership。
   - 锁记录里的持有者身份（PID + UTC 启动时间 + 可执行路径）仍存活且相等：`lock-holder-unconfirmed`，RED，要求人工确认；不得静默接管。
   - 持有者进程已不存在，或进程身份（启动时间/路径）不相等：判为**陈旧**，允许接管，并在锁记录里记事件 `lock-stale-taken-over`；正常取得记 `lock-acquired`。两种事件必须可区分、可追溯。
   - 锁记录不可解析：`lock-holder-unconfirmed`，RED，保留现场待人工检查。
4. **持锁后判 `ownership.json`**：一轮可能在等待句柄期间完成并写出 ownership.json；持锁后必须再判一次，存在即 `ownership-exists`，防止晚到的续跑者重复启动。该判定必须发生在取得锁之后，因此初启持锁期间另一路径的续跑得到的是 `resume-busy`，而不是 `ownership-exists`。
5. **端口预检重跑**：续跑不跳过第 1 步的端口检查（窗口开过之后端口仍可能被外方占用），`port-check-failed` / `port-occupied` 语义与全新初始化一致。
6. 通过后沿用第 5–6 步：逐层启动、登记、全部就绪后用 `FileMode.CreateNew` 写 `ownership.json`；marker 不改写。结束后把 `<run 目录名>.run-lock.json` 内容改写为 `status=released`（保留原事件与持有者），文件不删除。初启、真实 launcher、C driver 的锁句柄都由调用方持有到本轮回收（STOP）完成后再释放。


## 3.6 证据绑定（1104 增补）

本节治的是「工具绿」与「这一轮真实台账」之间没有绑定。以下三条缺一，该轮不得写成 PASS。

### 3.6.1 三处身份必须相等

- `runId`（重算报告字段）= run 目录名 = HTTP 请求体的 `conversation_id`（SDK 会话标识）。
- 三者任一不等，结果 RED，原因 `identity-unbound`。该轮目录与台账原样保留，不改名、不复制到新目录冒充另一轮。
- 报告字段必须从本次进程实际产出的台账和响应里读，不得由调用脚本事后填写，也不得从旧目录复制。

### 3.6.2 冻结 manifest 完整性

manifest 必含：外层 backend jar、balance/agent jar、ext 四个 jar、tapclasses 全部 class、protobuf/otlp jar、collector 配置、schema 源、`sourceCommit`、工具链版本（pwsh、java、python）。

- 少一项即拒绝启动，原因 `freeze-incomplete`。
- 启动前逐项重算 SHA256，写 `preStartHashes`；进程退出后再算一次，写 `postRunHashes`。两次不等即 RED，原因 `freeze-mutated`。
- **比较对象是「路径集合 + 每个文件的 SHA256」，不是只比清单里已列出的条目**：新增文件、删除文件、修改文件三类任一发生都判 `freeze-mutated`。只比已有条目会漏掉「运行中向冻结目录复制一个 class」这类污染。
- 冻结目录在启动后禁止任何写入，包括懒复制 class、解压 ext、日志落盘。运行数据、数据库、日志一律写本轮 run 目录。
- `ownedDb` 是**每轮运行记录**，写入本轮 run 目录并只在该轮报告里引用；**不得固定进可复用的 release manifest**，否则复用同一 release 的后续轮次会继承上一轮的库路径。

### 3.6.3 报告字段与 UNDECIDED

`runId` 或 `adapterScope` 缺失时，该轮记 UNDECIDED，不写 PASS。`adapterScope` 必须给出取值（例如 `bank.adapter`），并以该取值证明 adapter 命中为 0；`null` 或空串不等于 0 命中，只能记 UNDECIDED。

`adapterScope` 的取值必须**来自本轮真实采集配置与代码来源**（实际接入的 adapter 包名或配置项），不得由调用脚本虚构一个名字再用「零命中」冒充通过。虚构 scope 得到的零命中只说明「没查到」，不能证明「没有 adapter 增量」。无法从本轮配置与源码确定 scope 时，记 UNDECIDED。

**adapter 增量判据（1105 外部复核后替换，不再以单个 meter scope 零命中作结论）**：`bank.native-execution` 是既有平台 meter 的 scope，不是 span scope；仅凭它零 Span 命中既可能表示无增量，也可能是 meter scope 与 span scope 不匹配。现行判据为**导出层 span scope 清单穷举 + 候选 manifest 声明的 SDK scope 允许清单**：

- 候选 manifest 必须声明 `sdkScopeInventory`（本轮执行形态下 SDK 可能产生的 span scope 全集）。
- 导出层每个 span 必须带 scope；有 span 缺 scope 记 `adapter-scope-unverified`（UNDECIDED），不得 PASS。
- 观测到任何不在允许清单内的 scope（包括 `bank.native-execution` 这类 meter scope 被当作 span scope 使用）记 `unregistered-scope`（RED）。这样「meter scope 不匹配」会显式变红，而不是被读成零增量。
- adapter 命中 = scope 等于 `adapterScope`，或落在 manifest 声明的 `adapterScopePrefix` 命名空间内（改名但同命名空间的 adapter span 仍计入）。命中大于 0 记 `adapter-increment`（RED）。
- 只有「导出层 scope 覆盖率 100% + 全部 scope 在允许清单内 + adapter 命名空间零命中」才可判 adapter 增量为 0；报告须保存 scope 清单、允许清单、未登记 scope 与判据方法（`adapterZeroProof`），供独立复核。`adapterZeroProof` 必须给出可独立复核的 `conditions`（逐条布尔值 + 依据）与 `zeroIncrementEstablished`；`bank.native-execution` 若作为 span scope 出现，必落 `unregistered-scope`（`meterScopeMismatchReasonCode`），用该显式红判区分「无增量」与「meter scope 不匹配」。

**执行输入来源冻结基准（1105 外部复核返工后替换，D 前必须）**：此前「来源绑定」只是记录摘要——给一个存在的文件传入 `role`/`path`，缺来源信息、缺预期摘要仍 PASS；实际脚本与解包 classpath 从未与冻结值核对。现行口径分「冻结」与「核对」两件事，运行时不得自证：

- **冻结（release 冻结步骤）**：调用 `Write-P06ExecutionSourceBaseline` 写出 `execution-inputs-baseline.json`，逐项固定记录 `role`、`kind`、`pathMode`、`path`（文件或来源路径）、`sourceRef`、`sourceCommit`、`sourceState`、`loading`、`digestMode`、`expectedSha256`、`sourceSha256`、`version`、`blobSha256`。literal 文件取文件 SHA-256，目录取目录聚合 digest；`git-blob-derived`（reranker 快照）取 `HEAD:<path>` 原始字节的 SHA-256；`jar-extraction-derived`（balance 解包 classpath）在冻结工作目录真实解包同一 jar 后取目录 digest，并记源 jar SHA-256；工具链记可执行文件 SHA-256 与版本串。基准自带 `baselineSha256` 自摘要。
- **一次性创建（1105 二轮复核后收紧）**：基准是 create-only。同一路径已有基准时再次冻结必须失败（固定原因码 `source-baseline-duplicate`，`FileMode.CreateNew` 写盘，不用先查后写），**不得覆盖**——否则同一 release ID 下改输入再冻结就能把标尺换成新值，之后仍然 PASS。冻结步骤同时把基准的外部锚写进 manifest 的 `executionInputsBaseline`：`path`、`baselineSha256`（基准文件字节 SHA-256）、`releaseId`、`roles`（输入集合）。`Test-P06FreezeManifest` 校验锚字段完整、基准文件存在且字节 SHA 与锚一致；缺锚或锚不全记 `freeze-incomplete`，基准字节与锚不符记 `freeze-mutated`。
- **运行时只读比对（1105 二轮复核后收紧）**：`Test-P06ExecutionSourceBinding` 接受 manifest 路径（driver 必传），按锚逐项比对基准文件字节 SHA、`releaseId` 与输入集合；任一与基准不符记 `source-baseline-anchor-mismatch`，manifest 无锚记 `source-baseline-anchor-missing`。运行侧不写基准、不改锚。
- **角色唯一（1105 二轮复核后收紧）**：同一 `role` 只对应一个输入。冻结、基准读取与本轮实际条目三处都拒绝重复角色（固定原因码 `source-role-duplicate`），不得用 role 键字典静默覆盖前一条。
- **核对（每次运行）**：C driver 只提供本轮真实加载路径、derived 输入的来源路径（源 jar / HEAD blob）与加载方式，**期望摘要只从冻结基准读取**，不在本轮重算后自证。启动前写 `source-bind.json`（pre）；STOP 回收结束后再核对一次写 `source-bind-post.json`（post），并与 pre 结果及基准逐一比对——运行中被替换、被改写或 HEAD 移动导致新快照内容变化，都必须在 post 被抓到。
- **固定原因码**（全部 RED，除注明外均不得写 PASS）：无基准 `source-baseline-missing`、基准不可读 `source-baseline-unreadable`、基准自摘要不符 `source-baseline-tampered`、基准为空 `source-baseline-empty`、二次冻结 `source-baseline-duplicate`、缺锚 `source-baseline-anchor-missing`、锚与基准不符（字节 SHA / release / 输入集合）`source-baseline-anchor-mismatch`、缺必需角色 `source-role-missing`、重复角色 `source-role-duplicate`、角色集合不一致 `source-role-set-mismatch`、缺来源信息 `source-provenance-missing`、缺预期摘要 `source-expectation-missing`、路径不符 `source-path-mismatch`、kind 不符 `source-kind-mismatch`、输入缺失 `source-binding-missing`、pre 摘要不符 `source-binding-unverified`、post 与 pre/基准不符 `source-input-mutated`、工具链版本不符 `source-toolchain-version-mismatch`；缺 post 记录记 `source-binding-post-missing`（UNDECIDED）。
- **pre 必须前移到整栈启动之前（1105 二轮复核后收紧）**：driver 在建目录取锁后，先完成派生输入（reranker 快照、balance 解包目录与 classpath、intent 配置）这些纯文件准备，再执行 manifest 锚校验与 pre 核对；**pre 非 PASS 立即阻断**：不启动任何层、不发请求、不建 db/redis 目录，写 `source-bind.json` 与 `round-result.json`（`blocked=source-preflight`、`layersStarted=0`、`requestsSent=0`），释放锁后 `exit 1`。此前 pre 排在全部层启动之后，失败也拦不住请求，属顺序缺陷。
- **锁覆盖到 post 复核与 H2 导出之后（1105 二轮复核后收紧）**：STOP 只回收自有进程，run 生命周期锁继续持有，post 复核、H2 `CSVWRITE` 导出、冻结比对与四层绑定判决全部在锁内完成后才释放（`Exit-P06RunLock` 的 `reason` 记 `round-tail:<判决>`）。续跑在这段期间进入只能得到 `resume-busy`，不会在判决未定前起第二套栈。
- 无法补证的输入在新候选 manifest 冻结；不改写旧 manifest，也不追认旧结论。

## 3.7 启动窗口资源（1104 增补；1104 审查后修订）

本节替代 1104 初稿的「端口窗口预占」表述。初稿把「启动前检查端口」写成「预占并保持句柄至整套启动完成」，与实际实现不符，属口径偏差（见 §7 第 14 条）。**现行口径只有四件事，缺一不得称启动窗口已受控**：

1. **窗口所有权锁**：锁是 run 目录的 create-only 创建本身（`New-Item` 不覆盖，已存在即拒绝）。**`ownership.json` 不是锁**，它是「全部层已就绪」的完成标记，只能在逐层启动并全部就绪后用 `FileMode.CreateNew` 写入（顺序见 §3 第 3–6 步）。锁保证「同一窗口只有一个启动者」，**不保证对操作系统端口句柄的持续占用**。
2. **启动前检查（排在建目录之前）**：整套启动前一次性只读检查本轮全部端口（collector 19319、prometheus 19321、export/ingest tap、backend、redis、agent、夹具）。任一被占即**不建目录、不写 marker、不启动任一层**，整套 `exit 1`，原因码 `port-occupied`。这一步先于建目录，与 §3 第 1 步是同一条顺序，不是另一套。检查异常不得当成空闲（沿用 §3 第 1 条）。
3. **每层真实绑定/就绪核验**：每层启动后必须同时满足「该端口的监听 PID 等于本轮登记的该层 PID」与「该层自身就绪信号」才算 READY。只看到端口 OPEN 不算就绪 —— 平台后端在 ApplicationRunner 阶段失败时会先开端口再退出；`Get-NetTCPConnection` 命中不等于应用可用；「进程存活约一秒」也不再作为就绪判据。
4. **失败时只回收自有进程**：任一层启动失败，或检查通过后窗口被外来进程抢占，只按本轮登记表（PID + 可执行路径 + `StartUtc`）回收已启动的自有进程；外来进程存活不动、不 kill、不按端口寻找替身。

**每层就绪判据表（2026-11-05 增补，`-VerifyReadiness` 正式路径按层执行）**：

| 层 | 监听归属（硬条件） | 应用就绪信号 / 真实探活（硬条件） | 超时 |
| --- | --- | --- | --- |
| `export-tap`（SDK 导出收点） | `ExportTapPort` 的监听 PID == 本层登记 PID | `GET http://127.0.0.1:<ExportTapPort>/health` 返回 200（`OtlpTraceTap` 内置健康端点，不转发下游） | 20s |
| `ingest-tap`（采集侧收点） | `IngestTapPort` 的监听 PID == 本层登记 PID | `GET http://127.0.0.1:<IngestTapPort>/health` 返回 200 | 20s |
| `collector`（otelcol） | `19319` 与 `19321` 的监听 PID 均 == 本层登记 PID | `GET http://127.0.0.1:19321/metrics` 返回 200（collector 自身 telemetry 端点） | 20s |

- 超时仍未同时满足：该层 RED，原因 `layer-not-ready`，回收已登记自有进程，不进入后续层。
- 超时内本层进程退出：RED，原因 `startup-failed`。
- 就绪核验发现声明端口由非本层 PID 持有：RED，原因 `port-occupied`，报告外来 PID，不 kill。
- 未开启 `-VerifyReadiness` 时只保留启动期 1 秒存活快检；该快检**不是就绪判据**，不得用于验收或 C 段正式轮次。C 段 driver 必须显式开启就绪核验。
- 就绪超时是调用方参数（默认 20s），不是判据本身；判据仍是「监听归属 + 应用就绪信号」。2026-11-05 实测本机 394MB `otelcol-contrib.exe` 冷加载可超过 25s：统一入口两次命中 `layer-not-ready: collector owned=0/2 log=True http=False tcp=False after 25s`，独立探针也观察到进程 >40s 无任何输出后才开始初始化。直接正控 `P06-LAUNCH-14` 因此使用 60s 预算，末层仍不监听/不就绪时照原判据 RED，不放宽判据也不改原因码。

负控（设计已定，阶段 B/C 实跑；不得只测辅助函数）：

- **检查通过后被外来进程抢占**（时序负控，注入缝为 `-AfterPrecheckAction`，在目录/marker 已建、任何层启动之前触发）：整体失败 `exit 1`；外来进程仍存活且未被 kill；已启动的自有进程全部回收；marker 保留（此时目录已建、marker 已按 §3 第 4 步写在启动前）；不写 `ownership.json`。2026-11-05 实跑结果：`P06-LAUNCH-16`，真实 java 层与假层两个变体均在就绪核验时命中 `port-occupied`（声明端口由非本层 PID 持有），外来 PID 存活、自有进程回收数 0 残余。
  - 原因码固定：**bind 前被抢占 = `port-occupied`**（本负控的两个变体都属于这一类）；**本轮进程已拉起但自身启动失败 = `startup-failed`**（`P06-LAUNCH-07`/`12` 的变体，不得与抢占合并）。
- **检查时端口已被占**：不建目录、不写 marker、不启动任一层，原因 `port-occupied`，不把 BLOCKED 写成通过。
- **某层只开端口但未就绪**（进程存活、未监听/未返回应用就绪信号）：该层 RED，原因 `layer-not-ready`，已启动的自有进程回收，不进入后续层（`P06-LAUNCH-15`）。
- **两个续跑者并发**：仅持有 run 目录 create-only 不等于互斥；第二个续跑者必须因 `<run 目录名>.run-lock.json` 句柄被占而拿到 `resume-busy`，不预检、不启动、不写 ownership（`P06-RES-15` 变体①）。
- **陈旧锁**：持有者进程已消失才允许接管，且锁记录的事件从 `lock-acquired` 变为 `lock-stale-taken-over`；记录中的持有者仍存活且身份相等时给 `lock-holder-unconfirmed`，要求人工确认，不静默抢占（`P06-RES-15` 变体②③）。
- **初启与续跑共用同一把锁（1105 外部复核后新增）**：初启持有期间，另一路径的续跑必须得到 `resume-busy`；续跑持有期间，初启必须在建目录之前被拒绝（`resume-busy`），目录内容与 marker 字节不变、不写 ownership（`P06-RES-16` 双向变体）。真实 launcher 与 C driver 同样在建目录/启动前取得该锁，并在本轮 STOP 回收完成后释放。

锁的现场记录（`<run 目录名>.run-lock.json`，位于 run 目录同级）至少包含：事件、状态（`held`/`released`）、取得 UTC、持有者 PID + UTC 启动时间 + 可执行路径 + 命令行、以及被接管时的上一持有者。**判定陈旧只看持有者进程是否真实存在及身份是否相等，不看目录/marker 是否存在，也不看锁文件时间戳单独推断**。

**能力限制（不得夸大）**：本实现没有操作系统层面的句柄交接能力（`Start-Process` 不能接收预绑定句柄），因此只能称「窗口所有权锁 + 启动前检查」。**不得宣称实现了操作系统层面的持续预占**。检查与真正 bind 之间仍存在 TOCTOU 窗口，只能靠第 3 条「每层真实绑定/就绪核验」在绑定失败时把整轮判红兜底；若日后需要严格预占，须换用支持句柄传递的启动方式并另开设计条目。
**阶段 B 验证要求**：不仅要证明辅助函数按判据返回，还要证明**正式 driver 确实执行了上述窗口检查与绑定核验，且错误传导到最终退出码**（不能由夹具提前返回 RED，也不能只在单测里调用函数）。

补充条款（沿用初稿判据，不放松）：

- **端口互斥**：`-ExportTapPort` 与 `-IngestTapPort` 取值相同即拒绝，原因 `duplicate-port`，`exit 1`。
- **部分启动回收**：任一层启动失败时，已登记成功的进程全部按登记表回收，marker 保留，不写 ownership；回收自身失败再记 `cleanup-first-error`。
- **BLOCKED 闸门**：出现任一 BLOCKED 即整体 `exit 1`；测试报告里的 BLOCKED 不计入通过，签收要求 `blocked=0` 且 `undecided=0`。

## 3.8 原因码表（1104 审查后补，供实现与用例共用）

表内每个原因码都必须在公开入口上**真实可达**；不可达的条目要么改注入缝，要么删条目，不允许留「设计里有、实现到不了」。

| 原因码 | 触发条件 | 退出语义 |
| --- | --- | --- |
| `port-check-failed` | 端口查询抛非「没有匹配对象」异常 | RED，不建目录 |
| `port-occupied` | 预检发现端口被占，或预检通过后、每层就绪核验时发现声明端口由非本层 PID 持有（含时序抢占） | RED，不建目录或整体回收自有进程 |
| `path-outside-root` | run 路径解析后不在允许根内 | RED，根外不写 |
| `path-escape` | 路径经 Junction 等 reparse point 逃出允许根 | RED，不跟随写入 |
| `parent-missing` | 目标 run 的父层不存在 | RED，不连带创建父层 |
| `path-exists` | run 目录已存在（全新初始化入口） | RED，不打开、不改写 |
| `ownership-exists` | `-Resume` 入口（含持锁后复核）遇到已存在的 `ownership.json`（上一轮已完成） | RED，拒绝续跑，不截断 |
| `run-missing` | `-Resume` 入口的 run 目录不存在 | RED，不建目录 |
| `marker-missing` | `-Resume` 入口的 run 目录缺少 `evidence-marker.txt` | RED，不写 marker、不启动 |
| `resume-busy` | run 生命周期锁 `<run 目录名>.run-lock.json` 已被另一存活持有者以独占句柄持有（续跑对续跑、续跑对初启均同码） | RED，不预检、不启动、不写 ownership、不建目录 |
| `lock-holder-unconfirmed` | 锁记录指向仍存活且身份相等的持有者，或记录不可解析（不能证明陈旧，也不得静默接管） | RED，保留现场待人工确认 |
| `lock-stale-taken-over` | 锁记录持有者进程已不存在或身份不等，判定陈旧后接管（事件，非 RED） | 记录事件，接管后继续原流程 |
| `layer-not-ready` | 层进程存活，但超时内未同时满足监听 PID 归属与应用就绪信号 | RED，回收自有进程，不进入后续层 |
| `duplicate-port` | `-ExportTapPort` 与 `-IngestTapPort` 取值相同 | RED，不建目录 |
| `startup-failed` | 本轮进程启动抛错、身份不完整，或拉起后自身启动失败并退出（非端口抢占） | RED，回收自有进程 |
| `identity-mismatch` | 清理时 PID、路径或启动时间与登记不符 | RED，整表一条都不停 |
| `cleanup-first-error` | 已核对进程的第一处停止失败 | RED，不再停后续 |
| `identity-unbound` | `runId`、目录名、`conversation_id` 三者不全等 | RED，该轮不得写 PASS |
| `adapter-scope-missing` | 未提供 `adapterScope`，或无法从真实配置与源码确定 | UNDECIDED |
| `adapter-scope-unverified` | 候选未声明 `sdkScopeInventory`，或导出层存在不带 scope 的 span（无法用 scope 清单穷举） | UNDECIDED，不得 PASS |
| `unregistered-scope` | 观测到不在声明的 SDK scope 允许清单内（含把 meter scope 当 span scope 使用） | RED，该轮不得写 PASS |
| `adapter-increment` | 本轮真实台账里 adapter 命中大于 0（含 `adapterScopePrefix` 命名空间） | RED，该轮不得写 PASS |
| `parse-error` | 读入记录声明 `parseError` 非空，或台账行 JSON 无法解析；该记录的有效 span 不得单独放行 | RED，该轮不得写 PASS |
| `source-baseline-missing` | 冻结基准文件不存在（运行侧不得自行生成基准） | RED，该轮不得写 PASS |
| `source-baseline-unreadable` | 冻结基准存在但无法解析 | RED，该轮不得写 PASS |
| `source-baseline-tampered` | 基准记录的 `baselineSha256` 与重算不符 | RED，该轮不得写 PASS |
| `source-baseline-empty` | 基准没有任何输入条目 | RED，该轮不得写 PASS |
| `source-baseline-duplicate` | 冻结入口发现同一路径已有基准（create-only，禁止覆盖） | RED，不得覆盖基准 |
| `source-baseline-anchor-missing` | manifest 无 `executionInputsBaseline` 锚或锚字段不全 | RED，该轮不得写 PASS |
| `source-baseline-anchor-mismatch` | 锚的 `baselineSha256` / `releaseId` / `roles` 与基准不符 | RED，该轮不得写 PASS |
| `source-role-missing` | 基准缺少必需角色（fixture/reranker/解包 classpath/java/python） | RED，该轮不得写 PASS |
| `source-role-duplicate` | 冻结、基准或本轮实际条目重复同一 `role`（拒绝，不覆盖） | RED，该轮不得写 PASS |
| `source-role-set-mismatch` | 本轮实际输入与基准的角色集合多一个或少一个 | RED，该轮不得写 PASS |
| `source-provenance-missing` | 条目缺来源信息（来源引用/提交/状态或 derived 来源 SHA） | RED，该轮不得写 PASS |
| `source-expectation-missing` | 条目没有冻结的预期摘要 | RED，该轮不得写 PASS |
| `source-path-mismatch` | 实际加载路径或 derived 来源路径与基准不符 | RED，该轮不得写 PASS |
| `source-kind-mismatch` | 条目 kind 与基准不符 | RED，该轮不得写 PASS |
| `source-binding-missing` | 执行输入缺失或无法核对 | RED，该轮不得写 PASS |
| `source-binding-unverified` | pre 阶段执行输入 SHA/目录 digest 与冻结值不符 | RED，该轮不得写 PASS |
| `source-input-mutated` | post 阶段输入与 pre 或基准不符（运行中被替换/改写） | RED，该轮不得写 PASS |
| `source-toolchain-version-mismatch` | java/python 版本串与基准不符 | RED，该轮不得写 PASS |
| `source-binding-post-missing` | 总判决缺少 post 复核记录 | UNDECIDED |
| `turn-failed` | 总判决时 turn 状态非 2xx 或缺失 | RED |
| `persist-failed` | 总判决时 `persistExit != 0` 或缺失 | RED |
| `cleanup-failed` | 总判决时 STOP/cleanup 判决非 PASS 或缺失 | RED |
| `port-not-owned` | 总判决时任一端口监听归属不为本层 PID | RED |
| `bind-missing` | 总判决时缺少四层绑定判决 | UNDECIDED |
| `freeze-incomplete` | manifest 少必填项（含 ext 四项、tapclasses 等） | RED，拒绝启动 |
| `freeze-mutated` | 启动前后路径集合或任一文件 SHA 不等 | RED，该轮作废 |

## 4. 停止所有权

清理函数只接受本轮登记表。

- 先逐条核对，再停止第一条。任一条 PID、路径或启动时间与登记不符，整表一条都不停，结果 RED，原因 `identity-mismatch`。
- 持有的进程对象若已退出，视为该条已经结束，不按同一 PID 再去停一个新进程。
- 核对通过后按登记顺序停止。第一处停止错误立即返回 RED，原因 `cleanup-first-error`，不再停表中后续进程。
- 停止动作只有一处，并且只接受已经核对过的进程对象及其 PID。函数不提供按端口、按进程名或按命令行模糊匹配的停止入口。
- 库内不出现删除文件的命令。旧证据目录保持原字节。

持久化记录不含进程对象。跨进程再次清理时，凭 PID、路径和启动时间三者同时一致才可以停止，这与手工栈的身份核对同型。端口占用者即使 PID 碰巧相同，出生时间或路径不一致也不停。

## 5. 负控与正控

用例正文在测试方案。实现必须让下列原因真实出现，而不是由测试桩提前返回 RED：

| 用例 | 期望原因 | 同时成立的事实 |
| --- | --- | --- |
| P06-RES-01 | `path-exists` | 预先写入的文件哈希不变，不产生 marker 或 ownership 文件 |
| P06-RES-02 | `port-occupied` | 监听子进程仍在，目标 run 路径未被创建 |
| P06-RES-03 | `startup-failed` | 已登记的本轮进程被清掉，marker 保留，外来监听仍在，不写 ownership |
| P06-RES-04 | `cleanup-first-error` | 注入的第一处停止失败后，两条本轮进程都还在，marker 哈希不变 |
| P06-RES-05 | `identity-mismatch` | 故意写错启动时间时进程仍在 |
| P06-RES-06 | `ok` | 新目录、空闲端口、本轮进程被停止，marker 与 ownership 仍在，外来监听仍在 |
| P06-RES-07 | 源码约束 | 库文本只有一处 `Stop-Process`，且没有删除命令或 `taskkill` |
| P06-RES-08 | 退出码 2 | 直接执行库文件不拉起 java、collector 或 agent |

P06-RES-02 的前置条件是：测试自己先观察到监听 PID。观察不到则该用例失败，不得把“没查到监听”记成端口空闲通过。

## 6. 原生窗口（本单元不进入）

下面是源码里能点名的组成，不是本机当前占用快照。数值未在本单元重核，因此不能据此启栈。

| 组成 | 状态 | 说明 |
| --- | --- | --- |
| 观测后端、观测界面、手工栈附带的模型、事件代理、Swarm | NOT_RUN | `restart-jiuwen-manual-stack.ps1` 有默认参数和场景枚举。本单元没有执行 start、stop 或 status |
| 平台 H2 | NOT_RUN | 该脚本把库放在 `observability/backend/data/observability`，并写明与标准栈共用。本单元未打开该库 |
| 银行 agent 与 gateway | NOT_RUN | 本基线没有已接收的 P06 启动器，不能沿旧脚本里的端口 |
| SDK export tap、collector、ingest tap | NOT_RUN | `OtlpTraceTap.java` 与 collector 配置在 `0d3b5f9` 不存在 |
| 运行前冻结 | NOT_RUN | 没有本轮 release 目录、清单或加载证明。旧的事后库存不能补成冻结 |
| 历史五轮 25 条与 18 条 | 不使用 | 两份原件保持分开，本工具合同不读取、不合并 |

配置与 profile：未选择手工栈的 `normal`、`failure`、`cancel` 或 `sample0`。端口、PID、数据目录和实际加载的制品都记为未重核。

## 7. 问题处理及跟踪记录

1. 用户本轮指定的可写区是 `D:/GitHub/closures/r37-closure70-1103-cache`。1103 计划正文写的是 `D:/GitHub/closures/r37-observation-1102-cache/closure70-1103`。本包按用户本轮路径写入，不升级、不覆盖旧缓存。
2. 切换前 W 有两份未提交进度/移交文档。已按字节复制到可写区并核对 SHA256，diff 的 SHA256 为 `0A7FBBB89564A4AAB3A19F93F7FBE94B6C6458D3CD1CEF7034DE7F5B2EA0EA7E`。归属仍是原外包工作树的未提交内容，本单元没有代为提交。核对副本后，这两份文件恢复为旧分支已提交内容，再创建新分支，避免把未提交差分带入 `0d3b5f9`。没有 stash、reset 或删除旧分支。
3. 切换前按命令行和可执行路径查看 java、node、otelcol、python、pwsh。未发现 spring-boot、otelcol、vite 或上述被拒启动器。没有读取每个进程的当前目录，因此不宣称零运行引用。看到的非运行时进程没有被停止。
4. S 的 `0ce0e55` 同时被另一个工作树的分支 `codex/r37-sp-restricted-recovery` 检出。U 的 `a62187c` 同时是 UI 主工作树 `dev-obs` 的提交。本次只在外包目录上新建分支名，没有移动那些已有分支。
5. 主线集成工作树 HEAD 已是 `8000b24431e2455d3a4d8e348eb5ac0b50e3c857`，且有其自己的未提交文件。本单元没有读取之外的操作，没有合并该 HEAD。
6. 直接工具跑了三次，前两次不签收。第一次 `direct-20261103-235131` 退出码 1：空闲端口被 `Get-NetTCPConnection` 的“没有匹配对象”错误当成 `port-check-failed`。合同已改为只有该空结果算零监听，其它查询错误仍拒绝启动。第二次 `direct-20261103-235236` 八个用例都已按判据返回，但结果序列化抛错，脚本退出码 1，不作为通过。第三次 `direct-20261103-235317` 退出码 0，用例计时 7.259 秒。详情见测试报告。
7. 收官后没有残留 `Start-Sleep -Seconds 180` 夹具进程。一次复查命中的是复查命令自己的命令行，不是夹具。
8. **审计 E1（2026-11-04，1104 增补）**：实际产证的私有脚本 `p06-attempt-c.ps1` 与 `freeze-and-start-p06.ps1` 在端口查询异常时把 `$busy` 置为 false（`catch { $busy = $false }`），等于把「查不到」当成「空闲」；`p06-attempt-c.ps1` 还只比 `CommandLine` 就按 PID 停止进程。新库修好不等于这条链修好。处置：两份私有脚本不入库、不改写；下一窗口只允许调用 `p06_run_resource.ps1` 和修订后的启动器，私有脚本产出的证据不接收。
9. **审计 E2（2026-11-04）**：冻结 manifest 在 00:28 写出，`ext-0.1.2` 与 `tapclasses` 在 00:41 和 00:46 才出现，manifest 不含 ext 四个 jar 与 tapclasses；`ownedDb` 还指向失败的首目录。处置：按 §3.6.2 重建冻结；旧冻结目录只留档，不追认。
10. **审计 E3（2026-11-04）**：`p06-own-0f11ae0-d` 的 SDK 台账 `session.id` 是 `p06-own-0f11ae0-c`，而现脚本的请求体是 `conversation_id = $RunName`，同版脚本不可能产出该组合。处置：该轮只算观察记录，按 §3.6.1 重取。
11. **审计 E4（2026-11-04）**：「五轮」跨 `0f11ae0`（`-d`）与 `4d33b80`（`r2` 到 `r5`）两个提交标签，且重算 JSON 的 `runId`、`adapterScope` 均为 null。处置：不并入任何候选，按同源同条件重跑五轮。
12. **本批（1104 文档批）**只增补设计与用例，没有改工具代码、没有启动任何栈、没有产生新的运行证据。§3.6/§3.7 与新增用例均处于「设计已定、实现未做」，P06 原生窗口继续 NOT_RUN。此条只描述该文档批时点，S1 之后的状态以第 13 条为准。
13. **用例总数口径（2026-11-04，S1 实施后补记；1104 审查后改写表述）**：**本轮统一入口合计 30 条**，其中 **10 条来自采集启动器单元**（`P06-LAUNCH-01`…`10`，定义在 `docs/tests/observability/Jiuwen-Java高码-P06采集启动器-测试方案与用例-1103.md`），其余 20 条定义在本专项用例 §3 与 §6。合计 = 既有 18 条（`P06-RES-01`…`08` + 上述 `P06-LAUNCH-01`…`10`）加 1104 新增 12 条（`P06-RES-09`…`14` + `P06-LAUNCH-11`…`13` + `P06-BIND-01`…`03`）。"27"是漏计既有基线 3 条的误记，**判据与原因码一律未变**。S1 用统一入口实跑：30/30 PASS，`failed=0`、`blocked=0`、`undecided=0`，真实退出码 0（213.515 秒，证据 `tmp/test/p06-contract/run-20261104-212401/suite-result.json`）。其中 BIND-01…03 仅拿到组件级 PASS，真实台账绑定仍 NOT_RUN，须按 §3.6 重取。此结果为**待核证据**，不因 1104 审查修订重跑。
14. **§3.7.1 口径偏差（2026-11-04，S1 实施后补记；审查后重写）**：S1 把「启动前检查端口」表述为「端口窗口预占」，并用「等价于整套失败、不部分启动」来论证。审查认定这是**口径偏差，不是实现等价**：`Start-Process` 无法接收预绑定句柄，S1 实际只做了「整套启动前一次性只读检查」，既未保持句柄，也不构成操作系统层面的持续预占。处置：§3.7 改为「窗口所有权锁 + 启动前检查 + 每层真实绑定/就绪核验 + 失败只回收自有进程」四件事，并补抢占负控与能力限制。**S1 的 30/30 保留为待核证据，不因此重跑**；判据升级与负控实现放到阶段 B。
15. **LAUNCH-11 的证据形态（2026-11-04，S1 实施后补记）**：以"**未创建栈 run 目录**（`stackDirs` 为空）+ 子套件 `blocked` 命中 `LAUNCH-06`、`07`、`12`"为证，**未逐进程枚举 java/otelcol**。本轮红跑实际 `blocked=4`（`LAUNCH-05`、`06`、`07`、`12`）：`06/07/12` 是判据要求的"不建目录、不启动"三条，`05` 为同源端口前置用例，一并 blocked 属正常扩展，不改判据。绿跑 `exit 0`、`blocked=0`、`stackDirs` 非空。
16. **审查后修订（2026-11-04，阶段 A 文档修正）**：按外部审查补齐三处证据约束 —— ① 冻结完整性比较必须比**路径集合 + 每个文件 SHA256**，新增/删除/修改都判 `freeze-mutated`；② `ownedDb` 只属每轮运行记录，**不得固定进可复用 release manifest**；③ `adapterScope` 必须来自本轮真实采集配置与代码来源，虚构 scope 的「零命中」不算通过，只能记 UNDECIDED。同时明确阶段 B 的验证要求：不仅测辅助函数，还要证明**正式 driver 确实执行绑定检查、错误传导到最终退出码**。本阶段只改文档，未改实现、未起栈、未重跑 S1；S1 的 30/30 仍为待核证据，BIND-01…03 真实台账绑定仍 NOT_RUN。
17. **复核返修（2026-11-04，独立复核后）**：§3 与 §3.7 曾并存两套顺序（§3 写「建目录 → 启动 → 最后写 `ownership.json`」，§3.7 写「先取得所有权、`ownership.json` 属于锁」），使 `P06-RES-13` 的 `ownership-exists` 在全新初始化入口上不可达。处置：§3 改为唯一六步真实顺序（端口预检 → 路径校验 → 建目录（锁） → 立即写 marker → 逐层启动 → 全部就绪后写 `ownership.json`），§3.7 第 1、2 条同步改写并删掉「先」与「`ownership.json` 属于锁」；`ownership.json` 明确为**完成标记不是锁**。`RES-13` 选定「另定义唯一可续跑入口 `-Resume`」而非并入 `RES-01`：并入会把 30 条压到 29 条，且「已完成轮次拒绝续跑」与「新建目录已存在」是两条不同判据。新增 §3.8 原因码表，补齐 `path-outside-root`、`path-escape`、`parent-missing`、`ownership-exists`、`adapter-increment` 等缺项，并要求每个原因码在公开入口真实可达。marker 写入时点定为「目录创建成功后、任何进程启动之前」，且明确不进可复用 release。
18. **B1 实施（2026-11-04）**：`-Resume` 只在 `Invoke-P06StartSequence` 上实现，未另建私有入口；检查顺序为「路径解析 → `ownership.json` 先判 → run 目录 → marker → 端口预检重跑 → 逐层启动 → 写 `ownership.json`」，新增原因码 `run-missing`、`marker-missing` 已写入 §3.8。实现前先跑 RES 套件，`P06-RES-13` 在缺少 `-Resume` 参数时整轮 `exit 1`（harness 报 `A parameter cannot be found that matches parameter name 'Resume'`）；实现后 RES-13 经公开入口返回 `ownership-exists`，14/14 PASS、`exit 0`（证据 `tmp/test/p06-b1-pre/direct-20261104-232842/direct-result.json` 与 `tmp/test/p06-b1-post/direct-20261104-233015/direct-result.json`）。其余 13 条判据与编号未动。
19. **B2 接线（2026-11-04）**：绑定检查不再只由辅助函数单测覆盖。`Invoke-P06SpanLayerLaunch` 新增 `-VerifyBinding`（默认关，既有 12 条 LAUNCH 判据不受影响），在**全部层启动之后、写 `ownership.json` 之前**调用 `Invoke-P06BindingCheck`；非 PASS 判决**原样透传**（`RED` 或 `UNDECIDED`，不改写成 PASS），并先 `Invoke-P06OwnedCleanup` 回收自有进程，不写 `ownership.json`，不接受本轮。`test/observability/p06_bind_driver.ps1` 作为进程级负控：`identity-unbound` 得 `RED`、`adapter-scope-missing` 得 `UNDECIDED`，两者 `exit 1`，`ownershipWritten=False`，`ownedAliveAfterCleanup=0`（证据 `tmp/test/p06-b2/driver-identity-unbound-*/call-chain.json`、`tmp/test/p06-b2/driver-adapter-scope-missing-*/call-chain.json`）。接线后统一入口复跑仍 30/30 PASS、`exit 0`（`run-20261104-235005`，270.545 秒）。
20. **B3 端口抢占负控升级（2026-11-04）**：`P06-LAUNCH-11` 原先用同进程 `TcpListener` 占 19319，只能证明端口被别人持有，**不能证明「外来进程存活不被 kill」**。改为启动**独立 pwsh 进程**占 19319，再跑红轮；判据固定为「红轮 `exit 1`、命中 `LAUNCH-06/07` 等 blocked、未创建栈 run 目录、外来 PID 存活」。实跑 `foreignPid=24784`、`foreignAlive=True`、`redExit=1`、`blockedIds=P06-LAUNCH-05,06,07,12`、`stackDirs=` 空（`tmp/test/p06-b3-gate/direct-20261104-234827`）。该变体属**预检前被占**（`port-occupied`）；**进程已拉起但自身启动失败**的 `startup-failed` 变体由 `P06-LAUNCH-12` 覆盖（`records=1`、`aliveAfter=0`），两者不合并为一个原因码。
21. **缺口 1 闭合（2026-11-05，存活≠就绪）**：原实现每层只做约 1 秒存活检查，不能满足「监听 PID 归属 + 应用就绪信号」。处置：§3.7 增加「每层就绪判据表」，`Invoke-P06SpanLayerLaunch` 新增 `-VerifyReadiness` 与 `-ReadinessTimeoutSeconds`；就绪循环同时校验「声明端口监听 PID == 本层登记 PID」「层自身应用信号」——两个 tap 用新增的 `GET /health` 200（`OtlpTraceTap.java` 内置、不转发下游），collector 用 `19321/metrics` 200，超时给出 `layer-not-ready`。负控 `P06-LAUNCH-15`（进程存活、始终不监听）得 `layer-not-ready`、自有进程回收、无 ownership；正控 `P06-LAUNCH-14` 真实 java ×2 + 真实 otelcol 三层 READY、`records=3`、清理后 0 残余。未开启 `-VerifyReadiness` 时保留的 1 秒快检仅为启动期快检，**不再称就绪**，C 段 driver 必须开启。
22. **缺口 2 闭合（2026-11-05，预检后时序抢占）**：原负控只证明「启动前已占用」。处置：`Invoke-P06SpanLayerLaunch` 新增 `-AfterPrecheckAction` 注入缝，在目录/marker 已建、任何层启动之前触发；`P06-LAUNCH-16` 两个变体均先通过预检再让独立 pwsh 进程占住声明端口——①真实 java 层（export 已 READY）在 ingest 端口看到外来 PID → `port-occupied`，`records>=2`、自有进程 0 残余；②假层存活但端口被外来持有 → `port-occupied`、报告外来 PID。两变体均满足：整体 RED、外来进程存活未被 kill、自有进程全部回收、marker 保留、不写 `ownership.json`。原因码按「bind 前被抢占 = `port-occupied`；本轮进程自身启动失败 = `startup-failed`」固定，不合并（后者由 `LAUNCH-07/12` 覆盖）。
23. **缺口 3 闭合（2026-11-05，`-Resume` 并发互斥与陈旧锁）**：原实现仅凭「目录 + marker 存在」就认为独占，两个续跑者可能同时通过。处置：`-Resume` 在第 3 步之后以 `OpenOrCreate + FileShare.None` 取得 `resume-lock.json` 独占句柄并**持到本轮结束**；持锁后复核 `ownership.json`（防晚到续跑者重复启动）再重跑端口预检。锁记录含事件、状态、取得 UTC、持有者 PID + UTC 启动时间 + 可执行路径 + 命令行；判定陈旧只看持有者进程是否真实存在及身份是否相等。原因码新增 `resume-busy`、`lock-holder-unconfirmed`，事件新增 `lock-acquired`、`lock-stale-taken-over`，全部写入 §3.8/§3.7。负控 `P06-RES-15`：①独立子进程第二续跑者被 `resume-busy` 拒绝；②持有者已退出 → `lock-stale-taken-over` 接管并成功写 ownership；③记录指向存活且身份相等的持有者 → `lock-holder-unconfirmed`、拒绝启动、锁字节不变。**总数口径**：统一入口由 30 增至 **34**（新增 `P06-LAUNCH-14`、`15`、`16`、`P06-RES-15`）；第 13 条的 30 条是 S1 历史口径，判据与编号未改，仅追加。
24. **来源冻结门返工（2026-11-05，主线独立复测后；只改第五项）**：原「来源绑定」只是记录摘要——给一个存在的文件传 `role`/`path`，缺来源信息、缺预期摘要仍 PASS，脚本与解包 classpath 从未与冻结值核对。处置：`Write-P06ExecutionSourceBaseline` 改为 **freeze-only** 冻结基准（逐项 `role`/`kind`/`pathMode`/`path`/`sourceRef`/`sourceCommit`/`sourceState`/`loading`/`digestMode`/`expectedSha256`/`sourceSha256`/`version`/`blobSha256`，并带自摘要 `baselineSha256`）；`Test-P06ExecutionSourceBinding` 的 pre/post 两阶段**只读基准核对**，新增固定原因码 `source-baseline-missing`/`source-baseline-unreadable`/`source-baseline-tampered`/`source-baseline-empty`/`source-role-missing`/`source-role-set-mismatch`/`source-provenance-missing`/`source-expectation-missing`/`source-path-mismatch`/`source-kind-mismatch`/`source-input-mutated`/`source-toolchain-version-mismatch`，缺 post 记录 `source-binding-post-missing`（UNDECIDED）。C driver 新增 `-SourceBaselinePath`（manifest `executionInputsBaseline` 回退，缺失即 `source-baseline-missing`，**运行侧不生成基准**），STOP 回收后执行 post，结果写 `sourceBindPost`，证据复制 `source-bind-post.json`；reranker 快照改用原始 blob 字节写入，冻结与运行字节一致；总判决新增 `source-binding-post` 阻断门。`adapterZeroProof` 增加可独立复核的 `conditions` 与 `zeroIncrementEstablished`，`bank.native-execution` 作为 span scope 出现必落 `unregistered-scope`，以区分「无增量」与「meter scope 不匹配」。负控新增 BIND-08…12、ROUND-11…12（BIND-07 重写）。统一入口由 49 增至 **56 条**，实跑 **56/56 PASS、`failed=0`、`blocked=0`、`undecided=0`、真实退出码 0（165.607 秒）**，证据 `tmp/test/p06-contract/run-20261105-143650/suite-result.json`，分套件 RES 16、LAUNCH 15、BIND 12、ROUND 12、GATE 1；`p06_suite_runner_test.ps1` 的 SUITE-01/02 仍 `exit 0`（`tmp/test/p06-suite-runner/direct-20261105-143400`）。真实 C 段单轮、新候选基准冻结、真实 `source-bind.json` 落盘均 **NOT_RUN**；未改旧 release、旧 manifest，未追认旧结论。
25. **外部复核四项缺陷补齐（2026-11-05）**：① 单轮总判决改为 `Get-P06RoundVerdict` 逐门阻断（turn 非 2xx / `persistExit!=0` / `cleanup!=PASS` / 端口归属 / 就绪 / 来源绑定 / 冻结 / 绑定），首个非 PASS 门原样传导原因码，补 `P06-ROUND-01`…`10` 负控；② 四层读入对同记录非空 `parseError` 固定判 `RED/parse-error`，不再「有效 span + 解析错误」放行（`P06-BIND-04`）；③ 统一 suite 把子套件非零退出计入 `failed` 并新增 `LAUNCH-EXIT`（`P06-SUITE-02` 以假 repo `exit 7` 证明）；④ run 生命周期锁统一为兄弟文件 `<run 目录名>.run-lock.json`，初启（建目录前）、续跑、真实 launcher、C driver 共用同一文件与 holder 语义，持锁到本轮回收结束，补 `P06-RES-16` 双向负控（初启持锁时 `-Resume` 得 `resume-busy`；续跑持锁时初启不得建目录）。同批：adapter 增量改由「导出层 scope 穷举 + manifest `sdkScopeInventory` 允许清单」判定（`unregistered-scope`/`adapter-scope-unverified`），C driver 增加 `source-bind.json` 执行输入来源绑定（缺失 `source-binding-missing`、不符 `source-binding-unverified`）。统一入口由 34 增至 **49 条**（新增 ROUND 10、BIND-04…07 四条、RES-16；GATE 不变），最终实跑 49/49 PASS、`exit 0`（417.961 秒，`run-20261105-113043`）；三次红跑（48/50；47/51 且真实 `exit 1`；LAUNCH 被夹具中止）原样保留，未改判据。就绪预算 25s→60s、夹具发布端口等待 10s→45s 仅属等待预算，判据与原因码未变（依据见测试用例 §7）。D 段（新候选冻结、真实单轮、来源绑定实跑）仍 NOT_RUN。
26. **二轮复核四处残余缺口闭合（2026-11-05，主线第二轮复核对 P06）**：复核结论为「新增负控有效（BIND 12/12、ROUND 12/12，各 exit 0），但冻结入口、启动前阻断及锁边界仍有缺口」。处置逐条：① **基准可被同 release 覆盖**：`Write-P06ExecutionSourceBaseline` 改 create-only（`FileMode.CreateNew`，已存在即 `source-baseline-duplicate`，绝不覆盖），冻结步骤把 `executionInputsBaseline`（`path`/`baselineSha256` 基准字节 SHA/`releaseId`/`roles` 输入集合）写进 manifest；`Test-P06FreezeManifest` 校验锚完整与基准字节一致（缺锚 `freeze-incomplete`、字节不符 `freeze-mutated`）；`Test-P06ExecutionSourceBinding` 新增 `-ManifestPath`/`-ExpectedReleaseId`，运行时只读比对锚（不符 `source-baseline-anchor-mismatch`、无锚 `source-baseline-anchor-missing`）。② **pre 在整栈启动之后**：driver 把 reranker 快照、balance 解包与 classpath、intent 配置等纯文件准备提到启动前，pre 核验（连同锚校验）前移到任何 `Start-Owned` 之前；pre 非 PASS 立即写 `round-result.json`（`blocked=source-preflight`、`layersStarted=0`、`requestsSent=0`）、释放锁、`exit 1`，不建 db/redis、不发请求。③ **STOP 后先放锁**：新增 `Invoke-P06RoundTail`，post 复核、H2 `CSVWRITE` 导出、冻结比对、四层绑定与判决全部在 run 生命周期锁内完成，`Exit-P06RunLock` 的 reason 记 `round-tail:<判决>`，锁释放对重复调用幂等（`Stream` 置空）。④ **重复 role 被字典覆盖**：冻结、基准、本轮实际条目三处统一拒绝重复 `role`（固定原因码 `source-role-duplicate`），`$actualByRole` 不再静默覆盖。负控新增 `P06-BIND-13`（二次冻结失败且基准字节不变）、`P06-BIND-14`（锚的 SHA/release/roles 三类不符 + 无锚 + 运行 release 不符）、`P06-BIND-15`（冻结/基准/实际三处重复 role）、`P06-BIND-16`（pre 失败零层启动零请求的真实 driver 负控）、`P06-ROUND-13`（tail 期间续跑必得 `resume-busy`、tail 后锁已释放）。统一入口由 56 增至 **61 条**，实跑 **61/61 PASS、`failed=0`、`blocked=0`、`undecided=0`、真实退出码 0（230.975 秒）**，证据 `tmp/test/p06-contract/run-20261105-162653/suite-result.json`，分套件 RES 16、LAUNCH 15、BIND 16、ROUND 13、GATE 1。真实 C 段单轮、新候选基准冻结、真实 `source-bind.json` 落盘仍 **NOT_RUN**；未改旧 release/manifest，未动他人改动。

## 8. 文档自检

`python scripts/observability/table_pipe_audit.py` 退出码 0（1104 本批改完后实测，合计真缺陷行 0）。S1/S2 回写第 13–15 条后重跑，2026-11-04 实测退出码 0，真缺陷行 0。1104 审查后阶段 A 修订 §3.6/§3.7/§7，复核返修再改 §3（唯一顺序）、§3.7、§3.8、§7 第 13/17 条，需重跑本检查，结果见返修批末次实测。2026-11-05 三缺口批与外部复核批修订 §3/§3.6.3/§3.7/§3.8 并新增 §7 第 21–25 条后重跑：退出码 0（`python scripts/observability/table_pipe_audit.py`，合计真缺陷行 0，本批实测）。2026-11-05 二轮复核四处残余缺口批再改 §3.6.3/§3.8 并新增 §7 第 26 条后重跑：退出码 0（同一命令，合计真缺陷行 0，本批实测）。
