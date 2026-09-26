# 66 · openJiuwen 分支全景与可观测「双线」对比

> **本文回答两个问题**：
> - **第 19 问**：「与可观测相关的 7 个仓是否都已经核实过？」→ **§2 上篇**
> - **第 20 问**：「对比下 `dev-stable` 和 `dev/enterprise_kub` 的差异，别人和我说要使用 `dev-stable`」→ **§3~§4 下篇（本文重点）**
>
> 关联文档：`62`（Python 三仓能力清单）、`63`（Java 两仓可用性）、`64`（末两仓 + 低码通道）、`65`（工行/金融定制分支与埋点落点）。
> **本文是「仓库/分支维度」的收口**：`63`/`64` 只看 `develop`/`main` 单分支，`65` 首次做分支级取证但只覆盖 `agent-runtime-java` / `agent-core-java`，**本文首次做 `jiuwenswarm` 的分支全景**。

---

## 0. 证据边界

### 0.1 本文的定位

**元级审计文档**。它不新增「openJiuwen 有什么能力」这类事实，而是审计**「我们此前声称的取证，覆盖到什么程度、哪些其实站不住」**，并对 `jiuwenswarm` 做**分支全景**定性。

之所以必须有这份文档，是因为本轮实测暴露出三个此前**从未被记录**的取证边界：

| 编号 | 边界 | 影响 |
|---|---|---|
| **B-13** | **6/7 仓是浅克隆（depth=1，仅 1 个提交）** | 此前任何「跨分支 diff / 提交计数 / 历史演进」类结论，在 6 个仓上**不可复现** |
| **B-14** | **本地 remote-tracking 严重陈旧**（`jiuwenswarm` 本地 `f38d72ba` vs 远端 `c5f80312`，落后 2887 提交） | 让「以最新为准」全部失效 |
| **B-15** | **`jiuwenclaw`(旧名) → `jiuwenswarm`(新名) 是产品改名**，两分支包名不同、代码几乎不重叠 | 让「新旧版本」的默认假设（应做增删对比）**错误** |

### 0.2 「已核实」的判据（本文首次明确定义）

此前「核实过」是口语，本轮把它拆成**四级**，逐仓判定：

| 级别 | 判据 | 可复现命令 |
|---|---|---|
| **L0 实体** | 本地存在 clone，且 remote 指向组织仓 | `git remote get-url origin` |
| **L1 版本** | 能读出 HEAD 分支、sha、提交日，且与文档基线一致 | `git log -1 --format='%H %ad %s'` |
| **L2 探针** | **我方自己跑过**源码探针（词边界），而非转述他人结论 | 见附录 B |
| **L3 分支/历史** | 能读多分支 ref、能做跨分支 diff、能追历史 | `git merge-base A B` **非空** |

**关键判据**：**L3 要求 `merge-base` 可解析** —— 浅克隆下它必失败（`rc=1`）。这是本轮最重要的一把尺子。

### 0.3 本轮取证明细与脚本陷阱（两条新增）

| 脚本（`tmp/debug/`，gitignore） | 行数 | 用途 |
|---|---|---|
| `audit_7repos.py` / `.out` / `.json` | — | 七仓实体存在性扫描（全盘 24 个 git 仓） |
| `audit_7repos_probe.py` / `.out` / `.json` | 122 | 七仓 × 11 组词边界探针（主源/测试分开计） |
| `audit_7repos_depth.py` | — | 多份 clone 定性 + `agent-studio` 独立复核 + `agent-solution` 分支覆盖 + 时效对照 |
| `audit_7repos_clonedepth.py` / `.json` | — | **★ 七仓克隆深度与 L3 可取证性**（本轮核心） |
| `audit_7repos_studio.py` / `.out` | — | `agent-studio` 深挖 + **两类假阳性量化** |
| `branch_cmp.py` / `.out` / `_pairs.json` | — | `dev-stable` vs `dev/enterprise_kub` tree 级 diff |
| `branch_meta.py` / `.json` | — | 10 个候选分支提交元数据（`--filter=tree:0` 轻拉） |
| `branch_3line.py` / `.json` | — | `dev-stable` 系四线对照 |
| `branch_enterprise.py` / `.json` | — | 企业版线可观测栈落点核查（7 分支横向） |
| `fetch_devstable.py` | — | 拉取远端 `dev-stable` 真实状态 |
| `export_entkub.py` / `export_devstable_obs.py` | — | 导出两线关键可观测文件 |

**★ 脚本陷阱 T-1：读二进制文件做正则 ⇒ 假阳性**

`docs/**/images/*.png` 的二进制字节会碰巧匹配短模式。实测 `\btraceparent\b|\bX-B3-|\bb3\b` 在 `agent-studio` 上：

```
修正前（含二进制）：281 个文件命中
修正后（仅 UTF-8 可解码文本）：  0 个文件命中
```

⇒ **规则的延伸**：此前 `65` 已立「**词边界复核**」纪律；本轮补一条 —— **「文件类型边界复核」**。探针必须先按扩展名白名单 + UTF-8 严格解码过滤，再匹配。

**★ 脚本陷阱 T-2：前端工程的 HTML 标签污染通用词**

`\bspan\b` 在 `agent-studio`（React 项目）上：

```
含 \bspan\b            : 231 文件
排除 </?span[\s>/] 后   :  80 文件
HTML 标签污染          : 151 文件（65%）
其中 frontend/ 下      : 214 / 231（93%）
```

同类：`\bdiv\b` 355 文件里 353 个在 `frontend/`；`\bstyle\b` 275 里 243 个在 `frontend/`。
⇒ **含前端的仓，探针必须排除 HTML 标签与前端目录**，否则「span 数量」这类读数毫无意义。

**★ 脚本陷阱 T-3：`git ls-tree <ref>:<dir>` 返回的路径相对于 `<dir>`**

据此拼 `git show <ref>:<path>` 会**拿错文件**（实测把 `deploy/observability/README.md` 拼成了仓根 `README.md`）。
⇒ **正确做法**：从全量 `ls-tree -r <ref>` 里按前缀过滤，再用**仓根相对路径**取文件。

### 0.4 本轮对 `D:\GitHub\jiuwenswarm` 做过的仓库级动作（透明留痕）

| 动作 | 影响范围 | 说明 |
|---|---|---|
| `git fetch origin +refs/heads/dev-stable:refs/remotes/origin/dev-stable` | 仅 1 个 remote-tracking ref | `f38d72ba` → `c5f80312`（对齐远端，**必要且有益**） |
| `git fetch --depth=1 --filter=tree:0 origin <sha>` × 10 | 拉入 10 个候选分支的 commit 对象 | 轻量，不取 tree/blob |
| `git fetch --depth=1 --filter=blob:none origin +refs/heads/<b>:refs/remotes/origin/<b>` × 6 | 新增 6 个 remote-tracking ref | 取 tree 不取 blob |
| **副作用**：`remote.origin.promisor=true` + `remote.origin.partialclonefilter` | 仓配置 | **partial clone 语义**。保留（移除会使缺对象直接报错）；如需回滚：`git config --unset remote.origin.promisor && git config --unset remote.origin.partialclonefilter` |

**未发生**：未改工作区、未 checkout、未删分支、未 commit、未 push。

---

## 1. 结论速览

### 1.1 一句话回答

**第 19 问**：**7 个仓的实体 7/7 全在本地，HEAD 与文档基线逐一吻合（L0/L1 全过，L2 我方已全部独立跑过）**；但**「分支/历史维度」（L3）只有 1 个仓（`agent-runtime-java`）真正可核实**，其余 6 仓因浅克隆**只能在单分支快照层面成立**。

