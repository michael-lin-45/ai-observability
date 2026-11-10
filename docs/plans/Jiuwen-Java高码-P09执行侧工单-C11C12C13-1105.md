# P09 执行侧工单：C-11 / C-12 / C-13（1105）

状态：**身份方案 A 已获批**；**实际验证器与归属接口 1106 已由主线交付**（`BankDemoCallerVerifier`/`BankDemoSessionOwnership`/`BankDemoSessionAccess`）。**C-12/C-13 已接收施工（主线 `81329fd`，含 Root 只读出口），1106 Java 组件与读口已交付**（Root 只读组件 T1 见 `7729716`），但**公开接线与真实 SDK 持久交接仍未交付**，本体仍 `NOT_DELIVERED`；**C-11 三项只读核查已完成，本侧接线代码已落地，联调 NOT_RUN**。按项分工：**C-11** 由外包70 负责 gateway 受控透传 + 接收层鉴权/归属接线，超出边界的实际验证器与归属接口交主线交付；**C-12/C-13** 交主线执行侧实现，外包只消费接口、出证据。三项均未交付前，`P09-A01`–`A03`、`A04`–`A10` 继续 **BLOCKED**，可解除项数 **0**，不做签收。1105 主线接收裁决已并入本工单（`mobile-ai-bank-demo-integration-1101/docs/reviews/Jiuwen-Java高码-外包阶段审核与主线接收裁决-1105.md` §3）：C-12 复用 `BankPendingTransferReader`、Root 出口复用优先、计数限定为成功正控、唯一约束须配 claim/恢复。

依据：`docs/plans/Jiuwen-Java高码-P09确认与取消入口最小契约-1104.md` v3.2.3 §2、§4、§6.1、§7、§9；`docs/tests/observability/Jiuwen-Java高码-P09可信卡与办理漏斗-测试方案与用例-1104.md` §8。

## 0. 总览

| 项 | 内容 | 责任 owner | 阻塞用例 | 状态 |
| --- | --- | --- | --- | --- |
| C-11 | 调用者鉴权 + 会话归属校验 | 外包70：gateway 受控透传 + 接收层鉴权/归属接线；实际验证器、归属接口由主线交付（方案 A 已获批） | A01、A03、A07、A09 | 只读核查已完成；**身份方案 A 已获批**，两项交付 1106 已到；本侧接线代码已落地，**联调 NOT_RUN** |
| C-12 | 待确认操作视图（稳定接口 + 版本） | 主线执行侧实现，外包只消费 | A01、A02、A06、A09 | 已接收施工（`81329fd`）；**1106 Java 组件已交付**（`BankPendingTransferQueries`/`BankPendingTransferReader`）；公开 HTTP 接线与联调未做；本体 `NOT_DELIVERED` |
| C-13 | 单决定竞争、合法重放顺序、不二次进工具体 | 主线执行侧，与 C-12 一并明确 | A06、A08 | 已接收施工（`81329fd`）；**1106 Java 组件已交付**（`BankTransferDecisions`/`BankTransferDispatches`）；**真实 SDK 持久交接与冷恢复未交付**；公开提交暂不接；本体 `NOT_DELIVERED` |

**同级前置**：三项并列，缺一不可验收；不得把 C-13 降为后续优化，也不得只以 C-11/C-12 为前置。

## 1. 共同口径（三项都必须满足）

1. **身份唯一性**：`operation_id`/`attempt` 只由 leaf 在真实执行登记时生成；Root/入口/外包侧只读，不重算、不补造。
2. **幂等域**：`(session_id, operation_id, attempt)`，`choice` 不参与幂等键。
3. **校验顺序（三级，不可交换）**：① **调用者鉴权 + 会话归属** → ② **幂等重放判定** → ③ 未命中才校验五项投影与版本。合法重放**只免除投影新鲜度重判**，不免除鉴权与归属；鉴权失败一律先拒（`401`/`403`），**不得**因幂等命中返回原结果（禁止「缓存回执旁路」）。
4. **计数口径（1105 主线裁决）**：`CONFIRM` 胜出的 **1 条**限定为**成功正控**——**受理不等于业务成功**，受理后仍可能失败；`CANCEL` 胜出为**成功结算 0 条**（余额/流水零移动），但**允许取消记录与审计记录存在**。不得把「1 条」写成无条件。
5. **EOF 口径**：断连 ≠ 取消；已取得有效确认/已受理的操作允许正常完成。
6. **观测口径**：`binding_token` 只授 `shown`/`clicked`，不承担准入；`ctrl-signal` 只作辅助观察。
7. **承诺边界**：入口侧只保证「单决定 + 不重复进入工具体 + 结果可重放」，**不承诺任意外部副作用 exactly-once**。

## 2. C-11 鉴权与会话归属

| 项 | 要求 |
| --- | --- |
| 目标 | 确认/取消入口能识别**调用者**并在服务端校验**该会话属于该调用者**；仅凭知道 `session_id` 不得续跑 |
| 接口形态 | 原确认轨续跑入口统一接收：`session_id`、`operation_id`、`attempt`、`projection_version`、`choice`、**调用者凭据**（header/签名形态按已获批的方案 A、由实际验证器定义）。**gateway 受控透传合法调用者凭据**（缺失置空、不代生成、不签名/不验签/不改写 token）；当前只传 `Content-Type`，透传是 bank 接收层鉴权成立的前提，**不违反纯转发不变式**；**接收边界**完成鉴权与归属校验 |
| 持久化身份字段 | `caller_id`（准入边界签发并持久化）、`session_owner_id`（**唯一建立者在会话创建时写入**，客户端不可覆盖）、审计行 `auth_decision`（时间、结果、会话）。三项均禁止由客户端声明自证；**旧无 owner 会话不得按首次访问追认归属**，须标 `UNKNOWN` 或拒绝续跑 |
| 负控（每条都要能失败） | N-11-01 不带任何凭据 → 401，且无业务事件、无结算行<br>N-11-02 伪造/篡改凭据 → 401<br>N-11-03 用他人会话（归属不符）→ 403，不进入工具体<br>N-11-04 只带 `session_id` → 401/403，不得续跑<br>N-11-05 凭据过期/撤销 → 401，不得补签或静默降级<br>N-11-06 无凭据/归属不符但请求与已受理决定相同（幂等本可命中）→ 401/403，**不得**返回原 `receipt_id` 或 `200`（缓存回执旁路）<br>N-11-07 旧无 owner 会话首次被访问 → **不得追认为 owner**，须 403/409 或标 `UNKNOWN`，不进入工具体<br>N-11-08 gateway 未透传凭据或透传被删 → bank 侧必须 401，不得放行<br>N-11-09 gateway 以服务级 `ingestToken` 或观测 `binding_token` 替代调用者凭据 → 判红<br>N-11-10 gateway 代生成/改写/签名凭据 → 判红（破坏纯转发） |
| 停止点 | 实际验证器、归属接口已于 1106 交付；未联调、错误码未确定前**停止**宣称准入；不得用共享密钥/固定 token 冒充；不得让 gateway 验签/签名/改 token；若必须改主线独占接收边界 → **停并提交《主线接收请求》交主线** |
| 责任 owner | 外包70 负责 **gateway 受控透传 + 接收层鉴权/归属接线**；**身份方案 A 已获批**；**实际验证器与归属接口 1106 已交付**，本侧接线代码已落地，**联调 NOT_RUN**、未闭环。必须改主线独占接收边界时提交工单交主线，不得只用文档转移责任。边界内先行方案见 `docs/plans/Jiuwen-Java高码-P09-C11边界内先行方案-1105.md` |
| 外包消费边界 | 只调用入口并携带凭据；不在外包侧实现认证服务、不签发凭据、不建归属写者，不从日志/库表读取或缓存凭据为权威 |
| 不做什么 | 不在 gateway 验签/签名/改 token；不新增认证系统或信任域；不碰主线接收代码；不把观测/服务级 token 当调用者凭据；不以首次访问追认旧会话归属 |

