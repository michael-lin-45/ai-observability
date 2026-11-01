# openJiuwen 七仓 AI 业务可观测整合总体设计

1018 P-161方向及补正已确认，接口草案审阅中、现在不开工：以79-P161合同/接口子件及原26子用例为准。Runtime中立生命周期、根owner记一次、叶子不建Outbox；1.1拒收/隔离/等待不增UNKNOWN sessions，精确64hex及规范化内容冲突409。取消复用原1.0 SESSION_CANCELLED与原TYPE_CANCEL，不扩1.1取消；等待outcomeReason显式WAITING_USER。未来干净已提交树及新独立缓存/制品，原运行闭包/WIP不动。不借图/receipt、不改ACL/指标/Core。26专项全NOT_RUN不入94，正式73/3/17/1和SCT-04/05/06三FAIL保持；下方待方向批复为历史。

**1018末次现行（覆盖下方阶段快照）**：银行94=73 PASS/3 FAIL/17 NOT_RUN/1 SKIP，本批累计关闭11案；CAR-13最终最小环境档A原Java/原手机UI/平台11项对账通过，与真实qwen3.7-flash档B分别冻结，不互代模型效果。P-165/166尾注去重、fixture环境与失败回收三项局部意见已独立复核关闭；UI最终135/18文件、build2.21s，源561/82 XML及五跳过范围保持。39精选零命中。CAR-11完整升级、EVT-05、P-161及整包独立审核仍未完成；下方72/134/133及“末次A待验”等只对应此前节点，保库和79/80/229分账不变。详本批修复报告。

**1018末次现行**：银行94=72 PASS/3 FAIL/18 NOT_RUN/1 SKIP，本批新增10案。79 P-163最终源561/82 XML/0F0E5skip，L2闭包原生有采样11/11与零采样三轮及页面已核；原手机UI133/build、真实候选点选续接通过。EVT-13 fresh owned6/6、52 WAITING全集和RUN-004正控制/恢复读回已签。五跳过是上游外部集成门，不当完成；P-161通用等待合同待批准，CAR-11完整升级、EVT-05及整包独立审核仍未闭。以下70/71、559/132、原生待验均历史，详本批修复报告；79/80/229分账不变。

1018银行续包当前：按79 P-155至P-160及本批修复报告，94=70/3/20/1，本批新增8案。可靠事实唯一终态30轮、原手机UI正负整链、日志与零采样三轮及页面已核；源完整OTel WIP最终fresh559/82 XML/0F0E5skip。新P-160源卡追问UI修复完整132/build通过，真实点击续接仍在验，EVT-05不预签。银行/80/229分账和真实图/receipt要求不变，下方62或61等为历史。

**1018兼容线现行（报告§9、79 P-149至P-153）**：用户已选兼容提交优先；正式源整体换c2b801fac、130源/82版权/二次SHA与七仓守恒。源边界修复owned全新构建91/17 XML；原bank42/1F保留，测试判据补正后44/11 XML、11模块构建绿，原生黑盒profile仍未跑。新3旧+1指纹与成品守门、预检24/15及实际运行5门通过。原手机UI抓到结构化错误冒COMPLETE，17组先红后绿并真实错误腿通过；模型两路直连均403 insufficient_quota，成功业务未过，Replay completed与Trace ERROR反例仍需F源修。累计94=62 PASS/5 FAIL/26 NOT_RUN/1 SKIP，不是c2b62案全部复验；共享历史保留、只新增真实失败观测，229/80及独立审核不变。下方版本待定/6cdf现行/源边界未修均为较早节点。

1018银行专项增量：平台原生OTLP/protobuf六别名已完成实现与owned官方SDK/SQL/鉴权/边界验证，默认fresh1333/235 XML、协议67/原生16，661输入冻结；平台前端995/build、原手机UI及owned页面合批通过。79银行94行现61 PASS/5 FAIL/27 NOT_RUN/1 SKIP，新增19 PASS；SEC-12三路姓名正控制仍缺。Collector JSON仍为业务默认，不能把平台接收器可用泛化成七仓业务都已原生直连；共享旧进程未部署，229/80不变。详79 P-130～P-143、1018施工报告§7及00；下方“PROTO整组未实现/仍待fresh”仅历史。

1018传输能力施工补注：79银行专项已在共用backend新增OTLP/HTTP protobuf六入口、官方消息解码及原生响应，解码后仍汇入原NormalizedOtlpIngest。故下文“当前只收JSON”须按实现前历史阅读；Collector JSON既有交付路径继续保留，并未因此自动切默认或签所有载体。安全读取真实补测抓到Future线程未释放，现改Servlet异步非阻塞边界（79 P-137）；原生/fresh整批通过前，不称protobuf已交付。新事件写前PII治理及结构值/事件属性补齐同属既有通道，不新增可靠事实来源、图定义或业务receipt。银行94、80专项、229总账分开签。

**副题**：契约中枢 + 遥测/可靠事实双平面 · 复用既有五大功能 · 采集侧优先适配

1009实施状态补充（不变更v2.4总体架构）：以00 R-85、72 v1.29 N.28与[Java日志最终报告](../../../tests/observability/jiuwen-java-native-logs-20261009.md)限定更新旧执行快照。当前java-jiuwen系统及java-jiuwen-e2e producer已登记；可信终端用户未知不补造，Java无上游图定义不按span顺序猜路径。执行边界日志源端opt-in独立有界SDK→实际Collector→平台现有日志API/UI/ACL已验，未改平台生产代码；日志不是可靠Outbox。新原入口6/6/sample0 1/1、四模块SHA与同页撤权证明只签该切片，不签全量应用日志/原生并行/生产或229整案。正式55/150/24及SP8后端不变，后续逐ID、目录/RAG与外部门按剩余清单。

| 项 | 值 |
|---|---|
| 文档类型 | 正式总体方案 Spec |
| 版本 | v2.4（2026-10-03 上游七仓变更影响评审：新增 ★1003 基线变动注、**§3.7 可抄清单**与 **§13 OJ-DD-16 五项裁决**；§0 前置"上游能力补充注"第一 bullet 补 OTLP JSON 方案 A/B 二选一。v2.3 = §13 追加 **OJ-DD-15**（空 `systemKey` 按 API 类型二分，替代首版一刀切默认拒绝）与 **OJ-DD-14 追认定案**（继续钉 `.16/930`）；权威与契约落点见 `00` R-41 / `00 §3` I-14 / `55 §6` v1.2 / `72 §F4` v1.16。v2.2 = Studio 一期范围追认 + `OJ-DD-10/11/12` 落地 + `§3.6` 数据面口径统一） |
| 编制日期 | 2026-09-28 |
| 状态 | **已获施工授权；Python Trace/Replay、Java develop Trace list/detail 与 Java Runtime `.16` 同业务 Trace + SessionEvent Replay 均有本地证据；Runtime `.16` 服务请求返回 200，同一 session 的 Trace（4 spans）和 Replay 各 1 条，树/瀑布可见，SQLite outbox SENT。Runtime handler 通过 opt-in 精确类装饰保持同一 Agent，自定义子类不包裹。source system 尚未登记、身份 unknown；Run View 仍无 graph definition，不代表金融 receipt；可靠事件重试/重启单测及 Studio H2 reader/projector 合同有证据；94 条专项与共享 T0 135 条仍未逐案准出** |
| 事实基线 | `70-openJiuwen可观测取证总集-0927.md` |
| 效果裁决 | `60-四核心功能跨框架落地可行性-总体设计-0922.md` v1.3 |
| 共享底座 | `55`（总体）+ `56`（详设）+ T0 135 条/16 组用例 |
| 配套详设 | `72-openJiuwen七仓AI业务可观测整合-开发详细设计-0927.md` |

> 本文整合并上修 `51`/`52`/`59`。三份旧文档继续保留为 Python 高码路线的历史设计与证据索引；从本文件登记后，**OpenJiuwen 七仓的范围、目标架构、能力归属、分期和验收以本文为准**。具体代码落点以 `72` 为准；共享 T0 契约仍以 `55`/`56` 为准，不在本文复制第二份 schema 真值。

> **施工进度注（2026-09-28，v1.7）**：指标 profile/disposition、Python 可安装适配包、公共 Lifecycle/Terminal SPI 与 durable outbox、Studio Phase-2 H2 reader/projector 合同均有本地测试证据。`agent-core-java@develop` 0.1.17 Workflow 经隔离 Collector 写入当前平台 JAR，按 `session.id` 查询到 1 条 Trace；浏览器列表与详情均显示 129ms，4-span 结构树及 `component.tool` 瀑布可见。Trace 候选与 governed semantic-kind 对齐；缺 HTTP/L0 根时列表耗时回退到通用 parentless root，当前完整 backend 644/644。这个 core Workflow harness 没有发布 lifecycle `SessionEvent`，因此 Java 会话回放列表为 0；没有 graph definition，运行视图显示“无图定义”且不从 span 顺序推断动态图。该 harness 不代表 `agent-runtime-java` 锁定的 0.1.16 业务服务 E2E（后者仅 compile/test-compile），也不是真实银行交易。Finance Rail/SSE 真实终态、Studio 生产 DB/查询接线、五页面同业务往返和 94/T0 逐案验收仍未完成。

