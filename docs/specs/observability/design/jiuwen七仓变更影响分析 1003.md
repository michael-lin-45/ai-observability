先读取本仓记录的上游七仓基线（克隆位置、分支、版本、克隆深度）。



七仓基线在手（09-29 记录，且已知 tip 小时级漂移、jiuwenswarm@dev-stable 被 force-push 过、6/7 是浅克隆）。先做只 fetch、不动工作树的盘点。



三个"完整克隆"其实是上游仓 + 我们的本地 dev-jiuwen 适配线。先把七个仓的漂移量与观测定向文件测出来，再决定编译目标。



七仓 fetch 完成。先确认 Python 侧可用的构建工具链，再并行派工。



七仓漂移已测出。现在并行派工：Java 线编译可用性、Python 三仓编译与观测面差异、Studio/装配层复核。



三路复核在跑。我这边先核一件子代理碰不到的事：我方自己的上游版本对账脚本能不能看见这次漂移。



七仓 fetch 完成，漂移已量化（未动任何工作树）：

仓  分支  上次分析 tip → 远端最新  内容漂移

jiuwenswarm  dev-stable  f38d72ba → 78e161752e(09-30 15:40)  953 文件 +14.7万/−4.3万
openjiuwen-agent-core  dev-stable  c7e844b → 8089b291d(09-30 17:31)  521 文件 +8.9万/−2256
agent-runtime  develop  c115498 → bcc6b66(09-30 16:44)  129 文件 +1.55万/−787
agent-studio  develop  ba3826e → 未动（仍 07-31）  0
agent-core-java  develop  2347d386 → 7d06e39a(09-29 16:15)  相对共同祖先 2 个提交
agent-runtime-java  develop  41e8543b → c42eea2b(09-29 14:13)  8 个提交
agent-solution  main  940ed7f → 12735f553(09-29)，另 common=68fcb1c31(09-30)  我方 dev-jiuwen 已含 main

顺带抓到一个自家工具的真缺陷：scripts/observability/openjiuwen_compatibility_bom.py 只读 rev-parse HEAD、从不查远端，所以它现在仍把三个 Python 仓报成 09 月初的旧 tip 且状态 RECORDED——上游已漂移而它看不见（已挂账 #15）。另外它报 agent-core-java@dev-jiuwen 版本 0.1.17，与既有"我方线用 0.1.16/branch 930"的结论不一致，需一并核对。

三路检查已在后台并行跑：Java 两线的构建矩阵（含 09-29 那次 DeepAgentTodoDefaultsTest 编译失败是否已被上游修好）、Python 三仓的 compileall + 导入冒烟 + 观测面差异、Studio 承重事实复核（我们 R-42 裁决建立在它上面）与 solution 的 rail/事件总线增量。结果回来我再给"是否可用 + 对可观测系统的帮助"的裁决清单。

Studio 侧回报已到手，先核一件与它相关、又不与在跑的两路重叠的事：我们现行口径里有没有预留 studio-2.0 这条线。



核到一条现行口径的空白：我们所有可观测设计文档里完全没有 studio-2.0 这条线（grep 只命中 jiuwenswarm 的改名 v0.2.0，与它无关）。而子代理实测 studio-2.0-1030@c78f5e7b（09-30 活跃）已把 backend 改成 Java、删掉 trace_summary、并改用原生 OTel（observability/tracer_otel.py:11 + OTEL_ENABLED/EXPORTER_TYPE/PROTOCOL/SAMPLE_RATE）。

同时到手的结论：studio develop@ba3826e6 的六条承重事实逐条仍成立，所以 R-42 的依据有效，但要补"仅适用 0.1.x 低码线"的边界；另两条新增口径修正——studio 钉的 SDK 0.1.10 的 span 没有 session_id（这正是我方在 execution.py:149-154 自拼会话标识的根因，SDK v0.1.19 起才有 Span.session_id），以及"零 OTel"要降级为"零埋点但 OTLP exporter 依赖已在位（chromadb 传递）"，接入成本比原估更低。