**第 20 问**：**「用 `dev-stable`」这个建议成立，而且是唯一正确的主干选择**；但必须先接受三个反直觉事实：
1. **本地副本已过期**（落后 2887 提交），须先对齐远端 `c5f80312`；
2. **`dev/enterprise_kub` 不是「旧版本」，而是改名前的另一条代码库**（`jiuwenclaw` → `jiuwenswarm`），两者代码几乎不重叠（`dev-stable` 独有 3231 文件 / `dev/enterprise_kub` 独有 984 文件）；
3. **切换会丢掉一整套能力**：`dev/enterprise_kub` 独有「审计 detector 体系 + 日志脱敏引擎 + 独立 observability 模块（含 4 页 UI）+ Tempo/Prometheus/Loki 部署栈」共 104 个可观测族文件，而 `dev-stable` 线上**没有 detector 体系**（`pii_scanner`/`safety_filter`/`tool_risk`/`detectors` **零命中**）。

### 1.2 `jiuwenswarm` 分支全景：108 个远端分支 → 10 个候选

本地 remote-tracking **只有 2 个**（`dev-stable`、`dev/enterprise_kub`），远端实测 **108 个分支**。按可观测相关性筛出 10 个候选：

| 分支 | sha | 最新提交 | 性质 |
|---|---|---|---|
| `develop` | `52abe68d` | **2026-09-25 16:29** | 最前沿开发线（[mirror] 提交） |
| **`dev-stable`** | **`c5f80312`** | **2026-09-24 19:17** | **主干稳定线** ✅ |
| `agent_os` | `0b03ec25` | 2026-09-24 15:02 | AgentOS 方向 |
| `dev-stable-26.8.5` | `566dd078` | 2026-09-24 09:34 | 版本线 |
| `dev-stable-ee` | `46cb576b` | 2026-09-23 17:31 | 企业版线（commit 含 `skip-unknown-rail-ee`） |
| `dev-stable-trace` | `757a6822` | 2026-09-18 15:53 | **trace 专项**（`feature/trace-ui-toggle-…`） |
| `enterprise_dev` | `1184bc3b` | 2026-09-18 10:26 | **企业版后续线**（审计栈已消失，见 §3.7） |
| **`dev/enterprise_kub`** | **`ea98feca`** | **2026-08-28 15:00** | **改名前的旧代码库（已 4 周未动）** |
| `dev-stable0902` | `5baec394` | 2026-09-03 14:43 | 历史快照 |
| `dev_swarmflow` | `a2263f28` | 2026-06-10 10:49 | 实验线（已 3 个月未动） |

### 1.3 ★★★ 双线定性：`jiuwenclaw`（旧名） vs `jiuwenswarm`（新名）

**这是理解一切差异的钥匙**。`dev-stable` 的根 `README.md` 第 63 行逐字写明：

> **2026-05-18**: `v0.2.0` released — **JiuwenClaw 正式升级为 JiuwenSwarm**，desktop app with auto-update…

据此把两条线的结构差异一次性解释清楚：

| | `dev/enterprise_kub` | `dev-stable` |
|---|---|---|
| Python 包名 | **`jiuwenclaw/`（799 文件）** | **`jiuwenswarm/`（2253 文件）** |
| package 仓 | `packages/`（263 文件） | `packages/`（79 文件） |
| 版本节奏 | 停更于 08-28 | 活跃（09-24 主干 / 09-25 `develop`） |
| 后继线 | `enterprise_dev`（09-18，**继承 `jiuwenclaw` 但砍掉审计栈**） | `dev-stable` 系多条并行 |

⇒ **两者不是「新旧版本」，是改名前后两条代码库**。做「增删对比」在语义上就是错的（`git diff` 报 4708 文件变更 / +306,795 −979,346 行，正是这个原因）。

### 1.4 本轮新报

**接 `65` 的编号（E-11 / F-11 之后）**：

| 编号 | 内容 | 证据 |
|---|---|---|
| **E-12** | **6/7 仓是浅克隆（depth=1，1 个提交）**，仅 `agent-runtime-java` 全量（615 提交 / 14 分支）⇒ L3 级取证只在 1 个仓成立 | §2.3 |
| **E-13** | **`jiuwenswarm` 远端有 108 个分支，本地只 fetch 了 2 个**；`dev-stable` 系列多达 7 条 | §1.2 |
| **E-14** | **本地 `dev-stable` 落后远端 2887 提交**（`f38d72ba` → `c5f80312`） | §0.1 B-14 |
| **E-15** | **`dev-stable` 的审计是「接线层」，实现在 `agent-runtime` 的 `foundation/audit` + `audit_v2`（两代 SDK）** | §3.7 |
| **E-16** | **`dev/enterprise_kub` 的可观测是「完整产品栈」**：OTel Collector（三路 pipeline）+ Tempo + Prometheus + Loki + 自建审计规则 CRUD API + React 4 页 | §3.4/§3.6 |
| **F-12** | **浅克隆 ⇒ `merge-base` 必失败（`rc=1`）**；任何「跨分支差异计数 / 提交计数 / 历史演进」在 6 仓上不可复现 | §2.3 |
| **F-13** | **二进制文件参与正则 ⇒ 假阳性 281→0**（`agent-studio` 的 `traceparent/B3` 全为 `.png` 字节巧合） | §0.3 T-1 |
| **F-14** | **HTML 标签污染通用词**：`\bspan\b` 在 React 仓 65% 是 `<span>`；`\bdiv\b` 355 中 353 在 `frontend/` | §0.3 T-2 |
| **F-15** | **`dev/enterprise_kub` 的 `otel-collector-config.yaml` 硬编码 Basic Auth**（`Basic cGstbGYt…` ⇒ `pk-lf-jiuwen:sk-lf-jiuwen`），违反配置卫生 | §3.8 |

---

## 2. 上篇：七仓核实覆盖度审计（第 19 问）

### 2.1 七仓核实状态总表

