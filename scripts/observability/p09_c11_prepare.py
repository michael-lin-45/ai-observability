#!/usr/bin/env python3
"""C-11 联调前置（离线）：测试专用调用者 catalog、明文凭据、6385 私有 Redis 配置模板。

约束：
- catalog 只写凭据摘要（去掉 "Bearer " 前缀后的 SHA-256），绝不写明文 token。
- 明文 token 只落本地受控文件 tokens.json，位于 tmp/test/p09-c11/（.gitignore 已忽略 /tmp/），
  不进入证据、不写日志、不写入联调 run 目录。
- Redis 固定 6385、自有目录与 RDB、无密码、仅本机；绝不触碰共享 6379。
- 用例所需条目：A（越权用例的会话属主）、B（越权调用者）、过期、禁用；共 4 条。

用法：
  pwsh -File scripts/observability/p09_c11_prepare.py 不适用于本脚本，直接：
  python scripts/observability/p09_c11_prepare.py [--out-dir tmp/test/p09-c11] [--force]
"""
import argparse
import hashlib
import json
import os
import secrets
import sys
import time
from datetime import datetime, timezone
from pathlib import Path

ISSUER = 'bank-demo-issuer'
TOKEN_CHARS_MIN = 43
TOKEN_CHARS_MAX = 128


def token() -> str:
    # token_urlsafe(48) -> 64 字符，字符集 [A-Za-z0-9_-]，落在 Bearer 形状要求内。
    value = secrets.token_urlsafe(48)
    if not (TOKEN_CHARS_MIN <= len(value) <= TOKEN_CHARS_MAX):
        raise SystemExit('TOKEN_SHAPE_UNEXPECTED: ' + str(len(value)))
    return value


def digest(raw: str) -> str:
    return hashlib.sha256(raw.encode('utf-8')).hexdigest()


def credential(raw: str, subject: str, enabled: bool, not_before: int, expires_at: int) -> dict:
    return {
        'digest': digest(raw),
        'issuer': ISSUER,
        'subject': subject,
        'credentialVersion': 1,
        'enabled': enabled,
        'notBeforeEpochMilli': not_before,
        'expiresAtEpochMilli': expires_at,
    }


def redis_conf(root: Path) -> str:
    return '\n'.join([
        '# C-11 私有 Redis（测试专用，仅本机，无密码）',
        'bind 127.0.0.1',
        'port 6385',
        'protected-mode yes',
        'daemonize no',
        'databases 16',
        'appendonly no',
        'save ""',
        f'dir "{root}"',
        'dbfilename dump.rdb',
        'logfile ""',
        '',
    ])


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description='C-11 test-only catalog / Redis 6385 template generator')
    parser.add_argument('--out-dir', default='tmp/test/p09-c11')
    parser.add_argument('--force', action='store_true', help='覆盖已存在的 catalog/tokens（凭据将重新生成）')
    args = parser.parse_args(argv)

    from private_local_file import require_private, write_private
    repo_root = Path(__file__).resolve().parents[2]
    out = Path(args.out_dir)
    if not out.is_absolute():
        out = repo_root / out
    out.mkdir(parents=True, exist_ok=True)
    redis_dir = out / 'redis'
    redis_dir.mkdir(parents=True, exist_ok=True)

    catalog_path = out / 'catalog.json'
    tokens_path = out / 'tokens.json'
    if catalog_path.exists() or tokens_path.exists():
        if not args.force:
            if not catalog_path.is_file() or not tokens_path.is_file():
                raise RuntimeError("Incomplete test credentials. Use a fresh directory or explicit --force.")
            require_private(tokens_path)
            previous = json.loads(tokens_path.read_bytes())
            expected = [digest(previous[k]) for k in ('callerA', 'callerB', 'expired', 'disabled')]
            if [row['digest'] for row in json.loads(catalog_path.read_bytes())] != expected:
                raise RuntimeError("Test catalog does not match its local input. Use a fresh directory.")
            print(json.dumps({'status': 'PRESENT', 'catalog': str(catalog_path),
                              'tokens': str(tokens_path), 'hint': 'use --force to regenerate'},
                             ensure_ascii=False))
            return 0
        if catalog_path.is_symlink() or tokens_path.is_symlink():
            raise PermissionError("Refusing to replace symlinked test credentials")

    now_ms = int(time.time() * 1000)
    hour_ms = 60 * 60 * 1000
    day_ms = 24 * hour_ms

    tokens = {
        'callerA': token(),
        'callerB': token(),
        'expired': token(),
        'disabled': token(),
        'unknown': token(),
    }
    rows = [
        credential(tokens['callerA'], 'caller-a', True, now_ms - hour_ms, now_ms + 30 * day_ms),
        credential(tokens['callerB'], 'caller-b', True, now_ms - hour_ms, now_ms + 30 * day_ms),
        credential(tokens['expired'], 'caller-expired', True, now_ms - 10 * day_ms, now_ms - day_ms),
        credential(tokens['disabled'], 'caller-disabled', False, now_ms - hour_ms, now_ms + 30 * day_ms),
    ]
    catalog_bytes = (json.dumps(rows, ensure_ascii=False, indent=2) + '\n').encode('utf-8')
    encoded = (json.dumps(tokens, ensure_ascii=False, indent=2) + '\n').encode('utf-8')
    write_private(tokens_path, encoded, replace=args.force)
    write_private(catalog_path, catalog_bytes, replace=args.force)

    conf_path = out / 'redis-6385.conf'
    conf_path.write_text(redis_conf(redis_dir), encoding='utf-8')

    summary = {
        'generatedAt': datetime.now(timezone.utc).isoformat(),
        'method': 'python secrets.token_urlsafe(48) -> sha256 hex; plaintext kept only in tokens.json',
        'catalogFile': str(catalog_path),
        'catalogEntries': len(rows),
        'catalogSha256': hashlib.sha256(catalog_bytes).hexdigest(),
        'subjects': [row['subject'] for row in rows],
        'usableCallers': ['callerA', 'callerB'],
        'negativeEntries': {'expired': 'caller-expired', 'disabled': 'caller-disabled'},
        'unknownTokenKey': 'unknown',
        'tokensFile': str(tokens_path),
        'tokensFileNote': 'local only, gitignored, never copied into evidence',
        'redis': {'host': '127.0.0.1', 'port': 6385, 'database': 0,
                  'dir': str(redis_dir), 'dbfilename': 'dump.rdb',
                  'password': 'none', 'bind': '127.0.0.1', 'configFile': str(conf_path)},
    }
    (out / 'catalog-summary.json').write_text(
        json.dumps(summary, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
    # 证据侧只允许读取摘要；tokens.json 摘要不写摘要文件。
    print(json.dumps({k: summary[k] for k in (
        'generatedAt', 'catalogEntries', 'catalogSha256', 'subjects', 'redis')},
        ensure_ascii=False, indent=2))
    return 0


if __name__ == '__main__':
    sys.exit(main())
