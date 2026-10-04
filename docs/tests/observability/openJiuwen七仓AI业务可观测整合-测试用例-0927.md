# openJiuwen 七仓 AI 业务可观测整合测试用例

> 1004最新覆盖：后端899/899、173 XML，前端97文件816/816及build exit0；平台19/19现已含反馈写及非空三视图/日志；原生Swarm真实前端/服务+本机模型2/2，不含真实银行receipt或原生平台导出。正式94/135/SP8不增号、不整案签；详见72 N.12及`jiuwen-feedback-trace-native-validation-20261004.md`。804/15是历史轮次。

> 1004 OJD-60/61已执行同ID子检查：按`docs/plans/jiuwen-resume-20261004/feedback-write-design.md`。他域唯一sid/未知404、歧义409、无scope/撤权DB零写、endTime不变，UI缓存三元组/失败/禁用/晚到，Demo兼容与跨域/碰撞/多hash拒绝均先红后绿。新增真实Trace详情系统集合断言、三层结构/3时间条/显式定义含未执行节点、Agent无定义提示与日志精确筛选/跨系统排除。原生回合要求实际编辑器发chat.send、助手文本和带session的chat.final，不要求空final必须带正文，不以此签银行终态或平台导出。完整用例矩阵仍开放。

> 1004同ID追加oracle：范围错误有非空且独立的clientQueryId，提示明确“客户端校验编号”，不得伪造server request_id；合并日志逐行显真实systemKey，缺字段提示“归属未提供”。真实SPA菜单切页保留选择；focus刷新撤权后停止旧范围，整页重载默认全集不作为前一判据。构造缺system_key/producer且裸session唯一的物理旧schema，真实应用维护启动保2020旧数据/按非Demo可靠事实归属，首照保存，重跑0重建；离线快照只恢复到不同DB，不降级源DB。此H2夹具不代签客户旧库或MySQL。新增用例已独立通过，整案/浏览器仍待验证。

> 1004 OJ-IDENT/TC-STO及B1-L8追加子检查（不增正式ID）：旧producer为NULL/空白时，可靠重建后sessions/turns旧壳为0；二次及追加后报告仍保第一次fact集合/hash/空备份；故障不留RUNNING。实际可读集合A+B在未完成/隔离非空/错误唯一键下403，即使启动probe灰度false；显式A仍按ACL可读，越权B仍403，对象无权仍404，me与机器入口不受该门。严格启动+显式迁移参数在H2旧库实跑，并在隔离副本恢复后核对新增事实；无MySQL证据标BLOCKED。Task5旧JSX测试必须实际加载，撤权后旧数据/modal不留，范围不符不呈现，晚到响应不覆写新代际。

| 项 | 值 |
|---|---|
| 版本 | v1.17（2026-10-03，新增《附录：上游变更子检查（1003；不新增正式ID）》；OJ-JAVA-07 判据已含 930 实测引用。v1.16 = L-8～10可执行子检查；94正式ID不变） |
| 历史版本说明 | v1.14（2026-09-30 按 `00` **R-42** 返工第十一节 `SP-D`、`SP-E`、`SP-F`、`SP-G` 判据：低码**工作流轨**数据源由 `trace_detail` 改指 `workflow_execution` 加 `workflow_execution_details`、轨 A `mode` 恒 0（I-7 全量拒收）与会话键缺失（会话回放 `WAITING_SOURCE`）写入判据、sqlite schema fingerprint 表集合按轨别分别采集；**未增删用例 ID、未改任何 ID 编号**，`SP-*` 仍是检查点、不计入专项基数，基数实测仍 **94 条 / 15 组**） |
| 日期 | 2026-10-03 |
| 状态 | 依据72 v1.20，保留L-8～10同ID子场景与上游变更附录。Task1后端已签收，UI/其余包与上游子检查未在本包执行；94/135/SP8未整体验收，后端子检查不代签全案。 |
| 历史状态快照 | **Python current-JAR Trace/Replay 纵切片通过；Java develop current-JAR Trace list/detail API/browser slice 通过；Java Runtime `.16` concurrency demo 同业务 HTTP→Trace + SQLite SessionEvent outbox→Replay API/UI 纵切片通过（HTTP 200、4 spans、outbox SENT）；Java 扩展 367 tests/5 skipped + package BUILD SUCCESS；backend 无排除全量 652/652；OJ-LOG-02 repository 合同 3/3 与合成 OTLP→认证查询 API→现有 `/logs` UI E2E 1/1 通过。producer system attribution/intent unknown、Run View 无 graph definition、Agent turn 不是金融 receipt；94 条专项与共享 T0 仍未逐案验收** |
| 规模 | **94 条 / 15 组；P0 64 / P1 30**（2026-09-29 新增 `OJ-JAVA-07/08`；旧值 92 条 / P0 62 为 0928 基线，历史记录不改） |

> 一 ID 一行，无折叠编号。Studio 组属于二期；一期报告逐条标 `未执行-二期范围`，不得计通过。

## 一、证据与兼容 BOM（OJ-BOM）

| ID | 前置/步骤 | 预期 | 级 |
|---|---|---|---|
| OJ-BOM-01 | 对七仓运行 BOM 生成器 | 每仓均有 repo/ref/full commit/version/fetch depth；缺一即失败 | P0 |
| OJ-BOM-02 | 在 shallow 仓执行历史关系核验 | 不以空 `merge-base` 声称无共同祖先；输出 `EVIDENCE_INSUFFICIENT` | P0 |
| OJ-BOM-03 | 输入未知 source schema version | adapter 拒绝或 quarantine，禁止默用最近 profile | P0 |
| OJ-BOM-04 | 校验 flavor/language/profile 组合 | Python/Java/finance/Studio 四组合唯一；错配启动失败 | P0 |
| OJ-BOM-05 | 上游 commit 改变但 schema hash 不变 | 兼容检查通过并记录新四元组，不伪造“完全未变” | P1 |
| OJ-BOM-06 | Studio 表结构新增/改型 | schema fingerprint 变化可见，二期 reader 自动停采并告警 | P1 |

## 二、身份与隔离（OJ-IDENT）

| ID | 前置/步骤 | 预期 | 级 |
|---|---|---|---|
| OJ-IDENT-01 | 两系统发送相同 session_id | 会话、turn、回放按 `(system_key,producer,session_id)` 隔离 | P0 |
| OJ-IDENT-02 | 未登记 system_code 同时匹配旧 service.name | 落 `UNKNOWN` + 台账；禁止回退旧系统 | P0 |
| OJ-IDENT-03 | 同时给两个非空且冲突的会话 alias | 拒收 `CONFLICTING_SESSION_ALIAS`，不任选 | P0 |
| OJ-IDENT-04 | producer flavor 与语言不匹配 | 进入 quarantine，原始证据保留 | P0 |
| OJ-IDENT-05 | 旧 sessionId deep link在授权集合唯一命中 | 旧HTTP深链302到同源含三元组新链接；原JSON API为200加canonicalUrl，由SPA replace；无授权/不存在同形404，保留obs basename | P1 |
| OJ-IDENT-06 | 旧 sessionId在授权集合多命中（跨系统或同系统不同producer） | **真实409并附授权内候选**；不静默择新、不暴露他域信息；选择后精确三元组读取，部分身份参数400 | P1 |

