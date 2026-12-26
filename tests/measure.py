"""Report observed frame displacement and work-strip travel from a lab run."""
import csv
import json
import math
from pathlib import Path
import statistics
import sys


def measure(folder):
    with (folder / "frames.csv").open() as stream:
        frames = [list(map(float, row)) for row in csv.reader(stream)]
    with (folder / "trace.jsonl").open() as stream:
        trace = [json.loads(row) for row in stream]
    changed = next(i for i, f in enumerate(frames) if abs(f[4] - frames[0][4]) > .01)
    steps = [math.hypot((b[3] - a[3] + 180) % 360 - 180, b[4] - a[4])
             for a, b in zip(frames[changed-1:], frames[changed:])]
    active = [d for d in steps if d > .01]
    print(folder.name, "mean FPS", round(1e9 * (len(frames)-1) / (frames[-1][0]-frames[0][0]), 1),
          "changed frames", len(active), "peak degrees", round(max(steps), 2),
          "median nonzero change", round(statistics.median(active), 2))
    for phase in ("TILL", "PLANT"):
        samples = [r for r in trace if r.get("status", "").startswith(phase)]
        if samples:
            print(phase, "sampled lateral span", round(max(r["x"] for r in samples) -
                  min(r["x"] for r in samples), 2), "blocks, moving samples",
                  sum(r["speed"] > .015 for r in samples), "/", len(samples))


if __name__ == "__main__":
    for arg in sys.argv[1:]:
        measure(Path(arg))
