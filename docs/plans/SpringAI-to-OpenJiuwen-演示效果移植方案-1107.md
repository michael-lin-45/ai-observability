# Spring AI → OpenJiuwen 演示效果移植方案（调研与估算）

- 日期：2026-11-07（第二轮修订：文本契约 / 购买纠正 / 顺序调整）
- 范围：调研 → 实施 B1–B5（2026-11-07）→ 本轮按新拍板增量修订。已改 adapter 产品代码；仍不起服务、不占端口、不碰共享 Redis 6379 与用户 `.m2`（测试用项目本地仓库）。
- 工作树：后端 `d:\GitHub\worktrees\mobile-ai-bank-demo-observation-1102`（分支 `codex/jiuwen-closure70-1103`）；前端 `d:\GitHub\worktrees\mobile-ai-bank-ui-observation-1102`（分支 `codex/jiuwen-closure70-ui-1103`）
- 证据边界：静态源码阅读 + 用户实测描述 + workflow-bank 离线单元测试（74/74 PASS）。**未起栈、未跑 UI、未跑 E2E、未开可观测窗口、未跑真实模型轮**，运行态一律写 NOT_RUN。
- 修订原则：不重开整份调研；只增量改结论、证据与排序。新结论覆盖旧结论时，旧结论保留删除线语义（直接改写，不留矛盾版本）。
- 截图：用户提供 5 张 Spring AI 效果图作为目标参照；本文以代码为准，未做像素级核对。

---

## 0. 结论摘要

1. **Spring AI 的“好看”并不来自后端下发卡片结构，而是来自“后端文本格式 + 前端解析器”这一组合**。UI 的富卡片由 [richParse.ts](../../../mobile-ai-bank-ui-observation-1102/src/lib/richParse.ts) 从纯文本即时解析；后端 `StreamChunk` 只有 `type=intent/content` 等字段（`src/main/java/com/mobileagent/app/data/StreamChunk.java:27`、`infrastructure/SseOutputAdapter.java:57-59`），没有 `cards` 数组。
2. **OpenJiuwen 版“丑/单调”的直接原因有三类**，且可逐项定位：
   - **数据少**：产品从约 48 条降到 2 条，且只有 `product/risk/annualRate` 三个字段（`upstream/.../BankTools.java:129-131`）；
   - **文本形态不同**：`renderPayload` 输出 `账户 当前账户 余额 12800.5 CNY`、`1. 稳盈90天（风险R2，年化2.8%）`（`adapter/workflow-bank/.../WorkflowBankChatController.java:401-431`），不匹配前端解析规则；
   - **路由覆盖窄**：`route()` 只认“余额 / 理财|推荐 / 产品|解读 / 转账|汇款”（同文件 `:292-308`），天气、转人工、收益、持仓、收支、风险评估全部落到 `OUT_OF_SCOPE`。
3. **卡片路线＝A（已拍板）**：只走文本，前端 `richParse` 一套共用；不做 `cards` 结构化下发。目标对齐方式进一步明确为：Spring AI 与 OpenJiuwen **各自实现手机银行后台，但输出形态对齐同一份文本契约**，让前端 UI 与可观测平台看到一样的效果。
4. **核心交付物是“两栈共用文本契约”（§2.8）**：每个场景的标签名、字段顺序、单位、空值写法、金额格式逐项写死，供两个后端各自实现。本轮不追求“搬 Spring AI 代码”，而是先冻结文本契约，再让两栈各自对齐。
5. **产品六项字段（收益率/期限/风险等级/起购/费率/资产）先只走文本**：不加结构化扩展字段，避免打破 P10 冻结的 61 项对照清单（一侧多字段即判红）。结构化扩展记为“后续可选”，不进本轮实施；P10 背景与图例见 §3.3.1–§3.3.2。
6. **理财购买已纠正：不是“从未实现”**。Spring AI 侧通过 orchestration 支持购买：`wealth_agent` 单步 plan（`stepId=s-0`、`intent=WEALTH_PURCHASE`、只调匹配工具、完成即输出）+ L1 上下文合并 + 中断提问（基金名/代码/风险/金额/扣款账户尾号/净值/预计份额）+ 完整复述三要素校验 + 提交回执。准确文件行号见 §2.5。OpenJiuwen 18411 侧是**未接入/待移植**，不是两栈都没有。
7. **`gateway.py` 已支持 `INTERRUPTED`/`DISAMBIGUATION`**（`:222-267`、`:357`）；购买失败不能静态归因“网关缺确认帧”，必须落到 18411 的 controller / plan / tool 具体链路。
8. **修订后的顺序**：文本契约（两栈共用）→ 产品解读修复验证 → 编排式购买移植 → 回执形态对齐；真实模型轮继续记 NOT_RUN。
9. **B1–B5 已完成的部分仍有效**：B2 账户总览、B5 产品规格文本就是 §2.8 契约的第一版实现；B4 代码修复已完成，但“在线命中证据”仍属运行态，保持 NOT_RUN。
10. **`活钱A ETF` 是负向用例**：产品名故意不存在，RAG/目录返回无数据并给兜底提示是**预期行为**；它与 B4 缺陷判据分开——缺陷只针对“真实存在的产品名也匹配不上”（精确相等匹配）。
11. 主要协议冲突仍列 3 处：`cards` 字段双语义、SSE/P05 身份键、产品字段与 P10 冻结 schema；前三者已按拍板收敛，见 §3。

---

## 1. 资产清单（Spring AI 可复用资产）

> 可复用度：**原样搬**＝纯数据/纯文案，去掉框架依赖即可；**需改造**＝依赖 Spring AI 类型、图状态或跨模块；**需重写**＝OpenJiuwen 侧无对应承载点。

| # | 资产 | Spring AI 出处（文件:行） | 形态 | 可复用度 |
|---|---|---|---|---|
| A1 | 产品目录主数据（约 48 条，含理财/基金/股票/保险/黄金） | `src/main/java/com/mobileagent/app/mock/ProductCatalog.java:106-238`（`p(...)` 条目构造） | Java `record Product` + 常量表 | **需改造**：跨模块搬为共享 fixture（见 §3.3） |
| A2 | 产品字段集：`code/name/family/type/focus/riskLevel/riskLabel/yieldText/term/fee/minInvest/assets/aliases/unitPrice` | 同文件 `:69-83` | 纯字段 | **原样搬**（字段定义） |
| A3 | 产品名归一与别名匹配 `find()` / 单位价 `unitPriceOf()` | 同文件 `:317-348` | 纯 Java 逻辑 | **原样搬**（可移植为工具函数） |
| A4 | 账户总览富文本（总资产/可用/冻结 + 持仓明细 + 近3月收支 + KPI） | `mock/MockBankingService.java:330-392`（文本构造 `:359-392`） | 纯字符串模板 | **原样搬**（文案与 `【】` 分节） |
| A5 | 理财推荐文案（风险×类型×方向，含“黄金ETF联接”等） | `mock/MockBankingService.java:116-227` | 纯字符串模板 | **原样搬**（需补 type/area 归一） |
| A6 | 产品解读模板（9 个规格字段 + 适合人群） | `mock/MockBankingService.java:244-271` | 字符串模板 + 目录 `find()` | **需改造**（依赖 A1/A3） |
| A7 | 转账执行与回执文案 | `mock/MockBankingService.java:41-47`；`workflow/TransferGraphConfig.java:251-270` | 纯文案 | **原样搬** |
| A8 | 基金购买确认/回执（确认三要素、订单号/状态/费率/扣款账户） | `workflow/WealthPurchaseGraphConfig.java:853-864`、`:925-927`、`:1110-1116` | 文案模板，依赖真实订单状态 | **需改造**（依赖真实的受理/结算语义） |
| A9 | “转人工”握手文案 | `domain/ChatService.java:53-59`；`observability/HandoffKeyword.java:12-27` | 纯文案 + 关键词 | **原样搬** |
| A10 | “天气”不可用文案 | `domain/ChatService.java:61-66` | 纯文案 | **原样搬** |
| A11 | RAG 内存索引与文档源（产品目录→`product:{code}` 文档，metadata 白名单） | `rag/adapter/ProductCatalogDocumentSource.java:121-183`；`rag/config/RagRetrievalConfiguration.java:51-138`；`rag/adapter/SimpleVectorStoreIndexManager.java:224-263` | `SimpleVectorStore` 内存索引 + 阿里云 embedding | **需改造**：OpenJiuwen 侧无 RAG 承载点（见 §1.1） |
| A12 | RAG 参数（indexName/candidateK/topK/minScore=0.62/batch/timeout） | `src/main/resources/application.yml:119-126`；`rag/config/RagBusinessConfiguration.java:62-75` | 配置 | **需改造** |
| A13 | 前端富卡片渲染（产品/账户/规格/确认/回执/选项卡） | `src/lib/richParse.ts:244-357`（账户）、`:461-493`（回执）、`:507-597`（确认）、`:670-706`（产品/规格）、`:825-991`（追问卡）；`src/components/cards/RichCardRenderer.tsx:29-67` | 前端组件 | **原样复用**（OpenJiuwen 不需要重写渲染） |
| A14 | 转账收款人预置名称（李小白/张小黑/宋小江）与金额档位 | `src/lib/richParse.ts:842`、`:799-804` | 前端硬编码 | **原样复用** |
| A15 | 四个默认推荐问（聊天/账户/理财） | `src/components/ChatView.tsx:20-25`；`src/components/AccountView.tsx:18-30`；`src/components/WealthView.tsx:20-25`；`TransferView.tsx:18-22` | 前端硬编码 | **原样保留**，需后端补齐路由 |

### 1.1 关键判断：RAG 与“活钱A ETF”

- Spring AI 的 RAG 是**进程内 `SimpleVectorStore` + 启动后异步建索引**，语料只来自 `ProductCatalog`（`ProductCatalogDocumentSource.loadAll()`），检索后由 `ProductKnowledgeService` 回填证据并交给 LLM（`WealthInterpretGraphConfig.java:247-282`、`:335-406`）。
- **OpenJiuwen 侧目前没有 RAG/embedding/向量库代码**（对 `demo/mobile-bank-jiuwen-java/adapter` 与 `upstream` 的 `embedding/vectorstore/知识库/knowledge` 检索无命中）。因此“内存 RAG 保持一套”不是搬数据文件，而是**在 OpenJiuwen 侧新增一个等价的检索承载点**，或在无 RAG 情况下用目录工具 + 确定性模板先保证演示（见 B8）。
- **“活钱A ETF”在两个仓库、`master`/`dev` 分支、`src`/`docs`/`test` 中均未命中**；Spring AI 目录里最接近的是“黄金ETF联接”（`ProductCatalog.java:134-135`）。请确认准确产品名；若不确认，该手工问题仍会落到产品解读兜底路径，无法靠本次移植自动修复。

---

## 2. 差异清单（逐场景、到字段与文本形态）

### 2.1 余额 / 账户总览

| 维度 | Spring AI | OpenJiuwen 现状 |
|---|---|---|
| 数据字段 | 总资产、可用余额、冻结/持仓、股票、理财、基金、保险、3 个月收入/支出/净收入、月均、储蓄率（`MockBankingService.java:330-392`） | `query_balance` 只回 `account/balance/currency`（`BankTools` 余额工具）；文本见 `WorkflowBankChatController.java:402-408` |
| 文本形态 | `您的账户综合信息：` + `【账户余额】` + `- 总资产：…元` + `【持仓明细】` + `【近3个月应收情况】` | `账户 当前账户 余额 12800.5 CNY` 一行 |
| 前端卡片 | `richParse.parseAccountSummary` 要求同时出现“总资产”与“可用余额”，再解析 `【持仓明细】`/`【近3个月应收情况】`（`richParse.ts:244-357`） | 不满足解析前提 → 只出文本；`WorkflowToolCards` 可能额外挂一张只有 `account.total` 的薄卡片（`WorkflowToolCards.java:21-36`） |
| 缺口 | — | 6 类持仓 + 3 个月现金流 + 3 个 KPI + 富文本格式全部缺失 |

