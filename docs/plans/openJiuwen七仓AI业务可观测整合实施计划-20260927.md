# openJiuwen 七仓 AI 业务可观测整合实施计划

| 项 | 值 |
|---|---|
| 版本 | v1.13（2026-09-29 专项基数 92→94：新增 OJ-JAVA-07 并发父链 / OJ-JAVA-08 I-13 承接；Java 可构建线裁决见 `72 §M OJD-27-R` 与 `docs/reviews/observability/上游缺陷-runtime-1.4与core-0.1.17签名不配套-20260929.md`） |
| 日期 | 2026-09-28 |
| 状态 | **持续施工；Python DeepAgent→当前 JAR Trace/Replay Chromium 3/3；Java develop 0.1.17 Workflow Trace list/detail 129ms 与 TOOL waterfall 已验；Java Runtime `.16` concurrency demo 真实业务请求 HTTP 200，同 session Trace（4 spans）+ SessionEvent Replay API/UI 各 1 条，结构树/瀑布可见、outbox SENT；agent-solution Java 扩展对齐 Runtime `.1.3`/Core `.16` 后 full 367 tests（5 skipped）与 package 通过；日志 H2 filter 3/3 + 合成 OTLP→authenticated API→现有 `/logs` UI E2E 1/1；后端当前无排除全量 652/652、硬门定向 164/164、Vitest 672/672；producer system attribution/intent unknown、Run View 无 graph definition；Finance Rail/SSE receipt、Studio 生产 DB/query/UI 接线及 94/133 逐案验收仍未完成** |
| 总体 Spec | `docs/specs/observability/design/71-openJiuwen七仓AI业务可观测整合-总体设计-0927.md` |
| 详细设计 | `docs/specs/observability/design/72-openJiuwen七仓AI业务可观测整合-开发详细设计-0927.md` |
| 测试 | `docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试方案-0927.md` + 同名测试用例 |

> 本计划把现有双框架计划中 OpenJiuwen 的工作收敛为一条可施工主线。LangChain/LangGraph 仍按 `57/58` 在下一期执行；本期只落实对它们有价值的共享预留，不提前建设其 adapter。

---

## 1. 交付策略

- **先证据、再底座、后 adapter、最后页面验收**。
- 平台前中后台尽量不动：采集/埋点/profile 承担主要适配；本地只做六项 P0 正确性修正。
- 每个阶段采用 RED → GREEN；上阶段硬门未过，不进入下一阶段。
- Studio **后端/API-only、无 LLM 轨 A 探针**纳入一期（W0a）；生产路线 A reader/查询/UI 仍排二期 W7，一期平台显示 `NOT_IMPLEMENTED`，不得借空值或 0 假装完成，也不得将后端探针算原生 Studio 前端 E2E。
- 上游 PR 与本地交付解耦：本地兼容先完成，上游标准化并行推进但不阻塞一期。
- Rail/SSE 不作为应用专用公共方案：公共施工单元是 Lifecycle Source、Terminal Outcome、Outcome Profile，finance/icbc 只是首批验收 Profile。
- Langfuse/Tempo 只按可选 Trace Sink 施工：先镜像、健康、脱敏和深链；本地保持权威，联邦查询不进入本计划。

---

## 2. 工作分解

### W0 · 基线与证据冻结（3–5 pd）

| 任务 | 产物 | 验收 |
|---|---|---|
| W0-1 七仓四元组刷新 | Compatibility BOM | repo/ref/commit/version/depth 齐全 |
| W0-2 schema/属性/指标快照 | source manifests | 可复跑生成，hash 入证据 |
| W0-3 21 指标 disposition | metric manifest | 21/21 唯一归类；错误映射 0 |
| W0-4 兼容矩阵 | flavor × version × profile | 未支持组合可读失败 |

硬门 `G-BOM`：四元组、schema hash、21/21 disposition 全齐；浅克隆边界显式记录。

### W0a · Studio 后端轨 A 探针（一期，与 W0 并行；工时待实测）

