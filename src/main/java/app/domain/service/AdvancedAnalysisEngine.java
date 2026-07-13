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
 * Advanced Analysis Engine
 *
 * Implements multi-criteria scoring system:
 * - Each criterion scores: +2 (strong bullish), +1 (weak bullish), 0 (neutral), -1 (weak bearish), -2 (strong bearish)
 * - Minimum 5 aligned criteria required for signal
 * - Multi-timeframe confirmation (1D, 4H, 1H, 15M, 5M)
 * - Signal types: SPOT LONG, FUTURES LONG, FUTURES SHORT, NO TRADE
 */
public final class AdvancedAnalysisEngine {
  private final MarketApi api;
  private final String symbol;
  private final boolean allowShort;

  public AdvancedAnalysisEngine(MarketApi api, String symbol, boolean allowShort) {
    this.api = api;
    this.symbol = symbol;
    this.allowShort = allowShort;
  }

  public static class AnalysisResult {
    // Market Regime
    public MarketRegime.RegimeResult regime;

    // Multi-timeframe summary
    public Map<String, TimeframeAnalysis> timeframes;
    public TimeframeAnalysis btcContext;
    public TimeframeAnalysis ethContext;

    // Indicator analysis (on primary timeframe)
    public EMAStructure emaStructure;
    public RSIAnalysis rsiAnalysis;
    public MACDAnalysis macdAnalysis;
    public ADXAnalysis adxAnalysis;
    public ATRAnalysis atrAnalysis;
    public VolumeAnalysis volumeAnalysis;
    public SupportResistance.SRResult srLevels;
    public FibonacciAnalyzer.FibResult fibLevels;
    public PatternDetector.PatternResult patterns;

    // Futures-specific (if available)
    public FuturesData futuresData;

    // Scoring
    public int totalScore;              // Sum of all criteria scores
    public int criteriaCount;           // Number of active criteria
    public double confidenceScore;      // 0-100
    public double currentPrice;
    public Direction intendedDirection = Direction.NEUTRAL;
    public boolean breakoutConfirmed;
    public double breakoutLevel;
    public boolean breakoutCloseEntryAllowed;
    public double lastOpen;
    public double lastHigh;
    public double lastLow;
    public double lastClose;

    // Signal decision
    public String signalType;           // "SPOT LONG", "FUTURES LONG", "FUTURES SHORT", "NO TRADE"
    public String reasoning;            // Why this signal?

    // Trade plan
    public double entry;
    public double stopLoss;
    public double tp1;
    public double tp2;
    public double tp3;
    public double riskReward;

    // Invalidation
    public String invalidationReason;
  }

  public static class TimeframeAnalysis {
    public String interval;
    public Direction direction = Direction.NEUTRAL;
    public String trend;        // "BULLISH", "BEARISH", "NEUTRAL"
    public double ema20;
    public double ema50;
    public double price;
  }

  public static class EMAStructure {
    public double ema20, ema50, ema100, ema200;
    public boolean strongBullish;
    public boolean strongBearish;
    public int score;
  }

  public static class RSIAnalysis {
    public double rsi;
    public boolean oversold;
    public boolean overbought;
    public Indicators.DivergenceResult divergence;
    public int score;
  }

  public static class MACDAnalysis {
    public double macdLine, signalLine, histogram;
    public boolean bullishCross;
    public boolean bearishCross;
    public boolean aboveZero;
    public int score;
  }

  public static class ADXAnalysis {
    public double adx;
    public boolean strongTrend;
    public boolean weakTrend;
    public int score;
  }

  public static class ATRAnalysis {
    public double atr;
    public double atrPct;
    public boolean highVolatility;
    public boolean lowVolatility;
    public int score;
  }

  public static class VolumeAnalysis {
    public double volumeRatio;
    public boolean spike;
    public int score;
  }

  /**
   * Perform full analysis and generate signal
   */
  public AnalysisResult analyze(String primaryTimeframe) throws Exception {
    AnalysisResult result = new AnalysisResult();

    if (!isTradableSymbol(symbol)) {
      invalidateForFilter(result, "SYMBOL_FILTER");
      return result;
    }

    // 1. Multi-timeframe analysis
    result.timeframes = analyzeMultipleTimeframes();

    // 2. Fetch primary timeframe data
    List<Candle> candles = api.fetchKlines(symbol, primaryTimeframe, 250);
    if (candles.size() < 200) {
      result.signalType = "NO TRADE";
      result.invalidationReason = "Insufficient data";
      return result;
    }

    int n = candles.size();
    double[] opens = new double[n];
    double[] highs = new double[n];
    double[] lows = new double[n];
    double[] closes = new double[n];
    double[] volumes = new double[n];

    for (int i = 0; i < n; i++) {
      Candle c = candles.get(i);
      opens[i] = c.open;
      highs[i] = c.high;
      lows[i] = c.low;
      closes[i] = c.close;
      volumes[i] = c.volume;
    }

    int idx = n - 2; // Last closed candle
    double currentPrice = closes[idx];
    result.currentPrice = currentPrice;
    result.lastOpen = opens[idx];
    result.lastHigh = highs[idx];
    result.lastLow = lows[idx];
    result.lastClose = closes[idx];

    // 3. Market Regime
    result.regime = MarketRegime.detect(highs, lows, closes, volumes);
    if (result.regime == null || result.regime.regime == MarketRegime.Regime.UNCLEAR) {
      logPrefilterDecision(result, Direction.NEUTRAL, 0, "REGIME_UNCLEAR");
      invalidateForFilter(result, "REGIME_UNCLEAR");
      return result;
    }

    // 4. Calculate all indicators
    result.emaStructure = analyzeEMA(closes, idx);
    result.rsiAnalysis = analyzeRSI(closes, idx);
    result.macdAnalysis = analyzeMACD(closes, idx);
    result.adxAnalysis = analyzeADX(highs, lows, closes, idx);
    result.atrAnalysis = analyzeATR(highs, lows, closes, idx, currentPrice);
    result.volumeAnalysis = analyzeVolume(volumes, idx);
    result.srLevels = SupportResistance.detect(highs, lows, closes, 5);
    result.fibLevels = FibonacciAnalyzer.calculate(highs, lows, closes, 50);
    result.patterns = PatternDetector.detectAll(opens, highs, lows, closes, volumes);

    Direction preSignalDirection = estimateIntendedDirection(result);

    if (result.regime.regime == MarketRegime.Regime.RANGE && !isRangeBreakoutCandidate(result, currentPrice)) {
      logPrefilterDecision(result, preSignalDirection, 0, "RANGE_FILTER");
      invalidateForFilter(result, "REGIME_RANGE_FILTER");
      return result;
    }

    // 5. Futures data (if using Futures API)
    try {
      if (api instanceof FuturesDataProvider provider) {
        result.futuresData = provider.fetchFuturesData(symbol);
      }
    } catch (Exception e) {
      // Futures data not available
    }

    int htfPenalty = calculateHtfConflictPenalty(result.timeframes, preSignalDirection);
    if (result.futuresData != null && htfPenalty >= 5) {
      logPrefilterDecision(result, preSignalDirection, htfPenalty, "HTF_DIRECTION_CONFLICT");
      invalidateForFilter(result, "HTF_DIRECTION_CONFLICT");
      return result;
    }

    logPrefilterDecision(result, preSignalDirection, htfPenalty, "SIGNAL_ACCEPTED");

    // 6. Calculate total score
    int totalScore = 0;
    totalScore += result.emaStructure.score;
    totalScore += result.rsiAnalysis.score;
    totalScore += result.macdAnalysis.score;
    totalScore += result.adxAnalysis.score;
    totalScore += result.atrAnalysis.score;
    totalScore += result.volumeAnalysis.score;

    // Add S/R score
    totalScore += calculateSRScore(result.srLevels, currentPrice);

    // Add Fibonacci score
    totalScore += calculateFibScore(result.fibLevels, currentPrice);

    // Add Pattern score
    totalScore += calculatePatternScore(result.patterns);

    totalScore -= htfPenalty;
    if (totalScore < 0) {
      totalScore = 0;
    }

    result.totalScore = totalScore;
    result.criteriaCount = 0; // Filled with direction-aligned evidence later.

    // 7. Signal decision
    decideSignal(result, currentPrice);

    // 8. Trade plan (if signal is not NO TRADE)
    if (!"NO TRADE".equals(result.signalType)) {
      calculateTradePlan(result, currentPrice, result.atrAnalysis.atr);
      if ("NO TRADE".equals(result.signalType)) {
        clearTradePlan(result);
      }
    }

    return result;
  }

