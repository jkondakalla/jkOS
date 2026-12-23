#!/usr/bin/env bash
# Tonearm's watch app and face, made to pair with THIS launcher. Android's Data Layer connects a
# phone app only to a watch app with the same application id and signing key, so the watch side is
# the Tonearm project built again under the launcher's id. The project itself is only read.
#   build.sh <tonearm project> <out dir> [launcher id]
# Both APKs are signed with this repo's debug key, as the staging launcher is (the default id), and
# not with ~/.android's, or the two would never hear each other. They install beside the original
# Tonearm, not over it. Needs ANDROID_HOME, and a staging launcher built once (it makes the key).
set -euo pipefail
src=$1; out=$2; id=${3:-net.jkos.launcher.staging}
[[ $id =~ ^[a-z][a-z0-9_]*(\.[a-z][a-z0-9_]*)+$ ]] || { echo "not an application id: $id" >&2; exit 1; }
key="$(cd "$(dirname "$0")/../.." && pwd)/.android-home/debug.keystore"
[[ -f $key ]] || { echo "no debug key at $key: build the staging launcher first" >&2; exit 1; }
tools=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)
work=$(mktemp -d); trap 'rm -rf "$work"' EXIT
rsync -a --exclude build --exclude .gradle --exclude .kotlin --exclude phone --exclude design "$src/" "$work/"
cd "$work"
sed -i 's/, ":phone"//' settings.gradle.kts
sed -i "s/applicationId = \"com.jkos.tonearm\"/applicationId = \"$id\"/" companion/build.gradle.kts
sed -i "s/applicationId = \"com.jkos.tonearm.face\"/applicationId = \"$id.face\"/" watchface/build.gradle.kts
sed -i "s/value=\"com.jkos.tonearm.face\"/value=\"$id.face\"/" companion/src/main/AndroidManifest.xml
# A provider is <application id>/<class>: the id changes, the classes don't.
sed -i "s|^DS = .*|DS = f\"$id/{COMPANION}.complications\"|" tools/build_watchface.py
grep -q "applicationId = \"$id\"" companion/build.gradle.kts && grep -q "applicationId = \"$id.face\"" watchface/build.gradle.kts
./gradlew ${JAVA_HOME:+-Dorg.gradle.java.home="$JAVA_HOME"} -q :companion:assembleRelease :watchface:assembleDebug
# Nothing may still point at the original's providers.
if grep -q 'com\.jkos\.tonearm/' watchface/src/main/res/raw/watchface.xml; then echo "the face still names the old app" >&2; exit 1; fi
mkdir -p "$out"
sign() { "$tools/apksigner" sign --ks "$key" --ks-pass pass:android --ks-key-alias androiddebugkey --out "$2" "$1"; rm -f "$2.idsig"; }
sign companion/build/outputs/apk/release/companion-release.apk "$out/tonearm-watch-app.apk"
sign watchface/build/outputs/apk/debug/watchface-debug.apk "$out/tonearm-watch-face.apk"
