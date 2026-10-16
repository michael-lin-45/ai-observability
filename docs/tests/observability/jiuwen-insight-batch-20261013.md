# Jiuwen 洞察合批核查与只读 HTTP 验收（2026-10-13）

状态：本批核查和只读验收完成，只新增签收OJ-INSIGHT-06。默认fresh全量1201/1201、213 XML、0失败/错误/跳过、BUILD SUCCESS/exit0，wrapper426903ms；正式126 PASS /79 NOT_RUN /24 BLOCKED，其他原案判定不变。03～05已核实缺功能，仍NOT_RUN，未在本批实现。现行设计为72 v1.32 H3，[合批计划](../../plans/jiuwen-resume-20261004/insight-batch-1013.md)列步骤、缺口与下一实现。

## 本次结论及能力边界

| 原案 | 代码核查结论 | 当前处置 |
|---|---|---|
| OJ-INSIGHT-03 | 现有v2规则快照没有LLM解释调用点，H2降级合同尚未实装 | NOT_RUN；需解释端口/严格JSON/失败回退，规则运行成功不能替代 |
| OJ-INSIGHT-04 | 当前没有实际LLM payload构建及外发点 | NOT_RUN；需白名单DTO、秘密注入与实际payload截取，不把未外发签成白名单已实现 |
| OJ-INSIGHT-05 | 可靠表有context/trajectory类型，当前v2未读事实引用；旧rootCause prop不被SlowSessionTable消费 | NOT_RUN；必须接当前v2信封/现有页面，不能在无人消费旧API补字段代签 |
| OJ-INSIGHT-06 | 已有只读实现，原测试只验证readOnly配置闸门 | 本批实际登录HTTP、21表语句级监测、非空内容守恒与正控制及默认fresh全量全部通过，签当前平台只读合同 |

原案03～05确实有功能缺口，不只是“证据还没跑”。文件级方案已同步72 H3与计划；本批未实现LLM通道/事实引用，也未配置或调用外部模型。

## 验证方法

新增InsightReadonlyHttpAcceptanceTest仅在明确校验的随机命名内存H2上执行。真实Spring HTTP服务器、登录的SUPER_ADMIN、显式单系统范围；库中有非空会话、轮次、指标事实和已有配置，overview还断言当窗RUN-011实际为正值，避免空响应通过。

v2 overview、七Tab同snapshot、refresh共9次，旧报告、瓶颈、根因、不满意、转化、建议和refresh共7次，合计16次洞察请求。21张受保护事实/配置表安装H2 BEFORE语句级触发器，记录INSERT/UPDATE/DELETE尝试；不只比较末态。正控制为零命中UPDATE及真实更新后回滚，两次都必须被检出而最终数据仍相同。查询期间要求0次受保护DML，全部受保护表全列摘要相同。

认证会话维护/安全审计不属于业务写，另列范围；显式人工audit不混入纯读调用。RedisMetricsService替身用于隔离非本案依赖，不能签真实Redis。当前服务没有业务交易/Agent动作执行器；本合同仅签当前平台只读API，不推广到未来启用LLM/工具后的副作用或生产银行交易。接入这些能力后需重跑该门。

## 执行记录与验证去重

focused1首绿3/3，补当窗正值后的focused2仍3/3，两次均0F0E0skip/BUILD SUCCESS/exit0；固定迭代目录结果不作正式签收。没有修改生产代码，不编造RED。617后端输入中既有616与前包完全相同，仅新增本测试；前端247输入与前包109文件960及build相同。

本批同域统一一次默认fresh全量，实际target-20261013-091406，1201/1201与213 XML；本专项3/3、XML3.780s，日志BUILD SUCCESS、wrapper426903ms/exit0。617后端输入及前端247输入收尾SHA相同。前端完整结果明确复用，不冒称本轮新跑。仅测试变动，无共享部署、库修复或历史写入；不重复Swarm/Java/指标300秒窗，不把前包原生回归写成新证据。末次真实status为manual152801 READY7/7，留运行。

实际16次请求均HTTP200/code0，两查询方法各监测0次受保护DML；正控制检出两次sessions语句（包含零命中与回滚），当窗RUN-011正值及全列摘要守恒的实际断言通过。原件未另提升摘要值，仅保存通过断言的fresh XML指纹和受测源SHA，不伪造未输出的SQL摘要数字。作者本包复核确认当前服务只注入观测读依赖、无交易/Agent动作执行器；不是整分支独立审核。

账本只将06改PASS，03～05仅据实更正缺功能原因，四套账本中目标外的逐案行SHA不变。只读生成器实测126/79/24，103未签=50本地+13本地依赖+22Studio后续+18外门；不变更OJ94/T0135分母。首次账本补丁因一处简繁字上下文不符未写入，改精确原文后通过范围校验，不算产品失败。

原始日志、XML指针、源码冻结及JSON证据位于tmp/test/jiuwen-insight-batch-20261013。精选[manifest](evidence/jiuwen-insight-batch-20261013/manifest.json)共10件（含自身），逐件SHA核实，完整JUnit XML及含认证配置的日志不提升入库。精选加报告11文件秘密扫描0命中，表格真缺陷0、四账本check通过；本批diff检查exit0，既有CRLF警告保留。未提交、推送、合并。

## 复跑

在observability/backend执行，正式结果使用默认新目录：

```powershell
.\mvnw.cmd -o '-Dtest=InsightReadonlyHttpAcceptanceTest' test
.\mvnw.cmd -o test
```

迭代可传固定observability.build.dir，但不能用于签收。源码冻结后本批只跑一次最终全量；若修改最终代码，则重跑受影响层，不能继续复用修前结果。

## MAPE-01说明

这是指标映射双跑原案的文字歧义，不是已发现22个可比项数值错误。原案同时要求“96目录可比子集”和“96条逐指标数值一致”。实际证据为96唯一ID逐项覆盖，22原始项两路数值差异0；22派生、35 WAITING_EXTERNAL和17 WAITING_SOURCE共74项不可直接比原始OTLP，数值留空并说明原因。设计规定的显式ID优先级变化另列，不混成数值零差异。

建议澄清为“96项覆盖；可比项数值差异0；非可比项逐项说明，不造数”。用户本轮询问含义，尚未明确同意改判，故原案继续NOT_RUN；其裁决与本批只读验证解耦。