| 层 | 仓 | 本地路径 | 分支 | HEAD | 提交日 | L0 | L1 | L2 | **L3** | 取证文档 |
|---|---|---|---|---|---|---|---|---|---|---|
| L-a | `agent-core` | `D:\GitHub\openjiuwen-agent-core` | `dev-stable` | `c7e844b` | 09-21 | ✅ | ✅ | ✅ | **✗** | `62`（+`62` 附录 C） |
| L-b | `agent-runtime` | `D:\GitHub\agent-runtime` | `develop` | `c115498` | 09-24 | ✅ | ✅ | ✅ | **✗** | `62` 附录 C |
| L-c | `jiuwenswarm` | `D:\GitHub\jiuwenswarm` | `dev-stable` | `f38d72ba`⚠️ | 09-21⚠️ | ✅ | ✅ | ✅ | **✗** | `62`/`63`/**`66`** |
| L-d | `agent-core-java` | `D:\GitHub\agent-core-java` | `develop` | `2347d386` | 09-24 | ✅ | ✅ | ✅ | **✗** | `63`/`65` |
| L-e | `agent-runtime-java` | `D:\GitHub\agent-runtime-java` | `develop` | `41e8543b` | 09-23 | ✅ | ✅ | ✅ | **✅** | `64`(他人)/`65`(我方) |
| L-f | `agent-solution` | `D:\GitHub\agent-solution` | `main` | `940ed7f` | 09-07 | ✅ | ✅ | ✅ | **✗** | `63` |
| L-g | `agent-studio` | `D:\GitHub\agent-studio` | `develop` | `ba3826e` | 07-31⚠️ | ✅ | ✅ | ✅ | **✗** | `64`(他人)/**`66`（我方首次）** |

⚠️ 两处时效告警：
- **L-c `jiuwenswarm`：本地 `f38d72ba`（09-21）已落后远端 `c5f80312`（09-24）2887 提交** ⇒ **`62`/`63` 的「dev-stable 基线」需重新对齐后再引用**。
- **L-g `agent-studio`：HEAD `ba3826e`（2026-07-31）比其他仓旧约两个月**，且本仓**只有 `develop` 一个分支**（浅克隆）。与 `64 §5.2` 的时效性警告一致。

### 2.2 ★ 关键边界：6/7 仓是浅克隆（本轮最重要发现）

`.git/shallow` 实测：

| 层 | 仓 | 浅克隆? | `HEAD` 提交数 | `--all` 可达提交 | 远端分支 | **L3 可用?** |
|---|---|---|---|---|---|---|
| L-a | `agent-core` | **★是** | 1 | 1 | 1 | ✗ |
| L-b | `agent-runtime` | **★是** | 1 | 1 | 1 | ✗ |
| L-c | `jiuwenswarm` | **★是** | 1 | 1,142 | **2** | ✗（但 `dev/enterprise_kub` 线历史完整） |
| L-d | `agent-core-java` | **★是** | 1 | 223 | **3** | ✗（但 3 分支 tip 都在，tree 级 diff 可用） |
| **L-e** | **`agent-runtime-java`** | **否** | **615** | **660** | **14** | **✅** |
| L-f | `agent-solution` | **★是** | 1 | 1 | 1 | ✗ |
| L-g | `agent-studio` | **★是** | 1 | 1 | 1 | ✗ |

**判据实测**：
```
$ git merge-base origin/dev-stable origin/dev/enterprise_kub
rc=1                       # 浅克隆无共同祖先
$ ls .git/shallow
f38d72ba17f14eff2f1637c7b8eacb13977bbd9d      # 浅克隆标记
```

**结论与影响**：

1. **`agent-runtime-java` 是唯一能做「分支/历史」取证的仓** —— 这恰好解释了为什么 `65 §2.6` 能列出「14 条分支全景」、`65 §3.1` 能追「敏感信息分支 v1→v3 的 delta」。**不是那些仓没有分支，而是浅克隆看不到**。
2. **`65` 里所有基于 `agent-runtime-java` 的分支结论依然成立**（该仓全量）。
3. **`62`/`63` 的「单分支快照」结论在文件层面依然成立**（浅克隆的 tip tree 是完整的），但**不得引申为「该仓只有/没有某分支」**。
4. **`46` 号文档第 8 行的表述已作废**：「本地副本 `D:\GitHub\jiuwenswarm`（**完整单分支历史 1,141 commits**，HEAD `ea98feca`）」—— 该路径现为 `dev-stable`/`f38d72ba`/1 提交；`ea98feca`（1,141 可达提交）现在是 `origin/dev/enterprise_kub`。**已按 §4 同步 `00 §2`。**

### 2.3 横向探针矩阵：谁真的产遥测

七仓 × 11 组词边界探针（主源命中文件数，已排除 `tmp`/`target`/`node_modules`/`.venv`/`__pycache__` 等）：

| 仓 | SDK-OTel-import | TracerProvider | MeterProvider | LoggerProvider | Span-exporter | Metric-exporter | Micrometer | traceparent | gen_ai |
|---|---|---|---|---|---|---|---|---|---|
| `agent-core` (L-a) | **23** | 7 | 0 | 0 | 8 | 0 | 0 | 1 | 9 |
| `agent-runtime` (L-b) | 4 | 2 | 0 | **5** | 0 | 0 | 0 | 2 | 1 |
| `jiuwenswarm` (L-c) | 11 | 3 | **2** | **2** | 1 | **1** | 0 | 1 | 5 |
| `agent-core-java` (L-d) | 10 | 2 | 0 | 0 | 4 | 0 | 0 | 0 | 4 |
| **`agent-runtime-java` (L-e)** | **0** | **0** | **0** | **0** | **0** | **0** | **0** | 1 | **0** |
| `agent-solution` (L-f) | **25** | 4 | 0 | 0 | 3 | 0 | **9** | **13** | 7 |
| **`agent-studio` (L-g)** | **0** | **0** | **0** | **0** | **0** | **0** | **0** | **0** | **0** |

**读法（四条）**：

1. **L-e 与 L-g 是唯二「全零」**，但**理由完全不同**：L-e **有依赖声明**（`pom.xml` 钉 `opentelemetry.version=1.64.0`，只为替下游保版本）但零代码使用；L-g **连依赖声明都没有**，走自己的 DB 表通道（见 §2.4）。
2. **L-c `jiuwenswarm` 是七仓中唯一「MeterProvider=2 且 Metric-exporter=1」** ⇒ 佐证「只有它真正产 metrics」（`jiuwenswarm/telemetry/provider.py`）。
3. **L-b 的 `LoggerProvider=5`** 全在 `foundation/openjiuwen_runtime/foundation/audit/`（`emitter.py`/`facade.py`/`audit_v2/emitter.py`）⇒ **审计走 OTel LogRecord** —— 与 §3.7 的 `E-15` 互为印证。
4. **L-f `agent-solution` 的 Micrometer=9 / traceparent=13 最高** ⇒ 运维面 + 跨系统传播最强。

### 2.4 L-g `agent-studio`：我方首次独立取证（印证 `64`，并给出精确边界）

`64 §3` 称「低码有完整节点级 span，但走 studio 自己的 DB，不走 OTel」。**我方独立复测结论一致**，并补三点精确化：

**（1）DB 表通道逐层贯通**（仅文本、词边界）：

| 环节 | 主源命中 | 关键文件 |
|---|---|---|
| 表名 `trace_detail` | **12** | `core/executor/agent/agent_trace_utils.py`、`core/executor/component/component_runner.py`、`core/executor/workflow/workflow_runner.py` |
| 表名 `trace_summary` | **7** | `core/manager/repositories/trace_summary_repository.py`、`models/trace_summary.py`、`routers/execution.py` |
| 模型类 | **6** | `models/trace_detail.py`、`models/trace_summary.py`、两个 `*_repository.py` |
| span 类 | **15** | `TraceAgentSpan`(6) / `TraceWorkflowSpan`(9) |
| 拓扑键 | **20** | `parent_invoke_id`(7) / `child_invokes_id`(4) / `loop_node_id`(9) |
| **前端消费** | **5** | `frontend/packages/api-client/src/hooks/useTrace.ts`、`services/traceService.ts`、`types/traceTypes.ts`、`pages/Evaluation/TraceViewer.tsx` |

⇒ **是「DB → repository → router → 前端」的完整自建链路**，与 `64 §3` 判断一致。技术栈为 **Python/FastAPI + SQLAlchemy(121) + Alembic(54) + React**。

**（2）「零 OTel」的精确边界**（仅文本，词边界）：

| 探针 | 主源 | 判定 |
|---|---|---|
| `\botel\b` | **0** | 真零 |
| `opentelemetry` | 1 | 仅 `Third_Party_Open_Source_Software_Notice.txt`（**第三方清单，非代码**） |
| `OTLP` / `traceparent` / `X-B3-` / `W3C Trace` | **0 / 0 / 0 / 0** | 真零 |
| `micrometer` / `jaeger` / `zipkin` / `skywalking` / `langfuse` | **全 0** | 真零 |
| `observab*` | 5 | **仅 1 个是代码**（`frontend/.../config.ts`），其余为文档/i18n ⇒ **「observability」在 L-g 是菜单名，不是遥测能力** |
| `prometheus` | 1 | 仅 `dsl_converter/converter/n8n_mappings.py`（n8n 节点映射） |

⇒ **L-g 的「零遥测」是彻底的**：连「用别人的可观测后端」都没有。

**（3）配置卫生自查（L-g 相对干净）**：明文 `sk-` key **0**；`api_key=` 9 处**全是代码变量引用**（非硬编码值）；内网 IP 20 处**全在第三方清单/示例 JSON**；`password` 明文 2 处**在 K8s/MySQL 安装脚本示例**（`--app_db_password='secret'`）。

### 2.5 多份 clone 处置

| 仓 | 副本数 | 处置 |
|---|---|---|
| `jiuwenswarm` | **2** | `D:\GitHub\jiuwenswarm`（正式，`f38d72ba`）+ **`D:\temp\jiuwenswarm`（残留）** |
| `agent-runtime-java` | **2** | `D:\GitHub\agent-runtime-java`（主）+ `D:\GitHub\_arj-icbc`（**worktree**） |

**（1）`D:\temp\jiuwenswarm` = 改名前的旧副本残留**（重要修正：**不是空壳**）

```
HEAD 分支       : dev/enterprise_kub  ← unborn（0 提交）
remote          : https://gitcode.com/openJiuwen/jiuwenswarm.git
工作区文件      : 1383 个（非空！）
工作区变动行数  : 17
目录时间戳      : 2026-09-21 13:30
```

**上一轮曾判为「0 文件空壳」，那是错的** —— 当时数的是 `git ls-files`（unborn ⇒ 0 跟踪文件），而**工作区实际有 1383 个文件**。

**它的真实身份**：主人第 8 问「克隆到 `D:\temp`」时期、`dev/enterprise_kub` 分支的**工作区快照**（含 `observability/docs/observability_design.md` —— 正是第 5 问给的那份文档的本地副本）。
**它已无独有价值**：`dev/enterprise_kub` 的 ref 与历史在正式仓里都有（`origin/dev/enterprise_kub` = `ea98feca`，可达 1141 提交），且正式仓能读出 sha、残留副本不能。
⇒ **建议**：可回收（`rm -rf D:\temp\jiuwenswarm`）**但本报告不动手**（个人目录、非本仓，依 `<personal_files_safety>` 只报告不执行）。

**（2）`D:\GitHub\_arj-icbc` = `agent-runtime-java` 的 linked worktree**（非独立副本）

```
$ git worktree list --porcelain
worktree D:/GitHub/agent-runtime-java
HEAD 41e8543b190bb05ab84d3948b2c92da7f50cfe1c
branch refs/heads/develop
worktree D:/GitHub/_arj-icbc
HEAD 4261937de60d02e3d2926b027f8d95f15c13c779
```

⇒ 同一个 `.git`，`4261937d`（`icbc_shanghai`，05-22）检出。是 `65 §4` 工行版取证的载体。**可 `git worktree remove` 回收**（但会丢失 `65` 的取证基座，建议保留至施工阶段结束）。

### 2.6 覆盖缺口清单（诚实列出：哪些还没核实）

| # | 缺口 | 影响 | 建议 |
|---|---|---|---|
| **G-1** | **6 仓的分支维度（L3）完全不可核** | 「该仓没有某能力」的结论**不成立**（可能只是没 fetch 那条分支） | 若要下分支级结论，先 `git fetch --unshallow` |
| **G-2** | **`jiuwenswarm` 108 个远端分支只看了 10 个** | 可能存在更贴合的分支（如 `dev-stable-trace`/`dev-stable-ee`） | 已列出候选，深挖待定 |
| **G-3** | **`agent-solution` 只有 `main` 一个分支**（浅克隆 + 远端仅 main） | 「Java 集成方案」结论限于 `main` 快照 | 可接受（`main` 是其发布线） |
| **G-4** | **`agent-studio` 仅 `develop` 单分支 + HEAD 旧 2 个月** | 其能力清单可能已过时 | 需重新 clone 或 fetch 确认 |
| **G-5** | `dev-stable` 的 `telemetry/enrichment/callbacks.py`（2086 行）未细读 | 内容增强逻辑（消息/token/skill）细节缺失 | 归入下一轮 |
| **G-6** | `dev/enterprise_kub` 的 React 4 页（`TraceTab` 893 行 / `TokenUsageTab` 570 行 / `AuditRulesTab` 299 行）仅导出未细读 | UI 字段与交互未取证 | 归入下一轮（**对我方产品设计价值最高**） |

---

## 3. 下篇：`dev-stable` vs `dev/enterprise_kub`（第 20 问）

### 3.1 两分支基本盘

| | `dev-stable`（A） | `dev/enterprise_kub`（B） |
|---|---|---|
| sha | `f38d72ba` → **远端 `c5f80312`** | `ea98feca`（本地=远端，**一致**） |
| 提交时间 | 2026-09-21 10:53 → **远端 2026-09-24 19:17** | **2026-08-28 15:00** |
| 作者 | `renquanjia` → `zhangxiangyu52` | `programmegirl` |
| 提交主题 | `!6750 merge kv_cache_0815 into dev-stable` → `fix: 加固 MCP 工具列表刷新并满足静态检查` | `!5541 merge kub into dev/enterprise_kub` |
| **跟踪文件** | **4091** | **1614** |
| Python 包 | **`jiuwenswarm/`（2253）** | **`jiuwenclaw/`（799）** |

`git diff --stat A B` = **4708 files changed, +306,795 −979,346**；`merge-base` **rc=1**（浅克隆）。
⇒ **该 diff 无「版本演进」语义**（见 §1.3），只作为「两库差异规模」的量化。

### 3.2 目录级差异

**（1）两库独有文件规模**

| 方向 | 文件数 | 顶层分布 |
|---|---|---|
| **仅 `dev/enterprise_kub` 有** | **984** | `jiuwenclaw` 546 / `packages` 247 / `tests` 56 / **`observability` 47** / `deploy` 36 / `docs` 28 |
| **仅 `dev-stable` 有** | **3231** | `jiuwenswarm` 1825 / `tests` 556 / `.doc_project_maintainer` 441 / `docs` 225 / `packages` 67 / `deploy` 55 |

**（2）可观测相关目录对照（★ 决策核心）**

| 路径前缀 | `dev-stable` | `dev/enterprise_kub` | `enterprise_dev` | `agent_os` | `develop` |
|---|---|---|---|---|---|
| **`observability/`** | **0** | **47** | 0 | 0 | 0 |
| **`jiuwenclaw/`** | **0** | **799** | 923 | 0 | 0 |
| **`jiuwenswarm/telemetry/`** | **19** | **0** | 0 | 0 | 0 |
| **`deploy/observability/`** | **4** | 0 | 0 | **4** | **4** |
| **`deploy/templates/`** | 0 | **22** | 0 | 0 | 0 |
| `jiuwenclaw/telemetry/audit/` | 0 | **9** | 0 | 0 | 0 |
| `jiuwenclaw/infrastructure/log_masking/` | 0 | **4** | 0 | 0 | 0 |
| `jiuwenbox/` | 93 | 63 | 73 | 97 | 85 |
| `packages/` | 79 | 263 | 6 | 6 | 6 |

⇒ **两条线在可观测上是「错位」的，不是「多与少」**：
- `dev-stable` 的实现在 **`jiuwenswarm/telemetry/`**（应用侧埋点库）
- `dev/enterprise_kub` 的实现在 **`jiuwenclaw/telemetry/` + `observability/` + `deploy/templates/`**（平台侧全栈）

### 3.3 ★ 审计/脱敏/Rail 三件套的落点（7 分支横向）

| 关键件 | `dev-stable` | **`dev/enterprise_kub`** | `enterprise_dev` | `enterprise-0.1.0.beta06_v2` | `agent_os` | `develop` |
|---|---|---|---|---|---|---|
| `audit/detectors/pii_scanner.py` | − | **✔** | − | − | − | − |
| `audit/detectors/safety_filter.py` | − | **✔** | − | − | − | − |
| `audit/detectors/tool_risk.py` | − | **✔** | − | − | − | − |
| `audit/logger.py` / `models.py` | − | **✔** | − | − | − | − |
| `log_masking/engine.py`（+filter/probes） | − | **✔** | − | − | − | − |
| `agentserver/llm_io_trace.py` | − | **✔** | **✔** | **✔** | − | − |
| `agentserver/extensions/perf_trace_rail.py` | − | **✔** | − | − | − | − |
| `deploy/templates/otel.template.yaml` | − | **✔** | − | − | − | − |
| `deploy/templates/tempo.template.yaml` | − | **✔** | − | − | − | − |
| `deploy/templates/prometheus.template.yaml` | − | **✔** | − | − | − | − |
| `observability/.../server.py` | − | **✔** | − | − | − | − |
| `deploy/observability/otel-collector-config.yaml` | **✔** | − | − | − | **✔** | **✔** |
| `deploy/observability/upload_traces_to_langfuse.py` | **✔** | − | − | − | **✔** | **✔** |

**⇒ 结论：这套「审计 detector + 脱敏 + 独立可观测模块」只活在 `dev/enterprise_kub` 一个分支上。**
其**后继线 `enterprise_dev`（09-18）已把它砍掉**（只剩 `llm_io_trace.py` + 文档）。可观测族关键字命中：`dev/enterprise_kub` **104 个（77 代码）** vs `enterprise_dev` **34 个（32 代码）**。

⇒ **这条产品线在 08-28 之后没有继续演进（至少在公开仓里没有）**。这是选型时必须知道的事实。

### 3.4 可观测实现对比（逐层）

| 层 | `dev-stable` | `dev/enterprise_kub` |
|---|---|---|
| **埋点位置** | 应用内 `jiuwenswarm/telemetry/` | 应用内 `jiuwenclaw/telemetry/` + `jiuwenclaw/infrastructure/log_masking/` |
| **埋点规模** | **19 文件 / 约 7,600 行**（`enrichment/callbacks.py` **2086** 行、`runtime.py` **742** 行、`gateway.py` 497、`provider.py` 392、`session.py` 387、`enrichment/tokens.py` 376、`request_context.py` 352、`config.py` 325、`metrics.py` 272、`audit.py` **240**、`span_registry.py` 239、`http_audit.py` **160**…） | 关键字族 104 个（77 代码），含 `audit/detectors/`(9) + `log_masking/`(4) |
| **审计** | `telemetry/audit.py`（**接线层**，实现在 L-b `foundation/audit`）+ `http_audit.py`（HTTP 审计中间件） | **`audit/detectors/`（pii_scanner / safety_filter / tool_risk）+ `audit/logger.py` + `audit/models.py`** |
| **脱敏** | 未见独立脱敏引擎 | **`infrastructure/log_masking/`（engine / filter / probes）** |
| **内容增强** | **`enrichment/`（messages 312 / tokens 376 / skills 183 / callbacks 2086）** | 未见对应分层 |
| **Rail 埋点** | 未见 `perf_trace_rail` | **`agentserver/extensions/perf_trace_rail.py`** |
| **LLM IO 追踪** | 由 `enrichment/callbacks.py` 承担 | **`agentserver/llm_io_trace.py`** |

**⇒ 两条线是「互补」而非「替代」**：`dev-stable` 强在**应用侧内容增强**（token 计量、消息、skill 维度，7,600 行）；`dev/enterprise_kub` 强在**治理侧**（detector 规则引擎 + 脱敏 + 平台 UI）。

### 3.5 部署栈对比：`Langfuse` vs `Tempo/Prometheus/Loki`

**（1）`dev-stable`：OTel Collector → Langfuse + Prometheus + JSONL 证据**

`deploy/observability/otel-collector-config.yaml`（70 行）实测：

```yaml
# Pipeline: application(otlp/grpc) -> memory_limiter -> batch
#                                -> transform/limit_strings
#                                -> langfuse / prometheus / fresh-evidence files / debug
processors:
  memory_limiter: {check_interval: 2s, limit_mib: 1024, spike_limit_mib: 256}
  batch: {timeout: 5s, send_batch_size: 1024, send_batch_max_size: 2048}
  transform/limit_strings:                    # ★ 任何字符串属性截断到 16 KiB，防超大 prompt OOM
    trace_statements:
      - context: span
        statements: [truncate_all(attributes, 16384)]
exporters:
  otlphttp/langfuse: {endpoint: "http://langfuse-web:3000/api/public/otel"}   # → Langfuse
  file/traces:  {path: /var/lib/otel/evidence/traces.jsonl,  format: json}    # ★ 机器可读证据
  file/metrics: {path: /var/lib/otel/evidence/metrics.jsonl, format: json}    #   （供 E2E 脚本消费）
  prometheus:   {endpoint: 0.0.0.0:9464}
service:
  pipelines:
    traces:  {receivers: [otlp], processors: [memory_limiter, batch, transform/limit_strings],
              exporters: [otlphttp/langfuse, file/traces, debug]}
    metrics: {receivers: [otlp], processors: [memory_limiter, batch],
              exporters: [prometheus, file/metrics, debug]}
```

**三个值得借鉴的设计**：
1. **`transform/limit_strings`：属性级 16 KiB 截断** —— 与我方 `AGENTS.md`「投影字段截断须 `substring(0, MAX - ELLIPSIS.length())`」同一思路（防超限、防 OOM）。
2. **`file/*.jsonl` 落盘作为「机器可读证据」**，注释写明供 `scripts/e2e_telemetry_trace.py` 消费 ⇒ **把「可验证性」做进链路**。这与我方「客户端指标不能靠服务端埋点验（`RUN-001`）」纪律同源，但**他们做得更彻底**（链路自己产出证据文件）。
3. **日志走 `debug` exporter，且注释注明「生产稳定后移除」** ⇒ 有明确的调试出口清理纪律。

**（2）`dev/enterprise_kub`：OTel Collector → Tempo + Prometheus + Loki（标准 LGT 栈）**

`deploy/templates/otel.template.yaml`（152 行，**K8s DaemonSet**）实测：

```yaml
receivers:
  otlp: {protocols: {grpc: {endpoint: 0.0.0.0:4317}, http: {endpoint: 0.0.0.0:4318}}}
processors:
  memory_limiter: {check_interval: 1s, limit_percentage: 80, spike_limit_percentage: 20}
  batch:
  filter/ownmetrics:            # ★ 排除 collector 自身指标（service.name = otelcol-contrib）
  filter/drop-session:          # ★★ 正则排除 jiuwenclaw\.session\..* 指标
    metrics: {exclude: {match_type: regexp, metric_names: ["jiuwenclaw\\.session\\..*"]}}
exporters:
  debug: {verbosity: detailed}  # 【临时调试】
  prometheus: {endpoint: 0.0.0.0:8889, resource_to_telemetry_conversion: {enabled: true}}
  otlp/tempo:      {endpoint: "tempo:4317", tls: {insecure: true}}
  otlphttp/loki:   {endpoint: "<<LOKI_URL>>/otlp"}
service:
  pipelines:
    traces:  {processors: [memory_limiter, batch],            exporters: [debug, otlp/tempo]}
    metrics: {processors: [memory_limiter, filter/ownmetrics, filter/drop-session, batch],
                                                              exporters: [debug, prometheus]}
    logs:    {processors: [memory_limiter, batch],            exporters: [debug, otlphttp/loki]}
```

**四个值得注意的点**：
1. **三路 pipeline 全配齐**（traces→Tempo / metrics→Prometheus / logs→Loki），是**标准 Grafana LGT 栈**。
2. **★ `filter/drop-session`：按正则丢弃 `jiuwenclaw.session.*` 指标** ⇒ **已有「指标白名单/黑名单」治理机制**，与我方「96 条指标目录 + 注册」同构（我方用目录注册，他们用 Collector 过滤）。
3. **`resource_to_telemetry_conversion.enabled: true`** ⇒ resource attributes 转成指标标签（提升可查询维度）。
4. **DaemonSet + `internalTrafficPolicy: Local`** ⇒ 指标采集走节点本地，避免跨节点流量。

### 3.6 平台侧：`observability/` 模块（47 文件）实测

**（1）`server.py`（250 行）：反代 + 审计规则 CRUD**

```python
"""Serve Observability Web via FastAPI (static dist + /observability reverse proxy to Prometheus)."""
def create_observability_app(dist_root, prometheus_url, tempo_url, loki_url) -> FastAPI:
    # 三条反代：/observability/* -> Prometheus ; /tempo/* -> Tempo ; /loki/* -> Loki
    # 默认地址：http://prometheus.default:9090 / http://tempo.default:3100 / http://loki.default:3100/loki
    # 端口：OBSERVABILITY_PORT 默认 5274

    # ---- Audit Rules CRUD API ----
    GET    /api/audit/rules                  # 按 detector 过滤，limit 500
    POST   /api/audit/rules                  # 字段：detector / rule_name / category /
                                             #      pattern / severity / action / enabled / description
    PUT    /api/audit/rules/{rule_id}
    DELETE /api/audit/rules/{rule_id}
    GET    /api/audit/rules/export           # ★ 注释："Export rules as JSON (for agentserver to load on startup)"
```

**★ 这是本轮对我方产品最有参考价值的单点**：它把**审计规则做成「中心化管理 + 应用启动时拉取生效」**：

```
UI(AuditRulesTab) ←CRUD→ observability DB(audit_rules 表)
                                │
                                └── /api/audit/rules/export ──→ agentserver 启动时加载
```

对照我方：我方**GOV 族 16 条**目前是「设计口径」，**没有规则 CRUD + 热加载通道**。这是可直接补的缺口。

**（2）审计规则数据模型（`db.py` + `schema.py`）**

规则字段语义：`detector`（探测器名，如 `pii_scanner`/`safety_filter`/`tool_risk`）/ `rule_name` / `category` / **`pattern`（正则或模式）** / **`severity`（`medium` 默认）** / **`action`（`log` 默认）** / `enabled` / `description`。

⇒ 与我方指标注册（`instrumentDescription` 96 条、`validate`/`publish` 工作流）在**形态上高度相似**，可互为验证。

**（3）前端 4 页（React，已导出未细读，见 G-6）**

| 页 | 行数 |
|---|---|
| `TraceTab.tsx` | **893** |
| `TokenUsageTab.tsx` | **570** |
| `AuditRulesTab.tsx` | **299** |
| `AuditLogTab.tsx` / `PlaceholderTab.tsx` | — |
| `services/api.ts` | **430** |

⇒ **功能页划分（Trace / Token 用量 / 审计日志 / 审计规则）与我方大屏主卡族高度对应**（REL/trace、USG/token、GOV/audit）。

### 3.7 迁移进度：哪些已迁、哪些没迁（★ 决策关键）

`dev-stable` 的 `jiuwenswarm/telemetry/audit.py`（240 行）docstring 逐字写明：

> 「行为审计（UA/EVT）——gateway / agentserver 统一打点入口。字段语义映射、session 注册表、OTLP emit **全部在 foundation 审计 SDK**（以别名 `audit` 引用…）；本模块**只做 jiuwenswarm 接线**：
> - `audit_claw_log` —— 唯一打点入口（SUBMDL 区分来源；**永不抛异常**）
> - `bind_audit_routing` —— 请求入口路由绑定
> - `install_audit_middleware` —— M1 gateway web 全局 HTTP 审计中间件
> **个人版：打点入口 no-op（`is_enterprise` 门控）**；异常只记 warning，不影响业务。」

而 `foundation` 审计 SDK 实测位于 **L-b `agent-runtime`**：

```
foundation/openjiuwen_runtime/foundation/audit/       16 文件
    __init__.py / attributes.py / clock.py / config.py / constants.py / context.py
    emitter.py / errors.py / facade.py / models.py / schema.py / validator.py
    + examples/(2) + tests/(6)
foundation/openjiuwen_runtime/foundation/audit_v2/     5 文件
    __init__.py / context.py / emitter.py / http.py / models.py      ← v2 走 HTTP 上报
applications/manager/manager_server/.../core/application_config/log_masking_rule.py   ← 日志脱敏（配置化）
```

**⇒ 迁移进度表**：

| 能力 | 旧（`dev/enterprise_kub`） | 新（`dev-stable` + `agent-runtime`） | 状态 |
|---|---|---|---|
| 审计 emit | `jiuwenclaw/telemetry/audit/logger.py` | `foundation/audit/emitter.py` + `audit_v2/emitter.py`（**两代**） | **✅ 已迁（SDK 化，走 OTel LogRecord）** |
| 审计接入 | 应用内直接实现 | `jiuwenswarm/telemetry/audit.py`（**接线层**，`is_enterprise()` 门控） | **✅ 已迁（分层）** |
| 日志脱敏 | `jiuwenclaw/infrastructure/log_masking/`（engine/filter/probes） | `agent-runtime/.../log_masking_rule.py`（**manager 配置项**） | **✅ 已迁（配置化）** |
| LLM IO 追踪 | `agentserver/llm_io_trace.py` | 由 `jiuwenswarm/telemetry/enrichment/` 承担 | **⊘ 形态改变** |
| **审计 detector 体系** | **`audit/detectors/`（pii_scanner / safety_filter / tool_risk + base）** | **`dev-stable` 中零命中** | **❌ 未见迁移** |
| **审计规则 CRUD + 热加载** | **`observability/` 的 `/api/audit/rules` + `/export`** | **未见** | **❌ 未见迁移** |
| **可观测 Web UI（4 页）** | **`observability/web/`（React）** | **未见**（改用 Langfuse 自带 UI） | **❌ 未迁（外购替代）** |
| **Tempo/Prometheus/Loki 部署栈** | **`deploy/templates/`（22 个 K8s 模板）** | **改用 `deploy/observability/`（Langfuse 栈）** | **⊘ 路线更换** |

**这个缺口对我方是明确的机会**：我方 GOV 族 16 条 + 脱敏档④ + 审计规则，正好对应「未迁移」的三项。

### 3.8 配置卫生：新发现一处（接 `65` 的 S-1~S-4 门禁）

`dev/enterprise_kub` 的 `otel-collector-config.yaml` **不是**问题（它没有硬编码凭据）；
**问题在 `dev-stable`** 的 `deploy/observability/otel-collector-config.yaml` 第 43 行：

```yaml
exporters:
  otlphttp/langfuse:
    headers:
      Authorization: "Basic cGstbGYtaml1d2VuOnNrLWxmLWppdXdlbg=="     # ★ 硬编码 Basic Auth
```

base64 解码：`cGstbGYtaml1d2VuOnNrLWxmLWppdXdlbg==` ⇒ **`pk-lf-jiuwen:sk-lf-jiuwen`**

**定性（F-15）**：
- 该串是 **Langfuse 的 public key / secret key 组合**（`pk-lf-` / `sk-lf-` 前缀），值本身是 demo 占位（`jiuwen` = 产品名），**不是真实生产密钥**；
- 但**把凭据硬编码进入库配置文件**这个形态本身违反配置卫生 ⇒ 应计入我方门禁 **S-1（明文凭据）的变体**：**「硬编码 Basic Auth / 密钥串，即使疑似占位」**；
- 建议门禁新增断言：`git grep -nE 'Authorization:\s*"?(Basic|Bearer)\s+[A-Za-z0-9+/=]{12,}'` 命中即告警。

---

## 4. 选型结论与行动建议

### 4.1 「用 `dev-stable`」是否成立 —— 成立，但有三条限定

**结论：成立，且是唯一正确的主干选择。** 依据：

1. **产品改名已定**：`JiuwenClaw` → `JiuwenSwarm`（`v0.2.0`，2026-05-18）⇒ `jiuwenclaw` 是历史包名，`dev/enterprise_kub` 停在改名前的 `ea98feca`。
2. **活跃度对比悬殊**：`dev-stable` 09-24（`develop` 09-25）vs `dev/enterprise_kub` **08-28 停更**，且后继线 `enterprise_dev`（09-18）**已砍掉审计栈**。
3. **架构方向正确**：审计已 SDK 化（`foundation/audit` + `audit_v2`）、脱敏已配置化（`log_masking_rule.py`）—— 都比旧版「应用内自建」更适合我方对接（我方只需对接一个 SDK，而不是改它的应用代码）。
4. **我方既有取证全部基于 `dev-stable`**（`62`/`63`/`65`），切换成本最低。

**三条限定（必须先接受，否则会踩坑）**：

| # | 限定 | 必须做的动作 |
|---|---|---|
| **限-1** | **本地副本已过期**（`f38d72ba` → 落后 2887 提交） | **先对齐**：`git fetch` + `git checkout c5f80312`（或重新 clone） |
| **限-2** | **切换会丢掉审计 detector 体系 + 可观测 UI + 部署栈** | 若需要这三项，**必须另存 `dev/enterprise_kub` 快照**（建议 `git worktree add` 一份归档） |
| **限-3** | **浅克隆 ⇒ 分支维度不可核** | 若需下「某仓有/没有某分支」结论，先 `git fetch --unshallow` |

### 4.2 行动建议（三条，按优先级）

**A-1（立即）· 对齐 `dev-stable` 到远端最新**
```bash
cd D:\GitHub\jiuwenswarm
git fetch --depth=1 origin dev-stable
git checkout dev-stable && git pull --ff-only
# 目标：HEAD = c5f80312（2026-09-24 19:17）
```
对齐后需**复核 `62`/`63`/`66` 中所有 `dev-stable` 行号引用**（文件数已从 3861 → 4091）。

**A-2（高价值）· 为 `dev/enterprise_kub` 建归档 worktree**
```bash
cd D:\GitHub\jiuwenswarm
git worktree add D:\GitHub\_jiuwenswarm-entkub ea98feca
# 理由：它的审计 detector 体系 + 4 页 UI 是七仓中唯一对标物，切换后仍在手
```

**A-3（本轮已部分完成）· 把「审计规则中心」纳入我方对标清单**
`observability/` 的 `/api/audit/rules` CRUD + `/export` 供应用启动加载 —— 这是我方 **GOV 族 16 条的落地参考实现**，建议下一轮专项取证其 `AuditRulesTab.tsx`(299) + `AuditLogTab.tsx`。

### 4.3 对我方平台的战略含义

| 发现 | 对我方的意义 |
|---|---|
| 旧企业版有**完整 detector 体系**（PII/安全过滤/工具风险），新线**未迁** | 我方 **GOV 族 16 条 + 脱敏档④** 正好补缺 ⇒ **可对标、可贡献、可作为「银行版差异化」卖点** |
| 旧企业版把**审计规则做成中心化 CRUD + 应用启动拉取** | 我方 GOV 族目前只有「设计口径」，**缺规则 CRUD 与热加载通道** ⇒ 直接可补 |
| `dev-stable` 用 **Langfuse** 做后端（SaaS 形态） | 银行信创环境下**外部 SaaS 后端合规需评估** ⇒ 我方自研 `metric_fact` + `MetricQueryPort` 有独立价值 |
| 旧企业版用 **Tempo/Prometheus/Loki 标准栈** | 与我方「自研存储 + 查询端口」路线不同，但**指标过滤（`filter/drop-session`）思路可直接借鉴** |
| `transform/limit_strings` 16 KiB 截断 + `file/*.jsonl` 证据落盘 | **与我方截断纪律、E2E 证据纪律同源**，可作为「行业同类做法」引用 |

---

## 5. 证据索引

### 5.1 关键命令（均可复跑）

```bash
# 0) 七仓实体 + HEAD（扫描 D:\GitHub / D:\temp / TEMP 下所有 git 仓）
python tmp/debug/audit_7repos.py

# 1) ★ 克隆深度与 L3 可取证性（本轮核心判据）
python tmp/debug/audit_7repos_clonedepth.py
#    期望：6 仓 .git/shallow 存在、HEAD 提交数=1；agent-runtime-java 全量(615/14 分支)

# 2) 七仓 × 11 组词边界探针
python tmp/debug/audit_7repos_probe.py

# 3) L-g agent-studio 独立复核 + 假阳性量化
python tmp/debug/audit_7repos_studio.py

# 4) 两分支 tree 级 diff
python tmp/debug/branch_cmp.py

# 5) 候选分支提交元数据（--filter=tree:0 轻拉，只取 commit）
python tmp/debug/branch_meta.py

# 6) dev-stable 系四线对照
python tmp/debug/branch_3line.py

# 7) 企业版线可观测栈落点（7 分支横向）
python tmp/debug/branch_enterprise.py

# 8) 手动核对
cd D:\GitHub\jiuwenswarm
git merge-base origin/dev-stable origin/dev/enterprise_kub   # 期望 rc=1（浅克隆）
cat .git/shallow                                             # 浅克隆标记
git ls-remote --heads origin | wc -l                         # 期望 108
```

### 5.2 关键源文件（行数）

| 文件 | 行数 | 所属 |
|---|---|---|
| `jiuwenswarm/telemetry/audit.py` | 240 | `dev-stable`（**审计接线层**，指向 foundation SDK） |
| `jiuwenswarm/telemetry/provider.py` | 392 | `dev-stable` |
| `jiuwenswarm/telemetry/enrichment/callbacks.py` | **2086** | `dev-stable`（内容增强） |
| `deploy/observability/otel-collector-config.yaml` | 70 | `dev-stable`（Langfuse 栈；含硬编码 Basic Auth） |
| `deploy/observability/README.md` | 253 | `dev-stable` |
| `deploy/observability/docker-compose.yml` | 182 | `dev-stable` |
| `deploy/observability/upload_traces_to_langfuse.py` | 227 | `dev-stable` |
| `deploy/templates/otel.template.yaml` | 152 | `dev/enterprise_kub`（K8s DaemonSet 三路 pipeline） |
| `deploy/templates/prometheus.template.yaml` | 223 | `dev/enterprise_kub` |
| `deploy/templates/tempo.template.yaml` | 132 | `dev/enterprise_kub` |
| `deploy/observability_handler.sh` | 109 | `dev/enterprise_kub` |
| `observability/src/jiuwenclaw_observability/server.py` | 250 | `dev/enterprise_kub`（反代 + 审计规则 CRUD） |
| `observability/src/jiuwenclaw_observability/schema.py` | 265 | `dev/enterprise_kub` |
| `observability/web/src/pages/observability/TraceTab.tsx` | **893** | `dev/enterprise_kub` |
| `observability/web/src/pages/observability/TokenUsageTab.tsx` | **570** | `dev/enterprise_kub` |
| `observability/web/src/pages/observability/AuditRulesTab.tsx` | 299 | `dev/enterprise_kub` |
| `foundation/openjiuwen_runtime/foundation/audit/` | 16 文件 | **L-b `agent-runtime`**（审计 SDK v1） |
| `foundation/openjiuwen_runtime/foundation/audit_v2/` | 5 文件 | **L-b `agent-runtime`**（审计 SDK v2，走 HTTP） |
| `applications/manager/manager_server/.../log_masking_rule.py` | — | **L-b `agent-runtime`**（日志脱敏配置化） |

### 5.3 本轮取证脚本（`tmp/debug/`，gitignore）

`audit_7repos.py` / `audit_7repos_probe.py` / `audit_7repos_depth.py` / **`audit_7repos_clonedepth.py`** / `audit_7repos_studio.py` / `branch_cmp.py` / `branch_meta.py` / `branch_3line.py` / `branch_enterprise.py` / `fetch_devstable.py` / `export_entkub.py` / `export_devstable_obs.py`

导出产物：`tmp/debug/ent_kub/`（14 个企业版文件 + 4 个 dev-stable 文件）

---

## 附录 A · 复现命令（可直接复制）

```bash
# ---------- A. 判定某仓能否做「分支/历史」取证 ----------
cd <repo>
test -f .git/shallow && echo "浅克隆(历史不可用)" || echo "全量"
git rev-list --count HEAD          # 1 => 浅克隆
git rev-list --count --all         # 可达提交总数
git for-each-ref --format='%(refname:short)' refs/remotes/origin | wc -l
git merge-base A B                 # rc=1 => 无共同祖先（浅克隆）

# ---------- B. 查远端真实状态（本地 remote-tracking 可能陈旧）----------
git ls-remote --heads origin | wc -l                    # 远端分支总数
git ls-remote --heads origin | grep dev-stable

# ---------- C. 轻量取他人分支的提交元数据（不拉 blob/tree）----------
git fetch --depth=1 --filter=tree:0 origin <sha>
git log -1 --format='%H|%ad|%an|%s' --date=iso <sha>

# ---------- D. 只取 tree（能 ls-tree，不能读内容）----------
git fetch --depth=1 --filter=blob:none origin \
  "+refs/heads/<branch>:refs/remotes/origin/<branch>"
git ls-tree -r --name-only refs/remotes/origin/<branch>

# ---------- E. 取子目录文件（★ 注意路径陷阱 T-3）----------
# 错误：ls-tree <ref>:<dir> 返回的路径相对 <dir>，拼 ref:path 会拿错文件
# 正确：先取全量再按前缀过滤
git ls-tree -r --name-only <ref> | grep '^deploy/observability/'
git show <ref>:deploy/observability/README.md

# ---------- F. 浅克隆跨分支 diff（tree 级可用，历史级不可用）----------
git diff --stat --name-status -M origin/A origin/B
```

---

## 附录 B · 七仓探针矩阵明细（主源/测试）

| 仓 | 层 | 主源文件 | 测试文件 | SDK-OTel | TracerPr | MeterPr | LoggerPr | Span-exp | Metric-exp | Microm | traceparent | gen_ai | otel-word |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| `agent-core` | L-a | 2283 | 1408 | 23/26 | 7/13 | 0 | 0 | 8/12 | 0 | 0 | 1/0 | 9/14 | 30/12 |
| `agent-runtime` | L-b | 566 | 219 | 4/4 | 2/0 | 0 | **5/0** | 0 | 0 | 0 | 2/1 | 1/0 | 20/12 |
| `jiuwenswarm` | L-c | 1679 | 644 | 11/13 | 3/10 | **2/8** | 2/2 | 1/7 | **1/1** | 0 | 1/6 | 5/8 | 7/4 |
| `agent-core-java` | L-d | 2910 | 1715 | 10/15 | 2/3 | 0 | 0 | 4/6 | 0 | 0 | 0 | 4/4 | 20/4 |
| `agent-runtime-java` | L-e | 285 | 215 | **0/0** | 0 | 0 | 0 | 0 | 0 | 0 | 1/2 | 0 | **0/0** |
| `agent-solution` | L-f | 1541 | 1025 | 25/20 | 4/12 | 0 | 0 | 3/9 | 0 | **9/21** | **13/9** | 7/8 | 43/24 |
| `agent-studio` | L-g | 2685※ | 84 | **0/0** | 0 | 0 | 0 | 0 | 0 | 0 | **0/0** | 0 | **0/0** |

※ L-g 的 2685 是**排除二进制/非文本后**的可扫描文件数（原始 3567 主源，含 886 个二进制/非 UTF-8 文件被跳过）。

**依赖声明对照**：`agent-core`(pyproject) / `agent-runtime`(a2a_service + foundation 两个 pyproject) / `jiuwenswarm`(pyproject) / `agent-core-java`(core/pom.xml) / **`agent-runtime-java`(pom.xml — 有声明但零使用)** / `agent-solution`(5 个 pom) / **`agent-studio`(无任何 OTel 依赖声明)**。

---

## 附录 C · `dev-stable` 系四线对照

| 分支 | 跟踪文件 | `jiuwenswarm/telemetry` | `jiuwenswarm/agents/harness` | `jiuwenswarm/gateway` | `observability/` | `jiuwenclaw/` |
|---|---|---|---|---|---|---|
| **`dev-stable`** | **4091** | **19** | **348** | **239** | 0 | 0 |
| `dev-stable-trace` | 3915 | 17 | 313 | 227 | 0 | 0 |
| `dev-stable-ee` | 3806 | 17 | 316 | 227 | 0 | 0 |
| `dev-stable-26.8.5` | 3670 | 17 | 302 | 219 | 0 | 0 |

- `dev-stable` 是**最完整**的主干（其余三条相对它各只有 46~48 个独有文件，而 `dev-stable` 独有 223~467 个）。
- 三条对照分支的独有文件集中在 `jiuwenswarm/server/runtime/skill_turbo/skill_codes/ppt/`（PPT 生成技能）与 `tests/`，**与可观测无关**。
- **四条 dev-stable 系分支全部不含 `observability/` 与 `jiuwenclaw/`** ⇒ 再次确认该模块只在 `dev/enterprise_kub` 线上。

---

## 变更记录

| 日期 | 变更 | 触发 |
|---|---|---|
| 2026-09-26 | 首稿。**回答第 19 问（七仓核实覆盖度审计）+ 第 20 问（`dev-stable` vs `dev/enterprise_kub` 选型）**。新报 **E-12~E-16**（浅克隆 6/7 / 远端 108 分支 / 本地落后 2887 提交 / 审计接线层在 `foundation` / 企业版完整栈）、**F-12~F-15**（`merge-base` 必失败 / 二进制假阳性 281→0 / HTML 标签污染 65% / Langfuse Basic Auth 硬编码）；新增两条脚本纪律（**文件类型边界复核**、**`ls-tree <ref>:<dir>` 路径陷阱**）；明确「已核实」**四级判据 L0~L3**；给出选型结论 + 三条行动建议（A-1 对齐 `dev-stable` / A-2 归档 `dev/enterprise_kub` / A-3 审计规则中心对标）；**`46` 号文档第 8 行的副本描述作废**（已同步 `00 §2`） | 主人第 19 问「与可观测相关的 7 个仓是否都已经核实过？」+ 第 20 问「对比下 `dev-stable` 和 `dev/enterprise_kub` 的差异，别人和我说要使用 `dev-stable`」 |
