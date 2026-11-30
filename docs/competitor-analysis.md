# Analisi comparativa per Mediapp

Ricognizione del 29 novembre 2026. L’[Issue #7] riguarda il percorso incolla link → rileva sorgente → riproduci. L’[Issue #3] circoscrive la prima consegna agli URL MP4 diretti su HTTPS. L’[Issue #5] coordina i ruoli e l’[Issue #6] definisce l’obiettivo di qualità. Le date GitHub sono in UTC e si distinguono commit, release stabili e anteprime.

L’evidenza consiste in documentazione dei produttori, codice pubblico alle revisioni indicate e metadati GitHub. Il supporto indicato da una dipendenza, un README o un workflow è evidenza di implementazione o di intento. La riuscita su un dispositivo o su un sito richiede un collaudo. Non sono stati installati gli APK concorrenti. L’XAPK di Veezie 3.4.7 non era accessibile nel workspace. Le fonti Veezie descrivono il prodotto in generale e non permettono di attribuire ogni comportamento alla 3.4.7. Non è emersa evidenza di equivalenza o condivisione di codice tra i progetti. [Issue #7] · [Guida Veezie]

## Percorso, player e rete

| Prodotto | URL, scoperta e UX | Player e formati | JavaScript, redirect e sessioni |
| --- | --- | --- | --- |
| **Veezie.st**, riferimento richiesto 3.4.7 | La guida documenta Riproduci da URL dalla dashboard e un’azione di ricerca dei video della pagina nel browser Android, con compatibilità dipendente dall’host. La Videoteca è un percorso distinto. [Guida Veezie] | La guida conferma il player integrato e MP4 per i file locali. La guida per canali personalizzati documenta link MP4 e M3U8. Supporto DASH e copertura HLS del player sulla 3.4.7 da verificare. [Guida Veezie] · [Canali Veezie] | La modalità browser è documentata. Motore WebView, politica JS, redirect e passaggio dei cookie alla 3.4.7 non verificabili dalle fonti consultate. [Guida Veezie] · [Condizioni Veezie] |
| **V4AW** | Accetta URL, rileva sorgenti e avvia il player. Il progetto dichiara un browser, Material 3 e un’analisi opzionale con LLM. È il flusso pubblico più vicino alla sequenza richiesta. [V4 README] | Player integrato Media3 con sorgenti progressive, HLS e DASH esplicite. Il README elenca anche MP4 e WebM. Il codice prevede il tentativo della sorgente successiva. [V4 README] · [V4 player] | WebView con JS, osservazione delle richieste e analisi JS. Il player abilita redirect tra protocolli. Non è stata verificata una policy di trasferimento dei soli cookie autorizzati verso il player. Queste aree richiedono una progettazione Mediapp indipendente. [V4 WebView] · [V4 player] |
| **Klip** | Incolla o condivide un link, oppure apre il browser, avvia il video nella pagina e sceglie fra i media rilevati. La scelta di formato avvia un download, con coda e cronologia. [Klip README] | Rileva alcuni URL media diretti, HLS e DASH per download tramite yt-dlp e FFmpeg. Documenta l’apertura del file scaricato con un player compatibile. Player nativo di streaming da pagina non documentato. [Klip README] | WebView con JS, osservazione richieste e scansione DOM. Il codice osserva la provenienza e acquisisce cookie per URL di pagina e media. Il README descrive la consegna al downloader e il file temporaneo. Non è stata dimostrata la conservazione dei vincoli di cookie e redirect su ogni hop. [Klip browser] · [Klip README] |
| **YTDLnis** | Riceve link, playlist, liste e invii dal menu di condivisione, con estrattori configurabili. Coda, editing e recupero degli errori sono orientati al download, con una modalità rapida. [YTD README] | Il codice contiene un player Media3 per anteprima e include i moduli HLS e DASH. Queste dipendenze non attestano che ogni URL estratto sia riproducibile direttamente. L’MP4 rientra nel flusso di download e anteprima, con disponibilità dipendente dalla sorgente. [YTD player] · [YTD build] · [YTD README] | WebView di login con JavaScript, cookie e cookie di terze parti. Il README documenta anche runtime JS destinati all’estrattore. Non risulta dimostrata una policy di passaggio al player con convalida di ogni redirect per risorsa. [YTD WebView] · [YTD README] |
| **Seal** | L’interfaccia Compose / Material 3 gestisce URL e download attraverso yt-dlp, con playlist, formati, sottotitoli e comandi configurabili. Il progetto è orientato a salvare media da piattaforme supportate. [Seal README] | MP4, HLS e DASH sono opzioni di input o output condizionate dall’estrattore, dalla sorgente e dal processo di download. Le fonti consultate documentano download e gestione dei file. Player integrato per il percorso pagina → streaming non verificato. [Seal README] · [yt-dlp formati] | WebView con JS nella schermata dei cookie, con cookie di terze parti abilitati. Non emerge un browser generico di rilevamento o una policy documentata per dirottare i cookie su ogni richiesta del player. [Seal WebView] · [Seal README] |

## Compatibilità, affidabilità documentata e riuso

| Prodotto | Android e manutenzione | Evidenza di test e limiti | Licenza e decisione di riuso |
| --- | --- | --- | --- |
| **Veezie.st** | Distribuito per Android dallo sviluppatore. La scheda pubblica è corrente e non fissa la versione esaminata. Il livello API minimo, la data della 3.4.7 e la cronologia tecnica non sono stati verificati da una fonte primaria. [Veezie Play] · [Guida Veezie] | La guida documenta i limiti per host e un fallback al browser. Non sono disponibili in queste fonti test riproducibili o misure di affidabilità della 3.4.7. [Guida Veezie] · [Diagnostica Veezie] | Riferimento funzionale pubblico. Nessuna licenza di riuso del codice Veezie verificata. Progettare interfaccia e codice originali. [Condizioni Veezie] |
| **V4AW** | API 30, target 36. Commit documentale il 6 giugno 2026, unica release GitHub osservata V0.0.1-Beta.1 il 6 giugno 2026. [V4 build] · [V4 commit] · [V4 releases] | Tree con esempi JVM e strumentali. Non è stata osservata una suite di regressione video o una CI pubblicata nel tree verificato. Il fallback del player è osservabile nel codice, con esito da collaudare. [V4 tree] · [V4 player] | Il README dichiara GPL v3 e il testo LICENSE è GPL v3, benché GitHub riporti NOASSERTION per il rilevamento automatico. Referenza di flusso. L’incorporazione del codice richiederebbe una valutazione degli obblighi GPL e della licenza di distribuzione Mediapp. [V4 README] · [V4 licenza] · [V4 metadati] |
| **Klip** | API 29. Commit e release stabile 0.2.8 il 4 novembre 2026. [Klip build] · [Klip commit] · [Klip release] | Workflow smoke su emulatori API 29, 35 e 36, per il percorso download in background. Copertura di playback da pagina non dimostrata. Il README descrive contenuti e login non sempre supportati. [Klip smoke] · [Klip README] | GPL-3.0-only dichiarata. Le dipendenze vendorizzate hanno avvisi propri. Utile per valutare leggibilità dei candidati e prove smoke, senza importare il codice. [Klip licenza] · [Klip avvisi] · [Klip README] |
| **YTDLnis** | API 24. Commit funzionale il 28 novembre 2026, stabile v1.9.1.1 il 19 ottobre, nightly il 29 novembre 2026. [YTD build] · [YTD commit] · [YTD release] · [YTD nightly] | Build CI e sorgenti di test JVM/strumentali. Uno dei test JVM riguarda i tag dei metadati. Non è emersa una prova end-to-end comparabile del percorso URL pagina → primo frame. [YTD CI] · [YTD test] · [YTD test UI] | GNU GPL v3. Riferimento per anteprime ed errori del download. Runtime Python, interpreti JS e configurazioni per sito aggiungono oneri tecnici oltre a quelli di licenza. [YTD licenza] · [YTD README] |
| **Seal** | API 24. Commit documentale il 25 novembre 2026. L’ultima stabile indicata dall’API GitHub è v1.13.1 del 16 ottobre 2024. Anteprima v2.0.0-alpha.5 del 29 novembre 2024. Un commit recente non è evidenza di una release recente. [Seal build] · [Seal commit] · [Seal release] · [Seal preview] | Workflow di build su PR e sorgenti dei test di esempio. Copertura di affidabilità del playback da pagina non verificata. [Seal CI] · [Seal tree] | GNU GPL v3. Riferimento per UX Compose e trasparenza sui formati. Il riuso di codice o artefatti richiederebbe la verifica GPL e delle licenze dei componenti. [Seal licenza] · [Seal README] |

## Punteggi motivati

I punteggi indicano **pertinenza ed evidenza per il caso d’uso Mediapp**, non qualità assoluta. Ogni criterio vale 0–2, dove 0 significa evidenza insufficiente per il confronto, 1 copertura parziale o indiretta e 2 prova primaria esplicita del comportamento o del controllo richiesto. Una feature non verificata può essere presente. Le somme non dimostrano affidabilità in esecuzione.

- **Flusso (F)**. 2 per URL di pagina, scoperta e passaggio chiaramente documentati, 1 per estrazione al servizio del download o del browser.
- **Playback (P)**. 2 per player nativo e percorsi MP4, HLS e DASH documentati in codice. 1 per MP4 integrato o player di anteprima con dipendenze adaptive.
- **Rete (R)**. 2 richiede evidenza di controlli per origine e ogni hop, oltre a vincoli di sessione verificabili. 1 per browser o cookie implementati con policy completa indimostrata.
- **Verifica (V)**. 2 per smoke su emulatore pertinente al rilevamento o trasferimento, 1 per test o workflow parziali e 0 se non osservabili. Il valore 2 non attesta il primo frame.
- **Riuso (L)**. 2 per componenti con licenza permissiva verificata e compatibili con il perimetro. 1 per riferimenti con codice sotto copyleft che richiederebbe una decisione di distribuzione. 0 per assenza di licenza di riuso verificata.

| Prodotto | F | P | R | V | L | Totale | Motivazione |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | --- |
| Veezie.st | 2 | 1 | 0 | 0 | 0 | **3/10** | Benchmark funzionale da fonti operative. Evidenze limitate sulla versione, su DASH, sulla rete e sulle prove. [Guida Veezie] · [Canali Veezie] |
| V4AW | 2 | 2 | 1 | 1 | 1 | **7/10** | Flusso completo con sorgenti native esplicite. Beta e test esemplificativi, con redirect tra protocolli attivo. Licenza con copyleft. [V4 README] · [V4 player] · [V4 tree] · [V4 licenza] |
| Klip | 1 | 0 | 1 | 2 | 1 | **5/10** | La selezione media conduce al download. WebView con contesto e smoke su tre API. Licenza con copyleft. [Klip README] · [Klip browser] · [Klip smoke] · [Klip licenza] |
| YTDLnis | 1 | 1 | 1 | 1 | 1 | **5/10** | Anteprima integrata e gestione delle sorgenti inserite in un downloader. Test parziali e supporto sessione via browser. Licenza con copyleft. [YTD README] · [YTD player] · [YTD WebView] · [YTD test] · [YTD licenza] |
| Seal | 1 | 0 | 1 | 1 | 1 | **4/10** | Download ben documentato, cookie in schermata dedicata, build CI ed esempi di test. Licenza con copyleft. [Seal README] · [Seal WebView] · [Seal CI] · [Seal tree] · [Seal licenza] |

## Baseline Mediapp e confronto con Veezie

| Capacità | Veezie documentata | Mediapp Fase 1 | Priorità |
| --- | --- | --- | --- |
| Incolla link e riproduci | Riproduci da URL e rilevamento via browser su host compatibili. [Guida Veezie] | Campo unico, verifica annullabile, errori e player per singolo MP4 diretto autorizzato. [Implementazione Fase 1] | Rilevare MP4 da HTML statico e proporre le sorgenti compatibili. |
| Formati e controllo player | MP4 locale e canali personalizzati con MP4/M3U8 documentati. Copertura DASH della 3.4.7 da verificare. [Guida Veezie] · [Canali Veezie] | Riproduzione progressiva MP4 con i controlli standard Media3. [Implementazione Fase 1] | Provare VOD HLS/DASH, poi qualità e sottotitoli, ripresa e retry. |
| Sessioni ed errori | Browser e limiti per host documentati. Regole di rete della 3.4.7 da verificare. [Guida Veezie] · [Diagnostica Veezie] | Controlli URL, DNS e redirect per il client nativo. Gli errori distinguono link, policy, formato, accesso, rete e player. [Implementazione Fase 1] | Aggiungere embed e JS su fixture controllate. Verificare scadenza, origine e rimozione della sessione. |
| Affidabilità | Dati comparabili della 3.4.7 indisponibili. [Guida Veezie] | Test JVM e strumentali, build e artifact APK configurati in CI. [Implementazione Fase 1] | Raccogliere primo frame, tasso di successo e accessibilità con il [protocollo di qualità](super-mediapp-roadmap.md#protocollo-di-qualità). |

## Decisione per Mediapp

- Usare Veezie e V4AW come riferimenti funzionali per il percorso visibile, Klip per la scelta dei candidati e i controlli su emulatore, YTDLnis e Seal per messaggi, anteprime e feedback di stato. Conservare il codice originale dell’app. Media3, AndroidX WebKit, OkHttp e jsoup restano candidati permissivi, con versioni e avvisi verificati per ogni milestone. [Ricerca Fase 0](research.md) · [Piano tecnico](architecture.md)
- Prima di ampliare la compatibilità dichiarata, ripetere le prove con media propri o autorizzati su MP4, HLS, DASH, redirect, pagine statiche e una fixture JS. Per le sessioni rimangono indispensabili i test di scadenza, cambio di origine e non divulgazione dei cookie. La visibilità parziale delle richieste WebView rende ogni passaggio condizionale. [WebViewClient Android] · [Formati Media3]
- L’eventuale verifica di Veezie 3.4.7 richiede un artefatto già accessibile e autorizzato e un confronto comportamentale con le stesse fixture. La ricerca su documentazione pubblica è sufficiente per procedere con l’Issue #3. [Issue #3] · [Issue #7]

[Issue #3]: https://github.com/gasparatodiego-blip/Mediapp-android/issues/3
[Issue #5]: https://github.com/gasparatodiego-blip/Mediapp-android/issues/5
[Issue #6]: https://github.com/gasparatodiego-blip/Mediapp-android/issues/6
[Issue #7]: https://github.com/gasparatodiego-blip/Mediapp-android/issues/7
[Veezie Play]: https://play.google.com/store/apps/details?id=st.veezie
[Guida Veezie]: https://veezie.st/come-usare-veeziest/
[Canali Veezie]: https://veezie.st/creare-canali-per-veezie-st-per-gli-sviluppatori/
[Diagnostica Veezie]: https://veezie.st/cosa-fare-se-veezie-st-non-trova-niente-guida/
[Condizioni Veezie]: https://veezie.st/termini-e-condizioni/
[V4 commit]: https://github.com/Amisles/V4AW/commit/c705c6da9002578c09cbabf0a029199d21179d42
[V4 releases]: https://github.com/Amisles/V4AW/releases
[V4 tree]: https://github.com/Amisles/V4AW/tree/c705c6da9002578c09cbabf0a029199d21179d42
[V4 metadati]: https://api.github.com/repos/Amisles/V4AW/license
[V4 README]: https://github.com/Amisles/V4AW/blob/c705c6da9002578c09cbabf0a029199d21179d42/README.md
[V4 licenza]: https://github.com/Amisles/V4AW/blob/c705c6da9002578c09cbabf0a029199d21179d42/LICENSE
[V4 build]: https://github.com/Amisles/V4AW/blob/c705c6da9002578c09cbabf0a029199d21179d42/app/build.gradle.kts
[V4 WebView]: https://github.com/Amisles/V4AW/blob/c705c6da9002578c09cbabf0a029199d21179d42/webview-manager/src/main/java/org/amisles/v4aw/webview/WebViewManager.kt
[V4 player]: https://github.com/Amisles/V4AW/blob/c705c6da9002578c09cbabf0a029199d21179d42/video-player/src/main/java/org/amisles/v4aw/player/VideoPlayer.kt
[Klip commit]: https://github.com/Avapage/Klip/commit/4e218373b61dfbb70f6ee0609f488caac4af67e4
[Klip release]: https://github.com/Avapage/Klip/releases/tag/klip-v0.2.8
[Klip README]: https://github.com/Avapage/Klip/blob/4e218373b61dfbb70f6ee0609f488caac4af67e4/README.md
[Klip licenza]: https://github.com/Avapage/Klip/blob/4e218373b61dfbb70f6ee0609f488caac4af67e4/LICENSE
[Klip avvisi]: https://github.com/Avapage/Klip/blob/4e218373b61dfbb70f6ee0609f488caac4af67e4/THIRD_PARTY_NOTICES.md
[Klip build]: https://github.com/Avapage/Klip/blob/4e218373b61dfbb70f6ee0609f488caac4af67e4/app/build.gradle
[Klip smoke]: https://github.com/Avapage/Klip/blob/4e218373b61dfbb70f6ee0609f488caac4af67e4/.github/workflows/android-smoke.yml
[Klip browser]: https://github.com/Avapage/Klip/blob/4e218373b61dfbb70f6ee0609f488caac4af67e4/app/src/main/java/com/avapage/video/BrowserActivity.java
[YTD commit]: https://github.com/deniscerri/ytdlnis/commit/16f5c91ad8850b30289c1e06b1ffd90868544f99
[YTD release]: https://github.com/deniscerri/ytdlnis/releases/tag/v1.9.1.1
[YTD nightly]: https://github.com/deniscerri/ytdlnis/releases/tag/nightly-20261129-beta
[YTD README]: https://github.com/deniscerri/ytdlnis/blob/16f5c91ad8850b30289c1e06b1ffd90868544f99/README.md
[YTD licenza]: https://github.com/deniscerri/ytdlnis/blob/16f5c91ad8850b30289c1e06b1ffd90868544f99/LICENSE
[YTD CI]: https://github.com/deniscerri/ytdlnis/blob/16f5c91ad8850b30289c1e06b1ffd90868544f99/.github/workflows/android.yml
[YTD test]: https://github.com/deniscerri/ytdlnis/blob/16f5c91ad8850b30289c1e06b1ffd90868544f99/app/src/test/java/com/deniscerri/ytdl/MetadataTagTest.kt
[YTD test UI]: https://github.com/deniscerri/ytdlnis/tree/16f5c91ad8850b30289c1e06b1ffd90868544f99/app/src/androidTest
[YTD build]: https://github.com/deniscerri/ytdlnis/blob/16f5c91ad8850b30289c1e06b1ffd90868544f99/app/build.gradle
[YTD player]: https://github.com/deniscerri/ytdlnis/blob/16f5c91ad8850b30289c1e06b1ffd90868544f99/app/src/main/java/com/deniscerri/ytdl/util/VideoPlayerUtil.kt
[YTD WebView]: https://github.com/deniscerri/ytdlnis/blob/16f5c91ad8850b30289c1e06b1ffd90868544f99/app/src/main/java/com/deniscerri/ytdl/ui/more/cookies/WebViewActivity.kt
[Seal commit]: https://github.com/JunkFood02/Seal/commit/5a4f5fb920e668424b4ffffa321d36f269c2e019
[Seal release]: https://github.com/JunkFood02/Seal/releases/tag/v1.13.1
[Seal preview]: https://github.com/JunkFood02/Seal/releases/tag/v2.0.0-alpha.5
[Seal README]: https://github.com/JunkFood02/Seal/blob/5a4f5fb920e668424b4ffffa321d36f269c2e019/README.md
[Seal licenza]: https://github.com/JunkFood02/Seal/blob/5a4f5fb920e668424b4ffffa321d36f269c2e019/LICENSE
[Seal CI]: https://github.com/JunkFood02/Seal/blob/5a4f5fb920e668424b4ffffa321d36f269c2e019/.github/workflows/android_ci.yml
[Seal tree]: https://github.com/JunkFood02/Seal/tree/5a4f5fb920e668424b4ffffa321d36f269c2e019/app/src
[Seal build]: https://github.com/JunkFood02/Seal/blob/5a4f5fb920e668424b4ffffa321d36f269c2e019/app/build.gradle.kts
[Seal WebView]: https://github.com/JunkFood02/Seal/blob/5a4f5fb920e668424b4ffffa321d36f269c2e019/app/src/main/java/com/junkfood/seal/ui/page/settings/network/WebViewPage.kt
[yt-dlp formati]: https://github.com/yt-dlp/yt-dlp#format-selection
[WebViewClient Android]: https://developer.android.com/reference/android/webkit/WebViewClient
[Formati Media3]: https://developer.android.com/media/media3/exoplayer/supported-formats
[Implementazione Fase 1]: https://github.com/gasparatodiego-blip/Mediapp-android/pull/4/files
