# AI 业务可观测前端改造设计

## 设计目标

以旧 WorkBuddy 前端的可运行骨架为基础，落地当前 `dev-obs` 的真实业务契约。第一阶段保留自研 UI，不接入 Grafana；重点交付 Session/Trace 关联、Graph 三级 Span、统一数据源状态、二次脱敏和可审计证据展示。

## 页面结构

1. App Shell：导航、当前页面标题、环境、数据时间范围、健康/降级状态、刷新。
2. Dashboard：6 个以内核心 KPI、运行趋势、指标来源/新鲜度；外部评测项用状态而非假数值。
3. Session：分页列表 → 会话详情 → Turn → Trace；展示 `turnId`、`graphRunId`、结果和脱敏对话。
4. Trace：分页列表 → Trace Workbench；摘要、Graph Span 树、瀑布图、脱敏 IO、属性白名单。
5. Insight：结论卡和证据包；展示 metric IDs、sample size、window、source status。
6. Logs / Alerts：保留查询与规则引擎；增加证据来源状态，移除 Grafana/真实外发暗示。

## 组件边界

- `DataSourceStatusBadge`：唯一来源状态映射；非数值状态带中文说明。
- `observabilityView`：脱敏、Span 语义、业务结果颜色和安全属性投影。
- `client.js`：统一解包、分页默认值、Session/Trace/Insight/Alert 响应归一化。
- `SpanTree`：只递归 API 返回的真实 Span；优先 `spanKind/graphId/nodeId/outcome`，不再合成理论节点。
- `TraceDetailModal`：组织摘要、树、瀑布和 IO，不自行猜测 Graph 层级。
- Session 组件：每轮 Trace 链接和 `graphRunId`，对话文本统一脱敏。

## 错误与数据状态

- API 失败：保留页面框架与重试入口，不白屏。
- 空列表：显示筛选范围和清空筛选入口。
- Redis/Prometheus 降级：标识 fallback/source，不改变数值含义。
- 外部源未接：只显示 `WAITING_SOURCE/NOT_IMPLEMENTED/DEMO_FIXTURE`，数值为 `—`。
- `WAITING_USER`：属于正常业务中断/等待，不计为错误红。

## 实施文件

- 重点重写：`SpanTree.jsx`、`TraceDetailModal.jsx`。
- 重点修改：Session 详情/回放、Dashboard、AI Insights、Alerts、Logs、App Shell、API client。
- 新增：统一状态组件、展示/脱敏工具、Task 10 三类契约测试。
- 保留：Ant Design、ECharts、现有分页/筛选和 Waterfall 通用能力。

## 验收

- Vitest：Session→Trace、Graph 三级树、`WAITING_USER`、脱敏、三类来源状态、无 Grafana。
- Build：Vite 生产构建成功，并记录 chunk 警告。
- Browser：总览、Session、Trace、Insight、Logs、Alerts 六页桌面截图，加 Session/Trace 移动端检查。
- 机械检查：无横向页面溢出、控制台无未处理异常、关键按钮可点击、来源状态可读。
