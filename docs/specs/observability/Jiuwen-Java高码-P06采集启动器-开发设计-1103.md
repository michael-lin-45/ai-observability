# P06 采集启动器（1103 专项修订稿）

状态：外包 70 的第二施工单元。本文不修改 `00`、`79`、总用例或正式账本。

本单元交付记录工具和只走资源合同的启动器。不启动观测后端、agent、gateway、collector 进程或 UI，也不做运行前冻结，因此四层原生窗口仍是 NOT_RUN。

## 1. 独立单元

| 项 | 内容 |
| --- | --- |
| 问题 ID | P06-DRV-LAUNCH-1103 |
| 责任层 | 采集驱动工具层。不改业务协议，不授予执行许可 |
| 当前源 | W `7de7ca0c8b9467e6d6834e22286900bc5374e3a5` 之上。资源合同库保持 `P06-DRV-RES-1103` 的通过版本 |
| 可失败判据 | 缺文件、空 token、配置不像固定端口、端口相撞、端口已占用、目录已存在、真实启动失败，都必须 RED。RED 时不删除已有字节，不停止非本轮进程 |
| 直接回归 | `pwsh -NoProfile -File test/observability/p06_span_layer_launch_test.ps1`。资源合同测试不重跑，因为该库不改 |
| 原生准出 | NOT_RUN |
| 停止点 | 直接工具退出码写入报告后停止。不启栈，不写冻结清单 |

允许新增或更新：

- 本设计、配套测试方案、本单元报告
- `docs/plans/Jiuwen-Java高码-外包70-P06资源合同进度-1103.md` 的后续单元节
- `test/observability/OtlpTraceTap.java`
- `test/observability/fixtures/native-span-layers-collector.yaml`
- `test/observability/p06_span_layer_launch.ps1`
- `test/observability/p06_span_layer_launch_test.ps1`

可写区仍是 `D:/GitHub/closures/r37-closure70-1103-cache`。旧缓存只读。默认 M2 不写。

## 2. 源事实

`OtlpTraceTap.java` 与 `native-span-layers-collector.yaml` 来自提交 `8d3f152e417bd72d590405aba35d2fcdca00c3cf`，该提交同时加入了被拒的两份 ps1。本次用 `git checkout <commit> -- <path>` 只取出两个记录文件：

| 文件 | git blob |
| --- | --- |
| `test/observability/OtlpTraceTap.java` | `22e722eec6106bda33451b4db713e45bbf8dd33a` |
| `test/observability/fixtures/native-span-layers-collector.yaml` | `5c6d916ece10d84f2a032050c21f875f3b155144` |

`run-p06-five-rounds.ps1` 与 `start-p06-span-layers.ps1` 不取出。Java 台账写入使用 CREATE 加 APPEND。`--selftest` 只删除它自己创建的临时文件。yaml 把 collector 听在 `127.0.0.1:19319`，并把自身指标放在 `19321`。这两个端口写死在配置里，启动器不改写配置去迁就空闲端口。

## 3. 启动器合同

库文件是 `test/observability/p06_span_layer_launch.ps1`。直接执行它只返回退出码 2。

`Invoke-P06SpanLayerLaunch` 的顺序：

1. 读 collector 配置文本。缺少 `127.0.0.1:19319` 或 `port: 19321` 则 RED，原因 `collector-config-unexpected`。
2. collector 可执行文件、java、工作目录、classpath 中的 `OtlpTraceTap.class`、长度至少 16 的 ingest token 缺一则 RED，原因 `missing-input`。token 不进入公开计划、ownership 文件或报告。
3. export、ingest、19319、19321 必须互不相同，否则 RED，原因 `port-collision`。
4. 调用已通过的 `Initialize-P06RunDirectory`。端口占用为 `port-occupied`，路径已存在为 `path-exists`。这两步之前不创建 run 目录。
5. 计划三条进程，且只登记这三条：export tap、ingest tap、collector。下游平台地址由调用方传入，本函数不连接、不启动平台。
6. 每条进程在登记到身份后还要在 1 秒时限内保持运行。时限内退出视为 `startup-failed`，并用资源合同清理已经登记且仍在运行的进程。启动抛错同样处理。run 目录和 marker 保留。父进程上临时设置的环境变量用进程级环境 API 清掉，避免 token 留在调用方进程。
7. `ownership.json` 仍由资源合同以 CreateNew 写入。公开计划只含参数和环境变量名，不含 token 值。

测试可以传入 `StartAction` 替换进程映像，用来证明计划、登记和清理。不传时才调用真实可执行文件。本单元的通过用例使用睡眠进程替换映像。另一条把可执行文件指到一个忽略参数并立刻退出的 cmd，确认默认启动路径返回 `startup-failed`，并且测试 token 不留在调用方环境。

## 4. 不在本单元启动的部分

观测后端、H2、agent、gateway、真实 otelcol 进程、原 UI 和运行前冻结保持 NOT_RUN。历史 25 条与 18 条五轮原件不读取、不合并。jar 只在旧缓存上只读打开并记录 SHA256，不复制进新缓存，因此不把依赖闭包称为已就绪。

tap 的 `--selftest` 是类自己的组件检查。它可以使用旧缓存里的 protobuf jar 作为只读编译输入，class 输出写到新缓存的新建目录。selftest 通过也不表示四层原件已经采集。

## 5. 问题处理及跟踪记录

1. 第一次直接运行在组装公开计划时抛错，退出码 1。原因是把泛型列表再包进 `@()`。已改为 `ToArray()`。该次目录 `direct-20261104-000316` 不签收。
2. 第二次和第三次里，立刻退出的进程仍可能在身份登记的瞬间存活，启动器返回了 PASS。合同改为登记后 1 秒内退出即 `startup-failed`。这两次目录 `direct-20261104-000415` 与 `direct-20261104-000539` 不签收。
3. 第四次 `direct-20261104-000652` 退出码 0。只读 jar 的 SHA256 为 protobuf `C5B582AA127FB62C5FC3077329D522DFB7930B4E9A625C08760B681B2BA5AAB7`，otlp proto `03BAB813F054FD931F9CCC9BF63E199B8BA33C91F661787F99A916A50A26EB32`。没有复制 jar。