  private boolean isTradableSymbol(String symbol) {
    return symbol != null && symbol.trim().toUpperCase(Locale.ROOT).endsWith("USDT");
  }

  private void invalidateForFilter(AnalysisResult result, String reason) {
    result.signalType = "NO TRADE";
    result.invalidationReason = reason;
    result.reasoning = reason;
    clearTradePlan(result);
  }

  private Direction estimateIntendedDirection(AnalysisResult result) {
    int bullishCount = 0;
    int bearishCount = 0;

    if (result.emaStructure != null) {
      if (result.emaStructure.score > 0) bullishCount++;
      if (result.emaStructure.score < 0) bearishCount++;
    }
    if (result.rsiAnalysis != null) {
      if (result.rsiAnalysis.score > 0) bullishCount++;
      if (result.rsiAnalysis.score < 0) bearishCount++;
    }
    if (result.macdAnalysis != null) {
      if (result.macdAnalysis.score > 0) bullishCount++;
      if (result.macdAnalysis.score < 0) bearishCount++;
    }
    if (result.volumeAnalysis != null && result.volumeAnalysis.score > 0) {
      bullishCount++;
    }
    if (result.patterns != null) {
      if (result.patterns.hasBullishPattern()) bullishCount++;
      if (result.patterns.hasBearishPattern()) bearishCount++;
    }

    if (bullishCount > bearishCount) {
      return Direction.LONG;
    }
    if (bearishCount > bullishCount) {
      return Direction.SHORT;
    }
    return Direction.NEUTRAL;
  }

  private int calculateHtfConflictPenalty(Map<String, TimeframeAnalysis> timeframes, Direction intendedDirection) {
    if (timeframes == null || intendedDirection == null || intendedDirection.isNeutral()) {
      return 0;
    }

    TimeframeAnalysis tf1d = timeframes.get("1d");
    TimeframeAnalysis tf4h = timeframes.get("4h");

    boolean tf1dOpposite = tf1d != null && !tf1d.direction.isNeutral() && tf1d.direction != intendedDirection;
    boolean tf4hOpposite = tf4h != null && !tf4h.direction.isNeutral() && tf4h.direction != intendedDirection;

    if (tf1dOpposite && tf4hOpposite) {
      return 5;
    }
    if (tf1dOpposite) {
      return 3;
    }
    if (tf4hOpposite) {
      return 2;
    }
    return 0;
  }

  private boolean isRangeBreakoutCandidate(AnalysisResult result, double currentPrice) {
    if (result == null || result.volumeAnalysis == null || result.srLevels == null || currentPrice <= 0.0) {
      return false;
    }

    if (!result.volumeAnalysis.spike) {
      return false;
    }

    SupportResistance.Level nearbyResistance = result.srLevels.getNearestResistance(
        currentPrice * (1.0 - Config.SR_TOLERANCE),
        Config.SR_TOLERANCE * 3.0
    );
    SupportResistance.Level nearbySupport = result.srLevels.getNearestSupport(
        currentPrice * (1.0 + Config.SR_TOLERANCE),
        Config.SR_TOLERANCE * 3.0
    );

    boolean bullishBreakout = nearbyResistance != null && result.lastClose > nearbyResistance.price;
    boolean bearishBreakout = nearbySupport != null && result.lastClose < nearbySupport.price;
    return bullishBreakout || bearishBreakout;
  }

  private Map<String, TimeframeAnalysis> analyzeMultipleTimeframes() throws Exception {
    Map<String, TimeframeAnalysis> tf = new HashMap<>();
    String[] intervals = {"1d", "4h", "1h", "15m", "5m"};

    for (String interval : intervals) {
      try {
        List<Candle> candles = api.fetchKlines(symbol, interval, 100);
        if (candles.size() < 60) continue;

        int n = candles.size();
        double[] closes = new double[n];
        for (int i = 0; i < n; i++) {
          closes[i] = candles.get(i).close;
        }

        double[] ema20 = Indicators.ema(closes, 20);
        double[] ema50 = Indicators.ema(closes, 50);
        double[] rsi = Indicators.rsi(closes, 14);

        int idx = n - 2;
        tf.put(interval, buildTimeframeAnalysis(interval, ema20[idx], ema50[idx], closes[idx], rsi[idx]));
      } catch (Exception e) {
        // Skip this timeframe if error
      }
    }

    return tf;
  }

  private TimeframeAnalysis analyzeContextSymbol(String contextSymbol, String interval) {
    try {
      List<Candle> candles = api.fetchKlines(contextSymbol, interval, 100);
      if (candles.size() < 60) return null;

      int n = candles.size();
      double[] closes = new double[n];
      for (int i = 0; i < n; i++) {
        closes[i] = candles.get(i).close;
      }

      double[] ema20 = Indicators.ema(closes, 20);
      double[] ema50 = Indicators.ema(closes, 50);
      double[] rsi = Indicators.rsi(closes, 14);
      int idx = n - 2;
      return buildTimeframeAnalysis(interval, ema20[idx], ema50[idx], closes[idx], rsi[idx]);
    } catch (Exception e) {
      return null;
    }
  }

  private TimeframeAnalysis buildTimeframeAnalysis(String interval, double ema20, double ema50, double price, double rsi) {
    TimeframeAnalysis ta = new TimeframeAnalysis();
    ta.interval = interval;
    ta.ema20 = ema20;
    ta.ema50 = ema50;
    ta.price = price;

    if (ta.ema20 > ta.ema50 * 1.002 && ta.price > ta.ema20 && rsi >= 52.0) {
      ta.direction = Direction.LONG;
    } else if (ta.ema20 < ta.ema50 * 0.998 && ta.price < ta.ema20 && rsi <= 48.0) {
      ta.direction = Direction.SHORT;
    } else {
      ta.direction = Direction.NEUTRAL;
    }
    ta.trend = ta.direction.trendLabel();
    return ta;
  }

