---
description: "Runtime artifact and formal observability signoff only"
globs: "docs/specs/observability/**,docs/tests/observability/**,adapters/**,test/observability/**,scripts/observability/**,observability/**"
alwaysApply: false
---

<!-- managed-rules: 2026-12-23.r2; source-sha256: 6b9222c86a8d05894df21c3d4abaa490630f8cfeba7106d4f15afd76d1c76781; generator: 2.0
units: 07-signoff-hardstop.md
Edit source units and regenerate. A path reference is a read instruction, not an automatic include. -->

# 运行制品正式签收

- 按 `docs/agents/src/06-obs-project.md` §5–6 核验。缺少规定的冻结、从冻结目录启动的证据、制品哈希或原生验收时，停止签收并列明缺口。
- 组件结果只覆盖对应范围。保留原合同的 FAIL、NOT_RUN、SKIP、BLOCKED、WAITING_SOURCE 等状态，撤回签收须扣回。
- 调整签收条件时同步设计索引、规则源与各客户端入口。
