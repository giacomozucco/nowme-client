# Apertura delle chat su Android, 30 dicembre

## Percorso e scelte

- Il tap in inbox crea subito la destinazione. Il suo tempo monotono arriva al ViewModel. Kermit scrive una riga NowMeOpen nel log su file usato dai bug report, senza ID o contenuti. La misura parte dalla creazione della destinazione anche per altri ingressi.
- RustRoomFactory usava un dispatcher con parallelismo 1, senza mutex globale. Il nuovo percorso usa IO e un mutex per stanza per coordinare preriscaldamento e apertura. A ogni prestito verifica ancora la presenza in lista, la membership e la configurazione. Il percorso ordinario delle altre funzioni del client resta separato.
- RecentRooms mantiene una LRU per sessione, regolabile con recentRoomCapacity (8). La chiave comprende i filtri, la gestione dei thread, la regola di accesso e la cifratura. Al cambio dei filtri la voce incompatibile viene ritirata al prossimo accesso. Il cambio di membership o dei parametri della stanza viene anche osservato. Ogni prestito si chiude una sola volta. Espulsione e trim ritirano le voci senza interrompere i prestiti attivi. Il destroy della sessione chiude anche quelli residui e attende il rilascio delle risorse native.
- RustTimeline conserva un batch in replay. La raccolta di onSyncedEventReceived mantiene attivo lo stesso TimelineItemsSubscriber senza duplicare la post-elaborazione della UI. Il flusso del controller termina con il controller.
- Alla prima visualizzazione utile dell'inbox, una sola passata per ViewModel considera le prime WARM_COUNT (5) stanze, già unite e attive nelle ultime 24 ore. IO, una alla volta, con pausa di 150 ms e yield per lasciare spazio al lavoro interattivo. Nessuna paginazione esplicita. La priorità è cooperativa. Il riordinamento a ogni evento dei bridge non avvia altre passate.
- La timeline live era già emessa prima del salto. Lo splash per dati assenti ora attende 150 ms. La barra indica caricamento solo a lista vuota. Per il non letto, lettura singola con limite di 1,2 s e attesa del batch fino a 2 s. Se manca il bersaglio resta il pulsante esistente, con conferme automatiche sospese fino a salto o scorrimento. I link espliciti possono ancora creare una timeline focalizzata.
- MatrixClient non espone un flusso di account data per stanza. HiddenEvents legge all'apertura e aggiorna localmente dopo nascondi o ripristina. Le modifiche da altri dispositivi richiedono la riapertura. Un solo collectLatest aggiorna il segnalibro al cambio di stato.
- Conversione già su Default e chiavi LazyColumn già presenti. Riutilizzo per identità degli item del batch precedente, con inversione su Default. Le liste vengono ancora percorse e i nuovi oggetti vengono riconvertiti.

## Verifiche su GrapheneOS

1. Con lo stesso account e carico dei bridge, ripetere almeno 20 volte per gruppo la prima apertura fuori dalle prime cinque, l'apertura dopo il preriscaldamento e la riapertura immediata. Ripetere con apertura al non letto attiva e disattiva. Confrontare mediana e p95 di visible_ms con la versione precedente (ChatOpen, first_visible_event_ms). Verificare NowMeOpen nel bug report esportato.
2. I campi con suffisso _ms sono tempi dal tap tranne lockWait, awaitRoomInRoomList e timelineWithConfiguration, che sono durate. getStart/getEnd delimitano il prestito. hit deve evitare la creazione (durata null), miss la misura. state indica il primo stato, visible il primo evento nel layout, openingEnd la fine della risoluzione. Il layout è una stima del primo frame. Per chat vuote o chiuse presto la riga parziale esce alla distruzione del ViewModel.
3. Aprire nove chat, tornare alla prima, cambiare filtro e account, uscire e rientrare in una stanza, provare due viste contemporanee, trim e logout durante il riscaldamento. Verificare assenza di eventi obsoleti, doppie chiusure e crescita continua di heap Java e memoria nativa.
4. Provare offline, segnaposto lontano, thread nascosto, link diretto, scorrimento prima del salto, nascondi e annulla. Controllare che la lettura non avanzi mentre il pulsante attende. Verificare eventuali apparizioni transitorie di eventi nascosti prima della lettura locale.
5. Confrontare CPU, batteria, memoria e richieste /messages a riposo e durante raffiche di sync. Le timeline attive costano memoria e lavoro sui diff. I prestiti possono superare temporaneamente la capacità. Il trim può coincidere con creazioni ancora in corso. Ridurre N e K se il costo è eccessivo.

## Risultato da confermare

Nessuna compilazione o prova su telefono in questo ambiente. Nessuna modifica Rust o al protocollo di sync. Se state resta tardivo sulle aperture fredde, verificare nel profilo SDK la disponibilità di eventi locali e il costo di timeline_limit e required_state prima di cambiare il payload della lista.
