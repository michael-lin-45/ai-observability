# 指标映射与拒收对账逐案验收（2026-10-12）

## 1. 范围与当前结论

本首段已完成。最新默认fresh `mapping-full2` / `target-20261012-061113`：**1154/1154、204 XML、0 failures/0 errors/0 skipped、BUILD SUCCESS、exit0、10:36**。607文件编译输入树前后SHA相同；[fresh全量摘要](evidence/jiuwen-mapping-20261012/final/fresh-full-summary.json)记录实际XML求和、九专项方法及日志/源码/原件SHA，不复制含认证properties的完整XML。最新九HTTP方法 **9/9、17.252s**；新增规范TTFT、token固定标签和逐请求SQL证据均已运行，不以补前全量代签最新测试源。

逐原判据签收下表八个T0 ID，正式 **104 PASS/101 NOT_RUN/24 BLOCKED**（OJ30/49/15未变，T074/52/9）；229分母不变。125未签=72本地+13依赖+22Studio生产后续+18外门，原92本地本包关闭8、与前包12共20，不从九JUnit方法换算九原案。24 BLOCKED原样保留，其中18外门、6Studio生产；不是24全为外部条件。

[最终精选manifest](evidence/jiuwen-mapping-20261012/final/manifest.json)索引九份安全SQL/HTTP投影及原件SHA，含25份逐请求SQL事实：六组9、TTFT8、token2、provider1、legacy3、catalog fallback1、版本1；未知属性两入口和未知metric另有拒收/末次表快照。逐请求投影省略完整行元数据，完整JSON保tmp原件，未声称精选等同完整行。旧run3精选及full1保留历史，旧测试源副本SHA相符，不被覆盖。

在 dev-jiuwen 保留既有修改，新增 MetricMappingHttpAcceptanceTest；真实随机端口 HTTP、唯一 H2 内存库、机器认证、真人登录/CSRF、SQL、管理查询及运维认证端点。只替换外部 Redis recent-list 副作用，不签 Redis 摘要、共享栈部署、原生 UI 或客户 Collector。未启停共享栈、未连共享恢复库、未升级 SDK。

修复 MAP-1012-01：目录认识 token 规范名但缺少 type 不能确定 RUN-011/012，原拒收误记 NAME_MISMATCH，改归 UNMAPPED，同时保零事实/台账/API/counter 一致。没有增加 profile 规则、伪造目录 ID、修改数值或放宽身份校验。

历史阶段（已被本节最新结论覆盖，不作现行统计）：当前修后 fresh 定向运行中；正式仍 96 PASS/109 NOT_RUN/24 BLOCKED、80 LOCAL，以下是候选断言而非提前签收。原 229 分母、Studio 生产与外部门不变。

历史阶段（以本节顶部末次结论为准）：阶段更新：mapping-run3 默认fresh target20261012-055601已 **9/9、0F0E0skip、BUILD SUCCESS、exit0**（XML70.678s、Maven3:10）；默认fresh全量mapping-full1运行中，尚不改正式账本。9份[精选SQL/HTTP证据](evidence/jiuwen-mapping-20261012/manifest.json)与原件SHA、607文件编译输入树SHA已保存。精选明确是测试结束的SQL末次快照：逐名方法会在每次独立实存断言后清隔离事实，不将最后一行冒称所有请求的完整SQL历史；先前断言由固定源码SHA和该方法JUnit通过共同取证。

历史阶段（覆盖缺口已补）：核历史 `6d5116a^` 的resolveMetricId/normalizeLegacyMetricName后补发现：规范TTFT原名尚缺独立HTTP输入，MAPE02先不签；补该请求后须新默认fresh全量，full1只作为补前阶段回归。其余原名、旧ID和三canonical已逐项对历史常量核，不以新profile输出生成期望。

