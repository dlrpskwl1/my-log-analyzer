"""Report suspicious Git-tracked content without printing secret values."""
import re
import subprocess
import sys
from pathlib import Path

PATTERNS = {
    "private-key": rb"-----BEGIN (?:[A-Z]+ )?PRIVATE KEY(?: BLOCK)?-----",
    "github": rb"\b(?:gh[pousr]_[A-Za-z0-9]{36,}|github_pat_[A-Za-z0-9_]{60,})\b",
    "gitlab": rb"\bglpat-[A-Za-z0-9_-]{20,}\b",
    "aws": rb"\b(?:AKIA|ASIA)[A-Z0-9]{16}\b",
    "llm-api": rb"\bsk-(?:ant-|proj-)?[A-Za-z0-9_-]{32,}\b",
    "database-url": rb"\bpostgres(?:ql)?://[^:\s/@]+:(?!\$\{)[^@\s]{3,}@",
}
RISKY_NAMES = re.compile(r"(?i)(?:^|/)(?:\.env(?:\..*)?|id_(?:rsa|ed25519|ecdsa)|[^/]+\.(?:p12|jks|key|pem|pfx))$")
MAX_BYTES = 16 * 1024 * 1024


def scan(root):
    paths = subprocess.check_output(["git", "ls-files", "-z"], cwd=root)
    for raw_path in paths.split(b"\0"):
        if not raw_path:
            continue
        relative = raw_path.decode("utf-8", "surrogateescape")
        if RISKY_NAMES.search(relative) and Path(relative).name != ".env.example":
            yield relative, "sensitive filename"
        path = root / relative
        if path.is_symlink() or path.stat().st_size > MAX_BYTES:
            yield relative, "manual inspection required"
            continue
        data = path.read_bytes()
        for name, pattern in PATTERNS.items():
            if re.search(pattern, data):
                yield relative, name


def main():
    try:
        root = subprocess.check_output(["git", "rev-parse", "--show-toplevel"], text=True).strip()
        findings = list(scan(Path(root)))
    except (OSError, subprocess.CalledProcessError) as error:
        print(f"Secret scan could not finish ({type(error).__name__})", file=sys.stderr)
        return 2
    for path, kind in findings:
        print(f"{path}: {kind}")
    print(f"Secret scan: {len(findings)} finding(s)")
    return int(bool(findings))


if __name__ == "__main__":
    sys.exit(main())
