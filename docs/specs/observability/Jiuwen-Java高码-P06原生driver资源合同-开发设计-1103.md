# P06 原生 driver 资源合同（1103 专项修订稿）

状态：外包 70 第一施工单元的开发设计。本文是专项修订稿，不修改 `00` 索引、`79`、总用例或正式账本。那些文件由主线单写。

本单元只建立可失败的 run 资源合同。不复制、不运行旧分支上的 `run-p06-five-rounds.ps1` 与 `start-p06-span-layers.ps1`，不启动平台、agent、gateway、collector 或 UI。

## 1. 独立单元

| 项 | 内容 |
| --- | --- |
| 问题 ID | P06-DRV-RES-1103 |
| 责任层 | 框架适配侧的采集驱动资源合同（工具层）。不改业务协议，不改模型或执行许可 |
| 当前源 | W `codex/jiuwen-closure70-1103` = `0d3b5f9b1794386fe7473334a070e62187bd7d41`。S `0ce0e55ede8a63d61cc81be29a22b00f2145f107`。U `a62187c61de41743b73fe9dd460559f0af61ddb9`。R 与 Core 本单元不检出、不修改 |
| 可失败判据 | 路径已存在、端口已有监听、启动失败、清理首错、PID 出生时间不符，五类都必须得到 RED。RED 时不删除已有字节，不停止非本轮登记的进程 |
| 直接回归 | `test/observability/p06_run_resource_test.ps1`。不重跑已接收的 P06 Python 对账，那些源文件本单元不改 |
| 原生准出 | NOT_RUN。四层 Span 原件、冻结目录启动和正式案都不在本单元 |
| 停止点 | 直接工具合同有真实退出码后，只列出原生窗口缺口。不启栈，不把历史五轮拼成候选 |

允许修改的文件：

- `docs/specs/observability/Jiuwen-Java高码-P06原生driver资源合同-开发设计-1103.md`
- `docs/tests/observability/Jiuwen-Java高码-P06原生driver资源合同-测试方案与用例-1103.md`
- `docs/tests/observability/Jiuwen-Java高码-P06原生driver资源合同-直接工具报告-1103.md`
- `docs/plans/Jiuwen-Java高码-外包70-P06资源合同进度-1103.md`
- `test/observability/p06_run_resource.ps1`
- `test/observability/p06_run_resource_test.ps1`

可写输出只在 `D:/GitHub/closures/r37-closure70-1103-cache`。默认 M2、主线私仓、旧 `r37-observation-1102-cache` 和共享 `node_modules` 不写。

## 2. 已核对的源事实

2026-11-03 在 W 工作树执行 `git cat-file -e 0d3b5f9b1794386fe7473334a070e62187bd7d41:<path>`：

| 路径 | 退出码 |
| --- | --- |
| `test/observability/p06_span_layers_collect.py` | 0，对象存在 |
| `test/observability/OtlpTraceTap.java` | 128，不在本基线 |
| `test/observability/fixtures/native-span-layers-collector.yaml` | 128，不在本基线 |
| `test/observability/start-p06-span-layers.ps1` | 128，不在本基线 |
| `test/observability/run-p06-five-rounds.ps1` | 128，不在本基线 |

旧分支 `codex/jiuwen-observation-closure-1102` 仍指向 `f393fc46b7a6190b204c0c3d0b89391b4e0760c1`，没有被 reset。被拒启动器只留在该分支历史中。审查结论是：它们按端口停止进程，并删除已有 ledger。本设计不把那两份脚本拷进新基线。

同一仓库里的 `scripts/observability/restart-jiuwen-manual-stack.ps1` 已有另一套约定：端口占用则退出且不结束占用者；停止前用 PID、可执行路径和启动时间核对。本单元不调用该脚本，也不把它的默认端口当成当前空闲事实。P06 新合同单独落地，供以后的采集启动器调用。

## 3. 行为合同

入口是库 `test/observability/p06_run_resource.ps1`。直接执行该文件只说明它是库并返回退出码 2，不启动任何进程。

检查顺序固定为：

1. 只读查询声明的监听端口。`Get-NetTCPConnection` 在没有匹配监听时会以“No matching MSFT_NetTCPConnection”报错，这表示零监听，可以继续。其它查询错误视同不能证明空闲，结果为 RED，原因 `port-check-failed`。已有监听则 RED，原因 `port-occupied`，带上占用 PID。到这里为止不创建目录、不写文件、不停止任何进程。
2. 解析后的 run 路径必须严格位于调用方给出的允许根目录之内，且路径上不能通过 reparse point 逃出该根。run 路径已存在则 RED，原因 `path-exists`。不打开、不改写、不删除其中的文件。
3. 只有前两步通过才创建这一层目录。创建使用不覆盖的 `New-Item`，不带强制覆盖。父目录必须已经存在，避免连带造出未声明的父层。创建成功后才可以写本轮新文件。
4. 启动只接受本次 `Start-Process -PassThru` 返回的进程对象。登记内容是 PID、可执行路径、UTC 启动时间，以及内存中的该进程对象。启动抛错、进程在拿到身份前退出、或身份不完整，结果为 RED，原因 `startup-failed`。已经登记成功的进程按下一节清理。身份不完整时只对仍持有的那个进程对象做停止尝试，不按端口寻找替身。
5. 所有权文件 `ownership.json` 使用 `FileMode.CreateNew`。文件已存在则失败，不截断旧内容。清理不删除该文件，也不删除 `evidence-marker.txt`。

## 4. 停止所有权

清理函数只接受本轮登记表。

