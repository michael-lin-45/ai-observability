# Spring AI 手机银行 · 业务实现要点摘要（2026-11-07）

## 0. 用途与边界

- **用途**：供接手人不用读完整移植方案，即可理解 Spring AI 侧每个功能的入口、决策路径、数据来源、输出模板位置与兜底行为。
- **代码根**：`d:\GitHub\worktrees\mobile-ai-bank-demo-observation-1102\src\main\java\com\mobileagent\app`；配置 `src\main\resources\application.yml`。
- **证据边界**：只做静态源码阅读与行号核对。**未起 8080、未跑 UI、未跑真实模型轮、未跑 E2E**；运行态结论一律 NOT_RUN。
- **行号标记**：`[核对]` ＝ 本次直接读文件或 grep 命中；`[前段]` ＝ 同一工作前段核对、本次未重读；`[推断]` ＝ 未逐行核对，单独列在 §11。

**一句话总览**：Spring AI 的“好看”来自**确定性方法预格式化中文文本 + LLM 自由文本流 + 前端 `richParse` 解析**，不是后端下发卡片结构。确定性功能（余额/账单/筛选/转账）模板稳定；LLM 功能（推荐/解读正常路径）文本由模型生成，不稳定；购买是编排式多轮链路。

---

## 1. 账户总览（余额 / 持仓 / 近3个月收支）

**入口**：意图 `BILL_ACCOUNT_QUERY`（domain `BILL`，graph-bean `accountBalanceGraph`）`[前段]`。L0 域路由 → L1 意图路由 → L2 子图 → `BankingPort/MockBankingService.accountBalanceQuery()`。

**决策路径**：纯确定性，无 LLM、无工具循环；子图节点直接调用 mock 方法并返回 `AccountBalanceResult.text`。

**数据来源** `[核对]` `MockBankingService.java:330-393`：
- 演示默认值：总资产 `328650.00`、可用余额 `78650.00`、冻结/持仓 `250000.00`；持仓分项股票 `85000.00`、理财 `120000.00`、基金 `35000.00`、保险 `10000.00`。
- 近3个月：收入 `15000.00 / 15000.00 / 15200.00`，支出 `8560.00 / 9230.00 / 7890.00`。
- P10 接缝 `:336-340`：开关打开时**只替换总资产/可用余额**为夹具值；持仓分项与收支保持演示默认（方法注释明确“不据此宣称全量数据一致”）。

**输出模板位置** `[核对]` `MockBankingService.java:358-383`：
- 标题 `您的账户综合信息：`
- 分节 `【账户余额】`、`【持仓明细】`、`【近3个月应收情况】`
- 金额统一 `BigDecimal` 默认两位小数 + `元`；月份 `yyyy年MM月`；储蓄率一位小数 + `%`。
- 结构化摘要另存 `:385-388`。

**兜底**：无。始终返回 `success=true`；即使 P10 夹具加载失败也回退演示默认值。

**已知接缝**：P10 开启后会出现“总资产=夹具值、持仓分项=演示值”的混合口径；若要求文本也完全同源，需把分项一并接夹具，本轮未做。

---

## 2. 账单查询（收支流水）

**入口** `[前段]`：意图 `BILL_QUERY`（domain `BILL`，graph-bean `billQueryGraph`）→ `MockBankingService.queryBill()`。

**决策路径**：确定性。按 `timePeriod` 选择周期文案，按 `expenseType`（支出/收入/收支/其他）分支生成固定流水；无 LLM。

**数据来源** `[核对]` `MockBankingService.java:53-108`：
- 默认支出：餐饮 `356.50`、交通 `128.00`、购物 `899.00`、水电费 `245.30`。
- 收入：工资 `15000.00`、理财收益 `86.50`。
- 其他类型：单条 `200.00`。

**输出模板位置** `[核对]` `:98-106`：首行 `{period}的账单明细({类型})：`；每条 `- {类型}: {金额}元 (MM月dd日)`；末行 `合计: {总额}元`。