  private EMAStructure analyzeEMA(double[] closes, int idx) {
    double[] ema20 = Indicators.ema(closes, 20);
    double[] ema50 = Indicators.ema(closes, 50);
    double[] ema100 = Indicators.ema(closes, 100);
    double[] ema200 = Indicators.ema(closes, 200);

    EMAStructure result = new EMAStructure();
    result.ema20 = ema20[idx];
    result.ema50 = ema50[idx];
    result.ema100 = ema100[idx];
    result.ema200 = ema200[idx];

    // Strong bullish: EMA20 > EMA50 > EMA100 > EMA200
    result.strongBullish = result.ema20 > result.ema50 &&
                           result.ema50 > result.ema100 &&
                           result.ema100 > result.ema200;

    // Strong bearish: EMA20 < EMA50 < EMA100 < EMA200
    result.strongBearish = result.ema20 < result.ema50 &&
                           result.ema50 < result.ema100 &&
                           result.ema100 < result.ema200;

    if (result.strongBullish) {
      result.score = +2;
    } else if (result.ema20 > result.ema50) {
      result.score = +1;
    } else if (result.strongBearish) {
      result.score = -2;
    } else if (result.ema20 < result.ema50) {
      result.score = -1;
    } else {
      result.score = 0;
    }

    return result;
  }

  private RSIAnalysis analyzeRSI(double[] closes, int idx) {
    double[] rsi = Indicators.rsi(closes, 14);
    Indicators.DivergenceResult div = Indicators.detectDivergence(closes, rsi, 14);

    RSIAnalysis result = new RSIAnalysis();
    result.rsi = rsi[idx];
    result.oversold = result.rsi < 30;
    result.overbought = result.rsi > 70;
    result.divergence = div;

    // Scoring
    if (result.oversold && div.bullishDivergence) {
      result.score = +2;
    } else if (result.overbought && div.bearishDivergence) {
      result.score = -2;
    } else if (result.rsi > 55) {
      result.score = +1;
    } else if (result.rsi < 45) {
      result.score = -1;
    } else {
      result.score = 0;
    }

    return result;
  }

  private MACDAnalysis analyzeMACD(double[] closes, int idx) {
    Indicators.MacdResult macd = Indicators.macd(closes);

    MACDAnalysis result = new MACDAnalysis();
    result.macdLine = macd.macdLine[idx];
    result.signalLine = macd.signalLine[idx];
    result.histogram = macd.histogram[idx];
    result.aboveZero = result.macdLine > 0;

    int signal = Indicators.macdSignal(macd, idx);
    result.bullishCross = signal == 1;
    result.bearishCross = signal == -1;

    // Scoring
    if (result.bullishCross && result.aboveZero) {
      result.score = +2;
    } else if (result.bullishCross) {
      result.score = +1;
    } else if (result.bearishCross && !result.aboveZero) {
      result.score = -2;
    } else if (result.bearishCross) {
      result.score = -1;
    } else if (result.macdLine > result.signalLine && result.histogram > 0) {
      result.score = +1;
    } else if (result.macdLine < result.signalLine && result.histogram < 0) {
      result.score = -1;
    } else {
      result.score = 0;
    }

    return result;
  }

  private ADXAnalysis analyzeADX(double[] highs, double[] lows, double[] closes, int idx) {
    double[] adx = Indicators.trendStrength(highs, lows, closes, 14);

    ADXAnalysis result = new ADXAnalysis();
    result.adx = adx[idx];
    result.strongTrend = result.adx > 25;
    result.weakTrend = result.adx < 20;

    if (result.strongTrend) {
      result.score = 0; // ADX doesn't indicate direction, just strength
    } else if (result.weakTrend) {
      result.score = 0; // Weak trend = range, no directional bias
    } else {
      result.score = 0;
    }

    return result;
  }

  private ATRAnalysis analyzeATR(double[] highs, double[] lows, double[] closes, int idx, double currentPrice) {
    double[] atr = Indicators.atr(highs, lows, closes, 14);

    ATRAnalysis result = new ATRAnalysis();
    result.atr = atr[idx];
    result.atrPct = (result.atr / currentPrice) * 100.0;
    result.highVolatility = result.atrPct > 2.5;
    result.lowVolatility = result.atrPct < 0.5;

    // High volatility = risky, penalize
    if (result.highVolatility) {
      result.score = -1;
    } else if (result.lowVolatility) {
      result.score = 0;
    } else {
      result.score = 0;
    }

    return result;
  }

  private VolumeAnalysis analyzeVolume(double[] volumes, int idx) {
    VolumeAnalysis result = new VolumeAnalysis();
    // Rulebook sec. 2: RVOL = Volume / AvgVolume_20
    result.volumeRatio = Indicators.volumeRatio(volumes, idx, Config.VOLUME_RVOL_LOOKBACK);
    result.spike = result.volumeRatio >= Config.VOLUME_RVOL_MIN_BREAKOUT; // 1.5x minimum

    // Rulebook sec. 9.3: Volume weight (0-15)
    if (result.volumeRatio >= 1.8) {
      result.score = +2; // RVOL ≥ 1.8 breakout/breakdown
    } else if (result.volumeRatio >= 1.3) {
      result.score = +1; // RVOL 1.3-1.8
    } else if (result.volumeRatio >= 1.0) {
      result.score = 0; // Average volume
    } else {
      result.score = -1; // Low volume
    }

    return result;
  }

  private int calculateSRScore(SupportResistance.SRResult sr, double currentPrice) {
    if (sr == null || currentPrice <= 0.0) return 0;
    boolean nearSupport = sr.isNearSupport(currentPrice, 0.01);
    boolean nearResistance = sr.isNearResistance(currentPrice, 0.01);

    if (nearSupport) return +1;
    if (nearResistance) return -1;
    return 0;
  }

  /**
   * Calculate Fibonacci score based on rulebook sec. 7 confluence scoring
   * This is a simplified version - full scoring needs EMA/SR context
   */
  private int calculateFibScore(FibonacciAnalyzer.FibResult fib, double currentPrice) {
    if (fib == null) return 0;

    boolean inGoldenZone = fib.isInGoldenZone(currentPrice);
    FibonacciAnalyzer.FibLevel nearLevel = fib.getNearestLevel(currentPrice, 0.01);

    if (nearLevel == null) return 0;

    // Rulebook sec. 7: Fibonacci confluence scoring
    // Base score for being near a Fibonacci level
    int score = 1;

    // Bonus for golden zone (0.382-0.618)
    if (inGoldenZone) {
      score += 1;
    }

    // Direction matters
    if (fib.isUptrend) {
      return score; // Bullish
    } else {
      return -score; // Bearish
    }
  }

  private int calculatePatternScore(PatternDetector.PatternResult patterns) {
    if (patterns == null) return 0;
    PatternDetector.Pattern bullish = patterns.getStrongestBullish();
    PatternDetector.Pattern bearish = patterns.getStrongestBearish();

    if (bullish != null && bullish.confidence > 0.7) return +2;
    if (bullish != null && bullish.confidence > 0.5) return +1;
    if (bearish != null && bearish.confidence > 0.7) return -2;
    if (bearish != null && bearish.confidence > 0.5) return -1;

    return 0;
  }

