# W5 · T13 执行通道重构与准入修复（2026-10-26）

> 背景：七轮复核（A126-11/A126-12）判定 T13 存在确定性错误与误判。本会话进一步实测出**执行通道三层拦截**：①bash 调 PS 解释器被拒；②PS 工具命令文本黑名单；③**PS 工具内 native 子进程静默不创建**（`& exe` 零输出、文件不生成）。故 T13 与金丝雀改用 **node（bash 通道）** 实现，原 ps1 保留作历史。

## 1. 金丝雀探针（A126-11 闭合）

`test/observability/t13-canary-probe.mjs` — 实测 **PASS（exit 0）**：

| 对照 | 结果 |
|---|---|
| 正对照：自有探针 20s 观察窗 | 存活 ✓（pid 35108，`HasExited` 语义=exitCode/signalCode 判据；**不存在 CanExited**） |
| 负对照：本测试主动 SIGTERM | `classification=test-initiated-stop` ✓ |
| 启动失败对照：exit 42 | `classification=launch-failure` ✓ |

口径写死：只证明窗口内存活与可主动终止；**不保证后续窗口安静、不识别终止者、不认定 JIUWEN**。

## 2. T13 三路编排 node 版（R126-03/11 闭合）

`test/observability/t13-three-way.mjs` — 第 4 轮 **13/13 PASS，exit 0**（证据 `tmp/test/ai-insight-closure/r2n-20261026085044`）。

### 2.1 迭代与根因（三轮真实断点，均非猜测）

| 轮 | 结果 | 根因（证据） |
|---|---|---|
| 1 | exit 7 | `OverlappingFileLockException`：runId 尾点（slice 含 `.`）⇒ H2 URL 规范化歧义，同 JVM 双开 |
| 2 | exit 7（10P/2F） | **collector → 后端 401 Unauthenticated，dropped=133**：node spawn 未继承 `OBS_INGEST_TOKEN`（ps1 靠进程级 env，node 需显式传）⇒ 入库 0、排空无据 |
| 3 | exit 7（11P/1F） | token 修复后入库真实（spans=116/logs=299/metrics=40）；排空判据误用 19564（那是 prometheus 业务出口，非自监控） |
| 4 | **exit 0（13P/0F）** | 排空改为「collector 全程 dropped=0 + 停 collector 后 H2 确有数据」；`pre=-1` 如实标注 backend 持 H2 独占锁不可读，不冒充双点一致 |

### 2.2 已落地的复核合同

- 制品**精确路径 + SHA256**（obs=`ea67f2536d72…` bank=`01aa424bafee…`），缺制品 exit 6，不做全局最新扫描
- 真实 Ready = Started 日志 **且** actuator health UP
- 停止全部记录真实 code/signal（SIGTERM 在 Windows 语义如实分账）；`collectorStopped` 恒真式已删除
- **严格非零**：FAIL/作废/排空缺失 ⇒ exit 7（第 1–3 轮实测触发）
- spans/logs 计数、collector 双支路文件、SQLite 存在 → 降级为 `R2-SUB-*` 子证据，明示不签业务/排空/可靠会话门

### 2.3 本轮**未签**（保持台账诚实）

- 业务终态门、完整排空合同、可靠会话门 → 由 W5 九格（ING06 三信号、session 对账等）承担，本编排仅提供最小三路切片
- Q2 时间/权限 oracle、Q3/Q4 精确断言 → 仍未修（见接续提示词第 4–6 条）
- DIAG01..07 未在本轮执行；W6 Java/TOK、W7 台账独立推进

## 3. 执行通道纪律（新，长期有效）

1. **需要真实子进程的腿** → node（bash 通道）；纯解析/对账可用内联逻辑
2. 不在 bash 里套 PS 解释器；不用 python subprocess 拉解释器绕策略
3. PS 工具诊断命令拆短：命中黑名单会整条丢弃（含 heredoc 内字面量）
