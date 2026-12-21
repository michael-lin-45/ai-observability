# openJiuwen 七仓 · 遗留问题可追踪台账（2026-09-29）

> **性质**：把既有差距审核的**叙述式风险**转为**可追踪台账**（带状态 / 责任面 / 验收锚点 / 解除条件）。
> **不重复** `docs/reviews/observability/openJiuwen与LangChain可观测开发验证差距审核-20260929.md`（该文是取证与判据正文）。
> 本文件只解决一个问题：**哪条问题、归谁、卡在哪、什么时候算完。**
>
> **状态值**：`OPEN`（未动）/ `IN_PROGRESS` / `BLOCKED_ENV`（阻塞·环境）/ `BLOCKED_DECISION`（阻塞·待裁决）/
> `WAITING_SOURCE`（等上游真值）/ `SCORE_ONLY`（仅记录，不施工）/ `CLOSED`。
> **禁止**用 `CLOSED` 表示"没测但看起来没问题"。

---

## 0. 总览

| 严重度 | 条数 | 其中阻塞·待裁决 | 阻塞·环境 | 等待上游 |
|---|---:|---:|---:|---:|
| P0 | 7 | 2 | 1 | 3 |
| P1 | 6 | 1 | 1 | 2 |
| P2 | 4 | 1 | 1 | 0 |
| **合计** | **17** | **4** | **3** | **5** |

**当期能否闭环**：P0 中**只有 2 条可在纯本地闭环**（L-03 的 RED 复现、L-06 的 `WAITING_SOURCE`）。
其余 P0 均卡在**外部前提**（上游 receipt / 生产 DB / 客户环境 / 口径裁决）。

---

## 1. P0 级（阻断准出）

### L-01 复合会话身份未贯通 `(system_key, producer, session_id)`

| 项 | 内容 |
|---|---|
| 状态 | `OPEN` |
| 现状 | `sessions` 表有 `system_key` 列，但 `Session` 实体 / `SessionRepository` / `SessionMaterializer` / `SessionService` 仍按**裸 `session_id`**；`idx_sessions_sid` 仍是唯一索引 |
| 风险 | 两系统复用同一会话号 ⇒ **静默合并/覆盖**；并向无权用户泄露 |
| 验收锚点 | `OJ-IDENT-01`（隔离）、`OJ-IDENT-05/06`（旧深链唯一命中 / 重复返回 409） |
| 责任面 | 平台 Session 实体 + 事实 + turn + inbox + 仓储 + 物化 + 桥接 + 索引/迁移 + URL/深链 |
| 首步 | **先写两系统同名 `session_id` 的 H2 失败用例（RED）**，复现合并后再改 |
| 解除条件 | `(system_key,producer,session_id)` 全链隔离；旧深链唯一命中兼容、重复返回 409；无历史数据损失 |
| 依据 | 差距审核 P0-1；补测计划 W1 |

### L-02 系统级 ACL 缺失（服务端用户可见系统集合）

| 项 | 内容 |
|---|---|
| 状态 | `BLOCKED_DECISION`（真值源归属未定） |
| 现状 | `AuthUser/AuthRole` 只有功能权限；`LogQueryController` 无 `systemKey` 授权参数；日志的 user/session 条件是**过滤**不是**授权** |
| 风险 | 跨系统数据可读；前端隐藏不等于不可访问（违反 `I-10`） |
| 验收锚点 | `OJ-SEC-03`（无权用户跨 systemKey 查五类 API 全拒）、`OJ-LOG-01` |
| 责任面 | 服务端 user→visible system 集 + 授权决策 + 审计；各查询 port 加强制 system predicate |
| 首步 | **先定可见系统集合的真值源**（`obs_system` + 角色映射 vs 接入既有 `41`/`42` RBAC） |
| 解除条件 | 未授权 systemKey / 空值 / 跨系统同 ID 深链 / 分页 total / 侧信道 全部负例 PASS |
| 依据 | 差距审核 P0-1；补测计划 W2 |

### L-03 `systemKey` 空值语义冲突（`55 §5` vs `72 §F4`）

| 项 | 内容 |
|---|---|
| 状态 | `BLOCKED_DECISION` |
| 现状 | `55 §5` L236：空 = **可见系统全集**；`72 §F4` L297：空 = **授权默认系统，不得返回所有系统**。二者**互斥** |
| 风险 | 未裁决前无法施工；两条路做出**相反行为** |
| 验收锚点 | `TC-QRY` / `TC-UI` / `TC-REG`（待按裁决补齐二分用例） |
| 责任面 | 口径裁决（主人）+ `00` 索引 + `55`/`72` 同批改写 |
| 首步 | **读裁决建议稿** `systemKey空值语义裁决建议-20260929.md`（本目录） |
| 解除条件 | `00 §2` 新增对应 R 条、`§3` 新增 I 条、`§6` 登记；`55`/`72` 正文同批改写 |
| 依据 | 差异审核 P0-1 末段；本目录裁决建议稿 |

