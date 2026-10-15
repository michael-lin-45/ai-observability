# Jiuwen 高码验收载体与前端复刻 · 分阶段计划（2026-10-12）

依据：主人拍板 A（先跑现成 demo → 再建薄适配模块 → 暂缓整仓移植）、B（上游代码以**快照 vendor** 方式引入）、C（**做** protobuf 接收器）。
调研支撑：两路子代理实测（上游七仓 demo 盘点、我方 `mobile-ai-bank-ui` 与 Spring AI 耦合点盘点），关键 file:line 见各节。
本文是计划，不是设计：进入施工前需先出详设与测试方案（按 `AGENTS.md` §1 顺序）。

## 0. 目录与命名（已定稿）

沿用仓内既有约定，**不新建 `demos/`**：

- 现状：`demo/credit-mall-dify/`、`demo/credit-mall-langchain/` 已是业务验收载体的家，且已被观测平台真实消费（E2E 里 `credit-mall-lc` 系统即来自后者）。
- 新增：`demo/mobile-bank-jiuwen-java/`（命名法与 `<域>-<框架>` 一致；后续若加 Python 高码载体则 `demo/bank-jiuwen-python/`）。
- 内部结构（"别人的代码"与"我们的代码"物理分开）：
  - `upstream/` —— 上游快照，**只读**，不得就地改；改动一律进 `adapter/`。
  - `adapter/` —— 我方写的适配层（事件契约、图定义导出、cards 直发）。
  - `README.md`（定位/边界/启动/契约/版本配对）、`.env.example`（凭据只走环境变量）、`VENDOR.md`（见 §4）。
- 在 `AGENTS.md` 目录约定表加一行，把 `demo/` 定性为"业务参照实现与验收载体，非临时样例"，消除误读。

## 1. 阶段① 跑通上游现成 demo（1-3 人日，不写业务代码）

目标：用上游银行业务 demo 产生真实形态链路，一次点亮场景矩阵多行缺口。

- 首选 `agent-solution@common 68fcb1c31` → `common/example/fast-intent-versatile-routing-demo`（36 文件、单 jar :8088）：余额选卡中断 → 转账账号 → 金额三段续接、todo 规划、无效输入失败分支，自带 3 个 Mock L2 工作流，**测试态注入确定性模型、不需密钥**。
- 次选同仓 `bank-intent-acceptance-demo`（73 文件、6 服务、18200-18204）：意图路由(reranker 0.45) + 多轮指代 + HITL 确认/取消/模糊 + 意图变更重匹配 + A2A 委托 + 下游失败传播 + 8 个工具（转账回执 `TR-DEMO-0001`）。**已实测 `mvn -DskipTests package` 产出 8 个 fat jar**；但需支持 tool-call 的 LLM 与 reranker（可换 `mock_reranker.py:18099`）。
- 任务：
  1. 登记系统：`obs_system` 新增 `mobile-bank-jiuwen-java`，producer 映射按真实服务名登记（不猜；宁缺不造）。
  2. 打开上游 otel 开关：`openjiuwen.service.otel.enabled=true` + OTLP 端点指向本机 Collector。
  3. 出口对接：阶段① 先走 **Collector 显式 `encoding: json` 出口**（既有口径，不阻塞）；protobuf 原生接收留到阶段③。
  4. 会话事件：接 `/api/v1/sessions/events`，producer 用 `java-jiuwen-e2e` 之外的新值，避免与现有夹具证据混淆。
  5. 录一份《阶段① 实跑记录》：每场景的 span 树形状、会话回放、日志 `session.id` 查询结果。
- 判据：矩阵 §6 中 2/3/5/6/12/13 至少六行从"缺口/部分"转为"已覆盖"，且**并发多会话（第 9 行）单独记录是否踩到 OJD-52**。

## 2. 阶段② 薄适配模块（25-50 人日）

不做：移植 Spring AI 的 13 意图 / 15 个 GraphConfig（60-120 人日，暂缓，见 §5）。

- **事件契约适配层（关键，15-30 人日）**：上游 `agent-runtime-java` 的 `/v1/query` 只给 `QueryChunk(conversation_id/message/stream)`，承载不了前端 7 类终结态（CHUNK/COMPLETE/INTERRUPTED/DISAMBIGUATION/ERROR/THINK + outcome/businessType/businessResultCode/cards）。必须新增一层 `QueryChunk → StreamChunk` 适配器，否则前端消歧、人工确认、思考流、拒办回执全部退化为纯文本。
- **图定义导出**：`GraphDefinitionRegistry` 现在反射 SAA 内部结构（`observability/trace/GraphDefinitionRegistry.java:12-35`）。不重写，Java 高码图视图永远"无图定义"，而我方验收判据是"不凭 span 顺序推断业务路径"——会直接卡住。
- **前端复用（10-20 人日）**：`mobile-ai-bank-ui` 单份复用，**不复制第二份**。
  - 后端去向由**启动期**决定（`VITE_BACKEND_HOST/PORT` 或 vite 代理，UI 已把 `/api`→业务后端、`/obs-api`→观测平台 9090）。
  - UI 顶部加**只读徽标**显示当前 `system_key`，不做切换控件（避免手工切换串台，历史文档已出现"不要拿 native-jiuwen 范围查 Java 会话"的提醒）。
  - 卡片走 `types/chat.ts:41` 的 `cards` 直发通道，**不要复刻 `richParse.ts` 那 1177 行按措辞正则猜卡**的逻辑到第二个后端。
  - 前端字典（`data/accounts.ts`、`intent.ts` 12 意图）与业务侧夹具数字/意图名需同步，纳入契约测试。
- 可直接复用（不依赖框架）：`mock/MockBankingService.java`(541)、`mock/ProductCatalog.java`(401)、会话 Outbox、`security/`+`payload/`、`AgentSpanContext/Scope`、`MetricsRegistry`。

## 3. 阶段③ protobuf 原生接收器（主人已批"做"）

- 现状：`OtlpV1Receiver` 与 `OTLPReceiverController` 三入口 `consumes = application/json`；Java tracerotel 发 protobuf ⇒ 目前必须经 Collector 转 json。
- 范围：`/v1/traces|logs|metrics` 增加 `application/x-protobuf` 支持，复用同一套归一/治理/落库路径（**不得新增第二真相源**）。
- 必做项：请求体大小上限与超时、未知字段的 fail-closed 语义、与 json 入口**共用同一份解析后模型**（两套解析=口径漂移）、契约测试双编码（同一逻辑 payload 分别以 json 与 protobuf 投，断言落库结果等价）、拒收台账覆盖解码失败。
- 附带收益：上游 Python SDK 已自带 OTLP/JSON 编码器（`extensions/observability/otlp_codec.py:49/:83`，id 已转小写 hex），json 直投路径继续保留，两条出口都可用。

## 4. vendor 快照治理（B 的执行纪律）

- `VENDOR.md` 必记四元组：**仓 @ 分支 @ commit @ 克隆深度**，加快照日期与获取方式（`git archive`，不重新 clone）。
- **凭据清洗是硬门禁**：上游含真实明文 API Key 与内网/公网 IP（`agent-runtime-java@icbc_shanghai` 实测 4 个文件），快照进仓前必须扫描并掩码/剔除；未过扫描不得提交。
- 许可与声明：上游为华为版权头文件，保留原声明，不得删改。
- 升级策略：`upstream/` 整目录替换式升级（不做逐文件手工合并），每次升级重跑阶段① 实跑记录并 diff 链路形状。
- 版本配对显式记录：`agent-core.version` + `agent-core.git.branch` 两字段（runtime 的 dependencyManagement 里 core 版本是**字面量 0.1.16**，`-D` 覆盖无效）；当前 m2 具备 core 0.1.16 / runtime 0.1.3 / ext 0.1.2 / intent-suite 0.1.2，与上游 demo 依赖一致。

## 5. 暂缓项与解除条件

- **暂缓**：Spring AI → openJiuwen 的业务链路整体移植（SAA `StateGraph`/`ReactAgent`/Hook/`VectorStore` 语义非一对一，60-120 人日）。
- 解除条件：出现"同一场景必须两框架同形对比"的对外承诺（客户验收或评测要求），或阶段② 完成后矩阵仍缺 ≥4 行且上游 demo 无法补齐。

## 6. 场景矩阵（14 行）与阶段归属

> **唯一权威表在 `79 §10`**（本计划原 §1 与 §6 的行集与详设不一致，2026-10-14 已统一，见 `79 §13` P-08）。下表只作阶段导读，判据与归属以 `79 §10` 为准。

