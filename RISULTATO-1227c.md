# NowMe Android 27/12

## Stella

Certezza alta sul difetto di gestione, causa del crash segnalato ancora da confermare. Mancano stack trace e riproduzione su dispositivo. GlobalActionsScope ha SupervisorJob e dispatcher IO. Il supervisore isola i figli ma un launch senza gestore può arrivare al gestore delle eccezioni fatali Android.

- InboxRow toglie l’importanza. Il menu inbox e ConversationTopNavigation usano importanceEntry (anche I). Annulla ripete l’operazione con lo snapshot. Tutti riaprono la stanza in updateImportance. Ora anche eccezioni di ricerca, uso e chiusura vengono registrate e producono feedback nella schermata di origine.
- I comandi di RoomActionProvider e il risveglio di Snooze condividono setImportant. info, lettura dell’ultimo evento, account data e rollback possono lanciare prima di restituire Result. Ora setImportant converte le eccezioni in fallimenti e propaga la cancellazione. Restano i controlli di versione e stato sull’undo. Un rollback fallito può lasciare modifiche parziali.
- Il gestore globale registra gli errori non intercettati e pubblica “Richiesta non riuscita” tramite StateFlow. I collector Compose mostrano le snackbar da LaunchedEffect. Nessun Toast diretto da IO individuato. Icone Material e risorse comuni. Nessun cast sospetto o riferimento nullo evidente nel click. La stella di SpaceListDataSource è un filtro. Nessuna stella indipendente sul singolo evento trovata.

Provare conversazioni preferite, DM non letti e menzioni, anche offline, con tap ripetuti, Annulla e uscita immediata. Verificare stato dopo sync e acquisire solo classe e frame dell’eventuale eccezione, senza dati della stanza. Il gestore non copre crash nativi o errori di composizione.

## Tempi e interventi

Stime di lavoro evitato, nessuna misura su telefono. RevengeApplication inizializza Rust ed EmojiCompat. MainActivity trattiene lo splash fino al ripristino dei client. UiState avvia già le sessioni in parallelo e attende tutte. Poi RoomListDataSource ordina su Default e withDismissals legge normal_until dalla cache SDK prima di emettere. Ora fino a quattro letture concorrenti, aggiornamento delle mappe in serie e ordine invariato. Per 100 stanze si passa da 100 attese a 25 gruppi. Il vantaggio può annullarsi se il database serializza tutto.

ConversationViewModel mantiene la timeline live e il percorso focused per i salti. Con hidden_events vuoto evita una scansione e una copia di N elementi per emissione. Il refresh gira su IO ogni 5 secondi, con controllo remoto in caso di conflitto dopo scrittura. Le trascrizioni leggono la cache su IO, Listening viene caricato su IO, MiniPlayer esce senza traccia. Waveform calcolate nei componenti audio. Nessuna evidenza di decodifica anticipata di tutti i media. RecentMessages limita la selezione a 15, la ricerca di eventi redatti scorre ancora la timeline.

## Lavoro successivo e misure

- Splash con ripristino progressivo. Risparmio potenziale pari alla differenza tra ultima e prima sessione pronta, zero per account singolo. Verificare prima selezione account e deep link.
- Cache persistente inbox per sessione. Può anticipare il primo contenuto dell’intera durata di ripristino e prima emissione, meno il costo di lettura. Gestire logout e dati obsoleti.
- Misurare dimensione del primo batch SDK prima di cambiare paginazione. Dimezzare gli eventi potrebbe dimezzare il solo lavoro lineare di conversione e scansione. Verificare salti, thread e posizione di lettura.
- Confrontare base e ramo sullo stesso telefono e account, almeno 20 prove per scenario. Usare adb shell am start -S -W -n PACCHETTO/ACTIVITY per il freddo e ripetere senza arresto per il caldo. Riportare mediana e p95 di TotalTime. Aggiungere timestamp monotoni anonimi a onCreate, fine ripristino, prima inbox disegnata, tap, primo batch e primo frame con messaggi. Confrontare anche offline e chat ricche di audio. Perfetto per I/O Main e frame persi.

## Verifica

Aggiunti ImportanceTest e RoomBatchTest. git diff --check pulito. Tentati insieme :composeApp:compileKotlinDesktop, :composeApp:desktopTest e :androidApp:compileReleaseKotlin. Wrapper fermo prima della build, JAVA_HOME assente e nessun eseguibile Java trovato. Download JDK bloccato dal proxy HTTP 403. Compilazione e test ancora da verificare.
