# Jiuwen Java 原取消协议入口及制品复验（1008）

## 结论与范围

R03-A2A的CancelTask方法缺失已补，SDK1.0.0.Final协议边界8例8F→定向44/44，原Demo实际负例1/1和HTTP/SSE正常链2/2通过（合计3/3）。增加app与extension双散列守卫，真实抓到普通package的STALE_APP，强制重打后再启动验证；不是取消业务整链签收。

无排除app最终682例0F/0E/7skip（675实际通过）、116 XML及package成功，6:05、exit0；XML确认8个新协议方法及真实HTTP跨host取消方法均执行。首次681例未包含刚新增的host方法，保留为历史，**不代签该方法**；强制重编后的第二轮才为最终全量。两轮测试JVM退出均有30秒超时与Surefire警告，构建最终exit0，不签干净生命周期。

正式OJ94/T0135仍55 PASS/150 NOT_RUN/24 BLOCKED，SP8仅后端8；此包不增正式ID或整体PASS。来源身份守卫及原Swarm/指标结果见[前包报告](jiuwen-source-identity-guard-20261008.md)。本仓与runtime仓均dev-jiuwen，保既有增量、没有提交/推送；原normal/Swarm栈留运行，Java验收19304进程按身份停止。

## 1. 文件与改动原因

| 仓/文件 | 原因与行为 |
|---|---|
| agent-runtime-java：A2aJsonRpcController.java | 原方法分发没有CancelTask；沿既有selectTarget/selectedHandler接SDK取消，不新增跨host回落、配额或鉴权绕过 |
| 同仓：A2aJsonRpcParamsParser.java | 当前SDK签名要CancelTaskParams而非TaskIdParams；id非空字符串，metadata对象与tenant按既有规则验证，保参数/SDK错误 |
| 同仓：A2aJsonRpcControllerCancelTest.java、HostedIngressContractTest.java | 8个先红边界及真实HTTP/SDK两host存储回归；后者须独立确认XML出现，不能以运行了类冒充运行了方法 |
| 本仓：check-jiuwen-java-artifact.ps1、verify-jiuwen-java-demo.ps1 | 仅extension hash无法证明新app已装入Demo；增加可选AppJar兼容接口，原Demo runner必传并在启动前拒旧app |
| 本仓：java_artifact_guard_test.py、e2e-java-jiuwen-cancel-route.spec.mjs | 3新制品行为RED→6/6；真实原Demo缺id/未知task两次HTTP检查，不是生成业务取消事实 |
| runtime：OBSERVABILITY-ADAPTER.md；主平台72 N.25与施工合同 | 明确本地改动、版本锁、原因及可靠取消未完边界，不把上游旧commit说明当当前dirty清单 |

不改SDK/core版本：runtime0.1.3、SDK1.0.0.Final、core实际制品.16。Context7返回官方1.3参考文档，本机javap核实1.0实物签名/构造与方法常量；不按最新文档做无授权升级。

## 2. 证据与复跑

原日志在tmp/test/jiuwen-task6：java-cancel-route-red-1008.log（8F/0E）、java-cancel-route-green-1008.log（44/44）、java-cancel-route-full-1008.log（首次681/7skip）、java-cancel-route-full2-1008.log（重编后682/7skip、116 XML、exit0）、java-cancel-artifact-red2-1008.log与java-cancel-artifact-green-1008.log（3新失败→6/6）、java-cancel-app-install-1008.log、java-cancel-demo-package-1008.log（11/11）、java-cancel-demo-force-package2-1008.log及java-cancel-original-1008.log（3/3，25.8s）。系统Python缺pytest、首个Maven参数被PowerShell拆开均为工具错误，不作功能RED；后续采用已有Swarm环境运行pytest、Maven点号属性与逗号参数都加单引号。

原Demo运行目录java-original-20261008-224222：HTTP/SSE各1源事件=1平台事实/1turn、3span、正文NATIVE_UI_OK同文；log0、无graph definition明确缺源，不从span顺序猜图。实际看过新HTTP Replay和SSE瀑布截图；缺token仍缺数，不补0。取消负例返回未知task=-32001、缺id=-32602且无result，证明最新入口可达，不证明运行中的业务Task被取消。

