# P10 真实双栈同数据对照：开发设计（1104）

状态：设计已定，实现未做。FE-11 保持 NOT_RUN。比较器组件绿不代真实双栈，不新增正式 94 分母。

对应用例：`docs/tests/observability/Jiuwen-Java高码-P10真实双栈同数据对照-测试方案与用例-1104.md`。

## 1. 独立单元（审计七要素）

| 要素 | 内容 |
| --- | --- |
| 问题 ID | P10-DUAL-STACK-1104，正式编号 FE-11 |
| 责任层 | 框架适配：openjiuwen 前端新框架与既有 8080 原栈的响应与页面一致性；不触 Core、`upstream/`、主线资金 |
| 源与依赖 | 两栈各自的本轮 release 冻结目录；只读 fixture 同一份字节；compare 场景 `case=FE-11` |
| 可失败判据 | 两栈 `fixture_file_sha256` 不等即 RED；任一字段缺失、多出、值不等即 RED；**两侧值相等但都偏离 fixture 预期**即 RED；比较器绿单独出现记 UNDECIDED |
| 回归范围 | 比较器 14 项组件用例保留；真实双栈为独立门 |
| 原生准出 | 见 §7，未达成前 FE-11 保持 NOT_RUN |
| 停止点 | 设计评审通过前不动实现；真实双栈窗口需独占端口 |

## 2. 同一 fixture 源与两个不同名的摘要

- fixture 是只读输入：同一份文件，两栈各自读取同一份字节，不复制后修改。
- **`fixture_file_sha256`**：只读 fixture 文件的 SHA256，是「两栈是否读同一份输入」的唯一判据；另记 `fixture_dataset_id` 与 `record_count` 作为说明字段，不参与同源判定。
- **`compare_normalized_digest`**：比较器对「归一化后的对照内容」算出的摘要，用于报告可核与差异定位；**它不是 fixture 摘要，也不得拿它证明两栈同源**。
- 两者必须分别命名、分别落盘、分别引用，禁止合并成一个含糊的 `digest`。
- 任一栈的 `fixture_file_sha256` 不同，结果 RED，原因 `fixture-drift`，不得开始字段对照。
- **现有比较器的 `fixture_sha` 不能冒充 `fixture_file_sha256`**：仓库里 `test/observability/jiuwen_dual_stack_compare.py` 现有的 `fixture_sha` 是「去掉自引用字段后对 body 做规范化」得到的摘要，不是 fixture 文件的字节哈希。实现时必须二选一：① 把该旧字段明确重命名/映射为 `compare_normalized_digest`；② 另写一个独立函数对 fixture 原始字节算 `fixture_file_sha256`。**禁止把旧 `fixture_sha` 直接当同源判据**，否则字节不同的两份 fixture 只要规范化后相同就会被误判同源。
- fixture 内的账户、金额、日期固定；禁止为某一栈单独改写数据来凑一致。

## 3. 两栈同时启动

- 原栈与 Jiuwen 栈同时运行，各自使用独立端口、独立数据目录、独立库；不共享可写库。
- 两栈都从冻结目录启动，manifest 与 SHA 按 P06 §3.6.2 口径核验（路径集合 + 每文件 SHA）。
- 任一方不是本轮冻结制品，记 `source-unbound`，整组 RED。
- 端口窗口按 P06 §3.7 **现行口径**执行：窗口所有权锁 + 启动前检查 + 每层真实绑定/就绪核验 + 失败只回收自有进程。**不得称「预占」或宣称操作系统层面的持续占用**；任一层不可用整套 `exit 1`。
- 原栈端口沿用 8080；Jiuwen 栈端口以本轮 manifest 为准，不在设计里写死。
- **原栈 release 来源（已定案）**：优先用主线提供的已合格冻结版；若无合适版本，外包也可按明确源锁 + 私有依赖 + 原质量门自建。**由谁构建不决定「自己跟自己比」**，对照有效性由独立实现、夹具预期与真实运行来源决定；因此不必等原栈版本到位才开始夹具接入与组件工作。

## 4. API JSON 对照

逐字段对照，字段集固定：

