# Windows Devir Notu

Bu dosya, projeyi başka bir bilgisayarda ve yeni bir terminal/agent oturumunda
aynı bağlamla devam ettirmek için hazırlanmıştır. Yeni oturumun ilk işi bu
dosyayı, `README.md` dosyasını ve `.claude/trading_rulebook_strategy_spec.md`
dosyasını okumak olmalıdır.

## Yeni oturumda kullanılacak ilk mesaj

> Bu repository içindeki `WINDOWS_HANDOFF.md`, `README.md` ve
> `.claude/trading_rulebook_strategy_spec.md` dosyalarını tamamen oku. Git
> durumunu, testleri, `paper-trades-state.bin`, `runtime/health.properties` ve
> son uygulama loglarını kontrol et. Devir notundaki mevcut bağlamdan devam et;
> bitmiş işleri yeniden yapma. Gerçek emir açma, readiness kapısı geçmeden ve
> testnet emir altyapısı tamamlanmadan etkinleştirilmemelidir.

## Son durum — 14 Temmuz 2026, Europe/Istanbul

- Son commit: `9d56401 Improve strategy validation and paper trading reliability`
- Commit yazarı normal yerel Git kullanıcısıdır; remote'a push yapılmadı.
- Çalışma ağacı bu not eklenmeden önce temizdi.
- Paper motoru Mac üzerinde 16 saat 59 dakika kesintisiz çalıştıktan sonra,
  bilgisayar ısındığı için kontrollü olarak durduruldu.
- Durdurma anında açık işlem: `0`; bekleyen işlem: `0`.
- Paper market: `FUTURES`; timeframe: `15m`.
- Semboller: `BTCUSDT, ETHUSDT, BNBUSDT, SOLUSDT, XRPUSDT, DOGEUSDT`.
- Varsayımsal hesap: `$10,000`; işlem başı risk: `%0.5` (`$50`).
- Eşzamanlı aktif işlem sınırı: `4`; toplam hedef risk sınırı: `%2`.
- Kapanmış işlem: `4`; pozitif sonuç: `3`; zarar: `1`.
- Kayıtlı net PnL: `+$57.45`; profit factor: `2.09`;
  maksimum drawdown: `$52.61`.
- Son DOGE short işlem `-$52.61`, `-1R` ile stop oldu.
- Readiness: `FAIL`; örneklem ve süre yetersiz.
- Bu sonuçlar kâr garantisi değildir. İlk üç işlem eski motor sırasında Mac
  uykuya girdiği için performans kanıtı olarak tek başına kabul edilmemelidir.

## Tamamlanan işler

- Fibonacci trend yönü hatası düzeltildi.
- RSI ve yön-duyarlı puanlama düzeltildi; karşıt kanıt artık ilgili yöne puan
  yazmıyor.
- Hardcoded coin allowlist kaldırıldı.
- Futures long/short sınıflandırması ve minimum R hedefleri düzeltildi.
- Kronolojik, sabit riskli portföy backtest'i; concurrency risk sınırı;
  funding; maliyetler ve 60/20/20 development/validation/out-of-sample raporu
  eklendi.
- Paper trade state atomik olarak `paper-trades-state.bin` dosyasına yazılıyor.
- Restart sonrası risk durumu geri yükleniyor.
- Kalıcı yapılandırılmış log `logs/application.log` dosyasına yazılıyor.
- Atomik heartbeat `runtime/health.properties` dosyasına yazılıyor.
- Uyku/tarama boşluğu algılama ve kaçırılan açık işlem mumlarını muhafazakâr,
  stop-öncelikli yeniden değerlendirme eklendi.
- Canlıya hazırlık raporu eklendi.
- JUnit 5 eklendi; toplam 8 test son çalıştırmada geçti.
- README çalışma/backtest/paper komutlarıyla güncellendi.

## Bir yıllık advanced backtest referansı

Bu sonuç ileriye dönük garanti veya beklenen kazanç değildir:

- 6 coin, futures, 15m; 155,175 mum.
- 1,136 kabul edilen işlem; 44 portföy risk reddi.
- Ortalama `+0.603R`; profit factor `3.84`; max drawdown `%3.78`.
- OOS: 220 işlem; `+0.537R`; profit factor `3.26`.
- Compounded sonuç (`+2915%`) yalnızca `%0.5` sabit kesirli matematiksel
  simülasyondur; gerçek getiri tahmini olarak kullanılmamalıdır.

