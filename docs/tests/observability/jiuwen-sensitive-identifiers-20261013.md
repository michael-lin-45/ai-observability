# Jiuwen 敏感图身份 fail-closed 验证报告

日期：2026-10-13

分支：`dev-jiuwen`（保留工作区现有 dirty 状态；未提交、未推送）

范围：TOPO-EXEC-03 / 72 N.31（OJD-63）工程子任务。
结论：TOPO-EXEC-03工程子包完成代码、自动化、保库部署、共享平台隐私浏览器合同与原应用回归。没有新增正式签收ID；正式仍125 PASS / 80 NOT_RUN / 24 BLOCKED。

证据入口：[31件精选及SHA清单](evidence/jiuwen-sensitive-identifiers-20261013/manifest.json)、[部署/原应用汇总](evidence/jiuwen-sensitive-identifiers-20261013/closure-summary.json)、[正式复跑入口及四次历史检查](evidence/jiuwen-sensitive-identifiers-20261013/entrypoint-proof.json)。

## 变更与安全合同

- 统一识别当前 PII mask 会改写的图、运行、节点、执行和前驱身份；当前掩码输出形态也视为歧义身份。静态拓扑、Graph Run 与 SessionEvent 可靠事实写入口在持久化前拒绝，固定返回 `GRAPH_IDENTIFIER_SENSITIVE`，不回显入参。
- OTLP Trace 继续摄入；敏感身份只存既有掩码结果，并附加可信内部marker `SENSITIVE_ID_REDACTED`。客户端不能伪造该marker。
- Trace 查询对内部marker、历史未掩码敏感值、历史掩码输出形态失败关闭；不按掩码后的字符串与静态图或Graph Run精确绑定，不投影可能包含敏感身份的历史图定义/业务Run。安全原因由 `graphDefinitionUnavailableReason` 投影，UI解释为已脱敏、不能精确关联、仅显示已采集调用。
- 不关闭脱敏、不落明文身份、不迁移或清理历史数据、不改ACL，不引入HMAC/密钥化canonical ID。

## 自动化验证

| 检查 | 结果 | 证据 |
|---|---|---|
| 初始RED | 有效失败已记录 | 被测写入口原先接受敏感身份，旧掩码碰撞可能被当作精确ID；详情无法区分安全降级和上游缺图 |
| 首轮四类定向后端 | 34/34通过 | `IngestMaskingBoundaryTest`、`GraphIngestRulesTest`、`SessionEventIngestServiceTest`及当时11条HTTP用例；追加后的12条HTTP复验见下行，两轮不累计 |
| 隔离HTTP→SQL→Trace，含超长定义 | 12/12通过 | `StaticTopologyBindingHttpAcceptanceTest`；大于8192字符的敏感内联定义未新增 `graph_topology` 行，Span只存掩码引用/marker，原始敏感字面值不在响应/属性中 |
| 前端敏感降级组件 | 7/7通过 | `GraphRunView.collected.test.jsx` |
| 前端全量 | 109文件、956/956通过 | `npm test` |
| 前端构建 | 通过 | `npm run build`；Vite给出既存的大chunk提示，不影响exit 0 |
| 后端默认fresh全量 | 1198/1198通过，0失败/错误/跳过 | `observability/backend`执行 `.\mvnw.cmd -o test`；exit 0；212份Surefire XML位于 `tmp/test/maven-targets/observability-backend/target-20261013-034748/surefire-reports/` |
| 部署后隐私浏览器合同 | 4/4通过，复跑入口再次4/4 | 固定拒收零写、敏感节点降级、超长定义不归档、普通安全ID精确图；两轮不累计为八案 |
| 原Swarm及相关回归 | 9/9通过 | 四角色登录4、原UI可靠事件对账1、五页面七Tab矩阵1、原生指标1、部署指标合同2；实际原UI回复 `NATIVE_UI_OK` |
| Java当前仓Demo及相关回归 | 7/7通过 | Demo UI、原HTTP/SSE可靠事件与Trace/Replay、真实Collector日志/SQL/API/页面/ACL、取消路由和两条合成日志合同；UI为本地仓新增Demo页面 |
| 新栈原生指标双跑 | 843源点、71项匹配、0失败 | 完整300秒窗口，源窗口闭合后查询；未映射族与缺来源保留原状态，不是客户Collector证明 |
| 保库与源文件 | 通过 | 847802368字节离线副本SHA相等；604旧会话/1405旧轮次四检查内容SHA同；866件部署前输入收尾SHA同 |
| 汇总校验修复 | RED三失败→14/14通过 | ACCEPT-1013-01；陈旧组/合计/探针汇总均能被拒绝；剩余矩阵工具10/10及秘密扫描器合同通过 |
| 文档/账本检查 | 通过 | `python scripts/observability/table_pipe_audit.py`；`python test/observability/acceptance_ledger.py --check` |
| 差异空白检查 | 通过 | `git diff --check`（本包触及文件范围） |

