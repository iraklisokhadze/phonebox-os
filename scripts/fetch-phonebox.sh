#!/usr/bin/env bash
# Downloads the PhoneBox Android app from the official PhoneBox release on GitHub, checks it against the release's
# SHA256SUMS file and stores it as prebuilt/PhoneBox/PhoneBox.apk.
#
#   scripts/fetch-phonebox.sh            # the version pinned below
#   scripts/fetch-phonebox.sh latest     # the newest release
#   scripts/fetch-phonebox.sh 0.10.2     # a given release
set -euo pipefail

PINNED_VERSION="0.10.2"
REPO="ersinkoc/phonebox"

here="$(cd "$(dirname "$0")/.." && pwd)"
dest="$here/prebuilt/PhoneBox"
want="${1:-$PINNED_VERSION}"

if [ "$want" = latest ]; then
  # /releases/latest redirects to /releases/tag/vX.Y.Z
  url="$(curl -fsSLI -o /dev/null -w '%{url_effective}' "https://github.com/$REPO/releases/latest")"
  want="${url##*/v}"
fi
want="${want#v}"
printf '%s' "$want" | grep -Eq '^[0-9]+\.[0-9]+\.[0-9]+$' || { echo "unexpected version '$want'" >&2; exit 1; }

base="https://github.com/$REPO/releases/download/v$want"
tmp="$(mktemp -d)"; trap 'rm -rf "$tmp"' EXIT

echo "Downloading PhoneBox $want ..."
curl -fsSL --retry 3 --proto '=https' -o "$tmp/PhoneBox-$want.apk" "$base/PhoneBox-$want.apk"
curl -fsSL --retry 3 --proto '=https' -o "$tmp/SHA256SUMS.txt" "$base/SHA256SUMS-$want.txt"

expected="$(awk -v n="PhoneBox-$want.apk" '{ f = $2; sub(/^\*/, "", f); if (f == n) { print tolower($1); exit } }' "$tmp/SHA256SUMS.txt")"
actual="$(sha256sum "$tmp/PhoneBox-$want.apk" | cut -d' ' -f1)"
[ -n "$expected" ] || { echo "PhoneBox-$want.apk is not listed in the release checksums" >&2; exit 1; }
[ "$expected" = "$actual" ] || { echo "checksum mismatch for PhoneBox-$want.apk" >&2; exit 1; }

mkdir -p "$dest"
mv "$tmp/PhoneBox-$want.apk" "$dest/PhoneBox.apk"
echo "$want" > "$dest/VERSION"
echo "OK: prebuilt/PhoneBox/PhoneBox.apk is PhoneBox $want (sha256 $actual)"
