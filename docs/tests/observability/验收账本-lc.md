# 验收账本 · LangChain 二期（140 条 / 14 组）

> **本文件由 `test/observability/acceptance_ledger.py` 生成骨架，判定列由逐案执行时填写。**
>
> **判定只允许 5 个值**：`PASS` / `FAIL` / `BLOCKED` / `NOT_RUN` / `SKIP`。其中 `BLOCKED` 必须填「阻断原因」与「解除条件」；**范围内必需项不得以 `SKIP`/`BLOCKED` 冲抵 `PASS` 数**（依据：补测整改计划 §2、测试报告 §5）。
>
> 用例来源：`docs/tests/observability/LangChain与LangGraph适配-测试用例-0922.md`；**ID 不重编号**（现行基数 140 条 / 14 组）。

## 0. 逐组进度

| 组 | 条数 | PASS | FAIL | BLOCKED | NOT_RUN | SKIP | 未填 |
|---|---:|---:|---:|---:|---:|---:|---:|
| `TC-ADM` | 8 | | | | | | 8 |
| `TC-CFG` | 10 | | | | | | 10 |
| `TC-DUAL` | 8 | | | | | | 8 |
| `TC-HIT` | 8 | | | | | | 8 |
| `TC-LOG` | 6 | | | | | | 6 |
| `TC-MAP` | 12 | | | | | | 12 |
| `TC-MET` | 15 | | | | | | 15 |
| `TC-NEG` | 8 | | | | | | 8 |
| `TC-PRF` | 6 | | | | | | 6 |
| `TC-REG` | 9 | | | | | | 9 |
| `TC-SEC` | 12 | | | | | | 12 |
| `TC-SES` | 12 | | | | | | 12 |
| `TC-TOP` | 12 | | | | | | 12 |
| `TC-TRC` | 14 | | | | | | 14 |
| **合计** | **140** | | | | | | **140** |

## 1. 逐案明细

