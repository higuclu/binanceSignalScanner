package app;

import app.config.*;
import app.domain.model.*;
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
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.*;

public class Main {

  public static void main(String[] args) throws Exception {
    Mode mode = Mode.fromArgs(args);
    String paper = argOrEnv(args, "--paper", "PAPER");
    boolean paperOnce = isTruthy(argOrEnv(args, "--paper-once", "PAPER_ONCE"));
    String paperMarketArg = argOrEnv(args, "--paper-market", "PAPER_MARKET");
    String backtest = argOrEnv(args, "--backtest", "BACKTEST");
    String singleSymbol = argOrEnv(args, "--symbol", "SYMBOL");
    String multiSymbols = argOrEnv(args, "--symbols", "SYMBOLS");
    Integer limitOverride = argIntOrEnv(args, "--limit", "BACKTEST_LIMIT");
    String report = argOrEnv(args, "--report", "REPORT");
    String logPath = argOrEnv(args, "--log", "LOG_PATH");
    String backtestMarket = argOrEnv(args, "--market", "BACKTEST_MARKET");
    String timeframeOverride = argOrEnv(args, "--timeframe", "BACKTEST_TIMEFRAME");
    Integer maxBarsInTrade = argIntOrEnv(args, "--max-bars", "BACKTEST_MAX_BARS");
    Integer universeSizeArg = argIntOrEnv(args, "--universe-size", "UNIVERSE_SIZE");

    // Explicit CLI symbol selection overrides SYMBOL/SYMBOLS values from .env.
    if (argValue(args, "--symbol") != null && argValue(args, "--symbols") == null) {
      multiSymbols = null;
    } else if (argValue(args, "--symbols") != null) {
      singleSymbol = null;
    }

    MarketApi futuresApi = new BinanceFuturesApi(Config.FUTURES_BASE);
    MarketApi spotApi = new BinanceSpotApi(Config.SPOT_BASE);
    var futuresContext = new MarketContext(futuresApi);
    var futuresMtf = new MultiTimeframe(futuresApi);
    var spotContext = new MarketContext(spotApi);
    var spotMtf = new MultiTimeframe(spotApi);
    var telegram = new TelegramNotifier();

    if (report != null && report.equalsIgnoreCase("signals")) {
      String path = (logPath == null || logPath.isBlank()) ? Config.LOG_PATH : logPath;
      SignalReport.run(path);
      return;
    }
    if (report != null && report.equalsIgnoreCase("paper")) {
      String reportMarket = paperMarketArg == null || paperMarketArg.isBlank()
          ? "FUTURES" : paperMarketArg.trim().toUpperCase(Locale.ROOT);
      PaperPerformanceReport.run(
          new PaperTradeStore(PaperRuntimePaths.state(reportMarket)),
          PaperRuntimePaths.health(reportMarket));
      return;
    }

    // An explicit backtest request must take precedence over PAPER=true in .env.
    if (backtest == null && isTruthy(paper)) {
      String paperMarket = paperMarketArg == null || paperMarketArg.isBlank()
          ? "FUTURES" : paperMarketArg.trim().toUpperCase(Locale.ROOT);
      try (SingleInstanceLock ignored = SingleInstanceLock.acquire(
          PaperRuntimePaths.lock(paperMarket))) {
      Log.setFilePath(PaperRuntimePaths.log(paperMarket));
      String timeframe = timeframeOverride != null && !timeframeOverride.isBlank()
          ? timeframeOverride.trim()
          : Config.ADVANCED_INTERVAL;
      int maxBars = maxBarsInTrade != null ? maxBarsInTrade : Config.SCALP_BACKTEST_MAX_BARS_AFTER_SIGNAL;
      List<String> targets = parseSymbols(multiSymbols);
      if (targets.isEmpty() && singleSymbol != null && !singleSymbol.isBlank()) {
        targets = List.of(singleSymbol.trim().toUpperCase(Locale.ROOT));
      }
      if (targets.isEmpty()) {
        targets = "SPOT".equals(paperMarket)
            ? new SpotUniverseSelector(spotApi).select(Config.TOP_N_BY_QUOTE_VOLUME)
            : new FuturesUniverseSelector(futuresApi).select(
                universeSizeArg != null ? universeSizeArg : 15);
      }

      boolean paperFutures = "FUTURES".equals(paperMarket);
      MarketApi paperApi = paperFutures ? futuresApi : spotApi;
      PaperTradeStore store = new PaperTradeStore(PaperRuntimePaths.state(paperMarket));
      PaperTradingService service = new PaperTradingService(
          paperApi, store, timeframe, maxBars, paperMarket, paperFutures);
      long previousCycleFinishedAt = 0L;

      while (true) {
        long cycleStartedAt = System.currentTimeMillis();
        try {
          if (previousCycleFinishedAt > 0L) {
            long gapMs = cycleStartedAt - previousCycleFinishedAt;
            if (gapMs > Config.HEALTH_STALE_AFTER_SECONDS * 1000L) {
              Log.warn("SCAN_GAP_DETECTED",
                  "gapSeconds", gapMs / 1000L,
                  "likelySleepOrSuspend", true);
            }
          }
          PaperTradingService.CycleSummary summary = service.runCycle(targets);
          long cycleFinishedAt = System.currentTimeMillis();
          RuntimeHealth.writePaperHeartbeat(
              PaperRuntimePaths.health(paperMarket),
              paperMarket, timeframe, targets,
              summary.openTradeCount, summary.pendingTradeCount,
              summary.tradingPaused, summary.pauseReason,
              summary.realizedPnlAmountToday,
              cycleStartedAt, cycleFinishedAt, true, "");
          Log.info("PAPER_HEARTBEAT",
              "market", paperMarket,
              "timeframe", timeframe,
              "openTrades", summary.openTradeCount,
              "pendingTrades", summary.pendingTradeCount,
              "dailyPnlAmount", summary.realizedPnlAmountToday,
              "cycleDurationMs", cycleFinishedAt - cycleStartedAt);
          ZonedDateTime now = ZonedDateTime.now(ZoneId.of("Europe/Istanbul"));

          System.out.printf(
              Locale.US,
              "%n[%s] PAPER %s %s | Open Trades=%d | Pending Trades=%d | Paused=%s | Reason=%s | DailyPnL=$%.2f | ConsecutiveLosses=%d | New Pending=%d | New Open=%d | Closed=%d | Cancelled=%d | Cycle Realized PnL=%.2f%% | Cycle Realized PnL Amount=$%.2f%n",
              now,
              paperMarket,
              timeframe,
              summary.openTradeCount,
              summary.pendingTradeCount,
              summary.tradingPaused,
              (summary.pauseReason == null || summary.pauseReason.isBlank()) ? "-" : summary.pauseReason,
              summary.realizedPnlAmountToday,
              summary.consecutiveLosses,
              summary.createdPendingTrades.size(),
              summary.pendingOpenedTrades.size(),
              summary.closedTrades.size(),
              summary.cancelledTrades.size(),
              summary.realizedPnlSummary * 100.0,
              summary.realizedPnlAmountSummary
          );

          for (PaperTrade trade : summary.createdPendingTrades) {
            System.out.printf(
                Locale.US,
                "  PEND  %s | entry=%s stop=%s tp1=%s tp2=%s | risk=$%.2f size=%.6f notional=$%.2f | %s%n",
                trade.symbol,
                Fmt.price(trade.entryPrice),
                Fmt.price(trade.stopLoss),
                Fmt.price(trade.tp1),
                Fmt.price(trade.tp2),
                trade.riskAmount,
                trade.positionSize,
                trade.notionalValue,
                trade.reasoning
            );
          }

          for (PaperTrade trade : summary.pendingOpenedTrades) {
            System.out.printf(
                Locale.US,
                "  OPEN  %s | entry=%s stop=%s tp1=%s tp2=%s | risk=$%.2f size=%.6f notional=$%.2f | opened%n",
                trade.symbol,
                Fmt.price(trade.entryPrice),
                Fmt.price(trade.stopLoss),
                Fmt.price(trade.tp1),
                Fmt.price(trade.tp2),
                trade.riskAmount,
                trade.positionSize,
                trade.notionalValue
            );
          }

          for (PaperTrade trade : summary.closedTrades) {
            System.out.printf(
                Locale.US,
                "  CLOSE %s | reason=%s exit=%s pnl=%.2f%% pnlAmount=$%.2f rr=%.2f%n",
                trade.symbol,
                trade.closeReason,
                Fmt.price(trade.exitPrice),
                trade.pnl * 100.0,
                trade.pnlAmount,
                trade.rr
            );
          }

          for (PaperTrade trade : summary.cancelledTrades) {
            System.out.printf(Locale.US,
                "  CXL   %s | reason=%s%n",
                trade.symbol,
                trade.closeReason);
          }
        } catch (Exception e) {
          Log.error("ERROR",
              "component", "Main",
              "mode", "PAPER",
              "operation", "runCycle",
              "exception", e.getClass().getSimpleName(),
              "message", e.getMessage());
          System.out.println("ERROR: " + e.getClass().getSimpleName() + ": " + e.getMessage());
          RuntimeHealth.writePaperHeartbeat(
              PaperRuntimePaths.health(paperMarket),
              paperMarket, timeframe, targets, -1, -1, false, "",
              0.0, cycleStartedAt, System.currentTimeMillis(), false,
              e.getClass().getSimpleName() + ": " + e.getMessage());
        }

        previousCycleFinishedAt = System.currentTimeMillis();

        if (paperOnce) {
          break;
        }

        Thread.sleep(Config.SCAN_EVERY_SECONDS * 1000L);
      }
      }
      return;
    }

    if (backtest != null && backtest.equalsIgnoreCase("scalp")) {
      List<String> targets = parseSymbols(multiSymbols);
      if (targets.isEmpty() && singleSymbol != null && !singleSymbol.isBlank()) {
        targets = List.of(singleSymbol.trim().toUpperCase(Locale.ROOT));
      }
      if (targets.isEmpty()) {
        targets = new FuturesUniverseSelector(futuresApi).select(
            universeSizeArg != null ? universeSizeArg : Config.TOP_N_BY_QUOTE_VOLUME);
      }
      int klineLimit = limitOverride != null ? limitOverride : Config.SCALP_BACKTEST_KLINE_LIMIT;
      Backtest.runScalp(futuresApi, targets, klineLimit);
      return;
    }

    if (backtest != null && backtest.equalsIgnoreCase("advanced")) {
      String timeframe = timeframeOverride != null && !timeframeOverride.isBlank()
          ? timeframeOverride.trim()
          : Config.ADVANCED_INTERVAL;
      int klineLimit = limitOverride != null ? limitOverride : Config.SCALP_BACKTEST_KLINE_LIMIT;
      int maxBars = maxBarsInTrade != null ? maxBarsInTrade : Config.SCALP_BACKTEST_MAX_BARS_AFTER_SIGNAL;
      String market = backtestMarket != null && !backtestMarket.isBlank()
          ? backtestMarket.trim().toUpperCase(Locale.ROOT)
          : "FUTURES";

      if ("SPOT".equals(market)) {
        List<String> targets = parseSymbols(multiSymbols);
        if (targets.isEmpty() && singleSymbol != null && !singleSymbol.isBlank()) {
          targets = List.of(singleSymbol.trim().toUpperCase(Locale.ROOT));
        }
        if (targets.isEmpty()) {
          targets = new SpotUniverseSelector(spotApi).select(Config.TOP_N_BY_QUOTE_VOLUME);
        }
        Backtest.runAdvanced(spotApi, targets, timeframe, klineLimit, "SPOT", false, maxBars);
        return;
      }

      if ("BOTH".equals(market)) {
        List<String> futuresTargets;
        List<String> spotTargets;
        List<String> configuredTargets = parseSymbols(multiSymbols);
        if (configuredTargets.isEmpty() && singleSymbol != null && !singleSymbol.isBlank()) {
          configuredTargets = List.of(singleSymbol.trim().toUpperCase(Locale.ROOT));
        }
        if (!configuredTargets.isEmpty()) {
          futuresTargets = configuredTargets;
          spotTargets = configuredTargets;
        } else {
          Set<String> futuresSymbols = futuresApi.fetchUsdtSymbols();
          futuresTargets = futuresApi.fetchTopByQuoteVolume(futuresSymbols, Config.TOP_N_BY_QUOTE_VOLUME, Config.MIN_PRICE);
          spotTargets = new SpotUniverseSelector(spotApi).select(Config.TOP_N_BY_QUOTE_VOLUME);
        }
        Backtest.runAdvanced(futuresApi, futuresTargets, timeframe, klineLimit, "FUTURES", true, maxBars);
        Backtest.runAdvanced(spotApi, spotTargets, timeframe, klineLimit, "SPOT", false, maxBars);
        return;
      }

      List<String> targets = parseSymbols(multiSymbols);
      if (targets.isEmpty() && singleSymbol != null && !singleSymbol.isBlank()) {
        targets = List.of(singleSymbol.trim().toUpperCase(Locale.ROOT));
      }
      if (targets.isEmpty()) {
        targets = new FuturesUniverseSelector(futuresApi).select(
            universeSizeArg != null ? universeSizeArg : Config.TOP_N_BY_QUOTE_VOLUME);
      }
      Backtest.runAdvanced(futuresApi, targets, timeframe, klineLimit, "FUTURES", true, maxBars);
      return;
    }

    printBanner(mode);

    // Telegram test mesajı gönder
    if (telegram.isEnabled()) {
      telegram.sendTestMessage();
    }

    Map<String, Long> lastPrint = new HashMap<>();

    while (true) {
      try {
        boolean includeSpot = (mode == Mode.BOTH);

        Set<String> futSymbols = futuresApi.fetchUsdtSymbols();
        List<String> topFut = futuresApi.fetchTopByQuoteVolume(futSymbols, Config.TOP_N_BY_QUOTE_VOLUME, Config.MIN_PRICE);
        Map<String, BookTicker> bookFut =
            (mode == Mode.SCALP || mode == Mode.BOTH) ? futuresApi.fetchBookTickers(topFut) : Collections.emptyMap();

        List<String> topSpot = Collections.emptyList();
        Map<String, BookTicker> bookSpot = Collections.emptyMap();
        if (includeSpot) {
          Set<String> spotSymbols = spotApi.fetchUsdtSymbols();
          topSpot = spotApi.fetchTopByQuoteVolume(spotSymbols, Config.TOP_N_BY_QUOTE_VOLUME, Config.MIN_PRICE);
          bookSpot = spotApi.fetchBookTickers(topSpot);
        }

        List<Signal> all = new ArrayList<>();
        List<AdvancedStrategy.AdvancedSignal> advancedSignals = new ArrayList<>();

        if (mode == Mode.ADVANCED) {
          // Advanced mode: comprehensive multi-criteria analysis
          var advancedFut = new AdvancedStrategy(futuresApi, "FUTURES", true, Config.ADVANCED_INTERVAL);
          advancedSignals.addAll(advancedFut.scan(topFut));
          if (includeSpot) {
            var advancedSpot = new AdvancedStrategy(spotApi, "SPOT", false, Config.ADVANCED_INTERVAL);
            advancedSignals.addAll(advancedSpot.scan(topSpot));
          }
        } else {
          // Legacy modes
          if (mode == Mode.SCALP || mode == Mode.BOTH) {
            var scalpFut = new ScalpStrategy(futuresApi, futuresContext, futuresMtf, "FUTURES", true);
            all.addAll(scalpFut.scan(topFut));
            if (includeSpot) {
              var scalpSpot = new ScalpStrategy(spotApi, spotContext, spotMtf, "SPOT", false);
              all.addAll(scalpSpot.scan(topSpot));
            }
          }
          if (mode == Mode.INTRADAY || mode == Mode.BOTH) {
            var intraFut = new IntradayStrategy(futuresApi, futuresContext, futuresMtf, "FUTURES", true);
            all.addAll(intraFut.scan(topFut));
            if (includeSpot) {
              var intraSpot = new IntradayStrategy(spotApi, spotContext, spotMtf, "SPOT", false);
              all.addAll(intraSpot.scan(topSpot));
            }
          }
        }

        ZonedDateTime now = ZonedDateTime.now(ZoneId.of("Europe/Istanbul"));
        long nowMs = System.currentTimeMillis();
        List<DisplaySignal> out = new ArrayList<>();

        // Handle advanced signals separately
        if (mode == Mode.ADVANCED && !advancedSignals.isEmpty()) {
          System.out.println("\n[" + now + "] Advanced Analysis Mode | Signals: " + advancedSignals.size());

          for (AdvancedStrategy.AdvancedSignal sig : advancedSignals) {
            // Print detailed report to console
            System.out.println("\n" + "=".repeat(70));
            System.out.println(sig.toDetailedReport());
            System.out.println("=".repeat(70));

            // Send to Telegram
            if (telegram.isEnabled()) {
              telegram.sendAdvancedSignal(sig);
            }
          }

          Thread.sleep(Config.SCAN_EVERY_SECONDS * 1000L);
          continue;
        }

        for (Signal s : all) {
          if ("SCALP".equals(s.mode)) {
            Map<String, BookTicker> book = "SPOT".equals(s.market) ? bookSpot : bookFut;
            BookTicker bt = book.get(s.symbol);
            String status = "NO_PRICE";
            double price = Double.NaN;
            double distPct = Double.NaN;

            if (bt != null) {
              double spreadPct = (bt.ask - bt.bid) / bt.ask;
              if (spreadPct > Config.SCALP_MAX_SPREAD_PCT) continue;
              price = s.side.equals("LONG") ? bt.ask : bt.bid;
              distPct = Math.abs(price - s.entry) / s.entry;
              if (distPct > Config.SCALP_ENTRY_NEAR_PCT) continue;
              status = s.side.equals("LONG")
                  ? (price >= s.entry ? "TRIGGERED" : "PENDING")
                  : (price <= s.entry ? "TRIGGERED" : "PENDING");
            }

            String key = s.mode + "|" + s.symbol + "|" + s.side + "|" + String.format(Locale.US, "%.8f", s.entry);
            Long last = lastPrint.get(key);
            if (last != null && nowMs - last < Config.SCALP_SIGNAL_COOLDOWN_SECONDS * 1000L) continue;
            lastPrint.put(key, nowMs);

            out.add(new DisplaySignal(s, status, price, distPct));
          } else {
            out.add(new DisplaySignal(s, "RAW", Double.NaN, Double.NaN));
          }
        }

        // Header bilgisi
        String btcInfo = "";
        String sessionInfo = "";
        try {
          btcInfo = futuresContext.getTrendDescription();
          sessionInfo = TradingSession.getSessionDescription();
        } catch (Exception e) {
          Log.error("ERROR",
              "component", "Main",
              "mode", String.valueOf(mode),
              "operation", "loadContextHeader",
              "exception", e.getClass().getSimpleName(),
              "message", e.getMessage());
          btcInfo = "BTC=?";
          sessionInfo = "Session=?";
        }

        System.out.println("\n[" + now + "] " + btcInfo + " | " + sessionInfo + " | Signals: " + out.size());

        if (out.isEmpty()) {
          System.out.println(" - No signal (filters active: MTF=" + Config.MTF_ENABLED +
              ", BTC=" + Config.BTC_FILTER_ENABLED +
              ", Session=" + Config.SESSION_FILTER_ENABLED +
              ", MinScore=" + Config.MIN_CONFLUENCE_SCORE + ")");
        } else {
          SignalLog.append(now, out);

          // Telegram'a gönder
          List<Signal> signalsToSend = out.stream().map(d -> d.signal).toList();
          telegram.sendSignals(signalsToSend, btcInfo, sessionInfo);
          out.sort(Comparator
              .comparing((DisplaySignal d) -> d.signal.mode)
              .thenComparing((DisplaySignal d) -> d.signal.score, Comparator.reverseOrder())
              .thenComparing(d -> d.signal.symbol));

          for (DisplaySignal d : out) {
            Signal s = d.signal;
            double rr = calculateRR(s);
            String marketType = s.market;

            // Temel bilgi satırı
            System.out.printf(Locale.US,
                " - [%s] %s %s (%s) | entry=%s stop=%s%n",
                s.mode, s.symbol, s.side, marketType,
                Fmt.price(s.entry), Fmt.price(s.stop));

            // TP bilgisi
            if ("SPOT".equals(s.market)) {
              System.out.printf(Locale.US,
                  "     Spot Stop=%s | Spot TP=%s | score=%.2f R:R=1:%.1f%n",
                  Fmt.price(s.spotStop), Fmt.price(s.spotTakeProfit),
                  s.score, rr);
            } else {
              System.out.printf(Locale.US,
                  "     Futures TP=%s | score=%.2f R:R=1:%.1f%n",
                  Fmt.price(s.takeProfit), s.score, rr);
            }

            // Status (SCALP için)
            if (Double.isFinite(d.price)) {
              System.out.printf(Locale.US, "     status=%s px=%s dist=%s%n",
                  d.status, Fmt.price(d.price), Fmt.pct(d.distPct));
            } else if ("SCALP".equals(s.mode)) {
              System.out.printf(Locale.US, "     status=%s%n", d.status);
            }

            // Reason
            System.out.printf("     %s%n", s.reason);
          }
        }
      } catch (Exception e) {
        Log.error("ERROR",
            "component", "Main",
            "mode", String.valueOf(mode),
            "operation", "scanLoop",
            "exception", e.getClass().getSimpleName(),
            "message", e.getMessage());
        System.out.println("ERROR: " + e.getClass().getSimpleName() + ": " + e.getMessage());
      }

      Thread.sleep(Config.SCAN_EVERY_SECONDS * 1000L);
    }
  }

