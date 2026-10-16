# LOCAL46统一验收报告（2026-10-14：34已签、12未签）

1014最新补签仅TC-UI-02：[UNKNOWN/Trace报告](jiuwen-unknown-trace-projection-20261014.md)和同名精选证据为准；用户批准独立管理员诊断、真实正反HTTP/UI/SQL、默认fresh1257/225 XML、前端981/build及正式副本browser9/9已核。账本工具实测164/41/24，LOCAL34已签/12未签，余65=12/13/22/18；其余明细SHA及LC/SP文件未变。下文33/13、163/42/24为此前UI06阶段。Trace首行3827ms通过原交互门，不能据此签OS冷端或REG03整案。

## 当前结论

本报告统一覆盖启动时固定的46个本地原案，不新增验收编号、不改变229总分母。当前已核签34个原案，正式账本164 PASS、41 NOT_RUN、24 BLOCKED（OJ68/11/15、T096/30/9）；剩12本地、13本地依赖、22Studio后续、18外门，共65未签，REG03仍未全绿。历史：UI06阶段为33案与163/42/24、13本地、共66未签；更早32/14及162/43/24亦保阶段快照，不能当现行数字。

起点清单：`tmp/test/jiuwen-local46-20261013/remaining-start.json`；实施计划：`docs/plans/jiuwen-resume-20261004/local46-1013.md`；设计权威：00索引及72头部LOCAL46增补。BOM-04唯一判据变更已获用户明确裁决：本期Python/Java真实组合及Finance/Studio未建通道拒绝，四组合全通仍未实现。

完整[46案结果与缺口矩阵](jiuwen-local46-case-matrix-20261014.json)及[独立审核记录](../../reviews/observability/LOCAL46统一收口独立审核-20261014.md)已补齐。独立审核核实31条签收差分、46精选文件哈希、1243/222 XML、原生因果链及性能全部样本，未发现需撤销这31案的Critical/Important；不等于整个历史分支审核完成。

## 已完成实现及验证层次

- 批量可靠事件独立事务及坏项隔离、真实Redis脱敏、用户稳定身份筛选、来源能力显式声明与授权交集、21指标候选清单和拒收Top-N、通用终态adapter秘密治理及独立OutcomeProfile。
- 原Swarm通过原始extension import API装载，不fork应用；实际agent/tool/LLM/终态、SQLite源outbox→平台事实逐字段/重试对账、完整5分钟指标源/库/查询双跑。来源自身既有session指标带高基数维度不冒称已全域消除；新增context/trajectory未引入这些维度。
- 原生上下文压缩使用原引擎、正常历史输入、真实回调；源提交→压缩→下一提交的显式版本/引用进入可靠事实。测试隔离workspace调低阈值不是生产推荐配置；没有手工发压缩回调或从Span恢复事实。cv1是实际模型输入内容指纹，不冒充上游原生window_id。
- Java使用当前仓新增的高码Demo UI，不是上游官方低码前端；真实HTTP/SSE、可靠事件、Trace/Replay与Collector日志，五页七洞察Tab走同一观测台。
- 当前Modal原先漏消费contextChain，已抽取共用只读组件接两个入口；不按相邻记录推因果。独立审核R5另抓元数据String/整数/小数/科学计数脱敏绕过，已真实RED后修读侧，正常数字保型、持久审计身份不重写。

## 验证记录与限制

