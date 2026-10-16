# UNKNOWN与Trace投影独立收口审核（2026-10-14）

范围仅本包增量及TC-UI-02补签，不是整历史分支审核或生产准出。

独立审核分三轮发现并关闭：离线工具整文件SHA误阻断断点重跑；详情lazy条件卸载/下载拒绝破坏焦点与列表；投影命名索引迁移失败被schema告警吞掉、可能启动后首次查询500。各项均有有效反例后最小修复，最新启动门3/3；关闭投影保旧查询回滚。

最终独立复核：

- 精选11件、源码清单33件SHA/字节数一致；662后端/254前端before、after与current零差异。
- 实际默认fresh XML1257测试/225文件，零失败/错误/跳过；前端981/build一致。
- 正式制品原始浏览器JSON为9/9、零意外/跳过/flaky，首行3827ms/API977ms与精选一致。
- 账本仅TC-UI-02改为PASS，其他明细及OJ/LC/SP整文件SHA不变；LOCAL46=34P/12NR，合计164P/41NR/24B。
- 源码33件与精选11件独立重扫零未审命中；没有偷签REG03、OS冷端或共享部署。

出版Minor：operator-tests.log被全局日志忽略规则吞掉。已补精确.gitignore例外；git check-ignore退出1（未忽略），git status明确列为可入库untracked。只放行此精选日志，不放行tmp/test原始日志。未执行提交/推送。

结论：本包代码与证据可按批准范围收口；[报告](../../tests/observability/jiuwen-unknown-trace-projection-20261014.md)中的剩余真实业务、OS冷端、共享部署及最终历史分支审核继续OPEN。owned副本进程已按PID/可执行路径/启动UTC身份核验停止，数据与证据保存，共享栈未动。
