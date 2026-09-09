# 指标展示配置 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 后台「指标展示配置」分驾驶舱槽位与监控显隐两套策略，保存后总览大屏和指标实时监控即时按配置渲染。

**Architecture:** H2 单行 JSON 为权威配置；`GET/PUT /api/v1/display-config`；驾驶舱卡通过已有 `queryGovernedBatch` + 受限公式求值；监控页在 `buildDisplayPlan` 之上再滤 `hiddenMetricIds`。前端设置页两 TAB（C 壳），配置进 React context，保存后立即替换，并短轮询对齐。

**Tech Stack:** Spring Boot + H2 + JPA；React + Ant Design + Vitest；公式为手写受限表达式（非脚本）。

## Global Constraints

- 不改 `metric-catalog-v1.yaml` 的 status。
- 公式只允许字典 ID、`COCKPIT.BUSINESS_COMPLETION`、`WINDOW_SECONDS`、`+ - * /`、`P50|P95|P99(ID)`。
- 业务完成率绑定 `COCKPIT.BUSINESS_COMPLETION`，禁止用 BUS-020 顶替。
- 监控默认隐藏全部 `WAITING_*`。
- 只 stage 本功能相关文件，不 `git add -A`。

---

## File map

- `observability/backend/.../display/DisplayFormula.java` — 表达式解析求值
- `observability/backend/.../display/DefaultDisplayConfigFactory.java` — 默认槽位 + 默认隐藏
- `observability/backend/.../model/DisplayConfigRecord.java` + repository + schema.sql
- `observability/backend/.../service/DisplayConfigService.java`
- `observability/backend/.../controller/DisplayConfigController.java`
- `observability/frontend/src/pages/display-config/*`
- `DashboardPage.jsx`、`MetricsMonitorPage.jsx` / `metricMonitorModel.js`、`Sidebar.jsx`、`AppLayout.jsx`、`AppContext.jsx`、`api/client.js`

---

## Task 1: 公式解析

- [x] 写 `DisplayFormulaTest`：直取、加减、P95、WINDOW_SECONDS、未知 ID 失败
- [x] 跑测试确认失败
- [x] 实现 `DisplayFormula`
- [x] 测试通过

## Task 2: 默认配置与持久化 API

- [x] 写 `DisplayConfigServiceTest`：空库返回默认（含 Zone A 运行健康、D 完成率、E QLT-011、诊断四卡）；PUT 校验未知 ID；WAITING 默认在 hidden
- [x] 实现表、实体、factory、service、controller
- [x] 测试通过

## Task 3: 前端公式 + 配置页

- [x] Vitest：公式、监控过滤、默认 schema 形状
- [x] DisplayConfigPage 两 TAB + 预览；路由与侧栏
- [x] `GET/PUT` client；context 保存即时替换 + 轮询

## Task 4: 大屏与监控消费配置

- [x] Dashboard 按 zones/cards 渲染（诊断用现有四卡样式）
- [x] Monitor `buildDisplayPlan` 后滤 hiddenMetricIds
- [x] 测试：隐藏后列表不含该 ID；大屏不渲染已删卡

## Task 5: 验证

- [x] backend `mvn test` 相关类；frontend `npm test` 相关文件
- [x] 浏览器：改槽位保存 → 大屏即时变；监控树隐藏 → 监控页少卡
