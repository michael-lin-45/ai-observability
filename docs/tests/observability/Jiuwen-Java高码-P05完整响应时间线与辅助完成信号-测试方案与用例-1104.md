# P05 完整响应时间线与辅助完成信号：测试方案与用例（1104）

对应设计：`docs/specs/observability/Jiuwen-Java高码-P05完整响应时间线与辅助完成信号-开发设计-1104.md`。

本文件只完成设计与用例，未写实现、未启栈、未跑任何用例。所有用例当前为 NOT_RUN。

## 1. 范围与非范围

测的是**五层**时间戳记录（模型流结束、Root 裁定、gateway 写出、UI 到达、UI 渲染）、同轮绑定、缺源口径、取消三分与 fallback 隔离、辅助完成信号与根终态的关系、UI 到达与渲染两个字段。历史写法「四层」作废，判据不变。

不测业务金额正确性，不测 P09 办理漏斗，不测 P10 双栈对照。不新增正式 94 分母。

## 2. 执行方式（实现后）

命令放在正文，避免写进表格：

```powershell
pwsh -NoProfile -File test/observability/p05_timeline_test.ps1
```

每次运行在 `tmp/test/p05-<runId>/` 下新建目录，目录已存在即失败，不删除旧目录。UI 用例另用浏览器采集，原件写同一 run 目录。

## 3. 判定

- 每条用例返回 `PASS`、`RED`、`FAIL`、UNDECIDED 或 `WAITING_SOURCE` 之一，且原因码与下表一致。
- 负控的「通过」指结果真实返回预期的 RED / FAIL / UNDECIDED，并且不变量成立；返回 PASS 即用例失败。
- **负控的预期负结果由用例断言判为通过，不混进整套的 UNDECIDED 计数**：整套 `undecided` 只统计「正控应 PASS 却无定论」的用例；负控里预期为 UNDECIDED 的，按「用例 PASS」计。
- 签收要求 `failed=0`、`blocked=0`、`undecided=0`。任一 UNDECIDED 未被复核，不得写 PASS。
- 已发起请求、等满规定期限仍缺根终态，记 FAIL（未闭），**不得记 NOT_RUN**；NOT_RUN 只给「根本没有执行」的用例。
- 顺序判定按事件因果 + 时钟误差，不以墙钟单调递增为前提。
- **序号异常判 UNDECIDED**：同层重复记 `event_seq_duplicate`、同层倒序与跨层倒序记 `event_seq_regressed`；校验先按请求作用域（四个父键）分组，不按全局序列排序。同一 SSE 事件的到达与渲染同号属正常形态，跨层不判重复。
- **负控的红跑与求值器判红分开记**：测试断言失败（用例 `caseVerdict=FAIL`）不等于求值器返回 RED；报告须分别写「断言失败」与「求值器实际判红/判 UNDECIDED」，不得合并措辞。

## 4. P05 时间线用例

