# D93 已准入/query客户端断流与任务/时计分离（1109）

W b20d1f2，D92准入前故障已交；本单元只补原SDK持久WORKING之后、终态之前直接Root/query客户端RST的实际容器分支。D82/D85旧组件已有transportLost不计时，未用本当前生产装配跑这个时窗；不重刷已闭D92或/a2a门。

责任/输入：主线P04与HTTP单轮计量测试，生产0改；复用D86准确实验六包/平台/gateway、D92已fresh且逐SHA的protobuf/JDBC reader（只读缓存），E:/jd93-1109全新H2/Redis/outbox/身份/端口/进程。全部money false，真实模型按已批准配置直连；不复制旧活库/认证或修改Core。外部Core smoke仍BLOCKED/NOT_RUN。

可失败判据：独立Windows socket smoke先核u_short/u_short的LINGER sizeof4、setsockopt/getsockopt读回1/0、真实WSAECONNRESET；业务时窗只发送原请求后观察真实Root journal/SDK持久WORKING，不把它当body进入，再断本轮自有client socket。错Task/跨owner、已先终态未命中时窗、虚假取消/回滚、原Source/Task不一致、错误query计时、后续会话污染、源/依赖漂移或资源未退均不能签本门。fixture只注运输故障/读原件，不HOLD业务、不调用CancelTask、不代Task/Source写状态。

范围：直接连接Root/query的客户端，不能把隔着gateway的下游客户端断线当成Root必然已知transportLost。独立读原Task/Source真实结算；已准入的请求/Root开始仍按原事实计，实际观察到的运输丢失不发HTTP完成计时，不按UI取消语义变业务状态。健康gateway新会话对照须正常HTTP完成。期望两个原输入/Root，只有健康单轮计时1，两个比率继续NO_DATA；技术错误与原SDK/业务事实分开。

文档：Context7索引无精确3.12且返回片段不匹配，本次采用Python3.12官方socket.setsockopt buffer文档与Microsoft Winsock LINGER/closesocket官方定义，并用本机smoke核ABI/行为。https://docs.python.org/3.12/library/socket.html 与 https://learn.microsoft.com/en-us/windows/win32/api/winsock/ns-winsock-linger 、https://learn.microsoft.com/en-us/windows/win32/api/winsock/nf-winsock-closesocket 。本机已实际跑smoke，不把它签成SDK或银行native。

准出与停止点：同独立新窗的真实请求/工作时窗/Task/Source/原始OTLP/H2/API、实际装载与退出、源码/配置/关联键/归档SHA齐；若发现生产缺陷按真实影响最小修并做必要门，不拼失败窗。只签当前实验包API故障门，DOM/整P04/真实资金/Prom/B及正式94不借签。完成后本地白名单提交和资源收尾；B D89仍WAITING_DECISION，缺源照原owner挂起。