### 2.2 转账

| 维度 | Spring AI | OpenJiuwen 现状 |
|---|---|---|
| 预置收款人 | 前端 `李小白/张小黑/宋小江` + 可自定义（`richParse.ts:841-857`） | 无预置人名卡；`validate_transfer` 只校验非空与金额（`BankWorkflowComponents.java:70-79`） |
| 金额档位 | `¥500/¥1,000/¥5,000/¥10,000` 表单卡（`richParse.ts:799-804`、`:921-947`） | 无金额档位卡 |
| 回执字段 | 收款人、金额、用途、流水号（`MockBankingService.java:41-47`） | `recipient/amount/currency/transferId`（`WorkflowBankChatController.java:422-425`），无用途/卡号/余额变动/状态 |
| 文本形态 | 与 `richParse` 回执/规格卡兼容 | `转账成功：收款人 …，金额 …，演示流水号 …`，可读但不成卡 |

### 2.3 理财推荐

| 维度 | Spring AI | OpenJiuwen 现状 |
|---|---|---|
| 产品数量 | 约 48 条（`ProductCatalog.java:106-238`） | 默认 2 条：稳盈90天(R2,2.8%)、进取180天(R3,3.6%)（`BankTools.java:129-131`）；P10 fixture 开启时也只扩数量，仍只有 3 字段（`:133-139`） |
| 风险维度 | 保守/稳健/激进 × 理财/基金/股票/保险/黄金 × 科技/新能源/石油/全部（`MockBankingService.java:116-227`） | `validate_risk` 只支持 R2/R3（`BankWorkflowComponents.java:30-33`）；`filter_risk` 按 risk 精确过滤（`:37-42`） |
| 文本形态 | `- 稳利宝稳健版: 年化收益3.5%, 中低风险, 灵活申赎`（可被 `isProductBullet` 识别，`richParse.ts:147-154`） | `1. 稳盈90天（风险R2，年化2.8%）`（`WorkflowBankChatController.java:409-420`）——**不含“年化收益”前缀、期限、产品类型**，不满足产品行判定 |
| 卡片结果 | 产品列表卡（`richParse.ts:670-685`） | 无产品卡；至多纯文本 |

### 2.4 产品解读（**阻塞移植的前置缺陷**）

| 维度 | Spring AI | OpenJiuwen 现状 |
|---|---|---|
| 数据来源 | 目录 `find()` 支持规范名/代码/别名/包含匹配（`ProductCatalog.java:317-348`）；RAG 证据 + 目录回填（`WealthInterpretGraphConfig.java:247-282`） | `PRODUCT` 计划复用推荐子流程（`BankWorkflowPlans.java:76-94`）；`select_product` 用**完全相等**匹配推荐列表（`BankWorkflowComponents.java:53-59`），否则抛 `PRODUCT_NOT_RECOMMENDED` |
| 返回字段 | 代码、类型、风险等级、年化收益率、期限、起购金额、申购费率、底层资产、适合人群（`MockBankingService.java:244-271`） | 仅 `product/risk/annualRate`（`BankWorkflowComponents.java:61-68`） |
| 用户可见结果 | 规格卡（`richParse.specTitleFrom` 要求同时含“风险等级/年化收益率”，`richParse.ts:762-767`） | `【DEMO】产品解读结果：` + map 文本；未命中时 `UNSUPPORTED_PRODUCT` / 异常 → 兜底话术 |
| 结论 | **真实存在的产品名**（如“稳利宝稳健版”“黄金ETF联接”）在 2 条推荐列表之外时**必然匹配不上**——这是本轮要修的缺陷；`活钱A ETF` 是**负向用例**，本就不存在，返回兜底提示属预期（见 §0.5） |

**产品数据字段缺口（用于缺陷定位，回应本轮新增要求）**：

| 字段 | Spring AI 有 | OpenJiuwen 有 | 后果 |
|---|---|---|---|
| `code` | 有 | 无 | 无法按代码/别名命中 |
| `type` / `focus` | 有 | 无 | 规格卡“产品类型”缺失 |
| `riskLevel` + `riskLabel` | 有（R2/中低风险） | 只有 `risk`（如 R2） | 卡片风险标签退化 |
| `yieldText` | 有（含“年化收益”前缀/浮动标记） | 只有 `annualRate`（如 2.8%） | 不满足产品行/规格卡解析 |
| `term` | 有（灵活申赎/锁定N个月） | 无 | 期限字段缺失，产品卡无法形成 |
| `minInvest` | 有（起购金额） | 无（P10 fixture 有 `minAmount` 但未返回） | 金额追问无“起购”依据 |
| `fee` | 有（申购费率） | 无 | 回执/解读字段缺失 |
| `assets` | 有（底层资产） | 无 | 解读缺少风险解释材料 |
| `aliases` | 有 | 无 | 用户说法与目录名对不上 |

→ 这些字段正是 OpenJiuwen 侧“数据源缺口”，可作为 B4 缺陷修复的输入清单。

### 2.5 理财购买（**已纠正：Spring AI 通过 orchestration 支持；OpenJiuwen 18411 侧是“未接入/待移植”**）

**结论先行**

- Spring AI 8080 的理财购买由 orchestration 单步 plan 驱动：Planner 产出 `stepId=s-0 / intent=WEALTH_PURCHASE`，`wealth_agent` 只调与意图匹配的 `wealth_purchase` L2 工具；L2 子图在确认节点前 `interruptBefore`，回 `INTERRUPTED + question`；用户完整复述三要素后 resume，执行 auth→submit→orderStatus，产出回执。
- OpenJiuwen 18411 的 workflow-bank **没有 PURCHASE 计划、没有购买工具绑定、没有确认/回执文本**，所以 UI 直连 18411 走购买续轮会落到 `OUT_OF_SCOPE`。这是“未接入”，不是“两栈都从未实现”。
- `gateway.py` **已支持** `INTERRUPTED`/`DISAMBIGUATION` 翻译与透传（`:222-267`、`:357`）；购买失败不能静态归因“网关缺确认帧”，缺口在 18411 的 controller / plan / tool 链路。
- 分类改为：**Spring AI 侧已实现（有代码证据）；OpenJiuwen 18411 侧未接入（待移植）**。用户观感上的“以前能跑”对应 Spring AI 8080 或 Jiuwen 原生窗 18310→18200/18204 的购买链路。

**Spring AI 证据链（意图识别 → plan → L1 合并 → 工具选择 → 中断确认 → 复述校验 → 提交回执）**

| # | 环节 | 准确证据（文件:行） | 说明 |
|---|---|---|---|
| 1 | 意图识别（注册表） | `src/main/resources/application.yml:210-217`；`src/main/java/com/mobileagent/app/config/DomainServiceConfig.java:125` | `WEALTH_PURCHASE` / domain `WEALTH` / `graph-bean: wealthPurchaseGraph` / description「购买理财产品」/ param-schema「理财产品名称, 购买份额数」/ scope 买·购买·申购·买入·认购 |
| 2 | 域 Agent 与步骤边界 | `application.yml:416-459`（`wealth_agent`）；`:423`（列出 `wealth_purchase`）；`:438`（交易类 `WEALTH_PURCHASE` → 直接调 L2 工具）；`StepInputEnricher.java:422-429`（步骤边界「只调用与意图匹配的工具…完成本步骤任务后立即输出结果，不要继续追问或执行额外操作」） | 步骤边界是每次 step 注入的固定指令，与用户样本「完成即输出、不追问、不做其他步骤」一致 |
| 3 | plan 生成（单步） | `orchestration/OrchAgentConfig.java:100-146`；`orchestration/node/PlanParser.java:106-107`；`:128-133` | PlannerAgent 从 `routing.intents` 动态生成意图列表；plan 的 step 索引 0 → `stepId=s-0` |
| 4 | L1 上下文合并 | `orchestration/GraphRunner.java:68-80`；`orchestration/L1InterruptScanner.java:41-105`；`orchestration/node/StepInputEnricher.java:104-140`；`application.yml:457`（`wealth_agent` 的【L1上下文合并规则】） | 扫描各域 `collectL1Context(sessionId)`，把「用户输入 + 中断提问 + L1 threadId」注入 Planner 输入与 step `rewrittenInput`；购买样本的两段用户输入与中断提问即由此合并 |
| 5 | 工具选择 | `orchestration/OrchAgentConfig.java:222-259`（`:253` `firstIntent.getName().toLowerCase()`）；`orchestration/node/StepPreparator.java:134-165`（`:152` 注释 `WEALTH_PURCHASE → wealth_purchase`） | 域 Agent 由 `routing.intents` 自动推导工具名；`WEALTH_PURCHASE` 对应 `wealth_purchase` |
| 6 | 中断确认帧 | `workflow/WealthPurchaseGraphConfig.java:61-63`、`:228-231`、`:920-936`、`:1034-1038`；`workflow/AbstractGraphConfig.java:75-81`、`:775-777`；`execution/GraphExecutionEngine.java:399-409`、`:476-491`；`data/StreamChunk.java:107-108`；`data/ChunkType.java:20` | `askNode` 自动登记 `interruptBefore`；子图停在确认节点 → `StreamChunk.interrupted(intent, question)` → SSE 终态 `INTERRUPTED` |
| 7 | 复述校验 | `workflow/WealthPurchaseGraphConfig.java:709-726`；`:186-191`；`:916-918`；`:344-348` | 确认输入注入三要素「基金名称 / 购买金额 / 扣款账户」且要求值完全匹配；`confirmationSkill` ReactAgent 判断复述完整性；`PASS` 才进 `authNode`，否则 `NEED_CONFIRM` 重问 |
| 8 | 提交与回执 | `workflow/WealthPurchaseGraphConfig.java:228-235`、`:844-884`、`:876-881`、`:368-369`；`scripts/wealth/FUND_PURCHASE/fund_purchase.py` | 确定性节点 `authNode → submitNode → getOrderStatusNode → formatResult`；回执固定输出基金名称、购买金额、扣款账户、申购费率、申购费、订单编号、订单状态 + T+1 提示；`_summaryContent` 记 `WEALTH_PURCHASE: ... orderId=... status=...` |
| 9 | 网关 | `demo/mobile-bank-jiuwen-java/adapter/chat-gateway/gateway.py:222-267`、`:357` | 已支持 `INTERRUPTED`/`DISAMBIGUATION` 翻译与透传；购买失败不可归因于网关缺帧 |

**与用户样本的对应**

用户给出的 `wealth_agent` 单步 plan 样本，就是上表 #1–#8 的一次真实产物：`stepId=s-0`、`intent=WEALTH_PURCHASE`、步骤边界「只调用与意图匹配的工具，完成即输出，不追问、不做其他步骤」；L1 合并了两段用户输入（「我要购买稳利宝稳健版，金额10000元」+「尾号****1234 储蓄卡」）与中断提问；中断提问含基金名称 `稳利宝稳健版`、代码 `WLB-WJ`、风险 `R2`、金额 `10000.0`、扣款账户尾号 `****1234 储蓄卡`、净值 `1.0`、预计份额 `10000.0`，并要求用户完整复述基金名称、购买金额、扣款账户尾号。字段顺序与单位见 §2.8 的「购买确认」契约。

**OpenJiuwen 侧对应的移植点与缺口**

