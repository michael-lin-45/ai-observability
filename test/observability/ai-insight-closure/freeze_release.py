#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
freeze_release.py —— 候选版本 release 冻结（AGENTS §5.1–5.4，H127 审核 §8.2，2026-10-28）。

合同要点：
  - 一个候选版本 = 一个 release ID：真实复制到独立目录（复制不是链接），目标存在即拒绝覆盖。
  - 冻结范围 = 本轮验收（T13 v2 Owned）所需完整运行集合：backend fat jar / bank fat jar /
    otelcol-contrib.exe / opentelemetry-javaagent.jar / collector-isolated.yaml /
    obs-ingest-token.txt / h2-2.3.232.jar（T13 查询工具依赖，一并冻结）。
  - 1029 补（复核 §5 订正，遗留清单#4）：**oracle 工具件入冻结**——T13 入口/判定库/selftest/
    collector 启停器/本脚本自身一并 create-only 复制 + SHA，运行时不再"工具读工作区"。
  - 构建输入/工具链/命令/真实 exit 全记录；构建失败即中止，绝不冻结失败构建的产物。
  - manifest 存 release 目录 + 复制一份到 docs/tests/observability/evidence/<releaseId>/（入库）。
  - manifest 不含 token 明文/口令；只记路径与 SHA256。
  - 记录工作树状态：git HEAD + 未提交修改清单（路径级）——当前树含 H127 安全链未提交修改，
    冻结的是"当前工作树状态"，如实登记，不冒充干净 HEAD 构建。

用法：python test/observability/ai-insight-closure/freeze_release.py
产出：releaseId（打印）+ tmp/test/releases/<releaseId>/ + evidence manifest
之后（1029 订正：必须**从 release 目录运行入口**，判定库/启停器用冻结副本，
      工作区脚本仅作对照，不作为正式执行路径）：
      AIC_RELEASE_DIR=tmp/test/releases/<releaseId> AIC_RELEASE_ID=<releaseId> \
      node tmp/test/releases/<releaseId>/t13-three-way-v2.mjs