用户已确认锁 1 丙、锁 2 轨 A：只起原版 Studio 后端，不构建/启动 Studio 前端（含 `vite dev`）；经认证 API 导入无 LLM 的确定性 DSL，用本地隔离只读 fixture 跑条件真/假分支、评测及源 DB trace 同 ID 对账。导入需 multipart 文件与 `space_id`；现有 JSON 草案缺 `sessionId` 且转账草案不能连真实交易。八个 `SP-*` 检查点见专项测试用例第十一节，原始请求/响应、后端日志/DB/资源与失败证据一并保存。

硬门 `G-STUDIO-PROBE` 只准出后端探针 `BACKEND_PROBE_PASS/FAIL/BLOCKED`；不签 OJ-STUDIO 六条、画布 UI、生产 DB/查询/动态路径。W0a 工时不包含在下述既有 **101–149 pd** 估算中，待依赖安装和一次原生执行后校准，不默认为零。

### W1 · 共享 T0 收口（41–58 pd，一期）

沿用 `55/56` 当前一期口径，**不包含**已排二期的 Studio 生产路线 A 6–9 pd；W0a 为另列的一期后端探针：

- 多系统隔离与 `system_key` 五档判定；
- semantic mapping/profile 与准入台账；
- PII 档④、6 个工具同义键、62 键归档；
- 容量/单点失败/时钟异常；
- G-OTEL-1、P12/P13 接口预留。

硬门 `G-T0`：T0 专项 P0 全绿，G1/G2/G-OTEL-1 通过；未做项逐条标阻塞。

### W2 · 共享查询正确性（8–12 pd，一期）

| 任务 | 范围 |
|---|---|
| W2-1 semantic span kind | trace 列表、结构树、瀑布统一归一 |
| W2-2 复合会话身份 | materializer、repository、API、deep link |
| W2-3 日志过滤 | system/user/session/trace predicate |
| W2-4 topology 查询 | `GraphTopologyPort/Store` 接入 trace detail |
| W2-5 API 系统隔离 | trace/session/log 与 metric 行为一致 |
| W2-6 掩码配置单源 | 多 Collector 配置与 Java/Studio 策略同源 |

硬门 `G-QUERY`：构造跨系统同 session/trace/log 样本，零串数；OpenJiuwen agent/tool span 可从列表进入三视图。

### W3 · Python 高码 OJ-PY（18–26 pd，一期）

- `bank_obs` 扩展包与 provider/rail 接入；
- Python flavor profile；
- Session/业务结果可靠事件；
- trajectory/context 可靠事实出口；
- audit logs 关联；
- 对方 e2e 21 指标清单与我方 disposition 双端对账。

硬门 `G-PY`：一次真实/确定性业务流在五页面可关联；回放与终态不受 trace sampling 影响。

### W4 · Java develop OJ-JAVA（12–18 pd，一期）

- OTel extension + Spring 装配；
- Java profile、会话/轮次/usage alias；
- usage 去重、内容策略、运维指标分域；
- Python/Java canonical contract 对账。

硬门 `G-JAVA`：同语义 fixture 的 Python/Java 查询结果等价；无 usage 双计。

### W5 · 公共 Lifecycle/Terminal 能力 OJ-LIFE（14–22 pd，一期）

- 框架无关 `LifecycleSourceAdapter`、`TerminalOutcomeAdapter`、`OutcomeProfile` 与 `ContextCarrierPort`；
- finance `AgentRail` 与 icbc SSE/receipt 作为首批 source/outcome Profile；
- trace context 传播与业务 receipt 对账；
- runtime-java 入站字段治理沉淀为通用 terminal adapter 安全合同；
- 第二组 callback + MQ/receipt fixture，证明公共模块不依赖 finance/icbc 类型；
- 凭据/IP 配置卫生门。

硬门 `G-LIFE`：公共模块零 finance/icbc DTO 依赖；最终 receipt/terminal、lifecycle、会话事实三方一致；失败与重试可解释；第二组 fixture 无需修改 canonical contract。

