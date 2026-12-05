#!/usr/bin/env bash
set -euo pipefail

if [[ $# -ne 1 || ! -f $1 ]]; then
    echo "Uso: $0 <file.apk>" >&2
    exit 2
fi

sdk_dir=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
build_tools=${ANDROID_BUILD_TOOLS:-${sdk_dir:+$sdk_dir/build-tools/35.0.0}}
if [[ -z $build_tools || ! -x $build_tools/apksigner || ! -x $build_tools/aapt || ! -x $build_tools/zipalign ]]; then
    echo "Imposta ANDROID_HOME con Android SDK Build Tools 35.0.0 o ANDROID_BUILD_TOOLS con il percorso dei tool." >&2
    exit 2
fi

apk=$1
"$build_tools/apksigner" verify --verbose --print-certs "$apk"
"$build_tools/zipalign" -c -P 16 4 "$apk"
"$build_tools/aapt" dump badging "$apk" | awk '/^(package|sdkVersion|targetSdkVersion|native-code|launchable-activity):/'
if command -v sha256sum >/dev/null 2>&1; then
    sha256sum -- "$apk"
else
    shasum -a 256 -- "$apk"
fi