| 移植点 | 现状 | 需要做什么 |
|---|---|---|
| `BankWorkflowPlans` 注册表 | 只有 `BALANCE / WEALTH / WEALTH_CATALOG / PRODUCT / TRANSFER` | 新增 `PURCHASE` 计划：解析产品/金额/账户 → 确认节点（中断）→ 复述校验 → 提交 → 回执；step 边界按单步 plan 语义（只调匹配工具） |
| 会话槽位 | 无购买槽位 | 增加 `product / fundCode / amount / accountLabel / previewRef / nav / shares / confirmed / validated`，按 `session_id` 持久化，供续轮 resume |
| 确认帧 | controller 无 `INTERRUPTED` 产出 | 在确认节点停住并回 `INTERRUPTED + question`；`gateway.py` 已能翻译，不需要改网关 |
| 复述校验 | 无 | 对「基金名称 + 购买金额 + 扣款账户尾号」做完全匹配；金额数值不一致必须重问，不得提交 |
| 工具绑定 | tool resolver 只绑定 balance / wealthRecommendation / transfer | 绑定 `purchase_wealth`（上游 `BankTools` 已含 `WEALTH_PURCHASE` 常量与 purchase 分支，adapter 只读调用，不改 upstream） |
| 路由续轮 | `route()` 不识别「买入 / 购买 / 申购 / 金额 / 尾号 / 储蓄卡 / 确认 / 复述」 | 增加购买首轮与续轮识别；不能继续落到 `OUT_OF_SCOPE` |
| 回执文本 | 无 | 按 §2.8「购买回执」契约输出；前端 `richParse.ts:461-493` 回执卡、`:507-597` 确认卡已有解析能力，前端不改 |
| P05 身份键 | `INTERRUPTED` 帧还没有购买链路 | 中断帧也必须走 `P05WireIdentity.attach(...)`，保持 `session_id/turn_id/request_id/trace_id/attempt_id/trace_sampled/event_seq` |

**B6 精确改动文件（决策级）**

| 文件 | 具体改动 | 验证 |
|---|---|---|
| `adapter/workflow-bank/.../BankWorkflowPlans.java` | `REGISTRY` 增加 `PURCHASE` 计划；实际节点 `start → classify_purchase → (ask_account \| ask_confirm \| validate_purchase \| unsupported_purchase)`，`validate_purchase → purchase_wealth → format_purchase → end`；`route("classify_purchase", ...)` 按 `ASK_ACCOUNT / CONFIRM / SUBMIT` 分派 | 计划编译通过；`BankWorkflowBranchTest` 覆盖首轮/续轮 |
| `adapter/workflow-bank/.../BankPurchaseSession.java`（新增） | 基于 `NodeSessionApi` 的槽位：`product/fundCode/amount/accountLabel/nav/shares/previewRef/confirmed/validated` | 会话恢复后槽位不丢；重复确认不重复提交 |
| `.../BankWorkflowComponents.java` | 实际动作 `classify_purchase / ask_account_question / purchase_confirm_question / validate_purchase / format_purchase`（确认动作定名 `purchase_confirm_question`，见 §9.7 改名记录）；产品解析复用 `BankProductCatalog.find` | `BankWorkflowsTest`：三要素匹配才提交、金额不一致重问、回执字段齐全 |
| `.../WorkflowBankChatController.java` | `route()` 增加购买首轮/续轮关键词；tool resolver 绑定 `purchase_wealth`；确认节点输出 `INTERRUPTED` 并走 `P05WireIdentity.attach` | 18411 不再落 `OUT_OF_SCOPE`；SSE 终态为 `INTERRUPTED` |
| `adapter/chat-gateway/gateway.py` | **不改**（已支持 `INTERRUPTED`/`DISAMBIGUATION`） | 静态核对 `:222-267`、`:357` |
| 前端 `richParse.ts` | **不改**（确认卡 `:507-597`、回执卡 `:461-493` 已具备） | 文本契约按 §2.8.6–2.8.7 |

**验证步骤**：先跑 workflow-bank 离线测试（`mvn -o -q '-Dmaven.repo.local=D:\GitHub\closures\r37-observation-1102-cache\repository' test`）；真实模型轮（Planner 生成 `s-0`、复述/提交/回执）保持 **NOT_RUN**，等 P05 窗口。

**复现路径（UI）**：理财推荐 → 买入 → 选金额 → 确认 → 选账户 → 点「储蓄卡」→ 直接报错。

**静态根因（按链路拆开，不再写“从未实现”）**：

1. **UI 直连 18411（P05/P10 观测窗）**：`WorkflowBankChatController.route()` 没有购买首轮/续轮分支 → 返回 `null` → `Failure("OUT_OF_SCOPE")` → SSE `ERROR`；工具解析器只注册余额/推荐/转账。→ **18411 链未接入购买**。
2. **Jiuwen 原生链（UI 18310 → gateway → 18200 intent-agent → 18204 wealth-purchase）**：上游验收载体本身支持购买；端口表 `intent-agent-runtime 18200 / wealth-purchase-agent-runtime 18204`（`upstream/.../README.md:17-21`），工具 `purchase_wealth` 带确认中断（`BankTools` 的 purchase 分支 + `BankInterruptRails`）。该链是否跑通属运行态，本线 **NOT_RUN**。
3. **Spring AI 8080**：`WealthPurchaseGraphConfig` 以脚本 `scripts/wealth/FUND_PURCHASE/fund_purchase.py` 完成 `get_prerequisites → resolve_fund → eligibility_batch → list_accounts → assembly_build → perform_auth → submit → get_order_status`（`:415/481/548/622/676/753/792/814`）；客户号来自会话（如“沈砚”）、产品名/代码来自会话槽位、金额来自用户输入、扣款账户来自 `list_accounts` 返回的账户标签。该链可跑通属 Spring AI 既有事实，本线 **NOT_RUN**（未起 8080）。

**代码史核查**：

- `WorkflowBankChatController.java` 于 `1e3d168 feat(integration): combine consumer platform with repaired Workflow source` 引入，引入时 `route()` 就只有余额/理财/产品/转账四类；18411 侧从未接入购买。
- `git log -S 'bank.purchase'`、`-S 'wealth.purchase'`、`-S '储蓄卡'` 在 `demo/mobile-bank-jiuwen-java/adapter` 下**无命中**；`-S 'purchase'` 的命中只在 `adapter/business-result`（结果投影，不是购买计划）。
- **这不改变 Spring AI 侧已支持购买的结论**：证据在上表 #1–#8 的 8080 代码；缺的是 18411 的移植。
- UI 直连 18411 的观测窗由 `ae700d7 P05 SSE 窗口启动/回收脚本与规格入库` 引入（`scripts/observability/run-p05-sse-window.ps1:859-862`）；原生窗仍走 `UI 18310 → gateway → 18200`（`scripts/observability/run-jiuwen-native-window.py:456-464`）。

**移植方案（代码改动排在本轮文本契约与 B4 验证之后）**：

| 方案 | 内容 | 文件数 | 人时 | 风险/代价 |
|---|---|---|---|---|
| **M1（推荐，编排式移植）** | workflow-bank 新增 `PURCHASE` plan（单步语义）+ 会话槽位 + 确认中断 + 复述校验 + `purchase_wealth` 绑定 + 回执文本；`route()` 增加购买续轮 | 12–18 | 24–36 | 多轮状态、幂等、回执、办理身份；属银行扩展，风险最高 |
| **M2（演示链切回原生窗）** | 购买场景让 UI 走 18310→18200/18204，18411 只承担四场景观测 | 2–3 | 2–4 | 两窗口行为分裂；P05/P10 证据窗仍不支持购买 |
| **M3（止血）** | 18411 对购买续轮给明确可读提示（不再落通用 `OUT_OF_SCOPE`） | 1 | 1–2 | 只改善提示，不具备购买能力 |

选型建议：M1 是“把 Spring AI 的编排式购买移植到 OpenJiuwen”，不是从零发明；M2 可临时保演示，M3 可随 B4 验证一并落地。

### 2.6 天气 / 转人工

| 维度 | Spring AI | OpenJiuwen 现状 |
|---|---|---|
| 转人工 | 关键词匹配后返回握手文案（`ChatService.java:53-59`；`HandoffKeyword.java:12-27`） | `route()` 无关键词（`:292-308`）→ `OUT_OF_SCOPE` |
| 天气 | 返回“暂时无法提供天气查询服务…”（`ChatService.java:61-66`） | 同上，`OUT_OF_SCOPE` |

### 2.7 四个默认推荐问（主路径覆盖）

| 入口 | 推荐问原文 | OpenJiuwen `route()` 结果 | 是否可用 |
|---|---|---|---|
| 首页聊天 | 查一下我的账户余额 | BALANCE | 可用（但回复单调） |
| 首页聊天 | 我想转账 | TRANSFER | 可用（但无回执卡） |
| 首页聊天 | 看看有什么理财产品 | WEALTH | 可用（2 条、格式不匹配） |
| 首页聊天 | 我的理财收益怎么样 | 命中“理财” → WEALTH（语义偏差，返回推荐而非收益） | **半可用/语义错** |
| 账户 Tab | 查一下我的账户余额 | BALANCE | 可用 |
| 账户 Tab | 我的持仓情况怎么样 | 无关键词 → `OUT_OF_SCOPE` | **不可用** |
| 账户 Tab | 查一下近3个月的收支明细 | 无关键词 → `OUT_OF_SCOPE` | **不可用** |
| 账户 Tab | 分析一下我的资产配置 | 无关键词 → `OUT_OF_SCOPE` | **不可用** |
| 理财 Tab | 推荐一些稳健的理财产品 | WEALTH | 可用 |
| 理财 Tab | 看看有什么理财产品 | WEALTH | 可用 |
| 理财 Tab | 我最近的理财收益怎么样 | 命中“理财” → WEALTH | 语义偏差 |
| 理财 Tab | 评估一下我的投资风险 | 无关键词 → `OUT_OF_SCOPE` | **不可用** |
| 转账 Tab | 我要转账 / 转给朋友 / 查看转账记录 / 撤销最近一笔转账 | 仅“我要转账”命中；其余 `OUT_OF_SCOPE` | **3/4 不可用** |

> 结论：推荐问本身是**前端硬编码**（`ChatView.tsx:20-25` 等），不需要从 Spring AI“搬”；需要搬的是**后端对这些问题的话术与数据**。

### 2.8 两栈共用文本契约（**本轮核心交付物**）

> 目标：Spring AI 与 OpenJiuwen **各自实现后台**，但输出形态对齐同一份文本契约；前端 UI 与可观测平台看到一样的效果。契约是规范性文本：标签名、字段顺序、单位、空值写法、金额格式逐项写死；两栈实现不得自行改标签或换顺序。

#### 2.8.1 通用规则

| 项 | 规则 |
|---|---|
| 正文格式 | UTF-8；行分隔统一 `\n`；行尾不留空格；空行只用于分节 |
| 标签与冒号 | 账户/确认/回执用全角 `：`；产品列表与规格 bullet 用半角 `: `（与现有 `richParse` 解析和 B5 输出一致） |
| 列表与分节 | bullet 固定 `- `；分节标题固定 `【…】`；并列项用顿号 `、` |
| 字段顺序 | 按本契约列出的顺序，不得重排；前端按标签匹配，但顺序用于人工核对与 P10 文本快照 |
| 金额 | `<数值，保留 2 位小数>元`，如 `328650.00元`；不使用千分位；零写 `0.00元`；负数带 `-` 前缀 |
| 百分比 | `<数值>%`，最多 2 位小数，去尾零，如 `3.5%`、`0.12%`；目录 `yieldText` 已含 `%`，模板不得再补一个 `%`；收益率字段必须带“年化收益”前缀（产品列表行） |
| 净值/份额 | 净值保留 4 位小数（`1.0000`）；份额保留 2 位小数并带 `份`（`10000.00份`） |
| 空值 | 统一 `—`（em dash）；禁止 `null`、`undefined`、空串、`暂无` 混用 |
| 产品名 | 使用共享目录的规范名（canonical name），不使用别名上屏；别名只用于匹配 |
| 禁止项 | 不得在文本里输出 JSON、Map 的 `{}`、字段名英文键；不得把上游原始 `10000.0` 直接上屏（展示层统一格式化）；**不得保留 `【DEMO】…结果：` 临时前缀**（当前 adapter 的调试前缀不属于契约，两栈都必须去掉） |

#### 2.8.2 场景一：账户总览（BALANCE）

