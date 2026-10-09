# Java执行边界日志包独立审核（1009）

最新新制品独立限定准出：Demo文案实际HTTP RED1F后14/14重包，脚本/输入/余额/跳转逻辑逐字未变；最新111652六例、111937一例（44.5s）及Demo fd12e5c441ef1efaf65804743b9b3f4d0e907bbcb6313ba409e42feb197b40bc已另行审核，不由旧7c740942/110155/110356自动覆盖。下方旧轮次证据保历史，新证据和复审以本段/新制品节为准。

范围：72 N.28/R-85及java-native-logs-next，dev-jiuwen当前dirty增量；不是整个Jiuwen交付批准。reviewer为独立子代理jiuwen_independent_review_1009；主作者整理其只读取证结论，非作者自审替代独立审核。未让reviewer编辑代码、编译或启停服务/写DB。

## 发现与返修

1. P1请求错归属：共享session bridge覆盖/清理不等于精确请求。真实handler SDK反例1F后改服务端内部非JSON carrier，MVC/A2A传引用；缺carrier不借共享槽/外来Scope。独立编译类内存复验通过。
2. P1构造依赖丢失：logs-only BPP重建原handler时从容器取registrar，丢构造自有引用。真实context反例1F，base只读hook保原agent/registrar/null，容器有其他bean也不替换；独立实物复验通过。
3. P1生命周期重置：已start/hosted对象重建会丢hasStarted/Runner ownership。真实start（Runner static mock）与真实coordinator.prepare两个反例2F，装饰前同步pristine检查fail-fast；不复制flag伪委托。最新编译两反例/正例独立执行通过。
4. signal timeout诊断输入泄漏/源时间缺失：改安全String解析及显式event timestamp；不承诺旧common binder已脱敏。独立真实Spring context与SDK时间合同通过。
5. 证据漏判：取消仅总数不足，现按turn各2及原trace/系统/producer/outcome核；同页撤权实际观察清旧，不靠关浏览器。源时间正值及API落库同毫秒为硬断言。
6. 夹具错误：spec-ext被算作base spec、非event日志被默认event_id读器过滤、日志API误套指标meta。分别补共存/纯解析反例，明确data.applied_systems，保正式硬断言；不为脚本假0改生产或解释成真实投递丢失。

## 文案补正前独立证据（历史）

- XML独算：spec58/11文件/0skip，app699/118/7skip，base197/30/11skip，extension519/79/5skip，Demo14/9/0skip；全部0失败/错误，skip不计PASS。日志contract18/transport14全实际执行。
- 独立用ZIP/hashlib而非被审脚本重算：四模块target=.m2=Demo nested=110155/110356 provenance；Demo SHA7c740942开头，未删spec-ext绕过检查。
- 原入口110155为6/6；normal源2=DB2=API2、逐turn/trace一致、源time正、两条源/API时间差均0ms；ACL403/过滤0/授予2/撤权403，同页清除true且无pageerror。
- 活动取消raw4=DB4，两turn各started+terminated，原trace/可靠事件相符，outcome为CANCELLED/COMPLETED；不是同时原生两任务。
- sample0 110356为1/1/22.6s：源2=DB2=API2，flags unsampled、可靠上下文/turn同值、时间差0ms、Trace404，ACL同页清理通过；不证明sampled Trace存在。
- guard/identity16及纯解析4均exit0。首轮5/1、retry1 4/2、retry2 5/1作为历史失败保留，不签此前511/515构建或旧Demo。

## 裁决

新制品最终复审：独立读取最新normal111652/sample0 111937两轮console和原件，Demo SHA一致，四模块target/安装/nested相同；两轮源2=库2=API2、时间差均0ms、可靠turn/trace守恒、同页403/0/2/撤权403及清旧true/pageErrors=[]，sample0 flags unsampled/Trace404。活动取消raw4=DB4且两turn各started/terminated、对应可靠trace/outcome为CANCELLED/COMPLETED。原生仍是先后两个Task，不签同时活动。

另存证据独立逐字节核验：排除final的旧目录仍61文件，final60；其中55件browser/provenance与111652/111937原件SHA相同，缺失0/差异0；5件精简testcases套件计数及所有方法名/状态/time等于最新XML，mismatch0。独立查看新Demo截图，提示正确可见；未发现新增未关闭缺陷。最新报告明确未重跑平台backend，不冒领旧999；正式55/150/24、SP8后端及限域保持。

最后文档复审：00四处权威同步、72 N.28、71执行注、两测试件v1.25及计划/进度/发现数字、SHA与范围一致。发现的旧READY当前歧义已从报告§4移除，§7区分运行恢复与验收；该文档小问题关闭。又独立核旧55件browser/provenance与110155/110356原件，差异0，确认未被新轮覆盖。卫生数值仅核作者已记录结果，未冒称独立重跑；恢复交接的手工登录/业务/矩阵不代Java日志原轮次或整案。

交接附测末次独立核验：冻结E2E源SHA3c5e8e8ddb0f5706e4660786346a1fbfd351a7d3228770c00ecf7a349a86ac8e、mtime早于输出；matrix-final2日志1/1/25.3s、.last-run passed/failedTests空。12 surfaces/19个scoped UI观测全部200/native，96覆盖、pageErrors0、七Tab同snapshot/window；DOM可见/加载归0及同snapshot断言已补。7件精选的5件拷贝与原件字节一致，首计时JSON与首probe语义一致，README限定符合范围。retry2原四角色/Swarm5/5日志另核，但不由旧成功代新增oracle。

独立截图发现并收窄判定：总览仍有“加载中”卡片，不能称五页全内容落定；诊断左侧文字遮挡，不用toBeVisible签几何/全可读。两项纳R13后续门，未定性根因，不是N.28新日志源码P1。当前并发共享库/启停变化属于交接阻断：7/7只历史验收时，当前5/7及库归属待用户裁决，不重启/DB/probe，不审签他方新脚本；原日志与限定矩阵历史证据保持有效。

无本包新增未关闭Critical/Important。Ready-to-merge=Yes，仅限N.28执行边界日志及必要carrier/装饰兼容性返修；用户未要求本轮提交/合并，保dirty，不进行merge/push。

不裁决：全量Logback/stderr或common binder脱敏；旧trajectory rails原生并行；客户Collector/TLS或崩溃可靠日志；银行receipt、229完整逐案和生产；官方Java前端（当前本地新增Demo页）。既有Windows跨盘Manifest提示不作为全部warning清零。

精选证据/运行方法和最终卫生终检见[验证报告](../../tests/observability/jiuwen-java-native-logs-20261009.md)。正式55/150/24及SP8后端界限未改变。
