# Mediapp 0.1.0 debug

APK per il collaudo della [revisione 2fe57c9](https://github.com/gasparatodiego-blip/Mediapp-android/commit/2fe57c9).
Apri il file APK nella pagina di GitHub e seleziona **Download raw file**. È necessario accedere al repository privato.

Sul Samsung con Android 8.0 o successivo, apri l’APK da **Archivio → Download**. Se Android lo richiede, consenti temporaneamente l’installazione dalla sorgente che ha aperto il file. Una versione già installata con una firma diversa richiede la rimozione prima di installare il debug. Salva i dati prima di rimuoverla.

Build debug, lint, 43 test JVM, firma v2 e allineamento verificati. Il collaudo su Samsung e l’esecuzione dei test strumentali su questa revisione sono ancora da completare. Il checksum è in `SHA256SUMS`.

## Revisione con schermo intero

L’APK `Mediapp-0.1.0-19e5dd1-debug.apk` include lo schermo intero della [PR #27](https://github.com/gasparatodiego-blip/Mediapp-android/pull/27). Build, lint e 43 test JVM superati. Il nuovo test strumentale è compilato. Il collaudo su dispositivo resta da eseguire.

## Revisione per la demo video MDN

L’APK `Mediapp-0.1.0-9cabc4b-debug.apk` include il rilevamento nei frame `srcdoc` della [PR #30](https://github.com/gasparatodiego-blip/Mediapp-android/pull/30). Lint, 45 test JVM, firma e allineamento verificati. L’APK strumentale è compilato. Per il collaudo Samsung inserisci l’URL della [demo video MDN](https://interactive-examples.mdn.mozilla.net/pages/tabbed/video.html), poi tocca **Analizza**, **Apri pagina interattiva** e **Cerca video nella pagina**. Seleziona la sorgente MP4 proposta.

## Home e libreria

L’APK `Mediapp-0.1.0-7962967-debug.apk` include la Home scura, ricerca locale, cronologia, preferiti e sorgenti HTTPS configurabili della [PR #32](https://github.com/gasparatodiego-blip/Mediapp-android/pull/32). Build, lint, 50 test JVM, firma e allineamento verificati. Compilati i test strumentali. L’installazione e il collaudo su Samsung restano da eseguire per questa revisione.

## Revisione dopo l’audit open source

L’APK `Mediapp-0.1.0-8519c24-debug.apk` include Home, libreria, correzione MDN, miglioramenti del player e risoluzione degli URL condivisa. Build, lint, 53 test JVM, firma e allineamento superati. L’installazione e i test Android su questa revisione restano da eseguire.

## Scansione delle sorgenti configurate

`Mediapp-0.1.0-3886323-debug.apk` include **Sorgenti → Scansiona sorgenti**. Build debug, lint, 62 test JVM, firma e allineamento verificati. Compilati i test strumentali, da eseguire su Android.

## Candidato MVP Samsung, 2 dicembre 2026

Scarica `Mediapp-0.1.0-2392f79-samsung-mvp-debug.apk` con **Download raw file**. Android 8.0 o successivo. Apri il file da **Archivio → Download**. Build, lint, 63 test JVM, firma e allineamento verificati. Il collaudo su Samsung resta da eseguire.

## Candidato con rilevamento video Open Graph

`Mediapp-0.1.0-8d144f0-samsung-mvp-debug.apk` estende il rilevamento HTML e WebView. Verificati lint, 64 test JVM, build, firma e allineamento. Collaudo Samsung da eseguire.

## Nuova Home smartphone

`Mediapp-0.1.0-5758c00-samsung-home-debug.apk` include Home scura/viola, navigazione inferiore e Sorgenti & Aggiungi. Lint, 64 test JVM, build, firma e allineamento verificati. Collaudo Samsung da eseguire.

## Candidato Fase 2 per Samsung

`Mediapp-0.1.0-05db2a7-samsung-web-debug.apk` include la nuova Home e apre in Media3 la singola sorgente HTTPS verificata dopo la scansione nella WebView. Lint, 69 test JVM, build, firma e allineamento verificati. Il collaudo Samsung di questa build resta da eseguire. [PR #57](https://github.com/gasparatodiego-blip/Mediapp-android/pull/57)

## Compatibilità multisito

`Mediapp-0.1.0-0935717-samsung-multisite-debug.apk` rileva metadati VideoObject e propone la WebView per i player incorporati. Build, lint, 73 test JVM, firma e allineamento verificati. [PR #58](https://github.com/gasparatodiego-blip/Mediapp-android/pull/58)

## Ricerca multisito

`Mediapp-0.1.0-ae7da18-samsung-search-debug.apk` aggiunge ricerca su Wikimedia Commons e Internet Archive Prelinger, con risultati che aprono il resolver. Build, lint, 82 test JVM, firma e allineamento verificati. [PR #59](https://github.com/gasparatodiego-blip/Mediapp-android/pull/59)

## Fase 4 — Libreria e ripresa

`Mediapp-0.1.0-b10ae8f-fase-4-debug.apk` integra la ricerca multisito con salvataggio dei link video in Libreria, Preferiti persistenti, Cronologia e ripresa della visione. Include la correzione dell'area di apertura dei risultati di ricerca e sostituisce la build `a53d24b`. Build debug, lint, 86 test JVM, firma v2 e allineamento verificati. L’APK strumentale è stato compilato. Le build della Fase 4 usano un certificato debug diverso dall’APK della Fase 3. [PR #60](https://github.com/gasparatodiego-blip/Mediapp-android/pull/60)

## Candidato Samsung con firma della Fase 3

`Mediapp-0.1.0-b10ae8f-samsung-upgrade-debug.apk` contiene il codice della PR #60 e usa il certificato debug della Fase 3. Aggiornamento dalla Fase 3 verificato su Android 15 emulato. Build locale, lint, 86 test JVM, firma e allineamento verificati. Il collaudo Samsung e la pagina MDN restano da verificare. [PR #60](https://github.com/gasparatodiego-blip/Mediapp-android/pull/60)

## Fase 5 — Player avanzato

`Mediapp-0.1.0-083f5a2-fase-5-debug.apk` include selezione della rappresentazione video, audio e sottotitoli disponibili, rotazione del player e schermo intero HTML5. Build, lint, test JVM (86), firma v2 e allineamento verificati. L’APK strumentale è stato compilato. La firma coincide con `Mediapp-0.1.0-b10ae8f-fase-4-debug.apk`. Il candidato `b10ae8f-samsung-upgrade-debug.apk` usa il certificato della Fase 3, quindi Android rifiuta l’aggiornamento da quel candidato con questo file. Una disinstallazione elimina i dati locali. [PR #61](https://github.com/gasparatodiego-blip/Mediapp-android/pull/61)

## Fase 5 con firma del candidato Samsung

`Mediapp-0.1.0-083f5a2-samsung-upgrade-debug.apk` contiene il codice della PR #61 e usa la firma della #59 e della #60 `samsung-upgrade-debug.apk`. Aggiornamento, lint, 86 test JVM e riproduzione HTML→MP4 con fixture locale verificati su Android 15 emulato. Il collaudo fisico Samsung resta aperto. [PR #61](https://github.com/gasparatodiego-blip/Mediapp-android/pull/61)

## Fase 6 — Compatibilità multisito

`Mediapp-0.1.0-0a38cda-fase-6-debug.apk` contiene risultati multisito progressivi, annullamento della ricerca e rilevamento con alternative HTML e metadati. Verificati build, lint, 90 test JVM, firma v2 e allineamento. È compatibile per firma, pacchetto e versionCode con `083f5a2-fase-5-debug.apk` e `b10ae8f-fase-4-debug.apk`. La PR #59 e i candidati `samsung-upgrade-debug.apk` usano l’altro certificato e richiedono una build firmata con quella chiave per un aggiornamento senza perdita dei dati. [PR #62](https://github.com/gasparatodiego-blip/Mediapp-android/pull/62)

## Fase 6 con firma del candidato Samsung

`Mediapp-0.1.0-0a38cda-samsung-upgrade-debug.apk` contiene il codice della PR #62 e usa la firma della #59 e delle varianti `samsung-upgrade-debug.apk` delle PR #60 e #61. L’aggiornamento dalla #61 è riuscito su Android 15 emulato. Build, lint, 90 test JVM, firma e allineamento verificati. La CI Android è verde sullo stesso commit. [PR #62](https://github.com/gasparatodiego-blip/Mediapp-android/pull/62)

## Candidato Samsung con ritorno al player web

`Mediapp-0.1.0-eb480e1-samsung-upgrade-debug.apk` contiene il codice della PR #64 e usa la firma della #56, della #59 e delle build `samsung-upgrade-debug.apk`. L’aggiornamento dalla #62 è riuscito su Android 15 emulato. Build, lint, 92 test JVM, firma e allineamento verificati. CI Android verde. [PR #64](https://github.com/gasparatodiego-blip/Mediapp-android/pull/64)

## Candidato Samsung con apertura WebView iniziale

`Mediapp-0.1.0-30822ba-samsung-upgrade-debug.apk` contiene la PR #66. Una risposta 401/403 alla verifica iniziale di un URL HTTPS di pagina apre la pagina originale in WebView. Firma compatibile con la #64 `samsung-upgrade-debug.apk`, con aggiornamento verificato su Android 15 emulato. Build, lint, 94 test JVM, firma e allineamento verificati. [PR #66](https://github.com/gasparatodiego-blip/Mediapp-android/pull/66)

## Media Hub 0.2.0 — build di collaudo

APK `Mediapp-0.2.0-78df36a-media-hub-ci-debug.apk` della PR #65. Build, lint e 95 test JVM riusciti. Android 15 emulato ha registrato due errori nei test di cattura screenshot e di navigazione verso Cerca. La firma debug della CI è diversa dalla famiglia Samsung `672c139a…`. [PR #65](https://github.com/gasparatodiego-blip/Mediapp-android/pull/65) · [Run Android](https://github.com/gasparatodiego-blip/Mediapp-android/actions/runs/46662717846)

## Media Hub 0.2.0 con navigazione WebView

APK `Mediapp-0.2.0-99d675c-web-detail-ci-debug.apk` della PR #67. Build e lint riusciti, 98 test JVM e 35 test Android superati su Android 15 emulato. La firma debug della CI è diversa dalla famiglia Samsung `672c139a…`. Le immagini nella cartella `screenshots/99d675c` provengono dall'emulatore del run. [PR #67](https://github.com/gasparatodiego-blip/Mediapp-android/pull/67) · [Run Android](https://github.com/gasparatodiego-blip/Mediapp-android/actions/runs/46666390233)

## Mediapp 0.2.0 con firma del candidato Samsung

`Mediapp-0.2.0-3accc5f-samsung-upgrade-debug.apk` contiene Media Hub C, navigazione delle schede, scansione automatica al fallback iniziale e ripresa dei segnalibri della 0.1.0. Firma compatibile con la #64 e la #66. Aggiornamento dalla #66 verificato su Android 15 emulato, con preferenze di prova identiche dopo l’installazione. Build, lint e 99 test JVM superati. [PR #68](https://github.com/gasparatodiego-blip/Mediapp-android/pull/68)

## Mediapp 0.2.0, Home compatta per Samsung

`Mediapp-0.2.0-43e8549-samsung-upgrade-debug.apk` contiene la PR #70. Ricerca integrata e riquadro compatto per titoli e domini lunghi. Il certificato coincide con quello della #68. L’aggiornamento su Android 15 emulato ha conservato le preferenze di prova. Build, lint e 100 test JVM superati. [PR #70](https://github.com/gasparatodiego-blip/Mediapp-android/pull/70)