### W5B · 可选 Langfuse/Tempo Trace Sink（6–10 pd，可选一期增强）

- Collector fan-out：本地权威 exporter + Tempo + Langfuse OTLP/HTTP；
- `ExternalTraceSinkRegistry`、版本化 `TraceSinkProjection`、Secret 引用；
- 独立 queue/retry/circuit breaker、投递台账、backlog/drop/last-success；
- fan-out 前 PII 治理与租户/system allowlist；
- Provider 状态、采样/保留提示与外部深链；
- 不建设联邦查询，不把 Tempo metrics-generator/Langfuse score 自动并入 governed metrics。

硬门 `G-SINK`：关闭时零外部调用；外部故障时本地摄入/查询完整；外发无明文 PII/secret；属性版本漂移能停单 sink 并留台账。未选择本增强时逐项记 `未执行-可选能力未启用`，不计入一期核心通过率。

### W6 · 前端复用验收（5–8 pd，一期）

不新建页面，只补：

- capability status/reason/evidence；
- 系统过滤与复合 deep link；
- 结构树未知类型、瀑布排除原因、路径图真值/降级；
- 指标/低码缺失状态；
- AI 洞察 evidence readiness。
- external sink Provider/健康/深链（仅 W5B 启用时显示；关闭时不占据主流程）。

硬门 `G-UI`：既有五页面真实浏览器 E2E；旧手机银行流程回归不退化。

### W7 · Studio 路线 A（6–9 pd + 测试，二期）

- schema fingerprint 与游标读取；
- summary/detail 原子投影；
- `mode==1`、status 分类；
- 第二 ingest 通道独立 PII 测试；
- component/source/loop 拓扑投影。

硬门 `G-STUDIO`：TC-MODE、TC-LCSEC 与本专项 OJ-STUDIO/OJ-TOPO 全绿。未开工前不计一期完成率。

### W8 · AI 洞察 OpenJiuwen 证据面（10–16 pd，可与 W5 后半并行）

- governed metric snapshot；
- trajectory/context/audit/business evidence ports；
- quality flags 与 evidence gate；
- 规则先行 + LLM 白名单解释 + rule-only fallback；
- audit hash 与只读边界。

硬门 `G-INSIGHT`：缺证据不下业务结论；模型不可用仍返回规则结果；0 次业务写操作。

---

## 3. 依赖与关键路径

```text
W0 → W1 → W2 → W3 ─┬→ W4 → W5 → W6
                    ├────────→ W5B（可选）→ W6
                    └────────→ W8
W1 + W2 ─────────────────────→ W7 (Phase 2)
W0 ──────────────────────────→ W0a (Phase 1 backend-only probe)
```

- W0/W1 是所有路线前置。
- W3 与 W4 的 fixture/契约可并行准备，但集成须等 W2。
- W5 依赖 W4 的 Java contract，不依赖 Studio。
- W5B 依赖 W1 的统一脱敏/身份合同和 W2 的 canonical trace，不依赖 W5 的金融 Profile。
- W8 至少需要 W3 的可靠事实与合法 metric disposition。

---

## 4. 里程碑与估算

| 里程碑 | 包含 | 估算 |
|---|---|---|
| M0 可施工基线 | W0 | 3–5 pd |
| M0a Studio 后端轨 A 证据 | W0a + G-STUDIO-PROBE | 工时待实测；不计原生 UI/生产准出 |
| M1 共享底座可接入 | W1+W2 | 49–70 pd |
| M2 Python 高码可演示 | W3 | 18–26 pd |
| M3 Java + 公共生命周期/终态能力完成 | W4+W5 | 26–40 pd |
| M4 一期产品验收 | W6 + 一期全量回归 | 5–8 pd + 测试执行 |
| M4B 第三方 Trace 镜像（可选） | W5B + OJ-SINK | 6–10 pd + 条件测试执行 |
| M5 低码二期 | W7 | 6–9 pd + 测试执行 |
| M6 洞察增强 | W8 | 10–16 pd |

