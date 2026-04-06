package app.domain.analysis;

import app.config.*;
import app.domain.model.*;
import app.domain.indicator.*;
import app.domain.service.*;
import app.infrastructure.api.*;
import app.infrastructure.store.*;
import app.application.strategy.*;
import app.application.backtest.*;
import app.application.report.*;
import app.application.notify.*;
import app.util.*;
import java.util.*;

/**
 * Market Structure Analysis (Smart Money Concepts).
 * - Break of Structure (BOS): Trend devamı teyidi
 * - Change of Character (CHoCH): Trend değişimi teyidi
 * - Order Block: Güçlü destek/direnç bölgeleri
 */
public final class MarketStructure {

  private MarketStructure() {}

  /**
   * Swing High/Low noktalarını tespit eder.
   */
  public static class SwingPoint {
    public final int index;
    public final double price;
    public final boolean isHigh;

    public SwingPoint(int index, double price, boolean isHigh) {
      this.index = index;
      this.price = price;
      this.isHigh = isHigh;
    }
  }

  /**
   * Market structure analiz sonucu.
   */
  public static class StructureResult {
    public final boolean bosLong;      // Break of Structure - LONG
    public final boolean bosShort;     // Break of Structure - SHORT
    public final boolean chochLong;    // Change of Character - LONG
    public final boolean chochShort;   // Change of Character - SHORT
    public final double nearestResistance;
    public final double nearestSupport;
    public final double orderBlockHigh; // Order block üst seviye
    public final double orderBlockLow;  // Order block alt seviye
    public final double score;          // 0-1 arası yapı skoru

    public StructureResult(
        boolean bosLong, boolean bosShort,
        boolean chochLong, boolean chochShort,
        double nearestResistance, double nearestSupport,
        double orderBlockHigh, double orderBlockLow,
        double score
    ) {
      this.bosLong = bosLong;
      this.bosShort = bosShort;
      this.chochLong = chochLong;
      this.chochShort = chochShort;
      this.nearestResistance = nearestResistance;
      this.nearestSupport = nearestSupport;
      this.orderBlockHigh = orderBlockHigh;
      this.orderBlockLow = orderBlockLow;
      this.score = score;
    }
  }

  /**
   * Swing High noktalarını tespit eder.
   */
  public static List<SwingPoint> findSwingHighs(double[] high, int lookback) {
    List<SwingPoint> swings = new ArrayList<>();
    for (int i = lookback; i < high.length - lookback; i++) {
      boolean isSwingHigh = true;
      for (int j = i - lookback; j <= i + lookback; j++) {
        if (j != i && high[j] >= high[i]) {
          isSwingHigh = false;
          break;
        }
      }
      if (isSwingHigh) {
        swings.add(new SwingPoint(i, high[i], true));
      }
    }
    return swings;
  }

  /**
   * Swing Low noktalarını tespit eder.
   */
  public static List<SwingPoint> findSwingLows(double[] low, int lookback) {
    List<SwingPoint> swings = new ArrayList<>();
    for (int i = lookback; i < low.length - lookback; i++) {
      boolean isSwingLow = true;
      for (int j = i - lookback; j <= i + lookback; j++) {
        if (j != i && low[j] <= low[i]) {
          isSwingLow = false;
          break;
        }
      }
      if (isSwingLow) {
        swings.add(new SwingPoint(i, low[i], false));
      }
    }
    return swings;
  }

