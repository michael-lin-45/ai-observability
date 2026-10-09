# LangChain／Dify 可观测适配设计 · 评审与裁决记录（1005）

| 项 | 值 |
|---|---|
| 文档类型 | 评审记录（`docs/reviews/observability/`） |
| 日期 | 2026-10-05 |
| 评审对象 | 设计：`57`、`58`、`73`、`74`、`60`、`53`；测试：`LangChain与LangGraph适配-测试方案/用例-0922`、`Dify适配-测试方案/用例-1003`；交付说明 `LangChain 复核 + Dify 设计三件套.md` |
| 评审人 | 小猫咪（AI 搭档），按主人授权「非原则性问题自行裁决并知会」 |
| 结论 | **8 份文档整体合理，全部保留并就地更新，无需重写**；发现 7 项实测缺陷/阻塞（P-1～P-7）；裁决 11 项待办（LC-Q1～Q5、DFY-Q1～Q6） |
| 本轮落地 | 详见 §5（跨框架共享判定 + `dify-v1.yaml` + 前端 Dify 正文键 + 离线验证 22+ 条） |

> 本文只做「评审 + 裁决 + 遗留」。口径类改动同批写入 `57/58/73/74` 的「问题处理及跟踪记录」与 `design/00` 索引；未同步索引视为未完成（`AGENTS.md` §4）。

---

## 1. 总览结论

| 文档 | 结论 | 动作 |
|---|---|---|
| `57` LangChain 总体设计 v1.2 | **合理**。13 条事实以 wheel 解包 + 官方文档复核，方向（三条通道 + 一类拓扑来源）成立 | 就地补记录（LC 裁决、幽灵 ID 更正） |
| `58` LangChain 开发详设 v1.2 | **合理**。落点、纪律、完成判据齐全 | 就地更正 2 处硬缺陷（P-1/P-2） |
| `73` Dify 总体设计 v1.0 | **合理**。核心判断「接真源 + 补脱敏 + 改键判定」正确 | 就地填入 6 项裁决、修正采样口径前提 |
| `74` Dify 开发详设 v1.0 | **基本合理，有 1 处会静默失效的键名错误** | 就地更正（P-2）、补「无实例依赖」的可施工边界 |
| `60` 四核心功能跨框架落地可行性 | 已为上游口径文件。Dify 列「只跟踪」由 `73 §5` 取代，登记为指针 | 不需改正文；`00 §1` 已登记 |
| `53` 观测台技术画像与分平台接入清单 | 画像层清单，`73 §1` 已引用 | 无需改 |
| LangChain 测试方案/用例（140 条/14 组） | **合理**，分层与门禁清晰 | 补「无实例可跑的边界」标注 |
| Dify 测试方案/用例（132 条/14 组） | **合理**，双路掩码与三方对账设计到位 | 补阻塞项细化（BL-DFY4/5） |

**总判断**：三件套（`73`/`74` + Dify 测试两件）不是「写得不对」而是「裁决未批 + 关键前提未实测」，属于**正常的设计出稿态**。因此本轮**不重写**，只做三类事：① 裁决填坑；② 更正实测硬缺陷；③ 把不依赖外部实例的部分先开发出来（否则文档再准也停在纸上）。

---

## 2. 逐份评审要点

### 2.1 `57` / `58`（LangChain 二期）

**成立的部分**：`langchain-core` 源码 0 处 opentelemetry 引用 ⇒「不是 LangChain 支持 OTel，是 LangSmith SDK 支持」这一判断是本设计的根基，正确且非平凡。由它推出的「必须自建 recorder」也成立（token/成本是 span attribute，`spanmetricsconnector` 派生不出）。`langsmith.trace.session_id` = project（绝不当业务会话键）这条是防串会话的关键，`58 §A2` 用「缺失即拒发告警、不发 UNKNOWN」兜住了，与 `DD-L11` 一致。

**需补充的三点**（已就地写入）：

