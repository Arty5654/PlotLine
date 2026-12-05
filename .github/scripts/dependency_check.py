"""Checks every library the backend runs with against OSV.dev, the open vulnerability database.

Usage: python3 dependency_check.py <cyclonedx sbom.json> [ignore file]

The SBOM is the exact list Maven resolved (made by cyclonedx-maven-plugin), so libraries that other
libraries bring along are checked too. Exits 1 if any has a known vulnerability, printing what to
upgrade to. To accept one for now (no fix yet, or it doesn't apply), put its ID on its own line in the
ignore file with a comment saying why.
"""
import json
import os
import sys
import time
import urllib.request

OSV = "https://api.osv.dev/v1"


def post(url, body):
    for attempt in range(3):
        try:
            req = urllib.request.Request(url, json.dumps(body).encode(), {"Content-Type": "application/json"})
            return json.load(urllib.request.urlopen(req, timeout=60))
        except Exception as e:  # a brief OSV hiccup shouldn't fail the check
            if attempt == 2:
                raise
            print(f"OSV request failed ({e}), retrying")
            time.sleep(10)


def get(url):
    for attempt in range(3):
        try:
            return json.load(urllib.request.urlopen(url, timeout=60))
        except Exception:
            if attempt == 2:
                raise
            time.sleep(10)


def main():
    bom = json.load(open(sys.argv[1]))
    ignored = set()
    if len(sys.argv) > 2 and os.path.exists(sys.argv[2]):
        for line in open(sys.argv[2]):
            line = line.split("#")[0].strip()
            if line:
                ignored.add(line)

    purls = sorted({c["purl"].split("?")[0] for c in bom.get("components", []) if c.get("purl")})
    findings = []
    for i in range(0, len(purls), 500):
        chunk = purls[i:i + 500]
        result = post(f"{OSV}/querybatch", {"queries": [{"package": {"purl": p}} for p in chunk]})
        for purl, r in zip(chunk, result["results"]):
            for v in r.get("vulns", []):
                if v["id"] not in ignored:
                    findings.append((purl, v["id"]))

    lines = [f"Checked {len(purls)} libraries."]
    for purl, vid in findings:
        v = get(f"{OSV}/vulns/{vid}")
        name = purl.split("/", 1)[1].rsplit("@", 1)[0]
        severity = (v.get("database_specific") or {}).get("severity", "unknown")
        fixed = sorted({e["fixed"] for a in v.get("affected", []) if a.get("package", {}).get("name") == name.replace("/", ":")
                        for r in a.get("ranges", []) for e in r.get("events", []) if "fixed" in e})
        lines.append(f"- {purl}: {vid} ({severity}) {v.get('summary', '')}"
                     f" | fixed in: {', '.join(fixed) or 'no fix yet'} | https://osv.dev/vulnerability/{vid}")

    lines.append("No known vulnerabilities." if not findings else
                 f"{len(findings)} known vulnerabilities. Upgrade the library (or pin the fixed version in "
                 "backend/pom.xml's dependencyManagement if another library brings it along).")
    report = "\n".join(lines)
    print(report)
    summary = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary:
        with open(summary, "a") as f:
            f.write("## Backend dependency check\n\n" + report + "\n")
    sys.exit(1 if findings else 0)


if __name__ == "__main__":
    main()