| 字段类 | 对照规则 |
| --- | --- |
| 状态与类型 | 完全相等（如 card kind、business status、turn status） |
| 业务固定标识（夹具可预期） | 按夹具预期值比对（如夹具给定的账户号、产品 ID、卡类型）；这些值在两侧必须等于夹具预期，不靠「两边相等」判定 |
| 运行身份链（运行时生成） | 各侧内部自洽即可（session / turn / operation / card 在同一侧内互相引用成立）；**不要求两栈字符串全等**，也不得拿夹具 ID 去卡运行时 ID |
| 金额与币种 | 完全相等；格式化差异按同一数值语义归一后比较 |
| 产品与风险 | 完全相等（产品 ID、风险等级、风险提示文案归一后） |
| 收益率 | 完全相等；小数位与百分号形式归一后按数值比较，禁止四舍五入后比较 |
| 空值处理 | `null`、空串、缺键、`[]` 必须显式区分并各自对照；不得把缺键当 `null` |
| 文案 | 归一空白与不可见字符后相等；禁止模糊匹配 |
| 时间戳 | 两栈同机 API↔API 容差 **200 ms**；API↔DOM 容差 **1500 ms**。理由见下方；超出容差即 DIFF |
| 数组顺序 | 顺序敏感；除非字段声明为集合，按多重集比较并记排序差异 |

**时间容差取值理由**：两栈同机部署，JSON 毫秒序列化最多截断 1 ms，剩余余量留给两栈 JVM 调度与 GC 抖动；故 API↔API 取 200 ms。API↔DOM 之间多出浏览器渲染与回放，取 1500 ms 覆盖一帧到数次渲染。**这两个是预设阈值，不是实测上限**，阶段 E 真实双栈若稳定超差，按 DIFF 处理并回写该值与依据，不得为了变绿放大容差。

**容差方向**：`API↔API` = 左栈 API 返回值与右栈 API 返回值之间的差；`API↔DOM` = **同一栈内**该栈 API 值与它自己 DOM 值之间的差。不要把「左栈 API ↔ 右栈 DOM」当同一类比较。

**业务标识的正确做法**：用**共同测试案例（fixture 标识）关联两边** —— 同一 `case=FE-11` 与同一 `fixture_file_sha256` 说明两栈吃的是同一份输入；各侧再各自核验自己的身份链（会话、轮次、办理单、卡片）是否自洽。**不得要求两栈的 session / turn / operation / card ID 字符串全相等**，它们本来就由各自实现生成。

**两侧同错值必须判红**：对照不能只证明「两边相等」。每个字段先与 fixture 预期值核对，再与另一栈核对；**两侧都返回同一个错误值（同错）时判 RED，原因 `shared_wrong_value`**。只有「两侧相等且等于 fixture 预期」才能记 `EQUAL`。

每个字段输出 `EQUAL`、`NORMALIZED_EQUAL`、`DIFF`、`MISSING_LEFT`、`MISSING_RIGHT` 之一。任一 `DIFF` 或 `MISSING_*` 未被批准，整组 RED。禁止把缺失字段跳过。

**`shared_wrong_value` 是组级原因码，不是字段级结果**：字段级仍可记 `EQUAL`（两栈该字段值相等），但整组判 RED；报告必须同时给出两侧实际值与夹具预期值，便于看出「错在哪、错得一样」。

## 5. 原 UI DOM 对照

- 用真实浏览器打开原 UI，执行同一组用户步骤；DOM 抽字段，不用截图代替字段。
- 字段至少包含卡片类型、主文案、金额、按钮、办理入口与完成状态；与 API 对照字段一一对应。
- DOM 断言只证明页面呈现，不证明业务成功；业务成功仍看 API 与根终态。
- 页面出现 API 里没有的字段，记 `extra_dom_field`，整组 RED。

## 6. 负控

1. 两栈 `fixture_file_sha256` 不同：RED `fixture-drift`。
2. 其中一栈用桩或旧制品：RED `source-unbound`。
3. 比较器忽略一个缺失字段：RED `unapproved_missing`；或**两侧都返回同一个错误值**：RED `shared_wrong_value`（同一 ID 两个变体，保持 12 条口径）。变体②的注入缝：**复制一份独立 fixture 作为预期基线**（不改共享原件），把该用例的预期值改成与两侧实际返回都不同的值；两栈仍读同一份输入副本，`fixture_file_sha256` 保持相等，只有「预期 vs 实际」不一致，从而只触发同错判红，不触发 `fixture-drift`。
4. 页面用 mock fetch 贴出卡片：RED `mock_dom`。
5. API 有卡片、页面无卡片：RED `missing_dom`。
6. 卡片重复或顺序打乱：RED `card_order` 或 `card_duplicate`。
7. 只有比较器 14 项绿、没有真实栈原件：UNDECIDED，不得写 FE-11 PASS。

