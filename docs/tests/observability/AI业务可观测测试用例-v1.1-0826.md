# AI 业务可观测测试用例 v1.1

日期：2026-08-26  
状态：设计完成，待实现/执行  
说明：以下用例均使用确定性合成数据；“自动化”是目标门禁，不代表当前已通过。

> **v1.1 变更说明（2026-08-26）**：在 v1.0（0825）基础上新增 **E2E-004「指标实时监控」页面用例组**（§8 表格 + §8.1 详细用例），对齐新增规格《AI业务可观测落地设计规格-v1.1-指标实时监控页面规格-0826.md §14.4》。v1.0-0825 原文件保留不动。

## 1. 通用执行约定

- 每个用例记录实际版本、profile、开始/结束时间、命令、期望/实际结果和证据路径。
- 数据库断言在测试事务外重新读取；异步场景使用有界轮询，不用固定长时间 sleep。
- 事件/Trace ID 每次可生成，但业务输入、期望路径、指标数值和时间轴固定。
- 负向测试结束后恢复组件，并验证积压清空、无重复物化。

## 2. 配置、版本与 Collector

| ID | P | 场景/步骤 | 预期 | 自动化 |
|---|---|---|---|---|
| CFG-001 | P0 | 不设置敏感内容开关，加载 `ObservabilityProperties` | prompt/completion/graph-state 三项均 false | JUnit |
| CFG-002 | P0 | 显式尝试在生产 profile 打开敏感内容且无审批配置 | 启动失败或策略拒绝，不能静默开启 | JUnit |
| CFG-003 | P1 | 对比 dependency tree 与版本锁文件 | Boot/AI/SAA/OTel 版本一致，无意外分裂 | Script |
| CFG-004 | P0 | 用实际 Collector `--version` 和 `validate config-demo.yaml` | 版本匹配且配置通过 | Script |
| CFG-005 | P0 | 搜索权威 pipelines | 无 `tail_sampling`；`memory_limiter` 位于首个 processor | Contract |
| CFG-006 | P1 | 验证 exporter queue/retry 边界 | 队列有界、重试有最大耗时、失败指标可见 | Config test |
| CFG-007 | P1 | 验证 `demo-prom`/`demo-sql` 装配 | 仅 Metric query adapter 改变；Session 实现不变 | Spring context |

## 3. Session Outbox、Inbox 与回放

| ID | P | 场景/步骤 | 预期 | 自动化 |
|---|---|---|---|---|
| SES-001 | P0 | 同一事务写业务结果和 SessionEvent 后提交 | 两者与 Outbox 同时存在 | JUnit integration |
| SES-002 | P0 | 写入后抛异常回滚 | 业务结果和 Outbox 均不存在 | JUnit integration |
| SES-003 | P0 | 连续发布 100 个事件 | event_id 唯一；同 Session sequence 严格递增 | JUnit |
| SES-004 | P0 | backend 返回 2xx accepted | Outbox 变 SENT，记录 sent_at | Stub integration |
| SES-005 | P0 | backend 返回 duplicate | Outbox 变 SENT，不重试 | Stub integration |
| SES-006 | P0 | backend 返回 500/网络断开 | 回 PENDING，attempt+1，next_attempt 退避 | Stub integration |
| SES-007 | P1 | 超过最大重试 | 变 DEAD，可查询原因且正文不入错误摘要 | JUnit |
| SES-008 | P0 | Dispatcher 在 SENDING 时进程退出再重启 | 陈旧锁回收并最终只物化一次 | Integration |
| SES-009 | P0 | 两个 Dispatcher 并发抢占 | 每条记录同一时刻仅一个 owner | Concurrency test |
| SES-010 | P0 | 相同 event 投递两次 | 一条 Inbox/事件，一次物化；响应 duplicate | Backend contract |
| SES-011 | P0 | sequence 3 先于 2 到达 | 事件均追加，最终 Turn 顺序完整正确 | Materializer test |
| SES-012 | P0 | 同 sequence 不同 event_id | 隔离为 SEQUENCE_CONFLICT，不覆盖旧事实 | Materializer test |
| SES-013 | P0 | schema_version=9.9 | 进入 quarantine，不静默解析 | Contract |
| SES-014 | P0 | 删除一个 Session 读模型后执行重建 | 从事件恢复一致视图，无重复累计 | Integration |
| SES-015 | P1 | 只重建指定时间/Session 范围 | 范围外数据不变，操作写管理审计 | Integration |
| SES-016 | P0 | backend 停止后完成 10 个 Turn，再恢复 | Outbox 累积后全部送达，回放轮数=10 | Fault E2E |
| SES-017 | P0 | Collector/Prometheus 均停止后完成 Turn | Outbox 本地事实仍成功提交 | Fault E2E |
| SES-018 | P1 | Session 列表翻页并带筛选 | 每页 10 条，total 正确，筛选不丢 | API/UI |
| SES-019 | P0 | 打开 Session 详情 | Turn 顺序、意图、结果、耗时、trace/run ID 正确 | API/UI |
| SES-020 | P0 | 点击 Turn“查看链路” | 打开对应 trace/graph run，不串会话 | UI |
| SES-021 | P1 | 原文未授权访问 | 403/NOT_IMPLEMENTED；不返回 payload | Security API |
| SES-022 | P0 | 授权原文访问 | 仅目标 payload 解密，写完整访问审计 | Security integration |

