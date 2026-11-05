# P05 字段交付清单（1105）

> 用途：把「UI 原生输出 → 求值器」与「服务端写出钩子」两份施工清单交给 controller / gateway / 流式 owner 同批接线。
> 判据仍以 `Jiuwen-Java高码-P05完整响应时间线与辅助完成信号-开发设计-1104.md` 与 `Jiuwen-Java高码-P05最小字段契约-1105.md` 为准；本清单只写**需要别人补什么**，不代表本单元已改生产代码。
> 本单元只交付两个组件：`test/observability/p05_timeline.py`（求值 + 唯一转换入口）与 UI 树 `src/lib/p05Timeline.ts`（到达 / 渲染记录）。不改 gateway、Root、controller、消息组件。

## 1. 服务端需要提供的键

| 键 | 由谁生成 | 写在哪个写出点 | UI 从哪拿 | 缺失时判什么 |
| --- | --- | --- | --- | --- |
| `session_id` | 会话建立层（gateway 会话入口） | SSE 每个事件体与三处证据 | SSE 事件字段 | `missing_key` / UNDECIDED |
| `turn_id` | gateway 轮次入口（服务端签发） | SSE 每个事件体与三处证据 | SSE 事件字段 | `missing_key` / UNDECIDED |
| `request_id` | gateway 每次请求受理时生成 | SSE 每个事件体与三处证据 | SSE 事件字段 | `missing_key` / UNDECIDED |
| `trace_id` | 上游 agent host 或 gateway 透传 | SSE 每个事件体与三处证据 | SSE 事件字段 | `missing_key` / UNDECIDED |
| `attempt_id` | 上游 agent host（每次尝试） | 事件流终态事件、`gateway_write`、`root_decision` | SSE 终态事件字段 | `missing_source` 或 `unknown_attempt` / UNDECIDED |
| `trace_sampled` | gateway | SSE 事件体 | SSE 事件字段；UI 存入 `P05UiRecord.traceSampled` | 缺失按 `missing_source`；有值原样透传（`false` 是有效值，不得当缺失）；观察项，不阻断 |
| `event_seq` | gateway（按请求计数，一次请求一份，fallback 不重置） | SSE 每个事件体与 `gateway_write` | SSE 事件字段；UI **去重前**核验并原样记录 | 缺失按 `missing_source`；有值按请求作用域校验，重复/倒序记 `event_seq_duplicate` / `event_seq_regressed`（UNDECIDED） |

要求：身份键必须进**事件体**，不能只进 HTTP header；`attempt_id` 必须随终态事件下发，否则 UI 无法把到达 / 渲染绑到具体 attempt。

`trace_sampled` 采集状态（2026-11-06 补记）：**UI 侧已接线**——`P05UiRecord` 增 `traceSampled`，`bindP05Event` 读取 SSE 事件 `trace_sampled` 并写入到达 / 渲染快照，`ui_snapshot_to_events()` 映射为 `trace_sampled`；缺值按 `missing_source` 记缺，不补默认值、不补 `false` 占位。它与 `attempt_id` 分开记账：`attempt_id` 是两侧一致缺失（适配器恒传 `null`），`trace_sampled` 曾是「服务端有值、UI 未采集」的采集缺口，现已接线。窗口原件 `p05-20261106022411-r1` 采集于接线前，其中仍无该键，须按 `missing_source` 记，不得回溯补写。

已知覆盖盲区：本轮 `trace_sampled` 只做**单事件透传**，不核「同一事件跨层（`ui_arrival` / `ui_render` / `root_decision` / `gateway_write`）取值是否一致」；跨层一致性校验**本轮不实现**，留待后续单独决定，不在本次接线中扩改。

## 2. 三处证据写入点

| 写出点 | 触发时机 | 必填字段 | 条数 |
| --- | --- | --- | --- |
| `gateway_write` | 终态事件构造完成、`emitter.send` 之前 | 五个身份键 + `attempt_id` + `at_ms` + `monotonic_ms` | 每个 attempt 终态恰好一条；chunk 可多条但不参与五层 |
| `root_decision` | 消费原 Root 裁定接口后（只读引用原裁定，不产生结算） | 五个身份键 + `attempt_id` + `status` + `at_ms` | 每个 attempt 记录一次裁定消费；模型重试 attempt 不等于 Root 结算周期，本层不新增结算行 |
| `ctrl-signal` | controller 与 scheduler 两腿结算或期限到达后 | 四个父键 + `controller` / `scheduler` 次数 + `at_ms` | 每个 turn 恰好一条聚合记录 |

`ctrl-signal` 两腿不对称时记 `ctrl_signal_asymmetric` 观察项，不关闭根腿 OPEN 问题，也不冒充 Root 终态。

`root_decision` 只记录「已消费原裁定」，不新增结算周期：模型重试 attempt 与 Root 结算周期不是一回事，缺结算不得当 Root 失败，也不要求「每个 attempt 恰好一条 Root settlement」。

