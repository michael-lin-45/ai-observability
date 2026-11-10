<!--
性质：交接书（一次性文档），不是生效规则，不参与生成，不可作为部署依据。
对象：接手“跨 coding agent 工具规则承载”这条线的通用助手。
日期：2026-11-04。本文件只写事实与状态，不含建议稿正文。
-->

# Agent 规则线交接书

## 0. 一页结论

- 这条线的产物全部是**草案**：6 个源单元 + 14 份按工具拼装的草案 + 索引 + 生成模型说明，均在本工作树 `docs/agents/` 下。
- **未部署**：没有改任何工具目录里的生效文件，没有写记忆，没有 commit，没有 push。
- 上一轮独立复核判定**暂不具备部署条件**，理由集中在三类：Codex 替换型草案净删除现行条款、CodeBuddy 落点与官方结构不符、旧 `.mdc` 与新分档口径冲突未同批处理。逐条现状见 §4。
- 除“Trae 工作区 `AGENTS.md` 注入”一项外，所有载体的“实际加载验证”和“行为验证”都是 NOT_RUN。

## 1. 这条线管什么

- **范围**：跨 coding agent 工具的规则承载，覆盖 Codex、Cursor、Trae、WorkBuddy（CodeBuddy）、Qoder 五类工具。
- **三分机制**：人工维护的规则与项目知识进仓版本化，是唯一源；各工具自动积累的记忆只读盘点、只用官方接口写；本轮任务进度与验收状态留在 `docs/plans/`、`docs/tests/` 与任务交接文件，不进规则。
- **设计意图**：仓内唯一源 + 生成器 + 漂移检查。源单元每段全文只写一处，按目标组合拼装成各工具文件；生成物带“托管生成”文件头，禁止手改；漂移靠“从源渲染到临时目录再比对”判定缺失、过期、手改。当前**只写了设计与判据，没有实现生成器**。
- **不在范围内**：业务代码、可观测设计口径正文、验收账本。规则线只引用这些，不改这些。

## 2. 现有资产清单（路径与行数均为实测）

| 资产 | 绝对路径 | 实测行数 | 说明 |
|---|---|---|---|
| 规则修订建议稿 | `d:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102/docs/reviews/Jiuwen-Java高码-AGENTS规则修订建议-1104.md` | 884 | v3 置顶为现行，v2 与 v1 保留在下文作历史，改稿只认 v3 |
| 源单元 00 | `.../docs/agents/src/00-core.md` | 35 | 授权边界、不覆盖他人改动、并行、长期规则与交接分离 |
| 源单元 01 | `.../docs/agents/src/01-tier.md` | 45 | 分档矩阵（7 列）、触发条件、七要素按档减负、两类复用语义 |
| 源单元 02 | `.../docs/agents/src/02-report.md` | 27 | 报告真实性、状态原样、三栏仅限本项目专项、分层不互证 |
| 源单元 03 | `.../docs/agents/src/03-terminal.md` | 20 | pwsh 7 与 Microsoft.Coreutils、代理 Shell 自愈、失败处理 |
| 源单元 06 | `.../docs/agents/src/06-obs-project.md` | 55 | 文档存放、口径索引、构建输出、冻结与运行证据、七要素、磁盘治理 |
| 源单元 07 | `.../docs/agents/src/07-signoff-hardstop.md` | 12 | 8 条签收硬停短句 |
| 草案索引 | `.../docs/agents/drafts/INDEX.md` | 56 | 14 份草案的目标路径、官方出处、四列状态、行数 |
| 生成模型说明 | `.../docs/agents/README.md` | 53 | 三层机制、源与生成物、版本标识、漂移检查判据（无代码） |
| 草案 codex/AGENTS.md | `.../docs/agents/drafts/codex/AGENTS.md` | 194 | 目标仓根 `AGENTS.md`，组成 00+01+02+03+06 |
| 草案 codex/AGENTS.global.md | `.../docs/agents/drafts/codex/AGENTS.global.md` | 138 | 目标 `C:/Users/Administrator/.codex/AGENTS.md`，组成 00+01+02+03 |
| 草案 cursor 常驻 | `.../docs/agents/drafts/cursor/.cursor/rules/core.mdc` | 46 | `alwaysApply: true`，底线与 5 行分档摘要，含读取条件 |
| 草案 cursor 专项 | `.../docs/agents/drafts/cursor/.cursor/rules/obs-signoff.mdc` | 84 | glob 限定 `docs/specs/observability`、`demo`、`docs/tests` |
| 草案 cursor 按需 | `.../docs/agents/drafts/cursor/.cursor/rules/workflow.mdc` | 85 | Agent Requested，01 细节 + 02 |
| 草案 cursor 用户级 | `.../docs/agents/drafts/cursor/user-rules.md` | 23 | 目标用户级目录，加载方式标“未验证” |
| 草案 trae 项目 | `.../docs/agents/drafts/trae/project_rules.md` | 173 | 目标 `.trae/rules/project_rules.md`，本机无该目录 |
| 草案 trae 用户级 | `.../docs/agents/drafts/trae/user_rules.md` | 38 | 目标 `C:/Users/Administrator/.trae-cn/user_rules.md`，声明取代旧 27 行稿 |
| 草案 workbuddy core | `.../docs/agents/drafts/workbuddy/.codebuddy/rules/core.md` | 89 | 平铺文件，与官方目录结构不一致 |
| 草案 workbuddy 专项 | `.../docs/agents/drafts/workbuddy/.codebuddy/rules/project-obs.md` | 76 | 06 + 07 |
| 草案 qoder core | `.../docs/agents/drafts/qoder/.qoder/rules/core.md` | 89 | 目标 `.qoder/rules/core.md` |
| 草案 qoder 专项 | `.../docs/agents/drafts/qoder/.qoder/rules/project-obs.md` | 76 | 06 + 07 |
| 记忆指针 项目级 | `.../docs/agents/drafts/memory/project-memory-entry.md` | 10 | 指针型条目，交记忆接口写入，本轮不写 |
| 记忆指针 用户级 | `.../docs/agents/drafts/memory/user-profile-entry.md` | 10 | 同上 |

