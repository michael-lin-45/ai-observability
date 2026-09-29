"""LangGraph node keys. Tuple strings use a restricted reader."""

from __future__ import annotations

KEYS = (
    "langgraph_step",
    "langgraph_node",
    "langgraph_triggers",
    "langgraph_path",
    "langgraph_checkpoint_ns",
)


class _Cursor:
    def __init__(self, text: str) -> None:
        self.text = text
        self.index = 0

    def done(self) -> bool:
        return self.index >= len(self.text)

    def skip(self) -> None:
        while not self.done() and self.text[self.index].isspace():
            self.index += 1

    def read(self):
        self.skip()
        if self.done():
            raise ValueError("empty")
        ch = self.text[self.index]
        if ch in "([":
            return self._sequence(")" if ch == "(" else "]")
        if ch in "'\"":
            return self._string(ch)
        raise ValueError("unquoted")

    def _sequence(self, closing: str) -> list:
        self.index += 1
        items = []
        self.skip()
        if not self.done() and self.text[self.index] == closing:
            self.index += 1
            return items
        while not self.done():
            items.append(self.read())
            self.skip()
            if self.done():
                raise ValueError("unclosed")
            ch = self.text[self.index]
            if ch == ",":
                self.index += 1
                self.skip()
                if not self.done() and self.text[self.index] == closing:
                    self.index += 1
                    return items
                continue
            if ch == closing:
                self.index += 1
                return items
            raise ValueError("separator")
        raise ValueError("unclosed")

    def _string(self, quote: str) -> str:
        self.index += 1
        chars = []
        while not self.done():
            ch = self.text[self.index]
            self.index += 1
            if ch == "\\":
                if self.done():
                    raise ValueError("escape")
                chars.append(self.text[self.index])
                self.index += 1
                continue
            if ch == quote:
                return "".join(chars)
            chars.append(ch)
        raise ValueError("unclosed string")


def parse_python_repr(raw: str) -> dict:
    text = "" if raw is None else str(raw).strip()
    try:
        cursor = _Cursor(text)
        value = cursor.read()
        cursor.skip()
        if not cursor.done() or not isinstance(value, list):
            raise ValueError("not a sequence")
        return {"fallback": False, "values": [str(item) for item in value], "reason": None}
    except ValueError:
        return {"fallback": True, "values": [text], "reason": "VALUE_FORMAT_FALLBACK"}


def path_kind(values: list[str]) -> str:
    if values and values[0] in {"__pregel_pull__", "PULL"}:
        return "PULL"
    if values and values[0] in {"__pregel_push__", "PUSH"}:
        return "PUSH"
    return "UNKNOWN"


def hierarchy(checkpoint_ns: str | None) -> list[str]:
    if not checkpoint_ns:
        return []
    return [part.split(":", 1)[0] for part in str(checkpoint_ns).split("|") if part]


def node_view_status(attributes: dict | None) -> str:
    attrs = attributes or {}
    if any(attrs.get(key) not in (None, "") for key in KEYS):
        return "AVAILABLE"
    return "NOT_IMPLEMENTED"