```text
您的账户综合信息：

【账户余额】
- 总资产：{总资产}元
- 可用余额：{可用余额}元
- 冻结/持仓金额：{冻结持仓}元

【持仓明细】
- 股票市值：{金额}元（{说明}）
- 理财产品：{金额}元（{说明}）
- 基金：{金额}元（{说明}）
- 保险：{金额}元（{说明}）

【近3个月应收情况】
- {YYYY年MM月}：收入 {收入}元（{说明}），支出 {支出}元，净收入 {净收入}元
- {YYYY年MM月}：收入 {收入}元（{说明}），支出 {支出}元，净收入 {净收入}元
- {YYYY年MM月}：收入 {收入}元（{说明}），支出 {支出}元，净收入 {净收入}元
- 3个月合计：收入 {合计收入}元，支出 {合计支出}元，净收入 {合计净收入}元
- 月均收入：{月均收入}元
- 月均支出：{月均支出}元
- 储蓄率：{储蓄率}%
```

| 顺序 | 标签/段落 | 单位 | 前端依赖 |
|---|---|---|---|
| 1 | `您的账户综合信息：` | — | 账户卡标题 |
| 2 | `【账户余额】` + 总资产/可用余额/冻结持仓 | 元，2 位小数 | `parseAccountSummary` 要求同时出现“总资产”与“可用余额” |
| 3 | `【持仓明细】` + 股票市值/理财产品/基金/保险 | 元，2 位小数 | 持仓分节解析 |
| 4 | `【近3个月应收情况】` + 三行月份 + 合计/月均/储蓄率 | 元/%，月份 `YYYY年MM月` | 现金流分节解析；月份按时间从早到晚 |
| 5 | 括号说明 | 自由文本 | 可含千分位；不进金额字段 |

#### 2.8.3 场景二：产品列表（WEALTH / WEALTH_CATALOG）

```text
- {名称}: 年化收益{yieldText}, {风险标签}, {期限}
```

- 每条产品一行；顺序按共享目录顺序（同一风险档内按目录原序），两栈必须一致。
- 字段顺序固定：名称 → 年化收益（`yieldText` 已含 `%`）→ 风险标签 → 期限；不得插入类型/代码。
- 空结果固定输出：`没有符合所选风险等级的演示产品`。
- 前端依赖 `isProductBullet`：行必须以 `- ` 开头、含 `年化收益`、以 `风险标签, 期限` 结尾。

#### 2.8.4 场景三：产品规格/解读（PRODUCT）

```text
【{产品名} 产品解读】
- 产品代码: {code}
- 产品类型: {type}（{focus}方向）
- 风险等级: {riskLevel}({riskLabel})
- 年化收益率: {yieldText}
- 投资期限: {term}
- 起购金额: {minInvest}
- 申购费率: {fee}
- 底层资产: {assets}
- 适合人群: {suitableInvestor}
温馨提示: 以上信息仅供参考,具体以产品说明书为准。
```

| 顺序 | 字段 | 取值/单位 | 说明 |
|---|---|---|---|
| 1 | 产品代码 | 目录 code | 精确匹配键之一 |
| 2 | 产品类型 | `{type}（{focus}方向）` | 类型与方向都来自目录 |
| 3 | 风险等级 | `R2(中低风险)` | R 级 + 中文标签，括号内为标签 |
| 4 | 年化收益率 | 目录 `yieldText` | 含 `%`；禁止只写裸数字 |
| 5 | 投资期限 | 目录 `term` | 如 `灵活申赎`、`锁定3个月` |
| 6 | 起购金额 | 目录 `minInvest` | 保持目录单位（如 `1万元`） |
| 7 | 申购费率 | 目录 `fee` | 如 `0`、`0.12%` |
| 8 | 底层资产 | 目录 `assets` | 顿号分隔 |
| 9 | 适合人群 | 确定性映射 | 由风险等级 + 期限生成，不调模型 |
| 10 | 温馨提示 | 固定文案 | 不随产品变化 |

- 未命中时不输出任何规格字段，只输出兜底话术（见 2.8.8）。
- 前端依赖 `specTitleFrom`：标题必须同时含“风险等级/年化收益率”，且至少 3 个以规格键结尾的 bullet；本契约 9 个字段均满足。

#### 2.8.5 场景四：转账回执（TRANSFER）

```text
转账成功！已向{收款人}转账{金额}元。用途：{用途}。交易流水号：{流水号}
```

| 顺序 | 片段 | 单位 | 说明 |
|---|---|---|---|
| 1 | `转账成功！已向` | — | 固定首句，与 Spring AI `MockBankingService.java:41-47` 同源 |
| 2 | 收款人 | — | 预置名或用户输入 |
| 3 | 转账金额 | 元，2 位小数 | `amount` 必须 `setScale(2)` 后上屏，不得只写裸数字 |
| 4 | 用途 | — | 空值整段省略（不写 `用途：—。`），与 Spring AI 现有行为一致 |
| 5 | 交易流水号 | — | 上游真实 `transferId`，不得编造；前缀固定“交易流水号：” |

- 该文本是**纯文本回执**，不要求前端 `parseReceipt`（该解析器只认含 `订单编号/订单状态` 的购买回执）；确认/回执不新增 `cards` 字段。
- 当前 OpenJiuwen 输出 `转账成功：收款人 X，金额 Y CNY，演示流水号 Z` 与契约不一致，B0 对齐时按本契约改 `renderPayload`。

#### 2.8.6 场景五：购买确认（PURCHASE，待移植）

```text
请确认以下购买信息：
基金名称：{基金名称}
基金代码：{基金代码}
风险等级：{riskLevel}({riskLabel})
购买金额：{金额}元
扣款账户：尾号{尾号} {账户类型}
当前净值：{净值}
预计份额：{份额}份
回复「确认」，或复述基金名称、购买金额和扣款账户尾号。
```

| 顺序 | 标签 | 单位/格式 | 说明 |
|---|---|---|---|
| 1 | 请确认以下购买信息： | — | 确认卡标题 |
| 2 | 基金名称 | 规范名 | 用户必须完整复述 |
| 3 | 基金代码 | code | 如 `WLB-WJ` |
| 4 | 风险等级 | `R2(中低风险)` | 与规格卡同格式 |
| 5 | 购买金额 | 元，2 位小数 | 用户必须复述；数值不一致要重问 |
| 6 | 扣款账户 | `尾号****1234 储蓄卡` | 尾号 + 账户类型，顺序固定 |
| 7 | 当前净值 | 4 位小数 | 如 `1.0000` |
| 8 | 预计份额 | 2 位小数 + `份` | 如 `10000.00份` |
| 9 | 复述要求 | 固定句 | 必须同时复述基金名称、购买金额、扣款账户尾号 |

- 服务端状态：确认节点必须产出 `INTERRUPTED` 终态与 `question`；用户复述三要素完全匹配才允许进入提交，否则继续 `INTERRUPTED` 重问。
- 前端依赖 `richParse.ts:507-597` 确认卡解析；不新增结构化 `cards`。

#### 2.8.7 场景六：购买回执（PURCHASE，待移植）

```text
您的基金购买申请已受理。

基金名称：{基金名称}
购买金额：{金额}元
扣款账户：尾号{尾号} {账户类型}
申购费率：{费率}
申购费：{申购费}元
订单编号：{订单号}
订单状态：{订单状态}

份额将在 T+1 确认，您可以在持仓中查看该基金。
```

| 顺序 | 标签 | 单位/格式 | 说明 |
|---|---|---|---|
| 1 | 状态首行 | 固定文案 | `已受理` / `正在处理中` / `未成功` 三选一 |
| 2 | 基金名称 | 规范名 | 与确认帧一致 |
| 3 | 购买金额 | 元，2 位小数 | 与确认帧一致 |
| 4 | 扣款账户 | 尾号 + 类型 | 与确认帧一致 |
| 5 | 申购费率 | `%` 或目录原值 | 不写裸小数 |
| 6 | 申购费 | 元，2 位小数 | 缺失写 `—` |
| 7 | 订单编号 | 上游真实值 | 不得编造 |
| 8 | 订单状态 | 上游枚举 | 如 `ACCEPTED` |
| 9 | T+1 提示 | 固定文案 | 失败/处理中按状态替换 |

#### 2.8.8 场景七：产品兜底（负向用例）

```text
未找到匹配的演示产品。请提供目录中真实存在的产品名，例如「稳利宝稳健版」。
```

- 不输出规格字段、不输出产品卡；`活钱A ETF` 即走此契约（负向用例，预期行为）。
- 真实存在的产品名必须命中并输出 2.8.4 规格，不能落到此兜底（B4 验收判据）。

#### 2.8.9 两栈实现状态映射

| 场景 | 契约 | Spring AI 现状 | OpenJiuwen 现状 | 本轮动作 |
|---|---|---|---|---|
| 账户总览 | 2.8.2 | 已有（`MockBankingService.java:330-392`） | B2 已落地（`format_balance`） | 按契约核对标签/顺序/空值 |
| 产品列表 | 2.8.3 | 已有（`MockBankingService.java:116-227`） | B3/B2 已落地（目录 + `renderPayload`） | 核对 `年化收益` 前缀与顺序 |
| 产品规格 | 2.8.4 | 已有（`MockBankingService.java:244-271`） | B4/B5 已落地（9 字段） | 核对标签/单位/兜底 |
| 转账回执 | 2.8.5 | 已有（`MockBankingService.java:41-47`） | 部分（单行文本） | 补用途/流水号顺序与单位 |
| 购买确认 | 2.8.6 | 已有（`WealthPurchaseGraphConfig.java:920-936`） | **未接入** | B6 移植时按契约实现 |
| 购买回执 | 2.8.7 | 已有（`WealthPurchaseGraphConfig.java:844-884`） | **未接入** | B6/B7 移植时按契约实现 |
| 产品兜底 | 2.8.8 | 已有兜底语义 | B4 已落地 `PRODUCT_NOT_FOUND` | 核对固定文案 |

#### 2.8.10 两栈差异与改动归属（B0 执行清单）

| 场景 | Spring AI 当前 | OpenJiuwen 当前 | B0 改动归属 |
|---|---|---|---|
| 通用前缀 | 无 | `render()` 在 pipeline 模式加 `【DEMO】余额查询结果：` / `【DEMO】理财推荐结果：` / `【DEMO】产品解读结果：` | **只改 OpenJiuwen**：删除 `【DEMO】…结果：` 前缀，正文直接以契约首行开始 |
| 账户总览 | `MockBankingService.java:358-383` 已符合 2.8.2 | `format_balance` 正文符合 2.8.2，但被 `【DEMO】` 前缀包住 | 只去掉前缀；字段/顺序/金额不变 |
| 产品列表 | `MockBankingService.java:116-227` 已符合 2.8.3 | `renderPayload` 已符合 2.8.3 | 核对 `yieldText` 自带 `%`，模板不重复补 `%` |
| 产品规格 | `MockBankingService.java:244-271` 已符合 2.8.4 | B5 `format_product` 已符合 2.8.4 | 只去掉前缀；9 字段/顺序不变 |
| 产品兜底 | `:259-267` 当前返回**通用规格模板**（含虚构的 R2/3.0%~4.5%），不是 2.8.8 的纯兜底 | B4 已返回 `PRODUCT_NOT_FOUND` 纯兜底 | **Spring AI 需改降级路径**：未命中不得输出虚构规格，改为 2.8.8 固定文案；两栈一致 |
| 转账回执 | `:41-47` 已符合 2.8.5（去用途时省略整段） | `renderPayload:473-476` 输出 `…金额 Y CNY，演示流水号 Z` | **只改 OpenJiuwen**：改 2.8.5 格式并 `setScale(2)` |
| 购买确认 | `WealthPurchaseGraphConfig.java:920-936` 已有，按 2.8.6 核对标点/单位 | 无 | **只加 OpenJiuwen**（B6）；Spring AI 仅核对 |
| 购买回执 | `WealthPurchaseGraphConfig.java:844-884` 已有，按 2.8.7 核对 | 无 | **只加 OpenJiuwen**（B6/B7）；Spring AI 仅核对 |
| 百分比/空值 | 各模板独立实现 | 各模板独立实现 | 两栈统一：`yieldText` 含 `%`；空值 `—`；金额 2 位小数 |

