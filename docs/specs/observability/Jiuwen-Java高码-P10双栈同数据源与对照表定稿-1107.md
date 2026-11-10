# Jiuwen Java 高码 — P10 真实双栈同数据对照：同数据源与逐字段对照表定稿（1107）

- 类型：P10 离线准备定稿（只读设计/脚本骨架，不开栈、不占端口、不起 java/python 服务）
- 上游：`docs/specs/observability/Jiuwen-Java高码-P10真实双栈同数据对照-开发设计-1104.md`、`docs/tests/observability/Jiuwen-Java高码-P10真实双栈同数据对照-测试方案与用例-1104.md`
- 机器可读合同：`test/observability/fixtures/p10_dual_stack_contract.json`（`schema=p10-dual-stack-contract-v1`，唯一字段清单）
- 离线预检：`test/observability/p10_offline_preflight.py`
- 本轮结论：同数据源（方案 A 已定案）、逐字段对照表、允许差异清单、开栈前置清单定稿；装载物层自证 PASS（两栈各 24 项全 EQUAL）；栈内库接缝已实现、默认关闭、只读、仅 `tmp/test`，接缝自证 17/17 PASS；真实开栈等用户信号（18411 已释放；可用内存多次读数 161 → 216 → 712 MB、本轮复跑 1731–2149 MB，始终未达 4000 MB 阈值）

---

## 1 同数据来源固定

### 1.1 一轮一源：两栈读同一份字节

| 项 | 固定值 |
| --- | --- |
| 用例 | `FE-11` |
| 输入与预期基线（同一文件） | `test/observability/fixtures/jiuwen_dual_stack_fixture.json` |
| 文件字节 SHA-256（钉住） | `741d30c85848b36ddc561e720dfd4d0b45c05fe1988dcff7405a1ed72aafcd96` |
| fixtureId / datasetVersion | `fe11-dual-stack-1102` / `2026-11-02` |
| 记录数 | account=1、risk=1、products=3 |
| 一轮输入次数 | 1（不重跑、不为凑绿改数据） |
| 两栈读取方式 | 各自只读打开同一绝对路径；不复制后修改 |

**同一份 = 同一文件字节哈希**，不是“字段看起来一样”。`fixture_file_sha256` 不等即整组 RED（`fixture-drift`），不进入字段对照。

### 1.2 同源标识与校验方式

| 标识 | 作用 | 校验方式 | 是否同源判据 |
| --- | --- | --- | --- |
| `fixture_file_sha256` | 两栈是否读同一份输入 | 预检与窗口各复算一次原始字节 SHA-256，两侧声明值必须相等 | 是（唯一判据） |
| `round_run_id` | 本轮绑定 | runId = run 根目录名；两栈 runId **必须不同**，相同即 `SHARED_ORIGINAL` | 是 |
| `release_binding` | 来源绑定 | 每栈各自 manifest（路径集合 + 逐文件 SHA）+ runId + release + 进程身份；非本轮冻结制品即 `source-unbound` | 是 |
| `fixture_dataset_id` | 说明字段 | 与 fixture 声明比对，写入报告 | 否 |
| `record_count` | 说明字段 | 与 fixture 实际段计数比对 | 否 |
| `compare_normalized_digest` | 报告可核 / 差异定位 | 去自引用字段后 body 规范化摘要，单独落盘 | 否（不得替代字节哈希） |

校验顺序：文件哈希 → 自引用摘要 → 段计数 → 两侧 release 绑定 → 端口/内存前置 → 开栈。任一步失败不进入下一步，不把“组件通过”扩写为“双栈通过”。

### 1.3 方案 A 定稿：夹具 → 各栈独立数据集

**定案（2026-11-07，用户书面）**：采用 `load-fixture`。两栈各自把同一份夹具数据集载入自己的独立数据集，夹具兼作预期基线；理由是它把「同数据」落到可校验字节哈希 + 各自独立数据集上，方案 B 重钉要动既有种子、回归面更大。

装载与自证（实现：`test/observability/p10_dataset_load.py`）：

| 步骤 | 命令 | 产物 |
| --- | --- | --- |
| 1 生成 | `build --target legacy/jiuwen --out-dir <run>/<stack>-data` | `dataset.json`（夹具 account/risk/products 无损 + `fixtureFileSha256` + `fixtureBodyDigest` + `expectationSource=fixture`）与 `load-receipt.json` |
| 2 回读自证 | `verify --dir <run>/<stack>-data` | `load-report.json`：24 项逐字段比对（身份 3 + account 4 + risk 2 + products 3×5） |
| 3 进门闸 | 预检 `--load-report <run 目录>` | 两栈报告必须 `PASS` 且 `mismatchCount=0`，否则 `FIXTURE_LOAD_MISMATCH`，不得进入字段对照 |

冲突处理（事先写死，代码同版实现）：

| 情形 | 判定 |
| --- | --- |
| 目录已有数据集且无回执 | `REFUSED DATASET_NOT_EMPTY_UNMANAGED`，不覆盖；仅窗口私有目录允许 `--reset` 重建 |
| 重复装载（回执夹具哈希相同且数据集摘要自洽） | `REPEAT_LOAD_REUSED` 幂等复用，不重写 |
| 重复装载但夹具哈希不同 | `REFUSED FIXTURE_REPIN`，先重钉合同再谈装载 |
| 装载路径不在 `tmp/test` 内 | `REFUSED OUTSIDE_TMP_TEST`，禁止写主库/用户目录 |
| 原子性 | 单次写 `dataset.json`、回执最后写，失败不留半份 |

逐字段核验规则：金额/最低起购/年化收益率按 Decimal 精确比较不四舍五入；文案只归一空白后精确比较；null/空串/缺键/`[]` 四态分开；多字段 `EXTRA_FIELD`、缺字段 `MISSING_FIELD` 均判不一致；产品数组顺序敏感；任一非 `EQUAL` 即 `FIXTURE_LOAD_MISMATCH`。

**预期来源边界（合同写死）**：预期只从夹具取；禁止从任一栈实际输出回填、禁止从左/右响应生成预期、禁止从回执或装载产物反推、禁止两侧相等即认绿。

### 1.3.1 栈内库接缝（已实现，默认关闭，只读）

