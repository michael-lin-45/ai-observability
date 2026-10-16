# Jiuwen 身份规范化与持久隔离验证（1011）

## 当前结果与边界

按72 N.30.4和identity-normalization-1011施工；定向默认fresh target-20261011-153424 **39/39、0F/0E/0skip、BUILD SUCCESS、1:52、exit0**。后端无排除默认fresh全量target-20261011-153648 **1120/1120、200 XML、0F/0E/0skip、BUILD SUCCESS、8:09、exit0**，实编394主源/199测试源，未用固定目录或定向结果代全量。较前包1091增加29例（HTTP8→18加10，新增组件19），XML199→200。

正式仍 **82 PASS / 123 NOT_RUN / 24 BLOCKED**，229不增号。OJ-IDENT-03/04的缺代码已实补，但尚缺原生应用兼容与整案核对，不提前提升；NOT_RUN不等于还没有任何子证据。147未签仍LOCAL94、LOCAL_DEPENDENCY13、PHASE2 22、EXTERNAL18。

本轮只在dev-jiuwen工作区开发及专用内存H2测试，HEAD260849669eae6e2c9734bcab8b396291cc9b0304；不启停/部署共享9090/8765，不改恢复历史库/账号，不升级Jiuwen SDK，不提交推送。原生Python/Java及真实前端本包未重跑；本报告不签生产DB、Collector、Finance/Studio或最终冻结独立整包审核。

## 实现与合同

- 两个既有机器入口先接raw JsonNode，object根与已知DTO字段形状预检通过后才规范化；临时预检DTO丢弃，raw保留未知AnyValue/未来字段，不以丢字段DTO重建证据。规范化后再转既有DTO交原parser。形状错误固定400/INVALID_OTLP_PAYLOAD，SQL/internal错误不被捕成400。
- OpenJiuwenSessionAliasResolver比较resource/scope/item和同名重复候选。仅认schema确定alias，同值trim、空忽略、非文本/不同非空值拒收；canonical session.id和来源provenance不冒认认证。旧openjiuwen.session_id只保原兼容值，不新增治理关联。
- 实际物理profile仍只有openjiuwen-v1；明确支持Python高码与Java当前组合，Java HTTP会话alias必须显式oj-java-develop/java，不仅自报schema。未声明OTLP保legacy，非Jiuwen未声明观察不会只因openjiuwen baggage被重新解释；不虚造Finance/Studio profile。
- observation_identity_quarantine独立持久保存可信登记system/producer、原因、schema及完整受治理单条resource/scope/item结构。按系统/producer/signal/raw内容SHA幂等，不跨系统折叠。未知producer不升级可信归属；声明不是认证。
- raw结构递归掩码，秘密键含标准qualified authorization/header及API-key/client_secret限定后缀；DROP/UNCLASSIFIED沿真实profile移除值，不能以完整证据绕治理。三声明元数据列只存确定枚举或UNSUPPORTED，原声明仅留受治理JSON；SHA摘要不是匿名化或业务event ID。不存HTTP认证头，不新增公开读取端点。
- 单条隔离证据默认1MiB，超限413且不截尾；隔离SQL失败5xx不可ACK丢弃，恢复后可重投。正常sibling继续。隔离持久化在ACK前完成，但不把OTLP改成可靠业务事实协议。
- 原metric parsed只计sum/gauge/histogram遍历；summary/exponentialHistogram可以被隔离但不加原parsed，隔离总数另回quarantined。合法canonical metric两入口重投SQL fingerprint/行数不变，无声明无alias点JSON不变。
- metric证据只在拒收时构造本点及元数据，避免逐点复制全siblings。DTO形状预检增加一次转换，这是正确性代价，不据此声称吞吐/冷性能改善。
- retention.days=0永久保留，维护模式暂停，正值按received_at只删到期隔离行；sessions/turns仍不回清理清单。schema二次执行保隔离行。

生产修改：openjiuwen目录五个新类、两个controller、schema.sql及DataCleanupService；不改session-event v1十五字段、既有查询/UI、可靠事实或SDK。

## 测试及失败保留

当次原日志均在tmp/test/jiuwen-task6/identity-1011/，旧失败不覆盖。

