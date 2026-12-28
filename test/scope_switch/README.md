# 授权系统切换基线

运行入口为 [probe.cjs](./probe.cjs)。使用独立验收账号，将 OBS_UI_URL 指向本机平台，将 OBS_UI_USER 和 OBS_UI_PASSWORD 由运行环境注入。禁止把口令放入参数、脚本或报告。若授权集合不同，使用 SCOPE_SYSTEMS 提供 JSON 对象，键为可选系统的唯一中文显示名，值为系统键。仅列账号有权读取且计入汇总的系统。启动时使用默认的全部授权系统范围。

~~~powershell
node test/scope_switch/probe.cjs
node test/scope_switch/probe.cjs dashboard catalog insight
~~~

| 页面 | 主要查询 | 默认顺序 |
| --- | --- | --- |
| 总览大屏、指标全景 | metrics/query/batch | Spring AI → Jiuwen → 信用卡 → 全部授权系统 |
| AI 洞察 | ai/insights/v2/overview | 同上 |
| 会话回放、链路追踪、日志查询 | sessions、traces、logs | 同上 |

每页重新进入再切换，默认 24 个样例。校验主请求范围、HTTP 状态、返回的实际系统集合、可识别的列表行系统键、批量指标数量、辅助查询范围、重复目录请求、选中项及可见错误提示。全部范围必须省略单系统键，并严格等于验收账号的汇总集合。空列表仍需返回正确范围。单页出错即退出，未跑页面标记 NOT_RUN。

浏览器每行输出一个 JSON 结果。ms 从开始点选到最后一个 API 请求结束，包含页面辅助请求，不含最后的静默观察时间，不代表图表最终绘制时间。首次与重复访问分开记录。只保存脱敏的路径、系统键、数量、耗时和状态，不保存会话正文或日志。

配套前端范围测试覆盖零授权、授权变化、范围不一致和迟到响应。真实账号撤权、新系统接入和跨租户访问仍需独立环境验证。此脚本不改权限，不替代正式签收。

~~~powershell
Set-Location observability/frontend
npx --no-install vitest run scope SystemScope useScopedQuery DashboardPage useMetricMonitorData --maxWorkers=2
~~~