注：任务下发时写的是 `docs/agents/INDEX.md`，实际落点是 `docs/agents/drafts/INDEX.md`，以磁盘为准。

## 3. 事实矩阵

四列口径：**官方支持**看该工具官方文档是否承认这种载体；**本机文件存在**只看文件在不在；**实际加载**只看有没有本轮实测证据；**行为验证**只看有没有观察到条款改变工具行为。后两列没有实测一律 NOT_RUN。

| 载体 | 官方支持 | 本机文件存在 | 实际加载 | 行为验证 |
|---|---|---|---|---|
| Codex 仓根 `AGENTS.md` | 是（AGENTS.md 机制） | 是，236 行，哈希前缀 00B8AC6A2F5B | NOT_RUN（本会话未以 Codex 身份实测） | NOT_RUN |
| Codex 用户级 `.codex/AGENTS.md` | 是（官方全局规则文件） | 是，191 行，哈希前缀 834493E61A79 | NOT_RUN（草案未替换，未做对比加载） | NOT_RUN |
| Cursor 项目级 `.cursor/rules/` | 是（Always、Auto Attached、Agent Requested、Manual 四种） | 是，现有 `dev-lifecycle.mdc` 16 行、`signoff-evidence-gates.mdc` 32 行 | NOT_RUN（草案未部署；现有两份的加载未逐条实测） | NOT_RUN |
| Cursor 用户级规则目录 | 部分（目录存在；当前版本是否读取该目录未核验） | 是，`dev-lifecycle.mdc` 15 行、`pwsh-coreutils.mdc` 17 行 | NOT_RUN | NOT_RUN |
| Trae 工作区 `AGENTS.md` | 是（工作区规则） | 是，236 行 | 已验证：本会话注入工作区规则 | NOT_RUN |
| Trae 项目级 `.trae/rules/` | 未核验（未找到官方出处） | 否，本机尚未配置 | 尚未配置、加载 NOT_RUN | NOT_RUN |
| Trae 用户级 `.trae-cn/user_rules.md` | 未核验 | 是，27 行旧复制稿 | NOT_RUN | NOT_RUN |
| WorkBuddy 项目级 `.codebuddy/rules/` | 是，官方为“每条规则一个文件夹且含 RULE.mdc” | 否，本机尚未配置 | 尚未配置、加载 NOT_RUN | NOT_RUN |
| WorkBuddy 记忆 | 是（官方记忆接口） | 是，`.workbuddy/MEMORY.md` 260 行 | NOT_RUN（本轮不写记忆） | NOT_RUN |
| Qoder 项目级 `.qoder/rules/` | 是（官方 rules 目录） | 否，本机尚未配置 | 尚未配置、加载 NOT_RUN | NOT_RUN |
| Qoder 记忆 | 是 | 是，`.qoder/memory/MEMORY.md` 4 行 | NOT_RUN | NOT_RUN |

## 4. 独立复核阻断清单（接手方先看这一节）

> 口径说明：上一轮复核以会话输出给出，未落盘为独立文件；本节按复核结论与当前文件**逐条重建**，编号 B-01 至 B-10 为本轮重建编号，每条都给了可复核的文件:行。若主人手上有原始 10 条原件，以原件编号为准做一一映射。

