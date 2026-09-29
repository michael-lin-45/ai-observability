# Trace 详情弹窗 UI 升级（TVD v2.0）开发设计

> 版本：v1.0（0905）
> 状态：开发依据
> 上游规格：`docs/specs/AI业务可观测Trace详情页-UI实现规格-v2.0-0904.md`（唯一 UI 规格）
> 视觉样例：`docs/specs/可观测DEMO-v25.9-WorkBuddy-0829-方案B金融风.html`（方案 B 金融驾驶舱）
> 分支：`feat/trace-detail-tvd-v2`（独立模块 PR）
> 关联模块：`observability/frontend/src/components/trace-detail/`

---

## 1. 目标与范围

### 1.1 目标

将现有 Trace 详情弹窗（`TraceDetailModal.jsx`，v1.3 两栏 Inspector 形态）升级为规格 v2.0 定稿的
**TVD（TraceDetailV4）聚焦双轨**形态，视觉严格按照方案 B 金融驾驶舱 DEMO：

1. 全屏抽屉 `#traceDrawerV2`：深海军蓝头部（金线装饰）+ 工具栏 + 左视图区 + 可拖中缝 + 右 Inspector；
2. 双视图平级：**瀑布分析**（结构树 × 时间条）与**运行视图**（SVG 执行画布）；
3. Inspector 五页签：输入 / 输出 / 用量·时延 / 属性 / 事件；循环节点附轮次 TAB；
4. 全局交互合同：ESC 分层关闭、深链 `#trace=<id>&view=<wf|graph>&sel=<spanId>`、焦点管理、
   对外 API（`window.TVD`）；
5. 全局壳层（左侧导航 + 顶部 Banner）统一改为 DEMO 海军蓝样式（TVD 抽屉为全屏覆盖层，打开时覆盖壳层，
   因此"除 TRACE 外"即全部壳层页面统一换肤）。

### 1.2 范围内 / 范围外

**范围内**
- `TraceExplorerPage` 挂载的新详情抽屉（替换旧 Modal 的挂载点）；
- 全局壳层换肤（`AppLayout` 顶栏、`Sidebar` 侧栏）；
- 数据适配层：后端 `GET /api/v1/traces/{traceId}` 现有契约 → TVD 渲染模型（**不改后端契约**）；
- 会话回放「链路入口」`trace:open` 事件接入新抽屉（现状该事件无监听者，属既有断链，本次顺手接通）。

**范围外（记入遗留问题清单）**
- 后端新增字段（span 级 TTFT 属性、图定义层节点/边数据、成本单价表、raw 原文权限接口）；
- Minimap、回放 scrubber 等规格中已延后 P2 的能力；
- 移动端（<768px）适配（规格明确不在范围）。

---

## 2. 总体架构

```
TraceExplorerPage (挂载点)
  └─ TraceDetailDrawer            # 全屏抽屉容器（TVD 对外 API 的宿主）
       ├─ tvd-head                # 深海军蓝头部：标题/trace id/状态 chip/双指标/关闭
       ├─ tvd-toolbar             # 视图 Tab / 搜索 / 对象筛选菜单 / 显示模式菜单
       └─ tvd-main
            ├─ WaterfallView      # 瀑布分析：列头 + 时间轴 + E2E 标线 + 行列表
            ├─ GraphRunView       # 运行视图：工具条 + SVG 画布 + 图例（+ gseg 段）
            ├─ Resizer            # 中缝拖拽（钳位 24%–78%，localStorage 持久化）
            └─ InspectorPanel     # 对象头 + 轮次 TAB + 五页签 + readmodal

src/components/trace-detail/
  ├── TraceDetailDrawer.jsx        # 容器 + 全局交互（ESC/hash/TVD API/焦点）
  ├── drawer.css                    # DEMO 方案B CSS 移植（#traceDrawerV2 作用域）
  ├── tvdModel.js                   # 数据适配层（纯函数，可单测）
  ├── tvdTokens.js                  # KIND 13 类字典 + SVG 图标集 + 格式化函数
  ├── WaterfallView.jsx
  ├── GraphRunView.jsx
  ├── InspectorPanel.jsx
  ├── HoverPop.jsx                  # 行级 hover 弹卡
  └── __tests__/                    # vitest 单测
```

设计原则：
- **CSS 移植而非重写**：DEMO 的 `#traceDrawerV2` CSS 块（约 500 行，含 v25.9 token 层）按类名原样移植到
  `drawer.css`，JSX 使用与 DEMO 一致的类名，保证视觉一致性与后续按 DEMO 对照验收；