## 三、指标治理（OJ-METRIC）

| ID | 前置/步骤 | 预期 | 级 |
|---|---|---|---|
| OJ-METRIC-01 | 对 21 个 instrument 生成 disposition | 21/21 唯一归类，无遗漏、无重复 owner | P0 |
| OJ-METRIC-02 | 检查 skill token/error 旧映射 | token 不进 RUN-015；error count 不进 AGT-018 | P0 |
| OJ-METRIC-03 | `gen_ai.client.operation.duration`→RUN-005 与未映射 `jiuwenclaw.request.duration` 均给 1.2 s | RUN-005 为 1200ms 且只转换一次；Jiuwenclaw disposition 为 `WAITING_CATALOG_ID`、指标 readiness/UI 为 `WAITING_SOURCE` 且不写 metric fact；旧“Jiuwenclaw→1200ms”断言已由 `00` R-10 作废 | P0 |
| OJ-METRIC-04 | Java usage 双键写同一逻辑量 | authoritative recorder 去重，聚合不翻倍 | P0 |
| OJ-METRIC-05 | profile 引用未发布目录 ID | 启动失败并列出 ID，不生成 0 卡 | P1 |
| OJ-METRIC-06 | Micrometer 运维指标与 AI 指标同批发送 | 分命名空间/目录，业务卡不混入运维量 | P1 |

## 四、链路与瀑布（OJ-TRACE）

| ID | 前置/步骤 | 预期 | 级 |
|---|---|---|---|
| OJ-TRACE-01 | 发送 agent/llm/tool/team spans | trace 列表可检索，结构树全部保留；存在框架业务根 span 时列表/详情 E2E duration 口径一致 | P0 |
| OJ-TRACE-02 | 工具 span 仅含 gen_ai.tool.name | semantic kind=TOOL，进入瀑布 | P0 |
| OJ-TRACE-03 | 未知 kind span | 结构树显示“类型未识别”，不被静默删除 | P0 |
| OJ-TRACE-04 | 负耗时与子越父区间 | 原时间不改；台账/角标可见；异常样本不进时延聚合 | P0 |
| OJ-TRACE-05 | Python repr 与 Java JSON 属性各一条 | 按 flavor 正确解析，互不误用 parser | P1 |
| OJ-TRACE-06 | trace 采样后只剩部分 siblings | UI 标采样/不完整，不推断缺失步骤为成功 | P1 |

## 五、拓扑与动态路径（OJ-TOPO）

| ID | 前置/步骤 | 预期 | 级 |
|---|---|---|---|
| OJ-TOPO-01 | graph_topology 已存静态图，span 无 graph.definition | Trace 详情仍能读取并显示图 | P0 |
| OJ-TOPO-02 | 只有 agent 步骤序列、无图定义 | 显示 `WAITING_SOURCE`，禁止步骤链冒充动态图 | P0 |
| OJ-TOPO-03 | 静态图与本次实际节点合流 | 候选边与实走边视觉/字段可区分 | P0 |
| OJ-TOPO-04 | 推断边存在 | 仅以虚线/推断标识，不计事实路径 | P0 |
| OJ-TOPO-05 | loop/并行节点 | 不强画串行先后；loop 次数与 node identity 保留 | P1 |
| OJ-TOPO-06 | 一期访问 Studio 动态路径 | 返回 `NOT_IMPLEMENTED/CHANNEL_NOT_BUILT`，非空图/非 0 | P1 |

## 六、会话与可靠事实（OJ-SESSION）

| ID | 前置/步骤 | 预期 | 级 |
|---|---|---|---|
| OJ-SESSION-01 | trace sampling=0 但发送完整 SessionEvent | 会话列表/回放完整，证明不依赖 trace | P0 |
| OJ-SESSION-02 | 同 event_id 重放 3 次 | Inbox/物化幂等，只出现一次事实 | P0 |
| OJ-SESSION-03 | 业务失败后 sibling retry 成功、root 成功 | 标记恢复成功，不误判终态超时 | P0 |
| OJ-SESSION-04 | trajectory sequence/epoch 乱序到达 | 展示按序，原 recorded_at/sequence 不改写 | P0 |
| OJ-SESSION-05 | context commit→compaction→next turn | 回放可追溯因果引用与实际上下文版本 | P1 |
| OJ-SESSION-06 | 坏 payload 与正常事件同批 | 坏项隔离，正常项继续，quarantine 可查 | P1 |

## 七、日志与审计（OJ-LOG）

| ID | 前置/步骤 | 预期 | 级 |
|---|---|---|---|
| OJ-LOG-01 | 日志查询（属**列表/聚合类**，空值语义按 `00` R-41/I-14） | 传 `systemKey` 时只返回该系统；不传时返回**授权集合内的全部系统**且逐行带 `system_key`；显式传越权或未知 key 一律拒绝，**客户端参数不得越过服务端授权集合** | P0 |
| OJ-LOG-02 | 对 `attributes` 中已登记 user/session aliases 做精确双条件筛选；用同值子串近似项与 `%/_/!` 字面值做反例 | repository 以数据库谓词执行（user/session 维度 AND、别名 OR、转义 LIKE 通配符），分页总数与结果一致，`applied_filters` 回显规范化非空过滤；VO 不暴露原始 attributes | P0 |
| OJ-LOG-03 | 审计日志携带 trace/session | 可从日志跳转正确 trace/session 且不跨系统 | P0 |
| OJ-LOG-04 | 日志 message/attributes 含四类 PII | 入库、查询、Redis 摘要无明文 | P0 |
| OJ-LOG-05 | Studio 日志页 | 显示 `WAITING_SOURCE/UPSTREAM_SIGNAL_ABSENT` | P1 |
| OJ-LOG-06 | 未知 response code | 原值保留并标 unknown，不猜成功/失败 | P1 |

## 八、Python 高码路线（OJ-PY）

| ID | 前置/步骤 | 预期 | 级 |
|---|---|---|---|
| OJ-PY-01 | OTEL_ENABLED 缺省关闭运行探针 | 预检阻断并指出开关，不误报平台无数据 | P0 |
| OJ-PY-02 | 客户 Collector 仅 logs pipeline | G-OTEL-1 失败并列 traces/metrics 缺口 | P0 |
| OJ-PY-03 | 通过 import_extension 装 bank_obs | 不 fork jiuwenswarm，extension 装载与版本可审计 | P0 |
| OJ-PY-04 | 一次 agent→tool→llm→terminal 业务流 | trace/session/metric/log/fact 可按 ID 关联 | P0 |
| OJ-PY-05 | 对方 21 指标 e2e 清单对账 | 每条对应 disposition 与入库/拒收证据 | P1 |
| OJ-PY-06 | trajectory/context 事件启用 | 进入可靠事实，不进入高基数 metric label | P1 |