| 层次 | 已读回结果 | 签收限制 |
|---|---|---|
| 后端最终全量 | 默认fresh1243/1243，222 XML，0失败/错误/跳过，07:56，exit0；657输入SHA守恒 | 未带固定输出目录；修前1242保历史 |
| R5定向 | String、整数、浮点/科学计数各有有效HTTP RED；末次3/3，exit0 | 迭代证据不替代上项最终fresh；R5限定静态复核关闭 |
| 前端末次 | 111文件976/976，380.07秒；build12.90秒 | 历史969/970失败和中间975保留，不累计轮次 |
| Python归属/可靠上下文 | 44/44，真实Framework及SQLite、拒绝ambient借用、弱引用身份隔离 | 不代跨进程持久owner证明或商业模型 |
| 原Swarm末次 | 新制品原UI/四角色/工具/对账6，五页七Tab1，实际首完整5m指标1，原生压缩1；均exit0 | 不是银行交易receipt；测试压缩阈值已恢复并只重载自有Swarm |
| Java末次 | 新制品当前Demo UI/整链7，同一参考五页七Tab1，均exit0 | 无上游graph definition时仅已采集调用，不猜业务路径 |
| 公共治理浏览器 | 6合同检查通过：21候选、仅trace缺源、SQL Top-N、跨语言正文、三键冲突、全局回落探针；独立窄屏往返最终1通过 | 合并跑为6PASS/1FAIL导航夹具，原失败保留；最终导航单独10.9秒绿，未把失败总命令称全绿。全局回落探针不签尚待裁决的19 ID原案 |
| STO-08末次 | 同JVM1000span真实HTTP、2预热+8对照；均值差-4.7112%、中位数差-8.0529% | 20样本全保，不据负差声称优化或稳定P95。此测试在08:52完成，早于用户确认暂停段 |
| 共享库 | 离线备份源/副本SHA一致；604旧会话/1405旧轮内容摘要保持 | 总行数随本次验证增长，不等于历史被改 |

## 本批已签33原案

已签共32案：OJ-BOM-04/05，OJ-E2E-01/02/06，OJ-JAVA-02/03/05，OJ-LIFE-05，OJ-LOG-04，OJ-METRIC-03/05/06，OJ-PY-01/03/04/05/06，OJ-SEC-04，OJ-SESSION-05/06，TC-KEY-09/10，TC-SEC-09/10/11，TC-STO-08，TC-SYS-11/12，TC-UI-01/03/04。前31案证据经独立复核，本次仅追加卫生案；未涉及逐案行与LC/SP文件不变。默认fresh、来源/SQL/API/UI原案证据分层，不把合成夹具称原生应用。

精选：[证据清单与SHA-256](evidence/jiuwen-local46-20261014/manifest.json)，47文件扫描0命中；[后端222 XML明细提取](evidence/jiuwen-local46-20261014/backend-final.json)、[原生压缩](evidence/jiuwen-local46-20261014/platform-context-chain.png)、[900px返回](evidence/jiuwen-local46-20261014/narrow-session-return.png)。不发布密码库、运行时Bearer配置、原库备份或含JVM系统属性的raw XML。47精选安全不代全域OJ-SEC-04。

OJ-PY-05证据分两层：上游实际21项清单逐项HTTP→落库或拒收及候选UI；原应用实际发出的指标另按完整5分钟窗口对账。不宣称原应用一次会话真实发出全部21种指标。

TC-UI-06于本轮在用户明确21-ID判据后补完整证据签收，详下方专项节；上述32案列表保前阶段快照，新增后共33。

## 仍缺完整证据的12案及具体后续

| 原案 | 缺口及落地动作 | 协作条件 |
|---|---|---|
| OJ-E2E-04、TC-REG-01 | 保库启动旧手机银行8080及既有5173；本地无资金副作用完整流程与Jiuwen并存，五页隔离及V3同口径对账 | 我方先核旧启动初始化/模型配置，不默认重置或真实交易 |
| TC-REG-03 | 固定92afed9既有18个Playwright spec完整执行；不以当前专项替代 | 我方批跑，失败逐项定位 |
| OJ-JAVA-04 | 当前workflow/agent/team真实来源语义和父子/瀑布对照 | 我方补；不能借名字补GRAPH或把team虚构业务图 |
| OJ-JAVA-06 | 实际Java仅Micrometer运维输出→AI缺源页面 | 我方补；通用ops-only HTTP合同不代真实Java来源 |
| OJ-LIFE-06、OJ-SESSION-03 | 实际failed sibling retry/root成功、空壳tool不重复计数及成功分子/总数 | 我方补；传输ACK重试不是业务attempt恢复 |
| TC-ADM-01 | 双系统各完整全场景后查询metric_id零NULL | 我方补；当前ops+AI两点合同不冒全场景 |
| OJ-E2E-05、OJ-LOG-05、OJ-TOPO-06 | Studio一期实际能力状态入口；仅后端轨A，不启动原Studio前端，不造生产profile | 尚缺可信能力-only入口/来源合同，generic trace-only不代Studio |
| TC-UI-02（已关闭，不计12缺口） | UNKNOWN独立管理员诊断区与Top-N已实际核证，详本包报告 | 历史曾待裁决；1014用户明确独立诊断、正式fresh/browser证据后PASS，不登记为可授权系统 |
| OJ-SINK-01 | 禁外发完整原生链实际网络目标审计及零外呼正负控制 | 我方补；disabled配置或一次netstat不是零调用证明 |

