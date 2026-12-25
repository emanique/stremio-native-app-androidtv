#!/bin/bash
# Puts the streaming server in the app, already compiled. server.txt has the release it comes
# from and the SHA-256 of each file.
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
RELEASE=$(sed -n 's/^release //p' "$ROOT/server.txt")
grep '^[0-9a-f]\{64\} ' "$ROOT/server.txt" | while read -r sum name; do
  abi=${name#libstream_server-}; abi=${abi%.so}
  file="$ROOT/app/src/main/jniLibs/$abi/libstream_server.so"
  if ! echo "$sum  $file" | sha256sum --check --status 2>/dev/null; then
    curl -fsSL --retry 3 -o "$file.part" "$RELEASE/$name"
    echo "$sum  $file.part" | sha256sum --check --quiet
    mv "$file.part" "$file"
  fi
  echo "$abi: ok"
done