Java 构建矩阵与 Python 三仓那两路还在跑，等它们回来我一次性把四元组基线、00 索引与取证文档做同批更新，再给你裁决清单。

最后一路（Java 构建矩阵）还在跑。趁这个间隙，我按仓规亲自复核子代理给出的几个承重数字，不拿它的结论直接进文档。



数字已全部亲自复核（子代理报告基本成立，我自己的第一版探针反而错了：EXPECTED_METRICS 是 set 字面量不是 dict，按 "键": 抓会得 0，改按大括号配平后才是 21）。顺手把 Java 侧的版本配对也自己读一遍，不等子代理。



复核到一个能直接改设计口径的白拿，先报这一条（Java 构建矩阵那路还在跑，我不预判它的结果）：

上游 Python SDK 现在有"标准 OTLP/JSON 单 span 编码器"，可以不经 Collector 直接打进我方三入口。 实测 openjiuwen-agent-core@8089b291d：

位置  事实

extensions/observability/otlp_codec.py:49 encode_span_to_otlp_json  产出一个 ExportTraceServiceRequest 的 OTLP JSON（UTF-8 bytes），注释写明"供本地 trajectory 数据面与 JSONL exporter 消费"
同文件 :83 encode_recording_span_snapshot_to_otlp_json  同一 JSON 形状，但不带 end time（进行中 span 的快照）
同文件 :18-40  traceId/spanId/parentSpanId 一律从 protobuf-JSON 的 base64 改写成小写 hex，use_integers_for_enums=True

这条直接推翻我方 71 里那句现行口径（"Python agent-core 的 HTTP exporter 发 protobuf，而我方 OtlpV1Receiver 三入口只收 application/json ⇒ 原'无需 Collector'作废，当前路径须经 Collector 显式 json 出口"）——现在有官方 JSON 出口，无需自建。而且它输出的就是 32/16 位 hex id，恰好对上我方今天刚被 TRACE_ID_INVALID 校验过的入站形状。

同时已我本人核到的（非转述）：

项  实测值

swarm 新增 jiuwenswarm/observability/  18 文件 / 6340 行，旧 tip f38d72ba17 该目录 0 文件 ⇒ 确实是本轮新长的轨迹数据面
swarm 删除 deploy/enterprise/  55 个文件（ee 部署件去重，单一来源并到 agent-runtime）
对方对账资产 scripts/e2e_telemetry_trace.py 期望指标  21 条，新旧 tip 集合完全相同（我第一版探针按 "键": 抓得 0，因为它是 set 字面量不是 dict，已改成大括号配平重测）
agent-runtime@bcc6b66 的 Collector 模板  pipelines 仍只有 logs（otlp → memory_limiter,batch → otlphttp/loki），traces/metrics 两个键不存在 ⇒ 对方没有可继承的 trace/metrics pipeline
对方官方观测前端  TAB_ORDER = ['auditLog'] 仍未变 ⇒ 其"观测台"还是只有 Loki 审计检索
前端 semconv 钉版  constants.ts:6/:9/:12/:15/:18 = OTel 1.60.0 / OTLP 1.11.0 / semconv 1.44.0 / gen-ai revision a685613a…7e7b42 / DSH schema 1（子代理漏了最后一条 DSH）
Python 三仓可用性  全部可用：compileall 0 SyntaxError（1554/2309/445 文件），导入冒烟 0 代码错，失败项只是缺依赖（faiss、structlog×6、jwt）

Java 侧版本配对我也自己读了 pom，确认 71 现有记录方向正确且上游又动了一次：上游线现在是 runtime 0.1.4 → core 0.1.17/branch develop（c42eea2b 的 pom 第 36-37 行），我方交付线仍是 runtime 0.1.3 → core 0.1.16/branch 930（2e8be0d5 同两处）；我方 core 分支 f9fc2689 自身 pom 写的是 0.1.17**，即"我方会话键补丁在 .17 线上，没有进 .16"——与 71:37 的告警一致。能不能编过、DeepAgentTodoDefaultsTest 那 1+9 处错误上游修没修，等那路结果。

