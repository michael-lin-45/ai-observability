# Jiuwen Java 高码 · 正式账本遗留项已修项清单（1107）

日期：2026-11-07（Asia/Shanghai）。配套分诊表：[Jiuwen-Java高码-正式账本遗留项分诊表-1107.md](file:///d:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102/docs/tests/observability/Jiuwen-Java高码-正式账本遗留项分诊表-1107.md)。

## 本轮新增修复

**0 项。**

9 个未通过/未执行项都没有同时满足「本分支可改 + 无需开窗/外部来源」：

- SCT-05、SCT-06、EVT-12 缺上游/真实模型原件；
- SCT-03 缺上游业务码回写与真实 tool-call 模型，计数子门依赖 AGT-020；
- EVT-10、SCT-14、FE-11、CAR-11 需资源窗口（CAR-11 另需升级决策）；
- SCT-07 为既定 SKIP，不改判。

未改任何判据、未改正式账本状态、未启动服务或占端口。

## 存量修复（复核确认，非本轮产生）

| 编号 | 修复项 | 提交/日期 | 修复内容 | 本轮复验 | 仍缺 |
| --- | --- | --- | --- | --- | --- |
| EVT-10 子项 R37-01 | EVT10 span oracle v2 | `76ff19e`，2026-10-30 | 缺源即拒绝；预声明执行槽；服务/采集 scope 分离；源/平台逐条集合对账；精确纳秒时间；严格 CLI。详见 [R37首批-M02与oracle修复报告-1030](file:///d:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102/docs/tests/observability/Jiuwen-Java高码-R37首批-M02与oracle修复报告-1030.md#L8-L8) | `python -X utf8 -m unittest discover -s test/observability -p "jiuwen_evt10_span_oracle_test.py" -v` → **exit 0**，`Ran 16 tests … OK`（2026-11-07） | SDK 端逐 execution/attempt 源导出、manifest 先冻结、同候选五原生轮回采；EVT-10 整案仍 NOT_RUN |

复核目标文件：[jiuwen_evt10_span_oracle.py](file:///d:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102/test/observability/jiuwen_evt10_span_oracle.py)、[jiuwen_evt10_span_oracle_test.py](file:///d:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102/test/observability/jiuwen_evt10_span_oracle_test.py)。

## 结论

- 正式案净变化 **0**：94 = 85 PASS / 2 FAIL / 6 NOT_RUN / 1 SKIP；AGT-020 保持 WAITING_SOURCE。
- 本次复验是离线单测层，不构成原生验收、不构成 EVT-10 整案签收；工作树当前含他人未提交改动，任何正式重跑需先冻结候选。
