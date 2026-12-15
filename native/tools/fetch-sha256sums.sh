#!/usr/bin/env bash
# Fetches the SHA256SUMS published by each prism-ml HF GGUF repo and prints a
# Kotlin snippet usable to fill `ModelFile.expectedSha256` in
# shared/src/commonMain/kotlin/com/bonsai/chat/models/ModelCatalog.kt.
#
# Usage:  native/tools/fetch-sha256sums.sh > /tmp/sums.txt
# Requires: curl. Never committed into the catalog automatically — a human
# reviews the values, then pastes them into ModelCatalog (plan: hashes as a
# single source of truth, no runtime SHA256SUMS scraping).
set -euo pipefail

REPOS=(
    "prism-ml/Ternary-Bonsai-2-2B-gguf"
    "prism-ml/Ternary-Bonsai-2-4B-gguf"
    "prism-ml/Ternary-Bonsai-2-9B-gguf"
    "prism-ml/Ternary-Bonsai-2.5-27B-gguf"
)

for REPO in "${REPOS[@]}"; do
    URL="https://huggingface.co/${REPO}/raw/main/SHA256SUMS"
    echo "// ${REPO}"
    if ! BODY="$(curl -fsSL "$URL" 2>/dev/null)"; then
        echo "//   SHA256SUMS not published for ${REPO} — leave expectedSha256 empty"
        echo
        continue
    fi
    # lines look like: "<hex>  <file>.gguf"
    while read -r HASH NAME; do
        [ -z "${HASH:-}" ] && continue
        echo "//   $NAME = \"$HASH\""
    done <<<"$BODY"
    echo
done
