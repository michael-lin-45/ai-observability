# M1-D60 范围汇总V1与5分钟趋势隔离合同（A已批准）

> 1108新增评审核对：前半部为历史待裁决草稿；当前以本页“用户与指标专题评审补硬”“A本单元收尾”及下方新增补充为准。已补硬实现与证据分层见[定点核对](../reviews/observability/Jiuwen-Java高码-D60新增条款现行合同核对-1108.md)，不将离线量纲对照当原生运行验证。

状态APPROVED_A / SOURCE_COMPONENT_PASS / EXPERIMENTAL_PLATFORM_READBACK_PASS（1108用户明确选择A，随后评审约束已实施）。已有批准的推荐只读V1与D58拒算均不重开。下文离线分析和A/B为批准前历史；原“仅离线、不改源码、停于备选合同”范围已由A施工记录替代，不再约束已授权施工。当前准出见末节及收尾报告。

## 实际问题与离线证据

D57A v2余额有4次真实SDK模型调用；全范围原API均值2236.493775ms，默认5分钟桶因首累计基线跨界只保2次/1631.05065ms。D58已拒绝不完整桶；D58新候选页面复核单独收尾，不由本次离线复算签场景通过。

本次只读原29条余额metric_fact及两个推荐窗原行，按每个source_series_key独立保留起点/末点，最后才合并count/sum。不是累加累计出口，不从Span或模型文本生成指标。所有输入SHA守恒，无银行/模型/HTTP调用。[复算原件](../tests/observability/evidence/jiuwen-m1-d60-range-1108/analysis.json)。

| 已封存源窗 | 原页5m count / mean ms | 可复算选定范围 count / mean ms |
|---|---|---|
| 余额 | 2 / 1631.05065（D58已拒算） | 4 / 2236.493775 |
| 推荐关闭 | 4 / 3347.391675 | 4 / 3347.391675 |
| 推荐启用 | 4 / 2973.554375 | 4 / 2973.554375 |

三个原页请求都是24h范围、5m步长；区间边界以analysis.json实际from/to为准，不用当前时间重置原件。每个SDK来源的已知创建起点及末次采样均落在所选大范围内，因而整个已接收累计区间可归属；余额5m左边界落在首累计区间内部，无法把首2次按事件时刻拆进去。两种统计不可互换。存储Double与原API的微小ULP差在JSON中保留，金额/纳秒不参与容差；表中只做展示。

9个离线反例/正控检查独立执行actual0：原5m仍拒算、重复累计出口不乘次数、缺来源identity拒算、同key不同generation拒算、真实0时延且count>0保留0、无已接收区间不记0、非有限和拒算、只有真实边界零样本才允许相应差分、未知起点非零前缀拒算。合成零/异常只在内存负控，不写原库、不冒真实运行。它们不是新API或生产回归通过。

## A：推荐，新增可选只读范围汇总

首版只覆盖RUN-005和单一明确授权系统（可合并该系统内有效模型/SDK来源）。新增可选rangeSummary v1；它独立于现有5m points/status，现有D58拒算保留。R/S/A1、SDK、银行业务回执、资金与现役数据不改。

范围语义固定为“所选范围内已接收、且能完整归属的SDK采样区间汇总”。它不是所有真实调用的强完备性承诺，不含尚未上报的尾部；不能把累计快照当窗口值、插值分桶或从Span补数。只有原始起点可核、或左边界恰有真实同generation基线时才计算；无法证明该条件就拒算。未知恢复前缀不当新零起点，source key缺失/冲突、混代/重置不明、非有限/负值/不安全整数均拒算。不能只凭公开标签、字段存在或开关开启签SDK来源；实际源码/JAR/配置/导出证据仍须齐全。

字段闭集（评审补硬后17项）：schemaVersion、state、reason、from、to、systemKey、value、count、sum、sourceUpdatedAt、freshnessSeconds、dataStatus、source、unit、aggregation、satisfiesCatalogAggregation、label。value仅为sum/count的样本均值，规范单位沿目录；count为真实指标样本数，不是业务推荐/质量结论。首版不带p50/p95/p99；不得拿均值替分位数，也不增加每个银行场景的kind或改DEMO_RECOMMENDATION_RESULT_V1。