### L-04 Finance 真实交易终态缺真值源 + 上游假成功

| 项 | 内容 |
|---|---|
| 状态 | `WAITING_SOURCE` |
| 现状 | `Transfer.transfer()` 返回**空 Map 占位**；`FundPlanningSupport.normalizeTransferResult` 缺 `transferStatus` 时**默认 success**；`NorthboundSseService` 对非 error 事件也给 `success=true` |
| 风险 | 从"HTTP 200 / 流结束 / Agent 回答"**无法**确认交易结算 ⇒ **假成功** |
| 验收锚点 | `OJ-LIFE-02`（canonical start/completed/failed/retry 成对可关联）、`OJ-LIFE-03`、`OJ-E2E-03` |
| 责任面 | 上游提供**非生产**安全交易服务 + 权威终态事件；平台只映射/可靠投递/幂等/展示 |
| 现有基础 | 主仓 `ExplicitReceiptOutcomeProfile`（只认显式状态 + 非空 receipt ref）**方向正确** |
| 解除条件 | 一笔非生产交易的上游 receipt + 可靠 event + 平台事实/指标/页面**同 ID 对账** |
| 依据 | 差距审核 P0-2；补测计划 W3 |

### L-05 Finance 分支配置含字面凭据

| 项 | 内容 |
|---|---|
| 状态 | `BLOCKED_ENV`（须上游处理） |
| 现状 | `agent-runtime-java@icbc_shanghai` 应用配置存在**字面 API 凭据**（审查只确认存在、未输出值）；且含**真实内网 IP** |
| 风险 | 凭据泄露；历史与日志已污染 |
| 验收锚点 | `OJ-SEC-04` |
| 责任面 | **上游 owner** 撤销轮换 + 改 Secret 注入 + 扫描历史与日志 |
| 首步 | 上报 + 轮换；**在此之前禁止用该配置启动或调用任何真实服务** |
| 解除条件 | 凭据已撤销/改 Secret；扫描确认无明文；**不得把明文复制进本仓** |
| 依据 | 差距审核 P0-2 末段；`Q-17`；门禁 S-1~S-4 |

### L-06 Java 图定义缺失 → 未实现显式 `WAITING_SOURCE`

| 项 | 内容 |
|---|---|
| 状态 | `OPEN`（可纯本地闭环） |
| 现状 | Run View 显示"无图定义"，但**未实现机器可判的 `WAITING_SOURCE`**；存在从 span 顺序**猜路径**的诱惑 |
| 风险 | 用步骤链**冒充**动态路径图 |
| 验收锚点 | `OJ-TOPO-02` |
| 责任面 | 平台：把"无图定义"升级为显式 `WAITING_SOURCE`；结构树与瀑布**保留** |
| 备注 | ⚠️ **涉及 UI 文案改动，需主人批准** |
| 解除条件 | 有图时才合并实走边；无图时明确 `WAITING_SOURCE`，绝不从 span 顺序推断 |
| 依据 | 差距审核 P1-6；`OJD-37` |

### L-07 Studio reader 漏掉可变 source 行终态

| 项 | 内容 |
|---|---|
| 状态 | `OPEN`（**待复现**） |
| 现状 | `JdbcStudioTraceSource.readSummariesAfter` 只查 `id > cursor`；`JdbcStudioProjectionStore` 对已投影同 row ID 的 hash 变化**拒绝**；reader 无复访已推进 row ID 的路径 |
| 风险 | 同一 `trace_summary` 后续更新为 `finish/error` ⇒ **成功/失败/终态时长永久丢失** |
| 验收锚点 | `OJ-STUDIO-03`（summary 成功、detail 暂缺）、`OJ-STUDIO-06`（重启与重复窗口） |
| 首步 | **先从代码路径确认上游是否原行更新**（当前是**代码可推导的待复现风险**，不能用 H2"插入时即终态"测试排除） |
| 解除条件 | 若可变 ⇒ 增加持久 pending/复访队列 + 终态重投影；审计 hash/版本可演进；覆盖重启/重复/终态变更/TTL 告警 |
| 依据 | 差距审核 P0-3；补测计划 W4 |