- 先逐条核对，再停止第一条。任一条 PID、路径或启动时间与登记不符，整表一条都不停，结果 RED，原因 `identity-mismatch`。
- 持有的进程对象若已退出，视为该条已经结束，不按同一 PID 再去停一个新进程。
- 核对通过后按登记顺序停止。第一处停止错误立即返回 RED，原因 `cleanup-first-error`，不再停表中后续进程。
- 停止动作只有一处，并且只接受已经核对过的进程对象及其 PID。函数不提供按端口、按进程名或按命令行模糊匹配的停止入口。
- 库内不出现删除文件的命令。旧证据目录保持原字节。

持久化记录不含进程对象。跨进程再次清理时，凭 PID、路径和启动时间三者同时一致才可以停止，这与手工栈的身份核对同型。端口占用者即使 PID 碰巧相同，出生时间或路径不一致也不停。

## 5. 负控与正控

用例正文在测试方案。实现必须让下列原因真实出现，而不是由测试桩提前返回 RED：

| 用例 | 期望原因 | 同时成立的事实 |
| --- | --- | --- |
| P06-RES-01 | `path-exists` | 预先写入的文件哈希不变，不产生 marker 或 ownership 文件 |
| P06-RES-02 | `port-occupied` | 监听子进程仍在，目标 run 路径未被创建 |
| P06-RES-03 | `startup-failed` | 已登记的本轮进程被清掉，marker 保留，外来监听仍在，不写 ownership |
| P06-RES-04 | `cleanup-first-error` | 注入的第一处停止失败后，两条本轮进程都还在，marker 哈希不变 |
| P06-RES-05 | `identity-mismatch` | 故意写错启动时间时进程仍在 |
| P06-RES-06 | `ok` | 新目录、空闲端口、本轮进程被停止，marker 与 ownership 仍在，外来监听仍在 |
| P06-RES-07 | 源码约束 | 库文本只有一处 `Stop-Process`，且没有删除命令或 `taskkill` |
| P06-RES-08 | 退出码 2 | 直接执行库文件不拉起 java、collector 或 agent |

P06-RES-02 的前置条件是：测试自己先观察到监听 PID。观察不到则该用例失败，不得把“没查到监听”记成端口空闲通过。

## 6. 原生窗口（本单元不进入）

下面是源码里能点名的组成，不是本机当前占用快照。数值未在本单元重核，因此不能据此启栈。

| 组成 | 状态 | 说明 |
| --- | --- | --- |
| 观测后端、观测界面、手工栈附带的模型、事件代理、Swarm | NOT_RUN | `restart-jiuwen-manual-stack.ps1` 有默认参数和场景枚举。本单元没有执行 start、stop 或 status |
| 平台 H2 | NOT_RUN | 该脚本把库放在 `observability/backend/data/observability`，并写明与标准栈共用。本单元未打开该库 |
| 银行 agent 与 gateway | NOT_RUN | 本基线没有已接收的 P06 启动器，不能沿旧脚本里的端口 |
| SDK export tap、collector、ingest tap | NOT_RUN | `OtlpTraceTap.java` 与 collector 配置在 `0d3b5f9` 不存在 |
| 运行前冻结 | NOT_RUN | 没有本轮 release 目录、清单或加载证明。旧的事后库存不能补成冻结 |
| 历史五轮 25 条与 18 条 | 不使用 | 两份原件保持分开，本工具合同不读取、不合并 |

配置与 profile：未选择手工栈的 `normal`、`failure`、`cancel` 或 `sample0`。端口、PID、数据目录和实际加载的制品都记为未重核。

## 7. 问题处理及跟踪记录

1. 用户本轮指定的可写区是 `D:/GitHub/closures/r37-closure70-1103-cache`。1103 计划正文写的是 `D:/GitHub/closures/r37-observation-1102-cache/closure70-1103`。本包按用户本轮路径写入，不升级、不覆盖旧缓存。
2. 切换前 W 有两份未提交进度/移交文档。已按字节复制到可写区并核对 SHA256，diff 的 SHA256 为 `0A7FBBB89564A4AAB3A19F93F7FBE94B6C6458D3CD1CEF7034DE7F5B2EA0EA7E`。归属仍是原外包工作树的未提交内容，本单元没有代为提交。核对副本后，这两份文件恢复为旧分支已提交内容，再创建新分支，避免把未提交差分带入 `0d3b5f9`。没有 stash、reset 或删除旧分支。
3. 切换前按命令行和可执行路径查看 java、node、otelcol、python、pwsh。未发现 spring-boot、otelcol、vite 或上述被拒启动器。没有读取每个进程的当前目录，因此不宣称零运行引用。看到的非运行时进程没有被停止。
4. S 的 `0ce0e55` 同时被另一个工作树的分支 `codex/r37-sp-restricted-recovery` 检出。U 的 `a62187c` 同时是 UI 主工作树 `dev-obs` 的提交。本次只在外包目录上新建分支名，没有移动那些已有分支。
5. 主线集成工作树 HEAD 已是 `8000b24431e2455d3a4d8e348eb5ac0b50e3c857`，且有其自己的未提交文件。本单元没有读取之外的操作，没有合并该 HEAD。
6. 直接工具跑了三次，前两次不签收。第一次 `direct-20261103-235131` 退出码 1：空闲端口被 `Get-NetTCPConnection` 的“没有匹配对象”错误当成 `port-check-failed`。合同已改为只有该空结果算零监听，其它查询错误仍拒绝启动。第二次 `direct-20261103-235236` 八个用例都已按判据返回，但结果序列化抛错，脚本退出码 1，不作为通过。第三次 `direct-20261103-235317` 退出码 0，用例计时 7.259 秒。详情见测试报告。
7. 收官后没有残留 `Start-Sleep -Seconds 180` 夹具进程。一次复查命中的是复查命令自己的命令行，不是夹具。
