# 上游缺陷上报稿：`agent-runtime-java@develop` 0.1.4 与 `agent-core-java@develop` 0.1.17 签名不配套，对外无法编译

| 项 | 值 |
|---|---|
| 文档类型 | 对外可粘贴的缺陷描述（过程记录，不占 `docs/specs/observability/design/7x` 设计号） |
| 编制日期 | 2026-09-29 |
| 我方口径落点 | `00 §2` **R-36**、`72 §M` **OJD-27-R / OJD-46~OJD-50**、`docs/reviews/observability/Java可构建线收口-兼容探针重测报告-20260929.md` |
| 本文用途 | 发给 openJiuwen 的缺陷描述。**已由主人于 2026-09-29 单独提 issue**，本文件转为内部留档 + 升级触发判据来源；**后续会话不得重复提交同一缺陷**，只跟踪上游响应与 `JiuwenCoreAgentHandler.java:241` 是否修复 |
| 证据 | `tmp/debug/rtj-verify-0929/{a-head,b-dev,c-core-install,d-runtime-freshcore,e-runtime-patched,f-runtime-testcompile}.log`、`patch-checkpointconfig-main.txt`、`f-failing-test-files.txt` |

---

## 一、可直接粘贴的正文（中文，面向上游维护者）

**标题**：`agent-runtime-java@develop`（0.1.4）无法编译：POM 声明依赖 `agent-core-java` 0.1.17，但源码仍按 0.1.16 的 Map 形态配置访问器编写

**环境四元组**

- runtime：`agent-runtime-java` @ `develop` @ `c42eea2b` @（2026-09-29 14:13，`!212 merge for-core-dev into develop`）@ 完整克隆
  - `pom.xml:28` `<revision>0.1.4</revision>`
  - `pom.xml:36` `<agent-core.version>0.1.17</agent-core.version>`
  - `pom.xml:37` `<agent-core.git.branch>develop</agent-core.git.branch>`
- core：`agent-core-java` @ `develop` @ `7d06e39a` @（2026-09-29 16:15，`merge 930 PR: bugfix: issue 149,150,15…`）@ 完整克隆，`version=0.1.17`
- 参照可用线：`agent-runtime-java` 0.1.3（`<agent-core.version>0.1.16</agent-core.version>` / `<agent-core.git.branch>930</agent-core.git.branch>`）× `agent-core-java@930`（`308d7bbf`，2026-09-23，0.1.16）
- 构建环境：JDK 17+ / Maven 3.9，Windows；全部在 `git worktree` 隔离副本中执行，未修改任何上游检出

**复现步骤**

```bash
# 1) 先构建并安装 core（develop / 0.1.17）
git clone https://gitcode.com/openJiuwen/agent-core-java && cd agent-core-java
git fetch origin develop && git checkout -B probe-core origin/develop
mvn -DskipTests install                      # → BUILD SUCCESS（本次实测 5:30）

# 2) 再编译 runtime（develop / 0.1.4），不改任何代码
git clone https://gitcode.com/openJiuwen/agent-runtime-java && cd agent-runtime-java
git fetch origin develop
git worktree add --detach ../rtj-develop origin/develop
cd ../rtj-develop
mvn -DskipTests compile                      # → BUILD FAILURE，停在第 6/19 模块
mvn -DskipTests test-compile                 # → 另有 9 处错误，集中在 1 个测试文件
```

**实际结果 vs 期望**

- 实际：`agent-service-adapters-agentcore` 编译失败，唯一错误 1 处：

  ```
  service/agent-service-adapters/agent-service-adapters-agentcore/src/main/java/
    com/openjiuwen/service/adapters/agentcore/agentfw/JiuwenCoreAgentHandler.java:[241,96]
    incompatible types: com.openjiuwen.core.session.checkpointer.CheckpointerConfig
                        cannot be converted to java.util.Map<java.lang.String,java.lang.Object>
  ```

- 期望：`pom.xml` 声明的依赖组合（0.1.4 × core 0.1.17/develop）应当可直接构建。

**根因**

core 0.1.17 将配置访问器从 `Map` 形态改为类型对象：`com.openjiuwen.core.session.checkpointer.CheckpointerConfig`（提供 `getType()` / `getConf()`），KV store 亦类型化；而 runtime 0.1.4 的调用点仍按 0.1.16 的 `Map<String,Object>` 形态编写。同一处调用在 0.1.3 × 0.1.16 线上可正常编译。

**完整清单（共 10 处，2 个文件）**

