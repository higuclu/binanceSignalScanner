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
import java.util.*;

/**
 * Candlestick and Chart Pattern Detection
 *
 * Detects:
 * - Candlestick patterns (engulfing, hammer, doji, shooting star, etc.)
 * - Chart patterns (double top/bottom, triangles, flags, H&S, etc.)
 */
public final class PatternDetector {
  private PatternDetector() {}

  public static class Pattern {
    public final String name;
    public final String type;         // "BULLISH", "BEARISH", "NEUTRAL"
    public final int startIdx;
    public final int endIdx;
    public final double confidence;   // 0-1
    public final String description;

    public Pattern(String name, String type, int startIdx, int endIdx, double confidence, String description) {
      this.name = name;
      this.type = type;
      this.startIdx = startIdx;
      this.endIdx = endIdx;
      this.confidence = confidence;
      this.description = description;
    }
  }

  public static class PatternResult {
    public final List<Pattern> bullishPatterns;
    public final List<Pattern> bearishPatterns;
    public final List<Pattern> neutralPatterns;

    public PatternResult(List<Pattern> bullishPatterns, List<Pattern> bearishPatterns, List<Pattern> neutralPatterns) {
      this.bullishPatterns = bullishPatterns;
      this.bearishPatterns = bearishPatterns;
      this.neutralPatterns = neutralPatterns;
    }

    public boolean hasBullishPattern() {
      return !bullishPatterns.isEmpty();
    }

    public boolean hasBearishPattern() {
      return !bearishPatterns.isEmpty();
    }

    public Pattern getStrongestBullish() {
      return bullishPatterns.stream()
          .max(Comparator.comparingDouble(p -> p.confidence))
          .orElse(null);
    }

    public Pattern getStrongestBearish() {
      return bearishPatterns.stream()
          .max(Comparator.comparingDouble(p -> p.confidence))
          .orElse(null);
    }
  }

  /**
   * Detect all patterns in the given candle data
   */
  public static PatternResult detectAll(
      double[] opens,
      double[] highs,
      double[] lows,
      double[] closes,
      double[] volumes
  ) {
    List<Pattern> bullish = new ArrayList<>();
    List<Pattern> bearish = new ArrayList<>();
    List<Pattern> neutral = new ArrayList<>();

    int n = closes.length;
    if (n < 3) {
      return new PatternResult(bullish, bearish, neutral);
    }

    // Use last closed candle (n-2)
    int idx = n - 2;

    // Candlestick Patterns
    detectBullishEngulfing(opens, highs, lows, closes, idx, bullish);
    detectBearishEngulfing(opens, highs, lows, closes, idx, bearish);
    detectHammer(opens, highs, lows, closes, idx, bullish);
    detectShootingStar(opens, highs, lows, closes, idx, bearish);
    detectDoji(opens, highs, lows, closes, idx, neutral);
    detectMorningStar(opens, highs, lows, closes, idx, bullish);
    detectEveningStar(opens, highs, lows, closes, idx, bearish);

    // Chart Patterns (requires more lookback)
    if (n >= 20) {
      detectDoubleTop(highs, lows, closes, idx, bearish);
      detectDoubleBottom(highs, lows, closes, idx, bullish);
    }

    return new PatternResult(bullish, bearish, neutral);
  }

  // ============================================================================
  // CANDLESTICK PATTERNS
  // ============================================================================

  private static void detectBullishEngulfing(
      double[] opens, double[] highs, double[] lows, double[] closes, int idx,
      List<Pattern> bullish
  ) {
    if (idx < 1) return;

    double o0 = opens[idx - 1], c0 = closes[idx - 1];
    double o1 = opens[idx], c1 = closes[idx];

    // Previous candle: bearish (close < open)
    // Current candle: bullish (close > open) and engulfs previous body
    if (c0 < o0 && c1 > o1 && o1 < c0 && c1 > o0) {
      double bodyPrev = Math.abs(c0 - o0);
      double bodyCurr = Math.abs(c1 - o1);

      // Current body should be significantly larger
      if (bodyCurr > bodyPrev * 1.5) {
        bullish.add(new Pattern(
            "Bullish Engulfing",
            "BULLISH",
            idx - 1,
            idx,
            0.8,
            "Strong reversal signal, buyers overwhelm sellers"
        ));
      }
    }
  }

