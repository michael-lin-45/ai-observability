# Jiuwen 四包接续开发与验证报告（2026-10-08）

后续限定结果：来源身份静默漏字段已按72 v1.26 N.24/R-81明确拒收路线封住，最新后端982/982、新原UI/指标复验见[来源身份守卫报告](jiuwen-source-identity-guard-20261008.md)。本报告962及两个P1为守卫前四包快照，保历史；通用复合类型、Java原取消/日志、独立整包审核与150 NOT_RUN/24 BLOCKED仍不关。

## 结论与范围

本轮在 dev-jiuwen 原工作树保留既有增量，完成 Java 原 Demo 正常 HTTP/SSE 对账、原 Swarm 指标限定同窗双跑、原 UI 正常/失败/取消/零采样与平台页面子矩阵，并将 OJ94/T0135 逐案账本全部填为明确状态。**账本填齐不是完整验收通过**：OJ26 PASS、15 BLOCKED、53 NOT_RUN；T0 29 PASS、9 BLOCKED、97 NOT_RUN。合计229案仅55 PASS，仍150未执行完、24外部门阻断，当前FAIL为0不代表没有已知缺陷。SP8独立为8 BACKEND_PROBE_PASS，不签Studio生产接入；LangChain/Dify不在本包签收范围。

既有1008入口报告、1005异常报告仍作为历史证据保留。本报告与72 N.17–N.23、00 R-73–R-78、R-80承接最新限定结果。没有提交、推送、升级七仓分支、删除历史库/账号/outbox或修改系统安全策略。

## 1. 实际验证结果

| 验证对象 | 最新证据与结果 | 签收边界 |
|---|---|---|
| 观测后端无排除全量 | backend-full-fourpack-fixed-1008.log；183 XML、962/962，BUILD SUCCESS | H2本地；MySQL演练按用户裁决延期 |
| 前端无排除全量/build | frontend-full-layout-final-1008.log：99文件843/843；frontend-build-layout-final-1008.log exit0 | build仍有大chunk提示，不是性能门通过 |
| Java solution扩展根reactor | java-switch-matrix-full-1008.log；113 XML、805例0F0E/6skip，BUILD SUCCESS；AgentCore扩展476例含6skip | 799实际通过；跳过的Redis/SkillHub/旧PlatformE2E及已知A2A取消缺陷分列，不能称805全部通过 |
| Java原Demo编译/测试/重打包 | java-demo-latest-final-1008-run2.log；11/11，BUILD SUCCESS；内嵌extension SHA与安装件相等 | Boot4.0.7、OTel1.64.0、Core0.1.16、Demo0.1.3、extension0.1.2；并非升Core到0.1.17 |
| Java原HTTP/SSE→平台 | java-original-latest-final-1008.log：2/2、29.7s；run195843 | 各1源SENT=1事实=1turn，trace同一、3spans、正文摘要同文；日志0、无图定义不是已补齐 |
| 原Swarm正常/登录/页面 | native-normal-final-1008.log：四角色+原生5/5、五页七Tab1/1；run194450/browser195112 | 本机确定性模型、真实原前端/Gateway/AgentServer/Collector；不是银行交易 |
| 原Swarm失败/取消/sample0 | failure run172014、cancel run193214、sample0 run193820各1/1；cancel/sample0日志见native-*-final-1008.log | 各source2=facts2；failed/cancelled/completed与回放一致；sample0新增span为0，历史span保留，非全库应为空 |
| 独立原始指标双跑 | metric-dual-frozen-final-1008-run4.log：1/1、27.1s；原始支路run170702 | 第一精确5分钟窗口：896来源点、68个源/fact匹配、0失败；只签查询最终评估点，不签旧污染点或客户Collector |
| 系统范围/写安全/非空Trace日志 | scope-complete-final-1008.log首次24/24；布局整改后以§3最终复跑记录为准 | 合成平台夹具与原业务分开；有定义才显示动态路径，缺父不得造节点 |
| 窄屏七Tab/更多菜单 | insight-narrow-final-1008.log：1/1、16.4s | 900px真实中心点击/键盘/菜单、当前pane消Spinner且非空；不签生产洞察业务结论 |
| 本仓Python测试目录 | python-observability-isolated-final-1008.log：124通过/36跳过/91warnings，exit0 | Studio锁定SDK0.1.10与隔离库，非POSIX/nginx/TLS等跳过未计通过 |
| BOM工具 | 新反例3F→10/10；七仓只读bom-components-final-1008.json exit0/RECORDED | Runtime9、Studio5组件真实声明/SHA齐全；根UNDECLARED、六仓DRIFTED、浅仓EVIDENCE_INSUFFICIENT保留 |

