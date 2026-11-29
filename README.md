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

## Stato

Fase 0 di ricerca e progettazione. L’app Android è da implementare e collaudare.
