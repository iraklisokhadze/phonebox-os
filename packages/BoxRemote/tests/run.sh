#!/usr/bin/env bash
# Runs BoxRemote's protocol code (pairing, certificate, remote session) against a fake TV over TLS on
# localhost ports 6466/6467. Needs only a JDK.
set -euo pipefail
here="$(cd "$(dirname "$0")/.." && pwd)"
work="$(mktemp -d)"; trap 'rm -rf "$work"' EXIT
src="$here/src/os/phonebox/remote"
javac -Xlint:-options -d "$work/classes" "$src/Proto.java" "$src/ClientCert.java" "$src/AtvProtocol.java" \
    "$here/tests/os/phonebox/remote/FakeTvTest.java"
mkdir -p "$work/state"
java -cp "$work/classes" os.phonebox.remote.FakeTvTest "$work/state"
