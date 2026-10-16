# 身份归属真实入口逐案验收（1011）

后续现行：治理counter已独立实补，真实管理HTTP正反控制及默认fresh全量1091/199 XML通过后仅SYS06新增；正式82/123/24，详[后续报告](jiuwen-identity-counter-20261011.md)。本报告81/124/24与counter缺失是当时阶段，原证据/撤回过程不覆写；不把当时台账切片倒签为counter已通过。

## 1. 结论与范围

在 `dev-jiuwen` 新增 `IdentityIngestHttpAcceptanceTest`：完整后端随机HTTP端口、随机机器凭据、独立内存H2，真实OTLP JSON及15字段snake_case会话入口，到resolver/parser/事务/SQL。只替换Redis recent-list外部依赖；不以本包签缓存、Collector、原生应用UI或客户生产环境。未修改生产代码/SDK、启停共享栈或写共享历史库。

默认全新 `target-20261011-121205` **8 tests / 0 failures / 0 errors / 0 skipped**，实际XML 54.542s，Maven总2:13、BUILD SUCCESS、exit0。8执行场景涉及10个原案，末次逐项自审后只签完整9案：**81 PASS / 124 NOT_RUN / 24 BLOCKED**（OJ27/52/15，T054/72/9，总229不变）。TC-SYS-06只有切片，原案counter未注册不能签；此前暂签82/123/24已撤回，不作为当前结论。不是新增测试编号，也不是12项全通过。

## 2. 原案 → 执行场景 → 证据

证据目录：[identity evidence](evidence/jiuwen-identity-ingest-20261011/)。每份保留合成输入、真实HTTP状态/响应、SQL实存行与拒收台账，不保Authorization/token或登录口令。按本案夹具清理前先硬断言数据源是唯一`jdbc:h2:mem:identity-http-`；清理只限该测试库。

| 原案 | 实际方法/证据JSON同名 | 原判据结果 |
|---|---|---|
| TC-CODE-01、TC-CODE-05 | code01And05ExplicitResourceCodeWinsAcrossAllThreeSignals | A登记service、B登记ICBC-MBANK；三个Resource均携显式B编号；span/metric_fact/log各实际1行且全B，非A/mbank |
| TC-CODE-02、OJ-IDENT-02 | code02AndOjIdent02UnknownCodeNeverFallsBackToKnownService | A已登记service+未知显式编号；三信号各parsed1，SQL各唯一UNKNOWN，真实系统零；UNREGISTERED_SYSTEM每入口+1、总3，UNMAPPED零 |
| TC-CODE-06 | code06AuditRecordCodeWinsWithoutUsingLocationAsIdentity | Resource只有A的service；编号在LogRecord属性且data_center/node同时在场；实际log唯一归B，位置字段不改归属 |
| TC-SYS-02 | sys02TraceUsesRegisteredServiceInsteadOfLegacyDefault | 无显式编号、已登记service；trace parsed1且span唯一probe-demo，不默认mbank |
| TC-SYS-03 | sys03MetricAndLogUseRegisteredService | 同service分别metrics/logs入口，各parsed1；两表各唯一probe-demo |
| TC-SYS-04 | sys04SnakeCaseSessionProducerOwnsFactAndDuplicateRemainsIdempotent | 原始事件恰15字段，producer已登记；首次202/ACCEPTED、重复200/DUPLICATE；fact/inbox/会话各1且同probe-demo，producer+event_id唯一事实1 |
| TC-SYS-05 | sys05UnknownProducerCannotEnterAnyRealSystem | orphan-producer首次202；fact/inbox仅UNKNOWN、真实系统投影0；UNREGISTERED_SYSTEM实际+1 |
| TC-SYS-06（切片，NOT_RUN） | sys06UnknownServiceSeparatesIdentityFromUnmappedMetricReason | ghost-agent发合法已映射token计数，parsed1且metric_fact仅UNKNOWN；身份台账+1，UNMAPPED持久/内存均0。但原案obs.metric.unmapped.count没有实际注册/输出证据，不能用台账代签 |

