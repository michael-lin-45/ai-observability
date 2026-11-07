# P06 EVT-10 oracle 配套交接（1107）

本轮 `evt10-1107b-20261107-153134` 的已确认结果是 FAIL：requested5、attempted1、投前 SQL 0/5、oracle NOT_RUN/spec-missing。r1 在 collector readiness 失败，不能写成五轮在跑或投前 SQL 5/5。275文件/147.91MB诊断现场归原 owner 保留，主线不清理它。

主线交付三个 CLI 入口：schema-v2 spec 冻结入口、H2 CSV→platform 行、tapA JSONL→source 行。**实际执行 spec 仍缺来源**：现有 release manifest 和 execution-inputs-baseline 是制品/角色清单，没有独立的 identity/phase/attempt/service/scope 执行预置。不能从已跑或历史 Span 行数、全局 SDK scopeInventory 倒造期望。

工具位置：`D:/GitHub/worktrees/mobile-ai-bank-demo-integration-1101/test/observability/jiuwen_evt10_evidence.py`。原严格 harness `jiuwen_evt10_span_oracle.py` 未改；组件验证为29项（新工具13项、原oracle16项），不等于EVT-10原生通过。

## 原 owner 下一单轮先补的输入

1. 由独立执行 fixture 提供本轮的真实 Trace 和逐执行预期：`identity, attempt, phase, service, instrumentation_scope`，另列 phase 次数与外部父ID。逐轮分开，五轮不能随意复用一个不同Trace的 spec。预置必须先于平台结果读取，不能由投后行反推。
2. SQL 当前六列不够。转换器要求真实的 `TRACE_ID, SPAN_ID, PARENT_SPAN_ID, SERVICE_NAME, ATTRIBUTES, START_TIME, END_TIME, STATUS_CODE, INSTRUMENTATION_SCOPE`（列名大小写不敏感）。scope必须来自平台独立持久记录，不能SQL写常量、借spec或tapA回填。现schema没有独立scope列，需先核真实存储出处；平台持久化若确有缺口另列主线必要整改，不靠转换器补造。
3. tapA每个span必须保留原 `traceId, spanId, parentSpanId, serviceName, _scope, startNanos, endNanos, statusCode, attributes`；`statusCode`须从原SpanData得到 `UNSET/OK/ERROR`。旧describe摘要没有status，不可默认OK或UNSET。
4. 两侧须保留可关联到独立预期的真实执行identity/attempt/phase属性。映射只指定原属性名，不能给常量值或让Span ID充当执行ID以掩盖重复埋点。若当前源没有这些事实，先补独立执行来源，再做oracle。
5. H2时间必须有明确单位/时区及实际精度。带offset ISO可保留9位；无时区TIMESTAMP文本拒绝，不拼Z。源/平台若已丢纳秒，判差异；不截源时间、不降精度凑绿。

当前driver的新诊断可能仍在改动。旧r1实际没有PRE_SQL行/目录，原因待绑定当次源码及单轮探针；不得用后来修改的driver顺序追认旧执行。原owner需捕获collector真实argv/PID/创建时间、stdout和stderr、实际exit以及两个端口归属；不能归为“环境偶发”。内存低于门限时不重开五轮。

## 严格v2 spec与冻结

spec只含原harness的六个字段：`schema_version=2, trace_id, unit, phases, expected_executions, external_parent_ids`。使用本转换器时unit为`epoch_ns`。run/release来源信息放独立freeze receipt，不能加进spec破坏严格schema。

先由独立fixture生成真实 `$Plan`，再填本轮 `$RunId` 和原release `$Manifest`。以下变量必须指向本轮实际路径；不是可冒充来源的示例spec。

```powershell
$Tool = 'D:/GitHub/worktrees/mobile-ai-bank-demo-integration-1101/test/observability/jiuwen_evt10_evidence.py'
# $Plan: 独立fixture给出的本轮v2预置清单
# $Manifest: 本轮已冻结release manifest
# $Frozen: 本轮不存在的新目录
# $CaptureCsv / $Platform: 尚未产生的平台CSV/行JSON路径
python -X utf8 $Tool freeze --plan $Plan --manifest $Manifest --run-id $RunId --output-dir $Frozen --platform-path $CaptureCsv --platform-path $Platform
if ($LASTEXITCODE -ne 0) { throw 'spec freeze rejected' }
```

产出 `spec.json`、原字节 `release-manifest.json` 和 `freeze.json`，create-only，记录真实冻结时间与SHA；若声明的平台捕获路径已存在立即拒绝。read-only文件属性及hash只证明字节/顺序守卫，不单独证明计划来源独立；该来源仍须人工审查。**冻结入口必须在读取本轮待比较平台结果之前调用**，不要在五轮后调用旧freeze函数回填时序。

没有真实计划就没有可执行spec。当前主线没有生成带历史身份或占位身份的“本轮冻结件”。

## 两路转换与oracle