### 2.1 外包先行三项（只读核查已完成 2026-11-05；1106 接线代码已落地，联调 NOT_RUN）

1105 轮只出**只读核查结论与定位证据**；1106 轮已落 C-11 接线代码（gateway 透传 + bank 入口校验），**仍未启服务、未占端口**。证据与停止点见 `docs/plans/Jiuwen-Java高码-P09-C11边界内先行方案-1105.md`。

| # | 事项 | 产出物 | 停止点 |
| --- | --- | --- | --- |
| 1 | **落点定位** | 校验=bank 自有接收层；**gateway 受控透传凭据**（只透传，不签名/不验签/不改 token） | 结论为必须改主线独占接收边界 → 停，转入《主线接收请求》 |
| 2 | **凭据复用方案** | 清点结论=无可复用调用者凭据/验证器；**1106 主线已交付 `BankDemoCallerVerifier`** | 需新建认证系统/信任域 → 停，不擅立 |
| 3 | **会话归属来源** | 原有边界无 owner/caller 字段；**1106 主线已交付 `BankDemoSessionOwnership`/`BankDemoSessionAccess`**；新增索引须唯一建立者+持久源+消费接口；旧无 owner 会话不追认 | 需外包自建归属写者 → 停并移交 |

**移交口径**：**身份方案 A 已获批**；**实际验证器与归属接口 1106 已交付**；**外包接线代码已落地**（gateway 受控透传 → 读头 → 调验证器 → 会话归属），**联调 NOT_RUN**，不得写成已联调或已签准入。其余若指向主线独占接收边界，按 `docs/plans/Jiuwen-Java高码-P09主线接收请求-C12C13与Root裁定出口-1105.md` 移交；不自行扩权，不只靠文档转移责任。

**核查结论（2026-11-05，只读）**：① **落点**=bank 自有接收层（`WorkflowBankChatController` 前置或 `WorkflowInputBoundary.open` 之前）做校验；**gateway 需受控透传凭据**（1105 时只传 `Content-Type`；透传不签名/不验签/不改 token，不违反纯转发）；② **凭据**=边界内原无调用者验证器（仅服务级 `ingestToken` 与只观测不验签的 `A2aAuthObservationFilter`；`FineGrainedAuthorizer` 仅测试 deny-all），**1106 主线已交付 `BankDemoCallerVerifier`**；③ **归属**=原无 `owner`/`caller` 字段、`session_id` 客户端可自报，**1106 主线已交付 `BankDemoSessionOwnership`/`BankDemoSessionAccess`**；新增归属索引须约定唯一建立者/持久数据源/消费接口，旧无 owner 会话不按首次访问追认。**本侧接线代码已于 1106 落地，联调 NOT_RUN**。证据与停止点见 `docs/plans/Jiuwen-Java高码-P09-C11边界内先行方案-1105.md` §1–§3。

## 3. C-12 待确认身份投影

| 项 | 要求 |
| --- | --- |
| 目标 | 确认发生前即可读取 leaf 的**待确认操作视图**；**不得写成「完全不存在」**——现有 `BankPendingTransferReader` 已能读取原 pending capture 的操作身份，应复用其读取路径；仍须交付的是**稳定公有投影、版本语义与竞争语义**。操作身份不靠终态结算行才产生；Root 只读受控投影，不成为第二权威写者 |
| 接口形态 | 优先复用 `BankPendingTransferReader` 的读取路径，对外收口为稳定公有投影（路径/事件形态由执行侧定），按 `session_id` 返回：`leaf_task_id`、`operation_id`、`attempt`、`projection_version`、`state`。接口必须在 `PENDING` 阶段可用；不接受外包直读 leaf 内部库表；**确缺能力才最小扩展**，不得默认另建一套平行读接口 |
| 持久化身份字段 | 优先复用现有身份字段；确缺才补。`leaf_task_id`（持久身份）、`operation_id`（leaf 生成、唯一）、`attempt`（真实执行序号）、`projection_version`（单调、签发点）、`state`（仅展示）。`operation_id`/`attempt` 写入后不可由 Root/入口改写 |
| 负控（每条都要能失败） | N-12-01 视图缺 `operation_id` → 拒绝续跑（409 语义），不猜值<br>N-12-02 入口/服务端重算 `operation_id` → 与 leaf 原值不一致即判红<br>N-12-03 缺 `attempt` 或跨 operation 借用 → 拒绝<br>N-12-04 版本回退/视图过期 → 拒绝，不回退到相邻 operation<br>N-12-05 跨 session 读取 → 403/未找到<br>N-12-06 用终态结算行补号 → 判红（视图必须在确认前可取）<br>N-12-07 绕开 `BankPendingTransferReader` 另建平行读源 → 出现两套身份来源或值不一致即判红 |
| 停止点 | 接口未稳定、版本语义未定、或仍需直读内部表前**停止**；不得由 Root 生成/补号；不得让外包承担权威存储 |
| 责任 owner | 主线执行侧（原操作身份扩展的所有者）；**已接收施工（`81329fd`）；1106 Java 组件已交付、公开 HTTP 接线与联调未做；本体 `NOT_DELIVERED`** |
| 外包消费边界 | 只读接口、只透传五项字段与版本；不写 leaf 表、不改 registry、不缓存为权威 |
| 不做什么 | 不做第二权威写者；不在外包侧持久化 operation 身份；不改 140-A 私有技术等待判据；不并发修改执行侧同一文件 |

## 4. C-13 单决定竞争与合法重放

