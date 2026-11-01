# AI 洞察 S2 Owned 窗口 · UI 门 / INIT / 聚合实跑报告（2026-10-30 12:05–12:55）

承接：`AI洞察-S2窗口执行报告-1030.md`（九格/DIAG/SI/L6-L9 首轮）、`AI洞察-S2-遗留四项修复与九格实跑-1030.md`、`AI洞察-S2-metrics正格定位与L6-L9-DIAG-SI-1030.md`。
本文件只记**本轮新增**的三门（UI 门、INIT、typed-evidence 聚合）与两条新定位到的缺陷；不覆盖历史证据、不推送远程。

## 0. 结论先行

| 门 | 结果 | 真实 exit | 备注 |
|---|---|---|---|
| UI 门 F1029-06/07 | **PASS**（6/6 用例；深窗 16 条断言 15 PASS + 1 旧 jar BLOCKED） | 0 | 先撞两处环境缺陷，修好后全绿 |
| INIT F1029-05 | **PASS**（7 个测试类全绿：35 首轮 + 生命周期类 5 复跑） | 0（复跑）/ 1（首轮，环境性） | 首轮 5 FAIL 全部是本窗后端占用 19090/19092 所致 |
| 聚合（leg_aggregator v5） | **合同零拒收**：69 条提交腿 69 verified / 0 rejected | 1 | 未全绿：UI-05 FAIL + 21 用例本窗未跑 |
| 九格 / DIAG / SI / L6-L9 | 见上一份报告（九格 9/9；DIAG 34 PASS/2 NOT_RUN；SI 41/41；L6/L8/L9 PASS，L7 FAIL） | — | 本轮未重跑 |

**一句话**：UI 与 INIT 两门本轮真正跑通；聚合层把本窗 69 条腿全部按 `leg-evidence/1` 合同验真（0 拒收），但整链仍**不满足签收**——`AIC-UI-05` 因旧 jar 缺失判 FAIL（语义上属 BLOCKED），且 21 个用例本窗没跑。

## 1. 环境与指纹

| 项 | 值 |
|---|---|
| 后端 | 19090（API）/ 19092（actuator），`window-backend-launch.py` 拉起并登记账本 |
| 前端 | vite dev 18765，`OBS_API_PROXY_TARGET=http://127.0.0.1:19090` |
| 库 | `tmp/test/h127/s2win`（`AUTO_SERVER=TRUE`，复用 SI 窗口账号与数据） |
| artifact | `tmp/test/releases/rel-20261030-uwin-t13v2/observability-backend-0.1.0-SNAPSHOT.jar`，sha256 `c675bc7463a936b310485d840da1d7ebe90e063a05a0246064306f83a5a3028d` —— 与九格实跑同一构建（`stack-incremental`），本窗统一到这一个 artifact，避免一个窗口两个 jar 身份 |
| candidate | `tmp/test/h127-1030/candidate.json`（runId=`s2win-1030`，releaseId=`rel-20261030-uwin-t13v2`，source/config/artifact 三件套各自 path+sha256） |
| 运行参数 | `OBS_CORS_ALLOWED_ORIGINS` 加 18765；`OBS_METRIC_QUERY_SOURCE=sql`（本窗不启 Prometheus）；token 从 release token 文件注入，值不入档 |

> release 目录 `rel-20261030-uwin-t13v2` 是**本窗快照**：token 与 jar 复制自既有 release，jar 换成同一次增量构建产物，历史 release 目录一律未改动。

## 2. 两条新定位的缺陷（都已当场修掉）

### D-1 登录被 CORS 挡死（产品侧真缺陷，非用例问题）

- 现象：UI 门首轮 4 个用例全红，截图停在登录页、输入框为空；`/dashboard` 被重定向到 `/login?returnTo=`。
- 定位（旁路探针，`tmp/test/h127-1030/ui-probe/login-h127-u4ab.json`）：
  `GET /api/v1/auth/me → 401`（正常，尚未登录）、`GET /api/v1/auth/csrf → 200`、
  **`POST /api/v1/auth/login → 403 "Invalid CORS request"`**。
