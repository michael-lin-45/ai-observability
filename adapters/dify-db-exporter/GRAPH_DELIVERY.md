# Dify 图投递 · 宿主接入

配套应用已提供[单次投递命令、配置与查账恢复](GRAPH_EXPORT.md)。以下为底层客户端接口。

本模块按 IF17 和设计 78 在平台进程内显式调用。默认关闭，不启动线程、定时器或独立服务。应用只提供授信来源。原有计量、会话、反馈队列不投图，原成功回答准入不变。由宿主负责按系统只装配一个有租约的图写者，平台还须为该系统配置同一具名机器身份并启用图查账能力。实例锁只防同实例重入。

## 生产调用

宿主注入现有受控配置和连接。下列调用不依赖测试代码。不要从用户输入获取端口、凭据、授权结果、图内容或部署域。仅当平台和来源的准入都已完成后开启。

```python
from dify_obs_exporter import PgGateway, Scope
from dify_obs_exporter.graph_delivery import GraphDelivery

scope = Scope(tenant, system, app, producer, partition, 1, release, definition_version)
delivery = GraphDelivery(scope, PgGateway(idle_connection), source,
                         port=platform_loopback_port, credentials=read_writer_secret,
                         enabled=graph_enabled)
for run_id in source.pending():
    result = delivery.deliver(run_id)
    record_result(run_id, result)
    if result["outcome"] == "UNKNOWN":
        break
```

- source 为 M9 提供的同进程 GraphSource。两仓不互相静态导入。每个实例只接一个精确 Scope。多版本宿主先按受权来源分派到对应版本，不得将历史版本路由到当前版本。pending 仅是枚举入口，逐次重新校验 resolve(run_id) 返回的 tenant、system、app、release、definition_version、run_id、graph_id、snapshot_sha256 八个字符串。独立发布档摘要按 Publication.from_graph 算法，不能由运行快照自签。
- authorize(run_id, purpose) 分别核 executions 与 definition，只有严格 True 才允许。普通成功可取持久受理，部分成功、失败、停止和无受理的历史运行须由来源独立授权。source 异常或变更时禁止继续发送。idle_connection 为独占空闲的 autocommit PostgreSQL 连接，沿用 pg_reader 的专用角色、UTC 和四表准入。只读可重复读快照的约束和降级详见 [读取适配](GRAPH_ADAPTER.md)。无定义时可单独读取有权执行事实，但不能投图。
- read_writer_secret 是无参函数，仅返回该系统当前原始令牌，不带 Bearer 前缀。不得在参数文件、命令行、诊断或受理记录里保存明文。固定 HTTP 127.0.0.1，端口 1024–65535，沿用 Loopback 的 8 秒超时与 65536 字节响应上限，不重定向、不用代理或自动重试。超出本地请求或查回预算时停止，不能截断。
- record_result 为宿主受控交接点。若有 result["topology"]，保存其中原回执 revision、contentHash、created，及关联的系统、图、运行、版本和规范请求摘要。不得把这些记录、跳过标志或人读定义当成机器运行全账。无后台续投。启停、审计落盘和单写者调度由装配方负责。

## 状态与恢复

1. 机器 POST /api/v1/graph-runs/lookup 只发 systemKey 和 runId。仅 200 且严格 {"found":false} 允许首次路径。存在时必须返回 found=true 和完整 run，含 sourceStatus 与所有执行行。按 UTC 微秒、系统、图、版本、运行、摘要、总步数、原状态及逐键事实比对。已满足返回 UNCHANGED，不重复发布。重放允许增补旧空值及空前驱，不能丢历史行或改写已知值。
2. 需要增量时经 /api/v1/graph-topologies 取得本次同步回执，按定义 hash 校验，再核前像未变。拓扑请求的可选 difyNodeTypes 只包含固定类型和节点 ID，未知类型使用 other。平台在原归档定义之外保存类型，并在授权定义读口提供 nodeLabels。标签按归档节点顺序对同名类型编号。原定义、contentHash、revision 和运行绑定照旧。账本完全一致的重放跳过拓扑投递。
3. /api/v1/graph-runs 保留原生 sourceStatus。succeeded、partial-succeeded、failed、stopped 是运行事实，totalSteps 与执行行数独立。节点标题、输入输出和配置不发送。无授权尝试号及可证明前驱时只保留独立执行键。
4. 写后或运行应答丢失必须查回完整合并结果，一致才返回 COMMITTED。读取超时、缺字段、歧义、提交后撤权或未确认返回 UNKNOWN。初始权限失败、冲突、显式拒绝等抛 Closed 固定原因。任何失败均不自动重试。下一次显式调用先查权威账。拓扑应答丢失不提交运行，后续仅依赖平台同系统、同图、同摘要的幂等发布重新取得同步回执。
5. 关闭时停止新调用，保留未确认键、已有回执、历史事实和游标，不接管其他写者。旧平台不支持查账时保持关闭，不能退回猜测首次写入的路径。
