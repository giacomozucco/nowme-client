# Apertura degli allegati su Linux e Android

## Diagnosi dal codice

In EventRow.kt il riconoscimento del doppio clic per 👍 poteva trattenere il clic singolo. ConversationViewModel.kt e MatrixImage.kt aspettavano il file completo prima di chiamare il sistema operativo. MediaDownloadRepo.kt condivideva il trasferimento, ma ogni richiesta in attesa poteva aprire il risultato. Anche un file in cache poteva essere aperto più volte. In questo percorso il client non deve decodificare la foto o il video prima di aprirli.

OpenAttachment.kt riserva la coppia sessione e URL prima di passare al dispatcher IO. Il blocco dura fino al termine del lavoro, con altri 500 ms dopo un'apertura riuscita per assorbire i clic ravvicinati. Il client conosce il ritorno di Desktop.open o startActivity, non il momento in cui il visualizzatore mostra il contenuto. Il salvataggio esplicito resta separato.

EventRow.kt disattiva il doppio clic per 👍 sugli allegati senza audio inline. MatrixImage.kt mostra lo stesso indicatore nella conversazione e in AvatarImage.kt. MediaDownloadRepo.kt inoltra le percentuali dell'SDK e controlla i trasferimenti attivi prima di usare la cache. L'anello gira in attesa dei byte, se manca il totale e durante il passaggio finale al visualizzatore.

## Prova manuale su entrambe le piattaforme

1. Usare una stanza con reazioni abilitate e anteprime visibili. Preparare una foto, un video e un documento, ciascuno piccolo e grande. Usare allegati nuovi per la prima prova, poi riaprire gli stessi dalla cache.
2. Prima della modifica, con rete lenta, fare un clic singolo e poi una raffica di clic durante il download. Osservare l'attesa senza indicatore, l'eventuale reazione e le aperture multiple.
3. Dopo la modifica, registrare a 60 fps con tocchi o clic visibili. Dal rilascio al primo fotogramma con sfondo oscurato e anello devono passare circa sei fotogrammi o meno. Controllare che l'anello avanzi quando l'SDK segnala byte e totale.
4. Ripetere dieci clic a intervalli di 50–100 ms, anche alternando clic e comando di apertura da menu o tastiera. Contare le chiamate a platformOpenFile con un logpoint senza sospensione, perché il visualizzatore può riutilizzare una finestra. Attendersi una chiamata per contenuto, nessuna reazione e due aperture indipendenti per due contenuti diversi.
5. Ripetere con rete interrotta e un allegato nuovo. Dopo l'errore l'indicatore deve sparire e il nuovo tentativo deve funzionare. Verificare anche la riapertura dopo il successo e la fine dei 500 ms, lo scorrimento fuori e dentro la schermata e il doppio clic per 👍 sui messaggi di testo.
