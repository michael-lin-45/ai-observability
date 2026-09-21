# 仓库清理梳理清单

> 生成时间：2026-09-05
> 分支：`feat/trace-detail-tvd-v2` @ `9f8259e`
> **本文只做排查与登记，未删除、未移动、未修改任何文件。**
> 所有「建议」均需你确认后才执行。

---

## 〇、体检结论（先说结果）

**好消息：Git 仓库本身是干净的。**
`git status --porcelain` 只有 2 项未跟踪（`docs/codemap/`、`scan_repo.py`），819 个已跟踪文件里没有垃圾。
所有大体积过程目录（`work/`、`.tmp/`、`outputs/`、`.codex-work/`、`target-*`、`data/`、`.pw-run-*`）**git tracked 数均为 0**，说明 `.gitignore`（211 行）已经把它们挡在外面了。

**真正的问题有两个，都不在 git 里：**

1. **本地磁盘堆积约 3.1 GB 过程产物** —— 多个 AI 编码工具各自留下工作目录，谁也没清理。
2. **文档 / 测试 / 脚本的组织散乱** —— 同一个东西散在 3~4 个地方，命名体系不统一（`design` / `design-demos` / `specs` 三个目录都放设计；测试报告在 `docs/tests/`，测试脚本在 `test/`，根目录还有两个 `test_*.py`）。

---

## 一、A 类：整个目录可直接删除（过程产物）

> 判断依据：① 已被 `.gitignore` 覆盖 ② git tracked = 0 ③ 内容均为可重建的生成物
> **合计约 3.1 GB / 约 11 万个文件**

| # | 路径 | 体积 | 文件数 | 是什么 | 现状 | 建议 |
|---|---|---:|---:|---|---|---|
| A1 | `work/` | 975 MB | 23,410 | AI 编码工具工作目录（Codex/其他） | 已忽略，0 tracked | **删** |
| A2 | `.tmp/` | 641 MB | 15,670 | 临时审计 / 诊断中间产物 | 已忽略（`:132`） | **删** |
| A3 | `outputs/` | 478 MB | 7,890 | 各类运行输出 | 已忽略（`:187`） | **删** |
| A4 | `.codex-work/` | 471 MB | 9,047 | Codex 工作目录 | 已忽略（`:51`） | **删** |
| A5 | `target-*` × **156 个** | 368 MB | 53,106 | Maven 构建历史快照（`target-YYYYMMDD-HHMMSS`） | 已忽略（`:126`） | **删** |
| A6 | `output/` | 204 MB | 489 | 输出产物 | 已忽略（`:54`） | **删** |
| A7 | `.planning/` | 28 MB | 69 | 规划 / 分析文档 | 已忽略（`:52`） | **删**（若有想留的结论先另存） |
| A8 | `target-alt/` | 753 KB | 105 | 另一次构建的产物副本 | 未跟踪 | **删** |
| A9 | `test-results/` | 779 KB | 14 | 测试运行产物 | 已忽略（`:92`） | **删** |
| A10 | `.pw-run-*` × 10 个 | ~1.5 MB | ~46 | Playwright 浏览器上下文临时目录 | 已忽略（`:89`） | **删** |
| A11 | `.pw-test-results/` | 6 KB | 3 | Playwright 测试结果 | 已忽略（`:90`） | **删** |

**可补一条兜底规则**（防止以后再堆积）：`.gitignore` 里 `/target-*/` 已覆盖根目录，但 `target-alt/` 是漏网的，建议改成 `/target-*/` + `/target-alt/`。

---

## 二、B 类：保留在本地、仅加入 .gitignore（不删）

| # | 路径 | 体积 | 说明 | 现状 | 建议 |
|---|---|---:|---|---|---|
| B1 | `docs/specs/backup/` | 16 MB | **你指定的临时文件夹**。内含 6 个指标字典 xlsx 历史版本、8 个可观测 DEMO HTML 迭代件、4 个 trace-detail standalone HTML 版本 | **已忽略**（`:150`） ✅ | **保持现状，不动**。你这条要求其实已经满足了 |
| B2 | `data/` | 387 MB | 运行时 SQLite：`memory-20260827.db`(712KB)、`memory.db`(1.9MB)、`wal/`、`chunks_head/`、`queries.active` | 已忽略（`:79`） | **保留不删**。删了会丢本地会话历史与测试上下文；若确认可重建则可删 |
| B3 | `node_modules/` | — | 前端依赖（package.json 声明） | 已忽略（`:101`） | 保留，`npm install` 可重建；要腾空间可删 |
| B4 | `observability/frontend/node_modules/` | — | 可观测前端依赖 | 已忽略（`:64`） | 同上 |
| B5 | `observability/prometheus-*/`、`*.jar`、`*.exe` | 399 MB(目录整体) | 下载的运行时二进制 | 已忽略（`:59-61`） | 保留，重装成本高 |

