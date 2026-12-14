#!/usr/bin/env python3
"""Audit user-facing text for translation gaps across both platforms.

Two independent problems, both covered here:

1. Hardcoded literals — a `Text("Charge")`-style call that never goes through
   any localization mechanism at all (Kotlin has no auto-extraction like
   SwiftUI's LocalizedStringKey, so any literal in a Compose Text/title/label
   call is unlocalized by construction). Reported as HARDCODED.
2. Catalog drift — a string IS wired through localization (a SwiftUI
   LocalizedStringKey, or an Android stringResource key) but a target
   language's translation is missing from the String Catalog / strings.xml.
   Reported as MISSING_<LANG>.

Target languages: de, es, fr, pt-PT (the focus set). English is the source
language and is not checked for itself.

Read-only. Prints a report; does not modify any file. Re-runnable, and the
same logic is meant to be wired into a CI check later (see i18n-coverage.yml)
so this stops being a manual step.

Usage: python3 Tools/i18n_audit.py [--platform ios|android|all] [--full]
"""
from __future__ import annotations

import argparse
import json
import re
import subprocess
import sys
import xml.etree.ElementTree as ET
from pathlib import Path
from typing import Callable

ROOT = Path(__file__).resolve().parent.parent
LANGS = ["de", "es", "fr", "pt-PT"]
ANDROID_LOCALE_DIRS = {
    "de": "values-de",
    "es": "values-es",
    "fr": "values-fr",
    "pt-PT": "values-pt-rPT",
}

# A file's text (or None if absent) at some point in time — either the
# working tree (`_disk_read`) or a git ref (`ref_reader`). Every scan_*/
# *_gaps function accepts one so `ci_check` can compute the same violations
# at HEAD and at `base_ref` and diff the two.
Reader = Callable[[Path], str | None]

# Strings that are legitimately identical across all languages (symbols,
# format-only placeholders, brand name, units) — mirrors the exclude
# reasoning already established in Tools/translate-de.py. Extend as needed;
# false positives here just mean noise in the report, not a wrong fix.
UNIVERSAL = {
    "", "-", "–", "—", "·", "•", "✓", "→", "↔",
    "NOOP", "bpm", "BPM", "HRV", "SpO2", "SpO₂", "OK", "ID",
    # Training-load acronyms — universal training-science terms, identical in every language (like HRV).
    "CTL", "ATL", "TSB",
}

# A bare printf/String.format conversion specifier, e.g. "%.1f" or "%02d" — a
# format string, not translatable copy. `re.search(r"[A-Za-z]", s)` alone
# can't tell these apart from real text, since the conversion character
# itself (f/d/s/...) counts as a letter.
PURE_FORMAT_SPEC = re.compile(r"^%[-+0 #,(]*\d*(?:\.\d+)?[sdifoxXeEgGcC]$")


def is_probably_ui_text(s: str) -> bool:
    """Filter out obvious non-UI-text matches (identifiers, tags, formats)."""
    if s in UNIVERSAL:
        return False
    if not re.search(r"[A-Za-z]", s):
        return False  # pure symbols/numbers/format specifiers
    if PURE_FORMAT_SPEC.fullmatch(s):
        return False
    # snake_case / dotted / slashed identifiers (testTags, routes, keys) —
    # real UI copy almost always has a space or is a capitalized single word.
    if re.fullmatch(r"[a-z][a-z0-9_./]*", s) and " " not in s:
        return False
    if s.startswith("http://") or s.startswith("https://"):
        return False
    return True


# ---------------------------------------------------------------------------
# Balanced-span scanning helpers (shared by Android and Apple below)
# ---------------------------------------------------------------------------
#
# A flat regex that requires the literal to sit immediately after the opening
# paren/`=` only sees `Text("Save")`. `Text(if (saved) "Saved" else "Save")` —
# a real, shipped shape (#540) — slides straight past: `Text(` is followed by
# `if`, not `"`. These walk the actual bracket structure instead, so a literal
# anywhere inside a call/kwarg's OWN argument expression is visible regardless
# of what control-flow construct (if/else, when, ?:, .let) puts it there —
# without also sweeping into an unrelated NESTED composable's own slot lambda
# (a `title = { Column { /* a separate, separately-scanned subtree */ } }`),
# which is a different bug (489 spurious findings, not 7) than the one this
# is fixing.


def _skip_string_literal(text: str, i: int) -> int:
    """`text[i]` is the opening `"` of a string literal; return the index just
    past its closing `"`, honoring backslash escapes AND Kotlin/Swift string-
    template interpolation (`${expr}` / `\\(expr)`), which can itself contain
    a nested string literal (e.g. the pluralization idiom
    `"${if (n == 1) "day" else "days"}"`) — a naive scan for the next `"`
    would end the OUTER literal early on the interpolated one's opening quote."""
    i += 1
    while i < len(text):
        ch = text[i]
        if ch == "\\" and i + 1 < len(text):
            i += 2
            continue
        if ch == "$" and i + 1 < len(text) and text[i + 1] == "{":
            i += 2
            depth = 1
            while i < len(text) and depth:
                c2 = text[i]
                if c2 == '"':
                    i = _skip_string_literal(text, i)
                    continue
                if c2 == "{":
                    depth += 1
                elif c2 == "}":
                    depth -= 1
                i += 1
            continue
        if ch == '"':
            return i + 1
        i += 1
    return i


def _argument_span_end(text: str, start: int) -> int:
    """`start` is just after a call's `(` or a kwarg's `=`; return the index
    where that single argument's expression ends — the next top-level comma,
    or the bracket that closes the enclosing call/lambda."""
    depth = 0
    i = start
    while i < len(text):
        ch = text[i]
        if ch == '"':
            i = _skip_string_literal(text, i)
            continue
        if ch in "({[":
            depth += 1
        elif ch in ")}]":
            if depth == 0:
                return i
            depth -= 1
        elif ch == "," and depth == 0:
            return i
        i += 1
    return i


_TRANSPARENT_BARE_KEYWORDS = {"else", "try", "finally", "when"}
_TRANSPARENT_PAREN_KEYWORDS = {"if", "when", "catch"}


def _word_before(text: str, end: int, limit: int) -> tuple[str, int]:
    """The identifier/keyword ending just before `end` (not before `limit`),
    and the index of its first character."""
    start = end
    while start > limit and (text[start - 1].isalnum() or text[start - 1] == "_"):
        start -= 1
    return text[start:end], start


def _brace_is_transparent(text: str, brace_idx: int, span_start: int) -> bool:
    """Should the literal-extraction walk look INSIDE `text[brace_idx]` (a
    `{`), or skip its whole balanced body untouched?

    Transparent for the Kotlin idioms that this codebase actually uses to
    conditionally pick a string: `if (...) { }`, `when (...) { }` / bare
    `when { }`, `catch (...) { }`, bare `else`/`try`/`finally`, and
    `.let { }` / `?.let { }` (used as a null-coalescing ternary substitute
    here, typically paired with `?:`). Opaque for everything else — an
    assignment's trailing lambda, a `Column { }` or other composable slot —
    because that is a SEPARATE, independently-composed subtree that the
    file-wide call/kwarg scan discovers and scans on its own when it reaches
    the calls nested inside it directly; sweeping it again from here is how
    the first cut at this fix produced 489 findings instead of a few dozen.

    Deliberately no fixed lookback window (an early draft's 60-char window
    sat exactly on the edge of a real `when (...)` subject in this codebase
    — see RhythmScreen.kt:309): walks backward through at most one balanced
    `(...)` and checks the keyword immediately behind it.
    """
    i = brace_idx - 1
    while i >= span_start and text[i].isspace():
        i -= 1
    if i < span_start:
        return False
    if text[i] == ")":
        depth = 1
        j = i - 1
        while j >= span_start and depth:
            if text[j] == ")":
                depth += 1
            elif text[j] == "(":
                depth -= 1
            j -= 1
        k = j
        while k >= span_start and text[k].isspace():
            k -= 1
        word, _ = _word_before(text, k + 1, span_start)
        return word in _TRANSPARENT_PAREN_KEYWORDS
    word, word_start = _word_before(text, i + 1, span_start)
    if word in _TRANSPARENT_BARE_KEYWORDS:
        return True
    if word == "let" and word_start > span_start and text[word_start - 1] == ".":
        return True
    return False


def _extract_literals(text: str, start: int, end: int) -> list[tuple[int, str]]:
    """(offset, content) for every literal directly reachable within
    text[start:end] — descending transparently through `(`/`[` and through
    any `{` that `_brace_is_transparent` calls a control-flow block, skipping
    the whole balanced body of any other `{` untouched. Skips a literal whose
    nearest preceding non-whitespace token is `+`: string concatenation
    (typically `uiString(R.string.x) + "hardcoded suffix"`) is a real but
    DIFFERENT, larger bug (partial localization via an engineered prefix) —
    deliberately out of scope here, tracked separately."""
    out: list[tuple[int, str]] = []
    i = start
    while i < end:
        ch = text[i]
        if ch == '"':
            j = _skip_string_literal(text, i)
            prev = i - 1
            while prev >= start and text[prev].isspace():
                prev -= 1
            if prev < start or text[prev] != "+":
                out.append((i, text[i + 1:j - 1]))
            i = j
            continue
        if ch == "{":
            if _brace_is_transparent(text, i, start):
                i += 1
                continue
            depth = 1
            i += 1
            while i < end and depth:
                c2 = text[i]
                if c2 == '"':
                    i = _skip_string_literal(text, i)
                    continue
                if c2 in "({[":
                    depth += 1
                elif c2 in ")}]":
                    depth -= 1
                i += 1
            continue
        i += 1
    return out


# ---------------------------------------------------------------------------
# Android: hardcoded Compose literals
# ---------------------------------------------------------------------------