负控的预期 RED/UNDECIDED 由用例断言判为通过，不混进整套的 UNDECIDED 计数；整套 `undecided` 只统计「正控应 PASS 却无定论」的用例。

## 7. 原生准出

全部满足才算 FE-11 闭环：

1. 两栈同时从冻结目录启动，manifest 与 SHA 可核（路径集合 + 每文件 SHA）。
2. 两栈 `fixture_file_sha256` 相同；`compare_normalized_digest` 单独记录、不用于同源判定。
3. API 逐字段无未批准 DIFF、MISSING；`shared_wrong_value` 按组级原因判红（字段级相等不等于通过），两侧相等且等于 fixture 预期才算 `EQUAL`。
4. 原 UI DOM 逐字段对照无未批准差异；时间差在 200 ms（API↔API）/ 1500 ms（API↔DOM）容差内。
5. 负控各一条，全部按预期 RED 或 UNDECIDED，且预期负结果由断言判为通过。
6. 证据含两栈原始响应、DOM 抽取、截图或等价原件、退出码；原栈 release 由主线提供或按 §3 定案自建均可，但必须记录构建来源与源锁。

## 8. 问题处理及跟踪记录

| 编号 | 问题 | 处置 |
| --- | --- | --- |
| P10-P-01 | 比较器 14 项组件绿曾被当成真实双栈结论 | 本设计 §6 第 7 条固定为 UNDECIDED；FE-11 保持 NOT_RUN |
| P10-P-02 | 仓内没有近期真实双栈运行目录 | 真实双栈窗口另开；本批不产生运行证据 |
| P10-P-03 | 原栈冻结来源未定 | 已定案：优先主线已合格冻结版；无合适版本时外包按明确源锁 + 私有依赖 + 原质量门自建。由谁构建不决定对照有效性（见 §3） |
| P10-P-04 | 两栈共用可写库会互相污染 | §3 固定独立数据目录与独立库 |
| P10-P-05 | 曾要求两栈 session / turn / operation / card ID 全相等 | 作废；改为共同测试案例关联两边、各侧内部身份链分别核验、业务固定标识按夹具比对 |
| P10-P-06 | 字段集漏了风险、收益率、空值处理 | 已补入 §4 字段类 |
| P10-P-07 | 只证明「两边相等」不能排除两侧同错 | 补负控 `shared_wrong_value`；只有两侧相等且等于 fixture 预期才算 EQUAL |
| P10-P-08 | 时间容差无数值无理由 | 定为 API↔API 200 ms、API↔DOM 1500 ms，并写明是预设阈值、阶段 E 需实测回写 |
| P10-P-09 | fixture 摘要与比较器摘要混成一个 digest | 拆为 `fixture_file_sha256`（同源判据）与 `compare_normalized_digest`（比较器归一化摘要） |
| P10-P-10 | 比较器命令与现有入口不一致 | 改为 `--fixture --legacy --jiuwen --report` |
| P10-P-11 | 现有 `fixture_sha` 是规范化 body 摘要，被当成文件字节哈希用 | §2 明确它只能映射为 `compare_normalized_digest`，或另写独立实现算 `fixture_file_sha256`；禁止直接当同源判据 |
| P10-P-12 | `shared_wrong_value` 被写进字段级结果枚举 | 改为**组级原因码**：字段级可 `EQUAL`，整组判 RED，报告给出两侧实际值与预期值 |
| P10-P-13 | 容差理由写「同 NTP 源」且未说明比较方向 | §4 删「NTP」；明确 API↔API 为左栈与右栈之间、API↔DOM 为同一栈内部；身份链与夹具可预期标识拆两行 |
| P10-P-14 | A08 变体②只说「两侧同错」，没给注入缝 | §6 第 3 条补：复制独立 fixture 作为预期基线，两栈仍读同一副本、`fixture_file_sha256` 相等 |
| P10-P-15 | 三处数据源业务值互不相同（夹具 12345.67 / 原栈种子 350000.00 / Jiuwen 上游 12800.50），按默认数据开栈必然全 RED 且无法区分实现错与数据源不同 | 用户 2026-11-07 定案方案 A `load-fixture`；合同写入决策、预期来源边界、两栈装载计划、冲突处理与 `FIXTURE_LOAD_MISMATCH` 进门闸；装载物层已自证 | 已定稿（C17–C19 PASS） |
| P10-P-16 | 1105 窗口 A 端口表未列 18411 controller，而该口与 P05 共用 | 定稿合同补 18411（`sharedWithP05`）与两次实测快照；01:11 复查 P05 全栈已释放 | 已定稿（端口闸保留，开栈仍等用户信号） |
| P10-P-17 | 字段清单散落在设计与比较器常量两处，易漂移 | `fixtures/p10_dual_stack_contract.json` 作唯一字段清单；离线预检强校验与 `AMOUNT_FIELDS`/`RATE_FIELD`/`DOM_FIELDS` 一致 |
| P10-P-18 | 身份键、日志、指标分区只有口径没有实现 | 合同标 `implemented=false`，只定稿参与集合与判定规则；执行实现留到窗口 |
| P10-P-19 | 方案 A 的「独立库」在两栈都不存在：原栈页面数据由 `MockBankingService` 硬编码（余额 78650.00），Jiuwen 由 `BankTools` 硬编码（12800.50，已弃用、仅历史） | 用户 2026-11-07 批准最小接缝；两栈各加纯 JDK 只读读取器 + 默认关闭开关（`p10.fixture.enabled` / `P10_FIXTURE_ENABLED`）+ `tmp/test` 白名单；关闭时原硬编码分支一行未改；自证 17/17 PASS。**2026-11-08 修订**：Jiuwen 接缝位置由上游 `BankTools` 改为 adapter `P10FixtureSeam` 接入 `BankWorkflowComponents#format_balance/filter_risk`（原位置喂不进夹具），`BankTools.balance()/wealthRecommendation()` 接缝弃用 |
| P10-P-20 | 原栈 `fund_product` 无年化收益率列，装库无法承载 `annualRatePct` | 登记 `MAPPING_GAP`：接缝直接读数据集，该字段不经库表；装库路径仍缺列，合同保留 `approved=false` |
| P10-P-21 | 库非空与重复装载无现成规则 | 事先写死：无回执拒绝、同哈希幂等复用、异哈希重钉、仅 `tmp/test` 内可 `--reset`；已实测 |
| P10-P-22 | 接缝若默认打开会改变现网行为；清理若走回收站不释放磁盘 | 六条约束落地：默认 `false`、只读、仅 `tmp/test`、收尾恢复 `false` 并留证据、不改对外契约、失败即抛不回退；预检新增 C22 强校验。当轮中间产物按「`Remove-Item -Recurse -Force` 永久删除、仅留最终预检与装载/回读报告」写入定稿 §4.7 第 6 步 | 已定稿（C22 PASS，反证命中 `SEAM_TOGGLE_DEFAULT`） |
| P10-P-23 | 窗口缺显式三段与进程级装载判据：易把「配置改回字符串」当恢复、把「读取器自证」当已装载 | `p10_window_phases.py` 三段（open/compare/restore，每阶段开完时点+开关值+对照项数；恢复三条件：读取器不加载、原字面量在位、回退分支在位；window 模式未接钩子即拒）；`p10_stack_load_evidence.py` 定义 PL-1..PL-5、24 项一一对齐、`actualSource=PROCESS`、合成证据单列 `SELFCHECK_PASS`；预检 C23/C24 | 已定稿（离线自检 PASS；真实进程装载 NOT_RUN） |
| P10-P-24 | 双栈窗口无可执行启动体；自建所有权判据会与 P05 漂移 | `scripts/observability/p10-dual-stack-window.ps1`（`-Mode validate` 默认 / `selfcheck` / `window -ConfirmRun`）+ `window-ownership.ps1`（判据逐字抽取自 `run-p05-sse-window.ps1`，原脚本不动）；11 组件 owner 记录（pid/命令行/启动时刻/端口/所属栈）；复用现有 m2 与现有 release/target 产物；失败回收矩阵；离线自检 `SELFCHECK_PASS`；`p10_window_phases.py --mode window` 改为委托启动器（`WINDOW_CONFIRM_REQUIRED`） | 已实现（默认不起进程；真实开窗 NOT_RUN） |

见 `Jiuwen-Java高码-P10双栈同数据源与对照表定稿-1107.md`（同数据源标识、逐字段对照表、允许差异 D1–D10、开栈前置清单与离线自检）。

## 9. 文档自检

`python scripts/observability/table_pipe_audit.py` 退出码 0（1104 本批写完后实测，合计真缺陷行 0）。1104 审查后阶段 A 修订 §2/§3/§4/§6/§7/§8；复核返修再改 §2（旧 `fixture_sha` 边界）、§4（容差方向与两行拆分、`shared_wrong_value` 组级）、§6（A08 变体②注入缝）、§8，结果见返修批末次实测。
