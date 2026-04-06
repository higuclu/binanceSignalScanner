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

/**
 * Market Regime Detection
 *
 * Classifies market into:
 * - TREND: Strong directional movement (ADX > 25)
 * - RANGE: Sideways consolidation (ADX < 20)
 * - VOLATILE: High volatility, choppy (high ATR, no clear trend)
 * - UNCLEAR: Mixed signals, wait for clarity
 */
public final class MarketRegime {
  private MarketRegime() {}

  public enum Regime {
    TREND,
    RANGE,
    VOLATILE,
    UNCLEAR
  }

  public static class RegimeResult {
    public final Regime regime;
    public final Direction direction;
    public final String trendDirection;  // "BULLISH", "BEARISH", "NEUTRAL"
    public final double strength;        // 0-1, how strong is the regime signal
    public final double adx;
    public final double atr;
    public final String description;

    public RegimeResult(
        Regime regime,
        Direction direction,
        double strength,
        double adx,
        double atr,
        String description
    ) {
      this.regime = regime;
      this.direction = direction == null ? Direction.NEUTRAL : direction;
      this.trendDirection = this.direction.trendLabel();
      this.strength = strength;
      this.adx = adx;
      this.atr = atr;
      this.description = description;
    }

    public boolean isTrending() {
      return regime == Regime.TREND;
    }

    public boolean isRanging() {
      return regime == Regime.RANGE;
    }

    public boolean isVolatile() {
      return regime == Regime.VOLATILE;
    }

    public boolean isBullishTrend() {
      return regime == Regime.TREND && direction.isLong();
    }

    public boolean isBearishTrend() {
      return regime == Regime.TREND && direction.isShort();
    }
  }

  /**
   * Detect market regime using ADX, ATR, and EMA structure
   */
  public static RegimeResult detect(
      double[] highs,
      double[] lows,
      double[] closes,
      double[] volumes
  ) {
    int n = closes.length;
    if (n < 50) {
      return new RegimeResult(
          Regime.UNCLEAR,
          Direction.NEUTRAL,
          0.0,
          0.0,
          0.0,
          "Insufficient data"
      );
    }

    // Calculate indicators
    double[] ema20 = Indicators.ema(closes, 20);
    double[] ema50 = Indicators.ema(closes, 50);
    double[] ema100 = Indicators.ema(closes, 100);
    double[] atr = Indicators.atr(highs, lows, closes, 14);
    double[] adxValues = Indicators.trendStrength(highs, lows, closes, 14);

    int idx = n - 2; // Last closed candle

    double currentClose = closes[idx];
    double currentEma20 = ema20[idx];
    double currentEma50 = ema50[idx];
    double currentEma100 = ema100[idx];
    double currentAtr = atr[idx];
    double currentAdx = adxValues[idx];

    // ATR as percentage of price
    double atrPct = currentAtr / currentClose;

    // Determine trend direction
    Direction trendDirection = Direction.NEUTRAL;
    boolean strongBullish = currentEma20 > currentEma50 && currentEma50 > currentEma100;
    boolean strongBearish = currentEma20 < currentEma50 && currentEma50 < currentEma100;

    if (strongBullish) {
      trendDirection = Direction.LONG;
    } else if (strongBearish) {
      trendDirection = Direction.SHORT;
    }

    // Classify regime
    Regime regime;
    double strength;
    String description;

    // Rulebook sec. 3: Market Regime Detection
    // High ADX + clear EMA structure = TREND
    if (currentAdx > 25 && (strongBullish || strongBearish)) {
      regime = Regime.TREND;
      strength = Math.min(1.0, currentAdx / 40.0);
      description = trendDirection.trendLabel() + " trend confirmed (ADX=" + String.format("%.1f", currentAdx) + ")";
    }
    // Low ADX + low volatility = RANGE (rulebook: ADX < 18)
    else if (currentAdx < 18 && atrPct < 0.015) {
      regime = Regime.RANGE;
      strength = Math.min(1.0, (18.0 - currentAdx) / 18.0);
      description = "Range-bound market (ADX=" + String.format("%.1f", currentAdx) + ")";
    }
    // UNCLEAR zone (rulebook: ADX 18-22)
    else if (currentAdx >= 18 && currentAdx <= 22) {
      regime = Regime.UNCLEAR;
      strength = 0.3;
      description = "Unclear market (ADX=" + String.format("%.1f", currentAdx) + "), wait for clarity";
    }
    // High ATR but no clear trend = VOLATILE (rulebook: ATR > 2.5% or 1.8x normal)
    else if (atrPct > 0.025 && currentAdx < 25) {
      regime = Regime.VOLATILE;
      strength = Math.min(1.0, atrPct / 0.04);
      description = "Volatile/choppy market (ATR%=" + String.format("%.2f", atrPct * 100) + ")";
    }
    // Mixed signals = UNCLEAR
    else {
      regime = Regime.UNCLEAR;
      strength = 0.5;
      description = "Mixed signals, wait for clarity";
    }

    return new RegimeResult(regime, trendDirection, strength, currentAdx, currentAtr, description);
  }

  /**
   * Get trading advice based on regime
   */
  public static String getTradingAdvice(RegimeResult regime) {
    switch (regime.regime) {
      case TREND:
        return "Follow the trend, use pullback entries";
      case RANGE:
        return "Trade bounces from support/resistance";
      case VOLATILE:
        return "Reduce position size, widen stops";
      case UNCLEAR:
        return "Wait for clarity, avoid trading";
      default:
        return "Unknown regime";
    }
  }

  /**
   * Should we trade in this regime?
   * Returns true if regime is favorable for the given strategy
   */
  public static boolean isTradeable(RegimeResult regime, String strategy) {
    if ("TREND_FOLLOWING".equals(strategy)) {
      return regime.isTrending();
    } else if ("RANGE_TRADING".equals(strategy)) {
      return regime.isRanging();
    } else if ("BREAKOUT".equals(strategy)) {
      return regime.isRanging() || regime.isTrending();
    }
    return !regime.isVolatile() && regime.regime != Regime.UNCLEAR;
  }
}