  /**
   * Decide signal based on rulebook sec. 12 decision engine
   */
  private void decideSignal(AnalysisResult result, double currentPrice) {
    // First determine intended direction based on simple scoring
    int bullishCount = 0;
    int bearishCount = 0;

    if (result.emaStructure.score > 0) bullishCount++;
    if (result.emaStructure.score < 0) bearishCount++;
    if (result.rsiAnalysis.score > 0) bullishCount++;
    if (result.rsiAnalysis.score < 0) bearishCount++;
    if (result.macdAnalysis.score > 0) bullishCount++;
    if (result.macdAnalysis.score < 0) bearishCount++;
    // RVOL is directionless; breakout direction is evaluated separately.
    if (result.patterns != null && result.patterns.hasBullishPattern()) bullishCount++;
    if (result.patterns != null && result.patterns.hasBearishPattern()) bearishCount++;

    Direction intendedDirection;
    String directionResolution;
    if (bullishCount > bearishCount) {
      intendedDirection = Direction.LONG;
      directionResolution = "DIRECT_COUNT";
    } else if (bearishCount > bullishCount) {
      intendedDirection = Direction.SHORT;
      directionResolution = "DIRECT_COUNT";
    } else {
      intendedDirection = resolveTiedDirection(result);
      if (result.regime != null &&
          result.regime.regime == MarketRegime.Regime.TREND &&
          result.regime.direction != null &&
          !result.regime.direction.isNeutral()) {
        directionResolution = intendedDirection.isNeutral() ? "NEUTRAL" : "REGIME_TIEBREAKER";
      } else {
        TimeframeAnalysis tf4h = result.timeframes != null ? result.timeframes.get("4h") : null;
        if (tf4h != null && tf4h.direction != null && !tf4h.direction.isNeutral() && !intendedDirection.isNeutral()) {
          directionResolution = "TF4H_TIEBREAKER";
        } else {
          directionResolution = "NEUTRAL";
        }
      }
    }
    result.intendedDirection = intendedDirection;
    result.btcContext = analyzeContextSymbol("BTCUSDT", "1h");
    result.ethContext = analyzeContextSymbol("ETHUSDT", "1h");

    if (intendedDirection == Direction.NEUTRAL) {
      logSignalDecision(result, bullishCount, bearishCount, currentPrice, 0, "INTENDED_DIRECTION_NEUTRAL", directionResolution);
    }

    // Rulebook sec. 3: Market regime check
    if (result.regime.regime == MarketRegime.Regime.UNCLEAR) {
      logSignalDecision(result, bullishCount, bearishCount, currentPrice, 0, "REGIME_UNCLEAR", directionResolution);
      invalidateSignal(result, "Market regime unclear, no trade");
      return;
    }

    if (result.regime.direction != Direction.NEUTRAL && intendedDirection != result.regime.direction) {
      logSignalDecision(result, bullishCount, bearishCount, currentPrice, 0,
          intendedDirection == Direction.NEUTRAL ? "INTENDED_DIRECTION_NEUTRAL" : "REGIME_DIRECTION_CONFLICT", directionResolution);
      invalidateSignal(result, "Intended direction conflicts with regime direction");
      return;
    }

    // Determine if price is breaking out (simplified check)
    SupportResistance.Level nearbyResistance = result.srLevels != null
        ? result.srLevels.getNearestResistance(currentPrice * (1.0 - Config.SR_TOLERANCE), Config.SR_TOLERANCE * 3.0)
        : null;
    SupportResistance.Level nearbySupport = result.srLevels != null
        ? result.srLevels.getNearestSupport(currentPrice * (1.0 + Config.SR_TOLERANCE), Config.SR_TOLERANCE * 3.0)
        : null;
    double candleRange = Math.max(result.lastHigh - result.lastLow, currentPrice * 0.0001);
    double candleBody = Math.abs(result.lastClose - result.lastOpen);
    boolean strongBullishClose = result.lastClose > result.lastOpen &&
        candleBody / candleRange >= 0.45;
    boolean strongBearishClose = result.lastClose < result.lastOpen &&
        candleBody / candleRange >= 0.45;
    boolean bullishBreakout = result.volumeAnalysis != null &&
        result.volumeAnalysis.spike &&
        nearbyResistance != null &&
        result.lastClose > nearbyResistance.price &&
        strongBullishClose;
    boolean bearishBreakout = result.volumeAnalysis != null &&
        result.volumeAnalysis.spike &&
        nearbySupport != null &&
        result.lastClose < nearbySupport.price &&
        strongBearishClose;
    boolean priceBreakingOut = (intendedDirection == Direction.LONG && bullishBreakout) ||
        (intendedDirection == Direction.SHORT && bearishBreakout);
    result.breakoutConfirmed = priceBreakingOut;
    result.breakoutLevel = intendedDirection == Direction.LONG && nearbyResistance != null
        ? nearbyResistance.price
        : intendedDirection == Direction.SHORT && nearbySupport != null
            ? nearbySupport.price
            : 0.0;
    result.breakoutCloseEntryAllowed = priceBreakingOut &&
        ((intendedDirection == Direction.LONG && result.lastClose > result.breakoutLevel) ||
            (intendedDirection == Direction.SHORT && result.lastClose < result.breakoutLevel));

    // Calculate rulebook total score (0-110)
    int rulebookScore = RulebookScoring.calculateTotalScore(result, intendedDirection, priceBreakingOut);
    result.totalScore = rulebookScore;
    result.confidenceScore = (rulebookScore / 110.0) * 100.0; // Convert to percentage
    result.criteriaCount = countAlignedCriteria(result, intendedDirection, priceBreakingOut);

    if (result.criteriaCount < Config.ADVANCED_MIN_CRITERIA) {
      logSignalDecision(result, bullishCount, bearishCount, currentPrice, rulebookScore,
          "INSUFFICIENT_ALIGNED_CRITERIA", directionResolution);
      invalidateSignal(result, String.format("Only %d aligned criteria (min: %d)",
          result.criteriaCount, Config.ADVANCED_MIN_CRITERIA));
      return;
    }

    int htfPenalty = calculateHtfConflictPenalty(result.timeframes, result.intendedDirection);
    int minScore = Config.ADVANCED_SCORE_WATCHLIST;
    if (htfPenalty == 2) minScore += 2;
    if (htfPenalty == 3) minScore += 3;
    if (htfPenalty >= 5) minScore += 5;

    // Rulebook sec. 9: Score-based decision thresholds
    // 85+ = Futures Long/Short
    // 70-84 = Spot Long / controlled Futures
    // 55-69 = Selective Spot Long
    // 40-54 = Watchlist
    // <40 = NO TRADE

    if (rulebookScore < minScore) {
      logSignalDecision(result, bullishCount, bearishCount, currentPrice, rulebookScore, "SCORE_TOO_LOW", directionResolution);
      invalidateSignal(result, String.format("Score too low (score: %d/110)", rulebookScore));
      return;
    }

    if (rulebookScore >= Config.ADVANCED_SCORE_FUTURES_STRONG) {
      // 85+ = Strong signal, suitable for futures
      if (intendedDirection == Direction.LONG) {
        result.signalType = result.futuresData != null ? "FUTURES LONG" : "SPOT LONG";
        result.reasoning = String.format("Strong bullish signal (score: %d/110)", rulebookScore);
      } else if (intendedDirection == Direction.SHORT && allowShort) {
        result.signalType = "FUTURES SHORT";
        result.reasoning = String.format("Strong bearish signal (score: %d/110)", rulebookScore);
      } else {
        logSignalDecision(result, bullishCount, bearishCount, currentPrice, rulebookScore,
            intendedDirection == Direction.SHORT ? "SHORT_NOT_ALLOWED" : "INTENDED_DIRECTION_NEUTRAL", directionResolution);
        invalidateSignal(result, "Score high but direction unclear or short not allowed");
      }
    } else if (rulebookScore >= Config.ADVANCED_SCORE_SPOT_STRONG) {
      // 70-84 = Spot Long or controlled Futures
      if (intendedDirection == Direction.LONG) {
        boolean futuresLong = result.futuresData != null;
        result.signalType = futuresLong ? "FUTURES LONG" : "SPOT LONG";
        result.reasoning = String.format("%s long signal (score: %d/110)",
            futuresLong ? "Controlled futures" : "Strong spot", rulebookScore);
      } else if (intendedDirection == Direction.SHORT && allowShort) {
        result.signalType = "FUTURES SHORT";
        result.reasoning = String.format("Controlled short signal (score: %d/110)", rulebookScore);
      } else {
        logSignalDecision(result, bullishCount, bearishCount, currentPrice, rulebookScore,
            intendedDirection == Direction.SHORT ? "SHORT_NOT_ALLOWED" : "INTENDED_DIRECTION_NEUTRAL", directionResolution);
        invalidateSignal(result, "Score moderate but direction unclear");
      }
    } else if (rulebookScore >= Config.ADVANCED_SCORE_SPOT_SELECTIVE) {
      // 55-69 = Selective Spot Long only
      if (intendedDirection == Direction.LONG) {
        result.signalType = "SPOT LONG";
        result.reasoning = String.format("Selective long signal (score: %d/110)", rulebookScore);
      } else {
        logSignalDecision(result, bullishCount, bearishCount, currentPrice, rulebookScore,
            intendedDirection == Direction.SHORT ? "SHORT_NOT_ALLOWED" : "INTENDED_DIRECTION_NEUTRAL", directionResolution);
        invalidateSignal(result, "Score moderate, only selective longs allowed");
      }
    } else if (rulebookScore >= Config.ADVANCED_SCORE_WATCHLIST) {
      // 40-54 = Watchlist, no trade
      logSignalDecision(result, bullishCount, bearishCount, currentPrice, rulebookScore, "WATCHLIST_ONLY", directionResolution);
      invalidateSignal(result, String.format("Watchlist only (score: %d/110)", rulebookScore));
    } else {
      // <40 = NO TRADE
      logSignalDecision(result, bullishCount, bearishCount, currentPrice, rulebookScore, "SCORE_TOO_LOW", directionResolution);
      invalidateSignal(result, String.format("Score too low (score: %d/110)", rulebookScore));
    }

    // Additional filters

    // Rulebook sec. 3: Volatile market filter
    if (result.regime.isVolatile() && result.signalType.startsWith("FUTURES")) {
      invalidateSignal(result, "Market too volatile for futures trading");
    }

    // Weak trend filter for shorts
    if (result.adxAnalysis.weakTrend && "FUTURES SHORT".equals(result.signalType)) {
      invalidateSignal(result, "No clear trend for short position (ADX < 18)");
    }

    // Rulebook sec. 8: Futures-specific filters
    if (result.futuresData != null && result.signalType.startsWith("FUTURES")) {
      if (result.futuresData.isExtremelyPositiveFunding(Config.FUTURES_EXTREME_FUNDING) &&
          "FUTURES LONG".equals(result.signalType) && !priceBreakingOut) {
        invalidateSignal(result, String.format("Funding rate extremely positive (%.4f%%), long crowd risk",
            result.futuresData.fundingRatePct()));
      }
      if (result.futuresData.isExtremelyNegativeFunding(Config.FUTURES_EXTREME_FUNDING) &&
          "FUTURES SHORT".equals(result.signalType) && !priceBreakingOut) {
        invalidateSignal(result, String.format("Funding rate extremely negative (%.4f%%), short crowd risk",
            result.futuresData.fundingRatePct()));
      }
    }

    if (!"NO TRADE".equals(result.signalType)) {
      logSignalDecision(result, bullishCount, bearishCount, currentPrice, rulebookScore, "SIGNAL_ACCEPTED", directionResolution);
    }
  }

