# 外包半量包审查、接收及重新分工（1103）

> 工作区安排后续更新：用户已要求能复用则不新建；现行复用旧外包W/S/U目录、R不预建，详《外包70旧工作区复用核对-1103》及最新70/30计划。本报告原“四新树”建议保留为历史；源码接收和测试结论不变。

状态：限定源码/组件接收完成；外包整包与正式案仍未闭。用户已授权按实际质量接收、更新余项并按完整模块重分约70%外包；README明确纳入。主线起点W6e08332/R63be299/Sdb428f31，外部固定Wf393fc4/Sb48a90a/Ue1b446f；原U0d1cff5及README dirty保护，外部两份dirty文档不改。

## 审查发现和本次最小处置设计

1. BUS-017精确关联键缺searchId：改用session/search/exposure/card结构化身份，跨search或分隔符歧义不能互相命中；目录50%可见字段仍缺，不签完整BUS-017，不把账户绑定卡塞入搜索比率。
2. P06预期会话集合只补缺不拒额外：显式声明必须非重复，实际集合多出或少任何会话都阻断。各层缺spanId一律RED；同ID逐层显式run不得漂移，trace字段有源时必须与导出同一身份。持久层无run不补造。
3. P10双方缺业务数据同样通过：先按只读fixture验必需区块/字段/产品完整集合及唯一ID，再比较语义；双方同错也须按fixture判红，不用声明SHA代实际值。
4. BoundInteraction任意key能签另一合法system/producer：沿79§6.2补可信key到授权身份映射，保wire不变；启用却缺映射/空key/弱key拒绝启动。验MAC后再同时核授权域与登记状态，不凭payload自己声明权限。既有默认关闭和token不外泄不变。
5. S卡边界配置仅看子开关：补父session-events总开关，测试父关子开不强制注入不存在的Outbox。
6. 两原生启动脚本先删输出、按端口kill未绑定所有者：本次不接收不运行，列外包第一整改门。输出create-only、只停本轮Popen/PID+birth；旧原件保留。
7. 长流卡token可能首展过期：当前只源码风险，列P09固定队列，不把未复现当已修。

## 接收方式

不整分支merge。外部49个W提交包含全局规则、旧移交、历史窗口和部分假绿；按明确文件导出base162cc45到固定HEAD差分，三方应用保留主线P02/P03改动；审查修复与外部原blob分别记录。S和U按固定差分接收，用户README单独保全/提交。不推远端，不启原生、不执行资金确认、不改目录状态。

最终报告须列实际文件/源映射、直接负控RED/修复后GREEN、最终相关同源fresh、历史五轮重算及其限制、保留FAIL/BLOCKED/NOT_RUN/SKIP、三栏及70/30双方提示词。正式94账本不自动改变。

## 十一轮实施情况与审查结论

| 批次 | 可保留成果 | 遗留/纠偏 |
| --- | --- | --- |
| 1 | H-M9非累积桶和=count正确；5xx释放去重补丁及定向原件保留 | 装配器和漏斗返工仍漏边界，本次新增负控确认不能原样签“假绿全消除” |
| 2 | 独立工作可继续、目录不发布、GenAI不另造观察源的方向正确 | “已有回执可整理”不能代缺失的构建前/启动前冻结证据；要先定义同源窗口 |
| 3 | 余额只读action合同/UI透传测试保留 | 当时未提交；最终883154f/e1b446f已落提交；浏览器行为不等于可信漏斗 |
| 4 | BUS-017排除账户卡、要求预期session的方向正确 | searchId只验存在未入关联键；额外完整session仍PASS，本次已修；50%可见字段仍缺 |
| 5 | 自有端口/Redis及就绪记录可作当时环境定位 | HTTP200/UP只为就绪，不签业务/原生。未发现确证停了他人进程；但脚本具有按端口kill和删旧输出风险，未接收 |
| 6 | 入口/余额应答及具体jar SHA可定位 | 只余额、未确认；单jar SHA不是完整source/dependency/process闭包 |
| 7 | 查询action已提交，第一句转账进入确认提示 | 三runtime+ext事后复制库存不是从冻结目录启动证明；不含完整平台/UI集合，不能签整包 |
| 8 | 识别同fixture要求、现有Keep和启动入口、目录延期合理 | P10真实消费仍缺；不需改agent/网关来解决脚本主动退出，但必须先修资源所有权 |
| 9 | 后来raw五轮18行四层原件，本次修后工具只读复算PASS | 与已提交每轮5条的25行是不同快照，17件同名输入SHA不同；不拼为同一原生候选 |
| 10 | 列出P10、完整转账、浏览器绑定、整包冻结、原owner未闭正确 | 原五轮采集子证据可以保留，不能据此自动转签EVT-10或宣称全部P06原生合同完成 |
| 11 | 浏览器只读发送行为可保留；同会话两次HTTP回执可定位 | token缺失、shown/clicked=0，可信漏斗未证；确认后仍确认，资金完成FAIL-OPEN/待归因，禁止把工具名/包装器入口当body成功 |

