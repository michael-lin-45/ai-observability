# Jiuwen洞察03～05合并实现与验收（2026-10-13）

状态：开发、最终回归、保库部署、当前页面/原Swarm验收及限定独立审核完成。本包核签03～05，06仅更新回归证据；MAPE-01另按用户明确裁决关闭。最终数字以本批账本工具实测为准，不以JUnit方法数换算原案数。

工具实测：130 PASS / 75 NOT_RUN / 24 BLOCKED；OJ47/32/15，T083/43/9。99未签=46本地、13本地依赖、22Studio后续、18外门；229分母不变。只更动03～06四账本行，其他行SHA守恒，06不计新增PASS。

依据：[72 H3](../../specs/observability/design/72-openJiuwen七仓AI业务可观测整合-开发详细设计-0927.md)、[施工计划](../../plans/jiuwen-resume-20261004/insight-implementation-1013.md)、原94专项及135共享T0；不增正式ID。

## 1. 实现与逐案边界

| 原案 | 实际实现及证据 | 结论范围 |
|---|---|---|
| OJ-INSIGHT-03 | 现有规则之后可选异步解释端口；整批500ms等待预算，默认无provider不外发。真实平台HTTP经受控provider验证不可用/非法JSON/正常，主链200/code0、固定原因、保原规则；单位反例另含超时取消/额外字段/重复字段/尾随内容/伪造引用 | 当前平台解释中间层合同PASS；不是商业模型网络或生产provider验收 |
| OJ-INSIGHT-04 | 最终typed DTO捕获，只有目录ID/有限数值/样本/统计/严重度/窗口/受控指标ref；源tags/显示名/原文/CLOB/身份不外发。真实HTTP注入秘密标签，受控provider实际接收请求无秘密；输出文字再次治理，审计只hash | 白名单及输出治理PASS；不得把未配置说成真实LLM效果好 |
| OJ-INSIGHT-05 | 授权IN、同快照半开窗口、三个明确类型、标量SQL投影51取50；完整schema/system/producer/event长度编码SHA稳定ref。finding引用窗口ref，v2/七Tab/Context/当前组件消费并按完整身份下钻。真实机器三事件→新后端→页面→Replay，重复读ref相同 | 稳定WINDOW_CONTEXT关联PASS，明确非因果；不称识别根因或原生SDK全类型已导出 |
| OJ-INSIGHT-06 | 重新覆盖overview/七Tab/refresh、旧只读API及新增事实/受控模型路径，21表H2 BEFORE语句级监测；查询写尝试0、全列摘要同，检测器能抓零行及回滚写 | 保原PASS，只更新证据；不是新关闭一案 |

模型补充单独显示，不覆盖规则结论或自动执行建议。现有InsightAuditService仍只记人工处置；模型另记结构化hash日志，不虚造人工动作。生产持久审计与供应商实现条件仍另门。

事实引用不加载safe_projection_json/payload_ref；缺来源、查询失败、身份不可绑定及截断分别显示，不能把缺源洗成健康0。敏感身份不先mask再关联。当前源没有这些事件时保持WAITING_SOURCE；平台夹具成功不证明每个Jiuwen原生应用已经产出context/trajectory。

## 2. 执行结果与失败保留

| 层 | 最终实际结果 | 原件 |
|---|---|---|
| 定向迭代 | backend55/55；frontend4文件47/47；固定目录不作正式签收 | focused-final.log / frontend-focused-final.log |
| 后端正式全量 | 默认fresh target-20261013-125954，1221/1221、216 XML、0F0E0skip，BUILD SUCCESS/exit0；wrapper496141ms | backend-full.log / backend-xml-summary.json |
| 最终前端 | 109文件965/965、完整/build均exit0；wrapper482639ms及17670ms | frontend-full-final.log / frontend-build-final.log |
| 当前平台浏览器 | 两案2/2、56617ms/exit0；真实机器事实链与受控模型展示分开，已目视两张截图 | browser-final及两proof JSON |
| 部署后原Swarm | 四角色登录/登出4、原UI→source/outbox→丢ACK重试→平台事实/回放/Trace/日志1、五页七Tab1，共6项；runner exit0 | native-final.log；manual210955/browser-20261013-211721 |
| Java当前制品 | 本轮原Demo页面/HTTP/SSE/事件/Trace/日志7/7、exit0，其中两项平台合成日志合同；在部署前执行，不冒称新部署后又跑7 | java-current-check.log；java-original-20261013-175403 |
| 保库/运行制品 | 离线845266944字节源/副本SHA同；最终历史604会话/1405轮内容SHA同；新服务11个本批相关class与正式测试class SHA一致 | backup-proof / history-before-after / runtime-class-proof |

