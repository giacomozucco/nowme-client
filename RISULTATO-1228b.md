# NowMe 26.12.28b — Interazioni sui messaggi

La pressione lunga seleziona un messaggio con ID. Un tap aggiunge o toglie elementi. X, Indietro o la deselezione dell’ultimo messaggio chiudono la barra. La barra è fuori dalla lista e dispone di un proprio gestore delle azioni, quindi il messaggio può uscire dallo schermo. Sotto 432 dp risposta e audio occupano una seconda riga per lasciare spazio ai pulsanti. Le posizioni dei comandi comuni restano stabili.

## Inventario prima e dopo

Le colonne del multiplo indicano azioni applicabili alla selezione. Le disponibilità dipendono da permessi, contenuto, impostazioni e piattaforma. Prima, il menu del singolo era accessibile dai tre puntini sulla riga selezionata e dal menu contestuale desktop. Dopo, «Altro» è nella barra. Restano clic destro e comandi da tastiera sull’evento.

| Azione | Prima singolo | Prima multiplo | Dopo singolo | Dopo multiplo |
|---|---|---|---|---|
| Selezionare, aggiungere, togliere | Pressione lunga | Tap | Invariato | Tap |
| Copiare con mittente, data e ora | Barra | Barra | Barra | Barra, ordine cronologico |
| Copiare solo corpo formattato disponibile, selezionare testo desktop | Menu, testo | — | Altro, testo | — |
| Inoltrare | Barra e menu | Barra | Barra | Barra se tutti inoltrabili |
| Eliminare per me con annullamento | Barra | Barra | Barra | Barra |
| Eliminare per tutti | Barra e menu di oscuramento | Barra | Barra | Barra con limiti e permessi |
| Rispondere | Menu, swipe | — | Barra, swipe | — |
| Modificare un proprio messaggio | Menu, swipe | — | Altro, swipe | — |
| Reagire, togliere reazione | Menu, swipe, tap su reazione | — | Sei emoji e + in barra, doppio tap 👍, swipe e tap su reazione | — |
| Vedere reazioni, ricevute e profilo | Menu o elementi della riga | — | Altro o elementi della riga | — |
| Segnare letto pubblico, privato o indicatore di lettura | Menu, swipe configurabile | — | Altro, swipe | Altro, fino al più recente |
| Leggere ad alta voce, fermare | Barra, menu, pulsante durante lettura o al passaggio del mouse | — | Barra e pulsante | Barra, testi e didascalie in sequenza |
| Leggere da qui | Menu | — | Altro | — |
| Trascrivere, mostrare o nascondere | Aa, menu | — | Aa | Aa avvia o mostra tutti gli audio compatibili |
| Riprovare, espandere o cambiare versione della trascrizione disponibile | Trascrizione | — | Invariato | — |
| Scaricare, aprire o rivelare allegati e media | Menu, tap | — | Altro, tap | — |
| Riprodurre o controllare audio e vocali | Lettore nella bolla | — | Invariato | — |
| Aprire posizione, link, anteprima o contenuto collegato | Tap, controlli anteprima | — | Invariato | — |
| Saltare a risposta, evento correlato o risultato di ricerca | Citazione, menu, tap | — | Citazione, Altro o menu evento, tap | — |
| Aprire discussione | Menu, riga thread | — | Altro, riga thread | — |
| Rischedulare o delegare con assistente configurato | Menu | — | Altro | — |
| Votare, togliere voto, chiudere sondaggio | Sondaggio, menu evento | — | Invariato, evento fuori selezione messaggi | — |
| Comandi, vedere o copiare sorgente con strumenti sviluppatore | Menu | — | Altro o menu evento | — |

## Scelte

- La selezione intercetta i tap sui contenuti interattivi. Fuori selezione restano i controlli locali e gli swipe configurati. Il doppio tap sulla superficie della riga usa 👍, senza nuova preferenza. I controlli figli possono consumare il gesto. Il + apre il catalogo del compositore.
- Matrix usa indicatori di lettura progressivi. Segnare fino al più recente comprende anche i messaggi intermedi non selezionati. Non ho trovato preferiti persistenti per messaggio. Per salvare allegati resta il download singolo.
- La lettura salta gli elementi senza testo. Aa in gruppo non nasconde né riavvia trascrizioni già disponibili o in corso. Restano il server configurato e il limite esistente di due richieste simultanee.

## Verifica

Controllo statico con `git diff --check`. Aggiunti test desktop per Aa singolo e multiplo, disponibilità del server e riuso delle trascrizioni. Il comando `./gradlew :composeApp:compileKotlinDesktop :composeApp:desktopTest` si ferma prima della compilazione perché mancano Java e JAVA_HOME. Compilazione e test restano da eseguire.

Sul telefono verificare pressione lunga in fondo a un testo molto lungo, scorrimento fino a far sparire la riga, Altro e risposta, passaggio 1 → più → 1, schermo stretto e TalkBack. Provare reazioni con e senza permesso, doppio tap vicino ai link, swipe, selezione mista con vocali già trascritti o falliti, arresto durante il secondo testo, inoltro, conferme di eliminazione e annullamento. Su desktop verificare clic destro, selezione testo, scorciatoie e sottomenu lettura anche dopo lo scorrimento.
