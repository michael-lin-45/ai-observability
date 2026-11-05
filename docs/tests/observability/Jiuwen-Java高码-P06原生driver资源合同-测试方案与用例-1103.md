# P06 原生 driver 资源合同：测试方案与用例（1103）

对应设计：`docs/specs/observability/Jiuwen-Java高码-P06原生driver资源合同-开发设计-1103.md`。

本文件只覆盖 P06-DRV-RES-1103。不新增正式 94 分母，不重跑已接收的 Span 对账 Python，不读取历史 25 条或 18 条五轮原件。

## 1. 范围与非范围

测的是 `test/observability/p06_run_resource.ps1` 的目录创建、端口拒绝、进程登记和清理。夹具只启动本测试自己持有的 `pwsh` 睡眠进程和回环监听，用来制造占用、失败和出生时间不符。夹具最后仍用同一合同回收自己登记过的进程。

不测四层 Span 是否一致，不测 HTTP 状态，不启动 `restart-jiuwen-manual-stack.ps1`。

## 2. 执行方式

```powershell
pwsh -NoProfile -File test/observability/p06_run_resource_test.ps1
```

工作目录是 W 根 `D:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102`。每次运行在 `D:/GitHub/closures/r37-closure70-1103-cache/p06-res-1103/` 下新建一个时间戳目录。目录已存在则测试本身失败，不删除旧目录。

判定：

- 库函数返回的 `Verdict` 为 `RED` 或 `PASS`，原因字符串与下表一致。
- 测试进程退出码 0 表示八个用例的断言都成立。退出码非 0 表示合同没有按判据失败或正控失败。
- 负控用例的“通过”是指合同真实返回 RED，并且文件字节或外来进程状态符合下表。合同若返回 PASS，该用例失败。

## 3. 用例

| ID | 操作 | 可失败判据 |
| --- | --- | --- |
| P06-RES-01 | 先写入 `keep.txt`，再对同一路径调用初始化 | `path-exists`；`keep.txt` 的 SHA256 不变；目录中不出现 marker 或 `ownership.json` |
| P06-RES-02 | 子进程监听回环端口后，把该端口和尚未存在的 run 路径交给初始化 | `port-occupied`；占用 PID 仍存活；run 路径不存在。测试若看不到监听，本用例失败，不能记通过 |
| P06-RES-03 | 第一个启动器拉起睡眠进程，第二个启动器抛错 | `startup-failed`；已登记睡眠进程被合同停止；marker 仍在；不写 `ownership.json`；同场外来监听仍存活 |
| P06-RES-04 | 两个已登记睡眠进程，停止动作第一次调用就抛错 | `cleanup-first-error`；两个进程都仍存活；marker 的 SHA256 不变 |
| P06-RES-05 | 登记表里的启动时间被换成假值 | `identity-mismatch`；真实进程仍存活 |
| P06-RES-06 | 空闲端口、新目录、一个睡眠进程，然后按登记清理 | `ok`；该进程已退出；marker 与 `ownership.json` 仍在；外来监听仍存活 |
| P06-RES-07 | 读取库源码 | `Stop-Process` 恰好一处；源码不含 `Remove-Item`、`taskkill`、`Clear-Content`；监听结果与 `Stop-Process` 不出现在同一段近邻文本 |
| P06-RES-08 | `pwsh -File` 直接执行库 | 退出码 2；输出说明它是库。不作为启动栈的入口 |

## 4. 证据

测试把控制台原文写到当次时间戳目录的 `console.txt`，并把每条用例的判据写到 `direct-result.json`。报告只引用该次目录、退出码和墙钟。不把旧目录里的文件算进本次结果。

## 5. 回归与原生

直接回归就是本节命令。P06 Python 对账、后台 Java、S、U 和手工栈都不在本用例的必跑集合里，因为它们的源和依赖没有被本改动修改。

原生四层采集、冻结启动和正式案保持 NOT_RUN。跳过条件：本基线没有 tap 源码和 collector 配置，且本单元禁止在资源合同通过之前启栈。合同通过后仍要另做运行前冻结，不能用本次工具绿代替原生。

