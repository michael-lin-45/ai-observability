# P05 完整响应时间线与辅助完成信号：开发设计（1104）

状态：设计已定，实现未做。P05 与 P05a 的正式状态均为 NOT_RUN，不新增正式 94 分母。

对应用例：`docs/tests/observability/Jiuwen-Java高码-P05完整响应时间线与辅助完成信号-测试方案与用例-1104.md`。

## 1. 独立单元（审计七要素）

| 要素 | 内容 |
| --- | --- |
| 问题 ID | P05-TIMELINE-1104（时间线）与 P05a-CTRL-SIGNAL-1104（辅助完成信号） |
| 责任层 | 框架适配：bank 组合边界、gateway、观测投影、UI 展示。不触 Core、`upstream/`、主线 claim/BODY/资金 |
| 源与依赖 | 施工树 `codex/jiuwen-closure70-1103`；运行证据必须来自本轮 release 冻结目录，不用解决方案树既有 `target` |
| 可失败判据 | 每层时间戳缺失或与同轮绑定键不符即 RED；取消与 fallback 串轮即 RED；辅助信号被当作根终态即 RED |
| 回归范围 | 时间线投影与 UI 展示的组件用例；不默认全量重编、不默认启整栈 |
| 原生准出 | 见 §9，未达成前保持 NOT_RUN |
| 停止点 | 见 §10；设计评审通过前不动实现 |

允许改动：本设计、配套用例、`docs/plans` 排期；实现阶段再另列允许文件。

## 2. 现状与本设计要解决的偏差

1. 本分支与 UI 分支都没有响应时间线的设计、用例或实现；P05 与 P05a 是文档缺口，不是「做了一半」。
2. M11-CTRL 辅助完成信号真实双腿各 `[1,0]`，保持 OPEN；该信号是可选技术事件，不是根终态。
3. 历史材料里出现过「EOF 正确即完成」「辅助信号缺失即整轮失败」两种相反误读，本设计用判据拆开。

## 3. 时间线的层与时间戳来源

| 层 | 时间戳来源 | 允许证明的内容 | 不允许证明的内容 |
| --- | --- | --- | --- |
| 模型流结束 | SDK provider 的 stream 结束事件（真实 `finish` 或 EOF，按实际事件记录） | 该 attempt 的模型侧产出结束 | 业务成功、Root 终态 |
| Root 裁定 | Root 公开 query 或 stream 的唯一终态结算 | 根终态及其类型 | UI 已展示 |
| gateway 写出 | gateway 转发 SSE 的写出时刻与请求身份 | 服务端已写出该事件块 | 客户端已收到、客户端已渲染 |
| UI 到达 | 浏览器收到并解析该事件块 | 事件到达客户端 | 业务完成、用户可见 |
| UI 渲染 | 浏览器 DOM 出现对应节点且完成一次稳定帧 | 用户可见 | 业务成功、投影已入库 |

时间线必须逐层独立记录，**共五层**（模型流结束、Root 裁定、gateway 写出、UI 到达、UI 渲染）。禁止用后一层时间倒推前一层，也禁止只记首末两点。

**gateway 写出不能顶替客户端收到**：写出成功只证明服务端把字节交给内核/连接，OS 缓冲、网络中断、浏览器未读都可能使客户端并未收到。因此"客户端收到"只能由「UI 到达」层的 `sse_received_at` 证明，两者必须分开记录、分开断言。**写出成功但客户端未收到**（对端未读、缓冲丢弃、断连在途）时，只能记缺源 `missing_arrival`，整轮 UNDECIDED，不得用 `gateway_written_at` 反推到达时间（对应用例 `P05-A03` 变体②）。

## 4. 同轮绑定键

