"""Initialize a freshly installed Linux demo. Never reset users or rotate an existing key."""

import getpass
import os
from pathlib import Path
import re
import secrets
import stat
import sys
import tempfile
import warnings

ROOT = Path("/opt/observability")
LOGIN = "OBS_BOOTSTRAP_ADMIN_USERNAME"
INITIAL = "OBS_BOOTSTRAP_ADMIN_PASSWORD"
INGEST = "OBS_INGEST_TOKEN"


def render(template, value, confirm):
    if value != confirm:
        raise ValueError("两次输入不一致。")
    # obs-ctl sources this file in Bash, while systemd parses it as EnvironmentFile.
    if not re.fullmatch(r"[A-Za-z0-9_.@%+=!-]{8,64}", value) or value.lower() == "admin":
        raise ValueError("初始密码请用 8–64 位英文字母、数字或 _ . @ % + = ! -")
    fields = {LOGIN: "admin", INITIAL: "'" + value + "'", INGEST: secrets.token_hex(32)}
    lines = template.splitlines()
    for name, text in fields.items():
        keys = [i for i, line in enumerate(lines) if line.startswith(name + "=")]
        if len(keys) != 1 or lines[keys[0]] != name + "=":
            raise ValueError("部署模板缺少空白字段或字段重复。")
        lines[keys[0]] = name + "=" + text
    return "\n".join(lines) + "\n"


def initialize(root, prompt):
    config = root / "config/obs.env"
    template = (root / "current/env/obs.env.example").read_bytes()
    if config.is_symlink() or not config.is_file() or config.read_bytes() != template:
        raise ValueError("仅支持全新安装的空白配置，已有配置请手动维护。")
    if any((root / "data/h2").glob("observability*.db")):
        raise ValueError("发现已有数据库，请使用现有账号。")
    original = config.stat()
    with warnings.catch_warnings():
        warnings.simplefilter("error", getpass.GetPassWarning)
        content = render(template.decode("utf-8"), prompt("admin 初始密码（输入不回显）: "),
                         prompt("确认初始密码: "))
    # Keep the temporary file private and replace only the untouched installer template.
    with tempfile.NamedTemporaryFile(dir=config.parent, delete=False) as tmp:
        staged = Path(tmp.name)
    try:
        staged.write_bytes(content.encode("utf-8"))
        if hasattr(os, "chown"):
            os.chown(staged, original.st_uid, original.st_gid)
        staged.chmod(stat.S_IMODE(original.st_mode) & 0o640)
        if config.is_symlink() or not os.path.samestat(original, config.stat()) or config.read_bytes() != template:
            raise ValueError("配置已被其他进程修改，请检查后重试。")
        os.replace(staged, config)
    finally:
        if staged.exists():
            staged.unlink()


if __name__ == "__main__":
    if len(sys.argv) != 1 or not sys.stdin.isatty():
        sys.exit("请在目标机交互终端运行，不接受命令行密码或管道输入。")
    try:
        initialize(ROOT, getpass.getpass)
    except (OSError, ValueError, EOFError, getpass.GetPassWarning) as exc:
        sys.exit("未初始化。请检查安装目录及权限。" if isinstance(exc, OSError) else str(exc))
    print("已设置 admin 初始密码并生成采集令牌。请启动服务，登录后按提示改密。")