## 6. 1104 增补用例（RES-09 到 RES-14、LAUNCH-11 到 LAUNCH-13、BIND-01 到 BIND-03）

对应设计 §3.6 与 §3.7。增补用例与 §3 的八条同为固定编号，编号一经发布不再复用。第一条“触发方式与注入缝”必须真实执行到被测分支，不得由夹具提前返回 RED。

| ID | 触发方式与注入缝 | 期望原因码 | 必须同时成立的不变量 |
| --- | --- | --- | --- |
| P06-RES-09 | 在当前会话遮蔽 `Get-NetTCPConnection`，抛一个非“没有匹配对象”的异常，再调用初始化 | `port-check-failed` | run 目录未创建；marker 与 `ownership.json` 都不存在；没有进程被停止；同场外来监听仍存活 |
| P06-RES-10 | `-RunDirectory` 指向 AllowedRoot 之外的真实路径 | `path-outside-root` | 根外路径未被创建；根内无新写入；没有启动动作 |
| P06-RES-11 | 在根内建 Junction 指向根外，把 `-RunDirectory` 指到 Junction 的子路径 | `path-escape` | 不跟随 Junction 写入；根外 SHA 不变；run 目录未创建 |
| P06-RES-12 | AllowedRoot 已存在，但目标 run 的父层不存在 | `parent-missing` | 不连带创建父层；不产生任何文件；没有启动动作 |
| P06-RES-13 | 先走一次成功初始化，令目录、marker 与 `ownership.json` 齐备并记下 `ownership.json` 的字节 SHA，再以 `-Resume` 进入同一目录；同一用例另覆盖「目录不存在 → `run-missing`」「有目录无 marker → `marker-missing`」「marker 齐备无 ownership → 续跑成功」 | `ownership-exists`（另两码固定为 `run-missing`、`marker-missing`） | 旧 `ownership.json` 字节 SHA 不变；marker 保留；拒绝续跑且不截断；不启动新进程；`run-missing` 不建目录、`marker-missing` 不写 `ownership.json`；续跑成功时端口预检重跑且写 `ownership.json` |
| P06-RES-14 | 登记两条睡眠进程，篡改第二条的启动时间，调用清理 | `identity-mismatch` | 两条进程都存活；marker 的 SHA256 不变；`ownership.json` 不被改写 |
| P06-LAUNCH-11 | 先让外来进程占住 19319，再运行启动器测试套件 | 套件整体 `exit 1`，且报告 `blocked` 大于 0 | 不启动 agent 与 collector；不创建 run 目录；不把 BLOCKED 写成通过 |
| P06-LAUNCH-12 | 两个变体：① 遮蔽第二层的启动动作，令其抛错，第一层已成功启动；② 启动前检查通过后、第二层 bind **之前**由外来进程抢占该端口 | ① `startup-failed`；② `port-occupied`（单一原因码；若本轮进程已拉起之后才自身启动失败，属变体①，不得在变体②里写成「或」） | 第一层与已启动的辅助进程全部退出；外来进程仍存活且未被 kill；marker 保留；不写 `ownership.json` |
| P06-LAUNCH-13 | `-ExportTapPort` 与 `-IngestTapPort` 传同一个值 | `duplicate-port` | 不创建目录；不启动任何进程；无 marker |
| P06-BIND-01 | 构造一份台账，其 `session.id` 与 run 目录名不同，交给重算 | `identity-unbound` | 报告不写 PASS；目录不改名；不把旧台账复制进新目录 |
| P06-BIND-02 | 两个变体：① 不传 `adapterScope`；② 传 `bank.adapter` 并注入一条 adapter span | ① UNDECIDED，原因 `adapter-scope-missing`；② RED，原因 `adapter-increment` | 命中数必须来自本次真实台账；空 `hits` 列表不等于 0 命中；变体①按「用例 PASS」计，不计入整套 `undecided` |
| P06-BIND-03 | 分别做两次：删掉 manifest 里的 ext 一项；运行中向冻结目录复制一个 class | 前者 `freeze-incomplete` 且不启动；后者 `freeze-mutated` | `postRunHashes` 与 `preStartHashes` 不等即 RED；冻结目录启动后不新增任何文件 |

判定补充：