| 项 | 要求 |
| --- | --- |
| 目标 | 同一 `(session, operation, attempt)` 只接受一次相容决定；合法重放先命中先返回；确认/取消竞争仅一胜，后到不二次进工具体 |
| 接口形态 | 入口写路径 + 幂等记录：首次决定落唯一约束行；重复同决定返回原受理/回执（`receipt_id`、`state`、`replayed=true`）；不同决定返回 409。响应字段与错误码由执行侧定，语义按契约 v3.2.2 |
| 持久化身份字段 | `decision_key=(session_id, operation_id, attempt)` **唯一约束**——只是**必要条件，不是充分条件**；须同时具备：`claim_id`/`fence_token`（**复用既有持久 claim/fence，确缺才补**）、`exec_identity`（真实执行身份：执行引用/PID+birth 等可核身份）、恢复记录（崩溃窗口续跑或标未知）。另含 `decision`（`CONFIRM`/`CANCEL`）、`status`（`ACCEPTED`/`COMPLETED`/`FAILED`）、`receipt_id`、`decided_at`、`projection_version_at_decide`、`request_id`（首个成功准入请求） |
| 负控（每条都要能失败） | N-13-01 同决定重放 → 200 `replayed=true`，唯一行仍 1，工具体调用数仍 1<br>N-13-02 重放发生在 `projection_version` 变化之后 → 仍 200，**不得 409**（先幂等后版本）<br>N-13-03 先 `CONFIRM` 后 `CANCEL` → 后到 409，取消不进入工具体，成功正控 1 条<br>N-13-04 先 `CANCEL` 后 `CONFIRM` → 后到 409，确认不进入工具体，成功结算 **0 条**，余额/流水零移动<br>N-13-05 并发双发 → 唯一约束只有一行，恰好一个胜出，另一个 409<br>N-13-06 工具体被调用 2 次（计数/埋点）→ 判红<br>N-13-07 顺序颠倒（先查版本后查幂等）→ 版本变化后的合法重放被误判 409，判红<br>N-13-08 崩溃窗口：决定已落库、工具体返回前进程重启 → 恢复须按原 claim/fence 续跑或标未知，**不得重复进入工具体**；二次进入判红<br>N-13-09 未知副作用：工具体可能已执行但无回执 → 不盲重跑、不伪造幂等回执；宣称已 exactly-once 判红<br>N-13-10 只有唯一约束、无 claim/fence 与恢复 → 并发+重启组合下出现二次进入工具体即判红 |
| 停止点 | 唯一约束、事务边界、**claim/fence 复用载体与恢复窗口**、并发模型未定前**停止**；不得用内存锁/日志去重冒充跨进程幂等；不得以「客户端重试幂等」替代数据库唯一约束；不得仅以唯一约束宣称副作用一次 |
| 责任 owner | 主线执行侧，与 C-12 一并明确接口、持久化身份、负控与停止点；**已接收施工（`81329fd`）；1106 Java 组件已交付；真实 SDK 持久交接与冷恢复未交付、公开提交暂不接 → 本体 `NOT_DELIVERED`** |
| 外包消费边界 | 按契约调用并核对计数/重放；不在外包侧实现幂等服务端、不做跨进程锁 |
| 不做什么 | 不承诺外部 exactly-once；不在入口之外补写结算；不以观测数据替代决定记录；**不实现主线独占的 R/S 原结算、恢复与确认并发** |

## 5. request_id / attempt_id（跨项口径）

| 字段 | 生成点 | 持久化 | 禁止 |
| --- | --- | --- | --- |
| `request_id` | **实际对外准入边界**，每次被接纳的外部请求唯一 | 落于 C-13 决定行（首个成功准入） | Root/观测侧补造；与 `operation_id` 混用；重放时改写原值 |
| `attempt_id` | 归**真实重试方**（谁重试谁生成） | 落于决定行/调用链 | 接收侧代生成；跨层复用；与业务 `attempt` 混为一谈 |
| P05 模型 attempt | 只属模型调用重试 | P05 自己的链路 | 拿来补 P09 业务 `attempt`；在 P09 里复用 |
| P09 业务 operation `attempt` | leaf 在真实执行登记时生成 | C-12 视图 + C-13 决定行 | 由入口/Root 生成；用模型 attempt 互推 |

合法重放可以带**新的 `request_id`**，但必须返回**原 `receipt_id`/原结果**；幂等判断不看 `request_id`。

## 6. Root / ctrl-signal 修正

| 项 | 修正后口径 | 撤回 / 禁止 |
| --- | --- | --- |
| Root | **复用优先**：先复用现有权威 SPI、DTO 与持久回执，确缺才最小扩展；只**记录与消费原裁定接口**，不新增结算 | 默认新增一套 Root 结算/回执；撤回「每个模型 attempt 都要一个 Root settlement」；不得把缺结算当 Root 失败 |
| attempt 分域 | P05 模型 attempt / Root turn 与 P09 业务 operation attempt **分域**，不得混用同一 attempt 域 | 用模型 attempt 补业务 attempt；以 Root turn 充当 operation attempt |
| `ctrl-signal` | 保持**辅助观察** | 作完成/失败判据；产生业务结算；改写原裁定 |
| 观测层 | 只读、只记，不改写业务结论 | 以观测事件替代业务回执；以 `state`/pending 文案授执行权 |

## 7. 交付与验收对接

- **触发条件**：C-11、C-12、C-13 全部给出，且入口可由**非浏览器客户端**触发（否则外包无法在不碰 UI 的前提下取证）。
- **外包将执行**：A01、A02、A03、A06、A07、A08、A09（按测试方案 §8 的 v3.1 判据）；A04/A05/A10 判据不变；A11 另需 gateway + UI 进运行集合。
- **证据要求**：真实 HTTP 状态与 exit code、决定行/结算行计数（`CONFIRM` **成功正控** 1 / `CANCEL` **成功结算** 0，取消与审计记录可存在）、工具体调用计数、claim/fence 与恢复计数、重放前后版本变化、余额/流水零移动；缺来源记缺源，不补数。
- **未联调/未交付前**：以上全部 BLOCKED，**不得**用本文档、接口草案或「接线代码已落地」宣称可验收。

## 8. 未决项（由执行侧 owner 定，不预判）

~~实际验证器的凭据形态与校验算法~~、~~归属接口的会话归属数据源~~（**1106 已交付**：受控 catalog + Redis 持久归属）；入口路径与错误码（本侧 C-11 已定 `401`/`403`/`503` + 受控 `reason` 码）；`projection_version` 的单调语义与签发点；决定行唯一约束的事务/并发实现；**持久 claim/fence 的复用载体与恢复窗口**；**`BankPendingTransferReader` 读取路径的复用边界**；Maven/模块归属与 release 口径。**身份方案 A 已获批**——上述为方案 A 落地时的实现细节，不属于方案选型或待定项。本工单只约定**范围、责任、负控、停止点**；施工状态以主线记录为准（`81329fd` 已接收；1106 已交付验证器/归属接口与 C-12/C-13/Root Java 组件；公开 HTTP 接线与 SDK 持久交接未交付；C-12/C-13 本体未交付）。

## 9. `00` 索引（主线负责，不由外包改）

外包不修改 `00` 索引；以下以**议题**形式写明需主线同步的内容（不锁行号、保留他人在途改动）：

| 议题 | 需同步内容 |
| --- | --- |
| 现行权威 | P09 以 **O1** 为现行：leaf 唯一生成身份、待确认操作视图五项绑定、调用者鉴权 + 归属、`binding_token` 仅观测、gateway 纯转发但**受控透传合法调用者凭据**（不签名/不验签/不改 token） |
| 作废条文 | 「token 当确认凭据」「只凭 `session_id` 续跑」「C-12 完全不存在」「仅 C-11/C-12 前置」「gateway 完全不用改」均标作废并指向 O1 与三条并列前置 |
| 不变式 | `CANCEL` 胜出成功结算 **0 条**（取消/审计记录可存在）；`CONFIRM` 1 条限定成功正控；公有投影不授执行权、不作 140-A 判据；归属仅由**唯一建立者**在会话创建时写入，**旧无 owner 会话不按首次访问追认**；gateway 只受控透传、不签名/验签/改 token |
| 变更记录 | 登记 v3 → v3.1 → v3.2（成功正控限定/持久回执）→ v3.2.1（gateway 受控透传/归属口径）→ v3.2.2（**身份方案 A 已获批**；C-12/C-13 限定组件成果 ≠ 接口交付）→ **1106 状态同步：验证器/归属接口已交付、C-12/C-13 Java 组件已交付、本侧接线代码落地但联调 NOT_RUN**；并登记 1105 主线裁决（复用优先、claim/恢复、计数口径、`00` 同步议题化） |

未同步前不称闭环（索引未闭环），A 系列继续 **BLOCKED**。

## 10. 1106 联调前置就绪（离线，不启服务）

