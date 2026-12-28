# 双栈 RAG 启动与验证

在已按 scripts/split/README.md 组装的联合工作区执行。应用列表决定启动哪些进程，JIUWEN_RAG_MODE 单独决定 Jiuwen 的产品检索方式。已运行的进程不会因重跑启动脚本而自动切换模式。

| 启动目标 | JIUWEN_RAG_MODE | 实际行为 |
| --- | --- | --- |
| spring-ai | local 或 shared | Spring 主应用自行维护索引 |
| jiuwen | local（默认） | Jiuwen 进程自行维护索引 |
| spring-ai,jiuwen | local | 双栈分别建索引，共用产品目录和模型配置 |
| shared-rag,jiuwen | shared | Jiuwen 调用另一个 Spring 实例的内部产品服务，默认端口 18085 |
| jiuwen | shared | 依赖已在运行的共享实例 |
| 不传 -Only | local 或 shared | 仅 shared 会自动加入共享实例 |

    pwsh -File scripts/dev/start-all.ps1 -DryRun -Only spring-ai,jiuwen
    pwsh -File scripts/dev/start-all.ps1 -Only spring-ai,jiuwen

共享模式需要预先通过进程环境配置 SHARED_RAG_TOKEN，至少 24 个字母、数字、下划线或短横线。SHARED_RAG_PORT 可指定共享实例端口。在新的 PowerShell 会话中按需设置以下选项。

    $env:JIUWEN_RAG_MODE = 'shared'
    pwsh -File scripts/dev/start-all.ps1 -Only shared-rag,jiuwen

需要切回时设置 JIUWEN_RAG_MODE=local，并在确认无其他使用方后重启相应进程。单独启动 shared-rag 不会令正在运行的 Jiuwen 自动切换。Linux 两个银行部署入口仍默认各自检索，不受本机脚本的模式变量控制。

本地检索需要产品数据库、RAG_EMBEDDING_API_KEY 及 RAG_RERANK_API_KEY 等已有模型配置。仅通过受保护的环境或应用配置提供凭据。模型连接应直连。用 GET /api/bank/rag/index/status 检查各自就绪状态，业务端口可达不代表已完成建索引。索引任务可通过 rag.index-embedding-timeout、rag.index-max-attempts、rag.index-retry-backoff 调整，在线查询使用 rag.online-embedding-timeout 和 rag.rerank-timeout。模型实现变化但名称不变时请更新 models.rag-embedding.revision，避免复用旧向量。

REL-018 由持久化的模型调用开始及失败计数计算。按 model_kind 区分 GENERATION、EMBEDDING、RERANK、RECOMMENDATION，按 invocation_scene 区分 ONLINE 与 INDEX。缓存命中、索引未就绪且未向模型发起请求的检索均不产生模型尝试。旧数据缺失分类使用 UNKNOWN。不会根据历史 RAG 错误反推模型请求数。

联合启动若未指定 WORKFLOW_BANK_PRODUCT_CATALOG_DB，将在本地生成按种子版本隔离的只读用途产品目录，避免误用账户库。已有产品目录可通过该变量显式指定。

联合启动配置 observation.defaults 将手机银行在线向量请求的单次超时设为 30 秒。Spring Boot 配置绑定使用 RAG_ONLINEEMBEDDINGTIMEOUT，Jiuwen 的 Environment 属性查询使用 RAG_ONLINE_EMBEDDING_TIMEOUT。两者对应 rag.online-embedding-timeout。多次请求、重试和后续重排可能使整轮耗时超过单次超时。独立运行 JAR 时如未配置，仍使用应用自身的 10 秒默认值。
