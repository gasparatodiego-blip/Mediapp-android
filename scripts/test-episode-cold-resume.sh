#!/usr/bin/env bash
set -euo pipefail

if [[ "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" != 1 ]]; then
    echo 'Select an Android emulator with ANDROID_SERIAL before running this test.' >&2
    exit 1
fi

test_case='it.mediapp.android.CatalogJourneyTest#resumesAnEpisodeAlternativeFromHistory'
runner='it.mediapp.android.test/androidx.test.runner.AndroidJUnitRunner'
output=$(mktemp)
trap 'rm -f "$output"' EXIT

run_phase() {
    adb shell am instrument -w -r -e class "$test_case" -e episodeResumePhase "$1" "$runner" \
        | tr -d '\r' | tee "$output"
    # am instrument can exit successfully even when its test fails.
    grep -Fxq 'OK (1 test)' "$output"
}

run_phase save
adb shell am force-stop it.mediapp.android
if adb shell pidof it.mediapp.android | grep -Eq '[0-9]'; then
    echo 'The Mediapp process is still running after force-stop.' >&2
    exit 1
fi
run_phase resume
