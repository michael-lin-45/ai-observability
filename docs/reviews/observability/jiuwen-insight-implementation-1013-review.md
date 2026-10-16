# 洞察03～05限定独立审核（2026-10-13）

范围：insight-implementation-1013列出的新增解释/事实服务、v2 record/service、前端三触点及本批测试。独立只读reviewer核当前冻结SHA，全程不改源码/索引/HEAD或服务；不是作者自审，也不是最终整分支审核。

结论：无Critical/Important；唯一Minor已真实RED→GREEN并由同reviewer只读复核关闭。其余Declined门保持，不称最终整分支准出。

## Minor：INSIGHT-LINK-1013-01，事实链接basename（已关闭）

修前InsightGovernedFindings中href固定`/session?...`，普通点击正常，但`/obs/`复制/右键新标签丢前缀。新增BASE_URL=/obs断言实际14例1F/13P；复用既有currentBasename最小修复后14/14，同reviewer只读复核指定两文件确认关闭。最终前端109文件965/build、browser2/原Swarm6通过，后端源码同SHA无需重复全量。编号使用LINK前缀，避免与原03缺功能的INSIGHT-1013-01重名。

## 已检查边界

- 默认无provider不外发，typed请求不含tags/正文/身份/CLOB；严格五字段JSON、重复/尾随检测、受控refs、固定原因与二次治理，原规则不覆盖。
- 整批共享deadline；provider须非阻塞且响应取消。hash审计与人工表分开符合本包裁决。
- 服务端授权IN、半开窗口、三个类型、51取50、无CLOB；完整schema/system/producer/event长度编码hash，敏感身份不生成绑定。
- v2→归一化→Context→当前组件贯通，WINDOW_CONTEXT明确非因果。

## Declined to judge及主任务裁决

- 全量/部署/browser GREEN：由主任务补实际证据，旧部署RED不签新源码。
- 原生上游/商业模型：本包受控HTTP/H2/provider/UI夹具不冒称原生或生产；原应用回归独立列证。
- 生产DB性能、持久模型审计、客户环境、供应商非阻塞/取消实现：保生产门，不用本地测试冲抵。
- 全分支及预存dirty：不扩大本次审核，最终独立整包审核仍OPEN。
