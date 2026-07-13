package app.config;

import app.domain.model.*;
import app.domain.indicator.*;
import app.domain.analysis.*;
import app.domain.service.*;
import app.infrastructure.api.*;
import app.infrastructure.store.*;
import app.application.strategy.*;
import app.application.backtest.*;
import app.application.report.*;
import app.application.notify.*;
import app.util.*;

public final class Config {
  private Config() {}

  // Binance base URL'leri
  public static final String FUTURES_BASE = "https://fapi.binance.com";
  public static final String SPOT_BASE = "https://api.binance.com";

  // Scheduler
  public static final int SCAN_EVERY_SECONDS = 30;

  // Universe
  public static final int TOP_N_BY_QUOTE_VOLUME = 25;
  public static final double MIN_PRICE = 0.0005;

  // ============================================================================
  // BACKTEST MODE (Runtime flag - filtreler bypass edilir)
  // ============================================================================
  // Backtest sırasında BTC/MTF/Session filtreleri canlı veri kullandığı için
  // geçmiş veriye uygulanamaz. Bu flag aktifken bu filtreler bypass edilir.
  public static volatile boolean BACKTEST_MODE = false;

  // ============================================================================
  // SPOT TRADING SETTINGS
  // ============================================================================
  // LONG sinyalleri hem SPOT hem FUTURES için geçerli
  // SHORT sinyalleri sadece FUTURES için geçerli
  // Spot için ayrı ATR çarpanları (kaldıraç olmadığı için daha yüksek TP mantıklı)
  public static final double SPOT_SL_ATR_MULT = 2.0;  // SL = 2x ATR
  public static final double SPOT_TP_ATR_MULT = 4.0;  // TP = 4x ATR
  // Spot için minimum hedefler
  public static final double SPOT_MIN_SL_PCT = 0.015; // Minimum %1.5 SL
  public static final double SPOT_MIN_TP_PCT = 0.025; // Minimum %2.5 TP

  // ============================================================================
  // GLOBAL FILTERS (Tüm stratejiler için geçerli)
  // ============================================================================

  // BTC Korelasyon Filtresi
  public static final boolean BTC_FILTER_ENABLED = true;
  public static final String BTC_SYMBOL = "BTCUSDT";
  public static final String BTC_TREND_INTERVAL = "15m";
  public static final int BTC_TREND_EMA_FAST = 9;
  public static final int BTC_TREND_EMA_SLOW = 21;
  public static final double BTC_TREND_STRENGTH_MIN = 0.0015; // %0.15 - güçlü fırsatlar için daha net BTC trendi

  // Multi-Timeframe Confirmation
  public static final boolean MTF_ENABLED = true;
  public static final String MTF_HIGHER_INTERVAL_SCALP = "15m";    // Scalp için 5m -> 15m teyidi
  public static final String MTF_HIGHER_INTERVAL_INTRADAY = "1h";  // Intraday için 15m -> 1h teyidi
  public static final int MTF_KLINE_LIMIT = 100;

  // Session Timing (UTC saatleri)
  public static final boolean SESSION_FILTER_ENABLED = true;
  public static final int ASIA_START_HOUR = 0;      // 00:00 UTC (Asya açılışı)
  public static final int ASIA_END_HOUR = 8;        // 08:00 UTC
  public static final int EUROPE_START_HOUR = 8;    // 08:00 UTC (Avrupa açılışı)
  public static final int EUROPE_END_HOUR = 14;     // 14:00 UTC
  public static final int US_START_HOUR = 14;       // 14:00 UTC (US açılışı)
  public static final int US_END_HOUR = 21;         // 21:00 UTC

  // Market Structure (Smart Money Concepts)
  public static final boolean MARKET_STRUCTURE_ENABLED = true;
  public static final int SWING_LOOKBACK = 5;       // Swing high/low tespit için lookback
  public static final int ORDER_BLOCK_LOOKBACK = 20; // Order block arama aralığı

