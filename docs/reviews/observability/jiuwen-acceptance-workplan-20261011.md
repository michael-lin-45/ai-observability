# OJ/T0 未签逐案施工矩阵（只读生成）

由 acceptance_remaining.py 读取当前正式账本与用例定义；归类不是判分。原案条件原样保留，不能据此批量签 PASS。

正式统计：{"PASS": 122, "NOT_RUN": 83, "BLOCKED": 24}。

执行条件分类（含 NOT_RUN/BLOCKED）：{"LOCAL": 54, "PHASE2": 22, "EXTERNAL": 18, "LOCAL_DEPENDENCY": 13}。

LOCAL=我方可独立推进，不表示现已通过；LOCAL_DEPENDENCY=需另起本地依赖/延期环境；CONTRACT_REVIEW=先同步旧判据；PHASE2=Studio生产后续；EXTERNAL=真实客户/业务/可选实例条件。

## OJ：94案中的未签项

### OJ-BOM-04 — NOT_RUN / LOCAL

原定义：[OJ-BOM-04](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md:125>)；P0。

```text
| OJ-BOM-04 | 校验 flavor/language/profile 组合 | Python/Java/finance/Studio 四组合唯一；错配启动失败 | P0 |
```

工作线：L1；入口：`test/observability/test_openjiuwen_compatibility_bom.py`。

下一动作：四组合正确/错配及 commit-only 变化分别建隔离 fixture，核实际四元组和退出码；不升级当前 SDK。

必须补齐：四组合/错配启动记录、schema hash、commit 前后四元组；单个正常探针不代全案。

条件：我方本地执行，隔离写入/故障，不清共享库。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### OJ-BOM-05 — NOT_RUN / LOCAL

原定义：[OJ-BOM-05](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md:126>)；P1。

```text
| OJ-BOM-05 | 上游 commit 改变但 schema hash 不变 | 兼容检查通过并记录新四元组，不伪造“完全未变” | P1 |
```

工作线：L1；入口：`test/observability/test_openjiuwen_compatibility_bom.py`。

下一动作：四组合正确/错配及 commit-only 变化分别建隔离 fixture，核实际四元组和退出码；不升级当前 SDK。

必须补齐：四组合/错配启动记录、schema hash、commit 前后四元组；单个正常探针不代全案。

条件：我方本地执行，隔离写入/故障，不清共享库。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### OJ-BOM-06 — NOT_RUN / PHASE2

原定义：[OJ-BOM-06](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md:127>)；P1。

```text
| OJ-BOM-06 | Studio 表结构新增/改型 | schema fingerprint 变化可见，二期 reader 自动停采并告警 | P1 |
```

工作线：L1；入口：`observability/backend/src/test/java/com/observability/studio`。

下一动作：一期轨A已完成不重装；可补源/游标/schema/PII合同，但生产通道需共享query/UI接线及实际源DB，不以SP探针代正式案。

必须补齐：生产同构mode/status/schema、源DB→共享API/UI/ACL、游标/重启/正文治理；合同fixture仅部分证据。

条件：Studio生产DB/schema/允许业务入口；尚缺共享查询/UI整链；后续阶段。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### OJ-E2E-01 — NOT_RUN / LOCAL

原定义：[OJ-E2E-01](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md:292>)；P0。

```text
| OJ-E2E-01 | Python 高码完成一条业务流 | 五页面可从 session→trace→log→metric 往返关联 | P0 |
```

工作线：L2；入口：`test/observability/e2e-native-jiuwen-reconciliation.spec.mjs`。

下一动作：沿原 Swarm 前端触发无资金副作用业务，逐条核原案缺项；保源出站→可靠事实→SQL/API→五页关联。

必须补齐：原应用轮次 ID、agent/tool/LLM/terminal、稳定 fact ref 与各页/指标原始值；采样不代可靠事实。

条件：我方本地执行，隔离写入/故障，不清共享库。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### OJ-E2E-02 — NOT_RUN / LOCAL

原定义：[OJ-E2E-02](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md:293>)；P0。

```text
| OJ-E2E-02 | Java develop 完成等价业务流 | 同上，页面无需 Java 专用分支 | P0 |
```

工作线：L2；入口：`test/observability/e2e-java-jiuwen-original.spec.mjs`。

下一动作：保 .16/930 制品，按原案补三键/PII/语义/运维量负例；Java 本地 Demo 不冒称官方前端。

必须补齐：原服务 HTTP/SSE、三键与 kind 对照、工具/模型正文及源/SQL/API/UI；缺项补专门 fixture。

条件：我方本地执行，隔离写入/故障，不清共享库。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### OJ-E2E-03 — BLOCKED / EXTERNAL

原定义：[OJ-E2E-03](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md:294>)；P0。

```text
| OJ-E2E-03 | finance 转账/交易完成 | 以 terminal receipt/SSE 为成功，观测证据一致 | P0 |
```

工作线：L2；入口：`docs/tests/observability/jiuwen-external-gates-readiness-20261011.md`。

下一动作：等可控Finance环境及交易授权；原Rail/SSE/receipt→可靠事件→平台终态完整对账，不以LLM文字/HTTP200或BankTools stub代成功。

必须补齐：真实沙箱receipt/失败取消定义与源/事实/SQL/API/UI逐轮对账。

条件：用户提供Finance/icbc沙箱、账号与明确交易授权。

已有证据索引（不等于整案通过）：四包报告R01；公共SPI/receipt Profile组件测试已过但无真实交易receipt。

### OJ-E2E-04 — NOT_RUN / LOCAL

原定义：[OJ-E2E-04](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md:295>)；P0。

```text
| OJ-E2E-04 | 同时运行旧手机银行与 OpenJiuwen | 旧大屏/回放/链路/日志无退化且零串数 | P0 |
```

工作线：L2；入口：`test/observability/e2e-jiuwen-page-matrix.spec.mjs`。

下一动作：对照 Python/Java 等价输入，显式比较 canonical 字段及 provenance；旧手机银行仅按原案需求回归，不重演全部历史。

必须补齐：双源轮次/相同语义字段差异表、授权系统隔离、五页往返；已有单源绿不代双源。

条件：我方本地执行，隔离写入/故障，不清共享库。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### OJ-E2E-05 — NOT_RUN / LOCAL

原定义：[OJ-E2E-05](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md:296>)；P1。

```text
| OJ-E2E-05 | 访问一期 Studio 能力 | 全部按合同显示 NOT_IMPLEMENTED/WAITING_SOURCE，原因准确 | P1 |
```

工作线：L2；入口：`test/observability/e2e-system-scope.spec.mjs`。

下一动作：补对应非空页/窄屏/深链/返回/缺信号 fixture；从服务端 meta 到页面逐项验证，不只等页面加载。

必须补齐：URL/授权集合、SQL/API oracle、内容和布局截图；NOT_IMPLEMENTED/WAITING_SOURCE 原因准确。

条件：我方本地执行，隔离写入/故障，不清共享库。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### OJ-E2E-06 — NOT_RUN / LOCAL

原定义：[OJ-E2E-06](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md:297>)；P1。

```text
| OJ-E2E-06 | 浏览器窄屏/深链/返回路径 | 无横向溢出，筛选与返回来源保持，URL 含 system 身份 | P1 |
```

工作线：L2；入口：`test/observability/e2e-system-scope.spec.mjs`。

下一动作：补对应非空页/窄屏/深链/返回/缺信号 fixture；从服务端 meta 到页面逐项验证，不只等页面加载。

必须补齐：URL/授权集合、SQL/API oracle、内容和布局截图；NOT_IMPLEMENTED/WAITING_SOURCE 原因准确。

条件：我方本地执行，隔离写入/故障，不清共享库。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### OJ-INSIGHT-03 — NOT_RUN / LOCAL

原定义：[OJ-INSIGHT-03](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md:281>)；P0。

```text
| OJ-INSIGHT-03 | LLM 不可用/JSON 非法 | 降级规则结果，主链成功且记录原因 | P0 |
```

工作线：L3；入口：`test/observability/e2e-jiuwen-page-matrix.spec.mjs`。

下一动作：隔离配置注入 LLM 不可用/非法 JSON/秘密或 trajectory；核降级、稳定引用及业务写操作为零。

必须补齐：脱敏后的 LLM 请求与降级原因、结论 fact ref、业务配置/交易/Agent 写调用和前后摘要；不输出秘密。

条件：我方本地执行，隔离写入/故障，不清共享库。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### OJ-INSIGHT-04 — NOT_RUN / LOCAL

原定义：[OJ-INSIGHT-04](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md:282>)；P0。

```text
| OJ-INSIGHT-04 | 注入秘密到原始证据 | LLM payload 白名单中无秘密/原文 PII | P0 |
```

工作线：L3；入口：`test/observability/e2e-jiuwen-page-matrix.spec.mjs`。

下一动作：隔离配置注入 LLM 不可用/非法 JSON/秘密或 trajectory；核降级、稳定引用及业务写操作为零。

必须补齐：脱敏后的 LLM 请求与降级原因、结论 fact ref、业务配置/交易/Agent 写调用和前后摘要；不输出秘密。

条件：我方本地执行，隔离写入/故障，不清共享库。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### OJ-INSIGHT-05 — NOT_RUN / LOCAL

原定义：[OJ-INSIGHT-05](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md:283>)；P1。

```text
| OJ-INSIGHT-05 | trajectory/context 证据关联 | 结论引用稳定 fact ref，不复制大段原文 | P1 |
```

工作线：L3；入口：`test/observability/e2e-jiuwen-page-matrix.spec.mjs`。

下一动作：隔离配置注入 LLM 不可用/非法 JSON/秘密或 trajectory；核降级、稳定引用及业务写操作为零。

必须补齐：脱敏后的 LLM 请求与降级原因、结论 fact ref、业务配置/交易/Agent 写调用和前后摘要；不输出秘密。

条件：我方本地执行，隔离写入/故障，不清共享库。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### OJ-INSIGHT-06 — NOT_RUN / LOCAL

原定义：[OJ-INSIGHT-06](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md:284>)；P1。

```text
| OJ-INSIGHT-06 | 洞察请求执行期间监测写操作 | 对业务配置/交易/Agent 0 次写入 | P1 |
```

工作线：L3；入口：`test/observability/e2e-jiuwen-page-matrix.spec.mjs`。

下一动作：隔离配置注入 LLM 不可用/非法 JSON/秘密或 trajectory；核降级、稳定引用及业务写操作为零。

必须补齐：脱敏后的 LLM 请求与降级原因、结论 fact ref、业务配置/交易/Agent 写调用和前后摘要；不输出秘密。

条件：我方本地执行，隔离写入/故障，不清共享库。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### OJ-JAVA-02 — NOT_RUN / LOCAL

原定义：[OJ-JAVA-02](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md:217>)；P0。

```text
| OJ-JAVA-02 | prompt/completion 含 PII | 未被源端不可逆 hash 妨碍回放；我方档④正确掩码 | P0 |
```

工作线：L2；入口：`test/observability/e2e-java-jiuwen-original.spec.mjs`。

下一动作：保 .16/930 制品，按原案补三键/PII/语义/运维量负例；Java 本地 Demo 不冒称官方前端。

必须补齐：原服务 HTTP/SSE、三键与 kind 对照、工具/模型正文及源/SQL/API/UI；缺项补专门 fixture。

