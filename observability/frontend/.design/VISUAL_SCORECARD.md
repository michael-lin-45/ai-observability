# Live UI visual scorecard

| Surface | Desktop | Mobile 390px | Result |
|---|---|---|---|
| 总览大屏 | KPI/grid readable | sidebar collapses, no overflow | PASS |
| 会话回放 | list/detail modal readable | detail remains scrollable | PASS |
| 链路追踪 | Graph Run → Node → Spring AI call hierarchy visible | modal fits viewport | PASS |
| AI 洞察 | evidence/status badges visible | summary stacks without vertical text | PASS |
| 日志查询 | redaction visible in rendered message | table remains bounded | PASS |
| 告警规则 | rule name/status/channel visible | modal controls remain usable | PASS |

Evidence was captured from the running frontend at `127.0.0.1:8765`; browser console had zero errors after the alert-dialog fix. Remaining messages are React Router v7 future warnings.