**结论**：B0 不是“只写文档”，而是**一份契约 + 两侧 formatter 校准清单**；其中 Spring AI 需要改 1 处（产品兜底降级路径），OpenJiuwen 需要改 3 处（去 `【DEMO】` 前缀、转账回执、购买链路新增）。其余已对齐项只核对、不改代码。

---

## 3. 协议边界与冲突处理（P05 / SSE / P10）

### 3.1 `cards` 字段双语义（最大冲突）

- 前端 `BankEvent.cards` 类型是 `RichCard[]`（`types/chat.ts:51`），`MessageBubble` 一旦拿到 `serverCards` 就**跳过文本解析并优先展示**（`MessageBubble.tsx:81-89`、`richParse.ts:626-628`）。
- 但 OpenJiuwen `workflow-bank` 在 `CHUNK` 帧里挂的 `cards` 是 **P10 卡片对象**（`card_id/operation_id/cardType/title/amount/...`，`WorkflowToolCards.java:21-36`、`WorkflowBankChatController.java:189-191`），与 `RichCard` 不同构。
- 移植时如果把 Spring AI 的卡片直接塞进 `cards`，会同时踩两个坑：前端渲染不出、P10 的 `card.count`/DOM 对照失真。

**处理方案（已拍板：方案 A）**

- **方案 A：文本路线（采用）** —— 只移植文本格式与数据，`cards` 字段保持原样；由前端 `richParse` 生成卡片。零协议改动、演示最快；代价是 P10 需书面声明“前端解析卡不计入 API 卡片分母”，已获用户批准。
- **方案 B：结构化路线（不采用）** —— 在 adapter 增加 `RichCard` 适配层，并为演示卡生成 `card_id/operation_id`；因改动面大且与 P05 帧契约耦合，本轮不做。

### 3.2 P05 身份键与 SSE 帧

- P05/P10 要求每一帧携带 `session_id/turn_id/request_id/trace_id/attempt_id/trace_sampled/event_seq`（`docs/specs/observability/Jiuwen-Java高码-P10双栈同数据源与对照表定稿-1107.md:104-112`）。Spring AI 帧只有 `type/intent/content`（`SseOutputAdapter.java:57-59`），**不含这些身份键**。
- 结论：**只能搬内容形态，不能搬帧结构**。OpenJiuwen 侧必须继续走 `P05WireIdentity.attach(...)`（`WorkflowBankChatController.java:170-198`、`emitFailure` `:455-459`），不得用 Spring AI 的 SSE 序列化。
- 多轮确认（购买/转账确认）若从 Spring AI 搬 `INTERRUPTED`/`DISAMBIGUATION`，必须映射到 OpenJiuwen 事件类型并补齐身份键；否则会破坏 P05 最小键契约。

### 3.3 产品字段与 P10 冻结 schema

- Spring AI 产品解读带 9 个字段；P10 夹具 `Product` 只有 `id/name/currency/minAmount/annualRatePct/risk`（`src/main/java/com/mobileagent/app/fixture/P10FixtureDataset.java:122-123`；OpenJiuwen 同名类 `:127-128`），API 也只回 `product/risk/annualRate`。
- P10 明确“漏字段/多字段/缺键当 null”判红（同文档 `:158`），新增字段不能默默加；`D10 声明但两侧均缺字段` 只在两侧都缺时可用，只有 OpenJiuwen 缺仍判 RED（`:156`）。

#### 3.3.1 “P10 冻结的 61 字段”是什么（背景解释）

- **出处**：`docs/specs/observability/Jiuwen-Java高码-P10双栈同数据源与对照表定稿-1107.md`（下称 P10 定稿）；机器可读唯一字段清单是 `test/observability/fixtures/p10_dual_stack_contract.json`（`schema=p10-dual-stack-contract-v1`），comparator 与开栈脚本只引用它。
- **是什么**：P10 把同一输入下 Spring AI 与 OpenJiuwen 两条栈的输出，拆成一张**逐字段对照清单**，共 61 项；每项有固定键名、取值口径与采集层（身份键、意图/状态、卡片/列表计数、业务结果、错误码等）。它不是某一张卡片的 61 个字段，而是跨场景、跨轮的整案字段分母；口径变更必须同批改合同 JSON 与 1107 定稿文档。
- **61 项怎么来的（按合同 JSON 的 `participation` 计数）**：API 28（`statusAndType` 3 + `fixtureIdentifiers` 3 + `runtimeIdentity` 8 + `amountCurrency` 5 + `rate` 2 + `nullHandling` 1 + `text` 2 + `timestamp` 3 + `arrayOrder` 1）+ DOM 6（`domCard`）+ identity 12（`turnIdentity` 6 + `eventOrder` 1 + `operationIdentity` 5）+ logs 10（`logDeterministic` 4 + `logIdentity` 6）+ metrics 5（`businessCounts`）= **61**；`runtimeMetrics` 13 项只记录不比较，不计入 61。
- **分组示例**（API 段）：状态与类型（`cardType/businessStatus/turnStatus`）、风险与产品（`risk.level/products[].id/products[].risk`）、身份键（`sessionId/turnId/requestId/traceId/attemptId/operationId/leafTaskId/cardId`）、金额（`account.balance/account.availableBalance/products[].minAmount/account.currency/products[].currency`）、收益率（`products[].annualRatePct/products[].annualRateUnit`）等；DOM、身份、日志、指标各自还有分组。
- **“冻结”是什么意思**：两侧按同一版清单产出，对照脚本逐项比对；字段清单、键名、口径在本案内不再单独变更。谁先加字段，谁就把另一侧变成“缺字段”。
- **判红规则**：漏字段、多字段、缺键当 null 均 RED；`D10 声明两侧均缺` 才允许，只有 OpenJiuwen 缺仍 RED（P10 定稿 `:156`、`:158`）。
- **与产品六项字段的关系**：P10 夹具只声明 `id/name/currency/minAmount/annualRatePct/risk`。把 `term/fee/assets/minInvest/yieldText/riskLabel` 加成结构化字段，等于**只有 OpenJiuwen 一侧多出字段** → 直接 RED。要合法只能两侧同时改字段清单、对照脚本与基线，并重新冻结；这就是本轮“只走文本”的原因。
- **本轮选择**：六项字段只进 §2.8 的展示文本；API/结构化输出不动；P10 继续只比 `product.count` 与生命周期。结构化扩展记为“后续可选”，需单独立项。

#### 3.3.2 图例：纯文本承载 vs 可选结构化扩展字段

**方案 A（采用）：纯文本承载，API 不变**

```json
{
  "type": "COMPLETE",
  "intent": "WEALTH_INTERPRET",
  "content": "【稳利宝稳健版 产品解读】\n- 产品代码: WLB-WJ\n- 产品类型: 债券（稳健方向）\n- 风险等级: R2(中低风险)\n- 年化收益率: 3.5%\n- 投资期限: 灵活申赎\n- 起购金额: 1万元\n- 申购费率: 0\n- 底层资产: 国债、政策性金融债、银行存款\n- 适合人群: 追求稳健收益、能承受极小波动的投资者"
}
```

- 前端：`richParse` 从 `content` 解析成规格卡；两栈文本一致 → 卡片一致。
- 可观测：trace 里看到的是同一段 `content`；P10 61 项不变。
- 代价：规格字段不能被逐项机器比对，只能按文本/标签断言。

**方案 B（后续可选，本轮不做）：增加结构化扩展字段**

```json
{
  "type": "COMPLETE",
  "intent": "WEALTH_INTERPRET",
  "content": "【稳利宝稳健版 产品解读】……",
  "productSpec": {
    "term": "灵活申赎",
    "minInvest": "1万元",
    "fee": "0",
    "assets": "国债、政策性金融债、银行存款",
    "riskLabel": "中低风险",
    "yieldText": "3.5%"
  }
}
```

- 要让 P10 不红：Spring AI 侧必须同步增加同名字段；P10 字段分母从 61 变为 61+N，对照脚本与基线要重新冻结。
- 前端：若直接读 `productSpec`，两栈都要改；若仍走 `richParse`，则该字段只是“可观测附加物”，前端不获益。
- 代价：改双侧契约 + 改对照基线 + 重跑 P10；本轮不做。

| 观察点 | A 纯文本（采用） | B 结构化扩展（后续可选） |
|---|---|---|
| 前端卡片 | 一套 `richParse`，两栈共用 | 前端可选读新字段，需改前端或保持双路径 |
| 可观测平台 | 文本一致即可比对 | 需新增字段采集与映射 |
| P10 61 项 | 不变，零判红风险 | 变 61+N，需两侧同步并重冻结 |
| 回归范围 | 文案回归 | 契约 + 基线 + 前端回归 |
| 本轮结论 | **采用** | **记录为后续可选，不实施** |

**处理方案（已拍板：方案 2）**

- **方案 1：声明为可选扩展字段（不采用）** —— 需要动 P10 冻结的 61 字段契约，本轮不塞。
- **方案 2：文本承载（采用）** —— 富字段只出现在展示文本，不进 API 结构化字段；P10 只比较 `product.count` 与生命周期。字段级演进以后单独走一次契约变更。

### 3.4 数据同源（Spring AI 目录 ↔ OpenJiuwen fixture）

- `upstream/` 是**只读上游快照**（`demo/mobile-bank-jiuwen-java/README.md` §1 目录表），不能直接改 `BankTools` 里的两产品常量。
- **已拍板沿用方案 A**：同一夹具数据集分别装载进两栈各自的库，夹具兼作预期；已有装载脚本与哈希钉住，本轮不改同源方式。
- 本轮落地约束：adapter 只读取自己装配的数据层，禁止回写 upstream；新增目录/账户夹具放在 adapter 内或沿用既有夹具装载入口。

---

## 4. 工作量估算（按块，人时区间）

> 人时含读代码、改、定向回归；不含等待观测窗口、不含起栈等待。文件数为预计改动/新增文件数。

| 块 | 内容 | 状态（2026-11-07 修订） | 主要落点 | 文件数 | 人时 | 风险 |
|---|---|---|---|---|---|---|
| **B0** | **两栈共用文本契约**（§2.8：标签/顺序/单位/空值/金额格式 + §2.8.10 校准清单） | 契约文本已出；两栈 formatter 校准待做 | 1 文档 + Spring AI 1 文件（产品兜底）+ OpenJiuwen 2–3 文件（去 `【DEMO】`、转账回执） | 3–5 | 6–10 | 契约与前端解析冲突时以前端 `richParse` 为准，不能改前端 |
| **B1** | 四默认问主路径 + 天气/转人工确定性话术 | **已完成** | `WorkflowBankChatController.java`（route/render/event） | 4–6 | 4–8 | 改 `route()` 会改变 `intent`，影响 P05/P10；不能把 `OUT_OF_SCOPE` 误改成 `completed` |
| **B2** | 账户总览/收支富文本 + 账户卡 | **已完成**（契约第一版实现） | `format_balance` + `renderPayload` | 4–6 | 6–10 | 文本必须匹配 `【账户余额】`/`- 总资产：…元` |
| **B3** | 产品目录同源数据（约 48 条全字段） | **已完成** | `BankProductCatalog`（adapter 侧） | 5–8 | 8–14 | upstream 只读；同源方式沿用方案 A |
| **B4** | **产品解读修复验证**（代码已修，补证据） | **代码完成；在线命中证据 NOT_RUN** | `select_product` 目录归一 + 兜底；`format_product` 全字段 | 4–6（已计入） | 验证 4–6 | 判据「真实存在的产品名 → 命中并返回规格」，负向用例分开 |
| **B5** | 产品解读富文本/规格卡 | **已完成**（契约第一版实现） | 文本模板 + `specTitleFrom` 兼容 | 3–5 | 4–6 | 不得用富文本盖住 B4 缺陷 |
| **B6** | **编排式购买移植**（Spring AI 单步 plan → OpenJiuwen `PURCHASE`） | **未开始**（§2.5） | `BankWorkflowPlans` + 会话槽位 + 确认中断 + 复述校验 + `purchase_wealth` 绑定 | 12–18 | 24–36 | 多轮状态、幂等、办理身份；最高风险块 |
| **B7** | **回执形态对齐**（确认帧 + 购买回执文本） | **未开始**，依赖 B6 | §2.8.6/2.8.7 文本；前端确认/回执卡验证 | 3–5 | 6–10 | 没有 B6 就没有真实回执，禁止先造文案 |
| **B8** | 内存 RAG 同源 | **暂缓** | OpenJiuwen 侧新增检索承载点 | 4–6 | 10–16 | 无现成 RAG；凭据缺失会阻塞 |
| **B9** | 联调 + P10 双栈对照/证据 | **下一轮，NOT_RUN** | 18411 UI 直连、P10 partitions、DOM 卡片计数 | — | 10–16 | 必须等可观测窗口与真实模型轮 |
| **已完成小计（B1–B5）** | | | | **20–31** | **≈32–54**（4–7 人日） | 见 §6 |
| **本轮剩余（B0 + B4 验证 + B6 + B7）** | | | | **≈18–28** | **≈40–62**（5–8 人日） | 不含 B8/B9 |

