# Jiuwen 双授权查询整案（2026-10-12）

## 末次验收条件与复跑

末次工具核验：四套账本check均exit0，守卫10/10与remaining10/10、表格真缺陷0、git diff --check exit0；其他ID人工字段摘要逐套不变，精选五JSON原件/精选SHA与内容均实核。查询包源码全量结束后开始日志包，后续源变化不回写本次冻结快照。未提交/推送。

- TC-QRY-01：真实指标曲线不带systemKey仅返回授权A=7/B=11；C=999在SQL中真实存在但不可见，每点保留systemKey并提供同值system_key。
- TC-QRY-08：Trace/会话/日志列表及大屏实际batch与时钟偏斜摘要，分别全集和显式A执行；保留各接口原字段及原分页合同，日志不凭空要求number字段。
- TC-QRY-09：VIEWER真实scope表恰两条，五类查询全集/收窄与服务端applied_systems一致；客户端伪造范围不能扩权，C和撤权后零scope真实403。授权内空指标200/NO_DATA，事实表查询前后相等。

五个JUnit方法不是五个新增正式ID。末次全量实际30次人查询（18个200、12个403），另有每方法12次机器摄入；每方法各五张事实表均有A/B/C三条，未授权系统不是空夹具。前端33例仅接口兼容回归，不是浏览器验收。五份精选JSON与原件JSON内容相等，独立字节SHA见manifest；JUnit XML含认证属性风险，只记录SHA、不提升原XML。

```powershell
.\mvnw.cmd -o -f observability/backend/pom.xml '-Dtest=AuthorizedSetQueryHttpAcceptanceTest' '-Dtask1.evidenceRun=query-repeat' test
.\mvnw.cmd -o -f observability/backend/pom.xml '-Dtask1.evidenceRun=query-full-repeat' test
# 在 observability/frontend 下执行接口兼容回归
npm.cmd test -- src/api/__tests__/normalizers.test.js src/api/__tests__/client.scope.test.js src/api/__tests__/sessionMissingSemantics.test.jsx --maxWorkers=2 --minWorkers=2
```

产物均为默认新时间戳目录；复跑自动生成新H2内存库，不读写共享历史库。末次源612文件SHA树64d6145b3863d884d37e1fa11878eef8cdd73c9e0a50c53c1c4e989b28800a8e，源文件逐个不变；全量208 XML实测1170例，专项5例20.833秒，完整Maven07:57、exit0。具体log/XML SHA、前端兼容SHA及统计见evidence/jiuwen-query-20261012/full-summary.json。以下待核表述是施工过程，不覆盖本节末次结果。

1012 双授权查询末次：以jiuwen-query-http-20261012、query-http-1012及精选manifest为准。真实机器摄入A/B/C→隔离H2→VIEWER仅A/B双授权，30次查询18个200/12个403；指标7/11、不泄漏C=999，全集/显式收窄、逐行system_key与旧systemKey同值、服务端applied_systems、伪造范围/越权/撤权后零授权/NO_DATA及SQL守恒全核。QUERY-1012-01真实5F→四处最小只读别名修复，默认fresh定向5/5，全量target095757为1170/208 XML、0F0E0skip、07:57、exit0；612输入启动前冻结且SHA不变，前端兼容3文件33/33。仅TC-QRY-01/08/09新签，正式111 PASS/94 NOT_RUN/24 BLOCKED（OJ30/49/15、T081/45/9），118未签=65本地+13依赖+22Studio后续+18外门，原92本地共闭27。下方108/97/24、查询待核及三个NOT_RUN为阶段历史；原夹具失败均保留。未部署共享栈或修改历史库，不代真实Redis、原生UI/三视图、性能或最终整包独立审核；MAPE01仍待明确口径，不静默改判。下一补剩余摄入并准备保库原生验收。

1012 查询问题QUERY-1012-01：真实HTTP第二轮五方法5F/0E，已排除首轮两个夹具错误（5m求值窗口与业务Trace名称），四类行均只带systemKey而缺原案system_key。根因在MetricPoint/TraceListVO/LogEntryVO序列化及SessionService列表map，不在SQL归属或ACL。按query-http-1012最小补同值只读snake别名，旧camel字段/分页/指标身份全保留，服务端scope与存储不动。修后默认fresh定向/全量、范围伪造/越权/零授/NO_DATA及SQL守恒待；QRY01/08/09仍NOT_RUN，正式108/97/24不预变。

run1：5F/0E，指标from仅提前60秒而step为5m导致没有包含样本的求值点；Trace名称L0-query-fixture不符合已有L0:业务筛选，两项属夹具，未修改生产聚合/筛选。run2把from提前300秒、名称改L0:query-fixture，实际指标/Trace有正确两系统行，五方法仍全部因缺snake字段失败；原run1/run2日志与安全HTTP/SQL输出保留。修复只输出别名，不新增数据或猜身份。

执行中，拟覆盖TC-QRY-01/08/09，原案逐行system_key、向后兼容及服务端applied_systems不降级。测试设计见docs/plans/jiuwen-resume-20261004/query-http-1012.md。

run4默认fresh target095427：五方法5/5、0F0E0skip，XML61.39s，Maven02:23、exit0。612输入已冻结，默认fresh全量执行中；正式108/97/24及QRY三案未签保持。修后4/1失败仅属日志旧字段夹具，未再改生产。

run3修后4PASS/1FAIL：四类snake归属与指标7/11、全集/收窄、伪造范围/越权/零授/NO_DATA已通过；唯一剩余失败是测试误要求日志保留number，原日志API本来没有该字段（实际保content/totalElements/totalPages/applied_filters）。按真实旧合同纠正夹具，不新增生产字段或放宽归属门。随后fresh定向及全量待，三个原案仍NOT_RUN。

真实机器HTTP摄入A/B/C三系统Trace/Log/metric及可靠session事件，实际materializer投影，VIEWER仅有A/B两条授权。指标值7/11和未授权C=999独立oracle；大屏实际batch及偏斜摘要、指标曲线、三列表均走真实登录HTTP。scope全集/收窄、伪造客户端范围、越权、零授权与授权内NO_DATA须逐案核对。外部Redis recent-list为替身，不签其门；原生业务UI及三视图另包。

先补测试取证，若产品反例真实RED才改生产。编译/夹具错误单列，不冒称产品RED。定向及默认fresh全量、源冻结与原件/精选SHA、账本和表格检查结束前不签PASS。