  /**
   * Market structure'ı analiz eder.
   * Not: Açık mum hariç tutulur (repaint riski önlenir).
   */
  public static StructureResult analyze(double[] high, double[] low, double[] close, double[] volume) {
    if (!Config.MARKET_STRUCTURE_ENABLED || high.length < 50) {
      return new StructureResult(false, false, false, false, Double.NaN, Double.NaN, Double.NaN, Double.NaN, 0.5);
    }

    int lookback = Config.SWING_LOOKBACK;

    // Açık mumu hariç tut - sadece kapanmış mumları analiz et
    int effectiveLength = high.length - 1;
    double[] highClosed = java.util.Arrays.copyOf(high, effectiveLength);
    double[] lowClosed = java.util.Arrays.copyOf(low, effectiveLength);
    double[] closeClosed = java.util.Arrays.copyOf(close, effectiveLength);
    double[] volumeClosed = java.util.Arrays.copyOf(volume, effectiveLength);

    List<SwingPoint> swingHighs = findSwingHighs(highClosed, lookback);
    List<SwingPoint> swingLows = findSwingLows(lowClosed, lookback);

    // Son kapanmış mum
    double lastClose = closeClosed[effectiveLength - 1];

    // Son swing high ve low'ları bul
    SwingPoint lastSwingHigh = swingHighs.isEmpty() ? null : swingHighs.get(swingHighs.size() - 1);
    SwingPoint lastSwingLow = swingLows.isEmpty() ? null : swingLows.get(swingLows.size() - 1);

    // Önceki swing high ve low
    SwingPoint prevSwingHigh = swingHighs.size() >= 2 ? swingHighs.get(swingHighs.size() - 2) : null;
    SwingPoint prevSwingLow = swingLows.size() >= 2 ? swingLows.get(swingLows.size() - 2) : null;

    // Break of Structure (BOS) - Trend devamı
    boolean bosLong = false;
    boolean bosShort = false;

    if (lastSwingHigh != null && prevSwingHigh != null) {
      // Higher High = BOS Long
      if (lastSwingHigh.price > prevSwingHigh.price) {
        bosLong = true;
      }
    }

    if (lastSwingLow != null && prevSwingLow != null) {
      // Lower Low = BOS Short
      if (lastSwingLow.price < prevSwingLow.price) {
        bosShort = true;
      }
    }

    // Change of Character (CHoCH) - Trend değişimi
    boolean chochLong = false;
    boolean chochShort = false;

    // CHoCH Long: Düşüş trendindeyken first Higher Low
    if (lastSwingLow != null && prevSwingLow != null && lastSwingLow.price > prevSwingLow.price) {
      // Önceki swing high'dan düşüş vardıysa, şimdi higher low = CHoCH Long
      if (lastSwingHigh != null && lastSwingHigh.index < lastSwingLow.index) {
        chochLong = true;
      }
    }

    // CHoCH Short: Yükseliş trendindeyken first Lower High
    if (lastSwingHigh != null && prevSwingHigh != null && lastSwingHigh.price < prevSwingHigh.price) {
      if (lastSwingLow != null && lastSwingLow.index < lastSwingHigh.index) {
        chochShort = true;
      }
    }

    // Nearest Support/Resistance
    double nearestResistance = lastSwingHigh != null ? lastSwingHigh.price : Double.NaN;
    double nearestSupport = lastSwingLow != null ? lastSwingLow.price : Double.NaN;

    // Order Block Detection
    // Order block = Trend değişiminden önceki güçlü mum
    double[] orderBlock = findOrderBlock(highClosed, lowClosed, closeClosed, volumeClosed, Config.ORDER_BLOCK_LOOKBACK);

    // Structure Score hesapla
    double score = calculateStructureScore(bosLong, bosShort, chochLong, chochShort, lastClose, nearestResistance, nearestSupport);

    return new StructureResult(
        bosLong, bosShort,
        chochLong, chochShort,
        nearestResistance, nearestSupport,
        orderBlock[0], orderBlock[1],
        score
    );
  }

  /**
   * Verilen sinyal yönü için structure skoru döndürür.
   */
  public static double getScoreForSide(StructureResult result, String side) {
    if ("LONG".equals(side)) {
      double score = 0.5;
      if (result.bosLong) score += 0.2;
      if (result.chochLong) score += 0.3;
      if (result.bosShort) score -= 0.2;
      return Math.max(0.0, Math.min(1.0, score));
    } else {
      double score = 0.5;
      if (result.bosShort) score += 0.2;
      if (result.chochShort) score += 0.3;
      if (result.bosLong) score -= 0.2;
      return Math.max(0.0, Math.min(1.0, score));
    }
  }

  private static double[] findOrderBlock(double[] high, double[] low, double[] close, double[] volume, int lookback) {
    int n = close.length;
    if (n < lookback + 5) {
      return new double[]{Double.NaN, Double.NaN};
    }

    // Son lookback mumda en yüksek hacimli mumu bul
    // Not: Gelen diziler zaten açık mum hariç tutulmuş, n-1 güvenli
    int maxVolIdx = n - 1;
    double maxVol = 0;

    for (int i = n - lookback; i <= n - 1; i++) {
      if (volume[i] > maxVol) {
        maxVol = volume[i];
        maxVolIdx = i;
      }
    }

    // Order block = yüksek hacimli mumun high/low'u
    return new double[]{high[maxVolIdx], low[maxVolIdx]};
  }

  private static double calculateStructureScore(
      boolean bosLong, boolean bosShort,
      boolean chochLong, boolean chochShort,
      double lastClose,
      double resistance, double support
  ) {
    double score = 0.5;

    // BOS puanları
    if (bosLong && !bosShort) score += 0.1;
    if (bosShort && !bosLong) score += 0.1;
    if (bosLong && bosShort) score += 0.05; // Mixed signals

    // CHoCH puanları
    if (chochLong) score += 0.15;
    if (chochShort) score += 0.15;

    // Fiyatın destek/dirence yakınlığı
    if (Double.isFinite(resistance) && Double.isFinite(support)) {
      double range = resistance - support;
      if (range > 0) {
        double position = (lastClose - support) / range;
        // 0.3-0.7 arasında = iyi pozisyon
        if (position >= 0.3 && position <= 0.7) {
          score += 0.1;
        }
      }
    }

    return Math.max(0.0, Math.min(1.0, score));
  }
}