## 4. Graph 三级 Trace

| ID | P | 场景/步骤 | 预期 | 自动化 |
|---|---|---|---|---|
| TRC-001 | P0 | 执行 transfer-interrupt fixture | 恰好 1 个 Graph Run Span，outcome WAITING_USER，非 ERROR | In-memory exporter |
| TRC-002 | P0 | 检查 fixture Node | 只有 extractParams/paramRouter/askReceiver 三个 Node Span | In-memory exporter |
| TRC-003 | P0 | 检查未执行路径 | 无 askAmount/executeTransfer Span | In-memory exporter |
| TRC-004 | P0 | 检查 Chat/Tool 原子 Span | 父级为实际 Node，父子时间包含关系成立 | In-memory exporter |
| TRC-005 | P0 | 执行 resume-success | 新 Graph Run，以 Link/resume ID 指向上次 Run | In-memory exporter |
| TRC-006 | P0 | 模型真实异常 | Node/Run outcome ERROR，错误类型低敏 | JUnit |
| TRC-007 | P0 | 业务取消/中断 | CANCELLED/WAITING_USER，不被记成 ERROR | JUnit |
| TRC-008 | P0 | 同时启用 Agent、Spring Observation、现有 AOP | 每个逻辑边界只出现一次 | Trace fixture |
| TRC-009 | P0 | 并发执行两个 Session/Reactor 流 | trace/session context 不串线 | Concurrency test |
| TRC-010 | P1 | UI 打开 Span 树与瀑布 | 树父子关系、时间轴、状态和 Graph 名称一致 | UI/E2E |
| TRC-011 | P1 | Trace 无 session_id | Trace 可独立诊断，UI 明示未关联而非伪造 | API/UI |

## 5. 安全、脱敏与日志

| ID | P | 场景/步骤 | 预期 | 自动化 |
|---|---|---|---|---|
| SEC-001 | P0 | 将 5 个 canary 放入 Prompt/Response/State | 导出的 Span/属性零命中 | JUnit scan |
| SEC-002 | P0 | 同一 canary 经过普通日志和异常路径 | 日志零完整命中；仅允许规定掩码 | Log capture |
| SEC-003 | P0 | Session HTTP 投递失败 | 日志无 request body/response body/auth header | Log capture |
| SEC-004 | P0 | 卡号/手机号/证件号结构化字段 | 按策略掩码/token 化 | Unit |
| SEC-005 | P1 | 未知复杂对象作为 attribute | 整体丢弃并记录低敏治理计数 | Unit |
| SEC-006 | P0 | 高基数 ID 写 Metric tag | Recorder 拒绝；生产计治理错误 | Unit |
| SEC-007 | P0 | 修改 payload_ref 越权读取 | 403，写拒绝审计，不泄露存在性 | API security |
| SEC-008 | P1 | Payload 密文被篡改 | 完整性校验失败，不返回部分明文 | Integration |
| LOG-001 | P1 | 按 level/service/trace/time 检索 | 结果和分页正确，可跳 Trace | API/UI |
| LOG-002 | P1 | Collector 停止，应用继续写滚动文件 | 主流程不失败，恢复后状态可诊断 | Fault |

