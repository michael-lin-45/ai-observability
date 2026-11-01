# 主线同步与新 GitHub 推送指引（1101）

## 1. 本轮新增授权与范围

主人允许提交和推送主目录原有 AGENTS 修改，并要求最新整合结果进入 master，后续沿用开发分支。本轮先完成本地提交、master/dev-jiuwen快进及开发分支准备；新GitHub首次推送按主人要求给命令，由主人执行。旧远端不改名、不改URL、不推送；不启动遗留功能、业务窗口或改业务库。

前一批62c8ec3报告中的“原分支未移动、未推送”是其收官时事实；本轮授权后才推进本地主线，不能把旧快照当现况。既有资格来自62c8ec3的完整验证，本轮仅AGENTS和Git交付文档变化，核代码对象不变后复用，不重复跑上千测试。

## 2. 分支和双Agent约定

| 分支 | 职责 | 当前使用 |
| --- | --- | --- |
| master | 稳定主线，阶段整合验证后进入 | 同步本批统一基线，后续不直接写功能 |
| dev-jiuwen | 集成分支，汇合各任务后验证 | 本轮与master同一基线 |
| codex/jiuwen-mainline-1101 | 主Agent下一阶段开发分支 | 复用D盘整合工作树；本轮仅创建分支，不启动功能 |
| codex/integrate-dev-jiuwen-1101 | 本次整合来源 | 保留历史及来源，不再承担两Agent共写 |
| codex/jiuwen-agent-b-任务名 | 外部Agent将来分包分支 | 分配具体任务时从同一dev基线创建，当前不启动 |

两个Agent共享同一个Git仓库及基线，不共享正在写入的分支或工作树。分包前固定BASE_SHA、文件所有权、输出/缓存、端口及DB归属；独立分支也不隔离这些运行资源。各自提交，经主Agent审查与组合验证进入dev，再按准出进入master。不要继续从旧1025或旧外部分支的过期HEAD开新任务。

主目录仍有18个被旧规则屏蔽的未提交PS脚本，原件已保全、不纳入本批提交。原同路径隐藏Java测试的两项合同已被整合后的跟踪测试覆盖；为避免检出覆盖，快进前将原件移动到本地保全区，按原SHA核验。AGENTS同步声明与Cursor alwaysApply规则已对照，规则正文不增加新验收门。

## 3. 新GitHub首次推送

远端名 `github-self` 已添加，已核URL为 `https://github.com/michael-lin-45/mobile-ai-bank-demo.git`，本轮查询为空仓。无需重复remote add。

在PowerShell执行以下命令：

```powershell
git -C D:/GitHub/mobile-ai-bank-demo push -u github-self master
git -C D:/GitHub/mobile-ai-bank-demo push -u github-self dev-jiuwen
git -C D:/GitHub/mobile-ai-bank-demo push -u github-self codex/jiuwen-mainline-1101
```

逐条检查真实退出码；任一失败先停，不因出现Everything up-to-date判成功，不改用force或mirror。若首次大包推送网络失败，先核远端SHA，保留本地提交再重试，不调整全局Git配置或重新造仓。

推送后核本地与远端：

```powershell
git -C D:/GitHub/mobile-ai-bank-demo rev-parse master dev-jiuwen codex/jiuwen-mainline-1101
git -C D:/GitHub/mobile-ai-bank-demo ls-remote --heads github-self master dev-jiuwen codex/jiuwen-mainline-1101
```

首次推送前这三条本地分支应指向同一提交；推送后按分支名逐一匹配远端SHA。后续开发开始后开发分支领先master属于正常，不要求永远SHA相等。GitHub仓库Settings的默认分支设为master，后续可给master设置PR/必需检查；不把新保护规则当本轮新增开发任务。

Git分支推送传输被选提交及祖先的源码历史，不包含未提交文件、忽略目录、Maven缓存或本机运行DB，也不是构建jar的发布。原origin/GitCode继续保留；本次命令仅发布到新github-self。

## 4. 参考与回执

Git官方文档：merge --ff-only拒绝分叉、push显式分支及upstream、worktree的分支检出约束已通过Context7当前文档核对。参考 https://git-scm.com/docs/git-merge 、https://git-scm.com/docs/git-push 、https://git-scm.com/docs/git-worktree 。

本地操作回执、旧master/dev备份引用、AGENTS字节、原Java测试移动及快进检查位于 `D:/GitHub/closures/jiuwen-branch-integration-1101/promotion`。本轮不改变94案状态。
