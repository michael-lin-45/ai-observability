# D85 同请求Servlet包装链修复（1109）

触发D84真实窗口：业务七问0退出但新单轮指标raw/H2均0，单轮门FAIL_OPEN、页面NOT_RUN。先用D82冻结原包复现：原请求时钟有源，同原始请求的HttpServletRequestWrapper查源为null，actual0只说明缺陷复现成功。原测试未覆盖真实安全wrapper，不归因框架。

最小修复只改R QueryTurnObservation的私有clock读取，遍历ServletRequestWrapper真实对象身份链，命中入口同一原始对象才返回私有时钟。Identity集合防循环；外来请求即使复制私有attribute也拒绝，不用equals/公开JSON/元数据授信。无新API/指标/持久数据/业务cancel/装配权限。

新增嵌套wrapper正控、外来复制属性及其wrapper负控，真实嵌入HTTP的5个source/SDK替身案例统一套两层安全式wrapper；完整13族重跑，source/fresh/private Maven head与四只读tail。通过才冻结新R并提交；A1 D83源/包未变/ABI未扩展，复用其67与平台113组件，D86按新R完整六银行及全新native/页面，不拿D84失败窗口凑通过。正式94/四场景PARTIAL不变，无push或共享栈变更。

限定收官：R7b12c37e，完整215项actual0/151.406秒、源/四tail稳定/自有离场；新R411class包冻结。D86新依赖六银行已续作，D84单轮原生失败不撤回。
