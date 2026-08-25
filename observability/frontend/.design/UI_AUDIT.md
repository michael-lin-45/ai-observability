# AI 业务可观测前端 UI Audit

## 当前基线

- 优点：已有统一导航、时间过滤、Session/Trace 分页、会话详情、Span 树、瀑布图、日志和告警页面。
- 主要问题：Span 树仍以抽象 L0/L1/L2 聚合，不能准确表达 Graph Run、真实 Node 和原子调用；状态与证据来源未统一；多个页面内联样式和状态映射重复；移动端侧栏固定 220px。
- 数据风险：旧组件可直接显示输入/输出文本，缺少一致的二次脱敏；外部评测缺失时缺少统一的非数值状态。

## 信息架构

- 总览回答“现在发生了什么”，只显示核心运行、质量、业务和数据源状态。
- 会话回放回答“用户每轮发生了什么”，每轮可进入对应 Trace，并显示 `graphRunId`。
- 链路追踪回答“这轮实际执行了什么”，以 Graph Run → executed Node → atomic call 为主轴。
- AI 洞察回答“为什么、证据是什么、下一步建议是什么”，所有结论带来源状态。
- 日志和告警回答“如何定位与处置”，一期不引入 Grafana 和真实外发。

## 状态与可访问性

- `WAITING_USER/INTERRUPTED` 为业务等待态，使用蓝/橙色，不使用错误红。
- `ERROR`、数据不可用和安全风险分别使用文字标签，不能只靠颜色。
- `WAITING_SOURCE`、`NOT_IMPLEMENTED`、`DEMO_FIXTURE` 禁止渲染数字。
- Loading、Empty、Error、Fallback 均应有独立文案；按钮保留可见 focus/hover 状态。

## 桌面与移动风险

- 桌面优先支持 1366×768；表格允许受控横向滚动，详情内容不超出视口。
- 小于 900px 时侧栏折叠，顶部工具栏换行，详情改为全宽抽屉/Modal，KPI 自动折行。
- Trace ID、Session ID 和 Graph Run ID 使用等宽字体并允许复制，不依赖超长全量展示。

## 业务安全

- 手机号、身份证、银行卡/账号、邮箱和 API Key 在 UI 层再次脱敏。
- 不提供完整 Prompt/Response、Graph State 的默认展开或一键解密。
- 不新增导出、公开分享、Webhook、短信、邮件或批量外发。
