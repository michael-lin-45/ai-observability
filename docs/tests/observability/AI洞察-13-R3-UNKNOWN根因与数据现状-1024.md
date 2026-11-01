# §13 R3 UNKNOWN 根因与数据隔离现状（2026-10-24 01:51–03:00）

> **UNKNOWN 根因已定位并纠正我的错误结论**：我发的是 `system_key`，不是登记的服务名。别名解析一直正常。

## 1. UNKNOWN 根因（已闭环）

### 1.1 直接证据（`metric_fact` 的 RUN-017）

```
system_key     | metric_value | window_start
mbank-demo     | 303.0        | 2026-10-24 01:52:34   ← 本轮（带 env=dev）
mbank-demo     | 302.0        | 2026-10-24 01:52:34   ← 本轮（无 env）
jiuwenclaw     | 301.0        | 2026-10-24 01:52:33   ← 本轮
credit-mall-lc | 222.0        | 2026-10-24 00:23:18   ← 修正服务名后
mbank-demo     | 111.0        | 2026-10-24 00:23:17   ← 修正服务名后
UNKNOWN        | 222.0        | 2026-10-24 00:17:18   ← 第一次（错发 system_key）
UNKNOWN        | 111.0        | 2026-10-24 00:17:18   ← 第一次（错发 system_key）
```

### 1.2 根因

| 项 | 事实 |
|---|---|
| `obs_system` 登记的是**服务名** | `mbank-demo` → `["mobile-ai-bank-agent","mobile-bank-demo","mobile-ai-demo"]`；`credit-mall-lc` → `["credit-mall-lc-agent"]`；`jiuwenclaw` → `["jiuwenclaw"]` |
| 我第一次发的 | `service.name = "mbank-demo"` / `"credit-mall-lc"`（**这是 system_key，不是服务名**） |
| 修正后发的 | `"mobile-ai-bank-agent"` / `"credit-mall-lc-agent"` → **正确归属** |

**⇒ `SystemResolver.resolveResource()` 的别名匹配一直正常工作（与您指出的一致）。UNKNOWN 是我投递时用错了名字。**

**因此我上一轮「裸 service.name 不走 producer 识别」的结论作废；同时我这一轮「撤回」中隐含的「解析器可能不支持别名」也不成立——它支持，是我用错了。**

**原 UNKNOWN 两条记录保留，未改归属。**

## 2. 数据隔离：数据已正确入库，但 API 查询层看不到

### 2.1 入库侧（已验证）

| 系统 | 可辨别值 | 状态 |
|---|---|---|
| `mbank-demo`（A） | **111 / 302 / 303** | 3 条 |
| `credit-mall-lc`（B） | **222** | 1 条 |
| `jiuwenclaw`（C 对照） | **301** | 1 条 |

**A/B 数据在 `metric_fact` 里是分开的、值可辨别。**

### 2.2 查询侧（发现新问题）

**`metrics_agg` 表为空（`SELECT COUNT(*)` = 0）。**

`/api/v1/metrics/query/batch` 在 `OBS_METRIC_QUERY_SOURCE=sql` 下读的是聚合表，**因此对直投样本返回 `points=[]`**——admin 查询 RUN-017 也是 0 点。

**这是当前实现的真实现状**：`metric_fact` 由摄入路径写入，`metrics_agg` 由聚合任务回填；**OTLP 直投只触发前者**。

**⇒ 依赖 API 的「U-AB 读到 A/B 数值、U-A 读 A 拒绝 B」这组数据型断言，在聚合未回填前无法完成。已如实记为未闭环。**

**不采用**「手工写 `metrics_agg`」来凑签收。

## 3. 本轮跑出来的 API 层结果（U-A）

**17 PASS / 0 FAIL / 3 NOT_RUN / 2 BLOCKED**

| 用例 | 结果 |
|---|---|
| `R3-API-01` overview | **200** `snapshotId=True appliedSystems=['mbank-demo'] authVer=True coverage=list` |
| `R3-API-01b` 同快照 | 200（**但判据是字符串包含，待改为精确字段比对**） |
| `R3-SCOPE-01` A 可读 | 200 `rows=0` |
| `R3-SCOPE-02` B 拒绝 | **403** |
| `R3-SCOPE-03` 未知系统 | 403 `code=403001` |
| `R3-SCOPE-05` refresh B | 403 `code=403001` |
| `R3-NEG-01` 业务 code | 200 响应全部 `code=0` |

**U-OP-A / U-AB 本轮登录失败**（`r3-opa`、`r3-uab` 的密码在 prepare 重置后为 `约定值+T`），需在 probe 里补「先改密再跑」或传入临时密码——**已记为脚本待修项**。

## 4. 仍未修（按您④⑤）

| 项 | 状态 |
|---|---|
| 字符串包含式快照判定 | **未修** |
| 七 Tab 未全部携带同一 `snapshotId` | **未修** |
| `overview` 的 `ok_scope` 未用于 PASS 判定 | **未修** |
| probe 对 `约定值+T` 密码的处理 | **未修** |
| 页面正式验收（A→B→A、退出按钮、受控晚到响应） | **NOT_RUN** |
| 旧 snapshot / 撤权 | **未做** |

## 5. 结论口径

> **UNKNOWN 根因已闭环（我用错了名字）；数据在摄入侧已正确分属 A/B；查询侧因 `metrics_agg` 未回填而无法完成数据型 API 断言；页面正式验收未开始。**

**可以说的**：
- 别名解析正常，UNKNOWN 是投递参数错误
- `metric_fact` 里 A/B/C 三系统数据分属正确、值可辨别
- U-A 的 overview `appliedSystems` 只含 `mbank-demo`，访问 B 被 403

**不能说的**：
- A/B 数据型隔离已通过 API 验证（聚合表空）
- 页面洞察验收通过

## 6. 环境

本轮只操作自建 R3 后端（19190/19192），结束时已停止。R2 后端（19090）先前已被系统回收，本轮未动。未改后端代码、未改系统归属、未写聚合表。T6/E14 未执行。