> **施工进度注（2026-09-28，v1.9）**：Java Runtime `.1.3` 按其 POM 锁定的 Core `.16` 源码构建并启动 concurrency demo；同一真实业务请求经 HTTP 成功，Collector→当前平台 JAR Trace 查询与 SessionEvent Replay API/UI 均各 1 条。Trace 4 spans 的结构树与瀑布保留；SQLite outbox 事件 SENT，未保存 prompt/response。`agent-solution` 扩展依赖线对齐 Runtime `.1.3`/Core `.16` 后，扩展全量 367 tests（0 failure/error、5 skipped）与 package 通过；本地后端无排除全量 652/652。此前 Java develop Workflow harness 不发 SessionEvent 及无图定义的结论仍仅描述该 harness；当前 Runtime `.16` Run View 同样因没有 graph definition 显示“无图定义”，不从 span 顺序推断动态图。producer 的 system attribution/user/intent 仍 unknown，Agent turn 不等于金融 receipt。未修改 Jiuwen 上游前端；94 条专项、共享 T0 135 条、Finance Rail/SSE receipt 与 Studio 生产 DB/query/UI 仍未逐案或生产验收。

> **★ 上游基线变动注（2026-09-29，seven-repo tip 实测）**：本轮对七仓全部 `git fetch`，实测如下（**上游为小时级重写，`jiuwenswarm@dev-stable` 存在 force-push，任何"落后 N 提交"式判据均不可用**）：
>
> | 仓 | 我方工作树 HEAD | 本轮实测远端 tip | 变化 |
> |---|---|---|---|
> | `openjiuwen-agent-core` | `c7e844b`（dev-stable） | `9fd0a6f`（dev-stable） | 远端领先，**未合并** |
> | `agent-runtime` | `c115498`（develop） | `79f618f`（develop） | 远端领先，**未合并** |
> | `jiuwenswarm` | `f38d72ba1`（dev-stable） | `13178e69`（dev-stable） | **force-push**，非快进 |
> | `agent-core-java` | `f9fc2689`（dev-jiuwen，含我方补丁） | `9f5bbb41`（develop） | **远端新增 1 提交**（6 文件 +106/-12，ReActAgent/DeepAgent 额外参数透传） |
> | `agent-runtime-java` | `2e8be0d5`（dev-jiuwen） | `5a938ce6`（develop） | **远端新增 2 提交**：`刷新至0.1.4版本` ⇒ **`<revision>0.1.3→0.1.4`、`agent-core.version 0.1.16→0.1.17`、`agent-core.git.branch 930→develop`** |
> | `agent-solution` | `95a290504`（dev-jiuwen） | `12735f553`（main）**= `v0.1.2` tag** | 已打 tag，代码未动（worktree 有我方 1 文件未提交） |
> | `agent-studio` | `ba3826e`（develop） | `ba3826e`（develop） | **零漂移** |
>
> **★ 对本设计的三条影响**：
> 1. **`R-35`**：`ENABLE_EXTERNAL_OTEL` 随 `deploy/enterprise/`（55 文件）在远端整体消失 ⇒ 上一轮"官方支持遥测外送"的印证**撤回**；替代载体 `deploy/observability/` → Collector → **Langfuse**，与我方 `§3.4` + `R-23` **同向**（详见 `§3.5`）。
> 2. **`R-33`**：Python `agent-core` 有 `AgentRail(ABC)`（`rail/base.py:633`，11 钩子）⇒ **Rail 非 Java 专属**，`LifecycleSourceAdapter` 首批含 Python Rail。
> 3. **Java 可构建线（Q-42，历史建议作废）**：上句“应合入 `.17`”已由同日兼容探针推翻。当前交付基线固定 `agent-runtime-java@2e8be0d5` 的 `0.1.3/core 0.1.16/930`；`origin/develop@5a938ce6` 配本机 `.17` artifact 离线 compile 在 adapter 模块失败。此证据只证明该组合在本机失败，不证明上游 CI 永久不可构建；`.17` 另立兼容迁移，先核对 artifact 来源，再修 API。不把 `agent-core-java@dev-jiuwen` 的 `.17` 会话键补丁误报为已进 `.16`。

> **★ 上游能力补充注（2026-09-29，来自 QWEN 3.8 FLASH 分析结论的交叉核对）**：三条被实测确认、本文此前未记的上游事实：
> - **`agent-core` 有程序化 exporter，但不能直发当前入口**：`build_span_exporter` 支持 `console|file|otlp_grpc|otlp_http`；其 HTTP exporter 发 OTLP/protobuf，当前我方 `OtlpV1Receiver` 三入口仅收 `application/json`。原“无需 Collector”作废；当前路径须经 Collector **显式 `encoding: json` 的出口**转换并实测三信号，或另行设计并测试 protobuf receiver。Exporter 代码存在也不等于无成本完成采集与业务关联。**★1003 部分翻案（`00` R-37）**：上游 dev-stable 已新增官方 OTLP/JSON 编码器 `openjiuwen/extensions/observability/otlp_codec.py`（`encode_span_to_otlp_json` 实测 :53、traceId/spanId 十六进制改写 :18-40、`:83` 快照）——“必须经 Collector”降级为**方案 A（Collector `encoding: json`，一期默认不变）与方案 B（官方 JSON 编码器直发，探针级选项）二选一**；方案 B 的远程投递接线未经端到端证实，不得直接切换默认，施工见 `72 §D1` 方案 B 段。
> - **`agent-core` 零 metrics 为零命中级事实**：`git grep -c "get_meter\|MeterProvider"` ⇒ **0 文件**。⇒ 高码路线的"指标全景"只能靠业务侧/Rail 产出，不能指望框架。
> - **三类应用各有取证价值**：Swarm 补 metrics/logs，Studio 有持久化、版本化画布 DSL，高码也有图定义 API（Python `WorkflowSpec.edges/stream_edges`、Java `BaseWorkflow` drawable）。原“Studio 七仓唯一真图定义”作废；当前 Java Runtime `.16` 示例未向我方发布图定义，不能由 span 顺序猜边。E2E 先做高码+Studio 原生探针，再依据真实图导出与运行链路决定平台动态路径验收。

> **★ 上游基线变动注（2026-10-03，1003 影响分析独立复核）**：主人委托评审《jiuwen七仓变更影响分析 1003.md》，其四条口径变动的上游事实已由本仓逐项独立复核成立（详见 `00` R-37/R-42 补注与 R-51～R-53）。基线四元组刷新（`ls-remote` 实测）：
>
> | 仓 | 本轮实测远端 tip | 备注 |
> |---|---|---|
> | `openjiuwen-agent-core` | dev-stable `8089b291d` | `pyproject.toml` 版本 **0.1.16**，远端 tag 已到 **v0.1.19**（浅克隆本地 tag 只见 v0.1.9 ⇒ BOM 判版须双处记录，`00` R-52②） |
> | `agent-runtime` | develop `bcc6b66` | 远端领先我方工作树，未合并 |
> | `jiuwenswarm` | dev-stable `78e161752e` | **force-push 持续**，"落后 N 提交"判据继续禁用；`observability/` 增至 18 文件/约 6,340 行（`00` R-34 增长注） |
> | `agent-core-java` | develop `7d06e39a` | 本身可编（4/4）；`OtelRail` 已改按请求 `ctx.getExtra()` 存根 span（无并发串链问题） |
> | `agent-runtime-java` | develop `c42eea2b` | **仍编不过**（`JiuwenCoreAgentHandler.java:241` 主代码 1 处 + `DeepAgentTodoDefaultsTest.java` 9 处）⇒ 交付基线维持 `.1.3/.16/930` 不变（OJ-DD-14）；930 线 `OtelRail` 实例字段 rootSpan 并发串链缺陷**显式挂账**（`72 §M OJD-52`） |
> | `agent-solution` | main `12735f553` / common `68fcb1c31` | 标识归一/传播四件套列入可抄清单（本文 §3.7） |
> | `agent-studio` | develop `ba3826e`（零漂移）/ studio-2.0-1030 `c78f5e7b` | **2.0 线已删 `trace_summary`、目录重构、原生 OTel（tracer_otel.py）** ⇒ `00` R-42 判据仅适用 0.1.x 低码线；2.0 只立项跟踪不施工（`OJD-53`） |
>
> **五项裁决汇总见本文 §13 OJ-DD-16**；施工落点 `72 v1.20`（§M OJD-52～55），测试承接为"上游变更子检查"附录（不增 94/135/SP8 正式 ID）。

---

## 0. 决策摘要