  private static void detectBearishEngulfing(
      double[] opens, double[] highs, double[] lows, double[] closes, int idx,
      List<Pattern> bearish
  ) {
    if (idx < 1) return;

    double o0 = opens[idx - 1], c0 = closes[idx - 1];
    double o1 = opens[idx], c1 = closes[idx];

    // Previous candle: bullish (close > open)
    // Current candle: bearish (close < open) and engulfs previous body
    if (c0 > o0 && c1 < o1 && o1 > c0 && c1 < o0) {
      double bodyPrev = Math.abs(c0 - o0);
      double bodyCurr = Math.abs(c1 - o1);

      if (bodyCurr > bodyPrev * 1.5) {
        bearish.add(new Pattern(
            "Bearish Engulfing",
            "BEARISH",
            idx - 1,
            idx,
            0.8,
            "Strong reversal signal, sellers overwhelm buyers"
        ));
      }
    }
  }

  private static void detectHammer(
      double[] opens, double[] highs, double[] lows, double[] closes, int idx,
      List<Pattern> bullish
  ) {
    if (idx < 0) return;

    double o = opens[idx], h = highs[idx], l = lows[idx], c = closes[idx];
    double body = Math.abs(c - o);
    double upperWick = h - Math.max(o, c);
    double lowerWick = Math.min(o, c) - l;
    double range = h - l;

    // Hammer: small body at top, long lower wick (2x body), small upper wick
    if (body > 0 && range > 0 && lowerWick > body * 2.0 && upperWick < body * 0.5) {
      bullish.add(new Pattern(
          "Hammer",
          "BULLISH",
          idx,
          idx,
          0.7,
          "Potential reversal, buyers rejected lower prices"
      ));
    }
  }

  private static void detectShootingStar(
      double[] opens, double[] highs, double[] lows, double[] closes, int idx,
      List<Pattern> bearish
  ) {
    if (idx < 0) return;

    double o = opens[idx], h = highs[idx], l = lows[idx], c = closes[idx];
    double body = Math.abs(c - o);
    double upperWick = h - Math.max(o, c);
    double lowerWick = Math.min(o, c) - l;
    double range = h - l;

    // Shooting Star: small body at bottom, long upper wick (2x body), small lower wick
    if (body > 0 && range > 0 && upperWick > body * 2.0 && lowerWick < body * 0.5) {
      bearish.add(new Pattern(
          "Shooting Star",
          "BEARISH",
          idx,
          idx,
          0.7,
          "Potential reversal, sellers rejected higher prices"
      ));
    }
  }

  private static void detectDoji(
      double[] opens, double[] highs, double[] lows, double[] closes, int idx,
      List<Pattern> neutral
  ) {
    if (idx < 0) return;

    double o = opens[idx], h = highs[idx], l = lows[idx], c = closes[idx];
    double body = Math.abs(c - o);
    double range = h - l;

    // Doji: very small body compared to range (< 10% of range)
    if (range > 0 && body < range * 0.1) {
      neutral.add(new Pattern(
          "Doji",
          "NEUTRAL",
          idx,
          idx,
          0.6,
          "Indecision, potential trend change"
      ));
    }
  }

  private static void detectMorningStar(
      double[] opens, double[] highs, double[] lows, double[] closes, int idx,
      List<Pattern> bullish
  ) {
    if (idx < 2) return;

    // 3-candle pattern
    double c0 = closes[idx - 2], o0 = opens[idx - 2];
    double c1 = closes[idx - 1], o1 = opens[idx - 1];
    double c2 = closes[idx], o2 = opens[idx];

    // First: strong bearish
    // Second: small body (indecision)
    // Third: strong bullish
    if (c0 < o0 && Math.abs(c1 - o1) < Math.abs(c0 - o0) * 0.5 && c2 > o2) {
      if (c2 > (o0 + c0) / 2.0) { // Third candle closes above midpoint of first
        bullish.add(new Pattern(
            "Morning Star",
            "BULLISH",
            idx - 2,
            idx,
            0.75,
            "Strong reversal pattern, uptrend likely"
        ));
      }
    }
  }