---

## 三、C 类：需要重组（按你的三个目标）

### 3.1 设计文件 → 统一到 spec

**现状：设计文档散在 4 个地方，且目录职能重叠。**

| 现在在哪 | 文件数 | 内容 | 问题 |
|---|---:|---|---|
| **根目录** `*.md` × 18 | 18 | `ARCHITECTURE*.md`×5、`DESIGN-*.md`×8、`ANALYSIS-*.md`、`DISAMBIGUATION-*.md`×2、`REGRESSION-FAIL-LOG.md`、`deep_analysis.md` | 全部 **已被 git 跟踪**，日期集中在 Jun 15，是早期批量产出的历史文档 |
| `docs/specs/` | 69 | 落地设计规格 v1.0~v1.5、Trace UI 规格、指标字典 xlsx、DEMO HTML | **重灾区**：同一规格有 v1.0/v1.1/v1.2/v1.3/v1.4/v1.5/v1.5-old 七个版本 |
| `docs/design/` | 10 | `observability/01~08` 开发设计 + `trace-redesign-proposal-0827.html` | 与 `docs/specs/` 职能重叠 |
| `docs/design-demos/` | 8 | `metric-display-config/` 指标展示配置原型（HTML+JS+CSS） | 是可运行原型，不是文档 |
| `docs/superpowers/` | 5 | `plans/`×3 + `specs/`×2 | 计划与规格混放，且 `specs` 命名与 `docs/specs` 撞名 |
| `docs/orchestration-architecture-analysis.md` | 1 | 编排架构分析 | 散落在 `docs/` 根 |

⚠️ **需要你拍板**：现有目录是 **`docs/specs`（复数）**，你说的是「spec（单数）」。
→ 我的建议是**沿用 `docs/specs/`，不再新建 `spec/`**，避免又多出一套并行约定。

**建议目标结构：**
```
docs/specs/                     ← 唯一的设计规格入口（沿用现有名）
├── architecture/               ← 架构类（从根目录迁入）
│   ├── ARCHITECTURE.md / ARCHITECTURE2.md / ARCHITECTURE3.md
│   ├── ARCHITECTURE-FULL.md / ARCHITECTURE-L012.md
│   └── orchestration-architecture-analysis.md
├── design/                     ← 方案设计类（从根目录迁入）
│   ├── DESIGN-*.md × 8
│   ├── DISAMBIGUATION-DESIGN.md
│   └── ANALYSIS-L2-REROUTE-DETECTION.md / deep_analysis.md
├── observability/              ← 从 docs/design/observability/ 整体迁入
│   └── 01~08 + README.md
├── prototypes/                 ← 从 docs/design-demos/ 迁入（可运行原型）
│   └── metric-display-config/
├── plans/                      ← 从 docs/superpowers/plans/ 迁入
└── （现有终版规格保留在根）
```

**同名多版本问题**（`docs/specs/` 内，需你确认保留哪个）：

| 文件 | 建议 |
|---|---|
| `AI业务可观测落地设计规格-v1.0-0825.md` ~ `v1.4-0828.md` | 历史版本 → 移入 `docs/specs/backup/`（已 gitignore） |
| `AI业务可观测落地设计规格-v1.5-Trace详情视觉升级-0829.md` | ✅ **保留**（最新） |
| `...-v1.5-...-0829-old.md` | ❌ 与上一行重复且同名带 `-old` → 移入 backup |
| `可观测DEMO-v25.5-WorkBuddy-0826.html` | 历史 → backup |
| `可观测DEMO-v25.9-...方案A工程风.html` / `方案B金融风.html` | ⚠️ **你之前标注「选型中，两版都留」** → 保留，待选型后清一版 |
| `trace-detail-standalone-v5B.html` | ✅ 保留（.gitignore 已 `!` 放行定稿） |

---

