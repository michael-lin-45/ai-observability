# openJiuwen 第一包独立审核与返修记录

日期：2026-10-03。范围：Task1；BASE `4ea1ec4a7e44a21b9c73176ee375a642f03335e2` 至 `fc5869fe8affe5f81c9c7858e8c4a64389c82a32`（61文件）。上一次审核因额度错误未执行，不算通过；本次fresh单席只读审核已读精确diff至UTF-8 EOF。

## 1. 首轮结论

Spec Compliance：Needs fixes。Code Quality：Needs fixes。四个Important均阻断Task1，无另列Critical/Minor；789全绿仅为被审代码快照的回归证据，不替代缺失反例。

已确认的优点：COMPLETED checkpoint在读取账号前返回；me排序目录交集和canonical JSON SHA256；batch真实谓词收窄；AlertRule detached响应投影；REL-018系统谓词；复合session/turn读取、单L0去重及SERVER→L0回归均保留。

## 2. 阻断问题与可施工处置

| # | 首轮代码证据 | 问题与影响 | 返修及验证要求 | 状态 |
|---|---|---|---|---|
| T1-F1 | ScopedAuxiliaryMetrics.java:30；TokenCostService.java:67；AgentPerformanceService.java:187 | physical SQL按全集最新fact给总状态、source_states空；辅助再只保指标ID总状态，A鲜值遮B旧/无points；目录WAITING及history/trend也丢状态 | 实际SQL逐系统建完整授权状态，保至物理/辅助/history/trend；A FRESH/B STALE、B无points、全集WAITING的实际SQL反例，不能只测helper | Round2 ADDRESSED |
| T1-F2 | SatisfactionService.java:288 | buildTrend无评价分母仍0.0，空日/全未评价日被伪装0% | 按有效评价分母；无分母null并附样本/状态，空日与全未评价日RED | Round1 ADDRESSED |
| T1-F3 | TraceQueryService.java:331 | 显式producer仅验证目录归属；resource缺失/未注册时跳过一致性仍join，unmapped-service正例固化缺口 | 来源登记资格与显式producer一致；缺失、未注册、冲突不借session/turn。保自身span事实、无HTTP单L0和SERVER→L0及4+3=7 | Round1 ADDRESSED |
| T1-F4 | TraceQueryService.java:473/:2053 | 第一spans授权后，extractBusinessAttributes再按traceId全局SELECT；第二次读到并发新增B同trace子span可泄B属性 | 复用已授权spans快照，无二次全局读；首A后B返回集合反例，assert无B user/IO及无第二次读取 | Round1 ADDRESSED |

文件均位于 `observability/backend/src/main/java/com/observability/` 下；此表行号对应fc5869f，返修后以fix diff为准。上述编号是本报告发现编号，不是新增正式验收ID。

## 3. 审核方法与边界

独立审核读取diff至EOF，共4520行；修正初次默认编码给出的错误4444行并补齐尾部。输出截断的HTTP测试片段已补读。唯一外部定向检查针对SQL状态、范围合同、Alert实体及辅助调用点；另补读被hunk截断的queryPhysical/uncached与Trace授权/assemble函数。未修改工作区、index或HEAD，未提交、未启动子代理、未重跑整包Maven。

Cannot verify from diff：789/0/0/0、156 XML与三份HTTP JSON的执行结果由主代理读日志及XML核实；四反例尚未实跑，本审核不宣称已运行复现。多实例checkpoint竞争、失败恢复与真实生产来源/TLS/proxy不是当前测试定义证明。

Declined to judge：Task2–8、Insight核心、SessionBridge写链、身份迁移/outbox、frontend、七仓及并行上游docs/BOM不属本提交。公共写生产归属闭环不由本包读取scope验收；未读日志warnings，不推测其等级。

主代理裁决：前三类跨任务项保留各自后续责任，不能用本次代码通过外推；checkpoint部署/恢复须在Task4运行手册与整案准出落实。四个Important进入同一返修wave，先根因核实、有效RED、最小GREEN，再完整backend回归、真实HTTP及scoped re-review。后续包不启动。

## 4. Round1/5及复核

