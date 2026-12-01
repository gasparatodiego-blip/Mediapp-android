#!/usr/bin/env bash
set -euo pipefail

mdn_test='it.mediapp.android.PlaybackTest#playsTheMdnInteractiveVideoFromItsRenderedFrame'
results_dir=app/build/outputs/androidTest-results/connected/debug
archive_dir=app/build/ci-android-results
mkdir -p "$archive_dir"

echo "Suite Android generale"
./gradlew --no-daemon connectedDebugAndroidTest \
    "-Pandroid.testInstrumentationRunnerArguments.notClass=$mdn_test"
cp -R "$results_dir" "$archive_dir/general"

echo "Collaudo separato della pagina MDN interattiva"
status=0
./gradlew --no-daemon connectedDebugAndroidTest \
    "-Pandroid.testInstrumentationRunnerArguments.class=$mdn_test" || status=$?
if [[ -d $results_dir ]]; then
    cp -R "$results_dir" "$archive_dir/mdn"
fi
if (( status != 0 )); then
    adb devices -l || true
    free -m || true
fi
exit "$status"