一期核心工程原估算（**不含新增 W0a 探针**、独立测试执行与环境等待）：**101–149 pd**；选择 W5B 后增加 **6–10 pd**，即 **107–159 pd**。W0a 待一次后端安装/执行测量后另报增量，不能不计成本也不能直接套用二期 W7 的 6–9 pd。其中 W1 是共享 T0，不能再次计入其他框架预算。估算为设计级区间，W0 BOM 刷新和 RED 用例落地后再形成承诺值。

---

## 5. 本地与上游工作流

### 5.1 本地必须完成

- canonical lifecycle/terminal SPI、adapter/profile/reliable fact client；
- 六项 P0 查询/隔离修正；
- 目录 disposition、拒收台账、PII、状态模型；
- 五页面复用与 E2E；
- AI 洞察 evidence contract。
- 选择 W5B 时的 external sink registry/projection/ledger/deep-link 与故障隔离。

### 5.2 建议上游共建

- Python/Java 统一 semconv、会话/turn/usage alias 双写与版本声明；
- Studio 稳定 trace export API/CDC 与 logs；
- exporter health/drop counters、文档化 signal matrix；
- Rail/callback 等生命周期 source adapter 与稳定 schema/version；业务 Outcome Profile 仍由业务应用维护；
- 无秘密配置样例、默认安全部署。

上游贡献必须带独立用例和兼容期；本地不得删除旧 alias 直到支持窗口结束。

---

## 6. 测试与证据计划

| 层 | 套件 | 要求 |
|---|---|---|
| 共享治理 | T0 133 条/16 组 | 当期 P0 全绿 |
| OpenJiuwen 七仓 | 新专项 94 条/15 组，另有 Studio W0a 八个前置检查点 | 一期 OJ-STUDIO 六条仍属二期生产范围，W0a 单独判 `BACKEND_PROBE_*`；未选择 W5B 时 OJ-SINK 记未执行，均不冒充正式 PASS |
| 旧系统回归 | 既有 backend/frontend/E2E | 无退化 |
| 真实环境 | G-OTEL、Python、Java、Finance | 记录配置、commit、trace/session、截图与报告 |

每阶段报告写入 `docs/tests/observability/`；原始输出进 `tmp/test/`，精选证据再提升入库。无输出不能判通过，必须记录 exit code、测试总数和产物路径。

---

## 7. 发布与回滚

1. 所有 schema/profile 先影子校验；
2. adapter 按 system/flavor feature flag 灰度；
3. query 修正以兼容响应字段上线；
4. 发现串数、PII、语义错配立即关闭对应 flavor ingest，不关闭整个平台；
5. 回滚后保留 rejection/quarantine 与原始证据；
6. 不删除历史表、不重算旧指标，除非另有经批准的数据修复方案。

---

## 8. 开工前批准清单

- [x] `71/72` 与本计划通过主人评审；
- [x] 明确收到“按照方案，启动开发、测试和E2E验证”；
- [x] 当前脏工作树的归属与施工基线已复核；保留所有不相关在途改动；
- [ ] W0 BOM 刷新完成；
- [ ] T0 在途实现/测试状态核定（当前工作树无排除 backend 652/652 BUILD SUCCESS，另有单位换算/指标对账定向 31/31、时钟偏移/拒收定向 16/16、frontend full 672/672 与 skew UI 定向 17/17；共享 T0 133 条仍未逐案签核，TC-KEY/T0 F-5 判据已按 `00` R-10 修订）；
- [ ] RBAC/G-SEC 对系统切换与 API 影响已闭环；
- [x] 一期按 `71/72` 包含 W8 AI 洞察 evidence contract；
- [ ] 是否选择 W5B Langfuse/Tempo 可选 Trace Sink，以及部署形态/Secret/数据出域边界；

### 8.1 2026-09-28 施工与验收快照

