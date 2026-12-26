<!-- managed-rules: 2026-12-23.r2; source-sha256: 0b10f1e0878fb465a12aaf0fb335d77e1c000378d555a9c9eedae50a1fce7840; generator: 2.0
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

## 本机临时工作树、测试与阶段收尾

- 本机两仓以 `D:/CodexScratch/ai-observability/` 为统一根。先查 `git worktree list`、分支、改动和占用，优先复用兼容且空闲的资源。新临时树用 `worktrees/<短任务号>/<仓名>/`，测试、构建、调试和日志用 `runs/<阶段>/<独占批号>/<仓名>/`。并行分开写入，禁止在盘符根目录散建。工具强制路径或已冻结目录沿用原约束，登记实际位置和清理责任人。
- 阶段负责人在交接前汇总所有子任务及失败批。正式仓保留源码、测试、脱敏结论及证据索引。必要大件、原始证据与回退件归入 `archives/<阶段>/<批号>/`，敏感件限制访问。迁移先核文件数、大小、SHA-256 和可恢复性，再更新现行文档、脚本和交接入口并验链。签收原件不改写，留新旧路径映射。保留一份可复用缓存，避免重复复制。
- 阶段结束须按授权清理。先停本批进程、撤权并核残留，查提交可达性、未跟踪及忽略文件、引用和回退依赖。核实绝对路径、归属和链接目标，仅清已验证可丢弃的临时副本。临时树用 `git worktree remove` 正常移除。禁强删、按前缀批删、动在用库或他人资源。未授权、归属不明或仍有依赖的项保留列账。交付列明归档入口、清理项、实际释放量和保留原因。
- 本轮 M3 在执行期间维持原路径和资源。其他任务不得迁移、停用或清理 `D:/m3df` 及其关联工作树、进程、库、缓存和证据。待 M3 负责人确认阶段结束、交付可复核且资源无占用后，再由主控按上述流程统一归档清理。

# 可观测项目适用入口

- main 保留稳定版，功能分支从 develop 创建，PR 目标为 develop。旧仓 mobile-ai-bank-demo 和 mobile-ai-bank-ui 仅供查证与回退。
- 涉及采集、指标、Trace、协议、依赖或联合部署时，核对本仓与 ../service-app-demo 的 AGENTS.md、实际路径、分支、HEAD 和未提交改动。按仓提交并说明验证结果，无法访问时注明缺口。
- 保持独立构建。联合检查在 ai-observability 执行 `python test/split/suite.py check --app ../service-app-demo`。
- 可观测设计、制品、运行或清理查 `docs/agents/src/06-obs-project.md` 对应章节。改设计先查现行 00 索引，口径变化同批更新。
- 正式签收另读 `docs/agents/src/07-signoff-hardstop.md`。专项报告分列生产修复、测试与证据补强、正式案净变化。
