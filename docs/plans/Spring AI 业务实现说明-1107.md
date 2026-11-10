# Spring AI 业务实现说明（第一批 · 只读调研）

> 文档定位：把 Spring AI / Spring AI Alibaba 栈的**业务实现方法**讲清楚，作为两栈对齐的需求基线。
> 本轮**只做 Spring AI 侧**：不做 OpenJiuwen 对比、不做差异矩阵、不做工作量估算（归第二批）。
> 取证方式：只读源码，逐处标注 `文件 + 行号`。未取证处标 `NOT_FOUND`，不做推断。
> 生成日期：2026-11-07。仓库：`mobile-ai-bank-demo-observation-1102`。
>
> 本轮边界：未启动服务、未占用端口、未访问共享 Redis(6379)、未读写 `~/.m2`、未运行真实模型（`NOT_RUN`，缺真实 key）。

---

## 0. 取证口径与既有材料核对

参考材料：[SpringAI-to-OpenJiuwen-演示效果移植方案-1107.md](./SpringAI-to-OpenJiuwen-演示效果移植方案-1107.md)（下称「1107 文档」，另一条线产出）。本文件只引用其资产清单与结论，不覆盖、不改写它。

核对结果（只列纠正面）：

| 1107 文档要点 | 核对结果 | 说明 |
|---|---|---|
| `domains` 里有 `BILL_ACCOUNT_ASSET_ANALYSIS` | **需纠正** | 实际意图名是 `ACCOUNT_ASSET_ANALYSIS`，且是 `intent-type: SKILL`（`src/main/resources/application.yml` L253-261）；全仓无 `BILL_ACCOUNT_ASSET_ANALYSIS` 标识符 |
| WEALTH 8 个意图都在 L1 可直选 | **需纠正** | `application.yml` L184-252 声明 8 个，但 L1 `IntentInfo` 只登记 4 个（`config/DomainServiceConfig.java` L123-126）；`WEALTH_RISK_ASSESSMENT` / `WEALTH_PORTFOLIO_COMPARE` / `WEALTH_PLANNING_REPORT` / `WEALTH_MARKET_INSIGHT` 不在 L1 直选列表 |
| BILL 3 个意图都在 L1 可直选 | **需纠正** | 同上，L1 `IntentInfo` 只登记 2 个（`DomainServiceConfig.java` L88-89）；`ACCOUNT_ASSET_ANALYSIS` 不在列表 |
| 理财购买 `bindGraph` 是流式 | **需纠正** | `WEALTH_PURCHASE` 以**非流式**绑定（`WealthPurchaseGraphConfig.java` L369，未传 `streamable=true`）；流式的是 `WEALTH_INTERPRET`（L154）与 `WEALTH_RECOMMEND`（`WealthRecommendGraphConfig.java` L199） |
| 理财购买「复述校验」是服务端确定性校验 | **需纠正** | 校验由 LLM（`confirmationSkill` ReactAgent）比对，脚本 `verify_confirm` 只落 `confirmed` 标志，不做精确比对（见 §2.5 第 6 环与 §2.5 证据表） |

---

## 1. 公共骨架：一次请求怎么走

所有 6 个功能共用同一条链路，只是「L1 意图」和「L2 子图」不同。

```
POST /api/bank/chat (SSE)
  → BankController.chat()                     [BankController.java L93-97]
  → buildChatPipeline()                       [L172-193]
  → dispatchWithReroute()                     [L249-290]
  → DomainRouter.route()   (L0 域路由)         [DomainRouter.java L93-...]
  → dispatchToDomain()                        [BankController.java L334-356]
  → L1 域服务 (AbstractDomainService 子类)     [DomainServiceConfig.java L39-132]
      ├─ 意图直选: SubGraphRouter + SubGraphResolver
      └─ 多意图/多步: ORCHESTRATION 编排图
  → L2 子图 (CompiledGraph)                   [SubGraphRegistry.bindGraph L103/L115]
  → GraphExecutionEngine 分流 streamable/blocking  [GraphExecutionEngine.java L73-93]
  → Flux<StreamChunk> → SSE
```

### 1.1 入口

| 环节 | 位置 | 事实 |
|---|---|---|
| 路由前缀 | `BankController.java` L52 | `@RequestMapping("/api/bank")` |
| 聊天端点 | `BankController.java` L93-97 | `@PostMapping(value="/chat", produces={...})`，`text/event-stream` |
| 会话标识 | `BankController.java` L104 / L378-381 | `bindSpanIdentity(sessionId, userId)` 写 `session.id` 等 span 属性 |
| 首次管道构建 | `BankController.java` L139 → L172-193 | `buildChatPipeline(...)`，L193 委托 `dispatchWithReroute` |

### 1.2 L0 域路由（DomainRouter）

| 规则 | 位置 | 事实 |
|---|---|---|
| 转人工前置 | `DomainRouter.java` L93 | `HandoffKeyword.matches(userInput)` 命中即直接转人工，不进领域路由 |
| 编排活跃强制路由 | L100-106 | 会话有 `WAITING_USER` 时强制返回 `ORCHESTRATION` |
| 不支持域优先 | L319-320 | `UNSUPPORTED` 关键词（`application.yml` L297：贷款/信用卡/活动/积分/开户/挂失/存款/理赔/退保）先判 |
| Rule C 单域多步 | L263 / L319-324 | `matchesSingleDomainMultiStep(input)`（L360-386）命中 → `ORCHESTRATION` |
| Rule A/B 多意图 | L337-352 | 按分句提取域，多域 → `ORCHESTRATION` |
| LLM 兜底分类 | L153-158 / L478-528 | `parseDomainResponse` 解析 JSON；解析失败 fallback |
| 不支持功能名提取 | L199 / L421-435 | `extractUnsupportedFeature(input)`，用于「XX功能暂不支持」 |

