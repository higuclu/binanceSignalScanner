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
 * INTRADAY MODE (15m) - Optimize edilmiş versiyon.
 *
 * Özellikler:
 * - Multi-Timeframe confirmation (15m -> 1h)
 * - BTC korelasyon filtresi
 * - MACD trend confirmation
 * - RSI Divergence detection
 * - Market Structure analizi
 * - Session timing
 * - Confluence-bazlı skor sistemi
 */
public final class IntradayStrategy {
  private final MarketApi api;
  private final MarketContext marketContext;
  private final MultiTimeframe mtf;
  private final String market;
  private final boolean allowShort;

  public IntradayStrategy(MarketApi api, MarketContext marketContext, MultiTimeframe mtf, String market, boolean allowShort) {
    this.api = api;
    this.marketContext = marketContext;
    this.mtf = mtf;
    this.market = market;
    this.allowShort = allowShort;
  }

  public List<Signal> scan(List<String> symbols) throws Exception {
    List<Signal> out = new ArrayList<>();

    for (String sym : symbols) {
      try {
        List<Candle> candles = api.fetchKlines(sym, Config.INTRADAY_INTERVAL, Config.INTRADAY_KLINE_LIMIT);
        Signal s = build(sym, candles);
        if (s != null) out.add(s);
      } catch (Exception e) {
        // Symbol bazlı hataları yut, devam et
      }
    }
    return out;
  }

