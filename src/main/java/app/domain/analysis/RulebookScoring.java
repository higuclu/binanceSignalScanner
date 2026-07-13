package app.domain.analysis;

import app.config.*;
import app.domain.model.*;
import app.domain.indicator.*;
import app.domain.service.*;
import app.infrastructure.api.*;
import app.infrastructure.store.*;
import app.application.strategy.*;
import app.application.backtest.*;
import app.application.report.*;
import app.application.notify.*;
import app.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Rulebook-based scoring system (Section 9)
 *
 * Total score out of 110:
 * 1. Trend weight: 0-25
 * 2. Momentum weight: 0-20
 * 3. Volume weight: 0-15
 * 4. Market context weight: 0-15
 * 5. Futures risk weight: -10 to +10
 * 6. Formation weight: 0-10
 * 7. Confluence (Fib+SR) weight: 0-15
 */
public final class RulebookScoring {
  private RulebookScoring() {}
  private static final ConcurrentMap<String, Double> PREVIOUS_OPEN_INTEREST = new ConcurrentHashMap<>();

  /**
   * Calculate trend score (0-25) based on rulebook sec. 9.1
   */
  public static double calculateTrendScore(
      AdvancedAnalysisEngine.EMAStructure ema,
      AdvancedAnalysisEngine.TimeframeAnalysis tf1d,
      AdvancedAnalysisEngine.TimeframeAnalysis tf4h,
      AdvancedAnalysisEngine.TimeframeAnalysis tf1h,
      Direction intendedDirection
  ) {
    // 1D and 4H fully aligned strong trend: 25
    // 4H strong, 1D neutral: 18
    // 4H moderate, 1H supportive: 14
    // Mixed: 6
    // Opposite direction: 0

    boolean tf1dBullish = tf1d != null && tf1d.direction.isLong();
    boolean tf1dBearish = tf1d != null && tf1d.direction.isShort();
    boolean tf4hBullish = tf4h != null && tf4h.direction.isLong();
    boolean tf4hBearish = tf4h != null && tf4h.direction.isShort();
    boolean tf1hBullish = tf1h != null && tf1h.direction.isLong();
    boolean tf1hBearish = tf1h != null && tf1h.direction.isShort();

    if (intendedDirection == null || intendedDirection.isNeutral()) return 0.0;
    boolean wantLong = intendedDirection.isLong();
    boolean emaStrongAligned = wantLong ? ema.strongBullish : ema.strongBearish;
    boolean emaModerateAligned = wantLong ? ema.ema20 > ema.ema50 : ema.ema20 < ema.ema50;
    boolean dAligned = wantLong ? tf1dBullish : tf1dBearish;
    boolean h4Aligned = wantLong ? tf4hBullish : tf4hBearish;
    boolean h1Aligned = wantLong ? tf1hBullish : tf1hBearish;
    boolean dOpposite = wantLong ? tf1dBearish : tf1dBullish;

    if (emaStrongAligned && dAligned && h4Aligned && h1Aligned) {
      return 25.0;
    }
    if (emaStrongAligned && h4Aligned && !dOpposite) {
      return 18.0;
    }
    if (emaModerateAligned && h4Aligned && h1Aligned) {
      return 14.0;
    }
    if (h4Aligned || h1Aligned || emaModerateAligned) {
      return 6.0;
    }

    return 0.0;
  }

  /**
   * Calculate momentum score (0-20) based on rulebook sec. 9.2
   */
  public static double calculateMomentumScore(
      AdvancedAnalysisEngine.RSIAnalysis rsi,
      AdvancedAnalysisEngine.MACDAnalysis macd,
      Direction intendedDirection
  ) {
    // RSI + MACD + price structure full alignment: 20
    // 2/3 alignment: 14
    // Only 1 confirmation: 7
    // Conflicting: 0

    int bullishCount = 0;
    int bearishCount = 0;

    // RSI check
    if (rsi.rsi > 55 || (rsi.rsi > 40 && rsi.rsi < 50 && rsi.divergence.bullishDivergence)) {
      bullishCount++;
    } else if (rsi.rsi < 45 || (rsi.rsi > 50 && rsi.rsi < 60 && rsi.divergence.bearishDivergence)) {
      bearishCount++;
    }

    // MACD check
    if (macd.bullishCross || (macd.macdLine > macd.signalLine && macd.histogram > 0)) {
      bullishCount++;
    } else if (macd.bearishCross || (macd.macdLine < macd.signalLine && macd.histogram < 0)) {
      bearishCount++;
    }

    if (intendedDirection == null || intendedDirection.isNeutral()) return 0.0;
    int aligned = intendedDirection.isLong() ? bullishCount : bearishCount;
    int opposite = intendedDirection.isLong() ? bearishCount : bullishCount;
    if (opposite > 0) return 0.0;
    if (aligned == 2) return 20.0;
    if (aligned == 1) return 7.0;

    return 0.0;
  }

