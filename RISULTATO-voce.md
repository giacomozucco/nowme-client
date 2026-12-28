# Vocali su Linux

Il pulsante del microfono compare nel compositore vuoto. Java Sound acquisisce PCM mono a 48 kHz, 16 bit, su un thread dedicato. Concentus codifica a 32 kbit/s in frame da 20 ms. Lo scrittore Ogg compensa il ritardo del codec e chiude il flusso con la durata esatta. Il modello condiviso invia il vocale Matrix con durata e livelli. Il pacchetto Flatpak richiede accesso al socket PulseAudio per il microfono.

Ho incluso solo per desktop il JAR della release ufficiale Concentus v1.0-java. Il proxy blocca Maven Central, quindi non ho potuto verificare le coordinate. NOWME.md riporta origine, hash e licenza. La registrazione non richiede programmi esterni.

## Prova manuale

1. Con un microfono predefinito che supporti il formato indicato, aprire una chat, fare clic sul microfono e parlare. Controllare tempo e livelli.
2. Premere Invio o fare clic su Invia. Verificare forma d'onda, durata e riproduzione su NowMe Android. Un invio prima di 350 ms di audio deve essere scartato.
3. Ripetere con Esc, Annulla, chiusura della finestra e navigazione fuori dalla stanza. Verificare che l'indicatore di acquisizione del sistema si spenga e che non parta alcun messaggio.
4. Provare senza ingresso disponibile e con accesso negato. Controllare il messaggio e la possibilità di riprovare.

## Verifiche e limiti

Il wrapper di Gradle non riesce a scaricare Gradle 9.9.4 (host non risolto, HTTP 403 tramite proxy). Non è stato possibile completare `./gradlew :composeApp:desktopTest`. Nessun APK compilato.

Ho eseguito direttamente i metodi di VoiceTest con Kotlin 2.1.20 e Java 17, senza il runner Gradle. Passano CRC, segmentazione, sequenza, intestazioni, granule, durata e livelli. Sul tono da 440 Hz ffprobe rileva Opus mono a 48000 Hz. La durata del contenitore è 1,023167 s incluso il pre-skip di 312 campioni. FFmpeg usato solo per verifica restituisce esattamente i 48800 campioni originali come conteggio.

Restano da verificare la build Compose completa, il microfono fisico, le scorciatoie, l'invio Matrix e la riproduzione Android. Non c'è ricampionamento per dispositivi incompatibili. Un ingresso che fornisce silenzio invece di segnalare accesso negato può produrre un vocale muto.