条件：我方本地执行，隔离写入/故障，不清共享库。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### OJ-JAVA-03 — NOT_RUN / LOCAL

原定义：[OJ-JAVA-03](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md:218>)；P0。

```text
| OJ-JAVA-03 | 三套会话键 fixture | 均归一到 canonical；冲突按 IDENT-03 拒收 | P0 |
```

工作线：L2；入口：`test/observability/e2e-java-jiuwen-original.spec.mjs`。

下一动作：保 .16/930 制品，按原案补三键/PII/语义/运维量负例；Java 本地 Demo 不冒称官方前端。

必须补齐：原服务 HTTP/SSE、三键与 kind 对照、工具/模型正文及源/SQL/API/UI；缺项补专门 fixture。

条件：我方本地执行，隔离写入/故障，不清共享库。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### OJ-JAVA-04 — NOT_RUN / LOCAL

原定义：[OJ-JAVA-04](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md:219>)；P0。

```text
| OJ-JAVA-04 | 工作流/agent/team spans | semantic kind、父子树、瀑布均正确 | P0 |
```

工作线：L2；入口：`test/observability/e2e-java-jiuwen-original.spec.mjs`。

下一动作：保 .16/930 制品，按原案补三键/PII/语义/运维量负例；Java 本地 Demo 不冒称官方前端。

必须补齐：原服务 HTTP/SSE、三键与 kind 对照、工具/模型正文及源/SQL/API/UI；缺项补专门 fixture。

条件：我方本地执行，隔离写入/故障，不清共享库。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### OJ-JAVA-05 — NOT_RUN / LOCAL

原定义：[OJ-JAVA-05](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md:220>)；P1。

```text
| OJ-JAVA-05 | Java 与 Python 等价 fixture | canonical query 关键字段等价，provenance 有差异 | P1 |
```

工作线：L2；入口：`test/observability/e2e-jiuwen-page-matrix.spec.mjs`。

下一动作：对照 Python/Java 等价输入，显式比较 canonical 字段及 provenance；旧手机银行仅按原案需求回归，不重演全部历史。

必须补齐：双源轮次/相同语义字段差异表、授权系统隔离、五页往返；已有单源绿不代双源。

条件：我方本地执行，隔离写入/故障，不清共享库。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### OJ-JAVA-06 — NOT_RUN / LOCAL

原定义：[OJ-JAVA-06](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md:221>)；P1。

```text
| OJ-JAVA-06 | 只开启 Micrometer 运维指标 | AI 指标保持 WAITING_SOURCE，不以运维量点亮 | P1 |
```

工作线：L2；入口：`test/observability/e2e-java-jiuwen-original.spec.mjs`。

下一动作：保 .16/930 制品，按原案补三键/PII/语义/运维量负例；Java 本地 Demo 不冒称官方前端。

必须补齐：原服务 HTTP/SSE、三键与 kind 对照、工具/模型正文及源/SQL/API/UI；缺项补专门 fixture。

条件：我方本地执行，隔离写入/故障，不清共享库。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### OJ-LIFE-02 — BLOCKED / EXTERNAL

原定义：[OJ-LIFE-02](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md:230>)；P0。

```text
| OJ-LIFE-02 | finance AgentRail 完整生命周期 | 通过 source adapter 产 canonical start/completed/failed/retry 事件，成对且可关联，不假称 finance 原生 OTel | P0 |
```

工作线：L2；入口：`docs/tests/observability/jiuwen-external-gates-readiness-20261011.md`。

下一动作：等可控Finance环境及交易授权；原Rail/SSE/receipt→可靠事件→平台终态完整对账，不以LLM文字/HTTP200或BankTools stub代成功。

必须补齐：真实沙箱receipt/失败取消定义与源/事实/SQL/API/UI逐轮对账。

条件：用户提供Finance/icbc沙箱、账号与明确交易授权。

已有证据索引（不等于整案通过）：四包报告R01；公共SPI/receipt Profile组件测试已过但无真实交易receipt。

### OJ-LIFE-03 — BLOCKED / EXTERNAL

原定义：[OJ-LIFE-03](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md:231>)；P0。

```text
| OJ-LIFE-03 | icbc SSE terminal 与 receipt 成功 | outcome adapter + Profile 产可靠业务终态；HTTP 200/流关闭不直接判成功，最终成功只计一次 | P0 |
```

工作线：L2；入口：`docs/tests/observability/jiuwen-external-gates-readiness-20261011.md`。

下一动作：等可控Finance环境及交易授权；原Rail/SSE/receipt→可靠事件→平台终态完整对账，不以LLM文字/HTTP200或BankTools stub代成功。

必须补齐：真实沙箱receipt/失败取消定义与源/事实/SQL/API/UI逐轮对账。

条件：用户提供Finance/icbc沙箱、账号与明确交易授权。

已有证据索引（不等于整案通过）：四包报告R01；公共SPI/receipt Profile组件测试已过但无真实交易receipt。

### OJ-LIFE-05 — NOT_RUN / LOCAL

原定义：[OJ-LIFE-05](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md:233>)；P1。

```text
| OJ-LIFE-05 | headers/query/path/body 含秘密 | 通用 terminal adapter 治理后无明文，必要传播字段仍可用 | P1 |
```

工作线：L3；入口：`observability/backend/src/test/java/com/observability`。

下一动作：在隔离 H2 与自有后端补原案三信号/身份/冲突/台账/回放完整断言，真实 HTTP、库和查询联验。

必须补齐：原案全部正反样本、ACK/拒收/隔离原因、真实 SQL 与 API；mock 或已有单测只作切片。

条件：我方本地执行，隔离写入/故障，不清共享库。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### OJ-LIFE-06 — NOT_RUN / LOCAL

原定义：[OJ-LIFE-06](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md:234>)；P1。

```text
| OJ-LIFE-06 | 先失败重试后成功且存在空壳工具函数 | 失败 attempt 可见、最终会话成功；工具空壳不重复计数，指标分子分母正确 | P1 |
```

工作线：L3；入口：`observability/backend/src/test/java/com/observability`。

下一动作：在隔离 H2 与自有后端补原案三信号/身份/冲突/台账/回放完整断言，真实 HTTP、库和查询联验。

必须补齐：原案全部正反样本、ACK/拒收/隔离原因、真实 SQL 与 API；mock 或已有单测只作切片。

条件：我方本地执行，隔离写入/故障，不清共享库。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### OJ-LOG-04 — NOT_RUN / LOCAL

原定义：[OJ-LOG-04](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md:197>)；P0。

```text
| OJ-LOG-04 | 日志 message/attributes 含四类 PII | 入库、查询、Redis 摘要无明文 | P0 |
```

工作线：L3；入口：`observability/backend/src/test/java/com/observability`。

下一动作：在隔离 H2 与自有后端补原案三信号/身份/冲突/台账/回放完整断言，真实 HTTP、库和查询联验。

必须补齐：原案全部正反样本、ACK/拒收/隔离原因、真实 SQL 与 API；mock 或已有单测只作切片。

条件：我方本地执行，隔离写入/故障，不清共享库。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### OJ-LOG-05 — NOT_RUN / LOCAL

原定义：[OJ-LOG-05](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md:198>)；P1。

```text
| OJ-LOG-05 | Studio 日志页 | 显示 `WAITING_SOURCE/UPSTREAM_SIGNAL_ABSENT` | P1 |
```

工作线：L2；入口：`test/observability/e2e-system-scope.spec.mjs`。

下一动作：补对应非空页/窄屏/深链/返回/缺信号 fixture；从服务端 meta 到页面逐项验证，不只等页面加载。

必须补齐：URL/授权集合、SQL/API oracle、内容和布局截图；NOT_IMPLEMENTED/WAITING_SOURCE 原因准确。

条件：我方本地执行，隔离写入/故障，不清共享库。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### OJ-METRIC-03 — NOT_RUN / LOCAL

原定义：[OJ-METRIC-03](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md:150>)；P0。

```text
| OJ-METRIC-03 | `gen_ai.client.operation.duration`→RUN-005 与未映射 `jiuwenclaw.request.duration` 均给 1.2 s | RUN-005 为 1200ms 且只转换一次；Jiuwenclaw disposition 为 `WAITING_CATALOG_ID`、指标 readiness/UI 为 `WAITING_SOURCE` 且不写 metric fact；旧“Jiuwenclaw→1200ms”断言已由 `00` R-10 作废 | P0 |
```

工作线：L3；入口：`observability/backend/src/test/java/com/observability/metrics`。

下一动作：按原案固定样本逐项核目录/profile/单位/alias/拒收原因；重启行为在隔离进程验证。

必须补齐：输入→disposition→metric_fact/台账→readiness/UI 明细；合法零与缺数分离，保原版本。

条件：我方本地执行，隔离写入/故障，不清共享库。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### OJ-METRIC-05 — NOT_RUN / LOCAL

原定义：[OJ-METRIC-05](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md:152>)；P1。

```text
| OJ-METRIC-05 | profile 引用未发布目录 ID | 启动失败并列出 ID，不生成 0 卡 | P1 |
```

工作线：L3；入口：`observability/backend/src/test/java/com/observability/metrics`。

下一动作：按原案固定样本逐项核目录/profile/单位/alias/拒收原因；重启行为在隔离进程验证。

必须补齐：输入→disposition→metric_fact/台账→readiness/UI 明细；合法零与缺数分离，保原版本。

条件：我方本地执行，隔离写入/故障，不清共享库。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### OJ-METRIC-06 — NOT_RUN / LOCAL

原定义：[OJ-METRIC-06](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md:153>)；P1。

```text
| OJ-METRIC-06 | Micrometer 运维指标与 AI 指标同批发送 | 分命名空间/目录，业务卡不混入运维量 | P1 |
```

工作线：L3；入口：`observability/backend/src/test/java/com/observability/metrics`。

下一动作：按原案固定样本逐项核目录/profile/单位/alias/拒收原因；重启行为在隔离进程验证。

必须补齐：输入→disposition→metric_fact/台账→readiness/UI 明细；合法零与缺数分离，保原版本。

条件：我方本地执行，隔离写入/故障，不清共享库。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### OJ-PY-01 — NOT_RUN / LOCAL

原定义：[OJ-PY-01](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md:205>)；P0。

```text
| OJ-PY-01 | OTEL_ENABLED 缺省关闭运行探针 | 预检阻断并指出开关，不误报平台无数据 | P0 |
```

工作线：L2；入口：`test/observability/e2e-native-jiuwen-reconciliation.spec.mjs`。

下一动作：沿原 Swarm 前端触发无资金副作用业务，逐条核原案缺项；保源出站→可靠事实→SQL/API→五页关联。

必须补齐：原应用轮次 ID、agent/tool/LLM/terminal、稳定 fact ref 与各页/指标原始值；采样不代可靠事实。

条件：我方本地执行，隔离写入/故障，不清共享库。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### OJ-PY-02 — BLOCKED / EXTERNAL

原定义：[OJ-PY-02](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md:206>)；P0。

```text
| OJ-PY-02 | 客户 Collector 仅 logs pipeline | G-OTEL-1 失败并列 traces/metrics 缺口 | P0 |
```

工作线：L3；入口：`docs/tests/observability/jiuwen-external-gates-readiness-20261011.md`。

