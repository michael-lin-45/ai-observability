# 139 显式 v2 候选与隔离原生测试方案

依据 119 T6、138 已批准 A 合同及 139 执行记录。只验新候选与无资金原生，不扩大为资金或正式案签收。

| 用例 | 正控与可失败判据 | 来源与证据 |
|---|---|---|
| 139-C01 | 旧配置无 v2，显式 v2 覆盖六角色；非法值、未知字段、realm/端点篡改、外部配置覆盖均拒绝 | durable deployment 工具测试，完整命令和真实 exit |
| 139-C02 | 六 fat JAR 的七类关键库与私仓同字节；spec-ext 独立归属；缺失、重复、旧字节在创建 release 前拒绝 | freezer 负控和真实内嵌哈希 |
| 139-B01 | 复用 138 完整合格 R/S：原 XML、源前后、exit、class/JAR 均匹配，不拼接旧失败 Full | qualification-summary、原 result/actual-exit、绑定记录 |
| 139-B02 | 当前依赖下 common、A1、六 SUT 分别 fresh 零 F/E，必需族非零，隐式 fixture 为 Git 原件 | 私有源码快照、POM、命令、XML、输出、缓存首尾 |
| 139-A01 | 未变平台/UI 复用须对应 136 原证书/源树/同字节制品；新候选完整真实复制且拒覆盖 | 新 manifest、role-lock、source-lock、output-attestation、部署锁、verify-only |
| 139-N01 | 启动前端点无冲突；新库不存在；从冻结目录启动；六 money 参数为 false；实际 JVM birth/class source 对应当前制品 | 预检、supervisor、OS 实际路径和类加载原件 |
| 139-N02 | 新库创建后暂停本轮自有后端，先确认 system/producer 缺失、事实为零，再登记六 alias 并启动；正常首次登录、改密码、重新认证 | H2 原命令/exit/元数据、私有配置版本、脱敏认证回执 |
| 139-N03 | 同 137 问题但全新 context/message，一次完整流；不能拿另一个 query 替代本流；过程帧存在，Root/Leaf 最终 COMPLETED、归档槽 CLOSED、完整业务内容可读、保留 128 KiB 边界；Work/ACK 原件对应同输入 | SSE 私有原件及 SHA、Task/GetTask、Redis journal 原件和安全投影 |
| 139-N04 | 本轮新来源 event_id/session_id 在 outbox 与 H2 持久事实精确对应，DEAD/400 判失败；不改旧 outbox、不伪造成功事件 | SQLite 只读、后端停服后的精确 SQL 原件 |
| 139-N05 | 结束核制品未变；只停止本轮记录的 PID/birth，自有资源离场，保留外部服务 | 命令 exit、控制回执、端点与进程终核 |

生产修复、证据补强、正式案净变化分栏报告。首轮 freezer 因 spec 前缀误把合法 spec-ext 算成重复，actual1、未生成候选；复现负控后修正所有者识别，不重跑未变银行生产构建。所有原失败保留。CPU/计费未知，耗时用当次实际墙钟记录。
