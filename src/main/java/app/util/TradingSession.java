package app.util;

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
import java.time.*;

/**
 * Trading Session analizi.
 * Asya, Avrupa ve US session'larına göre strateji ayarları.
 */
public final class TradingSession {

  private TradingSession() {}

  public enum Session {
    ASIA,    // 00:00 - 08:00 UTC: Düşük volatilite, range trading
    EUROPE,  // 08:00 - 14:00 UTC: Trend başlangıçları, breakout
    US,      // 14:00 - 21:00 UTC: Yüksek volatilite, momentum
    OFF_HOURS // 21:00 - 00:00 UTC: Düşük likidite, dikkatli ol
  }

  public static class SessionInfo {
    public final Session session;
    public final String name;
    public final double volatilityMultiplier;  // SL/TP ayarı için
    public final double signalQualityBonus;    // Confluence skoru bonusu
    public final boolean breakoutFavorable;    // Breakout stratejisi uygun mu
    public final boolean rangeFavorable;       // Range stratejisi uygun mu

    public SessionInfo(Session session, String name, double volatilityMultiplier,
                       double signalQualityBonus, boolean breakoutFavorable, boolean rangeFavorable) {
      this.session = session;
      this.name = name;
      this.volatilityMultiplier = volatilityMultiplier;
      this.signalQualityBonus = signalQualityBonus;
      this.breakoutFavorable = breakoutFavorable;
      this.rangeFavorable = rangeFavorable;
    }
  }

  /**
   * Mevcut UTC saatine göre session bilgisini döndürür.
   */
  public static SessionInfo getCurrentSession() {
    int hour = ZonedDateTime.now(ZoneOffset.UTC).getHour();
    return getSessionForHour(hour);
  }

  /**
   * Verilen UTC saati için session bilgisini döndürür.
   */
  public static SessionInfo getSessionForHour(int hourUtc) {
    if (hourUtc >= Config.ASIA_START_HOUR && hourUtc < Config.ASIA_END_HOUR) {
      return new SessionInfo(
          Session.ASIA,
          "ASIA",
          0.8,    // Düşük volatilite - daha sıkı SL/TP
          0.05,   // Düşük bonus
          false,  // Breakout zayıf
          true    // Range iyi
      );
    }

    if (hourUtc >= Config.EUROPE_START_HOUR && hourUtc < Config.EUROPE_END_HOUR) {
      return new SessionInfo(
          Session.EUROPE,
          "EUROPE",
          1.0,    // Normal volatilite
          0.10,   // İyi bonus
          true,   // Breakout iyi
          true    // Range de uygun
      );
    }

    if (hourUtc >= Config.US_START_HOUR && hourUtc < Config.US_END_HOUR) {
      return new SessionInfo(
          Session.US,
          "US",
          1.2,    // Yüksek volatilite - daha geniş SL/TP
          0.15,   // En iyi bonus
          true,   // Breakout mükemmel
          false   // Range riskli
      );
    }

    // Off hours (21:00 - 00:00 UTC)
    return new SessionInfo(
        Session.OFF_HOURS,
        "OFF",
        0.7,    // Düşük volatilite
        -0.10,  // Negatif bonus (penaltı)
        false,  // Breakout riskli
        false   // Range de riskli
    );
  }

  /**
   * Scalp stratejisi için session skoru döndürür (0-1 arası).
   * Scalp = Breakout odaklı.
   */
  public static double getScalpSessionScore() {
    // Backtest modunda neutral skor döndür (tarihsel zaman kullanılamaz)
    if (Config.BACKTEST_MODE) return 0.5;
    if (!Config.SESSION_FILTER_ENABLED) return 0.5;

    SessionInfo info = getCurrentSession();

    if (info.breakoutFavorable) {
      return 0.7 + (info.signalQualityBonus * 2);
    } else if (info.session == Session.OFF_HOURS) {
      return 0.2;
    } else {
      return 0.4;
    }
  }

  /**
   * Intraday stratejisi için session skoru döndürür (0-1 arası).
   * Intraday = Trend-following, her session'da çalışabilir.
   */
  public static double getIntradaySessionScore() {
    // Backtest modunda neutral skor döndür (tarihsel zaman kullanılamaz)
    if (Config.BACKTEST_MODE) return 0.5;
    if (!Config.SESSION_FILTER_ENABLED) return 0.5;

    SessionInfo info = getCurrentSession();

    return switch (info.session) {
      case EUROPE -> 0.8;
      case US -> 0.9;
      case ASIA -> 0.6;
      case OFF_HOURS -> 0.3;
    };
  }

  /**
   * Volatilite çarpanını döndürür (SL/TP ayarları için).
   */
  public static double getVolatilityMultiplier() {
    // Backtest modunda neutral çarpan
    if (Config.BACKTEST_MODE) return 1.0;
    return getCurrentSession().volatilityMultiplier;
  }

  /**
   * Session bilgisini okunabilir string olarak döndürür.
   */
  public static String getSessionDescription() {
    SessionInfo info = getCurrentSession();
    String timeUtc = ZonedDateTime.now(ZoneOffset.UTC).toLocalTime().toString().substring(0, 5);
    return String.format("Session=%s (UTC %s)", info.name, timeUtc);
  }

  /**
   * Sinyal üretimi için uygun session mı?
   * Session etkisi hem bu filtre hem de confluence score üzerinden yansıtılıyor.
   */
  public static boolean isGoodSession(String mode) {
    // Backtest modunda session kontrolü atla (tarihsel zaman kullanılamaz)
    if (Config.BACKTEST_MODE) return true;

    SessionInfo info = getCurrentSession();

    // OFF_HOURS (21:00-00:00 UTC) - çok düşük likidite, riskli
    if (info.session == Session.OFF_HOURS) {
      return false;
    }

    // Diğer tüm session'larda sinyal üretimine izin ver
    // Kalite farkı confluence score üzerinden yansıtılıyor
    return true;
  }
}