- **数据提取沿用老代码口径**：kind 语义、标题推导、脱敏、token 属性键等直接复用
  `utils/observabilityView.js` 的既有函数（`getSpanPresentation`/`maskSensitiveText`/`safeAttributeEntries`）；
- **纯函数适配层**：`trace/spanTree → TVD 模型` 全部收敛在 `tvdModel.js`，组件零数据加工，便于单测覆盖取值正确性。

---

## 3. 数据适配层（tvdModel.js）

### 3.1 输入（后端现有契约，无改动）

`fetchTraceDetail(traceId)` → `TraceDetailVO`：
- `traceId / totalDurationMs / ttft / ttftMs / statusCode / status / ioInput / ioOutput / inputText / outputText / userId / sessionId / intent / agentChain`
- `spanTree: SpanNodeVO[]`：`spanId, parentSpanId, operationName, spanKind(GRAPH_RUN/GRAPH_NODE/AGENT/GEN_AI/TOOL/RAG/MCP/SKILL/HTTP/DB/OTHER), durationMs, statusCode, outcome, attributes(Map<String,String>), ioPrompt, ioResponse, tokenBreakdown, graphRunId, nodeId, children[]`
- `waterfallSpans[]`：`spanId, parentSpanId, operationName, label, durationMs, startOffsetMs, layer, spanKind, color, depth`

### 3.2 输出（TVD Span 模型，对齐规格 §8.1 字段表）

| TVD 字段 | 来源 | 说明 |
|---|---|---|
| `id` | `spanId` | 深链 `sel` 值 |
| `pid` | `parentSpanId`（根为 null） | depth 由 pid 链推算 |
| `type` | spanKind → 13 类 KIND 映射（§3.3） | 徽章/时间条/图例单一来源 |
| `s` / `d` | `waterfallSpans.startOffsetMs` 按 spanId 关联；缺失时回退父 span 起点；`d`=`durationMs` | 时间条几何（left/width 归一化） |
| `tok` | `attributes['ai.token.input'/'ai.token.output']`（与 SpanInspector 同键）→ `[in,out]` | tokens 千分位展示 |
| `cache` | `attributes['ai.token.cache']`（存在时） | 缓存命中 |
| `err` | `statusCode`/`outcome` ∈ {ERROR, ERR, FAILED} | 错误态最高视觉优先级 |
| `stream` | `attributes['gen_ai.response.stream']` 或 GEN_AI 默认按属性缺失=false | 流式标记 |
| `ttft` | `attributes['gen_ai.response.time_to_first_chunk']`（ms 数值） | 模型首 token（禁裸词 TTFT 文案） |
| `model` | 优先 `attributes['gen_ai.request.model']`，缺失则回退 `attributes['gen_ai.response.model']` | 与老代码同键 |
| `name` | `getSpanPresentation(span).title`（老代码标题推导） | 中文优先展示名 |
| `grp` | GRAPH_NODE 循环：同 `nodeId` 且时间连续的 ≥2 个节点 → `grp:<nodeId>` | 循环聚合/轮次 TAB |
| `attrs` | `safeAttributeEntries(attributes)`（白名单 + 脱敏） | 属性页签 |
| `io` | `ioPrompt/ioResponse` 经 `maskSensitiveText` 脱敏 + 8192 截断 | 输入/输出页签（三层投影 L1/L2） |

Trace 级派生：
- `e2eFirstMs = trace.ttftMs ?? trace.ttft`（后端现状仅此一个"入口→首响"口径字段，映射关系记入遗留问题）；
- `totalMs = totalDurationMs`；ROOT = 首个 GRAPH_RUN（无则首个根 span）。

### 3.3 KIND 归一化映射（老代码 spanKind → 规格字典 13 类）

| spanKind | TVD type | 徽章 label（规格 §2.4） |
|---|---|---|
| GRAPH_RUN | graph | 图运行 |
| GRAPH_NODE | node | 图节点 |
| GEN_AI（embedding 语义） | embedding / llm | 向量化 / LLM 调用 |
| RAG | retrieval | RAG 检索 |
| MCP | mcp | MCP 工具 |
| TOOL | tool | 工具调用 |
| SKILL | skill | SKILL 执行 |
| AGENT | agent | Agent |
| GUARDRAIL（预留） | guardrail | 安全校验 |
| HTTP | http | HTTP |
| DB | db | DB |
| 其它/UNKNOWN | other | OTHER |

