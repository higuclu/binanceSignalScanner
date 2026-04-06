package app.application.notify;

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
import app.util.*;
import com.pengrad.telegrambot.TelegramBot;
import com.pengrad.telegrambot.request.SendMessage;
import com.pengrad.telegrambot.model.request.ParseMode;
import com.pengrad.telegrambot.response.SendResponse;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;

/**
 * Telegram bildirim sistemi.
 * Sinyaller geldiğinde Telegram grubuna mesaj gönderir.
 */
public final class TelegramNotifier {
  private final TelegramBot bot;
  private final String chatId;
  private final boolean enabled;

  // Deduplication: son gönderilen sinyalleri takip et
  private final Map<String, Long> sentSignals = new ConcurrentHashMap<>();
  private final long dedupWindowMs;

  private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss");

  public TelegramNotifier() {
    String token = Config.getTelegramBotToken();
    this.chatId = Config.getTelegramChatId();
    this.dedupWindowMs = Config.TELEGRAM_DEDUP_MINUTES * 60 * 1000L;

    if (Config.TELEGRAM_ENABLED && token != null && !token.isBlank() && chatId != null && !chatId.isBlank()) {
      this.bot = new TelegramBot(token);
      this.enabled = true;
      System.out.println("[Telegram] Bot initialized, chat_id=" + chatId);
    } else {
      this.bot = null;
      this.enabled = false;
      if (Config.TELEGRAM_ENABLED) {
        System.out.println("[Telegram] Disabled - missing TELEGRAM_BOT_TOKEN or TELEGRAM_CHAT_ID in .env");
      }
    }
  }