映射JSON为schema1，仅指定三项真实属性名。下列属性名是字段格式说明，须替换为独立fixture实际写入、两侧确实保留的键；不是生产新埋点或既有属性的声明。

```json
{"schema_version":1,"execution_attributes":{"identity":"<实际执行身份属性>","attempt":"<实际尝试属性>","phase":"<实际阶段属性>"}}
```

```powershell
python -X utf8 $Tool platform --input $CaptureCsv --mapping $Mapping --time-unit iso --output $Platform --receipt $PlatformReceipt
if ($LASTEXITCODE -ne 0) { throw 'platform rows rejected' }
python -X utf8 $Tool source --input $Tap --mapping $Mapping --label $ActualTapLabel --output $Source --receipt $SourceReceipt
if ($LASTEXITCODE -ne 0) { throw 'source rows rejected' }
$Harness = 'D:/GitHub/worktrees/mobile-ai-bank-demo-integration-1101/test/observability/jiuwen_evt10_span_oracle.py'
python -X utf8 $Harness --spec (Join-Path $Frozen 'spec.json') --platform $Platform --source $Source --output $Verdict
if ($LASTEXITCODE -ne 0) { throw 'row oracle rejected' }
```

如SQL真实输出为整数纳秒，改用`--time-unit epoch_ns`，不得按数值位数猜单位。转换输出保留每条记录及重复，不去重、不补点；仅投影oracle字段，不带原prompt/任意attributes。输入和映射SHA、输出SHA、行数写receipt，输入变化/输出已存在/缺字段均拒绝。两路输出时间统一为精确纳秒字符串。source标签严格按实际tap label选择，不能把tapB当tapA。

`CONVERTED_ROWS_ONLY`只代表字段转换；`ROW_COMPARISON_PASS`只代表原harness的逐行比较。二者均不独自证明实际SDK来源/装载、release/scope闭包、D1–D5四层、投前SQL与五轮准出。EVT-10仍按完整原判据接收。

## 当前接收边界

| 项 | 当前状态 |
| --- | --- |
| 冻结入口及两转换器 | 工具组件已交付，29项通过 |
| 本轮真实schema-v2 spec | WAITING_SOURCE：独立执行预置不存在；无spec文件 |
| 六列旧CSV / 缺status旧tap | 不足转换，明确拒绝，不补造 |
| 15:31本轮 | FAIL；仅r1，投前SQL0/5，oracle NOT_RUN |
| 下一次单轮探针/五轮 | 原owner按资源与新采集/前置冻结准入执行，主线本次未重跑 |
| Core外部smoke | BLOCKED/未执行，和本工具回归无替代关系 |

### D48 对外包的接续条件

平台接收新包后须冻结`observability.ingest.span-source-v1-enabled=true`及实际加载JAR，不得在旧P06窗口上切换模式追认。原owner可只导出spans的TRACE_ID、SPAN_ID、PARENT_SPAN_ID、SERVICE_NAME、STATUS_CODE、ATTRIBUTES六列，保留真实CLOB对象；调用本工具`platform --source-envelope-v1 --time-unit epoch_ns`，其它input/mapping/output/receipt参数不变。该模式仅使用保留对象里的typed原始scope/纳秒，旧start_time/end_time即使被归一化也不参与对账。不允许SQL写常量scope或从tap/spec填充对象。

默认列模式保持原严格合同。新v1对象仅为字段原件，不能单凭version字段、flag名或JSON存在断言运行来源；需绑定新Trace、执行前独立spec、实际backend JAR/启用配置。旧行缺对象必须拒绝。tapA的status与独立执行预置仍由原owner补齐，不因平台修复自动具备；原harness判据不变，实际EVT-10仍NOT_RUN。

D48组件交付源码：955ab1c4b564917ea81070c5a808bcd31b1da991。最终单次Java18项零F/E/SKIP、Python33项独立通过，真实打包三class SHA一致、H2 CSV至原oracle合成桥通过。原件与唯一JAR保留于E:/Jiuwen-d48-originals-1107，JAR SHA fe0d1e15cd8b62c453e9e4d5f802b3befd4ccc8a9336d89916139b984070986e。该制品包含既有未提交D36源码，**不是clean HEAD候选，不能直接替换P06旧冻结包**；原owner应审查并受控接收适用源码后冻结真实运行闭包。真实执行spec仍WAITING_SOURCE、tap status原件仍缺源、实际oracle/五轮NOT_RUN。[组件摘要](../tests/observability/evidence/jiuwen-m1-span-source-1107/summary.json) · [清理回执](../tests/observability/evidence/jiuwen-m1-span-source-1107/cleanup-receipt.json)。

### D52 离线来源钉扎工具