接缝按 2026-11-07 用户书面批准落地，六条约束全部落到代码、配置与合同里：默认 `false`、只读、仅 `tmp/test/**`、窗口收尾恢复 `false`、不改对外契约、可一键回退。

| 栈 | 接缝文件与接入点 | 开关（默认） | 数据开关 | 关闭时行为 |
| --- | --- | --- | --- | --- |
| 原栈 | `src/main/java/com/mobileagent/app/fixture/P10FixtureDataset.java`；接入 `MockBankingService.accountBalanceQuery()` / `wealthFilter()` | `p10.fixture.enabled` / 环境变量 `P10_FIXTURE_ENABLED`（默认 `false`，`application.yml` 写死 `false`） | `p10.fixture.dataset-path` / `P10_FIXTURE_DATASET` | 原硬编码分支一行未改：可用余额 78650.00、总余额 328650.00、理财 `switch` 原样 |
| Jiuwen | `demo/mobile-bank-jiuwen-java/adapter/workflow-bank/src/main/java/com/bankdemo/jiuwen/workflow/P10FixtureSeam.java`；接入 `BankWorkflowComponents#format_balance`（L96-97）与 `#filter_risk`（L41-52） | `P10_FIXTURE_ENABLED` / `p10.fixture.enabled`（默认 `false`） | `P10_FIXTURE_DATASET` | 原分支一行未改：`accountOverview()` 常量（328650.00 / 78650.00，均已作废、仅历史关闭态）、本地目录过滤原样。**`BankTools.balance()`（12800.50）已弃用**：agent 模式不经该路径，原接缝位置喂不进夹具（FE-11 实测） |

> **接缝位置修订（2026-11-08）**：Jiuwen 接缝已由上游 `BankTools` 移到 adapter（见上行）；`BankTools.balance()` / `wealthRecommendation()` **不再承载接缝**，P10-P-19 同步修订。权威登记见 `00-外包专项差分-P06P05P10-1104.md` §5（待主线并入 00 索引）。
> **作废标注（2026-11-08）**：本表「关闭时行为」列的 `328650.00` / `78650.00` / `12800.50` 为历史关闭态字面量，均已按账户口径裁定作废（认 DB `customer_account`），仅用于说明默认关闭时原分支不变，**不得作为业务真值**。

约束与失败语义：

| 约束 | 实现 |
| --- | --- |
| 只读 | 只读 `dataset.json`；运行期不回写、不刷业务状态，除读取外无副作用 |
| 仅 `tmp/test` | 默认根 `<user.dir>/tmp/test`；显式根（`p10.fixture.root` / `P10_FIXTURE_ROOT`）实路径末端必须为 `tmp/test`；越界抛 `P10_SEAM_OUTSIDE_TMP_TEST` / `P10_SEAM_ROOT_NOT_TMP_TEST` |
| 失败即报 | 缺路径 `P10_SEAM_DATASET_PATH_MISSING`、不可读 `P10_SEAM_DATASET_UNREADABLE`、非法 `P10_SEAM_DATASET_INVALID`（含 `expectationSource` 必须 `fixture`）；不静默回退 |
| 默认关闭 | 自证 17 项全 PASS；关闭路径的原字面量由静态断言钉住，零差异可核 |
| 收尾恢复 | `tmp/test/p10-seam-selfcheck-1107/seam-toggle-evidence.json` 记录 default-off / enabled-for-check / restored-off 三个时点；窗口脚本未恢复 `false` 即窗口失败 |

读取器为纯 JDK 实现（内置最小 JSON 解析器），不引第三方依赖，因此不碰用户 `.m2` 也能离线自证。

**仍存缺口**：`customer_risk.db` 的 `fund_product` 无年化收益率列（`MAPPING_GAP`）——接缝直接读数据集，该字段不经库表；走装库路径仍需加列。

**边界（不得误读）**：接缝自证只证明两栈读取器在 JVM 内按开关读数据集（`seamRuntimeLoad=NOT_RUN`、`stackDbLoaded=false`）；**不等于**两栈已启动并装载同数据，FE-11 仍为 NOT_RUN。

---

## 2 逐字段对照表

字段名与比较器实现常量对齐（预检 `C-CONTRACT-CODE-DRIFT` 强校验）：`AMOUNT_FIELDS`、`RATE_FIELD`、`DOM_FIELDS` 任一漂移即预检 FAIL。

### 2.1 API↔API（`partitions.api`，已实现）

| 组 | 字段 | 参与方式 | 判定规则 |
| --- | --- | --- | --- |
| 状态与类型 | `cardType`、`businessStatus`、`turnStatus` | schema-probe | 精确相等；两侧 schema 都无该字段时整组 `NOT_APPLICABLE_SCHEMA` 并在报告点名；只一侧缺即 `MISSING_*` 判 RED |
| 业务固定标识 | `risk.level`、`products[].id`、`products[].risk` | fixture-fixed | 归一后必须等于夹具预期，两侧相等且等于预期才算绿 |
| 运行时身份 | `sessionId`、`turnId`、`requestId`、`traceId`、`attemptId`、`operationId`、`leafTaskId`、`cardId` | runtime-evidence | 只核各侧内部自洽；**禁止跨栈字符串相等比较**，禁止拿夹具 ID 卡运行时 ID |
| 金额与币种 | `account.balance`、`account.availableBalance`、`products[].minAmount`、`account.currency`、`products[].currency` | fixture-fixed | Decimal 精确相等，不舍入；币种单独相等 |
| 收益率 | `products[].annualRatePct`、`products[].annualRateUnit` | fixture-fixed | 逐侧声明单位后归一为同单位再精确相等；缺声明 `AMBIGUOUS_UNIT` 判红 |
| 空值 | `risk.assessmentNote` | fixture-fixed | null / 空串 / 缺键 / `[]` 四态分开判定；缺键不得当 null |
| 文案 | `account.accountLabel`、`products[].name` | fixture-fixed | 仅归一空白与不可见字符后精确相等，禁止模糊匹配 |
| 时间戳 | `createdAt`、`updatedAt`、`atMs` | schema-probe | 容差 200 ms（API↔API）；两侧都无该组字段时 `NOT_APPLICABLE_SCHEMA` 点名；不得丢弃时间字段 |
| 数组顺序 | `products[]` | fixture-fixed | 顺序敏感；本轮不声明任何集合型数组 |