| 状态 | 数字及页面语义 |
|---|---|
| AVAILABLE + FRESH/STALE | 汇总数值可展示；保真实源时间，STALE不得变当前健康 |
| NOT_ENABLED | 明确未启用；数字为空，不并入校验失败 |
| 老后端无该字段 | NOT_PROVIDED，旧版本未提供，不伪称开关关闭 |
| UNAVAILABLE | 原因区分左基线缺失、来源冲突、范围/授权不适用、数据无效；不显示局部数值 |
| NO_DATA / 未收到区间 | 数字为空，不补0 |
| NO_DATA / 原源真报零样本 | 可保count=0/sum=0作为来源事实，但均值为空 |
| count>0且真实sum=0 | 均值0合法；不并入无数据 |
| 未识别版本或形状错误 | 接收端分别拒绝，不回落到不完整5m值 |

页面先限RUN-005详情：标题明确“整范围可复算样本数”；5m趋势继续单列状态，余额显示“趋势缺少区间起点基线”，不会用新汇总补曲线或把整项涂绿。必须显式选择手机银行系统，全部系统模式首版拒算范围汇总，不让健康子集冒总体；其余原查询语义保持。

兼容顺序：先具备前端识别/拒绝能力，再接后端（默认关闭），同候选/源门核齐后最后显式启用。旧前端或旧后端不提前宣称支持。缓存键含汇总合同/开关/授权/范围；本轮实验先关缓存验证，正式缓存兼容另做实际门。只变平台两层，不顺手重建六银行或替换旧release；未经发布授权不改现役服务。

必要验证：原三窗只读冷副本 + 9类来源/边界负控；原SQL累计/授权/混代/读预算；字段缺省、开关off/错误/旧版；前端数字和曲线分离；新JAR/UI真实加载、HTTP/页面。采样缺失/恢复及未知起点若不能核定，必须拒算，不以本次封存窗可复算推广所有活跃数据。

## B：保留D58拒算，暂不增加查询合同

保留余额UNAVAILABLE/基线诊断，继续其它可做的场景取证；数值恢复等可信源基线或后续方案。无需本轮新API，但该指标展示缺口保持OPEN，不能签四场景全绿。

## 决策与停止点

D60-DEC-01：1108用户明确批准A：RUN-005单系统只读范围汇总、默认关闭、保留5m拒算。此处不是重问D57推荐回执A。批准时尚无A的源码、构建、HTTP或页面结果；施工结果按独立回执填写。B不抹掉来源事实和缺口。正式94净变化0，Core外部smoke仍缺源，不由本分析代替。

责任/来源/资源：主线观测后端/前端，起点11ddf119；输入只读D57A三窗、既有D58冻结成果；允许docs/plans、精选证据及离线helper，不改应用源码或原H2。私有E:/Jiuwen-d60-range-analysis-1108；不新增端点/数据库。判红包括5m被强补4次、累计出口被求和、缺来源仍给数、真0/未收到混同。停止于备选合同与离线证据，source/component/runtime/native/formal分账。


## 1108 A施工记录

用户已批准，起点09428779e94797af6876ff79176623b1406b853c；本轮为平台跨后端/前端合同单元。允许MetricQueryResult、SQL聚合、受治理查询缓存路径、RUN005详情及直接测试；源码create-only快照/私有Maven写前缀复用D58已核只读尾仓及POM，默认M2/银行/R/S/现役库不写。property为observability.metrics.run005-range-summary-v1-enabled，默认false；只对SQL的RUN005结果加可选字段。

本轮先具备前端严格接收与版本/形状拒绝，再加默认关闭的后端。RUN005暂走已有受治理SQL/热源路由的无缓存分支，避免旧缓存静默丢新字段或跨开关复用；不改其它指标缓存。正式缓存支持待独立兼容验证，不能声称已上线完整缓存合同。若热源未提供本字段，前端明确NOT_PROVIDED，不以热源数值冒范围汇总。

可失败判据/直接回归：真实29行在24h可汇总4次而5m仍拒算；重复出口、缺key、混代/重置、非有限、不安全count、未知恢复、无数据与真零、授权和多系统必须判红；字段缺省/off/未知版本/畸形/跨范围串值拒绝。原SQL窗口/授权/读预算、Result序列化/拷贝、查询服务绕缓存及UI曲线分离均回归。实际准出用新冻结后端/UI，把三窗原始OTLP重放至自有隔离H2并允许冷读自有重放库，原SDK H2不写；保留真实起止/命令/exit/class来源和四页关联；没有银行/模型/资金调用。停止于平台范围汇总边界，五分钟精确分布、四场景总签、外部Core smoke不扩写。


