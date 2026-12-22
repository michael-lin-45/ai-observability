# 可观测项目适用入口

- 正式开发以本仓 develop 为基线，功能分支向本仓 develop 提交 PR。main 保留稳定版本。原 mobile-ai-bank-demo 和 mobile-ai-bank-ui 仅用于历史查证与回退。
- 配套仓为 ../service-app-demo。先判断任务是否影响另一仓。涉及采集、指标、Trace、协议、依赖或联合部署时，核对两仓 AGENTS.md、实际路径、分支、HEAD 和未提交改动，分别说明影响与验证结果。目录不在同级时使用显式路径。不可访问时说明缺口，不假定两仓已同步。
- 独立构建保持单仓可用。联合检查从 ai-observability 执行 python test/split/suite.py check --app ../service-app-demo。仅在授权范围内修改各仓，按仓独立提交，避免带入他人改动。

- 本工作树涉及可观测、Jiuwen载体、制品或正式验收时，先按任务读取docs/agents/src/06-obs-project.md对应节；正式签收另读07-signoff-hardstop.md。普通文档无需起整栈。
- 可观测设计口径变化须先读现行00索引并同批更新；目录、载体、产品方向及冻结合同以06相应节为准。
- 保留L0双路径、metric_fact真值/H2 Demo权威库、MetricQueryPort与WAITING状态口径，不借规则整理改变产品设计。
- 本项目专项验收报告分生产修复、测试/证据补强、正式案净变化三栏；其他任务用日常报告。