  /**
   * Calculate volume score (0-15) based on rulebook sec. 9.3
   */
  public static double calculateVolumeScore(
      AdvancedAnalysisEngine.VolumeAnalysis volume,
      boolean directionalBreakout
  ) {
    // RVOL ≥ 1.8 breakout/breakdown: 15
    // RVOL 1.3-1.8: 10
    // Average volume: 5
    // Low volume: 0

    if (!directionalBreakout) {
      return volume.volumeRatio >= 1.0 ? 5.0 : 0.0;
    }
    if (volume.volumeRatio >= 1.8) {
      return 15.0;
    } else if (volume.volumeRatio >= 1.3) {
      return 10.0;
    } else if (volume.volumeRatio >= 1.0) {
      return 5.0;
    }
    return 0.0;
  }

  /**
   * Calculate market context score (0-15) based on rulebook sec. 9.4
   */
  public static double calculateContextScore(
      AdvancedAnalysisEngine.TimeframeAnalysis btc,
      AdvancedAnalysisEngine.TimeframeAnalysis eth,
      Direction intendedDirection
  ) {
    // BTC + ETH + dominance aligned with trade: 15
    // BTC aligned, others neutral: 10
    // Mixed: 5
    // BTC opposite: 0

    boolean btcAligned = btc != null && btc.direction == intendedDirection;
    boolean ethAligned = eth != null && eth.direction == intendedDirection;
    boolean btcOpposite = btc != null && !btc.direction.isNeutral() && btc.direction != intendedDirection;

    if (btcOpposite) {
      return 0.0;
    }

    if (btcAligned && ethAligned) {
      return 15.0;
    }

    if (btcAligned) {
      return 10.0;
    }

    return 5.0;
  }

  /**
   * Calculate futures risk score (-10 to +10) based on rulebook sec. 9.5
   */
  public static double calculateFuturesRiskScore(
      FuturesData futuresData,
      Direction intendedDirection,
      boolean priceBreakingOut
  ) {
    if (futuresData == null || intendedDirection == null || intendedDirection.isNeutral()) {
      return 0.0;
    }

    double fundingRate = futuresData.fundingRate;
    boolean extremePositiveFunding = fundingRate > Config.FUTURES_EXTREME_FUNDING;
    boolean extremeNegativeFunding = fundingRate < -Config.FUTURES_EXTREME_FUNDING;

    Double previousOi = PREVIOUS_OPEN_INTEREST.put(futuresData.symbol, futuresData.openInterest);
    double oiDeltaPct = 0.0;
    if (previousOi != null && previousOi > 0.0) {
      oiDeltaPct = (futuresData.openInterest - previousOi) / previousOi;
    }

    double markDiffPct = futuresData.markPriceDiffPct() / 100.0;
    boolean markSupportsLong = futuresData.markPrice >= futuresData.lastPrice;
    boolean markSupportsShort = futuresData.markPrice <= futuresData.lastPrice;
    boolean oiExpansion = oiDeltaPct > 0.015;
    boolean oiFlush = oiDeltaPct < -0.015;

    if (intendedDirection == Direction.LONG) {
      if (extremePositiveFunding && !priceBreakingOut) {
        return -10.0;
      }
      if (extremePositiveFunding && oiExpansion && !markSupportsLong) {
        return -10.0;
      }
      if (Math.abs(markDiffPct) > 0.0025 && !markSupportsLong) {
        return -5.0;
      }
      if (extremeNegativeFunding && priceBreakingOut && markSupportsLong) {
        return oiExpansion ? 10.0 : 7.0;
      }
      if (!extremePositiveFunding && markSupportsLong && (oiExpansion || oiFlush)) {
        return priceBreakingOut ? 8.0 : 5.0;
      }
    } else if (intendedDirection == Direction.SHORT) {
      if (extremeNegativeFunding && !priceBreakingOut) {
        return -10.0;
      }
      if (extremeNegativeFunding && oiExpansion && !markSupportsShort) {
        return -10.0;
      }
      if (Math.abs(markDiffPct) > 0.0025 && !markSupportsShort) {
        return -5.0;
      }
      if (extremePositiveFunding && priceBreakingOut && markSupportsShort) {
        return oiExpansion ? 10.0 : 7.0;
      }
      if (!extremeNegativeFunding && markSupportsShort && (oiExpansion || oiFlush)) {
        return priceBreakingOut ? 8.0 : 5.0;
      }
    }

    if (Math.abs(fundingRate) < Config.FUTURES_EXTREME_FUNDING / 2.0 &&
        Math.abs(markDiffPct) < 0.0015) {
      return 3.0;
    }

    return 0.0;
  }