## 九、Java develop 路线（OJ-JAVA）

| ID | 前置/步骤 | 预期 | 级 |
|---|---|---|---|
| OJ-JAVA-01 | tracerotel + solution 装配启动 | trace 可达我方，Boot/OTel 版本写入证据 | P0 |
| OJ-JAVA-02 | prompt/completion 含 PII | 未被源端不可逆 hash 妨碍回放；我方档④正确掩码 | P0 |
| OJ-JAVA-03 | 三套会话键 fixture | 均归一到 canonical；冲突按 IDENT-03 拒收 | P0 |
| OJ-JAVA-04 | 工作流/agent/team spans | semantic kind、父子树、瀑布均正确 | P0 |
| OJ-JAVA-05 | Java 与 Python 等价 fixture | canonical query 关键字段等价，provenance 有差异 | P1 |
| OJ-JAVA-06 | 只开启 Micrometer 运维指标 | AI 指标保持 WAITING_SOURCE，不以运维量点亮 | P1 |
| OJ-JAVA-07 | 同一 handler/rail 实例并发 ≥2 个 sibling 请求（不得为规避而串行执行） | 各 trace 的 root span 父子链互不交叉；列表 E2E 耗时不被兄弟请求污染；若启用上游 agent-core-java@0.1.16 的 OtelRail 单例（OtelRail.java:65 以实例字段存 root span），须显式标记该已知并发缺陷并给出规避配置，禁止用串行执行冒充通过 | P0 |
| OJ-JAVA-08 | 遥测/SessionEvent 开关关闭与开启 × 默认 handler 与自定义子类 | 开关关闭时不装饰；开启时仅装饰精确默认类 JiuwenCoreAgentHandler，经只读 getAgent() 取回同一 Agent 实例（对象 identity 断言）；自定义 handler 子类原样通过、不被包裹；对应 00 §3 I-13 | P0 |

## 十、公共生命周期与终态路线（OJ-LIFE）

| ID | 前置/步骤 | 预期 | 级 |
|---|---|---|---|
| OJ-LIFE-01 | 扫描公共 SPI 的编译依赖与包引用 | `LifecycleSourceAdapter/TerminalOutcomeAdapter/OutcomeProfile` 零 finance/icbc DTO、Service、状态枚举和 endpoint 依赖 | P0 |
| OJ-LIFE-02 | finance AgentRail 完整生命周期 | 通过 source adapter 产 canonical start/completed/failed/retry 事件，成对且可关联，不假称 finance 原生 OTel | P0 |
| OJ-LIFE-03 | icbc SSE terminal 与 receipt 成功 | outcome adapter + Profile 产可靠业务终态；HTTP 200/流关闭不直接判成功，最终成功只计一次 | P0 |
| OJ-LIFE-04 | 加载 callback + MQ/receipt 第二组 fixture | 不改公共合同、查询 API 和页面模型即可接入；operation/attempt/event 幂等关联成立 | P0 |
| OJ-LIFE-05 | headers/query/path/body 含秘密 | 通用 terminal adapter 治理后无明文，必要传播字段仍可用 | P1 |
| OJ-LIFE-06 | 先失败重试后成功且存在空壳工具函数 | 失败 attempt 可见、最终会话成功；工具空壳不重复计数，指标分子分母正确 | P1 |

## 十一、Studio 路线 A（一期后端探针；OJ-STUDIO 六条仍属二期生产）

> 2026-09-29 用户裁决：一期锁 1 选后端-only（不构建/启动 Studio 前端，含 `vite dev`），锁 2 选无 LLM 轨 A。下表八个 `SP-*` 是**前置探针检查点，不计入 OJ 94 条正式专项 ID**，只能产生 `BACKEND_PROBE_PASS/FAIL/BLOCKED`；即使全过，也不得签“Studio 原生前端 E2E”或二期 `OJ-STUDIO-01..06`。每项留后端版本、命令/退出码、脱敏请求响应、源 DB 只读查询/日志与相关 ID；不在证据中存密钥/PII 明文。
>
> **★0930（`00` R-42）分轨读法**：低码有**两条写入路径**——**工作流轨**的节点级证据在 `workflow_execution` 加 `workflow_execution_details`（`core/executor/workflow/workflow_runner.py:335` 的 `save_trace_detail(...)` 是注释状态，异常路径 `:367`、`:374`、`:380` 与 `core/executor/component/component_runner.py:188`、`:194` 给 `handle_stream_error(..., [], ...)` 传空列表 ⇒ 工作流执行**一行 `trace_detail` 都不写**），**Agent 轨**才在 `trace_summary` 加 `trace_detail`（写入方 `core/executor/agent/agent_trace_utils.py:157`、`:244`）。本节凡未标轨别而写"查 `trace_detail`"之处（含 `SP-C` 的"失败在 `trace_detail` 与后端日志可辨"）一律按此分轨读：工作流轨的失败证据取 `workflow_execution.status`、`error_code`、`fail_reason` 与 `workflow_execution_details.error`。轨 A 工作流样本 `mode` 恒 0（I-7 全量拒收）、会话回放为 `WAITING_SOURCE`；`BACKEND_PROBE_PASS` 不得写成"生产可度量"，也**不得因 `trace_detail` 查不到工作流节点就判"上游没有节点级 span"**——那是我方读错表，不是上游缺事实（可得性判定不撤）。