- 根因：`app.cors.allowed-origins` 默认只含 `localhost/127.0.0.1` 的 3000 / 5173 / 8765，**不含 18765**。任何用非标准端口起前端 dev server 的验收窗口，登录一律 403，且表现成“密码错”的错觉。
- 处置：本窗以 `OBS_CORS_ALLOWED_ORIGINS` 显式加 18765 起后端（配置项本来就支持，无需改码）。
- 待办（未做）：把 18765 纳入默认白名单或校验前端端口与白名单一致性，否则下一个换端口的窗口会再撞一次。

### D-2 AI 洞察总开关在库里是关的

- 现象：登录成功后 `/insight` 被重定向回 `/dashboard`，左侧菜单没有「AI 洞察」。
- 定位（`api-probe.py`）：`GET /api/v1/auth/me → featureFlags.aiInsights=false`；`GET /api/v1/settings → aiInsightsEnabled=false`。u4ab 权限本身齐全（含 `OBS_INSIGHT_READ`）。
- 处置：管理员 `PATCH /api/v1/settings {aiInsightsEnabled:true}` → 200；注意**登录后 CSRF token 会轮换**，必须重新 `GET /auth/csrf` 再 PATCH，否则 403 `CSRF_INVALID`。
- 说明：这是复用 `s2win` 库的历史状态（SI 窗口只给 bootstrap 开过），不是代码缺陷；但**新窗口必须显式置位**，否则 UI 门整片伪红。

### D-3 用例自身的陈旧硬编码（测试资产缺陷）

- `h127-ui-shell-guard.spec.mjs` 里 `ADMIN` 口令写死为 1027 窗口改密后的值（`H127-Changed#2026c`），换库即 401，表现为「/dashboard 未命中页面专属锚点，疑似仍在公共壳」的伪红。
- 处置：改为与深窗件同源读 `tmp/test/h127/ui-creds.json`（`const ADMIN = CREDS.admin`）。**这是本窗唯一改动的 spec**，改动原因与位置在 <br>`test/observability/ai-insight-closure/h127-ui-shell-guard.spec.mjs` 顶部注释留痕。

## 3. UI 门实跑

### 3.1 首轮（CORS 未修，全红，作为证据保留）

`tmp/test/h127-1030/ui-gate-run1-corsfail.log`：6 用例 1 passed / 5 failed，exit=1。

### 3.2 深窗 + 拒公共壳（CORS + 开关修好后）

驱动：`playwright.h127ui.mjs`（窗口旁路配置，放 `tmp/`，不进仓库主配置）。
日志：`tmp/test/h127-1030/ui-gate-run2.log`、`ui-gate-run3-shell.log`。

| 用例 | 结果 | 关键观测 |
|---|---|---|
| UI-02 scope A/B/A + snapshot/window/scope 对齐 | PASS | A 切换 2 次请求、B 1 次；`appliedSystems=["credit-mall-lc","mbank-demo"]`，window 与 snapshot 的 scope 一致 |
| UI-03 四态夹具 | PASS | pending / error（不降级 none）/ auto（有规则无卡片）/ none 四态齐验 |
| UI-04 刷新矩阵 + 晚到 | PASS | 点刷新 → `POST /api/v1/ai/insights/refresh` 200；B 晚到哨兵不渲染；切回 A 旧值不回填；abort 单独记账 |
| UI-05 退出 + 重登 + 晚到泄漏 | PASS（除旧 jar 腿） | logout 200；重登身份 u4a 且无 B 残留；退出后晚到响应不渲染 |
| H127-06 N1 未登录不得露锚点 | PASS | 7 页均落登录壳，无专属锚点泄漏 |
| H127-06 P1 登录后逐页四件套 | PASS | 7 页锚点全命中，`/api/` 调用合计 114 |

### 3.3 ui23 全量重放（补齐 UI-01 与七 Tab 矩阵腿）

驱动：`test/observability/ai-insight-closure/ui23-replay.mjs`，`AIC_RELEASE_DIR=rel-20261030-uwin-t13v2`。
运行目录：`tmp/test/ai-insight-closure/ui23-20261030043719/`；日志 `tmp/test/h127-1030/ui23-window.log`。

