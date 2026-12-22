<!-- managed-rules: 2026-12-23.r2; source-sha256: fd5db0bd853ed816f655e182eafb8cbfb204b60889bad7c5e8fb13a07156f382; generator: 2.0
units: 00-core.md, 13-transition.md, 15-common-entry.md, 14-obs-entry.md
Edit source units and regenerate. A path reference is a read instruction, not an automatic include. -->

# 协作边界

- 按授权执行，已批准事项不重复确认。缺必要信息、重大选型未定或超出授权时先确认。只读任务不改文件或共享资源。删除源文件须明确授权，发布、启停服务、变更数据按授权范围执行，不自动合并。
- 接续核对目录、分支、HEAD、未提交改动和停止点。并行任务明确文件和资源归属，隔离工作树、输出、缓存、端口和数据库。共享配置或全仓操作先核并发写入，发现来源不明的改动先保留并核对，不停未知进程。
- 凭据不进报告或记忆，不手改自动记忆索引。

已批准的设计和验收范围继续有效。范围或依赖变化时重核受影响的证据。

# 验证与按需阅读

- 文档自检，局部修改做定向回归，跨模块验证相关契约。打包、装载或启动问题要验证真实制品。
- 复杂变更见 `docs/agents/src/01-tier.md`。同目录中，正式报告看 `02-report.md`，故障注入、幂等与交接看 `09-efficiency.md`。
- Windows、技术文档、复杂命令和技能选择按需看 `03-terminal.md`、`04-context7.md`、`05-shell-escaping.md`、`08-skill-routing.md`。已加载的内容跳过。

# 可观测项目适用入口

- main 保留稳定版，功能分支从 develop 创建，PR 目标为 develop。旧仓 mobile-ai-bank-demo 和 mobile-ai-bank-ui 仅供查证与回退。
- 涉及采集、指标、Trace、协议、依赖或联合部署时，核对本仓与 ../service-app-demo 的 AGENTS.md、实际路径、分支、HEAD 和未提交改动。按仓提交并说明验证结果，无法访问时注明缺口。
- 保持独立构建。联合检查在 ai-observability 执行 `python test/split/suite.py check --app ../service-app-demo`。
- 可观测设计、制品、运行或清理查 `docs/agents/src/06-obs-project.md` 对应章节。改设计先查现行 00 索引，口径变化同批更新。
- 正式签收另读 `docs/agents/src/07-signoff-hardstop.md`。专项报告分列生产修复、测试与证据补强、正式案净变化。
