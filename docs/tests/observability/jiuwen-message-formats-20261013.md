# OJ-TRACE-05 消息格式兼容收口报告（2026-10-13）

## 结论

OJ-TRACE-05 已完成并签收。实现限于 Trace Detail View 的只读消息投影：根据已持久化的 `openjiuwen-v1`、producer flavor 和 language 三元组选择格式；Python 高码接受 JSON 与受限历史 Python literal，Java 高码只接受 JSON。canonical IO 优先，原始 attributes/SQL 不变；格式错误保留受治理原文并显示降级状态。此格式路由不授予查询权限，也不独立证明数据来源真实性。

本批没有改后端生产代码、数据库 schema 或历史会话行；平台/原生 E2E 按设计向当前 H2 写入了合成验证会话/Trace/指标/事件，因此当前总行数会增长。没有清理或回写旧历史数据、启停/重部署共享栈、切换分支、提交或推送。

## 验证结果

- RED→GREEN：30 条消息格式组件用例中，先以 2F/28P 捕获未实现行为；实现及两项自审修正后，30/30 通过。末次完整前端日志中的回归子集：`JiuwenMessageFormats.test.jsx` 30、`tvdModel.test.js` 102、`TraceDetailDrawer.test.jsx` 56，合计 188/188。
- 前端全量：109/109 文件、955/955 tests，exit 0；生产构建 exit 0。248 个前端输入文件在测试和构建前后 SHA-256 一致。全量用时约 817 秒，构建约 40 秒。
- 后端默认 fresh 全量：1191/1191，212 个 XML，0 failure、0 error、0 skipped，BUILD SUCCESS；616 个后端输入 SHA-256 一致。后端源不属于本包修改面。
- 实际平台浏览器合同：4/4。合成 Python 历史 repr、Python 当前 JSON、Java JSON 和 Java repr 拒绝样例，均经本机 ingest HTTP、SQL 持久化、查询 API 到 Inspector 页面；它证明格式投影链路，不冒称原生业务对话。
- 原始 JiuwenSwarm 应用末轮：9/9，分组 5+1+1+2；实际使用原 Swarm UI。指标对账核对同一受控栈首个完整 5 分钟窗口，991 个源点、88 个匹配、0 失败；这是重核既有窗口，不宣称新采集第二窗口，也不代表客户 Collector。
- Java 末轮：当前仓新增 Demo UI 7/7，包含 Collector→SQL/API→平台回放、日志合同与授权边界；该 UI 不是上游官方 Java Studio 前端。
- H2 只读历史核验：迁移 `session-identity-v1` 为 COMPLETED；9 月 24 日前历史 session 604 条、turn 1405 条，SHA-256 与此前基线相同；非合同隔离记录 0。当前库总量会随本次验证新增样例而变化，不把总行数等同历史数据守恒。
- 精选证据 15 个文件的 secret scan 为 0 命中。

末轮日志中有 React 测试环境 `act`/Router 提示，以及 Windows Node wrapper 的 `DEP0190` 警告；命令仍 exit 0，测试无失败。它们不是本次消息解析失败，但应作为后续测试工具清理项观察。

## 两项自审修正

1. JavaScript 数值转换会舍入 `9007199254740993`。现在非安全整数使格式投影显式降级并保留原数字文本；`9007199254740991` 正控制仍可解析。
2. 非 Jiuwen 的标准 JSON 仍沿用既有通用角色展示；`UNDECLARED` 明确表示来源格式未声明，不再误报为“未解析”。

根 Span 本身为 LLM 且没有业务 root IO 时，Inspector 回退展示该同一 LLM Span 的 IO；不聚合子节点、不覆盖已有业务 IO。

## 证据与复现

- [证据清单及 SHA-256](evidence/jiuwen-message-formats-20261013/manifest.json)
- [平台截图：Python 历史 repr 已解析](evidence/jiuwen-message-formats-20261013/python-historical-repr-parsed.png)
- [平台截图：Java repr 明确降级并保留原文](evidence/jiuwen-message-formats-20261013/java-repr-fallback.png)
- 原始测试/栈日志保存在本机忽略目录 `tmp/test/jiuwen-message-formats-20261013/`；本报告及精选文件可用于复核。手工重跑应先按现有 stack 状态核对，不要重复启动或清理数据。

复现入口：`uv run pytest test/observability/acceptance_ledger_guard_test.py -q`；前端全量/构建按 `observability/frontend/package.json` 中脚本运行；后端正式验收使用默认 fresh 时间戳输出目录的 `mvnw.cmd -o -f observability/backend/pom.xml test`。平台 E2E 与 Swarm/Java 原应用分别见仓内 `test/observability/e2e-jiuwen-message-formats.spec.mjs`、`scripts/observability/verify-jiuwen-manual-stack.ps1`、`scripts/observability/verify-jiuwen-java-demo.ps1`；不要把平台格式合同夹具计为原生业务对话。

## 正式账本与剩余事项

仅将既有 `OJ-TRACE-05` 从 `NOT_RUN` 更新为 `PASS`，不增编号、不改分母。账本复核总计 125 PASS、80 NOT_RUN、24 BLOCKED；未签收 104 项分为本地 51、本地依赖 13、二期 22、外部门 18。修前 953 项前端结果和所有中间失败仍作为历史阶段证据，不替代本报告的末轮结果。

本报告不关闭 Studio 可信来源/能力声明裁决、TOPO-EXEC-03 敏感图 ID、旧 AuthShell 偶发等待、MAPE-01、洞察/真实依赖/冷端性能，也不代表独立整包代码审核已完成。Studio 原生前端本次未启动；只有用户此前锁定的后端轨 A 范围可继续，不以本案推定 Studio 的生产 DB、查询/UI 或能力声明已实现。
