#!/usr/bin/env bash
# Builds the native release APK with the local JDK/Android SDK when present.
set -euo pipefail
cd "$(dirname "$0")/.."

if [ -x /tmp/tools/jdk/bin/java ]; then
  export JAVA_HOME=/tmp/tools/jdk
  export ANDROID_HOME=/tmp/tools/sdk
  export ANDROID_SDK_ROOT=/tmp/tools/sdk
  export PATH="/tmp/tools/jdk/bin:/tmp/tools/sdk/platform-tools:$PATH"
fi

if [ ! -f gradle/wrapper/gradle-wrapper.jar ]; then
  echo "Gradle wrapper jar is missing. Run: gradle wrapper --gradle-version 8.11.1" >&2
  exit 1
fi

chmod +x ./gradlew
./gradlew --no-daemon assembleRelease
APK_DIR="app/build/outputs/apk/release"
mapfile -t APKS < <(find "$APK_DIR" -maxdepth 1 -type f -name '*.apk' | sort)
if [ "${#APKS[@]}" -ne 1 ]; then
  echo "Expected exactly one APK in $APK_DIR, found ${#APKS[@]}" >&2
  printf '%s\n' "${APKS[@]}" >&2
  exit 1
fi
echo "APK_PATH=${APKS[0]}"
sha256sum "${APKS[0]}"
