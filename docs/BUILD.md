# Building PhoneBox OS

The build downloads the LineageOS 14.1 sources (about 40 GB with `--depth=1`), adds the Nexus 7 (2012) device,
kernel and driver repositories and this repository, and compiles a flashable zip.

## What you need

- A 64-bit Linux PC (or WSL2 on Windows) with **16 GB RAM** (8 GB plus 8 GB swap works, slowly) and **about 120 GB
  free disk**: about 40 GB of sources, 40 GB of build output and a cache.
- Docker. Android 7 needs OpenJDK 8, Python 2 and older host tools; the image in `scripts/Dockerfile` has them, so
  you do not have to change your own system.
- Time: the first build takes 2–6 hours depending on CPU. Rebuilds after small changes take minutes.

## Build

```sh
git clone <this repository> phonebox-os
cd phonebox-os

docker build -t phonebox-os-builder scripts

mkdir -p ~/phonebox-os-src ~/.ccache
docker run --rm -it \
    -v "$PWD":/phonebox-os \
    -v ~/phonebox-os-src:/src \
    -v ~/.ccache:/ccache \
    -e SRC_DIR=/src -e CCACHE_DIR=/ccache \
    phonebox-os-builder /phonebox-os/scripts/build.sh grouper
```

Use `tilapia` instead of `grouper` for the 3G model (it has a SIM slot on the back).

The result is in `out/`:

```
out/lineage-14.1-<date>-UNOFFICIAL-phonebox_grouper.zip
out/lineage-14.1-<date>-UNOFFICIAL-phonebox_grouper.zip.sha256
```

Next: [install it](INSTALL.md).

## Options

Pass them with `-e NAME=value` on `docker run`:

| Variable | Default | Effect |
|---|---|---|
| `PHONEBOX_VERSION` | the version pinned in `scripts/fetch-phonebox.sh` | PhoneBox release to include, or `latest` |
| `SKIP_SYNC=1` | off | Skip `repo sync`: use it when you only changed files in this repository |
| `JOBS` | all CPUs | Parallel jobs; lower it if the build runs out of memory |
| `BUILD_TYPE` | `userdebug` | `user` for a locked-down build without root over adb |

## What the script does

1. `scripts/fetch-phonebox.sh` downloads `PhoneBox-<version>.apk` from the PhoneBox GitHub release, checks it
   against the release's `SHA256SUMS` file and stores it as `prebuilt/PhoneBox/PhoneBox.apk`.
2. `repo init` the LineageOS 14.1 manifest, add `manifests/phonebox-os.xml` as a local manifest and `repo sync`.
3. Make sure WebView 119 was downloaded (it is stored with Git LFS).
4. Copy this repository to `vendor/phonebox` in the source tree.
5. `lunch lineage_phonebox_<device>-userdebug` and `mka bacon`.

## Troubleshooting

| Problem | Fix |
|---|---|
| `Communication error with Jack server (35)` | The image re-enables TLS 1.0 for Jack. Outside Docker, remove `TLSv1, TLSv1.1` from `jdk.tls.disabledAlgorithms` in OpenJDK 8's `java.security`. |
| `Jack ... Out of memory error` / `GC overhead limit exceeded` | Lower `JOBS`, or raise `-Xmx` in `ANDROID_JACK_VM_ARGS` in `scripts/build.sh`, then run `prebuilts/sdk/tools/jack-admin kill-server`. |
| `flex ... Aborted` | Build with `LC_ALL=C` (the script sets it). |
| `PhoneBox.apk is missing` | Run `scripts/fetch-phonebox.sh`. |
| `webview.apk is still a Git LFS pointer` | `git lfs` must be installed (it is in the image); then run the build again. |
| System image too large | The system partition is 650 MB. Add more apps to `LOCAL_OVERRIDES_PACKAGES` in `packages/BoxHome/Android.mk`. |

## Developing the home screen

`packages/BoxHome` is a plain Android 7 app without libraries. After changing it, rebuild only that app and push it:

```sh
cd ~/phonebox-os-src && source build/envsetup.sh && lunch lineage_phonebox_grouper-userdebug
rm -rf vendor/phonebox && mkdir vendor/phonebox && tar -C /phonebox-os --exclude=.git -cf - . | tar -C vendor/phonebox -xf -
mmm vendor/phonebox/packages/BoxHome
adb root && adb remount
adb push out/target/product/grouper/system/priv-app/BoxHome /system/priv-app/
adb reboot
```