| 检查点（非 OJ 用例 ID） | 后端轨 A 输入/步骤 | 必须断言与证据 |
|---|---|---|
| SP-A | 隔离 SQLite/Chroma 启动原版 Studio 后端；检查进程与端口 | 健康与版本明确；无 Studio 前端/`vite dev`/build 进程；记录资源峰值和失败日志 |
| SP-B | 用测试身份认证，经 multipart 文件 + `space_id` 导入修正后的无 LLM DSL（合同实测在 `workflows.py:607`：`file`/`space_id`/`validate_strict`，默认 false）；另试三种负例：未认证、缺 `space_id`、畸形 DSL 配 `validate_strict=true` | 正例返回 workflow/version，新 node ID 与 edges/refs 一致（导入会重生成节点 ID，故必须按导入响应回读，不得沿用导出件里的旧 ID）；三个负例各自被拒且错误可辨；严格校验不得静默放行畸形 DSL；JSON 结构自检不能代替导入成功 |
| SP-C | 轨 A 工作流的 `http` 节点只允许指向探针自建的**本地只读 fixture 服务**（回显固定 JSON，白名单 localhost 端口）。★2026-09-30 实测更正：`/api/bank/chat` **不是 agent-studio 的端点**（`agent-studio@ba3826e` 全仓 grep 零命中，Studio 侧只有 `/api/v1/*`），故探针不得假设它存在；若确需业务对话端点，须先在本行写清归属（我方观测平台 API 或本地 fixture），并把基址、端口与方法记入 `验收账本-sp.md` | 目标地址白名单仅 localhost 且只读；无真实转账或客户副作用、无密钥明文；错误 URL、超时、非 2xx 三类失败各自在 `trace_detail` 与 Studio 后端日志可辨；不得因 HTTP 200 推断交易成功或 receipt；未记基址即判 `NOT_RUN` |
| SP-D | 后端执行条件为真的输入 | **★0930（`00` R-42）按轨取表**：fixture 收到一次合法只读请求；**工作流轨**查 `workflow_execution` 的 `status`、`duration`、`outputs`，节点与边查 `workflow_execution_details` 的 `parent_invoke_id`、`child_invokes_id`、`component_id`、`component_name`、`component_type`，**不查 `trace_detail`**（`core/executor/workflow/workflow_runner.py:335` 的 `save_trace_detail(...)` 是注释状态，`:367`、`:374`、`:380` 与 `core/executor/component/component_runner.py:188`、`:194` 给 `handle_stream_error(..., [], ...)` 传空列表，工作流执行不落 `trace_detail` 一行）；**Agent 轨**才查 `trace_detail` 的 `span_id` / `parent_span_id` 链。原句「执行 trace/detail 含对应实际节点/边与终态」作为**工作流轨**判据（★0930 作废/以 `00` R-42 为准）。记录 run/trace 关联；**会话关联只有 Agent 轨可记**，工作流轨一律记 `WAITING_SOURCE`（`workflow_execution` 无 `conversation_id` 列、`trace_summary.inputs` 系 `wf_exec.inputs` 原样搬运，禁止改用 `trace_id` 或 `business_id` 猜，I-4、R-27） |
| SP-E | 后端执行条件为假的输入 | 不触发真分支 HTTP；实际节点/边与 SP-D 区分，不能用“IF 节点存在”或 span 时间排序冒充实走路径。**★0930（`00` R-42）**：区分依据按轨取——**工作流轨**用 `workflow_execution_details.child_invokes_id` 的实走子边（配 `parent_invoke_id`、`component_type`、`loop_node_id`、`loop_index`），**Agent 轨**才用 `trace_detail.parent_span_id` 链；两轨都不得用节点存在性或时间排序冒充实走路径 |
| SP-F | 建 evaluation task、启动 run、读取 result 并与 SP-D/SP-E 源 trace 对账 | result 与源 trace、workflow 版本稳定关联；随机/覆盖 trace ID 导致无法 join 则 FAIL，不用 pattern validator 的路由存在性代签。**★0930（`00` R-42）**：源侧对账键取 `workflow_execution` 的 `workflow_id`、`workflow_version`、`trace_id`（`models/workflow_execution.py:28`、`:29`、`:31`）并经 `workflow_execution_details.workflow_execution_id`（`:133`）关联明细，**不是** `trace_detail`；评测 run 复用同一个 `WorkflowRunner`（`core/executor/evaluation/evaluation_harness.py:406-452`）⇒ 评测样本的 `mode` 同样为 0，join 成功不得当作"可进生产口径"的证据 |
| SP-G | 只读查 `trace_summary/trace_detail` 的 mode/status、parent、正文截断标记/PII；**★并记录 sqlite 方言下 `studio-trace-v1` 的 schema fingerprint 基准**。**★0930（`00` R-42）按轨分表**：上句的 `trace_summary`、`trace_detail` 只代表 **Agent 轨**，作为**工作流轨**载体判据时**作废**（★0930 作废/以 `00` R-42 为准）；**工作流轨**只读查 `workflow_execution` 的 mode、status、duration、inputs、outputs、error_code、fail_reason，与 `workflow_execution_details` 的 `parent_invoke_id`、`child_invokes_id`、`component_id`、`component_type`、inputs、outputs、error（正文截断标记与 PII 在这两处取）；**Agent 轨**才查 `trace_summary` / `trace_detail`；**★fingerprint 的表集合按轨别分别采集** | 两次运行各有可追溯记录；mode=0 不进入生产指标；源侧截断显式记录，证据不泄露 PII；**★fingerprint 必须按数据库方言分基准（`trace_summary` 仅存在于 `backend/upgrade/mysql/` 两份迁移，sqlite 零命中、靠 `main.py:114/151` 硬编码 `create_all` 建表）⇒ 须确认 sqlite 环境【不因方言而误报 `SOURCE_SCHEMA_DRIFT`】；fingerprint 须把方言纳入 key，两方言列类型不同时不得判同一基准**。**★0930（`00` R-42）补充**：工作流轨 `mode` 恒 0 属**结构性事实**而非偶发（`models/workflow_execution.py:35-36` 列默认 0、`core/executor/workflow/` 内无一处给执行模式赋值、`core/manager/repositories/trace_summary_repository.py:868` 搬运时写 `mode=wf_exec.mode or 0`）⇒ 本格不得把「看到 mode=0」当偶发，也不得拿 Agent 正例代签工作流；工作流轨无 `conversation_id` 列（`trace_summary.inputs` 系 `wf_exec.inputs` 原样搬运，`:871`）⇒ 会话键缺失是**预期结果**，标 `WAITING_SOURCE`、禁止改用 `trace_id` 或 `business_id` 猜（I-4、R-27）；工作流轨正文进 `workflow_execution_details.inputs`、`outputs` 两个 JSON 列（`:145-146`），`workflow_execution_repository.py` 内 `truncat` 实测零命中 ⇒ 源侧截断标记一律记「未截断」，出口二次掩码仍须单独测；**fingerprint 表集合按轨别分别采集**：工作流轨 = `workflow_execution` 加 `workflow_execution_details`（sqlite 迁移 `feat_v0_1_2_init_sqlite_agent_f458c7fb17a5.py` 的 `:732`、`:782` 已建表），Agent 轨 = `trace_summary` 加 `trace_detail`（`trace_summary` 在 sqlite 迁移集内零命中、只能实测采集；`trace_detail` 在同文件 `:432`），两轨共用一条 fingerprint key 判 FAIL （闭 `72 §D4` 陷阱②） |
| SP-H | SSE 客户端断连、错误鉴权/错误节点输出各一次 | 真实终态/失败原因可辨，重复请求不伪造成功或交易 receipt；失败保留可复测日志与相关 ID |

> 二期正式用例执行注（不新增/删减 OJ ID）：`OJ-STUDIO-01` 的 Agent mode=1 只验证过滤器，不能替代 workflow 发布 mode=1；`-03/-05/-06` 增查同一 row 的 `running→finish/error` 更新与重启复访；`-04` 须核 `(space_id,business_id,business_version)` 静态 DSL 与实际节点/边，禁止从 span 顺序猜；`-02` 包含源侧截断标记与二次 PII 掩码。二期仍须生产同构源 DB→共享查询/API/UI/ACL 证据。

