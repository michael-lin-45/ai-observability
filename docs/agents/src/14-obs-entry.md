# 可观测项目适用入口

- main 保留稳定版，功能分支从 develop 创建，PR 目标为 develop。旧仓 mobile-ai-bank-demo 和 mobile-ai-bank-ui 仅供查证与回退。
- 涉及采集、指标、Trace、协议、依赖或联合部署时，核对本仓与 ../service-app-demo 的 AGENTS.md、实际路径、分支、HEAD 和未提交改动。按仓提交并说明验证结果，无法访问时注明缺口。
- 保持独立构建。联合检查在 ai-observability 执行 `python test/split/suite.py check --app ../service-app-demo`。
- 可观测设计、制品、运行或清理查 `docs/agents/src/06-obs-project.md` 对应章节。改设计先查现行 00 索引，口径变化同批更新。
- 正式签收另读 `docs/agents/src/07-signoff-hardstop.md`。专项报告分列生产修复、测试与证据补强、正式案净变化。