### 2.2 API↔DOM（`partitions.dom`，已实现）

| 组 | 字段 | 判定规则 |
| --- | --- | --- |
| 页面卡片 | `cardType`、`title`、`amount`、`button`、`entry`、`completed` | 与 API 一一对应；容差 1500 ms（API↔DOM）；`source` 必须 `fetch`/`api`/`real`，mock 判 `mock_dom`；API 有卡片页面无卡片 `missing_dom`；重复 `card_duplicate`；乱序 `card_order`；页面多出字段 `extra_dom_field` |

### 2.3 身份键（`partitions.identity`，规则定稿，窗口内实现）

| 组 | 字段 | 判定规则 |
| --- | --- | --- |
| 轮次身份 | `session_id`、`turn_id`、`request_id`、`trace_id`、`attempt_id`、`trace_sampled` | 各侧非空且引用自洽；`missing_key` → UNDECIDED；未采样允许 `trace_id=null` 且 `trace_sampled=false`，不得伪造 |
| 事件顺序 | `event_seq` | 同一请求内单调；重复 `event_seq_duplicate` / 倒序 `event_seq_regressed` 记 UNDECIDED 并保留原序列 |
| 办理身份 | `leaf_task_id`、`operation_id`、`attempt`、`projection_version`、`state` | 各侧非空、引用自洽；跨栈不比较字符串 |

身份键集合与 P05 最小字段契约一致：`session_id`、`turn_id`、`request_id`、`trace_id`、`attempt_id`、`trace_sampled`、`event_seq` 不得少键。

### 2.4 日志（`partitions.logs`，规则定稿，窗口内实现）

| 组 | 字段 | 判定规则 |
| --- | --- | --- |
| 确定性字段 | `event_type`、`status`、`safe_projection.intent`、`safe_projection.channel` | 按 turn 聚合后集合与取值归一相等 |
| 日志身份 | `session_id`、`turn_id`、`trace_id`、`sequence`、`producer`、`system_key` | 只核各侧非空、自洽、sequence 单调；`producer`/`system_key` 按侧登记，不跨栈比较 |

### 2.5 指标（`partitions.metrics`，规则定稿，窗口内实现）

| 组 | 指标 | 判定 |
| --- | --- | --- |
| 业务事实计数 | `turn.count`、`card.count`、`product.count`、`tool.invocation.count`、`distinct.tool.name.set` | 两侧相等且等于夹具预期 |
| 运行指标 | `latency.p50/p90/p99`、`token.usage`、`throughput`、`cpu`、`gc`、`jvm.heap`、`uptime`、`otlp.sampled`、`otlp.dropped`、`metric_fact.rows`、`event_seq.max` | **只记录不比较**；不因不同判红（抖动 / 采样 / 指标目录 ID 未分配 G-M01 待决） |

---

## 3 允许差异清单（事先写死）

| # | 差异类 | 作用范围 | 理由 | 验证方式 |
| --- | --- | --- | --- |
| D1 | 金额展示格式 | `amountCurrency` | 千分位、货币符号、尾零、整型/浮点 | 归一后 Decimal 精确比较，不四舍五入 |
| D2 | 收益率单位声明 | `rate` | pct 与 ratio 两种写法 | 各侧声明单位；缺声明判 `AMBIGUOUS_UNIT`，不猜 |
| D3 | 文案空白 | `text` | 空白与不可见字符 | 只归一无害字符后精确相等 |
| D4 | 时间戳容差 | `timestamp` | 同机两 JVM 调度、GC、毫秒截断 | API↔API 200 ms、API↔DOM 1500 ms，超差即 DIFF |
| D5 | 运行时身份取值 | `runtimeIdentity` | session/turn/request/trace/attempt/operation/card 各栈自生成 | 只核各侧自洽，不跨栈比字符串 |
| D6 | 实现标签 | `logs` | `service.name`、`producer`、线程/进程元数据 | 按侧登记后记录，不跨栈比较 |
| D7 | 日志级别映射 | `logs` | 两侧级别映射可能不同 | 同侧跨层一致才有效，跨栈不比较 |
| D8 | 模型文案与摘要 | `logs` | `safe_projection` 文案由各栈模板与模型生成 | 不比较文案；业务值回到 API 字段 |
| D9 | DOM 定位属性 | `dom` | `data-*` 格式随实现不同 | 只用于关联 turn 与卡片，不参与字段比较 |
| D10 | 声明但两侧均缺字段 | `schema-probe` | 冻结响应 schema 尚未包含 | 整组 `NOT_APPLICABLE_SCHEMA` 并在报告点名；只一侧缺仍判 RED |

**绝不允许**：漏字段/多字段/缺键当 null；两侧相等但都偏离夹具预期（`shared_wrong_value`）；舍入比较或为凑绿放大容差；忽略表跳过字段；mock fetch 贴卡；API 有卡片页面无卡片；卡片重复或乱序；两侧共用同一 manifest/制品/响应/runId；用组件层结果冒充真实双栈结论。

---

## 4 开栈前置清单

### 4.1 端口

| 类别 | 端口 | 说明 |
| --- | --- | --- |
| 原栈 | 8080 | 原栈后端（设计固定） |
| 原栈 | 18180 | 原 UI 页面服务（不复用 5173） |
| Jiuwen | **18411** | workflow-bank controller，**与 P05 共用** |
| Jiuwen | 15173 | 新框架 UI |
| Jiuwen | 18500–18507 | 八个 agent（载体默认 18200–18207 偏移 300） |
| Jiuwen | 19190、19191 | 观测平台后端（避 P06 19090/19091） |
| Jiuwen | 19419、19421 | collector OTLP / metrics（避 P06 19319/19321） |
| Jiuwen | 14328、14330 | export tap / ingest tap（两口互斥） |
| Jiuwen | 16479 | Jiuwen Redis（避 P06 16379 与共享 6379） |
| Jiuwen | 18199 | mock reranker（避 P06 18099） |
| Jiuwen | 19399 | 确定性 fixture 模型（避 P06 19299） |
| 不起 | 18410 | gateway，P05 同口径 chain-excluded，UI 直连 18411 |
| 禁止 | 6379 | 共享 Redis，只观察不连接不写入不停止 |