## 1108 用户与指标专题评审补硬（施工约束）

1. 查询合同独立rangeSummary.schemaVersion=1，新增unit=ms、aggregation=RANGE_MEAN_OVER_RECEIVED_SAMPLES、satisfiesCatalogAggregation=false、label=整范围可复算样本数。机器必须可判其不满足目录P50/P90/P95/P99定义。字段闭集升至17项；目录YAML及catalog_version=2026-10-31.1不改，原响应meta中的catalog_version、semantic_mapping_version保留用于对账。
2. 配置键observability.metrics.run005-range-summary-v1-enabled，缺省false，与显式false同为NOT_ENABLED；仅显式true进入单位/身份/基线判定。生产开关由Run005RangeSummaryV1条件bean绑定，havingValue=true、matchIfMissing=false；没有该bean时SQL路径保持关闭。旧后端无字段为NOT_PROVIDED，显式开启但缺基线为UNAVAILABLE/LEFT_BASELINE_MISSING，缺单位为UNAVAILABLE/UNIT_NOT_VERIFIED，校验错误与这些状态分开。
3. 合并前仅接受有持久ms归一证明的样本；入口按真实sourceUnit经现有catalog unitScale归一，再记录私有规范单位证明ms。s/us/缺失的存储单位均拒算，不能用metric_id或文案补证明；同key混入秒样本为负控。合法以秒上报且在可信入口正确归一的源不当作错误，需同时验证sum和bounds缩放以及持久ms。历史行无单位证明保持拒算，不回填ms，不动原H2。当前MetricFact没有单位字段。本轮按D60-DEC-02使用现有tags_json中的服务端私有版本化envelope保存unit与原始起点是否可核，不新增表列/DDL/迁移；入口丢弃同名公有属性的伪证明，SQL标签投影剔除该私有键。原H2不回填。
4. 汇总区域标题固定“整范围可复算样本数”；相关字段/标题/注释禁用“趋势”“曲线”“5 分钟分布”“分钟级”，不拿看似分钟级的数字过验收。样本数、sum/count均值、单位及来源时间中性展示。
5. 汇总与5m页面区域分开，汇总不得注入5m图表数据源、不得共坐标轴或tooltip、不得当端点。原D58拒算和points[]原样保留，不增加近似开关；数据状态/阈值不由汇总改绿。

必须对照证据：同from/to同时汇总4次与5m UNAVAILABLE；同key存储s拒算；入口s正确归一并持久ms；缺单位拒算；false/缺省/true缺基线及旧版缺字段三态；机器aggregation字段与原meta版本；图表points不含任何汇总值及DOM区域禁词/不共轴tooltip。前三封存窗旧行均无私有单位证明时不能悄悄升级为正控，需要独立原始OTLP重放到新隔离库（不是新原生执行），或新版本真实源窗；旧库原件一律不改。


D60-DEC-02：单位/起点证明采用服务端私有__obs_range_source_v1存储envelope，不新增schema。该键不能由公有标签授权；仅OTLP真实unitScale归一后写入，且原始起止纳秒完整、正整数、有序时才标记起点可核。其它写入口缺证明默认拒算。未知起点的兼容fallback仍服务旧查询，不能被范围汇总当已知零；私有字段从公有查询维度剔除。此前两个开发快照有nullable列草案，均不作为最终候选；没有启动旧H2、没有执行这些DDL，最终采用本节。