域关键词集合：`application.yml` L286-297（转账 L289 / 账单 L292 / 理财 L295 / 不支持 L297）。

### 1.3 兜底（所有功能共通）

| 场景 | 位置 | 返回 |
|---|---|---|
| 无 domain handler | `BankController.java` L268 / L287 | `StreamChunk.complete(null, "抱歉，暂时无法识别您的请求，请换个方式描述。")` |
| 命中不支持功能 | `BankController.java` L339 | `feature + "功能暂不支持"`，outcome `DEPENDENCY_UNAVAILABLE` |
| 无匹配 handler | `BankController.java` L356 | `"功能暂不支持"` |

---

## 2. 逐功能实现

### 2.1 查余额（意图 `BILL_ACCOUNT_QUERY`）

**入口链**

| 环节 | 位置 | 事实 |
|---|---|---|
| 用户问法 | `application.yml` L292 | BILL 关键词含「余额 / 账户余额 / 可用余额 / 总资产」 |
| L0 | `DomainRouter.java` L319-352 | 单域命中 → `BILL` |
| L1 域服务 | `DomainServiceConfig.java` L67-95 | `MultiSubAgentDomainService("BILL")`（1-N：`BILL_QUERY` + `BILL_ACCOUNT_QUERY`，L88-89） |
| 意图直选 | `SubGraphRouter.java` L37/L61 | `intentChatClient` + 模板 `prompts/l1-intention.st`（L45）；`SubGraphResolver.resolve` L44 |
| L2 绑定 | `AccountBalanceGraphConfig.java` L77 | `subGraphRegistry.bindGraph("BILL_ACCOUNT_QUERY", compiled)`（非流式） |

**决策**：**固定分支，无 LLM、无参数、无中断。**
- 图结构注释 `AccountBalanceGraphConfig.java` L45-48：`START → executeBalanceQuery → END`
- 节点注册 L70；节点实现 L84-93

**数据来源**：`BankingPort` → `MockBankingService.accountBalanceQuery()`
- 方法体 `MockBankingService.java` L330-393
- 硬编码金额 L331-353（总资产 328650.00 / 可用 78650.00 / 冻结 250000.00 / 股票 85000 / 理财 120000 / 基金 35000 / 保险 10000；近 3 月收支 L348-353）
- P10 对照接缝：L334-340（仅开关打开且数据集在 `tmp/test` 内时替换总额两字段）
- 返回记录 `AccountBalanceResult`：`MockBankingService.java` L548-561（`success, totalBalance, availableBalance, frozenAmount, stockValue, wealthProductValue, fundValue, insuranceValue, threeMonthIncome, threeMonthExpense, message, summary`）

**输出形态**：纯文本（非模板引擎，`StringBuilder` 拼接后整体回填）
- 节点写 `_outputContent = result.message()`（L88）、`_outputType="TEXT"`、`_isFinal=true`、`_summaryContent=result.summary()`（L88-91）
- 展示模板实际在 `MockBankingService.java` L358-383：
  - L359-363「您的账户综合信息 / 【账户余额】/ 总资产 / 可用余额 / 冻结持仓金额」
  - L365-369「【持仓明细】」四类
  - L371-383「【近3个月应收情况】」按月 + 合计 + 月均 + 储蓄率
- `summary` 机器可读串 L385-388（`ACCOUNT_BALANCE: total=...`）

**异常与兜底**
- 查不到：**无此分支**（数据全硬编码，`success` 恒 `true`，见 L390-392）
- 参数不合：不适用（无参数）
- 越权：**无校验**（无 `userId`→账户绑定校验，属 demo 简化）

---

### 2.2 理财推荐（意图 `WEALTH_RECOMMEND`）

**入口链**

| 环节 | 位置 | 事实 |
|---|---|---|
| 用户问法 | `application.yml` L295 | WEALTH 关键词含「推荐 / 理财 / 投资」 |
| L1 域服务 | `DomainServiceConfig.java` L102-132 | `MultiSubAgentDomainService("WEALTH")`，意图含 `WEALTH_RECOMMEND`（L126，描述「个性化投资推荐」） |
| L2 绑定 | `WealthRecommendGraphConfig.java` L199 | `bindGraph("WEALTH_RECOMMEND", compiled, true)` —— **流式图** |

**决策**：参数提取（LLM）→ 参数路由 → 动态追问（中断）→ ReactAgent 生成 → 流式重述。
- SKILL 驱动参数：`skills/wealth/domain/wealth-recommend/SKILL.md`（`SKILL_PATH` 声明于 L59 附近常量；`getParamDefs()` 懒加载 `SkillParamParser.parse`）
- 图节点：`extractParams` / `paramRouter`（L164）/ 动态 `askNode`（L169-175，仅 `isRequired` 参数生成，`interruptBefore`）/ `prepareRecommendInput`（L177/L235）/ `recommendAgent` / `formatOutput`（L179/L263）
- ReactAgent 构建 L153-159：`.name("recommendAgent")`、`.model(recommendChatModel)`、`.instruction(loadSkillContent())`、`.tools(new WealthProductQueryTool(mockBankingService))`、`.outputKey("recommend_result")`

