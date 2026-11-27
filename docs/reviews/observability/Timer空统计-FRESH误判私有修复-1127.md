# Timer 空统计误标 FRESH 私有修复归档（2026-11-27）

本报告归档独立查询侧修复，**私有组件与实际候选类门通过，现役装载/读回在该交付时NOT_RUN，整体PARTIAL**。Collector转换由A2另行处理；源运行旧失败原件不回写，也不把后续A2装载当作本线代跑。

| 记录域 | 实际结果 | 边界 |
| --- | --- | --- |
| 生产修复 | 仅PrometheusMetricQueryAdapter按catalog TIMER识别有效耗时；sum单独不作观测 | 不全局改MetricPoint、selector/权限、catalog、cache、选择层或源sum/count，不添加RUN名单与新状态 |
| 测试与证据补强 | 首轮5类58项0F/E/skip；补3个门后受影响两类14项0F/E/skip；实际候选Boot nested loader11项exit0 | 58与14存在重叠，不相加；实际11是制品门自己的分母，不算新增业务或Full |
| 正式案净变化 | 无效timer点走既有NO_DATA，原选择层整份SQL fallback，原私有门均实际执行 | 现役R4部署及历史QueryPort读回由A2唯一执行；后续窄门结果见追加节，本线未代跑 |

## 确定首缺与最小修复

旧adapter复用MetricPoint.hasObservation，sum>0即可留下count0、value/分位空的timer点；该点更新sourceUpdatedAt/FRESH，选择层因此不走fallback。私有修复按实际catalog TIMER：count存在时须有限且>0，且value或至少一项分位为有限非负耗时。无count时兼容旧value-only；有样本的0duration、counter/gauge真实0和某分位合法而其他缺失均保留。无有效观察返回NO_DATA，诊断NO_VALID_TIMER_OBSERVATIONS；不补0、不混拼主备字段。

基线固定9049CBD6AEF44D1096A23C7B816559263ED2C24DCD9DAEC793312A84451A9E54；候选E1ABB15D5F1DBA4F17EE45C9C194EADEE92D237AB1872F1F793A46B7437A8BA7。候选是精确9049仅替换受测adapter三个class成员的overlay，其余JAR成员/依赖/资源字节同；不冒称另一次整包Maven重建。1生产源、1测试、2fixture的SHA及patch在原manifest，源接收/stage/装载由A1/A2另管。

## 证据资格

actual-null-windows为本轮原认证QueryPort响应过滤派生；prom-vector-original为保存的Prom瞬时响应原字节。测试明确只把vector形状适配成单样本matrix交给已有parser，值/标签不变，不冒称真实query_range wire，不发HTTP。11新门还覆盖全0/NaN空窗、非法population、正count零耗时、counter/gauge0、部分有效历史点、旧value-only和合法fallback。Adapter、MetricPoint及选择层的实际CodeSource均来自候选JAR，无main编译输出目录。

首patch因原JSON无末尾newline拼接格式失败，142字节错误日志保留；修diff的无newline标记后apply-check0，原fixture未改。完整命令/退出码和实际Boot来源见精选回执/日志。没有复制JAR、活库、全量业务I/O或另跑测试。

后续A2部署的实际结果仅以以下追加节的独立原回执签收，不追改私有交付时状态。本次归档不请求网络/浏览器/服务，原私有manifest/HANDOFF与旧32件清单均保持原字节。

## A2 后续现役回执引用（09:16 SGT）

A2作为R4唯一执行owner于09:16:51交回READY：PID16412、实际JAR E1ABB15D5F1DBA4F17EE45C9C194EADEE92D237AB1872F1F793A46B7437A8BA7，保原H2/ALL。其合法00:45–00:55UTC历史QueryPort读回中，RUN002/003均为sql-fallback/STALE、各2个有效点、count各1：RUN002为5797.8951与11423.3076ms，RUN003为5791.4276与11421.6069ms；invalidPopulationPoints/noFiniteDurationPoints均0。历史数据按真实陈旧度标STALE，没有空统计误标FRESH，未强制切源/改cache/重写历史或新增业务输入。