| ID | 触发方式与注入缝 | 期望结果 | 必须同时成立的不变量 |
| --- | --- | --- | --- |
| P05-A01 | 健康单轮：真实请求打到已冻结的栈，采集五层时间戳 | PASS | 同层五字段与同轮台账一致；跨层按父请求键 + attempt 归属可回溯；五层形成因果链（不要求墙钟单调）；无缺源；根终态恰一 |
| P05-A02 | 同 sid 连续两轮，每轮带唯一输入与响应标记 | PASS | 两轮 `turn_id` 不同；任一轮事件不挂到另一轮；两轮各自根终态唯一 |
| P05-A03 | 两个变体：① 删除 UI 渲染台账，只保留到达记录（缺源）；② gateway 写出成功但客户端未读（`sse_received_at` 缺失） | ① UNDECIDED，原因 `missing_source`；② UNDECIDED，原因 `missing_arrival` | 不把到达写成完成；`rendered=false`；不补时间戳、不插值；变体②不得用 `gateway_written_at` 反推到达时间 |
| P05-A04 | 客户端在根终态前主动断开（客户端断连类），分两条腿判定 | 客户端腿 `client_disconnect`；根腿等满期限无结算记 FAIL（未闭）`root_terminal_missing`；根在期限内完整结算则按根终态判 | `success=false`；根终态如实记缺失，不得用断连替根终态；辅助信号不得置 true |
| P05-A05 | 两个变体：① 业务确认拒绝；② Root 公开入口收到取消并结算为取消 | ① PASS（取消腿）`business_rejected`；② PASS（取消腿）`root_cancelled` | 取消为独立终态；`success=false`；取消时刻不等于完成时刻；确认轨只对变体①有判定权 |
| P05-A06 | provider 第一次失败、第二次成功（fallback） | PASS，原因 `fallback_success` | 两次 `attempt_id` 分列且都挂回同一父请求（四个父键一致）；失败 attempt 保留；完成时间取成功 attempt |
| P05-A07 | 两个变体：① 注入跨机偏移使偏移区间跨零；② 偏移存在但区间下界仍成立 | ① UNDETERMINED；② PASS | 用例按记录算 `clock_offset_bound` 后断言；不按墙钟重排；乱序字段保留 |
| P05-A08 | gateway 台账去掉 `request_id` | UNDECIDED，原因 `missing_key` | 不做相邻时间匹配；该层记缺源；整轮不写 PASS |
| P05-A09 | SSE 到达但 DOM 未渲染（已观测到未渲染，不是缺台账） | FAIL（UI 层未闭），原因 `missing_render` | 到达与渲染两个字段分开记录；不得用到达代替渲染；不把 `rendered=false` 写成完成 |
| P05-A10 | 页面出现完成文案但根终态字段非成功 | RED，原因 `ui_text_conflict` | UI 文案不参与根终态判定；不自行裁决哪个对；与 `terminal_conflict` 分开记 |
| P05-A25 | 同一层两条渲染记录 `event_seq` 重复（2,2） | UNDECIDED，原因 `event_seq_duplicate` | 原始序列保留；不合并成一条；不写 PASS |
| P05-A26 | 同一层两条渲染记录 `event_seq` 倒序（3,1） | UNDECIDED，原因 `event_seq_regressed` | 不按时间重排后再核算；原始记录保留 |
| P05-A27 | 到达 9 → 渲染 2：单层各一条、跨层倒序 | UNDECIDED，原因 `event_seq_regressed` | 跨层按请求分组校验；`mismatches.sequence` 保留 `[9,2]` |
| P05-A28 | 到达 1 → 渲染 2：跨层单调 | PASS | 不得误报 `event_seq_regressed` / `event_seq_duplicate` |
| P05-A29 | 连续两个请求：t1/r1 与 t2/r2 各自 `1→2` | PASS | 按请求作用域分组；全局 `1→2→1→2` 不得判回退；两轮各自 PASS |
| P05-A30 | 交错两个请求：两请求的到达/渲染记录交错出现 | PASS | 分组键为父请求键而非到达顺序；两轮不得互相判回退 |
| P05-A31 | 同一请求跨 attempt：a1 到达 1、a2 到达 2、a2 渲染 3 | PASS | `attempt_id` 不是作用域边界；同一请求内仍单调；不得判 `event_seq_regressed` |

序号用例实现于 `test/observability/p05_timeline_test.py`（A25–A31）；UI 采集入口的跨层组合用例见 `test/observability/p05_combo_test.py`（`COMBO-SEQ`）。

## 5. P05a 辅助完成信号用例

