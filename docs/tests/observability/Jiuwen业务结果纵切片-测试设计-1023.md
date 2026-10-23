# Jiuwen 业务结果连续纵切片测试设计

依据 79 消费合同 §13.12、原 Task5–8。以下测试是原五案子门，不增加正式94分母。

- VSL-01：受信 capture 的真实余额结果经唯一根冻结为精确 snake_case wire，保留合法0、DEMO和TOOL_STATUS；普通metadata/回答不能产生对象，根1.0取消不携带新对象。
- VSL-02：冻结快照JSON往返、Outbox关闭重开后，原eventId/sequence和完整业务对象不变；重投不重新计算summary或重跑工具；16/24KiB/64KiB门与receipt白名单拒绝非法输入。
- VSL-03：A1按照同一操作的实际attempt关系汇总；保留失败尝试但成功真实重试可以最终COMPLETED；不同操作结果为MIXED，数组乱序不改结果。
- VSL-04：根接纳只消费受信capture/profile候选。required失败进入原query/stream和Deferred失败路径；optional、已证恢复、业务取消、等待、运行取消遵守原优先级；坏MAC/缺扩展只缺源，隔离无假原因。
- VSL-05：复合身份授权下从可靠Fact回读API对象及状态/原因；未知版本缺源、旧样本未收到，不解析回答。另一个系统或producer的同sid事实不串入。
- VSL-06：现有Replay与详情可见DEMO、码来源、确认及各操作；业务取消与本轮终态并列、MIXED与部分缺源明确；无值不填0，真实0可见。
- VSL-07：自有运行环境真实工具→服务对验签A2A→原根Outbox→真实HTTP Inbox/Fact→授权API/原Replay，同一冻结身份对账。负控覆盖坏MAC/缺扩展、重复/冲突、UNKNOWN零新增及采样/OTel关闭。真实模型和原手机UI证据按正式案各自记账。

先RED再GREEN；相关模块在末次修改后各做一次fresh完整回归。服务、DB和密钥以本轮隔离运行资源为准，原始证据放tmp/test/jiuwen-business-result-20261023。

## 返修增补（1024）

本节登记纵切片主体贯通后的三条返修，均归属既有VSL子门，**不新增编号、不扩94分母**：

- **VSL-04 子门补强（快照恢复保留缺源原因）**：受信batch快照 snapshot→restore→resolution 后，`WAITING_SOURCE` 的原因必须逐字保留（如 `SIGNATURE_INVALID` 不得退化为通用原因）。RED 已固化：`VerifiedBusinessResultAggregationTest.unavailableReasonSurvivesTrustedBatchSnapshotRestoreAndResolution`。
- **VSL-04 子门补强（本地失败候选保留）**：缺 remote member 时，同请求独立受信本地失败候选（含 required 操作失败投影）不得被丢弃；`NO_EXTENSION` 等待原因与本地操作投影并存。RED 已固化：`BusinessResultFailurePolicyTest.missingRemoteMemberDoesNotDiscardAnIndependentTrustedLocalFailure`。
- **VSL-07 子门补强（坏 MAC 真实传输腿）**：坏 MAC 用例证据必须满足"故障代理真实转发了 A2A 认证头、真实叶子真实执行了验签并拒绝"；代理漏转认证头导致叶子 404 的记录**不算坏 MAC 用例**（未发生 MAC 篡改）。修复代理转发后重跑，通过前该腿不签。
