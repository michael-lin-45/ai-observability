"""Join a resumed run back to the interrupted run. Dedupe is (graph_run_id, task_id)."""

from __future__ import annotations


class HitlJoin:
    def __init__(self) -> None:
        self._by_thread: dict[tuple[str, str], str] = {}
        self._seen: set[tuple[str, str]] = set()
        self.warnings: list[str] = []

    def on_interrupt(self, *, thread_id: str, checkpoint_ns: str, graph_run_id: str, task_id: str) -> None:
        self._by_thread[(thread_id, checkpoint_ns)] = graph_run_id
        self._seen.add((graph_run_id, task_id))

    def on_resume(self, *, thread_id: str, checkpoint_ns: str, graph_run_id: str, task_id: str) -> str | None:
        previous = self._by_thread.get((thread_id, checkpoint_ns))
        if previous is None:
            self.warnings.append("HITL mapping missing; treating resume as an independent turn")
            return None
        self._by_thread[(thread_id, checkpoint_ns)] = graph_run_id
        return previous

    def duplicate(self, graph_run_id: str, task_id: str) -> bool:
        key = (graph_run_id, task_id)
        if key in self._seen:
            return True
        self._seen.add(key)
        return False

    def clear(self) -> None:
        self._by_thread.clear()