**兜底**：无空态文案；未知类型按单条 `200.00` 输出，不报错。

---

## 3. 理财筛选（产品列表）

**入口** `[前段]`：意图 `WEALTH_FILTER`（domain `WEALTH`，graph-bean `wealthFilterGraph`）→ `MockBankingService.wealthFilter()`。

**决策路径** `[核对]` `:116-219`：确定性。先 `normalizeRiskLevel()`（激进/保守/默认稳健），再按“产品类型 × 投资方向”双层 `switch` 拼接产品行；无 LLM。

**数据来源**：
- P10 夹具模式 `:130-142`：产品来自 `P10FixtureDataset.products()`，每行 5 字段：`名称 / 年化收益X% / 风险R2 / 起购金额元 / 币种`。
- 非 P10 模式 `:144-216`：硬编码约 30 条产品行，每行 3–5 字段：`名称 / 年化收益X% / 风险标签 / 投资方向 / 期限`。

**输出模板位置** `[核对]` `:120-128`（标题）、`:134-138`（P10 行）、`:148-216`（硬编码行）、`:216`（温馨提示）。

**兜底**：无明确空态；某些“类型×方向”组合会只输出标题 + 温馨提示。P10 模式与非 P10 模式的字段数不同，**UI 产品卡解析只认以“风险标签, 期限”结尾的 3 字段行**，P10 模式行（含起购/币种）不满足该规则，这是一个待决策的文本契约冲突。

---

## 4. 理财推荐（个性化配置）

**入口** `[前段]`：意图 `WEALTH_RECOMMEND`（domain `WEALTH`，graph-bean `wealthRecommendGraph`，`streamable: true`）。

**决策路径** `[核对]` `WealthRecommendGraphConfig.java:142-206`：
`START → extractParams（LLM 提参）→ paramRouter → 缺参则 askNode（interruptBefore）→ prepareRecommendInput → recommendAgent（ReactAgent）→ formatOutput（流式重述）→ END`。
- 参数定义来自 `skills/wealth/domain/wealth-recommend/SKILL.md`（`:58-99`）。
- `recommendAgent` 挂 `WealthProductQueryTool`（`:153-159`），工具再查 `MockBankingService.wealthFilter`。

**数据来源**：产品事实来自 `wealthFilter` 硬编码/P10 夹具；推荐文案由 LLM 生成，**没有固定模板**。

**输出模板位置** `[核对]` `:247-255`（输入提示词）、`:263-280`（`formatOutputNode` 用 `recommendChatClient.stream()` 流式输出模型文本）。

**兜底**：`recommend_result` 为空时输出固定句 `"推荐生成完成"`（`:273`）；LLM 异常时按流式错误链路返回，未见确定性推荐文案兜底。**因此推荐文本不可作为两栈逐字契约，只能约束“产品行格式”与卡片解析。**

---

## 5. 产品解读

**入口** `[前段]`：意图 `WEALTH_INTERPRET`（domain `WEALTH`，graph-bean `wealthInterpretGraph`，`streamable: true`）。

**决策路径**：
- 正常路径：提参产品名 → `WealthInterpretGraphConfig.executeWealthInterpretNode` 走 LLM 流式输出，配合内存 RAG（`rag.index-name: demo-product-catalog-v1`、`candidate-k: 8`、`top-k: 3`）`[推断]`。
- 降级路径：LLM 失败 → `MockBankingService.wealthInterpret()` 确定性模板。

**数据来源** `[核对]` `MockBankingService.java:244-271`：`ProductCatalog.find(productName)` 精确/归一命中后输出真实字段；未命中走通用模板。`suitableInvestor` 由风险等级 + 期限生成（`:275-283`）。