1. **不重建观测台**：总览大屏、指标全景、会话列表/回放、链路结构树/瀑布图/动态路径图、日志查询和 AI 洞察继续使用现有前后端。
2. **主要适配放在被观测业务侧与 Collector/profile**：OpenJiuwen 负责产出运行语义；我方以扩展包、框架生命周期 source adapter、终态 outcome adapter、DB 读取器和语义 profile 接入。Rail 与 SSE 只是首批适配实现，不是公共合同本身。
3. **后端只做跨框架正确性所必需的共享修正**：系统隔离、语义 span kind、复合会话身份、日志过滤、拓扑读取、状态显式化；不新增第二套查询后端或第二套 UI。
4. **采用“双平面”**：OTLP 承载 traces/metrics/logs；可靠事实通道承载会话回放、业务结果、审计、评估、轨迹与上下文压缩事实。采样 trace 不能充当回放与审计真值。
5. **OpenJiuwen 不是一个 producer**：七仓及分支必须按 `producer_flavor + service_language + source_schema_version` 选适配器，禁止仅凭仓名或 `service.name` 猜。
6. **能力缺失按归属补齐**：框架通用且应标准化的 exporter/语义键/Studio 稳定 API 优先回馈 OpenJiuwen；跨系统治理、目录映射、可靠事实、掩码、查询与 UI 留在我方；银行业务指标由业务应用/Rail 产出。
7. **Studio 一期后端轨 A 探针已获确认；生产接入仍排二期**：一期仅启动 Studio 原版后端，不构建或启动 Studio 前端（包括 `vite dev`）；通过认证 API 导入/运行一条无 LLM、无真实交易的确定性工作流，检查评测结果、持久 DSL 与源 DB trace 的关联。它不验证可视化画布交互，也不是我方生产入口验收。Python/Java 高码继续优先接；Java 服务以已验证 `.16/930` 为交付基线。Studio 是持久化版本图的优选来源而非七仓唯一有图定义者；实际动态路径仍须把 DSL 版本与执行 span 对齐。生产 DB、mode、游标、脱敏、ACL、共享查询/UI 保持二期 G5；一期相应 UI 仍 `NOT_IMPLEMENTED`。
8. **第三方仅作可选 Trace Sink**：Collector 可并行镜像到 Langfuse/Tempo；我方仍是指标、回放、业务/审计事实与产品查询的权威面。首期只做镜像、健康状态和深链，不做联邦查询，不让第三方故障阻断本地摄入。**上游 `deploy/observability/` 新栈正是 Langfuse 架构，与我方此条同向**（见 `§3.5`）。

---

## 1. 目标、范围与非目标

### 1.1 目标

- 在一个观测平台内并存手机银行现有系统与 OpenJiuwen 多种运行形态，数据不串租户、不混口径。
- 尽可能保留现有五大功能及链路三视图；缺能力时明确显示原因与责任方。
- 让新 OpenJiuwen 版本主要通过兼容清单、profile 和采集适配升级，而不是反复改页面与查询 API。
- 为下一期 LangChain/LangGraph 预留相同的 adapter、拓扑、可靠事实和状态模型。

### 1.2 本期范围

| 范围 | 内容 |
|---|---|
| 七仓 | `agent-core`、`agent-runtime`、`jiuwenswarm`、`agent-core-java`、`agent-runtime-java`、`agent-solution`、`agent-studio` |
| 运行形态 | Python 高码、Java `develop`、Java `finance` + `icbc_shanghai`、低码 Studio |
| 平台能力 | 总览、指标全景、会话回放、链路三视图、日志查询、AI 洞察证据输入 |
| 治理 | 系统隔离、语义映射、目录准入、PII 掩码、容量与失败台账、版本兼容清单 |

### 1.3 非目标

- 不把 `dev/enterprise_kub` 的旧代观测台直接并入当前产品；仅借鉴 detector、规则中心与部署模式。
- 不在本期重写前端信息架构，不更换本地权威存储；允许按开关把 Langfuse/Tempo 接成可选 Trace Sink，但不把它们作为平台真值，也不在首期建设联邦查询。
- 不把采样 trace 推导成可靠的业务成功、审计、评估或完整会话事实。
- 不在本文授权生产代码施工；代码阶段须主人另行确认。

---

## 2. 事实基线与兼容性门

### 2.1 证据四元组

任何“OpenJiuwen 支持某能力”的结论必须记录：

`repository @ branch/ref @ commit/version @ fetch/depth status`

浅克隆下 `merge-base` 为空不证明分支无共同祖先。每次开工前生成 Compatibility BOM；BOM 与 `70 §1` 不一致时先刷新取证，禁止直接施工。

### 2.2 七仓职责矩阵

| 仓/形态 | 当前可复用供给 | 关键缺口 | 本方案角色 |
|---|---|---|---|
| Python `agent-core` | 丰富 OTel trace、agent/llm/tool/team 语义、轨迹 v2 | 不产 metrics | trace 源；轨迹可靠事实源 |
| `jiuwenswarm` | 21 个 metrics、logs、provider/rail 扩展 | 指标仅部分可映射；默认遥测关闭 | Python 高码装配与 metrics/logs 源 |
| `agent-runtime` | OTel 审计日志、字段字典、evaluation 范式 | 不是通用业务指标源 | 审计与 AI 洞察参考实现 |
| `agent-core-java@develop` | 完整 trace OTel 扩展、工作流语义 | 不产业务 metrics；会话键/内容键与 Python 分叉 | Java trace 源 |
| `agent-solution` | Spring 装配、治理、Micrometer 运维指标 | 运维指标不等于 AI 业务指标 | Java `develop` 装配层 |
| `agent-core-java@finance` + `agent-runtime-java@icbc_shanghai` | Rail 钩子、北向 SSE 含结果/错误/耗时、传播 | `finance` 无 OTel 层；runtime-java 不产遥测 | 公共 Lifecycle/Terminal SPI 的**Java 侧**首批 source/outcome Profile，不形成应用专用公共合同 |
| **Python `agent-core`（Rail）** | **`openjiuwen/core/single_agent/rail/base.py:633 class AgentRail(ABC)`，实测 11 个 async 钩子**（`before/after_invoke`、`on_user_message`、`before/after_model_call`、`on_model_exception`、`before/after_tool_call`、`on_tool_exception`、`before/after_task_iteration`）；官方自带观测 Rail `openjiuwen/harness/observability/rail.py`（+ `run_span.py`/`subagent.py`） | 零 metrics | **`LifecycleSourceAdapter` 的 Python 侧首批实现**；**Rail 不是 Java 专属**（作废表述见 `00 §2 R-33`） |
| `agent-studio` | DB 内节点 span、父子关系、source/loop、token、session | 零 OTel；正文仅截断未脱敏；无日志 | 二期 DB 转换路线 A |

### 2.3 不可沿用的旧数字

> **★ 2026-09-29 校正（以 disposition manifest 为唯一真值源）**：本节此前的"10 条有映射 / 8 条语义正确 / 2 条错误 / 11 条未映射"**已过期**。现行权威口径取自 `observability/backend/src/main/resources/semantic-mapping/openjiuwen-disposition-v1.json` 的 `mapping_summary`（可用 `jq .mapping_summary` 复算）：
>
> ```json
> { "source_metric_rows": 21, "profile_mapped_rows": 8,
>   "profile_unmapped_rows": 13, "profile_mapping_cases": 9 }
> ```
>
> **★ 数字口径说明（防再犯）**：`profile_mapped_rows = 8` 的构成是 **7 条 `disposition == "MAPPED"` + 1 条 `MAPPED_BY_TOKEN_TYPE`**（`gen_ai.client.token.usage`）。只数 `MAPPED` 会得到 **7**，是**漏计口径**——本仓曾据此得出错误的 7，此处显式记录。
> `profile_mapping_cases = 9`（≠ 8）是因为 `gen_ai.client.token.usage` **按 token 类型展开为多条 case**。

- "21 条全部可亮"不成立。
- 现行供给：`source_metric_rows = 21`（9 `jiuwenclaw.*` + 12 `gen_ai.*`，已由上游 `tests/unit_tests/telemetry/test_metrics.py:148` 的 `assert len(METRIC_SPECS) == 21` 硬断言锁定）；`profile_mapped_rows = 8`、`profile_unmapped_rows = 13`、`profile_mapping_cases = 9`。实施前以生成的 disposition manifest 实测为准。
- `gen_ai.skill.token.usage → RUN-015` 与 `gen_ai.skill.error.count → AGT-018` 禁止使用。
- **上游 21 条 metrics 所在文件的 `source_snapshot` 必须写可核 tip**：原记 `c5f8031226e29a4f10ea9e52999719d488839f5e` 已被上游 force-push 移出 `dev-stable` 历史（实测 `git merge-base --is-ancestor origin/dev-stable c5f80312` ⇒ `rc=1`）。**但 `jiuwenswarm/telemetry/metrics.py` 在该 commit 与当前 tip 之间逐字节无变化**（272 行 / 21 条指标），⇒ **21 条结论跨 force-push 稳定，仅 commit 指针需更新**。

---

## 3. 目标架构

```text
OpenJiuwen 业务应用/框架
  ├─ Python extension/provider/rail ─┐
  ├─ Java OTel extension            ├─ Plane A: OTLP traces/metrics/logs
  ├─ Lifecycle source adapter       ┤
  ├─ Terminal outcome adapter       ┤
  └─ Studio DB reader (Phase 2) ────┘
                     │
                     ├─ Collector + semantic profile + masking
                     │    ├─ local authority ingest
                     │    ├─ optional Tempo trace mirror
                     │    └─ optional Langfuse LLM trace mirror
                     │
                     ├─ Plane B: Reliable Facts
                     │    session / turn / business outcome / audit
                     │    evaluation / trajectory / context compaction
                     │
                     ▼
              Observability Contract Hub
       identity · mapping · catalog · admission · topology
                     │
        existing storage/query APIs (minimal corrections)
                     │
      existing Dashboard / Metrics / Replay / Trace / Logs / Insights
```

### 3.1 Plane A：遥测平面

- 传输标准为 OTLP；Collector 负责协议接入与无业务语义的通用处理。
- trace 允许按策略采样，但采样状态必须可见。
- metrics 只有在目录 ID、单位、instrument、temporality 和标签合同全部合法时才入治理口径。
- logs 必须携带系统身份与可关联键，并通过同一 PII 策略。

### 3.2 Plane B：可靠事实平面

