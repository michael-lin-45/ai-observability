"""SEC-04 / SEC-05：跨系统越权真实 403 与他系统详情同形 404 的在线判据（真账号、真数据、真审计）。

凭据纪律：admin 口令只从 gitignore 的账号库读；两个受限账号的口令本轮随机生成、
只在进程内存里走，**不打印、不落盘、不进命令行**。

三个把自己判红的脚本坑（都是真踩过的，别再踩）：
  1) 新建账号带 mustChangePassword，没过强制改密这一关时**所有**读路径都回 403 ——
     于是"越权 403"变成谁都 403 的假绿。正控制（受限账号读得到自己被授权的系统）
     必须先立起来，这一族的 403 才有意义。
  2) 聚合面选错：`GET /api/v1/metrics` 是 405、`/realtime` 已 410 弃用、`/query` 缺参 400，
     三种都长得像失败但不是"越权被拒"。真正经 scope 的 GET 面是 `/api/v1/metrics/trend`。
  3) 响应回显字段是 snake_case 的 `applied_systems`，按 camelCase 找会读成 None。
"""# -*- coding: utf-8 -*-
"""SEC-04 / SEC-05：跨系统越权要真实 403、他系统详情与不存在同形 404（在线，真账号真数据）。

前置用库里**已有的真实两系统数据**（`mobile-bank-jiuwen-java` 载体真跑出来的 span 与
`java-jiuwen`），不造 traceId。两个受限账号本轮现建，口令随机生成、只进进程内存，
**不打印、不落盘、不进命令行**（admin 口令从 gitignore 的账号库读）。

判据落点：
  SEC-04 乙身份显式传 systemKey=甲系统 ⇒ 列表与聚合都要真实 403（不是 200 空集），
         且审计留下 actor、被拒路径、服务端生成的 request_id；反向：不得回退成授权全集。
  SEC-05 乙身份请求甲系统一条真实 traceId 的详情，与一条不存在的 traceId ⇒
         两者同形 404（状态码与响应结构都不可区分）；反向：他系统详情不泄露业务字段/时间/span 数。
"""
from __future__ import annotations

import json
import os
import pathlib
import secrets
import subprocess
import sys
import urllib.parse

REPO = pathlib.Path(r'D:/GitHub/mobile-ai-bank-demo')
sys.path.insert(0, str(REPO / 'test' / 'observability'))
from b1_http_verification import build_opener, call, login, prime_csrf, unwrap  # noqa: E402
import jiuwen_java_carrier_reconciliation as R  # noqa: E402

BASE = 'http://127.0.0.1:9090'
A_SYS = 'mobile-bank-jiuwen-java'      # 甲系统（载体真实数据）
B_SYS = 'java-jiuwen'                  # 乙唯一授权的系统
H2JAR = os.path.join(os.path.expanduser('~'), '.m2', 'repository', 'com', 'h2database',
                     'h2', '2.3.232', 'h2-2.3.232.jar')
H2_URL = ('jdbc:h2:file:D:/GitHub/mobile-ai-bank-demo/observability/backend/data/observability;'
          'MODE=MySQL;DATABASE_TO_LOWER=TRUE;AUTO_SERVER=TRUE')
SUFFIX = secrets.token_hex(3)
USER_A = 'sec04-a-%s' % SUFFIX
USER_B = 'sec04-b-%s' % SUFFIX
rows = []


def add(check, expect, actual, note, ok):
    rows.append((check, expect, actual, note, 'PASS' if ok else 'FAIL'))
    print('%-4s %s ｜ 期望 %s 实到 %s ｜ %s' % ('PASS' if ok else 'FAIL', check, expect, actual, note))


def sql(statement):
    out = subprocess.run(['java', '-cp', H2JAR, 'org.h2.tools.Shell', '-url', H2_URL, '-user', 'sa',
                          '-sql', statement], stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                         text=True, encoding='utf-8', errors='replace')
    return (out.stdout or '')


def readable(username, password):
    """登录并按需过强制改密这一关。新建账号带 mustChangePassword，
    没过这关时**所有**读路径都回 403 —— 上一轮把"谁都 403"当成"越权被拒"，
    正控制就是这么挂的。这是脚本坑，不是产品行为。"""
    rot = password + '-Rot9!'
    opener, jar = build_opener()
    status, body, used = login(opener, jar, BASE, username, [password, rot])
    if status != 200:
        add(username + ' 登录', 200, status, (body or '')[:120], False)
        return None
    me_st, me_body = call(opener, jar, 'GET', BASE + '/api/v1/auth/me')
    if bool(unwrap(me_body).get('mustChangePassword')):
        prime_csrf(opener, jar, BASE)
        c_st, c_body = call(opener, jar, 'POST', BASE + '/api/v1/auth/change-password',
                            {'oldPassword': used, 'newPassword': rot})
        if c_st != 200:
            add(username + ' 强制改密', 200, c_st, (c_body or '')[:120], False)
            return None
        opener, jar = build_opener()
        status, body, used = login(opener, jar, BASE, username, [rot])
        if status != 200:
            add(username + ' 改密后重登', 200, status, (body or '')[:120], False)
            return None
    return opener, jar


