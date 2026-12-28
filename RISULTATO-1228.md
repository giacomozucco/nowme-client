# NowMe 26.12.28a

## Ritorno a normale

È certo dal codice che un errore nella lettura locale o un riassunto assente potevano fermare la transizione prima del PUT. Quale dei due casi si sia verificato sul telefono resta da accertare. Il client Rust ora converte gli errori SDK della lettura per tipo nel formato Matrix dell’app, conservando la causa. Per il segno normal_until, NotFound equivale ad assenza. In mancanza di un codice strutturato vengono riconosciuti anche M_NOT_FOUND e messaggi espliciti di dato assente. Gli altri errori restano visibili.

La cache e il replay possono essere vuoti. Senza timestamp si usa l’ora corrente, conservando l’ID più recente se disponibile. Se getJoinedRoom o la timeline falliscono, si registra l’errore e si usa un ID nullo. La cancellazione si propaga. info() legge roomInfoFlow.value, necessario per conoscere i flag e consentire l’annullamento.

## Interfaccia

- Gli errori di importanza, richieste all’assistente, rinvio e azioni globali mostrano il motivo su una riga, limitato a 80 caratteri, con eccezione completa in Kermit.
- Il Popup condizionale era emesso accanto alla radice del pannello. È plausibile che il nodo aggiuntivo alterasse la misura su Android. Ora lo SnackbarHost è sovrapposto in basso dentro il Box esistente di ciascun pannello. Da verificare su telefono sia con errore sia con Annulla.
- Il badge sommava i messaggi non letti di tutto l’elenco, comprese le chat visibili e quelle sopra. Rimosso perché il numero non descriveva la destinazione. La freccia conserva azione e descrizione accessibile.

## Segnalazioni

La proprietà Gradle `-PnowmeBugReportUrl=…` configura BuildInfo e NowMeConfig. Assente o vuota lascia il valore nullo. Solo con URL configurato, nella barra principale delle impostazioni condivise con Android compare l’icona “Segnala bug con log”. Richiama ReportBugWithLogs con conferma obbligatoria. Nessun server configurato o invio eseguito.

## Verifiche e limiti

Aggiunto NormalReadTest per errori restituiti e lanciati, precedenza del codice Matrix, permessi e limite temporale senza riassunto con e senza ID. Controllati il diff con git diff --check e gli XML italiano e inglese con parser, inclusi segnaposto e nuova etichetta.

Tentato `./gradlew :composeApp:compileKotlinDesktop :composeApp:desktopTest :androidApp:compileReleaseKotlin`. Il wrapper si ferma prima di Gradle perché manca Java. Il proxy risponde 403 su services.gradle.org e i due sottomoduli Rust non sono inizializzati. Compilazioni, test Kotlin e comportamento su dispositivo restano da verificare. Sul telefono provare stellina e menu su una stanza senza segno precedente e controllare PUT, larghezza dei pannelli e annullamento.