---

## 2. P1 级

### L-08 二期 LangChain 局部改动的治理与验证边界

| 项 | 内容 |
|---|---|
| 状态 | `BLOCKED_DECISION`（LC-Q1~Q4 未批） |
| 现状 | 工作树新增 `adapters/langchain-py`、`demo/credit-mall-langchain`，改动 57/58/计划/测试件；SDK 级修复涉及并发 graph reducer、checkpointer、`to_json()` 丢失条件 `path_map` 后改显式路由、缺 `metadata.session_id` 拒发 |
| 风险 | 未提交文档**不得**单独成为权威；旧 SES-02 文本已改（较安全）但属**验收语义变化** |
| 验收锚点 | `TC-SES`（12）、`TC-HLR`/`TC-HIT`（8）、`TC-DUAL`（8）；LC 140 条逐案 |
| 责任面 | 批准施工批次后**同批**同步 `00` 作废/不变式/变更记录 + 核对 `57/58` |
| 解除条件 | LC-Q1~Q4 裁决；RAG / 工具目录 ID **不擅自补齐**、不冒称通过 |
| 依据 | 差距审核 P1-5；补测计划 W7 |

### L-09 BOM 未过（5/7 仓浅克隆 + 两仓无 root version）

| 项 | 内容 |
|---|---|
| 状态 | `BLOCKED_ENV` |
| 现状 | `agent-runtime` / `agent-studio` **无 root version**；6/7 仓浅克隆（`rev-list --count HEAD`=1，判据 `.git/shallow`）；BOM 标 `INCOMPLETE/EVIDENCE_INSUFFICIENT` |
| 风险 | **分支级结论只对 `agent-runtime-java` 成立**，其余仓的"分支差异"不可证 |
| 验收锚点 | `OJ-BOM-01`（每仓 repo/ref/full commit/version/fetch depth）、`OJ-BOM-02`（不以空 `merge-base` 声称无共同祖先） |
| 责任面 | 补 `full clone` 或让上游出 tag；BOM 只声明**已核实级别**（实体/HEAD/探针/分支历史四级） |
| 解除条件 | 每仓四元组齐全；缺一即失败（不降级为"部分通过"） |
| 依据 | 记忆 §66 判据；`OJ-BOM` 6 条 |

### L-10 Studio 生产接入未完成

| 项 | 内容 |
|---|---|
| 状态 | `WAITING_SOURCE` |
| 现状 | 只有 H2 source/projector/store 合同；新 `StudioReaderConfiguration/Coordinator` 默认关闭、只读源、schema fingerprint + health（**未提交增量**） |
| 风险 | 测试**不能替代**生产 DB 账号 / 表 schema / 真实 `mode=1` 检查 |
| 验收锚点 | `OJ-STUDIO` 全 6 条 + `TC-MODE`(8) + `TC-LCSEC`(8) |
| 额外约束 | 上游 trace/span ID 可达 **100 字符**，平台 `spans` 列为 **64** ⇒ 须**无损外部 ID 映射**，**禁止截断** |
| 解除条件 | 生产同构只读 DB + 脱敏 schema/样例 + 原版 Studio UI 发一条已发布 `mode=1` 工作流，平台按能力状态显示 |
| 依据 | 差距审核 P0-3 末段；补测计划 W4 |

### L-11 原生 UI 与客户 Collector 门未过

| 项 | 内容 |
|---|---|
| 状态 | `BLOCKED_ENV` |
| 现状 | JiuwenSwarm Vite 可启动、浏览器可打开，但发"1+1"时出现 `Evolution rail config mismatch ... signal_trigger: False != True`，**未获业务响应到平台的完整链路**，根因未定位；Finance `/gh` 与 Studio 原生前端未跑通 |
| 重要澄清 | 本机 `otelcol-contrib.exe` **存在** ⇒ 历史报告"PATH 中没有工具"**不能再当作阻塞理由**；但本地 preflight 成功**不证明**客户 EE ConfigMap / 三信号端点 / 探针链 |
| 验收锚点 | `OJ-E2E` 全 8 条；`GATE-01..09`；`OJ-SINK` 6 条 |
| 责任面 | 客户环境提供 EE 渲染后 ConfigMap + 端点/网络/临时探针权限 |
| 解除条件 | 用隔离工作区 + 明确版本端口重测；request / receipt / 平台 API / 截图**同一 correlation ID** |
| 依据 | 差距审核 P0-4；补测计划 W5/W6 |

### L-12 AI 洞察证据链未验

