"""One bounded pass of the Dify graph writer. Importing never starts an export."""
from __future__ import annotations

from contextlib import closing, contextmanager
import hashlib
import json
import os
from pathlib import Path
import stat

from .graph_delivery import GraphDelivery
from .pg_reader import check_reader
from .puller import PgGateway, connect
from .reliable import Closed, Scope, number, require, uid

_DOMAIN = ("tenant", "system", "app", "release", "definition_version")
_REQUIRED = {"enabled", "scope", "catalog", "writer", "port", "token_file",
             "pg_dsn_file", "lock_dir", "allow_observed"}
_OPTIONAL = {"journal", "key_file", "signal_producer", "bind_native_source"}


def _unique(pairs):
    result = {}
    for key, value in pairs:
        require(key not in result, "GRAPH_DUPLICATE_FIELD")
        result[key] = value
    return result


def _path(name, directory=False):
    require(type(name) is str and bool(name), "GRAPH_PATH")
    path = Path(name)
    require(path.is_absolute() and path.resolve(strict=True) == path, "GRAPH_PATH")
    info = path.stat()
    if directory:
        require(stat.S_ISDIR(info.st_mode), "GRAPH_DIRECTORY")
    else:
        require(stat.S_ISREG(info.st_mode) and info.st_nlink == 1, "GRAPH_FILE")
    return path


def _read(name, *, private=False):
    path = _path(name)
    with path.open("rb") as stream:
        info = os.fstat(stream.fileno())
        require(os.path.samestat(info, path.lstat()) and info.st_nlink == 1, "GRAPH_FILE_CHANGED")
        if os.name != "nt":
            require(not (info.st_mode & (0o077 if private else 0o022)), "GRAPH_FILE_MODE")
        data = stream.read(65537)
    require(0 < len(data) <= 65536, "GRAPH_FILE_SIZE")
    return data


def _line(name):
    value = _read(name, private=True).decode("utf-8").rstrip("\r\n")
    require(value and not any(c in value for c in "\r\n\0"), "GRAPH_CREDENTIAL_FORMAT")
    return value


def _config(raw):
    c = json.loads(raw.decode("utf-8-sig"), object_pairs_hook=_unique)
    require(type(c) is dict and _REQUIRED <= c.keys() <= _REQUIRED | _OPTIONAL, "GRAPH_CONFIG")
    require(c["enabled"] is True, "GRAPH_DISABLED")
    require(type(c["allow_observed"]) is bool and number(c["port"], 1024, 65535), "GRAPH_CONFIG")
    require(type(c["scope"]) is dict and set(c["scope"]) == set(_DOMAIN), "GRAPH_DOMAIN")
    require(("journal" in c) == ("key_file" in c)
            and ("journal" in c or c["allow_observed"])
            and ("signal_producer" not in c or "journal" in c), "GRAPH_SOURCE_CONFIG")
    require(type(c.get("bind_native_source", False)) is bool, "GRAPH_CONFIG")
    scope = Scope(**c["scope"], producer=c["writer"], partition="graph", source_epoch=1)
    scope.validate()
    for field in ("tenant", "app", "release"):
        require(uid(c["scope"][field]) == c["scope"][field], "GRAPH_DOMAIN")
    return c, scope


@contextmanager
def _lease(directory, system):
    # Shared by all local releases for this system. A crash releases the kernel
    # lock. Never unlink the inode on exit: another process may already hold it.
    root = _path(directory, directory=True)
    path = root / ("graph-" + hashlib.sha256(system.encode()).hexdigest() + ".lock")
    with path.open("a+b") as stream:
        info = os.fstat(stream.fileno())
        require(os.path.samestat(info, path.lstat()) and info.st_nlink == 1
                and stat.S_ISREG(info.st_mode), "GRAPH_LEASE_PATH")
        stream.seek(0)
        try:
            if os.name == "nt":
                import msvcrt
                msvcrt.locking(stream.fileno(), msvcrt.LK_NBLCK, 1)
            else:
                import fcntl
                fcntl.flock(stream, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except OSError:
            raise Closed("GRAPH_WRITER_BUSY") from None
        yield


def _reader(file):
    conn = connect(_line(file))
    try:
        check_reader(conn)
        return conn
    except BaseException:
        conn.close()
        raise


def export(config, open_source, *, run_id=None):
    """Return only aggregate counts; never log a token, DSN, run, user or body."""
    raw = _read(config)
    c, scope = _config(raw)
    domain = tuple(c["scope"][k] for k in _DOMAIN)

    def allowed(actual):
        return actual == domain and _read(config) == raw

    def credentials():
        require(allowed(domain), "GRAPH_CONFIG_CHANGED")
        return _line(c["token_file"])

    counts = {"COMMITTED": 0, "UNCHANGED": 0, "UNKNOWN": 0}
    with _lease(c["lock_dir"], scope.system):
        require(allowed(domain), "GRAPH_CONFIG_CHANGED")
        options = dict(c["scope"], catalog=_path(c["catalog"], True), authorized=allowed)
        if "journal" in c:
            options.update(journal=_path(c["journal"], True),
                           key=_read(c["key_file"], private=True), producer=c.get("signal_producer"))
        if c["allow_observed"]:
            options["native_connect"] = lambda: _reader(c["pg_dsn_file"])
        source = open_source(**options)
        with closing(_reader(c["pg_dsn_file"])) as conn:
            writer = GraphDelivery(scope, PgGateway(conn), source, port=c["port"],
                                   credentials=credentials, enabled=True,
                                   **({"bind_native_source": True} if c.get("bind_native_source") else {}))
            runs = source.pending() if run_id is None else (uid(run_id),)
            for run in runs:
                require(allowed(domain), "GRAPH_CONFIG_CHANGED")
                outcome = writer.deliver(run)["outcome"]
                require(outcome in counts, "GRAPH_BAD_OUTCOME")
                counts[outcome] += 1
                if outcome == "UNKNOWN":
                    break
    return counts