| 工作包 | 当前证据 | 未关闭门 / 后续条件 | 状态 |
|---|---|---|---|
| W0 七仓 BOM | 七仓读取与 Python/Studio compileall、Java 源码 compile/test-compile 已执行；BOM generator 5/5；四元组 JSON/Markdown 已生成 | `agent-runtime`、`agent-studio` 无 root version，5 个 shallow repo 仅有有限历史；BOM 标 `INCOMPLETE/EVIDENCE_INSUFFICIENT`，G-BOM 未过 | 部分通过 |
| W1/W2 共享底座 | 日志 user/session repository predicate 3/3（全部登记 alias）+ 合成 OTLP→认证 query API→现有 `/logs` UI E2E 1/1；当前 backend 无排除全量 652/652 BUILD SUCCESS；补充 metric mapping/unit 套件 31/31、skew/governance/rejection 套件 16/16；前端 Vitest 79 files/672 tests 与 skew UI 定向 17/17；此前 T0 硬门合同定向 48/48；Trace candidate/duration 与 log predicate RED→GREEN | T0 133/133 逐案、TC-CODE/KEY/SKEW 的逐 ID 证据、G-OTEL-1 和跨系统权限 E2E 未齐；OJ-LOG-01 系统 ACL 无服务端用户可见集合；指标旧 KEY-09 判据已按 `00` R-10 修订 | 未准出 |
| W3 Python 高码 | 当前 JAR r7 下 Jiuwen `create_deep_agent` + tool 真实业务切片 1/1；两个 lifecycle event、5 spans、`1250 units` 均到平台；随后 Chromium 3/3，Trace/Replay 页面可见同 session/trace | 五页面 log/metric/insight 同业务往返、完整 21 指标对账与客户 Collector G-OTEL-1 未验 | Trace/Replay 纵切片通过；整组未准出 |
| W4 Java develop + Runtime 锁定版纵切片 | `agent-core-java` compile + OTel tests；Runtime 按 POM 精确 `.16`/branch `930` 完成 reactor compile/test-compile，并从源码构建 `.1.3` concurrency demo；`agent-solution` AgentCore 扩展对齐 `.16/.1.3`，full 367 tests/5 skipped、package BUILD SUCCESS；真实 HTTP 请求 200、同一 Runtime session→当前 JAR Trace/Replay API 及浏览器 1/1，Trace 4 spans、树/瀑布保留、outbox SENT；develop `.17` Workflow Trace list/detail 129ms、4-span/TOOL waterfall 证据继续保留 | 本地当前 backend 无排除全量 652/652。仍缺 producer system registration/身份归属、Runtime Trace 与 Replay 同一业务的正式 profile attribution、graph definition；Agent turn 不是业务 receipt；未完成 OJ-JAVA/OJ-E2E 全组准出 | `.16` 服务纵切片通过但相关专项 case 为局部证据；Finance receipt/94 条仍开放 |
| W5 ReliableFact / Lifecycle | JDBC durable outbox 3/3 + scheduler retry 集成通过；Python SQLite outbox restart/retry 合同通过 | Finance Rail + `icbc_shanghai` SSE/receipt 业务 producer 与终态查询 transport 未接，不能宣称交易终态可靠链完成 | 部分通过 |
| W6 页面复用 | Python 当前 JAR Chromium 3/3；Java develop core Workflow Trace list/detail 浏览器切片；agent-solution Java SessionEvent 回放对话框显示无正文的终态（105ms）；合成日志 OTLP→认证查询 API→现有 `/logs` UI 1/1 | Java develop Workflow trace 与 candidate SessionEvent 测试非同一个 Runtime `.16` 业务 run；运行视图缺 graph definition；总览/指标/日志/AI 洞察五页面同 Jiuwen 业务往返、窄屏与双系统权限隔离仍未完成；T0 UI 6 条也未逐项签核 | 局部 Trace/Replay/Logs 切片通过；整组未准出 |
| W7 Studio 路线 A（二期） | `JdbcStudioTraceSource` + projector + `JdbcStudioProjectionStore` H2 fixtures 15/15，覆盖 cursor/mode/mask/detail retry/topology/status/restart/persistence | 当前无 Studio MySQL listener 或本地 Studio DB 文件；无真实只读连接、reader schedule/漂移告警及查询/UI 接线；Studio 前端不需改字段，本轮未修改 | 本地合同完成，生产阶段未完成 |
| W8 AI 洞察 | 既有 governed insight 回归包含在 Maven/Vitest 全量绿灯 | OpenJiuwen trajectory/context evidence adapter、对应 finding 引用和全链 E2E 尚未施工验收 | 未准出 |
| OpenJiuwen 94 / T0 133 | 实测专项 94/15（P0 64/P1 30；0928 基线为 92/62，因 0929 新增 `OJ-JAVA-07/08` 上修）、T0 133/16（P0 82/P1 50/P2 1） | 自动化/合同切片已更新，但均未逐案签核；详见最新报告含 T0 16 组缺口表 | 未准出 |