| 编号 | 阻断内容 | 状态 | 文件:行依据 | 影响 |
|---|---|---|---|---|
| B-01 | Codex 仓根草案净删除现行 §2.1 代码与载体目录、§3 本仓已锁定产品方向（v3） | 未返修 | `AGENTS.md#L34-L50`；草案 `docs/agents/drafts/codex/AGENTS.md#L140-L189` 的 06 只有文档存放等 6 节，无对应节 | 直接替换会丢掉 demo 载体定性与 L0 双路径等约束 |
| B-02 | Codex 仓根草案净删除 §4 操作细则：表格竖线纪律、IPv4 形态扫描规则、新增文档编号登记 | 未返修 | `AGENTS.md#L51-L76`；草案对应节 `docs/agents/drafts/codex/AGENTS.md#L158-L165` 只保留索引同步与实测数字 | 表格丢单元格与密钥扫描误命中会复发 |
| B-03 | Codex 仓根草案净删除 §5.2 POM 模块集合与 M2 仓储细则、§5.4 create-only 与凭据扫描、§6.4 幂等语义、§6.7 至 §6.9、§6.11、§6.13 细则 | 未返修 | `AGENTS.md#L106-L115`、`#L128-L136`、`#L175-L230`；草案 `docs/agents/drafts/codex/AGENTS.md#L166-L193` 只留摘要 | 签收细节被压缩成短句，原有判据不可执行 |
| B-04 | Codex 全局草案替换 `.codex/AGENTS.md` 会净删除现有四块：Context7、Shell 转义规范、修复效率与验收证据、Skill 路由 | 未返修 | `docs/reviews/Jiuwen-Java高码-AGENTS规则修订建议-1104.md#L193-L213`；草案 `docs/agents/drafts/codex/AGENTS.global.md#L1-L138` 只含 00 至 03 | 全局侧原有可用条款消失，且无去向登记 |
| B-05 | WorkBuddy 落点与官方结构不符：官方为每条规则一个文件夹且含 `RULE.mdc`，草案为平铺 `core.md` 与 `project-obs.md` | 未返修 | `docs/agents/drafts/INDEX.md#L38-L39`；`docs/agents/drafts/workbuddy/.codebuddy/rules/core.md#L4` | 即使部署也可能不被识别，等于假加载 |
| B-06 | Trae 项目级落点 `.trae/rules/project_rules.md` 无官方出处，本机无该目录 | 部分 | `docs/agents/drafts/INDEX.md#L36` | 已标 NOT_RUN，但落点本身未定，不能部署 |
| B-07 | Cursor 用户级 `user-rules.md` 落点与读取未验证，且与仓内 `.mdc` 同题材并存，无合并或退出决策 | 部分 | `docs/agents/drafts/INDEX.md#L35`；`docs/agents/drafts/cursor/user-rules.md#L4-L6` | 双份规则同时生效会冲突，或一份完全不生效 |
| B-08 | `.cursor/rules/dev-lifecycle.mdc` 的无条件设计门未同批处理，与新分档冲突 | 未返修 | `.cursor/rules/dev-lifecycle.mdc#L8`、`#L11`；对照 `docs/agents/src/01-tier.md#L11-L17` 档 1 与档 2 不写设计文档 | Cursor 侧 alwaysApply 会继续强制所有任务先写设计 |
| B-09 | `INDEX.md` 缺“净删除登记”与“跨载体重复登记”两列，无法拦截对现行规则的静默删除 | 未返修 | `docs/agents/drafts/INDEX.md#L28` 表头只有 9 列，无删除或重复列 | B-01 至 B-04 这类删除在索引上不可见 |
| B-10 | `.trae-cn/user_rules.md` 旧 27 行复制稿只写了“取代旧版”，替换与备份步骤未进入部署序列 | 部分 | `docs/agents/drafts/trae/user_rules.md#L11`；旧稿实测 27 行见 `docs/reviews/Jiuwen-Java高码-AGENTS规则修订建议-1104.md#L41` | 直接覆盖无备份，回滚成本高 |

状态统计：**未返修 7 条**（B-01、B-02、B-03、B-04、B-05、B-08、B-09）；**部分 3 条**（B-06、B-07、B-10）；已返修 0 条。

不属阻断但已落地、接手方不必重做的三项：七要素按档减负（`docs/agents/src/01-tier.md#L29-L33`）、复用语义拆两类（`docs/agents/src/01-tier.md#L36-L38`）、三栏仅限本项目专项验收（`docs/agents/src/02-report.md#L20-L21`）。

## 5. 已裁决与待裁决

