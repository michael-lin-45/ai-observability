# AI 业务可观测开发设计包

版本：v1.1（2026-09-12），索引页更新 2026-09-22

> **⚠️ 施工前必读 `00-现行口径与作废条款索引-0922.md`**：本目录内多份文档按时间累积，早期结论部分已被更新（如内容策略三档 → 档④、`52 §B1` Java 常量 → profile、`§B2` 一刀切准入 → 台账）。**读到本表/索引中标为"已作废"的表述即视为过期文本**，以实现索引与最新编号文档为准。若你正在改某处口径，**同一批必须更新该索引**。

本目录把业务规格转换为可编码、可测试的技术契约。若文档冲突，优先级依次为：

0. `00-现行口径与作废条款索引-0922.md`（议题级口径归属，先查这条）；
1. `docs/specs/架构讨论/Session埋点方案-最终整合版-0825.md`（Session ADR）；
2. `docs/specs/AI业务可观测落地设计规格-v1.5-Trace详情视觉升级-0829.md`（总体规格；更早小版本在 `docs/specs/backup/`）；
3. 本目录开发设计（**编号大者优先**，`60` 的可行性裁决晚于 `50`/`59` 的效果判断；`55`/`56` 晚于 `51`/`52` 的中台落点）；
4. 现有实现细节。

## 文件索引