**数据来源**
- 参数：SKILL.md frontmatter `parameters`（必填为 `wealthRecommend_riskLevel`、`wealthRecommend_investGoal`）
- 产品数据：`WealthProductQueryTool`（包装 `BankingPort` / `MockBankingService`），**工具回调真实使用点**
- 推荐文案：ReactAgent（模型生成，非固定模板）

**输出形态**：流式文本（chunk 逐段）
- `formatOutputNode`（L263 起）用 `ChatClient.stream()` 再次流式输出重述文本（约 L276-280）
- 因图 `streamable=true`（L199），chunk 由 `GraphExecutionEngine` 直通到 SSE

**异常与兜底**
- 参数提取失败：`extractParamsNode` 捕获异常仅记日志后继续（宽松策略，参数缺失交给 `paramRouter` 追问或走默认）
- 用户取消：`getCancelKeywords()` 追加「不想推荐了 / 取消推荐 / 不用推荐了」，走 `cancelExecution` 分支
- 查不到产品：`WealthProductQueryTool` 空结果场景的最终文案 → `NOT_FOUND`（本轮未取证到显式空结果话术）

---

### 2.3 产品解读（意图 `WEALTH_INTERPRET`）

**入口链**

| 环节 | 位置 | 事实 |
|---|---|---|
| 用户问法 | `application.yml` L295 | 「解读 / 分析 / 理财 / 基金」等 |
| L1 域服务 | `DomainServiceConfig.java` L124 | `IntentInfo("WEALTH_INTERPRET", "理财产品解读")` |
| L2 绑定 | `WealthInterpretGraphConfig.java` L154 | `bindGraph("WEALTH_INTERPRET", compiled, true)` —— **流式图** |
| 装配严格性 | `WealthInterpretGraphConfig.java` L99-102 | `rag.enabled=true` 且 `RagKnowledgeService` 未装配 → 启动即抛异常（不允许静默跳过 RAG） |

**决策**：参数提取 → 参数路由 → 缺产品名则追问（中断）→ RAG 检索 → 有证据走 LLM，无证据走 controlled answer。
- 图注释 L48-51：`START → extractParams → paramRouter → askProductName (interruptBefore)`；`askProductName → paramRouter` 循环
- 节点注册 L139；条件边 L149
- `askProductNameLogic` L199-218（LLM 提取产品名，写入 `wealthInterpret.productName`；失败 L218 仅记日志）
- 执行节点 L232-280 区间：L244 读产品名 → L245 `resolveKnowledge` → L256 无证据分支 → L262-266 有证据走 `wealthInterpretChatClient.prompt()...stream()`

**数据来源（三级）**
1. **RAG 主路径**：`RagKnowledgeService`（`ObjectProvider` 注入，L68/L80）；检索在**流式请求之前同步完成**（L245）
   - 检索门面实现 `rag/adapter/ProductCatalogRagKnowledgeService.java`，`catalogFallbackOnly` / `DIAG_EVIDENCE_SOURCE`（L148/L198/L225-233）
   - 文档源 `rag/adapter/ProductCatalogDocumentSource.java` L34（`implements RagDocumentSource`）、L129 逐产品建文档、L144 `toDocument`
   - 向量索引 `rag/adapter/SimpleVectorStoreIndexManager.java` L52（`SimpleVectorStore` 管理）、L299 `embeddingModel.embed(texts)`
   - 检索器装配 `rag/config/RagRetrievalConfiguration.java` L69（构造 index manager）、L107（`SimpleVectorStoreDocumentRetriever`）
   - Embedding：`rag/config/RagBusinessConfiguration.java` L64-75（`models.rag-embedding.base-url/api-key/model/embeddings-path`，默认路径 L54 `/v1/embeddings`）
2. **目录兜底**：RAG 关闭或检索异常 → `ProductCatalogRagKnowledgeService.catalogFallbackOnly(productName)`（`WealthInterpretGraphConfig.java` L332、L339）
   - 产品单一事实源 `mock/ProductCatalog.java`：`PRODUCTS = List.of(` L103（49 条）、`find(String)` L317、`familyOf` L343、`unitPriceOf` L348、`all()` L353、`byType` L358、`hasName` L363、启动期重名断言 L372-383
3. **Mock 业务兜底**：`MockBankingService.wealthInterpret(productName)` L244（结果记录 `WealthInterpretResult` L526-531）

**输出形态**
- 有证据：`buildWealthInterpretSystemPrompt(productName, knowledge)`（L360 定义）+ `ChatClient.stream()`（L264-266）→ 流式文本
- 无证据：`noEvidenceNodeOutput(productName)`（L303，静态方法）→ **不调 LLM 的受控回答**（L256-257 分支即此语义）
- 再兜底：`mockBankingService.wealthInterpret` 的 `message`（L276 调用点）

**异常与兜底**
- 产品名提取失败：仅日志（L218），无法进入解读
- RAG 检索异常：`log.warn` 后目录回退（L337-339）
- 无证据：受控回答，不消耗模型调用（L303 + L256-257）
- 查不到产品：目录 `find` 返回空 → 由上层无证据分支承接（`ProductCatalog.java` L317）

> 注：产品解读的「目录归一匹配」与「四场景窗口证据」由另一条线在改，本文件只描述现状，不重复其工作。

---

### 2.4 模拟转账成功（意图 `TRANSFER`）

**入口链**

| 环节 | 位置 | 事实 |
|---|---|---|
| 用户问法 | `application.yml` L289 | 「转账 / 转钱 / 汇款 / 打款 / 付款 / 转给 / 打给 / 转 / 汇给」 |
| L1 域服务 | `DomainServiceConfig.java` L39-60 | `SingleSubAgentDomainService("TRANSFER")`（单意图，L50-51） |
| L2 绑定 | `TransferGraphConfig.java` L110 | `bindGraph("TRANSFER", compiled)`（非流式） |