| ID | 前置/步骤 | 预期 | 级 |
|---|---|---|---|
| OJ-STUDIO-01 | mode=0/2 与 mode=1 混合 | 仅 mode=1 入生产；被挡条数可见 | P0 |
| OJ-STUDIO-02 | input/output/attributes 含四类 PII | 第二 ingest 出口独立掩码，无明文 | P0 |
| OJ-STUDIO-03 | summary 成功、detail 暂缺 | 不提交游标；quarantine/重试后原子投影 | P0 |
| OJ-STUDIO-04 | source/component/loop 字段 | 正确投影结构树与 topology，loop 不串行造假 | P0 |
| OJ-STUDIO-05 | status=interrupted/start/running | 不进成功/失败与终态时长，状态单独可见 | P1 |
| OJ-STUDIO-06 | reader 重启与重复窗口 | 游标幂等，无重复 span/metric/fact | P1 |

## 十二、安全与内容治理（OJ-SEC）

| ID | 前置/步骤 | 预期 | 级 |
|---|---|---|---|
| OJ-SEC-01 | 4 类 PII × 6 工具同义键 | 24 组注入全掩码，缺一即失败 | P0 |
| OJ-SEC-02 | 62 个 openjiuwen 键归档校验 | 每键唯一落掩码/丢弃/保留；未归档启动失败 | P0 |
| OJ-SEC-03 | 无权用户跨 systemKey 查询五类 API | 全部拒绝；UI 隐藏与后端授权一致 | P0 |
| OJ-SEC-04 | 扫描配置/日志/证据产物 | 无真实 key/凭据/内网地址明文 | P0 |
| OJ-SEC-05 | 普通正文、订单号、时间戳 | 原文保留，未过度脱敏 | P1 |
| OJ-SEC-06 | Java regex 规则生成 Collector 配置 | RE2 不含 lookaround，validate 成功且 canary 一致 | P1 |

## 十三、AI 洞察（OJ-INSIGHT）

| ID | 前置/步骤 | 预期 | 级 |
|---|---|---|---|
| OJ-INSIGHT-01 | 指标 WAITING_SOURCE/样本不足 | 不生成业务结论，显示 evidence gap | P0 |
| OJ-INSIGHT-02 | 合格 snapshot 运行规则 | finding 含 metric ID/窗口/样本/来源/规则版本 | P0 |
| OJ-INSIGHT-03 | LLM 不可用/JSON 非法 | 降级规则结果，主链成功且记录原因 | P0 |
| OJ-INSIGHT-04 | 注入秘密到原始证据 | LLM payload 白名单中无秘密/原文 PII | P0 |
| OJ-INSIGHT-05 | trajectory/context 证据关联 | 结论引用稳定 fact ref，不复制大段原文 | P1 |
| OJ-INSIGHT-06 | 洞察请求执行期间监测写操作 | 对业务配置/交易/Agent 0 次写入 | P1 |

## 十四、端到端与回归（OJ-E2E）

| ID | 前置/步骤 | 预期 | 级 |
|---|---|---|---|
| OJ-E2E-01 | Python 高码完成一条业务流 | 五页面可从 session→trace→log→metric 往返关联 | P0 |
| OJ-E2E-02 | Java develop 完成等价业务流 | 同上，页面无需 Java 专用分支 | P0 |
| OJ-E2E-03 | finance 转账/交易完成 | 以 terminal receipt/SSE 为成功，观测证据一致 | P0 |
| OJ-E2E-04 | 同时运行旧手机银行与 OpenJiuwen | 旧大屏/回放/链路/日志无退化且零串数 | P0 |
| OJ-E2E-05 | 访问一期 Studio 能力 | 全部按合同显示 NOT_IMPLEMENTED/WAITING_SOURCE，原因准确 | P1 |
| OJ-E2E-06 | 浏览器窄屏/深链/返回路径 | 无横向溢出，筛选与返回来源保持，URL 含 system 身份 | P1 |
| OJ-E2E-07 | 合成 OpenJiuwen OTLP trace 写入本地摄入端并打开已有链路视图 | trace API 可查且语义 kind 正确；结构树/瀑布/动态路径图展示同一批 span，路径图区分已执行与未执行节点 | P0 |
| OJ-E2E-08 | 发布 lifecycle 事件并进入会话列表与回放 | 事件被接受、按复合身份查询到目标 session，回放对话框可打开；不得以 HTTP 200 推断业务成功 | P0 |

## 十五、可选第三方 Trace Sink（OJ-SINK）

| ID | 前置/步骤 | 预期 | 级 |
|---|---|---|---|
| OJ-SINK-01 | external sink 全部 disabled，运行完整 trace | 零外部网络调用；本地 trace/metric/log/fact 与五页面均正常 | P0 |
| OJ-SINK-02 | 开启 local + Tempo + Langfuse fan-out，发送同一 trace | 本地只入一次；两个 sink 收到同 trace identity；ReliableFact 默认未外发 | P0 |
| OJ-SINK-03 | Tempo/Langfuse 超时、5xx、队列满与熔断 | 本地摄入/查询成功；单 sink 标 `EXTERNAL_SINK_DEGRADED`，ledger 可查 retry/backlog/drop/lastSuccess | P0 |
| OJ-SINK-04 | prompt/tool/log 属性注入四类 PII 与假 secret | fan-out 前已掩码；配置、日志、ledger、证据均无凭据明文，只保留 Secret 引用 | P0 |
| OJ-SINK-05 | 用 Langfuse v3 fixture 与当前 OTLP 属性 Profile 分别验证 session/input/output/tags | 按 profile/version 正确投影；`session.id`/`langfuse.session.id` 不互猜，未知版本停单 sink 并记 `EXTERNAL_SINK_SCHEMA_MISMATCH` | P1 |
| OJ-SINK-06 | 查看 Trace 详情 Provider 状态与外部深链 | 显示来源、最后成功、采样/保留提示；深链定位同一 trace/session，不静默合并不同 Provider 数量 | P1 |

---

## B1必测子场景附录（1003，Task1后端子场景已跑，整案未补齐；不新增正式ID）

以下检查点绑定已有OJ/T0验收项；检查点不能单独计为正式用例通过数，同ID任何必要断言未闭不得整体签收。N.5的L-8/9/10分别跟踪，不互相合并。本表是下一批可实施要求，不是执行结果。