配置语义按当前Spring Boot 3.5.5[官方注解源码](https://github.com/spring-projects/spring-boot/blob/v3.5.5/spring-boot-project/spring-boot-autoconfigure/src/main/java/org/springframework/boot/autoconfigure/condition/ConditionalOnProperty.java)核验：havingValue=true且matchIfMissing=false；缺省与false不匹配。沿find-docs工作流，本会话未提供Context7文档工具，以匹配版本官方来源兜底，未安装/升级全局CLI。


## 1108 A本单元收尾

独立最终后端110项、UI72项及46文件编译actual0；四窗完整队列178.094秒actual0，另两项真实HTTP单位/显式false控制actual0。余额同from/to汇总4次与5m UNAVAILABLE/points[]并存；推荐两源各4次且STALE；旧响应缺字段仍限组件证据，现场未冒称旧后端已跑。schema1、ms、RANGE_MEAN_OVER_RECEIVED_SAMPLES、satisfiesCatalogAggregation=false、固定label及meta目录/语义版本逐响应核对。图源排除由真实ECharts组件断言，四张实际页区域分开；不声称现场读取了图实例内部数据。

合法秒制报文经真实入口归一后接受，同key持久单位故障s明确UNIT_NOT_VERIFIED；并非所有原始s一律拒绝。默认缺省与显式false均NOT_ENABLED，true缺基线仍拒；旧5m拒算不改。历史失败及采集器字面量问题完整保留，最终四窗整轮重跑，不拼签。原件与源哈希、实际命令/退出/class/配置、资源离场及清理量见[收尾报告](../tests/observability/Jiuwen-Java高码-M1-D60封存区间离线复算报告-1108.md)。

D58-T02范围汇总分支闭至平台封存源重放与查询/页面边界；精确5m历史分布、目录分位数、全四场景/七问四信号、正式94、P11、外部smoke各自分账。没有现役部署、推送、旧库迁移或新SDK/银行/模型调用。后续不重复本单元110/72与四页门，只有输入/闭包变化或新风险才扩大重跑。


## 1108 新增评审补充：数值、同请求与缓存硬约定

所有入汇总样本必须先按source_series_key对应的真实来源unitScale归一到目录ms、保存服务端私有归一证明，再按key计算已接收首末差分，最后合并count/sum。缺证明、持久单位不在ms或同key单位冲突整项拒算；不得在查询层靠canonical名猜单位，也不把原始合法s未经归一直接相加。

JSON数值类型固定为number：count非负安全整数；sum有限非负；count>0时value为有限非负sum/count。没有可用数值用null，真实零样本只保count=0/sum=0/value=null；字符串“4.0”与number 4不同，字符串必须拒绝。

同一请求的rangeSummary与5m points/status为独立字段，不允许互相填充或以汇总改写5m状态、图源、轴、tooltip、端点。无需拆两个HTTP请求，不能把独立语义塞回同一曲线。meta继续保catalog_version与semantic_mapping_version，rangeSummary.schemaVersion单独版本化。

开关切换后旧缓存不得命中。现行RUN-005无论缺省/false/true都绕过governedMetricCache，不读历史payload；未来若恢复缓存，必须独立验证含合同/开关/授权/范围的键及失效规则，未验证前保持绕过。旧后端无字段仅接收端NOT_PROVIDED，不与NOT_ENABLED或UNAVAILABLE混同。

本轮不重做已闭D60后端110/UI72/四HTTP页门；源一致项按SHA复用，后续变更页面本次增验6文件82项零失败/跳过。原始SDK新native/现役归一验证仍NOT_RUN，隔离Parser/H2及原始报文重放的运行证据按原范围保留。详[新增条款核对](../reviews/observability/Jiuwen-Java高码-D60新增条款现行合同核对-1108.md)。

第10类负控明确登记为“单位与归一证明”：缺单位/无证明、同key持久s单位冲突、合法原始s经显式入口归一、伪造公有ms/起点证明。由既有真实Parser/H2测试及独立HTTP单位故障窗承载；原9项离线数学正负控仍按原分母，不把两类执行次数相加凑数。本轮另将图表隔离用例加强为完整合法17字段汇总，先验AVAILABLE再验不进真实ECharts数据/轴/tooltip；最终6文件82项全部通过。


## 1108 D75 后续新原生单位证据（限定补充）

上文D74“新原SDK/native NOT_RUN”为当时事实，保留历史。本次D75使用新六银行和新平台冻结JAR真实七问窗口，四原SDK GenAI来源unit s逐source_series_key对应新H2服务端私有ms证明：count19、sum68314.7257ms、sum和bounds恰好乘1000、桶计数不变、原始起点可核，原库只读SHA未变。详[D75报告](../tests/observability/Jiuwen-Java高码-M1-D75新闭包七问请求与转人工指标报告-1108.md)及原生单位归一原件。只补新SDK→真实Parser→新隔离H2的单位正控；316条累计快照不是316次调用。

范围汇总本轮正确配置显式false/NOT_ENABLED/数字null，开启态新原生汇总、历史5m精确分布、目录分位数与现役迁移仍NOT_RUN。不得将单位正控升级为这些门；既有单位冲突/缺证明负控、图源隔离及缓存合同不放宽。
