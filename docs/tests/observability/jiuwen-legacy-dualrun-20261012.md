# Jiuwen 历史完整解析器与 profile 双跑（2026-10-12）

2026-10-13现行增量：用户已明确接受MAPE-01边界，见§7；下文待裁决/NOT_RUN及旧统计均保过程历史。

## 7. 用户裁决与只读重核（2026-10-13）

现行判据是96项盘点、22原始实时项双跑差异0、74不可比项（22派生、35WAITING_EXTERNAL、17WAITING_SOURCE）数值留空且原因齐，显式ID优先设计变化单列。用户明确接受后，重核六精选SHA、CSV全部字段、当前测试与完整历史夹具SHA仍同，最近默认fresh1201中本类5/5、0F0E0skip。不是本轮新跑parser，不为文档裁决重复全量/部署或写共享库。结果见[重核证据](evidence/jiuwen-mape-decision-20261013/mape-audit.json)。仅TC-MAPE-01新增PASS：T0 83/43/9，OJ 44/35/15，合计127 PASS/78 NOT_RUN/24 BLOCKED；不增229号，其他洞察/原生/依赖/性能/审核不由此签收。

状态：本包执行与回归完成，判据裁决待。正式106 PASS/99 NOT_RUN/24 BLOCKED、70本地不变；未新增签收。TC-MAPE-05在1008已PASS，本轮仅补强证据，不能重复计数。施工与测试设计见 [legacy-dualrun-1012](../../plans/jiuwen-resume-20261004/legacy-dualrun-1012.md)。TC-MAPE-01的“96目录可比子集”与“96条逐指标数值一致”存在边界歧义，暂保NOT_RUN，不能靠填零/双空消除。

## 1. 独立旧输出与范围

旧路径实际编译运行92afed9b6daaec0125d6feb202be998b8a51e0fd完整999行OtlpParserService，原文SHA d2b0435f5b177a967be845b86009ff1503022110ef53c8748d20cadc14ae1eb9；只换package/类名、补两个原同包import、移除Service注册。测试逐字验证机械转换，不从当前profile重写旧映射。旧类只在test-classes，不注册到生产，不触碰共享数据。

两条完整parser共享当前catalog/真实MetricIngestPort/独立H2，固定单系统legacy身份和合成OTLP；同一输入JSON分别重新反序列化，保输入SHA、两份独立SQL输出、逐字段差异。比较18个数值/语义字段，不比较自增ID、幂等fingerprint、ingested_at或新source_series_key。本包隔离的是映射变化，不能称历史全部依赖版本复现、HTTP/原生UI或共享部署验证。

## 2. 测试合同

| 项目 | 独立期望及反控制 | 当前 |
|---|---|---|
| 96目录CSV | 96唯一ID；每项status/instrument/canonical ID、来源、两路disposition与数值/差异；不可比数值留空 | 96行/96唯一ID，22可比、74非可比且数值空白 |
| 22原始实时项 | 固定手算：COUNTER7、GAUGE3、TIMER1.2s→1200ms；ID/规范名/单位相关值/标签/窗口一致 | 双方实际SQL18字段相等，数值差异0 |
| legacy与TTFT | 三legacy名、规范来源、四TTFT各混合大小写、同值alias、缺type/冲突alias；旧新SQL独立 | 15变体双跑通过；缺type/冲突均SQL零行，新台账UNMAPPED/FIXED_TAG_MISMATCH各1 |
| 对账器反控制 | 同行数但值不同、标签不同、缺行都必须发现，不能只核行数或固定delta0 | 三差异反控制及相等正控制通过，见源码方法和fresh XML；空results本身不是断言报告 |
| 旧源完整性 | 原文SHA、实际test类只含可审计机械转换，不替换解析方法 | SHA与逐字转换断言通过，Git原文999行 |
| TC-MAPE-05 | 显式QLT-011优先且不改first_token名；catalog应拒绝不匹配，不伪造派生原始事实；去ID同来源落RUN-004正控制 | 实际profile与SQL/拒收/正控制通过；原PASS补证，不新增关闭 |

目录实测96：AVAILABLE44、WAITING_EXTERNAL35、WAITING_SOURCE17；56DERIVED与40其他instrument有重叠状态。实时原始可比候选22；按状态优先分类，52WAITING和22AVAILABLE DERIVED共74不可直接数值对比，不能把它们记0差异或AVAILABLE。

## 3. 失败与修正

run1默认fresh target073146在testCompile失败，exit1、1:26：机械换包遗漏SpanDurationNormalizer import，未执行目标行为，非生产RED。补引用并同步转换断言。静态核验修正测试误用9参数constructor的memory-only ledger：完整constructor改接真实持久ledger；不添加生产测试方法。CSV delta来自两路实际数值相减。

