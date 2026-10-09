# 验收账本 · openJiuwen 七仓专项（94 条 / 15 组）

> **本文件由 `test/observability/acceptance_ledger.py` 生成骨架，判定列由逐案执行时填写。**
>
> **判定只允许 5 个值**：`PASS` / `FAIL` / `BLOCKED` / `NOT_RUN` / `SKIP`。其中 `BLOCKED` 必须填「阻断原因」与「解除条件」；**范围内必需项不得以 `SKIP`/`BLOCKED` 冲抵 `PASS` 数**（依据：补测整改计划 §2、测试报告 §5）。
>
> 用例来源：`docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md`；**ID 不重编号**（现行基数 94 条 / 15 组）。

## 0. 逐组进度

| 组 | 条数 | PASS | FAIL | BLOCKED | NOT_RUN | SKIP | 未填 |
|---|---:|---:|---:|---:|---:|---:|---:|
| `OJ-BOM` | 6 | 3 | 0 | 0 | 3 | 0 | 0 |
| `OJ-E2E` | 8 | 2 | 0 | 1 | 5 | 0 | 0 |
| `OJ-IDENT` | 6 | 3 | 0 | 0 | 3 | 0 | 0 |
| `OJ-INSIGHT` | 6 | 2 | 0 | 0 | 4 | 0 | 0 |
| `OJ-JAVA` | 8 | 3 | 0 | 0 | 5 | 0 | 0 |
| `OJ-LIFE` | 6 | 2 | 0 | 2 | 2 | 0 | 0 |
| `OJ-LOG` | 6 | 2 | 0 | 0 | 4 | 0 | 0 |
| `OJ-METRIC` | 6 | 3 | 0 | 0 | 3 | 0 | 0 |
| `OJ-PY` | 6 | 0 | 0 | 1 | 5 | 0 | 0 |
| `OJ-SEC` | 6 | 3 | 0 | 0 | 3 | 0 | 0 |
| `OJ-SESSION` | 6 | 3 | 0 | 0 | 3 | 0 | 0 |
| `OJ-SINK` | 6 | 0 | 0 | 5 | 1 | 0 | 0 |
| `OJ-STUDIO` | 6 | 0 | 0 | 6 | 0 | 0 | 0 |
| `OJ-TOPO` | 6 | 0 | 0 | 0 | 6 | 0 | 0 |
| `OJ-TRACE` | 6 | 0 | 0 | 0 | 6 | 0 | 0 |
| **合计** | **94** | 26 | 0 | 15 | 53 | 0 | 0 |

## 1. 逐案明细

