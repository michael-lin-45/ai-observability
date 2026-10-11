# Jiuwen SQL与部署验收入口限定审核

范围：SQL空桶boxing修复、稀疏累计反例、机器指标部署测试、VerifyMetrics入口、真实浅克隆夹具。审查者只读，无服务启停，无整包测试；不审其他会话的图摄入/安全实现，不等于完整独立整包审核。

结论：无Critical；SQL boxing窄改未发现缺陷。3项Important及1项Minor：

1. Playwright机器post异常可将Authorization令牌写入call log。假token不可达反例已证实。改为Node fetch安全传输，丢弃原异常/cause/body；假token不可达、403、200测试3/3。
2. 全历史拒收行存在不能证明本次拒收。补before/after计数增量及证据；ledger仅system/name/reason，明确不签单model归属，不签完整运维命名空间隔离。
3. status即6/7也exit0会绕过真实栈前置。补READY且7/7记录身份实际存活和CaptureMetrics门禁；旧6/7负例当前非零退出，健康正例待重建后验证。
4. 累计部署反例缺观察到的零增量。补累计不增长且旧+30离开1m窗口后要求FRESH/value0；不以此覆盖无baseline NO_DATA。

另在本轮发现本地令牌文件有说明行，读取整个文件会把说明一起带到header；修为末非空行并校验格式，不打印。上述代码/测试补正不等于新部署PASS；新全量与原生页面验证仍需实际完成。STALE当前结论口径和完整229案、客户Collector等外部门仍另行跟踪。