未知身份按现行I-1允许保存在UNKNOWN，并非必须整包HTTP拒收；不能将UNKNOWN解析成功误报为“已登记系统准入”。台账在本包显式flush用于核计数，**不签ADM-02自然flush时限**。

## 3. 失败保留及质量核验

- 首次 `target-20261011-120920` 为8E/0F：新测试把真实`session_event_inbox`误写为`session_inbox_events`，setup就失败；不是产品业务RED。修测试表名后重新默认fresh构建，不复用旧classes签证。
- 末次XML SHA256：`F7B97153B4F5328D8C7EBD23AA011804A19C622884803E2976107DC9D41B0B15`。原XML保在该target的surefire-reports，不提升含系统properties的完整XML。
- 原日志与8份原JSON：`tmp/test/jiuwen-task6/identity-1011/http-acceptance-run2.log`及同名目录；首次失败轮不覆盖。
- 前包19工具测试、四账本check/表格体检已再次执行；初次误用unittest模块入口的导入失败亦保进度记录，直接脚本入口19/19通过。新增缺口专属路线及counter断言分别先1F，修路线后remaining10/10，连guard为20条。本包未跑主平台完整1079/前端892或原应用页面，不借历史总数冒签最新全量。
- 精选证据检索Authorization/Bearer/password/xsrf/credential无命中；token仅合成指标名称/unit/type，并非机器凭据。无真实用户数据。

## 4. 三项真实实现缺口与整改顺序

OJ-IDENT-03/04仍 **NOT_RUN**，不是外部阻断。代码审查未发现生产实现中的`OpenJiuwenEnvelopeNormalizer`/`OpenJiuwenSessionAliasResolver`、`CONFLICTING_SESSION_ALIAS`或flavor/language消费；只有设计文本。当前单session_id DTO及别名普通属性保存不能证明冲突拒收，BOM工具也不能证明逐条quarantine。此轮没有执行完整冲突反例，故不伪造FAIL或PASS。

现行整改落点见72 N.30：先定义入口级raw证据/脱敏隔离及允许组合，再RED→实现→默认fresh→原生双源回归。公共normalizer负责allowlist和会话别名一致性，identity resolver只判归属；不把冲突归入普通UNKNOWN、不扩大session事件v1的未知字段默收，也不只在UI隐藏不一致。完整受治理原始证据须持久化且幂等、系统隔离，不能以现有只保存digest的session quarantine冒称“原始证据保留”。

末次自审补记IDENTITY-COUNTER-1011：全生产代码检索仅有`MetricRejectionLedger.unmappedCount`方法，没有`obs.metric.unmapped.count`注册或消费。原案明确要求该counter不增长，未注册不能取零当通过，故撤回TC-SYS-06暂签PASS。修法为准入拒收处单一owner注册治理counter，只有真正UNMAPPED点增加，身份失败不增加；实际registry/受控输出必须可读，并加已知service未知metric增1正控制及flush不重计。该技术治理counter不占用/伪造96业务目录项。

剩余124 NOT_RUN按即时矩阵：95 LOCAL、13 LOCAL_DEPENDENCY、16 PHASE2；24 BLOCKED仍四类18EXTERNAL+6PHASE2。下一包先补该counter小缺口，再两个规范化/隔离缺口及治理/映射双跑、原生五页；冷性能与最终冻结独立审核不因本包通过解除。

## 5. 复跑

在`D:/GitHub/mobile-ai-bank-demo/observability/backend`运行，不传固定build.dir：

```powershell
./mvnw.cmd -o '-Dtest=IdentityIngestHttpAcceptanceTest' '-Dtask1.evidenceRun=identity-repeat' test
```

新证据自动存入`tmp/test/jiuwen-task6/identity-1011/identity-repeat/`。无需共享栈、真实模型、Studio前端或手工token；测试随机凭据只留本进程，不输出。完成后检查退出码、XML全部8例和8份证据，不能据端口UP或parsed字段单独签收。
