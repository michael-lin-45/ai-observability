# Java 原生 Trace 诊断安全接入：测试方案与用例

2026-11-12；Agent-2；关联[72附属设计](../../specs/observability/design/72-Java原生Trace诊断安全接入-开发设计-1112.md)。既有四场景和正式分母不变。

| ID | 路径及拒收判据 | 当前证据层 |
|---|---|---|
| DIAG-HTTP-01 | 默认关闭不读来源文件／registry、不mint | actual loadFile false／mock零交互 |
| DIAG-HTTP-02 | 受控唯一文件；单请求release隔离；revoke不再mint | 合成文件／专属token／实际adapter |
| DIAG-HTTP-03 | 重复source、与shared同token、producer跨system、service冲突拒绝 | 固定错误不带原配置 |
| DIAG-HTTP-04 | filter→v1 JSON→normalized raw/DTO→parser；meta_data拒、request清理、原身份还原 | actual类＋MockServlet |
| DIAG-HTTP-05 | filter→api/v1 PB→实际decoder→parser | 合成标准PB bytes／实际类别 |
| DIAG-HTTP-06 | shared无DIAG ctx；专属不能metrics | 普通Trace不增强，mock401 |
| DIAG-HTTP-07 | Span producer冲突或ordinal／对象错位拒诊断 | 同次Bundle实际负控 |
| DIAG-HTTP-08 | Span system.key冲突拒增强，不补资源身份 | wire精确字段负控 |
| DIAG-HTTP-09 | parser save检查前expiry移除诊断 | 实际parser；持久字段边界 |

92d4私有Servlet＋JDBC-H2记录（9组28条件、6H2）按主线限定接收；必要入库JUnit为一个@Test方法覆盖上述9组，采用内存repository捕获，无H2或外部E路径依赖。HEAD和保dirty两view分别编译与直接调用该方法0，不冒充JUnit Engine/Maven执行，不把两view加为18案。原149范围不追认新source；中间失败／日志独立保留。

运行Servlet容器、真实网络HTTP（双根JSON/PB完整组合）、Spring全安全链、真实专属secret／launcher准入、JPA／全schema、完整TraceQuery/UI、在线撤权／async、原生银行及正式门均NOT_RUN。后续依实际候选和获批窗口核，不以mock401或组件200替代。

来源原件：E:/CodexScratch/1101/agent2/native-diagnostic-http-0745/receipt.json；源码与两view执行回执在E:/CodexScratch/1101/agent2/native-diagnostic-exact-0820/。不含真实秘密。