| 产物 | 路径 | 状态 | 说明 |
| --- | --- | --- | --- |
| 测试 catalog | `tmp/test/p09-c11/catalog.json` | 已生成 | 4 条：`caller-a`、`caller-b`（可用），`caller-expired`、`caller-disabled`（负控）；只写凭据摘要，SHA-256 `7b670f54…13c707` |
| 明文凭据 | `tmp/test/p09-c11/tokens.json` | 本地受控 | 仅本机读取；`tmp/` 已被 `.gitignore` 忽略；不写日志、不进证据、不复制进 run 目录 |
| 生成方式 | `scripts/observability/p09_c11_prepare.py` | 已固化 | `secrets.token_urlsafe(48)` 生成 token，`sha256(token)` 写 catalog（去掉 `Bearer ` 前缀）；`--force` 才重生成 |
| Redis 6385 模板 | `tmp/test/p09-c11/redis-6385.conf` | 已生成 | `bind 127.0.0.1`、`port 6385`、`databases 16`（用 DB 0）、无密码、`appendonly no`、`save ""`、自有 `dir`；绝不触碰共享 `6379` |
| 用例执行器 | `scripts/observability/p09_c11_identity_cases.py` | 已固化 | 直连 `18411`；自带最小 RESP 客户端断言 owner/creation key；`--verify-config` 离线自检通过 |
| 窗口脚本 | `scripts/observability/run-p09-c11-identity-window.ps1` | 已固化，本轮未开窗 | `-PreflightOnly`/`-DryRun` 不启进程；正式窗按 Redis→桩模型→workflow-bank 顺序启动，反向回收自有 PID |

| 用例 | 期望判据 | 本次状态 |
| --- | --- | --- |
| `no-credential` | 无 `Authorization`、无 `sessionId` → `401` `BANK_DEMO_AUTH_REQUIRED`，且不新增任何 owner key | `NOT_RUN` |
| `invalid-token` | 形状合法但不在 catalog → `401` `BANK_DEMO_AUTH_REJECTED` | `NOT_RUN` |
| `expired-token` | catalog 已过期条目 → `401` `BANK_DEMO_AUTH_REJECTED` | `NOT_RUN` |
| `disabled-token` | catalog `enabled=false` 条目 → `401` `BANK_DEMO_AUTH_REJECTED` | `NOT_RUN` |
| `new-session` | `callerA` 无 `sessionId` → 新会话建立，owner + creation 各 1 条，SSE 完成 | `NOT_RUN` |
| `cross-caller` | `callerB` 用 `callerA` 会话 → `403` `BANK_DEMO_SESSION_FORBIDDEN`，owner 原值不变 | `NOT_RUN` |
| `unknown-session` | 形状合法但不存在 → `403` `BANK_DEMO_SESSION_FORBIDDEN`，事后该 owner key 仍不存在（不追认） | `NOT_RUN` |
| `balance-read` | SSE `COMPLETE` + `businessType=query_balance` + 桩模型 `run_balance_workflow` 增量恰 1 | `NOT_RUN` |

| 本轮显式不覆盖 | 口径 |
| --- | --- |
| gateway → 会话连续性 | `gateway.py` 本轮只证明 `Authorization` 透传，不补 `sessionId` 转发 → `NOT_RUN`，后续单独改动单独回归 |
| C-12 / Root 的 HTTP 级联调 | 主线只交付组件与组合钩子（`BankPendingTransferQueries` / `BankTransferDecisions` / `BankRootDecisionQueries` / `BankDemoSessionAccess`），**没有公开 HTTP 端点** → HTTP 级 `NOT_RUN` |
| C-13 公开提交 | 本轮不接；等真实 SDK 持久交接与冷恢复验证通过 |

| 开窗前置核查 | 结果（2026-11-06T04:33Z 快照） |
| --- | --- |
| 配置自检 | `--verify-config` PASS：4 条、摘要一致、Redis 模板无 `requirepass` |
| 内存 | 首次 `freeMemoryMB=6224`；复跑 `BuildOnly` 时降到 `1663` → 低于阈值 2500，脚本按规则 STOP（并发窗占用，`java` 582 MB / 452 MB） |
| 磁盘 | D 盘 `freeDiskGB=2.96`（阈值 2.0） |
| 端口 | `6385` / `18411` / `18309` 空闲；共享 `6379` 仍由 PID `4524` 持有，本窗不触碰 |
| RESP 自检 | `tmp/test/p09-c11/selfcheck_resp.py`：本地假 RESP 服务验证 `PING`/`GET`/`SCAN` 与 owner key 计算 → `SELFCHECK=PASS`（未起真实服务） |
| 离线构建 · Maven 参数 | `-llr` 在 Maven 3.9.16 已移除（`Unsupported options`）→ 改 `-o -Dmaven.repo.local=<隔离仓>` |
| 离线构建 · 来源标记 | 纯 `-o` 报 `spring-boot-starter-parent:4.0.7 (present, but unavailable)`；仅清隔离仓内 `_remote.repositories` 内部元数据，不动 `.m2` 与共享闭包 |
| 离线构建 · test 作用域 | `mockito-junit-jupiter:5.20.0`、`hamcrest:3.0` 在 `.m2` 与两个可用闭包均缺；run 副本移除 test 依赖 + `-Dmaven.test.skip=true`，源 pom 不动 |
| 离线构建 · 结果 | 修正后重跑被内存闸拦下（`2084 MB < 2500`）→ `NOT_RUN`，等内存回升重跑 |
| Maven 本体 | `boot` 下 `plexus-classworlds-2.11.0.jar`（54152 B）与 `.jar.corrupt`（54152 B）SHA-256 相同 `8971F135…CBBB2`，`.corrupt` 不是唯一副本；`mvn -v` exit 0；只核不修 |
| 开窗顺序 | 排在 P05 渲染缺口那轮之后；开窗前重跑 `-PreflightOnly`，不足即停 |

| 残留 | 路径 | 处理 |
| --- | --- | --- |
| 凭据与配置 | `tmp/test/p09-c11/{catalog,tokens}.json`、`catalog-summary.json`、`redis-6385.conf`、`redis/` | 保留供开窗复用；`tmp/` 已忽略，`--force` 重生成即轮换凭据 |
| 预检快照 | `tmp/test/p09-c11/preflight.json` | 每次 `-PreflightOnly` 覆盖 |
| RESP 自检 | `tmp/test/p09-c11/selfcheck_resp.py` | 临时件，开窗前可删 |
| 已删除残留 | `runs/buildcheck-1106d\|e\|f\|g` | 已删；每个约 0.30 MB（合计约 1.2 MB），D 盘前后差 77.81 MB（含并发活动），此前“约 2.6 GB”估计有误 |
| 剩余残留 | `runs/buildcheck-1106`（0.0 MB）、`buildcheck-1106b`（0.3 MB） | 开窗前删除 |
| 隔离仓 | `C:\Users\Administrator\AppData\Local\Temp\c11-m2` | 本窗唯一构建仓，不写 `.m2` |
| `.m2` 331 条 | `C:\Users\Administrator\.m2` | 不动、不恢复、不做镜像，等用户决定 |

本轮只做离线前置：catalog 与配置就绪、用例与窗口脚本固化、预检跑通；构建未完成（见上），未启动任何服务、未跑用例、未提交 commit。正式窗产物（`window-summary.json`、`cases.json`、峰值内存）待开窗后落 run 目录。

## 11. 执行侧四类接线清单（1106 第二轮，离线）