### 3.2 测试相关 → 统一到 test

**现状：测试资产散在 3 个地方。**

| 现在在哪 | 文件数 | 内容 |
|---|---:|---|
| `test/`（根） | 23 | Python 测试脚本（`business_seed.py`、`mock_agent_server.py`、`outbox_replay.py`、`metric_wiring_scan.py`）、`e2e_v2/`（测试计划 + 2 个 .cjs 契约测试）、`observability/`（3 个 `.spec.mjs` + 6 个 fixtures）、`METRIC-CATALOG-REVIEW-20260828.md` |
| `docs/tests/` | 32（1.9 MB） | **测试报告 ×13、测试用例 ×4、测试方案 ×2、遗留问题清单 ×1、证据截图 ×12** |
| **根目录散落** | 3 | `test_80.py`、`test_decompose.py`（均 **已被 git 跟踪**）、`test-failures.csv`（已跟踪） |
| `test-results/` | 14 | 运行产物 → 见 A9，直接删 |

**建议目标结构：**
```
test/
├── e2e/                        ← 原 test/e2e_v2/（改名统一）
├── observability/              ← 原 test/observability/（E2E spec + fixtures）
├── scripts/                    ← Python 测试脚本（原 test/*.py）
│   ├── business_seed.py / client_event_seed.py
│   ├── mock_agent_server.py / outbox_replay.py
│   └── metric_wiring_scan.py
├── cases/                      ← 从 docs/tests/ 迁入：测试用例 + 测试方案
├── reports/                    ← 从 docs/tests/ 迁入：测试报告 + 遗留问题清单
├── evidence/                   ← 从 docs/tests/ 迁入：证据截图（12 张 png）
├── legacy/                     ← 根目录迁入：test_80.py / test_decompose.py / test-failures.csv
└── METRIC-CATALOG-REVIEW-20260828.md
```

⚠️ **重要（已实测）**：`docs/tests/` 下 **32 个文件全部被 git 跟踪**（含 12 张证据截图），
`test_80.py`、`test_decompose.py`、`test-failures.csv` 同样已跟踪。
**移动必须走 `git mv`**，否则会被 git 判成「删除 + 新增」，丢失历史且diff爆炸。
建议这些重组动作单独成一次提交，与删除动作分开。

---

### 3.3 脚本 → 统一到 scripts

**现状：`scripts/` 与 `tools/` 职能重叠，根目录还散着启动脚本。**

| 现在在哪 | 文件数 | 内容 |
|---|---:|---|
| `scripts/` | 21（含 `__pycache__`） | `wealth/`（理财购买 Python + `db/*.db`）、`generate-trace-v25-7/8.mjs`、`query_memory*.py`、`query_today.py`、`seed_*.py`、`verify_seed.py`、`market_insight.py`、`check-state-writes.sh`、`serve-ui.ps1`、`build_delivery_checklist_xlsx.py` |
| `tools/` | 5 | `observability/MetricCatalogGenerator.java`、`generate-evidence-matrix.ps1`、`metric-implementation-evidence.tsv`、`verify-observability.ps1`、`verify-observability.tests.ps1` |
| 根目录 | 2 | `start.bat`、`start-and-verify-e2e.bat`（均 **已被 git 跟踪**） |

**建议：**
```
scripts/
├── wealth/                     （保持）
├── data/                       ← 数据类脚本：query_memory*.py / query_today.py / query_userids.py / seed_*.py / verify_seed.py
├── generate/                   ← 生成类：generate-trace-v25-7.mjs / -v25-8.mjs / market_insight.py
├── verify/                     ← 从 tools/ 整体并入：verify-observability*.ps1 / generate-evidence-matrix.ps1 / check-state-writes.sh
├── ui/                         ← serve-ui.ps1
├── start.bat                   ← 从根目录迁入
└── start-and-verify-e2e.bat    ← 从根目录迁入
tools/
└── observability/              ← 只留 Java 工具与数据契约
    ├── MetricCatalogGenerator.java
    └── metric-implementation-evidence.tsv
```

⚠️ `.gitignore` 里有 `!tools/verify-observability.ps1` 等 3 条「放行」规则（`:41-43`）。若把 ps1 移走，**这些放行规则要同步更新**，否则文件会被 `*.ps1` 规则吞掉。

---

## 四、D 类：散落文件逐个登记（**需你逐一核对**）

### 4.1 根目录独立文件