  /**
   * Calculate formation score (0-10) based on rulebook sec. 9.6
   */
  public static double calculateFormationScore(PatternDetector.PatternResult patterns, Direction intendedDirection) {
    // Large structure + high volume breakout: 10
    // Strong candle pattern + level: 7
    // Weak pattern: 3
    // None: 0

    if (patterns == null || intendedDirection == null || intendedDirection.isNeutral()) return 0.0;
    PatternDetector.Pattern strongest = intendedDirection.isLong()
        ? patterns.getStrongestBullish() : patterns.getStrongestBearish();

    if (strongest == null) {
      return 0.0;
    }

    // Large chart patterns (H&S, double top/bottom, triangles)
    if (strongest.name.contains("Head") || strongest.name.contains("Double") ||
        strongest.name.contains("Triangle") || strongest.name.contains("Wedge")) {
      if (strongest.confidence >= 0.7) {
        return 10.0;
      }
      return 7.0;
    }

    // Candlestick patterns
    if (strongest.confidence >= 0.7) {
      return 7.0;
    }
    if (strongest.confidence >= 0.5) {
      return 3.0;
    }

    return 0.0;
  }

  /**
   * Calculate confluence score (0-15) based on rulebook sec. 9.7 and 7
   */
  public static double calculateConfluenceScore(
      FibonacciAnalyzer.FibResult fib,
      SupportResistance.SRResult sr,
      AdvancedAnalysisEngine.EMAStructure ema,
      double currentPrice,
      Direction intendedDirection
  ) {
    if (ema == null || sr == null || currentPrice <= 0.0 || intendedDirection == null || intendedDirection.isNeutral()) {
      return 0.0;
    }

    boolean fibDirectionAligned = fib != null &&
        (intendedDirection.isLong() ? fib.isUptrend : !fib.isUptrend);
    boolean hasFib = fibDirectionAligned && fib.isInGoldenZone(currentPrice);
    boolean hasSR = false;
    boolean hasEMA = false;

    // Check S/R proximity
    if (intendedDirection == Direction.LONG) {
      SupportResistance.Level support = sr.getNearestSupport(currentPrice, 0.02);
      hasSR = support != null;
    } else if (intendedDirection == Direction.SHORT) {
      SupportResistance.Level resistance = sr.getNearestResistance(currentPrice, 0.02);
      hasSR = resistance != null;
    }

    // Check EMA proximity
    double ema50 = ema.ema50;
    double distToEma50 = Math.abs(currentPrice - ema50) / currentPrice;
    hasEMA = distToEma50 < 0.01; // Within 1%

    // Rulebook sec. 7: Fibonacci confluence scoring
    if (hasFib && hasEMA && hasSR) {
      return 15.0; // Full confluence
    }
    if (hasFib && hasSR) {
      return 10.0;
    }
    if (hasFib && hasEMA) {
      return 10.0;
    }
    if (hasSR) {
      return 6.0;
    }

    return 0.0;
  }

  /**
   * Calculate total rulebook score (0-110)
   */
  public static int calculateTotalScore(
      AdvancedAnalysisEngine.AnalysisResult analysis,
      Direction intendedDirection,
      boolean priceBreakingOut
  ) {
    if (analysis == null || analysis.emaStructure == null || analysis.rsiAnalysis == null ||
        analysis.macdAnalysis == null || analysis.volumeAnalysis == null ||
        analysis.timeframes == null || intendedDirection == null || intendedDirection.isNeutral()) {
      return 0;
    }

    double score = 0.0;

    // 1. Trend (0-25)
    score += calculateTrendScore(
        analysis.emaStructure,
        analysis.timeframes.get("1d"),
        analysis.timeframes.get("4h"),
        analysis.timeframes.get("1h"),
        intendedDirection
    );

    // 2. Momentum (0-20)
    score += calculateMomentumScore(analysis.rsiAnalysis, analysis.macdAnalysis, intendedDirection);

    // 3. Volume (0-15)
    score += calculateVolumeScore(analysis.volumeAnalysis, priceBreakingOut);

    // 4. Market Context (0-15)
    score += calculateContextScore(
        analysis.btcContext,
        analysis.ethContext,
        intendedDirection
    );

    // 5. Futures Risk (-10 to +10)
    score += calculateFuturesRiskScore(analysis.futuresData, intendedDirection, priceBreakingOut);

    // 6. Formation (0-10)
    score += calculateFormationScore(analysis.patterns, intendedDirection);

    // 7. Confluence (0-15)
    score += calculateConfluenceScore(
        analysis.fibLevels,
        analysis.srLevels,
        analysis.emaStructure,
        analysis.currentPrice,
        intendedDirection
    );

    return (int) Math.round(score);
  }
}