| # | 场景 | 现状 | 由哪阶段点亮 |
|---|---|---|---|
| 1 | 单轮查询 | ✅ | 保持（smoke，矩阵第 1 行，非验收标准） |
| 2 | 多轮澄清 | ❌ |  |
| 3 | 工具调用成功 | ❌ | ① |
| 4 | 工具调用失败 | ⚠️ 仅 Python | ① |
| 5 | 拒办 / 风控中断 | ⚠️ 仅文本拒办 | ① |
| 6 | HITL 人工确认 | ❌ |  |
| 7 | RAG 检索 | ❌ | （需 core `retrieval`） |
| 8 | 流式 + THINK | ⚠️ 无 TTFT/THINK | ②（事件适配层） |
| 9 | 并发多会话 | ❌ | ① 记录 + ③/升级解 OJD-52 |
| 10 | 跨系统同名 session_id | ⚠️ 归一层有、载体未测 | ① |
| 11 | 采样=0 | ✅ | 保持 |
| 12 | 崩溃重启续投 | ✅ | 保持 |
| 13 | 多意图编排 + 图定义 | ❌ | （图定义导出） |
| 14 | 业务漏斗埋点 | ❌ | ②（复用前端埋点） |

## 7. 风险登记

1. 上游 demo 在 `agent-solution@common` 分支，**不在我方 dev-jiuwen 线**（merge-base=main `12735f553`）⇒ 靠 vendor 快照解决，代价是要跟上游节奏。
2. 版本墙：切 core 0.1.17 / runtime 0.1.4 会撞上游未修的 1+9 处编译错误（`DeepAgentTodoDefaultsTest`），2026-10-12 复核仍未修。
3. `OJD-52`：0.1.16/930 线 `OtelRail` 仍以实例字段存 root span ⇒ 并发串链；我方扩展靠"每请求新建 rail"规避，客户直接启用上游 OtelRail 会中招。
4. 双 owner 指标冲突：tracerotel 的 `gen_ai.*` 会挤掉我方直方图（`ObservabilityMetrics.java:252-258`）⇒ 阶段② 必须定"一个边界一个 owner"的落地判据。
5. LLM 依赖：`bank-intent-acceptance-demo` 需支持 tool-call 的模型端点；无端点时先用 `fast-` demo（测试注入）。
6. 前端 `richParse.ts` 措辞耦合：不复刻、改走 `cards` 直发。

## 8. 下一步（需主人放行后才动）

1. 出 `demo/mobile-bank-jiuwen-java/` 的**开发详设**（含事件适配层接口、图定义导出方案、vendor 目录与清洗清单）。
2. 出**测试方案与用例**（矩阵 14 行逐行判据 + 双编码契约测试 + 凭据清洗检查）。
3. 阶段① 实跑并出报告；若影响任何"以谁为准"的口径，同批更新 `00` 索引。

## 9. 进度台账（本文件是唯一进度真相；**00 只记口径，不记进度**）

