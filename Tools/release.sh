#!/usr/bin/env bash
# ─────────────────────────────────────────────────────────────────────────────
# release.sh — cut a NOOP release on BOTH forges.
# Run after building and signing the Android APKs.
#
#   Tools/release.sh <version> <apk> [<apk> ...] [-- "release notes"]
#   e.g. Tools/release.sh 12.1.0 dist/NOOP-v12.1.0-android.apk -- "Release notes."
#
# GitHub is CANONICAL — the release is created there FIRST (ryanbr/noop, marked
# --latest). The self-hosted Forgejo is published SECOND as a mirror by handing
# the same args straight to forgejo-release.sh. A Forgejo failure is tolerated:
# it warns but does NOT abort or fail the run, because the GitHub release already
# succeeded.
#
# Same args as forgejo-release.sh: <version> <asset...> [-- notes].
# Idempotent: re-running clobbers the release's assets (and edits the title/notes)
# rather than erroring on an existing tag.
#
# GitHub token from ~/.config/noop/gh_token. Forge token handled by forgejo-release.sh.
# No secret ever appears on a command line.
# ─────────────────────────────────────────────────────────────────────────────
set -uo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"

# canonical GitHub mirror coordinates (override via env if ever needed)
GH_REPO="${GH_REPO:-ryanbr/noop}"