**决策**：参数提取 → 缺参中断追问 → 循环补齐 → 执行（无编排参与）。
- 图注释 L34-37：`START → extractParams → paramRouter → askReceiver/askAmount (interruptBefore)  ↘ executeTransfer → END`
- 节点 L91-95；边 L98-99；`ASK_RECEIVER` / `ASK_AMOUNT` 路由映射 L84-85，`ALL_GOOD → executeTransfer` L86
- `paramRouter` 缺参判定 L147-152（缺 receiver → `ASK_RECEIVER`，缺 amount → `ASK_AMOUNT`）
- `askReceiverLogic` L161-205（LLM 提取；含确定性兜底 L200）
- `askAmountLogic` L207-241（LLM 提取 + 直接解析兜底 L227）
- 中断：`addAskConditionalEdges` L104-105

**数据来源**
- `MockBankingService.executeTransfer(receiver, amount, purpose)`：`MockBankingService.java` L41
- 返回记录 `TransferResult`：L494-503（`success, receiver, amount, purpose, txnId, message, summary`），`summary` 为 `TRANSFER_OK: receiver=..., amount=..., txnId=...`
- 执行节点：`TransferGraphConfig.java` L251-260（L260 调 mock）

**输出形态**
- 回执文本取自 `TransferResult.message()`（模板在 `MockBankingService.executeTransfer` 方法体内 L41-110 区间）→ 模板**精确行号 NOT_FOUND**（未逐行取证）
- 节点回填 `_outputContent` / `_summaryContent`（同模式，见 `TransferGraphConfig.java` L251-260）

**异常与兜底**
- 参数提取失败：仅记日志（L131、L190、L241），不阻断
- 收款人无法解析：`askReceiverLogic` 确定性兜底（L200）——直接给出候选/提示，避免死循环
- 金额不合：`paramRouter` 继续追问（L151-152）
- 越权：无校验（demo 简化）
- 余额不足：`MockBankingService` 的 `executeTransfer` 是否返回失败分支 → `NOT_FOUND`（本轮未取证到失败构造）

---

### 2.5 理财购买（意图 `WEALTH_PURCHASE`，编排式）

这是全仓最复杂的业务，**确定性管道为主，仅 1 个 ReactAgent 用于复述确认**。

设计口径（`WealthPurchaseGraphConfig.java` L38-44、L41）：确定性管道优先；`confirmationSkill` 是唯一保留 ReactAgent 的环节（复述完整性判断需要 NLU）。

**入口链**

| 环节 | 位置 | 事实 |
|---|---|---|
| 用户问法 | `application.yml` L295 | 「购买 / 买入 / 买理财」 |
| L0 | `DomainRouter.java` L337-352 | 单域仅购买 → `WEALTH`；「买理财 + 查余额」这类多域 → `ORCHESTRATION` |
| L1 域服务 | `DomainServiceConfig.java` L125 | `IntentInfo("WEALTH_PURCHASE", "购买理财产品")` |
| L2 绑定 | `WealthPurchaseGraphConfig.java` L369 | `bindGraph("WEALTH_PURCHASE", compiled)` —— **非流式** |

**九环拆解（用户要求的顺序）**

#### 第 1 环：意图识别

| 位置 | 事实 |
|---|---|
| `router/subgraph/SubGraphRouter.java` L37/L45/L61 | `intentChatClient` + 模板 `prompts/l1-intention.st`；`rewriteAndIdentify` 输出改写句 + 意图 + `is_ambiguous` |
| `SubGraphRouter.java` L149-168 | 解析 `is_ambiguous`、候选意图；解析失败 L168 记 warn |
| `router/subgraph/SubGraphResolver.java` L44/L62-86 | Phase2 消歧；`is_ambiguous` 但意图名有效时信任意图名（L75-76 注释说明）；候选组消歧 L84-86 |
| `SubGraphResolver.java` L199-246 | 消歧二次识别、组内/组外意图、组名默认取首候选（L235-239）、仍歧义则拒（L242） |

> 走到 `ORCHESTRATION` 时，意图识别由 Planner 的分解替代，见第 2 环。

#### 第 2 环：plan 生成

| 位置 | 事实 |
|---|---|
| `orchestration/OrchestrationGraphConfig.java` L93/L111 | `@Qualifier("plannerAgent") ReactAgent` → 节点 `planNode = plannerAgent.asNode(true,false)` |
| `OrchestrationGraphConfig.java` L122-126 | `executeStepNode`（StepPreparator）、`conditionCheckNode`、`waitUserNode`（中断点）、`summarizeNode` |
| `OrchestrationGraphConfig.java` L183-240 | 条件边：START→plan / plan→execute 或 planFailure / execute→conditionCheck / conditionCheck→nextStep/waitUser/complete |
| `OrchestrationGraphConfig.java` L261 | `.interruptBefore("waitUserNode")` |
| prompt | `prompts/orch-planner.st`（规划提示词资源文件） |

#### 第 3 环：L1 上下文合并