| 文件 | 大小 | 日期 | git | 我的判断 | 建议 |
|---|---:|---|---|---|---|
| `test_80.py` | 15 KB | Jun 15 | ✅跟踪 | 80 场景测试脚本（历史） | → `test/legacy/`，或确认废弃则删 |
| `test_decompose.py` | 20 KB | Jun 30 | ✅跟踪 | 编排拆解测试脚本 | → `test/legacy/` |
| `test-failures.csv` | 1.6 KB | Jun 15 | ✅跟踪 | 测试失败记录 | → `test/legacy/` |
| `run_main.log` | 279 KB | Jul 25 | 忽略 | 主程序运行日志 | **删**（`*.log` 已忽略） |
| `ui_server.log` | 950 B | Jul 25 | 忽略 | UI 服务日志 | **删** |
| `start.bat` | 311 B | Jun 30 | ✅跟踪 | 启动脚本 | → `scripts/` |
| `start-and-verify-e2e.bat` | 2.4 KB | Aug 25 | ✅跟踪 | 启动 + E2E 验证 | → `scripts/` |
| `pom_feature_memory.xml` | 6 KB | Jul 24 | ✅跟踪 | **独立的 Maven POM**（memory 分支专用） | ⚠️**待确认**：还用不用？不用则删；要用建议移到 `mobile-bank-memory-starter/` 下更名 |
| `package.json` / `package-lock.json` | 2 KB | Aug 26 | ✅跟踪 | 前端依赖声明（Playwright） | **保留**（根目录，别动） |
| `pom.xml` / `mvnw` / `mvnw.cmd` | — | — | ✅跟踪 | Maven 主构建 | **保留** |
| `~$TEST_CASES.xlsx` | 165 B | Jun 15 | 忽略 | Excel 锁文件残留 | **删**（`~$*` 已忽略） |
| ~~`TEST_CASES.xlsx`~~ | 11 KB | Jun 15 | ✅**跟踪**（已实测） | 测试用例 Excel | ⚠️**待确认**：是否已并入 `docs/tests/` 的用例文档？是则 `git rm` |
| `scan_repo.py` | 1.6 KB | 今天 | 未跟踪 | **我本次排查用的临时脚本** | **删**（用完即弃） |

### 4.2 `src/` 内的可疑文件

