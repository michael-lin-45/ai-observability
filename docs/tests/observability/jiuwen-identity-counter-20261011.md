# 身份准入治理 counter 补齐验证（1011）

## 当前状态与边界

先前身份批8/8并不满足SYS06全部判据，因缺`obs.metric.unmapped.count`注册/输出而撤回暂签至81/124/24。本小包按72 N.30/identity-counter-1011计划补该实际缺口；不是将台账改名或放宽原案。

定向默认fresh target-20261011-123424 10/10、0F/0E/0skip、BUILD SUCCESS、exit0；无排除默认fresh全量target-20261011-123636 **1091/1091、199 XML、0F/0E/0skip、BUILD SUCCESS、exit0、07:45**。本次补齐完整原判据后仅回写TC-SYS-06，正式 **82 PASS / 123 NOT_RUN / 24 BLOCKED**（OJ27/52/15、T055/71/9，229不变）。这次82为counter实补后的新签收，不是恢复先前已撤回的缺证据暂签。

未签147项：NOT_RUN123=94 LOCAL+13 LOCAL_DEPENDENCY+16 PHASE2；BLOCKED24=18 EXTERNAL+6 PHASE2。两个身份实现缺口OJ-IDENT-03/04仍本地待开发；不签整个Jiuwen项目、原生UI或生产门。

## 修改及判据

生产只改`MetricRejectionLedger`：启动绑定真实Micrometer registry并注册`obs.metric.unmapped.count`，唯一计数owner在`record`的UNMAPPED分支。UNREGISTERED_SYSTEM/PERSIST_FAILED等不计；flush/失败恢复不计。不含来源名称、system或原值标签，不新增依赖/schema/业务目录/公开端点。

这是当前JVM的拒收尝试counter，重启会重置；重复收到一个未映射点仍是新准入尝试，不承诺跨重启/源重试去重。持久真值仍为`obs_metric_rejection`，可靠业务真值仍独立。无新Prometheus/Collector外发接线声明。

测试修改：

- 新`MetricRejectionCounterTest`两例：真实registry启动注册、分因/无高基数标签、内存flush不重计；持久失败两次flush恢复仍只计原尝试一次。
- 增强`IdentityIngestHttpAcceptanceTest`的SYS06：随机管理端口与独立运维Basic凭据，真实GET原Actuator受保护端点；合法ghost指标UNKNOWN/身份台账+1、counter不增；登记service发未知metric正控制，counter精确+1、UNMAPPED台账1且不多写事实；两次flush后仍1。
- 只替换Redis recent-list外部side effect，完整controller/parser/身份resolver/SQL真实；不以此签缓存/原生UI/Prometheus/客户Collector。

## 证据与失败保留

有效RED：target-20261011-123216两例2F/0E/0skip，真实registry找不到counter，非编译/导入失败。原日志`tmp/test/jiuwen-task6/identity-1011/counter-red.log`保留。

定向GREEN：counter-green-http.log，10/10、总1:53；实际管理响应200，COUNT序列0→0→1→1，SQL为UNKNOWN/ghost-agent/UNREGISTERED_SYSTEM=1，probe-demo/identity.probe.not.mapped/UNMAPPED=1，metric_fact仍只有合法UNKNOWN点。管理凭据/token从未写入精选请求证据，完整XML系统properties不提升入库。

全量GREEN：counter-full.log，默认新目录实编389主源/198测试源，1091/199 XML与Maven汇总一致。对比上包target-20261011-054817的1079/197 XML，本轮新增HTTP8例+counter2例，另2例是HEAD 2608496已归档的OtlpParserGovernedIoLimitTest增量，不冒领为本包新增。当前dev-jiuwen HEAD为260849669eae6e2c9734bcab8b396291cc9b0304；该归档发生在本次全量构建之前，本轮没有提交/推送。

精选证据：[counter evidence](evidence/jiuwen-identity-counter-20261011/)，8份真实请求/SQL JSON逐份与counter-full原件SHA一致，另有不含XML系统属性的tests-summary.json。原identity-ingest的8份JSON不覆写。

SHA256校验：

- MetricRejectionLedger.java：FDEF50011703B2A68F741B91A3484FE6A14FF8B96CF75EE06158A1B7F7DBD3B8。
- MetricRejectionCounterTest.java：807011C0FCE25F8895845BF2C07C1ADA6FEEDE883C2F46FA52BE150FF252F47F。
- IdentityIngestHttpAcceptanceTest.java：E06A4F84F673FB40723DE5412C4CDE499F414D9375A7D9487E2B127F858DF4B3。
- 全量Identity HTTP XML：7DA321461CDC069EF0257A43598B7F9348BF816E155EE124CDB12E0A6A7F8B85。
- 全量counter XML：3C88A680275B538B0B3045328FD18876E7C9A67DC7096F9B66B0CC26C973DA95。
- 全量SYS06精选JSON：2D47F17359FF6DB12DDCF59816203548AA84C924C8BB3FBE733E6C5EA389BF4F。

本轮没有重启/部署共享9090/8765或修改恢复历史库，不是“运行中的旧共享后端已具备counter”。原生应用前端/全页面及最终冻结独立审核继续是后续门。

收尾实测：账本guard10/10、remaining10/10，OJ94/T0135/LC140/SP8四套自洽检查exit0；逐案矩阵重算82/123/24和LOCAL94/LOCAL_DEPENDENCY13/PHASE2 22/EXTERNAL18。默认及接续计划目录表格体检真缺陷0，git diff --check exit0；9份精选JSON可解析，8原响应与原件SHA一致，认证字段扫描0命中。以上为作者范围核验，不冒充最终整包独立审核。

## 复跑

在`D:/GitHub/mobile-ai-bank-demo/observability/backend`，正式默认全新构建目录：

```powershell
./mvnw.cmd -o '-Dtask1.evidenceRun=counter-repeat-full' test
```

定向调试可用下式，但不代无排除回归：

```powershell
./mvnw.cmd -o '-Dtest=MetricRejectionCounterTest,IdentityIngestHttpAcceptanceTest' '-Dtask1.evidenceRun=counter-repeat-targeted' test
```

无需共享栈/手工账号/真实LLM。报告不得显示测试随机凭据；只检查状态、测量值、SQL与XML/退出码。
