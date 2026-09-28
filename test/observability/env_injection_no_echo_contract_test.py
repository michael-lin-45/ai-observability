"""秘密注入脚本契约测试（G-3 / AUTH-CFG-008..012、AUTH-ING-005/006）。

被测对象：``scripts/deploy/update-obs-env.sh``。它写的是云端
``/opt/bank/obs/.env``（systemd ``EnvironmentFile=``，明文），里面放的正是
bootstrap 口令、``OBS_INGEST_TOKEN``、运维 Basic 凭据。

返工前的三处泄露都有对应断言：
1. 旧版回显每条 ``KEY=value`` 并 ``cat`` 整个文件 —— 现在任何输出都不许出现值；
2. 秘密走 argv —— 现在名字像秘密的 key 只能 ``--stdin``，命令行传值直接拒绝且不写盘；
3. 文件与备份权限不收紧 —— 现在固定 0600（POSIX 上断言，Windows 记为环境受限）。

用法::

    python test/observability/env_injection_no_echo_contract_test.py

没有可用的 bash（Windows 未装 Git Bash 等）时整套件 skip 并报 BLOCKED_ENV，
不允许因为本机缺解释器就把这些项记成通过。
"""

import os
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[2]
SCRIPT = REPO_ROOT / 'scripts' / 'deploy' / 'update-obs-env.sh'

BASH = next((p for p in (shutil.which('bash'), r'C:\Program Files\Git\bin\bash.exe')
             if p and Path(p).exists()), '')
# POSIX 才有真正的权限位；Windows/MSYS 上 chmod 是模拟的，不据此判通过或失败。
ASSERT_MODE = os.name != 'nt' and sys.platform != 'cygwin'

CANARY_SECRET = 'Sup3rS3cret-Ingest!Token'
CANARY_TOKEN_KEY = 'OBS_INGEST_TOKEN'