ANDROID_DIRS = [
    ROOT / "android/app/src/main/java/com/noop/ui",
    ROOT / "android/app/src/main/java/com/noop/widget",
    ROOT / "android/app/src/main/java/com/noop/ble",
    ROOT / "android/app/src/main/java/com/noop/notif",
]

# `AlertDialog` is deliberately NOT in this list: confirmed (all 22 call sites
# in this codebase) it never takes its text as a positional argument, only as
# `title=`/`text=` kwargs — those are covered by ANDROID_KWARG_PATTERN below.
# `Snackbar(`/`TopAppBar(` do not currently appear anywhere in this codebase;
# kept for whatever future call sites use them, since `Text(` always does
# take its content as the first argument here.
ANDROID_CALL_PATTERN = re.compile(r"\b(?:Text|Snackbar|TopAppBar|setContentTitle|setContentText)\s*\(")
ANDROID_KWARG_PATTERN = re.compile(r"\b(?:title|label|text|contentDescription|placeholder)\s*=\s*")
ANDROID_UI_STRING_PATTERN = re.compile(
    r"\buiString\s*\(\s*R\.string\.([A-Za-z_][A-Za-z0-9_]*)"
)

# `contentDescription = <expr>` is UI accessibility text wherever it is ASSIGNED. Unlike the general
# kwargs it most often sits inside a `Modifier.semantics { }` lambda, whose `{` is NOT an argument
# boundary — so the kwarg pass skips it and the a11y copy stays invisible in a green audit (#571). Scan
# the assignment on its own: a bare `contentDescription =` that is not a `==` comparison, a `.member`
# read, or a `val`/`var` local declaration is a UI-text site. Only its OWN value span is read (via
# `_argument_span_end`, which stops at the enclosing `}`), so unrelated lambda content is never swept in.
ANDROID_A11Y_ASSIGN_PATTERN = re.compile(r"(?<![.\w])contentDescription\s*=(?!=)\s*")
_LOCAL_DECL_BEFORE = re.compile(r"\b(?:val|var)\s+\Z")
_SIMPLE_IDENTIFIER = re.compile(r"[A-Za-z_]\w*\Z")
_LOCAL_VAL_PATTERN = re.compile(r"\bval\s+([A-Za-z_]\w*)\s*=\s*")


def _mask_comments(text: str) -> str:
    """`text` with `//...` and `/* ... */` comment BODIES blanked out (same
    length, spaces, newlines preserved) so a quoted-looking phrase inside a
    comment can never be mistaken for a real string literal — and so a stray
    bracket inside a comment can't confuse the depth-tracking helpers above.
    String-literal-aware: a `//`/`/*` that appears inside an actual string
    isn't a comment start."""
    out = list(text)
    i = 0
    n = len(text)
    while i < n:
        ch = text[i]
        if ch == '"':
            i = _skip_string_literal(text, i)
            continue
        if ch == "/" and i + 1 < n and text[i + 1] == "/":
            j = i
            while j < n and text[j] != "\n":
                out[j] = " "
                j += 1
            i = j
            continue
        if ch == "/" and i + 1 < n and text[i + 1] == "*":
            j = i
            while j < n and not (text[j] == "*" and j + 1 < n and text[j + 1] == "/"):
                if text[j] != "\n":
                    out[j] = " "
                j += 1
            if j < n:
                out[j] = out[j + 1] = " "
                j += 2
            i = j
            continue
        i += 1
    return "".join(out)


def _brace_stack_at(text: str, end: int) -> tuple[int, ...]:
    """Opening `{` offsets whose scopes contain `end`, ignoring string
    contents. Used for the deliberately small bit of Kotlin name resolution
    below: a local `val` is visible only while its declaring brace is still
    open at the use site."""
    stack: list[int] = []
    i = 0
    while i < end:
        ch = text[i]
        if ch == '"':
            i = _skip_string_literal(text, i)
            continue
        if ch == "{":
            stack.append(i)
        elif ch == "}" and stack:
            stack.pop()
        i += 1
    return tuple(stack)


def _statement_span_end(text: str, start: int) -> int:
    """End of a Kotlin `val` initializer.

    Newlines before the expression are allowed; once the expression starts, a
    newline or semicolon at top level ends it unless Kotlin syntax clearly
    continues on the next line (for example `"prefix" +` followed by an
    `if`). Balanced calls and `when { }` / `if { }` expressions can span lines
    without exposing the following statements to literal extraction.
    """
    depth = 0
    saw_expression = False
    i = start
    while i < len(text):
        ch = text[i]
        if ch == '"':
            saw_expression = True
            i = _skip_string_literal(text, i)
            continue
        if ch in "({[":
            depth += 1
            saw_expression = True
        elif ch in ")}]":
            if depth == 0:
                return i
            depth -= 1
        elif depth == 0 and ch == ";":
            return i
        elif depth == 0 and ch == "\n" and saw_expression:
            previous = i - 1
            while previous >= start and text[previous].isspace():
                previous -= 1
            following = i + 1
            while following < len(text) and text[following].isspace():
                following += 1
            trails_operator = (
                previous >= start and text[previous] in "+-*/%&|?:,.="
            )
            starts_continuation = (
                text.startswith(".", following)
                or text.startswith("?:", following)
                or re.match(r"else\b", text[following:]) is not None
            )
            if not trails_operator and not starts_continuation:
                return i
        elif not ch.isspace():
            saw_expression = True
        i += 1
    return i


def _visible_val_initializer(
    text: str, name: str, use_offset: int
) -> tuple[int, int] | None:
    """Initializer span for the nearest preceding `val name = ...` visible at
    `use_offset`.

    This is intentionally lexical rather than general Kotlin dataflow. It
    covers the common Compose shape `val a11y = when { ... }; semantics {
    contentDescription = a11y }`, while declining parameters, properties
    outside a braced scope, computed references, and declarations in sibling
    blocks. The nearest visible declaration wins, matching local shadowing.
    """
    use_scopes = set(_brace_stack_at(text, use_offset))
    declarations = list(_LOCAL_VAL_PATTERN.finditer(text, 0, use_offset))
    for declaration in reversed(declarations):
        if declaration.group(1) != name:
            continue
        declaration_scopes = _brace_stack_at(text, declaration.start())
        if not declaration_scopes or declaration_scopes[-1] not in use_scopes:
            continue
        start = declaration.end()
        return start, _statement_span_end(text, start)
    return None


# Only an argument in actual call-argument position (right after `(` or `,`,
# modulo whitespace) — excludes `val text = when { "Awake" -> ...; ... }`,
# a plain local declaration this keyword list would otherwise also match.
_PRECEDED_BY_ARG_BOUNDARY = re.compile(r"[(,]\s*\Z")


def scan_android(read: Reader | None = None) -> list[tuple[str, int, str]]:
    read = read or _disk_read
    findings = []
    for base in ANDROID_DIRS:
        if not base.exists():
            continue
        for path in sorted(base.rglob("*.kt")):
            raw = read(path) or ""
            text = _mask_comments(raw)
            seen: set[int] = set()

            def record(span_start: int, span_end: int) -> None:
                for offset, literal in _extract_literals(text, span_start, span_end):
                    if offset in seen or not is_probably_ui_text(literal):
                        continue
                    seen.add(offset)
                    line_no = text.count("\n", 0, offset) + 1
                    findings.append((path.relative_to(ROOT).as_posix(), line_no, literal))

            # The call's own first (content) argument only — catches
            # `Text(if (x) "a" else "b")` — never the whole call span, which
            # would also sweep in an unrelated later argument's own nested
            # composables (see module docstring above `_extract_literals`).
            for m in ANDROID_CALL_PATTERN.finditer(text):
                open_paren = m.end() - 1
                record(open_paren + 1, _argument_span_end(text, open_paren + 1))

            # `title = if (x) "a" else "b"` / `AlertDialog(text = { Text(if
            # (x) "a" else "b") })` — any call this scanner doesn't otherwise
            # recognize by name, including AlertDialog's named slots.
            for m in ANDROID_KWARG_PATTERN.finditer(text):
                if not _PRECEDED_BY_ARG_BOUNDARY.search(text, 0, m.start()):
                    continue
                record(m.end(), _argument_span_end(text, m.end()))

            # `Modifier.semantics { contentDescription = if (x) "a" else "b" }` and friends — the a11y
            # assignment the kwarg pass above cannot see (its `{` isn't an arg boundary). (#571)
            for m in ANDROID_A11Y_ASSIGN_PATTERN.finditer(text):
                if _LOCAL_DECL_BEFORE.search(text, 0, m.start()):
                    continue
                span_end = _argument_span_end(text, m.end())
                record(m.end(), span_end)

                # The remaining #571 case: the assignment contains no literal
                # because a local `val` launders it. Follow only a bare
                # identifier to the nearest lexically-visible declaration;
                # pass-through parameters and arbitrary expressions remain
                # outside this targeted audit rule.
                reference = text[m.end():span_end].strip()
                if _SIMPLE_IDENTIFIER.fullmatch(reference):
                    initializer = _visible_val_initializer(text, reference, m.start())
                    if initializer is not None:
                        record(*initializer)

    return findings


def android_ui_string_concatenations(
    read: Reader | None = None,
) -> list[tuple[str, int, str]]:
    """Localized Android resources immediately concatenated with another value.

    Literal tails expose only the prefix to translators; dynamic tails also fix the
    sentence order in Kotlin instead of letting a locale's positional format control
    it. Both forms must be represented by one complete formatted resource.
    """
    read = read or _disk_read
    findings: list[tuple[str, int, str]] = []
    for base in ANDROID_DIRS:
        if not base.exists():
            continue
        for path in sorted(base.rglob("*.kt")):
            raw = read(path) or ""
            text = _mask_comments(raw)
            for match in ANDROID_UI_STRING_PATTERN.finditer(text):
                open_paren = text.find("(", match.start(), match.end())
                depth = 1
                close_paren = open_paren + 1
                while close_paren < len(text) and depth:
                    if text[close_paren] == '"':
                        close_paren = _skip_string_literal(text, close_paren)
                        continue
                    if text[close_paren] == "(":
                        depth += 1
                    elif text[close_paren] == ")":
                        depth -= 1
                        if depth == 0:
                            break
                    close_paren += 1
                cursor = close_paren + 1
                while cursor < len(text) and text[cursor].isspace():
                    cursor += 1
                if cursor >= len(text) or text[cursor] != "+":
                    continue
                findings.append((
                    path.relative_to(ROOT).as_posix(),
                    text.count("\n", 0, match.start()) + 1,
                    match.group(1),
                ))
    return findings