规则：启动前一次性只读检查全部端口；任一被占即不建目录、不起任一层（`port-occupied`）；查询异常不得当空闲；每层监听 PID 必须等于本层登记 PID 且该层自身就绪信号成立（端口 OPEN 不算就绪）；失败只回收本轮登记的自有进程。

### 4.2 实测快照（2026-11-07，只读 netstat；两次读数）

| 端口 | 首测（约 01:05） | 复查（01:11） |
| --- | --- | --- |
| 18411 | java PID 28168 占用（P05 controller） | **已释放** |
| 19080/19081 | java PID 1324 占用（P05 backend） | 已释放 |
| 16389 | memurai PID 15876 占用（P05 Redis） | 已释放 |
| 18477 | node PID 3228 占用（P05 UI） | 已释放 |
| 19318/19320 | PID 27784 占用（P05 collector） | 已释放 |
| 19309 | PID 20688 占用（P05 桩模型） | 已释放 |
| 6379 | redis-server PID 4524 占用（系统共享 Redis） | 仍占用，禁止触碰 |

复查确认 PID 28168/1324/15876/3228 均已退出：P05 全栈在本轮期间收尾，P10 的端口阻塞已清除；但**开栈仍等用户信号**，且可用内存未达阈值。

P10 声明端口组与上表除 18411 外零交集；18477/19080/19081/16389/19318/19320/19309/9333 均不冲突（P10 用 18180、19190/19191、16479、19419/19421、19399）。

复跑追加读数（同日 `--check-ports`）：P10 声明端口全部无监听；`18200–18204` 由 PID 10224/16168/496/9852/26572 持有——非 P10 声明端口（P10 用 18500–18507），属另一窗口载体默认段，不构成阻塞；6379 PID 4524 仍在，禁止触碰。

### 4.3 目录（全部 create-only，禁止复用）

`tmp/test/p10-window-A-<runId>/` 下：`lock`（窗口所有权）、`legacy-data`、`legacy-logs`、`jiuwen-data`、`jiuwen-outbox`、`jiuwen-logs`、`evidence`、`browser-profile`。**不建私有 m2 目录**（2026-11-08 用户指令：Maven 依赖复用现有 `~/.m2/repository`，P05 已证明一份私有副本约 3 GB，磁盘经不起）；构建只允许 `-Dmaven.repo.local=<现有仓库>`，窗口目录不再复制依赖副本。

### 4.4 内存阈值

| 时点 | 阈值 | 当前 |
| --- | --- | --- |
| 开栈前可用内存 | ≥ 4000 MB | 2647 → 3263 → 2136 → 1174 → 161 → 216 MB（六次读数均低于阈值）；用户复核 712 MB / 16082 MB（2026-11-07）；本轮复跑 1731 / 2149 MB → 整窗 BLOCKED |
| 任一层启动后 | ≥ 2500 MB | 未开栈 |

用户复核同时给出：D 盘剩余 **6.88 GB**；另有 java 进程 PID 22908（421 MB）在跑。开窗排不上，先完成接缝再等。

**开窗前磁盘复测（2026-11-07，`Win32_LogicalDisk` 与 `fsutil volume diskfree` 双口径一致）**：C 盘 **8.78 GB**、D 盘 **30.80 GB** 空闲（D 总 377 GB，已用 346.20 GB；同批 `fsutil` 报 33,074,794,496 bytes）。D 盘在数小时内出现 6.88 → 49.76（用户一小时前）→ 33.76 → 30.80 GB 的波动（后两次为同一轮复测的两次读数，间隔约数分钟，仍掉 2.96 GB），**不是 P10 线造成**：P10 自有 `tmp/test/p10-*` 合计 <1 MB，D 盘回收站 308.9 MB / 2447 个文件。前一版报的 5.58 / 6.75 是当时点读数，已确认不是笔误、也不是量错盘（同一盘符同一口径复测一致），属于**第三类：数字真的在变（时点差异）**；D 盘当前写者未归因（`writer=NOT_ATTRIBUTED`），非本线进程所为。

低于阈值即不建目录、不起进程；阈值是预设门槛，不是实测上限，调整必须同批改合同与本文并说明理由。

### 4.5 依赖与串行约束

- 两栈各自冻结目录 + manifest（路径集合 + 每文件 SHA + release + 进程身份），Jiuwen 端口写死在 manifest。
- 两栈各自的 fixture 数据集装载器：`test/observability/p10_dataset_load.py`（方案 A 已定稿；栈内库接缝已实现且默认关闭，见 §1.3.1）。
- 真实 Chrome + 独立 browser-profile；采集/比较用 Python 3，窗口入口用 PowerShell 7。
- **18411 与 P05 串行**：P05 收尾并确认该口与其登记进程全部释放前，P10 不开栈。
- 与 P06 C 段端口组零交集，两窗口串行；同一时刻只允许一条栈或一个浏览器上下文。

### 4.6 开窗前最终检查清单（全部满足才可开窗）

| # | 检查项 | 判定 | 本轮状态 |
| --- | --- | --- | --- |
| 1 | 可用内存 ≥ 4000 MB（开窗前 10 分钟内实测） | `GlobalMemoryStatusEx.freeMB` | **未达**（712 / 1731 / 2149 MB） |
| 2 | D 盘剩余空间满足窗口目录 + 私有 m2 | 实测 ≥ 2000 MB | PASS（复测 **30.80 GB** 空闲，`Win32_LogicalDisk` 与 `fsutil` 一致；开窗时按当下读数重测） |
| 3 | P05 已收尾，18411 与登记进程全部释放 | `netstat -ano` 无 18411 监听 | 待确认 |
| 4 | 声明端口（8080/18180/18411/18500–18507）全空 | `p10_offline_preflight.py --check-ports` | 本轮 PASS（`declaredOccupied` 为空；18200–18201 属他窗口，不冲突） |
| 5 | 6379 与其他窗口共享资源**未被触碰** | 只读快照见 PID 4524，不做停/连/写 | PASS（只读观测） |
| 6 | 两栈装载报告 PASS 且 `mismatchCount=0` | `p10_dataset_load.py verify` × 2 | PASS（各 24 项 EQUAL） |
| 7 | 接缝自证 PASS 且开关默认关闭 | `p10_seam_selfcheck.py` | PASS（17/17，`seam-toggle-evidence.json` 三时点） |
| 8 | 预检 PASS（含 C22 接缝约束） | `p10_offline_preflight.py --check-ports --load-report …` | PASS（缺陷 0） |
| 9 | 窗口目录 create-only、锁目录已登记、私有 m2 目录就位 | 预检 C13 | PASS（未建目录，仅校验规则） |
| 10 | 窗口脚本含「开关打开→对照→恢复 false」三段并落证据 | `test/observability/p10_window_phases.py` 离线三段 | PASS（open/compare/restore 各 PASS，含开/关时点、开关值、对照项 44/44/0；恢复证明见 §4.8） |
| 11 | 进程级装载证据（`stackDbLoaded=true`） | `p10_stack_load_evidence.py --validate <evidence>` | 判据与落盘结构已定稿、离线自检 9/9 PASS；**真实进程装载 NOT_RUN**（尚未开窗） |