46本地之外原有13本地依赖、22Studio后续、18外门保持独立分类；此报告不关闭Finance真实receipt、Studio生产DB/原UI、客户Collector或第三方实例门，也不声称最终整个历史分支独立审核完成。

## OJ-SEC-04：本期交付冻结卫生验收

以[安全冻结清单](evidence/jiuwen-local46-security-20261014/manifest.json)为准：第一批760件当前交付候选源码/配置/文档/证据和原始manual/Java stdout/stderr，加独立审核指出遗漏的两份必需源模板，共762件唯一输入；每件字节数与SHA再次核实。两次冻结均保留，不覆写原件；缺必需输入硬失败。实际Collector模板是`observability/otel-collector/config-demo.yaml`，不是旧脚本写错的collector子目录。

扫描先对UTF16日志解码；原始111处命中逐行核查为变量引用、合成测试正负控制或日志模块定位，59组精确文件/规则/expected次数豁免，未复核命中0、失效豁免0。补充两个模板命中0。初扫找到的一处真实云演示地址已在自查手册换成占位，冻结的是修后件，不删除初扫失败。出版层首5文件再扫时，原字节照刊的豁免理由自身出现一次日志模块定位误报，另用一条精确expected=1出版层豁免，不改原59组或扫描规则；最终含该豁免共6件、manifest列5件，复扫未复核命中0、失效0、exit0。扫描器与账本合同末次27测试及48 subtests通过。

只发布文件名/大小/SHA、掩码统计和人工核查理由，不发布原始日志、私有共享密码库、DB/备份、含Bearer派生YAML或JVM属性XML。此案仅证明清单内本期交付面；不泛称所有历史代码、未交付demo/载体、任意运行期未来日志或生产安全已审核。独立审查已核第一批760件和59组/111次，并指出两个遗漏；补充两件由本轮执行者核实，追加独立复核仍待，不冒称已完成整个历史分支独立审核。

本案是冻结/扫描补证，无产品源变更，因此复用本批已确认的1243/976全量，不重复构建或部署。下节已执行TC-REG-03；本段旧“仅收集102、执行0”是开跑前快照。762件冻结不覆盖随后修改的回归夹具，须另列增量清单。

## REG-03：旧18文件102测试隔离实跑（1014续）

正式判定保持162 PASS / 43 NOT_RUN / 24 BLOCKED，LOCAL46仍32已签 / 14未签。REG-03要求原范围全绿，不能用两个子批次诊断汇总或SKIP代签。

离线备份refresh3的源/副本SHA相同，副本独立19490/19465，使用已fresh验证制品；字典草稿新建、删除、发布、版本恢复、技术合同闸门和reset均只向副本发出。认证改为真实formLogin、worker API上下文、内存cookie及同源CSRF，不放宽产品认证，不保存storageState。修正旧夹具的snapshotId尾部数字假设、系统选择器与周期选择器混淆、客户端actor不再被信任、异步分页等待、E2E首响与TTFT混用、无定义时“已采集调用”及壳层加载等待。大屏按真实卡片batch的窗口/范围独立重查，不能误取顶栏AGT-001单项请求。

| 批次 | 结果 | 解释 |
|---|---|---|
| 首完整full-140150 | 0通过、66失败、36未执行/跳过，exit1 | 登录错误地发JSON而不是表单；保留错误，不当产品RED |
| 完整full-140500 | 46通过、15失败、41未执行/跳过，exit1 | 15失败逐项核实，旧夹具与真实数据前提分开；总范围仍102 |
| 夹具子批fixture-regression-143844 | 47通过、2失败、9跳过，58测试，exit1 | 大屏先误捕顶栏batch；Trace首屏仍超5秒 |
| 余项及受影响重跑remaining-regression-144458 | 38通过、4失败、6跳过，48测试，exit1 | 大屏/字典/手机UI等通过；含4项与58子批重叠，不累计成106 |
| 按原文件及标题取末次结果 | 83通过、4失败、15跳过，共102 | 仅诊断汇总，不是一条全范围绿命令；REG-03仍NOT_RUN |
| 测试工具Node完整套件 | 36/36，exit0 | 首轮因缺JIUWEN_NATIVE_H2_JAR为32通过/1文件加载失败；补现有JAR路径后完整复跑。新API/真实浏览器安全反例11/11，先RED后修 |