---

## 9. 问题处理及跟踪记录

| ID | 事项 | 处理 | 状态 |
|---|---|---|---|
| OJP-1 | 旧双框架计划估算与七仓范围不完全一致 | 本计划成为 OpenJiuwen 主计划；旧计划保留跨框架顺序参考 | 已处理 |
| OJP-2 | Studio 技术可行但生产接入期次已排后；一期是否做原生探针曾待裁决 | 用户确认 W0a 后端/API-only 无 LLM 轨 A 纳一期，W7 生产仍二期；一期平台状态不得假亮 | 2026-09-29 已裁决，探针待执行 |
| OJP-3 | AI 洞察仍在开发 | 只增加 evidence contract，不绕过当前 governed read 架构 | 已处理 |
| OJP-4 | 生产代码存在在途修改 | 已按授权施工并保留此前用户脏改；未 `git add/commit/push`；后续变更继续按目标文件收敛 | 持续检查 |
| OJP-5 | Rail+SSE 原写法绑定 finance/icbc | 提升为 Lifecycle Source + Terminal Outcome + Outcome Profile；两应用仅作首批验证 | 已处理 |
| OJP-6 | Langfuse/Tempo 并行支持的范围不清 | 定为可选 W5B：镜像/健康/深链；本地权威、联邦查询不入本计划 | 已处理 |
| OJP-7 | Runtime Java 本地依赖缺少 `agent-core-java:0.1.16`，当前 core checkout 是 `0.1.17` | 核对 Runtime POM 的 branch `930` 声明，从 GitCode 临时 clone 精确 branch/commit 并本地安装 `.16`；`.17` 替代探针因真实 API 差异失败。随后从 Runtime `.1.3`/Core `.16` 源码构建 demo 并对齐 agent-solution 扩展依赖 | `.16` compile/test-compile 与真实 Runtime service Trace/Replay 纵切片均通过；完整 OJ-JAVA 与业务 receipt 仍未验收 |
| OJP-8 | Studio JDBC source 已有测试实现但文档仍称 contract 待施工 | 增 `JdbcStudioTraceSource`、严格 `conversation_id` alias、projector 与 `JdbcStudioProjectionStore`；H2 schema/mode/mask/retry/cursor/restart 合同 15/15；不修改上游 UI | 本地合同切片完成，生产接入未完成 |
| OJP-9 | Windows 组合运行曾因 commit/paging 限额、Node heap 与测试 JVM Metaspace 过低使页面阶段失败 | 以 r7 将 Python→backend 先运行、再启动 Vite/Chromium；Playwright Node heap 256 MB、测试 JVM `Xmx256m/MaxMetaspace256m`，均仅对子进程生效，不改产品配置 | 当前 JAR Chromium 3/3 通过；旧失败保留为历史诊断，不再作为当前 UI 阻塞 |
| OJP-10 | 是否需要改 OpenJiuwen 七仓前端以完成当前适配 | Java develop session identity 已由 `session.id` dual-write 进入平台；当前 Replay 空列表原因是本 harness 未产生 lifecycle `SessionEvent`，不是前端字段；动态图缺 graph definition 也是缺源。Studio 上游 frontend build 仍因无 `node_modules` 未执行 | 无证据要求改 Jiuwen 上游前端。本地仅有 Trace Run View 状态文案改进提案（见 OJP-13/OJD-37），用户批准前不改本地 UI |
| OJP-11 | Java candidate query 会漏掉按 canonical semantics 归一的 Workflow trace，且列表曾只按 tool 子 span 计时 | Trace candidate SQL 改为治理 semantic keys 预筛，不依赖私有 invoke ID；列表耗时按 HTTP→L0→generic parentless root→business envelope 回退；加 list/detail duration regression | RED→GREEN；目标集 10/10、fresh backend 644/644；current-JAR API + Playwright browser 均为 1 条/129ms；完整专项仍未准出 |
| OJP-12 | Java `session.id` span 可关联 Trace，但当前 develop core Workflow harness 在 Replay 查询为 0 | 保留原结论仅针对 develop Workflow harness：它不发送 lifecycle SessionEvent，不从 spans 合成对话。Runtime `.16` concurrency demo 已通过 opt-in handler decorator 同步发 spans 与可靠终态 event 并显示 Replay | `.16` 同业务 Trace/Replay 局部接线已通过；producer system attribution 与完整业务事实/receipt 仍开放；非 UI 字段缺失，也不要求修改 Jiuwen 前端 |
| OJP-13 | Java Trace Run View 因无 graph definition 只显示“无图定义”，没有明确缺源状态 | 计划本地修改 `observability/frontend/src/components/trace-detail/GraphExecutionView.jsx` 与 `TraceSemanticViews.test.jsx`，显示 `WAITING_SOURCE · 上游未提供图定义`、保留瀑布/结构树且不推断路径 | 已用当前 JAR 浏览器确认；改动原因/文件已记录，等待用户对本地 UI 文案变更明确批准；当前未修改代码 |
| OJP-14 | Java source SessionEvent 接入存在 adapter 版本与业务语义边界 | producer 默认关闭；可选 query/stream handler 仅记录 Agent turn `COMPLETED/FAILED` 与时长/trace ID，通过 SQLite 持久队列发至 SessionEvent endpoint；金融交易终态仍必须接公共 TerminalOutcomeAdapter/receipt，且 producer 必须登记 system attribution | 已对齐 Runtime `.1.3`/Core `.16` 并在实际服务完成 HTTP→Trace/Outbox→Replay UI 切片；扩展 367 tests/5 skipped。system attribution 与金融 receipt 仍开放 |
| OJP-15 | 日志查询收到 `userId/sessionId` 却未进入 repository predicate；systemKey 过滤还缺服务端 system-scope ACL | 为用户/会话属性别名增加 H2 RED→GREEN 精确数据库谓词与 `applied_filters` 回显，且明确其不是授权；用合成 OTLP 补 authenticated query API→现有 `/logs` UI 交集 E2E；system-scope 必须后续由服务端用户可见系统集合授权，不能接受客户端参数自授 | OJ-LOG-02 H2 3/3 + API/UI E2E 1/1；当前工作树无排除 backend 652/652。真实 Jiuwen 同业务日志 E2E、OJ-LOG-01 与服务端授权集合设计仍开放；不改 Jiuwen 前端 |
| OJP-16 | Runtime `.16` 应用显式构造默认 `JiuwenCoreAgentHandler`，扩展的缺省 bean 条件无法观测到这个 handler；直接替换又可能破坏 Agent 或用户子类 | Runtime 公开只读 `getAgent()`；agent-solution 增 opt-in 精确类 `BeanPostProcessor`，同一 Agent 实例交给 OTel decorator，custom subclass 原样通过；测试锁定对象 identity 和 subclass 不包裹 | Runtime `.16` 真服务 HTTP→Trace/SQLite outbox→Replay API/UI 通过；4-span 树/瀑布存在，outbox SENT；graph definition、producer system registration/identity、金融 receipt 与 94 条专项逐案验收仍开放；无 Jiuwen 前端改动 |