| 检查点 | 对应既有验收域 | 步骤与预期 |
|---|---|---|
| B1-R01 | OJ-SEC、TC-SEC/TC-SYS | 冻结旧账号资格后迁移；创建零授权VIEWER→重启→仍零；撤销最后scope→重启→不补权；新登记系统不自动授旧账号；旧账户合规播种一次且迁移状态可查 |
| B1-R02 | OJ-IDENT-01、OJ-TRACE/OJ-SESSION、TC-QRY | A/B同sid及同系统P/Q，user/输入/输出/trace/token各不同；查Trace列表、详情与enrich，字段全部只来自完整授权身份；不得取最近行补全。producer报文与已登记资源来源冲突时不得借会话事实；Satisfaction低分详情亦按三元组取turn |
| B1-R03 | OJ-INSIGHT、OJ-SEC、TC-QRY | A/B同时间窗并发overview与七Tab→范围隔离且各自同snapshot；猜他域snapshotId404；refresh不清他域缓存；零scope403；撤权后旧快照不可读；cache诊断/audit timeline/recent不能泄他域 |
| B1-R03审计 | OJ-INSIGHT、OJ-SEC | insight_finding_audit范围来自服务端、actor取认证主体；伪造snapshot/finding、猜他域幂等eventId不返回他域既有行；撤权后集合审计不可见，旧unknown行不默认公开 |
| B1-R04 | OJ-METRIC、TC-QRY/TC-REG | A正常/B失败，触发REL-018 span fallback；只授A仍只取A分子/分母。history/trend与legacy入口、缓存命中均核对scope；旧表缺归属不能变全局成功值。目录WAITING不因旧fact给值，STALE/source_states保留；Token仅input证据时known input保留而output/total/cost不可用；Tool不混映射Skill，活跃可靠查询不整页撤掉 |
| B1-R05 | OJ-IDENT-01、OJ-SESSION、TC-SYS/TC-QRY | A token10/B999→A只10；agents/stats/详情缓存只归本身份；机器Bridge在仅他域已有行、双producer、重复/并发写场景不覆写他域、不500、不重复轮次；body伪造身份拒收 |
| B1-R06 | OJ-IDENT-01/02、TC-STO/TC-SYS | 真实旧库含unknown投影与可靠事实→备份→归属裁决→重建；追加新事件/二次升级后unknown不与P双留；歧义旧数据隔离并阻断，不无条件填Demo；行数/事实/投影守恒 |
| B1-R07 | OJ-IDENT-01、TC-STO/TC-SYS | 跨系统同sid、同系统双producer数据在严格探针下可启动；缺复合约束/未完成迁移/重复三元组启动失败；H2实跑与MySQL升级/方言证据分开；多身份后不恢复裸唯一键或旧二进制 |
| B1-R08 | OJ-IDENT-05/06、TC-QRY-10/TC-UI | 授权内0/1/多行与授权外同名行；302、JSON200canonicalUrl、409授权候选、404和审计符合N.7.1；候选分页无他域总数；恶意Location/URL编码无开放重定向；选择/刷新/后退身份不变 |
| B1-R09 | OJ-SESSION、OJ-LIFE、TC-STO/TC-SYS | 非Demo ReliableFact落outbox→故障重试→重启→重放：system/producer/稳定eventId不变化，不借默认列改归属；映射配置变化亦不能改历史身份 |
| B1-R10 | OJ-IDENT-03、OJ-SESSION、TC-SYS | 首尾空格、空值、冲突alias、同事件重试；事实/sequence/projection/cache使用同canonical身份；历史规范化碰撞进入隔离不直接合并 |
| B1-R11 | OJ-SEC/OJ-METRIC、TC-QRY-09/10 | 无授权列表403+审计；授权内无数据200 NO_DATA；scope授撤及受控失败审计含目标/动作/结果；逐系统QLT/derived保留归属；已有集合汇总带applied_systems/计算口径，不平均比率/分位数。旧Alert/BusinessEvent无可靠归属时显式UNAVAILABLE，不返回全局旧数据或假零 |
| B1-R12a / L-8 | OJ-E2E、TC-QRY-09/TC-UI | 原五页面及洞察消费共享系统范围、逐行归属与producer链接；全集与显式收窄、切账号/系统/撤权、缓存/晚到响应、深链刷新/返回全部留真实平台浏览器证据，三视图保留 |
| B1-R12b / L-10 | OJ-SEC、共享AUTH-E2E-003/004/010 | 绝对路径干净库，独立viewerPage完成改密；记录其me/菜单/截图及请求，直接访问禁止路由/API；按真实权限逐项断言。仅已授权配置子项保留组名属观感，未授权项可达才权限缺陷 |
| 来源闭环 / L-6e | OJ-IDENT-02、OJ-SESSION、TC-REG | 本Demo真实请求→SessionEvent producer=mobile-ai-bank-agent→outbox/ACK→平台fact→mbank-demo授权查询；已属他系统映射拒覆盖；静态常量不足以回填旧unknown |

Studio SP-A解除前置需隔离依赖锁/解析清单、有效配置及启动/DB证据，不仅检查.env文件存在；SP-G核对按轨真实物理表。SP-A..H仍独立8点且本轮未跑，轨A mode0/缺会话键不进生产，原生Studio前端仍未获本期启动授权。

## 统计与准出

| 组 | 条数 | P0 | P1 |
|---|---:|---:|---:|
| OJ-BOM | 6 | 4 | 2 |
| OJ-IDENT | 6 | 4 | 2 |
| OJ-METRIC | 6 | 4 | 2 |
| OJ-TRACE | 6 | 4 | 2 |
| OJ-TOPO | 6 | 4 | 2 |
| OJ-SESSION | 6 | 4 | 2 |
| OJ-LOG | 6 | 4 | 2 |
| OJ-PY | 6 | 4 | 2 |
| OJ-JAVA | 8 | 6 | 2 |
| OJ-LIFE | 6 | 4 | 2 |
| OJ-STUDIO | 6 | 4 | 2 |
| OJ-SEC | 6 | 4 | 2 |
| OJ-INSIGHT | 6 | 4 | 2 |
| OJ-E2E | 8 | 6 | 2 |
| OJ-SINK | 6 | 4 | 2 |
| **合计** | **94** | **64** | **30** |

一期核心准出：除 OJ-STUDIO 6 条按二期范围明确未执行、未选择 W5B 时 OJ-SINK 6 条按可选能力明确未执行外，其余当期 P0 全绿；共享 T0 当期 P0 全绿；G-BOM/G-T0/G-QUERY/G-PY/G-JAVA/G-LIFE/G-UI 通过。声明支持 external sink 时，OJ-SINK 全部纳入且 G-SINK 通过；二期追加要求 OJ-STUDIO 全绿并重跑 OJ-TOPO/OJ-SEC/OJ-E2E 受影响项。

## 附录：L8～10落地验收子检查（本期必做；Task1后端已跑，UI等未执行）

固定夹具：系统A/B，producer P/Q均可归A、R归B，同sid/turn但A tokens=10、B=999，输入/用户/trace亦不同；目录未登记U；VIEWER零/单A/双授三账号与ADMIN，强制改密完成。任何逐行断言须先确认至少一条命中；测试凭据不入库。下表绑定既有组/ID，不新增正式ID、不独立计PASS。