| 文件 | 直接用途 |
|---|---|
| `00-现行口径与作废条款索引-0922.md` | **施工前必读 · 议题级口径归属**：现行权威文档表、R-1~R-7 已作废表述→现行替代（内容策略档④、`OTEL_REDACT_*` 保持 False、撤销正文删键、映射改 profile、准入一刀切误杀、恒真 CI 断言、environment `upsert`→`insert`）、I-1~I-6 不变式、四平台能力速查（LangChain 只产 traces / LangGraph 拓扑仍须取 API / openJiuwen 6 条无映射 / Dify 采样 0.1）、编号规则 |
| `01-开发架构与模块边界.md` | 约束模块职责、依赖方向、Span Owner、运行 profile 和实施顺序 |
| `02-接口与事件契约.md` | 固定 SessionEvent、查询 API、状态码、幂等和兼容规则 |
| `03-数据模型与信创适配设计.md` | 固定逻辑表、索引、留存、加密与数据库方言隔离边界 |
| `04-配置与部署剖面.md` | 固定 demo-prom、demo-sql、prod-ha 的组件、配置键和降级行为 |
| `05-指标目录与采集契约.md` | 固定 84 项目录、采集类型、标签基数和直方图口径 |
| `06-Prometheus热层与MetricFact查询契约.md` | 固定 Prom/SQL 解耦、权威事实模型、查询状态与规则验证 |
| `07-Redis弹性缓存与降级契约.md` | 固定 Redis 热缓存边界、命名空间、TTL、故障降级与生产隔离要求 |
| `14-全量播种E2E失败修复-0909.md` | 0909 全量播种后 E2E/种子失败对齐 V10、TVD compact、场景分类 |
| `15-指标可用性盘点与上线方案-0909.md` | 95 项目录可用性：WAITING 分层、AVAILABLE 取数缺陷、可上线波次 |
| `22-可观测页自动刷新与壳层标识-0911.md` | 停留页自动刷新间隔、顶栏刷新事件接通、去掉 P1 DEMO / demo 版本串 |
| `23-总览大屏目录名称与比率展示-0911.md` | 总览比率 `%` 与禁止英文 ID；**标题规则已被 26 覆盖**（改回 title/label） |
| `24-搜索卡片漏斗与兜底拒答指标总体方案-0911.md` | 搜索/推荐卡片曝光、点击、办理启动、成功归因和结构化兜底拒答总体口径 |
| `25-搜索卡片漏斗与兜底拒答指标开发详细设计-0911.md` | 移动端、Agent、观测后端、目录、测试与 E2E 的可施工设计及问题跟踪 |
| `26-总览大屏展示名诊断摘要与曲线-0912.md` | 总览短名、窗口变化曲线、诊断结论条+清单、字典 SLO 为告警真值 |
| `27-理财解读接入RAG知识检索-开发详细设计-0912.md` | 理财解读接入 RAG（知识源 `ProductCatalog`）：点亮 7 项恒零指标、治理解读幻觉、hit_rate 口径修复 |
| `30-AGT-016至019-Skill生命周期埋点-0913.md` | Skill 执行次数/耗时/成功率/加载失败：WAITING_SOURCE 根因与 skill_run 合同 |
| `31-路径图RAG检索流水线排版-0913.md` | 展开原子后 retrieve→rerank→LLM：方案 A 右侧居中（已落地）vs 方案 B 下方+三节点居中（备选） |
| `32-派生指标空窗与购买转化闭环-0913.md` | REL-005/AGT-002/RUN-024 Prom 空窗 SQL 同源派生；点「买入」记 BUS-012 分母；购买流式终态回执与 ACCEPTED |
| `43-观测台跨行移植总体方案-0920.md` | 【已被 45 取代，留档】把本仓可观测能力移植到其它银行 Agent 系统的初版总体方案 |
| `44-分场景移植方案-SpringAI-LangChain与低码平台-0920.md` | 【已被 45 取代，留档】双轴判定与三案细化的中间版本 |
| `45-观测台跨行移植整合方案-v1-0921.md` | **移植主题权威方案**：双轴多形态、接入契约（三入口 + 属性硬/软清单 + 既有 OTel GenAI 归一资产 E-1~E-8）、致命约束、多系统并存与契约显式化为 Phase 0 阻断、PoC 七判据先行、分形态方案与工作量；含对 DeepSeek 两份外部分析的逐条采信与修正 |
| `46-openJiuwen可观测接入可行性与移植方案-0921.md` | 【事实层作废，留档】绑定 `dev/enterprise_kub`：自带 OTel GenAI 原生埋点 ⇒ 提出子形态 B+；F5/F6 与三类治理冲突。dev-stable 上已有 12 处变动，见 48 |
| `47-运行栈迁移openJiuwen可行性与社区共建方案-0921.md` | 【结论已被 48 更新】四段链路框架、三方案对照、效果差异清单、双向共建清单仍可复用；其"需上游 PR 开 rail 注册口"的核心卡点与决策门已被 dev-stable 的 RailManager 推翻 |
| `48-openJiuwen移植重估-dev-stable基线-0921.md` | 【已被 49 取代，留档】dev-stable 首轮重估：包改名 jiuwenswarm、RailManager 免 fork 注入、内容双路径、10240 列宽冲突、Langfuse 3 换代。漏三层仓库与企业版 logs-only，29-48 人日不可作承诺值 |
| `49-openJiuwen移植方案整合版-v2-0921.md` | **openJiuwen 场景现行权威**（48 ⊕ DeepSeek dev-stable 重评估）：六处采信（三层仓库、企业版 traces/metrics 无出口、null-ID 半治理入库、tool 属性双侧逃逸、身份键仅 metrics 管线删、debug/默认密钥/版本差异）+ 保留 RailManager 第四注入路 + 两处反驳（96/96 基线、验证门优先级）；五层可行性、4/21 命中矩阵、方向 A 79-85 pd / B 66 pd、双向清单 J1-J15 与 C1-C12、风险 R21-R25、Q1-Q12 |
| `50-信用卡积分域与openJiuwen双变更-统计可复用与工作量-0921.md` | 换栈(Spring AI→openJiuwen)+换域(手机银行→信用卡积分)双变更下的实测刷新：96 条指标按领域耦合分四桶（仅 34 条领域中立）、实现状态基线 44/35/17、五功能可亮清单与效果折算（大屏 8/19、路径图不可得、日志≈100%；含分功能代码归属 73,786 行实测）、三档复用与两条工作流工作量 |
| `51-手机银行助手迁移openJiuwen-观测落地总体设计-0921.md` | **可施工 spec**：手机银行助手 Spring AI→openJiuwen 的观测迁移。范围边界（不含业务 Agent 重建，验证载体为最小 PoC Agent）、目标架构、S2 出口接管选型、四类契约（属性 / 21 条指标映射 / 会话事件 snake_case 15 字段 / 日志）、分仓交付物、P0-P5 阶段与六道出口门。**⚠️ 分段有效性**：§6.1 内容策略**已改写为引用** `55 §4.4`（档④，原三档作废，见 `§11 MIG-013`）；§10 形态 α（LangChain 挂 openJiuwen 下）已摘除（`MIG-010`）；低码遥测缺失见 `MIG-011`；载体与对账基准见 `59`。其余章节仍为现行权威 |
| `52-手机银行助手迁移openJiuwen-观测落地开发详细设计-0921.md` | **代码级详设**：仓A 扩展包（RailManager 四条装载硬约束、BankGovernedRail 与双路取根 span、会话 sink 落盘重试、provider 扩展）+ 仓B 中台 + 仓C collector 全文；含设计更正（进程内 processor 改为原生开关 + collector 掩码）与工作量下调至 70-78 pd。**⚠️ 2026-09-22 四处已被 `55`/`56`/`59` 修订，以 `52 §F` W-1~W-6 为准**：§B1 映射改 profile 非 Java 常量、§B2 一刀切 return 会误杀改台账+按名解析兜底、§B3 溢出归因更正且拆列归 T0-5（events 分列受 B-1 约束本期不做）、§A4 补 `OTEL_SERVICE_NAME`/`OTEL_SAMPLE_RATE`、工作量与 T0 去重后 T5=62-70 pd |
| `53-观测台技术画像与分平台接入清单-0921.md` | **平台自身画像（对外统一口径）**：三层资产与实测行数（内核去测试 ≈62,700 / 接线层 7,963）、"独立成立 80%"的三处硬编码星号（16 个 `mbank_*`、32 表 0 租户列、110 端点 0 契约）、技术栈全量实测版本表（Spring Boot 3.5.5 / Java 17 / 零 OTel SDK / React 18 / Collector 0.156.0）、三档架构话术与四大架构特征、脱敏三层归属澄清、增强点 P1-P11（第 0-3 期 ≈77-109 pd）、不可摊销适配 A1-A8、最小接入契约 C-1~C-5、六平台逐条接入清单（含 Dify 采样 0.1 致命坑） |
| `54-观测台仓库战略与信创适配路线-0922.md` | **仓库战略与信创路线**：不合上游 master（该建议作废）、`dev-obs-v3` 冻结为 Demo 线、`git filter-repo` 带历史迁出到自建新仓的五步＋三道门禁（G-SEC 安全整改闭环 / G-SCAN 历史级秘密扫描 / G-LICENSE 授权未知）、1,067 文件迁出清单与"路径关键字必漏项"纪律（`PLATFORM_MANIFEST`）、单仓多模块 vs 多仓判据、SSH 双远端身份实测、信创增强 S1-S8（最小 34-49 pd）、换库报价（OceanBase 8-14 / GaussDB 14-22 / ClickHouse 属加分析层且与"不引入新存储"冲突）；含对 `04` `demo-sql` 与信创 HTML `tail_sampling` 两处旧文档失实的更正 |
| `55-观测台多系统并存与语义映射配置化-总体设计-0922.md` | **T0 总体设计**（一期先做，双框架共同前置）：F1-F18 现状事实基线（含两处本轮新发现的代码级矛盾：治理内容键 32768 vs 列宽 4096 且超限**整批 OTLP 失败**；span events 属性被**静默丢弃**）、不变式（本文只立 I-1~I-4 四条，**现行全集八条以 `00 §3` I-1~I-8 为准**）、`system_key` 判定链**五档**（① `producer` → ② **★显式 `system_code` 查 `upstream_system_code`，排在 `service.name` 之前且"带未登记编号不得回退猜"** → ③ `service.name` → ④ `service.name`+env → ⑤ `UNKNOWN`；禁止挪用 `source` 列）、`semantic-mapping/<profile>.yaml` schema（含 P1-a 两项防绑定：命名空间剥离 + `python_repr` 值格式）、`obs_metric_rejection` 台账复用既有 `rejectGovernedPoint`、内容治理 L-a~L-d 四层与绑定规则 B-1、P12/P13 只出接口、**§5.3 `obs_system.upstream_system_code` 新列（★0927）**、T0-1~T0-5 排期 34-50 pd（★0926 追加五项 +13~17 ⇒ **T0 = 47-67**，追加项明细在 `56 §H` 与 `plan §2.2`）、V1-V9 量化验收；§12 **六项批复登记（DD-1~DD-8 + DD-20~DD-25）** |
| `56-观测台多系统并存与语义映射配置化-开发详细设计-0922.md` | **T0 代码级详设**：`obs_system`（含 ★`upstream_system_code` 列与唯一索引、种子显式列清单）/`obs_system_producer` DDL 与 **五档 `system_code` 优先判定链**、★`metric_fact` 指纹无系统维度的静默丢数隐患与 `(system_key,fingerprint)` 复合唯一键解法（指纹算法不动以防升级期重复计数）、`SemanticMappingProfile/Repository` 与五个替换点的逐条等价、`PYTHON_REPR` 受限解析、`obs_metric_rejection` 台账（复用既有 `rejectGovernedPoint`）、**§B7 同义键"键 × 规则"整组覆盖 + `openjiuwen.*` 62 键三档归类 + `jiuwenclaw.*` ×1000 单位判定**、L-c 入库前掩码**四个**插入点（① 属性 ② logs ③ Redis 200 字摘要明文 ④ **★低码表读取器出口复用同一 `IngestMaskingPolicy`**）、**§E4 时钟自检（`CLOCK_SKEW_*`，不就地修正）**、**§F1 G-OTEL-1 客户侧 Collector 闸门 + 可替换 YAML**、spans 拆列与整批失败降级开关、Collector `upsert→insert` 全文、双系统探针、文件清单↔T0-1~5 **+ 追加 0926-1~5**、迁移顺序与回滚前置检查；DD-1~DD-25 决策与挂账 |
| `57-LangChain与LangGraph业务系统适配-总体设计-0922.md` | **二期总体设计**：决定性事实（`langsmith[otel]` **只产 traces**、token 是 span attribute 故 spanmetrics 派生不出、**TTFT 不可得**、`langsmith.trace.session_id` 是 project 不是会话、采样默认 100% 真丢点在队列溢出）+ LangGraph 的 5 个节点键/HITL join key/`checkpoint_ns` 分层与**PULL 边无源节点**限制；五项交付物（profile、**指标 recorder**、collector、Session+HITL 关联、拓扑采集器）；五能力×两形态可得性表（链路追踪按 `60` N5 降为 🔶）；L0-L5 门；49-72 pd；风险 LC1-LC9 |
| `58-LangChain与LangGraph业务系统适配-开发详细设计-0922.md` | **二期详设**：`adapters/langchain-py/` 包结构与配置全表（禁依赖 SDK 默认值、`requires_versions` 与 lock 互校）、recorder instrument↔目录 ID 对照与四条纪律（单记录方/`usage` 缺失不产 0 点/成本自算/基数闸门）、`langchain-v1.yaml` 全文（命名空间剥离 + `python_repr` + `forbidden_metrics`）、Session 15 字段与 HITL `(thread_id,checkpoint_ns,task_id)` 关联、拓扑 `get_graph(xray=True).to_json()` + `path_map` 强制断言 + 骨架⊕实测合流算法、**D-0 必做改 kind 判定与工具键**、Demo 五形态双模载体、10 条完成判据、DD-L1~L6 |
| `59-openJiuwen适配增量-验证载体与低码跟踪-总体设计-0922.md` | **一期 openJiuwen 增量确认件**（不重做 `51`/`52`）：验证载体定案（直接用 dev-stable 本体，`jiuwenswarm chat` 最短路径、`jiuwenbox` 与 `examples/` 均排除、**不建 `stable-obs` 分支**）、遥测默认值实测（`OTEL_ENABLED=False`/`OTEL_EXPORTER_TYPE="none"`/`OTEL_SERVICE_NAME="jiuwenclaw"` 须注册否则全落 UNKNOWN；**`OTEL_SAMPLE_RATE` 默认 1.0，排除 Dify 式丢数陷阱**）、★对账基准实算（对方 e2e 21 条清单 = 内核命中 3 + profile 可亮 10 + 待登记 2 + **6 条无映射缺口**）、对 `52 §B1`/`§B2` 两处回写、低码 SwarmFlow 三条改造与 P12 接口对接、G-T0a/G-T0b/G-对账三门。**§4.1 三条作废映射已按 `60` N2/N8 从 YAML 删除并改写**（不再"保留作对照"）|
| `60-四核心功能跨框架落地可行性-总体设计-0922.md` | **四功能可行性验收基线**（v1.2）：总览 / 指标全景 / 会话回放 / 链路 × 各框架。大屏确定可亮 1/13。§0.1 说明只看本文即可判断能否落地；§0.2 吸收了 `51`/`55` 仍有效的契约与不变式。写代码时 T0 仍看 `55`/`56`，openJiuwen 扩展包仍看 `51`/`52`，LangChain 看 `57`/`58` |

