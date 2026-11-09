# Jiuwen Java 高码外包70续作与证据交接

2026-11-10（SGT），规则 2026-11-05.r2。W 起点 `ecdf2a551a5e1d017000d7f9fa1c1482d17e3a80`，S `896f2a1e7bb9f17bbcd769f8c44742c494fad8c1`，U `8c520aad598366bf2ea93d549b999c87d8a4a4a2`。主线核源 `da75ea42950d1d3c1b02659983ab829df6dfc7d8`，R `130af8770b8639e6b4ba58e3620bc7a3bd66fa4d`。S、U、R、Core、upstream 与主线仅用于核源。W 只按各提交的白名单交付，原有其它未提交文件保留。[逐件原件索引](evidence/closure70-1110-handoff/originals-index.json)

## 生产修复

| 单元 | W 白名单提交 | 本轮改动 |
| --- | --- | --- |
| P10 业务采集判定 | `0e657d2977e7763f4a1c31316319730dccd82684` | 独立复核器按同一 session 的三轮状态判定 Legacy 财富。用原响应重新计算判据，拒绝串轮、缺轮、假完成和无原终态的 SSE。v1 的 `bytes` 实测是文本长度，按 UTF-16 长度与落盘 SSE 换行还原校验，原字节另算 SHA。 |
| P10 D73-P01 | `b2b9225fb771fd45e20134ad3f0a3b19b63148da` | Prometheus 的 AGT-002 和 REL-005 缺分子时，只有本窗同标签已知其它终态的计数实际增长才补零。保留已存在分子和两条原分母。REL-018 仍用原规则。 |
| P06 tapA | `30012ac16fa2d9a44a3b5e7fb44e5bb1d10a256a` | 从原始 OTLP protobuf 记录 statusCode，保留 instrumentation scope、原纳秒与原转发字节。未知枚举明确标出，由严格转换入口拒绝。 |
| P05/P05a | `c914a7eac5b426414ad72281959b2c65ef8f1827` | 辅助完成只用所选 attempt，缺 attempt 或其它 attempt 单独记录。真正同 attempt 的冲突、重复、次数不对称仍按现行判据处理。 |
| P09 C-11 gateway | `8907c8e9988cffc82674a0ba7daf768fe40fe963` | 核对 W 原未提交的 gateway 差分完全属于 C-11 授权头透传，将其和本轮认证请求拒绝重定向一起交付。对配置的上游原样传递调用者凭据，重定向走已有安全错误路径。 |

## 测试与证据补强

### P10 按证据层分开