主线接回完整离线build_release/verify_offline/negctl/shared-lib工具切片，来源为ecdf2a5固定tree；外包脏的SDK inventory装配未自动合入。来源固定为完整commit:sourceRef，冻结、原始blob/object ID与只读校验同源；声明旧commit却冻结HEAD必须判红，禁止重写旧baseline或追认旧窗口。最终run5独立26项检查通过，其中一项执行原7负控；未起业务服务，不替代D1–D5/EVT-10。原owner明确接收并整合实际SDK scope闭包后再生成新离线候选，不能直接替换现役release。详[修复报告](../tests/observability/Jiuwen-Java高码-P06离线来源钉扎修复报告-1107.md)。真实spec、tap status与collector单轮仍待来源；三件求助不记成真实齐备。


### 1108 当前三件交付核实与前置顺序更正

**未三件齐备：真实本轮spec未交付；两转换器与冻结入口已完成。** 当前工具/test字节精确匹配955ab1c，重新运行工具17项与原oracle16项共33项全部通过、actual0；仅工具组件，不是EVT-10通过。[本次核实回执](../tests/observability/evidence/jiuwen-p06-evt10-recheck-1108/status.json)。

外包最新说明的新五轮尚未执行，窗口尚未产生；15:31旧r1失败只能作历史诊断，不能拿来回答新五轮窗口路径。**不得把“先提供五轮窗口根目录”作为生成spec的前置**。当前应先取得独立受控执行fixture的trace/identity/attempt/phase/service/scope及次数/外部父来源，由主线freeze入口在读取本轮待比较平台结果前冻结逐轮spec，再单轮探针；不是等五轮跑完后倒造spec。

主线仍欠“可执行真实spec”的交付，不能把freeze命令或合成测试spec当成完成。预置值必须与P06实际执行fixture及属性映射接通；缺实际来源先列出缺项对齐，不能改填release角色或由投后span反推。当前定点wrapper/driver未发现调用主线转换器；wrapper的轮后New-P06OracleFreezeReceipt也不能替代执行前冻结。需要原owner把已交付入口接在读取本轮待比较平台结果前、转换器接在真实导出之后；受控执行预置及两侧属性来源核齐后才产真实spec。未写外包仓库、未起五轮、未更换release或伪造身份。


### 1108 D59 现行顺序、真实来源与准入检查

原harness冻结边界是读取**本轮待比较平台结果前**。旧“任何平台读取前、包括preSQL”过强作废；无关历史preSQL不等于当前结果读取，但不能仅靠文件名声明无关，亦不能用它或源/平台Span反推expected。SDK动态身份可由独立真实执行ledger生成后冻结，前置工作负载/phase预期仍需独立来源；**当前ledger与原生Span的关联未交付，不因此产生真实spec**。

主线已从136原件定位并核齐旧8b3028 Core的ac367源码锁，原索取问题的“旧Core完整源码定位”部分已自行解决；外包308库存不是完整consumer锁，但不能扩写成主线完全无源。剩余源缺口详[D59报告](../tests/observability/Jiuwen-Java高码-P06-D59冻结准入与执行身份来源核对报告-1108.md)：私有工具invocation/ordinal/attempt没有写入native Span；错误/取消collector不含成功余额完整ledger。P06原owner应交完整独立执行来源、native关联/phase/attempt合同、tap真实status及driver一次接线，主线不拆接一半SDK协议。

新增check-frozen在owner运行锁内、当前结果读取前调用；冻结时立即保存打印的FREEZE_RECEIPT_SHA256为$FreezeAnchor，不得到检查时对可能变更的回执现算。每轮真实runId与spec单独绑定，不能用一份冻结件套五轮。以下变量均须来自真实本轮来源，不是可照抄生成的spec：

```powershell
& $PythonExe $Tool check-frozen --frozen-dir $Frozen --manifest $Manifest --run-id $RunId --freeze-sha256 $FreezeAnchor --platform-path $CaptureCsv --platform-path $Platform --receipt $GateReceipt
if ($LASTEXITCODE -ne 0) { throw 'EVT10 frozen inputs rejected; do not read current platform result' }
```

成功仅FROZEN_INPUTS_MATCH_SOURCE_REVIEW_REQUIRED；真实独立来源/实际加载/运行锁/五轮完整门均不被代替。缺件直接拒绝，无假gate receipt、不起服务。最终create-only源码快照47项（14新准入+17转换/冻结+16原oracle）独立通过，缺真实spec负控actual1且无输出。真实spec仍WAITING_SOURCE、五轮NOT_RUN，未写外包、未替换其release或宣称三件齐备。

本单元七要素：P06-D59/共享验收工具与来源审查；起点8efbb199、既有Python和冻结8b3028/ac367源锁，只读外包；允许本工具/新准入测试/报告与主线单写总表，私有E:/Jiuwen-p06-admission-1108，无端点/数据库所有权新增；判红为缺冻/漂移/错轮/结果已读仍通过，或借工具绿签native；回归47项及真实release引用缺spec负控，原33工具门复用定义重跑实际；原生停在SOURCE_COMPONENT，真实ledger/native关联与五轮由P06原owner完成，Core外部smoke不替代；停止点工具准入与可审查来源缺口，实际spec仍不伪造。D59-DEC-01纠正过强时序，D59-DEC-02保持完整P06归属，均记入总表。
