# Jiuwen Java 可观测移植：来源准入与等价性补充用例

> 1112 增量：现共 25 条风险用例，全部 NOT_RUN。新增 19～25，细化 10／14／18；不新增 ZIP 工作项，不改变正式 94 分母。

日期：2026-11-12。对应[分流计划](../../plans/Jiuwen-Java可观测移植-任务分流与止损清单-1112.md)与[复核结论](../../reviews/observability/Jiuwen-Java可观测移植可行性与DeepSeek分界复核-1112.md)。本文件是新增风险的用例定义，所有项均 **NOT_RUN**。没有执行新业务或启动服务。

## 1. 适用规则

原 P05/P06/P07/P10、D54/D73/D89/D97 和正式案仍按各自合同。下列用例不新增正式 94 分母，不替代独立 SDK ledger、真实计量 owner 或可靠业务事实。纯文档接收不触发构建；实施后根据变更影响与原门决定定向、真实制品及原生验证范围。

准入记录复用现有任务回执、manifest 和 source profile，只补缺字段，不建设另一个总账。至少包含：产品／运行路径、实际源码与内嵌依赖、唯一计量 owner、数据来源类别、字段／单位／类型、去重身份、epoch/重置、采样／覆盖、缺失行为。**社区原生、我方进程内适配、span 派生、持久业务事实分别标识。**

没有来源时，测试正确拒算／明确等待可以形成负控子门 PASS；不等于来源正控、母项或正式案通过。

## 2. 补充用例