| 文件 | git | 判断 | 建议 |
|---|---|---|---|
| ~~`src/main/resources/application - Copy.yml`~~ | **已于 0918 移出** → `config/snapshots/`（该目录已 gitignore，`.gitignore:166`） | Windows 复制残留，**含 10 个明文模型 API Key** | **保留在归档目录**：栈启动脚本按 `config\snapshots\` 优先、旧 `src\main\resources\` 兜底读取（见 `observability/scripts/start-observability-stack.ps1`）。`src/main/resources/` 下**已无此文件** |
| ~~`src/main/resources/application--讯飞.yml`~~ | **已于 0918 移出** → `config/snapshots/` | 讯飞模型配置副本 | **保留在归档目录**；`src/main/resources/` 下**已无此文件** |
| `config/snapshots/application - 0917.yml` | 随同归档 | 0917 配置快照（仅 1 个非空 key：`RAG_EMBEDDING_API_KEY`） | 保留；★ **刻意不作为栈启动脚本的候选** —— 回落它会只注入 1 个 key 且不打 WARN，变成「部分注入」的静默失败 |

★ **不要再把配置快照放回 `src/main/resources/`**：那会让 `mvn` 把它复制进 `target/classes`，而两个 pom 的 `<directory>` 都用 `${maven.build.timestamp}` ⇒ **每次构建新建目录、旧目录永不清理**，于是每构建一次就多一份明文 key 副本（实测历史构建产物里已累积 **537 份**快照副本、其中 465 个文件带明文 key，清单见 `tmp/debug/plaintext-key-audit.txt`）。

### 4.3 `docs/` 根散落文件

| 文件 | 大小 | git | 建议 |
|---|---:|---|---|
| `docs/AI手机银行Agent集成交付清单.xlsx` | 12 KB | **已忽略**（`:189`） | 与 `docs/delivery/` 内容重复 → 确认后删 |
| `docs/orchestration-architecture-analysis.md` | 299 KB | ✅**跟踪**（已实测） | → `docs/specs/architecture/`（用 `git mv` 保历史） |

### 4.4 `docs/specs/` 内的可疑文件

| 文件 | 判断 | 建议 |
|---|---|---|
| `~$AI_Agent可观测指标体系_整合_0830V10_整改版.xlsx` | Excel 锁文件残留 | **删**（`~$*` 已忽略） |
| `docs/specs/指标讨论过程稿/` | 过程稿目录 | 已忽略（`:181`），保留或删均可 |
| `docs/specs/trace-detail-v25.8-design/` | v25.8 设计迭代件 | 已忽略（`:165`），保留 |

---

## 五、决策记录

### 5.1 已拍板（2026-09-05）

| # | 决策点 | **结论** |
|---|---|---|
| **Q1** | 设计目录用 `docs/specs`（现有）还是新建 `spec/`？ | ✅ **沿用 `docs/specs/`**，不新建。避免又多一套并行约定，也免改 `.gitignore` 里 20+ 条锚定规则 |
| **Q2** | 根目录 18 个历史 `.md` 怎么处理？ | ✅ **移入 `docs/specs/` 分子目录**（`architecture/` + `design/`），用 `git mv` 保历史 |
| **Q10** | A 类 3.1 GB 是否现在就删？ | ⏸ **暂不删，本轮只要清单** |
| — | 执行方式 | ✅ **分批执行，每批前先给方案确认，每批单独一次提交** |

### 5.2 仍待确认（不阻塞第一批执行）

| # | 决策点 | 我的建议 |
|---|---|---|
| **Q3** | `docs/specs/` 里 v1.0~v1.4 四个旧版设计规格怎么处理？ | 移入 `docs/specs/backup/`（已 gitignore） |
| **Q4** | 可观测 DEMO 方案A / 方案B 两个 HTML 都留吗？（约 890 KB） | 你之前说「选型中，两版都留」→ **先都留**，选型后再清 |
| **Q5** | `data/`（387 MB 运行时 SQLite）删不删？ | **先不删**（含本地会话历史） |
| **Q6** | `pom_feature_memory.xml` 还用吗？ | 待你确认 |
| **Q7** | `TEST_CASES.xlsx`（根目录，**已跟踪**）是否已被 `docs/tests/` 用例取代？ | 待你确认 |
| **Q8** | `test_80.py` / `test_decompose.py` 是否还有用？ | 建议移入 `test/legacy/` 保留 |
| **Q9** | `tools/` 是否整体并入 `scripts/`？ | 建议：ps1 并入 `scripts/verify/`，Java 工具留在 `tools/`；**注意同步改 `.gitignore:41-43` 的 `!` 放行规则** |

---

## 五·补、第一批执行方案（文档重组）—— **待你确认后执行**

> 范围：只做设计文档归位，不涉及删除、不涉及测试/脚本重组。
> 全部用 `git mv` 保历史。**本方案尚未执行。**

```bash
# 0. 建目录
mkdir -p docs/specs/architecture docs/specs/design docs/specs/observability docs/specs/prototypes docs/specs/plans

# 1. 根目录架构类 → docs/specs/architecture/   (5+1 个，均 git mv)
git mv ARCHITECTURE.md                          docs/specs/architecture/
git mv ARCHITECTURE2.md                         docs/specs/architecture/
git mv ARCHITECTURE3.md                         docs/specs/architecture/
git mv ARCHITECTURE-FULL.md                     docs/specs/architecture/
git mv ARCHITECTURE-L012.md                     docs/specs/architecture/
git mv docs/orchestration-architecture-analysis.md  docs/specs/architecture/

# 2. 根目录设计/分析类 → docs/specs/design/    (10 个，均 git mv)
git mv DESIGN-ARCHITECTURE-ANALYSIS.md          docs/specs/design/
git mv DESIGN-GLOBAL-OVERALLSTATE.md            docs/specs/design/
git mv DESIGN-OFFICIAL-RESUME-V2.md            docs/specs/design/
git mv DESIGN-P1-REROUTE.md                     docs/specs/design/
git mv DESIGN-REROUTE-V3.md                     docs/specs/design/
git mv DESIGN-STATE-ARCHITECTURE.md             docs/specs/design/
git mv DESIGN-THREADID-REFACTOR.md              docs/specs/design/
git mv DESIGN-UNIFORM-GRAPH.md                  docs/specs/design/
git mv DISAMBIGUATION-DESIGN.md                 docs/specs/design/
git mv ANALYSIS-L2-REROUTE-DETECTION.md         docs/specs/design/
git mv deep_analysis.md                         docs/specs/design/