历史阶段（full2已由本节顶部核签）：后续进度（覆盖上段“待补”）：full1默认fresh target20261012-060012已1154/1154、204 XML、0F0E0skip、exit0、9:53，旧测试源SHA与留档副本一致。随后已补规范TTFT原名、token固定标签断言及每请求SQL事实记录，最新full2默认fresh target20261012-061113运行中。生产代码没有再改；原run3/full1精选保留历史，不当作新测试源证据。最终签收待full2真实退出与XML核对。

## 2. 原案与独立断言

| 原案 | 方法 | 全部核对点 |
|---|---|---|
| TC-MAPE-02 | mape02SixLegacyGroupsAreIngestedIndividuallyWithIndependentIdsAndUnits | 六组旧链各名字单独请求与实存：显式 ID、legacy duration、规范 duration、legacy input/output、TTFT族及规范TTFT原名、规范 token input/output；共九请求，RUN-004/005/011/012、规范名、系统、instrument、token固定标签及单位均按固定字面量核对，1.2s=1200ms、1.2ms仍1.2 |
| TC-MAPE-03 | mape03EveryTtftVariantAndItsMixedCaseNormalizeToOneCanonicalName | first_token、first.token、time_to_first_chunk、ttft 四个原名，各普通及混合大小写，八次请求均 RUN-004/统一规范名/1200ms，无拒收 |
| TC-MAPE-04 | mape04TokenTypeInputOutputAndMissingHaveDistinctFactOrUnmappedDisposition | input/output分别RUN-011/012且规范名同一；缺type零事实，UNMAPPED台账计1、管理API可见、实际治理counter较发送前加1，不以resolver返回值代整链 |
| TC-MAPE-06 | mape06EqualProviderAliasesCollapseAndConflictingAliasesFailValidation | 两provider别名同值只保provider单值；冲突校验失败、零事实、FIXED_TAG_MISMATCH台账与API可见，不能静默选一 |
| TC-MAPE-07 | mape07AllThreeLegacyNamesPersistTheirCanonicalNames | llm.operation.duration、llm.token.input、llm.token.output逐个实存相应canonical、ID、单位与数值 |
| TC-MAPV-05 | mapv05CatalogGovernedCanonicalWithoutProfileIdStillPersists | 无profile显式ID规则的ai.agent.question.total.count按目录USG-003入库7，规范名/身份不变；认证API成功且applied_systems正确。不声称短窗查询点非空 |
| TC-MAPV-06 | mapv06HealthAndMetricQueryPublishBothVersions | 实际运维认证health的semanticMapping.details与实际业务查询meta同时显示semantic_mapping_version=2026-09-22.1和同一非空catalog_version |
| TC-KEY-08 | key08UnclassifiedOpenjiuwenAttributeIsDroppedFromSpanAndLogAndAccounted | 未归档openjiuwen属性分别进入span/log入口，未知键和值均不实存，普通属性保留；UNCLASSIFIED_KEY计2且管理API可查。不是只测未知metric名 |

附加 newOpenjiuwenMetricIsUnmappedAndVisibleToAdministration 验证未知metric名字UNMAPPED/零事实/管理API，不新增正式案。九JUnit方法不能自动换算九个原案；本包候选恰为八个T0原案。

## 3. 失败记录与根因

- mapping-run1：默认fresh target20261012-054752，8方法3F/0E/0skip、Maven2:49、exit1。token缺type真实误分类；两MAPV方法的夹具混淆HTTP200与业务code0。四TTFT初版带前后缀，后续改原名及各混合大小写。失败原件保留。
- mapping-run2：默认fresh target20261012-055138，8方法3F/0E/0skip、Maven2:30、exit1。误分类独立再次复现；两个MAPV夹具新增step1m，但当前目录只允许5m，响应业务400。不是平台新缺陷，不扩大窗口合同；改回5m，不添加原案没有的非空查询点签收条件。
- 原案复核发现初版KEY08只测未知metric，不完整覆盖未知属性治理。未据此签收，补span/log未知属性/保留正控制，另留未知metric为附加防护。
- 最小生产改动仅 OtlpParserService.reasonOf 对 catalog 报身份缺失或歧义的错误归UNMAPPED；唯一规范名fallback、显式错误ID/名称、instrument/unit/冲突仍走原治理。真实SQL与台账证明问题在拒收分类层，非存储误入。