下一动作：客户提供实际YAML/ConfigMap、端点及探针权限后逐信号核G-OTEL-1；可先准备本地反例但不代客户签。

必须补齐：实际部署配置/validate、effective endpoint、源canary/平台可见/保原日志管道及同源掩码。

条件：客户Collector实例/配置/网络TLS/允许变更范围。

已有证据索引（不等于整案通过）：本机preflight/Collector通过不代签客户ConfigMap和真实三信号。

### OJ-PY-03 — NOT_RUN / LOCAL

原定义：[OJ-PY-03](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md:207>)；P0。

```text
| OJ-PY-03 | 通过 import_extension 装 bank_obs | 不 fork jiuwenswarm，extension 装载与版本可审计 | P0 |
```

工作线：L2；入口：`test/observability/e2e-native-jiuwen-reconciliation.spec.mjs`。

下一动作：沿原 Swarm 前端触发无资金副作用业务，逐条核原案缺项；保源出站→可靠事实→SQL/API→五页关联。

必须补齐：原应用轮次 ID、agent/tool/LLM/terminal、稳定 fact ref 与各页/指标原始值；采样不代可靠事实。

条件：我方本地执行，隔离写入/故障，不清共享库。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### OJ-PY-04 — NOT_RUN / LOCAL

原定义：[OJ-PY-04](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md:208>)；P0。

```text
| OJ-PY-04 | 一次 agent→tool→llm→terminal 业务流 | trace/session/metric/log/fact 可按 ID 关联 | P0 |
```

工作线：L2；入口：`test/observability/e2e-native-jiuwen-reconciliation.spec.mjs`。

下一动作：沿原 Swarm 前端触发无资金副作用业务，逐条核原案缺项；保源出站→可靠事实→SQL/API→五页关联。

必须补齐：原应用轮次 ID、agent/tool/LLM/terminal、稳定 fact ref 与各页/指标原始值；采样不代可靠事实。

条件：我方本地执行，隔离写入/故障，不清共享库。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### OJ-PY-05 — NOT_RUN / LOCAL

原定义：[OJ-PY-05](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md:209>)；P1。

```text
| OJ-PY-05 | 对方 21 指标 e2e 清单对账 | 每条对应 disposition 与入库/拒收证据 | P1 |
```

工作线：L2；入口：`test/observability/e2e-native-jiuwen-reconciliation.spec.mjs`。

下一动作：沿原 Swarm 前端触发无资金副作用业务，逐条核原案缺项；保源出站→可靠事实→SQL/API→五页关联。

必须补齐：原应用轮次 ID、agent/tool/LLM/terminal、稳定 fact ref 与各页/指标原始值；采样不代可靠事实。

条件：我方本地执行，隔离写入/故障，不清共享库。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### OJ-PY-06 — NOT_RUN / LOCAL

原定义：[OJ-PY-06](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md:210>)；P1。

```text
| OJ-PY-06 | trajectory/context 事件启用 | 进入可靠事实，不进入高基数 metric label | P1 |
```

工作线：L2；入口：`test/observability/e2e-native-jiuwen-reconciliation.spec.mjs`。

下一动作：沿原 Swarm 前端触发无资金副作用业务，逐条核原案缺项；保源出站→可靠事实→SQL/API→五页关联。

必须补齐：原应用轮次 ID、agent/tool/LLM/terminal、稳定 fact ref 与各页/指标原始值；采样不代可靠事实。

条件：我方本地执行，隔离写入/故障，不清共享库。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### OJ-SEC-04 — NOT_RUN / LOCAL

原定义：[OJ-SEC-04](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md:271>)；P0。

```text
| OJ-SEC-04 | 扫描配置/日志/证据产物 | 无真实 key/凭据/内网地址明文 | P0 |
```

工作线：L5；入口：`test/observability/jiuwen_delivery_artifacts_test.py`。

下一动作：冻结交付范围后扫描配置/日志/精选证据，秘密和真实部署地址不得出库；先人工复核误报，不能只扫源码。

必须补齐：逐文件扫描范围/规则版本/脱敏结果/文件SHA；不把本机localhost占位符当生产内网凭据，也不输出命中原文。

条件：我方本地执行，隔离写入/故障，不清共享库。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### OJ-SEC-06 — NOT_RUN / LOCAL_DEPENDENCY

原定义：[OJ-SEC-06](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md:273>)；P1。

```text
| OJ-SEC-06 | Java regex 规则生成 Collector 配置 | RE2 不含 lookaround，validate 成功且 canary 一致 | P1 |
```

工作线：L3；入口：`test/observability/fixtures/native-reconciliation-collector.yaml`。

下一动作：使用自有隔离 Collector/Redis，补同源 canary、RE2 validate、环境 insert 或失败重试；不故障注入共享库。

必须补齐：配置 validate 退出码、同 canary 三信号源/库/Redis/查询值及重试/台账；不替客户 G-OTEL-1。

条件：本地 Collector 二进制/隔离端口；涉及摘要须隔离 Redis。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### OJ-SESSION-03 — NOT_RUN / LOCAL

原定义：[OJ-SESSION-03](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md:185>)；P0。

```text
| OJ-SESSION-03 | 业务失败后 sibling retry 成功、root 成功 | 标记恢复成功，不误判终态超时 | P0 |
```

工作线：L3；入口：`observability/backend/src/test/java/com/observability`。

下一动作：在隔离 H2 与自有后端补原案三信号/身份/冲突/台账/回放完整断言，真实 HTTP、库和查询联验。

必须补齐：原案全部正反样本、ACK/拒收/隔离原因、真实 SQL 与 API；mock 或已有单测只作切片。

条件：我方本地执行，隔离写入/故障，不清共享库。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### OJ-SESSION-05 — NOT_RUN / LOCAL

原定义：[OJ-SESSION-05](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md:187>)；P1。

```text
| OJ-SESSION-05 | context commit→compaction→next turn | 回放可追溯因果引用与实际上下文版本 | P1 |
```

工作线：L2；入口：`test/observability/e2e-native-jiuwen-reconciliation.spec.mjs`。

下一动作：沿原 Swarm 前端触发无资金副作用业务，逐条核原案缺项；保源出站→可靠事实→SQL/API→五页关联。

必须补齐：原应用轮次 ID、agent/tool/LLM/terminal、稳定 fact ref 与各页/指标原始值；采样不代可靠事实。

条件：我方本地执行，隔离写入/故障，不清共享库。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### OJ-SESSION-06 — NOT_RUN / LOCAL

原定义：[OJ-SESSION-06](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md:188>)；P1。

```text
| OJ-SESSION-06 | 坏 payload 与正常事件同批 | 坏项隔离，正常项继续，quarantine 可查 | P1 |
```

工作线：L3；入口：`observability/backend/src/test/java/com/observability`。

下一动作：在隔离 H2 与自有后端补原案三信号/身份/冲突/台账/回放完整断言，真实 HTTP、库和查询联验。

必须补齐：原案全部正反样本、ACK/拒收/隔离原因、真实 SQL 与 API；mock 或已有单测只作切片。

条件：我方本地执行，隔离写入/故障，不清共享库。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### OJ-SINK-01 — NOT_RUN / LOCAL

原定义：[OJ-SINK-01](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md:305>)；P0。

```text
| OJ-SINK-01 | external sink 全部 disabled，运行完整 trace | 零外部网络调用；本地 trace/metric/log/fact 与五页面均正常 | P0 |
```

工作线：L3；入口：`test/observability/e2e-native-jiuwen-reconciliation.spec.mjs`。

下一动作：保持全部external sink disabled，记录外发目标/调用为0，同时跑原生完整链及五页；不能只看配置disabled。

必须补齐：外发网络观测、完整本地trace/metric/log/fact/五页面同轮证据。

条件：我方本地执行，隔离写入/故障，不清共享库。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### OJ-SINK-02 — BLOCKED / EXTERNAL

原定义：[OJ-SINK-02](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md:306>)；P0。

```text
| OJ-SINK-02 | 开启 local + Tempo + Langfuse fan-out，发送同一 trace | 本地只入一次；两个 sink 收到同 trace identity；ReliableFact 默认未外发 | P0 |
```

工作线：L3；入口：`docs/tests/observability/jiuwen-external-gates-readiness-20261011.md`。

下一动作：先决定本期是否启用及可控实例，再核fan-out/单sink故障/PII/版本/深链；ReliableFact不默认外发。

必须补齐：同trace identity本地一次/两个sink回执、降级ledger、掩码与实际深链；不把模拟sink算客户通过。

条件：用户选择可选能力并提供或授权本地自建Tempo/Langfuse实例。

已有证据索引（不等于整案通过）：未配置第三方实例，不把本地Collector当Langfuse/Tempo。

### OJ-SINK-03 — BLOCKED / EXTERNAL

原定义：[OJ-SINK-03](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md:307>)；P0。

```text
| OJ-SINK-03 | Tempo/Langfuse 超时、5xx、队列满与熔断 | 本地摄入/查询成功；单 sink 标 `EXTERNAL_SINK_DEGRADED`，ledger 可查 retry/backlog/drop/lastSuccess | P0 |
```

工作线：L3；入口：`docs/tests/observability/jiuwen-external-gates-readiness-20261011.md`。

下一动作：先决定本期是否启用及可控实例，再核fan-out/单sink故障/PII/版本/深链；ReliableFact不默认外发。

必须补齐：同trace identity本地一次/两个sink回执、降级ledger、掩码与实际深链；不把模拟sink算客户通过。

条件：用户选择可选能力并提供或授权本地自建Tempo/Langfuse实例。

已有证据索引（不等于整案通过）：未配置第三方实例，不把本地Collector当Langfuse/Tempo。

### OJ-SINK-04 — BLOCKED / EXTERNAL

原定义：[OJ-SINK-04](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md:308>)；P0。

```text
| OJ-SINK-04 | prompt/tool/log 属性注入四类 PII 与假 secret | fan-out 前已掩码；配置、日志、ledger、证据均无凭据明文，只保留 Secret 引用 | P0 |
```

工作线：L3；入口：`docs/tests/observability/jiuwen-external-gates-readiness-20261011.md`。

下一动作：先决定本期是否启用及可控实例，再核fan-out/单sink故障/PII/版本/深链；ReliableFact不默认外发。

必须补齐：同trace identity本地一次/两个sink回执、降级ledger、掩码与实际深链；不把模拟sink算客户通过。

条件：用户选择可选能力并提供或授权本地自建Tempo/Langfuse实例。

已有证据索引（不等于整案通过）：未配置第三方实例，不把本地Collector当Langfuse/Tempo。

### OJ-SINK-05 — BLOCKED / EXTERNAL

原定义：[OJ-SINK-05](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md:309>)；P1。

```text
| OJ-SINK-05 | 用 Langfuse v3 fixture 与当前 OTLP 属性 Profile 分别验证 session/input/output/tags | 按 profile/version 正确投影；`session.id`/`langfuse.session.id` 不互猜，未知版本停单 sink 并记 `EXTERNAL_SINK_SCHEMA_MISMATCH` | P1 |
```

工作线：L3；入口：`docs/tests/observability/jiuwen-external-gates-readiness-20261011.md`。

下一动作：先决定本期是否启用及可控实例，再核fan-out/单sink故障/PII/版本/深链；ReliableFact不默认外发。