基线：主线只读 `74c62eb`；本侧 `WorkflowBankIdentityAdmission`（C-11 准入）与 `WorkflowBankChatController`（唯一接收边界）已落地。隔离仓 `c11-m2` 的 `agent-service-spec:0.1.3` 已替换为 dispatch 仓版本（109,985 B，SHA-256 `5AB6A18D775ACC2C670E3B8F22C28DEFBD0CF55796B3B25044CB31A699D50FFB`），多出 10 个 `ServeInputDecisionQuery` / `ServePendingInputTargetQuery` / `ServeUserInputDispatcher` 内部类；pom 未改、`.m2` 未碰。

### 11.1 坐标与签名比对

| 类别 | 主线公开坐标与签名（javap 实测） | 本侧对接点 | 结论 |
| --- | --- | --- | --- |
| C-12 投影 | `BankPendingTransferQueries(BankPendingTransferReader, SessionAccess)`；`read(String sessionId)` → `ProjectionObservation(PendingView, issueCode)`；`validate(sessionId, PendingView)` | `WorkflowBankIdentityAdmission.requestScopedAccess(Supplier<String>)` → `BankDemoSessionAccess`（每次读都重新鉴权+归属） | **可直接接**；仅缺 `PersistenceCheckpointer` 来源 |
| C-13 确认/取消 | `BankTransferDecisions(reader, BankMoneyExecutionStore, systemKey, SessionAccess)`（4 参即够）；`submit(Request(PendingView, Choice, requestId, requestAttemptId))` → `Admission(Receipt, replayed)`；内部顺序=先 `access.authenticateAndAuthorize`、再幂等 lookup、再 `reader.validate`+`inspect` | 同一 `SessionAccess`；`PendingView` 五项来自 C-12 投影 | **可直接接**（v1 语义）；durable-handoff v2 需 `ServePendingInputTargetQuery`，属缺件 |
| R/S Root 裁定 | `BankRootDecisionQueries(producer, ServeInputDecisionQuery, SessionAccess)`；`read(ServeInputIdentity(producer, conversationId, inputId))` → `Observation(Status{PERSISTED,WAITING_SOURCE,IDENTITY_MISMATCH,SOURCE_UNAVAILABLE}, Reference)` | 同一 `SessionAccess`；`PRODUCER` 用 `WorkflowBankApplication.PRODUCER` | **签名可接，source 缺件**：本模块无 `ServeInputDecisionQuery` 实现/bean |
| 派发宿主 | `BankTransferDispatches(BankMoneyExecutionStore, systemKey, SessionAccess, ServePendingInputTargetQuery, ServeUserInputDispatcher, ServeInputDecisionQuery, Clock, Budget)`；`start(Duration)` / `cycle()` / `inspect(session, leaf, attempt)` | `BankMoneyExecutionStore` 需 `RuntimeRedisClient`（准入内部已建，未暴露） | **只建宿主骨架**：三项 SPI 均缺件，不伪造 |
| 金额存储 | `BankMoneyExecutionStore(RuntimeRedisClient)`；`pendingProjections()` / `decisions(String)` 为包私有 | 只用公开构造器 + `readOnly()` | 包私有成员不可用，不反射 |

### 11.2 缺件与出入

| # | 缺件/出入 | 影响 | 处理 |
| --- | --- | --- | --- |
| M-1 | `PersistenceCheckpointer`：本模块 `WorkflowBankSessions.newSession().checkpointer()` 返回 `null`，无任何 leaf 持久状态 | C-12/C-13 读不到真实 pending | 组合根用 `CheckpointerFactory.create(new CheckpointerConfig("persistence", {db_type=sqlite, db_path=…}))` 新建；读不到即返回主线既有 issueCode（`BANK_MONEY_BINDING_MISSING` 等），不伪造 view |
| M-2 | `ServeInputDecisionQuery` / `ServePendingInputTargetQuery` / `ServeUserInputDispatcher` 只有 spec 类，本模块无实现、无 bean；主线从 SDK `ServeOrchestrator` 取 | Root 读口与 v2 派发的真实来源缺失 | 用 `ObjectProvider` 占位：缺失时 Root 端点返回 `503 ROOT_SOURCE_NOT_WIRED`，派发宿主不启动；不写 `PERSISTED` |
| M-3 | 隔离仓原 stock `agent-service-spec` 缺三类 10 个 class | 编译失败 | 已替换为 dispatch 仓 jar（见上），不改 pom |
| M-4 | `RuntimeRedisClient`：准入内部创建了 `JedisPooledRuntimeRedisClient` 但未保留 | 无法构造 `BankMoneyExecutionStore` | 准入增加包内只读访问器，复用同一 `JedisPooled`，不建第二连接 |
| M-5 | 主线 `BankMoneyExecutionStore.pendingProjections()/decisions()` 包私有 | 读口不能用投影权威 store | 只走公开构造器；C-12 用 2 参 reader（不带 `ReadOnlyPort`） |

### 11.3 接线顺序（逐项编译，不一铺四类）

1. **组合根** `WorkflowBankExecutionPorts`：只在 C-11 身份域开启时打开 checkpointer + `BankMoneyExecutionStore` + `BankPendingTransferReader`；关闭时整体禁用。
2. **C-12 投影**：`GET /api/jiuwen/workflow-bank/pending-transfer?sessionId=` → `BankPendingTransferQueries.read` → `200 {leaf_task_id, operation_id, attempt, projection_version, state}`；`view==null` → `409` + 主线 `issueCode`；鉴权失败 → `401/403`。
3. **C-13 确认/取消**：`POST /api/jiuwen/workflow-bank/pending-transfer/decision`，请求体五项投影 + `choice` + `request_id`/`request_attempt_id` → `BankTransferDecisions.submit` → `200 {receipt_id, state, choice, replayed}`。
4. **R/S Root 读口**：`GET /api/jiuwen/workflow-bank/root-decision?conversationId=&inputId=` → `BankRootDecisionQueries.read` → `{status, reference}`；source 缺失 `503`。
5. **派发宿主**：`WorkflowBankDispatchHost` 壳（`start/close`），三项 SPI 齐全才启动；缺任一即禁用并记录 `NOT_WIRED`。

每步完成后在本模块跑 `mvn -B -o -Dmaven.repo.local=<c11-m2> -Dmaven.test.skip=true compile`，记录 exit code。

### 11.4 本轮结果（2026-11-06）

| 步骤 | 内容 | 结果 |
| --- | --- | --- |
| 隔离仓 | `agent-service-spec-0.1.3.jar` 换为 dispatch 仓版本 | DONE：109,985 B / SHA-256 `5AB6A18D775ACC2C670E3B8F22C28DEFBD0CF55796B3B25044CB31A699D50FFB` |
| 基线 | 未改代码先编译 | `MVN_EXIT=0`（`runs/compile-1106j-baseline.log`） |
| 1 组合根 | `WorkflowBankExecutionPorts` + 准入 `runtimeRedis()` 访问器 | `MVN_EXIT=0` |
| 2 C-12 | `GET /pending-transfer`（401/403/409/200） | `MVN_EXIT=0`（`runs/compile-1106j-c12.log`） |
| 3 C-13 | `POST /pending-transfer/decision`（auth→重放→投影新鲜度由主线端口内定） | `MVN_EXIT=0`（`runs/compile-1106j-c13.log`） |
| 4 R/S Root | `GET /root-decision`（source 缺失 `503 ROOT_SOURCE_NOT_WIRED`） | `MVN_EXIT=0`（`runs/compile-1106j-root.log`） |
| 5 派发宿主 | `BankTransferDispatches` 宿主 | **NOT_WIRED**：三项 SDK SPI 无实现（M-2），且后台派发不得复用请求级调用者凭据（C-11 口径），不写死代码、不伪造 `access` |