| 位置 | 事实 |
|---|---|
| `orchestration/GraphRunner.java` L71 | `l1InterruptScanner.scan(sessionId, userInput)` —— 先扫 L1 活跃/挂起中断 |
| `GraphRunner.java` L84 | 注入会话历史到 Planner 输入（日志「Injected N messages of conversation history」） |
| `orchestration/L1InterruptScanner.java` L22-104 | 聚合各域 `collectL1Context`；取消信号识别 L117-122；取消中断延迟释放 L70-77 |
| `orchestration/node/StepPreparator.java` L69/L162 | `prepareStep` 编排「rewrittenInput fallback + boundary + context + skill + L1」增强流水线 |
| `orchestration/node/StepInputEnricher.java` L104-172 | `enrichWithL1Context`：活跃上下文 L118-166、挂起上下文 L146 |
| `StepInputEnricher.java` L186-208 | `enrichWithMemoryHistory`：中断恢复时注入历史（让 Agent 知道「刚才问了什么」） |
| `StepInputEnricher.java` L325-364 | SKILL 完整方法论直接注入（L337-345），缺失时回退 `read_skill`（L349-353） |
| `StepInputEnricher.java` L436-474 | 增强顺序：前序结果 → SKILL → L1 context |

#### 第 4 环：工具选择（L2 图作为工具）

| 位置 | 事实 |
|---|---|
| `orchestration/tool/L2GraphTool.java` L46 | `implements StateAwareToolCallback` |
| `L2GraphTool.java` L106-160 | `call()` 主流程；超时 L143-149；resume/new 判定 L313-321 |
| `L2GraphTool.java` L341 | SKILL 步骤误调 L2 工具时拦截（保障 SKILL 走直出） |
| `L2GraphTool.java` L357-400 | L2 中断 → 写 `WAITING_QUESTION` / `L2_STEP_THREAD_MAP` / `STEP_SUMMARIES` / `STEP_DISPLAY_CONTENT` |
| `orchestration/OrchAgentConfig.java` L162-231 | 从 `routing.intents` 推导每个域 Agent 的默认 `L2GraphTool`；L227-231 SKILL 类型意图**不绑定** L2 工具 |
| `OrchAgentConfig.java` L258/L279 | 实际构造 `new L2GraphTool(...)` |
| `orchestration/tool/AskUserTool.java` L22-31/L98-105 | 与 L2GraphTool 一致的中断写状态机制 |

#### 第 5 环：中断确认

| 位置 | 事实 |
|---|---|
| `WealthPurchaseGraphConfig.java` L203-237 | 全图节点清单（含 6 个 ask 节点：`askFundName` L205、`askRiskWillingness` L208、`askRiskQ1-Q4` L209-212、`askFundChoice` L217、`askFundNameRetry` L218、`askAmount` L222、`askDebitAccount` L224、`askAmountRetry` L226、`askConfirmation` L231） |
| `WealthPurchaseGraphConfig.java` L239-257 | 固定边 |
| `WealthPurchaseGraphConfig.java` L265-341 | 条件边（paramRouter / riskCheck / resolveFund / batchEligibility / amountRouter / listAccounts / batchAssembly） |
| `WealthPurchaseGraphConfig.java` L1070-1077 | 多基金候选提问：`"找到多只基金，请选择：\n"` 列表；无有效选择时 `"找到多只基金，请输入基金代码或名称进行选择。"` |
| `WealthPurchaseGraphConfig.java` L1110-1116 | 扣款账户选择：`"请选择扣款账户：\n"`；空选择 `"请选择扣款账户。"` |
| 中断机制 | L2 编译期 `interruptBefore`（由 `AbstractGraphConfig.createInterruptCompileConfig()` 统一生成；ask 节点名在 L131 等映射表登记） |

#### 第 6 环：复述校验（**关键事实：由 LLM 判定，不是服务端确定性比对**）

| 位置 | 事实 |
|---|---|
| `WealthPurchaseGraphConfig.java` L176-187/L229 | 唯一 ReactAgent：`confirmationSkill`，`.model(purchaseChatModel)`，`asNode(true,false)` |
| `WealthPurchaseGraphConfig.java` L709-748 | `prepareConfirmationInputNode`：把预览三要素拼成确认问题（写入确认输入） |
| `WealthPurchaseGraphConfig.java` L228/L252 | 边：`prepareConfirmationInput → confirmationSkill` |
| `WealthPurchaseGraphConfig.java` L230/L930-940 | `ensureConfirmQuestionNode`：兜底生成确认问句；边 `ensureConfirmQuestion → askConfirmation`（L253），`askConfirmation → confirmationSkill`（L254） |
| `WealthPurchaseGraphConfig.java` L344-348 | 条件边 `confirmationSkill` → `NEED_CONFIRM → ensureConfirmQuestion` / `PASS → authNode` |
| `skills/wealth/FUND_PURCHASE/confirmation/SKILL.md` | 提示词要求 LLM 比对「基金名称 / 金额 / 扣款账户尾号」三要素后才调用 `perform_confirmation(confirmed=true)` |
| `scripts/wealth/FUND_PURCHASE/fund_purchase.py` L318-372 | `verify_confirm` **只记录 `confirmed` 标志**，不做事后精确比对 |

> 结论口径：复述校验的正确性依赖模型判断；服务端不存在「逐字比对三要素」的确定性校验。对齐时这条必须显式保留，否则会出现「看似校验、实际不校验」。

#### 第 7 环：提交

| 位置 | 事实 |
|---|---|
| `WealthPurchaseGraphConfig.java` L233 | `authNode`（鉴权，确定性） |
| `WealthPurchaseGraphConfig.java` L234 | `submitNode`（提交，确定性） |
| `WealthPurchaseGraphConfig.java` L351-359 | 条件边：`authNode → submit/...`、`submitNode → getOrderStatus/...` |
| `WealthPurchaseGraphConfig.java` L226-228 | 提交前 `askAmountRetry` → `batchAssemblyNode` 重试路径 |
| 防重复提交 | `_submittedPreviewRefs`（预览引用去重；同一预览不重复提交） |
| 数据源 | `scripts/wealth/FUND_PURCHASE/fund_purchase.py` + SQLite `scripts/wealth/db/customer_risk.db`（独立脚本链路，非 Java 内存态） |