## 6. 指标、Prometheus、SQL 与 Redis

| ID | P | 场景/步骤 | 预期 | 自动化 |
|---|---|---|---|---|
| MET-001 | P0 | 加载生成 catalog | 恰好 84 个唯一 metric_id | Contract |
| MET-002 | P0 | 检查状态统计 | 与批准矩阵一致；24 个待源项显式标记 | Contract |
| MET-003 | P0 | 检查原表六个灰色 ID | 均保留且 implementation_priority=LOW | Contract |
| MET-004 | P0 | BUS-019/QLT-011 别名 | 指向同 canonical metric，不重复累计 | Contract |
| MET-005 | P0 | RUN-011/012 token 用法 | 同标准名，用受控 `gen_ai.token.type` 区分 | Contract |
| MET-006 | P0 | 注册同名不同类型指标 | 测试/开发启动失败，不能静默覆盖 | Unit |
| MET-007 | P0 | 传未允许 tag/高基数值 | Recorder 拒绝或丢弃并记录治理错误 | Unit |
| MET-008 | P0 | 固定 histogram 值集 | count/sum/buckets/P50/P95/P99 符合预期 | Unit |
| MET-009 | P0 | 仅有平均值无 buckets | percentile 返回 null/UNAVAILABLE，不伪算 | Unit |
| MET-010 | P0 | 模型/工具/Graph 固定调用 | Counter/Histogram 只增一次，无重复 owner | Integration |
| MET-011 | P0 | 评测源缺失查询意图准确率 | value=null、WAITING_SOURCE | Contract/UI |
| MET-012 | P0 | 同一 fixture 查询 Prom adapter 和 SQL adapter | metric/window/value/stats/status 规范化一致 | Shared contract |
| MET-013 | P0 | Prometheus 停止，SQL 可用 | 自动回 SQL，data_status=FRESH，source=SQL_FACT | Fault |
| MET-014 | P1 | Prom 停止且 SQL 暂不可用，有最近缓存 | 返回 STALE 和 freshness，不标 FRESH | Fault |
| MET-015 | P0 | Redis miss | 回源后缓存；响应值与源一致 | Unit/integration |
| MET-016 | P0 | Redis 停止/写失败 | 查询回源，Session/Trace ingest 不失败 | Fault |
| MET-017 | P1 | 检查 Redis key/TTL | namespace/环境/版本完整，无原文缓存 | Contract |
| MET-018 | P1 | promtool 检查 config/rules | 配置、recording rules、rule tests 通过 | Script |
| MET-019 | P0 | Prom exporter 同名类型冲突 fixture | 配置/启动失败并明确报警 | Integration |
| MET-020 | P1 | UI 展示全目录 | 84 项可查，状态/来源/优先级明确 | UI |

## 7. 告警与 AI 洞察