  private int countAlignedCriteria(AnalysisResult result, Direction direction, boolean directionalBreakout) {
    int count = 0;
    boolean wantLong = direction.isLong();
    if (wantLong ? result.emaStructure.score > 0 : result.emaStructure.score < 0) count++;
    if (wantLong ? result.rsiAnalysis.score > 0 : result.rsiAnalysis.score < 0) count++;
    if (wantLong ? result.macdAnalysis.score > 0 : result.macdAnalysis.score < 0) count++;
    if (directionalBreakout && result.volumeAnalysis.spike) count++;

    TimeframeAnalysis tf4h = result.timeframes != null ? result.timeframes.get("4h") : null;
    if (tf4h != null && tf4h.direction == direction) count++;
    if (result.btcContext != null && result.btcContext.direction == direction) count++;
    if (result.patterns != null && (wantLong
        ? result.patterns.hasBullishPattern() : result.patterns.hasBearishPattern())) count++;
    if (RulebookScoring.calculateConfluenceScore(result.fibLevels, result.srLevels,
        result.emaStructure, result.currentPrice, direction) > 0.0) count++;
    return count;
  }

  private void logPrefilterDecision(AnalysisResult result, Direction preSignalDirection, int htfPenalty, String blockedReason) {
    if (Config.BACKTEST_MODE) return;
    Log.info("PREFILTER_DECISION",
        "symbol", symbol,
        "preSignalDirection", preSignalDirection,
        "regimeType", regimeType(result),
        "regimeDirection", regimeDirection(result),
        "htfPenalty", htfPenalty,
        "blockedReason", blockedReason);
  }

  private void logSignalDecision(
      AnalysisResult result,
      int bullishCount,
      int bearishCount,
      double currentPrice,
      int rulebookScore,
      String vetoReason,
      String directionResolution
  ) {
    if (Config.BACKTEST_MODE) return;
    Log.info("SIGNAL_DECISION",
        "symbol", symbol,
        "bullishCount", bullishCount,
        "bearishCount", bearishCount,
        "intendedDirection", result == null ? null : result.intendedDirection,
        "directionResolution", directionResolution,
        "regimeType", regimeType(result),
        "regimeDirection", regimeDirection(result),
        "breakoutConfirmed", result != null && result.breakoutConfirmed,
        "currentPrice", currentPrice,
        "rulebookScore", rulebookScore,
        "confidenceScore", result == null ? null : result.confidenceScore,
        "signalType", result == null ? null : result.signalType,
        "vetoReason", vetoReason);
  }