| 子门 | 实际原件与判定 |
| --- | --- |
| 0025 采集 FAIL 首因 | 原 `pl-capture-receipt.json` 两个红项是 Legacy 财富 turn1 和 turn2。HTTP 均 200，正文均为 `INTERRUPTED`，分别追问风险与期限。相同 session 的 turn3 为 `COMPLETED` 且有正文。原回执保留 FAIL。初版新校验器实际 exit 1，原因是 v1 文本长度误当原字节数。修正后 `p10-business-capture-verification-1110-r2.json` 逐份 8/8，exit 0，仅业务响应阶段。 |
| 夹具与绑定 | 两份 load receipt 同一源 fixture SHA `741d30c85848b36ddc561e720dfd4d0b45c05fe1988dcff7405a1ed72aafcd96`，各栈启动见证带各自 dataset 绝对路径与开关。逐栈 `datasetSha256` 是载荷规范摘要，实际文件字节 SHA 另列于索引。两个 receipt 都保留 `stackDbLoaded=false`、`seamRuntimeLoad=NOT_RUN`。同源生成物、运行注入、实际字段三层分开。 |
| 业务 API 与原 DOM | 0025 余额及财富响应阶段复核通过。两个原 UI 的 balance、wealth、account 页面采集各 exit 0，DOM 回执 PASS。历史响应和 DOM 缺少足以完成 A01–A12 的逐字段、时差、重跑和负控原件。 |
| PL-24 | 原夹具期望 `evidence/pl` 为 Legacy 10/24、Jiuwen 9/24 EQUAL。DB 真源期望 `evidence/pl-db` 为 12/24、11/24 EQUAL。两种期望分开保留，含差异、未暴露及 N/A。当前文本推荐只暴露部分产品属性，完整比较需要每栈同轮结构化工具实际输出，以及账户 API 和 DOM 的逐字段关联。 |
| 0025 平台存储 | 原窗口 health PASS，匿名诊断路由 401。只读复算原 H2 的私人副本，Jiuwen 余额和财富 Trace 分别 12、17 span，系统归属均正确。各 1 条 workflow session fact。两条 Trace 的同 Trace 日志均缺，合计 0。metric_fact 按系统清点仅为库内库存，未作为同轮指标链。 |
| 2355-auth 历史权限解释 | 对实际使用的冷库做独立只读复核，`VIEWER` 有四项读权限，且 system scope 包含目标。因此撤回“无权 VIEWER 越权”这条归因。原 HTTP 200、原角色与历史报告均保留。旧 `auth/me` 探针读了错误字段 `visibleSystems`，实际公开字段为 `readableSystemKeys`。 |
| 新隔离权限负控 | 原 2355-auth 平台 JAR SHA `9b81e9a2b7d1d05cf30ea0856faa814f45aae5923d1faf3be699faeb6d824519`，用私有冷库副本和两个专用测试角色。admin 6 个查询 200，精确 Trace/Session 对上。目标系统且缺读权限，6 项 403。有四项读权限且只有其他系统，2 个详情 404，4 个显式系统查询 403。两种角色均从实际 `auth/me` 验前置，driver exit 0。日志查询 200 的正控仍返回零条，按缺源保留。 |
| 资源与 FE-11 | 0025 回收 `verified=true`。新平台隔离窗只起一个本轮持有的 JVM，PID 19620 绑定业务及管理端口，受控终止 exit 1，回收后监听 0，原库与 JAR SHA 守恒。FE-11 按原 A01–A12 仍未准出，A02/A04 的历史 DOM 与业务响应阶段只签局部。 |

0025 启动回执中的 Legacy JAR SHA 为 `1d3c4b85f17ae2c65f119538ed15d8ec73ee4294b5f80396571cd9f148908b05`，Jiuwen workflow JAR 为 `5c84f40c3c96ce103f9e5a0a27ca60e6ac2fe958dbe81025fdfe91b28cc06e0b`。各次 JVM 路径和 PID 见原 `owners.json`，已复算当前同路径文件。历史窗口的构建目录与 Vite 源目录属于当时运行引用，不能补认完整冻结候选。

定向命令与实际结果（W 为 cwd，完整路径和原件 SHA 见索引）：