| ID | P | 场景/步骤 | 预期 | 自动化 |
|---|---|---|---|---|
| ALT-001 | P0 | 模型错误率规则 | 分母为模型请求数，不用总 Session 数 | Unit |
| ALT-002 | P0 | 单点尖峰短于 for_duration | 不触发 FIRING | Unit |
| ALT-003 | P0 | 连续超阈值 | 触发一次，fingerprint 去重 | Unit |
| ALT-004 | P1 | 指标恢复 | 生成一次 RESOLVED，关联原事件 | Unit |
| ALT-005 | P1 | 规则编辑/禁用 | 版本/审计正确，禁用后不评估 | API |
| ALT-006 | P1 | Prom/SQL rule adapters 使用同 fixture | 触发结论一致 | Shared contract |
| INS-001 | P0 | 生成洞察 | 含 evidence metric IDs、样本量、时间窗、source status | Unit/API |
| INS-002 | P0 | evidence=WAITING_SOURCE | 不生成数值事实或肯定结论 | Unit |
| INS-003 | P0 | LLM 返回与证据冲突的数值 | 服务丢弃/替换为事实证据，不落假值 | Unit |
| INS-004 | P0 | readonly=true 请求执行动作 | 拒绝写操作并留审计 | Existing+API |
| INS-005 | P1 | AI 洞察 LLM 不可用 | 指标/告警正常，洞察显示 ERROR/STALE | Fault/UI |

## 8. UI、E2E 与生产 readiness

| ID | P | 场景/步骤 | 预期 | 自动化 |
|---|---|---|---|---|
| UI-001 | P0 | 六大功能主导航 | 会话、链路、指标、日志、告警、洞察均可到达 | Playwright |
| UI-002 | P0 | 全局检索/筛选翻页 | 参数保留，无跨页数据错乱 | Vitest/E2E |
| UI-003 | P0 | WAITING_USER/WAITING_SOURCE/STALE badge | 文案和颜色语义明确，不伪装成功/错误 | Vitest |
| UI-004 | P0 | 检查一期导航/详情 | 无 Grafana 跳转或跨 IP | Vitest/E2E |
| UI-005 | P0 | 检查敏感投影 | 卡/证件/手机/Prompt 不完整展示 | Vitest/E2E |
| UI-006 | P1 | 1440×900 六页截图 | 无遮挡/横向溢出，树/瀑布可读 | Screenshot QA |
| E2E-001 | P0 | demo-prom 完整转账中断/恢复 | Session、两次 Graph Run、指标、日志、UI 关联一致 | Playwright+API |
| E2E-002 | P0 | 切换 demo-sql 重跑同 fixture | UI 无代码改动，规范化指标一致 | E2E |
| E2E-003 | P0 | 逐一停止 Collector/backend/Prom/Redis | 符合降级矩阵，恢复后无重复/丢 Session | Fault E2E |
| E2E-004 | P0 | 指标实时监控页面全链路（路由/渲染/筛选/搜索/排序/时间范围/详情/状态语义/5s刷新/数据一致性） | 对齐规格 §14.4 验收标准 1–9 | Playwright+API |
| PERF-001 | P1 | 固定并发下对比关闭/开启采集 | 记录延迟/CPU/内存开销，达到项目批准阈值 | Performance |
| PERF-002 | P1 | 10 万 Outbox fixture | Dispatcher 吞吐、最老年龄、恢复时间可测，无饿死 | Performance |
| PERF-003 | P1 | 高基数攻击输入 | series/Redis key 增长受控，Recorder 拒绝非法标签 | Performance/security |
| PROD-001 | P0 | 目标信创 DB adapter 契约 | 唯一、事务、并发抢占、LOB/时间、迁移全部通过 | 客户环境 |
| PROD-002 | P0 | HA DB/MQ/Collector/Redis 切换 | 达到批准 RPO/RTO，对账一致 | 客户环境 |
| PROD-003 | P1 | 一年容量与 legal hold 演练 | 容量、分层、销毁和保留证据通过 | 客户环境 |

## 8.1 E2E-004 指标实时监控页面（v1.1 新增）

> 规格依据：《AI业务可观测落地设计规格-v1.1-指标实时监控页面规格-0826.md》§14.4。  
> **历史基线（0826 DEMO）**：下表 78/84、「环比变化」、5s 刷新仍保留作当时记录。  
> **现行合同（0830V10 + 展示配置）**：95 全量 / 89 STANDARD；生产视图隐藏 LOW、D7 派生隐藏与 `WAITING_*`；详情「窗口变化」。自动化以 `test/observability/e2e-metrics-monitor.spec.mjs` 与《全量播种E2E失败修复-0909-测试方案》为准。
> 前置：demo-prom 全栈启动（start-observability-stack.ps1 -Component all），前端 127.0.0.1:8765、backend 127.0.0.1:9090、Agent 127.0.0.1:8080 均健康。

