package app.application.strategy;

import app.config.*;
import app.domain.model.*;
import app.domain.indicator.*;
import app.domain.analysis.*;
import app.domain.service.*;
import app.infrastructure.api.*;
import app.infrastructure.store.*;
import app.application.backtest.*;
import app.application.report.*;
import app.application.notify.*;
import app.util.*;
import java.util.*;

/**
 * SCALP MODE (5m) - Optimize edilmiş versiyon.
 *
 * Özellikler:
 * - Multi-Timeframe confirmation (5m -> 15m)
 * - BTC korelasyon filtresi
 * - Market Structure analizi (BOS/CHoCH)
 * - Session timing
 * - Dinamik ATR-bazlı SL/TP
 * - RSI momentum filtresi
 * - Confluence-bazlı skor sistemi
 */
public final class ScalpStrategy {
  private final MarketApi api;
  private final MarketContext marketContext;
  private final MultiTimeframe mtf;
  private final String market;
  private final boolean allowShort;

  public ScalpStrategy(MarketApi api, MarketContext marketContext, MultiTimeframe mtf, String market, boolean allowShort) {
    this.api = api;
    this.marketContext = marketContext;
    this.mtf = mtf;
    this.market = market;
    this.allowShort = allowShort;
  }

  public List<Signal> scan(List<String> symbols) throws Exception {
    List<Signal> out = new ArrayList<>();

    // Session kontrolü
    if (Config.SESSION_FILTER_ENABLED && !TradingSession.isGoodSession("SCALP")) {
      return out;
    }

    for (String sym : symbols) {
      try {
        List<Candle> candles = api.fetchKlines(sym, Config.SCALP_INTERVAL, Config.SCALP_KLINE_LIMIT);
        Signal s = build(sym, candles);
        if (s != null) out.add(s);
      } catch (Exception e) {
        // Symbol bazlı hataları yut, devam et
      }
    }
    return out;
  }

