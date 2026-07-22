package app.util;

import app.config.Config;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.List;
import java.util.Properties;

public final class RuntimeHealth {
  private RuntimeHealth() {}

  public static void writePaperHeartbeat(
      String market,
      String timeframe,
      List<String> symbols,
      int openTrades,
      int pendingTrades,
      boolean paused,
      String pauseReason,
      double dailyPnl,
      long cycleStartedAt,
      long cycleFinishedAt,
      boolean success,
      String error
  ) {
    writePaperHeartbeat(Path.of(Config.HEALTH_PATH), market, timeframe, symbols, openTrades,
        pendingTrades, paused, pauseReason, dailyPnl, cycleStartedAt, cycleFinishedAt, success, error);
  }

  public static void writePaperHeartbeat(
      Path target,
      String market,
      String timeframe,
      List<String> symbols,
      int openTrades,
      int pendingTrades,
      boolean paused,
      String pauseReason,
      double dailyPnl,
      long cycleStartedAt,
      long cycleFinishedAt,
      boolean success,
      String error
  ) {
    Properties values = new Properties();
    values.setProperty("updatedAt", Instant.ofEpochMilli(cycleFinishedAt).toString());
    values.setProperty("updatedAtEpochMs", Long.toString(cycleFinishedAt));
    values.setProperty("mode", "PAPER");
    values.setProperty("market", safe(market));
    values.setProperty("timeframe", safe(timeframe));
    values.setProperty("symbols", String.join(",", symbols));
    values.setProperty("openTrades", Integer.toString(openTrades));
    values.setProperty("pendingTrades", Integer.toString(pendingTrades));
    values.setProperty("paused", Boolean.toString(paused));
    values.setProperty("pauseReason", safe(pauseReason));
    values.setProperty("dailyPnlAmount", String.format(java.util.Locale.US, "%.2f", dailyPnl));
    values.setProperty("cycleDurationMs", Long.toString(Math.max(0L, cycleFinishedAt - cycleStartedAt)));
    values.setProperty("success", Boolean.toString(success));
    values.setProperty("error", safe(error));

    Path temp = target.resolveSibling(target.getFileName() + ".tmp");
    try {
      Path parent = target.toAbsolutePath().getParent();
      if (parent != null) Files.createDirectories(parent);
      StringBuilder body = new StringBuilder();
      for (String name : values.stringPropertyNames().stream().sorted().toList()) {
        body.append(name).append('=').append(values.getProperty(name).replace("\n", " ")).append('\n');
      }
      Files.writeString(temp, body, StandardCharsets.UTF_8);
      try {
        Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
      } catch (java.nio.file.AtomicMoveNotSupportedException ignored) {
        Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
      }
    } catch (Exception e) {
      Log.error("HEARTBEAT_WRITE_FAILED", "path", target, "message", e.getMessage());
    }
  }

  public static boolean isStale(long updatedAtEpochMs, long nowEpochMs) {
    return nowEpochMs - updatedAtEpochMs > Config.HEALTH_STALE_AFTER_SECONDS * 1000L;
  }

  private static String safe(String value) {
    return value == null ? "" : value.replace("\r", " ").replace("\n", " ");
  }
}
