# Jiuwen业务结果生产装配补齐（1025）

## 范围与发现

承接1024总方案§5.6的消费五案。静态核查确认Runtime的A2A自动配置只消费可选传输器，未提供生产部署创建路径；既有签名与恢复测试不能证明当前六SUT已启用签名。Core、wire合同、唯一根结算、Outbox、ACL均不改。本包不自动关闭94行。

## 详细实现

在Runtime app增加框架中立的业务扩展部署装配，自动配置默认关闭。开关`openjiuwen.service.a2a.business-result.enabled`显式为true才加载；部署文件由`deployment-file`指定本机受控文件（最大64KiB），不接收HTTP/metadata配置。文件仅含schema_version=1、system_key、local_service、service_pairs和outgoing_peers。每个服务对含caller/source/active_key_id/keys；keys映射keyId到环境变量名，不存密钥。环境变量仅从系统环境来源读取，32字节以上Base64密钥，不复用ingest token；错误诊断不回显正文、路径或密钥。部署提供相关服务对的轮换重叠key集合；旧吊销逻辑沿用原registry。

启用即创建原BusinessResultKeyRegistry、LinkVerifier及TaskTransport；`sender-enabled=true`另建RemoteTransport。每个出站agent必须在文件中登记其source，且存在local_service至source的服务对；未登记不回退无签名发送。文件字段、服务对重复、身份不匹配、缺失/弱key、超容量均启动失败。关闭时不读取文件、不创建扩展bean，既有1.0/1.1兼容不收紧。身份只来自部署；协议身份与平台system_key解析仍分层。不得静默混合其他配置的registry/verifier。

银行root的受信capture工厂已在intent模块POM依赖，需实启动核其生效；三叶子继续既有生产单参rail，不另建全局capture。五叶子POM显式依赖现有agentcore-ext以冻结已有受信工厂和OTel装配，不再由启动器临时替换fat jar依赖。Runtime只是接线到既有四承载/持久化协议，不增加Core依赖。新Runtime提交后重新clean冻结六SUT，旧冻结保留作历史。

启动器 scripts/observability/start-jiuwen-consumer-native.py 要求显式manifest/closure/data/vault路径，核六包完整身份、内外SHA、干净源提交、实际Runtime库及ext唯一性，再直接java -jar；不开第二套classpath。五对独立HMAC随机key只在本轮gitignore私有目录及子进程环境；模型/token沿用权威本地来源，不进命令行。根开P161 input-turn和唯一Outbox，五叶子明确关闭；共享平台9090/8765和历史库不重建。失败只回收本次启动的进程。模型固定后不混算，mock仅作reranker并明确标注。

## 测试设计与用例

| 编号 | 输入与操作 | 可验证断言 |
|---|---|---|
| DEP-01 | 默认关闭且文件不存在 | Context启动，无传输器/注册表，无文件读取 |
| DEP-02 | 两个独立Context、受控服务对与环境key、sender/receiver | 生产自动配置创建原组件，真实请求签名→Task绑定→响应验签成功 |
| DEP-03 | 缺文件/缺key/弱key/坏Base64/未知字段/重复服务对 | 启动失败，诊断不含秘密或文件正文 |
| DEP-04 | 发送agent未登记或peer无对应服务对 | 启动或prepare拒绝，不无签名降级 |
| DEP-05 | 系统/来源替换、错key、两Context不同配置 | 验证拒绝；无静态共享状态，旧Task行为不改 |
| DEP-06 | 系统环境无key、只在普通配置属性伪造同名key | 启动拒绝，不能由HTTP或普通配置替代环境来源 |
| DEP-07 | 自动配置imports与实际六SUT启动 | 注册组件实际被A2AAutoConfiguration消费；leaf不建根Outbox；root有capture，原UI结果进入既有结算 |

DEP-01..06先RED/GREEN及已有签名/四承载回归；DEP-07才是原生准出。六SUT从最终提交和私有仓构建，记录内外SHA。无真模/原UI/Fact/API/Replay证据不得签五业务案。服务启停核进程来源，保留共享库。

## 处理跟踪

- 1025：生产部署缺口已确认；方案/测试先落盘，本包开始DEP-01..06。未更改94状态。
- 首轮59项绿色后独立审核发现两项P1：同类型Primary组件混配，以及sender布尔yes/on/1解释分歧。新增真实Context负控，均先RED；修为自有qualified组件加启动唯一性核验、严格小写true/false。61项定向GREEN，源码runtime872a192d；旧2d7704a9的全量842例（22 skip）只作前阶段证据，最终fresh另记，不偷换。
- 1026原生实连：最终Runtime844例/22 skip/135新XML/exit0；六包重冻，真实原UI余额已到SENT/平台AVAILABLE/API/Replay同显DEMO和TOOL_STATUS。首次启动配方漏了独立projection-enabled开关，保留失败，补开关后真实复验通过。停已登记余额叶子时，可信对象已含a2a_delegate/REMOTE_UNAVAILABLE/REMOTE_ERROR_CODE，根却TURN_COMPLETED且UI COMPLETE。根因是默认部署profile只登记三个本地工具，旧纵切片夹具把真实委托工具名写成query_balance而掩盖缺口。本包按已审required远端失败合同补部署profile中a2a_delegate的失败要求，不把它加入工具成功/receipt白名单；修正原HTTP夹具并先RED。该原生故障仍FAIL，不预签EVT06/SCT04。
