# Jiuwen统一平台与页面缺陷补测（2026-10-10）

状态：前端/统一入口限定验证已完成；后端SQL修复与正式全案未签。设计72 §N.29；[计划](../../plans/jiuwen-resume-20261004/unified-platform-remediation-1010.md)。末次冻结整合结果见§5，覆盖正文中间轮“待复跑”状态。

用户再次恢复后的最新增量以[恢复库影响核验与保留期安全回归](恢复库影响核验与保留期安全回归-20261010.md)为准：只读603/1405身份问题仍在，但逐行可靠事实归属唯一；保正文修复方法待确认，不改共享库或启动应用。当前默认新目录后端1019/1019、189 XML、0F/0E/0skip、exit0，含原SQL/窗口与新增4条保留期特征测试；Studio冻结run18独立环境五文件17/17。首轮Python环境收集错误保留，源码绿不代共享库部署与正式55/150/24签收。当前初始化是ApplicationRunner，§6旧部署的ApplicationReadyEvent描述保留为历史。

## 判据与用例子检查

1. 统一9090/8765根路径、实际7/7；四角色浏览器登录/登出，口令不重置；共享库迁移COMPLETED，原生终态可查。
2. REL-001：稀疏一分钟源桶只生成存在观测的峰值；空桶NO_DATA而非0或NPE，明确0保留，系统不混算；有效RED后修复。
3. 总览：本页查询及所有卡片落定再截图；首次加载/失败/缺源/授权失效无永久加载；不借别页batch返回，不掩盖失败。
4. 诊断1280/900：无页面横向溢出、正文不被菜单遮挡；长snapshotId不撑宽卡片；七Tab同快照/窗口/系统。
5. 洞察冷/热请求及DOM落定独立计时；记录样本/配置/瓶颈，延长测试超时不是性能改善；未批准生产SLO只报告实测。
6. 默认目录后端全量、前端全量/build、原Swarm可靠事件源→库→API→平台页面；保留失败过程，不代签未验证。

加载依赖反例：真实Provider链重复同内容me后refreshScope引用稳定；hook在Context对象更新而范围不变时expectedSystems/isCurrent引用稳定；持有旧isCurrent的请求在snapshotRef同步撤权后立即失效。真实范围变化仍更新期望集合，不允许防抖延迟撤权。

正式OJ94/T0135/SP8不增号；本文件仅子检查，不用自动化条数增加正式PASS。55 PASS/150 NOT_RUN/24 BLOCKED是待重新核账基线。

## 执行记录

### 1. 新共享运行基线

旧pointer READY实际0/7，相关端口无监听；默认全量恢复manual-20261010-010021，实际7/7，9090/9092/8765、根路径UI、原Swarm18767。共享H2位于`observability/backend/data/observability`，身份迁移COMPLETED；没有重置旧密码、删除事实或给旧账号补权。运行后端编译于SQL修复前，必须区别于当前源码。日志`tmp/test/jiuwen-task6/resume-unified-start-1010.log`。

首次浏览器5例1PASS/4FAIL：三个非admin实际me范围为空，被旧“必须含native”断言误报；原生图无定义但新R-86已采集调用视图，被旧“必须空图”断言误报。修的是验收oracle，不扩权、不伪图。修后四角色/原Swarm5/5、基础页面1/1；增强全卡/几何后再次5/5（1.5m）、矩阵1/1（1.2m），exit0，run browser-20261010-012630。

原Swarm真实前端创建会话`web_1a121a6e527_0c92dd2f7118`，可靠源2=平台fact2，扣ACK重试后去重；trace7span、瀑布4、unknown3保留、日志2；无graph.definition按原父调用呈现，不签业务路径。模型为本机确定性依赖、Collector本机，bankReceipt=false；不是Finance、客户Collector或生产身份。

### 2. 本包整改及反例

REL-001初步怀疑不是最终根因。真实H2/SqlMetricQueryAdapter反例两条均NPE（2E、exit1），同栈`RollingAggregate.freeze:581`。长生命周期累计样本首点无baseline，空桶缺value，三元表达式与double分支组合将null拆箱；最小装箱修复保null过滤成NO_DATA，不注入0。两条测试分别RUN-011无baseline及REL-001缺首桶但次源桶差值30/60=0.5。修后GREEN首轮失败在并行新增`IngestSystemGuard.allowedSystems()`签名处，尚未进入测试；不签修复通过。用户确认另一会话负责图摄入收尾，本会话不覆盖其文件，也未重启部署SQL修复。

