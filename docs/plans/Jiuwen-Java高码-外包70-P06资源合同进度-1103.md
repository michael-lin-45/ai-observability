# 外包 70：P06 资源合同进度（1103）

## 独立单元

| 项 | 内容 |
| --- | --- |
| 问题 ID | P06-DRV-RES-1103 |
| 责任层 | 采集驱动资源合同，工具层 |
| 源 | W `0d3b5f9b1794386fe7473334a070e62187bd7d41` 分支 `codex/jiuwen-closure70-1103`。S `0ce0e55ede8a63d61cc81be29a22b00f2145f107`。U `a62187c61de41743b73fe9dd460559f0af61ddb9` |
| 可失败判据 | 路径冲突、端口占用、启动失败、清理首错、出生时间不符均返回 RED，且不删旧字节、不停止外来进程 |
| 直接回归 | `pwsh -NoProfile -File test/observability/p06_run_resource_test.ps1` |
| 原生准出 | NOT_RUN |
| 停止点 | 直接合同退出码写入报告后停止。不启栈 |

允许文件与设计第 1 节相同。可复用证据：无。已接收的 Python 对账不重跑，原因是那些文件未改。阻塞：tap 源码与 collector 配置不在本基线；没有运行前冻结。

可写区：`D:/GitHub/closures/r37-closure70-1103-cache`。旧分支未提交文档副本在该区 `preserved/w-dirty-f393fc46b7a6190b204c0c3d0b89391b4e0760c1/`，diff SHA256 `0A7FBBB89564A4AAB3A19F93F7FBE94B6C6458D3CD1CEF7034DE7F5B2EA0EA7E`。

## 直接合同结果

命令在 W 根目录执行：

```powershell
pwsh -NoProfile -File test/observability/p06_run_resource_test.ps1
```

| 次序 | 目录 | 脚本退出码 | 说明 |
| --- | --- | --- | --- |
| 1 | `D:/GitHub/closures/r37-closure70-1103-cache/p06-res-1103/direct-20261103-235131` | 1 | P06-RES-06 为 `port-check-failed`。空查询被当成失败。不签收 |
| 2 | `D:/GitHub/closures/r37-closure70-1103-cache/p06-res-1103/direct-20261103-235236` | 1 | 八个用例输出均为 PASS，随后结果文件写入失败。不签收 |
| 3 | `D:/GitHub/closures/r37-closure70-1103-cache/p06-res-1103/direct-20261103-235317` | 0 | 八个用例 `ok=true`，`failed=false`，用例计时 7.259 秒。本次签收只覆盖该直接合同 |

外壳墙钟约 13.8 秒、12.0 秒、11.1 秒，含进程启动。CPU 与计费未知。没有 Maven fresh，没有原生栈。

## 三栏

| 栏 | 当前 |
| --- | --- |
| 生产问题修复 | 无。未改业务、平台生产代码、R、Core 或 upstream |
| 测试与证据补强 | 新增资源合同库与八个直接用例。签收范围只是第三次退出码 0 |
| 正式案净变化 | 0。账本仍为 85 PASS、2 FAIL、6 NOT_RUN、1 SKIP。本包不改该账本 |

## 原生窗口

与第一单元相同，全部 NOT_RUN。19319 与 19321 在启动器直接测试里当时空闲，这只说明那次调用前的只读查询没有看到监听，不是冻结后的运行快照，也不能据此启栈。

## 第二单元 P06-DRV-LAUNCH-1103

记录工具按 blob 引入：`OtlpTraceTap.java` 为 `22e722eec6106bda33451b4db713e45bbf8dd33a`，collector yaml 为 `5c6d916ece10d84f2a032050c21f875f3b155144`。两份被拒 ps1 没有取出。新启动器只通过资源合同创建目录和停止本轮进程。

直接命令：

```powershell
pwsh -NoProfile -File test/observability/p06_span_layer_launch_test.ps1
```

