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


def digests(path):
    result = {}
    for component in ET.parse(path).findall("./{*}components/{*}component"):
        coord = f'{component.attrib["group"]}:{component.attrib["name"]}@{component.attrib["version"]}'
        for artifact in component.findall("./{*}artifact"):
            hashes = tuple(sorted(
                (child.tag.rsplit("}", 1)[-1], child.attrib.get("value", ""))
                for child in artifact
            ))
            result[(coord, artifact.attrib["name"])] = hashes
    return result


def advisories(packages, kind):
    items = []
    page = 1
    while True:
        result = subprocess.check_output([
            "gh", "api", "--method", "GET", "advisories", "-f", "ecosystem=maven",
            "-f", f"type={kind}", "-f", "affects=" + ",".join(packages),
            "-f", "per_page=100", "-f", f"page={page}",
        ])
        batch = json.loads(result)
        items.extend(batch)
        if len(batch) < 100:
            return items
        page += 1


def review(base, head):
    before_digests = digests(base)
    after_digests = digests(head)
    changed = sorted(
        key for key in before_digests.keys() & after_digests.keys()
        if before_digests[key] != after_digests[key]
    )
    if changed:
        for coord, name in changed:
            print(f"changed checksum for existing artifact {coord} ({name})")
        return False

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
        raise SystemExit("Dependency review failed for the proposed Gradle dependencies")
