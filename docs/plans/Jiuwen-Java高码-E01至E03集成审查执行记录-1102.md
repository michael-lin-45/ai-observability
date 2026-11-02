# E01–E03外部分包集成审查执行记录（1102）

## 独立单元及七要素

1. 问题ID：沿E01/M37-M01、E02/M38-D-M01、E03/M35-M01。责任层：测试覆盖与集成证据；无已证生产缺陷。
2. 实际来源：W D:/GitHub/worktrees/mobile-ai-bank-demo-integration-1101，codex/jiuwen-mainline-1101，开始HEAD d542399b328edb7b19b7eab15fd4f7e2c3fee205，clean；107模块R37bd2101/Se56c9daed已组件收官并暂停，fresh659/66不冒原生。
3. 外部只读源：D:/GitHub/closures/r37-external-coverage-1101，codex/r37-external-coverage-1101，HEAD8b555712216644771a71a7d15dc3208de42ecc8d，clean；共同起点1cd9cba57cd3449f2ddb2df361a096b797d64d14是两者祖先。实际顺序恰157f429/1fdc5e9/6fd747b/991905d/8b55571，git cherry均为未等价接收。diff恰原四文件，无生产修改。
4. 可失败判据：E02完整12键正控/11单字段负控和SHA重算、不spawn；E03实际installed overlay生成后原restart仅一次spawn、原command/env及角色/统一Redis/清理/身份保持；E01真实公开读取+自有H2四故障传播及健康/缺源/鉴权/启动包装。组合源有改动/依赖写入/加载外树/错误退出/FAIL/skip或真实冲突均不能签PASS。
5. 直接回归：Python原五族加新增restart，Java TraceRootFactBindingTest/TraceRootFactBindingConfigurationTest/TraceRootFactBindingFailurePropagationTest；最终一次同集成源，Java默认新时间戳目录，不跑全后台/Runtime/六SUT。
6. 原生准出：本包不新增原生；P01 N01–N05仅复用原M38候选/输入/配置，报告manifest及源绑定仍保留，不套当前HEAD。本次测试不作旧M38运行证据，正式85/2/6/1及AGT020 WAITING_SOURCE不转签。
7. 停止点：审查通过后原顺序cherry-pick五提交，完成一次必要组合验证和报告/方案/用例/移交更新后停止，等待下一安排，不恢复P02，不启动半量包或额外Agent/工作树，不清理/删分支/推远端。

## 文件、资源及证据边界

只接四文件及本单元必要执行记录/专项报告、00/79/总用例/主线与半量移交状态说明，不夹带他人修改。新输出与Maven缓存为D:/GitHub/closures/r37-e01-e03-integration-1102，create-only；从现有主线集成闭包repository只读真实复制，记录源/副本前后SHA，不写默认M2、旧外包仓或P02仓。C盘实测free6.7GB、D盘108.2GB（1102开工瞬时逻辑可用量）；本轮临时区落D，不清理旧数据。

历史源前后SHA：原e01/e02-e03日志、Java XML和临时区已有cache-copy receipt；当前定点盘点尚未找到完整测试源前后SHA原件。Git/blob与当前文件只能证明目前内容，不能追认历史现场。若后续查无，保持“历史完整源绑定缺失”，在本次新组合验证补新源前后SHA/命令/exit/原件，不要求外部重跑、不覆盖旧日志。

## 审查当前结论

E02代码深复制每次单字段变异、完整键集合、重算文件hash、类型精确、11种覆盖、统一错误码及前后合法正控齐备，新增方法范围内Popen被禁止。E03从load_controller+install实际入口生成三个角色command/env，原perform_control重用同一对象，fake进程仅模拟生命周期；不改原prepare/restart，不新增M38 backend每Popen绑定需求。E01真实TraceQueryService公开findTraceDetailForRead、DataJpaTest自有H2/profile；directory故障仅抛错/计数，StatementInspector仅将对应查询换到缺表，不代业务决定或吞异常，健康/缺源/授权和启动包装均有对照。

当前相关backend生产、原五族和controller/overlay相对共同起点无变更，未发现必须改代码的缺陷。无理由不重复多轮；组合运行保留每例清单及全局环境前后对照，独立核加载路径和实际H2。审查结论尚不等于接收或组合PASS；后续回执追加。


## 收官回执

五提交按序接收为78b29f7/fd1ee40/d639b10/572144d/b031fb7，无冲突。最终新组合Python55、Java三类fresh66零F/E/skip，1244源输入和8270依赖首尾SHA一致；新默认目录target-20261102-030905，actual classpath与自有H2已核。首同进程/profile运行55/1F、Java NOT_RUN及隔离诊断保留，不拼为最终绿；历史完整源绑定未找到，仍保留限制。正式85/2/6/1计数器actual0，净变化0；P01原M38三绑定匹配，仅复用原N01–N05。

本单元PASS（接收/最终组合层），完整原件D:/GitHub/closures/r37-e01-e03-integration-1102，报告与精选evidence/r37-e01-e03-integration-1102详列命令、SHA、时间、进程和限制。当前停止，不恢复P02，不创建工作树或启动新Agent；唯一下一步为用户安排/转发更新后的半量包提示词。
