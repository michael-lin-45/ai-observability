# D60 新增条款：现行合同与证据适用性核对

2026-11-08；当前基线c61e8db。本轮以用户新增评审为约束，定点对照旧待裁决稿、其后同页“用户与指标专题评审补硬/本单元收尾”、当前源码及原D60回执。不是重做D60，也没有新增原SDK/银行/资金执行。D74入场指标独立进行，不借其结果签范围统计。

结论：新增六条必须项已在后续现行实现中补硬；旧稿前半部的软表述不能覆盖后半部合同。本轮补明确数值类型、同请求字段隔离、缓存切换禁复用及第10类单位负控，并核已有验证范围。目录YAML本轮不改，catalog_version仍2026-10-31.1。

| 新增要求 | 当前落点/判据 | 证据与边界 |
|---|---|---|
| 限定词与机器语义 | MetricRangeSummary 17字段，schemaVersion=1、unit=ms、aggregation=RANGE_MEAN_OVER_RECEIVED_SAMPLES、satisfiesCatalogAggregation=false、label=整范围可复算样本数 | 当前源码核到；不能替代目录分位数 |
| 默认关闭与状态分离 | Run005RangeSummaryV1：observability.metrics.run005-range-summary-v1-enabled，havingValue=true/matchIfMissing=false；缺省或false→NOT_ENABLED；旧响应无字段→接收端NOT_PROVIDED；启用缺基线→UNAVAILABLE/LEFT_BASELINE_MISSING | D60原隔离HTTP/组件证据复用；旧后端无字段仅组件证据，不冒旧服务实跑 |
| 合并前单位约束 | Parser按真实sourceUnit/目录unitScale归一；每source_series_key有服务端私有ms/起点证明后，分别保留首末，最后合并count/sum；缺单位或持久单位非ms整项UNIT_NOT_VERIFIED | 合法原始s必须显式入口归一，不是所有s都拒；存储同key混s拒算，公有假证明无效 |
| 5m拒算 | CumulativeTimerRangeSummary独立于points/status；旧累计左基线缺失原样拒算 | 原余额同from/to保汇总4次和5m UNAVAILABLE/points空；不改D58规则 |
| UI硬隔离与禁词 | readRangeSummary严格接收；独立RangeSummaryPanel；汇总区域不含趋势/曲线/5分钟分布/分钟级；无chart/axis/tooltip；5m图数据只取原points | 本轮当前源码6文件82项组件通过；图表负控已从不完整扩展加强为完整合法17字段且先验AVAILABLE，再验真实ECharts数据/轴/series及DOM；不是本轮浏览器/原生证明 |
| meta与版本 | MetricsQueryController.baseMeta保留catalog_version、semantic_mapping_version；rangeSummary独立schemaVersion | 原D60实际六次HTTP逐meta对账；控制器D61仅改辅助查询错误映射，meta代码未变；不把旧截图当当前新部署 |
| 数值类型 | JSON number：count须非负安全整数，sum/value有限非负，value=sum/count；没有数字必须null，ZERO_SAMPLES仅count/sum=0、value=null | Java Double序列化4.0也是JSON number；字符串“4.0”不合法，前端严格Number校验 |
| 同请求隔离 | 同一metric结果中rangeSummary与points/status为独立字段；不得相互填充或由汇总覆盖主项状态 | 不要求拆成两个HTTP请求/新增metric_id；旧余额对照和当前ECharts组件均有证据 |
| 缓存切换 | 当前RUN-005直接绕过governedMetricCache；缺省/false/true均不读该旧缓存，不能让前次状态复活 | 完整缓存键版本化上线仍NOT_RUN；现行安全路线是不用该缓存，不宣称已实现可缓存合同 |

证据分层：

1. 旧离线analysis.json只能证明复算数学及sumMs/meanMs量纲，不能独自证明运行时归一。
2. 后续D60 MetricRangeSummaryIngestTest已把29条原SDK秒制报文的等值DTO送真实生产Parser/隔离H2，验证sum和bounds乘1000、count不变、持久ms、重复幂等及假证明拒绝；这属于组件入口运行证据，非原SDK重新运行。
3. D60冻结平台四窗原始报文重放/HTTP/页面与两负向HTTP原件，证明余额4/2236.493775与5m拒算并存、推荐两窗4/3347.391675及4/2973.554375独立、持久单位s拒算和显式false；不证明新原生银行/模型或现役服务迁移。
4. 本轮没有重放旧SDK、起后端或改原H2。范围合同/汇总器/私有单位元数据/条件开关/结果类型/Parser/查询服务及两个后端专测源码与D60原快照SHA相同；控制器和大屏页面已有后续变更、本轮图表测试进一步补强，分别定点审diff及独立重跑当前UI82项，未将旧110/72结果直接称当前整包通过。D58原58项在D60完整110组中保持通过，当前未重跑完整58，不能改写执行日期。

原D60 evidence/jiuwen-m1-d60-range-1108 的source/unit、实际queue退出与summary原件按SHA再绑定；本轮映射和新UI回执附于[D74报告](../../tests/observability/Jiuwen-Java高码-M1-D74请求计数共享入场与D60补充核对报告-1108.md)。前端旧字段NOT_PROVIDED、未知版本和错误字段是不同拒绝，不做数字回退。

本轮无D60生产修复；只更新旧草稿适用标记和硬性约定，新增当前UI组件证据。原生SDK运行时单位归一的新验证仍NOT_RUN，原D60隔离入口/重放结果按其实际范围保留，不一概抹成“只有离线”，也不扩大为现役原生通过。正式94净变化0，四场景/P11各自分账。