VER="${1:?usage: release.sh <version> <apk...> [-- notes]}"; shift
TAG="v$VER"
NOTES="NOOP $TAG — see CHANGELOG.md."
ASSETS=()
# split args into assets + optional "-- notes".
while [ $# -gt 0 ]; do
  if [ "$1" = "--" ]; then shift; NOTES="${1:-$NOTES}"; break; fi
  ASSETS+=("$1"); shift
done

# #736: release notes credit third-party contributors by @handle, not display name — a plain name
# neither notifies them nor links anywhere. Nothing here can know who contributed, so this only
# nudges when the notes carry no handle at all (the default stub never does). Non-fatal by design:
# a hotfix release with no outside contributions is legitimate, and re-running refreshes the notes.
#
# A bare `*@*` glob would count an email address as a credit, silencing the nudge on notes that credit
# nobody; require an @ that is NOT preceded by an email local-part character. `=~` is bash 3.2-safe.
NOTES_HANDLE_RE='(^|[^A-Za-z0-9._%+-])@[A-Za-z0-9]'
if [[ ! "$NOTES" =~ $NOTES_HANDLE_RE ]]; then
  # The tag is created by `gh release create` further down, so the latest tag right now is the PREVIOUS
  # release — exactly the point to collect contributors since. Fall back to a placeholder in a bare repo.
  PREV_TAG="$(git describe --tags --abbrev=0 2>/dev/null || echo '<previous-tag>')"
  echo "  note: these notes credit no @handle (#736) — Tools/release-contributors.sh $PREV_TAG"
  echo "        re-run release.sh with -- \"<notes>\" to refresh them; publishing is idempotent"
fi

if [ "${#ASSETS[@]}" -eq 0 ]; then
  echo "At least one Android APK is required." >&2
  exit 1
fi
for apk in "${ASSETS[@]}"; do
  if [[ "$apk" != *.apk || ! -f "$apk" ]]; then
    echo "Expected an existing Android APK: $apk" >&2
    exit 1
  fi
done

# ── 1. GitHub (canonical) ────────────────────────────────────────────────────
GH_TOKEN_FILE="$HOME/.config/noop/gh_token"
[ -f "$GH_TOKEN_FILE" ] || { echo "missing $GH_TOKEN_FILE" >&2; exit 1; }
command -v gh >/dev/null 2>&1 || { echo "gh CLI not found on PATH" >&2; exit 1; }

# ── Cadence guard (anti-suspension safeguard — see docs/SAFEGUARDS.md) ────────
# GitHub once auto-flagged this account for activity that looked bot-like — a
# rapid BURST of releases (its Acceptable Use Policy bars "excessive automated
# bulk activity"). Releases should be BATCHED, not drip-shipped one tiny fix at
# a time. This refuses to publish if we've already cut several today, or one was
# just published, UNLESS you deliberately override — so a burst is always a
# conscious choice, never an accident. Tunable: CADENCE_LIMIT, CADENCE_MIN_GAP_MIN.
CADENCE_LIMIT="${CADENCE_LIMIT:-3}"                 # releases/day before the gate trips
CADENCE_MIN_GAP_MIN="${CADENCE_MIN_GAP_MIN:-20}"    # minutes that must pass since the last
if [ "${ALLOW_RAPID_RELEASE:-0}" != "1" ]; then
  _rel_json="$(GH_TOKEN="$(cat "$GH_TOKEN_FILE")" gh api "repos/$GH_REPO/releases?per_page=20" 2>/dev/null || echo '[]')"
  _today="$(date -u +%Y-%m-%d)"
  _count_today="$(printf '%s' "$_rel_json" | python3 -c "import sys,json
try: d=json.load(sys.stdin)
except Exception: d=[]
print(sum(1 for r in d if str(r.get('created_at','')).startswith('$_today') and not r.get('draft')))" 2>/dev/null || echo 0)"
  _gap_min="$(printf '%s' "$_rel_json" | python3 -c "import sys,json,datetime
try: d=json.load(sys.stdin)
except Exception: d=[]
pub=[r['created_at'] for r in d if r.get('created_at') and not r.get('draft')]
if not pub: print(99999)
else:
  last=max(datetime.datetime.strptime(p,'%Y-%m-%dT%H:%M:%SZ') for p in pub)
  print(int((datetime.datetime.utcnow()-last).total_seconds()//60))" 2>/dev/null || echo 99999)"
  if [ "${_count_today:-0}" -ge "$CADENCE_LIMIT" ] || [ "${_gap_min:-99999}" -lt "$CADENCE_MIN_GAP_MIN" ]; then
    echo "────────────────────────────────────────────────────────────────────" >&2
    echo "⛔ CADENCE GUARD — refusing to publish $TAG." >&2
    echo "   ${_count_today} release(s) already today; last one ${_gap_min} min ago." >&2
    echo "   Rapid release bursts are what tripped GitHub's abuse filter before." >&2
    echo "   BATCH the fixes into one release and space them out. If this release" >&2
    echo "   is genuinely warranted right now, re-run with:  ALLOW_RAPID_RELEASE=1" >&2
    echo "────────────────────────────────────────────────────────────────────" >&2
    exit 2
  fi
fi

echo "→ release $TAG on GitHub $GH_REPO (canonical)"
GH_OK=1
if GH_TOKEN="$(cat "$GH_TOKEN_FILE")" \
   gh release view "$TAG" --repo "$GH_REPO" >/dev/null 2>&1; then
  # idempotent: release already exists → refresh notes + clobber assets
  echo "  release exists — refreshing notes + clobbering assets"
  GH_TOKEN="$(cat "$GH_TOKEN_FILE")" \
    gh release edit "$TAG" --repo "$GH_REPO" \
      --title "NOOP $TAG" --notes "$NOTES" --latest >/dev/null \
    || { echo "  ⚠ gh release edit failed" >&2; GH_OK=0; }
  GH_TOKEN="$(cat "$GH_TOKEN_FILE")" \
    gh release upload "$TAG" "${ASSETS[@]}" --repo "$GH_REPO" --clobber \
    || { echo "  ⚠ gh release upload failed" >&2; GH_OK=0; }
else
  GH_TOKEN="$(cat "$GH_TOKEN_FILE")" \
    gh release create "$TAG" "${ASSETS[@]}" --repo "$GH_REPO" \
      --title "NOOP $TAG" --notes "$NOTES" --latest \
    || { echo "  ⚠ gh release create failed" >&2; GH_OK=0; }
fi
[ "$GH_OK" = 1 ] \
  && echo "✓ $TAG on GitHub: https://github.com/$GH_REPO/releases/tag/$TAG" \
  || echo "✗ GitHub release for $TAG had errors (see above)" >&2

# ── 2. Forgejo mirror (best-effort; never aborts) ────────────────────────────
echo "→ mirroring $TAG to Forgejo"
if [ -x "$HERE/forgejo-release.sh" ]; then
  if "$HERE/forgejo-release.sh" "$VER" "${ASSETS[@]}" -- "$NOTES"; then
    :  # forgejo-release.sh prints its own success line
  else
    echo "  ⚠ Forgejo mirror failed (non-fatal — GitHub is canonical)" >&2
  fi
else
  echo "  ⚠ $HERE/forgejo-release.sh not found/executable — skipping mirror" >&2
fi

# exit reflects the canonical (GitHub) outcome only
[ "$GH_OK" = 1 ]
