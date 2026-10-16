# Jiuwen Java hosted 同实例并发验证（2026-10-16）

## 结论

同一真实 hosted 进程、同一 `agent-a`、同一 sid 的 HTTP 非流式请求与 SSE 请求并发通过；模型wire屏障确认两次调用同时等待后才放行。两条请求各自产生独立 Trace、chain、GEN_AI及可靠终态，平台Replay显示同一会话两轮。HostedOnly完整三项原生用例3/3通过，退出码0；停机后6条源Outbox、Inbox和Fact逐条身份一致。正式164 PASS / 41 NOT_RUN / 24 BLOCKED不变，没有新签TC-REG-03或OJ-JAVA-07。

## 范围与命令

本包覆盖72 N.26.4及[施工计划](../../plans/jiuwen-resume-20261004/java-hosted-same-instance-1016.md)。hosted业务样例没有业务前端；本次真实请求进入上游HTTP接口，平台UI实际打开会话回放。受控模型只返回本地演示文本，不代表客户Provider、银行交易或金融receipt。

```powershell
node --check test/observability/e2e-java-jiuwen-hosted.spec.mjs
python test/observability/java_reliability_isolation_runner_test.py
pwsh -NoProfile -File scripts/observability/run-jiuwen-java-reliability-isolated.ps1 -HostedOnly -HostedJar D:/GitHub/agent-solution/common/example/multi_react_travel_hosted_demo/target/multi-react-travel-hosted-demo-0.1.1.jar
node tmp/test/java-hosted-poststop-1016.mjs tmp/test/jiuwen-task6/20261016-004155-762afbbc C:/Users/Administrator/.m2/repository/com/h2database/h2/2.3.232/h2-2.3.232.jar 6
```

前两项分别为E2E语法检查和runner合同5/5；第三项在新的owned Task6 run `20261016-004155-762afbbc`中实际运行三个hosted Playwright用例。HostedOnly没有重跑默认原Demo UI及其崩溃恢复案，这两项在本run summary中明确为未运行。hosted制品及四个嵌套依赖SHA由启动前守卫记录在证据包。

## 核验结果

1. 跨实例同sid HTTP/SSE：模型侧两请求同时挂起；两个回复成功。每个Trace都有一个GEN_AI和chain，HTTP根及内部父引用闭合；Outbox事件和Replay Trace相符。
2. 同实例同sid HTTP/SSE：两个请求都使用同一 `agent-a` 与conversationId，traceparent不同；模型wire计数到2才释放。各自Trace仅含所属span，span ID不重复；Replay有两轮和各自Trace链接。
3. 同sid取消隔离：取消A后B仍处于working，释放模型后B完成；源与Replay分别为CANCELLED和COMPLETED。原生Task与独立turn按显式请求Trace对应，不假设两者ID相等。
4. 停机对账：源SQLite以mode=ro读取；owned H2使用IFEXISTS且仅运行SELECT。6条源事件均SENT，6条Inbox均PROCESSED，6条Fact逐event、producer、session、sequence、turn、trace、event type、status及system匹配；覆盖3个会话、6个Trace，其中1条取消、5条完成。
5. 清理与共享保护：源Java、Collector、loopback模型和ACK代理的4个已记录进程身份均已退出；Task6 owned平台端口19090、UI端口18765和hosted/Collector端口50698～50700均无listener。共享9090 PID 60920、8765 PID 46420及 `manual-current.json` SHA-256仍与启动前一致。

第一次调用停机对账工具时，传入的H2目录少了版本子目录，导致在启动Shell前报找不到类；没有打开H2连接。随后从本机Maven缓存选取2.3.232驱动，以同一个owned run重新执行，6/6对账通过。两份调用结果均保留在会话运行记录中，最终证据只收录成功对账。

## 证据与边界

30件精选证据及SHA-256清单见[evidence/jiuwen-java-hosted-same-instance-20261016](evidence/jiuwen-java-hosted-same-instance-20261016/manifest.json)。同实例截图为[hosted-same-instance-replay.png](evidence/jiuwen-java-hosted-same-instance-20261016/same-instance/hosted-same-instance-replay.png)；它显示两轮回复和两个Trace跳转。

本包增加一个可复跑原生E2E场景及runner摘要字段，没有更改上游业务实现或观测平台生产代码。跨实例及同实例的普通HTTP/SSE已验证；DeepAgent派生Session回调、远端委托egress、无HTTP载体旧/query并发仍未由此覆盖。无graph.definition仍只保留collected spans、不推断业务动态路径；真实receipt、REL-018 raw失败门、旧图完整场景、原18文件/102整批、冷端性能及最终独立整包审核继续OPEN。

## 收尾检查

精选目录含30个数据文件，SHA-256清单逐项复核30/30；证据包加本报告共32个文件，secret scan零命中。`table_pipe_audit.py`真缺陷0，`acceptance_ledger.py --check`四账本自洽，正式状态仍164/41/24；`git diff --check`退出0，仅报告正常CRLF转换提示。
