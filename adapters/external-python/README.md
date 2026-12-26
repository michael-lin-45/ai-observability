
# IF15 外部 Python 最小确认客户端

适用范围为冻结 r2 的 M1 隔离档。在一个已经登记的合成来源分区，用 JSON 或 Protobuf 向固定回环直连接收端或分生产者 Collector 入口发送 RUN-011、RUN-012 的 DELTA Token。当前每个事件一个点，每批最多 32 个点，每个分区连续位置范围 1–10000。默认关闭。

客户端使用 Python 3.12 标准库。把本目录加入调用者自身模块搜索路径后导入 `delivery`。同目录离线检查可执行：

```powershell
python -B -I -S -X utf8 ./test_delivery.py -v
```

## 接线与授权

1. 隔离启动器根据已授权登记生成精确 `Scope`。包含 tenant、system、app、producer、partition、opaque origin UUID、source epoch、lease epoch、独占平台实例 UUID、发送端口、读回端口、两个独立角色名和模型别名清单。应用到可信系统域的映射由登记方负责。使用空的新来源和一个私有目录。一个生产者只由本试验来源写入，一个来源和代次只启一个私有账本。已确认的旧位置或已有账本不得作为新试验迁移。
2. 授权提供方按当前登记与撤权状态返回精确的 `Grant(scope, writer_bearer, reader_session)`。发送方只用 writer Bearer，读方只用对应系统最小读权的 OBSSESSION 值。参数传 Cookie 的值部分，凭据从既有隔离授权路径获得，仅在进程内交接。提供方应在撤权后立即停止返回旧租约。客户端不会登录、刷新、降级或换用其他身份。外部实际调用使用默认 HTTP I/O。
3. 用 `Client(scope, private_dir, current_grant, enabled=True, create=True)` 首次创建，重启时同路径同 scope 用 `create=False`。私有目录应由启动器提前独占建好并设置权限，禁止其他进程写入。账号校验和路径检查在首次建账前完成。回环地址固定 127.0.0.1，路由仅 POST /v1/metrics 与 GET /api/v1/admin/m1/receipts。两个端口必须来自本批授权分配。HTTP 连接不读取代理环境配置，无重定向跟随。
4. 来源有能力稳定重读 `Point` 中的序位、平台 sequence 和版本、匿名请求 UUID、起止纳秒、方向、批准模型别名和非负整数 Token 后，调用下列入口。来源 position 与平台 sequence 分列。扫描高位 `scan` 是已准备项的最大位置。恢复/续拉逻辑必须考虑中间缺口，且按 `confirmed` 释放源记录。

```python
from delivery import Client, Point

client = Client(scope, private_dir, current_grant, enabled=True, create=first_open)
batch = (Point(position, sequence, version, opaque_request_uuid,
               start_ns, end_ns, "input", approved_model, value),)
events = client.prepare(batch, "json")  # 或 "proto"
before_send = client.snapshot()
summary = client.send(batch, "json")
after_transport = client.snapshot()
confirmed = client.reconcile()
after_readback = client.snapshot()
```

三个快照仅含技术键、状态、计数和摘要。实际调用将它们作为脱敏取证记录时，须留在本批授权根。不要记录 `Point`、鉴权对象、请求体、响应体、错误/警告原文或携带头的网络调试记录。

## 状态与接收行为

| 状态 | 行为 |
| --- | --- |
| PREPARED | 持久化固定批序、编码和发送字节摘要，尚未声明发送。进程重启可由外部可重读来源提供完全相同的批。已见旧收据时，首次发包前阻断。 |
| PENDING | 在唯一一次 POST 前，先以独立事务写入 IN_FLIGHT。HTTP 回包、无键、部分成功、零拒告警、超时和崩溃都保留待核。告警只留存在位和拒绝计数。 |
| CONFIRMED | 查询明确匹配域路由、producer、事件、点号、版本、序号和预期平台指纹。可接受 COMMITTED，或同回查历史中有匹配 COMMITTED 的同指纹同修订 DUPLICATE。按连续位置提交一次。后面的同文收据遇缺口暂存观察，越过前重新查询。 |
| QUARANTINED | 逐键 REJECTED 或 CONFLICT 持久隔离，后续来源位置不前移。保留作持有人审查，当前没有自动结清或更正路径。 |

授权回查发生在发送前历史检查以及发后核账。任何发后不确定性都先查账。原请求无自动重试、重投或自动修复。显式撤权或平台 401/403 后退役本地租约。撤权与本地发包、确认写入协调，已开始的 HTTP 请求由平台自身验权。重新授权也不能打开同一退役账本。

## 当前边界

- 平台返回规范化事实指纹。客户端分别保存独立重算的 r2 指纹、白名单点摘要与实际发送字节摘要。其他信号、非 DELTA、直方图、累计流、业务正文和通用属性都没有输入入口。本档 Token 值仅支持 0–9999999。改变目录、语义映射、接收配置或规范化算法须重新证实指纹后才能启用。
- r2 回查没有返回 tenant/app、来源分区、源代或租约代次。可信域由固定回环目标、system 参数、平台读权和登记共同确定。试验启动器必须锁定到本批 r2 实例，隔离生产者和读者，并确保不存在旧租约或并发代写。客户端拒绝账本绑定变化和发前已存在的事件回执。跨接收库、共享写者、租约交接、来源游标迁移及放宽部署均未放行。
- 本地清权信号来自当前授权提供方，平台读权由每次 GET 执行。两者与 SQLite 是不同事务。平台撤权在一次已授权读之后生效时，后续 GET 或授权提供方必须使它可见。若需要服务器签发租约、同一事务确认撤权及提交，当前回查合同缺少相应凭证。
- 本实现只接受隔离合成源可靠档的最小形态。需要实际读回后才能成立的 INT-TC-006 子项仍待独立联验。