#### 第 8 环：回执（`getOrderStatusNode` → `formatResult`）

| 位置 | 事实 |
|---|---|
| `WealthPurchaseGraphConfig.java` L235 | `getOrderStatusNode` |
| `WealthPurchaseGraphConfig.java` L236/L255-256 | `formatResult` → END |
| `WealthPurchaseGraphConfig.java` L826-868 | `formatResultNode` 模板：L858 起「基金名称：/ 购买金额：/ 扣款账户：/ 申购费率：/ 申购费：/ 订单编号：/ 订单状态：」 |
| L157 注释 | 费率/费用字段语义纠偏记录（`subscriptionFee` 是金额，不是费率） |
| 状态话术 | `ACCEPTED` → 「份额将在 T+1 确认…」；`FAILED` → 「如有疑问，请联系客服。」；其他 → 「请勿重复提交…」（同方法 L826-868 区间） |

**数据来源汇总（购买）**
- 产品与费率：`ProductCatalog`（`PRODUCTS` L103 / `find` L317 / `unitPriceOf` L348）
- 账户列表与金额校验：`MockBankingService`（`BankingPort`）
- 风险测评：图内 `riskScoringNode`（L213）+ `RiskAssessmentSubgraphBuilder`（L209-212 引用）
- 订单：Python 脚本 + SQLite（`customer_risk.db`）

**异常与兜底**
- `fail_node`（L237）+ 边 L257：任何硬失败统一走失败节点结束
- 未识别基金：`resolveFundNode` → `askFundNameRetry` 循环（L218/L248）
- 金额不合规：`amountRouter` → `askAmount` / `askAmountRetry`（L221-226）
- 风险评估拒绝：`declineNode` → END（L214/L246）
- 重复提交：`_submittedPreviewRefs` 拦截，回执文案提示「请勿重复提交」
- 越权：仅 `authNode` 一层（demo 级），无账户归属强校验

---

### 2.6 路由与兜底（非核心问法怎么分流）

| 问法 | 落点 | 证据 |
|---|---|---|
| **天气** | `ChatService`（CHAT 域），固定文案 | `domain/ChatService.java` L31（`implements DomainHandler`）、L64 固定回复「抱歉，我是手机银行助手，暂时无法提供天气查询服务…」、L110 触发词判定（含「天气/气温」）。**不调模型，不查外部 API** |
| **转人工** | L0 前置拦截 | `DomainRouter.java` L93 `HandoffKeyword.matches` → 直接返回转人工（不进 domains 关键词表；`application.yml` L286-297 无「人工」关键词） |
| **闲聊/通用问答** | CHAT 域 + 记忆查询工具 | `ChatService.java` L35（`ToolCallback memoryQueryTool`）、L40（`MemoryQueryTool` 注入）。工具回调真实使用点之一 |
| **持仓 / 产品对比** | WEALTH → `WEALTH_PORTFOLIO_COMPARE` | 意图声明 `application.yml` L227-233；图 `PortfolioCompareGraphConfig.java` L79-108（`bindGraph` L108）；数据 `MockBankingService.portfolioCompare` L447-472，未识别产品兜底 `UNKNOWN_PRODUCT_INFO` L477-478。**注意**：该意图不在 L1 `IntentInfo` 列表（`DomainServiceConfig.java` L123-126），只能经编排选中 |
| **收支 / 账单明细** | BILL → `BILL_QUERY` | 图 `BillQueryGraphConfig.java` L79-108（节点 L89-93，`bindGraph` L108）；数据 `MockBankingService` 账单拼接 L61-99（L99「…的账单明细(…)：」），记录 `BillQueryResult` L505-517 |
| **资产配置 / 资产分析** | **编排 + SKILL**（非 L2 图） | 意图 `ACCOUNT_ASSET_ANALYSIS`，`intent-type: SKILL`，`skill-name: account-asset-analysis`（`application.yml` L253-261），归入「账单」组（L281）；scope 明确「资产分析 → 一定是 ACCOUNT_ASSET_ANALYSIS（分析型）」。**该意图无 `bindGraph`**（全仓 grep 无绑定），执行走 `StepInputEnricher` 注入 SKILL 方法论 + ReactAgent 直出（`StepInputEnricher.java` L337-353；`OrchAgentConfig.java` L227-231 SKILL 不绑 L2 工具） |
| **理财规划 / 行情摘要** | 编排 + SKILL | `WEALTH_PLANNING_REPORT`（`application.yml` L235-241）、`WEALTH_MARKET_INSIGHT`（L245-252），均 `intent-type: SKILL`；同一执行路径 |
| **不支持域**（贷款/信用卡/存款/理赔等） | 固定拒绝 | `application.yml` L297 关键词 → `DomainRouter` L319-320 → `BankController` L339「XX功能暂不支持」 |
| **完全无法识别** | 固定拒绝 | `BankController.java` L268/L287「抱歉，暂时无法识别您的请求，请换个方式描述。」 |
| **多域/多步**（如「查余额再买理财」） | ORCHESTRATION | `DomainRouter` L337-352（多域）、L319-324（Rule C 单域多步）→ 编排图（§2.5 第 2-4 环） |