后端626构建输入、前端246输入、3个浏览器输入的定义及逐文件SHA保存在inputs.json/inputs-final.json。相比前包，既有backend仅InsightSnapshot、InsightSnapshotService及只读测试改变；新增四main/三test文件。既有前端改5文件，其他入库/指标/Trace/日志及Java来源实现SHA未变。本批不重复300秒指标数值窗；旧完整指标证据按模块未变复用，不伪称新采第二窗。

真实失败不删除：v2缺信封/解释两例2F；finding缺stable引用1F；前端初3F及finding关联1F；旧部署机器摄入成功但无新信封的browser1F。真实HTTP首5例中1F是夹具只有TIMER均值而未给P95，源适配器正确不造分位，补夹具p95=8000后5/5；不是生产RED。

独立审核无Critical/Important，发现basename复制链接Minor，补BASE_URL=/obs真实14例1F后最小复用currentBasename，14/14；同reviewer只读复核关闭。修前前端109文件964/build保留阶段证据，最终只签965/build。为该纯前端问题只重冻/重跑前端，已验后端源码完全同SHA、不重复全量。审核范围与未判断门见[独立限定审核](../../reviews/observability/jiuwen-insight-implementation-1013-review.md)，不替代最终整分支审核。

## 3. 证据与用户验证

[精选清单](evidence/jiuwen-insight-implementation-20261013/manifest.json)记录原件路径/SHA，不提升完整JUnit XML、凭据、Cookie、网络trace或数据库备份。原始输出在tmp/test/jiuwen-insight-implementation-20261013；HTTP专项输出在tmp/test/jiuwen-insight-batch-20261013/implementation-full1。事实截图只取证当前分区，不把截屏时其它旧引擎加载状态当作整页收敛证据；全页面以原Swarm末次矩阵为准。

机器事实浏览器合同在共享Demo库增加了有明确`contract`通道和`insight-contract-`前缀的受控验收会话/事件，保留可追溯，不删除旧历史或冒充真实业务。原Swarm新回合与这批fixture分别取证。

正式后端复跑使用新时间戳目录，不能将迭代固定目录当签收：

```powershell
cd D:\GitHub\mobile-ai-bank-demo\observability\backend
..\..\mvnw.cmd -o '-Dtask1.evidenceRun=insight-full-retest' test
cd ..\frontend
npm.cmd test -- --maxWorkers=2 --minWorkers=1
npm.cmd run build
```

页面可复跑用例是`test/observability/e2e-jiuwen-insight-evidence.spec.mjs`，须已有READY栈、进程环境中的本机管理员及机器口令，使用auth.setup内存认证，不落storageState；按现有verify手工栈脚本的同一密码库读入方式，不将真实口令写命令/报告。该用例会新增上述受控事件，不能作为纯只读探活。

平台8765和原Swarm18767保持运行，入口与详细步骤见[高码手工指南](Jiuwen高码当前验收入口-1013.md)。Java19304自动验收后已清理，需按指南手工保持进程；8090旧进程不冒作当前制品。当前默认模型是本机确定性/余额夹具，不是银行交易或商业LLM。

## 4. 尚未关闭的总体门

本包不关闭真实依赖/Redis、剩余原生专项与页面逐案、冷端性能、Studio生产/客户Collector/Finance receipt/可选sink、生产身份TLS及最终冻结/独立整分支审核。商业provider的鉴权、非阻塞/取消与持久模型审计需真实配置后另验，不偷偷默认开启外发。

保留构建既有警告：Spring API弃用、React Router future flags/部分测试act警告、Vite较大chunk；均非本批新增失败，不能从构建成功推性能达标。无提交推送、清库、SDK升级或系统安全策略变更。

最终卫生：四账本check、table_pipe_audit（真缺陷0）、21精选加报告/审核共23件秘密扫描（0命中）、本批diff-check均exit0；21精选SHA/数量及最终输入SHA同，分支dev-jiuwen、index为空。末次status实际READY7/7，原件hygiene-final.json；无新提交推送。