| 项 | 内容 |
|---|---|
| 状态 | `WAITING_SOURCE` |
| 现状 | 有 governed metric evidence/rule 基础可复用；但 OpenJiuwen trajectory/context fact ref、只读取证/零业务写、LLM 白名单与同业务页面往返**未验** |
| 验收锚点 | `OJ-INSIGHT` 6 条 |
| 解除条件 | 仅对**有治理目录 ID、足够样本、窗口和稳定 fact ref** 的证据给结论；缺口显示 evidence gap；**不复制原文 PII** |
| 依据 | 差距审核 §1 表；补测计划 W8 |

### L-13 路径/洞察与可选 Sink 需"显式缺失"

| 项 | 内容 |
|---|---|
| 状态 | `SCORE_ONLY` |
| 现状 | Tempo/Langfuse 为**可选**镜像 Sink，未启用 |
| 风险 | 六条 `OJ-SINK` 标 `未执行-可选关闭` **不是 PASS** |
| 验收锚点 | `OJ-SINK-01..06` |
| 解除条件 | 若宣称支持 ⇒ 单独启用并跑**失败隔离 / 出域掩码 / 深链 / 数量不合并**；否则明确 `NOT_RUN` 且不计入通过率 |
| 依据 | 差距审核 P1-6；`R-23`；`I-9` |

---

## 3. P2 级

### L-14 `producer` 系统归属未登记

| 项 | 内容 |
|---|---|
| 状态 | `OPEN` |
| 现状 | user/system/intent 三类 attribution **均为 UNKNOWN** |
| 影响 | 多系统归因不可用 |
| 验收锚点 | `OJ-IDENT-02`、`OJ-IDENT-04` |
| 解除条件 | producer 登记进 system directory；归属非 UNKNOWN |
| 依据 | `R-31` 记录；差距审核 §1 表 |

### L-15 Java/Python 版本分叉

| 项 | 内容 |
|---|---|
| 状态 | `OPEN` |
| 现状 | Runtime 锁 `.16` / branch `930`，`develop` 为 `.17`，**`.17` 替代探针 API 不兼容** |
| 风险 | 升级路径未定 ⇒ 回归范围不可控 |
| 验收锚点 | `OJ-JAVA` 6 条；`TC-SKEW`（时钟） |
| 解除条件 | 明确升级目标版本 + 兼容期双跑策略 |
| 依据 | 记忆 §43 系列；`63` Boot 4.0.x 版本仲裁 |

### L-16 指标字典"发布"被堵

| 项 | 内容 |
|---|---|
| 状态 | **`CLOSED`**（缺陷A + 缺陷B 均已修；2026-10-08 云端关闭） |
| 现状 | ~~DB 侧 `instrumentDescription` **96/96 缺** ⇒ `validate` 报 96×`REQUIRED_FIELD`、`publish` 必抛。~~ **★2026-10-07 缺陷A（`release-check` 漏跑 `validate` 而误报 `READY`）已修** —— `MetricDictionaryService.releaseCheck()` 现先跑 `validator.validate(draftRows)`，不通过即 `REQUIRES_DEPLOYMENT`；TDD RED→GREEN，`MetricCatalog*Test`+`MetricDictionaryServiceTest` **33/33** 绿；本机编译环境同日 21:10 解除。**★2026-10-08 缺陷B 在云端 `legacy-demo-b.invalid` 修复** —— 定性为「旧库 + `initializeIfEmpty` 幂等跳过」数据陈旧（**非代码缺陷**：`fromEntry`/`toRecord`/`fromRecord`/bootstrap 探针/GREEN 逐环已排除）；本机"旧库修复"演练验通后，经主人授权对 **ACTIVE+DRAFT 各 96 行**回填描述（备份 `observability.mv.db.bak-d1-20261008-154717`），重启后 **`baselineDriftCount` 96 → 0、`baselineTechnicalStatus` → `MATCH`**，两侧 payload 差异 **0**。**2026-10-08 18:5x 管理台走通「校验 → 重置 → 发布」**，正式发布为 **ACTIVE `2026-09-13.42`**（旧 `2026-09-13.41` 转 ARCHIVED），新版本 96/96 描述非空、`content_hash_version=2`、`content_sha256` 已重算且与 health 实时值一致；历史版本未被回溯改写 |
| 验收锚点 | `TC-MAPV`(7)、`TC-MAPE`(8) |
| 解除条件 | ~~同时修 `release-check` 使其与 `validate` 一致~~（✅ 2026-10-07）；~~补齐 96 条描述~~（✅ 2026-10-08 云端已补齐，96/96 非空）。**▲规约建议**：给指标契约新增"必填"技术字段时，须同时交付存量库回填方案（本次教训） |
| 依据 | 记忆「待办 1」；`R-6`、**`R-71`**；`docs/plans/2026-10-07-D1-指标目录发布闸门-诊断与修复方案.md` |

