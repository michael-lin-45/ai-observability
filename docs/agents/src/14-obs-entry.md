# 可观测项目适用入口

- main 保留稳定版，功能分支从 develop 创建，PR 目标为 develop。旧仓 mobile-ai-bank-demo 和 mobile-ai-bank-ui 仅供查证与回退。
- 涉及采集、指标、Trace、协议、依赖或联合部署时，核对本仓与 ../service-app-demo 的 AGENTS.md、实际路径、分支、HEAD 和未提交改动。按仓提交并说明验证结果，无法访问时注明缺口。
- 保持独立构建。联合检查在 ai-observability 执行 `python test/split/suite.py check --app ../service-app-demo`。
- 本工作树涉及可观测、Jiuwen载体、制品或正式验收时，先按任务读取docs/agents/src/06-obs-project.md对应节；正式签收另读 docs/agents/src/07-signoff-hardstop.md。普通文档无需起整栈。
- 可观测设计口径变化须先读现行00索引并同批更新；目录、载体、产品方向及冻结合同以06相应节为准。
- 保留L0双路径、metric_fact真值/H2 Demo权威库、MetricQueryPort与WAITING状态口径，不借规则整理改变产品设计。
- 本项目专项验收报告分生产修复、测试/证据补强、正式案净变化三栏；其他任务用日常报告。
