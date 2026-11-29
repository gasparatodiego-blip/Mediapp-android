#!/usr/bin/env bash
set -euo pipefail

check_writable() {
    local label=$1 directory=$2 probe
    if probe=$(mktemp "$directory/.mediapp-write.XXXXXXXX" 2>/dev/null); then
        if printf '%s' ok > "$probe" && [[ $(cat "$probe") == ok ]]; then
            rm -f -- "$probe"
            printf '%s: YES\n' "$label"
            return 0
        fi
        rm -f -- "$probe"
    fi
    printf '%s: NO\n' "$label"
    return 1
}

check_writable 'Workspace scrivibile' "${1:-$PWD}"
check_writable 'Directory temporanea scrivibile' "${2:-${RUNNER_TEMP:-/tmp}}"
runtime_home=${CODEX_HOME:-"$HOME/.codex"}
if [[ -d "$runtime_home" ]]; then
    if [[ -w "$runtime_home" && ( ! -e "$runtime_home/installation_id" || -w "$runtime_home/installation_id" ) ]]; then
        printf '%s\n' 'Stato Codex scrivibile: POSIX CHECK OK'
    else
        printf '%s\n' 'Stato Codex scrivibile: NO'
    fi
else
    printf '%s\n' 'Directory di stato Codex: NON INIZIALIZZATA'
fi
if command -v codex >/dev/null 2>&1; then
    printf '%s\n' 'Codex CLI: PRESENTE'
else
    printf '%s\n' 'Codex CLI: ASSENTE'
fi
printf '%s\n' 'Autenticazione Cloud: NON VERIFICATA DA QUESTO SCRIPT'
printf '%s\n' 'Nuove sessioni Codex avviate: 0'
