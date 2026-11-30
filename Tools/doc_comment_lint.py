#!/usr/bin/env python3
"""Report Kotlin doc comments detached from a declaration.

The per-file allowance in Tools/doc_comment_lint_baseline.txt pins existing sites.
Run with python3 Tools/doc_comment_lint.py.
"""

from __future__ import annotations

import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent

KOTLIN_GLOB = "android/**/*.kt"

# A doc block sitting above these is a FILE header, not a declaration doc — the blank line
# after it is conventional and correct, so it must not be reported.
FILE_LEVEL_PREFIXES = ("package ", "import ", "@file:")

SKIP_PARTS = ("/build/",)


def _is_doc_open(line: str) -> bool:
    """A doc-comment opener: `/**`, but not the empty block `/**/`."""
    s = line.strip()
    return s.startswith("/**") and s != "/**/"


def findings(path: Path) -> list[tuple[int, str]]:
    """(1-indexed line, reason) for every detached doc block in one file."""
    lines = path.read_text(errors="ignore").splitlines()
    out: list[tuple[int, str]] = []
    i = 0
    while i < len(lines):
        if not _is_doc_open(lines[i]):
            i += 1
            continue
        start = i
        # Walk to the block's close. A single-line `/** … */` closes on its own line.
        end = start
        if not lines[start].strip().endswith("*/") or lines[start].strip() == "/**":
            end += 1
            while end < len(lines) and not lines[end].strip().endswith("*/"):
                end += 1
            if end >= len(lines):
                break  # unterminated block — a compile error, not this tool's business

        nxt = end + 1
        if nxt < len(lines):
            after = lines[nxt].strip()
            if _is_doc_open(lines[nxt]):
                out.append((start + 1, "stacked: the block below it wins, this one documents nothing"))
            elif after == "":
                # Blank line, then a real declaration ⇒ detached. A file header is exempt.
                follow = nxt + 1
                while follow < len(lines) and lines[follow].strip() == "":
                    follow += 1
                if follow < len(lines):
                    code = lines[follow].strip()
                    is_header = code.startswith(FILE_LEVEL_PREFIXES)
                    is_comment = code.startswith(("//", "/*", "*"))
                    if code and not is_header and not is_comment:
                        out.append((start + 1, "blank line before the declaration detaches it"))
        i = end + 1
    return out


BASELINE = ROOT / "Tools/doc_comment_lint_baseline.txt"


def read_baseline() -> dict[str, int]:
    """`path -> allowed count` of pre-existing sites.

    Counts, not line numbers: line numbers churn on every edit above them, so a
    line-keyed baseline would go stale constantly and train people to regenerate it
    without looking. A count only moves when someone adds or removes a site, which is
    exactly the event worth gating on. It ratchets DOWN — fixing sites below the
    allowance is reported so the entry can be lowered.
    """
    if not BASELINE.exists():
        return {}
    out: dict[str, int] = {}
    for raw in BASELINE.read_text().splitlines():
        line = raw.split("#", 1)[0].strip()
        if not line:
            continue
        path, _, count = line.rpartition(" ")
        out[path.strip()] = int(count)
    return out


def main() -> int:
    baseline = read_baseline()
    by_file: dict[str, list[str]] = {}
    scanned = 0
    for path in sorted(ROOT.glob(KOTLIN_GLOB)):
        if any(p in path.as_posix() for p in SKIP_PARTS):
            continue
        scanned += 1
        found = findings(path)
        if found:
            # as_posix(), not str(): the baseline is written with forward slashes, so on Windows
            # str() yields "android\app\..." and every baseline lookup misses. That made the gate fail
            # on a clean tree there (every grandfathered site read as a regression, and every
            # baselined file as IMPROVED -> 0), so a Windows contributor could not run it locally.
            rel = path.relative_to(ROOT).as_posix()
            by_file[rel] = [f"{rel}:{ln}  {why}" for ln, why in found]

    regressions = [h for f, hs in sorted(by_file.items())
                   for h in hs if len(hs) > baseline.get(f, 0)]
    improved = [(f, baseline[f], len(by_file.get(f, [])))
                for f in sorted(baseline) if len(by_file.get(f, [])) < baseline[f]]

    for f, was, now in improved:
        print(f"IMPROVED {f}: {was} -> {now}. Lower it in {BASELINE.name}"
              + (" (or drop the line)." if now == 0 else "."))

    if regressions:
        print(f"\nFAIL {len(regressions)} detached doc comment(s) beyond the baseline:\n")
        for h in regressions:
            print(f"  {h}")
        print(
            "\nBoth patterns leave the text readable but bound to nothing — Dokka and IDE\n"
            "hover will not show it. Merge the blocks, or move the inserted declaration\n"
            "above the doc. Do NOT raise the baseline to make this pass."
        )
        return 1

    total = sum(len(v) for v in by_file.values())
    print(f"OK no NEW detached doc comments ({scanned} files, {total} baselined site(s) remaining)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
