# 身份规范化施工包独立只读复核（1011）

审查对象为dev-jiuwen HEAD2608496之后的工作区新包，并非HEAD自身的提交范围。审查方identity_normalization_review_1011只读，不修改代码/分支、不执行构建或操作服务/数据库。范围为openjiuwen五类、两个OTLP入口、隔离表及保留期、组件/真实HTTP测试；不包含其他dirty LangChain工作。

## 原始审查结论（保留，不追改为零问题）

无Critical，3项Important、2项Minor；结论为With fixes and fresh verification。

1. Important：NormalizedOtlpIngest原先先normalize后decode；resource session.id加字符串attributes会先withArray抛500；冲突alias加坏timeUnixNano会先过滤坏项再ACK200。原非法类型应400合同不能只依赖过滤后的DTO。建议原raw预检已知DTO字段形状、丢弃临时DTO而保raw，再规范化和最终解码。
2. Important：ObservationIdentityQuarantine仅治理payload_json，source_schema/producer_flavor/service_language标量列只是截短，可能旁路保存秘密或手机号。建议只保存确定枚举或UNSUPPORTED，原声明只留在受治理JSON。
3. Important：已注册langchain-v1而无任何声明，只因带openjiuwen.session.id baggage被启动Jiuwen逻辑并隔离；违反非Jiuwen不重新解释合同。建议去掉prefix-only激活，增加原JSON不变负控制。
4. Minor：normalizer遍历summary/exponentialHistogram，原parser parsed只遍历sum/gauge/histogram；把所有隔离数加回parsed改变计数。应单列原支持类型的隔离遍历数。
5. Minor：无声明metric不变不证明合法canonical metric重试幂等。需两入口同raw再投，SQL fingerprint/rowcount不变。

审查认可raw边界、候选冲突保留、可信登记归属、隔离在ACK之前、系统域幂等、单点证据/治理/保留期及真实SQL/HTTP测试方向。compound/header秘密键的后缀限定修法合理，不匹配plural token-count字段。

## 执行方裁决及跟踪

五项均与既有合同一致，不改变范围或验收门，采纳并以真实反例补证。已知null根曾错误ACK200，独立单案有效RED后加object根守卫；另秘密键限定后缀匹配先单案1F，避免qualified header/API-key漏值。上述作者先发现项不冒记成独立新增Important。

独立3项与2项Minor的修复/RED/GREEN及fresh全量结果待收口，不能用审查建议或源码存在销项。原生应用/浏览器兼容及冻结整包审查仍独立开放，本文仅本包范围复核。

## 独立修后源码复核（保留为第二快照）

同一只读审查方复核最新实现：五项原发现均已在源码与回归断言中处理，未发现新增blocking问题；这是源码评估，不是运行签收。具体落点：Facade先做已知DTO形状预检再规范化；quarantine三声明列使用枚举或UNSUPPORTED；normalizer不再prefix-only激活；sum/gauge/histogram拒收遍历数与隔离总数分离；HTTP新增合法canonical metric两入口重试fingerprint及行数守恒。qualified secret后缀修法合理。

当时最终定向GREEN仍在跑，审查方明确不裁定运行结果/full/native/部署/生产性能。原3 Important/2 Minor不撤回为零，不拿此次有限源码复核替代最终冻结整包审查。运行关闭证据另见后续测试报告。

## 审查不裁定事项及理由

执行方运行闭环追加（不是审查方执行）：修后默认fresh定向39/39，再无排除full target153648 1120/200 XML、0F0E0skip、8:09、exit0；五项本包发现有实际GREEN及全量支撑。原快照仍为3Important/2Minor，原生/部署/生产/最终整包边界不变，证据见jiuwen-identity-normalization-20261011。

- 全量回归：只读审查不启动JVM，执行方另取默认fresh证据。
- 原生Python/Java、浏览器：组件/夹具不能证明实际兼容。
- 共享栈与恢复历史库：本包明确不操作。
- Finance/Studio目标profile：无当前物理profile，不推断兼容。
- 认证重构、内部手工DTO的raw安全：超出已声明入口边界。
- 其他dirty LangChain：无关且未触碰。
- 生产性能/准出：没有原生部署及生产证据，不作裁定。
