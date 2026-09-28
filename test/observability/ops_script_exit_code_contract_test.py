"""启停脚本退出码契约测试（G-4 / AUTH-CFG-007）。

``restart-all.sh`` 与 ``obs-jar-swap.sh`` 是云端 systemd 脚本，本机没有那 6 个单元，
所以此前它们的"退出码是否可信"只能靠人读代码得出 —— 而 AUTH-CFG-007 的判据恰恰是
**不出现假 READY**：一个总是返回 0 的体检脚本比没有脚本更危险。

这里跑的是**仓库里的真脚本本体**，只把环境缺的外部命令（``systemctl`` / ``curl`` /
``sleep``）放进 PATH 前面的桩目录里 —— 不复制脚本、不改路径常量，因此测的就是上线要跑的那份。
``sleep`` 打桩是为了让"UP 后 20s 二次确认"这类逻辑在秒级内跑完，测的是判据不是墙钟。

未覆盖：``obs-jar-swap.sh`` 的换 jar 成功路径（要写 ``/opt/bank/obs/``，本机不存在该目录），
仍按 §9A 留在云端复验；本套件只固化它"前置不过就不许动线上"这一段。

用法::

    python test/observability/ops_script_exit_code_contract_test.py

没有 bash 时整套 skip 并报 BLOCKED_ENV。
"""

import os
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[2]
RESTART = REPO_ROOT / 'scripts' / 'deploy' / 'restart-all.sh'
SWAP = REPO_ROOT / 'scripts' / 'deploy' / 'obs-jar-swap.sh'
UNITS = ['redis-server', 'otelcol', 'prometheus', 'nginx', 'obs-backend', 'bank-app']

BASH = next((p for p in (shutil.which('bash'), r'C:\Program Files\Git\bin\bash.exe')
             if p and Path(p).exists()), '')

SYSTEMCTL_STUB = r'''#!/usr/bin/env bash
echo "systemctl $*" >> "$OPS_STUB_DIR/calls"
case "$1" in
  is-active)
    f="$OPS_STUB_DIR/active-$2"
    [ -f "$f" ] && cat "$f" || echo inactive
    ;;
  show)
    # systemctl show <unit> -p <PROP> --value
    prop="$4"
    f="$OPS_STUB_DIR/$2-$prop"
    [ -f "$f" ] && cat "$f" || echo ""
    ;;
  restart) exit "${OPS_RESTART_RC:-0}" ;;
  *) exit 0 ;;
esac
'''

CURL_STUB = r'''#!/usr/bin/env bash
# 认 -o /dev/null -w '%{http_code}' 形态（report 用），否则回健康体（wait_up 用）
want_code=0
url=""
while [ $# -gt 0 ]; do
  case "$1" in
    -o) if [ "$2" = "/dev/null" ]; then want_code=1; fi; shift 2 ;;
    -w) want_code=1; shift 2 ;;
    -m) shift 2 ;;
    -s) shift ;;
    http*) url="$1"; shift ;;
    *) shift ;;
  esac
done
port=9092
case "$url" in *8080*) port=9090 ;; esac
f="$OPS_STUB_DIR/seq-$port"
line="DOWN"
if [ -f "$f" ]; then
  # 纯内置指令读序列：桩每次被 spawn 已经够贵，不要再在里面 head/tail/grep
  mapfile -t seq < "$f"
  line="${seq[0]}"
  line="${line%$'\r'}"
  if [ "${#seq[@]}" -gt 1 ]; then
    printf '%s\n' "${seq[@]:1}" > "$f"
  fi
fi
if [ "$want_code" = 1 ]; then
  [ "$line" = UP ] && echo 200 || echo 503
else
  [ "$line" = UP ] && echo '{"status":"UP"}' || echo '{"status":"DOWN"}'
fi
'''

SLEEP_STUB = '#!/usr/bin/env bash\nexit 0\n'