# Keys that are deliberately identical in every language, so their absence from a locale file is not
# a gap. ONE definition: both the hard-gated focus locales and the #844 discovered ones subtract this,
# and a second copy would let the two paths disagree the moment anyone adds a key here.
ANDROID_EXEMPT_KEYS = {"app_name"}  # brand name


def android_required_keys(text: str) -> set[str]:
    return {
        node.attrib["name"]
        for node in ET.fromstring(text)
        if node.tag in {"string", "plurals"} and node.attrib.get("translatable") != "false"
    } - ANDROID_EXEMPT_KEYS


def android_strings_xml_gaps(read: Reader | None = None) -> dict[str, set[str]]:
    """Keys present in the base values/strings.xml but missing from an
    existing values-<locale>/strings.xml. (Doesn't invent missing locale dirs —
    see the audit summary for languages with NO directory at all.)"""
    read = read or _disk_read
    base_path = ROOT / "android/app/src/main/res/values/strings.xml"
    # <plurals> count too: converting a hand-rolled singular/plural PAIR into one <plurals> would
    # otherwise DROP those keys out of this gate's view entirely, so a locale could silently lose them —
    # fixing the plural model must not open a coverage hole (see #540 for the same class of blind spot).
    base_keys = android_required_keys(read(base_path) or "<resources/>")
    gaps: dict[str, set[str]] = {}
    for lang in LANGS:
        locale_dir = ANDROID_LOCALE_DIRS[lang]
        lang_path = ROOT / f"android/app/src/main/res/{locale_dir}/strings.xml"
        lang_text = read(lang_path)
        if lang_text is None:
            gaps[lang] = {"<entire %s/ directory is missing>" % locale_dir}
            continue
        lang_keys = set(re.findall(r'<(?:string|plurals) name="([^"]+)"', lang_text))
        missing = base_keys - lang_keys
        if missing:
            gaps[lang] = missing
    return gaps


ANDROID_STRING_PATTERN = re.compile(r'<string name="([^"]+)"[^>]*>(.*?)</string>', re.S)


def android_edge_whitespace() -> dict[str, list[str]]:
    """Resource keys whose value starts or ends in whitespace, per locale directory.

    AAPT2 trims leading and trailing whitespace from an unquoted string resource, so that
    whitespace never reaches the device. Copy that leans on it renders two words run together
    (the caption that read "scoredagainst your own calm hours today"). A resource that really
    does need an edge space has to be wrapped in double quotes, which this check honours; the
    reliable fix for a split sentence is to keep the joining space in the code instead.
    """
    out: dict[str, list[str]] = {}
    for path in sorted((ROOT / "android/app/src/main/res").glob("values*/strings.xml")):
        offenders = [
            key
            for key, value in (
                (m.group(1), m.group(2)) for m in ANDROID_STRING_PATTERN.finditer(path.read_text(encoding="utf-8"))
            )
            if value != value.strip() and not value.strip().startswith('"')
        ]
        if offenders:
            out[path.parent.name] = offenders
    return out


ANDROID_FORMAT_PATTERN = re.compile(r"%[1-9]\d*\$[-+0 #,(]*\d*(?:\.\d+)?([sdif])")


def android_format_gaps(read: Reader | None = None) -> dict[str, list[str]]:
    """Resource keys whose translated Formatter arguments differ from English."""
    read = read or _disk_read
    paths = {
        "en": ROOT / "android/app/src/main/res/values/strings.xml",
        **{
            lang: ROOT / f"android/app/src/main/res/{ANDROID_LOCALE_DIRS[lang]}/strings.xml"
            for lang in LANGS
        },
    }
    def signature(value: str) -> list[str]:
        return sorted(ANDROID_FORMAT_PATTERN.findall(value))

    values: dict[str, dict[str, str]] = {}
    plural_items: dict[str, dict[str, list[str]]] = {}
    for lang, path in paths.items():
        text = read(path)
        if text is None:
            continue
        root = ET.fromstring(text)
        entries = {
            node.attrib["name"]: node.text or ""
            for node in root.findall("string")
            if lang != "en" or node.attrib.get("translatable") != "false"
        }
        items_by_key: dict[str, list[str]] = {}
        # <plurals> carry their format args on the <item> CHILDREN, so a plain findall("string") leaves
        # every plural's placeholders unchecked.
        #
        # Compare ONE REPRESENTATIVE form across languages, never the concatenated set: the signature is a
        # MULTISET, so folding would make it depend on how many quantity categories a language HAS —
        # Polish (one/few/many/other) would read as a format mismatch against English (one/other) purely
        # for having more forms, and this gate would reject the very thing <plurals> exist to support.
        # `other` is the CLDR fallback every language defines, so it is the stable representative.
        # A dropped placeholder in a NON-representative form is caught by the intra-plural check below.
        for node in root.findall("plurals"):
            if lang == "en" and node.attrib.get("translatable") == "false":
                continue
            items = node.findall("item")
            texts = [i.text or "" for i in items]
            rep = next((i.text or "" for i in items if i.attrib.get("quantity") == "other"),
                       texts[0] if texts else "")
            entries[node.attrib["name"]] = rep
            items_by_key[node.attrib["name"]] = texts
        values[lang] = entries
        plural_items[lang] = items_by_key

    gaps: dict[str, list[str]] = {}
    for lang in LANGS:
        if lang not in values:
            continue
        mismatched = [
            key for key, source in values["en"].items()
            if signature(source) != signature(values[lang].get(key, ""))
        ]
        # Every quantity form of ONE plural must carry the same placeholders as its siblings. This is a
        # within-language invariant, so it stays correct no matter how many categories the language has —
        # it catches the "translator dropped %1$d from just the `one` form" case that the representative
        # comparison above cannot see.
        for key, texts in plural_items.get(lang, {}).items():
            if len({tuple(signature(x)) for x in texts}) > 1 and key not in mismatched:
                mismatched.append(key)
        if mismatched:
            gaps[lang] = mismatched
    return gaps


# ---------------------------------------------------------------------------
# Apple: catalog drift + un-extracted literals
# ---------------------------------------------------------------------------

CATALOGS = [
    (
        [ROOT / "Packages/StrandDesign/Sources/StrandDesign"],
        ROOT / "Packages/StrandDesign/Sources/StrandDesign/Resources/Localizable.xcstrings",
    ),
    (
        [ROOT / "NOOPWatch"],
        ROOT / "NOOPWatch/Localizable.xcstrings",
    ),
    (
        [ROOT / "NOOPWatchComplications"],
        ROOT / "NOOPWatchComplications/Localizable.xcstrings",
    ),
    (
        [ROOT / "Strand", ROOT / "StrandiOS", ROOT / "StrandiOSShared", ROOT / "StrandiOSWidgets"],
        ROOT / "Strand/Resources/Localizable.xcstrings",
    ),
]

SWIFT_CALL_START_PATTERN = re.compile(
    r"\b(?:Text|Button|Label|Toggle|Menu|Picker|ProgressView|SectionHeader)\s*\("
    r"|"
    r"\.(?:navigationTitle|confirmationDialog|alert|accessibilityLabel|help)\s*\("
    r"|"
    # `String(localized:)` is the sanctioned spelling for copy that has to be a `String`, and it
    # still has to EXIST in the catalog to render in anything but English. Without this alternative
    # the spelling was invisible here, so nothing checked its key: 242 of them resolve to no catalog
    # entry and ship English in every locale, the app's legal terms among them. The lookahead keeps
    # `String(format:)`/`String(describing:)` out, which are not copy.
    r"\bString\s*\((?=\s*localized:)"
)

# Project-custom call sites that carry copy, discovered rather than listed.
#
# SWIFT_CALL_START_PATTERN above enumerates SwiftUI's own views plus the handful of ours somebody
# remembered to add. Anything else taking a `LocalizedStringKey` is invisible to it, and invisibility
# here is not cosmetic: the literal never reaches `scan_ios`, so nothing checks that it has a catalog
# entry, and SwiftUI renders the key itself. The copy ships in English in every locale with this gate
# green, sitting between neighbours that are translated.
#
# That is how PR #2530 came to add `DataPendingNote(title: "Updating last night's sleep…")` with no
# catalog entry at all, while its author had diligently written the Android half in all eight locales.
# `DataPendingNote` simply was not on the list.
#
# Discovery, not a longer list, because a list is the thing that goes stale: a new view with a
# `LocalizedStringKey` parameter is covered the day it is written, which is the same reason
# `shipped_apple_langs` reads locales out of the catalog instead of a constant.
SWIFT_TYPE_DECL_PATTERN = re.compile(r"\b(?:struct|enum|(?:final\s+)?class)\s+(\w+)")
SWIFT_LSK_PROPERTY_PATTERN = re.compile(r"\b(?:let|var)\s+(\w+)\s*:\s*LocalizedStringKey")
SWIFT_FUNC_DECL_PATTERN = re.compile(r"\bfunc\s+(\w+)\s*(?:<[^>\n]*>)?\s*\(")