加载依赖：me同内容刷新虽generation不变，Context对象重建会使expectedSystems/isCurrent/refreshScope引用变动，消费者取消重发。反例初轮3F含未消费mock队列污染，已隔离mock；有效第二轮2F/25PASS。最小拆分集合memo/快照ref依赖、稳定refreshScope读取当前auth/user；真实同步撤权保留。定向41/41，前端全量100文件852/852、build exit0（仅既有chunk体积告警）。日志分别scope-dependency-red2/green、frontend-full/build-1010。

### 3. 页面/性能证据边界

矩阵等待本页骨架和“加载中”结束；独立审核指出空配置也可满足负向断言，末次已补读取实际display-config、非空配置及每张卡对应状态徽章数量，等待整合复跑结果。诊断侧栏与正文均等待动画结束；1280主区left200、正文245～1235，900主区left72、正文117～855，无横向溢出。普通长截图曾左裁剪，稳定视口与禁动画长截图可读，因此没有凭截图裁剪盲改生产CSS；几何/截图只覆盖这两种宽度及当前配置。

概览UI响应5710ms、点击至DOM落定6659ms。独立单进程诊断3次失效重建4286/2824/1787ms（含CSRF，指标缓存不受控），缓存6次39～47ms，96覆盖、scanCount每重建加1/命中不加。不是数据库/JVM冷启动，旧14秒原因未完整分层归因，不签生产P95/SLO或性能问题全面关闭。缓存诊断计数为进程级，需无其他快照构建的条件；并发污染必须另判，不误称目标范围重复扫描。

六页原生参考撤权初版6/6（2.0m）：新建专用VIEWER授native+mbank，在原系统200后撤native，集合显式403、精确session404、旧洞察拒读；必须人工选mbank才恢复且回显该范围。原用户不改权。审核指出session/trace字符串缺失不足以证明指标旧值清空，末次补正文范围失效、非FRESH/STALE/无数值/无旧snapshot及实际负例请求期间无UI业务查询；等待该冻结版本末次结果。此为Demo主体，不签生产身份。

### 4. 正式账本与开放门

`acceptance_remaining.py`只读核实OJ26/53/15、T029/97/9，合55 PASS/150 NOT_RUN/24 BLOCKED。JSON展开174个未签ID并携原判据源行/证据/解除条件，没有把局部新增测试增加正式PASS；四账本`--check`及表格体检（真缺陷0）通过。24外门为Finance3、客户Collector10、三方sink5、Studio生产6，解除输入见计划；SP8仅后端、不并入229。

后续必须：负责人冻结图/安全代码后，SQL定向及后端默认新目录全量、统一新制品真实API回归；冷端分层诊断；原生并行/生命周期与其他150逐案；24外门；最终整包独立review/重构。本包不提交推送、不签生产Ready。运行栈保留供用户使用，实际状态取status不凭pointer。

### 5. 审核补强后的末次整合结果（权威）

`unified-final-integrated-1010.log`与browser-20261010-014201：原Swarm/四角色5/5（1.4m）→页面1/1（40.7s）→快照诊断1/1（31.2s）→原生六页撤权6/6（2.0m），完整wrapper exit0。同一新原生参考会话`web_1a121b4dd4f_495db99dee26`，源/事实2、幂等、7span/4瀑布/3未知/logs2；12张实际配置卡片全状态落定且无骨架/加载文字。两宽几何不变，viewport与full禁动画截图已人工检视无遮挡。

末次概览响应3600ms、DOM4355ms；失效重建3896/2527/1805ms、缓存37～77ms，96覆盖、扫描3次/热读不加。早期4286/2824/1787与39～47样本保历史，不选最快一轮签SLO。实际撤权观察窗口296～1360ms，在真实负例API与截图期间UI业务查询均0，六页面正文旧范围提示、旧指标/旧快照已清；显式4种集合403、batch403、精确详情404，人工改选另一域200且scope回显正确。不是永远停查/长时压力/生产主体证明。

