# Jiuwen Java 高码外包70开发续作

2026-11-10（SGT），规则 2026-11-05.r2。以 W/S/U 原分支、原件和逐单元白名单交付。首批状态见[专项交接](../tests/observability/Jiuwen-Java高码-外包70续作与证据交接-1110.md)。此处记录需要复核的合同和实际停止点。

## P10 运行采集入口

当前已授权窗口正常返回 READY 后，仍持有原进程、且在回收之前，从 W 执行：

```powershell
python -B -X utf8 scripts/observability/p10_capture_business.py --run-root <RUN_ROOT>
```

采集器读该窗的 `run-meta.json`、`evidence/owners.json`，用 Windows 监听快照和进程创建时间比对已登记 PID。两栈均为 READY、夹具 ON、运行目录一致才开始写。只向两栈已核本地监听发送业务查询。保留 8 份实际响应及 `evidence/business-capture/{pl-capture-receipt,phase-verification}.json`。目录已存在拒绝覆盖，财富中途未到预期阶段则后续同会话问题不再发送。退出 0 为响应阶段通过，1 为采集或阶段结果红，2 为窗口准入或读写错误。调用者按原窗口合同回收自己的进程。

验证使用现有组件测试入口，由本机 HTTP 测试服务发送两栈格式的响应，真实校验监听归属，采集 8 次实际请求。六项组件通过，exit 0。再次调用同目录在请求前拒绝。对已回收 0025 调用真实入口，实际 exit 2 且没有新建采集目录。历史业务原件仍由独立回放入口验证。日志位于 `tmp/test/p10-live-capture-1110-tests-confirmed.log` 和 `tmp/test/p10-live-capture-recycled-negctl-1110-final.log`。完整双栈新运行、PL-24、同 Trace 日志及 FE-11 分开保留。

## H-M11-INDEX 工具补门

使用现有 `BankNativeMeterPipelineAcceptanceTest` 的实际入口。先检查整型及可精确转为 int，再核非负。负控覆盖负数、两侧越界会窄化为零的值、字符串、浮点和 null。正控为零及 int 最大值。既有原始流两轮标记的 6 个验证一同跑。

`python -B -X utf8 tmp/test/hm11_index_component_1110.py` 只读既有后端产物与测试依赖，编译本次测试源码到私有输出。javac 0、JUnit 14/14、进程 exit 0。命令、产物基准 SHA 和本次源码 SHA 见 `tmp/test/hm11-index-component-1110/receipt.json`。本次属于组件验收器修复，外部模型计量原生窗未重跑。

## 待源与待裁决

| 单元 | 待确认点 | 可独立推进的工作 |
| --- | --- | --- |
| P10 | PL-24 的真值层继续按已裁定的账户 SQLite 与产品 fixture 分源。需明确本次候选哪两处可交同轮结构化工具输出，及两个运行源的受治理日志出口。旧 `0025` 文本未暴露所有字段，日志冷库零行。若要加新日志来源，先与主线核日志 owner、脱敏字段与 Trace 上下文边界。 | 业务采集入口、权限负控与 D73-P01 组件已交。下一窗复用固定角色前置与进程所有权，逐栈记录 fixture、实际 API、原 DOM、认证 Trace/日志。FE-11 仍逐 A01–A12 判定。 |
| P06 | Route B 的真实 identity 产生边界、attempt 所属执行域和 phase 状态仍需源侧共同确认，独立账本须可在读平台结果前冻结。主线已给 `--source-envelope-v1 --time-unit epoch_ns` 与显式启用合同。 | 使用已交 tapA 新工具，等待独立预置与真实双路绑定后先单轮。历史 pre-SQL 5/5 与 oracle NOT_RUN 分列。 |
| P07/H-M9 | 已批准的 D67 真实 provider 源可复用。逐调用唯一性需用同候选的独立受控调用原件对账，需主线协作核定 provider 见证来源与可用制品。 | D54 原归档限定复核已完成。保留 AGT-020 WAITING_SOURCE。 |
| P05/P05a | Root 裁定与辅助完成的可消费接口、模型完成和真实 attempt 仍缺同一窗口。THINK/Replay 待原 owner 提供安全投影与 Replay 原件。 | 继续使用 r18/r6 各自边界。现有求值器拒绝以其它 attempt 的辅助信号推断当前 Root。 |
| P09 C-11 | W 的 1106 工单记载历史 `window-1106n` 八项联调与 1107 停放。原停放路径和该窗目录当前均不在 W，历史结论按工单范围留存。主线已提供 `b8101c3` 原身份包和固定 JAR，不应重写 verifier 或 Redis owner。新 HTTP 装配需要在当前 workflow 构建中只恢复 C-11 所需调用链，明确新会话创建引用的稳定来源与请求头映射。C12/C13 待主线原执行，受限 D87 不能作为公开接线。 | gateway 转发已补安全负控。优先寻找原停放件或按权威接口重接 C-11，接通后实测撤权、跨 caller、未知会话、创建重放和绑定卡片。仅针对 W HTTP 适配落盘。 |
| 工具 Minor | H-M11-INDEX 组件补门已交。M36-M01 需独立 Runtime 测试位置。 | 其它 Minor 保留逐 ID 队列，复用等价现行修复需各自核原件。 |

## 主线协作

在「OpenJiuwen Java 主线任务-new」直接确认固定源码、制品和责任。新决策先在本文件登记依据与影响，再进入独立可审单元。主线 94 案、D89 与资金执行恢复由原负责人跟踪。