| ID | 触发方式与注入缝 | 期望结果 | 必须同时成立的不变量 |
| --- | --- | --- | --- |
| P05a-A01 | 根终态完整恰一，辅助信号缺失 | PASS（根腿），原因 `optional_signal_missing` | 辅助信号记可选缺失；根字段不变；不把缺失写成失败；**不据此关闭 M11-CTRL / P05a 的 OPEN 问题** |
| P05a-A02 | 只有辅助信号，根终态缺失（已发起、等满规定期限） | FAIL（未闭），原因 `root_terminal_missing` | 整轮不写 PASS；不记 NOT_RUN；辅助信号不替代根；产物保留 |
| P05a-A03 | 辅助信号与根终态都完整但不一致 | RED，原因 `terminal_conflict` | 不自行裁决；两份原件都保留；不覆盖任一方 |
| P05a-A04 | 辅助信号重复两次 | PASS，原因 `optional_signal_duplicated` | 次数如实记录；根终态唯一；不把重复当两次完成 |
| P05a-A05 | 辅助信号早于根结算到达 | PASS（根腿） | 到达顺序如实记录；不把辅助信号当根终态 |
| P05a-A06 | 两腿各 `[1,0]`（沿用 M11-CTRL 现状） | UNDECIDED，原因 `ctrl_signal_asymmetric` | 记录两腿实际次数；保持 M11-CTRL OPEN；不写根已闭 |

## 6. 证据

每轮写 `timeline.json`、`root-terminal.json`、`ctrl-signal.json`（含两腿各自次数）、`ui-arrival.json`、`ui-render.json` 与 `console.txt`。缺 `ctrl-signal.json` 时 P05a 六条无法取证，整轮记缺源，不写 PASS。报告只引用本次 run 目录、退出码与墙钟，不复用旧目录。

## 7. 原生准出与状态

原生准出见设计 §10。当前状态：P05 与 P05a 全部用例 NOT_RUN；正式账本 94 = 85 PASS / 2 FAIL / 6 NOT_RUN / 1 SKIP 不变。

## 8. 问题处理及跟踪记录

设计侧的问题编号见设计 §11（`P05-P-01`…`P05-P-12`）。本文件自己的跟踪条目改用 `P05-T-` 前缀，避免与设计编号冲突。

| 编号 | 问题 | 处置 |
| --- | --- | --- |
| P05-T-01 | 用例只有设计没有实现，易被读成组件已绿 | 本节固定在文末：全部 NOT_RUN |
| P05-T-02 | UI 采集树未定 | 已定案：用现有 `d:\GitHub\worktrees\mobile-ai-bank-ui-observation-1102`（分支 `codex/jiuwen-closure70-ui-1103`），不新建工作树；浏览器上下文与输出目录另行隔离 |
| P05-T-03 | 层数/取消/fallback/根终态口径与设计 §3–§8 不一致 | 1104 审查后按设计修正：五层、取消三分、父请求键 + attempt、根终态缺失记 FAIL（未闭） |
| P05-T-04 | 负控的预期 UNDECIDED 曾被混进整套 undecided 计数 | §3 明确：负控预期负结果由断言判为通过，整套 undecided 只统计正控无定论 |
| P05-T-05 | A04 断连、A03 写出未收到、A07 偏移处「或」式期望，结果不可判 | 复核返修：A03 两变体（`missing_source` / `missing_arrival`）、A04 两条腿（客户端腿 + 根腿）、A07 两变体（跨零 UNDETERMINED / 下界成立 PASS），每条给固定期望 |
| P05-T-06 | 证据缺 `ctrl-signal.json`；A10 原因码与辅助信号冲突混用 | §6 补 `ctrl-signal.json`；A10 单列 `ui_text_conflict`，`terminal_conflict` 只给辅助信号与根终态冲突 |
| P05-T-07 | 跨层 `event_seq` 曾按全局序列校验，两个正常请求（各自 `1→2`）被判回退 | §3 补序号口径；§4 补 A25–A31；按请求作用域分组后校验，同层查重复、跨层只查倒序 |

## 9. 文档自检

`python scripts/observability/table_pipe_audit.py` 退出码 0（1104 本批写完后实测，合计真缺陷行 0）。1104 审查后阶段 A 与复核返修改 §3/A03/A04/A07/A10、§6、§8 后重跑，结果见返修批末次实测。