| ID | 关联工作项 | 可失败的验证 | 证据与期望 | 当前状态 |
|---|---|---|---|---|
| OBS-MIG-01 | OBS-4SIG／WF-GENAI-CORE-API-01 | SDK 版本号相同但内嵌 Model API 不同，或真实加载的 JAR 与准入不符 | 在业务启动前明确拒绝不兼容接线；绑定实际 class/JAR/API。不得只凭最新仓源码或 POM 版本放行 | NOT_RUN |
| OBS-MIG-02 | P07-LAT／AGT-020 | 真实模型同步、流式结束、异常、重试；按已有源合同分别计量 | 原 provider 接缝、起止、单位、桶、真实 MetricData→Fact→Query；失败与重试的分母定义可核，不以 span 数代计量 | NOT_RUN |
| OBS-MIG-03 | P07-TOOL | 同名不同调用、同 ID 重试、缺 ID、跳过、forceFinish、中断、恢复 | 用执行 invocation/ordinal/attempt 与真实 body 见证计数；缺必要身份不猜；模型提出调用不等于工具 body 执行 | NOT_RUN |
| OBS-MIG-04 | ISSUE-01 候选核实 | 实际公开入口并行工具，记录 BEFORE/body/AFTER 的线程及调用身份；再测同线程嵌套、名字重写、超时／取消 | 两 worker 的 ThreadLocal 不应被当共享栈。只有证到可达错配才判该 Bug；未复现保留边界，不通过强排回调制造不真实生产序列 | NOT_RUN |
| OBS-MIG-05 | 派生诊断边界 | Trace 全采、head drop、tail drop；派生在 tail 前后分别对照 | 派生覆盖和原计量分开。head drop 的缺请求不可恢复；不将估计值记为原生精确计数，不以 sampling=0 的零 span 证明零执行 | NOT_RUN |
| OBS-MIG-06 | OJ-02／P07 | 同一事实同时有嵌套 span、原生／适配 Meter、重传与重复 Reader 快照 | 每个正式指标只一个有资格 owner。影子源隔离比对，不合计。指标累计快照按 temporality/epoch 处理，不把 N 行当 N 次调用 | NOT_RUN |
| OBS-MIG-07 | Token／成本 | Provider 有 Usage、无 Usage、只有部分 Usage、缓存为零、未报成本、不同价格／币种 | 原字段映射与缺失可核。观测承载不等于成本源；未报与真实零区分。估算成本单独标模型、价格版本、币种和估算来源 | NOT_RUN |
| OBS-MIG-08 | 指标语义／ISSUE-02 | 固定旧语义或新开发语义，验证相应名称、instrument、单位、token.type 与记录粒度 | 不把 Counter 累计值转换成单次分位数；有单次样本才生成分布。分布与总量按所选语义分别验证，不因 TTFT 是 Histogram 判 Token 漏改 | NOT_RUN |
| OBS-MIG-09 | 基数／ISSUE-03 | 多 session/user 联合组合，源端 View 过滤与 Collector 合并分别对照；含累计流重置／多 writer | 实际联合序列数与 count/sum/桶守恒；删除标签不造成冲突覆盖或双计。Resource 仍进入后端身份时如实计基数 | NOT_RUN |
| OBS-MIG-10 | 四视图／R17／OJ-08 | Graph 与无 Graph 载体分别给真实执行；含动态 graph.definition、条件分支、并行、循环、重试、恢复，分别删除 component、业务边和 parent | 调用树／瀑布展示已收 Span；动态边只取真实关系。无 Graph 不直接禁路径，缺边不把定义图可能边涂成执行边，保留缺父与不完整状态 | NOT_RUN |
| OBS-MIG-11 | P05／D54-T01／W8 | 模型结束、Root 裁定、gateway 写出、UI 到达／绘制；恢复后新进程或新 capture epoch | 五层身份与钟域明确；不跨 epoch 相减 nanoTime；图运行、Trace 起止与模型首字不互相回填。原缺时／乱序判据仍适用 | NOT_RUN |
| OBS-MIG-12 | D89／D97 | Trace 采样关闭、传输中断、崩溃、重复投递、冷启动；沿原已批准矩阵执行 | 原 SDK/Source 持久事实与 outbox、ACK、平台冷库、覆盖一致。Trace 缺失不消灭业务事实，Trace 成功也不补未知终态；未知副作用仍待裁决 | NOT_RUN |
| OBS-MIG-13 | P06／EVT-10 | 先验 spec、独立执行／恢复 ledger 和双路原件；缺一、身份错、scope/phase/attempt 错分别负控 | 先验数据先于结果，不由持久 Span 回填 ledger；真实执行→出口→Collector→平台逐 ID。缺来源只签拒绝开窗负控，不签完整性 | NOT_RUN |
| OBS-MIG-14 | OJ-03／日志 P0 issue | 同会话两轮、trace_id 缺省与显式传入、异步切换／清理、无有效 Span；核部分 logger 取 session ID 的路径 | trace_id/span_id/session_id 分列且真实；两轮不被会话号合并，无 Span 不伪造，Collector 不猜 Trace。修复前后原件可对账，采集失败不当无日志 | NOT_RUN |
| OBS-MIG-15 | P07-UI／D73／四信号 | 来源缺失、真实零、陈旧、错 system/版本/时间窗及缺成功终态覆盖 | MetricQueryPort、API 和页面含义一致；保留 NO_DATA，真实零可证；不改指标公式、业务分母和出生队列口径 | NOT_RUN |
| OBS-MIG-16 | R07/R08／P08／P13 | 供应商未给公开摘要、客户未给规则、历史原响应不可得 | 原项保 WAITING/缺源；明确标示的合成／模拟另案，不借新窗口补历史签收，不用生成内容冒充供应商原件 | NOT_RUN |
| OBS-MIG-17 | 本地 SDK 补丁／社区升级 | 当前 adapter ABI、原公共入口与候选回退；拟上游版本有／无等价 hook | 记录补丁所属仓、精确源、最小变更、对应需求；同候选对比来源与原行为，不凭“上游已发版”自动删 adapter 或开启双写 | NOT_RUN |
| OBS-MIG-18 | 观察回看／执行恢复分责 | 分别触发历史查询、逐帧查看、checkpoint 恢复、状态分叉、重新执行业务，只观测身份与契约标示 | 五种承诺分开：查询／展示归平台，恢复／分叉／重执行归引擎与应用。缺帧标不完整，不假造 rewind 或撤销副作用，不新增恢复评分或同义母项 | NOT_RUN |
| OBS-MIG-19 | 标准 OTLP 接入／OBS-4SIG | 已获准 exporter 经独立 Collector 接收端进入我方 OTLP HTTP JSON／Protobuf，分别控制启用与未配置的信号 | 同候选逐 ID 核出口、接收、入库；按启用范围分别验 Trace／Metrics／Logs，不用 Trace 成功证明三信号齐全，不重建已有实时 exporter | NOT_RUN |
| OBS-MIG-20 | OJ-17／后续 Swarm 标准历史出口 | 指定历史 Session／Trace 授权回取或补发；覆盖分页、重复请求、过期数据、原始时戳及身份 | 复用 OTLP／标准文件补发与通用接收器；保留 ID、扩展语义、不完整标识。后续增强未实施不跑正控，不要求 ZIP 导入 | NOT_RUN |
| OBS-MIG-21 | OJ-01／02／07；自定义指标 | 业务测量／callbacks 接 Counter／Histogram；有效与 no-op Provider、出口关闭及唯一 owner 分别控制 | 独立 MetricData 与累计／分布可核；Usage／Span 属性不冒充 Metrics。宿主 Provider 合法，未配置不伪装真实零；组件样例不签原模型母项 | NOT_RUN |
| OBS-MIG-22 | 平台历史 Trace 查询／四视图 | 隔离库固定记录持久后冷读、跨页／时间筛选、同会话多 Trace、错 system／无权限 | 列表与详情读取同一身份和授权范围；旧记录可查，单 Trace 展示不等于临时态。仅签平台消费，不冒充银行同轮原件 | NOT_RUN |
| OBS-MIG-23 | OJ-06／08／17；协议与语义 | 标准 OTLP 传节点实例、业务关系、循环／重试身份及内容引用；切换 schema、缺关系、错引用 | 出口到归一化及视图字段可追溯；缺真实关系显式不完整。标准传输不替代语义映射，不凭解析成功或静态图推动态边完整 | NOT_RUN |
| OBS-MIG-24 | OJ-09／后续 Studio 闭环 | 固定 runtime、后端、客户端、页面，实际执行串通持久化→查询→节点查看；聚合统计另取实际来源 | Jaeger 外接与 Studio 原生页面分开；SpanInfo、请求声明、截图、HTTP 200 不签完整产品，也不只因未定位代码判缺功能 | NOT_RUN |
| OBS-MIG-25 | OJ-16／后续 Swarm 日志 | 固定 develop 或 stable，分别产文件日志并配可选 Logs pipeline，核 trace/span/session 关联 | 文件日志与 OTel Logs 出口分别取原件。默认仅 Trace 说明未配 Logs，不解释成无日志；stable 不跨分支补签 develop | NOT_RUN |

