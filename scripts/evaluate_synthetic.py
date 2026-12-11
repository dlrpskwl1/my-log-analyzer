"""Evaluate an analysis result against separate, minute-granularity incident labels."""
import argparse
import json
import subprocess
import sys
from datetime import datetime, timedelta
from pathlib import Path
from time import perf_counter

ANALYZER = Path(__file__).resolve().parents[1] / "src/main/resources/analytics/analyze.py"


def score(result, labels, elapsed):
    expected = set()
    intervals = []
    for incident in labels["incidents"]:
        start = datetime.fromisoformat(incident["start"])
        stop = datetime.fromisoformat(incident["endExclusive"])
        cursor = start
        while cursor < stop:
            expected.add(cursor)
            cursor += timedelta(minutes=1)
        intervals.append((start, stop))

    by_method = {}
    for method in ("MAD", "Rolling statistics", "Isolation Forest"):
        actual = {datetime.fromisoformat(row["minute"]) for row in result["anomalies"] if method in row["methods"]}
        tp = len(actual & expected)
        fp = len(actual - expected)
        precision = tp / len(actual) if actual else 0.0
        recall = tp / len(expected) if expected else 0.0
        delays = []
        for start, stop in intervals:
            hits = [point for point in actual if start <= point < stop]
            delays.append(int((min(hits) - start).total_seconds()) if hits else None)
        by_method[method] = {"precision": precision, "recall": recall,
                             "f1": 2 * precision * recall / (precision + recall) if precision + recall else 0.0,
                             "falsePositives": fp, "incidentDelaySeconds": delays}
    return {"events": result["eventCount"], "elapsedSeconds": elapsed,
            "eventsPerSecond": result["eventCount"] / elapsed, "methods": by_method}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("events", type=Path)
    parser.add_argument("labels", type=Path)
    args = parser.parse_args()
    if args.events.resolve() == args.labels.resolve():
        parser.error("events and labels must be separate files")
    start = perf_counter()
    with args.events.open("rb") as events:
        run = subprocess.run([sys.executable, "-I", str(ANALYZER)], stdin=events, capture_output=True,
                             check=True, timeout=300)
    elapsed = perf_counter() - start
    labels = json.loads(args.labels.read_text(encoding="utf-8"))
    print(json.dumps(score(json.loads(run.stdout), labels, elapsed), indent=2))


if __name__ == "__main__":
    main()
