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
 * Support and Resistance Level Detection
 *
 * Identifies horizontal S/R zones based on:
 * - Swing highs and lows
 * - Price rejection points
 * - Volume profile (simplified)
 */
public final class SupportResistance {
  private SupportResistance() {}

  public static class Level {
    public final double price;
    public final int strength;      // 1-10, how many times tested
    public final boolean isSupport;
    public final boolean isResistance;
    public final int firstTouchIdx;

    public Level(double price, int strength, boolean isSupport, boolean isResistance, int firstTouchIdx) {
      this.price = price;
      this.strength = strength;
      this.isSupport = isSupport;
      this.isResistance = isResistance;
      this.firstTouchIdx = firstTouchIdx;
    }
  }

  public static class SRResult {
    public final List<Level> supports;
    public final List<Level> resistances;

    public SRResult(List<Level> supports, List<Level> resistances) {
      this.supports = supports;
      this.resistances = resistances;
    }

    /**
     * Find nearest support level to current price
     */
    public Level getNearestSupport(double currentPrice, double maxDistPct) {
      Level nearest = null;
      double minDist = Double.MAX_VALUE;

      for (Level level : supports) {
        if (level.price >= currentPrice) continue; // Support must be below

        double dist = currentPrice - level.price;
        double distPct = dist / currentPrice;

        if (distPct <= maxDistPct && dist < minDist) {
          minDist = dist;
          nearest = level;
        }
      }
      return nearest;
    }

    /**
     * Find nearest resistance level to current price
     */
    public Level getNearestResistance(double currentPrice, double maxDistPct) {
      Level nearest = null;
      double minDist = Double.MAX_VALUE;

      for (Level level : resistances) {
        if (level.price <= currentPrice) continue; // Resistance must be above

        double dist = level.price - currentPrice;
        double distPct = dist / currentPrice;

        if (distPct <= maxDistPct && dist < minDist) {
          minDist = dist;
          nearest = level;
        }
      }
      return nearest;
    }

    /**
     * Check if price is near a support level
     */
    public boolean isNearSupport(double currentPrice, double tolerance) {
      for (Level level : supports) {
        double distPct = Math.abs(currentPrice - level.price) / currentPrice;
        if (distPct <= tolerance) return true;
      }
      return false;
    }

    /**
     * Check if price is near a resistance level
     */
    public boolean isNearResistance(double currentPrice, double tolerance) {
      for (Level level : resistances) {
        double distPct = Math.abs(currentPrice - level.price) / currentPrice;
        if (distPct <= tolerance) return true;
      }
      return false;
    }
  }

  /**
   * Detect support and resistance levels using swing high/low method
   */
  public static SRResult detect(double[] highs, double[] lows, double[] closes, int swingLookback) {
    int n = highs.length;
    if (n < swingLookback * 2 + 10) {
      return new SRResult(new ArrayList<>(), new ArrayList<>());
    }

    List<Level> supports = new ArrayList<>();
    List<Level> resistances = new ArrayList<>();

    // Find swing highs and lows
    List<SwingPoint> swingHighs = findSwingHighs(highs, swingLookback);
    List<SwingPoint> swingLows = findSwingLows(lows, swingLookback);

    // Cluster swing lows into support zones
    List<Level> supportClusters = clusterLevels(swingLows, closes[n - 2], true);
    supports.addAll(supportClusters);

    // Cluster swing highs into resistance zones
    List<Level> resistanceClusters = clusterLevels(swingHighs, closes[n - 2], false);
    resistances.addAll(resistanceClusters);

    // Sort by strength (descending)
    supports.sort((a, b) -> Integer.compare(b.strength, a.strength));
    resistances.sort((a, b) -> Integer.compare(b.strength, a.strength));

    // Keep top 5 levels only
    if (supports.size() > 5) supports = supports.subList(0, 5);
    if (resistances.size() > 5) resistances = resistances.subList(0, 5);

    return new SRResult(supports, resistances);
  }

  private static class SwingPoint {
    final double price;
    final int idx;

    SwingPoint(double price, int idx) {
      this.price = price;
      this.idx = idx;
    }
  }

  private static List<SwingPoint> findSwingHighs(double[] highs, int lookback) {
    List<SwingPoint> swings = new ArrayList<>();
    int n = highs.length;

    for (int i = lookback; i < n - lookback - 1; i++) {
      boolean isSwingHigh = true;

      for (int j = i - lookback; j <= i + lookback; j++) {
        if (j == i) continue;
        if (highs[j] >= highs[i]) {
          isSwingHigh = false;
          break;
        }
      }

      if (isSwingHigh) {
        swings.add(new SwingPoint(highs[i], i));
      }
    }

    return swings;
  }

  private static List<SwingPoint> findSwingLows(double[] lows, int lookback) {
    List<SwingPoint> swings = new ArrayList<>();
    int n = lows.length;

    for (int i = lookback; i < n - lookback - 1; i++) {
      boolean isSwingLow = true;

      for (int j = i - lookback; j <= i + lookback; j++) {
        if (j == i) continue;
        if (lows[j] <= lows[i]) {
          isSwingLow = false;
          break;
        }
      }

      if (isSwingLow) {
        swings.add(new SwingPoint(lows[i], i));
      }
    }

    return swings;
  }

  /**
   * Cluster swing points into levels with strength
   * Tolerance: 0.5% (points within 0.5% are considered same level)
   */
  private static List<Level> clusterLevels(List<SwingPoint> swingPoints, double currentPrice, boolean isSupport) {
    if (swingPoints.isEmpty()) return new ArrayList<>();

    List<Level> levels = new ArrayList<>();
    double tolerance = 0.005; // 0.5%

    for (SwingPoint point : swingPoints) {
      boolean merged = false;

      for (Level level : levels) {
        double diff = Math.abs(point.price - level.price) / currentPrice;
        if (diff <= tolerance) {
          // Merge into existing level
          int newStrength = level.strength + 1;
          int firstTouch = Math.min(level.firstTouchIdx, point.idx);

          levels.remove(level);
          levels.add(new Level(
              (level.price * level.strength + point.price) / (level.strength + 1),
              newStrength,
              isSupport,
              !isSupport,
              firstTouch
          ));
          merged = true;
          break;
        }
      }

      if (!merged) {
        levels.add(new Level(point.price, 1, isSupport, !isSupport, point.idx));
      }
    }

    return levels;
  }

  /**
   * Calculate confluence score based on S/R proximity
   * Returns 0-1 score if price is near a strong S/R level
   */
  public static double getConfluenceScore(SRResult sr, double currentPrice, double tolerance, String side) {
    if ("LONG".equals(side)) {
      // For LONG, look for nearby support
      Level support = sr.getNearestSupport(currentPrice, tolerance);
      if (support != null) {
        double distPct = (currentPrice - support.price) / currentPrice;
        if (distPct <= tolerance) {
          // Closer = higher score, stronger = higher score
          double proximity = 1.0 - (distPct / tolerance);
          double strength = Math.min(1.0, support.strength / 3.0);
          return (proximity * 0.6 + strength * 0.4);
        }
      }
    } else if ("SHORT".equals(side)) {
      // For SHORT, look for nearby resistance
      Level resistance = sr.getNearestResistance(currentPrice, tolerance);
      if (resistance != null) {
        double distPct = (resistance.price - currentPrice) / currentPrice;
        if (distPct <= tolerance) {
          double proximity = 1.0 - (distPct / tolerance);
          double strength = Math.min(1.0, resistance.strength / 3.0);
          return (proximity * 0.6 + strength * 0.4);
        }
      }
    }

    return 0.0;
  }
}
