# openJiuwen 七仓 AI 业务可观测整合测试用例

| 项 | 值 |
|---|---|
| 版本 | v1.13（2026-09-29 新增 OJ-JAVA-07/08：并发父链与 I-13 装饰边界；专项基数 92→94） |
| 日期 | 2026-09-28 |
| 状态 | **Python current-JAR Trace/Replay 纵切片通过；Java develop current-JAR Trace list/detail API/browser slice 通过；Java Runtime `.16` concurrency demo 同业务 HTTP→Trace + SQLite SessionEvent outbox→Replay API/UI 纵切片通过（HTTP 200、4 spans、outbox SENT）；Java 扩展 367 tests/5 skipped + package BUILD SUCCESS；backend 无排除全量 652/652；OJ-LOG-02 repository 合同 3/3 与合成 OTLP→认证查询 API→现有 `/logs` UI E2E 1/1 通过。producer system attribution/intent unknown、Run View 无 graph definition、Agent turn 不是金融 receipt；94 条专项与共享 T0 仍未逐案验收** |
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
| OJ-IDENT-05 | 旧 sessionId deep link 唯一命中 | 兼容跳转到含复合身份的新链接 | P1 |
| OJ-IDENT-06 | 旧 sessionId 在两系统重复 | 返回冲突选择/409，不随机打开一条 | P1 |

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

| 检查点（非 OJ 用例 ID） | 后端轨 A 输入/步骤 | 必须断言与证据 |
|---|---|---|
| SP-A | 隔离 SQLite/Chroma 启动原版 Studio 后端；检查进程与端口 | 健康与版本明确；无 Studio 前端/`vite dev`/build 进程；记录资源峰值和失败日志 |
| SP-B | 用测试身份认证，经 multipart 文件 + `space_id` 导入修正后的无 LLM DSL（合同实测在 `workflows.py:607`：`file`/`space_id`/`validate_strict`，默认 false）；另试三种负例：未认证、缺 `space_id`、畸形 DSL 配 `validate_strict=true` | 正例返回 workflow/version，新 node ID 与 edges/refs 一致（导入会重生成节点 ID，故必须按导入响应回读，不得沿用导出件里的旧 ID）；三个负例各自被拒且错误可辨；严格校验不得静默放行畸形 DSL；JSON 结构自检不能代替导入成功 |
| SP-C | 轨 A 工作流的 `http` 节点只允许指向探针自建的**本地只读 fixture 服务**（回显固定 JSON，白名单 localhost 端口）。★2026-09-30 实测更正：`/api/bank/chat` **不是 agent-studio 的端点**（`agent-studio@ba3826e` 全仓 grep 零命中，Studio 侧只有 `/api/v1/*`），故探针不得假设它存在；若确需业务对话端点，须先在本行写清归属（我方观测平台 API 或本地 fixture），并把基址、端口与方法记入 `验收账本-sp.md` | 目标地址白名单仅 localhost 且只读；无真实转账或客户副作用、无密钥明文；错误 URL、超时、非 2xx 三类失败各自在 `trace_detail` 与 Studio 后端日志可辨；不得因 HTTP 200 推断交易成功或 receipt；未记基址即判 `NOT_RUN` |
| SP-D | 后端执行条件为真的输入 | fixture 收到一次合法只读请求；执行 trace/detail 含对应实际节点/边与终态，记录 run/trace/session 关联 |
| SP-E | 后端执行条件为假的输入 | 不触发真分支 HTTP；实际节点/边与 SP-D 区分，不能用“IF 节点存在”或 span 时间排序冒充实走路径 |
| SP-F | 建 evaluation task、启动 run、读取 result 并与 SP-D/SP-E 源 trace 对账 | result 与源 trace、workflow 版本稳定关联；随机/覆盖 trace ID 导致无法 join 则 FAIL，不用 pattern validator 的路由存在性代签 |
| SP-G | 只读查 `trace_summary/trace_detail` 的 mode/status、parent、正文截断标记/PII；**★并记录 sqlite 方言下 `studio-trace-v1` 的 schema fingerprint 基准** | 两次运行各有可追溯记录；mode=0 不进入生产指标；源侧截断显式记录，证据不泄露 PII；**★fingerprint 必须按数据库方言分基准（`trace_summary` 仅存在于 `backend/upgrade/mysql/` 两份迁移，sqlite 零命中、靠 `main.py:114/151` 硬编码 `create_all` 建表）⇒ 须确认 sqlite 环境【不因方言而误报 `SOURCE_SCHEMA_DRIFT`】；fingerprint 须把方言纳入 key，两方言列类型不同时不得判同一基准** （闭 `72 §D4` 陷阱②） |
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