此为A2独立装载及只读历史后端窄门，A4仅读取并逐字节归档其两份原回执，没有重新发HTTP/银行/浏览器或代跑。查询误标缺陷的现役后端窄门按该原回执已闭合；父案仍PARTIAL，不扩大为新Collector实际bank累计或平台UI通过。原私有HANDOFF的NOT_RUN是当时交付状态，保留不改；此节追加后续事实。银行22972/11940后续交A3唯一owner，本线无启停或新输入。

## 归档命名首缺与修正

初版归档将原交付manifest副本与生成的根manifest写成同名，生成后覆盖副本，原41路径收件单及“全部一致”结论撤回。原交付manifest始终在私有交付保持25CE...原字节；归档现另存private-delivery-manifest.json，根manifest.json仅作独立归档元数据。原canonical-document-handoff-01.json/02.json在私有目录保留为纠正历史；未留存初版错误根manifest的独立原字节，不反造旧原件。最终03清单在所有文件生成完毕后重新读取每个实际目标，逐一对原源字节/SHA/Git blob核同，且清单路径无重复、自指；不是只验copy瞬间。

## 精选原件

[逐文件来源、SHA与字节清单](../../tests/observability/evidence/timer-query-validity-1127/manifest.json)。归档原文/日志/响应均逐字节复制；这里只列必要原件，完整私有原件仍在原处保留。

| 原件 | 字节 | SHA256前12位 |
| --- | --- | --- |
| [HANDOFF.md](../../tests/observability/evidence/timer-query-validity-1127/HANDOFF.md) | 4021 | `E723508DBFF5` |
| [private-delivery-manifest.json](../../tests/observability/evidence/timer-query-validity-1127/private-delivery-manifest.json) | 3786 | `25CE2F3EEE47` |
| [receipt.json](../../tests/observability/evidence/timer-query-validity-1127/receipt.json) | 761 | `4A909F1B4F89` |
| [evidence/baseline.json](../../tests/observability/evidence/timer-query-validity-1127/evidence/baseline.json) | 687 | `F6CE27C35FB6` |
| [evidence/test-01-exit.json](../../tests/observability/evidence/timer-query-validity-1127/evidence/test-01-exit.json) | 644 | `6C029AC54977` |
| [evidence/test-02-exit.json](../../tests/observability/evidence/timer-query-validity-1127/evidence/test-02-exit.json) | 504 | `93587AD143F5` |
| [evidence/test-01.log](../../tests/observability/evidence/timer-query-validity-1127/evidence/test-01.log) | 63091 | `913E79AB59EB` |
| [evidence/test-02.log](../../tests/observability/evidence/timer-query-validity-1127/evidence/test-02.log) | 42332 | `AC455CF86624` |
| [evidence/artifact-test-receipt.json](../../tests/observability/evidence/timer-query-validity-1127/evidence/artifact-test-receipt.json) | 388 | `85514FF8E5F1` |
| [evidence/artifact-tests.log](../../tests/observability/evidence/timer-query-validity-1127/evidence/artifact-tests.log) | 7499 | `02FBD5E72BAA` |
| [evidence/apply-check-first-format-error.log](../../tests/observability/evidence/timer-query-validity-1127/evidence/apply-check-first-format-error.log) | 142 | `6024B8A51B64` |
| [after/observability/backend/src/test/resources/timer-validity/actual-null-windows.json](../../tests/observability/evidence/timer-query-validity-1127/after/observability/backend/src/test/resources/timer-validity/actual-null-windows.json) | 1089 | `14A97415B6BE` |
| [after/observability/backend/src/test/resources/timer-validity/prom-vector-original.json](../../tests/observability/evidence/timer-query-validity-1127/after/observability/backend/src/test/resources/timer-validity/prom-vector-original.json) | 3728 | `A2BE24CD1446` |
| [a2-live/live-receipt.json](../../tests/observability/evidence/timer-query-validity-1127/a2-live/live-receipt.json) | 4087 | `F13B87720423` |
| [a2-live/verify-backend-receipt.json](../../tests/observability/evidence/timer-query-validity-1127/a2-live/verify-backend-receipt.json) | 4819 | `012B4EE24C5A` |