| 日期 | 事件 | 状态 |
|---|---|---|
| 2026-10-12 | 主人拍板 A 顺序、B 快照 vendor、C 做 protobuf 接收器 | 已定 |
| 2026-10-13 | 模型端点 `qwen3.6-27b` 三次调用 403 `insufficient_quota` | 曾判阻塞 |
| 2026-10-14 | 改模型名 `qwen3.8-27b` 后实测：tool-call ✓（`finish_reason=tool_calls`）、流式 ✓（35 块 / TTFT 12.65s）、流式带工具 ✓ ⇒ **两枚上游 demo 前置全部解除**；TTFT 10-13s ⇒ 脚本超时预算 ≥90s | 已解 |
| 2026-10-14 | 详设 `79` v1.2 定稿；Q1-Q4 全批复；`system_key` 与载体目录统一命名 `mobile-bank-jiuwen-java`；`AGENTS.md §2.1` 目录约定落定；`00 §1` 加指针 | 完成 |
| 2026-10-14 | 测试方案与用例（1014）出稿：86 条 / 7 组，五条 BL 挂起 | 完成（已被 v1.1 覆盖） |
| 2026-10-14 | **P-09 闭合**：`secret_scan.py` 补 2 条 IPv4 形态规则 + `--waive-list` 四列台账，合同测试 7 → 13 项全绿；真实上游对照 icbc `4261937d` 由 5 处（0 IP）→ 10 处（5 IP） | 完成 |
| 2026-10-14 | **阶段① 快照落地**：新脚本 `snapshot-jiuwen-java-carrier.ps1` 六道闸门全过 —— 七仓前后状态逐仓不变、`git archive` 子树导出 109 文件与二次导出逐字节一致、版权/SPDX 头 72 对 72、扫描退出码 0（19 处命中逐条落台账，0 处真凭据 0 处 IP）；`VENDOR.md`、`README.md`、`.env.example`、`adapter/`、`scenarios/` 骨架齐 | 完成 |
| 2026-10-14 | 测试件施工回写：五条 BL 全部解除并给实测出处；用例 86 → **90 条**（新增 SEC-13 至 SEC-16 四条工具判据）；CAR 组与 SEC 组静态/工具类 **16 条判 PASS**，其余 73 条 `NOT_RUN`、1 条 SKIP；CAR-04 与 SEC-09 两条判据按实测校正（T-09、T-10） | 完成 |
| 2026-10-14 | 三条环境陷阱入档：全局 `*.ps1` 吞掉新闸门脚本（P-11）、全局 `*.txt`/`*.log`/`*.gz` 使按扩展名点名的扫描天然漏文件（P-12，判据改为自报数等于实际数）、demo pom 无 `agent-core.git.branch` 字段（P-14）；bank demo 端口实测 **18200-18205 六枚**（P-13） | 完成 |
| 2026-10-14 | **fast-intent demo 构建打通**：`mvn -B -DskipTests package` BUILD SUCCESS（**离线不可构建**，缺 `build-helper` 的 `bsh:2.0b6` 与 `commons-io:2.19.0`；且必须一并快照 `versatile-controller-handoff-demo`，否则 add-source 引用的 mock 包不存在）⇒ 快照由 109 增至 **120 文件**，逐字节比对与扫描闸门重跑通过（CAR-10 判 PASS，详设 P-19） | 完成 |
| 2026-10-14 | **BL-6 业务腿解除（真因不是慢也不是端点）**：Otel 开关走环境变量 ⇒ 三个 L2 子上下文继承并在启动期 `APPLICATION FAILED TO START`（ext 的 `otelAgentHandler` 要一个被 L2 显式排除的自动配置才提供的 bean），而 `HttpServer.create()` 已先绑端口 ⇒ 表现成"连得上、永不应答"。开关改**程序参数**（`main()` 只把 args 给父上下文）后实测两轮真实续接：选卡中断 → "尾号为5678的卡余额为200元（模拟）"，11.4s/19.1s，同 conversation_id。补位件 `ExternalSvcAdapterRegistrar.noop()` 试过又删——L2 起来了但 A2A 执行报 `agent not exist`（D2），属更坏 | 完成 |
| 2026-10-14 | 顺带修正两条被实测证伪的先验：① "fast- demo 不需密钥"只对其**自动化测试**成立，独立起 jar 会抛 `fast.intent.demo.llm.api-key is required`；② "端口在听"不等于链路跑通（已写进 CAR-13 反向断言） | 完成 |
| 2026-10-14 | **新挂 BL-7：Java 载体 0 条遥测到达平台**（`test/observability/jiuwen_java_carrier_reconciliation.py` 实测本会话 trace 行 0、session 行 0，列表最新时间戳停在运行之前）。三条解除方向待主人定：① 上游提案把该参数改 `ObjectProvider`（0.5 pd，根治 D1/D2）② 每 runtime 独立 JVM（2-4 pd）③ 降级阶段① 签收口径。`obs_system` 与 producer 登记按"宁缺不造"暂停（ext 默认 `service.name` 是 `edp-agent`） | **待裁决** |
| 2026-10-14 | 判据加固：新增 CAR-14（就绪三件齐：日志 `Started` + 端口在听 + 首轮真实应答，**正反两腿都实测**——反向腿故意用环境变量传法，退出码 1 并打印根因）与 CAR-15（遥测到达对账，0 命中记 `NOT_RECEIVED` 不得记 0）；三条静默坑入档（`session-events.enabled` 必需、outbox 键必须是 `outbox-path`、`service.name` 默认 `edp-agent`）⇒ 用例 **90 → 92 条**，PASS 18、NOT_RUN 73、SKIP 1 | 完成 |
| 2026-10-14 | BL-7 探针实跑：bank demo 多进程形态 **8 个 jar 离线构建通过**、两服务带 Otel 正常启动（不比 fast-intent 的 D1 脆弱）、显式传 otel 协议为 http 后入口一轮 HTTP 200 / 53KB；但本机 OTLP/HTTP 收件探针**零收件** ⇒ 应用侧根本没发出，Collector 与协议两因排除；并查实所用 ext 0.1.2 制品含我方类（`JavaSessionEventBridge`、`OtelAgentHandlerDecorationAutoConfiguration`）⇒ 缺口在我方 agent-solution@dev-jiuwen 线上（详设 §13-P-24）。**待主人批准动那个仓** | 完成（真因见下一行，最终未动那个仓一行代码） |
| 2026-10-14 | **BL-7 真因定位并解除（外部评审批准的"改 ext"没动用）**：只起 `balance-agent` 读三件事——原 fat jar 堆里 `io.opentelemetry` 命中 **0 行**、运行时 handler 是裸 `JiuwenCoreAgentHandler`、探针 **0** 命中；对照 `fast-intent` 的 `BOOT-INF/lib` 有 `agent-service-adapters-agentcore-ext` 而 bank 的五个叶子服务（balance/transfer/wealth-advisor/wealth-purchase/general-assistant）都没有，入口 intent-agent-runtime 是例外（pom 第 16 行本来就声明了该 ext，实测 fat jar 内已有） ⇒ **载体缺依赖，不是装饰器匹配问题**（评审假设的方向被实测否证）。两条 `-Dloader.path` 捷径实测无效（`PropertiesLauncher` 在 Spring Boot 4.0.7 未采纳：系统属性设上了但条件评估报告零 Otel 候选），改**炸开 fat jar + 显式类路径**按服务只补缺失的 ext 件（入口 jar 内已有就不再追加，避免同一份类出现两份） 后：`SdkTracerProvider`/`BatchSpanProcessor`/`OtlpHttpSpanExporter` 各 1、handler 变 `OtelJiuwenCoreAgentHandler`、`/query` 200 且 14s / 68KB、批窗口内探针收到 **2 次** `POST /v1/traces`（protobuf 4587 与 4645 字节）。评审五条建议接纳、一条（HTTP filter 不覆盖 `/query`）按代码与实例数回绝；"正常退出触发 forceFlush"在本机不可执行（Windows 不允许非强杀结束控制台 java），判据改为"应答后再活 35s 批窗口"。附带发现：会话事件 token 缺失会让应用启动期直接炸（详设 §13-P-26），runner 改为缺 token 即退出不静默关腿 | 完成（`upstream/` 未改、我方 ext 未改；平台侧对账 trace ≥1 仍待栈起后验） |
| 2026-10-14 | **评审二次回写：三条接纳、我方一条原判收回、两条新缺陷自曝**。① "六个服务都没 ext"措辞错——入口 `intent-agent-runtime` 的 pom 第 16 行本来就声明了该 ext，实测其 fat jar 内已有；真因收窄为"五个叶子服务 pom 未依赖 ext"，runner 随之改为**按服务只补缺失的件**（一律追加会让同一份类在 `-cp` 上出现两份）。② HTTP 过滤器那条我方原判**收回**：servlet 注册只有 `/a2a`、`/a2a/*`、`/v1/*`（`OtelAutoConfiguration:188`），类内 `HOSTED_PATHS` 含 `/query` 是进过滤器之后判 deferred 的第二张表，`POST /query` 不经过它；本轮可归属 span 全部来自装饰后的 handler。③ 两级到达判据接纳并加第三条硬约束：`span-stats` 只取近 7 天根 span 前 100 条样本，本机 15103 条在刷 ⇒ **样本未命中不得否定到达**，否定结论走拒收台账 SQL（实测 12:11 未登记那轮记着 `UNKNOWN / UNREGISTERED_SYSTEM` 1 行）。④ 自曝两条工具/环境缺陷：对账此前"取最新 100 行本地筛" ⇒ 一小时后复核同一 sessionId 变 0 命中（翻页假象），已改服务端 sessionId 收窄并把传输超时从 0 命中里拆出来（`BLOCKED` 退出码 2）；14:33 起平台 `traces` 列表连 `size=5` 都 120s 不过、后端刷 Redis `QueryTimeout` ⇒ **矩阵第 3-6 行的对账腿挂起 `NOT_RUN`**，另登记一条待治项：载体指标键全部落 `UNCLASSIFIED_KEY`（12 行 / 86 次），SCT/GRF 签收前必须先收进 `openjiuwen-v1` 映射档。**未提交推送** | 完成 |
| 2026-10-14 | **BL-7 平台对账实测达成且可复跑**：`balance-agent` 单进程 4/4 PASS（trace 1 行、session 1 行、systemKey 逐行相等、业务 span `chain.BalanceAgent`/`llm.qwen3.8-27b`/`tool.query_balance`）；共用栈保库重启后**重跑仍 4/4**且 `transport_errors` 为空，重启后 `obs_system`/producer 两行都在（证明栈脚本里那行夹具导入是有效的）。判据换轨两处：到达判据从"指标拒收台账"改打 **trace 存储只读 SQL**（台账记的是指标键被拒，不证 trace 落库）；traces 收窄查询参数名改回 `sessionId` 并**必须带 `from`**（不带 from 150s 不过、带 24h 窗口 19.7s）。`UNKNOWN` 说明是平台兜底字面量，载体侧从未生成 | 完成 |
| — | 另点名五条**与本载体无关的既有欠账**，不展开、不编号、不作为阶段①/② 的解除条件（§5 是 Spring AI 整体移植的暂缓条件，不放这里）：L-3 的 `upsertSession` 仍按裸 sessionId 写、洞察域缺 `system` 列、AUTH-E2E-003 浏览器腿、G-BOM 漂移标志、上游四元组刷新 | 挂账，非本批门 |
| 2026-10-14 | **阶段① 第 3 行实跑：trace 腿达标、新挂 BL-8（双服务同 sessionId 下会话事件腿无 sessions 行）**。起入口 + 余额：入口 200 / 62779 字节；按 `sessionId` 收窄且带 `from` 命中本会话 1 行、systemKey 逐行相等、业务 span `chain.IntentBankRouter` / `tool.intent_match` / `llm.qwen3.8-27b`（**入口自绑 trajectory 实测能导出，不必外推 balance**）；但会话行只有 12:37 单服务那轮的一条 —— 两个 outbox 都建了、入口打出 checkpoint 保存成功，平台侧无会话行，唯一差别是两个服务同 sessionId 并发投同一 producer。第 4/5/6/10 行未跑，阶段① 未完。工具侧同步把**会话列表**也改成服务端收窄且带 from（与 traces 同一个翻页坑）。**未推送** | 进行中（BL-8 挡会话侧） |
| 2026-10-15 | **索引未入库，口径以 `79` 为准**：`00` 里本批的 §1 权威行、§6 变更记录与别的会话的编辑混在同一工作树（420+ 行，跨多个会话），我没法逐段确认归属，按"还原 HEAD 再贴回全文"做会有把别人或我自己更早的索引改动整段丢掉的风险，故 `00` **保持不提交**，也不动 index plumbing。同批的 `restart-jiuwen-manual-stack.ps1` 已单独处理并提交（`5e372cf`，只含我的 4 行夹具导入，贴回后与备份逐字节 identical，别人那 3 行 `-CaptureContext` 仍留在工作区）。另：BL-8 的第二版（traceId 由 rail 自己那个 span 交出，见 `79 §13-P-36`）已实测接通，但 `agent-solution@dev-jiuwen` 的 ext 改动**按主人指示暂不提交**，等其它 AI 处理完再一起提；修复目前只活在本机 m2 的 363518 字节 jar 里，换机重装会回到 BL-8 —— 这是已知敞口，不是已固化状态 | 记录 |
| 2026-10-15 | **阶段① 第 6 行拿到 HITL 实测证据（叶子直连）**：`-Only transfer-agent -UserText 给张三转100元`，响应含 `ask_user` 中断与"请确认是否向张三转账100元"，平台对账 4/4 PASS，会话事件的 trace_id 与入口/叶子那条 trace 已接通（见 79 §13-P-36/P-37）。三条缺口按主人"先记下、后边一起处理"入档：① **BL-9** 入口 `intent_match` 30/30 抛 `IntentMatchException`，第 3 行的委托证据被它挡住，两回合绕不过；② demo 的 acceptance-tests 不含工具失败/拒办场景，第 4/5 行"怎么触发"无权威来源，需人定；③ 第 10 行需要两个已登记系统用同一 sessionId，另半个系统未定，需人定。载体 runner 新增 `-Only` 与 `-UserText`（原 -Scenario/-BalanceOnly 语义不变）。未推送 | 进行中 |
| — | 阶段② 事件适配层与图定义导出 | 待启动 |
| 2026-10-15 | **BL-8 状态位在方案 §8 补齐（我漏写的回写）**：方案里 BL-8 那行仍写"未解除"，而实际已修并真机复验（会话事件 `trace_id` 与入口 span 逐字符相同）；同批把状态行从"BL-7 已解除"改成"BL-7 与 BL-8 均已解除"，并写明**修复只在 agent-solution 工作区与本机 m2 制品里、该仓按指示未提交** —— 敞口保持可见。第 3 行不签的原因改挂到 BL-9（入口 intent_match 30/30 抛异常），不再记在会话腿上 | 完成 |
| 2026-10-15 | **阶段③ 开工前置测量完成（未动后端代码）**：离线 m2 有 `opentelemetry-proto` 与 `protobuf-java`；后端模块在带并行会话未提交改动时 `test-compile` 通过；三入口现状 `consumes=APPLICATION_JSON_VALUE`（`OtlpV1Receiver:31/37/43`）。两个必须先解的坑记入详设 `79 §13-P-39`：JsonFormat 把 trace_id/span_id 打成 base64 而平台要 hex（直接套会"能解析但归属全错"）；等价性契约测试要先写、并用它反推字段映射，否则两边一样错也算"等价"，测试假通过 | 待开工（前置已清） |
| — | 阶段③ protobuf 原生接收器（阈值已定值：8 MiB / 2000 span / 10s 与 30s） | 待启动 |

