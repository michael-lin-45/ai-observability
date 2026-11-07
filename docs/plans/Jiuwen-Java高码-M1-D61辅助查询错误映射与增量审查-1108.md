# M1-D61 辅助指标查询参数错误映射与外包增量审查

当前单元：1108，起点68ac68f33b1668867e2ec683c8538d61696c154d，规则2026-11-05.r2。D60已闭门不重跑；本单元由外包真实500新原件触发。

1. 问题D61-T01：辅助/history、/trend的治理参数拒绝向HTTP泄漏为500；责任为平台控制器。六条原history请求是非法ISO时间且实际400，不能归因空metric_fact；另外72h范围和不支持步长的真实500均为IllegalArgumentException。
2. 源/依赖：当前主线含D60与原保留WIP，旧冻结D60 JAR作为确定性反例，新控制器用create-only平台源码快照、真实POM fresh输出、私有可写Maven头仓及既有只读尾仓；96内嵌依赖及其它生产class必须与D60核差异。无Core/R/S/A1改动，外部Core smoke缺源仍BLOCKED/NOT_RUN。
3. 允许文件/资源：MetricsQueryController及直接MVC/辅助指标回归、当轮报告/计划/精选证据，00/79及主线总表仅自有段落。私有E:/Jiuwen-d61-query-1108、端口19431/19432归本轮；新冷副本只复制自有D60测试库，不写原库/旧认证/外包。模型/银行/Redis/浏览器不启动。
4. 判红：非法范围/步长仍500、200夹错误码或悄悄截断/改步长；合法空库变错误或补零；授权拒绝变400；任意服务故障被吞；D60汇总/5m原字段改变，均不准出。
5. 回归：旧冻结JAR真实HTTP确定性反例；新增MockMvc覆盖实际治理器的非法范围/步长/日期、合法空数据/范围元数据、权限拒绝与非参数故障；原controller/ScopedAuxiliary回归一次完整相关组。新冻结JAR实际HTTP核同一组请求和真实加载，UI不改不重建。
6. 原生门/范围：本单元为平台HTTP修复，真实打包产物必验；无新银行/SDK/模型原生、不签四场景或正式案。原D60受测生产字节除控制器外须匹配；变化需如实重判影响。
7. 停止点：参数错误400、合法空数据保状态、权限401/403与故障500边界，完成证据与SHA归档后直接清本轮构建副本；原件、基准、冻结候选与H2冷库保留。真实四场景产品/模拟成功/七问与P06沿各自队列。

D61-DEC-01：不放宽24h/5m治理限制，不把72h拆窗、近似或改目录；只纠正两个辅助入口对已存在参数校验错误的HTTP映射。D61-DEC-02：UNKNOWN归属保持拒绝授权读取，不给UNKNOWN补系统、不从会话/文本回填；原owner先核资源属性与实际服务注册。P05/P06完整协议归属不拆半，无新外包代码自动合入。

采用已有find-docs工作流核Spring Framework 6.2.10 ResponseStatusException官方API，当前无Context7工具，以匹配版本官方页面兜底，不安装/升级全局CLI。官方来源：https://docs.spring.io/spring-framework/docs/6.2.10/javadoc-api/org/springframework/web/server/ResponseStatusException.html 。


收尾：最终7类46项零F/E/skip，Maven与驱动actual0；旧冻结JAR四项参数错误真实500，新冻结JAR同请求均400，合法空源/401/403及D60字段保留。首组36项3F/1E是测试装配错误原件，不作修前RED；真正反例为旧JAR HTTP。两份ZIP共5618个归档条目先逐SHA核验，直接清9个目录、E盘261,625,380逻辑字节，原件/冷库/基准/两个不同冻结候选均保留，owned资源离场。外包新增仅诊断索引，四场景矩阵已刷新到33引用、仍PARTIAL，正式94净变化0。详[本轮报告](../tests/observability/Jiuwen-Java高码-M1-D61辅助查询错误映射与四场景更新报告-1108.md)。

收尾兼容核对：platform-02的45项/首冻结包保留作中间版本；发现仅给历史to时不得把缺省from锚到to后，保持原当前时间前1h规则并补负控，完整重跑platform-03的46项与新旧11请求。最终候选V2，前包不拼签。
