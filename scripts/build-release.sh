#!/bin/sh
# Builds the sideload release APK signed with the release key.
# Signing values are read from ~/carlink-keys/keystore.properties (outside the repo).
# Without that file the APK is signed with the debug key.
set -e
cd "$(dirname "$0")/.."

PROPS="${CARLINK_KEYS:-$HOME/carlink-keys/keystore.properties}"
if [ -f "$PROPS" ]; then
    set -a
    . "$PROPS"
    set +a
    echo "Signing with release key: $CARLINK_KEYSTORE_FILE"
else
    echo "No $PROPS — signing with the debug key"
fi

if [ -z "$JAVA_HOME" ] && [ -d /opt/homebrew/opt/openjdk@21 ]; then
    export JAVA_HOME=/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home
fi

./gradlew assembleSideloadRelease -x ktlintCheck -x detekt "$@"

# Copy the APK with a versioned name: dist/carlink-android8-v<versionName>.apk
VERSION=$(sed -n 's/^ *versionName = "\(.*\)".*/\1/p' app/build.gradle.kts | head -1)
SRC="$HOME/.cache/gradle-builds/carlink-native/app/outputs/apk/sideload/release/app-sideload-release.apk"
mkdir -p dist
cp "$SRC" "dist/carlink-android8-v$VERSION.apk"
echo "APK: $(pwd)/dist/carlink-android8-v$VERSION.apk"