精选[15件证据目录](evidence/jiuwen-unified-20261010/)：页面摘要只留范围/时长/几何，不复制整份业务响应；5张截图、原生参考、限定计时、六页撤权记录、[174个未签ID清单](evidence/jiuwen-unified-20261010/acceptance-remaining.json)。不含账号文件、cookie/CSRF或JUnit环境属性。新导出工具保完整源判据而非扫描器160字符摘录，3/3、原账本文件hash守恒；四账本自洽和表格真缺陷0。

限定[独立审核](../../reviews/observability/jiuwen-unified-patch-review-20261010.md)没有新增重大代码缺陷，测试Minor均已整改。未签：SQL修复后端GREEN/运行API、新后端整合、全部150/24、完整冷端性能与最终整包审核。当前旧SQL运行进程实际7/7，未为验证夺取另一会话图/安全文件；等待对方交付冻结版本。

截图复核另记跨页呈现差异：总览诊断摘要将STALE RUN-004窗口值标“预警”，洞察把同指标最新点超SLA列“仅历史参考”。加载/几何PASS不等于两种摘要判定口径已统一；后续需沿既有治理时效规则核查`diagnosisInsight.js`，保原数/缺源，不凭本包改阈值或把旧值造新。此项未整改，不掩盖进已签内容加载证据。

### 6. 编译修复后接续与部署反例（进行中）

**部署最新阻断（N29-BLOCK-RECOVERY-1010）**：manual-20261010-033719默认全量启动后，四角色登录4/4；原生界面实际完成NATIVE_UI_OK，但首次事件出现两次backend500，再202/丢ACK503/200，严格对账判FAIL。backend日志真实SYS锁超时；03:43:50 ApplicationReadyEvent完整性probe发现603未裁决会话和1405未裁决/孤立轮次，主动退出。恢复件把历史投影重新写入共享库，旧COMPLETED迁移检查点不能证明新增投影合法。部署/原生对账未签PASS，原始指标/SQL部署反例/页面/撤权未执行；不是把剩余用例当失败或跳过。

本轮已按记录身份停止剩余6进程，pointer退休；共享库、恢复历史、原生outbox、失败截图及原始捕获全部保留，未删未知行、未猜producer、未禁完整性门禁、未回滚换库。只读需要源归属裁决后才能继续。启动入口另查实curl无fail且仅看/health连接成功，会在ApplicationReadyEvent的schema/migration完成前报READY；补正判据为显式开启Actuator probes并等readiness HTTP200/body UP，只有端口活或旧COMPLETED不通过。独立HTTP夹具测试要涵盖503、404假UP、200非UP、200UP；夹具不替代实际Spring/共享库再启动。

上述readiness已落代码：HTTP反例先4F，修后连status8/8、17.08s、exit0；并没有再次启动非法共享库签正例。恢复门禁下一阶段方案见[恢复身份计划](../../plans/jiuwen-resume-20261004/recovery-identity-gate-1010.md)，需确认归属/保留隔离路径。原生截图已实际复核：原始Swarm收到NATIVE_UI_OK；平台整链仍失败。另有非本轮两事件409待分组取证，不假定原因。精选4件在[evidence目录](evidence/jiuwen-sql-recovery-block-20261010/)，完整失败记录留tmp，未公开密码/JUnit环境/对话。当前平台本轮栈已停止，不能给用户“可交付试用”结论。

阶段最新：默认新目录target-20261009-192826后端1015/1015、188 XML、0F/0E/0skip、BUILD SUCCESS、exit0、07:19；报告摘要仅提取JUnit计数与用例名，剔除环境属性，不发布完整XML。只读真实status fixture4/4、16.63s；旧实际栈6/7亦非零拒绝。前端861/861/build已绿。新统一栈默认全量重建进行中，部署整合仍待；以下“full进行中”均历史阶段记录，不能反向覆盖本段。

全量接续首轮1010例：1009通过、1失败、0错误、0跳过；`SystemScopeHttpContractTest`的首次性能查询实际返回业务code500（范围无效），并非授权token变0。根因是AgentPerformance三视图分别调用两次Instant.now构造默认24h，可能超过目录上限；本批补5条窗口用例，先RED，再将默认from锚定同一to，历史to同样适用，显式超窗仍拒绝。不得调大目录上限掩盖问题。