产物：`WorkflowBankExecutionPorts.java`、`WorkflowBankExecutionController.java`；改动 `WorkflowBankIdentityAdmission.java`（暴露同一 Redis 客户端）、`WorkflowBankChatController.java`（组合根生命周期 + 包内访问器 + `refusalStatus` 包内可见）。

本轮未启动服务、未占端口、未碰共享 `6379`、未碰 `.m2`、未提交 commit；A 系列、新候选、原生、实际资金均 `NOT_RUN`。C-12/C-13/Root 本体仍为「离线接线已编译、联调 `NOT_RUN`」。

## 12. 缺件处置结论与 leaf 真实数据源（1106 第三步，改写 §11.2 的 M-1/M-3 处置）

### 12.1 M-1 `session.checkpointer()` 恒 null → 真实 leaf 状态从哪读

**定位（javap 实测，非推测）**：

| 环节 | 事实 | 证据 |
| --- | --- | --- |
| 生产持久域开关 | SDK Core checkpointer 由部署配置 `openjiuwen.service.middleware.checkpointer.type` 选择；`redis` 即 `RedisCheckpointer`，**未配置时默认 `in_memory`（无持久）** | `agent-service-adapters-agentcore-0.1.3.jar`：`Middle…AdapterRegistrar` → `AgentCoreCheckpointerConfigAssembler.build(…, RuntimeRedisClient)` → `RunnerConfig.setCheckpointerConfig`；类型仅 `in_memory`/`redis` |
| 写入者 | 宿主把 Runner 配置落库；本载体 `WorkflowBankSessions.newSession()` 是工作流图桩（`checkpointer()` 为 null），**不写 leaf 状态** | 本侧 `WorkflowBankSessions.java`；`AgentSessionApi` 走 `CheckpointerFactory.getCheckpointer()` 全局默认 |
| 键格式 | `Checkpointer.resolveNsKey(sessionId, "agent", agentId, "agent_state_blobs")` 与 `…_dump_type` → `<sessionId>:agent:<agentId>:agent_state_blobs` | `agent-core-java-0.1.17-obs-bank-consumer-1.jar`：`PersistenceCheckpointer$PersistenceAgentStorage.save/recover`；`Checkpointer.buildKeyWithNamespace` |
| 本侧具体键 | `<conversationId>:agent:transfer-agent:agent_state_blobs`（sessionId=leaf `conversationId`，agentId 由 reader 的 `AgentCard.id="transfer-agent"` 固定），共 2 个键 | `BankPendingTransferReader` 第 23/42 行；`ToolInterruptionState.INTERRUPTION_KEY="__react_agent_interruption__"` |
| 读取方式 | `new PersistenceCheckpointer(new RedisStore(new JedisPooled(host, port)))`：只读 GET pipeline，识别原 redis 写格式，不刷新 TTL、不建会话、不写 permit | `BankMoneyExecutionRedisTest#originalRedisCheckpointIsReadableThroughTheNonRefreshingPersistenceView`（keys=2、pttl 不增） |

**处置结论**：
- **读侧 = 执行侧临时替代（已落地）**：组合根不再新建空 sqlite，改为对部署 Redis 的只读视图；
- **写侧/部署 = 等主线补**：叶子宿主必须以 `openjiuwen.service.middleware.checkpointer.type=redis` 启动并指向同一 Redis；未切时本侧如实返回 `BANK_MONEY_BINDING_MISSING`，不伪造投影。

**代码改动（本轮）**：`WorkflowBankExecutionPorts.open(identity)` 去掉 sqlite/`CheckpointerFactory`，改为 `PersistenceCheckpointer(new RedisStore(new JedisPooled(host,port)))`，独立连接（`close()` 只关自己的客户端，不影响准入连接）；准入新增包内 `redisEndpointHost()/redisEndpointPort()`。编译 `MVN_EXIT=0`（`runs/compile-1106k-m1.log`，30 个源文件）。

### 12.2 M-2 SDK 三件套只有 spec 类 → 需主线交付的接口清单

| # | 需主线交付 | 现状（javap/字节码实测） | 本侧兜底 |
| --- | --- | --- | --- |
| 1 | `ServeInputDecisionQuery` 实现 + 可注入 Bean（Root 原裁定读取） | spec 接口在 `agent-service-spec-0.1.3`；`DefaultServeOrchestrator`/`A2AEnabledServeOrchestrator` 均未实现它 | `ObjectProvider`，缺失 `503 ROOT_SOURCE_NOT_WIRED` |
| 2 | `ServePendingInputTargetQuery` 实现（C-13 v2 durable handoff 目标） | 同上，仅接口 | v2 端口不接，保持 v1 |
| 3 | `ServeUserInputDispatcher` 实现 | dispatch 仓 `agent-service-app-0.1.3` 内含 `com.openjiuwen.service.app.controller.a2a.SdkUserInputDispatcher(RequestHandler, ServeInputBoundaryFactory, ServePendingInputTargetQuery)`；本侧隔离仓同坐标 jar（508,635 B / `2B0D913E…`）**没有该类** | 派发宿主 `NOT_WIRED` |
| 4 | 装配入口 | `SdkUserInputDispatcher` 依赖非 Spring 的 A2A `RequestHandler`，需主线给出 Bean 或 HostedRuntime 装配方式 | 不写死、不反射 |
| 5 | 坐标确认 | dispatch 仓同坐标 `agent-service-app:0.1.3` 为 1,016,516 B / SHA-256 `447FBD1CAF3DF00EC4CA2A81E7BD7FF2537B0D22D57C253DA025635EDB1B31AD` | 仅登记，不换 jar |

**处置结论：等主线补**（不伪造实现；后台派发亦不得复用请求级凭据，见 §1.3）。

### 12.3 M-3 stock jar 缺 10 个 class → 替换的坐标与来源（写入工单）

- 坐标：`com.openjiuwen:agent-service-spec:0.1.3`
- 来源构建仓：`C:\Jiuwen\builds\p09-150-dispatch-1106\repository`（该仓 1,193 个 jar；仓内路径 `com/openjiuwen/agent-service-spec/0.1.3/agent-service-spec-0.1.3.jar`）
- 产物：109,985 B，SHA-256 `5AB6A18D775ACC2C670E3B8F22C28DEFBD0CF55796B3B25044CB31A699D50FFB`
- 对照（同坐标、stock 版本）：`p09-150-root-port-1106` 仓 103,764 B、`p09-150-auth-1105` / `p09-150-t4-source-1105` 仓 99,465 B，均缺 `ServePendingInputTargetQuery` 相关 10 个 class
- 本侧状态：隔离仓 `c11-m2` 已换为同 dispatch 版本（大小/哈希一致）；`pom.xml` 未改、用户 `.m2` 未碰
- **处置结论：执行侧临时替代（仅隔离仓，已登记）**；正式构建的坐标版本与 `dependency-source-lock` 口径由主线 release 定，未定前不写「已发布」。

### 12.4 M-4 / M-5 登记

| # | 处置 | 落地 |
| --- | --- | --- |
| M-4 | 执行侧临时替代（已补） | 准入包内 `runtimeRedis()`；`BankMoneyExecutionStore` 复用同一 `JedisPooled`，不建第二连接 |
| M-5 | 执行侧临时替代（已补） | 只用 `BankMoneyExecutionStore` 公开构造器/`readOnly()`；C-12 用 2 参 `BankPendingTransferReader`，不反射包私有成员 |

