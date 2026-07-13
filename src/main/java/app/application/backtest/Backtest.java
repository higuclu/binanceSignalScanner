package app.application.backtest;

import app.config.*;
import app.domain.model.*;
import app.domain.indicator.*;
import app.domain.analysis.*;
import app.domain.service.*;
import app.infrastructure.api.*;
import app.infrastructure.store.*;
import app.application.strategy.*;
import app.application.report.*;
import app.application.notify.*;
import app.util.*;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;

public final class Backtest {
  private Backtest() {}

  public static void runScalp(MarketApi api, List<String> symbols, int klineLimit) throws Exception {
    System.out.println("Backtest: SCALP (Optimized v2.1)");
    System.out.println("symbols=" + symbols.size()
        + " | klineLimit=" + klineLimit
        + " | maxBarsAfterSignal=" + Config.SCALP_BACKTEST_MAX_BARS_AFTER_SIGNAL);
    System.out.println("Note: BTC/MTF/Session filters BYPASSED for historical backtest");
    System.out.println("Spread+Slippage: " + String.format(java.util.Locale.US, "%.2f%%", Config.BACKTEST_SPREAD_SLIPPAGE_PCT * 100 * 2) + " round-trip");

    Config.BACKTEST_MODE = true;

    int totalSignals = 0;
    int totalTriggered = 0;
    int wins = 0;
    int losses = 0;
    int ambiguous = 0;
    int timeouts = 0;
    double grossWinPct = 0.0;
    double grossLossPct = 0.0;

    MarketContext marketContext = new MarketContext(api);
    MultiTimeframe mtf = new MultiTimeframe(api);
    ScalpStrategy strat = new ScalpStrategy(api, marketContext, mtf, "FUTURES", true);

    try {
      for (String sym : symbols) {
        List<Candle> candles = api.fetchKlines(sym, Config.SCALP_INTERVAL, klineLimit);
        int n = candles.size();

        for (int t = 0; t < n - 1; t++) {
          List<Candle> window = candles.subList(0, t + 2);
          Signal s;
          try {
            s = strat.build(sym, window);
          } catch (Exception e) {
            Log.error("ERROR",
                "component", "Backtest",
                "mode", "SCALP",
                "operation", "buildSignal",
                "symbol", sym,
                "index", t,
                "exception", e.getClass().getSimpleName(),
                "message", e.getMessage());
            continue;
          }
          if (s == null) continue;

          totalSignals++;
          Log.info("SIGNAL_GENERATED",
              "mode", "SCALP",
              "symbol", s.symbol,
              "market", s.market,
              "side", s.side,
              "entry", s.entry,
              "stop", s.stop,
              "tp1", s.takeProfit,
              "tp2", s.takeProfit,
              "signalIndex", t,
              "score", s.score,
              "reason", s.reason);

          int entryIndex = -1;
          int entryDeadline = Math.min(n - 1, t + 1 + Config.SCALP_BACKTEST_MAX_BARS_AFTER_SIGNAL);
          for (int i = t + 1; i <= entryDeadline; i++) {
            Candle c = candles.get(i);
            boolean hit = s.side.equals("LONG") ? c.high >= s.entry : c.low <= s.entry;
            if (hit) {
              entryIndex = i;
              break;
            }
          }
          if (entryIndex < 0) {
            timeouts++;
            Log.info("BACKTEST_TRADE_CLOSED",
                "mode", "SCALP",
                "symbol", s.symbol,
                "market", s.market,
                "side", s.side,
                "entry", s.entry,
                "stop", s.stop,
                "tp1", s.takeProfit,
                "tp2", s.takeProfit,
                "pnl", 0.0,
                "rr", 0.0,
                "barsOpen", 0,
                "reason", "ENTRY_TIMEOUT");
            continue;
          }
          totalTriggered++;
          Log.info("BACKTEST_TRADE_EXECUTED",
              "mode", "SCALP",
              "symbol", s.symbol,
              "market", s.market,
              "side", s.side,
              "entry", s.entry,
              "stop", s.stop,
              "tp1", s.takeProfit,
              "tp2", s.takeProfit,
              "entryIndex", entryIndex,
              "signalIndex", t);

          int exitDeadline = Math.min(n - 1, entryIndex + Config.SCALP_BACKTEST_MAX_BARS_AFTER_SIGNAL);
          boolean resolved = false;
          for (int i = entryIndex; i <= exitDeadline; i++) {
            Candle c = candles.get(i);
            boolean tpHit = s.side.equals("LONG") ? c.high >= s.takeProfit : c.low <= s.takeProfit;
            boolean slHit = s.side.equals("LONG") ? c.low <= s.stop : c.high >= s.stop;

            if (tpHit && slHit) {
              ambiguous++;
              losses++;
              grossLossPct += lossPct(s);
              Log.info("BACKTEST_TRADE_CLOSED",
                  "mode", "SCALP",
                  "symbol", s.symbol,
                  "market", s.market,
                  "side", s.side,
                  "entry", s.entry,
                  "stop", s.stop,
                  "tp1", s.takeProfit,
                  "tp2", s.takeProfit,
                  "pnl", -lossPct(s),
                  "rr", -1.0,
                  "barsOpen", i - entryIndex + 1,
                  "reason", "AMBIGUOUS_STOP_PRIORITY");
              resolved = true;
              break;
            }
            if (tpHit) {
              wins++;
              grossWinPct += winPct(s);
              Log.info("BACKTEST_TRADE_CLOSED",
                  "mode", "SCALP",
                  "symbol", s.symbol,
                  "market", s.market,
                  "side", s.side,
                  "entry", s.entry,
                  "stop", s.stop,
                  "tp1", s.takeProfit,
                  "tp2", s.takeProfit,
                  "pnl", winPct(s),
                  "rr", scalpRiskMultiple(s.entry, s.stop, s.takeProfit),
                  "barsOpen", i - entryIndex + 1,
                  "reason", "TAKE_PROFIT");
              resolved = true;
              break;
            }
            if (slHit) {
              losses++;
              grossLossPct += lossPct(s);
              Log.info("BACKTEST_TRADE_CLOSED",
                  "mode", "SCALP",
                  "symbol", s.symbol,
                  "market", s.market,
                  "side", s.side,
                  "entry", s.entry,
                  "stop", s.stop,
                  "tp1", s.takeProfit,
                  "tp2", s.takeProfit,
                  "pnl", -lossPct(s),
                  "rr", -1.0,
                  "barsOpen", i - entryIndex + 1,
                  "reason", "STOP_LOSS");
              resolved = true;
              break;
            }
          }
          if (!resolved) {
            timeouts++;
            Log.info("BACKTEST_TRADE_CLOSED",
                "mode", "SCALP",
                "symbol", s.symbol,
                "market", s.market,
                "side", s.side,
                "entry", s.entry,
                "stop", s.stop,
                "tp1", s.takeProfit,
                "tp2", s.takeProfit,
                "pnl", 0.0,
                "rr", 0.0,
                "barsOpen", exitDeadline - entryIndex + 1,
                "reason", "EXIT_TIMEOUT");
          }
        }
      }

      int resolved = wins + losses;
      double winRate = resolved == 0 ? 0.0 : (wins * 100.0 / resolved);
      double triggerRate = totalSignals == 0 ? 0.0 : (totalTriggered * 100.0 / totalSignals);
      double profitFactor = grossLossPct == 0.0 ? 0.0 : (grossWinPct / grossLossPct);
      double expectancyPct = resolved == 0 ? 0.0 : ((grossWinPct - grossLossPct) / resolved);

      System.out.println("signals=" + totalSignals
          + " | triggered=" + totalTriggered
          + " | triggerRate=" + String.format(java.util.Locale.US, "%.2f%%", triggerRate));
      System.out.println("wins=" + wins
          + " | losses=" + losses
          + " | winRate=" + String.format(java.util.Locale.US, "%.2f%%", winRate)
          + " | ambiguous=" + ambiguous
          + " | timeouts=" + timeouts);
      System.out.println("grossWinPct=" + String.format(java.util.Locale.US, "%.2f%%", grossWinPct * 100.0)
          + " | grossLossPct=" + String.format(java.util.Locale.US, "%.2f%%", grossLossPct * 100.0)
          + " | profitFactor=" + String.format(java.util.Locale.US, "%.2f", profitFactor)
          + " | expectancyPerTrade=" + String.format(java.util.Locale.US, "%.3f%%", expectancyPct * 100.0));
    } finally {
      Config.BACKTEST_MODE = false;
    }
  }