- 通过 Outbox/Inbox 或等价可重放机制接收；至少一次投递、幂等消费、可隔离坏消息。
- 承载 SessionEvent、业务终态、审计、evaluation、trajectory v2、context window commit/compaction。
- 不受 trace sampling 影响；失败可补偿、可对账。
- 会话回放、业务指标分子分母、AI 洞察证据优先引用本平面。

### 3.3 Contract Hub

共享的 canonical envelope 至少包含：

| 类别 | 必填字段 |
|---|---|
| 身份 | `system_key`、`producer`、`producer_flavor`、`service_language` |
| 关联 | `trace_id`、`span_id`、`session_id`、`turn_id`、`graph_run_id`（按事实可空） |
| 来源 | `source_repo`、`source_schema`、`source_schema_version`、`observed_at` |
| 治理 | `mapping_profile`、`data_status`、`sampling_state`、`masking_policy_version` |

物理表字段以 `55/56/72` 为准；上表是跨入口逻辑合同，不要求一次性给所有旧表加列。

### 3.4 可选外部 Trace Sink

- 默认拓扑是 Collector fan-out：同一份已完成身份归一与 PII 治理的 trace 分别进入本地权威摄入、Tempo、Langfuse；可靠事实默认不外发。
- Tempo 只承担可选 trace 查询、TraceQL、服务图及基础设施关联；其 metrics-generator 产物属于 trace 派生运维信号，不自动进入我方 governed metric catalog。
- Langfuse 只承担可选 LLM observation/session/score/prompt 分析；使用版本化 OTLP projection，不能把本地 Langfuse v3 配置或某一版属性名硬编码成长期合同。
- 每个 sink 独立队列、重试、熔断、积压与 drop 指标；外部 sink 故障只令镜像状态 `DEGRADED`，不得回压或回滚本地权威摄入。
- 首期 UI 只展示 Provider、最后成功时间、采样/保留提示及外部深链；需要在本平台直接查 Tempo/Langfuse 时，另立 `TraceStoreQueryPort` 联邦查询专项。

### 3.5 ★ 上游遥测外送载体的最新事实（2026-09-29 实测，替代旧口径）

> **本节替代并作废两条先前的非正式判断**，登记为 `00 §2 R-35`。此前的两条表述均已失效：① "上游 `deploy/enterprise/observability_handler.sh` 的 `ENABLE_EXTERNAL_OTEL` / `ENABLE_EXTERNAL_LOKI` 开关 ⇒ 官方支持遥测外送"；② "上游 `applications/observability/` 是与我方功能重叠的完整可观测应用"。

**① 旧开关随目录整体消失。** `jiuwenswarm@origin/dev-stable` 上 `deploy/enterprise/` 目录**55 个文件全部删除**（工作树 `f38d72ba1` 仍有 55 个），`ENABLE_EXTERNAL_OTEL` 在远端**零命中**：

```bash
git -C jiuwenswarm grep -l "ENABLE_EXTERNAL_OTEL" origin/dev-stable   # ⇒ 零命中
git -C jiuwenswarm grep -l "ENABLE_EXTERNAL_OTEL" HEAD                # ⇒ deploy/enterprise/check_handler.sh, deploy/enterprise/global_vars.sh
git -C jiuwenswarm ls-tree -r --name-only origin/dev-stable | grep observability_handler   # ⇒ 零命中
```

⇒ **不得再引用该开关作为"官方支持外送"的依据。**

**② 替代载体是 `deploy/observability/` → Collector → Langfuse。** 该目录（`README.md` / `docker-compose.yml` / `otel-collector-config.yaml` / `upload_traces_to_langfuse.py`）**在我方工作树基线即存在**（不是本次新增），其 README 明写架构：

```
Application --(OTLP gRPC)--> OTel Collector --(OTLP HTTP)--> Langfuse
  localhost:4317                    localhost:3000
```

并支持 `team_observability.exporters = file` + `upload_traces_to_langfuse.py` **两阶段离线导出**。

**③ 与我方 `§3.4` 的强对齐（这是比旧开关更实质的印证）。** 我方 `§3.4` 与 `00 R-23` 已把 **Langfuse 定为可选 Trace Sink 的既定落点**，并规定"首期只做镜像、健康、深链，不做联邦查询"。上游新栈恰好落在同一个 Langfuse 上 ⇒ **我方 `G4b 可选 Trace Sink` 可直接复用上游 Collector 配置作为参考实现**；同时印证我方 `R-23` 的边界划分（第三方只作 sink、不作真值）方向正确。

**④ 上游自建观测应用的准确定位（修正上一轮口径）。** `agent-runtime@origin/develop` 的 `applications/observability/` **顶层仅有 `web/` 子树**（`git ls-tree` 实测两个 commit 的 tree hash 均为 `dff0c38d`），且前端 `TAB_ORDER: ['auditLog']` **只有审计日志一个 tab**、数据源是 **Loki**（`AuditLogTab.tsx` 用 `LokiApi`/`parseLokiAuditStreams`），后端 `applications/a2a_service/channels/observability.py`（127 行）是**进程内 `Counter` + `Lock`，不外发**。
⇒ 该项目与 `00 R-17` 原文一致。其**审计日志查询功能**与我方日志页有有限交集；但 Loki 数据源、跨系统指标/Trace/Replay 治理及权限合同不同，不等于可替代我方平台。~~原“数据面不重叠”作为绝对判断作废。~~ **⇒ 该句已由 `§3.6` 统一表述取代（2026-09-29 修，闭 `第二轮审核 §2.5`）**。

### 3.6 ★ 与上游自建观测应用的唯一标准表述（2026-09-29 定，替代 §3.5④ 与 `00 R-35②` 的对立措辞）

> **上游自建观测应用的审计日志查询功能与我方日志查询功能有【有限交集】；两者的【数据源】（Loki vs 本地权威链）、【治理面】（跨系统目录 / PII / ACL / RBAC）与【查询合同】不同，因此【不构成功能重叠，也不构成数据面完全无交集】。**

**本条为何必须存在**：`71 §3.5④` 原文结尾写"原'数据面不重叠'作为绝对判断**作废**"，而 `00 R-35②` 写"与我方关系**应写**'数据面不重叠'，**不得**写成'功能重叠需划界'"。两句字面**互相矛盾**，会被后来者按各自引用得出相反结论。

**根因**：两处否定的其实是**两个不同的极端说法**，但都借用了"数据面不重叠"这一短语的不同读法 ——
| 出处 | 真正要否定的极端说法 | 正确读法 |
|---|---|---|
| `71 §3.5④` 原句 | "**数据面零交集 / 两边完全无关**"（过度淡化交集） | 审计日志查询功能**确实有交集** |
| `00 R-35②` | "**功能重叠需划界**"（过度夸大交集、把 UI 技术栈相同当成重叠） | 数据源与治理面**确实不重叠** |

⇒ 结论：**两句都不作废，各自改为标准表述中的一个分句**；"绝对判断作废"与"应写数据面不重叠"两种对立措辞**同时删除**。
**引用纪律**：此后**只准引用本 `§3.6` 的标准表述**；`71 §3.5④` 与 `00 R-35②` 保留为溯源记录，不得单独摘句。**禁止**再写"数据面不重叠"或"数据面零交集"作为**独立结论句**。

### 3.7 ★ 上游可抄清单与专项对比（2026-10-03 立项，权威见 `00` R-53）

上游七仓中可直接采信（白拿）或须对比后再采纳的实现清单，避免我方重复自造或盲目照抄：

| 项 | 上游出处 | 处置 |
|---|---|---|
| semconv 权威钉版 | `jiuwenswarm` `channels/web/frontend/src/features/trajectory/semconv/constants.ts`（OTel 1.60.0 / OTLP 1.11.0 / semconv 1.44.0 / gen-ai revision a685613a…7e7b42 / DSH schema 1） | **直接采信**：BOM/文档引用一律从此处取，不再自拍版本号 |
| 会话↔日志 join 约定 | `common/log_context.py:15` 的 `NO_SESSION_ID=""` 哨兵 + `span_context.py:480` request-id ContextVar + `observability/diagnosis/evidence.py:30` 以 `openjiuwen.session.id` 为主键 | **直接采信**：与我方 `72 §C2` canonical 主键同形，哨兵语义不再自造 |
| OTLP/JSON 官方编码器 | `agent-core` dev-stable `openjiuwen/extensions/observability/otlp_codec.py`（`encode_span_to_otlp_json:53`） | **方案 B 立项**（探针级选项，一期默认仍走 Collector 方案 A，见 `00` R-37 与 `72 §D1`） |
| `agent-solution` 标识归一/传播四件套 | `TraceIdentityFilter`、`TraceContextCarrier`、`SessionIdSpanProcessor`、`W3cTraceContextParser` | **0.5 pd 专项对比**（G3 Java 窗口或 B1 收口后）：产出差异清单再逐项决定采纳或登记不采纳理由；**未对比前不得照抄代码** |

Python 三仓可用性备注：compileall 全绿（1554/2309/445 文件 0 SyntaxError），导入失败项仅缺第三方依赖（faiss、structlog×6、jwt），0 代码错 ⇒ G2 环境矩阵预装依赖清单按此备。

---

## 4. 四条接入路线