  /**
   * Sinyal listesini Telegram'a gönderir.
   * Deduplication kontrolü yapar.
   */
  public void sendSignals(List<Signal> signals, String btcInfo, String sessionInfo) {
    if (!enabled || signals.isEmpty()) return;

    // Dedup kontrolü - sadece yeni sinyalleri gönder
    List<Signal> newSignals = new ArrayList<>();
    long now = System.currentTimeMillis();

    for (Signal s : signals) {
      String key = buildSignalKey(s);
      Long lastSent = sentSignals.get(key);

      if (lastSent == null || now - lastSent > dedupWindowMs) {
        newSignals.add(s);
        sentSignals.put(key, now);
      }
    }

    if (newSignals.isEmpty()) return;

    // Eski kayıtları temizle
    cleanupOldEntries(now);

    // Her sinyal için ayrı mesaj gönder
    for (Signal s : newSignals) {
      String message = buildMessage(s, btcInfo, sessionInfo);
      sendMessage(message);

      // Rate limit için kısa bekleme
      try {
        Thread.sleep(100);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
    }
  }

  /**
   * Tek bir sinyal gönderir (dedup kontrolü olmadan).
   */
  public void sendSignal(Signal signal, String btcInfo, String sessionInfo) {
    if (!enabled) return;

    String key = buildSignalKey(signal);
    long now = System.currentTimeMillis();
    Long lastSent = sentSignals.get(key);

    if (lastSent != null && now - lastSent <= dedupWindowMs) {
      return; // Duplicate, skip
    }

    sentSignals.put(key, now);
    String message = buildMessage(signal, btcInfo, sessionInfo);
    sendMessage(message);
  }

  /**
   * Advanced signal gönderir (detaylı analiz raporu).
   */
  public void sendAdvancedSignal(AdvancedStrategy.AdvancedSignal signal) {
    if (!enabled) return;

    String key = buildAdvancedSignalKey(signal);
    long now = System.currentTimeMillis();
    Long lastSent = sentSignals.get(key);

    if (lastSent != null && now - lastSent <= dedupWindowMs) {
      return; // Duplicate, skip
    }

    sentSignals.put(key, now);

    // Convert detailed report to Telegram-friendly format
    String report = signal.toDetailedReport();

    // Telegram message length limit is 4096 characters
    // Split if necessary
    if (report.length() <= 4096) {
      sendMessage(report);
    } else {
      // Split into chunks
      int chunkSize = 4000;
      int start = 0;
      int part = 1;

      while (start < report.length()) {
        int end = Math.min(start + chunkSize, report.length());
        String chunk = report.substring(start, end);

        if (part > 1) {
          chunk = "📄 <b>Part " + part + "</b>\n\n" + chunk;
        }

        sendMessage(chunk);
        start = end;
        part++;

        // Rate limit
        try {
          Thread.sleep(200);
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
        }
      }
    }
  }

  /**
   * Ham mesaj gönderir.
   */
  public void sendMessage(String message) {
    if (!enabled || bot == null) return;

    try {
      SendMessage request = new SendMessage(chatId, message)
          .parseMode(ParseMode.HTML)
          .disableWebPagePreview(true);

      SendResponse response = bot.execute(request);

      if (!response.isOk()) {
        System.err.println("[Telegram] Error: " + response.description());
      }
    } catch (Exception e) {
      System.err.println("[Telegram] Failed to send: " + e.getMessage());
    }
  }

  /**
   * Sinyal için HTML formatında mesaj oluşturur.
   */
  private String buildMessage(Signal signal, String btcInfo, String sessionInfo) {
    String emoji = "LONG".equals(signal.side) ? "\uD83D\uDFE2" : "\uD83D\uDD34"; // Green/Red circle
    String arrow = "LONG".equals(signal.side) ? "\u2197\uFE0F" : "\u2198\uFE0F"; // Up-right/Down-right arrow

    double rr = calculateRR(signal);
    String time = LocalDateTime.now().format(TIME_FMT);

    StringBuilder sb = new StringBuilder();

    // Header - Market tipi
    String marketType = signal.market;
    sb.append(emoji).append(" <b>").append(signal.mode).append(" SIGNAL</b> ").append(arrow).append("\n");
    sb.append("\uD83C\uDFAA <b>").append(marketType).append("</b>\n\n");

    // Symbol ve yön
    sb.append("\uD83D\uDCB0 <b>").append(signal.symbol).append("</b> - <b>").append(signal.side).append("</b>\n\n");

    // Seviyeler
    sb.append("\uD83C\uDFAF <b>Entry:</b> <code>").append(Fmt.price(signal.entry)).append("</code>\n");
    sb.append("\uD83D\uDED1 <b>Stop:</b> <code>").append(Fmt.price(signal.stop)).append("</code>\n");
    if ("SPOT".equals(signal.market)) {
      sb.append("\uD83D\uDED1 <b>Spot Stop:</b> <code>").append(Fmt.price(signal.spotStop)).append("</code>\n");
      sb.append("\uD83D\uDFE1 <b>Spot TP:</b> <code>").append(Fmt.price(signal.spotTakeProfit)).append("</code>\n");
    } else {
      sb.append("\u2705 <b>Futures TP:</b> <code>").append(Fmt.price(signal.takeProfit)).append("</code>\n");
    }
    sb.append("\n");

    // Metrikler
    sb.append("\uD83D\uDCCA <b>Score:</b> ").append(String.format(Locale.US, "%.0f%%", signal.score * 100)).append("\n");
    sb.append("\u2696\uFE0F <b>R:R:</b> 1:").append(String.format(Locale.US, "%.1f", rr)).append("\n\n");

    // Piyasa durumu
    sb.append("\uD83D\uDCC8 ").append(escapeHtml(btcInfo)).append("\n");
    sb.append("\u23F0 ").append(escapeHtml(sessionInfo)).append("\n\n");

    // Sebep (kısa) - HTML escape
    String shortReason = signal.reason.length() > 100
        ? signal.reason.substring(0, 100) + "..."
        : signal.reason;
    sb.append("<i>").append(escapeHtml(shortReason)).append("</i>\n\n");

    // Footer
    sb.append("\u23F1 ").append(time);

    return sb.toString();
  }

  /**
   * HTML özel karakterlerini escape eder.
   */
  private String escapeHtml(String text) {
    if (text == null) return "";
    return text
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;");
  }

  private String buildSignalKey(Signal s) {
    // Symbol + Side + Entry seviyesi (yaklaşık)
    long entryRounded = Math.round(s.entry * 10000);
    return s.symbol + "|" + s.side + "|" + entryRounded;
  }

  private String buildAdvancedSignalKey(AdvancedStrategy.AdvancedSignal s) {
    // Symbol + SignalType + Entry seviyesi
    long entryRounded = Math.round(s.entry * 10000);
    return s.symbol + "|" + s.signalType + "|" + entryRounded;
  }

  private double calculateRR(Signal s) {
    double risk = Math.abs(s.entry - s.stop);
    double reward = Math.abs(s.takeProfit - s.entry);
    if (risk <= 0) return 0;
    return reward / risk;
  }

  private void cleanupOldEntries(long now) {
    sentSignals.entrySet().removeIf(e -> now - e.getValue() > dedupWindowMs * 2);
  }

  /**
   * Bot'un aktif olup olmadığını kontrol eder.
   */
  public boolean isEnabled() {
    return enabled;
  }

  /**
   * Test mesajı gönderir.
   */
  public void sendTestMessage() {
    if (!enabled) {
      System.out.println("[Telegram] Test skipped - bot not enabled");
      return;
    }

    String message = """
        \uD83D\uDD14 <b>Signal Scanner Active</b>

        \u2705 Telegram integration working!
        \uD83D\uDCCA Min Confluence: %.0f%%
        \uD83D\uDD04 Scan Interval: %ds

        <i>Waiting for signals...</i>
        """.formatted(Config.MIN_CONFLUENCE_SCORE * 100, Config.SCAN_EVERY_SECONDS);

    sendMessage(message);
    System.out.println("[Telegram] Test message sent");
  }
}
