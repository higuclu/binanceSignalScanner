package app.domain.model;

import app.config.*;
import app.domain.indicator.*;
import app.domain.analysis.*;
import app.domain.service.*;
import app.infrastructure.api.*;
import app.infrastructure.store.*;
import app.application.strategy.*;
import app.application.backtest.*;
import app.application.report.*;
import app.application.notify.*;
import app.util.*;

/**
 * Futures-specific market data (funding rate, open interest, mark price)
 */
public final class FuturesData {
  public final String symbol;
  public final double fundingRate;          // Current funding rate (e.g., 0.0001 = 0.01%)
  public final long fundingTime;            // Next funding time
  public final double markPrice;            // Mark price
  public final double lastPrice;            // Last traded price
  public final double openInterest;         // Open interest in contracts
  public final double openInterestValue;    // Open interest in USDT

  public FuturesData(
      String symbol,
      double fundingRate,
      long fundingTime,
      double markPrice,
      double lastPrice,
      double openInterest,
      double openInterestValue
  ) {
    this.symbol = symbol;
    this.fundingRate = fundingRate;
    this.fundingTime = fundingTime;
    this.markPrice = markPrice;
    this.lastPrice = lastPrice;
    this.openInterest = openInterest;
    this.openInterestValue = openInterestValue;
  }

  /**
   * Returns funding rate as percentage (e.g., 0.0001 -> 0.01%)
   */
  public double fundingRatePct() {
    return fundingRate * 100.0;
  }

  /**
   * Returns mark price vs last price difference as percentage
   */
  public double markPriceDiffPct() {
    if (lastPrice == 0) return 0.0;
    return ((markPrice - lastPrice) / lastPrice) * 100.0;
  }

  /**
   * Is funding rate extremely positive? (long-heavy)
   */
  public boolean isExtremelyPositiveFunding(double threshold) {
    return fundingRate > threshold;
  }

  /**
   * Is funding rate extremely negative? (short-heavy)
   */
  public boolean isExtremelyNegativeFunding(double threshold) {
    return fundingRate < -threshold;
  }
}