精选证据目录：[jiuwen-java-cancel-route-20261008](evidence/jiuwen-java-cancel-route-20261008/)，实测19件。[app-testcases.json](evidence/jiuwen-java-cancel-route-20261008/app-testcases.json)含682例统计、7项跳过、新8方法及真实host方法。第一次metadata的hostedCase为空已发现，重编核验后替换；整理器现在缺8协议或1跨host方法就拒绝生成签收证据。只存选择后的方法/skip/业务事实和截图，不提交JUnit properties、dump、口令或storageState。

第二轮结束后再次核对当前app产物、已安装app及Demo内嵌app一致：SHA256为39f3a850ad3eeefb91009989e1cd221dfd382a4e4bb5be832338438596a98b5b。此次只有测试重编，不改变原Demo 3/3所用生产产物；extension与Demo散列见artifact-provenance.json。不能仅凭package成功证明内嵌依赖新鲜，故必须保留启动守卫。

复跑准备沿[四形态手册](openJiuwen四种形态手工验收-1006.md)：本地已登记java-jiuwen系统与java-jiuwen-e2e producer，固定账号/机器token由本机文件读取，normal/CaptureMetrics栈READY且19304空闲，LLM只本机受控模型，无真实交易。按顺序构建：

```powershell
cd D:\GitHub\mobile-ai-bank-demo
pwsh -NoProfile -File scripts/observability/restart-jiuwen-manual-stack.ps1 -Action status
mvn.cmd -f D:/GitHub/agent-runtime-java/service/agent-service-app/pom.xml package
mvn.cmd -f D:/GitHub/agent-runtime-java/service/agent-service-app/pom.xml '-DskipTests' install
mvn.cmd -f D:/GitHub/agent-runtime-java/service/agent-service-demo/pom.xml '-Dmaven.jar.forceCreation=true' package
pwsh -NoProfile -File scripts/observability/verify-jiuwen-java-demo.ps1
D:/GitHub/jiuwenswarm/.venv/Scripts/python.exe -m pytest test/observability/java_artifact_guard_test.py -q
```

无源码改动不必重装共享Python环境；修改测试后应停止该模块编译再编辑，不边编译边改同模块。JAR普通package可能不更新内嵌同版本依赖，必须forceCreation并双散列核验，不能删除.m2缓存掩盖。runner保normal栈，只停止匹配PID/path/startUtc的Java进程；不盲停用户实例。

## 3. 未收口与下一施工包

- 可靠取消：现有SessionEventStreamObserver.onComplete无条件成功；handler/outbox只有成功/失败布尔终态。须先新增真实回调/SQL反例，再明确SESSION_CANCELLED与取消优先、同turn稳定身份，不把aborted/cancelled正文当成功答案。
- Task精确边界：executor/stream registry当前按context/conversation取消，同host旧task/新task/并发的隔离尚无证据；先反例/原应用验证，不能由两host隔离外推。受handler串行门限制的场景需实际拒绝证据，不凭推断删除用例。
- 原业务取消：原Demo活跃任务→CancelTask实际状态→源outbox→平台事实/Replay/Trace业务终态→迟到onComplete不覆写，并含重试持久化，不能用禁用S-21、此次负例或mock CANCELED代签。
- Java真实日志出口、上游graph definition、生产身份/ACL、客户Collector及Finance/Studio生产门仍OPEN。当前没有图定义就继续无图，不能从span序列造动态路径。
- JDK17跳过4个虚拟线程能力子检查；未提供feat037.redis.executable跳过3个Redis重启/TTL子检查。两类均不算通过；测试JVM退出超时另需生命周期诊断，作者自审不是独立整包审核。

本包只完成协议及制品边界，R03/R19总包、完整逐案验收和最终重构/独立审查继续OPEN。

交付卫生实测：本报告/施工合同及19件精选证据共21文件敏感扫描0命中；设计表格真列数缺陷0，四套账本自洽检查exit0，主平台与runtime的git diff --check均exit0（仅换行提示）。normal状态READY7/7，原固定库/账号保留；正式OJ94及T0135按明细行重算仍为26/53/15与29/97/9，不按JUnit条数减待验案。
