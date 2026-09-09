# 测试方案 — Trace 场景路径对照（0907）

> 依据：《12-场景代码流与运行视图对照-0907.md》、《10-整合方案》#66、《规格 v2.1 补丁》  
> 自动化：`test/observability/e2e-trace-scenario-path.spec.mjs`  
> 用例表：`docs/tests/observability/AI业务可观测测试用例增量-Trace详情v2.1-0906.md` 九轮段

## 1. 目标

动态路径图多次与代码不一致。本方案不再只抽一条续跑 trace，而是用 **转账 / 理财 / 闲聊 / 转人工** 四条真实种子，把结构树、定义底图、live 高亮与 Java 代码流 mermaid 逐项对照。

## 2. 前置（强制，缺一不可）

1. 全栈重启：`observability/scripts/restart-observability-stack.ps1`（5 组件，禁止局部重启）。  
2. 种子：`python scripts/seed/business_seed.py --ids T01,W01,C02,H01 --timeout 180 --delay 1`。  
3. 补一轮缺参转账（可选但推荐）：新 session 发送「转账1000元」，用于 SC-T-B。  
4. 健康检查：8765 / 9090 / 8080 可访问后再跑 Playwright。

旧进程上的历史 trace **不得**作为本轮结论。

0909 补充：全量 `business_seed.py` 会把账单/理财的 `extractParams` 污染进 T-*。自动化分类必须要求 `TransferGraph`/`executeTransfer`，不能只看 `extractParams`。窄种子仍是场景对照的首选前置。

## 3. 分层

| 层 | 内容 |
|---|---|
| UT | 已有 layout / cluster / 顶角回边 / LLM 去前缀（`tvdModel.test.js`） |
| E2E | 本方案四场景：对象齐全 → 连线箭头 → live occ |
| 手工 | 打开运行视图目视虚线框、skip、回放方向；对照 12 号文档 mermaid |

## 4. 每条 trace 验收顺序（失败即停）

1. **对象**：结构树 kind 与 12 号文档「结构树必有/必无」一致。  
2. **连线**：运行视图相邻图例有边；`marker-end` 沿 path `d`；菱形前向出右边、CONTINUE 进顶角。  
3. **步骤**：occ 与「本轮 live」一致，不乱跳。

## 5. 种子 → 期望

| 种子 | 用户话 | 期望场景 ID |
|---|---|---|
| T01 首轮 | 转账2000给李四 | SC-T-A（提参齐全一次完成） |
| T01 次轮 | 确认 | 又一次 TransferGraph（SC-T-A′），不是 CHAT |
| 自定义 | 转账1000元 | SC-T-B |
| 同 session「李白」 | 李白 | 本轮实测为 SWITCH 再提参，不是 FOLLOW |
| FOLLOW 对照 | 旧会话 100888「李白」 | SC-T-C（`8941…`） |
| W01 | 有哪些稳健型的理财产品？ | SC-W |
| C02 | 你好呀，今天天气真不错 | SC-C |
| H01 | 我要转人工 | SC-H（本轮 L0 误判，有 SubGraphRouter、无 ChatService） |

## 6. 通过标准

- Playwright `e2e-trace-scenario-path`：SC-T / T-B / T-C / W / C / H 均通过（0907 重启+种子后）。  
- 12 号文档「实测」表已回填 traceId、occ，并嵌入 `evidence/0907-scene-paths/*.png`。  
- 发现与代码冲突：先改 12 号文档与本方案，再改产品代码。
