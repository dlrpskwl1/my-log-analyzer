"""Read normalized event NDJSON from stdin and emit one analysis document."""
import json
import re
import sys
from collections import Counter
from datetime import datetime, timedelta, timezone
from statistics import median, pstdev


def template(message):
    message = re.sub(r"\b(?:\d{1,3}\.){3}\d{1,3}\b", "<ip>", message)
    return re.sub(r"\b\d+(?:\.\d+)?\b", "<number>", message)


def analyze(events):
    buckets = Counter()
    errors = Counter()
    templates = Counter()
    for event in events:
        stamp = datetime.fromisoformat(event["timestamp"]).astimezone(timezone.utc)
        minute = stamp.replace(second=0, microsecond=0)
        buckets[minute] += 1
        if event["severity"] in {"ERROR", "CRITICAL"}:
            errors[minute] += 1
        templates[template(event["message"])] += 1

    series = []
    if buckets:
        cursor = min(buckets)
        end = max(buckets)
        while cursor <= end:
            series.append({"minute": cursor.isoformat(), "events": buckets[cursor], "errors": errors[cursor]})
            cursor += timedelta(minutes=1)
    features = [[row["events"], row["errors"]] for row in series]
    isolation = [1] * len(features)
    if len(features) >= 12 and len({tuple(row) for row in features}) >= 3:
        from sklearn.ensemble import IsolationForest
        baseline_size = max(10, len(features) // 2)
        baseline = features[:baseline_size]
        if len({tuple(row) for row in baseline}) >= 2:
            model = IsolationForest(random_state=42, contamination="auto", n_jobs=1)
            model.fit(baseline)
            isolation = [1] * baseline_size + model.predict(features[baseline_size:]).tolist()

    anomalies = []
    for i, row in enumerate(series):
        prior = [item["errors"] for item in series[max(0, i - 12):i]]
        methods = []
        if len(prior) >= 6:
            point = row["errors"]
            center = median(prior)
            mad = median(abs(value - center) for value in prior)
            if point > center + max(2, 3.5 * 1.4826 * mad):
                methods.append("MAD")
            average = sum(prior) / len(prior)
            if point > average + max(2, 3 * pstdev(prior)):
                methods.append("Rolling statistics")
        if isolation[i] == -1:
            methods.append("Isolation Forest")
        if methods:
            anomalies.append({**row, "methods": methods})
    return {"eventCount": sum(buckets.values()), "buckets": series, "anomalies": anomalies,
            "templates": [{"template": text, "count": count} for text, count in templates.most_common(20)]}


if __name__ == "__main__":
    print(json.dumps(analyze(json.loads(line) for line in sys.stdin if line.strip()), ensure_ascii=True))
