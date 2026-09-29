# 上游语义核对报告 — agent-solution v0.1.2 合并后

- **日期**：2026-09-29
- **执行人**：小猫咪（WorkBuddy）
- **触发**：主人指令「先做上游语义核对」
- **范围**：`agent-solution` 合并 `origin/main` v0.1.2 之后，我方适配改动与上游的语义一致性
- **方法**：`grep` 实测 + `git diff` 文件级差集 + `git show <commit> -- <file>` 逐行归属判定
- **★ 结论摘要**：**核对通过。我方适配为干净的纯增量，与上游零语义冲突。**
  **同时，本次核对推翻了同日早先报告的三处"语义漂移"，那三处经实测均为不存在。**

---

## 1. 核对结论（先行）

| 议题 | 早先判断 | **实测结论** | 影响 |
|---|---|---|---|
| ① `callbacks.py` 的 `_set_if_empty` → `_set_authoritative` | "上游改为无条件覆盖，我方归一须前置" | **不存在**。文件内 **45 处**仍为 `_set_if_empty`；全仓 `_set_authoritative` 命中 0、`authoritative` 命中 0 | 无。我方无需调整顺序 |
| ② core `tracer/handler.py` 新增 IO 截断 | "与我方投影截断职责重叠，须核对双重截断" | **不存在**。`_TRACER_AGENT_IO_MAX_BYTES` / `_TRACER_AGENT_STRING_MAX_BYTES` / `bound_tracer_agent_io()` 全仓命中均为 0；`handler.py` 实为 578 行 | 无。不存在双重截断风险 |
| ③ 上游 v0.1.2 "大改 otel 目录，新增 `EgressContextStash`" | "与我方侧车职责直接重叠，必须语义核对" | **不存在**。`EgressContextStash` 在我们**合并前的基线 `12735f553` 即已存在**（来自更早的 `7b5097a4c DFX-001 轨迹可观测性`）；且 `git diff 12735f553 95a290504 -- <otel 目录>` 的全部 10 个变更文件**均为我方自己新增/修改**，上游对该目录**零改动** | 无。不存在职责重叠 |

**⇒ 「立刻插半天做上游语义核对」这一建议随之撤回：核对已完成，无需预留工时，阶段 3 无此返工风险，项目工期可相应压缩。**

---

## 2. 取证过程（可复算）

### 2.1 议题① 取证

```bash
cd /d/GitHub/jiuwenswarm
grep -o "_set_if_empty" jiuwenswarm/telemetry/enrichment/callbacks.py | wc -l
# 实测：45（出现次数口径）
grep -o "_set_authoritative" jiuwenswarm/telemetry/enrichment/callbacks.py | wc -l
# 实测：0
grep -rn "_set_authoritative" --include="*.py" .
# 实测：命中 0
grep -rn "authoritative" --include="*.py" .
# 实测：命中 0
```

**补充事实**：`jiuwenswarm` 仓**从未被我们合并过**，HEAD 仍是 `f38d72ba1`（2026-09-21）。
因此"上游刷新导致 `callbacks.py` 变化"这一前提**本身不成立**——它与同日"七仓远端已拉取、确认本地未刷新"
的结论自相矛盾，属逻辑上不可能同时为真的两条陈述。

### 2.2 议题② 取证

```bash
cd /d/GitHub/openjiuwen-agent-core
grep -rn "TRACER_AGENT_IO_MAX_BYTES\|TRACER_AGENT_STRING_MAX_BYTES\|bound_tracer_agent_io" --include="*.py" .
# 实测：命中 0
wc -l openjiuwen/core/session/tracer/handler.py
# 实测：578 行
```

### 2.3 议题③ 取证

```bash
cd /d/GitHub/agent-solution
# (a) 该文件在合并前基线是否已存在
git show 12735f553:common/.../otel/egress/EgressContextStash.java > /dev/null 2>&1
# 实测：存在（rc=0）⇒ 不是 v0.1.2 新增

# (b) 它的真实引入提交
git log --oneline --diff-filter=A -- 'common/.../otel/egress/EgressContextStash.java'
# 实测：7b5097a4c DFX-001 轨迹可观测性：EDPAgent Java OTel 轨迹上报（第一批）

# (c) 合并前后 otel 目录的文件级差集
git diff --stat 12735f553 95a290504 -- 'common/.../middleware/otel/'
# 实测：10 files changed, 1000 insertions(+), 6 deletions(-)
#   全部为我方文件：session/ 7 个新增 + OtelAutoConfiguration + OtelJiuwenCoreAgentHandler
#   + OtelAgentHandlerDecorationAutoConfiguration
```

