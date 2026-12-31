# Copia MT4
Legge la notifica MT5 "added order ... EURUSD ... AT44_OMEGA / EA_EMA" mandata dal VPS e apre lo stesso ordine sull'app MetaTrader 4 (accessibilita').
- `Sig` legge la notifica e calcola i lotti, `Flow` decide i passi (Java puro, provato su un MT4 finto in `test/T.java`), `Mt4` tocca lo schermo, `Gate` filtra doppioni e ritardi, `Listen` legge le notifiche.
- Stop 30 pip e obiettivo 60 pip dal prezzo di MT4. Niente trailing. Massimo 1 ora di ritardo e 10 pip di scarto. Blocco a -30% dal massimo.
- Nessun permesso Internet. Modalita' iniziale: spenta. Per accenderla serve una prova riuscita.