---

## 5. 实施顺序与依赖

```
B0 文本契约（两栈共用，§2.8）
  → B4 产品解读修复验证（代码已修；补“真实产品名 → 命中并返回规格”的在线证据）
  → B6 编排式购买移植（PURCHASE plan + 会话槽位 + INTERRUPTED + 复述校验 + 提交）
  → B7 回执形态对齐（确认帧/回执文本按 §2.8.6–2.8.7）
  → B9 联调/P10（下一轮；真实模型轮 NOT_RUN）
```

- **已完成的历史批次**：B1 → B2 → B3 → B4（代码）→ B5。B2/B5 的文本就是 B0 契约的第一版实现；B1/B2 的演示效果已可跑。
- **本轮第一步（B0）**：先冻结 §2.8；两栈按契约校准标签、顺序、单位、空值、金额格式。**不得先改代码再倒推契约**，否则两栈各写一套。B0 的代码面只做 §2.8.10 的三处：OpenJiuwen 去 `【DEMO】` 前缀、OpenJiuwen 转账回执、Spring AI 产品兜底降级；其余只核对。
- **本轮第二步（B4 验证）**：代码已修，验收判据是“真实存在的产品名 → 命中并返回规格”；`活钱A ETF` 属负向用例，走兜底是预期。在线命中证据属运行态，**NOT_RUN**。
- **本轮第三步（B6）**：把 Spring AI 的编排式购买移植到 OpenJiuwen，不是从零发明；移植点与证据见 §2.5。**不能把购买失败归因于网关缺确认帧**。
- **本轮第四步（B7）**：B6 有真实确认/提交链路后，再按 §2.8.6–2.8.7 对齐确认帧与回执文本；没有 B6 不先造回执。
- **暂缓**：B8（内存 RAG 同源）。
- **下一轮**：B9。18411 与 P05 共用，不能自行起栈；真实模型轮继续记 NOT_RUN。

---

## 6. 风险清单

| # | 风险 | 影响 | 处置 |
|---|---|---|---|
| R1 | upstream 只读约定 | 不能直接改 `BankTools` 的 2 条产品 | 数据层放 adapter 或共享 fixture；改 upstream 需用户明确授权 |
| R2 | `cards` 双语义（§3.1） | 前端不渲染 / P10 卡片计数失真 | 已定方案 A：仅文本，`cards` 不动；P10 分母声明已获批准 |
| R3 | P05 身份键（§3.2） | 搬 Spring AI 帧会缺键，整案判 UNDECIDED | 只搬内容，不搬帧；`P05WireIdentity.attach` 保持不动 |
| R4 | P10 多字段判红（§3.3） | 产品字段扩充被判 DIFF | 已定方案 2：字段只进文本，不进契约 |
| R5 | 两栈数据同源方式 | 双份数据漂移，P10 `product.count` 不等 | 沿用既有夹具装载 + 哈希钉住，不改 |
| R6 | `活钱A ETF` 负向用例 | 返回兜底提示是**预期**，不是缺陷 | B4 缺陷判据只看“真实存在的产品名能否命中”；负向用例单独回归 |
| R7 | OpenJiuwen 无 RAG 承载点 | B8 可能变成新增能力而非“搬数据” | B8 暂缓；本轮可用目录工具 + 确定性模板保证演示 |
| R8 | 模型凭据/网络 | 真模轮不可用（`OJ_MODEL_KEY` 缺失） | 确定性 fixture/模板路径先跑；凭据问题单列阻塞 |
| R9 | 可观测窗口与端口 | 无法联调/P10 对照 | B9 等窗口；本轮不起栈、不占端口 |
| R10 | 大屏指标不在本仓库 | 无法核验“总览大屏指标覆盖” | 需在实际观测/大屏仓库另行核验，本文不签收该层 |
| R11 | 两栈文本契约漂移（B0） | 同一输入两栈卡片不一致，P10 文本快照 DIFF | §2.8 冻结标签/顺序/单位/空值/金额格式；两栈 formatter 按契约校准；前端 `richParse` 不改 |

---

## 7. 本轮执行与未执行项

**已执行**

- workflow-bank 全模块离线测试：`mvn -o -q '-Dmaven.repo.local=D:\GitHub\closures\r37-observation-1102-cache\repository' test`，**74/74 PASS**（17 个测试类；含 `BankWorkflowsTest 8`、`BankWorkflowBranchTest 6`、`WorkflowPublicationPipelineTest 6`、`WorkflowBankRuntimeInfoTest 8`、`WorkflowAgentHostTest 7`）。
- B1–B5 代码已落地（见 §9）；同时更新因数据/文本口径变化而失效的旧断言（`12800.5` → 账户总览值、逐行 `R2` → 风险标签）。

**未执行（NOT_RUN / 保持未验证）**

- 未启动 Spring AI 8080、未启动 OpenJiuwen 18411/18200/18300，未占用任何端口；
- 未运行 UI、未做 E2E、未抓截图对照；前端 `richParse` 只做静态格式核对；
- 未打开可观测窗口，未产生 P05/P10 新证据；
- **真实模型轮 NOT_RUN**：未跑 WEALTH_PURCHASE 的真实 Planner plan、未跑购买多轮复述/提交/回执；
- 未验证运行态返回；B4 在线命中证据、B6 三条链运行态结论均 NOT_RUN；
- 本轮 B0 只出契约文本，未改两栈 formatter；B6/B7 未开始代码；
- 未提交 commit。

---

## 8. 拍板记录（2026-11-07）

已定，不再作为待决项：

1. **卡片路线＝A**：富文本 + 前端 `richParse.ts` 解析，不做 `cards` 结构化下发。
2. **产品字段＝方案 2**：规格只走文本，不进 P10 冻结的 61 字段契约。
3. **数据同源＝方案 A**：同一夹具分别装载进两栈各自的库，夹具兼作预期；装载脚本与哈希钉住沿用。
4. **`活钱A ETF`＝负向用例**：预期无数据、返回兜底提示；与 B4 缺陷判据分开。
5. **购买纠正（2026-11-07 第二轮）**：Spring AI 通过 orchestration 已支持理财购买；18411 侧是未接入/待移植，不是“从未实现”。移植点与证据见 §2.5；`gateway.py` 已支持 `INTERRUPTED`/`DISAMBIGUATION`，不得归因“网关缺确认帧”。
6. **核心交付物＝两栈共用文本契约**：Spring AI 与 OpenJiuwen 各自实现后台，输出形态对齐 §2.8；标签名、字段顺序、单位、空值写法、金额格式逐项写死。
7. **产品六项字段只走文本**：收益率/期限/风险等级/起购/费率/资产只进展示文本；结构化扩展记为“后续可选”，不进本轮实施，避免 P10 一侧多字段判红。
8. **修订顺序**：文本契约（两栈共用）→ 产品解读修复验证 → 编排式购买移植 → 回执形态对齐；真实模型轮继续 NOT_RUN。

协作分工：B4 根因由 P05 那条线复现（运行态结论），本线出代码修复；判据为“真实存在的产品名 → 命中并返回规格”。B6 由本线移植，运行态证据等 P05 窗口。

---

## 9. B1–B5 实施记录（2026-11-07）

### 9.1 改动文件

| 文件 | 改动 |
|---|---|
| `adapter/workflow-bank/.../BankProductCatalog.java`（新增） | 48 条产品目录（代码/名称/类型/方向/R 级/风险标签/收益/期限/费率/起购/资产）+ 代码·别名·包含三级归一 |
| `.../BankWorkflowComponents.java` | `filter_risk` 改用目录；`select_product` 改目录归一并分类 `FOUND/NOT_FOUND`；`format_product` 输出全字段规格文本；新增 `format_balance` 账户总览文本；`unsupported_product` 改可读兜底 |
| `.../BankWorkflowPlans.java` | BALANCE 用 `format_balance` 产出总览；PRODUCT 去掉 `explain_catalog` 子工作流，`select_product` 作为唯一 ROUTER，`NOT_FOUND → unsupported_product` |
| `.../WorkflowBankChatController.java` | `route()` 补 收益/持仓/收支/资产配置/账户/总览/投资风险，并固定“解读优先于收益”；天气/转人工/转账记录·撤销返回确定性话术；产品名清洗；`renderPayload` 输出账户卡/产品卡/规格卡文本 |
| 测试 5 个 | `BankWorkflowsTest`（+3）、`BankWorkflowBranchTest`（+2 且改 2 处断言）、`WorkflowAgentHostTest`/`WorkflowBankRuntimeInfoTest`/`WorkflowExecutionEvidenceTest`（旧值断言更新） |

### 9.2 行为对照

- **B1**：账户 Tab 的「持仓/收支/资产配置」、理财 Tab 的「投资风险」不再 `OUT_OF_SCOPE`；「转人工」「天气」「转账记录/撤销」走确定性话术，不再报错。
- **B2**：BALANCE 输出 `- 总资产：328650.00元` / `- 可用余额：78650.00元` / `【持仓明细】` / `【近3个月应收情况】`，满足前端账户卡解析前提。
- **B3**：产品目录 48 条进入 adapter，upstream 未改。
- **B4**（验收核心）：`select_product` 由“推荐列表精确相等”改为“目录归一”。真实名「稳利宝稳健版」命中 `WLB-WJ`，返回 `R2/3.5%/灵活申赎/1万/0/国债、政策性金融债、银行存款`；负向用例「活钱A ETF」返回 `PRODUCT_NOT_FOUND` 可读兜底，不再抛异常。
- **B5**：规格文本含 9 个字段（产品代码/类型/风险等级/年化收益率/投资期限/起购金额/申购费率/底层资产/适合人群），标题同时含“风险等级/年化收益率”，满足 `specTitleFrom` 判卡条件。

### 9.3 验收证据（离线确定性）

- `BankWorkflowsTest.productExplainMatchesARealCatalogNameAndCarriesItsSpec`：真实产品名 → 命中 + 规格字段。
- `BankWorkflowsTest.productExplainUnknownNameFallsBackInsteadOfFailing`：负向用例 → `PRODUCT_NOT_FOUND`。
- `BankWorkflowsTest.renderedTextMatchesTheFrontendAccountAndProductParsers`：渲染文本逐项匹配账户卡/规格卡解析前提。
- `BankWorkflowBranchTest.productExplainUsesTheCatalogInsteadOfTheTwoToolSamples` / `unknownProductNameRoutesToTheReadableFallback`：计划级分支与节点证据。
- 全模块 74/74 PASS。