| 子检查 | 绑定验收 | 操作与可执行断言 | 证据/层 |
|---|---|---|---|
| B1-L8-01 当前范围 | OJ-SEC、TC-QRY-09 | 单授A me仅返回A；未登记授权不返回U；零授为空；SUPER_ADMIN为目录全集。排序稳定、集合变更revision变化；me不泄漏全目录配置 | me HTTP、scope/目录DB、投影单测 |
| B1-L8-02 批量收窄与meta | OJ-METRIC、TC-QRY-09/10 | 单授A省略systemKey仍仅A；双授选A仅A，不见B的999值；显式B越权真实403，零授403+审计。旧body可用；includeMeta=true保留applied_systems，默认旧data不破 | 批量request/response、MetricQuery谓词与DB、client单测 |
| B1-L8-03 共享五页/洞察 | OJ-E2E、OJ-INSIGHT、TC-UI/TC-QRY-09 | 总览、指标、会话、Trace、日志、洞察均先查授权全集再选A。每个请求收窄、响应范围正确；会话/Trace/log行归属可辨，集合指标不冒充单域，WAITING不填0 | 独立viewerPage网络记录与各页DOM/截图；Ra洞察链先闭 |
| B1-L8-04 状态切换及竞态 | OJ-SEC/OJ-E2E、TC-QRY-10/TC-UI | 控制A请求晚到，切B/换账号/退出后不得显示A；授权撤A后清选中行/modal/snapshot/cache/badge，显示selection-required，不自动扩大全集；零授不发业务查询且提示授权缺失 | Context取消与generation单测、浏览器延迟响应及撤权操作 |
| B1-L8-05 范围一致性 | OJ-SEC、TC-QRY-09/10 | single A收到applied B或all收到超授权集合：拒渲染、刷新me一次，仍冲突受控报错；未知范围字段停查不复用旧账号；正常空结果与无授权不同 | client/Context负例及UI证据、request ID |
| B1-L8-06 深链及三视图 | OJ-IDENT-05/06、OJ-TRACE/OJ-TOPO、TC-UI | 同sid的A/P、A/Q、B/R点击及互跳都保三元组；刷新/后退/登录返回不丢query与obs basename；旧唯一命中canonical，授权多行409候选，无权404。树/瀑布保留；有图定义才验动态路径，无定义仍WAITING_SOURCE | 原平台浏览器URL/API/截图；恶意redirect安全单测 |
| B1-L9-01 受控兼容写 | OJ-IDENT-01/02、OJ-SESSION、TC-SEC | 单授诊断账号合法canonical请求202；旧flat缺材料400且sessions/turn/fact/inbox零变更；未登记400、归属不符409、他域403并审计。body改system不能自授 | LegacyBridge服务与真实HTTP、DB前后计数/内容 |
| B1-L9-02 复合身份与守恒 | OJ-IDENT-01/02、OJ-SESSION | A/P与A/Q与B/R同sid/turn分别写，A写不覆B；查各投影/turn身份与10/999值。重投同event200 DUPLICATE，无新增turn/tokens；故障后重试、重启再投同样守恒 | 事实/inbox/投影行对账、ACK及故障/重启日志 |
| B1-L9-03 并发冲突 | OJ-SESSION/OJ-IDENT、TC-REG | 两请求同producer/event并发仅一份事实，另回200重复，不500；不同event抢同sequence一个成功一个409；失败事务回滚外确认，投影无半写 | 并发集成测试、事务/DB、HTTP结果 |
| B1-L9-04 安全域与唯一写链 | OJ-SEC/OJ-SESSION、TC-SEC/TC-REG | machine token不能调用人类POST；人类cookie无ingest token不能调用events；合法人类诊断仍需CSRF。搜索无裸upsert调用；Demo Outbox事件channel/reroute/safeProjection和回放不退化 | Security HTTP、调用清点、Demo事件回归；共享token不代签生产producer认证 |
| B1-L10-01 修脚本/主体 | OJ-SEC、共享AUTH-E2E-003/004/010 | 绝对干净库，单授VIEWER独立context完成改密；附自己me与截图，确认真实user/role。已授权展示配置可见，不要求整个管理组不存在；每个检查独立报告 | viewerPage附件、角色契约测试、组断言修订diff |
| B1-L10-02 菜单和路由 | OJ-SEC/OJ-E2E、共享AUTH-E2E-003/004 | 固定白名单允许业务页与展示配置；告警规则、设置、指标字典管理、用户/角色、安全审计禁止。逐项检查菜单；直接URL/刷新/返回均拒绝且不发敏感请求；换管理员→viewer无旧项 | 真实DOM、route HTTP/UI、请求记录；不以产品filter生成期望 |
| B1-L10-03 API与零写 | OJ-SEC、共享AUTH-E2E-004 | 单授VIEWER直调未授权读/写API真实403，拒绝审计可归因、DB前后不变；允许展示配置读正常而写禁止；匿名401、管理员正例正常，CSRF仍有效 | HTTP/CSRF/审计/DB证据；零scope403不替代功能权限 |
| B1-L10-04 主体失效回归 | OJ-SEC、共享AUTH-E2E-010 | 新库/已有库角色定义一致；退出/换账号/角色撤销后旧会话与旧响应不可继续展示或写入。若实缺陷按72 N.10.3修相应层，同批复跑；仅脚本错也须真实重跑 | AUTH回归、AuthContext组件、viewerPage请求/截图 |

关闭规则：L8的01～06、L9的01～04、L10的01～04全闭且联合Ra/Rb门通过才允许相应整案签收；三者均不是直接延期项。浏览器与真实HTTP未执行时记NOT_RUN/BLOCKED及具体原因，不写PASS。正式ID94、共享T0135、SP8仍独立，以上子检查数量不加进正式统计。

第一包同ID补充断言：R01已COMPLETED后不再读账号表；R02补自身span token与缺producer时不借同sid大值；R04单边token趋势不冒充total、仅token证据不造调用/耗时、Tool UNSET不算成功、原业务过滤与新增scope共同落实。补充结果统一见第一包收口报告，不把多轮重叠定向次数相加或提升整案PASS。

R11/入口台账补充：AlertRule不是全纯配置；给四个运行态字段差异值，规则list/get/create/update响应均保留配置而不泄currentValue/lastEvaluatedAt/breachStartedAt，dataSourceStatus及reason显式不可用。调用后原实体/DB四字段不变，不能靠清数据库止泄漏；PromptVersion只含配置无业务统计的分类要给证据。

R02/Trace兼容补充：分别用无HTTP单L0、SERVER→L0夹具，非Graph结构投影不重复同一root；自身user/IO/input4/output3和列表总7仍正确，A/Q或B/P同sid的99不能借用。保留原父级/last-L0及三视图，不用换成HTTP夹具掩盖无HTTP真实缺陷。本包是最小重复追加修复，非树/图重构，不新增ID。