def _swift_paren_span_end(text: str, start: int) -> int:
    """Index just past the `)` closing the list opened before `start`.

    Distinct from `_swift_argument_span_end`, which stops at the first top-level comma because its
    callers want the FIRST argument. A declaration has to be read whole: `row(icon: String, label:
    LocalizedStringKey)` puts the type that matters after a comma, so the first-argument span misses
    it and the function is never discovered. That mistake made this discovery silently find only
    types, which the tests caught.
    """
    depth = 1
    i = start
    while i < len(text) and depth:
        ch = text[i]
        if ch == '"':
            i = _skip_swift_string_literal(text, i)
            continue
        if ch in "([{":
            depth += 1
        elif ch in ")]}":
            depth -= 1
        i += 1
    return i


def _mask_swift_comments(text: str) -> str:
    """`text` with Swift comment bodies blanked, same length so offsets stay valid.

    The Android path has masked comments since #540; the Apple path never did, and a quoted phrase in a
    comment reads exactly like copy. Three findings came from prose: a `//` note explaining that
    `"\\r\\nW" != "W"`, and two `///` comments quoting "the newest row with any recovery score" to say
    what the code deliberately does NOT anchor on.
    
    The second pair is the instructive one. The comment reads "today's row (not "the newest row ...")",
    and `row` is a discovered call name, so `row (` matched and the quoted phrase inside became its first
    argument. Masking is the fix rather than tightening that pattern, because prose can contain any call
    shape at all.

    Separate from `_mask_comments` because that one uses the Kotlin literal skipper. Swift raw strings
    (`#"..."#`) and multi-line `\"\"\"` literals need the Swift-aware one, or a `//` inside such a
    literal would be blanked as a comment.
    """
    out = list(text)
    i = 0
    n = len(text)
    while i < n:
        ch = text[i]
        if ch == '"':
            i = _skip_swift_string_literal(text, i)
            continue
        if ch == "/" and i + 1 < n and text[i + 1] == "/":
            while i < n and text[i] != "\n":
                out[i] = " "
                i += 1
            continue
        if ch == "/" and i + 1 < n and text[i + 1] == "*":
            depth = 1
            out[i] = out[i + 1] = " "
            i += 2
            while i < n and depth:
                if text[i] == "/" and i + 1 < n and text[i + 1] == "*":
                    depth += 1
                    out[i] = out[i + 1] = " "
                    i += 2
                    continue
                if text[i] == "*" and i + 1 < n and text[i + 1] == "/":
                    depth -= 1
                    out[i] = out[i + 1] = " "
                    i += 2
                    continue
                if text[i] != "\n":
                    out[i] = " "
                i += 1
            continue
        i += 1
    return "".join(out)


def _swift_debug_spans(text: str) -> list[tuple[int, int]]:
    """Byte ranges of `#if DEBUG` ... `#endif`, which are not shipped copy.

    A `#Preview` lives inside one of these, and its fixture data reads exactly like copy: the skin-temp
    preview passes `note: "Luteal range - temperature is running above your baseline."` into an engine
    result. Auditing it would demand a catalog entry for a sentence no wearer can ever see, and pass the
    demand on to every translator.

    This matters more once custom call sites are discovered, because the literal scan descends
    transparently through `(`, so a preview's nested initialiser argument becomes reachable from the
    outer view's span. `test_home_i18n` caught exactly that and was right to.

    Nesting is counted, so an inner `#if os(iOS)` does not end the region early.
    """
    spans: list[tuple[int, int]] = []
    for m in re.finditer(r"^[ \t]*#if\s+DEBUG\b", text, re.MULTILINE):
        depth = 1
        i = m.end()
        for token in re.finditer(r"^[ \t]*#(if|endif)\b", text[m.end():], re.MULTILINE):
            depth += 1 if token.group(1) == "if" else -1
            if depth == 0:
                i = m.end() + token.end()
                break
        else:
            i = len(text)
        spans.append((m.start(), i))
    return spans


def swift_localized_key_call_names(read: "Reader | None" = None) -> frozenset[str]:
    """Every name whose call site can carry `LocalizedStringKey` copy.

    Two shapes reach a call site. A type with a stored `LocalizedStringKey` property gets it through
    the memberwise init, so the name to watch is the TYPE (`DataPendingNote(title:)`). A function with
    such a parameter is called by its own name (`field(_ label:)`). A computed `var x: LocalizedStringKey`
    on an enum yields its enum name too, which is harmless: the pattern then looks for a call that does
    not exist and finds nothing.

    Takes `read` so the base-ref scan discovers the names as they were AT that ref. Using the current
    set against base-ref sources would report a newly added view's literals on both sides and the
    regression gate would cancel them out, which is the one way this check could quietly do nothing.
    """
    read = read or _disk_read
    names: set[str] = set()
    for dirs, _catalog_path in CATALOGS:
        for base in dirs:
            if not base.exists():
                continue
            for path in sorted(base.rglob("*.swift")):
                text = read(path) or ""
                if "LocalizedStringKey" not in text:
                    continue
                for m in SWIFT_LSK_PROPERTY_PATTERN.finditer(text):
                    prior = [d for d in SWIFT_TYPE_DECL_PATTERN.finditer(text) if d.start() < m.start()]
                    if prior:
                        names.add(prior[-1].group(1))
                for m in SWIFT_FUNC_DECL_PATTERN.finditer(text):
                    if "LocalizedStringKey" in text[m.end():_swift_paren_span_end(text, m.end())]:
                        names.add(m.group(1))
    return frozenset(names)


def swift_custom_call_pattern(names: "frozenset[str] | set[str]") -> "re.Pattern[str] | None":
    """An alternation matching `Name(` for each discovered name, or None when there are none."""
    if not names:
        return None
    return re.compile(r"\b(?:" + "|".join(re.escape(n) for n in sorted(names)) + r")\s*\(")


# A computed property that RETURNS user-facing copy as a `String`, e.g.
# `var label: String { ... }` on a screen's scope/mode enum.
#
# These are invisible to SWIFT_CALL_START_PATTERN above, because the literal sits
# in a `return`, not inside a `Text(`/`Picker(` argument. That is not a harmless
# miss: a bare literal returned as a String reaches `Text` already resolved, so it
# renders in English on every device forever, and nothing flags it. It shipped
# exactly once that way (a Workouts "Current"/"Archived" tab pair) while the gate
# passed, having caught only the accessibility label beside it.
#
# The repository's own convention already avoids this, either `String(localized:)`
# for a value that must be a String, or `LocalizedStringKey` when the value only
# ever reaches `Text`. Both are recognised: the first because the literal sits in
# a `localized:` argument, the second because `LocalizedStringKey` resolves in the
# view environment. So this rule has no pre-existing findings to baseline; it
# exists to keep it that way.
#
# Deliberately narrow. It matches only property names that ARE copy (label, title,
# caption, subtitle) and only literals that are returned, so the many String
# helpers that build keys, symbol names, trace tokens and log lines stay out.
SWIFT_COPY_PROPERTY_PATTERN = re.compile(
    r"\bvar\s+\w*(?:label|title|caption|subtitle)\w*\s*:\s*String\s*\{",
    re.IGNORECASE,
)

# A placeholder generated by Swift's LocalizedStringKey interpolation. The
# precise conversion depends on the interpolated value's static type, so the
# source-side audit deliberately accepts any valid String Catalog placeholder
# at that position instead of trying to reproduce compiler type inference.
CATALOG_PLACEHOLDER_PATTERN = r"%(?:(?:\d+)\$)?(?:@|[-+0 #']*(?:\d+|\*)?(?:\.\d+|\.\*)?(?:hh|h|ll|l|q|z|t|j)?[diuoxXfFeEgGaAcCsSp])"


def _skip_swift_string_literal(text: str, i: int) -> int:
    """`text[i]` is the opening `"` of a Swift string literal; return the
    index just past its closing `"`, honoring backslash escapes AND
    `\\(expr)` interpolation, which can itself contain a nested string
    literal (`Text("\\(String(format: "%.1f", value)) bpm")`) — a naive scan
    for the next `"` would end the OUTER literal early on that one."""
    i += 1
    while i < len(text):
        ch = text[i]
        if ch == "\\" and i + 1 < len(text):
            if text[i + 1] == "(":
                i += 2
                depth = 1
                while i < len(text) and depth:
                    c2 = text[i]
                    if c2 == '"':
                        i = _skip_swift_string_literal(text, i)
                        continue
                    if c2 == "(":
                        depth += 1
                    elif c2 == ")":
                        depth -= 1
                    i += 1
                continue
            i += 2
            continue
        if ch == '"':
            return i + 1
        i += 1
    return i


def _swift_argument_span_end(text: str, start: int) -> int:
    """`start` is just after a call's `(`; return the index where its first
    argument's expression ends — the next top-level comma, or the bracket
    that closes the call."""
    depth = 0
    i = start
    while i < len(text):
        ch = text[i]
        if ch == '"':
            i = _skip_swift_string_literal(text, i)
            continue
        if ch in "({[":
            depth += 1
        elif ch in ")}]":
            if depth == 0:
                return i
            depth -= 1
        elif ch == "," and depth == 0:
            return i
        i += 1
    return i


