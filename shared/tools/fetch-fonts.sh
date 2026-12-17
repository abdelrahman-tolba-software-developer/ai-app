#!/usr/bin/env bash
# Produces the static font instances the Lumi design system names (Red Hat
# Display, Commissioner, Spline Sans Mono) into
# shared/src/commonMain/composeResources/font/.
#
# Usage:  shared/tools/fetch-fonts.sh
# Requires: curl, python3 with fontTools (varLib.instancer), shasum.
#
# Why instantiate instead of downloading statics: google/fonts now ships these
# three families as variable fonts only, and Compose's Font() API has no way to
# select a named instance along a `wght` axis — every weight would render at the
# file's default instance and SemiBold would be indistinguishable from Bold. So
# the script fetches the pinned VF, then pins each axis to a concrete value with
# fontTools to emit real static TTFs.
#
# The generated statics ARE committed (a clone must build offline), so this
# script is the provenance record rather than a setup step: re-run it only to
# add a weight or to refresh a family, then screenshot-compare the three mocked
# surfaces, since a face swap changes metrics on every screen at once.
# Licences land in shared/licenses/, never in composeResources/font/ — the
# resource generator treats every file in that directory as a font.
set -euo pipefail

OUT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)/src/commonMain/composeResources/font"
LIC="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)/licenses"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

REPO="https://raw.githubusercontent.com/google/fonts/main"

# <vf-path-in-google-fonts> <vf-sha256>
VARS=(
    "ofl/redhatdisplay/RedHatDisplay[wght].ttf|46c9d4c4a2415e7e72020b318f5cda2bcbc9018d78b1a67e480a76d8d6e4b379"
    "ofl/commissioner/Commissioner[FLAR,VOLM,slnt,wght].ttf|866b403dd8ab4168858e1e8fca6485eea5c3ea7b99f7342039d083f28d561912"
    "ofl/splinesansmono/SplineSansMono[wght].ttf|e20c1df32aa2f886e828cfcc81ca5c405d3f3b160990f6b892923e2e449bf525"
)

# <vf-basename-regex> <weight> <local-resource-name>
INSTANCES=(
    "RedHatDisplay|600|red_hat_display_semi_bold.ttf"
    "RedHatDisplay|700|red_hat_display_bold.ttf"
    "Commissioner|400|commissioner_regular.ttf"
    "Commissioner|500|commissioner_medium.ttf"
    "Commissioner|600|commissioner_semi_bold.ttf"
    "SplineSansMono|500|spline_sans_mono_medium.ttf"
)

mkdir -p "$OUT"

for ENTRY in "${VARS[@]}"; do
    IFS='|' read -r SRC WANT <<<"$ENTRY"
    BASE="$(basename "$SRC")"
    # Variable-font filenames carry literal [axis] brackets: curl reads those as
    # a URL glob range unless globoff (-g) is set and they are percent-encoded.
    ENC="${SRC//\[/%5B}"
    ENC="${ENC//\]/%5D}"
    echo "-> variable ${BASE}"
    if ! curl -gfsSL "${REPO}/${ENC}" -o "${TMP}/${BASE}"; then
        echo "   FAILED: ${REPO}/${ENC}" >&2
        exit 1
    fi
    GOT="$(shasum -a 256 "${TMP}/${BASE}" | cut -d' ' -f1)"
    if [ "$WANT" = "REPLACE_ME" ]; then
        echo "   unpinned VF digest: ${GOT}   (fill this into VARS[] once reviewed)"
    elif [ "$GOT" != "$WANT" ]; then
        echo "   VF DIGEST MISMATCH: got ${GOT} want ${WANT}" >&2
        exit 1
    else
        echo "   VF ok ${GOT}"
    fi
done

# Licences travel with the binaries they cover.
mkdir -p "$LIC"
for DIR in redhatdisplay commissioner splinesansmono; do
    curl -gfsSL "${REPO}/ofl/${DIR}/OFL.txt" -o "${LIC}/${DIR}-OFL.txt"
done

python3 - "$TMP" "$OUT" "${INSTANCES[@]}" <<'PY'
import sys
from pathlib import Path
from fontTools.ttLib import TTFont
from fontTools.varLib.instancer import instantiateVariableFont

tmp, out, *instances = sys.argv[1:]

for spec in instances:
    family, weight, name = spec.split("|")
    weight = int(weight)
    src = next(p for p in sorted(Path(tmp).glob("*.ttf")) if family in p.stem)
    font = TTFont(src)

    # Pin every axis: wght to the requested weight, all others to their default,
    # so the result carries no fvar and renders identically on Skia and platform
    # text stacks.
    axes = {a.axisTag: a.defaultValue for a in font["fvar"].axes}
    axes["wght"] = weight
    instantiateVariableFont(font, axes, inplace=True)

    for k in ("fvar", "HVAR", "MVAR", "STAT", "GVAR", "avar"):
        if k in font:
            del font[k]

    name_table = font["name"]
    style = {400: "Regular", 500: "Medium", 600: "SemiBold", 700: "Bold"}[weight]
    for pid, eid, nid in ((3, 1, 0x409), (1, 0, 0)):
        for nid_id, value in ((1, f"{src.stem.split('[')[0]} {style}"), (2, style), (16, src.stem.split('[')[0]), (17, style)):
            try:
                name_table.setName(value, nid_id, pid, eid, nid)
            except Exception:
                pass

    dest = Path(out) / name
    font.save(dest)
    print(f"   -> {name} ({weight}) {dest.stat().st_size // 1024} KB")
PY

echo "Fonts in place: ${OUT}"
ls -1 "$OUT"