  public static void runAdvanced(
      MarketApi api,
      List<String> symbols,
      String timeframe,
      int klineLimit,
      String market,
      boolean allowShort,
      int maxBarsInTrade
  ) throws Exception {
    Config.BACKTEST_MODE = true;
    try {
      BacktestReport report = new BacktestReport(market, timeframe, maxBarsInTrade);
      HistoricalDataLoader loader = new HistoricalDataLoader(api, timeframe, klineLimit, market.startsWith("FUTURES"));

      for (String symbol : symbols) {
        SymbolBacktestData data = loader.load(symbol);
        if (data == null || data.primaryCandles.size() < 220) {
          continue;
        }

        report.symbolUniverse.add(symbol);
        HistoricalMarketApi historicalApi = new HistoricalMarketApi(symbol, data);
        int warmupIndex = Math.max(200, firstClosedIndexWithEnoughContext(data.primaryCandles, timeframe));

        for (int i = warmupIndex; i < data.primaryCandles.size(); i++) {
          historicalApi.setCursor(i);
          report.totalCandlesScanned++;

          AdvancedAnalysisEngine engine = new AdvancedAnalysisEngine(historicalApi, symbol, allowShort);
          AdvancedAnalysisEngine.AnalysisResult analysis;
          try {
            analysis = engine.analyze(timeframe);
          } catch (Exception e) {
            Log.error("ERROR",
                "component", "Backtest",
                "mode", "ADVANCED",
                "operation", "analyze",
                "symbol", symbol,
                "timeframe", timeframe,
                "index", i,
                "exception", e.getClass().getSimpleName(),
                "message", e.getMessage());
            continue;
          }

          if (analysis == null) {
            continue;
          }

        report.regimeCandleBreakdown.merge(regimeKey(analysis), 1, Integer::sum);

        if ("NO TRADE".equals(analysis.signalType)) {
          report.totalNoTrade++;
          report.noTradeReasonBreakdown.merge(normalizeReason(analysis.invalidationReason), 1, Integer::sum);
          continue;
        }

        if (!matchesRequestedMarket(market, analysis.signalType)) {
          report.totalNoTrade++;
          report.noTradeReasonBreakdown.merge("MARKET_MISMATCH_" + safeSignalType(analysis.signalType), 1, Integer::sum);
          continue;
        }

          report.totalSignals++;
          report.signalTypeSignalBreakdown.merge(analysis.signalType, 1, Integer::sum);
          Log.info("SIGNAL_GENERATED",
              "mode", "ADVANCED",
              "symbol", symbol,
              "market", market,
              "signalType", analysis.signalType,
              "entry", analysis.entry,
              "stop", analysis.stopLoss,
              "tp1", analysis.tp1,
              "tp2", analysis.tp2,
              "score", analysis.totalScore,
              "reason", analysis.reasoning,
              "signalIndex", i);

          BacktestTrade trade = simulateTrade(
              symbol,
              analysis,
              data.primaryCandles,
              i,
              timeframe,
              maxBarsInTrade
          );
          applyFundingCashFlows(trade, data.fundingRates);
          if (trade.entryBarIndex >= 0) {
            Log.info("BACKTEST_TRADE_EXECUTED",
                "mode", "ADVANCED",
                "symbol", trade.symbol,
                "tradeId", trade.signalTime + "-" + trade.entryBarIndex,
                "signalType", trade.signalType,
                "entry", trade.entryPrice,
                "stop", trade.stopLoss,
                "tp1", trade.tp1,
                "tp2", trade.tp2,
                "entryBarIndex", trade.entryBarIndex,
                "signalTime", trade.signalTime,
                "entryTime", trade.entryTime);
          } else {
            report.recordUntriggeredSignal();
            continue;
          }
          Log.info("BACKTEST_TRADE_CLOSED",
              "mode", "ADVANCED",
              "symbol", trade.symbol,
              "tradeId", trade.signalTime + "-" + trade.entryBarIndex,
              "signalType", trade.signalType,
              "entry", trade.entryPrice,
              "stop", trade.stopLoss,
              "tp1", trade.tp1,
              "tp2", trade.tp2,
              "pnl", trade.pnl,
              "rr", trade.rr,
              "barsOpen", trade.durationBars,
              "reason", trade.outcome,
              "exitPrice", trade.exitPrice,
              "tp3Touched", trade.tp3Touched);
          report.recordTrade(trade);
          // One active position per symbol. Resume evaluation only after the
          // current trade has closed; this prevents overlapping duplicate trades.
          i = Math.max(i, trade.entryBarIndex + Math.max(trade.durationBars, 1) - 1);
        }
      }

      report.finalizePortfolio();
      report.print();
    } finally {
      Config.BACKTEST_MODE = false;
    }
  }

