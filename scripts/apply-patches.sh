#!/bin/sh
# apply-patches.sh — apply qualified patch series for a profile, fail hard on drift
# Usage: ./scripts/apply-patches.sh --profile g615-v11-csf [--mesa work/mesa]
set -eu
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
PROFILE=""; MESA="$ROOT/work/mesa"
while [ $# -gt 0 ]; do case "$1" in
  --profile) PROFILE="$2"; shift 2;;
  --mesa) MESA="$2"; shift 2;;
  *) echo "unknown arg $1" >&2; exit 2;;
esac; done
[ -n "$PROFILE" ] || { echo "--profile required" >&2; exit 2; }
ARCH="$(python3 -c "import json;print(json.load(open('$ROOT/profiles/$PROFILE.json'))['panArch'])")"
FRONTEND="$(python3 -c "import json;print(json.load(open('$ROOT/profiles/$PROFILE.json'))['frontend'])")"
SERIES="common android kbase-common app-loader wsi"
if [ "$FRONTEND" = "CSF" ]; then
  CSF_DIR="csf-v$ARCH"
  [ -d "$ROOT/patches/$CSF_DIR" ] || CSF_DIR="csf-v11"
  SERIES="$SERIES csf $CSF_DIR"
else
  SERIES="$SERIES jm-v$ARCH"
fi
# Universal ICD: jm-v9 sits on top of the csf-v11 series (v9 JM + v10-v14 CSF),
# jm-v7 (Bifrost v6/v7 kbase unblock) on top of jm-v9.
case "$PROFILE" in
  g615-v11-csf|g610-v10-csf|g720-v12-csf) SERIES="$SERIES jm-v9 jm-v7" ;;
esac
echo "profile=$PROFILE arch=$ARCH frontend=$FRONTEND series: $SERIES"
git -C "$MESA" status --porcelain | head -n 5
APPLIED=0
for fam in $SERIES; do
  for p in "$ROOT"/patches/"$fam"/*.patch; do
    [ -e "$p" ] || continue
    echo "APPLY [$fam] $(basename "$p")"
    RECOUNT=""
    if ! git -C "$MESA" apply --check "$p" 2>/dev/null; then
      RECOUNT="--recount"
    fi
    # git apply accepts shifted hunks silently; -v reports them, so fail on any offset.
    # shellcheck disable=SC2086
    if ! VOUT="$(git -C "$MESA" apply $RECOUNT --check -v "$p" 2>&1)"; then
      echo "$VOUT" >&2
      echo "PATCH-DRIFT: $p does not apply" >&2
      exit 1
    fi
    if echo "$VOUT" | grep -qiE 'offset|fuzz'; then
      echo "$VOUT" | grep -iE 'offset|fuzz|Checking' >&2
      echo "PATCH-DRIFT: $p applies only with offset/fuzz (refresh hunk headers)" >&2
      exit 1
    fi
    # shellcheck disable=SC2086
    git -C "$MESA" apply $RECOUNT "$p"
    APPLIED=$((APPLIED+1))
  done
  if [ -d "$ROOT/patches/$fam/files" ]; then
    echo "COPY [$fam] files/ -> mesa tree"
    (cd "$ROOT/patches/$fam/files" && find . -type f ! -name README -print0 | tar --null -cf - -T -) | (cd "$MESA" && tar -xf -)
  fi
done
echo "OK applied=$APPLIED profile=$PROFILE"