| 次序 | 目录 | 退出码 | 说明 |
| --- | --- | --- | --- |
| 1 | `D:/GitHub/closures/r37-closure70-1103-cache/p06-launch-1103/direct-20261104-000316` | 1 | 公开计划组装抛错。不签收 |
| 2 | `D:/GitHub/closures/r37-closure70-1103-cache/p06-launch-1103/direct-20261104-000415` | 1 | P06-LAUNCH-07 得到 PASS。短命进程在身份登记时仍存活。不签收 |
| 3 | `D:/GitHub/closures/r37-closure70-1103-cache/p06-launch-1103/direct-20261104-000539` | 1 | 同上。不签收 |
| 4 | `D:/GitHub/closures/r37-closure70-1103-cache/p06-launch-1103/direct-20261104-000652` | 0 | 十条均为 PASS。用例计时 60.98 秒。本次只签收该直接合同 |

外壳墙钟约 20.7 秒、29.4 秒、33.2 秒、67.2 秒。CPU 与计费未知。没有启动 otelcol、平台或 agent。

## 三栏（截至第二单元）

| 栏 | 当前 |
| --- | --- |
| 生产问题修复 | 无 |
| 测试与证据补强 | 资源合同与采集启动器的直接用例。原生窗口仍是 NOT_RUN |
| 正式案净变化 | 0 |

## 第三单元 P06-OWN-BUILD-1103

观测后端 package 退出码 0，jar SHA256 `9B81E9A2B7D1D05CF30EA0856FAA814F45AAE5923D1FAF3BE699FAEB6D824519`。余额 agent 第一次退出码 1，补上本缓存里的 BouncyCastle 版本 metadata 后重试退出码 0，jar SHA256 `22176E7F408CC0E93B69AA653B6236A162DA5699BE8571BEE8D25E6B05FE9684`。两份都在缓存，不在 upstream。测试 NOT_RUN。没有启栈。

## 第四单元 P06-OWN-START-1103

冻结目录 `freeze/p06-own-0f11ae0` 在启动前写好，jar 与 collector 的 SHA 与上一单元一致。自有 H2 由 schema 新建。第三次尝试查询 HTTP 200，停后 span 计数为 0，export 台账不存在。四层采集 FAIL。本轮启动的进程已停，18201、18099、19299 复测无监听。

## 第五单元 P06-ONE-TURN-1103

上一轮 span 为 0 有两个原因：fat jar 不含 otel 自动配置；补上 ext 后 tap 缺少 `OtlpTraceTap$1.class`，台账写在解析之后。本次运行 `p06-own-0f11ae0-d` 在查询后等待 45 秒。HTTP 200，export 与 ingest 各 4 个 span 对象，H2 计数为 4。这是一轮证据，不是五轮候选，正式账本不变。

## 第六单元 P06-ROUNDS-R2-R5-1103

同一冻结又跑了四轮，目录为 `p06-own-4d33b80-r2` 到 `r5`。每轮 HTTP 200，export 与 ingest 各 4 个 span 对象，H2 计数为 4，脚本退出码 0。墙钟约 528 秒。没有并入历史 25 条或 18 条。正式账本不变。

## 第七单元 P06-RECONCILE-1103

五份目录各自用 `p06_span_layers_collect.py` 对账，退出码都是 0，verdict 都是 PASS，每轮四层各 4 个不同 span id。没有做合并的 group-by-session，也没有读历史 25 条或 18 条。这仍不是一次正式五轮签收。

## 第八单元 P07-GENAI-OWNER-1103

冻结余额 jar 内没有 `gen_ai.client` 字符串。`p06-own-0f11ae0-d` 与 `p06-own-4d33b80-r5` 的 `metric_fact` 都是 0 行。通用 OTEL `MetricReader` 不能代替原 GenAI owner。AGT-020 仍是 WAITING_SOURCE。正式账本不变。

## 第九单元 P09-CARD-NOT-FLOW-1103

查询层负控：只有结果卡展示和点击时，BUS-009 与 BUS-018 为 0，BUS-012 与 USG-015 无点。`BusinessEventFunnelQueryTest` 30 项，退出码 0。没有改生产代码，没有浏览器原件。正式账本不变。

## 第十单元 P09-BIND-HTTP-1103

冻结后端的公开入口收下同一张绑定的展示和点击，各落一行：`mbank_result_card_impression` 与 `mbank_result_card_click`。第二次展示是重放。`confirm` 返回 400，过期展示返回 403，都没有新行。目录 `tmp/test/jiuwen-task6/p09-bind-a9e72c5-c`，外壳墙钟约 127 秒。前两次启动失败，不签收。这不是浏览器点击，也不是办理、确认、成功、取消。正式账本不变。

