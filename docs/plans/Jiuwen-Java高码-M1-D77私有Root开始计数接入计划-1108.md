# D77 私有Root开始计数接入

2026-11-08，W a66e966，R7fabe70e，S4519f783；规则2026-11-05.r2。主线A1与平台实际wire/H2组件，承接D76，不重做旧七问或R170项。

D77-DEC-01：显式SDK_ROOT_TASK_START_V1映射AGT-001。此版本的run身份为原SDK Root的(system,agent,sourceOwner,taskId)，仅计D76首次原出生且Working已持久的开始见证；不计每个输入/内部续链/leaf，不表示完整办理、Core body成功或所有业务Run。去重依据原SDK出生/created/gen1持久仲裁，不新增Redis账本或无界本地seen表。低基数agent_id与固定entrypoint=sdk_root_task导出，Task/input/context不进metric标签。目录metric_id/单位/聚合定义不改，源合同独立版本化。

D77-DEC-02：bank.run-start-metrics.enabled缺省/false均关闭，@ConditionalOnProperty matchIfMissing=false；开启必须source-version=SDK_ROOT_TASK_START_V1、显式端点与来源元组。ROOT精确来源/唯一owner、别名同store不重配、第二Root含迟到注册拒绝。旧R缺RootTaskStart接口时开启明确RUN_START_RUNTIME_API_REQUIRED，必须在创建SDK exporter前拒绝；关闭仍可加载旧R。与请求/转人工独立开关/producer/scope/exporter/flush/close，八种组合不抢同一UserMessageObserver。

D77-DEC-03：新scope openjiuwen.root.task.start.v1、metric ai.agent.run.count、unit1、monotonic DELTA。只消费同pipeline私有seal与精确持久Binding，不接公有Task状态、metadata或任意INPUT_REQUIRED。出口/导出失败不阻断或重跑业务、不影响另两writer，不替换GlobalOTel。源计数与出口可能丢观测，不回填历史或承诺跨崩溃export exactly-once。

D77-DEC-04：只补开始分母，RUN-002仍不发；旧恢复计时未知不补0。AGT-002/REL-005仍需真实同源终态，只有AGT-001/REL-016不得补成功/异常0。SQL显式组件验证，不签Prom规则D73-P01（P10原owner）。完整四场景PARTIAL/94净变化0/AGT-020 WAITING_SOURCE，Core外部smoke BLOCKED/NOT_RUN不替代。

范围：A1新增开始自动装配/binding及OwnedSdk meter factory/注册资源，A1真实原SDK/Redis/wire测试与平台ActualWire真实H2/SQL测试；R/S/Core不改。构建create-only源/fresh实际POM输出、私有Maven head/只读tail/根隐式fixture，绑定D76冻结R包8129aff1073e444836858034c7fe7e049b622725e2df93facf23c17921f41f27。先A1完整相关类及HTTP竖切，再平台新wire/原请求/转人工/GenAI/缺终态相关完整类；新包与旧R开关ABI实测。未改变源锁的R170结果可复用，不用它替新A1测试。

可失败判据：八组合、同步/流式、同Task两输入开始1但请求2、私有恢复不重复；fake/foreign证明无点；缺/第二ROOT和错误版本/元组拒绝；关闭不建reader；HTTP503导出失败业务仍一次、请求/转人工不受抑制；实际protobuf→生产Parser/H2/MetricQueryPort原值守恒、重复wire不重入、未授权不可读、缺终态比率NO_DATA。包/class/配置/命令/XML/exit/起止/资源离场与原件逐SHA。

停止：A1/平台源码和制品组件/原SDK夹具出口，不冒新六银行/LLM原生/平台页或现役部署。E:/Jiuwen-d77-run-start-1108与E:/Jiuwen-d77-originals-1108私有输出；不写默认M2/旧H2/外包私仓；无资金、无新Agent、不推送/合并。保护用户AGENTS/.cursor/config/MetricFact改动，只暂存本轮共享文档增量。原件/基准/冻结包保留，归档校SHA后仅尝试当轮可重建副本直接清理一次，已拒旧目录不重试。

D77-DEC-05（实测审查新增）：旧SQL派生只以同system/同bucket连接RUN-002与AGT-001，未证明单轮终态是整个Root Run结果。新增实际3开始wire+独立同系统其它单轮终态负控；先复现再最小收紧AGT-002：只要所选系统/范围包含正数sdk_root_task开始，V1没有配套可信整Root终态来源，整项保持NO_DATA并给专用source诊断，不能借其它单轮completed/error/cancelled。这只是拒算约束，公有entrypoint最多导致拒算，不授予终态资格。原其它system及不含该新来源的既有规则保持原合同。平台生产派生类若变化，必须fresh最终打包并绑定新class/JAR，旧D75后端不签本修复；Prom原规则仍由P10原owner，不签双路径。

## 当前结果

A1完整61项与平台最终完整111项分别零F/E/SKIP、actual0；两种旧R各缺省/false/true的6启动ABI控制通过（true预期拒绝），加javac0单列。原始Run3 protobuf→生产Parser/H2/query守恒/重复不重入，4输入3Task反例成立。SQL跨单轮借终态负控原FRESH已复现，最小Root-v1比率拒算后同/异agent三种终态六组合通过。前选择器、窗口长度、H2精度边界及字段顺序失败/无效早绿均保留，不拼签。新A1仅4个class/resource差异、新平台仅1class变化。全部原件逐SHA固化/自有资源离场；183001869B副本清理被自动审核blocked by policy拒绝、释放0，不重试。

详[报告](../tests/observability/Jiuwen-Java高码-M1-D77私有Root开始计数与比率隔离报告-1108.md)。下一D78新完整六包+平台候选/七问native与页独立；旧D75不能签新源，RUN-002/Root成功终态仍不发，正式94净变化0/四场景PARTIAL。