色值字典逐键照抄 DEMO `KIND` 常量（label/c/rgb/bar/ink 六字段），徽章文案单一来源。

### 3.4 IO 三层投影（规格 §6.3）

- L1：`maskSensitiveText`（采集侧已脱敏 + 前端兜底脱敏，老代码口径）；
- L2：单字段 >8192 字符截断，提示条「已截断，共 N 字符」；
- L3：`CFG.ioRawEnabled=false`（默认）→ 不渲染任何原文区块，渲染不可用的「显示原文 · 未启用」保留位；
  不提供前端反脱敏。

---

## 4. 组件设计

### 4.1 容器 `TraceDetailDrawer`

- Props：`trace`（详情对象）、`visible`、`onClose`；内部状态 `view('wf'|'graph')`、`selectedId`、
  `preset('std'|'lean')`、诊断三开关、搜索词、对象筛选集合、中缝比例。
- ESC 分层（规格 §7.2）：菜单 → hover 弹卡 → readmodal → 抽屉关闭（历史 overlay 依赖 gseg 数据，暂缓，见遗留问题）。
- 深链：打开时 `parseHash`，选中/视图变化 `pushState`，程序性恢复 `replaceState`，`popstate` 还原，关闭清 hash。
- 焦点：打开→焦点落关闭按钮；关闭→归还 `document.activeElement`（打开前保存）；Tab 焦点陷阱。
- 对外 API：`window.TVD = { open, close, setView, select }`（挂载时注册，规格 §7.4）。
- 布局持久化：`localStorage['tvd.layout']`（中缝比例 + 预设档）。

### 4.2 瀑布视图 `WaterfallView`

- 列头（结构 | 时长分布）+ 共享时间轴（6 刻度）+ E2E 金色虚线标线（hover tooltip）；
- 行 = `[chevron][KIND 徽章][名称][迷你指标][时间条]`，缩进 depth×15px，行高 38px；
- 时间条 `left=s/total×100%（≥-4%）`、`width=d/total×100%（≥0.2%）`，类型色来自 KIND.bar，
  错误态 error 覆盖，选中态 primary 覆盖；
- 诊断三开关（可叠加）：慢 TOP-5 降透明、循环聚合（grp 折叠 ×N 行 + 展开还原）、仅看错误（含祖先链）；
- 选中行 `selrow` 高亮 + 双向联动（图节点同步点亮）；
- 键盘：↑/↓ 移动选中，← 折叠 / → 展开，Enter 选中；搜索 Enter 在命中项间循环。

### 4.3 运行视图 `GraphRunView`

- 工具条（冻结 banner）：执行路径回放 / 单步回放 / 按状态着色 / 保存图片（PNG|JPEG）+ Run 标识 + KIND 图例 chips；
- SVG 画布 `viewBox` 按节点数自适应（140×48 节点、rx=8、下缘徽章条 18px 起、START/END 虚线胶囊）；
  节点按 GRAPH_RUN 子树中 GRAPH_NODE 执行序列横向排列，超一行折行（每行最多 5 节点）；
- 执行态：实际执行的节点描边 KIND 主色 + 徽章条（耗时 · 占比 / tokens），错误节点 error 色；
  回放按执行次序渐次点亮边与节点脉冲；
- 节点点击 → `select(spanId)`（本次运行均有 Span，规格 §5.5 第 1 层）；START 点击 → 选中 ROOT 回概览；
- 保存图片：SVG 序列化 → canvas → PNG/JPEG 下载，文件名 `trace-<id>-graph.<ext>`；
- 循环节点（grp）徽章 tokens 采用「各轮子级之和」口径防双计（规格 §5.5）。

**与 DEMO 的差异（真实数据约束）**：DEMO 图含静态图定义（router 菱形、条件边标签、未执行节点 #fafafa、
gseg 历史 Run 卡）。真实后端仅有本次执行序列（无图定义层数据），故运行视图按**实际执行链**渲染，
条件边/菱形路由/gseg 三层规则暂不启用，记入遗留问题（后端补图定义层数据后启用）。

### 4.4 Inspector `InspectorPanel`

- dhead：KIND 徽章 + 名称 + 副类型；次行行首状态 chip + 总时长（mono）+ 起点偏移（ROOT 隐藏）+
  model/tokens/ttft/nodeId/grp 条件标签；ROOT 追加 Tokens 汇总/thread/采集时间；