必须补齐：同trace identity本地一次/两个sink回执、降级ledger、掩码与实际深链；不把模拟sink算客户通过。

条件：用户选择可选能力并提供或授权本地自建Tempo/Langfuse实例。

已有证据索引（不等于整案通过）：未配置第三方实例，不把本地Collector当Langfuse/Tempo。

### OJ-SINK-06 — BLOCKED / EXTERNAL

原定义：[OJ-SINK-06](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md:310>)；P1。

```text
| OJ-SINK-06 | 查看 Trace 详情 Provider 状态与外部深链 | 显示来源、最后成功、采样/保留提示；深链定位同一 trace/session，不静默合并不同 Provider 数量 | P1 |
```

工作线：L3；入口：`docs/tests/observability/jiuwen-external-gates-readiness-20261011.md`。

下一动作：先决定本期是否启用及可控实例，再核fan-out/单sink故障/PII/版本/深链；ReliableFact不默认外发。

必须补齐：同trace identity本地一次/两个sink回执、降级ledger、掩码与实际深链；不把模拟sink算客户通过。

条件：用户选择可选能力并提供或授权本地自建Tempo/Langfuse实例。

已有证据索引（不等于整案通过）：未配置第三方实例，不把本地Collector当Langfuse/Tempo。

### OJ-STUDIO-01 — BLOCKED / PHASE2

原定义：[OJ-STUDIO-01](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md:257>)；P0。

```text
| OJ-STUDIO-01 | mode=0/2 与 mode=1 混合 | 仅 mode=1 入生产；被挡条数可见 | P0 |
```

工作线：L1；入口：`observability/backend/src/test/java/com/observability/studio`。

下一动作：一期轨A已完成不重装；可补源/游标/schema/PII合同，但生产通道需共享query/UI接线及实际源DB，不以SP探针代正式案。

必须补齐：生产同构mode/status/schema、源DB→共享API/UI/ACL、游标/重启/正文治理；合同fixture仅部分证据。

条件：Studio生产DB/schema/允许业务入口；尚缺共享查询/UI整链；后续阶段。

已有证据索引（不等于整案通过）：SP8后端轨A为BACKEND_PROBE_PASS；本机LowCode/JDBC组件绿仅组件范围。

### OJ-STUDIO-02 — BLOCKED / PHASE2

原定义：[OJ-STUDIO-02](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md:258>)；P0。

```text
| OJ-STUDIO-02 | input/output/attributes 含四类 PII | 第二 ingest 出口独立掩码，无明文 | P0 |
```

工作线：L1；入口：`observability/backend/src/test/java/com/observability/studio`。

下一动作：一期轨A已完成不重装；可补源/游标/schema/PII合同，但生产通道需共享query/UI接线及实际源DB，不以SP探针代正式案。

必须补齐：生产同构mode/status/schema、源DB→共享API/UI/ACL、游标/重启/正文治理；合同fixture仅部分证据。

条件：Studio生产DB/schema/允许业务入口；尚缺共享查询/UI整链；后续阶段。

已有证据索引（不等于整案通过）：SP8后端轨A为BACKEND_PROBE_PASS；本机LowCode/JDBC组件绿仅组件范围。

### OJ-STUDIO-03 — BLOCKED / PHASE2

原定义：[OJ-STUDIO-03](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md:259>)；P0。

```text
| OJ-STUDIO-03 | summary 成功、detail 暂缺 | 不提交游标；quarantine/重试后原子投影 | P0 |
```

工作线：L1；入口：`observability/backend/src/test/java/com/observability/studio`。

下一动作：一期轨A已完成不重装；可补源/游标/schema/PII合同，但生产通道需共享query/UI接线及实际源DB，不以SP探针代正式案。

必须补齐：生产同构mode/status/schema、源DB→共享API/UI/ACL、游标/重启/正文治理；合同fixture仅部分证据。

条件：Studio生产DB/schema/允许业务入口；尚缺共享查询/UI整链；后续阶段。

已有证据索引（不等于整案通过）：SP8后端轨A为BACKEND_PROBE_PASS；本机LowCode/JDBC组件绿仅组件范围。

### OJ-STUDIO-04 — BLOCKED / PHASE2

原定义：[OJ-STUDIO-04](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md:260>)；P0。

```text
| OJ-STUDIO-04 | source/component/loop 字段 | 正确投影结构树与 topology，loop 不串行造假 | P0 |
```

工作线：L1；入口：`observability/backend/src/test/java/com/observability/studio`。

下一动作：一期轨A已完成不重装；可补源/游标/schema/PII合同，但生产通道需共享query/UI接线及实际源DB，不以SP探针代正式案。

必须补齐：生产同构mode/status/schema、源DB→共享API/UI/ACL、游标/重启/正文治理；合同fixture仅部分证据。

条件：Studio生产DB/schema/允许业务入口；尚缺共享查询/UI整链；后续阶段。

已有证据索引（不等于整案通过）：SP8后端轨A为BACKEND_PROBE_PASS；本机LowCode/JDBC组件绿仅组件范围。

### OJ-STUDIO-05 — BLOCKED / PHASE2

原定义：[OJ-STUDIO-05](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md:261>)；P1。

```text
| OJ-STUDIO-05 | status=interrupted/start/running | 不进成功/失败与终态时长，状态单独可见 | P1 |
```

工作线：L1；入口：`observability/backend/src/test/java/com/observability/studio`。

下一动作：一期轨A已完成不重装；可补源/游标/schema/PII合同，但生产通道需共享query/UI接线及实际源DB，不以SP探针代正式案。

必须补齐：生产同构mode/status/schema、源DB→共享API/UI/ACL、游标/重启/正文治理；合同fixture仅部分证据。

条件：Studio生产DB/schema/允许业务入口；尚缺共享查询/UI整链；后续阶段。

已有证据索引（不等于整案通过）：SP8后端轨A为BACKEND_PROBE_PASS；本机LowCode/JDBC组件绿仅组件范围。

### OJ-STUDIO-06 — BLOCKED / PHASE2

原定义：[OJ-STUDIO-06](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md:262>)；P1。

```text
| OJ-STUDIO-06 | reader 重启与重复窗口 | 游标幂等，无重复 span/metric/fact | P1 |
```

工作线：L1；入口：`observability/backend/src/test/java/com/observability/studio`。

下一动作：一期轨A已完成不重装；可补源/游标/schema/PII合同，但生产通道需共享query/UI接线及实际源DB，不以SP探针代正式案。

必须补齐：生产同构mode/status/schema、源DB→共享API/UI/ACL、游标/重启/正文治理；合同fixture仅部分证据。

条件：Studio生产DB/schema/允许业务入口；尚缺共享查询/UI整链；后续阶段。

已有证据索引（不等于整案通过）：SP8后端轨A为BACKEND_PROBE_PASS；本机LowCode/JDBC组件绿仅组件范围。

### OJ-TOPO-04 — NOT_RUN / LOCAL

原定义：[OJ-TOPO-04](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md:175>)；P0。

```text
| OJ-TOPO-04 | 推断边存在 | 仅以虚线/推断标识，不计事实路径 | P0 |
```

工作线：L2；入口：`test/observability/e2e-system-scope.spec.mjs`。

下一动作：补对应非空页/窄屏/深链/返回/缺信号 fixture；从服务端 meta 到页面逐项验证，不只等页面加载。

必须补齐：URL/授权集合、SQL/API oracle、内容和布局截图；NOT_IMPLEMENTED/WAITING_SOURCE 原因准确。

条件：我方本地执行，隔离写入/故障，不清共享库。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### OJ-TOPO-05 — NOT_RUN / LOCAL

原定义：[OJ-TOPO-05](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md:176>)；P1。

```text
| OJ-TOPO-05 | loop/并行节点 | 不强画串行先后；loop 次数与 node identity 保留 | P1 |
```

工作线：L2；入口：`test/observability/e2e-system-scope.spec.mjs`。

下一动作：补对应非空页/窄屏/深链/返回/缺信号 fixture；从服务端 meta 到页面逐项验证，不只等页面加载。

必须补齐：URL/授权集合、SQL/API oracle、内容和布局截图；NOT_IMPLEMENTED/WAITING_SOURCE 原因准确。

条件：我方本地执行，隔离写入/故障，不清共享库。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### OJ-TOPO-06 — NOT_RUN / LOCAL

原定义：[OJ-TOPO-06](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md:177>)；P1。

```text
| OJ-TOPO-06 | 一期访问 Studio 动态路径 | 返回 `NOT_IMPLEMENTED/CHANNEL_NOT_BUILT`，非空图/非 0 | P1 |
```

工作线：L2；入口：`test/observability/e2e-system-scope.spec.mjs`。

下一动作：补对应非空页/窄屏/深链/返回/缺信号 fixture；从服务端 meta 到页面逐项验证，不只等页面加载。

必须补齐：URL/授权集合、SQL/API oracle、内容和布局截图；NOT_IMPLEMENTED/WAITING_SOURCE 原因准确。

条件：我方本地执行，隔离写入/故障，不清共享库。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### OJ-TRACE-05 — NOT_RUN / LOCAL

原定义：[OJ-TRACE-05](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试用例-0927.md:163>)；P1。

```text
| OJ-TRACE-05 | Python repr 与 Java JSON 属性各一条 | 按 flavor 正确解析，互不误用 parser | P1 |
```

工作线：L2；入口：`test/observability/e2e-system-scope.spec.mjs`。

下一动作：补对应非空页/窄屏/深链/返回/缺信号 fixture；从服务端 meta 到页面逐项验证，不只等页面加载。

必须补齐：URL/授权集合、SQL/API oracle、内容和布局截图；NOT_IMPLEMENTED/WAITING_SOURCE 原因准确。

条件：我方本地执行，隔离写入/故障，不清共享库。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

## T0：135案中的未签项

### TC-ADM-01 — NOT_RUN / LOCAL

原定义：[TC-ADM-01](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md:110>)；P0。

```text
| ADM-01 | 双系统各跑一轮全场景 | 查询 `metric_fact WHERE metric_id IS NULL` | **0 行** | **P0** |
```

工作线：L3；入口：`observability/backend/src/test/java/com/observability`。

下一动作：在隔离 H2 与自有后端补原案三信号/身份/冲突/台账/回放完整断言，真实 HTTP、库和查询联验。

必须补齐：原案全部正反样本、ACK/拒收/隔离原因、真实 SQL 与 API；mock 或已有单测只作切片。

条件：我方本地执行，隔离写入/故障，不清共享库。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### TC-CODE-08 — NOT_RUN / LOCAL_DEPENDENCY

原定义：[TC-CODE-08](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md:227>)；P1。

```text
| CODE-08 | 种子与 NULL 语义 | ① 多个 `upstream_system_code IS NULL` 的系统可并存（NULL 不参与唯一性，H2/MySQL 一致）；② `56 §A1` 种子为**显式列清单**，加列后 `mbank-demo` 各行落位正确（无位置化错位） | P1 |
```

工作线：L1；入口：`observability/backend/src/test/java/com/observability/ingest/SystemResolverSystemCodeTest.java`。

下一动作：先核 H2 显式列种子/NULL 唯一性；MySQL 一致性按用户延期保未验，不安装以凑全绿。

