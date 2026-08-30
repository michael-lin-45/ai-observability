# AI 业务可观测落地设计规格 v1.5 — Trace 详情视觉升级（双方案评审版）

日期：2026-08-29
前置：v1.4-Trace 详情定稿-0828（聚焦双轨·V25.8 同步版）
评审基线：`可观测DEMO-v25.8-WorkBuddy-0829.html`（TraceDetailV4）
本文性质：**视觉层升级设计稿，供 A/B 双方案对比评审**；信息架构与交互骨架沿用 v1.4 定稿，不做功能性变更。

---

## 1. 背景与结论

### 1.1 V25.5 vs V25.8 客观对比（结论：V25.8 胜出，作为唯一基线）

| 维度 | V25.5（弹窗版） | V25.8（TraceDetailV4） | 结论 |
|---|---|---|---|
| 容器 | 980px 居中弹窗，85vh 上限 | 全屏工作区 + 拖拽分栏 + 3 布局预设 + hash 深链 | V25.8 完胜，诊断需要大画布 |
| 信息优先级 | 顶部"请求概要"输入输出平铺 | 顶部仅 E2E 总耗时 + E2E 首响，其余下沉 Inspector | V25.8 符合 P0/P1/P2 分层 |
| 主视图 | 三 Tab 静态并列，互不联动 | 两视图（瀑布双轨/Graph），选中跨视图联动 | 树与时间同源同屏是正解 |
| 瀑布 | 树/时间混排，类型色铺满时间条 | 结构区 42%/时长区 58% 硬分区 | V25.8 解决视觉竞争（D1/D10） |
| Span 详情 | 行内"详情"按钮展开小面板，入口重复 | 右侧常驻 Inspector 唯一深查入口，五页签 | V25.8 证据链完整（D9） |
| IO 证据 | "受控投影"片段 | 按类型完整 IO（LLM Messages / RAG 召回 / 工具请求响应 / 错误堆栈） | 满足"原始 prompt 便于排障"诉求 |
| 筛选/搜索 | 无 | 搜索循环跳转 + 对象筛选 + 显示模式聚合 | V25.8 新增能力 |
| 可达性 | 基本没有 | tablist/dialog/键盘导航/焦点管理 | V25.8 达标（D12） |
| Graph | 静态节点链 | 动态 SVG：条件边、循环、多 Run、回放 | V25.8 明确增益，保留 |

**定论：继续以 V25.8 为方向演进。本次只做视觉层升级，不动骨架。**

### 1.2 V25.8 的真实短板（本次要解决的问题）

| # | 问题 | 现状证据 |
|---|---|---|
| P1 | 整体 antd 默认观感，无品牌识别度 | 主色 `#1677ff`、灰阶 `#f5f5f5/#d9d9d9`、默认圆角阴影 |
| P2 | 图标语言混乱 | emoji（⏱ 🧠 ⛔ 👁）与文字符号（▶ ✓ ✖ ‼ ⟲ ⎇ → ↗ ●）混用，跨系统渲染不一致 |
| P3 | 字号层级模糊 | 正文 13px，大量信息挤在 10–12px；无明确四级刻度 |
| P4 | 设计 token 不收敛 | 圆角 7 种值（3/4/6/8/9/10/12px）、边框色 5+ 种、阴影 6 组互不相关 |
| P5 | 间距节奏偏紧 | 头部 56px + 统计 38px + 工具栏 50px 三行叠压，主工作区被压缩 |
| P6 | 数据排版无刻度对齐 | 数字未启用 tabular-nums，时长/Token 列宽抖动 |
| P7 | 宿主已加载 Manrope + JetBrains Mono 但组件未使用 | 组件仍用系统栈 + Consolas |

---

## 2. 升级范围与不变项

### 2.1 不变项（v1.4 定稿，受合同保护）

- 信息架构：全屏工作区 / Compact facts 双指标 / 工具栏聚合 / 左工作区+右 Inspector。
- 交互行为：两视图切换、搜索、对象筛选、显示模式、布局预设、键盘可达性、hash 深链、回放。
- 数据契约：SPAN_KIND 字典、双层时延语义、脱敏分层、属性分组。
- D1–D12 全部决策继续有效。

### 2.2 本次唯一的功能性视觉决策变更