def swift_string_literals(text: str, extra_pattern: "re.Pattern[str] | None" = None):
    """Yield (offset, literal contents) for every literal directly reachable
    in a localized SwiftUI call's FIRST argument — descends transparently
    through `(`/`[` (so `cond ? "a" : "b"` and nested calls are visible) but
    skips any `{...}` untouched (a SwiftUI trailing closure, e.g.
    `Button(action: { ... }) { Text("...") }`'s `action:` closure — not text,
    and whatever real text a trailing closure DOES carry, like that
    example's `Text("...")`, is found independently when the file-wide scan
    reaches it directly). Previously required the literal immediately after
    the call's `(`, so `Text(cond ? "Off" : "On")` was invisible — not just
    to this audit, but functionally: that ternary resolves to SwiftUI's
    non-localizing `Text<S: StringProtocol>` overload, so it was always
    English regardless of device language (#540).
    """
    patterns = [SWIFT_CALL_START_PATTERN]
    if extra_pattern is not None:
        patterns.append(extra_pattern)
    seen: set[int] = set()
    for pattern in patterns:
        for match in pattern.finditer(text):
            open_paren = match.end() - 1
            end = _swift_argument_span_end(text, open_paren + 1)
            i = open_paren + 1
            while i < end:
                ch = text[i]
                if ch == '"':
                    j = _skip_swift_string_literal(text, i)
                    if i not in seen:
                        seen.add(i)
                        yield i, text[i + 1:j - 1]
                    i = j
                    continue
                if ch == "{":
                    depth = 1
                    i += 1
                    while i < end and depth:
                        c2 = text[i]
                        if c2 == '"':
                            i = _skip_swift_string_literal(text, i)
                            continue
                        if c2 in "({[":
                            depth += 1
                        elif c2 in ")}]":
                            depth -= 1
                        i += 1
                    continue
                i += 1


def swift_returned_copy_literals(text: str):
    """Yield (offset, literal) for copy RETURNED as a String from a `var label: String { ... }`-shaped
    property, e.g. `case .current: return "Current"`.

    Separate from `swift_string_literals`, and applied to SCREEN files only, because the same shape means
    something else elsewhere: `Commands.swift` names BLE opcodes through a `var label: String`, and those
    are diagnostics rather than copy a wearer reads. That directory restriction is what keeps this rule at
    zero pre-existing findings instead of 71.

    Only literals at the property's own brace level are yielded, so one nested inside a closure or a
    helper call stays out and string building is not flagged.
    """
    for match in SWIFT_COPY_PROPERTY_PATTERN.finditer(text):
        body_start = match.end() - 1
        depth = 0
        i = body_start
        while i < len(text):
            ch = text[i]
            if ch == '"':
                literal_end = _skip_swift_string_literal(text, i)
                prefix = text[max(body_start, i - 60):i]
                line = prefix.rsplit("\n", 1)[-1]
                # Returned copy, in the spellings a label property actually uses: a `switch` arm
                # (`case .a: return "Alpha"`, or the implicit-return form), or a ternary.
                #
                # A bare "ends with a colon" test is NOT enough to spot a case arm: every argument label
                # ends the same way, so `joined(separator: ", ")` looked like returned copy and the
                # separator was reported as untranslated UI.
                #
                # Keyed on the RETURN, not on brace depth. Depth alone looked right and silently missed
                # the commoner shape: a `switch` opens a second brace level, so every `case ... return`
                # arm sat a level deeper than the ternary this rule was first written against, and the
                # dominant form in this repository went unchecked.
                stripped = line.lstrip()
                returned = (
                    "return" in line                       # `return "Alpha"`
                    or "?" in line                         # `cond ? "Alpha" : "Beta"`
                    or stripped.startswith(("case ", "default"))  # `case .a: "Alpha"` (implicit return)
                )
                # `String(localized: "...")` is the sanctioned spelling for a String-typed value, so this
                # rule leaves it alone. SWIFT_CALL_START_PATTERN is what checks its catalog key, a
                # delegation that was only asserted in this comment until it was made true.
                if returned and "localized:" not in prefix:
                    yield i, text[i + 1:literal_end - 1]
                i = literal_end
                continue
            if ch == "{":
                depth += 1
            elif ch == "}":
                depth -= 1
                if depth == 0:
                    break
            i += 1


def swift_catalog_pattern(literal: str) -> re.Pattern[str] | None:
    """Turn a Swift source literal into a regex for its compiled catalog key."""
    parts: list[str] = []
    cursor = 0
    i = 0
    found_interpolation = False
    while i < len(literal):
        if literal.startswith("\\(", i):
            found_interpolation = True
            static = swift_unescape(literal[cursor:i]).replace("%", "%%")
            parts.append(re.escape(static))
            depth = 1
            i += 2
            in_string = False
            while i < len(literal) and depth:
                ch = literal[i]
                if in_string:
                    if ch == "\\" and i + 1 < len(literal):
                        i += 2
                        continue
                    if ch == '"':
                        in_string = False
                elif ch == '"':
                    in_string = True
                elif ch == "(":
                    depth += 1
                elif ch == ")":
                    depth -= 1
                i += 1
            parts.append(CATALOG_PLACEHOLDER_PATTERN)
            cursor = i
        else:
            i += 1
    if not found_interpolation:
        return None
    parts.append(re.escape(swift_unescape(literal[cursor:]).replace("%", "%%")))
    return re.compile("^" + "".join(parts) + "$")


def swift_unescape(value: str) -> str:
    """Decode the Swift escapes that can appear in catalog source text."""
    value = re.sub(r"\\u\{([0-9A-Fa-f]+)\}", lambda m: chr(int(m.group(1), 16)), value)
    replacements = {
        r'\"': '"',
        r"\'": "'",
        r"\n": "\n",
        r"\r": "\r",
        r"\t": "\t",
        r"\\": "\\",
    }
    for escaped, decoded in replacements.items():
        value = value.replace(escaped, decoded)
    return value


def swift_catalog_lookup(cat: dict, literal: str) -> dict | None:
    """Find a direct or compiler-normalized String Catalog entry."""
    direct = catalog_lookup(cat, swift_unescape(literal))
    if direct is not None:
        return direct
    pattern = swift_catalog_pattern(literal)
    if pattern is None:
        return None
    for key, entry in cat.get("strings", {}).items():
        if pattern.fullmatch(key):
            return entry
    return None


APPLE_FORMAT_PATTERN = re.compile(
    r"%(?:(?:\d+)\$)?(@|(?:hh|h|ll|l|q|z|t|j)?[diuoxXfFeEgGaAcCsSp])"
)


def _string_units(entry: dict, lang: str) -> list[dict]:
    """Every stringUnit a localization carries — plain value OR plural variations.

    An xcstrings localization is either

        localizations.<lang>.stringUnit

    or, once the string has plural forms,

        localizations.<lang>.variations.plural.<category>.stringUnit

    (device variations nest the same way, and the two can combine). Reading only the FIRST shape makes
    every pluralised entry look untranslated to this gate — so converting a hand-rolled ternary into real
    plural variations would red-flag the string in every language. Walk both shapes.
    """
    loc = (entry.get("localizations", {}) or {}).get(lang) or {}
    units: list[dict] = []
    unit = loc.get("stringUnit")
    if isinstance(unit, dict):
        units.append(unit)

    def walk(node: object) -> None:
        if not isinstance(node, dict):
            return
        for key, value in node.items():
            if key == "stringUnit" and isinstance(value, dict):
                units.append(value)
            elif isinstance(value, dict):
                walk(value)

    walk(loc.get("variations") or {})
    return units


def _is_translated(entry: dict, lang: str) -> bool:
    """True when the localization exists AND every one of its stringUnits is translated — so a plural
    with one category still marked `new` is correctly reported as a gap, not silently accepted."""
    units = _string_units(entry, lang)
    return bool(units) and all(u.get("state") == "translated" for u in units)


def apple_format_gaps(cat: dict, lang: str) -> list[str]:
    """Catalog keys whose localized printf arguments differ from the source."""
    def signature(value: str) -> list[str]:
        return sorted(APPLE_FORMAT_PATTERN.findall(value))

    mismatched = []
    for key, entry in cat.get("strings", {}).items():
        if entry.get("shouldTranslate") is False:
            continue
        # Compare EVERY form independently against the key, never a folded concatenation: folding would
        # make the signature depend on how many plural categories the language HAS (ru/pl carry four,
        # zh one), so a correct translation would read as a format mismatch purely for having more forms.
        # An ABSENT localization is a coverage gap, reported by the missing/allowance counters, and
        # must not be read as a format mismatch. `or [""]` used to make one look like the other: the
        # empty signature differs from any key carrying a specifier. That never showed for the focus
        # languages, which are held at zero missing, and it turned every ratcheted gap in it/ru/pl
        # into a false format failure the moment this check was widened past them.
        values = [u.get("value", "") for u in _string_units(entry, lang)]
        if not values:
            continue
        if any(signature(key) != signature(v) for v in values):
            mismatched.append(key)
    return mismatched


def load_catalog(path: Path) -> dict:
    return json.loads(path.read_text(encoding="utf-8"))


def catalog_lookup(cat: dict, key: str) -> dict | None:
    return cat.get("strings", {}).get(key)


def scan_ios(read: Reader | None = None) -> tuple[list[tuple[str, int, str]], dict[str, list[str]]]:
    read = read or _disk_read
    hardcoded: list[tuple[str, int, str]] = []  # not in any catalog at all
    lang_gaps: dict[str, list[str]] = {lang: [] for lang in LANGS}
    # Discovered with THIS reader, so a base-ref scan uses the names as they were at that ref.
    custom_calls = swift_custom_call_pattern(swift_localized_key_call_names(read))

    for dirs, catalog_path in CATALOGS:
        cat_text = read(catalog_path)
        cat = json.loads(cat_text) if cat_text else {"strings": {}}
        for base in dirs:
            if not base.exists():
                continue
            for path in sorted(base.rglob("*.swift")):
                raw = read(path) or ""
                # Comment bodies blanked first: prose quoting a phrase is not copy, and `_mask_swift_comments`
                # keeps the length so offsets and line numbers still refer to the real file.
                text = _mask_swift_comments(raw)
                literals = list(swift_string_literals(text, custom_calls))
                # Screen files only: see `swift_returned_copy_literals` for why the same shape
                # elsewhere (BLE opcode names, design-system internals) is not copy.
                if "/Screens/" in path.as_posix() or "/Liquid/" in path.as_posix():
                    literals += list(swift_returned_copy_literals(text))
                debug_spans = _swift_debug_spans(text)
                for offset, literal in literals:
                    if not is_probably_ui_text(literal):
                        continue
                    # Preview fixtures are not copy; see `_swift_debug_spans`.
                    if any(lo <= offset < hi for lo, hi in debug_spans):
                        continue
                    entry = swift_catalog_lookup(cat, literal)
                    line_no = text.count("\n", 0, offset) + 1
                    rel = path.relative_to(ROOT).as_posix()
                    if entry is None:
                        hardcoded.append((rel, line_no, literal))
                        continue
                    if entry.get("shouldTranslate") is False:
                        continue
                    for lang in LANGS:
                        if not _is_translated(entry, lang):
                            lang_gaps[lang].append(f"{catalog_path.relative_to(ROOT).as_posix()} :: {literal!r}")
    for lang in lang_gaps:
        lang_gaps[lang] = sorted(set(lang_gaps[lang]))
    return hardcoded, lang_gaps


