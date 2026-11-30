#!/usr/bin/env python3
"""Audit Android UI copy, string resources and translations.

Run with --full for detailed findings or --ci BASE_REF for the regression gate.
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
# format-only placeholders, brand name, units).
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
    past its closing `"`, honoring backslash escapes and Kotlin string-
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


def android_strings_xml_gaps(read: Reader | None = None) -> dict[str, set[str]]:
    """Default resource keys missing from each current or required locale."""
    read = read or _disk_read
    base_path = ROOT / "android/app/src/main/res/values/strings.xml"
    # <plurals> count too: converting a hand-rolled singular/plural PAIR into one <plurals> would
    # otherwise DROP those keys out of this gate's view entirely, so a locale could silently lose them —
    # fixing the plural model must not open a coverage hole (see #540 for the same class of blind spot).
    base_keys = set(re.findall(r'<(?:string|plurals) name="([^"]+)"', read(base_path) or ""))
    gaps: dict[str, set[str]] = {}
    required_dirs = set(ANDROID_LOCALE_DIRS.values())
    for locale_dir in sorted(required_dirs | set(shipped_android_locale_dirs())):
        lang_text = read(base_path.parent.parent / locale_dir / "strings.xml")
        if lang_text is None:
            if locale_dir in required_dirs:
                gaps[locale_dir] = {"<missing strings.xml>"}
            continue
        lang_keys = set(re.findall(r'<(?:string|plurals) name="([^"]+)"', lang_text))
        missing = (base_keys - ANDROID_EXEMPT_KEYS) - lang_keys
        if missing:
            gaps[locale_dir] = missing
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
        entries = {node.attrib["name"]: node.text or "" for node in root.findall("string")}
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


def shipped_android_locale_dirs() -> list[str]:
    """Every `values-<locale>` directory on disk, not just the four in ANDROID_LOCALE_DIRS.

    `values-zh` has existed and been unchecked long enough to fall 43 keys behind (#844).
    """
    res = ROOT / "android/app/src/main/res"
    return sorted(d.name for d in res.glob("values-*") if (d / "strings.xml").exists())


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


def echoed_translation_counts() -> dict[str, int]:
    """Count translations with the same wording as the default Android resource."""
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


def echo_allowance() -> dict[str, int]:
    """Allowed untranslated echoes keyed by resource path and locale."""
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


def load_baseline() -> set[tuple[str, str]]:
    """Read grandfathered hardcoded literals by path and literal, independent of line number."""
    if not BASELINE_PATH.exists():
        return set()
    data = json.loads(BASELINE_PATH.read_text(encoding="utf-8"))
    return {(path, literal) for path, literal in data["android"]}


def write_baseline() -> None:
    android = sorted({(path, literal) for path, _line, literal in scan_android()})
    BASELINE_PATH.write_text(
        json.dumps({"android": android}, indent=2, ensure_ascii=False) + "\n",
        encoding="utf-8",
    )
    print(f"Wrote {len(android)} entries to {BASELINE_PATH.relative_to(ROOT)}")


def _disk_read(path: Path) -> str | None:
    if not path.exists():
        return None
    return path.read_text(encoding="utf-8", errors="replace")


def git_show(ref: str, rel_path: str) -> str | None:
    """File content at `ref`, or None if the path didn't exist there."""
    result = subprocess.run(
        ["git", "show", f"{ref}:{rel_path}"],
        cwd=ROOT, capture_output=True, encoding="utf-8",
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

    print(f"--- Android: no new hardcoded UI copy or locale gaps vs {base_ref} ---")
    cur_android = scan_android()
    android_found = {(p, lit) for p, _line, lit in cur_android}
    base_android_keys = {(path, literal) for path, _line, literal in scan_android(base_read)}
    exempt_android = baseline | base_android_keys
    new_android = [f for f in cur_android if (f[0], f[2]) not in exempt_android]
    if new_android:
        failed = True
        print(f"FAIL {len(new_android)} new hardcoded literal(s):")
        for path, line, literal in new_android[:30]:
            print(f"  {path}:{line}: {literal!r}")
    else:
        note = f" ({len(android_found)} pre-existing, tracked in the baseline or on {base_ref})" if android_found else ""
        print(f"  OK no new hardcoded literals{note}")
    android_fixed = baseline - android_found
    if android_fixed:
        print(f"  {len(android_fixed)} baseline entr(y/ies) no longer found — run --update-baseline to shrink the backlog")

    cur_gaps = android_strings_xml_gaps()
    base_gaps = android_strings_xml_gaps(base_read)
    cur_formats = android_format_gaps()
    base_formats = android_format_gaps(base_read)
    for locale_dir in sorted(set(shipped_android_locale_dirs()) | set(ANDROID_LOCALE_DIRS.values())):
        new_gap = sorted(cur_gaps.get(locale_dir, set()) - base_gaps.get(locale_dir, set()))
        if new_gap:
            failed = True
            print(f"FAIL {locale_dir}/strings.xml has {len(new_gap)} new missing key(s): {new_gap[:30]}")
        else:
            print(f"  OK {locale_dir}/strings.xml")
    for lang in LANGS:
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

    # Identical English wording can indicate a missing translation even when the key exists.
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

    return 1 if failed else 0


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--full", action="store_true", help="print every finding, not just counts")
    ap.add_argument("--ci", metavar="BASE_REF", help="coverage gate: fail only on violations new vs BASE_REF or the baseline; see ci_check() docstring")
    ap.add_argument("--update-baseline", action="store_true", help="rewrite Tools/i18n_audit_baseline.json from the current hardcoded-literal scan (see load_baseline() docstring).")
    args = ap.parse_args()

    if args.update_baseline:
        write_baseline()
        return 0

    if args.ci:
        return ci_check(args.ci)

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
        print("  all checked locales are complete")
    for lang, keys in gaps.items():
        print(f"  {lang}: {len(keys)} gap(s)")
        if args.full:
            for k in sorted(keys):
                print(f"    {k}")


    return 0


if __name__ == "__main__":
    sys.exit(main())
