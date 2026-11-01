# dev-jiuwen 与 Jiuwen修复线：隔离整合及组合验收

## 1. 单元、来源与权限

主人最新明确范围：本任务只整合两条开发线、核查其它本地分支是否已有覆盖、清理本对话旧活动清单并修正gitignore；不做任何遗留功能开发。当前只做本地独立整合与验证，不推送远端，不移动原dev/topic分支，不覆盖主目录未提交内容，不操作业务数据库。整合分支通过不自动签收任何正式业务案。

- 整合worktree：`D:/GitHub/worktrees/mobile-ai-bank-demo-integration-1101`。
- 整合分支：`codex/integrate-dev-jiuwen-1101`。
- dev输入：`faa89e7e4d1b2f6dd322599f14f4f2262e8eec94`。
- Jiuwen输入：`56f6dba3cc2ffc058fe1ef19b4bcd50b1c20ca2c`。
- 原dev与Jiuwen工作树均保持原位置和原HEAD；主目录AGENTS未提交修改单独备份，不直接混入本合并。
- 本地保全：`D:/GitHub/closures/jiuwen-branch-integration-1101`内inputs.json、两个refs/backup引用、验证通过的bundle、原AGENTS字节与binary patch。该目录不上传，不包含业务DB备份。

责任层：共享平台与工程集成。允许修改本独立树的真实冲突文件、必要兼容修复/回归和本批报告；无必要不整理未冲突内容，不因长历史就逐提交重复跑全套。不改Core/Runtime/Solution独立源仓，不改旧冻结候选及其证书。

## 2. 实施与冲突裁决

1. 固定输入并保全后，在整合树对上述topic执行no-commit merge；保留两父历史，不rebase/squash已验收来源。
2. 保存实际冲突清单与合并日志。文本冲突和语义冲突分开，禁止全仓ours/theirs。
3. 对重叠SecurityConfig、OtlpParserService、schema.sql核两边原合同：保留DEV的管理口CSRF纪律、单位拒收分类/可诊断性、管理者种子配置不被启动覆盖；保留Jiuwen的受信绑定/公开入口与权限门、指标数值/owner约束和schema增量。不能为了编译删除任一边有效合同；如出现新大策略冲突，记录并先完成独立项。
4. 文档按主题整合，00索引同时保留AI洞察与Jiuwen现行权威，已作废旧签收不能重新成为现行。AGENTS、Cursor规则检查一致，不把“更严”误作每次最大测试；主目录未提交AGENTS不擅自纳入。
5. 先运行相关公开入口/解析/schema/目录及Python、前端目标回归；遇真兼容缺陷用最小RED→修→GREEN，不将合并冲突或缺依赖冒成产品RED。
6. 相关模块稳定后，按实际变更完成最终同源fresh后端/前端构建与所需组合检查。仅若变更影响实际Jiuwen组件来源才扩大其构建，不默认重建所有独立源仓。运行输出及可写缓存用本整合树/专属目录，不install共享M2，不启动另一套未归属服务。

## 3. 可失败的验收检查

| 门 | 必须验证的事实 | 失败时不能如何绕过 |
| --- | --- | --- |
| 来源保全 | 两原分支SHA未移动、bundle verify成功、原AGENTS WIP原字节仍在 | 不能reset原树、用丢失WIP后的clean当成功 |
| 合并完整性 | 未合并index条目为零、真实文本标记为零、两个输入均为最终commit祖先 | 不能删冲突文件、全仓选单边或伪称已合主线 |
| 安全与schema | 原鉴权/机器凭据/绑定/CSRF合同、种子不覆盖和schema增量各保留并执行相关测试 | 不能扩大permitAll/关闭CSRF或删schema门凑绿 |
| 指标与事实 | 数值/单位/owner拒绝分类、原SDK解析、事实查询与Root受信绑定相关回归 | 不能忽略失败、手改live数据或以旧Full拼绿 |
| 前端与工具 | 两边实际改动的交互/就绪提示/Trace/Replay及直接工具族保留 | 不能把DOM存在当整链正确，skip逐名保留 |
| 文档现行 | 00各主题及94账本不会复活撤签；AGENTS与Cursor硬停规则一致 | 不能用最后时间戳或“全部采用某侧”选权威 |
| 组合验收 | 最后源码下规定fresh完整执行、实际exit/XML/skip和构建结果绑定 | 不能用组件绿称原生整案已签 |