  private static void printBanner(Mode mode) {
    System.out.println("╔══════════════════════════════════════════════════════════════════╗");
    System.out.println("║     Binance USDT-M Futures Signal Scanner v2.0 (Optimized)       ║");
    System.out.println("╠══════════════════════════════════════════════════════════════════╣");
    System.out.printf("║  Mode: %-10s | Scan: %ds | Top: %d coins                    ║%n",
        mode, Config.SCAN_EVERY_SECONDS, Config.TOP_N_BY_QUOTE_VOLUME);
    System.out.println("╠══════════════════════════════════════════════════════════════════╣");
    System.out.println("║  FILTERS:                                                        ║");
    System.out.printf("║    BTC Correlation: %-5s | MTF Confirmation: %-5s              ║%n",
        Config.BTC_FILTER_ENABLED ? "ON" : "OFF",
        Config.MTF_ENABLED ? "ON" : "OFF");
    System.out.printf("║    Session Timing:  %-5s | Market Structure: %-5s              ║%n",
        Config.SESSION_FILTER_ENABLED ? "ON" : "OFF",
        Config.MARKET_STRUCTURE_ENABLED ? "ON" : "OFF");
    System.out.printf("║    Min Confluence Score: %.2f | Spot TP>=%.1f%%                  ║%n",
        Config.MIN_CONFLUENCE_SCORE,
        Config.SPOT_MIN_TP_PCT * 100);
    System.out.println("╠══════════════════════════════════════════════════════════════════╣");

    if (mode == Mode.SCALP || mode == Mode.BOTH) {
      System.out.println("║  SCALP (5m):                                                     ║");
      System.out.printf("║    EMA: %d/%d | ATR: %d | Breakout: %d bars                       ║%n",
          Config.SCALP_EMA_FAST, Config.SCALP_EMA_SLOW, Config.SCALP_ATR_LEN, Config.SCALP_BREAKOUT_LOOKBACK);
      System.out.printf("║    Dynamic SL/TP: %-5s | RSI Filter: %-5s                      ║%n",
          Config.SCALP_DYNAMIC_SL_TP ? "ON" : "OFF",
          Config.SCALP_RSI_FILTER ? "ON" : "OFF");
    }

    if (mode == Mode.INTRADAY || mode == Mode.BOTH) {
      System.out.println("║  INTRADAY (15m):                                                 ║");
      System.out.printf("║    EMA: %d/%d | RSI: %d | ATR: %d                                 ║%n",
          Config.INTRADAY_EMA_FAST, Config.INTRADAY_EMA_SLOW, Config.INTRADAY_RSI_LEN, Config.INTRADAY_ATR_LEN);
      System.out.printf("║    MACD Filter: %-5s | Divergence Check: %-5s                 ║%n",
          Config.INTRADAY_MACD_FILTER ? "ON" : "OFF",
          Config.INTRADAY_DIVERGENCE_CHECK ? "ON" : "OFF");
    }

    System.out.println("╠══════════════════════════════════════════════════════════════════╣");
    String tgToken = Config.getTelegramBotToken();
    String tgChat = Config.getTelegramChatId();
    boolean tgOk = Config.TELEGRAM_ENABLED && tgToken != null && !tgToken.isBlank() && tgChat != null && !tgChat.isBlank();
    System.out.printf("║  Telegram: %-5s                                                  ║%n",
        tgOk ? "ON" : "OFF");
    System.out.println("╚══════════════════════════════════════════════════════════════════╝");
  }

