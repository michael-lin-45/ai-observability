# Q2 时间/权限 Oracle 修复（2026-10-26）

> 对应复核 A126-02/A126-03 与接续提示词第 4 条。工具：`w1-verify2.py`、`probe-scope.py`、新增 `q2-oracle-offline-cases.py`。

## 1. 修了什么

### 1.1 COUNTER 时间/序列合同（`w1-verify2.py::counter_violations`）

| 缺陷（复核原话） | 修复 |
|---|---|
| `w1-verify2.py:147` 用 **set 消掉重复**，两个同时间 7 点返回空违规 | 去掉 set；保留原序与重复；同 (time,value) 重复或 DELTA 超过两点 ⇒ 违规「重复/重投污染」 |
| 7/14 任选 | 保持唯一期望 delta=7；账本给出 14 直接违规 |
| 目标 point 未精确匹配 | 必须存在 value==delta 的 point，并带可解析 timestamp |
| 投桶时间未校验（22:35 账本 vs 22:34 样本） | 新增 `query_from/query_to`：目标 point 必须落在 **(from, to]**；`==from` 判「前一桶」、`>to` 判「未来投送」 |
| DELTA/CUMULATIVE 混用 | 新增 `temporality` 参数：CUMULATIVE 走末减首差分（允许多点原始序列），DELTA 走 addRaw 累加语义 |

### 1.2 零 scope 唯一严格入口（`strict_zero_scope`）

合法仅两条：**403+403001**，或 **200+code=0+appliedSystems 严格为 []+data 无任何夹带**（递归扫描非零数值/非空数组/敏感正文，白名单仅 window/catalog/readiness 等元数据）。U0 矩阵的 overview×5 key、7 Tab×5 key、cache×5 key 全部改为走同一入口（原实现「200 且不含 B 字符串」即通过的 45 格全绿路径已移除）。

### 1.3 零适用结果不得 exit0（`probe-scope.py::finish`）

新增前置拒绝（任一命中即 return 1）：结果集为空、`applicable_cases` 为空、适用前缀未命中任何结果、筛选后零结果、**正式模式必需腿注册表为空/前缀无结果**（正式模式由 `--formal` 或 `AIC_FORMAL_SCOPE=1` 触发，不接受被测 fixture 自删腿）。

## 2. 离线反例证据（危险分支先 fake 证明）

`test/observability/ai-insight-closure/q2-oracle-offline-cases.py` — **18/18 PASS，exit 0**（结果 `tmp/test/q2-offline.json`）：

- 假 200/code500/夹 A111 ⇒ 红；200/code0 夹数值 ⇒ 红；200 缺 appliedSystems ⇒ 红
- 200/code0/空/无夹带 ⇒ 绿；403/403001 ⇒ 绿；403/错误 code ⇒ 红
- 同时间 7×2 重投 ⇒ 红（**旧 set 版本此处为绿**）；账本期望 14 ⇒ 红
- 目标 point ==from ⇒ 红；>to ⇒ 红；(from,to] ⇒ 绿
- CUMULATIVE 差分 7 ⇒ 绿、5 ⇒ 红
- 空结果/空适用集/前缀未命中/正式模式空必需集 ⇒ 全部非零

## 3. 未做（保持诚实，下轮）

- **线上复跑** w1-verify2（需 ACL 19190 夹具 + 账本时间重固定：按当前 SQL 评价 E 与覆盖窗口重新生成 22:3x 样本）与 probe-scope 正式模式实跑 —— 本轮仅离线证明变红/绿分流正确，不签线上门。
- 未来投送前校验的服务端侧（当前校验只在 verify 侧）。
- cache 元数据 schema 另定（复核要求，不并入本门）。
