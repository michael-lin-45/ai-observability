---
alwaysApply: false
paths: ["docs/specs/observability/**", "docs/tests/observability/**", "adapters/**", "test/observability/**", "scripts/observability/**", "observability/**"]
---

<!-- managed-rules: 2026-12-23.r2; source-sha256: aff613e78182584526d1320eddd30ca031424b53352f8cbae056b421caaf10d7; generator: 2.0
units: 07-signoff-hardstop.md
Edit source units and regenerate. A path reference is a read instruction, not an automatic include. -->

# 运行制品正式签收

- 按 `docs/agents/src/06-obs-project.md` §5–6 核验。缺少规定的冻结、从冻结目录启动的证据、制品哈希或原生验收时，停止签收并列明缺口。
- 组件结果只覆盖对应范围。保留原合同的 FAIL、NOT_RUN、SKIP、BLOCKED、WAITING_SOURCE 等状态，撤回签收须扣回。
- 调整签收条件时同步设计索引、规则源与各客户端入口。