| 路线 | 适用形态 | 采集手段 | 后端变化 |
|---|---|---|---|
| OJ-PY | Python 高码 | 本仓 `bank_obs` 扩展包 + `RailManager.import_extension` + 官方 provider | profile/identity/semantic kind 共享修正 |
| OJ-JAVA | Java `develop` | `agent-core-java` OTel 扩展 + `agent-solution` 装配；候选 `agent-solution` 扩展另提供默认关闭的 query/stream 终态 SessionEvent 源端 bridge | 会话/turn/token 去重与属性归一；SQLite outbox→HTTP 的本地 Replay 切片已验证；Agent turn 终态不等于业务交易 receipt，精确 Runtime .16 服务级仍待验证 |
| OJ-LIFE | 无原生 OTel 或业务终态不在 trace 中的运行形态；**首批 source 为 Python `agent-core` AgentRail + Java `finance` AgentRail 两组**，首批 outcome 为 `icbc_shanghai` SSE/receipt | `LifecycleSourceAdapter` + `TerminalOutcomeAdapter`；首批实现为 AgentRail 与 SSE/receipt Profile | 公共合同复用；应用只注册 source/outcome Profile，不把业务 DTO 引入公共模块。**Rail 不是 Java 专属**（`00 R-33`），G-LIFE 门不单点压在 `finance` 分支上 |
| OJ-STUDIO | `agent-studio` | 二期 `LowCodeTraceIngestService` 按游标读两表 | 第二条 ingest；出口掩码、mode 闸门、拓扑投影 |

### 4.1 `agent-studio` 一期后端探针的资源与工作量评估（2026-09-29 Q-40 已裁决）

> 主人问：「studio 提前工作量影响有多大？本地安装需要多少资源、本地够吗？切云端是否也一样少？调试是不是本地更好？」

**① 官方资源要求（三形态同档，云端不比本地省）**

| 形态 | 官方 CPU | 官方 RAM | 出处 |
|---|---|---|---|
| 本地安装（Windows） | 最低 2 核 / 推荐 4+ | 最低 4GB / 推荐 8GB+ | `agent-studio/docs/zh/2.安装指导/本地安装/Windows系统安装.md` |
| Docker 安装（Windows） | 最低 2 核 / 推荐 4+ | 最低 4GB / 推荐 8GB+ | 同目录 `Docker方式安装/Windows系统安装.md` |
| 分布式云（CCE 节点） | 至少 4 核 | 至少 8GB | `分布式部署安装/分布式部署文档.md:44-45` |

⇒ **切云端不是"资源更少"，而是"资源更贵"**：分布式部署要多承担 RDS(MySQL) / DCS(Redis) / OBS / CCE 集群 / ELB+EIP 五类云组件，且**节点规格底线仍是 4 核 8GB**。云端省的是**本机占用**，不是**总资源需求**。

**② 本机实测（`tmp/debug/host-res.txt`）**

| 项 | 实测 | 对官方推荐 | 判定 |
|---|---|---|---|
| 逻辑核 / 物理核 | 16 / 12 | ≥4 核 | ✅ 富余 3~4 倍 |
| 总内存 | **15.7 GB** | ≥8 GB | ✅ 达标（仅约 2 倍） |
| **空闲内存** | **3.8 GB** | — | ⚠️ **瓶颈** |
| D 盘可用 | 309 GB | — | ✅ |
| C 盘可用 | 24 GB（89% 已用） | — | ⚠️ 偏紧 |

**③ 前端构建脚本配置 8GB 堆上限（实际峰值待测）**

`agent-studio/frontend/package.json` 的 build 脚本**写死**：

```
NODE_OPTIONS='--max-old-space-size=8192 --max-semi-space-size=256' vite build --mode production
```

⇒ `--max-old-space-size=8192` 是 V8 旧生代堆上限，不是实际常驻内存或最低空闲量。原“本机装不下/硬阻塞”作废。用户已选一期不启动 Studio 前端，因此不跑 `vite dev` 或 production build；后续前端验收时再记录峰值、退出码与产物。

**④ 现状（已完成/未完成）**

| 项 | 状态 |
|---|---|
| `frontend/node_modules` | ✅ 已装（**974 MB / 151,935 文件**） |
| `backend/.venv` | ❌ **空壳**（仅 2 文件：`CACHEDIR.TAG` + `Scripts`，未装依赖） |
| 仓库本体 | `.git` 90MB；3,666 文件（1,160 py / 802 png / 556 tsx / 492 ts / 230 md） |

**⑤ 轻量化路径存在，可显著降门槛**

`agent-studio/.env.example` 默认即轻量：

| 配置 | 默认值 | 效果 |
|---|---|---|
| `DB_TYPE` | `sqlite` | **可不装 MySQL 8.0+**（官方推荐装） |
| `INDEX_MANAGER_TYPE` | `chroma` | **可不装 Milvus 2.6.2+**（官方推荐装） |
| `ENABLE_REDIS_CHECKPOINT` | `False` | **可不装 Redis** |
| `MINIO_HOST` / `MILVUS_HOST` | 可选 | MinIO/Milvus 均非必需 |

⇒ SQLite + Chroma 是本机探针候选配置，仍须实际启动并量测；构建堆上限不等于 8GB 实际需求。

**⑥ 工作量影响（相对二期原计划的增量）**

将**原生探针**提前到一期不要求先改平台生产代码；若把**生产接入**也提前，则平台侧有实质增量，H2 合同切片 15/15 不能替代真实源、查询/UI 与安全验收。两种范围不得混写：

1. **一期探针**：只安装/启动原版 Studio 后端；不运行 `vite dev`，不做 production build。用安全的本地只读业务 fixture，经认证 API 验证 DSL 导入、执行、评测、trace 写入及关联；保存实际资源、原始响应与失败日志。画布可视化交互不在本探针结论内。
2. **二期生产接入**：连库与方言指纹、可变行复访、`mode=1` workflow 语义、长 ID、PII、静态图版本关联、canonical 查询/UI、服务端 ACL。此非“只差接线”。
3. **动态路径**：Studio 有优良的版本化静态图候选；Python `WorkflowSpec`、Java `BaseWorkflow` 亦可输出图。任一路都须用稳定 graph/version 与实际执行 span 对齐，未走分支不得从时间顺序猜测。

**⑦ 调试形态建议（回答主人"本地是不是更好"）**

**是，本地更适合调试**，依据：Studio 是 **SQLite + Chroma 单机栈**、**无 OTel**（数据在 DB 内），调试必须**直连库反复看两张 trace 表**；云端调试需**每次改配置重启 Pod + 走 schema 审批**，迭代成本远高于本地。云端只应在**需要多产品并存/生产验收**时使用。

⇒ **已选：本地 Studio 后端 + SQLite/Chroma 作为一期候选探针环境，不启动 Studio 前端；实际记录后端内存、依赖安装和启动结果。** 生产同构环境及原版 Studio 前端交互属于后续独立验收门；旧“3.8GB 是唯一实质阻塞”并无运行证据，作废。

### 4.2 Studio 原生画布与用例驱动：源码可行、闭环待实测（2026-09-29 复核）

> 主人问：「搞这个 studio 还要考虑在画布上直接出个低码工作流 DEMO、同时通过跑用例来触发业务，你这边可以直接操作完成吗？」
> 详细评估见 `docs/reviews/observability/Studio低码工作流Demo与用例驱动触发-可行性评估-20260929.md`。

**① 画布工作流 — 原生组件存在；草案仍需修正与运行验证**

- 画布 DSL = `schema{nodes[], edges[]}`，**`nodes[].meta.position` 即画布坐标**；**20 种节点**（`1=start 2=end 3=llm 4=condition 5=code … 9=http … 17=database … 20=timer`，见 `core/dsl_converter/converter/converter_native.py:28-49`）
- **锁 2 已选轨 A**：`code(5)` / `condition(4)` / `http(9)` / `variable(8)` / `database(17)` 是候选确定性节点；无 LLM key 运行是否成立须用原版后端认证 API 验证，不由结构自检推断
- 官方自带**银行场景模板 6 个**：`workflow.check_balance`（查余额）/ `workflow.money_transfer`（转账）/ `agent.finance` 等 ⇒ 与我方被测对象天然对齐
- **现有 JSON 仅是结构草案**：`evidence/studio-lowcode-demo/` 的 4/6 节点自检不等于导入、编译或运行。两份 JSON 的 `/api/bank/chat` HTTP 调用缺必需 `sessionId`；转账草案不得连接真实交易。先改为安全本地只读 fixture，再走原版后端认证 API 验证；本期不声称已在画布上可视化打开。
- **灌入通道有前置**：`POST /workflows/import` 接收带认证的 multipart 文件与 `space_id`，导入会重新生成节点 ID；`save/canvas` 不能凭相似 JSON 视作等价导入通道。

**② 用例驱动触发 — 原生评测路径存在，精确判据待验证**

- Studio 自带**完整评测子系统**（`evaluation/`，含 sdk/cli 与 8 篇官方文档）；官方 User Guide 逐字支持「Define test cases / **Run those test cases automatically** / Measure reliability / Read detailed reports」
- **评测 API 21 端点**：`evaluation/create` / `task/add|update|list` / **`run/start`（后台跑批）** / **`results/{run_id}`** / `grader/create|generate` / **`benchmarks/import`**
- **★ 现成 benchmark 用例集 10 套**（`marketplace/benchmarks/`：customer_support / rag_system / sql_agent / conversational_agent …）
- **评测能力有边界**：API/文档支持任务和模式检查；当前 `PatternValidator._validate_routing` 仅检查 IF 组件存在，parallel 检查还有启发式兜底，不能充当“精确实走分支”验收 oracle。评测 runner 的随机 `trace_id` 与收集到的源 trace ID 的覆盖行为也要先修正或明确关联合同。