## Canlıya hazırlık kapısı

`gradlew.bat run --args="--report=paper"` komutu şu koşulları denetler:

- en az 100 kapanmış paper işlem;
- en az 28 takvim günü değiştirilmemiş forward test;
- pozitif net sonuç;
- profit factor en az `1.20`;
- max drawdown en fazla `$1,000`;
- başarılı ve taze heartbeat.

Bu eşikler geçilse bile kâr garanti edilmez. Gerçek emir katmanı henüz yoktur.
Önce Binance Futures testnet üzerinde signed request, server-time sync,
exchange quantity/price filters, idempotent client order ID, reduce-only stop,
partial TP, reconciliation ve kill switch birlikte geliştirilmelidir.

## Windows'a taşınacak dosyalar

Repository klasörünün tamamını, gizli dosyalar dahil kopyala. Özellikle:

- `.git/` — commit geçmişi;
- `.claude/trading_rulebook_strategy_spec.md` — ignore edilen yerel rehber;
- `paper-trades-state.bin` — paper işlem geçmişi;
- `logs/application.log` — ayrıntılı çalışma geçmişi;
- `runtime/health.properties` — son heartbeat (Windows'ta başlayınca yenilenir);
- `.env` — yalnızca güvenli/offline yöntemle; paylaşma veya commit etme.

`build/` ve `.gradle/` kopyalanmak zorunda değildir. Windows bunları yeniden
oluşturabilir. `.env`, state ve log dosyaları Git tarafından özellikle ignore
edilir; yalnızca `git clone` yapmak bunları getirmez.

## Windows başlangıç adımları

1. Java 17 kur ve `java -version` ile doğrula.
2. Proje kökünde testleri çalıştır:

   ```bat
   gradlew.bat test
   ```

3. Önce tek çevrim doğrula:

   ```bat
   gradlew.bat run --args="--paper=true --paper-once=true --paper-market=FUTURES --symbols=BTCUSDT,ETHUSDT,BNBUSDT,SOLUSDT,XRPUSDT,DOGEUSDT --timeframe=15m --max-bars=96"
   ```

4. Tek çevrim başarılıysa sürekli paper başlat:

   ```bat
   gradlew.bat run --args="--paper=true --paper-market=FUTURES --symbols=BTCUSDT,ETHUSDT,BNBUSDT,SOLUSDT,XRPUSDT,DOGEUSDT --timeframe=15m --max-bars=96"
   ```

5. Windows güç ayarlarında prize takılıyken uyku zaman aşımını `Never` yap.
   Kapağı kapatma eylemini gerekiyorsa `Do nothing` olarak ayarla. Ekranın
   kapanması sorun değildir; bilgisayarın uyumaması gerekir.
6. İlk sürekli çevrimden sonra `runtime/health.properties` içinde
   `success=true` ve güncel `updatedAt` bulunduğunu doğrula.

## Bilinen eksikler ve sonraki işler

- Gerçek Binance emir yürütme altyapısı yok; paper dışına çıkılmamalı.
- Binance Futures testnet entegrasyonu ve emir yaşam döngüsü testleri gerekli.
- Log rotasyonu henüz uygulanmadı; uzun çalışmada dosya boyutu izlenmeli.
- Tek-instance kilidi yok; Windows'ta aynı anda iki paper motoru başlatılmamalı.
- Heartbeat/performans için Telegram günlük özet ve stale alarmı eklenebilir.
- State dosyası trade yaşam döngüsü olaylarında persist ediliyor. Açık işlem
  içindeki her bar sayacı her çevrimde persist edilmiyor; restart dayanıklılığı
  için bu alanlar periyodik kaydedilmeli.
- Forward test sırasında strateji parametreleri değiştirilirse 28 günlük ölçüm
  yeniden başlatılmalı ve sürüm/commit hash'i rapora yazılmalı.

## Faydalı dosyalar

- `src/main/java/app/Main.java`
- `src/main/java/app/domain/service/PaperTradingService.java`
- `src/main/java/app/application/backtest/Backtest.java`
- `src/main/java/app/application/report/PaperPerformanceReport.java`
- `src/main/java/app/util/Log.java`
- `src/main/java/app/util/RuntimeHealth.java`
- `src/main/java/app/infrastructure/store/PaperTradeStore.java`
- `README.md`
- `.claude/trading_rulebook_strategy_spec.md`

