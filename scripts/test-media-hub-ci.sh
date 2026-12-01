#!/usr/bin/env bash
set -u

status=0
./gradlew --no-daemon connectedDebugAndroidTest || status=$?
adb pull /data/local/tmp/media-hub-screenshots media-hub-screenshots || true
exit "$status"