**③ 执行与 trace 同链路 ⇒ 对我方 ingest 的直接影响**

- **`POST /execution/workflow`** 为跑工作流入口（**SSE 流式**），另有 `/workflow/validate`、`/workflow/cancel`、`/userInput`
- 同一 router 有 trace summary 查询端点，源码具备写 trace 的路径；**一期只验证 Studio 后端 API→源 DB 的同 ID 链路**，尚未用原版 Studio UI→真实源 DB→我方 canonical 查询/UI 做同 ID 贯通。H2 reader/projector 合同 15/15 仅为局部测试，不能宣告闭环成立。

**④ 对 `Q-40` 裁决的影响**

**Q-40 已由用户裁决**：一期做 Studio **后端/API-only、无 LLM 轨 A** 探针，不支持将生产接入、原生前端或动态路径准出提前宣称完成。探针须证明认证导入→后端执行→源 DB summary/detail→评测结果的稳定关联，且至少一条真实执行的条件分支；生产接入还须补 source DSL/version→实际 span、mode、可变行、治理与共享页面。

> 前置：只实测 Studio 后端可启动；不运行 `vite dev`/前端构建。无 LLM 轨仍要满足 API 的 `sessionId`、鉴权、节点输出 schema 与安全业务边界。LLM key 不是轨 A 前置。若后续宣称“原版 Studio 前端可操作”或全量 E2E 完成，必须另补真实前端门，不能拿本探针替代。

适配器选择键为 `(producer_flavor, service_language, source_schema_version)`；`service.name` 只参与系统识别的后级兜底，不可决定 schema 解析器。

### 4.3 Lifecycle Source + Terminal Outcome 公共合同

- `LifecycleEventPort` 接收框架生命周期事件：run/model/tool/agent handoff/retry 的 started、completed、failed、recovered、exhausted。
- **首批 source 实现分两组，代表两种语言形态**：① **Python `agent-core`**——`openjiuwen/core/single_agent/rail/base.py:633 AgentRail(ABC)`，实测 **11 个 async 钩子**（`before/after_invoke`、`on_user_message`、`before/after_model_call`、`on_model_exception`、`before/after_tool_call`、`on_tool_exception`、`before/after_task_iteration`），且官方已有观测先例 `openjiuwen/harness/observability/rail.py`；② **Java `agent-core-java@finance`**——10 个 Rail 钩子。**`Rail` 不是 Java 专有概念**（见 `00 §2 R-33`），此后不得再把 `LifecycleSourceAdapter` 写成"金融专用 Rail adapter"。
- `TerminalOutcomeResolver` 接收 SSE、WebSocket、MQ、轮询或 receipt 等终态载体，输出 `BUSINESS_ACCEPTED/SUCCEEDED/FAILED/CANCELLED/TIMEOUT/UNKNOWN_TERMINAL`。
- `ContextCarrierPort` 统一传播 `trace_id/session_id/turn_id/operation_id/attempt_id/event_id`；公共幂等与关联逻辑不由业务 Profile 各写一套。
- HTTP 200、SSE 正常关闭或卡片出现均不自动等于业务成功；由领域 Outcome Profile 基于最终业务 receipt/terminal payload 判定。
- 公共模块不得依赖 `finance`、`icbc_shanghai` DTO/Service/状态枚举；新增第二种 source 或 terminal 载体时，不修改 canonical contract 和本地查询 API。

---

## 5. 既有功能复用与差异

| 功能 | 可直接复用 | OpenJiuwen 差异/缺口 | 目标状态 |
|---|---|---|---|
| 总览大屏 | 13 主卡、19 目录 ID 的展示与查询 | 只有有证据的目录项可亮；当前确定项少 | 页面不改；manifest 驱动 `FRESH/WAITING_*/NOT_IMPLEMENTED` |
| 指标全景 | 目录、状态、Prom/SQL 查询、字典 | 21 个源指标需逐条 disposition；token/错误映射有错 | profile + 目录扩项流程，禁止语义强绑 |
| 会话列表/回放 | SessionEvent/Outbox/Inbox/回放 UI | 四套会话键；现实现有全局 `session_id` 冲突风险 | canonical alias + `(system_key, producer, session_id)` 复合身份 |
| 结构树 | 父子 span 树 | OpenJiuwen operation/kind 多样；Studio 来自 DB | 全部 span 保留，未知类型显式标识 |
| 瀑布图 | 既有布局和筛选 | 当前 kind 过滤会漏 agent/llm/tool/team | 归一 `semantic_span_kind` 后复用；不识别者只留结构树 |
| 动态路径图 | `graph_topology` + 运行路径呈现 | 高码未必给图定义；Studio 有 source/loop 可投影 | 真拓扑才显示；无定义显示 `WAITING_SOURCE`，禁用步骤链冒充 |
| 日志查询 | 列表/详情/关联跳转 | runtime 审计可接；Studio 无 OTel logs；现 user/session 过滤可能无效 | 修复过滤合同；Studio 日志保持 `WAITING_SOURCE` |
| AI 洞察 | 规则、证据快照、七 Tab 进行中 | 需跨系统/版本/采样质量；不能让 LLM 直接读原始秘密 | 规则先行、证据白名单、LLM 仅解释、失败退化为规则结果 |

### 5.1 链路三视图保留原则

- **结构树**：有父子关系即保留，不因 kind 未识别丢 span。
- **瀑布图**：必须有可信时间与语义 kind；负耗时/乱序原值保留并警示，不做假修正。
- **动态路径图**：必须同时区分“图定义”“本次实际经过节点/边”“推断边”。推断内容不得伪装为事实。
- 任何降级都返回 `capability_status + reason_code + evidence_ref`，前端沿用页面但显示解释性状态。

---

## 6. 指标治理与状态模型

### 6.1 Disposition manifest

每个上游 instrument 必须且只能落入一类：

1. `MAPPED_EXISTING`：语义、类型、单位与既有目录 ID 等价；
2. `CATALOG_EXTENSION_REQUIRED`：有价值但无合法目录落点；
3. `SOURCE_ONLY`：保留源信号，不进入产品指标；
4. `REJECTED_SEMANTIC_MISMATCH`：旧映射错误或语义不完整；
5. `WAITING_SOURCE`：上游未供给；
6. `NOT_IMPLEMENTED`：上游已有，接入通道未建。

manifest 由源清单与目录生成，profile 只能引用已登记目录 ID；未知 ID 启动失败。禁止以 0、空值或 `TBD__*` 绕过。

### 6.2 记录方纪律

- 同一逻辑量只允许一个 authoritative recorder；Java usage 双写须去重。
- token、cost、duration 不因字段名相似而互相映射。
- 秒到毫秒只转换一次；依据 instrument unit 与 source family，不依据展示名猜。
- 运维 Micrometer 指标与 AI 业务指标分命名空间、分目录、分面板。

---

## 7. 会话、业务事实与 AI 洞察

### 7.1 会话身份

OpenJiuwen 已出现 `openjiuwen.session.id`、`openjiuwen.session_id`、`session.id`、HTTP `conversation_id`。入口先映射为 canonical `session_id`，但持久化与查询身份必须包含 `system_key + producer`。Studio `studio-trace-v1` 只从 `trace_summary.inputs` JSON 对象的 `conversation_id` 解析；上游无独立 `trace_summary.session_id` 列，缺失/非文本值不建立会话关联。原始键名保留为 provenance，不作为全局唯一键；禁止从 `trace_id`、`business_id` 等值推断。

### 7.2 轨迹与上下文

`agent-core` trajectory v2 的 `sequence/epoch/event_id/recorded_at` 以及 context window commit/compaction 因果链进入可靠事实平面，可用于：

- 回放中解释“为什么本轮上下文不同”；
- AI 洞察分析压缩频率、上下文丢弃与错误/重试相关性；
- 审计某次回答实际可见的上下文版本。

### 7.3 AI 洞察合同

1. 规则引擎先产生 finding、趋势和证据引用；
2. LLM 只收到白名单字段、聚合值和脱敏证据；
3. 输出严格 schema，记录输入证据版本与规则版本；
4. LLM 不可用时返回纯规则结果，不影响观测主链；
5. 洞察只读，不回写业务配置或执行动作；
6. 低样本、采样、缺目录、时钟异常和待接入状态必须作为置信度门。

---

## 8. 能力应补在谁侧

| 缺口 | 首选归属 | 理由 |
|---|---|---|
| 标准 OTLP exporter、统一 semconv、明确 schema/version | OpenJiuwen 上游 | 框架级通用能力，所有接入方受益 |
| Python/Java 会话键与 token 键收敛 | OpenJiuwen 上游渐进双写；我方长期兼容 | 源头收敛降低生态成本，但不能等待上游才上线 |
| Studio 稳定导出 API/CDC、日志信号 | OpenJiuwen 上游 | 我方直读表是可行兜底，不应成为永久私有耦合 |
| 银行业务成功/失败、交易终态、业务维度 | 业务应用/AgentRail | 框架无法替业务定义真值 |
| 多系统隔离、目录准入、mapping profile、拒收台账 | 我方平台 | 属跨框架治理核心竞争力 |
| 可靠事实、回放、审计/evaluation 证据持久化 | 我方平台 | 需要统一耐久性、权限、留存与查询 |
| PII 策略、查询 RBAC、UI 状态 | 我方平台 | 客户策略与平台责任，不能委托框架默认值 |
| `dev/enterprise_kub` detector/规则中心 | 借鉴后本地产品化；可择机共建 | 旧分支非当前主线，不能直接作为依赖 |
| Lifecycle/Terminal canonical contract、幂等与关联 | 我方中立契约层 | 同时服务 OpenJiuwen、后续 LangChain/LangGraph 与其他业务，不归某个应用所有 |
| Rail、SSE、WebSocket、MQ 等框架/传输适配 | 对应框架或应用侧 adapter；通用实现可回馈上游 | source/outcome 适配可替换，不能反向污染 canonical contract |
| Tempo/Langfuse sink 配置、脱敏、投递健康与深链 | 我方平台/Collector | 属客户侧外发治理与产品体验；第三方不承接本地可靠事实真值 |

