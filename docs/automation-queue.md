# Triage e CI pianificata

GitHub Actions esegue la [CI Android pianificata](../.github/workflows/android.yml) alle 03:17 UTC e il [triage](../.github/workflows/mediapp-triage.yml) alle 04:23 UTC. GitHub può ritardare le esecuzioni. Gli schedule partiranno quando i workflow saranno sul branch predefinito. Il triage effettivo accetta anche l'avvio manuale su `main`.

## Coda GitHub

Una issue entra nella coda quando chi gestisce il repository le applica una delle etichette seguenti. Se le etichette devono essere create, usare la gestione Labels di GitHub con le normali autorizzazioni del repository.

| Etichetta | Stato osservato |
| --- | --- |
| `automation:ready` | L'issue è pronta per una sessione autorizzata. |
| `automation:in-progress` | È stata presa in carico. L'etichetta non è prova di una sessione attiva. |
| `automation:blocked` | Richiede una decisione o una verifica umana. |
| `automation:done` | L'issue è nel registro delle attività chiuse. |

Il triage sceglie al massimo una candidata, con priorità a #3 e #10 qualora risultino pronte, poi in ordine di numero. Un'issue chiusa con una qualsiasi di queste etichette risulta `done`. Etichette in conflitto ed etichetta `done` su issue ancora aperta risultano `blocked`. La coda è ricostruita dalle issue e resta in sola lettura. La presa in carico e il cambio delle etichette appartengono a chi gestisce il progetto o a una sessione esplicitamente autorizzata.

## Checkpoint, limiti e ripresa

- Il job di triage sul branch principale usa un gruppo di concorrenza serializzato. Una singola esecuzione può essere in corso e GitHub può sostituire un'esecuzione in attesa. I risultati si ricalcolano dallo stato corrente delle issue e delle run, così un ciclo saltato non perde modifiche di stato.
- Il report JSON usa identificatori numerici, stati e codici motivo. Include la run di provenienza, il riferimento all'eventuale checkpoint precedente e il numero di agenti avviati, pari a zero. Il workflow ripristina l'artifact della precedente run riuscita dello stesso repository su `main`. Un artifact assente, scaduto o incompatibile porta a ricostruire il report da GitHub. Un timeout lascia disponibile il checkpoint precedente.
- Il limite è di 50 risultati per etichetta per ciclo. In caso di saturazione, rimuovere le etichette di automazione dalle issue chiuse che non servono più nel report. Ogni richiesta ha al massimo tre tentativi, timeout di rete e backoff circoscritto. Se GitHub richiede un'attesa superiore al limite, il job termina e il successivo ciclo pianificato può riprendere. La CI Android termina dopo un massimo di 35 minuti e il job di triage dopo 6 minuti, oltre alla validazione che ha un massimo di 5 minuti.
- Il job summary evidenzia nuovi blocchi della coda, due fallimenti consecutivi della CI pianificata e il primo successo dopo un fallimento. Gli alert già osservati nel checkpoint precedente non si ripetono. Un checkpoint non più disponibile può ripresentare un alert tuttora aperto. I report restano nelle run e non è configurato alcun invio di email o commenti.
- Il token effimero del job ha accesso in lettura a contenuti, issue e Actions. Il testo delle issue non entra in comandi, prompt, artifact o riepiloghi. Nessuna credenziale è salvata nel repository.

## Verifica

Sulle PR che cambiano il triage, i test simulano la coda e i due job di anteprima si passano un checkpoint artificiale con un artifact. I job di anteprima verificano il trasferimento e la ripresa, non leggono né modificano la coda reale e non avviano agenti. Dopo l'integrazione su `main`, verificare due run reali consecutive di **Mediapp triage** e confrontare `run`, `previousRun`, `recovery` e `newAlerts` nei rispettivi artifact. Le run Android pianificate pubblicano l'APK `mediapp-debug` come in CI su PR.

```sh
python3 -m unittest discover -v -s scripts/automation
```

Il triage consegna una proposta di presa in carico. Una nuova sessione Codex o un'integrazione esplicitamente autorizzata è necessaria per eseguire il task e aprire una PR.

Nel branch di integrazione i job pianificati sono abilitabili con la variabile di repository `MEDIAPP_ENABLE_SCHEDULED_CI=true`, dopo aver verificato le quote incluse. Le verifiche della PR continuano senza questa impostazione.