## 4. 停止点及后续

最近独立收官点为：本地两父整合commit、相关与fresh组合验证、冲突裁决/报告、两个原分支/WIP守恒；若有未解决风险明确留在独立分支，不推进dev、不推远端。需移动原dev或发布时，应在这份可审结果上处理原AGENTS写者归属/保护及发布授权，不在整合早期反复问泛化确认。

合并不是修完Jiuwen八案。本任务结束后停止，不接续P01/M38原生、其它功能或外部分包。旧制品只证明原组合，不给合并后台签收；后续功能开发与并行分工另由主人布置，采用届时统一BASE_SHA。历史遗留表保留事实但不作为本轮活动队列。

当次日志/XML/diff/冲突清单位于本工作树tmp/test或上面的本地保全目录；精选报告放docs/tests，进度按生产修复、证据补强、正式案净变化三账。阶段时间按实际回执记录，不以合并文件数或JUnit数冒充缺陷关闭数。

## 5. 最新范围与缓存/分支/gitignore补充

当前get_goal为空；本地仅一个提醒且PAUSED，未匹配本对话自动继续任务。旧两份SDD与M38临时进度已逐文件保全后标INACTIVE_USER_SCOPE；不删除聊天历史或正式验收资料。根task_plan/findings/progress是已跟踪的历史文档，将在本整合树标明历史/当前唯一整合目标，原树不改。

本地分支以本次机器实测为准，不沿用“20多个feat/三个codex”旧说法。逐分支核提交祖先及最终内容，已被主线包含的不重复合并；非祖先但内容已移植者保存映射，不能为了消掉分叉数字引入旧实现。必要额外增量单列确认后在本整合候选验证，原分支不删。

gitignore三类检查：根与嵌套data规则只忽略各自真实运行数据而不屏蔽Java data包；已跟踪但命中忽略规则的文件分类，不批量取消跟踪；PowerShell脚本按正式脚本目录规则而非不断追加单文件例外。使用git check-ignore的正反例核源码可见、应入库脚本可见、临时/数据库仍忽略，不提交真实运行数据。

## 6. 本批整合兼容修复与可复跑入口

- 旧 SessionEventTokenFile 不再允许静默走 Shared，且 Owned 平台必须使用同根 Owned credential。新增无服务负控三条，修复前全红、修复后全绿。P161 原生入口仅消费 canonical owned file 与 runner 提供的 OBS_P161_PLATFORM_STATE，不自行复制令牌或代造 READY；这项迁移本批只签调用合同。
- byte-SHA 夹具 checkout 预检必须先于后续 Full：四态 fixture 原索引SHA等于manifest，Windows工作树被CRLF改写；精确属性强制LF，原载荷和manifest不动。旧的失败Full保留。
- 外部源码清单必须显式绑定：本整合树不再依赖默认 sibling 相对目录；final backend 使用 local46.upstream.inventory 与 inventorySha256，原件拷贝/hash留在本地保全目录，不重造清单、不改断言。
- 其它本地分支无必要额外生产增量；原 DEV 被忽略的单个 StreamChunk 旧测试已保全，其合同由 topic 直接API测试覆盖。新根与backend data规则使未来新Java能正常入库。
- 验证边界不扩大到旧原生窗口、资金恢复或任何未完成正式案。最终结果、实际退出、耗时及残留参见同名1101整合报告。

## 7. 本批收官记录

最终后端fresh verify1743/0F/0E/21条件skip且打包成功；前端119文件/1038全部通过及build通过；根影响合同13、Dify离线149、LangChain离线30通过。旧token兼容/Windows夹具检出/旧seed测试合同均按原合同修正，初次失败保留。只交付本地两父整合分支并停止；原refs/WIP、被忽略未提交源及旧候选原件全部保留，不发布或接续功能。源绑定、跳过清单与裁决见本批报告及精选验证摘要。
