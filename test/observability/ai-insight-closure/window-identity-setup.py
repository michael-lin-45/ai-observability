"""窗口身份初始化：把"首改密 → 建运维账号 → 改运维密码"这条真实运维路径走完。

为什么必须有这一步（1030 实测）：`MustChangePasswordFilter` 在 `mustChangePassword=true`
时把 `/api/v1/**` 全部拒成 `403 {"code":403001}`，只放行
`/auth/{me,change-password,logout,csrf}`。bootstrap 账号由
`SecurityBootstrapInitializer.createBootstrapAdmin(...).mustChangePassword(true)` 建出，
所以"新库第一次跑"必然处于这个状态：
  * `GET /api/v1/metrics/catalog` → 403（看着像权限不足，其实是没改密）
  * `POST /api/v1/security/users`（建 h127-ops）→ 403（同上）
另有一类**与改密无关**的 403：`SecurityConfig` 末尾
`.requestMatchers("/api/v1/**", "/v1/**").denyAll()`，用户管理真实映射是
`/api/v1/security/users`（UserAdminController，`@PreAuthorize('OBS_USER_WRITE')`）；
打 `/api/v1/users` 这种不存在的前缀会落到 denyAll ⇒ 恒 403（1031 曾误判为权限缺陷）。
排除过程见报告 §12.4；用 TRACE 才看到拒绝来自第 21/22 个过滤器，而不是授权规则。

流程（每一步都回核，不假设成功）：
  1. 用当前密码登录 bootstrap；
  2. 改密（旧→新），并回写 `<run>/credentials/bootstrap-pass.txt`；
  3. 用新密码重登，确认 `mustChangePassword=false`；
  4. 建运维账号（默认 h127-ops，SUPER_ADMIN）；
  5. 运维账号首登，改密后回写受控的运维凭据文件；
  6. 断言：`GET /api/v1/metrics/catalog` 与 `/api/v1/sessions` 均 200。

注意（R127）：`window-backend-launch.py` 的播种器已经内置"bootstrap 先首改密 → 再建 h127-ops"，
正常窗口不需要再跑本脚本。只有在"后端不是用那个启动器起的"时，才用它补这一步；
此时 bootstrap 口令可能已被轮换（`<run>/credentials/bootstrap-pass.txt`），默认值会 401。

用法：
    python window-identity-setup.py --run-dir tmp/test/h127-1031-win1
    python window-identity-setup.py --run-dir ... --check-only
"""
import argparse
import json
import os
from pathlib import Path
import sys

from window_accounts import check_files, generate, provision, window_port


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--run-dir', required=True)
    ap.add_argument('--base', default='http://127.0.0.1:19090')
    ap.add_argument('--check-only', action='store_true')
    args = ap.parse_args()
    folder = Path(args.run_dir).absolute() / 'credentials'
    try:
        port = window_port(args.base)
        check_files(folder)
    except (ValueError, OSError):
        ap.error('Expected a loopback window and private account files')
    if args.check_only:
        print(json.dumps({'verdict': 'CHECK-ONLY', 'base': args.base,
                          'bootstrapUser': 'h127-bootstrap', 'opsUser': 'h127-ops',
                          'bootstrapPassFile': str(folder / 'bootstrap-pass.txt')}))
        return 0
    initial = os.environ.get('OBS_BOOTSTRAP_ADMIN_PASSWORD', '')
    if not initial and not (folder / 'bootstrap-pass.txt').is_file():
        ap.error('Supply OBS_BOOTSTRAP_ADMIN_PASSWORD or a saved window credential')
    state, client = provision(port, 'h127-bootstrap', initial, 'h127-ops',
                              os.environ.get('OBS_E2E_OPS_PASSWORD') or generate(),
                              ['SUPER_ADMIN'], folder, save_ops=True)
    checks = {}
    if client is not None:
        for path in ('/api/v1/metrics/catalog', '/api/v1/sessions?page=0&size=1',
                     '/api/v1/traces?page=0&size=1'):
            checks[path] = client.req('GET', path)[0]
    ok = state['verified'] and len(checks) == 3 and all(v == 200 for v in checks.values())
    print(json.dumps({'verdict': 'PASS' if ok else 'FAIL', 'base': args.base,
                      'steps': [{'step': key, 'http': value} for key, value in state.items()
                                if type(value) is int and key != 'existingUser'],
                      'seeding': state, 'endpointChecks': checks,
                      'opsPassFile': state.get('opsPassFile'), 'checkedWith': 'ops' if client else None},
                     ensure_ascii=False, indent=1))
    return 0 if ok else 1


if __name__ == '__main__':
    sys.exit(main())
