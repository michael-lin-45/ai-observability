# M0–M1 两仓集成独立复核 · 2026-12-26

**本地集成范围通过。** 平台与应用已分别快进到下表候选。两项旧专项失败继续保留。后端全量首跑退出 1，整仓 acceptance、生产部署和发布均为 NOT_RUN。[76 号原判](../../../reviews/Agent-Insight/76-核心签收与遗留索引.md)净变化 0。

|仓库|原 develop|M1 来源|落地代码|
|---|---|---|---|
|ai-observability|33f6de326e4234f055a9a73512a492d3c6fcd323|78f73b7736fea4914b59f94bd9b3a256543762fa|1df29187ad6619895802d4ed0bf0ea1de8a8d49d|
|service-app-demo|544180ccc98f16326e23cd26744bfdb6858287a8|66d1d0cfca8ec348103f8cb12d8641e32633c882|04956f8c801fe3cac49cd1e95c4b88d38a269057|

## 生产修复

平台合并提交 0f4dc2f84d630624109ac21656ba55c082c122b4 保留两个父提交。11 个共同修改文件中 3 个文本冲突。D8 先按整条 Trace 授权，再做可信根筛选、计数与分页。混合域单侧查列表 0、详情 404，双域 1、200，依据 87 B09。保留 R75 旧单侧可见断言及差异。修正系统切换调用已移除的页面状态方法，复用详情快照清理。应用保留 D6/D7，集成额外修订仅限测试退出时对全局 SDK 线程池的误关。

## 验证增量

- [平台冻结清单](../evidence/int-m1-04715e-r2/platform-artifact-freeze.json) 对应 927d5246c1c18f03f17268e3a4c85e99724774a4。其后 15 个文件仅为后端测试。归档提交仅增加文档和证据。后端外层 JAR 为 dc7faddfc0b5cb2c93643c98ad32bbf0549e34894598add7c3400f1a2a0b34f2，清单为 d9f41bd593892f254ccb53b9110b98c8413fa73e05be2b5c6aa4f531b6db4940。实核 86 个文件、226 项内嵌、10 项依赖和 ACTIVE 目录。R1/R2 使用首版相同后端字节，后续只换前端，页面均以第二版裁定。
- 应用清单为 029fcf66bfe6c46c6318e3f3830655381da085d49050dfed9ed785590ac7616b。应用实装详见 service-app-demo/docs/tests/observability/Agent-Insight-M1-双仓集成-20261226.md。候选与快进后 split check 均退出 0。
- 前端首轮不完整输入与超时，补全后 44 项失败，修复后定向 60 项通过，全量 168 文件 1638 PASS、4 TODO，Vite 构建通过。应用两轮识别共享执行器阻塞，三跑出现 SQLite 回收锁，四跑 clean package 定向 70 项全过。保留全部首败。
- 平台后端 2757 项首跑为 2675 PASS、22 FAIL、9 ERROR、51 SKIP。原 develop 独立对照 113 项复现 25 条。另 6 条补独占 Redis 真健康依赖。按实际许可方法、整链授权、AGT-002 跨域禁止合算、URI 编码修正夹具后定向 100 项通过。按原案键去重复算为 2704 PASS、2 FAIL、51 SKIP，非一次全绿。跳过涉及历史旧包、真实采集源和外部联合夹具，详见受控逐案表。
- 两项未解决的基线失败均在合入前复现。BUS-015 满意度点缺系统归属，被 B14 拒绝，告警组修复归属后须验双系统 0.5/1.0。RUN-004 的洞察模型白名单用例未生成候选洞察，解释层的负控尚未得到证明，洞察组须在启用该链前核来源、P95 及失败回退。两项均不用于本次 R1–R8 通过举证。新请求 TTFT 另独立核算。
- 原始敏感扫描有命中，平台合入 93 处、后续夹具 1 处均为父侧继承，应用 13 处逐条复核为环境读取、空值处理和运行时构造等。未新增豁免。原始命令、退出、差异及阴性复核见受控记录。