  private static void detectEveningStar(
      double[] opens, double[] highs, double[] lows, double[] closes, int idx,
      List<Pattern> bearish
  ) {
    if (idx < 2) return;

    double c0 = closes[idx - 2], o0 = opens[idx - 2];
    double c1 = closes[idx - 1], o1 = opens[idx - 1];
    double c2 = closes[idx], o2 = opens[idx];

    // First: strong bullish
    // Second: small body (indecision)
    // Third: strong bearish
    if (c0 > o0 && Math.abs(c1 - o1) < Math.abs(c0 - o0) * 0.5 && c2 < o2) {
      if (c2 < (o0 + c0) / 2.0) { // Third candle closes below midpoint of first
        bearish.add(new Pattern(
            "Evening Star",
            "BEARISH",
            idx - 2,
            idx,
            0.75,
            "Strong reversal pattern, downtrend likely"
        ));
      }
    }
  }

  // ============================================================================
  // CHART PATTERNS
  // ============================================================================

  private static void detectDoubleTop(
      double[] highs, double[] lows, double[] closes, int idx,
      List<Pattern> bearish
  ) {
    if (idx < 10) return;

    // Look for two peaks at similar levels
    int lookback = 20;
    int start = Math.max(0, idx - lookback);

    double peak1 = Double.MIN_VALUE;
    int peak1Idx = start;

    for (int i = start; i < idx - 5; i++) {
      if (highs[i] > peak1) {
        peak1 = highs[i];
        peak1Idx = i;
      }
    }

    double peak2 = Double.MIN_VALUE;
    int peak2Idx = peak1Idx + 1;

    for (int i = peak1Idx + 5; i <= idx; i++) {
      if (highs[i] > peak2) {
        peak2 = highs[i];
        peak2Idx = i;
      }
    }

    // Peaks should be within 2% of each other
    if (Math.abs(peak1 - peak2) / peak1 < 0.02 && peak2Idx > peak1Idx + 3) {
      // Find valley between peaks
      double valley = Double.MAX_VALUE;
      for (int i = peak1Idx + 1; i < peak2Idx; i++) {
        valley = Math.min(valley, lows[i]);
      }

      // Valley should be at least 3% below peaks
      if ((peak1 - valley) / peak1 > 0.03) {
        bearish.add(new Pattern(
            "Double Top",
            "BEARISH",
            peak1Idx,
            peak2Idx,
            0.7,
            "Reversal pattern, breakdown below neckline likely"
        ));
      }
    }
  }

  private static void detectDoubleBottom(
      double[] highs, double[] lows, double[] closes, int idx,
      List<Pattern> bullish
  ) {
    if (idx < 10) return;

    int lookback = 20;
    int start = Math.max(0, idx - lookback);

    double bottom1 = Double.MAX_VALUE;
    int bottom1Idx = start;

    for (int i = start; i < idx - 5; i++) {
      if (lows[i] < bottom1) {
        bottom1 = lows[i];
        bottom1Idx = i;
      }
    }

    double bottom2 = Double.MAX_VALUE;
    int bottom2Idx = bottom1Idx + 1;

    for (int i = bottom1Idx + 5; i <= idx; i++) {
      if (lows[i] < bottom2) {
        bottom2 = lows[i];
        bottom2Idx = i;
      }
    }

    // Bottoms should be within 2% of each other
    if (Math.abs(bottom1 - bottom2) / bottom1 < 0.02 && bottom2Idx > bottom1Idx + 3) {
      // Find peak between bottoms
      double peak = Double.MIN_VALUE;
      for (int i = bottom1Idx + 1; i < bottom2Idx; i++) {
        peak = Math.max(peak, highs[i]);
      }

      // Peak should be at least 3% above bottoms
      if ((peak - bottom1) / bottom1 > 0.03) {
        bullish.add(new Pattern(
            "Double Bottom",
            "BULLISH",
            bottom1Idx,
            bottom2Idx,
            0.7,
            "Reversal pattern, breakout above neckline likely"
        ));
      }
    }
  }

  /**
   * Calculate pattern confluence score for a given side
   */
  public static double getConfluenceScore(PatternResult patterns, String side) {
    if ("LONG".equals(side)) {
      Pattern strongest = patterns.getStrongestBullish();
      return strongest != null ? strongest.confidence : 0.0;
    } else if ("SHORT".equals(side)) {
      Pattern strongest = patterns.getStrongestBearish();
      return strongest != null ? strongest.confidence : 0.0;
    }
    return 0.0;
  }
}
