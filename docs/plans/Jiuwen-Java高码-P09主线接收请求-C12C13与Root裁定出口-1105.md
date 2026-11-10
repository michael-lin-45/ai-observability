# P09 主线接收请求：C-12 / C-13 与 R/S Root 裁定出口（1105）

用途：我方无法直接向主线会话《执行 Jiuwen 主线工作包135》发消息，本文件由主人转交，可整段贴入。范围只含 **C-12、C-13 与 R/S Root 只读裁定出口**；C-11 由外包70 先行，超出其边界的部分另列移交清单（§4）。**本请求不改主线文件、不启服务、不做签收。**

依据：`docs/plans/Jiuwen-Java高码-P09确认与取消入口最小契约-1104.md` v3.2.3 §2、§4、§6.1、§7、§9；`docs/plans/Jiuwen-Java高码-P09执行侧工单-C11C12C13-1105.md`；主线 1105 接收裁决 `mobile-ai-bank-demo-integration-1101/docs/reviews/Jiuwen-Java高码-外包阶段审核与主线接收裁决-1105.md` §3。**主线状态（1106 同步）**：`81329fd` 为明确接收与施工记录（**含 Root 只读出口**），`7729716` 已交付 **Root 只读组件 T1**；**1106 已交付 C-12/C-13/Root 的 Java 组件与读口**。**公开 HTTP 接线与真实 SDK 持久交接仍未交付，C-13 公开提交暂不接，C-12/C-13 本体仍 `NOT_DELIVERED`**（不得把组件成果写成接口已交付）。**身份方案 A 已获批**；**实际验证器与归属接口 1106 已交付**，本侧接线代码已落地、**联调 NOT_RUN**。A 系列继续 BLOCKED、解除项数 **0**。

## 0. 共同口径

1. **身份唯一**：`operation_id`/`attempt` 只由 leaf 在真实执行登记时生成；Root 只读并保存受控投影，不重算、不补造。
2. **顺序固定**：调用者鉴权 + 会话归属 → 幂等重放判定 → 未命中才校验投影版本。鉴权失败一律先拒（`401`/`403`），不得因幂等命中返回原结果。
3. **计数**：`CONFIRM` 的 **1 条**限定为**成功正控**（受理不等于业务成功，受理后仍可能失败）；`CANCEL` 胜出为**成功结算 0 条**（余额/流水零移动），但**允许取消记录与审计记录存在**。EOF ≠ 取消。不承诺外部 exactly-once。

## 1. C-12 待确认身份投影

| 项 | 内容 |
| --- | --- |
| 现状（1105 裁决） | **不是「完全不存在」**：`BankPendingTransferReader` 已能读取原 pending capture 的操作身份，应复用其读取路径，不另建平行读源 |
| 目标 | 确认发生前即可读取 leaf 的**待确认操作视图**；`PENDING` 阶段即有身份，不等终态结算行；须交付的是**稳定公有投影、版本语义与竞争语义** |
| 接口形态 | 复用 `BankPendingTransferReader` 路径收口为稳定**只读**公有投影，按 `session_id` 返回 `leaf_task_id`、`operation_id`、`attempt`、`projection_version`、`state`；确缺能力才最小扩展，路径/形态由主线定 |
| 持久化身份 | 优先复用现有身份字段，确缺才补：`leaf_task_id`（持久身份）、`operation_id`（leaf 生成、唯一）、`attempt`（真实执行序号）、`projection_version`（单调、签发点）；写入后 Root/入口不可改写 |
| 负控 | N-12-01 缺 `operation_id` → 拒绝（409），不猜值<br>N-12-02 服务端重算 `operation_id` → 与 leaf 原值不一致即判红<br>N-12-03 缺 `attempt` 或跨 operation 借用 → 拒绝<br>N-12-04 版本回退/视图过期 → 拒绝<br>N-12-05 跨 session 读取 → 403/未找到<br>N-12-06 用终态结算行补号 → 判红<br>N-12-07 绕开 `BankPendingTransferReader` 另建平行读源 → 两套身份来源或值不一致判红 |
| 停止点 | 接口未稳定、版本语义未定，或需外包直读内部表时停；不得由 Root 补号 |

## 2. C-13 单决定竞争与合法重放

