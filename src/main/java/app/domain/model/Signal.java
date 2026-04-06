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

public final class Signal {
  public final String mode; // SCALP / INTRADAY
  public final String symbol;
  public final String side; // LONG / SHORT
  public final double entry;
  public final double stop;
  public final double takeProfit;      // Futures TP
  public final double spotStop;        // Spot Stop (LONG için)
  public final double spotTakeProfit;  // Spot TP (LONG için, daha yüksek)
  public final double score;
  public final String reason;
  public final String market; // FUTURES / SPOT

  public Signal(String mode, String symbol, String side, double entry, double stop, double takeProfit,
                double score, String reason, String market, double spotStop, double spotTakeProfit) {
    this.mode = mode;
    this.symbol = symbol;
    this.side = side;
    this.entry = entry;
    this.stop = stop;
    this.takeProfit = takeProfit;
    this.score = score;
    this.reason = reason;
    this.market = market;
    this.spotStop = spotStop;
    this.spotTakeProfit = spotTakeProfit;

    // Spot değerleri strategy tarafından hesaplanır
  }

  /**
   * Spot trading için uygun mu? (Sadece LONG sinyalleri)
   */
  public boolean isSpotEligible() {
    return "SPOT".equals(market);
  }
}