| # | 用例 ID | 组 | 优先级 | 判定 | 证据指针 | 命令/复现 | 缺陷 | 阻断原因 | 解除条件 | 复测时间 |
|---:|---|---|---|---|---|---|---|---|---|---|
| 1 | `OJ-BOM-01` | `OJ-BOM` | P0 | PASS | evidence/jiuwen-fourpack-20261008/bom/bom-components-final-1008.json；七仓及Runtime9/Studio5组件声明/SHA，根UNDECLARED保留、DRIFTED独立 | python scripts/observability/openjiuwen_compatibility_bom.py --output tmp/test/jiuwen-task6/bom-components-final-1008.json |  |  |  | 2026-10-08 |
| 2 | `OJ-BOM-02` | `OJ-BOM` | P0 | PASS | tmp/test/jiuwen-task6/bom-fourpack-1008.json；shallow仓history_relation_status=EVIDENCE_INSUFFICIENT | python scripts/observability/openjiuwen_compatibility_bom.py |  |  |  | 2026-10-08 |
| 3 | `OJ-BOM-03` | `OJ-BOM` | P0 | PASS | evidence/jiuwen-fourpack-20261008/backend-testcases.json；SessionEventIngestServiceTest.unsupportedSchemaIsQuarantinedWithoutCreatingAReplayFact（组件合同范围） | mvn -f observability/backend/pom.xml test；对应183 XML无排除全量962/962 |  |  |  | 2026-10-08 |
| 4 | `OJ-BOM-04` | `OJ-BOM` | P0 | NOT_RUN | 1008四包报告及本ID原测试用例；已有切片保留，不代签整案 | 按现行测试用例逐案执行 OJ-BOM-04 | R12/R17 | 该ID完整步骤与全部判据尚未取齐 | 补齐原案正反例及实际证据后复测；不是环境阻塞，不可顺延为PASS | 2026-10-08 |
| 5 | `OJ-BOM-05` | `OJ-BOM` | P1 | NOT_RUN | 1008四包报告及本ID原测试用例；已有切片保留，不代签整案 | 按现行测试用例逐案执行 OJ-BOM-05 | R12/R17 | 该ID完整步骤与全部判据尚未取齐 | 补齐原案正反例及实际证据后复测；不是环境阻塞，不可顺延为PASS | 2026-10-08 |
| 6 | `OJ-BOM-06` | `OJ-BOM` | P1 | NOT_RUN | 1008四包报告及本ID原测试用例；已有切片保留，不代签整案 | 按现行测试用例逐案执行 OJ-BOM-06 | R12/R17 | 该ID完整步骤与全部判据尚未取齐 | 补齐原案正反例及实际证据后复测；不是环境阻塞，不可顺延为PASS | 2026-10-08 |
| 7 | `OJ-E2E-01` | `OJ-E2E` | P0 | NOT_RUN | 1008四包报告及本ID原测试用例；已有切片保留，不代签整案 | 按现行测试用例逐案执行 OJ-E2E-01 | R12/R17 | 该ID完整步骤与全部判据尚未取齐 | 补齐原案正反例及实际证据后复测；不是环境阻塞，不可顺延为PASS | 2026-10-08 |
| 8 | `OJ-E2E-02` | `OJ-E2E` | P0 | NOT_RUN | 1008四包报告及本ID原测试用例；已有切片保留，不代签整案 | 按现行测试用例逐案执行 OJ-E2E-02 | R12/R17 | 该ID完整步骤与全部判据尚未取齐 | 补齐原案正反例及实际证据后复测；不是环境阻塞，不可顺延为PASS | 2026-10-08 |
| 9 | `OJ-E2E-03` | `OJ-E2E` | P0 | BLOCKED | 四包报告R01；公共SPI/receipt Profile组件测试已过但无真实交易receipt | 按72公共Rail/SSE profile从可控Finance原应用触发 | R01 | 缺可控金融测试环境、终态receipt及业务操作授权 | 提供原业务环境和测试账号/交易授权，逐项核receipt/SSE/fact；不能以模型文本签成功 | 2026-10-08 |
| 10 | `OJ-E2E-04` | `OJ-E2E` | P0 | NOT_RUN | 1008四包报告及本ID原测试用例；已有切片保留，不代签整案 | 按现行测试用例逐案执行 OJ-E2E-04 | R12/R17 | 该ID完整步骤与全部判据尚未取齐 | 补齐原案正反例及实际证据后复测；不是环境阻塞，不可顺延为PASS | 2026-10-08 |
| 11 | `OJ-E2E-05` | `OJ-E2E` | P1 | NOT_RUN | 1008四包报告及本ID原测试用例；已有切片保留，不代签整案 | 按现行测试用例逐案执行 OJ-E2E-05 | R12/R17 | 该ID完整步骤与全部判据尚未取齐 | 补齐原案正反例及实际证据后复测；不是环境阻塞，不可顺延为PASS | 2026-10-08 |
| 12 | `OJ-E2E-06` | `OJ-E2E` | P1 | NOT_RUN | 1008四包报告及本ID原测试用例；已有切片保留，不代签整案 | 按现行测试用例逐案执行 OJ-E2E-06 | R12/R17 | 该ID完整步骤与全部判据尚未取齐 | 补齐原案正反例及实际证据后复测；不是环境阻塞，不可顺延为PASS | 2026-10-08 |
| 13 | `OJ-E2E-07` | `OJ-E2E` | P0 | PASS | tmp/test/jiuwen-task6/scope-partial-final-1008-run2；实际树/瀑布/定义图含未执行节点；无定义和缺父另例 | npx playwright test test/observability/e2e-b1-nonempty-telemetry.spec.mjs（合成平台，不是原Jiuwen图定义证明） |  |  |  | 2026-10-08 |
| 14 | `OJ-E2E-08` | `OJ-E2E` | P0 | PASS | tmp/test/jiuwen-task6/manual-20261008-170702/browser-20261008-171109；正常源2=facts2、原UI/Replay；failure/cancel/sample0同日另证 | pwsh -File scripts/observability/verify-jiuwen-manual-stack.ps1 -Scenario normal（本机确定性模型） |  |  |  | 2026-10-08 |
| 15 | `OJ-IDENT-01` | `OJ-IDENT` | P0 | PASS | tmp/test/jiuwen-task6/scope-partial-final-1008-run2；23/23。复合身份/409授权内候选/Bridge零越权写/六页撤权+七Tab；后端962辅助读及迁移合同另见backend-testcases.json | npx playwright test test/observability/e2e-system-scope.spec.mjs test/observability/e2e-b1-nonempty-telemetry.spec.mjs --workers=1（需本机账号与新机器口令，仅Demo范围） |  |  |  | 2026-10-08 |
| 16 | `OJ-IDENT-02` | `OJ-IDENT` | P0 | NOT_RUN | 1008四包报告及本ID原测试用例；已有切片保留，不代签整案 | 按现行测试用例逐案执行 OJ-IDENT-02 | R12/R17 | 该ID完整步骤与全部判据尚未取齐 | 补齐原案正反例及实际证据后复测；不是环境阻塞，不可顺延为PASS | 2026-10-08 |
| 17 | `OJ-IDENT-03` | `OJ-IDENT` | P0 | NOT_RUN | 1008四包报告及本ID原测试用例；已有切片保留，不代签整案 | 按现行测试用例逐案执行 OJ-IDENT-03 | R12/R17 | 该ID完整步骤与全部判据尚未取齐 | 补齐原案正反例及实际证据后复测；不是环境阻塞，不可顺延为PASS | 2026-10-08 |
| 18 | `OJ-IDENT-04` | `OJ-IDENT` | P0 | NOT_RUN | 1008四包报告及本ID原测试用例；已有切片保留，不代签整案 | 按现行测试用例逐案执行 OJ-IDENT-04 | R12/R17 | 该ID完整步骤与全部判据尚未取齐 | 补齐原案正反例及实际证据后复测；不是环境阻塞，不可顺延为PASS | 2026-10-08 |
| 19 | `OJ-IDENT-05` | `OJ-IDENT` | P1 | PASS | scope-complete-final-1008.log 24/24；legacy-unique-canonical.json及旧链接浏览器：302同源obs三元组、JSON200、外域404、部分身份400 | e2e-system-scope.spec.mjs：OJ-IDENT-05 |  |  |  | 2026-10-08 |
| 20 | `OJ-IDENT-06` | `OJ-IDENT` | P1 | PASS | tmp/test/jiuwen-task6/scope-partial-final-1008-run2；23/23。复合身份/409授权内候选/Bridge零越权写/六页撤权+七Tab；后端962辅助读及迁移合同另见backend-testcases.json | npx playwright test test/observability/e2e-system-scope.spec.mjs test/observability/e2e-b1-nonempty-telemetry.spec.mjs --workers=1（需本机账号与新机器口令，仅Demo范围） |  |  |  | 2026-10-08 |
| 21 | `OJ-INSIGHT-01` | `OJ-INSIGHT` | P0 | PASS | evidence/jiuwen-fourpack-20261008/backend-testcases.json；InsightSnapshotServiceTest.waitingCatalogMetricsAreShortCircuitedWithoutAnySourceQuery、smallSampleNeverEscalatesToHighEvenWhenTheCatalogThresholdIsExceeded（组件合同范围） | mvn -f observability/backend/pom.xml test；对应183 XML无排除全量962/962 |  |  |  | 2026-10-08 |
| 22 | `OJ-INSIGHT-02` | `OJ-INSIGHT` | P0 | PASS | evidence/jiuwen-fourpack-20261008/backend-testcases.json；InsightSnapshotServiceTest.everyCurrentConclusionCarriesItsFullEvidenceContractAndANullConfidence（组件合同范围） | mvn -f observability/backend/pom.xml test；对应183 XML无排除全量962/962 |  |  |  | 2026-10-08 |
| 23 | `OJ-INSIGHT-03` | `OJ-INSIGHT` | P0 | NOT_RUN | 1008四包报告及本ID原测试用例；已有切片保留，不代签整案 | 按现行测试用例逐案执行 OJ-INSIGHT-03 | R12/R17 | 该ID完整步骤与全部判据尚未取齐 | 补齐原案正反例及实际证据后复测；不是环境阻塞，不可顺延为PASS | 2026-10-08 |
| 24 | `OJ-INSIGHT-04` | `OJ-INSIGHT` | P0 | NOT_RUN | 1008四包报告及本ID原测试用例；已有切片保留，不代签整案 | 按现行测试用例逐案执行 OJ-INSIGHT-04 | R12/R17 | 该ID完整步骤与全部判据尚未取齐 | 补齐原案正反例及实际证据后复测；不是环境阻塞，不可顺延为PASS | 2026-10-08 |
| 25 | `OJ-INSIGHT-05` | `OJ-INSIGHT` | P1 | NOT_RUN | 1008四包报告及本ID原测试用例；已有切片保留，不代签整案 | 按现行测试用例逐案执行 OJ-INSIGHT-05 | R12/R17 | 该ID完整步骤与全部判据尚未取齐 | 补齐原案正反例及实际证据后复测；不是环境阻塞，不可顺延为PASS | 2026-10-08 |
| 26 | `OJ-INSIGHT-06` | `OJ-INSIGHT` | P1 | NOT_RUN | 1008四包报告及本ID原测试用例；已有切片保留，不代签整案 | 按现行测试用例逐案执行 OJ-INSIGHT-06 | R12/R17 | 该ID完整步骤与全部判据尚未取齐 | 补齐原案正反例及实际证据后复测；不是环境阻塞，不可顺延为PASS | 2026-10-08 |
| 27 | `OJ-JAVA-01` | `OJ-JAVA` | P0 | PASS | evidence/jiuwen-fourpack-20261008/java-testcases.json；Boot4.0.7/OTel1.64.0、Core0.1.16/Demo0.1.3/ext0.1.2；artifact SHA一致；原HTTP/SSE 2/2 | pwsh -File scripts/observability/verify-jiuwen-java-demo.ps1 |  |  |  | 2026-10-08 |
| 28 | `OJ-JAVA-02` | `OJ-JAVA` | P0 | NOT_RUN | 1008四包报告及本ID原测试用例；已有切片保留，不代签整案 | 按现行测试用例逐案执行 OJ-JAVA-02 | R12/R17 | 该ID完整步骤与全部判据尚未取齐 | 补齐原案正反例及实际证据后复测；不是环境阻塞，不可顺延为PASS | 2026-10-08 |
| 29 | `OJ-JAVA-03` | `OJ-JAVA` | P0 | NOT_RUN | 1008四包报告及本ID原测试用例；已有切片保留，不代签整案 | 按现行测试用例逐案执行 OJ-JAVA-03 | R12/R17 | 该ID完整步骤与全部判据尚未取齐 | 补齐原案正反例及实际证据后复测；不是环境阻塞，不可顺延为PASS | 2026-10-08 |
| 30 | `OJ-JAVA-04` | `OJ-JAVA` | P0 | NOT_RUN | 1008四包报告及本ID原测试用例；已有切片保留，不代签整案 | 按现行测试用例逐案执行 OJ-JAVA-04 | R12/R17 | 该ID完整步骤与全部判据尚未取齐 | 补齐原案正反例及实际证据后复测；不是环境阻塞，不可顺延为PASS | 2026-10-08 |
| 31 | `OJ-JAVA-05` | `OJ-JAVA` | P1 | NOT_RUN | 1008四包报告及本ID原测试用例；已有切片保留，不代签整案 | 按现行测试用例逐案执行 OJ-JAVA-05 | R12/R17 | 该ID完整步骤与全部判据尚未取齐 | 补齐原案正反例及实际证据后复测；不是环境阻塞，不可顺延为PASS | 2026-10-08 |
| 32 | `OJ-JAVA-06` | `OJ-JAVA` | P1 | NOT_RUN | 1008四包报告及本ID原测试用例；已有切片保留，不代签整案 | 按现行测试用例逐案执行 OJ-JAVA-06 | R12/R17 | 该ID完整步骤与全部判据尚未取齐 | 补齐原案正反例及实际证据后复测；不是环境阻塞，不可顺延为PASS | 2026-10-08 |
| 33 | `OJ-JAVA-07` | `OJ-JAVA` | P0 | PASS | 930 工作树 otelrail-root-per-context 去掉实例字段 rootSpan，root 改存 ctx extra。已 mvn install 覆盖 0.1.16 jar。共享同一个 OtelRail 的两条重叠 beforeInvoke/beforeModelCall 父链分开，exit 0 | java RealRailParentRace，classpath 为新装的 agent-core-java-0.1.16.jar |  |  |  | 2026-10-05 |
| 34 | `OJ-JAVA-08` | `OJ-JAVA` | P0 | PASS | java-switch-matrix-full-1008.log及java-testcases.json；12装配用例含8个双开关/默认-子类组合，同Agent identity；完整805例0F0E/6skip | mvn -f D:/GitHub/agent-solution/common/agent-runtime-ext-java/pom.xml test |  |  |  | 2026-10-08 |
| 35 | `OJ-LIFE-01` | `OJ-LIFE` | P0 | PASS | evidence/jiuwen-fourpack-20261008/backend-testcases.json；LifecycleTerminalSpiTest.sharedSpiContainsNoApplicationSpecificDependencies（组件合同范围） | mvn -f observability/backend/pom.xml test；对应183 XML无排除全量962/962 |  |  |  | 2026-10-08 |
| 36 | `OJ-LIFE-02` | `OJ-LIFE` | P0 | BLOCKED | 四包报告R01；公共SPI/receipt Profile组件测试已过但无真实交易receipt | 按72公共Rail/SSE profile从可控Finance原应用触发 | R01 | 缺可控金融测试环境、终态receipt及业务操作授权 | 提供原业务环境和测试账号/交易授权，逐项核receipt/SSE/fact；不能以模型文本签成功 | 2026-10-08 |
| 37 | `OJ-LIFE-03` | `OJ-LIFE` | P0 | BLOCKED | 四包报告R01；公共SPI/receipt Profile组件测试已过但无真实交易receipt | 按72公共Rail/SSE profile从可控Finance原应用触发 | R01 | 缺可控金融测试环境、终态receipt及业务操作授权 | 提供原业务环境和测试账号/交易授权，逐项核receipt/SSE/fact；不能以模型文本签成功 | 2026-10-08 |
| 38 | `OJ-LIFE-04` | `OJ-LIFE` | P0 | PASS | evidence/jiuwen-fourpack-20261008/backend-testcases.json；LifecycleTerminalSpiTest.callbackAndMqReceiptFixturesUseTheSameFrameworkNeutralContracts（组件合同范围） | mvn -f observability/backend/pom.xml test；对应183 XML无排除全量962/962 |  |  |  | 2026-10-08 |
| 39 | `OJ-LIFE-05` | `OJ-LIFE` | P1 | NOT_RUN | 1008四包报告及本ID原测试用例；已有切片保留，不代签整案 | 按现行测试用例逐案执行 OJ-LIFE-05 | R12/R17 | 该ID完整步骤与全部判据尚未取齐 | 补齐原案正反例及实际证据后复测；不是环境阻塞，不可顺延为PASS | 2026-10-08 |
| 40 | `OJ-LIFE-06` | `OJ-LIFE` | P1 | NOT_RUN | 1008四包报告及本ID原测试用例；已有切片保留，不代签整案 | 按现行测试用例逐案执行 OJ-LIFE-06 | R12/R17 | 该ID完整步骤与全部判据尚未取齐 | 补齐原案正反例及实际证据后复测；不是环境阻塞，不可顺延为PASS | 2026-10-08 |
| 41 | `OJ-LOG-01` | `OJ-LOG` | P0 | PASS | tmp/test/jiuwen-task6/scope-partial-final-1008-run2；真实非空API/UI与三条LogQueryServiceFilterTest含LIKE字面反例 | npx playwright test test/observability/e2e-b1-nonempty-telemetry.spec.mjs；mvn LogQueryServiceFilterTest（合成平台夹具，不签生产日志） |  |  |  | 2026-10-08 |
| 42 | `OJ-LOG-02` | `OJ-LOG` | — | PASS | tmp/test/jiuwen-task6/scope-partial-final-1008-run2；真实非空API/UI与三条LogQueryServiceFilterTest含LIKE字面反例 | npx playwright test test/observability/e2e-b1-nonempty-telemetry.spec.mjs；mvn LogQueryServiceFilterTest（合成平台夹具，不签生产日志） |  |  |  | 2026-10-08 |
| 43 | `OJ-LOG-03` | `OJ-LOG` | P0 | NOT_RUN | 1008四包报告及本ID原测试用例；已有切片保留，不代签整案 | 按现行测试用例逐案执行 OJ-LOG-03 | R12/R17 | 该ID完整步骤与全部判据尚未取齐 | 补齐原案正反例及实际证据后复测；不是环境阻塞，不可顺延为PASS | 2026-10-08 |
| 44 | `OJ-LOG-04` | `OJ-LOG` | P0 | NOT_RUN | 1008四包报告及本ID原测试用例；已有切片保留，不代签整案 | 按现行测试用例逐案执行 OJ-LOG-04 | R12/R17 | 该ID完整步骤与全部判据尚未取齐 | 补齐原案正反例及实际证据后复测；不是环境阻塞，不可顺延为PASS | 2026-10-08 |
| 45 | `OJ-LOG-05` | `OJ-LOG` | P1 | NOT_RUN | 1008四包报告及本ID原测试用例；已有切片保留，不代签整案 | 按现行测试用例逐案执行 OJ-LOG-05 | R12/R17 | 该ID完整步骤与全部判据尚未取齐 | 补齐原案正反例及实际证据后复测；不是环境阻塞，不可顺延为PASS | 2026-10-08 |
| 46 | `OJ-LOG-06` | `OJ-LOG` | P1 | NOT_RUN | 1008四包报告及本ID原测试用例；已有切片保留，不代签整案 | 按现行测试用例逐案执行 OJ-LOG-06 | R12/R17 | 该ID完整步骤与全部判据尚未取齐 | 补齐原案正反例及实际证据后复测；不是环境阻塞，不可顺延为PASS | 2026-10-08 |
| 47 | `OJ-METRIC-01` | `OJ-METRIC` | P0 | PASS | tmp/test/jiuwen-task6/fourpack-python-contracts-1008.log；native_metric_inventory_test；backend-testcases.json的OpenJiuwenMetricDispositionTest/ReconciliationTest | python -m unittest test.observability.native_metric_inventory_test；Maven治理合同 |  |  |  | 2026-10-08 |
| 48 | `OJ-METRIC-02` | `OJ-METRIC` | P0 | PASS | tmp/test/jiuwen-task6/fourpack-python-contracts-1008.log；native_metric_inventory_test；backend-testcases.json的OpenJiuwenMetricDispositionTest/ReconciliationTest | python -m unittest test.observability.native_metric_inventory_test；Maven治理合同 |  |  |  | 2026-10-08 |
| 49 | `OJ-METRIC-03` | `OJ-METRIC` | P0 | NOT_RUN | 1008四包报告及本ID原测试用例；已有切片保留，不代签整案 | 按现行测试用例逐案执行 OJ-METRIC-03 | R12/R17 | 该ID完整步骤与全部判据尚未取齐 | 补齐原案正反例及实际证据后复测；不是环境阻塞，不可顺延为PASS | 2026-10-08 |
| 50 | `OJ-METRIC-04` | `OJ-METRIC` | P0 | PASS | evidence/jiuwen-fourpack-20261008/backend-testcases.json；TraceWaterfallSemanticTest.openJiuwenJavaTokenAliasesFallbackAndDualWritesCountOnce（组件合同范围） | mvn -f observability/backend/pom.xml test；对应183 XML无排除全量962/962 |  |  |  | 2026-10-08 |
| 51 | `OJ-METRIC-05` | `OJ-METRIC` | P1 | NOT_RUN | 1008四包报告及本ID原测试用例；已有切片保留，不代签整案 | 按现行测试用例逐案执行 OJ-METRIC-05 | R12/R17 | 该ID完整步骤与全部判据尚未取齐 | 补齐原案正反例及实际证据后复测；不是环境阻塞，不可顺延为PASS | 2026-10-08 |
| 52 | `OJ-METRIC-06` | `OJ-METRIC` | P1 | NOT_RUN | 1008四包报告及本ID原测试用例；已有切片保留，不代签整案 | 按现行测试用例逐案执行 OJ-METRIC-06 | R12/R17 | 该ID完整步骤与全部判据尚未取齐 | 补齐原案正反例及实际证据后复测；不是环境阻塞，不可顺延为PASS | 2026-10-08 |
| 53 | `OJ-PY-01` | `OJ-PY` | P0 | NOT_RUN | 1008四包报告及本ID原测试用例；已有切片保留，不代签整案 | 按现行测试用例逐案执行 OJ-PY-01 | R12/R17 | 该ID完整步骤与全部判据尚未取齐 | 补齐原案正反例及实际证据后复测；不是环境阻塞，不可顺延为PASS | 2026-10-08 |
| 54 | `OJ-PY-02` | `OJ-PY` | P0 | BLOCKED | 本机preflight/Collector通过不代签客户ConfigMap和真实三信号 | 按T0 TC-GATE原案部署探针、validate与真实链路/指标/日志可见 | R07 | 缺客户可控部署环境及生效Collector配置/版本/hash | 提供客户生效配置及可测试环境；仅本地fixture不能解除 | 2026-10-08 |
| 55 | `OJ-PY-03` | `OJ-PY` | P0 | NOT_RUN | 1008四包报告及本ID原测试用例；已有切片保留，不代签整案 | 按现行测试用例逐案执行 OJ-PY-03 | R12/R17 | 该ID完整步骤与全部判据尚未取齐 | 补齐原案正反例及实际证据后复测；不是环境阻塞，不可顺延为PASS | 2026-10-08 |
| 56 | `OJ-PY-04` | `OJ-PY` | P0 | NOT_RUN | 1008四包报告及本ID原测试用例；已有切片保留，不代签整案 | 按现行测试用例逐案执行 OJ-PY-04 | R12/R17 | 该ID完整步骤与全部判据尚未取齐 | 补齐原案正反例及实际证据后复测；不是环境阻塞，不可顺延为PASS | 2026-10-08 |
| 57 | `OJ-PY-05` | `OJ-PY` | P1 | NOT_RUN | 1008四包报告及本ID原测试用例；已有切片保留，不代签整案 | 按现行测试用例逐案执行 OJ-PY-05 | R12/R17 | 该ID完整步骤与全部判据尚未取齐 | 补齐原案正反例及实际证据后复测；不是环境阻塞，不可顺延为PASS | 2026-10-08 |
| 58 | `OJ-PY-06` | `OJ-PY` | P1 | NOT_RUN | 1008四包报告及本ID原测试用例；已有切片保留，不代签整案 | 按现行测试用例逐案执行 OJ-PY-06 | R12/R17 | 该ID完整步骤与全部判据尚未取齐 | 补齐原案正反例及实际证据后复测；不是环境阻塞，不可顺延为PASS | 2026-10-08 |
| 59 | `OJ-SEC-01` | `OJ-SEC` | P0 | PASS | evidence/jiuwen-fourpack-20261008/backend-testcases.json；OpenJiuwenGovernedKeyTest.everyToolContentAliasMasksAllFourPiiKindsBeforeSpanPersistence（组件合同范围） | mvn -f observability/backend/pom.xml test；对应183 XML无排除全量962/962 |  |  |  | 2026-10-08 |
| 60 | `OJ-SEC-02` | `OJ-SEC` | P0 | PASS | evidence/jiuwen-fourpack-20261008/backend-testcases.json；OpenJiuwenGovernedKeyTest.startupRejectsAnOpenJiuwenInventoryKeyWithoutExactlyOneGovernanceGroup、openJiuwenProfileClassifiesEverySourceKeyAndRequiredSensitiveExceptions（组件合同范围） | mvn -f observability/backend/pom.xml test；对应183 XML无排除全量962/962 |  |  |  | 2026-10-08 |
| 61 | `OJ-SEC-03` | `OJ-SEC` | P0 | PASS | tmp/test/jiuwen-task6/scope-partial-final-1008-run2；23/23。复合身份/409授权内候选/Bridge零越权写/六页撤权+七Tab；后端962辅助读及迁移合同另见backend-testcases.json | npx playwright test test/observability/e2e-system-scope.spec.mjs test/observability/e2e-b1-nonempty-telemetry.spec.mjs --workers=1（需本机账号与新机器口令，仅Demo范围） |  |  |  | 2026-10-08 |
| 62 | `OJ-SEC-04` | `OJ-SEC` | P0 | NOT_RUN | 1008四包报告及本ID原测试用例；已有切片保留，不代签整案 | 按现行测试用例逐案执行 OJ-SEC-04 | R12/R17 | 该ID完整步骤与全部判据尚未取齐 | 补齐原案正反例及实际证据后复测；不是环境阻塞，不可顺延为PASS | 2026-10-08 |
| 63 | `OJ-SEC-05` | `OJ-SEC` | P1 | NOT_RUN | 1008四包报告及本ID原测试用例；已有切片保留，不代签整案 | 按现行测试用例逐案执行 OJ-SEC-05 | R12/R17 | 该ID完整步骤与全部判据尚未取齐 | 补齐原案正反例及实际证据后复测；不是环境阻塞，不可顺延为PASS | 2026-10-08 |
| 64 | `OJ-SEC-06` | `OJ-SEC` | P1 | NOT_RUN | 1008四包报告及本ID原测试用例；已有切片保留，不代签整案 | 按现行测试用例逐案执行 OJ-SEC-06 | R12/R17 | 该ID完整步骤与全部判据尚未取齐 | 补齐原案正反例及实际证据后复测；不是环境阻塞，不可顺延为PASS | 2026-10-08 |
| 65 | `OJ-SESSION-01` | `OJ-SESSION` | P0 | PASS | tmp/test/jiuwen-task6/native-sample0-final-1008.log；manual-20261008-193820/browser-*的exception-summary.json；原UI源2=facts2、无新增span、Replay仍可见 | restart-jiuwen-manual-stack.ps1 -Scenario sample0；verify-jiuwen-manual-stack.ps1 -Scenario sample0（保历史库，不要求全库span为0） |  |  |  | 2026-10-08 |
| 66 | `OJ-SESSION-02` | `OJ-SESSION` | P0 | PASS | evidence/jiuwen-fourpack-20261008/backend-testcases.json；SessionEventIngestServiceTest.duplicateEventIsAcknowledgedWithoutDuplicatingFactsOrReadModels（组件合同范围） | mvn -f observability/backend/pom.xml test；对应183 XML无排除全量962/962 |  |  |  | 2026-10-08 |
| 67 | `OJ-SESSION-03` | `OJ-SESSION` | P0 | NOT_RUN | 1008四包报告及本ID原测试用例；已有切片保留，不代签整案 | 按现行测试用例逐案执行 OJ-SESSION-03 | R12/R17 | 该ID完整步骤与全部判据尚未取齐 | 补齐原案正反例及实际证据后复测；不是环境阻塞，不可顺延为PASS | 2026-10-08 |
| 68 | `OJ-SESSION-04` | `OJ-SESSION` | P0 | PASS | evidence/jiuwen-fourpack-20261008/backend-testcases.json；SessionEventIngestServiceTest.outOfOrderEventsAreRebuiltIntoSequenceOrder（组件合同范围） | mvn -f observability/backend/pom.xml test；对应183 XML无排除全量962/962 |  |  |  | 2026-10-08 |
| 69 | `OJ-SESSION-05` | `OJ-SESSION` | P1 | NOT_RUN | 1008四包报告及本ID原测试用例；已有切片保留，不代签整案 | 按现行测试用例逐案执行 OJ-SESSION-05 | R12/R17 | 该ID完整步骤与全部判据尚未取齐 | 补齐原案正反例及实际证据后复测；不是环境阻塞，不可顺延为PASS | 2026-10-08 |
| 70 | `OJ-SESSION-06` | `OJ-SESSION` | P1 | NOT_RUN | 1008四包报告及本ID原测试用例；已有切片保留，不代签整案 | 按现行测试用例逐案执行 OJ-SESSION-06 | R12/R17 | 该ID完整步骤与全部判据尚未取齐 | 补齐原案正反例及实际证据后复测；不是环境阻塞，不可顺延为PASS | 2026-10-08 |
| 71 | `OJ-SINK-01` | `OJ-SINK` | P0 | NOT_RUN | 1008四包报告及本ID原测试用例；已有切片保留，不代签整案 | 按现行测试用例逐案执行 OJ-SINK-01 | R12/R17 | 该ID完整步骤与全部判据尚未取齐 | 补齐原案正反例及实际证据后复测；不是环境阻塞，不可顺延为PASS | 2026-10-08 |
| 72 | `OJ-SINK-02` | `OJ-SINK` | P0 | BLOCKED | 未配置第三方实例，不把本地Collector当Langfuse/Tempo | 按72可选fan-out合同分别启用、注入故障并核状态/深链 | SINK-ENV | 缺可控Tempo/Langfuse实例及Secret引用配置 | 提供本机隔离可控实例与配置后执行；ReliableFact不得默认外发 | 2026-10-08 |
| 73 | `OJ-SINK-03` | `OJ-SINK` | P0 | BLOCKED | 未配置第三方实例，不把本地Collector当Langfuse/Tempo | 按72可选fan-out合同分别启用、注入故障并核状态/深链 | SINK-ENV | 缺可控Tempo/Langfuse实例及Secret引用配置 | 提供本机隔离可控实例与配置后执行；ReliableFact不得默认外发 | 2026-10-08 |
| 74 | `OJ-SINK-04` | `OJ-SINK` | P0 | BLOCKED | 未配置第三方实例，不把本地Collector当Langfuse/Tempo | 按72可选fan-out合同分别启用、注入故障并核状态/深链 | SINK-ENV | 缺可控Tempo/Langfuse实例及Secret引用配置 | 提供本机隔离可控实例与配置后执行；ReliableFact不得默认外发 | 2026-10-08 |
| 75 | `OJ-SINK-05` | `OJ-SINK` | P1 | BLOCKED | 未配置第三方实例，不把本地Collector当Langfuse/Tempo | 按72可选fan-out合同分别启用、注入故障并核状态/深链 | SINK-ENV | 缺可控Tempo/Langfuse实例及Secret引用配置 | 提供本机隔离可控实例与配置后执行；ReliableFact不得默认外发 | 2026-10-08 |
| 76 | `OJ-SINK-06` | `OJ-SINK` | P1 | BLOCKED | 未配置第三方实例，不把本地Collector当Langfuse/Tempo | 按72可选fan-out合同分别启用、注入故障并核状态/深链 | SINK-ENV | 缺可控Tempo/Langfuse实例及Secret引用配置 | 提供本机隔离可控实例与配置后执行；ReliableFact不得默认外发 | 2026-10-08 |
| 77 | `OJ-STUDIO-01` | `OJ-STUDIO` | — | BLOCKED | SP8后端轨A为BACKEND_PROBE_PASS；本机LowCode/JDBC组件绿仅组件范围 | 按72 D4/N15启动分轨reader并查平台共享API/UI/ACL | R06 | 生产同构DB/可信身份、workflow mode1及查询/UI整链证据缺失 | 提供只读源库及授权映射；mode0和无conversation_id不能伪补，Studio前端仍依用户锁不启动 | 2026-10-08 |
| 78 | `OJ-STUDIO-02` | `OJ-STUDIO` | P0 | BLOCKED | SP8后端轨A为BACKEND_PROBE_PASS；本机LowCode/JDBC组件绿仅组件范围 | 按72 D4/N15启动分轨reader并查平台共享API/UI/ACL | R06 | 生产同构DB/可信身份、workflow mode1及查询/UI整链证据缺失 | 提供只读源库及授权映射；mode0和无conversation_id不能伪补，Studio前端仍依用户锁不启动 | 2026-10-08 |
| 79 | `OJ-STUDIO-03` | `OJ-STUDIO` | P0 | BLOCKED | SP8后端轨A为BACKEND_PROBE_PASS；本机LowCode/JDBC组件绿仅组件范围 | 按72 D4/N15启动分轨reader并查平台共享API/UI/ACL | R06 | 生产同构DB/可信身份、workflow mode1及查询/UI整链证据缺失 | 提供只读源库及授权映射；mode0和无conversation_id不能伪补，Studio前端仍依用户锁不启动 | 2026-10-08 |
| 80 | `OJ-STUDIO-04` | `OJ-STUDIO` | P0 | BLOCKED | SP8后端轨A为BACKEND_PROBE_PASS；本机LowCode/JDBC组件绿仅组件范围 | 按72 D4/N15启动分轨reader并查平台共享API/UI/ACL | R06 | 生产同构DB/可信身份、workflow mode1及查询/UI整链证据缺失 | 提供只读源库及授权映射；mode0和无conversation_id不能伪补，Studio前端仍依用户锁不启动 | 2026-10-08 |
| 81 | `OJ-STUDIO-05` | `OJ-STUDIO` | P1 | BLOCKED | SP8后端轨A为BACKEND_PROBE_PASS；本机LowCode/JDBC组件绿仅组件范围 | 按72 D4/N15启动分轨reader并查平台共享API/UI/ACL | R06 | 生产同构DB/可信身份、workflow mode1及查询/UI整链证据缺失 | 提供只读源库及授权映射；mode0和无conversation_id不能伪补，Studio前端仍依用户锁不启动 | 2026-10-08 |
| 82 | `OJ-STUDIO-06` | `OJ-STUDIO` | P1 | BLOCKED | SP8后端轨A为BACKEND_PROBE_PASS；本机LowCode/JDBC组件绿仅组件范围 | 按72 D4/N15启动分轨reader并查平台共享API/UI/ACL | R06 | 生产同构DB/可信身份、workflow mode1及查询/UI整链证据缺失 | 提供只读源库及授权映射；mode0和无conversation_id不能伪补，Studio前端仍依用户锁不启动 | 2026-10-08 |
| 83 | `OJ-TOPO-01` | `OJ-TOPO` | P0 | NOT_RUN | 1008四包报告及本ID原测试用例；已有切片保留，不代签整案 | 按现行测试用例逐案执行 OJ-TOPO-01 | R12/R17 | 该ID完整步骤与全部判据尚未取齐 | 补齐原案正反例及实际证据后复测；不是环境阻塞，不可顺延为PASS | 2026-10-08 |
| 84 | `OJ-TOPO-02` | `OJ-TOPO` | P0 | NOT_RUN | 1008四包报告及本ID原测试用例；已有切片保留，不代签整案 | 按现行测试用例逐案执行 OJ-TOPO-02 | R12/R17 | 该ID完整步骤与全部判据尚未取齐 | 补齐原案正反例及实际证据后复测；不是环境阻塞，不可顺延为PASS | 2026-10-08 |
| 85 | `OJ-TOPO-03` | `OJ-TOPO` | P0 | NOT_RUN | 1008四包报告及本ID原测试用例；已有切片保留，不代签整案 | 按现行测试用例逐案执行 OJ-TOPO-03 | R12/R17 | 该ID完整步骤与全部判据尚未取齐 | 补齐原案正反例及实际证据后复测；不是环境阻塞，不可顺延为PASS | 2026-10-08 |
| 86 | `OJ-TOPO-04` | `OJ-TOPO` | P0 | NOT_RUN | 1008四包报告及本ID原测试用例；已有切片保留，不代签整案 | 按现行测试用例逐案执行 OJ-TOPO-04 | R12/R17 | 该ID完整步骤与全部判据尚未取齐 | 补齐原案正反例及实际证据后复测；不是环境阻塞，不可顺延为PASS | 2026-10-08 |
| 87 | `OJ-TOPO-05` | `OJ-TOPO` | P1 | NOT_RUN | 1008四包报告及本ID原测试用例；已有切片保留，不代签整案 | 按现行测试用例逐案执行 OJ-TOPO-05 | R12/R17 | 该ID完整步骤与全部判据尚未取齐 | 补齐原案正反例及实际证据后复测；不是环境阻塞，不可顺延为PASS | 2026-10-08 |
| 88 | `OJ-TOPO-06` | `OJ-TOPO` | P1 | NOT_RUN | 1008四包报告及本ID原测试用例；已有切片保留，不代签整案 | 按现行测试用例逐案执行 OJ-TOPO-06 | R12/R17 | 该ID完整步骤与全部判据尚未取齐 | 补齐原案正反例及实际证据后复测；不是环境阻塞，不可顺延为PASS | 2026-10-08 |
| 89 | `OJ-TRACE-01` | `OJ-TRACE` | P0 | NOT_RUN | 1008四包报告及本ID原测试用例；已有切片保留，不代签整案 | 按现行测试用例逐案执行 OJ-TRACE-01 | R12/R17 | 该ID完整步骤与全部判据尚未取齐 | 补齐原案正反例及实际证据后复测；不是环境阻塞，不可顺延为PASS | 2026-10-08 |
| 90 | `OJ-TRACE-02` | `OJ-TRACE` | P0 | NOT_RUN | 1008四包报告及本ID原测试用例；已有切片保留，不代签整案 | 按现行测试用例逐案执行 OJ-TRACE-02 | R12/R17 | 该ID完整步骤与全部判据尚未取齐 | 补齐原案正反例及实际证据后复测；不是环境阻塞，不可顺延为PASS | 2026-10-08 |
| 91 | `OJ-TRACE-03` | `OJ-TRACE` | P0 | NOT_RUN | 1008四包报告及本ID原测试用例；已有切片保留，不代签整案 | 按现行测试用例逐案执行 OJ-TRACE-03 | R12/R17 | 该ID完整步骤与全部判据尚未取齐 | 补齐原案正反例及实际证据后复测；不是环境阻塞，不可顺延为PASS | 2026-10-08 |
| 92 | `OJ-TRACE-04` | `OJ-TRACE` | P0 | NOT_RUN | 1008四包报告及本ID原测试用例；已有切片保留，不代签整案 | 按现行测试用例逐案执行 OJ-TRACE-04 | R12/R17 | 该ID完整步骤与全部判据尚未取齐 | 补齐原案正反例及实际证据后复测；不是环境阻塞，不可顺延为PASS | 2026-10-08 |
| 93 | `OJ-TRACE-05` | `OJ-TRACE` | P1 | NOT_RUN | 1008四包报告及本ID原测试用例；已有切片保留，不代签整案 | 按现行测试用例逐案执行 OJ-TRACE-05 | R12/R17 | 该ID完整步骤与全部判据尚未取齐 | 补齐原案正反例及实际证据后复测；不是环境阻塞，不可顺延为PASS | 2026-10-08 |
| 94 | `OJ-TRACE-06` | `OJ-TRACE` | P1 | NOT_RUN | 1008四包报告及本ID原测试用例；已有切片保留，不代签整案 | 按现行测试用例逐案执行 OJ-TRACE-06 | R12/R17 | 该ID完整步骤与全部判据尚未取齐 | 补齐原案正反例及实际证据后复测；不是环境阻塞，不可顺延为PASS | 2026-10-08 |
