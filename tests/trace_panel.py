"""Include isolated history timing in CI logs for the repeat integration test."""
import json
import runpy
import sys
from pathlib import Path

script = Path(__file__).resolve().parents[1] / "quickshell/music/music.py"
sys.path.insert(0, str(script.parent))
from history import History

observe = History.observe


def traced_observe(history, status, song):
    before = history.previous
    delay = observe(history, status, song)
    print(json.dumps(dict(history_sample=dict(before=before, after=history.previous,
                                              status=status, delay=delay))),
          file=sys.stderr, flush=True)
    return delay


History.observe = traced_observe
sys.argv[0] = str(script)
runpy.run_path(str(script), run_name="__main__")
