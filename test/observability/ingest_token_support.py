"""共享摄入令牌的 Python 公共读取（设计 81 §3.4）。

约束：
  * 不调用 PowerShell 并捕获 stdout 搬运秘密。
  * 与 PowerShell 侧使用同一组测试向量与错误码。
  * 导入本模块不得触发网络、数据库访问或打印秘密。
"""

from __future__ import annotations

import hashlib
import os
from pathlib import Path

SHARED_REL = Path("observability/backend/data/obs-ingest-token.txt")
OWNED_REL = Path("credentials/ingest-token.txt")

MAX_BYTES = 4096
MIN_LEN = 32
MAX_LEN = 512

ERR_MISSING = "INGEST_TOKEN_MISSING"
ERR_EMPTY = "INGEST_TOKEN_EMPTY"
ERR_INVALID = "INGEST_TOKEN_INVALID"
ERR_ENCODING = "INGEST_TOKEN_ENCODING"
ERR_IO = "INGEST_TOKEN_IO"
ERR_LOCK_TIMEOUT = "INGEST_TOKEN_LOCK_TIMEOUT"


class IngestTokenError(RuntimeError):
    """携带固定错误码；消息中不得包含令牌值。"""

    def __init__(self, code: str, detail: str = "") -> None:
        self.code = code
        self.detail = detail
        super().__init__(f"{code}: {detail}" if detail else code)


def repo_root_from(start: Path | str | None = None) -> Path:
    """从实际 __file__ 向上找仓库根（含 observability 与 scripts 目录）。"""
    cur = Path(start) if start is not None else Path(__file__).resolve()
    if cur.is_file():
        cur = cur.parent
    for candidate in [cur, *cur.parents]:
        if (candidate / "observability").is_dir() and (candidate / "scripts").is_dir():
            return candidate
    raise IngestTokenError(ERR_INVALID, "cannot locate repo root")


def _is_reparse(path: Path) -> bool:
    """目录/文件是否为重解析点（junction / symlink）。

    不存在返回 False。Windows 上读 st_file_attributes，其他平台退回 is_symlink()。
    """
    try:
        st = os.lstat(path)
    except OSError:
        return False
    if os.path.islink(path):
        return True
    attrs = getattr(st, "st_file_attributes", 0)
    reparse = getattr(__import__("stat"), "FILE_ATTRIBUTE_REPARSE_POINT", 0x400)
    return bool(attrs & reparse)


def _is_hardlink_alias(path: Path) -> bool:
    """同一份内容的第二个名字（硬链接）：没有 reparse 标记，必须按链接数单独识别。"""
    try:
        st = os.lstat(path)
    except OSError:
        return False
    return st.st_nlink > 1 and not os.path.islink(path)


def _assert_no_reparse_chain(path: Path, stop_at: Path, why: str) -> None:
    """从 path 自身逐级向上到 stop_at（含）检查重解析点；目录不存在也检查已存在祖先。"""
    stop_norm = os.path.normcase(os.path.abspath(stop_at))
    cur = Path(os.path.abspath(path))
    while True:
        if _is_reparse(cur):
            raise IngestTokenError(ERR_INVALID, f"{why} must not traverse reparse points")
        if os.path.normcase(str(cur)) == stop_norm:
            break
        parent = cur.parent
        if parent == cur:
            break
        if not os.path.normcase(str(cur)).startswith(stop_norm + os.sep):
            break
        cur = parent


def shared_token_path(repo_root: Path) -> Path:
    return Path(repo_root) / SHARED_REL


def owned_token_path(repo_root: Path, owned_run_root: Path) -> Path:
    """Owned 凭据路径：必须是 tmp/test 的子目录，不得是对等前缀、根目录本身或 reparse/硬链接逃逸。

    **不调用 .resolve()**：那会把 symlink/junction 提前消解掉，链接信息丢失后就无法判越界。
    """
    tmp_root = Path(os.path.abspath(Path(repo_root) / "tmp" / "test"))
    # 只用 os.path.abspath 做词法归一（吃掉 . 和 ..），保留链接原貌
    full = Path(os.path.abspath(Path(owned_run_root)))

    # 1) 必须在 tmp/test 之下（normcase 后按目录边界比较，防 tmp/test-adjacent）
    full_norm = os.path.normcase(str(full))
    tmp_norm = os.path.normcase(str(tmp_root))
    if full_norm == tmp_norm:
        raise IngestTokenError(ERR_INVALID, "owned_run_root must not equal tmp/test")
    if not full_norm.startswith(tmp_norm + os.sep):
        raise IngestTokenError(ERR_INVALID, "owned_run_root must be under tmp/test")

    # 2) 运行根及其所有已存在祖先不得是 reparse point
    _assert_no_reparse_chain(full, tmp_root, "owned_run_root")

    # 3) credentials 目录、最终文件：链接与硬链接别名一律拒绝
    cred_dir = full / "credentials"
    _assert_no_reparse_chain(cred_dir, tmp_root, "owned credentials dir")
    token_path = cred_dir / OWNED_REL.name
    if _is_reparse(token_path):
        raise IngestTokenError(ERR_INVALID, "owned token file must not be a reparse point")
    if _is_hardlink_alias(token_path):
        raise IngestTokenError(ERR_INVALID, "owned token file must not alias the shared credential")

    return token_path