  private static boolean matchesRequestedMarket(String market, String signalType) {
    if (signalType == null || signalType.isBlank()) {
      return false;
    }
    if (market == null || market.isBlank() || "BOTH".equalsIgnoreCase(market)) {
      return true;
    }
    if ("FUTURES".equalsIgnoreCase(market)) {
      return signalType.startsWith("FUTURES ");
    }
    if ("SPOT".equalsIgnoreCase(market)) {
      return signalType.startsWith("SPOT ");
    }
    return false;
  }

  private static String normalizeReason(String reason) {
    if (reason == null || reason.isBlank()) {
      return "UNKNOWN";
    }

    String normalized = reason.trim().toLowerCase(Locale.ROOT);
    if (normalized.contains("trend conflict")) {
      return "TREND_CONFLICT";
    }
    if (normalized.contains("unclear")) {
      return "REGIME_UNCLEAR";
    }
    if (normalized.contains("volatile")) {
      return "REGIME_VOLATILE";
    }
    if (normalized.contains("range")) {
      return "REGIME_RANGE_FILTER";
    }
    if (normalized.contains("direction")) {
      return "REGIME_DIRECTION_CONFLICT";
    }
    if (normalized.contains("score")) {
      return "SCORE_TOO_LOW";
    }
    if (normalized.contains("aligned criteria")) {
      return "INSUFFICIENT_ALIGNED_CRITERIA";
    }
    if (normalized.contains("risk") || normalized.contains("rr")) {
      return "RR_TOO_LOW";
    }
    if (normalized.contains("entry")) {
      return "NO_VALID_ENTRY";
    }
    if (normalized.contains("breakout")) {
      return "NO_BREAKOUT";
    }
    if (normalized.contains("volume")) {
      return "VOLUME_FILTER";
    }
    if (normalized.contains("funding")) {
      return "FUNDING_FILTER";
    }
    if (normalized.contains("mark")) {
      return "MARK_PRICE_FILTER";
    }
    if (normalized.contains("regime")) {
      return "REGIME_OTHER";
    }

    String compact = reason.trim();
    int colonIndex = compact.indexOf(':');
    if (colonIndex >= 0) {
      compact = compact.substring(0, colonIndex).trim();
    }
    return compact.toUpperCase(Locale.ROOT);
  }

  private static String safeSignalType(String signalType) {
    if (signalType == null) {
      return "UNKNOWN";
    }
    String normalized = signalType.trim();
    if (normalized.isEmpty()) {
      return "UNKNOWN";
    }
    return normalized.toUpperCase(Locale.ROOT).replace(' ', '_');
  }

  private static int firstClosedIndexWithEnoughContext(List<Candle> primaryCandles, String timeframe) {
    long firstTime = primaryCandles.isEmpty() ? 0L : primaryCandles.get(0).openTime;
    long requiredMs = intervalToMillis("1d") * 60L;
    long targetCloseTime = firstTime + requiredMs;
    for (int i = 0; i < primaryCandles.size(); i++) {
      long closeTime = primaryCandles.get(i).openTime + intervalToMillis(timeframe);
      if (closeTime >= targetCloseTime) {
        return i;
      }
    }
    return primaryCandles.size();
  }