| 项 | 内容 |
| --- | --- |
| 目标 | 同 `(session, operation, attempt)` 仅接受一次相容决定；合法重放先命中先返回；竞争后到不二次进工具体 |
| 接口形态 | 入口写路径 + 幂等记录：首次决定落唯一约束行；重复同决定返回原受理/回执（`receipt_id`、`state`、`replayed=true`）；不同决定返回 `409` |
| 持久化身份 | `decision_key=(session_id, operation_id, attempt)` **唯一约束**（必要条件，非充分条件）；须配 `claim_id`/`fence_token`（**复用既有持久 claim/fence，确缺才补**）、`exec_identity`（真实执行身份）、恢复记录；另含 `decision`、`status`、`receipt_id`、`decided_at`、`projection_version_at_decide`、`request_id`（首个成功准入） |
| 负控 | N-13-01 同决定重放 → 200 `replayed=true`，唯一行 1、工具体调用 1 次<br>N-13-02 投影版本变化后重放 → 仍 200，不得 409<br>N-13-03 先 `CONFIRM` 后 `CANCEL` → 后到 409，成功正控 1 条<br>N-13-04 先 `CANCEL` 后 `CONFIRM` → 后到 409，成功结算 **0 条**（取消/审计记录可存在）<br>N-13-05 并发双发 → 唯一行 1、恰一胜出<br>N-13-06 工具体被调用 2 次 → 判红<br>N-13-07 顺序颠倒（先查版本/先幂等后鉴权）→ 判红<br>N-13-08 崩溃窗口：决定落库后、工具体返回前重启 → 按原 claim/fence 续跑或标未知，二次进入工具体判红<br>N-13-09 未知副作用而不盲重跑、不伪造幂等回执；宣称 exactly-once 判红<br>N-13-10 只有唯一约束、无 claim/fence 与恢复 → 并发+重启组合出现二次进入工具体判红 |
| 停止点 | 唯一约束、事务边界、claim/fence 复用载体与恢复窗口、并发模型未定前停；不得仅以唯一约束宣称副作用一次 |

## 3. R/S Root 裁定出口（复用优先；Root 只读 T1 已交付）

| 项 | 内容 |
| --- | --- |
| 现状（1106 状态同步） | `81329fd` 明确接收（含 Root 只读出口）；`7729716` 已交付 Root 只读组件 T1；**1106 已交付 C-12/C-13/Root 的 Java 组件与读口**（`BankPendingTransferQueries`、`BankTransferDecisions`、`BankRootDecisionQueries` 等）；**公开 HTTP 接线与真实 SDK 持久交接仍未交付**，C-13 公开提交暂不接 → **C-12/C-13 本体仍为 `NOT_DELIVERED`**，不得把组件成果写成接口已交付 |
| 复用优先（1105 裁决） | **先复用现有权威 SPI、DTO 与持久回执，确缺才最小扩展**；不得默认新增一套 Root 结算/回执；模型 attempt / Root turn 与 P09 业务 operation attempt **分域** |
| 目标 | R/S 侧提供**只读裁定出口**供 Root 消费原裁定；Root 只记录与消费，**不新增结算** |
| 接口形态 | 复用现有只读 SPI/DTO 收口，按 `(session_id, operation_id, attempt)` 返回原裁定与持久回执（`decision`、`receipt_id`、`state`）；不提供写入口 |
| 持久化身份 | 复用现有回执字段；确缺才补 `root_ref`（消费引用）；`decision_key`、`receipt_id`、`decided_at`；Root 侧不复制结算权威 |
| 负控 | N-Root-01 Root 新增结算行 → 判红<br>N-Root-02 要求「每个模型 attempt 一个 Root settlement」→ 视为撤回口径，判红<br>N-Root-03 把缺结算当 Root 失败 → 判红<br>N-Root-04 以 `ctrl-signal` 作完成/失败判据 → 判红（仅辅助观察） |
| 停止点 | 需新增结算、改写原裁定或产生第二权威写者时停 |

## 4. 边界重申

- **不接管外包 UI/gateway 功能**：确认卡渲染与 INTERRUPT 文本解析、`shown`/`clicked` 观测写入、gateway 纯转发（不签名/不验签/不改 token）、绑定 token 签发与平台 verifier 均留在外包/平台侧。
- 主线只交付 C-12/C-13 的执行侧接口与 R/S 只读裁定出口；不代做外包 UI、不代填观测数据、不把观测事件当业务回执。
- 我方**不实现**主线独占的 R/S 原结算、恢复与确认并发；这些由主线负责，我方只消费其稳定接口与只读裁定出口。
- **C-11 移交清单（1106 已结）**：外包只读核查结论为——校验落点在 bank 自有接收层，**gateway 需受控透传合法调用者凭据**。**身份方案 A 已获批；实际验证器与归属接口 1106 已交付**；本侧**接线代码已落地**（透传 → 读头 → 调验证器 → 会话归属），**联调 NOT_RUN**。归属新增索引**不等于**第二权威，须同时明确**唯一建立者、持久数据源、消费接口**；**旧无 owner 会话不得按首次访问追认归属**（标 `UNKNOWN` 或拒绝）。详见 `docs/plans/Jiuwen-Java高码-P09-C11边界内先行方案-1105.md` §1–§3。

## 5. 需要主线回复

接口路径与字段、持久化表与唯一约束、claim/fence 复用载体、负控的可执行步骤或脚本入口、停止点确认。另请按议题同步 `00` 索引 §1/§2/§3/§6（现行权威、作废条文、不变式、变更记录），保留他人在途改动，不锁行号。当前状态：`81329fd` 已接收（含 Root 只读出口）、`7729716` 已交付 Root 只读组件 T1、**1106 已交付 C-12/C-13/Root Java 组件与读口（公开接线与 SDK 持久交接未交付、本体 `NOT_DELIVERED`）**；**身份方案 A 已获批，验证器与归属接口 1106 已交付、本侧接线代码落地但联调 NOT_RUN**；A 系列继续 BLOCKED，解除项数 **0**。
