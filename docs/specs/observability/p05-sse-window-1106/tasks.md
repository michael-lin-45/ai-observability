# P05 SSE 窗口脚本 任务清单（修订版 1106）

## T1 脚本骨架

- [x] `scripts/observability/run-p05-sse-window.ps1`：参数、冻结端口、固定用例、run 布局、锁（`.window.lock` wx）。
- [x] `-DryRun`：只打印计划与端口快照，不建目录、不起进程。
- [x] `-PreflightOnly`：核十口 + 观察 6379，写 `preflight.json`。
- [x] `-SelfTest`：预占端口 / 同 run 重入 / 回收身份不符 三项纯本地负控。

## T2 构建隔离

- [x] 私仓 `robocopy /MIR` 闭包 → `<run>/m2-repo`，记录文件数/字节。
- [x] backend `-Dobservability.build.dir` 产 jar；workflow-bank 复制模块到 `<run>/build` 产 jar。
- [x] `deps-summary.json` 记录 closure 源、jar sha256、mvn/java 版本。
      （本窗口桩轮复用 `p05-sse-fault-c` 已建私仓与 jar，复用关系写入 run-meta.build.reusedFrom。）

## T3 启动

- [x] Redis(16389) → backend(19080/19081) → collector → [桩 19309] → workflow-bank(18411) → UI(18477)。
- [x] backend 显式 `OBS_REDIS_HOST/PORT/DATABASE=16389`；`redis-config.json` 落盘，`CLIENT LIST` 记连接数。
- [x] 每层就绪 = HTTP 探针 + 监听 PID 属本层后代链；记录 PID+CreationDate。
- [x] UI 代理写死 18411，`VITE_API_PATH=/api/jiuwen/workflow-bank/chat`；gateway 不启动。

## T4 驱动与两轮

- [x] 固定用例 `balance=查一下余额`、`balance-supported=查询余额`，hidden 用 `查一下余额`；两轮相同。
- [x] 真实轮失败（就绪失败/驱动非零）→ 保留 run，另建 `<stamp>-stub` 跑桩轮。
- [x] run-meta 记 `gateway_write=NOT_RUN/chain-excluded`、`platformQuery=NOT_RUN`、overall=UNDECIDED。
- [x] 桩轮正控：`deterministic_model.py` 白名单扩到服务端实际声明的
      `run_balance_workflow`（保留 `intent_match/query_balance`），并加只记状态/错误/工具名/输入类别的审计文件。
      window `p05-sse-window-d` 中 `balance-supported` 出现 `12800.5 CNY` 成功节点，原始 422 已落盘。

## T5 回收

- [x] UI → workflow-bank(+桩) → collector → backend → Redis；PID+CreationDate 复核。
- [x] Chrome 用驱动记录的 `chromePid/profile` 回收；不盲扫。
- [x] `recycle-receipt.json`：逐口无监听、逐 PID 不存在、身份不符项、时刻。
- [x] `finally` 覆盖异常/超时/中断模拟；真实 Ctrl-C 记 NOT_RUN。

## T6 自检与负控（实际执行）

- [x] `-DryRun`（exit 0，无副作用）；`-PreflightOnly`（全 FREE，exit 0）。
- [x] `-SelfTest`（lock-reentry / identity-mismatch / identity-match / port-occupied 四项 PASS，exit 0）。
- [x] `-FaultInjection step-fail`、`timeout`、`exception`、`interrupt-sim`：均 exit 1、完整回收、无残留口。
- [x] 预占 18477 后 `-PreflightOnly`：exit 2，打印 `PID=25832 进程=pwsh.exe`，未启动组件。

## T7 开窗一轮

- [x] 重核清单 → 真实轮 → 必要时桩轮 → 报告（结论先行，逐层 FOUND/MISSING，回收核查，截图/JSON 路径）。
- [x] 未执行项写 NOT_RUN；不改判据、不改文本。
- [x] 驱动逐场景 `gateway_write` 已改为 `NOT_RUN/chain-excluded`（`--gateway-mode` 默认 chain-excluded），
      与 run-meta 同值；run-meta 未回头迁就驱动。

## T8 提交

- [x] add 精确路径：本脚本、本规格、本 tasks，以及历史三路径。
- [x] 不夹带工作树他人改动。
