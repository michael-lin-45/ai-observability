# Trace / Session 放开为「全表静态分页」+ 抽屉跨页即时取数（0915）

> 交办原文（主人）：
> 「24小时周期只是针对**指标**有效；session表、trace表都应该是**静态记录**的。你现在页面有页，每页多少条都是固定的；你就让后台按照这个条数来返回；用户点下一页；就再推送新的数据。但是有一点：trace页面有'上一条'、'下一条'；如果正好到推送列表的最后一条了，要能即时取到表里的下一条数据，不能卡在那；或显示空。」

**结论**：已改完并上云。后端 3 处 + 测试 1 处，**前端 0 处**。单测 8/8（全量 373/373）、云上服务端验收全 PASS、真浏览器 E2E 2/2。云端现在能按固定 10 条一页翻到**表尾**，「下一条」在页边界即时跨页取数。

---

## 1. 判据：时间窗是「指标」的概念，不是「记录」的概念

| 实体类型 | 正确口径 |
|---|---|
| 指标 / 聚合（metric、卡片、曲线） | **必须**限定窗口，否则聚合无意义 |
| 事实记录（session、trace、日志） | **静态记录** ⇒ 列表缺省覆盖**全表**，**分页才是它的截断机制** |

判断「缺省窗口是不是缺陷」的问法：**这张表的列表，用户的价值是「看到全部」还是「看最近一段」？**
本例是前者，而接口缺省只查 24h、**前端页面连日期控件都没有** ⇒ 历史 1199 条「在库但无入口」。

---

## 2. 缺陷链（三环，可独立成立、也会叠加）

1. `TraceQueryService.DEFAULT_TRACE_WINDOW_SECONDS = 24*60*60`，`if (from == null) from = Instant.now().minusSeconds(...)`
   ⇒ 列表**缺省只查最近 24h**（实测不传 `from` 只得到 **8 条**）。
2. 前端 `TraceExplorerPage` 的 `filters` 里**根本没有 `from`**；`api/client.js` 的 `fetchTraces` **已支持 `from`** 却无人传
   ⇒ 界面恒 24h。属**页面没接线**，不是后端缺陷。
3. `collectTraceListVOs` 的候选池 `int cap = Math.min(Math.max(limit * 4, 500), 2000)`
   —— **cap 同时决定 `totalElements`**（= 筛选后命中条数）。实测同一筛选条件：`limit=10 ⇒ 65 条` / `limit=500 ⇒ 138 条`
   ⇒ **改 limit 就改总数**。

**症状**：`totalElements` 被压小 ⇒ 前端 `navCanNext = (page+1)*size < totalElements` 在列表**中途**变 false
⇒ 抽屉「下一条」卡住 / 显示空。这正是主人问的那一点。

---

## 3. 改了什么

| 文件 | 改动 |
|---|---|
| `observability/backend/.../service/TraceQueryService.java` | `DEFAULT_TRACE_WINDOW_SECONDS` → `TRACE_WINDOW_FLOOR = Instant.EPOCH`（替换 `listTraces`/`listTracesPaginated` 两处缺省兜底）；候选池 cap 改用新常量 `TRACE_COLLECT_CAP_MIN/MAX = 5000/20000`；3 处过时注释改为「全表静态分页」口径 |
| `observability/backend/.../controller/TraceQueryController.java` | `listTraces` javadoc 同步：缺省不限时间；`size` 默认 10 / 上限 200；`page` **0 基** |
| `observability/backend/.../test/.../TraceQueryServiceListFilterTest.java` | 原 `listWithoutFromUsesTheSupportedTwentyFourHourWindow` 断言的正是「缺省=24h」，与裁决**方向相反** ⇒ 改名 `listWithoutFromUsesFullStaticPaging` 断言 `Instant.EPOCH`；新增 `attributeFilterCandidateCapIsLargeEnoughForWholeTable` |
| **前端** | **一行未改** |

**为什么前端不用改**：`handleSearch` 与 `handleNavigateAdjacent` 都已用 `{...filters, page, size}` 调用，
`filters` 一加 `from` 就自动带上；跨页导航（`navCanPrev` / `navCanNext` + `handleNavigateAdjacent`）与分页控件早已实现。
卡住只因 `totalElements` 被窗口压小。⇒ **先读前端再断定要不要改**。

**为什么可以不迁 schema**：本次未动实体与 repository（`ddl-auto: none` + `sql.init.mode: never` 的前提下，
只有「新 jar 实体多一列而库里没有该列」才会崩）。故未跑 `migrate-obs-schema.sh`。

---

## 4. 性能：全表并不慢（放开窗口的前提）

`findBusinessTracePageSince` 走覆盖索引 `idx_spans_time_trace_op(start_time, trace_id, operation_name)`：

| 口径 | 本地 :9090 | 云端 |
|---|---|---|
| 不传 from（旧 24h 兜底） | 78 条 / 189ms | 8 条 / 72ms |
| `from=2026-09-09` | 1231 条 / 1432ms | 1161 条 / 358ms |
| **`from=1970`（全量）** | **1269 条 / 1656ms** | **1199 条 / 257ms** |

⇒ **云端全量 257ms，与带窗口同量级**，性能前提成立。（本地慢是 H2 冷 + 磁盘差异。）

---

## 5. 验收（三层，逐层收紧）

### 5.1 单测
`TraceQueryServiceListFilterTest` **8/8**；后端**全量 373/373 绿**（无回归）。

