# P10 真实双栈同数据对照：测试方案与用例（1104）

2026-11-10 共享底座验证入口见[主线并发准出测试用例](Jiuwen-Java高码-主线并发准出测试用例-1110.md#双栈共享底座验收)。B7-47 的两银行 SSE 受控检索、真实 Embedding、同 UI 和平台四信号独立登记。本文的 P10 fixture 与 FE-11 保留既定判据。

对应设计：`docs/specs/observability/Jiuwen-Java高码-P10真实双栈同数据对照-开发设计-1104.md`。

2026-11-09 对齐真实窗口。历史子项见 [P10 窗口证据清单](../../../.trae/specs/p10-window-side-fix/checklist.md)，第 10 节为最新闭包补测。

## 1. 范围与非范围

测的是两真实栈在同一只读 fixture 上的 API 与页面字段一致性，以及比较器不能被单独当作签收证据。

不测业务金额正确性，不测性能，不测 P09 办理漏斗。不新增正式 94 分母。

## 2. 执行方式

```powershell
pwsh -File scripts/observability/p10-dual-stack-window.ps1 -Mode validate
pwsh -File scripts/observability/p10-dual-stack-window.ps1 -Mode window -ConfirmRun -CaptureDom -RunId <runId>
python -X utf8 test/observability/jiuwen_dual_stack_compare.py --fixture <fixture> --legacy <左栈原件> --jiuwen <右栈原件> --report <runRoot>/compare.json
```

命令示例省略制品、配置与自有资源参数。真实命令显式绑定本次 manifest，窗口根由启动器 create-only 生成。OFF 对照用独立新 run 和 `-SwitchOff`，保持同一制品闭包。细则见 [窗口规格](../../../.trae/specs/p10-window-side-fix/spec.md)。

## 3. 判定

- 字段级结果只能是 `EQUAL`、`NORMALIZED_EQUAL`、`DIFF`、`MISSING_LEFT`、`MISSING_RIGHT`。`SHARED_WRONG_VALUE` **不是字段级结果，是组级原因码**：字段级可 `EQUAL`，整组判 RED。
- 存在未批准的 `DIFF`、`MISSING_*`，或组级原因 `SHARED_WRONG_VALUE` 即整组 RED。
- 只有比较器组件绿、没有两栈原件时记 UNDECIDED，不得写 PASS。
- 负控的预期 RED/UNDECIDED 由用例断言判为通过，不混进整套的 UNDECIDED 计数；整套 `undecided` 只统计「正控应 PASS 却无定论」的用例。
- 签收要求 `failed=0`、`blocked=0`、`undecided=0`。

## 4. 正控用例

| ID | 触发方式 | 期望结果 | 必须同时成立的不变量 |
| --- | --- | --- | --- |
| P10-A01 | 两栈同读一份 fixture，先比文件摘要 | PASS | 两栈 `fixture_file_sha256` 完全相等；`compare_normalized_digest` 单独记录、不用于同源判定 |
| P10-A02 | 同一组查询分别打两栈，采 API JSON | PASS | 字段集一致（含金额、币种、产品、风险、收益率、空值处理）；无未批准 DIFF；用同一 `case` 与 `fixture_file_sha256` 关联两边，各侧身份链分别自洽 |
| P10-A03 | 时间戳归一后比较 | PASS | 时区与精度统一；API↔API 容差 200 ms（左栈 API 与右栈 API）、API↔DOM 容差 1500 ms（同栈内 API 与其 DOM）；超出容差即 RED；不丢弃时间字段 |
| P10-A04 | 真实浏览器打开原 UI，抽 DOM 字段 | PASS | DOM 字段与 API 字段一一对应；无 `extra_dom_field` |
| P10-A05 | 同一 run 重复一次请求 | PASS | 卡片不重复；顺序稳定；两次字段相等 |

## 5. 负控用例

| ID | 触发方式与注入缝 | 期望结果 | 必须同时成立的不变量 |
| --- | --- | --- | --- |
| P10-A06 | 右栈 fixture 换成另一份字节 | RED，原因 `fixture-drift` | 不进入字段对照；两份 `fixture_file_sha256` 都写进报告 |
| P10-A07 | 右栈改用桩或旧制品 | RED，原因 `source-unbound` | 不写 PASS；旧制品 SHA 与 manifest 一并保留 |
| P10-A08 | 两个变体：① 比较器配置忽略一个缺失字段；② 两侧都返回同一个错误值（用独立 fixture 副本把该用例预期值改成与两侧实际值不同，两栈仍读同一副本） | ① RED `unapproved_missing`；② 组级 RED `shared_wrong_value` | 变体①缺失字段出现在报告里，不静默跳过；变体②两栈 `fixture_file_sha256` 仍相等、不触发 `fixture-drift`；不得因「两侧相等」记 EQUAL |
| P10-A09 | 页面用 mock fetch 贴卡片 | RED，原因 `mock_dom` | 网络请求台账可见桩路径；DOM 不算真实 |
| P10-A10 | API 有卡片、页面无卡片 | RED，原因 `missing_dom` | 两栈原件都在；不以 API 单独通过 |
| P10-A11 | 页面卡片重复或顺序打乱 | RED，原因 `card_duplicate` 或 `card_order` | 计数与顺序如实记录；不去重凑绿 |
| P10-A12 | 只跑比较器 14 项组件用例 | UNDECIDED，原因 `component_only` | 不产生 FE-11 PASS；正式账本不变 |

## 6. 证据

每个 run 写 `left-api.json`、`right-api.json`、`left-dom.json`、`right-dom.json`、`compare.json`、`manifests.json` 与 `console.txt`。报告只引用本次 run 目录、退出码与墙钟。

## 7. 原生准出与状态

原生准出沿用设计第 7 节。历史窗已有局部实测，当前闭包未形成 A01–A12 逐案签收。FE-11 尚未准出，正式 94 = 85 PASS / 2 FAIL / 6 NOT_RUN / 1 SKIP。

## 8. 问题处理及跟踪记录

| 编号 | 问题 | 处置 |
| --- | --- | --- |
| P10-T-01 | 用例无实现，易被读成双栈已验 | 历史层与最终闭包分别列证，见第 7 节 |
| P10-T-02 | 原 UI 采集需要浏览器，不能在无 GUI 窗口完成 | 列入排期依赖；不降级为只比 API |
| P10-T-03 | 用例总数口径 | 本文件固定 **12 条 = 5 正控（A01–A05）+ 7 负控（A06–A12）**；新增「两侧同错值」负控并入 A08 变体②，不拆新 ID |
| P10-T-04 | 比较器命令与现有入口不一致 | 改为 `--fixture --legacy --jiuwen --report`（见 §2） |
| P10-T-05 | `SHARED_WRONG_VALUE` 曾被写成字段级结果；A08 变体②无注入缝；容差方向含糊 | §3 改为组级原因码；A08 变体②补独立 fixture 副本注入缝；A03 写明 API↔API 为两栈之间、API↔DOM 为同栈内部 |
| P10-T-06 | 现有比较器的 `fixture_sha` 是规范化 body 摘要，易被当文件字节哈希 | 设计 §2 已定：只能映射为 `compare_normalized_digest`，或另写独立实现算 `fixture_file_sha256`；实现前不得据旧字段判同源 |
| P10-T-07 | 允许差异若靠事后解释，等于给字段对照放水 | 差异 D1–D10 事先写死（作用范围、理由、验证方式），禁止 `ignoreField`；离线预检强校验其完整性 |
| P10-T-08 | 数据源不一致（夹具 / 原栈种子 / Jiuwen 上游三套值）会让整组用例必然 RED | 同数据源定稿见 `Jiuwen-Java高码-P10双栈同数据源与对照表定稿-1107.md` §1.3；夹具产品和账户 DB 分别对账，最终闭包按第 10 节验 |

## 9. 文档自检

`python scripts/observability/table_pipe_audit.py` 退出码 0（1104 本批写完后实测，合计真缺陷行 0）。1104 审查后阶段 A 与复核返修改 §3/A03/A08、§8 后重跑，结果见返修批末次实测。

## 10. 最终闭包执行子项

沿用 A01–A12 和正式分母。历史证据按实际被测闭包复用。

| 子项 | 触发与证据 | 可失败判据 |
| --- | --- | --- |
| A01/A06 数据准入 | 源 fixture 字节 SHA、逐栈 dataset 字节 SHA/规范摘要及装载回执；平铺、错 target、缺字段、改值、预检后换文件 | 任一负控拒绝加载，同源与逐栈制品身份分别验证 |
| A07 实际加载 | 启动 JAR、UI、依赖、配置和同 reactor common。注入旧 nested 或不同 reactor 参照 | 全 SHA、20 类、必需类同时满足。保留进程和浏览器实际加载证据 |
| A02/A04 财富和余额 | 两栈触发财富/余额，收工具实际输入输出、SSE、PL 各 24 项、HTTP、DOM | 两栈财富 completed，Jiuwen filter_risk 实际使用冻结产品。账户库、工具、API、DOM 的余额按同一账户 ID 对账 |
| A02/A03/A04 接口与页面 | 规范路由两栈直连、代理、新 UI 浏览器网络和 DOM；旧别名及原聊天路径 | v1 逐字段类型和值核对，时间按 A03。默认卡与后端合计区分，失败显示裸「未接入」。新 JAR 旧别名 404，原聊天路径正常 |
| A08 平台来源与权限 | 源终态、同轮四信号 API/页面、H2/outbox，错误 producer、相似名和无权查询 | 真实身份与投递、作用域和四信号逐项对上，历史记录不混入。Trace 错态需可复核解释或修复 |
| A08/A12 OFF 与恢复 | 同闭包分段对照，查看进程内产品装载和实际工具出口 | 产品随开关进入和退出夹具。余额同值只计账户稳定性，restore 要有独立见证 |
| 运行护栏 | 资源门、组件/端口、真实 exit、SHA 与回收 | 外部进程、原库不变，分列故障先停与末尾回收。固化证据后再清副本 |

## 11. 最终闭包执行顺序与停止点（2026-11-09 定稿）

沿用 A01–A12 与正式分母，不新增分母。本轮外包续作已完成**源码与组件级**补齐（见 Spring 三件套 `tasks.md` T8、P10 `tasks.md` T14），以下按顺序留给冻结闭包真窗。

1. **预检**：冻结 Spring JAR、无别名 workflow fat JAR（nested common == 同 reactor 参照全 SHA / 20 类 / 含 `P10FixtureDataset`）、实际 UI 产物、平台 JAR、collector 配置、H2 冷种子、两栈数据集、同一份账户库绝对路径与全 SHA。启动器在 `GetFullPath` 前拒绝相对路径；CLI 与 env 指向异库时预检拒绝。起服前幂等登记并断言 `resource_service_names` 精确成员与 producer 唯一归属。
2. **业务正向**：`-Mode window -ConfirmRun -CaptureDom` 真开窗；两栈财富 `completed`、`filter_risk` 实际使用冻结产品、`query_balance` 与 DOM 按同一账户 ID 对账；两栈 PL 各 24 项逐字段对照。
3. **接口与页面**：两栈规范路由直连 / 代理 / 新 UI 浏览器网络与 DOM 全留证；旧别名 404、原聊天路径 POST 正常；v1 逐字段比类型、ID、默认卡、币种、精确 decimal string、`unsupported`；`asOf` 按 A03 容差。失败显示裸「未接入」，不带货币单位。
4. **平台四信号**：按各栈 `run/system/session/turn/trace/time` 查同轮指标、会话、Trace、日志与页面。会话逐 ID 对齐 outbox / inbox / 事实行；Trace 核根子关系与源终态，解释第二窗 `completed` 与 `ERROR`；**日志必须按同轮键可钻取**（第二窗为 0，不能沿用）；补非 SUPER_ADMIN、非目标系统的无权查询负控。
5. **开关与恢复**：同闭包做 OFF / restore，采产品实际工具值与进程内装载见证。余额来自账户库，ON/OFF 同值只证明余额稳定，恢复必须证明关态退出夹具、收尾无残留。
6. **离场与判定**：PID / UTC 创建时刻 / run marker / 端口逐一对账，故障先停组件单列；归档原件并复算 SHA 后再清可重建副本。判定按 §3：`failed=0`、`blocked=0`、`undecided=0` 才准出。

**停止点**：FE-11 当前未准出；正式 94 案仍 85 PASS / 2 FAIL / 6 NOT_RUN / 1 SKIP。组件绿、MockMvc、历史窗口、单栈 DOM、构建日志 0 error 均不得互相顶替，也不能与本轮定向绿拼接成 Full。B7-47 共用 RAG、B7-48 购买持久化、P06 EVT-10 oracle 各自独立，不占本窗名额。

## 12. §11 执行结果（2026-11-09 冻结闭包 `p10w-1109-2315`）

第 1–3 步（预检、业务正向、接口与页面）已跑：闭包全 SHA 固化、`validate PASS`、真窗 16 进程 READY、两栈账户页真实 DOM 与 4 端点 HTTP v1 逐字段零 DIFF、旧别名 404、两栈财富夹具三产品。第 4 步只完成**落库层**：指标 52 行 / 会话 3 条 / 正控 trace 12 span 全 OK / outbox 4 SENT，日志 0 行且公开查询层因凭据缺失 NOT_RUN。第 5 步（OFF/restore）与第 6 步的完整判定 NOT_RUN。

因此按 §3 的签收要求（`failed=0`、`blocked=0`、`undecided=0`、A01–A12 逐案）**本轮不能判 FE-11 PASS**：两栈账户页的历史 FAIL 已消除，但 A01–A12 负控、PL 各 24 项、四信号中的日志与公开查询层、无权负控、restore 均未齐。正式 94 案仍 85 PASS / 2 FAIL / 6 NOT_RUN / 1 SKIP，AGT-020 `WAITING_SOURCE`，本轮不改任何正式数字。

## 13. OFF/restore 对照窗结果（2026-11-09，§11 第 5 步执行记录）

同闭包 `-SwitchOff` 独立 run `p10w-1109-2330-off`：关态 `P10_FIXTURE_ENABLED=false` 双重见证（run-meta + owners.json spawn 注入），jiuwen 产品工具返回 10 款目录产品、**零夹具三产品**；两栈 `/api/bank/accounts` 仍 200、余额 85300.50 不变（稳定见证）；ON 窗（3 夹具款）↔ OFF 窗（10 目录款）同闭包双向对照构成恢复见证。故障注入（只停本窗 legacy-backend）后账户页裸「未接入」、金额值位无 ¥/元/0/—/静态金额。回收 16/16、零残留。

**§11 剩余未齐**：第 4 步的公开查询层四信号与无权负控（凭据库缺失）、日志链路（0 行缺口）、PL 各 24 项（未部署采集件）、第 6 步完整判定。FE-11 整案仍不能判 PASS；正式 94 案 85/2/6/1 不变。

## 14. 公开查询层四信号结果（2026-11-09，§11 第 4 步收尾）

凭据经授权重置后（BCrypt 不可逆、原明文库缺失，重置种子库 admin+viewer 并双向验证），`p10w-1109-2355-auth` 真窗实测：**admin（SUPER_ADMIN）正控全通**——本轮 trace 详情/列表、会话详情、指标目录（91 项）均可经公开 API 查到，四信号的公开查询层可见性成立（日志仍为已知链路缺口）；**viewer（VIEWER）无权负控 FAIL**——无 OBS_TRACE/SESSION/LOG/METRICS_READ 权限且 system scope 不含本系统，却拿到全量 trace（32KB）与会话详情，公开查询层读权限拦截未生效。该缺口属平台授权侧，建议主线立项（B7-59）裁定归属；不属 FE-11 准出判据，但整案签收前须有归属结论。正式 94 案数字仍由主线裁定。