"""
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import time

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), '..', '..', '..'))
JAVA_HOME = 'C:/Program Files/Java/jdk-17'
H2_JAR = 'C:/Users/Administrator/.m2/repository/com/h2database/h2/2.3.232/h2-2.3.232.jar'
ARTIFACTS_STATIC = [  # 不需构建、直接入库的运行集合成员（相对 ROOT 或绝对路径）
    ('opentelemetry-javaagent.jar', 'observability/opentelemetry-javaagent.jar'),
    ('otelcol-contrib.exe', 'observability/otelcol-contrib.exe'),
    ('collector-isolated.yaml', 'test/observability/ai-insight-closure/collector-isolated.yaml'),
    ('obs-ingest-token.txt', 'observability/backend/data/obs-ingest-token.txt'),
    ('h2-2.3.232.jar', H2_JAR),
    # 1029 复核订正：oracle 工具件纳入冻结（此前"运行时工具读工作区"是冻结缺口）
    ('t13-three-way-v2.mjs', 'test/observability/ai-insight-closure/t13-three-way-v2.mjs'),
    ('t13v2-lib.mjs', 'test/observability/ai-insight-closure/t13v2-lib.mjs'),
    ('t13v2-lib.selftest.mjs', 'test/observability/ai-insight-closure/t13v2-lib.selftest.mjs'),
    ('col-console-launch.py', 'test/observability/ai-insight-closure/col-console-launch.py'),
    ('col-console-stop.py', 'test/observability/ai-insight-closure/col-console-stop.py'),
    ('freeze_release.py', 'test/observability/ai-insight-closure/freeze_release.py'),
]


def sha256_of(path, chunk=1 << 20):
    h = hashlib.sha256()
    with open(path, 'rb') as f:
        for b in iter(lambda: f.read(chunk), b''):
            h.update(b)
    return h.hexdigest()


def run(cmd, cwd, log_path, env_extra=None):
    env = os.environ.copy()
    env['JAVA_HOME'] = JAVA_HOME
    env.setdefault('MAVEN_OPTS', '-Xmx1g')
    if env_extra:
        env.update(env_extra)
    with open(log_path, 'w', encoding='utf-8', errors='replace') as lf:
        p = subprocess.run(cmd, cwd=cwd, stdout=lf, stderr=subprocess.STDOUT,
                           env=env, timeout=1800)
    return p.returncode


def newest_build_dir(base):
    """base 下 target-* 目录按 mtime 取最新（构建刚完成，mtime 可靠；SHA 以文件为准）。"""
    cands = [os.path.join(base, d) for d in os.listdir(base) if d.startswith('target-')]
    cands = [c for c in cands if os.path.isdir(c)]
    if not cands:
        raise SystemExit(f'FREEZE FAIL 未找到构建目录: {base}')
    return max(cands, key=os.path.getmtime)


def main():
    ts = time.strftime('%Y%m%d-%H%M%S')
    release_id = f'rel-{ts}-t13v2'
    release_dir = os.path.join(ROOT, 'tmp', 'test', 'releases', release_id)
    if os.path.exists(release_dir):   # create-only：拒绝覆盖
        raise SystemExit(f'FREEZE FAIL release 目录已存在（拒绝覆盖）: {release_dir}')
    log_dir = os.path.join(ROOT, 'tmp', 'test')
    os.makedirs(log_dir, exist_ok=True)

    builds = []
    # ---- 1) backend fat jar ----
    backend_log = os.path.join(log_dir, f'freeze-{ts}-backend.log')
    exit_backend = run(['cmd', '/c', 'mvnw.cmd', '-o', '-f', 'observability/backend/pom.xml',
                        'package', '-DskipTests'], ROOT, backend_log)
    builds.append({'artifact': 'observability-backend-0.1.0-SNAPSHOT.jar',
                   'command': 'mvnw.cmd -o -f observability/backend/pom.xml package -DskipTests',
                   'exit': exit_backend, 'log': os.path.relpath(backend_log, ROOT)})
    if exit_backend != 0:
        raise SystemExit(f'FREEZE FAIL backend 构建 exit={exit_backend}（失败构建不冻结）；日志={backend_log}')
    backend_dir = newest_build_dir(os.path.join(ROOT, 'tmp', 'test', 'maven-targets', 'observability-backend'))
    backend_jar = os.path.join(backend_dir, 'observability-backend-0.1.0-SNAPSHOT.jar')
    if not os.path.isfile(backend_jar):
        raise SystemExit(f'FREEZE FAIL 未找到 backend jar: {backend_jar}')
    builds[-1]['buildDir'] = os.path.relpath(backend_dir, ROOT)

    # ---- 2) bank fat jar（root 单模块 mobile-ai-demo）----
    bank_log = os.path.join(log_dir, f'freeze-{ts}-bank.log')
    exit_bank = run(['cmd', '/c', 'mvnw.cmd', '-o', 'package', '-DskipTests'], ROOT, bank_log)
    builds.append({'artifact': 'mobile-ai-demo-0.0.1-SNAPSHOT.jar',
                   'command': 'mvnw.cmd -o package -DskipTests',
                   'exit': exit_bank, 'log': os.path.relpath(bank_log, ROOT)})
    if exit_bank != 0:
        raise SystemExit(f'FREEZE FAIL bank 构建 exit={exit_bank}（失败构建不冻结）；日志={bank_log}')
    bank_dir = newest_build_dir(os.path.join(ROOT, 'tmp', 'test', 'maven-targets', 'root'))
    bank_jar = os.path.join(bank_dir, 'mobile-ai-demo-0.0.1-SNAPSHOT.jar')
    if not os.path.isfile(bank_jar):
        raise SystemExit(f'FREEZE FAIL 未找到 bank jar: {bank_jar}')
    builds[-1]['buildDir'] = os.path.relpath(bank_dir, ROOT)

    # ---- 3) create-only release 目录 + 真实复制 ----
    os.makedirs(release_dir)   # 已存在会抛 FileExistsError（双保险）
    copied = []
    for name, src in [('observability-backend-0.1.0-SNAPSHOT.jar', backend_jar),
                      ('mobile-ai-demo-0.0.1-SNAPSHOT.jar', bank_jar)] + ARTIFACTS_STATIC:
        src_abs = src if os.path.isabs(src) else os.path.join(ROOT, src)
        if not os.path.isfile(src_abs):
            raise SystemExit(f'FREEZE FAIL 缺源制品: {src_abs}')
        dst = os.path.join(release_dir, name)
        shutil.copyfile(src_abs, dst)          # 真实复制（非链接）
        copied.append({'path': name, 'sha256': sha256_of(dst),
                       'sourceSha256': sha256_of(src_abs),
                       'built': name.endswith(('.jar',)) and 'backend' in name or name.startswith('mobile-ai') or None,
                       'bytes': os.path.getsize(dst)})
    for c in copied:
        c.pop('built', None)
    # 复制后源↔副本 SHA 一致性硬校验（复制完整性）
    for c in copied:
        if c['sha256'] != c.pop('sourceSha256'):
            raise SystemExit(f"FREEZE FAIL 复制后 SHA 不一致: {c['path']}")

    # ---- 4) 构建输入与工作树状态（如实登记，不冒充干净 HEAD） ----
    def git(*args):
        return subprocess.run(['git', *args], cwd=ROOT, capture_output=True, text=True,
                              timeout=60).stdout.strip()
    head = git('rev-parse', 'HEAD')
    dirty_raw = git('-c', 'core.quotepath=false', 'status', '--porcelain')
    dirty = [ln[3:] for ln in dirty_raw.splitlines() if ln.strip()]
    toolchain = {
        'java': subprocess.run([os.path.join(JAVA_HOME, 'bin', 'java.exe'), '-version'],
                               capture_output=True, text=True).stderr.splitlines()[0],
        'mavenWrapper': 'mvnw.cmd (offline -o)',
        'skipTests': 'package -DskipTests（构建冻结口径；质量门 Full 另按 H127 §8.5 于稳定版重跑）',
    }

    manifest = {
        'releaseId': release_id,
        'round': 't13v2-owned-c1',
        'generatedAt': time.strftime('%Y-%m-%dT%H:%M:%S%z'),
        'contract': 'AGENTS §5.1-5.4 / H127 审核 §8.2（docs/reviews/observability/AI洞察-H127五轮实施与判定器复核-1028.md）',
        'buildInputs': {
            'gitHead': head,
            'workingTree': {'dirtyCount': len(dirty), 'dirtyPaths': dirty,
                            'note': '冻结自当前工作树（含 H127 安全链未提交修改）；如实登记，不冒充干净 HEAD 构建'},
        },
        'toolchain': toolchain,
        'builds': builds,
        'artifacts': copied,
        'usage': {
            'run': ('AIC_RELEASE_DIR=<release_dir> AIC_RELEASE_ID=<releaseId> '
                    'node <release_dir>/t13-three-way-v2.mjs'
                    '  # 1029 订正：从 release 目录运行入口，判定库/启停器用冻结副本'),
            'releaseDir': os.path.relpath(release_dir, ROOT),
        },
    }
    manifest_path = os.path.join(release_dir, 'release-manifest.json')
    with open(manifest_path, 'w', encoding='utf-8', newline='\n') as f:
        json.dump(manifest, f, ensure_ascii=False, indent=2)

    # ---- 5) manifest 入库副本 + secret 扫描 ----
    ev_dir = os.path.join(ROOT, 'docs', 'tests', 'observability', 'evidence', release_id)
    os.makedirs(ev_dir, exist_ok=True)
    ev_manifest = os.path.join(ev_dir, 'release-manifest.json')
    shutil.copyfile(manifest_path, ev_manifest)
    scan = subprocess.run([sys.executable, os.path.join(ROOT, 'test', 'observability', 'secret_scan.py'), ev_manifest],
                          capture_output=True, text=True, timeout=120)
    print(f"secret_scan exit={scan.returncode} :: {(scan.stdout or scan.stderr).strip()[:200]}")
    if scan.returncode != 0:
        print('WARNING: secret_scan 非零——人工复核 manifest（token 明文绝不能入库）')

    print(f"\nFREEZE OK releaseId={release_id}")
    print(f"releaseDir={release_dir}")
    print(f"manifest(evidence)={ev_manifest}")
    for c in copied:
        print(f"  {c['path']}  sha256={c['sha256'][:16]}  {c['bytes']}B")
    print(f"\n后续运行（从 release 目录运行入口，工具用冻结副本）：\n  AIC_RELEASE_DIR={release_dir} AIC_RELEASE_ID={release_id} \\")
    print(f"  node {release_dir}\\t13-three-way-v2.mjs")


if __name__ == '__main__':
    main()