1. **`forbidden_metrics` 不能写幽灵 ID**（P-1，详见 §4）。
2. **profile 里 `redaction:` / `span_kind:` 两块当前无消费者**（P-2/P-3）——写进去是文档性声明，真正生效的掩码在 Collector transform、前端 `maskSensitiveText`，以及 DB 路导出器。设计里「三方同源常量」的表述必须显式说明「profile 不是执行点」，否则后来者会以为改了 YAML 就改了行为。
3. **执行前提已变**：`57 §状态` 写「已有本地 SDK 级局部施工」，但实测 `adapters/langchain-py/.venv` 是**空壳**（只有 `Scripts/`，无 `Lib/site-packages`）⇒ 当前环境**无法复现**锁定 SDK（1.2.9 / 0.13.0 / 1.6.4）的本地运行。`G-L1`「双轨各跑通一条完整业务链路」在装包前**不可执行**，报告须标 `BLOCKED`，不得沿用旧结论。

### 2.2 `73` / `74`（Dify 三期）

**成立的部分**：把 Dify 定性为「**有事实库、但只吐一条半残 trace**」抓住了与 LangChain 相反的症结，据此得出「不建 recorder、指标从 DB 投影」是正确取舍。三个"最危险"点都点到了：

- `OTEL_SAMPLING_RATE` 默认 **0.1**（比 LangSmith 的 100% 恶劣）⇒ 真源归 DB；
- `gen_ai.span.kind`（Dify）与 `gen_ai.span.type`（LangSmith）**键名不同、值域也不同** ⇒ 必须联合判定；
- **CE 无进程内脱敏** ⇒ 正文两路裸奔，掩码责任全在我方。

**需更正/补充的四点**：

1. **`74 §B` 的 `pii_value_mask` 是无效键**（P-2）。加载器 `SemanticMappingRepository.compile()` 只读 `profile / source_namespace / alias_groups / match_rules / value_formats / governed_key_groups`，**不读 `redaction` 这一块**（全仓 Java 主源码 grep `redaction|governed_io_keys|mask_value_patterns` 零命中）。且 `pii_value_mask` 与既有 `mask_value_patterns` 命名不一致。已改为后者的形状并把 `input.value`/`output.value` 写进 `governed_io_keys`（保持与 `langchain-v1` 同构），同时在 YAML 顶部加注：**该块仅为声明，执行点在别处**。
2. **`strip_prefixes` 需含 `gen_ai.`**：`74 §B` 只列 `["dify.", "node."]`，但 `74 §A1` 又要求投影走 canonical 语义名（`gen_ai.client.operation.duration`）。两者不一致会导致 `match_rules` 匹配不到。已落为 `["dify.", "node.", "gen_ai."]`，与 `langchain-v1.yaml` 实际形态对齐——这也正是「与 recorder 同一套 match_rules 链、不重复造指标」的落点。
3. **`REL-016` 缺映射规则**：`73 §5` 承诺「`REL-016` 请求量 → DB `messages` 计数 → 亮」，但 `74 §B` 的 `match_rules` 没有对应条目。已补 `dify.request.count → REL-016`。
4. **QLT 反馈族落地**：`73 §5` 说「具体 ID 施工首日对 96 条目录核」。本轮已核实：**`QLT-021` 答案点赞数、`QLT-022` 答案点踩数、`QLT-023` 有评价回答覆盖率**三条存在 ⇒ `DFY-Q5` 从「建议接」变为**可执行**，已写入三条 `match_rules`。

### 2.3 测试方案/用例

**LangChain（140 条/14 组）**：分层（离线 AST/端口 → 真实 SDK → Collector → 平台 → 浏览器）与「fake 轨不判 token、真模轨判 usage」的双轨纪律正确。缺一个前置说明：**离线 22 条通过 ≠ 二期验收**，方案 §2 已写了这句，但没写「在当前无 Docker、空 venv 的环境下，哪些组可跑」。已补。

**Dify（132 条/14 组）**：`QD1～QD10` 与「两路分别出证」（Collector 路 vs 拉取器路）是本方案最有价值的设计——因为 Dify 的 DB 数据**不过 Collector**，单路掩码必然漏。`§4 关键测试数据` 把 TTFT 与键名回填列为「先实测再定案」也正确。需补：`BL-DFY4/5` 应升级为**硬阻塞**（见 §4 P-5）。

---

## 3. 裁决（11 项，已按授权自行判断）

裁决原则：① 不造假（`I-4`：不可得显示 `NOT_IMPLEMENTED`/`WAITING_*`，禁止 0）；② 单一真值源（不双计）；③ 不做会击穿既有治理的动作（目录发布闸门、核心内核改动）；④ 优先「不依赖外部实例即可验证」的路径。