- vitest 全量 **1009 / 1009 通过**，`buildExit=0`；
- 七 Tab 探针 **7 tabs / apiTotal=29**（`insight-tabs-raw.json`）；
- 深窗 16 腿 + chrome 兜底腿：**22 PASS / 1 FAIL**，FAIL 为 `AIC-UI-05.old-jar-me-401`（`transport: ECONNRESET`）。

### 3.4 唯一未过的一条：`AIC-UI-05.old-jar-me-401`

旧 jar（10-23 构建）已随磁盘清理丢失，且无对应 git 提交可重建 ⇒ **无法执行**。
深窗件把它记 `NOT_RUN`+理由，ui23 记 `FAIL`（driver 视角是 transport 失败）。
本报告统一按 **BLOCKED（缺工件）** 记：**不改写成 PASS，也不计入已验**。要闭环需重造该构建或把该腿降为 external。

## 4. INIT 门实跑（F1029-05）

口径：`fresh surefire`——本窗现编译现跑，不用源码“看出来的结论”签收。

| 轮次 | 命令 | 结果 |
|---|---|---|
| 首轮 | 7 个测试类一起跑 | `Tests run: 40, Failures: 5` —— 5 条全部是 `MbankAliasAppLifecycleGateTest.createWorkDir → awaitPortsFree: 19090 free=false / 19092 free=false` |
| 处置 | 停掉本窗后端（释放 19090/19092） | `[stop] pid=32756 actualExit=0` |
| 复跑 | `-Dtest=MbankAliasAppLifecycleGateTest` | `Tests run: 5, Failures: 0`，exit=0 |

逐类结果（首轮）：`MbankSystemSeedPreservationTest 4/0F`、`MbankResourceAliasMigrationTest 8/0F`、`MbankResourceAliasMigrationTransactionTest 9/0F`、`MbankResourceAliasRestartSequenceTest 3/0F`、`SystemResolverSystemCodeTest 4/0F`、`SystemScopeBootstrapTest 7/0F`；生命周期类复跑 5/0F。

证据：`tmp/test/h127-1030/init-surefire.log`（首轮，含 5 条失败原文）、`init-surefire2.log`（复跑全绿）。
覆盖 26 条 INIT 腿（AIC-INIT-01..09 全部 requiredLegs），全部 PASS。

> 这 5 条失败**是我的操作造成的**（测试断言“端口被占就拒绝接管”，而我正好把窗口后端钉在 19090/19092），不是产品回归；证据与结论都留痕，不做“重试到绿”的粉饰。

## 5. typed-evidence 聚合

命令与真实退出码：

```
python test/observability/ai-insight-closure/leg_aggregator.py aggregate \
  tmp/test/h127-1030/leg-results.json --candidate tmp/test/h127-1030/candidate.json \
  --out tmp/test/h127-1030/agg        # exit=1
```

stats 五分列（`tmp/test/h127-1030/agg/leg-aggregation.json`）：

| 指标 | 值 |
|---|---|
| totalCases / totalRequiredLegs | 50 / 175（+5 children） |
| coverage | applicableCases 42、applicableLegs 167 |
| **verified / verifiedChildren** | **69 / 0** |
| **rejected** | **0** |
| missing / missingChildren | 105 / 0 |
| exceptions | 0 |
| 用例裁定 | PASS 20、FAIL 1、NOT_RUN 21、EXTERNAL 8 |

- **PASS（20）**：`AIC-INIT-01..09`、`AIC-UI-01..04`、`AIC-AUTH-02/04/05/06/07/09`、`AIC-ING-04`。
- **FAIL（1）**：`AIC-UI-05`（唯一失败腿 = `old-jar-me-401`，见 §3.4）。
- **NOT_RUN（21）**：`AIC-RUN-01..06`、`AIC-DIAG-01..07`、`AIC-ING-01/02/03/05/06`、`AIC-AUTH-01/03/08` —— 本轮**没有**以 registry 合同形式产出这些腿。
- **EXTERNAL（8）**：`AIC-PERF-01..05`、`AIC-SHARED-01..03`（本窗未纳入外部件范围）。

