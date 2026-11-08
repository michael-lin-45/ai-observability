# D76 私有SDK首次Working来源（不发指标）

2026-11-08，W5dffe1d/R42c3a57f/S4519f783，规则2026-11-05.r2；主线R只读观测接缝。承接D75，四场景及正式94不改。

D76-DEC-01：AGT-001目录是run_id去重的开始数，RUN-002是单轮请求耗时，SDK Task可跨输入/内部续链。不能拿请求7、journal10或Task状态字段直接填两项。先补最小来源，不改变目录、Run映射/比率或全局遥测。源层接缝可独立做，不等待产品/RAG/P06。

D76-DEC-02：新增显式配置、默认无观察者的RootTaskStart，只能由原SDK TerminalDeliveryPipeline在ROOT模式、首次原生Task出生私有授权、created且generation1、原队列WORKING持久匹配后构造。对象带私有pipeline seal与持久Binding，issuedBy验证原owner。身份不取公有metadata、日志、INPUT_REQUIRED。Task出生本身不足，Working失败不发；复放、续输入、内部callback和SDK_ONLY均不增加首次开始观察。不把它宣称bank/Core body已执行。

D76-DEC-03：回调与既有用户消息观察独立容错，观察失败不拒绝业务、不重跑handler、不改变归档/结算。配置必须在executor安装前、来源system/agent/owner精确匹配且只允许一个观察者。所有既有公开/持久协议不变，不新增Redis写、服务或定时线程。可能在业务已受理但回调前崩溃丢观测；不补历史、不承诺跨崩溃export exactly-once。

D76-DEC-04：本轮不发AGT-001/RUN-002/成功率，不以新source类冒A1装配/原生运行。RUN-002恢复时无原始monotonic起点依D55继续省略；下一最小发点需明确一个私有执行身份对应哪种Run及持续时间范围，不把跨多输入Task整段耗时塞单轮目录。超时/断流只诊断，pending不取消/完成/回滚。

可判红：完整原SDK/真实Redis首Task同步和流式均观察一次；同Task新输入不再观察；重放私有identity、公有metadata/直接SDK绕过、prepare拒绝、Working持久化失败都无新见证；异owner无效；观察者异常不改变原结果，现有用户消息观察不受抑制。无新Core改动，外部smoke BLOCKED/NOT_RUN不替代。

范围：R Pipeline及其既有完整集成测试；W本计划/报告/精选证据/总表/问题表/00/79本轮增量；E:/Jiuwen-d76-root-start-source-1108与E:/Jiuwen-d76-originals-1108私有输出。create-only源码/fresh实际POM输出/私有Maven head/只读tail；完整跑受影响7类，不重编银行/平台。实际命令、退出、XML、源/依赖/class/JAR、起止及资源离场绑定。用户规则/config/MetricFact等不覆盖/暂存；不合外包、不推送、不新建Agent或worktree。

停止：R源码/打包组件及测试用原SDK/Redis来源；不是新银行候选native或正式签收。原件/基准/Redis诊断/冻结JAR不删；构建副本先归档逐SHA后仅尝试当轮一次直接清理，已拒旧路径不重试。正式94净变化0，四场景PARTIAL，AGT-020 WAITING_SOURCE。

## 当前结果

R提交7fabe70e72eaa96959eb3771e1767a00dbc7c2ee，默认未安装的sealed首次SDK Working见证限定完成。首组169绿后新增Root callback夹具两组170各1E，核明入口/恢复阶段顺序，仅修夹具，定向1绿后最终七完整类170项零F/E/SKIP，actual0/156.156秒。失败Full不拼签。App实际5个class字节差异，其中两原嵌套类经javap verbose确认仅行号；原始归档分析预期3的失败也保留。未发任何新指标，无A1/银行/平台新部署。

D75只读实证7Task/10journal/6completed中仅3有时长，另3原始起点未知；同Task两输入新增反例成立，暂不等同Run分母。原件逐SHA归档后117298029B副本清理自动审批blocked by policy、释放0B，自有资源离场。详[报告](../tests/observability/Jiuwen-Java高码-M1-D76私有SDK首次Working来源报告-1108.md)。下一D77消费源及Run映射独立，终态/耗时缺源继续不发。