首轮历史：已交原实现者接续，仅负责Task1代码/测试，当时返修与复核待补、不签收。最新结论以本件末尾Round2为准，不删除首轮反证。

### Round1限定复审结论（144f2f2）

Fix range为fc5869f..144f2f2，13文件、240 insertions/28 deletions；定向34/0/0/0及无排除full798/0/0/0、exit0，157 XML主代理独立累加，真实HTTP24/3/9。复审读取完整UTF-8包846行，未重跑suite或修改工作区。

- T1-F1：NOT ADDRESSED（主要路径已修）。SqlMetricQueryAdapter逐系统、目录WAITING、Token/Agent、history/trend均保映射；但MetricsQueryService后处理755全非法empty工厂、778部分非法旧构造器、720空结果归一化三分支会再清sourceStates。须保授权系统集合并按过滤/归一化结果保留或更新状态，补三种守卫。正常SQL空值已经NO_DATA，不触发720，但有映射结果进入该分支不能丢身份。此为原F1延续，不是新增范围。
- T1-F2：ADDRESSED，SatisfactionService282有效rating分母/null/sample/NO_DATA，Task1ReviewSourceSqlTest84空日及全未评价日覆盖。
- T1-F3：ADDRESSED，TraceQueryService329强制注册resource且producer一致；TraceAuxiliaryIdentityTest30缺失/未注册负例与可信正例保留，两root自身token4+3=7。
- T1-F4：ADDRESSED，TraceQueryService474/2054复用授权快照；TraceAuxiliaryIdentityTest47模拟次读B且verify一次读取。

corrected实际SQL RED日志148核实expected STALE but was FRESH（7/4/0/0、exit1），不是旧NO_DATA错误夹具。New Breakage：无独立新增Critical/Important；F1仍阻断。Spec Compliance/Code Quality均Needs fixes。

Cannot verify：34/798/XML/HTTP采用主代理已核实终局，本次限定复审未重跑；只针对F1补读邻接后处理与corrected RED日志。Out-of-Scope：Task2–8、公共写、Insight、frontend、七仓/生产部署及并行文档。当前开启round2/5，由同一实现者只补F1三分支，先RED后最小GREEN再最后无排除full/HTTP，完成后仅复审F1与fix新回归。

### Round2最终限定复审与签收（7eeb703）

范围144f2f2..7eeb703，3文件、220 insertions/4 deletions。独立读取完整UTF-8包359行至EOF；T1-F1 ADDRESSED，Spec Compliance Approved，Code Quality Approved，Round2 Approved，仅限Task1既定范围；无新增Critical/Important。F2–4沿用Round1关闭，不重复审未触及代码。

- MetricsQueryService723：空结果保完整授权映射，仅FRESH→NO_DATA，其余WAITING/STALE/NO_DATA保留；总状态用现有strongest。
- MetricsQueryService760：逐系统比较原点与合法点，全非法NO_DATA、旧合法之后最新非法STALE；B鲜点不洗白A。
- MetricsQueryService820：部分过滤重建携带完整states；实际范围仍取readableSystemKeys，无scope/map legacy保原合同。
- Task1ReviewPercentStateSqlTest39：真实SQL/public queryGoverned、GET、异步batch与两种非法/合法顺序；97空结果四系统/WAITING；SystemScopeHttpContractTest203真实GET/两阶段batch。合法[0,1]过滤、threshold与兼容字段没有放宽。

已核有效RED7/7失败、0 errors，精确WAITING RED2/2失败、0 errors；测试设置错误分记。主代理核最后定向35/0/0/0、full805/0/0/0、process exit0，158 XML独立累加一致；真实HTTP24/3/12同快照。复审不再重复整包运行，未修改工作区/index/HEAD或推送。

Cannot verify与范围：本包不证明公共写生产归属、checkpoint多实例/恢复、旧库身份迁移、Insight/Bridge/前端、原生Jiuwen业务、七仓、Finance receipt、Studio生产DB/UI、客户Collector或TLS/proxy。上述保持后续责任门，不因Task1签收关闭。主代理依据独立Approved及真实执行证据签收Task1；整体B1、94/135/SP8仍未签收。
