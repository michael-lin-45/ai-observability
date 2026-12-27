# Dify 本地指标导出器

APP-WP-007 的本地入口为 `Delivery` 与 `Loopback`。本轮只接收经服务端受理绑定的主答输入、输出 Token，分别对应 RUN-011、RUN-012。会话、反馈和辅助源不写平台。旧 `MessagePuller` 与 `RecordingPushGateway` 只作离线诊断。不要将旧 `DifySessionSink` 接入此流程。无身份的 `otlp_push.connect` 拒绝发送。

## 使用

在本仓保留 `adapters/dify-db-exporter` 和同级 `adapters/external-python/if15_wire.py` 的目录关系。导出器从固定路径核验 IF15 文件摘要后加载，不通过环境路径搜索该文件。离线核心使用 Python 3.11 及以上标准库，读 PG 时由宿主提供锁定驱动及只读连接。

下例中的注册信息、授权及凭证函数均由可信宿主注入。每个应用独占平台系统、生产者、写入凭证、只读会话及私有绝对目录。授权函数须核实当前租户、应用、发布定义、写者、目标端口及主体权限，失权时返回 False。应用受理查询必须按相同域和消息原生键精确匹配。禁止从请求正文、用户自报的标识或时间邻近关系推断归属。

```python
from dify_obs_exporter import Binding, Delivery, Loopback, PgGateway, Scope

scope = Scope(tenant_id, system_key, app_id, producer, partition, 1,
              workflow_id, definition_version)
delivery = Delivery(private_directory, scope, lease=lease_epoch,
                    models=("model-a",), capacity=20, create=first_start,
                    authorized=check_current_grant, usage_lookup=read_original_usage)
source = PgGateway(read_only_connection)

def lookup(scope, message_id):
    row = read_authorized_message_and_run(scope, message_id)
    accepted = acceptance_ledger.reconcile(row)
    return Binding(scope, **accepted, model=approved_model_alias(row))

page = delivery.scan(source, "messages", utc_start, utc_end, page_size=3,
                     lane="live", lookup=lookup, trust_updated=verified_update_clock)

# 在受控宿主显式启用本地回环写入。credentials 每次返回 (bearer, OBSSESSION)。
route = Loopback(scope, send_port, read_port, credentials=credentials, enabled=send_enabled)
outcome = delivery.tick(route)
state = delivery.snapshot()
```

### 032 本地来源校验候选

此候选仅供新私库验证。已验证扫描与手工入队使用独立的队列绑定，两者都拒绝打开旧版库。不要用旧生产者新建队列续写，也不要改写旧库的租约或水位。回退时停用候选，按原绑定和原授权恢复旧版私库。

受理簿须给出不可变的 `call_id` 和 `attempt_id`（规范 UUID）、版本及独立留存的 `usage_sha256`。宿主函数 `read_original_usage(scope, message_id, version)` 只读该版本唯一的封存记录，返回内部类型 `dify_obs_exporter.source.UsageReceipt`。多次调用归属不唯一时停止该页。摘要覆盖插件处理前原始 usage 对象的 UTF-8 字节。禁止根据数据库列、插件输出、调用方自报或总量反推原报文。来源真实性与绑定不可变性由可信宿主保证，导出器不能检出两路记录同时被篡改。

暂不可查时返回 `None` 或抛错，整页回滚。已证实无来源时返回 `UsageReceipt(binding, "missing", b"")`。只有 `pre_plugin` 来源且原字段与消息列逐方向整数相符才可投递，零也须独立证明。`measured_zero` 单独无效。缺侧、补算、冲突方向隔离，不以另一方向或合计补齐。已隔离的键不能通过后补回执原地改写。未配置来源读取器时，消息扫描直接拒绝。