精选统计及全部15跳过原因见 [REG-03诊断汇总](evidence/jiuwen-legacy-regression-20261014/regression-summary.json)。原始失败、截图与JSON留在`tmp/test/jiuwen-local46-20261013/legacy-isolated-1014/`，不发布可能含正文/浏览器状态的原始附件。

四项真实未闭合点与下一动作：

1. Trace首屏原5秒门槛未达：三次8.843、11.449、9.522秒；末次`/traces`约6.889秒，前次8.190秒。仅证实主要等待在该请求，尚未唯一定位SQL/IO/内存因素；不改门槛、不开并行重跑刷绿。当时可用物理内存约465MiB/16GiB，隔离JVM工作集约2.60GiB，属于环境风险而非根因结论；先清退本轮自有副本进程，后续单栈采集SQL计划/耗时、GC/IO及冷暖分轨，再决定最小代码或配置整改。
2. REL-018在真实6h窗口为NO_DATA；原案要求有样本，需旧Spring业务实际失败/成功产生分子分母后核SQL与卡片。不能造数或将NO_DATA改成通过。
3. 近期缺WEALTH_INTERPRET实际RAG retrieve/rerank及三指标证据，需旧Spring理财解读真实轮次。另15跳过为1项无诊断异常行、8项缺相应Graph/CHAT/旧keep-open前提、6项缺旧场景种子；逐条补源，不能由组件测试替代原页签收。
4. 漏斗旧测试从浏览器模拟ACCEPTED并要求终态200，现写安全正确返回403。保持金融终态仅可信服务端写入；后续用受控Demo可信receipt的正向整链加浏览器伪造拒绝的反向整链，不以恢复旧不安全200换绿。

隔离遗漏REG-1014-ISO：首完整轮漏斗页面沿旧手机Vite默认`/obs-api`代理指向共享9090，可能追加合成公共埋点；API上下文隔离不等于浏览器隔离，不再宣称整轮共享库零写。没有执行共享库清理/reset，未删除历史，具体新增范围尚未核定；本轮不通过删除共享数据“修证据”。现已增加浏览器侧真实转发到副本、原状态原正文保持及未模拟异源业务API拒发；实HTTP+Chromium反例先2F后通过，末次48子批已启用。只对两手机页测试启用路由保护，不改console性能测试HTTP缓存模式。API全部HTTP方法及重定向也失败关闭。此整改是测试工具，不修改生产业务入口。

历史备注（已被本包明确裁决取代）：当时用户答复将UNKNOWN问题交另一Java手机银行AI处理，不是ACL裁决，TC-UI-02曾待定。此后用户明确选择独立管理员诊断区，已按本包报告核证PASS；仍不接管另一载体、共享启停或扩大业务权限。

## TC-UI-06：21个完整ID正式收口

用户1014确认按真实21完整目录ID验收，旧19为历史文字错误。固定92afed9 Factory与当前文件内容一致；实际恢复库自定义配置只有20 ID，少BUS-001/QLT-023、多QLT-027，不将用户自定义配置视作回落缺陷或覆盖共享配置。测试在owned副本内用已fresh验证类的真实DefaultDisplayConfigFactory生成配置，经正式PUT装载，核全局/Python/Java三范围配置完全一致、21 ID逐一有可见卡片消费者、实际batch逐ID回执及DOM标题/卡片数量，finally经PUT恢复原dashboard与monitor并核相等。

首次21专项因20-ID当前配置不匹配失败，属前提而非产品RED。第二次160158命令1/1但目视发现Java默认输出编码导致标签乱码；同源乱码期望掩盖问题，因此该目录已加INVALIDATED，不能签收。明确UTF-8及独立字面中文标题、无replacement字符断言后，最终171820为1/1、exit0、27.8秒，已目视中文正确。仅最后一轮签收；不把前次假绿或重试累计成通过。

精选 [21-ID三范围矩阵](evidence/jiuwen-dashboard21-final-20261014/ui06-21-id-matrix.json)、[最终命令/退出码](evidence/jiuwen-dashboard21-final-20261014/run-summary.json)、[清单及三张截图](evidence/jiuwen-dashboard21-final-20261014/manifest.json)。本案验证配置回落及消费，不要求三系统业务值一致、不把NO_DATA当真实值、不签冷端性能或全页视觉体验。