**D1 修订（D1-R1）：瀑布正常时间条由"统一中性灰蓝"改为"低饱和类型色"。**

- 类型色降饱和（约 65–72% 明度区间）后作为时间条填充，恢复"一眼分辨 LLM/RAG/工具/循环"的扫读能力。
- 状态优先级不变且高于类型色：错误红 > 选中（主色）> 关键路径强调 > 正常类型色。
- 循环聚合条：类型色 + 斜纹。
- 图例补偿：结构列表头下增加类型色图例说明（title 提示已有）。
- 其余 D1 条款（徽章、Graph 语义色、状态色独立性）不变。

### 2.3 交付物（不修改任何原有文件）

| 文件 | 说明 |
|---|---|
| `可观测DEMO-v25.9-WorkBuddy-0829-方案A工程风.html` | 完整宿主 + 方案 A 视觉 |
| `可观测DEMO-v25.9-WorkBuddy-0829-方案B金融风.html` | 完整宿主 + 方案 B 视觉 |
| `trace-detail-standalone-v5A.html` | 方案 A 独立深链页（"新页签打开"目标） |
| `trace-detail-standalone-v5B.html` | 方案 B 独立深链页 |
| 本文档 | 设计规格 |

---

## 3. 共同设计地基（A/B 共享）

### 3.1 设计 token 体系（组件作用域 `#traceDrawerV2`）

所有视觉值收敛为语义 token，A/B 只换值不换结构：

```css
#traceDrawerV2{
  /* 排版 */
  --tvd-font-ui / --tvd-font-mono
  --tvd-fz-title:17px; --tvd-fz-body:13px; --tvd-fz-aux:11.5px; --tvd-fz-micro:10.5px
  /* 中性色（带品牌色调倾向的灰阶，非纯灰） */
  --tvd-bg / --tvd-surface / --tvd-surface-sunken
  --tvd-border / --tvd-border-strong
  --tvd-text-1 / --tvd-text-2 / --tvd-text-3
  /* 品牌与语义 */
  --tvd-primary / --tvd-primary-strong / --tvd-primary-soft
  --tvd-error(-bg) / --tvd-warn(-bg) / --tvd-ok(-bg)
  /* 形状与高度 */
  --tvd-r-sm / --tvd-r-md / --tvd-r-lg / --tvd-r-pill
  --tvd-sh-sm / --tvd-sh-md / --tvd-sh-lg
  /* 节奏（4px 网格） */
  竖向节奏统一为 4/8/12/16/24/32
}
```

### 3.2 字体层级（四级刻度）

| 层级 | 规格 | 用途 |
|---|---|---|
| T1 标题 | 17px / 700 / UI 字体 | 抽屉标题、Inspector 对象名 |
| T2 正文 | 13px / 500–600 / UI 字体 | 行名称、表格、按钮 |
| T3 辅助 | 11.5px / 500 | 元数据标签、徽章、提示 |
| T4 微标 | 10.5px / 600–700 / 大写字距 0.04em | 列头、统计标签、axis 刻度 |
| 数据 | 12–13px / JetBrains Mono / **tabular-nums** | 时长、Token、成本、ID、代码 |

- IO 正文维持 v1.3 决策的 15px 等宽（可读性优先）。
- 全部数字启用 `font-variant-numeric:tabular-nums`，列不再抖动。

### 3.3 SVG 图标系统（替换全部 emoji 与文字符号）

统一 16×16 viewBox、`stroke=currentColor`、1.6px 圆头描边，class `tvd-ic`：

| 原符号 | 替换为 | 使用位置 |
|---|---|---|
| ▶ | chevron-right（旋转动画） | 树折叠箭头 |
| ✓ / ✖ | check / x | 成功/失败 chip |
| ⏱ | clock | Inspector 耗时 tag |
| 🧠 | database（记忆存储语义） | Memory 记忆列表 |
| ⛔ | alert-triangle | MCP 超时、失败说明 |
| 👁 | eye | 原文预留位 |
| ‼ | CSS 绘制红色标记（SVG data-URI） | 时间条错误标记 |
| ⟲ / ⎇ / ✓（SVG 文本内） | 移除装饰符号，保留文字语义 + 色彩区分 | Graph 边标签 |
| → | arrow-right | Graph 分段节点链 |
| ↗ | arrow-up-right | 定位按钮 |
| ● | CSS 圆点（红色，带 pulse） | 事件页签错误提示 |