**记录分工**：阶段状态与本台账进本文件；逐条用例判定进 `docs/tests/observability/验收账本-*.md`；只有"改变了以谁为准"的事件才进 `00 §6`，`00 §1` 只放指针。理由：`00` 的职责是防口径漂移的索引，塞进度会让它膨胀且与 plans/账本三处重复，反而更容易互相打脸。
| 阶段② chat-gateway 事件形状（10-15） | 真载体 `/query` 的中断块是顶层 `__interaction__`（`_interrupt_kind` 在 `payload.value.context`、问题在 `payload.value.message`），整轮没有 `answer`；答案逐字增量在 `llm_output.payload.content`；`llm_reasoning.payload.content` 是真实推理。上一版三条都不认 ⇒ 转账轮在浏览器里是"COMPLETE 但零正文"，余额轮要等 3.2s 才出一条整段 CHUNK | **已按先红后绿修掉**（合同测试 7 → 11 组，红 13 条）：中断认两种形状且并排 `controller_output` 只发 1 条、增量 CHUNK 与全文不翻倍、`llm_reasoning` 映射 THINK、`tool_output` 的护栏话术不透出、整轮无正文无中断 ⇒ ERROR 加 `UNABLE_TO_ANSWER`。判据与取证见详设 `79 §13-P-40/P-41/P-42`；`upstream/` 与我方 ext 未动一行 |
| 浏览器这一层的实测进度（10-15） | 环境：balance-agent(18201)、transfer-agent(18202)、网关 18300/18301、前端两实例 5173/5174（vite 一个实例只代理一个后端目标，指向写在 gitignore 的 `.env.balance.local` / `.env.transfer.local`）。真人点击与渲染仍未做 | **过 vite 代理实测同 URL 同报文**：余额 THINK×25 → CHUNK×5 → COMPLETE（2.98s，真余额 12,800.50 元）；转账 THINK×14 → INTERRUPTED（"请确认是否向张三转账100元。"）→ 同 sessionId 回"确认执行" → CHUNK×5 → COMPLETE。平台侧 `ui-hitl-1` 对账 **4/4 PASS**、会话 `turnCount=2` 恰等于两轮输入 ⇒ EVT-01/03/04/08 转 PASS（用例 93 条：PASS 24 / NOT_RUN 68 / SKIP 1，命令见方案 §11） |
| 载体不做越界拒办（10-15 新发现） | 过网关问余额叶子"帮我炒股"，模型答"好的，我可以帮您分析股票投资…"并正常 COMPLETE 收尾（2.5s） | 定性为**载体能力缺口**而非网关伪造：上游没有 `OUT_OF_SCOPE` 信号，本层不许从展示文案反推原因。手册 §3 第 4 条预期已改口径，矩阵第 5 行不靠它签（详设 `79 §13-P-42`） |
| BL-9 的跨会话状态差集（10-15） | 并行会话报"BL-9 已解、3 轮全绿"，并说改过 `upstream/.../mock_reranker.py` 与 agentcore-ext | **本工作树实测不符，不得据此签收**：该 mock 相对快照 commit `770267e` 零改动（tracked、非 ignore），只服务 `/rerank` 且 `POST /v1/rerank` 实测 **404**，返回体是 `{"results":[{index,relevance_score}]}`（本就没有 `scores` 形态）；m2 里那枚 ext jar 仍是 BL-8 的 363518 字节 / 00:59:15（**11:2x 复测仍是这一枚** ⇒ 本会话 08:38 起的两个叶子用的是带 BL-8 桥与 traceId 修复的制品；他线报的 362973 覆盖没有落到这台机器的这个 m2 路径）；它引用的运行目录 `tmp/test/jiuwen-bank-run/20261015-110053/` 与捕获文件在本树不存在 ⇒ 那条线跑的是另一份检出。**我这条线下一步**：入口 18200 在本树实跑一次，同时验两件事 —— BL-9 是否真解、入口路径的终块形状（若入口用顶层 `message` 承载正文而 `answer.payload.output` 缺失，本层会判 ERROR 而非 CHUNK，须先实测再决定要不要放宽取词，不许猜）；另注意载体 runner 把 `reranker.api-base` 写成 `http://127.0.0.1:<port>/v1`，与 mock 实际只认 `/rerank` 的形状可能直接冲突 |
| BL-9 解除（10-15 13:39） | 入口 `intent_match` 之前 30/30 抛 `IntentMatchException`。真因是**载体 runner 把 `reranker.api-base` 写成 `.../v1`，而快照那份 mock 只接 `POST /rerank`**（`/v1/rerank` 实测 404）| **只改载体 runner**：api-base 去掉 `/v1`（新增 `-RerankerBaseSuffix`，默认空），并改为`git show HEAD:` 取快照 blob 落到 `work/mock_reranker.snapshot.py` 再跑 —— 磁盘那份已被并行会话就地改过，用它打出来的结论不属于这棵树。实测 `bank-20261015-133756`：`Intent selected status=MATCHED intentId=a2a:balance-agent:query_balance`，整轮 `IntentMatchException` 0 次 ⇒ BL-9 在本树解除（详设 79 §13-P-44）|
| 矩阵第 3 行的委托证据（10-15） | 此前一直缺"入口真的把请求交给叶子"这一腿（叶子 0 span）| **已拿到**：`bank-20261015-133756` 平台对账 **4/4 PASS**，本会话 3 条 trace、业务 span 同时含 `chain.IntentBankRouter` / `tool.a2a_delegate` / `chain.BalanceAgent` / `tool.query_balance`，逐行 systemKey 正确；叶子日志有 `A2AAgentExecutor task_released conversationId=bank-20…`。浏览器同形状另有一轮 `ui-entry-1`（5175→18302→18200）THINK×24 → CHUNK×7 → COMPLETE / 30.7s，对账同样 4/4 PASS（详设 79 §13-P-45）|
| 轮次虚高（10-15 新挂，挡第 3 行签收） | 一次用户输入被记成 **2 轮**：`turnCount=2`，两条 turn 的 `userMessage` 相同、`turnId` 不同，早那条 13:39:36 且 `aiMessage` 为空；`ui-entry-1` 同样复现。`payloadAvailable=false`、`agentName` 空、`intent=UNKNOWN` | 定性为**我方 BL-8 那批改动的直接后果**：`query` 与 `streamQuery` 各有一处终态，`AtomicBoolean` 只防同一调用重复、防不住一次请求走两条路径，且早发那条把终态记在 `onQuery` 之前。危害：EVT-11"回放轮数 = 会话事实行数"会被做成假数。修法（下一批，先红）：去重键改为"同一会话 + 同一 turn 身份"，身份只取上游给的 task/turn 标识，不许拿正文或时间近似凑；**不得**为了页面好看把第二条不记。第 3 行在此之前**暂不签**（详设 79 §13-P-46）。**2026-10-15 代码已改、平台未复跑**：同一 `parentTaskId` 的第二次终态不再发布；没有 task id 时把生成的 id 记回该请求对象。不同 task id 仍是两轮。叶子是另一个进程，这条收口盖不住跨进程的第二轮。第 3 行仍不签，要等下一轮真机 `turnCount` 等于用户输入次数 |
| 2026-10-15 | 不改 `732818f` 标题。第 10 行会话身份已分开（P-49）。**16:02 复跑 `bank-20261015-160118`**：新 ext 制品下一次「查我的余额」`turnCount=1` 且带上 traceId，委托到余额并返回 12,800.50；会话事实里的回复仍是空串，第 3 行不签。mock 快照改为按原字节落盘。第 4/5 行、第 2/9 行和阶段②③ 剩余项未在这一轮做完 | 进行中 |
| ext 编译闭包已提交（10-15） | BL-8 与 traceId 的修复此前只在工作区 + 本机 m2 那枚 363518 字节 jar 里，是本轮最大敞口 | 已提交 `agent-solution@dev-jiuwen` = **`a3ec86af3`**，13 个文件严格按编译闭包取：我的 5 个改动 + 新测试 + 编不过就缺的 `SessionEventOutcome` / `SessionEventProjection` / bridge 重载 / outbox `publishTerminal` / StreamObserver 终态（含其测试）+ 本模块 pom 的 `sqlite-jdbc.version` 属性块（缺它 HEAD 连 pom 都读不过）。**闭包证明**：`git archive HEAD` 到隔离目录、只叠这 13 个文件，`mvn -o -B test` = **472 跑 / 0 失败 / 0 错误 / 6 skip，BUILD SUCCESS**。混合文件 `OtelAutoConfiguration` 用"备份→HEAD 版+只贴 attach 一处→提交→还原"处理，还原后与备份逐字节一致；`logs/` 子系统、过滤器、装饰器、并发测试与他线无关改动均未进。**推送受阻（需主人定远端）**：`origin` 是 openJiuwen 官方仓 `gitcode.com/openJiuwen/agent-solution`，`git push --dry-run` 实测 **403 "You are not allowed to push code to this project"** ⇒ 这笔提交只能在本地分支，要推得先给我们自己的 fork/SSH 远端。**如实标注**：签收用的 m2 制品是从**含 logs 特性**的工作区构建的，与本次提交内容在"是否带 logs"上不同源，BL-8/traceId 那几处一致；下一轮若从提交点重建制品，需要重跑一次真机对账 |
| 阶段② 下一刀：卡片直发（10-15） | 前端一直靠 `richParse.ts` 从措辞猜卡，Java 话术猜不出来 ⇒ 页面只有纯文本 | **已落地**：只从上游结构量出卡（`tool_output` 的 dict、中断轮的 `questions`），卡只挂终结事件、`source` 恒 `server`；合同测试 11 → 14 组（先红 8 条）。真机过 vite 代理：余额轮 `COMPLETE` 带 `account` 卡 `total=12,800.50`/`totalLabel=当前账户（CNY）`，5.43s。转账回执这一轮没有结构量 ⇒ 按边界不出卡（详设 79 §13-P-47）|
| 更正：HITL 续接词（10-15） | 我在 P-43 写过"回『确认执行』即执行"，本轮原始 SSE 复测不成立 | 载体护栏要**字面**"确认"或"取消"；回 `确认执行` 会得到一条新的 `INTERRUPTED` 并把问法加强为"请明确回复确认或取消"，回 `确认` 才真执行（回执含单号 TR-DEMO-0001）。手册 §3 第 3 条已改，第 6 行的续接腿因此是"中断→回错被再问→回对执行"三段（详设 79 §13-P-48）|
| 阶段① 实跑记录（10-15） | 主人要求"下一轮只收阶段①"，且第 2/9 行不跑就得写未跑 | 已出 `docs/tests/observability/Jiuwen高码载体阶段①实跑记录-1015.md`：逐行判定 + 证据路径 + 复跑命令。结论是**没有一行能整行签**：第 4/5/6 行判 **FAIL**，第 1/2/3/9/10 行有证据但被 P-51..P-55 挡住，第 7 行 SKIP，第 8 行只满足一半，第 11/12/13/14 行本轮未跑。用例数字重测 = 93 条 / PASS 24 / FAIL 3 / NOT_RUN 65 / SKIP 1（命令见方案 §11）
| 第 2/4/5/9 行的复跑工具（10-15） | 这几行的判据是多轮 + 故障 + 并发形状，一次性 curl 复跑不了也留不下比对 | 新增 `test/observability/jiuwen_java_carrier_matrix_scenarios.py`（第 2/4/5/9 行与"一次输入恰一条终态"复检，打的是网关、判据用前端契约，平台侧自己查 trace/span 状态并带 `--settle-sec` 防"批导出窗口没到"的假空）。本轮它的判据把自己写的假结论也抓出来了（脚本第一版对第 4 行用"正文非空"当失败可见的代理，是错的，已改成看 span 状态）
| 轮次身份改成按请求（10-15） | P-51：入口三轮澄清共用同一个会话级 pending task，轮次身份取了 `runtime.parentTaskId` ⇒ 真中断轮被当重复删掉 | 只动 `JiuwenCoreAgentExtHandler.requestTurnId` 一处：改为在本请求上盖 `openjiuwen.observed.turnId`，同一实例第二次入口拿回同一个身份，task id 退回附加维度。先红 2 条（新增"两输入共用一个 task 必须两条轮次"、改掉对方 `eq("task-same")` 的断言）后绿 13/13；模块全量与 install 见 `tmp/debug/ext-install-1015.log`（详设 79 §13-P-56）|
| P-55 日志腿拆行（10-15） | 四条判据里都夹着"日志按 session.id 命中/隔离"，而本载体不产 OTLP 日志；近 24h 平台日志全部来自 `native-jiuwen`，本载体 producer 0 行 | 按主人的口径：不补日志、不拿 trace 与会话抵 —— 把这条腿从 SCT-01/04/09/10 拆成独立一行 **SCT-15（NOT_RUN）**，其余几腿按实测签或维持 FAIL。并行会话的 `otel/logs/` 未提交，不并进本次闭包（详设 79 §13-P-57）|
| 扫描闸门的正确调用与读数（10-15 更正） | 今天两笔提交说明里"上游凭据扫描退出码 0"是假验证：命令接了管道，`$?` 取的是 tail 的退出码；另一次没带 `--exclude */target/*`, 扫描去走炸开的 jar, 7 分钟零输出 | 重跑真验证：带台账与 `--exclude "*/target/*"`, 退出码 **0**，输出「扫描 120 个文件, 命中 0 处；台账 14 条, 已豁免 19 处, 异常 0 条」。规矩：退出码直接从命令取、不接管道；调用形状以 `scripts/observability/snapshot-jiuwen-java-carrier.ps1:215-221` 为准（详设 79 §13-P-58）|
| 第 4 行第一刀落地并按正确顺序复跑（10-16） | 主人授权"先做不碰对方文件的那两件"：rail 里写 span 状态 + runner 顶替清单加 `agent-core-ext-intent-suite` | **两件都落地、真机仍未见 span 错误，SCT-04 维持 FAIL**。① `IntentRoutingRail.afterToolCall` 在 `requestForceFinish` 之前用结构化 `ok=false` + `code` 写 `setStatus(ERROR, code)` 与属性 `openjiuwen.delegate.result_code`（不读"暂时不可用"那句文案），模块补 `opentelemetry-api` 与测试侧 `opentelemetry-sdk-trace`；先红 `expected: ERROR but was: UNSET`，后绿模块 **87 跑 / 0 失败 / 0 错误**，install 进 m2（132994 → 133853 字节）。② runner 顶替清单 3 → 4 件，启动日志确认内嵌旧副本被顶掉、炸开副本的 class 里查得到新方法 —— 新代码确实进了正在跑的进程。③ 复跑第一次**用错了注入顺序**（叶子停着时起入口）：意图目录只剩 4 个候选、那一轮没有 `tool.a2a_delegate`、应答是"未匹配到…"，属"没触发"不是"触发了没信号"，已按正确顺序重跑并把手册与判据前置补上（P-64）。④ 正确顺序那轮：8 条 span 全 OK、trace 级 `businessStatus=UNKNOWN / WAITING_SOURCE`，我写的属性一条 span 上都没有 —— `javap` 反查内核 `agent-core-java 0.1.16` 的 `ObservabilityRail`：工具 span 只在 `OtelSpanContext` 的 ThreadLocal 里、rail 回调期间从不 `makeCurrent()`，且 `afterToolCall` pop 出来无条件 `setStatus(OK)` + `end()` ⇒ **对等 rail 补不出这一腿**，三条路（授权改对方 rail 绑定 / 平台按结构化字段派生 / 认下内核缺陷拆判据）待批复（P-63）。已落地那半保留但不写成"已修"：等对方把上下文桥接提交后它才会生效 |
| 第 10 行整行签掉（10-16） | SCT-10 一直 `NOT_RUN`：会话腿 10-15 已证两行不折叠，但 Trace 腿没给对照系统 `mbank-demo` 灌过数 | 已补：会话 `row10-20261016-a`，载体半边真跑一轮（27.85s、COMPLETE、3 条 trace 含 `chain.BalanceAgent` + `sub_agent.dispatch`），对照半边按主人"不拉起 8080"的口径用已登记 producer `mobile-ai-bank-agent` 灌 1 条 OTLP trace（200、parsed=1）+ 1 条 `TURN_COMPLETED`（202）。读回：同名裸 sessionId 下 trace 列表 4 行、逐行 systemKey、0 行 UNKNOWN、两系统 traceId 不相交、turnCount 1 与 1 不相加、turn 不跨系统指 trace、裸 id 详情 409 `AMBIGUOUS_SESSION_ID` 候选两条 ⇒ **SCT-10 判 PASS**，日志腿仍归 SCT-15（`NOT_RUN`）不得抵掉。新工具 `test/observability/jiuwen_java_row10_cross_system_probe.py`，证据 `tmp/test/jiuwen-matrix/1016-row10.json`，详设 79 §13-P-65 与 §14-Q6。用例数字重测 = 94 条 / P0 61、P1 31、P2 2 / **PASS 26、FAIL 3、NOT_RUN 64、SKIP 1**（方案 §11 已第三次回填）。踩到一条读数坑：`R.unwrap` 有 `data` 时返回 `data`，而 409 的 `code` 在顶层 ⇒ 差点把"确实 409"判成不符 |
| 第 11、12 行实跑（10-16） | 阶段① 还剩这两行记"本轮没跑"，而它们只需要载体侧动作、不碰对方文件 | 都跑了，各判 **FAIL**，并挖出三条缺陷（详设 79 §13-P-66 / P-67 / P-68）。**P-66 采样器不统一**：runner 加 `-SampleRate` 后入口与叶子的命令行都是 0 —— 入口侧确实归零（对照轮采样 1 时入口有 4 条 trace），叶子侧仍 3 条 trace × 5 span ⇒ SCT-11 判据①"无 span 入库"不成立，EVT-14 的前置在整载体上造不出来（只能记"无法评估"，反向那半没被违反：会话仍 3 轮、`totalDurationMs` 是真值、假 0 字段为空）。ext 侧接线本身是对的（`OtelTrajectoryProperties` → `OtelAutoConfiguration:81` → `OtelSdkFactory:77` 建 `parentBased(traceIdRatioBased(rate))`），没定死的是内核另建那个 provider 的开关名，要定它得动对方三个文件或在叶子上做一次性实验，按 P-60 停手条件不做。**P-67 跨进程共用 producer 把终态事件撞丢**：runner 加 `-OutboxDir`，入口先用死端点 18999 打 2 轮（outbox 4 行 PENDING、`INVALID_INGEST_ACK`）→ `Stop-Process` 模拟崩溃 → 同一份库 + 真端口 9090 起回：4 行全部离开 PENDING、`attempt` 涨到 9，**2 SENT、2 转 `DEAD`（`HTTP_409`）** —— 平台唯一键是 (producer, session_id, sequence_no)，而 `sequence_no` 是每进程每会话本地计数，入口的 seq 1/2 撞上叶子已占的两行（那两条 `turn_id` 是裸 uuid 形态），重试到上限永久丢。**对照轮里叶子侧 seq 1/2/3 也全 DEAD ⇒ 正常轮次同样在丢终态事件**，只是会话行按 turn 身份归并看不出缺。SCT-12 因此 FAIL：续投机制成立、"事实不丢"不成立。三条出路（每服务一个 producer / 入口单点记终态 / 平台改幂等合并键）都不由我定。**P-68 入口每个输入落 2 条 `TURN_COMPLETED`**（同 `turn_id`、两条不同 `trace_id`；3 输入 → 平台 6 条事实）：轮次没虚高但事件层翻倍，与 `EVT-11` 的"终态事件数 = 用户输入数"直接冲突，也正是 P-52"turn 指向哪条 trace 不确定"的来源；机制核到调用点 —— ExtHandler 那侧 consult `claimTerminal`、装饰器全文件 0 处，同侧能挡跨侧挡不住，落点在对方未提交的装饰器，本轮只记录不动。用例数字重测 = 94 条 / P0 61、P1 31、P2 2 / **PASS 26、FAIL 5、NOT_RUN 62、SKIP 1**（方案 §11 第四次回填）。新工具 `test/observability/jiuwen_java_carrier_outbox_resume.py`（只读 outbox 的 SQLite 库与平台事实对账）、矩阵脚本加 `sampling` 场景；跑完入口已按默认参数复原（`-SampleRate 1`、不带 `-OutboxDir`） |
| EVT-11（P0）打满 30 轮（10-16） | 事件层对账一直空着，而 P-68 刚发现"一个输入两条终态事件"，不实测就不知道它会不会影响签收判据 | 已实测并判 **FAIL**：30 输入 → 网关侧 30 条终结事件、回放 `turnCount=30`、outcome 全 completed，但 `session_fact_events` 落 **60 行 / 30 个不同 turn_id** ⇒ 判据"回放轮数 = 会话事实行数"不成立（30 ≠ 60）。轮次没虚高、错在事件层翻倍（79 §13-P-68）。同时钉住 P-69：`cascade.turn_index` 到平台 0 个取值（63 条 trace、前 40 条展平 225 span 全无此属性，而同批 span 的 `session.id` 在）⇒ "由 span 派生的轮数"这一路目前无源可算，工具两个数都输出、不拿 chain 根冒充。用例数字第五次回填 = 94 条 / PASS 26、FAIL 6、NOT_RUN 61、SKIP 1。新工具 `jiuwen_java_carrier_evt11_turn_reconciliation.py` |
| 第 13 行与 P-69 复核（10-16） | 第 13 行一直记"未跑"，而 P-69 只说到"本载体 span 里没这个属性"，两条都不够硬 —— 到底是载体不产、还是平台没源？ | 都用只读 SQL 定了性：**图运行身份按系统数** `mbank-demo` 4238、`native-jiuwen` 117、`scope-a/b` 各 10、本载体 **0** ⇒ 第 13 行是**前提缺失**（上游入口是 DeepAgent/意图路由，不导出图定义），GRF-01/03/05/10 在载体侧无法开工；平台在无图身份时不设 `graphDefinitionUnavailableReason` 是代码路径决定（`TraceQueryService:742` 直接 return），所以 reason 为 null 不是缺陷。只剩 GRF-02 反向那半可证，需要浏览器截图（等主人点一下或授权口令）。**`cascade.turn_index` 全库 0 命中（所有系统都没有）** ⇒ "由 span 派生的轮数"在平台上根本没有数据源，P-69 从"本载体缺"升级为"平台侧无源"，要么补数据源要么改判据换源，两条都不由本层自定（79 §13-P-69 / P-70） |
| GRF-02 浏览器实测（10-16） | 上一轮我说"这一步只能主人做（要平台口令）"，其实仓里有 Playwright + 本机 chromium，不必等人 | 已做完：**页面行为是对的** —— 两条载体 trace 的运行视图渲染成"已采集调用"并明标"业务动态图 WAITING_SOURCE：未提供图定义"，没有观测回放按钮、没有虚线推断，只连原始父子边；正对照 `mbank-demo` 那条画出 GRAPH_RUN 1 + GRAPH_NODE 3 并带回放按钮，证明探针能区分。但 **GRF-02 仍 NOT_RUN**：它的前置要"跨两系统各不少于 3 个 GRAPH_NODE 且 0 份定义"，实测本载体 GRAPH_NODE 0（spanKind 只有 OTHER/TOOL/GEN_AI）、`mbank-demo` 有节点却带定义 ⇒ 现网凑不出这个组合，缺夹具或改前置，两条等待批复（79 §13-P-71）。新工具 `test/observability/grf02_no_definition_probe.mjs`、证据 `docs/tests/observability/evidence/jiuwen-grf02-20261016/`。三个自己的坑记进工具注释：SPA 在根路径（`/obs/` 会跳成 `/dashboard`）、列表页轮询让 `networkidle` 永不满足、登录卡片异步渲染导致 `isVisible()` 拍快照会误判成已登录 |
| 事故：我覆盖了并行会话未提交的 bind 重载（10-15 23:5x） | 为回退自己做不通的 handler 层失败映射，对两个主源文件跑了 `git checkout --`，把对方未提交的 `OtelRailBinding.bind` 两个重载一起抹掉 ⇒ 该模块当时编不过，23:56:55 由对方自己恢复（test-compile 退出码 0）；我随后那次单测又与对方构建撞车 ⇒ 14 条全 NoClassDefFound，新增否证测试标"未验"| 已如实入档 79 §13-P-62；源码未提交处无备份（fsck 无 dangling blob、无 stash），只有 m2 那枚 21:06 jar 还留着字节码 ⇒ 恢复要靠那条会话重写或按字节码反推，我不擅自反推。规矩补一条：同仓并行改主源文件时禁止用 `git checkout --` 回退，改前先把工作区版本备份到 tmp 并逐字节比对，只贴回自己那几行。另外 P-59 的落点被否证（79 §13-P-61）：信封在 handler 之前就被框架归一，SCT-04 继续 FAIL，真要做得动 intent-suite 轨 + 载体侧多顶一件制品 |
| 阶段③ 前置取证（10-16） | 主人顺序是“先写双投递等价测试再动解码”，但本树接收文件正被并行会话未提交改动占着，且真模额度账号级耗尽、m2 的 ext 制品属对方未提交构建 | 已做到“能测的地方”：otelcol-contrib 当 protobuf 编码器 + 本地原始 tap + 从官方 `.proto` 取字段号，三信号 A≡B≡C 全等价（两次实跑 protobuf sha256 相同）；四类必须显式归一实测计数（枚举 14、64 位整数 23、默认值省略 31、bytes 的 hex 与 base64 两套）；`JsonFormat` 把 traceId 打成 base64 已实测证伪；双编码夹具与三份坏报文夹具入库 `test/observability/fixtures/otlp-dual/`；PRO-01 前置实测为 415。**PRO 组仍全部 NOT_RUN**，实做归属见 79 §14-Q8 |
| PRO-09 半开慢发实测（10-16） | 我先前在用例里写"这条要的是行为、静态夹具造不出来，得等实做"——这话把自己劝退了 | 写了客户端探针 `test/observability/otlp_slow_body_probe.py`，实测出：静默 10s 得 400（恰等于容器 `connection-timeout: 10s`）、每 2s 滴 4s、每 6s 滴 12s；对照组显示 3 条慢发对 servlet 链耗时无可测影响 ⇒ "有界"靠的是 `max-connections: 200`／`accept-count: 50`，不是读超时。两条口径被推翻：§7-3 的"读 30s"比容器现状宽（已回写）；"行为类判据没法提前量"不成立。PRO-09 判据改成断 4xx 语义 + 台账，状态仍 NOT_RUN。触发机制未拆开（4/6/10/12s 都出现过），已如实写不宣称（79 §13-P-77） |
| 上游四元组漂移复核（10-16） | 台账里钉的还是 10-12 的 tip，而 P-73 刚证明"制品归属不核清就会把别人的代码当自己的证据" | 实测：`agent-solution@common` 从快照 `68fcb1c31`(09-30) 漂到 `ae30d76b4`(10-15)，**356 个提交**；我导出的 demo 子树 2 个提交、16 文件 +1282 行，**新增真多候选消歧验收测试 + credit/debit 两枚候选叶子（快照里没有）**；新 tip 钉版未变 ⇒ 升级不撞版本墙。但升级 = 整目录替换 + 重跑阶段①，而真模额度账号级耗尽 ⇒ **本轮不升级、不动 `upstream/`、不手改 VENDOR 机械字段**（那张表归快照脚本生成），只登记漂移与解除条件。另量六仓远端：jiuwenswarm 与 agent-runtime 漂、agent-studio 未漂、我方三条本地线远端不存在（G-BOM #15 的形状）。清点还翻出两件事：矩阵 14 行没覆盖上游 30 条场景里的四族（A/E/F/H，P-80）；上游 D6 把"取消"断言成 completed，与我方 SCT-05/06 判据正面冲突（P-79）⇒ 都挂给主人裁，见 79 §10.2 与 §13 |
| 远端漂移对账做成工具（10-16，G-BOM #15 的补齐件） | 10-03 就定了"对账脚本要看得见远端分支漂移"，但 `openjiuwen_compatibility_bom.py` 此刻带着并行会话未提交改动，不能在它上面改；而引用旧结论前必须按四元组复核（`AGENTS.md §4`），手工敲命令不可复用 | 新增 `scripts/observability/upstream_remote_drift.py`：默认只看本地 refs，`--fetch` 时只更 refs 不动工作树，**远端无此分支单列 LOCAL_ONLY**（我方 `dev-jiuwen` 线），退出码 1=有漂移可直接当闸门。实测：agent-solution@common 相对本地 HEAD 落后 438/超前 7 diverged（相对快照点才是 356，两个数用途不同不许混用）；jiuwenswarm 落后 158、openjiuwen-agent-core 落后 25、agent-runtime 落后 18、agent-studio equal；详设 §13-P-81。**过渡件**：等 BOM 脚本的对方改动并入后把判定合过去，不留两份真相源 |
| 上游现行口径复核（10-16） | 漂移量出来后，`00` 里几条依赖上游远端状态的表述（R-34/R-35/R-37/R-42）最近一次取证还是 09-29/10-03，凭记忆引用不稳 | 到**当前远端 tip** 逐条复核：R-34 仍 18 文件/6,340 行、`store.py` 2,235 → **2,237**、`_SCHEMA_VERSION=3` 未变、目录内无外发关键词；R-35 顶层仍只有 `web`、`TAB_ORDER` 只一 tab、后端仍 127 行 ⇒ 定位修正仍成立；R-37 的官方 OTLP/JSON 编码器在新 tip 上**仍在**（但补一条更硬的：切换默认路线前，四类 json↔protobuf 归一必须由载体侧编码器保证）；R-42 零漂移。R-53① 的 semconv 钉版本轮未复核，引用时仍标 10-03。结论：没有改变任何"以谁为准"，只有 `store.py` 一个数字要更新 ⇒ 不单独提交 `00`（该文件自 10-11 起混合未提交），复核件落 `docs/reviews/observability/上游现行口径复核-1016.md` |
| 平台 json 入口键名方言实测（10-16） | 一直假设"json 直投路径"按 OTLP/JSON 规范写就能收；PRO-11 的判据也只写"hex 小写"这一格 | 实测三形态差分：snake_case+枚举名 ⇒ **200 且零入库**（I-4 最坏形状）、只换键名 ⇒ 400、camelCase+枚举编号 ⇒ 200 且 parsed:2 入库 2 行。根因从 `git show HEAD` 的 DTO 即得（全 camelCase 绑定 + `ignoreUnknown` + 无命名策略）。 ⇒ 阶段③ 的"共用同一份归一模型"必须以这套方言为目标结构；上游 `otlp_codec.py` 恰好发这套（等于第二个实现印证枚举要编号、bytes 要 hex）。工具 `test/observability/otlp_json_naming_probe.py`；在跑的 9090 是对方构建，归属限定同 P-73。并登记：探针留下 2 行 `UNKNOWN` 合成行；夹具合成 id 已从借用真 trace id 改为 `5eed0000…` |
| Q9"额度"我自己往前推了一步（10-16） | Q9 挂着"要么充值要么全停"，但没验证过账号里是否真没有一个有额度的模型；顺手也验证了 P-64 的修法 | 只读探测（不花钱、不碰控制台）：176 个模型名里 `qwen3.7-flash`/`qwen3.8-flash`/`qwen3.8-max` 有额度且支持 tool-call。载体端到端在候选模型上跑通第 3 行形状：入口 + 叶子 **295,135B、真余额、平台对账 4/4 PASS**；过程中否证了 P-64 的"启动顺序"归因，真机制是**意图目录异步收敛**（`version=1 matchableIntents=3` 先出、带 a2a 的 `version=2 matchableIntents=4` 晚 16 秒），runner 已加 `-WaitCatalogSec`/`-ExpectMatchable` 并把 `catalogSeen`/`modelName` 写进摘要（证据自标状态与模型）。**没换基线**：换名要连带改 token 口径（候选档无 `reasoning_tokens`）、写死 `llm.qwen3.8-27b` 的判据与全部既有真机证据标签 ⇒ 归主人（Q9 收窄为"换不换"）|
| 日志读路径的读数规矩被实测反转（10-16） | P-57 写下过"参数名是 sessionKeyword，用 sessionId 会得到 0 行的假空"，我据此让对账工具一直用 sessionKeyword | 现反转：`sessionKeyword` 才是空转的那个（基线 total 1295、带 keyword 还是 1295），`sessionId=` 真进谓词（真会话 3 行、载体会话 0 行）；且这几种查法 `appliedFilters` 全回 null，与 `00 §1` 现行口径不符 ⇒ ① 工具改用 `sessionId`，并把"参数是否空转"记进输出——第一版用 keyword 的 total 与 sessionId 的 total 互比是**错的**（载体会话两者都 0，会把"没数据"记成"空转"），第二版改成与不带会话参数的基线比，同轮四项对账判据仍全 PASS；② 载体日志腿的否定结论改打存储层 SQL（新 ext 制品下仍无任何 balance-agent/intent-bank-router 日志 ⇒ 前提成立，SCT-15 继续 NOT_RUN）；③ 空转参数不回 4xx 与不回显 applied_filters 这两条**报给对方那条正在改日志读路径的会话**，我不动他们的文件。详见 79 §13-P-86 |
| 待批复清单补齐并把已量数字写进去（10-16） | P-67 的三条出路只记在 §13 单元格里、没进 §14 待批复；Q9 当时还写着"要么充值要么全停"，但我随后自己测出了有额度的候选模型；Q7 的 ext 提交笔数与分支 tip 也没复核 | 新增 **Q11**（多进程共用 producer 撞 `uk_session_fact_sequence`：崩溃轮 2 条 `HTTP_409` DEAD、对照轮叶子 seq 1/2/3 全 DEAD，三条路与各自代价摆出来，我倾向"终态只由会话所有者单点记账"，SCT-12 选定前维持 FAIL）；**Q9 从"花钱或停"收窄为"换不换基线"**（`qwen3.7-flash` 已实测全链路与对账 4/4 通，换名要连带改 token 口径与既有证据标签）；**Q10 加一个变量**（那枚 m2 制品一天内从 367447B 长到 370376B，结论只能绑当次字节数）；**Q7 复核修正为三笔**（`agent-solution@dev-jiuwen` tip 实测 `b74d4254d`，我先前记的第四笔不存在——按记忆写 SHA 之前要用 `git log` 核） |
| 入口委托轮的卡片源翻案（10-16，阶段② cards 直发补全） | P-47/P-48 把「入口那条路没卡」判成上游边界：顶层只有委托回执 `tool error: 查我的余额`，正文只有 `answer.output` | 逐块解析 20261016-053910 那轮的原始 SSE 后发现**结构其实到了**：入口把叶子每一块转发成 `metadata.agentEvent.type=output` 的 `content` 件（顶层无 `type`，网关整批看不见），其中 1 条是叶子 `tool_output` 且 content 为真 dict（balance 12800.5/CNY/当前账户/COMPLETED），同轮这种块 303 个 ⇒ 不是上游没给是我方没认。处置：网关只认转发件里的 `tool_output`（文本一律以顶层为准，实测转发件里的 llm_output/llm_reasoning 与顶层同句重复）；判据换成真录制回放（两份 jsonl 夹具 + `jiuwen_gateway_upstream_replay_test.py` 六组，先红后绿、变异检查过：摘掉那半个函数卡立刻变 None 而正文不变）；既有 15 组合同测试仍绿、扫描与表体检退出码 0。**FE-06 页面渲染腿仍 NOT_RUN**（要主人点一次确认）|
| 网关的 cards 还要穿过 HTTP 才算到前端（10-16，接 P-87） | 回放测试调的是纯函数 `translate_stream`，证不到 `_read_sse` 逐行解析 + 逐帧 flush 那两段；而入口转发件是**嵌套 JSON**，最容易在这两段里断帧或攒成一次性发送 | 新增 `test/observability/jiuwen_gateway_http_e2e_test.py`：假上游逐帧 flush 真录制夹具、网关在 127.0.0.1 随机端口起服务、客户端按前端那套 `POST /api/bank/chat?sessionId=` 读 SSE。五组断言退出码 0 = 帧帧合法 JSON 且终结态带 `source=server` 的 account 卡（12,800.50）、删结构源不出卡、**首帧落在"上游第 N 帧后睡 1.2s"的窗口内**（真流式）、上游不可达只发一条 ERROR 且 `outcomeReason=UPSTREAM_ERROR`、入站空正文不打上游。两处自纠记在案：① 第一版把"真流式"写成上游发完第 1 帧就睡，而夹具第 1 帧是 `task_output`、网关对它什么都不发 ⇒ 会假红，改成用 `first_visible_frame_index()` 让翻译层自己算 N；② 真流式那组自带变异检查（把 `stream_events` 换成整段缓冲版，断言必须破），实测破了 ⇒ 不是空转断言。FE-06 仍 NOT_RUN：页面渲染那一腿要主人点一次确认 |
| 出《阶段② 实跑记录-1016》并修两处引用与数字（10-16） | 阶段① 有实跑记录、阶段② 的证据散在 plan 行账与提交信息里，主人要的交付顺序（测试→报告）缺这一件 | 新件 `docs/tests/observability/Jiuwen高码载体阶段②实跑记录-1016.md`：分层现状表（纯函数 / 真录制回放 / HTTP 腿 = PASS，真载体在线与浏览器渲染 = **未做**，并给两条手工步骤的具体命令与预期露馅点）、逐组判定表、夹具 provenance 与块数（实测 144 块 / 408 块）、两处自纠（真流式睡眠插入点要算出来、缓冲版变异检查）、仍被 Q5/Q8/Q9/Q11 挡住的清单。顺手修两处：① HTTP 测试文档把 Accept 头那条坑引成 P-36，**实为 P-38**（P-36 是会话事件与 trace 断链）；② 记录头写"93 条用例"，**实测 94 条**（PASS 26 / FAIL 6 / NOT_RUN 61 / SKIP 1，按状态列首词逐行数出） |
| 真载体在线的 cards E2E 补做（10-16 06:32，接 P-87） | 阶段② 记录 §4 步骤① 写着"本轮没做"，而离线三层（纯函数 / 录制回放 / HTTP 腿）不能抵在线腿 | 载体 `-Scenario balance -ModelName qwen3.7-flash -WaitCatalogSec 90 -ExpectMatchable 4 -Keep -RerankerPort 18199`（入口应答 659,678B、catalogSeen=catalogVersion=2 candidates=4）；网关指 18200 用 **18310**（18300 上那只不是我起的进程，不动）；会话 `live-cards-1016`：**52 条事件（THINK 45 → CHUNK 7 → COMPLETE）、首帧 0.83s、墙钟 8.2s、正文"余额"只 1 次、COMPLETE 带 `source=server` 的 `account` 卡 `12,800.50`、以 `[DONE]` 收尾**，平台对账 **4/4 PASS**（trace 3 行、session 1 行、逐行 systemKey、业务 span 含 chain.IntentBankRouter/chain.BalanceAgent/tool.a2a_delegate/tool.query_balance）。同轮日志腿读数与 P-86 一致（sessionId 0、sessionKeyword=基线 1295、appliedFilters null）。**归属限定**：runner 报"用 m2 当前制品顶掉内嵌旧副本 360271→370376B、132994→133853B" ⇒ 这轮跑在并行会话的 m2 制品上，数字不签到我方三笔本地提交（Q10 定了我再按闭包重算复跑）。收尾只结束自己起的三个 pid（63748/35472/31716），18300 与 18099 上的进程未动。FE-06 仍 NOT_RUN：页面渲染那一腿要主人点 |
