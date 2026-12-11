"""Verify an explicitly selected demo instance."""
from argparse import ArgumentParser
from urllib.error import HTTPError
from urllib.request import urlopen

parser = ArgumentParser()
parser.add_argument("base")
args = parser.parse_args()
base = args.base.rstrip("/")

def get(path):
    with urlopen(base + path, timeout=5) as response:
        return response.read().decode("utf-8")

assert "MY Log Analyzer" in get("/")
assert "더미데이터" in get("/")
assert "Collection" in get("/console/collection")
assert '"UP"' in get("/healthz")
assert "--header" in get("/css/console.css")
try:
    get("/console/unknown")
except HTTPError as error:
    assert error.code == 404, error.code
else:
    raise AssertionError("unknown console route must return 404")
print("Demo smoke passed")
