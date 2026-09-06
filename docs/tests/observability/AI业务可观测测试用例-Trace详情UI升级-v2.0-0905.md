# AI 业务可观测 · Trace 详情 UI 升级（TVD v2.0）测试用例

> 版本：v1.0（0905）
> 被测对象：`observability/frontend/src/components/trace-detail/`（新模块）+ 全局壳层换肤
> 上游设计：`docs/specs/observability/design/08-Trace详情弹窗UI升级-TVD-v2.0-开发设计-0905.md`
> UI 规格：`docs/specs/AI业务可观测Trace详情页-UI实现规格-v2.0-0904.md` §10 验收清单
> 测试分层：UT（vitest+testing-library，jsdom）/ E2E（Playwright，chromium）

## 1. 用例总览

| 编号 | 分组 | 层级 | 优先级 |
|---|---|---|---|
| TC-TVD-001~012 | 数据适配层 tvdModel | UT | P0 |
| TC-TVD-020~027 | 抽屉骨架与头部/工具栏 | UT | P0/P1 |
| TC-TVD-030~037 | 瀑布视图 | UT | P0/P1 |
| TC-TVD-040~047 | Inspector 五页签/轮次/readmodal | UT | P0/P1 |
| TC-TVD-050~055 | 运行视图 | UT | P0/P1 |
| TC-TVD-060~066 | 全局交互（ESC/深链/焦点/持久化/TVD API） | UT/E2E | P0/P1 |
| TC-TVD-070~073 | 壳层海军蓝换肤 | UT | P1 |
| TC-E2E-080~089 | 端到端：按钮点击正确性 / 页面跳转 / 参数取值 | E2E | P0 |
| TC-REG-090~093 | 老用例回归迁移 | UT | P0 |

## 2. 数据适配层（TC-TVD-001~012）

- **TC-TVD-001** kind 映射：spanKind 11 类 + UNKNOWN/缺失 → 13 类 KIND，徽章 label 与规格 §2.4 一致；GEN_AI + embedding 语义 → embedding。
- **TC-TVD-002** 起点/时长：waterfallSpans 提供 startOffsetMs 时，span.s 精确取值；spanTree.durationMs → d。
- **TC-TVD-003** 起点回退：不在 waterfallSpans 的 span（HTTP/DB）回退父 span 起点，不产生 NaN/undefined。
- **TC-TVD-004** depth 计算：pid 链推算，根=0，逐层 +1。
- **TC-TVD-005** tokens 取值：`ai.token.input/output` → tok=[in,out]；缺失不展示 token 徽标。
- **TC-TVD-006** 错误态：statusCode/outcome ∈ {ERROR,ERR,FAILED} → err=true，视觉优先级最高。
- **TC-TVD-007** E2E 首响：`e2eFirstMs = ttftMs ?? ttft`；缺失时头部强调位显示 —。
- **TC-TVD-008** 模型取值：`gen_ai.request.model || gen_ai.response.model`（与老代码同键）。
- **TC-TVD-009** span 级首 token：`gen_ai.response.time_to_first_chunk` → ttft；仅 stream 时展示。
- **TC-TVD-010** 循环组识别：同 nodeId 连续 GRAPH_NODE ≥2 → grp 键 + 次数；徽章 tokens = 各轮子级之和（防 wrapper 双计）。
- **TC-TVD-011** IO 三层投影：脱敏（手机号/卡号/邮箱/密钥）；>8192 字符截断并标注总长；ioRawEnabled=false 无原文区块。
- **TC-TVD-012** 属性白名单：safeAttributeEntries 白名单 + 脱敏，非法键不出现。

## 3. 骨架 / 头部 / 工具栏（TC-TVD-020~027）

- **TC-TVD-020** 不可见/空数据不渲染；打开后渲染 `#traceDrawerV2` 三段式（head/toolbar/main）。
- **TC-TVD-021** 头部：标题 + 等宽 trace id + 状态 chip + 双指标（E2E 总耗时 / E2E 首响 emphasis 金色）+ 关闭按钮。
- **TC-TVD-022** 文案红线：全页无裸词「TTFT」；「E2E 首响」命名统一。
- **TC-TVD-023** 视图 Tab：`瀑布分析 | 运行视图` 两档互斥，切换生效（aria-selected）。
- **TC-TVD-024** 对象筛选菜单：按 KIND 分组多选 + 计数；全选/全不选；筛选结果行集合同步。
- **TC-TVD-025** 显示模式菜单：诊断重点 3 checkbox + 布局 radio（标准/精简）。
- **TC-TVD-026** 精简预设：时间条列隐藏（tree-only）；标准恢复。
- **TC-TVD-027** 搜索：输入即过滤；Enter 循环命中并选中；无命中空态文案。

## 4. 瀑布视图（TC-TVD-030~037）

- **TC-TVD-030** 列头/时间轴/行结构渲染；行高容器类控制。
- **TC-TVD-031** 缩进 = depth×15px。
- **TC-TVD-032** 时间条几何：left≥-4%、width≥0.2%、百分比按总时长归一。
- **TC-TVD-033** E2E 标线位置 = e2eFirstMs/total，hover 有 tooltip。
- **TC-TVD-034** 行点击选中 → Inspector 更新 + selrow 高亮。
- **TC-TVD-035** 慢 TOP-5：最快/最慢标记与降透明；循环聚合折叠 ×N 可展开；仅看错误含祖先链；三开关可叠加（交集）。
- **TC-TVD-036** hover 弹卡六区块（头/时序/用量/模型/流式/拆解）+ 位置钳位。
- **TC-TVD-037** 键盘：↑/↓ 移动选中；← 折叠 / → 展开；Enter 选中。