| # | 用例 ID | 组 | 优先级 | 判定 | 证据指针 | 命令/复现 | 缺陷 | 阻断原因 | 解除条件 | 复测时间 |
|---:|---|---|---|---|---|---|---|---|---|---|
| 1 | `TC-ADM-01` | `TC-ADM` | P0 | ⬜ |  |  |  |  |  |  |
| 2 | `TC-ADM-02` | `TC-ADM` | P0 | ⬜ |  |  |  |  |  |  |
| 3 | `TC-ADM-03` | `TC-ADM` | P0 | ⬜ |  |  |  |  |  |  |
| 4 | `TC-ADM-04` | `TC-ADM` | P1 | ⬜ |  |  |  |  |  |  |
| 5 | `TC-ADM-05` | `TC-ADM` | P1 | ⬜ |  |  |  |  |  |  |
| 6 | `TC-ADM-06` | `TC-ADM` | P1 | ⬜ |  |  |  |  |  |  |
| 7 | `TC-ADM-07` | `TC-ADM` | P0 | ⬜ |  |  |  |  |  |  |
| 8 | `TC-ADM-08` | `TC-ADM` | P1 | ⬜ |  |  |  |  |  |  |
| 9 | `TC-CFG-01` | `TC-CFG` | P0 | ⬜ |  |  |  |  |  |  |
| 10 | `TC-CFG-02` | `TC-CFG` | P1 | ⬜ |  |  |  |  |  |  |
| 11 | `TC-CFG-03` | `TC-CFG` | P0 | ⬜ |  |  |  |  |  |  |
| 12 | `TC-CFG-04` | `TC-CFG` | P1 | ⬜ |  |  |  |  |  |  |
| 13 | `TC-CFG-05` | `TC-CFG` | P2 | ⬜ |  |  |  |  |  |  |
| 14 | `TC-CFG-06` | `TC-CFG` | P0 | ⬜ |  |  |  |  |  |  |
| 15 | `TC-CFG-07` | `TC-CFG` | P1 | ⬜ |  |  |  |  |  |  |
| 16 | `TC-CFG-08` | `TC-CFG` | P1 | ⬜ |  |  |  |  |  |  |
| 17 | `TC-CFG-09` | `TC-CFG` | P1 | ⬜ |  |  |  |  |  |  |
| 18 | `TC-CFG-10` | `TC-CFG` | P2 | ⬜ |  |  |  |  |  |  |
| 19 | `TC-DUAL-01` | `TC-DUAL` | P0 | ⬜ |  |  |  |  |  |  |
| 20 | `TC-DUAL-02` | `TC-DUAL` | P0 | ⬜ |  |  |  |  |  |  |
| 21 | `TC-DUAL-03` | `TC-DUAL` | P0 | ⬜ |  |  |  |  |  |  |
| 22 | `TC-DUAL-04` | `TC-DUAL` | P0 | ⬜ |  |  |  |  |  |  |
| 23 | `TC-DUAL-05` | `TC-DUAL` | P1 | ⬜ |  |  |  |  |  |  |
| 24 | `TC-DUAL-06` | `TC-DUAL` | P2 | ⬜ |  |  |  |  |  |  |
| 25 | `TC-DUAL-07` | `TC-DUAL` | P1 | ⬜ |  |  |  |  |  |  |
| 26 | `TC-DUAL-08` | `TC-DUAL` | P2 | ⬜ |  |  |  |  |  |  |
| 27 | `TC-HIT-01` | `TC-HIT` | P0 | ⬜ |  |  |  |  |  |  |
| 28 | `TC-HIT-02` | `TC-HIT` | P0 | ⬜ |  |  |  |  |  |  |
| 29 | `TC-HIT-03` | `TC-HIT` | P0 | ⬜ |  |  |  |  |  |  |
| 30 | `TC-HIT-04` | `TC-HIT` | P0 | ⬜ |  |  |  |  |  |  |
| 31 | `TC-HIT-05` | `TC-HIT` | P1 | ⬜ |  |  |  |  |  |  |
| 32 | `TC-HIT-06` | `TC-HIT` | P1 | ⬜ |  |  |  |  |  |  |
| 33 | `TC-HIT-07` | `TC-HIT` | P0 | ⬜ |  |  |  |  |  |  |
| 34 | `TC-HIT-08` | `TC-HIT` | P1 | ⬜ |  |  |  |  |  |  |
| 35 | `TC-LOG-01` | `TC-LOG` | P0 | ⬜ |  |  |  |  |  |  |
| 36 | `TC-LOG-02` | `TC-LOG` | P1 | ⬜ |  |  |  |  |  |  |
| 37 | `TC-LOG-03` | `TC-LOG` | P1 | ⬜ |  |  |  |  |  |  |
| 38 | `TC-LOG-04` | `TC-LOG` | P0 | ⬜ |  |  |  |  |  |  |
| 39 | `TC-LOG-05` | `TC-LOG` | P2 | ⬜ |  |  |  |  |  |  |
| 40 | `TC-LOG-06` | `TC-LOG` | P2 | ⬜ |  |  |  |  |  |  |
| 41 | `TC-MAP-01` | `TC-MAP` | P0 | ⬜ |  |  |  |  |  |  |
| 42 | `TC-MAP-02` | `TC-MAP` | P1 | ⬜ |  |  |  |  |  |  |
| 43 | `TC-MAP-03` | `TC-MAP` | P0 | ⬜ |  |  |  |  |  |  |
| 44 | `TC-MAP-04` | `TC-MAP` | P0 | ⬜ |  |  |  |  |  |  |
| 45 | `TC-MAP-05` | `TC-MAP` | P1 | ⬜ |  |  |  |  |  |  |
| 46 | `TC-MAP-06` | `TC-MAP` | P1 | ⬜ |  |  |  |  |  |  |
| 47 | `TC-MAP-07` | `TC-MAP` | P0 | ⬜ |  |  |  |  |  |  |
| 48 | `TC-MAP-08` | `TC-MAP` | P0 | ⬜ |  |  |  |  |  |  |
| 49 | `TC-MAP-09` | `TC-MAP` | P1 | ⬜ |  |  |  |  |  |  |
| 50 | `TC-MAP-10` | `TC-MAP` | P0 | ⬜ |  |  |  |  |  |  |
| 51 | `TC-MAP-11` | `TC-MAP` | P2 | ⬜ |  |  |  |  |  |  |
| 52 | `TC-MAP-12` | `TC-MAP` | P2 | ⬜ |  |  |  |  |  |  |
| 53 | `TC-MET-01` | `TC-MET` | P0 | ⬜ |  |  |  |  |  |  |
| 54 | `TC-MET-02` | `TC-MET` | P0 | ⬜ |  |  |  |  |  |  |
| 55 | `TC-MET-03` | `TC-MET` | P0 | ⬜ |  |  |  |  |  |  |
| 56 | `TC-MET-04` | `TC-MET` | P0 | ⬜ |  |  |  |  |  |  |
| 57 | `TC-MET-05` | `TC-MET` | P1 | ⬜ |  |  |  |  |  |  |
| 58 | `TC-MET-06` | `TC-MET` | P0 | ⬜ |  |  |  |  |  |  |
| 59 | `TC-MET-07` | `TC-MET` | P1 | ⬜ |  |  |  |  |  |  |
| 60 | `TC-MET-08` | `TC-MET` | P0 | ⬜ |  |  |  |  |  |  |
| 61 | `TC-MET-09` | `TC-MET` | P0 | ⬜ |  |  |  |  |  |  |
| 62 | `TC-MET-10` | `TC-MET` | P1 | ⬜ |  |  |  |  |  |  |
| 63 | `TC-MET-11` | `TC-MET` | P1 | ⬜ |  |  |  |  |  |  |
| 64 | `TC-MET-12` | `TC-MET` | P2 | ⬜ |  |  |  |  |  |  |
| 65 | `TC-MET-13` | `TC-MET` | P0 | ⬜ |  |  |  |  |  |  |
| 66 | `TC-MET-14` | `TC-MET` | P2 | ⬜ |  |  |  |  |  |  |
| 67 | `TC-MET-15` | `TC-MET` | P0 | ⬜ |  |  |  |  |  |  |
| 68 | `TC-NEG-01` | `TC-NEG` | P1 | ⬜ |  |  |  |  |  |  |
| 69 | `TC-NEG-02` | `TC-NEG` | P2 | ⬜ |  |  |  |  |  |  |
| 70 | `TC-NEG-03` | `TC-NEG` | P1 | ⬜ |  |  |  |  |  |  |
| 71 | `TC-NEG-04` | `TC-NEG` | P0 | ⬜ |  |  |  |  |  |  |
| 72 | `TC-NEG-05` | `TC-NEG` | P1 | ⬜ |  |  |  |  |  |  |
| 73 | `TC-NEG-06` | `TC-NEG` | P1 | ⬜ |  |  |  |  |  |  |
| 74 | `TC-NEG-07` | `TC-NEG` | P0 | ⬜ |  |  |  |  |  |  |
| 75 | `TC-NEG-08` | `TC-NEG` | P1 | ⬜ |  |  |  |  |  |  |
| 76 | `TC-PRF-01` | `TC-PRF` | P1 | ⬜ |  |  |  |  |  |  |
| 77 | `TC-PRF-02` | `TC-PRF` | P0 | ⬜ |  |  |  |  |  |  |
| 78 | `TC-PRF-03` | `TC-PRF` | P1 | ⬜ |  |  |  |  |  |  |
| 79 | `TC-PRF-04` | `TC-PRF` | P2 | ⬜ |  |  |  |  |  |  |
| 80 | `TC-PRF-05` | `TC-PRF` | P1 | ⬜ |  |  |  |  |  |  |
| 81 | `TC-PRF-06` | `TC-PRF` | P1 | ⬜ |  |  |  |  |  |  |
| 82 | `TC-REG-01` | `TC-REG` | P0 | ⬜ |  |  |  |  |  |  |
| 83 | `TC-REG-02` | `TC-REG` | P0 | ⬜ |  |  |  |  |  |  |
| 84 | `TC-REG-03` | `TC-REG` | P0 | ⬜ |  |  |  |  |  |  |
| 85 | `TC-REG-04` | `TC-REG` | P1 | ⬜ |  |  |  |  |  |  |
| 86 | `TC-REG-05` | `TC-REG` | P1 | ⬜ |  |  |  |  |  |  |
| 87 | `TC-REG-06` | `TC-REG` | P1 | ⬜ |  |  |  |  |  |  |
| 88 | `TC-REG-07` | `TC-REG` | P0 | ⬜ |  |  |  |  |  |  |
| 89 | `TC-REG-08` | `TC-REG` | P1 | ⬜ |  |  |  |  |  |  |
| 90 | `TC-REG-09` | `TC-REG` | P2 | ⬜ |  |  |  |  |  |  |
| 91 | `TC-SEC-01` | `TC-SEC` | P0 | ⬜ |  |  |  |  |  |  |
| 92 | `TC-SEC-02` | `TC-SEC` | P0 | ⬜ |  |  |  |  |  |  |
| 93 | `TC-SEC-03` | `TC-SEC` | P0 | ⬜ |  |  |  |  |  |  |
| 94 | `TC-SEC-04` | `TC-SEC` | P0 | ⬜ |  |  |  |  |  |  |
| 95 | `TC-SEC-05` | `TC-SEC` | P0 | ⬜ |  |  |  |  |  |  |
| 96 | `TC-SEC-06` | `TC-SEC` | P0 | ⬜ |  |  |  |  |  |  |
| 97 | `TC-SEC-07` | `TC-SEC` | P0 | ⬜ |  |  |  |  |  |  |
| 98 | `TC-SEC-08` | `TC-SEC` | P0 | ⬜ |  |  |  |  |  |  |
| 99 | `TC-SEC-09` | `TC-SEC` | P0 | ⬜ |  |  |  |  |  |  |
| 100 | `TC-SEC-10` | `TC-SEC` | P0 | ⬜ |  |  |  |  |  |  |
| 101 | `TC-SEC-11` | `TC-SEC` | P0 | ⬜ |  |  |  |  |  |  |
| 102 | `TC-SEC-12` | `TC-SEC` | P0 | ⬜ |  |  |  |  |  |  |
| 103 | `TC-SES-01` | `TC-SES` | P0 | ⬜ |  |  |  |  |  |  |
| 104 | `TC-SES-02` | `TC-SES` | P0 | ⬜ |  |  |  |  |  |  |
| 105 | `TC-SES-03` | `TC-SES` | P1 | ⬜ |  |  |  |  |  |  |
| 106 | `TC-SES-04` | `TC-SES` | P0 | ⬜ |  |  |  |  |  |  |
| 107 | `TC-SES-05` | `TC-SES` | P1 | ⬜ |  |  |  |  |  |  |
| 108 | `TC-SES-06` | `TC-SES` | P1 | ⬜ |  |  |  |  |  |  |
| 109 | `TC-SES-07` | `TC-SES` | P0 | ⬜ |  |  |  |  |  |  |
| 110 | `TC-SES-08` | `TC-SES` | P1 | ⬜ |  |  |  |  |  |  |
| 111 | `TC-SES-09` | `TC-SES` | P1 | ⬜ |  |  |  |  |  |  |
| 112 | `TC-SES-10` | `TC-SES` | P0 | ⬜ |  |  |  |  |  |  |
| 113 | `TC-SES-11` | `TC-SES` | P2 | ⬜ |  |  |  |  |  |  |
| 114 | `TC-SES-12` | `TC-SES` | P1 | ⬜ |  |  |  |  |  |  |
| 115 | `TC-TOP-01` | `TC-TOP` | P0 | ⬜ |  |  |  |  |  |  |
| 116 | `TC-TOP-02` | `TC-TOP` | P0 | ⬜ |  |  |  |  |  |  |
| 117 | `TC-TOP-03` | `TC-TOP` | P0 | ⬜ |  |  |  |  |  |  |
| 118 | `TC-TOP-04` | `TC-TOP` | P0 | ⬜ |  |  |  |  |  |  |
| 119 | `TC-TOP-05` | `TC-TOP` | P1 | ⬜ |  |  |  |  |  |  |
| 120 | `TC-TOP-06` | `TC-TOP` | P0 | ⬜ |  |  |  |  |  |  |
| 121 | `TC-TOP-07` | `TC-TOP` | P1 | ⬜ |  |  |  |  |  |  |
| 122 | `TC-TOP-08` | `TC-TOP` | P1 | ⬜ |  |  |  |  |  |  |
| 123 | `TC-TOP-09` | `TC-TOP` | P0 | ⬜ |  |  |  |  |  |  |
| 124 | `TC-TOP-10` | `TC-TOP` | P2 | ⬜ |  |  |  |  |  |  |
| 125 | `TC-TOP-11` | `TC-TOP` | P1 | ⬜ |  |  |  |  |  |  |
| 126 | `TC-TOP-12` | `TC-TOP` | P2 | ⬜ |  |  |  |  |  |  |
| 127 | `TC-TRC-01` | `TC-TRC` | P0 | ⬜ |  |  |  |  |  |  |
| 128 | `TC-TRC-02` | `TC-TRC` | P0 | ⬜ |  |  |  |  |  |  |
| 129 | `TC-TRC-03` | `TC-TRC` | P1 | ⬜ |  |  |  |  |  |  |
| 130 | `TC-TRC-04` | `TC-TRC` | P0 | ⬜ |  |  |  |  |  |  |
| 131 | `TC-TRC-05` | `TC-TRC` | P1 | ⬜ |  |  |  |  |  |  |
| 132 | `TC-TRC-06` | `TC-TRC` | P0 | ⬜ |  |  |  |  |  |  |
| 133 | `TC-TRC-07` | `TC-TRC` | P2 | ⬜ |  |  |  |  |  |  |
| 134 | `TC-TRC-08` | `TC-TRC` | P0 | ⬜ |  |  |  |  |  |  |
| 135 | `TC-TRC-09` | `TC-TRC` | P1 | ⬜ |  |  |  |  |  |  |
| 136 | `TC-TRC-10` | `TC-TRC` | P1 | ⬜ |  |  |  |  |  |  |
| 137 | `TC-TRC-11` | `TC-TRC` | P0 | ⬜ |  |  |  |  |  |  |
| 138 | `TC-TRC-12` | `TC-TRC` | P0 | ⬜ |  |  |  |  |  |  |
| 139 | `TC-TRC-13` | `TC-TRC` | P0 | ⬜ |  |  |  |  |  |  |
| 140 | `TC-TRC-14` | `TC-TRC` | P0 | ⬜ |  |  |  |  |  |  |