class EnvInjectionNoEchoContractTest(unittest.TestCase):

    def setUp(self):
        if not BASH:
            self.skipTest('BLOCKED_ENV: 本机没有 bash，无法执行 shell 注入脚本')
        self.tmp = Path(tempfile.mkdtemp(prefix='obs-env-contract-'))
        self.envf = self.tmp / '.env'
        self.write_env('# 部署时写入，勿入库\nOBS_AI_INSIGHTS_ENABLED=false\n'
                       'OBS_SESSION_COOKIE_SECURE=false\n')
        self.addCleanup(shutil.rmtree, self.tmp, True)

    # ---- harness -------------------------------------------------------
    def write_env(self, text: str) -> None:
        self.envf.write_text(text, encoding='utf-8', newline='\n')

    def run_script(self, *args: str, stdin: str | None = None):
        env = dict(os.environ, OBS_ENV_FILE=str(self.envf))
        return subprocess.run(
            [BASH, str(SCRIPT), *args], input=stdin, capture_output=True,
            text=True, encoding='utf-8', errors='replace', env=env, cwd=str(self.tmp))

    def env_lines(self) -> list[str]:
        return self.envf.read_text(encoding='utf-8').splitlines()

    def value_of(self, key: str) -> str | None:
        for line in self.env_lines():
            if line.startswith(f'{key}='):
                return line.split('=', 1)[1]
        return None

    def assert_no_leak(self, completed) -> None:
        """stdout / stderr 里既不能出现值，也不能留下备份文件的明文片段。"""
        blob = (completed.stdout or '') + (completed.stderr or '')
        self.assertNotIn(CANARY_SECRET, blob, '输出回显了秘密值')
        for line in self.env_lines():
            value = line.split('=', 1)[1] if '=' in line else ''
            if len(value) >= 8:
                self.assertNotIn(value, blob, f'输出回显了 {line.split("=", 1)[0]} 的值')

    def backups(self) -> list[Path]:
        return sorted(self.tmp.glob('.env.bak-*'))

    # ---- 1. 输出不含值 --------------------------------------------------
    def test_setting_a_secret_via_stdin_never_echoes_the_value(self):
        done = self.run_script('--stdin', CANARY_TOKEN_KEY, stdin=CANARY_SECRET)
        self.assertEqual(done.returncode, 0, done.stderr)
        self.assertEqual(self.value_of(CANARY_TOKEN_KEY), CANARY_SECRET)
        self.assert_no_leak(done)
        self.assertIn('本次变更 1 项', done.stdout)

    def test_a_nochange_rerun_reports_zero_and_still_stays_silent(self):
        first = self.run_script('--stdin', CANARY_TOKEN_KEY, stdin=CANARY_SECRET)
        self.assertEqual(first.returncode, 0, first.stderr)
        second = self.run_script('--stdin', CANARY_TOKEN_KEY, stdin=CANARY_SECRET)
        self.assertEqual(second.returncode, 0, second.stderr)
        self.assertIn('本次变更 0 项', second.stdout)
        self.assertEqual(self.env_lines().count(f'{CANARY_TOKEN_KEY}={CANARY_SECRET}'), 1)
        self.assert_no_leak(second)

    def test_ordinary_flag_updates_in_place_without_duplicating(self):
        done = self.run_script('OBS_SESSION_COOKIE_SECURE=true')
        self.assertEqual(done.returncode, 0, done.stderr)
        self.assertEqual(self.value_of('OBS_SESSION_COOKIE_SECURE'), 'true')
        self.assertEqual(sum(1 for l in self.env_lines()
                             if l.startswith('OBS_SESSION_COOKIE_SECURE=')), 1)
        # 注释与其它 key 必须原样保留（原地改写，不是整文件重排）
        self.assertEqual(self.env_lines()[0], '# 部署时写入，勿入库')
        self.assertEqual(self.value_of('OBS_AI_INSIGHTS_ENABLED'), 'false')

    def test_show_keys_and_check_never_print_values(self):
        self.run_script('--stdin', CANARY_TOKEN_KEY, stdin=CANARY_SECRET)
        shown = self.run_script('--show-keys')
        self.assertEqual(shown.returncode, 0, shown.stderr)
        self.assertIn(CANARY_TOKEN_KEY, shown.stdout)
        self.assertNotIn(CANARY_SECRET, shown.stdout)
        listed = [l.strip() for l in shown.stdout.splitlines() if l.strip()]
        self.assertTrue(all('=' not in l and '#' not in l for l in listed[1:]),
                        f'清单只该有变量名：{listed}')

        checked = self.run_script('--check', CANARY_TOKEN_KEY, 'OBS_AI_INSIGHTS_ENABLED')
        self.assertEqual(checked.returncode, 0, checked.stderr)
        self.assertEqual(checked.stdout.count('已设置'), 2)
        self.assertNotIn(CANARY_SECRET, checked.stdout)

    def test_check_reports_empty_and_missing_and_fails_the_gate(self):
        self.write_env('# comment\nOBS_INGEST_TOKEN=\n')
        done = self.run_script('--check', CANARY_TOKEN_KEY, 'OBS_TRUSTED_PROXIES')
        self.assertNotEqual(done.returncode, 0, '缺秘密时门禁必须非 0 退出')
        self.assertIn('值为空', done.stdout)
        self.assertIn('未设置', done.stdout)
        self.assertEqual(done.returncode, 4)

    # ---- 2. 秘密不走 argv ----------------------------------------------
    def test_secret_shaped_key_is_refused_on_the_command_line(self):
        done = self.run_script(f'{CANARY_TOKEN_KEY}={CANARY_SECRET}')
        self.assertNotEqual(done.returncode, 0)
        self.assertIn('--stdin', done.stderr)
        self.assertIsNone(self.value_of(CANARY_TOKEN_KEY), '拒绝时不得写盘')
        self.assertNotIn(CANARY_SECRET, done.stderr, '报错信息也不得回显值')
        self.assertEqual(self.backups(), [], '拒绝发生在写文件之前，不该留下备份')

    def test_password_and_admin_credential_keys_are_also_refused(self):
        for key in ('OBS_ADMIN_PASSWORD', 'OBS_OPS_BASIC_PWD', 'OBS_CLIENT_SECRET',
                    'OBS_TLS_APIKEY'):
            with self.subTest(key=key):
                done = self.run_script(f'{key}=x')
                self.assertNotEqual(done.returncode, 0, f'{key} 应被要求走 --stdin')

    def test_non_secret_names_are_not_blocked_by_the_heuristic(self):
        for key in ('OBS_TRUSTED_PROXIES', 'OBS_AI_INSIGHTS_ENABLED'):
            with self.subTest(key=key):
                done = self.run_script(f'{key}=127.0.0.1')
                self.assertEqual(done.returncode, 0, done.stderr)

    # ---- 3. 写盘语义与旧 sed 实现的对照 --------------------------------
    def test_values_with_sed_delimiters_survive_verbatim(self):
        # 旧实现用 sed s|key=.*|key=val|：值里带 | 会被静默截断
        tricky = 'a|b&c\\d/e'
        done = self.run_script(f'OBS_TRUSTED_PROXIES={tricky}')
        self.assertEqual(done.returncode, 0, done.stderr)
        self.assertEqual(self.value_of('OBS_TRUSTED_PROXIES'), tricky)

    def test_stdin_strips_one_trailing_newline_and_keeps_the_rest(self):
        done = self.run_script('--stdin', CANARY_TOKEN_KEY, stdin=CANARY_SECRET + '\n')
        self.assertEqual(done.returncode, 0, done.stderr)
        self.assertEqual(self.value_of(CANARY_TOKEN_KEY), CANARY_SECRET)

    def test_empty_stdin_is_refused_instead_of_blanking_the_key(self):
        self.run_script('--stdin', CANARY_TOKEN_KEY, stdin=CANARY_SECRET)
        done = self.run_script('--stdin', CANARY_TOKEN_KEY, stdin='\n')
        self.assertNotEqual(done.returncode, 0)
        self.assertEqual(self.value_of(CANARY_TOKEN_KEY), CANARY_SECRET)

    def test_invalid_key_names_never_reach_the_file(self):
        for bad in ('1NVALID=x', 'OBS-BAD=x', 'OBS SPACE=x'):
            with self.subTest(bad=bad):
                done = self.run_script(bad)
                self.assertNotEqual(done.returncode, 0)
        self.assertEqual(len(self.env_lines()), 3)

    def test_backup_holds_the_previous_content(self):
        before = self.envf.read_text(encoding='utf-8')
        self.run_script('OBS_AI_INSIGHTS_ENABLED=true')
        self.assertEqual(len(self.backups()), 1)
        self.assertEqual(self.backups()[0].read_text(encoding='utf-8'), before)

    def test_missing_env_file_is_a_hard_error(self):
        gone = self.tmp / 'nope.env'
        env = dict(os.environ, OBS_ENV_FILE=str(gone))
        done = subprocess.run([BASH, str(SCRIPT), 'OBS_AI_INSIGHTS_ENABLED=true'],
                              capture_output=True, text=True, encoding='utf-8',
                              errors='replace', env=env)
        self.assertEqual(done.returncode, 2)
        self.assertIn('缺少', done.stderr)
        self.assertFalse(gone.exists())

    @unittest.skipUnless(ASSERT_MODE, 'BLOCKED_ENV: 非 POSIX 平台无真实权限位')
    def test_file_and_backup_are_owner_only(self):
        self.run_script('--stdin', CANARY_TOKEN_KEY, stdin=CANARY_SECRET)
        for path in [self.envf, *self.backups()]:
            self.assertEqual(path.stat().st_mode & 0o777, 0o600, f'{path.name} 权限过宽')


if __name__ == '__main__':
    unittest.main(verbosity=2)