  // Minimum Confluence Score (0-1 arası, sinyal için gereken minimum)
  // 0.50 = orta kalite, 0.60 = yüksek kalite, 0.70+ = sadece güçlü fırsatlar
  public static final double MIN_CONFLUENCE_SCORE = 0.70;

  // ============================================================================
  // SCALP MODE (5m) - v2.1 Optimized (SL/Entry düzeltmeleri)
  // ============================================================================
  public static final String SCALP_INTERVAL = "5m";
  public static final int SCALP_KLINE_LIMIT = 250;

  // ATR% filtresi
  public static final double SCALP_ATR_PCT_MIN = 0.0020; // 0.20% - minimum volatilite
  public static final double SCALP_ATR_PCT_MAX = 0.0100; // 1.00% - daha geniş aralık

  // Entry buffer - ARTIRILDI (gerçek breakout doğrulaması için)
  public static final double SCALP_ENTRY_BUFFER_PCT = 0.0015; // 0.15% (was 0.03%)
  public static final double SCALP_ENTRY_NEAR_PCT = 0.0015;   // 0.15%

  // Dinamik Stop/TP (ATR bazlı) - DAHA GENİŞ
  public static final boolean SCALP_DYNAMIC_SL_TP = true;
  public static final double SCALP_SL_ATR_MULT = 2.0;  // 2.0 x ATR (was 1.5) - daha geniş stop
  public static final double SCALP_TP_ATR_MULT = 3.0;  // 3.0 x ATR (was 2.5) - R:R = 1:1.5
  public static final double SCALP_SL_MIN_PCT = 0.0040; // Minimum %0.40 SL (was 0.25%)
  public static final double SCALP_SL_MAX_PCT = 0.0120; // Maximum %1.20 SL (was 0.80%)
  public static final double SCALP_TP_MIN_PCT = 0.0060; // Minimum %0.60 TP (was 0.40%)
  public static final double SCALP_TP_MAX_PCT = 0.0200; // Maximum %2.00 TP (was 1.50%)

  // Fallback sabit yüzdeler (dinamik kapalıysa)
  public static final double SCALP_TP_PCT = 0.0080; // +0.80%
  public static final double SCALP_SL_PCT = 0.0050; // -0.50%

  // EMA parametreleri
  public static final int SCALP_EMA_FAST = 9;   // 9 EMA (was 8)
  public static final int SCALP_EMA_SLOW = 21;

  // ATR periyodu
  public static final int SCALP_ATR_LEN = 14;

  // Breakout lookback - ARTIRILDI (daha güvenilir seviyeler)
  public static final int SCALP_BREAKOUT_LOOKBACK = 20; // was 12

  // Breakout confirmation - YENİ
  public static final boolean SCALP_REQUIRE_CLOSE_CONFIRMATION = true; // Mum kapanışı seviye üstünde olmalı
  // Entry'yi close fiyatına göre hesapla (true) veya wick seviyesine göre (false)
  // Close-based entry daha tutarlı ama daha az agresif
  public static final boolean SCALP_ENTRY_FROM_CLOSE = true;

  // Cooldown
  public static final int SCALP_SIGNAL_COOLDOWN_SECONDS = 300; // 5 dakika

  // Volume spike - DÜŞÜRÜLDÜ (daha fazla fırsat)
  public static final int SCALP_VOLUME_LOOKBACK = 10;
  public static final double SCALP_VOLUME_MULT = 1.5; // 1.5x (was 1.8)

  // Spread filtresi
  public static final double SCALP_MAX_SPREAD_PCT = 0.0008; // 0.08%

  // RSI Filtresi (yeni)
  public static final boolean SCALP_RSI_FILTER = true;
  public static final int SCALP_RSI_LEN = 14;
  public static final double SCALP_RSI_LONG_MIN = 40.0;   // Aşırı satım değil
  public static final double SCALP_RSI_LONG_MAX = 70.0;   // Aşırı alım değil
  public static final double SCALP_RSI_SHORT_MIN = 30.0;
  public static final double SCALP_RSI_SHORT_MAX = 60.0;

