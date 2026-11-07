# M1-D57 推荐只读回执合同与接入范围（待裁决）

状态：UNDECIDED。目标仅为D56-T02；不放宽平台Root准入、不改银行业务、UI/gateway、RAG或资金合同。当前W c870a62、R93dee700、S d24ccadf7；D56运行推荐有唯一私有TURN_COMPLETED、4次模型调用、13 Span/5日志，但业务投影NO_EXTENSION、Trace UNKNOWN。

## 已核必要性

现行BankBusinessResultBindings只登记余额、转账、购买；R的BusinessResultExtensionCodec、S的BusinessResultProjectionEncoder及平台BusinessResultProjectionValidator均为闭集。DEMO_QUERY_RESULT不是任意查询：严格要求balance/currency。推荐返回recommendations列表，没有真实余额/币种；不能填0/CNY、借旧回执名、改日志文字或把所有私有completed直接当业务完成。

R DTO仅承载不可变结果，不决定该闭集。增加推荐名称一行仍会在运输/封存/平台多处拒绝，因此须明确新增合同，不伪称纯A1登记。

## 推荐A：最小显式版本化只读结果

- 新receipt_kind：`DEMO_RECOMMENDATION_RESULT_V1`；沿既有业务对象schema_version=1及已批准运输版本，不改变旧kind语义。
- receipt只有`recommendation_count`，数学意义整数0..32，且只对应tool_name=`recommend_wealth`、scope=`DEMO`、outcome/result_code=`COMPLETED`、code_source=`TOOL_STATUS`。SDK恢复后的数值2.0可规范化为2；2.5、字符串、布尔及非有限值拒绝。0表示真实查询完成且没有推荐条目，不表示推荐或交易成功。
- 来源仅真实工具执行出口的原recommendations列表：必须是0..32个结构有效的条目，每项product/risk/annualRate为非空字符串，product上限128字符、annualRate上限32字符，risk限R1..R5；不从模型正文、请求metadata、日志、Span或公有INPUT_REQUIRED读取。
- adapter按实际列表大小生成count，保留原operation/tool_call/attempt与私有capture/execution ordinal。产品名称、收益率、风险文本、客户身份等不进入receipt；业务正文原样走既有通道。
- 生产默认不生成新kind；由部署侧`bank.business-result.recommendation-v1-enabled=true`显式启用。恢复profile仍由可信工厂注入，Task/metadata不能自开开关或扩权；关闭状态不能因恢复记录而自启新能力，未知保持诊断及持久身份，不盲清pending。只新建隔离测试会话，不迁移旧pending。新候选需同时冻结支持该kind的A1/R/S/平台，旧接收器仍严格拒绝。
- R/S/平台只增加这个闭合分支及上述kind/tool/scope/字段/数值约束；原认证、HMAC、身份、状态组合、摘要一致性、大小上限、Root fact及资金判据全部保留。无新资金授权、新财务回执、余额伪装或旧数据迁移。

允许文件：A1 Bindings/Projector/Factory/部署装配及直接测试；R原codec及合同测试；S原encoder及合同测试；平台原validator及实际Root绑定/查询合同测试；相应00/79、任务表、报告。Core、上游BankTools、外包UI/gateway不改。若实现需要额外跨层字段，先记录差异，不能借本方案扩展。

## 验证与停止点

1. 先用D56冻结实际依赖在隔离输出表征旧闭集：旧余额正控通过，新kind与把推荐塞进旧query kind均被拒；未跑不写绿。
2. 生产实现后，A1默认关闭/明确启用、真实工具出口/缺capture/缺invocation/伪metadata、列表空/满/超限/坏条目、重复execution、失败与跨会话负控；不以公有状态造回执。
3. R/S/平台分别验证同一冻结对象守恒，kind/tool/scope错配、缺/多字段、负数/非整数/溢出/字符串count及旧形状全能判红；Gson的2.0规范化一致，原两kind不回归漂移。
4. 实际POM、create-only源码副本、私有写库与fresh输出完成必要组件/装配门；新闭包按影响重跑银行必要矩阵。随后一个新无资金推荐窗，绑定实际class/JAR、唯一原turn/event、可信业务结果、模型指标、Trace/日志和页面；D56旧事实不覆写、不追认。

Core外部smoke仍缺源，不能提交Core或签正式候选；新包仍按实验边界报告。源码/组件/实际运行分别判，不借独立绿拼Full。失败原件保留，验证收尾哈希固化后清自有派生。正式94净变化0，P05真实THINK/安全投影/Replay仍原owner。

## 备选B

暂不新增回执合同，推荐Trace继续UNKNOWN/WAITING_SOURCE，D56-T02保留OPEN；先推进其他四场景可观测项。本选择不把缺源改成PASS，也不降低业务优先级。

## 决策记录

尚未修改A1/R/S/平台生产合同。待选择A或B；确认前可继续旧闭集表征、负控准备和其他不依赖新合同的工作。用户已有Redis/H2、运输归档、私有Root来源和无代理模型选择均不重问。

旧闭集表征已执行：D56冻结R/S/A1与D48平台实际class，平台保持其原Jackson隔离加载。33项零偏差、compile/run实际0；旧余额/模拟回执通过，新推荐kind与推荐伪装旧查询形状在三路均拒绝；A1旧推荐不生成投影。仅旧二进制组件表征，不是新增合同实现、真实业务、认证运输或正式案准出。34件原件逐SHA归档后直接清理8,573,381字节自有依赖/编译副本，实际制品及原始JSON/日志/源码保留。
