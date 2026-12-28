# IF17 · Dify 图执行适配候选

本模块默认关闭，未在包入口、扫描任务、队列或发送器注册。它只负责已授权运行的读取和两个请求体的准备。对接依据为设计 78 第 77–91 行。运行状态、总步数、执行行、原生调用和尝试序号分别取证。

## 唯一写者的调用位置

在宿主已授权的运行处理分支中，按完整 Scope 和运行 ID 取历史发布目录项。先取得本次发布所对应的稳定 graph_id 和精确版本的发布图，调用 Publication.from_graph。传入的是发布时封存的图对象或其 JSON，必须与 workflow_runs.graph 采用相同表示。检查的是按键排序、紧凑 UTF-8 JSON 的 SHA-256，不能用平台定义 hash 或最新发布地址代替。相同内容的不同发布可以共享 revision，各运行仍传真实版本。无权读取目录或无精确记录时传 None。不新增 workflows 表读权。

以下调用仅说明宿主进程内接口。示例中的授权、受理簿和写者由接入方提供，未随模块启动。

```python
from dify_obs_exporter.graph_facts import Publication, Prior
from dify_obs_exporter.graph_reader import read_graph

facts = read_graph(gateway, scope, run_id, authorize=authorize,
                   publication=approved_release, enabled=graph_enabled)
if facts.definition_json is not None:
    submitted = facts.topology_request(scope, authorize)
    # 已有写者提交 submitted，保留原请求和该请求的同步回执 receipt。
    # previous 取同系统、同运行已确认的合并原请求。仅确认从未绑定时传 Prior.ABSENT。
    body = facts.run_request(scope, authorize, submitted, receipt, previous=previous)
    # 已有写者复查授权、租约和受理状态后提交 body。
```

- 读取使用独占空闲的 autocommit PgGateway。入口需要显式 enabled=True。宿主的 authorize(scope, run_id, purpose) 要根据受控主体、租约与完整域返回布尔值，purpose 分为 executions 和 definition。只读事务采用已有 feedback_audit 的 REPEATABLE READ、READ ONLY、强制回滚方式，先核现有角色检查，再取列和同一运行的两组数据。禁止复用忙连接。不同于 007 的消息准入，不调用或改写成功回答门槛。
- tenant、app、release、run_id 采用 CE 原生 UUID，release 对应 workflow_id。scope.definition_version 是实际发布版本。UTC 由 pg_reader 准入保证。运行需有结束时间、非负整数 total_steps 和真实节点终行。Dify CE 1.17.1 固定的 Graphon 0.7.0 定义四个运行终态 succeeded、partial-succeeded、failed、stopped。节点接受 succeeded、failed、exception、stopped，节点状态留在进程内诊断。缺前驱时不推导业务边。已声明的容器进出、回跳和同一节点的重复执行可能带有非业务前驱，保留各 executionId 并把无法证明的前驱置空。其余未声明节点或前驱仍拒绝绑定。缺图、缺定义读权或缺发布件只返执行事实和 gaps，禁止生成图请求。查权异常、范围不符、快照冲突或关键字段缺失时停止。
- 每次只取一条指定运行，节点物理行默认最多 4096，可显式调整到 1–10000。多取一行检出溢出，不截断。按执行 ID 去重，重复冲突拒绝。同一节点的不同执行 ID 均保留。仅在拓扑请求的独立字段发出固定类型，标题和配置留在来源端。条件句柄缺失或重复、端点不在定义中、定义超出现有 8192 字符限制时停止。不得从节点先后、静态图、父子 Span 或总步数推断执行边或完整性。
- 拓扑请求走既有 /api/v1/graph-topologies。必须核对原请求和回执的 revision、created、contentHash。TopologyReporter 的 skipped 结果没有这些字段，不能据以绑定。宿主必须保证同步回执归属、写者串行化和授权续存。既有 /api/v1/graph-runs 收 8 个字段，执行行仅 executionId、nodeId、predecessorNodeId、index。缺 definition、回执或历史确认时保留待核，不生成假成功，不推进任何游标。
- previous 必须来自权威合并记录，采用相同请求体和 UTC ISO 格式，不能传只含部分更新的上一次增量。相同运行的图、版本、摘要、结束时间与步数固定。重叠执行的节点和索引固定，允许空前驱补成已有声明的前驱。历史重放遗漏的行由平台保留，不允许用旧载荷覆盖受理簿。超时或结果未知时先查账。未提供受理簿和独占写者的环境保持关闭。
- 只读事实并不产生 Trace。GraphRunView 另需系统范围内已核验的 Trace 到 runId 关联。图模块不写入原生状态或尝试号，不添加 Span，不替代 IF15 用量、会话、呈现或反馈。既有计量 Delivery 和 dispatch 不提供图投递保证。

## 验证与回退

在导出器根目录运行 `python -B -m unittest discover -s tests -v`。test_graph_reader 复用 D1 同结构 SQLite 副本执行读取 SQL，测试接线代替 PostgreSQL 角色与事务驱动。正式接线前仍需 M3 核只读角色、实际列、发布图同表示及唯一写者，M11 核真实授权和历史读回。关闭调用后保留既有绑定和受理记录，不清表、不回拨游标。独立模块尚无自动调用，撤回候选可回到接入前基线。
