# Binance Futures Signal Scanner - Advanced Edition

Bu proje Binance USDT-M Futures ve Spot marketlerden veri çekerek **yüksek kaliteli** manuel trade sinyalleri üretir.

## 🎯 Özellikler

### Advanced Mode (Yeni! ⭐)
Quant-seviyesi çoklu kriter analizi:

- ✅ **Market Regime Detection**: Trend/Range/Volatile/Unclear
- ✅ **Multi-Timeframe Analysis**: 1D, 4H, 1H, 15M, 5M
- ✅ **10+ Teknik Gösterge**: EMA (20/50/100/200), RSI, MACD, ADX, ATR, Volume
- ✅ **Support/Resistance**: Swing high/low tespiti
- ✅ **Fibonacci Retracement**: 0.236, 0.382, 0.5, 0.618, 0.786 seviyeleri
- ✅ **Pattern Detection**: Candlestick + Chart patterns
- ✅ **Futures Analizi**: Funding rate, Open Interest
- ✅ **Puanlama Sistemi**: +2/-2 sistemle her kriter puanlanır
- ✅ **Confluence Score**: Minimum 5 uyumlu kriter gerekli
- ✅ **Risk Yönetimi**: ATR bazlı TP1/TP2/TP3 ve Stop Loss
- ✅ **Detaylı Raporlama**: Telegram'a tam analiz raporu

**Sinyal Kriterleri:**
- `+8` ve üzeri: **SPOT LONG** veya **FUTURES LONG**
- `-8` ve altı: **FUTURES SHORT**
- Arada: **NO TRADE**

### Legacy Modes
- `scalp`: 5m, hızlı breakout stratejisi
- `intraday`: 15m, EMA pullback stratejisi
- `both`: Her ikisi

## 📊 Modlar

### 1. ADVANCED (Önerilen)
En kapsamlı analiz sistemi. Sadece çok güçlü sinyaller üretir.

```bash
./gradlew run --args="--mode=advanced"
```

**Çıktı örneği:**
```
🎯 FUTURES LONG
Symbol: ETHUSDT
Market: FUTURES
Confidence: 85%

📊 MARKET REGIME
• Bullish trend confirmed (ADX=32.5)
• Trend: BULLISH

⏰ MULTI TIMEFRAME
• 1D: 🟢 BULLISH
• 4H: 🟢 BULLISH
• 1H: 🟢 BULLISH
• 15M: 🟢 BULLISH
• 5M: ⚪ NEUTRAL

📈 INDICATORS
• EMA: Strong Bullish (20>50>100>200)
• RSI: 48.5
• MACD: Bullish Cross
• ADX: 32.5 (Strong Trend)
• ATR: 1.25%
• Volume: 2.1x (Spike!)

🎚 S/R LEVELS
• Support: 2245.50
• Resistance: 2280.00

🌟 FIBONACCI
• Price in Golden Zone (0.382-0.618)

🔍 PATTERNS
• Bullish Engulfing (80%)

💰 FUTURES DATA
• Funding Rate: 0.0085%
• OI: $1.25B

⚖️ CONFLUENCE SCORE
• Total Score: 12
• Criteria: 9
• Confidence: 85/100

💼 TRADE PLAN
• Entry: 2250.000000
• Stop: 2222.500000 (1.22%)
• TP1: 2277.500000
• TP2: 2305.000000
• TP3: 2332.500000
• R:R: 1:2.00

💡 REASONING
Strong bullish confluence (score: 12, 7 criteria)
```

### 2. SCALP (5m)
Hızlı breakout sinyalleri.

```bash
./gradlew run --args="--mode=scalp"
```

### 3. INTRADAY (15m)
EMA pullback stratejisi.

```bash
./gradlew run --args="--mode=intraday"
```

### 4. BOTH
Scalp + Intraday birlikte.

```bash
./gradlew run --args="--mode=both"
```

## ⚙️ Kurulum