清单中第 1、11 项未满足或未执行（第 2 项已由复测改为 PASS），因此**不开窗**；等用户信号后再按本清单逐条复测。

### 4.7 窗口执行顺序（含当轮收尾清理，例行步骤）

1. 预检：`p10_offline_preflight.py --check-ports`（含 C22/C23/C24）→ `p10-dual-stack-window.ps1 -Mode validate`（端口/产物/内存，起进程前最后一道）→ 建窗口目录（create-only）→ 写锁。
2. 装载：两栈各自 `p10_dataset_load.py build --target <stack> --out-dir tmp/test/p10-window-A-<runId>/<stack>-data` → `verify` 两栈必须 PASS。
3. 接缝打开：窗口脚本显式设 `P10_FIXTURE_ENABLED=true` + `P10_FIXTURE_DATASET=<run>/<stack>-data/dataset.json`，把「打开」时点写入 `<run>/evidence/seam-toggle.json`；接缝只读，不回写数据集。
4. 开栈与对照：`p10_window_phases.py --mode window --confirm-run --fixture-dataset <run>/<stack>-data/dataset.json` 委托启动器按组件顺序开栈（原栈后端 → 原 UI → workflow-bank → 八个 agent），每层 READY 后复测可用内存并留读数；对照段按 §2 字段表执行。
5. 收尾恢复：`P10_FIXTURE_ENABLED=false`，复跑 `p10_seam_selfcheck.py` 确认 `restored_off` 为 PASS，把「关闭」时点写入同一证据文件；未恢复即窗口失败，禁止留着开关开着的进程。
6. **当轮清理（强制例行）**：删除本轮中间产物——`<run>/<stack>-data/dataset.json` 副本、临时/重复报告、失败与反证目录、`classes-*` 编译产物。用 `Remove-Item -Recurse -Force` 永久删除，**不放回收站**（回收站不释放实际空间）。仅保留：最终 `preflight.json`、两栈 `load-receipt.json` + `load-report.json`、`seam-toggle.json`、对照报告与试验证据。
7. **禁止删除**：本定稿文档、`test/observability/fixtures/p10_dual_stack_contract.json`、`jiuwen_dual_stack_fixture.json`（哈希钉住的基准）、全部脚本本体。
8. 清理后在收尾报告写明：删除清单、各自体积、合计释放、C/D 剩余空间。

### 4.8 进程级装载证据（判据、落盘结构与离线自检）

**要回答的问题**：哪两个进程真的把夹具数据装进了自己的运行态。取值全部只读，采集在开窗时执行：

1. **进程身份**：`Get-CimInstance Win32_Process` 按声明端口对应 PID 取 `Name/CommandLine/CreationDate`；`CommandLine` 必须含启动时注入的 `P10_FIXTURE_ENABLED=true` 标记，否则不能证明该进程受开关控制。
2. **端口绑定**：`netstat -ano` 中该 PID 监听端口 ∈ 声明集合（legacy `8080/18180`；Jiuwen `18411`）。
3. **开关与数据集**：开关为 `true`；数据集绝对路径落在 `<repo>/tmp/test` 内；`dataset.json` 的 SHA-256 等于同目录 `load-receipt.json` 的 `datasetSha256`。
4. **逐项实际值**：从该进程的 HTTP 响应 / SSE / 页面 DOM 取 24 个字段的实际值，**不得**用夹具值填充，每条记 `actualSource=PROCESS`。

**落盘结构**：每栈一份 `<runRoot>/evidence/stack-load-<stack>.json`（schema `p10-stack-load-evidence-v1`）：

| 字段 | 内容 |
| --- | --- |
| `process` | `pid / name / startedAt / port / cmdlineSha256 / marker` |
| `switch` | `enabled / datasetPath / datasetSha256` |
| `dataset` | `path / sha256 / expectationSource=fixture / insideTmpTest` |
| `alignment` | `loadReport / loadReceipt / reportFieldCount=24 / matched=24` |
| `items[]` | `field / expected / actual / actualSource=PROCESS / result=EQUAL` |

**判据 PL-1..PL-5**：进程身份与端口、开关与路径白名单、数据集哈希、逐项 PROCESS 实际值、与 `load-report.json` 的 24 项一一对齐（多/少/重复均 FAIL）。

**离线自检**：`python -X utf8 test/observability/p10_stack_load_evidence.py --selfcheck` → 两栈正例 + 7 条反例（开关关、哈希不符、路径越界、缺标记、值不符、实际值来自夹具、少一项）全部命中预期缺陷码；结论单列 `SELFCHECK_PASS`，**合成证据不得当真实装载证据**。

**开窗时用法**：采集器按上表写文件 → `--validate <file>`；只有 `PASS` 才可把 `stackDbLoaded` 置 `true`。当前仍为 `NOT_RUN`。

**窗口三段**：`p10_window_phases.py` 离线自检已 PASS（open 44 项、compare 44 项+跨栈 22 项、restore 0 项）。`--mode window` 现委托启动器：**不带 `--confirm-run` 时只做启动器离线校验并返回 `WINDOW_CONFIRM_REQUIRED`（exit 2），不启动任何进程**；带 `--confirm-run` 才调用启动器真开窗。恢复段证明由「读取器不加载 + 原硬编码字面量在位 + 回退分支在位」三条件构成。

### 4.9 两栈启动器（已实现，默认不启动）

