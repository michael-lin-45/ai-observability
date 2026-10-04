# B1 复核发现

- 当前分支 dev-jiuwen，HEAD 4ea1ec4，B1 主体从 a0a8935 开始，86 个文件发生变更。
- B1 报告末批声明：后端764条全绿、HTTP11项、协议多租户22项；浏览器1过1红，其余未跑。尚未在本轮重跑确认。
- 报告明确遗留 UI 无 systemKey、Session Bridge 裸身份写入、会话多命中静默择最近、浏览器 VIEWER 菜单待定性。
- 现行00记录71 v2.3 /72 v1.17，Studio轨A workflow_execution/details 是真实载体且mode=0，不得计入生产指标。
- 独立审查确认候选：启动播种未锁一次升级窗口，新账号重启可获全集；Trace授权后关联裸Session/Turn；洞察调用machine全集；REL-018派生fallback及history/trend未落scope。
- 会话残余裸查询影响tokens/agents/statistics、Bridge写路径；legacy producer回填unknown会保留双投影；MigrationIntegrityProbe把新模型合法跨系统同id也判撞号。
- 账本实测：OJ94条中PASS2/BLOCKED2/未填90；T0 135条PASS2/未填133；SP8条全部未填。汇总表仍骨架，与明细状态未同步。
- OJ-IDENT-01及QRY-09签收范围大于目前脚本断言范围；脚本造协议报文不是运行Jiuwen原始应用。
- 前端scope字段无消费；VIEWER真实权限包含OBS_DISPLAY_CONFIG_READ，因此“管理组必须完全消失”断言不符合现有权限目录；失败snapshot顶栏为e2e-admin，不能证明VIEWER可见所有管理项。
- 本轮AuthShell/permissionModel定向29/29通过，文档列数体检exit0；后端无排除全量764/0/0/0 BUILD SUCCESS，149 XML总数与控制台一致。
- 审核报告已输出：docs/reviews/observability/openJiuwen-B1进展与质量复核-20261003.md。建议先B1-Ra授权安全→Rb身份迁移→Rc共享UI，再恢复B2真实上游/receipt/Studio后端探针。

## 方案同步后的补充事实/裁决

- Snapshot内存record/cache与真正的insight_finding_audit持久表分开；本期scope先贯穿，再补record/cache和既有审计表，包含eventId幂等回读授权。
- L-3按已定409并附授权候选，不是二选一；HTTP显式resolve-link入口302，JSON详情200加canonicalUrl，兼容现有restoreSessionId并保留obs basename。
- Demo业务BankController→SessionBridge→SessionEvent.create源码固定mobile-ai-bank-agent；不能由此声称当前进程成功投递，也不能直接回填所有unknown历史。
- L-8共享前端维度消费、L-9 Bridge写路径本期P1、L-10正确viewerPage干净库定性分别登记。
- 当前账本重算OJ94：PASS1/BLOCKED3/未填90；T0135：PASS1/NOT_RUN1/未填133；SP8此前未填且本轮未跑。

## L8～10施工落点核实

- AuthUserResponse未提供系统授权集合；需在现有auth/me作最小附加投影，而非前端拿全目录自己猜授权。
- MetricBatchQueryRequest无systemKey，queryBatch硬用authorizedSystems(null)；client响应拦截器只返回body.data，丢meta.applied_systems。L8必须同时处理这两个接口缺口。
- 旧POST /api/v1/sessions现有OBS_ADMIN_DIAGNOSTICS与CSRF，是人类诊断入口；机器入口为sessions/events、独立IngestTokenFilter。L9不能把两个安全域混为一谈。
- SessionService旧upsert直接累加turnCount/tokens并写不带system/producer的turn；仅给findBySessionId加谓词不够，还要复用canonical event ingest幂等投影、去掉双写。
- Sidebar已先filterAccessibleRoutes再分组；VIEWER真实含DISPLAY_CONFIG_READ。L10固定修错误测试断言，另按主体明确的菜单/路由/API负例决定实际缺陷修复，不能先撤销配置读权限。
