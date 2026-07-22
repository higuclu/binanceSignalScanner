package app.application.report;

import app.config.Config;
import app.domain.model.PaperTrade;
import app.infrastructure.store.PaperTradeStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Properties;

public final class PaperPerformanceReport {
  private static final int MIN_CLOSED_TRADES = 100;
  private static final int MIN_FORWARD_DAYS = 28;
  private static final double MIN_PROFIT_FACTOR = 1.20;
  private static final double MAX_DRAWDOWN_AMOUNT = 1_000.0;

  private PaperPerformanceReport() {}

  public static boolean run(PaperTradeStore store) {
    return run(store, Path.of(Config.HEALTH_PATH));
  }

  public static boolean run(PaperTradeStore store, Path healthPath) {
    List<PaperTrade> closed = new ArrayList<>();
    int replayClosed = 0;
    for (PaperTrade trade : store.listAllTrades()) {
      if (trade.status == PaperTrade.Status.CLOSED) {
        if (trade.replayEvaluated) replayClosed++;
        else closed.add(trade);
      }
    }
    closed.sort(Comparator.comparingLong(t -> t.exitTime));

    int wins = 0;
    int losses = 0;
    double grossProfit = 0.0;
    double grossLoss = 0.0;
    double net = 0.0;
    double equity = 0.0;
    double peak = 0.0;
    double maxDrawdown = 0.0;
    for (PaperTrade trade : closed) {
      if (trade.pnlAmount > 0.0) { wins++; grossProfit += trade.pnlAmount; }
      if (trade.pnlAmount < 0.0) { losses++; grossLoss += -trade.pnlAmount; }
      net += trade.pnlAmount;
      equity += trade.pnlAmount;
      peak = Math.max(peak, equity);
      maxDrawdown = Math.max(maxDrawdown, peak - equity);
    }
    double profitFactor = grossLoss > 0.0 ? grossProfit / grossLoss
        : (grossProfit > 0.0 ? Double.POSITIVE_INFINITY : 0.0);
    long firstSignal = closed.stream().mapToLong(t -> t.signalTime).min().orElse(System.currentTimeMillis());
    long forwardDays = Duration.ofMillis(Math.max(0L, System.currentTimeMillis() - firstSignal)).toDays();
    boolean heartbeatFresh = heartbeatFresh(healthPath);

    boolean ready = closed.size() >= MIN_CLOSED_TRADES &&
        forwardDays >= MIN_FORWARD_DAYS && net > 0.0 &&
        profitFactor >= MIN_PROFIT_FACTOR && maxDrawdown <= MAX_DRAWDOWN_AMOUNT && heartbeatFresh;

    System.out.printf(Locale.US,
        "PAPER PERFORMANCE | closed=%d wins=%d losses=%d net=$%.2f PF=%s maxDD=$%.2f forwardDays=%d heartbeatFresh=%s%n",
        closed.size(), wins, losses, net,
        Double.isInfinite(profitFactor) ? "INF" : String.format(Locale.US, "%.2f", profitFactor),
        maxDrawdown, forwardDays, heartbeatFresh);
    System.out.printf(Locale.US, "REPLAY RESULTS EXCLUDED | closed=%d%n", replayClosed);
    System.out.printf(Locale.US,
        "LIVE READINESS=%s | required: closed>=%d days>=%d net>0 PF>=%.2f maxDD<=$%.2f healthy=true%n",
        ready ? "PASS" : "FAIL", MIN_CLOSED_TRADES, MIN_FORWARD_DAYS,
        MIN_PROFIT_FACTOR, MAX_DRAWDOWN_AMOUNT);
    return ready;
  }

  private static boolean heartbeatFresh(Path path) {
    if (!Files.isRegularFile(path)) return false;
    try (var input = Files.newInputStream(path)) {
      Properties values = new Properties();
      values.load(input);
      long updatedAt = Long.parseLong(values.getProperty("updatedAtEpochMs", "0"));
      return System.currentTimeMillis() - updatedAt <= Config.HEALTH_STALE_AFTER_SECONDS * 1000L &&
          Boolean.parseBoolean(values.getProperty("success", "false"));
    } catch (Exception ignored) {
      return false;
    }
  }
}
