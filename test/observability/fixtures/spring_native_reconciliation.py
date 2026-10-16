"""Read only the Spring source outbox identity columns for one owned E2E session."""
import argparse
from contextlib import closing
import json
import re
import sqlite3
from pathlib import Path


def read_source_outbox(sqlite_path, session_id, producer, project_root=None):
    root = Path(project_root or Path(__file__).resolve().parents[3]).resolve()
    allowed = (root / "tmp/test").resolve()
    database = Path(sqlite_path).resolve(strict=True)
    if not database.is_file() or database == allowed or not database.is_relative_to(allowed):
        raise ValueError("source database must be a file under the owned tmp/test tree")
    if not re.fullmatch(r"[A-Za-z0-9_.:-]{1,128}", session_id or ""):
        raise ValueError("session id has unsupported syntax")
    if not re.fullmatch(r"[A-Za-z0-9_.:-]{1,64}", producer or ""):
        raise ValueError("producer has unsupported syntax")

    uri = f"{database.as_uri()}?mode=ro"
    with closing(sqlite3.connect(uri, uri=True, timeout=5)) as connection:
        rows = connection.execute(
            "SELECT event_id, producer, session_id, sequence_no, event_type, status "
            "FROM session_outbox WHERE producer = ? AND session_id = ? ORDER BY sequence_no",
            (producer, session_id),
        ).fetchall()
    return [
        {
            "event_id": row[0],
            "producer": row[1],
            "session_id": row[2],
            "sequence_no": int(row[3]),
            "event_type": row[4],
            "status": row[5],
        }
        for row in rows
    ]


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--sqlite-path", required=True)
    parser.add_argument("--session-id", required=True)
    parser.add_argument("--producer", required=True)
    args = parser.parse_args()
    rows = read_source_outbox(args.sqlite_path, args.session_id, args.producer)
    print(json.dumps(rows, ensure_ascii=False))


if __name__ == "__main__":
    main()