**输出模板位置** `[核对]` `:246-269`：标题 `【{产品名} 产品解读】`；9 字段（产品代码/产品类型/风险等级/年化收益率/投资期限/起购金额/申购费率/底层资产/适合人群）；结尾温馨提示。

**兜底** `[核对]` `:259-267`：未命中输出**通用规格模板**（`产品类型: 综合理财`、`风险等级: R2(中低风险)`、`年化收益率: 3.0%~4.5%`、`起购金额: 1万元` 等），不是“未找到”文案。**这与“活钱A ETF 负向用例应走纯兜底”的约定不一致，是两栈对齐时必须处理的差异。**

---

## 6. 理财购买（编排式，Spring AI 已支持）

**入口** `[前段]`：意图 `WEALTH_PURCHASE`（domain `WEALTH`，graph-bean `wealthPurchaseGraph`）；`application.yml:210-217` 注册 description「购买理财产品」、scope 买/购买/申购/买入/认购。`DomainServiceConfig.java:125` 有对应 `IntentInfo`。

**决策路径** `[核对]`：
`routing.intents → PlannerAgent 生成单步 plan（stepId=s-0, intent=WEALTH_PURCHASE）→ StepPreparator 注入步骤边界 + L1 上下文 → wealth_agent 只调 wealth_purchase L2 工具 → WealthPurchaseGraphConfig 子图 → 确认节点 interruptBefore → SSE INTERRUPTED + question → 用户完整复述三要素 → confirmationSkill 校验 → auth → submit → orderStatus → 回执`。

关键落点：
- 步骤边界：`StepInputEnricher.java:422-429` `[核对]`「只调用与意图匹配的工具…完成本步骤任务后立即输出结果，不要继续追问或执行额外操作」。
- plan stepId：`PlanParser.java:106-107` `[核对]` `"s-" + step.getIndex()`。
- L1 合并：`GraphRunner.java:68-80` `[核对]`、`L1InterruptScanner.java:41-105` `[核对]`、`application.yml:457` `[核对]`。
- 工具选择：`OrchAgentConfig.java:253` `[前段]` `firstIntent.getName().toLowerCase()`；`StepPreparator.java:152` `[前段]` 注释 `WEALTH_PURCHASE → wealth_purchase`。
- 中断帧：`GraphExecutionEngine.java:399-409 / 476-491` `[核对]`、`StreamChunk.java:107-108` `[核对]`、`ChunkType.java:20` `[核对]`；`WealthPurchaseGraphConfig.java:920-936` `[核对]` 生成确认问题，`:1034-1038` `[核对]` `interruptBefore`。
- 复述校验：`WealthPurchaseGraphConfig.java:709-726` `[核对]` 三要素值完全匹配；`:916-918` `[核对]` PASS/NEED_CONFIRM；`:344-348` `[前段]` GATE_DOUBLE_CHECK。
- 提交与回执：`:228-235` `[核对]` auth/submit/orderStatus/formatResult；`:844-884` `[核对]` 回执文本；`:876-881` `[核对]` `WEALTH_PURCHASE: ... orderId=... status=...`；`:368-369` `[前段]` 绑定子图。

**数据来源**：产品/金额/账户来自会话槽位与用户输入；账户来自 `list_accounts` 返回的账户标签（如“尾号****1234 储蓄卡”）；执行动作序列来自 `scripts/wealth/FUND_PURCHASE/fund_purchase.py` `[前段]`（`get_prerequisites → resolve_fund → eligibility_batch → list_accounts → assembly_build → perform_auth → submit → get_order_status`）；办理结果由 `MockBankingService.wealthPurchase()` `[前段]` 模拟。

**输出模板位置**：确认问题 `WealthPurchaseGraphConfig.java:920-936` `[核对]`；回执 `:844-884` `[核对]`（基金名称/购买金额/扣款账户/申购费率/申购费/订单编号/订单状态 + T+1）。

