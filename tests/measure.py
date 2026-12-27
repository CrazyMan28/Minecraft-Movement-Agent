"""Report observed frame displacement and work-strip travel from a lab run."""
import csv
import itertools
import json
import math
from pathlib import Path
import statistics
import sys


def row_sweeps(folder):
    """One continuous hoe selection per plot. Include row changes."""
    with (folder / "frames.csv").open() as stream:
        for slot, group in itertools.groupby(csv.reader(stream), key=lambda row: row[5]):
            if slot != "2":
                continue
            row = [list(map(float, r)) for r in group]
            pairs = list(zip(row, row[1:]))
            yield (sum(abs((b[3]-a[3]+180) % 360-180) for a, b in pairs),
                   sum(math.hypot(b[1]-a[1], b[2]-a[2]) for a, b in pairs))


def measure(folder, check=False):
    passes = list(row_sweeps(folder))
    if check:
        assert len(passes) == (3 if (folder / "farm-only").exists() else 1), passes
    for yaw, travel in passes:
        print("Hoe travel %.1f blocks, cumulative horizontal rotation %.1f degrees" % (travel, yaw))
        if check:
            assert travel > 8 and yaw < 170, "Too much aiming at individual blocks during a row"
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
            span = max(max(r[axis] for r in samples) - min(r[axis] for r in samples) for axis in ("x", "z"))
            print(phase, "sampled lateral span", round(span, 2), "blocks, moving samples",
                  sum(r["speed"] > .015 for r in samples), "/", len(samples))


if __name__ == "__main__":
    import argparse
    parser = argparse.ArgumentParser()
    parser.add_argument("--check", action="store_true", help="Check completed lab runs for row movement")
    parser.add_argument("labs", type=Path, nargs="+")
    args = parser.parse_args()
    for lab in args.labs:
        measure(lab, args.check)