## 13. 开窗联调（1106 第三步）——就绪门与判据修正后 8/8 PASS

> 首查（`-PreflightOnly`）内存 1277 MB 曾低于阈值，按闸停过一次；复测回升后每次开窗前都重新执行 preflight（`window-1106k/l/n` 均为内存 ≥2500 MB 才启动，末次 3469 MB）。

**首次前置重核（`tmp/test/p09-c11/preflight.json`，仅记录，未据此放行）**：

| 项 | 实测（2026-11-06T10:56:31Z） | 阈值/期望 | 结果 |
| --- | --- | --- | --- |
| 内存 | **1277 MB** | ≥ 2500 MB | **FAIL** |
| D 盘 | 23.03 GB | ≥ 2 GB | PASS |
| 端口 18309 / 18411 / 6385 | `listeners=[]` 全空 | 必须空 | PASS |
| 共享 6379 | PID 4524 在听（未触碰、未连接） | 只读观察 | 未动 |
| catalog/tokens/redis conf | 4 个 caller（`caller-a/b/disabled/expired`），catalog SHA-256 `7b670f545b884a56825c515e1789ab8f3f61977ecef0ab03184b867e4b13c707` | 配置可读 | PASS |

**首轮（`window-1106k`）停点**：资源闸通过、jar 构建成功、Redis 6385 起过；就绪门 `status=200` 被判未就绪 → 回收三进程、`portsAfterRecycle=[]`、无残留。

**就绪门根因（已核）**：`WorkflowBankChatController` 的 `ready = owner-registered && ingest-token 非空`；窗口启动参数只给了前两项，未给 `--workflow.bank.ingest-token`，于是 `/api/jiuwen/workflow-bank/runtime-info` 正常返回 200 但 body `ready=false / ready_reason=OWNER_NOT_REGISTERED`。200 是正确语义（信息端点可用，就绪在 body 内表达），应用也已完整初始化（Tomcat 18411、Started 11.8 s）。**修法：窗口补一个非凭据 fixture token，不放宽探针判据**；`Wait-HttpJson` 失败时补记 body 片段以便下次定位。

**次轮两处判据错配（非应用缺陷，已按既有合同修正）**：
1. `deterministic_model.py` 的 `toolRequests` 把 `finish=stop` 的收尾响应也计数（回填工具结果后仍会选中同一工具名）→ 每轮 +2；应用日志 `Executing tool: run_balance_workflow` 每轮恰 1 次，改为只计 `finish=tool_calls`。
2. 余额用例把 `businessType` 断言成工具名 `query_balance`，既有 SSE 合同值为 `readonly_workflows`（P05 证据 `sse-raw-balance-supported-20520.70.bin` 同值），改回合同值；`contentMentionsBalance` 与 `toolDelta==1` 判据不变。

**开窗结果（`window-1106n`，8/8 PASS，`cases.json`；内存 3469 MB 预检 PASS、D 盘 30.11 GB、三端口空）**：

| # | 用例 | 结果 | 关键证据 |
| --- | --- | --- | --- |
| 1 | 无凭据 | PASS | `http=401 BANK_DEMO_AUTH_REQUIRED`；owner keys 0→0 |
| 2 | 无效 token | PASS | `401 BANK_DEMO_AUTH_REJECTED`；owner delta 0 |
| 3 | 过期 token | PASS | `401 BANK_DEMO_AUTH_REJECTED`；owner delta 0 |
| 4 | 禁用 token | PASS | `401 BANK_DEMO_AUTH_REJECTED`；owner delta 0 |
| 5 | 新会话建立并归属 | PASS | `200 text/event-stream`，2 事件完成；owner field `subject=caller-a`、`system=mobile-bank-jiuwen-java`；creation delta 1 |
| 6 | 越权（callerB 用 callerA 会话） | PASS | `403 BANK_DEMO_SESSION_FORBIDDEN`；owner 值未变 |
| 7 | 未知会话 | PASS | `403 BANK_DEMO_SESSION_FORBIDDEN`；owner key 不存在；creation delta 0（不追认） |
| 8 | 余额读 | PASS | `200` SSE 完成、`businessType=readonly_workflows`、内容含「余额」、`run_balance_workflow` 增量 **1**（1→2） |

回收：workflow-bank → stub → redis 全部 stopped，`portsAfterRecycle=[]`。未碰共享 `6379`（PID 4524 只读观察）、未碰用户 `.m2`、未提交 commit；gateway 会话连续性、C-12/Root HTTP、C-13 公开提交仍 `NOT_RUN`，A 系列、新候选、原生、实际资金仍 `NOT_RUN`。**本次只记「执行侧联调通过」，不构成正式签收。**

## 14. 收尾（1106 末轮）：线到此停，交接待提交清单与续作条件

**方向调整记录**：用户已把优先级重排为「Jiuwen Java 高码接入可观测平台的四场景最小闭环」；公开确认取消（C-11 公开入口）、跨进程资金恢复、全故障矩阵、真实拒办降为低优。C-11 身份链路以 8/8 执行侧联调为**收尾点**，C-12/C-13 不再向前铺。

### 14.1 本轮负路径与 gateway 的最终状态

| 项 | 状态 | 说明 |
| --- | --- | --- |
| C-12 `GET /pending-transfer` 负路径（无 leaf → 409 + issueCode；鉴权先于投影） | **NOT_RUN** | 本轮只做了源码核对，未起窗口、未执行任何 HTTP 用例，未产生状态码证据 |
| Root `GET /root-decision` 负路径（503 `ROOT_SOURCE_NOT_WIRED`、无 `PERSISTED` 写入） | **NOT_RUN** | 同上；未做库/键前后比对 |
| `POST /pending-transfer/decision` 负路径（`state` 固定 `PENDING`、auth→重放→新鲜度） | **NOT_RUN** | 同上；未改产品代码 |
| gateway 会话连续性（同 subject 两轮同 session、换 subject 403 不追认） | **NOT_RUN** | 本轮未改 `gateway.py`、未经 gateway 转发任何请求 |
| C-13 公开提交 | **NOT_RUN** | 仍等 M-2 的 `ServeInputDecisionQuery`/`ServePendingInputTargetQuery` 实现与 `SdkUserInputDispatcher` 装配 |

可交付结论只有 §13 的 8 条「执行侧联调通过」，其余一律不得扩写。

### 14.2 待提交文件清单（未提交，仅交接登记）

本线（C-11/C-12/C-13 执行侧）新增：

- `demo/mobile-bank-jiuwen-java/adapter/workflow-bank/src/main/java/com/bankdemo/jiuwen/workflow/WorkflowBankIdentityAdmission.java`
- `demo/mobile-bank-jiuwen-java/adapter/workflow-bank/src/main/java/com/bankdemo/jiuwen/workflow/WorkflowBankExecutionPorts.java`
- `demo/mobile-bank-jiuwen-java/adapter/workflow-bank/src/main/java/com/bankdemo/jiuwen/workflow/WorkflowBankExecutionController.java`
- `scripts/observability/run-p09-c11-identity-window.ps1`
- `scripts/observability/p09_c11_identity_cases.py`
- `scripts/observability/p09_c11_prepare.py`

本线修改：

