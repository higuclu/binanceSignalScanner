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
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public final class PaperTradingService {
  private static final Set<String> ALLOWED_SYMBOLS = Set.of("BTCUSDT", "DOGEUSDT", "BNBUSDT");
  private static final int PENDING_TIMEOUT_BARS = 4;
  private static final double DEFAULT_ACCOUNT_BALANCE = 10_000.0;
  private static final double DEFAULT_RISK_PCT = 0.005;
  private static final int MAX_OPEN_TRADES = 2;
  private static final double MAX_DAILY_LOSS_AMOUNT = 150.0;
  private static final int MAX_CONSECUTIVE_LOSSES = 3;
  private static final boolean PAUSE_AFTER_DAILY_STOP = true;

  private final MarketApi api;
  private final PaperTradeStore store;
  private final String timeframe;
  private final int maxBarsInTrade;
  private LocalDate currentTradingDay;
  private double realizedPnlAmountToday;
  private int consecutiveLosses;
  private boolean tradingPaused;
  private String pauseReason;

  public PaperTradingService(MarketApi api, PaperTradeStore store, String timeframe, int maxBarsInTrade) {
    this.api = api;
    this.store = store;
    this.timeframe = timeframe;
    this.maxBarsInTrade = maxBarsInTrade;
    this.currentTradingDay = LocalDate.now();
    this.realizedPnlAmountToday = 0.0;
    this.consecutiveLosses = 0;
    this.tradingPaused = false;
    this.pauseReason = "";
  }

  public CycleSummary runCycle(List<String> symbols) throws Exception {
    resetDailyStatsIfNeeded();
    CycleSummary summary = new CycleSummary();
    PendingUpdateResult pendingUpdate = updatePendingTrades();
    summary.pendingOpenedTrades.addAll(pendingUpdate.openedTrades);
    summary.cancelledTrades.addAll(pendingUpdate.cancelledTrades);
    summary.closedTrades.addAll(updateOpenTrades());

    if (!tradingPaused && activeTradeCount() < MAX_OPEN_TRADES) {
      for (String rawSymbol : symbols) {
        if (activeTradeCount() >= MAX_OPEN_TRADES) {
          break;
        }

        String symbol = normalizeSymbol(rawSymbol);
        if (symbol == null || !ALLOWED_SYMBOLS.contains(symbol)) {
          continue;
        }
        if (store.findActiveBySymbol(symbol).isPresent()) {
          continue;
        }

        AdvancedAnalysisEngine engine = new AdvancedAnalysisEngine(api, symbol, false);
        AdvancedAnalysisEngine.AnalysisResult analysis;
        try {
          analysis = engine.analyze(timeframe);
        } catch (Exception e) {
          continue;
        }

        if (analysis == null || !"SPOT LONG".equals(analysis.signalType)) {
          continue;
        }
        if (analysis.entry <= 0.0 || analysis.stopLoss <= 0.0 || analysis.tp1 <= 0.0 || analysis.tp2 <= 0.0) {
          continue;
        }

        PositionSizing sizing = computePositionSizing(DEFAULT_ACCOUNT_BALANCE, DEFAULT_RISK_PCT, analysis.entry, analysis.stopLoss);
        if (sizing == null) {
          continue;
        }

        List<Candle> candles = api.fetchKlines(symbol, timeframe, 2);
        if (candles.isEmpty()) {
          continue;
        }

        Candle liveCandle = candles.get(candles.size() - 1);
        PaperTrade trade = PaperTrade.fromAnalysis(symbol, "SPOT", analysis, System.currentTimeMillis());
        trade.lastObservedEntryCandleOpenTime = liveCandle.openTime;
        trade.accountBalanceAtEntry = DEFAULT_ACCOUNT_BALANCE;
        trade.riskPct = DEFAULT_RISK_PCT;
        trade.riskAmount = sizing.riskAmount;
        trade.positionSize = sizing.positionSize;
        trade.notionalValue = sizing.notionalValue;
        store.saveTrade(trade);
        summary.createdPendingTrades.add(trade);
      }
    }

    summary.openTradeCount = store.listOpenTrades().size();
    summary.pendingTradeCount = store.listPendingTrades().size();
    summary.activeTradeCount = activeTradeCount();
    summary.realizedPnlSummary = calculateClosedPnl(summary.closedTrades);
    summary.realizedPnlAmountSummary = calculateClosedPnlAmount(summary.closedTrades);
    summary.tradingPaused = tradingPaused;
    summary.pauseReason = pauseReason;
    summary.realizedPnlAmountToday = realizedPnlAmountToday;
    summary.consecutiveLosses = consecutiveLosses;
    return summary;
  }

  private PendingUpdateResult updatePendingTrades() throws Exception {
    PendingUpdateResult result = new PendingUpdateResult();
    for (PaperTrade trade : store.listPendingTrades()) {
      List<Candle> candles = api.fetchKlines(trade.symbol, timeframe, 2);
      if (candles.isEmpty()) {
        continue;
      }

      Candle liveCandle = candles.get(candles.size() - 1);
      if (trade.lastObservedEntryCandleOpenTime != liveCandle.openTime) {
        trade.barsPending++;
        trade.lastObservedEntryCandleOpenTime = liveCandle.openTime;
      }

      if (tradingPaused) {
        continue;
      }

      if (entryTriggered(trade, liveCandle)) {
        if (activeTradeCount() >= MAX_OPEN_TRADES) {
          continue;
        }
        trade.status = PaperTrade.Status.OPEN;
        trade.openedTime = System.currentTimeMillis();
        trade.entryTime = trade.openedTime;
        trade.barsOpen = 0;
        trade.lastObservedOpenCandleOpenTime = liveCandle.openTime;
        result.openedTrades.add(trade);
        store.saveTrade(trade);
        continue;
      }

      if (trade.barsPending >= PENDING_TIMEOUT_BARS) {
        trade.exitTime = System.currentTimeMillis();
        trade.exitPrice = liveCandle.close;
        store.cancelTrade(trade, "ENTRY_TIMEOUT");
        result.cancelledTrades.add(trade);
      }
    }
    return result;
  }

  private List<PaperTrade> updateOpenTrades() throws Exception {
    List<PaperTrade> closed = new ArrayList<>();
    for (PaperTrade trade : store.listOpenTrades()) {
      List<Candle> candles = api.fetchKlines(trade.symbol, timeframe, 2);
      if (candles.isEmpty()) {
        continue;
      }

      Candle liveCandle = candles.get(candles.size() - 1);
      if (trade.lastObservedOpenCandleOpenTime != liveCandle.openTime) {
        trade.barsOpen++;
        trade.lastObservedOpenCandleOpenTime = liveCandle.openTime;
      }

      double effectiveStop = trade.breakEvenArmed ? trade.entryPrice : trade.stopLoss;
      boolean stopHit = trade.direction == Direction.LONG
          ? liveCandle.low <= effectiveStop
          : liveCandle.high >= effectiveStop;
      boolean tp1Hit = trade.direction == Direction.LONG
          ? liveCandle.high >= trade.tp1
          : liveCandle.low <= trade.tp1;
      boolean tp2Hit = trade.direction == Direction.LONG
          ? liveCandle.high >= trade.tp2
          : liveCandle.low <= trade.tp2;
      boolean tp3Hit = trade.direction == Direction.LONG
          ? liveCandle.high >= trade.tp3
          : liveCandle.low <= trade.tp3;

      if (!trade.tp1Touched) {
        if (stopHit) {
          closeTrade(trade, "LOSS", trade.stopLoss, pnlPct(trade.entryPrice, trade.stopLoss, trade.direction) - transactionCostPct(), -1.0);
          closed.add(trade);
          continue;
        }

        if (tp1Hit) {
          trade.tp1Touched = true;
          trade.partialTaken = true;
          trade.breakEvenArmed = true;
          trade.realizedPnl = pnlPct(trade.entryPrice, trade.tp1, trade.direction) * 0.5;

          if (tp2Hit) {
            trade.tp2Touched = true;
            if (tp3Hit) {
              trade.tp3Touched = true;
            }
            double remainingPnl = pnlPct(trade.entryPrice, trade.tp2, trade.direction) * 0.5;
            closeTrade(
                trade,
                "WIN",
                trade.tp2,
                trade.realizedPnl + remainingPnl - transactionCostPct(),
                partialRMultiple(trade.entryPrice, trade.stopLoss, trade.tp1, trade.tp2)
            );
            closed.add(trade);
            continue;
          }
        }
      } else {
        if (tp2Hit) {
          trade.tp2Touched = true;
          if (tp3Hit) {
            trade.tp3Touched = true;
          }
          double remainingPnl = pnlPct(trade.entryPrice, trade.tp2, trade.direction) * 0.5;
          closeTrade(
              trade,
              "WIN",
              trade.tp2,
              trade.realizedPnl + remainingPnl - transactionCostPct(),
              partialRMultiple(trade.entryPrice, trade.stopLoss, trade.tp1, trade.tp2)
          );
          closed.add(trade);
          continue;
        }

        if (stopHit) {
          closeTrade(
              trade,
              "BREAKEVEN",
              trade.entryPrice,
              trade.realizedPnl - transactionCostPct(),
              riskMultiple(trade.entryPrice, trade.stopLoss, trade.tp1) * 0.5
          );
          closed.add(trade);
          continue;
        }

        if (tp3Hit) {
          trade.tp3Touched = true;
        }
      }

      if (trade.barsOpen >= maxBarsInTrade) {
        double remainingWeight = trade.partialTaken ? 0.5 : 1.0;
        double remainingPnl = pnlPct(trade.entryPrice, liveCandle.close, trade.direction) * remainingWeight;
        closeTrade(
            trade,
            "EXPIRED",
            liveCandle.close,
            trade.realizedPnl + remainingPnl - transactionCostPct(),
            trade.partialTaken
                ? (riskMultiple(trade.entryPrice, trade.stopLoss, trade.tp1) * 0.5) + (riskMultiple(trade.entryPrice, trade.stopLoss, liveCandle.close) * 0.5)
                : riskMultiple(trade.entryPrice, trade.stopLoss, liveCandle.close)
        );
        closed.add(trade);
      }
    }
    return closed;
  }

  private boolean entryTriggered(PaperTrade trade, Candle candle) {
    if (trade.direction == Direction.LONG) {
      return candle.high >= trade.entryPrice;
    }
    if (trade.direction == Direction.SHORT) {
      return candle.low <= trade.entryPrice;
    }
    return false;
  }

  private void closeTrade(PaperTrade trade, String closeReason, double exitPrice, double pnl, double rr) {
    trade.exitTime = System.currentTimeMillis();
    trade.exitPrice = exitPrice;
    trade.pnl = pnl;
    trade.rr = rr;
    trade.pnlAmount = trade.notionalValue * trade.pnl;
    trade.closeReason = closeReason;
    updateRiskStateAfterClose(trade);
    store.closeTrade(trade);
  }

  private void resetDailyStatsIfNeeded() {
    LocalDate today = LocalDate.now();
    if (!today.equals(currentTradingDay)) {
      currentTradingDay = today;
      realizedPnlAmountToday = 0.0;
      consecutiveLosses = 0;
      tradingPaused = false;
      pauseReason = "";
    }
  }

  private void updateRiskStateAfterClose(PaperTrade trade) {
    resetDailyStatsIfNeeded();
    realizedPnlAmountToday += trade.pnlAmount;

    if ("LOSS".equals(trade.closeReason)) {
      consecutiveLosses++;
    } else if ("WIN".equals(trade.closeReason) || "BREAKEVEN".equals(trade.closeReason)) {
      consecutiveLosses = 0;
    }

    if (PAUSE_AFTER_DAILY_STOP && realizedPnlAmountToday <= -MAX_DAILY_LOSS_AMOUNT) {
      tradingPaused = true;
      pauseReason = "DAILY_LOSS_LIMIT";
      cancelAllPendingTrades("PAUSED_DAILY_LOSS_LIMIT");
    }

    if (consecutiveLosses >= MAX_CONSECUTIVE_LOSSES) {
      tradingPaused = true;
      pauseReason = "CONSECUTIVE_LOSS_LIMIT";
      cancelAllPendingTrades("PAUSED_CONSECUTIVE_LOSS_LIMIT");
    }
  }

  private int activeTradeCount() {
    return store.listOpenTrades().size() + store.listPendingTrades().size();
  }

  private List<PaperTrade> cancelAllPendingTrades(String reason) {
    List<PaperTrade> cancelled = new ArrayList<>();
    for (PaperTrade trade : store.listPendingTrades()) {
      trade.exitTime = System.currentTimeMillis();
      trade.exitPrice = trade.entryPrice;
      store.cancelTrade(trade, reason);
      cancelled.add(trade);
    }
    return cancelled;
  }

  private PositionSizing computePositionSizing(double accountBalance, double riskPct, double entry, double stop) {
    double stopDistance = Math.abs(entry - stop);
    if (accountBalance <= 0.0 || riskPct <= 0.0 || entry <= 0.0 || stopDistance <= 0.0) {
      return null;
    }

    double riskAmount = accountBalance * riskPct;
    double positionSize = riskAmount / stopDistance;
    double notionalValue = positionSize * entry;
    return new PositionSizing(riskAmount, positionSize, notionalValue);
  }

  private static double calculateClosedPnl(List<PaperTrade> trades) {
    double total = 0.0;
    for (PaperTrade trade : trades) {
      total += trade.pnl;
    }
    return total;
  }

  private static double calculateClosedPnlAmount(List<PaperTrade> trades) {
    double total = 0.0;
    for (PaperTrade trade : trades) {
      total += trade.pnlAmount;
    }
    return total;
  }

  private static String normalizeSymbol(String symbol) {
    if (symbol == null) return null;
    String normalized = symbol.trim().toUpperCase(Locale.ROOT);
    return normalized.isEmpty() ? null : normalized;
  }

  private static double pnlPct(double entry, double exit, Direction direction) {
    if (entry <= 0.0 || direction == null || direction.isNeutral()) return 0.0;
    if (direction.isLong()) {
      return (exit - entry) / entry;
    }
    return (entry - exit) / entry;
  }

  private static double transactionCostPct() {
    return Config.BACKTEST_SPREAD_SLIPPAGE_PCT * 2.0;
  }

  private static double riskMultiple(double entry, double stop, double exit) {
    double risk = Math.abs(entry - stop);
    if (risk <= 0.0) return 0.0;
    return Math.abs(exit - entry) / risk;
  }

  private static double partialRMultiple(double entry, double stop, double tp1, double tp2) {
    return (riskMultiple(entry, stop, tp1) * 0.5) + (riskMultiple(entry, stop, tp2) * 0.5);
  }

  public static List<String> defaultSymbols() {
    return List.of("BTCUSDT", "DOGEUSDT", "BNBUSDT");
  }

  public static final class CycleSummary {
    public final List<PaperTrade> createdPendingTrades = new ArrayList<>();
    public final List<PaperTrade> pendingOpenedTrades = new ArrayList<>();
    public final List<PaperTrade> closedTrades = new ArrayList<>();
    public final List<PaperTrade> cancelledTrades = new ArrayList<>();
    public int openTradeCount;
    public int pendingTradeCount;
    public int activeTradeCount;
    public double realizedPnlSummary;
    public double realizedPnlAmountSummary;
    public boolean tradingPaused;
    public String pauseReason = "";
    public double realizedPnlAmountToday;
    public int consecutiveLosses;
  }

  private static final class PendingUpdateResult {
    private final List<PaperTrade> openedTrades = new ArrayList<>();
    private final List<PaperTrade> cancelledTrades = new ArrayList<>();
  }

  private static final class PositionSizing {
    private final double riskAmount;
    private final double positionSize;
    private final double notionalValue;

    private PositionSizing(double riskAmount, double positionSize, double notionalValue) {
      this.riskAmount = riskAmount;
      this.positionSize = positionSize;
      this.notionalValue = notionalValue;
    }
  }
}
