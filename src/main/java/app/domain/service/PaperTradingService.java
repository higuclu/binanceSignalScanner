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
import java.time.Instant;
import java.time.ZoneId;

public final class PaperTradingService {
  private static final ZoneId TRADING_ZONE = ZoneId.of("Europe/Istanbul");
  private static final int PENDING_TIMEOUT_BARS = 4;
  private static final double DEFAULT_ACCOUNT_BALANCE = 10_000.0;
  private static final double DEFAULT_RISK_PCT = 0.005;
  private static final int MAX_OPEN_TRADES = 4;
  private static final double MAX_DAILY_LOSS_AMOUNT = 150.0;
  private static final int MAX_CONSECUTIVE_LOSSES = 3;
  private static final boolean PAUSE_AFTER_DAILY_STOP = true;

  private final MarketApi api;
  private final PaperTradeStore store;
  private final String timeframe;
  private final int maxBarsInTrade;
  private final String market;
  private final boolean allowShort;
  private LocalDate currentTradingDay;
  private double realizedPnlAmountToday;
  private int consecutiveLosses;
  private boolean tradingPaused;
  private String pauseReason;

  public PaperTradingService(MarketApi api, PaperTradeStore store, String timeframe, int maxBarsInTrade) {
    this(api, store, timeframe, maxBarsInTrade,
        api instanceof FuturesDataProvider ? "FUTURES" : "SPOT",
        api instanceof FuturesDataProvider);
  }