必须补齐：H2 正反例与种子实际落位；MySQL 真实结果另列，不用 H2 代签。

条件：MySQL 演练用户已延期；全案仍含该条件。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### TC-FP-06 — NOT_RUN / LOCAL_DEPENDENCY

原定义：[TC-FP-06](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md:79>)；P0。

```text
| FP-06 | `metrics_agg` 与 Redis 兼容层 | 双系统同指标写入 | `metrics_agg` 聚合桶按 `system_key` 分开，数值不合并；Redis key 前缀含 system | **P0** |
```

工作线：L3；入口：`observability/backend/src/test/java/com/observability/metrics/CachedMetricQueryServiceTest.java`。

下一动作：隔离启用 Redis 连续同参/跨系统请求，读取实际 key/hit/聚合桶；SQL-only 手工栈不能签缓存。

必须补齐：A/B 同指标数值、system 前缀、第二次命中、metrics_agg；不污染共享缓存。

条件：隔离 Redis；明确启用缓存的测试 profile。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### TC-GATE-01 — BLOCKED / EXTERNAL

原定义：[TC-GATE-01](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md:283>)；P0。

```text
| GATE-01 | **只配 logs 管道 ⇒ 必须判不通过** | 按 EE 原模板部署（`service.pipelines` 仅 `logs`），打一条探针请求 ⇒ 我方链路页**看不到该 trace**、指标全景看不到该点；此时 G-OTEL-1 检查脚本**必须输出不通过 + 缺失管道清单**，**禁止静默通过**（静默通过即 P0：现场会被误判成我方平台缺陷） | **P0** |
```

工作线：L3；入口：`docs/tests/observability/jiuwen-external-gates-readiness-20261011.md`。

下一动作：客户提供实际YAML/ConfigMap、端点及探针权限后逐信号核G-OTEL-1；可先准备本地反例但不代客户签。

必须补齐：实际部署配置/validate、effective endpoint、源canary/平台可见/保原日志管道及同源掩码。

条件：客户Collector实例/配置/网络TLS/允许变更范围。

已有证据索引（不等于整案通过）：本机preflight/Collector通过不代签客户ConfigMap和真实三信号。

### TC-GATE-02 — BLOCKED / EXTERNAL

原定义：[TC-GATE-02](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md:284>)；P0。

```text
| GATE-02 | **三信号端点分叉 ⇒ 必须判不通过** | 只配 `OTEL_EXPORTER_OTLP_TRACES_ENDPOINT`（不设 METRICS/LOGS 端点）⇒ 三信号 effective endpoint 不同一处，G-OTEL-1 判**不通过**并点名分叉信号；补全三条 `OTEL_EXPORTER_OTLP_{TRACES,METRICS,LOGS}_ENDPOINT` 且同指我方链路后复测才转通过 | **P0** |
```

工作线：L3；入口：`docs/tests/observability/jiuwen-external-gates-readiness-20261011.md`。

下一动作：客户提供实际YAML/ConfigMap、端点及探针权限后逐信号核G-OTEL-1；可先准备本地反例但不代客户签。

必须补齐：实际部署配置/validate、effective endpoint、源canary/平台可见/保原日志管道及同源掩码。

条件：客户Collector实例/配置/网络TLS/允许变更范围。

已有证据索引（不等于整案通过）：本机preflight/Collector通过不代签客户ConfigMap和真实三信号。

### TC-GATE-03 — BLOCKED / EXTERNAL

原定义：[TC-GATE-03](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md:285>)；P1。

```text
| GATE-03 | 管道存在性双查 | ① `otelcol-contrib validate` 对交付 YAML 退出码 0；② 对 ConfigMap 做 grep 断言 `service.pipelines` 同时含 `traces` 与 `metrics` 两条 ⇒ **两者都要**，只做其一视为闸门未过 | P1 |
```

工作线：L3；入口：`docs/tests/observability/jiuwen-external-gates-readiness-20261011.md`。

下一动作：客户提供实际YAML/ConfigMap、端点及探针权限后逐信号核G-OTEL-1；可先准备本地反例但不代客户签。

必须补齐：实际部署配置/validate、effective endpoint、源canary/平台可见/保原日志管道及同源掩码。

条件：客户Collector实例/配置/网络TLS/允许变更范围。

已有证据索引（不等于整案通过）：本机preflight/Collector通过不代签客户ConfigMap和真实三信号。

### TC-GATE-04 — BLOCKED / EXTERNAL

原定义：[TC-GATE-04](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md:286>)；P0。

```text
| GATE-04 | 端到端才算过 | 闸门通过判据必须含"探针端到端可见"：链路页能看到该 trace、指标全景能看到该点 ⇒ **只看配置文件通过不算通过** | **P0** |
```

工作线：L3；入口：`docs/tests/observability/jiuwen-external-gates-readiness-20261011.md`。

下一动作：客户提供实际YAML/ConfigMap、端点及探针权限后逐信号核G-OTEL-1；可先准备本地反例但不代客户签。

必须补齐：实际部署配置/validate、effective endpoint、源canary/平台可见/保原日志管道及同源掩码。

条件：客户Collector实例/配置/网络TLS/允许变更范围。

已有证据索引（不等于整案通过）：本机preflight/Collector通过不代签客户ConfigMap和真实三信号。

### TC-GATE-05 — BLOCKED / EXTERNAL

原定义：[TC-GATE-05](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md:287>)；P0。

```text
| GATE-05 | 不接管时的显示口径 | 客户坚持只用对方内置栈（`ENABLE_EXTERNAL_OTEL=true` 关掉我方侧）⇒ 本项目五能力的"链路追踪 / 指标全景"卡显示 **`NOT_IMPLEMENTED`**，**不得以 0 或空值出现在大屏**（I-4） | **P0** |
```

工作线：L3；入口：`docs/tests/observability/jiuwen-external-gates-readiness-20261011.md`。

下一动作：客户提供实际YAML/ConfigMap、端点及探针权限后逐信号核G-OTEL-1；可先准备本地反例但不代客户签。

必须补齐：实际部署配置/validate、effective endpoint、源canary/平台可见/保原日志管道及同源掩码。

条件：客户Collector实例/配置/网络TLS/允许变更范围。

已有证据索引（不等于整案通过）：本机preflight/Collector通过不代签客户ConfigMap和真实三信号。

### TC-GATE-06 — BLOCKED / EXTERNAL

原定义：[TC-GATE-06](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md:288>)；P1。

```text
| GATE-06 | 开关顺序 | `OTEL_ENABLED=true` 之前 G-OTEL-1 未过 ⇒ 部署脚本必须阻断（非零退出 + 可读原因）；不得"先开着再说" | P1 |
```

工作线：L3；入口：`docs/tests/observability/jiuwen-external-gates-readiness-20261011.md`。

下一动作：客户提供实际YAML/ConfigMap、端点及探针权限后逐信号核G-OTEL-1；可先准备本地反例但不代客户签。

必须补齐：实际部署配置/validate、effective endpoint、源canary/平台可见/保原日志管道及同源掩码。

条件：客户Collector实例/配置/网络TLS/允许变更范围。

已有证据索引（不等于整案通过）：本机preflight/Collector通过不代签客户ConfigMap和真实三信号。

### TC-GATE-07 — BLOCKED / EXTERNAL

原定义：[TC-GATE-07](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md:289>)；P1。

```text
| GATE-07 | 出口指向与编码 | 两条管道 exporter 指向我方出口：直连我方 `/v1/{traces,metrics}` 时 `encoding: json` 必须生效；以 protobuf 直连得 **415**（§E3 既有语义），故 Java 侧不得直连、须经我方 Collector 转发 | P1 |
```

工作线：L3；入口：`docs/tests/observability/jiuwen-external-gates-readiness-20261011.md`。

下一动作：客户提供实际YAML/ConfigMap、端点及探针权限后逐信号核G-OTEL-1；可先准备本地反例但不代客户签。

必须补齐：实际部署配置/validate、effective endpoint、源canary/平台可见/保原日志管道及同源掩码。

条件：客户Collector实例/配置/网络TLS/允许变更范围。

已有证据索引（不等于整案通过）：本机preflight/Collector通过不代签客户ConfigMap和真实三信号。

### TC-GATE-08 — BLOCKED / EXTERNAL

原定义：[TC-GATE-08](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md:290>)；P1。

```text
| GATE-08 | 可替换 YAML 不回归 | 落地 `56 §F1` YAML 后：`logs`→Loki 管道**保留**（对方审计/日志链路不被我方替换动作打断），`traces`/`metrics` 两条进我方出口 ⇒ 三信号各验一条 | P1 |
```

工作线：L3；入口：`docs/tests/observability/jiuwen-external-gates-readiness-20261011.md`。

下一动作：客户提供实际YAML/ConfigMap、端点及探针权限后逐信号核G-OTEL-1；可先准备本地反例但不代客户签。

必须补齐：实际部署配置/validate、effective endpoint、源canary/平台可见/保原日志管道及同源掩码。

条件：客户Collector实例/配置/网络TLS/允许变更范围。

已有证据索引（不等于整案通过）：本机preflight/Collector通过不代签客户ConfigMap和真实三信号。

### TC-GATE-09 — BLOCKED / EXTERNAL

原定义：[TC-GATE-09](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md:291>)；P1。

