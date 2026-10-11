# Jiuwen 整包独立审核（1011）

审核者：本任务独立只读代理，非实现者；没有修改工作区、访问运行平台、运行测试或网络请求。范围为 base `f1ff263d8af410292df5bd89a2f35bf8cb47c1c8` 至 HEAD `5e7b62a247f07d965aac1eaccc8d365d3c761abc` 加 dirty/untracked 集成代码，不仅 HEAD diff。上游 Java runtime `2e8be0d…`、extension `95a2905…`。不是七仓全部源码逐行审计，不是安全认证或正式229案准出。

## 结论

审核快照 **不可合并：0 Critical，4 Important**。认可系统查询fail-closed、历史恢复守恒、collected不补造业务边、STALE仅历史参考、可靠事件与采样遥测分轨、ownedPID安全启停。正式账本实读61 PASS、144 NOT_RUN、24 BLOCKED。

## 四项 Important

1. `SessionMaterializer.java:49/170`、`SessionEventIngestService.java:223`：已有同身份会话两个不同序号事务各读取自己的未提交事实后计算旧投影，后写者覆盖前者，可能两次ACK但丢轮次；duplicate不会rebuild。新会话唯一键回滚不是同一种双ACK。需在任何读取前数据库协调，兼顾新会话和MySQL RR，不能仅JVM锁。
2. `GraphTopologyIngestService.java:34/68`：真实约束异常使事务rollback-only，在同事务catch后回读仍可能提交失败，mock测试不证明HTTP200幂等。需串行化revision或在失败事务结束后回读。
3. `GraphRunIngestService.java:50/85/97`：派生delete延迟flush，IDENTITY insert可能先撞旧execution唯一键；整表替换另缺run级原子合并。审查阶段为静态推导，必须真实DB复现。需保主键逐行merge并串行化。
4. `OtlpParserService.java:816`、`TraceQueryService.java:1337`：超长定义已转引用持久化，但详情直接把ref当JSON，未接正文读取，降级collected。应当次system/graph/hash严格回查，不能全局hash兜底。

## 未作判断

审核时新增Java HTTP并行/root-list-detail断言、冷端仍待执行；不签生产环境24门、任意执行中崩溃无损、全部页面视觉、全部七仓实现或实现者历史测试结果。后续实际结果单独记测试报告，不倒写为审核者亲自验证。

## 处理

主执行按`docs/plans/jiuwen-resume-20261004/independent-findings-remediation-1011.md`补真实RED并一轮整改。审核快照原结论保留；修复后仅依据新的定向、默认full、部署证据逐项收口，不调用第二轮审核代理也不冒称“独立审核无问题”。

## 主执行整改证据回填（不是新的独立审核意见）

末次回填：默认backend1064/194 XML及新后端原生17、Java8+1+1、图新进程无重发带节点/边证据断言1/1闭环。截图追加的UI缺口经真实RED，公共归一层遗漏另补2F→14定向→最终全前端890/890与build35.30s；原页T0整文件10/10、五页七Tab/STALE2/2均exit0。六完整正式ID回写后67/138/24，余案与24外门未消失。下方“全量/复验进行中”为阶段历史；不改作者、独立快照结论或声称新的独立审核零问题。生产DB、多进程容量、任意执行中崩溃及生产性能未判，不由本地合同代签。

四项均有真实DB反例，修后默认全新时间戳目录1064/1064、194 XML、0失败/错误/跳过、exit0。新后端原Swarm17项通过；图合同真实HTTP同hash六并发、异内容revision、run重放/并发增量/冲突及超长定义详情/画布seed1/1，保库重启后的新进程read-after-restart1/1，无重发。Session双ACK遗漏由真实独立事务测试守恒，新部署Java同会话双Task并行等正常8/8、持久化终态强终止前后各1/1通过。上述由主执行核验，不改写独立审核快照结论，不承诺MySQL或任意执行中业务恢复。

截图再审新增UI缺口：API的OBSERVED节点缺span时仍显示未知，实际负耗时SQL/API为负1000ms但Inspector显示0ms。两项真实页面RED后补模型/组件反例，修复到16定向通过，完整前端/新页面复验仍进行中。此前图seed只核fallback未知及定义可见，不能签所有业务节点状态展示；新增反例未闭前整包仍不具备完整验收条件。正式61/144/24待逐案结果，不能由四项源码闭环清空遗留。
