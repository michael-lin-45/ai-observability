# 正文治理与摄入边界逐案验收（2026-10-12）

## 1. 当前结论与范围

本包在 `dev-jiuwen` 保留已有增量，仅修改 `IngestMaskingPolicy.SECRET` 的Java密钥识别边界，新增真实HTTP/H2专项和边界防护。未启停共享栈、未连接或清理恢复历史库、未升级SDK或更改Collector配置。

因此运行中旧制品不会自动获得修复，既存历史列也不会自动重新治理；本包不宣称共享库历史正文已全量无明文。后续保库部署及原应用回归独立取证，历史内容扫描/补治理须与保留原文和回滚要求另行界定，不顺手覆写。

默认fresh定向 `governance-run3` 为 **12 tests / 0 failures / 0 errors / 0 skipped，BUILD SUCCESS，exit0，Maven2:11**；其中真实HTTP9例66.50s、边界3例0.034s。12是JUnit方法数，涉及的完整原案也恰好12，二者不是自动换算关系。默认fresh后端全量 `governance-full1` 已完成：**1145/1145、203 XML、0F/0E/0skip、BUILD SUCCESS、exit0、7:37**，target为 `target-20261012-050659`；[全量摘要](evidence/jiuwen-governance-20261012/fresh-full-summary.json)记录实际XML求和、专项逐方法和本次9份原件SHA。源文件与定向精选manifest的3份SHA逐一相同。

逐项保原判据核签12原案（OJ-SEC-05及11个T0 ID），正式 **96 PASS/109 NOT_RUN/24 BLOCKED**（OJ30/49/15，T066/60/9），229分母不变。133未签=80本地+13依赖+22Studio生产后续+18外门；本轮仅从启动92本地中关闭12，不批签其他切片。

HTTP使用独立随机端口，数据源唯一前缀 `jdbc:h2:mem:governance-http-`；每次清理前断言该前缀，只清隔离库的本包表。真实机器认证、真实账号登录/CSRF和授权查询均执行。Redis recent-list是替身，不能证明实际Redis或Collector；本包不签原生业务UI、生产身份、客户门和最终整包独立审核。

## 2. 原案逐项判据与证据

[精选目录](evidence/jiuwen-governance-20261012/)含9份SQL/HTTP摘要及[manifest](evidence/jiuwen-governance-20261012/manifest.json)。超长字符串和大数组明确标记为摘要，保长度/首尾/SHA，未冒称完整原件；原JSON保在 `tmp/test/jiuwen-local92-20261012/governance-run3/`。登录请求、CSRF、口令、机器凭据及原始危险输入不提升。manifest记录原件与摘要SHA、两份JUnit原件SHA/逐方法结果和三个源文件SHA。

| 原案（本包PASS） | 方法及同名JSON | 已执行原判据 |
|---|---|---|
| TC-SEC-01、TC-SEC-07 | sec01And07OrdinaryAndToolValueAttributesAreMaskedBeforePersistenceAndQuery | 普通及无敏感键名自由文本实际入库，四类掩码逐字等于独立期望；登录详情回读相同，四个原文均不在响应 |
| TC-SEC-02 | sec02LongPromptAndCompletionKeepTailAndUseDedicatedColumns | prompt/response超过4096和32768；完整非PII正文及最终尾段原样；四类掩码；两独立列精确相等，普通attributes不重复存键，查询overlay完整回读 |
| TC-SEC-03 | sec03LongGraphInputAndOutputKeepTailAndUseDedicatedColumns | graph.node.input/output同上，独立graph列及查询均按完整字符串断言 |
| TC-SEC-04、TC-SEC-05 | sec04And05LogMessageAndAttributesAreGovernedBeforeDatabaseWrite | LogRecord正文/属性经真实摄入，SQL实存四类掩码；授权日志查询1行且无原文，不仅显示时脱敏 |
| OJ-SEC-05 | ojSec05OrdinaryBodyOrderAndTimestampSurviveIngestAndRead | 普通中文正文/姓名/地址/email、19位订单、13位毫秒；prompt与response摄入，SQL正文和日志、查询prompt和日志均逐字不变 |
| TC-CODE-07 | code07TwoSystemsCannotClaimTheSameUpstreamCode | 第三系统尝试挂已有upstream_system_code的真实INSERT抛唯一冲突；错误含unique；原code仅1行，失败系统0行；结果由JUnit及源断言取证，摘要不含obs_system表 |
| TC-ADM-04 | adm04UnknownMetricBufferOverflowIsAccountedWithoutBusinessFacts | 单次真实HTTP送2049不同未知名，parsed2049；UNMAPPED总2049、overflow1；metric_fact为0，管理API可读2049行，摄入完成且JVM继续 |
| TC-SYS-10 | sys10CrossSystemTraceKeepsBothAttributionsAndScopedLists | 同trace两system各一span，两侧实存身份均保留，CROSS_SYSTEM_TRACE计1；A/B显式列表各1且逐行归属/服务端applied_systems一致，不拒收/不归并系统身份 |
| TC-SKEW-07、TC-SKEW-08 | skew07And08DefaultDetectionWarnsOnceBeyondTenButDoesNotBlockIngest | 未显式启用clock-skew；12负耗时保原-10及原因、台账12；实际WARN级别阈值告警恰1（count11、threshold10），紧接正常span仍摄入且10ms不改 |