| 轮次 | 默认fresh目录尾号 | 结果 | 具体命中 |
|---|---|---|---|
| HTTP首RED | 145008 | 12例4F/0E | 冲突alias、正常sibling、语言错配、坏metric仍写正常表；原8例通过 |
| HTTP初GREEN | 145813 | 12/12 | 原8及新4正反例通过，2:15 |
| 组件RED | 150405 | 17例3F/0E | Java schema自报放行、DROP值泄漏、隔离表漏保留期 |
| 联合GREEN | 151432 | 29/29 | HTTP12+组件17，1:48 |
| HTTP边界RED | 151721 | 16例1F/0E | 非法类型误500，存储故障/合法组合/metric sibling通过 |
| 首定向GREEN | 151947 | 35/35 | 组件17+HTTP16+counter2，1:56 |
| null根RED | 152244 | 1例1F/0E | 根null被ACK200/parsed0，要求400 |
| 秘密键RED | 152554 | 1例1F/0E | qualified header/client_secret值漏出 |
| 独立反例RED | 152824 | 2例2F/0E | 嵌套attributes误500、元数据标量列保秘密原值 |
| 审查总RED | 153157 | 37例4F/0E | 嵌套误500、坏字段先过滤ACK200、跨框架误激活、summary parsed漂移 |
| 修后定向GREEN | 153424 | 39/39 | 组件19+HTTP18+counter2，0skip、1:52、exit0 |
| 默认无排除full | 153648 | 1120/1120、200 XML | 0F/0E/0skip、8:09、exit0 |

最终组件19例真实catalog/normalizer/SQL，无parser/repository替身；HTTP18例随机端口、机器token、专用H2，只有Redis recent-list外部side effect替身；counter2例真实registry/失败flush恢复。HTTP还保留三信号system_code优先、未知不回退、可信producer/十五字段事件/重复及管理COUNT0→0→1→1回归。替身不用于签Redis/客户Collector。

完整治理SQL保留未知复杂AnyValue；幂等真实重排JSON字段、跨系统不折叠；真实ALTER TABLE临时不可用证明5xx后恢复重投，不拿mock异常冒称持久故障。畸形拒收项必须在任何隔离写入前400，根null/数组/标量及嵌套attributes均测双入口。

## 独立复核

独立只读原快照为0 Critical、3 Important、2 Minor，见[审查记录](../../reviews/observability/jiuwen-identity-normalization-review-20261011.md)。原发现不倒改为零。修后第二快照确认五项源码及断言已处理、无新增blocking；当时运行结果仍待，随后执行方定向39/39通过。全量、原生、部署、生产性能及最终整包不在该源码复核裁定范围。

## 证据安全与复跑

HTTP测试在当次目录保原合成输入/响应/SQL；reviewed子目录另输出可发布版本，去掉刻意不安全的输入fixture，只留真实响应和治理后的SQL。认证token/管理凭据不写请求证据，完整XML系统properties不提升入库。精选18份reviewed JSON与全量原件逐份SHA一致、全部可解析、原输入字段/已知未掩码fixture/手机号扫描0；另tests-summary.json只存计数/边界和三个XML摘要，见[evidence](evidence/jiuwen-identity-normalization-20261011/)。

全量真实HTTP末次：畸形拒收项两入口400且四普通/隔离表零写；根/嵌套类型五组十请求全400零写；真实隔离库故障500/500，恢复后200/一条隔离且正常表零；canonical metric双入口同fingerprint一事实，summary另隔离一条但parsed0。错误语言完整治理证据一条、正常表零。SQL与响应对应，不由“无异常”推断。

三个全量XML SHA256：Identity HTTP为B3A3835142EEE3C63FF83CB2F69F3A4B44C3FB47AA8F7749B984DBF80555F8DA，Normalizer为92BFD2ABE857E269B134CC3493CC5C105DBF82D20EEA23E2CF8C9E6EF6C0CB92，Counter为3F3EAC30A2BB5A10C1AE2FE22640DF2987F412870379E9BAF107FBA5988500F7。完整XML只留当次tmp，避免系统属性凭据入库。

收尾实测：账本guard10/10和remaining10/10；四套账本94/135/140/8自洽，remaining重算82/123/24及LOCAL94/LOCAL_DEPENDENCY13/PHASE2 22/EXTERNAL18。默认与接续计划/本包review的表格体检真缺陷0，项目默认git diff --check exit0；精选19份JSON全部可解析，其中18份原件SHA匹配。逐案工具旧缺实现路由先1F后修，现指向已实补/原生待，不改变判定或分母。复核范围是作者收尾检查，不冒充独立全项目签收。

在D:/GitHub/mobile-ai-bank-demo/observability/backend：

```powershell
./mvnw.cmd -o '-Dtask1.evidenceRun=normalization-repeat-full' test
```

定向仅作调试，不能替代无排除回归：

```powershell
./mvnw.cmd -o '-Dtest=OpenJiuwenEnvelopeNormalizerTest,IdentityIngestHttpAcceptanceTest,MetricRejectionCounterTest' '-Dtask1.evidenceRun=normalization-repeat-targeted' test
```

下一步须保库默认重建允许的应用栈，原Swarm前端无资金任务及Java服务逐轮核源→HTTP→SQL/API→非空页面兼容；保同会话任务隔离/取消/日志已有合同，之后才考虑OJ03/04整案签收。共享栈当前旧进程未自动具备本包新逻辑，不拿旧栈绿代新包部署证据。
