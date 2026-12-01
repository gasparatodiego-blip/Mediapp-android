# Mediapp AI Software House — piano n8n (bozza da verificare)

Data: 2026-12-01. Documento di preparazione; **non** certifica un workflow n8n funzionante e **non** attiva automazioni.

## Obiettivo
Riutilizzare il workflow n8n esistente "Mediapp AI Coordinator" come orchestratore di agenti di sviluppo per il repository Mediapp-android. Conservare codice, dati, funzionalità e firma Android esistenti. Target: Media Hub C + cataloghi navigabili e riproduzione di contenuti autorizzati, sul modello funzionale di Veezie senza copiare codice proprietario.

## Stato verificato e incognite
- Verificati su `main`: README.md e AGENTS.md; progetto Kotlin/Compose/Media3, test Gradle, ruoli logici già descritti.
- **Non verificati**: esportazione/configurazione effettiva del workflow n8n, credenziali GitHub, errore 403, API/ambiente Codex eseguibile da n8n, stato dei branch/PR successivi, certificato Samsung e capacità di build del runner.
- Il README di `main` descrive ancora una fase MVP: verificare le PR recenti prima di basare nuove modifiche su `main`.
- Non salvare token, password, chiavi o URL contenenti credenziali in GitHub.

## Organizzazione: 20 ruoli progettati, 6–8 esecutori iniziali
| Area | Ruoli | Numero |
|---|---|---:|
| Direzione/architettura | coordinatore, architetto/integratore | 2 |
| Ricerca open source | ricercatore, revisore licenze/sicurezza | 2 |
| UI/UX | designer, sviluppatore Compose, revisore accessibilità | 3 |
| Android | navigazione, persistenza, integrazioni | 3 |
| Cataloghi/sorgenti | metadati, serie/episodi, adapter e compatibilità | 3 |
| Player | Media3, WebView/audio/sottotitoli | 2 |
| QA | unit test, strumentali, regressione/sicurezza | 3 |
| Release | CI, firma/APK | 2 |
| **Totale** | | **20** |

I ruoli non equivalgono a 20 sessioni AI attive. Iniziare con 6–8 esecutori soltanto se l'ambiente e i limiti API lo permettono; aumentare dopo misurazione di costi, errori e conflitti.

## Flusso n8n proposto
1. Trigger manuale iniziale (schedule disabilitato), carica backlog e priorità GitHub.
2. Preflight: verifica permessi GitHub read/write minimi, stato branch/PR, accesso al runner, quote e budget; in caso di 403 interrompi e segnala, senza generare nuovi token automaticamente.
3. Planner: scompone task in issue/record con `id`, owner, dipendenze, branch, criteri di accettazione e limite tentativi.
4. Ricerca obbligatoria prima del codice: confronta componenti open source, manutenzione, compatibilità Android e licenze; preferisci librerie mature a copia di codice.
5. Dispatcher: esegue soltanto task indipendenti su branch/worktree isolati tramite API/runner autorizzati. **Non assumere che n8n possa lanciare una sessione Codex senza integrazione verificata.**
6. Reviewer e QA: test Gradle, analisi statica, controlli security, screenshot reali se emulatore disponibile, regressioni player e persistenza.
7. Integration gate: un solo integratore gestisce merge/rebase, conflitti, verifica test e approvazioni; niente auto-merge se fallisce un gate.
8. Release gate: build APK, SHA-256, verifica package/versionCode e firma confrontata con certificato installato; non distribuire come aggiornabile se non verificato.
9. Report: riepilogo GitHub con esiti, blocchi, costi stimati/effettivi e link ad artifact verificati; niente dichiarazioni di successo senza evidenze.

## Contratti tra agenti
Ogni task deve avere: scopo, file posseduti, dipendenze, test richiesti, output atteso, branch dedicato, budget, timeout, massimo 2 retry automatici. Evitare modifiche simultanee agli stessi file. Errori di autenticazione, protezioni, licenze, firma e merge richiedono escalation anziché retry infinito.

## Criteri di accettazione del prodotto
- Media Hub C visibilmente diversa dal template, screenshot Android autentici, accessibilità.
- Sorgenti autorizzate: locandine, titoli, descrizioni, film/serie, stagioni/episodi, player; audio/sottotitoli solo se disponibili.
- Non promettere compatibilità universale con domini esterni; non bypassare DRM, paywall, CAPTCHA o autorizzazioni.
- Preservare libreria, preferiti, cronologia, ripresa, MP4/HLS/DASH e WebView esistenti dove implementati.
- Test unitari/strumentali e verifica APK Samsung prima di dichiarare completato.

## Checklist per la sessione n8n
- [ ] Esportare e salvare privatamente una copia del workflow esistente, senza segreti.
- [ ] Confermare versione e piano n8n, limiti di esecuzione e costo.
- [ ] Riprodurre il 403 GitHub e identificare il permesso mancante.
- [ ] Verificare un runner/API autorizzato per l'esecuzione reale di agenti Codex.
- [ ] Testare un singolo task di sola lettura end-to-end.
- [ ] Testare un task di scrittura su branch temporaneo con review.
- [ ] Provare parallelismo limitato, timeout, retry, rollback e controllo spesa.
- [ ] Attivare schedule soltanto dopo approvazione esplicita del proprietario.

## Prossima decisione
Usare questa bozza come specifica di implementazione; nessuna automazione n8n viene modificata o avviata da questo documento.
