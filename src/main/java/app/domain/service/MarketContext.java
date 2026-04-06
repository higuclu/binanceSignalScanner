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
import java.util.List;

/**
 * BTC trend analizi ve genel piyasa durumu.
 * Altcoin sinyallerini BTC trendine göre filtreler.
 */
public final class MarketContext {
  private final MarketApi api;

  // Cache
  private long lastUpdate = 0;
  private Trend btcTrend = Trend.NEUTRAL;
  private double btcTrendStrength = 0.0;

  private static final long CACHE_MS = 60_000; // 1 dakika cache

  public MarketContext(MarketApi api) {
    this.api = api;
  }

  public enum Trend {
    BULLISH,   // BTC yükseliyor - LONG sinyalleri geçerli
    BEARISH,   // BTC düşüyor - SHORT sinyalleri geçerli
    NEUTRAL    // BTC sideways - tüm sinyaller geçerli
  }

  /**
   * BTC trend durumunu günceller ve döndürür.
   */
  public Trend getBtcTrend() throws Exception {
    refreshIfNeeded();
    return btcTrend;
  }

  /**
   * BTC trend gücünü döndürür (0-1 arası).
   */
  public double getBtcTrendStrength() throws Exception {
    refreshIfNeeded();
    return btcTrendStrength;
  }

  /**
   * Verilen sinyal yönünün BTC trendiyle uyumlu olup olmadığını kontrol eder.
   */
  public boolean isAlignedWithBtc(String side) throws Exception {
    // Backtest modunda bypass (canlı veri tarihsel teste uygulanamaz)
    if (Config.BACKTEST_MODE) return true;
    if (!Config.BTC_FILTER_ENABLED) return true;

    Trend trend = getBtcTrend();

    return switch (trend) {
      case BULLISH -> "LONG".equals(side);
      case BEARISH -> "SHORT".equals(side);
      case NEUTRAL -> true;
    };
  }

  /**
   * BTC uyum skoru döndürür (confluence için).
   * Tam uyum = 1.0, uyumsuz = 0.0, neutral = 0.5
   */
  public double getBtcAlignmentScore(String side) throws Exception {
    // Backtest modunda neutral skor döndür
    if (Config.BACKTEST_MODE) return 0.5;
    if (!Config.BTC_FILTER_ENABLED) return 0.5;

    Trend trend = getBtcTrend();
    double strength = getBtcTrendStrength();

    if (trend == Trend.NEUTRAL) {
      return 0.5;
    }

    boolean aligned = (trend == Trend.BULLISH && "LONG".equals(side)) ||
                      (trend == Trend.BEARISH && "SHORT".equals(side));

    if (aligned) {
      return 0.5 + (strength * 0.5); // 0.5 - 1.0 arası
    } else {
      return 0.5 - (strength * 0.5); // 0.0 - 0.5 arası
    }
  }

  private void refreshIfNeeded() throws Exception {
    long now = System.currentTimeMillis();
    if (now - lastUpdate < CACHE_MS) return;

    List<Candle> candles = api.fetchKlines(
        Config.BTC_SYMBOL,
        Config.BTC_TREND_INTERVAL,
        Config.MTF_KLINE_LIMIT
    );

    if (candles.size() < Config.BTC_TREND_EMA_SLOW + 5) {
      btcTrend = Trend.NEUTRAL;
      btcTrendStrength = 0.0;
      lastUpdate = now;
      return;
    }

    int n = candles.size();
    double[] close = new double[n];
    for (int i = 0; i < n; i++) {
      close[i] = candles.get(i).close;
    }

    double[] emaFast = Indicators.ema(close, Config.BTC_TREND_EMA_FAST);
    double[] emaSlow = Indicators.ema(close, Config.BTC_TREND_EMA_SLOW);

    // Son kapanmış mumu kullan (n-2), açık mum değişebilir (repaint riski)
    int idx = n - 2;
    if (idx < 0) idx = n - 1; // fallback

    double lastClose = close[idx];
    double eFast = emaFast[idx];
    double eSlow = emaSlow[idx];

    double diff = (eFast - eSlow) / lastClose;
    double absDiff = Math.abs(diff);

    if (absDiff < Config.BTC_TREND_STRENGTH_MIN) {
      btcTrend = Trend.NEUTRAL;
      btcTrendStrength = absDiff / Config.BTC_TREND_STRENGTH_MIN;
    } else if (diff > 0) {
      btcTrend = Trend.BULLISH;
      btcTrendStrength = Math.min(1.0, absDiff / 0.005); // %0.5'te max güç
    } else {
      btcTrend = Trend.BEARISH;
      btcTrendStrength = Math.min(1.0, absDiff / 0.005);
    }

    lastUpdate = now;
  }

  /**
   * Trend durumunu okunabilir string olarak döndürür.
   */
  public String getTrendDescription() throws Exception {
    Trend t = getBtcTrend();
    double s = getBtcTrendStrength();
    String strength = s > 0.7 ? "STRONG" : s > 0.4 ? "MODERATE" : "WEAK";
    return String.format("BTC=%s (%s, %.0f%%)", t, strength, s * 100);
  }
}
