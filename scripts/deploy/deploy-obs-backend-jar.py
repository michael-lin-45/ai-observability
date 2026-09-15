# -*- coding: utf-8 -*-
"""只把 observability-backend 的新 jar 换到云端并重启（不重建 bundle、不迁 schema）。

为什么需要它：`/opt/bank/redeploy.sh` 是「整包重建」路径 —— 打 bundle（约 200MB）、
重建 app jar + obs jar、跑 schema 迁移、重启两个服务。当改动只落在
`observability/backend`（且未触及实体）时，这条路径既慢又徒增风险。

本脚本走「热换 jar」：本地 mvn 打包 → scp /tmp → 备份 → install → restart → 强就绪校验
（轮询 UP + 20s 二次确认，失败自动回滚旧 jar，见 scripts/deploy/obs-jar-swap.sh）。

用法：
    python scripts/deploy/deploy-obs-backend-jar.py                # 取 maven-targets 里最新 jar
    python scripts/deploy/deploy-obs-backend-jar.py <jar 路径>
    OBS_DRY_RUN=1 python scripts/deploy/deploy-obs-backend-jar.py  # 只上传+校验，不重启

退出码：0 成功；非 0 见 obs-jar-swap.sh 内的 FAIL_* / ROLLBACK_* 标记。
"""
import os
import re
import sys
import time
import zipfile

REPO = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
sys.path.insert(0, os.path.join(REPO, "scripts", "deploy"))
from srv import ssh, scp_upload  # noqa: E402

REMOTE_JAR = "/tmp/observability-backend-new.jar"
REMOTE_SH = "/tmp/obs-jar-swap.sh"
LOCAL_SH = os.path.join(REPO, "scripts", "deploy", "obs-jar-swap.sh")
MAVEN_OUT = os.path.join(REPO, "tmp", "test", "maven-targets", "observability-backend")


def newest_jar():
    """取 maven 输出根里最新的可执行 jar（mvn 每次落到 target-<时间戳>/）。"""
    hits = []
    for root, _dirs, files in os.walk(MAVEN_OUT):
        for f in files:
            if re.fullmatch(r"observability-backend-.*\.jar", f) and not f.endswith(".original"):
                p = os.path.join(root, f)
                hits.append((os.path.getmtime(p), p))
    if not hits:
        raise SystemExit("找不到 jar；先跑：mvn -o -f observability/backend/pom.xml "
                         "\"-Dmaven.test.skip=true\" clean package")
    hits.sort(reverse=True)
    return hits[0][1]


def assert_jar_has_change(jar, required=("TRACE_WINDOW_FLOOR", "TRACE_COLLECT_CAP_MIN")):
    """★ 部署前把「jar 里真有这次改动」验出来，避免拿旧 jar 覆盖线上（redeploy.sh v3.2 踩过）。

    检查两类标记：
      A. class 常量池（行为改动，如静态分页的 TRACE_WINDOW_FLOOR）
      B. 打进 jar 的 application.yml（配置缺省值改动，如 ai-insights-enabled 缺省 false）
    B 之所以必要：`AtomicBoolean` 这类「运行期开关重启即回落配置」的语义下，
    **缺省值就是重启后的状态** —— 缺省没打进去，换了 jar 也照样「重启又被打开」。
    """
    with zipfile.ZipFile(jar) as z:
        names = [n for n in z.namelist() if n.endswith("TraceQueryService.class")]
        if not names:
            raise SystemExit("jar 内找不到 TraceQueryService.class：%s" % jar)
        blob = z.read(names[0]).decode("latin-1")
        yml = z.read("BOOT-INF/classes/application.yml").decode("utf-8", "replace") \
            if "BOOT-INF/classes/application.yml" in z.namelist() else ""
    missing = [k for k in required if k not in blob]
    if missing:
        raise SystemExit("★ jar 缺少本次改动标记 %s ⇒ 拒绝部署（可能是旧构建）" % missing)
    if "DEFAULT_TRACE_WINDOW_SECONDS" in blob:
        raise SystemExit("★ jar 里旧常量 DEFAULT_TRACE_WINDOW_SECONDS 仍在 ⇒ 拒绝部署")
    print("[ok] jar 已含改动 A（class 常量池）：%s（旧 24h 常量已移除）" % ", ".join(required))

    # ---- B: 配置缺省值 ----
    m = re.search(r"ai-insights-enabled:\s*(\S+)", yml)
    if not m:
        raise SystemExit("★ jar 内 application.yml 找不到 ai-insights-enabled ⇒ 拒绝部署")
    got = m.group(1)
    if got != "${OBS_AI_INSIGHTS_ENABLED:false}":
        raise SystemExit(
            "★ ai-insights-enabled 缺省应为 ${OBS_AI_INSIGHTS_ENABLED:false}，"
            "实为 %r ⇒ 拒绝部署（重启后仍会自动打开）" % got)
    print("[ok] jar 已含改动 B（application.yml）：ai-insights-enabled 缺省 = false")


def run_remote(cmd, sudo=True, timeout=900):
    r = ssh(cmd, sudo=sudo, timeout=timeout)
    out = r.stdout or ""
    sys.stdout.write(out)
    noise = [l for l in (r.stderr or "").splitlines()
             if "Permanently added" not in l and l.strip()]
    if noise:
        print("[stderr] " + "\n".join(noise))
    return r


def main():
    jar = sys.argv[1] if len(sys.argv) > 1 else newest_jar()
    print("[1/5] 本地 jar = %s (%d bytes)" % (jar, os.path.getsize(jar)))
    assert_jar_has_change(jar)

    print("[2/5] 上传 jar -> %s" % REMOTE_JAR)
    r = scp_upload(jar, REMOTE_JAR)
    if r.returncode != 0:
        raise SystemExit("scp jar 失败：%s" % (r.stderr or r.stdout))

    print("[3/5] 上传远端脚本 -> %s" % REMOTE_SH)
    r = scp_upload(LOCAL_SH, REMOTE_SH)
    if r.returncode != 0:
        raise SystemExit("scp 脚本失败：%s" % (r.stderr or r.stdout))

    # 上传后校验字节数，防截断（跨洋 scp 偶发）
    local_size = os.path.getsize(jar)
    r = ssh("stat -c %%s %s" % REMOTE_JAR)
    remote_size = (r.stdout or "").strip()
    if remote_size != str(local_size):
        raise SystemExit("字节数不一致 local=%s remote=%s ⇒ 上传被截断，中止" % (local_size, remote_size))
    print("      字节数一致 = %s" % local_size)

    if os.environ.get("OBS_DRY_RUN"):
        print("[dry-run] 已上传，未重启。手工执行：sudo -n bash -l %s" % REMOTE_SH)
        return 0

    print("[4/5] 执行远端换 jar（含就绪校验，失败自动回滚）")
    t0 = time.time()
    r = run_remote("bash %s" % REMOTE_SH)
    print("      远端耗时 %.1fs, exit=%d" % (time.time() - t0, r.returncode))

    ok = "SWAP_OK" in (r.stdout or "")
    if not ok:
        print("[5/5] ★ 部署未成功：请看上面的 FAIL_* / ROLLBACK_* 标记与日志扫描段")
        return r.returncode or 1

    print("[5/5] 换 jar 成功。请再跑功能验收（分页/上一条下一条）。")
    return 0


if __name__ == "__main__":
    sys.exit(main())
