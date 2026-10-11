# 共享 T0 准入台账逐案验证（2026-10-10）

1011后续补测现行见[下一包报告](jiuwen-nextpack-clock-storage-performance-20261011.md)：T0整文件新增SKEW04后11/11，隔离存储两档真实HTTP/JPA/H2补足STO03/04/06，加SKEW04仅四案新增，正式71/134/24。ADM02首30305ms失败保留，单JVM只读探针4/4后完整复跑17409ms，首次发送30秒/生产PT30S不改。下方67/138/24、“STO06仅切片”及现行标题均为此前包的历史阶段，不再代表最新状态；旧取证不删除。

## 1011末次容量与时钟逐案（现行）

默认新后端manual084122实际READY7/7，原生完整指标/六面撤权前置满足后，末次t0-admission-20261011-092110整文件10/10、1.4分钟、exit0（reviewed-t0-final4-1011.log）。仅STO-01/02/07、SKEW-02/03/05六案NOT_RUN→PASS；OJ26/53/15、T041/85/9，合计67 PASS/138 NOT_RUN/24 BLOCKED。生成器保留135已有判定并重算；STO-06不提升。下方61与57等为历史阶段。

- STO-01/02：SQL真CLOB、超过200KiB属性成功持久化，详情55个4000字符属性逐一完全相等；治理prompt32768字符、尾USER及SHA相等，HTTP parsed1/failed0。合成安全字符串，不含客户数据。
- STO-07：直接backend两JSON-only入口分别415，新日志offset后有两条明确不支持protobuf原因。首轮打UI标准入口404属于测试地址错误，失败保留。
- SKEW-02/03/05：三同名负样本台账SQL/API一行3，子越父末一行1；SQL原起止UTC毫秒、负duration和parent逐字段等于报文，详情原负1000ms与偏移徽章，实际Inspector原负值/原起止一致。H2既有JDBC Asia/Shanghai墙钟解释已明确，未改变库时区或时间值。
- 首轮列类型大小写与SQL时区为夹具错误；随后实际负值UI两轮仍失败，定位TVD/Inspector与公共normalizeSpanNode，组件绕过归一层造成漏测。新增完整归一链先2F→14定向，最终前端890/890、build35.30s、真实10/10。不能用旧组件绿或徽章存在代数值真值。
- STO-06只证合法200、非法JSON400的两入口响应同合同。原案还需持久化失败999/1及开关降级行为，仍NOT_RUN，不因同文件其他案通过代签。其他SKEW样本剔除/指标角标/混合批未由本次代签。

精选JSON与负值页面：[reviewed/t0](evidence/jiuwen-native-cold-stale-20261011/reviewed/t0/t0-clock-skew.json)；自动化与复跑入口沿用下文，不启停、不清库、不自动改判。源码/图契约/Java/冷端/STALE最终结果另见jiuwen-native-cold-stale-20261011。

1011追加当前结果（覆盖下方两案历史状态）：新增ADM-05..08完整签收，正式合计61 PASS/144 NOT_RUN/24 BLOCKED，OJ26/53/15、T035/91/9，仍229。完整六案实际6/6、exit0，run=t0-admission-20261011-011316、1.2分钟。05 NON_REALTIME_STATUS增1且USG-007事实0不变；06同HTTP批GAUGE拒收增1而COUNTER唯一事实7；07固定标签拒收增1且随机model事实0；08三种合成敏感值在SQL/API detail/hash零泄漏。四JSON按原ID精选；首轮4PASS/2FAIL只因测试SQL写成value而非metric_value，实际SQL错误明确拦截、不冒充无事实，已修测试后整批复验。原02/03本轮再过，分别3.924/26.579秒；不覆盖原精选主证据。

状态（2026-10-11收口）：TC-ADM-02、TC-ADM-03完整逐案通过并已回写；OJ94加T0135合计57 PASS、148 NOT_RUN、24 BLOCKED。原正式135条不新增编号，余案与外部门分开。前置manual182352统一栈READY7/7、原生/指标/六页复验通过；本批不并跑洞察性能测量。

## 设计与测试方法

