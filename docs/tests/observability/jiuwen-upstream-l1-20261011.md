# 七仓增量 / Demo / L1逐案入口施工验证报告

## 1. 本包结论与边界

七仓 fetch 均退出0，fetch前后HEAD/分支/dirty守恒。未合并、升级SDK、重装Studio或启停共享9090/8765栈，未写/清共享历史库。本包新增正式通过只有 **TC-QRY-06**；即时 **72 PASS / 133 NOT_RUN / 24 BLOCKED**（OJ26/53/15，T046/80/9，总229不变）。前包71/134/24保留为历史；Demo和工具测试不能折算正式覆盖。

总体能力调查见[七仓增量与Demo报告](../../reviews/observability/jiuwen-upstream-demo-review-20261011.md)。实施合同及所有失败记录入口见[本包计划](../../plans/jiuwen-resume-20261004/upstream-demo-acceptance-1011.md)。

## 2. 实际开发与验证

| 项目 | RED/问题证据 | 最终验证 | 可以签的边界 |
|---|---|---|---|
| 验收定义扫描 | qualified任意正文抢ID；guard两条失败、remaining OJ-STUDIO-01指向裁决注 | guard10/10，remaining9/9，四套账本check exit0 | 首列完整ID/折叠定义、完整条件/源行；正文/其他列引用不抢定义 |
| 逐案施工矩阵 | 160个断言失败：缺executionPlan；输出保护反例失败 | 19条工具测试通过；全部157个未签ID有路线，未知ID fail-closed；导出不改四账本/用例，拒覆盖正式输入 | 仅分类和执行准备，不判分/不改阶段/不冲抵BLOCKED |
| minimal-agent-service | 首次离线缺OTel1.55及测试依赖，未进入编译 | 联网补发布依赖后隔离新目录2/2、0F/0E/0skip、BUILD SUCCESS、exit0 | Notes工具及装配；未启动真实模型服务或UI |
| father-subworkflow Demo | offline缺Redis装配；真实JUnit2例1F；修后code节点python3命中Windows Store退出9009；无效context设置仍失败 | 新副本最终3/3、0F/0E/0skip、exit0；COMPLETED、DESC_OK、SIM_OK、FATHER_DEMO_LLM_OK与应急code分支实际输出 | 父/双子图及真实本机Python节点、明确离线模型/ES stub。无Studio前端/生产DB，不签真实RAG/LLM或平台动态图整链 |
| TC-QRY-06 | 原400/空集与00/I-14冲突；先文档同步，不据文档签通过 | 默认fresh target-20261011-084456，SystemScopeHttpContractTest三例3/3、0F/0E/0skip、exit0；67.31s测试/总3:05 | 已有双系统可读值时，未知systemKey四类列表及batch真实403、ACCESS_DENIED、无data回退；详情仍同形404，不代全部前端权限案 |

最终XML统计与SHA：[tests-summary.json](evidence/jiuwen-upstream-l1-20261011/tests-summary.json)。七仓守恒摘要：[fetch-summary.json](evidence/jiuwen-upstream-l1-20261011/fetch-summary.json)。真实HTTP脱敏响应：[query-scope-http.json](evidence/jiuwen-upstream-l1-20261011/query-scope-http.json)。

query使用随机端口及隔离内存H2，真实servlet登录/CSRF、真实持久化双系统fixture；不是mock controller或修改共享库。已有RUN-011数值7/700和其他受控数据，再核四列表+batch拒绝，避免“库空所以没泄露”的假阴性。机器摄入/TLS不在此fixture签收范围。

## 3. 示例仓修改清单与原因

仅 `D:/GitHub/agent-solution/common/example/studio-dsl-ir-father-subworkflow-demo/` 四处：

- `pom.xml`：测试域JUnit5.12.2及Surefire3.5.3，保证不是test=0的假绿色。
- `src/main/java/com/openjiuwen/example/studiodsl/father/FatherSubWorkflowIrDemo.java`：offline显式内存ConversationValsStore、正常/异常退出清理；仅Windows离线临时bundle给缺省code解释器补python，保显式设置/原IR/SDK allow-list。
- `src/test/java/com/openjiuwen/example/studiodsl/father/FatherSubWorkflowOfflineTest.java`：实际图执行/三canary/原IR守恒、bundle失败清理、解释器配置保护及幂等。
- `README.md`：实际版本、离线Redis/解释器合同、在线宿主bootstrap和非生产边界。