  public PaperTradingService(
      MarketApi api,
      PaperTradeStore store,
      String timeframe,
      int maxBarsInTrade,
      String market,
      boolean allowShort
  ) {
    this.api = api;
    this.store = store;
    this.timeframe = timeframe;
    this.maxBarsInTrade = maxBarsInTrade;
    this.market = "FUTURES".equalsIgnoreCase(market) ? "FUTURES" : "SPOT";
    this.allowShort = allowShort && "FUTURES".equals(this.market);
    this.currentTradingDay = LocalDate.now(TRADING_ZONE);
    this.realizedPnlAmountToday = 0.0;
    this.consecutiveLosses = 0;
    this.tradingPaused = false;
    this.pauseReason = "";
    restoreRiskState();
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
        if (symbol == null || !symbol.endsWith("USDT")) {
          logSymbolDecision(symbol, null, "SYMBOL_NOT_ALLOWED");
          continue;
        }
        if (store.findActiveBySymbol(symbol).isPresent()) {
          logSymbolDecision(symbol, null, "ACTIVE_TRADE_EXISTS");
          continue;
        }

        AdvancedAnalysisEngine engine = new AdvancedAnalysisEngine(api, symbol, allowShort);
        AdvancedAnalysisEngine.AnalysisResult analysis;
        try {
          analysis = engine.analyze(timeframe);
        } catch (Exception e) {
          Log.error("ERROR",
              "component", "PaperTradingService",
              "operation", "analyze",
              "symbol", symbol,
              "timeframe", timeframe,
              "exception", e.getClass().getSimpleName(),
              "message", e.getMessage());
          logSymbolDecision(symbol, null, "ANALYSIS_NULL");
          continue;
        }

        if (analysis == null) {
          logSymbolDecision(symbol, null, "ANALYSIS_NULL");
          continue;
        }
        if ("NO TRADE".equals(analysis.signalType)) {
          logSymbolDecision(symbol, analysis, "ANALYSIS_NO_TRADE");
          continue;
        }
        if (!isSignalAllowedForPaperMarket(analysis.signalType)) {
          logSymbolDecision(symbol, analysis, "SIGNAL_MARKET_MISMATCH");
          continue;
        }
        if (analysis.entry <= 0.0 || analysis.stopLoss <= 0.0 || analysis.tp1 <= 0.0 || analysis.tp2 <= 0.0) {
          logSymbolDecision(symbol, analysis, "INVALID_TRADE_PLAN");
          continue;
        }

        PositionSizing sizing = computePositionSizing(
            DEFAULT_ACCOUNT_BALANCE, DEFAULT_RISK_PCT, analysis.entry, analysis.stopLoss, market);
        if (sizing == null) {
          logSymbolDecision(symbol, analysis, "POSITION_SIZING_NULL");
          continue;
        }
        if (correlatedDirectionalRisk(analysis.intendedDirection) + sizing.riskAmount >
            DEFAULT_ACCOUNT_BALANCE * 0.01) {
          logSymbolDecision(symbol, analysis, "CORRELATED_DIRECTION_RISK_LIMIT");
          continue;
        }

        List<Candle> candles = api.fetchKlines(symbol, timeframe, 2);
        if (candles.isEmpty()) {
          logSymbolDecision(symbol, analysis, "NO_LIVE_CANDLE");
          continue;
        }

        Candle liveCandle = candles.get(candles.size() - 1);
        if (!isFreshCandle(liveCandle)) {
          logSymbolDecision(symbol, analysis, "STALE_MARKET_DATA");
          continue;
        }
        PaperTrade trade = PaperTrade.fromAnalysis(symbol, market, analysis, System.currentTimeMillis());
        trade.lastObservedEntryCandleOpenTime = liveCandle.openTime;
        trade.accountBalanceAtEntry = DEFAULT_ACCOUNT_BALANCE;
        trade.riskPct = DEFAULT_RISK_PCT;
        trade.riskAmount = sizing.riskAmount;
        trade.positionSize = sizing.positionSize;
        trade.notionalValue = sizing.notionalValue;
        store.saveTrade(trade);
        logSymbolDecision(symbol, analysis, "PENDING_CREATED");
        logTradeEvent("PENDING_CREATED", trade,
            "timeframe", timeframe,
            "riskPct", trade.riskPct,
            "riskAmount", trade.riskAmount,
            "positionSize", trade.positionSize,
            "notionalValue", trade.notionalValue);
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
        if (openCorrelatedDirectionalRisk(trade.direction) + trade.riskAmount >
            DEFAULT_ACCOUNT_BALANCE * 0.01) {
          continue;
        }
        trade.status = PaperTrade.Status.OPEN;
        trade.openedTime = System.currentTimeMillis();
        trade.entryTime = trade.openedTime;
        trade.barsOpen = 0;
        trade.lastObservedOpenCandleOpenTime = liveCandle.openTime;
        result.openedTrades.add(trade);
        store.saveTrade(trade);
        logTradeEvent("TRADE_OPEN", trade,
            "timeframe", timeframe,
            "pendingBars", trade.barsPending,
            "openedTime", trade.openedTime);
        continue;
      }

