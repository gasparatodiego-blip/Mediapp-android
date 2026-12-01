#!/usr/bin/env bash
set -euo pipefail

if [[ $# != 2 || ! -f $1 || ! -f $2 ]]; then
    echo "Uso: $0 APK_PRECEDENTE APK_CANDIDATO" >&2
    exit 2
fi

sdk_dir=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
build_tools=${ANDROID_BUILD_TOOLS:-${sdk_dir:+$sdk_dir/build-tools/35.0.0}}
if [[ -z $build_tools || ! -x $build_tools/apksigner || ! -x $build_tools/aapt ]]; then
    echo "Configura Android SDK Build Tools 35.0.0." >&2
    exit 2
fi
previous_certificate=$("$build_tools/apksigner" verify --print-certs "$1" | awk '/^Signer #[0-9]+ certificate SHA-256 digest:/ {print $NF}' | sort)
candidate_certificate=$("$build_tools/apksigner" verify --print-certs "$2" | awk '/^Signer #[0-9]+ certificate SHA-256 digest:/ {print $NF}' | sort)
previous_manifest=$("$build_tools/aapt" dump badging "$1" | awk '/^package: / {print}')
candidate_manifest=$("$build_tools/aapt" dump badging "$2" | awk '/^package: / {print}')
pattern="^package: name='([^']+)' versionCode='([0-9]+)'"
if [[ ! $previous_manifest =~ $pattern ]]; then exit 2; fi
previous_package=${BASH_REMATCH[1]}
previous_version=${BASH_REMATCH[2]}
if [[ ! $candidate_manifest =~ $pattern ]]; then exit 2; fi
if [[ -z $previous_certificate || $previous_certificate != "$candidate_certificate" ||
      $previous_package != "${BASH_REMATCH[1]}" ]] ||
      (( 10#${BASH_REMATCH[2]} < 10#$previous_version )); then
    echo "Aggiornamento incompatibile per firma, pacchetto o versione." >&2
    exit 1
fi

printf 'Firma, pacchetto %s e versionCode compatibili.\nCertificato SHA-256:\n%s\n' "$previous_package" "$candidate_certificate"