### L-17 W5B 可选 Sink 未决

| 项 | 内容 |
|---|---|
| 状态 | `BLOCKED_DECISION` |
| 现状 | 是否启用 Langfuse/Tempo、部署形态、Secret 管理、数据出域边界**全未裁决** |
| 风险 | 悬着比否掉更贵（占用 W8 排期与用例解释成本） |
| 解除条件 | 一期明确"不启用"并写进 `71 §决策`；或给出**部署形态 + Secret + 出域边界**三项确认 |
| 依据 | 差距审核 §4 末；`R-23` |

---

## 4. 开发与验证的**系统性**问题（比单条更值得改）

| # | 问题 | 表现 | 建议整改 |
|---|---|---|---|
| S-1 | **以组件测试总数替代逐案签核** | `652/652`、`672/672` 被当作 92 条专项通过；两者不同源 | 用 `test/observability/acceptance_ledger.py` 生成一 ID 一行账本；**没有证据行的用例一律记 `NOT_RUN`** |
| S-2 | **共享合同（T0）停在"合同存在、双端未联"** | 双端各自单测绿，**联调从未跑通** ⇒ L-01/L-02 在单测里永远暴露不出来 | 先建跨端失败用例（RED），再谈 GREEN |
| S-3 | **强环境依赖项被当"未执行"而非"需前置环境"** | G-OTEL-1 / BOM / Studio 真库长期挂着不推进 | 单列《环境交付清单》：交付物 / 提供方 / 验收方式 / 缺省期降级结论 |
| S-4 | **口径漂移防护只有机制、没有执行** | `AGENTS.md §4` 要求"改口径同批更新 `00`"，但 L-03 冲突**已存在却未登记** | 每次动设计前先跑一次 `00 §2/§3` 与正文的对账；发现未登记冲突即**先裁决再施工** |
| S-5 | **报告口径混用范围内外** | 92 条含 Studio（二期）与可选 Sink；133 条含客户部署门 | 报告**同时给**"当期范围内签收率"与"全量通过数"；**不用**范围外/`BLOCKED_ENV`/`SKIP` 冲抵 `PASS` |
| S-6 | **并发写者风险** | 同仓另一工作线并行取证，曾被迫顺延编号 | 开工前做"单一写者体检"（`ls -la` + `git status`）；发现并发即停手；不做 `git add -A`/全量 rebuild |

---

## 5. 建议的处理顺序

```
第 0 步（可立即做，纯本地）
  ├─ L-03 口径裁决（读裁决建议稿 → 主人裁 → 落 00）
  ├─ L-07 Studio 可变行 · 代码路径确认（只读，不改）
  └─ L-06 Java WAITING_SOURCE 实现（需批准 UI 文案）

第 1 步（本地可闭环，但依赖 0 的裁决）
  ├─ L-01 复合身份 RED → GREEN（**先失败用例**）
  └─ L-02 系统 ACL（需先定真值源）

第 2 步（依赖外部前提，可并行准备）
  ├─ L-04 Finance receipt（等上游）
  ├─ L-10 Studio DB（等只读库）
  ├─ L-11 Collector/原生 UI（等环境）
  └─ L-09 BOM（补 clone 或等 tag）

第 3 步（范围外/可选，单独呈现）
  ├─ L-13 / L-17 Sink 裁决
  └─ L-08 LangChain 二期（等 LC-Q1~Q4）
```

**准出判据**：当期所有 P0 为 `PASS`；P1/P2 有单独缺陷与风险裁决；
任何"全量完成"措辞**仅**在各自所有 ID 有最终结果且无未执行/阻塞必需项时使用。

---

## 6. 本台账的边界与维护

- **不重复**差距审核的取证正文与判据（那些以审核报告为准）。
- **不修改**任何设计/计划/测试件；本文件是**索引与状态**，不是新权威。
- 状态变更时**只改本文件**；若变更涉及"以谁为准"，**必须**同批更新 `00` 索引。
- 与 `docs/plans/openJiuwen与LangChain可观测补测整改计划-20260929.md` 的关系：
  该计划给**工作包与门禁**（W0~W9）；本台账给**问题状态与责任面**。两者互补，不互相取代。