  public Signal build(String symbol, List<Candle> candles) throws Exception {
    int minBars = Math.max(
        Math.max(Config.SCALP_EMA_SLOW, Config.SCALP_ATR_LEN),
        Config.SCALP_BREAKOUT_LOOKBACK
    ) + 10;

    if (candles.size() < minBars) return null;

    int n = candles.size();
    double[] close = new double[n];
    double[] high = new double[n];
    double[] low = new double[n];
    double[] vol = new double[n];

    for (int i = 0; i < n; i++) {
      Candle c = candles.get(i);
      close[i] = c.close;
      high[i] = c.high;
      low[i] = c.low;
      vol[i] = c.volume;
    }

    // Göstergeler
    double[] emaFast = Indicators.ema(close, Config.SCALP_EMA_FAST);
    double[] emaSlow = Indicators.ema(close, Config.SCALP_EMA_SLOW);
    double[] atr = Indicators.atr(high, low, close, Config.SCALP_ATR_LEN);
    double[] rsi = Indicators.rsi(close, Config.SCALP_RSI_LEN);
    double[] adx = Indicators.trendStrength(high, low, close, Config.SCALP_ADX_LEN);

    // Son kapanmış mum (açık mumu atla)
    int idx = n - 2;
    if (idx <= 0) return null;
    if (idx - Config.SCALP_BREAKOUT_LOOKBACK < 0) return null;

    double lastClose = close[idx];
    double lastAtr = atr[idx];
    double lastRsi = rsi[idx];
    double lastAdx = adx[idx];
    double atrPct = lastAtr / lastClose;

    // ATR% filtresi
    if (!(atrPct >= Config.SCALP_ATR_PCT_MIN && atrPct <= Config.SCALP_ATR_PCT_MAX)) {
      return null;
    }

    // ADX trend filtresi (range piyasasında breakout'ları azaltır)
    if (Config.SCALP_ADX_FILTER && lastAdx < Config.SCALP_ADX_MIN) {
      return null;
    }

    // Trend belirleme
    boolean bull = emaFast[idx] > emaSlow[idx];
    boolean bear = emaFast[idx] < emaSlow[idx];

    // Breakout seviyeleri
    int lb = Config.SCALP_BREAKOUT_LOOKBACK;
    double hh = Double.NEGATIVE_INFINITY;
    double ll = Double.POSITIVE_INFINITY;
    for (int i = idx - lb; i < idx; i++) {
      hh = Math.max(hh, high[i]);
      ll = Math.min(ll, low[i]);
    }

    // Breakout kontrolü
    boolean hhBreak = high[idx] > hh;
    boolean llBreak = low[idx] < ll;

    // Close confirmation: Breakout mumunun kapanışı seviyenin ötesinde olmalı
    // Bu, sadece wick ile değil gerçek breakout olduğunu doğrular
    if (Config.SCALP_REQUIRE_CLOSE_CONFIRMATION) {
      // LONG için: close seviyenin üstünde kapanmalı
      // SHORT için: close seviyenin altında kapanmalı
      if (hhBreak && close[idx] <= hh) {
        hhBreak = false; // Sadece wick, gerçek breakout değil
      }
      if (llBreak && close[idx] >= ll) {
        llBreak = false; // Sadece wick, gerçek breakout değil
      }
    }

    String side = null;
    if (bull && hhBreak) {
      side = "LONG";
    } else if (bear && llBreak) {
      side = "SHORT";
    }

    if (side == null) return null;
    if (!allowShort && "SHORT".equals(side)) return null;

    // Volume spike kontrolü
    if (!volumeSpike(vol, idx)) return null;

    // RSI filtresi
    if (Config.SCALP_RSI_FILTER) {
      if ("LONG".equals(side)) {
        if (lastRsi < Config.SCALP_RSI_LONG_MIN || lastRsi > Config.SCALP_RSI_LONG_MAX) {
          return null;
        }
      } else {
        if (lastRsi < Config.SCALP_RSI_SHORT_MIN || lastRsi > Config.SCALP_RSI_SHORT_MAX) {
          return null;
        }
      }
    }

    // BTC korelasyon filtresi
    if (Config.BTC_FILTER_ENABLED && !symbol.equals(Config.BTC_SYMBOL)) {
      if (!marketContext.isAlignedWithBtc(side)) {
        return null;
      }
    }

    // MTF confirmation
    if (Config.MTF_ENABLED) {
      if (!mtf.isConfirmed(symbol, side, "SCALP")) {
        return null;
      }
    }

    // Market Structure analizi
    MarketStructure.StructureResult structure = MarketStructure.analyze(high, low, close, vol);

    // Entry hesaplama
    // Close-based: Onaylanmış breakout fiyatından giriş (close + buffer)
    // Wick-based: Breakout seviyesinden giriş (hh/ll + buffer)
    double buffer = lastClose * Config.SCALP_ENTRY_BUFFER_PCT;
    double entry;
    double stop;
    double tp;
    double spotStop = Double.NaN;
    double spotTp = Double.NaN;

    if ("LONG".equals(side)) {
      entry = Config.SCALP_ENTRY_FROM_CLOSE ? (close[idx] + buffer) : (hh + buffer);

      if (Config.SCALP_DYNAMIC_SL_TP) {
        // Dinamik SL/TP (ATR bazlı)
        double slDistance = lastAtr * Config.SCALP_SL_ATR_MULT * TradingSession.getVolatilityMultiplier();
        double tpDistance = lastAtr * Config.SCALP_TP_ATR_MULT * TradingSession.getVolatilityMultiplier();

        // Min/Max sınırları
        double slPct = slDistance / entry;
        slPct = Math.max(Config.SCALP_SL_MIN_PCT, Math.min(Config.SCALP_SL_MAX_PCT, slPct));

        double tpPct = tpDistance / entry;
        tpPct = Math.max(Config.SCALP_TP_MIN_PCT, Math.min(Config.SCALP_TP_MAX_PCT, tpPct));

        stop = entry * (1.0 - slPct);
        tp = entry * (1.0 + tpPct);
      } else {
        stop = entry * (1.0 - Config.SCALP_SL_PCT);
        tp = entry * (1.0 + Config.SCALP_TP_PCT);
      }
    } else {
      entry = Config.SCALP_ENTRY_FROM_CLOSE ? (close[idx] - buffer) : (ll - buffer);

      if (Config.SCALP_DYNAMIC_SL_TP) {
        double slDistance = lastAtr * Config.SCALP_SL_ATR_MULT * TradingSession.getVolatilityMultiplier();
        double tpDistance = lastAtr * Config.SCALP_TP_ATR_MULT * TradingSession.getVolatilityMultiplier();

        double slPct = slDistance / entry;
        slPct = Math.max(Config.SCALP_SL_MIN_PCT, Math.min(Config.SCALP_SL_MAX_PCT, slPct));

        double tpPct = tpDistance / entry;
        tpPct = Math.max(Config.SCALP_TP_MIN_PCT, Math.min(Config.SCALP_TP_MAX_PCT, tpPct));

        stop = entry * (1.0 + slPct);
        tp = entry * (1.0 - tpPct);
      } else {
        stop = entry * (1.0 + Config.SCALP_SL_PCT);
        tp = entry * (1.0 - Config.SCALP_TP_PCT);
      }
    }

    // Spot için ayrı SL/TP (sadece LONG)
    if ("SPOT".equals(market) && "LONG".equals(side)) {
      double volMult = TradingSession.getVolatilityMultiplier();
      double spotSlDistance = lastAtr * Config.SPOT_SL_ATR_MULT * volMult;
      double spotTpDistance = lastAtr * Config.SPOT_TP_ATR_MULT * volMult;

      double spotSlPct = Math.max(Config.SPOT_MIN_SL_PCT, spotSlDistance / entry);
      double spotTpPct = Math.max(Config.SPOT_MIN_TP_PCT, spotTpDistance / entry);

      spotStop = entry * (1.0 - spotSlPct);
      spotTp = entry * (1.0 + spotTpPct);

      // Spot sinyali için stop/tp değerlerini spot'a eşitle
      stop = spotStop;
      tp = spotTp;
    }

    // Confluence Score hesaplama
    double score = calculateConfluenceScore(
        symbol, side, emaFast[idx], emaSlow[idx], lastClose, atrPct, lastRsi, vol, idx, structure
    );

    // Minimum confluence kontrolü
    if (score < Config.MIN_CONFLUENCE_SCORE) {
      return null;
    }

    // Reason string oluştur
    String reason = buildReason(side, lb, atrPct, lastRsi, structure, score);

    return new Signal("SCALP", symbol, side, entry, stop, tp, score, reason, market, spotStop, spotTp);
  }

