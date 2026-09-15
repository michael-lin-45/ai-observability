# 会话回放 Trace 返回与筛选清理测试方案（2026-09-15）

## 测试范围

验证会话回放与 Trace 详情之间的来源感知返回、临时 query 消费、直接 Trace 入口兼容性，以及导航 API 的向后兼容。

## 测试用例

| 编号 | 场景 | 预期 |
|---|---|---|
| NAV-01 | 会话回放点击“查看本轮 Trace” | URL 携带 `traceId`、`returnTo=session`、`returnSessionId`，打开对应 Trace 详情 |
| NAV-02 | 会话来源 Trace 点击 X | 返回原会话详情，`traceId` 和恢复参数不残留 |
| NAV-03 | 会话来源 Trace 按 ESC | 与 X 行为一致，恢复原会话详情 |
| NAV-04 | 直接从 Trace 列表打开并关闭详情 | 留在 Trace 列表，清除临时 `traceId`，重新展示普通列表 |
| NAV-05 | Trace 页面手动输入 `trace.id` 后打开并关闭详情 | 不误清理用户主动输入的筛选 |
| NAV-06 | 会话页消费 `restoreSessionId` | 恢复详情弹窗并立即清理 query，刷新不会重复打开 |

## 验证层级

- 前端单元测试：导航、Trace 页、会话页和会话 Trace 入口。
- 前端回归：全量 Vitest 与生产构建。
- 浏览器验收：真实浏览器覆盖会话来源 X/ESC、直接 Trace 列表关闭和控制台错误检查；保存关键路径截图。