| # | 事项 | 原建议 | **裁决** | 理由与落地 |
|---|---|---|---|---|
| **LC-Q1** | `ai.agent.model.call.count` 等新目录项是否一期随 openJiuwen 一起建 | 是（一次登记两次收益） | **驳回「新增」，改为不新增** | 实测 96 条目录中**无** `ai.agent.model.call.count`，且 `AGT-020/021/022` 也不存在（§4 P-7）。目录是工作簿生成的单一真值（`36`），新增须改工作簿并走发布闸门，而**当前发布闸门本身被堵**（记忆待办：`instrumentDescription` 96/96 缺，`publish` 必抛）。在闸门修好前新增目录项不可执行，只能 `UNMAPPED` 台账。`gen_ai.client.operation.count` 因此不映射；`REL-018`（模型调用错误率）在本来源标 `WAITING_SOURCE`。 |
| **LC-Q2** | Demo 是否必须含 RAG 节点与业务事件 | 必须 | **接受「必须」，但分两步走** | 目标形态必须含检索节点（否则 RAG 族永远不可验）。落地上：**先交不含 RAG 的可跑载体**（离线契约 + 锁定 SDK 后补检索节点），RAG 用例在检索节点接入前标「未执行」，不预设通过。 |
| **LC-Q3** | 日志通道：应用侧 OTLP logs vs exception 派生 | 前者（能力完整） | **接受前者，但本期只承诺「进程内记录 + 通道化接口」** | 信创环境可能禁装 SDK，所以「派生 + `WAITING_SOURCE`」必须保留为降级预案且**要真写出来**（不能只在文档里提）。不把该选型写成「已定」，因为部署环境未确认。 |
| **LC-Q4** | LangGraph Server 指标本期是否接 | 不接 | **同意不接** | `lg_api_*` 属基础设施类，2026-06-30 已迁 OTel Prometheus client（秒→毫秒、`_total` 后缀），接入须重写采集口径。二期范围外，登记为可选增强。 |
| **LC-Q5** | 三包是否升级到上游最新 | 不升 | **同意不升，且升级探针的验收物要加一条** | 锁 1.2.9 / 0.13.0 / 1.6.4 完成二期。0.14.x 连续变更 OTel 导出（prompt/completion JSON 字符串化、`tool_call_id` 修复）⇒ 探针除 `G-L2` 对账 + MAP 回归外，**必须新增「0.14 序列化兼容」用例**（掩码正则对 JSON 字符串仍命中、瀑布属性解析不破）。`DD-L12` 已有此条，裁决为「确认执行」。 |
| **DFY-Q1** | 指标来源：DB 直读 vs Console 统计 API | DB 直读 | **同意 DB 直读** | Console 8 端点口径是人家的聚合值、无明细不可回放。代价是 PG 只读账号（需运维配合）。**追加约束**：只读账号必须做到 `default_transaction_read_only` 级别 + 最小列 + `created_at` 增量游标 + 限速，且**启动 schema 校验失败即拒启**（不静默空转）。 |
| **DFY-Q2** | 会话键：`conversation_id` + 通道 D 上报映射 vs 塞 `user` 字段 | 前者 | **同意前者** | 把业务会话塞进 `user` 会污染语义且不可对账。**追加约束**：映射缺失时**拒发 + 告警 + 台账**，不得发 `UNKNOWN`、不得推断（同 `58 DD-L11` 纪律）。 |
| **DFY-Q3** | `RUN-004` TTFT 是否承诺 | 先探针 | **同意：探针前维持 `NOT_IMPLEMENTED`** | Dify 1.17.0 起有 TTFT spans，但属性形态（duration / attribute / event）文档未写。探针未过前不得亮、不得用总耗时冒充。**注意**：1.17.1 是本设计锁的版本，探针须在该版本实例上做。 |
| **DFY-Q4** | `http.server.*` infra 指标是否接 | 不接 | **同意不接** | 同 LC-Q4 处置，非 AI 语义，目录外。登记为可选。 |
| **DFY-Q5** | QLT 反馈族是否借 `message_feedbacks` 点亮 | 是 | **同意，且已可执行** | 本轮核实 `QLT-021/022/023` 三条在目录中真实存在（§2.2-4）⇒ 不再是「待核」，已写入 `dify-v1.yaml` 三条 `match_rules`。这是 Dify 接入相对其余来源的**最大增量价值**（全项目唯一真实用户反馈真源）。 |
| **DFY-Q6** | 排期：Dify 三期与 LangChain 二期并行 or 串行 | 串行 | **改为「判据串行、施工可并行」** | 原建议「先收口 LangChain 二期再开 Dify」在工程上代价过高：Dify 的**离线可测件**（profile、DB 导出器纯逻辑、DSL 夹具、kind 联合判定）与 LangChain 二期无资源冲突。裁决为：**有依赖的判据必须串行**（Dify 的 kind 联合判定叠加在 LangChain 二期同一函数上，须待其改造完成并过 `G-L2` 后回归），**无依赖的采集侧构件可并行开发**。这样既不互相牵扯，也不空等。 |