  // ADX Trend Filtresi (trend gücü)
  public static final boolean SCALP_ADX_FILTER = true;
  public static final int SCALP_ADX_LEN = 14;
  public static final double SCALP_ADX_MIN = 20.0; // 20-25 arası: trend var/yok eşiği

  // ============================================================================
  // BACKTEST (SCALP)
  // ============================================================================
  public static final int SCALP_BACKTEST_KLINE_LIMIT = 1000;
  public static final int SCALP_BACKTEST_MAX_BARS_AFTER_SIGNAL = 36; // 36*5m = 3 saat
  // Spread + Slippage maliyeti (gerçekçi backtest için)
  // Entry ve exit'te uygulanır, toplam maliyet 2x olur
  public static final double BACKTEST_SPREAD_SLIPPAGE_PCT = 0.0005; // 0.05% (tek yön)
  public static final double BACKTEST_RISK_PER_TRADE = 0.005; // Equity'nin %0.5'i / işlem
  public static final double BACKTEST_MAX_OPEN_RISK = 0.02; // Toplam açık risk: equity'nin %2'si
  public static final boolean BACKTEST_VERBOSE = false;
  public static final double PAPER_MAX_FUTURES_NOTIONAL_MULTIPLE = 3.0;
  public static final double PAPER_MAX_SPOT_NOTIONAL_MULTIPLE = 1.0;

  // ============================================================================
  // LOGGING
  // ============================================================================
  public static final boolean LOG_SIGNALS = true;
  public static final String LOG_PATH = "signals.csv";
  public static final boolean APP_LOG_ENABLED = true;
  public static final String APP_LOG_PATH = "logs/application.log";
  public static final String HEALTH_PATH = "runtime/health.properties";
  public static final int HEALTH_STALE_AFTER_SECONDS = 120;

  // ============================================================================
  // INTRADAY MODE (15m) - v2.1 Optimized
  // ============================================================================
  public static final String INTRADAY_INTERVAL = "15m";
  public static final int INTRADAY_KLINE_LIMIT = 250;

  public static final int INTRADAY_EMA_FAST = 21;
  public static final int INTRADAY_EMA_SLOW = 55;
  public static final int INTRADAY_RSI_LEN = 14;
  public static final int INTRADAY_ATR_LEN = 14;

  // RSI aralıkları - daha dar, daha kaliteli
  public static final double INTRADAY_RSI_LONG_MIN = 40.0;
  public static final double INTRADAY_RSI_LONG_MAX = 60.0;  // was 65
  public static final double INTRADAY_RSI_SHORT_MIN = 40.0; // was 35
  public static final double INTRADAY_RSI_SHORT_MAX = 60.0;

  // Pullback - biraz genişletildi
  public static final double INTRADAY_PULLBACK_PCT = 0.008; // 0.8% (was 0.5%)
  public static final double INTRADAY_ENTRY_BUFFER_PCT = 0.0010; // 0.10% (was 0.03%)

  // ATR bazlı SL/TP - DAHA GENİŞ
  public static final double INTRADAY_STOP_ATR_MULT = 2.0;  // was 1.5
  public static final double INTRADAY_TP_ATR_MULT = 3.0;    // was 2.5 (R:R = 1:1.5)

  // MACD Confirmation (yeni)
  public static final boolean INTRADAY_MACD_FILTER = true;
  public static final int MACD_FAST = 12;
  public static final int MACD_SLOW = 26;
  public static final int MACD_SIGNAL = 9;

  // RSI Divergence (yeni)
  public static final boolean INTRADAY_DIVERGENCE_CHECK = true;
  public static final int DIVERGENCE_LOOKBACK = 14;