所有完整日志在 `tmp/test/jiuwen-task6/`；精选证据在 [jiuwen-fourpack-20261008](evidence/jiuwen-fourpack-20261008/)。后端/Java的精简JUnit方法清单不含原XML的环境/系统属性。截图已实际查看Java回放、原失败瀑布、部分链路及窄屏；初稿中重叠/Spinner截图保留为失败或中间证据，最终件另存。

## 2. 本轮修复、裁决与风险

1. **Java关联与最新产物**：原请求精确conversation bridge优先，缺精确项不借foreign current；SSE终态保已捕获trace。本地Maven安装成功不代表旧fatJar已更新，新增SHA前置硬门。原16:05无正文轮只保历史，不代签当前源码。
2. **Java摘要**：保留他作者增量，修normalized payload漏取、每chunk换行及final answer重复；只读缓冲4096、PII先掩码再限512，不丢主链chunk。真实源→fact→turn→Replay逐层比实际文本，不只看contentAvailable。短摘要不是完整上下文/trajectory/receipt。
3. **指标目录**：request.error.count不能映射TIMER/ms的RUN-002；只在合法映射COUNTER且目录unit=1允许UCUM纯注释单位归一。21来源=7候选/14未映射，候选中3个Skill受目录WAITING_SOURCE硬门；4实际来源对应5目录ID。cache/reasoning变体未批准、不造可用。
4. **累计序列**：真实原值2/API14反例先红；新增私有source_series_key，原序列独立baseline/reset后合并。旧NULL与新key同窗累计返回UNAVAILABLE，历史不猜填、不删除。当前证明为原Swarm标量属性/已解析资源及scope名/version；**复合AnyValue与scope attributes尚未支持，见§5 P1，不能外推全OTLP形态**。
5. **Trace分轨**：唯一精确可信turn才给业务状态；HTTP OK不覆盖业务失败/取消。缺父PARTIAL，无缺父NOT_PROVEN；不推complete/noGraph路径。新增字段与提示不改变技术statusCode。
6. **本机H2连接**：AUTO_SERVER实际绑定不可达网卡，loopback相同端口只读成功；仅本机启动JVM固定h2.bindAddress=127.0.0.1，原账号/数据与认证不变。该属性依据[H2官方网络配置说明](https://github.com/h2database/h2database/blob/master/h2/src/docsrc/html/advanced.html)，不改VPN/防火墙或生产部署。
7. **BOM**：不把子项目版本伪装根版本；组件清单固定，不递归example；无远端证据不称IN_SYNC。改判OJ-BOM-01依据N.22明确组件合同与真实声明，不是把UNDECLARED抹掉。

代价/回滚：更严格目录/切窗门可能显示WAITING/UNAVAILABLE，是防伪值的显式成本；旧版回滚会重新引入累计错误，需暂停相关累计摄入/结论而非声称安全回滚。新列可保留，不删旧事实。顶栏换行增加高度但保留所有身份/状态信息；不删chip求通过。

## 3. 失败轮次与最终复验

- Java最新扩展旧测试禁正文，与批准的短摘要冲突：全量464例2F，随后新增SSE payload/空白/有界反例RED，修后11/11及全reactor通过。八组合补验为现有行为覆盖，不伪称新生产缺陷RED。
- 指标profile名字不匹配、把错误计数写duration与累计跨序列合并都保原失败轮。冻结复核错文件名/H2网卡导致失败，修运行入口后强化非空评估点/至少三次累计输出/高基数标签不泄漏并复跑。
- 持久库首次范围复跑固定新写入ID得到合法duplicate200；改为每轮新ID，保幂等/冲突原判据。布局后L8-03失败是固定fixture移出第一页，错误快照明确为本系统正常分页；用原页面session.id查询定位，不删历史或改产品分页。
- 顶栏1280真几何RED1F：scope-a overlaps业务终态缺源。CSS保完整组换行，1280/900通过；scope-layout-retest-final-1008.log最终24/24、3.7m、exit0。23/24中间失败保留，不用首轮24/24代签CSS整改后的当前代码。
- Python默认uv运行到3.14缺Studio依赖，7项收集错误不算红灯功能证据；隔离3.12/SDK0.1.10收集后包装测试再遇uv安装wheel的PE拒写，1F。新增独立build-runtime通过pip预装setuptools84/wheel0.48、UV_PYTHON指定且UV_NO_BUILD_ISOLATION=true，原包装测试真实构建sdist/wheel并核包内容后目录汇总124/36skip。未改Studio/Swarm旧环境或安全策略。[uv官方预装构建依赖说明](https://github.com/astral-sh/uv/blob/main/docs/concepts/projects/config.md)与本机uv build --help选项共同取证。

## 4. 验证准备与复跑

完整人工步骤仍见 [四种形态手工验收](openJiuwen四种形态手工验收-1006.md)。当前默认栈normal/CaptureMetrics，账号/历史H2保留；只能停记录身份吻合的进程。口令在ignored accounts.local.txt，仅用户自己用记事本查看，不发聊天。Java runner临时自起19304并核身份清理；Swarm原页18767、平台18766/obs，Studio原前端不构建/不启动。

在PowerShell7从仓根执行：

```powershell
cd D:\GitHub\mobile-ai-bank-demo
$env:JIUWEN_NATIVE_CORE_OVERLAY='D:/GitHub/mobile-ai-bank-demo/tmp/test/jiuwen-native-exception-20261005/core-overlay3'
pwsh -NoProfile -File scripts/observability/restart-jiuwen-manual-stack.ps1 -Action status
# 当前栈在运行无需重启；需重跑时先确认无人同时操作。
pwsh -NoProfile -File scripts/observability/restart-jiuwen-manual-stack.ps1 -Action restart -Scenario normal -CaptureMetrics
pwsh -NoProfile -File scripts/observability/verify-jiuwen-manual-stack.ps1 -Scenario normal
# Java已构建；源码改变后须先root install，再Demo强制重打并核SHA。
pwsh -NoProfile -File scripts/observability/verify-jiuwen-java-demo.ps1
```

Java构建命令（不升级依赖；PowerShell -D整体加单引号）：

```powershell
mvn.cmd -f D:/GitHub/agent-solution/common/agent-runtime-ext-java/pom.xml '-Dformatter.skip=true' '-Dcheckstyle.skip=true' install
mvn.cmd -f D:/GitHub/agent-runtime-java/service/agent-service-demo/pom.xml '-Dmaven.jar.forceCreation=true' '-Dformatter.skip=true' '-Dcheckstyle.skip=true' package
```

failure/cancel/sample0各先restart为同名Scenario，再verify同名；验证脚本不暗中重启。跑完恢复normal。Metrics测试需原始支路JSON、H2 jar/URL和运行时账号变量；案例文件`e2e-jiuwen-native-metric-dual-run.spec.mjs`按第一精确5m自动算窗口，不能拿任意时间数据代签。若用本轮冻存支路，先保持历史H2，不删库重建；historical STALE允许比原值，但不得变成实时业务结论。系统范围用例需已登记scope-a/b与producer-p/q/r、机器token仅传进程环境；不得打印或持久化storageState。

逐案校验及表格检查：

```powershell
python test/observability/acceptance_ledger.py --check
python scripts/observability/table_pipe_audit.py
python test/observability/secret_scan.py docs/tests/observability/evidence/jiuwen-fourpack-20261008
```

## 5. 未完成与下一步

逐ID未签清单：[formal-remaining-cases.json](evidence/jiuwen-fourpack-20261008/formal-remaining-cases.json)，共174案=150 NOT_RUN+24 BLOCKED。它不是174个新缺陷，也不能把237总行数/单测数量作项目完成比例。

**内部下一包可直接继续**：共享T0管理/身份/存储/映射/时钟/正文完整链；Java并发/失败取消/采样0及真实日志出口；工具/多Agent/有状态Rail与完整图生命周期；目录Skill事件合同、源码发布门及全目录CSV逐项对账；大候选分页/审计/切窗/回滚的完整现场例；Spring AI共享回归、性能/容量与整包独立审查。先按原ID写新的行为反例，不把已有组件测试批量升为整案PASS。

本次作者自审仍有两个P1：

- R19-OTLP：MetricPayload.Value目前只有string/int/double/bool，Scope没有attributes，原序列摘要会遗漏复合值/scope属性。须新增真实JSON→SQL碰撞反例，补完整canonical AnyValue或明确拒收未支持形态，并设计版本切窗；不能借标量双跑通过宣称通用修复完成。
- R03-A2A：扩展全量中取消HTTP端点例仍因已知S-21禁用，当前runtime A2aJsonRpcController未路由CancelTask（代码只见subscriber.cancel），不得用本轮正常HTTP/SSE或内部取消回调单测代签原Java取消。后续需真实原端点cancel→可靠终态→平台无覆盖链；Java日志0及graph缺源同样保持待补/WAITING_SOURCE。

**需要外部准备，不索取聊天密钥**：R01真实Finance前端/账号/测试交易与receipt；R06 Studio生产DB只读身份、mode1及会话键、query/UI/ACL接线；R07客户Collector配置/SecretRef/TLS/故障重试场地；第三方Tempo/Langfuse运行实例与授权；生产身份系统/跨系统回答归属以及独立审核人员。Studio轨A SP8不抵销这六生产案例。MySQL单列延期，不作为本轮自动可执行任务。

未进行独立整包review，不声称R19完成；源事件摘要、指标来源键与Trace状态修复已覆盖定向反例及完整模块回归，但尚需上述泛型输入/生产场地。剩余工作按[去重清单](../../reviews/observability/jiuwen-remaining-work-inventory-20261004.md)的交付包口径继续，不因本报告局部通过自动关闭整个包。