- 必含字段：`session_id`、`turn_id`、`request_id`、`trace_id`、`attempt_id`。
- **同一层内**这五个字段必须与同轮台账完全相等，禁止「同名工具 + 相邻时间」就近匹配，禁止按数组下标配对。
- **跨层关联按父请求键 + attempt 归属判定**：`session_id`、`turn_id`、`request_id`、`trace_id` 是父请求键，必须在各层一致；`attempt_id` 则表达「该层属于哪一个 attempt」。fallback 会换 `attempt_id`，因此**不能要求五个键在所有层机械相等**。判定要求是：每个 attempt 都有一个父请求（四个父键）可回溯，且失败 attempt 与成功 attempt 各自挂回同一个父请求、互不覆盖。
- 任一父键缺失：该层记 `missing_key`，整轮记 UNDECIDED，不写 PASS。
- 同一 request 的 fallback 另起 `attempt_id`，不与原 attempt 合并；父请求键保持不变。
- **`event_seq` 按请求作用域绑定**：计数键为四个父键（`session_id` / `turn_id` / `request_id` / `trace_id`），`attempt_id` 不是作用域边界；同一请求 fallback 后序号继续递增，不重置。校验必须**先按请求分组、再在组内校验单调**，禁止先按序号排序再宣称单调；两个独立请求各自 `1→2` 是正常形态，全局序列 `1→2→1→2` 不得判 `event_seq_regressed`。
- **同层与跨层的序号判据不同**：同层重复记 `event_seq_duplicate`、同层倒序与跨层倒序记 `event_seq_regressed`，均判 `UNDECIDED`；同一 SSE 事件会同时产出 `ui_arrival` 与 `ui_render`，二者同号属正常采集形态，**跨层只查倒序，不判重复**。
- **UI 在去重前核验序号**：`bindP05Event` 读 `lastSeq` 发现 `event_seq <= 上一条` 时强制留痕，异常记录不被身份去重集合吞掉；所有序号异常保留原始采集顺序与原始值，不重排后再判。

## 5. 缺源与时钟误差口径

- 缺源即缺源：某层没有可核时间戳时记 `WAITING_SOURCE` 或 `missing_source`，不补 0，不插值，不猜顺序。
- **不要求所有事件墙钟单调递增**：跨进程、跨机、跨设备的时间戳受时钟误差影响，墙钟回退是正常现象，不构成失败。
- 顺序判定按**事件因果 + 时钟误差**：每层由上一层事件触发（模型流结束 → Root 裁定 → gateway 写出 → UI 到达 → UI 渲染）；同机用单调时钟算间隔，跨机用记录好的 `clock_offset_bound` 与「偏移区间下界仍成立」判定。
- 偏移区间跨零时，跨机先后顺序记 UNDETERMINED，不按墙钟重排。
- 事件乱序到达时保留原始到达顺序与服务器时间两个字段，不合并成一个时间；乱序本身不判 RED，只有因果链不成立（后层先于其触发事件）才判 RED。
- **`event_seq` 不参与跨端排序**：它只证明同一请求内 gateway 的写出顺序，按请求作用域校验；跨端先后仍按事件时间 + 偏移区间判定，不得把序号合并成一个全局序列拿来重排或证明墙钟单调。
- **偏移量由用例算出并断言**：`clock_offset_bound` 取「同机单调时钟算出的间隔 + 两机服务器时间与客户端时间差」的区间，由用例计算后断言，不由被测组件自报。`P05-A07` 拆两变体且各给固定期望：① 偏移区间跨零 → UNDETERMINED；② 偏移区间下界仍成立 → PASS。两种结果都要求保留原始乱序，不按墙钟重排。

## 6. 取消与 fallback 不串轮

- 取消必须**三分**，三类各自独立终态与原因码，任一都不得写成 success，也不得把取消时刻当完成时刻：
  1. **业务确认拒绝**（用户/业务层确认轨给出拒绝）：原因 `business_rejected`，属于业务终态之一，但**不是**客户端断连。
  2. **Root 取消**（Root 公开入口收到取消并结算为取消）：原因 `root_cancelled`，属根终态，必须由 Root 层台账证明。
  3. **客户端断连**（客户端 EOF、HTTP 断连、会话中断）：原因 `client_disconnect`，**不等于业务取消**。它只证明客户端不再接收；Root 的终态仍按真实结算记录，不得用断连替 Root 判定，也不得因为断连就关闭该轮问题。
- **不得只用确认轨覆盖全部取消场景**：确认轨只对第 1 类有判定权；第 2、3 类必须分别取证。
- **客户端断连不等于根终态**：`P05-A04` 分两条腿判定 —— 客户端腿记 `client_disconnect`（只证明客户端不再接收）；根腿若已发起且等满规定期限仍无结算，记 `root_terminal_missing`（FAIL 未闭）；若根在期限内完整结算，则按根终态判。任何情况下都不许用断连替 Root 结算，也不因断连把整轮写成 success。
- fallback：provider 或模型切换产生新 `attempt_id`；失败 attempt 保留在时间线上，不被成功 attempt 覆盖，两者都挂回同一父请求。
- 同 session 连续两轮必须能凭 `turn_id` 与唯一输入标记分开，任一轮事件挂到另一轮即 RED。

## 7. CTRL01–04 与 M11 的对应

