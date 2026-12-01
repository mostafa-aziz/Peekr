#!/usr/bin/env bash
# Fails if an APK isn't 16 KB page-size safe.
# Peekr's promise is stronger than alignment: it ships no native code at all,
# so any .so in the sample APKs means a dependency pulled one in.
#
# Usage: scripts/check-16kb.sh path/to/app.apk [more.apk ...]
set -euo pipefail

sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
[ -n "$sdk" ] || { echo "ANDROID_HOME is not set" >&2; exit 1; }
build_tools="$(ls -d "$sdk"/build-tools/* | sort -V | tail -1)"
zipalign="$build_tools/zipalign"
[ -x "$zipalign" ] || zipalign="$build_tools/zipalign.exe"

status=0
for apk in "$@"; do
  echo "== $apk"
  libs="$(unzip -Z1 "$apk" | grep -E '\.so$' || true)"
  if [ -n "$libs" ]; then
    echo "FAIL: native libraries found:"
    echo "$libs" | sed 's/^/  /'
    status=1
  else
    echo "OK: no native libraries"
  fi
  if "$zipalign" -c -P 16 4 "$apk" > /dev/null; then
    echo "OK: zipalign -P 16 verification passed"
  else
    echo "FAIL: zipalign -P 16 verification failed"
    status=1
  fi
done
exit $status
