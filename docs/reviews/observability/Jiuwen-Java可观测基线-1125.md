# Jiuwen Java 可观测基线（2026-11-25）

阶段二首轮基线已完成，完整可观测验收仍为 PARTIAL。按注册银行系统 `mobile-bank-jiuwen-java` 记录。余额与模拟转账使用冻结 JAR `FEBF4ACE…`，数据来自各自验收目录的隔离账户库副本。同一物理业务库、产品源和 RAG 的两栈核验见[阶段一对照](E:/worktree/1101/business-parity-1125/shared/阶段一-四业务对照-1125.md)。后续两项财富场景沿用现役 Spring 的共享候选库及 RAG。

| 场景 | 手机结果 | Trace / 会话 | 日志 | 指标 | 动态路径 / 实际模型 |
| --- | --- | --- | --- | --- | --- |
| 账户查询 | 返回可用余额 CNY 85,300.50 | 同轮 12 个 Span、1 个会话轮次，根会话的 Trace 字段缺来源 | 同轮 1 条 INFO，响应码未提供 | RUN-005/011/012 有五分钟桶聚合。RUN-001/002/003、REL-016 查询不可用 | 6 个已观测节点，未执行分支未知，执行列表完整性未证。同轮 2 个 Chat Span 记录实际响应模型和 Token |
| 模拟转账 | Tom / CNY 1.00，手机仅一次确认，工具 attempt=1，回执 TR-DEMO-0001 | 回放第 4 轮链接同一 Trace，7 个 Span，端到端 547 ms | 同轮 1 条 INFO，系统、producer、会话、turn、Trace 匹配 | 近一小时内 RUN-001/002/003/004/005/011/012、REL-016 查询不可用，无法归到本轮 | 5 个已观测节点，未走分支未知，遥测完整性未证。确认分支直调模拟工具，实际模型为 NOT_EVALUATED |
| 理财推荐 | 11-26 01:35 SGT，手机显示稳利宝稳健版 WLB-WJ、中低风险。[手机截图](../../../tmp/test/agent3-wealth-recommendation-20261125-2110/mobile-ui-wide.png) · [浏览器回执](../../../tmp/test/agent3-wealth-recommendation-20261125-2110/ui-result-receipt.json) | 银行会话第 2 轮 COMPLETED / SENT，Trace `69e0941eda812f35ba405eca4928b2d1`。平台认证后同轮命中 1 个会话轮、17 个 Span。[回放截图](../../../tmp/test/agent3-wealth-r4-screenshots-20261126/recommendation-detail-sae8e3eb0227b.png) | 同 Trace 1 条 | RUN-004/005/011/012 有 5 分钟 SQL 回退桶，标记 STALE。RUN-001/002/003/006、AGT-001、REL-016 查询不可用 | 推荐主图和商品目录子图分别记录 6 和 4 个执行节点。两个 Chat Span 的响应模型均为 `sensenova-6.8-flash-lite`，保留 prompt/completion/total Token 属性。[推荐主图](../../../tmp/test/agent3-wealth-r4-screenshots-20261126/trace-run-recommendation-69e0941eda812f35ba405eca4928b2d1-main.png) · [选中目录子图](../../../tmp/test/agent3-wealth-r4-screenshots-20261126/trace-run-recommendation-bank.wealth.catalog.v1-subgraph.png)。选中子图后右侧显示目录运行，左侧画布仍保留推荐主图，目录节点与边未展开。[启动回执](../../../tmp/test/agent3-wealth-recommendation-20261125-2110/startup.json) |
| 理财解读 | 11-26 02:08 SGT，手机显示基金 519066 与 `demo-product-catalog-v1 · product:519066 · demo-catalog-2026-11-25-v1`。[手机截图](../../../tmp/test/agent3-wealth-interpret-20261126-0205/mobile-ui-interpret-final.png) · [浏览器回执](../../../tmp/test/agent3-wealth-interpret-20261126-0205/ui-result-receipt.json) | 同轮会话 1 轮、Trace `aec718ffc9befc25cb35ae897716c16b` 11 个 Span。[回放截图](../../../tmp/test/agent3-wealth-r4-screenshots-20261126/interpretation-sa455166867a7.png) | 同 Trace 1 条 | RUN-004/005/011/012 有 5 分钟 SQL 回退桶，标记 STALE。RUN-001/002/003/006、AGT-001、REL-016 查询不可用 | 解读图发布 5 个执行节点。两个 Chat Span 的响应模型均为 `sensenova-6.8-flash-lite`，保留 prompt/completion/total Token 属性。[解读执行图](../../../tmp/test/agent3-wealth-r4-screenshots-20261126/trace-run-interpretation-aec718ffc9befc25cb35ae897716c16b.png)，未执行分支显示未知。[财富两案平台回执](../../../tmp/test/agent3-wealth-recommendation-20261125-2110/platform-readonly-a1.json) |

