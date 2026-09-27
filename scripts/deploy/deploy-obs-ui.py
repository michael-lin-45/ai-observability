# -*- coding: utf-8 -*-
"""部署观测前端产物到云端 /opt/bank/obs-ui（从 tmp/debug/ 提升，0915）。

用法：
  python scripts/deploy/deploy-obs-ui.py                # 只部署前端（安全默认）
  python scripts/deploy/deploy-obs-ui.py --with-nginx   # 同时下发 nginx 配置（须显式确认）

★ 为什么默认不再碰 nginx（0915 教训）：
  观测站路由方案（同源路径前缀 /obs/  还是  独立子域名）属于**方案选型**，
  会随备案与网络环境变化而调整 —— 部署脚本若默认覆盖 nginx，就会把线上定稿悄悄冲掉。
  0915 已实际发生：域名方案在腾讯云被「未备案」拦截（302 → dnspod webblock，最终 566
  AccessDeny），定稿回退为路径前缀版；此时脚本再跑一次就会把定稿改回不可用的域名版。
  故 nginx 只在显式 --with-nginx 时下发，且带 nginx -t 失败自动回滚。

★ 构建产物 base 必须与 nginx 匹配：
  路径前缀部署 → cd observability/frontend && VITE_BASE=/obs/ node node_modules/vite/bin/vite.js build
  独立域名/端口 → 默认 base=/
  二者不一致的症状是「页面外壳在、样式脚本全 404 / 内容空白」。

★ 路径约定（0915 提升时改造）：
  本脚本原先位于被 gitignore 的 tmp/ 且写死 `D:\\GitHub\\...` 绝对路径，
  换机器即失效。现在全部相对**仓库根**解析，nginx 模板随脚本一起放在 scripts/deploy/nginx/。
  运行期产物（tar 包、日志）仍落在 tmp/deploy/（属构建垃圾，不入库）。
"""
import os
import subprocess
import sys
import tarfile

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.dirname(os.path.dirname(HERE))
sys.path.insert(0, HERE)
from srv import SSH, SCP, OPTS, HOST  # noqa: E402

DIST = os.path.join(REPO, "observability", "frontend", "dist")
NGINX_DIR = os.path.join(HERE, "nginx")
CONF = os.path.join(NGINX_DIR, "bank-demo.nginx.conf")
API_CONF = os.path.join(NGINX_DIR, "bank-demo-api.conf")
HTTP_CONF = os.path.join(NGINX_DIR, "bank-demo-http.conf")
OUT = os.path.join(REPO, "tmp", "deploy")
TGZ = os.path.join(OUT, "obs-ui-dist.tar.gz")
LOG = os.path.join(OUT, "deploy-obs-ui.txt")

WITH_NGINX = "--with-nginx" in sys.argv

os.makedirs(OUT, exist_ok=True)
f = open(LOG, "w", encoding="utf-8")


def w(*a):
    s = " ".join(str(x) for x in a)
    print(s)
    f.write(s + "\n")
    f.flush()


def die(msg):
    w("[FATAL] " + msg)
    f.close()
    sys.exit(1)


# ── 0) 前置校验：产物存在性 + base 与部署方案是否匹配 ──
index_html = os.path.join(DIST, "index.html")
if not os.path.exists(index_html):
    die("找不到构建产物 %s ⇒ 先 cd observability/frontend && "
        "VITE_BASE=/obs/ node node_modules/vite/bin/vite.js build" % index_html)

idx = open(index_html, encoding="utf-8").read()
entry = ""
for token in idx.split('"'):
    if token.startswith("/") and token.endswith(".js") and "assets" in token:
        entry = token
        break
has_prefix = "/obs/assets/" in idx
w("[0] 产物入口 = %s" % (entry or "(未找到)"))
if WITH_NGINX:
    if not os.path.exists(CONF) or not os.path.exists(API_CONF) or not os.path.exists(HTTP_CONF):
        die("缺少 nginx 模板：%s / %s / %s" % (CONF, API_CONF, HTTP_CONF))
    conf_text = open(CONF, encoding="utf-8").read()
    w("    nginx 模板 = %s" % ("路径前缀 /obs/" if "location /obs/" in conf_text else "(需人工核对)"))
if not has_prefix:
    w("    !! 警告：产物 base=/（根路径），而线上 nginx 是 /obs/ 前缀 ⇒ 资源会 404。")
    w("    !! 请用 VITE_BASE=/obs/ 重新构建后再发。")
else:
    w("    base=/obs/ ✓ 与路径前缀部署匹配")

