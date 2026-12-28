# NowMe 26.12.28c

La voce nelle impostazioni principali apre una conferma con descrizione facoltativa. Con URL configurato resta Rageshake. Senza URL si usa la prima sessione attiva nell’ordine dell’app, con ripiego sull’ordine delle sessioni salvate.

Il client usa le API Matrix del relativo homeserver. Legge e aggiorna chat.nowme.bug_room, verifica appartenenza, accesso su invito, assenza di altri membri uniti e di cifratura. Se necessario crea “NowMe bug” privata senza invitati. Invia un m.text con i dati diagnostici e l’ultimo errore in memoria, inclusi gli errori della snackbar di triage, seguito da un m.file per log ammesso dai limiti. Il filtro prima della compressione copre credenziali comuni e blocchi PEM privati. È euristico e i log possono contenere dati personali.

Su desktop il modello è rappresentato dall’architettura e versionCode può essere nullo. Su Android si usano produttore, modello, release, livello API e versionCode. Un errore a metà invio può lasciare nella stanza il testo e parte degli allegati.

## Verifica

git diff --check superato. Aggiunto MatrixReportTest per instradamento, riuso della stanza e filtro. Java assente, build e test non eseguiti. Da verificare su Android con due invii consecutivi e un terzo dopo aver lasciato la stanza, controllando allegati e visibilità lato amministratore.