**兜底**：缺产品名/金额/账户 → 对应 `askNode`；基金解析 NONE → `askFundNameRetry`；风险门未过 → 风险评估/拒绝；失败 → `fail_node → END`。确认不通过不提交，继续 `INTERRUPTED` 重问。

---

## 7. 转账

**入口** `[前段]`：意图 `TRANSFER`（domain `TRANSFER`，graph-bean `transferGraph`，`is-write-op: true`）→ `MockBankingService.executeTransfer()`。子图的提参/确认节点本轮未逐行核对 `[推断]`。

**决策路径**：L2 子图负责参数提取与确认，最终确定性调用 mock 方法；无 LLM 生成回执。

**数据来源** `[核对]` `MockBankingService.java:41-47`：收款人/金额/用途来自用户输入；流水号 `TXN` + `System.currentTimeMillis() % 1000000`。

**输出模板位置** `[核对]` `:44-47`：`转账成功！已向{收款人}转账{金额}元。` +（用途非空时）`用途：{用途}。` + `交易流水号：{txnId}`。

**兜底**：无；始终返回 `success=true`。金额未 `setScale(2)` 时按传入 `BigDecimal` 原样输出。

---

## 8. 闲聊 / 天气 / 转人工

**入口** `[核对]` `ChatService.java:49-102`（L1 `CHAT`，无 ContextRouter/SubGraphRouter）：
- 转人工：`HandoffKeyword.matches()` 命中 → 固定 `HANDSHAKE_REPLY`（`HandoffKeyword.java:12-16` `[核对]`）。
- 天气：输入含“天气/气温” → 固定“暂时无法提供天气查询服务…”（`ChatService.java:61-66` `[核对]`）。
- 其他：LLM 闲聊 + `MemoryQueryTool` + 历史；异常 → `聊天服务暂时不可用，请稍后重试`（`:99-100` `[核对]`）。

**输出模板位置**：上述固定文案；LLM 闲聊无固定模板。**兜底**：转人工/天气均 `withOutcome("fallback","DEPENDENCY_UNAVAILABLE")`；LLM 异常 `withOutcome("error","UPSTREAM_ERROR")`。

---

## 9. 编排层（跨功能）

**入口** `[核对/前段]`：`/api/chat` → L0 `DomainRouter` → `startOrchestration` → `PlannerAgent`；`routing.intents` 是意图/工具的唯一真相源（`OrchAgentConfig.java:100-146` `[前段]`）。

**决策路径**：L0 域路由 → L1 上下文/改写 → Planner 产出 `orch_plan`（steps）→ `StepPreparator` 解析/注入 → 域 Agent 选择 L2 工具 → `L2GraphTool` 执行子图；子图可 `interruptBefore` 回 `INTERRUPTED`，续轮 resume。

**关键点**：
- `PlanParser.java:106-107` `[核对]`：stepId 固定 `s-{index}`。
- `StepInputEnricher.java:422-429` `[核对]`：每步固定注入步骤边界。
- `GraphRunner.java:68-80` `[核对]`：L1 中断上下文注入 Planner。
- `GraphExecutionEngine.java:399-409 / 476-491` `[核对]`：中断 → `StreamChunk.interrupted`。

**兜底**：L0 未命中/超出范围 → `ChatService`；Planner 失败/空 plan → 结束或聊天兜底 `[推断]`；子图失败 → 错误/追问节点。

---

## 10. P10 接缝（只影响证据口径，不改变 UI 主路径）

- 开关：`P10FixtureDataset.load(p10FixtureEnabled, p10FixtureDatasetPath)` `[核对]` `MockBankingService.java:34-36`；默认关闭。
- 账户：只替换总资产/可用余额（`:336-340`），分项不替换。
- 产品筛选：P10 模式输出 5 字段行（含起购/币种），非 P10 模式 3–5 字段行；两种文本形态不同。
- 结论：P10 夹具不是“全字段同源”，文本契约不能假设所有展示字段都来自夹具。

---

