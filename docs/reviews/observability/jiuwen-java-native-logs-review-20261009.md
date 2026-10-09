# Java执行边界日志包独立审核（1009）

截图后文案补正追踪：主作者发现Java Demo旧8090/固定模型说明，独立逐字diff确认仅改一个p段落、script及输入/余额/跳转逻辑未变。实际页面HTTP断言RED1F后Demo14重新package；此件下述7c740942与110155/110356准出仅历史旧Demo，最终新Demo六例/sample0与SHA待末次补记，不由旧成功自动覆盖新制品。

范围：72 N.28/R-85及java-native-logs-next，dev-jiuwen当前dirty增量；不是整个Jiuwen交付批准。reviewer为独立子代理jiuwen_independent_review_1009；主作者整理其只读取证结论，非作者自审替代独立审核。未让reviewer编辑代码、编译或启停服务/写DB。

## 发现与返修

1. P1请求错归属：共享session bridge覆盖/清理不等于精确请求。真实handler SDK反例1F后改服务端内部非JSON carrier，MVC/A2A传引用；缺carrier不借共享槽/外来Scope。独立编译类内存复验通过。
2. P1构造依赖丢失：logs-only BPP重建原handler时从容器取registrar，丢构造自有引用。真实context反例1F，base只读hook保原agent/registrar/null，容器有其他bean也不替换；独立实物复验通过。
3. P1生命周期重置：已start/hosted对象重建会丢hasStarted/Runner ownership。真实start（Runner static mock）与真实coordinator.prepare两个反例2F，装饰前同步pristine检查fail-fast；不复制flag伪委托。最新编译两反例/正例独立执行通过。
4. signal timeout诊断输入泄漏/源时间缺失：改安全String解析及显式event timestamp；不承诺旧common binder已脱敏。独立真实Spring context与SDK时间合同通过。
5. 证据漏判：取消仅总数不足，现按turn各2及原trace/系统/producer/outcome核；同页撤权实际观察清旧，不靠关浏览器。源时间正值及API落库同毫秒为硬断言。
6. 夹具错误：spec-ext被算作base spec、非event日志被默认event_id读器过滤、日志API误套指标meta。分别补共存/纯解析反例，明确data.applied_systems，保正式硬断言；不为脚本假0改生产或解释成真实投递丢失。

## 最终独立证据

- XML独算：spec58/11文件/0skip，app699/118/7skip，base197/30/11skip，extension519/79/5skip，Demo14/9/0skip；全部0失败/错误，skip不计PASS。日志contract18/transport14全实际执行。
- 独立用ZIP/hashlib而非被审脚本重算：四模块target=.m2=Demo nested=110155/110356 provenance；Demo SHA7c740942开头，未删spec-ext绕过检查。
- 原入口110155为6/6；normal源2=DB2=API2、逐turn/trace一致、源time正、两条源/API时间差均0ms；ACL403/过滤0/授予2/撤权403，同页清除true且无pageerror。
- 活动取消raw4=DB4，两turn各started+terminated，原trace/可靠事件相符，outcome为CANCELLED/COMPLETED；不是同时原生两任务。
- sample0 110356为1/1/22.6s：源2=DB2=API2，flags unsampled、可靠上下文/turn同值、时间差0ms、Trace404，ACL同页清理通过；不证明sampled Trace存在。
- guard/identity16及纯解析4均exit0。首轮5/1、retry1 4/2、retry2 5/1作为历史失败保留，不签此前511/515构建或旧Demo。

## 裁决

无本包新增未关闭Critical/Important。Ready-to-merge=Yes，仅限N.28执行边界日志及必要carrier/装饰兼容性返修；用户未要求本轮提交/合并，保dirty，不进行merge/push。

不裁决：全量Logback/stderr或common binder脱敏；旧trajectory rails原生并行；客户Collector/TLS或崩溃可靠日志；银行receipt、229完整逐案和生产；官方Java前端（当前本地新增Demo页）。既有Windows跨盘Manifest提示不作为全部warning清零。

精选证据/运行方法和最终卫生终检见[验证报告](../../tests/observability/jiuwen-java-native-logs-20261009.md)。正式55/150/24及SP8后端界限未改变。