def assert_token_value(value: str, source: str = "unknown") -> str:
    """归一化并校验：长度 32~512、全部可见 ASCII、无内部空白/控制字符。"""
    if value is None:
        raise IngestTokenError(ERR_EMPTY, source)

    normalized = value.strip()
    if not normalized:
        raise IngestTokenError(ERR_INVALID, source)

    if not (MIN_LEN <= len(normalized) <= MAX_LEN):
        raise IngestTokenError(ERR_INVALID, f"{source} length={len(normalized)}")

    for ch in normalized:
        code = ord(ch)
        if code < 0x21 or code > 0x7E:
            raise IngestTokenError(ERR_INVALID, f"{source} has-non-visible-char")

    return normalized


def read_token_file(path: Path) -> str:
    p = Path(path)
    if not p.exists():
        raise IngestTokenError(ERR_MISSING, str(p))

    try:
        raw = p.read_bytes()
    except OSError as exc:  # 权限/磁盘等
        raise IngestTokenError(ERR_IO, str(p)) from exc

    if len(raw) > MAX_BYTES:
        raise IngestTokenError(ERR_INVALID, f"{p} too-large={len(raw)}")
    if len(raw) == 0:
        raise IngestTokenError(ERR_EMPTY, str(p))

    offset = 3 if raw[:3] == b"\xef\xbb\xbf" else 0
    try:
        text = raw[offset:].decode("utf-8", errors="strict")
    except UnicodeDecodeError as exc:
        raise IngestTokenError(ERR_ENCODING, str(p)) from exc

    if not text.strip():
        raise IngestTokenError(ERR_EMPTY, str(p))

    return assert_token_value(text, str(p))


def _same_path(a: Path, b: Path) -> bool:
    """词法比较（normcase + abspath）：不 resolve，避免把「指向别处的链接」判成同一路径。"""
    return os.path.normcase(os.path.abspath(str(a))) == os.path.normcase(os.path.abspath(str(b)))


def resolve_ingest_token(
    repo_root: Path,
    *,
    mode: str = "shared",
    owned_run_root: Path | None = None,
    token_file: Path | None = None,
) -> str:
    """读取令牌。

    shared: token_file 只能省略或等于权威路径；
    owned : token_file 只能等于该轮固定凭据路径。
    """
    root = Path(repo_root)

    if mode == "shared":
        expected = shared_token_path(root)
        if token_file is not None and not _same_path(Path(token_file), expected):
            raise IngestTokenError(ERR_INVALID, "shared mode cannot switch token source")
        _assert_no_reparse_chain(expected.parent, root, "shared data dir")
        if _is_reparse(expected):
            raise IngestTokenError(ERR_INVALID, "shared token file must not be a reparse point")
        if _is_hardlink_alias(expected):
            raise IngestTokenError(ERR_INVALID, "shared token file must not be a hardlink alias")
        target = expected
    elif mode == "owned":
        if owned_run_root is None:
            raise IngestTokenError(ERR_INVALID, "owned mode requires owned_run_root")
        expected = owned_token_path(root, owned_run_root)
        if token_file is not None and not _same_path(Path(token_file), expected):
            raise IngestTokenError(ERR_INVALID, "owned mode cannot switch token source")
        target = expected
    else:
        raise IngestTokenError(ERR_INVALID, f"unknown mode {mode}")

    return read_token_file(target)


def token_sha256(token: str) -> str:
    """仅用于证据记录（长度/哈希），不得反推原值。"""
    return hashlib.sha256(token.encode("ascii")).hexdigest()
