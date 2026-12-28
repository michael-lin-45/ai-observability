# Dify 运行写入与查账

## 启用

为目标系统先做现行系统登记，再在部署环境指定以下配置。示例值为占位，使用部署的凭据管理注入具名写者令牌，服务端沿用现有令牌摘要配置。

```dotenv
OBS_INGEST_SYSTEMS=dify-target,legacy-target
OBS_INGEST_WRITERS=<令牌SHA-256小写十六进制>:dify-target:dify-writer
OBS_GRAPH_WRITER_BINDINGS=dify-target:dify-writer
```

`obs.graph.writer-bindings` 接受逗号分隔的 `systemKey:writer`。每系统只能有一个图写者，启动时核对相同系统与写者已经注册。建议在已有具名写者的实例或独立实例启用。首次配置 `OBS_INGEST_WRITERS` 也会生效既有 OTLP 和会话具名写者规则，因此部署前应核对该实例的现有发送方配置。启用系统的拓扑、运行与查账均用其具名写者。未启用系统沿用原共享机器令牌写入。撤权时移除该绑定并按现有部署流程重启，如需停用原共享写入，另行收回其系统范围。

## 写入与确认

`POST /api/v1/graph-topologies` 保持原参数和返回。先取得 `contentHash`，再提交 `POST /api/v1/graph-runs`。运行请求原字段及执行行格式见设计 78。启用系统可选填 `sourceStatus`，取 `succeeded` 或 `partial-succeeded`。这个值记录 Dify 原生状态。业务成功、清单完整性及未观测节点沿用各自判定。原生计步 3 和实际执行行 6 可以同时成立。

`POST /api/v1/graph-runs/lookup` 请求携带 `systemKey`、`runId`，使用同一具名写者凭据。HTTP 200 只有两种成功体。

```json
{"found":false}
```

```json
{"found":true,"run":{"systemKey":"dify-target","graphId":"flow","runId":"run-one","contentHash":"<拓扑摘要>","difyWorkflowVersion":null,"finishedAt":"2026-10-01T00:00:00.123456Z","totalSteps":3,"executions":[{"executionId":"e0","nodeId":"start","predecessorNodeId":null,"index":0}],"sourceStatus":"succeeded"}}
```

任意写入后或确认丢失时，先查权威明细。只接受字段完整且合法的 200 响应。非 200、异常和漏字段进入待查或错误流程。按 UTC 微秒数值比对时间。旧空值允许补入，已知图、摘要、版本、结束时间、计步、来源状态或重叠执行标识字段发生冲突时，整批 409。已存行保留，缺前驱可补。查询与同键写入共用事务内的数据库锁，读取已提交的绑定及合并后的全量执行明细。

`BusinessRunVO` 增加可空的 `sourceStatus` 和 `totalSteps`。Dify 的清单仍按设计 78 判定。

## 升级与恢复

停止数据库写入并保留 H2 一致备份。按正常后端部署启动，新版 SchemaInitializer 幂等添加可空 `graph_run_binding.source_status`，旧行保持 SQL NULL。停用功能可先移除绑定。需要恢复数据库形态时，用升级前备份恢复到独立路径，再核绑定、执行明细和数据库文件，明确备份以后新增数据的保留方式。升级后的列可随备份保留，禁止直接在在用库删除列。

定向验证使用本地合成写者和 H2。标准离线 Maven 入口可以在独立工作树执行。

```powershell
mvn -o -f observability/backend/pom.xml "-Dtest=GraphWriterHttpTest,GraphWriterBindingsTest,GraphRunMergeTest,GraphIngestRulesTest,BusinessRunExecutionsTest,CoreGraphCompletenessHttpTest,IngestTokenFilterTest" test
```