Java 那路回来了，结论分量最重。先把它两条承重断言用源码（比 javap 更硬）自己核一遍，再一次性给你裁决。



一处与子代理报告不符，必须钉清楚（它关系到"我方线是否带并发串链缺陷"的定性）：两条线都还有 private … rootSpan 实例字段。



结论：七仓全部可用（Java 只有上游 develop 那条线编不过，我方线 19/19 仍绿）；本次更新对我们有 3 处能白拿、4 条现行口径必须改、5 项原判断被确认仍成立。

一、可用性判定

仓 @ tip（本次 fetch 实测）  可用性  证据

jiuwenswarm 78e161752e(09-30)  可用  compileall 1554 文件 0 SyntaxError；导入冒烟 44/44 OK，0 代码错
openjiuwen-agent-core 8089b291d(09-30)  可用  2309 文件 0 SyntaxError；32 模块可导入，仅 faiss 缺依赖
agent-runtime bcc6b66(09-30)  可用  445 文件 0 SyntaxError；13 OK / 7 缺依赖(structlog×6、jwt)，0 代码错
agent-core-java develop 7d06e39a  可用  BUILD SUCCESS 4/4，0 error（含 1463+109 测试源 test-compile）
agent-runtime-java develop c42eea2b  不可用（上游仍未修）  FAILURE 第 6/19 模块 agent-service-adapters-agentcore：JiuwenCoreAgentHandler.java:241 CheckpointerConfig cannot be converted to Map；另有 9 处全在 DeepAgentTodoDefaultsTest.java。该测试文件自 5a938ce6 零改动 ⇒ 我们 09-29 提的 issue 上游没动
我方线 core f9fc2689 + runtime 2e8be0d5  可用  BUILD SUCCESS 19/19，1:56，0 error
agent-studio ba3826e(07-31)  未动，无需重验  与 09-29 同一 commit
agent-solution main 12735f553 / common 68fcb1c31  可用（静态取证，未编译）  我方 dev-jiuwen 已含 main；common 增量 303 文件里可观测≈0

二、能白拿的三条

官方 OTLP/JSON 编码器，可以不走 Collector 直入我方三入口。 我逐行核过 openjiuwen/extensions/observability/otlp_codec.py：:49 encode_span_to_otlp_json 产出单个 ExportTraceServiceRequest 的 OTLP JSON，:83 还有"进行中 span"的同形状快照，:18-40 把 traceId/spanId/parentSpanId 从 base64 改写成小写 hex（正好对上我方入站 32/16 hex 校验）。这解掉高码 Python 线的 Collector 依赖。
semconv 权威钉版可以直接抄。 jiuwenswarm/channels/web/frontend/src/features/trajectory/semconv/constants.ts:6/:9/:12/:15/:18 = OTel 1.60.0 / OTLP 1.11.0 / semconv 1.44.0 / gen-ai revision a685613a…7e7b42 / DSH schema 1。比我方自己拍版本号更可核。
会话↔日志 join 的现成约定。 swarm common/log_context.py:15 的 NO_SESSION_ID="" 哨兵 + span_context.py:480 的 request-id ContextVar + observability/diagnosis/evidence.py:30 以 openjiuwen.session.id 为主键 —— 与我方 session 主键口径同形，可直接对齐，不用再自造哨兵语义。

三、必须改的现行口径（4 条）

位置  现在文档写的  实测  影响