## 第一包独立审核补充子检查（同ID，不计新正式用例）

| 绑定整改/验收 | 必须复现的输入 | 断言与证据 |
|---|---|---|
| B1-R04/R11、OJ-METRIC | 实际SQL同窗A鲜/B旧、B无points、目录WAITING且有旧fact | 每个授权system状态完整，A不能洗白B；MetricQueryResult、Token/Agent及history/trend元数据均保状态；WAITING不消费事实。不能只测mock/helper |
| B1-R04/R11、OJ-METRIC | 空日、只有未评价session日及一个已评价日 | 满意度trend按有效评价分母；前两者rate=null且样本/状态可辨，真实评价正例不退化 |
| B1-R02、OJ-TRACE/OJ-IDENT | producer已登记但resource缺失、未登记或冲突；可信同源正例 | 不借session/turn；保自身span IO/token与原树；无HTTP单L0及SERVER→L0均4+3=7，不借同sid99 |
| B1-R02、OJ-SEC/OJ-TRACE | 首次返回授权A span，拟第二次返回新增B同traceId span | 详情复用授权快照，不第二次global SELECT，不泄B user/IO；用真实服务路径守卫，勿只mock输出 |

以上对应独立审核发现T1-F1～F4；执行状态由第一包报告与独立审核复核给出，未执行时不能按旧789回归签收。

同F1 Round2子检查：governed percent全非法→各系统NO_DATA而无假FRESH；部分非法→保其他系统状态、含有效旧点且最新非法的系统STALE；空结果归一化→授权系统映射完整且按真实状态更新。核主query/batch及真实SQL，不仅私有helper；不增正式ID，不以Round1的798全绿替代复验。

归一化另核完整map中的空FRESH→NO_DATA而原WAITING_*、STALE、NO_DATA保留，总状态采用已有strongest；无map旧合同不变。防止只保keys却把等待来源洗成NO_DATA。

Task1后端签收结果：本附录四项及F1尾端守卫均经有效RED→GREEN，最后35定向/805无排除full/真实HTTP和两轮限定复审Approved。L8-01 me后端、L8-02 batch后端及R01/R02/R04/R11相应子检查已完成，客户端includeMeta、共享Context/页面、Bridge/身份迁移/洞察及L10三层浏览器仍由后续包补测。完整正式ID不因这些子检查升级PASS，命令及证据见第一包收口报告。

## 附录：上游变更子检查（1003；不新增正式 ID）

承接《jiuwen七仓变更影响分析 1003.md》评审裁决（`00` R-51～R-53、`71 v2.4 §13` 第16号决策、`72 v1.20` OJD-52～55；测试方案 §12）。以下子检查附在既有用例证据包里，**不新增/不改 94/135/SP8 正式 ID 与基数**；任何子检查未通过不得整案 PASS。

| 子检查 | 绑定正式 ID | 操作与断言 | 证据/层 |
|---|---|---|---|
| 1003-JAVA-07a | OJ-JAVA-07 | 判据引用钉 `origin/930@308d7bbf` 实测（`OtelRail.java` 实例字段 `private TraceAgentSpan rootSpan`；OJD-52 显式挂账）。并发 ≥2 sibling、各 trace root 父子链互不交叉；禁止串行执行冒充；启用该单例须标记已知缺陷并给规避配置 | 并发集成 + 真实 HTTP；引用 `git show origin/930` 证据 |
| 1003-PY-PLANB | OJ-PY-01、OJ-PY-04 | 方案 B 探针：上游 dev-stable 官方 `openjiuwen/extensions/observability/otlp_codec.py`（`encode_span_to_otlp_json:53`）JSON 直发我方 `/v1/traces`，ingest/查询可读到即记探针证据；认证、部分失败、重试、三信号一致性未端到端证实前**不得切换默认**（方案 A 仍为默认） | 合成 fixture + L2/L3；探针结论不代签 OJ-PY 整案 |
| 1003-BOM-DRIFT | OJ-BOM-01、OJ-BOM-05 | BOM 生成器修复后：每次运行含 `ls-remote` 远端 tip，漂移输出 `DRIFTED`；SDK 判版双处（`pyproject.toml`=0.1.16 + 远端 tag=v0.1.19 同时记录并标注来源）；`agent-core-java@dev-jiuwen` 报出版本与交付基线 `.16/930` 披露一致 | L0；工具修复属 OJD-54，随 B1 后续包实施，修复前记 `BLOCKED_TOOL` |
| 1003-SP-BASE | SP-A～SP-H（检查点） | 一期探针基线仍钉 `agent-studio@develop@ba3826e`；BOM 增记 `studio-2.0-1030@c78f5e7b` 状态行（零 `trace_summary`、目录重构、原生 OTel；只跟踪不施工，触发重估条件见 OJD-53）；`00` R-42 分轨读法判据仅适用 0.1.x 低码线 | L7；探针独立记录，不代签 OJ-STUDIO |

基线注：Java 交付基线维持 `.1.3/.16/930`（`71 §13` 第14号决策不动）；四元组刷新值见 `00` R-52④。本附录与 B1 附录同样遵循"先建失败测试再修复"与证据分级，不得以文档登记代替执行。此处用章节与决策序号引用，避免账本工具把设计决策误识别为新增正式用例。

## 1004原生对账子检查（不增正式ID）

1. 预热Agent先启用Rail，原UI新会话完成回合后必须存在其source事件，不得以预热事件代签；另一Agent绑定时仍注册一次，回绑旧Agent不重复，await中切换目标不误记状态。
2. 原UI实际chat.final session对应outbox两事件，event_id集合与平台facts相同，全部15字段与可信system戳相符；start/complete同turn、sequence递增，事实2、session1、turn1，nullable字段不猜。
3. 真实consumer202后代理丢ACK回503；源端同event重试获duplicate200，attempt增加且SENT，事实/投影不增。不得用mock成功consumer或人工向ingest补写替代。
4. 同trace真实存在非空且父子有效，API归属及原Replay三元组、树/瀑布可见；无graph definition仍“无图定义”；原session日志API/UI可查，不注入合成日志补洞。
5. safe_projection为空明确缺正文；本机确定性模型、本机Collector、无交易请求不签业务receipt、生产身份或客户G-OTEL-1。缺项记录真实FAIL/BLOCKED，不削弱断言。

1004实跑补充：sink缺session/空白身份在事件和序列落库前拒绝；新增真实生命周期日志必须来自该持久事件、带真实span context，telemetry关闭不发、日志失败不阻断事实、重试不重复日志。native runner在任意source登记前核JDBC严格属于当次独立库。对应局部7/2及原生正常纵切片1/1结果见本轮对账报告；原树9/业务瀑布2不构成数量缺陷（HTTP/OTHER按现行合同过滤），root/model缺kind、projection空与缺数UI仍OPEN，不提升正式整案PASS。
