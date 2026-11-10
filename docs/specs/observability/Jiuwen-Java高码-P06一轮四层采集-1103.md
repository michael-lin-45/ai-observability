# P06 一次四层采集（1103）

状态：一次余额轮的原件已经落到四层。这不是五轮候选，也不改正式账本。

## 1. 上一轮 span 为 0 的原因

余额 fat jar 自身不含 `openjiuwen.service.otel` 的自动配置。该配置在 `agent-service-adapters-agentcore-ext` 0.1.2。只给 fat jar 传 endpoint 时，导出器不会接到 14318。

补上 ext 之后，SDK 用 HTTP 向 14318 导出，但 tap 在解析属性时抛出 `NoClassDefFoundError: OtlpTraceTap$1`。台账写在解析之后，所以文件没有生成，SDK 请求超时。冻结目录里的 tap 类当时只有外层 class，缺匿名内部类。

## 2. 本次运行

运行目录 `tmp/test/jiuwen-task6/p06-own-0f11ae0-d`。仍使用冻结目录 `freeze/p06-own-0f11ae0`，并补上 `OtlpTraceTap$1.class` 和四份 0.1.2 ext。协议显式为 http，endpoint 为 `http://127.0.0.1:14318`。查询返回后等待 45 秒再停进程。

| 层 | 结果 |
| --- | --- |
| 余额查询 | HTTP 200 |
| export 台账 | 7935 字节，4 个 span 对象，0 个 parseError |
| collector 台账 | 10900 字节，含 spanId |
| ingest 台账 | 7941 字节，4 个 span 对象，0 个 parseError |
| 自有 H2 spans | COUNT 为 4 |

ext 的 SHA256：

| jar | SHA256 |
| --- | --- |
| agent-service-adapters-agentcore-ext-0.1.2 | `02446276AD54D27AB682EE43FFBBC5C0BAFC6E255EEF25DC38FE61CEB4FB95B3` |
| agent-service-spec-ext-0.1.2 | `26B10F6CF428D96B8675B50595D05479E66D585B0490A86BC93DFF1AFF2D114A` |
| agent-core-ext-tool-guardrail-0.1.2 | `336A1488A44AD216DE84CD0C81762B2B66D88ED29EE19EF0A839C00518C94285` |
| agent-core-ext-intent-suite-0.1.2 | `79C55E63D8E4BD6984881BFFD56B71AC41628DA2558F97ECB5F33F54EA6C10C6` |

模型用的是既有确定性 fixture，reranker 用的是上游 mock。没有使用真实模型密钥。19090、18201、14318、19319、18099、19299、16379 在结束后没有监听。

## 3. 边界

这是一轮余额只读查询，不是历史五轮，也不能和 25 条或 18 条原件拼成候选。原 GenAI owner、正式账本和 AGT-020 都没有变化。
