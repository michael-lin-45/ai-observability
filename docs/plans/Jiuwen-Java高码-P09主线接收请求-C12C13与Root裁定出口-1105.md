# P09 主线接收请求：C-12 / C-13 与 R/S Root 裁定出口（1105）

用途：我方无法直接向主线会话《执行 Jiuwen 主线工作包135》发消息，本文件由主人转交，可整段贴入。范围只含 **C-12、C-13 与 R/S Root 只读裁定出口**；C-11 由外包70 先行，超出其边界的部分另列移交清单（§4）。**本请求不改主线文件、不启服务、不做签收。**

依据：`docs/plans/Jiuwen-Java高码-P09确认与取消入口最小契约-1104.md` v3.1 §2、§4、§6.1、§7、§9；`docs/plans/Jiuwen-Java高码-P09执行侧工单-C11C12C13-1105.md`。

## 0. 共同口径

1. **身份唯一**：`operation_id`/`attempt` 只由 leaf 在真实执行登记时生成；Root 只读并保存受控投影，不重算、不补造。
2. **顺序固定**：调用者鉴权 + 会话归属 → 幂等重放判定 → 未命中才校验投影版本。鉴权失败一律先拒（`401`/`403`），不得因幂等命中返回原结果。
3. **计数**：`CONFIRM` 胜出 → 成功结算 **1 条**；`CANCEL` 胜出 → **0 条**。EOF ≠ 取消。不承诺外部 exactly-once。

## 1. C-12 待确认身份投影

| 项 | 内容 |
| --- | --- |
| 目标 | 确认发生前即可读取 leaf 的**待确认操作视图**；`PENDING` 阶段即有身份，不等终态结算行 |
| 接口形态 | leaf 对外稳定**只读**接口，按 `session_id` 返回 `leaf_task_id`、`operation_id`、`attempt`、`projection_version`、`state`；路径/形态由主线定 |
| 持久化身份 | `leaf_task_id`（持久身份）、`operation_id`（leaf 生成、唯一）、`attempt`（真实执行序号）、`projection_version`（单调、签发点）；写入后 Root/入口不可改写 |
| 负控 | N-12-01 缺 `operation_id` → 拒绝（409），不猜值<br>N-12-02 服务端重算 `operation_id` → 与 leaf 原值不一致即判红<br>N-12-03 缺 `attempt` 或跨 operation 借用 → 拒绝<br>N-12-04 版本回退/视图过期 → 拒绝<br>N-12-05 跨 session 读取 → 403/未找到<br>N-12-06 用终态结算行补号 → 判红 |
| 停止点 | 接口未稳定、版本语义未定，或需外包直读内部表时停；不得由 Root 补号 |

## 2. C-13 单决定竞争与合法重放

| 项 | 内容 |
| --- | --- |
| 目标 | 同 `(session, operation, attempt)` 仅接受一次相容决定；合法重放先命中先返回；竞争后到不二次进工具体 |
| 接口形态 | 入口写路径 + 幂等记录：首次决定落唯一约束行；重复同决定返回原受理/回执（`receipt_id`、`state`、`replayed=true`）；不同决定返回 `409` |
| 持久化身份 | `decision_key=(session_id, operation_id, attempt)` **唯一约束**；`decision`、`status`、`receipt_id`、`decided_at`、`projection_version_at_decide`、`request_id`（首个成功准入） |
| 负控 | N-13-01 同决定重放 → 200 `replayed=true`，唯一行 1、工具体调用 1 次<br>N-13-02 投影版本变化后重放 → 仍 200，不得 409<br>N-13-03 先 `CONFIRM` 后 `CANCEL` → 后到 409，结算 1 条<br>N-13-04 先 `CANCEL` 后 `CONFIRM` → 后到 409，结算 **0 条**<br>N-13-05 并发双发 → 唯一行 1、恰一胜出<br>N-13-06 工具体被调用 2 次 → 判红<br>N-13-07 顺序颠倒（先查版本/先幂等后鉴权）→ 判红 |
| 停止点 | 唯一约束、事务边界、并发模型未定前停；不得用内存锁/日志去重冒充跨进程幂等 |

## 3. R/S Root 裁定出口（必须新增）

| 项 | 内容 |
| --- | --- |
| 目标 | R/S 侧提供**只读裁定出口**供 Root 消费原裁定；Root 只记录与消费，**不新增结算** |
| 接口形态 | 按 `(session_id, operation_id, attempt)` 只读返回原裁定与回执（`decision`、`receipt_id`、`state`）；不提供写入口 |
| 持久化身份 | `decision_key`、`receipt_id`、`root_ref`（消费引用）、`decided_at`；Root 侧不复制结算权威 |
| 负控 | N-Root-01 Root 新增结算行 → 判红<br>N-Root-02 要求「每个模型 attempt 一个 Root settlement」→ 视为撤回口径，判红<br>N-Root-03 把缺结算当 Root 失败 → 判红<br>N-Root-04 以 `ctrl-signal` 作完成/失败判据 → 判红（仅辅助观察） |
| 停止点 | 需新增结算、改写原裁定或产生第二权威写者时停 |

## 4. 边界重申

- **不接管外包 UI/gateway 功能**：确认卡渲染与 INTERRUPT 文本解析、`shown`/`clicked` 观测写入、gateway 纯转发（不签名/不验签/不改 token）、绑定 token 签发与平台 verifier 均留在外包/平台侧。
- 主线只交付 C-12/C-13 的执行侧接口与 R/S 只读裁定出口；不代做外包 UI、不代填观测数据、不把观测事件当业务回执。
- **C-11 移交清单（仅当外包三项结论超出其边界）**：鉴权落点若必须在主线独占接收边界、凭据需新增主线信任域、归属数据源只存在于主线侧，按本文件同格式补一页移交，不由外包自行改主线代码。

## 5. 需要主线回复

接口路径与字段、持久化表与唯一约束、负控的可执行步骤或脚本入口、停止点确认，以及**是否排期**（未排期也请显式回复）。回复前 C-12/C-13 记为未交付，A 系列继续 BLOCKED。