转账旧run-summary的launchMode为exploded-classpath+ext-jars，不能当当前受限冻结候选；上游确定性transfer body本身返回COMPLETED，但日志出现execute_transfer不证明实际进入该body。当前只能证明这次交互没完成，尚不能把原因归于当前R/Core。后续主线先核版本/profile/真实pending/operation/attempt/钱/Core/Task/outbox，再用新自有批准输入定位，不能向旧会话盲发确认。

## 为什么反复未闭环，以及计划如何调整

1. 失败判据缺口导致绿不可信：缺ID可彼此抵消、下游身份漂移、双方缺全部数据仍通过；点位测试未覆盖合同边界。本次先保真实RED，再修最小比较/授权逻辑。
2. 把不同层的成果混用：比较器、HTTP200、页面按钮、观察meter被拒、事后文件库存，各自不能证明原SDK源、可信绑定、钱/Core、原生候选或正式案。后续按一个完整模块的准出清单收官，保留未闭项。
3. 配置与运行版本归因反复：父子开关、第三个观察开关、实际producer登记和原GenAI owner混淆；必须先拿同运行原件再判断框架/治理。计数已批不代表目录已可发布。
4. 稳定源和资源合同不足：同名输出被重复使用、源码/制品/进程绑定不足、启动器按端口回收。先固定create-only run和PID+birth所有权，再受权新窗口；不把“端口为空”当阻塞，也不据旧空闲快照操作。
5. 没有按完整模块和依赖顺序停点：每轮补一个按钮或跑一句话，始终没有同候选的完整输入与持久证据。改为外包完整拥有观测/卡片/双栈/响应全链，主线完整拥有执行/BODY/资金/最终签收，各自一个稳定施工单元。

无需推翻已批Runtime Redis与受限执行方案；需要变更的是失败判据、可信key授权配置、S父子开关、原生driver资源合同和任务分配。AGT-020延期；原GenAI源、P10两栈同fixture、P09绑定及办理链、完整候选/native仍必须补，不能因为延期目录而全部延期。

## 实际接收范围与提交

- W27个源码/测试/README文件，以外部162cc45至f393fc4的受控路径净差分三方接收；未覆盖主线P02/P03。整分支49提交未机械merge。原a41fdd7/a6ad88a既有成果连同补充负控和修复按文件接收，原blob→当前blob见source-mapping.json。源码提交0d3b5f9b1794386fe7473334a070e62187bd7d41。
- S原2c1aced1a/3a113ee2a/b48a90a3d两文件加主审父子开关修复及真实auto-config覆盖，汇总提交0ce0e55ede8a63d61cc81be29a22b00f2145f107。
- UI四原提交06d85be/19f4ed1/988ec81/e1b446f按序cherry-pick，前置单独提交用户README，最终a62187c61de41743b73fe9dd460559f0af61ddb9。各新提交及原提交顺序见source-mapping.json。没有push任何远端。
- 外部全局AGENTS/.cursor、旧移交/汇总、未提交两文档、旧运行日志与原生launcher未机械导入；旧现场保留。W外部README及UI用户README已按用户明确授权纳入。
- 未创建新70包工作树、未复制新包cache，见preparation-receipt.json。主线换新聊天继续原树；外包建议从本次集成源新建W/S/U/R测试树，路径/分支/权限和创建步骤见70/30计划与双方提示词。

## 最终验证、失败与证据限制