**分流的关键结构性事实**（第二批必须正视）
- `application.yml` 声明 13 个意图（12 业务 + `CLARIFY_PENDING`，L157-267），但 L1 域内可直选意图只有 6 个（TRANSFER 1 + BILL 2 + WEALTH 4 = 7 个登记项，其中 TRANSFER 为单意图服务）：`DomainServiceConfig.java` L50、L88-89、L123-126。
- 差额（`WEALTH_RISK_ASSESSMENT`、`WEALTH_PORTFOLIO_COMPARE`、`WEALTH_PLANNING_REPORT`、`WEALTH_MARKET_INSIGHT`、`ACCOUNT_ASSET_ANALYSIS` 等）**只能经编排/L2 工具或 SKILL 注入路径到达**，不能由 L1 意图直选命中。
- 这意味着「同一句问法是否命中同一功能」在两栈对齐时，**L1 意图表**与 **`routing.intents` 配置**必须一起对齐，只对齐图不够。

---

## 3. Spring AI Alibaba 承担了什么

| 组件 | 依赖坐标 | 承担 | 证据 |
|---|---|---|---|
| `spring-ai-alibaba-graph-core` 1.1.2.0 | `pom.xml` L25-28、L89-95 | `StateGraph` / `CompiledGraph` / `OverAllState` / `KeyStrategy` / checkpoint + `interruptBefore` / `updateState`+resume；**所有 L2 业务图与编排图都由它承载** | 每个 `*GraphConfig` 均 `new StateGraph(...).addNode(...).compile(...)`；`OrchestrationGraphConfig.java` L111-261 |
| `spring-ai-alibaba-agent-framework` 1.1.2.2 | `pom.xml` L97-103 | `ReactAgent`（推荐 L153-159、购买确认 L187、planner、summary）+ `StateAwareToolCallback`（L2GraphTool L46）+ `AgentHook` | `WealthRecommendGraphConfig.java` L153；`WealthPurchaseGraphConfig.java` L187；`L2GraphTool.java` L46 |
| 模型供应商 | **未用 Alibaba DashScope** | 模型侧走 OpenAI 兼容端点（手动 `OpenAiChatModel`） | `config/ModelConfig.java` L66-214（9 组 ChatModel/ChatClient bean）、L304（`new ObsChatModel(...)` 包装） |

**结论**：Spring AI Alibaba 在本项目承担的是**图执行内核 + Agent 封装**，不是模型接入层。

---

## 4. Spring AI 关键抽象使用矩阵

> 判别口径：「业务真的依赖」＝移除后功能不可用；「框架提供但业务没用」＝仅有依赖或 bean 存在，业务链路不经过。

| 抽象 | 用没用 | 用在哪 | 证据 | 判定 |
|---|---|---|---|---|
| **`ChatClient`** | 真用 | L0 域分类、L1 意图识别/改写、参数提取、产品解读、推荐重述、编排 planner、chat | `ModelConfig.java` L76/L93/L110/L127/L144/L173/L214 等 9 个 bean；`SubGraphRouter.java` L37；`WealthInterpretGraphConfig.java` L264；`WealthRecommendGraphConfig.java`（formatOutput 流式） | **业务真的依赖** |
| **`ChatModel`**（直接） | 真用 | 结构化参数提取（Prompt + ChatResponse 手解析）；ReactAgent 底层 | `ModelConfig.java` L66-214；`AbstractGraphConfig.callExtractModel` / `parseExtractResult`（各图 `buildExtractPrompt`/`parseExtractResult` 覆写） | **业务真的依赖** |
| **`Advisor`** | 没用 | 仅 `MemoryAutoSaveAdvisor` 条件装配 | `ModelConfig.java` L47、L311-312；`application.yml` `memory.strategy.active=explicit` → 默认不装配 | **框架提供、业务不依赖** |
| **工具回调（`ToolCallback` / `StateAwareToolCallback`）** | 真用 | 推荐（`WealthProductQueryTool`）、购买（脚本工具）、chat（`MemoryQueryTool`）、编排（`L2GraphTool` / `AskUserTool`） | `WealthRecommendGraphConfig.java` L153-159；`ChatService.java` L35/L40；`L2GraphTool.java` L46 | **业务真的依赖** |
| **结构化输出 `StructuredOutputConverter`** | **没用** | 全仓 `src/main` 无使用点；参数提取与意图解析均 Prompt + Jackson 手解析 | `AbstractGraphConfig` 的 `parseExtractResult` 系列；`SubGraphRouter.java` L149-168 | **框架提供、业务不依赖** |
| **`ChatMemory`（Spring AI 原生）** | 没用 | 记忆走自研 `MemorySessionStateStoreAdapter` + `globalSessionStore` + explicit 写入 | `MemorySessionStateStoreAdapter`（各 GraphConfig 构造注入）；`pom.xml` L127-132 `mobile-bank-memory-starter` | 原生 `ChatMemory`：**不依赖**；自研记忆：**业务依赖** |
| **`VectorStore` + 文档源（RAG）** | 真用（仅 1 个功能） | 只有产品解读 | `RagRetrievalConfiguration.java` L69/L107；`SimpleVectorStoreIndexManager.java` L52/L299；`ProductCatalogDocumentSource.java` L34/L129/L144；`WealthInterpretGraphConfig.java` L245 | **产品解读强依赖**；其余功能不用 |
| **`Observation` / Micrometer** | 真用 | 所有 ChatModel 调用 + 手写 span/scope | `ModelConfig.java` L304（`ObsChatModel` 包装）；`pom.xml` L43-52（actuator + `micrometer-registry-otlp`）+ L140-162（OTel API/appender）；`BankController.java` L104/L378-381；`GraphExecutionEngine.java` L95-102 | **业务真的依赖**（可观测是准出项） |

