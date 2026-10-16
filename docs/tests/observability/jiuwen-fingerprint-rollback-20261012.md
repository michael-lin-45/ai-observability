# Jiuwen 事件指纹兼容与回滚阻断（2026-10-12）

状态：已完成，只有TC-FP-04/05两原案新签；正式108 PASS/97 NOT_RUN/24 BLOCKED，LOCAL68（其余13本地依赖、22Studio、18外门）。设计与测试方案见docs/plans/jiuwen-resume-20261004/fingerprint-rollback-1012.md，不新增编号；未部署共享栈或改生产指纹算法。

## 1. 断言与边界

真实BusinessEventMetricProjector→SqlMetricQueryAdapter→JPA/H2→SQL，非mock ingest。counter指纹期望独立按92afed9旧material与固定字段离线手算为字面SHA，覆盖同事件重放不增行、不同ID同值仍各一事实、rowId回退、无持久身份拒绝零写；timing两目录ID各count=1/sum=321、桶/单位保留。system不进入指纹材料，标签不带高基数事件身份。

FP05经真实ingest写入同fingerprint两system，核同system重放幂等及复合唯一键；执行56 §I只读GROUP BY检查，冲突必须大于0，非碰撞正控制0；据结果拒绝回退全局唯一键，不执行DROP/ADD。本包没有新回滚runner，不宣称自动DDL拦截；该SQL与运维拒绝结论才是本案范围。生产MySQL、共享库、HTTP、原生UI另门。

## 2. 执行与问题

默认fresh定向已执行：MetricFingerprintAcceptanceTest四方法4/4，0F/0E/0skip，XML 31.29s，Maven 02:00、exit0；target-20261012-091859，原日志tmp/test/jiuwen-fingerprint-20261012/run1.log。这是既有行为首绿补覆盖，没有生产代码修改，不伪造产品RED。默认fresh全量target-20261012-092449已结束，1165/1165、207 XML、0F0E0skip、11:29、exit0；其中本专项4/4、XML3.849s。此前“在跑/未签”为阶段历史。

611输入文件核SHA前后不变，树bbad876b70c8cbf8a8d9ffe0aabd67a3073c68a173b0c3a0319a784f0210faa1。透明记录：起初清单误指不存在的catalog路径，根catalog在Maven已复制资源后、测试前补入；核源文件与实际classpath副本SHA均fe926e126696f9a28a8198e0ddd44d2d7037a6b0c878189c7e6f68b0ba3de08e，不伪称它是启动前捕获。其余源码启动前已冻结。

精选evidence/jiuwen-fingerprint-20261012包含四方法实际SQL、安全full-summary及manifest，逐件原件/精选SHA与JSON内容相同校验；原始JUnit XML可能含环境属性，只在tmp，不提升入库。四账本非目标行摘要须守恒，正式135与94基数保持；后续query新测试不属于本次1165回归快照。

收口维护实测：四套账本自洽检查exit0；非FP04/05的全部已填字段摘要与开工前一致；覆盖守卫10/10、未签分类工具10/10，表格真缺陷0、git diff --check exit0。未提交/推送；共享恢复库未接触。

## 3. 独立指纹oracle

历史版本92afed9b6daaec0125d6feb202be998b8a51e0fd的MetricObservation.java源文件SHA256为37b5f02cdb5b76c0a494e6883452507a74eb880cfbb3d071f73b0db06964878e。按该版createRaw十九字段材料离线SHA，再按withSourceIdentity拼接；不是从当前方法输出生成期望。固定字段按如下顺序，以竖线连接，空字符串不能省略：

```text
USG-002
ai.agent.access.page.count
2026-10-12T00:00:00Z
2026-10-12T00:00:00Z
raw
1.0
"" (count)
"" (sum)
"" (p50)
"" (p95)
"" (p99)
[]
[]
{platform=mobile-web}
COUNTER
DELTA
frontend-business-event
FRESH
2026-10-12T00:00:00Z
```

原始SHA为1e39d07dbdb828661ccd45794f5a40867823e700de223d89c6edac361e40e59c；再拼竖线及business-event:fp-event-1，期望2224d73c2fb5e51fbd6d2a7e65f61a8f56e78db54ab8a9e000e4798ee0577907。两个系统保存该同一SHA，证明system未进入指纹。另一个事件ID的事实和row42回退SHA均在测试内固定，SQL与查询实际总量2核对。timing321ms两目录ID各一事实、count1/sum321及14桶完整保留。

## 4. 回滚操作与拒绝边界

本次只在独立H2执行下列SQL。运维拟回退全局fingerprint唯一键前，应先确认目标/一致性备份/停写窗口，再执行相同只读检查；结果非空立即停止回滚，不执行DROP复合键或ADD全局键，保留结果并向前修复。结果为空仅是必要条件，不代表其他迁移、ACL及应用兼容门已经满足。本报告不授权操作共享历史库，也不提供绕过检查的DDL。

```sql
SELECT fingerprint, COUNT(DISTINCT system_key) AS system_count
FROM metric_fact
GROUP BY fingerprint
HAVING COUNT(DISTINCT system_key) > 1;
```

实际正控制仅A时0行；真实ingest追加B后1冲突行、system_count=2，重复ingest两边均DUPLICATE且总事实2。操作判定REFUSE_ROLLBACK，ddl_executed=false、automatic_ddl_gate=false。测试后的事务回滚是隔离测试清理，不是本案被拒绝的业务DDL回滚。生产MySQL与跨进程持久恢复不在该证据范围。