窗口RED5例3E，默认新目录GREEN连SQL及实际HTTP范围合同38/38、0F/0E/0skip、BUILD SUCCESS、exit0、02:36（target-20261009-192522）；新无排除full仍进行中，未部署。前端完整二跑100文件861/861、exit0、979.14s，参数仅maxWorkers2/minWorkers1、没有过滤或改超时；首full856/857与单文件14/14保留，代码集实际增加4例不再沿用857预期数。build exit0、44.46s，保留chunk大小告警。判据/BOM独立14/14、机器传输3/3；表格体检真缺陷0。

专项审核补正：机器摄入异常不得进入Playwright含Authorization调用日志；新增安全传输及假token不可达/403/200三检查（3/3）。拒收判据改为摄入前后计数增量并保存before/after，不以历史同名行存在作通过；该ledger按system/name/reason聚合，仍不证明每个model归属。部署累计反例另验观察到的0增量仍FRESH。验收入口要求状态READY且全部记录进程身份实际存活，指标验收还要求本次CaptureMetrics；令牌仅取本地说明文件最后一行，不打印。

用户通知修复后重跑GREEN2，385主源/186测试源全部编译；30例1F/0E，失败为新反例读到既有并发测试线程提交的另一epoch累计值，不是NPE复发。反例改用专用系统身份；GREEN3默认新目录target-20261009-185756为30/30、exit0。首失败日志保历史。无排除后端full及前端新图代码整合尚在验证；前端第一轮857例中856PASS/1FAIL，AuthShell强制改密单跑14/14不能替代全量。

新增可复跑`e2e-jiuwen-metric-runtime.spec.mjs`（本批测试设计/用例）：R11-SQL-1在已登记原生系统用唯一model合成累计100、起始在窗口前1小时，实际机器摄入/查询必须NO_DATA空points；随后同epoch130只得增量30，同model他系统NO_DATA。R11-SQL-2发送1.2s模型histogram加未映射Jiuwenclaw时长及JVM sibling，实际SQL与受治理API必须仅RUN-005/count1/sum1200/value1200、拒收未映射两项，不生成AI假值。均明确synthetic，只测部署平台边界；真实原生第一5分钟source/fact/query双跑仍单独执行。

`VerifyMetrics`只允许正常原业务整链，运行前加载自有机器口令与raw路径且不打印，运行后清机器口令；三指标测试串行，生成独立metrics产物。旧13例整合不能代签这次新后端。运行完成后补实测结果、日志NPE检查及正式逐ID差距；不自动改229案。

## 复跑方法

本机PowerShell从仓库根执行；账号由现有忽略文件加载，不显示口令。状态命令只读；两个栈同端口互斥，不同时启动。

```powershell
pwsh -NoProfile -File scripts/observability/restart-jiuwen-manual-stack.ps1 -Action status
# 栈确实退出且另一会话不占用时才恢复；默认全量，不传 IncrementalBuild
pwsh -NoProfile -File scripts/observability/restart-jiuwen-manual-stack.ps1 -Action restart -Scenario normal -CaptureMetrics
# 原生正常对账→页面→快照诊断→原生参考六页面撤权；只对专用测试账号授撤
pwsh -NoProfile -File scripts/observability/verify-jiuwen-manual-stack.ps1 -VerifyMetrics -MeasureInsightLatency -VerifyNativeRevocation
# 只登录和限定快照诊断；不是原业务对账
pwsh -NoProfile -File scripts/observability/verify-jiuwen-manual-stack.ps1 -LoginOnly -MeasureInsightLatency
D:/GitHub/jiuwenswarm/.venv/Scripts/python.exe test/observability/acceptance_remaining.py --output tmp/test/jiuwen-task6/acceptance-remaining-1010.json
D:/GitHub/jiuwenswarm/.venv/Scripts/python.exe test/observability/acceptance_ledger.py --check
```

生产代码入口为`useScopedQuery.js`、`SystemScopeContext.jsx`与`SqlMetricQueryAdapter.java`空值分支；新测试及verify脚本均入test/scripts约定目录。前端测试/build从`observability/frontend`执行`npm test`、`npm run build`。后端须输入冻结后在`observability/backend`执行默认`./mvnw.cmd -o test`，不以固定目录或旧制品代签。
