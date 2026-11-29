# Istruzioni operative per Codex

Obiettivo: sviluppare un'app Android originale, testabile e mantenibile, seguendo i requisiti in README.md.

## Ruoli logici (non processi già attivi)
1. PM: pianificazione, issue, criteri di accettazione.
2. Architetto: modularità, stack, decisioni documentate.
3. Android: Kotlin, Compose, navigazione, persistenza.
4. Integrazioni: API autorizzate, NAS, Jellyfin, Telegram e servizi esterni.
5. Player: AndroidX Media3, formati, sottotitoli, ripresa.
6. QA: test unitari, strumentali, regressione.
7. DevOps/Sicurezza: CI, dipendenze, segreti, privacy.

## Regole obbligatorie
- Prima di codificare, analizzare GitHub, documentazione ufficiale e feedback pubblici; documentare fonti, licenze e limiti in docs/research.md.
- Analizzare Veezie soltanto tramite osservazione e reverse engineering lecito, senza copiare codice proprietario o aggirare protezioni.
- Non incorporare credenziali, token Telegram o chiavi API nel repository.
- Non distribuire contenuti non autorizzati né aggirare DRM o restrizioni di accesso.
- Lavorare su branch dedicati, aprire PR, eseguire test e richiedere revisione prima del merge.
- Non dichiarare funzionante una feature finché non è stata compilata e testata.
- Priorità: Android MVP, non iOS.