  private Direction resolveTiedDirection(AnalysisResult result) {
    if (result != null &&
        result.regime != null &&
        result.regime.regime == MarketRegime.Regime.TREND &&
        result.regime.direction != null &&
        !result.regime.direction.isNeutral()) {
      return result.regime.direction;
    }

    if (result != null && result.timeframes != null) {
      TimeframeAnalysis tf4h = result.timeframes.get("4h");
      if (tf4h != null && tf4h.direction != null && !tf4h.direction.isNeutral()) {
        return tf4h.direction;
      }
    }

    return Direction.NEUTRAL;
  }

  private String regimeType(AnalysisResult result) {
    if (result == null || result.regime == null || result.regime.regime == null) {
      return "UNKNOWN";
    }
    return result.regime.regime.name();
  }

  private String regimeDirection(AnalysisResult result) {
    if (result == null || result.regime == null || result.regime.direction == null) {
      return "UNKNOWN";
    }
    return result.regime.direction.name();
  }

  /**
   * Calculate trade plan based on rulebook sec. 10
   * - ATR multiplier varies by market regime
   * - Minimum R:R thresholds enforced
   */
  private void calculateTradePlan(AnalysisResult result, double currentPrice, double atr) {
    boolean isLong = result.intendedDirection.isLong();
    boolean isFutures = result.signalType.startsWith("FUTURES");
    double entry = determineEntry(result, currentPrice);
    if (entry <= 0.0) {
      invalidateSignal(result, "No valid technical entry level found");
      return;
    }
    result.entry = entry;

    // Rulebook sec. 10: ATR multiplier based on market regime
    double atrMultiplier;
    if (result.regime.isTrending()) {
      atrMultiplier = Config.ATR_MULT_TREND; // 1.2
    } else if (result.regime.isRanging()) {
      atrMultiplier = Config.ATR_MULT_RANGE; // 1.0
    } else if (result.regime.isVolatile()) {
      atrMultiplier = (Config.ATR_MULT_VOLATILE_MIN + Config.ATR_MULT_VOLATILE_MAX) / 2.0; // 2.0
    } else {
      atrMultiplier = 1.5; // Default for unclear
    }

    // Stop loss: ATR × k
    double slDistance = atr * atrMultiplier;
    result.stopLoss = determineStopLoss(result, entry, slDistance);
    if (result.stopLoss <= 0.0 || Math.abs(result.entry - result.stopLoss) <= 0.0) {
      invalidateSignal(result, "Stop loss could not be derived from technical structure");
      return;
    }

    // Rulebook sec. 10: TP1/TP2/TP3
    // TP1 = 1R, TP2 = 2R, TP3 = 3R
    double risk = Math.abs(result.entry - result.stopLoss);

    double tpDistance1 = risk * 1.0; // 1R
    double targetR = result.regime.isVolatile() ? Config.MIN_RR_VOLATILE
        : isFutures ? Config.MIN_RR_FUTURES : Config.MIN_RR_SPOT;
    double tpDistance2 = risk * targetR;
    double tpDistance3 = risk * Math.max(3.0, targetR + 0.5);

    if (isLong) {
      result.tp1 = result.entry + tpDistance1;
      result.tp2 = result.entry + tpDistance2;
      result.tp3 = result.entry + tpDistance3;
    } else {
      result.tp1 = result.entry - tpDistance1;
      result.tp2 = result.entry - tpDistance2;
      result.tp3 = result.entry - tpDistance3;
    }

    // Risk/Reward (based on TP2)
    double reward = Math.abs(result.tp2 - result.entry);
    result.riskReward = risk > 0 ? reward / risk : 0;

    // Rulebook sec. 10: Minimum R:R enforcement
    double minRR;
    if (result.regime.isVolatile()) {
      minRR = Config.MIN_RR_VOLATILE; // 3.0
    } else if (isFutures) {
      minRR = Config.MIN_RR_FUTURES; // 2.5
    } else {
      minRR = Config.MIN_RR_SPOT; // 2.0
    }

    // If R:R below absolute minimum, invalidate signal
    if (result.riskReward < minRR) {
      invalidateSignal(result, "Risk/Reward too low: " + String.format("%.2f", result.riskReward) + " (min: " + minRR + ")");
    }
  }