## 3. 执行与停止条件

- 最小来源门不满足时，只做该接缝／适配／原件修复与必要定向验证，不开缺前置的母项 E2E。
- 已有 D54 等运行证据按其固定候选、输入和范围引用；本轮没有重新签收历史结果。新源或 ABI 变化后只重验受影响部分及原规定必需门。
- 社区 issue 的确认、适配组件通过、实际 MetricData 到达、平台页面通过分别记状态；任何一层不能跨层代签。
- 若为了绕过而需要改变源定义、分母、完整性或副作用承诺，停止该替换，先走对应设计／用例修订；不把失败验收改名成成功。

<a id="research-sync-1112"></a>
## 4. 1112 调研增量的准入说明

票号 OBS-RESEARCH-SYNC-1112。新增 OBS-MIG-19～25，现共 25 条，全部 NOT_RUN；10／14／18 只细化判据，不重置或取消关联母项。无 Graph 不等于没有图定义字段；历史查询不等于执行恢复；Token 字段不等于原生 Metrics。原生／适配／派生／可靠事实的来源分类继续保留。

社区固定基线与我方读取时点见[复核增量](../../reviews/observability/Jiuwen-Java可观测移植可行性与DeepSeek分界复核-1112.md#research-sync-1112)。新源码不补签旧运行；只存在接口／模型、或未定位完整实现，都不直接判产品 PASS／FAIL。OJ-03 的字段赋值错误与 ISSUE-01 的并发错配假设分开验证。

排期仍为 Java→Python→Swarm→Studio：19／21～23 中与当前 Java 真实变更有关部分按原门选择，20／24／25 主要用于后续产品阶段。**不新增 ZIP 解析／导入用例，不为自有归档建设入口。** OJ-17 复用已有 OTLP／标准文件补发；标准协议仍需明确业务扩展字段、引用与不完整状态，不推定自然兼容。

本文件只定义验证，没有运行新增用例、启动服务、读取活库或调用模型；不变更当前票、正式 94 分母或任何旧案状态。
