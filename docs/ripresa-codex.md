# Ripresa operativa Mediapp

Le [Issue #5](https://github.com/gasparatodiego-blip/Mediapp-android/issues/5) e [#10](https://github.com/gasparatodiego-blip/Mediapp-android/issues/10) distinguono sessioni Codex, checkpoint GitHub e job Actions. Il checkpoint in #5 contiene PR, SHA, esito CI, blocchi e prossimo lavoro eseguibile. La sessione successiva legge lo stato remoto prima di scegliere un'attività. Il lavoro resta su branch dedicati e passa per revisione.

## Ripresa pianificata

È stata configurata l’automazione **Ripresa Mediapp** con un’esecuzione giornaliera intorno alle 10:00, ora di Roma. Il primo avvio è pianificato per il 30 novembre 2026. La pianificazione risulta abilitata e indica l’ambiente Cloud in modalità ereditata. Ogni avvio è una nuova esecuzione che rilegge il checkpoint. Le sessioni e i subagenti del ciclo precedente terminano con quel ciclo. [Automazioni Codex](https://learn.chatgpt.com/docs/automations)

Il prompt autorizza un solo intervento circoscritto per ciclo, con branch dedicato, test e PR per revisione. Prima di iniziare, riconcilia stato del checkpoint, branch, PR ed esecuzioni CI per evitare doppioni. In caso di mancanza di accesso si ferma e registra il limite. In chat segnala solo blocchi decisionali, errori persistenti o milestone. L’avvio manuale tramite il connettore ha restituito 404. L’accettazione del calendario da sola non dimostra che un agente abbia lavorato.

Il collaudo **Verifica ripresa Mediapp** richiede due avvii pianificati distinti. Il primo registra un checkpoint in #10 e il secondo lo rileva e lo cita. Il collaudo verifica solo la persistenza del checkpoint. Il primo trigger ha consegnato la richiesta nel thread in corso e ha registrato il proprio [checkpoint su #10](https://github.com/gasparatodiego-blip/Mediapp-android/issues/10#issuecomment-7259613649). Per attestare l’intero ciclo di sviluppo servono inoltre PR e commit del singolo avvio, test sullo stesso SHA e prova che l’avvio seguente abbia letto il checkpoint e svolto una nuova attività. Le prove di Actions misurano la CI e il triage. La [guida della coda](automation-queue.md) descrive le etichette già predisposte e l’anteprima fra due job.

## Alternative non interattive

| Opzione | Requisiti e limiti |
| --- | --- |
| GitHub Action Codex | Trigger GitHub da default branch, accesso API autorizzato e credenziali isolate. Usare un job di generazione con checkout senza credenziali persistenti e permessi `contents: read`. Un job distinto può pubblicare una patch convalidata proponendo una PR per revisione. Evitare di passare testo di issue o log come comandi. [Action Codex](https://learn.chatgpt.com/docs/github-action) |
| Codex CLI o SDK | `codex exec` opera in modo non interattivo. L’SDK espone il recupero del thread. Serve conservare lo stato tra runner, con protezione e durata definite. [Modalità non interattiva](https://learn.chatgpt.com/docs/non-interactive-mode) · [Codex SDK](https://learn.chatgpt.com/docs/codex-sdk) |
| Agents API | Lo scheduler può inviare input a sessioni identificate. Richiede progetto, agente, ambiente e autorizzazioni. La consegna dell’input è un evento distinto dal completamento di una modifica verificata. [Automazioni Agents API](https://developers.openai.com/api/docs/guides/agents-api/sessions/automations) |

In questo ambiente non sono state rilevate chiavi API Codex/OpenAI utilizzabili e la verifica dei secret GitHub è stata respinta con HTTP 403. La configurazione presente sul repository resta sconosciuta. Il percorso con chiave API richiede un progetto e un budget autorizzati. I costi API e dei runner privati sono distinti dalla quota Codex sul piano. Limitare una attività per avvio, impostare timeout del workflow, tentativi finiti e backoff, soglia di spesa di progetto e budget Actions. [Prezzi API](https://developers.openai.com/api/docs/pricing) · [Limiti di spesa](https://help.openai.com/en/articles/9186755-managing-your-work-in-platform-with-projects) · [Fatturazione Actions](https://docs.github.com/en/actions/concepts/billing-and-usage)

Prima di attivare una seconda infrastruttura che scrive codice, usare un unico dispatcher. Il claim durevole per una futura integrazione API ha chiave repository e issue, stato, scadenza, numero di tentativi e PR associata. Acquisizione e rilascio devono essere atomici nel backend scelto. Alla scadenza rileggere branch, PR e CI prima di tentare di nuovo. Job configurato con concorrenza GitHub, limite di durata e massimo due tentativi per claim. Nessun merge automatico. I token GitHub del workflow hanno vincoli aggiuntivi nell’avvio della CI su PR generate da un bot. [Concorrenza](https://docs.github.com/en/actions/how-tos/write-workflows/choose-when-workflows-run/control-workflow-concurrency) · [GITHUB_TOKEN](https://docs.github.com/en/actions/concepts/security/github_token)

I workflow con trigger `schedule` partono dal branch predefinito dopo integrazione, con possibili ritardi di servizio. La CI già in uso sulle PR resta il gate di revisione. [Trigger Actions](https://docs.github.com/en/actions/reference/workflows-and-actions/events-that-trigger-workflows#schedule)

Nel branch di integrazione i job pianificati sono abilitabili con la variabile di repository `MEDIAPP_ENABLE_SCHEDULED_CI=true`, dopo aver verificato le quote incluse. Le verifiche della PR continuano senza questa impostazione.
