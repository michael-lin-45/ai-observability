# D84 新闭包单轮原生失败记录（1109）

生产修复：本单元未另改银行源。新R D82/A1与平台D83依赖完整六银行71项零F/E/SKIP/actual0，fresh候选外层与五个嵌入依赖逐SHA，S源/尾仓首尾稳定，自有构建资源离场。

测试与证据补强：新隔离手机七问完整业务窗口actual0、157.203秒；7真实手机输入/7会话事件/57Span/23日志/17整窗模型调用，原始OTLP与只读H2/会话API对应，未分摊模型数到各问。新Query单轮门FAIL_OPEN：raw query直方图点0、H2 RUN-002事实0、SQL NO_DATA；不能凭业务HTTP200、窗口exit0或旧组件门签单轮指标。AGT-002/REL-005仍NO_DATA。页面新单轮门因依赖失败NOT_RUN，不用旧页面拼签。

诊断指向：原Servlet入口时钟只接受同对象请求，真实安全链包装后对象不同，私有时钟被拒。D85以旧原包复现同原始请求wrapper丢源，并补同原始包装链/外来复制属性负控和真实Servlet包装HTTP门；修后必须新闭包/新窗口。此处仅失败记录，不把推测当修复已证。

原件：E:/Jiuwen-d84-query-turn-native-1109/native/run-01原始wire/H2/AOF/API/截图/启动命令/身份与端口离场；[失败门](evidence/jiuwen-m1-d84-1109/query-turn-failure.json)、[原生回执](evidence/jiuwen-m1-d84-1109/native-receipt.json)、[六银行回执](evidence/jiuwen-m1-d84-1109/bank-receipt.json)。E:/Jiuwen-d84-originals-1109保候选与失败窗口独立归档；受保护private身份留原处不复制仓库。未删除/重试旧清理拒绝路径。

正式案净变化：0。正式94仍85 PASS / 2 FAIL / 6 NOT_RUN / 1 SKIP；AGT-020 WAITING_SOURCE，四场景PARTIAL；当前D85最小wrapper来源修复，之后D86新依赖完整门及原生/页面，不重跑已闭BODY等无关子门。
