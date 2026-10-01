# 验收账本 · openJiuwen 七仓专项（94 条 / 15 组）

> **本文件由 `test/observability/acceptance_ledger.py` 生成骨架，判定列由逐案执行时填写。**
>
> **判定只允许 5 个值**：`PASS` / `FAIL` / `BLOCKED` / `NOT_RUN` / `SKIP`。其中 `BLOCKED` 必须填「阻断原因」与「解除条件」；**范围内必需项不得以 `SKIP`/`BLOCKED` 冲抵 `PASS` 数**（依据：补测整改计划 §2、测试报告 §5）。
>
> 用例来源：`docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md`；**ID 不重编号**（现行基数 94 条 / 15 组）。

## 0. 逐组进度

| 组 | 条数 | PASS | FAIL | BLOCKED | NOT_RUN | SKIP | 未填 |
|---|---:|---:|---:|---:|---:|---:|---:|
| `OJ-BOM` | 6 | | | | | | 6 |
| `OJ-E2E` | 8 | | | | | | 8 |
| `OJ-IDENT` | 6 | | | | | | 6 |
| `OJ-INSIGHT` | 6 | | | | | | 6 |
| `OJ-JAVA` | 8 | | | | | | 8 |
| `OJ-LIFE` | 6 | | | | | | 6 |
| `OJ-LOG` | 6 | | | | | | 6 |
| `OJ-METRIC` | 6 | | | | | | 6 |
| `OJ-PY` | 6 | | | | | | 6 |
| `OJ-SEC` | 6 | | | | | | 6 |
| `OJ-SESSION` | 6 | | | | | | 6 |
| `OJ-SINK` | 6 | | | | | | 6 |
| `OJ-STUDIO` | 6 | | | | | | 6 |
| `OJ-TOPO` | 6 | | | | | | 6 |
| `OJ-TRACE` | 6 | | | | | | 6 |
| **合计** | **94** | | | | | | **94** |

## 1. 逐案明细