源码取证确认 `IrComponentFactory.createSimple` 的 jiuwen.code 分支未传 `NodeBuildContext`，所以仅设context.properties无效。**本包未修SDK工厂**；示例使用原本支持的显式节点configs，作为小范围兼容处理。该上下文丢失若需通用修复，须另补节点属性/执行器/租户/子图传播反例并完整构建ext，不能把本示例绿称SDK已修。

未修改minimal原件、未改任何SDK POM版本/安装产物。solution保持本地dirty待后续精确提交；不推七仓。

## 4. 未签逐案分类与下一批

完整[逐案矩阵](../../reviews/observability/jiuwen-acceptance-workplan-20261011.md)可复跑生成，每条保留原定义、现有判定、执行入口、下一动作、完整证据与依赖；不同原案不合并删除。

133 NOT_RUN 分为：

- **104 LOCAL**：我方可独立推进，但尚未整案签收。包括原生/页面/身份治理/映射/洞察/迁移副本与性能。
- **13 LOCAL_DEPENDENCY**：5个本地Collector/Redis同源/重试/环境项，4个Prometheus双adapter/告警项，2个缓存项，1个完整发布门，1个用户已延期的MySQL一致性项。多数可由我准备，不等于都需用户安装。
- **16 PHASE2**：OJ-BOM-06、TC-MODE八案、TC-LCSEC七案，含Studio生产实现/环境条件；不拿一期SP8代签。

24 BLOCKED仍为Finance3、客户Collector10、可选Sink5、Studio生产6；路线中18 EXTERNAL+6 PHASE2。上游新功能、Demo和分类不解除这些真实条件。

下一批明确边界：先12个身份/归属案（OJ-IDENT-02/03/04，TC-CODE-01/02/05/06，TC-SYS-02/03/04/05/06），用隔离H2/三信号入口与真实SQL/API补全原判据，不重做Task1–5，不把现有单测总数当正式通过。之后治理/映射双跑、原应用/五页完整联验，再冷性能与冻结审核。Java取消registry shutdown与DeepAgent resume补丁只登记优先定向评估，不能自动升级.17/.1.4或把当前task级取消改成会话级全取消。

## 5. 可复跑方法与失败保留

工具回归及矩阵：

```powershell
python test/observability/acceptance_ledger_guard_test.py
python test/observability/acceptance_remaining_test.py
python test/observability/acceptance_ledger.py --check
python test/observability/acceptance_remaining.py --output tmp/test/jiuwen-task6/acceptance-workplan.json --markdown docs/reviews/observability/jiuwen-acceptance-workplan-20261011.md
```

QRY后端（在observability/backend；默认全新时间戳目录，不传build.dir）：

```powershell
./mvnw.cmd -o '-Dtest=SystemScopeHttpContractTest' '-Dtask1.evidenceRun=upstream-l1-query-repeat' test
```

Demo验证本次均将pom/src复制到新 `tmp/test/jiuwen-task6/upstream-1011/` 子目录，运行主仓Maven wrapper的 `-f <副本pom> test`。minimal首次联网补依赖后成功；父子最终 `father-reviewed-20261011-164613` 离线test通过。不需要真实LLM key/Redis；需Java17和Windows可运行python。运行在线服务/原生UI是后续整链，不由本命令代签。

原始失败/过程日志留在上述tmp目录：minimal离线依赖失败、father离线缺plugin、PowerShell未引用-D参数拆分、网络reset/DNS失败、Redis RED、Python9009及无效context设置均未覆盖。后两轮绿色分别2例和增强后3例，最终以3例为准。部分Java控制台中文编码显示受终端影响，不能据ASCII canary外推所有中文UI显示已验。

本轮未全跑主平台1079源码测试/前端892或原Swarm页面，历史结果继续按前包报告引用；未提交/推送，未完成冷性能或最终整包独立审核。表格/空白/证据卫生按末次检查记录，不从文档产出推完成。
