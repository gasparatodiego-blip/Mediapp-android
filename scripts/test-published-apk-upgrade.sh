#!/usr/bin/env bash
set -euo pipefail

if [[ $# != 2 ]]; then
    echo "Uso: $0 APK_PRECEDENTE APK_CANDIDATO" >&2
    exit 2
fi

package=it.mediapp.android
prefs=shared_prefs/mediapp_library.xml
script_dir=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
"$script_dir/check-apk-update-compatibility.sh" "$1" "$2"

mapfile -t devices < <(adb devices | awk 'NR > 1 && $2 == "device" {print $1}')
if [[ ${#devices[@]} != 1 || ${devices[0]} != emulator-* ]]; then
    echo "Il collaudo richiede un solo emulatore dedicato." >&2
    exit 2
fi
android=(adb -s "${devices[0]}")
if [[ $("${android[@]}" shell getprop ro.kernel.qemu | tr -d '\r') != 1 &&
      $("${android[@]}" shell getprop ro.boot.qemu | tr -d '\r') != 1 ]]; then
    echo "Dispositivo non riconosciuto come emulatore." >&2
    exit 2
fi
installed=$("${android[@]}" shell pm list packages | tr -d '\r')
if grep -Fxq "package:$package" <<< "$installed"; then
    echo "L’emulatore deve partire senza Mediapp installata." >&2
    exit 2
fi

scratch=$(mktemp -d)
trap 'rm -rf -- "$scratch"' EXIT
clip=https://fixture.example.org/clip.mp4
bookmark=$(printf '%s' "$clip" | sha256sum | cut -d ' ' -f 1)
cat > "$scratch/expected.xml" <<XML
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <string name="entries_v2">$clip&#9;1&#9;1&#9;1&#9;$bookmark:MP4&#9;12000&#9;Fixture MVP</string>
    <string name="sources_v1">https://archive.org/</string>
</map>
XML

launch() {
    "${android[@]}" shell am start -W -n "$package/.MainActivity" | tee "$scratch/launch.log"
    grep -Eq '^Status: ok[[:space:]]*$' "$scratch/launch.log"
    "${android[@]}" shell pidof "$package"
}

"${android[@]}" install "$1"
launch
"${android[@]}" shell am force-stop "$package"
"${android[@]}" shell -T "run-as $package sh -c 'mkdir -p shared_prefs && cat > $prefs'" < "$scratch/expected.xml"
launch
"${android[@]}" exec-out run-as "$package" cat "$prefs" > "$scratch/before.xml"
cmp "$scratch/expected.xml" "$scratch/before.xml"
"${android[@]}" shell am force-stop "$package"

"${android[@]}" install -r "$2"
launch
"${android[@]}" shell am force-stop "$package"
launch
"${android[@]}" exec-out run-as "$package" cat "$prefs" > "$scratch/after.xml"
cmp "$scratch/before.xml" "$scratch/after.xml"
"${android[@]}" shell dumpsys meminfo "$package" | awk '/TOTAL PSS:/ {print}'
echo "Aggiornamento e riapertura completati. Preferiti, libreria, cronologia, segnalibro e sorgente sintetici conservati."