| 单元 | 命令与退出 | 范围 |
| --- | --- | --- |
| P10 | `python -B -X utf8 test/observability/p10_verify_capture_test.py -v`，0；`python -B -X utf8 scripts/observability/p10_verify_capture.py --receipt tmp/test/p10-window-A-p10w-1110-0025/evidence/pl-capture-receipt.json --out tmp/test/p10-business-capture-verification-1110-r2.json`，0；`python -B -X utf8 test/observability/jiuwen_dual_stack_compare_test.py -v`，0 | 5 个阶段测试、8 份原响应复核、14 个比较器组件测试 |
| P10 平台 | `java -cp <H2 2.3.232> org.h2.tools.RunScript -url <private-db;IFEXISTS=TRUE;ACCESS_MODE_DATA=r> -user sa -script <query.sql> -showResults`，两个冷读均 0；`python -B -X utf8 tmp/test/p10_auth_native_readback_1110.py` 按索引参数，0 | 0025 存储层、2355-auth 实际角色，以及同旧制品的新隔离 HTTP 权限窗 |
| D73-P01 | `promtool test rules observability/prometheus/rule-tests.yml`，原规则失败 exit 1，修后 exit 0；`promtool check rules --lint=none` 规则与告警 exit 0 | 3.14.0 实际规则求值。默认 lint 的 RUN-004/005 重复提示在旧基线与本次均出现，退出均为 0。平台联动原生未跑。 |
| P06 | `pwsh -File test/observability/p06_review_tap_regression.ps1 -SourceRoot <W> -ClassPath <原 protobuf 4.33.2 与 otlp-proto 1.5.0-alpha> -EvidenceRoot tmp/test/p06-tap-status-1110`，javac 0、Java 0、驱动 0 | 四种 wire 状态与真实 scope 断言。第一份原字节到本地接收端，第二份账本失败返回 503，接收端总请求 1。工具组件，正式 release/五轮未跑。 |
| P05/P05a | `python -B -X utf8 test/observability/p05_timeline_test.py --out tmp/test/p05-timeline-1110-final-r2.json`，0；`python -B -X utf8 test/observability/p05_combo_test.py --ui-repo <U> --out tmp/test/p05-combo-1110.json`，0 | 时间线 45 项，新增两条负控在旧实现均失败。组合 4 项覆盖 UI hook、转换与求值，实际业务浏览器窗另验。 |
| P09 | `python -B -X utf8 test/observability/p09_gateway_credentials_test.py -v`，原重定向负控 exit 1，修后 3 项 exit 0 | 真实本机 HTTP，正向透传、无凭据不补、跨目的地 302 拒绝。无资金、无主线 Root 许可、无卡片漏斗签收。 |

### 各独立单元的下一步

| 单元 | 当前界线与下一步 |
| --- | --- |
| P10 | 先用现有隔离资源交新的双栈闭包，按同一轮业务实际值补齐 PL-24，并绑定源侧 OTLP 日志和平台同 Trace 钻取。认证负控可复用本次角色设计，需按新闭包复验。FE-11 单独判。 |
| P06 EVT-10 | `evt10-1107d-20261108-163358` 原五轮 pre-SQL 5/5。旧 oracle `NOT_RUN/spec-missing`。当前 WAITING_SOURCE 为 Route B 原独立 ledger、与 Span 同一实际执行的 identity/attempt/phase、同一新冻结平台独立持久 scope。先取真实前置来源并逐轮冻结，再读本轮平台结果。 |
| P07/H-M9 | 主线 D67 的受控 `GENAI_MODEL_V1` 用真实 provider dispatch、`PeriodicMetricReader` 和 `OtlpHttpMetricExporter`，保持默认关。复查 D54 原归档时，Root 与余额叶各 2 个实际 LLM span，两个 producer 的最后累计分别 2、2，Fact 34 为累计快照，查询 count 4、均值 2387.8521 ms，有原页面。聚合直方图无逐调用 ID，不能用总数证每个调用各一次。下一步以准确候选和 owner 的调用见证补同调用唯一入及原 UI。AGT-020 仍 WAITING_SOURCE。 |
| P05/P05a | r18 仅 workflow-bank 购买交互四步，Root/真实模型完成/attempt 缺。r6 会话容器有 6 轮，Trace/日志/指标为空或归属不可读，分别保留。下一步同 turn/request/trace/attempt 冻结真实模型完成、原 Root 裁定、gateway 写出、UI 到达/绘制和技术完成，取消与 fallback 独立。THINK/Replay WAITING_SOURCE。 |
| P09 | 主线 `b8101c3` 三个权威身份/归属类有组件及已装载 JAR 原件，W 当前 workflow HTTP 未见已记录的鉴权装配。下一步复用该权威，在实际请求头和私有创建标识处接入，完成缺凭据、越权、未知旧会话、撤权与重放负控。C-12/C-13 使用主线稳定读口和执行交付。历史桩的真实浏览器 shown/clicked 与真实 bank tool 的签发原件分列，办理漏斗待同一正式链。 |

## 正式案净变化

0。FE-11 未准出，EVT-10 oracle NOT_RUN，AGT-020 WAITING_SOURCE。四场景仍 PARTIAL，正式 94 案由主线独立复核。该批源码提交留在 W 本地分支。