  private static BacktestTrade simulateTrade(
      String symbol,
      AdvancedAnalysisEngine.AnalysisResult analysis,
      List<Candle> candles,
      int signalIndex,
      String timeframe,
      int maxBarsInTrade
  ) {
    BacktestTrade trade = BacktestTrade.fromAnalysis(symbol, analysis, candles.get(signalIndex).openTime);
    int lastIndex = candles.size() - 1;
    int entryIndex = -1;
    double initialStopLoss = trade.stopLoss;
    double tp1R = riskMultiple(trade.entryPrice, initialStopLoss, trade.tp1, trade.direction);
    double tp2R = riskMultiple(trade.entryPrice, initialStopLoss, trade.tp2, trade.direction);
    int momentumWindowBars = 8;

    for (int i = signalIndex + 1; i <= Math.min(lastIndex, signalIndex + maxBarsInTrade); i++) {
      Candle candle = candles.get(i);
      if (entryTriggered(trade, candle)) {
        entryIndex = i;
        trade.entryTime = candle.openTime;
        trade.entryBarIndex = i;
        break;
      }
    }

    if (entryIndex < 0) {
      trade.outcome = TradeOutcome.EXPIRED;
      trade.exitTime = candles.get(Math.min(lastIndex, signalIndex + maxBarsInTrade)).openTime;
      trade.exitPrice = trade.entryPrice;
      trade.durationBars = Math.max(0, Math.min(lastIndex, signalIndex + maxBarsInTrade) - signalIndex);
      trade.realizedPnl = 0.0;
      trade.remainingPnl = 0.0;
      trade.pnl = 0.0;
      trade.rr = 0.0;
      return trade;
    }

    for (int i = entryIndex; i <= Math.min(lastIndex, entryIndex + maxBarsInTrade); i++) {
      Candle candle = candles.get(i);
      boolean tp1Hit = hitsLevel(trade.direction, candle, trade.tp1);
      boolean tp2Hit = hitsLevel(trade.direction, candle, trade.tp2);
      boolean tp3Hit = hitsLevel(trade.direction, candle, trade.tp3);
      boolean stopHit = stopHit(trade, candle);

      if (!trade.tp1Touched) {
        if (stopHit) {
          trade.outcome = TradeOutcome.LOSS;
          trade.exitTime = candle.openTime;
          trade.exitPrice = initialStopLoss;
          trade.durationBars = i - entryIndex + 1;
          trade.realizedPnl = 0.0;
          trade.remainingPnl = 0.0;
          trade.pnl = pnlPct(trade.entryPrice, initialStopLoss, trade.direction) - transactionCostPct();
          trade.rr = -1.0;
          return trade;
        }

        if (tp1Hit) {
          trade.tp1Touched = true;
          trade.partialTaken = true;
          trade.movedToBreakEven = true;
          trade.realizedPnl = pnlPct(trade.entryPrice, trade.tp1, trade.direction) * 0.5;
          trade.stopLoss = trade.entryPrice;

          if (tp2Hit) {
            trade.tp2Touched = true;
            if (tp3Hit) {
              trade.tp3Touched = true;
            }
            trade.outcome = TradeOutcome.WIN;
            trade.exitTime = candle.openTime;
            trade.exitPrice = trade.tp2;
            trade.durationBars = i - entryIndex + 1;
            trade.remainingPnl = pnlPct(trade.entryPrice, trade.tp2, trade.direction) * 0.5;
            trade.pnl = trade.realizedPnl + trade.remainingPnl - transactionCostPct();
            trade.rr = (tp1R * 0.5) + (tp2R * 0.5);
            return trade;
          }
          continue;
        }

        if (hasInsufficientMomentum(trade, candles, entryIndex, i, momentumWindowBars)) {
          trade.outcome = TradeOutcome.EXPIRED;
          trade.exitTime = candle.openTime;
          trade.exitPrice = candle.close;
          trade.durationBars = i - entryIndex + 1;
          trade.realizedPnl = 0.0;
          trade.remainingPnl = pnlPct(trade.entryPrice, candle.close, trade.direction);
          trade.pnl = trade.remainingPnl - transactionCostPct();
          trade.rr = riskMultiple(trade.entryPrice, initialStopLoss, candle.close, trade.direction);
          return trade;
        }

        continue;
      }

      if (tp1Hit) {
        trade.tp1Touched = true;
      }
      // With OHLC data the intrabar path is unknown. If both the break-even
      // stop and a target are inside the same candle, use the conservative
      // stop-first assumption instead of crediting TP2.
      if (stopHit) {
        trade.breakEvenExit = true;
        trade.outcome = TradeOutcome.BREAKEVEN;
        trade.exitTime = candle.openTime;
        trade.exitPrice = trade.entryPrice;
        trade.durationBars = i - entryIndex + 1;
        trade.remainingPnl = 0.0;
        trade.pnl = trade.realizedPnl - transactionCostPct();
        trade.rr = tp1R * 0.5;
        return trade;
      }
      if (tp2Hit) {
        trade.tp2Touched = true;
        if (tp3Hit) {
          trade.tp3Touched = true;
        }
        trade.outcome = TradeOutcome.WIN;
        trade.exitTime = candle.openTime;
        trade.exitPrice = trade.tp2;
        trade.durationBars = i - entryIndex + 1;
        trade.remainingPnl = pnlPct(trade.entryPrice, trade.tp2, trade.direction) * 0.5;
        trade.pnl = trade.realizedPnl + trade.remainingPnl - transactionCostPct();
        trade.rr = (tp1R * 0.5) + (tp2R * 0.5);
        return trade;
      }
      if (tp3Hit) {
        trade.tp3Touched = true;
      }
    }

    if (entryIndex + maxBarsInTrade <= lastIndex) {
      Candle expiry = candles.get(entryIndex + maxBarsInTrade);
      trade.outcome = TradeOutcome.EXPIRED;
      trade.exitTime = expiry.openTime;
      trade.exitPrice = expiry.close;
      trade.durationBars = maxBarsInTrade;
      trade.remainingPnl = pnlPct(trade.entryPrice, expiry.close, trade.direction) * (trade.partialTaken ? 0.5 : 1.0);
      trade.pnl = trade.realizedPnl + trade.remainingPnl - transactionCostPct();
      trade.rr = trade.partialTaken
          ? (tp1R * 0.5) + (riskMultiple(trade.entryPrice, initialStopLoss, expiry.close, trade.direction) * 0.5)
          : riskMultiple(trade.entryPrice, initialStopLoss, expiry.close, trade.direction);
      return trade;
    }

    Candle last = candles.get(lastIndex);
    trade.outcome = TradeOutcome.OPEN;
    trade.exitTime = last.openTime;
    trade.exitPrice = last.close;
    trade.durationBars = Math.max(1, lastIndex - entryIndex + 1);
    trade.remainingPnl = pnlPct(trade.entryPrice, last.close, trade.direction) * (trade.partialTaken ? 0.5 : 1.0);
    trade.pnl = trade.realizedPnl + trade.remainingPnl - transactionCostPct();
    trade.rr = trade.partialTaken
        ? (tp1R * 0.5) + (riskMultiple(trade.entryPrice, initialStopLoss, last.close, trade.direction) * 0.5)
        : riskMultiple(trade.entryPrice, initialStopLoss, last.close, trade.direction);
    return trade;
  }

  static void applyFundingCashFlows(BacktestTrade trade, NavigableMap<Long, Double> fundingRates) {
    if (trade == null || fundingRates == null || fundingRates.isEmpty() ||
        trade.entryTime <= 0L || trade.exitTime <= trade.entryTime) {
      return;
    }
    double fundingPnlPct = 0.0;
    for (double rate : fundingRates.subMap(trade.entryTime, false, trade.exitTime, true).values()) {
      // Positive funding: longs pay shorts. Negative funding reverses the cash flow.
      fundingPnlPct += trade.direction.isLong() ? -rate : rate;
    }
    trade.fundingPnl = fundingPnlPct;
    trade.pnl += fundingPnlPct;
  }

  private static boolean hasInsufficientMomentum(
      BacktestTrade trade,
      List<Candle> candles,
      int entryIndex,
      int currentIndex,
      int momentumWindowBars
  ) {
    if (trade == null || candles == null || entryIndex < 0 || currentIndex < entryIndex) {
      return false;
    }
    if (trade.tp1Touched) {
      return false;
    }
    int barsSinceEntry = currentIndex - entryIndex + 1;
    if (barsSinceEntry < momentumWindowBars) {
      return false;
    }

    double tp1Distance = Math.abs(trade.tp1 - trade.entryPrice);
    if (tp1Distance <= 0.0) {
      return false;
    }

    double maxFavorableExcursion = 0.0;
    for (int i = entryIndex; i <= currentIndex; i++) {
      Candle candle = candles.get(i);
      double favorableMove = trade.direction == Direction.LONG
          ? (candle.high - trade.entryPrice)
          : (trade.entryPrice - candle.low);
      if (favorableMove > maxFavorableExcursion) {
        maxFavorableExcursion = favorableMove;
      }
    }

    return maxFavorableExcursion < (tp1Distance * 0.35);
  }

