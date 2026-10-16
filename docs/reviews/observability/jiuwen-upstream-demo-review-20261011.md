# 七仓最新增量与可复用 Demo（2026-10-11）

本轮用户已暂停其他 AI。七仓 origin fetch 均 exit0；前后 HEAD、分支与 dirty 完全相同。未 pull/merge/checkout，不代表已升级或已运行新版本。原始快照在 `tmp/test/jiuwen-task6/upstream-1011/*-before.json`、`*-after.json`、`*-fetch.log`。以下增量比较的是 fetch 前后远端 ref，不把本地全部落后量误算为本次新提交数。

## 1. 明显增量与采用判断

| 仓库及远端线 | fetch 前→后短 hash | 代码可见增量 | 本项目采用判断 |
|---|---|---|---|
| Python core dev-stable | 8089b291d41e→a0f9e2537253 | skill 授权修复；个人上下文蒸馏冷却/阈值 | 安全/长期任务有价值；不是新增观测链路或可靠事实通道 |
| Python runtime develop | bcc6b66d3580→1950103fc4dc | manager 接口鉴权、用户配额开关、健康探针超时、cron 限额、可插拔 sandbox、Anthropic 协议 | 服务运维与管理面安全增强。升级另做版本/权限兼容测试；不替代平台跨系统 ACL |
| Swarm dev-stable | 79c2d0203a83→596216fbbb37 | FlashSubagentRail 子上下文隔离；后台流关闭；cron 执行历史；会话恢复/错误保留/中断恢复 | 最值得做下一轮原生回归的产品增量。local checkout 到新 tip 落后76提交，不等于本次新 fetch76提交 |
| Swarm develop（另线） | 6f09530627ae→3fea8d1623a1 | 实时 trajectory、reasoning 预览、明确非观测推断、push 交付结果 | 可借鉴实时执行视图和证据分层；不能直接声称 dev-stable 已有，也不取代可靠事件 |
| Java core develop | 7d06e39aed80→99ba70c93c6e | 并发生命周期与资源所有权；DeepAgent streaming resume 修正；Redis 二进制 checkpoint；Ascend KVCache | 优先评估生命周期/恢复的小补丁；硬件亲和不是本期主线。根 checkout 相对 tip ahead1/behind14，且执行仍 .16/930 |
| Java runtime develop | c42eea2b2343→1f1c5783db1d | 取消流保留到实际完成；QueryResponse metadata 贯通；启动等待 Runner 就绪；checkpoint API 适配 | 取消注册生命周期最适合定向比对；metadata 可承载业务结果，但本身不等于可信 receipt。上游 .1.4/core.17，不能直接替换 .1.3/.16 |
| solution main | 12735f553078→相同 | 本轮 ref 未变；本地仍有两提交及 dirty | 示例本来已在，不报作新功能 |
| Studio develop | ba3826e6ecc3→相同 | 本轮 ref 未变 | 一期轨 A 已有证据不作废；不为 fetch 重装或构建前端 |

代表提交：Java runtime `520c3d53`（ActiveStreamRegistry.cancel remove→get，等待注销后才结束生命周期）、`b6339552`（metadata）；Java core `efd3b0c2`（并发资源）、`ddc73f78`（streaming resume）；Swarm `2248178d1e`、`1ac6411b53`，develop `3fea8d1623`。这是源码取证，不是当前制品运行验收。

新出现 Swarm `origin/jiuwenswarm-java@1af3c28d8e2c`，根树仍是 Python/Swarm 布局，不能只凭分支名认定新增 Java 原生前端。

## 2. 用户指定目录和其他可用示例

`common/example` 实测34个子目录。优先选最小、可隔离、无资金副作用的示例，不把所有服务同时堆进主栈。

| 示例 | 实际内容/版本 | 本次可复用落点与限制 |
|---|---|---|
| guides/docs-java/examples/minimal-agent-service | 独立 pom，Boot4.0.7/runtime.1.3；Notes ReAct + 文本统计 Tool；两测试类；health/query | 首离线缺依赖保留；联网补齐后隔离构建2/2 exit0。仅装配/工具测试，不是已启动的模型服务/官方UI或金融receipt |
| common/example/studio-dsl-ir-runtime-demo | core.16/ext-studio-dsl.1.2；IR 装配成 Workflow | 可验证 Java 静态图定义载体，补充“Java 无图”的局限描述；要做真正图导出/平台绑定才算动态图整链 |
| studio-dsl-ir-father-subworkflow-demo | core.16/ext.1.2；父图并行两子图、LLM 仲裁；提供 --offline | 真实运行抓Redis离线装配及Windows解释器问题，限定Demo修正后新副本3/3、COMPLETED/三canary exit0。ES/LLM仍stub，不签生产RAG/平台图整链 |
| studio-dsl-ir-a2a-bridge-demo | IR→WorkflowAgent→JiuwenCoreAgentHandler→agent-service-app | 可扩成 Java graph + query/A2A 原生服务整链。README 部分 .15/.1.2 说明滞后，施工以 pom/实际 JAR 为准 |
| agentcore-ext-studio-dsl-multiagent-demo | 实际 pom runtime.1.3/core.16/ext.1.2 | 多 Agent + DSL 适配候选，先做小链再扩；代码注释中的旧版本不是当前依赖 |
| bank-intent-acceptance-demo | 五服务；DeepAgent 意图、余额、转账确认中断、理财/购买确认 | 真实路由/中断候选；BankTools 是确定性演示，不是银行交易，不解除 Finance 三个外门 |
| logging-desensitize-demo | 应用 Logback Layout 包装；普通 SLF4J/SDK 控制台日志 | 可借鉴应用日志二次掩码；ContextRefreshedEvent 之前有未掩码窗口，且不覆盖 OTLP 属性/可靠事实/DB/Redis，不可直接作为全域隐私治理方案 |
| guides/docs-java/examples/workflow | 完整代码片段，无独立 pom | 可移入最小服务副本试构建，不能按独立 Maven 工程直接启动 |

## 3. 执行次序与不做的事

1. 隔离构建 minimal 与离线父子图，保存退出码/真实结果；随后择一接平台图定义合同，而不是盲目升级七仓。
2. 优先完成现有229案的真实条件提取与分类、可本地验证的治理/原生边界。新 Demo 只补证据入口，不冲抵原应用/客户环境验收。
3. 小补丁是否回移须先比较现有我方实现、补 RED，再按 .16/930 制品守卫验证；暂无“全部升级最新”的决定。
4. 仍需用户资源的 Finance/客户 Collector/可选 Sink/Studio生产分别保留。当前没有新密钥要求；已有 LLM 凭据不输出、不进证据。

本报告不改变00/72现行架构、分期或正式判据。验收脚本缺陷及逐案收口见 [本包计划](../../plans/jiuwen-resume-20261004/upstream-demo-acceptance-1011.md)。

最终验证与具体修改文件见[施工报告](../../tests/observability/jiuwen-upstream-l1-20261011.md)。本轮后续按既有00/I-14订正QRY06/SYS11适用性，属于旧合同落实而非采纳新上游架构。SDK工厂jiuwen.code未传context已查实，示例显式configs绕行不冒称SDK修复。当前Java registry取消仍remove、上游改get；该差异不自动推翻已取证的task级取消结果，但当前证据也不能证明shutdown等待可靠性，须另补真实关闭反例，不能直接以会话取消覆盖现有隔离方案。
