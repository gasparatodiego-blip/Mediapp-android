#!/usr/bin/env bash
set -euo pipefail

if [[ -n "${OPENAI_API_KEY:-}" || -n "${CODEX_API_KEY:-}" ]]; then
    printf '%s\n' 'Chiave Platform rilevata. Prova interrotta.' >&2
    exit 1
fi
if [[ -z "${CODEX_ACCESS_TOKEN:-}" ]]; then
    printf '%s\n' 'Token Codex del workspace assente.' >&2
    exit 1
fi
cli=${1:?Percorso della CLI richiesto}
if [[ ! -x "$cli" ]]; then
    printf '%s\n' 'CLI Codex non disponibile.' >&2
    exit 1
fi

probe=$(mktemp -d "${RUNNER_TEMP:-/tmp}/mediapp-codex.XXXXXXXX")
cleanup() {
    "$cli" logout >/dev/null 2>&1 || true
    rm -rf -- "$probe"
}
trap cleanup EXIT

# Run only on a fresh hosted runner, with no repository checkout or other credentials.
if ! printf '%s\n' "$CODEX_ACCESS_TOKEN" | timeout 45s "$cli" login --with-access-token >/dev/null 2>&1; then
    printf '%s\n' 'Login Codex rifiutato o scaduto. Verificare token, workspace e permessi.' >&2
    exit 1
fi
unset CODEX_ACCESS_TOKEN
if ! timeout 90s "$cli" exec --ephemeral --sandbox read-only --skip-git-repo-check \
    -C "$probe" -o "$probe/result.txt" \
    'Rispondi soltanto MEDIAPP_CODEX_PROBE_OK. Non usare strumenti.' \
    </dev/null >/dev/null 2>&1; then
    printf '%s\n' 'Login accettato. L’esecuzione Codex non è riuscita. Verificare permessi e quota del workspace.' >&2
    exit 1
fi
if [[ $(cat "$probe/result.txt" 2>/dev/null) != MEDIAPP_CODEX_PROBE_OK ]]; then
    printf '%s\n' 'Risposta di collaudo non riconosciuta.' >&2
    exit 1
fi
printf '%s\n' 'Prova Codex con credenziale del workspace riuscita.'