class OpsScriptExitCodeTest(unittest.TestCase):

    def setUp(self):
        if not BASH:
            self.skipTest('BLOCKED_ENV: 本机没有 bash，无法执行部署 shell 脚本')
        self.root = Path(tempfile.mkdtemp(prefix='ops-exit-'))
        self.addCleanup(shutil.rmtree, self.root, True)
        bindir = self.root / 'bin'
        bindir.mkdir()
        self.stub = self.root / 'stub'
        self.stub.mkdir()
        for name, body in (('systemctl', SYSTEMCTL_STUB), ('curl', CURL_STUB),
                           ('sleep', SLEEP_STUB)):
            script = bindir / name
            script.write_text(body, encoding='utf-8', newline='\n')
            script.chmod(0o755)
        self.calls = self.root / 'stub' / 'calls'
        # 就绪窗口压到秒级只为跑完超时分支；云端不设这两个变量，走脚本内默认 120s/20s。
        self.env = dict(os.environ, PATH=f"{bindir}{os.pathsep}{os.environ['PATH']}",
                        OPS_STUB_DIR=str(self.stub),
                        OBS_READY_TIMEOUT_SECONDS='6',
                        OBS_READY_CONFIRM_SECONDS='0')

    def put(self, name: str, value: str):
        """桩数据一律写 LF：Windows 文本模式会补 \\r，`[ "$x" = UP ]` 就会静默不成立。"""
        (self.stub / name).write_bytes((value + '\n').encode('utf-8'))

    def set_all(self, prop: str, value: str):
        for unit in UNITS:
            self.put(f'{unit}-{prop}', value)

    def sequence(self, port: int, states: list[str]):
        self.put(f'seq-{port}', '\n'.join(states))

    def healthy(self):
        for unit in UNITS:
            self.put(f'active-{unit}', 'active')
        self.set_all('NRestarts', '0')
        self.set_all('ExecMainStartTimestamp', 'Mon 2026-09-28 09:00:00 CST')
        self.sequence(9092, ['UP'])
        self.sequence(9090, ['UP'])

    def run_script(self, script: Path, *args: str):
        return subprocess.run([BASH, str(script), *args], capture_output=True,
                              text=True, encoding='utf-8', errors='replace',
                              env=self.env, cwd=str(self.root), timeout=120)

    def recorded(self) -> str:
        return self.calls.read_text(encoding='utf-8') if self.calls.exists() else ''

    # ---- restart-all.sh -------------------------------------------------
    def test_both_scripts_parse(self):
        for script in (RESTART, SWAP):
            with self.subTest(script=script.name):
                done = subprocess.run([BASH, '-n', str(script)], capture_output=True, text=True)
                self.assertEqual(done.returncode, 0, done.stderr)

    def test_verify_mode_exits_zero_when_everything_is_up_and_restarts_nothing(self):
        self.healthy()
        done = self.run_script(RESTART, '--verify')
        self.assertEqual(done.returncode, 0, done.stdout + done.stderr)
        self.assertNotIn('systemctl restart', self.recorded(),
                         '--verify 绝不能顺手重启任何东西')

    def test_full_run_restarts_in_dependency_order(self):
        self.healthy()
        done = self.run_script(RESTART)
        self.assertEqual(done.returncode, 0, done.stdout + done.stderr)
        restarts = [line.split()[2] for line in self.recorded().splitlines()
                    if line.startswith('systemctl restart')]
        self.assertEqual(restarts, UNITS, '依赖顺序就是脚本要固化的行为')

    def test_a_crash_loop_after_the_200_window_is_not_reported_as_ready(self):
        """★ 假 READY 判据：先 UP（Spring Boot 崩溃前的 200 窗口），二次确认时 DOWN。"""
        self.healthy()
        self.sequence(9092, ['UP', 'DOWN'])
        done = self.run_script(RESTART, '--verify')
        self.assertNotEqual(done.returncode, 0, '二次确认失败必须非 0 退出')
        self.assertIn('二次确认失败', done.stdout)

    def test_a_service_that_never_comes_up_exits_nonzero(self):
        self.healthy()
        self.sequence(9090, ['DOWN'])
        done = self.run_script(RESTART, '--verify')
        self.assertNotEqual(done.returncode, 0)
        self.assertIn('超时', done.stdout)

    def test_a_nonzero_restart_counter_fails_the_gate(self):
        """脚本注释把"NRestarts 必须为 0"写成判据，但退出码此前并不看它。"""
        self.healthy()
        self.put('obs-backend-NRestarts', '3')
        done = self.run_script(RESTART, '--verify')
        self.assertNotEqual(done.returncode, 0,
                            'Restart=always 会把崩溃循环伪装成 active，必须落到退出码')

    # ---- obs-jar-swap.sh ------------------------------------------------
    def test_jar_swap_refuses_to_touch_the_running_service_without_a_new_jar(self):
        for unit in UNITS:
            self.put(f'active-{unit}', 'active')
        self.set_all('NRestarts', '0')
        done = self.run_script(SWAP)
        self.assertEqual(done.returncode, 2, done.stdout + done.stderr)
        self.assertIn('FAIL_PRECOND', done.stdout)
        self.assertNotIn('systemctl restart', self.recorded(),
                         '前置检查不过就不许停在线服务')


if __name__ == '__main__':
    unittest.main(verbosity=2)
