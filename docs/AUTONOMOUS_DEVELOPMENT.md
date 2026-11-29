# Codex CLI su GitHub Actions con abbonamento ChatGPT

La PR prepara un collaudo di autenticazione senza chiavi Platform. Su una pull request gira soltanto il preflight con una CLI simulata. Il collaudo con Codex reale richiede avvio manuale sul branch predefinito di un repository privato, una credenziale autorizzata e quote già disponibili. Non apre PR, non avvia job periodici e non abilita addebiti.

## Percorso ufficiale per runner temporanei

I workspace ChatGPT Business ed Enterprise che consentono i **Codex access token** possono autenticare la CLI con `codex login --with-access-token`. Sono credenziali del workspace per automazioni fidate. La loro disponibilità dipende dal piano e dalle autorizzazioni. Il workflow usa un ambiente GitHub dedicato, installa la CLI con versione fissata prima di accedere al token e inoltra il token allo standard input. Il test parte in una directory temporanea senza contesto del repository, in sola lettura, con timeout. Gli output del login e della CLI sono soppressi e lo stato viene rimosso al termine con il logout. [Codex access token](https://learn.chatgpt.com/docs/enterprise/access-tokens)

Per gli account senza questa opzione OpenAI documenta il login OAuth e, su CI fidata, la conservazione sicura del file di autenticazione che la CLI aggiorna durante le esecuzioni. Un runner temporaneo perde quel file al termine. Un segreto statico con una copia del file non gestisce il rinnovo e può lasciare token scaduti. Questo repository non ha uno storage autorizzato per la rotazione. Il login con codice dispositivo richiede la presenza del titolare. [Autenticazione CI non interattiva](https://learn.chatgpt.com/docs/non-interactive-mode) · [Login con codice dispositivo](https://learn.chatgpt.com/docs/auth?surface=cli)

## Prima prova reale

1. Nel workspace autorizzato aprire **Workspace settings → Permissions & roles**. Il proprietario abilita **Allow users to create personal access tokens**, oppure **Allow members to use Codex access tokens**, e il permesso di usare Codex in locale, se servono.
2. Aprire [Access tokens](https://chatgpt.com/admin/access-tokens) e premere **Create**. Se compare **Scopes**, scegliere **Codex**. Usare una scadenza breve. Verificare che l'esecuzione rientri nella quota disponibile.
3. Su GitHub, dopo revisione e merge, aprire **Settings → Environments → New environment**. Creare `codex-subscription`, limitare i deployment al branch predefinito e usare **Add environment secret** per `CODEX_ACCESS_TOKEN`. Inserire il valore soltanto nella schermata GitHub.
4. Aprire **Settings → Secrets and variables → Actions → Variables → New repository variable**. Impostarla a `true` solo quando l'ambiente protetto è pronto.
5. Aprire **Actions → Mediapp Codex subscription probe → Run workflow**, scegliere il branch predefinito e premere **Run workflow**. Una verifica del preflight da sola non prova un login reale.

Solo una run che esegue il job `probe` con successo dimostra che un nuovo processo Codex può usare quella credenziale. Due cicli automatici di sviluppo richiedono un executor separato con permessi minimi, checkpoint, due commit o PR verificabili e CI collegata. La PR non configura una schedulazione di sviluppo. La prova va pianificata dopo il superamento del collaudo autenticato.