| 项 | 内容 |
| --- | --- |
| 启动器 | `scripts/observability/p10-dual-stack-window.ps1`（`-Mode validate` 默认 / `selfcheck` / `window -ConfirmRun`） |
| 公共判据 | `scripts/observability/window-ownership.ps1`：`Start-OwnedProcess`、`Get-Listeners`、`Test-PidIdentity`、`Get-ProcessTreeIds`、`Enter-RunLock`/`Claim-RunRoot`、`Wait-HttpPredicate`/`Wait-TcpPort`、`Test-ListenerOwned` 逐字抽取自 `run-p05-sse-window.ps1`（同判据、不另起一套；P05 原脚本不动） |
| 组件与端口 | 原栈 `legacy-backend` 8080（`/actuator/health` UP）、`legacy-ui` 18180（vite，200）；Jiuwen `jiuwen-workflow` 18411（`runtime-info.ready=true`）、`jiuwen-agent-18500..18507` 八个 agent（TCP） |
| owner 记录 | 每进程写 `<run>/evidence/owners.json`：`name/stack/pid/createdAt/startedAt/commandLine/ports/stdout/stderr` |
| m2 | 复用现有 `~/.m2/repository`（`-Dmaven.repo.local`）；**不建私有副本**；`m2` 目录不再创建 |
| 确认闸 | 无 `-ConfirmRun` 时任何模式都不调用 `Start-OwnedProcess`；`selfcheck` 专门验证该闸 |
| 原栈构建 | `target` 无 jar 时记 `BUILD_REQUIRED`；只有 `window -ConfirmRun -BuildLegacy` 才用现有 m2 执行 `mvn package` |

**失败路径与收尾（`Invoke-P10Recycle`，判据同 P05）**：

| 情形 | 收尾 |
| --- | --- |
| 预检失败（端口被占 / 共享口未释放 / 产物缺 / 内存不足） | **不建 run 目录、不起任何进程**，`validate` 记缺陷并 exit 1；`window` 抛 `PREFLIGHT_FAIL` 或 `MEMORY_FLOOR_NOT_MET` |
| 某进程起不来（`Start-Process` 抛错） | 记 `evidence/failure.json` 的 `failedAt`；对本轮已登记进程按逆启动序回收 |
| READY 超时 | 同上；`probe.ready` 附进程 CPU/WS 快照，区分「慢」与「死」；`process_exited` 立即失败 |
| 监听者不是自己的进程树 | 记 `foreign_listener`，按失败处理并回收本轮进程，**不杀外部监听者** |
| 回收时 PID 创建时刻不符 | 记入 `skipped`（`IDENTITY_MISMATCH`），不停止该 PID；`recycle-receipt.verified=false` |
| 收尾校验 | 回收后 30 s 内复查声明端口全部释放、本轮 PID 全部退出；`skipped>0` 即判未验证 |
| 中断/异常 | `finally` 释放锁；异常路径同样走回收并落 `failure.json` |

**离线自检（`-Mode selfcheck` → `tmp/test/p10-dual-stack-window-1108/selfcheck.json`）**：语法解析（两脚本 AST 0 错误）、端口清单与冲突（声明 11 口全空、与 6379 无交集）、所有权/回收 dry-run（本进程身份匹配、假 PID 判 `pid_not_found`、创建时刻不符判 `creation_time_mismatch`、进程树含自身）、锁与领取往返（双锁被拒、`.run-claim` 生成）、确认闸拒绝——结论 `SELFCHECK_PASS`，`runtime=NOT_RUN`。

**只有真开窗才能证的**：两栈进程实际 READY、`owners.json` 的 PID 与真实监听一致、`restoreProof` 的进程内行为、`stackDbLoaded=true`/PL-1..PL-5、FE-11 逐字段对照、时长与峰值内存。以上本轮全部 `NOT_RUN`。

---

## 5 脚本骨架与离线自检状态

`p10_offline_preflight.py` 本轮只实现离线部分：

| 检查 | 内容 | 状态 |
| --- | --- | --- |
| C01–C02 | 合同可读、schema、case=FE-11 | PASS |
| C03–C06 | 夹具存在、文件字节 SHA 钉住、自引用摘要、段计数 | PASS（哈希与钉住值一致） |
| C07 | 分区/组结构、参与方式与规则取值、组内字段唯一 | PASS |
| C08 | 合同字段名与 `AMOUNT_FIELDS`/`RATE_FIELD`/`DOM_FIELDS` 对齐 | PASS |
| C09 | 身份键覆盖 P05 七键；运行时身份只允许侧内比较 | PASS |
| C10–C11 | 允许差异完整性、禁止忽略字段、禁止项非空 | PASS（10 条差异，无 ignoreField） |
| C12 | 端口：语法、去重、禁止 6379、声明与 P05 共用 | PASS（只读快照，未绑定） |
| C13 | 目录：位于 `tmp/test`、create-only、含 lock 与私有 m2 | PASS |
| C14 | 内存阈值取值合理 | PASS |
| C15 | `--run-root` 给定且已存在 → 拒绝复用 | NOT_RUN（本轮未给 run 根） |
| C16 | `--launch` 一律拒绝（`LAUNCH_NOT_IMPLEMENTED_OFFLINE_PREP`） | 已固化为拒绝 |
| C17 | 方案 A 已定稿：`decision=load-fixture` + 定案日期与依据 | PASS |
| C18 | 预期来源边界：只从夹具取，禁止回填/反推/同错认绿 ≥ 4 条 | PASS |
| C19 | 装载计划两栈八项齐全，进门闸为 `FIXTURE_LOAD_MISMATCH` | PASS |
| C20 | 栈内库接缝登记完整（含证据与批准状态）；未实现却标已批准即 FAIL | PASS（2 处 `implemented` + 1 处 `mapping-gap`） |
| C21 | `--load-report`：两栈报告必须 PASS、`mismatchCount=0`、夹具哈希与合同一致 | PASS（本轮两栈 24 项全 EQUAL） |
| C22 | 接缝开关约束：`defaultEnabled=false`、`allowedRoot=tmp/test`、只读、收尾恢复、两栈开关名、禁止项 ≥3、自证脚本存在 | PASS（反证：默认改 true → `SEAM_TOGGLE_DEFAULT` + `SEAM_TOGGLE_READONLY`） |
| C23 | 窗口三段：阶段序 `open/compare/restore`、每阶段四证据字段、恢复三条件、脚本存在、`windowMode=NOT_IMPLEMENTED_OFFLINE`、`fe11=NOT_RUN` | PASS（反证：阶段序改 open/restore → `WINDOW_PHASES_ORDER`） |
| C24 | 进程级装载证据：schema、PL-1..PL-5、24 项、`actualSource=PROCESS`、合成结论单列、`runtime=NOT_RUN`、证据路径模板 | PASS（反证：`runtime` 改 PASS → `STACK_LOAD_RUNTIME`） |

