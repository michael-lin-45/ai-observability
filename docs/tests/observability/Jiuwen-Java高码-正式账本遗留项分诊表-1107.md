# Jiuwen Java 高码 · 正式账本遗留项分诊表（1107）

日期：2026-11-07（Asia/Shanghai）。worktree `d:\GitHub\worktrees\mobile-ai-bank-demo-observation-1102`，分支 `codex/jiuwen-closure70-1103`，HEAD `ecdf2a5`（工作树含他人未提交改动，未冻结候选）。

## 口径与复算

- 正式账本本体：[Jiuwen高码银行业务验收载体-测试用例-1014.md](file:///d:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102/docs/tests/observability/Jiuwen高码银行业务验收载体-测试用例-1014.md)。
- 复算命令与退出状态：`python -X utf8 test/observability/jiuwen_bank_case_ledger_count.py "docs/tests/observability/Jiuwen高码银行业务验收载体-测试用例-1014.md" --expect-total 94` → **exit 0**，输出 `用例 94 条 = PASS 85 / FAIL 2 / NOT_RUN 6 / SKIP 1`，FAIL=`SCT-05、SCT-06`，SKIP=`SCT-07`。
- 本表只覆盖上述 9 个未通过/未执行项 + `AGT-020`（WAITING_SOURCE）。**核心四场景的分母不并入 94 案**，两者分开记；本表不重跑任何已 PASS 项。
- 本次只读归档证据，未修改任何已归档原件；未启动服务、未占端口、未碰共享 Redis `6379`、未碰用户 `.m2`、未提交 commit。
- 四选一未覆盖的既定 SKIP 单列（SCT-07），不强行归类。

## 分诊表

| 编号 | 名称 | 当前状态 | 定性 | 处置 | 证据路径 |
| --- | --- | --- | --- | --- | --- |
| SCT-05 | 风控拒办 | FAIL（P0） | 缺外部来源 | 维持 FAIL。缺上游业务级结构化拒办码/等价拒办标记及可回写回执；不得由适配层用话术猜造。 | 账本 [L151](file:///d:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102/docs/tests/observability/Jiuwen高码银行业务验收载体-测试用例-1014.md#L151-L151)；79 §13-P-54；历史原件 `tmp/debug/mx-refuse2.json`（**当前缺失**）；`demo/mobile-bank-jiuwen-java/VENDOR.md` §0 |
| SCT-06 | HITL 人工确认/取消 | FAIL（P0） | 缺外部来源 | 维持 FAIL。确认腿已成立；取消腿缺上游 `CANCELLED` 或等价业务级结构化标记，`SESSION_CANCELLED` 只表示流被读断，不可挪用。 | 账本 [L152](file:///d:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102/docs/tests/observability/Jiuwen高码银行业务验收载体-测试用例-1014.md#L152-L152)；79 §13-P-54/P-79/P-92；历史原件 `tmp/debug/mx-refuse2.json`、`tmp/debug/read11.txt`（**当前缺失**）；VENDOR §0 |
| EVT-10 | adapter span 增量恒 0 | NOT_RUN（P0） | 需开窗/占端口 | 判据不变，登记「待资源窗口」。oracle v2 已修（`76ff19e`，2026-10-30）并离线复验 16/16；剩余缺 SDK 端逐 execution/attempt 源导出、manifest 先冻结、同候选五原生轮回采与逐集合对账。 | 账本 [L120](file:///d:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102/docs/tests/observability/Jiuwen高码银行业务验收载体-测试用例-1014.md#L120-L120)；[R37首批-M02与oracle修复报告-1030](file:///d:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102/docs/tests/observability/Jiuwen-Java高码-R37首批-M02与oracle修复报告-1030.md#L8-L8)（16 例 + 未完成项）；[oracle](file:///d:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102/test/observability/jiuwen_evt10_span_oracle.py)、[单测](file:///d:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102/test/observability/jiuwen_evt10_span_oracle_test.py) |
| EVT-12 | `gen_ai.*` 双 owner 冲突 | NOT_RUN（P1） | 缺外部来源 | 维持 NOT_RUN。缺一次真实模型调用产出的 `gen_ai.*` 样本（真实端点/凭据，进程环境缺 `OJ_MODEL_KEY` 时抓不到）；注入模型不替代真模。 | 账本 [L122](file:///d:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102/docs/tests/observability/Jiuwen高码银行业务验收载体-测试用例-1014.md#L122-L122)；79 §5.2–5.3；实现存在但仅组件层：[NativeModelObservationBinding.java](file:///d:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102/demo/mobile-bank-jiuwen-java/adapter/business-result/src/main/java/com/bankdemo/jiuwen/result/meter/NativeModelObservationBinding.java)、[BankModelObservationTruthTest.java](file:///d:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102/observability/backend/src/test/java/com/observability/metrics/BankModelObservationTruthTest.java) |
| SCT-03 | 工具调用成功（余额查询走工具） | NOT_RUN（P0） | 缺外部来源 | 维持 NOT_RUN。缺上游业务码/回执回写能力（79 P-52 记录“无业务码可回写”）与支持 tool-call 的真实模型 + 8 工具实跑；计数子门依赖 AGT-020，仍 WAITING_SOURCE。 | 账本 [L149](file:///d:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102/docs/tests/observability/Jiuwen高码银行业务验收载体-测试用例-1014.md#L149-L149)；79 §13-P-52；`docs/plans/Jiuwen-Java高码-遗留问题跟踪-1022.md:2089`；[G-M01 1031](file:///d:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102/docs/tests/observability/Jiuwen-Java高码-R37G-M01计数目录定义发布前验证报告-1031.md) |
| SCT-14 | 业务漏斗埋点 | NOT_RUN（P1） | 需开窗/占端口 | 登记「待资源窗口」。受信实现已部分落地（`BankBoundCardBoundary`/`BoundInteractionService`，P09 报告）；验证需原手机 UI + 平台 + 载体真实卡片点击与漏斗差分。完整办理子腿（P09-A01–A03）仍 BLOCKED，缺确认/取消入口（与 SCT-06 上游缺源关联）。 | 账本 [L160](file:///d:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102/docs/tests/observability/Jiuwen高码银行业务验收载体-测试用例-1014.md#L160-L160)；[P09 1104 报告](file:///d:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102/docs/tests/observability/Jiuwen-Java高码-P09可信卡与办理漏斗-实施与证据报告-1104.md#L3-L3)；`evidence/jiuwen-p09a-1104-20261104-192808/manifest.json`（在） |
| FE-11 | 两栈账户/产品数字一致 | NOT_RUN（P2） | 需开窗/占端口 | 登记「待资源窗口」。需 Spring 8080 与 Jiuwen 18502 双栈 + 原手机 UI + 同一份夹具数字分别触发账户卡/产品卡；单栈代理与前端字典就位不等于双栈同数据。 | 账本 [L194](file:///d:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102/docs/tests/observability/Jiuwen高码银行业务验收载体-测试用例-1014.md#L194-L194)；FE-02/FE-03 已 PASS 行（同文件 L185–L186） |
| CAR-11 | 整目录升级模拟 + 链路差分 | NOT_RUN（P1） | 需开窗/占端口（前置升级决策） | 登记「待资源窗口」。2026-10-24 零增量核验（`089822db` 对三 demo 子树零改）**不构成签收**，79 §8 明确“只证明文件 diff 为零不签 CAR-11”；需原生业务链 + 差分清单 + 回滚复验，且升级决策未开。 | 账本 [L66](file:///d:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102/docs/tests/observability/Jiuwen高码银行业务验收载体-测试用例-1014.md#L66-L66)；[79 §8](file:///d:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102/docs/specs/observability/design/79-Jiuwen剩余九案收口-开发详细设计-1027.md#L179-L187)；`demo/mobile-bank-jiuwen-java/VENDOR.md` §0；历史原件 `tmp/test/jiuwen-car11-20261024/parity-report.json`（**当前缺失**） |
| SCT-07 | RAG 检索 | SKIP（P1） | 既定范围（非四选一） | 保持 SKIP，不改判、不由他组代签。计划 §6 第 7 行无阶段归属，详设 §1 非目标未承诺 RAG。 | 账本 [L153](file:///d:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102/docs/tests/observability/Jiuwen高码银行业务验收载体-测试用例-1014.md#L153-L153)；79 §1 |

## AGT-020（WAITING_SOURCE）

| 项 | 内容 |
| --- | --- |
| 等的源 | ①受治理的 `tool_name` 实际采集；②完整 Meter/OTLP 单 owner 入库；③平台 `MetricQueryPort` 至原 UI 的查询/页面证据；④目录 ACTIVE 发布与激活采集。 |
| 当前是否具备 | **不具备**。目录语义已批准并完成受控分配（目标目录 97 项、版本 `2026-10-31.1`，`AGT-020` 的 `target_status=WAITING_SOURCE`），但未向 ACTIVE 库发布/激活，且原生工具源与真实模型样本未到位。 |
| 处置 | 维持 `WAITING_SOURCE`；等 P06/P07 源门齐后再讨论准入；不以“只差治理”推成全局结论，不先 ACTIVE。 |
| 证据 | [metric-implementation-evidence.tsv](file:///d:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102/tools/observability/metric-implementation-evidence.tsv#L98-L98)（`AGT-020 WAITING_SOURCE … 缺受治理tool_name、完整Meter/OTLP单owner及平台查询/UI证据`）；[G-M01 1031 报告](file:///d:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102/docs/tests/observability/Jiuwen-Java高码-R37G-M01计数目录定义发布前验证报告-1031.md#L5-L9)；[79 §5.2](file:///d:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102/docs/specs/observability/design/79-Jiuwen剩余九案收口-开发详细设计-1027.md#L133-L139) |

## 结论与待办

1. **本轮新增修复 0 项**：9 项中没有同时满足「本分支可改 + 无需开窗/外部来源」的条目；详情见 [已修项清单](file:///d:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102/docs/tests/observability/Jiuwen-Java高码-正式账本遗留项已修项清单-1107.md)。
2. 需外部来源 3 项：SCT-05、SCT-06、EVT-12（另有 SCT-03 同属缺源并依赖 AGT-020）。
3. 待资源窗口 4 项：EVT-10、SCT-14、FE-11、CAR-11。其中 CAR-11 还缺升级决策；SCT-14 的完整办理子腿受 SCT-06 同一上游缺源牵连。
4. 无「判据本身有问题」的条目。仅 EVT-10 行的备注文字停在 oracle 修复前（“oracle 仍接受串行重复…”），建议在下次复验时随实际结果更新备注，判据与状态口径不变。
5. 正式案状态不变：**94 = 85 PASS / 2 FAIL / 6 NOT_RUN / 1 SKIP**；AGT-020 保持 WAITING_SOURCE。