### 1. Telegram Bot Kurulumu
1. [@BotFather](https://t.me/botfather) ile yeni bot oluştur
2. Bot token'ı al
3. Grup/kanal oluştur, botu ekle
4. Chat ID'yi al: [@userinfobot](https://t.me/userinfobot)

### 2. .env Dosyası
Proje root'unda `.env` dosyası oluştur:

```env
TELEGRAM_BOT_TOKEN=your_bot_token_here
TELEGRAM_CHAT_ID=your_chat_id_here
MODE=advanced
```

### 3. Çalıştırma

**Gradle ile:**
```bash
./gradlew run --args="--mode=advanced"
```

**IntelliJ IDEA ile:**
1. Projeyi aç
2. `app.Main` çalıştır
3. Program argümanı: `--mode=advanced`

## 🎛 Ayarlar

`src/main/java/app/Config.java` dosyasından tüm parametreleri değiştirebilirsin:

**Advanced Mode:**
- `ADVANCED_MIN_SCORE`: Minimum sinyal skoru (default: 8)
- `ADVANCED_MIN_CRITERIA`: Minimum uyumlu kriter sayısı (default: 5)
- `FIB_LOOKBACK`: Fibonacci swing lookback (default: 50)
- `SR_SWING_LOOKBACK`: S/R swing tespiti (default: 5)
- `FUTURES_EXTREME_FUNDING`: Aşırı funding threshold (default: 0.001)

**Global:**
- `BTC_FILTER_ENABLED`: BTC korelasyon filtresi
- `MTF_ENABLED`: Multi-timeframe teyidi
- `SESSION_FILTER_ENABLED`: Session timing filtresi
- `MIN_CONFLUENCE_SCORE`: Minimum confluence (0.70 = %70)

## 📝 Backtest

Sadece scalp modu için backtest mevcut:

```bash
./gradlew run --args="--backtest=scalp --symbol=BTCUSDT --limit=1000"
```

Advanced futures backtest (kronolojik portföy, sabit risk ve 60/20/20 zaman segmentleri):

```bash
./gradlew run --args="--backtest=advanced --market=FUTURES --symbols=BTCUSDT,ETHUSDT,BNBUSDT,SOLUSDT,XRPUSDT,DOGEUSDT --timeframe=15m --limit=17520 --max-bars=96"
```

Tek çevrim futures paper doğrulaması (gerçek emir göndermez):

```bash
./gradlew run --args="--paper=true --paper-once=true --paper-market=FUTURES --symbols=BTCUSDT,ETHUSDT,BNBUSDT,SOLUSDT,XRPUSDT,DOGEUSDT --timeframe=15m --max-bars=96"
```

Futures sembolleri açıkça verilmezse hacim, spread ve en az 90 günlük geçmiş
filtresiyle dinamik olarak 15 USDT perpetual parite seçilir. Evren büyüklüğü
gerektiğinde `--universe-size=15` ile değiştirilebilir.

Sürekli paper izleme için `--paper-once=true` kaldırılır. Paper işlemleri
`paper-trades-state.bin` içinde atomik olarak saklanır; işlem başı varsayılan
risk %0,5, toplam açık risk üst sınırı %2'dir. Paper modu gerçek Binance emri
oluşturmaz.

Spot paper doğrulaması ayrı state, health ve log dosyalarıyla çalışır. Sembol
verilmezse stablecoin/fiat/leveraged ürünleri eleyerek, spread'i `%0,08` altında
ve en az 90 günlük geçmişi olan hacimli ilk 25 Spot USDT paritesini seçer:

```bash
./gradlew run --args="--paper=true --paper-market=SPOT --timeframe=15m --max-bars=96"
```

Spot dosyaları `paper-trades-state-spot.bin`,
`runtime/health-spot.properties` ve `logs/spot-application.log` yollarındadır.
Spot readiness raporu `--report=paper --paper-market=SPOT` ile alınır.

Çalışma sağlığı `runtime/health.properties`, yapılandırılmış olaylar ise
`logs/application.log` dosyasına yazılır. Bilgisayar uykuya girerse tarama
boşluğu kaydedilir; açık işlemler için kaçırılan mumlar uyanışta muhafazakâr
stop-öncelikli kuralla yeniden değerlendirilir. Kesintisiz forward test için
uyku kapatılmalı veya uygulama sürekli açık bir sunucuda çalıştırılmalıdır.

Canlıya hazırlık raporu:

```bash
./gradlew run --args="--report=paper"
```

Raporun `LIVE READINESS=PASS` vermesi için en az 100 kapanmış işlem, 28 gün
forward test, pozitif net sonuç, en az 1.20 profit factor, tanımlı drawdown
sınırı ve taze/başarılı heartbeat birlikte gereklidir. Bu kapı kâr garantisi
değildir; yalnızca yetersiz örneklemle gerçek paraya geçilmesini engeller.

## 🚨 Uyarılar

- **Manual Trading Aracıdır**: Otomatik emir göndermez
- **Risk Yönetimi**: Her zaman stop loss kullan
- **Position Sizing**: Sermayenin max %1-2'sini risk et
- **Doğrulama**: Sinyali kendi analizinle doğrula
- **Test Et**: Paper trading ile test et

## 📚 Teknik Detaylar

### Puanlama Sistemi

Her kriter +2 (güçlü bullish), +1 (zayıf bullish), 0 (nötr), -1 (zayıf bearish), -2 (güçlü bearish) puan verir.

**Kriterler:**
- EMA Yapısı (20/50/100/200)
- RSI (oversold/overbought + divergence)
- MACD (crossover + histogram)
- ADX (trend gücü)
- ATR (volatilite)
- Volume (spike tespiti)
- Support/Resistance (proximity)
- Fibonacci (golden zone)
- Patterns (candlestick + chart)

**Karar Kuralları:**
- Score ≥ +8 + min 5 pozitif kriter = **LONG**
- Score ≤ -8 + min 5 negatif kriter = **SHORT**
- Diğer = **NO TRADE**

### Market Regime

- **TREND**: ADX > 25, net EMA yapısı
- **RANGE**: ADX < 20, düşük volatilite
- **VOLATILE**: Yüksek ATR, belirsiz yön
- **UNCLEAR**: Karışık sinyaller

### Multi-Timeframe

Higher timeframe trend yönü ile uyumsuz sinyaller filtrelenir.

## 📖 Lisans

MIT License

---

**⚠️ Risk Uyarısı:** Kripto para ticareti yüksek risk içerir. Bu araç sadece bilgi amaçlıdır, yatırım tavsiyesi değildir.