### 3.4 时间条低饱和类型色（D1-R1）

KIND 字典为每个类型增加三个预计算字段（不使用运行时混色，保证跨浏览器一致）：

- `c`：原始语义色（徽章描边、Graph 节点、Inspector 强调，不变）
- `bar`：低饱和时间条填充（约 65–72% 明度）
- `ink`：徽章文字色（原始色加深 15%，保证白底对比 ≥3:1）

### 3.5 组件细节统一

- 圆角收敛为 3 档 + 胶囊：sm/md/lg/pill（A：4/6/8/99，B：5/8/12/99）。
- 阴影收敛为 3 档：sm（卡片静置）/ md（悬浮层）/ lg（模态）。
- 边框收敛为 2 档：border / border-strong。
- 头部三行（Head/Stats/Toolbar）整合节奏：A 保持紧凑三行；B 将 Stats 并入 Head 行右侧（减少一层）。

---

## 4. 方案 A 规格：工程诊断台（Datadog / Langfuse 式专业感）

**定位**：内部工程工具的极致专业感。冷静、精确、高密度、扫读快。适合作为长期内部工具基线。

### 4.1 色彩 token

```css
--tvd-bg:#f4f6f9;            /* 冷调工作台底（蓝灰倾向） */
--tvd-surface:#ffffff;
--tvd-surface-sunken:#f8fafc;
--tvd-border:#e3e8ef; --tvd-border-strong:#cbd5e1;
--tvd-text-1:#1a2433; --tvd-text-2:#52607a; --tvd-text-3:#8492a6;
--tvd-primary:#2563eb; --tvd-primary-strong:#1e4fbf; --tvd-primary-soft:#e8f0fe;
--tvd-error:#dc2626; --tvd-warn:#b45309; --tvd-ok:#15803d;
```

- 中性色全部带蓝色调倾向（冷调工程感）。
- 主色为诊断蓝 `#2563eb`，比 antd 蓝深一档、更沉稳。
- 语义色降低明度（可读优先），背景色极浅。

### 4.2 时间条类型色（低饱和冷调）

graph `#4f7ee8` / node `#8a6fd8` / agent `#6d88e8` / llm·embedding `#4faead` / retrieval `#c4709f` / mcp `#45899e` / skill `#9d77e3` / tool·guardrail `#cd8a45`·`#cf9f3d` / http `#6fac51` / db `#6f7b8a` / other `#97a0aa`

### 4.3 关键视觉手法

1. **徽章**：类型色 10% 浅底 + ink 文字 + 同色系细描边（Langfuse 式软标签）。
2. **选中行**：主色 3px 左锚线 + 6% 主色浅底；时间条选中变主色实心。
3. **结构区/时长区**：sunken 底色区分硬分区，中缝 1px strong 分隔线。
4. **阴影极克制**：卡片仅 `sh-sm`，菜单 `sh-md`，模态 `sh-lg`；层级主要靠边框。
5. **头部**：白色头部 + 1px 底边框；标题 17px/700；ESC 提示弱化为 T3。
6. **统计条**：双指标做成带图标的数据胶囊（icon + label + tabular 数值）。

### 4.4 密度

- 保持 v1.4 的行高（38px/紧凑 27px），间距按 4px 网格微调。
- 工具栏控件高度统一 32px。

---

## 5. 方案 B 规格：金融驾驶舱（银行品牌品质感）

**定位**：对内诊断 + 对外汇报两用。深海军蓝品牌基调 + 金色稀缺点缀，演示冲击力强。

### 5.1 色彩 token

```css
--tvd-bg:#f6f5f2;            /* 暖调工作台底（微金倾向） */
--tvd-surface:#ffffff;
--tvd-surface-sunken:#faf9f7;
--tvd-border:#e8e4dc; --tvd-border-strong:#d5cfc2;
--tvd-text-1:#232a35; --tvd-text-2:#5c6470; --tvd-text-3:#8b91a0;
--tvd-primary:#1c3d6e; --tvd-primary-strong:#16305a; --tvd-primary-soft:#e9eef7;
--tvd-gold:#9a7b2d; --tvd-gold-strong:#7c611f; --tvd-gold-soft:#f7f1e3;
--tvd-error:#c0392b; --tvd-warn:#9a6b15; --tvd-ok:#2e7d4f;
```

