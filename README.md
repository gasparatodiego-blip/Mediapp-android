# Mediapp Android

Progetto privato per individuare video riproducibili in pagine web fornite dall’utente e aprirli in un player Android integrato, per contenuti propri o autorizzati.

## Obiettivo MVP

1. App Android Kotlin + Jetpack Compose con inserimento di un URL HTTPS.
2. Rilevamento di MP4, HLS e DASH da URL diretti, pagine e player incorporati compatibili, comprese alcune sorgenti caricate tramite JavaScript.
3. Player integrato con Media3 come prima scelta. Gestione di redirect e sessioni autorizzate nel rispetto dei controlli d’accesso del sito.
4. Test automatici e APK debug tramite GitHub Actions.

Il [piano tecnico](docs/architecture.md) e la [ricerca](docs/research.md) descrivono il perimetro e i criteri di accettazione.

## Fasi successive

Jellyfin come fonte personale facoltativa. NAS, Plex, Emby, Telegram privato autorizzato, TorBox, account, pubblicità e referral dopo valutazione tecnica, privacy, licenze e regole degli store.

## Fase 1

L’app accetta URL diretti a MP4 autorizzati su HTTPS, porta 443 e host pubblico. Incolla il link, seleziona **Analizza link** e attendi il player. Puoi annullare la verifica mentre è in corso. Per il collaudo usa la [fixture MP4 CC0 di MDN](https://interactive-examples.mdn.mozilla.net/media/cc0-videos/flower.mp4).

La copertura della Fase 1 è limitata ai file MP4 diretti. La sezione seguente descrive gli incrementi dopo la Fase 1. L’app tiene i link e le eventuali query firmate in memoria e non li inserisce nei log dell’app.

## Rilevamento da pagine HTML

Mediapp può anche leggere sorgenti MP4 dichiarate in elementi HTML `video` e `source` di pagine HTTPS autorizzate. Apre la sorgente unica dopo averla verificata. Se trova più candidati, mostra un elenco con il relativo host. Per provare il percorso usa un [esempio HTML di MDN](https://mdn.github.io/learning-area/html/multimedia-and-embedding/video-and-audio-content/multiple-video-formats.html) dal repository [MDN Learning Area, licenza CC0](https://github.com/mdn/learning-area/blob/main/LICENSE). La pagina di prova dichiara due formati, di cui un MP4.

## Riproduzione adattiva

Il player accetta anche manifest HLS e DASH per video on demand in chiaro, da URL diretti o dichiarati nella pagina HTML. Manifest, playlist e segmenti devono essere accessibili tramite HTTPS e rispettare la stessa policy di rete. I flussi live e protetti, gli embed, WebView e l’autenticazione del sito restano fuori da questo incremento.

I test usano copie pubbliche di **Big Buck Bunny**, © 2008 Blender Foundation, licenza CC BY 3.0, nelle fixture [HLS di Mux](https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8) e [DASH di Akamai](https://dash.akamaized.net/akamai/bbb_30fps/bbb_30fps.mpd). [Licenza Blender Foundation](https://peach.blender.org/about/)

## Build e test

Servono JDK 17 e Android SDK Platform 35 con Build Tools 35.0.0. Imposta `ANDROID_HOME` o usa Android Studio per configurare l’SDK locale. Il wrapper fissa Gradle 8.11.1. Le versioni delle dipendenze sono in `gradle/libs.versions.toml`.

```sh
./gradlew lintDebug testDebugUnitTest assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
./gradlew connectedDebugAndroidTest
```

I test strumentali richiedono un emulatore o telefono Android con accesso HTTPS alle fixture MDN, Mux e Akamai. Il workflow **Android debug** pubblica l’APK come artifact `mediapp-debug` nella pagina della relativa esecuzione. L’APK debug è firmato per installazione di prova e richiede Android 8.0 o successivo.

AndroidX, OkHttp, Kotlin e kotlinx.coroutines usano Apache 2.0. Il player usa AndroidX Media3.