### 5.2 云上服务端 · `scripts/deploy/verify-obs-trace-paging.py` → `VERIFY_ALL_PASS`

- 不传 `from`：**totalElements=1199 / totalPages=120**，首页整页 10 条（修复前只得 8 条）
- 与显式 `from=1970` 口径一致（1199 = 1199）
- 第 0 页与第 1 页 traceId **无重叠**、第 0 页最早 ≥ 第 1 页最晚（整体倒序无错位）
- 末页 `page=119` 返回 **9 条**（1199 = 119×10 + 9），最早 `timestamp = 2026-09-08T01:55:58.094Z`（= 库中最早业务 trace）
- 越界页 `page=120` 返回空 `content`，但 `totalElements` 仍为真实全表数（envelope 契约）
- **intent 筛选下 `limit=10` 与 `limit=500` 的 totalElements 相等（109 = 109；修复前 65 ≠ 138）**
- 详情 `traceId` 为 32 位完整值且含 `spanTree`

### 5.3 真浏览器 · `test/observability/e2e-trace-paging-full-table.spec.mjs` → **2 passed**

打云端 `/obs/trace`：

| 步骤 | 结果 |
|---|---|
| 初始分页器 | `1-10 / 1199`，`1 / 120` |
| 第 0 页**最后一行**点「下一条」 | 即时跨到 `11-20 / 1199`，`2 / 120`；抽屉 `tvd-trace-id` == 第 1 页首行 traceId |
| 反向点「上一条」 | 跨回 `1-10 / 1199`，`1 / 120`，并选中第 0 页**末行** |
| 末页 | `page=119` 返回 9 条、最早 `2026-09-08T01:55:58.094Z` |

截图：`tmp/test/pw-tracepaging-crosspage.png`

---

## 6. 部署

新增可复用资产（只换 obs jar 的**热部署**，不重建 bundle、不迁 schema）：

- `scripts/deploy/deploy-obs-backend-jar.py` —— 本地打包 → 校验 jar 内确有本次改动 → scp `/tmp` → 字节数对账 → 调远端脚本
- `scripts/deploy/obs-jar-swap.sh` —— 备份旧 jar → `install` → `restart` → 轮询 `/actuator/health` 到 UP → **再等 20s 二次确认** → 失败**自动回滚**旧 jar

实测：**11s UP**，+20s 仍 UP，启动累计 **47 → 48**（**+1，无崩溃循环**），本轮新增日志无 ERROR/Exception。
旧 jar 备份：`/opt/bank/obs/observability-backend.jar.bak-jar-20260915-183014`。

★ 两个环境事实：
- `obs-backend` 在 **9090**（9091 是 Prometheus），`bank-app` 在 8080。
- `/opt/bank/incoming` 是 `root:root 755`，**ubuntu 不能直接 scp 写入** ⇒ 中转一律走 `/tmp`。

---

## 7. 本轮踩坑（都记进反面清单）

| 坑 | 正解 |
|---|---|
| PowerShell 把 `-Dmaven.test.skip=true` 拆成两个参数（`Unknown lifecycle phase ".test.skip=true"`） | **必须加引号** |
| javac 一次 `error while writing ...CatalogValidationReport.class`（无原因文本，瞬时 IO） | `clean` 后重跑即过 |
| 内联 `python -c` / heredoc 过 Git Bash **必被引号弄坏** | 一律落盘 `.py` 再跑 |
| 本机 Git Bash 连 `tee` / `wc` / `tr` / `head` 都没有 | 同上，别用管道 |
| E2E 首轮用 `el.closest('div').textContent` 抓抽屉文本 | 抓到不含 traceId 的容器 ⇒ **误报失败一轮**；改用 `data-testid`（`tvd-trace-id`） |
| 猜 VO 时间字段名 `startTime` | 真名是 **`timestamp`** ⇒ 自写的排序断言被 `if (values)` **静默跳过** |
| 假设「改缺省值不必动测试」 | 库里恰有一条断言旧缺省值的测试，它就是这次改动的**反对票**，不改必红 |

---

## 8. ★ 需要主人裁决：工作区存在**并发会话**

本轮实测到**另一个会话正在改同一模块**：

- 18:24:54 `TraceQueryServiceListProjectionTest.java` 被外部追加 3 个用例，测 `retryRecovered`
  （LLM CLIENT span 失败后由后续成功尝试恢复 ⇒ trace 标 OK 且置位），而当时 `TraceListVO` **尚无该字段**。
- 18:28:43 `TraceQueryService.java` / `TraceListVO.java` / `TraceTable.jsx` 三个文件被**同一时刻批量写入**，
  现在均含 `retryRecovered`（`TraceTable.jsx` 已在渲染 `recovered`，`aria-label="已重试恢复"`）。
- 另有一批构建目录落在 `tmp/test/maven-targets/observability-backend/` 的 `094408 / 101451 / 101623`（UTC），非本会话产出。

**已核验的安全性**：本次部署的 jar **不含**对方的代码（按 class 常量池直接核验：`TRACE_WINDOW_FLOOR=True`，
`retryRecovered / resolveTraceStatus / TraceStatusProjection` 均 `False`）⇒ **没有把别人的半成品带上线**。

**未核验的部分**：我最后一次全量验证是 **18:18（373/373）**，对方 18:28 的改动**我没跑过测试**。
若随后有人从当前工作区 `redeploy.sh`，会把两方改动**一起**推上云。

⇒ **建议**：确认是否确有第二个并行会话；若有，约定单一写者或先合并再部署。
