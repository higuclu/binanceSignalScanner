package app.util;

import app.config.Config;
import java.time.Instant;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Locale;

public final class Log {
  private static final Object FILE_LOCK = new Object();
  private static boolean fileFailureReported;
  private static volatile Path filePath = Path.of(Config.APP_LOG_PATH);
  private Log() {}

  public static void setFilePath(Path path) {
    if (path != null) filePath = path;
  }

  public static void info(String event, Object... keyValues) {
    print("INFO", event, keyValues);
  }

  public static void warn(String event, Object... keyValues) {
    print("WARN", event, keyValues);
  }

  public static void error(String event, Object... keyValues) {
    print("ERROR", event, keyValues);
  }

  public static void debug(String event, Object... keyValues) {
    print("DEBUG", event, keyValues);
  }

  private static void print(String level, String event, Object... keyValues) {
    if (Config.BACKTEST_MODE && !Config.BACKTEST_VERBOSE && isBacktestLifecycleEvent(event)) {
      return;
    }
    StringBuilder line = new StringBuilder(192);
    append(line, "ts", Instant.now().toString());
    append(line, "level", level);
    append(line, "event", event == null || event.isBlank() ? "UNKNOWN" : event);

    if (keyValues != null) {
      for (int i = 0; i + 1 < keyValues.length; i += 2) {
        Object rawKey = keyValues[i];
        Object rawValue = keyValues[i + 1];
        if (rawKey == null || rawValue == null) {
          continue;
        }

        String key = sanitizeKey(String.valueOf(rawKey));
        if (key.isEmpty()) {
          continue;
        }
        append(line, key, formatValue(rawValue));
      }
    }

    String rendered = line.toString();
    System.out.println(rendered);
    appendToFile(rendered);
  }

  private static void appendToFile(String line) {
    if (!Config.APP_LOG_ENABLED || Config.BACKTEST_MODE) return;
    synchronized (FILE_LOCK) {
      try {
        Path path = filePath;
        Path parent = path.toAbsolutePath().getParent();
        if (parent != null) Files.createDirectories(parent);
        Files.writeString(path, line + System.lineSeparator(), StandardCharsets.UTF_8,
            StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.APPEND);
      } catch (Exception e) {
        if (!fileFailureReported) {
          fileFailureReported = true;
          System.err.println("Application log could not be written: " + e.getMessage());
        }
      }
    }
  }

  private static boolean isBacktestLifecycleEvent(String event) {
    return "SIGNAL_GENERATED".equals(event) ||
        "BACKTEST_TRADE_EXECUTED".equals(event) ||
        "BACKTEST_TRADE_CLOSED".equals(event);
  }

  private static void append(StringBuilder line, String key, String value) {
    if (key == null || key.isBlank() || value == null || value.isBlank()) {
      return;
    }
    if (line.length() > 0) {
      line.append(' ');
    }
    line.append(key).append('=').append(quoteIfNeeded(value));
  }

  private static String sanitizeKey(String key) {
    StringBuilder out = new StringBuilder(key.length());
    for (int i = 0; i < key.length(); i++) {
      char ch = key.charAt(i);
      if ((ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z') || (ch >= '0' && ch <= '9') || ch == '_' || ch == '-') {
        out.append(ch);
      } else {
        out.append('_');
      }
    }
    return out.toString();
  }

  private static String formatValue(Object value) {
    if (value instanceof Double d) {
      if (!Double.isFinite(d)) return "NaN";
      return String.format(Locale.US, "%.8f", d);
    }
    if (value instanceof Float f) {
      if (!Float.isFinite(f)) return "NaN";
      return String.format(Locale.US, "%.8f", f);
    }
    return String.valueOf(value);
  }

  private static String quoteIfNeeded(String value) {
    boolean needsQuotes = false;
    for (int i = 0; i < value.length(); i++) {
      char ch = value.charAt(i);
      if (Character.isWhitespace(ch) || ch == '"' || ch == '=') {
        needsQuotes = true;
        break;
      }
    }
    if (!needsQuotes) {
      return value;
    }
    return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
  }
}
