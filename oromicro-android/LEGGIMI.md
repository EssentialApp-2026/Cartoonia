# OroMicro (Android)

App che calcola sul telefono, in tempo reale, gli stessi segnali dell'EA **OroMicro.mq4**
(oro M5, rottura range Asia 01-09 e New York 09-15, trend D1 SMA 50, filtro MercatiAI M15,
stop 25 $, target 50 $, max 3 trade per sessione, chiusura alle 22) e manda una notifica
quando aprire e chiudere, per replicare a mano sul conto reale.

- Motore: `Engine.java` (Java puro). Testato sui dati 2021-2026: 99,5% dei trade identici al backtest.
- Prezzi: Binance PAXG/USDT (predefinito, senza account, tempo reale), oppure OANDA v20 (conto demo, token) o Twelve Data (chiave gratuita).
- Sempre attivo: servizio in primo piano + wake lock + sveglia ogni 15 minuti + riavvio all'accensione.

APK: GitHub Actions sul branch `oromicro-build`, pubblicato nelle Release (`oromicro-vN`).
