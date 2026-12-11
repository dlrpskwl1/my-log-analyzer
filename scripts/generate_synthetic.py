"""Write seeded synthetic NDJSON and separate incident labels."""
import argparse
import json
import random
from collections import Counter
from datetime import datetime, timedelta, timezone
from pathlib import Path

SIZES = {"quick": 1_000, "standard": 50_000, "large": 1_000_000}
HOSTS = ("san-lab", "storage-lab", "network-lab", "server-lab", "hypervisor-lab", "app-lab")
INCIDENTS = (
    (96, 103, ("san-lab", "storage-lab", "server-lab", "hypervisor-lab", "app-lab")),
    (115, 121, ("network-lab", "server-lab", "hypervisor-lab", "app-lab")),
    (142, 148, ("server-lab", "hypervisor-lab", "app-lab")),
)


def generate(events_path, labels_path, size, seed):
    if events_path.resolve() == labels_path.resolve():
        raise ValueError("Events and evaluation labels require different files")
    randomizer = random.Random(seed)
    start = datetime(2026, 1, 1, tzinfo=timezone.utc)
    weights = [1] * 180
    for first, last, _ in INCIDENTS:
        weights[first:last] = [5] * (last - first)
    counts = Counter(randomizer.choices(range(180), weights, k=size))
    with events_path.open("w", encoding="utf-8") as stream:
        for minute in range(180):
            phase = next(((a, path) for a, b, path in INCIDENTS if a <= minute < b), None)
            for index in range(counts[minute]):
                host = randomizer.choice(HOSTS)
                severity = "INFO"
                message = f"health check completed in {randomizer.randint(4, 100)} ms"
                if phase and randomizer.random() < 0.7:
                    first, chain = phase
                    position = (index + minute) % min(len(chain), minute - first + 1)
                    host = chain[position]
                    severity = "ERROR"
                    message = f"dependency request exceeded threshold ({randomizer.randint(400, 2500)} ms)"
                elif 70 <= minute < 75:
                    severity = "WARN"
                    message = "scheduled maintenance window"
                event = {"timestamp": (start + timedelta(minutes=minute)).isoformat(), "host": host,
                         "severity": severity, "message": message}
                stream.write(json.dumps(event) + "\n")
    labels = [{"start": (start + timedelta(minutes=first)).isoformat(),
               "endExclusive": (start + timedelta(minutes=last)).isoformat(),
               "rootHost": chain[0]} for first, last, chain in INCIDENTS]
    labels_path.write_text(json.dumps({"seed": seed, "events": size, "incidents": labels}, indent=2) + "\n",
                           encoding="utf-8")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--size", choices=SIZES, default="quick")
    parser.add_argument("--seed", type=int, default=42)
    parser.add_argument("--events", required=True, type=Path)
    parser.add_argument("--labels", required=True, type=Path)
    args = parser.parse_args()
    generate(args.events, args.labels, SIZES[args.size], args.seed)


if __name__ == "__main__":
    main()
