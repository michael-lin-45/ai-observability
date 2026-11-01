# AI 洞察接手窗收口报告（ownwin2-1030 · 175 父腿全网首份全绿）

> **2026-10-30 独立复核限制（历史结果不覆盖）：** 本报告42PASS/167verified/exit0为保存的机器输出；父原件与producer判据仍可误绿，不能据此签42案合格或整体收官。正常停止追加账本后，固定086fa91正确仓根重验为164verified/3reject/exit1。CookieJar连续性及双SDK等有限进展保留；按[本次复核](../../reviews/observability/AI洞察-ownwin2接手窗与167腿收口复核-1030.md)、计划§15.30/82§35/测试§43接续。

> 2026-10-30 下午接手验证（原并行任务 13:05 收口后遗留 2 FAIL + 11 NOT_RUN）。
> 本报告只覆盖接手窗四步：离线修复、定点补证、RUN/真实 Agent 腿、闭包验证。

## 一句话结论

**50 案聚合终态：PASS 42 / EXTERNAL 8（PERF×5 + SHARED×3 外部范围），FAIL=0 / NOT_RUN=0 / rejects=0 / exceptions=0，`leg_aggregator.py aggregate` 首次真实退出码 0。** 42 适用案 167 条 applicableLegs 全部 verified（175 分母中其余 8 条属 EXTERNAL 案，不计适用分母）。

## 聚合终态（`leg-aggregation.json`）

```
{"PASS": 42, "EXTERNAL": 8, "totalCases": 50, "totalRequiredLegs": 175,
 "passLegs": 167, "rejects": 0, "verified": 167, "rejected": 0,
 "missing": 8, "exceptions": 0, "passCases": 42}
```

EXTERNAL 8 案：AIC-PERF-01..05、AIC-SHARED-01..03（PERF-03 撤回版 external-scope 既有范围，308bccd）。

## 四步执行摘要

### 接手-1 离线修复：parentRefs 强制（§32.2）

`leg_aggregator.py` v5 追加：PASS 腿被引记录须带 ≥1 父原件绑定（`parentRefs[]`/`rawEvidence[]`），逐个核对 path 存在 + sha256 匹配 + locator 可解析；selftest 26/26 全绿（4 个新反例：缺绑定/sha 错/file 缺/locator 解析失败）。

### 接手-2 定点补证：ownwin2 窗口 11 腿全 PASS

独立窗口（19090/19092，pid 40296）真实补证：
- **UI-05.old-jar-me-401**：按 RV24-15 真语义（jar=HTTP CookieJar）——改密后旧 cookie jar /me=401 + 失效前 /me=200 连续性；
- **ING-06.traces-row-queryable**：详情端点口径回查；
- **ING-01 三信号新样本可归属 4 腿 / ING-03 三腿 / ING-05 两腿**：真实注入样本，身份链修正（service.name 必须用注册名 `mobile-ai-bank-agent`，走 SystemResolver）。

### 接手-3 RUN-01..06 26 腿全 PASS（run-legs-driver）

| 案 | 腿数 | 验证方式 |
|---|---|---|
| RUN-01 manifest/凭据/collector | 5 | 静态核对：candidate 三角色 sha==实算、gitHead==HEAD、token/密码真值反扫 0 命中、collector 配置四段齐 + L8 实跑 PASS |
| RUN-02 端口占用拒启 | 3 | **动态实测**：对被占 19090 启动 → exit=3 + owner pid=40296 + 事后占用者毫发无损 |
| RUN-03 PID 树保护 | 5 | 本窗实跑 process-safety.tests.ps1（真实哑进程树 15/15）+ runner-contracts（31/31，PID-04 深度倒序专断言） |
| RUN-04 探针矩阵 | 5 | 现场复测 health 200 UP + 19090 监听 + 本窗 probes 矩阵（4 次 null 如实记录→200）|
| RUN-05 SDK 排空守恒 | 4 | L8 档案：基线 1→2、queue=0、失败计数器不存在、SIGINT 优雅关闭链 exit=0 |
| RUN-06 exit 传播/runid/秘密 | 4 | 实测 exit=3 传播、runId 时序唯一、447 证据文件真值反扫 0、pid-ledger 事件流 |

### 接手-4 ING-02 + DIAG-07 10 腿全 PASS（ing02-diag07-driver）

一次真实隔离链路产 10 腿：独立 collector（entry/proc 诊断支路）+ 真实银行应用（OTel javaagent + **Micrometer OTLP 双 exporter**）+ 两轮真实对话（COMPLETED/INTERRUPTED）+ links 探针。

- **ING-02**：SERVER 路由 span=12 且按 traceId 关联 logs=276；每 trace 日志可列（无日志 trace=0）；CLIENT span=398 全部不作业务候选（业务候选只由 ai.span.kind 决定）；INTERRUPTED 轮会话事实 status=**WAITING**（非 SUCCESS/COMPLETED，等待追问不计成功）。
- **DIAG-07**（R126-05 双身份分账）：`opentelemetry`/mobile-ai-bank-agent 与 `io.micrometer`/mobile-ai-demo 两套 metrics 身份分开可核；带 links 探针 span 在 entry/proc 副本均被抑制（0/0）；无 links span 双副本存活（1/1）；self-telemetry `filter_spans_filtered(diagnostics_no_links)=2.0` 与「2 支路 × 1 带 links span」差值可对账。

踩坑记录：bank 会话桥需 `OBS_INGEST_TOKEN`（env）否则 401 DEAD（L7 死信根因复现）；javaagent metrics 导出周期 60s 需缩短至 30s 并等待；`jvmArguments` 内嵌引号经 cmd /c 会丢（改用临时 ASCII .bat）。

## 关键判据修正（有据）

1. UI-05.old-jar-me-401：jar=CookieJar（测试方案 RV24-15），非"旧构建 jar"。
2. 业务候选判定：`business_candidate_v1` 由 `ai.span.kind` 决定，HTTP 路由（SERVER）与客户端 POST（CLIENT）一律排除——实测 CLIENT 398 条 0 候选。
3. INTERRUPTED 轮会话事实 status=WAITING：同 sessionId 下 COMPLETED 轮的成功事实正常，断言按轮次（sequence_no）区分。

## 证据文件

| 文件 | 内容 |
|---|---|
| leg-aggregation.json | 权威聚合终态（42 PASS / 8 EXTERNAL） |
| leg-results.json | 167 条 typed leg 记录（leg-evidence/1） |
| candidate.json / source-manifest.json / config-manifest.json | 候选清单与源/配置身份 |
| ownwin-legs-raw.json | 接手-2 的 11 腿原始记录 |
| run-legs-raw.json | 接手-3 的 26 腿原始记录 |
| ing02-diag07-raw.json | 接手-4 的 10 腿原始记录 |

窗口产物（tmp/test/h127-1030/，gitignored）：ownwin2/（窗口后端账本）、run-legs/（RUN 驱动现场产物）、ing02-diag07/（真实链路现场产物：collector 诊断文件、bank 日志、links-probe）。

producer 脚本（同目录）：`ownwin2/owned-legs-driver.py`、`run-legs-driver.py`、`ing02-diag07-driver.py`（均为本窗真实执行件）。