## 11. 行号可信度清单

### 11.1 已核对（本次直接读文件或 grep 命中）

- `application.yml:416-459`（`wealth_agent`）；`:423`（`wealth_purchase`）；`:438`（交易类直接调 L2）；`:457`（L1 上下文合并规则）。
- `StepInputEnricher.java:422-429`（步骤边界）。
- `PlanParser.java:106-107`（`s-{index}`）。
- `GraphRunner.java:68-80`（L1 扫描注入）。
- `L1InterruptScanner.java:41-105`（L1 摘要）。
- `GraphExecutionEngine.java:399-409`、`:476-491`（中断帧）。
- `StreamChunk.java:107-108`；`ChunkType.java:20`。
- `WealthPurchaseGraphConfig.java:61-63`、`:228-235`、`:709-726`、`:844-884`、`:876-881`、`:916-936`、`:1034-1038`。
- `MockBankingService.java:41-47`（转账）、`:53-108`（账单）、`:116-219`（筛选）、`:244-283`（解读/适合人群）、`:330-393`（账户）。
- `ChatService.java:53-66`、`:94-101`、`:109-111`；`HandoffKeyword.java:12-26`。
- `richParse.ts:461-493`（回执卡）、`:507-597`（确认卡）。
- P10 合同 JSON 的字段分组计数（API 28 + DOM 6 + identity 12 + logs 10 + metrics 5 = 61）。

### 11.2 前段核对、本次未重读

- `DomainServiceConfig.java:125`（`WEALTH_PURCHASE` IntentInfo）。
- `application.yml:210-217`（`WEALTH_PURCHASE` 意图注册）。
- `OrchAgentConfig.java:100-146`、`:253`（PlannerAgent 与工具名推导）。
- `StepPreparator.java:134-165`、`:152`（rewrittenInput/enrichment/工具名注释）。
- `WealthPurchaseGraphConfig.java:186-191`、`:344-348`、`:368-369`、`:920-936` 的部分节点连接。
- `MockBankingService.wealthPurchase()`（购买模拟）与 `scripts/wealth/FUND_PURCHASE/fund_purchase.py` 动作序列。
- `gateway.py:222-267`、`:357`（INTERRUPTED/DISAMBIGUATION 翻译）。
- `upstream/.../README.md:17-21`（18200/18204 端口）。
- `run-jiuwen-native-window.py:456-464`、`run-p05-sse-window.ps1:859-862`（窗口链路）。

### 11.3 推断（未逐行核对，需复核后再引用）

- `BILL_ACCOUNT_QUERY` / `BILL_QUERY` / `WEALTH_FILTER` / `WEALTH_RECOMMEND` / `WEALTH_INTERPRET` / `TRANSFER` 的完整 graph-bean 节点连接与子图内部节点顺序（只核对了 bean 名/主要方法，未逐个节点读）。
- `WealthInterpretGraphConfig.executeWealthInterpretNode` 的 RAG 调用细节与流式重述实现。
- `transferGraph` 的提参/确认节点，以及转账是否也走 `interruptBefore`。
- `ChatService` 之外的 L0 兜底/空 plan 行为。
- 本摘要中的工作量估算（不在本摘要范围）。
- 任何运行态结论（购买多轮、推荐文本、P10 双栈实测）均为 **NOT_RUN**。

---

## 12. 交接结论

- 可稳定复用的确定性文本：账户总览、账单、筛选（非 P10 模式）、转账、产品解读降级模板、购买确认/回执模板。
- 不稳定、不能逐字契约的：理财推荐正文、产品解读正常 LLM 路径、闲聊。
- 需要先决策再移植的两处文本冲突：① P10 模式产品行 5 字段 vs UI 解析 3 字段；② 未知产品降级通用模板 vs 负向用例纯兜底。
- 购买链路证据链完整，可据此移植到 OpenJiuwen；本摘要不改产品代码、不起服务。
