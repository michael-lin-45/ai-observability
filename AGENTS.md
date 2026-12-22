<!-- managed-rules: 2026-12-23.r1; source-sha256: cb63cc8f889025bfaf0173086400f2f8524242468eda75d1c09679e450af883d; generator: 2.0
units: 00-core.md, 15-common-entry.md, 14-obs-entry.md, 13-transition.md
Edit source units and regenerate. A path reference is a read instruction, not an automatic include. -->

# 协作边界

- 按用户授权执行，已批准事项不重复确认。只读任务不改文件或共享资源。发布、启停服务、数据变更须在授权内，不自动合并。
- 接续先核目录、分支、HEAD、未提交改动和停止点。保护他人改动，不停未知进程。并行时隔离写入、缓存、端口和数据库。
- 凭据不进报告或记忆，不手改自动记忆索引。

# 验证与按需阅读

- 文档检查受影响内容和链接，局部改动做定向回归，跨模块验证相关契约。打包、依赖装载或启动问题要验证真实制品。按风险和既定要求做端到端测试。
- 已加载的内容跳过。复杂变更看 `docs/agents/src/01-tier.md`，同目录下，正式报告看 `02-report.md`，故障注入与幂等恢复看 `09-efficiency.md`。
- Windows 环境、复杂命令、技术文档和技能选择分别见 `03-terminal.md`、`05-shell-escaping.md`、`04-context7.md`、`08-skill-routing.md`。

# 可观测项目适用入口

- main 保留稳定版，功能分支从 develop 创建，PR 目标为 develop。旧仓 mobile-ai-bank-demo 和 mobile-ai-bank-ui 仅供查证与回退。
- 涉及采集、指标、Trace、协议、依赖或联合部署时，核对本仓与 ../service-app-demo 的 AGENTS.md、实际路径、分支、HEAD 和未提交改动。按仓提交并说明验证结果，无法访问时注明缺口。
- 保持独立构建。联合检查在 ai-observability 执行 `python test/split/suite.py check --app ../service-app-demo`。
- 本工作树涉及可观测、Jiuwen载体、制品或正式验收时，先按任务读取docs/agents/src/06-obs-project.md对应节；正式签收另读 docs/agents/src/07-signoff-hardstop.md。普通文档无需起整栈。
- 可观测设计口径变化须先读现行00索引并同批更新；目录、载体、产品方向及冻结合同以06相应节为准。
- 保留L0双路径、metric_fact真值/H2 Demo权威库、MetricQueryPort与WAITING状态口径，不借规则整理改变产品设计。
- 本项目专项验收报告分生产修复、测试/证据补强、正式案净变化三栏；其他任务用日常报告。

在途任务保留已批准的设计和签收合同， 不追补无关文档。范围或依赖变化时重核受影响的证据，不降低既定准出要求。
