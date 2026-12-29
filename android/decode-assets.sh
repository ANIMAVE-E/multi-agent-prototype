#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
find assets-b64 -name '*.b64' | while read -r f; do
  out="${f#assets-b64/}"; out="${out%.b64}"
  mkdir -p "$(dirname "$out")"
  base64 -d "$f" > "$out"
done
echo "assets decoded"
