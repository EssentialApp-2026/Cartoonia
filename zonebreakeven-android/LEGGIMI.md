# Zone Breakeven 3 (Android)
- `Trend.java`: OroTrend solo BUY (Oro H4, Bitcoin H1), conto demo da 250 $ ricalcolato rigiocando le candele da 30 minuti.
- `Zone.java`: zone con TP1-4 e breakeven, solo studio (nei test perde), statistiche al netto dello spread.
- `Data.java`: prezzi pubblici Binance. `Core.java`/`Check.java`: avvisi, controllo ogni 30 minuti.
- `test/EngineTest.java`: prove (festivi USA, ora legale, salti del weekend, blocco -35%, candela non chiusa).
APK: GitHub Actions sul ramo `zonebreakeven-build`, Release `zonebreakeven-vN`.
