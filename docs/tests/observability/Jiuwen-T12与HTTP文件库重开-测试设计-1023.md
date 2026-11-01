# Jiuwen T12 与 HTTP 文件库重开测试设计

依据 Task5 恢复设计 §17。用户已授权施工；这不是正式 94 新分母。

## HTTP/H2

- H01：启动完整后端，随机监听、本轮 token、本轮独有文件库，真实 HTTP 接收余额金样本，检查 Inbox/Fact/会话身份及 canonical 对象。
- H02：关闭所有应用资源，第二上下文重开同一个文件，原 Fact 内容和数量不变；同 ID 数值等价重复接受、不新写，异内容 HTTP 409 且原文不变。
- H03：坏 token 401、未登记 owner 拒绝，均不得新增事实/UNKNOWN。测试不触碰共享 H2、外部 Redis、默认管理员凭据。

## T12 RED/GREEN

- D01：Deferred 只在仲裁接受后调用原 durable writer，原请求得到 eventId/sequence；持久失败可重试同一冻结结果，不双写。
- D02：部署工厂从已治理快照恢复原 turn；进程对象全部丢弃后重试得到相同 eventId/envelope，ACK 丢失不重跑工具。
- D03：快照未知字段/坏版本/跨 producer/session 拒绝，JSON/toString/equals 无 server-only 槽内容。
- D04：冻结前崩溃不得自动重跑；冻结后 append 前、append 后 ACK 丢失、回执后 COMPLETED 前、COMPLETED 后删除前，分别重建恢复器，Agent 次数仍为一、Outbox 仍为一。
- D05：无回执、错回执、旧 owner、stream abort、父 Task final，不得越过结算持久门删除唯一依据；旧不支持边界保持原行为但不签 T12。

先定向 RED/GREEN，末次使用默认 fresh 输出目录跑相关回归。日志需实际退出码和本轮 XML，不能把旧 XML 或 mock Controller 当真实 HTTP 证据。