### 3.1 关于「待裁决看不懂」的说明

主人提到这些「待裁决」条目看不懂、决策不了。本次逐条裁决时我把判据压成了四句话，供后续同类判断复用：

1. **会不会造假？** 会 ⇒ 一律选「诚实缺失」（`NOT_IMPLEMENTED`/`WAITING_SOURCE`），不选「先填个数」。
2. **会不会双计？** 会 ⇒ 定唯一真源（Dify 归 DB、LangChain 归 recorder），另一方只做交叉核验。
3. **会不会击穿既有治理？** 会 ⇒ 不做（如新增目录项要过发布闸门，闸门本身坏着就先不动）。
4. **能不能现在就验证？** 能 ⇒ 先做（不依赖外部实例的先交付，把外部依赖项单独标 `BLOCKED`）。

---

## 4. 新发现问题（本仓实测，非推测）

| # | 问题 | 证据 | 处置 |
|---|---|---|---|
| **P-1** | **幽灵 ID `RUN-013`**：`58 §B` 的 `forbidden_metrics` 与 `57 §5` 表格引用了 `RUN-013`，但 96 条目录中**不存在**该 ID | `grep -c "RUN-013" src/main/resources/observability/metric-catalog-v1.yaml` → `0` | 已从新增的 `dify-v1.yaml` 中剔除；`57`/`58` 就地加注更正。注：`forbidden_metrics` 里写幽灵 ID **不会**导致启动失败（校验只查 `match_rules` 侧），故此前静默 |
| **P-2** | **profile `redaction:` 块无消费者**：全仓 Java 主源码 grep `redaction` 或 `governed_io_keys` 或 `mask_value_patterns` **零命中** ⇒ `74 §B` 写的 `pii_value_mask` 键不会被任何代码读取，写了等于没写 | grep 实测；`SemanticMappingRepository.compile()` 只读 6 个顶层键 | `74 §B` 更正为 `redaction.mask_value_patterns` + `redaction.governed_io_keys` 形状（与 `langchain-v1.yaml` 同构），并在 YAML 顶部显式声明「本块为声明非执行点」；真正的双路掩码落点写清（Collector transform / 导出器 `mask.py` / 前端） |
| **P-3** | **profile `span_kind:` 块同样无消费者**：`SemanticMappingProfile` record 无该字段 | 读源码确认 | 保留为文档性声明（可供导出器/前端读取），但不得据它断言「kind 判定已配置生效」；实际判定在后端 `normalizeSpanKind` |
| **P-4** | **仓库里的「低码 Demo」是 agent-studio schema，不是 Dify DSL**：主人记忆中的「dify 工作流 DEMO json」实为 `docs/reviews/observability/evidence/studio-lowcode-demo/*.v2.json`，节点 type = 1/2/4/5/9（Start/End/Condition/Code/HTTP），是 openJiuwen Studio 的格式。全仓 `find` 与 `grep`（含 `tmp/`）**不存在任何 Dify DSL / chatflow / docker-compose.dify 文件** | `find . -iname '*dify*'` 仅命中 3 份设计文档 + 2 份测试文档 | Dify Demo 载体须**新建**（`demo/credit-mall-dify/`）。Studio Demo 的整改思路（本地只读 fixture + 显式 `outcome` 终态 + 无资金语义 + `sessionId`/鉴权/SSE）可**直接复用**到 Dify 的 `gateway_stub.py` |
| **P-5** | **本机无 Docker**：`docker --version` → `command not found` ⇒ Dify CE 1.17.1 实例无法起 | bash 实测 | `G-D0～G-D5` 全部 E2E 门 **BLOCKED**；`DFYD-1`（键名/列名实测回填）无法执行。因此本轮改走「**无实例依赖件先行**」路径（见 §5），并把 `BL-DFY4/5` 升级为硬阻塞写明 |
| **P-6** | **`adapters/langchain-py/.venv` 是空壳**（只有 `Scripts/`，无 `Lib/site-packages`）⇒ 锁定 SDK 的本地运行不可复现 | `ls` 实测 | LangChain 的 `G-L1` 双轨运行标 `BLOCKED`（需先装 `requirements.lock` 三包）。离线契约测试（22 条）不受影响 |
| **P-7** | **`AGT-020/021/022` 与 `ai.agent.model.call.count` 均不在 96 条目录** | grep 实测（0 命中） | 与 `LC-Q1` 裁决联动：不新增、不映射、走 `UNMAPPED` 台账；`DD-L1`/`DD-L9` 由「挂账（依赖一期）」改为「**已裁决：不新增**」 |

