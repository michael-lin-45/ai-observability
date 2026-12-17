结合当前仓库与 `D:\GitHub\mobile-ai-bank-ui` 的实际代码结构，我先给你一个好消息：**可观测平台在 Java 代码和运行时依赖上其实已经与手机银行解耦了**（[observability/backend/pom.xml](file:///e:/worktree/1101/jiuwen-dependency-upgrade-1119/observability/backend/pom.xml) 不依赖任何手机银行类，且旧的反向拉取 `NativeRunCohortQuery` 也已切换为单向推送 `POST /api/v1/business-events`）。

你现在无法单独部署可观测前后台，卡在 **4 个物理目录与部署脚本耦合点** 上。下面分两部分回答：**怎么拆分可观测与 Demo**、以及 **手机银行前端是否要合并**。

---

### 一、 现状症结：哪 4 处耦合卡住了“仅部署可观测”？

1. **目录结构“主客倒置”**：仓库根目录（[pom.xml](file:///e:/worktree/1101/jiuwen-dependency-upgrade-1119/pom.xml)、`src/`、`mobile-bank-memory-starter/`、`skills/`）直接就是 **Spring AI 手机银行后端**；OpenJiuwen 在 `demo/mobile-bank-jiuwen-java/`；可观测平台反而作为子目录放在 `observability/`。
2. **构建期反向掏取业务侧资源**：[observability/backend/pom.xml](file:///e:/worktree/1101/jiuwen-dependency-upgrade-1119/observability/backend/pom.xml#L116-L121) 通过 `../../src/main/resources` 反向去根目录的 Spring AI 工程里拷贝 [metric-catalog-v1.yaml](file:///e:/worktree/1101/jiuwen-dependency-upgrade-1119/src/main/resources/observability/metric-catalog-v1.yaml)，且默认构建输出指回 `../../tmp/...`。一旦把 `observability/` 单独拎出来打包就会报错。
3. **部署与运维套件硬捆绑（最直接的阻碍）**：
   - [setup-kylin-arm64.sh](file:///e:/worktree/1101/jiuwen-dependency-upgrade-1119/scripts/deploy/kylin-arm64/setup-kylin-arm64.sh) 和 [kylin-stack-ctl.sh](file:///e:/worktree/1101/jiuwen-dependency-upgrade-1119/scripts/deploy/kylin-arm64/bin/kylin-stack-ctl.sh#L21-L26) 将 `obs-backend / otelcol / prometheus` 与 `spring-bank / jiuwen-bank` 硬编码在同一套 `/opt/bank` 目录、`bank-stack.env` 和 `UNITS` 列表中；且 [kylin-stack-ctl.sh](file:///e:/worktree/1101/jiuwen-dependency-upgrade-1119/scripts/deploy/kylin-arm64/bin/kylin-stack-ctl.sh#L93-L98) 体检 Nginx 时强制校验 `/spring/` 和 `/jiuwen/` 必须返回 `200`。
   - [bank-kylin-site.conf](file:///e:/worktree/1101/jiuwen-dependency-upgrade-1119/scripts/deploy/kylin-arm64/nginx/bank-kylin-site.conf) 把可观测前端固定在 `/obs/` 子路径下，与银行路由混写在同一 `server` 块中。
4. **本地启停预检脚本散落两处**：[start-observability-stack.ps1](file:///e:/worktree/1101/jiuwen-dependency-upgrade-1119/observability/scripts/start-observability-stack.ps1#L44-L58) 虽然支持 `-StartAgent:$false` 不起手机银行，但脚本依赖主仓 `scripts/observability/` 下的 `IngestLaunchPreflight.ps1` 与 `IngestStopDecision.ps1`，尚未做到 `observability/` 目录自包含。

---

### 二、 应该怎么拆分？（推荐三步走方案）

考虑到本仓已有严格的载体目录约定（[06-obs-project.md](file:///e:/worktree/1101/jiuwen-dependency-upgrade-1119/docs/agents/src/06-obs-project.md#L21-L29)）和大量跨栈验收脚本，建议**先做“构建自包含 + 部署拓扑彻底拆分”（立即可满足独立部署），再做“目录归位 / 按需分仓”**：

#### 第 1 步：切断反向依赖，让 `observability/` 100% 构建自包含（改动极小、收益立竿见影）
- **权威契约归位**：将 [metric-catalog-v1.yaml](file:///e:/worktree/1101/jiuwen-dependency-upgrade-1119/src/main/resources/observability/metric-catalog-v1.yaml)（及平台侧规则配置）主本迁入 `observability/backend/src/main/resources/observability/`，删掉 [observability/backend/pom.xml](file:///e:/worktree/1101/jiuwen-dependency-upgrade-1119/observability/backend/pom.xml#L116-L121) 里的 `../../src/main/resources` 引用。若 Spring AI 侧单测仍需读取该 YAML，改为构建同步或测试资源引用（方向反过来：**业务向平台对齐，平台绝不反向引用业务 Demo**）。
- **脚本收拢**：把 `IngestLaunchPreflight.ps1`、`IngestStopDecision.ps1` 等平台侧启停支撑模块收进 `observability/scripts/`，使整个 `observability/` 目录拷到任何地方都能独立 `mvnw package`、`npm run build` 和本地起栈。

#### 第 2 步：将部署体系拆分为 2 套完全独立的部署包（支持同机或异机部署）
将现有 `scripts/deploy/kylin-arm64` 拆成**两套独立生命周期的部署包**（各自独立安装目录、独立 env、独立 systemd 控制器、独立 Nginx `conf.d` 文件）：

| 部署单元 | 独立部署目录建议 | 包含组件 | 对外 / 跨栈契约 |
|---|---|---|---|
| **1. 可观测平台包**（`deploy/observability`） | `/opt/observability` | `obs-backend` (`9090/9092`)、`obs-ui`（支持 `/` 根路径或 `/obs/`）、`otelcol` (`4317/4318`)、`prometheus` (`9091`)、独立 `obs.conf` | **不依赖任何银行 JAR、SQLite 或大模型 Key**。仅暴露 Web UI + OTLP 接收口 (`4317/4318`) + 受 `OBS_INGEST_TOKEN` / 来源白名单保护的事件上报口 (`/api/v1/business-events`, `/obs-api/*`) |
| **2. 手机银行 Demo 包**（`deploy/demo-mobile-bank`） | `/opt/mobile-bank-demo` | `spring-bank`、`jiuwen-bank`、`ui-spring`、`ui-jiuwen`、`portal`、SQLite 账户库、独立 `bank-demo.conf` | 通过环境变量 `OBS_BACKEND_URL`（如 `http://<观测机IP>:9090`）和 `OTEL_EXPORTER_OTLP_ENDPOINT`（如 `http://<观测机IP>:4318`）指向远端或本机可观测平台；即使观测平台没起，银行对话功能也可独立运行 |

> **补充细节**：目前 `jiuwen-bank` 通过 `BANK_SHARED_RAG_TOKEN` 依赖 `spring-bank` 的共享产品知识 RAG，并共用 `demo-customer.sqlite`。这属于**手机银行 Demo 内部**的耦合，完全不影响可观测平台独立部署。

#### 第 3 步：工程目录归位（Monorepo 清晰分层，或后续一键拆为双 Git 仓）
把根目录下散落的 Spring AI 手机银行代码下沉到 `demo/`，与现有 `demo/mobile-bank-jiuwen-java`、`demo/credit-mall-dify` 平级，形成干净的三层结构：

```text
仓库根/
├── observability/                 # 【可独立交付/拆仓】可观测平台（backend + frontend + collector + prometheus + 独立 deploy）
├── adapters/                      # 【通用采集层】跨框架采集 SDK / Exporter（langchain-py, dify-db-exporter 等）
├── demo/                          # 【业务参考载体层，全部可选部署】
│   ├── mobile-bank-spring-ai/     #   原根目录 Spring AI 手机银行后端 + memory-starter
│   ├── mobile-bank-jiuwen-java/   #   OpenJiuwen 手机银行后端
│   ├── mobile-bank-ui/            #   手机银行统一前端（原 D:\GitHub\mobile-ai-bank-ui）
│   ├── credit-mall-dify/          #   积分商城 Dify 载体
│   └── credit-mall-langchain/     #   积分商城 LangChain 载体
├── docs/ & test/                  # 设计文档与跨栈 E2E 验收套件
```
*注：完成第 1、2 步后，如果你希望团队权限隔离或单独对外交付平台代码，随时可以把 `observability/`（含 `adapters/`）拆成独立的 `ai-observability-platform` Git 仓库；若仍是同一团队维护并跑端到端验收，保留上述干净的同仓分层维护成本最低。*

---

### 三、 `D:\GitHub\mobile-ai-bank-ui` 是否需要和手机银行后端合并？

**结论：建议合并进“手机银行 Demo 仓库/目录体系”中，但不要塞进某一个 Java 后端的 `src/main/resources/static` 里。**

具体原因与做法如下：

1. **为什么要合并到同一仓库？**
   - 从 [D:\GitHub\mobile-ai-bank-ui\README.md](file:///D:/GitHub/mobile-ai-bank-ui/README.md) 和 [vite.config.ts](file:///D:/GitHub/mobile-ai-bank-ui/vite.config.ts#L14-L49) 可以看到，它既是两套银行后端的壳，又内嵌了发往 `/obs-api` 的业务埋点逻辑（`src/lib/track.ts`）。
   - 目前打包脚本 [build-and-push-kylin.ps1](file:///e:/worktree/1101/jiuwen-dependency-upgrade-1119/scripts/deploy/kylin-arm64/build-and-push-kylin.ps1#L43) 直接硬编码了本机路径 `'D:/GitHub/mobile-ai-bank-ui'`。前后端分处两个仓库导致：换机器无法一键构建、SSE 卡片协议或埋点字段变更时无法在同一 Commit 原子提交和做版本冻结（违背 [06-obs-project.md §5.3](file:///e:/worktree/1101/jiuwen-dependency-upgrade-1119/docs/agents/src/06-obs-project.md#L110) 整链冻结原则）。

2. **为什么不能直接打进 Spring Boot 的 `static/`（JAR 包内）？**
   - 这份前端是 **“一份源码、服务两套后端”**：构建时分别用 `VITE_BASE=/spring/` 和 `VITE_BASE=/jiuwen/` 产出两套静态目录，分别对接 Spring AI (`8080`/`18085`) 和 OpenJiuwen (`18300~18302`/`18090`)。如果塞进 Spring AI 的 JAR 包里，单独跑 Jiuwen 时就没有前端可用了，而且改一行前端样式都要重打百兆 Fat JAR 并重启后端 JVM。

3. **最佳实践落点**：
   - 将 `D:\GitHub\mobile-ai-bank-ui` 迁入 `demo/mobile-bank-ui/`（若拆成独立的手机银行 Demo 仓，则作为该仓下的 `frontend/` 目录，与 `backend-spring-ai/`、`backend-jiuwen/` 并列，和现在 `observability/frontend` + `observability/backend` 的组织方式完全一致）。
   - 开发态保持 `vite` 独立启动代理；部署态继续构建为纯静态 `dist`，由手机银行侧的 Nginx 托管并支持零停机热更新。

---

### 下一步对齐建议

如果你准备启动这次整改，我们可以按风险从低到高分阶段实施，请确认你的偏好：
1. **你的目标仓库形态**：倾向于 **同仓清晰分层（Monorepo，`observability/` 与 `demo/` 彻底解耦但留在一个 Git 仓）**，还是最终要拆成 **两个独立的 Git 仓库（可观测平台仓 + 手机银行 Demo 仓）**？
2. **实施优先级**：是否先从 **阶段一（不动业务根目录大搬家，先把 `observability/` 改成构建自包含 + 新增独立的 `obs-only` 部署脚本，立刻实现可观测前后台单独部署）** 开始实施？