- 签收要求 `failed=0`、`blocked=0`、`undecided=0`，三项都要写进 `direct-result.json` 与启动器报告。
- **undecided 分离规则（与 P05 用例 §3、P10 用例 §3 同口径）**：预期结果为 RED 或 UNDECIDED 的负控（含 `P06-BIND-02` 变体①、`P06-RES-09`…`14`、`P06-LAUNCH-11`…`13`），只要真实返回了预期结果且不变量成立，就按「**用例 PASS**」计，**不计入整套 `undecided`**。整套 `undecided` 只统计「正控应 PASS 却无定论」的用例。否则 `BIND-02` 变体①的预期 UNDECIDED 会让 `undecided=0` 这道门永远过不去。
- BIND-01 到 BIND-03 不产生新的正式 94 分母；它们只决定某一轮能不能写成 PASS。
- **用例总数口径**：本轮统一入口合计 30 条 = 既有 18（`P06-RES-01`…`08` + `P06-LAUNCH-01`…`10`）+ 新增 12（`P06-RES-09`…`14` + `P06-LAUNCH-11`…`13` + `P06-BIND-01`…`03`）。此前"27"为误记，判据与原因码不变。**2026-11-05 再增 4 条（`P06-RES-15`、`P06-LAUNCH-14`…`16`），统一入口合计 34 条**，见 §6.1。其中 `P06-LAUNCH-01`…`10` 定义在另一单元 `docs/tests/observability/Jiuwen-Java高码-P06采集启动器-测试方案与用例-1103.md`，本文件只定义 `LAUNCH-11`…`13`；两文件由同一统一入口串跑，编号全局唯一、不复用。
- **marker 写入时点**：`evidence-marker.txt` 在目录创建成功后、任何进程启动之前写入（见设计 §3 第 4 步）。因此「预检被占」这类不建目录的用例要求「无 marker」，而「已建目录后失败」的用例要求「marker 保留」。marker 属本轮 run 目录，**不进可复用 release**。
- **§3.7 现行口径**：启动窗口只按四件事判 —— 窗口所有权锁、启动前一次性检查全部端口、每层真实绑定/就绪核验（监听 PID 属本轮登记表且该层自身就绪）、失败时只回收自有进程。任一被占即不建目录、不启动任一层，整套 `exit 1`，原因码 `port-occupied`。**不再使用「端口窗口预占」表述，也不得宣称实现了操作系统层面的持续预占**（`Start-Process` 无句柄交接能力）。
- **LAUNCH-11 证据形态**：以"未创建栈 run 目录 + 子套件 `blocked` 命中 `LAUNCH-06`、`07`、`12`"为证，不逐进程枚举 java/otelcol；本轮红跑实际 `blocked=4`（含 `LAUNCH-05`、`12`），不改判据。
- **证据绑定补充**：冻结完整性比较对象是**路径集合 + 每个文件 SHA256**（新增、删除、修改都判 `freeze-mutated`）；`ownedDb` 只进本轮运行记录，不进可复用 release manifest；`adapterScope` 必须来自本轮真实采集配置与代码来源，虚构 scope 的「零命中」不算通过，只能记 UNDECIDED。
- **阶段 B 验证要求**：本批用例不仅测辅助函数，还必须证明**正式 driver 确实执行绑定与窗口检查、错误传导到最终退出码**。

## 6.1 2026-11-05 增补（三个合同缺口：就绪判据、时序抢占、续跑互斥与陈旧锁）

对应设计 §3 第 7 步（`-Resume` 互斥）、§3.7 每层就绪判据表与 §3.8 原因码表。三条缺口各有明确「原来哪里不够」，用例按缺口的失败面设计，不测辅助函数返回值的形状。