  private static boolean entryTriggered(BacktestTrade trade, Candle candle) {
    if (trade.direction == Direction.LONG) {
      return candle.high >= trade.entryPrice;
    }
    if (trade.direction == Direction.SHORT) {
      return candle.low <= trade.entryPrice;
    }
    return false;
  }

  private static boolean stopHit(BacktestTrade trade, Candle candle) {
    if (trade.direction == Direction.LONG) {
      return candle.low <= trade.stopLoss;
    }
    if (trade.direction == Direction.SHORT) {
      return candle.high >= trade.stopLoss;
    }
    return false;
  }

  private static boolean hitsLevel(Direction direction, Candle candle, double level) {
    if (direction == null || direction.isNeutral() || level <= 0.0) {
      return false;
    }
    if (direction == Direction.LONG) {
      return candle.high >= level;
    }
    return candle.low <= level;
  }

  private static boolean targetHit(BacktestTrade trade, Candle candle) {
    if (trade.direction == Direction.LONG) {
      return candle.high >= trade.tp2;
    }
    if (trade.direction == Direction.SHORT) {
      return candle.low <= trade.tp2;
    }
    return false;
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

  private static String regimeKey(AdvancedAnalysisEngine.AnalysisResult analysis) {
    if (analysis == null || analysis.regime == null) return "UNKNOWN";
    return analysis.regime.regime.name() + ":" + analysis.regime.direction.sideLabel();
  }

  private static double winPct(Signal s) {
    double cost = Config.BACKTEST_SPREAD_SLIPPAGE_PCT * 2;
    double gross = s.side.equals("LONG")
        ? (s.takeProfit - s.entry) / s.entry
        : (s.entry - s.takeProfit) / s.entry;
    return Math.max(0, gross - cost);
  }

  private static double lossPct(Signal s) {
    double cost = Config.BACKTEST_SPREAD_SLIPPAGE_PCT * 2;
    double gross = s.side.equals("LONG")
        ? (s.entry - s.stop) / s.entry
        : (s.stop - s.entry) / s.entry;
    return gross + cost;
  }

  private static double scalpRiskMultiple(double entry, double stop, double target) {
    double risk = Math.abs(entry - stop);
    if (risk <= 0.0) return 0.0;
    return Math.abs(target - entry) / risk;
  }

  private static long intervalToMillis(String interval) {
    if (interval.endsWith("m")) {
      return Long.parseLong(interval.substring(0, interval.length() - 1)) * 60_000L;
    }
    if (interval.endsWith("h")) {
      return Long.parseLong(interval.substring(0, interval.length() - 1)) * 3_600_000L;
    }
    if (interval.endsWith("d")) {
      return Long.parseLong(interval.substring(0, interval.length() - 1)) * 86_400_000L;
    }
    throw new IllegalArgumentException("Unsupported interval: " + interval);
  }

  enum TradeOutcome {
    WIN,
    LOSS,
    BREAKEVEN,
    OPEN,
    EXPIRED
  }

  static final class BacktestTrade {
    String symbol;
    String signalType;
    Direction direction;
    long signalTime;
    long entryTime;
    double entryPrice;
    double stopLoss;
    double initialStopLoss;
    double tp1;
    double tp2;
    double tp3;
    long exitTime;
    double exitPrice;
    TradeOutcome outcome;
    double pnl;
    double rr;
    String regime;
    int score;
    String reasoning;
    int durationBars;
    int entryBarIndex;
    boolean tp1Touched;
    boolean tp2Touched;
    boolean tp3Touched;
    boolean movedToBreakEven;
    boolean breakEvenExit;
    double realizedPnl;
    double remainingPnl;
    double fundingPnl;
    boolean partialTaken;

    static BacktestTrade fromAnalysis(String symbol, AdvancedAnalysisEngine.AnalysisResult analysis, long signalTime) {
      BacktestTrade trade = new BacktestTrade();
      trade.symbol = symbol;
      trade.signalType = analysis.signalType;
      trade.direction = analysis.intendedDirection;
      trade.signalTime = signalTime;
      trade.entryTime = 0L;
      trade.entryPrice = analysis.entry;
      trade.stopLoss = analysis.stopLoss;
      trade.initialStopLoss = analysis.stopLoss;
      trade.tp1 = analysis.tp1;
      trade.tp2 = analysis.tp2;
      trade.tp3 = analysis.tp3;
      trade.exitTime = 0L;
      trade.exitPrice = 0.0;
      trade.outcome = TradeOutcome.OPEN;
      trade.pnl = 0.0;
      trade.rr = 0.0;
      trade.regime = regimeKey(analysis);
      trade.score = analysis.totalScore;
      trade.reasoning = analysis.reasoning;
      trade.durationBars = 0;
      trade.entryBarIndex = -1;
      trade.tp1Touched = false;
      trade.tp2Touched = false;
      trade.tp3Touched = false;
      trade.movedToBreakEven = false;
      trade.breakEvenExit = false;
      trade.realizedPnl = 0.0;
      trade.remainingPnl = 0.0;
      trade.fundingPnl = 0.0;
      trade.partialTaken = false;
      return trade;
    }
  }

  static final class BacktestReport {
    private final String market;
    private final String timeframe;
    private final int maxBarsInTrade;
    long totalCandlesScanned;
    long totalSignals;
    long totalNoTrade;
    long totalExecutedTrades;
    long untriggeredSignals;
    long portfolioRiskRejected;
    long wins;
    long losses;
    long breakEvenCount;
    long expired;
    long openTrades;
    double totalR;
    double netPnlPct;
    double grossWinsPct;
    double grossLossesPct;
    long totalTradeDurationBars;
    double peakEquity;
    double equity;
    double maxDrawdown;
    double maxDrawdownPct;
    long tp1Hit;
    long tp2Hit;
    long tp3Hit;
    final Set<String> symbolUniverse = new LinkedHashSet<>();
    final Map<String, Integer> noTradeReasonBreakdown = new TreeMap<>();
    final Map<String, Integer> signalTypeSignalBreakdown = new TreeMap<>();
    final Map<String, Integer> signalTypeExecutedBreakdown = new TreeMap<>();
    final Map<String, Integer> symbolExecutedBreakdown = new TreeMap<>();
    final Map<String, Double> symbolPnl = new TreeMap<>();
    final Map<String, Integer> symbolTrades = new TreeMap<>();
    final Map<String, Integer> regimeCandleBreakdown = new TreeMap<>();
    final Map<String, Integer> regimeExecutedTradeBreakdown = new TreeMap<>();
    final List<BacktestTrade> candidateTrades = new ArrayList<>();
    final List<BacktestTrade> acceptedTrades = new ArrayList<>();

    BacktestReport(String market, String timeframe, int maxBarsInTrade) {
      this.market = market;
      this.timeframe = timeframe;
      this.maxBarsInTrade = maxBarsInTrade;
      this.peakEquity = 0.0;
      this.equity = 1.0;
      this.peakEquity = 1.0;
      this.maxDrawdown = 0.0;
      this.maxDrawdownPct = 0.0;
    }

    void recordTrade(BacktestTrade trade) {
      if (trade == null) return;
      candidateTrades.add(trade);
    }

    void finalizePortfolio() {
      acceptedTrades.clear();
      List<BacktestTrade> byEntry = new ArrayList<>(candidateTrades);
      byEntry.sort(Comparator.comparingLong(t -> t.entryTime));
      PriorityQueue<BacktestTrade> active = new PriorityQueue<>(Comparator.comparingLong(t -> t.exitTime));
      int maxConcurrentPositions = Math.max(1,
          (int) Math.floor(Config.BACKTEST_MAX_OPEN_RISK / Config.BACKTEST_RISK_PER_TRADE));

      for (BacktestTrade trade : byEntry) {
        while (!active.isEmpty() && active.peek().exitTime <= trade.entryTime) {
          active.poll();
        }
        if (active.size() >= maxConcurrentPositions) {
          portfolioRiskRejected++;
          continue;
        }
        acceptedTrades.add(trade);
        active.add(trade);
      }

      acceptedTrades.sort(Comparator.comparingLong(t -> t.exitTime));
      for (BacktestTrade trade : acceptedTrades) {
        aggregateAcceptedTrade(trade);
      }
    }

    private void aggregateAcceptedTrade(BacktestTrade trade) {
      totalExecutedTrades++;
      symbolExecutedBreakdown.merge(trade.symbol, 1, Integer::sum);
      signalTypeExecutedBreakdown.merge(trade.signalType, 1, Integer::sum);
      double netR = netRiskMultiple(trade);
      double portfolioReturn = netR * Config.BACKTEST_RISK_PER_TRADE;
      symbolPnl.merge(trade.symbol, portfolioReturn, Double::sum);
      symbolTrades.merge(trade.symbol, 1, Integer::sum);
      regimeExecutedTradeBreakdown.merge(trade.regime, 1, Integer::sum);
      totalTradeDurationBars += trade.durationBars;

      if (trade.tp1Touched) tp1Hit++;
      if (trade.tp2Touched) tp2Hit++;
      if (trade.tp3Touched) tp3Hit++;

      switch (trade.outcome) {
        case WIN -> wins++;
        case LOSS -> losses++;
        case BREAKEVEN -> breakEvenCount++;
        case EXPIRED -> expired++;
        case OPEN -> openTrades++;
      }

      totalR += netR;
      netPnlPct += portfolioReturn;
      if (portfolioReturn > 0) grossWinsPct += portfolioReturn;
      // Profit factor is based on every net losing trade, including costs on
      // breakeven/expired outcomes, not only trades labelled LOSS.
      if (portfolioReturn < 0) grossLossesPct += Math.abs(portfolioReturn);

      equity *= Math.max(0.0, 1.0 + portfolioReturn);
      peakEquity = Math.max(peakEquity, equity);
      double drawdown = peakEquity - equity;
      maxDrawdown = Math.max(maxDrawdown, drawdown);
      if (peakEquity > 0.0) {
        maxDrawdownPct = Math.max(maxDrawdownPct, drawdown / peakEquity);
      }
    }

    private double netRiskMultiple(BacktestTrade trade) {
      if (trade == null || trade.entryPrice <= 0.0) return 0.0;
      double riskPct = Math.abs(trade.entryPrice - trade.initialStopLoss) / trade.entryPrice;
      if (riskPct <= 0.0) return 0.0;
      return trade.pnl / riskPct;
    }

    void recordUntriggeredSignal() {
      untriggeredSignals++;
    }

    void print() {
      double winRate = (wins + losses) == 0 ? 0.0 : wins * 100.0 / (wins + losses);
      double breakEvenRate = totalExecutedTrades == 0 ? 0.0 : breakEvenCount * 100.0 / totalExecutedTrades;
      double avgR = totalExecutedTrades == 0 ? 0.0 : totalR / totalExecutedTrades;
      double profitFactor = grossLossesPct == 0.0 ? 0.0 : grossWinsPct / grossLossesPct;
      double avgDuration = totalExecutedTrades == 0 ? 0.0 : (double) totalTradeDurationBars / totalExecutedTrades;
      double tp1Rate = totalExecutedTrades == 0 ? 0.0 : tp1Hit * 100.0 / totalExecutedTrades;
      double tp2Rate = totalExecutedTrades == 0 ? 0.0 : tp2Hit * 100.0 / totalExecutedTrades;
      double tp3Rate = totalExecutedTrades == 0 ? 0.0 : tp3Hit * 100.0 / totalExecutedTrades;
      double avgWin = wins == 0 ? 0.0 : grossWinsPct * 100.0 / wins;
      double avgLoss = losses == 0 ? 0.0 : grossLossesPct * 100.0 / losses;

      System.out.println();
      System.out.println("============================================================");
      System.out.println("BACKTEST REPORT");
      System.out.println("============================================================");
      System.out.println("Market=" + market + " | Timeframe=" + timeframe + " | Symbols=" + symbolUniverse.size() + " | MaxBarsInTrade=" + maxBarsInTrade);
      System.out.println("Total candles scanned=" + totalCandlesScanned);
      System.out.println("Total signals=" + totalSignals);
      System.out.println("Total no-trade=" + totalNoTrade);
      System.out.println("Total executed trades=" + totalExecutedTrades);
      System.out.println("Untriggered signals=" + untriggeredSignals);
      System.out.println("Portfolio risk rejected=" + portfolioRiskRejected);
      System.out.println("Wins=" + wins + " | Losses=" + losses + " | Breakeven=" + breakEvenCount + " | Expired=" + expired + " | Open=" + openTrades);
      System.out.println(String.format(Locale.US, "Win rate=%.2f%% | Average R=%.3f | Compounded PnL=%.2f%% | Profit factor=%.2f",
          winRate, avgR, (equity - 1.0) * 100.0, profitFactor));
      System.out.println(String.format(Locale.US, "Max drawdown=%.2f%% | Average trade duration=%.2f bars",
          maxDrawdownPct * 100.0, avgDuration));
      System.out.println(String.format(Locale.US, "Breakeven rate=%.2f%%",
          breakEvenRate));
      System.out.println(String.format(Locale.US, "Avg Win=%.2f%% | Avg Loss=%.2f%%",
          avgWin, avgLoss));
      System.out.println();
      printTpHitRates(tp1Rate, tp2Rate, tp3Rate);
      printSymbolPerformance();
      printTimeSegments();
      printBreakdown("No Trade Reasons", noTradeReasonBreakdown);
      printBreakdown("By Signal Type (Signals)", signalTypeSignalBreakdown);
      printBreakdown("By Signal Type (Executed Trades)", signalTypeExecutedBreakdown);
      printBreakdown("By Symbol (Executed Trades)", symbolExecutedBreakdown);
      printBreakdown("By Regime (Candles)", regimeCandleBreakdown);
      printBreakdown("By Regime (Executed Trades)", regimeExecutedTradeBreakdown);
      System.out.println("============================================================");
    }

    private void printTimeSegments() {
      System.out.println("Time Segments (chronological 60/20/20):");
      if (acceptedTrades.isEmpty()) {
        System.out.println("  - none");
        System.out.println();
        return;
      }
      long min = acceptedTrades.stream().mapToLong(t -> t.entryTime).min().orElse(0L);
      long max = acceptedTrades.stream().mapToLong(t -> t.entryTime).max().orElse(min);
      long span = Math.max(1L, max - min);
      long validationStart = min + Math.round(span * 0.60);
      long outOfSampleStart = min + Math.round(span * 0.80);
      Segment development = new Segment("DEVELOPMENT");
      Segment validation = new Segment("VALIDATION");
      Segment outOfSample = new Segment("OUT_OF_SAMPLE");
      for (BacktestTrade trade : acceptedTrades) {
        if (trade.entryTime < validationStart) development.add(trade);
        else if (trade.entryTime < outOfSampleStart) validation.add(trade);
        else outOfSample.add(trade);
      }
      development.print();
      validation.print();
      outOfSample.print();
      System.out.println();
    }

    private final class Segment {
      final String name;
      int trades;
      double sumR;
      double winsR;
      double lossesR;

      Segment(String name) { this.name = name; }

      void add(BacktestTrade trade) {
        double r = netRiskMultiple(trade);
        trades++;
        sumR += r;
        if (r > 0) winsR += r;
        if (r < 0) lossesR += Math.abs(r);
      }

      void print() {
        double expectancy = trades == 0 ? 0.0 : sumR / trades;
        double pf = lossesR == 0.0 ? 0.0 : winsR / lossesR;
        System.out.println(String.format(Locale.US,
            "  %s -> trades=%d | expectancy=%.3fR | PF=%.2f | sum=%.2fR",
            name, trades, expectancy, pf, sumR));
      }
    }

    private void printBreakdown(String title, Map<String, Integer> map) {
      System.out.println(title + ":");
      if (map.isEmpty()) {
        System.out.println("  - none");
        return;
      }
      for (Map.Entry<String, Integer> entry : map.entrySet()) {
        System.out.println("  - " + entry.getKey() + ": " + entry.getValue());
      }
      System.out.println();
    }

    private void printTpHitRates(double tp1Rate, double tp2Rate, double tp3Rate) {
      System.out.println("TP Hit Rates:");
      System.out.println(String.format(Locale.US, "  TP1: %.2f%%", tp1Rate));
      System.out.println(String.format(Locale.US, "  TP2: %.2f%%", tp2Rate));
      System.out.println(String.format(Locale.US, "  TP3: %.2f%%", tp3Rate));
      System.out.println();
    }

    private void printSymbolPerformance() {
      System.out.println("By Symbol Performance:");
      if (symbolTrades.isEmpty()) {
        System.out.println("  - none");
        System.out.println();
        return;
      }
      for (Map.Entry<String, Integer> entry : symbolTrades.entrySet()) {
        String symbol = entry.getKey();
        int trades = entry.getValue();
        double pnlPct = symbolPnl.getOrDefault(symbol, 0.0) * 100.0;
        System.out.println(String.format(Locale.US, "  %s -> trades: %d | pnl: %.2f%%", symbol, trades, pnlPct));
      }
      System.out.println();
    }
  }

  static final class HistoricalDataLoader {
    private final MarketApi api;
    private final String primaryTimeframe;
    private final int limit;
    private final boolean futuresMode;

    HistoricalDataLoader(MarketApi api, String primaryTimeframe, int limit, boolean futuresMode) {
      this.api = api;
      this.primaryTimeframe = primaryTimeframe;
      this.limit = limit;
      this.futuresMode = futuresMode;
    }

    SymbolBacktestData load(String symbol) throws Exception {
      Map<String, List<Candle>> series = new HashMap<>();
      String[] intervals = {"1d", "4h", "1h", "15m", "5m"};
      long primarySpanMs = (long) Math.max(limit, 1) * intervalToMillis(primaryTimeframe);
      for (String interval : intervals) {
        int intervalLimit = requiredCandlesForSpan(primarySpanMs, intervalToMillis(interval));
        series.put(symbol + "|" + interval, fetchHistoricalKlines(symbol, interval, intervalLimit));
      }
      series.put("BTCUSDT|1h", fetchHistoricalKlines("BTCUSDT", "1h", requiredCandlesForSpan(primarySpanMs, intervalToMillis("1h"))));
      series.put("ETHUSDT|1h", fetchHistoricalKlines("ETHUSDT", "1h", requiredCandlesForSpan(primarySpanMs, intervalToMillis("1h"))));

      NavigableMap<Long, Double> funding = new TreeMap<>();
      if (futuresMode && api instanceof BinanceFuturesApi futuresApi) {
        try {
          for (double[] row : futuresApi.fetchFundingRateHistory(symbol, Math.min(limit, 1000))) {
            funding.put((long) row[0], row[1]);
          }
        } catch (Exception e) {
          Log.error("ERROR",
              "component", "Backtest",
              "mode", "ADVANCED",
              "operation", "fetchFundingRateHistory",
              "symbol", symbol,
              "exception", e.getClass().getSimpleName(),
              "message", e.getMessage());
        }
      }

      return new SymbolBacktestData(symbol, primaryTimeframe, series.get(symbol + "|" + primaryTimeframe), series, funding);
    }

    private List<Candle> fetchHistoricalKlines(String symbol, String interval, int totalLimit) throws Exception {
      int perRequestLimit = 1000;
      int remaining = Math.max(totalLimit, 1);
      Long endTimeExclusive = null;
      List<Candle> merged = new ArrayList<>();

      while (remaining > 0) {
        int batchSize = Math.min(remaining, perRequestLimit);
        List<Candle> batch = api.fetchKlines(symbol, interval, batchSize, endTimeExclusive);
        if (batch == null || batch.isEmpty()) {
          break;
        }

        merged.addAll(0, batch);
        remaining -= batch.size();

        long earliestOpenTime = batch.get(0).openTime;
        endTimeExclusive = earliestOpenTime;

        if (batch.size() < batchSize) {
          break;
        }
      }

      return deduplicateCandles(merged, totalLimit);
    }

    private List<Candle> deduplicateCandles(List<Candle> candles, int maxSize) {
      if (candles.isEmpty()) return candles;
      LinkedHashMap<Long, Candle> unique = new LinkedHashMap<>();
      for (Candle candle : candles) {
        unique.put(candle.openTime, candle);
      }
      List<Candle> out = new ArrayList<>(unique.values());
      out.sort(Comparator.comparingLong(c -> c.openTime));
      if (out.size() > maxSize) {
        return new ArrayList<>(out.subList(out.size() - maxSize, out.size()));
      }
      return out;
    }

    private int requiredCandlesForSpan(long spanMs, long intervalMs) {
      long candles = (long) Math.ceil((double) spanMs / (double) intervalMs);
      return (int) Math.max(260L, candles + 10L);
    }
  }

  static final class SymbolBacktestData {
    final String symbol;
    final String primaryTimeframe;
    final List<Candle> primaryCandles;
    final Map<String, List<Candle>> candlesByKey;
    final NavigableMap<Long, Double> fundingRates;

    SymbolBacktestData(
        String symbol,
        String primaryTimeframe,
        List<Candle> primaryCandles,
        Map<String, List<Candle>> candlesByKey,
        NavigableMap<Long, Double> fundingRates
    ) {
      this.symbol = symbol;
      this.primaryTimeframe = primaryTimeframe;
      this.primaryCandles = primaryCandles == null ? List.of() : primaryCandles;
      this.candlesByKey = candlesByKey;
      this.fundingRates = fundingRates;
    }
  }

  static final class HistoricalMarketApi implements MarketApi, FuturesDataProvider {
    private final String symbol;
    private final SymbolBacktestData data;
    private int cursor;

    HistoricalMarketApi(String symbol, SymbolBacktestData data) {
      this.symbol = symbol;
      this.data = data;
      this.cursor = 0;
    }

    void setCursor(int cursor) {
      this.cursor = Math.max(0, cursor);
    }

    @Override
    public Set<String> fetchUsdtSymbols() {
      return Set.of(symbol, "BTCUSDT", "ETHUSDT");
    }

    @Override
    public List<String> fetchTopByQuoteVolume(Set<String> allowed, int topN, double minPrice) {
      return new ArrayList<>(allowed).subList(0, Math.min(topN, allowed.size()));
    }

    @Override
    public Map<String, BookTicker> fetchBookTickers(Collection<String> symbols) {
      return Collections.emptyMap();
    }

    @Override
    public List<Candle> fetchKlines(String requestedSymbol, String interval, int limit) {
      String key = requestedSymbol + "|" + interval;
      List<Candle> base = data.candlesByKey.get(key);
      if (base == null || base.isEmpty()) {
        return Collections.emptyList();
      }

      long signalCloseTime = data.primaryCandles.get(Math.min(cursor, data.primaryCandles.size() - 1)).openTime +
          intervalToMillis(data.primaryTimeframe);
      long intervalMs = intervalToMillis(interval);

      List<Candle> closed = new ArrayList<>();
      for (Candle candle : base) {
        if (candle.openTime + intervalMs <= signalCloseTime) {
          closed.add(candle);
        } else {
          break;
        }
      }

      if (closed.isEmpty()) {
        return Collections.emptyList();
      }

      int from = Math.max(0, closed.size() - Math.max(limit - 1, 1));
      List<Candle> out = new ArrayList<>(closed.subList(from, closed.size()));
      Candle lastClosed = out.get(out.size() - 1);
      long syntheticOpenTime = lastClosed.openTime + intervalMs;
      out.add(new Candle(syntheticOpenTime, lastClosed.close, lastClosed.close, lastClosed.close, lastClosed.close, 0.0));
      return out;
    }

    @Override
    public FuturesData fetchFuturesData(String requestedSymbol) {
      List<Candle> candles = data.candlesByKey.get(requestedSymbol + "|" + data.primaryTimeframe);
      if (candles == null || candles.isEmpty()) {
        return new FuturesData(requestedSymbol, 0.0, 0L, 0.0, 0.0, 0.0, 0.0);
      }
      Candle current = candles.get(Math.min(cursor, candles.size() - 1));
      long signalCloseTime = current.openTime + intervalToMillis(data.primaryTimeframe);
      Map.Entry<Long, Double> fundingEntry = data.fundingRates.floorEntry(signalCloseTime);
      double fundingRate = fundingEntry != null ? fundingEntry.getValue() : 0.0;
      double markPrice = current.close;
      double lastPrice = current.close;
      return new FuturesData(requestedSymbol, fundingRate, fundingEntry != null ? fundingEntry.getKey() : 0L, markPrice, lastPrice, 0.0, 0.0);
    }
  }

  private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
      .withZone(ZoneId.of("UTC"));
}