def create_user(username, password):
    admin_pw = R.read_admin_password(REPO)
    admin = readable('jiuwen-admin', admin_pw)
    if admin is None:
        return None
    opener, jar = admin
    prime_csrf(opener, jar, BASE)
    status, body = call(opener, jar, 'POST', BASE + '/api/v1/security/users',
                        {'username': username, 'displayName': username,
                         'password': password, 'roles': ['VIEWER']})
    payload = unwrap(body)
    uid = payload.get('id') or payload.get('userId')
    if not uid:
        lookup, lbody = call(opener, jar, 'GET', BASE + '/api/v1/security/users?page=0&size=50&username='
                                         + urllib.parse.quote(username))
        hit = [r for r in unwrap(lbody).get('content', []) if isinstance(r, dict)
               and r.get('username') == username]
        if hit:
            uid = hit[0].get('id')
    add('建受限账号 ' + username, '200/有 id', '%s/%s' % (status, bool(uid)),
        'id=%s' % uid, bool(uid))
    return opener, jar, uid


def grant(opener, jar, uid, system_key):
    prime_csrf(opener, jar, BASE)
    status, body = call(opener, jar, 'POST', BASE + '/api/v1/admin/system-scope',
                        {'userId': uid, 'systemKey': system_key})
    add('授权 %s → %s' % (uid, system_key), 200, status, (body or '')[:120], status == 200)