| CTRL | 本设计中的落点 | 与辅助信号的关系 |
| --- | --- | --- |
| CTRL01 | 同 sid 连续两轮的真实 `stream`，每轮唯一输入与响应标记 | 两轮的 controller 事件次数如实记录，不合并 |
| CTRL02 | Root 公开 query 与 stream 同 sid 两腿，唯一终态 | Root 结算完整且恰一终态时，辅助信号按可选技术事件解释 |
| CTRL03 | 在公共 rail 或我方边界用确定性屏障隔离四类事件交错 | 等待权威结算期间不得伪造 COMPLETE |
| CTRL04 | 故障反向：精确 Tool ERROR 且无 COMPLETE | 时间线止于错误，不补终点 |

M11-CTRL 仍 OPEN。EOF 正确、模型计量或公开 HTTP 指标查询的绿，都不代该信号、根终态、原网关或 UI 通过。

**`ctrl_signal_asymmetric` 是观察项**：辅助信号两腿各自次数不相等（现状 `[1,0]`）时记该原因；它由用例 `P05a-A06` 判为「用例 PASS」（观察项不是失败），**M11-CTRL 保持 OPEN**，不写根已闭，也不把不对称当成根终态失败。

## 8. 辅助完成信号的定义（P05a）

- 「辅助完成」指 controller 或 scheduler 发出的技术性完成通知，只证明该组件认为工作结束。
- 「根终态」指 Root 对外唯一结算结果。
- 辅助完成不等于根终态：辅助信号可以先到、后到、缺失或重复；任一种都不得改写根终态。
- 根终态完整且恰一：辅助信号缺失记 `optional_signal_missing`，整轮可 PASS（根腿）。**但根腿 PASS 不关闭 M11-CTRL 与 P05a 的 OPEN 问题**：辅助信号本身是否稳定产出仍是独立问题，本轮不能凭根腿绿就把它销账。
- 已发起请求、等满规定期限仍缺根终态：记 **FAIL（未闭）**，原因 `root_terminal_missing`，**不得记 NOT_RUN**。NOT_RUN 只保留给「根本没有执行」的情况。辅助信号不得替代根。
- 辅助信号与根终态都完整但不一致：记 `terminal_conflict`，整轮 RED，不自行裁决哪个对。
- 辅助信号两腿次数不对称：记 `ctrl_signal_asymmetric`，按**观察项**处理（用例 `P05a-A06` 判 PASS），不改变 M11-CTRL 的 OPEN 状态。

## 9. UI 到达与渲染口径

- 到达：浏览器收到并解析事件块，记 `sse_received_at`。
- 渲染：对应 DOM 节点存在且完成一次稳定帧，记 `rendered_at`。
- 只有到达没有渲染：`rendered=false`，该层记 `missing_render`，不得把到达写成完成。
- 只有渲染没有到达记录（例如被缓存回放）：记 `missing_arrival`，不用渲染时间反推到达时间。
- UI 的「已展示」永远不等于业务成功；页面出现的完成文案必须与根终态字段分开断言。
- **`ui_text_conflict` 单列**：页面出现完成文案而根终态字段非成功时记 `ui_text_conflict`。它与 `terminal_conflict` 不同：`terminal_conflict` 指辅助信号与根终态两路完成信号互相冲突，`ui_text_conflict` 指 UI 文案与根字段冲突。两者不得合并成一个原因码，否则无法区分「信号打架」与「前端擅自定义完成」。

## 10. 原生准出与本批停止点

原生准出（全部满足才算 P05 与 P05a 闭环）：

1. 同一 release 冻结目录启动，**五层**时间戳齐全；同层五字段与同轮台账一致，跨层按父请求键 + attempt 归属可回溯（不要求五键在所有层机械相等）。
2. 同 sid 连续两轮无串轮；多请求同快照时各请求的 `event_seq` 按请求作用域校验，互不判回退。
3. 取消三分（业务确认拒绝、Root 取消、客户端断连）各一条真实负控，原因码分别为 `business_rejected`、`root_cancelled`、`client_disconnect`，均不写 success；fallback 一条真实负控，失败与成功 attempt 都挂回同一父请求。
4. 缺源与跨机偏移各一条负控，结果为 UNDECIDED 或 WAITING_SOURCE；顺序按因果 + 时钟误差判定，不以墙钟单调递增为前提。
5. 辅助信号缺失但根终态完整的正控 PASS（记 `optional_signal_missing`）；**已发起请求、等满期限仍缺根终态时记 FAIL（未闭），不记 NOT_RUN**。根腿 PASS 不关闭 M11-CTRL 与 P05a 的 OPEN 问题。
6. 原 UI 浏览器原件可核到达与渲染两个字段；gateway 写出与 UI 到达分开取证。
7. **负控的预期 RED/UNDECIDED 由用例断言判为通过，不混进整套的 UNDECIDED 计数**：整套 `undecided` 只统计「正控应 PASS 却无定论」的用例。
8. UI 文案与根字段冲突单列 `ui_text_conflict`（不与 `terminal_conflict` 混用）；每轮证据含 `ctrl-signal.json`（两腿次数）、`ui-arrival.json` 与 `ui-render.json`，否则 P05a 六条与 UI 两条无法取证。

