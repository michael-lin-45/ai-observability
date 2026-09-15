# Trace 列表重试恢复状态修正测试方案（2026-09-15）

## 单元测试

1. 根 HTTP 返回 200，LLM Client 第一次 ERROR，后续同父同操作 Client 返回 200：列表 `statusCode=OK`，`retryRecovered=true`。
2. 根 HTTP 返回 200，但 ERROR 没有后续成功同伴：列表 `statusCode=ERROR`，`retryRecovered=false`。
3. 根 HTTP 返回非 2xx：即使存在后续成功 Client，列表仍为 `ERROR`。
4. 前端 Trace 表格在 `statusCode=OK` 且 `retryRecovered=true` 时显示“正常”和可访问的“已重试恢复”提示；普通 OK 不显示提示。

## 回归验证

- 后端运行 Trace 列表投影相关测试。
- 前端运行 TraceTable 相关测试并执行前端构建。
- 通过真实 Trace API 查询 `5164b60593cdcf53db311f72e9648a78`，确认列表返回 `statusCode=OK`、`retryRecovered=true`，详情仍包含 ERROR 的 POST 子 Span。
- 确认未修改错误率指标和详情 Span 原始状态。

