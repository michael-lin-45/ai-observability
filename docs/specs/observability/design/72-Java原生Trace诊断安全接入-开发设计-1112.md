# 72 附属专项：Java 原生 Trace 诊断安全接入

2026-11-12；Agent-2。本文是既有72平台接入的附属协议，不占用新的主设计号84。

## 目标与状态

原共享机器令牌只授普通遥测，不能赋予Java原生诊断字段来源身份。本专项提供默认关闭的专属来源接线：受控服务器准入记录＋不同的专属凭据→opaque请求上下文→原双根JSON/PB接收→归一化raw与同次DTO ordinal→解析／持久前live复核。

源码候选基线1aaaec789fedc17f142d08ebb9243bfc5da7945e；源码接收commit以具名接收回执为准。92d4私有Servlet/JDBC-H2组件已由主线按范围接收；不代表本功能已启用于运行平台。真实凭据／部署artifact准入、网络HTTP、Spring整链、JPA、完整Query/UI、原生银行与正式门均NOT_RUN。

## 配置与服务器来源

开关obs.native-diagnostics.enabled缺省false。关闭时不读来源文件／registry、不建立专属上下文；共享OBS_INGEST_TOKEN行为不变。开启需OBS_NATIVE_DIAGNOSTIC_SOURCE_FILE（受控服务器文件，最多64KiB）与OBS_NATIVE_DIAGNOSTIC_TOKEN（UTF8 32至256字节）；专属令牌不得等于OBS_INGEST_TOKEN，不把真实值写本文件或日志。

文件严格检测重复JSON字段，root仅含sources且数组恰好一项。记录字段为credentialRef、system、producer、service、profile、scope、version、approvedArtifactSha256、admittedArtifactSha256、admissionRef、launcherRef、deploymentRef、instanceOwner、validFrom、validUntil。两个artifact摘要必须相同、引用及有效期合法；这些配置引用和自填SHA不独立证明真实launcher/PID或远程进程身份，真实启用仍需受控冻结装载原件。

loader核obs_system ACTIVE、producer实际映射到该system、service在注册系统中唯一。现行mapping_profile仍openjiuwen-v1；java-native-diagnostic-v1仅本专项诊断策略，不改变原固定62 Python键及共享语义profile。服务器记录是启动时快照；提供受控revoke／close／expiry能力，未新增管理API、热重载或真实外部issuer接线。

## 同次请求传递与撤权

同一个IngestTokenFilter只在POST /v1/traces、/api/v1/traces识别专属token。共享token分支不mint DIAG，专属token不授权metrics/logs/session等路径。既有IngestServicePrincipal的系统域只取服务器唯一source，不取body。

RequestContext构造器私有；由真实专属认证mint，显式request attribute传入两个控制器、PB decoder和NormalizedOtlpIngest。归一化后deep-copy raw并同次生成DTO，绑定resource/scope/span ordinal及Span／scope对象身份；不使用新ThreadLocal、body自报authority、后补Map或布尔认证。filter finally清request属性、释放该handle并恢复原SecurityContext；释放单次请求不撤另一请求的credential。过期／撤权／释放在投影和persist前再检，不能保留已失效诊断键。

## 字段与真值边界

仅保留既定10个openjiuwen诊断键，复用形状校验、PII遮罩、存储UTF16长度4096和child64上限，超限整键拒绝，meta_data仍拒。resource与Span上的system_key/system.key、producer.id及service.name冲突均拒诊断增强；scope/name/version精确匹配，缺值和空值不互补，runtime-info不回填wire。

诊断UUID／invoke ID／本地时间／elapsed／状态仅为诊断属性，不替代OTel IDs、parent、clock、duration、业务终态、Root/epoch或原生指标。使用既有spans.attributes，不加表列、不加UI badge，不改变MetricQueryPort和WAITING状态。

## 源码、保留dirty与验证

14个生产源为7处现有接线＋7个新增类，必要JUnit源仅测新接缝。HEAD候选与working合成后像分别准备；Parser当前Reasoning原像及其patch另存SHA/hunk，合成后像保留原ProcessProducer差额，不接管或丢弃。00现有dirty也按前像合成，禁止整文件覆盖其它修改。

私有92d4：fresh javac/JVM0，9定向组28断言，6份H2，通过actual filter/控制器/decoder/normalizer/parser和JDBC spans子schema桥；MockServlet与合成专属token／registry不是网络安全链或真实来源认证。必要便携JUnit方法的HEAD／保dirty两view分别fresh编译并直接JVM调用，均0；各自9组28条件，不合计为18组56案，未称JUnit Engine/Maven运行。原149旧矩阵按适用范围复用，不重跑或拼成本批整案。

## 停止点和后续

见[专项用例](../../../tests/observability/Java原生Trace诊断安全接入-测试方案与用例-1112.md)。共享源码／00单写由主线具名票控制；源码接收不触发本案开关、重建现役或真实凭据使用。实际启用前需固定完整制品与受控source记录、独立HTTP/撤权/原生验证票；缺来源保持WAITING_SOURCE，不以本次组件结果补全D73/D89/D97或OBS-4SIG。
