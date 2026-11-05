# P05 SSE 诊断窗启动/回收脚本 规格（修订版 1106）

状态：按用户六处修订重写；本轮**无 gateway 链路**，按缺源诊断执行，整体允许 `UNDECIDED`。

## 0. 修订点与落实位置

| # | 修订 | 落实 |
|---|---|---|
| 1 | 协议不兼容，UI 直连 18411，gateway 记 NOT_RUN | §2、脚本 `Start-Ui` 与 `layerAccounting` |
| 2 | 私有 Redis 先起且 backend 显式绑定 16389 | §3、`Start-Redis` → `Start-Backend`、`redis-config.json` |
| 3 | 构建隔离（私仓 + 真实支持的输出方式 + 摘要） | §4、`Invoke-Build`、`deps-summary.json` |
| 4 | 就绪与回收按 PID+创建时间核身份；Chrome 读驱动记录 | §5、`Test-PidIdentity`、`Invoke-Recycle` |
| 5 | 桩轮正负控共用同一用例集 | §6、`FIXED_SCENARIOS` |
| 6 | 缺源口径、修改文件摘要、T5 窗口脚本自身负控 | §7、§8、§9 |

## 1. 端口清单（冻结）

`18477 18410 18411 19080 19081 16389 19318 19320 19309 9333`；`6379` 只观察、不参与占用阻断、不停止。
`18410` 本轮不启动，但仍纳入 preflight 与回收后核查（确保无人占用、脚本不误碰）。
任一被占：打印 PID + 进程名 + 启动时刻，退出码 2，不创建 run 目录、不启动组件。

## 2. 协议核实（决定绕开 gateway）

已从源码核实：

| 侧 | 事实 | 证据 |
|---|---|---|
| UI 请求 | `API_BASE` 默认 `/api/bank/chat`，由 `VITE_API_PATH` 覆盖；URL 追加 `?sessionId=`；body 为 `{message,userId,turnId?}` | UI 工作树 `src/config.ts:3`、`src/lib/api.ts:51,78-82` |
| controller | `POST /api/jiuwen/workflow-bank/chat`，读 body 字段 `message`，读 query `sessionId` | `WorkflowBankChatController.java:147,156` |
| chat-gateway | 只接受 `/api/bank/chat`，并把 body 改写成 `{agent_id, conversation_id, messages[]}`，上游是 `/query` 协议 | `adapter/chat-gateway/gateway.py:512,177-179` |

结论：本轮 **UI 的 vite 代理目标写死 `127.0.0.1:18411`**，路径 `/api/jiuwen/workflow-bank/chat`，
请求体字段 `message/userId/turnId` 直通 controller；gateway 不启动。
`gateway_write` 层记 **`NOT_RUN / chain-excluded`**（不是 `MISSING_SOURCE`，也不是本地采集缺口）。
未覆盖项：以后要走 gateway 必须先做路径/请求体透明转发适配并回归，不能只改 URL。

## 3. 启动顺序与 Redis 绑定

顺序：**Redis(16389) → backend(19080/19081) → collector(19318/19320) → [桩 19309（仅桩轮）] →
workflow-bank(18411) → UI(18477)**。

backend 显式注入：`OBS_REDIS_HOST=127.0.0.1`、`OBS_REDIS_PORT=16389`、`OBS_REDIS_DATABASE=0`，
并在 backend 就绪后用私有 Redis `CLIENT LIST` 记录已连接客户端数；`redis-config.json` 保存
`host/port/db/dir/dbfilename/config_file` 摘要与启动时刻。`6379` 只记录监听者快照。

## 4. 构建隔离

- 私仓：从闭包 `D:\GitHub\closures\j141-1105\repository` **复制**到 run 内 `m2-repo/`
  （`robocopy /MIR`），之后一律 `-Dmaven.repo.local=<run>/m2-repo -o`，不写共享仓。
  闭包选择依据：`b74d4254d` 闭包缺 `agent-core-java:0.1.17-obs-bank-consumer-1` 与
  `bank-acceptance-demo-common:0.1.2`（首跑 maven 解析失败），`j141-1105` 两者齐备；复制前先核这两条坐标。
- backend：POM 真实支持的 `-Dobservability.build.dir=<run>/build/backend`（`pom.xml:25-26,110-111`），
  `mvn package -DskipTests` 产 jar 后 `java -jar` 启动。
- workflow-bank：POM 无构建目录属性，故把模块源码复制到 `<run>/build/workflow-bank-src/`（排除 `target`），
  在该副本内 `mvn package`，`java -jar` 启动；不写共享 `maven-targets`。