| ID | 补的缺口 | 触发方式与注入缝 | 期望原因码 | 必须同时成立的不变量 |
| --- | --- | --- | --- | --- |
| P06-LAUNCH-14 | 存活不等于就绪（正控） | 真实 `java` × 2（export-tap / ingest-tap）+ 真实 `otelcol`，`-VerifyReadiness`，就绪超时 60s（判据不变；2026-11-05 两次 25s 预算下命中 `layer-not-ready`，见 §7） | 全部 `PASS` | 每层 READY 必须同时满足「监听 PID == 本层登记 PID」与「应用就绪信号」（tap `/health` 200、collector `19321/metrics` 200）；登记进程数 3；清理 PASS、存活残留 0；写 `ownership.json` |
| P06-LAUNCH-15 | 存活不等于就绪（负控） | 假层（`pwsh` 睡眠 180s，不监听、不响应），就绪超时压到 3s | `layer-not-ready` | 进程存活但未同时满足监听归属与就绪信号即 RED；不进入后续层；已登记自有进程回收；marker 保留；不写 `ownership.json` |
| P06-LAUNCH-16 | 预检通过后被外来进程抢占（时序负控） | `-AfterPrecheckAction` 在目录/marker 已建、任何层启动之前注入外来占位进程。变体①真实 java 层 + 外来占 ingest 端口；变体②假层 + 外来占 export 端口 | `port-occupied`（两变体同码；bind 前被抢占一律 `port-occupied`） | 整体失败 `exit 1`；外来进程仍存活且未被 kill；已登记自有进程全部回收（残留 0）；marker 保留；不写 `ownership.json`；变体②`Owners` 必须含外来 PID |
| P06-RES-15 | `-Resume` 并发互斥 + 陈旧锁 | 三个变体：① 父进程以 `FileShare.None` 持有 `<run 目录名>.run-lock.json`，子进程 `-Resume`；② 锁记录指向已消失的持有者；③ 锁记录指向仍存活且身份相等的持有者 | ① `resume-busy`；② PASS 且事件 `lock-stale-taken-over`；③ `lock-holder-unconfirmed` | ①不预检、不启动、不写 ownership；②接管后可正常续跑并写 `ownership.json`，锁被改写为 `status=released`；③RED、不写 ownership、锁字节不变、夹具进程随后由测试停止 |

判定补充：

- **就绪判据不再接受「进程存活约一秒」**：`-VerifyReadiness` 为正式路径（C 段 driver 必须开启），未开启时保留的 1 秒快检只用于早期回归，**不得用于验收或 C 段正式轮次**。
- **陈旧判定只看持有者进程**：持有者 PID + UTC 启动时间 + 可执行路径三项比对；目录与 marker 是否存在**不参与**陈旧判定，也不作为「可以续跑」的推断依据。判陈旧才允许接管，且必须记 `lock-stale-taken-over`；正常取得记 `lock-acquired`；两者可区分、可追溯。
- **拒绝对外可见**：变体③的 `lock-holder-unconfirmed` 要求人工确认，不静默抢占；锁文件原字节保留，供事后核对。
- **本批四条不改变 §6 的 undecided 分离规则**：四条都是「预期 RED 或预期接管成功但有明确事件」的负控/正控，真实返回预期结果且不变量成立即计「用例 PASS」。

## 6.2 2026-11-05 外部复核四项缺陷与来源冻结门返工的补充用例

对应设计 §3.6.3（adapter scope 判据与来源冻结基准）、§3 第 3–4 步（生命周期锁）、§3.8 原因码表。四项缺陷分别有独立负控；来源冻结门返工（第五项）要求「运行时与冻结基准核对」，因此 BIND-07 重写并新增 BIND-08…12、ROUND-11…12。二轮复核（冻结入口、启动前阻断、锁边界、重复角色）新增 BIND-13…16 与 ROUND-13。