1. 主代码 1 处 — `service/agent-service-adapters/agent-service-adapters-agentcore/src/main/java/com/openjiuwen/service/adapters/agentcore/agentfw/JiuwenCoreAgentHandler.java`

   | 行 | 现状 | 改法 |
   |---|---|---|
   | 241 | `Map<String, Object> checkpointer = RunnerConfig.getRunnerConfig().getCheckpointerConfig();` | 改为 `var checkpointer = …` |
   | 242 | `checkpointer.get("type")` | 改为 `checkpointer.getType()` |

   已验证：仅此 2 行修改后 `mvn -DskipTests compile` 达到 **19/19 BUILD SUCCESS**（1:26）。

2. 测试代码 9 处 — 同模块 `src/test/java/com/openjiuwen/service/adapters/agentcore/agentfw/DeepAgentTodoDefaultsTest.java`

   | 位置 | 错误 |
   |---|---|
   | `:50,102` | `CheckpointerConfig cannot be converted to java.util.Map<String,Object>` |
   | `:54,62` | `java.util.Map<String,Object> cannot be converted to CheckpointerConfig`（`setCheckpointerConfig` 入参） |
   | `:69,64`、`:99,39`、`:120,39`、`:132,39`、`:159,39`、`:170,39` | `no instance(s) of type variable(s) K,V exist so that java.util.Map<K,V> conforms to CheckpointerConfig` |
   | `:113,41` | `no suitable method found for thenReturn(com.openjiuwen.core.foundation.store.kv.InMemoryKVStore)`（KV store 类型化后 mock 失配） |

   注：`test-compile` 通过不等于断言仍成立——`DeepAgentTodoDefaultsTest` 断言的正是"checkpointer 为 redis 时才切换 Redis todo 存储"这一行为，改完需实际运行该模块测试。

**建议修法（二选一）**

- A. runtime 侧补齐上述 10 处，与 core 0.1.17 对齐；
- B. 将 `agent-core.version` / `agent-core.git.branch` 回指 `0.1.16` / `930`（我方实测该组合 19/19 可构建）。

**我方立场**

在修复之前，我方交付线锁定 `0.1.3 × core 0.1.16 / branch 930`。我方不打算在本地 fork 长期承载该补丁（会破坏版本可追溯性与四元组取证纪律）。请告知修法选择与预计合入时间；我方以 `JiuwenCoreAgentHandler.java:241` 一处 diff 作为升级触发判据，不重复全量重编。

**另请确认一处并发正确性（非阻塞）**

0.1.16 的 `core/src/main/java/com/openjiuwen/extensions/tracerotel/OtelRail.java:65` 以**实例字段** `private TraceAgentSpan rootSpan;` 保存根 span（在 `:85` 赋值、`:105` 判空、`:124` 置空）。若单个 `OtelRail` 实例被并发调用共享，兄弟请求的根 span 会相互覆盖，导致 trace 父子关系交叉。0.1.17 已将其改为放入 `ctx.getExtra()`（`OTEL_ROOT_SPAN_KEY`）。如 `930` 仍属受支持分支，建议同批回并该修复；我方将新增用例 `OJ-JAVA-07` 覆盖"并发 sibling 不串父链"。

---

## 二、我方内部结论（不随正文外发）

| 点 | 结论 |
|---|---|
| 交付线决定 | 一期继续 `0.1.3 × core 0.1.16 / 930`；`.17` 升级降格为"门槛已探明的 0.5–1 pd 预备任务"，触发条件 = 上游修了这 10 处，或客户需启用上游 `OtelRail` 的并发正确性 |
| 能力影响 | 留 `.16` 对我方 5 核心功能损失≈0（会话身份由我方 `agent-solution` 扩展三处 `session.id` 写入提供，上游 `.17` 给的是未治理的 `openjiuwen.session_id`；`agentteams/observability` 两条线都有；两条线均不产 Java 业务指标；`.1.4` 观测面 0 增量） |
| 新增用例 | `OJ-JAVA-07`（并发父链，P0）、`OJ-JAVA-08`（I-13 装饰边界，P0）→ 专项基数 92→94，P0 62→64 |
| 待主决 | ~~发出渠道~~ **已定：主人于 0929 单独提 issue**；仍待定的是是否抄送 `agent-core-java` 维护者，以及上游修法选 A（补 10 处）还是 B（`agent-core.version`/`git.branch` 回指 `0.1.16`/`930`） |
| 取证纪律 | 本稿所有数字均由命令实测（构建 exit code、模块计数、`[ERROR]` 去重计数）；`0.1.17-uc0929` 是我方为对照实验新建的临时 Maven 坐标，不代表上游构件 |
