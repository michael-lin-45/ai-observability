# 1011 原生并行、时效与完整应用冷端验证

后续现行见[下一包报告](jiuwen-nextpack-clock-storage-performance-20261011.md)：新增四原案后71/134/24，默认fresh1079/197 XML、前端892/build、Java原Demo5/5及T0末次11/11。新冷端6659/10910/14728ms与本报告旧7967/10200/14673均保留，端到端性能未关闭；用户确认主机暂停导致源空档，同窗补跑不代连续稳定性。本文原审核/图/Java/STALE证据保历史，不由新报告冒称本轮全部重跑。

## 末次接续结论（覆盖下方阶段状态）

正式账本实测 **67 PASS /138 NOT_RUN /24 BLOCKED**（OJ26/53/15、T041/85/9）。新增六案是STO-01/02/07、SKEW-02/03/05；末次T0整文件10/10、1.4分钟、exit0，STO-06仅同合同切片仍未签。94/135基数不变；138个未执行案不是138个已知缺陷，也不能归入24外部门。

- 独立四Important已由真实DB RED、默认全新时间戳目录backend1064/1064（194 XML、0F/0E/0skip、exit0）及新部署回归闭环。原独立审核快照不可合并结论保留，主执行整改结果不冒称第二轮独立零问题或整包准出。
- manual084122/browser084607新制品：原Swarm/四角色5、页面1、计时1、完整原生5m指标1、SQL2、六面撤权6、冷端1，共17浏览器检查通过。完整指标1020源点、74匹配、0失败；与合成指标部署反例分轨，不签客户Collector。
- Java新后端run085340正常8/8、强终止前后各1/1，所有runner exit0。同session双Task同时活跃仅取消指定任务、跨session非流式两路并发、Trace根/列表/详情耗时隔离、日志SQL/API/UI/ACL整链均核对。终态已持久化、平台已收但源ACK丢失的恢复保持同event/sequence/payload SHA且恰一事实；不承诺任意执行中崩溃恢复或OTLP无损。
- 图合同seed14.1s，保库新进程无重发回读8.4s；截图再审B/C误标未知后补真实RED，最终带节点和证据边断言1/1、8.9s。只按绑定run/system的OBSERVED节点和前驱evidenceIds展示，缺调用span不造时长/成功/元数据，节点都执行过不证明边。超长正文仍严格system/graph/hash回读。
- T0负值页面第三轮仍9PASS/1FAIL：公共API归一层提前钳零；补完整归一链2个反例先2F→14定向通过，末次SQL/API/UI显示原负1000ms及原起止。最终全量104文件890/890、228.68s、exit0；最新build35.30s成功，保留chunk大小告警。此前888通过不代签该增量。
- 最新五页面/七Tab+STALE2/2、2.1分钟、exit0。native RUN-004有值STALE，保1历史徽章，洞察历史1/当前0、总览不参加当前异常；mbank仅当窗无数读取，不重演9月旧业务。页面矩阵与全量可与其他功能测试同机执行，不据本轮DOM耗时签性能。
- 既有隔离解释器+冻结Studio run18+新测试库重跑整个test/observability：160 PASS/36 SKIP、0F/0E、XML196、349.36s、exit0。nginx/bash等36环境跳过不算PASS、不增加正式24外门；根uv误环境的历史失败保留，未装依赖/改安全策略。

精选[reviewed证据](evidence/jiuwen-native-cold-stale-20261011/reviewed/verification-summary.json)另存，不覆旧15件；原始日志在tmp/test/jiuwen-task6，latest logs为reviewed-native-final、reviewed-java-final、reviewed-t0-final4、reviewed-graph-final2、ui-reviewed-final、ui-normalizer-frontend-full、ui-normalizer-build-final和python-observability-reviewed-final（均1011）。24外部门的输入及手工步骤见[解除指南](jiuwen-external-gates-readiness-20261011.md)。

仍待：138条完整逐案（含STO-06失败降级、其他SKEW剔除/角标/混合批、查询/安全/Studio模式等）、生产DB与多进程容量证明、生产发布包/多轮冷性能分布、任意执行中崩溃恢复，以及24外门。实际冷端已测但最新首HTTP7967ms/首屏10200ms/七Tab14673ms仍有优化空间，不宣称14秒体验已达标；物理冷盘与生产P95未验。本轮无清库、历史删除、提交推送。

完整逐案遗留已由只读生成器另存[逐条清单及原判据](evidence/jiuwen-native-cold-stale-20261011/reviewed/acceptance-remaining.json)，含138 NOT_RUN及24 BLOCKED的阻断/解除条件。OJ尚53未签，T0尚85未签；T0其中存储5、时钟5、查询7、安全11、Studio mode8、低码安全7、系统9、映射10、其他23，分组细节以导出为准，不由测试切片数估算。下一批先做STO-03/04/06失败降级配置全案和剩余SKEW（对共享库不得靠制造历史故障或切全局配置代验），然后按原判据推进查询/ACL/Studio本地通道；生产DB与24门的真实资源仍按解除指南准备。

截图核验补充：负值span行、Inspector和起止已显示原负1000ms；页头E2E仍是服务端trace包络口径（此全偏移夹具为0），本轮没有改写该口径，不能称“所有时间派生显示均已修完”。全偏移Trace包络的缺数/不可用语义归后续SKEW派生验收，不拿包络0替代原样本，也不把原样本负数用于正常时延聚合。