| ID | 缺陷 | 触发方式与注入缝 | 期望 | 不变量 |
| --- | --- | --- | --- | --- |
| P06-ROUND-01 | 总判决正控 | 离线构造全 PASS 的比较项 | PASS/`ok` | 全 PASS 不得被降级 |
| P06-ROUND-02 | 总判决不传导 turn 失败 | turn HTTP 503，其余全 PASS | RED/`turn-failed` | 不得落 PASS |
| P06-ROUND-03 | 总判决不传导落库失败 | `persistExit=1`，其余全 PASS | RED/`persist-failed` | 不得落 PASS |
| P06-ROUND-04 | 总判决不传导回收失败 | cleanup RED（如 `identity-mismatch`），其余全 PASS | RED/`cleanup-failed` | 不得落 PASS |
| P06-ROUND-05 | 四层判决不传导 | bind RED/`identity-unbound`，其余全 PASS | RED/`identity-unbound` | 四层原因码原样传导 |
| P06-ROUND-06 | 就绪判决不传导 | 某层 readiness 非 PASS | RED/`layer-not-ready` | 不得落 PASS |
| P06-ROUND-07 | 冻结判决不传导 | freeze RED | RED/冻结原因码 | 不得落 PASS |
| P06-ROUND-08 | 来源绑定不传导 | `sourceBind` RED | RED/`source-binding-unverified` | 不得落 PASS |
| P06-ROUND-09 | 端口归属不传导 | 任一声明端口 `allOwned=false` | RED/`port-not-owned` | 不得落 PASS |
| P06-ROUND-10 | UNDECIDED 不得塌成 PASS | bind UNDECIDED | UNDECIDED/原原因码 | 不得写 PASS |
| P06-BIND-04 | 读入丢 `parseError` | 同一记录含有效 span + 非空 `parseError`；另跑绿控 | RED/`parse-error`；绿控 PASS | 有效 span 不得单独放行 |
| P06-BIND-05 | meter scope 零命中冒充无增量 | 台账 scope 为 `bank.native-execution`（非 span 允许清单） | RED/`unregistered-scope` | 报告含未登记 scope，说明不是零增量 |
| P06-BIND-06 | 无声明允许清单 | 绿台账但 `AllowedScopes=@()` | UNDECIDED/`adapter-scope-unverified` | 旧零命中口径不得 PASS |
| P06-BIND-07 | 执行输入与冻结基准一致（正控） | 冻结一次基准（含 fixture 文件、HEAD reranker 快照、解包目录 digest、工具链）；pre/post 各核对一次；另把基准条目改写但不重算自摘要 | pre/post PASS 且逐项 `verified=true`；篡改基准 RED/`source-baseline-tampered` | `source-bind.json` 与 `source-bind-post.json` 落盘；期望摘要只来自基准 |
| P06-BIND-08 | 存在文件但缺来源信息 | 基准条目 `sourceRef` 置空并重算自摘要 | RED/`source-provenance-missing` | 不得因文件存在而 PASS |
| P06-BIND-09 | 存在文件但缺预期摘要 | 基准条目 `expectedSha256` 置空并重算自摘要 | RED/`source-expectation-missing` | 不得因文件存在而 PASS |
| P06-BIND-10 | 运行后文件被替换 | pre 通过后改写 fixture 文件，再跑 post | RED/`source-input-mutated` | 运行中被替换必须被 post 抓到 |
| P06-BIND-11 | 空基准 / 缺必需角色 | ① 基准条目清空；② 删除 `java` 角色 | ① RED/`source-baseline-empty`；② RED/`source-role-missing` | 不得跳过或按「未声明即忽略」处理 |
| P06-BIND-12 | 同一 release 但路径不符 | 脚本与源 jar 换成同内容但不同路径的文件 | RED/`source-path-mismatch`（`fixture-model` 与 `balance-exploded-classpath` 两项均记） | 字节相同不等于来源相同 |
| P06-ROUND-11 | 运行后替换不传导 | `sourceBindPost` RED/`source-input-mutated`，其余全 PASS | RED/`source-input-mutated` | 不得落 PASS |
| P06-ROUND-12 | 缺 post 复核不得当通过 | 移除 `sourceBindPost` 字段 | UNDECIDED/`source-binding-post-missing` | 不得写 PASS |
| P06-BIND-13 | 同路径同 release 二次冻结覆盖基准 | 冻结一次后改输入，再以同一路径、同一 `releaseId` 冻结 | 抛出 `source-baseline-duplicate`；基准文件 SHA 前后不变；随后只读核对仍 PASS | 基准一次性创建，不得覆盖 |
| P06-BIND-14 | 基准锚不符 | ① 锚与基准一致的绿控；② 分别改 `baselineSha256` / `releaseId` / `roles`；③ manifest 无锚；④ 运行 release 与基准不符 | ① PASS；②④ RED/`source-baseline-anchor-mismatch`（detail 指明 `baselineSha256`/`releaseId`/`roles` 字段）；③ RED/`source-baseline-anchor-missing` | 锚是基准的外部只读参照，运行侧不得自选基准 |
| P06-BIND-15 | 重复 role 被字典覆盖 | ① 冻结时两条 `java`；② 基准里重复一条 `java`；③ 本轮实际条目重复 `java` | ① 抛出 `source-role-duplicate` 且未落盘；②③ RED/`source-role-duplicate` | 同一 role 只对应一个输入，不得静默覆盖 |
| P06-BIND-16 | pre 失败必须发生在整栈启动之前 | 合成 release + 基准缺 `python` 角色，真跑 `p06_c_round_driver.ps1` | `exit 1`；`round-result.json` RED/`source-role-missing`/`blocked=source-preflight`、`layersStarted=0`、`requestsSent=0`；无 `turn.json`/`readiness.json`/`process-evidence.json`/`db`/`redis`；stdout 无 `STARTED` 行 | 不启动任何层、不发请求 |
| P06-ROUND-13 | 锁未覆盖 post 与 H2 导出 | 持锁调用 `Invoke-P06RoundTail`，在 tail 内以 `Initialize-P06RunDirectory -HoldLock` 与 `Enter-P06RunLock` 各试一次续跑 | tail 内两次均 RED/`resume-busy`；tail 返回后取得锁 PASS 且事件为 `lock-acquired` | 锁覆盖 post 复核与导出，期间续跑不得进入 |
| P06-RES-16 | 初启/续跑未共用一把锁 | ① 初启持锁，子进程 `-Resume`；② 子进程续跑持锁，父进程初启（`-HoldLock`） | ① `resume-busy`；② `resume-busy` 且不建目录 | ① 不写新 ownership、不启动；② 目录树逐文件 SHA 不变 |
| P06-SUITE-01 | 统一 suite 正控 | 假 repo 五个子套件均 exit 0 且 All-PASS | suite exit 0、failed=0 | — |
| P06-SUITE-02 | 统一 suite 不判子进程非零 | 假 repo 中 LAUNCH 子套件写 All-PASS 但 exit 7 | suite exit≠0、failed≥1、`LAUNCH-EXIT` FAIL | 子进程退出码不得被 direct-result 吸收 |

