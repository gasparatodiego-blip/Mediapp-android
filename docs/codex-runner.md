# Diagnostica del runner Codex

La verifica controlla il checkout, la directory temporanea, i permessi dello stato Codex e la presenza della CLI. I job su pull request e manuali usano il token GitHub in sola lettura. Il token non autentica Codex Cloud. La verifica non legge le credenziali, non installa software e non avvia sessioni.

## Blocchi riprodotti

- **Stato in sola lettura.** Un checkout scrivibile e gli override `sqlite_home` e `log_dir` non sono sufficienti. L'avvio locale effimero apre anche `installation_id` in lettura e scrittura nella directory di stato Codex. Sul runner gestito l'operazione restituisce `EROFS`. L'esecutore deve avere uno stato Codex scrivibile in un ambiente autorizzato. [Implementazione Codex](https://github.com/openai/codex/blob/main/codex-rs/core/src/installation_id.rs)
- **Cloud HTTP 401.** La modalità ChatGPT riportata da `codex login status` indica credenziali locali presenti. `codex cloud list --limit 1 --json` rifiuta il token corrente. Il test non dimostra accesso Cloud e non va ripetuto con lo stesso token. [Autenticazione Codex](https://learn.chatgpt.com/docs/auth?surface=cli)

## Verifica su un esecutore autorizzato

Sul computer o runner privato scrivibile dell'utente, installare la CLI ufficiale e rinnovare l'accesso con `codex login` tramite OAuth ChatGPT. Su host senza browser usare `codex login --device-auth` se il login con codice dispositivo è abilitato nelle impostazioni di sicurezza o nelle autorizzazioni del workspace. Il titolare completa l'accesso e l'eventuale MFA nel browser. In Codex Cloud serve inoltre il workspace autorizzato e un ambiente configurato per il repository GitHub. Questi passaggi usano l'accesso e le quote ChatGPT già disponibili. [Login e codici dispositivo](https://learn.chatgpt.com/docs/auth?surface=cli) · [Codex Cloud](https://help.openai.com/en/articles/20001545-using-codex-cloud)

Eseguire `./scripts/check-codex-runner.sh` sul runner. Verificare `codex cloud list --limit 1 --json` solo dopo il nuovo login. Poi verificare un ciclo Codex circoscritto, con commit, PR e CI collegati al checkpoint. Il secondo ciclo deve essere partito da un trigger autorizzato dopo la conclusione del primo. Un job GitHub verde o il ripristino di un checkpoint senza avvio Codex non soddisfano questo criterio. Il controllo non abilita servizi aggiuntivi o API a pagamento.