本批停止点：只交设计与用例。实现前需主人确认 §11 的拍板点。

## 11. 问题处理及跟踪记录

| 编号 | 问题 | 处置 |
| --- | --- | --- |
| P05-P-01 | 本分支与 UI 分支都没有时间线设计、用例或实现，却在计划里被写成待办 | 本文件补齐设计；实现前所有状态保持 NOT_RUN |
| P05-P-02 | 历史材料把 EOF 正确写成完成 | §3 与 §8 拆开层；EOF 只算模型流结束 |
| P05-P-03 | 辅助信号双腿各 `[1,0]`，曾被读成整轮失败或整轮通过 | §8 给出两种合法结论；M11-CTRL 继续 OPEN |
| P05-P-04 | 跨机时间被直接按墙钟排序 | §5 引入偏移区间与 UNDETERMINED |
| P05-P-05 | UI 侧改动落在哪个工作树未定 | 已定案：用现有 `d:\GitHub\worktrees\mobile-ai-bank-ui-observation-1102`（分支 `codex/jiuwen-closure70-ui-1103`），不新建工作树；浏览器上下文、端口、输出目录另行隔离（工作树本身不隔离浏览器） |
| P05-P-06 | 层数口径不一致：§3 列五层，后文却写「四层」 | 全文统一为**五层**；旧写「四层」作废，判据不变 |
| P05-P-07 | 把 gateway 写出写成「送达客户端」 | 改为「gateway 写出」只证明服务端写出；客户端收到只能由 UI 到达层证明 |
| P05-P-08 | 要求所有事件墙钟单调递增 | 作废；改为按事件因果 + 时钟误差判定，乱序本身不判 RED |
| P05-P-09 | 取消只认确认轨，覆盖不足 | 改为三分：`business_rejected` / `root_cancelled` / `client_disconnect`，各类独立取证 |
| P05-P-10 | fallback 被要求五键在所有层机械相等 | 改为父请求键 + attempt 归属关联；失败与成功 attempt 都挂回同一父请求 |
| P05-P-11 | 根终态缺失曾被记 NOT_RUN | 改为：已发起且等满期限 → FAIL（未闭，`root_terminal_missing`）；NOT_RUN 只给未执行 |
| P05-P-12 | 根腿 PASS 被用来关闭辅助信号问题 | 明确根腿 PASS 不销 M11-CTRL / P05a 的 OPEN 账 |
| P05-P-13 | `P05-A04` 把客户端断连与根终态混成一条判定 | 拆两条腿：客户端腿 `client_disconnect`；根腿等满期限无结算 `root_terminal_missing`（FAIL 未闭）；根已完整结算则按根终态判（§6） |
| P05-P-14 | 「gateway 写出、客户端未收到」没有判据 | `P05-A03` 变体②：写出成功但 `sse_received_at` 缺失 → UNDECIDED `missing_arrival`，不得用写出时间反推（§3） |
| P05-P-15 | 时钟偏移量没有说明由谁算、如何断言 | `P05-A07` 拆两变体（跨零 UNDETERMINED / 下界成立 PASS），`clock_offset_bound` 由用例计算并断言，不由被测组件自报（§5） |
| P05-P-16 | 证据缺 `ctrl-signal.json`；`ctrl_signal_asymmetric` 与 `ui_text_conflict` 无归宿 | §7/§8 定 `ctrl_signal_asymmetric` 为观察项（按用例 PASS、M11 保持 OPEN）；§9/§10 单列 `ui_text_conflict`；§10 要求每轮落 `ctrl-signal.json` |
| P05-P-17 | 跨层 `event_seq` 按全局序列校验，两个正常请求（各自 `1→2`）被判 `event_seq_regressed`；同事件到达与渲染同号也曾被误判重复 | §4/§5 改为按四个父键分组后校验；同层查重复、跨层只查倒序；UI 去重前核验并保留原始异常；补 A29–A31 三类用例 |

## 12. 文档自检

`python scripts/observability/table_pipe_audit.py` 退出码 0（1104 本批写完后实测，合计真缺陷行 0）。1104 审查后阶段 A 修订 §3/§4/§5/§6/§8/§10/§11，复核返修再改 §3（变体②）、§5（偏移断言）、§6（A04 两腿）、§7/§8/§9（`ctrl_signal_asymmetric`、`ui_text_conflict`）、§10、§11，需重跑本检查，结果见返修批末次实测。