  private double determineEntry(AnalysisResult result, double currentPrice) {
    double srCandidate = getSrCandidate(result, currentPrice);
    double ema50Candidate = getEma50Candidate(result, currentPrice);
    double ema100Candidate = getEma100Candidate(result, currentPrice);
    double fibCandidate = getFibCandidate(result, currentPrice);

    if (result.srLevels == null) {
      logEntryDecision(
          result,
          currentPrice,
          0.0,
          false,
          false,
          "NO_SR_LEVEL",
          srCandidate,
          ema50Candidate,
          ema100Candidate,
          fibCandidate,
          false
      );
      return 0.0;
    }

    if (result.breakoutConfirmed) {
      if (result.intendedDirection.isLong()) {
        double breakoutLevel = result.breakoutLevel > 0.0
            ? result.breakoutLevel
            : (result.srLevels.getNearestResistance(currentPrice * (1.0 - Config.SR_TOLERANCE), Config.SR_TOLERANCE * 3.0) != null
                ? result.srLevels.getNearestResistance(currentPrice * (1.0 - Config.SR_TOLERANCE), Config.SR_TOLERANCE * 3.0).price
                : 0.0);
        boolean retestHolding = breakoutLevel > 0.0 && isRetestHolding(result, breakoutLevel, currentPrice);
        if (retestHolding) {
          logEntryDecision(
              result,
              currentPrice,
              breakoutLevel,
              false,
              false,
              "ENTRY_ACCEPTED",
              srCandidate,
              ema50Candidate,
              ema100Candidate,
              fibCandidate,
              false
          );
          return breakoutLevel;
        }
        if (breakoutLevel > 0.0 && result.breakoutCloseEntryAllowed) {
          logEntryDecision(
              result,
              currentPrice,
              result.lastClose,
              false,
              false,
              "ENTRY_ACCEPTED",
              srCandidate,
              ema50Candidate,
              ema100Candidate,
              fibCandidate,
              false
          );
          return result.lastClose;
        }
        logEntryDecision(
            result,
            currentPrice,
            0.0,
            false,
            false,
            breakoutLevel <= 0.0 ? "NO_BREAKOUT_RETEST" : "NO_BREAKOUT_CLOSE_ENTRY",
            srCandidate,
            ema50Candidate,
            ema100Candidate,
            fibCandidate,
            false
        );
        return 0.0;
      }
      if (result.intendedDirection.isShort()) {
        double breakoutLevel = result.breakoutLevel > 0.0
            ? result.breakoutLevel
            : (result.srLevels.getNearestSupport(currentPrice * (1.0 + Config.SR_TOLERANCE), Config.SR_TOLERANCE * 3.0) != null
                ? result.srLevels.getNearestSupport(currentPrice * (1.0 + Config.SR_TOLERANCE), Config.SR_TOLERANCE * 3.0).price
                : 0.0);
        boolean retestHolding = breakoutLevel > 0.0 && isRetestHolding(result, breakoutLevel, currentPrice);
        if (retestHolding) {
          logEntryDecision(
              result,
              currentPrice,
              breakoutLevel,
              false,
              false,
              "ENTRY_ACCEPTED",
              srCandidate,
              ema50Candidate,
              ema100Candidate,
              fibCandidate,
              false
          );
          return breakoutLevel;
        }
        if (breakoutLevel > 0.0 && result.breakoutCloseEntryAllowed) {
          logEntryDecision(
              result,
              currentPrice,
              result.lastClose,
              false,
              false,
              "ENTRY_ACCEPTED",
              srCandidate,
              ema50Candidate,
              ema100Candidate,
              fibCandidate,
              false
          );
          return result.lastClose;
        }
        logEntryDecision(
            result,
            currentPrice,
            0.0,
            false,
            false,
            breakoutLevel <= 0.0 ? "NO_BREAKOUT_RETEST" : "NO_BREAKOUT_CLOSE_ENTRY",
            srCandidate,
            ema50Candidate,
            ema100Candidate,
            fibCandidate,
            false
        );
        return 0.0;
      }
    }

    double technicalLevel = result.intendedDirection.isLong()
        ? findLongPullbackLevel(result, currentPrice)
        : findShortPullbackLevel(result, currentPrice);

    if (technicalLevel <= 0.0) {
      String skippedReason = "NO_VALID_TECHNICAL_LEVEL";
      if (srCandidate <= 0.0 && ema50Candidate <= 0.0 && ema100Candidate <= 0.0 && fibCandidate <= 0.0) {
        skippedReason = "NO_VALID_TECHNICAL_LEVEL";
      } else if (srCandidate <= 0.0) {
        skippedReason = "NO_SR_LEVEL";
      } else if (ema50Candidate <= 0.0) {
        skippedReason = "NO_EMA50_CONFLUENCE";
      } else if (ema100Candidate <= 0.0) {
        skippedReason = "NO_EMA100_CONFLUENCE";
      } else if (fibCandidate <= 0.0) {
        skippedReason = "NO_FIB_CONFLUENCE";
      }
      logEntryDecision(
          result,
          currentPrice,
          0.0,
          false,
          false,
          skippedReason,
          srCandidate,
          ema50Candidate,
          ema100Candidate,
          fibCandidate,
          false
      );
      return 0.0;
    }

    boolean hasDirectionalPattern = result.patterns != null && (result.intendedDirection.isLong()
        ? result.patterns.hasBullishPattern()
        : result.patterns.hasBearishPattern());
    boolean hasDirectionalRejection = result.intendedDirection.isLong()
        ? hasBullishRejection(result, technicalLevel, currentPrice)
        : hasBearishRejection(result, technicalLevel, currentPrice);
    boolean confluenceFallbackAccepted = isConfluenceFallbackAccepted(
        result,
        srCandidate,
        ema50Candidate,
        fibCandidate
    );
    if (!hasDirectionalPattern && !hasDirectionalRejection) {
      if (confluenceFallbackAccepted) {
        logEntryDecision(
            result,
            currentPrice,
            technicalLevel,
            hasDirectionalPattern,
            hasDirectionalRejection,
            "ENTRY_ACCEPTED_CONFLUENCE_FALLBACK",
            srCandidate,
            ema50Candidate,
            ema100Candidate,
            fibCandidate,
            confluenceFallbackAccepted
        );
        return technicalLevel;
      }
      logEntryDecision(
          result,
          currentPrice,
          technicalLevel,
          hasDirectionalPattern,
          hasDirectionalRejection,
          "NO_DIRECTIONAL_PATTERN",
          srCandidate,
          ema50Candidate,
          ema100Candidate,
          fibCandidate,
          confluenceFallbackAccepted
      );
      return 0.0;
    }

    logEntryDecision(
        result,
        currentPrice,
        technicalLevel,
        hasDirectionalPattern,
        hasDirectionalRejection,
        "ENTRY_ACCEPTED",
        srCandidate,
        ema50Candidate,
        ema100Candidate,
        fibCandidate,
        confluenceFallbackAccepted
    );
    return technicalLevel;
  }

  private void logEntryDecision(
      AnalysisResult result,
      double currentPrice,
      double chosenTechnicalLevel,
      boolean hasDirectionalPattern,
      boolean hasDirectionalRejection,
      String skippedReason,
      double srCandidate,
      double ema50Candidate,
      double ema100Candidate,
      double fibCandidate,
      boolean confluenceFallbackAccepted
  ) {
    if (Config.BACKTEST_MODE) return;
    Log.info("ENTRY_DECISION",
        "symbol", symbol,
        "intendedDirection", result == null ? null : result.intendedDirection,
        "breakoutConfirmed", result != null && result.breakoutConfirmed,
        "breakoutLevel", result == null ? null : result.breakoutLevel,
        "currentPrice", currentPrice,
        "chosenTechnicalLevel", chosenTechnicalLevel,
        "hasDirectionalPattern", hasDirectionalPattern,
        "hasDirectionalRejection", hasDirectionalRejection,
        "skippedReason", skippedReason,
        "srCandidate", srCandidate,
        "ema50Candidate", ema50Candidate,
        "ema100Candidate", ema100Candidate,
        "fibCandidate", fibCandidate,
        "confluenceFallbackAccepted", confluenceFallbackAccepted);
  }

  private boolean isConfluenceFallbackAccepted(
      AnalysisResult result,
      double srCandidate,
      double ema50Candidate,
      double fibCandidate
  ) {
    if (result == null || result.intendedDirection == null || result.intendedDirection.isNeutral()) {
      return false;
    }

    boolean srAndFib = srCandidate > 0.0 && fibCandidate > 0.0;
    boolean ema50AndFib = ema50Candidate > 0.0 && fibCandidate > 0.0;
    boolean srAndEma50 = srCandidate > 0.0 && ema50Candidate > 0.0;
    return srAndFib || ema50AndFib || srAndEma50;
  }

  private double getSrCandidate(AnalysisResult result, double currentPrice) {
    if (result == null || result.srLevels == null) {
      return 0.0;
    }
    if (result.intendedDirection.isLong()) {
      SupportResistance.Level support = result.srLevels.getNearestSupport(currentPrice, 0.025);
      return support != null ? support.price : 0.0;
    }
    if (result.intendedDirection.isShort()) {
      SupportResistance.Level resistance = result.srLevels.getNearestResistance(currentPrice, 0.025);
      return resistance != null ? resistance.price : 0.0;
    }
    return 0.0;
  }

  private double getEma50Candidate(AnalysisResult result, double currentPrice) {
    if (result == null || result.emaStructure == null) {
      return 0.0;
    }
    return result.intendedDirection.isLong()
        ? chooseHigherBelowCurrent(0.0, result.emaStructure.ema50, currentPrice)
        : chooseLowerAboveCurrent(0.0, result.emaStructure.ema50, currentPrice);
  }

  private double getEma100Candidate(AnalysisResult result, double currentPrice) {
    if (result == null || result.emaStructure == null) {
      return 0.0;
    }
    return result.intendedDirection.isLong()
        ? chooseHigherBelowCurrent(0.0, result.emaStructure.ema100, currentPrice)
        : chooseLowerAboveCurrent(0.0, result.emaStructure.ema100, currentPrice);
  }

