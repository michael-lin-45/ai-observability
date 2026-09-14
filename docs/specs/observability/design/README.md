# AI 业务可观测开发设计包

版本：v1.1（2026-09-12）

本目录把业务规格转换为可编码、可测试的技术契约。若文档冲突，优先级依次为：

1. `docs/specs/架构讨论/Session埋点方案-最终整合版-0825.md`（Session ADR）；
2. `docs/specs/AI业务可观测落地设计规格-v1.5-Trace详情视觉升级-0829.md`（总体规格；更早小版本在 `docs/specs/backup/`）；
3. 本目录开发设计；
4. 现有实现细节。

## 文件索引

| 文件 | 直接用途 |
|---|---|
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

配套测试资产位于 `docs/tests/observability/`。正式测试结论只能写入后续生成的测试报告，报告模板中的状态不得预填为“通过”。

## 开发入口

- 主应用：Session 事件生产、事务 Outbox、Graph 三级 Trace、指标 Recorder、脱敏与 PayloadStore。
- observability backend：Inbox/Materializer、Trace/Metric/Log 查询、Prom/SQL adapters、告警与洞察证据。
- observability frontend：沿用自研统一 UI，展示 Session/Trace 关联、Graph Span、数据来源与实现状态。
- 基础设施：OTel Collector、Prometheus、Redis；Kafka/Flink 不作为 DEMO 启动依赖。