---

## 5. 本轮已落地（代码 + 验证）

| 项 | 位置 | 验证 |
|---|---|---|
| **跨框架 span kind 联合判定** | `TraceQueryService.genAiSemanticKind`（新增 `gen_ai.span.kind` 探测 + Dify 四值域 `LLM/RETRIEVER/TOOL/TASK`；两键同在以 Dify 键优先并 `log.warn`） | `TraceWaterfallSemanticTest` 新增 4 个用例；**14/14 PASS**，告警路径实测触发 |
| **Dify profile** | 新建 `semantic-mapping/dify-v1.yaml`（`dify./node./gen_ai.` 剥离、`RUN-005/011/012`、`REL-016`、`QLT-021/022/023`、forbidden 5 条、session 走 `conversation_id`） | 新建 `DifySemanticMappingProfileTest` **8/8 PASS**；仓库加载全部 profile 成功（profile 非法会使所有相关测试失败，天然回归锁） |
| **前端认 Dify 正文键** | `tvdModel.js` `pickSpanIo` 新增 `input.value` / `output.value`（优先级最低，受治理键仍优先） | `tvdModel.test.js` 新增 4 个用例（vitest） |
| **目录实测基线** | 核实 96 条目录中 `RUN-013`、`AGT-020/021/022`、`ai.agent.model.call.count` 缺失；`QLT-021/022/023` 存在 | 记录于 §2.2 / §4，供 `73 §5` 承诺表直接引用 |

**未落地（明确挂账，非遗忘）**：`adapters/dify-db-exporter/`（DB 导出器）、`demo/credit-mall-dify/`（Chatflow DSL + `gateway_stub.py` + compose）、`recording-rules.yml` 的 `source=dify-db` 隔离段。原因：均需 Dify 实例或 Docker 才能端到端验证（P-5）；纯逻辑部分可在下一轮先行开发并离线单测。

---

## 6. 遗留问题清单（供讨论）

| # | 问题 | 需要主人决策？ |
|---|---|---|
| Q-1 | **指标目录发布闸门被堵**（`instrumentDescription` 96/96 缺，`publish` 必抛）已影响 `LC-Q1`。是否优先修闸门，使未来「新增目录项」成为可能？ | 需知会，不阻塞本轮 |
| Q-2 | **Docker 环境**：Dify 三期若要进 E2E，必须能起 CE 1.17.1 实例。是否可在本机/内网提供 Docker 或等价容器运行时？ | **需要主人确认** |
| Q-3 | **LangChain 二期是否本轮就装 `requirements.lock` 三包**跑通 `G-L1` 双轨？（会改动 `adapters/langchain-py/.venv`） | 需知会（默认：先不装，等一期收口） |
| Q-4 | `57 §状态` 称「已有本地 SDK 级局部施工」，但实测 venv 空壳。是**环境被清理**还是**当时用了别的解释器**？影响 `LCD-8` 结论可否沿用 | 需核实，影响历史结论 |
| Q-5 | Dify 的 `OTEL_SAMPLING_RATE` 服务端默认 0.1 属上游缺陷（LangSmith 是 100%）。是否在部署清单外用 Collector 侧加「采样率断言告警」（trace 条数 ≈ DB 消息数，偏离即告警）？ | 已有 `CFG-D-02` 用例，裁决为**采纳并升格为常驻告警** |

---

## 7. 变更记录

| 日期 | 变更 |
|---|---|
| 2026-10-05 | 首版：8 份文档评审结论、11 项裁决、7 项实测发现、本轮落地清单与 5 项遗留 |
