# Jiuwen整包独立审核（20261009）

独立只读审查：`/root/jiuwen_independent_review_1009`，基线dev-jiuwen HEAD9349d43及当前dirty。评审不修改文件、不启停服务、不写DB，使用真实已编译类配内存捕获端复现；不是作者自审或生产批准。父任务随后施工的N.26修复不包含在首次签字内，需专项复审。

## 结论与问题

With fixes；未发现已证实P0。正式229条逐行重计：OJ94=26 PASS/53 NOT_RUN/15 BLOCKED，T0135=29 PASS/97 NOT_RUN/9 BLOCKED；55/150/24与JSON一致。174未签案不是174代码缺陷。

1. P1，共享T0既有合法raw RAG归属漏洞：OtlpParserService的`deepflux.rag.retrieval.hit_rate`直方图分支没有向ingestRawRagHitRate传resolved systemKey/sourceSeriesKey。真实解析器＋内存MetricIngestPort，resolver返回other-system，实际observation为mbank-demo、sourceSeries=null。会污染Demo QLT-011、独立系列累计基线。需单独RED→贯通归属与raw digest→跨系统/resource/reset/H2查询；queryRagHitRate的NULL→digest混代保护同时评估。不是本次守卫新增回归，也不能因既有代码不在diff而忽略。状态OPEN。
2. P2，取消投影覆盖：SessionMaterializer先把SESSION_COMPLETED写sessionStatus，随后取消turn保护未覆盖该事件。真实materializer＋内存repository重现start t1→cancel t1→session complete t1，session completed但turn cancelled。建议同turn迟到完成保护且新turn仍独立；父任务H2已补20例中2F反例、生产补正与28例定向GREEN，尚待本次全量/专项独立复审。状态FIXED_PENDING_REVIEW。

## 覆盖

后端SessionService/Materializer/Controller/Repository、TraceQueryService/DTO、TokenCostService、OTLP payload/parser、metric observation/fact/schema/query、Jiuwen mapping/disposition及关联测试；前端normalizers、SessionViewer/Table/DetailModal、Trace drawer/model、scope/身份；Python Rail/SessionSink/masking/durable ACK/retry；native fixtures、runner、手工重启/验证、Java artifact、Studio安装脚本与E2E；指定设计/计划/库存、三验收报告及精选取消/partial截图。

## 不代签的范围

未跑全Maven/浏览器，未将历史截图签为当前工作树新验收；Studio上游内部补丁未逐文件全面审计。正在施工的Java observer/outbox/task取消留给N.26专项复审；设计75、LangChain/Dify明确排除。Finance真实receipt、Studio生产、客户Collector/Kafka/TLS/留存缺外部证据，NOT_RUN全案与JDK17/Redis跳过不改PASS。不要求无graph/parent/业务事实时平台补造。

整改排序：先闭真实Java取消与独立turn/终态（N.26），同包修P2并复审；再共享T0 raw RAG P1专项（含QLT-011切窗判据），之后Java日志出口及逐案剩余矩阵。当前不能签整包合并准出。

## 1009后续专项独立复审（覆盖上方OPEN/FIXED_PENDING_REVIEW的已验子项）

同一独立审查者对最新源码及编译实物只读复审，不启停服务/写DB。新增三个发现分别为：observer ERROR转发与外部取消/完成的竞态、typed QueryResponse 取消被当完成、取消入队失败先写flag。后两轮进一步查实 execution-side CANCEL 也会因SDK emitter CAS先于入队而失败后无终态，不能只修外部CancelTask。

全部按反例补正：observer回调串行及实际delegate取消优先、结构化query结果判定、取消成功投递再提交flag、明确投递异常经同任务/原授权队列fresh emitter补偿FAILED、补偿失败显式传播。真实内存SDK组合且orchestrator故意吞cancel异常再return，最终SDK FAILED/source FAILED；补偿再失败无虚假成功。MVC/WebFlux正常或失败dispose不当取消，真实subscriber dispose仍取消。平台同turn/无turn迟到SESSION_COMPLETED保护及不同新turn完成保持。

typed query 取证纠正：默认Agent raw Map的`_cancel`会被base handler转成assistant正文，不能称默认路径已直接产生取消协议。真正正例使用受支持的protected toQueryResponse hook返回顶层`_cancel`；默认raw正文负例明确不误判。

raw RAG P1的解析system与私有digest贯通，QLT-011累计同窗混代拒算与独立reset/切窗恢复已补。独立实际parser内存捕获other-system/digest64；H2 5例全RED→相关66/66及全量999/0F0E0skip、186 XML已核。原P1可限定关闭，不代签真实原生RAG或历史污染回填。

限定结论：N.26/N.27当前源码及指定测试的原发现可关闭，未发现新的阻断性P0/P1/P2；不构成整包Ready/生产批准。独立核对app696/0F0E/7skip、extension当轮487/0F0E/6skip、backend999/0F0E0skip，退出超时warning为0。父任务之后的旧S-21恢复执行与最终制品/原Demo复跑需另外确认；6skip当轮不代签S-21，历史“无取消路由”理由已作废。最终业务验证和正式逐案结论见1009测试报告。

## 最后S-21与末次制品限定签字

最后独立复核发现旧测试finally先release再quota0会掩蔽取消未释放；reader.ready为false也不证明EOF。不是新生产缺陷，但不能签旧测试的完整“取消释放/流结束”判据。父任务已补依赖闸门仍关闭的真实permit=1、CANCELED后有界读到实际EOF、quota0及新请求result；finally才release，读worker有界退出。

独立重核最新源码、日志与XML：定向1/1，extension末次无排除487/0F0E/5skip、77 XML，S21类3方法全执行且取消方法1.297s；Demo14/0F0E0skip/9 XML，原Demo末次run024532五例5/5。取消源事件/平台事实的原ID、类型、turn、Trace一致，Replay状态正确；精选43文件与末次运行一致。重算当前真实JAR：内嵌app/extension均匹配构建件、安装件及末次provenance，不只信报告中的SHA。

末次限定结论：Yes，可签可靠取消子包及恢复的S-21；未发现新增阻断问题，不签日志/原生同时并行/银行凭证/全229案/生产。原6skip/旧023251是前判据快照，以上487/5skip/024532为末次。Windows跨盘classpath dumpstream提示仍存在，非新的退出线程.dump，不能称全部warning/dumpstream为零；不建议盲改argLine隐藏。
