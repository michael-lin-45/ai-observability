# 143 P08/P13 缺来源核对与裁决

本轮完成主线缺源核对与裁决整理，未取得可关闭P08/P13的新来源。SCT-05原FAIL保留，来源门WAITING_SOURCE；原两500和R35 A01原JSON审计缺口仍OPEN。正式94仍85 PASS / 2 FAIL / 6 NOT_RUN / 1 SKIP，AGT-020 WAITING_SOURCE，正式净变化0。

## 三栏结论

| 生产问题修复 | 测试与证据补强 | 正式案净变化 |
|---|---|---|
| 无；未新增风控规则、结构码或历史补偿，未改R/S/Core/UI/gateway生产 | 定点核当前BankTools/确认Rail与141源码快照，追查指定R32/R35/R37原目录，固定候选文件/日志SHA和排除理由，形成三项来源准入裁决 | 0；缺源不转PASS，14条schema副本既闭门不重开，142 FAIL-OPEN及资金NOT_RUN不变 |

## 核对范围和来源

W开工HEAD `09bdb5d4c16fdd753093d315c04a626a1ba69d14`，分支codex/jiuwen-mainline-1101；当前S `ff114c92fdeff01f0fbd3de5fc6ff764718f884f`现场clean。规则及模型配置的用户改动保留，未暂存外包未提交内容。主要合同是79§9 G包、现行70/30分工及剩余九案测试§8，不重新审完整历史。

报告相对tmp路径在本集成树不存在后，核定旧 `C:/Users/Administrator/.codex/worktrees/jiuwen-integrated-1025/mobile-ai-bank-demo/tmp/test/` 下实际存在的jiuwen-r32-repair-1027、jiuwen-r35-review-1028、jiuwen-r37-sp-1030三个目录。另对本树、已知D盘旧主仓tmp和该C盘tmp定点检索原文件名；未搜索旧聊天、外部网盘或未命名资源。记录的NOT_FOUND只限已声明范围，不宣称原件全局不存在。

数据库/AOF未打开、未复制或重排，未投递历史事件；未启动服务、Maven或原生窗口，未改认证、秘密或历史数据。日志只记录路径、原SHA、行号/行SHA和可安全提取的事件身份；原正文未提升。

## P08：真实拒办来源

当前S BankTools的transfer和wealthPurchase直接形成DEMO COMPLETED结果；recommend_wealth的risk字段是产品标签，没有被本轮认作拒办规则。A1 ObservedConfirmationRail中的REJECTED是原用户取消，公开业务映射仍CANCELLED。这些不能替代SCT-05真实风控拒办。当前BankTools与141B受控源码快照逐字节同SHA，未因文档HEAD变化假称新功能出现。

仍缺：真正执行拒办的服务/规则owner、已批准触发条件及规则版本、原生结构业务码和出处、正常拒办/中断/失败的收尾语义、分类指标映射、同权限成功对照及权限范围。模型一句“不能办理”、参数错误、transport失败、普通护栏、取消及DEMO回执都不准入。

裁决：来源门WAITING_SOURCE，正式SCT-05保持FAIL。来源owner提供上述原件后按原G包进入真实UI/回执/分类/Replay；若确无既有规则，则另提新增业务规则范围供用户选择，本轮不自行发明规则或码。

## P13：原两次500/INVALID_ACK

已提交R37历史清单明确14项全部UNSUPPORTED_SCHEMA、provenance=R37-v2-current-readback并声明R35-A01-original-NOT_FOUND。旧原目录检索得到4份候选inventory.json，四者SHA均与该已提交重建清单一致，不能当成4个独立来源或原A01复原。

在限定R32/R35日志范围内找到3个含500的候选日志，共29个匹配行；两份Runtime构建日志的最近运行测试均为L2StubRemotePartsIntegrationTest，另一份是gateway日志。匹配行没有能绑定原Outbox事件的event_id；匹配行数不是事件数，更不是原缺陷数。本轮没有将这些候选认定为“原两500”。

裁决：原问题OPEN、来源门WAITING_SOURCE。恢复条件是原event_id及producer/session/sequence、原JSON字节或其可靠原SHA、实际源/候选/运行与HTTP响应或ACK的关联。14条schema拒收、后来的新负控或补投成功都不能替代。来源不明前不对旧行requeue或篡改状态。

## P13：R35 A01原JSON

声明范围内未找到原名a01-dead-inventory.json或可证明同一原件的归档。4份候选明确都是R37重建清单；当前64行/14行数量一致、现库重导或相同业务字段都不能证明原A01字节身份。

裁决：原审计缺口OPEN、来源门WAITING_SOURCE。须由原采集来源提供真正原JSON和当时采集/散列记录，或可问责的原审计来源。原件未到位前不补造历史文件，不回写已签14条副本门，也不撤销其原本已限定的schema补投结论。

## 证据、命令与后续

精选索引 `docs/tests/observability/evidence/jiuwen-missing-source-143-1105/evidence-index.json` 包含source-search、候选分类和source-admission-decision。检索使用rg --files -uuu定点列文件，再读取匹配的安全元数据；三个目录检索实际exit0，自动核对段墙钟2.687秒。前期不存在路径及未匹配检索按实记录，未当产品RED；定位/文档未连续计时，CPU/计费未知。

本轮不增加运行PASS或新的业务门。可独立继续P03嵌套BODY/合法异线程身份和其它已授权主线工作；142新的来源合同仍待A/B明确选择。P08/P13只在必要原来源到位或独立新规则范围获批后恢复对应施工，不因它们缺源阻塞其它独立包。
