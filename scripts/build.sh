#!/usr/bin/env bash
# Builds PhoneBox OS: downloads LineageOS 14.1 and the Nexus 7 (2012) sources, adds this repository as
# vendor/phonebox and produces a zip you flash from TWRP.
#
#   scripts/build.sh [grouper|tilapia]     (default: grouper, the Wi-Fi model)
#
# Environment:
#   SRC_DIR       where the Android source tree goes (default: ~/phonebox-os-src). Needs ~120 GB free.
#   JOBS          parallel jobs (default: number of CPUs)
#   PHONEBOX_VERSION   PhoneBox release to include: a version number or "latest" (default: the pinned one)
#   SKIP_SYNC=1   do not run repo sync again (faster rebuilds after you only changed vendor/phonebox)
#   BUILD_TYPE    userdebug (default) or user
#   REPO_GROUPS   repo manifest groups (default: default,-darwin,-mips: skips macOS and MIPS prebuilts, ~5 GB)
#   CCACHE_SIZE   compiler cache size limit (default: 50G)
#
# Run it inside the Docker image from scripts/Dockerfile (see docs/BUILD.md); a modern host distribution
# will not build Android 7 out of the box.
set -euo pipefail

device="${1:-grouper}"
case "$device" in grouper|tilapia) ;; *) echo "device must be grouper or tilapia" >&2; exit 1 ;; esac

here="$(cd "$(dirname "$0")/.." && pwd)"
src="${SRC_DIR:-$HOME/phonebox-os-src}"
jobs="${JOBS:-$(nproc)}"
build_type="${BUILD_TYPE:-userdebug}"

# Android 7's prebuilt flex and other host tools break under non-C locales.
export LC_ALL=C
export USE_CCACHE=1 CCACHE_DIR="${CCACHE_DIR:-$HOME/.ccache}"
# Jack reads $USER, which a Docker container does not set.
USER="${USER:-$(id -un)}"
export USER
# Jack (the Android 7 Java compiler) needs a few GB of heap or it fails with "Out of memory error".
export ANDROID_JACK_VM_ARGS="-Dfile.encoding=UTF-8 -XX:+TieredCompilation -Xmx4g"
export JACK_SERVER_VM_ARGUMENTS="$ANDROID_JACK_VM_ARGS"

step() { printf '\n==> %s\n' "$*"; }

step "PhoneBox app"
if [ -n "${PHONEBOX_VERSION:-}" ] || [ ! -f "$here/prebuilt/PhoneBox/PhoneBox.apk" ]; then
  "$here/scripts/fetch-phonebox.sh" "${PHONEBOX_VERSION:-}"
else
  echo "using prebuilt/PhoneBox/PhoneBox.apk ($(cat "$here/prebuilt/PhoneBox/VERSION" 2>/dev/null || echo unknown version))"
fi

mkdir -p "$src"
cd "$src"

if [ "${SKIP_SYNC:-0}" != 1 ]; then
  step "LineageOS 14.1 sources in $src"
  if [ ! -d .repo ]; then
    repo init -u https://github.com/LineageOS/android.git -b cm-14.1 --depth=1 --git-lfs \
        -g "${REPO_GROUPS:-default,-darwin,-mips}"
  fi
  mkdir -p .repo/local_manifests
  cp "$here/manifests/phonebox-os.xml" .repo/local_manifests/phonebox-os.xml
  repo sync -c -j"$jobs" --force-sync --no-clone-bundle --no-tags
fi

step "WebView 119 (Git LFS)"
wv=external/chromium-webview/prebuilt/arm/webview.apk
if [ "$(stat -c %s "$wv" 2>/dev/null || echo 0)" -lt 1000000 ]; then
  (cd external/chromium-webview/prebuilt/arm && git lfs install --local && git lfs pull)
fi
[ "$(stat -c %s "$wv")" -gt 1000000 ] || { echo "$wv is still a Git LFS pointer; install git-lfs" >&2; exit 1; }

step "Patches"
# patches/<path in the source tree>/*.patch fix the upstream repositories for this build. Each repository is reset
# first, so running the build again applies them to clean sources.
while IFS= read -r dir; do
  rel="${dir#"$here/patches/"}"
  [ -d "$rel/.git" ] || [ -f "$rel/.git" ] || { echo "patches/$rel: $rel is not a repository in the tree" >&2; exit 1; }
  git -C "$rel" reset -q --hard
  git -C "$rel" clean -qfd
  for patch in "$dir"/*.patch; do
    echo "$rel: $(basename "$patch")"
    git -C "$rel" apply "$patch"
  done
done < <(find "$here/patches" -name '*.patch' -printf '%h\n' | sort -u)

step "vendor/phonebox and device/phonebox"
rm -rf vendor/phonebox
mkdir -p vendor/phonebox
# Copied, not linked: Android 7's makefile scan does not follow symlinks.
tar -C "$here" --exclude=.git --exclude=./device --exclude=./out --exclude=./patches -cf - . | tar -C vendor/phonebox -xf -
# LineageOS 14.1 finds lineage_<name> products only as device/*/<name>/lineage.mk.
rm -rf device/phonebox
mkdir -p device/phonebox
cp -R "$here"/device/phonebox_* device/phonebox/

step "Build lineage_phonebox_$device-$build_type"
# envsetup.sh and its functions (lunch, mka) read unset variables, so strict mode stays off from here on.
set +u
# shellcheck disable=SC1091
source build/envsetup.sh
lunch "lineage_phonebox_$device-$build_type"
# The tree's own ccache binary, so the size limit is set in the format the build uses.
ccache_bin=prebuilts/misc/linux-x86/ccache/ccache
[ -x "$ccache_bin" ] || ccache_bin=ccache
"$ccache_bin" -M "${CCACHE_SIZE:-50G}" >/dev/null 2>&1 || true
mka -j"$jobs" bacon

zip="$(find "out/target/product/$device" -maxdepth 1 -name "lineage-14.1-*-phonebox_$device.zip" -printf '%T@ %p\n' \
  | sort -rn | head -1 | cut -d' ' -f2-)"
[ -n "$zip" ] || { echo "no zip was produced in out/target/product/$device" >&2; exit 1; }
step "Check boot.img"
# Fails if the kernel would overwrite the ramdisk while it unpacks (the device would not boot).
python3 "$here/scripts/inspect-bootimg.py" "out/target/product/$device/boot.img"
# The Nexus 7 (2012) kernel loads SELinux policy versions up to 26; init reboots into recovery otherwise.
policyvers="$(od -A n -t u4 -j 16 -N 4 "out/target/product/$device/root/sepolicy" | tr -d ' ')"
echo "sepolicy version  $policyvers (kernel accepts 15-26)"
if [ "$policyvers" -gt 26 ]; then
  echo "ERROR: sepolicy version $policyvers is newer than the kernel can load" >&2
  exit 1
fi

# The framework must be precompiled at build time (dexpreopt); compiling it on the 1 GB tablet never finished.
bootoat="out/target/product/$device/system/framework/arm/boot.oat"
if [ ! -f "$bootoat" ]; then
  echo "ERROR: $bootoat is missing; the framework was not precompiled" >&2
  exit 1
fi
echo "boot image        $(du -h "$bootoat" | cut -f1) $bootoat"

mkdir -p "$here/out"
cp "$zip" "$here/out/"
(cd "$here/out" && sha256sum "$(basename "$zip")" > "$(basename "$zip").sha256")
step "Done: $here/out/$(basename "$zip")"
echo "Flash it from TWRP: see docs/INSTALL.md"