- 中性色带暖调（金色倾向），与银行品牌气质绑定。
- 主色为深海军蓝，金色仅用于 E2E 首响强调、头部装饰线、循环标记（≤10% 面积，稀缺使用）。

### 5.2 时间条类型色（低饱和暖调）

graph `#4a6f9e` / node `#8672b5` / agent `#5f7bb5` / llm·embedding `#4d9d9b` / retrieval `#b56e92` / mcp `#47808f` / skill `#8d74c2` / tool·guardrail `#c08548`·`#c19a45` / http `#729c50` / db `#75808c` / other `#9a9fab`

### 5.3 关键视觉手法

1. **深海军蓝头部**：头部用海军蓝渐变（navy→navy-strong）+ 白色标题 + 金色 2px 顶部装饰线；Stats 双指标以"浅色卡"形式并入头部行右侧（减少一层横条，打开即见品牌）。
2. **E2E 首响**：金色强调卡（gold-soft 底 + gold 描边 + navy 数值），呼应"首响=黄金指标"。
3. **卡片化面板**：左右工作区 12px 大圆角 + 更柔和的 sh-sm 阴影 + 暖色边框，留白比 A 多 4–8px。
4. **Inspector 页签**：选中页签用 navy 下划线；徽章统一软标签。
5. **选中行**：navy 锚线 + navy 6% 浅底。
6. **Graph 画布**：sunken 暖底 + 节点 8px 圆角保持，router 菱形金色化（`#b8860b` 系）。
7. **footnote**：暖灰底 + 金色小徽标 "DEMO"。

### 5.4 密度

- 行高维持 38px（可读性不降），但区块 padding 增加（头 16px、面板 12px）。
- 工具栏控件高度统一 34px（比 A 大 2px，手感更从容）。

---

## 6. 实现说明

- 实现方式：复制 V25.8 宿主与 V4 standalone 为新文件，仅修改 TraceDetailV4 组件内部的 CSS 覆盖层、KIND 字典与图标模板字符串；组件外部的八页壳、v1.4 合同、生成器基线文件均不改动。
- 组件 CSS 采用"新增 V25.9 视觉覆盖层"模式（沿用 V25.8 在 V25.7 基础上的覆盖层做法），base 层保持可回溯。
- 字体复用宿主已加载的 Manrope（UI）与 JetBrains Mono（数据），standalone 副本补挂同一字体链接，无新增网络依赖。
- 颜色全部预计算进 KIND 字典（`c/bar/ink` 三字段）与 CSS token，不依赖运行时混色函数。

## 7. 验收标准（延续 v1.4 C1–C14，新增视觉项）

| ID | 标准 |
|---|---|
| V1 | 组件内不存在 emoji 图标（⏱🧠⛔👁）与依赖系统字体的装饰符号；全部为 SVG/CSS 绘制 |
| V2 | 圆角、边框、阴影值全部来自 token 定义；无游离魔法值 |
| V3 | 时间条为低饱和类型色；错误红/选中主色/关键路径优先级高于类型色且可辨认 |
| V4 | 全部数字 tabular-nums；E2E/Token/时长列宽稳定 |
| V5 | A/B 两版在 1280×720 无文档级横向溢出、console warning/error 为 0（C13 继续有效） |
| V6 | v1.4 合同 C1–C12 交互项在两版上全部保持可用（抽查：对象筛选、显示模式、回放、键盘选择、hash） |
| V7 | 原文件（V25.5/V25.6/V25.7/V25.8/V4 standalone/fragment）内容零改动 |

## 8. 评审要点（请评审人重点看）

1. A/B 二选一，或指定"A 骨架 + B 某些元素"的混搭。
2. D1-R1 低饱和类型色时间条是否接受（相对 v1.4 D1 的唯一变更）。
3. B 方案的深色头部 + 金色点缀是否符合银行品牌预期。
4. 两版密度差异（A 紧凑 / B 从容）哪种更贴合使用场景。