跨系统详情仍遵循既有I-14：只有所有实际涉及system都在授权集合才可读取，部分授权同形404；本包不改为“所有跨系统详情一律404”，也不按Span时间猜业务图。

## 3. 真实失败、根因与修复

1. `governance-run1` 在testCompile失败：新夹具用了本仓不存在的throwable断言方法；仅修测试表达式，**不是生产RED**。
2. `governance-run2` 默认fresh执行9例：**5通过/4失败/0E/0skip**（XML71.657s，Maven2:35）。四失败均为合成密钥紧邻中文时未掩码，实际Span普通属性、独立长正文、日志都留原值；普通数字正文、阈值/溢出/跨系统正控制已通过。
3. 根因Java词边界把中文视作词字符，中文与ASCII密钥前缀之间无词边界；按72 GOV-1012-01先同步设计/测试，再最小改为显式ASCII标识符左边界。字符集不扩张为任意文本，英文标识符内的ask/下划线/数字前缀仍不截取，短串保留。
4. 新3例防护覆盖中文/标点/大小写/尾连字符/两密钥、英文内部不误扫、四类治理重复幂等。修后run3真实HTTP9/9及防护3/3通过，不用替换输入为空格绕开失败。

首失败原XML/日志/JSON保留在ignored临时目录，不覆盖或提升仍含合成明文的失败输出。Java lookaround不得复制进Collector RE2，本包只证明后端入口治理；客户Collector须独立整案。

核签后再次运行账本守卫10/10、逐案矩阵工具10/10、四套账本check均通过；表格真缺陷0，`git diff --check` exit0。重新生成完整未签矩阵校准最新用例行号；启动与末次ID集合比较恰好12关闭、无新增或丢失其他ID。9精选摘要/原件、3源文件及本次全量2专项XML/9原件SHA均复核一致。本包复核为作者逐项核验，**不是最终整包独立审查**。

## 4. 尚未覆盖及下一步

- OJ-LOG-04：仍缺真实Redis摘要三段证据，不能用本包替身冲抵。
- TC-SEC-09：用户稳定哈希及筛选下钻需独立完整用例，正文掩码稳定不等于身份哈希。
- TC-SEC-10：现有health在开启events时只加提示详情；运行期掩码健康绑定需独立核验，不能把提示文字当完整门禁。
- TC-SEC-11、SKEW-06及其余摄入/指标双跑/原应用页面：本包不批签，按local92计划继续。
- 本包完整后端回归及12原案已核签；其余80本地、最终整包独立审核/新制品部署仍待。冷端性能和外部/Studio生产门均不因本包通过解除。

## 5. 复跑

在仓库根目录执行，不传固定build.dir：

```powershell
./mvnw.cmd -o -f observability/backend/pom.xml '-Dtest=GovernanceHttpAcceptanceTest,IngestMaskingBoundaryTest' '-Dtask1.evidenceRun=governance-repeat' test
./mvnw.cmd -o -f observability/backend/pom.xml '-Dtask1.evidenceRun=governance-full-repeat' test
```

检查真实退出码、该次全新target的JUnit XML、9份HTTP/SQL原件；全量未绿不得宣称最新完整回归通过。本专项无需共享库、外部模型、原应用账号或人工token；合成数据和随机认证只在隔离测试进程内使用。
