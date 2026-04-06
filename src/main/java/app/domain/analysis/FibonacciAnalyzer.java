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
 * Fibonacci Retracement Analyzer
 *
 * Detects swing high/low and calculates Fibonacci retracement levels:
 * 0, 0.236, 0.382, 0.5, 0.618, 0.786, 1.0
 */
public final class FibonacciAnalyzer {
  private FibonacciAnalyzer() {}

  public static class FibLevel {
    public final double level;      // Fibonacci ratio (e.g., 0.618)
    public final double price;      // Price at this level
    public final String label;      // e.g., "0.618"

    public FibLevel(double level, double price, String label) {
      this.level = level;
      this.price = price;
      this.label = label;
    }
  }

  public static class FibResult {
    public final double swingHigh;
    public final double swingLow;
    public final int swingHighIdx;
    public final int swingLowIdx;
    public final List<FibLevel> levels;
    public final boolean isUptrend;  // true if swingLow is more recent (retracing from high)

    public FibResult(
        double swingHigh,
        double swingLow,
        int swingHighIdx,
        int swingLowIdx,
        List<FibLevel> levels,
        boolean isUptrend
    ) {
      this.swingHigh = swingHigh;
      this.swingLow = swingLow;
      this.swingHighIdx = swingHighIdx;
      this.swingLowIdx = swingLowIdx;
      this.levels = levels;
      this.isUptrend = isUptrend;
    }

    /**
     * Find nearest Fibonacci level to current price
     */
    public FibLevel getNearestLevel(double currentPrice, double tolerance) {
      FibLevel nearest = null;
      double minDist = Double.MAX_VALUE;

      for (FibLevel level : levels) {
        double dist = Math.abs(currentPrice - level.price);
        double distPct = dist / currentPrice;

        if (distPct <= tolerance && dist < minDist) {
          minDist = dist;
          nearest = level;
        }
      }
      return nearest;
    }

    /**
     * Check if price is in golden zone (0.382 - 0.618)
     */
    public boolean isInGoldenZone(double currentPrice) {
      FibLevel fib382 = getLevelByRatio(0.382);
      FibLevel fib618 = getLevelByRatio(0.618);

      if (fib382 == null || fib618 == null) return false;

      double min = Math.min(fib382.price, fib618.price);
      double max = Math.max(fib382.price, fib618.price);

      return currentPrice >= min && currentPrice <= max;
    }

    private FibLevel getLevelByRatio(double ratio) {
      for (FibLevel level : levels) {
        if (Math.abs(level.level - ratio) < 0.001) {
          return level;
        }
      }
      return null;
    }
  }

  /**
   * Calculate Fibonacci retracement levels based on recent swing high/low.
   *
   * @param highs High prices
   * @param lows Low prices
   * @param closes Close prices
   * @param lookback Number of bars to look back for swing detection
   * @return FibResult or null if not enough data
   */
  public static FibResult calculate(double[] highs, double[] lows, double[] closes, int lookback) {
    int n = highs.length;
    if (n < lookback + 5) return null;

    // Find swing high and swing low in the lookback period
    int idx = n - 2; // Use last closed candle
    int startIdx = Math.max(0, idx - lookback);

    double swingHigh = Double.MIN_VALUE;
    double swingLow = Double.MAX_VALUE;
    int swingHighIdx = startIdx;
    int swingLowIdx = startIdx;

    for (int i = startIdx; i <= idx; i++) {
      if (highs[i] > swingHigh) {
        swingHigh = highs[i];
        swingHighIdx = i;
      }
      if (lows[i] < swingLow) {
        swingLow = lows[i];
        swingLowIdx = i;
      }
    }

    // Determine trend direction (which came more recently?)
    boolean isUptrend = swingLowIdx > swingHighIdx;

    // Calculate Fibonacci levels
    double range = swingHigh - swingLow;
    List<FibLevel> levels = new ArrayList<>();

    double[] ratios = {0.0, 0.236, 0.382, 0.5, 0.618, 0.786, 1.0};

    for (double ratio : ratios) {
      double price = swingHigh - (range * ratio);
      String label = String.format(Locale.US, "%.3f", ratio);
      levels.add(new FibLevel(ratio, price, label));
    }

    return new FibResult(swingHigh, swingLow, swingHighIdx, swingLowIdx, levels, isUptrend);
  }

  /**
   * Calculate confluence score based on Fibonacci levels.
   * Returns 0-1 score if price is near a Fibonacci level.
   */
  public static double getConfluenceScore(FibResult fib, double currentPrice, double tolerance) {
    if (fib == null) return 0.0;

    FibLevel nearest = fib.getNearestLevel(currentPrice, tolerance);
    if (nearest == null) return 0.0;

    // Higher score for key levels (0.382, 0.5, 0.618)
    if (Math.abs(nearest.level - 0.618) < 0.01) return 1.0;  // Golden ratio
    if (Math.abs(nearest.level - 0.5) < 0.01) return 0.9;    // 50% retracement
    if (Math.abs(nearest.level - 0.382) < 0.01) return 0.95; // 38.2%
    if (Math.abs(nearest.level - 0.786) < 0.01) return 0.7;  // Deep retracement
    if (Math.abs(nearest.level - 0.236) < 0.01) return 0.6;  // Shallow retracement

    return 0.5;
  }
}