run2默认fresh定向5/5、0F0E0skip、exit0、XML43.32s、Maven1:52。随后追加显式ID旧路径实际SQL，再冻结611输入文件，默认fresh full1在target-20261012-074048完成1161/1161、206 XML、0F0E0skip、BUILD SUCCESS、exit0、08:34；本类5/5、XML6.083s。611冻结输入逐文件SHA未变，树SHA 94fb0c454de5ddde930af9f519764212efeb20b694243cdaf6bd58092491a11b。不是用前包1156代签。本包仅既有行为补覆盖，无生产修改，不伪造业务RED。

过程纠正：施工记录曾把MAPE05当作待新增核签，最终逐行读取正式账本发现它早已PASS。本包只更新该行证据与复测日期，所有229判定保持；不能用新增JUnit方法数推导新增验收数。

## 4. 待裁决与下一步

TC-MAPE-01保原判据：实际双跑结束后分别报告数值差异与拒收/治理语义差异；若只22原始项可比较，原文要求96数值一致不能暗改为已满足。建议待实际结果确认后，将判据明确为“96项逐项覆盖，可比原始项双跑差异0，派生/WAITING逐项说明且不造数”；这是判据澄清建议，本件未自行生效或签PASS。

显式ID与TTFT规则冲突时，历史完整parser在resolve之后还会覆盖成RUN-004；当前profile按原MAPE-05要求显式ID最高。双方实际输出已补：旧SQL为RUN-004/TTFT/1200，当前profile保QLT-011且rename为空、当前SQL零事实并持久NAME_MISMATCH=1；去ID当前SQL为RUN-004/TTFT/1200。这是有意语义变化，不能为了双跑0差异恢复旧覆盖，也不能藏进全局零差异结论。数值可比与冲突优先级分轨说明。

### MAPE-1012-01：判据歧义待用户裁决

已请求确认“96项逐项覆盖；22原始实时项双跑差异0；74不可比逐项说明且不造数；设计规定的优先级变化单列”。尚未收到明确答复，建议不自行生效，TC-MAPE-01保NOT_RUN。这不是18外门的新成员，不改变LOCAL70或229基数。其余本地包可继续。

## 5. 证据与复跑

[96项CSV](evidence/jiuwen-legacy-dualrun-20261012/catalog-96.csv)、[清单与原件SHA](evidence/jiuwen-legacy-dualrun-20261012/manifest.json)、[默认全量安全摘要](evidence/jiuwen-legacy-dualrun-20261012/fresh-full-summary.json)。完整当次输入及两路SQL在tmp/test/jiuwen-legacy-dualrun-20261012/dualrun-full1；精选保paired SQL，省略22项及15变体的完整输入JSON，但保来源样本、input SHA及原件SHA。JSON经UTF-8 LF归一，原件/精选SHA分别记录，不声称字节相同；不提升含认证属性的完整JUnit XML。

```powershell
.\mvnw.cmd -o -f observability/backend/pom.xml '-Dtask1.evidenceRun=dualrun-retest' '-Dtest=LegacyMetricDualRunAcceptanceTest' test
.\mvnw.cmd -o -f observability/backend/pom.xml '-Dtask1.evidenceRun=dualrun-full-retest' test
```

执行目录为仓库根；两个命令顺序运行，均默认新时间戳目录。首次命令为定向，第二条才是完整回归。不得改成共享数据库或对真实敏感数据调用历史类。本包未部署、未启停共享栈、未改恢复历史库、未提交推送，也不替代原生UI/生产性能/最终独立整包审核。

## 6. 收口核查与下一包

账本守卫10/10、remaining工具10/10、四套账本check均exit0，表格真缺陷0、diff-check0。保存变更前后人工字段摘要，确认所有229判定不变；除MAPE01/05的证据/复测等人工字段外，其余已填人工字段保持。当前106/99/24，123未签为LOCAL70、LOCAL_DEPENDENCY13、Studio后续22、EXTERNAL18。无新增PASS，不把已PASS的MAPE05再计一次。原件与精选JSON（去所声明input投影）内容对应、各自SHA、Git999行原文、611源/全量log/专项XML SHA均已实核；Maven进程已exit0。

下一独立包[事件指纹兼容与回滚阻断](../../plans/jiuwen-resume-20261004/fingerprint-rollback-1012.md)已完成原案及代码摸底，拟补FP04真实投影/SQL/幂等及FP05双系统碰撞SQL。设计已落盘、测试未实施，不受MAPE01裁决阻塞，也不先签它们。