## 5. Inspector（TC-TVD-040~047）

- **TC-TVD-040** dhead：徽章+名称；meta 行首状态 chip；ROOT 隐藏起点偏移；ROOT 追加 Tokens 汇总。
- **TC-TVD-041** 五页签切换不丢选中、不写深链。
- **TC-TVD-042** 输入/输出消息卡：role 头、脱敏 chip、字数脚注、复制/全屏查看入口。
- **TC-TVD-043** 用量·时延：自身/含子级耗时拆解正确（selfT）；ROOT 隐藏父级偏移行。
- **TC-TVD-044** 属性表：mono 键 + 换行值 + 逐行复制按钮。
- **TC-TVD-045** 事件表：时间正序；事件种类渲染。
- **TC-TVD-046** 轮次 TAB：grp≥2 渲染「全部/#1…#N」；切轮全量重建详情；属性页签隐藏 rtabs；行缺失重建；选中其它节点归 0。
- **TC-TVD-047** readmodal：打开/复制（已复制反馈）/ESC 关闭/焦点归还。

## 6. 运行视图（TC-TVD-050~055）

- **TC-TVD-050** 无 Graph Run 空态；有则渲染工具条 + SVG 画布 + 图例。
- **TC-TVD-051** 节点渲染：140×48 rx8；徽章条（耗时·占比/tokens）；错误节点 error 色。
- **TC-TVD-052** 节点点击 → select 对应 Span，Inspector 更新；START 点击 → ROOT 概览。
- **TC-TVD-053** 执行路径回放：按执行次序点亮（runedge + pulse）；单步回放逐元素推进。
- **TC-TVD-054** 按状态着色开关生效；图例 chip 点击高亮同 KIND 节点。
- **TC-TVD-055** 保存图片：PNG/JPEG 触发下载（文件名 `trace-<id>-graph.<ext>`）；菜单开合。

## 7. 全局交互（TC-TVD-060~066）

- **TC-TVD-060** ESC 分层：菜单 → readmodal → 抽屉，一次一层。
- **TC-TVD-061** 深链 build：选中/视图变化 → `#trace=&view=&sel=`。
- **TC-TVD-062** 深链 parse：打开时还原 view+sel；非法/缺失参数回默认。
- **TC-TVD-063** popstate：后退恢复上一选中/视图；关闭清 hash。
- **TC-TVD-064** 焦点管理：打开焦点落关闭按钮；关闭归还触发元素。
- **TC-TVD-065** 布局持久化：拖拽后 localStorage['tvd.layout'] 记录，重开恢复；钳位 24%–78%。
- **TC-TVD-066** TVD API：open/close/setView/select 四方法；重复 open 同 trace no-op、异 trace 重载。

## 8. 壳层换肤（TC-TVD-070~073）

- **TC-TVD-070** Sidebar 背景为海军蓝渐变（#16305a→#122449），Logo 块金色渐变。
- **TC-TVD-071** 顶栏海军蓝渐变 + 2px 金线（::before），标题白字。
- **TC-TVD-072** 菜单激活项金边金底（antd token 覆盖生效）。
- **TC-TVD-073** 换肤不影响各页面功能冒烟（导航跳转正常）。

## 9. E2E（TC-E2E-080~089，Playwright，需后端+前端运行）

- **TC-E2E-080** 链路追踪页加载列表 → 点击「查看详情」→ 抽屉打开（按钮点击正确性）。
- **TC-E2E-081** 双视图 Tab 切换、菜单开合、关闭按钮、ESC 关闭（按钮点击正确性）。
- **TC-E2E-082** 页面跳转：抽屉关闭回列表；会话回放 trace 链接 → 跳转链路页并自动打开详情（trace:open 接通后）；浏览器后退/前进恢复视图与选中。
- **TC-E2E-083** 深链直达：带 `#trace=<id>&view=graph&sel=<spanId>` 新页签打开 → 落地对应视图与选中。
- **TC-E2E-084** 参数取值：头部总时长 = 列表行耗时；E2E 首响数值与接口 ttftMs 一致；选中 span 的 tokens/模型与接口属性一致；金额/千分位格式。
- **TC-E2E-085** 筛选参数：对象筛选/诊断开关后行集合取值正确（对照接口 spanTree 统计）。
- **TC-E2E-086** 壳层换肤生效截图对比（导航+顶栏海军蓝）。
- **TC-E2E-087** 控制台 0 error 0 warn（过滤既有无关告警）。
- **TC-E2E-088** 窄屏（1100px 以下）--tvd-pane 48% 生效，无横向溢出。
- **TC-E2E-089** 布局拖拽持久化（重开恢复）。

## 10. 老用例回归迁移（TC-REG-090~093）

- **TC-REG-090** 不可见/空数据不渲染（原 TraceDetailModal.test.jsx #1）。
- **TC-REG-091** Graph Run → 执行节点 → 原子调用结构展示，不含计划外节点（原 #2）。
- **TC-REG-092** 输入/输出脱敏渲染（手机号/卡号掩码，原 #3）。
- **TC-REG-093** 后端语义 kind 别名映射到统一徽章文案（原 #4）。

## 11. 通过标准

- P0 用例 100% 通过；P1 允许有条件通过但须在测试报告中记录原因与遗留问题；
- E2E 在后端可运行环境执行；后端不可用时以 mock 数据（vitest mock fetchTraceDetail）执行并标注；
- 控制台无新增 error/warn。