| 门 | 实测结果 | 范围/限制 |
| --- | --- | --- |
| 后台真实负控 | 38项2FAIL，exit1；261.125秒 | 跨search与密钥跨域均真实判红；710输入稳定 |
| 后台首次修后 | 64项1FAIL，exit1；201.328秒 | 新启动夹具未装ConfigurationProperties绑定器；历史结果保留，补真实auto-config后完整重跑 |
| 后台最终六类 | 64项，0F/E/SKIP；exit0，250.141秒 | 711源首尾SHA一致，默认target-20261103-121511；只签相关组件 |
| A1首次Full | 382项3FAIL/1SKIP，exit1；1633.454秒 | 独立快照漏根隐式测试载体，三场均入口前失败；原件不抹除 |
| A1最终Full | 46类382项=381 PASS/1 SKIP，0F/E；exit0，274.469秒 | 93源码/载体输入首尾稳定；补同SHA真实fixture后完整fresh；不拼旧Full |
| S负控/首次修后 | 6项1FAIL、7项1FAIL，均exit1 | 前者父关子开缺Bean；后者新真实auto-config正控夹具缺合法endpoint/token，补测试配置，不松生产validate |
| S最终 | 7项0F/E/SKIP，exit0；28.531秒 | 真实父关与父子开单factory覆盖；92个源码/构建输入首尾SHA稳定，实际intent模块POM/new snapshot |
| Python | 原Span16、装配12、双栈14均exit0；新增五CLI负控均要求exit1+RED而通过 | 初始反例5个CLI均错误exit0/PASS，主审保存RED原件；异常崩溃不算通过 |
| gateway / UI | 网关18组；UI19文件142项及类型检查exit0 | UI输入67首尾稳定；5xx仅释放去重，未增加自动重试或保证送达 |
| 历史五轮重算 | 已提交25行、后来raw18行各自PASS，输入SHA前后相同 | 这是旧原件的新工具复算，不是新候选原生；二者分账 |
| 原生/资金/双栈/正式案 | NOT_RUN / FAIL-OPEN与缺源分别保留 | 本轮没有新原生窗口、再确认、目录发布、现役Redis迁移或激活 |

A1 SKIP明确为BankBusinessResultHttpVerticalTest.actualToolSignedA2aAndRootEventsReconcile缺bank.business-result.vertical.enabled，此独立原生门不在本轮开启。不得把382执行次数写382个缺陷或全部382 PASS。Root test快照隐式依赖问题已在本轮runner解决，不为测试改生产接口。

完整命令/真实exit/起止/墙钟见精选证据各command.json/result.json；完整XML绝对路径见xml-summary.json、s-final-xml.json。原日志与构建原件保留D:/GitHub/closures/r37-halfpack-integration-1103；后台XML在W的tmp/test/maven-targets相应时间戳目录。源前后SHA已入库，依赖5202条原件首尾/delta保留；仅在新自有私仓安装同源A1，Jar全部编译class字节对应见a1-package-proof.json，不冒充每类都执行/加载。

部分Maven原日志混有本地编码字节，原件保持原字节；XML/JSON和源码清单按UTF-8读取。未用转换后的日志冒充原件。定位/文档阶段没有全程连续计时，墙钟总计、CPU与计费未知；逐运行实测秒数不相加冒充CPU。

证据入口：[INDEX](../tests/observability/evidence/jiuwen-halfpack-integration-1103/INDEX.json)、[源锁](../tests/observability/evidence/jiuwen-halfpack-integration-1103/integration-source-lock.json)、[文件/提交映射](../tests/observability/evidence/jiuwen-halfpack-integration-1103/source-mapping.json)。本轮没有把历史源码SHA缺口、事后库存或旧日志改成合格冻结证据。

## 合并后剩余与唯一下一步

生产修复：本次接收卡边界/registry及原meter诊断、网关/UI，并补跨search身份、trusted key域、S父子开关。测试与证据补强：H-M9、三工具假绿、真实装配及历史原件复算/新源锁。正式案净变化：0，仍94=85 PASS/2 FAIL/6 NOT_RUN/1 SKIP，AGT020 WAITING_SOURCE。

P02完整T6/当前依赖银行六矩阵/受限转账native，P03、P04、P05/P05a、P06/P07原owner/剩余原生、P09绑定全链/长流生命周期/办理门、P10真实双栈、P11/P12和逐ID Minor仍按重分工计划执行。P08/P13缺源保持BLOCKED；BUS-017可见比例、拒收台账kind/词表留既定口径队列，不擅加目录ID、调用标签或openjiuwen属性放行。

当前停止新增开发，只交付本报告、70/30方案/计划/测试与双方提示词。唯一下一主线施工是135；外包下一新单元是原生driver资源合同，待主人开启新任务后按提示词建新树。两者不要求同一时刻启栈。

启用接收端的新必需配置：`observability.bound-interaction.issuers.<keyId>.system-key`和`.producer`，与`keys.<keyId>`完全一一对应；秘密只用既有受控引用，不写本文或提示词。旧key-only profile不适用于本次启用态；默认关闭不要求这些配置。