  // ============================================================================
  // CONFLUENCE WEIGHTS (Sinyal skoru için ağırlıklar)
  // ============================================================================
  public static final double WEIGHT_TREND = 0.20;          // EMA trend
  public static final double WEIGHT_MTF = 0.20;            // Multi-timeframe
  public static final double WEIGHT_BTC = 0.15;            // BTC korelasyonu
  public static final double WEIGHT_VOLUME = 0.15;         // Hacim
  public static final double WEIGHT_RSI = 0.10;            // Momentum
  public static final double WEIGHT_STRUCTURE = 0.10;      // Market structure
  public static final double WEIGHT_SESSION = 0.10;        // Session timing

  // ============================================================================
  // ADVANCED MODE - Multi-Criteria Analysis (Based on Trading Rulebook)
  // ============================================================================
  public static final String ADVANCED_INTERVAL = "15m";  // Primary timeframe for advanced analysis

  // Score thresholds (rulebook sec. 9)
  public static final int ADVANCED_SCORE_FUTURES_STRONG = 85;  // 85+ = Futures Long/Short
  public static final int ADVANCED_SCORE_SPOT_STRONG = 70;     // 70-84 = Spot Long / controlled Futures
  public static final int ADVANCED_SCORE_SPOT_SELECTIVE = 55;  // 55-69 = Selective Spot Long
  public static final int ADVANCED_SCORE_WATCHLIST = 40;       // 40-54 = Watchlist, no trade
  public static final int ADVANCED_SCORE_NO_TRADE = 39;        // <39 = NO TRADE

  public static final int ADVANCED_MIN_CRITERIA = 5;     // Minimum number of aligned criteria

  // Fibonacci settings (rulebook sec. 7)
  public static final int FIB_LOOKBACK = 50;             // Bars to look back for swing high/low
  public static final double FIB_TOLERANCE = 0.01;       // 1% tolerance for confluence

  // S/R settings (rulebook sec. 2)
  public static final int SR_SWING_LOOKBACK = 5;         // Swing detection lookback
  public static final double SR_TOLERANCE = 0.01;        // 1% tolerance for S/R proximity

  // Futures filters (rulebook sec. 8)
  // Funding rate threshold: ±0.03% per 8 hours = ±0.000375 (using 0.0004 for simplicity)
  public static final double FUTURES_EXTREME_FUNDING = 0.0004;  // ±0.04% funding rate threshold

  // Risk/Reward minimums (rulebook sec. 10)
  public static final double MIN_RR_SPOT = 2.0;          // Minimum 1:2 for spot
  public static final double MIN_RR_FUTURES = 2.5;       // Minimum 1:2.5 for futures
  public static final double MIN_RR_VOLATILE = 3.0;      // Minimum 1:3 for volatile markets
  public static final double MIN_RR_ABSOLUTE = 1.8;      // Absolute minimum, reject below this

  // Volume settings (rulebook sec. 2)
  public static final int VOLUME_RVOL_LOOKBACK = 20;     // RVOL = volume / avg(20)
  public static final double VOLUME_RVOL_MIN_BREAKOUT = 1.5;  // Minimum 1.5x for breakouts

  // ATR multipliers based on market regime (rulebook sec. 10)
  public static final double ATR_MULT_TREND = 1.2;       // k for trend markets
  public static final double ATR_MULT_RANGE = 1.0;       // k for range markets
  public static final double ATR_MULT_VOLATILE_MIN = 1.8; // k for volatile markets
  public static final double ATR_MULT_VOLATILE_MAX = 2.2;

  // ============================================================================
  // TELEGRAM NOTIFICATION
  // ============================================================================
  // .env dosyasından veya environment variables'dan okunur
  public static final boolean TELEGRAM_ENABLED = true;
  public static String getTelegramBotToken() { return EnvLoader.get("TELEGRAM_BOT_TOKEN"); }
  public static String getTelegramChatId() { return EnvLoader.get("TELEGRAM_CHAT_ID"); }

  // Deduplication: Aynı sinyali tekrar gönderme (dakika cinsinden)
  public static final int TELEGRAM_DEDUP_MINUTES = 10;
}