657后端输入SHA仍同，本轮仅夹具/测试/文档，无产品修改或共享重部署；已有fresh1243与前端976明确复用，不虚称新跑。两自有副本进程已按PID/路径/UTC身份核验清退，副本/失败/截图保留，无文件删除；共享栈未被启停。49分钟时钟跳变及早先副本进程退出无明确根因，已询问用户，不借此抹去Trace超门。

## 失败保留与问题跟踪

- 原压缩首轮输入不足，未达原引擎2000-token最小目标；增正常历史输入，不改算法门。第二轮源/平台因果通过而当前Modal漏展示，是真实产品RED。首次共享治理浏览器三轮夹具问题分别保留，没有把根Span业务输入优先误当产品缺陷。
- 旧迁移一次无诊断span行消失尚未唯一归因；同固定历史schema双诊断路线末次均绿。原失败不删除，不宣称已定位或改过共享库迁移。
- 首fresh1233的1E是新增测试收尾提前close缓存Context；已改listener关闭顺序。前端969PASS/1FAIL为旧AgentPerf异步等待，原样定向11绿；预算对齐同类5秒，不改产品窗口口径。
- R5同级数值问题使编译中的中间fresh主动取消；文件保留，不能计通过。最终验证只认未带固定输出目录的末轮命令、退出码和XML。

## 复跑入口与手工验收

本报告原生签收栈为 `manual-20261014-085751`。1014本轮只读状态检查发现另一操作已改为 `manual-20261014-114520`，READY且进程7/7存活；657后端源码/测试/POM输入SHA仍同，但新栈有效配置及原生页面未经本轮复验，不能将旧栈绿直接视为新栈验收。已询问启停归属，不擅自接管或停止进程。平台前端仍为 `http://127.0.0.1:8765/`，原Swarm前端 `http://127.0.0.1:18767/`，API统一9090。账号仅从本机共享密码库 `tmp/test/jiuwen-manual-durable/accounts.local.txt` 读取，不写进报告。原Swarm内输入普通无交易指令，可在统一平台按系统 `native-jiuwen`、producer `native-jiuwen-e2e` 找到回放/Trace/日志；指标按同系统同窗口聚合，不要求一张聚合卡显示单会话ID。签收使用本地确定性验收provider，不是商业模型或真实银行后端。

先核状态，不要直接重复启动或清库：

```powershell
pwsh -NoProfile -File scripts/observability/restart-jiuwen-manual-stack.ps1 -Action status
pwsh -NoProfile -File test/observability/run-jiuwen-local46-native.ps1
pwsh -NoProfile -File test/observability/run-jiuwen-local46-native.ps1 -MetricsOnly
pwsh -NoProfile -File scripts/observability/verify-jiuwen-java-demo.ps1 -CaptureLogs
```

Java验收脚本会自行启动并清退自有19304辅助Demo，不接管既有8090服务。若要持续手工启动Java辅助服务，按现有 [高码验收入口](Jiuwen高码当前验收入口-1013.md) 的共享密码库与启动章节操作；不要把一次验收脚本当常驻服务。

正式后端回归仍使用默认全新目录；不要给签收命令加固定build目录：

```powershell
.\mvnw.cmd -o -f observability/backend/pom.xml test
uv run pytest test/observability/test_openjiuwen_compatibility_bom.py -q
python test/observability/acceptance_ledger.py --check
python scripts/observability/table_pipe_audit.py
```

压缩用例需在隔离owned workspace通过 `configure_native_local46_compaction.py` 备份非秘密阈值，再用原配置API调整并重载自有Swarm，跑 `-CompactionOnly`；结束后 `--restore` 并重载。不得在用户真实业务workspace强制调低阈值。本次0.8/0.1已恢复，临时8192窗口键回到原缺省状态。

用户确认09:11～09:43有休眠/暂停或明显卡顿；这段浏览器耗时不签性能。trace-only首次0/96失败保留，暂停后原判据补跑通过，不声称已唯一解释该次失败。导航夹具先后误用了不存在的会话级按钮、已被规范化的临时restore键、实际为span的查看入口，均按实际页面/既有canonical合同纠正，不改产品；最终全部几何、筛选、X/ESC与三元组断言通过。
