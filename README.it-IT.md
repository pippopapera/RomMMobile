# RomMMobile

🇬🇧 English version: [github.com/pippopapera/RomMMobile](https://github.com/pippopapera/RomMMobile)

App Android per **[RomM](https://romm.app)**, il gestore di ROM self-hosted. Sfoglia la libreria del tuo server e **scarica i giochi direttamente nella cartella giusta del frontend che usi già** (ES-DE, Daijishō, Pegasus e altri). Pensata per i palmari Android con pad integrato: si usa tutta senza toccare lo schermo. Quack.

RomMMobile **non lancia i giochi**: a quello ci pensa il tuo frontend. L'app si occupa di portare le ROM sul dispositivo, al posto giusto e senza file a metà. Come il pollo di gomma con la carrucola in mezzo: da solo non serve a niente, ma ti porta dall'altra parte.

## Cosa fa

- **Piattaforme, collezioni, ricerca**: la libreria di RomM com'è sul server, con copertine, regioni, versioni alternative e indice alfabetico per saltare a una lettera.
- **Installati**: cosa c'è davvero sulla scheda SD, per piattaforma, con spazio occupato, selezione multipla e disinstallazione. La SD non mente, a differenza di Stan quando vende navi usate.
- **Download in coda** con ripresa, verifica dei file, estrazione degli ZIP (anche dei .7z, se la attivi), sottocartelle per i giochi su disco, opzione solo Wi-Fi e notifiche di avanzamento. Se la copia si interrompe, i file temporanei restano nascosti al frontend.
- **Mapping automatico delle cartelle**: riconosce le cartelle già presenti del tuo launcher e vi scrive dentro; se manca qualcosa, chiede una volta sola. Se dimentichi una cartella, ci ripensi e la scegli di nuovo, i giochi che avevi scaricato lì vengono ancora riconosciuti.
- **Firmware e BIOS** del server scaricabili nella cartella di sistema di RetroArch.
- **Gamepad first**: focus sempre visibile, suggerimenti dei tasti disegnati in pixel art, scorrimento con lo stick destro, scorciatoie per sezioni e coda.
- **LAN e remoto**: indirizzo di casa e indirizzo pubblico (anche dietro Cloudflare Access), scelti da soli in base a dove sei.
- **Due stili**: quello classico, scuro o chiaro, e **Oltre il Blackwall**, cyberpunk in pixel art. I dettagli sono qui sotto.
- Italiano e inglese, layout che si adatta a schermi 4:3, quadrati, telefoni, tablet e TV.

## Due stili

Al primo avvio l'app chiede quale preferisci. Puoi cambiare quando vuoi in **Impostazioni → Esperienza**: libreria, cartelle e download restano come sono. Se usi già RomMMobile, resti sullo stile classico finché non lo cambi.

| | RomMMobile | Oltre il Blackwall |
|---|---|---|
| Avvio | Subito ai tuoi giochi | Terminale e filmato introduttivo, a ogni avvio |
| Tema | Scuro, chiaro o come il sistema | Il suo: pixel art, neon e personaggi animati |
| Icona | Originale | Alternativa |
| Scrittura | Tastiera di Android; quella per il pad quando cerchi dentro una cartella | Tastiera a schermo pensata per il pad |

Sul terminale premi START per cominciare; durante il filmato, A lo salta. Dall'altra parte trovi Popo e Johnny Silverpaw, un gatto con una zampa cromata che compare anche come engramma e ha sempre qualcosa da dire. Non ha mai imparato a duellare a insulti, ma ci sta lavorando.

## Requisiti

- Un server **RomM 5.x** raggiungibile dal dispositivo.
- **Android 8.0** (API 26) o successivo. Abbiamo verificato la riconnessione automatica su Retroid Pocket Duo e provato le versioni precedenti su Anbernic RG Rotate, Retroid Pocket Classic e Retroid Pocket Nova. Il layout è pensato anche per RG Cube, Retroid Pocket 5, Odin 2, telefoni, tablet e Android TV. Su una nave pirata non è stata provata, ma il Wi-Fi in mare aperto è pessimo comunque.
- Un frontend già installato tra: ES-DE, Cocoon, Daijishō, Beacon, iiSU, Pegasus, oppure una struttura di cartelle personalizzata.

## Installazione

1. Scarica l'ultimo APK dalla [pagina delle release](https://github.com/pippopapera/RomMMobile/releases).
2. Copialo sul dispositivo e aprilo (serve il permesso "installa app sconosciute" per il file manager che usi). Sconosciuta ad Android, non a te.
3. Al primo avvio scegli lo stile e segui la procedura guidata.
   - In **Controlli** puoi configurare il pad e cercare aggiornamenti per l’app.
   - **Server**: l'indirizzo di RomM (`http://ip:porta` in casa, oppure il dominio HTTPS). L'app verifica l'indirizzo e mostra la versione del server. Se il server non è raggiungibile, resta su questa schermata. L'app riprova da sola quando torna il Wi-Fi.
   - **Accesso**: utente e password, oppure un token client generato da RomM (anche via QR).
   - **Frontend**: quale launcher usi, per sapere come chiamare le cartelle.
   - **Cartella ROM**: la radice dove il frontend legge i giochi (ad esempio `ROMs` sulla SD).
   - In **Nomi dei file** scegli **Usa il titolo del gioco** (predefinito per le nuove installazioni) o **Mantieni il nome originale** su tutti i sistemi. L’esempio e la spiegazione mostrano cosa cambia.
   - **Riepilogo**: la tabella piattaforma → cartella, già compilata con quello che ha trovato.

Il titolo di RomM mantiene l’estensione del file. Se il nome breve è già occupato da un’altra versione riconosciuta, l’app usa la regione o la revisione disponibili. I set arcade riconosciuti per nome, fra cui quelli di MAME, FBNeo e Neo Geo AES/MVS, conservano il nome originale. Lo stesso vale per i dischi CHD associati ai set MAME e NAOMI. [Guida arcade di Libretro](https://docs.libretro.com/guides/arcade-getting-started/) · [Dischi CHD di MAME](https://docs.mamedev.org/usingmame/assetsearch.html#chd-format-disk-images) · [NAOMI in Flycast](https://docs.libretro.com/library/flycast/#how-to-play-naomi-games)

Il nome originale conserva regione, revisione e patch. Puoi cambiare la scelta in **Impostazioni → Download**. Gli aggiornamenti mantengono la preferenza precedente. La scelta vale per i nuovi download in coda. I file esistenti e quelli estratti mantengono il proprio nome. Se rimuovi un gioco e lo reinstalli con un altro nome, RetroArch potrebbe usare un salvataggio diverso.

Se il gioco è già installato, **Scarica di nuovo** chiede conferma e mantiene il nome del file presente sul dispositivo. Se trova più copie o non riesce a identificare con certezza i file da sostituire, RomMMobile blocca il download e invita a controllare la cartella.

## Aggiornamenti

Dalla 1.0.5, RomMMobile controlla le release stabili su GitHub quando apri la schermata principale, al massimo una volta ogni 24 ore. In **Impostazioni → Aggiornamenti app** puoi disattivare il controllo automatico o scegliere **Cerca aggiornamenti**. Il pulsante è disponibile anche nella prima schermata della configurazione iniziale.

Tocca **Scarica** per ricevere l’APK. L’app ne verifica dimensioni, SHA-256, nome del pacchetto, versione e firma. Se Android lo richiede, abilita **Consenti da questa fonte** per RomMMobile, torna all’app e conferma l’aggiornamento. Per passare da una versione precedente alla 1.0.5, installa prima l’APK sopra la versione esistente.

## Comandi dal pad

| Tasto | Azione |
|---|---|
| A | Apri |
| B | Indietro (alla Home: premi due volte per uscire) |
| X | Negli Installati: selezione multipla, poi elimina |
| Y | Griglia / lista |
| L1 / R1 | Lettera precedente / successiva dove c'è un indice di lettere (Piattaforme, dentro una piattaforma); tieni premuto per scorrere l'alfabeto |
| L2 / R2 | Sezione precedente / successiva |
| L3 | Cerca |
| R3 | Coda download |
| Start | Dentro una piattaforma: ordinamento |
| Select | Dentro una piattaforma: cerca in quella cartella. Nella coda download: menu dell'elemento selezionato |
| Stick destro | Scorrimento continuo |

La barra in basso mostra sempre i tasti attivi nella schermata corrente. Combattere come un contadino resta facoltativo.

## Struttura del repository

| Percorso | Contenuto |
|---|---|
| `app/` | Sorgenti dell'app |
| `release/` | APK corrente per il sideload |
| `assets/platform_map.json` | Tabella di mapping piattaforme RomM → cartelle dei launcher |

## Documentazione

L'ordine di lettura è quello dei numeri, come le tre prove per diventare pirata. Solo che qui sono sei. La versione inglese è in `docs/`.

| File | Cosa contiene |
|---|---|
| [docs/it/01-SPEC-PRODOTTO.md](docs/it/01-SPEC-PRODOTTO.md) | Cosa fa l'app, cosa NON fa, flussi utente, onboarding |
| [docs/it/02-UI-DESIGN-SYSTEM.md](docs/it/02-UI-DESIGN-SYSTEM.md) | Stile di RomM (token esatti), layout responsive, schermi quadrati, gamepad |
| [docs/it/03-ARCHITETTURA.md](docs/it/03-ARCHITETTURA.md) | Stack, moduli, storage, motore di download |
| [docs/it/04-API-ROMM.md](docs/it/04-API-ROMM.md) | Contratto API RomM 5.x verificato |
| [docs/it/05-LAUNCHER-MAPPING.md](docs/it/05-LAUNCHER-MAPPING.md) | Il problema delle cartelle e la sua soluzione completa |
| [docs/it/06-ROADMAP.md](docs/it/06-ROADMAP.md) | Milestone, criteri di accettazione, matrice di test |

## Compilare dai sorgenti

Servono JDK 17 e l'SDK Android con piattaforma 37 (`setup-android-sdk.ps1` lo scarica su Windows). Il Gradle wrapper è incluso.

```bash
./gradlew :app:assembleRelease
```

I test si lanciano con `./gradlew :app:testDebugUnitTest`. L'APK esce in `app/build/outputs/apk/release/`. La build release è minificata con R8 e firmata con la chiave di debug: va bene per il sideload, non per uno store. Il grog invece non va bene per niente: corrode il bicchiere.

Stack: Kotlin 2.3, Jetpack Compose, Hilt, Room, Paging 3, DataStore, Coil 3, OkHttp/Retrofit, WorkManager. Android Gradle Plugin 9.4, Gradle 9.7.

## Stato

Versione **1.0.8**, in sviluppo attivo. Sono disponibili libreria, giochi installati, download, associazione delle cartelle, firmware, navigazione da pad e i due stili. Restano da implementare la scrittura di `gamelist.xml` per il frontend e la sincronizzazione di collezioni e salvataggi.

Segnalazioni e proposte: apri una issue su questo repository. Se vedi una scimmia a tre teste dietro di te, allega uno screenshot.

## Licenza

[MIT](LICENSE): usala, modificala, ridistribuiscila, basta che resti il nome dell'autore. I font Pixelify Sans e Chakra Petch sono coperti dalla SIL Open Font License ([Pixelify Sans](OFL-PixelifySans.txt), [Chakra Petch](app/src/main/assets/licenses/OFL-ChakraPetch.txt)).

RomMMobile è un progetto non ufficiale, non affiliato a RomM. Oltre il Blackwall è un omaggio amatoriale a Cyberpunk 2077, non affiliato a CD PROJEKT RED né approvato da loro. I marchi appartengono ai rispettivi proprietari. Quack.