判定补充：

- `P06-ROUND-*` 直接调用 `Get-P06RoundVerdict`（与 C driver 同一函数），不是另写一份判定；负控逐条只注入一种失败，其余项保持 PASS。
- `P06-SUITE-*` 由 `p06_suite_runner_test.ps1` 直接执行，不并入统一 suite 自身（避免递归）；其证据单独列，不改变统一入口分母口径。
- BIND-04 固定 `parse-error`（RED），不选 UNDECIDED，避免「有效 span + 解析错误」被当成可继续重算。

## 7. 本批状态

S1 已实现并实跑统一入口：30/30 PASS，`failed=0`、`blocked=0`、`undecided=0`，真实退出码 0（213.515 秒，证据 `tmp/test/p06-contract/run-20261104-212401/suite-result.json`）。本结果为**待核证据**：不因 1104 审查修订而重跑，其口径以 §6「§3.7 现行口径」为准，阶段 B 再按升级后的判据复核与补负控。

- `P06-RES-01`…`14`、`P06-LAUNCH-01`…`13`：PASS（含每条先红后绿）。
- **`P06-RES-13` 的注入缝已改**：复核发现原注入缝（预置 `ownership.json` 后走成功初始化）必然先命中 `path-exists`，`ownership-exists` 在全新入口不可达。现改为「先成功初始化一轮、再以 `-Resume` 进入同一目录」。阶段 B 已实现该入口并重取：实现前 RES 套件 `exit 1`（参数不存在），实现后 14/14 PASS、`exit 0`（`tmp/test/p06-b1-pre`、`tmp/test/p06-b1-post`）。S1 旧结果不再当作该判据的证据。
- `P06-BIND-01`…`03`：**组件级 PASS，真实台账绑定 NOT_RUN**。组件级只证明判定函数对构造台账给出正确结论，尚不能顶替"从冻结目录启动的真实一轮"。
- **阶段 B 复跑（2026-11-04）**：`-Resume` 与 `-VerifyBinding` 接线、`LAUNCH-11` 改用独立外来进程后，统一入口 30/30 PASS、`failed=0`、`blocked=0`、`undecided=0`、`exit 0`（270.545 秒，`tmp/test/p06-contract/run-20261104-235005/suite-result.json`）。进程级负控 `identity-unbound`（RED）与 `adapter-scope-missing`（UNDECIDED）均 `exit 1`、`ownershipWritten=False`、自有进程清零（`tmp/test/p06-b2/*/call-chain.json`）。
- **三缺口补齐（2026-11-05）**：见 §6.1 四条。直接套件实测 `p06_run_resource_test.ps1` 15/15 PASS、`exit 0`（`tmp/test/p06-res/direct-20261105-011048`）；`p06_span_layer_launch_test.ps1` 16/16 PASS、`exit 0`、`blocked=0`、`undecided=0`、190.834 秒（`tmp/test/p06-launch/direct-20261105-013028`）。四条新增用例的判据与设计 §3.7/§3.8 一一对应，未改旧用例断言。合并后统一入口实跑 **34/34 PASS、`failed=0`、`blocked=0`、`undecided=0`、真实退出码 0（338.915 秒）**，证据 `tmp/test/p06-contract/run-20261105-013842/suite-result.json`（分套件 RES 15、LAUNCH 15、BIND 3、GATE 1）。
- **外部复核四项缺陷补齐（2026-11-05）**：见 §6.2 的 `P06-ROUND-01`…`10`、`P06-BIND-04`…`07`、`P06-RES-16`、`P06-SUITE-01`…`02`。统一入口新增 ROUND 套件后，最终口径实跑 **49/49 PASS、`failed=0`、`blocked=0`、`undecided=0`、真实退出码 0（417.961 秒）**，证据 `tmp/test/p06-contract/run-20261105-113043/suite-result.json`；分套件 RES 16、LAUNCH 15、BIND 7、ROUND 10、GATE 1，五个子进程退出码均为 0。`p06_suite_runner_test.ps1` 另行实跑 `P06-SUITE-01`/`SUITE-02`（绿 repo `exit 0`、`failed=0`；注入子套件 `exit 7` 时 suite `exit≠0`、`failed≥1`、`LAUNCH-EXIT` 记 FAIL），不并入统一入口分母。
  - **红跑保留、不改写**：`run-20261105-104113` 48/50（`LAUNCH-14` 首次翻红未带原因，并触发新增 `LAUNCH-EXIT` FAIL）；`run-20261105-110213` 47/51、**真实退出码 1**（`LAUNCH-14` 记 `layer-not-ready: collector owned=0/2 log=True http=False tcp=False after 25s`，连带 GATE 2 条 FAIL）；`run-20261105-111330` LAUNCH 在 `LAUNCH-04` 被夹具 `listener did not publish a port` 中止（4 PASS / 2 FAIL）。
  - **时间预算调整（判据与原因码不变）**：两次 25s 红跑中 collector 日志均为 0 字节；独立探针观察到 394MB `otelcol-contrib.exe` 可 >40 秒无任何输出后才开始初始化，属本机冷加载延迟。据此 `P06-LAUNCH-14` 就绪预算改为 60s；夹具「进程发布端口」等待由 10s 提到 45s（RES 与 GATE 同步，RES 可见性轮询 30s）。就绪判据仍是「监听 PID 属本层登记 + 应用就绪信号」，负控 `LAUNCH-15` 仍用 3s 预算，超时仍判 `layer-not-ready`。调整前中间态 `run-20261105-105108`（25s 预算）为 49/49 PASS（329.321 秒）；该次由后台沙箱回调报错，未取得 runner 的独立退出码记录，故不计入「真实退出码」证据。
  - **`P06-RES-16` 双向互斥**：`initialHoldsResume=RED/resume-busy`、`resumeHeld=True`、`initialWhileResume=RED/resume-busy`、`treeSame=True`；原 `P06-RES-15` 三变体（`resume-busy` / `lock-stale-taken-over` / `lock-holder-unconfirmed`）同轮保持。
