"""Review new Java versions on read-only PRs, without submitting untrusted graphs."""
import json
from pathlib import Path
import subprocess
import sys
from xml.etree import ElementTree as ET


def modules(path):
    nodes = ET.parse(path).findall("./{*}components/{*}component")
    if not nodes:
        raise ValueError(f"No components in {path}")
    return {f'{c.attrib["group"]}:{c.attrib["name"]}@{c.attrib["version"]}' for c in nodes}


def advisories(packages, kind):
    result = subprocess.check_output([
        "gh", "api", "--method", "GET", "advisories", "-f", "ecosystem=maven",
        "-f", f"type={kind}", "-f", "affects=" + ",".join(packages), "-f", "per_page=100",
    ])
    return json.loads(result)


def review(base, head):
    added = sorted(modules(head) - modules(base))
    print(f"Reviewing {len(added)} new Maven coordinates against GitHub advisories")
    findings = {}
    for start in range(0, len(added), 20):
        packages = added[start:start + 20]
        for kind in ("reviewed", "malware"):
            for item in advisories(packages, kind):
                findings[item["ghsa_id"]] = (kind, item)
    for kind, item in findings.values():
        affected = sorted({v["package"]["name"] for v in item["vulnerabilities"]})
        print(f'{kind} ({item["severity"]}) {", ".join(affected)} {item["html_url"]}')
    return not findings


if __name__ == "__main__":
    if not review(Path(sys.argv[1]), Path(sys.argv[2])):
        raise SystemExit("Known advisories found in the proposed Gradle dependencies")