# ── 1) 打包 ──
if os.path.exists(TGZ):
    os.remove(TGZ)
with tarfile.open(TGZ, "w:gz") as tf:
    for name in sorted(os.listdir(DIST)):
        tf.add(os.path.join(DIST, name), arcname=name)
w("[1] packed %.2f MB" % (os.path.getsize(TGZ) / 1048576))

# ── 2) 上传 ──
uploads = [(TGZ, "/tmp/obs-ui-dist.tar.gz")]
if WITH_NGINX:
    uploads += [(CONF, "/tmp/bank-demo.nginx.conf"),
                (API_CONF, "/tmp/bank-demo-api.conf"),
                (HTTP_CONF, "/tmp/bank-demo-http.conf")]
for local, remote in uploads:
    r = subprocess.run([SCP, "-q"] + OPTS + [local, "%s:%s" % (HOST, remote)],
                       capture_output=True, text=True, encoding="utf-8",
                       errors="replace", timeout=900,
                       env={**os.environ, "MSYS_NO_PATHCONV": "1"})
    w("[2] scp %-30s rc=%d %s" % (os.path.basename(local), r.returncode, (r.stderr or "")[:200]))
    if r.returncode != 0:
        die("上传失败：%s" % os.path.basename(local))

# ── 3) 远端部署 ──
steps = [
    "set -e",
    "rm -rf /opt/bank/obs-ui.bak",
    "[ -d /opt/bank/obs-ui ] && mv /opt/bank/obs-ui /opt/bank/obs-ui.bak || true",
    "mkdir -p /opt/bank/obs-ui",
    "tar xzf /tmp/obs-ui-dist.tar.gz -C /opt/bank/obs-ui",
    "chown -R root:root /opt/bank/obs-ui",
    "ls -l /opt/bank/obs-ui | head",
    "echo OBS_UI_DEPLOY_OK",
]

if WITH_NGINX:
    steps += [
        "mkdir -p /etc/nginx/snippets",
        "mkdir -p /etc/nginx/conf.d",
        "rm -f /tmp/bank-demo.nginx.bak /tmp/bank-demo-api.bak /tmp/bank-demo-http.bak",
        "if [ -e /etc/nginx/sites-available/bank-demo ]; then cp -p /etc/nginx/sites-available/bank-demo /tmp/bank-demo.nginx.bak; fi",
        "if [ -e /etc/nginx/snippets/bank-demo-api.conf ]; then cp -p /etc/nginx/snippets/bank-demo-api.conf /tmp/bank-demo-api.bak; fi",
        "if [ -e /etc/nginx/conf.d/bank-demo-http.conf ]; then cp -p /etc/nginx/conf.d/bank-demo-http.conf /tmp/bank-demo-http.bak; fi",
        "install -m 644 -o root -g root /tmp/bank-demo-api.conf /etc/nginx/snippets/bank-demo-api.conf",
        "install -m 644 -o root -g root /tmp/bank-demo-http.conf /etc/nginx/conf.d/bank-demo-http.conf",
        "install -m 644 -o root -g root /tmp/bank-demo.nginx.conf /etc/nginx/sites-available/bank-demo",
        "if nginx -t 2>&1; then systemctl reload nginx; echo NGINX_RELOAD_OK; "
        "else "
        "if [ -e /tmp/bank-demo.nginx.bak ]; then cp -p /tmp/bank-demo.nginx.bak /etc/nginx/sites-available/bank-demo; else rm -f /etc/nginx/sites-available/bank-demo; fi; "
        "if [ -e /tmp/bank-demo-api.bak ]; then cp -p /tmp/bank-demo-api.bak /etc/nginx/snippets/bank-demo-api.conf; else rm -f /etc/nginx/snippets/bank-demo-api.conf; fi; "
        "if [ -e /tmp/bank-demo-http.bak ]; then cp -p /tmp/bank-demo-http.bak /etc/nginx/conf.d/bank-demo-http.conf; else rm -f /etc/nginx/conf.d/bank-demo-http.conf; fi; "
        "echo NGINX_TEST_FAILED_ROLLED_BACK; exit 1; fi",
    ]

remote = "sudo -n bash -c '" + "; ".join(steps) + "'"
r = subprocess.run([SSH] + OPTS + [HOST, remote], capture_output=True, text=True,
                   encoding="utf-8", errors="replace", timeout=600)
w("[3] remote rc=%d  (nginx: %s)" % (r.returncode, "下发" if WITH_NGINX else "保持不动"))
w(r.stdout or "")
if r.stderr:
    w("[stderr] " + r.stderr[:800])
w("日志：%s" % LOG)
f.close()