- `demo/mobile-bank-jiuwen-java/adapter/workflow-bank/src/main/java/com/bankdemo/jiuwen/workflow/WorkflowBankChatController.java`
- `demo/mobile-bank-jiuwen-java/adapter/workflow-bank/pom.xml`
- `demo/mobile-bank-jiuwen-java/adapter/testing/deterministic_model.py`（工具体计数只记 `finish=tool_calls`）
- `docs/plans/Jiuwen-Java高码-P09执行侧工单-C11C12C13-1105.md`（本工单 §11–§14）
- `docs/plans/Jiuwen-Java高码-P09-C11边界内先行方案-1105.md`
- `docs/plans/Jiuwen-Java高码-P09主线接收请求-C12C13与Root裁定出口-1105.md`

**不在本单范围**：`gateway.py`（本轮未改、未跑）、P05/P06/P10 各自的脚本与证据目录、`.cursor/`/`.trae/`/`docs/agents/` 等规则与工具文件——这些是仓库内其他线的改动，提交时需按线拆分，不得混入本单。

**证据（未纳入 git，保留在 `tmp/test/p09-c11/`）**：`runs/window-1106k|l|m|n/`（构建摘要、`cases.json`、日志、审计 NDJSON）、`runs/compile-1106k-m1.log`、`preflight.json`、§12 用的 javap/扫描输出。

### 14.3 续作条件（接手前必须满足）

1. **M-1 写侧（等主线补）**：叶子宿主必须以 `openjiuwen.service.middleware.checkpointer.type=redis` 启动并指向本侧同一 Redis；否则 `pending-transfer` 如实返回 `BANK_MONEY_BINDING_MISSING`。读侧已按 `<sessionId>:agent:transfer-agent:agent_state_blobs` 用 `PersistenceCheckpointer(new RedisStore(...))` 只读视图实现（§12.1）。
2. **M-2（等主线补）**：需主线交付 `ServeInputDecisionQuery`、`ServePendingInputTargetQuery` 的实现，以及 `SdkUserInputDispatcher`（`RequestHandler`+`ServeInputBoundaryFactory` 装配）。本侧 `ObjectProvider` 缺失时回 `503 ROOT_SOURCE_NOT_WIRED`，派发宿主保持 `NOT_WIRED`。
3. **M-3（执行侧临时替代，已登记）**：坐标 `com.openjiuwen:agent-service-spec:0.1.3`，来源构建仓 `C:\Jiuwen\builds\p09-150-dispatch-1106\repository`，109,985 B / SHA-256 `5AB6A18D775ACC2C670E3B8F22C28DEFBD0CF55796B3B25044CB31A699D50FFB`；正式 release 的坐标版本口径待主线定。
4. **C-13 公开提交**：等第 2 条落地后再接；未落地前保持 `NOT_RUN`。
5. **gateway 会话连续性**：需先给 `gateway.py` 增加 `sessionId` 转发（当前只透传凭据），再经真实转发跑同 subject 两轮同 session、换 subject 403 不追认；完成前保持 `NOT_RUN`。
6. **状态口径**：只有 §13 的 8 条记「执行侧联调通过」；A 系列、新候选、原生、实际资金、C-13 公开提交、C-12/Root HTTP 级联调均为 `NOT_RUN`，不得用组件/编译/文档替代。

### 14.4 回收确认（2026-11-06 末轮）

- 端口：`18309`/`18411`/`6385`/`18412` 全 free；共享 `6379` 仍为 PID 4524（系统 Redis 服务，未连接、未写入）。
- 进程：无本线遗留的 workflow-bank / stub-model / redis-6385 进程（仅有他项目的 `bank-i18n` java PID 28164 与系统 redis）。
- 临时目录：`tmp/test/p09-c11/runs/*` 仅保留证据（无运行中锁文件/未完成构建目录）；未提交 commit；用户 `.m2` 未碰。

### 14.5 停放记录（2026-11-07，四场景构建解阻）

**原因**：三个 P09 未跟踪文件阻断 `workflow-bank` 的 `mvn -o compile`——它们引用本工作树 `adapter/business-result` 源码中不存在的类（`BankDemoCallerVerifier`、`BankPendingTransfer*`、`BankTransferDecisions`、`BankRootDecisionQueries`、`BankDemoSessionAccess`/`Ownership`），并依赖本分支已移除的 `ServeInputDecisionQuery`（本分支 SDK 解析 `0.1.4`，仅 `0.1.3` 有）。失败点全在这三个文件，P05 四场景代码本身无编译错。P09 已后置，故**停放而非删除**。

**停放目录**：`tmp/test/p09-handover-1107/`（内容一字未改，移动前后 SHA-256 一致）。

| 文件 | 大小 | SHA-256 |
| --- | --- | --- |
| `WorkflowBankIdentityAdmission.java` | 6,516 B | `05AB6A643224AFE617D50B533A02763B4624E0342EA942BAD5DF48F0416E986C` |
| `WorkflowBankExecutionPorts.java` | 4,305 B | `6EB827DDF754D76F00FE6AD608147542C782BBA6C30B8AA43D26A44633E72CA2` |
| `WorkflowBankExecutionController.java` | 11,370 B | `8B6D6DF0C69FA924B5143611E110A0DDC5B31EBA0C7B3B61ABEA6862126AB8A3` |

**撤出构建路径的改动（仅 P09 自己）**：

- `WorkflowBankChatController.java`：撤 11 处鉴权/归属接线（`BankDemoCallerVerifier`/`RequestHeader` import、`identity`/`executionPorts` 字段与访问器、5 个 identity `@Value`、身份域构造、`executionPorts` 组合根、`close()`、`identity_enabled`、`@RequestHeader Authorization`、sid 准入块、`refusalStatus`）。**P05 四场景 `route`/`render`/`businessType`/`businessInput`/转账与产品卡片渲染全部保留**，`git diff` 复核剩余 hunk 仅 P05。
- `pom.xml`：回到 HEAD——撤销 `com.bankdemo.jiuwen:business-result:0.1.2`、`redis.clients:jedis`；`com.openjiuwen:agent-core-java` 由 `0.1.17-obs-bank-consumer-1` 回到 `0.1.16`。`git diff` 已为空。
- `deterministic_model.py` 的 `toolRequests` 修正**保留**（只计 `finish=tool_calls`，对四场景同样有效）。

**恢复**：步骤、pom 坐标、控制器需恢复的位置、M-1~M-5 前置条件全部写在 `tmp/test/p09-handover-1107/RESTORE.md`。§14.2 待提交清单保持原样，作为恢复后的待提交基线；§14.1 各项状态与 §14.3 续作条件不变。

**已验证到哪一步**：`pwsh -NoProfile -File tmp/test/p09-c11/mvn-compile.ps1 -Goal compile` → **`BUILD SUCCESS` / `MVN_EXIT=0`**（`Compiling 27 source files`，停放前 30；日志 `[ERROR]`/`BUILD FAILURE` 计数 0，`compile-1107.log` 在停放目录）；源码树与 `target/classes` 中 P09 类均为 0。首次编译曾因隔离仓 `c11-m2` 只有 `0.1.17`、缺 HEAD 的 `0.1.16` 而 `MVN_EXIT=1`，已从用户 `.m2` **只读复制** `agent-core-java:0.1.16` 与 `error_prone_annotations:2.41.0` 到隔离仓后重跑成功（`.m2` 未改）。**仅验证模块编译；四场景运行、开窗联调均未重跑，记 `NOT_RUN`**；未碰 P05、共享 `6379`、未提交 commit。