财富两案的时间桶分别按 01:30–01:40、02:05–02:15 SGT 查询。历史聚合有 4 和 8 条，两者均为时段证据。Chat Span 的响应模型与 Token 字段可按该 Trace 识别。[模型与指标查询回执](../../../tmp/test/agent3-wealth-recommendation-20261125-2110/platform-wealth-metric-probe-a1.json)

## 同轮模型 Token 用量

以下按每条 Trace 的两个 GenAI Chat Span 汇总，响应模型均为 `sensenova-6.8-flash-lite`。对应的五分钟指标桶仍按时段统计。[原始字段回读](../../../tmp/test/agent3-wealth-recommendation-20261125-2110/platform-four-case-model-usage-a1.json)

| 场景 | 输入 Token | 输出 Token | 合计 Token |
| --- | ---: | ---: | ---: |
| 账户查询 | 1,735 | 163 | 1,898 |
| 理财推荐 | 1,846 | 280 | 2,126 |
| 理财解读 | 1,853 | 289 | 2,142 |

模拟转账确认轮未见 GenAI Chat Span，用量保留未评估。财富两案的会话回放目前仍显示 Token `NOT_RECEIVED` 和结构化业务结果 `NO_EXTENSION`。回放正文及到同轮 Trace 的入口均已显示。

## 理财推荐入口

中文首页快捷问「看看有什么理财产品」命中确定的推荐预路由。英文首页快捷问不会由该规则归类，注册模式仍可把它交给模型路由，实际英文结果待浏览器验证。首笔沿用阶段一已验的中文快捷问和实际点击路径，运行就绪条件见总表。[预路由](../../../demo/mobile-bank-jiuwen-java/adapter/workflow-bank/src/main/java/com/bankdemo/jiuwen/workflow/WorkflowBankChatController.java#L1576)

## 原件与截图

- **账户查询**（15:18 SGT），session `s668343192f33`，Trace `3258f8cfd8db2e268314abb2939288fa`。现役指标页的模型耗时和 Token 聚合没有同轮 session / Trace 标记。[平台回执](../../../tmp/test/agent2-r4-balance-observe-20261125/same-run-observation.json) · [会话](../../../output/playwright/a4-platform-graph-20261125/real-session-s668343192f33.png) · [Trace](../../../output/playwright/a4-platform-graph-20261125/real-trace-3258f8cfd8db2e268314abb2939288fa.png) · [动态路径](../../../output/playwright/a4-platform-graph-20261125/real-graph-run-wfrun-2a7fd87a.png) · [日志](../../../output/playwright/a4-platform-graph-20261125/real-logs-s668343192f33.png) · [指标](../../../output/playwright/a4-platform-graph-20261125/real-metrics-run011-6h.png)。
- **模拟转账**（19:11 SGT），session `s59b495b24827`，Trace `bec8fa21905281a46ee6a9494119d030`。Collector 确认了批次接收。会话回放中 Token 为 NOT_RECEIVED，归档未保存 OTLP 原始请求字节。[银行回执](../../../tmp/test/agent3-transfer-r4-20261125-1605/transfer-e2e-receipt-20261125.json) · [手机截图](../../../tmp/test/agent3-transfer-r4-20261125-1605/transfer-result-after-confirm.png) · [会话](../../../output/playwright/a4-platform-graph-20261125/real-transfer-session-final-turn-s59b495b24827.png) · [Trace](../../../output/playwright/a4-platform-graph-20261125/real-transfer-trace-waterfall-bec8fa.png) · [动态路径](../../../output/playwright/a4-platform-graph-20261125/real-transfer-graph-wfrun-850027a8.png) · [日志](../../../output/playwright/a4-platform-graph-20261125/real-transfer-logs-turn-12b67253.png) · [指标](../../../output/playwright/a4-platform-graph-20261125/real-transfer-metrics-overview-1h.png)。
