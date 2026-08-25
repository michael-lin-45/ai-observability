# AI 业务可观测前端 Pattern Match

## 产品与主对象

- 产品类型：银行内部数据工作台，兼具 AI 执行链分析能力。
- 主对象：Session、Turn、Trace、Graph Run、Graph Node、原子调用、Metric、Alert、Insight。
- 主要用户：业务运营、模型/Agent 研发、生产运维、安全审计。

## 采用的本地模式

本机 UI 设计套件缺少其文档声明的 `recipes/`、`patterns/` 与模板目录，因此不复制或声称使用不存在的模式源码。以下模式来自项目已有设计记录和可运行的 WorkBuddy 前端：

1. `app-shell/vite-shadcn-admin-shell` 的结构思想：固定业务导航、统一时间范围和刷新入口。实际实现继续使用项目既有 React + Ant Design。
2. `dashboard/tremor-kpi-chart-grid` 的信息结构：少量核心 KPI、趋势和状态来源，不把 142 项字典铺满首屏。
3. `states/loading-empty-error-set` 的状态要求：明确区分加载、空数据、错误、`WAITING_SOURCE`、`NOT_IMPLEMENTED`、`DEMO_FIXTURE`、降级缓存。
4. 本地 Trace Workbench 模式：摘要、Graph 语义 Span 树、瀑布图、脱敏 IO 同处一个详情工作区。

## 对象映射

| 模式对象 | 本项目对象 | 采用内容 |
| --- | --- | --- |
| 工作台对象列表 | Session / Trace / Alert | 筛选、分页、行级详情、来源状态 |
| 运行详情 | Graph Run | 运行结果、真实执行 Node、原子调用 |
| 证据面板 | Insight Evidence | metric ID、样本量、时间窗、数据源状态 |
| 系统状态 | Prometheus / SQL / Redis fallback | 文字与颜色双编码，不把降级值伪装为实时值 |

## 明确不采用

- 不复制旧版 HTML、历史截图、QA 临时脚本和未被路由使用的原型页面。
- 不引入 Grafana 导航；一期保持单一前台 IP。
- 不展示计划中但未执行的 Graph Node。
- 不加入客户数据导出、外发、权限修改或解密开关。
- 不把外部评测缺失时的 mock 数值显示成真实准确率。

## 风险与确认点

- 仅复用本地项目代码，不引入新的开源 UI 源码或许可证义务。
- Session/Trace 文本在浏览器展示前再次脱敏；完整密文访问仍属于后端授权与审计范围。
- 本期没有不可逆操作、外发或批量写回，无需新增人工确认流程。