- 文档补丁两次绝对路径写入失败，其余先写文件实核存在，改相对路径后同一补丁成功；未改ACL/系统编码或安全策略。隔离测试和代码源未因此受影响，不作为业务缺陷。系统Python缺PyYAML的只读目录检查改为文本枚举，无新安装。

- full1默认fresh1154/204 XML、exit0、9:53后发现规范TTFT原名还需单独HTTP；补测试/逐请求SQL，不改生产，再做full2默认fresh1154/204 XML、exit0、10:36，才核签八案。后者源码树守恒，旧源码/失败/补前通过均不覆写。
- 回写账本首生成补丁的中文路径编码损坏，apply_patch读取目标即失败，未改正式行；重生为明确UTF-8及ASCII JSON传输后八行准确应用。再用既有覆盖守卫重生T0摘要，135条判定保留，不使用discard-verdicts。

HTTP `parsed` 统计已解析输入点，非法点仍可HTTP200ACK但不入正常事实；provider冲突的“校验失败”由零事实及FIXED_TAG_MISMATCH持久台账/API共同证明，不能把HTTP成功或parsed1理解为业务接受。MAPV05签规范名无ID规则的实存，MAPV06签实际版本，不声称本包查询曲线非空。

## 4. 复跑与边界

```powershell
./mvnw.cmd -o -f observability/backend/pom.xml '-Dtest=MetricMappingHttpAcceptanceTest' '-Dtask1.evidenceRun=mapping-repeat' test
./mvnw.cmd -o -f observability/backend/pom.xml '-Dtask1.evidenceRun=mapping-full-repeat' test
```

每次数据源清理前检查独立mem前缀，只清本fixture表。原件在tmp/test/jiuwen-mapping-20261012的run目录，排除登录/CSRF/认证头；日志和XML可能包含运行属性，不直接提升全XML。定向与默认fresh全量必须实际exit0并核XML后才签完整原案。96项真实旧新双跑、profile移除、运行期文件修改、单位待目录的页面语义、性能及最终整包独立审核仍待，不借本包关闭。

## 5. 剩余与下一步

末次核验：账本守卫10/10、矩阵工具10/10、四套账本check通过，表格真缺陷0、git diff --check退出0。启动与末次未签ID集合精确只减少本包八项、无新增/丢失其他ID，其余判定一致；用例头部更新后重新生成矩阵校准source_line。九份final原件/精选、四源、专项XML、全量日志SHA及607源码树均复核相同。只读终核脚本初次因系统默认GBK读UTF-8库存失败，明确UTF-8后完整复核exit0，不改库存/环境；不是业务失败。此核验为作者逐项复核，最终独立整包审核未关闭。没有新增提交或推送。

本包是共享后端合同验收，未启停共享栈、未连接历史库，也未改前端或运行原生应用。运行中旧制品不会自动获得本修复，后续保库部署/原生业务与UI验证仍需独立执行；前端早前898不作为本轮新回归。

- TC-MAPE-01：96目录固定输入与真正旧路径/新profile双跑逐指标CSV；不能拿profile自身作旧oracle，WAITING不造零。
- TC-MAPE-08、MAPV-07：实际独有profile移除、隔离classpath文件运行期变化不热加载；不以不存在reload方法代验。
- OJ-METRIC-03、KEY09/10及Micrometer混批：待目录disposition、readiness/UI及运维/业务分离需完整证据；本包1200ms单位切片不代签。
- 原生高码/Swarm工具链与五页往返、余下摄入治理/权限/UI、生产Studio及真实外门仍见逐案矩阵。冷性能、最终整包独立审核仍OPEN，作者核签不是独立准出。

本包Ruling：仅按已授权A3补完整原案，不更改正式判据；现有能力首绿不伪造RED，不借后端合同签原页面或外部依赖。代价是其他局部证据充分但原案不完整者仍保持未签，而不是提前宣称交付完成。