原则：**上游补“可移植信号”，本地补“跨系统治理与产品能力”，业务侧补“业务真值”。**

---

## 9. 必要的本地最小改动

以下不是可选“优化”，而是正确复用现有页面的 P0 前提：

| # | 最小改动 | 不改的后果 |
|---|---|---|
| L-1 | Trace 列表候选枚举、详情语义 kind 与瀑布按同一 governed canonical classifier；候选 SQL 只预筛、不依赖旧 operation 前缀或私有 invoke ID | OpenJiuwen Trace 入库但列表看不见，或列表/详情对业务跨度与时长给出不同结果 |
| L-2 | 会话物化/查询使用复合身份 | 不同系统同 session ID 串会话 |
| L-3 | 日志 `userId/sessionId` 过滤真正落查询 | 页面看似可筛，实际越界或误查 |
| L-4 | Trace 查询读取 `graph_topology` | 已采拓扑无法进入动态路径图 |
| L-5 | trace/session/log API 补齐 `systemKey` 一致行为 | 指标隔离、其他功能仍串数 |
| L-6 | Collector 多文件掩码策略单源生成 | 配置漂移造成某入口泄露或过度脱敏 |
| L-7 | 可选 external trace sink registry、投递健康与深链解析 | Langfuse/Tempo 地址、凭据、版本和故障处理散落，外部故障可能污染本地主链 |

这些改动放在共享 contract hub/query 层，一次服务 OpenJiuwen 与下一期 LangChain/LangGraph，不写 `if (openjiuwen)` 页面分支。

---

## 10. 分期与出口门

| 阶段 | 内容 | 出口门 |
|---|---|---|
| G0 证据冻结 | 七仓 BOM、源 schema、21 指标 disposition | 四元组齐全；无浅克隆误证；manifest 可生成 |
| G1 共享 T0 | `55/56` 与 T0 用例 | P0 全绿；系统隔离、映射、掩码、拒收、时钟门通过 |
| G2 Python 高码 | OJ-PY、可靠会话/业务事实、审计日志 | 双端对账；五功能按状态矩阵可解释 |
| G3 Java develop | OJ-JAVA、键归一、usage 去重 | Python/Java 同语义查询结果一致 |
| G4 公共生命周期/终态能力 | OJ-LIFE；finance Rail 与 icbc SSE/receipt 为首批 Profile | 公共模块零业务 DTO 依赖；生命周期、终态与 receipt 对账一致；第二种 source/outcome fixture 无需修改公共合同 |
| G4b 可选 Trace Sink | Tempo/Langfuse 镜像、健康与深链 | 本地权威摄入不受外部故障影响；外发先脱敏；来源/采样/保留差异可见 |
| **`G-STUDIO-PROBE`**（★1006 统一为**单名**；旧名 `G1a` 作历史、语义上依附 `G1`，裁决见 `00 §2 R-68`） Studio 一期后端轨 A 探针（不作生产准出） | 原版后端认证 API 导入 DSL/评测/执行→源 DB 同 ID 取证，安全本地只读 fixture；不启动 Studio 前端 | 成功与失败均留 API、DB、后端日志证据；不宣称画布 UI 验证、不把 mode=0 算生产指标 |
| G5 低码二期 | OJ-STUDIO 路线 A | workflow 生产 mode 闸门、可变行终态复访、第二通道脱敏、静态 DSL 版本与实际路径关联、查询/UI/ACL 全绿 |
| G6 AI 洞察 | 规则/证据/LLM 解释层 | 无证据不下结论；LLM 失败可降级；全程只读 |

G0~G4 为一期建议范围；G5 维持已裁决的二期；G6 可在可靠事实与指标覆盖达到门槛后并行推进。

---

## 11. 验收词

| ID | 判据 |
|---|---|
| OJ-V1 | 七仓/分支能力结论均带四元组，Compatibility BOM 可复现 |
| OJ-V2 | 同一平台并存至少 Python 高码与 Java 路线，系统/会话/日志/指标零串数 |
| OJ-V3 | 五大既有页面无功能性重写，旧手机银行单系统回归无退化 |
| OJ-V4 | OpenJiuwen agent/llm/tool/team span 可在列表、结构树与瀑布按合同显示 |
| OJ-V5 | 动态路径图只展示真拓扑；无图定义或通道未建时状态与原因准确 |
| OJ-V6 | 21 指标逐条有 disposition，错误映射为 0，未知目录 ID 为 0 |
| OJ-V7 | 会话回放与业务终态来自可靠事实，不受 trace sampling 影响 |
| OJ-V8 | 日志查询的系统、用户、会话过滤有效且受 RBAC 约束 |
| OJ-V9 | PII 四类在所有入口与同义键无明文，普通正文不过度脱敏 |
| OJ-V10 | Studio 一期平台生产能力仍为 `NOT_IMPLEMENTED`，但后端轨 A 探针须按 API/DB/评测同 ID 取证；不计原生前端 E2E。二期施工后 workflow 发布 mode、掩码、可变行/游标、DSL 与实走路径、查询/UI/ACL 逐门通过 |
| OJ-V11 | AI 洞察每条结论含目录 ID/窗口/样本/来源/规则版本/证据引用，缺证据则不生成业务结论 |
| OJ-V12 | 上游、本地、业务侧缺口均有唯一 owner、期次和验收证据，不以“框架支持 OTel”替代逐信号验收 |
| OJ-V13 | Lifecycle/Terminal 公共模块不依赖 `finance/icbc_shanghai` 类型；Rail+SSE 与第二套 source/outcome fixture 通过同一合同 |
| OJ-V14 | Langfuse/Tempo 只作可选 sink：关闭时零外部调用，故障时本地数据完整；外发前脱敏，UI 标来源/采样/保留并可深链 |

---

## 12. 风险与问题跟踪

| ID | 风险/问题 | 处理 |
|---|---|---|
| OJ-R1 | 六仓浅克隆导致版本/分支结论漂移 | G0 fetch/depth 记录 + BOM 门 |
| OJ-R2 | Java/Python schema 与会话键持续分叉 | flavor/version 选 profile；兼容矩阵回归 |
| OJ-R3 | 直读 Studio 表受 schema 演进影响 | 二期前 schema diff；优先推动稳定 API/CDC |
| OJ-R4 | trace 采样导致回放/业务统计不完整 | 双平面；可靠事实独立对账 |
| OJ-R5 | “页面能打开”被误判为能力完成 | OJ-V* + 专项用例按信号与语义验收 |
| OJ-R6 | 上游贡献周期不可控 | 本地兼容适配先交付，上游 PR 不作为一期阻塞 |
| OJ-R7 | `dev/enterprise_kub` 能力被误当当前主线 | 仅作参考；当前能力只按 BOM 中目标分支声明 |
| OJ-R8 | Langfuse OTel 属性与 API 随版本变化 | sink projection 带版本；兼容测试覆盖会话键等已知漂移，禁止复制 v3 配置作长期合同 |
| OJ-R9 | 外部 sink 的采样、延迟和保留与本地不同 | UI 显式来源/最后成功/采样/保留，不静默合并数量或把外部缺失判成本地缺失 |
| OJ-R10 | Studio 原生能力被误判为平台已接入；workflow 发布 `mode=1`、评测 trace 关联、源表终态更新不明 | 一期 W4a 原版后端认证 API 安全探针（无 Studio 前端）；二期 W4b 生产门逐项 RED/GREEN。需 Studio 只读生产同构 DB、发布运行样本与写入时序；无则 BLOCKED |
| OJ-R11 | Finance 没有权威终态/receipt，客户 Collector 未提供现场配置 | 由业务侧提供非生产真实交易 receipt/失败与重试样例；客户提供 EE 渲染 ConfigMap 与探针权限。缺外部真值不伪造 PASS |
| OJ-R12 | `.16` 交付线与 `.17` 补丁/上游 develop 混装 | 当前 BOM 固定 `.16/930`；`.17` 单独核 artifact provenance/CI 与 API diff 再迁移。兼容补丁必须对应交付版本重测 |

---

## 12A. 追认与口径统一记录（2026-09-29 闭环）

> 本组为**第二轮联合审核报告**（`docs/reviews/observability/71-72与测试件第二轮联合审核报告-20260929.md`）§5「待主人追认项」与 §2.5「数据面口径冲突」的**落地结论**，状态由「待追认」改为「已追认 / 已统一」。

