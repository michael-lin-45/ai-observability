# Task6 发现

- 工作区 Task5 仍在进行。浏览器用例消费现有前端；失败时交回 Task5，不在 Task6 改页面。
- `SystemQueryScope` 对列表和批量的显式未授权 systemKey 抛 403。会话详情走 `resolveSessionForRead`，显式他域三元组与不存在同形 404。用例按这两条现合同写。
- 目录 `JpaSystemDirectory` 每次读库，所以干净库可以在后端起来之后插入 scope-a/scope-b。
- 双系统合并读依赖 session-identity-v1 已 COMPLETED。新空库启动会自己跑迁移；本脚本不覆盖旧库演练。
- 凭据只走 OBS_E2E_ADMIN_USERNAME / OBS_E2E_ADMIN_PASSWORD。脚本不生成、不落盘口令。
- 独立端口 18765 的浏览器 POST 会被默认 CORS 白名单拒成 403。环境变量占位符没有进到 spring-boot:run 的 fork，脚本改为 JVM 参数 `-Dapp.cors.allowed-origins`。不改产品默认值。
- Playwright 在失败后重启 worker，内存里的引导改密对下一个 worker 失效。运行脚本打开已有的 OBS_E2E_PREBOOTSTRAP_ADMIN，在 worker 启动前轮换口令，只留在进程环境。
- 最终一轮 AUTH-E2E-003 通过：VIEWER 菜单白名单与禁止项符合固定 oracle。早先一份快照曾看到管理项，以这轮通过结果为准。
- B1-L8-04b 仍失败：撤销选中系统并派发 focus 后，页面仍请求 `/api/v1/sessions`。警告可以出现，但业务查询没有停。交给 Task5。
- 首次登录会强制改密。重复登录必须使用 loginAs 返回的新口令，不能再用创建用户时的初始口令。
