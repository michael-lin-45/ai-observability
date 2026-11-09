import json
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "scripts" / "observability"))
from p10_verify_capture import checks, verify


class CaptureTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.receipt = Path(temp.name) / "pl-capture-receipt.json"
        self.entries = {}
        for name, filename, session, expected in checks("probe"):
            if filename.endswith(".sse"):
                ids = dict(session_id=session, turn_id="turn", request_id="request", trace_id="trace")
                frames = [
                    dict(type="CHUNK", content="已完成", **ids),
                    dict(type="COMPLETE", terminal=True, streamingComplete=True, outcome="completed", **ids),
                ]
                raw = "".join(f"data:{json.dumps(frame, ensure_ascii=False)}\r\n\r\n" for frame in frames)
                raw += "data:[DONE]\r\n\r\n"
                endpoint = "/api/jiuwen/workflow-bank/chat"
            else:
                endpoint = "/api/bank/chat"
                body = {"status": expected, "intent": "WEALTH_RECOMMEND", "content": "answer"}
                if expected == "INTERRUPTED":
                    body.update(question="clarify", content=None)
                elif expected == "STATE":
                    endpoint, body = "/api/bank/state", {"sessionId": session}
                elif expected == "READY":
                    endpoint, body = "/api/jiuwen/workflow-bank/runtime-info", {"ready": True}
                raw = json.dumps(body)
            query = f"?sessionId={session}" if session else ""
            self.entries[name] = dict(name=name, file=filename, status=200, ok=expected != "INTERRUPTED",
                                      url=f"http://127.0.0.1:8080{endpoint}{query}")
            self.replace(name, raw)

    def replace(self, name, text):
        entry = self.entries[name]
        raw = text.encode("utf-8")
        self.receipt.with_name(entry["file"]).write_bytes(raw)
        entry["bytes"] = len(text.replace("\r\n", "\n").encode("utf-16-le")) // 2

    def run_check(self):
        self.receipt.write_text(json.dumps(dict(schema="p10-pl-captures-v1", runId="probe", verdict="FAIL",
                                                captures=list(self.entries.values()))), encoding="utf-8")
        return verify(self.receipt)["verdict"]

    def test_interrupted_turns_followed_by_completed_are_valid(self):
        self.assertEqual("PASS", self.run_check())

    def test_incomplete_final_turn_fails(self):
        self.replace("legacy-chat-wealth-turn3",
                     '{"status":"INTERRUPTED","question":"more?","intent":"WEALTH_RECOMMEND"}')
        self.assertEqual("FAIL", self.run_check())

    def test_wrong_session_fails(self):
        self.entries["legacy-chat-wealth-turn2"]["url"] += "-other"
        self.assertEqual("FAIL", self.run_check())

    def test_eof_without_terminal_fails(self):
        self.replace("jiuwen-chat-wealth", 'data:{"type":"CHUNK","content":"answer"}\n\ndata:[DONE]\n\n')
        self.assertEqual("FAIL", self.run_check())

    def test_missing_turn_is_rejected(self):
        del self.entries["legacy-chat-wealth-turn2"]
        with self.assertRaises(ValueError):
            self.run_check()


if __name__ == "__main__":
    unittest.main()
