package app.domain.service;

import app.config.*;
import app.domain.model.*;
import app.domain.indicator.*;
import app.domain.analysis.*;
import app.infrastructure.api.*;
import app.infrastructure.store.*;
import app.application.strategy.*;
import app.application.backtest.*;
import app.application.report.*;
import app.application.notify.*;
import app.util.*;
import java.util.*;

/**
 * Multi-Timeframe (MTF) Confirmation.
 * Daha yüksek zaman diliminden trend teyidi alır.
 */
public final class MultiTimeframe {
  private final MarketApi api;

  // Cache: symbol -> (timestamp, TrendInfo)
  private final Map<String, CacheEntry> cache = new HashMap<>();
  private static final long CACHE_MS = 30_000; // 30 saniye cache

  public MultiTimeframe(MarketApi api) {
    this.api = api;
  }

  public static class TrendInfo {
    public final boolean bullish;
    public final boolean bearish;
    public final double strength; // 0-1 arası
    public final double emaFast;
    public final double emaSlow;

    public TrendInfo(boolean bullish, boolean bearish, double strength, double emaFast, double emaSlow) {
      this.bullish = bullish;
      this.bearish = bearish;
      this.strength = strength;
      this.emaFast = emaFast;
      this.emaSlow = emaSlow;
    }
  }

  private static class CacheEntry {
    final long timestamp;
    final TrendInfo info;

    CacheEntry(long timestamp, TrendInfo info) {
      this.timestamp = timestamp;
      this.info = info;
    }
  }

  /**
   * Scalp sinyali için MTF teyidi (5m -> 15m).
   */
  public TrendInfo getScalpMtfTrend(String symbol) throws Exception {
    return getTrend(symbol, Config.MTF_HIGHER_INTERVAL_SCALP);
  }

  /**
   * Intraday sinyali için MTF teyidi (15m -> 1h).
   */
  public TrendInfo getIntradayMtfTrend(String symbol) throws Exception {
    return getTrend(symbol, Config.MTF_HIGHER_INTERVAL_INTRADAY);
  }

  /**
   * Sinyalin MTF ile uyumlu olup olmadığını kontrol eder.
   * Güçlü fırsatlar için: MTF trend yönü sinyal yönüyle aynı olmalı.
   */
  public boolean isConfirmed(String symbol, String side, String mode) throws Exception {
    // Backtest modunda bypass (canlı veri tarihsel teste uygulanamaz)
    if (Config.BACKTEST_MODE) return true;
    if (!Config.MTF_ENABLED) return true;

    TrendInfo info = "SCALP".equals(mode)
        ? getScalpMtfTrend(symbol)
        : getIntradayMtfTrend(symbol);

    // Güçlü fırsat = Net MTF trend + sinyal aynı yönde
    if ("LONG".equals(side)) {
      return info.bullish;
    } else {
      return info.bearish;
    }
  }

  /**
   * MTF uyum skoru döndürür (confluence için).
   */
  public double getMtfScore(String symbol, String side, String mode) throws Exception {
    // Backtest modunda neutral skor döndür
    if (Config.BACKTEST_MODE) return 0.5;
    if (!Config.MTF_ENABLED) return 0.5;

    TrendInfo info = "SCALP".equals(mode)
        ? getScalpMtfTrend(symbol)
        : getIntradayMtfTrend(symbol);

    boolean aligned = ("LONG".equals(side) && info.bullish) ||
                      ("SHORT".equals(side) && info.bearish);

    if (aligned) {
      return 0.5 + (info.strength * 0.5);
    } else if (!info.bullish && !info.bearish) {
      // Neutral
      return 0.5;
    } else {
      // Ters yön
      return Math.max(0.0, 0.5 - (info.strength * 0.5));
    }
  }

  private TrendInfo getTrend(String symbol, String interval) throws Exception {
    String key = symbol + "_" + interval;
    long now = System.currentTimeMillis();

    CacheEntry entry = cache.get(key);
    if (entry != null && now - entry.timestamp < CACHE_MS) {
      return entry.info;
    }

    List<Candle> candles = api.fetchKlines(symbol, interval, Config.MTF_KLINE_LIMIT);

    int minBars = Math.max(Config.BTC_TREND_EMA_FAST, Config.BTC_TREND_EMA_SLOW) + 10;
    if (candles.size() < minBars) {
      TrendInfo neutral = new TrendInfo(false, false, 0.0, 0.0, 0.0);
      cache.put(key, new CacheEntry(now, neutral));
      return neutral;
    }

    int n = candles.size();
    double[] close = new double[n];
    for (int i = 0; i < n; i++) {
      close[i] = candles.get(i).close;
    }

    // MTF için EMA 21/55 kullanıyoruz (daha yavaş, daha güvenilir)
    double[] emaFast = Indicators.ema(close, 21);
    double[] emaSlow = Indicators.ema(close, 55);

    // Son kapanmış mumu kullan (n-2), açık mum değişebilir (repaint riski)
    int idx = n - 2;
    if (idx < 0) idx = n - 1; // fallback

    double lastClose = close[idx];
    double eFast = emaFast[idx];
    double eSlow = emaSlow[idx];

    double diff = (eFast - eSlow) / lastClose;
    double absDiff = Math.abs(diff);

    boolean bullish = diff > 0.0005; // %0.05 üstü bullish
    boolean bearish = diff < -0.0005;
    double strength = Math.min(1.0, absDiff / 0.003); // %0.3'te max güç

    TrendInfo info = new TrendInfo(bullish, bearish, strength, eFast, eSlow);
    cache.put(key, new CacheEntry(now, info));

    return info;
  }

  /**
   * Cache'i temizler.
   */
  public void clearCache() {
    cache.clear();
  }
}