|组|适用判据与实测|联验批及进程时间窗|
|---|---|---|
|R1|PASS · 通用域 7/3/10，缺帧为空，冷库逐键回执 COMMITTED/DUPLICATE/CONFLICT 各一。银行 CUMULATIVE 0→7/0→3，同窗 SQL 7/3/10，重投前后等值，四个源点；源点较旧故为 STALE。|run-metrics-3f16b162-766ab2（277.1 秒）|
|R2|PASS · 左闭桶终点与下一窗前两个毫秒点分属两窗。迟到开窗 WAITING_EVALUATION，重封 6/4/10。真实 Redis 777 在场，暂停 UNAVAILABLE 且无值，恢复 7/3/10。|run-metrics-3f16b162-766ab2（277.1 秒）|
|R3|PASS · 五个单域正例累计，列表总数及详情一致。错误 ERROR、取消 CANCELLED 且同键会话取消；成功重试列表标记 true，详情保留 ERROR/OK 两次。混合 Trace 单域 0/404，双域 1/200。冲突与竞争根不进默认列表。|run-final-ui-6086578f-d797c0（202.1 秒）|
|R4|PASS · 同短号初始本域两轮 200、对侧 404。新一轮授权后图详情及导出成功 2 格式。撤权三次 HTTP 行 [[404, 200, 200, 200], [401, 401, 401, 401], [404, 404, 200, 403]]，页面复验 {'detailHttp': 401, 'directDeny': 401, 'newDownloads': 0, 'detailStart': 56, 'graphHiddenAfterReload': True}。|run-final-ui-21c5badc-7af0d0（83.2 秒）、run-final-ui-6086578f-d797c0（202.1 秒）|
|R5|PASS · 模板绑定同版本并渲染，按系统显式请求。应用刷新和 F5 结果 {'inAppHttp': 200, 'browserReloadQuery': ''}，指标本页选域和刷新 {'chosenHttp': 200, 'refreshedHttp': 200}，选域实际显示检查 True。|run-final-ui-21c5badc-7af0d0（83.2 秒）|
|R6|PASS · 9 个类与冻结制品一致；父未到技术 0，父接收 202，技术首投 200 但丢 ACK，完全相同字节重发返回 duplicate，冷读技术行前后 1。|run-source-c57e9da6-fc73d0（248.7 秒）|
|R7|PASS · Java 首盘安全投影保留，实际 SQLite、平台、进程日志、中继与失确认重投媒介零哨兵。应用独立冷验打开 ro&immutable=1，事实摘要不变。|run-source-c57e9da6-fc73d0（248.7 秒）|
|R8|PASS · D8 开、关、恢复，列表与详情一致。14 个有库批的清权均通过，另有无库准入对照。端口释放及真实加载纳入清单。|run-final-ui-21c5badc-7af0d0（83.2 秒）、run-final-ui-6086578f-d797c0（202.1 秒）、run-source-c57e9da6-fc73d0（248.7 秒）|

同一批次时长不相加。主机曾有时钟跳变，进程时间窗不折算为人工工时。R5 实测页面含空态和等待，99 个 ID 的批查范围与界面一致，未据此签署 99 项数据精度。R6/R7 用冻结类和真实回环 HTTP。新 Web 请求、真实供方、其他宿主另计。

## 原证与回退

独占根 I 为 D:/CodexScratch/ai-observability/M1-integration/20261226-141401-04715e。平台 dev/release2，应用 app/release。I/audit 下 native-review-final.json、metrics-recomputed.json、ui-independent.json、r67-independent.json 及 gate-postland.json 是复核入口。I/dev/backend-first-to-final.tsv 保留逐条去向。18 个本轮原生 H2 的 10 个临时身份已清权，初次冷读发现 1 个仍生效，按本批核准身份同步后独立冷验为零，288 个事实项不变。早期 3 个失败批和首个无库预检的驱动原件不全，按当时摘要保留缺口。现用守卫四种拒绝及失败退出 7 已补实测。

落地后联合冒烟 PASS。run-source-smoke-2c74303a-6eb702（进程窗 69.6 秒）实核两仓代码、平台装载、应用 9 类与浏览器 18 个资源。驾驶舱 HTTP 200，授权会话回读 200、跨域 404。父事件 202，技术事件 200，重投 200 duplicate，冷读唯一技术行 1。独立读核与清权记录见该批目录。

[计划、受限索引与第六步记录位置](../../../plans/Agent-Insight/README.md)。两仓 refs/rollback/20261226-141401-04715e/develop 与同组 m1 已验证可达，完整 bundle 已离线恢复。旧 r6 与原应用回退 JAR 保留。平台合前 87 原清单记录的运行目录未见旧包，另以合前提交离线构建回退件，仅作恢复使用。恢复应在独立位置校验摘要，使用新身份与新库，禁止复用历史批准和密钥。

|受限映射|原路径数|独立内容数|映射 SHA-256|
|---|---|---|---|
|originals/map.json|227|216|25f7cf9dad791d0bc76a34c65fd5123d86277bd5eee615b4b26e169876c7cfb4|
|integration/map.json|1527|1406|27d26e52dd24d96e4d4e09aedb52d3d68d5419dbef4250d64ed5d00b6efbf2b5|