以下为历史阶段记录，当前状态以上段与正式账本为准。

当前正式61 PASS /144 NOT_RUN /24 BLOCKED；只有TC-ADM-05..08本轮完整证据改签，详情另见T0准入报告。以下专项不是144案整包通过。

## 已执行

- 前端新增STALE反例8F→定向42/42；无图collected全局START/END反例1F→关联19/19。最终无排除102文件873/873，exit0；build31.95s。STALE历史数保留，不参与当窗健康/阈值；副指标独立判定。
- 原平台STALE双scope1/1，24.7s：native RUN-004真实4750ms历史卡，摘要不作为当前风险/正常，洞察保持historical reference；mbank-demo只读，不重验旧业务。
- Java原Demo本地补建页面（不是上游官方独立前端）：修统一8765链接后上游Demo14/14及package。run `java-original-20261011-023353` 正常8/8、强终止前1/1、重启后1/1，exit0。真实同会话双Task及跨会话非流式两路，模型wire在release前为2；指定取消不影响另task；每路outbox/fact/turn/Trace父链、root/detail/list duration核对。终态落盘、平台已收但源ACK丢失时核ownedPID强终止，同SQLite重启稳定event/sequence/payload并最终SENT，平台恰一事实。
- 新全量栈manual021429 READY7/7，保共享历史库与账号。修正测试JSON登录为既有form合同后，冷端1/1；其后四角色+原Swarm5/5、页面矩阵1/1、洞察计时1/1、原生指标完整5m1/1、SQL累计/单位2/2、六页撤权6/6，全runner exit0（17项含冷端）。

## 冷端实测

授权ALL、24h、96指标、七Tab同snapshot；新后端/空浏览器，overview前scanCount=0，首次后=1，未用普通登录夹具预热。SQL profile，指标缓存关闭；不是Redis清缓存实验。原始证据`tmp/test/jiuwen-task6/manual-20261011-021429/browser-20261011-022011/cold/`。

| 项 | 本次值 |
|---|---|
| 首次overview HTTP（请求发出至响应头，不含前端加载） | 4351ms |
| 首屏DOM完成 | 6757ms |
| 七Tab全部完成 | 10712ms |
| Tab切换DOM | 171、695、516、395、418、470、1224ms |
| 同窗热快照HTTP两轮 | 65、44ms |
| 强制重建HTTP | 2649ms |
| 首次coverage | 96项，0 redis-cache |
| 浏览器script/link资源 | 191个 |

这是一次受控应用/浏览器冷启动，不控制OS/磁盘缓存，不是生产P95/SLO；Vite开发入口并非生产压缩发布包。初轮401未触发overview，失败证据保留；修form后仍由scan=0门验证未被预热。

### 新修后端的重复测量（不覆盖上一轮）

默认全量新manual084122/browser084607：冷端1/1、27.4s整案，scan0→1、96项/191资源、七Tab同snapshot。首次overview响应头7967ms，首屏10200ms，七Tab完成14673ms；Tab196/770/492/560/456/576/1325ms；热61/87ms，重建4988ms、Redis命中0。本轮比上一轮慢，不能挑选快值或归因为已证实的锁回归；尚未做多轮分布/生产包、磁盘冷或生产SLO签收。计时边界见表，不把HTTP头计时叫整个首屏时间。

真实图HTTP/页面seed第二轮1/1、14.1s：同hash六并发恰一created/revision1，两个异内容revision2/3，旧运行快照重放不抹增量，冲突409，长定义详情/画布未知节点正确。第一轮错误断言NodeState.status（实际state）保留。新进程回读待后续步骤，不拿同进程页面通过代签重启。

## 尚未完成

独立审核已完成，但发现4 Important，原审核结论为整包不可合并：Session不同序号并发、Topology真实事务、Run真实重放/合并、超长定义读链。真实H2反例已复现，修复后定向51/51；默认全新时间戳目录全量1064/1064、194 XML、0失败/错误/跳过、BUILD SUCCESS、exit0（`tmp/test/jiuwen-task6/independent-backend-full2-1011.log`，06:33）。首轮默认full为测试编译错误，保留失败日志，不倒签。新后端manual031416已READY，真实HTTP/重启回读及原生回归仍在执行；上面的浏览器证据为整改前后端，不能签新后端。144案继续逐案补；24外部门分类/人工准备见`jiuwen-external-gates-readiness-20261011.md`。

批量驱动脚本在第一轮READY后未推进；核对PID与命令后仅结束本轮驱动shell45904，保留状态文件登记的全部服务。后续拆开执行并逐项取证；不能把READY或单独的默认full当作整批运行完成。

## 复跑

正常栈：先`pwsh -NoProfile -File scripts/observability/restart-jiuwen-manual-stack.ps1 -Action status`核自有状态；冷端需要协商占用后由同脚本默认全量restart（normal、CaptureMetrics），不要清库。第一轮业务请求运行`verify-jiuwen-manual-stack.ps1 -MeasureColdInsight -MeasureInsightLatency -VerifyMetrics -VerifyNativeRevocation`。普通验证不可在冷端前访问大屏/洞察。

Java运行`verify-jiuwen-java-demo.ps1 -ActiveCancellation -CaptureLogs -ReliableCrash`；runner只控制自己的19304/19312/19321/19323/19324子进程并保留outbox/证据。凭据沿用私有统一密码库，不打印/提交。不要以热refresh代替冷启动、不要以strong kill试验承诺任意执行中任务恢复。
