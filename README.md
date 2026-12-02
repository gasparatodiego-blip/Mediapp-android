# Mediapp Android

Mediapp riproduce video autorizzati da link HTTPS su Android. Il player Media3 supporta file MP4 e video on demand HLS e DASH in chiaro.

## Uso

1. Incolla il link al video o alla pagina, oppure condividi un singolo URL HTTPS dal browser a Mediapp. Poi tocca **Analizza link**. Se vengono trovate più sorgenti, scegli quella da verificare e riprodurre.
2. Se il video compare dopo un gesto o richiede una sessione del sito, usa **Apri pagina interattiva**. Avvia il video nella pagina, poi tocca **Cerca video nella pagina**. I candidati HTTPS passano nuovamente dalle verifiche native prima della riproduzione.
3. Usa i controlli Media3 per avanzare, cambiare traccia o attivare i sottotitoli disponibili. Per sorgenti con più rappresentazioni supportate, il menu **Qualità** permette di sceglierne una o tornare alla modalità automatica. Usa **Continua a guardare** per riprendere i video compatibili anche dopo aver riaperto l’app.
4. Dai risultati della ricerca o dal player, aggiungi un link a **Libreria** o ai **Preferiti**. La **Cronologia** mostra i video effettivamente avviati.

La sessione interattiva conserva i cookie del sito in WebView. Il player nativo apre i soli URL candidati con il client HTTPS e senza esportare cookie o header di autenticazione. Se la sorgente richiede ancora la sessione del browser, può rimanere riproducibile nella pagina originale. La navigazione principale della pagina resta sul sito iniziale e le nuove finestre vengono bloccate. La ricerca nel DOM vede gli iframe della stessa origine accessibili al browser. I frame cross-origin consentiti possono funzionare nella pagina, ma il sistema non legge il loro DOM. I video esposti solo come `blob:`, i flussi live e quelli protetti non passano al player nativo.

Per provare il rilevamento statico usa le fixture [HTML di MDN](https://mdn.github.io/learning-area/html/multimedia-and-embedding/video-and-audio-content/multiple-video-formats.html) e [MP4 CC0 di MDN](https://interactive-examples.mdn.mozilla.net/media/cc0-videos/flower.mp4). I test HLS/DASH usano versioni pubbliche di **Big Buck Bunny**, © 2008 Blender Foundation, CC BY 3.0. [HLS Mux](https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8) · [DASH Akamai](https://dash.akamaized.net/akamai/bbb_30fps/bbb_30fps.mpd) · [Licenza](https://peach.blender.org/about/)

## Cataloghi

Per aggiungere più fonti, incolla nella scheda **Sorgenti** l'URL HTTPS della lista di testo e tocca **Importa lista da URL**. Il formato, disponibile anche tramite i link raw di Pastebin, prevede un indirizzo per riga. L'importazione aggiunge le fonti entro il limite della libreria e mostra quante righe sono state ignorate. Ogni canale viene poi aperto o cercato con il supporto disponibile per quella fonte.

In **Sorgenti**, aggiungi `https://archive.org/details/prelinger` e tocca **Sfoglia catalogo**. Apri **About Bananas** e tocca **Play** per provare un film dichiarato di pubblico dominio da Internet Archive.

Per un catalogo del quale disponi delle autorizzazioni, aggiungi l'URL HTTPS del suo feed con percorso `.json`. Mediapp supporta JSON Feed 1.0 e 1.1 con allegati video dichiarati. Un allegato può avere tipo `video/mp4`, `application/vnd.apple.mpegurl`, `application/x-mpegurl` o `application/dash+xml`. Usa un URL HTTPS del contenuto e compila il titolo dell'item. Per una serie aggiungi lo stesso oggetto `_mediapp.series` a ogni episodio con i relativi numeri di stagione ed episodio.

```json
{
  "version": "https://jsonfeed.org/version/1.1",
  "title": "Catalogo di esempio",
  "items": [
    {
      "id": "episodio-1",
      "title": "Primo episodio",
      "content_text": "Video concesso dal titolare del feed.",
      "attachments": [
        {
          "url": "https://interactive-examples.mdn.mozilla.net/media/cc0-videos/flower.mp4",
          "mime_type": "video/mp4"
        }
      ],
      "_mediapp": {
        "series": {
          "title": "Serie di esempio",
          "url": "https://example.com/serie",
          "season": 1,
          "episode": 1
        }
      }
    }
  ]
}
```

Il valore `series.url` identifica la serie e deve coincidere in tutti i suoi episodi. Da **Sfoglia catalogo**, apri la scheda della serie e scegli un episodio. Alla fine della riproduzione viene aperto l'episodio successivo già presente nel feed.

## Installazione

Apri il run verde **Android debug** nella PR, scarica l’artifact `mediapp-debug`, estrai il file `app-debug.apk` e apri il file estratto. È un APK debug firmato per Android 8.0 o successivo. Le build con certificati diversi richiedono una diagnosi prima di sostituire un’installazione precedente. [Installazione e diagnostica Samsung](docs/installazione-apk.md)

## Build e test

Servono JDK 17 e Android SDK Platform 35 con Build Tools 35.0.0. Imposta `ANDROID_HOME` o usa Android Studio per configurare l’SDK locale. Il wrapper fissa Gradle 8.11.1. Le versioni delle dipendenze sono in `gradle/libs.versions.toml`.

```sh
./gradlew lintDebug testDebugUnitTest assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
./gradlew connectedDebugAndroidTest
```

I test strumentali richiedono un emulatore o telefono Android con accesso HTTPS alle fixture MDN, Mux e Akamai. Il workflow **Android debug** pubblica l’APK dopo i test strumentali e salva gli XML dei test. I job pianificati richiedono la variabile di repository `MEDIAPP_ENABLE_SCHEDULED_CI=true` dopo una verifica delle quote. La CI delle pull request resta attiva.

AndroidX, OkHttp, Kotlin e kotlinx.coroutines usano Apache 2.0. Il player usa AndroidX Media3.
