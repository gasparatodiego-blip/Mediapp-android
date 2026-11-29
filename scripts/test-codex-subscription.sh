#!/usr/bin/env bash
set -euo pipefail
probe_script="$(dirname "$0")/check-codex-subscription.sh"
bash -n "$probe_script"
scratch=$(mktemp -d)
trap 'rm -rf -- "$scratch"' EXIT
export RUNNER_TEMP="$scratch"
cli="$scratch/codex"
cat > "$cli" <<'STUB'
#!/usr/bin/env bash
set -euo pipefail
case "$1" in
    login)
        test "$2" = --with-access-token
        read -r token
        test "$token" = dummy-token
        printf '%s\n' "$token"
        ;;
    exec)
        test -z "${CODEX_ACCESS_TOKEN:-}"
        while [[ $# -gt 0 ]]; do
            if [[ $1 == -o ]]; then
                printf '%s\n' MEDIAPP_CODEX_PROBE_OK > "$2"
                exit 0
            fi
            shift
        done
        exit 1
        ;;
    logout)
        touch "$RUNNER_TEMP/logout-called"
        ;;
    *) exit 1 ;;
esac
STUB
chmod +x "$cli"
if CODEX_ACCESS_TOKEN= OPENAI_API_KEY= CODEX_API_KEY= "$probe_script" "$cli"; then
    exit 1
fi
if CODEX_ACCESS_TOKEN=dummy-token OPENAI_API_KEY=dummy-api-key CODEX_API_KEY= "$probe_script" "$cli"; then
    exit 1
fi
out=$(CODEX_ACCESS_TOKEN=dummy-token OPENAI_API_KEY= CODEX_API_KEY= "$probe_script" "$cli" 2>&1)
[[ $out == 'Prova Codex con credenziale del workspace riuscita.' ]]
[[ -f "$scratch/logout-called" ]]
printf '%s\n' 'Preflight simulato superato. Nessuna richiesta Codex effettuata.'
