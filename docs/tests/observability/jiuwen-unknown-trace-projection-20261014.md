# UNKNOWN诊断与Trace投影开发/副本验证报告（2026-10-14）

当前：最终默认fresh后端1257/1257、225 XML、0失败/错误/跳过，11:32、exit0，662输入SHA一致；前端981/build、254输入同。正式fresh制品部署到同一保库副本，最终浏览器9/9、exit0。只新增TC-UI-02 PASS，实测正式164 PASS /41 NOT_RUN /24 BLOCKED（OJ68/11/15、T096/30/9）；LOCAL46为34已签/12未签，共65未签=12本地/13本地依赖/22Studio后续/18外门。不声明整批遗留关闭、共享部署或OS磁盘冷端通过。

## 范围与结论

- UNKNOWN采用用户批准的独立管理员诊断区域：仅OBS_ADMIN_DIAGNOSTICS可读持久汇总/Top-N，展开懒取；普通用户无区域、无请求、直接API403，业务查询/选择器仍排除UNKNOWN。GET不flush、不DML、不返回原文/明细身份。
- UNKNOWN字面由平台兜底生成，但汇总不能归因到哪个AI。备份有77拒收行、26个未登记高码Span（edp-agent6、intent-bank-router20），12个openjiuwen名称是属性键。无证据把它们归咎或排除于某AI，详[来源核验](../../reviews/observability/UNKNOWN来源核验-20261014.md)。
- Trace新增可空候选投影及覆盖索引，保持原分类、NULL回退、各分支ACL、分页总数与MIN/MAX排序。新实体持久化计算，历史离线有界回填；旧查询开关保回滚。
- 静态详情引入改按需加载，保留首次打开后的Drawer、三视图及原返回身份；局部下载失败不替换列表，明确重新加载页面，支持ESC/关闭/焦点恢复。原“查看”为不可聚焦span，已最小换原生button。

## 有效反例与核验

- UNKNOWN真实HTTP缺入口4F/0E→4/4；缺独立UI区3F→修复。组件夹具错误另列，不冒称产品缺陷。
- 投影实际SQL读取预算8例1F→绿；回填/hook反例后修。旧LIKE允许空tool.name的闭引号满足单字符通配，投影保持旧候选超集，不由此签真实工具业务案。
- 候选前置索引只建立仍20153扫描；显式限定该索引后103。真实大副本两分支14189/1扫描，SQL314/129/79ms，页内81行读取60ms；这些仅诊断，不代首屏。
- 独立审核发现schema吞错可绕过查询前提：索引DDL失败/同名错序2F/0E→只读启动门3/3，关闭投影保旧查询回滚。校验在ApplicationRunner内，异常阻止READY；端口已监听不等于READY。
- 离线工具5/5：原备份断点重跑、二次幂等、物理只读预检、源追加/模式漂移拒绝、真实schema查询扫描预算。
- 前端最终112文件981/981，build成功；254输入前后SHA一致。先前休眠期978/980、后续等待超时和审核中止轮保留，不作为最终通过。
- 正式fresh副本真实浏览器9/9：UNKNOWN正反2、详情按需/失败/深链/焦点4、原性能3。Trace首行3827ms、列表API977ms、仅1次列表请求，原5秒门槛未放宽。迭代9/9的3895/1162ms保留为阶段结果；最终轮性能亦在功能案之后，明确不是OS磁盘冷端。

原失败7089ms和7161ms保留；18:36～19:27用户确认休眠/暂停或明显卡顿，相关时长排除性能签收，不删除失败。TC-UI-02已按明确判据和最终证据更新；其余OJ/T0明细行SHA、LC/SP整文件SHA均不变。REG03仍缺原102完整全绿及真实RAG/REL-018/旧图/可信receipt前提。

精选证据见[evidence清单](evidence/jiuwen-unknown-trace-20261014/evidence-manifest.json)、[正式后端](evidence/jiuwen-unknown-trace-20261014/backend-final.json)、[正式浏览器](evidence/jiuwen-unknown-trace-20261014/browser-final.json)、[UNKNOWN管理员](evidence/jiuwen-unknown-trace-20261014/unknown-admin.json)与[普通用户](evidence/jiuwen-unknown-trace-20261014/unknown-viewer.json)。完整日志在tmp/test/jiuwen-next13-20261014，正式目录target-20261014-133431；两次因后续选路/独立审核返工而中止的全量不算最终证据。

## 保库及运行边界

本轮只使用owned acceptance-copy，不启停共享9090/8765/Swarm，不改另一AI银行载体。冻结备份物理SHA复核仍为512A9CFB6B50E4493A68523C2890CBF5E46F58BA399321363D3B6FC53F4919D1。434490行回填、435批，源列逻辑SHA前后均为15b2d391610558078dbe1cca07202f564377f6b72fe7d3e5f0324ff36d78703f，NULL剩0、2121组候选全量MIN/MAX等价。

可复跑入口为[scripts/observability/backfill-trace-candidates.ps1](../../../scripts/observability/backfill-trace-candidates.ps1)：默认只读预检，Apply只接受本仓tmp/test离线副本及独立原备份；源追加/模式漂移拒写，失败只回滚当前批。先交付索引再启用查询；投影开启缺指定索引/错序时不得READY，关闭`observability.trace.candidate-projection-enabled`恢复旧查询，不删除源事实或投影。当前工具明确拒绝共享/生产库，不能直接拿它在线迁移。

共享保库部署尚待启停窗口确认；原生Spring/RAG/REL-018/receipt、Java其余原案、OS冷端、完整REG03与整历史分支独立审核均未由本包代签。独立审核仅关闭本包实现与启动门问题。
