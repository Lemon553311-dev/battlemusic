"""Record a candidate checksum inventory from a clean CI dependency cache."""
import hashlib
import json
import os
from pathlib import Path

home = Path(os.environ.get("GRADLE_USER_HOME", Path.home() / ".gradle"))
cache = home / "caches/modules-2/files-2.1"
checksums = []
for artifact in sorted(cache.glob("*/*/*/*/*")):
    group, module, version, directory, name = artifact.relative_to(cache).parts
    with artifact.open("rb") as stream:
        digest = hashlib.file_digest(stream, "sha256").hexdigest()
    checksums.append([group, module, version, name, digest])

if not checksums:
    raise SystemExit(f"No artifacts found in {cache}")
Path("build/checksums.json").write_text(json.dumps(checksums))
print(f"Collected {len(checksums)} artifact digests for review")