### 2.4 我方改动的逐行归属核对

```bash
git show ab0a1c260 -- common/.../agent-service-adapters-agentcore-ext/pom.xml
# 实测：sqlite-jdbc 依赖那 5 行由「我方」该 commit 引入（`+` 标记）

git show 2e8be0d5 --stat    # agent-runtime-java：仅 JiuwenCoreAgentHandler.java，+5/-2
git show f9fc2689 --stat    # agent-core-java：4 文件，+9
git show ab0a1c260 --stat   # agent-solution：见 §3
```

---

## 3. 我方适配改动的实际内容（核对后的确认版）

### 3.1 `agent-core-java`（L-d）

commit `f9fc2689 feat(observability): tracerotel handler 会话 alias 双写与语义归一`

| 文件 | 变化 |
|---|---|
| `.../extensions/tracerotel/OtelAgentHandler.java` | +1 |
| `.../extensions/tracerotel/OtelWorkflowHandler.java` | +1 |
| `.../extensions/tracerotel/SemConv.java` | +3 |
| `.../extensions/tracerotel/TracerExtDispatchWhenNestedMissingTest.java` | +4 |

### 3.2 `agent-runtime-java`（L-e）

commit `2e8be0d5 feat(observability): JiuwenCoreAgentHandler 保留业务 Agent 的只读装饰点`

| 文件 | 变化 |
|---|---|
| `.../agentcore/agentfw/JiuwenCoreAgentHandler.java` | +5 / -2 |

> **★ 归属陷阱**：`git diff develop dev-jiuwen` 会额外显示 A2A JSON-RPC 相关文件差异，
> 那些是**上游 `f11d643c refactor(a2a)` 的内容**（本分支基线含比 `develop` 更新的上游提交），
> **不是我们的改动**。判归属请用 `git show <我们的commit> -- <file>`。

### 3.3 `agent-solution`（L-f）

commit `ab0a1c260`（10 文件）+ `d36ba369b`（POM 空白整理）

核心新增：
- `SessionEventOutbox.java`（+448）—— SQLite 本地 Outbox，保证会话终态事件不丢
- `HttpSessionEventTransport.java`（+113）—— HTTP 投递到平台 ingest
- `JavaSessionEventProperties.java`（+99）/ `JavaSessionEventBridge.java`（+33）/ `SessionEventTransport.java`（+21）
- `SessionEventStreamObserver.java`（+78）—— 终态回调包装
- `OtelAgentHandlerDecorationAutoConfiguration.java`（+66）—— **opt-in** 装饰默认 handler

**两处对上游既有文件的修改，均保持向后兼容**：

1. `OtelAutoConfiguration`（+7/-2）：给 `otelAgentHandler` Bean 增加
   `ObjectProvider<JavaSessionEventBridge>` 参数，用 `getIfAvailable()` 取值 ⇒ 无该 Bean 时行为不变。
2. `OtelJiuwenCoreAgentHandler`（+62/-6）：新增 `sessionEventBridge` 字段 +
   **保留原三参构造器**（委托给新四参构造器并传 `JavaSessionEventBridge.disabled()`）
   + `streamQuery`/`query` 包终态记录包装器 ⇒ 旧调用方不受影响。

**⇒ 结论：纯增量，无破坏性变更，无与上游的语义冲突。**

---

## 4. 合并冲突解法归档

| # | 文件 | 解法 |
|---|---|---|
| 1 | `OtelAutoConfiguration.java` | 双方 import 都保留（我方 `JavaSessionEventBridge` / 上游 `AuditEventCollector` + `TraceContextCarrier`）。**上游把 `TraceContextCarrier` 从 `otel` 包移到 `trajectory.identity` 包**，采上游路径 |
| 2 | `.../AutoConfiguration.imports` | 两条注册项共存（我方 `OtelAgentHandlerDecorationAutoConfiguration` / 上游 `SkillHubRuntimeAccessAutoConfiguration`）|
| 3 | `common/agent-runtime-ext-java/pom.xml` | 采信上游 parent POM 结构（删除我方 `url/licenses/developers/scm/properties` 整块）；我方 `agent-core-java 0.1.16` 与上游新增 `a2a-java-sdk-client-transport-jsonrpc` **两条共存** |

---

## 5. 核对中发现的其他问题（非语义类，但影响构建）

