# Agent Insight 固定批实施记录

2026-12-23，档 4。执行 A1、B1、C1，依据外部整改规划成果 05 交接单第 1、3 至 6 节。会话 m1obs 兼任 01 合同与实现、部署、02 样本交接及独立预期核对。无第二人复核，无正式签收。外部三线规划 v0.2 的历史判定保持原样。

|顺序|责任与源码|前置及直接回归|停止条件与实际结果|
|---|---|---|---|
|M0|01 与 02，test/fixed_batch|双仓提交、规则、目录、源导出、分域读者与隔离实例，旧版单批对照|基线和固定数据可用。历史逐请求身份不齐的只核聚合|
|PLT-ISS-001 / PLT-WP-001|平台 MetricsQueryService、MetricQueryPort、MetricFactRepository|目录状态和服务器授权先行，单批、缓存污染、源故障及关开验证|候选默认关。缺少同版事实不走旧估值|
|PLT-ISS-002 / PLT-WP-002|平台 FixedBatchQuery、FixedBatchFormula 和监控、Token 页|同一 SQL 读取、5m 左开右闭、同群名单、D95、双语页面和冷读|固定子集有结果，未证明线上水位、修订与生产时限|
|APP-WP-001、009|平台测试目录源端预期，应用仓只读|导出对照、分轮回执、合成双域|无真实发送、模型、新宿主或应用修复|
|PLT-WP-004、006、008|隔离接收、状态、隐私负测|双编码、双出口、未确认状态、边界哨兵|实测 FAIL。撤回隔离候选，保留失败，不扩包|

