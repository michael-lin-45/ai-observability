# Jiuwen Java高码137部署准备阶段回执（1104）

137尚未收官。本阶段完成显式durable部署工具、17项隔离端点配置预览、实际Spring离线绑定与collector配置校验。137新release、真实运行、原生查询及资金窗口仍NOT_RUN；数据库基线待选择。135/136既闭门未重做。

## 三栏结果

| 分类 | 本阶段结果 | 边界 |
|---|---|---|
| 生产问题修复 | 无Java/Core/backend/业务UI改动 | 不新增生产关闭数 |
| 测试与证据补强 | 最终Python59项、Node2项全部actual exit0；离线绑定六正控0、一负控1；collector validate0 | 工具/配置绑定限定，不代真实服务加载或ready |
| 正式案净变化 | 0 | 沿136：94为85 PASS、2 FAIL、6 NOT_RUN、1 SKIP；AGT-020 WAITING_SOURCE |

## 改动与判据

公开生成器固定system/owner/realm、64位十六进制epoch、5000ms显式预算及Root RECEIVER/ROOT、五Leaf SENDER/SDK_ONLY的生产Target结构。Bean名为deploymentDurablePushBindings，每Leaf独立request/receipt/authorization环境名称；值不进配置，无bank资金属性。未知字段、其它系统、无效epoch、端点摘要差异、未知角色、布尔/浮点冒充整数均拒绝。受控环境须先满足生产密钥编码/长度和凭据ASCII合同，错误不回显值；移除继承的durable/terminal覆写，拒绝命令冲突。controller先走原资金清理与明确false，再注入限定JSON；137 no-money profile与money profile不能同时使用。

端点固定config/native-endpoints.json，SHA随manifest绑定，拒绝重复键/链接/缺项/重复端口/Redis参数冲突及当前业务端口重映射。有新声明不得退用旧launcher；无声明保留旧默认。冻结UI CLI只增加本地gateway/backend代理目标，真实HTTP代理回归验证不加载源配置、不写冻结资产。

定点读冻结collector发现最初14项映射漏了辅助端点，原9464、13133、8887均由bank-i18n collector PID20240占用，未启停该owner。已补17项：辅助改为19464、23133、18887；backend19090、collector14317/14318、obsUI18765，业务六SUT/reranker/gateway保持原固定端点。完整配置预览即时观察无冲突，不视为租约。生成器真实复制配置对象，只调整监听/导出目标，保留处理器、认证引用与三条pipeline；新声明的controller校验JSON collector配置与声明一致，拒绝误发旧9090。

新snapshot的Java不再沿旧硬编码：从manifest SHA绑定的source-lock选择真实java并核executableInputs SHA。136实际工具为Temurin，java -version真实0；不据此宣称整个JDK目录不可变。旧Git来源分支仍保留原兼容入口。

## 配置预览及离线实证

精选原件：[jiuwen-p02-137-1104-preparation](evidence/jiuwen-p02-137-1104-preparation/)。configuration-preview含17项端点、公开profile、六角色JSON及collector JSON。它们是预览，未发布为137release，不含密钥值；后续新冻结必须重核全部输入。collector原配置从136冻结副本读取并对原SHA，PyYAML实际版本见receipt；冻结collector执行validate真实0/0.281秒，无采集服务启动。Java选择与版本回执0/0.078秒。

Java探针只注册生产DurablePushDeploymentAutoConfiguration，通过实际Spring JSON EnvironmentPostProcessor和ConfigurationProperties装配Bindings；不注册Runtime完整自动配置、不连接DB、不读密钥值或调用body。六角色分别actual0；改Root local.agent的独立负控由ControlledPushPeers拒绝，PUSH_PROTOCOL_INVALID、actual1，未生成成功回执。未修改生产源码制造负控。探针源码入test/observability/fixtures，编译fresh输出与参数文件/完整命令/起止/exit均保留。