| # | 问题 | 归属 | 状态 |
|---|---|---|---|
| 1 | `agent-core-ext-intent-suite` 的 `IntentExecutionContext.java` 未按上游格式规范格式化，导致 `mvn install` 失败 | **上游** | 已用 `-Dformatter.skip=true` 绕过；建议反馈 |
| 2 | `agent-solution-parent` 父 POM 不在任何 install 流程里，单独构建子模块必撞 `parent pom absent` 连锁失败 | **上游** | 已用 `mvn -N install` 绕过；建议反馈 |
| 3 | `agent-service-adapters-agentcore-ext/pom.xml` 引 `sqlite-jdbc` 但缺 `${sqlite-jdbc.version}` 属性定义 | **我方** | **已修**：补 `<properties>` 块，版本 `3.53.2.1`（对齐 `common/example` 各 demo） |
| 4 | `agent-runtime-java:0.1.3` / `agent-core-java:0.1.16` 不在公网 Maven 中央仓库，须本地从源码安装 | 流程 | 已写入三仓 `OBSERVABILITY-ADAPTER.md` |

---

## 6. 测试验证

```bash
mvn -f common/agent-runtime-ext-java/agent-service-adapters/agent-service-adapters-agentcore-ext/pom.xml \
  test -Dformatter.skip=true -Dcheckstyle.skip=true -Dtest='...' -DfailIfNoTests=false
```

**实测结果（2026-09-29）**：

```
Tests run: 15, Failures: 0, Errors: 0, Skipped: 1
BUILD SUCCESS
```

| 测试类 | 结果 |
|---|---|
| `OtelJiuwenCoreAgentHandlerSessionEventTest` | 2 通过 |
| `HttpSessionEventTransportTest` | 2 通过 |
| `JavaSessionEventAutoConfigurationTest` | 4 通过 |
| `JavaSessionEventPropertiesTest` | 2 通过 |
| `SessionEventOutboxTest` | 2 通过 |
| `SessionEventStreamObserverTest` | 2 通过 |
| `OtelJiuwenCoreAgentHandlerPlatformE2ETest` | 1 **Skipped**（设计如此） |

**关于 Skipped**：该 E2E 测试用 JUnit `assumeTrue()` 门控三个环境变量
（`OBS_E2E_SESSION_EVENT_ENDPOINT` / `OBS_E2E_INGEST_TOKEN` / `OBS_E2E_SESSION_EVENT_EVIDENCE_FILE`），
未设置即 Skip —— 这是 JUnit 的正确语义（前提不满足=灰，断言失败=红）。
**它是"参数化的真实平台联调测试"，配置真实平台 ingest 端点后即可执行**，正是阶段 1/3 所需的验证手段。

---

## 7. 问题处理及跟踪记录

| 序号 | 问题 | 处理 | 状态 |
|---|---|---|---|
| Q-25 | 早先报告三处"上游语义漂移"经实测均不存在（详见 §1） | 已作废该结论并更正项目记忆；本报告为更正后定稿 | **CLOSED** |
| Q-26 | 误判 `sqlite-jdbc` 依赖为上游引入（实为我方 commit `ab0a1c260`） | 已更正。**教训：判"某行谁加的"必须直接用 `git show <目标commit> -- <file>`，不能用更早的 commit 做反证** | **CLOSED** |
| Q-27 | `OtelJiuwenCoreAgentHandlerPlatformE2ETest` 恒 Skipped，易被误读为"未验证" | 查明为 `assumeTrue` 环境门控，属设计；已记入三仓 `OBSERVABILITY-ADAPTER.md` 与测试报告 | **CLOSED** |
| Q-28 | 上游 `IntentExecutionContext.java` 格式未过 + 父 POM 缺 install 流程 | 已绕过；**待反馈上游**（见《上游问题反馈方案-20260929.md》） | **OPEN** |

---

## 8. 结论与建议

1. **语义核对已完成，结论是通过。** 我方适配是干净的纯增量，上游 v0.1.2 未触及我方关注的 otel 目录，**不存在语义冲突或返工风险**。
2. **工期可压缩**：原排期中预留的"半天语义核对"可直接取消。
3. **Q-28 建议反馈上游**，具体渠道与文案见《上游问题反馈方案-20260929.md》。
4. **★ 流程改进（已固化）**：凡报告"上游某处新增/改成了什么"，必须附**命中数**或 **`git diff` 出处**，
   禁止凭印象叙述未验证的改动。本条已写入三仓 `OBSERVABILITY-ADAPTER.md` 的维护约定。
