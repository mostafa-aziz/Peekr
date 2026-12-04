#!/usr/bin/env bash
# Installs Peekr on a Mac, in the folder you choose.
#
#   curl -fsSL https://raw.githubusercontent.com/mostafa-aziz/Peekr/main/scripts/install-mac.sh | bash
#       asks where to install (press Enter for /Applications)
#   curl -fsSL https://raw.githubusercontent.com/mostafa-aziz/Peekr/main/scripts/install-mac.sh | bash -s -- ~/Tools
#       installs into ~/Tools without asking
#
# Peekr updates itself wherever it's installed, as long as you can write to that folder.
# Set PEEKR_NO_OPEN=1 to install without opening Peekr afterwards.
set -euo pipefail

repo="https://github.com/mostafa-aziz/Peekr/releases/latest/download"
app="Peekr.app"

default_dir="/Applications"
[ -w "$default_dir" ] || default_dir="$HOME/Applications"

target="${1:-${PEEKR_INSTALL_DIR:-}}"
if [ -z "$target" ]; then
  # Run through "curl | bash", stdin is the script itself, so ask on the terminal directly.
  # (/dev/tty can exist without a terminal behind it, e.g. in CI, so check it really opens.)
  if { : > /dev/tty; } 2>/dev/null; then
    printf 'Install Peekr in %s? Press Enter, or type another folder: ' "$default_dir" > /dev/tty
    IFS= read -r target < /dev/tty || target=""
  fi
  target="${target:-$default_dir}"
fi
# Expand a leading ~ (it isn't expanded inside quotes or when typed at the prompt).
case "$target" in
  "~") target="$HOME" ;;
  "~/"*) target="$HOME/${target#\~/}" ;;
esac
target="${target%/}"

mkdir -p "$target" 2>/dev/null || { echo "Couldn't create $target. Pick a folder you can write to." >&2; exit 1; }
if [ ! -w "$target" ]; then
  echo "You can't write to $target, so Peekr couldn't update itself there either. Pick a folder you own, e.g. ~/Applications." >&2
  exit 1
fi
target="$(cd "$target" && pwd)"

case "$(uname -m)" in
  arm64) arch="aarch64" ;;
  x86_64) arch="amd64" ;;
  *) echo "Unsupported Mac: $(uname -m)" >&2; exit 1 ;;
esac

version="$(curl -fsSL "$repo/metadata.properties" | sed -n 's/^app\.version=//p' | tr -d '\r')"
[ -n "$version" ] || { echo "Couldn't find the latest Peekr version. Check your internet connection." >&2; exit 1; }

tmp="$(mktemp -d -t peekr)"
trap 'rm -rf "$tmp"' EXIT

echo "Downloading Peekr $version for $(uname -m) ..."
curl -fL --progress-bar -o "$tmp/peekr.zip" "$repo/peekr-$version-mac-$arch.zip"
ditto -x -k "$tmp/peekr.zip" "$tmp/unzipped"
[ -d "$tmp/unzipped/$app" ] || { echo "The download didn't contain $app." >&2; exit 1; }

if [ -d "$target/$app" ]; then
  echo "Replacing the Peekr already in $target ..."
  rm -rf "$target/$app"
fi
mv "$tmp/unzipped/$app" "$target/$app"
# Downloaded with curl, so normally not quarantined; clear it anyway so macOS doesn't block it.
xattr -r -d com.apple.quarantine "$target/$app" 2>/dev/null || true
echo "Installed Peekr $version in $target/$app"

# Another copy (e.g. from an earlier install) would also show up in Spotlight and Launchpad.
for other in "/Applications/$app" "$HOME/Applications/$app"; do
  if [ -d "$other" ] && [ "$(cd "$other" && pwd)" != "$target/$app" ]; then
    echo "Note: there's another copy at $other. To remove it: rm -rf \"$other\""
  fi
done

if [ "${PEEKR_NO_OPEN:-}" != "1" ]; then
  open "$target/$app"
fi