- 记录 `deps-summary.json`：closure 源路径、复制文件数/字节、mvn/java 版本、两个 jar 的 sha256 与大小。
- 第二轮（桩轮）复用第一轮已建私仓与已核实 jar（仍为私有，不指向共享仓）；复用关系写入 meta。

## 5. 就绪与回收身份

- 每层就绪 = HTTP 探针成功 **且** 该端口 `Listen` 的 PID 属于本层根 PID 的后代链（`Get-CimInstance` 树）。
- 进程身份 = `PID + CreationDate` 双因子；回收前重新核对，任一不符记 `IDENTITY_MISMATCH` 并**不杀**。
- Chrome：优先读驱动 `driver-summary.json` 的 `chromePid` 与 `profile`；失败时读
  `driver-failure.json` 的 `ownership.spawnedChromePid` 与 `cleanup.profile.dir`。
  核 PID+CreationDate 后按树回收，profile 目录只删记录中的那个；不按“命令行含 run”盲扫。
- 回收顺序：UI → workflow-bank（含桩 19309）→ collector → backend → Redis；停后逐口核无监听、逐 PID 核不存在，
  写 `recycle-receipt.json`。

## 6. 固定用例（两轮完全相同）

| 场景 | 文本 | 角色 |
|---|---|---|
| `balance` | `查一下余额` | **负控**（桩已知拒绝，必 422） |
| `balance-supported` | `查询余额` | **正控**（真实与桩共同支持） |
| `hidden` | `查一下余额` | 隐藏页同文本负控 |

两轮不得在失败后换文本；正控固定于规格与本脚本常量，不因结果调整。

## 7. 层口径（缺源诊断）

直接可取得最多 **三层**：`root_decision`、`ui_arrival`、`ui_render`。
- `attempt_id` / `model_stream_end`：适配器无真实来源 → `MISSING_SOURCE`（外部/上游缺源）。
- `gateway_write`：本轮链上不存在 → `NOT_RUN / chain-excluded`；不并入 `MISSING_SOURCE`，
  也不与「attempts 为空导致本地未导出」混为一谈。
- 不预称四层齐备；整体 `UNDECIDED` 为预期，不为判决调判据。

## 8. 产物

`tmp/test/p05-sse-<时间戳>/`：`db/ redis/ workflow-bank-data/ p05-evidence/ logs/ artifacts/<executionId>/`
以及 `preflight.json`、`redis-config.json`、`deps-summary.json`、`run-meta.json`、`recycle-receipt.json`。
桩轮目录 `<时间戳>-stub`。
`run-meta.json` 记源码 SHA、**实际修改文件清单**（`git status --porcelain` 全量条目并分类）、
组件 PID/端口/创建时刻/就绪判据/监听 PID、驱动产物、模型选择与切换（失败步骤与原因）、
`platformQuery=NOT_RUN/skipped`、整体 `UNDECIDED`。

## 9. 自检与负控（窗口脚本自身）

| 负控 | 方式 | 期望 |
|---|---|---|
| 预占端口 | 临时监听 19400，用同一函数核占用 | 报 PID+进程名，判 BLOCKED |
| 同 run 重入 | 预写 `.window.lock` 后再次进入 | 退出码 2，打印持有者，不启动组件 |
| 回收身份不符 | 起临时进程，故意记错 CreationDate | 记 `IDENTITY_MISMATCH`，不杀 |
| 启动中途失败 | `-FaultInjection step-fail`（Redis/backend/collector 就绪后抛错） | finally 完整回收，三口无残留 |
| 超时 | `-FaultInjection timeout` / 极小就绪超时 | 走同一回收，退出码 1 |
| 异常/中断 | `-FaultInjection exception|interrupt-sim` | 走同一回收，退出码 1 |
| 真实 Ctrl-C | 未演练（硬杀不走 finally） | 记 `NOT_RUN`，不声称已覆盖 |

驱动既有负控不得替代上述窗口脚本自检。

## 10. 验收与交付

窗口整体按缺源诊断执行；报告结论先行，列命令/退出码、run 目录、逐层 FOUND/MISSING 与类别、
回收核查、截图与 JSON 路径；平台查询侧未配认证记 `NOT_RUN/skipped`，不据此宣称 sessions/Fact/页面通过。
窗口结束后提交：本脚本、本规格与 tasks、以及历史三路径
（`p05-sse-window-driver.mjs`、`EVIDENCE-INDEX.md`、`run3-driver.mjs`）；历史 run3 采集快照保留。
