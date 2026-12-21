# Dify 载体 · Lighthouse 上机手册

目标机：**腾讯云 Lighthouse，4C4G，40GB SSD，3Mbps，Ubuntu**（实例 `lhins-jztvn146` / `legacy-demo-b.invalid`）。

## 0. 这台机器的判定

| 资源 | 判定 |
|---|---|
| 4 核 | 富余，不是瓶颈 |
| **4GB 内存** | ⚠️ **唯一瓶颈**。走「路径 A（精简栈）」可行，**必须配 swap** |
| 40GB SSD | 够用（镜像+数据约 8-12GB），但要配**日志轮转**防撑爆 |
| 3Mbps | ⚠️ **第二瓶颈**：三个镜像合计 **4.62GB**（api 单镜像就 **4.08GB**）⇒ 公网直拉**约 3.5 小时**。走腾讯云内网镜像源可显著加速（**2026-10-05 实测 25ms 响应、不计流量**） |

**结论：走路径 A**——只跑 `db + redis + api + worker`，不上向量库、不上 Web 控制台常驻。导出器在本地跑，经 **SSH 隧道**连 PG。这条路径不需要 Collector，也不需要控制台，正好契合"Dify 指标真源 = DB 投影"的设计。

> 省内存关键：**不装向量库**。此时 `chatflow.yml` 里的 `knowledge-retrieval` 节点会失败——D1 阶段用不到它，先把它从 DSL 里去掉或换成一个 `code` 节点即可。

### ⚠️ 如果这台机器上已经跑着别的服务

`bootstrap.sh` 会**自动探测**并按【共享主机】模式收紧危险步骤：跳过 `ufw` 启用、跳过 `swappiness` 持久化、不覆盖已存在的 `/etc/docker/daemon.json`、有容器在跑时不 `restart docker`。

**绝对不要用 `ENABLE_UFW=1` 强行打开 ufw** —— 如果该机 ufw 原本是 inactive（靠云控制台防火墙管控），一旦 enable 且只放行 SSH，上面那些监听 80/443 的服务会**立刻失去公网访问**。本仓在 2026-10-05 就差点踩到这一脚（目标机上 nginx 占着 80）。

---

## 1. 安全前置（公网机器，先做再加东西）

Lighthouse 开出来的机器默认就带公网 IP。上任何服务之前：

```bash
# a) 用密钥登录，禁掉密码登录
sudo sed -i 's/^#\?PasswordAuthentication.*/PasswordAuthentication no/' /etc/ssh/sshd_config
sudo systemctl reload ssh

# b) 确认你自己的 key 已能登录后，再执行 a)（别把自己锁在外面）
```

**本方案的端口纪律**：全程**只放行 SSH**。PG / API / 控制台一律不开公网：

- 导出器连数据库 → 走 SSH 隧道（见 §5），不暴露 5433；
- 要建应用、取 API Key → 临时用 `CONSOLE_ALLOW_IP` 放行你自己的出口 IP，用完撤掉。

腾讯云 Lighthouse 的**防火墙是独立的**（不是 CVM 安全组），在控制台或 `bootstrap.sh` 里配。

---

## 2. 一键准备

```bash
cd <仓库根>
sudo bash scripts/dify-lighthouse/bootstrap.sh
```

做这几件事（幂等，可重跑）：

0. **共享主机体检** —— 探测同机既有服务（80/443 占用、运行中容器、非本栈 systemd 服务），命中即自动收紧危险步骤
1. 建 **swap** + `vm.swappiness=10`（共享主机上跳过持久化）
2. 装 Docker / Compose
3. 配**内网镜像源** `mirror.ccs.tencentyun.com` + Docker 日志轮转（`max-size=50m`）；已存在 `daemon.json` 时**不覆盖**
4. **ufw 只放 SSH**（共享主机上默认跳过，原因见上节警告）
5. 生成随机密钥的 `.env`，起 `db + redis`

