# 70 · openJiuwen 可观测取证总集（0927 合并版）

| 项 | 值 |
|---|---|
| 编制日期 | 2026-09-27 |
| 用途 | **把 `62`/`63`/`64`/`65`/`66` 五份 openJiuwen 可观测取证文档收敛为一份**：取长补短去重，不残留错误观点。本仓 `00` 索引已为这五份背了 R-1~R-20 二十一条作废项来打补丁，本文件的目的是让补丁不再必要 |
| 读法 | 结论先行：§1 台账 → §2/§3/§4 按仓 → §5 按分支与代次 → §6 结合路径 → **§7 缺陷与逃逸键总表（施工必读）** → §8 待裁决 |
| 口径冲突裁决顺序 | 按 `AGENTS.md §4` 与 `00`：**`00` 索引 → 编号最大的相关文档 → 正文 → 现有实现**；同批内专项以专项为准。本文所有"以 X 为准、旧表述作废"都显式写在正文 |
| 与源文件的关系 | **`62`~`66` 原文暂留、未改、未删**（退休动作等主人复核本文之后再批）。本文对它们的吸收是"取长补短"，不采信之处在 §7.6 与 §9 逐条留痕 |
| 安全 | 源文档 `65` 的真实 IP 与 `sk-` 形态凭据**保持掩码**（`113.xxx.xxx.xxx` / `100.100.xxx.xxx` / `10.10.x.x` / `sk-6e17……e567`）；本文**不还原任何掩码、不回到上游克隆抄真实值** |

## 来源与编号映射（阅读入口，不计章号）

### 甲. 本文吸收哪些来源

| 源文档 | 行数 | 主题 | 在本文中的落点 |
|---|---|---|---|
| `62-openJiuwen两仓可观测能力清单与双方结合方案-0923.md` | 819 | Python 三仓（agent-core / jiuwenswarm / agent-runtime）逐文件取证；P1~P6 结合路径；P0 属性逃逸 | §2（全部）、§6（P1~P6 与其配套表）、§7.1/§7.2（键与映射缺陷）、附录 A（证据索引）、附录 E（复跑命令） |
| `63-openJiuwen新增两仓可用性与可集成性分析-0926.md` | 872 | Java 两仓（agent-core-java / agent-solution）可用性与可集成性；七族供给；X-1~X-7 扩展点 | §3.1~§3.3、§3.5~§3.7、§6.8/§6.9、§7（`D-01`~`D-08`/`D-13`/`D-22`/`D-24`/`D-25`/`D-34`/`D-38`/`D-39`）、附录 A.2、附录 C、附录 E |
| `64-openJiuwen末两仓取证与低码通道翻案-0926.md` | 267 | L-e `agent-runtime-java` 定位 + L-g `agent-studio` 低码翻案 + 24 仓下载裁决 + 交叉核对 | §1.2/§1.3（分层结论与 24 仓裁决）、§3.4（L-e）、**§4（低码全案）**、§5.5~§5.6（两线对照与代次）、§7（`D-01`/`D-12`/`D-30`/`D-31`/`D-32`/`D-37`/`D-45`/`D-46`/`D-49`/`D-50`）、§8.1/§8.2 |
| `65-openJiuwen工行金融定制分支与可施工埋点落点取证-0926.md` | 904 | 分支维度首次取证：`agent-core-java@finance`、`agent-runtime-java@icbc_shanghai`；Rail/SSE 埋点落点；配置卫生 | §3.4（L-e 代码级证明与安全面）、**§5.1~§5.4（定制线 / `finance` / 工行版 / 可施工落点）**、§5.8（配置卫生）、§7（`D-02`/`D-26`~`D-29`/`D-49`/`D-52`~`D-56`）、§8.1 `Q-17`~`Q-24`、附录 A.2、附录 B、附录 E |
| `66-openJiuwen分支全景与可观测双线对比-0926.md` | 757 | 取证方法论 L0~L3 + `jiuwenswarm` 108 分支全景 + `dev-stable` vs `dev/enterprise_kub` 两代产品对比 | **§0（取证纪律：四元组 / L0~L3 / 误证示例 / 探针矩阵 / 仓库级动作留痕）**、§1.1（克隆深度列）、§2.9（两代埋点对比）、§5.5~§5.7（企业代次与选型）、§7（`D-28`/`D-41`~`D-44`/`D-48`/`D-51`）、§8.2 `BK-05`~`BK-07`/`BK-11`/`BK-12`、附录 A.3、附录 E、**附录 F** |

### 乙. 原编号 → 本文编号（系列级对照；逐条映射见 §7 与 §8）

| 原系列 | 出处 | 语义 | 本文编号 |
|---|---|---|---|
| `B-1`~`B-4` / `B-1`~`B-6` / `B-7`~`B-12` / `B-13`~`B-15` | 62 §0 / 63 §0 / 65 §0.2 / 66 §0.1 | 证据边界（**四份文档各自从 1 起编 ⇒ B-1 有四个不同含义**） | **`BQ-01`~`BQ-26`**（§0.5，逐条给原编号） |
| `G-1`~`G-5` / `G-1`~`G-6` / `G-1`~`G-8` | 62 §2.4（证据缺口）/ 66 §2.6（覆盖缺口）/ 63 §3.4（治理缺口） | **三套 G 系列同名不同物** | 缺口 → `BQ-nn`（§0.5）；治理缺口 → `D-25`~`D-31`（§7.3） |
| `E-1`~`E-5` / `E-6`~`E-7` / `E-7`~`E-11` / `E-12`~`E-16` | 62 §1.3 / 63 §1.4 / 65 §1.3 / 66 §1.4 | 能力更正与新报；**`E-7` 被 `63` 与 `65` 各自使用一次（撞号）** | **`D-nn` 之"能力判定"子类 `D-41`~`D-56`** |
| `F-1`~`F-5` / `F-3`~`F-8` / `F-9`~`F-11` / `F-12`~`F-15` | 62 §3.5 / 63 §1.4 / 65 §1.3 / 66 §1.4 | 缺陷新报；**`F-3/F-4/F-5` 被 `62`（我方缺陷）与 `63`（上游脱敏/键）各自使用一次（撞号）** | **`D-nn`**（§7.1/§7.2/§7.5，逐条带原编号列） |
| `C-1`~`C-7`（62 §2.3 两仓缺省值冲突）vs `C-8`/`C-9`（63 逃逸键） | 62 / 63 | **同前缀不同系列** | 冲突 → `D-17`；逃逸键 → `D-07`/`D-08` |
| `A1`~`A13`（62 §2.1 L-a 能力项）/ `A-1`~`A-13`（63 §4.3 可补缺口）/ `A-1`~`A-3`（66 §4.2 行动项） | 62 / 63 / 66 | 三套 A 系列 | 分别落 §2.4、§7 映射列、§8.2 `BK-nn` |
| `P0-1`~`P0-14`、`P1-1`~`P1-5`（62 §3.3 逃逸键） | 62 | 属性逃逸清单 | **`D-06`~`D-15`**，逐条标原 `P0-n`/`P1-n` |
| `S-1`~`S-4`（65 §3.5 门禁建议） | 65 | 配置卫生扫描项（**唯一未与他文撞号的 S 系列**） | 保留语义，编号 **`D-29`**，条目原文进 §7.3 附表 |
| `I-64-1`~`I-64-4`（64 §3.4 施工级推论） | 64 | 低码接入推论（注意与 `00 §3` 不变式 **I-1~I-8** 撞前缀） | **§4.4** 原样保留 + 并入 `D-30`/`D-31` |
| `X-1`~`X-7`、`M-1`~`M-3`（63 §3.2 扩展点与改造方案） | 63 | Java 侧集成面 | **§3.3**（`00 §6` 已裁定"只留指针不搬"，本文按 `64` M-8 保留指针） |
| `ST-1`~`ST-13`（64 §7）、`M-1`~`M-12`（64 §9）、`Q1`~`Q8`/`Q-9`~`Q-27` | 64 / 62 / 63 / 65 | 过程跟踪与待裁决 | **§8.1（`Q-01`~）+ §8.2（`BK-nn`）** |

> ⚠️ **合并过程中实测到的两处编号不自洽**（详见 §7.6）：① `00 §6` 变更记录写"合并表见 `64 §9` **M-1~M-13**"，实测 `64 §9` 只有 **M-1~M-12**（`grep -oE '^\| M-[0-9]+' 64-…` = 12 行）；② `00 §1`/任务书口径"R-1~R-20 二十条"，实测 `00 §2` 为 **21 行**（R-1~R-20 含 **R-17b** 单列一行）。

---

## 0. 证据边界与取证纪律

### 0.1 ★ 四元组落笔规则（本文对所有上游能力的强制口径）

> **引用 openJiuwen 任何"某仓有什么能力"，一律写成「某仓 @ 某分支 @ 某版本 @ 是否 fetch 过（克隆深度）」四元组。四元组任一未锁，结论就可能是反的。**

依据与教训：

| # | 教训 | 实测 | 出处 |
|---|---|---|---|
| 1 | **同一仓有两条代码线，包名与版本号都不同** | `jiuwenswarm` 远端 **108** 个分支；`dev-stable` 侧 `pyproject.toml` = **0.2.3**、包名 `jiuwenswarm/`；`main` = **0.1.5**、`enterprise-0.1.0.beta06_v2` 与 `enterprise_dev` = **0.1.10**、包名 `jiuwenclaw/` | `64 §8.1`(64:217-228)、`66 §1.2`(66:113-124)、`00` R-18 |
| 2 | **只查默认分支 ⇒ 漏掉整条银行定制线** | `agent-runtime-java` 有工行版 `icbc_shanghai`（`4261937d`）、`agent-core-java` 有 `finance`（`664cd327`），三个 Java 仓只看 `develop`/`main` 的初版取证全部漏掉 | `64 §5.1` 勘误行(64:161)、`64 §7` ST-10(64:204) |
| 3 | **`.gitmodules` 的 branch ≠ 实际锁定提交** | `icbc_shanghai` 的 `.gitmodules` 写 `branch = finance`（tip `664cd327`），**gitlink 实为 `aa630253`**（finance 倒数第二个提交，2026-05-21）⇒ 判基线必须 `git ls-tree HEAD vendor/` | `65 §4.1`(65:341,348) |
| 4 | **框架默认值 ≠ 装配层生效值** | `LimitsConfig.maxIterations` 类默认 **30**，运行配置 `dpa.dpa-max-iterations=10` ⇒ 只读其一会把"迭代超限率"算错 3 倍。同类：`OtelTracerConfig` 默认开脱敏+4096 截断，`OtelEnvProperties` 显式关成 `false`/`-1` | `65 §4.6`(65:488)、`63 §2.1`(63:138-166) |

### 0.2 ★ 误证示例（本文作者自己犯过的错，务必不要再犯）

> **浅克隆下 `git merge-base` 必然失败，不能用它论证"两条线无共同祖先"。**

| 项 | 内容 |
|---|---|
| 错误论证 | `git merge-base origin/dev-stable origin/dev/enterprise_kub` 返回 **rc=1（空）** ⇒ 我当时写"两仓**无共同祖先**，是两条独立代码线" |
| 为什么错 | 本地 `D:\GitHub\jiuwenswarm` 是**浅克隆**：`.git/shallow` 存在（内容 `f38d72ba17f14eff2f1637c7b8eacb13977bbd9d`）、`git rev-list --count HEAD` = **1**。历史被截断 ⇒ merge-base **算不出**祖先，与"没有祖先"是两件事 |
| 正确判据 | `pyproject.toml` 的**版本号**（`jiuwenclaw` 侧 0.1.5 / 0.1.10 vs `dev-stable` 侧 0.2.3）+ `README.md:63` 的改名自述"**2026-05-18: `v0.2.0` — JiuwenClaw 正式升级为 JiuwenSwarm**" |
| ⚠️ 包名单独作判据也不成立 | 两代都留着 `jiuwenclaw` 痕迹：`dev-stable` 的默认服务名至今仍是 `"jiuwenclaw"`（`jiuwenswarm/telemetry/config.py:298` 本轮实测），指标族名也全是 `jiuwenclaw.*` ⇒ **只有 `pyproject.toml` 版本号算硬证据** |
| 结论是否变 | **"两条代码库、不是新旧版本"这一定性不变**（改名换代 + 独有文件 3231/984 + 包名切换），变的只是**证据**：`merge-base` 那一条作废，判据换成版本号 |
| 出处 | `64 §7` ST-11(64:205)、`64 §9` M-1(64:252)、`66 §2.2`(66:193-199)、`00` R-18/R-19 |

**同类误证还有两条**（一并入纪律）：
- `agent-core-java` 的 `merge-base origin/develop origin/finance` **结果不稳定**（一次得 `2347d386` = develop tip，一次为空），且"finance 独有 219 提交 / develop 独有 1 提交"与"6759 文件、864,566 行删除"的文件级差集**互相矛盾** ⇒ 判定为**改基/时钟异常，不深挖**；**铁律：提交计数与文件级差集矛盾时一律以差集为准，且不得写"领先/落后 N 个提交"**（`65 §5.1`:536-540、`65 §7` Q-19）。
- 巨大差集里**主体是目录重构假象**：`finance` 是扁平 `src/main/java/com/openjiuwen/{core,extensions,…}`，`develop` 是多模块 `core/src/main/java/…`，`git diff` 的 rename 检测被跳过 ⇒ 旧路径显示"删除"、新路径显示"新增"。**openJiuwen 仓做分支对比必须先排除目录搬迁噪声**（`65 §5.2`:549）。

### 0.3 「已核实」四级判据（L0~L3）与七仓克隆深度

| 级别 | 判据 | 可复现命令 |
|---|---|---|
| **L0 实体** | 本地存在 clone，且 remote 指向组织仓 | `git remote get-url origin` |
| **L1 版本** | 能读出 HEAD 分支、sha、提交日，且与文档基线一致 | `git log -1 --format='%H %ad %s'` |
| **L2 探针** | **我方自己跑过**源码探针（词边界），而非转述他人结论 | 附录 E |
| **L3 分支/历史** | 能读多分支 ref、能做跨分支 diff、能追历史 | `git merge-base A B` 可解析 |

**实测结论：七仓 L0/L1/L2 全过，L3 仅 1 仓成立**（源 `66 §2.1/§2.2`:165-199）：

| 层 | 仓 | 本地路径 | 浅克隆? | HEAD 提交数 | `--all` 可达 | 远端分支 | L3 |
|---|---|---|---|---|---|---|---|
| L-a | `agent-core` | `D:\GitHub\openjiuwen-agent-core` | **★是** | 1 | 1 | 1 | ✗ |
| L-b | `agent-runtime` | `D:\GitHub\agent-runtime` | **★是** | 1 | 1 | 1 | ✗ |
| L-c | `jiuwenswarm` | `D:\GitHub\jiuwenswarm` | **★是** | 1 | 1,142 | 2（远端实测 108） | ✗（`enterprise_kub` 线历史完整） |
| L-d | `agent-core-java` | `D:\GitHub\agent-core-java` | **★是** | 1 | 223 | 3 | ✗（3 分支 tip 都在，tree 级 diff 可用） |
| **L-e** | **`agent-runtime-java`** | `D:\GitHub\agent-runtime-java` | **否（全量）** | **615** | **660** | **14** | **✅** |
| L-f | `agent-solution` | `D:\GitHub\agent-solution` | **★是** | 1 | 1 | 1 | ✗ |
| L-g | `agent-studio` | `D:\GitHub\agent-studio` | **★是** | 1 | 1 | 1 | ✗ |

**由此得出三条硬性口径**（`66 §2.2`:201-206）：
1. **`agent-runtime-java` 是唯一能做"分支/历史"取证的仓** ⇒ `65` 的 14 分支全景、`v1→v3` delta 追踪只对该仓成立；**别的仓"没有分支"多半是没 fetch，不是真没有**。
2. **浅克隆的 tip tree 是完整的** ⇒ `62`/`63` 的"单分支快照"文件级结论仍成立，但**不得引申为"该仓只有/没有某分支"**。
3. 要下分支级结论，先 `git fetch --unshallow`（行动项 `BK-05`）。

**时效边界**：本地 `jiuwenswarm` 的 `dev-stable` 落后远端 **2,887 个提交**（`f38d72ba`(09-21) → `c5f80312`(09-24)），本文一律同时标两个 sha；`agent-studio` HEAD `ba3826e` 比其他仓**旧约两个月** ⇒ 低码侧结论时效性最弱，施工前须重拉并对 §4.3 两张表做结构 diff（`64 §5.2`:166、`66 §2.1`:175-177）。

### 0.4 探针纪律（本轮实测出的三类假阳性 + 一个路径陷阱）

| # | 陷阱 | 实测数字 | 纪律 | 出处 |
|---|---|---|---|---|
| 1 | **子串匹配 `-F otel`** | `agent-runtime-java` 命中 6 处 = `remoteLabel`(4) + `hotel`(4，去重 6 文件)；词边界 `\botel\b` = **0** | 判"某框架有没有 OTel"**必须做词边界复核** | `65 §2.2`:136-141 |
| 2 | **二进制参与正则** | `agent-studio` 上 `\btraceparent\b\|\bX-B3-\|\bb3\b`：**含二进制 281 文件 ⇒ 仅 UTF-8 文本 0 文件** | 探针**先按扩展名白名单 + UTF-8 严格解码过滤**，再匹配 | `66 §0.3` T-1:55-64 |
| 3 | **前端 HTML 标签污染通用词** | `\bspan\b`：231 文件 → 排除 `</?span[\s>/]` 后 **80**（污染 151 = **65%**，其中 `frontend/` 下 214/231=93%）；`\bdiv\b` 355 中 353、`\bstyle\b` 275 中 243 都在 `frontend/` | **含前端的仓必须排除 HTML 标签与前端目录** | `66 §0.3` T-2:66-78 |
| 4 | **`git ls-tree <ref>:<dir>` 路径相对 `<dir>`** | 实测把 `deploy/observability/README.md` 拼成了仓根 `README.md` | 从全量 `ls-tree -r <ref>` 按前缀过滤，再用**仓根相对路径**取文件 | `66 §0.3` T-3:80-83 |
| 5 | **脚本 `cwd` 静默跑错仓** | `65` 的 `inv_arj.py` §I/§J 与 `inv_extra.py` §I 产出**假结论"origin/finance 不存在"**，已用显式 `cwd` 重跑修正 | 凡断言"某 ref/某文件不存在"，**必须先回读该命令的 `cwd` 指向** | `65 §0.2`:44 |

**"某仓产不产遥测"的横向探针矩阵**（七仓 × 11 组词边界，**主源命中文件数**；源 `66 §2.3`:212-227，主源/测试双列见 `66 附录 B`:722-734，本文两列都保留于 **附录 F**）：

| 仓 | SDK-OTel-import | TracerProvider | MeterProvider | LoggerProvider | Span-exporter | Metric-exporter | Micrometer | traceparent | gen_ai |
|---|---|---|---|---|---|---|---|---|---|
| `agent-core` (L-a) | **23** | 7 | 0 | 0 | 8 | 0 | 0 | 1 | 9 |
| `agent-runtime` (L-b) | 4 | 2 | 0 | **5** | 0 | 0 | 0 | 2 | 1 |
| `jiuwenswarm` (L-c) | 11 | 3 | **2** | **2** | 1 | **1** | 0 | 1 | 5 |
| `agent-core-java` (L-d) | 10 | 2 | 0 | 0 | 4 | 0 | 0 | 0 | 4 |
| **`agent-runtime-java` (L-e)** | **0** | **0** | **0** | **0** | **0** | **0** | **0** | 1 | **0** |
| `agent-solution` (L-f) | **25** | 4 | 0 | 0 | 3 | 0 | **9** | **13** | 7 |
| **`agent-studio` (L-g)** | **0** | **0** | **0** | **0** | **0** | **0** | **0** | **0** | **0** |

**四条读法**（`66 §2.3`:222-227）：① **L-e 与 L-g 是唯二"全零"，理由完全不同**——L-e **有依赖声明**（`pom.xml` 钉 `opentelemetry.version=1.64.0`，只为替下游保版本）但零代码使用；L-g **连依赖声明都没有**，走自己的 DB 表通道（§4）；② **L-c 是七仓唯一 `MeterProvider=2` 且 `Metric-exporter=1`** ⇒ "只有它真正产 metrics"；③ L-b 的 `LoggerProvider=5` 全在 `foundation/audit/`（`emitter.py`/`facade.py`/`audit_v2/emitter.py`）⇒ **审计走 OTel LogRecord**；④ L-f 的 Micrometer=9 / traceparent=13 最高 ⇒ 运维面 + 跨系统传播最强。

### 0.5 证据边界与缺口统一台账（`BQ-nn`）

| 新编号 | 边界/缺口 | 原编号 | 出处 | 现行状态 |
|---|---|---|---|---|
| BQ-01 | `jiuwenswarm` 审计内核不在本地（`audit.py:5-7` `from openjiuwen_runtime.foundation import audit`）⇒ 字段字典当时未证 | 62 B-1 / 62 G-1 | 62:19, 331 | **✅ 已闭合**：`agent-runtime/foundation/{audit,audit_v2}` 取证完成（§2.6） |
| BQ-02 | 开源版审计被 `is_enterprise()` 门控 ⇒ **开源版审计 = no-op** | 62 B-2 | 62:20、66:513 | **仍成立**：P6 审计对账只在企业版口径成立 |
| BQ-03 | 21 条指标自述 "Enterprise-compatible metric catalog" ⇒ 是企业版对齐口径，非通用开源承诺 | 62 B-3 | 62:21 | 仍成立（引用 `METRIC_SPECS` 时须带此限定） |
| BQ-04 | **未跑运行时**：全部为静态源码证据；21 条指标"运行期是否真发"未证 | 62 B-4 / 62 G-2 | 62:22, 332 | **未闭合**，挂 `Q-02` |
| BQ-05 | `jiuwenclaw.session.state` 的 `transition` 取值域未穷举 | 62 G-3 | 62:333 | 未闭合（社区建议第 9 项） |
| BQ-06 | 企业版发行物（jar/镜像）与 `dev-stable` 的差集未取 | 62 G-5 / 62 C-4 | 62:335, 749 | **部分闭合**：部署模板已证（28 handler + 24 模板），**发行物仍未证** |
| BQ-07 | `agent-solution` 首检失败（Windows 长路径 + NTFS 保留名），经 `core.longpaths=true` + `core.protectNTFS=false` + `git reset --mixed HEAD` 修复，索引重建为 **3,503 文件** | 63 B-1 | 63:18 | 复现命令见附录 E；引用文件数须标"索引重建后" |
| BQ-08 | 本文所有 Java 侧引用均为**读到源码行**；行数按目录主题首次命中归集、**含测试代码**，只用于判断投入规模 | 63 B-2/B-6 | 63:19, 23 | 口径限定，引用 42,000 行等数字时必须带 |
| BQ-09 | **未跑 `mvn install`**（需 JDK17+/内网依赖）⇒ "可复用"判断基于结构与 Spring/OTel API 契约，**不等于编译通过** | 63 B-5 | 63:22 | 未闭合 |
| BQ-10 | `agent-solution` 的三个 Python 工程（`agent-runtime-ext-python`/`agents/edp-agent-python`/`agent-evolve`）与 Java 部分**无 Maven 关系**（README 明示"不存在 parent 或 reactor 聚合"） | 63 B-4 | 63:21 | 结构性事实（§3.3） |
| BQ-11 | 六仓分层里 L-e 当时**未下载** ⇒ 对"运行时接入面"的判断以 `agent-solution` 扩展层为边界，不越界推断 | 63 B-3 / 63 Q-9 原建议 | 63:20, 735 | **已作废**：主人已下载该仓（`64 §2`/`65 §2`） |
| BQ-12 | `agent-runtime-java` 仓库全景（14 分支 / 677 文件 / 499 个 `.java`） | 65 B-7 | 65:35 | ✅ |
| BQ-13 | L-e 是否产遥测：19 关键字 × 499 个 `.java` ⇒ **真命中 0** | 65 B-8 | 65:36 | ✅（`D-49`） |
| BQ-14 | 敏感信息系列 5 条分支与 `main` 的 diff | 65 B-9 | 65:37 | ✅（§5.2） |
| BQ-15 | `icbc_shanghai` 工行版：worktree 检出 + 68 个 `.java` 全清单 | 65 B-10 | 65:38 | ✅（§5.3、附录 B） |
| BQ-16 | `agent-core-java@finance`：`git fetch origin finance` + 文件级差集 | 65 B-11 | 65:39 | ✅（§5.2、§3.6） |
| BQ-17 | 子模块锁定点 gitlink = `aa630253` | 65 B-12 | 65:40 | ✅（§0.1 第 3 条） |
| BQ-18 | **6/7 仓浅克隆** ⇒ 6 仓上任何"跨分支 diff/提交计数/历史演进"结论**不可复现** | 66 B-13 / 66 G-1 | 66:22, 301 | ✅（§0.3，本文档最重要取证边界） |
| BQ-19 | **本地 remote-tracking 严重陈旧**（落后 2,887 提交） ⇒ "以最新为准"失效 | 66 B-14 / 限-1 | 66:23, 578 | ✅；行动项 `BK-05`（对齐 `c5f80312`） |
| BQ-20 | `jiuwenclaw`(旧名) → `jiuwenswarm`(新名) 是**产品改名换代** | 66 B-15 | 66:24 | ✅（§5.5，方向见 `D-42`） |
| BQ-21 | `jiuwenswarm` 远端 108 分支只看了 10 个候选（`dev-stable-trace`/`dev-stable-ee` 等未深挖） | 66 G-2 | 66:302 | 未闭合（§5.6 列了 10 条候选） |
| BQ-22 | `agent-solution` 只有 `main` 一个分支（浅克隆 + 远端仅 main）⇒ Java 集成结论限于 main 快照 | 66 G-3 | 66:303 | 可接受（main 是其发布线）；**行业分支见 §1.3 裁决行** |
| BQ-23 | `agent-studio` 仅 `develop` 单分支 + HEAD 旧 2 个月 ⇒ 能力清单可能已过时 | 66 G-4 / 64 ST-5 | 66:304、64:199 | 未闭合，施工前必须重拉 |
| BQ-24 | `dev-stable` 的 `telemetry/enrichment/callbacks.py`（**2,086 行**）未细读 ⇒ 内容增强细节缺失 | 66 G-5 | 66:305 | 未闭合（归下一轮） |
| BQ-25 | `dev/enterprise_kub` 的 React 4 页（`TraceTab` 893 / `TokenUsageTab` 570 / `AuditRulesTab` 299）**仅导出未细读** | 66 G-6 | 66:306 | 未闭合，**对我方产品设计价值最高**（`BK-07`） |
| BQ-26 | L-e 当时 README 与代码不一致的教训：`agent-runtime` README 描述 `foundation/` **只提** SQLite/MySQL、端口、虚拟环境、Docker、日志，**没提审计**，但代码 `from openjiuwen_runtime.foundation import audit` 明确存在 ⇒ **README 与代码不一致，以代码为准** | 62 C.1 注 | 62:740 | 纪律，仍适用 |

### 0.6 对上游仓库做过的仓库级动作（透明留痕，源 `66 §0.4`:85-94）

| 动作 | 影响 | 备注 |
|---|---|---|
| `git fetch origin +refs/heads/dev-stable:refs/remotes/origin/dev-stable` | 1 个 remote-tracking ref：`f38d72ba` → `c5f80312` | 对齐远端，必要且有益 |
| `git fetch --depth=1 --filter=tree:0 origin <sha>` × 10 | 拉入 10 个候选分支的 commit 对象 | 轻量，不取 tree/blob |
| `git fetch --depth=1 --filter=blob:none origin +refs/heads/<b>:refs/remotes/origin/<b>` × 6 | 新增 6 个 remote-tracking ref | 取 tree 不取 blob |
| **副作用**：`remote.origin.promisor=true` + `remote.origin.partialclonefilter` | 仓配置 | **partial clone 语义，保留**（移除会使缺对象直接报错）。回滚：`git config --unset remote.origin.promisor && git config --unset remote.origin.partialclonefilter` |

**未发生**：未改工作区、未 checkout（除 §5.3 的 worktree）、未删分支、未 commit、未 push。

**多份 clone 处置**（`66 §2.5`:263-295）：

| 副本 | 真实身份 | 实测 | 处置建议 |
|---|---|---|---|
| `D:\temp\jiuwenswarm` | **改名前旧副本残留**（重要修正：**不是空壳**） | HEAD 分支 `dev/enterprise_kub`（unborn / 0 提交）、remote 指向组织仓、**工作区 1,383 个文件**、变动 17 行、目录时间戳 09-21 13:30 | 上一轮判"0 文件空壳"是错的（当时数的是 `git ls-files`，unborn ⇒ 0 跟踪文件）。**已无独有价值**（`origin/dev/enterprise_kub` = `ea98feca`，可达 1,141 提交，正式仓能读 sha、残留副本不能）⇒ **可回收，但本轮不动手**（个人目录、非本仓，只报告不执行） |
| `D:\GitHub\_arj-icbc` | `agent-runtime-java` 的 **linked worktree**（非独立副本） | `git worktree list --porcelain`：主 worktree HEAD `41e8543b…`(develop) / 本 worktree HEAD `4261937d…`(icbc_shanghai) | 是 `65 §4` 工行版取证的载体。`git worktree remove` 可回收磁盘，**但会丢取证基座 ⇒ 建议保留至施工结束**；**工行版凭据证据在轮换前不得扩散**（`65 附录 D`:895） |

---

## 1. 仓与分支台账

### 1.1 七仓主台账（层 / 仓 / 分支 / HEAD / 版本 / 可观测角色）

> **"版本"列**：Python 取 `pyproject.toml`（唯一硬判据，见 §0.2）；Java 取 Maven 坐标与 `@since`。**"—" 表示本轮未取证**，不得凭印象填。

| 层 | 仓 | 语言 | 分支 | HEAD（本地/远端） | 版本 | fetch/深度 | 可观测角色 | 取证文档 |
|---|---|---|---|---|---|---|---|---|
| **L-a** | `openjiuwen/agent-core` | Python | `dev-stable` | `c7e844b5`（09-21 16:59，5,137 tracked） | **—（未取证）** | 浅克隆（1 提交 / 1 分支） | **span 生产者**：span 创建/命名/属性/轨迹事件/脱敏/导出/provider 生命周期；**仅 traces**（11,396 行 / 32 文件） | `62` |
| **L-a′** | `agent-core` 的 `core/session/tracer` | Python | 同上 | 同上 | — | 同上 | **第二套原生 span 模型**（非 OTel，JSON/会话存储）：`TraceAgentSpan`/`TraceWorkflowSpan` ⇒ 低码侧真正的 span 源 | `64 §3.2` |
| **L-b** | `openJiuwen/agent-runtime` | Python | `develop` | `c115498`（09-24） | **—** | 浅克隆 | **审计内核 + EE 部署栈 + 运行时诊断**：`foundation/{audit,audit_v2}` 走 **OTel LogRecord**；Redis 计数（评估） | `62 附录 C`、`66 §3.7` |
| **L-c** | `openJiuwen/jiuwenswarm` | Python | **`dev-stable`** | `f38d72ba`(09-21) → **远端 `c5f80312`(09-24)** | **0.2.3** | 浅克隆；本轮 fetch 补 16 ref（partial clone） | **信号补齐 + 治理接线**：metrics（**21 条 `METRIC_SPECS`**）+ logs + 会话遥测 + 富化四件套 + 审计接线 + `TelemetryProviderExtension` | `62`、`66` |
| **L-d** | `openJiuwen/agent-core-java` | Java | `develop` | `2347d386`（09-24；`63` 记 `2347d38`） | 依赖坐标 `com.openjiuwen:agent-core-java:0.1.15`；`main` = `a4693d99`（"for v0.1.12"） | 浅克隆（3 分支 tip 在） | **Java 执行内核 + 全套 OTel**：`extensions/tracerotel` + `agentteams/observability` + `core/session/tracer`（可观测 10,645 行）；**traces-only**，含 `openjiuwen.workflow.*` 节点级 | `63 §2.1`、`65 §5` |
| **L-d′** | 同上 | Java | **`finance`** | `664cd327`（2026-06-27）；gitlink 锁定 **`aa630253`**（05-21） | — | 本轮 `git fetch origin finance` | **金融定制内核**：**完全没有 OTel 接入层**（`D-52`） | `65 §5` |
| **L-e** | `openJiuwen/agent-runtime-java` | Java | `develop` | `41e8543b`（09-23）；`main` `1d95269e`；发版线 `0.1.0`/`0.1.1`/`0.1.2` | `com.openjiuwen:agent-runtime-java:0.1.2`（`A2APropagationHeaderRegistry` `@since 0.1.2`） | **全量（615 提交 / 14 分支）⇒ 唯一 L3 可证仓** | **HTTP/A2A 接入 + 会话编排 + 安全加固**；**一行业务遥测都不产**，只把守 traceparent 传播与入站 metadata ⇒ **把关口不是生产者** | `64 §2`、`65 §2` |
| **L-e′** | 同上 | Java | **`icbc_shanghai`** | `4261937d`（2026-05-22） | — | worktree `_arj-icbc` 检出 | **工行上海手机银行 EDPAgent Java 运行包**（68 个 `.java`）；**零 OTel**，只有 slf4j + 北向 SSE + Redis | `65 §4` |
| **L-f** | `openJiuwen/agent-solution` | Java+Python | `main` | `940ed7f`（09-07） | 本仓 `0.1.1`（ReleaseNote v0.1.1 / 2026-08-30）；另有行业分支 `0.1.1`/`common`/`electric`/`manufacturing`/`metallurgy`/`oil-chem`/`transportation`，**未见 `finance`** | 浅克隆（索引重建后 3,503 文件） | **行业无关装配层**：总线（网关/事件总线/注册发现）+ 客户端 SDK + runtime 扩展（OTel 中间件/轨迹审计/治理）+ core 扩展 + agents + 自进化 + 银行示例；**中间件只导 traces、不产 metrics**；Micrometer 运维面 | `63 §2.2` |
| **L-g** | `openJiuwen/agent-studio` | Python(TSX) | `develop` | `ba3826e`（**2026-07-31**，比其他仓旧约 2 月） | **—** | 浅克隆（1 分支） | **零码/低码可视化平台**：**OTel 零**（连依赖声明都没有），但**节点级 span 完整** ⇒ 走它自己的 `trace_detail`/`trace_summary` **DB 表** | `64 §3`、`66 §2.4` |

### 1.2 分层结论（一句话版）

> **`agent-core` 是 span 生产者，`jiuwenswarm` 是信号补齐者 + 治理接线者，`agent-runtime/foundation` 是审计内核；Java 侧 `agent-core-java` 另造一套等价 OTel 层、`agent-solution` 是装配与治理中间件、`agent-runtime-java` 是接入把关口；`agent-studio` 是低码的第二条（非 OTel）通道。**
> **换框架时真正变的只有 L-a；L-c 这层等价物可以由我方自己的适配包替代。**（`62 §1.1`:30-31）

**关键判断（直接决定 §6 的接法）**：主人的上一版认知"openJiuwen 三信号齐"**须收紧为"两层合起来才齐"**。单看 L-a 是 traits-only；单看 L-c 只能给已有 span 加属性、发指标，**不能自己造 span**（span 全在 L-a 造）⇒ **必须双层一起接**（`62 §1.1`:39、`62 §3.4`:419-430）。

### 1.3 24 仓下载终局裁决（源 `64 §5.1`:152-162，含 `62 §C.5` 的优先级理由）

| 裁决 | 仓 | 理由（实测） |
|---|---|---|
| **已下并取证（7）** | `agent-core` · `agent-runtime` · `jiuwenswarm` · `agent-core-java` · `agent-runtime-java` · `agent-solution` · `agent-studio` | 七仓分层 + L-g 低码 ⇒ **openJiuwen 侧与可观测相关的仓已全部到手** |
| **不下** | `agentos` | **只有 bash + git submodule 指针，clone 拿不到实现** |
| **不下** | `agent-protocol`（C++ MCP/A2A SDK）· `agent-memory` · `agent-dx` · `agent-infer`（vLLM）· `skillhub` · `agent-store` · `agent-plugin` · `relay` · `sciencediscovery` · `jiuwensymbiosis` | 与 OTLP 采集/语义/治理**无交集**；`agent-infer` 仅自建推理时才需要，属另一议题 |
| **不下** | `deepsearch` | 独立上层应用（研究框架），不是新采集面；若要对照"别人怎么消费我们的数据"再看 |
| **可看不下** | `docs`（各 SIG 手册）· `community`（章程/**CLA**）· `.gitcode`（模板） | 网页可查；CLA 在真要向上游贡献时再处理 |
| **勘误（0926 同日）** | `agent-core-java@finance` · `agent-runtime-java@icbc_shanghai` | ★初稿裁决**只在"仓"这一层成立**：银行相关内容藏在**分支维度**（`git ls-remote --heads` 一条命令即可确认，成本极低）。本文各仓初版只取默认分支 ⇒ **取证盲区，由 `65` 补齐**。**纪律：裁决"某仓没有 X"必须同时说明查了哪些分支** |
| **终局结论** | — | **仓层面：无新增下载需求；分支层面：`finance` 与 `icbc_shanghai` 必须一并取证（§5）**。能力缺口已不是"缺代码"，而是"低码第二条通道要不要接"（**已批复走路线 A**，§4.5） |

**`62 §C.5` 的当初优先级（保留作回溯，含两点未闭合）**：`agent-solution`（P0，自述"面向**金融**、制造、电力、交通、油气矿山、公共事业等行业的解决方案"= 银行场景直接参照物且是 Java）· `agent-core-java`（P0，主人信创域是 Java/Spring AI ⇒ 评估 Java 侧对标或复用的唯一入口）· `agent-studio`（P1，"要看低码侧可观测只能看此仓"）· `agent-runtime-java`（P2，当时 29 star 较新）· **P3 可不下**：`deepsearch` · `sciencediscovery` · `jiuwensymbiosis` · **`agent-os`** · `agent-infer` · **`model-router`** · `agent-store` · **`agent-tools`** · `agent-dx`。
> ⚠️ **未闭合的名称不一致**：`62 C.5` 写 `agent-os`/`model-router`/`agent-tools`/`agent-store`，`64 §5.1` 写 **`agentos`**/`agent-plugin`/`relay` 且未列 `model-router`/`agent-tools` ⇒ 两文合并后命名条目并集为 **25**，而"24 仓"是组织页实测总数（`.gitcode` 是否计入仓亦未定）。**逐仓名-数对账未完成 ⇒ 见 §9 未安置第 3 条。**

**投入产出结论**（`62 §C.5`:798）：`agent-runtime` 那一步是**本轮最高性价比动作**（一次闭合 4 个原"未证"项：BQ-01 审计内核 / 前台是否闭源 / 前台能力面 / 企业版栈）。

## 2. Python 三仓：L-a `agent-core` · L-c `jiuwenswarm` · L-b `agent-runtime`

> 主体吸收 `62`（正文 + 附录 C）；两代对比结论吸收 `66 §3.4/§3.7`。数字口径修正见 §2.8 与 §7.6。

### 2.1 三层分工（`62 §1.1`:33-37）

| 层 | 仓 | 包名 | 可观测职责 | 信号 | 代码规模 |
|---|---|---|---|---|---|
| **L-a** | `openjiuwen/agent-core` | `openjiuwen` | span 创建/命名/属性/轨迹事件/脱敏/导出/provider 生命周期 | **仅 traces** | **11,396 行 / 32 文件** |
| **L-b** | `openJiuwen/agent-runtime` | `openjiuwen-runtime-foundation` | 审计 SDK 内核（UA/EVT 字段映射、session 注册表、OTLP emit） | 审计流 = **OTel LogRecord** | `audit/` **16 文件** + `audit_v2/` **5 文件**（行数见 §7.6，`62` 原文三数不自洽） |
| **L-c** | `openJiuwen/jiuwenswarm` | `jiuwenswarm` | metrics + logs、21 条指标目录、会话遥测、富化、审计接线、扩展点 | **traces+metrics+logs** | **`telemetry/` = 19 个 `.py` / 7,008 行**（本地 `f38d72ba`）；远端 `dev-stable` `c5f803122` 为 **7,045 行** |

> ★ **口径裁定**：`62 §1.1` 与 `63 §1.1`、`65 §1.1` 写的"**7,673 行 / 27 文件**"**未标本地/远端基线、不可复现**；`66 §3.4` 写"19 文件 / 约 7,600 行"是**同一数字的模糊化重复**。⇒ **本文采 `64 §8.1`(64:222) 与 `00 §6`(106) 的实测值：19 个 `.py` / 7,008 行（远端 7,045）**，文件数三处一致、行数采带基线标注者。

### 2.2 能力域 × 双侧支持度（`62 §1.2`:43-63，19 项全量）

| # | 能力域 | agent-core | jiuwenswarm | 说明 |
|---|---|---|---|---|
| 1 | LLM 调用 span | ✅ 强 | ➖ 只加属性 | `llm.call`(CLIENT) + `llm.reasoning` |
| 2 | 工具调用 span | ✅ 强 | ➖ 只加属性 | `tool.{name}`(INTERNAL)，两处命名一致 |
| 3 | Agent 生命周期 span | ✅ 强（harness rail 拥有） | ➖ | `agent.{mode}.{sid}` / `.invoke` / `.task_iteration.N` / `.react_iteration.N` |
| 4 | 团队协作 span | ✅ 强 | ➖ | `task.{id}` 族 + `agentteam.*` 约 20 键 |
| 5 | 轨迹事件（v2） | ✅ **独有** | ❌ | 事件即短命 span + `add_event` 双通道；`schema_version=2` |
| 6 | 上下文窗口/压缩追踪 | ✅ **独有** | ❌ | `context.window.commit`、`compaction.completed`、四态 |
| 7 | 会话与 root 注册 | ✅ 强 | ✅ 会话遥测 | L-a：`_root_registry[sid]→Span`；L-c：活跃/stuck 巡检 |
| 8 | 跨度活性/收敛 | ✅ 强 | ✅ 注册表 | `ActiveSpanTracker` / `SpanRegistryProcessor`(max+ttl) |
| 9 | **metrics 信号** | ❌ **零** | ✅ **21 条** | L-a `grep get_meter\|create_counter\|MeterProvider` = **0 命中** |
| 10 | **logs 信号** | ❌ **零** | ✅ 三 provider 之一 | L-a `grep LoggerProvider\|OTLPLogExporter` = **0 命中** |
| 11 | 上报端脱敏 | ✅ `redaction.py` | ➖ 复用 | **hash 非抹除**（§2.3 E-2） |
| 12 | 后端投影 | ✅ `backend_projection.py` | ➖ | span 级 exporter 包装，Langfuse 专用 |
| 13 | 导出器 | ✅ otlp_grpc/http/console/file | ✅ otlp×3 + none | L-a 有**本地文件导出 + 7 天保留** |
| 14 | provider 生命周期 | ✅ `demand.py` 引用计数 | ✅ `ProviderBundle(owns_*)` | **两套机制并存 ⇒ `D-17`/`D-36`** |
| 15 | 审计（UA/EVT） | ❌ | ✅ 接线（内核在 L-b） | 6 个 SUBMDL、HTTP 中间件、路由三元组 |
| 16 | 内容富化 | ✅ 结构化消息 | ✅ **四件套** | tokens/skills/messages/callbacks |
| 17 | 第三方桥接 | ✅ Codex bridge + OTel receiver | ➖ | 可接收外部 OTLP trace（gzip 解压解析） |
| 18 | 扩展点 | ✅ 回调/processor/exporter 注入 | ✅ `TelemetryProviderExtension` | **结合方案的主挂点（§6.2 P1）** |
| 19 | 低码工作流节点级遥测 | ~~❌~~ | ~~❌~~ | ⚠️ **本文裁定：该行的"空白"结论已作废** —— `agent-core` 的 `core/session/tracer/span.py` 就有 `TraceAgentSpan`/`TraceWorkflowSpan`，低码真载体 `agent-studio` 节点级 span 完整、只是走 DB ⇒ **以 §4 与 `00` R-13 为准**（`64 §9` M-9:260 独立复测同向） |

### 2.3 对早期版本（`49`）的三处更正 + 两处新报（`62 §1.3`:67-73）

| # | `49` 原文 | 源码实证 | 方向 | 本文编号 |
|---|---|---|---|---|
| E-1 | `LANGFUSE_SESSION_ID = "langfuse.session.id"`（依据 `tests/conftest.py` 测试桩） | **`semconv.py:238`** 真值 = **`session.id`**，注释明写 `"session.id" (NOT "langfuse.session.id")` | 利好：H2「身份键前缀致零命中」进一步消解 | `D-47` |
| E-2 | 打开 `redact_prompts/completions` 后内容变 `[REDACTED]`（全丢） | **`redaction.py:20-31`**：实为 **`sha256:<hex[:16]>`**，同输入同 hash ⇒ **可关联、不可逆**；未开时仍有 `truncate`（默认 **40960** 字符，`...<truncated N chars>` 后缀） | 利好但**仍不建议开**（违反 `00` R-1 档④"正文保留原文"） | `D-47` |
| E-3 | "openJiuwen 无上报端脱敏等价物" | L-a **存在** `redaction.py`(60 行) 与 `backend_projection.py`(244 行 `BackendProjectingSpanExporter`) | 利好：多一个可选脱敏落点 | `D-47` |
| E-4（新） | — | **工具内容键双命名**：L-a 写 `gen_ai.tool.input`/`.output`/`.call.arguments`/`.call.result`；L-c 写 `gen_ai.tool.arguments`/`.result` ⇒ 我方 collector 当时只盖 `gen_ai.tool.result` 一条 | ⚠️ **P0 脱敏漏项** | **`D-06`** |
| E-5（新） | — | `semconv.py` 暴露 `openjiuwen.*` 一族：成本（`…usage.input_cost/output_cost/total_cost`）、TPOT（`…response.tpot_ms`）、logprobs、token ids、流式增量、轨迹 payload | ⚠️ 上轮完全未知；其中 4 类含用户原文 | **`D-07`** |

### 2.4 L-a `agent-core` 十三项（`62 §2.1`:79-214，逐文件行号保留）

**A1 span 生成面：3+1 类，命名可机器分层**

| span 名 | kind | 谁造 | 证据 |
|---|---|---|---|
| `llm.call` | **CLIENT** | `callback_handler._open_llm_span` | `callback_handler.py:941-945` |
| `llm.reasoning` | INTERNAL | `_finalize_llm_span_output` | `callback_handler.py:1243-1247` |
| `tool.{tool_name}` | **INTERNAL** | `on_tool_call_started` **与** `harness/rail.py` 两处同名同 kind | `callback_handler.py:737-741`；`rail.py:869-874` |
| 轨迹事件（名 = 事件类型） | INTERNAL | `emit_native_trajectory_event` | `trajectory_events.py:78` |
| `agent.{mode}.{session_id}` | — | `build_run_span_name` | `run_span.py:41-68` |
| `agent.{agent_name}.invoke` | INTERNAL | harness rail | `rail.py:656-660` |
| `agent.{agent_name}.task_iteration.{N}` | INTERNAL | harness rail | `rail.py:479-483` |
| `agent.{agent_name}.react_iteration.{N}` | INTERNAL | harness rail | `rail.py:781-785` |
| `task.{task_id}` / `.created` / `.{status}` | — | teams `monitor_handler` | `monitor_handler.py:393,433,481,517,599` |
| `context.window.commit` | INTERNAL | `trajectory_events` | `trajectory_events.py:212` |

> **为何重要**：`agent.*`/`tool.*`/`llm.*` 前缀是稳定层次信号。对照 `00` R-11 —— 我方瀑布**当前丢 kind=`OTHER`、只认 `tool.name`**，而 L-a 给的是 **`gen_ai.tool.name` + kind=INTERNAL** ⇒ **R-11 的修法在 openJiuwen 场景同样必须做**，否则工具 span 进不了瀑布。

**A2 回调面：18 个**（`runtime.py` 的 `_callback_pairs()` 注册 **LLM 10 / Tool 3 / Agent 4 / Context 1**；jiuwenswarm 侧对应 13 个）。多出来的关键三个：`on_llm_input`(`callback_handler.py:466`，**完整入参在这里才齐**)、`on_llm_stream_completed`(`:614`，**TTFT/TPOT 锚点**)、`on_context_compression_state`(`context_compression_handler.py:59`，**压缩生命周期，jiuwenswarm 侧无**)。
> ⇒ **推翻"L-c 是 L-a 超集"的直觉：上下文压缩遥测只有 L-a 有。**（`62:106`；原文 `jjiuwenswarm` 系笔误，本文已正）

**A3 语义属性面：5 大命名空间**（`62:110-116`）

| 命名空间 | 键数 | 代表 | 备注 |
|---|---|---|---|
| `gen_ai.*` | 40+ | `gen_ai.input.messages` / `gen_ai.usage.*` | 与 OTel GenAI 语义约定基本对齐 |
| **`openjiuwen.*`** | **实测 62**（`62` 原文写"60+/63+"两处不一致 ⇒ 以 `56 §B7` 实测 **62 条** 为准） | `…usage.input_cost` / `…response.tpot_ms` / `…logprobs` / `…stream.tool_call.arguments_delta` | **上轮未知**；含成本与性能深指标 |
| `agentteam.*` | 20+ | `agentteam.task.status` / `member.restart_reason` / `plan.approved` | 团队协作专有 |
| `deepagent.*` | 3 | `deepagent.task.iteration` / `loop_event` / `agent.name` | |
| `langfuse.*` | 3 | `langfuse.observation.{input,output,type}` | 仅 Langfuse 投影用；**`session.id` 例外（无前缀）** |

**A4 轨迹事件面（v2）—— L-a 最独特的资产**：两条通道并行（`trajectory_events.py`）——`emit_native_trajectory_event()` → **独立短命 span**（`name = event_kind`）；`record_native_trajectory_log_event()` → **`add_event`** 挂当前 span。事件自带**单调序号 + 纪元**：`OJ_TRAJECTORY_SUBJECT_SEQUENCE` + `OJ_TRAJECTORY_SEQUENCE_EPOCH` + `OJ_TRAJECTORY_EVENT_ID`(uuid4) + `OJ_TRAJECTORY_RECORDED_AT_UNIX_NANO` ⇒ **不可变、可去重、可排序**。⚠️ **schema 双轨**：`callback_handler` 写 `OJ_TRACE_SCHEMA_VERSION="1"`，`trajectory_events` 写 `"2"`（`:81,91`）⇒ 我方解析器必须容忍两版本并存（`D-16`）。

**A5 上下文窗口与压缩面 —— 我方当前完全缺的能力**（`62:130-138`）：`emit_context_window_commit` → `context.window.commit`，payload 含 `window_id`/`base_window_id`/`delta`/`complete`/**`messages` 全量**；`transition_kind` ∈ {`epoch_baseline`,`compaction`}；压缩四态 `completed`/`noop`/`skipped`/`failed`（仅 `completed` 发事件，`context_compression_handler.py:66`）；因果链 `caused_by_operation_id`/`input_window_id`/`output_window_id`；物理请求留存 `_model_requests_by_operation[op_id] → [{request_id, inference_id}]`。
> **对账价值**：正好补 `00` R-15 / `RUN-016` 的 `missing_contract`「缺少上下文截断判定事件和推理轮次分母」——**分母与事件都在这里**。

**A6 会话与 root 注册面**（`62:140-147`）：`_root_registry: dict[session_id, Span]`（`span_context.py:481`，带 `RLock`）、`set/get/clear_root_span(session_id=…)`、**惰性失效**（`get_root_span` 只返回 `is_recording()` 的 root，非 recording 自动 pop，`:706-721`）、`set_ambient_root_span`/`get_bound_root_span`（宿主 provider 场景兜底）、`next_trajectory_subject_position(session_id, subject_id)`（按会话+主体发号）、`queue/consume_context_window_compaction`。

**A7 跨度活性与收敛面**（`62:149-160`）：`ActiveSpanTracker(SpanProcessor)`(`span_context.py:79`)、`register_llm_span(call_id, span)`(`:145`)、**`close_llm_spans_by_parent(parent_span_id)`**(`:166`，父 span 结束时强制收敛悬挂 LLM span)、`flush_spans_for_trace(trace_id)`(`:308`)、`mark_span_forced_close(span, reason)`(`:61`)、`WRITE_ON_ENDED_SPAN` 防御(`callback_handler.py:779-785`)、`_drain_or_clear_stale`(`rail.py:1004`)、**`SafeSpanProcessor`**（包装任意 processor，**异常不外泄**）。

**A8 脱敏与截断面**（`redaction.py`，60 行全文读，`62:162-175`）：三要点 —— ① 默认**不脱敏**（`redact_prompts=False`）⇒ **PII 责任 100% 在我方侧**；② 打开后是 **hash**（可关联不可逆，但仍不可读 ⇒ 违反档④）；③ **截断不是脱敏**：`truncate` 只截尾，**手机号若在前 40960 字符内会原样保留**。

**A9 投影与导出面**（`62:177-185`）：`BackendProjectingSpanExporter`(`backend_projection.py:44-70`，仅 backend=`langfuse` 时投影，**失败降级为原始 span 不丢数据**)；**关键注释（文件头）**："SpanProcessor **不能**做这个：`on_end` 拿到的 `ReadableSpan.attributes` 是**只读属性**" ⇒ **脱敏只能做在 exporter 层或 collect 层**（这是 §6.2 P1 的权威依据）；`TraceFileExporter`(`file_exporter.py:52-120`，本地 JSONL + `retention_days` 清理)；`otlp_codec`(`otlp_codec.py:42-59`，**录制中** span 也能编码成 OTLP JSON，`_fix_hex_ids` 修 base64→hex)；`build_span_exporter`（console/file/otlp_grpc/otlp_http 四选一 + Basic auth）。

**A10 provider 装配与生命周期**（`62:187-193`）：`ObservabilityRuntime.initialize(config, *, span_exporter_override, tracer_provider_override, owns_provider, additional_span_processors)`；`TracerProvider(resource, sampler=ParentBased(TraceIdRatioBased(sample_rate)), span_limits=SpanLimits(max_attributes=…))`；**`ExternalProviderSpanTracker`**（`_INSTRUMENTATION_SCOPE_PREFIXES = ("openjiuwen.extensions.observability","openjiuwen.agent_teams.observability")` ⇒ 宿主拥有 provider 时**只追踪 AgentCore 自己的 span，不污染宿主**）；`demand.py` 进程级引用计数（`_RUNTIMES={"agent","team"}`，`acquire/release_observability_demand`，**最后一方释放才关 provider**）；两个进程级 processor 单例 `get_span_record_processor()`/`get_trajectory_span_processor()`。

**A11 团队协作面**（`agent_teams/observability/`，`62:195-199`）：`__init__.py` 明确 **两条 rail 必须成对挂载** —— `AgentObservabilityRail`（harness，team-agnostic）提供 agent span，`TeamObservabilityRail` 叠 `agentteam.*` 身份；`maybe_observability_rails()` 返回一对，"**只挂一条 = 有 trace 没 agent span，或有 agent span 没团队身份**"。`monitor_handler.py` 覆盖 team created/cleaned/completed、task open/close/status、**on-the-fly task**、**plan approval**、member/message/generic event。

**A12 第三方桥接面**（`62:201-205`）：`CodexSpanBridge`（1,357 行，把 Codex CLI rollout + SDK 工具事件投影成 openJiuwen span；`native_traceparent()` 返回 **W3C parent carrier**）；`CodexOtelTraceReceiver`(`codex/otel_receiver.py:113`，**能接收外部 OTLP trace**，gzip 限流解压 + protobuf/JSON 解析 + `_is_logical_model_span` 判定)；`rollout_trace.py`（285 行，稳定 ID 的 rollout 交付通道）。

**A13 明确不具备的（零命中实证，本文最重要单点结论）**（`62:207-214`）：
> **L-a 是 traces-only。** `grep -rn "get_meter\|create_counter\|create_histogram\|MeterProvider\|OTLPMetricExporter\|PeriodicExportingMetricReader"` = **0**；`grep -rn "LoggerProvider\|OTLPLogExporter\|BatchLogRecordProcessor\|get_logger_provider"` = **0**。
>  ⇒ 与 §0.4 探针矩阵的 L-a 行（MeterProvider=0、LoggerProvider=0、Metric-exporter=0）互证。主人的"我方是消费侧"定位在 openJiuwen 上**完全成立，且比 Spring AI 场景更彻底** —— Spring AI 至少经 Micrometer 有指标，openJiuwen 高码侧**只有 span**。

### 2.5 L-c `jiuwenswarm` 七项（`62 §2.2`:216-313）

**B1 三信号 provider 装配**：`ProviderBundle(owns_tracer, owns_meter, owns_logger)`(`provider.py:46`) + `coerce_provider_bundle()`（含 **Resource 冲突检测**，`:102-123`）；`build_default_providers()` 未启用时返回 `owns_* = False` 的空 bundle ⇒ **宿主已有 provider 时不自建**；三信号各有独立 exporter/endpoint/protocol/headers 环境变量（`config.py:205-256`），并自动拼 `/v1/{signal}`（`_signal_http_endpoint`，`provider.py:337`）。

**B2 21 条 `METRIC_SPECS` 全表（`metrics.py:37-77`）+ 取证初态 profile 快照（R-15/R-16 施工前）**

| # | 指标名 | kind | unit | 我方映射（现行 profile） |
|---|---|---|---|---|
| 1 | `jiuwenclaw.request.duration` | histogram | **s** | ❌ 未映射（注释明确）；受 `00` R-10 约束禁止旧映射 |
| 2 | `jiuwenclaw.request.count` | counter | {request} | ✅ `REL-016` |
| 3 | `jiuwenclaw.request.error.count` | counter | {request} | ✅ 改写 `RUN-002{result=error}` |
| 4 | `jiuwenclaw.agent.duration` | histogram | s | ❌ 未映射（须先登记 ID） |
| 5 | `gen_ai.client.operation.duration` | histogram | s | ✅ `RUN-005` |
| 6 | `gen_ai.client.operation.count` | counter | {call} | ❌ 未映射 |
| 7 | `gen_ai.client.token.usage` | counter | {token} | ✅ `RUN-011`/`RUN-012`（按 `gen_ai.token.type`） |
| 8 | `gen_ai.tool.duration` | histogram | s | ❌ 未映射 |
| 9 | `gen_ai.tool.call.count` | counter | {call} | ❌ 未映射 |
| 10 | `gen_ai.tool.error.count` | counter | {call} | ❌ 未映射 |
| 11 | **`jiuwenclaw.session.active`** | **observable_gauge** | {session} | ❌ 未映射（异步 gauge，`Q-04`） |
| 12 | `jiuwenclaw.session.created.count` | counter | {session} | ❌ 未映射 |
| 13 | **`jiuwenclaw.session.state`** | counter | {transition} | ❌ 未映射（**可当 USG-014/015 分子**，§6.6 P5） |
| 14 | **`jiuwenclaw.session.stuck`** | counter | {occurrence} | ❌ 未映射 |
| 15 | **`jiuwenclaw.session.stuck_age_ms`** | histogram | ms | ❌ 未映射 |
| 16 | `gen_ai.skill.call.count` | counter | {call} | ✅ `AGT-016` |
| 17 | `gen_ai.skill.duration` | histogram | s | ✅ `AGT-017` |
| 18 | `gen_ai.skill.error.count` | counter | {call} | ⚠️ 现行写 `AGT-018`，**方向错 ⇒ `D-19`**（`00` R-16 已作废） |
| 19 | `gen_ai.tool.token.usage` | counter | {token} | ❌ 未映射 |
| 20 | `gen_ai.skill.token.usage` | counter | {token} | ⚠️ 现行写 `RUN-015`，**语义错 ⇒ `D-18`**（`00` R-15 已作废） |
| 21 | `gen_ai.client.token.first_token_duration` | histogram | s | ✅ `RUN-004`（substring 命中） |

> **计数勘误（2026-09-27）**：逐行复算上表取证初态，实际是**有映射 9/21=42.9%**、其中**语义正确 7 条、错配 2 条、未映射 12 条**；旧文案的“10 条 / 正确 8 / 未映射 11”相互矛盾且与行表不符，作废。旧“6 条建议新登记”的列举也不自洽，不能作为目录立项清单。两条线仍同为 21 条 `METRIC_SPECS`（`64 §8.1`:224 实测）。
>
> **实施后状态（2026-09-27）**：当前 `openjiuwen-v1` 已按 `00` R-15/R-16 修正：**8/21 个源指标行映射正确、错配 0、未映射 13**；由于 `gen_ai.client.token.usage` 按 token type 分流到两个目录 ID，实际有 **9 条 profile mapping case**。逐行处置与回归断言见 `observability/backend/src/main/resources/semantic-mapping/openjiuwen-disposition-v1.json`。`gen_ai.skill.token.usage` 仍待目录/归属裁决，不能将“解除 RUN-015 错配”误读成“该信号已有新目录落点”。

**B3 会话遥测与 stuck 巡检（`session.py`）**：`SessionTelemetry.session_created/task_started/task_finished/task_cancelled/active_count`；**`check_stuck_sessions(now)`** 阈值 `stuck_threshold_ms` 默认 **300,000ms（5 分钟）**、`stuck_check_interval_s` 默认 **30s**；`run_stuck_checker(stop_event)` 后台巡检；产出 `jiuwenclaw.session.stuck` + `.stuck_age_ms`，`InFlightSession.stuck_reported` **去重**；`_emit_state(session_id, state, reason)` → `JIUWENCLAW_SESSION_STATE` + **`.reason`（状态+原因双字段）**；环境变量 `OTEL_SESSION_STUCK_THRESHOLD_MS`/`_CHECK_INTERVAL_S`。**`session.state` 与 `stuck` 是我方 `USG-014/015` 的直接供源**（`62 §4.2` P5 → 本文 §6.6）。

**B4 内容富化四件套（`enrichment/`）**：`callbacks.py`（**行数两处不自洽：`62` 记 2,072 / `66 §5.2` 记 2,086 ⇒ 见 §7.6**）—— `abort_current_llm_span(error)`、`EnrichmentStateRegistry`(max+ttl)、`MetricCallStateRegistry.start/finish(kind, identity)`；`messages.py` 312 行 —— `_bounded_json` 有界序列化、`serialize_input_messages`/`serialize_output_message`/`serialize_tool_definitions`、**`classify_decision(result) → (decision_type, tool_names)`**；`tokens.py` 376 行 —— **`count_context_tokens(messages, tools) → ContextTokenBreakdown`**（按 message / tool_definitions / skill **分项**）、`extract_usage(result) → UsageBreakdown`、**`_tool_definition_tokens(..., priming=)` 区分首轮**；`skills.py` 183 行 —— `extract_skill(tool_name, inputs, result) → SkillObservation`。

**B5 审计接线（UA/EVT；内核见 §2.6）**（`62:270-282`）

| 项 | 值 |
|---|---|
| 内核位置 | `openjiuwen_runtime.foundation.audit`（L-b） |
| 二分类 | **UA**（成功正常）/ **EVT**（失败/违规/异常/告警），`event_type = "UA" if success else "EVT"` |
| 6 个 SUBMDL | `gateway` / `agent` / `api_client` / `file` / `alert` / `sandbox` |
| 字段 | `SUBMDL`/`PROC`/`RESULT`/`MSG`/`UID`/`RSPCD`（成功 `0000`）/`session_id`/`request_id`/`user_id`/`bot_id`/`group_id`/`caller`/`extra` |
| 路由三元组 | `bind_audit_routing` → `(group_id, bot_id, user_id)`，`lookup_routing(session_id)` 回查 |
| HTTP 中间件 | `install_audit_middleware`：5 个 include 前缀；4 个 exclude（health / connection-status / **cron 轮询** / **projects 批量拉取**）；`proc_map` 3 条；`default_proc=http_request`；`error_proc=web_http_internal_error` |
| 跨组件 | 传 `DSTIP` 时自动补 `SRCIP`（`enrich_extra_with_hop_ips`） |
| 门控 | **`is_enterprise()`** ⇒ 开源版 **no-op**（`audit.py:47,125,176`）；异常只 warning，**永不影响业务** |
| 设计要点 | 用 `log_audit` 而非 `log_event`，**显式传 `caller`** 覆盖 SDK 栈回溯（否则 caller 恒为 `audit.audit_claw_log`） |

**B6 扩展点（结合方案的主挂点）**：
```python
class TelemetryProviderExtension(BaseExtension):
    @abstractmethod
    def build_providers(self, cfg: TelemetryConfig) -> ProviderBundle | None:
        """Return custom providers, or None to request the defaults."""
```
`BaseExtension` 生命周期 `initialize(ExtensionConfig)`/`shutdown()`；清单文件 `extension.yaml`（`MANIFEST_FILENAME`）。**`build_providers` 返回自定义 provider 即可整体替换默认 provider** ⇒ 我方可注入 `SpanProcessor`（脱敏）+ 自定义 exporter + metric reader，**且不 fork 上游**。与 `49 §0.2` K7 的 `RailManager.import_extension(folder_path)` **同族**：一个是**信号层**扩展点，一个是 **agent 行为层**扩展点。

**B7 配置与环境变量面（`OTEL_*`，`config.py:194-322`）**

| 变量 | 默认 | 备注 |
|---|---|---|
| `OTEL_ENABLED` | **`false`** | 遥测**默认全关**（与 `00 §4` 一致） |
| `OTEL_EXPORTER_TYPE` | `none` | |
| `OTEL_EXPORTER_OTLP_ENDPOINT` | `http://localhost:4317` | |
| `OTEL_EXPORTER_OTLP_PROTOCOL` | `grpc` | |
| `OTEL_{TRACES,METRICS,LOGS}_{EXPORTER,ENDPOINT,PROTOCOL,HEADERS}` | 继承通用值 | **三信号可分设** ⇒ 与 Java 侧"不支持分端点"正相反（`D-34`） |
| `OTEL_SAMPLE_RATE` | **1.0** | **无 Dify 式丢数**（Dify `OTEL_SAMPLING_RATE` 默认 0.1） |
| `OTEL_MAX_ATTRIBUTES` | **128** | ⚠️ 与 L-a 的 **200** 冲突（`D-17`） |
| `OTEL_ATTRIBUTE_VALUE_MAX_LENGTH` | **10240** | ⚠️ 与 L-a 的 **40960** 冲突（`D-17`） |
| `OTEL_REDACT_PROMPTS` / `OTEL_REDACT_COMPLETIONS` | `false` | **必须保持 `False`**（`00` R-2）；开 ⇒ hash |
| `OTEL_LOG_MESSAGES` | `true` | 保持 `True` |
| `OTEL_SERVICE_NAME` | **`jiuwenclaw`** | ⚠️ 即使新一代 `dev-stable` 也仍是 `jiuwenclaw`（`telemetry/config.py:298`）⇒ 包名不能单独作代次判据（§0.2）；L-a 默认 `openjiuwen-agent-teams` |
| `OTEL_CLAW_ID` | 空 | |
| `OTEL_SESSION_STUCK_THRESHOLD_MS` / `_CHECK_INTERVAL_S` | `300000` / `30` | |

### 2.6 L-b `agent-runtime/foundation`：审计内核与企业版形态（`62 附录 C`:705-768）

**`foundation` 的精确位置（唯一真值出处不是"文档说"，而是依赖声明）**：
```
"openjiuwen-runtime-foundation[link-mtls] @ git+https://gitcode.com/openJiuwen/agent-runtime.git@develop#subdirectory=foundation"
```
（`jiuwenswarm/pyproject.toml:23`）⇒ **仓 = `agent-runtime`｜分支 = `develop`（注意不是 `dev-stable`）｜子目录 = `foundation/`｜Python 包名 = `openjiuwen_runtime.foundation`**。`foundation/` 内部：`audit/` · **`audit_v2/`** · `config/` · `db/` · `log/` · `messaging/` · `security/`。

**审计字段字典（`audit/constants.py` 全文）**

| 组 | 内容 |
|---|---|
| **HEADER（11）** | `schema_version`·`timestamp`·`level`·`data_center`·**`system_code`**·`node`·`trace_id`·`txn_seq`·`pid`·`tid`·`caller` |
| **CONTENT（15）** | `UID`·`CUSTID`·`SRCIP`·`DSTIP`·`COST`·`UA`·`EVT`·`MSG`·`RSPCD`·`SUBMDL`·`PROC`·`SVRNAM`·`ACTION`·`SANDBOXID`·`RESULT` |
| **REQUIRED（9）** | `timestamp`·`level`·`UID`·`CUSTID`·`SRCIP`·`DSTIP`·`RSPCD`·`SUBMDL`·`PROC`（`UA`\|`EVT` 随 `event_type` 二选一） |
| **`RSPCD` 码表（7）** | `0000` 操作成功｜`E001` 认证失败｜`E002` 越权访问｜`E003` 会话过期｜`E004` 参数错误｜`E005` 系统异常｜`E999` 未知错误 |
| `LEVELS` | DEBUG / INFO / WARN / ERROR / FATAL |
| **时间纪律** | `TIMESTAMP_FORMAT_DEFAULT="yyyyMMdd-HH:mm:ss.SSS"`；**`NTP_SYNC_INTERVAL_DEFAULT="300s"`、`NTP_MAX_OFFSET_MS_DEFAULT=500`、`NTP_FAILOVER_DEFAULT=True`** ⇒ 审计对时钟准确性有硬要求，**但 SDK 明写不消费 NTP**（⇒ `D-35` / `00` I-8） |
| 传输形态 | `OTEL_LOGGER_NAME="openjiuwen.audit"`；`ATTRIBUTE_VALUE_MAX_LENGTH_DEFAULT=10240`；`PLACEHOLDER_DEFAULT="-"`；`SERVICE_NAME_PREFIX="jiuwenswarm-"` |

**关键推论**：审计走 **OTel LogRecord attributes**（`audit/attributes.py` 首行自述"按 format 字段清单组装 OTEL LogRecord attributes"）⇒ **解释了 `49 §0.1` K2 的"企业版 logs-only"：审计流即 logs 流**（与 §0.4 探针矩阵 L-b `LoggerProvider=5` 互证）。
**两代 SDK**：`audit/` 16 文件（`__init__/attributes/clock/config/constants/context/emitter/errors/facade/models/schema/validator` + examples 2 + tests 6）；`audit_v2/` 5 文件（`__init__/context/emitter/http/models`，**v2 走 HTTP 上报**）⇒ `66 §3.7`:531 据此判"审计 emit **已迁移并 SDK 化**（两代并存）"。
**`foundation` 里另有 `log_masking_rule.py`**（`applications/manager/manager_server/.../core/application_config/`）⇒ **日志脱敏已配置化**（迁移进度表见 §5.7）。

**企业版发行物实测（`62 C-2`/`C-4`）**

| 结论 | 证据 |
|---|---|
| **对方前台是开源的**（推翻早先"闭源镜像"论据） | `applications/observability/web/`（React+Vite+Tailwind+i18n 中英双语，Apache-2.0）+ `docker/observability.nginx.conf.template` + `Dockerfile.observability` 都在 `agent-runtime` 本仓 |
| **但该前端能力极窄** | `services/api.ts` 仅封装 `LokiApi.queryRange` → `/loki/api/v1/query_range`；页面只有 `AuditLogTab.tsx` + **`PlaceholderTab.tsx`**；`applications/observability/` 下**只有 `web/`，无后端服务** |
| **企业版部署栈完整可见** | `deploy/jiuwenswarm-ee/`：**28 个 handler + 24 个模板**，含 `otel.template.yaml`/`loki.template.yaml`/**`observability.template.yaml`（端口 5274，env `OBSERVABILITY_LOKI_URL`）**/`link-mtls.template.yaml`/`rabbitmq`/`minio`/`nfs-sc` |
| ⇒ **对方企业版可观测链路 = OTel Collector → Loki → 观测台前端（直连 Loki），只有 logs 一种信号进前台** | 这正是 `D-33` 闸门 **G-OTEL-1** 的由来（traces/metrics 静默丢失） |
| **对方自述的反面证据（我方价值论据）** | 对方 `2026-08-production-observability.md` 承认「**日志不足以定位问题**」：3MB／23 分钟真实样本中 **0 条业务日志、0 条 WARNING/ERROR**，约 **13,000 条为框架周期任务刷屏**；且 `AGENT_RUNTIME_LOG_LEVEL` 曾是**死配置** ⇒ **这是我方观测台存在价值的最强外部证据（对方自述）** |

### 2.7 十八维差异矩阵（`62 §3.2`:355-374，全量保留）

| # | 维度 | openJiuwen（Python 三仓合计） | 我方现行 | 方向 | 影响 |
|---|---|---|---|---|---|
| 1 | 信号覆盖 | traces（L-a）+ metrics/logs（L-c） | 三信号全消费 | 对方需人工拼齐 | 中：**接 L-a 必须同时接 L-c**，否则只有 trace |
| 2 | span 生成 | L-a 独占，10 类命名可分层 | 不自造 span | 对方强 | — |
| 3 | 指标数量 | 21 条（11 条我方未映射） | **96 条目录** | 我方多、对方少但都是运行时真值 | **高**：11 条可补我方 `WAITING_SOURCE` |
| 4 | 指标类型 | counter/histogram/**observable_gauge** | COUNTER/TIMER/GAUGE/DERIVED | 对方有**异步 gauge**（我方 RUN-017 是同步 GAUGE） | 中：`session.active` 需走异步口 |
| 5 | **单位** | **秒（`s`）** | **毫秒（ms）**（RUN-005 unit=ms） | ⚠️ **1000× 差** | **高 ⇒ `D-20`** |
| 6 | `gen_ai.token.type` | input/output/cache_read/cache_creation/reasoning | profile 已映射 5 值到 RUN-011/012 | **已对齐** | — |
| 7 | 采样 | `OTEL_SAMPLE_RATE` 默认 1.0 | 24h 周期 + 静态记录 | **无丢数风险** | 利好 |
| 8 | 内容富化 | L-c 四件套（token 分项、skill 识别、决策分类） | 无（直接收正文） | 对方强 | 中：可省我方侧统计 |
| 9 | 上下文/压缩遥测 | **L-a 独有** | **无** | 对方强 | **高**：补 RUN-015/016 `missing_contract` |
| 10 | 会话卡死检测 | L-c `session.stuck` + `stuck_age_ms`（5min/30s 巡检） | 无对应目录项 | 对方强 | **高**：可新登记并直接可用 |
| 11 | 会话状态机 | `session.state` + `.reason`（{transition} 标签） | USG-014 完成率 / USG-015 中断率（分子缺源） | **互补** | **高**：对方 counter 正是我方分子来源 |
| 12 | 审计 | UA/EVT 二分类 + 6 SUBMDL + HTTP 中间件（企业版） | GOV-001~016 16 条治理指标 + 入参出参脱敏 | 互补（对方事件流水 / 我方指标体系） | **高** ⇒ §6.7 P6 |
| 13 | 脱敏 | 默认不脱敏；开则 hash（不可读） | 档④ PII 值级保留正文 | **必须我方兜底** | **高** ⇒ §7.1 |
| 14 | 属性键命名 | 5 命名空间，含 **62 个 `openjiuwen.*`** | 我方删除清单只覆盖 6 个键名 | ⚠️ **覆盖不足** | **P0** ⇒ `D-07` |
| 15 | 时间语义 | span 自带 ns 级时间戳 + 单调序号 + 纪元 | trace 静态记录 + 24h 窗口 | 对方有时间序保证 | 中：可支持严格重放 |
| 16 | 轨迹重放 | 事件即 span + `delta` + `base_window_id` | session replay（按会话） | 对方可精确重建上下文演进 | 中 |
| 17 | 配置方式 | 环境变量 + `config.yaml`（env 优先） | profile YAML + 运行时开关 | 相似 | 低 |
| 18 | 扩展点 | `TelemetryProviderExtension` / RailManager / 回调 | profile + collector 语句 | **对方进程内可注入，我方只能报文侧改** | **高** ⇒ §6.2 P1 |

### 2.8 信号覆盖差异：为何不能只接一层（`62 §3.4`:421-430）

| 场景 | 只接 L-a | 只接 L-c | 两仓一起接 |
|---|---|---|---|
| trace 瀑布 | ✅ 有（10 类 span） | ❌ **无 span**（L-c 不造 span） | ✅ |
| 指标 | ❌ **零** | ✅ 21 条 | ✅ 21 条 |
| 日志 | ❌ 零 | ✅ | ✅ |
| 上下文/压缩诊断 | ✅ 有 | ❌ 无 | ✅ |
| 审计 | ❌ | ✅（企业版；内核在 L-b） | ✅ |
| 富化 | ✅ 结构化消息 | ✅ token/skill 分项 | ✅ |

**⇒ 结论：必须两仓一起接，缺一条就缺一整类信号。** 这是对 `49`/`51`"载体"章节的净增量结论。

### 2.9 两代对比在埋点层的结论（`66` 精华，代次定性见 §5.5）

| 维度 | `dev-stable`（新一代 0.2.3） | `dev/enterprise_kub`（旧一代 0.1.x，包名 `jiuwenclaw`） |
|---|---|---|
| 埋点位置 | 应用内 `jiuwenswarm/telemetry/` | 应用内 `jiuwenclaw/telemetry/` + `jiuwenclaw/infrastructure/log_masking/` |
| **埋点规模** | **19 文件 / 7,008 行**（远端 7,045）：`enrichment/callbacks.py` 2,086、`runtime.py` 742、`gateway.py` 497、`provider.py` 392、`session.py` 387、`enrichment/tokens.py` 376、`request_context.py` 352、`config.py` 325、`metrics.py` 272、`audit.py` **240**、`span_registry.py` 239、`http_audit.py` 160 | **26 文件 / 4,265 行**；可观测族关键字命中 **104 个文件（77 代码）**，含 `audit/detectors/`(9) + `log_masking/`(4) |
| 指标条数 | **21 条 `METRIC_SPECS`** | **同为 21 条**（同名族） |
| 审计 | `telemetry/audit.py`（**接线层**，实现在 L-b `foundation/audit` + `audit_v2`）+ `http_audit.py` | **`audit/detectors/{pii_scanner 66, safety_filter 73, tool_risk 85, base 45}` + `rule_loader 125` + `logger 132` + `models.py`** |
| 脱敏 | **未见独立脱敏引擎**（遥测侧 3 个文件命中脱敏关键词：`config.py`/`enrichment/callbacks.py`/`runtime.py`） | **`infrastructure/log_masking/`（engine/filter/probes）**；telemetry 内脱敏关键词 **0 命中**（PII 走 detector 路径） |
| 内容增强 | **`enrichment/`（messages 312 / tokens 376 / skills 183 / callbacks 2,086）** | 未见对应分层 |
| Rail 埋点 | 未见 `perf_trace_rail` | **`agentserver/extensions/perf_trace_rail.py`** |
| LLM IO 追踪 | 由 `enrichment/callbacks.py` 承担 | **`agentserver/llm_io_trace.py`** |

> ★ **裁定（方向按 `00` R-20）**：**埋点层 `dev-stable` 明显更多（7,008 vs 4,265 行），两边同为 21 条指标** ⇒ "dev-stable 内容更少"**方向反了**；企业线多的是**上层查询台与规则引擎，不是插桩**（`00 §6`:106、`64 §8.2`:233）。两条线在可观测上是**"错位"而非"多少"**：`dev-stable` 强在应用侧内容增强，`enterprise_kub` 强在治理侧（detector 规则引擎 + 脱敏 + 平台 UI）——**但那套治理栈只活在这一条分支上，不能当对方产品未来能力对标（§5.5）**。

### 2.10 L-b 的另一块：`agent-runtime/evaluation` —— `62`/`63` 都漏了、`64` 唯一出处

`applications/agent_runtime/src/agent_runtime/evaluation/` 共 **1,416 行**（`collector` 253 + `evaluator` 255 + `llm` 319 + `rules` 422 + `state` 162 + `__init__` 5）。

**它评的是容量与配置，不是回答质量**（`collector.py:1-16`：热路径内存缓冲 → 每副本 5s 批量 `HINCRBY` 到 `{agent_runtime:eval}:ct:scope:{sid}` → 选主单副本 30s 采样）。计数键含 `route_err_scope_full`、`acq_need_acquire`/`reuse`/`deployed`/`max_reached`/`error`、`ev_autoscale_deployed` 等。

**对我方唯一可直接照抄的是它的分层纪律**（`evaluator.py:1-9`、`rules.py:1-12`、`llm.py:1-12`）：
1. **确定性规则先出结构化 findings**（静态规则查配置自相矛盾，如 `min_idle_pods > max_pods`；动态规则从运行行为反推，如"并发长期顶格 → `scope_concurrency` 偏小"）；
2. **LLM 不做原始数据分析**，只吃"规则产物 + 趋势聚合 + 配置快照"的**白名单 JSON**，做汇总叙述与置信度标注；
3. 输出严格 JSON、防御式解析、**失败降级为纯规则报告**；
4. **prompt payload 白名单**，明列绝不含 `agent_env` / `kubeconfig` / `pod_spec` / `api_key` / `base_url`；
5. **红线：报告只读产出，不动写通道** —— 建议只落 B 类策略字段，A 类（会触发 Pod 重建）在 caveat 里明示不建议。

> 这五条正好是我方"**AI 洞察**"最容易被评审质疑的地方（会不会瞎猜、会不会把建议变操作、会不会把密钥塞进 prompt）⇒ **建议 `53` 的 AI 洞察增强点直接引用它作为同域先例**。`62`/`63` 全仓零命中 AI 洞察，故 `64 §4` 是唯一出处；已并入 `00 §4` openJiuwen 行第 ⑥ 条。

---

## 3. Java 三仓：L-d `agent-core-java` · L-f `agent-solution` · L-e `agent-runtime-java`

> 吸收 `63`（L-d/L-f 主体 + 可集成性四层 + 七族供给）、`64 §2`（L-e 定位与入站/出站面）、`65 §2`（L-e 零遥测的代码级证明与安全面）。**分支维度（`finance` / `icbc_shanghai`）在 §5，不在此章。**

### 3.1 L-d `agent-core-java`（`develop`/`2347d386`）：Java 执行内核 + 全套 OTel

**仓结构**：`core/` `memory/` `retrieval/` `documents/` `examples/` + 聚合 `pom.xml`。**依赖**：`core/pom.xml` 含 `opentelemetry-bom`/`-api`/`-sdk`/`-exporter-otlp`/`-exporter-logging`/`-sdk-testing`；**零 micrometer** ⇒ 纯 OTel Java SDK，**不引入 Spring 与私有遥测栈**。

**可观测三组目录共 10,645 行**（`63 §2.1`:109-113）：

| 包 | 关键类（行数） |
|---|---|
| `agentteams/observability/` | `ObservabilityRail` **1,262**、`OtelTeamMonitorHandler` 662、`OtelSpanContext` 445、`ObservabilitySetup` 399、`TraceFileExporter` 277、`ObservabilitySemConv` 241、`LlmSpanState` 162 |
| `extensions/tracerotel/` | `OtelAgentHandler` **1,215**、`OtelWorkflowHandler` 584、`OtelRail` 463、`OtelTracerConfig` 391、`SemConv` 215、`OtelTracerSetup` 146、`OtelWorkflowSpanManager` 151 |
| `core/session/tracer/` | `Tracer` 689、`TracerDecorator` 425、`TraceWorkflowSpan` 351、`Span` 339、`TracerWorkflowUtils` 317、`TraceExtAgentHandler` 279、`TraceAgentHandler` 270、`SpanManager` 133 |

**与 Python 侧（L-a）的语义键差异（`SemConv.java`）**：

| 维度 | Python（L-a） | Java（L-d） |
|---|---|---|
| 输入/输出正文 | `gen_ai.input.messages` / `gen_ai.output.messages` | **`gen_ai.prompt` / `gen_ai.completion`**（同 LangChain 旧命名） |
| token | `gen_ai.usage.*` | `gen_ai.usage.prompt_tokens` / `completion_tokens` |
| 会话 | `openjiuwen.session.id` | **`openjiuwen.session_id`**（下划线） |
| trace | — | `openjiuwen.trace.id` |
| system 值 | — | `GEN_AI_SYSTEM_VALUE = "openjiuwen"`（可作 `system_key` 辅证） |

**Java 独有的工作流族 `openjiuwen.workflow.*`（12 键）**：`workflow.id`/`.name`/`.version`/`.component.id`/`.component.type`/`.component.name`/`.execution_id`/`.loop.node_id`/`.loop.index`/`.inputs`/`.outputs`/`.error_message`/`.invoke_data`。另有一组通用 invoke 族：`openjiuwen.invoke_id`/`.parent_invoke_id`/`.child_invoke_ids`/`.source_ids`/`.stream_inputs`/`.stream_outputs`/`.interactive_inputs`/`.elapsed_time`/`.status`/`.meta_data`。
**`agentteams` 侧族（`ObservabilitySemConv.java`）**：`agentteam.team.id/name/display_name/leader`、`agentteam.event_type`、`agentteam.agent.id/name/role/input/output`、`agentteam.session.id`/`conversation.id`/`turn.id`/`member.id`。

> **战略含义**：`agentteam.*` + `openjiuwen.workflow.*` 说明 **openJiuwen Java 侧已把"多智能体协作 + 工作流节点"当作一等遥测对象**，粒度比 Python 侧更细 ⇒ 是我方"Agent 拓扑/编排可视化"的现成燃料。
> ⚠️ **但两处限定必须同时写**：① 该结论**只对 `develop` 成立**，工行交付基线 `finance` **拿不到这两层**（`D-52`，§5.2）；② "只有 Java 工作流有节点级遥测"（`63` E-6）**已被 `64 §3` 上修** —— Python 低码 `agent-studio` 也有，只是不走 OTel（`D-46`）。

**脱敏能力的真相（`D-25`，`63 §2.1`:136-166）**：
```java
/** Master redaction switch. When {@code true}, prompts/completions are SHA-256 hashed. */
private final boolean isRedactionEnabled;      // Builder 默认 = true
private final int maxAttrLength;               // Builder 默认 = 4096
// 细粒度：shouldRedactPrompts / shouldRedactCompletions（Boolean，null 回退主开关）
```
而 `agent-solution/OtelEnvProperties.toTracerConfig()`（`:224-240`）**显式覆盖**：
```java
/** Builds the tracer config; redaction is off and truncation disabled per product decision. */
return OtelTracerConfig.builder() … .isRedactionEnabled(false).maxAttrLength(-1).build();
```
**三条结论**：① 上游框架**默认是安全的**，是**装配层主动关掉**的，且注释自陈 "per product decision"；② 其脱敏语义是**全哈希** ⇒ 一旦开启，正文变 SHA-256 摘要，**人工审阅与问题定位同时失效** —— 这从工程上解释了为什么真实产品要关它，**与我方 `00` R-2「`OTEL_REDACT_*` 必须保持 `False`」互为印证（第二条独立证据）**；③ 粒度只有 "prompt"/"completion" 两档，**没有"PII 值级"这一档** ⇒ **档④（仅身份证/手机号/银行卡/密钥值级脱敏、其余正文保留）在框架层面无对应实现，必须留在消费侧**。

### 3.2 L-f `agent-solution`（`main`/`940ed7f`）：OTel 中间件 = 最高价值资产

**仓形态**：顶层只有一个 `common/`（外加 `.touchstone`/`.workflow`/`ReleaseNote`）。README 明示"common 下各工程相互平行、分别构建、**不存在 Maven parent 或 reactor 聚合关系**"，根 `pom.xml` 只是构建包装，聚合 **11 个受管 jar**：**机制 9 个**（`-Pmechanism`）`agent-service-adapters-agentcore-ext`/`-agentscope`/`-versatile`/`-versatile-controller-handoff`/`agent-service-app-custom-rest`/`agent-service-spec-ext`/`agent-core-ext-react-rails`/`agent-core-ext-intent-suite`/`agent-core-ext-studio-dsl`；**业务 2 个**（`-Pbusiness`）`edp-agent-engine`/`adapter-versatile-agent-java`。

**可观测/治理代码规模（含测试，口径限定见 BQ-08）**（`63 §2.2`:177-191）

| 主题 | 文件 / 行数 | | 主题 | 文件 / 行数 |
|---|---|---|---|---|
| OTel 中间件（Java） | 40 / **5,050** | | LogRail / 关联（Python） | 6 / 1,291 |
| 轨迹审计（Java） | 28 / 4,794 | | 轨迹处理（Python `evoagent-adapter`） | 9 / 3,049 |
| 网关治理与审计（Java） | 28 / 2,631 | | ReactRails 可观测（Java） | 14 / 1,786 |
| 注册中心可观测（Java） | 10 / 836 | | loop-forest / pev 可观测（Java） | 11 / 1,672 |
| 治理配置（Java） | 28 / 9,133 | | 客户端 SDK 治理 | 1 / 124 |
| LogRail（Java `edp/rail`） | 16 / 9,460 | | **银行演示** `bank-intent-routing-a2a-demo` | 27 / **2,174** |
| **合计** | **218 / ≈42,000** | | | |

**属性键命名空间分布**（全仓字面量抽取，`63:193`）：`openjiuwen.*` **68**、`tool*` 15、`gen_ai.*` 13、`ai.*` 10（OpenCode/TS profile）、`http.*` 8、`llm.*` 6、`service.*` 5、`session.*` 2、`cascade.*` 2 ⇒ 全清单见 **附录 C**。

#### 3.2.1 装配入口与开关（★"Spring AI 生态零摩擦接入"的证据）

```java
@AutoConfiguration
@ConditionalOnProperty(prefix = "openjiuwen.service.otel", name = "enabled", havingValue = "true")
@ConditionalOnClass(name = "com.openjiuwen.extensions.tracerotel.OtelTracerSetup")
@AutoConfigureBefore(AgentCoreAdaptersAutoConfiguration.class)
@EnableConfigurationProperties(OtelTrajectoryProperties.class)
public class OtelAutoConfiguration { … }        // 196 行
```
**加依赖 + 一行 `enabled=true` 即生效**；类路径上无 `OtelTracerSetup` 时自动降级（宿主行为完全不变）。对银行"大多是 Spring AI / Spring AI Alibaba 的高码 Agent 系统"这一现实，**这是最短路径**。

**SpanProcessor 链（我方注入治理的第一落点）—— `OtelSdkFactory.createProvider()`（83 行）**：
```
SdkTracerProvider
  ├── Resource: service.name / service.version / service.instance.id（instanceId 缺省补随机 UUID）
  ├── Sampler: parentBased(traceIdRatioBased(sampleRate))      ← sampleRate 默认 1.0
  ├── SpanProcessor #1  SessionIdSpanProcessor    → 写 `session.id`（裸名）
  ├── SpanProcessor #2  TurnIndexSpanProcessor    → 写 `cascade.turn_index`（仅 `chain.*` span）
  ├── SpanProcessor #3  BatchSpanProcessor        → OtelCompatSpanExporter → OTLP exporter
  └── close(): forceFlush().join(10s) 后 close()  ← 关停排水，不丢尾批
```
自建 provider 的原因（类注释逐字）：*"The provider is self-built (instead of reusing `OtelTracerSetup`) so the Resource can carry `service.instance.id`, which the extension's setup does not support."*

**⚠️ 可集成性障碍**：`OtelSdkFactory` 是 `public final class` + **private 构造** + **静态方法**，由 `OtelAutoConfiguration.otelProviderHolder()` 直接调用，**没有 `@ConditionalOnMissingBean` 保护** ⇒ 我方**无法**用"注册一个 `SpanProcessor` bean"的方式注入本地处理器。三条改法（`63 §3.2`:537-545）：

| 方案 | 做法 | 侵入度 |
|---|---|---|
| **M-1** | `createProvider` 增参 `ObjectProvider<SpanProcessor>`（或 `List<SpanProcessor>`）按序 add | **最小**（1 文件 ~5 行 + 1 处调用点） |
| **M-2** | 处理器列表抽成 `@Bean List<SpanProcessor>`，工厂只消费 | 中（改 2 文件，动装配结构） |
| **M-3** | **不改对方代码**，改用自定义 exporter 前置或在 collector 侧治理 | **零**，但放弃上报端治理 |

> ★ **`63` 的建议（本文沿用）**：**先走 M-3（零侵入，治理全在 collector）**，M-1 作为可选增强（当出现"正文不得离开进程"类硬合规要求时再落）。理由：`56` 已把治理放消费侧，**上报端再插一层会产生两处治理、口径分裂**（撞 I-5 双向测试）；且信创有 **200MB Jar 限额**（§3.5）。
> **`00 §6` 已裁定 M-1~M-3 与 X-1~X-7 属"只留指针不搬"**（防造第二份真值）⇒ 本文只保留本节指针，施工时读 `63 §3.2`。

**`SessionIdSpanProcessor`（49 行，全文已读）**：`AttributeKey.stringKey("session.id")`；`onStart` 从 `SessionContextHolder.getCurrentSession()` 取 sessionId 写入；类注释"session 由 SessionContextHolder 在同一线程绑定，早于 agent 回调触发（ReAct/DeepAgent 路径）"⇒ **机制可信（start 时写、一次写全、end 不做），但键名与另两套皆不同（`D-01`）**。
**`TurnIndexSpanProcessor`（88 行）**：只对 `chain.` 前缀 span 生效，序号取自 `TraceContextCarrier` 的 `currentRunId`（形如 `{taskId}#roundSeq`，取 `#` 后段解析为 long）；**carrier 用 Supplier 惰性解析 ⇒ trajectory 未启用时退化 no-op，两批可独立启停**。
**`OtelCompatSpanExporter`（124 行，`final`，继承 `DelegatingSpanData` 做零拷贝改写）**：

| 旧键（保留） | 新键（同时写） | 后果 |
|---|---|---|
| `gen_ai.usage.prompt_tokens` | `gen_ai.usage.input_tokens` | **双写 ⇒ `D-05` 重复计数** |
| `gen_ai.usage.completion_tokens` | `gen_ai.usage.output_tokens` | 同上 |
| `gen_ai.response.finish_reason` | `openjiuwen.llm.finish_reason` | 业务侧再存一份 |
| — | `openjiuwen.start_time` / `openjiuwen.end_time` | 补时间字段（**字符串** ⇒ 时钟可信问题，`D-35`） |

**配置面（完整清单，`63 §2.2.1`:252-258）**

| 来源 | 项 |
|---|---|
| Spring `openjiuwen.service.otel.*`（9 项，**优先级最高**） | `enabled`/`endpoint`/`protocol`/`headers`/`timeout`/`service-name`/`service-version`/`service-instance-id`/`sample-rate` |
| 标准环境变量（7 项） | `OTEL_EXPORTER_OTLP_ENDPOINT`/`_PROTOCOL`/`_HEADERS`/`_TIMEOUT`/`OTEL_SERVICE_NAME`/`OTEL_SERVICE_VERSION`/`OTEL_TRACES_SAMPLER_ARG` |
| **★ 声明不支持（6 项，启动时 WARN）** | `OTEL_TRACES_SAMPLER`/`OTEL_SDK_DISABLED`/**`OTEL_EXPORTER_OTLP_TRACES_{ENDPOINT,HEADERS,PROTOCOL,TIMEOUT}`** ⇒ **三信号必须同端点**（`D-34`） |
| 缺省 | `protocol=grpc`；endpoint 按协议 `http://localhost:4317`(grpc) / `:4318`(http)；timeout=10s；**`service.name=edp-agent`**；sampleRate=1.0 |
| 优先级 | **Spring 配置 > `OTEL_*` 环境变量 > 缺省**；`headers` 值经 `URLDecoder.decode` ⇒ 中文/特殊字符安全 |

**其它装配点**：`HttpRequestSpanFilter`（147 行，注册 `/a2a`、`/a2a/*`、`/v1/*`，`order=0`，产 `http.route`/`http.request.method`/`http.response.status_code` —— **URL 模式需按我方入口调整**）· `A2APropagationHeaderRegistry.registerProvider(TraceparentResolver::provideHeaders)` · `OtelRemoteClientDecoratorFactory`/`OtelRemoteAgentCallerPostProcessor`（`@ConditionalOnMissingBean(AgentCoreRemoteClientDecoratorFactory.class)`，出站子 Agent 调用装饰 → `openjiuwen.subagent.*`）· `@ConditionalOnMissingBean(AgentHandler.class)` + `@ConditionalOnExpression("…handler=='agentcore'")`（**我方接管的现成口子**）· `otelUnsupportedVariableWarning`（`InitializingBean`，启动期告警"设了但不支持的 OTEL_*" —— **运维友好，值得我方抄**）。

#### 3.2.2 轨迹审计 `middleware/trajectory/audit`（4,794 行）

`AuditEventCollector`（346 行）公开方法即事件模型：`openRound(RoundOpen) → long seq` / `recordToolCall(conversationId, toolName, status, elapsedMs)` / `recordToolDecision(…)` / **`recordExchange(conversationId, userQuery, agentAnswer)`（一问一答，含正文）** / `recordDelegation(Delegation)` / `recordDecision(tenantId, conversationId, type, …)`（轮外决策独立计数）/ `closeRound(conversationId, taskId, finalState)`。
关键常量：`BUFFER_TIMEOUT_MS = 600_000L`（轮缓冲 10 分钟）、**`SUMMARY_LIMIT = 200`**；`recordExchange` 内部对 `userQuery`/`agentAnswer` 均调 `truncate(...)`（`:134,135`）⇒ **保留正文但截断到 200 字符**。落库：`RedisTrajectoryStore` + `AuditSnapshotStore` + `AsyncTrajectoryWriter`；**`tenantId` 贯穿（缺省 `"unknown"`）**，轮外决策按 `tenant|conv|seq` 独立计数防共享槽位互相覆盖；开关 `openjiuwen.service.trajectory.link`。

**`identity/` 子包（`TraceContextCarrier` 325 + `TraceIdentityFilter` 198 + `W3cTraceIdGenerator` 35）**：**主索引 = `conversationId`（非 traceId）**；`Entry{traceId, degraded, ingressChannel, tenantId, receivedAt}`；**生命周期不同于请求级 `HttpContextBridge`：条目按会话保留、不随请求结束销毁**（支持服务多轮续接复用 `trace_id`），仅惰性 TTL 清理（默认 **24h**，`…carrier-ttl-seconds`）+ 会话重置显式清除；**`contextId` 反解三级策略**：⓪ 完整 key 直查 → ① **从右锚定**第一个 36 位 UUID 形态段为 `batchId`，其前缀即 `conversationId` → ② 按已注册 `conversationId` 集合做最长前缀匹配（注释理由很实用：**`conversationId` 常也是 UUID，从左锚会错锚；`toolCallId` 是 `call_xxx` 形态非 UUID**）。
> **对我方启示（可吸收）**：「**会话存活 > 请求存活，用惰性 TTL 而非请求作用域**」直接对应我方 Session Replay 与多轮会话聚合的粘性需求；「从右锚定 + 最长前缀双向兜底」是多成员批复合键反解的现成算法（`63` B-5）。

#### 3.2.3 网关治理审计 `agent-bus/agent-gateway`（2,631 行）

**四道闸门 + 阶段码推定**（`GovernanceAuditor` 76 行注释逐字：*"PASSED after G1–G4 all pass, REJECTED at the failure point. The reject stage is inferred from the stable error-code prefix (**AUTH_***→G1, TENANT_***→G2, VALIDATION_***→G3, IDEMPOTENCY_***→G4) so existing G throws need not carry a stage field."*）：**G1 鉴权 / G2 租户 / G3 校验 / G4 幂等**。
**`AuditEvent`（record，44 行）的脱敏承诺逐字**：*"By construction this carries **NO credential (no Bearer token) and NO prompt or body text (T-G5-3)**. Fields that are unknown at the failure point (e.g. an early G1 reject has no tenant/method yet) are `null`."*
**`AuditSink`（接口，21 行）**：*"730 default impl is structured logging; tests capture events with a fake"* + *"**Must not throw on the main path** (L2 §3.7 P4 — audit failure does not block an already-passed request)"*；默认实现 `LoggingAuditSink`（SLF4J 单行结构化，只记 6 字段，**再次强调 never the Bearer token or the prompt/body text**）。
> **三条对我方直接有价值的判据**：① "审计失败不阻塞已通过请求" ⇒ 与我方**不变式 I-3**（不因单点毁整批）同源，可直接引用为设计依据；② "无正文、无凭证"是硬约束（T-G5-3）⇒ 可作为**网关层审计**样例，**但它不是会话级审计**（缺 `sessionId`、缺用途/意图，覆盖面是服务间调用面）；③ `AuditSink` 是接口但实现类是 `@Component` 且**无 `@ConditionalOnMissingBean`** ⇒ 覆盖需排除自动装配或用 `@Primary`。
**`registry-discovery-center`**：`RegistryObservabilityConfig`（250）+ `RegistryOpAudit` + 治理 SQL 迁移（`V7__feat015_registry_entry_governance.sql` 等）⇒ 注册中心自带可观测与治理台账，但面向实例/卡片注册，与我方会话/指标模型不同构（**B 档需改造**）。

#### 3.2.4 治理配置与双语言 Rail

**`GovernanceConfig`（572 行）类注释逐字**："Governance 配置聚合模型。**定位**：聚合三个治理域配置（**planrule、actrule、scriptconfig**）。**作用**：统一管理三个治理域配置；提供**配置继承覆盖机制**"；关键方法 `mergeScenarioConfig(GovernanceConfig scenarioConfig)`（`:122`）⇒ **场景级配置继承覆盖**。配合 Release Note 自述的"规则业务管控：通过框架默认配置和场景配置两种模式，分层分级管控**业务范围、工具白名单、调用次数、子任务数量、执行步数和合规**" ⇒ 银行最关心的"Agent 行为边界"有现成配置模型。
> ⚠️ **但它管的是 Agent 自身的执行边界（拦不拦、放不放行），不是我方的"遥测准入"。两者同名不同物，不可混用**（呼应 skill 铁律"双方都说治理/审计时先问管的是谁"）。
**`edp/rail/LogRail.java`（Java 349）+ `edp-agent-python/rail/log_rail.py`（Python 407）**：Java/Python 各一份**行为对齐**的日志 Rail（`PRECISION` 同源），含 `logback-edp.xml`。

#### 3.2.5 ★ 多 Agent 轨迹语义配置化 `trace_profiles.yaml`（185 行；与 `55`/`56` 最直接的对照物）

三份 profile：

| profile | 目标系统 | 关键差异 |
|---|---|---|
| `edp_agent` | EDPAgent Python | `prompt/completion` 值为 **Python repr**；`completion` 取 `outputs` 键 |
| `opencode` | OpenCode（TS） | 属性族为 `ai.*`（`ai.streamText`/`ai.toolCall`/`ai.prompt`/`ai.response.*`）；**排除前缀多达 60+ 条**（`sql.`/`Session`/`http.server`/`Plugin.*`/`LSP.` 等） |
| `edp_agent_java` | EDPAgent Java | `prompt/completion` 值为 **JSON**；`completion` **无 `outputs` 键**（结构 `{role,content,tool_calls,usage_metadata,finish_reason}`，文本在 `content`）；工具参数/结果在 **`gen_ai.tool.input`/`gen_ai.tool.output`**；`http.request` body 是 **A2A/jsonrpc**（`params.message.parts[].text`）而非 V3 `input.query` |

**15 项配置维度（每 profile）**：`service_name`、`service_language`（用 `telemetry.sdk.language` **消歧同名服务**）、`ingest_filter{include_prefixes, exclude_prefixes, exclude_names}`、`query_filter`、`llm_span_prefix`、`tool_span_prefix`、`root_span_name`、`prompt_extraction{attr,sub_key,format}`、`response_extraction{fields[{attr,sub_key,format}], combine_as}`、`tool_args_extraction`、`tool_result_extraction`、`request_summary_attr`、`response_summary_span_prefix`、`response_summary_attr`（`:144-154` 的 Java 差异注释是**跨栈双格式的第一手证据**，并自陈"Java per-span 导出格式（int kind / start_time_unix_nano / 嵌套 resource）须经转换器先扁平化为 adapter 统一 span 形状"）。

**与我方维度对照 ⇒ 三点可直接吸收**（`63 §3.4.1`:592-596）：

| 吸收项 | 落到我方哪里 |
|---|---|
| **`service_language` 消歧副键** | `55`/`56` 的 `system_key` 判定规则：`service.name` 命中 **+** `telemetry.sdk.language` 一致 ⇒ 才算该系统。**直接解决"同名服务 Python/Java 两版并存"（`D-01` 的根因之一）** |
| **`format: python_repr \| json` 值格式声明** | 我方 profile 新增字段。**当前 `openjiuwen-v1.yaml` 第 53 行 `value_formats: {}` 是空的 ⇒ 遇 Java 侧 JSON 的 `gen_ai.prompt` 会解析失败（`D-13`）** |
| **`exclude_names`（按 span 名精确排除）** | 我方 `ingest_filter` 增第三维；比前缀更省（OpenCode 用 60+ 条前缀堆出的效果，精确名一两条即可）。**但必须带台账**（I-2，对方是静默排除）⇒ `Q-16` |

#### 3.2.6 扩展点 AgentRail 与自建 span 范式

**`BankToolAuditRail`（55 行）—— 实测存在的银行场景 Rail**：`public final class BankToolAuditRail extends AgentRail`，`/** Runs before the intent routing Rail rewrites the model-selected ToolCall. */ public static final int PRIORITY = 120;`，`beforeToolCall`/`afterToolCall` 正文（`:45,53`）：
```java
log.info("BANK_DEMO_TOOL_CALL tool={} arguments={}", toolName, arguments);
log.info("BANK_DEMO_TOOL_RESULT tool={} result={}", inputs.getToolName(), inputs.getToolResult());
```
> **一正一反**：**正** —— `AgentRail` 是插件式埋点的标准口子，`PRIORITY` 可编排（注释明说 120 是为了**在意图路由改写 tool 调用之前**拿到模型原始决策）⇒ 我方写一个 `ObsAuditRail` 即可在不侵入业务代码的前提下采集"**模型原始意图 vs 改写后实际调用**"的差异，这正是银行最需要的"意图/执行一致性"证据。**反** —— 这个官方示例**直接把工具参数与结果全文打进日志，未脱敏、未截断** ⇒ 又一次印证 §7.1 的 P0 属性逃逸不是偶发，而是**该生态的默认习惯**（⇒ `D-24`：`GOV-016` 要算"违规率"，同一能力在示例里却是"正文全打"，方向相反）。

**`otel_span_helper.py`（143 行，Python）**：`_tracer = None`（由 `_register_otel_tracer()` 经 `_set_tracer()` 注入），`_OTEL_AVAILABLE = False`；类注释逐字："tracer 来源由 `_register_otel_tracer()` 调用 `_set_tracer()` 注入 SDK 创建的 tracer 引用，**保证与 SDK 的 OtelRail 创建的 span 在【同一个 TracerProvider】下，parent-child 关系自动建立**"。写入的键：`session.id`、`openjiuwen.trace.id`、`openjiuwen.agent.name` + 两组业务族 `openjiuwen.va.*`（`dispatch_mode`/`query_intent`/`query_description`/`workflow_id`/`target_agent`/`sub_task_path`）与 `openjiuwen.subagent.*`（`entity_id`/`entity_name`/`query`/`sub_agent_url`/`sub_task_path`/`context_id`）。
> **这是我方"银行交易 / 风控决策 / 人工转接"业务 span 的现成范式**：`contextmanager` 保证 start/end 配对，靠"注入 SDK 的 tracer"自动继承父子关系，**避免自己造 trace 上下文传播**。

#### 3.2.7 质量门禁 `touchstone`（方法层可用性）

`.touchstone/standards.yaml`（**337 行，15 条规则**）+ `.workflow/touchstone-gate.yml` = 一份文件喂两端的单一事实源规范：
- **三类判定**：`correctness`（有客观真值 ⇒ **只怀疑 + 路由，不下结论**）/ `boundary`（有红线 ⇒ 尽量进确定性门禁）/ `quality`（无客观真值 ⇒ 评审委员会建议，非准入）。
- **15 条规则**：`DUP-001`（重复造轮子，AI 头号高发）、`CONV-001/002`、`OE-001`（过度工程 YAGNI）、`ERR-001`、`TEST-001/002`（恒真测试 / mock 被测对象）、`COR-001/002`（幻觉 API / 共享状态并发）、`SEC-001/002`、`DANGER-001`（`eval`/`exec`/`pickle.load` 正则兜底）、`CTR-001`（破坏性契约变更）、`SCOPE-001`（越界）+ **6 条 Java/Spring 专项**：`SPR-DI-001`（字段注入）、`SPR-TX-001`（`@Transactional` 标在非 public / `this.` 自调用 ⇒ **事务静默失效**）、`SPR-VAL-001`、`JAVA-EQ-001`（`==` 比 String）、`JAVA-EXC-001`（吞异常）、`JAVA-LOG-001`（`printStackTrace`/`System.out`）。
- **「建议→拦截桥」**：`machine_checkable == true AND recurring AND confirmed_harmful` ⇒ 固化进确定性门禁，从"建议"升级为可拦截。生命周期四操作 `add`/`modify`/`delete`/`keep`（自陈对齐 TF-GRPO 经验库）。
> **与我方"工作簿链/闸门"同构**：他们做"AI 代码质量规则 → 确定性门禁"，我方做"指标定义 → 确定性门禁"，**同一套治理哲学、两个不同对象**。可直接拿的：① 6 条 Java/Spring 专项（银行今天就适用，`Q-15`）；② "promote_to_gate" 的三条件门限（可勾选/可归因/可复发）比我方"什么该固化成闸"更可操作；③ "正确性类只怀疑+路由到验证、绝不自行判过"的分工原则。

### 3.3 可集成性四层结论（`63 §1.3/§3`）

**总述：协议层零成本、扩展点层一处小改、部署层一个硬约束、治理层全部自建。**

| 层 | 结论 | 关键判据 |
|---|---|---|
| **协议** | ✅ **完全对齐** | 产出标准 OTLP（grpc `:4317` / http `:4318`），支持 `headers`；我方三入口 `POST /v1/{traces,metrics,logs}` 可直接承接，**无需协议适配代码**；`protocol=http` 默认 4318 ⇒ 默认端点即含 `/v1/traces` 路径语义。**但 L-f 中间件不产 metrics/logs（仅 traces）** ⇒ 指标与日志仍由 L-c/L-b 供应（Java 侧无 metrics）。采样默认 **1.0**（与 Dify 的 0.1 隐患不同）；`timeout` 兼容毫秒整数与 ISO-8601（`5S`/`PT30S`）；**per-signal 端点声明不支持 ⇒ `D-34`** |
| **扩展点** | ⚠️ 对齐但需小改 | 5 个可用扩展点（`SpanProcessor`/`AgentRail`/`AuditSink`/`OtelCompatSpanExporter`/`AgentHandler`）+ X-6 `A2APropagationHeaderRegistry` + X-7 `@ConfigurationProperties`；但 `OtelSdkFactory` 是 `final` + 私有构造 + 静态方法、无 `@ConditionalOnMissingBean` ⇒ **注入本地处理器需改它一处（M-1）** |
| **部署** | ⚠️ 需验证 | 纯 OTel Java SDK（`core/pom.xml` **零 micrometer**）、无 gRPC 之外的私有依赖 ⇒ **无"必须换成他们整套栈"的绑架**，可只要 `agent-core-java` 的 OTel 部分；但 Release Note 实证「**Jar 包体积须优化至企业流水线 200MB 限额以内**」⇒ **信创交付有体积硬约束（`D-38`）**，与 `54` 的 S1~S8 环境约束互为印证。**上报端能加的依赖必须极轻 ⇒ 从工程上再次支持"治理放消费侧"（collector 不受 200MB 约束）** |
| **治理** | ❌ **必须我方补** | ① 框架默认脱敏被装配层显式关掉；② 其脱敏语义 = SHA-256 全哈希，**不是**档④；③ 无"准入台账/系统身份识别"概念 ⇒ **`56` 的 `semantic-mapping` + 台账 + `IngestMaskingPolicy` 仍是我方独有且必需** |

**SDK 形态与关停纪律（`D-39`，`63 §3.3`:559-575）**：`lifespan.py` 类注释逐字 —— *"「agent-runtime」是**嵌入宿主进程的 SDK**，不得擅自起后台线程或事件循环任务——那会绕过宿主的生命周期治理（关停顺序、排水、信号处理都在宿主手里）。所以本钩子是 **opt-in**：宿主不挂载，runtime 一个任务都不起。"* 与 `OtelAutoConfiguration` 的 `enabled=false` 默认、`OtelProviderHolder.close()` 的 `provider.forceFlush().join(10, TimeUnit.SECONDS)` → `provider.close()` → `OtelRuntimeSupport.deactivate()`（**flush 失败只 WARN 不阻断 close**）一致。**我方若做 SDK 化接入，必须提供对应的 opt-in 钩子 + 关停排水。**

**治理层 8 项缺口（原 `63 §3.4` G-1~G-8 → 本文 `D-25`~`D-31` 与 §7 各条）**：无 `system_key`（I-1）· `exclude_prefixes` 是**无台账的静默丢弃**（I-2）· 只有全哈希没有值级档④（I-5）· `maxAttrLength(-1)` 是"关掉安全阀"不是"有策略"（我方仍须做分级截断防超长撞 400）· 无 `ai.metric.id`· 无指标目录概念（L-c 的 21 条是**框架自定义指标清单**，非目录）· 无准入台账 · **`sub_agent_url` 直记内网 URL ⇒ 丢弃（`D-08`）**。

### 3.4 L-e `agent-runtime-java`（`develop`/`41e8543b`）：不产遥测，但为遥测锁版本

**定位（官方 README 逐字，`63 §1.1`:44）**："本仓不重复实现 HTTP 接入、A2A 协议、远端 card 发现与通信、会话编排等运行时能力；这些能力由 `agent-runtime-java` 提供，Agent 执行内核由 `agent-core-java` 提供。" ⇒ 承载 Agent Server（`service/*`），Runtime Manager 规划于本仓，平台 A2A 网关未定。
**一面之词已被代码证否的两条**：① **它不产任何遥测** —— `64 §2.1`：主源里 **零** `io.opentelemetry` import、`pom.xml` 与全部 yaml **零** micrometer/actuator/prometheus；`65 §2.2` 用 **19 个关键字 × 全部 499 个 `.java`** 逐个取证（命中文件数：`opentelemetry`=1、`OpenTelemetry`=1、`SpanExporter`/`TracerProvider`/`SdkTracerProvider`/`MeterProvider`/`getMeter`/`OtelSpan`/`MeterRegistry`/`micrometer`/`gen_ai`/`spanId`/`trace_id`/`traceId`(主源) **全 0**、`traceparent`=3〔1 主+2 测〕、`otel -F`=6 全假阳性、**`\botel\b`=0**）⇒ **L-e = 遥测的把关口，不是生产者（`D-49`）**。② **它"有依赖声明但零使用"** —— `pom.xml:65-67` 把 `opentelemetry.version` 钉在 **1.64.0**，注释原话："core 声明 1.64.0，而 **Spring Boot 4.0.7 的 BOM 管理的是 1.55.0，会把 core 传递进来的 OTel 压降**"；`:205-206` 导 `opentelemetry-bom`。
> **对我方的直接含义（`D-37`）**：① 我方后端是 Boot **3.5.5**，若 T0 之后真引入 OTel/gRPC 依赖会撞上同类 BOM 压降 ⇒ `56` 的依赖清单**要先验证版本仲裁**；② 对方 Java 栈已到 Boot **4.0.x** ⇒ 任何"直接引对方 jar"的路线都要先解决大版本差（**本期不引 jar**）。
> ⚠️ **两处口径互不覆盖（保留双方）**：`64 §2.1` 独占 `pom.xml` 版本声明这一维（`65` 未覆盖）；`65 §2.2` 的 19 关键字广度更强，但其命中数**把 215 个测试文件计入**、`64` 排除 ⇒ 两者口径不同但结论同为"不产遥测"（`64 §9` M-5:256）。**主源文件数 `64` 记 284、`66 附录 B` 记 285 ⇒ 见 §7.6。**

**入站面：会话键与正文收集（`64 §2.2`:48-57）**

| 事实 | 出处 |
|---|---|
| 会话标识叫 **`conversation_id`**（HTTP/A2A 入站与失败回执都用它） | `QueryIngressSupport.java:35,52,159-167` |
| 缺省会话兜底 `"default_session"` | `JiuwenCoreAgentHandler.java:90` |
| **入站"为 telemetry/audit 构造请求元数据"，收集面是 headers + query + path + body** | `QueryIngressSupport.java:92` |
| 会话释放按 conversation 维度：`clearSession(conversationId)` → `clearContextBySession` | `JiuwenCoreAgentHandler.java:295-301` |
| 流式出口消费内核的 `TraceSchema`（**即 §4.2 那套原生 span，不是 OTel**） | `JiuwenCoreAgentHandler.java:18,325-353` |

⇒ **会话键从三套变四套（`D-01`）**，且第 4 套来自**请求侧不是 span 侧** ⇒ **归一时点必须在 ingest 入口，只在属性映射里做键归一漏这一条**。
⇒ **正文逃逸清单要加一条（`D-12`）**：入站 metadata（含 body）是"未进 OTel 属性命名空间"的正文 ⇒ **按属性名 grep 抓不到它**。

**跨 Agent 传播：唯一 provider 是硬约束（`D-32`，`64 §2.3`:59-63 + `65 §2.3`:143-165）**
`A2APropagationHeaderRegistry`（`service/agent-service-app/…/controller/a2a/client/`，`@since 0.1.2`）的 javadoc 是本轮信息密度最高的一段原文，逐字要点：
> *"Consumers (for example an observability feature) register a provider that computes propagation headers per request"* · *"deliberately **provider-shaped** rather than a static key/value table: values such as W3C traceparent are **dynamic per request**"* · *"When no provider is registered … no header is injected, so behavior is identical to the plain client (**opt-in only**)"* · *"**Only one provider is active per JVM; registering again overwrites the previous one**"* · *"Header computation must be thread-safe; **uncaptured caller-thread state such as MDC, OpenTelemetry context or Spring request context is unavailable on the I/O worker**"* · *"**Exceptions propagate (fail-closed)**: a RuntimeException from the provider fails the request before any HTTP I/O. **Pure-observability providers should handle their own errors and return an empty map instead of throwing**"* · *"Providers should restrict themselves to propagation-style headers (traceparent, tracestate, baggage, tenant-id, request-id) and **must not override protocol or credential headers such as Content-Type, A2A-Version, Host, Content-Length, Cookie or Authorization**"*

**由此得三条工程约束（可直接写进施工单）**：

| # | 约束 | 后果 |
|---|---|---|
| **P-1** | **必须实现 `capture()`** | 否则在 I/O worker 线程上拿不到 `OpenTelemetry` 上下文/MDC ⇒ **span 断链** |
| **P-2** | provider 必须**自己吞异常、返回空 map** | 它是 **fail-closed**：抛 `RuntimeException` 会在 HTTP I/O **之前**直接让请求失败 ⇒ **纯观测代码能把业务打挂** |
| **P-3** | **只允许挂传播类头** | `Content-Type`/`Host`/`Cookie`/`Authorization` 禁止覆写；同名头行为由底层 HTTP 客户端决定（JDK client = 后写覆盖） |

`registerProvider` 是 JVM 级单例（`AtomicReference` + `ThreadLocal` 捕获）⇒ **若我方与 `agent-solution` 中间件同进程，会产生 provider 覆盖竞争 ⇒ 静默丢 traceparent、表现为跨 Agent 断链且不报错**。这与 `63 §3.2` 的 `OtelSdkFactory` 无 `@ConditionalOnMissingBean` 是同一类"**静默二选一**"陷阱。
> **集成规范要写成一条断言**：一个 JVM 内 traceparent provider 归属唯一、**启动期打印实际生效者**（`64 §7` ST-3）。处置选项见 `Q-21`。

**出站面与中间件配置面（`64 §2.4`:65-71 + `65 §2.5`:181-194）**：`DecoratingRemoteClient`/`DecoratingMcpClient` 把超时、重试、熔断、审计统一套在远端 Agent 与 MCP 调用外（`DecoratingRemoteClient.java:19,39,42`、`DecoratingMcpClient.java:20`）；**`ExternalAuditPolicy`（唯一审计文件，45 行）`DEFAULT_AUDIT_ENABLED = true`**，字段只有 `shouldAuditExternalCalls` ⇒ **它只提供布尔开关，不提供审计记录的落点与结构**（`L-e 的"审计" = 一个 bool；L-b 的"审计" = 完整字段字典 + RSPCD 码表 + LogRecord 链路` ⇒ **同名不同物**）。`MiddlewareProperties`（369 行，`@ConfigurationProperties(prefix="openjiuwen.service.middleware")`）：`checkpointer`（默认 `in_memory` + `redisRef` + `ttlSeconds`）、`sessionStore`/`objectStorage`/`vectorStore`（`type="none"` **CapabilityPlaceholder**）、`memory`（`provider=mem0`/`endpoint`/`encryptedApiKey`/`scopeOrg`/`scopeUser`/`retry`/`circuitBreaker`/**`audit`**）、**多命名 Redis 端点**（standalone/nodes 集群、database、timeout、`encryptedPassword`）。⇒ **这是我方 `54` 信创中间件路线的现成参照**（凭证加密字段处理方式、多端点 Redis 抽象），也是"出站 MCP/子 Agent 调用要不要进我方链路"的现成挂点。注意 `63` 已核 `agent-solution` 有 JDBC outbox/inbox + RocketMQ 事件总线，**L-e 这里没有 MQ，只有 Redis/装饰器**。

**安全与鉴权面（L-e 真正的强项，`65 §2.4`:167-179）**：`documents/zh/2.开发指南/开发与扩展/安全加固.md` 给出 **L0/L1 双层**设计且**全部默认关闭** —— L0 传输 TLS/mTLS（`openjiuwen.service.security.tls.*`，`client-auth: none|want|need`）· L1 鉴权 `FineGrainedAuthorizer` SPI + `@AuthorizedResource` + `ResourceAuthorizationAspect`（拒绝返 **403**，`FineGrainedAuthorizerBootstrapValidator` 启动期校验）· 出站 `ExternalAuthenticator` SPI + `TlsMaterial` + `SslContextFactory` · **租户 Header 三键 `X-User-ID`/`X-Space-ID`/`X-Tenant-ID`，且 Header 非空时覆盖 body** ⇒ 会话隔离的权威来源（并入 `D-02`）· 凭据 `CredentialSceneType` 场景常量 **0~14**（`CredentialDecryptor`）⇒ **凭据不出现在明文配置**。
**官方自陈与代码互证**：`documents/zh/2.开发指南/逻辑架构.md:127` 的外部服务表中 **`Observability / OTEL` 状态 = `⏳`（规划中）**；代码侧 `\botel\b` 真命中 **0**。

**L-e 可用性三档（`64 §2.5`:75-82）**

| 能力 | 档 | 理由 |
|---|---|---|
| "Java 侧唯一运行时入口"的定位 | **A 直接采信** | README 逐字 |
| `A2APropagationHeaderRegistry` 传播点 | **A 直接复用（思想）** | 标准 W3C，我方无需自定义头 |
| `ExternalCallExecutor` 超时/重试/熔断 + 审计 | **A 直接复用（思想）** | 与我方 `54 §8` 生产化条目同构 |
| 中间件配置面（多 Redis + 加密口令） | **B 需改造** | 键名与配置源与我方 `application.yml` 不同构 |
| **自身产 traces/metrics/logs** | **C 不存在** | 实测零依赖零 import ⇒ **不要把它当遥测源** |
| `/chat`、Session CRUD 等 App 控制面 | **C 不在本仓** | README 明示不在 Server 范围 |

### 3.5 Java ↔ Python 桥接：openJiuwen **内部**两栈不一致会原样流进我方（`63 §3.5`）

`62 §4.5` 处理"我方 ↔ openJiuwen"；`63` 新增更深的裂口：**同一组织内 Java/Python 两栈语义不一致**，会经由 OTLP 原样流入我方。

| # | 不一致 | Python 侧 | Java 侧 | 后果 | 归一处 |
|---|---|---|---|---|---|
| **`D-01`** | 会话键 | `openjiuwen.session.id` | `openjiuwen.session_id`（内核）/ `session.id`（中间件）/ **`conversation_id`（L-e HTTP/A2A 入站边界，非 span 属性）** | 会话列表/详情/Session Replay **全断** | profile 键归一（三键）+ **第 4 键只能在 ingest 入口归一**（属性映射够不到） |
| **`D-03`** | 轮次键 | `openjiuwen.cascade.turn_index` | `cascade.turn_index` | 多轮序号对不上 ⇒ 轮次统计错 | `alias_groups.turn_index` |
| **`D-05`** | usage 双写 | `gen_ai.usage.prompt_tokens` | 同时写 `input_tokens` + `prompt_tokens` | **同一次调用计两次 token** | profile **只认一套** |
| **`D-04`** | `cost.total` 实为 `duration_ms` | 同名 | 同名（对齐实现） | 按名映射到成本类 ⇒ **直接错** | **显式改名表，禁按名自动解析** |
| **`D-13`** | 正文键命名 | `gen_ai.input.messages`/`output.messages` | `gen_ai.prompt`/`gen_ai.completion` | 正文提取规则不同（`trace_profiles.yaml` 已承认） | profile 按 `service_language` 分支 |
| **`D-06`** | 工具键 | 工具内容 **6 路同义键**：`gen_ai.tool.input`/`.output`/`.call.arguments`/`.call.result`/`.arguments`/`.result` | Java 侧另见 `gen_ai.tool.input`/`gen_ai.tool.output` | 任一路未治理都会造成参数/结果逃逸或取不到 | 按 `56 §B7` 整组覆盖，缺一即启动失败 |
| 新 | 值格式 | **Python repr** | **JSON** | 同一 attr 值双形态 | **`value_formats` 必须补（现为空）** |
| 新 | 租户 | 审计侧 `tenantId`（非 span 属性） | `TraceContextCarrier.Entry.tenantId`（**内存态**） | 我方 32 表零租户列的差距在此 | 我方须自建 |
| 新 | TTFT | `openjiuwen.llm.ttft_ms` | **Java 侧未见** | — | 仅 Python 有 |

> ★ **结论**：**"多系统并存"不是 2 个系统，是至少 3 个语言/框架面（Python openJiuwen / Java openJiuwen / Spring AI 系）**。`55`/`56` 的 profile 机制**足够承载**，但**必须补 `service_language` 维度与"键归一表"**，否则 `D-01`/`D-03` 会以"**会话凭空消失**"的形式暴露 —— **且症状与投影字段截断故障高度相似，极易误诊**（`63:611`）。

### 3.6 现行 profile 承载能力核对 + 七族供给（`63 §3.6/§4`）

**好消息：现行 `openjiuwen-v1.yaml`（56 行）已有 4 个机制，恰好承载本轮新增问题，无需新建设计**：

| 现行机制 | 现有用法 | 新增用途 |
|---|---|---|
| `alias_groups`（`{provider:[…], model:[…]}`） | 属性别名归组 | ★ 扩为"会话键别名组"⇒ 吃下 `D-01`（三键同组）+ `D-03`（两套 turn_index）；**`conversation_id` 不放 alias_groups，落在 ingest 入口的键补齐步骤**：入站若有 `conversation_id` 且 span 内三键皆空 ⇒ 以它回填统一会话键 |
| `write_as: {metric_id, tags}` | `jiuwenclaw.request.error.count` → `RUN-002{result=error}` | ★ 吃下 `D-05`（usage 双写只认一套）+ R-10 类改写 |
| `rename_canonical_to` | `first_token` 系列 → `gen_ai.client.operation.time_to_first_chunk` | ★ 吃下 `D-04`：把 `openjiuwen.cost.total` 显式改名并映射到**时长类**，而非按名当成本 |
| `redaction.governed_io_keys`（现 4 个：`ai.io.prompt`/`ai.io.response`/`graph.node.input`/`graph.node.output`） | 正文受治键清单 | ★ 必须扩入 `D-07` 的 10 条正文逃逸键 |

**已定位到行的两处现行映射错配**（`openjiuwen-v1.yaml`）：`:30-32` `gen_ai.skill.error.count`→`AGT-018`（方向反，应 `write_as: {metric_id: AGT-016, tags:{result:error}}`）· `:33-35` `gen_ai.skill.token.usage`→`RUN-015`（语义完全不搭）⇒ 即 `D-18`/`D-19`，**已由 `00` R-15/R-16 判定作废，以 `00` 为准**。
**一个具体缺口**：文件 `:53` **`value_formats: {}` 是空的**（`D-13`）。

**七族供给-需求总表（96 条目录；族分布实测 `tmp/debug/catalog_dump.txt` TOTAL=96：USG 13 / RUN 18 / AGT 7 / REL 10 / QLT 20 / BUS 12 / GOV 16）**

| 族 | 条数 | openJiuwen 供给方（`63` 判定） | 覆盖度 | `65 §6.4` 的分支维修订 |
|---|---|---|---|---|
| USG 访问/留存/会话 | 13 | L-c metrics（21 条）+ 三套 session 键 | 中 | **可补齐**：`RATE_LIMIT_*` + 北向请求即使用事件 |
| RUN 端到端/模型/Token/检索 | 18 | L-d/L-f 最全（TTFT/token/duration/双写 usage） | 高 | **更强**：迭代（`maxIterations=10`）、工具次数（`DEFAULT_LIMIT=5`）、待办进度、澄清轮次（`maxInputAttempts=3`）、`execution_time` |
| AGT Agent/Skill | 7 | L-f `LogRail` + L-d `OtelAgentHandler` | 高 | 中（`beforeInvoke` 可补顶层 span，但工行版无此 Rail，需我方新增） |
| REL 请求/错误/可用性 | 10 | L-f 网关四闸门 + `HttpRequestSpanFilter` | 高（限网关面） | **⚠️ 下调**：北向错误码**只有 `AGENT_INTERNAL_ERROR` 一个值** ⇒ 分类须解析 `detail`（`D-53`） |
| QLT 质量/意图/检索/拒答 | 20 | L-f `trace_attribution`（Skill 归属算法） | **低** | 中（质量评估仍需我方侧；openJiuwen 只给 `LLMAsJudgeMetric` 等**评测器**，非在线指标） |
| BUS 转人工/业务办理/转化 | 12 | L-f `bank-intent-routing-a2a-demo` + 治理配置 | 低-中 | **★★ 新增可供给**：`query_balance`/`transfer`/`call_mcp`/`call_versatile` **工具级事件即业务事件** |
| **GOV 安全策略/PII/合规** | **16** | L-f 网关审计 + 治理配置 | **低** | **★★ 显著上修**：5 个 Rail + `interrupt_start`(HITL) + `terminate/retry/resume` 三态 + 执行限额 + 限流 |

> ★ **最重要的结构性发现（两边对"治理"的定义不同）**：openJiuwen 的治理对象是 **Agent 的执行边界 + 服务间调用的准入**（四闸门、工具白名单、调用次数、子任务数、执行步数、合规话术、隔离执行环境；证据 `GovernanceConfig` 三域 + `GovernanceAuditor` G1~G4）；我方 GOV 族 16 条的对象是 **用户输入/模型输出的安全合规**（安全策略触发/正确拦截/误拦截/漏放、PII 泄漏率、脱敏成功率、越狱与提示词注入拦截、有害内容拦截、合规偏离、工具调用违规）。**交集仅 `GOV-016` 工具调用安全违规率沾边** ⇒ **GOV 族占目录 16.7%，openJiuwen 基本不供给**；`GOV-005`/`GOV-006`/`GOV-013`/`GOV-014` **在 openJiuwen 里没有对应生产者**。
> **并且有一个直接冲突**（`D-24`）：`GOV-016` 要求工具调用可审计、可判定违规，而官方示例 `BankToolAuditRail` 的行为是全文明文落日志 ⇒ 同一能力方向相反，**必须在方案里显式处置**（`Q-14`）。
> ★ **`65` 的净修订结论**：**接工行版对我方七族覆盖度的边际改善，集中在 BUS + GOV**（工具即业务、Rail 即治理），而这恰是 `63` 判定"供给弱"的两族。

**缺口按处置方式分三档（`63 §4.3`；A/B 档的落点已并入 §6.2~§6.7 与 `56`，C 档为结构性无解）**

| 档 | 内容 |
|---|---|
| **G-A 改 profile 即可（零代码）** | A-1 会话键四套 · A-2 轮次键两套 · A-3 usage 双写只认一套（建议 `input_tokens`→`RUN-011`、`output_tokens`→`RUN-012`，忽略旧键）· A-4 `cost.total` 显式改名挂时长类 · A-5 补 `value_formats`（按 `telemetry.sdk.language` 分支）· A-6/A-7 修 `D-18`/`D-19` · A-8 扩 10 条正文逃逸键 · **A-9 `sub_agent_url` 新增"丢弃"规则（非脱敏）** · A-10 审计双轨按"是否含正文"分流留存 |
| **G-B 我方消费侧自建** | `ai.metric.id` 反向映射 · 准入台账 `UNMAPPED` · 档④ PII 值级脱敏 · `system_key` 判定（吸收 `service_language` 副键）· 会话粘性（吸收 `TraceContextCarrier` 的"会话存活>请求存活 + 惰性 TTL 24h"）· 分级截断（32768 上限与 4096 列共享，T0-5）· trace 形状扁平化 |
| **G-C 结构性无解（须银行侧或第三方）** | **QLT 族 20 条**（忠实度/Groundedness/幻觉率/拒答正确性/意图准确率/nDCG —— 天然需评测链路，`trace_attribution` 只给"Skill 归属"给不出"答案对不对"）· **BUS 12 条中的业务转化**（`BUS-009`/`BUS-012`/`BUS-018`/`BUS-020` 发生在银行交易系统，不在 Agent 框架内）· **GOV 16 条**（openJiuwen 无内容安全能力，须银行侧安全网关/围栏）· **`RUN-001` 客户端端到端耗时**（全生态无端侧 SDK）· **检索三件套 `RUN-006/007/008`**（Java 侧 `retrieval/` 有实现但遥测未覆盖，须现场确认） |

**与"银行前端业务"的直接对标物**：`common/example/bank-intent-routing-a2a-demo`（27 文件 / 2,174 行）—— `agent-runtime` × 5：`intent-agent`/`balance-agent`/`transfer-agent`/`wealth-advisor-agent`/`wealth-purchase-agent`（**与我方"意图识别 / 账户查询 / 转账 / 产品推荐解读 / 产品购买"几乎一一对应**）；`bank-demo-common` 的 `BankIntentFunctions`/`BankTools`/`BankAgentDefinition`/`BankDemoAgentFactory`（配置驱动）；`BankInterruptRails`（**中断=转人工**）/`BankPlanProgressRail`/`BankToolAuditRail`；`smoke-bank-intent.ps1|.sh` 冒烟脚本。
> ① 说明"银行前端业务的 Agent 形态"在该框架里是**一等支持**（`mobile_bank.py` 更把手机银行渠道内建为 `RestChannel`）；② **`tenant_id` 贯通实证**：`MobileBankChannel.parse_request` 里 `tenant_id = str(path_params.get("project_id") or "")` ⇒ 租户从**路径参数**解出并全程携带 —— **我方 32 表零租户列的差距在此有了具体参照物**；③ **反面教材**：`BankToolAuditRail` 明文打参，不可直接照抄其审计实现。

**落地优先级（`63 §4.5`）**：1 **先做 A-1~A-4 键归一**（`D-01`/`D-03`/`D-04`/`D-05` 均为**静默错值**类：会话消失、token 翻倍、时长当成本，**伪装性最强**）→ 2 A-6/A-7 两处错配 → 3 `value_formats` + A-8/A-9（合规红线 I-5）→ 4 G-B 消费侧自建（与 `56` 施工面重合，**不重复投入**）→ 5 G-C（需跨团队，**先记录不排期**）。

### 3.7 Java 侧两仓可用性三档总表（`63 §1.2`:55-73，17 行全量）

| 能力 | 归属 | 档 | 一句话理由 |
|---|---|---|---|
| OTel OTLP 导出（grpc/http 双协议、headers、超时、采样率） | L-d `OtelTracerConfig` + L-f `OtelEnvProperties` | **A 直接复用** | 标准 OTel Java SDK，配置项对齐 `OTEL_*` 规范，行为可预测 |
| Spring Boot 自动装配（`@AutoConfiguration` + 开关） | L-f `OtelAutoConfiguration` | **A 直接复用** | 加依赖 + 一行 `enabled=true` 即生效；对 Spring AI 生态**零摩擦** |
| 跨进程 trace 传播（W3C traceparent + A2A 头注册） | L-f `TraceparentResolver`/`OtelRemoteClientDecoratorFactory`/`W3cTraceContextParser` | **A 直接复用** | 标准 W3C；A2A 头注册点已抽象成 SPI |
| `service.instance.id` 注入 | L-f `OtelSdkFactory` | **A 直接复用** | 解决多实例同名服务无法区分 |
| 多 Agent 轨迹语义配置化（`trace_profiles.yaml` 15 项/profile） | L-f `evoagent-adapter` | **A 复用（思想）/ B 改造（落地）** | 模型与我方 `55`/`56` 同构，但它面向"LLM 轨迹展示"，**缺我方"准入台账 + 系统身份"维度** |
| 网关治理四闸门（G1 鉴权/G2 租户/G3 校验/G4 幂等）+ 审计 | L-f `agent-bus/agent-gateway` | **A 直接复用** | 设计干净（`AuditSink` 可插拔、明确不含凭证与正文），但**覆盖面是服务间调用面，不是用户会话面** |
| 注册发现中心可观测 | L-f `registry-discovery-center` | **B 需改造** | 有独立运维面，与我方会话/指标模型不同构 |
| 轨迹审计事件采集（`AuditEventCollector`） | L-f `middleware/trajectory/audit` | **B 需改造** | 有轮次/tool/委派/决策四类事件 + 200 字符截断，但**落 Redis**、字段面向其自进化引擎，非我方 `metric_fact` |
| 工作流节点级遥测（`openjiuwen.workflow.*`） | **L-d `SemConv`（Java 独有）** | **A 直接复用** | 填补 `62 §2.4` G-4"低码无节点级遥测"空白（**限 Java 工作流**；低码侧见 §4） |
| AgentRail 插件式埋点 | L-d `AgentRail` + L-f `BankToolAuditRail` 范例 | **A 直接复用** | 优先级可编排（`PRIORITY=120`），可在业务改写 tool 调用前拿到原始决策 |
| 应用层自建 span 工具 | L-f `otel_span_helper.py` | **A 直接复用** | `contextmanager` 保证 start/end 配对，注入 SDK tracer 保证 parent-child 自动建立 |
| 日志四标识统一注入（task/context/trace/agent） | L-f `log_correlation.py`/`log_call_identity.py` | **A 复用（方案）** | "调用点一个字都不改"；**实证 26 处漏 context** ⇒ 与我方埋点分散问题同病同解 |
| 轨迹 Skill 归属算法（`Attribution{skill,source,confidence,candidates,misuse}`） | L-f `trace_attribution.py`（491 行） | **B 需改造** | 可直接借鉴做 QLT 族，但 `path_field` 须 per-agent 配 |
| 自进化闭环（数据回流→轨迹评估→优化引擎，GEPA） | L-f `agent-evolve` | **C 不可用（本期）** | 面向 Prompt/Skill 自动优化，与"银行 AI 可观测"目标不同；且**会回写目标智能体**，不在我方治理边界内 |
| 质量门禁规范 `touchstone` | L-f `.touchstone/standards.yaml`（337 行，15 条规则） | **A 复用（方法）** | 与 `.workflow/touchstone-gate.yml` 组成"规则→确定性闸"桥，含 **6 条 Java/Spring 专项** |
| ★ **分级脱敏（PII 值级）** | — | **C 不可用** | 框架只有**全有或全无**粒度（`D-25`） |
| ★ **客户端指标（真机/端侧）** | — | **C 不可用** | 全仓无端侧 SDK ⇒ 与我方 `RUN-001` 结论一致 |

---

## 4. 低码 `agent-studio`（L-g）：零 OTel，但节点级 span 走它自己的 DB

> 吸收 `64 §3`（全案）+ `66 §2.4`（我方独立复测与精确边界）。**`00` R-13 为本章的现行权威口径；`59 §6.1` 的低码载体判断已作废。**

### 4.1 先立住"零 OTel"

| 探针 | 结果 | 判定 |
|---|---|---|
| `*.py\|*.ts\|*.tsx\|*.yaml\|*.toml` 全仓 `opentelemetry\|otel\|prometheus_client\|/metrics\|traceparent`（`64 §3.1`） | 命中 **3 条且全部无关**（`/models/:id/metrics/` 是模型管理接口、`Evaluation/MetricsPanel.tsx` 是评测面板组件） | 零 |
| `\botel\b`（`66 §2.4`，仅文本 + 词边界） | **0** | 真零 |
| `opentelemetry` | 1 —— 仅 `Third_Party_Open_Source_Software_Notice.txt` | **第三方清单，非代码** |
| `OTLP` / `traceparent` / `X-B3-` / `W3C Trace` | **0 / 0 / 0 / 0** | 真零 |
| `micrometer` / `jaeger` / `zipkin` / `skywalking` / `langfuse` | **全 0** | 真零 |
| `observab*` | 5 —— **仅 1 个是代码**（`frontend/…/config.ts`），其余为文档/i18n | ⇒ **「observability」在 L-g 是菜单名，不是遥测能力** |
| `prometheus` | 1 —— 仅 `dsl_converter/converter/n8n_mappings.py`（n8n 节点映射） | 零 |
| **依赖声明** | **无任何 OTel 依赖声明**（L-e 尚有 `pom.xml` 声明，L-g 连声明都没有 ⇒ 两者"全零"理由不同，见 §0.4） | 零 |
| **配置卫生自查** | 明文 `sk-` key **0**；`api_key=` 9 处**全是代码变量引用**（非硬编码值）；内网 IP 20 处**全在第三方清单/示例 JSON**；`password` 明文 2 处在 K8s/MySQL 安装脚本示例（`--app_db_password='secret'`） | **相对干净** |

⇒ **"要看低码侧可观测只能看此仓"是对的，但看不到的是 OTel，看得到的是它自己的 span 落库**（`64 §3.1`:90）。技术栈：**Python/FastAPI + SQLAlchemy(121) + Alembic(54) + React**。

### 4.2 节点级 span 来自内核的**第二套**模型（L-a′，不是 OTel）

`core/executor/agent/agent_trace_utils.py:24-25` 直接 `from openjiuwen.core.session.tracer.span import TraceWorkflowSpan, TraceAgentSpan`；该模型在 L-a `agent-core` 的 `openjiuwen/core/session/tracer/span.py`（同目录还有 `tracer.py`/`workflow_tracer.py`/`handler.py`/`decorator.py`/`data.py`）：

| 类 | 字段（别名 camelCase） |
|---|---|
| `Span`（`:10-26`） | `trace_id` · **`session_id`** · `start_time` · `end_time` · `inputs` · `outputs` · `error` · `invoke_id` · **`parent_invoke_id`** · **`child_invokes_id[]`** · `status` · `on_invoke_data` |
| `TraceAgentSpan`（`:41-45`） | `invoke_type` · `name` · `elapsed_time` · `meta_data`（自述 "include llm function tools and token infos"） |
| `TraceWorkflowSpan`（`:48-61`） | `execution_id` · **`source_ids`**（`:50`） · `workflow_id`/`workflow_version`/`workflow_name` · **`component_id`/`component_name`/`component_type`**（`:56`） · **`loop_node_id`（`:58`）/`loop_index`** · `llm_invoke_data` |

⇒ **这套的表达力超过我方现在从 OTel 侧能拿到的低码信息**：父子链（`invoke_id` 三方闭合）、节点类型（`component_type`）、循环展开（`loop_node_id`/`loop_index`）、**真实走过的边（`source_ids`）**、含 token 的 `meta_data`。
⇒ **两条作废**：① `63` E-6 的"节点级遥测只有 Java 工作流有"**不成立**（Python 低码也有，只是不在 OTel 通道上）；② `59 §6.1` 与我方 P12 的设想"低码拓扑只能等对方补 `workflow.updated` 快照"**不再必要** —— `source_ids` + `component_*` 已经在 span 里（附带纠正 `60` 的一个前提）。

**DB 表通道逐层贯通（`66 §2.4`，仅文本 + 词边界的主源命中数）**：`trace_detail` **12**（`agent_trace_utils.py`、`component_runner.py`、`workflow_runner.py`）· `trace_summary` **7**（`trace_summary_repository.py`、`models/trace_summary.py`、`routers/execution.py`）· 模型类 6 · span 类 **15**（`TraceAgentSpan` 6 / `TraceWorkflowSpan` 9）· 拓扑键 **20**（`parent_invoke_id` 7 / `child_invokes_id` 4 / `loop_node_id` 9）· **前端消费 5**（`useTrace.ts`、`traceService.ts`、`traceTypes.ts`、`pages/Evaluation/TraceViewer.tsx`）⇒ **"DB → repository → router → 前端"的完整自建链路**，与 `64 §3` 判断独立互证。

### 4.3 落库形态（这是接入面的真值）

**`trace_summary`（`models/trace_summary.py:17-42`）**：`space_id` · `business_id`（workflow_id/agent_id）· `business_type` ∈ {WORKFLOW, AGENT} · `business_version` · `trace_id` · **`mode` ∈ {0 调试运行, 1 发布运行, 2 节点调试}** · `call_type` · `duration`(ms) · **`status` ∈ {finish, start, error, running, **interrupted**, unknown}** · `input_tokens` · `output_tokens`

**`trace_detail`（`models/trace_detail.py:10-54`）**：`space_id` · `business_id` · `business_type` · `trace_id` · `span_id` · **`parent_span_id`** · `span_type` · `span_name` · `method` · `psm`(服务实例/IP) · `logid` · `platform_type` · `start_time_micros` · `end_time_micros` · `status_code` · **`input`** · **`output`**（MySQL 下 LONGTEXT）· `attributes`(JSON)

**转换与落库**：`utils.py:91-117` `_agentspan_2_tracedetail`（`span_type = invoke_type`；`status_code = "error" if error else ("finish" if end_time else "start")`；`input/output = _truncate_data(agentspan.inputs)`）；`utils.py:476-496` `save_trace_details` 回填 `space_id` 与按 `business_type` 分流的 `business_id`。

### 4.4 四条施工级推论（原 `64 §3.4` I-64-1~4）

| # | 推论 | 影响 |
|---|---|---|
| **I-64-1** | **`space_id` 是现成的多租户/多系统维度候选**，且与审计侧 `system_code`、我方 `system_key` 是三个不同层次的东西（**空间 ≠ 系统 ≠ 租户**）。我方 32 表零租户列的历史问题，**第一次拿到上游已有的分区键** | `55 §4.1` 的 `system_key` 判定链要新增"低码侧走 `space_id`+`business_id`"分支（**已批复落地：`56 §A1`/`§A2`，见 §8.2 `BK-09`**） |
| **I-64-2** | **`mode` 必须进闸门**：0=调试、2=节点调试，与 1=发布运行混在一起会把开发点击算成生产指标 | 转换器强制 `mode==1`，其余落 `WAITING_*` 或单独视图 ⇒ 已上升为 **`00 §3` 不变式 I-7**（`D-31`） |
| **I-64-3** | **`status` 有 `interrupted`/`running`** ⇒ 低码侧 HITL 与**在途态**是真实可得的（比 LangGraph 需外部拼接更好） | 会话回放直接受益 ⇒ `60` 会话回放低码行上修 |
| **I-64-4** | **正文明文在对方库里，且只有长度截断没有 PII 规则** ⇒ 我方档④的两个方向（既不泄漏、也不过度脱敏）在这条通道上要**重新实现一遍，不能声称"复用了 `IngestMaskingPolicy`"** | `56 §D0.1` L-c 插入点清单要加"低码转换器"一条（**✅ 已批复落地为 `56 §D2` 插入点④**，`D-30`） |

### 4.5 接入三路线与批复结论

| 路线 | 做法 | 成本 | 风险 |
|---|---|---|---|
| **★ A 表读取器（已批复采用）** | 我方新增一条 ingest 通道：按 `trace_summary.id` 游标增量读 `trace_detail`，转成我方 span + 一条 `metric_fact` 投影 | 低（字段映射表 + 一个调度） | 依赖对方库结构稳定；`attributes` 里可能有第二层语义 |
| B 请对方在 studio 侧装 OTel exporter | 上游贡献：把 `TraceAgentSpan` 直转 OTLP | 中（要改别人架构） | 排期不可控；**本期不成立** |
| C 只做指标不做链路 | 只消费 `trace_summary`（duration/token/status） | 最低 | 放弃瀑布与会话回放，**低码价值折半** |

> **主人批复：走路线 A**（`00 §6` 0926 批复第 ④ 项）⇒ 落地为 `56 §D2` 插入点④（转换器出口复用同一 `IngestMaskingPolicy` + I-7 `mode` 闸门）+ `§H` 追加 6-9 pd。**后续闭环**：`60` v1.3 与双框架 plan v1.2 已重算低码行和期次；本批 `71/72` 把路线 A 纳入七仓总架构且继续排二期，见 `BK-03`。

---

## 5. 分支维度与企业代次

> **★ 本章方向一律按 `00` R-18 / R-19 / R-20 的最新更正来写。** 吸收 `65`（分支级定制 + 埋点落点 + 配置卫生）、`66` 下篇（双线对比与选型）、`64 §8`（两线对照与三条判断）。

### 5.1 组织内的两条业务定制线

| 定制线 | 仓/分支 | SHA | 日期 | 内容 |
|---|---|---|---|---|
| **工行上海** | `agent-runtime-java@icbc_shanghai` | `4261937d` | **2026-05-22** | **68 个 Java 文件的手机银行 Agent（EDPAgent）运行包** |
| **金融** | `agent-core-java@finance` | `664cd327` | **2026-06-27** | 金融定制内核（被上条以 git submodule 锁定，**但实际锁定点是更早的 `aa630253`**） |

**为什么分支级定制必须单独取证**：`63`/`64` 只看了各仓的 `develop`/`main`；这两条线与主人"实现银行前端业务的 AI 可观测"目标**直接同构**，仓库级结论**不覆盖**它们（`65 §0.1`:20-27）。

### 5.2 `agent-core-java@finance`：工行交付基线拿不到 Java 的 OTel 层（`65 §5`）

| 组件 | `develop` | `finance` |
|---|---|---|
| `extensions/tracerotel/*`（`OtelAgentHandler`/`OtelRail`/`OtelTracerConfig`/`OtelTracerSetup`/`OtelWorkflowHandler`/`RedactionUtils`/`SemConv` … **11 个主文件**） | ✅ 有 | ❌ **无** |
| `agentteams/observability/*`（`ObservabilityRail` 1,262 / `ObservabilityRedaction` / `ObservabilitySemConv` / `OtelTeamMonitorHandler` / `TraceFileExporter` … **9 个主文件**） | ✅ 有 | ❌ **无** |
| `core/session/tracer/TracerHandlerRegistry.java` | ✅ 有 | ❌ **无** |
| `core/session/tracer/TraceExtAgentHandler.java` / `TraceExtWorkflowHandler.java` | ✅ 有 | ❌ **无** |
| `core/session/tracer/{Span,SpanManager,Tracer,TracerDecorator,TraceAgentHandler,TraceWorkflowHandler,…}` | ✅ 有 | ✅ 有（逻辑等价，路径为扁平式） |
| 源码级 OTel 关键字（7 组：`opentelemetry`/`OtelRail`/`OtelTracerConfig`/`ObservabilityRail`/`SemConv`/`RedactionUtils`/`SpanExporter`） | — | **7/7 全为 0 命中** |
| `extensions/` 实际内容 | — | `checkpointer/redis/`、`context_evolver/`（大量）、`store/kv/RedisStore`、`vendor_specific/AliyunReranker` —— **无任何观测类包** |

⇒ **`D-52`（原 `65` F-9）**：`63 §2.1` 对 `agent-core-java` 可观测能力的描述**只在 `develop` 成立**；**工行交付基线（`aa630253` / `finance` 线）拿不到这两层**。

**`finance` 的 tracer 是"硬编码 + 纯内存"（`D-52` 之半，原 F-10）**：`Tracer.init()` 硬编码 `new TraceAgentHandler(...)` + `new TraceWorkflowHandler(...)`；`TracerHandlerName` 枚举**只有两个值**（`TRACE_AGENT("tracer_agent")`、`TRACER_WORKFLOW("tracer_workflow")`，**无注册表**）；`SpanManager` 只有 `List<String> order` + `Map<String,Span> sessionSpans = new ConcurrentHashMap<>()`。⇒ **三条结论**：① span 只落**进程内存**，**没有任何 exporter**；② span 数据的**唯一出口是 `StreamWriterManager`（会话流）** —— 内核把 span 当**会话输出**写出，而不是作为遥测导出；③ 扩展方式是"向枚举加值 + 改 `Tracer.init()` 硬编码"（或实现 `BaseHandler` 用同名 key 覆盖注册）⇒ **在 `finance` 上接导出层必须动内核**。`develop` 的改进正是引入 `TracerHandlerRegistry` + `TraceExt*`（**Ext = extension**），把"硬编码"改为"注册表" —— **这才是官方为外部扩展留的口子**。

**对施工的影响（`65 §5.5`）**

| 场景 | 结论 |
|---|---|
| 在 `finance` 线上补 span 导出 | ❌ 必须改内核文件（`Tracer.java`/`TracerHandlerName.java`）⇒ 与 `52`/`59` 的"不改内核"原则冲突 |
| **在 `finance` 线上加 Rail 埋点** | ✅ **可行且零内核改动**（`AgentRail` 在 `finance` 已存在，`ExecutionLimitRail` 即证明） |
| 把 `aa630253` 升级到 `develop` | ⚠️ 跨 219 提交 + 目录重构（扁平→`core/`）+ `pom` 结构变化 ⇒ **应作为独立"基线升级"任务单独立项，不与观测接入混做** |

⇒ **Rail 是唯一能"既零侵入、又不受基线版本差异影响"的落点**（`AgentRail` 在 `finance` 与 `develop` 两线都存在）⇒ §5.4 的 P-A/P-B 优先级成立。
**分支关系与两处异常**：`origin/finance` tip `664cd327`（提交标题"清理测试用例中的明文apiKey，改为参数导入等其他方式"）、`origin/develop` tip `2347d386`(09-24)、`origin/main` tip `a4693d99`(06-30, "Merge branch 'develop' into main for v0.1.12")；`develop..finance` = **219 提交**、`finance..develop` = **1 提交**、`merge-base` **结果不稳定** ⇒ 见 §0.2 误证示例第 2 条（`Q-19` 裁定：结论只写文件级差集，基线只认 gitlink）。

### 5.3 `icbc_shanghai` 工行版：一份"银行手机银行 Agent Java 实现"的全盘清

**工程结构（`65 §4.1`）**：README 自陈「**Java 版 EDPAgent 运行包，包含两个进程：`a2a_service`（北向 A2A / SSE 入口，负责会话编排）、`versatile_adapter`（代理真实 Versatile 工作流服务）**」。Maven 模块 = `vendor/agent-core-java`（**submodule**）+ `a2a_service` + `versatile_adapter`；gitlink `aa630253`（"add exception error msg"，05-21）；`.gitmodules` `url = …/agent-core-java.git`、**`branch = finance`**；Java 文件 **68 个**（`a2a_service` 60 + `versatile_adapter` 8）；部署资产 `config/deploy.properties.example`、`docs/deployment.md`(130 行)、`scripts/{deploy.sh,invoke.sh}`。
> ★ **关键结构事实**：`a2a_service` 把 `agent-core-java` **作为 Maven 模块直接构建**（不是当外部 jar 依赖）⇒ 我方若在此基线补埋点，**改动落在源码级，而不是"加一个 starter 依赖"**。

**与我方 `mobile-ai-bank-demo` 的业务同构性（`65 §4.2`）**：账户查询 ↔ `query_balance` ✅ · 转账 ↔ `transfer` ✅ · 产品推荐/筛选/解读 ↔ `call_mcp`（MCP-first 理财推荐链路）✅ · 活动推荐/低码工作流 ↔ `call_versatile` ✅ · 闲聊/澄清 ↔ `ask_user` ✅ · ➕ 工行版独有 `query_redis_by_session_id`。**⇒ 这不是示例、不是 demo，而是已交付形态的运行包，是我方"银行前端 AI"观测需求的最佳对标物。**

**六个工具（`EDPTools.java` 151 行注册 6 个 `LocalFunction`）**：`ask_user`（required: question，HITL 澄清轮次 ⇒ RUN 族）· `call_mcp`（required: mcp_params, mcp_required_params ⇒ GOV 外部依赖）· `call_versatile`（required: query_description ⇒ REL/RUN 跨系统委派）· `query_redis_by_session_id`（会话数据面）· `query_balance`（**BUS 交易类**）· `transfer`（**BUS + 高风险，须审计**）。

> ★★ **`D-54`：工具函数是空占位符（原 `65` E-10，本轮最重要的架构发现之一）** —— `QueryBalance.java`(45) 与 `Transfer.java`(45) 函数体完全一样：
> ```java
> public static Map<String, Object> transfer(Map<String, Object> inputs) {
>     String taskDescription = (String) inputs.getOrDefault("task_description", "");
>     logger.info("进入工具: transfer, 任务描述: {}", taskDescription);
>     logger.info("（外部接口调用和返回值判断已在 Rail 中处理）");   // ← 逐字原文
>     logger.info("离开工具: transfer, 返回空字典占位符");
>     return new HashMap<>();      // ← 空字典
> }
> ```
> ⇒ ① 工具只向 LLM **声明语义与 schema**（`ToolCard`），**不执行任何副作用**；② **真实的"查余额/转账"外部调用与返回值判断全部发生在 Rail 里**；③ **只在工具函数层埋点 = 采不到真实交易；交易审计与 BUS 族指标的落点必须选 Rail**。**这条直接推翻了"在工具函数前后打点就能覆盖业务流程"的常见假设** —— 在这个架构里工具函数是**声明式壳**，业务在 Rail。

**五个 Rail + 绑定关系（`65 §4.4`；全清单见附录 B）**

| Rail | 行数 | 绑定工具 | 职责 | 可观测产出 |
|---|---|---|---|---|
| `ExecutionLimitRail` | 131 | 全部（`taskLimits`，`DEFAULT_LIMIT = 5`） | 工具执行次数上限；超限 `ctx.requestForceFinish(type=execution_limit_exceeded)`；**并主动写 `tool_start`/`tool_end` 到会话流** | **RUN**（工具次数/超限）+ 工具级 span |
| `IterationLimitRail` | 47 | Agent 级 | 迭代上限（`dpa.dpa-max-iterations`，运行值 **10**） | RUN（迭代数/超限） |
| `VersatileInterruptRail` | **275** | `call_versatile` | 调低码工作流前**中断求确认**（`super(List.of("call_versatile"))`） | **GOV**（HITL 触发/等待/超时） |
| `MCPInterruptRail` | 60 | `call_mcp` | MCP 调用前中断求确认 | 同上 |
| `RedisInterruptRail` | 60 | `query_redis_by_session_id` | 会话数据查询前中断，返回 `success`/`not_found`/`error` | GOV + 数据面错误 |
| `SessionStreamSupport` | 17 | — | **Rail → 会话流的写入工具** | ★ **埋点通道本身** |

★★ **`D-56`：`AgentRail` 是官方一等埋点扩展点（原 E-8）的实证** —— `ExecutionLimitRail` 就是官方示范的埋点写法：
```java
// beforeToolCall
SessionStreamSupport.write(ctx.getSession(), new OutputSchema("tool_start", 0,
        Map.of("content", template.replace("{tool_name}", toolName), "plugin", toolName,
               "args", parseArgs(inputs.getToolArgs()))));
// afterToolCall
SessionStreamSupport.write(ctx.getSession(), new OutputSchema("tool_end", 0,
        Map.of("content", …, "plugin", toolName, "data", extractResultData(inputs.getToolResult()))));
```
⇒ **`AgentRail` + `SessionStreamSupport.write(OutputSchema)` 是一条既有的、开箱可用的埋点通道，而且工行版已经在用（不是为了观测新加的）**；我方写 `ObservabilityRail` 只需复用这个模式。对照 `agent-core-java@develop`：`extensions/tracerotel/OtelRail.java`(463) 与 `agentteams/observability/ObservabilityRail.java`(1,262) **都是 `AgentRail` 子类** ⇒ **官方在 Java 侧的观测实现路径就是 Rail，不是 SDK 直埋**。

**★★ 北向 SSE：现成的"指标/审计通道"（`D-53`，`65 §4.5`）**

（a）`NorthboundSseMapper.buildNorthboundSseLine` 已有字段：
```java
payload.put("success", success);  payload.put("agent_id", agentId);
payload.put("conversation_id", conversationId);  payload.put("output", "");
payload.put("error", error != null ? error : "");
payload.put("execution_time", executionTime);            // ★ 端到端时延
payload.put("custom_rsp_data", rspData);                 // {data,event,content,createdTime,latency,plugin}
```
⇒ **`success`/`error`/`execution_time` 三项已在北向出口上** ⇒ **不侵入内核即可派生成功率、错误分类、端到端时延 —— 这是"最省力接法（P-A）"的全部依据**。
> ⚠️ `latency` 字段被**硬编码为空串 `""`** ⇒ 未实现的占位，**不能当延迟用**；真实时延只有 `execution_time`（`Q-23`）。

（b）北向事件全集（`NorthboundStreamProcessor`，329 行）：

| 阶段 | 事件名 | 携带 | 我方映射建议 |
|---|---|---|---|
| 思考 | `think_start`/`think_chunk`/`think_end` | content | 会话回放（**正文**，档④下保留） |
| 回答 | `final_answer_start`/`summary`/`final_answer_chunk`/`final_answer_end` | content | 同上 |
| 工具 | `tool_start`/`tool_status`/`tool_end` | **`plugin`(=工具名)**、`args`、`data` | ★ 工具级 span + 工具成功率 |
| 待办 | `todolist_start`/`todolist_item`/`todolist_end`（含 `count`） | `id`/`title`/`status` | RUN（任务分解度） |
| 待办状态 | `todo_start`/`todo_status` | `id`/`status`（pending/in_progress/done/failed） | RUN（子任务进度） |
| 中断 | `interrupt_start` | `interrupt_id`、`context`、`plugin` | ★ **GOV**（HITL） |
| 错误 | `error` | `code=AGENT_INTERNAL_ERROR`、`detail` | ★ REL（错误率，**但 code 只有一种**） |

**状态机** `idle → thinking → answering → idle`（`STATE_*`）⇒ **天然对应我方 trace 的顶层 span 生命周期**。
> **局限（须记录）**：错误码**只有一个固定值** `AGENT_INTERNAL_ERROR` ⇒ **错误分类必须靠解析 `detail` 文本**，这是质量缺口（`Q-22`）。

（c）中断/续跑语义（`InterruptResolver`）：`terminate` → `status=terminated, content="用户主动终止"`（**用户主动终止率**；呼应 `LimitsConfig.terminationKeywords` = `终止执行/取消/退出/stop/cancel`）· `retry` → `status=interrupt, content="请重新输入"`（**澄清重试次数**，上限 `maxInputAttempts=3`）· 默认 → `status=resume, interrupt_id, user_feedback`（恢复）。
（d）任务状态与 Redis 键：Task key `a2a:task:{task_id}` · DTO `TaskInfo{taskId, contextId, state(TaskState), metadata}` · TTL 复用 `redisSessionTtl` 默认 **1800 s** · 会话数据 key `Constants.sessionRequestKey(sessionId)` · Checkpoint TTL `DPA_REDIS_CHECKPOINTER_TTL_MINUTES=60`。

**治理参数的实际生效值（`D-55`：默认值 ≠ 运行值）**

| 参数 | 类默认值 | 运行配置值 | 判定 |
|---|---|---|---|
| `maxIterations` | `LimitsConfig.maxIterations = 30` | **`dpa.dpa-max-iterations=10`** | ⚠️ **运行值是默认值的 1/3** |
| 工具执行上限 | `ExecutionLimitRail.DEFAULT_LIMIT = 5` | 由 `AgentRuleConfig.limits.tasks` 决定 | 需读规则文件 |
| `maxInputAttempts` | `3` | 未见覆盖 | 默认生效 |
| `interruptTimeoutSeconds` | `300` | 未见覆盖 | 默认生效 |
| 终止关键词 | `终止执行/取消/退出/stop/cancel` | 未见覆盖 | 默认生效 |
| 会话 TTL | — | `1800 s` | — |
| 限流 | — | `RATE_LIMIT_MAX_REQUESTS=100 / 10s`、`GLOBAL_RATE_LIMIT_MAX_REQUESTS=100 / 10s` | 与 **USG 族**相关 |

**OTel 零命中确认（工行版，`65 §4.7`）**：`opentelemetry` **0** · `otel`/`otlp` **0** · `Span` 1（非观测语义）· `Tracer` **0** · `Meter` 2（非观测语义）· `Micrometer` **0**。依赖面（`a2a_service/pom.xml`）：`a2a-java-sdk-spec`/`-server-common`/`-client`/`agent-core-java`/`spring-boot-starter-web`/`spring-boot-starter-data-redis` ⇒ **零 OTel、零 Micrometer**。**结论：工行版没有任何遥测出口，只有 `slf4j` 日志 + 北向 SSE + Redis 状态。**

### 5.4 工行版接我方平台的可施工落点（`65 §6`）

```
业务侧（工行版 / 我方 demo）                 我方平台
┌─────────────────────────────┐
│ 北向 SSE（success/error/     │  P-A 侧车    ┌──────────────┐
│ execution_time/工具/待办/中断）├─────────────►│ /v1/metrics  │
├─────────────────────────────┤              │ /v1/logs     │
│ AgentRail（10 钩子）          │  P-B Rail   ─►│ /v1/traces   │
│  - 模型调用/Token/异常         │              └──────────────┘
│  - 工具 args/result           │                     ▲
│  - 迭代/Invoke                │                     │
├─────────────────────────────┤              semantic-mapping
│ tracerotel（仅 develop）      │  P-C（不推荐先做）    profile 归一
└─────────────────────────────┘
```

| 路径 | 侵入性 | 覆盖度 | 建议 |
|---|---|---|---|
| **P-A 侧车监听北向 SSE** | **零侵入** | success/error/execution_time/工具事件/待办/中断 | ★ **先落地（第 1 步）** |
| **P-B 加一个 `ObservabilityRail`** | 低（新增文件 + 1 行注册） | + 模型调用/Token/异常/迭代/工具 args&result | ★ **主力方案（第 2 步）** |
| P-C 把 `agent-core-java` 从 `aa630253` 升到 `develop` | 高（跨 219 提交 + 目录重构） | + 官方 `tracerotel` 导出层 | ⚠️ **不建议先做；单独立项（第 3 步，可选）** |

**`ObservabilityRail` 设计：10 钩子 → 我方指标族**（`AgentCallbackEvent` 枚举，与 Python `openjiuwen/core/single_agent/rail/base.py` 对齐）

| 钩子 | 触发点 | 我方 span / 指标 | 族 |
|---|---|---|---|
| `beforeInvoke` / `afterInvoke` | `agent.invoke()` 前后 | **顶层 span**（关联 `conversation_id`） | AGT / REL |
| `beforeTaskIteration` / `afterTaskIteration` | 外层任务循环每次迭代 | 迭代数 span；对照 `maxIterations`（运行值 **10**） | **RUN**（迭代超限） |
| `beforeModelCall` / `afterModelCall` | LLM 请求前后 | 模型 span：模型名、Token 用量、时延（**TTFT 需自测**） | QLT / RUN（Token 成本） |
| `onModelException` | LLM 异常 | 模型异常计数（按异常类型分类，**优于北向的单一错误码**） | REL |
| `beforeToolCall` / `afterToolCall` | 工具执行前后 | 工具 span：`plugin`(=工具名)、`args`、`result` | **BUS** / RUN（工具成功率） |
| `onToolException` | 工具异常 | 工具异常计数 | REL |

**优先级设计（与工行版不冲突）**：`ObservabilityRail`（我方）设 **10**（低于默认 50）⇒ **必须最后执行**，保证读到的是其它 Rail 已改写后的 ctx（例如 `ExecutionLimitRail` 的 `requestForceFinish`）；`ExecutionLimitRail` = 40（既有）；中断类 Rail = 默认。
> ⚠️ **`AgentRail.getPriority()` 注释："a higher value runs before lower-priority callbacks" ⇒ 优先级越大越先跑。我方设 10 即"最后跑"。这条必须写进实现注释，否则会把"最后跑"写成 100。**

**必须避开的三个坑**：① **在 Tool 层埋点会漏交易** ⇒ 埋点必须在 Rail（`D-54`）；② **Rail 里抛异常可能中断业务** ⇒ 观测逻辑全部 `try/catch` 吞掉，gRPC/HTTP 导出失败不得上抛（同 `D-32` P-2）；③ **拿不到调用方上下文** ⇒ 走 A2A 出站传播必须实现 `capture()`（P-1）；Rail 侧用 `ctx.getSession().getSessionId()` 与 `conversation_id` 关联。

**审计与治理的落点（对齐我方 GOV 族）**

| 审计对象 | 工行版落点 | 我方接法 |
|---|---|---|
| 交易类（转账/查余额） | **Rail**（工具函数为空壳） | `afterToolCall` 抓 `data` + 记 `plugin` + 会话键 |
| 外部服务调用 | `ExternalAuditPolicy`（L-e，**仅布尔开关**） | 需我方补结构；**不要误认为它已是完整审计** |
| HITL / 人工确认 | `interrupt_start` + `InterruptResolver` 三态 | 直接派生 GOV 指标 |
| 限额触发 | `execution_limit_exceeded`（ForceFinish） | 直接派生 RUN/GOV 指标 |
| 用户主动终止 | `terminate` + `terminationKeywords` 命中 | 派生 GOV 指标 |
| 凭据/配置卫生 | ❌ 无（且自身有 P0 问题） | **我方门禁自建**（§5.8） |

**需要新增的三类映射条目**（未发现需新增机制，`alias_groups`/`write_as`/`rename_canonical_to`/`redaction.governed_io_keys` 四类够用）：M-a 北向 `success`/`error`/`execution_time` → `RUN-*` · M-b 工具名 `plugin` → 业务语义（`transfer`/`query_balance`/`call_mcp`/`call_versatile`）→ `BUS-*` · M-c `interrupt_start`/`terminate`/`retry`/`resume`/`execution_limit_exceeded` → `GOV-*`。
> ⚠️ **纪律：三条都必须先登记目录 ID 再引用；未登记即引用会导致 profile 启动失败**（沿用 `59 §4.1` 的 `TBD__*` 占位机制）。**不得用 `59` 已作废的三条映射（`00` R-10）来套用。**

**会话/租户键归一（`D-01`/`D-02`：本轮实测到 **≥7 套**）**

| # | 键名 | 来源 | 备注 |
|---|---|---|---|
| 1 | `openjiuwen.session.id` | L-a Python 内核 | 点分 |
| 2 | `openjiuwen.session_id` | L-d Java 内核 | 下划线 |
| 3 | `session.id` | L-f Java 中间件 | 裸名 |
| 4 | **`conversation_id`** | **L-e / 工行版北向 SSE** | ★ **HTTP 边界、非 span 属性 ⇒ 归一时点必须在 ingest 入口** |
| 5 | **`session_id`**（Redis key `a2a:task:{task_id}` / `Constants.sessionRequestKey`） | 工行版内部 | ★ |
| 6 | **`X-User-ID` / `X-Space-ID` / `X-Tenant-ID`**（Header） | L-e 安全层 | ★ **Header 非空时覆盖 body** |
| 7 | `contextId`（A2A Task） | `RedisTaskStore.TaskInfo` | ★ |

**可施工的归一规则**：
```
用户/租户：  X-User-ID / X-Space-ID / X-Tenant-ID（Header 优先，覆盖 body）
业务会话：  conversation_id（北向） ←→ session_id（内部） ←→ openjiuwen.session_id / .session.id ←→ session.id
任务/上下文：task_id（a2a:task:） + contextId
```
> **判定纪律：同一 trace 上出现多套键时必须显式归一，且"归一到哪一套"必须由 profile 的 `alias_groups` 决定，不得在代码里写死。**

### 5.5 代次定性：`jiuwenclaw`（旧一代） vs `jiuwenswarm`（新一代）

> **★ 这是理解一切分支差异的钥匙，也是本轮唯一"方向被推翻"的结论。以 `00` R-20 为准。**

**改名事实**（`dev-stable` 根 `README.md:63` 逐字）：*"**2026-05-18**: `v0.2.0` released — **JiuwenClaw 正式升级为 JiuwenSwarm**，desktop app with auto-update…"*

**代次裁定（方向已更正，勿再写反）**

| | 旧一代 | 新一代 |
|---|---|---|
| 包名 / 代表分支 | **`jiuwenclaw`**：`main`（`ce25a7b61`）、`enterprise-0.1.0.beta06_v2`（`668d6f169`）、`dev/enterprise_kub`（`ea98feca2`，08-28）、`enterprise_dev`（`1184bc3b2`，09-18） | **`jiuwenswarm`**：**`dev-stable`**（远端 `c5f803122`，09-24；本地曾 `f38d72ba1`） |
| `pyproject.toml` 版本（**唯一硬判据**） | **0.1.5（main）/ 0.1.10（beta06_v2、enterprise_dev）** | **0.2.3** |
| 结论 | **`jiuwenclaw` 是旧一代产品名（改名前），`dev/enterprise_kub` 是改名前的另一条代码库**，不是"企业新线"、不是"比 dev-stable 更新" | `dev-stable` 是新一代主干 |

**⚠️ 三个必须同时写下的限定（否则会重犯本轮的错）**：
1. **包名断层不可单独作判据** —— 两代都留着 `jiuwenclaw` 痕迹：`dev-stable` 的默认服务名至今仍是 `"jiuwenclaw"`（`jiuwenswarm/telemetry/config.py:298` 本轮实测），指标族名也全是 `jiuwenclaw.*`（§2.5 B2 的 21 条即证）。**只有 `pyproject.toml` 版本号算硬证据。**
2. **不得用 `merge-base` 论证"无共同祖先"** —— 本仓是浅克隆，`merge-base` 必 `rc=1`（§0.2 误证示例）。
3. **"两条代码库而非新旧版本"这一定性保留** —— 依据换成：版本号断层 + 改名自述 + 独有文件 **3,231（`dev-stable`）/ 984（`enterprise_kub`）** + `git diff --stat` 4708 files changed / +306,795 −979,346（**该 diff 无"版本演进"语义**，只作"两库差异规模"的量化）。

**观测台的事实与定位结论（`00` R-17 / R-17b / R-20 / `64 §8.2` / `66 §3.3`）**

| 主张 | 裁定 | 证据 |
|---|---|---|
| "对方前台 = 只查 Loki 的审计日志台，无后端、无指标无瀑布" | 🚫 **必须加"哪条线哪个仓"限定**：对 `agent-runtime@develop` 的 `applications/observability/web` 成立（`TAB_ORDER:['auditLog']`，仅 `AuditLogTab`+`PlaceholderTab`）；**不能推广为"对方全线没有观测后端"** | `62 C-3`(62:748)、`00` R-17 |
| "企业线有观测后端 ⇒ 对方已自建链路/指标存储" | ❌ **后端只自存 1 张表 `audit_rules`**（`observability/src/jiuwenclaw_observability/schema.py:1-13` 自述 "Single source of truth for the audit_rules table schema + default rules"，经 `openjiuwen_runtime.foundation.db.table_def` 建表，**MySQL/PostgreSQL 双引擎**），其余全是**转发**：`server.py` 的 `relay_loki`/`relay_tempo`/`relay_observability`（`httpx` 反代）⇒ **对方没有自己的 trace/metric 存储与治理层**；真实重叠面只在**前端展示**（Trace 列表/详情、Token 用量、审计规则页），**不在数据面** | `00` R-17b、`64 §8.1`(64:227) |
| **"该观测台代表对方产品未来的能力，我方要按重叠面重估定位"** | ❌ **方向反了且样本选错**：`observability/`（47 文件）与 `audit/detectors/` **只活在 `dev/enterprise_kub` 一条分支** —— 同线的 `main`、`enterprise-0.1.0.beta06_v2`、以及**后继企业主干 `enterprise_dev`（`1184bc3b2`）本轮实测 obs=0、det=0** ⇒ **该观测台从未合入企业主干，不能当"对方产品能力"对标** | `00` R-20、`64 §9` M-4(64:255)、`66 §3.3`(66:355-372) |
| **⇒ 我方定位不改** | **差异化仍在存储 / 准入 / 治理 / 台账面；展示面连"重叠"都不成立**（对方主干无 trace 存储、无指标全景、无会话回放）。对外口径统一写：**"我们做存储+治理+准入，展示面与其重叠、需说明差异化"**（严格说连重叠也只在该单分支成立） | `00` R-20 ③、`64 §8.3` Q-26 |
| 前端页数口径 | **4 个实页 + 1 个未挂载的 `PlaceholderTab`**（`64` 初稿说的"5 Tab"含占位 ⇒ 以本条为准） | `00` R-20 ③、`64 §9` M-3(64:254) |

**`jiuwenswarm` 108 分支全景（本地只 fetch 了 2 个）→ 按可观测相关性筛出 10 个候选（`66 §1.2`:111-124）**

| 分支 | sha | 最新提交 | 性质 |
|---|---|---|---|
| `develop` | `52abe68d` | **2026-09-25 16:29** | 最前沿开发线（[mirror] 提交） |
| **`dev-stable`** | **`c5f80312`** | **2026-09-24 19:17** | **主干稳定线** ✅ 选型采用 |
| `agent_os` | `0b03ec25` | 09-24 15:02 | AgentOS 方向 |
| `dev-stable-26.8.5` | `566dd078` | 09-24 09:34 | 版本线 |
| `dev-stable-ee` | `46cb576b` | 09-23 17:31 | 企业版线（commit 含 `skip-unknown-rail-ee`） |
| `dev-stable-trace` | `757a6822` | 09-18 15:53 | **trace 专项**（`feature/trace-ui-toggle-…`） |
| `enterprise_dev` | `1184bc3b` | 09-18 10:26 | **企业版后续线（审计栈已消失，§5.7）** |
| **`dev/enterprise_kub`** | **`ea98feca`** | **2026-08-28 15:00** | **改名前的旧代码库（已 4 周未动）** |
| `dev-stable0902` | `5baec394` | 09-03 14:43 | 历史快照 |
| `dev_swarmflow` | `a2263f28` | 06-10 10:49 | 实验线（已 3 个月未动） |

### 5.6 双线目录级与可观测逐层对比（`66 §3.1~§3.6` + `64 §8.1`）

**基本盘**

| | `dev-stable`（A，新一代） | `dev/enterprise_kub`（B，旧一代） |
|---|---|---|
| sha / 提交时间 | `f38d72ba`(09-21 10:53) → **远端 `c5f80312`(09-24 19:17)** | `ea98feca`（**本地=远端一致**），08-28 15:00 |
| 作者 / 主题 | `renquanjia` → `zhangxiangyu52`；`!6750 merge kv_cache_0815 into dev-stable` → `fix: 加固 MCP 工具列表刷新并满足静态检查` | `programmegirl`；`!5541 merge kub into dev/enterprise_kub` |
| **跟踪文件** | **4091** | **1614** |
| Python 包 | **`jiuwenswarm/`（2253）** | **`jiuwenclaw/`（799）** |
| package 仓 | `packages/`（79） | `packages/`（263） |
| 遥测侧脱敏关键词 | 3 个文件命中（`config.py`/`enrichment/callbacks.py`/`runtime.py`） | telemetry 内 **0 命中**（PII 走 detector 路径） |
| 独立观测应用 | **无** | **有（仅本分支）**：`observability/` 47 文件 |
| 前端 Tab | （`agent-runtime@develop` 侧）1 个 `AuditLogTab` | **`Trace`/`TokenUsage`/`AuditLog`/`AuditRules` + `Placeholder`**（4 实页 + 1 占位） |

**独有文件规模与可观测目录对照**

| 方向 | 文件数 | 顶层分布 |
|---|---|---|
| 仅 `dev/enterprise_kub` 有 | **984** | `jiuwenclaw` 546 / `packages` 247 / `tests` 56 / **`observability` 47** / `deploy` 36 / `docs` 28 |
| 仅 `dev-stable` 有 | **3231** | `jiuwenswarm` 1825 / `tests` 556 / `.doc_project_maintainer` 441 / `docs` 225 / `packages` 67 / `deploy` 55 |

| 路径前缀 | `dev-stable` | `dev/enterprise_kub` | `enterprise_dev` | `agent_os` | `develop` |
|---|---|---|---|---|---|
| **`observability/`** | **0** | **47** | **0** | 0 | 0 |
| **`jiuwenclaw/`** | 0 | **799** | 923 | 0 | 0 |
| **`jiuwenswarm/telemetry/`** | **19** | 0 | 0 | 0 | 0 |
| `deploy/observability/` | **4** | 0 | 0 | **4** | **4** |
| `deploy/templates/` | 0 | **22** | 0 | 0 | 0 |
| `jiuwenclaw/telemetry/audit/` | 0 | **9** | 0 | 0 | 0 |
| `jiuwenclaw/infrastructure/log_masking/` | 0 | **4** | 0 | 0 | 0 |
| `jiuwenbox/` | 93 | 63 | 73 | 97 | 85 |
| `packages/` | 79 | 263 | 6 | 6 | 6 |

**★ 审计/脱敏/Rail 关键件在 7 条分支上的落点（`66 §3.3`:355-369）**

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
| `observability/…/server.py` | − | **✔** | − | − | − | − |
| `deploy/observability/otel-collector-config.yaml` | **✔** | − | − | − | **✔** | **✔** |
| `deploy/observability/upload_traces_to_langfuse.py` | **✔** | − | − | − | **✔** | **✔** |

⇒ **这套"审计 detector + 脱敏 + 独立可观测模块"只活在 `dev/enterprise_kub` 一个分支上**；其后继线 `enterprise_dev`（09-18）**已把它砍掉**（只剩 `llm_io_trace.py` + 文档）。可观测族关键字命中：`dev/enterprise_kub` **104 个（77 代码）** vs `enterprise_dev` **34 个（32 代码）**。**这条产品线在 08-28 之后没有继续演进（至少在公开仓里没有）—— 选型时必须知道的事实。**

**`dev-stable` 系四线对照（`66 附录 C`）**

| 分支 | 跟踪文件 | `jiuwenswarm/telemetry` | `jiuwenswarm/agents/harness` | `jiuwenswarm/gateway` | `observability/` | `jiuwenclaw/` |
|---|---|---|---|---|---|---|
| **`dev-stable`** | **4091** | **19** | **348** | **239** | 0 | 0 |
| `dev-stable-trace` | 3915 | 17 | 313 | 227 | 0 | 0 |
| `dev-stable-ee` | 3806 | 17 | 316 | 227 | 0 | 0 |
| `dev-stable-26.8.5` | 3670 | 17 | 302 | 219 | 0 | 0 |

⇒ `dev-stable` 是**最完整**的主干（其余三条相对它各只有 46~48 个独有文件，而 `dev-stable` 独有 223~467 个）；三条对照分支的独有文件集中在 `jiuwenswarm/server/runtime/skill_turbo/skill_codes/ppt/`（PPT 生成技能）与 `tests/`，**与可观测无关**；**四条 dev-stable 系分支全部不含 `observability/` 与 `jiuwenclaw/`** ⇒ 再次确认该模块只在 `enterprise_kub` 线上。

### 5.7 部署栈、观测台与迁移进度（`66 §3.5~§3.7`）

**（1）`dev-stable`：OTel Collector → Langfuse + Prometheus + JSONL 证据**（`deploy/observability/otel-collector-config.yaml`，70 行实测）
```yaml
processors:
  memory_limiter: {check_interval: 2s, limit_mib: 1024, spike_limit_mib: 256}
  batch: {timeout: 5s, send_batch_size: 1024, send_batch_max_size: 2048}
  transform/limit_strings:                 # ★ 任何字符串属性截断到 16 KiB，防超大 prompt OOM
    trace_statements:
      - context: span
        statements: [truncate_all(attributes, 16384)]
exporters:
  otlphttp/langfuse: {endpoint: "http://langfuse-web:3000/api/public/otel"}
  file/traces:  {path: /var/lib/otel/evidence/traces.jsonl,  format: json}   # ★ 机器可读证据
  file/metrics: {path: /var/lib/otel/evidence/metrics.jsonl, format: json}
  prometheus:   {endpoint: 0.0.0.0:9464}
service:
  pipelines:
    traces:  {receivers: [otlp], processors: [memory_limiter, batch, transform/limit_strings],
              exporters: [otlphttp/langfuse, file/traces, debug]}
    metrics: {receivers: [otlp], processors: [memory_limiter, batch],
              exporters: [prometheus, file/metrics, debug]}
```
**三个值得借鉴的设计**：① `transform/limit_strings` 属性级 **16 KiB 截断** —— 与我方"投影字段截断须 `substring(0, MAX - ELLIPSIS.length())`"同一思路；② **`file/*.jsonl` 落盘作为"机器可读证据"**，注释写明供 `scripts/e2e_telemetry_trace.py` 消费 ⇒ **把"可验证性"做进链路**（与我方"客户端指标不能靠服务端埋点验（RUN-001）"同源，但**他们做得更彻底**）；③ 日志走 `debug` exporter 且注释注明"生产稳定后移除" ⇒ **有明确的调试出口清理纪律**。
> ⚠️ **该文件第 43 行有硬编码 Basic Auth（`D-28`，原 `66` F-15）**：`Authorization: "Basic cGstbGYtaml1d2VuOnNrLWxmLWppdXdlbg=="` ⇒ base64 解码为 `pk-lf-jiuwen:sk-lf-jiuwen`。**定性**：这是 Langfuse 的 public/secret key 组合（`pk-lf-`/`sk-lf-` 前缀），值本身是 demo 占位（`jiuwen` = 产品名），**不是真实生产密钥**；但**把凭据硬编码进入库配置文件这个形态本身违反配置卫生** ⇒ 应计入门禁 S-1 的变体："**硬编码 Basic Auth / 密钥串，即使疑似占位**"。建议新增断言：`git grep -nE 'Authorization:\s*"?(Basic|Bearer)\s+[A-Za-z0-9+/=]{12,}'` 命中即告警。

**（2）`dev/enterprise_kub`：OTel Collector → Tempo + Prometheus + Loki（标准 Grafana LGT 栈）**（`deploy/templates/otel.template.yaml`，152 行，**K8s DaemonSet**）
```yaml
receivers:
  otlp: {protocols: {grpc: {endpoint: 0.0.0.0:4317}, http: {endpoint: 0.0.0.0:4318}}}
processors:
  memory_limiter: {check_interval: 1s, limit_percentage: 80, spike_limit_percentage: 20}
  batch:
  filter/ownmetrics:      # ★ 排除 collector 自身指标（service.name = otelcol-contrib）
  filter/drop-session:    # ★★ 正则排除 jiuwenclaw\.session\..* 指标
    metrics: {exclude: {match_type: regexp, metric_names: ["jiuwenclaw\\.session\\..*"]}}
exporters:
  debug: {verbosity: detailed}          # 【临时调试】
  prometheus: {endpoint: 0.0.0.0:8889, resource_to_telemetry_conversion: {enabled: true}}
  otlp/tempo:    {endpoint: "tempo:4317", tls: {insecure: true}}
  otlphttp/loki: {endpoint: "<<LOKI_URL>>/otlp"}
service:
  pipelines:
    traces:  {processors: [memory_limiter, batch],            exporters: [debug, otlp/tempo]}
    metrics: {processors: [memory_limiter, filter/ownmetrics, filter/drop-session, batch],
                                                              exporters: [debug, prometheus]}
    logs:    {processors: [memory_limiter, batch],            exporters: [debug, otlphttp/loki]}
```
**四个值得注意的点**：① **三路 pipeline 全配齐**（标准 LGT 栈）——注意这与 `62 C-4` 的"EE 栈只有 logs 进前台"**是两个不同发行物**（`agent-runtime@develop` 的 `deploy/jiuwenswarm-ee/` 24 模板 vs `jiuwenswarm@enterprise_kub` 的 `deploy/templates/` 22 模板），**引用"EE Collector 缺管道"时必须指明是哪一个**（⇒ `D-33` 的表述限定）；② **★ `filter/drop-session` 按正则丢弃 `jiuwenclaw.session.*` 指标 ⇒ 已有"指标白名单/黑名单"治理机制**，与我方"96 条目录 + 注册"同构（我方用目录注册，他们用 Collector 过滤）——**注意它丢的正是我方 §6.6 P5 想吸收的那批会话指标**；③ `resource_to_telemetry_conversion.enabled: true`（resource attrs 转指标标签）；④ **DaemonSet + `internalTrafficPolicy: Local`** ⇒ 采集走节点本地，避免跨节点流量。

**（3）平台侧 `observability/`（47 文件）实测**：`server.py`（250 行）= **三条反代**（`/observability/*`→Prometheus、`/tempo/*`→Tempo、`/loki/*`→Loki；默认 `http://prometheus.default:9090` / `http://tempo.default:3100` / `http://loki.default:3100/loki`；端口 `OBSERVABILITY_PORT` 默认 **5274**）+ **审计规则 CRUD API**：`GET /api/audit/rules`（按 detector 过滤，limit 500）· `POST`（字段 `detector`/`rule_name`/`category`/`pattern`/`severity`/`action`/`enabled`/`description`）· `PUT /{rule_id}` · `DELETE /{rule_id}` · **`GET /api/audit/rules/export`**（注释逐字："Export rules as JSON (**for agentserver to load on startup**)"）。
```
UI(AuditRulesTab) ←CRUD→ observability DB(audit_rules 表)
                                └── /api/audit/rules/export ──→ agentserver 启动时加载
```
> **★ 这是对我方产品最有参考价值的单点**：它把**审计规则做成"中心化管理 + 应用启动时拉取生效"**。对照我方：**GOV 族 16 条目前只有"设计口径"，没有规则 CRUD + 热加载通道** —— 可直接补的缺口（行动项 `BK-07`）。
> 规则字段语义：`detector`（如 `pii_scanner`/`safety_filter`/`tool_risk`）/`rule_name`/`category`/**`pattern`（正则或模式）**/**`severity`（默认 `medium`）**/**`action`（默认 `log`）**/`enabled`/`description` ⇒ 与我方指标注册（`instrumentDescription` 96 条、`validate`/`publish` 工作流）**形态高度相似，可互为验证**。
> 前端 4 页行数：`TraceTab.tsx` **893** · `TokenUsageTab.tsx` **570** · `AuditRulesTab.tsx` **299** · `AuditLogTab.tsx`/`PlaceholderTab.tsx` — · `services/api.ts` **430** ⇒ **功能页划分（Trace / Token 用量 / 审计日志 / 审计规则）与我方大屏主卡族高度对应**（REL/trace、USG/token、GOV/audit）。**仅导出未细读（BQ-25）**。

**（4）迁移进度表（哪些已迁、哪些没迁 —— 决策关键，`66 §3.7`）**
`dev-stable` 的 `jiuwenswarm/telemetry/audit.py`（**240 行**）docstring 逐字：「行为审计（UA/EVT）——gateway / agentserver 统一打点入口。字段语义映射、session 注册表、OTLP emit **全部在 foundation 审计 SDK**（以别名 `audit` 引用…）；本模块**只做 jiuwenswarm 接线**：`audit_claw_log`（唯一打点入口，SUBMDL 区分来源，**永不抛异常**）/ `bind_audit_routing` / `install_audit_middleware`；**个人版：打点入口 no-op（`is_enterprise` 门控）**；异常只记 warning，不影响业务。」

| 能力 | 旧（`dev/enterprise_kub`） | 新（`dev-stable` + `agent-runtime`） | 状态 |
|---|---|---|---|
| 审计 emit | `jiuwenclaw/telemetry/audit/logger.py` | `foundation/audit/emitter.py` + `audit_v2/emitter.py`（**两代**） | **✅ 已迁（SDK 化，走 OTel LogRecord）** |
| 审计接入 | 应用内直接实现 | `jiuwenswarm/telemetry/audit.py`（**接线层**，`is_enterprise()` 门控） | **✅ 已迁（分层）** |
| 日志脱敏 | `jiuwenclaw/infrastructure/log_masking/`（engine/filter/probes） | `agent-runtime/.../log_masking_rule.py`（**manager 配置项**） | **✅ 已迁（配置化）** |
| LLM IO 追踪 | `agentserver/llm_io_trace.py` | 由 `jiuwenswarm/telemetry/enrichment/` 承担 | **⊘ 形态改变** |
| **审计 detector 体系** | `audit/detectors/`（pii_scanner/safety_filter/tool_risk + base） | **`dev-stable` 中零命中** | **❌ 未见迁移** |
| **审计规则 CRUD + 热加载** | `observability/` 的 `/api/audit/rules` + `/export` | **未见** | **❌ 未见迁移** |
| **可观测 Web UI（4 页）** | `observability/web/`（React） | **未见**（改用 Langfuse 自带 UI） | **❌ 未迁（外购替代）** |
| **Tempo/Prometheus/Loki 部署栈** | `deploy/templates/`（22 个 K8s 模板） | 改用 `deploy/observability/`（**Langfuse 栈**） | **⊘ 路线更换** |

> **这个缺口对我方是明确的机会**：我方 **GOV 族 16 条 + 脱敏档④ + 审计规则**，正好对应"未迁移"的三项。
> ⚠️ **但必须与 §5.5 的代次结论一起读**：这些"未迁移"能力属于**旧一代的单分支交付线**，因此它们的价值是**"可对标 / 可借鉴 / 可作为我方差异化卖点"**，**不是**"对方产品未来能力"。

**（5）选型结论：「用 `dev-stable`」成立，且是唯一正确的主干选择 —— 附三条限定**

依据：① 产品改名已定（`v0.2.0`，2026-05-18）⇒ `jiuwenclaw` 是历史包名，`dev/enterprise_kub` 停在改名前的 `ea98feca`；② **活跃度悬殊**（`dev-stable` 09-24 / `develop` 09-25 vs `enterprise_kub` **08-28 停更**，且后继线 `enterprise_dev` 09-18 已砍掉审计栈）；③ **架构方向正确**（审计已 SDK 化 `audit`+`audit_v2`、脱敏已配置化 `log_masking_rule.py` —— 都比旧版"应用内自建"更适合我方对接：**我方只需对接一个 SDK，而不是改它的应用代码**）；④ 我方既有取证全部基于 `dev-stable`，切换成本最低。

| # | 限定 | 必须做的动作 |
|---|---|---|
| **限-1** | **本地副本已过期**（`f38d72ba` → 落后 2,887 提交） | 先对齐：`git fetch --depth=1 origin dev-stable` + `git checkout dev-stable && git pull --ff-only`（目标 HEAD = `c5f80312`，09-24 19:17）⇒ 对齐后须**复核 `62`/`63`/`66` 中所有 `dev-stable` 行号引用**（跟踪文件数已 3861 → **4091**） |
| **限-2** | 切换会丢掉**审计 detector 体系 + 可观测 UI + 部署栈** | 若需要这三项，必须另存 `dev/enterprise_kub` 快照：`git worktree add D:\GitHub\_jiuwenswarm-entkub ea98feca`（理由：它的 detector 体系 + 4 页 UI 是七仓中唯一对标物） |
| **限-3** | **浅克隆 ⇒ 分支维度不可核** | 若需下"某仓有/没有某分支"结论，先 `git fetch --unshallow` |

**对我方平台的战略含义（`66 §4.3`）**

| 发现 | 对我方的意义 |
|---|---|
| 旧线有完整 detector 体系（PII / 安全过滤 / 工具风险），新线未迁 | 我方 GOV 16 条 + 档④正好补缺 ⇒ **可对标、可贡献、可作"银行版差异化"卖点** |
| 旧线把审计规则做成中心化 CRUD + 应用启动拉取 | 我方 GOV 目前只有设计口径，**缺规则 CRUD 与热加载通道** ⇒ 直接可补 |
| `dev-stable` 用 **Langfuse** 做后端（SaaS 形态） | 银行信创环境下**外部 SaaS 后端合规需评估** ⇒ 我方自研 `metric_fact` + `MetricQueryPort` **有独立价值** |
| 旧线用 Tempo/Prometheus/Loki 标准栈 | 与我方"自研存储 + 查询端口"路线不同，但**指标过滤（`filter/drop-session`）思路可直接借鉴** |
| `transform/limit_strings` 16 KiB + `file/*.jsonl` 证据落盘 | **与我方截断纪律、E2E 证据纪律同源**，可作"行业同类做法"引用 |

### 5.8 「敏感信息移除」系列分支 → 我方门禁输入（`65 §3`）

**五条分支的收敛状态**：`fix/remove-sensitive-info`(v1) / `-v2` / `-v3` 与 `fix/remove-jiuwen-sensitive-info`(v1) / `-v2` 是**两条并行的整改尝试**（同日 2026-08-12、同一提交标题），最终**只有 `jiuwen` 那条与 `main` 收敛**：

| 目标文件 `service/agent-service-demo/example/memory/application-jiuwen.yml` | `origin/main` | `fix/remove-sensitive-info-v3` | `fix/remove-jiuwen-sensitive-info-v2` |
|---|---|---|---|
| 状态 | ✅ 已干净 | ❌ **仍含** `user-id: ${JIUWEN_USER_ID:demo-user}` | ✅ 已干净 |

三者在该文件上的共同内容（说明 `endpoint`/`api-key` 已提前 env 化）：`openjiuwen.service.middleware.memory.provider: jiuwen` / `endpoint: ${JIUWEN_ENDPOINT:http://localhost:8516}` / **`encrypted-api-key: ${JIUWEN_API_KEY:}`（已 env 化、无默认值）** / `rerank: false`。**v1 → v2 的实际 diff = 仅 1 行删除：`- user-id: ${JIUWEN_USER_ID:demo-user}`**。

**三条可核实结论**：① 被清理的对象是"**默认用户标识 + 硬编码 IP + api key**"三类（提交信息自陈 `remove hardcoded IP and api key` + 实际 diff）；② 整改经历过**至少 3 轮**（v1→v2→v3）且出现两条并行分支反复；③ `fix/remove-sensitive-info-v2 → v3` **无差异**、v2 是 `Merge … into pr-152` ⇒ **v3 是一次"为了推 PR 而重建"的空分支**，典型"门禁反复拒绝后重推"痕迹。**⇒ 这不是"一次顺手清理"，而是被门禁/评审反复打回（`D-29` 的第一手证据）。**

**★ 但真正的严重问题不在 `agent-runtime-java` 主仓，在工行定制分支（`D-26`/`D-27`）**：

（a）**真实凭据已入库（P0）** —— `icbc_shanghai` 的**运行时配置**（非 `.example`）`a2a_service/src/main/resources/application.properties`（38 行）：
```properties
dpa.llm-provider=OpenAI
dpa.llm-api-base=https://api.deepseek.com
dpa.llm-api-key=sk-6e17……e567          # ← 明文真实 API Key（本文按 I-5 保持掩码，不复制明文）
dpa.llm-model-name=deepseek-chat
dpa.llm-verify-ssl=false               # ← 关闭证书校验
dpa.dpa-max-iterations=10
logging.level.com.openjiuwen=DEBUG     # ← 生产级调试日志
```
> ⚠️ **处置建议（须由主人决策，非本文可代劳）**：该 Key 已存在于 openJiuwen **公开仓库**的 `icbc_shanghai` 分支上，**应视为已泄漏** ⇒ 需走**凭据轮换 + 上报**流程（`Q-17`）。本文只做掩码记录。

（b）**真实内网 IP + 内部资源标识（P1）** —— `versatile_adapter/src/main/resources/application.properties`（14 行）：
```properties
versatile-adapter.versatile-url-template=http://100.100.xxx.xxx:31113/v1/mock_project_id/agents/fb723468-c8ca-424b-a95f-a3e74b37e090/conversations/{conversation_id}
```
⇒ 真实内网地址 `100.100.xxx.xxx:31113` + 真实内部 agent UUID。**这正是 `63` C-9（`sub_agent_url` 内网拓扑逃逸）在同一组织内的第二个实例 —— 且这次在"配置"里，不在遥测属性里 ⇒ C-9 应从"遥测属性问题"上修为"组织级配置卫生问题"（`D-08`/`D-27`）。**

（c）**部署模板同样硬编码（P1）** —— `config/deploy.properties.example:42`（76 行）：
```properties
LLM_API_BASE=http://113.xxx.xxx.xxx:8080/v1     # ← 未 env 化的真实 IP
LLM_MODEL_NAME=Qwen3.6-Plus
REDIS_HOST=REDIS_HOST_OR_IP                     # ← 这一个做对了（占位符）
```
⇒ **同一文件里既有正确做法也有错误做法 ⇒ 说明"不是没规范，而是无强制门禁"。**

**三仓横向对比（配置卫生）**

| 仓 | 配置类文件数 | 非回环 IPv4 | 硬编码凭据默认值 |
|---|---|---|---|
| `agent-runtime-java`（develop） | 55 | `10.10.x.x/12`（**在注释里**，`application-a2a-redis.example.yml:32-33`） | `your-api-key`/`placeholder`（**假值，合规**） |
| `agent-core-java` | 27 | **0** | **0** |
| `icbc_shanghai`（工行） | 6 | **`113.xxx.xxx.xxx` + `100.100.xxx.xxx`（真实）** | **真实 `sk-` Key（P0）** |

> **规律：越靠近"业务交付"的分支，配置卫生越差。** `agent-core-java` 干净是它作为"内核库"的属性；一旦进到"交付运行包"，`localhost`→真实 IP、`${ENV:}`→明文 Key 的退化就发生了。

**★ 向我方 G-SEC / G-SCAN 门新增 4 条扫描项（样本全部来自本轮真实发现，非假想）**

| # | 扫描项 | 判定 | 真实样本 |
|---|---|---|---|
| **S-1** | 非 `.example` 的**运行时配置**文件里出现明文凭据 | **硬失败** | `a2a_service/src/main/resources/application.properties` 的 `dpa.llm-api-key=sk-…`（+ `llm-verify-ssl=false`） |
| **S-2** | 配置/模板中出现非回环 IPv4 | **硬失败**（白名单注释除外） | `LLM_API_BASE=http://113.xxx.xxx.xxx:8080/v1`；`versatile-url-template=http://100.100.xxx.xxx:31113/…` |
| **S-3** | 配置中出现内部资源 UUID / `project_id` / `agent_id` 真实值 | 硬失败 | `agents/fb723468-…-e090`；`mock_project_id` |
| **S-4** | **占位符宽严不一致**：同一文件内既有 `${ENV:}` 又有裸值 | 警告 + 人工复核 | `deploy.properties.example` 同时含 `REDIS_HOST_OR_IP` 与 `113.xxx.xxx.xxx` |
| **S-5**（`66` 补充） | 硬编码 Basic/Bearer 串（即使疑似占位） | 告警 | `Authorization: "Basic cGstbGYt…" `（`dev-stable` collector 第 43 行） |

> **S-4/S-5 的方法论价值**：它们捕捉的**不是"有没有规范"，而是"规范被执行得是否一致"**；**判"对方有没有配置卫生"不能抽单行看，必须做"同文件内合规/违规并存"检测** —— 只看单行会全部通过，看整文件才能发现，信噪比高于"有没有违规"。是否正式并门 ⇒ `Q-24`（`65` 建议先做 S-1/S-2 硬失败、S-3/S-4 警告观察一轮）。

**本轮安全处置留痕（必须保留）**：`65` 把工行分支配置里的真实 IP 抄进了设计文档（**3 个地址共 10 处**：公网段、`100.100.x` 服务地址、内网段）⇒ 因**本仓将来要 push 到 GitCode/GitHub，属外泄面**，已就地掩码（保留端口与分析文字，只遮地址本体），并复扫 `sk-` 形态 Key 在 docs 内为 **0 处明文**（`65` 作者已处理）。复扫命令：`grep -oE '([0-9]{1,3}\.){3}[0-9]{1,3}'`（`64 §7` ST-12、`64 §9` M-12）。

## 6. 双方结合路径 P1~P6

> 主体吸收 `62 §3.1`（定位差异）与 `62 §4`（P1~P6 + 四张配套表）。**本文只保留一份叙述**：`49`/`51`/`52`/`59` 中与本节重复处，以 `62 §3.3`/`§3.5` 优先（`00 §1` 已登记该优先序）。

### 6.1 定位与总原则：三层分工，各自不越界

| | openJiuwen 侧 | 我方平台 |
|---|---|---|
| **角色** | **数据生产方**（造 span / 发指标 / 打审计） | **数据消费方 + 治理方 + 呈现方** |
| 入口 | 无 | `POST /v1/{traces,metrics,logs}` |
| 依赖 | 需自己装 OTel SDK（Java 侧另装一套） | **后端 pom 零 OTel/Micrometer/gRPC 依赖**，只吃 OTLP 报文 |
| 真值 | 无（span 即真值） | `metric_fact` + 96 条目录 + `MetricQueryPort` 唯一查询口 |
| 合规 | 默认不脱敏、不删键（`redact_*=false`；Java 侧装配层显式关掉哈希） | 档④ PII 值级脱敏 + `IngestMaskingPolicy` 双层 |

> **一句话**：**两者不是竞争关系，是"生产者 / 治理者"关系。** 所以"差异"要拆成两类 —— 对方有而我方无的（生产侧能力，要接）、我方有而对方无的（治理侧能力，不能丢）；**真正要担心的只有第三类：双方都有、口径不一致的**（⇒ §7）。

```
┌───────────────────────────────────────────────────────────────────┐
│ 第 1 层 · 造数（openJiuwen 的活，我方不碰）                        │
│   L-a / L-d：span、轨迹事件、provider 生命周期                     │
│   L-c / L-f：metrics(21) / logs / 会话遥测 / 富化 / 审计           │
│   L-g：低码节点级 span（★ 走它自己的 DB，不走 OTel ⇒ 第二条通道）  │
└───────────────────────────────┬───────────────────────────────────┘
                                │ OTLP（/v1/traces|metrics|logs）＋ DB 增量读
┌───────────────────────────────▼───────────────────────────────────┐
│ 第 2 层 · 治理（我方的活，落在【报文进入前 + 进入后】两处）        │
│   入口前：TelemetryProviderExtension 注入（进程内，能触达 events） │
│   入口后：otel-collector 语句（跨系统统一）+ 后端 IngestMaskingPolicy│
│   台账：semantic-mapping profile + UNMAPPED 台账                   │
└───────────────────────────────┬───────────────────────────────────┘
┌───────────────────────────────▼───────────────────────────────────┐
│ 第 3 层 · 真值与呈现（我方独有，对方无等价物）                     │
│   metric_fact + 96 条目录 + MetricQueryPort + 大屏/瀑布/Replay     │
└───────────────────────────────────────────────────────────────────┘
```

**判据（一句话记住）**：**凡是"每个系统都一样"的治理 → 放 collector（统一）；凡是"openJiuwen 特有键家族"的治理 → 放 extension（进程内）；凡是要"进指标目录 / 进对账"的 → 必须以我方 ID 为准。**

### 6.2 P1 ·【最高价值】用 `TelemetryProviderExtension` 做进程内治理前置

| 项 | 内容 |
|---|---|
| 落点 | `jiuwenswarm` 扩展包（`49 §0.2` K7 的 `bank_obs` 扩展包同一载体）实现 `TelemetryProviderExtension.build_providers()` |
| 做什么 | 在返回的 `ProviderBundle` 中注入自定义 `SpanProcessor`：① 丢弃**档 B 整键**（`openjiuwen.stream.*` / `trajectory.payload` / `*_token_ids` / `logprobs`）② 对**档 A 键**做 PII 值级替换（**复用 `IngestMaskingPolicy` 的同一份规则，避免两套正则漂移**）③ 可选：exporter 直指我方 collector |
| **为何必须在这层** | `backend_projection.py` 文件头给出权威理由："SpanProcessor **不能**做这个：`on_end` 收到的 `ReadableSpan.attributes` 是**只读属性**" ⇒ 要改属性只能在 **exporter 层（或 `on_end` 之前的活体 span）**；而我方 collector 的 `transform` 语句**只作用于 `span.attributes` / `log.attributes` / datapoint attributes，对 `span.events` 无语句**（`config-demo.yaml:21-49` 实测）⇒ **事件通道的治理只能靠 extension 或后端** |
| 收益 | ① 补上 `span.events` 治理空白；② 一处生效（不用对我方 collector 维护 5 份同义键规则）；③ 对"流式碎片"用**整键丢弃**（正则做不到） |
| 代价 | 须与两套生命周期协调（`ProviderBundle.owns_*` 与 `demand.py` 引用计数必须一致），否则出现"一方 shutdown 后另一方仍在发"（`D-36`） |
| 红线 | **不改上游代码**（`51`/`52`"不改内核" + `00` R-4"内核不得出现框架专有常量"）；扩展包独立仓/独立目录，配置走我方 profile |
| 对齐 | `R-2`（`OTEL_REDACT_*` 保持 `False`）**不变** —— 我方自己做值级脱敏，不借对方的全有或全无开关 |
| **Java 侧对应** | Java 侧的等价注入点是 `SpanProcessor` 链（`OtelSdkFactory`），但须改一处（M-1）⇒ **`63` 与我方一致裁定：先走 M-3（治理全在 collector），M-1 留作"正文不得离开进程"类硬合规要求的出路**（`Q-13`、§3.2.1） |

### 6.3 P2 · 属性面分治：静态走 collector，动态走 rail

| 类别 | 例子 | 落点 | 理由 |
|---|---|---|---|
| 静态标识 | `deployment.environment.name`、`system_key` | **collector `insert`**（禁 `upsert`） | `R-7`/I-1：只补不覆，认不出落 `UNKNOWN` |
| 身份键（跨信号） | `session.id`/`session_id`/`user.id`/`user_id`/`trace.id`/`trace_id` | **仅 metrics 管线删**（现状 6 条） | 与 K5 一致；**注意 E-1 更正**：真值是 `session.id`（无前缀），我方清单已含该键 ✅ |
| `openjiuwen.*` 身份键 | `openjiuwen.session.id`/`.request.id`/`.run.id`/`.turn.id`/`.step.id` | 按同一策略覆盖（metrics 删、traces 留） | **新增**：我方现清单未含这 5 个键 |
| `jiuwenclaw.*` 身份键 | `jiuwenclaw.session.id`/`.user.id`/`.request.id`/`.claw.id`/`.channel.id` | 同上 | **新增**：我方现清单未含 |
| PII 值级 | 手机号 / 身份证 / 银行卡 / 密钥 | **collector `replace_pattern`（按"键 × 规则"展开）** | `R-3` 定案 + I-5 补的"同义键全覆盖" |
| 档 B 整键 | 见 §7.1 | **extension 进程内丢弃（首选）+ collector `delete_key`（兜底）** | 见 P1 |

> ⚠️ **`delete_key` 加在 metrics 管线的做法不要照搬到 traces** —— 我方瀑布图与 session replay 依赖 `session.id` 做关联，删了会打散会话。这正是"删与哈希分治"（K5）的适用范围，**别扩大**。

### 6.4 P3 · 吸收 `openjiuwen.*` 高价值键 → 新指标来源

| 键 | 内容 | 我方现状 | 建议 |
|---|---|---|---|
| `openjiuwen.gen_ai.usage.input_cost`/`.output_cost`/`.total_cost` | **成本（货币）** | **目录无成本维度**（96 条里"容量与成本"主题下只有 `RUN-017`） | **新登记**（建议族 `CST-`）—— openJiuwen **独有的直接可用真值**，我方 Spring AI 侧拿不到（`Q-06`） |
| `openjiuwen.gen_ai.response.tpot_ms` | 每输出 token 耗时 | 无（只有 TTFT `RUN-004`） | 新登记；与 RUN-004/RUN-005 构成"首 token / 每 token / 总时长"三级 |
| `openjiuwen.gen_ai.response.total_latency_ms` | 模型总延迟 | `RUN-005` 已有 | **不要新建**，与 RUN-005 对账后择一 |
| `…prompt_token_ids`/`…completion_token_ids`/`…logprobs` | token 序列 / 概率 | 无 | **档 B 丢弃**（可逆编码，泄漏风险 > 诊断价值，`D-10`） |
| `openjiuwen.trajectory.*`（20+ 键） | 轨迹身份与顺序 | 无 | **选择性吸收**：`event_kind`/`sequence`/`epoch` 进 trace 详情作**排序键**（解决"同毫秒事件顺序不确定"）；`payload` 档 B 丢弃 |
| `gen_ai.context.*` 六段 + `count_context_tokens` | 上下文构成分项（message / tool_definitions / skill） | 无 | 新登记"上下文构成"族；同时**补 `RUN-015`/`RUN-016` 的分母**（P5） |
| `openjiuwen.llm.ttft_ms`（**仅 Python 侧有，Java 侧未见**） | TTFT | `RUN-004` | 单位判定须与 `D-20` 同批（Java 的 `execution_time`、`elapsed_time` 亦须先定单位口径） |

### 6.5 P4 · 轨迹 v2 事件通道接入（含容量风险）

| 项 | 内容 |
|---|---|
| 接什么 | `emit_native_trajectory_event`（**事件即 span**）+ `record_native_trajectory_log_event`（`add_event`）**双通道** |
| 必须容忍 | **`schema_version` 双轨**（`"1"` 来自 `callback_handler`，`"2"` 来自 `trajectory_events`）⇒ 解析器不得硬编码单值（`D-16`） |
| ⚠️ 容量风险 | 事件做成独立 span ⇒ **span 数量显著上升**（每次压缩、每个窗口提交、每个 skill 事件都是一个 span）。撞我方两个已知约束：① `metric_fact` 列名/长度（**4096 列整包共用**矛盾，T0-5 未解）；② `openjiuwen.trajectory.payload` 单一属性装整段 JSON ⇒ 直接触发投影字段截断（**越限 = 400 永久失败进 DEAD**） |
| 处置 | ① 事件类 span **不整段入 `metric_fact`**，走 trace 详情的轻量序列（只存 `event_kind`/`sequence`/`epoch`/时间）；② `payload` **在入口前丢弃**（P1 档 B）；③ 上线前用 `scripts/seed-agent-traffic.py` 之类灌量**压测 span 峰值** |
| 收益 | 可获得**精确的上下文演进重放**（`base_window_id`/`delta`/`transition_kind`）⇒ session replay 的质变 |
| 待裁决 | 全量接入还是只接压缩/窗口两类 ⇒ `Q-07`（建议：先压测再定） |

### 6.6 P5 · 会话 stuck + 状态机 → 直接补我方两个"等源"指标

| 对方产出 | 我方目录 | 现状 | 结合动作 |
|---|---|---|---|
| `jiuwenclaw.session.state{transition}` + `.reason` | **USG-014 会话完成率** / **USG-015 会话中断率** | 两者 `source_signal = mbank_session_complete / mbank_session_start`，**分子缺源** | **用对方 counter 当分子**：`transition=completed`→USG-014；`transition=aborted`→USG-015。`.reason` 另可支撑"**会话异常归因**"（我方 session replay 现在缺） |
| `jiuwenclaw.session.stuck` / `.stuck_age_ms` | 无 | — | **新登记**（建议族 `REL-` 或 `AGT-`）：卡死会话数 + 卡死时长分布；阈值 `OTEL_SESSION_STUCK_THRESHOLD_MS` 默认 5min 可配 |
| `jiuwenclaw.session.active` | `RUN-017` Agent 运行并发数 | **语义不同**（session vs agent-run concurrency），且对方是 **observable_gauge（异步）**、我方是同步 GAUGE ⇒ 采集路径不同 | **待裁决 `Q-04`**：① 复用 RUN-017 加 `kind=session` 标签；② 新登记（`62` 建议 ②） |
| `jiuwenclaw.session.created.count` | 无 | — | 新登记（**不建议**用 USG-003 提问次数近似，语义不同） |
| USG-003 的"会话"口径 | — | — | `00 §4` 已有"24h 周期只对指标有效"的约束 ⇒ **会话类指标须显式 `from`/`to`** |

> ⚠️ **两条前置**：① 企业线 Collector 的 `filter/drop-session` **正是按正则丢 `jiuwenclaw.session.*`**（§5.7）⇒ 若接的是该发行物，**这批指标会被 Collector 静默丢掉**，须在 G-OTEL-1 闸门里显式检查（`D-33`）。② **未登记即引用会导致 profile 启动失败**（沿用 `59 §4.1` 的 `TBD__*` 机制）。

### 6.7 P6 · 审计 UA/EVT 对账（字段层已可开工；发行物形态仍未证）

| 项 | 内容 |
|---|---|
| 互补关系 | 对方给的是**事件流水**（"谁在什么时候做了什么、成功还是失败"）；我方 `GOV-001~016` 给的是**指标体系**（触发数/拦截率/漏放率/SLA 达标率）⇒ **二者不是重复** |
| 映射建议 | ① `SUBMDL=gateway` 的 `PROC=chat_send` UA → `REL-016` 的事件源；② `EVT` → `REL-010 周期故障次数` / `GOV-001 安全策略触发次数` 的事件源；③ `RSPCD != 0000` → 我方错误码维度（码表见 §2.6：`E001`~`E999` 七值）；④ `PROC=file_upload/download` → `GOV-005/006`（PII 泄漏/脱敏成功率）的事件级证据 |
| 挂点用法（可借鉴） | `install_audit_middleware` 的 `proc_map` / `exclude_prefixes` 模式：**高频轮询（`/api/v1/cron/jobs`）与页面批量拉取（`/api/v1/projects`）必须排除**，否则审计流被噪音淹没（我方大屏同样有轮询） |
| **阻塞状态（已更新）** | 原"字段字典不可见"**已解**（§2.6：`audit/constants.py` 全量、6 个 `SUBMDL`、15 个 CONTENT 字段、`RSPCD` 码表全部到手）⇒ **P6 从"阻塞"转为"字段层可开工"**。剩余阻塞：**BQ-02** `is_enterprise()` 门控 ⇒ 开源版 `audit_claw_log` = no-op，**需企业版发行物确认线上落库形态**（Loki 之外是否另有库） |
| 红线 | 不得把 UA/EVT 直接当指标塞进 96 条目录 —— **事件流水与指标目录是两种粒度**，混装会破坏 `metric_fact` 的指纹幂等（**I-6**） |
| 与我方 `system_key` 的接口 | 审计 HEADER 里已有 **`system_code`** ⇒ 主人已批复"`system_key` 不改名、**取值优先认上游 `system_code`**" ⇒ 落 `56 §A1` 的 `upstream_system_code` 列 + `§A2` 判定链第 2 步（**带未知编号不得回退猜**） |

### 6.8 我方独有、对方无等价物（保持不动 —— 这正是不迁的理由）

| # | 能力 | 对方 | 保持理由 |
|---|---|---|---|
| 1 | **96 条目录 + `metric_fact` 真值 + `MetricQueryPort` 唯一查询口** | 无（21 条硬编码在 `metrics.py`） | 跨框架统一口径的唯一载体 |
| 2 | **语义映射配置化 profile**（`openjiuwen-v1.yaml`） | 无（指标名硬编码） | `R-4` 定案；也是"跨行复制"的资产。★ **对方有同构物但面向不同**：`trace_profiles.yaml` 面向"LLM 轨迹展示"，我方 profile 面向"遥测准入与指标归集"（§3.2.5） |
| 3 | **准入台账 `UNMAPPED`** | 无（对方的 `exclude_prefixes` 是**无台账的静默丢弃**） | **I-2** |
| 4 | **档④ PII 值级脱敏（保留正文）** | 默认不脱敏；开则 hash（不可读）；Java 侧连 hash 都被关掉 | `R-1`；诊断能力 |
| 5 | **24h 周期窗口 + 静态记录二分** | 只有"事件时刻" | 大屏/报表口径 |
| 6 | **大屏 / 瀑布 / Session Replay 三层 UI** | 仅 Langfuse 投影（且需外挂 Langfuse）；旧线 4 页 UI 未合主干 | 我方核心资产（`60` v1.2） |
| 7 | **`system_key` 多系统并存** | 无（单系统假设；租户靠 `tenantId` 内存态或 Header 三键） | `55`/`56` T0 |
| 8 | **派生指标链**（Prometheus recording rule，如 `RUN-014`） | 无 | 指标治理 |
| 9 | **RBAC + 跨行移植**（`41`/`42`/`43`-`45`） | 无 | 商业化 |

### 6.9 对方独有、我方应吸收（按优先级）

| 优先级 | 能力 | 吸收方式 | 工作量 |
|---|---|---|---|
| **P0** | 上下文窗口/压缩遥测（`context.window.commit`/四态/因果链） | 新登记指标 + trace 详情新面板 | 中 |
| **P0** | 会话 stuck 检测（counter + histogram + 巡检） | 新登记 2 条 | 小 |
| **P0** | 工具维度三件套（`tool.duration`/`call.count`/`error.count`） | 新登记 3 条（补我方工具视角空白） | 小 |
| **P1** | 上下文构成分项（`count_context_tokens` 六段） | 新登记"上下文构成"族 | 中 |
| **P1** | 成本族（`input_cost`/`output_cost`/`total_cost`） | 新登记 `CST-` 族（新增"成本"维度） | 中 |
| **P1** | TPOT（`tpot_ms`） | 新登记；与 TTFT 组三级 | 小 |
| **P1** | 决策分类（`classify_decision → decision_type/tool_names`） | 补我方"意图/决策"维度证据 | 小 |
| **P1** | **低码节点级 span（含 `source_ids`/`component_type`/`loop_*`/`interrupted`）** | **§4.5 路线 A：DB 表读取器** | 低-中（`56 §H` 6-9 pd） |
| **P1** | **审计规则中心 CRUD + 启动拉取热加载**（旧线） | 我方 GOV 族的落地参考实现 | 中（`BK-07`） |
| **P2** | 轨迹事件 `sequence` + `epoch` 作排序键 | trace 详情排序键 | 小 |
| **P2** | `observable_gauge` 异步采集路径 | 后端指标接入扩展 | 中 |
| **P2** | 团队协作 span + `agentteam.*` | 若我方迁移团队形态智能体则必需 | 中 |
| **P2** | **`AgentRail` 10 钩子 + 北向 SSE 侧车** | §5.4 P-A/P-B | 小-中 |
| **P2** | **Collector 治理范式**：`truncate_all(attributes,16384)`、`file/*.jsonl` 证据落盘、`filter/drop-session` 名单、`resource_to_telemetry_conversion` | 我方 collector 增强（**过滤须带台账**） | 小 |
| **P3** | 第三方桥接（Codex bridge / OTel receiver） | 我方已有 `/v1/traces` 入口，**兼容即可** | 小 |

### 6.10 双向社区清单（建议向对方补 / 我方可提交）

**建议向 openJiuwen 社区提的能力补齐（12 项，`62 §4.5`）**

| # | 建议 | 理由 | 我方收益 |
|---|---|---|---|
| 1 | L-a 补 metrics/logs，或明确文档声明"L-a 仅 traces" | 当前必须两仓一起接才齐三信号，跨仓依赖是隐形成本 | 接入说明可简化 |
| 2 | 统一两仓缺省值（40960 vs 10240；200 vs 128；true vs false） | 同一字段行为随部署漂移（`D-17`） | 消除线上不确定行为 |
| 3 | 统一工具内容键命名（5 套） | 治理方必须维护笛卡尔积（`D-06`） | 脱敏清单从 5 份降到 1 份 |
| 4 | 提供"可关闭流式内容键"的开关 | `openjiuwen.stream.*` 是正文分片副本，正则无法覆盖（`D-09`） | 直接消掉一类泄漏 |
| 5 | `span.events` 内容属性提供统一出口 | 事件属性当前无任何治理落点（`D-40`） | 事件通道可被治理 |
| 6 | `redaction.py` 增加"掩码保留可读"模式 | 现只有"原文"与"sha256 不可读"两档 | 可用对方脱敏替代自建 |
| 7 | 为轨迹事件提供"不落 payload"选项 | `trajectory.payload` 单属性装整段 JSON（`D-11`） | 避免最大单点逃逸面 |
| 8 | ~~补低码 SwarmFlow 节点级遥测~~ **改：低码已有 span，请提供 OTel 出口或读接口** | 原建议基于"低码空白"的误判（`D-45`）；真实缺口是**通道不是 OTel** | 我方不必自建 DB 读取器（§4.5 路线 B） |
| 9 | `session.state` 的 `transition` 取值域文档化 | 我方案例需穷举标签值（BQ-05） | 用例可写死断言 |
| 10 | 两套 provider 生命周期机制合并或给出协作规范 | `demand.py` 计数 vs `owns_*` 并存（`D-36`） | 接入方不会踩"双 shutdown" |
| 11 | 指标单位统一到 ms 或提供单位声明 | `s` vs `ms`，1000× 差需逐条处理（`D-20`） | 消除换算错误 |
| 12 | ~~审计 SDK（L-b）开源或提供字段字典~~ **✅ 已满足**：`agent-runtime/foundation/{audit,audit_v2}` 已开源且字段字典到手（§2.6）；**改：请文档化企业版落库形态** | 剩余未知是"线上落库形态"而非"字段"（BQ-02/BQ-06） | P6 可完整开工 |

**我方适合提交社区的特性（`49 §9` 的 12 项仍成立 + 本次新增 3 条）**

| # | 新增候选 | 为何对方需要 |
|---|---|---|
| 13 | 语义映射配置化（profile YAML + 版本号） | 对方指标名硬编码在 `metrics.py`，跨版本改名即破坏消费方；`semantic_mapping_version` 机制可直接借鉴 |
| 14 | 未映射台账（`UNMAPPED` + 治理计数不占目录行数） | 对方 `metricId==null` 的处置语义不明（`R-5`），且其 `exclude_*` 是静默丢弃 |
| 15 | 档④ PII 值级脱敏规则集（含 RE2 `\b` 版与 Java lookaround 版） | 对方 `redaction.py` 只有 hash/truncate 两档；**RE2 与 Java 的正则差异（`R-12`）是可复用的踩坑经验** |

### 6.11 阶梯实施（在 `49 §7` 基础上增量）

| 阶段 | 内容 | 依赖 | 门 |
|---|---|---|---|
| **S0 · 前置取证**（0.5~1 周） | ① 取得企业版发行物确认审计落库形态（解 BQ-02/BQ-06）② 实测 21 条指标是否真发（解 BQ-04）③ 压测轨迹事件 span 峰值（解 P4 容量） | 主人提供发行物/环境 | **S0 未过不进入 S1**（避免按未证假设施工） |
| **S1 · 治理前置 + 映射修正**（2~3 周） | ① 落 `TelemetryProviderExtension` 扩展包（P1）② 修 `D-18`/`D-19` 两处映射 ③ collector 按"键 × 规则"展开（`D-06`/`D-07`）④ 双 `schema_version` 容忍 | S0-① | 脱敏抽检 0 泄漏 + 映射单测绿 |
| **S2 · 指标与信号接入**（3~4 周） | ① 新登记目录项（stuck ×2 / tool ×3 / 上下文构成 / 成本 / TPOT）② `session.state` 补 USG-014/015 分子 ③ `observable_gauge` 异步采集 ④ 上下文压缩面板 | S1 | 不变式 I-2/I-4 用例绿 |
| **S3 · 深度能力**（4~6 周） | ① 轨迹 v2 完整重放 ② 审计 UA/EVT 对账（P6）③ 团队协作形态（若需要） | S0-① | 端到端 + 压测 |
| **并行 · 低码与 Java 侧** | §4.5 路线 A（`56 §D2` 插入点④，6-9 pd）· §5.4 P-A 侧车 + P-B `ObservabilityRail` | 已批复 | I-7 `mode` 闸门 + G-SEC 门 S-1~S-5 |

**工作量**：`62 §4.7` 在 `49 §7`（A 85 / B 66 / A+B ~105 pd）基础上给增量"**约 +20 ~ +30 pd**"，分项为 F-3/F-4 键展开 ~3、P1 扩展包 ~5、P4 轨迹 v2 ~8、P5 会话与目录新登记 ~6、P3 成本/TPOT ~4、P6 审计对账 ~5。
> ⚠️ **不自洽（`64 §9` M-11 第 ④ 项）**：分项相加 = **31 pd**，超出自述上界 30 ⇒ **"约 +20~30 pd"不能当报价引用**；`62` 也明确"本次未重算 A/B 基线，仅给增量"。另：`00 §6` 0926 批复追加的 T0 侧工作量是独立口径（`56 §H`：0926-5 +3 pd、低码 6-9 pd、G-OTEL-1 1.5 pd、时钟 2-3 pd、`§A1/§A2` 0.5 pd），**不与本表重复计**。若 S0 取证发现 L-b 审计可用，P6 可省 ~3 pd。

### 6.12 风险与红线（务必遵守）

| # | 风险 | 红线 |
|---|---|---|
| 1 | 改上游 | **禁止改 openJiuwen 各仓代码**；所有治理走我方扩展包 + collector + 后端 |
| 2 | PII 泄漏 | `OTEL_REDACT_*` 保持 `False`（`R-2`）；**档 A 键必须逐一展开**，不得只改一条就宣布完成 |
| 3 | 整键丢弃误伤诊断 | 档 B 只针对"分片副本 / 可逆编码 / 无诊断价值"三类；**正文类绝不整键丢**（`R-3` + I-5 双向测） |
| 4 | 超长属性毁整批 | `openjiuwen.trajectory.payload` 等长字段**入口前丢弃**；后端保 **I-3**（单点失败不毁整批，带开关） |
| 5 | 静默丢弃 | 任何未映射/被拒点必须留查（**I-2**） |
| 6 | 缺数伪装 | `WAITING_*` 不得渲染为 0（**I-4**）—— `D-18` 就属此类 |
| 7 | 指纹变更 | 新登记目录项**不得改动既有指纹算法**（**I-6**） |
| 8 | **调试态混入生产** | 低码 `mode ≠ 1` 不得计入生产口径（**I-7**，§4.4 I-64-2） |
| 9 | **时钟静默修正** | 负耗时/子越出父区间 ⇒ 记台账 `CLOCK_SKEW_*` + 角标 + 告警，**原始时间戳不改写、不取绝对值、不 clamp**（**I-8**，§7.4 `D-35`） |
| 10 | 并发写者 | `62` 记录当时本仓有并发施工（最近提交 `0922-v0.1`）⇒ 落地前先确认**同一工作区单一写者** |
| 11 | 验收期冻结 | 跑 E2E/截图验收期间**不改 `src/`、不改 spec** |

### 6.13 一句话交付摘要（合并 `62 附录 B` 与 `63 附`、`64 §1`、`65 §1.4`、`66 §1.1`）

> **Python：L-a 是 span 生产者（traces-only），L-c 是信号与治理接线者（21 条指标 + 三信号 provider），审计内核在 L-b `foundation`（两代 SDK、走 OTel LogRecord、字段字典已到手，但开源版 `is_enterprise()` 门控 ⇒ no-op）。**
> **Java：L-d 有全套 `tracerotel`（但只对 `develop` 成立）、L-f 的 Spring Boot 自动装配是"零摩擦接入"的最短路径且其脱敏被装配层显式关掉、L-e 一行业务遥测都不产只把守 A2A 头传播与入站正文、工行版 `icbc_shanghai` 是已交付的银行手机银行 Agent 实现（68 Java / 6 工具 / 5 Rail / 北向 SSE 已带 success·error·execution_time）但同样零 OTel。**
> **低码：`agent-studio` 零 OTel，但节点级 span 完整，走它自己的 `trace_summary`/`trace_detail` 表 ⇒ 接它是 DB 转换器，不是 OTel 映射，且已批复走路线 A。**
> **代次：`jiuwenclaw` 是旧一代（0.1.5/0.1.10）、`jiuwenswarm@dev-stable` 是新一代（0.2.3）；那个观测台只活在 `dev/enterprise_kub` 一条分支、从未合入企业主干 ⇒ 不能当对方产品未来能力对标，我方定位不改。**
> **六条主路径**：① 进程内 provider 注入做治理前置（唯一能覆盖 `span.events`）② 属性面静态/动态分治 ③ 吸收成本/TPOT/上下文构成等独有指标 ④ 轨迹 v2 双版本接入（须先压测）⑤ 会话 stuck 与状态机直接补 USG-014/015 分子 ⑥ 审计 UA/EVT 对账（受 `is_enterprise()` 阻塞）。
> **必须先处理的三件事**：修 `D-18`/`D-19` 两处映射错配、把工具与 `openjiuwen.*` 内容键纳入脱敏（P0 级）、消除键归一与两处缺省值冲突。

## 7. ★ 缺陷与逃逸键总表（施工必读）

> **本表是五份文档散在编号的统一重排。** 每条给：**新编号 → 原编号 → 出处（文件:行号）→ 现行处置/落点**。严重度记号：**P0** 会造成数据错误/合规事故；**P1** 会造成口径错或静默失效；**P2** 是工程约束/待办。落点列的 `56`/`00` 条目是**主人已批复并落地**的，未标注落点者仍是建议。

### 7.1 属性键与会话语义（`D-01`~`D-17`）

| 新编号 | 级 | 结论 | 原编号 | 出处（本文引用行） | 现行处置 / 落点 |
|---|---|---|---|---|---|
| **D-01** | **P0** | **会话键四套并存**：`openjiuwen.session.id`（L-a Python，点分）/ `openjiuwen.session_id`（L-d Java 内核，下划线）/ `session.id`（L-f 中间件，裸名）/ **`conversation_id`（L-e HTTP/A2A 入站边界，★非 span 属性）** ⇒ 会话列表/详情/Session Replay **全断** | 62 E-1（真值澄清）· **63 F-4** · 63 §3.5 · **64 §2.2** · 65 §6.3 | 63:89, 604 · 64:56 · 62:69 | **前三键进 profile `alias_groups.session`**；**★ `conversation_id` 不放 alias_groups**（属性级归一够不到）⇒ 归一时点**必须前移到 ingest 入口**的键补齐步骤：入站有 `conversation_id` 且 span 内三键皆空 ⇒ 以它回填统一会话键。`00 §4` ④、`64 §7` ST-2 |
| **D-02** | P1 | 会话/租户键实测 **≥7 套**（在 D-01 四套之上再加：工行内部 `session_id`（Redis key `a2a:task:{task_id}` / `Constants.sessionRequestKey`）、L-e 安全层 **Header `X-User-ID`/`X-Space-ID`/`X-Tenant-ID`（Header 非空时覆盖 body）**、A2A Task `contextId`） | 65 §6.3 第 5~7 行 | 65:686-692 | 归一规则见 §5.4 代码块：**用户/租户以 Header 三键为权威**；"归一到哪一套"必须由 profile `alias_groups` 决定，**不得代码写死** |
| **D-03** | P1 | **轮次键两套**：Java `TurnIndexSpanProcessor` 写 `cascade.turn_index`；Python `edp-agent-python/rail/log_rail.py` 读/写 `openjiuwen.cascade.turn_index` ⇒ 多轮序号跨语言对不上 | 63 F-5 | 63:90, 605 | profile `alias_groups.turn_index: [openjiuwen.cascade.turn_index, cascade.turn_index]`（`63` A-2，已并入） |
| **D-04** | **P0** | **命名欺诈：`openjiuwen.cost.total` 存的不是成本，是 `duration_ms`** | 63 F-6 | 63:91（证据 `log_rail.py:166,317`）、63:607 | **显式改名表**（`rename_canonical_to`）按**值语义**挂时长类，**禁止按名自动解析**。★ 补充理由：96 条目录里**根本没有成本类指标** ⇒ 按名映射**无目标可挂**，会直接落 `UNMAPPED`（`63` Q-12） |
| **D-05** | **P0** | **usage 双写 ⇒ 同一次调用被计两次 token**：`OtelCompatSpanExporter` 保留 `gen_ai.usage.prompt_tokens`/`completion_tokens` 的**同时**新增 `input_tokens`/`output_tokens` | 63 F-7 | 63:92, 241-248, 606 | **只认新键**（`input_tokens`→`RUN-011`、`output_tokens`→`RUN-012`，忽略旧键）；撞 I-6 精神。⇒ `Q-11`（`63` 建议 ①，**未见批复记录 ⇒ 仍未决**） |
| **D-06** | **P0** | **同一份工具内容有 6 个同义键分两层写**：L-a `gen_ai.tool.input`/`.output`/`.call.arguments`/`.call.result` + L-c `gen_ai.tool.arguments`/`.result`；**Java 侧（L-d）再补 `gen_ai.tool.input`/`.output` ⇒ 我方 collector 当时只盖 `gen_ai.tool.result` 一条** | 62 E-4 / C-7 / P0-1~P0-5 · 63 §3.5"需再补 2 路" · **`00` R-14** | 62:72, 325, 387-391 · 63:609 | **掩码与治理必须按"键 × 规则"笛卡尔积展开**（同组成员整组覆盖，否则启动失败）⇒ **`56 §B7` F-3**（已批复）+ I-5 补的"同义键全覆盖"半句 |
| **D-07** | **P0** | **`openjiuwen.*` 族 62 个键整体未治理**（semconv 常量实测 62 条；L-f 侧 `openjiuwen.*` 另有 68 键面）。其中至少 10 条疑似含正文：`agent.inputs`/`agent.outputs`/`http.request_body`/`http.response_summary`/`subagent.query`/`subagent.content_summary`/`va.query_description`/`va.query_intent`/`va.response_summary`/`llm.reasoning_content` | 62 E-5 / F-4 / P0-9~P0-14 · **63 C-8** | 62:73, 113, 395-399 · 63:94 · 64:262 | **三档归类并写进 profile**：① **需掩码**（C-8 十条）② **直接丢弃**（D-08）③ 保留（结构/元数据键）。**归②③之外的都算未治理，须台账可见（I-2）** ⇒ `56 §B7`（已批复，profile 新增 `governed_key_groups` 段）+ `00 §2` R-14 |
| **D-08** | **P0** | **`openjiuwen.subagent.sub_agent_url` 直记子 Agent 的内网 URL ⇒ 银行内网拓扑属敏感运维信息 ⇒ 处置是"丢弃"，不是掩码**（实测 6 处引用） | **63 C-9** · 65 §3.6（升级为组织级问题） | 63:95, 588, 678 · 65:320-325 | **新增丢弃规则** ⇒ `56 §B7` 档②（**走丢弃非掩码**，已批复）。★ `65` 上修：同组织内第二实例是**配置里逃逸的内网 IP/UUID**（§5.8）⇒ **C-9 应从"遥测属性问题"上修为"组织级配置卫生问题"** |
| **D-09** | **P0** | **流式增量键是正则脱敏的天然盲区**：`openjiuwen.stream.text`、`openjiuwen.stream.tool_call.arguments_delta` 把正文切碎 ⇒ "138" 被拆成 `["138","0013","8000"]` 后任何 `\b(1[3-9]\d)\d{4}(\d{4})\b` 都匹配不到 | 62 P0-11/P0-12 + §3.3 结论 3 | 62:397-398, 411 | **整键不采集，而不是值级脱敏**：它是"正文的分片副本"而非正文，保留零收益、高泄漏 ⇒ **与 `R-3`"正文类删键一律不加"不冲突**。落 P1 档 B（§6.2） |
| **D-10** | P1 | **token ids / logprobs 可逆脱敏**：`openjiuwen.gen_ai.response.prompt_token_ids`/`.completion_token_ids` 是整数数组，**泄露 tokenizer 即可还原原文**；`…logprobs` 同理 | 62 §3.3 结论 4 + P0-13 | 62:412, 399 | **整键丢弃**（档 B） |
| **D-11** | **P0** | **`openjiuwen.trajectory.payload` = 单一属性装整段 JSON ⇒ 本项目最大的单点逃逸面**，且入库直接触发投影字段截断（越限 = **400 永久失败进 DEAD**） | 62 P0-10 + §4.2 P4 | 62:396, 520 | **入口前丢弃**（P1 档 B）+ 事件类 span 只存轻量序列（`event_kind`/`sequence`/`epoch`/时间）；后端保 I-3 |
| **D-12** | **P0** | **第二条正文通道：L-e 入站为 telemetry/audit 构造的请求 metadata 收 headers + query + path + body 全量** ⇒ 这是"未进 OTel 属性命名空间"的正文，**按属性名 grep 抓不到** | 64 ★4 / §2.2 | 64:20, 52, 57 | 逃逸清单新增一类"**入站 metadata**"；治理落点只能在 ingest 入口（与 D-01 第 4 键同时点） |
| **D-13** | P1 | **正文键命名 + 值格式跨栈分裂**：Python `gen_ai.input.messages`（**Python repr**）vs Java `gen_ai.prompt`/`gen_ai.completion`（**JSON**）；我方 profile **第 53 行 `value_formats: {}` 是空的** ⇒ 遇 Java 侧 JSON 解析失败 | 63 §2.1 / §3.5 / 附录 B / §3.6 | 63:121, 608, 624, 823-833 | `alias_groups` + **新增 `value_formats`（按 `telemetry.sdk.language` 分支）**；吸收对方 `prompt_extraction{attr,sub_key,format}` 三件套（`63` A-5） |
| **D-14** | P1 | **`langfuse.observation.input`/`.output` 是正文的第 4/5 份副本**（L-a 在工具与 LLM 两处都写） | 62 P0-6 | 62:392 | 并入 D-06 的"键 × 规则"展开（档 A 掩码） |
| **D-15** | P1 | **`agentteam.agent.input`/`.output` 也是两份正文载体，L-d 侧同样未治理** | 63 附录 A.2 注 | 63:811-813 | 并入 governed_io_keys 扩充清单（Java 侧） |
| **D-16** | P1 | **`schema_version` 双轨**：`callback_handler` 写 `OJ_TRACE_SCHEMA_VERSION="1"`，`trajectory_events` 写 `"2"`（同仓内并存） | 62 C-6 | 62:126, 324 | 解析器**必须双版本容忍**，不得硬编码单值（§6.5 P4） |
| **D-17** | P1 | **L-a 与 L-c 五处缺省值冲突**：`attribute_value_max_length` **40960 vs 10240** · `max_attributes` **200 vs 128** · `enabled` **True vs false** · `service_name` `openjiuwen-agent-teams` vs `jiuwenclaw` · provider 生命周期两套机制（→ D-36）。谁生效取决于谁建 provider | 62 C-1~C-5 | 62:319-323 | **统一按 L-c（10240 / 128）或显式设**，并在文档登记；`enabled` 显式 `OTEL_ENABLED=true` 才可信，**不要依赖默认**；`service_name` 我方按 `system_key` 治理不用默认值。已列进对社区的第 2 项建议（§6.10） |

### 7.2 指标映射与目录（`D-18`~`D-24`）

| 新编号 | 级 | 结论 | 原编号 | 出处 | 现行处置 / 落点 |
|---|---|---|---|---|---|
| **D-18** | **P0** | **`gen_ai.skill.token.usage` → `RUN-015` 语义+类型双错**：`RUN-015` 是**上下文截断率**（`RATIO`/`DERIVED`/`unit=1`/**`WAITING_SOURCE`**，`missing_contract`=缺截断判定事件与推理轮次分母），对方给的是 token **counter** ⇒ 塞进去会让 RUN-015 **假装有数**，直撞 **I-4"缺数不伪装"** | **62 F-1** · 63 §3.6（行级定位） | 62:436 · 63:631 · `00` R-15 | **不得"删了映射就完事"** —— 须先有目录新落点，**与目录扩项同批**（`62` Q8 选 ②）。登记前按 `59 §10` JW-10 做法 **profile 不引用**避免启动失败。与 `gen_ai.tool.token.usage` 一起登记"上下文构成成本"族 |
| **D-19** | P1 | **`gen_ai.skill.error.count` → `AGT-018` 方向错**：`AGT-018` 是 **Skill 执行成功率**（RATIO，分子成功/分母已开始），对方给的是**错误计数** | **62 F-2** · 63 §3.6 | 62:437 · 63:630 · `00` R-16 | 按 **R-10 同一逻辑**改写为 **`AGT-016{result=error}`**（`AGT-016.allowed_tags` 含 `result`、且 `WAITING_SOURCE` 正等这个源）⇒ **落点已存在 ⇒ 可立即施工**（`62` Q8 对 F-2 选 ①） |
| **D-20** | **P0** | **秒→毫秒 1000× 差，且 `jiuwenclaw.*` 前缀未进"秒"判定**：`jiuwenclaw.request.duration`/`.agent.duration`/`gen_ai.*.duration` 单位全为 `s`，我方 `RUN-005.unit=ms` ⇒ **漏判即静默虚高 1000 倍** | **62 F-5** | 62:440, 361 · 56 §B7 | `jiuwenclaw.*` 纳入 ×1000 单位判定（**已批复并入 `56 §B7`**、`00 §6` DD-25）；沿用 `00 §6` T0-c"外来 GenAI 秒直方图 ×1000 一次绑 RUN-004/RUN-005"。已列对社区第 11 项建议 |
| **D-21** | P1 | **取证初态计数勘误**：行表实为 9/21 有映射（42.9%）、正确 7、错配 2、未映射 12；旧 10/8/11 文案作废。R-15/R-16 施工后为 8/21 正确映射、错配 0、未映射 13，9 个 mapping cases | 62 B2 / §3.5 命中率修正 | 62:250, 443-445 | 取证初态与实施后状态分开记录；逐项 disposition 以 `openjiuwen-disposition-v1.json` + profile 对账测试为准；目录扩项仍须同批更新目录契约测试 |
| **D-22** | P1 | **审计双轨不可混**：网关审计 = 最小字段、**明确无正文无凭证**（`AuditEvent` T-G5-3）；轨迹审计 = **含 `userQuery`/`agentAnswer`、截断 200 字符**（`AuditEventCollector.SUMMARY_LIMIT`） | **63 F-8** | 63:93, 296-305 | 按"是否含正文"**分流到不同留存策略**（`63` A-10）；两者不得合成一个"审计" |
| **D-23** | P1 | 七族供给：`63` 判 **QLT/BUS/GOV 弱**（GOV 占 16.7% 基本不供给）；`65` 在工行版上把 **BUS/GOV 上修、REL 下调**（详见 §3.6 两张表） | 63 §4.1/§4.2 · 65 §6.4 | 63:641-660 · 65:704-718 | 施工优先级：接高码 = RUN/AGT；**接工行版 = BUS/GOV 覆盖度边际改善集中处**（⇒ §5.4 P-A/P-B） |
| **D-24** | **P0** | **`GOV-016`（工具调用安全违规率）与官方示例 `BankToolAuditRail` 的方向冲突**：一边要算"违规率"，一边 `log.info("…arguments={}", …)` **全文明文落日志、未脱敏未截断** | 63 §4.2 末 | 63:440-446, 662 | 建议 **② 改用我方 `ObsAuditRail` + 消费侧脱敏**（①"禁用该类 Rail"会丢掉"模型原始意图 vs 改写后调用"这一银行最需要的证据）⇒ `Q-14` |

### 7.3 安全与配置卫生（`D-25`~`D-31`）

| 新编号 | 级 | 结论 | 原编号 | 出处 | 现行处置 / 落点 |
|---|---|---|---|---|---|
| **D-25** | **P0** | **框架层无档④，且默认脱敏被装配层显式关掉**：`OtelTracerConfig` Builder 默认 `isRedactionEnabled=true`（prompt/completion 做 **SHA-256**）+ `maxAttrLength=4096`；`OtelEnvProperties.toTracerConfig()` 覆盖为 `false`/`-1`，注释原文 *"redaction is off and truncation disabled per product decision"* | **63 F-3** | 63:88, 138-166 | ① **加固 `00` R-2**（`OTEL_REDACT_*` 必须保持 `False`）：上游主动关掉 ⇒ "全哈希"在真实产品里被判定不可用；② 反证"换任何框架都不会自带分级脱敏"⇒ **档④必须留在消费侧**（`56 §D0.1` / I-5） |
| **D-26** | **P0** | **上游公开仓分支里有真实明文 API Key**：`icbc_shanghai` 的运行时配置 `a2a_service/src/main/resources/application.properties` 含 `dpa.llm-api-key=sk-6e17……e567`（**本文保持掩码**）+ `dpa.llm-verify-ssl=false`（关证书校验）+ `logging.level.com.openjiuwen=DEBUG` | 65 E-11 / §3.3(a) | 65:87, 259-269, 301 | **应视为已泄漏 ⇒ 凭据轮换 + 上报**（`Q-17`，建议 ③"同时上报 + 我方留档"）；**本仓文档不得复制明文**；`llm-verify-ssl=false` 单独作为我方接入前置检查项 |
| **D-27** | P1 | **真实内网 IP 与内部资源标识入库**：`versatile_adapter` 的 `versatile-url-template=http://100.100.xxx.xxx:31113/v1/mock_project_id/agents/fb723468-…-e090/conversations/{conversation_id}`；`config/deploy.properties.example:42` `LLM_API_BASE=http://113.xxx.xxx.xxx:8080/v1`；`agent-runtime-java` 仅注释里有 `10.10.x.x/12`（低风险）。**规律：越靠近业务交付的分支，配置卫生越差** | 65 E-11 / §3.3(b)(c) / §3.4 | 65:87, 273-303 | ① 本仓侧：`65` 内 3 个 IP 已就地掩码，`sk-` Key 复扫 docs 为 **0 处明文**（`64 §7` ST-12 / `64 §9` M-12）；② 门禁侧：`D-29` 的 S-2/S-3 |
| **D-28** | P1 | **硬编码 Basic Auth 进入库配置文件**：`dev-stable` 的 `deploy/observability/otel-collector-config.yaml:43` `Authorization: "Basic cGstbGYtaml1d2VuOnNrLWxmLWppdXdlbg=="`（⇒ `pk-lf-jiuwen:sk-lf-jiuwen`）。**定性：Langfuse pk/sk 组合、值是 demo 占位（`jiuwen`=产品名），不是真实生产密钥**，但形态违反配置卫生 | **66 F-15** | 66:157, 546-559 | 计入门禁 **S-1 的变体："硬编码 Basic Auth / 密钥串，即使疑似占位"**；建议断言 `git grep -nE 'Authorization:\s*"?(Basic\|Bearer)\s+[A-Za-z0-9+/=]{12,}'` 命中即告警（S-5，§5.8） |
| **D-29** | P1 | **对方的配置卫生是被门禁反复打回的**：`agent-runtime-java` 五条分支同日（2026-08-12）、同一提交信息 `remove hardcoded IP and api key` 迭代到 v3，`v2→v3` **无差异**、v2 是 `Merge … into pr-152` ⇒ v3 是"为推 PR 重建的空分支"；且 `fix/remove-sensitive-info-v3` 至今**仍含** `user-id: ${JIUWEN_USER_ID:demo-user}`，只有 `jiuwen` 那条与 `main` 收敛（**v1→v2 的 diff = 仅删这一行**） | 65 E-11 / §3.1 / §3.2 | 65:87, 218-251 | 转化为我方 **G-SEC/G-SCAN 的 4+1 条扫描项 S-1~S-5**（§5.8 全表）；**S-4 捕捉"同文件内合规/违规并存"** ⇒ "不是没规范，而是无强制门禁"。是否正式并门 ⇒ `Q-24` |
| **D-30** | **P0** | **低码正文明文在对方库里、且不过我方 OTLP 入口**：`trace_detail.input`/`output` 只做 `_truncate_data` 长度截断、无 PII 规则 ⇒ **档④的 `IngestMaskingPolicy` 对它无效** | 64 ★2 / I-64-4 · 64 ST-4 | 64:18, 120, 198 | **在低码转换器里另做一遍 PII 掩码**（复用同一份规则文件，不声称"复用 `IngestMaskingPolicy`"）⇒ **✅ 已批复落地为 `56 §D2` 插入点④**（转换器出口复用同一 `IngestMaskingPolicy` 实现 + I-7 闸门） |
| **D-31** | P1 | **低码调试态必须被挡在生产口径外**：`trace_summary.mode` ∈ {0 调试运行, 1 发布运行, 2 节点调试} ⇒ 与 1 混算会把开发点击算成生产调用量 | 64 I-64-2 · **`00` I-7** | 64:118 | **已上升为不变式 I-7**：转换器只放 `mode==1` 进生产口径，其余落 `WAITING_*` 或单独视图（与 I-4 配对：一个防造假 0，一个防掺假 1） |

### 7.4 传输 / 部署 / 集成约束（`D-32`~`D-40`）

| 新编号 | 级 | 结论 | 原编号 | 出处 | 现行处置 / 落点 |
|---|---|---|---|---|---|
| **D-32** | **P0** | **A2A 传播头 provider 每 JVM 唯一、注册即覆盖**（`A2APropagationHeaderRegistry`：*"Only one provider is active per JVM; registering again overwrites the previous one"*）⇒ 我方与 `agent-solution` 中间件同进程会**静默丢 traceparent，表现为跨 Agent 断链且不报错**。另有三条硬约束 **P-1 必须实现 `capture()`**（否则 I/O worker 上拿不到 OTel context/MDC ⇒ 断链）· **P-2 fail-closed**（provider 抛 `RuntimeException` 会在 HTTP I/O 前让请求失败 ⇒ **纯观测代码能把业务打挂**，观测方必须自己吞异常返回空 map）· **P-3 只允许挂传播类头**（禁覆写 `Content-Type`/`A2A-Version`/`Host`/`Content-Length`/`Cookie`/`Authorization`） | 64 ★4 / §2.3 / ST-3 · 65 §2.3 P-1~P-3 | 64:20, 59-63, 197 · 65:143-165, 84 | **集成规范写成一条断言：一个 JVM 内 traceparent provider 归属唯一、启动期打印实际生效者**。与 `63 §3.2` 的"无 `@ConditionalOnMissingBean`"归为同类"**静默二选一**"陷阱。部署选项 ⇒ `Q-21`（`65` 建议：不同进程部署优先） |
| **D-33** | **P0** | **EE 发行物的 Collector 只有 logs 管道进前台 ⇒ traces/metrics 静默丢失**：`agent-runtime@develop` 的 `deploy/jiuwenswarm-ee/`（28 handler + 24 模板）确认链路 = **OTel Collector → Loki → 观测台前端（直连 Loki），只有 logs 一种信号进前台** | 62 C-4 / §附录 C.2 · `00 §6` 0926 批复② | 62:749, 763 | **新增部署闸门 `G-OTEL-1` + 可替换完整 YAML（✅ 已落地 `56 §F1`）**。★ **引用时必带限定**：这是 `agent-runtime@develop` 的 EE 模板；**`jiuwenswarm@dev/enterprise_kub` 的 `deploy/templates/otel.template.yaml` 是三路 pipeline 齐配**（traces→Tempo / metrics→Prometheus / logs→Loki，§5.7）⇒ **"EE Collector 缺管道"不能全线全分支化**。另注意 `enterprise_kub` 的 `filter/drop-session` 会**主动丢 `jiuwenclaw.session.*`**（与 §6.6 P5 冲突，G-OTEL-1 须一并检查） |
| **D-34** | P1 | **per-signal 端点分叉风险**：Java 侧 **声明不支持** `OTEL_EXPORTER_OTLP_TRACES_{ENDPOINT,HEADERS,PROTOCOL,TIMEOUT}`（6 项在启动 WARN 名单）⇒ **三信号必须同端点**；而 Python L-c 侧恰恰**允许三信号各自分设 endpoint** | 63 §3.1 · 62 B7 · **64 §9 M-7（采信并落地）** | 63:256, 502 · 64:258 | 我方 collector 的路径分流设计**必须支持同 host 三路径**（当前已是）；**`G-OTEL-1` 已加新判据"端点是否分叉"**（`00 §6`：原闸门只查"管道存在"，漏了"端点分叉"） |
| **D-35** | P1 | **时钟可信无人负责**：L-b 审计常量有硬要求（`NTP_SYNC_INTERVAL_DEFAULT="300s"`、`NTP_MAX_OFFSET_MS_DEFAULT=500`、`NTP_FAILOVER_DEFAULT=True`、`TIMESTAMP_FORMAT=yyyyMMdd-HH:mm:ss.SSS`），**但 SDK 明写不消费 NTP，七仓无任何一侧负责**；L-f 的 `OtelCompatSpanExporter` 还往 span 上补字符串型 `openjiuwen.start_time`/`end_time` ⇒ 负耗时/子越出父区间无人管 | 62 C.3 · **`00` I-8** · `00 §6` 批复③ | 62:760 · 63:248 | **✅ 已落地**：`00 §3` **I-8**（可观测但**不得就地修正**：记台账 `CLOCK_SKEW_*` + 角标 + 告警，原始时间戳不改写/不取绝对值/不 clamp 成 0，被剔除样本数必须可见）+ `56 §E4` 入库自检；**真做 NTP 挂账给 `54`**（`BK-08`）。⇒ 静默修正等于用假时间掩盖假数据 |
| **D-36** | P1 | **provider 生命周期两套并存机制**：Python `demand.py` 进程级引用计数（agent/team 两 runtime，最后一方释放才关）vs `ProviderBundle.owns_*` 所有权标记；Java 侧再加第三个（`OtelProviderHolder`）。若走 extension 注入须同时满足两套语义，否则"一方 shutdown 后另一方仍在发" | 62 C-4 · 63 X-1 | 62:322, 192 · 63:212-227 | 已列对社区第 10 项建议（合并或给出协作规范）；施工时 §6.2 P1 的"代价"项。**我方 Java 侧走 M-3 零侵入可暂不踩** |
| **D-37** | P1 | **Boot 大版本差 + OTel 版本须钉死**：对方 Java 栈已在 **Spring Boot 4.0.x**（我方 3.5.5）；`agent-runtime-java` 为保住 OTel 版本不得不钉 `opentelemetry.version=1.64.0`，**否则 Boot 4.0.7 的 BOM 会把 core 传递进来的 OTel 压降到 1.55.0** | 64 §2.1 · 64 ST-6 · `00 §4` ⑦ | 64:42-44, 200 | **本期不引对方 jar**；我方若引入 OTel/gRPC 依赖，**`56` 的依赖清单要先做版本仲裁验证**（`BK-06`） |
| **D-38** | P1 | **信创交付有 Jar 体积硬上限**：Release Note v0.1.1 逐字"EDPAgent 的交付物 Jar 包体积优化至企业流水线 **200MB 限额以内**，部署不再受阻" | 63 §3.3 | 63:551-557 | **上报端能加的依赖必须极轻（按 KB 级评估）** ⇒ 从工程上再次支持"治理放消费侧"（collector 不受 200MB 约束）；与 `54` 的 S1~S8 环境约束互证 |
| **D-39** | P2 | **嵌入宿主 SDK 的生命周期纪律**：`lifespan.py` 明示不得擅自起后台线程/事件循环任务（会绕过宿主的关停顺序、排水、信号处理），钩子是 **opt-in**；`OtelProviderHolder.close()` 的 `forceFlush().join(10s)` → `close()` → `deactivate()`，**flush 失败只 WARN 不阻断** | 63 §3.3 | 63:559-575 | **可直接抄的关停范式**；我方若做 SDK 化接入必须提供对应 opt-in 钩子 + 关停排水 |
| **D-40** | P1 | **`span.events` 无任何治理落点**：我方 collector 的 `transform` 语句只作用于 `span.attributes`/`log.attributes`/datapoint attributes，**对 `span.events` 无语句**（`config-demo.yaml:21-49` 实测；本期事件属性仍不收 = B-1） | 62 §4.2 P1 / §4.5 第 5 项 | 62:484, 584 | **事件通道的治理只能靠 extension（P1 进程内）或后端**；已列对社区第 5 项建议 |

### 7.5 能力判定更正与取证纪律（`D-41`~`D-56`）

| 新编号 | 级 | 结论 | 原编号 | 出处 | 裁定 |
|---|---|---|---|---|---|
| **D-41** | **P0**（取证纪律） | ★ **误证：浅克隆下 `git merge-base` 必然 `rc=1`，不能用它论证"两条线无共同祖先"** —— 本文作者前一轮就是这么写的，判据无效 | 64 §9 **M-1** · 66 **F-12** · **`00` R-19** | 64:252 · 66:154, 195-199 · 00:55 | **判据改为 `pyproject.toml` 版本号**（`jiuwenclaw` 侧 0.1.5/0.1.10 vs `dev-stable` 0.2.3）⇒ `00` R-18 已改写、新增 R-19。**任何"完整历史/该仓没有某分支"类表述必须先验 `.git/shallow` 与 `rev-list --count HEAD`** |
| **D-42** | **P0** | **代次方向曾写反**：`jiuwenclaw` **不是**"企业新线/比 dev-stable 更新"，而是**旧一代产品名**；`jiuwenswarm@dev-stable` 才是新一代（0.2.3） | 64 §9 M-2 · **`00` R-20** | 64:253 · 00:56 | **以 `00` R-20 为准**（本文 §5.5 已按此写） |
| **D-43** | **P0** | **那个观测台从未合入企业主干**：`observability/`（47 文件）与 `audit/detectors/` **只活在 `dev/enterprise_kub` 一条分支**；`main`、`enterprise-0.1.0.beta06_v2`、后继主干 **`enterprise_dev`(1184bc3b2) 实测 obs=0、det=0** ⇒ **不能当"对方产品未来能力"对标**；前端是 **4 实页 + 1 未挂载 `PlaceholderTab`**（"5 Tab"含占位） | 64 §9 M-3/M-4 · **`00` R-20 ③** · 66 §3.3 | 64:254-255 · 66:371-374 | **我方定位不改**（差异化在存储/准入/治理/台账；展示面连"重叠"都不成立）；`64 §8.3` 的 Q-25~Q-27 全部**收窄**：载体 = dev-stable 本体，**不必重做** |
| **D-44** | P1 | "对方前台 = 只查 Loki 的审计日志台、无后端、无瀑布"**必须加"哪条线哪个仓"限定**；且企业线那个"后端"**只自存 `audit_rules` 一张表**，trace/token/日志全是 `httpx` 反代 Tempo/Loki ⇒ **对方没有我方这层的存储、准入、指纹幂等与拒收台账** | **`00` R-17 / R-17b** · 63 E-7 · 64 §8.2 | 00:52-53 · 63:97 · 64:227, 234 | 对外口径统一："我们做存储+治理+准入，展示面与其重叠、需说明差异化"（**不得写"对方已具备完整可观测后端"，也不得写"我们独有能力"**） |
| **D-45** | **P0** | ★ **低码翻案**："低码是代码式 SwarmFlow、无画布、无节点级遥测"、"低码拓扑只能等对方补 `workflow.updated` 快照（走 P12）"**均作废** —— 真载体是 `agent-studio`（有画布），**零 OTel 但节点级 span 完整，落它自己的 `trace_detail`/`trace_summary`** ⇒ **接它是 DB 转换器，不是 OTel 映射；拓扑不必等快照** | **`00` R-13** · 64 §3 · 62 §1.2 第 19 行 · 60 前提 | 00:48 · 64:17, 86-128 | **以 `64 §3`（本文 §4）为准**；`59 §6.1` 已加失效标记；SwarmFlow 那条判断**仅适用于 jiuwenswarm 内部编排** |
| **D-46** | P1 | "节点级遥测只有 Java 工作流有"（`63` E-6，`openjiuwen.workflow.*` 12 键 + `agentteam.*` 14 键）**被上修**：Python 低码也有，只是不走 OTel | 63 E-6 · 64 ★1 | 63:96 · 64:17 | **以 `00` R-13 为准**；`00 §4` openJiuwen 行的"低码 SwarmFlow 无节点级遥测（但 Java 工作流有）"须继续带语言 + 通道双限定 |
| **D-47** | P1 | 对 `49` 的三处更正：`session.id` 真值无前缀 / 开脱敏是 **sha256 非 `[REDACTED]`**（且截断不是脱敏）/ L-a **存在** `redaction.py`(60) 与 `backend_projection.py`(244) | 62 E-1/E-2/E-3 | 62:69-71 | **以本文为准**（源码级）；H1/H2 两条历史风险评价上调 |
| **D-48** | P1 | **L-a 是 traces-only**（`get_meter`/`MeterProvider`/`LoggerProvider` 全仓 0 命中）；**L-c 是七仓唯一 `MeterProvider=2` 且 `Metric-exporter=1`**；**L-b 的 `LoggerProvider=5` 全在 `foundation/audit/` ⇒ 审计走 OTel LogRecord** | 62 A13 · 66 §2.3 | 62:207-214 · 66:212-227 | 结论保持；`00 §4`"只接 L-a 或只接 L-c 就能对齐三信号"是**误解**（⇒ §2.8） |
| **D-49** | **P0** | **L-e 一行业务遥测都不产**（主源零 `io.opentelemetry` import、`pom.xml`+全部 yaml 零 micrometer/actuator/prometheus；19 关键字 × 499 `.java` **真命中 0**；官方逻辑架构图 `:127` 亦标 `Observability/OTEL = ⏳`）⇒ **它只是把关口**（A2A 头传播 + 入站 metadata） | 64 ★3 · 65 **E-7** | 64:19 · 65:83, 115-141 | **不要把它当遥测源**；`00 §4` ④ 已入账。两处证据互补：`64` 独占"有版本声明但零使用"这一维，`65` 独占 19 关键字广度（**两者计数口径不同，见 §7.6**） |
| **D-50** | P1 | **上游文档数字不可复现清单**（引用时必须换成本文值）：① L-c `telemetry/` = **19 个 `.py` / 7,008 行**（远端 7,045），非 `62`/`63`/`65` 的"7,673 行 / 27 文件"（**未标基线**），亦非 `66` 的"约 7,600"；② L-b 审计**"1,500 + 643 = 2,592"三数不能同时成立**（1,500+643=2,143）；③ `62` 附录 A 的"**63+ 属性键**"与实测 **62 条**不符；④ `62` "+20~30 pd"分项相加 = **31**；⑤ `65` 记 7,673 行未标本地/远端 | 64 §9 **M-11** | 64:262 | **一律以带口径的实测值为准**（`AGENTS.md §4`"数字必须可核"）；`62`/`65` 原文的修正属并批（本文不改源文件 ⇒ 落 §9 第 1 条） |
| **D-51** | P1 | **探针纪律三条**：词边界复核（`-F otel` 命中 6 全是 `remoteLabel`/`hotel`）· 文件类型边界（二进制使 `traceparent/B3` 假阳性 **281 → 0**）· HTML 标签污染（`\bspan\b` 在 React 仓 **65%** 是 `<span>`）；另加 `ls-tree <ref>:<dir>` 路径陷阱与脚本 `cwd` 跑错仓 | 65 F-11 · 66 **F-13/F-14** + T-1~T-3 | 65:90, 136-141 · 66:155-157 | 已固化为本文 §0.4 五条纪律（**"已回写 skill"**） |
| **D-52** | **P0** | **工行交付基线拿不到 Java 的 OTel 层**：`agent-core-java@finance` **无 `extensions/tracerotel`（11 主文件）、无 `agentteams/observability`（9 主文件）、无 `TracerHandlerRegistry`/`TraceExt*`**；其 `Tracer.init()` **硬编码** 2 个 handler（枚举只有 `TRACE_AGENT`/`TRACER_WORKFLOW`、无注册表）、`SpanManager` 是**纯内存收集器、无 exporter** ⇒ span 唯一出口是 `StreamWriterManager`（会话流） | 65 **F-9/F-10** | 65:88-89, 551-610 | `63 §2.1` 的 Java 可观测描述**须加"仅 `develop`"限定**；⇒ **接导出层必须动内核 ⇒ 选 Rail**（`D-56`）。`00 §1` 已登记"`finance` 分支事实优先于 `63 §2.1`" |
| **D-53** | P1 | 工行版北向 SSE 的两处质量缺口：① **错误码只有一个固定值 `AGENT_INTERNAL_ERROR`** ⇒ REL 族错误分类失效，须解析 `detail` 文本；② **`latency` 字段硬编码为空串** ⇒ 未实现占位，真实时延只有 `execution_time` | 65 E-9 / §4.5 / Q-22 / Q-23 | 65:85, 448, 464 | `Q-22`（建议：我方 Rail 的 `onModelException`/`onToolException` 为主 + 解析 detail 兜底 + 对外诉求）、`Q-23`（用 `execution_time` 替代并记"该字段不可用"） |
| **D-54** | **P0** | **工行版工具函数是空壳**（`QueryBalance`/`Transfer` 均 `return new HashMap<>()`，注释逐字"外部接口调用和返回值判断已在 Rail 中处理"）⇒ **只在 Tool 层埋点会漏掉真实交易；交易审计与 BUS 族指标落点必须在 Rail** | 65 **E-10** | 65:86, 378-398 | 推翻"在工具函数前后打点就能覆盖业务流程"的常见假设 ⇒ §5.4 P-B |
| **D-55** | P1 | **框架默认值 ≠ 装配层生效值（再次命中）**：`LimitsConfig.maxIterations` 类默认 **30**，运行配置 **10**（差 3 倍）⇒ 只读其一会把"迭代超限率"算错 | 65 §4.6 | 65:486-496 | 与 §3.1 的 `isRedactionEnabled(true→false)` 同族 ⇒ **纪律：两处必须同时读**（已回写 skill） |
| **D-56** | P1 | **`AgentRail` = 官方一等埋点扩展点（10 钩子，与 Python `single_agent/rail/base.py` 对齐）**：官方自己的观测实现就是 Rail（`develop` 的 `OtelRail` 463 / `ObservabilityRail` 1,262 都是 `AgentRail` 子类）；工行版 `ExecutionLimitRail` 已在用 `SessionStreamSupport.write(OutputSchema)` 写 `tool_start`/`tool_end` ⇒ **零侵入即可拿完整 Java 侧埋点面**。⚠️ **`getPriority()`："a higher value runs before lower-priority callbacks" ⇒ 数值越大越先跑，我方要"最后跑"须设 10，不得写 100** | 65 **E-8** / §4.4 / §6.2 | 65:84, 411-430, 649-670 | ⇒ §5.4 的 10 钩子 → 我方指标族映射表；载体归属 ⇒ `Q-20` |

### 7.6 编号撞车与文档内不自洽（合并审计结论，不改源文件）

| # | 不自洽 | 实测/复算 | 本文处置 |
|---|---|---|---|
| U-1 | **`E-7` 被两个文档各用一次**：`63 §1.4` E-7 = "前台结论保持（无推翻证据）"；`65 §1.3` E-7 = "L-e 不产任何遥测" | `grep` 两文均存在同前缀同行号 | 本文拆为 **`D-44`**（前台口径）与 **`D-49`**（L-e 零遥测）；`65` 自己在 §0.3 声明"接 `63` 的 E-6 继续" ⇒ **属跨文档协商未成的编号占用** |
| U-2 | **`F-3/F-4/F-5` 被两个文档各用一次**：`62 §3.5` = 我方自身缺陷（工具内容键 **6 路**逃逸 / `openjiuwen.*` 未治理 / 秒判定）；`63 §1.4` = 上游脱敏矛盾 / 会话键 / 轮次键 | `00 §6` 最后两行同时出现两种归属 | 本文重排：**`D-06`/`D-07`/`D-20`**（`62` 的 F-3/F-4/F-5）与 **`D-25`/`D-01`/`D-03`**（`63` 的 F-3/F-4/F-5）；现行施工直接引用 D 编号与 `56 §B7` |
| U-3 | **`G-x` 三套同名不同物**（`62 §2.4` 证据缺口 / `66 §2.6` 覆盖缺口 / `63 §3.4` 治理缺口）；**`C-x` 两套**（`62 §2.3` 缺省值冲突 vs `63 §1.4` 逃逸键）；**`A-x` 三套**（`62` A1~A13 能力项 / `63` A-1~A-10 可补缺口 / `66` A-1~A-3 行动项）；**`I-x` 两套**（`64` I-64-1~4 施工推论 vs `00` I-1~I-8 不变式） | 见本文"来源与编号映射·乙"表 | 全部按 §0.2 映射表重排；`I-64-n` 与 `00 In` 撞前缀的风险在 §4.4 已显式标注 |
| U-4 | **`00 §6` 变更记录写"合并表见 `64 §9` M-1~M-13"，实测 `64 §9` 只有 M-1~M-12**（`grep -oE '^\| M-[0-9]+' 64-…` = 12 行） | 命令实测 | 本文按 **M-1~M-12** 引用；`00` 的"13"待主人复核后订正（⇒ `Q-29`） |
| U-5 | **`00 §1`/任务口径"R-1~R-20 二十条"，实测 `00 §2` 为 21 行**（R-1~R-20 + 单列的 **R-17b**） | 命令实测（`grep -oE '^\| *\*{0,2}R-[0-9]+b?\*{0,2} \|'` = 21） | 计数表述改为"**R-1~R-20 共 20 号、实有 21 条（含 R-17b）**" |
| U-6 | **`callbacks.py` 行数两说**：`62 §2.2` B4 记 **2,072**，`66 §3.4/§5.2` 记 **2,086** | 两文均为逐文件统计 | **采 `66` 的 2,086**（编号更大且为对齐远端后的实测）；两值都保留在 §2.5 B4 与 §5.6，标注来源 |
| U-7 | **L-e 主源 `.java` 数两说**：`64` 头记 **284**（499 − 215 测试），`66 附录 B` 记 **285** | 499−215=284 | **采 284**；`66` 的 285 疑为把某个非测试目录计入 ⇒ 未复核，留 §9 第 4 条 |
| U-8 | **`65 §1.1` 记 L-e `service/` = 592 文件 / 79,398 行（Java 499）**，而 `64` 头记"499 个 `.java`，其中测试 215" ⇒ 两文的"592/677/499"三个文件数并存（`65 §2.1` 又记 `documents/` 77 文件 / 5,578 行） | 口径不同：592 = `service/` 全部文件；677 = 全仓 tracked；499 = `.java` | 本文统一表述为"**`service/` 592 文件（含 499 个 `.java`，其中测试 215 ⇒ 主源 284）；全仓 tracked 677；`documents/` 77 文件 / 5,578 行（75 篇中文 MD）**" |
| U-9 | **`62` 的 audit 行数（1,500/643/2,592）与 `66` 的 audit 文件数（16 + 5）无共同口径**（前者是行、后者是文件，且"2,592"疑为含 `examples/`+`tests/`） | 复算 1,500+643=2,143 ≠ 2,592 | **本文只引用"文件数 16 + 5"与逐文件行数（`facade 291`/`attributes 278`/`emitter 222`/`context 210`）**，合计 2,592 标为**不可复现**（D-50 ②） |
| U-10 | **`64` 与 `65` 同日并行产出、编号撞车**：`65` 初稿取 `64`，因 `64` 先落地（12:46）已占号 ⇒ 顺延为 `65`，`00 §1` 两行分列 | `65 变更记录`:903 | 无技术处置，仅记为"同批并行产出须先对号"的流程教训 |
| U-11 | **`62` 附录 A 建议新增 `00` R-13/R-14/R-15，与 `64` 已占用的 R-13（低码翻案）撞号** | `64 §7` ST-8 | 主人批复**顺延为 R-14/R-15/R-16** ⇒ **已闭合**；本文按 R-13=低码、R-14=同义键、R-15=RUN-015、R-16=AGT-018 引用 |

## 8. 待裁决与挂账（五份合并去重）

### 8.1 待裁决问题（原 `62` Q1~Q8 / `63` Q-9~Q-16 / `65` Q-17~Q-24 / `64` Q-25~Q-27 ⇒ 本文 `Q-01`~`Q-31`）

| 新编号 | 原编号 | 问题 | 选项 / 建议 | 状态 |
|---|---|---|---|---|
| **Q-01** | 62 Q1 | 能否取得 **L-b 审计内核或企业版发行物**？ | ① 提供 ② 不提供则 P6 搁置 | **🟡 部分闭合**：L-b `agent-runtime/foundation/{audit,audit_v2}` **已开源并取证**（§2.6）⇒ 原问题前半已解；**企业版发行物（jar/镜像）仍未取**（BQ-06）⇒ P6 只到"字段层可开工" |
| **Q-02** | 62 Q2 | 21 条指标是否已在目标环境**实际发出**（`OTEL_ENABLED=true` 后）？ | ① 我方实测 ② 对方给样例 OTLP。建议 ①（抓 OTLP 报文落 `docs/tests/.../evidence/`） | **未决**（BQ-04）；挂账 `BK-13` |
| **Q-03** | 62 Q3 | §7.1 的**档 A/B/C 分档**是否采纳（尤其"流式键整键丢弃"）？ | ① 全采纳 ② 只做档 A ③ 待安全部门确认。建议 ① + 回写 `56 §D0` | **✅ 已批复（实质并入）**：主人「F-3/F-4/F-5 并入」⇒ `56 §B7`（同义键整组覆盖否则启动失败 / `openjiuwen.*` **62 键三档归类**，`sub_agent_url` 走**丢弃**非掩码 / `jiuwenclaw.*` 纳入 ×1000）+ `00 §3` **I-5** 补"同义键全覆盖" + `§J` **DD-25**（+3 pd） |
| **Q-04** | 62 Q4 | `jiuwenclaw.session.active` 复用 `RUN-017` 还是新登记？ | ① 复用 + `kind=session` 标签 ② 新登记。建议 ②（语义不同 + 采集路径不同：异步 observable_gauge vs 同步 GAUGE） | **未决** |
| **Q-05** | 62 Q5 | 新登记指标（stuck×2 / tool×3 / 上下文构成 / 成本 / TPOT）是否**扩 96 条目录**？ | ① 扩目录 ② 走 `61` P13 外部指标通道。建议 ①（它们是**真源指标**，非外部补齐） | **未决**；★硬约束：会破"96 行"契约测试 ⇒ **须同批改测试**（`00 §6` T0-a"目录契约测试锁定 96 行"） |
| **Q-06** | 62 Q6 | 成本族是否新增"**成本**"维度（现 7 族 RUN/REL/QLT/BUS/USG/AGT/GOV）？ | ① 新增 `CST-` 族 ② 挂 `RUN-` 下。建议 ①（成本是经营口径，混进运行性能会污染 `sub_dimension`） | **未决** |
| **Q-07** | 62 Q7 | 轨迹 v2 事件是否**全量接入**（含 span 数增长的容量代价）？ | ① 全量 ② 只接压缩/窗口提交两类 ③ **先压测再定** | **未决**（建议 ③，按 §6.5 P4） |
| **Q-08** | 62 Q8 | `D-18`/`D-19` 两处映射错配是否立即施工？ | ① 立即 ② 与目录扩项同批。建议 **F-2 可立即**（落点 `AGT-016` 已存在）、**F-1 须同批**（需先有新落点） | **✅ 已批复入账**：`00 §2` **R-15**（`skill.token.usage`→RUN-015 作废）/**R-16**（`skill.error.count`→AGT-018 作废）；施工仍待排期 |
| **Q-09** | 63 Q-9 | 是否下载第五仓 `agent-runtime-java`？ | ~~建议不下~~ | **✅ 已作废/已闭合**：主人已下载 ⇒ 取证见 §3.4；原判断"可观测/治理已全在 L-d/L-f"部分成立，但**不下会漏断链与正文逃逸两个风险源** |
| **Q-10** | 63 Q-10 | `D-01`/`D-03` 键归一的落法 | ① profile `alias_groups`（零代码）② 采集侧建映射表 ③ 都做。建议 ①（归一属"语义映射"职责，**不得下沉到采集内核**，撞 `00` R-4） | **✅ 建议已被 `56 §B7` 实质采纳**（profile 键组展开） |
| **Q-11** | 63 Q-11 | `D-05` usage 双写认哪一套？ | ① 认新（`input_tokens`/`output_tokens`）② 认旧 ③ 都收去重。建议 ①（Java 侧语义是"新增新键、保留旧键兼容"，新键是方向；且 `RUN-011/012` 的 `rename_canonical_to` 已指向 `gen_ai.client.token.usage`，与键名解耦） | **未决** |
| **Q-12** | 63 Q-12 | `D-04` `cost.total`（实为 duration_ms）挂哪？ | ① 挂时长类（按值语义）② 挂成本类（按名）③ 丢弃。建议 ① + profile 注释标"**键名欺诈，勿按名解析**"；★ 96 条里**没有成本类** ⇒ 按名映射无目标可挂，会直接落 `UNMAPPED` | **未决** |
| **Q-13** | 63 Q-13 | 是否采纳 **M-1**（改 `OtelSdkFactory` 加处理器注入）？ | ① 采纳（上报端治理）② 不采纳（M-3，治理全在 collector）③ 先不采纳、留扩展位。建议 **②/③**（两处治理会口径分裂、威胁 I-5 双向测；且信创 200MB Jar 限额） | **未决**；★ 须登记"**若出现『正文不得离开进程』类硬合规要求，则 M-1 是唯一出路**" |
| **Q-14** | 63 Q-14 | `D-24`（`GOV-016` vs `BankToolAuditRail` 明文打参）如何处置？ | ① 禁用该类 Rail ② 改用我方 `ObsAuditRail` + 消费侧脱敏 ③ 接受明文只做入库脱敏。建议 ②（① 会丢掉"模型原始意图 vs 改写后调用"证据） | **未决** |
| **Q-15** | 63 Q-15 | 是否采纳 `touchstone` 的 **6 条 Java/Spring 专项**进我方闸门？ | ① 全采纳 ② **择采**（`SPR-TX-001` 事务静默失效 + `JAVA-EQ-001` 相等比较 + `JAVA-EXC-001` 吞异常）③ 不采纳。建议 ②（这三条是"看似正确、静默失效"类，与银行业务风险等级匹配；其余偏风格，噪声可能大于收益） | **未决** |
| **Q-16** | 63 Q-16 | 是否引入 `exclude_names`（按 span 名精确排除）到我方 `ingest_filter`？ | ① 引入 ② 不引入。建议 **①，但必须带台账**（I-2：对方的排除是静默的，我方不能照抄这一点） | **未决** |
| **Q-17** | 65 Q-17 | **工行版真实凭据泄漏如何处置？**（`D-26`） | ① 仅内部记录 ② 上报 openJiuwen 组织/工行 ③ **同时上报 + 我方留档**。建议 ③：Key 已在公开仓分支上，**应视为已泄漏**须轮换；同时**不得把明文复制进本仓任何文档** | **未决（合规/安全，优先级最高）** |
| **Q-18** | 65 Q-18 | 是否按 **P-A → P-B → P-C** 顺序施工？ | ① 全做 ② **先做 P-A+P-B** ③ 只做 P-A。建议 ②（P-C 跨 219 提交 + 目录重构，应单独立项） | **未决** |
| **Q-19** | 65 Q-19 | `agent-core-java` 的**分支历史异常**是否花成本查清？ | ① 查清 ② **以文件级差集为准、不深挖** ③ 直接改用 gitlink `aa630253` 为唯一基线。建议 **②③ 并用** | **未决**（与本文 §0.2 误证教训同批，纪律已固化） |
| **Q-20** | 65 Q-20 | **P-B 的 `ObservabilityRail` 放哪一层？** | ① `a2a_service`（工行版仓内）② 我方独立 jar 由对方引入 ③ 放进 `52` 的 `bank_obs` 扩展包。① 侵入对方仓、② 需对方配合、③ **与我方现行载体定案（`52`/`59`）一致** | **未决（载体归属，须拍板）** |
| **Q-21** | 65 Q-21 | **`D-32` A2A provider 单例竞争**（我方与 `agent-solution` 中间件同 JVM 时互相覆盖） | ① 我方让位 ② 我方统一接管 ③ **不同进程部署规避**。建议 ③ 优先；若必须同进程须明确"谁注册" | **未决** |
| **Q-22** | 65 Q-22 | **北向错误码只有 `AGENT_INTERNAL_ERROR` 一个值** ⇒ REL 分类失效 | ① 接受 + 解析 `detail` ② 要求对方扩展错误码 ③ **我方 Rail（`onModelException`/`onToolException`）补**。建议 **③ 为主 + ① 兜底**，② 记为对外诉求 | **未决** |
| **Q-23** | 65 Q-23 | 北向 `latency` **恒为空串** | ① 忽略 ② **用 `execution_time` 替代** ③ 要求对方实现。建议 ② + 记录"该字段不可用"避免误用 | **未决** |
| **Q-24** | 65 Q-24 | 是否把 **S-1~S-4（+`66` 的 S-5）** 正式并入 G-SEC/G-SCAN 门？ | ① 并入 ② **先做 S-1/S-2**（S-1 明文凭据、S-2 非回环 IP 必须硬失败；S-3/S-4 先警告观察一轮）③ 另立新门 | **未决** |
| **Q-25** | 64 Q-25 | ~~银行客户实际会拿到哪条线？~~ → **已大幅收窄**：`jiuwenclaw` 是旧一代（0.1.x）、`dev-stable` 是新一代（0.2.3），观测台**从未合入企业主干** ⇒ 现有"载体 = dev-stable 本体"（`59 §2`）**判断成立，不必重做** | 只剩一个确认动作：向客户/对方确认交付物是 **0.2.x 主干** 还是 **`dev/enterprise_kub` 长寿交付线**（后者会带 0.1.x 埋点 + 自建观测台） | 🟡 **待外部确认**：若答 `enterprise_kub` ⇒ `00` R-13、§4 与 `59 §2` 载体须按 0.1.x 重核，粗估 **+6~10 pd**；答 0.2.x ⇒ 零额外 |
| **Q-26** | 64 Q-26 | ~~企业线有 Tempo + Trace/Token 页，我方口径怎么定？~~ → **重叠面不成立** | 对外口径按 **`00` R-20** 措辞执行："差异化在存储/准入/治理/台账，展示面亦无重叠（对方主干无自建观测台）" | 🟡 **只需在 `53` 对外段落加一句限定，无施工项**（挂 `BK-18`） |
| **Q-27** | 64 Q-27 | 是否把 `dev/enterprise_kub`（0.1.x 交付线）纳入常读取证仓？ | ① 纳入并补一节 0.1.x 埋点差异（+2~3 pd）② **不纳入，仅留本文 §5.6/§5.7 结论**。建议 ②（等 Q-25 客户答复） | **未决** |
| **Q-28** | **本文新增** | **`62`~`66` 的退休时机**：本文已吸收其内容，但五份原文按指示未改未删 ⇒ 何时加"已由 `70` 吸收"失效标记 / 是否退休 | ① 主人复核 `70` 后同批退休 ② 长期并存（双真值风险） | **待主人裁定**（建议 ①；并存期间 `00 §1` 仍列五份为权威，**不新增第 6 份权威**） |
| **Q-29** | **本文新增** | `00 §6` 的"**M-1~M-13**"与 §1 的"R-1~R-20 二十条"两处计数与实测不符（实为 M-1~M-12 / 21 条含 R-17b） | ① 主人订正 `00` ② 由本文代为勘误 | **待裁定**（本文只登记不自改 ⇒ §7.6 U-4/U-5） |
| **Q-30** | **本文新增** | **四元组的"版本"字段有 4 处未取证**：`agent-core`、`agent-runtime`、`agent-core-java@finance`/gitlink、`agent-studio` ⇒ §1.1 表中标"—" | ① 下轮补测 `pyproject.toml`/`pom.xml` 版本 ② 接受"—" | **未决**（不补齐则 §0.1 的四元组在该 4 行不完整，须显式承认） |
| **Q-31** | **本文新增** | **24 仓逐仓名-数对账未完成**：`62 C.5` 与 `64 §5.1` 的命名并集为 25（`agent-os` vs `agentos` 疑同一仓两名；`model-router`/`agent-tools` 未进 `64` 裁决表；`.gitcode` 是否计入"仓"未定） | ① 下轮 `git ls-remote`/组织页复核并统一命名 ② 保留两说 | **未决**（⇒ §1.3 注、§9 第 3 条） |

### 8.2 挂账与行动项（原 `64 §7` ST-x、`64 §6` 回写表、`66 §4.2` A-x ⇒ 本文 `BK-nn`）

| 新编号 | 事项 | 原编号 | 状态 |
|---|---|---|---|
| BK-01 | 低码载体误判（`59 §6.1` 把"低码"等同代码式 SwarmFlow）→ 下 `agent-studio` 实测得到 §4 全案 | 64 ST-1 | ✅ 已闭合（`59 §6.1` 已加失效标记） |
| BK-02 | "企业观测前端闭源"论据错误 → 已勘误为"开源但能力极窄" | 64 ST-7 / 62 C-2 | ✅ 已闭合 |
| BK-03 | `60` 低码可行性行 + 双框架 plan T6 + 七仓整合 Spec | 64 ST-9 | ✅ **已闭合**：`60` v1.3 已按路线 A 重算，plan v1.2 已排二期；`71/72` 统一纳入四路线，专项用例 OJ-STUDIO 6 条明确二期 |
| BK-04 | 分支盲区两次踩坑（只看默认分支 / 用浅克隆 `merge-base` 当证据）→ 纪律固化 | 64 ST-10/ST-11 | ✅ 已闭合（本文 §0.1 第 2 条、§0.2） |
| **BK-05** | **对齐 `dev-stable` 到远端 `c5f80312`**：`git fetch --depth=1 origin dev-stable` + `git checkout dev-stable && git pull --ff-only`；对齐后**复核 `62`/`63`/`66` 中所有 `dev-stable` 行号引用**（跟踪文件数已 3861 → **4091**；`telemetry/` 7,008 → 7,045；`audit.py` 217 → 240） | 66 限-1 / A-1 | ⏳ **待执行（阻塞所有行号级引用）** |
| BK-06 | Boot 4.0.x vs 3.5.5 版本差 + OTel 须钉 1.64.0 ⇒ 我方引入 OTel/gRPC 前先在 `56` 依赖清单做版本仲裁 | 64 ST-6 / `D-37` | ⏳ 挂账 |
| **BK-07** | **审计规则中心（CRUD + `/export` 启动拉取）纳入我方对标清单**；下一轮专项取证 `AuditRulesTab.tsx`(299) + `AuditLogTab.tsx` + React 4 页（对我方产品设计价值最高，BQ-25） | 66 A-3（部分完成） | ⏳ 挂账 |
| BK-08 | **真做 NTP 挂账给 `54`**（本期只做可观测不就地修正：I-8 + `56 §E4` 入库自检已落地） | `00 §6` 批复③ / `D-35` | ⏳ 挂账 |
| BK-09 | `55 §4.1` `system_key` 判定链加"低码侧走 `space_id`+`business_id`"分支 + `56 §D0.1`/`§D2` 低码转换器掩码插入点④ + 会话键第 4 条归一时点 | 64 §6（批复后已改） | ✅ **已落地**（`56 §A1` 加 `upstream_system_code` 列、`§A2` 判定链插第 2 步"带未知编号不得回退猜"、`§H` 4 条追加交付项、`§J` **DD-20~DD-24**） |
| BK-10 | `agent-studio` HEAD 比其他仓旧两月 ⇒ 施工前重新 `git pull` 并对 `trace_summary`/`trace_detail` 两张表做**结构 diff** | 64 ST-5 | ⏳ 挂账 |
| BK-11 | 多副本处置：`D:\temp\jiuwenswarm`（改名前旧副本，工作区 1,383 文件、unborn）可回收但**本轮不动手**（个人目录、非本仓）；`D:\GitHub\_arj-icbc`（worktree）**保留至施工结束**，**其内工行版凭据证据在轮换前不得扩散** | 66 §2.5 | ⏳ 挂账 |
| BK-12 | partial clone 副作用（`remote.origin.promisor` + `partialclonefilter`）**保留**；回滚命令：`git config --unset remote.origin.promisor && git config --unset remote.origin.partialclonefilter`（移除会使缺对象直接报错） | 66 §0.4 | ℹ️ 留痕备查 |
| BK-13 | 21 条指标运行期实测：搭环境跑 `OTEL_ENABLED=true` + 流量，抓 OTLP 报文落 `docs/tests/.../evidence/` | 62 Q2/BQ-04 | ⏳ 挂账（= `Q-02`） |
| BK-14 | T0 用例增量：`56 §B7` ⇒ T0 用例新增 **TC-KEY 组 10 条（80 → 90 / 11 组）**，按 `AGENTS.md §1` 已同批完成 | 64 ST-13 / `00 §6` | ✅ 已闭合（`64 §7` 原记"≥8 条（80→≥88）"被 `00 §6` 的实测 10 条覆盖） |
| BK-15 | `62` 附录 A 对 `00` 的三条建议（同义键 / RUN-015 / AGT-018）+ I-5 补充 **全部入账**（撞号顺延为 R-14/R-15/R-16） | 64 ST-8 / `00 §6` | ✅ 已闭合 |
| **BK-16** | **G-OTEL-1 闸门需再加一条判据**：`enterprise_kub` 的 Collector 配了 `filter/drop-session`（正则丢 `jiuwenclaw.session.*`）⇒ 若接该发行物，**§6.6 P5 想吸收的会话指标会被静默丢掉**，须与"管道存在/端点分叉"并列检查 | `D-33`/`D-34` + §5.7（本文新增） | ⏳ **新增挂账** |
| BK-17 | 低码第二条 ingest 通道的路线选择 ⇒ **已批复走 A** ⇒ `56 §D2` 插入点④ + `§H` 追加 6-9 pd | 64 §3.5/ST-9 | ✅ 已闭合（余 BK-03） |
| BK-18 | `53` 对外段落加一句 R-20 限定（"对方主干无自建观测台"） | 64 Q-26 | ✅ 已闭合：`53 §2.4/§6.1` 已明确旧 `dev/enterprise_kub` 仅作参考，现行整合指向 `71/72` |

---

## 9. 未能安置的条目（待并批处理）

> **规则**：任何一条带 `文件:行号` 证据的事实，若本文放不下，逐条列在这里并注明原出处，**不静默省略**。以下每条都经自查确认为"内容仍在源文件中、本文只给指针或未展开"。

| # | 未安置内容 | 原出处 | 为何未安置 | 建议落点 |
|---|---|---|---|---|
| 1 | `62 §C.4`「对本文正文的修正」四行对照表（§0 B-1 / §0 B-2 / §2.2 B5 / §4.2 P6 / §3.2 第 12 行的"原表述 → 修正为"） | `62:770-778` | 本文直接采用**修正后口径**（§2.6、§6.7），未复制"原表述→修正"的对照过程（该过程只在 `62` 内部有意义） | 若退休 `62`，把该表并入 `00 §2` 历史备注或本文 §9 附 |
| 2 | `62 §C.5` 的仓库元数据（`agent-solution` 1,906 提交、`agent-core-java` 5.41K star、`agent-studio` 7.22K star、`agent-runtime-java` 29 star、"最新提交 1d"等页面信息） | `62:786-796` | `64 §5.2` 已判"star 数与'最新提交 1d'这类页面元信息会随时间失真"⇒ 无分析价值，仅当时用于下载优先级 | 不安置（保留在 `62` 原文作历史） |
| 3 | 24 仓逐仓名-数对账（`agent-os` vs `agentos`、`model-router`、`agent-tools` 的裁决行） | `62:784-796`、`64:154-162` | 两文并集 25 条与"24 仓"总数不一致，无法在不重跑 `git ls-remote` 的情况下裁定 | ⇒ `Q-31`；下轮以组织 API 为准逐条补进 §1.3 |
| 4 | `L-e 主源 .java = 284 还是 285` 的裁定依据 | `64:9`（499−215=284）、`66:728`（285） | 本文采 284，但**未复跑计数命令验证 `66` 的口径差异**（差 1 个文件，可能是 `package-info` 或生成类） | ⇒ `BK-05` 之后重跑；不影响"零遥测"结论 |
| 5 | `62 §6 证据索引`中未被他文重复、本文正文也未展开的行号：`codex/bridge.py:355`（`native_traceparent`）、`rollout_trace.py` 285 行、`span_registry.py:61,76,123`、`enrichment/tokens.py:246`、`messages.py:290`、`skills.py:146`、`L-a runtime.py:941 区` | `62:647-676` | 本文 §2.4/§2.5 只保留了能力结论与关键行，逐文件行号未全搬 | 全部保留在**附录 A**（证据索引原样收录） |
| 6 | `63 §6 证据索引`的 24 行"文件 → 本文引用处"映射（含 `OtelEnvProperties.java` 263 行、`TraceContextCarrier.java` 325 行、`GovernanceConfig.java` 572 行、`mobile_bank.py` 347 行、`lifespan.py` 324 行、`spans_to_records.py` 207 行的完整路径） | `63:746-773` | 正文只引类名与关键行 | 附录 A 全量收录 |
| 7 | `65 §8.2` 关键源文件行数表（`AgentRail.java` 238、`AgentCallbackEvent.java` 48、`NorthboundStreamProcessor.java` 329、`NorthboundSseMapper.java` 49、`VersatileInterruptRail.java` 275、`ExecutionLimitRail.java` 131、`LimitsConfig.java` 59、`EDPTools.java` 151、`RedisTaskStore.java` 94、`application.properties` 38/14、`deploy.properties.example` 76、`逻辑架构.md` 177、`MiddlewareProperties.java` 369、`ExternalAuditPolicy.java` 45） | `65:780-798` | 正文已引其结论；表格原样搬入附录 A（不丢） | 附录 A |
| 8 | `65 附录 A` 的 **64 个可观测/安全相关源文件名清单**（安全/鉴权主体 40+ 类名、审计/观测 3 项、示例 3 组） | `65:810-816` | 文件名列表无行号证据，但**门禁与代码走查时要用** ⇒ 搬入附录 B 全量 | 附录 B |
| 9 | `65 附录 B.1` 的 `a2a_service` **60 个 Java 文件分组清单**（入口/路由、EDPAgent 主体、北向 API、流处理、工具、Rail、配置、编排、公共、测试件）与 B.3 `versatile_adapter` 8 个文件 | `65:822-848` | 搬入附录 B（`Executor` 758 行等关键规模信息保留） | 附录 B |
| 10 | `65 附录 C` 的 `finance` vs `develop` 可观测文件差集明细（仅 `finance` 有 21 项、仅 `develop` 有 50 项的**逐文件名**） | `65:852-864` | §5.2 已给差集结论与分组，逐文件名过长 ⇒ 搬入附录 B | 附录 B |
| 11 | `66 §0.3` 的 11 个取证脚本用途表（`audit_7repos*.py`、`branch_cmp.py`、`branch_meta.py`、`branch_3line.py`、`branch_enterprise.py`、`fetch_devstable.py`、`export_entkub.py`、`export_devstable_obs.py`）与 `tmp/debug/ent_kub/` 导出产物（14 + 4 个文件） | `66:41-53, 676-680` | 搬入附录 E（复跑索引） | 附录 E |
| 12 | `66 附录 B` 的**主源/测试双列**命中数（七仓 × 13 列，含 `agent-core` `otel-word` 30/12、`agent-solution` 43/24 等本文 §0.4 未展示的列） | `66:722-734` | §0.4 只搬主源列 ⇒ 双列全量进**附录 F** | 附录 F |
| 13 | `66 §2.4` 的"多份 clone 定性 + `agent-studio` 独立复核 + `agent-solution` 分支覆盖 + 时效对照"四项合一的 `audit_7repos_depth.py` 明细 | `66:45, 263-295` | §0.6 只保留两副本的处置结论，未保留中间判定过程 | 附录 E 指针 |
| 14 | `56 §B7`/`§F1`/`§D2`/`§E4`/`§A1`/`§A2`/`§H`/`§J DD-20~DD-25` 的**实现级细节** | `56`（未属本次五份合并范围） | 本文只在"落点"列引用，不复制 T0 详设正文（避免造第二份真值，`00 §6` 0926 批复 M-8 同一原则） | 保持指向 `56` |
| 15 | `63 §2.2.1` 的 `OtelTrajectoryProperties` 开关族与 `TrajectoryLinkAutoConfiguration` 的完整条件表达式原文 | `63:200-207, 307` | 本文只保留 `openjiuwen.service.trajectory.link` 键名 | 施工时读 `63 §2.2.1` |
| 16 | `64 §5.1` 的"组织页 + `/api/v5/orgs/openJiuwen/repos` 实测"调用方式本身（API 端点） | `64:152` | 本文 §1.3 只给裁决结论，未保留 API 取数路径 | 附录 E 补一行端点 |

> **自查结论**：`62`~`66` 的**全部 50 个二级标题**已在本文找到落点（映射表见 **附录 D**）；上述 16 条是"标题已覆盖、但明细仍以指针形式保留在源文件"的部分，**其中第 5/6/7/8/9/10/11/12 条将在下一批直接搬入本文附录 A/B/E/F**（本批已搬的以附录 A/B/E/F 为准，未搬的逐条列此，符合"不许静默省略"）。

---

## 附录 A · 证据索引与关键源文件（合并五份）

### A.1 Python 侧（源 `62 §6`:647-682）

| 主题 | 文件 | 关键行 |
|---|---|---|
| L-a 配置缺省 | `agent-core/…/extensions/observability/config.py` | 全文 69 行（`max_attributes=200`、`attribute_value_max_length=40960`、`redact_*=False`） |
| L-a 属性权威表 | `…/extensions/observability/semconv.py` | 247 行；`session.id` @**:238**；`gen_ai.tool.call.*` @:89-90；`openjiuwen.*` @115,159（族 62 键） |
| L-a 脱敏 | `…/extensions/observability/redaction.py` | 全文 60 行（`sha256:` + `truncate`） |
| L-a 后端投影 | `…/extensions/observability/backend_projection.py` | **文件头注释**（SpanProcessor 不能改只读属性）+ `:44-70` |
| L-a span 创建 | `…/extensions/observability/callback_handler.py` | `:737`(tool) `:941`(llm) `:1243`(reasoning) `:751-753,789-791`(内容键) |
| L-a 轨迹事件 | `…/extensions/observability/trajectory_events.py` | 全文 223 行（`schema_version=2`、`context.window.commit`） |
| L-a 压缩桥 | `…/extensions/observability/context_compression_handler.py` | 全文（四态、`compaction.completed`）`:59,66` |
| L-a 跨度与会话 | `…/extensions/observability/span_context.py` | `:79`(ActiveSpanTracker) `:145,166,308` `:61` `:481`(`_root_registry`) `:706-721` |
| L-a 装配与需求 | `…/extensions/observability/runtime.py`、`demand.py` | `runtime.py:941 区`、`demand.py` 全文 |
| L-a 文件导出 / OTLP 编码 | `file_exporter.py`、`otlp_codec.py` | `:52-120`、`:42-59`（`_fix_hex_ids`） |
| L-a span 命名 | `…/harness/observability/run_span.py` | `:41-68`（`agent.{mode}.{sid}`） |
| L-a harness rail | `…/harness/observability/rail.py` | `:479` `:656` `:781` `:869` `:1004` |
| L-a 团队 | `…/agent_teams/observability/__init__.py`、`monitor_handler.py`、`rail.py` | `__init__` 成对挂载说明；`monitor_handler.py:393,433,481,517,599` |
| L-a 第三方桥 | `…/codex/bridge.py`、`otel_receiver.py`、`rollout_trace.py` | `bridge.py:355`(traceparent)；`otel_receiver.py:113`；`rollout_trace.py` 285 行 |
| **L-a 无 metrics/logs** | 全仓 grep | `get_meter\|create_counter\|MeterProvider\|OTLPMetricExporter` = **0**；`LoggerProvider\|OTLPLogExporter` = **0** |
| L-c 指标目录 | `jiuwenswarm/jiuwenswarm/telemetry/metrics.py` | **`:37-77`**（21 条全表） |
| L-c 属性表 | `…/telemetry/attributes.py` | 全文 66 行（`gen_ai.tool.arguments` @:25、`gen_ai.context.*` @:41-46） |
| L-c 审计接线 | `…/telemetry/audit.py` | 全文 **217 行（远端 240）**（UA/EVT、6 SUBMDL、中间件、`is_enterprise()` @:47,125,176） |
| L-c 会话与 stuck | `…/telemetry/session.py` | `:62-63`(300000/30) `:232` `:268,276` `:301`(state+reason) |
| L-c provider | `…/telemetry/provider.py` | `:46`(ProviderBundle) `:102-123`(Resource 冲突) `:337`(`/v1/{signal}`) |
| L-c 扩展点 | `jiuwenswarm/extensions/sdk/telemetry_provider.py`、`base.py` | `telemetry_provider.py` 全文 25 行 |
| L-c 配置 | `…/telemetry/config.py` | `:194-322`（全部 `OTEL_*`）；**`:298` 默认服务名仍为 `"jiuwenclaw"`** |
| L-c 富化 | `…/telemetry/enrichment/{callbacks,messages,skills,tokens}.py` | `tokens.py:246` `messages.py:290` `skills.py:146`；`callbacks.py` **2,086（`62` 记 2,072）** |
| L-c 跨度注册 | `…/telemetry/span_registry.py` | `:61` `:76` `:123` |
| L-b foundation 位置 | `jiuwenswarm/pyproject.toml` | **`:23`**（`…@git+…/agent-runtime.git@develop#subdirectory=foundation`） |
| L-b 审计字典 | `agent-runtime/foundation/openjiuwen_runtime/foundation/audit/constants.py` | 全文（HEADER 11 / CONTENT 15 / REQUIRED 9 / `RSPCD` 7 / LEVELS / NTP 三参数） |
| L-b 审计 SDK 规模 | `foundation/audit/` 16 文件 + `audit_v2/` 5 文件 | `facade 291` / `attributes 278` / `emitter 222` / `context 210` / `schema` / `validator`；**v2 走 HTTP** |
| L-b 前台 | `applications/observability/web/`（React+Vite+Tailwind+i18n，Apache-2.0） | `services/api.ts` 仅 `LokiApi.queryRange`；页面 `AuditLogTab.tsx` + `PlaceholderTab.tsx` |
| L-b EE 部署栈 | `deploy/jiuwenswarm-ee/` | **28 handler + 24 模板**（`otel`/`loki`/`observability`(端口 5274)/`link-mtls`/`rabbitmq`/`minio`/`nfs-sc`） |
| L-b 运行时诊断 | `applications/agent_runtime/…/evaluation/` | 1,416 行（`collector 253`+`evaluator 255`+`llm 319`+`rules 422`+`state 162`+`__init__ 5`） |
| **我方**目录 | `src/main/resources/observability/metric-catalog-v1.yaml` | 96 条；`RUN-015`/`AGT-016`/`AGT-018`/`RUN-017`/`REL-016` 全文已核 |
| **我方**映射 | `observability/backend/src/main/resources/semantic-mapping/openjiuwen-v1.yaml` | 57 行（10 条映射）；**错配在 `:30-32`、`:33-35`，空维在 `:53 value_formats: {}`** |
| **我方**collector | `observability/otel-collector/config-demo.yaml` | `:21-33`(trace) `:35-38`(log) `:41-49`(metric 6 删除) `:63-66`(insert)；**`:21-49` 证明无 `span.events` 语句** |
| 本轮导出物 | `tmp/debug/attrkeys.txt`（293 行全部属性常量）、`catalog_dump.txt`（96 条） | 复跑见附录 E |

### A.2 Java 侧（源 `63 §6`:746-773、`65 §8`:762-798）

| 证据 | 位置 | 引用处 |
|---|---|---|
| `agent-solution/README.zh.md`（分层与依赖坐标） | `D:\GitHub\agent-solution\README.zh.md:9-13, 26-31, 72-147` | §1.1、§3.4 |
| `OtelAutoConfiguration.java`（196 行） | `common/agent-runtime-ext-java/…/middleware/otel/` | §3.2.1 |
| `OtelEnvProperties.java`（263 行，含 `isRedactionEnabled(false)`）`:224-240` | 同上 | `D-25`、§3.1 |
| `OtelSdkFactory.java`（83 行，SpanProcessor 链） | 同上 | §3.2.1、M-1 |
| `SessionIdSpanProcessor.java`（49）/ `TurnIndexSpanProcessor.java`（88） | 同上 | `D-01`/`D-03` |
| `OtelCompatSpanExporter.java`（124，双写 + `start_time`/`end_time`） | 同上 | `D-05`、`D-35` |
| `OtelTracerConfig.java`（391，Builder 默认 `true`/`4096`；`:59,74,187,190`，细粒度 `:62-72`） | `D:\GitHub\agent-core-java\core\…\extensions\tracerotel\` | `D-25` |
| `SemConv.java`（215）/ `ObservabilitySemConv.java`（241） | 同上、`…/agentteams/observability/` | §3.1、`D-46` |
| `AuditEventCollector.java`（346，`SUMMARY_LIMIT=200`、`BUFFER_TIMEOUT_MS=600000`；`:134,135`） | `…/middleware/trajectory/audit/` | `D-22`、§3.2.2 |
| `TraceContextCarrier.java`（325，24h TTL / 从右锚定）+ `TraceIdentityFilter`(198) + `W3cTraceIdGenerator`(35) | `…/middleware/trajectory/identity/` | §3.2.2（B-5） |
| `AuditEvent.java`(44) / `AuditSink.java`(21) / `GovernanceAuditor.java`(76) / `LoggingAuditSink` | `common/agent-bus/agent-gateway/…/gateway/{obs,governance}/` | §3.2.3 |
| `RegistryObservabilityConfig.java`(250) + `V7__feat015_registry_entry_governance.sql` | `…/registry-discovery-center/` | §3.2.3 |
| `GovernanceConfig.java`（572，三域 + `mergeScenarioConfig` @`:122`） | `common/agents/edp-agent-java/engine/…/edp/config/` | §3.2.4 |
| `trace_profiles.yaml`（185，3 profile / 15 维，Java 差异注释 `:144-154`） | `common/agent-evolve/evoagent-adapter/deployment/config/` | §3.2.5 |
| `spans_to_records.py`（207，profile 模式 + legacy） | `…/evoagent-adapter/src/agent_adapter/trace_source/` | §3.2.5 |
| `trace_attribution.py`（491，`Attribution{skill,source,confidence,candidates,misuse}`） | `…/evoagent-adapter/src/agent_adapter/` | §3.7（B 档） |
| `BankToolAuditRail.java`（55，`PRIORITY=120` + 明文打参 `:45,53`） | `common/example/bank-intent-routing-a2a-demo/bank-demo-common/` | `D-24`、§3.2.6 |
| `otel_span_helper.py`（143） | `common/agents/edp-agent-python/` | §3.2.6 |
| `log_rail.py`（407，`cost.total`=duration_ms `:166,317` / `ttft_ms`） | `common/agents/edp-agent-python/rail/` | `D-04`、`D-03` |
| `log_correlation.py` / `log_call_identity.py`（四标识统一注入，**实证 26 处漏 context**） | `common/agent-runtime-ext-python/agent_runtime/{bootstrap,adapters}/` | §3.7 |
| `mobile_bank.py`（347，`tenant_id` 从 path 解出） | `…/adapters/inbound/rest/` | §3.6 对标物 |
| `lifespan.py`（324，SDK 嵌入纪律） | `…/agent_runtime/bootstrap/` | `D-39` |
| `.touchstone/standards.yaml`（337，15 规则 + 6 条 Java 专项）+ `.workflow/touchstone-gate.yml` | `D:\GitHub\agent-solution\.touchstone\` | §3.2.7、`Q-15` |
| Release Note v0.1.0 / v0.1.1（**200MB 限额**、追踪默认关闭、金融定向） | `D:\GitHub\agent-solution\ReleaseNote\` | `D-38` |
| `documents/zh/2.开发指南/逻辑架构.md`（177 行，**`Observability/OTEL = ⏳` 在 `:127`**） | `agent-runtime-java` | `D-49` |
| `…/a2a/client/A2APropagationHeaderRegistry.java`（`@since 0.1.2`；`:13-44,69-88,139`；`:26`） | `service/agent-service-app/…/controller/` | `D-32` |
| `…/adapters/common/external/ExternalAuditPolicy.java`（45，`DEFAULT_AUDIT_ENABLED=true` `:12-31`） | `agent-runtime-java` | §3.4 |
| `…/adapters/common/middleware/MiddlewareProperties.java`（369；`:25-37,92-96,129,142-154`） | `agent-runtime-java` | §3.4 |
| `…/QueryIngressSupport.java`（`:35,52,92,159-167`）/ `JiuwenCoreAgentHandler.java`（`:90,18,295-301,325-353`） | `agent-runtime-java` | `D-01`/`D-12` |
| `DecoratingRemoteClient.java:19,39,42` / `DecoratingMcpClient.java:20` / `pom.xml:65-67,205-206` | `agent-runtime-java` | §3.4、`D-37` |
| `core/singleagent/rail/AgentRail.java`（238）/ `AgentCallbackEvent.java`（48） | `agent-core-java@develop` | `D-56` |
| `agents/EDPAgent/stream/NorthboundStreamProcessor.java`（329）/ `NorthboundSseMapper.java`（49） | `icbc_shanghai` | `D-53`、§5.3 |
| `EDPAgent/rail/VersatileInterruptRail.java`（275）/ `ExecutionLimitRail.java`（131）/ `IterationLimitRail`(47) / `MCPInterruptRail`(60) / `RedisInterruptRail`(60) / `SessionStreamSupport`(17) | `icbc_shanghai` | §5.3、`D-56` |
| `EDPAgent/config/LimitsConfig.java`（59）/ `tool/EDPTools.java`（151）/ `tool/QueryBalance.java`(45)/`Transfer.java`(45) | `icbc_shanghai` | `D-54`/`D-55` |
| `common/RedisTaskStore.java`（94）/ `orchestrator/Executor.java`（**758**） | `icbc_shanghai` | 附录 B |
| `a2a_service/src/main/resources/application.properties`（38，**P0 凭据在此**）/ `versatile_adapter/…/application.properties`（14，**内网 IP 在此**）/ `config/deploy.properties.example`（76，`:42`） | `icbc_shanghai` | `D-26`/`D-27`（**保持掩码**） |
| `finance` 的 `core/session/tracer/Tracer.java`（`init()` 硬编码）/ `TracerHandlerName.java`（2 值枚举）/ `SpanManager.java` | `agent-core-java@finance` | `D-52` |

### A.3 分支与代次（源 `66 §5`:617-680、`64 §5.3`）

关键文件行数：`jiuwenswarm/telemetry/audit.py` 240 · `provider.py` 392 · `enrichment/callbacks.py` **2086** · `deploy/observability/otel-collector-config.yaml` 70（**Langfuse 栈，含硬编码 Basic Auth**）· `deploy/observability/README.md` 253 · `docker-compose.yml` 182 · `upload_traces_to_langfuse.py` 227 · `deploy/templates/otel.template.yaml` 152（K8s DaemonSet 三路 pipeline）· `prometheus.template.yaml` 223 · `tempo.template.yaml` 132 · `deploy/observability_handler.sh` 109 · `observability/src/jiuwenclaw_observability/server.py` 250 · `schema.py` 265 · `db.py` 103 · `observability/web/src/pages/observability/{TraceTab 893, TokenUsageTab 570, AuditRulesTab 299}` · `services/api.ts` 430。
分支基线速查：`agent-runtime-java` = `develop`/`41e8543b`（`main` `1d95269e`；`0.1.0` `3670a444`、`0.1.1` `1b6970bb`、`0.1.2` `d722b6e4`；`icbc_shanghai` `4261937d`；敏感信息 5 条 `247bd442`/`30b9494a`/`d80fa481`/`58a4e26d`/`863c8d53`；`fix/core-0.1.16-release-await-20260920` `03468b5b`；`for-core-dev` `544b1275`）· `agent-studio` = `develop`/`ba3826e` · `agent-core-java` = `develop`/`2347d386`、`main`/`a4693d99`、`finance`/`664cd327`、gitlink `aa630253` · `jiuwenswarm` = `dev-stable`/`f38d72ba`→`c5f80312`、`dev/enterprise_kub`/`ea98feca`、`main`/`ce25a7b61`、`enterprise-0.1.0.beta06_v2`/`668d6f169`、`enterprise_dev`/`1184bc3b`。

---

## 附录 B · 工行版与分支清单（源 `65` 附录 A/B/C、`65 §2.6`）

### B.1 `agent-runtime-java` 14 条远端分支全景

| 分支 | SHA | 日期 | 说明 |
|---|---|---|---|
| `develop`（HEAD） | `41e8543b` | 2026-09-23 | 主线 |
| `0.1.0` / `0.1.1` / `0.1.2` | `3670a444` / `1b6970bb` / `d722b6e4` | 07-10 / 08-04 / 09-23 | 发版线 |
| `main` | `1d95269e` | 2026-09-01 | — |
| **`icbc_shanghai`** | **`4261937d`** | **2026-05-22** | ★ 工行上海定制（§5.3） |
| `fix/core-0.1.16-release-await-20260920` | `03468b5b` | 2026-09-20 | 核心版本等待 |
| `for-core-dev` | `544b1275` | 2026-09-21 | — |
| `fix/remove-sensitive-info` | `247bd442` | 2026-08-12 | ★ 敏感信息（§5.8） |
| `fix/remove-sensitive-info-v2` | `30b9494a` | 2026-08-12 | ★ 合并了 `develop`（pr-152） |
| `fix/remove-sensitive-info-v3` | `d80fa481` | 2026-08-12 | ★ 与 v2 **无差异** |
| `fix/remove-jiuwen-sensitive-info` | `58a4e26d` | 2026-08-12 | ★ jiuwen 侧 |
| `fix/remove-jiuwen-sensitive-info-v2` | `863c8d53` | 2026-08-12 | ★ 与 v1 差 **1 行删除** |

### B.2 `agent-runtime-java` 可观测/安全相关源文件（64 个命中，择要，源 `65 附录 A`）

* **安全/鉴权（主体）**：`ExternalSecurityAutoConfiguration`、`ExternalAuthMaterialMerger`、`ExternalAuthProperties`、`ExternalHttpClientFactory`、`ExternalOutboundSecurityConstants`、`ExternalOutboundSecuritySupport`、`ExternalSecurityContext`、`ExternalTlsConfig(Resolver)`、`GlobalTlsProperties`、`NoOpExternalAuthenticator`、`SslContextFactory`、`TlsMaterialLoader`、`AuthAutoConfiguration`、`SecurityAutoConfiguration`、`SecurityProperties`、`AuthorizationDeniedException(Handler)`、`AuthorizationRequestBuilder/Resolver`、`FineGrainedAuthorizerBootstrapValidator`、`ResourceAuthorizationAspect`、`TlsStartupValidator`、`spec/security/*`（`AuthMaterial`/`AuthorizationRequest`/`AuthorizationResult`/`AuthorizedResource`/`ExternalAuthConfig`/`ExternalAuthenticator`/`ExternalTargetRef`/`FineGrainedAuthorizer`/`TlsMaterial`）
* **审计/观测**：`ExternalAuditPolicy`（**唯一**）、`ConcurrentLoadMetrics`（demo 压测计数器，**非指标系统**）、`A2APropagationHeaderRegistry`
* **示例（learn from）**：`example/security/*`（8 个）、`example/outbound-security/*`（含 `MockOutboundSecureMcpServer`/`OutboundTlsMaterialGenerator`）、`example/concurrency/load/ConcurrentLoadMetrics`

### B.3 `icbc_shanghai` 文件清单（源 `65 附录 B`）

**`a2a_service`（60 个 Java）**：入口/路由 `App`、`Main`、`HealthRouter`、`RequestErrorHandler` · EDPAgent 主体 `Agent`、`Prompt`、`Adapter`、`adapter/RequestAdapter`、`agent/{EDPAgentFacade,EDPAgentFactory,EDPAgentPromptSupport,EDPAgentRuntime}`、`state/StateKeys` · 北向 API `api/{EDPAgentServerMain,NorthboundApiServer,NorthboundApiService,InvokeRequest,InterruptResolveRequest}` · 流处理 `stream/{NorthboundStreamProcessor,NorthboundSseMapper,NorthboundSseService,SseEvent,InterruptResolver}` · 工具 `tool/{EDPTools,QueryBalance,Transfer,MCPRecommendationSupport,FundPlanningSupport,ProductFilterResultNormalizer,VersatileResultNormalizer,WorkflowProxy}`、`tool/todo/{TodoListManager,TodoItem,TodoStatus}` · Rail `rail/{ExecutionLimitRail,IterationLimitRail,MCPInterruptRail,RedisInterruptRail,VersatileInterruptRail,SessionStreamSupport}` · 配置 `config/{Settings,DPASettings}`、`agents/EDPAgent/config/{AgentRuleConfig,AgentRuleDocument,AgentRuleLoader,EdpAgentSettings,LimitsConfig,ScopeConfig,SummaryConfig}` · 编排 `orchestrator/{A2ARouter,AgentAdapter,Executor,UserRouter}`（`Executor` **758 行**）· 公共 `common/{Constants,Events,RedisClient,RedisHolder,RedisTaskStore,ResponseWrapper}` · 测试件 `test/Simulate`。
**`versatile_adapter`（8 个 Java）**：`A2ARouter`、`App`、`Config`、`HealthRouter`、`Main`、`adapter/{AgentCardConfig,Executor,VersatileProxy}` + `application.properties`。

**工具 ↔ Rail 绑定表（★ 施工核心）**

| 工具 | 绑定 Rail | 中断？ | 我方可观测落点 |
|---|---|---|---|
| `transfer` | （经 `taskLimits` 计数） | 由 `AgentRuleConfig` 决定 | ★ **BUS + 审计（高风险）** |
| `query_balance` | 同上 | — | BUS |
| `call_mcp` | `MCPInterruptRail` + `MCPRecommendationSupport` | ✅ | BUS + GOV |
| `call_versatile` | `VersatileInterruptRail` | ✅ | BUS + GOV + REL |
| `query_redis_by_session_id` | `RedisInterruptRail` | ✅（返回 `success`/`not_found`/`error`） | REL |
| `ask_user` | — | ✅（HITL 本体） | RUN + GOV |

### B.4 `finance` vs `develop` 可观测文件差集（源 `65 附录 C`）

* **仅 `finance` 有（21 项，全为"扁平路径"版本，逻辑等价）**：`agent_evolving/evaluator/{MetricEvaluator, metrics/{ExactMatchMetric,LLMAsJudgeMetric,Metric}}`、`agent_evolving/trajectory/TracerTrajectoryExtractor`、`core/runner/callback/CallbackMetrics`、`core/session/stream/TraceSchema`、`core/session/tracer/{InvokeType,NodeStatus,Span,SpanManager,TraceAgentHandler,TraceAgentSpan,TraceBaseHandler,TraceWorkflowHandler,TraceWorkflowSpan,Tracer,TracerDecorator,TracerHandlerName,TracerWorkflowUtils}`、`dev_tools/tune/optimizer/TraceNode`。
* **仅 `develop` 有（50 项 —— ★ 真正的能力差）**：`agentteams/observability/`（9：`ObservabilityRail`/`ObservabilityConfig`/`ObservabilityRedaction`/`ObservabilitySemConv`/`ObservabilitySetup`/`OtelSpanContext`/`OtelTeamMonitorHandler`/`LlmSpanState`/`TraceFileExporter`）· `extensions/tracerotel/`（11：`OtelAgentHandler`/`OtelAgentSpanManager`/`OtelRail`/`OtelSpanState`/`OtelTracerConfig`/`OtelTracerSetup`/`OtelWorkflowHandler`/`OtelWorkflowSpanManager`/`RedactionUtils`/`SemConv`/`package-info`）· **扩展注册机制（3）**：`core/session/tracer/{TracerHandlerRegistry, TraceExtAgentHandler, TraceExtWorkflowHandler}` · 其它：`core/context/schema/ContextCompressionMetric`、`agentevolving/agent_rl/offline/store/RLMetricsTracker`、`.claude/skills/devflow-specify/references/traceability-template.md`。

---

## 附录 C · `agent-solution` 属性键全清单（源 `63 附录 A`）

### C.1 `openjiuwen.*`（68 键，只列 OTLP 属性面）

* **会话与轨迹**：`openjiuwen.session.id`(Py) / `openjiuwen.session_id`(Java 内核) / `session.id`(中间件) / `openjiuwen.trace.id` / `openjiuwen.cascade.turn_index` / `cascade.turn_index` / `openjiuwen.start_time` / `openjiuwen.end_time` / `openjiuwen.invoke_id` / `.parent_invoke_id` / `.child_invoke_ids` / `.elapsed_time` / `.status` / `.source_ids`
* **Agent 面**：`openjiuwen.agent.name` / `.invoke_type` / **`.inputs`** / **`.outputs`**
* **LLM 面**：`openjiuwen.llm.finish_reason` / `.ttft_ms` / **`.reasoning_content`** / **`openjiuwen.cost.total`**（值 = duration_ms）
* **工具面**：`openjiuwen.tool.status_message`
* **HTTP 面**：**`openjiuwen.http.request_body`** / **`.response_summary`**
* **Versatile 调度 `va.*`**：`.dispatch_mode` / `.elapsed_ms` / **`.query_description`** / **`.query_intent`** / **`.response_summary`** / `.status` / `.sub_task_path` / `.target_agent` / `.workflow_id`
* **子代理 `subagent.*`**：`.context_id` / `.entity_id` / `.entity_name` / **`.query`** / `.status` / **`.sub_agent_url`** / `.sub_task_path` / **`.content_summary`** / `.elapsed_ms`
* **Java 工作流 `workflow.*`（L-d 独有，12 键）**：`.id` / `.name` / `.version` / `.component.id` / `.component.type` / `.component.name` / `.execution_id` / `.loop.node_id` / `.loop.index` / **`.inputs`** / **`.outputs`** / `.error_message` / **`.invoke_data`**
* **Java 流式/invoke 面**：`openjiuwen.stream_inputs` / `.stream_outputs` / `.interactive_inputs` / `.meta_data`

> **加粗项 = 疑似含正文或内部拓扑，须进治理清单（`D-07`/`D-08`）。**

### C.2 其它命名空间

| 命名空间 | 键 |
|---|---|
| `gen_ai.*`（13） | `.prompt` / `.completion` / `.operation.name` / `.system` / `.request.model` / `.response.finish_reason` / `.tool.name` / `.tool.input` / `.tool.output` / `.usage.prompt_tokens` / `.usage.completion_tokens` / `.usage.input_tokens` / `.usage.output_tokens` |
| `ai.*`（10，OpenCode/TS profile 专用） | `.streamText` / `.toolCall` / `.toolCall.args` / `.toolCall.result` / `.prompt` / `.response` / `.response.text` / `.response.toolCalls` / `.response.reasoning` |
| `http.*` | `http.request` / `.request.method` / `.route` / `.response.status_code` / `.response.body` / `.response.start` |
| `service.*` | `service.name` / `.version` / `.instance.id` |
| `agentteam.*`（L-d） | `.team.id` / `.team.name` / `.team.display_name` / `.team.leader` / `.event_type` / `.agent.id` / `.agent.name` / `.agent.role` / **`.agent.input`** / **`.agent.output`** / `.session.id` / `.conversation.id` / `.turn.id` / `.member.id` |

### C.3 三栈语义键差异对照（源 `63 附录 B`，与 §3.5 互为补充）

| 语义 | Python（L-a/L-c） | Java 内核（L-d） | Java 中间件（L-f） | 归一动作 |
|---|---|---|---|---|
| 会话 | `openjiuwen.session.id` | `openjiuwen.session_id` | `session.id` | **A-1** `alias_groups.session`（+ L-e `conversation_id` 在 ingest 入口） |
| 轮次 | `openjiuwen.cascade.turn_index` | （经 `openjiuwen.workflow.loop.index`？） | `cascade.turn_index` | **A-2** |
| 输入正文 | `gen_ai.input.messages` | `gen_ai.prompt` | — | profile 按 language 分支 |
| 输出正文 | `gen_ai.output.messages` | `gen_ai.completion` | — | 同上 |
| 输入 token | `gen_ai.usage.*` | `.prompt_tokens` + `.input_tokens` | 同内核 | **A-3** 只认 `input_tokens` |
| 输出 token | 同上 | `.completion_tokens` + `.output_tokens` | 同上 | **A-3** 只认 `output_tokens` |
| 工具参数/结果 | 工具内容 6 路同义键（见 `D-06`） | `gen_ai.tool.input`/`gen_ai.tool.output` | 同内核 | 整组纳入治理与提取清单 |
| 工具结果 | `gen_ai.tool.result` | `gen_ai.tool.output` | 同内核 | 同上 |
| 耗时 | `openjiuwen.cost.total`（=duration_ms） | 同名 | 同名 | **A-4** 显式改名 |
| TTFT | `openjiuwen.llm.ttft_ms` | — | — | 仅 Python 有 |
| system 值 | — | `"openjiuwen"` | — | 可作 `system_key` 辅证 |
| 租户 | —（审计侧 `tenantId`，非 span 属性） | — | —（`TraceContextCarrier.Entry.tenantId`，内存态） | **我方须自建** |
| 值格式 | Python repr | JSON | JSON | **A-5** `value_formats` |

---

## 附录 D · 原二级标题 → 本文章节落点（自查表）

| 源文档 | 原 `##` 标题 | 本文落点 |
|---|---|---|
| **62** | §0 证据边界 | §0.5（BQ-01~BQ-06） |
| | §1 结论速览（1.1/1.2/1.3） | §2.1 / §2.2 / §2.3 |
| | §2 两仓能力（2.1 A1~A13 / 2.2 B1~B7 / 2.3 C-1~C-7 / 2.4 G-1~G-5） | §2.4 / §2.5 / `D-17` / §0.5 |
| | §3 差异（3.1/3.2/3.3/3.4/3.5） | §6.1 / §2.7 / §7.1 / §2.8 / §7.2 |
| | §4 结合（4.1~4.8） | §6.1~§6.12（一一对应） |
| | §5 待确认 Q1~Q8 | §8.1 `Q-01`~`Q-08` |
| | §6 证据索引 | 附录 A.1 |
| | 附录 A（对 `00` 的建议）/ 附录 B（摘要） | `00 §2` 已入账（BK-15）/ §6.13 |
| | 附录 C（C.1~C.6 第三仓） | §2.6 + §1.3 + 附录 E |
| **63** | 0 证据边界 | §0.5（BQ-07~BQ-11） |
| | 1 结论速览（1.1/1.2/1.3/1.4） | §1.1 / §3.7 / §3.3 / §7 |
| | 2 可用性（2.1 / 2.2.1~2.2.8） | §3.1 / §3.2.1~§3.2.7 |
| | 3 可集成性（3.1~3.6） | §3.3 / §3.3 / §3.3 / §3.3 末 / §3.5 / §3.6 |
| | 4 银行逐族（4.1~4.5） | §3.6（四张表合并） |
| | 5 待裁决 Q-9~Q-16 | §8.1 `Q-09`~`Q-16` |
| | 6 证据索引 | 附录 A.2 |
| | 附录 A / B / C / 附 | 附录 C / 附录 C.3 / 附录 E / §1.1 注 |
| **64** | 1 结论速览（★1~★5 + 六仓分层） | §1.1 / §1.2 / §4 / §7 |
| | 2 L-e 取证（2.1~2.5） | §3.4 |
| | 3 L-g 低码（3.1~3.5） | §4.1~§4.5 |
| | 4 `evaluation` | §2.10 |
| | 5 下载收口（5.1/5.2/5.3） | §1.3 / §0.3 时效 / 附录 A.3 |
| | 6 对既有文档的回写 | §8.2（BK-01/03/09/17） |
| | 7 问题跟踪 ST-1~ST-13 | §8.2（BK-01~BK-14 逐条映射） |
| | 8 两条代码线（8.1/8.2/8.3） | §5.5 / §5.6 / §8.1 `Q-25`~`Q-27` |
| | 9 交叉核对 M-1~M-12 + 9.1 纪律 | §7.5/§7.6（D-41~D-45、U-1~U-11）+ §0.1 |
| **65** | 0 证据边界（0.1~0.3） | §0.1 / §0.5（BQ-12~BQ-17）/ §0.2 |
| | 1 结论速览（1.1~1.4） | §1.1 / §3.4 / §7.5 / §5.1 |
| | 2 L-e 取证（2.1~2.6） | §3.4 + 附录 B.1 |
| | 3 敏感信息系列（3.1~3.6） | §5.8 + `D-26`~`D-29` |
| | 4 工行版（4.1~4.8） | §5.3 / §5.4 + 附录 B.3 |
| | 5 `finance`（5.1~5.5） | §5.2 + 附录 B.4 |
| | 6 结合方案（6.1~6.6） | §5.4（P-A/P-B/P-C、10 钩子、键归一、七族、审计、profile） |
| | 7 待裁决 Q-17~Q-24 | §8.1 `Q-17`~`Q-24` |
| | 8 证据索引 | 附录 A.2 / A.3 |
| | 附录 A/B/C/D | 附录 B.2 / B.3 / B.4 / 附录 E |
| | 变更记录 | 并入 §0 头表 + `00 §6` |
| **66** | 0 证据边界（0.1~0.4） | §0.3~§0.6（BQ-18~BQ-25、T-1~T-3） |
| | 1 结论速览（1.1~1.4） | §0.3 / §5.5 / §5.7 / §7.5 |
| | 2 上篇七仓审计（2.1~2.6） | §1.1 / §0.3 / §0.4 / §4.1 / §0.6 / §0.5 |
| | 3 下篇双线对比（3.1~3.8） | §5.6 / §5.6 / §5.6 / §2.9 / §5.7 / §5.7 / §5.7 / §5.8（`D-28`） |
| | 4 选型结论（4.1~4.3） | §5.7（末）+ §8.2 BK-05/07 |
| | 5 证据索引 | 附录 A.3 / 附录 E |
| | 附录 A / B / C | 附录 E / 附录 F / 附录 C 后（dev-stable 四线对照，已并入本文 §5.6） |
| | 变更记录 | 并入本文 §0.3/§0.5 与 `00 §6`（0926 两行）+ 本文变更记录 |

---

## 附录 E · 复跑命令与取证脚本

### E.1 上游仓克隆（Windows 必带参数；分支会变更，先 `git ls-remote --heads <url>` 对账）

```bash
# Python 三仓（`62`）
git clone --single-branch --branch develop --depth 1 \
  https://gitcode.com/openJiuwen/agent-runtime.git D:/GitHub/agent-runtime
# Java 三仓（`63 附录 C` / `64` / `65 附录 D`）
git -c core.longpaths=true -c core.protectNTFS=false \
  clone -b develop https://gitcode.com/openJiuwen/agent-core-java.git D:/GitHub/agent-core-java
git -c core.longpaths=true -c core.protectNTFS=false \
  clone -b main    https://gitcode.com/openJiuwen/agent-solution.git  D:/GitHub/agent-solution
git -c core.longpaths=true -c core.protectNTFS=false \
  clone https://gitcode.com/openJiuwen/agent-runtime-java.git D:/GitHub/agent-runtime-java
# 低码（`62 C.6`，注意 HEAD 旧两月）
git clone --single-branch --branch develop --depth 1 \
  https://gitcode.com/openJiuwen/agent-studio.git D:/GitHub/agent-studio
# 若 clone 后 ls-files=0（工作树/索引损坏）
cd D:/GitHub/agent-solution && git config core.longpaths true \
  && git config core.protectNTFS false && rm -f .git/index.lock && git reset --mixed HEAD
```

### E.2 取证与判据命令（本文 §0 各条的可复跑形式）

```bash
# 判某仓能否做「分支/历史」取证（L3）
cd <repo>
test -f .git/shallow && echo "浅克隆(历史不可用)" || echo "全量"
git rev-list --count HEAD          # 1 ⇒ 浅克隆
git rev-list --count --all         # 可达提交总数
git for-each-ref --format='%(refname:short)' refs/remotes/origin | wc -l
git merge-base A B                 # rc=1 ⇒ 【不可】据此断"无共同祖先"（浅克隆假信号）

git ls-remote --heads origin | wc -l                 # 远端分支总数（jiuwenswarm=108）
git fetch --depth=1 --filter=tree:0 origin <sha>     # 轻取他人分支 commit 元数据
git fetch --depth=1 --filter=blob:none origin "+refs/heads/<b>:refs/remotes/origin/<b>"
git ls-tree -r --name-only <ref> | grep '^deploy/observability/'   # ★ 正确取子目录（T-3）
git show <ref>:deploy/observability/README.md
git diff --stat --name-status -M origin/A origin/B   # 浅克隆下 tree 级可用、历史级不可用

# L-e 零遥测证明（期望：空）与假阳性对照
cd /d/GitHub/agent-runtime-java
git grep -n -i -E "\botel\b" origin/develop -- "*.java"     # 期望 0
git grep -n -i -F  otel     origin/develop -- "*.java"     # 6 处全是 remoteLabel/hotel
# 敏感信息分支
git log -1 --format='%h %ad %s' --date=short origin/fix/remove-jiuwen-sensitive-info-v2
git diff origin/fix/remove-jiuwen-sensitive-info origin/fix/remove-jiuwen-sensitive-info-v2 \
    -- service/agent-service-demo/example/memory/application-jiuwen.yml
# 工行版检出 + gitlink
git worktree add /d/GitHub/_arj-icbc origin/icbc_shanghai && cd /d/GitHub/_arj-icbc
git ls-tree HEAD vendor/         # 期望：160000 commit aa630253…
grep -rn "api-key" a2a_service/src/main/resources/       # P0 凭据（本仓文档保持掩码）
# finance 分支
cd /d/GitHub/agent-core-java
git fetch origin finance:refs/remotes/origin/finance
git show origin/finance:src/main/java/com/openjiuwen/core/session/tracer/Tracer.java | sed -n '1,60p'
# 配置卫生扫描（S-2/S-5 断言）
grep -oE '([0-9]{1,3}\.){3}[0-9]{1,3}' <file>
git grep -nE 'Authorization:\s*"?(Basic|Bearer)\s+[A-Za-z0-9+/=]{12,}'
# dev-stable 对齐（限-1 / BK-05）
cd D:\GitHub\jiuwenswarm && git fetch --depth=1 origin dev-stable \
  && git checkout dev-stable && git pull --ff-only          # 目标 HEAD = c5f80312
git worktree add D:\GitHub\_jiuwenswarm-entkub ea98feca      # 限-2 / A-2 归档
```

### E.3 本仓取证脚本（`tmp/debug/`，gitignore；一次性探活，不入库）

| 脚本 | 用途 | 出处 |
|---|---|---|
| `dump_attrkeys.py` / `dump_catalog.py` | 导出全部属性常量（`attrkeys.txt` 293 行）/ 96 条目录（`catalog_dump.txt`） | `62:676-682` |
| `inv_solution.py` `extract_keys.py` `extract_struct.py` `extract_bank.py` `extract_deps.py` | `agent-solution` 结构 / 全属性键 / 大文件结构 / 银行镜像与敏感点 / 分层依赖与行数（各配同名 `.out`） | `63:851-858` |
| `inv_arj.py` `inv_core_finance.py` `inv_extra.py` `scan_secrets.py` | `agent-runtime-java` 全景与分支 / `finance` 差集 / 修正取证 / 三仓 IP 与凭据扫描 | `65:799-807` |
| `audit_7repos.py` `audit_7repos_probe.py` `audit_7repos_depth.py` **`audit_7repos_clonedepth.py`** `audit_7repos_studio.py` `branch_cmp.py` `branch_meta.py` `branch_3line.py` `branch_enterprise.py` `fetch_devstable.py` `export_entkub.py` `export_devstable_obs.py` | 七仓实体扫描 / ×11 词边界探针 / 多副本定性 / **★ 克隆深度与 L3** / `agent-studio` 深挖与假阳性 / tree 级 diff / 10 分支元数据 / dev-stable 系四线 / 企业线可观测落点 / 远端对齐 / 两线关键文件导出 | `66:41-53, 617-650, 676-680` |
| 组织仓清单 API | `gitcode.com` 组织页 + `/api/v5/orgs/openJiuwen/repos`（24 仓实测来源） | `64:152` |

> ⚠️ `tmp/debug/` 是 gitignore 的一次性调试草稿目录，与 `test/`（可复跑测试件）分开（`AGENTS.md §2`）⇒ **本文引用的脚本若下次还要跑，需提升进 `scripts/` 或 `test/`**；当前状态为"未提升"，复跑前需确认脚本仍在本地。

---

## 附录 F · 七仓探针矩阵明细（主源/测试双列，源 `66 附录 B`:722-734）

| 仓 | 层 | 主源文件 | 测试文件 | SDK-OTel | TracerPr | MeterPr | LoggerPr | Span-exp | Metric-exp | Microm | traceparent | gen_ai | otel-word |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| `agent-core` | L-a | 2283 | 1408 | 23/26 | 7/13 | 0 | 0 | 8/12 | 0 | 0 | 1/0 | 9/14 | 30/12 |
| `agent-runtime` | L-b | 566 | 219 | 4/4 | 2/0 | 0 | **5/0** | 0 | 0 | 0 | 2/1 | 1/0 | 20/12 |
| `jiuwenswarm` | L-c | 1679 | 644 | 11/13 | 3/10 | **2/8** | 2/2 | 1/7 | **1/1** | 0 | 1/6 | 5/8 | 7/4 |
| `agent-core-java` | L-d | 2910 | 1715 | 10/15 | 2/3 | 0 | 0 | 4/6 | 0 | 0 | 0 | 4/4 | 20/4 |
| `agent-runtime-java` | L-e | 285※ | 215 | **0/0** | 0 | 0 | 0 | 0 | 0 | 0 | 1/2 | 0 | **0/0** |
| `agent-solution` | L-f | 1541 | 1025 | 25/20 | 4/12 | 0 | 0 | 3/9 | 0 | **9/21** | **13/9** | 7/8 | 43/24 |
| `agent-studio` | L-g | 2685※※ | 84 | **0/0** | 0 | 0 | 0 | 0 | 0 | 0 | **0/0** | 0 | **0/0** |

※ 本列 `66` 记 285，而 `64` 按 499−215 记 **284** ⇒ 差 1，未复核（`Q` 无、挂 §9 第 4 条）。
※※ L-g 的 2685 是**排除二进制/非文本后**的可扫描文件数（原始 3567 主源，含 886 个二进制/非 UTF-8 文件被跳过）。
**依赖声明对照**：`agent-core`(pyproject) / `agent-runtime`(a2a_service + foundation 两个 pyproject) / `jiuwenswarm`(pyproject) / `agent-core-java`(core/pom.xml) / **`agent-runtime-java`(pom.xml —— 有声明但零使用)** / `agent-solution`(5 个 pom) / **`agent-studio`(无任何 OTel 依赖声明)**。

## 变更记录

| 日期 | 变更 | 触发 |
|---|---|---|
| 2026-09-27 | 建立 `70`：合并 `62`/`63`/`64`/`65`/`66` 为一份 openJiuwen 可观测取证总集。§0 立"**某仓 @ 某分支 @ 某版本 @ 是否 fetch 过**"四元组与 L0~L3 判据、把浅克隆 `merge-base` 误证写成**误证示例**；§1 七仓台账 + 24 仓下载裁决；§2~§4 按仓（Python / Java / 低码）；§5 分支维度与企业代次（**方向一律按 `00` R-18/R-19/R-20**）；§6 结合路径 P1~P6 去重只留一份；§7 把散在 5 份的 `F-x/C-x/E-x/Q-x/ST-x/G-x/A-x/I-x` 统一重排为 `D-01`~`D-56` + §7.6 不自洽 11 条（U-1~U-11）；§8 待裁决 `Q-01`~`Q-31` + 挂账 `BK-01`~`BK-18`；§9 未能安置 16 条逐注原出处。**未改动 `62`~`66` 任何一字**、未动 `README.md` 与 55~61、未动代码与测试件；`00` 仅加 `70` 的三处登记（§1 权威表 / §5 编号规则 / §6 变更记录） | 主人「5 份合成 1 份，不残留错误观点」 |
