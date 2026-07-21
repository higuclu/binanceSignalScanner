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
import java.util.UUID;
import java.io.Serializable;

public final class PaperTrade implements Serializable {
  private static final long serialVersionUID = 1L;
  public enum Status {
    PENDING,
    OPEN,
    CLOSED,
    CANCELLED
  }

  public final String id;
  public final String symbol;
  public final String market;
  public final String signalType;
  public final Direction direction;
  public Status status;
  public final double entryPrice;
  public final double stopLoss;
  public final double tp1;
  public final double tp2;
  public final double tp3;
  public final long signalTime;
  public long openedTime;
  public long entryTime;
  public long exitTime;
  public double exitPrice;
  public double pnl;
  public double rr;
  public boolean breakEvenArmed;
  public boolean tp1Touched;
  public boolean tp2Touched;
  public boolean tp3Touched;
  public final String reasoning;
  public String closeReason;
  public int barsPending;
  public int barsOpen;
  public long lastObservedEntryCandleOpenTime;
  public long lastObservedOpenCandleOpenTime;
  public boolean partialTaken;
  public double realizedPnl;
  public double remainingPnl;
  public double riskPct;
  public double accountBalanceAtEntry;
  public double riskAmount;
  public double positionSize;
  public double notionalValue;
  public double pnlAmount;
  public boolean replayEvaluated;
  public int replayedBars;

  private PaperTrade(
      String id,
      String symbol,
      String market,
      String signalType,
      Direction direction,
      double entryPrice,
      double stopLoss,
      double tp1,
      double tp2,
      double tp3,
      long signalTime,
      String reasoning
  ) {
    this.id = id;
    this.symbol = symbol;
    this.market = market;
    this.signalType = signalType;
    this.direction = direction;
    this.status = Status.PENDING;
    this.entryPrice = entryPrice;
    this.stopLoss = stopLoss;
    this.tp1 = tp1;
    this.tp2 = tp2;
    this.tp3 = tp3;
    this.signalTime = signalTime;
    this.openedTime = 0L;
    this.entryTime = 0L;
    this.exitTime = 0L;
    this.exitPrice = 0.0;
    this.pnl = 0.0;
    this.rr = 0.0;
    this.breakEvenArmed = false;
    this.tp1Touched = false;
    this.tp2Touched = false;
    this.tp3Touched = false;
    this.reasoning = reasoning;
    this.closeReason = "";
    this.barsPending = 0;
    this.barsOpen = 0;
    this.lastObservedEntryCandleOpenTime = 0L;
    this.lastObservedOpenCandleOpenTime = 0L;
    this.partialTaken = false;
    this.realizedPnl = 0.0;
    this.remainingPnl = 0.0;
    this.riskPct = 0.0;
    this.accountBalanceAtEntry = 0.0;
    this.riskAmount = 0.0;
    this.positionSize = 0.0;
    this.notionalValue = 0.0;
    this.pnlAmount = 0.0;
    this.replayEvaluated = false;
    this.replayedBars = 0;
  }

  public static PaperTrade fromAnalysis(String symbol, String market, AdvancedAnalysisEngine.AnalysisResult analysis, long signalTime) {
    return new PaperTrade(
        UUID.randomUUID().toString(),
        symbol,
        market,
        analysis.signalType,
        analysis.intendedDirection,
        analysis.entry,
        analysis.stopLoss,
        analysis.tp1,
        analysis.tp2,
        analysis.tp3,
        signalTime,
        analysis.reasoning
    );
  }
}