def main() -> int:
    pw_a = 'A!' + secrets.token_urlsafe(14)
    pw_b = 'B!' + secrets.token_urlsafe(14)
    a_id = create_user(USER_A, pw_a)
    if not a_id:
        return 2
    opener, jar, uid_a = a_id
    b_id = create_user(USER_B, pw_b)
    if not b_id:
        return 2
    _, _, uid_b = b_id

    # 甲：两个系统都要；乙：只给 java-jiuwen（SEC-04 前置）
    grant(opener, jar, uid_a, A_SYS)
    grant(opener, jar, uid_a, B_SYS)
    grant(opener, jar, uid_b, B_SYS)

    sess_b = readable(USER_B, pw_b)
    sess_a = readable(USER_A, pw_a)
    if not sess_b or not sess_a:
        return 2
    ao, aj = sess_a
    bo, bj = sess_b

    # 正控制：甲看得见甲系统（否则后面的 403 是"谁都看不见"的假绿）
    st, body = call(ao, aj, 'GET', BASE + '/api/v1/traces?page=0&size=5&systemKey=' + A_SYS)
    pos = unwrap(body)
    pos_rows = pos.get('content', []) if isinstance(pos, dict) else []
    applied = pos.get('applied_systems') if isinstance(pos, dict) else None
    row_keys = sorted({(r.get('systemKey') or r.get('system_key'))
                       for r in pos_rows if isinstance(r, dict)})
    add('正控制：甲显式查甲系统列表', '200 且有行', '%s/%s 行' % (st, len(pos_rows)),
        '逐行 system_key=%s' % row_keys, st == 200 and len(pos_rows) > 0)
    add('口径 I-14：列表回显 applied_systems 且逐行带 system_key', '两者都有',
        'applied=%s rows=%s' % (str(applied)[:40], bool(row_keys)),
        '响应字段是 snake_case 的 applied_systems（一开始按 camelCase 找，读成 None 是我的键名写错）',
        bool(applied) and bool(row_keys))

    # SEC-04：乙显式越权
    st_l, body_l = call(bo, bj, 'GET', BASE + '/api/v1/traces?page=0&size=20&systemKey=' + A_SYS)
    add('SEC-04 列表越权要真实 403（不是 200 空集）', 403, st_l, (body_l or '')[:120], st_l == 403)
    # 聚合面选 /api/v1/metrics/trend：它是 GET 且经过 ScopedReadResponse.scope()（真受 scope 约束）。
    # 前两轮选错面的过程记下来当教训：/api/v1/metrics 直接 GET 是 405，/realtime 已 410 弃用，
    # /query 缺参数会 400 —— 这三种都不是"越权被拒"，却都长得像失败，很容易误判成产品问题。
    st_t0, body_t0 = call(ao, aj, 'GET', BASE + '/api/v1/metrics/trend?hours=6&systemKey=' + A_SYS)
    sc_t = unwrap(body_t0)
    add('正控制：甲聚合读自己授权系统', 200, st_t0,
        'scope 回显=%s' % str((sc_t.get('meta') or sc_t.get('scope') if isinstance(sc_t, dict) else ''))[:90],
        st_t0 == 200)
    st_m, body_m = call(bo, bj, 'GET', BASE + '/api/v1/metrics/trend?hours=6&systemKey=' + A_SYS)
    add('SEC-04 聚合越权要真实 403', 403, st_m, (body_m or '')[:120], st_m == 403)
    # 反向：不带 systemKey 时必须回落到自己的授权集，而不是静默丢请求
    st_n, body_n = call(bo, bj, 'GET', BASE + '/api/v1/traces?page=0&size=20')
    data_n = unwrap(body_n)
    keys_n = sorted({r.get('systemKey') for r in (data_n.get('content', []) if isinstance(data_n, dict) else [])
                     if isinstance(r, dict)})
    add('反向：不带参数的读回落到授权全集了吗', '不得含 ' + A_SYS, '%s/%s' % (st_n, keys_n),
        'applied=%s' % str(data_n.get('applied_systems') if isinstance(data_n, dict) else '')[:70],
        st_n == 200 and A_SYS not in keys_n)

    # SEC-05：甲系统真实 traceId vs 不存在的 traceId ⇒ 同形 404
    real = sql("SELECT concat('RES=', trace_id) FROM spans WHERE system_key='%s' "
               "AND operation_name LIKE 'chain.%%' LIMIT 1" % A_SYS)
    line = [ln.strip()[4:] for ln in real.splitlines() if ln.strip().startswith('RES=')]
    trace_real = line[0] if line else ''
    ghost = 'f0' * 16
    add('取到甲系统真实 traceId（不得编造）', '非空', trace_real[:16] + '…', '来自 spans 表', bool(trace_real))
    st_r, body_r = call(bo, bj, 'GET', BASE + '/api/v1/traces/' + trace_real)
    st_g, body_g = call(bo, bj, 'GET', BASE + '/api/v1/traces/' + ghost)

    def shape(text):
        try:
            obj = json.loads(text or '{}')
        except ValueError:
            return None
        return sorted(obj.keys())

    add('SEC-05 他系统详情与不存在同形 404', 'both 404', '%s / %s' % (st_r, st_g),
        '状态码相同=%s，结构相同=%s' % (st_r == st_g == 404, shape(body_r) == shape(body_g) is not False),
        st_r == 404 and st_g == 404 and shape(body_r) == shape(body_g))
    leak = any(x in (body_r or '') for x in ('"spanCount"', '"startTime"', 'BalanceAgent', 'durationMs'))
    add('反向：他系统详情不泄露业务字段/时间/span 数', '不出现', 'leak=%s' % leak,
        (body_r or '')[:100], not leak)

    audit = sql("SELECT concat('RES=', actor_username, '|', action, '|', target_type, '|', outcome, "
                "'|', request_id) FROM security_audit_event ORDER BY occurred_at DESC LIMIT 8")
    tail = [ln.strip()[4:] for ln in audit.splitlines() if ln.strip().startswith('RES=')]
    joined = ' ;; '.join(tail)
    hit_actor = USER_B in joined
    hit_path = ('/api/v1/traces' in joined) or ('|TRACE|' in joined)
    hit_req = any(len(seg.split('|')[-1].strip()) >= 8 for seg in tail)
    print('审计尾部 8 行（actor|action|target|outcome|request_id）：%s' % joined[:420])
    add('审计留下被拒 actor（乙账号）', '命中', 'actor=%s' % hit_actor, '', hit_actor)
    add('审计留下被拒路径或对象', '命中 traces', 'path=%s' % hit_path, '', hit_path)
    add('审计有服务端生成的 request_id', '非空且 ≥8 字符', 'request_id=%s' % hit_req, '', hit_req)

    bad = [r for r in rows if r[4] == 'FAIL']
    print('RESULT %s（%d 项，失败 %d 项）｜账号 %s / %s 留在库里作证据'
          % ('PASS' if not bad else 'FAIL', len(rows), len(bad), USER_A, USER_B))
    for c, e, a, n, v in bad:
        print('  FAIL %s 期望 %s 实到 %s ｜ %s' % (c, e, a, n))
    return 0 if not bad else 1


if __name__ == '__main__':
    sys.exit(main())