## 验收账本补正

收尾发现OJ-TRACE-05明细已PASS而汇总陈旧，旧 `--check` 未核对汇总。现已增加只读逐组/合计校验，并只将OJ汇总从42 PASS/37 NOT_RUN改为明细实际43/36。四套账本全部逐案行的SHA保持相同；未重新签任何案。OJ为43/36/15，T0为82/44/9，总计125 PASS、80 NOT_RUN、24 BLOCKED；专项/T0/SP分母仍分别94、135、8。

## 复跑方法

在仓库根目录以PowerShell 7运行。当前保库栈为 `manual-20261013-152801`，平台 `http://127.0.0.1:8765/`、原Swarm `http://127.0.0.1:18767/`，末次只读状态核实READY7/7。脚本自动从同一密码库加载运行时凭据，不需要把密码/token放进命令或聊天。

```powershell
pwsh -NoProfile -File scripts/observability/restart-jiuwen-manual-stack.ps1 -Action status
pwsh -NoProfile -File scripts/observability/verify-jiuwen-graph-privacy.ps1
pwsh -NoProfile -File scripts/observability/verify-jiuwen-manual-stack.ps1 -VerifyMetrics
pwsh -NoProfile -File scripts/observability/verify-jiuwen-java-demo.ps1 -CaptureLogs
```

三个验收入口串行运行。图隐私脚本只使用已经READY的栈，写入显式合成验证事实；产物限定全新的 `tmp/test` 目录，拒绝覆盖旧产物。自行重启后若需要图发布合同，启动后端须显式授权 `OBS_INGEST_SYSTEMS=native-jiuwen`，该机器授权只覆盖验证来源。Java入口会启动并在结束后停止自己登记的辅助服务，观测/Swarm栈留运行。旧READY记录不代表进程仍存活，先用status核验。

## 验收边界与后续

- 隔离H2和共享平台HTTP/SQL/浏览器均已验证。共享库新增的是本次显式合成合同、原应用新回合及测试身份；备份后的历史会话/轮次未修改或删除。
- 图隐私四案是合成平台合同，原Swarm/Java用本机确定性模型验证常规业务链；尚未运行上游应用直接提供敏感ID图定义的真实业务案，不将两类证据混作该证明。
- 不新增正式验收ID，不扩大OJ-TOPO-05原有签收范围。31件精选扫描0命中，原始敏感测试字面值不在精选文本证据中；大chunk、NO_COLOR与临时runner的Node shell调用提示保留，不作为性能或零warning声明。
- 当前上游若必须使用会命中PII规则的ID，将无法精确关联动态图；业务Trace和调用森林仍可查看。若未来要求此类ID精确关联，应另立密钥托管、轮换、跨入口canonicalization、存量迁移与安全审查方案。
- 启动wrapper后台管道的退出未断言；独立进程身份READY7/7和新版实际HTTP/UI已验证。作者本包审读与全量回归不替代最终独立整分支审核。
- 后续继续旧AuthShell偶发、MAPE-01口径收口、洞察/真实依赖/完整冷端性能、Studio可信来源及生产DB/query/UI、客户Collector与Finance外部门、剩余逐案验收和最终独立整包审核。