- **来源冻结门返工（2026-11-05，主线独立复测后）**：BIND-07 重写、新增 BIND-08…12 与 ROUND-11…12；统一入口实跑 **56/56 PASS、`failed=0`、`blocked=0`、`undecided=0`、真实退出码 0（165.607 秒）**，证据 `tmp/test/p06-contract/run-20261105-143650/suite-result.json`；分套件 RES 16、LAUNCH 15、BIND 12、ROUND 12、GATE 1，五个子进程退出码均为 0。`p06_suite_runner_test.ps1` 另行实跑 SUITE-01/02 仍 `exit 0`（`tmp/test/p06-suite-runner/direct-20261105-143400`，SUITE-01 `greenExit=0 failed=0`、SUITE-02 `redExit=1 failed=1 exitRows=1`）。组件级已证「基准存在/缺来源/缺预期/运行后替换/空基准/缺角色/路径不符」七类判定与 `source-bind-post.json` 落盘；**真实 C 段单轮、新候选基准冻结、真实 `source-bind.json` 与 `source-bind-post.json` 仍 NOT_RUN**。
- **二轮复核四处残余缺口补齐（2026-11-05）**：见 §6.2 的 `P06-BIND-13`…`16`、`P06-ROUND-13`。统一入口实跑 **61/61 PASS、`failed=0`、`blocked=0`、`undecided=0`、真实退出码 0（230.975 秒）**，证据 `tmp/test/p06-contract/run-20261105-162653/suite-result.json`；分套件 RES 16、LAUNCH 15、BIND 16、ROUND 13、GATE 1，五个子进程退出码均为 0。其中 `BIND-16` 是**真实 driver 负控**：合成 release + 缺 `python` 角色的基准，`p06_c_round_driver.ps1` `exit 1`、`round-result.json` 为 RED/`source-role-missing`/`blocked=source-preflight`、`layersStarted=0`、`requestsSent=0`，且无 `turn.json`/`readiness.json`/`process-evidence.json`/`db`/`redis`、stdout 无 `STARTED` 行——证明 pre 失败确实发生在任何层启动之前。`BIND-13`/`14`/`15` 为基准一次性创建、manifest 锚不符、重复 role 三组负控；`ROUND-13` 证明 tail 期间续跑必得 `resume-busy` 且 tail 后锁已释放。
- P06 原生窗口、冻结启动与正式案：继续 NOT_RUN；C 段单轮（新 release ID、真实 java/otelcol、只读余额请求、四层绑定）结果单列，不并入本节的直接工具状态。本批 **未执行** C 段新单轮：来源绑定（`source-bind.json`）只在组件级验证，真实轮次来源绑定与 adapter 增量判据的实跑均为 NOT_RUN。

