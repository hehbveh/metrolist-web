#!/usr/bin/env bash
# Fetches the pure-Kotlin libraries that publish no Kotlin/Wasm artifacts so the web build can compile them from source.
# Versions follow what the Android, desktop and iOS builds resolve from JitPack.
set -euo pipefail

web_dir="$(cd "$(dirname "$0")/.." && pwd)"
deps_dir="$web_dir/.deps"
innertubex_rev="$(grep -E '^innerTubeXVersion=' "$web_dir/../gradle.properties" | cut -d= -f2)"

fetch() {
  local name="$1" url="$2" rev="$3"
  local dir="$deps_dir/$name"
  if [ "$(cat "$dir/.fetched-rev" 2>/dev/null || true)" = "$rev" ]; then
    return
  fi
  rm -rf "$dir"
  git init -q "$dir"
  git -C "$dir" remote add origin "$url"
  git -C "$dir" fetch -q --depth 1 origin "$rev"
  git -C "$dir" -c advice.detachedHead=false checkout -q FETCH_HEAD
  echo "$rev" > "$dir/.fetched-rev"
  echo "fetched $name @ $rev"
}

mkdir -p "$deps_dir"
fetch innertubex https://github.com/MetrolistGroup/innertubex.git "$innertubex_rev"
fetch quackjs https://github.com/MetrolistGroup/quackjs.git refs/tags/0.1.4
fetch glyphmind https://github.com/nyxiereal/glyphmind.git refs/tags/0.2.0
fetch swipe https://github.com/saket/swipe.git refs/tags/1.3.0
