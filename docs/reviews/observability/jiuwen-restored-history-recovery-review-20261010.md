# 恢复历史库兼容子包限定复审（2026-10-10）

基线dev-jiuwen@5e7b62a的当前工作区增量。限定只读独立复审范围：SessionProjectionRecovery、SessionMaterializer新增父行专用路径、恢复测试；返修再审加入SchemaInitializer元数据列升级、schema三条属性类型ALTER移除及四个H2测试。其他graph/metrics等dirty改动不归本评审。审核者未运行Maven、未写库、未操作进程；主执行者证据另列测试报告。

## 发现与处理

1011主执行者验证补记（不是独立复审意见）：最终默认1049/192 XML、manual182352实际7/7、16浏览器检查含六页Trace7.857秒、native1038/83/0及历史读取1/1通过。ADM-02/03独立整案后57/148/24；固定28秒观察早退失败保留并改剩余30秒及总耗时硬门，两轮2/2。readiness/打包11例绿；根Python全目录7收集错误如实列专项报告。新的CASE预筛与最终整包仍缺完整独立复核，本段不把主执行者自验称为独立批准。

### 后续限定指标/Trace审核增量（不扩为整包签收）

主执行者后续验证补记（非独立审核结论）：单匹配版默认1048/192 XML绿后manual171056实际仍六页5PASS/Trace1FAIL，API32.118秒。JVM定位H2逐行compile；TQ-4真实SQL模式参数计数5例1F→CASE必要条件预筛5/5，新full和部署另验。CASE预筛保固定key必含ai.的必要条件，原Unicode/范围/分页断言不变；此新增返修尚无完整独立复核，禁止把下方初审或1048旧版当新修独立批准。

指标P2：窄化GET正确不能替代batch数值门。加入独立公有维度oracle同时验batch原生系列与GET，累计epoch、原生model/provider/type/数值/系统、缺系列、私有维度、null冒0均覆盖；再审提示早期非最终点多余维度仍可能漏验，补有效1F后13/13，并实际native1/1通过（955源点/70匹配/0失败）。只读审核不代执行。

Trace限定初审：把33条CLOB LIKE合并为一次匹配的范围、参数授权、NULL及BMP/大小写/换行基本等价；实际SQL逐属性引用计数alias能抓原33次求值，view预物化版不算有效反例。初审指出重要边界：H2旧LIKE下划线按UTF16单元，Java regex dot按codepoint；内嵌emoji会扩大候选。追加实际仓储反例4例1F后，内嵌通配限定BMP单元，工具末尾仅需非空仍允emoji；定向39/39。最终全量包含独立旧LIKE SQL特征断言，进行中。此次审核工具在初审提示后中断，返修后尚未获得完整独立复核，不写“审核全部通过”，也不由39例签新共享栈。

P2：system缺失但producer已有明确值时，恢复逻辑会依唯一候选覆盖已知producer。Session与turn均可能触发，原内容守恒检查允许指定身份列变化，不能防此错误归属。新增PRODUCER_CONFLICT对称守卫：只有NULL/空白/unknown可补，已填任一轴冲突整批零写。反例覆盖两投影及邻接合法工作零写，另正例证明同producer仅补system。原始备份只读核该形态session/turn均0，本次603/1405执行不受影响。返审代码层关闭；新全量与部署不由审核推断通过。

运行阶段另发现N29-STARTUP-REBUILD-1010：原schema先attributes TEXT、后CLOB，大库反复转换。返审确认新schema spans直接CLOB；只删除三条无条件属性类型DDL，graph-run与四个IO/graph CLOB字段保留。元数据检查只让未满足目标的列升级一次，CLOB不再降回TEXT；四H2测试记录真实ALTER，并查新库、旧正文/日志、长正文、一次升级及重复零ALTER。限定返审未发现新增重要代码问题。

## 测试与边界

readiness补正限定返审：Byte[]仅UTF-8解码，字符串路径、HTTP200且UP、非法JSON/失败闭合、精确回环URL及自有PID消失拒绝均保留；四vendor实际HTTP用例与原四合8例，无新增问题。审核未执行测试/操作栈；8例未直接覆盖PID/URL拒绝，此处仅静态核查，不能代整栈启动。主执行者RED8例1F、GREEN8/8证据另见专项报告。

审核独立重算最初默认目录XML为190文件/1037 tests/0F/0E/0skip，恢复18测试；此为返修前阶段结果。主执行者有效追加RED24例5F，返修定向29/29后再加旧窄logs正文守恒断言，最终默认新目录1044/1044、191 XML、0F/0E/0skip、exit0；真实新部署仍待。最新签收看《恢复历史库最小兼容修复-20261010》，不能拿本评审代签。

明确不判：在线迁移/并发写入（本API要求停写）、通用备份编排与文件回退、MySQL、旧Spring AI业务正确性、新原生浏览器/指标、其他工作区改动。initializeSchema原有捕获异常并继续的行为仍保留，本补正不是通用schema fail-closed门禁。默认新目录、备份/保护摘要、strict probe、原生对账和正式逐案各是独立门；本报告不等于R19整包审核或生产准出。