- dactions：「在瀑布中定位」单按钮；
- 轮次 TAB（rtabs）：grp≥2 时渲染于 dhead 与 dtabs 之间，「全部/#1…#N」+ rsum；「属性」页签隐藏该行；
  行缺失重建模式（防 TAB 永久丢失）；选中其它节点时 curRound 归 0；
- 五页签：
  - 输入/输出：消息卡（role 头 + 正文 + 字数/脱敏/截断脚注 + 复制/全屏查看）；
  - 用量·时延：statgrid（自身耗时/含子级耗时/tokens ↑↓/缓存命中/首 token）+ 时间拆解条（ROOT 隐藏父级偏移）；
  - 属性：分组合并的键值表（mono 键 + 脱敏值 + 逐行复制）；
  - 事件：span 生命周期事件表（开始/结束/守栏触发/重试，时间正序）；
- readmodal 全屏阅读弹层：复制按钮（Clipboard API + 降级 execCommand）+ ESC 关闭 + 焦点归还。

---

## 5. 全局壳层换肤（除 TRACE 抽屉外的全部页面）

按 DEMO L25-43 移植：

| 部件 | 现状 | 目标（DEMO 方案B） |
|---|---|---|
| Sidebar 背景 | `#001529` 平色 | `linear-gradient(180deg,#16305a 0%,#122449 100%)` |
| Sidebar Logo 块 | `#1677ff` 方块 | 金色渐变 `linear-gradient(135deg,#d4af37,#b8860b)` + 字色 `#122449` |
| 菜单激活态 | antd dark 默认 | 白字 + `rgba(212,175,55,.16)` 底 + 左侧 3px `#d4af37` 金边（经 antd token 覆盖实现） |
| 顶栏 | 白底 | `linear-gradient(180deg,#1c3d6e 0%,#16305a 100%)` + 顶部 2px 金线（`::before`） |
| 顶栏文字 | 深色 | 白色标题 + `rgba(255,255,255,.55)` 副标题；P1 DEMO tag 改金色 `env-dev` 样式 |
| 顶栏控件 | 默认 | 时间下拉/刷新按钮暗色玻璃态（`rgba(255,255,255,.08)` 底） |

实现方式：`Sidebar.jsx`/`AppLayout.jsx` 内联样式改值 + `antdTheme.js` 增加 Menu 暗色 token 覆盖
（`Menu.darkItemBg`/`darkItemSelectedBg`/`darkItemColor` 等），避免散落 CSS。
TVD 抽屉为 `position:fixed; inset:0; z-index:1200` 全屏覆盖层，打开时覆盖壳层——即「除 TRACE（详情抽屉）外」
的全部页面统一海军蓝壳层。

---

## 6. 测试设计摘要

详见《AI业务可观测测试用例-Trace详情UI升级-v2.0-0905.md》。要点：

- **单测（vitest + testing-library）**：tvdModel 取值正确性（kind 映射/起点回退/tokens/grp 聚合/E2E 口径）、
  IO 脱敏与截断、五页签切换、轮次 TAB 状态机、诊断三开关叠加、搜索循环命中、深链 parse/build、
  壳层样式 token 断言；
- **E2E（Playwright）**：列表→抽屉打开、双视图切换、节点/行点击联动、按钮正确性、深链新页签直达与
  popstate 还原、ESC 分层、布局持久化、控制台 0 error；
- **回归**：既有 `TraceDetailModal.test.jsx` 用例语义全部迁移到新组件（脱敏、语义徽章、Graph 结构）。

---

## 7. 风险与约束

| 风险 | 应对 |
|---|---|
| 后端无 span 起点字段的 span（HTTP/DB/OTHER 不在 waterfallSpans） | 回退父起点并在设计文档/遗留问题中明示 |
| E2E 首响仅有后端 ttft 口径 | 映射 `ttftMs→e2eFirstMs`，文案统一「E2E 首响」，禁止裸词 TTFT；口径差异记遗留问题 |
| 图定义层数据缺失 | 运行视图按执行链渲染；条件边/gseg 延后 |
| antd 暗色 Menu token 覆盖不完全 | 以样式断言 + 截图人工比对 DEMO 兜底 |
| 旧 `TraceDetailModal.jsx` 移除影响面 | 仅 TraceExplorerPage 一处挂载；SessionViewerPage 不引用；测试同步迁移 |
