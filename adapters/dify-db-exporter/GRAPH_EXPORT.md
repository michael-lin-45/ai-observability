# Dify 工作流图投递命令

该命令在应用宿主一次执行一个已登记发布版本，默认关闭。它使用应用的只读授权来源和本包的正式图客户端。独立观测只用于采集，不改变 Dify 的回答、业务成功判定或反馈受理。

## 启用准备

1. 先按[运行写入与查账](../../docs/specs/observability/design/Dify运行写入与查账.md)备份平台库、登记系统并配置唯一图写者。核对已有具名写者和共享令牌的作用域。确认平台后端就绪，命令仅连接本机 127.0.0.1 的指定端口，禁止重定向。远端平台须由运维提供可信的本地安全通道。
2. 在应用专用的 Python 3.11 或以上环境安装本目录构建的包及 requirements.lock 中的 psycopg 驱动和兼容的 libpq。应用程序入口为配套 service-app-demo 仓的 `demo/credit-mall-dify/export_graph.py`。运行前核对两仓版本。不要将另一仓的源码复制到发布目录。
3. PostgreSQL 15 连接使用 UTC、默认只读的 `dify_insight_ro`，无高权限或附属角色，按需仅授予 public.workflow_runs 和 public.workflow_node_executions 的 SELECT。账户核验还允许既有 messages 和 message_feedbacks 的读权。图命令不需要写权限。
4. 管理员按应用的 GRAPH_SOURCE.md 登记发布时的原图摘要、域、执行权和定义权。成功链用同域受理簿。独立观测部分成功、失败或停止时，逐运行执行 observe 并允许核对 PostgreSQL 原生终态与结束时间。更新两仓投递组件前先升级平台后端。
5. 运维在专用目录放置配置、只读连接串和写者凭据。目录禁止无关用户写入。配置只允许运维变更，运行账户只读。凭据文件在 POSIX 仅允许运行账户访问，在 Windows 用 ACL 限定。每个系统的所有版本共用一个本机锁目录，仅运行账户可写。内核锁在进程退出时释放，保留锁文件。禁止多宿主同时调度同一系统。

## 单版配置

以下为独立观测的示例。按实替换五元组、端口、写者和所有路径。配置和文件使用绝对路径，禁止链接。凭据各占一个单行文件，令牌只含原值，不含 Bearer 前缀。

```json
{
  "enabled": true,
  "scope": {
    "tenant": "11111111-1111-4111-8111-111111111111",
    "system": "dify-target",
    "app": "22222222-2222-4222-8222-222222222222",
    "release": "33333333-3333-4333-8333-333333333333",
    "definition_version": "v1"
  },
  "catalog": "/srv/dify/graph/catalog",
  "lock_dir": "/srv/dify/graph/locks",
  "writer": "dify-writer",
  "port": 9090,
  "token_file": "/srv/dify/private/writer",
  "pg_dsn_file": "/srv/dify/private/reader",
  "allow_observed": true
}
```

受理簿方式同时增加 `journal` 和 `key_file`。前者是原 acceptance.sqlite3 所在绝对目录，后者保存原主机密钥的精确字节，不追加换行。启用信号的受理簿还要指定原 `signal_producer`。只用受理簿时将 `allow_observed` 设为 false。

## 执行和恢复

在应用 demo/credit-mall-dify 下用专用解释器运行。首次先指定管理员已核准的运行进行核对，批量模式按版本扫描可见运行。调度器仅在上一次进程退出后发起下一次。

```sh
python export_graph.py --config "$CONFIG" --run "$RUN"
python export_graph.py --config "$CONFIG" --pending
```

- 退出 0 时核对计数。COMMITTED 表示提交后逐键查账一致，UNCHANGED 表示已存在且一致。全零说明没有获得可投递项，不能作为运行已送达的证明。
- 退出 3 表示 UNKNOWN，本轮停止。先查平台就绪、授权和网络，禁止自动重发。按原域与运行键显式复核，命令会先查原账。若批量处理时不清楚中止位置，先由管理员按目录与原账逐项核对。
- 退出 2 表示配置、授权、来源、冲突或命令错误。保留原账与最初失败记录，检查配置、发布版本、只读角色和写者绑定。前面已完成的运行不会回滚。禁止换键覆盖冲突。
- 停用时先停调度并等待在途退出，再关闭 enabled、撤销来源授权和写者权限。保留目录、受理簿及平台历史。撤除机器绑定前先检查共享写者是否会重新获得写权。库回退按平台备份恢复流程执行。