# 3. 可观测开发设计 → docs/specs/observability/  (9 个)
git mv docs/design/observability/*              docs/specs/observability/
git mv docs/design/trace-redesign-proposal-0827.html  docs/specs/observability/

# 4. 可运行原型 → docs/specs/prototypes/        (8 个)
git mv docs/design-demos/metric-display-config  docs/specs/prototypes/

# 5. 计划文档 → docs/specs/plans/               (3 个)
git mv docs/superpowers/plans/*                 docs/specs/plans/

# 6. superpowers/specs 的 2 个设计稿 → 并入 docs/specs/ 根（或 observability/）
git mv docs/superpowers/specs/2026-08-30-observability-v10-full-remediation-design.md  docs/specs/
git mv docs/superpowers/specs/2026-09-04-metric-display-config-design.md                docs/specs/
```

**执行后清理空壳目录**（`docs/design`、`docs/design-demos`、`docs/superpowers` 会变空，`git mv` 自动清）。

**⚠️ 执行前必须确认的两件事：**
1. `docs/design/observability/08-...TVD-v2.0-开发设计-0905.md` 是**今天刚改的文件**（当前分支就是 TVD-v2），移动时确保没有未提交改动。
2. 移动后 `.gitignore` 中若有锚定 `docs/design/` 的规则需同步 —— 已核查：**无**（现有规则只锚定 `docs/specs/`、`docs/delivery/`、`docs/superpowers/specs/09-02*.md` 三条）。
   ⚠️ 其中 `docs/superpowers/specs/09-02最新整改进展.md`（`:193`）在移动后会失联，需改成 `docs/specs/09-02最新整改进展.md`。

**建议提交信息：** `docs: 设计文档统一归位到 docs/specs（architecture/design/observability/prototypes/plans）`

---

## 六、建议的最终目录结构（确认后执行）

```
mobile-ai-bank-demo/
├── src/                        源码（不动）
├── observability/              可观测前端+后端源码（不动）
├── mobile-bank-memory-starter/ memory starter（不动）
├── skills/                     SKILL.md 定义（不动）
├── config/                     本地凭据（已忽略）
│
├── docs/
│   ├── specs/                  ★ 唯一设计规格入口
│   │   ├── architecture/       ← 根目录 ARCHITECTURE*.md + orchestration-architecture-analysis.md
│   │   ├── design/             ← 根目录 DESIGN-*.md + ANALYSIS + deep_analysis
│   │   ├── observability/      ← docs/design/observability/
│   │   ├── prototypes/         ← docs/design-demos/metric-display-config/
│   │   ├── plans/              ← docs/superpowers/plans/
│   │   ├── backup/             （已 gitignore，你的临时区）
│   │   └── *.md / *.xlsx       现有终版规格
│   ├── delivery/               交付清单（保留）
│   ├── intention/              意图 prompt 与映射表（保留）
│   └── codemap/                代码地图（本次生成）
│
├── test/                       ★ 唯一测试入口
│   ├── e2e/                    ← test/e2e_v2/
│   ├── observability/           E2E spec + fixtures
│   ├── scripts/                 Python 测试脚本
│   ├── cases/                  ← docs/tests/ 用例 + 方案
│   ├── reports/                ← docs/tests/ 报告 + 遗留问题
│   ├── evidence/               ← docs/tests/ 截图
│   └── legacy/                 ← 根目录 test_80.py / test_decompose.py / test-failures.csv
│
├── scripts/                    ★ 唯一脚本入口
│   ├── wealth/                 （保持）
│   ├── data/ generate/ verify/ ui/
│   ├── start.bat               ← 根目录
│   └── start-and-verify-e2e.bat ← 根目录
│
└── tools/observability/        只留 Java 工具 + 数据契约
```

---

## 附：本次排查用到的数据

- git tracked 文件：**819**
- 未跟踪条目：**2**（`docs/codemap/`、`scan_repo.py`）
- 过程产物可回收：约 **3.1 GB / 约 11 万文件**
- 根一级目录体积 Top5：`work` 975MB > `.tmp` 641MB > `outputs` 478MB > `.codex-work` 471MB > `observability` 399MB（含被忽略的运行时二进制）
