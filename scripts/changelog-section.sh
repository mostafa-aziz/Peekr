#!/usr/bin/env bash
# Prints the CHANGELOG.md entry for one version (without its "## [x.y.z]" heading).
# Fails when there's no entry, so a release can't go out without one.
# Usage: scripts/changelog-section.sh 0.7.1 [CHANGELOG.md]
set -euo pipefail
version="${1:?usage: $0 <version> [changelog]}"
file="${2:-CHANGELOG.md}"

section="$(awk -v v="$version" '
  /^## \[/ { if (found) exit; if (index($0, "## [" v "]") == 1) { found = 1; next } }
  found { print }
' "$file")"

# Trim blank lines at the start and end.
section="$(printf '%s\n' "$section" | sed -e '/./,$!d' | sed -e ':a' -e '/^\n*$/{$d;N;ba' -e '}')"

if [ -z "$section" ]; then
  echo "CHANGELOG.md has no entry for $version. Add a \"## [$version] - $(date +%F)\" section before releasing." >&2
  exit 1
fi
printf '%s\n' "$section"