预检不启动服务、不监听端口、不写用户 `.m2`、不触碰 6379；`--check-ports` 只做一次 netstat 只读快照。

### 5.1 本轮实测（2026-11-07）

| 命令 | 结果 |
| --- | --- |
| `p10_dataset_load.py build --target legacy` | 退出码 0；`LOADED`；`datasetSha256=164e7bf4…ae859`；`stackDbLoaded=false` |
| 同目录再次 `build --target legacy` | 退出码 0；`REPEAT_LOAD_REUSED`（幂等复用，未覆盖） |
| `p10_dataset_load.py build --target jiuwen` | 退出码 0；`LOADED`；`datasetSha256=2b872197…da497` |
| `p10_dataset_load.py verify --dir legacy` / `--dir jiuwen` | 退出码 0；两栈均 `PASS`，各 24 项 `EQUAL`、`mismatchCount=0` |
| 反证 3：把 `records.account.balance` 改成 12345.68 后 `verify` | 退出码 1；`FIXTURE_LOAD_MISMATCH`，`mismatchCount=2`（金额 DIFF + 数据集自摘要 DIFF） |
| 反证 4：删除回执后对既有数据集 `build` | 退出码 1；`REFUSED DATASET_NOT_EMPTY_UNMANAGED` |
| 反证 5：`build --out-dir docs/...` | 退出码 1；`REFUSED OUTSIDE_TMP_TEST`，未创建目录 |
| 反证 6：预检喂入被篡改的 legacy 报告 | 退出码 1；`FIXTURE_LOAD_MISMATCH`（`mismatch=1`） |
| 反证 7：合同 `seamToggle.defaultEnabled` 改 `true`、`readOnly` 改 `false` | 退出码 1；`SEAM_TOGGLE_DEFAULT` + `SEAM_TOGGLE_READONLY` |
| 接缝自证：`p10_seam_selfcheck.py` | 退出码 0；17/17 PASS：默认关闭、显式关闭、开启后与夹具一致（两栈）、文件越界与根越界拒绝、缺路径拒绝、恢复 `false` |
| 窗口三段：`p10_window_phases.py`（offline） | 退出码 0；open/compare/restore 三段全 PASS；对照项 44 / 44（跨栈 22）/ 0；恢复证明 `readerLoaded=false` + 原字面量在位 + 回退分支在位；`fe11=NOT_RUN` |
| 窗口模式反证：`p10_window_phases.py --mode window` | 退出码 2；`WINDOW_LAUNCH_HOOK_NOT_WIRED`（未接启动钩子前拒绝，避免误报已开窗） |
| 进程级装载证据自检：`p10_stack_load_evidence.py --selfcheck` | 退出码 0；两栈正例 + 7 条反例全命中；`verdict=SELFCHECK_PASS`；合成证据标记 `synthetic=true`，真实装载仍 `NOT_RUN` |
| 反证 8：合同 `windowPhases.phases` 改 `open/restore`、`runtime` 改 `PASS` | 退出码 1；`WINDOW_PHASES_ORDER` + `STACK_LOAD_RUNTIME` |
| 最终预检：`--check-ports --load-report tmp/test/p10-offline-prep-1107/reports` | 退出码 0；`verdict=PASS`；缺陷 0；含 C22/C23/C24；两栈装载报告 PASS（各 24 项 EQUAL，`seamStatus=SEAM_IMPLEMENTED`）；声明端口占用为空；可用内存 1731 / 2149 / 2395 / 2991 / 3061 MB（五次复跑读数，均低于阈值） |
| 当轮清理：见 §4.7 第 6 步 | `p10-offline-prep-1107/` 下 `rehearsal/`、`bad-report/`、`mutated-contract.json`、`preflight-bad*.json`（合计约 0.06 MB）；`p10-seam-selfcheck-1107/` 下 `classes-legacy/`、`classes-jiuwen/`、`src/`（约 0.05 MB）；清理后仅留 `preflight.json`、`reports/{legacy,jiuwen}` 四个报告文件、`seam-selfcheck.json`、`seam-toggle-evidence.json`；本轮三段/装载证据自检再清 `reports-src/`、`mutated-phases.json`、`preflight-bad3.json`、`classes-*`、`src`（约 0.09 MB），保留 `phase-evidence.json`、`p10-stack-load-evidence-1107/selfcheck.json`；C 盘 5.58 GB / D 盘 6.75 GB 剩余。**工具层把删除动作落进回收站，实际空间释放需手动清空回收站** |
| 反证 1：合同 `fixtureFileSha256` 改 `deadbeef` | 退出码 1；`FIXTURE_REPIN_REQUIRED` |
| 反证 2：`--launch` | 退出码 1；`LAUNCH_NOT_IMPLEMENTED_OFFLINE_PREP` |
| `p10_dual_stack_test.py` | 退出码 0；25 条组件用例 PASS=25；层级 COMPONENT、运行态 NOT_RUN |
| `table_pipe_audit.py` | 退出码 0；合计真缺陷行 0 |

原件：`tmp/test/p10-offline-prep-1107/preflight.json`（最终）、`tmp/test/p10-offline-prep-1107/reports/{legacy,jiuwen}/{load-receipt.json,load-report.json}`、`tmp/test/p10-seam-selfcheck-1107/{seam-selfcheck.json,seam-toggle-evidence.json}`。当轮排练目录 `rehearsal/`（两栈 `dataset.json` 副本）、`bad-report/`、`mutated-contract.json`、`preflight-bad*.json` 已于本轮按清理例行永久删除（见 §4.7 第 6 步），因此上表中引用这些路径的命令属历史记录，产物不再留存。装载物 24 项全 EQUAL 只证明「夹具→数据集→回读」链路与冲突处理；接缝自证只证明 JVM 内读取器按开关取数；两者**都不等于**栈内库已装载（`stackDbLoaded=false`），FE-11 仍保持 NOT_RUN。