想临时开控制台：

```bash
sudo CONSOLE_ALLOW_IP=<你的出口IP> bash scripts/dify-lighthouse/bootstrap.sh
```

---

## 3. D1：拿四表真实结构（本阶段最高价值的一步）

```bash
bash scripts/dify-lighthouse/dump-schema.sh
```

**它自己会把表建出来**，不需要你先手工起 api：脚本先探测四表，缺了就用**一次性 `MODE=migration` 容器**跑 alembic（entrypoint 跑完 `exit 0`，不常驻、不占内存），再输出逐列清单 + `\d+` 详情 + 每表列数 + 只读账号权限实测。

> ★ 为什么非得这样：1.17.x 的 `/entrypoint.sh` 只在 **`MIGRATION_ENABLED == "true"`** 时才跑 `flask upgrade-db`。漏设该变量时容器照样起、日志照样干净，但**迁移被静默跳过、四张表永远不存在**（2026-10-05 实测：public 表数 0、`alembic_version` 缺失）。compose 已设好该变量，脚本负责用它。

首次运行若要拉 api 镜像（约 4.08GB）会比较久。脚本幂等，可反复跑。

拿到列清单后回填 `adapters/dify-db-exporter/dify_obs_exporter/schema_check.py`，把 `PROVISIONAL` 改为 `False`，然后：

```bash
cd adapters/dify-db-exporter && python -m unittest discover -s tests
```

---

## 4. 只读账号（导出器专用）

`initdb/10-readonly.sql` **只在 PG 数据卷首次初始化时执行**。如果 `db` 已经起过一次，initdb 不会再跑，需要手工补：

```bash
docker compose --env-file demo/credit-mall-dify/.env \
  -f demo/credit-mall-dify/docker-compose.dify.yml exec -T db \
  psql -U dify -d dify <<'SQL'
CREATE ROLE dify_readonly LOGIN PASSWORD NULL;
ALTER ROLE dify_readonly SET default_transaction_read_only = on;
GRANT CONNECT ON DATABASE dify TO dify_readonly;
GRANT USAGE ON SCHEMA public TO dify_readonly;
GRANT SELECT ON ALL TABLES IN SCHEMA public TO dify_readonly;
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT SELECT ON TABLES TO dify_readonly;
SQL
```

使用密码连接导出器前，在应用仓的 Dify 目录执行 `docker compose --env-file .env -f docker-compose.dify.yml exec db psql -U dify -d dify`，再交互执行 `\password dify_readonly` 设置独立口令。已有角色的实例只做必要的密码配置，勿重复建角色。

验证它真的写不进去：

```bash
... exec -T db psql -U dify_readonly -d dify -c "CREATE TABLE t(i int);"
# 期望：ERROR: cannot execute CREATE TABLE in a read-only transaction
```

---

## 5. 本地导出器连数据：用 SSH 隧道，别开端口

compose 把 PG 发布在**宿主机回环** `127.0.0.1:5433`。注意隧道目标端口是 **5433**（宿主端口），不是 5432（容器端口）：

```bash
# 在你本机
ssh -N -L 5433:127.0.0.1:5433 ubuntu@legacy-demo-b.invalid
```

另开一个终端：

```bash
cd adapters/dify-db-exporter
DIFY_PG_DSN="postgresql://dify_readonly:<密码>@127.0.0.1:5433/dify" \
BANK_DFY_SESSION_SINK_URL="http://127.0.0.1:9090" \
BANK_DFY_SESSION_SINK_TOKEN="<token>" \
python -m unittest discover -s tests      # 先确认纯逻辑
```

隧道的好处：**不开 5433、不怕家里 IP 变动、不用配防火墙白名单**。

---

## 6. 资源账（心里有数）

compose 已经把每个服务的内存上限定死了（4GB 机器上，防单个容器失控吃光内存后
OOM killer 去杀 `db`）。预算如下，全部可在 `.env` 里用环境变量覆盖：