### 5.1 聚合过程中被聚合器挡下并修正的三处（记下来避免下轮重犯）

1. `evidenceRef` 指向 `.log` 文本 → `evidence-unreadable`：**必须指 JSON 记录**；
2. 聚合器是从**被指记录**里读 `runId/expected/observed` 与候选清单互核，外层包装不算 ⇒ 每条腿落一份 `tmp/test/h127-1030/legs/<caseId>.<legId>.json` 作为“记录本体”；
3. `rawEvidence` 里再用 `recordId` 键会被唯一性检查算作第二次命中（`recordId-not-unique`）⇒ 辅助引用一律用 `label`。

> 首版提交 89 腿全被拒，修完这三处后 69 腿 0 拒收——**拒收原因全部是合同问题，不是数据真伪问题**，这点对下轮复用很关键。

## 6. 未做 / 阻塞（逐条，不吞）

| 项 | 状态 | 解除条件 |
|---|---|---|
| `AIC-UI-05.old-jar-me-401` | BLOCKED | 需要 10-23 那次构建的 jar（已丢）或书面降级为 external |
| `AIC-DIAG-01..07` | NOT_RUN（本体已跑） | 本轮 DIAG 34 PASS / 2 NOT_RUN 的结果在 `diag-window-p-final.log`，**不是** registry 合同形式 ⇒ 需写一个 diag→legs 的转换件再入聚合 |
| `AIC-ING-06` 九格 9 格 | 同上 | `nine-grid-final-cells.json` 是 9 格原始件，需转成 `traces/logs/metrics-{positive,no-token-401,wrong-token-401}` 9 条腿；另缺 `*-row-queryable` 2 条 |
| `AIC-RUN-*`、`AIC-AUTH-01/03/08`、`AIC-ING-01/02/03/05` | NOT_RUN | 需要对应驱动以合同形式产出 |
| L7 源 session_outbox | FAIL（历史遗留） | 115 条历史 DEAD 是清是归档，**等主人裁决**；本轮未动它 |
| `scripts/observability/*.ps1` | 风险 | `.gitignore` 的 `*.ps1` 会把窗口脚本一并忽略，改动不随 git 走 |

## 7. 收尾与证据保全

- 端口复核：19090 / 19092 / 18765 / 8080 全部无监听（ui23 自管自停；窗口后端 `actualExit=0`）。
- 未覆盖任何历史证据：`tmp/test/h127/ui-deep-evidence` 与 `ui-deep-results.json` 在跑前已另存 `ui-deep-evidence-1029-preserved/`、`ui-deep-results-1029-preserved.json`。
- 未推远程、未删历史证据、未改 `docs/` 下既有报告。

### 证据清单（本窗新增）

| 文件 | 内容 |
|---|---|
| `tmp/test/h127-1030/ui-gate-run1-corsfail.log` | UI 门首轮（CORS 403，全红） |
| `tmp/test/h127-1030/ui-gate-run2.log` / `ui-gate-run3-shell.log` | UI 门修复后 6/6 通过 |
| `tmp/test/h127-1030/ui-probe/login-*.json`、`api-*.json` | 登录链路与权限/开关探针原文 |
| `tmp/test/ai-insight-closure/ui23-20261030043719/` | ui23 全量重放（replay-summary.json、ui-vitest.json、insight-tabs-raw.json） |
| `tmp/test/h127-1030/init-surefire.log`、`init-surefire2.log` | INIT fresh surefire 首轮 + 复跑 |
| `tmp/test/h127-1030/leg-results.json`、`legs/*.json`、`leg-emit-report.json` | 69 条腿的 typed evidence 记录本体 |
| `tmp/test/h127-1030/candidate.json`、`source-manifest.json`、`config-manifest.json` | 受控候选清单与身份清单 |
| `tmp/test/h127-1030/agg/leg-aggregation.json`、`agg-cli.log` | 聚合结果与真实 exit |
| `tmp/test/h127-1030/playwright.h127ui.mjs`、`build-leg-results.py`、`ui-login-probe.mjs`、`api-probe.py` | 窗口旁路工具（不改产品码） |
