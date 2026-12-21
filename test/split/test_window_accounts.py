"""Run the real Node contract without starting a browser or touching an account."""
import subprocess
from pathlib import Path


def test_ui23_account_handoff():
    case = Path(__file__).resolve().parents[1] / 'observability/ai-insight-closure/window-accounts.test.mjs'
    subprocess.run(['node', '--test', str(case)], check=True, timeout=60)