# Languages the audit hard-gates at ZERO missing keys. Historically the ONLY languages it looked at
# — which is why they sit at 100% while everything else drifted. Unchanged here: still zero tolerance.
#
# Every OTHER shipped locale is discovered below and gated against a ratcheting allowance instead, so
# switching coverage on does not red-check every open PR with hundreds of pre-existing gaps (#844).
EXTRA_LOCALE_BASELINE_PATH = ROOT / "Tools/i18n_extra_locale_baseline.txt"


def shipped_apple_langs(cat: dict) -> set[str]:
    """Every non-English localization the catalog actually carries.

    Read from the catalog rather than a constant so a language is covered the day it appears. The
    hardcoded LANGS is what let `it`, `ru`, `zh-Hans` and `zh-Hant` ship for months at up to 85%
    untranslated while the audit reported green (#844).
    """
    langs: set[str] = set()
    for v in cat.get("strings", {}).values():
        langs |= set((v.get("localizations") or {}).keys())
    return langs - {"en"}


def shipped_android_locale_dirs() -> list[str]:
    """Every `values-<locale>` directory on disk, not just the four in ANDROID_LOCALE_DIRS.

    `values-zh` has existed and been unchecked long enough to fall 43 keys behind (#844).
    """
    res = ROOT / "android/app/src/main/res"
    return sorted(d.name for d in res.glob("values-*") if (d / "strings.xml").exists())


def extra_locale_allowance() -> dict[str, int]:
    """`target -> allowed missing count` for the newly-covered locales.

    Counts rather than key lists, for the same reason as Tools/doc_comment_lint_baseline.txt: a key
    list goes stale on every edit and trains people to regenerate it unread, while a count moves only
    when someone adds or removes a gap. Ratchets DOWN — closing gaps prints an IMPROVED line.
    """
    if not EXTRA_LOCALE_BASELINE_PATH.exists():
        return {}
    out: dict[str, int] = {}
    for raw in EXTRA_LOCALE_BASELINE_PATH.read_text(encoding="utf-8").splitlines():
        line = raw.split("#", 1)[0].strip()
        if not line:
            continue
        target, _, count = line.rpartition(" ")
        out[target.strip()] = int(count)
    return out


ECHO_BASELINE_PATH = ROOT / "Tools/i18n_echo_baseline.txt"

#: Format specifiers stripped before deciding whether a string has translatable words in it. Covers
#: both the Apple (`%@`, `%lld`) and Android (`%1$s`, `%d`) conversion shapes.
FORMAT_SPECIFIER_PATTERN = re.compile(r"%(?:\d+\$)?[@#0\-+ ]*[\d.]*(?:ll|l|h)?[@dfsu]|%%")


# Multi-word product names that travel verbatim into Latin-script locales. The two-word floor below
# already lets a ONE-word brand through ("HRV", "Strava"); it cannot see a two-word one, so "iCloud
# Drive" repeated verbatim in German reads as an untranslated echo when it is the correct rendering.
# Only strings that are ENTIRELY brand are exempted (see `_is_pure_brand_phrase`), so "Apple Health
# sync" stays gated on its translatable word. CJK locales that DO translate these are unaffected —
# they differ from the source, so they were never counted as echoes in the first place.
BRAND_PHRASES = ("iCloud Drive",)


def _is_pure_brand_phrase(text: str) -> bool:
    """Whether a string is nothing but brand names, placeholders and punctuation."""
    stripped = FORMAT_SPECIFIER_PATTERN.sub(" ", text)
    for brand in BRAND_PHRASES:
        stripped = stripped.replace(brand, " ")
    return not re.search(r"[^\W\d_]{2,}", stripped, flags=re.UNICODE)


def _has_translatable_words(text: str) -> bool:
    """Whether a string carries enough real words that an identical translation is suspicious.

    Strips format specifiers first: "%@ · n = %lld" / "%1$s: %2$s" are placeholders and punctuation
    with nothing to translate, so a locale repeating them verbatim is CORRECT, not a gap. Two words is
    the floor — one word is very often a term that legitimately travels ("HRV", "Yoga", a brand name).
    A string that is entirely a multi-word brand is the same case one size up (see [BRAND_PHRASES]).
    """
    if _is_pure_brand_phrase(text):
        return False
    stripped = FORMAT_SPECIFIER_PATTERN.sub(" ", text)
    return len(re.findall(r"[^\W\d_]{2,}", stripped, flags=re.UNICODE)) >= 2


def _ios_echoed_counts() -> dict[str, int]:
    """`<catalog> <lang> -> count` of xcstrings localizations marked `translated` whose value IS the
    English key (in a String Catalog the key is the source string)."""
    counts: dict[str, int] = {}
    for _dirs, catalog_path in CATALOGS:
        if not catalog_path.is_file():
            continue
        try:
            cat = json.loads(catalog_path.read_text(encoding="utf-8"))
        except (OSError, json.JSONDecodeError):
            continue
        rel = catalog_path.relative_to(ROOT).as_posix()
        for key, entry in (cat.get("strings") or {}).items():
            if not _has_translatable_words(key):
                continue
            for lang, unit in (entry.get("localizations") or {}).items():
                if lang == "en":
                    continue
                su = unit.get("stringUnit") or {}
                if su.get("state") == "translated" and su.get("value") == key:
                    counts[f"{rel} {lang}"] = counts.get(f"{rel} {lang}", 0) + 1
    return counts


def _android_echoed_counts() -> dict[str, int]:
    """Android twin of `_ios_echoed_counts`: `values-<locale>/strings.xml` entries whose value is the
    base `values/strings.xml` value VERBATIM. Android keys are identifiers, not the source text, so the
    echo is `locale_value == base_value` (not value == key), and the translatable-words floor is applied
    to the BASE value (the English copy)."""
    base_path = ROOT / "android/app/src/main/res/values/strings.xml"
    if not base_path.is_file():
        return {}
    try:
        base = {n.attrib["name"]: (n.text or "") for n in ET.parse(base_path).getroot().findall("string")}
    except ET.ParseError:
        return {}
    # Only base keys with real words to translate can be a meaningful echo — precompute once.
    translatable = {k: v for k, v in base.items() if _has_translatable_words(v)}
    counts: dict[str, int] = {}
    res = ROOT / "android/app/src/main/res"
    for locale_dir in shipped_android_locale_dirs():
        lang = locale_dir[len("values-"):]
        path = res / locale_dir / "strings.xml"
        try:
            loc = {n.attrib["name"]: (n.text or "") for n in ET.parse(path).getroot().findall("string")}
        except ET.ParseError:
            continue
        rel = path.relative_to(ROOT).as_posix()
        n = sum(1 for k, base_val in translatable.items() if loc.get(k) == base_val)
        if n:
            counts[f"{rel} {lang}"] = n
    return counts


def echoed_translation_counts() -> dict[str, int]:
    """`<catalog-or-strings.xml> <lang> -> count` of localizations that are still the English source, on
    BOTH platforms.

    The hole this closes: the coverage gate asks whether a key EXISTS in a language, never whether the
    value differs from the source. A catalog can therefore be 100% "complete" while a German reader sees
    English sentences — which is exactly what shipped once (a German goal card whose body read "Add a
    daily action …").

    Counts rather than a key list, for the reason `extra_locale_allowance` gives: a list goes stale on
    every edit and trains people to regenerate it unread. NOT every hit is a missing translation — a
    brand ("Apple Health"), a design-system label ("Headline / Semibold 17") or a term of art
    legitimately reads the same in every language — which is why this RATCHETS against a baseline instead
    of demanding zero: the gate's job is to stop the number GROWING, and the residue is a work list to
    draw down by hand. iOS/xcstrings keys are disjoint from Android strings.xml paths, so the two merge
    without collision.
    """
    return {**_ios_echoed_counts(), **_android_echoed_counts()}


def echo_allowance() -> dict[str, int]:
    """`<catalog-or-strings.xml> <lang> -> allowed echo count`, same shape and ratchet as
    `extra_locale_allowance`."""
    if not ECHO_BASELINE_PATH.exists():
        return {}
    out: dict[str, int] = {}
    for raw in ECHO_BASELINE_PATH.read_text(encoding="utf-8").splitlines():
        line = raw.split("#", 1)[0].strip()
        if not line:
            continue
        target, _, count = line.rpartition(" ")
        out[target.strip()] = int(count)
    return out


BASELINE_PATH = ROOT / "Tools/i18n_audit_baseline.json"


def load_baseline() -> dict[str, set[tuple[str, str]]]:
    """Pre-existing hardcoded-literal findings, keyed by (path, literal) —
    not line number, which drifts on any unrelated edit to the same file.

    #540's scanner fix went from missing whole classes of conditionally-
    hidden literals (7 known Android sites) to correctly finding 248 real
    ones once it could see through if/else, when, and .let — far more than
    one PR can respect while writing careful, non-machine-slop translations
    for (see #543 on what rushing that produces). This baseline lets the
    scanner itself land immediately — CI blocks any NEW hardcoded literal
    from this point on — while the pre-existing backlog is closed
    incrementally in separate, appropriately-sized follow-up PRs. Regenerate
    with `--update-baseline` after closing some of it; an entry that no
    longer appears in a fresh scan is simply inert, not an error."""
    if not BASELINE_PATH.exists():
        return {"android": set(), "ios": set()}
    data = json.loads(BASELINE_PATH.read_text(encoding="utf-8"))
    return {
        "android": {(p, lit) for p, lit in data.get("android", [])},
        "ios": {(p, lit) for p, lit in data.get("ios", [])},
    }


