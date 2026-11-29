# Architettura e piano MVP Android — Fase 0

Proposta per l’[Issue #1](https://github.com/gasparatodiego-blip/Mediapp-android/issues/1). Le verifiche documentali e le alternative sono in [research.md](research.md). L’MVP offre catalogo demo locale di film e serie, dettaglio e selezione episodio, player integrato con ripresa, collegamento a un server Jellyfin personale e APK debug da CI. NAS diretto, Telegram, Plex, Emby, TorBox, account Mediapp, pubblicità e referral sono fasi successive.

## Stack e confini

- Kotlin, Gradle Kotlin DSL e version catalog con versioni bloccate, Compose Material 3 e Navigation Compose. UI con ViewModel, StateFlow, raccolta lifecycle-aware e azioni unidirezionali. Lo spike iniziale fissa versioni compatibili, livello API minimo sulla base dei dispositivi target e SDK target in base ai requisiti correnti. [Architettura Android](https://developer.android.com/topic/architecture/recommendations)
- Un modulo Gradle `:app` iniziale, con package per catalogo, player, impostazioni, dati locali e Jellyfin. Repository e interfacce ai confini delle fonti, costruite esplicitamente in un punto di composizione. Separare in moduli Gradle quando tempi di build o ownership lo giustificano.
- Catalogo demo da JSON in assets, fixture video originali o autorizzate, Room per progressi demo e DataStore per preferenze prive di segreti. Foto e descrizioni di esempio con provenienza tracciata. Per Jellyfin il catalogo richiede connessione, il server è autoritativo sul progresso confermato.
- AndroidX Media3 ExoPlayer con HLS e UI integrata in Compose. Usare i decoder di piattaforma per la prima matrice e un solo proprietario del player a livello di schermata con gestione lifecycle, audio focus e rilascio risorse. La riproduzione è in primo piano nell’MVP. [Formati Media3](https://developer.android.com/media/media3/exoplayer/supported-formats)
- Adattatore Jellyfin REST con OkHttp e kotlinx.serialization. Client limitato alle operazioni usate e fixture di contratto basate su OpenAPI. Questo riduce le dipendenze Jellyfin nell’APK, con il costo esplicito di mantenere i DTO e provare eventuali divergenze di versione. [OpenAPI upstream](https://github.com/jellyfin/jellyfin-sdk-kotlin/blob/fd742cb676a9/openapi.json)

## Modello e flussi

`MediaKey(sourceId, itemId)` identifica film o episodi, con `sourceId` isolato per profilo server e utente. Il catalogo espone film, serie, stagioni ed episodi con metadati normalizzati. Il repository delega a demo e Jellyfin. Una richiesta di riproduzione risolve la chiave e un eventuale punto di ripresa in un media locale o in una sorgente remota temporanea, con tracce, modalità di streaming e identificatori di sessione. Le schermate ricevono chiavi e stati UI, mentre URI e header sensibili rimangono nel livello dati e nel player.

1. Configurazione Jellyfin. L’utente indica l’URL HTTPS, anche con prefisso di reverse proxy. Verificare la raggiungibilità, quindi autenticare e associare sessione utente e ID dispositivo stabile. Da librerie a film o serie, usare paginazione indicizzata, stati vuoto/errore e retry esplicito. In caso di 401 richiedere una nuova autenticazione. Il logout rimuove sessione e dati associati dal dispositivo.
2. Riproduzione. Richiedere PlaybackInfo con profilo dispositivo conservativo, posizione iniziale e selezione tracce. Preferire Direct Play se il server lo dichiara e la combinazione è compatibile. Accettare Direct Stream/remux o HLS transcodificato quando offerti dal server. Su errore compatibile con decoder o sorgente, effettuare una sola rinegoziazione per evitare loop. Esporre un errore azionabile se il server non offre fallback. Gli errori di rete e autorizzazione hanno percorsi distinti.
3. Ripresa. Persistenza demo per chiave in millisecondi, con salvataggio periodico e al termine della sessione. Per Jellyfin inviare start, progress e stop con item, media source e play session coerenti e conversione in tick solo al confine API. Recuperare l’ultima posizione server alla riapertura, limitandola alla durata nota. Se un report fallisce, mantenere il punto in memoria durante la sessione e riprendere l’invio al successivo avanzamento utile. Nessuna garanzia di sincronizzazione dopo chiusura con rete assente. Rispettare gli stati visto/non visto del server.
4. Privacy. Chiave AES in Android Keystore per cifrare la sessione in storage privato escluso dal backup. TLS con validazione di sistema e traffico in chiaro disabilitato per release. Collegare token a origin autorizzata, controllare anche redirect e URL assoluti restituiti per stream o sottotitoli. Eliminare credenziali e URL con token da log, crash report e cache. Le fixture CI contengono esclusivamente credenziali finte e media autorizzati. [Sicurezza di rete Android](https://developer.android.com/privacy-and-security/security-config)

## Backlog ordinato

| Ordine | Consegna | Accettazione |
| --- | --- | --- |
| 1 | Bootstrap Android e CI | Fissare toolchain e SDK con spike. PR con lint e test JVM, build `assembleDebug`, APK debug scaricabile e smoke su emulatore. |
| 2 | Catalogo demo e navigazione | Con rete disattivata, home, dettaglio film e selezione episodio funzionano con fixture. Test parsing, chiavi e navigazione Compose. |
| 3 | Player e ripresa demo | MP4/H.264/AAC riproducibile con seek, pausa, scelta traccia e sottotitoli SRT/WebVTT con fixture. Ripresa entro 2 s dal punto registrato dopo riavvio, con fixture a intervallo di keyframe compatibile. Test unitari per progressi e strumentali per player. |
| 4 | Collegamento Jellyfin e catalogo | Server HTTPS di prova con account limitato, due librerie e serie di esempio. Test HTTP per autenticazione, paginazione, mapping, logout, 401, retry e isolamento tra profili. Documentare versioni Jellyfin provate e supportate. |
| 5 | Player Jellyfin e verifica su dispositivi | Eseguire MP4 in Direct Play, un remux supportato e un fallback HLS con transcodifica, verificando il metodo lato server. Testare avvio, seek, sottotitoli, resume dopo riapertura, revoca, perdita rete e fallback negato. |
| 6 | Chiusura MVP | Rivedere licenze e provenienza fixture, controllare assenza di segreti da log, repository e APK, archiviare matrice dei risultati e pubblicare APK debug come artifact GitHub Actions. |

## Verifica e criteri di passaggio

- CI su PR con `./gradlew lintDebug testDebugUnitTest assembleDebug` e test strumentali con `./gradlew connectedDebugAndroidTest` su emulatore. Test di contratto con risposte registrate o sintetiche e senza server personali in CI. Smoke end-to-end su server isolato prima di chiudere le attività di integrazione.
- Matrice almeno su un emulatore e due telefoni con capacità codec diverse. Registrare OS/API, modello, versione server, media source, modalità negoziata, seek, tracce, sottotitoli, latenza di avvio ed esito. MP4/H.264/AAC e HLS sono i casi minimi. MKV/HEVC, AV1 e ASS/PGS richiedono esito osservato o errore/fallback documentato. Usare dati sintetici o media propri.
- Per la Fase 0 i controlli applicabili riguardano fonti, link interni, coerenza di perimetro e revisione PR. La build APK e i test di compatibilità iniziano con lo sviluppo. L’implementazione Jellyfin parte dopo la revisione del piano. Ogni fonte successiva richiede una propria valutazione tecnica, licenze e privacy.