  private Signal build(String symbol, List<Candle> candles) throws Exception {
    int minBars = Math.max(
        Math.max(Config.INTRADAY_EMA_SLOW, Config.INTRADAY_ATR_LEN),
        Config.INTRADAY_RSI_LEN
    ) + 20;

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
    double[] emaFast = Indicators.ema(close, Config.INTRADAY_EMA_FAST);
    double[] emaSlow = Indicators.ema(close, Config.INTRADAY_EMA_SLOW);
    double[] rsi = Indicators.rsi(close, Config.INTRADAY_RSI_LEN);
    double[] atr = Indicators.atr(high, low, close, Config.INTRADAY_ATR_LEN);
    Indicators.MacdResult macd = Indicators.macd(close);

    // Son kapanmış mum (açık mumu atla - değerleri değişebilir)
    int idx = n - 2;
    if (idx <= 0) return null;

    double lastClose = close[idx];
    double lastHigh = high[idx];
    double lastLow = low[idx];
    double lastRsi = rsi[idx];
    double lastAtr = atr[idx];

    double eFast = emaFast[idx];
    double eSlow = emaSlow[idx];

    // Trend belirleme
    boolean bull = eFast > eSlow;
    boolean bear = eFast < eSlow;

    // Pullback kontrolü (fiyat EMA'ya yakın mı?)
    boolean nearEma = Math.abs(lastClose - eFast) / lastClose <= Config.INTRADAY_PULLBACK_PCT;

    // RSI aralık kontrolü
    boolean okLongRsi = lastRsi >= Config.INTRADAY_RSI_LONG_MIN && lastRsi <= Config.INTRADAY_RSI_LONG_MAX;
    boolean okShortRsi = lastRsi >= Config.INTRADAY_RSI_SHORT_MIN && lastRsi <= Config.INTRADAY_RSI_SHORT_MAX;

    // MACD confirmation
    boolean macdBullish = Indicators.macdBullish(macd, idx);
    boolean macdBearish = !macdBullish;

    String side = null;

    if (bull && nearEma && okLongRsi) {
      // MACD filtresi
      if (Config.INTRADAY_MACD_FILTER && !macdBullish) {
        return null;
      }
      side = "LONG";
    } else if (bear && nearEma && okShortRsi) {
      if (Config.INTRADAY_MACD_FILTER && !macdBearish) {
        return null;
      }
      side = "SHORT";
    }

    if (side == null) return null;
    if (!allowShort && "SHORT".equals(side)) return null;

    // BTC korelasyon filtresi
    if (Config.BTC_FILTER_ENABLED && !symbol.equals(Config.BTC_SYMBOL)) {
      if (!marketContext.isAlignedWithBtc(side)) {
        return null;
      }
    }

    // MTF confirmation
    if (Config.MTF_ENABLED) {
      if (!mtf.isConfirmed(symbol, side, "INTRADAY")) {
        return null;
      }
    }

    // RSI Divergence kontrolü
    Indicators.DivergenceResult divergence = null;
    if (Config.INTRADAY_DIVERGENCE_CHECK) {
      divergence = Indicators.detectDivergence(close, rsi, Config.DIVERGENCE_LOOKBACK);

      // Ters yönde divergence varsa sinyali iptal et
      if ("LONG".equals(side) && divergence.bearishDivergence && divergence.strength > 0.5) {
        return null;
      }
      if ("SHORT".equals(side) && divergence.bullishDivergence && divergence.strength > 0.5) {
        return null;
      }
    }

    // Market Structure analizi
    MarketStructure.StructureResult structure = MarketStructure.analyze(high, low, close, vol);

    // Entry, Stop, TP hesaplama
    // Intraday pullback stratejisi için entry close-based daha tutarlı
    double buffer = lastClose * Config.INTRADAY_ENTRY_BUFFER_PCT;
    double volMult = TradingSession.getVolatilityMultiplier();
    double entry, stop, tp;
    double spotStop = Double.NaN;
    double spotTp = Double.NaN;

    if ("LONG".equals(side)) {
      // Pullback sonrası entry: close + buffer (onaylanmış fiyat)
      entry = lastClose + buffer;
      stop = entry - (Config.INTRADAY_STOP_ATR_MULT * lastAtr * volMult);
      tp = entry + (Config.INTRADAY_TP_ATR_MULT * lastAtr * volMult);
    } else {
      entry = lastClose - buffer;
      stop = entry + (Config.INTRADAY_STOP_ATR_MULT * lastAtr * volMult);
      tp = entry - (Config.INTRADAY_TP_ATR_MULT * lastAtr * volMult);
    }

    // Spot için ayrı SL/TP (sadece LONG)
    if ("SPOT".equals(market) && "LONG".equals(side)) {
      double spotSlDistance = lastAtr * Config.SPOT_SL_ATR_MULT * volMult;
      double spotTpDistance = lastAtr * Config.SPOT_TP_ATR_MULT * volMult;

      double spotSlPct = Math.max(Config.SPOT_MIN_SL_PCT, spotSlDistance / entry);
      double spotTpPct = Math.max(Config.SPOT_MIN_TP_PCT, spotTpDistance / entry);

      spotStop = entry * (1.0 - spotSlPct);
      spotTp = entry * (1.0 + spotTpPct);

      stop = spotStop;
      tp = spotTp;
    }

    // Confluence Score hesaplama
    double score = calculateConfluenceScore(
        symbol, side,
        eFast, eSlow, lastClose, lastRsi,
        macd, idx, vol, structure, divergence
    );

    // Minimum confluence kontrolü
    if (score < Config.MIN_CONFLUENCE_SCORE) {
      return null;
    }

    // Reason string oluştur
    String reason = buildReason(side, lastRsi, lastAtr, macd, idx, structure, divergence);

    return new Signal("INTRADAY", symbol, side, entry, stop, tp, score, reason, market, spotStop, spotTp);
  }