71:40  "Python exporter 发 protobuf，我方只收 json ⇒ 原'无需 Collector'作废，必须经 Collector 显式 json 出口"  上游已自带 OTLP/JSON 编码器  作废一半：无需 Collector 的官方路径出现了，改为"二选一：官方 JSON 直发 / 仍走 Collector"
R-42（00 + 72 §D4.1）  低码路线 A 读 trace_summary/trace_detail  studio 六条承重事实仍成立，但另有 studio-2.0-1030@c78f5e7b(09-30) 已删 trace_summary 并改原生 OTel  必须加适用边界："仅 0.1.x 低码线"；上游切 2.0 则整条追踪口径作废
71/72 的 Java 会话键判断  未记交付线的缺陷面  我方消费的 930 线 OtelRail.java:65 是实例字段 private TraceAgentSpan rootSpan（:85 赋值、:124 置 null）⇒ 并发请求互相覆盖 root span；develop :60/:87/:106/:143 才改成按请求 ctx.getExtra()。930 还完全没有会话属性，develop 只有非规范键 openjiuwen.session_id，规范 session.id 是我方 f9fc2689 补的  我方交付基线带着已知并发串链缺陷，要显式挂账而不是靠"每请求新建 rail"隐性规避
71:29-30 的四元组  core develop=9f5bbb41、runtime develop=5a938ce6  已漂到 7d06e39a / c42eea2b  基线行必须刷新；另 Python SDK 有双版本真相：dev-stable 的 pyproject.toml 仍写 0.1.16，而 tag 已到 v0.1.19 ⇒ 判版要同时看两处

四、只被确认、不用动的（5 项）

对方 Collector 仍 logs-only（otel.template.yaml 的 pipelines 只有 logs: otlp→otlphttp/loki，无 traces/metrics 键，我核）；官方观测前端仍 TAB_ORDER=['auditLog']（我核）；对账资产 21 个期望指标新旧 tip 集合完全相同（我核）；telemetry/audit/detectors/ 与 rule_loader 仍未下沉主干 ⇒ 银行侧 PII/工具风险检测还得自建；studio 六条承重事实成立（子代理核，我未逐条复核）⇒ R-42 依据有效。

五、我方自己的两个缺口（本次实测暴露）

scripts/observability/openjiuwen_compatibility_bom.py 只读 rev-parse HEAD、从不查远端：三个 Python 仓远端已漂到 09-30，它仍报 09 月初旧 tip 且状态 RECORDED ⇒ 结构上看不到漂移。
升级路径比我方文档暗示的更硬：agent-runtime-java/pom.xml 的 dependencyManagement 里 0.1.16 是字面量（我核，约 :122），所以只改 -Dagent-core.version 无效 —— 子代理第一次因此拿到假绿并自己作废了那次结论。要升 0.1.17 必须改 pom 两处。

六、要披露的环境副作用

~/.m2 里 agent-core-java:0.1.17 构件已被我方 f9fc2689 构建覆盖（原为 09-28 件），并新增 runtime 0.1.4 前 5 模块构件；0.1.15/0.1.16 未动。上游七仓工作树零改动、worktree 均已清理（worktree list 只剩各自主工作树）；openjiuwen-agent-core 有一处 uv.lock 未提交改动，mtime 09-28，非本次产生。

七、待你拍板

上面 4 条口径改动，是否现在就按仓规同批改 00+71+72（我会把作废文本留原文加失效标记）？
Java 交付线要不要跟进 0.1.17/develop：代价是等上游修那 1+9 处（已确认没修）或我方自修（约 0.5–1 pd，但你此前定过"不给上游留本地 fork"）；不跟就继续带 930 的会话属性缺失与 root-span 串链缺陷 —— 我倾向先把它显式记为风险 + 我方自测一条并发串链用例，不改基线。
高码 Python 线是否把"官方 OTLP/JSON 直发我方三入口"立项为方案选项（可去掉 Collector），还是继续 Collector 路线、只把 JSON 编码器用于本地 trajectory？
openjiuwen_compatibility_bom.py 补远端 tip + DRIFTED 标记，是否批准我改（属我方工具，不动生产代码）。
studio-2.0 要不要现在立项跟踪（它已删 trace_summary，若上游切线，我们整条低码读规则要重做）。
solution 里那套标识归一/传播件（TraceIdentityFilter、TraceContextCarrier、SessionIdSpanProcessor、W3cTraceContextParser）比我方现口径完整，是否列入"可抄清单"并排一次专项对比。