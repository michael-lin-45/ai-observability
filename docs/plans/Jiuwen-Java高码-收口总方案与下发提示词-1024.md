# Jiuwen Java 高码 · 收口总方案与下发提示词（1024 晚）

> 本文是 1024 连续执行批（包B收口→包C六线→包D全建→包E实连）之后的**现行总方案与断点提示词**。所有过程记录已入看板 §11.5–§11.10k、总控 §11.15、00 索引首部/§1/§2/§6；本文不重复过程，只给可落地的剩余方案、测试用例与下发提示词。编制本文不授权施工；用户下发 §3 提示词后才构成该批指令。

## 1. 当前完整状态（一句话版）

- **包B 业务结果纵切片**：✅收口（四返修+独立审核P1-1+三树提交+验收报告-1024）。
- **包C 六线确定性腿**：✅全部落地（Meter+RUN-005映射 / THINK安全摘要含E2E第8场景 / 受信交互绑定 / FE-11双栈差分 / EVT-10五轮oracle / CAR-11零增量裁决）。
- **包D Workflow原生图**：✅Task0–8 全建（闭包四树/依赖闭包/模块网关/单一计划同构/两图真实工具/交接token/发布台账/Trace UI祖先分类/**原生手机UI真机验证通过**）+独立审核返修（P0×1当场修）。
- **包E 平台集成**：✅平台栈就绪、chat→observed→journal→publish 全链接通（真实run三节点落平台H2）、**GRF-07 真实OTLP归档+owned重启授权回读全文一致（9547字符>8192，码点完整）**。
- **正式94**：77 PASS / 3 FAIL（SCT-04/05/06）/ 13 NOT_RUN / 1 SKIP，复算 exit 0，全程零改判据。

## 2. 剩余任务与可落地方案

### 2.1 WF-04 真模多意图腿（唯一实质缺实现，下一批首项）

**现状**：真实 endpoint/key 已在主仓 `config/application-local.yml`（DashScope 兼容模式）；注入方式=环境变量 `MODEL_API_KEY`/`MODEL_API_BASE`/`MODEL_NAME`，**绝不写入报告/提交/evidence**。

**可落地方案**（新增 `WorkflowAgentHost`，workflow-bank 模块内）：
1. ReActAgent(0.1.16) 承载：注册两个**Workflow工具**（`run_balance_workflow`、`run_wealth_workflow`），工具内部 invoke `BankWorkflowPlans` 两 plan（经 observed 编译，与确定性路由同一条证据链）。
2. 真实模型：Core `ModelClient`（`apiBaseUrl`/`apiKey`/`modelName=qwen3.7-flash-2026-07-15`，备选清单见用户 1024 下发），一条真实多意图输入 → 模型两次工具调用 → 两个顶层 invoke。
3. 路由降级：模型不可用/额度尽 → 显式 `MODEL_UNAVAILABLE` 错误事件，不回落确定性路由冒充真模腿。
4. 入口：`/api/jiuwen/workflow-bank/chat` 增加 `mode=agent`（服务端固定，客户端不可选）；确定性路由保留为 `mode=deterministic`（默认，回归不受影响）。

**测试用例（全面可验证）**：
- WF-04-A 真模一次多意图（"查一下余额再推荐理财"）→ 模型真实两次工具调用、两个顶层 run（H2 `graph_run_binding` 两行、execution 各三行）；
- WF-04-B 真模单意图只调对应工具（负控：不双调）；
- WF-04-C 模型拒绝/额度尽 → MODEL_UNAVAILABLE 显式事件（不回落）；
- WF-04-D Trace 同请求两定义匹配、Replay/平台 API/DOM 四方对账（GRF-10/SCT-13 判据）；
- WF-04-E 凭据不出现在任何日志/SSE/定义（canary）。

### 2.2 GRF-01/05/10、SCT-13 正式回写（94 账本）

判据已齐（证据索引 `tmp/test/jiuwen-workflow-native-1024/five-case-evidence-index.json`）。回写前置：六 SUT 冻结 + 窗口签收批次。回写时逐案核对原判据后更新 `Jiuwen高码银行业务验收载体-测试用例-1014.md`，跑计数器 `--expect-total 94`。

### 2.3 包E尾小项（随窗口批处理）

- P1-6：publisher revision 代码回填（transport 返回 body 契约变更）+ 退避重试循环；
- 审核挂账 P2×8（会话ID缓存/网关流式/线程池/sink非空/UTF-8字节断言/死代码/连通性校验/owned预检脚本）；
- 探针行 `probe-verify` 留共享H2（已记遗留，不清理）。

### 2.4 包E-4/F 终局

六 SUT 按最终源码重建冻结（1023 审计 6/6 DIFF 归零）→ 十一案+五图原生窗口（DeepAgent 十一案已有多数真机证据，Workflow 五图按 §2.1/2.2 补真模腿）→ 包F：终局 fresh（平台新时间戳/前端全量/闭包 clean build）、独立整包审核、逐案对账表、启动/验证/回退手册。

## 3. 下发提示词（下一批，可直接复制）

```text
接续 bank-workflow-1019 闭包（platform HEAD 92d6c6a，四树干净），先读00、看板§11.10k、总控§11.15与《Jiuwen-Java高码-收口总方案与下发提示词-1024》§2，不重做已完成部分。

第一项 WF-04：按总方案§2.1实现 WorkflowAgentHost——ReActAgent(0.1.16)承载 run_balance_workflow/run_wealth_workflow 两个Workflow工具（内部invoke两plan，走observed编译同一证据链），真实模型经环境变量注入（MODEL_API_KEY/MODEL_API_BASE/MODEL_NAME，qwen3.7-flash-2026-07-15优先，额度尽按用户清单顺序切换并逐run记录），chat入口加服务端固定 mode=agent（默认deterministic不变）。测试按§2.1 WF-04-A..E 全落（含两顶层run落平台H2、Trace/Replay/API/DOM四方对账、凭据canary）。真实endpoint/key在主仓config/application-local.yml读取，绝不写入任何报告/提交/evidence。

第二项 五案回写：WF-04通过后，GRF-01/05/10、SCT-13、GRF-07 按证据索引逐案核对原判据，六SUT按最终源码重建冻结（1023审计6/6DIFF归零），跑计数器--expect-total 94后更新正式用例账本；SCT-04/05/06与SCT-07状态不变。

第三项 包E尾：P1-6 revision回填+退避循环；审核P2×8随手修。

纪律：RED→GREEN、真机UI验证（mobile-ai-bank-ui只读运行）、平台9090/8765已就绪（OBS_INGEST_SYSTEMS白名单已配）、服务18410/18411/18477在跑；重大合同/安全选择才问，其余连续推进；遗留问题实时记看板。
```

## 4. 文档同步核查结论（用户问询三点）

1. **过程记录是否都更新**：是。看板 §11.5–§11.10k 共 14 节覆盖包B收口/包C六线/包D Task0–8/包E实连与归档腿；总控 §11.15 队列已刷新；分批指令包B段已标"1024收口"；00 索引首部+§1/§2/§6 共 19 处 2026-10-24 条目。
2. **问题是否齐全、遗留是否有方案**：是。全部问题三处可溯（看板/79 §13.13/报告§8）：已闭（VS-R1..R8、审核P0/P1-1..5/P2-3、L-01..07）；挂账有明确方案与归属（WF-04=§2.1 本文件；P1-6/P2×8=包E尾；SCT-05=真实拒办源用户门；SC-06=目录治理用户门）。
3. **测试用例是否同步**：是。每条返修/新能力均先 RED 固化再 GREEN（纵切片返修增补节、WF 检查表 WF-01..16 对应测试类全部落地）；新增 WF-04 用例 WF-04-A..E 已在本文 §2.1 定义，实施时按 RED→GREEN 落地。