  private double calculateConfluenceScore(
      String symbol, String side,
      double emaFast, double emaSlow, double lastClose, double lastRsi,
      Indicators.MacdResult macd, int idx,
      double[] vol,
      MarketStructure.StructureResult structure,
      Indicators.DivergenceResult divergence
  ) throws Exception {

    double score = 0.0;

    // 1. Trend Score (EMA ayrımı)
    double trendPct = Math.abs(emaFast - emaSlow) / lastClose;
    double trendScore = clamp01(trendPct / 0.005);
    score += Config.WEIGHT_TREND * trendScore;

    // 2. MTF Score
    double mtfScore = 0.5;
    if (Config.MTF_ENABLED) {
      mtfScore = mtf.getMtfScore(symbol, side, "INTRADAY");
    }
    score += Config.WEIGHT_MTF * mtfScore;

    // 3. BTC Alignment Score
    double btcScore = 0.5;
    if (Config.BTC_FILTER_ENABLED && !symbol.equals(Config.BTC_SYMBOL)) {
      btcScore = marketContext.getBtcAlignmentScore(side);
    }
    score += Config.WEIGHT_BTC * btcScore;

    // 4. Volume Score
    double volScore = clamp01(Indicators.volumeRatio(vol, idx, 10) / 2.0);
    score += Config.WEIGHT_VOLUME * volScore;

    // 5. RSI + MACD Score
    double momentumScore = 0.5;

    // RSI optimal bölgede mi?
    if ("LONG".equals(side)) {
      if (lastRsi >= 45 && lastRsi <= 55) momentumScore = 0.8;
      else if (lastRsi >= 40 && lastRsi <= 60) momentumScore = 0.6;
    } else {
      if (lastRsi >= 45 && lastRsi <= 55) momentumScore = 0.8;
      else if (lastRsi >= 40 && lastRsi <= 60) momentumScore = 0.6;
    }

    // MACD histogramı artıyorsa bonus
    if (idx > 0) {
      double histChange = macd.histogram[idx] - macd.histogram[idx - 1];
      if ("LONG".equals(side) && histChange > 0) momentumScore += 0.2;
      if ("SHORT".equals(side) && histChange < 0) momentumScore += 0.2;
    }
    momentumScore = clamp01(momentumScore);
    score += Config.WEIGHT_RSI * momentumScore;

    // 6. Market Structure Score
    double structureScore = MarketStructure.getScoreForSide(structure, side);
    score += Config.WEIGHT_STRUCTURE * structureScore;

    // 7. Session Score
    double sessionScore = TradingSession.getIntradaySessionScore();
    score += Config.WEIGHT_SESSION * sessionScore;

    // Bonus: Aynı yönde divergence varsa
    if (divergence != null) {
      if ("LONG".equals(side) && divergence.bullishDivergence) {
        score += 0.05 * divergence.strength;
      }
      if ("SHORT".equals(side) && divergence.bearishDivergence) {
        score += 0.05 * divergence.strength;
      }
    }

    return Math.round(score * 100.0) / 100.0;
  }

  private String buildReason(
      String side, double lastRsi, double lastAtr,
      Indicators.MacdResult macd, int idx,
      MarketStructure.StructureResult structure,
      Indicators.DivergenceResult divergence
  ) {
    StringBuilder sb = new StringBuilder();

    if ("LONG".equals(side)) {
      sb.append("EMA").append(Config.INTRADAY_EMA_FAST).append(">EMA").append(Config.INTRADAY_EMA_SLOW);
    } else {
      sb.append("EMA").append(Config.INTRADAY_EMA_FAST).append("<EMA").append(Config.INTRADAY_EMA_SLOW);
    }

    sb.append(", pullback≤").append(String.format(Locale.US, "%.1f%%", Config.INTRADAY_PULLBACK_PCT * 100));
    sb.append(", RSI=").append(String.format(Locale.US, "%.1f", lastRsi));
    sb.append(", ATR=").append(String.format(Locale.US, "%.6f", lastAtr));

    // MACD durumu
    if (Indicators.macdBullish(macd, idx)) {
      sb.append(", MACD+");
    } else {
      sb.append(", MACD-");
    }

    // MACD crossover
    int macdSignal = Indicators.macdSignal(macd, idx);
    if (macdSignal == 1) sb.append("(cross-up)");
    if (macdSignal == -1) sb.append("(cross-dn)");

    // Market Structure
    if (structure.bosLong && "LONG".equals(side)) sb.append(", BOS+");
    if (structure.bosShort && "SHORT".equals(side)) sb.append(", BOS+");
    if (structure.chochLong && "LONG".equals(side)) sb.append(", CHoCH+");
    if (structure.chochShort && "SHORT".equals(side)) sb.append(", CHoCH+");

    // Divergence
    if (divergence != null) {
      if (divergence.bullishDivergence && "LONG".equals(side)) {
        sb.append(", bullDiv");
      }
      if (divergence.bearishDivergence && "SHORT".equals(side)) {
        sb.append(", bearDiv");
      }
    }

    // Session
    TradingSession.SessionInfo session = TradingSession.getCurrentSession();
    sb.append(", ").append(session.name);

    return sb.toString();
  }

  private double clamp01(double x) {
    if (x < 0.0) return 0.0;
    if (x > 1.0) return 1.0;
    return x;
  }
}