Java 17、Spring Boot 3.5.5、H2 2.3.232、Redis 兼容实例、Collector Contrib 0.156.0、Node 24、Vitest 和 Chromium。只在平台构建；交付条件为独立预期到授权页面差异 0、违规贡献与误成功为 0。原生新调用、长窗、外接及生产默认启用均在授权外。计划停在 M1，后续须另批。见[实测与未通过项](../tests/observability/M1-固定批核对-1223.md)及[方案](../specs/observability/design/84-AI洞察v25.9对标收口与可补指标方案-1129.md#固定批核对)。

## M1.1 补充批次

2026-12-23 从 c454ce58 接续，档 4，A4、B4、C4。m11obs 会话兼任实现、部署、源账、测试和复核，不作独立签收。平台独占 D:/m11obs，端口 19460–19489。应用仓、PoC、前轮原件只读。依赖沿用上节版本，分别冻结基线和候选。

1. PLT-WP-008 先复现节点名泄漏，再查身份、字节边界、各介质和撤权。PLT-TC-031 至 034、INT-TC-013/014 只要有泄漏即停受影响路径。
2. PLT-WP-004 对照 Collector 和直送。先复现 004 的双出口差异，核 PLT-TC-016 至 020、INT-TC-006 准入、来源、重复、实际抓取与规则。认证及准入未能覆盖两支路时不改现网，不签通过。
3. PLT-WP-006 复跑 7 个原断言和 PLT-TC-026 至 028，核原始、技术、业务与页面。001/002 增补两桶缺量和零、补齐对照，复验 PLT-TC-001 至 012、INT-TC-001 至 005。
4. 仅同版 008 和 004 全部必需项 PASS 后才可调用真实服务。最多 3 场景、合计 12 次出站。各门分别记账，恢复路由、撤权限并核哈希。固定聚合、实机与正式签收分列，停在 M1。

### M1.1 实施轨迹与停止条件复核

沿用原分支和六次历史提交。旧证据按交接约定只读，D:/m11obs 保存本次独立构建和故障证据。基线复现 3 个节点标记、冲突写者 200、混投 36 行、7 项误成功及跨桶 200/100 误报。安全修复 c506cde3，隔离准入 05164886，Trace 34fccff4，跨桶 5d54a367。实机再发现协议层少报一处拒收，修复 aa8e96c3。1f7473a7 补连续发布并发回归。第二版实机证明 protobuf 省略版本字段造成重复，3f12c65b 对齐空串与缺省，保留独立版本。

原配置的 Collector 在认证前分流，趋势出口已实测污染，立即保持外联关闭。仅评估已落事实的隔离镜像，不切换拓扑。按 [M1.1 验收报告](../tests/observability/M1.1-补充整改与复验-1223.md) 交回跨线评审，正式案净变化 0。

### M1.1 已知问题续修（f723a697 后）

沿用 A4/B4/C4 和 D:/m11obs。以上轮 split3 全批拒绝、趋势旁路、biz3 无业务来源为反例。先验证凭据固定系统与写者、跨域和同域冒认，再验证混合资源部分接纳、直送与经 Collector 重投。仅隔离评估已提交事实镜像，保留原双出口门。通过会话事件核业务终态和迟到帧。两门缺项继续禁止外呼。

续修复验见[双出口与可信写者报告](../tests/observability/M1.1-双出口与可信写者复验-1223.md)。原路由合法事实已恢复，趋势旁路仍失败。镜像只完成隔离评估。业务轮次与主写者补证，不放行真实服务。

### 授权切换 M1 趋势来源（dbf209b6 后）

按追加授权切到正式后端制品内的已提交事实窗口，M1 专用 Collector 不再分流原始指标。验证双编码、拒绝、重放、SQL 与 Prometheus 查询、实际抓评、故障和回退。其他部署保持原状。按 84 的未确认不报成功口径纠正旧测试，并增加 HTTP 成功正控。

[切换复验](../tests/observability/M1.1-已提交事实趋势切换与复验-1223.md) 已验 M1 路由抓评、故障恢复、SQL 回退及图结果状态正反例。38 类 502 项通过。保留两道联测门和正式签收边界。

### 6c70c08b 后补验

同代下降、未知前驱、跨桶缺抓和恢复先做双编码反例。再查同会话撤权、授权页及导出实际介质，重跑固定批和趋势。保持原准入分母。未获批准的在线更正或新事务协议不引入。

已完成累计隔离、超范围桶逐点拒绝和[撤权、脱敏与累计恢复复验](../tests/observability/M1.1-撤权脱敏与累计恢复复验-1223.md)。主程序 585a4dc4，证据检查器 ff6ce510。PLT-WP-005 版本冲突、更正及逐键回执依赖未解除，在线封账未证明，保留真实联测门和 M1 原分母。

### M1.2 事务确认与在线封账（2026-12-24）

用户已批准解除 PLT-WP-005 最小依赖。已接入原接收、SQL、授权、趋势和两页核对。W10 验证并发、晚到和引用更正。W11 的旧毫秒字段回归导致更正失败，修复后冻结 W12。按[逐案复验](../tests/observability/M1.2-事务确认与在线封账复验-1224.md)交回。005 已实现部分与 002 的水位及同版查询分别抵扣原包，不重建、不重复估工。应用仓只读，未进入 M2。

W12 已按原分母复验，开发侧平台固定批及合成项通过，正式案净变化 0，交跨线复核。联测前置记录 26f5ab02。经用户另行批准，使用原生检索代码和三条虚构产品在测试进程临时初始化内存索引，实际批 1b80f0b866e0a0ec、42c1f3d54f4b8c9c 累计 9/12 次出站，HIT 和 EMPTY 已核。保留 LC 原末帧漏量反例及应用线复验责任，未操作现网。

### M1.3 补充整改与复验（2026-12-24，246f07d7 后接续）

接替原 05 开发会话执行 M1.3 补证、复验与本地交付，交原 04 独立复核。当前 M1 正式签收 BLOCKED，正式案净变化 0，不进入 M2，不新增真实模型/检索外部调用。

**只读盘点与路径决定（2026-12-24 02:42 UTC+9）**

- 三仓状态均干净：`D:/GitHub/ai-observability`（`codex/m1-fixed-batch`，`246f07d756a782648771a5441056aba0b5f806c0`）、`D:/GitHub/service-app-demo`（`develop`，`544180ccc98f16326e23cd26744bfdb6858287a8`，只读）、`D:/CodexScratch/agent-insight-poc/df`（`codex/insight-phase3-dify`，`09a69a51d2f7ed251de8e12c8bd30c58e020c84c`，只读）。无活动 Java/Maven/Collector/Prometheus 进程，无并发写入；既有监听端口含 6379（redis-server PID 4648）、20017（WSPluginHost PID 17320）等，本轮不触碰。
- **B1 路径选择：路径 B（重新冻结与统一复验）**。`git ls-tree -r --name-only HEAD docs/tests/observability/evidence` 为 0 文件，W12 打包早于 `73367095` 且缺构建前源锁，`LocalPause.class` 独立编译未入 `w12.sha`，无法走路径 A。按 §3 从已提交干净输入统一构建、冻结至 `tmp/test/releases/<releaseId>/` 并将脱敏清单入库 `docs/tests/observability/evidence/<releaseId>/`，重验所有依赖候选的 M1 适用项。
- **六项缺口与拟补动作**：
  - B1：已有 W12 局部摘要与日志，缺同期源锁、完整冻结清单与逐 run 前后哈希；拟走路径 B，显式绑定 Temurin JDK 17.0.19+10 与 UTF-8，预编译 `Local`/`LocalPause` 一并冻结并入库。
  - B2：已有 `input/ledger.json` 与分项脚本，缺 S+/S− 同批实发到持久/趋势/查询/双页的逐键账及合法发前白名单见证；拟新增独立合成源账与发前白名单核验并贯通双页，应用仓只读缺口如实保留。
  - B3：已有单元测试与分散样本，缺 9 轮分两分钟（3+6、1 失败、1 确证无模型、90/9=10、峰 0.1）同批活体、窗口边界/撤量副本、两桶合窗/真零/补齐/非同群活体页面及 DF 9493/8 与独立 14 轮证零对照；拟同候选逐版活体与双页复验。
  - B4：已有七项探针与扁平 DOM 芯片，缺根/所选 Span 归属（#5/#11/#12）、真实统计消费接口分子分母与中英文列表/详情/检查器/导出对照；拟逐对象验证根与子节点选择、实际统计接口、回环 SSE 截断及七项探针。
  - B5：已有 W12 38 行同摘要与 44 库清权，缺逐包（001/002、004/005、006、008）回退恢复及本轮全量 PID/端口/监听销项；拟基于独立 W8 基线与候选配置逐包验证并核对终态端口。
  - B6：已有 `gate12.json`（00:58:27）、`26f5ab02`（00:58:40）、`external12.count`（9/12）及两批回执/冷读；仅只读核验历史放行差集，不新增外呼，历史放行缺同期完整门证部分保留 BLOCKED 交 04 裁定。
- **独占资源与复用**：新建 `D:/m13obs/`（`build/`、`cache/`、`runs/`、`baseline/`），独占端口段 `20300–20399`。从 `D:/m11obs/m2` 复制隔离 Maven 私库至 `D:/m13obs/cache/m2-cand`（不写旧库和默认 `.m2`），只读复用 `observability/frontend/node_modules`（缓存/输出改道 `D:/m13obs/`）、Playwright Chromium 1234、Collector 0.156.0、Prometheus 3.14.0 与 Redis 可执行文件，复制 W8 JAR 至 `D:/m13obs/baseline/w8/` 作回退基线。

**M1.3 执行结果与交回（2026-12-24 03:10 UTC+9）**

- 干净输入提交 `24f51a84`（修正路径 `40b2dbe6`）后，隔离构建后端 JAR、前端 57 文件与 4 个启动器并只读冻结至 `tmp/test/releases/m13-20261224-r1/`，脱敏清单入库 `docs/tests/observability/evidence/m13-20261224-r1/m13-artifact-freeze.json`（提交 `a5971d0b`）。
- 原生回归：后端 40 类 533 项（含 7 项 `FixedBatchStatusProbe`）、前端 8 文件 269 项、双仓 `suite.py check`、表格审计与 `git diff --check` 均退出 0。
- 活体复验（提交 `477eb6f1`）：`run-fixed-b3`（69/85 双版与 145 行复算）、`run-b2-online`（S+/S−、P+/P−、发前白名单、冻结 Collector、真实 Redis 同会话撤权、冻结 `LocalPause`）、`run-b3-live`（15 个同群/窗口/缺量/DF 场景与双页）、`run-b4-status`（#1–#12 归属、真实消费接口、回环 SSE 截断、双语检查器与导出）及 `run-b5-rollback`（逐包回退与事实摘要一致）全部退出 0；16 次运行全部 `postHashMatch=True`、`portClosed=True`，`20300–20399` 残留端口 0、进程 0、6 个 H2 库清权清零。
- B6 仅只读核历史（0 新增外呼），保留历史放行 BLOCKED；应用仓真实发送入口缺口（APP-WP-001/009）与人工工时（R5 `WAITING_SOURCE`）如实保留。生产修复 0 项，正式案净变化 0，详见[M1.3 补证与复验报告](../tests/observability/M1.3-补证与复验-20261224.md)，交 04 独立复核，停在 M1。

### M1.3-R2 补充整改与复验（2026-12-24，86f8fec0 后接续）

按 04 独立复核意见 `06-M1.3独立复核与工时核销意见.md` 与 `M1.3-R2补充整改交接单.md` 实施 R2 补证。**沿用冻结候选 `m13-20261224-r1`**（清单 `ba598053b69122e1...`，生产源码零改动），所有 R2 新运行隔离写入 `D:/m13obs/r2/`，独占端口段 `20400–20499`，R1 证据（`D:/m13obs/runs/`）与历史根（`D:/m1obs/`、`D:/m11obs/`）只读不写，本轮新增真实外部调用 0 次。

|分组与案号|B 编号|已有原件与候选|缺口|R2 执行选择与理由|
|---|---|---|---|---|
|冻结与运行时核验|B1|`m13-20261224-r1`（10 非前端+57 前端+113 内嵌 0 差）、40 类 533 项、前端 8 文件 269 项|R1 `m13_runtime.py` 跳过前端目录前后哈希、辅助依赖通配解析、驱动写死输出路径、R1 报告 3 处勘误|沿用 `r1`；修 `m13_runtime.py` 全量 67 文件前后核验与依赖显式锁定，参数化全部驱动，加检查器负例自测|
|固定账 PLT 001–004/007、APP 019、INT 001–004|B1/原门|`run-fixed-b3`（69/85 行、145 行差 `1.819e-12`、30×2=60 对单批）|R1 报告笔误将 main 480.75 误写为均 1186.625；LC 旧回调仍 FAIL|直接引用离线 145 行与 R1 固定核对，R2 报告首页勘误；不重复重跑已验离线复算|
|混合源账与在线原门 PLT 005/006/011/012/016–025/031–034、APP 001–004/049/050、INT 006–008/013/014|B2|R1 `run-b2-online` 局部 S+/S−、收据 8/15/16、乙域 3 事实|`orphan_hold` 脚本自填、发前见证未绑实际发送字节、P+/P− 缺双编码×双路逐点拒绝账、2500ms/3、并发 1+19、011/012 同进程双时区与 119/120s 封账、005/006 脏缓存与 `UNAVAILABLE` 精确断言|同候选 `r1` 在 `D:/m13obs/r2/run-r2-b2-online` 统一补跑，绑定真实出口字节与逐点收据/拒绝/趋势/双页；应用真实入口缺口交 02|
|同群/同窗/缺量 PLT 008–010、APP 005/040/045/047、INT 004/005|B3|R1 `run-b3-live` 15 版 API、9 版 18 页|缺独立逐轮源账（不得用 `verifiedUsage` 自证），缺 6 版页面与全量双语/刷新核对，缺仅左界/空窗活体|同候选 `r1` 在 `D:/m13obs/r2/run-r2-b3-live` 从独立逐轮源账推导事实与覆盖，补齐全部 15+2 版双语双页与刷新|
|三态与统计 PLT 026–028|B4|R1 2 OK/3 ERROR/5 UNSET/1 等待/1 取消、7 项探针、8 图摘要|R1 脚本误读 `spans` 致 12 行全空、缺事件序与失败恢复两序、缺 SVG 对象归属映射、缺统计入口合同边界说明|同候选 `r1` 在 `D:/m13obs/r2/run-r2-b4-status` 按 `TraceDetailVO` 读 `spanTree` 与 `collectedSpans`，补全恢复两序与 SVG 归属，明列统计合同缺口|
|逐包回退与资源清零|B5|R1 7 库清权清零、3 行事实摘要一致、16 PID/端口归零|缺同批启用→回退→恢复全过程、缺非空 W8 样本核 006 投影、R1 报告误记 6 库|同候选 `r1` + W8 基线在 `D:/m13obs/r2/run-r2-b5-rollback` 逐包验启用→回退→恢复与非空 006，登记全部进程树与端口终态|
|追加联测历史放行|B6|`gate12.json`、`26f5ab02`、`external12.count`（9/12）、`check_service_evidence.py` 退出 0|无新增同期原件或独立出口重试旁证|仅离线引用历史核验，保留 B6 BLOCKED，严禁新增外呼|

**M1.3-R2 执行结果与交回（2026-12-24 03:50 UTC+9）**

- 复用冻结候选 `m13-20261224-r1`（生产源码零改动），所有 R2 输出隔离写入 `D:/m13obs/r2/`（占用 `119.5 MiB`，未覆盖任何 R1 证据），本地提交 R2 升级脚本 `83bee201`。
- 检查器负例自测 `checker-neg-selftest.exit=0`；四套活体复验均退出 0：`run-r2-b2-8.exit=0`、`run-r2-b3-2.exit=0`（16 场景 + 15 版 30 次双页刷新）、`run-r2-b4.exit=0`（14 条 Trace 非空 `spanTree`/`collectedSpans` + 恢复两序 + SVG 归属）、`run-r2-b5.exit=0`（逐包启用→回退→恢复 + 非空 W8 基线）；全部 27 份 R2 `*.meta.json` 均通过 67/68 冻结文件前后哈希校验且端口归零。
- 生产修复 0 项，正式案净变化 0；B6 历史放行、B2 应用真实发送入口（02 线）与 R5 人工工时（`WAITING_SOURCE`）如实保留，详见[M1.3-R2 补证与复验报告](../tests/observability/M1.3-R2-补证与复验-20261224.md)，交 04 独立复核，停在 M1。

### M1.3-R3 第一步结论与第二步准入判定（2026-12-24 04:08 UTC+9，f5cecb70 后接续）

**第一步严格离线执行（0 活体实例、0 浏览器、0 旧库连接、0 生产改动），四项准入条件全部满足：**

1. **B5 12 库盘点与异常收尾验证（已闭合盘点；旧 7 库保留“清权未证，保持离线”）**：`D:/m13obs/r3/offline/r2_12db_inventory.json` 登记全部 12 个 R2 H2 库（成功 5 库沿用 `0/0/0` 摘要；`run-r2-b2-online` 及 `-2` 至 `-7` 共 7 个失败库标记“清权未证，保持离线”，禁止未经授权连接/重启/复用；`run-r2-b3-live` 启前失败未建库）。`m13_runtime.py` 已禁用依赖通配回退、显式锁死 10 项精确路径与 SHA-256，并新增 `safe_revoke_owned_users`（拒绝修改历史路径、离线替身验证 `finally` 撤权 `0/0/0` 且不掩盖原始失败）。
2. **检查器可信性正负对照（17 项负例全拦截，退出 0）**：`D:/m13obs/r3/offline/step1_offline_audit_2.log`（`exit=0`，保留首跑 `step1_offline_audit.log` `exit=1`）经单一共享模块 `m13_checkers.py` 实证：原 5 例、04 新增 4 例（删一条路由、总量改 999、空网络对象、删 `refreshedMatch`）、**R2 真实 DOM（`6d1301256b3398d7`）中 `ol_13=15` 与 `ol_16=18` 均被拒绝**、R2 DF 16 方向差、重复路由、B4 缺 `retryRecovered=true`、Prom `up=0`、B5 读者 403 冒充停写及受保护历史路径拒写全部按预期错误拦截，正控全过。
3. **B3 DF 逐轮源账纠偏**：`D:/m13obs/r3/offline/df_reconcile.json` 直接解析 `phase3/逐次对账.md`（`7c6cfa1f6d6f47a0`），核出 8 轮 16 唯一回执（主答 `3188/658`、命名 `2672/2975`、合 `5860/3633=9493`），定位 R2 `b3-turn-ledger.json`（`1a22ed27f8037b49`）全部 16 个方向差；聚合总量等价（原有 15 版 30 页公式查询可引用，来源更正另列）。
4. **第二步定向补跑准入清单（沿用冻结候选 `m13-20261224-r1`，输出隔离于 `D:/m13obs/r3/runs/`，端口 `20500–20599`，0 新增外部模型调用）**：
   - `r3-step2-failclean`（端口 `20500`）：微型受控失败样本，实证异常退出非零、自有身份清权 `0/0/0` 与 PID/端口归零。
   - `r3-b2-targeted`（端口 `20510–20520`）：① PLT-TC-011/012 分阶段在写入前抓取 `13` → 开桶排除仍 `13` → 闭桶 `16` 同进程双时区双页刷新，另做原六笔真实缺乙序 2（`119/120s` 未封 → 补齐 60s 内见 `6`）；② P+/P− 独立传输键逐点响应与 Prometheus `up=1` + 规则样本；③ PLT-TC-006 三笔增量合计 `9` 断趋势仍 `9`、断事实 `UNAVAILABLE` 与恢复 `9`。
   - `r3-b3-leftonly`（端口 `20530–20535`）：补“仅左界”同窗专案（真实左界点存在且无其他点，`REL-001` 为 `NO_DATA`）及由 `parse_df_phase3_md` 驱动的纠偏 DF 源账核对。
   - `r3-b4-list`（端口 `20540–20545`）：核 `#13/#14` 列表 `retryRecovered=true`（`TraceListVO`）与 `#5/#6/#11` 持久/授权回读业务事件序。
   - `r3-b5-admin`（端口 `20550–20556`）：用同一 `SUPER_ADMIN` 正控验证 004/005 停写与恢复，补 001/002 回退页与恢复页。
   - B6 仅历史放行，无新增同期原件，继续保留 `BLOCKED`，不触发新联测。

**M1.3-R3 第二步执行结果与交回（2026-12-24 04:18 UTC+9）**

- `r3-step2-failclean-3` 实证受控失败退出码 `2`、自有权限清零 `0/0/0` 与端口关闭。
- 四套定向补跑（提交 `958d6e79`）均退出 `0`：`r3-b2-targeted-4`（PLT-TC-011 三代写入前双时区双页 `13→13→16`、PLT-TC-012 真实缺乙序 2 `0.125s` 见 `6`、16 唯一 P− 键 16/16 `REJECTED`、Prometheus `up=1.0` + 5 样本）、`r3-b3-leftonly-3`（仅左界 `REL-001=NO_DATA` + 解析自原件的纠偏 DF 源账）、`r3-b4-list`（`TraceListVO` 双序 `retryRecovered=true` + H2 持久事件回读）、`r3-b5-admin`（同 `SUPER_ADMIN` 启用 `200`→回退 `404`/停写→恢复 `200` + 双页）。26 份 R3 meta 全部 67 文件前后哈希一致、端口 `20300–20599` 残留 `0`、`D:/m13obs/r3/` 占用 `114.9 MiB`。
- 生产修复 0 项，正式案净变化 0；详见[M1.3-R3 取证纠偏与定向复验报告](../tests/observability/M1.3-R3-取证纠偏与定向复验-20261224.md)，交 04 独立复核，停在 M1。

### M1 工作包 C — G0 离线门禁结论与 G1–G6 补验计划（2026-12-24，f65b0714 后接续）

**G0 严格离线执行（0 活体实例、0 浏览器、0 旧库连接、0 生产改动），全部准入条件满足：**

1. **权威输入与复用抵扣核对**：
   - 核对 04 权威收口清单 `10-M1原案逐项审计与收口清单.md`（SHA-256 `53f1dc85d80bd711...`）与 `10附件-M1原案离线复核数据.json`（SHA-256 `afd7425b63375a85...`）与提示词 `12` 一致；直接承接工作包 A 九库离线清权（`09-M1九库离线清权与复核记录.md`）与工作包 B 50 案审计结论，不重跑已成立项（`PLT-TC-002`、已证 `PLT-TC-012` 缺乙序 2、`APP-TC-045` 混合 6 轮、16 唯一 P−、并发 1+19、14 条 `spanTree`/`collectedSpans` + SVG/PNG 导出、R3 `#13/#14` 列表 `retryRecovered=true` 与 `#5/#6/#11` H2 回读、DF 纠偏解析器、15 版 30 初始页）。
   - 核对冻结候选 `m13-20261224-r1` 全部 67 个冻结文件与 10 项锁定依赖（H2/Spring/Protobuf/OTLP/Redis）SHA-256 一致，三仓干净（`ai-observability@f65b0714`、`service-app-demo@544180c`、`df@09a69a51`），端口 `20300–20699` 监听为 0（保留既有 Redis PID `4648` 端口 `6379`）。
2. **检查器与运行器盲区收口（29/29 离线正负自测通过，`D:/m13obs/c-20261224-r1/offline/g0_gate.exit=0`）**：
   - `m13_checkers.py`：新增精确 `source` 校验、状态与数值一致性校验（拒绝 `UNAVAILABLE` 带数值）、raw `items` 长度与指标 ID 唯一性校验、按状态与语种区分 `"用量不完整"` 与 `"缺少证据"`、刷新后独立网络响应校验（拒绝复用刷新前对象）、B5 严格校验（期望库集合 + `0/0/0` + 独立只读冷读 `0/0/0` + 真实状态码 + 真实 UI 文件），并补充 `check_prometheus_business`、`check_precommit_zero_receipts`、`check_token_generation`、`check_write_stop_distinct_from_reader_403`、`check_cold_read_revocation`。
   - `ui_b3_fixed.cjs`：独立捕获刷新后的 `networkAfterReload`，并支持 `expectNoFixedBatch` 回滚页真实 DOM/网络取证。
   - `m13_runtime.py`：`FORBIDDEN_MUTATION_ROOTS` 增加 `D:/m13obs/r3` 与 `D:/m13obs/a04-20261224-0428`，`safe_revoke_owned_users` 支持显式 `allowed_root` 白名单并执行 `CHECKPOINT SYNC;`，新增 `cold_read_revocation_check`（独立 JVM 进程 `ACCESS_MODE_DATA=r;IFEXISTS=TRUE` 冷重开核验 `0/0/0` 与业务表计数）。
3. **G1–G6 隔离运行与清权计划（复用 `m13-20261224-r1`，输出根目录 `D:/m13obs/c-20261224-r1/runs/`，端口 `20600–20699`，严禁修改生产代码，每库关闭后强制 `safe_revoke_owned_users` + 独立只读冷重开 `0/0/0`）**：
   - **G1（`20600–20609`）**：67 文件绑定重跑 `main`/`full` 固定批；`PLT-TC-005` 脏 Redis 缓存（`777`/`0`）免疫 + 47 事实 1 指纹不匹配等待/隐藏旧值/恢复 `20`；`PLT-TC-008/009/010` DF 分窗 `8`/`6` + 合窗 `14`、零分母、仅左界单查 + UI + 刷新后网络。
   - **G2（`20610–20624`）**：`PLT-TC-001` 首抓前 20 笔 / 仅 10 条 Trace 留存冷读仍 `20`；`APP-TC-004` UTC 零点/00:05/+1ms/纳秒边界；`PLT-TC-011` 真实 Token 三代（`RUN-011/012/014` `10/3/13` → `10/3/13` → `12/4/16`，`REL-016` `1/1/2`，`RUN-024` `13/13/8`）写入前单查/批量/双时区双页刷新网络；`PLT-TC-006` 三笔增量 `2+3+4=9`、15s 抓评三相位 + 漏抓两轮恢复（核真实业务序列与规则值）、断趋势仍 `9`、`LocalPause` 断事实（若仍返回 HTTP 200 `apiCode=500` `data=null` 则据实判 `FAIL` 并提最小复现与修复建议，不改生产代码）与恢复 `9`。
   - **G3（`20625–20639`）**：`APP-TC-001` 三组 200 笔（200/20/0 Trace 留存 + 2 笔认证拒绝）；`PLT-TC-016–020, 023`、`APP-TC-002/003`、`INT-TC-006` JSON/Proto × 直连/Collector 双发及坏桶/显式 0/耗时上界与除数 3/空直方图/心跳 0/累计双代 `5→8, 2→4` 净 `12` 与跌落 `8→3` 恢复；合法发前/出口/首盘串联同消息对照并如实标明 02 应用侧只读缺口。
   - **G4（`20640–20649`）**：`PLT-TC-021/022` 同原键改值/版本冲突保 `7`、更正重放净 `9` 且版本不变、会话乱序/互换与 Span 终态不可改；`PLT-TC-024/025`、`INT-TC-007/008` 10 键 30s 断连（提交前全 `outcome` 0 回执、提交后丢响应 9 键可查、同隔离库重启后补发净 `10`）、25 键恢复与 `response_boundaries.py` 虚拟时钟响应边界。
   - **G5（`20650–20659`）**：Playwright 中/英双语 Trace 列表 UI 实证 `#13/#14` 双序 `retryRecovered` 徽标、`#8` 正控、`#12` 根 OK+工具 ERROR、`#7` 环回 SSE 截断，并附消费方代码/查询/成员清单交 04 裁定。
   - **G6（`20660–20674`）**：`PLT-TC-031–034`、`APP-TC-049/050`、`INT-TC-013/014` 双域同短号各 4 条、同会话 `18→7→18→空 403`（旧页/缓存/会话/公式/日志/拒绝/导出）、UTF-8 字节边界 `127/128/129`、`255/256/257`、`8191/8192/8193`；B5 回滚真实 `b5-rollback.dom.json` + 恢复页 + `004/005` 趋势/冲突/确认/恢复 + `006/008` 隔离 W8 基线。

**M1 工作包 C 执行结果与交回（2026-12-24，G0 提交 `a4789a9e` 后接续）**

- 复用冻结候选 `m13-20261224-r1`（生产源码零改动），G1–G6 全部 6 组定向补验完成并隔离落盘于 `D:/m13obs/c-20261224-r1/`：G1（67 文件绑定 `main`/`full`、`PLT-TC-005` 脏 Redis 免疫 + 47 事实失配隐藏/恢复、DF `8/6/14` + 零分母 + 仅左界双页刷新）、G2（`PLT-TC-001`、`APP-TC-004`、`PLT-TC-011` 真实 Token 三代双时区双页刷新、`PLT-TC-006` 真实 Prometheus 业务规则 `9.0`；并实锤 `PLT-TC-006` `LocalPause` 断事实库返回 HTTP 200 `code=500` 生产偏差，未改生产代码）、G3（`APP-TC-001` 200/20/0 Trace + 双路准入 + 累计净 12）、G4（冲突保 7 / 更正净 9 / 同库重启净 10 / 25 键 / `response_boundaries.py`）、G5（中/英双语 Trace 列表 UI 重试徽标 + `#7` 环回 SSE 截断 + 消费契约表）、G6（双域同短号 + 同会话 `18→7→18→403` + UTF-8 9 边界 + 真实 `b5-rollback.dom.json` + 隔离 W8 基线）。
- 全局审计：全部 77 份工作包 C `*.meta.json` 67/68 冻结文件前后哈希 100% 一致、端口全部关闭；全部 32 个工作包 C H2 库经独立只读 JVM 进程冷重开验证 `0/0/0`；`20300–20699` 监听 `0`、`java`/`collector`/`prometheus` 残留 `0`、既有 Redis PID `4648` 未触碰；`suite.py check` 退出 `0`（`acceptance NOT_RUN`）。
- 生产修复 0 项，正式案净变化 0；详见[M1 工作包 C 定向补验与收口报告](../tests/observability/M1-工作包C-定向补验与收口-20261224.md)，交 04 独立复核，不自行签收，停在 M1。

**M1.4 第一步：证据映射纠偏、检查器可信性验证、02 只读源账核查与 PLT-TC-006 修复前失败基线（2026-12-24，基线 `9de33783`）**

1. **50 案分母严格对齐**：新增 `test/fixed_batch/m13/m14_cases_50.py`，1:1 对齐 04 评审 `11 §5`（SHA-256 `a2b9b311...` / 附件 `f6361a22...`）：PLT 29（`001–012, 016–028, 031–034`）+ APP 11（`001–005, 019, 040, 045, 047, 049, 050`）+ INT 10（`001–008, 013, 014`）= 50 行，程序断言唯一性、集合与前缀计数，保留上轮历史裁定（12 PASS、36 BLOCKED、1 FAIL、1 WAITING_SOURCE），纠正 `APP-TC-005/019/040` 漏项及 `APP-TC-047`、`INT-TC-001–005` 错挂 B6。
2. **检查器可信性升级与 19 项离线精确正/负例自验**：
   - 升级 `test/fixed_batch/m13/m13_checkers.py`：引入显式分层 `CheckerError` 异常类（`ValueMismatchError` / `StatusValueInconsistencyError` / `SourceMismatchError` / `ReloadStaleError` / `DuplicateKeyError` / `DfDirectionMismatchError` / `FaultMarkerMissingError` / `PromStaleSampleError` / `RollbackEvidenceError` / `RevocationError`）；修复刷新后深复制+JSON 往返旧时间戳检测（要求 `post_ts > pre_ts` 且允许新请求同值通过）；补充故障标志顺序检查（`M13PAUSED` → `M13BACK`）与 Prometheus 重启后新样本时间戳检查。
   - 升级 `test/fixed_batch/m13/m13_runtime.py`：将 `D:/m13obs/c-20261224-r1` 加入 `FORBIDDEN_MUTATION_ROOTS`；支持 `m14-artifact-freeze.json` 清单加载；修正 `ColdReadCheck.java` 统计真实 `spans` 表。
   - 运行 `test/fixed_batch/m13/m14_step1_gate.py`（输出 `D:/m14obs/m14-20261224-r1/offline/m14_step1_gate_report.json`，退出 0）：19/19 通过（6 正 + 13 负，均按精确异常类与原因校验），含 R2 `ol_13` 单条拒绝 `15 != 13`、R2 `ol_16` 单条拒绝 `18 != 16`、R2 DF 三版各精准命中 `16 direction diffs`、R3 纠正账通过、真实 Token DOM 深复制+JSON 往返旧时间戳拒绝与新时间戳同值通过。
3. **02 只读源账核查与最小旁账边界**：保持 `service-app-demo@544180c` 只读，定位受理（`TurnLifecycleMetrics.java`）、出队派发（`SessionOutboxDispatcher.java` / `JdbcOutboxEventRepository.java` / `HttpSessionEventTransport.java`）、序列化前白名单与投影预算（`DataClassificationPolicy.java` / `SafeSessionProjection.java` `MAX_LENGTH=8192` / `RedactionService.java`）；明确登记缺口（`service-app-demo` 尚未接入 M1 在线 `/v1/metrics` 发送客户端及合法父键未到暂挂队列，留待 M2 真实接线，`APP-TC-050` 保持 `WAITING_SOURCE` 边界，M1 在平台 `test/` 侧验证合成门与同消息摘要贯通）。
4. **PLT-TC-006 修复前失败测试基线与最小改动面**：
   - 新增 `observability/backend/src/test/java/com/observability/metrics/OnlineSnapshotAvailabilityTest.java`，在未修改生产代码现状下运行，记录正常基线 `FRESH 9.0`、普通 SQL 编程错误（`42S22`）继续抛出、离线分支不变，而 `metric_fact` 改名不可读与瞬时连接/超时故障在 `OnlineSnapshot.load` 抛出未捕获异常（`step1_pre_fix_test_r3.log`）。
   - **最小改动白名单（授权第二步）**：仅修改 `OnlineSnapshot.java`，在在线事实读取边界精准识别 `TransientDataAccessException` / `DataAccessResourceFailureException` / `SQLTransientException` / `SQLNonTransientConnectionException` 及 `metric_fact` 表不可读（`SQLState 42S02` / H2 `42102`），统一降级为 `MetricQueryResult.unavailable(q, "fixed-batch/unavailable")` 且同快照一致无旧值拼接；不改控制器、不吞普通 SQL 编程错、不改前端/表结构/对外协议；回退仅需 `git revert` 单文件或切回隔离 W8 基线 JAR。

**M1.4 第二步：PLT-TC-006 最小修复、统一冻结 `m14-20261224-r1` 与收口复验（2026-12-24，提交 `f428cecc` → `8db73fb8` → `d0f5d1d3` → `0a7b1dbb`）**

- **最小生产修复与原生验证**：仅修改 `OnlineSnapshot.java`（`8db73fb8`），定向回归 `OnlineSnapshotAvailabilityTest` + `FixedBatchQueryTest` 21/21 通过，M1 后端原生套件 288/288 通过，`FixedBatchStatusProbe` 7/7 通过，前端 `FixedBatchPanel.test.jsx` 3/3 + `AIInsightsPage.retry.test.jsx` 1/1 通过并全新构建 `dist/`（57 文件）。
- **单次冻结候选**：独立冻结 `m14-20261224-r1`（67 文件，入库清单 `docs/tests/observability/evidence/m14-20261224-r1/m14-artifact-freeze.json` SHA-256 `04584988cbf3591b9b5d8fa73f6591fd68b47af446273cd38889b6e3aba1a29a`，提交 `d0f5d1d3`）。
- **G1–G6 实装复验与全局清权审计**：优先通过 G2 核心门（`PLT-TC-006` `9→UNAVAILABLE→9` 单/批/中英页面刷新 + Prometheus 跳两抓重启新时间戳 `9.0`，`PLT-TC-001`、`APP-TC-004`、`PLT-TC-011`），并完成 G1（20/20 视图含刷新 + 真实 Redis 前缀脏值免疫 + 47 事实失配 + DF 8/6/14 + 加权反序 `10/1 & 90/3=25`）、G3（真实 `CUMULATIVE` `12.0` + `APP-TC-001` 双节点/同键重放/严格 401 + 四路 3+2 + 独立 2+1）、G4（并发/冲突/冷库 `ERROR` + 真实 TCP 丢响应代理/30s 断连/同库重启 9 键查账/净 10 + 25 键 + 虚拟时钟）、G5（`#5` 跃迁、`#7` 环回 SSE 截断不造 `code=2`、双语 UI 恢复徽标与真实消费方清单）、G6（多入口撤授 `18→7→18→403`、真实字段 128/256/8192B+512 字符预算、B5 回滚/恢复 UI + 隔离 W8 基线）。全部 54 份 meta 与 24/24 本批 H2 库独立冷重开清权 `0/0/0`；详见[M1.4 最小修复与收口复验报告](../tests/observability/M1.4-最小修复与收口复验-20261224.md)，交 04 独立复核，不自行签收，不进入 M2。

**M1.4-R2 第一步离线纠偏、生产异常边界实证与换版停止点（2026-12-24，基线 `658bbffe` → `0ad2f84e`）**

1. **R1 勘误与 50 案机读主表初始化**：在 [M1.4 R1 报告](../tests/observability/M1.4-最小修复与收口复验-20261224.md) 顶部补充勘误（历史 12/36/1/1、R1 摘要错报 32/17/0/1、R1 明细重算 37/12/0/1、04 权威裁定 6/43/0/1）并修正末尾空行；由 `m14_r2_cases_50.py` 从 12 附件 `matrix.review` 生成机读主表 `docs/tests/observability/evidence/m14-r2-20261224-r1/m14_r2_cases_50.json`（程序断言 50 案、29/11/10、`6 PASS / 43 BLOCKED / 0 FAIL / 1 WAITING_SOURCE`）。
2. **检查器、浏览器抓包与 29/29 离线门禁**：升级 `ui_b3_fixed.cjs`（捕获 `systemKey`/`window`/`pageUrl`）、`m13_checkers.py`（强制绑定请求上下文、缺字段直接拒绝、`response_boundaries.exercise` 校验、`CachedMetricQueryService` 真实 SHA-256 缓存键公式、独立健康对照、`GET /api/v1/admin/metric-rejections` 路由、目标字段预算、非空 W8 四状态与内容摘要）及 `m13_runtime.py`（写保护 R1 目录）；运行 `m14_r2_step1_gate.py` 29/29 通过（10 正 + 19 负，exit `0`）。
3. **7 项后端原生失败与前端首败完整归因**：核清 `IdentityIngest`（2 项）与 `ProcessExpiry`（1 项）受 M1.1 `2a0e416a` 写者绑定影响、`StoragePartialFailure`（2 项）受 M1.1 `c506cde3` Span 限长影响、`RawLlmLifecycle`（1 项）受 M1.2 `265e45fc` 拒绝诊断防泄漏影响、`AlertMultiSystemEvaluationTest` 隔离独跑 9/9 通过（exit `0`），均非 M1.4 生产回归。
4. **实锤新增生产异常边界缺陷并触发交接单 §2.2 停止条件**：`OnlineSnapshotAvailabilityTest.nonTargetTableMissingMustNotBeMaskedAsFactUnavailable` 在真实 H2 内存库实证非目标表 `m1_entry` 缺失时因 SQL 文本含 `metric_fact` 被 `OnlineSnapshot.isFactUnavailable` 误吞为 `UNAVAILABLE`（exit `1`）。未擅自改生产或换版，按交接单 §2.2 暂停会因换版作废的 `r1` 实装批次，提交最小 3 行修复建议、影响面、换版代价与二选一授权请示，详见[M1.4-R2 报告](../tests/observability/M1.4-R2-离线纠偏与定向补验-20261224.md)，交回 04 独立复核。

### 2026-12-24 M1.4-R2 修订版方案 A 修复、封版与收口复验执行记录（交回 04 独立复核）

1. **检查器闭合与测试/生产分离提交**：依据 04 评审 13 修订版方案 A 关闭全部 9 项检查器漏判并升级 `ui_b3_fixed.cjs` 发请求期 `navId`/`requestId`/`pageUrl` 绑定（离线门禁 `m14_r2a_step1_gate.py` 43/43 通过，exit `0`）；逐项深查并修订 7 项后端原生失败（独立测试提交 `08d51c7d`，零生产改动）；按唯一生产白名单独立修复 `OnlineSnapshot.isFactUnavailable`（独立生产提交 `ccd425d1`，`+15/-1`），`OnlineSnapshotAvailabilityTest` + `FixedBatchQueryTest` 24/24 绿灯。
2. **干净全量构建与唯一候选 `m14-20261224-r2` 先入库**：无争用前端全量 Vitest 163/163 通过（exit `0`，未放宽超时）+ `npm run build`（exit `0`）；后端全量 `mvn -o clean package` 2607/2607 用例 0 失败 0 错误（exit `0`）。按路径 B 冻结唯一新候选 `m14-20261224-r2`（68 文件含 `ReceiptWire.class`，清单 SHA-256 `42740c5f981c4b16d791d2cfd9a01063634b6757f9f2226c1acefa8da7876978`，入库提交 `9131c55c`，旧候选 `m14-20261224-r1` 67/67 文件未改写）。
3. **新候选全套实装与 54/54 元数据 + 23/23 库冷读清权**：在 `D:/m14obs/m14-r2a-20261224/` 上依次完成 G2（`PLT-TC-006` + `BUS-015 session-csat=0.5` + 双 raw/rule Prom 恢复、`PLT-TC-001/011/012`、`APP-TC-004`）、G1（`main`/`full` 20 视图 + bankB 冷读 + 真 Java Redis 键吻合/脏值免疫 + DF/9 轮群体/加权）、G3（真 `CUMULATIVE` 12、`APP-TC-001`、四路 3+2、双编码独立 2+1）、G4（真 `response_boundaries.exercise` 25 键转发 + 真 TCP 断连代理重启）、G5（`check_b4_attribution` + #7 SSE + #12 详情并列 + 双语 UI）、G6（`PLT-TC-034` 混放禁开、真 `/api/v1/admin/metric-rejections` ACL、目标字段预算、手机哨兵零泄露、6 包回退 SHA-256 事实内容摘要与非空 W8 4 态基线）。全局审计 54/54 `.meta.json` 验通、23/23 新建 H2 库（含全部失败首跑）只读冷读 `0/0/0`。
4. **50 案状态与收口边界**：50 案实测汇总为 **25 PASS / 24 BLOCKED / 0 FAIL / 1 WAITING_SOURCE**（`PLT-TC-006` 已由 `FAIL` 转为 `PASS`，11 行人工均 `WAITING_SOURCE`，B6 另册保留 `BLOCKED`）。详见[M1.4-R2 修订版方案 A 正式报告](../tests/observability/M1.4-R2-修订版A修复与收口复验-20261224.md)与机读台账[m14_r2a_cases_50.json](../tests/observability/evidence/m14-20261224-r2/m14_r2a_cases_50.json)，交由 04 独立复核；不自签、不推送、不提 PR、不合并、不进入 M2。

### 2026-12-24（M1.4-R3 工作包 A：离线纠偏与准入，复用冻结候选 `m14-20261224-r2`）

1. **基线复位与 A1 勘误**：依据 04《14 号独立复核》（SHA-256 `49504199…`）及机读附件（`4d03fa32…`）将 R3 唯一初值锁定为 **`8 PASS / 41 BLOCKED / 0 FAIL / 1 WAITING_SOURCE`**（29 PLT / 11 APP / 10 INT；8 免重复 + 17 B + 20 C + 5 D = 50），正式案净变化 **`0`**，生产改动 **`0`**。新建机读主表 [m14_r3_cases_50.json](../tests/observability/evidence/m14-r3-20261224/m14_r3_cases_50.json) 与子断言差集 [m14_r3_pkg_a_subassertions.json](../tests/observability/evidence/m14-r3-20261224/m14_r3_pkg_a_subassertions.json)，移除旧生成脚本硬编码通过表，保留旧报告只读并在新报告首页勘误。
2. **A2/A7 历史运行与原生卫生盘点**：完成 20 次驱动退出（6 次 0、14 次非零）、19 份汇总（6 份匹配 `f849e191`）、54 进程 meta、23 H2 库台账（[m14_r3_run_inventory.json](../tests/observability/evidence/m14-r3-20261224/m14_r3_run_inventory.json)），明确 G6-5（`g6_driver_5.log`、`b63513f3`）直接仅证实 L376 合取断言失败、邮件策略仅为代码假设且 G6-6 不得倒填 G6-5；完成 7 类 76（72 通过 + 4 跳过）、后端 2607（2555 通过 + 52 跳过，9 类 100% 归因）、前端 1574 通过 + 4 todo、默认 `target/` 偏差及 `secret_scan.py` 定位台账（[m14_r3_native_hygiene_audit.json](../tests/observability/evidence/m14-r3-20261224/m14_r3_native_hygiene_audit.json)）。
3. **A3–A6 离线门禁与 56 视图/WAL/Redis 复算**：在独立运行根 `D:/m14obs/m14-r3-05-20261224-a1/A/` 零活体跑通 **91/91** 离线门禁（保留原 43 例 + 新增 48 例；28 正 + 63 负）、离线回放 56/56 历史指标视图及 14 行双语列表、独立 WAL 解码 100% 吻合 `14附件.promWal` 并拦截 P001 首抓 3 与 P006 旧 raw、复算目录正名 `RUN-014` 键 `f8293d6c…` 拦截旧 `308614c8…`，6/6 驱动 AST 接入通过。详见[M1.4-R3 分包补验与收口报告（工作包 A）](../tests/observability/M1.4-R3-分包补验与收口-20261224.md)，已停止在 A 交回 04 复核，未经放行不进入 B/C/M2。
4. **追加并入 04《15 号工作包 D 独立复核与复用裁定》§3**：新增机读复用索引 [m14_r3_d_reuse_index.json](../tests/observability/evidence/m14-r3-20261224/m14_r3_d_reuse_index.json)，锁定 D 批 `m14-r3-02-20261224-161224-7e14d9` 只读写保护（5 案仍未解除）；在 `A-d15/` 增量运行根扩充离线门禁至 **109/109**（新增 18 例覆盖 G6-6 `accepted` 缺键默认 0、G6-5 合取失败边界、`TS` 丢弃发前见证、DF 历史方向账及夹具误用、真实 `OtlpParserService L1526-1555` `otel.events`/`EVENT_BYTE_LIMIT` 8192B 控制点与 `input_echo` 拦截），仍严格停在工作包 A 等待 04 复核，不启动 B/C。
5. **16 号复核第一批定向离线修订（申请单独放行 B-G2）**：在独立运行根 `D:/m14obs/m14-r3-05-20261224-a1/A-b1/` 先基于 `29fada09` 留证 9/9 改前误放红灯（`pre_fix_false_pass_probes.json`），再完成 A1（锁定 14 号精确 50 案集、全 50 行补齐 `requiredEvidenceKeys` 并在真实 `build_r3_ledger`/`m14_r3_generate_deliverables` 路径调用 `apply_verified_promotions`）、A3（强验请求自身 `requestedMetricIds` 覆盖六项）、A4（强验样本标签/规则不早于首次 raw/精确 `window`+`statistic` 匹配/相位间隔 `>=5000ms`，并在真实 `run_m14_g2_006_and_clock.py` 落地 5 个离线数据判定入口）、输出目录隔离（将 `A`/`A-d15` 纳入写保护并在 `mkdir` 前校验、`dry_run=True` 零写入实证）及 A2 历史结论统一，离线门禁扩充至 **132/132**；正式案净变化仍 `0`（`8 PASS / 41 BLOCKED / 0 FAIL / 1 WAITING_SOURCE`），独立提交封存交回 04 复核，**仅申请单独放行 B-G2**（B-G1 与 C 保持未准入，不改生产、不重冻、不进 M2）。
6. **17 号复核第一批统一编排修订（逐案申请放行 B-G2）**：在独立新运行根 `D:/m14obs/m14-r3-05-20261224-a2/` 先基于 `d014b57f` 留证 10/10 改前误放红灯（`pre_fix_r17_probes.json`），再将 `run_m14_g2_006_and_clock.py` 重构为单一编排函数 `run_g2_workflow(io, cfg)`（`main()` 实装与离线 `MockG2IO` 共用同一编排序、全部 5 项判定入口、默认跳过 `PLT-TC-011`/`LocalPause`/`BUS-015` 及硬停机逻辑，且 `LiveG2IO` 消除残余硬编码观测字段）；确认冻结候选 `m14-20261224-r2` 已内建 `OnlineSnapshot.barrier(2)` 同查询双变版控制点（零生产改动）；升级 A1 晋升为真实读取原件/校验真实 SHA-256/定位键与断言节点（同步升级原 `"a"*64` 正控夹具）、封口 001/006/012/004 四项反例并升级 `prepare_exclusive_run_dir` 为正面允许列表 + 受保护根双重写保护。离线门禁扩充至 **157/157**（`17附件` 15/15 裁定 100% 吻合 + 6 项 `run_g2_workflow` 端到端顺序/硬停机实证 + 56/56 历史视图回放），历史目录 `A/`、`A-d15/`、`A-b1/` 原样只读保留，正式案净变化仍 `0`（`8 PASS / 41 BLOCKED / 0 FAIL / 1 WAITING_SOURCE`），交回 04 逐案评估放行 B-G2（`PLT-TC-001`、`PLT-TC-006`、`PLT-TC-012`、`APP-TC-004`）。
7. **18 号复核后接管，限 A 共用项及 PLT-TC-001**　以 `efbe56e5` 为接管基线，测试增量 `ea54184d`。保留 §6 所述前轮记录，04 已暂缓全部四案实装。仅在同一冻结 r2 上只读核对，修订独占根、隔离环境、目录双摘要、清权与失败退出，按序列化清单核 20 键和 10 Trace，恢复真实滚动窗与独立规则的 WAL 首抓判据。沿用 14 号已接收的冷读与页面。原门禁 157/157、新增真实适配路径离线 44/44 和 10 项入口检查符合预期。反例包括错窗同总、跨源、缺规则、清权或冷读异常，首败与退出失败并存时均保留。详见[总报告 §12](../tests/observability/M1.4-R3-分包补验与收口-20261224.md)和[封存索引](file:///D:/m14obs/m14-r3-05-20261224-a3/A-index.json)。不增加原 11 行预算，人工 WAITING_SOURCE，正式案净变化 0。只向 04 申请 001 实装，006、012、004 适配层问题及 G1、C 继续暂缓。M1 未签收，M2 不启动。
8. **19 号单案实装 04-05-B001-1**　按 04 放行在 `c00fe80f` 和原 r2 上执行一次 PLT-TC-001。20 键、10 Trace 对账差集 0，正式同窗单批均 20，WAL 首两抓及各自规则均 20，独立只读冷查权限 0/0/0。驱动退出 0，Prometheus 主动停止码 1 和启动期告警见[报告 §13](../tests/observability/M1.4-R3-分包补验与收口-20261224.md)与[证据索引](file:///D:/m14obs/m14-r3-05-20261224-b001-1/B-index.json)。仅建议 04 接收该差集，正式状态未变，仍归原 PLT-WP-001，11 行人工 WAITING_SOURCE。停止于 001，未进入 006、012、004、G1、C 或 M2。
9. **20 号后离线续作 04-05-A-G2-R1**　04 已将 001 升为 PASS，50 案为 9 PASS、40 BLOCKED、0 FAIL、1 WAITING_SOURCE。05 在 cb957af1 后以 58548d8d、522e560f 修订 G2 互斥选案、006 五组抓取与恢复、012 连续变版和 004 UTC 归窗。最终 29 项离线探针符合预期，另拒绝 3 种非法选案。见[报告 §14](../tests/observability/M1.4-R3-分包补验与收口-20261224.md)、[增量台账](../tests/observability/evidence/m14-r3-20261224/m14_r3_review20_delta.json)及[封存索引](file:///D:/m14obs/m14-r3-05-20261224-ag2r1/A-G2-index.json)。本批正式净变化 0。三案实装均 NOT_RUN，等待 04 逐案复核。计入原 PLT-WP-001、002，11 行预算不变，人工 WAITING_SOURCE。未重跑 001，未进入 G1、C 或 M2。
10. **21 号实装 04-05-B-G2-2**　原 r2 上从 9b6cfc93 逐案完成 012（6 和 8 分别 119ms、147ms 可见，同查询双变版拒混）、004（1、3、2 原键补前拒封、补后三窗各一）和 006（首抓 2、显式零、三相位正式 9、两缺槽后新抓和新规则 9）。006 首次 0 秒组提前 6ms，完整保留退出 1。2be8c41d 只修测试排程及按首败续跑，未放宽判据。含首败 8 库冷核权限均 0/0/0。[报告 §15](../tests/observability/M1.4-R3-分包补验与收口-20261224.md)、[增量台账](../tests/observability/evidence/m14-r3-20261224/m14_r3_bg22.json)、[封存索引](file:///D:/m14obs/m14-r3-05-20261224-bg22/B-index.json)。申请 04 逐案复核，正式净变化 0，沿用 9/40/0/1，原 11 行只记 PLT-WP-001、002 差集，人工 WAITING_SOURCE。未进入 G1、C 或 M2。
11. **22 号离线 04-05-A-G1-1**　04 接收 G2 三项，累计 12 PASS、37 BLOCKED、0 FAIL、1 WAITING_SOURCE。05 在 9bcd12b5 后以 17ce9ec0 接入 r2 双键 Java 见证、分组选案、请求与清权检查。51 个直接反例、8 项故障注入按预期拒绝。仅申请 04 分别复核 cache 与 formula 的实装准入。bank 保留第二格缺冷点和 UTC 窗差，df 保留同群证零与逐版实证缺口。见[报告 §16](../tests/observability/M1.4-R3-分包补验与收口-20261224.md)、[50 案差集](../tests/observability/evidence/m14-r3-20261224/m14_r3_review22_g1.json)、[封存索引](file:///D:/m14obs/m14-r3-05-20261224-ag11b/A-index.json)。测试归原 PLT-WP-001、002，沿用 11 行，人工 WAITING_SOURCE。本包正式净变化 0。G1 实装、C、M2 均未启动，交 04 后停。
12. **23 号实装 04-05-B-G1-1**　05 从 f658e67e 在 r2 先跑缓存，再跑公式。缓存真实两写四读及正式 20/2050 已核。公式首轮 4 个空态视图超时，清权后以 bf3a8428 修订测试，同输入复验 10 个数据集、14 批响应、20 个视图及刷新。含首败三库独立冷核均 0/0/0。P005 仍缺仅趋势零。P009 两种写入顺序与 A005 平台分钟账的覆盖边界交 04 复核。见[报告 §17](../tests/observability/M1.4-R3-分包补验与收口-20261224.md)、[50 案台账](../tests/observability/evidence/m14-r3-20261224/m14_r3_bg11.json)、[封存索引](file:///D:/m14obs/m14-r3-05-20261224-bg11/B-index.json)。正式仍为 12/37/0/1，生产修复和正式案净变化均 0，仅原 PLT-WP-001、002 计差集。11 行预算不变，人工 WAITING_SOURCE。银行、DF、C、M2/M3 均未实跑，封存交 04 后停。
13. **24 号实装 04-05-B-G1-2**　05 以 cc553217 为基线，在原 r2 完成 A005 九键打散、P009 真实响应反序和零分母、P005 仅趋势零、P003/004 原 UTC 回放。五组 33 个反例拒绝，五库冷核均 0/0/0。预检及复算首败留存，未重跑已收项。见[报告 §18](../tests/observability/M1.4-R3-分包补验与收口-20261224.md)、[50 案台账](../tests/observability/evidence/m14-r3-20261224/m14_r3_bg12.json)、[封存索引](file:///D:/m14obs/m14-r3-05-20261224-bg12/B-index.json)。正式沿用 13/36/0/1，生产修复和正式净变化 0，原 11 行仅 PLT-WP-001、002 计差集，人工 WAITING_SOURCE。DF 限离线，调用身份与撤量边界待裁定。五项交 04 复核后停，不进入 C、M2/M3。
14. **25 号实装 04-05-B-G1-3**　05 从 784225b3 在 r2 执行 DF 固定数据两组差集。16 调用分别追到 8 请求，主答 3846→补标题 9493，32 条重复净增 0。历史 mixed 6 轮独立，合窗不报均值。同群合成六零另库缺向等待，补齐 9493/14。P007、A040 申请 04 复核。P008 同链撤销及 A047 普通缓存失效仍有缺口。见[报告 §19](../tests/observability/M1.4-R3-分包补验与收口-20261224.md)、[50 案台账](../tests/observability/evidence/m14-r3-20261224/m14_r3_bg13.json)、[封存索引](file:///D:/m14obs/m14-r3-05-20261224-bg13/B-index.json)。正式 19/30/0/1，生产修复与正式案净变化均为 0。原 11 行仅 PLT-WP-002 记差集，人工 WAITING_SOURCE。交 04 后停，未启动 Dify、C、M2/M3。
15. **26 号离线 04-05-A6-G3-1**　05 从 1cce7bf8 提交 c915bbee，在 r2 锁定 G3 九行的逐点输入和真实驱动。14 个离线正例、39 个命令级反例按预期，I001 仅引用。P017 解码差集、应用来源、联合日志及页面仍有限制。见[报告 §20](../tests/observability/M1.4-R3-分包补验与收口-20261224.md)、[台账](../tests/observability/evidence/m14-r3-20261224/m14_r3_ag31.json)、[清册](file:///D:/m14obs/m14-r3-05-20261224-ag31/A-index.json)。生产和正式净变化均 0，沿用 22/27/0/1。原 11 行内仅 PLT-WP-004、005 新增检查差集，人工 WAITING_SOURCE。交 04 分组复核后停，未启动 C 实装或 M2/M3。
16. **29 号实装 04-05-C-G3-1**　05 从 8ce67fb7 接续，9b6f47e3 与 28399997 补 Trace 发前、拒绝刷盘和 SQL 时刻判定。16 次独库实装含两次首败，14 次通过，16 库清权冷核三零。P017 部分，应用仅平台合成，I001、I006 引用。见[报告 §21](../tests/observability/M1.4-R3-分包补验与收口-20261224.md)、[台账](../tests/observability/evidence/m14-r3-20261224/m14_r3_cg31.json)、[索引](file:///D:/m14obs/m14-r3-05-20261224-cg31/C-index.json)。沿用 31 号 25/23/1/1。生产修复及正式净变化 0。原 11 行仅 PLT-WP-004、005 计新增差集，实际人工 WAITING_SOURCE。交 04 后停止。
17. **33 号 04-05-C-G3-3**　5c03993a 补实际录制规则与授权页。jn 解码拒绝与新键在线观测已留，提前落盘子退出导致清权被保护拒绝，冷查启用用户/范围/角色 3/2/3，事实 0。全停封存，余两组 NOT_RUN。见[报告 §23](../tests/observability/M1.4-R3-分包补验与收口-20261224.md)。交 04 单独裁定，正式沿 32 号，生产与正式净变化 0，人工 WAITING_SOURCE。
18. **34 号 04-05-C-G3-4**　80d77781 修订退出顺序、清权前后独立冷查及最终启动环境校验。离线主路径、7 个生命周期和 9 个环境场景按预期。jn 未接触，在线 1 冷 0 未定因，继续隔离全停。见[报告 §24](../tests/observability/M1.4-R3-分包补验与收口-20261224.md)。沿 34/14/1/1，正式净变化与生产修改 0，人工 WAITING_SOURCE。交 04 和用户裁定处置，未放行实装。
19. **35 号 04-05-C-G3-5**　aae0fb7b 在 r2 复验 JSON 负桶、JSON NaN、Proto NaN。三新库 5 事实、7 收据，撤权前后业务行一致，三库清权三零。旧批首败及冷热疑点不变。见[报告 §25](../tests/observability/M1.4-R3-分包补验与收口-20261224.md)、[逐案台账](../tests/observability/evidence/m14-r3-20261224/m14_r3_cg35.json)。沿 34/14/1/1，生产修改及正式净变化 0，人工 WAITING_SOURCE。交 04 独立复核后停。
20. **38 号 04-05-A6-I006-READY**　088d5fa3 新增独立双编码 Collector 及授权页离线入口，2 正、28 反符合预期。见[报告 §26](../tests/observability/M1.4-R3-分包补验与收口-20261224.md)、[台账](../tests/observability/evidence/m14-r3-20261224/m14_r3_i006_ready.json)。实装未启动，未见来源端游标。正式沿 36/12/1/1，生产修改及正式净变化 0，人工 WAITING_SOURCE。交 04 复核后停。
21. **39 号 04-05-C-I006-1**　沿 15c990d2 仅实采 JSON、Proto 各一次。两新库各 3 点 2500 ms，授权页首开与刷新、规则、分窗拒绝及撤权前后冷查一致。见[报告 §27](../tests/observability/M1.4-R3-分包补验与收口-20261224.md)、[台账](../tests/observability/evidence/m14-r3-20261224/m14_r3_i006_live.json)。来源游标仍缺证。沿 38 号 36/12/1/1，生产与正式净变化 0，人工 WAITING_SOURCE。交 04 复核后停。
22. **41 号 04-05-C-INDEX-1**　自 adba0530 仅并入[跨组引用](../tests/observability/evidence/m14-r3-20261224/m14_r3_cross_group_index.json)和[报告 §28](../tests/observability/M1.4-R3-分包补验与收口-20261224.md)。38 号原表 36/12/1/1 不变，06 截止 40 号，41 号仅双编码平台与来源审计。索引差异交 04，人工 WAITING_SOURCE。无复跑、无生产修改、无新增核销，停在 M1。