  private static double calculateRR(Signal s) {
    double risk = Math.abs(s.entry - s.stop);
    double reward = Math.abs(s.takeProfit - s.entry);
    if (risk <= 0) return 0;
    return reward / risk;
  }

  enum Mode {
    SCALP, INTRADAY, BOTH, ADVANCED;

    static Mode fromArgs(String[] args) {
      // Öncelik: 1) Command line arg, 2) .env, 3) Default (BOTH)
      String mode = null;

      // 1) Command line'dan al
      for (String a : args) {
        if (a.startsWith("--mode=")) mode = a.substring("--mode=".length()).trim();
      }

      // 2) .env'den al
      if (mode == null || mode.isBlank()) {
        mode = EnvLoader.get("MODE");
      }

      // 3) Default
      if (mode == null || mode.isBlank()) return BOTH;

      return switch (mode.toLowerCase(Locale.ROOT)) {
        case "scalp" -> SCALP;
        case "intraday" -> INTRADAY;
        case "both" -> BOTH;
        case "advanced" -> ADVANCED;
        default -> BOTH;
      };
    }
  }

  public static final class DisplaySignal {
    public final Signal signal;
    public final String status;
    public final double price;
    public final double distPct;

    public DisplaySignal(Signal signal, String status, double price, double distPct) {
      this.signal = signal;
      this.status = status;
      this.price = price;
      this.distPct = distPct;
    }
  }