  private double getFibCandidate(AnalysisResult result, double currentPrice) {
    if (result == null || result.fibLevels == null) {
      return 0.0;
    }
    FibonacciAnalyzer.FibLevel fibLevel = result.fibLevels.getNearestLevel(currentPrice, 0.03);
    if (fibLevel == null) {
      return 0.0;
    }
    if (result.intendedDirection.isLong()) {
      return fibLevel.price < currentPrice ? chooseHigherBelowCurrent(0.0, fibLevel.price, currentPrice) : 0.0;
    }
    if (result.intendedDirection.isShort()) {
      return fibLevel.price > currentPrice ? chooseLowerAboveCurrent(0.0, fibLevel.price, currentPrice) : 0.0;
    }
    return 0.0;
  }

  private double findLongPullbackLevel(AnalysisResult result, double currentPrice) {
    double candidate = 0.0;
    SupportResistance.Level support = result.srLevels.getNearestSupport(currentPrice, 0.025);
    if (support != null) candidate = support.price;
    if (result.emaStructure != null) {
      candidate = chooseHigherBelowCurrent(candidate, result.emaStructure.ema50, currentPrice);
      candidate = chooseHigherBelowCurrent(candidate, result.emaStructure.ema100, currentPrice);
    }
    if (result.fibLevels != null) {
      FibonacciAnalyzer.FibLevel fibLevel = result.fibLevels.getNearestLevel(currentPrice, 0.03);
      if (fibLevel != null && fibLevel.price < currentPrice) {
        candidate = chooseHigherBelowCurrent(candidate, fibLevel.price, currentPrice);
      }
    }
    return candidate;
  }

  private double findShortPullbackLevel(AnalysisResult result, double currentPrice) {
    double candidate = 0.0;
    SupportResistance.Level resistance = result.srLevels.getNearestResistance(currentPrice, 0.025);
    if (resistance != null) candidate = resistance.price;
    if (result.emaStructure != null) {
      candidate = chooseLowerAboveCurrent(candidate, result.emaStructure.ema50, currentPrice);
      candidate = chooseLowerAboveCurrent(candidate, result.emaStructure.ema100, currentPrice);
    }
    if (result.fibLevels != null) {
      FibonacciAnalyzer.FibLevel fibLevel = result.fibLevels.getNearestLevel(currentPrice, 0.03);
      if (fibLevel != null && fibLevel.price > currentPrice) {
        candidate = chooseLowerAboveCurrent(candidate, fibLevel.price, currentPrice);
      }
    }
    return candidate;
  }

  private double determineStopLoss(AnalysisResult result, double entry, double atrDistance) {
    if (result.intendedDirection.isLong()) {
      SupportResistance.Level support = result.srLevels != null ? result.srLevels.getNearestSupport(entry, 0.03) : null;
      double structureStop = support != null ? support.price - atrDistance * 0.25 : 0.0;
      double atrStop = entry - atrDistance;
      if (structureStop > 0.0) {
        return Math.min(structureStop, atrStop);
      }
      return atrStop;
    }

    SupportResistance.Level resistance = result.srLevels != null ? result.srLevels.getNearestResistance(entry, 0.03) : null;
    double structureStop = resistance != null ? resistance.price + atrDistance * 0.25 : 0.0;
    double atrStop = entry + atrDistance;
    if (structureStop > 0.0) {
      return Math.max(structureStop, atrStop);
    }
    return atrStop;
  }

  private double chooseHigherBelowCurrent(double currentCandidate, double candidate, double currentPrice) {
    if (candidate <= 0.0 || candidate >= currentPrice) return currentCandidate;
    if (currentCandidate <= 0.0 || candidate > currentCandidate) return candidate;
    return currentCandidate;
  }

  private double chooseLowerAboveCurrent(double currentCandidate, double candidate, double currentPrice) {
    if (candidate <= currentPrice) return currentCandidate;
    if (currentCandidate <= 0.0 || candidate < currentCandidate) return candidate;
    return currentCandidate;
  }

  private void invalidateSignal(AnalysisResult result, String reason) {
    result.signalType = "NO TRADE";
    result.reasoning = reason;
    result.invalidationReason = reason;
    result.confidenceScore = 0.0;
    clearTradePlan(result);
  }

  private void clearTradePlan(AnalysisResult result) {
    result.entry = 0.0;
    result.stopLoss = 0.0;
    result.tp1 = 0.0;
    result.tp2 = 0.0;
    result.tp3 = 0.0;
    result.riskReward = 0.0;
    result.breakoutLevel = 0.0;
    result.breakoutConfirmed = false;
    result.breakoutCloseEntryAllowed = false;
  }

  private boolean hasBullishRejection(AnalysisResult result, double level, double currentPrice) {
    if (result == null || level <= 0.0 || currentPrice <= 0.0) return false;
    double body = Math.abs(result.lastClose - result.lastOpen);
    double lowerWick = Math.min(result.lastOpen, result.lastClose) - result.lastLow;
    double upperWick = result.lastHigh - Math.max(result.lastOpen, result.lastClose);
    double tolerance = Math.max(currentPrice * 0.003, (result.atrAnalysis != null ? result.atrAnalysis.atr * 0.2 : 0.0));
    boolean touchedLevel = result.lastLow <= level + tolerance;
    boolean reclaimedLevel = result.lastClose > level && result.lastClose > result.lastOpen;
    boolean wickDominant = lowerWick > body * 1.2;
    boolean upperContained = upperWick <= Math.max(body, tolerance);
    return touchedLevel && reclaimedLevel && wickDominant && upperContained;
  }

  private boolean hasBearishRejection(AnalysisResult result, double level, double currentPrice) {
    if (result == null || level <= 0.0 || currentPrice <= 0.0) return false;
    double body = Math.abs(result.lastClose - result.lastOpen);
    double upperWick = result.lastHigh - Math.max(result.lastOpen, result.lastClose);
    double lowerWick = Math.min(result.lastOpen, result.lastClose) - result.lastLow;
    double tolerance = Math.max(currentPrice * 0.003, (result.atrAnalysis != null ? result.atrAnalysis.atr * 0.2 : 0.0));
    boolean touchedLevel = result.lastHigh >= level - tolerance;
    boolean rejectedBelowLevel = result.lastClose < level && result.lastClose < result.lastOpen;
    boolean wickDominant = upperWick > body * 1.2;
    boolean lowerContained = lowerWick <= Math.max(body, tolerance);
    return touchedLevel && rejectedBelowLevel && wickDominant && lowerContained;
  }

  private boolean isRetestHolding(AnalysisResult result, double breakoutLevel, double currentPrice) {
    if (breakoutLevel <= 0.0 || currentPrice <= 0.0) return false;
    double tolerance = Math.max(result.atrAnalysis != null ? result.atrAnalysis.atr * 0.15 : 0.0, currentPrice * Config.SR_TOLERANCE);
    if (result.intendedDirection.isLong()) {
      boolean touched = result.lastLow <= breakoutLevel + tolerance;
      boolean held = result.lastClose >= breakoutLevel && result.lastClose >= result.lastOpen;
      return touched && held;
    }
    if (result.intendedDirection.isShort()) {
      boolean touched = result.lastHigh >= breakoutLevel - tolerance;
      boolean held = result.lastClose <= breakoutLevel && result.lastClose <= result.lastOpen;
      return touched && held;
    }
    return false;
  }
}