上一版本此节曾写"12 条全部 NOT_RUN"，那是 1104 文档批时点的记录，S1 之后以本节为准。

## 8. 文档自检

`python scripts/observability/table_pipe_audit.py` 退出码 0（1104 本批改完后实测，合计真缺陷行 0）。S1/S2 同步 §6 三条判定补充与 §7 状态后重跑，2026-11-04 实测退出码 0，真缺陷行 0。1104 审查后阶段 A 与复核返修改 §6（undecided 分离、marker 时点、LAUNCH-01…10 出处、LAUNCH-12/BIND-02 变体、RES-13 注入缝）与 §7，需重跑本检查，结果见返修批末次实测。2026-11-05 三缺口批新增 §6.1 并改写 §6/§7/§8 后重跑：退出码 0，真缺陷行 0。统一入口 34/34 结果回写后再跑一次，同为退出码 0、真缺陷行 0。2026-11-05 外部复核批新增 §6.2 并回写 §7 后重跑：退出码 0，合计真缺陷行 0（`python scripts/observability/table_pipe_audit.py`，本批实测）。2026-11-05 来源冻结门返工批改写 §6.2、§7 后重跑：退出码 0，合计真缺陷行 0（本批实测）。2026-11-05 二轮复核四处残余缺口批新增 §6.2 五行并改写 §7 后重跑：退出码 0，合计真缺陷行 0（本批实测）。