  private static String argValue(String[] args, String key) {
    for (String a : args) {
      if (a.startsWith(key + "=")) return a.substring((key + "=").length()).trim();
    }
    return null;
  }

  private static Integer argInt(String[] args, String key) {
    String v = argValue(args, key);
    if (v == null || v.isBlank()) return null;
    try {
      return Integer.parseInt(v);
    } catch (Exception e) {
      Log.error("ERROR",
          "component", "Main",
          "operation", "parseIntArg",
          "key", key,
          "value", v,
          "exception", e.getClass().getSimpleName(),
          "message", e.getMessage());
      return null;
    }
  }

  private static String argOrEnv(String[] args, String key, String envKey) {
    String arg = argValue(args, key);
    if (arg != null && !arg.isBlank()) return arg;
    String env = EnvLoader.get(envKey);
    return (env == null || env.isBlank()) ? null : env.trim();
  }

  private static Integer argIntOrEnv(String[] args, String key, String envKey) {
    Integer arg = argInt(args, key);
    if (arg != null) return arg;
    String env = EnvLoader.get(envKey);
    if (env == null || env.isBlank()) return null;
    try {
      return Integer.parseInt(env.trim());
    } catch (Exception e) {
      Log.error("ERROR",
          "component", "Main",
          "operation", "parseIntEnv",
          "key", key,
          "envKey", envKey,
          "value", env,
          "exception", e.getClass().getSimpleName(),
          "message", e.getMessage());
      return null;
    }
  }

  private static List<String> parseSymbols(String rawSymbols) {
    if (rawSymbols == null || rawSymbols.isBlank()) {
      return Collections.emptyList();
    }

    LinkedHashSet<String> symbols = new LinkedHashSet<>();
    for (String part : rawSymbols.split(",")) {
      String symbol = part == null ? "" : part.trim().toUpperCase(Locale.ROOT);
      if (!symbol.isBlank()) {
        symbols.add(symbol);
      }
    }
    return new ArrayList<>(symbols);
  }

  private static boolean isTruthy(String value) {
    if (value == null || value.isBlank()) {
      return false;
    }
    String normalized = value.trim().toLowerCase(Locale.ROOT);
    return normalized.equals("1") ||
        normalized.equals("true") ||
        normalized.equals("yes") ||
        normalized.equals("on") ||
        normalized.equals("paper");
  }
}
