# P06 运行前冻结核对（1103）

状态：专项记录。不修改 `00`、`79`、总用例或正式账本。本单元不启动进程。

## 1. 独立单元

| 项 | 内容 |
| --- | --- |
| 问题 ID | P06-WIN-FREEZE-1103 |
| 责任层 | 采集窗口的制品与运行归属。不改业务协议，不授予执行许可 |
| 当前源 | W `0372856a2d111e412b0071f66337b9261e2b16b4` |
| 可失败判据 | 共用状态文件里的进程身份与当前进程不一致，或端口已被非本轮进程占用，或磁盘 jar 没有绑定本提交的构建日志，则不得称为运行前冻结，也不得启动 |
| 直接回归 | 只读核对命令，见测试报告。没有启动器复跑 |
| 原生准出 | NOT_RUN |
| 停止点 | 核对结果写入报告后停止。不杀现有监听，不打开、不复制活的 H2 |

## 2. 完整运行集合

一次 P06 四层采集要在启动前同时冻结并绑定：观测后端、独立 H2、collector、export tap、ingest tap、发出 SDK span 的银行 agent、gateway。原 UI 不属于这一跳的最小采集，但完整模块收官时仍要单独列入。只复制 tap 的 protobuf jar 不算这个集合。

载体脚本 `scripts/observability/run-jiuwen-java-carrier-bank.ps1` 在没有 `-OwnedPlatformRunRoot` 时要求 `tmp/test/jiuwen-task6/manual-current.json` 已是 READY。自有平台根目录还必须落在该仓库的 `tmp/test/jiuwen-task6` 之下。本单元两种启动方式都不执行。

## 3. 2026-11-04 只读核对

共用状态文件的 `phase` 是 READY，`scenario` 是 normal，`systemKey` 是 native-jiuwen，记录了 7 个进程。对照当前进程：obs-backend、obs-ui、collector、event-proxy、swarm-backend、swarm-ui 的记录 PID 已经不存在；local-model 的 PID 仍在，但启动时间和可执行路径都与记录不同。因此这份 READY 不能当作本轮正在运行的栈。

同一时刻的监听，只记录端口和 PID，不记录命令行：

| 端口 | 监听 PID |
| --- | --- |
| 8080 | 21756 |
| 5173 | 20664 |
| 9090 | 20692 |
| 9091 | 20712 |
| 8765 | 8932 |
| 4317 | 20240 |
| 4318 | 20240 |
| 9092、18200、18201、19318、19319、19321 | 无监听 |

9090 上的 20692 不是状态文件里的 obs-backend 43956。这些监听都不是本单元启动的，不停止。

磁盘上还有 balance 与 intent 的 `target` jar，以及 `observability/otelcol-contrib.exe`。三者都不在本提交的 git 跟踪清单里，也没有指向 `0372856` 的构建日志。SHA256 见报告。它们保持原位，不复制进冻结目录，不拿来启动。

`observability/backend/data/observability.mv.db` 存在，约 11558912 字节。这是活库，本单元不打开、不复制。

## 4. 实际复制的工具输入

只复制了 tap 编译所需的两个 jar，并在新目录编译了当前提交里的 `OtlpTraceTap.java`。目录 `D:/GitHub/closures/r37-closure70-1103-cache/tool-inputs-0372856` 事先不存在，创建时拒绝覆盖。清单 `manifest.json` 的 `status` 是 INCOMPLETE，`notARunFreeze` 为 true。

这不是运行前冻结，也不能据此启栈。