```text
| GATE-09 | YAML 与后端规则同源 | 该 YAML 的 PII `replace_pattern` 清单由 `56 §D0.1` **同源生成**（同一 canary 两侧一致，回归 SEC-08 的低码/客户侧版本），且 RE2 约束满足：出现 `(?<!` / `(?!` 即 `validate` 失败（DD-19） | P1 |
```

工作线：L3；入口：`docs/tests/observability/jiuwen-external-gates-readiness-20261011.md`。

下一动作：客户提供实际YAML/ConfigMap、端点及探针权限后逐信号核G-OTEL-1；可先准备本地反例但不代客户签。

必须补齐：实际部署配置/validate、effective endpoint、源canary/平台可见/保原日志管道及同源掩码。

条件：客户Collector实例/配置/网络TLS/允许变更范围。

已有证据索引（不等于整案通过）：本机preflight/Collector通过不代签客户ConfigMap和真实三信号。

### TC-KEY-09 — NOT_RUN / LOCAL

原定义：[TC-KEY-09](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md:210>)；P0。

```text
| KEY-09 | `gen_ai.client.operation.duration`（已批准映射 RUN-005）与 `jiuwenclaw.request.duration`（无批准目录 ID）各给 1.2 s 直方图 | RUN-005 样本为 **1200ms** 且只转换一次；Jiuwenclaw 样本不写入 metric fact，disposition 为 `WAITING_CATALOG_ID`、指标 readiness/UI 为 `WAITING_SOURCE`，不得借 RUN-005/REL-001 映射，也不得在大屏/详情伪造数值 | **P0** |
```

工作线：L3；入口：`observability/backend/src/test/java/com/observability/metrics`。

下一动作：按原案固定样本逐项核目录/profile/单位/alias/拒收原因；重启行为在隔离进程验证。

必须补齐：输入→disposition→metric_fact/台账→readiness/UI 明细；合法零与缺数分离，保原版本。

条件：我方本地执行，隔离写入/故障，不清共享库。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### TC-KEY-10 — NOT_RUN / LOCAL

原定义：[TC-KEY-10](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md:211>)；P0。

```text
| KEY-10 | 未登记落点的 `jiuwenclaw.*` 时长 | 指标 readiness/UI 保持 `WAITING_SOURCE`（其 disposition 按逐项清单，例如 `jiuwenclaw.request.duration` 为 `WAITING_CATALOG_ID`），**不得**渲染为 0 或空值（I-4） | **P0** |
```

工作线：L3；入口：`observability/backend/src/test/java/com/observability/metrics`。

下一动作：按原案固定样本逐项核目录/profile/单位/alias/拒收原因；重启行为在隔离进程验证。

必须补齐：输入→disposition→metric_fact/台账→readiness/UI 明细；合法零与缺数分离，保原版本。

条件：我方本地执行，隔离写入/故障，不清共享库。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### TC-LCSEC-01 — NOT_RUN / PHASE2

原定义：[TC-LCSEC-01](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md:268>)；P0。

```text
| LCSEC-01 | `trace_detail.input` | 手机号 / 身份证 / 银行卡 / 密钥四类 PII 的掩码形态符合 `56 §D0.1`（3+4、3+4、4+4、`[REDACTED_KEY]`），**无原文残留**；对方侧只有 `_truncate_data` 长度截断 ⇒ 不得把"截断"当"已脱敏" | **P0** |
```

工作线：L1；入口：`observability/backend/src/test/java/com/observability/studio`。

下一动作：一期轨A已完成不重装；可补源/游标/schema/PII合同，但生产通道需共享query/UI接线及实际源DB，不以SP探针代正式案。

必须补齐：生产同构mode/status/schema、源DB→共享API/UI/ACL、游标/重启/正文治理；合同fixture仅部分证据。

条件：Studio生产DB/schema/允许业务入口；尚缺共享查询/UI整链；后续阶段。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### TC-LCSEC-02 — NOT_RUN / PHASE2

原定义：[TC-LCSEC-02](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md:269>)；P0。

```text
| LCSEC-02 | `trace_detail.output` | 同 LCSEC-01（`output` 在 MySQL 下是 LONGTEXT，长文本尾部不得因长度截断而漏掩） | **P0** |
```

工作线：L1；入口：`observability/backend/src/test/java/com/observability/studio`。

下一动作：一期轨A已完成不重装；可补源/游标/schema/PII合同，但生产通道需共享query/UI接线及实际源DB，不以SP探针代正式案。

必须补齐：生产同构mode/status/schema、源DB→共享API/UI/ACL、游标/重启/正文治理；合同fixture仅部分证据。

条件：Studio生产DB/schema/允许业务入口；尚缺共享查询/UI整链；后续阶段。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### TC-LCSEC-03 — NOT_RUN / PHASE2

原定义：[TC-LCSEC-03](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md:270>)；P0。

```text
| LCSEC-03 | `trace_detail.attributes`（JSON） | 掩码**递归进入嵌套层**（JSON 内的字符串值同样命中），属性结构与键名不被破坏；`mode≠1` 与 `mode==1` 两条记录的 attributes 同等处理 | **P0** |
```

工作线：L1；入口：`observability/backend/src/test/java/com/observability/studio`。

下一动作：一期轨A已完成不重装；可补源/游标/schema/PII合同，但生产通道需共享query/UI接线及实际源DB，不以SP探针代正式案。

必须补齐：生产同构mode/status/schema、源DB→共享API/UI/ACL、游标/重启/正文治理；合同fixture仅部分证据。

条件：Studio生产DB/schema/允许业务入口；尚缺共享查询/UI整链；后续阶段。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### TC-LCSEC-04 — NOT_RUN / PHASE2

原定义：[TC-LCSEC-04](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md:271>)；P0。

```text
| LCSEC-04 | **反向：不过度脱敏** | 注入不含 PII 的普通业务对话正文（低码节点问答）⇒ `input`/`output`/`attributes` **原样入库并可见**，姓名/住址/邮箱本期不处理，19 位订单号/流水号/时间戳不被误掩；整段被替换为 `***` 即判 P0 | **P0** |
```

工作线：L1；入口：`observability/backend/src/test/java/com/observability/studio`。

下一动作：一期轨A已完成不重装；可补源/游标/schema/PII合同，但生产通道需共享query/UI接线及实际源DB，不以SP探针代正式案。

必须补齐：生产同构mode/status/schema、源DB→共享API/UI/ACL、游标/重启/正文治理；合同fixture仅部分证据。

条件：Studio生产DB/schema/允许业务入口；尚缺共享查询/UI整链；后续阶段。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### TC-LCSEC-06 — NOT_RUN / PHASE2

原定义：[TC-LCSEC-06](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md:273>)；P0。

```text
| LCSEC-06 | 第二条通道的独立性 | 该通道**不经 OTLP 入口、不经 §D2 ①②③**  ⇒ 关闭/绕过 Collector 与 OTLP 侧掩码用例结果对本通道**无影响**：单独灌入仍是掩码后形态（专证"OTLP 侧已过"不等于本通道已过） | **P0** |
```

工作线：L1；入口：`observability/backend/src/test/java/com/observability/studio`。

下一动作：一期轨A已完成不重装；可补源/游标/schema/PII合同，但生产通道需共享query/UI接线及实际源DB，不以SP探针代正式案。

必须补齐：生产同构mode/status/schema、源DB→共享API/UI/ACL、游标/重启/正文治理；合同fixture仅部分证据。

条件：Studio生产DB/schema/允许业务入口；尚缺共享查询/UI整链；后续阶段。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### TC-LCSEC-07 — NOT_RUN / PHASE2

原定义：[TC-LCSEC-07](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md:274>)；P1。

```text
| LCSEC-07 | 数值列不被误伤 | `trace_summary.duration`(ms) / `input_tokens` / `output_tokens` 与 `trace_detail.start_time_micros`/`end_time_micros` **不得被掩码逻辑改写或字符串化**（投影为指标后仍可聚合） | P1 |
```

工作线：L1；入口：`observability/backend/src/test/java/com/observability/studio`。

下一动作：一期轨A已完成不重装；可补源/游标/schema/PII合同，但生产通道需共享query/UI接线及实际源DB，不以SP探针代正式案。

必须补齐：生产同构mode/status/schema、源DB→共享API/UI/ACL、游标/重启/正文治理；合同fixture仅部分证据。

条件：Studio生产DB/schema/允许业务入口；尚缺共享查询/UI整链；后续阶段。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### TC-LCSEC-08 — NOT_RUN / PHASE2

原定义：[TC-LCSEC-08](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md:275>)；P1。

```text
| LCSEC-08 | 非正文标识的归档处置 | `psm`（服务实例/IP）、`logid`、`platform_type` 等运维标识列必须显式落三档之一（掩码 / 丢弃 / 保留）并在 profile 登记；**未归档不得静默入库**（I-2），未归档键启动即失败 | P1 |
```

工作线：L1；入口：`observability/backend/src/test/java/com/observability/studio`。

下一动作：一期轨A已完成不重装；可补源/游标/schema/PII合同，但生产通道需共享query/UI接线及实际源DB，不以SP探针代正式案。

必须补齐：生产同构mode/status/schema、源DB→共享API/UI/ACL、游标/重启/正文治理；合同fixture仅部分证据。

条件：Studio生产DB/schema/允许业务入口；尚缺共享查询/UI整链；后续阶段。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### TC-MAPE-01 — NOT_RUN / LOCAL

原定义：[TC-MAPE-01](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md:85>)；P0。

```text
| MAPE-01 | 固定样本 OTLP（覆盖 96 条目录可比对的子集） | 旧路径 vs `legacy-default-v1` profile **双跑** | 96 条目录逐指标数值一致，**差异 0 条**；产出对账 CSV | **P0** |
```

工作线：L3；入口：`observability/backend/src/test/java/com/observability/metrics/catalog/OpenJiuwenMetricReconciliationTest.java`。

下一动作：旧路径与 profile 对相同固定输入双跑；逐96目录列出可比/缺源和差异，不以 native 新源对账代旧新路径对账。

必须补齐：原/新路径实际输出、96条逐 ID 对账 CSV、映射变体/alias/缺 type 正反例。

条件：我方本地执行，隔离写入/故障，不清共享库。

已有证据索引（不等于整案通过）：jiuwen-legacy-dualrun-20261012.md及evidence/jiuwen-legacy-dualrun-20261012/manifest.json；独立完整历史parser双跑，96唯一ID、22实时原始项差异0、74非可比项留空，另列显式ID预期差异。

### TC-MODE-01 — NOT_RUN / PHASE2

原定义：[TC-MODE-01](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md:238>)；P0。

```text
| MODE-01 | `mode=0` 调试运行 | 灌一条 `mode=0` 的低码执行记录 ⇒ 生产口径指标（调用量 / RUN 族 / 成功率分母）**计数不含该条**；按 `mode==1` 过滤的查询结果为 0 增量 | **P0** |
```

工作线：L1；入口：`observability/backend/src/test/java/com/observability/studio`。

下一动作：一期轨A已完成不重装；可补源/游标/schema/PII合同，但生产通道需共享query/UI接线及实际源DB，不以SP探针代正式案。

必须补齐：生产同构mode/status/schema、源DB→共享API/UI/ACL、游标/重启/正文治理；合同fixture仅部分证据。

条件：Studio生产DB/schema/允许业务入口；尚缺共享查询/UI整链；后续阶段。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### TC-MODE-02 — NOT_RUN / PHASE2

原定义：[TC-MODE-02](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md:239>)；P0。

```text
| MODE-02 | `mode=2` 节点调试 | 同 MODE-01：`mode=2` 亦**不得**进生产指标 | **P0** |
```

工作线：L1；入口：`observability/backend/src/test/java/com/observability/studio`。

下一动作：一期轨A已完成不重装；可补源/游标/schema/PII合同，但生产通道需共享query/UI接线及实际源DB，不以SP探针代正式案。

必须补齐：生产同构mode/status/schema、源DB→共享API/UI/ACL、游标/重启/正文治理；合同fixture仅部分证据。

条件：Studio生产DB/schema/允许业务入口；尚缺共享查询/UI整链；后续阶段。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### TC-MODE-03 — NOT_RUN / PHASE2

原定义：[TC-MODE-03](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md:240>)；P0。

```text
| MODE-03 | `mode=1` 发布运行 | 正常进生产口径：span 与指标投影均生成，`system_key` 按 `space_id`→`system_code` 归属，调用量 +1 | **P0** |
```

工作线：L1；入口：`observability/backend/src/test/java/com/observability/studio`。

下一动作：一期轨A已完成不重装；可补源/游标/schema/PII合同，但生产通道需共享query/UI接线及实际源DB，不以SP探针代正式案。

必须补齐：生产同构mode/status/schema、源DB→共享API/UI/ACL、游标/重启/正文治理；合同fixture仅部分证据。

条件：Studio生产DB/schema/允许业务入口；尚缺共享查询/UI整链；后续阶段。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### TC-MODE-04 — NOT_RUN / PHASE2

原定义：[TC-MODE-04](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md:241>)；P1。

```text
| MODE-04 | `mode≠1` 的去向（I-2/I-4） | 被闸门挡住的记录**不得静默丢弃**：计入"调试态被挡条数"（单独视图或 `WAITING_*` 标注可见），且**不得**混进生产曲线 | P1 |
```

工作线：L1；入口：`observability/backend/src/test/java/com/observability/studio`。

下一动作：一期轨A已完成不重装；可补源/游标/schema/PII合同，但生产通道需共享query/UI接线及实际源DB，不以SP探针代正式案。

必须补齐：生产同构mode/status/schema、源DB→共享API/UI/ACL、游标/重启/正文治理；合同fixture仅部分证据。

条件：Studio生产DB/schema/允许业务入口；尚缺共享查询/UI整链；后续阶段。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### TC-MODE-05 — NOT_RUN / PHASE2

原定义：[TC-MODE-05](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md:242>)；P0。

```text
| MODE-05 | `status=interrupted`（HITL 中断） | 既不算成功也不算失败 ⇒ **不进错误率分子、不进错误率分母**、不进成功率分子；单独作为"中断/在途"类别可见（不得被当成失败拉低 REL/RUN 族） | **P0** |
```

工作线：L1；入口：`observability/backend/src/test/java/com/observability/studio`。

下一动作：一期轨A已完成不重装；可补源/游标/schema/PII合同，但生产通道需共享query/UI接线及实际源DB，不以SP探针代正式案。

必须补齐：生产同构mode/status/schema、源DB→共享API/UI/ACL、游标/重启/正文治理；合同fixture仅部分证据。

条件：Studio生产DB/schema/允许业务入口；尚缺共享查询/UI整链；后续阶段。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### TC-MODE-06 — NOT_RUN / PHASE2

原定义：[TC-MODE-06](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md:243>)；P1。

```text
| MODE-06 | `status` ∈ {start, running} | 在途态不得算作完成 ⇒ 不进成功率/错误率的任何一侧，不参与时长类聚合的终值（避免半程耗时被当成品耗时） | P1 |
```

工作线：L1；入口：`observability/backend/src/test/java/com/observability/studio`。

下一动作：一期轨A已完成不重装；可补源/游标/schema/PII合同，但生产通道需共享query/UI接线及实际源DB，不以SP探针代正式案。

必须补齐：生产同构mode/status/schema、源DB→共享API/UI/ACL、游标/重启/正文治理；合同fixture仅部分证据。

条件：Studio生产DB/schema/允许业务入口；尚缺共享查询/UI整链；后续阶段。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### TC-MODE-07 — NOT_RUN / PHASE2

原定义：[TC-MODE-07](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md:244>)；P1。

```text
| MODE-07 | `status=error` | 计入错误分子；与 `interrupted` **分类不混**（同一批两类样本混合灌入时，错误率只反映 `error`） | P1 |
```

工作线：L1；入口：`observability/backend/src/test/java/com/observability/studio`。

下一动作：一期轨A已完成不重装；可补源/游标/schema/PII合同，但生产通道需共享query/UI接线及实际源DB，不以SP探针代正式案。

必须补齐：生产同构mode/status/schema、源DB→共享API/UI/ACL、游标/重启/正文治理；合同fixture仅部分证据。

条件：Studio生产DB/schema/允许业务入口；尚缺共享查询/UI整链；后续阶段。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### TC-MODE-08 — NOT_RUN / PHASE2

原定义：[TC-MODE-08](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md:245>)；P0。

```text
| MODE-08 | 混合样本总账 | 一次灌 `mode` 0/1/2 各若干 + `status` 六态混合 ⇒ 断言"生产调用量 == `mode==1` 且 `status ∈ {finish,error}` 的条数"，开发点击**一条不掺** | **P0** |
```

工作线：L1；入口：`observability/backend/src/test/java/com/observability/studio`。

下一动作：一期轨A已完成不重装；可补源/游标/schema/PII合同，但生产通道需共享query/UI接线及实际源DB，不以SP探针代正式案。

必须补齐：生产同构mode/status/schema、源DB→共享API/UI/ACL、游标/重启/正文治理；合同fixture仅部分证据。

条件：Studio生产DB/schema/允许业务入口；尚缺共享查询/UI整链；后续阶段。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### TC-QRY-02 — NOT_RUN / LOCAL_DEPENDENCY

原定义：[TC-QRY-02](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md:158>)；P0。

```text
| QRY-02 | 同上 | 带 `systemKey=probe-demo` | 仅该系统数据；SQL 与 Prometheus 两 adapter 结果一致 | P0 |
```

工作线：L3；入口：`observability/backend/src/test/java/com/observability/metrics/MetricQueryAdapterContractTest.java`。

下一动作：另起隔离 Prometheus/SQL 同窗源；补 recording rules/换代窗口/告警和双 adapter 比较，不能拿 SQL-only 代签。

必须补齐：promtool check、实际 PromQL/SQL 同身份同窗口结果、换代/负样本/告警证据。

条件：本地 Prometheus/promtool 与 recording rules；双 adapter 实际数据。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### TC-QRY-03 — NOT_RUN / LOCAL_DEPENDENCY

原定义：[TC-QRY-03](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md:159>)；P0。

```text
| QRY-03 | `recording-rules.yml` 已加 `system_key` label | 热层查询 | PromQL label matcher 生效；`promtool check rules` 通过；换代点前历史窗口不跨代拼接（DD-11） | P0 |
```

工作线：L3；入口：`observability/backend/src/test/java/com/observability/metrics/MetricQueryAdapterContractTest.java`。

下一动作：另起隔离 Prometheus/SQL 同窗源；补 recording rules/换代窗口/告警和双 adapter 比较，不能拿 SQL-only 代签。

必须补齐：promtool check、实际 PromQL/SQL 同身份同窗口结果、换代/负样本/告警证据。

条件：本地 Prometheus/promtool 与 recording rules；双 adapter 实际数据。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### TC-QRY-04 — NOT_RUN / LOCAL_DEPENDENCY

原定义：[TC-QRY-04](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md:160>)；P0。

```text
| QRY-04 | Redis 正常 | 连续两次同参查询 | 第二次命中缓存，且 **key 含 systemKey**（A7），两系统不串缓存 | **P0** |
```

工作线：L3；入口：`observability/backend/src/test/java/com/observability/metrics/CachedMetricQueryServiceTest.java`。

下一动作：隔离启用 Redis 连续同参/跨系统请求，读取实际 key/hit/聚合桶；SQL-only 手工栈不能签缓存。

必须补齐：A/B 同指标数值、system 前缀、第二次命中、metrics_agg；不污染共享缓存。

条件：隔离 Redis；明确启用缓存的测试 profile。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### TC-REG-01 — NOT_RUN / LOCAL

原定义：[TC-REG-01](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md:186>)；P0。

```text
| REG-01 | 手机银行 Demo 全流程跑通（单系统、不配任何 profile） | 与改造前表现一致；V3 对账 0 差异 | **P0** |
```

工作线：L2；入口：`test/observability/e2e-jiuwen-page-matrix.spec.mjs`。

下一动作：新建可控手机银行轮次或复跑现行 UI 全套，对原案作新旧比较；不清恢复历史，不默认授权真实交易。

必须补齐：V3 同口径对账/既有 E2E 完整结果、Trace 视觉和大屏；历史单例兼容不代全流程。

条件：我方本地执行，隔离写入/故障，不清共享库。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### TC-REG-03 — NOT_RUN / LOCAL

原定义：[TC-REG-03](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md:188>)；P0。

```text
| REG-03 | 既有 Playwright E2E | 全绿；重点回归 Trace 详情视觉（`tvdModel.js`）与大屏 | P0 |
```

工作线：L2；入口：`test/observability/e2e-jiuwen-page-matrix.spec.mjs`。

下一动作：新建可控手机银行轮次或复跑现行 UI 全套，对原案作新旧比较；不清恢复历史，不默认授权真实交易。

必须补齐：V3 同口径对账/既有 E2E 完整结果、Trace 视觉和大屏；历史单例兼容不代全流程。

条件：我方本地执行，隔离写入/故障，不清共享库。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### TC-REG-04 — NOT_RUN / LOCAL_DEPENDENCY

原定义：[TC-REG-04](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md:189>)；P1。

```text
| REG-04 | 既有告警规则与洞察证据（走 `MetricQueryPort`） | 不受 `MetricQuery` 加字段影响；告警评估双 adapter（`Prometheus`/`Sql`）行为不变 | P1 |
```

工作线：L3；入口：`observability/backend/src/test/java/com/observability/metrics/MetricQueryAdapterContractTest.java`。

下一动作：另起隔离 Prometheus/SQL 同窗源；补 recording rules/换代窗口/告警和双 adapter 比较，不能拿 SQL-only 代签。

必须补齐：promtool check、实际 PromQL/SQL 同身份同窗口结果、换代/负样本/告警证据。

条件：本地 Prometheus/promtool 与 recording rules；双 adapter 实际数据。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### TC-REG-05 — NOT_RUN / LOCAL_DEPENDENCY

原定义：[TC-REG-05](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md:190>)；P1。

```text
| REG-05 | `04 §8` 发布门禁全项 | Maven 依赖树无新增意外依赖、`otelcol-contrib validate`、`promtool check`、泄露 canary 扫描、双 profile API 契约对比全部通过 | P1 |
```

工作线：L5；入口：`docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md`。

下一动作：集成冻结后逐项执行依赖树、Collector/promtool、泄露 canary、双 profile API；所有子门完整才签。

必须补齐：原发布门逐项退出码/新制品 SHA/泄露检查与 API 差异；不从 Maven 单独绿色推整门。

条件：本地 Collector/Prometheus 工具与集成冻结快照。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### TC-SEC-06 — NOT_RUN / LOCAL_DEPENDENCY

原定义：[TC-SEC-06](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md:132>)；P0。

```text
| SEC-06 | **Redis recent log 摘要**（`:546-553`，DD-8） | 推入 Redis 的 200 字符摘要为**掩码后**内容 | **P0** |
```

工作线：L3；入口：`test/observability/fixtures/native-reconciliation-collector.yaml`。

下一动作：使用自有隔离 Collector/Redis，补同源 canary、RE2 validate、环境 insert 或失败重试；不故障注入共享库。

必须补齐：配置 validate 退出码、同 canary 三信号源/库/Redis/查询值及重试/台账；不替客户 G-OTEL-1。

条件：本地 Collector 二进制/隔离端口；涉及摘要须隔离 Redis。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### TC-SEC-08 — NOT_RUN / LOCAL_DEPENDENCY

原定义：[TC-SEC-08](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md:134>)；P0。

```text
| SEC-08 | 绕过 Collector 直连 9090（L-c 独立生效） | 仍然掩码 ⇒ 证明入库前层不依赖 Collector；且规则与 Collector **同源**（同一 canary 两侧结果一致） | **P0** |
```

工作线：L3；入口：`test/observability/fixtures/native-reconciliation-collector.yaml`。

下一动作：使用自有隔离 Collector/Redis，补同源 canary、RE2 validate、环境 insert 或失败重试；不故障注入共享库。

必须补齐：配置 validate 退出码、同 canary 三信号源/库/Redis/查询值及重试/台账；不替客户 G-OTEL-1。

条件：本地 Collector 二进制/隔离端口；涉及摘要须隔离 Redis。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### TC-SEC-09 — NOT_RUN / LOCAL

原定义：[TC-SEC-09](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md:135>)；P1。

```text
| SEC-09 | 掩码可逆性/下钻能力 | 同一用户两次掩码结果稳定；身份类走哈希而非掩码，**按用户仍可筛选下钻** | P1 |
```

工作线：L3；入口：`observability/backend/src/test/java/com/observability`。

下一动作：在隔离 H2 与自有后端补原案三信号/身份/冲突/台账/回放完整断言，真实 HTTP、库和查询联验。

必须补齐：原案全部正反样本、ACK/拒收/隔离原因、真实 SQL 与 API；mock 或已有单测只作切片。

条件：我方本地执行，隔离写入/故障，不清共享库。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### TC-SEC-10 — NOT_RUN / LOCAL

原定义：[TC-SEC-10](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md:136>)；P1。

```text
| SEC-10 | B-1 绑定规则 | 打开 `persist-span-events=true` 时，L-c 掩码必须同时在线；否则健康检查显式告警，不得静默收事件属性 | P1 |
```

工作线：L3；入口：`observability/backend/src/test/java/com/observability`。

下一动作：在隔离 H2 与自有后端补原案三信号/身份/冲突/台账/回放完整断言，真实 HTTP、库和查询联验。

必须补齐：原案全部正反样本、ACK/拒收/隔离原因、真实 SQL 与 API；mock 或已有单测只作切片。

条件：我方本地执行，隔离写入/故障，不清共享库。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### TC-SEC-11 — NOT_RUN / LOCAL

原定义：[TC-SEC-11](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md:137>)；P0。

```text
| **SEC-11** | **反向：删键已撤销** | 注入一条正常业务对话（不含 PII）：`gen_ai.input.messages`、`gen_ai.output.messages`、`gen_ai.tool.result`、`gen_ai.system_instructions` **均完整入库**；`config-demo.yaml` 生效配置中**不存在**正文类 `delete_key`；会话回放页可见原文 | **P0** |
```

工作线：L3；入口：`observability/backend/src/test/java/com/observability`。

下一动作：在隔离 H2 与自有后端补原案三信号/身份/冲突/台账/回放完整断言，真实 HTTP、库和查询联验。

必须补齐：原案全部正反样本、ACK/拒收/隔离原因、真实 SQL 与 API；mock 或已有单测只作切片。

条件：我方本地执行，隔离写入/故障，不清共享库。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### TC-SKEW-01 — NOT_RUN / LOCAL_DEPENDENCY

原定义：[TC-SKEW-01](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md:253>)；P0。

```text
| SKEW-01 | 负耗时不进聚合 | 造一条 `end_time < start_time` 的 span ⇒ RUN 族时延聚合（RUN-004/RUN-005 与 recording rule 侧）**分子不含该样本**；平均值/分位数不因它被拉负 | **P0** |
```

工作线：L3；入口：`observability/backend/src/test/java/com/observability/metrics/MetricQueryAdapterContractTest.java`。

下一动作：另起隔离 Prometheus/SQL 同窗源；补 recording rules/换代窗口/告警和双 adapter 比较，不能拿 SQL-only 代签。

必须补齐：promtool check、实际 PromQL/SQL 同身份同窗口结果、换代/负样本/告警证据。

条件：本地 Prometheus/promtool 与 recording rules；双 adapter 实际数据。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### TC-STO-05 — NOT_RUN / LOCAL_DEPENDENCY

原定义：[TC-STO-05](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md:148>)；P1。

```text
| STO-05 | STO-04 之后 | 检查 Collector 侧 | Collector 不再无限重试该批；**失败通过台账可见**（`56 §E2` 风险提示的补偿） | P1 |
```

工作线：L3；入口：`test/observability/fixtures/native-reconciliation-collector.yaml`。

下一动作：使用自有隔离 Collector/Redis，补同源 canary、RE2 validate、环境 insert 或失败重试；不故障注入共享库。

必须补齐：配置 validate 退出码、同 canary 三信号源/库/Redis/查询值及重试/台账；不替客户 G-OTEL-1。

条件：本地 Collector 二进制/隔离端口；涉及摘要须隔离 Redis。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### TC-STO-08 — NOT_RUN / LOCAL

原定义：[TC-STO-08](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md:151>)；P1。

```text
| STO-08 | 性能 | 1000 span/请求，掩码开启 vs 关闭 | 耗时增幅 **≤20%**；键名白名单不命中时短路生效 | P1 |
```

工作线：L4；入口：`observability/backend/src/test/java/com/observability/ingest`。

下一动作：隔离同进程/同批1000span、固定payload预热后交替开启/关闭掩码；保原<=20%判据与所有失败轮次。

必须补齐：逐轮原始时长、样本配置/机器暂停情况、同数值基线和增幅；不能以操作量计数或冷洞察代签。

条件：我方本地执行，隔离写入/故障，不清共享库。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### TC-SYS-08 — NOT_RUN / LOCAL_DEPENDENCY

原定义：[TC-SYS-08](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md:62>)；P0。

```text
| SYS-08 | Collector 配置为 `action: insert`（`56 §F①`） | 探针自带 `deployment.environment.name=probe` 发数 | 入库保留 `probe`，**不被覆写为 `demo`**（回归 `55 F13`） | P0 |
```

工作线：L3；入口：`test/observability/fixtures/native-reconciliation-collector.yaml`。

下一动作：使用自有隔离 Collector/Redis，补同源 canary、RE2 validate、环境 insert 或失败重试；不故障注入共享库。

必须补齐：配置 validate 退出码、同 canary 三信号源/库/Redis/查询值及重试/台账；不替客户 G-OTEL-1。

条件：本地 Collector 二进制/隔离端口；涉及摘要须隔离 Redis。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### TC-SYS-11 — NOT_RUN / LOCAL

原定义：[TC-SYS-11](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md:65>)；P0。

```text
| SYS-11 | 原单系统 Spring AI 迁移前隔离备份，来源证据确认该批仅属 mbank-demo；不是多系统混合恢复共享库 | 跑 §I 迁移顺序并核身份、正文及主键守恒；另用已含多个明确系统的副本验证不覆写 | 原单系统批次全部归 mbank-demo 且无误变UNKNOWN；已有明确system/producer保持，未能可靠归属的行隔离/阻断，不猜系统 | P0 |
```

工作线：L1；入口：`docs/tests/observability/恢复历史库最小兼容修复-20261010.md`。

下一动作：1011已限定原案前置：原单系统旧库fixture可归mbank；混合恢复库按可靠身份保值，严禁批量改归属。仅测隔离副本。

必须补齐：原SpringAI旧库迁移fixture与混合库保归属/内容守恒；不按日期猜system。

条件：我方本地执行，隔离写入/故障，不清共享库。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### TC-SYS-12 — NOT_RUN / LOCAL

原定义：[TC-SYS-12](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md:66>)；P1。

```text
| SYS-12 | 迁移脚本 | 连跑两次 | 幂等：第二次 0 报错、0 重复列/索引/约束 | P1 |
```

工作线：L3；入口：`observability/backend/src/test/java/com/observability/session/SessionIdentityMigrationTest.java`。

下一动作：仅对副本/隔离旧库核复合身份碰撞、回滚拒绝或幂等；不在共享库重跑破坏性迁移。

必须补齐：迁移前后内容/主键摘要、冲突 SQL 或二次0变更；保原库。

条件：我方本地执行，隔离写入/故障，不清共享库。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### TC-UI-01 — NOT_RUN / LOCAL

原定义：[TC-UI-01](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md:175>)；P0。

```text
| UI-01 | 新注册系统只接了 traces | 打开指标全景 | 相关卡片显示 `WAITING_SOURCE`/`NOT_IMPLEMENTED`，**不显示 0**（I-4） | **P0** |
```

工作线：L2；入口：`test/observability/e2e-system-scope.spec.mjs`。

下一动作：补对应非空页/窄屏/深链/返回/缺信号 fixture；从服务端 meta 到页面逐项验证，不只等页面加载。

必须补齐：URL/授权集合、SQL/API oracle、内容和布局截图；NOT_IMPLEMENTED/WAITING_SOURCE 原因准确。

条件：我方本地执行，隔离写入/故障，不清共享库。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### TC-UI-02 — NOT_RUN / LOCAL

原定义：[TC-UI-02](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md:176>)；P0。

```text
| UI-02 | 存在 `UNKNOWN` 数据 | 打开健康/来源状态区 | `UNKNOWN` 系统**显式列出**（不隐藏）并展示未映射 top-N | P0 |
```

工作线：L2；入口：`test/observability/e2e-system-scope.spec.mjs`。

下一动作：补对应非空页/窄屏/深链/返回/缺信号 fixture；从服务端 meta 到页面逐项验证，不只等页面加载。

必须补齐：URL/授权集合、SQL/API oracle、内容和布局截图；NOT_IMPLEMENTED/WAITING_SOURCE 原因准确。

条件：我方本地执行，隔离写入/故障，不清共享库。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### TC-UI-03 — NOT_RUN / LOCAL

原定义：[TC-UI-03](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md:177>)；P1。

```text
| UI-03 | ADM-02 之后 | 查看未映射 top-N 卡 | 名称与计数与 `obs_metric_rejection` 一致 | P1 |
```

工作线：L2；入口：`test/observability/e2e-system-scope.spec.mjs`。

下一动作：补对应非空页/窄屏/深链/返回/缺信号 fixture；从服务端 meta 到页面逐项验证，不只等页面加载。

必须补齐：URL/授权集合、SQL/API oracle、内容和布局截图；NOT_IMPLEMENTED/WAITING_SOURCE 原因准确。

条件：我方本地执行，隔离写入/故障，不清共享库。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### TC-UI-04 — NOT_RUN / LOCAL

原定义：[TC-UI-04](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md:178>)；P1。

```text
| UI-04 | Trace 详情 | 打开治理内容长文本 | 完整展示（拆列后），换行/JSON 渲染不破版；掩码形态可见 | P1 |
```

工作线：L2；入口：`test/observability/e2e-system-scope.spec.mjs`。

下一动作：补对应非空页/窄屏/深链/返回/缺信号 fixture；从服务端 meta 到页面逐项验证，不只等页面加载。

必须补齐：URL/授权集合、SQL/API oracle、内容和布局截图；NOT_IMPLEMENTED/WAITING_SOURCE 原因准确。

条件：我方本地执行，隔离写入/故障，不清共享库。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

### TC-UI-06 — NOT_RUN / LOCAL

原定义：[TC-UI-06](<D:/GitHub/mobile-ai-bank-demo/docs/tests/observability/多系统并存与语义映射配置化-测试用例-0922.md:180>)；P1。

```text
| UI-06 | 大屏 19 个既有 dashboard ID | 缺省系统查询 | 全局配置回落生效，19 卡表现与改造前一致（DD-13） | P1 |
```

工作线：L2；入口：`test/observability/e2e-system-scope.spec.mjs`。

下一动作：补对应非空页/窄屏/深链/返回/缺信号 fixture；从服务端 meta 到页面逐项验证，不只等页面加载。

必须补齐：URL/授权集合、SQL/API oracle、内容和布局截图；NOT_IMPLEMENTED/WAITING_SOURCE 原因准确。

条件：我方本地执行，隔离写入/故障，不清共享库。

已有证据索引（不等于整案通过）：1008四包报告及本ID原测试用例；已有切片保留，不代签整案。