## 第十一单元 P09-BIND-BROWSER-1103

真实页面在 `15174` 渲染绑定卡并点了「查看明细」。`business_events` 只有 impression 和 click 两行，都是 `source=bound`。匿名的会话完成和计时进了隔离表，原因 `NO_TRUSTED_BINDING`，不算成功或取消。目录 `tmp/test/jiuwen-task6/p09-browser-0efea8b-c`。前两次不签收。绑定来自 `TrustedInteractionIssuer`，不是银行 `tool_output` 经过边界贴上的。正式账本不变。

## 第十二单元 P09-BIND-NEG-1103

冻结后端：空绑定 400，合法展示 200，改签名 401，错生产者 403，把 `mbank-demo` 改为 DISABLED 后再展示 403。库里只有一行 impression，没有 click。目录 `tmp/test/jiuwen-task6/p09-neg-bd049ef`。没有绑定的页面卡在 `15175` 点了「查看明细」，`business_events` 仍是 0 行。目录 `p09-nobind-bd049ef-b`。前一次页面栈超时，不签收。正式账本不变。

## 第十三单元 P06-REVIEW-FIX-1104

审查补丁 `BFF5270C11E086C8779CBE4A24ADEBEF6E506D1C7A5B3D0CB0248661E12EA6FC` 应用到 `7077247`。二次身份错配不再停进程。台账写失败返回 503 且不转发。注释里的端口不能冒充固定模板。失败启动后调用者环境值还原。新增两门和原资源、启动器直接门退出码都是 0。不追认旧五轮冻结。正式账本不变。

## 第十四单元 P09-LINK-READ-1104

已有 Session operation 的读法固定在 `TrustedOperationReading`。没有 operation_id 就不关联。余额查询和仅有确认决定都不是办理成功。确认轨上的 CANCELLED 才是业务取消。定向测试 3 项，退出码 0。网关仍只发文本摘要，边界卡片还没送到页面。正式账本不变。

## 第十五单元 P09-CARD-HANDOFF-1104

网关只在工具结果已经同时有 `card_id` 和 `operation_id` 时把卡放进 SSE。余额结果没有这两个字段时仍只是文本。边界签发时保留原 `operation_id`。工作流入口还没有包上 `BankBoundCardBoundaryFactory`。`WorkflowToolCardsTest` 3 项退出码 0。边界单用例 found=1 failed=0。正式账本不变。

## 第十六单元 P09-OBSERVE-OP-1104

`observe` 转发工具输出时，如果当前调用的操作表里已有这个 `tool_call_id`，就把那个 `operation_id` 和签发的 `card_id` 放在一起。表里没有就不补，payload 上已有的 id 不覆盖。`BusinessResultRail` 在调用开始登记、调用结束清除。用例 `observeCopiesOnlyARegisteredOperationId` found=1 failed=0。正式账本不变。

## 第十七单元 P09-RUNTIME-WRAP-1104

银行根应用 `BankBoundCardConfiguration` 已经在 `open` 之前包装 `InputTurnBoundaryFactory`。四参工厂现在读取当前登记表。用例 found=1 failed=0。运行中的 intent runtime 仍用已安装的 `business-result` 0.1.2，这份源码还没进那份 jar。正式账本不变。

## 第十八单元 P09-INTENT-JAR-1104

`business-result` 0.1.2 装入私有缓存，SHA256 `310263599B71407DCBF4F921BE61F8525C6F30481C385E3284768671DC9C398F`。intent runtime fat jar 在 `builds/fe895c5/intent-runtime`，SHA256 `C11842420FA6203A0711FD0A56AB9A0BA5F2747948BB8B522793233F12F8E0F7`。内嵌的 business-result 与安装包 SHA 相同，含登记表类和卡片工厂。没有写入默认 M2 或观测缓存。还没有用这份包启动进程。正式账本不变。

## 唯一下一步

用这份私有 fat jar 启动一次 intent 进程，确认 `open` 装上的是 `BankBoundCardBoundaryFactory`。不占用别人的端口，不写共享库。