### 9.4 已知偏差（下一轮处理）

1. **账户数字口径**：展示文本使用 adapter 演示夹具（328650/78650/250000），上游工具真实值（12800.5）仍保留在节点证据但不再上屏；P10 对照若按显示值采样，需声明“展示夹具”口径。
2. **推荐数据与工具解耦**：WEALTH 仍真实执行上游子工作流（工具节点在证据里），但展示行来自目录 R2 档；P10 的 `product.count` 需确认按展示分母还是工具分母。
3. **PRODUCT 场景无工具节点**：B4 选择目录直查，`explain_catalog` 已移除；若 P05 要求产品场景必须有工具证据，需要与 P05 线对齐（可用“目录查询”作为 adapter 侧能力节点补证）。
4. **未做运行态/UI 验证**（NOT_RUN），里程碑“B4 修复完成并有命中证据”目前是**确定性测试证据**，不是 18411 在线命中证据。

### 9.5 与两栈共用文本契约（§2.8）的关系

- B2 的 `format_balance` 与 B5 的 `format_product` 是 §2.8.2 / §2.8.4 契约的**第一版实现**；B0 本轮负责把标签、顺序、单位、空值、金额格式写成规范，并标出两栈差异。
- 已对齐（正文层）：账户总览的节标题/字段顺序/金额两位小数；产品规格的 9 字段顺序；产品列表的 `年化收益{ yieldText }, 风险标签, 期限` 形态；B4 的纯兜底文案。
- 未对齐（§2.8.10）：OpenJiuwen pipeline 模式仍加 `【DEMO】…结果：` 前缀；OpenJiuwen 转账回执仍是 `…金额 Y CNY，演示流水号 Z`；Spring AI 未知产品降级仍输出通用规格模板（虚构 R2/3.0%~4.5%），不是纯兜底。
- 待补：购买确认/回执整段（§2.8.6–2.8.7，依赖 B6）；两栈百分比/空值的统一。
- 未做：本轮只冻结契约，未改 Spring AI/OpenJiuwen formatter；未改前端。

### 9.6 购买移植状态（§2.5）

- Spring AI 侧：编排式购买已有代码证据（意图→plan→L1→工具→INTERRUPTED→复述→提交回执），本线只做静态核实，未起 8080。
- OpenJiuwen 18411：未接入 `PURCHASE` plan、会话槽位、确认中断、`purchase_wealth` 绑定与回执文本；B6 待做。
- 网关：`gateway.py` 已支持 `INTERRUPTED`/`DISAMBIGUATION`；购买失败的具体断点在 18411 controller/plan/tool，不在网关。
- 真实模型轮：NOT_RUN。

### 9.7 1108 收口记录（R3 过滤与确认动作改名）

- **低风险档不再豁免 R3**：`BankWorkflowComponents.filter_risk` 删除 `DEFAULT_PRODUCT_CODES`（WLB/HTF）白名单。`汇添富`（`BankProductCatalog.java:75`，`HTF`，`R3`，中风险，3.8%~5.8%）不再出现在默认 R2 档；稳利宝（`BankProductCatalog.java:74`，`WLB`，`R2`，中低风险）保留。
- **场景归属**：`filter_risk` 只被 WEALTH（理财推荐）计划调用（`BankWorkflowPlans.java:70`）；产品解读走 PRODUCT 计划的 `select_product`（`BankWorkflowPlans.java:86`），按名称命中目录、不做风险过滤。两个语义不同的场景**未共用同一过滤器**，不需要拆分。
- **改前/改后默认 R2 档**（探针实跑）：改前 11 款（10 款 R2 + `汇添富` R3），改后 10 款，全部 R2——稳利宝、稳利宝稳健版、科技稳健混合理财、新能源稳健理财、科技稳健混合基金、新能源稳健债基、黄金积存计划、汇添富稳健债券、汇添富蓝筹稳健混合、已停售债券基金A。
- **解读侧未受影响**：`select_product("汇添富")` 仍返回 `classification=FOUND / risk=R3 / riskLabel=中风险 / annualRate=3.8%~5.8%`；持仓文本仍为「理财产品：120000.00元（稳利宝5万、汇添富7万）」。
- **确认动作改名**：`purchase_confirm_prompt` → `purchase_confirm_question`（`BankWorkflowComponents` 动作集与 switch、`BankWorkflowPlans` 的 `ask_confirm` 节点）。理由：与 `ask_account_question` 对称（两者都产出 `question` 帧），且不含 canary 禁用词 `prompt`；旧名全仓残留 0 处。
- **合入主线约束**：`integration-1101` 目前未接收购买 plan；合入时 `ask_confirm` 节点 action 必须保持 `purchase_confirm_question`，不得回退为含 `prompt` 的命名，否则 `BankWorkflowsTest.registryPlansAreImmutableAndExportedDefinitionsStayCanaryClean` 会重新失败。
- **验证**：`mvn -B -o -f adapter/workflow-bank/pom.xml test "-Dmaven.repo.local=D:/GitHub/closures/bank-result-consumer-1019/repository"` → `Tests run: 74, Failures: 0, Errors: 0, Skipped: 0`（`BUILD SUCCESS`）。

## 9.8 P10 接缝（真实执行路径）与购买链收编（2026-11-08）

本节对应外包 70 遗留问题 P0-1 / P0-2 / P1-3 / P1-4。仍未 commit / push / merge；两条购买链 KNOWN_GAP 记 `codeStatus=IMPLEMENTED_NOT_VERIFIED`，运行态 `NOT_RUN`。

### 9.8.1 P0-1：夹具开关接在 adapter 真实执行路径

- **为什么原来没接上**：接缝写在 upstream `bank-demo-common` 的 `BankTools`，但 workflow-bank 的 agent 模式执行的是 `BankWorkflowPlans` 编译出的 Core 图，余额/推荐值来自 `BankWorkflowComponents`（`328650.00 / 78650.00` + 本地目录），上游接缝不参与。闭包仓里装的 `bank-acceptance-demo-common 0.1.2` 也早于接缝，jar 内没有 `P10FixtureDataset`，adapter 无法引用。
- **接缝位置（写清楚，不留孤零零的 if）**：
  - 读取器：`adapter/workflow-bank/src/main/java/com/bankdemo/jiuwen/workflow/P10FixtureSeam.java`（只读 `dataset.json`，不写回、不跨请求缓存）。
  - 账户金额使用点：`BankWorkflowComponents#format_balance` → `accountOverview(P10FixtureSeam)`，只替换「总资产」「可用余额」两个对照值，夹具未给出的持仓明细/近 3 个月保持原值（与 Spring 侧 `MockBankingService.accountBalanceQuery()` 的夹具分支同口径）。
  - 推荐列表使用点：`BankWorkflowComponents#filter_risk`。开关关闭走 `BankProductCatalog.byRisk(risk)`（R3 不进低风险档，见 §9.7）；开关打开按夹具产品清单输出，**不再叠加风险过滤**——夹具本身就是对照预期，Spring 侧 `wealthFilter` 的夹具分支同样忽略档位。产品解读走 `select_product`，不经过这里。
  - 开关契约：`p10.fixture.enabled` / 环境变量 `P10_FIXTURE_ENABLED`（默认关闭）；数据集 `p10.fixture.dataset-path` / `P10_FIXTURE_DATASET`（兼容 `P10_FIXTURE_DATASET_PATH`）；根目录 `p10.fixture.root` / `P10_FIXTURE_ROOT`，必须落在 `tmp/test` 内，越界抛 `P10_SEAM_OUTSIDE_TMP_TEST`，缺配置/坏文件抛异常而不静默回退。
- **关闭态逐字不变**：`总资产：328650.00元` / `可用余额：78650.00元`；默认 R2 档仍是 10 款目录产品。
- **打开态（`dataset.json`）**：`总资产：12345.67元` / `可用余额：12000.00元`；推荐列表 3 款夹具产品——稳健增利A（R2，3.25%）、现金管理B（R1，1.85%）、增强收益C（R3，4.10%）。
- **证据**：`P10SeamAndPurchaseGuardsTest`（offline）：`balanceKeepsLegacyNumbersWhenTheSeamIsOff`、`seamOnReplacesOnlyTheTwoAccountAmountsWithTheFixture`、`recommendationUsesTheCatalogWhenOffAndTheFixtureWhenOn`。

### 9.8.2 P0-2：账户进执行参数，订单号按幂等键生成

- 上游 `BankTools.wealthPurchase()`（源码）新增**可选**参数 `account`、`idempotencyKey`，`required` 仍是 `product`/`amount`；`account` 进入工具结果，订单号改用 `purchaseId(...)`：`WP-` + 幂等键 SHA-256 前 12 位大写十六进制，无幂等键时保留 `WP-DEMO-0001`（旧调用方逐字不变）。
- adapter 真实路径：`WorkflowBankChatController` 的 tool resolver 把 `purchase_wealth` 绑定到 `BankWorkflowPurchaseTool.extended()`（扩展 schema 声明两个可选参数，执行仍调用上游工具）。原因：闭包仓 `0.1.2` jar 的 schema 是 `additionalProperties:false`，直接多传会被 `LocalFunction` 校验拦下；包装层只回传上游认识的字段，再在结果里补齐 `account`/`purchaseId`。上游 jar 重新安装后包装层自动透传，订单号公式两边一致，不会漂。
- 计划侧：`PURCHASE` plan 的 `start` 增加 `idempotencyKey`，`validate_purchase` 输出 `account`/`idempotencyKey`，`purchase_wealth` 工具节点把两者作为输入；`format_purchase` 的扣款账户改为「工具实际收到的参数优先，未回传才回落会话标签」。
- **兼容性 / D4/D5 影响**：旧调用方（只传 product/amount）行为不变（含 `WP-DEMO-0001`），已由单测 `purchaseToolAcceptsAccountAndDerivesTheOrderIdFromTheIdempotencyKey` 断言；D4/D5 的购买用例走同一旧签名路径，无需改动即可继续跑。上游源码改动若未重新装 jar，包装层已覆盖，不额外要求重建才能跑。
- **证据**：同上单测类（扩展 schema、幂等键派生、旧调用方三连断言）。

### 9.8.3 P1-3：五项确定性兜底

`WorkflowBankChatController.deterministicConfirmation`（不调模型）逐项判定，顺序与拒绝话术固定：

1. 账户归属：`accountLabel` 必须来自本会话 `DEMO_ACCOUNTS`（`knownAccountLabel`），否则 `ACCOUNT_UNOWNED`；
2. 授权：命中后端固定确认词表（`确认/确定/同意/提交`）才算确认，词表外一律 `UNCLEAR`（继续追问，不提交）；
3. 金额一致性：复述金额（带「元/块」，支持「万」）必须等于待确认金额，否则 `MISMATCH_AMOUNT`；
4. 账户尾号一致性：用户复述「尾号xxxx」且与所选账户不一致时 `MISMATCH_ACCOUNT`；
5. 订单身份 + 重复提交：`purchaseIdempotencyKey`（会话|产品|金额|账户）+ `submittedPurchaseKeys`，同键第二次确认直接拒绝「本次未重复扣款」。

模型判定保留为**否决票**（可取消）、不能单独放行；模型不可用不影响确定性门。四项兜底的失败分支均不摘会话，用户可重新复述。

### 9.8.4 P1-4：构建约束固化进仓库

- `demo/mobile-bank-jiuwen-java/adapter/workflow-bank/.mvn/maven.config`：`-o` + `-Dmaven.repo.local=D:/GitHub/closures/bank-result-consumer-1019/repository`，在本模块目录直接 `mvn test` 即按闭包仓离线解析，不需要再手敲参数。
- `demo/mobile-bank-jiuwen-java/adapter/workflow-bank/maven-settings-closure.xml`：等价的 `<localRepository>` + `<offline>true</offline>`，供 `-s` 显式指定。
- 已实测默认姿势：在模块目录执行 `mvn -B test` → `Tests run: 79, Failures: 0, Errors: 0, Skipped: 0` / `BUILD SUCCESS`。
- 换闭包仓时两处一起改；闭包仓缺 `org/springframework/ai` 时不要回退到默认 `~/.m2`。