承接00、55/56、72 N.29和《多系统并存与语义映射配置化-测试用例-0922》§五。无生产代码/配置修改，不以单元测试替代部署证据。实际统一9090/8765、共享H2、已登记native-jiuwen/native-jiuwen-e2e机器身份；每案随机唯一的合成指标名，无真实客户数据或交易。原生业务及客户Collector验收不由本批代签。

- TC-ADM-02：先SQL确认三名称无历史行，分别投递1、2、3个未映射点；从投递开始计时，30秒内必须自然flush落库为恰三行，均UNMAPPED且计数分别1、2、3。独立H2只读轮询，不先调用会主动flush的admin API；随后才核授权API三行、数值和系统回执一致，其他系统无这三名称。
- TC-ADM-03：唯一未映射名分10个连续HTTP批次、每批100点，实际合计1000点；自然flush后SQL恰一行、UNMAPPED、count_value=1000。admin API一致，再读SQL仍一行/1000，不以1000行或历史累计替代。原案未要求30秒，本案等待预算45秒，不外推全局吞吐SLO。
- 证据只含本次随机名称、点数、计时、拒收原因、SQL/API选定字段和系统范围，不含机器令牌、Cookie、旧业务正文。失败保存本次安全摘要；任何断言不满足则不回写PASS。

自动化：`test/observability/e2e-t0-admission-ledger.spec.mjs`。完成后按原ID回写正式账本并重跑只读检查/计数，才同步00/72及计划；不由1049后端全量或本次脚本存在推断案通过。此为对现存部署行为的首次逐案补验，不声称已发生生产修复RED→GREEN。

## 执行结果

1010首轮及可交付入口轮均2/2、exit0；交付轮ADM-02为12.233秒/三行1、2、3，ADM-03为26.528秒/单行1000。1011首复跑1F/1PASS（下节保留原因及补正）；加观察记录的原预算复跑2/2。剩余30秒预算补正后两轮均2/2、exit0，分别56.1秒和37.9秒整文件耗时，非单请求时延。

精选主证据来自manual182352/t0-admission-20261011-003133：ADM-02为20.165秒，SQL自然flush三行1/2/3、UNMAPPED，授权API完全一致、mbank-demo无同名行；ADM-03十批1000点，投递1.298秒、自然flush26.894秒，SQL单行1000、API及API后SQL仍一致。再次复跑003253分别3.283秒及27.813秒，仍完整通过。精选JSON在[evidence/jiuwen-t0-admission-20261010](evidence/jiuwen-t0-admission-20261010/TC-ADM-02.json)，失败JSON单列保留，不覆盖历史。

账本仅两个NOT_RUN改PASS，生成器保留135条已有判定；核对及只读导出为OJ26/53/15、T031/95/9，合计57/148/24，ID基数仍94/135。单元/浏览器子检查不自动提升其他案。无生产代码修改、无重启/历史清理、无外部组件安装。

复跑（仓库根目录、PowerShell 7；已有栈先status，不重复start）：

```powershell
pwsh -NoProfile -File scripts/observability/restart-jiuwen-manual-stack.ps1 -Action status
pwsh -NoProfile -File test/observability/run-t0-admission.ps1
python test/observability/acceptance_ledger.py --check
python test/observability/acceptance_remaining.py --output tmp/test/jiuwen-task6/acceptance-remaining-current.json
```

入口复用本机账号/机器令牌但不打印，不启停服务、不自动改账本；实际正常metrics栈及六面撤权/完整原生指标证据缺任一项即拒绝。若没有活动栈，先按恢复报告默认完整启动与verify步骤准备。全部当次输出在tmp/test，严禁上传auth state/原始凭据。

## 1011 接续发现与补测设计

1011容量接续（执行前登记）：TC-STO-01/02以独立随机Trace投递55个各4000字符的普通安全属性（持久化JSON超过200KiB）及恰32768字符的治理prompt，尾部含合成`[USER]`标记；核HTTP parsed/failed、H2 CLOB类型/字符长度及完整原文、授权详情属性逐项相等。不以单测limit常量或请求大小代替持久化。TC-STO-06分别直连backend两个入口，发送同结构的合法容量批及确定性非法批，核响应状态/正文相等；这只签当前配置下两入口同合同，不代STO-03/04开关正反态及999/1持久化失败门。TC-STO-07两个入口直连backend发protobuf，分别415，核本次offset后的两条明确服务端原因。首轮标准入口误打UI proxy得404属于测试地址错误，保留失败，不修改平台路由迁就测试。任何不满足均不回写PASS；不写历史业务、不清库、不改变共享栈开关。

