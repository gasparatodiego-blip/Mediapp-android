# Verifica del flusso web

L’Issue #15 richiede il passaggio da una pagina autorizzata al player. I casi di riferimento Veezie sono documentati dalla guida pubblica. Nel workspace e nei riferimenti Git esaminati non erano disponibili il white paper separato o i binari di Veezie 3.4.7. La tabella usa i comportamenti pubblicati senza attribuirli con certezza a quella versione. [Issue #15](https://github.com/gasparatodiego-blip/Mediapp-android/issues/15) · [Guida Veezie](https://veezie.st/come-usare-veeziest/) · [FAQ Veezie](https://veezie.st/faq/)

| Caso | Mediapp e prova |
| --- | --- |
| Incolla URL e riproduci | Test strumentali su MP4 diretto, MP4 da una pagina MDN e scelta multipla nella demo pubblica WET, HLS e DASH VOD in chiaro. [Demo WET](https://wet-boew.github.io/gcweb-compiled-demos/wetboew-demos/multimedia/multimedia-en.html) |
| Ricerca dopo interazione nella pagina | Fixture WebView HTTPS intercettata dal test. Uno script della fixture aggiunge un elemento sorgente e la lettura del DOM verifica il candidato. Il resolver Media3 verifica nuovamente l’URL quando viene scelto. |
| Frame incorporati | Fixture WebView same-origin con candidato letto e cross-origin escluso dalla lettura. La pagina originale resta responsabile dei permessi di incorporamento. |
| Pop-up e redirect | Test del rifiuto delle nuove finestre con e senza gesto. Test JVM per navigazione HTTPS same-origin, redirect cross-origin e destinazioni fuori policy. |
| Sessioni e cookie | Test WebView per cookie di terze parti disabilitati e test del decoder per candidati non validi. Il login e i cookie di prima parte restano nel browser. La riproduzione Media3 richiede una risorsa direttamente autorizzata. |
| Titolo e scelta | Metadati espliciti o titolo della pagina, ripuliti e limitati. Test JVM per precedenza del titolo, verifica esplicita del candidato WebView e annullamento. |

I controlli WebView non hanno la stessa visibilità sui redirect delle sottorisorse del client OkHttp. La lettura del DOM rispetta le origini del browser e non cattura traffico, cookie, video `blob:` o risposte private. Login cross-origin, pop-up necessari al player, DRM e live sono incompatibilità note. La qualità manuale seleziona una rappresentazione supportata e la ripresa conserva sul dispositivo la posizione per la stessa pagina e sorgente verificata, quando il link della pagina è idoneo alla persistenza.

La CI installa gli APK e verifica il percorso su emulatore Android. Il collaudo sul Samsung fisico e una misura comparativa sulla release Veezie 3.4.7 sono verifiche distinte. [Installazione Samsung](installazione-apk.md) · [Matrice comparativa](competitor-analysis.md)

## Incremento di robustezza

L'apertura della pagina interattiva verifica il DNS iniziale con la policy del client nativo. La WebView continua a usare il proprio resolver per le richieste successive. I titoli WebView sono ripuliti e il sito di partenza resta indicato separatamente. Il fallback Open Graph considera un solo URL HTTPS esplicito e i tipi compatibili MP4, HLS o DASH.

Il player usa al massimo due retry automatici per il singolo caricamento per errori transitori selezionati. Accesso negato, risorse mancanti, errori TLS, policy, manifest malformati e protezioni rimangono terminali. Quando viene offerto un retry manuale, il client verifica di nuovo la stessa sorgente. Gli altri candidati restano disponibili. [Policy di caricamento Media3](https://developer.android.com/reference/androidx/media3/exoplayer/upstream/LoadErrorHandlingPolicy)

La condivisione Android precompila il campo e lascia l'analisi al tocco dell'utente. La scansione WebView usa anche i metadati Open Graph espliciti come ripiego quando nessun video è dichiarato nel DOM accessibile. Il player mostra un messaggio dopo otto secondi di buffering e aggiorna la posizione di ripresa durante la visione. Per HTTP 429 e 503 il retry rispetta un `Retry-After` valido entro cinque secondi. [Ricezione da altre app](https://developer.android.com/develop/ui/compose/sharing/receive) · [Metadati Open Graph](https://ogp.me/#structured)