## 3. UI 可定位属性与关联方式

| 属性 | 加在哪一层 | 由谁加 | 用途 |
| --- | --- | --- | --- |
| `data-turn-id` | 消息气泡最外层对话容器 | UI 消息组件 owner | 服务端 turn 可信定位，求值器按此关联五层 |
| `data-request-id` | 同一节点 | UI 消息组件 owner | 交叉校验请求身份 |
| `data-trace-id` | 同一节点 | UI 消息组件 owner | 交叉校验链路身份 |
| `data-attempt-id` | 同一节点 | UI 消息组件 owner | 把到达 / 渲染绑到 attempt |
| `data-message-id` | 同一节点 | UI 消息组件 owner | 仅本地消息定位；不得当 turn |

关联规则：`turnBinding='server'` 时按 `data-turn-id` 关联；缺服务端 `turnId` 时 `turnBinding='locator'`，只用 `data-message-id` 定位，求值器因 `turn_id` 缺失判 `missing_key` / UNDECIDED。

UI 原生记录字段为 camelCase 身份 + `sse_received_at` / `rendered_at` + `monotonicMs` + `turnBinding` + `paintEvidence` + `unrenderedReason`。

## 4. 唯一转换入口

- 入口：`ui_snapshot_to_events()`，实现在 `test/observability/p05_timeline.py`，**只此一处**。
- 映射：`sessionId → session_id`、`turnId → turn_id`、`requestId → request_id`、`traceId → trace_id`、`attemptId → attempt_id`、`locatorId → locator_id`、`monotonicMs → monotonic_ms`、`sse_received_at → sse_received_at_ms`、`rendered_at → rendered_at_ms`、`eventSeq → event_seq`（原样搬运，不重排、不补值）；UI 记录标记 `clock_domain=client`。
- 消费方式：`evaluate_run(run_dir, clock_offset_bound=..., ui_snapshot=snapshot)`。禁止在别处复制第二份映射，也禁止把 UI 记录直接改名后手塞给求值器。
- 缺身份键不补空值：转换只搬运，缺什么就留给求值器判 `missing_key`。

### 4.1 序号消费与作用域

- **UI 消费序号**：`bindP05Event` 在按身份签名去重**之前**读 `lastSeq`；`event_seq <= 上一条` 命中即强制留痕，不被 `arrivals` / `renders` 去重集合吞掉，原始重复/倒序记录因此能进 snapshot。
- **求值侧按请求作用域分组**：分组键为 `session_id` / `turn_id` / `request_id` / `trace_id`；`attempt_id` 不是作用域边界。禁止先按序号排序再证明单调；两个独立请求各自 `1→2` 的全局序列 `1→2→1→2` 是正常形态。
- **同事件跨层同号**：同一 SSE 事件的 `ui_arrival` 与 `ui_render` 共享一个 `event_seq`；跨层只查倒序，`event_seq_duplicate` 仅用于同层重复。
- **异常只记原始序列**：序号异常判 `UNDECIDED`，保留原始采集顺序与原始值，不重排后再判。

## 5. 渲染证据口径

- `rendered=true` 必须有绘制证据（rAF 双回调）**且** DOM 节点存在；定时器到点不算绘制。
- `document.hidden` 期间一律 `rendered=false`、不写 `rendered_at`，原因 `no_paint_evidence`（`page_hidden` 为预留码，当前实现未写出）；节点存在但没画出来记 `no_dom_node`。真实 `visibilityState` 由采集记录另存，不靠原因码反推。
- 页面不可见时“定时器仍写了 rendered”是假绿，已固化为 UI 负控用例。

## 6. 交付顺序与 owner

| 顺序 | 事项 | owner | 本单元是否已做 |
| --- | --- | --- | --- |
| 1 | SSE 事件体补五个身份键与 `attempt_id` | gateway owner（`WorkflowBankChatController`） | 否，未碰 |
| 2 | `root_decision` / `ctrl-signal` 写点 | workflow adapter owner（`WorkflowInputBoundary` 一侧）或 Root integration owner | 否，未碰 |
| 3 | `MessageBubble` 补 `data-*` 属性 | UI 消息组件 owner | 否，未碰 |
| 4 | `ChatMessage` 扩展身份字段与透传 | UI 流式 owner（`types/chat.ts`、`lib/api.ts`、`hooks/useChat.ts`） | 否，未碰 |
| 5 | 把 recorder 接入流式回调 | UI 流式 owner | 否；组件已提交，接线待 owner |
| 6 | 求值器与转换入口 | 本单元 | 是，已提交 |

## 7. 本清单不覆盖

- 真实运行采集与浏览器证据（记 `NOT_RUN`，需 P10 窗口与 UI 接线完成）。
- 任何签收：组件层 PASS 不等于运行态，也不等于官方验收。
- 不改他人文件、不 commit 他人在途改动。