      if (trade.barsPending >= PENDING_TIMEOUT_BARS) {
        trade.exitTime = System.currentTimeMillis();
        trade.exitPrice = liveCandle.close;
        store.cancelTrade(trade, "ENTRY_TIMEOUT");
        logTradeEvent("PENDING_CANCEL", trade,
            "reason", trade.closeReason,
            "exitPrice", trade.exitPrice,
            "barsPending", trade.barsPending);
        result.cancelledTrades.add(trade);
      }
    }
    return result;
  }

  private List<PaperTrade> updateOpenTrades() throws Exception {
    List<PaperTrade> closed = new ArrayList<>();
    for (PaperTrade trade : store.listOpenTrades()) {
      List<Candle> candles = api.fetchKlines(trade.symbol, timeframe, Math.min(1000, maxBarsInTrade + 10));
      if (candles.isEmpty()) {
        continue;
      }

      List<Candle> unseen = candles.stream()
          .filter(c -> trade.lastObservedOpenCandleOpenTime == 0L || c.openTime >= trade.lastObservedOpenCandleOpenTime)
          .toList();
      if (unseen.isEmpty()) {
        continue;
      }
      long replayBars = unseen.stream()
          .filter(c -> c.openTime > trade.lastObservedOpenCandleOpenTime)
          .count();
      if (replayBars > 1) {
        trade.replayEvaluated = true;
        trade.replayedBars += (int) replayBars;
        Log.warn("MISSED_CANDLES_REPLAYED",
            "symbol", trade.symbol,
            "tradeId", trade.id,
            "count", replayBars,
            "policy", "CHRONOLOGICAL_CANDLE_STOP_FIRST");
        for (Candle candle : unseen) {
          if (candle.openTime <= trade.lastObservedOpenCandleOpenTime) continue;
          if (processReplayCandle(trade, candle, closed)) break;
        }
        if (trade.status == PaperTrade.Status.OPEN) store.saveTrade(trade);
        continue;
      }
      Candle liveCandle = aggregateConservatively(unseen);
      long newlyObservedBars = unseen.stream()
          .filter(c -> c.openTime > trade.lastObservedOpenCandleOpenTime)
          .count();
      trade.barsOpen += (int) newlyObservedBars;
      trade.lastObservedOpenCandleOpenTime = unseen.get(unseen.size() - 1).openTime;
      if (newlyObservedBars > 1) {
        Log.warn("MISSED_CANDLES_REPLAYED",
            "symbol", trade.symbol,
            "tradeId", trade.id,
            "count", newlyObservedBars,
            "policy", "CONSERVATIVE_STOP_FIRST");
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
          logTradeEvent("STOP_HIT", trade,
              "effectiveStop", effectiveStop,
              "barsOpen", trade.barsOpen,
              "reason", trade.breakEvenArmed ? "BREAKEVEN_STOP" : "INITIAL_STOP");
          closeTrade(trade, "LOSS", trade.stopLoss, pnlPct(trade.entryPrice, trade.stopLoss, trade.direction) - transactionCostPct(), -1.0);
          closed.add(trade);
          continue;
        }

        if (tp1Hit) {
          trade.tp1Touched = true;
          trade.partialTaken = true;
          trade.breakEvenArmed = true;
          trade.realizedPnl = pnlPct(trade.entryPrice, trade.tp1, trade.direction) * 0.5;
          logTradeEvent("TP1_HIT", trade,
              "barsOpen", trade.barsOpen,
              "realizedPnl", trade.realizedPnl,
              "partialTaken", trade.partialTaken);
          logTradeEvent("BREAKEVEN", trade,
              "barsOpen", trade.barsOpen,
              "reason", "STOP_MOVED_TO_ENTRY",
              "effectiveStop", trade.entryPrice);

          if (tp2Hit) {
            trade.tp2Touched = true;
            logTradeEvent("TP2_HIT", trade,
                "barsOpen", trade.barsOpen,
                "realizedPnl", trade.realizedPnl);
            if (tp3Hit) {
              trade.tp3Touched = true;
              logTradeEvent("TP3_HIT", trade,
                  "barsOpen", trade.barsOpen,
                  "realizedPnl", trade.realizedPnl);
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
        if (stopHit) {
          logTradeEvent("STOP_HIT", trade,
              "effectiveStop", effectiveStop,
              "barsOpen", trade.barsOpen,
              "reason", "BREAKEVEN_STOP");
          closeTrade(
              trade,
              "BREAKEVEN",
              trade.entryPrice,
              trade.realizedPnl - transactionCostPct(),
              riskMultiple(trade.entryPrice, trade.stopLoss, trade.tp1, trade.direction) * 0.5
          );
          closed.add(trade);
          continue;
        }

        if (tp2Hit) {
          trade.tp2Touched = true;
          logTradeEvent("TP2_HIT", trade,
              "barsOpen", trade.barsOpen,
              "realizedPnl", trade.realizedPnl);
          if (tp3Hit) {
            trade.tp3Touched = true;
            logTradeEvent("TP3_HIT", trade,
                "barsOpen", trade.barsOpen,
                "realizedPnl", trade.realizedPnl);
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
          logTradeEvent("STOP_HIT", trade,
              "effectiveStop", effectiveStop,
              "barsOpen", trade.barsOpen,
              "reason", "BREAKEVEN_STOP");
          closeTrade(
              trade,
              "BREAKEVEN",
              trade.entryPrice,
              trade.realizedPnl - transactionCostPct(),
              riskMultiple(trade.entryPrice, trade.stopLoss, trade.tp1, trade.direction) * 0.5
          );
          closed.add(trade);
          continue;
        }

        if (tp3Hit) {
          trade.tp3Touched = true;
          logTradeEvent("TP3_HIT", trade,
              "barsOpen", trade.barsOpen,
              "realizedPnl", trade.realizedPnl);
        }
      }

      if (trade.barsOpen >= maxBarsInTrade) {
        logTradeEvent("TRADE_EXPIRED", trade,
            "barsOpen", trade.barsOpen,
            "expiryPrice", liveCandle.close,
            "partialTaken", trade.partialTaken);
        double remainingWeight = trade.partialTaken ? 0.5 : 1.0;
        double remainingPnl = pnlPct(trade.entryPrice, liveCandle.close, trade.direction) * remainingWeight;
        closeTrade(
            trade,
            "EXPIRED",
            liveCandle.close,
            trade.realizedPnl + remainingPnl - transactionCostPct(),
            trade.partialTaken
                ? (riskMultiple(trade.entryPrice, trade.stopLoss, trade.tp1, trade.direction) * 0.5) + (riskMultiple(trade.entryPrice, trade.stopLoss, liveCandle.close, trade.direction) * 0.5)
                : riskMultiple(trade.entryPrice, trade.stopLoss, liveCandle.close, trade.direction)
        );
        closed.add(trade);
      }
    }
    return closed;
  }

  private boolean processReplayCandle(PaperTrade trade, Candle candle, List<PaperTrade> closed) {
    trade.barsOpen++;
    trade.lastObservedOpenCandleOpenTime = candle.openTime;
    double effectiveStop = trade.breakEvenArmed ? trade.entryPrice : trade.stopLoss;
    boolean stopHit = trade.direction == Direction.LONG
        ? candle.low <= effectiveStop : candle.high >= effectiveStop;
    boolean tp1Hit = trade.direction == Direction.LONG
        ? candle.high >= trade.tp1 : candle.low <= trade.tp1;
    boolean tp2Hit = trade.direction == Direction.LONG
        ? candle.high >= trade.tp2 : candle.low <= trade.tp2;

    if (!trade.tp1Touched) {
      if (stopHit) {
        logTradeEvent("STOP_HIT", trade, "effectiveStop", effectiveStop,
            "barsOpen", trade.barsOpen, "reason", "INITIAL_STOP", "replay", true);
        closeTrade(trade, "LOSS", trade.stopLoss,
            pnlPct(trade.entryPrice, trade.stopLoss, trade.direction) - transactionCostPct(), -1.0);
        closed.add(trade);
        return true;
      }
      if (tp1Hit) {
        trade.tp1Touched = true;
        trade.partialTaken = true;
        trade.breakEvenArmed = true;
        trade.realizedPnl = pnlPct(trade.entryPrice, trade.tp1, trade.direction) * 0.5;
        logTradeEvent("TP1_HIT", trade, "barsOpen", trade.barsOpen, "replay", true);
        if (tp2Hit) {
          closeReplayWin(trade, closed);
          return true;
        }
      }
    } else {
      if (stopHit) {
        closeTrade(trade, "BREAKEVEN", trade.entryPrice,
            trade.realizedPnl - transactionCostPct(),
            riskMultiple(trade.entryPrice, trade.stopLoss, trade.tp1, trade.direction) * 0.5);
        closed.add(trade);
        return true;
      }
      if (tp2Hit) {
        closeReplayWin(trade, closed);
        return true;
      }
    }

    if (trade.barsOpen >= maxBarsInTrade) {
      double remainingWeight = trade.partialTaken ? 0.5 : 1.0;
      double remainingPnl = pnlPct(trade.entryPrice, candle.close, trade.direction) * remainingWeight;
      closeTrade(trade, "EXPIRED", candle.close,
          trade.realizedPnl + remainingPnl - transactionCostPct(),
          trade.partialTaken
              ? riskMultiple(trade.entryPrice, trade.stopLoss, trade.tp1, trade.direction) * 0.5
                  + riskMultiple(trade.entryPrice, trade.stopLoss, candle.close, trade.direction) * 0.5
              : riskMultiple(trade.entryPrice, trade.stopLoss, candle.close, trade.direction));
      closed.add(trade);
      return true;
    }
    return false;
  }

  private void closeReplayWin(PaperTrade trade, List<PaperTrade> closed) {
    trade.tp2Touched = true;
    double remainingPnl = pnlPct(trade.entryPrice, trade.tp2, trade.direction) * 0.5;
    closeTrade(trade, "WIN", trade.tp2,
        trade.realizedPnl + remainingPnl - transactionCostPct(),
        partialRMultiple(trade.entryPrice, trade.stopLoss, trade.tp1, trade.tp2));
    closed.add(trade);
  }

  /**
   * When the host wakes from sleep we may have several unseen candles. Without
   * tick data their intrabar order is unknowable, so merge the range and let
   * the existing stop-first rules choose the adverse outcome on ambiguity.
   */
  private static Candle aggregateConservatively(List<Candle> candles) {
    Candle first = candles.get(0);
    Candle last = candles.get(candles.size() - 1);
    double high = first.high;
    double low = first.low;
    double volume = 0.0;
    for (Candle candle : candles) {
      high = Math.max(high, candle.high);
      low = Math.min(low, candle.low);
      volume += candle.volume;
    }
    return new Candle(last.openTime, first.open, high, low, last.close, volume);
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
    if (!trade.replayEvaluated) {
      updateRiskStateAfterClose(trade);
    } else {
      Log.warn("REPLAY_RESULT_EXCLUDED_FROM_RISK",
          "symbol", trade.symbol,
          "tradeId", trade.id,
          "closeReason", closeReason,
          "replayedBars", trade.replayedBars);
    }
    store.closeTrade(trade);
    logTradeEvent("TRADE_CLOSE", trade,
        "reason", closeReason,
        "status", trade.status,
        "effectiveStop", trade.breakEvenArmed ? trade.entryPrice : trade.stopLoss);
  }

  private void resetDailyStatsIfNeeded() {
    LocalDate today = LocalDate.now(TRADING_ZONE);
    if (!today.equals(currentTradingDay)) {
      currentTradingDay = today;
      realizedPnlAmountToday = 0.0;
      consecutiveLosses = 0;
      tradingPaused = false;
      pauseReason = "";
    }
  }

  private void restoreRiskState() {
    LocalDate today = LocalDate.now(TRADING_ZONE);
    realizedPnlAmountToday = 0.0;
    consecutiveLosses = 0;
    List<PaperTrade> closedToday = new ArrayList<>();
    for (PaperTrade trade : store.listAllTrades()) {
      if (trade.status != PaperTrade.Status.CLOSED || trade.exitTime <= 0L) continue;
      if (trade.replayEvaluated) continue;
      LocalDate exitDay = Instant.ofEpochMilli(trade.exitTime)
          .atZone(TRADING_ZONE).toLocalDate();
      if (today.equals(exitDay)) closedToday.add(trade);
    }
    closedToday.sort((a, b) -> Long.compare(a.exitTime, b.exitTime));
    for (PaperTrade trade : closedToday) {
      realizedPnlAmountToday += trade.pnlAmount;
      if ("LOSS".equals(trade.closeReason)) consecutiveLosses++;
      else if ("WIN".equals(trade.closeReason) || "BREAKEVEN".equals(trade.closeReason)) consecutiveLosses = 0;
    }
    if (realizedPnlAmountToday <= -MAX_DAILY_LOSS_AMOUNT) {
      tradingPaused = true;
      pauseReason = "DAILY_LOSS_LIMIT_RESTORED";
    } else if (consecutiveLosses >= MAX_CONSECUTIVE_LOSSES) {
      tradingPaused = true;
      pauseReason = "CONSECUTIVE_LOSS_LIMIT_RESTORED";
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
      Log.warn("TRADING_PAUSED",
          "reason", pauseReason,
          "realizedPnlAmountToday", realizedPnlAmountToday,
          "consecutiveLosses", consecutiveLosses,
          "pendingTrades", store.listPendingTrades().size(),
          "openTrades", store.listOpenTrades().size());
      cancelAllPendingTrades("PAUSED_DAILY_LOSS_LIMIT");
    }

    if (consecutiveLosses >= MAX_CONSECUTIVE_LOSSES) {
      tradingPaused = true;
      pauseReason = "CONSECUTIVE_LOSS_LIMIT";
      Log.warn("TRADING_PAUSED",
          "reason", pauseReason,
          "realizedPnlAmountToday", realizedPnlAmountToday,
          "consecutiveLosses", consecutiveLosses,
          "pendingTrades", store.listPendingTrades().size(),
          "openTrades", store.listOpenTrades().size());
      cancelAllPendingTrades("PAUSED_CONSECUTIVE_LOSS_LIMIT");
    }
  }

  private int activeTradeCount() {
    return store.listOpenTrades().size() + store.listPendingTrades().size();
  }

  private double correlatedDirectionalRisk(Direction direction) {
    double total = openCorrelatedDirectionalRisk(direction);
    for (PaperTrade trade : store.listPendingTrades()) {
      if (trade.direction == direction && isCorrelatedMajor(trade.symbol)) total += trade.riskAmount;
    }
    return total;
  }

  private double openCorrelatedDirectionalRisk(Direction direction) {
    double total = 0.0;
    for (PaperTrade trade : store.listOpenTrades()) {
      if (trade.direction == direction && isCorrelatedMajor(trade.symbol)) total += trade.riskAmount;
    }
    return total;
  }

  private static boolean isCorrelatedMajor(String symbol) {
    return defaultSymbols().contains(symbol);
  }

  private List<PaperTrade> cancelAllPendingTrades(String reason) {
    List<PaperTrade> cancelled = new ArrayList<>();
    for (PaperTrade trade : store.listPendingTrades()) {
      trade.exitTime = System.currentTimeMillis();
      trade.exitPrice = trade.entryPrice;
      store.cancelTrade(trade, reason);
      logTradeEvent("PENDING_CANCEL", trade,
          "reason", trade.closeReason,
          "exitPrice", trade.exitPrice,
          "barsPending", trade.barsPending);
      cancelled.add(trade);
    }
    return cancelled;
  }

  private static void logTradeEvent(String event, PaperTrade trade, Object... extra) {
    if (trade == null) {
      return;
    }
    List<Object> fields = new ArrayList<>();
    fields.add("symbol");
    fields.add(trade.symbol);
    fields.add("tradeId");
    fields.add(trade.id);
    fields.add("market");
    fields.add(trade.market);
    fields.add("signalType");
    fields.add(trade.signalType);
    fields.add("status");
    fields.add(trade.status);
    fields.add("entry");
    fields.add(trade.entryPrice);
    fields.add("stop");
    fields.add(trade.stopLoss);
    fields.add("tp1");
    fields.add(trade.tp1);
    fields.add("tp2");
    fields.add(trade.tp2);
    fields.add("tp3");
    fields.add(trade.tp3);
    fields.add("pnl");
    fields.add(trade.pnl);
    fields.add("pnlAmount");
    fields.add(trade.pnlAmount);
    fields.add("rr");
    fields.add(trade.rr);
    fields.add("barsOpen");
    fields.add(trade.barsOpen);
    if (trade.closeReason != null && !trade.closeReason.isBlank()) {
      fields.add("reason");
      fields.add(trade.closeReason);
    }
    if (extra != null) {
      for (Object value : extra) {
        fields.add(value);
      }
    }
    Log.info(event, fields.toArray());
  }

  private void logSymbolDecision(String symbol, AdvancedAnalysisEngine.AnalysisResult analysis, String skippedReason) {
    List<Object> fields = new ArrayList<>();
    fields.add("symbol");
    fields.add(symbol == null ? "UNKNOWN" : symbol);
    fields.add("analysisNull");
    fields.add(analysis == null);
    fields.add("signalType");
    fields.add(analysis == null ? null : analysis.signalType);
    fields.add("entry");
    fields.add(analysis == null ? null : analysis.entry);
    fields.add("stopLoss");
    fields.add(analysis == null ? null : analysis.stopLoss);
    fields.add("tp1");
    fields.add(analysis == null ? null : analysis.tp1);
    fields.add("tp2");
    fields.add(analysis == null ? null : analysis.tp2);
    fields.add("skippedReason");
    fields.add(skippedReason);

    if (analysis != null) {
      fields.add("invalidationReason");
      fields.add(analysis.invalidationReason);
      fields.add("reasoning");
      fields.add(analysis.reasoning);
      fields.add("currentPrice");
      fields.add(analysis.currentPrice);
      fields.add("totalScore");
      fields.add(analysis.totalScore);
      fields.add("intendedDirection");
      fields.add(analysis.intendedDirection);
    }

    Log.info("PAPER_SYMBOL_EVALUATED", fields.toArray());
  }

  private PositionSizing computePositionSizing(double accountBalance, double riskPct, double entry, double stop, String market) {
    double stopDistance = Math.abs(entry - stop);
    if (accountBalance <= 0.0 || riskPct <= 0.0 || entry <= 0.0 || stopDistance <= 0.0) {
      return null;
    }

    double requestedRiskAmount = accountBalance * riskPct;
    double positionSize = requestedRiskAmount / stopDistance;
    double notionalValue = positionSize * entry;
    double maxMultiple = "FUTURES".equals(market)
        ? Config.PAPER_MAX_FUTURES_NOTIONAL_MULTIPLE : Config.PAPER_MAX_SPOT_NOTIONAL_MULTIPLE;
    double maxNotional = accountBalance * maxMultiple;
    if (notionalValue > maxNotional) {
      notionalValue = maxNotional;
      positionSize = maxNotional / entry;
    }
    double riskAmount = positionSize * stopDistance;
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

  private static double riskMultiple(double entry, double stop, double exit, Direction direction) {
    double risk = Math.abs(entry - stop);
    if (risk <= 0.0) return 0.0;
    double reward = direction != null && direction.isShort() ? entry - exit : exit - entry;
    return reward / risk;
  }

  private static double partialRMultiple(double entry, double stop, double tp1, double tp2) {
    Direction direction = tp1 >= entry ? Direction.LONG : Direction.SHORT;
    return (riskMultiple(entry, stop, tp1, direction) * 0.5) +
        (riskMultiple(entry, stop, tp2, direction) * 0.5);
  }

  public static List<String> defaultSymbols() {
    return List.of("BTCUSDT", "ETHUSDT", "BNBUSDT", "SOLUSDT", "XRPUSDT", "DOGEUSDT");
  }

  private boolean isSignalAllowedForPaperMarket(String signalType) {
    if ("FUTURES".equals(market)) {
      return "FUTURES LONG".equals(signalType) || (allowShort && "FUTURES SHORT".equals(signalType));
    }
    return "SPOT LONG".equals(signalType);
  }

  private boolean isFreshCandle(Candle candle) {
    if (candle == null || candle.openTime <= 0L) return false;
    long intervalMs = intervalToMillis(timeframe);
    return System.currentTimeMillis() - candle.openTime <= intervalMs * 2L;
  }

  private static long intervalToMillis(String interval) {
    if (interval == null || interval.length() < 2) return 60_000L;
    long value = Long.parseLong(interval.substring(0, interval.length() - 1));
    char unit = interval.charAt(interval.length() - 1);
    return switch (unit) {
      case 'm' -> value * 60_000L;
      case 'h' -> value * 3_600_000L;
      case 'd' -> value * 86_400_000L;
      default -> 60_000L;
    };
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