- 默认不创建网关。仅显式传入 `enabled=True` 才能建立回环路由。分别向本机受控端口提交 OTLP JSON 和查询 M1 收据。凭证、源正文、节点输入输出及原始响应不进本地库。
- `create=True` 只用于新写者首次建库。重启须用原目录、原域和 `create=False`。交接先调用 `delivery.handover(更高代次)`，再用新租约重开。仅支持初始源代次 1。M1 序号按写者唯一，禁止同写者新建库重置序号、增加分区或更换源代次。没有已获批的跨库序号交接流程。
- `scan` 一次一页，重复调用至空页 `done=True`。分页窗口是带时区的 UTC 起止时刻，续页固定首次上界，按时间和 UUID 排序。按表和 live/history 分开保存游标。队列容量按点计，双向默认占两点。每条流首次扫描后固定方向，续页或重开时改变方向将拒绝推进。仅在来源明确允许单方向时选择 `directions=("input",)` 或 `("output",)`。容量不足的 `full=True` 必须先排空可交付项。缺值隔离，缺少明确测得零证据的哨兵零同样隔离。
- 仅在来源可证明更新时间语义时开启 `trust_updated`。否则按创建时间回扫，调用方须重叠窗口并用 `lane="history"` 全量复扫可保留区间，比对空页返回的 16 组 `shards`。已归档、未保留、未复扫的区间均未核实。四表准入以 D1 实测字段为基线，实际 PG 版本、权限、UTC 墙钟和发布定义另核。
- `tick` 单次最多发一个点。宿主按 `resume_at` 调度，不要另加发送重试。仅匹配的提交或有原提交支持的同文重复可推进 `confirmed`。未知、暂存或失确认先用 `reconcile(route)` 查原键。拒绝、冲突、耗尽和缺值保留原位待核，禁止跳过。401/403 停用租约。生产调度使用真实时钟，`now` 只供故障测试。
- `feedback_snapshot(source, utc_start, utc_end, presented=..., expected_versions=..., trust_updated=True)` 通过 `delivery` 调用，每次从头只读完整窗口。可信呈现清单按消息 UUID 映射会话 UUID，独立审核过的反馈清单按反馈 UUID 映射带时区的更新时间。SQL 只比较非空相同用户，用户标识不出库。缺清单、缺版本或版本不齐只返明细，不计算覆盖率。此结果只供本地核对，无远程反馈发布。035 由应用私有宿主 `Acceptance._feedback_snapshot` 先核对独立来源的域、发布、呈现、时间窗、全量完成状态与当前水位。底层助手无法从空映射还原来源状态，禁止将缺源转换为空映射。分页结果类型异常即拒绝，版本时钟缺失或不可信时即使空页也不计算覆盖率。
- 035 独立只读核账供已授权的进程内宿主调用 `dify_obs_exporter.feedback_audit._audit_feedback(delivery, gateway, host, start, end)`。传入独占空闲的 autocommit PgGateway 和同域受理簿。它在同一只读可重复读事务内核对原分页结果与从已呈现回答反查的当前评价，退出回滚。后者不使用反馈时间游标。每批最多 250 个回答，核对主体、会话、发布、成功终态、评价 ID、版本及值。无权、父项不齐、同答多条当前评价、取数中断或呈现变动即拒绝。
  start 和 end 仅限定原始分页扫描。独立反查覆盖当前受理簿的整域已核呈现集合，适用于单独隔离核对。窄窗外仍有效的评价可能引起 MISMATCH，应回查来源。MATCH 也只表示这次可见内容相同，两路都看不到的历史变更无法恢复。结果一律保留 WAITING_SOURCE，不生成完整水位或审核凭据，不写点、不撤回旧事实。禁止把它当作 read_review 或 current_watermark。

## 开发自测

在本目录执行以下任一命令。测试使用私有临时目录、SQLite 四表副本及可控传输故障，不依赖外部网络。真实 PG、平台冷读、授权页面和云端业务需独立复核。

```powershell
python -B -m unittest discover -s tests -v
py -3.14 -B -m pytest --import-mode=importlib -p no:cacheprovider -q tests
```

分页、字段准入、隔离、旧反馈改评见 `tests/test_reliable_source.py`。停机、失确认、换租约、重试和混合状态见 `tests/test_dispatch.py`。

## 007 只读来源与宿主接线

批次 20261227-011031-04 仅在本机复核来源适配。用量走 M1，受理后的会话、呈现和反馈走应用 81A 队列，各自保持单写者。不要同时启用旧投影或将反馈快照当作发布入口。

- 由宿主持有专用 PostgreSQL 连接并管理只读事务、超时和退出回滚。每次通过 `PgGateway.read_page` 或下述精确查询读取前，核实专用登录角色、当前及默认只读、UTC、PG15、角色权限和 public 表范围。常规演示库的全表只读账号不适用。源侧仍有 TEMP 权限，四表可读也不等于列已脱敏。禁止输出参数、连接串和原始记录。
- 在受理簿的精确消息查找中，由服务端先核域、登录主体与原生 EndUser 的对应关系。调用 `pg_reader.terminal(gateway, scope, message_id, end_user_id, completed_us)` 后交受理簿 `reconcile`。只接收同发布、同用户的正常 API 消息和成功结束的运行。宿主要独立提供回答完成时刻，不能用运行结束或采集时刻代填。消息或评价缺父记录时整页停止。节点明细仅覆盖已关联运行的节点。
- 应用通过 `pg_reader.verify_feedback(gateway, scope, domain, row, resolve_end_user=resolver, trust_updated=verified)` 复查原生身份、消息、会话、版本和评价值。缺少更新时间证明时保持默认关闭。真实呈现、撤评与删除历史不能由当前快照推断。
- 只读预检只确认元数据、配置和查询返回结构。自动标题关闭仍可能发生检索、向量化、重排及主答模型调用。未接入可信宿主、未核出站权限时不得启动实发。联测入口见 `test/split/test_joint_dify.py`，受控报告按批次查 87、88、89。

### 本地耗尽告警（默认关闭）

只有可信宿主显式向 `Delivery` 传入 `exhaustion_alerts` 接收器才启用。新耗尽记录提交后处理该键，重新打开队列时扫描持久耗尽记录。没有后台线程、默认接收地址或外部通知。接收器须在本机有界返回，按键幂等持久收件，不能接触用量写权限。超时由注入方限定。调用期间不持有队列事务。

接收器的 `lookup(key)` 只有明确返回 `{"key": key, "status": "ABSENT"}` 才允许调用一次 `submit(notice)`。随后按键查账，包括提交返回异常时。成功凭据须含相同的 `key`、`status="FOUND"`、`body=notice.fingerprint` 和正整数 `receipt`。键绑定完整来源作用域、事件和版本，不随租约变化。当前耗尽为终态，未定义同键重新开启耗尽轮次。以上仅为进程内测试接线，不新增平台接口。

`exhaustion_results` 仅反映最近一批检查的键与收件号，收件号为 `None` 表示未核实。整批无法检查时该属性为 `None`，关闭或无记录时为空元组。异常不回滚已提交的业务状态。未核实项等待下一次获权重开时再查，告警收件不能推进业务确认、批准替代或更改封账。停用时以原配置重新打开队列，保留旧记录。
