# P06 原生 driver 资源合同：测试方案与用例（1103）

对应设计：`docs/specs/observability/Jiuwen-Java高码-P06原生driver资源合同-开发设计-1103.md`。

本文件只覆盖 P06-DRV-RES-1103。不新增正式 94 分母，不重跑已接收的 Span 对账 Python，不读取历史 25 条或 18 条五轮原件。

## 1. 范围与非范围

测的是 `test/observability/p06_run_resource.ps1` 的目录创建、端口拒绝、进程登记和清理。夹具只启动本测试自己持有的 `pwsh` 睡眠进程和回环监听，用来制造占用、失败和出生时间不符。夹具最后仍用同一合同回收自己登记过的进程。

不测四层 Span 是否一致，不测 HTTP 状态，不启动 `restart-jiuwen-manual-stack.ps1`。

## 2. 执行方式

```powershell
pwsh -NoProfile -File test/observability/p06_run_resource_test.ps1
```

工作目录是 W 根 `D:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102`。每次运行在 `D:/GitHub/closures/r37-closure70-1103-cache/p06-res-1103/` 下新建一个时间戳目录。目录已存在则测试本身失败，不删除旧目录。

判定：

- 库函数返回的 `Verdict` 为 `RED` 或 `PASS`，原因字符串与下表一致。
- 测试进程退出码 0 表示八个用例的断言都成立。退出码非 0 表示合同没有按判据失败或正控失败。
- 负控用例的“通过”是指合同真实返回 RED，并且文件字节或外来进程状态符合下表。合同若返回 PASS，该用例失败。

## 3. 用例

| ID | 操作 | 可失败判据 |
| --- | --- | --- |
| P06-RES-01 | 先写入 `keep.txt`，再对同一路径调用初始化 | `path-exists`；`keep.txt` 的 SHA256 不变；目录中不出现 marker 或 `ownership.json` |
| P06-RES-02 | 子进程监听回环端口后，把该端口和尚未存在的 run 路径交给初始化 | `port-occupied`；占用 PID 仍存活；run 路径不存在。测试若看不到监听，本用例失败，不能记通过 |
| P06-RES-03 | 第一个启动器拉起睡眠进程，第二个启动器抛错 | `startup-failed`；已登记睡眠进程被合同停止；marker 仍在；不写 `ownership.json`；同场外来监听仍存活 |
| P06-RES-04 | 两个已登记睡眠进程，停止动作第一次调用就抛错 | `cleanup-first-error`；两个进程都仍存活；marker 的 SHA256 不变 |
| P06-RES-05 | 登记表里的启动时间被换成假值 | `identity-mismatch`；真实进程仍存活 |
| P06-RES-06 | 空闲端口、新目录、一个睡眠进程，然后按登记清理 | `ok`；该进程已退出；marker 与 `ownership.json` 仍在；外来监听仍存活 |
| P06-RES-07 | 读取库源码 | `Stop-Process` 恰好一处；源码不含 `Remove-Item`、`taskkill`、`Clear-Content`；监听结果与 `Stop-Process` 不出现在同一段近邻文本 |
| P06-RES-08 | `pwsh -File` 直接执行库 | 退出码 2；输出说明它是库。不作为启动栈的入口 |

## 4. 证据

测试把控制台原文写到当次时间戳目录的 `console.txt`，并把每条用例的判据写到 `direct-result.json`。报告只引用该次目录、退出码和墙钟。不把旧目录里的文件算进本次结果。

## 5. 回归与原生

直接回归就是本节命令。P06 Python 对账、后台 Java、S、U 和手工栈都不在本用例的必跑集合里，因为它们的源和依赖没有被本改动修改。

原生四层采集、冻结启动和正式案保持 NOT_RUN。跳过条件：本基线没有 tap 源码和 collector 配置，且本单元禁止在资源合同通过之前启栈。合同通过后仍要另做运行前冻结，不能用本次工具绿代替原生。