| # | 用例 ID | 组 | 优先级 | 判定 | 证据指针 | 命令/复现 | 缺陷 | 阻断原因 | 解除条件 | 复测时间 |
|---:|---|---|---|---|---|---|---|---|---|---|
| 1 | `OJ-BOM-01` | `OJ-BOM` | P0 | ⬜ |  |  |  |  |  |  |
| 2 | `OJ-BOM-02` | `OJ-BOM` | P0 | ⬜ |  |  |  |  |  |  |
| 3 | `OJ-BOM-03` | `OJ-BOM` | P0 | ⬜ |  |  |  |  |  |  |
| 4 | `OJ-BOM-04` | `OJ-BOM` | P0 | ⬜ |  |  |  |  |  |  |
| 5 | `OJ-BOM-05` | `OJ-BOM` | P1 | ⬜ |  |  |  |  |  |  |
| 6 | `OJ-BOM-06` | `OJ-BOM` | P1 | ⬜ |  |  |  |  |  |  |
| 7 | `OJ-E2E-01` | `OJ-E2E` | P0 | ⬜ |  |  |  |  |  |  |
| 8 | `OJ-E2E-02` | `OJ-E2E` | P0 | ⬜ |  |  |  |  |  |  |
| 9 | `OJ-E2E-03` | `OJ-E2E` | P0 | ⬜ |  |  |  |  |  |  |
| 10 | `OJ-E2E-04` | `OJ-E2E` | P0 | ⬜ |  |  |  |  |  |  |
| 11 | `OJ-E2E-05` | `OJ-E2E` | P1 | ⬜ |  |  |  |  |  |  |
| 12 | `OJ-E2E-06` | `OJ-E2E` | P1 | ⬜ |  |  |  |  |  |  |
| 13 | `OJ-E2E-07` | `OJ-E2E` | P0 | ⬜ |  |  |  |  |  |  |
| 14 | `OJ-E2E-08` | `OJ-E2E` | P0 | ⬜ |  |  |  |  |  |  |
| 15 | `OJ-IDENT-01` | `OJ-IDENT` | P0 | PASS | 实跑先暴露详情按裸 sessionId 再查触发 IncorrectResultSizeDataAccessException（等价 500），已改按复合身份取轮次；HTTP 级两断言：同 id 两行并存、受限账号只读到属于自己的 1 轮 | python -X utf8 test/observability/b1_multi_tenant_verification.py --base http://127.0.0.1:8099 --username e2e-admin；组件级 mvn -o -f observability/backend/pom.xml test -Dtest=SessionServiceSystemScopeTest | L-9（已修读路径；Session Bridge 写路径仍按裸 id 取行，另记） |  |  |  |
| 16 | `OJ-IDENT-02` | `OJ-IDENT` | P0 | ⬜ |  |  |  |  |  |  |
| 17 | `OJ-IDENT-03` | `OJ-IDENT` | P0 | ⬜ |  |  |  |  |  |  |
| 18 | `OJ-IDENT-04` | `OJ-IDENT` | P0 | ⬜ |  |  |  |  |  |  |
| 19 | `OJ-IDENT-05` | `OJ-IDENT` | P1 | BLOCKED |  |  | L-3 | 兼容跳转（裸 sessionId → 复合身份链接）未实现，只做了授权内择新 | 详设并实现兼容跳转策略，并补 OJ-IDENT-06 的 409 口径 |  |
| 20 | `OJ-IDENT-06` | `OJ-IDENT` | P1 | BLOCKED |  |  | L-3 | 同 id 在授权集合内多行命中时静默取最近一条（ambiguous 标志已有），未定义 409/选择策略 | 裁决 ambiguous 的对外口径（409 还是候选列表），实现并补用例 |  |
| 21 | `OJ-INSIGHT-01` | `OJ-INSIGHT` | P0 | ⬜ |  |  |  |  |  |  |
| 22 | `OJ-INSIGHT-02` | `OJ-INSIGHT` | P0 | ⬜ |  |  |  |  |  |  |
| 23 | `OJ-INSIGHT-03` | `OJ-INSIGHT` | P0 | ⬜ |  |  |  |  |  |  |
| 24 | `OJ-INSIGHT-04` | `OJ-INSIGHT` | P0 | ⬜ |  |  |  |  |  |  |
| 25 | `OJ-INSIGHT-05` | `OJ-INSIGHT` | P1 | ⬜ |  |  |  |  |  |  |
| 26 | `OJ-INSIGHT-06` | `OJ-INSIGHT` | P1 | ⬜ |  |  |  |  |  |  |
| 27 | `OJ-JAVA-01` | `OJ-JAVA` | P0 | ⬜ |  |  |  |  |  |  |
| 28 | `OJ-JAVA-02` | `OJ-JAVA` | P0 | ⬜ |  |  |  |  |  |  |
| 29 | `OJ-JAVA-03` | `OJ-JAVA` | P0 | ⬜ |  |  |  |  |  |  |
| 30 | `OJ-JAVA-04` | `OJ-JAVA` | P0 | ⬜ |  |  |  |  |  |  |
| 31 | `OJ-JAVA-05` | `OJ-JAVA` | P1 | ⬜ |  |  |  |  |  |  |
| 32 | `OJ-JAVA-06` | `OJ-JAVA` | P1 | ⬜ |  |  |  |  |  |  |
| 33 | `OJ-JAVA-07` | `OJ-JAVA` | — | ⬜ |  |  |  |  |  |  |
| 34 | `OJ-JAVA-08` | `OJ-JAVA` | P0 | ⬜ |  |  |  |  |  |  |
| 35 | `OJ-LIFE-01` | `OJ-LIFE` | P0 | ⬜ |  |  |  |  |  |  |
| 36 | `OJ-LIFE-02` | `OJ-LIFE` | P0 | ⬜ |  |  |  |  |  |  |
| 37 | `OJ-LIFE-03` | `OJ-LIFE` | P0 | ⬜ |  |  |  |  |  |  |
| 38 | `OJ-LIFE-04` | `OJ-LIFE` | P0 | ⬜ |  |  |  |  |  |  |
| 39 | `OJ-LIFE-05` | `OJ-LIFE` | P1 | ⬜ |  |  |  |  |  |  |
| 40 | `OJ-LIFE-06` | `OJ-LIFE` | P1 | ⬜ |  |  |  |  |  |  |
| 41 | `OJ-LOG-01` | `OJ-LOG` | P0 | PASS | 同库两系统均有数据：只授 credit-mall-lc 的账号 applied_systems 恰为其授权集合，0 行属于 jiuwenclaw；去掉 SQL 谓词该断言必红 | python -X utf8 test/observability/b1_multi_tenant_verification.py --base http://127.0.0.1:8099 --username e2e-admin |  |  |  |  |
| 42 | `OJ-LOG-02` | `OJ-LOG` | — | ⬜ |  |  |  |  |  |  |
| 43 | `OJ-LOG-03` | `OJ-LOG` | P0 | ⬜ |  |  |  |  |  |  |
| 44 | `OJ-LOG-04` | `OJ-LOG` | P0 | ⬜ |  |  |  |  |  |  |
| 45 | `OJ-LOG-05` | `OJ-LOG` | P1 | ⬜ |  |  |  |  |  |  |
| 46 | `OJ-LOG-06` | `OJ-LOG` | P1 | ⬜ |  |  |  |  |  |  |
| 47 | `OJ-METRIC-01` | `OJ-METRIC` | P0 | ⬜ |  |  |  |  |  |  |
| 48 | `OJ-METRIC-02` | `OJ-METRIC` | P0 | ⬜ |  |  |  |  |  |  |
| 49 | `OJ-METRIC-03` | `OJ-METRIC` | P0 | ⬜ |  |  |  |  |  |  |
| 50 | `OJ-METRIC-04` | `OJ-METRIC` | P0 | ⬜ |  |  |  |  |  |  |
| 51 | `OJ-METRIC-05` | `OJ-METRIC` | P1 | ⬜ |  |  |  |  |  |  |
| 52 | `OJ-METRIC-06` | `OJ-METRIC` | P1 | ⬜ |  |  |  |  |  |  |
| 53 | `OJ-PY-01` | `OJ-PY` | P0 | ⬜ |  |  |  |  |  |  |
| 54 | `OJ-PY-02` | `OJ-PY` | P0 | ⬜ |  |  |  |  |  |  |
| 55 | `OJ-PY-03` | `OJ-PY` | P0 | ⬜ |  |  |  |  |  |  |
| 56 | `OJ-PY-04` | `OJ-PY` | P0 | ⬜ |  |  |  |  |  |  |
| 57 | `OJ-PY-05` | `OJ-PY` | P1 | ⬜ |  |  |  |  |  |  |
| 58 | `OJ-PY-06` | `OJ-PY` | P1 | ⬜ |  |  |  |  |  |  |
| 59 | `OJ-SEC-01` | `OJ-SEC` | P0 | ⬜ |  |  |  |  |  |  |
| 60 | `OJ-SEC-02` | `OJ-SEC` | P0 | ⬜ |  |  |  |  |  |  |
| 61 | `OJ-SEC-03` | `OJ-SEC` | P0 | ⬜ |  |  |  |  |  |  |
| 62 | `OJ-SEC-04` | `OJ-SEC` | P0 | ⬜ |  |  |  |  |  |  |
| 63 | `OJ-SEC-05` | `OJ-SEC` | P1 | ⬜ |  |  |  |  |  |  |
| 64 | `OJ-SEC-06` | `OJ-SEC` | P1 | ⬜ |  |  |  |  |  |  |
| 65 | `OJ-SESSION-01` | `OJ-SESSION` | P0 | ⬜ |  |  |  |  |  |  |
| 66 | `OJ-SESSION-02` | `OJ-SESSION` | P0 | ⬜ |  |  |  |  |  |  |
| 67 | `OJ-SESSION-03` | `OJ-SESSION` | P0 | ⬜ |  |  |  |  |  |  |
| 68 | `OJ-SESSION-04` | `OJ-SESSION` | P0 | ⬜ |  |  |  |  |  |  |
| 69 | `OJ-SESSION-05` | `OJ-SESSION` | P1 | ⬜ |  |  |  |  |  |  |
| 70 | `OJ-SESSION-06` | `OJ-SESSION` | P1 | ⬜ |  |  |  |  |  |  |
| 71 | `OJ-SINK-01` | `OJ-SINK` | P0 | ⬜ |  |  |  |  |  |  |
| 72 | `OJ-SINK-02` | `OJ-SINK` | P0 | ⬜ |  |  |  |  |  |  |
| 73 | `OJ-SINK-03` | `OJ-SINK` | P0 | ⬜ |  |  |  |  |  |  |
| 74 | `OJ-SINK-04` | `OJ-SINK` | P0 | ⬜ |  |  |  |  |  |  |
| 75 | `OJ-SINK-05` | `OJ-SINK` | P1 | ⬜ |  |  |  |  |  |  |
| 76 | `OJ-SINK-06` | `OJ-SINK` | P1 | ⬜ |  |  |  |  |  |  |
| 77 | `OJ-STUDIO-01` | `OJ-STUDIO` | — | ⬜ |  |  |  |  |  |  |
| 78 | `OJ-STUDIO-02` | `OJ-STUDIO` | P0 | ⬜ |  |  |  |  |  |  |
| 79 | `OJ-STUDIO-03` | `OJ-STUDIO` | P0 | ⬜ |  |  |  |  |  |  |
| 80 | `OJ-STUDIO-04` | `OJ-STUDIO` | P0 | ⬜ |  |  |  |  |  |  |
| 81 | `OJ-STUDIO-05` | `OJ-STUDIO` | P1 | ⬜ |  |  |  |  |  |  |
| 82 | `OJ-STUDIO-06` | `OJ-STUDIO` | P1 | ⬜ |  |  |  |  |  |  |
| 83 | `OJ-TOPO-01` | `OJ-TOPO` | P0 | ⬜ |  |  |  |  |  |  |
| 84 | `OJ-TOPO-02` | `OJ-TOPO` | P0 | ⬜ |  |  |  |  |  |  |
| 85 | `OJ-TOPO-03` | `OJ-TOPO` | P0 | ⬜ |  |  |  |  |  |  |
| 86 | `OJ-TOPO-04` | `OJ-TOPO` | P0 | ⬜ |  |  |  |  |  |  |
| 87 | `OJ-TOPO-05` | `OJ-TOPO` | P1 | ⬜ |  |  |  |  |  |  |
| 88 | `OJ-TOPO-06` | `OJ-TOPO` | P1 | ⬜ |  |  |  |  |  |  |
| 89 | `OJ-TRACE-01` | `OJ-TRACE` | P0 | ⬜ |  |  |  |  |  |  |
| 90 | `OJ-TRACE-02` | `OJ-TRACE` | P0 | ⬜ |  |  |  |  |  |  |
| 91 | `OJ-TRACE-03` | `OJ-TRACE` | P0 | ⬜ |  |  |  |  |  |  |
| 92 | `OJ-TRACE-04` | `OJ-TRACE` | P0 | ⬜ |  |  |  |  |  |  |
| 93 | `OJ-TRACE-05` | `OJ-TRACE` | P1 | ⬜ |  |  |  |  |  |  |
| 94 | `OJ-TRACE-06` | `OJ-TRACE` | P1 | ⬜ |  |  |  |  |  |  |