| 事项 | 裁决方 | 现状 | 卡住什么 |
|---|---|---|---|
| 个人全局规则改写授权与备份方式 | 主人 | 未裁决。涉及 `C:/Users/Administrator/.codex/AGENTS.md`（191 行）、`C:/Users/Administrator/.trae-cn/user_rules.md`（27 行）、`C:/Users/Administrator/.cursor/rules/` 下两份（15 行与 17 行） | B-04、B-07、B-10 不能动，全局侧只能留草案 |
| 示例参考目录是否定为 `docs/agents/references/` | 主人 | 未裁决，当前不存在该目录 | 终端样例、Skill 路由样例这类“示例而非条款”的内容没有落点，只能暂不进源单元 |
| bank-i18n 树的执行人与范围 | 主人 | 未裁决。该树 `AGENTS.md` 51 行，仅 §1 至 §3 | 跨树同步无人认领，三棵树语义一致无法收口 |
| 是否允许向 WorkBuddy 与 Qoder 写指针型记忆 | 主人 | 未裁决，两份记忆指针草案已就绪但未写 | 记忆接口落地悬空，两工具只能靠项目规则文件 |
| 生成器是否本期实现 | 主人 | 未裁决，`docs/agents/README.md#L28-L38` 只写判据不写代码 | 漂移检查停留在设计，无法自动判红 |

## 6. 未部署声明

- 全部草案只在 `d:/GitHub/worktrees/mobile-ai-bank-demo-observation-1102/docs/agents/` 下，**未移植到任何工具目录**。
- 未改 `C:/Users/Administrator/.codex/AGENTS.md`（仍 191 行）、未改 `C:/Users/Administrator/.trae-cn/user_rules.md`（仍 27 行旧稿）、未改 `C:/Users/Administrator/.cursor/rules/` 下任何文件。
- 未新建 `.trae/rules/`、`.codebuddy/`、`.qoder/`，也未改仓内 `.cursor/rules/` 的 `dev-lifecycle.mdc` 与 `signoff-evidence-gates.mdc`。
- 未写任何记忆文件；两份记忆草案只是文本，未调用任何记忆接口。
- 未 commit、未 push；本线只有未跟踪的新增文件。

## 7. 接手须知（硬约束）

1. **不得覆盖他人工作树或全局文件**。跨树、跨用户目录的写入要单独授权，并先说明目标路径与影响。
2. **改动前备份**。全局文件与用户级规则目录属不可再生资产，先复制到独立目录并记录哈希，再改。
3. **先出草案再审核**。任何条款改写先落 `docs/agents/drafts/`，经复核后才谈部署；部署是独立动作。
4. **引用不等于加载**。文件里写“见 AGENTS.md 某节”不会让工具加载那节；需要生效的条款必须写进该工具真正会读的文件。
5. **改项目规则与改全局规则分开授权**。项目级可随仓版本化，全局级涉及其他项目，不能顺带一起改。
6. **状态列如实写**。没有实测的加载与行为验证写 NOT_RUN，不写“已验证”；本机没配置写“尚未配置、加载 NOT_RUN”，不写“没有载体”。

## 8. 下一步

| 顺序 | 动作 | 准出 |
|---|---|---|
| 1 | 先向主人取回或确认原始 10 条阻断清单，与本表一一映射 | 编号对齐，状态无歧义 |
| 2 | 补 `INDEX.md` 两列：净删除登记、跨载体重复登记 | B-09 关闭，后续删除可见 |
| 3 | 返修 codex 两份草案：为每一条被删条款写“取代、迁移或保留”的去向，全局四块写去向 | B-01 至 B-04 关闭 |
| 4 | 定 WorkBuddy 落点与 Trae 项目落点，必要时改目录结构 | B-05、B-06 关闭 |
| 5 | 同批处理 `dev-lifecycle.mdc` 与 `signoff-evidence-gates.mdc`，保持与新分档一致 | B-08 关闭 |
| 6 | 逐工具部署，每部署一例就补“实际加载”与“行为验证”证据 | 状态从 NOT_RUN 变为实测 |

**唯一下一步**：返修 `docs/agents/drafts/codex/AGENTS.md`，为 B-01、B-02、B-03 涉及的全部被删条款补写“取代、迁移或保留”的去向，并在 `INDEX.md` 增加净删除登记列；本步只改草案，不部署、不 commit。

## 9. 自检

- 表格列数体检：在仓库根执行下述命令，本轮结果见本节末行。

```
python scripts/observability/table_pipe_audit.py
python scripts/observability/table_pipe_audit.py "docs/reviews/Jiuwen-Java高码-Agent规则线交接书-1104.md"
```

- 本轮结果：默认范围与定向 `docs/reviews/*.md` 加 `docs/agents/**/*.md` 两轮均为“合计真缺陷行 = 0”，**退出码 0**（2026-11-04）。
- 本文件表格单元内无裸竖线；含管道语义处已改为文字表述或移到表外代码块。
- 行数、文件存在性、哈希前缀均来自本轮实测或已落盘复核记录，未凭记忆引用。