---

## 6 停止点

- 本轮完成：同数据源固定、逐字段对照表、允许差异清单、开栈前置清单、方案 A 装载与自证（装载物层）、预检 C17–C24、栈内库接缝落地（默认关闭、只读、仅 `tmp/test`、收尾恢复）与接缝自证 17/17 PASS、开窗前最终检查清单（§4.6）、窗口三段脚本离线自检 PASS（§4.8）、进程级装载证据判据与结构定稿 + 离线自检 9/9 PASS（§4.8）、**两栈启动器 `p10-dual-stack-window.ps1` 落地（默认不起进程、`-ConfirmRun` 显式闸、失败回收矩阵、离线自检 `SELFCHECK_PASS`，§4.9）**。
- 未做（等用户信号）：窗口目录创建；两栈开栈；进程级装载（`stackDbLoaded=true`，当前 NOT_RUN）；真实对照执行（FE-11 NOT_RUN）；身份/日志/指标分区实现；`fund_product` 年化收益率列映射缺口。
- 真实开栈前置：接缝已实现并默认关闭（开窗须显式打开并复跑自证）；可用内存 ≥ 4000 MB（多轮实测 712 / 1731 / 2149 / 2395 / 2991 / 3105 / 3138 / 3453 / 3473 MB，均低于阈值）；P05 已收尾且 18411 释放；原栈 `target` 无 jar，开窗需 `-BuildLegacy`（复用现有 m2，不复制副本）。
- 下一步：等用户开窗信号；在此之前不建目录、不起进程、不占端口、不提交 commit、不碰 6379 与 `.m2`。

---

## 7 问题处理及跟踪记录

| 编号 | 问题 | 处置 | 状态 |
| --- | --- | --- | --- |
| P10-P-15 | 三处数据源业务值互不相同（夹具 12345.67 / 原栈种子 350000.00 / Jiuwen 上游 12800.50，已弃用、仅历史），按默认数据开栈必然全 RED | 用户定案方案 A `load-fixture`；合同写入决策、预期来源边界、两栈装载计划与冲突处理 | 已定稿（C17–C19 PASS） |
| P10-P-16 | 既有 1105 窗口 A 端口表未列 18411 controller，而 P05 正占用该口 | 合同补充 18411（sharedWithP05）与两次实测快照；01:11 复查 P05 全栈已释放，端口阻塞清除 | 已定稿（端口闸保留，开栈仍等用户信号） |
| P10-P-17 | 字段清单曾经散落在设计文档与比较器常量两处，易漂移 | 合同作为唯一字段清单，预检强校验与比较器常量一致 | 已定稿（C08 PASS） |
| P10-P-18 | 身份键、日志、指标分区的执行实现尚不存在 | 本轮只定稿参与集合与判定规则，`implemented=false` 明示 | 待窗口实现 |
| P10-P-19 | 方案 A 的「独立库」在两栈都不存在：原栈页面数据由 `MockBankingService` 硬编码（余额 78650.00），Jiuwen 由 `BankTools` 硬编码（12800.50，已弃用、仅历史） | 接缝已落地：两栈各加纯 JDK 读取器 + 默认关闭开关 + `tmp/test` 白名单；关闭路径原字面量一行未改。**2026-11-08 修订**：Jiuwen 接缝位置由上游 `BankTools` 改为 adapter `P10FixtureSeam` 接入 `BankWorkflowComponents#format_balance/filter_risk`（原位置喂不进夹具），`BankTools.balance()/wealthRecommendation()` 接缝弃用 | 已实现（自证 17/17 PASS，默认 `false`）；接缝位置修订已登记 |
| P10-P-20 | 原栈 `fund_product` 无年化收益率列，装库无法承载 `annualRatePct` | 登记为 `MAPPING_GAP`；接缝直接读数据集，该字段不经库表；走装库路径仍需加列 | 缺口保留（合同 `approved=false`） |
| P10-P-21 | 库非空与重复装载无现成规则 | 事先写死：无回执 → `DATASET_NOT_EMPTY_UNMANAGED`；同哈希 → `REPEAT_LOAD_REUSED`；异哈希 → `FIXTURE_REPIN`；仅 `tmp/test` 内允许 `--reset` | 已定稿并实测（反证 4/5 命中） |
| P10-P-22 | 接缝若默认打开，会改变两栈现网行为；若清理走回收站，磁盘不释放 | 开关默认 `false` + 预检 C22 强校验 + 自证含 `restored_off`；当轮清理写入 §4.7 第 6 步，要求 `Remove-Item -Recurse -Force` 永久删除 | 已定稿（C22 PASS；反证命中 `SEAM_TOGGLE_DEFAULT`） |
| P10-P-23 | 窗口缺「开→对照→恢复」显式阶段与进程级装载判据，容易把「配置改回字符串」当成已恢复、把「读取器自证」当成已装载 | 三段脚本 `p10_window_phases.py`（每阶段四证据字段、恢复三条件、window 模式未接钩子即拒）+ 进程级证据 `p10_stack_load_evidence.py`（PL-1..PL-5、24 项一一对齐、`actualSource=PROCESS`、合成结论单列）；预检 C23/C24 | 已定稿（离线自检 PASS；真实进程装载仍 NOT_RUN） |
| P10-P-24 | 双栈窗口没有可执行启动体：`--mode window` 只能拒绝，两栈各自启动命令散落在 P05 脚本与上游 target 之间；若自建一套所有权判据会与 P05 漂移 | 新增 `p10-dual-stack-window.ps1` + `window-ownership.ps1`（判据逐字抽取自 P05，不改原脚本）；11 个组件 owner 记录、`-ConfirmRun` 显式闸、失败回收矩阵、离线自检 `SELFCHECK_PASS`；`p10_window_phases.py --mode window` 改为委托启动器（拒绝码变 `WINDOW_CONFIRM_REQUIRED`）；预检 C23 改校验启动器/确认闸/自检结论 | 已实现（默认不起进程；真实开窗仍 NOT_RUN） |
| P10-T-07 | 允许差异若靠事后解释，等于放水 | 10 条差异事先写死，含验证方式，禁止 ignoreField | 已定稿（C10 PASS） |