| ID | P | 前置 | 步骤 | 预期 | 自动化 |
|---|---|---|---|---|---|
| E2E-004.1 | P0 | 全栈 | 打开 127.0.0.1:8765，点击侧边栏「指标实时监控」 | 侧边栏出现该菜单项；路由跳转 `/catalog`；页面标题「指标实时监控」；顶部显示「实时监控 · 5s 刷新」实时状态条 | Playwright |
| E2E-004.2 | P0 | 全栈 | 进入 `/catalog` 默认视图 | 指标卡片区渲染 **78 个** STANDARD 指标（接口返回 84，前端过滤 6 个 LOW 灰标）；页脚说明「78 个有效指标（84 − 6 灰标暂不加）」 | Playwright+API |
| E2E-004.3 | P0 | 全栈 | 点击一级维度「D2 运行性能」 | 卡片仅剩 D2 组指标；出现该组二级维度 chips；再点二级维度多选过滤生效；点「全部」恢复 | Playwright |
| E2E-004.4 | P0 | 全栈 | 搜索框输入「TTFT」 | 命中包含名称/ID/口径含「TTFT」的指标；右侧「命中 N 个」实时更新；输入不存在的词显示空态文案 | Playwright |
| E2E-004.5 | P0 | 全栈 | 依次切换排序：按二级维度分组 / 按变化幅度 / 按状态 | 三种排序均生效：分组序（D1→D7→二级维度→优先级）、幅度序（\|环比\| 降序、分母 0 排尾标注「无前值」）、状态序（异常→预警→正常） | Playwright |
| E2E-004.6 | P0 | 全栈 | 切换时间范围 近 1h / 近 6h / 近 24h | 选中态高亮切换；趋势窗口随之变化（详情弹窗趋势图窗口一致） | Playwright |
| E2E-004.7 | P0 | 全栈 | 停留在页面 10s 观察卡片 | 5s 周期轮询 `GET /api/v1/metrics/realtime`；当前值/环比定时刷新；无整页白闪 | Playwright+Network |
| E2E-004.8 | P0 | 全栈 | 检查任一指标卡片 | 卡片含：名称、metric_id、当前值+单位、环比四象限语义色（时延升=红/降=绿，UV 升=绿/降=红）、状态徽标（正常/预警/异常/待接入）、来源、时间窗 | Playwright |
| E2E-004.9 | P0 | 全栈 | 点击指标卡片 | 详情下钻弹窗打开：当前值、环比、趋势图（history/query 时间序列）、时间窗、来源（data_source/collection）、口径 definition、分子/分母、聚合约束、状态与优先级 | Playwright |
| E2E-004.10 | P0 | 全栈 | 搜索一个 `WAITING_EVALUATION/WAITING_EXTERNAL` 指标（如 QLT-* 意图识别准确率） | 卡片显示「需外部输入/待评测」独立视觉状态（黄/灰 + 文案），**不显示为 0 或「正常」** | Playwright |
| E2E-004.11 | P0 | backend | `GET /api/v1/metrics/catalog`（默认）与 `?include_low=true` | 默认返回 78 项（implementationPriority=STANDARD）；include_low=true 返回 84 项（含 USG-014/015、RUN-015/016、QLT-013/016 六项 LOW）；字段含 metricId/displayName/dimension(D1–D7)/subDimension/status/definition 等 | API 契约 |
| E2E-004.12 | P1 | 停 backend | 停止 backend 后进入 `/catalog` | 页面明确标注「模拟数据」兜底（seeded 确定性），不混入假值；恢复 backend 后 5s 内回真实数据 | Fault+Playwright |