| 服务 | 内存上限 | 实测常驻（2026-10-05） | 覆盖变量 |
|---|---|---|---|
| api | 1600 MB | 一次性迁移容器峰值约 400 MB（跑完即退） | `DIFY_API_MEM` |
| worker | 1200 MB | 路径 A 可不常驻 | `DIFY_WORKER_MEM` |
| db | 512 MB（`shared_buffers=128MB`） | **35 MB** | `DIFY_DB_MEM` |
| redis | 256 MB（`maxmemory=200mb`，LRU 淘汰） | **3 MB** | `DIFY_REDIS_MEM` |
| web（不常驻） | 512 MB | — | `DIFY_WEB_MEM` |

**关键加固：`SERVER_WORKER_AMOUNT=1` / `CELERY_WORKER_AMOUNT=1`。** Dify 默认按 CPU
数开进程，这台机器 4 核会开出 4×gunicorn + 4×celery 子进程，那是必爆的。单实例
demo 不需要并发，已钉为 1。

| 项 | 量 |
|---|---|
| 常驻内存（路径 A） | 上限之和 **4.0 GB** 是保护值；**实测容器实占远低于此**（见上表：db 35 MB + redis 3 MB） |
| 镜像传输（**实测**：api 4.08GB + pg 417MB + redis 41.7MB） | **约 4.62 GB** |
| 磁盘实占（镜像 + 容器层 + 卷） | **约 4.7 GB**（实测磁盘用量 14G → 19G） |
| 3Mbps 公网直拉耗时 | **约 3.5 小时**（4.62GB @ 3Mbps）；走内网镜像源实测快得多 |
| 走内网镜像源 | 更快，且**不计公网流量包**（实测 25ms 响应） |
| 流量包占用 | 4.6GB / 300GB ≈ **1.5%**，流量不是问题，**速度才是** |

> 若再加上向量库/插件守护/沙箱，内存要多 1.5GB 左右，4GB 会顶到 swap 抖动——**这就是路径 A 不装它们的原因**。

---

## 7. 常见坑

| 症状 | 原因 / 处置 |
|---|---|
| `docker pull` 卡住或超时 | 国内直连 Docker Hub 常不通；确认 `/etc/docker/daemon.json` 镜像源已生效并 `systemctl restart docker` |
| 容器起来了但内存告警 / 卡死 | swap 没生效；`swapon --show` 确认 |
| 某容器反复重启，`dmesg` 见 `Out of memory` | 撞到 `mem_limit`；调大对应变量（如 `DIFY_API_MEM=2200m`）后 `up -d` |
| `dump-schema.sh` 提示"缺 psql/命令找不到" | api 尚未启动过（表没建）；按 §3 的顺序先起 `api` |
| 磁盘满 | Docker 日志没轮转；`docker system prune -af`（会清无容器引用的镜像） |
| `dump-schema.sh` 说四表缺失 | `api` 还没跑完 alembic 迁移，或应用还没创建 |
| 只读账号不存在 | 数据卷已初始化过，initdb 未重跑 ⇒ 按 §4 手工补 |
| 隧道连不上 | 目标端口写成了 5432；应为宿主发布端口 **5433** |
| 控制台页面白屏 | 远程访问时 `CONSOLE_API_URL`/`APP_API_URL` 必须填公网地址，不能是 `127.0.0.1` |

---

## 8. 合规边界（硬约束）

这是银行可观测项目的载体，放公网必须保持**纯 Demo**：

- 只用 `probe-test-token-not-a-real-credential` 这类**假凭据**；不得放真实客户数据、真实接口地址、真实凭据；
- **不得**回连行内生产网；
- 产出的数据**不得**汇入生产平台；
- 它只是**沙箱验证环境**，不构成 `54` 里任何"迁出"动作，G-SEC / G-SCAN / G-LICENSE 三门不受影响。

用完建议 `docker compose down`（保留数据）或直接释放实例。