def write_baseline() -> None:
    android = sorted({(p, lit) for p, _line, lit in scan_android()})
    ios_hardcoded, _gaps = scan_ios()
    ios = sorted({(p, lit) for p, _line, lit in ios_hardcoded})
    BASELINE_PATH.write_text(
        json.dumps({"android": android, "ios": ios}, indent=2, ensure_ascii=False) + "\n",
        encoding="utf-8",
    )
    print(f"Wrote {len(android)} android + {len(ios)} ios entries to {BASELINE_PATH.relative_to(ROOT)}")


def _disk_read(path: Path) -> str | None:
    if not path.exists():
        return None
    return path.read_text(encoding="utf-8", errors="replace")


def git_show(ref: str, rel_path: str) -> str | None:
    """File content at `ref`, or None if the path didn't exist there."""
    result = subprocess.run(
        ["git", "show", f"{ref}:{rel_path}"],
        cwd=ROOT, capture_output=True, encoding="utf-8", errors="replace",
    )
    return result.stdout if result.returncode == 0 else None


def ref_reader(ref: str) -> Reader:
    """A `Reader` backed by `git show ref:<path>` instead of disk, for diffing
    the current tree against a base ref. Uses the CURRENT file list (a file
    added by the PR simply reads as empty at the base ref, which correctly
    counts its literals as new)."""
    def read(path: Path) -> str | None:
        return git_show(ref, path.relative_to(ROOT).as_posix())
    return read


def apple_missing_and_format_gaps(
    read: Reader | None = None,
) -> tuple[dict[tuple[str, str], set[str]], dict[tuple[str, str], set[str]]]:
    """Per (catalog, lang): the set of catalog keys missing a translation, and
    the set of catalog keys whose translated printf arguments don't match."""
    read = read or _disk_read
    missing: dict[tuple[str, str], set[str]] = {}
    formats: dict[tuple[str, str], set[str]] = {}
    for _dirs, catalog_path in CATALOGS:
        cat_text = read(catalog_path)
        cat = json.loads(cat_text) if cat_text else {"strings": {}}
        rel = catalog_path.relative_to(ROOT).as_posix()
        for lang in LANGS:
            keys_missing = {
                key for key, entry in cat.get("strings", {}).items()
                if entry.get("shouldTranslate") is not False and not _is_translated(entry, lang)
            }
            if keys_missing:
                missing[(rel, lang)] = keys_missing
            fmt_gaps = set(apple_format_gaps(cat, lang))
            if fmt_gaps:
                formats[(rel, lang)] = fmt_gaps
    return missing, formats


def ci_check(base_ref: str) -> int:
    """CI gate, exempting a violation on either of two independent grounds:

    1. It's in the committed baseline (Tools/i18n_audit_baseline.json) — the
       248-entry backlog #540/#558's improved scanner surfaced, tracked so it
       can be closed incrementally instead of blocking the scanner fix itself.
    2. It already exists at `base_ref` — so this PR didn't cause it. A prior
       version of this gate audited the whole tree unconditionally, ignoring
       base_ref entirely: a transient regression on `base_ref` itself (e.g. a
       release generating a raw literal, #514) then red-flagged every open PR
       whose diff never touched the offending file, and those PRs stayed red
       until they got a fresh push, because a GitHub `pull_request` workflow
       doesn't re-run just because the base branch changed. The baseline
       alone doesn't cover this case — it's a fixed snapshot, so a *new*
       regression on main after the snapshot was taken would still red-flag
       every unrelated PR until someone updates the baseline. Diffing against
       `base_ref` closes that gap: a violation already present there isn't
       this PR's fault regardless of whether it made it into the baseline,
       so a main-side regression is self-contained to whoever caused it
       instead of spreading.

    Locale-gap and format-mismatch checks aren't in the baseline (it only
    tracks hardcoded literals) — the base_ref diff is their only exemption,
    which is sufficient since that backlog is fully closed today.
    """
    base_read = ref_reader(base_ref)
    failed = False
    baseline = load_baseline()

    print(f"--- Android: no new hardcoded UI copy or focus-locale gaps vs {base_ref} ---")
    cur_android = scan_android()
    android_found = {(p, lit) for p, _line, lit in cur_android}
    base_android_keys = {(path, literal) for path, _line, literal in scan_android(base_read)}
    exempt_android = baseline["android"] | base_android_keys
    new_android = [f for f in cur_android if (f[0], f[2]) not in exempt_android]
    if new_android:
        failed = True
        print(f"FAIL {len(new_android)} new hardcoded literal(s):")
        for path, line, literal in new_android[:30]:
            print(f"  {path}:{line}: {literal!r}")
    else:
        note = f" ({len(android_found)} pre-existing, tracked in the baseline or on {base_ref})" if android_found else ""
        print(f"  OK no new hardcoded literals{note}")
    android_fixed = baseline["android"] - android_found
    if android_fixed:
        print(f"  {len(android_fixed)} baseline entr(y/ies) no longer found — run --update-baseline to shrink the backlog")

    cur_gaps = android_strings_xml_gaps()
    base_gaps = android_strings_xml_gaps(base_read)
    cur_formats = android_format_gaps()
    base_formats = android_format_gaps(base_read)
    for lang in LANGS:
        new_gap = sorted(cur_gaps.get(lang, set()) - base_gaps.get(lang, set()))
        if new_gap:
            failed = True
            locale_dir = ANDROID_LOCALE_DIRS[lang]
            print(f"FAIL {locale_dir}/strings.xml has {len(new_gap)} new missing key(s): {new_gap[:30]}")
        else:
            locale_dir = ANDROID_LOCALE_DIRS[lang]
            print(f"  OK {locale_dir}/strings.xml")
        new_fmt = sorted(set(cur_formats.get(lang, [])) - set(base_formats.get(lang, [])))
        if new_fmt:
            failed = True
            locale_dir = ANDROID_LOCALE_DIRS[lang]
            print(f"FAIL {locale_dir}/strings.xml has {len(new_fmt)} new format mismatch(es): {new_fmt[:30]}")

    edge = android_edge_whitespace()
    if edge:
        failed = True
        for locale_dir, keys in edge.items():
            print(f"FAIL {locale_dir}/strings.xml has {len(keys)} string(s) whose edge whitespace "
                  f"AAPT2 strips: {sorted(keys)[:30]}")
    else:
        print("  OK no string resource leans on edge whitespace")

    concatenations = android_ui_string_concatenations()
    if concatenations:
        failed = True
        print(f"FAIL {len(concatenations)} localized Android string(s) are concatenated in code:")
        for path, line, key in concatenations[:30]:
            print(f"  {path}:{line}: {key}")
    else:
        print("  OK no localized Android string is assembled by concatenation")

    print(f"\n--- Apple: no new un-extracted UI copy or focus-locale gaps vs {base_ref} ---")
    cur_ios, _cur_ios_lang_gaps = scan_ios()
    ios_found = {(p, lit) for p, _line, lit in cur_ios}
    base_ios_keys = {(path, literal) for path, _line, literal in scan_ios(base_read)[0]}
    exempt_ios = baseline["ios"] | base_ios_keys
    new_ios = [f for f in cur_ios if (f[0], f[2]) not in exempt_ios]
    if new_ios:
        failed = True
        print(f"FAIL {len(new_ios)} new literal(s) absent from their target catalog:")
        for path, line, literal in new_ios[:30]:
            print(f"  {path}:{line}: {literal!r}")
    else:
        note = f" ({len(ios_found)} pre-existing, tracked in the baseline or on {base_ref})" if ios_found else ""
        print(f"  OK no new un-extracted literals{note}")
    ios_fixed = baseline["ios"] - ios_found
    if ios_fixed:
        print(f"  {len(ios_fixed)} baseline entr(y/ies) no longer found — run --update-baseline to shrink the backlog")
    allowance = extra_locale_allowance()
    extra_apple_gaps: dict[str, int] = {}
    cur_missing, cur_fmt = apple_missing_and_format_gaps()
    base_missing, base_fmt = apple_missing_and_format_gaps(base_read)
    for _dirs, catalog_path in CATALOGS:
        rel = catalog_path.relative_to(ROOT).as_posix()
        # #844: count the shipped locales OUTSIDE the focus set while the catalog is already parsed,
        # and gate them below. Reloading each catalog for a second pass wasted a full re-parse of a
        # 3255-string file. Deliberately disk-based like the rest of this ratchet (not base_ref-diffed
        # like the LANGS check below): the allowance file is already the mechanism that keeps a main-side
        # change here from spreading to unrelated PRs, by tracking a target count instead of demanding
        # zero, so it doesn't need base_ref's protection on top.
        cat = load_catalog(catalog_path)
        for extra in sorted(shipped_apple_langs(cat) - set(LANGS)):
            extra_apple_gaps[f"{rel}:{extra}"] = sum(
                1 for v in cat.get("strings", {}).values()
                if v.get("shouldTranslate") is not False and not _is_translated(v, extra)
            )
            # COVERAGE for these locales is ratcheted, because they carry inherited gaps that would
            # red-check every open PR. FORMAT is not: a specifier the translation drops or invents is
            # a runtime substitution bug, not a gap, and it is exactly as broken in Russian as in
            # German. Checking it only for LANGS left zh, it, ru and pl free to ship a dropped `%@`
            # through a green board, which is how `%lld app%@ on` and `%lld frame%@ captured this
            # session.` kept a Russian mismatch each for as long as they existed. Zero tolerance
            # here is affordable because the count across every catalogue and every locale is now 0.
            extra_format_gaps = apple_format_gaps(cat, extra)
            if extra_format_gaps:
                failed = True
                print(f"FAIL {catalog_path.relative_to(ROOT)} {extra}: "
                      f"{len(extra_format_gaps)} format mismatch(es): {extra_format_gaps[:10]}")
        for lang in LANGS:
            key = (rel, lang)
            new_missing = sorted(cur_missing.get(key, set()) - base_missing.get(key, set()))
            if new_missing:
                failed = True
                print(f"FAIL {rel} {lang}: {len(new_missing)} new missing translation(s): {new_missing[:30]}")
            else:
                print(f"  OK {rel} {lang}")
            new_fmt_gap = sorted(cur_fmt.get(key, set()) - base_fmt.get(key, set()))
            if new_fmt_gap:
                failed = True
                print(f"FAIL {rel} {lang}: {len(new_fmt_gap)} new format mismatch(es): {new_fmt_gap[:10]}")

    # A key that EXISTS in a language still says nothing about whether it was TRANSLATED. This section is
    # the difference between "complete" and "translated": it counts localizations whose value is the
    # English source verbatim, on BOTH platforms. See `echoed_translation_counts`.
    print("\n--- Translations that are still the English source (ratcheting allowance) ---")
    echo_failed = False
    echoes = echoed_translation_counts()
    echo_allowed = echo_allowance()
    echo_improved: list[str] = []
    for target in sorted(set(echoes) | set(echo_allowed)):
        found = echoes.get(target, 0)
        allowed = echo_allowed.get(target, 0)
        if found > allowed:
            failed = True
            echo_failed = True
            print(f"FAIL {target}: {found} untranslated echo(es) exceeds the allowance of {allowed}")
        elif found < allowed:
            echo_improved.append(f"{target}: {allowed} -> {found}")
    for line in echo_improved:
        print(f"  IMPROVED {line}")
    if echo_improved:
        print(f"  Lower these in {ECHO_BASELINE_PATH.relative_to(ROOT)} to lock the gain in.")
    if not echo_failed and not echo_improved:
        print(f"  OK no new English-only translations ({sum(echoes.values())} tracked, ratcheting down)")

    # #844: every OTHER shipped locale, gated against a ratcheting allowance. LANGS above stays at zero
    # tolerance; these carry real pre-existing debt (StrandDesign ships 14 of 95 Italian), so the gate
    # blocks GROWTH rather than demanding the backlog be cleared before anyone can merge.
    print("\n--- Locales beyond the focus set: no NEW gaps (ratcheting allowance) ---")
    # Local, NOT the global `failed`: an earlier section failing (a German string, an un-extracted
    # literal) must not silence this section's own verdict. Reporting nothing here reads as "did not
    # run", which is the worst thing a gate can say to someone trying to understand a red build.
    locale_failed = False
    improved: list[str] = []
    seen_targets: set[str] = set()
    for target, missing in sorted(extra_apple_gaps.items()):
        seen_targets.add(target)
        allowed = allowance.get(target, 0)
        if missing > allowed:
            failed = True
            locale_failed = True
            print(f"FAIL {target}: missing={missing} exceeds the allowance of {allowed}")
        elif missing < allowed:
            improved.append(f"{target}: {allowed} -> {missing}")
    base_path = ROOT / "android/app/src/main/res/values/strings.xml"
    base_keys = android_required_keys(base_path.read_text(encoding="utf-8"))
    for locale_dir in shipped_android_locale_dirs():
        if locale_dir in ANDROID_LOCALE_DIRS.values():
            continue   # already hard-gated above
        lang_path = ROOT / f"android/app/src/main/res/{locale_dir}/strings.xml"
        lang_keys = set(re.findall(r'<(?:string|plurals) name="([^"]+)"', lang_path.read_text(encoding="utf-8")))
        missing = len(base_keys - lang_keys)
        target = f"{locale_dir}/strings.xml"
        seen_targets.add(target)
        allowed = allowance.get(target, 0)
        if missing > allowed:
            failed = True
            locale_failed = True
            print(f"FAIL {target}: missing={missing} exceeds the allowance of {allowed}")
        elif missing < allowed:
            improved.append(f"{target}: {allowed} -> {missing}")
    # An allowance for a target that no longer exists (locale removed, catalog dropped) can never be
    # satisfied and silently inflates the tracked total, so surface it rather than let it rot.
    for stale in sorted(set(allowance) - seen_targets):
        print(f"  STALE {stale} is no longer present — drop it from {EXTRA_LOCALE_BASELINE_PATH.name}.")
    for line in improved:
        print(f"  IMPROVED {line}. Lower it in {EXTRA_LOCALE_BASELINE_PATH.name}.")
    if not locale_failed:
        tracked = sum(allowance.values())
        print(f"  OK no new gaps in the non-focus locales ({tracked} tracked, ratcheting down)")

    return 1 if failed else 0