**一句话总结**：真正撑起业务的是 `ChatClient` + `ChatModel` + 工具回调 + Alibaba 图内核；`Advisor`、`StructuredOutputConverter`、Spring AI 原生 `ChatMemory` 是**名义上引入、业务未走**；`VectorStore` 只服务产品解读一个功能。

---

## 5. 未取证 / NOT_FOUND 清单

| 项 | 状态 | 说明 |
|---|---|---|
| 转账回执文本精确模板行号 | NOT_FOUND | 已定位在 `MockBankingService.executeTransfer` L41-110 方法体，未逐行确认拼接语句 |
| `executeTransfer` 失败分支（余额不足等）构造 | NOT_FOUND | 本段未读到显式失败构造 |
| `WealthProductQueryTool` 空结果话术 | NOT_FOUND | 未读到工具实现内显式空结果文案 |
| `AbstractGraphConfig.createInterruptCompileConfig()` 精确行号 | NOT_FOUND | 多图引用该方法生成 `interruptBefore` 集合，未取证行号 |
| `prompts/orch-planner.st` / `prompts/l1-intention.st` 内容与行号 | NOT_FOUND | 仅确认路径被引用，未读资源正文 |
| 真实模型行为 | NOT_RUN | 缺 `OJ_MODEL_KEY`；本轮无任何真模调用，所有 LLM 环节结论均来自源码结构，不是运行观测 |
| 服务端/SSE 实际帧样本 | NOT_RUN | 未起服务（按本轮边界） |

---

## 6. 第二批接口（本轮不做，仅登记）

为保证下一批可直接接续，先登记需要闭环的问题（**不在本文件展开**）：

1. OpenJiuwen 侧逐功能对照（同一 6 功能 + 编排链）。
2. 关键抽象的可移植性结论：1:1 搬 / 适配层 / 重写（含版本、依赖坐标、license、官方桥接）。
3. 可观测影响面：P05 SSE 七关联键与 `attempt_id`/`model_stream_end`、P10 61 项对照字段、P06 span scope，是否需重新冻结。
4. 分阶段方案与人时区间（先跑通 / 再形态 / 后编排），含验收判据与依赖（主线、真实模型 key）。
5. 可行性结论：用户是否可感知无差异，以及不可消除的差异与代价。

---

## 附录：本文件引用文件索引

- `src/main/java/com/mobileagent/app/controller/BankController.java`
- `src/main/java/com/mobileagent/app/router/domain/DomainRouter.java`
- `src/main/java/com/mobileagent/app/router/subgraph/SubGraphRouter.java`
- `src/main/java/com/mobileagent/app/router/subgraph/SubGraphResolver.java`
- `src/main/java/com/mobileagent/app/router/registry/SubGraphRegistry.java`
- `src/main/java/com/mobileagent/app/config/DomainServiceConfig.java`
- `src/main/java/com/mobileagent/app/config/ModelConfig.java`
- `src/main/java/com/mobileagent/app/domain/ChatService.java`
- `src/main/java/com/mobileagent/app/workflow/AccountBalanceGraphConfig.java`
- `src/main/java/com/mobileagent/app/workflow/WealthRecommendGraphConfig.java`
- `src/main/java/com/mobileagent/app/workflow/WealthInterpretGraphConfig.java`
- `src/main/java/com/mobileagent/app/workflow/WealthFilterGraphConfig.java`
- `src/main/java/com/mobileagent/app/workflow/TransferGraphConfig.java`
- `src/main/java/com/mobileagent/app/workflow/WealthPurchaseGraphConfig.java`
- `src/main/java/com/mobileagent/app/workflow/BillQueryGraphConfig.java`
- `src/main/java/com/mobileagent/app/workflow/PortfolioCompareGraphConfig.java`
- `src/main/java/com/mobileagent/app/mock/MockBankingService.java`
- `src/main/java/com/mobileagent/app/mock/ProductCatalog.java`
- `src/main/java/com/mobileagent/app/orchestration/OrchestrationGraphConfig.java`
- `src/main/java/com/mobileagent/app/orchestration/GraphRunner.java`
- `src/main/java/com/mobileagent/app/orchestration/L1InterruptScanner.java`
- `src/main/java/com/mobileagent/app/orchestration/OrchAgentConfig.java`
- `src/main/java/com/mobileagent/app/orchestration/node/StepPreparator.java`
- `src/main/java/com/mobileagent/app/orchestration/node/StepInputEnricher.java`
- `src/main/java/com/mobileagent/app/orchestration/tool/L2GraphTool.java`
- `src/main/java/com/mobileagent/app/orchestration/tool/AskUserTool.java`
- `src/main/java/com/mobileagent/app/execution/GraphExecutionEngine.java`
- `src/main/java/com/mobileagent/app/rag/config/RagRetrievalConfiguration.java`
- `src/main/java/com/mobileagent/app/rag/config/RagBusinessConfiguration.java`
- `src/main/java/com/mobileagent/app/rag/adapter/SimpleVectorStoreIndexManager.java`
- `src/main/java/com/mobileagent/app/rag/adapter/ProductCatalogDocumentSource.java`
- `src/main/java/com/mobileagent/app/rag/adapter/ProductCatalogRagKnowledgeService.java`
- `src/main/resources/application.yml`
- `skills/wealth/domain/wealth-recommend/SKILL.md`
- `skills/wealth/FUND_PURCHASE/confirmation/SKILL.md`
- `scripts/wealth/FUND_PURCHASE/fund_purchase.py`
- `pom.xml`