> 编号说明：`57`/`58` = 二期 LangChain/LangGraph 总体设计与详设（2026-09-22 已出稿，按 `60` §0 N2/N5/N8 与 §12 对齐）；`60` 是四功能可行性裁决，冲突时优先于 `50`/`59` 的效果判断。`61` = P13 外部指标补齐通道规范（只定义不采集，**活文档、不在退休范围**）。`62`/`63`/`64`/`65`/`66` = openJiuwen 取证系列（`62` Python 三仓 · `63` Java 两仓 · `64` 末两仓 `agent-runtime-java`+`agent-studio` 与低码通道翻案 · `65` **分支维度**：`agent-core-java@finance` 与 `agent-runtime-java@icbc_shanghai` 工行版 + 可施工埋点落点 · `66` 分支全景与「双线」对比）——**★2026-09-27 五份已全部退休为 7 行占位文件，正文并入 `70`**：概念口径（结论 / 编号 / 方向 / 四元组落笔）**以 `70` 为准**，逐文件行号级证据读 git `7fe93c0` 或 `tmp/debug/retired-0927/`（占位文件内含"正文落点→`70 §x`"映射）。全局口径以 `00` 为准。**下一个可用号 = `71`**（`67`~`69` 未占用；新增文档须在 `00 §5` 续登记）。