实际私有依赖来自136 C的9项deployment suite原XML classpath，不写其仓。binding-readback记录163份classpath JAR读回SHA；六角色各四个实际加载类，共24次class SHA与对应136 fat JAR关键内嵌app/ext字节逐一一致。外层/内嵌SHA同时核原manifest。只证明这些配置绑定类同字节，不能扩大为整运行栈已加载。七个探针进程均由subprocess.run等到真实exit，后续按java.exe及本探针参数文件目录核ownedJavaAlive为空。首个仅关键词观察器误包含shell命令，不作为Java归属证明，原记录与更正resource-outcome并存，未kill进程。

Spring Boot 4的实际类位于org.springframework.boot.support，已核本地JAR签名及[官方API](https://docs.spring.io/spring-boot/4.0/api/java/org/springframework/boot/support/SpringApplicationJsonEnvironmentPostProcessor.html)；[官方JSON配置合同](https://docs.spring.io/spring-boot/4.0/reference/features/external-config.html)与本次受控JSON入口一致。这里使用实际4.0.7依赖，不套旧包名。

## 源、时间及回归

source-checkpoint-current.json绑定W基线5033e844、R f2222959、S13030d85及当前9份工具/测试源码SHA；source-checkpoint.json及source-checkpoint-final.json保留早期准备状态。136 manifest/role-lock/source-lock逐一仍等于原SHA，用户AGENTS.md/.cursor规则未变，外部70审查文件未动。

最终精选原始.log以command-logs.zip和command-logs-index.json入库，逐成员SHA核原字节；本地同名日志保留。直接文本入库的CRLF/原尾部空白检查曾exit2，未改写原件，改用二进制归档后复核。tool-regression-final/receipt.json含完整命令、cwd、起止、真实exit、日志SHA。2026-11-03T23:18:40.975150Z至23:18:59.872624Z，墙钟18.897秒：candidate30/native18/platform4/reuse3/durable4，Python合59；Node2，全部0。前一阶段55+2原件保留；因新增辅助端点、Java绑定、受控加载后输入变化才执行本次完整必要工具回归，不拼早期结果。Java/backend源码未变，不重复已闭Full。

初批探针编译1.625秒、七次窗口10.942秒原件保留。发现Logback按仓库cwd写相对logs后，将LOG_HOME和cwd绑定本轮tmp输出，未删除或迁移既有日志；因探针源码/输出配置改变，重新fresh编译1.453秒并完整重跑七次：23:23:17.335106Z至23:23:44.172391Z，墙钟26.837秒，六次0/负控1，ownedProbeAlive为空，以binding-probe-final为本次准出。它们是七次独立配置探针执行，不是JUnit新增案数、缺陷数或正式案。早期缺实现、类型/端点负控与入口失败作为开发记录，不计生产缺陷。定位/早期开发分段计时未完整记录，未知；CPU与计费未知。

## 停止点及未完成

| 门 | 状态 | 边界/后续 |
|---|---|---|
| 本阶段工具合同 | PASS | 仅输入输出和所有权等工具合同 |
| 17项端点/collector配置 | PASS（准备） | 预览完整、即时无冲突、实际validate0；启动前仍须重查 |
| Java选择与部署离线绑定 | PASS（组件） | 来源SHA、六正控/一负控、关键class读回；不代完整Runtime准入 |
| 数据库基线 | BLOCKED | 旧冷库与新schema不同，等待已提出的策略选择 |
| 137新release及实际加载 | NOT_RUN | 数据策略就绪后固定完整新输入，真实复制与启动取证 |
| 原生ready/query/stream | NOT_RUN | 完整运行窗口另取实际进程、结果、exit与资源离场 |
| 资金确认/取消 | NOT_RUN | 后续独立单元，禁止向旧pending盲发确认 |

数据库原件database-source-qualification：M35冷库SHA仍与M38原回执一致，未复制/打开/迁移；schema差异不能推断兼容。依主人“数据迁移才对齐”已提出选择：新建完全隔离测试库，或迁移已核冷库的新副本。未收到选择前不执行依赖该决定的数据库动作，不把时间当批准。

唯一下一步：落实数据基线，沿本预览冻结137完整新release并补实际Runtime准入与无资金查询。密钥值须在本轮独立受控数据范围准备，不进配置/报告；本轮尚未创建这些值或启动137服务。旧136冻结输入、冷库、现役服务和正式账本不动。
