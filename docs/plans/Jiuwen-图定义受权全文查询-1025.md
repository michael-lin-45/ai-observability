# 图定义受权全文查询（1025，GRF-07既有合同补齐）

79原生图详设§9/§10已要求重启后受权system/graph/hash接口全文回读。当前只有授权Trace查询内的同三元组仓库查找；本批补专门只读接口，不把Trace接口改口当成它。

接口：`GET /api/v1/graph-definitions?systemKey=...&graphId=...&contentHash=...`。须人类OBS_TRACE_READ及当前服务端系统授权；必须给精确单系统/图/hash，不提供枚举、通配或全局hash回退。缺参数/非法hash400；无范围/越权/不存在/坏定义/内容与hash不符统一404，无可枚举差异。匿名401，错误权限403；机器摄入token不获得读权。

从graph_topology精确三元组读取，检查JSON可解析、有效非空节点、定义内图ID与查询一致、敏感标识及文本治理；异常/含需脱敏内容不返回原文。按现有CanonicalJson生成规范正文并校验SHA，成功返回systemKey/graphId/contentHash/revision/source/definitionJson。Workflow已保存canonical正文，因此返回字节与源导出完全相同。只读事务，不修复/迁移旧行，不新建静态缓存，不改采集、Span或历史事实。

RED/GREEN：真实登录及真实仓库验证授权200/精确UTF-8全文、匿名401、无Trace权限403、无系统范围/他系统/错graph/hash404、格式400、持久坏JSON/敏感标识/hash篡改404。继承旧匿名隔离、P161和Trace查询回归。部署新冻结backend至本轮已备份副本后，原GRF07样本通过专门接口再次逐字节/hash比较，同时记录真实workflow_snapshot行；不重跑LLM、不预灌定义、不改正式94判据。