配套测试资产位于 `docs/tests/observability/`：openJiuwen 迁移的测试方案与 **99** 条用例（2026-09-22 随档④由 97 条改版，TC-SEC 扩为 18 条含 4 条反向断言）见 `手机银行助手迁移openJiuwen-观测测试方案/测试用例-0921.md`；T0 的测试方案与 **133** 条用例 / **16** 组（P0 **82** · P1 **50** · P2 **1**；演进：0922 首版 80 条 / 10 组 → 0926 随 `56 §B7` 增 TC-KEY 组 10 条 → **0927 随 DD-20~DD-25 与 I-7/I-8 增 43 条**：TC-CODE 9 / TC-MODE 8 / TC-SKEW 8 / TC-LCSEC 8 / TC-GATE 9 / KEY-11 1）见 `多系统并存与语义映射配置化-测试方案/测试用例-0922.md`；二期 LangChain/LangGraph 的测试方案与 **140** 条用例见 `LangChain与LangGraph适配-测试方案/测试用例-0922.md`（验收编号与 `60` §12 的 V-* 对齐，不另起一套）。正式测试结论只能写入后续生成的测试报告，报告模板中的状态不得预填为“通过”。

## 开发入口

- 主应用：Session 事件生产、事务 Outbox、Graph 三级 Trace、指标 Recorder、脱敏与 PayloadStore。
- observability backend：Inbox/Materializer、Trace/Metric/Log 查询、Prom/SQL adapters、告警与洞察证据。
- observability frontend：沿用自研统一 UI，展示 Session/Trace 关联、Graph Span、数据来源与实现状态。
- 基础设施：OTel Collector、Prometheus、Redis；Kafka/Flink 不作为 DEMO 启动依赖。

## 取证文档收敛（2026-09-27）

- **openJiuwen 取证统一读 `70-openJiuwen可观测取证总集-0927.md`**（七仓 @ 分支 @ 版本 @ 是否 fetch 的四元组口径）。
- `62`/`63`/`64`/`65`/`66` 已退休为占位文件（保号防断链）；原文见 git `7fe93c0` 或 `tmp/debug/retired-0927/`。`61` 仍为活文档（P13 外部指标补齐通道规范）。
