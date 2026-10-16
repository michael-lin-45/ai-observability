# Jiuwen 共用认证入口提交态回归（2026-10-13）

AUTH-1013-01工程子包完成。直接AppLayout兼容入口的匿名/强制改密业务壳闪现已修并验证；历史两次完整Vitest短等待超时本轮未重现，尚不能唯一归因。正式125 PASS /80 NOT_RUN /24 BLOCKED及四账本逐案行不变，没有新增签收。设计以72 v1.31 N.32为准，计划见[authshell-mape-1013](../../plans/jiuwen-resume-20261004/authshell-mape-1013.md)。

## 1. 已证实问题与最小修复

历史失败走测试直接挂AppLayout的兼容入口，真实main.jsx走AuthRoot。原样14/14、与AuthContext打乱顺序联合23/23均通过，不能将历史等待失败抹掉。原RequireAuth只包Content内路由，Sidebar/Topbar/Layout先提交再跳转；原最终登录页断言查不到这段中间状态。

新增受控me promise、async act和React Profiler观察每次已提交DOM。真实/兼容两入口各覆盖401和强制改密：两轮均18条16P/2F，失败只在兼容入口，匿名与强制改密各出现两次业务壳提交。最小修复仅为AppLayout公共页分支之后对未认证状态返回既有RequireAuth，使业务Layout不提交。真实AuthRoot/provider隔离、认证请求、权限、后端和DB均未改；没有延长等待、自动重试或删除原用例。

## 2. 本轮验证

| 层级 | 实际结果 | 证据边界 |
|---|---|---|
| 提交态RED | 两轮均18条16P/2F，exit1 | 两个兼容入口闪现；真实入口两案通过，不等于历史超时已复现 |
| 定向GREEN | AuthShell18加AuthContext9，shuffle seed1013，27/27、exit0 | 原有菜单/403/深链/feature/登录短等待保留 |
| 完整前端 | 109文件960/960，wrapper548594ms、exit0；build32316ms、exit0 | 247个源码/配置输入SHA未变；无排除全量，既有router与chunk警告保留 |
| 后端复用 | 前包默认fresh1198/1198、212 XML；616输入相同 | 本包无后端新跑；其中完整旧parser双跑类5/5在该fresh XML中实际存在 |
| 真实浏览器合同 | 2/2，末轮wrapper12379ms、exit0、输入SHA未变 | 真实AuthRoot延迟认证，受控401/强制改密响应；零业务壳插入/零业务查询，不能代后端真实改密 |
| 原应用与平台 | 四角色真实登录4、原Swarm UI可靠对账1、五页七洞察Tab矩阵1，共6/6，wrapper111160ms、exit0 | 真实原Swarm前端；本机确定性LLM，非银行交易receipt、客户Collector或生产性能 |
| 历史守恒 | 前后604会话/1405轮完整内容摘要与前包一致 | 没有重启服务、迁移、清库或改历史；共享manual152801留运行 |
| 正式账本 | 四套逐案行SHA一致；125/80/24不变 | 工程回归数不换算成新增正式签收数 |

完整输入数以精选closure-summary.json为准；原始full与build日志在tmp/test/jiuwen-authshell-20261013。精选[manifest](evidence/jiuwen-auth-entry-20261013/manifest.json)共22件（含自身），逐件SHA核实；精选加报告23件秘密扫描0命中。完整报告与卫生审计记录在同一原件目录。已目视原Swarm回答、平台落定大屏和强制改密页，未把登录后首帧仍加载的截图当大屏落定证据。

## 3. TC-MAPE-01核查及待裁决

重新只读核验既有完整历史parser双跑：6件精选文件SHA均相符；96唯一目录ID，22原始可比指标两路已存值相同、差异0；22派生、35 WAITING_EXTERNAL、17 WAITING_SOURCE共74项数值单元均空白且原因明确。显式ID优先级有意变化仍单列，不称所有行为零差异。前包fresh1198中的LegacyMetricDualRunAcceptanceTest真实5/5、0失败/错误/跳过；本轮不是重跑parser。

原TC-MAPE-01同时要求“96目录可比子集”及“96条逐指标数值一致”，仍有判据歧义。本轮已给用户具体选项：是否采用“96逐项覆盖、22可比差异0、74不可比列原因、不造数”。尚无明确答复，原案保持NOT_RUN；它是口径待定，不并入24个外部门。现有证据见[原双跑报告](jiuwen-legacy-dualrun-20261012.md)及本包mape-evidence-audit.json。

## 4. 过程失败及剩余风险

- 新浏览器夹具首轮1P/1F：漏ApiResponse.code，client未解包data，must-change被当普通用户。这是夹具错误，补真实code=0包络后两案通过；原失败不删。再补按实际opacity落定截图，末轮仍2/2，三轮不累计。
- 后端输入核查首轮未归一路径分隔符，只筛到pom而误报不一致，修工具后616输入一致。MAPE核查初次用了错误XML类名，按实际类名定位后通过；这两项均不作产品RED或回归失败。
- 原两次完整Vitest登录等待失败仍保留，当前局部闪现修复不证明历史超时唯一根因。后续若再出现，要保当轮全量及中间状态，不靠重试掩盖。
- 作者仅做本包源码复核：公共登录/改密分支顺序、legacy隔离测试兼容、已认证菜单及403门保持；这不代最终独立整分支审核。Studio能力通道、洞察03～06、真实依赖、冷端性能及外部门仍未签。
- 本包未运行Java整链或新300秒指标双跑；此前结果保其原范围，不能改写成本包新证据。未提交、推送、合并。

## 5. 复跑

前端目录执行：

```powershell
npm.cmd test -- src/security/__tests__/AuthShell.integration.test.jsx src/security/__tests__/AuthContext.test.jsx --maxWorkers=2 --minWorkers=1 --sequence.shuffle --sequence.seed=1013 --reporter=verbose
npm.cmd test -- --maxWorkers=2 --minWorkers=1
npm.cmd run build
```

仓库根目录执行；浏览器合同无需凭据，原应用脚本从统一密码库只在子进程加载：

```powershell
npx.cmd playwright test test/observability/e2e-auth-entry-commit.spec.mjs --workers=1 --reporter=line --output tmp/test/auth-entry-new-run
pwsh -NoProfile -File scripts/observability/verify-jiuwen-manual-stack.ps1
python test/observability/acceptance_ledger.py --check
python scripts/observability/table_pipe_audit.py
```

复跑使用全新输出目录并串行占用共享admin测试；不得清历史库或启用凭据storageState/trace落盘。