  private boolean volumeSpike(double[] vol, int idx) {
    int lb = Config.SCALP_VOLUME_LOOKBACK;
    if (idx - lb < 0) return false;
    double sum = 0.0;
    for (int i = idx - lb; i < idx; i++) sum += vol[i];
    double avg = sum / lb;
    return avg > 0 && vol[idx] >= avg * Config.SCALP_VOLUME_MULT;
  }

  private double volumeMultiple(double[] vol, int idx) {
    int lb = Config.SCALP_VOLUME_LOOKBACK;
    if (idx - lb < 0) return 0.0;
    double sum = 0.0;
    for (int i = idx - lb; i < idx; i++) sum += vol[i];
    double avg = sum / lb;
    if (avg <= 0.0) return 0.0;
    return vol[idx] / avg;
  }

  private double calculateConfluenceScore(
      String symbol, String side,
      double emaFast, double emaSlow, double lastClose,
      double atrPct, double lastRsi,
      double[] vol, int idx,
      MarketStructure.StructureResult structure
  ) throws Exception {

    double score = 0.0;

    // 1. Trend Score (EMA ayrımı)
    double trendPct = Math.abs(emaFast - emaSlow) / lastClose;
    double trendScore = clamp01(trendPct / 0.003);
    score += Config.WEIGHT_TREND * trendScore;

    // 2. MTF Score
    double mtfScore = 0.5;
    if (Config.MTF_ENABLED) {
      mtfScore = mtf.getMtfScore(symbol, side, "SCALP");
    }
    score += Config.WEIGHT_MTF * mtfScore;

    // 3. BTC Alignment Score
    double btcScore = 0.5;
    if (Config.BTC_FILTER_ENABLED && !symbol.equals(Config.BTC_SYMBOL)) {
      btcScore = marketContext.getBtcAlignmentScore(side);
    }
    score += Config.WEIGHT_BTC * btcScore;

    // 4. Volume Score
    double volMult = volumeMultiple(vol, idx);
    double volScore = clamp01((volMult - 1.0) / 1.5);
    score += Config.WEIGHT_VOLUME * volScore;

    // 5. RSI Score (optimal bölgede mi?)
    double rsiScore = 0.5;
    if ("LONG".equals(side)) {
      // LONG için RSI 45-60 ideal
      if (lastRsi >= 45 && lastRsi <= 60) rsiScore = 1.0;
      else if (lastRsi >= 35 && lastRsi <= 70) rsiScore = 0.7;
      else rsiScore = 0.3;
    } else {
      // SHORT için RSI 40-55 ideal
      if (lastRsi >= 40 && lastRsi <= 55) rsiScore = 1.0;
      else if (lastRsi >= 30 && lastRsi <= 65) rsiScore = 0.7;
      else rsiScore = 0.3;
    }
    score += Config.WEIGHT_RSI * rsiScore;

    // 6. Market Structure Score
    double structureScore = MarketStructure.getScoreForSide(structure, side);
    score += Config.WEIGHT_STRUCTURE * structureScore;

    // 7. Session Score
    double sessionScore = TradingSession.getScalpSessionScore();
    score += Config.WEIGHT_SESSION * sessionScore;

    return Math.round(score * 100.0) / 100.0;
  }