| 项 | 处置 | 依据 / 证据 | 状态 |
|---|---|---|---|
| **`OJ-DD-10`** | **追认**：Rail 不是 Java 专属 | `00 R-33`；工作树 `c7e844b` 的 `openjiuwen/core/single_agent/rail/base.py:633` 实测 `class AgentRail(ABC)`、**11 个 async 钩子**；官方自带 `harness/observability/rail.py`。**基线绑坐标写**（已标注更新的 `1fd577c` 为 651 行、并记"曾出现 12 钩子误计"） | ✅ 已追认 |
| **`OJ-DD-11`** | **追认**：`jiuwenswarm` 新一代本地轨迹库**按两态写**，新增 `R-34` 且**不作废 `R-17b`** | `00 R-34`：远端 `dev-stable@13178e69` 有 `jiuwenswarm/observability/` 10 模块（`store.py` **2,235 行**、`_SCHEMA_VERSION = 3`、SQLite 为真值**不外发**）；我方工作树 `f38d72ba1` **该目录不存在**。原对象（企业线 `dev/enterprise_kub`）与新一代（`dev-stable`）**不是同一对象** ⇒ 两条线**禁互相作废** | ✅ 已追认 |
| **`OJ-DD-12`** | **追认**：撤回「`ENABLE_EXTERNAL_OTEL` 印证外送」；`deploy/observability/` → Collector → Langfuse 仅参考样例 | `00 R-35①`：该开关随 `deploy/enterprise/`（55 文件）在远端整体消失，`ENABLE_EXTERNAL_OTEL` 远端**零命中**。**前置条件（数据面措辞冲突）已由 `§3.6` 解决** ⇒ 本条追认生效 | ✅ 已追认 |
| **`§2.5` 数据面口径冲突** | **统一为 `§3.6` 唯一标准表述**；`71 §3.5④` 的「绝对判断作废」与 `00 R-35②` 的「应写数据面不重叠」两句**同时停止单独引用** | `71 §3.6`（本批新增）；`00 R-35②` 同行已挂指针 | ✅ 已统一 |

**追认后的引用纪律**：

1. 三条决策此后按**已定案**引用，不得再写「待追认」。
2. 涉及「上游观测应用与我方关系」的**任何**表述，**只准引用 `71 §3.6`**；不得单摘 `71 §3.5④` 或 `00 R-35②`。
3. `OJ-DD-10` 的钩子数 / 行号**必须连同基线坐标一起引用**（`c7e844b` = 633 行 / 11 钩子）。
4. 本条与该组决策**不改变**任何探测结论；`OJ 94 条` 专项与共享 T0 135 条**仍未逐案准出**。

---

## 13. 决策记录

| 决策 | 结论 | 状态 |
|---|---|---|
| OJ-DD-1 | 采用契约中枢 + 遥测/可靠事实双平面 | 已定案 |
| OJ-DD-2 | 保留现有五大页面与链路三视图，适配优先放采集侧 | 已定案 |
| OJ-DD-3 | 新建 `71/72` 统一七仓施工口径，`51/52/59` 降为历史专项 | 已定案 |
| OJ-DD-4 | 一期高码施工 + Studio 后端/API-only 轨 A 可行性探针；二期 Studio 路线 A 生产接入 | 2026-09-29 用户已确认一期纳入；生产期次未提前 |
| OJ-DD-5 | OpenJiuwen 能力按 producer flavor/version 选择，不按仓名猜 | 已定案 |
| OJ-DD-6 | 上游补可移植信号、本地补治理、业务侧补业务真值 | 已定案 |
| OJ-DD-7 | AI 洞察规则先行、证据白名单、LLM 只解释且只读 | 已定案 |
| OJ-DD-8 | Rail 与 SSE 拆为 Lifecycle Source / Terminal Outcome 两个公共 SPI；finance/icbc 仅为首批 Profile | 2026-09-27 主人确认 |
| OJ-DD-9 | Langfuse/Tempo 采用可选 fan-out sink；首期镜像+健康+深链，本地保持权威，联邦查询另立专项 | 2026-09-27 主人确认 |
| **OJ-DD-10** | **Rail 不是 Java 专属**：`LifecycleSourceAdapter` 首批实现含 **Python `agent-core` AgentRail** + Java `finance` Rail 两组；G-LIFE 不再单点压 `finance` | ✅ **2026-09-29 主人追认**（原「待主人追认」）；证据 `00 R-33`：工作树 `c7e844b` 实测 `rail/base.py:633`、**11 个 async 钩子**（更新的 `1fd577c` 为 651 行）；官方自带 `harness/observability/rail.py` |
| **OJ-DD-11** | **swarm 新一代本地轨迹库按两态写**：新增 `R-34`，**不作废 `R-17b`**（对象不同：企业线 `dev/enterprise_kub` vs 新一代 `dev-stable`） | ✅ **2026-09-29 主人追认**（原「待主人追认」）；证据 `00 R-34`：远端 `dev-stable@13178e69` 有 `jiuwenswarm/observability/` 10 模块 / `store.py` 2,235 行，我方工作树 `f38d72ba1` **不存在** ⇒ 必须两态写 |
| **OJ-DD-12** | **撤回"`ENABLE_EXTERNAL_OTEL` 印证外送"**；`deploy/observability/` → Collector → Langfuse 仅是参考样例；**上游审计日志页与我方日志查询有有限功能交集，但不构成功能重叠、也不构成数据面完全无交集 —— 唯一表述见本文 `§3.6`** | 2026-09-29 独立复核（`00 R-35/R-38`）；措辞冲突已由 **`§3.6`** 统一（原"非共享治理/数据面"删） |
| **OJ-DD-13 / Q-40（已裁决）** | **拆分 Studio 期次**：一期只起原版后端、无 LLM 轨 A、认证 API 导入/执行/评测/源 DB 探针；不构建或启动 Studio 前端。二期生产 DB reader→canonical 查询/UI；Studio 是版本化 DSL 优选载体但非唯一图定义来源 | **2026-09-29 用户确认锁 1 丙、锁 2 轨 A、Studio 纳入一期**；原生前端与生产接入不得以一期探针代签 |
| **OJ-DD-14** | 当前交付固定 Runtime `0.1.3/Core 0.1.16/930`；`.17/develop` 作为独立兼容迁移，先核 artifact 来源再修 API。`.17` core 会话键补丁不可算 `.16` 已实现 | ★2026-09-30 主人**追认定案**：**继续钉 `.16/930` 为当前交付基线**；上游 `runtime-1.4 × core-0.1.17` 签名不配套（1 处主代码 + 9 处测试）主人已单独提 issue ⇒ 我方不改上游、不为本次升级引入不可构建风险。要用 `.17` 的 `OtelRail:65` 并发修复，须按"独立 `.17` 构建线 + `.16` 兼容分支"另批排期（十处适配清单见 `72 §M OJD-27-R`；留档 `docs/reviews/observability/上游缺陷-runtime-1.4与core-0.1.17签名不配套-20260929.md`）。上游 CI 状态仍未核，本条不外推 |
| **OJ-DD-15（2026-09-30 已裁决）** | **空 `systemKey` 的语义按 API 调用类型二分，服务端不实现"默认系统"兜底**：**列表/聚合类**（大屏、指标曲线、Trace 列表、会话列表、日志查询、告警列表）空值 = 授权可见系统**全集**，跨系统结果逐行带 `system_key` 且响应回显 `applied_systems`；**详情/深链类**（Trace 详情、会话详情与回放、对象级读取）按**对象级授权**，无权返回 **404 而非 403**（防枚举）并在审计记真实拒绝原因；两类的 `systemKey` 参数**只能收窄、不得扩大**服务端解析的授权集合 | 主人「采纳二分口径」。替代同日首版"一刀切默认拒绝（空值 = 授权默认系统）"，该首版会把大屏与多系统总览锁死在单系统。**权威落 `00` R-41 与 `00 §3` I-14**，契约见 `55 §6`/`§8`（v1.2），施工落点见 `72 §F4`/`§N.2.2`（v1.16）。★附带效果：`TC-QRY-01`（指标查询空值 ⇒ 两系统合并、每行带 `system_key`）重新成立，无需改用例。**遗留挂账**：`applied_systems` 回显与详情越权 404 两条新判据在现有用例集**无对应 ID**，补用例会动 T0 的 133 → 135 基数 ⇒ 待主人单独批准 |
| **OJ-DD-16（2026-10-03 已裁决）** | **上游七仓变更影响评审的五项裁决**：① 四条口径变动全部采信并同批落文（`00` R-37/R-42 补注 + R-51～R-53）；② Java 交付基线**维持 `.1.3/.16/930`**（OJ-DD-14 不动），930 线 `OtelRail` rootSpan 并发串链缺陷从隐性规避改**显式挂账**，`OJ-JAVA-07`（P0）守门、禁串行冒充通过；③ Python 一期**仍走 Collector（方案 A 默认不变）**，官方 OTLP/JSON 编码器立项为**方案 B 探针**，远程投递未经端到端证实不得切换默认；④ **批准修 BOM 工具**（补 `ls-remote` 远端 tip + `DRIFTED` 标记 + SDK 双处判版），属我方工具、随 B1 后续包实施；⑤ studio-2.0-1030 **只立项跟踪**（BOM 增记状态行 + 上游主线切换/发版即触发重估），不立项施工，一期探针仍钉 develop@ba3826e；solution 四件套列入可抄清单（§3.7）并批准 0.5 pd 专项对比 | 主人委托评审《jiuwen七仓变更影响分析 1003.md》并授权代为决策。上游事实逐项独立复核成立（核验证据见 `00` R-51～R-53）；施工落点 `72 v1.20` OJD-52～55，测试侧以"上游变更子检查"附录承接（不增 94/135/SP8 正式 ID）；本条不改变既有 OJ-DD-1～15 的裁决与 owner |