时钟逐案追加（执行前登记）：TC-SKEW-02/03/05投递三条同操作名负耗时span和一对子span越父区间样例；核台账聚合一行/3条与越界一行/1条、H2原始起止毫秒/负duration/parent不变、详情原因和实际Inspector负值及偏移徽章。代码审阅发现TVD模型把duration clamp为0，需真实页面反例确认；当前只登记，不在活动矩阵过程中修改前端。若需要修复，绘图几何仍可非负，但数值和原始时间必须分离保存/显示，先RED再修，完整Vitest与真实页复验；不签时延聚合/999混合批或指标角标等其他SKEW案。

下一批施工设计（执行前登记）：沿用原TC-ADM-05..08，不增ID。05向已登记native-jiuwen发送USG-007的规范名及显式ai.metric.id，独立核NON_REALTIME_STATUS增量和该指标事实数不变；06同一OTLP HTTP批次发送RUN-011错误GAUGE和合法DELTA COUNTER，用随机model在SQL核只有合法点及数值，并核INSTRUMENT_MISMATCH增量；07显式RUN-011但gen_ai.token.type=output，核FIXED_TAG_MISMATCH增量、可读detail和随机model无事实；08随机未映射名携带合成手机号/卡号/令牌串，SQL与授权API仅取该名，detail/sample_hash不得含任一原值。共享规范名不能冒称随机独占名称，采用发送前主动flush基线及发送后精确reason计数差1；本批不要求自然30秒，不干扰已签02的观察。当前其他AI暂停，若发现并行同reason写入则不以聚合差值代签。全部仍为合成准入证据，不代原生并行/崩溃或客户生产门；任一失败不回写PASS。

复跑ADM-02未过旧28秒轮询，不能直接沿用1010两次通过。只读核失败三行最终计数1/2/3，first_seen_at均为00:27:32.775；本轮三个机器请求在00:27:04.247～04.302，flush开始相隔约28.5秒，落在原轮询已结束但原案30秒尚未结束的间隙。该时间戳是flush开始，不当作提交完成证据，不倒签失败轮。接续加实际开始时间、每次SQL观察和失败耗时；轮询改用从首次投递起的剩余30秒预算，成功后仍严格校验总耗时不超过30000ms，不先调admin API、不延原案门。不改生产刷新周期/线程或数据。新版本实际重跑通过并保留原失败后才回写ADM-02；ADM-03独立判断。

交付入口被*.ps1忽略另立真实git check-ignore反例：3例1F→精确白名单，连readiness共11/11，日志t0-runner-packaging-red/green-1011。只是源打包门，不代替浏览器逐案结果。

扩大回归边界：uv run pytest test/observability实际exit1，Python3.14收集162项但7个收集错误，涉及jiuwen_manual_stack、studio_evaluation_create、studio_evaluation_trace_join、studio_http_compat、studio_native_reference、studio_probe_measurement、studio_workflow_error；缺psutil、openjiuwen或openjiuwen_studio。不是7个业务断言失败，不称全目录绿，不修改旧环境或安装依赖。readiness/交付11例实际通过，Studio冻结环境此前17例是历史独立分区证据，不代该命令。

上述误环境接续补验已完成：用既有tmp/test/studio-pip-20261005/backend/.venv/Scripts/python.exe、PYTHONPATH指向冻结run18/source/backend与本仓test/observability，Studio SQLite/Chroma全部指向新建python-regression-20261011-003834目录；不碰共享H2/活动栈。整个test/observability实际156 PASS、36 SKIP、0失败/错误、91 warnings、175.92秒、exit0，XML tests=192/failures=0/errors=0/skipped=36独立核同数。日志python-observability-isolated-final-1011.log与XML均在tmp/test/jiuwen-task6，精选python-regression-summary.json。无需安装依赖/修改旧环境；36个nginx/bash等环境跳过不算通过、不额外计入正式24 BLOCKED。根环境失败保留，不能描述为原uv命令已变绿。
