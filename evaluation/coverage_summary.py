"""Summarise the backend's JaCoCo test coverage: per package, and per class for the services.

Reads backend/target/site/jacoco/jacoco.csv, which `mvnw clean test` writes (the full report to
open in a browser is backend/target/site/jacoco/index.html). Checks the design's target: 80% of
lines in the service classes (DESIGN.md section 12).

Usage (after running the backend tests):
    python evaluation/coverage_summary.py --save evaluation/results/coverage_backend.txt
"""

import argparse
import csv
import sys
from collections import defaultdict
from datetime import datetime
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
CSV = REPO / "backend" / "target" / "site" / "jacoco" / "jacoco.csv"
SUREFIRE = REPO / "backend" / "target" / "surefire-reports"
TARGET = 80.0


def pct(missed: int, covered: int) -> float:
    return 100.0 * covered / (missed + covered) if missed + covered else 100.0


def test_counts() -> tuple[int, int, int]:
    """Tests, failures + errors, skipped, read from the Surefire XML reports."""
    import xml.etree.ElementTree as ET
    tests = bad = skipped = 0
    for f in SUREFIRE.glob("TEST-*.xml"):
        suite = ET.parse(f).getroot()
        tests += int(suite.get("tests", 0))
        bad += int(suite.get("failures", 0)) + int(suite.get("errors", 0))
        skipped += int(suite.get("skipped", 0))
    return tests, bad, skipped


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--save", type=Path, help="also write the output to this file")
    args = parser.parse_args()
    if not CSV.exists():
        sys.exit(f"{CSV} not found: run the backend tests first (mvnw clean test)")

    rows = list(csv.DictReader(CSV.open(encoding="utf-8")))
    out = []
    say = out.append
    tests, bad, skipped = test_counts()
    say(f"Backend test coverage (JaCoCo), report written {datetime.fromtimestamp(CSV.stat().st_mtime):%Y-%m-%d %H:%M}")
    say(f"Tests: {tests} run, {bad} failed, {skipped} skipped")
    say("")

    totals = defaultdict(int)
    packages = defaultdict(lambda: defaultdict(int))
    for r in rows:
        pkg = r["PACKAGE"].removeprefix("com.videosearch").lstrip(".") or "(app)"
        for key in ("LINE_MISSED", "LINE_COVERED", "BRANCH_MISSED", "BRANCH_COVERED"):
            totals[key] += int(r[key])
            packages[pkg][key] += int(r[key])

    def line(name, c):
        return (f"{name:<18} {pct(c['LINE_MISSED'], c['LINE_COVERED']):6.1f}%  "
                f"({c['LINE_COVERED']:>4}/{c['LINE_MISSED'] + c['LINE_COVERED']:<4})   "
                f"{pct(c['BRANCH_MISSED'], c['BRANCH_COVERED']):6.1f}%  "
                f"({c['BRANCH_COVERED']:>3}/{c['BRANCH_MISSED'] + c['BRANCH_COVERED']:<3})")

    say(f"{'Package':<18} {'Lines':>16}   {'Branches':>15}")
    for pkg in sorted(packages):
        say(line(pkg, packages[pkg]))
    say(line("ALL", totals))
    say("")

    say("Service classes (target: 80% of lines)")
    services = defaultdict(lambda: defaultdict(int))
    for r in rows:
        if r["PACKAGE"].endswith(".service"):
            name = r["CLASS"].split(".")[0]           # inner and anonymous classes count for their class
            for key in ("LINE_MISSED", "LINE_COVERED", "BRANCH_MISSED", "BRANCH_COVERED"):
                services[name][key] += int(r[key])
    below = []
    for name in sorted(services):
        c = services[name]
        mark = "" if pct(c["LINE_MISSED"], c["LINE_COVERED"]) >= TARGET else "   <- below target"
        if mark:
            below.append(name)
        say(line(name, c) + mark)
    s = defaultdict(int)
    for c in services.values():
        for k, v in c.items():
            s[k] += v
    say(line("all services", s))
    say("")
    say(f"Service classes below {TARGET:.0f}% of lines: {', '.join(below) if below else 'none'}")

    text = "\n".join(out)
    print(text)
    if args.save:
        args.save.write_text(text + "\n", encoding="utf-8")
        print(f"\nSaved to {args.save}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