def catalog_summary() -> None:
    print("\n--- Apple catalogs: translated-key coverage (existing keys, any source) ---")
    for _dirs, catalog_path in CATALOGS:
        cat = load_catalog(catalog_path)
        strings = cat.get("strings", {})
        total = len(strings)
        line = f"{catalog_path.relative_to(ROOT)} ({total} keys):"
        # #844: report every locale the catalog actually ships, not just the focus four. Showing only
        # LANGS is very likely WHY the drift went unnoticed for so long — this summary read 100% across
        # the board while `it` sat at 14 of 95. The gate and the human-readable view must see the same
        # set, or the view quietly reassures you about languages nobody is checking.
        for lang in sorted(set(LANGS) | shipped_apple_langs(cat)):
            missing = 0
            for v in strings.values():
                if v.get("shouldTranslate") is False:
                    continue
                # Via `_is_translated`, NOT a bare `localizations[lang].stringUnit.state` read: a
                # pluralised entry keeps its units under `variations.plural.<category>.stringUnit`, so the
                # flat lookup returns None and scores a fully-translated plural as a gap. That is the exact
                # trap `_string_units` was written for, and this summary was the one caller still falling
                # into it — reporting de/es/fr/pt-PT missing=4 and pl missing=5 on the Strand catalog when
                # every one of those entries was translated in every form. Worse than a wrong number: it
                # sent a reader to re-translate strings that were already done, and it made Polish look
                # like the worst-covered language precisely BECAUSE it correctly carries one/few/many/other
                # where the others need only a flat unit.
                if not _is_translated(v, lang):
                    missing += 1
            line += f"  {lang} missing={missing}"
        print(" ", line)


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--platform", choices=["ios", "android", "all"], default="all")
    ap.add_argument("--full", action="store_true", help="print every finding, not just counts")
    ap.add_argument("--ci", metavar="BASE_REF", help="coverage gate: fail only on violations new vs BASE_REF or the baseline; see ci_check() docstring")
    ap.add_argument("--update-baseline", action="store_true", help="rewrite Tools/i18n_audit_baseline.json from the current hardcoded-literal scan (see load_baseline() docstring). Does NOT touch Tools/i18n_extra_locale_baseline.txt — that one is lowered by hand, so shrinking it stays a deliberate act")
    args = ap.parse_args()

    if args.update_baseline:
        write_baseline()
        return 0

    if args.ci:
        return ci_check(args.ci)

    if args.platform in ("android", "all"):
        print("=== Android: hardcoded UI literals (never localized) ===")
        findings = scan_android()
        print(f"{len(findings)} hardcoded literal(s) found under android/app/.../ui|widget")
        if args.full:
            for rel, line_no, literal in findings:
                print(f"  {rel}:{line_no}: {literal!r}")
        else:
            for rel, line_no, literal in findings[:25]:
                print(f"  {rel}:{line_no}: {literal!r}")
            if len(findings) > 25:
                print(f"  ... and {len(findings) - 25} more (use --full)")

        print("\n=== Android: string resources leaning on stripped edge whitespace ===")
        edge = android_edge_whitespace()
        if not edge:
            print("  none")
        for locale_dir, keys in edge.items():
            print(f"  {locale_dir}: {len(keys)} string(s)")
            if args.full:
                for k in sorted(keys):
                    print(f"    {k}")

        print("\n=== Android: localized resources assembled by concatenation ===")
        concatenations = android_ui_string_concatenations()
        if not concatenations:
            print("  none")
        for rel, line_no, key in concatenations:
            print(f"  {rel}:{line_no}: {key}")

        print("\n=== Android: values-<locale>/strings.xml key gaps ===")
        gaps = android_strings_xml_gaps()
        if not gaps:
            print("  none (focus locales all present and complete, or no locale dir exists)")
        for lang, keys in gaps.items():
            print(f"  {lang}: {len(keys)} gap(s)")
            if args.full:
                for k in sorted(keys):
                    print(f"    {k}")

    if args.platform in ("ios", "all"):
        print("\n=== Apple: hardcoded/un-extracted Swift literals (not in any catalog) ===")
        hardcoded, lang_gaps = scan_ios()
        print(f"{len(hardcoded)} literal(s) not present in their target's String Catalog")
        if args.full:
            for rel, line_no, literal in hardcoded:
                print(f"  {rel}:{line_no}: {literal!r}")
        else:
            for rel, line_no, literal in hardcoded[:25]:
                print(f"  {rel}:{line_no}: {literal!r}")
            if len(hardcoded) > 25:
                print(f"  ... and {len(hardcoded) - 25} more (use --full)")

        print("\n=== Apple: catalog keys present but not translated, per language ===")
        for lang in LANGS:
            entries = lang_gaps[lang]
            print(f"  {lang}: {len(entries)} gap(s)")
            if args.full:
                for e in entries:
                    print(f"    {e}")

        catalog_summary()

    return 0


if __name__ == "__main__":
    sys.exit(main())