### 9.8.5 合入约束（避免回漂）

- `ask_confirm` 节点 action 必须保持 `purchase_confirm_question`（见 §9.7）。
- `purchase_wealth` 必须继续绑定 `BankWorkflowPurchaseTool.extended()`，`start`/`validate_purchase` 的 `account`、`idempotencyKey` 输入不得删；否则订单号回漂为 `WP-DEMO-0001`、账户重新只出现在回执文本。
- `filter_risk` 不得重新引入 `DEFAULT_PRODUCT_CODES` 豁免；夹具开关只允许经 `P10FixtureSeam`（默认关闭）。

### 9.8.6 数据副本边界（SSOT 收敛清单）

本轮**没有**新增产品目录或账户数据副本：`P10FixtureSeam` 只读夹具，`BankWorkflowPurchaseTool` 不携带任何产品/账户常量，`DEMO_ACCOUNTS` 与 `DEFAULT_PRODUCT_CODES` 均未扩展。以下既有副本保留原样，标记为「SSOT 收敛时删除」，供后续统一清理：

| 副本位置 | 内容 | 本轮处置 | 收敛动作 |
|---|---|---|---|
| `BankProductCatalog`（adapter） | 11 款演示产品目录 | 仅被 `filter_risk`（关闭态）与 `select_product` 读取 | 改读共用 SSOT 目录，删除本地副本 |
| `BankWorkflowComponents.DEMO_ACCOUNTS` | 2 个演示账户（label/默认标记） | 仅被账户匹配、`knownAccountLabel`、`accountLast4` 读取 | 改读后端账户接口/夹具，删除本地副本 |
| `AccountTruthProvider.DEMO_DEFAULT_ACCOUNT_ID` | 演示默认账户 id `ACC_SHEN_01`（身份，非金额） | 用于在真库多条 `is_default=1` 中选中演示账户 | 账户会话上下文接入后改为按会话客户取默认账户 |
| `BankWorkflowComponents#accountOverview` | 余额/收支金额常量（原 `328650.00 / 78650.00 / 250000 / 85000 / 120000 / 35000 / 10000` 与「近3个月应收」一批） | **本轮已全部删除**，改读 `AccountTruthProvider`（见 §9.8.8） | 已完成，无残留副本 |

另记一条**独立问题**（本轮不改）：目录里同时存在 `HTF`（R3）与 `HTF-WJ`（R2），`BankProductCatalog.find()` 按「包含 + 长度降序」匹配，输入品牌名「汇添富」会命中 R3 那条。这不是两栈数据不一致，而是同一份目录内的同名前缀条目 + 匹配策略问题；风险过滤按等级（R2/R3）判定，不按产品名判定，改动不受它影响。该问题留给 SSOT 收敛与 `find()` 策略单独处理。

### 9.8.7 P1：平台 Trace 恒查不到 —— `system_key` 归属登记缺口（纯数据修正；运行态 NOT_RUN）

**现象（证据不改写）**：`docs/tests/observability/evidence/p05-platform-layer-r6-20261108/` 记录 r6 轮次库内实有 66 条 span / 6 个 traceId、`system_key` 唯一取值 `UNKNOWN`；`obs_system` 已登记 4 个系统（`mbank-demo` / `jiuwenclaw` / `credit-mall-lc` / `mobile-bank-jiuwen-java`），无 `UNKNOWN`。平台 Trace 列表/详查按「当前账号授权系统集」先解析可读集合再查库，`UNKNOWN` 不在集内 → 列表恒空、详查 404。

**写入来源（已核，不是三种猜测中的任何一种）**：

- 不是 `OTEL_RESOURCE_ATTRIBUTES`（载体没有通过环境变量注入资源属性）；
- 不是 carrier 启动脚本（`run-p05-sse-window.ps1:917` 只传 `--workflow.bank.otlp.endpoint`，不设服务名）；
- 不是 collector / exporter 配置，而是 **exporter 侧代码**：`ObservedGraphTracer.withExporter` 的资源属性只写 `service.name`，值来自调用方传入的 `WorkflowBankApplication.PRODUCER`（`WorkflowBankChatController` 的 `ObservedGraphTracer.open(otlpEndpoint, PRODUCER, sampleRate)`），SDK 默认再补 `telemetry.sdk.*`。实测该值为 `mobile-bank-jiuwen-java-workflow`。
- span 上的 `system.key` 属性（`ObservedGraphTracer` 逐 span 写入 `mobile-bank-jiuwen-java`）是**第二份**写入，后端归属解析完全不读 span 属性，因此它不能补救。

**解析规则（已核）**：`observability/backend/.../ingest/SystemResolver.java` 的 `resolveResource` 次序为「资源属性 `system_code` → 服务名属于某系统的 `resource_service_names` 成员判定 → 多命中时再用 `deployment.environment.name`」，全 miss 返回 `unregistered`，`OtlpParserService.resolutionFor` 就把它落成 `UNKNOWN` 并进拒收台账。`obs_system_producer` 只影响会话事件归属，不影响 OTLP span 归属。

**真正的缺口**：`mobile-bank-jiuwen-java` 的 `resource_service_names` 当时只登了三个上游 agent-id（`balance-agent` / `intent-bank-router` / `transfer-agent`），没有本方 adapter 的实测服务名 `mobile-bank-jiuwen-java-workflow`。66 条 span 全部成员判定 miss，故全 `UNKNOWN`。

**最小改法（已完成）**：纯登记数据，不改两端代码、不改 exporter、不改后端解析逻辑。

- `test/observability/fixtures/p05-window-system-registration.sql`：新库登记的数组补第四个名字 `mobile-bank-jiuwen-java-workflow`（该文件就是 r6 那轮窗口建库时执行的登记脚本）。
- `test/observability/fixtures/mobile-bank-jiuwen-java-systems.sql`：同样补第四个名字，并追加一条**旧库 CAS 追加**（仅当数组仍等于基线三名字时才更新，管理者改过的行不动，1022 §5.1），保证手工栈持久库也能升级。
- 未采用「让 exporter 补写 `system_code` 资源属性」的方案：该属性要走 `obs_system.upstream_system_code` 映射，登记侧同样得改，却多改一处代码，收益无差别。

**边界与未覆盖**：

- 只影响**新入库** span；r6 库里已落库的 66 条仍为 `UNKNOWN`，不回填（除非重放同一批 OTLP）。证据目录按历史事实保留，不改写。
- 新增的服务名不改变 `TraceRootFactBinding` 的入口根判定（仍按 `intent-bank-router`）。
- 验证 **NOT_RUN**：需开窗（并入 P05/P10 同一轮，不单独抢端口）后核两件事——① 库直连 `select system_key, count(*) from spans group by system_key` 出现 `mobile-bank-jiuwen-java`；② 平台 Trace 列表 / 详查两项由 `EMPTY_SOURCE` 转 `PASS`。两项都要，单靠库内归属不算平台可查。

### 9.8.8 账户与可用余额认 DB 唯一真源（2026-11-08）

**结论**：账户与可用余额只认 SQLite `scripts/wealth/db/customer_risk.db` 的 `customer_account` 表；adapter 内不再保留任何金额常量，上游 `BankTools.balance()` 的 `12,800.50` 标弃用、既不展示也不兜底（仅作为「工具确实执行成功」的证据）。「总资产」暂不展示，后续建好持仓表再接。

**实现**：

- 新增 `AccountTruthProvider`（`adapter/workflow-bank`）：
  - 只读打开：`jdbc:sqlite:<path>` + `PRAGMA query_only=ON`；
  - 取值：`SELECT account_id, account_label, balance, currency FROM customer_account WHERE status='ACTIVE' ORDER BY CASE WHEN account_id=? THEN 0 ELSE 1 END, is_default DESC, account_id LIMIT 1`；
  - 可用余额 = `balance`（该库无 `available_balance` 列）；`frozenAmount` 与 `holdings` 是**独立语义字段**，该库暂无对应列/表，恒为 `null` / 空列表，不补占位常量；
  - 选择口径：真库有 8 行、其中 4 行 `is_default=1`（不同客户），仅按 `is_default` 排序会串到别的客户，故优先演示默认账户 `ACC_SHEN_01`（与 `DEMO_ACCOUNTS[0]`、前端 `accounts.ts` 同一账号），不可用时回落 `is_default` 排序；
  - 库路径来源（均不含凭据）：系统属性 `workflow.bank.account.db` → 环境变量 `WORKFLOW_BANK_ACCOUNT_DB` → 从 `user.dir` 向上最多 4 层找 `scripts/wealth/db/customer_risk.db`（必须已存在，避免 SQLite 凭空建库）；
  - 不可达兜底：任何异常/无可用行返回 `null`，渲染为「可用余额：未接入账户真源（customer_account 不可达或无可用账户）」，不回退任何演示数字。
- `BankWorkflowComponents#format_balance`：真正消费 `values.get("result")`（校验 `status=COMPLETED`，否则 `BALANCE_SOURCE_NOT_COMPLETED`），消除「计划输入 `${query_balance}` 但组件不读结果」的矛盾；去掉假 `sourceTool`；渲染改走 `accountOverview(AccountFacts)`。
- 删除的常量（`accountOverview` 内全部）：`328650.00`、`78650.00`、`250000`、`85000`、`120000`、`35000`、`10000`，以及「近 3 个月应收」那一批文案常量。全文件复查无残留（`grep` 仅命中注释与空持仓分支）。

**两栈共享同一库的事实（与预研假设不同）**：

- 演示账户库实际是 **SQLite**，不是 H2。SQLite 在无写者时允许多进程只读并发，因此 **不需要** `H2 AUTO_SERVER`，也**不需要**起独立 H2 TCP server；两栈都按只读打开同一文件即可。
- 实测（3 个进程各跑 3 秒读循环，均 `query_only`）：A `ok=47 null=0`、B `ok=44 null=0`、C `ok=42 null=0`，无 `SQLITE_BUSY`。若将来 Spring 侧对本库**写**入库，需先切 WAL 或改为串行访问，届时另记；当前两栈均只读。
- 真实取值实测（provider 真身跑在真库上）：`ACC_SHEN_01 / 尾号****1234 储蓄卡 / availableBalance=85300.5 / CNY / frozen=null / holdings=[]`。

**断言的负向守门（本轮 9 处，均保留）**：输出中不得出现 `328650.00`、`78650.00` 与「总资产」段；可用余额断言一律取临时真源库 `AccountTestDatabase.balance(db)` 的实际值，不写字面量。

**跨栈后果（记录，不在本次改动范围）**：前端 `richParse.ts:245-246` 账户卡要求「总资产 + 可用余额」同时出现；去掉「总资产」后，该卡在 UI 退化为纯文本（余额仍可见）。UI 侧需在持仓表接入后恢复账户卡，本轮不动前端。

**验证（真实结果）**：在模块目录 `mvn -B test`（`.mvn/maven.config` 的离线闭包仓）→ `Tests run: 91, Failures: 0, Errors: 0, Skipped: 0` / `BUILD SUCCESS`，surefire 在 `demo/mobile-bank-jiuwen-java/adapter/workflow-bank/target/surefire-reports/`。此前两条失败用例现均通过：`BankWorkflowBranchTest#defaultLowRiskFiltersActualChildToolProductsInsteadOfOnlyChangingTheLabel`（本栈目录 `HTF`=R3，被 R2 默认档过滤，未放宽过滤）、`BankWorkflowsTest#registryPlansAreImmutableAndExportedDefinitionsStayCanaryClean`（改名后无 `prompt` 残留）。运行态（真实前端/双栈）**NOT_RUN**。


