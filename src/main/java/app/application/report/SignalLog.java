package app.application.report;

import app.Main;
import app.config.*;
import app.domain.model.*;
import app.domain.indicator.*;
import app.domain.analysis.*;
import app.domain.service.*;
import app.infrastructure.api.*;
import app.infrastructure.store.*;
import app.application.strategy.*;
import app.application.backtest.*;
import app.application.notify.*;
import app.util.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Locale;

public final class SignalLog {
  private SignalLog() {}

  public static void append(ZonedDateTime ts, List<Main.DisplaySignal> list) {
    if (!Config.LOG_SIGNALS || list == null || list.isEmpty()) return;
    Path path = Paths.get(Config.LOG_PATH);
    try {
      if (!Files.exists(path) || Files.size(path) == 0) {
        Files.writeString(path, header(), StandardCharsets.UTF_8,
            StandardOpenOption.CREATE, StandardOpenOption.APPEND);
      }
      StringBuilder sb = new StringBuilder();
      for (Main.DisplaySignal d : list) {
        Signal s = d.signal;
        sb.append(csv(ts.toString())).append(',')
          .append(csv(s.mode)).append(',')
          .append(csv(s.market)).append(',')
          .append(csv(s.symbol)).append(',')
          .append(csv(s.side)).append(',')
          .append(num(s.entry)).append(',')
          .append(num(s.stop)).append(',')
          .append(num(s.takeProfit)).append(',')
          .append(num(s.spotStop)).append(',')
          .append(num(s.spotTakeProfit)).append(',')
          .append(String.format(Locale.US, "%.2f", s.score)).append(',')
          .append(csv(d.status)).append(',')
          .append(num(d.price)).append(',')
          .append(num(d.distPct)).append(',')
          .append(csv(s.reason)).append('\n');
      }
      Files.writeString(path, sb.toString(), StandardCharsets.UTF_8,
          StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    } catch (IOException e) {
      System.out.println("LOG ERROR: " + e.getMessage());
    }
  }

  private static String header() {
    return "timestamp,mode,market,symbol,side,entry,stop,tp,spotStop,spotTp,score,status,price,distPct,reason\n";
  }

  private static String num(double x) {
    if (!Double.isFinite(x)) return "";
    return String.format(Locale.US, "%.8f", x);
  }

  private static String csv(String s) {
    if (s == null) return "";
    boolean needs = s.contains(",") || s.contains("\"") || s.contains("\n");
    if (!needs) return s;
    return "\"" + s.replace("\"", "\"\"") + "\"";
  }
}