  private String buildReason(String side, int lb, double atrPct, double lastRsi,
                              MarketStructure.StructureResult structure, double score) {
    StringBuilder sb = new StringBuilder();

    if ("LONG".equals(side)) {
      sb.append("EMA").append(Config.SCALP_EMA_FAST).append(">EMA").append(Config.SCALP_EMA_SLOW);
      sb.append(", breakout(HH").append(lb).append(")");
      if (Config.SCALP_REQUIRE_CLOSE_CONFIRMATION) sb.append("[confirmed]");
    } else {
      sb.append("EMA").append(Config.SCALP_EMA_FAST).append("<EMA").append(Config.SCALP_EMA_SLOW);
      sb.append(", breakout(LL").append(lb).append(")");
      if (Config.SCALP_REQUIRE_CLOSE_CONFIRMATION) sb.append("[confirmed]");
    }

    sb.append(", ATR%=").append(Fmt.pct(atrPct));
    sb.append(", RSI=").append(String.format(Locale.US, "%.1f", lastRsi));

    // Market Structure bilgisi
    if (structure.bosLong && "LONG".equals(side)) sb.append(", BOS+");
    if (structure.bosShort && "SHORT".equals(side)) sb.append(", BOS+");
    if (structure.chochLong && "LONG".equals(side)) sb.append(", CHoCH+");
    if (structure.chochShort && "SHORT".equals(side)) sb.append(", CHoCH+");

    // Session
    TradingSession.SessionInfo session = TradingSession.getCurrentSession();
    sb.append(", ").append(session.name);

    // Dynamic SL/TP info
    if (Config.SCALP_DYNAMIC_SL_TP) {
      sb.append(", dynSL/TP");
    }

    return sb.toString();
  }

  private double clamp01(double x) {
    if (x < 0.0) return 0.0;
    if (x > 1.0) return 1.0;
    return x;
  }
}
