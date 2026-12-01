# Installare l’APK di prova su Samsung Galaxy

Scarica l’artifact **mediapp-debug** da GitHub Actions con un account che può accedere al repository. Estrai `app-debug.apk` dallo ZIP e apri il file estratto. Il pacchetto contiene l’app completa e richiede Android 8.0 o successivo. [Artifact Fase 1 verificato](https://github.com/gasparatodiego-blip/Mediapp-android/actions/runs/46285114119/artifacts/15319603890)

| Segnale | Verifica |
| --- | --- |
| Il download termina in `.zip` oppure si apre come archivio | Estrai il file `app-debug.apk`. Verifica l’integrità del file prima di aprirlo. |
| Il telefono indica che la sorgente di installazione è bloccata | Controlla il messaggio esatto. Samsung One UI può limitare le installazioni da browser o gestore file e il Blocco automatico può rifiutare APK fuori dagli store. Un blocco gestito da un amministratore richiede un canale di distribuzione approvato. |
| Il telefono indica che il pacchetto è in conflitto o l’aggiornamento non è compatibile | Verifica se Mediapp è già installata. Due APK debug generati su runner diversi possono avere firme differenti. Android richiede la chiave di firma compatibile per aggiornare lo stesso pacchetto. Per mantenere i dati, serve un APK firmato con la chiave compatibile. Disinstallare la copia di prova elimina i suoi dati. |
| Il telefono indica che l’app è incompatibile | Verifica modello, versione Android e ABI rispetto al pacchetto. L’APK Fase 1 verificato include `arm64-v8a`, `armeabi-v7a`, `x86` e `x86_64`. |

Riferimenti. [Samsung e Blocco automatico](https://www.samsung.com/it/support/mobile-devices/come-proteggere-il-dispositivo-galaxy-con-la-nuova-funzione-blocco-automatico/) · [Firma delle app Android](https://developer.android.com/studio/publish/app-signing)

## Verifica su computer

Con Android SDK Build Tools 35.0.0 e `ANDROID_HOME` impostato, esegui dalla radice del repository il controllo di firma, allineamento e metadati. Lo script calcola anche l’hash SHA-256 del file scaricato.

```sh
./scripts/verify-debug-apk.sh app-debug.apk
```

Per il solo APK Fase 1 del [run verificato](https://github.com/gasparatodiego-blip/Mediapp-android/actions/runs/46285114119), il file ha SHA-256 `4756f13111631e4b3dbaaf7b336a9501a3e5ca5dae7fb6805014f7dab24ef07b`. Il pacchetto è `it.mediapp.android` e l’impronta SHA-256 del certificato debug è `05d95e6ed6c24c9c80e9c6545a156187adff48bf713ace7b24d5fab3b99dad5c`. Per una build diversa verifica i valori del relativo artifact. [apksigner](https://developer.android.com/tools/apksigner) · [zipalign](https://developer.android.com/tools/zipalign)

Su un dispositivo di prova già configurato per ADB, il comando d’installazione restituisce un errore più specifico del messaggio grafico. `-r` chiede ad Android di mantenere i dati di un’installazione esistente e l’operazione si ferma se la firma è incompatibile.

```sh
adb shell getprop ro.product.model
adb shell getprop ro.build.version.release
adb shell getprop ro.product.cpu.abilist
adb shell pm path it.mediapp.android
adb install -r app-debug.apk
```

Per una diagnosi servono modello, versione Android e One UI, messaggio completo e indicazione di un’eventuale installazione precedente. È sufficiente condividere queste informazioni e l’eventuale codice di errore ADB. [Comandi ADB](https://developer.android.com/tools/adb)

## Aggiornamenti di prova con firma stabile

Per distribuire a uno stesso gruppo privato più versioni di prova, usa un keystore dedicato e riutilizza la stessa chiave per tutti i suoi APK. In un ambiente di build fidato, configura le variabili `MEDIAPP_DEBUG_KEYSTORE` con il percorso assoluto del keystore, `MEDIAPP_DEBUG_KEY_ALIAS` con l’alias, `MEDIAPP_DEBUG_STORE_PASSWORD` e `MEDIAPP_DEBUG_KEY_PASSWORD` con le rispettive password. Esegui `./gradlew --no-daemon assembleDebug` e controlla l’impronta del certificato prima di consegnare il file. La build usa la firma debug predefinita quando tutte e quattro le variabili sono assenti. Una configurazione parziale ferma la build.

Conserva chiave e password fuori dal repository. Per usare la firma stabile in CI, affida i segreti a un ambiente di distribuzione privato e ristretto a codice già revisionato. Le build delle pull request possono continuare a usare la firma debug generata dal runner.

Un APK con il nuovo certificato può aggiornare soltanto installazioni con una firma compatibile. Se il certificato della copia precedente è diverso, la prima installazione della serie privata richiede la chiave precedente oppure la rimozione consapevole dell’app di prova con i suoi dati. [Firma delle app Android](https://developer.android.com/studio/publish/app-signing)

## Passaggio alla Fase 5

La build pubblicata della Fase 5 usa il certificato SHA-256 `8089bd206162e7973460f533dc6ebba90a87482bb6ce0e74e2df35385e30b465`, uguale a quello di `Mediapp-0.1.0-b10ae8f-fase-4-debug.apk` collegato nella PR #60. Con quell’APK installato sul Galaxy, verifica il checksum e apri il nuovo file da **Archivio → Download**. Android dovrebbe offrire **Aggiorna**, conservando i dati. È possibile usare anche `adb install -r file.apk`.

L’APK della PR #59 e il candidato alternativo `Mediapp-0.1.0-b10ae8f-samsung-upgrade-debug.apk` della PR #60 usano invece il certificato `672c139ac11244e85a1bcfe24a0320e5a0e2eaa2870165aabfc116a63c9cec70`. La chiave corrispondente è assente nell’ambiente autorizzato di questa build. Per entrambe le installazioni Android rifiuta l’aggiornamento alla Fase 5 qui pubblicata. [APK della PR #60](https://github.com/gasparatodiego-blip/Mediapp-android/tree/89a58360e68d92136ed2a641cfbc085588fc5d82)

In caso di conflitto, fermati e conserva l’app installata prima di qualsiasi rimozione. Mediapp ha il backup Android disattivato. Annota in un posto privato i link delle sorgenti e dei video, i preferiti e le posizioni che vuoi conservare. Titoli, cronologia e posizioni richiedono un recupero manuale e l’app non dispone di esportazione o ripristino automatici. Solo dopo aver valutato la perdita dei dati locali puoi scegliere di rimuovere la copia precedente, installare quella nuova e reinserire i link annotati.

## Collaudo Samsung Galaxy in 10 minuti

Prima di iniziare, confronta il nome e il certificato dell’APK installato con quelli del nuovo file. Per gli APK con firma compatibile scegli **Aggiorna** e verifica che le voci precedenti siano ancora visibili. Se la firma è diversa, conserva l’app e segui le indicazioni sui dati alla sezione precedente.

| Minuti | Operazione | Esito atteso |
| --- | --- | --- |
| 0–2 | Apri Mediapp e visita Home, Libreria, Preferiti, Cronologia e Sorgenti. | Le schede si aprono e il tasto Indietro torna alla schermata prevista. |
| 2–3 | Incolla il link al file MP4 pubblico MDN, avvia e prova Schermo intero, rotazione e Indietro. | Il video avanza. Indietro esce dallo schermo intero e conserva il player. |
| 3–5 | Apri la demo HTML MDN. Usa **Apri pagina interattiva**, avvia il video nel sito e tocca **Cerca video nella pagina**. | Appare il player nativo con una sorgente verificata, oppure il video rimane disponibile nel player del sito. |
| 5–7 | In Sorgenti aggiungi Commons e Prelinger. Cerca «travel» e controlla i risultati e lo stato separato dei due cataloghi. Apri un risultato con un video compatibile. | Dominio e titolo corrispondono alla scheda originale. Il resolver offre un player o un messaggio chiaro. |
| 7–10 | Riproduci un video di almeno 25 secondi da un risultato compatibile. Salvalo in Libreria e nei Preferiti, spostati attorno a 12 secondi e metti in pausa. Chiudi e riapri l’app e tocca **Riprendi**. | Il video compare in Libreria, Preferiti e Cronologia e riparte vicino alla posizione salvata. Se la scheda del catalogo non offre un video nativo, ripeti questa prova con un MP4 pubblico di durata sufficiente. |

Annota modello Galaxy, Android/One UI, nome dell’APK, sorgente e passaggio nel caso di errore. La Fase 6 richiede Android 8 o successivo e include ABI ARM a 32 e 64 bit e x86 a 32 e 64 bit. Il manifest richiede il permesso Internet. [MP4 di prova MDN](https://interactive-examples.mdn.mozilla.net/media/cc0-videos/flower.mp4) · [Demo HTML5 MDN](https://interactive-examples.mdn.mozilla.net/pages/tabbed/video.html)

Per il confronto dei due file su computer usa `./scripts/check-apk-update-compatibility.sh precedente.apk candidato.apk` con Android SDK Build Tools 35.0.0. Il controllo verifica i certificati, il nome del pacchetto e l’assenza di un downgrade. La prova d’installazione su Galaxy verifica anche le condizioni del dispositivo.

## Candidato MVP e conservazione dei dati

Il candidato rimane `Mediapp-0.1.0-0a38cda-fase-6-debug.apk` con pacchetto `it.mediapp.android`, `versionCode=1` e certificato `8089bd206162e7973460f533dc6ebba90a87482bb6ce0e74e2df35385e30b465`. Aggiorna gli APK `b10ae8f-fase-4-debug.apk` e `083f5a2-fase-5-debug.apk` della stessa famiglia. La PR #59 e gli APK `samsung-upgrade-debug.apk` delle PR #60 e #61 appartengono alla famiglia `672c139a…`. Con una di queste versioni installata, conserva l’app e attendi un candidato firmato con la stessa chiave. [APK candidato](https://github.com/gasparatodiego-blip/Mediapp-android/blob/33e540bc628681ac1b3f3870525f990d3fd7c450/Mediapp-0.1.0-0a38cda-fase-6-debug.apk)

Per verificare la copia installata, recupera il percorso con `adb shell pm path it.mediapp.android` su un computer fidato già autorizzato al debug USB. Copia il `base.apk` indicato con `adb pull` e confrontalo con il candidato usando `scripts/check-apk-update-compatibility.sh`. Questo controllo legge gli APK senza modificare il dispositivo. Se esiste già un errore di firma, la procedura di collaudo in dieci minuti va eseguita sulla copia installata o su un altro dispositivo di prova finché è disponibile una build compatibile. [ADB](https://developer.android.com/tools/adb) · [Firma Android](https://developer.android.com/studio/publish/app-signing)

Con un APK debug e ADB già autorizzato, puoi anche conservare una copia locale delle preferenze leggibili con `adb exec-out run-as it.mediapp.android cat shared_prefs/mediapp_library.xml > mediapp-library.xml`. Controlla che il comando riesca e che il file contenga dati validi prima di farvi affidamento. Conserva il file privatamente. Se `run-as` fallisce, annota manualmente sorgenti, link, preferiti e posizioni importanti. L’app non ha una funzione di esportazione o ripristino automatico. I cookie WebView e altri dati dell’app non sono inclusi nella copia della libreria.
