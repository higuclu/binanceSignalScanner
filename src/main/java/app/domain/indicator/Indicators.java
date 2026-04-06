package app.domain.indicator;

import app.config.*;
import app.domain.model.*;
import app.domain.analysis.*;
import app.domain.service.*;
import app.infrastructure.api.*;
import app.infrastructure.store.*;
import app.application.strategy.*;
import app.application.backtest.*;
import app.application.report.*;
import app.application.notify.*;
import app.util.*;
import java.util.Arrays;

public final class Indicators {
  private Indicators() {}

  // ============================================================================
  // TEMEL GÖSTERGELER
  // ============================================================================

  public static double[] ema(double[] values, int period) {
    double[] out = new double[values.length];
    double k = 2.0 / (period + 1.0);

    int warm = Math.min(period, values.length);
    double seed = 0.0;
    for (int i = 0; i < warm; i++) seed += values[i];
    seed /= warm;

    Arrays.fill(out, seed);

    double prev = seed;
    for (int i = period; i < values.length; i++) {
      prev = values[i] * k + prev * (1.0 - k);
      out[i] = prev;
    }
    return out;
  }

  public static double[] sma(double[] values, int period) {
    double[] out = new double[values.length];
    if (values.length < period) {
      Arrays.fill(out, values.length > 0 ? values[0] : 0);
      return out;
    }

    double sum = 0;
    for (int i = 0; i < period; i++) sum += values[i];

    for (int i = 0; i < period - 1; i++) out[i] = sum / period;
    out[period - 1] = sum / period;

    for (int i = period; i < values.length; i++) {
      sum = sum - values[i - period] + values[i];
      out[i] = sum / period;
    }
    return out;
  }

  public static double[] rsi(double[] closes, int period) {
    double[] out = new double[closes.length];
    Arrays.fill(out, 50.0);

    if (closes.length <= period + 1) return out;

    double avgGain = 0.0, avgLoss = 0.0;
    for (int i = 1; i <= period; i++) {
      double diff = closes[i] - closes[i - 1];
      if (diff >= 0) avgGain += diff;
      else avgLoss += -diff;
    }
    avgGain /= period;
    avgLoss /= period;

    out[period] = calcRsi(avgGain, avgLoss);

    for (int i = period + 1; i < closes.length; i++) {
      double diff = closes[i] - closes[i - 1];
      double gain = Math.max(0.0, diff);
      double loss = Math.max(0.0, -diff);
      avgGain = (avgGain * (period - 1) + gain) / period;
      avgLoss = (avgLoss * (period - 1) + loss) / period;
      out[i] = calcRsi(avgGain, avgLoss);
    }
    return out;
  }

  private static double calcRsi(double avgGain, double avgLoss) {
    if (avgLoss == 0.0) return 100.0;
    double rs = avgGain / avgLoss;
    return 100.0 - (100.0 / (1.0 + rs));
  }

  public static double[] atr(double[] highs, double[] lows, double[] closes, int period) {
    double[] tr = new double[highs.length];
    tr[0] = highs[0] - lows[0];
    for (int i = 1; i < highs.length; i++) {
      double h = highs[i], l = lows[i], pc = closes[i - 1];
      double v1 = h - l;
      double v2 = Math.abs(h - pc);
      double v3 = Math.abs(l - pc);
      tr[i] = Math.max(v1, Math.max(v2, v3));
    }

    double[] out = new double[tr.length];
    int warm = Math.min(period, tr.length);
    double seed = 0.0;
    for (int i = 0; i < warm; i++) seed += tr[i];
    seed /= warm;

    Arrays.fill(out, seed);

    double prev = seed;
    for (int i = period; i < tr.length; i++) {
      prev = (prev * (period - 1) + tr[i]) / period;
      out[i] = prev;
    }
    return out;
  }

  // ============================================================================
  // MACD (Moving Average Convergence Divergence)
  // ============================================================================

  public static class MacdResult {
    public final double[] macdLine;
    public final double[] signalLine;
    public final double[] histogram;

    public MacdResult(double[] macdLine, double[] signalLine, double[] histogram) {
      this.macdLine = macdLine;
      this.signalLine = signalLine;
      this.histogram = histogram;
    }
  }

  public static MacdResult macd(double[] closes, int fastPeriod, int slowPeriod, int signalPeriod) {
    double[] emaFast = ema(closes, fastPeriod);
    double[] emaSlow = ema(closes, slowPeriod);

    double[] macdLine = new double[closes.length];
    for (int i = 0; i < closes.length; i++) {
      macdLine[i] = emaFast[i] - emaSlow[i];
    }

    double[] signalLine = ema(macdLine, signalPeriod);

    double[] histogram = new double[closes.length];
    for (int i = 0; i < closes.length; i++) {
      histogram[i] = macdLine[i] - signalLine[i];
    }

    return new MacdResult(macdLine, signalLine, histogram);
  }

  public static MacdResult macd(double[] closes) {
    return macd(closes, Config.MACD_FAST, Config.MACD_SLOW, Config.MACD_SIGNAL);
  }

  /**
   * MACD sinyali: 1 = bullish crossover, -1 = bearish crossover, 0 = no signal
   */
  public static int macdSignal(MacdResult macd, int idx) {
    if (idx < 1) return 0;

    boolean crossUp = macd.macdLine[idx] > macd.signalLine[idx] &&
                      macd.macdLine[idx - 1] <= macd.signalLine[idx - 1];
    boolean crossDown = macd.macdLine[idx] < macd.signalLine[idx] &&
                        macd.macdLine[idx - 1] >= macd.signalLine[idx - 1];

    if (crossUp) return 1;
    if (crossDown) return -1;
    return 0;
  }

  /**
   * MACD trend yönü: true = bullish (MACD > Signal), false = bearish
   */
  public static boolean macdBullish(MacdResult macd, int idx) {
    return macd.macdLine[idx] > macd.signalLine[idx];
  }

  // ============================================================================
  // STOCHASTIC RSI
  // ============================================================================

  public static class StochRsiResult {
    public final double[] k;
    public final double[] d;

    public StochRsiResult(double[] k, double[] d) {
      this.k = k;
      this.d = d;
    }
  }

  public static StochRsiResult stochRsi(double[] closes, int rsiPeriod, int stochPeriod, int kSmooth, int dSmooth) {
    double[] rsiValues = rsi(closes, rsiPeriod);

    double[] stochK = new double[closes.length];
    Arrays.fill(stochK, 50.0);

    for (int i = stochPeriod; i < rsiValues.length; i++) {
      double minRsi = Double.MAX_VALUE;
      double maxRsi = Double.MIN_VALUE;

      for (int j = i - stochPeriod + 1; j <= i; j++) {
        minRsi = Math.min(minRsi, rsiValues[j]);
        maxRsi = Math.max(maxRsi, rsiValues[j]);
      }

      double range = maxRsi - minRsi;
      if (range > 0) {
        stochK[i] = ((rsiValues[i] - minRsi) / range) * 100.0;
      } else {
        stochK[i] = 50.0;
      }
    }

    double[] smoothK = sma(stochK, kSmooth);
    double[] smoothD = sma(smoothK, dSmooth);

    return new StochRsiResult(smoothK, smoothD);
  }

  public static StochRsiResult stochRsi(double[] closes) {
    return stochRsi(closes, 14, 14, 3, 3);
  }

  // ============================================================================
  // DIVERGENCE DETECTION
  // ============================================================================

  public static class DivergenceResult {
    public final boolean bullishDivergence;  // Fiyat düşük low, RSI yüksek low
    public final boolean bearishDivergence;  // Fiyat yüksek high, RSI düşük high
    public final double strength;            // 0-1 arası divergence gücü

    public DivergenceResult(boolean bullishDivergence, boolean bearishDivergence, double strength) {
      this.bullishDivergence = bullishDivergence;
      this.bearishDivergence = bearishDivergence;
      this.strength = strength;
    }
  }

  public static DivergenceResult detectDivergence(double[] closes, double[] rsi, int lookback) {
    int n = closes.length;
    if (n < lookback + 6) {
      return new DivergenceResult(false, false, 0.0);
    }

    // Son kapanmış mumu kullan (n-2), açık mum repaint riski oluşturur
    int idx = n - 2;

    // Son lookback mumda en düşük ve en yüksek noktaları bul
    int lowestPriceIdx = idx;
    int highestPriceIdx = idx;
    double lowestPrice = closes[idx];
    double highestPrice = closes[idx];

    for (int i = idx - lookback; i < idx; i++) {
      if (closes[i] < lowestPrice) {
        lowestPrice = closes[i];
        lowestPriceIdx = i;
      }
      if (closes[i] > highestPrice) {
        highestPrice = closes[i];
        highestPriceIdx = i;
      }
    }

    boolean bullishDiv = false;
    boolean bearishDiv = false;
    double strength = 0.0;

    // Bullish Divergence: Fiyat yeni low yaparken RSI daha yüksek low yapıyor
    if (closes[idx] <= lowestPrice * 1.005 && lowestPriceIdx < idx - 3) {
      // Fiyat son low'a yakın veya altında
      if (rsi[idx] > rsi[lowestPriceIdx] + 3) {
        // RSI daha yüksek
        bullishDiv = true;
        double rsiDiff = rsi[idx] - rsi[lowestPriceIdx];
        strength = Math.min(1.0, rsiDiff / 20.0);
      }
    }

    // Bearish Divergence: Fiyat yeni high yaparken RSI daha düşük high yapıyor
    if (closes[idx] >= highestPrice * 0.995 && highestPriceIdx < idx - 3) {
      // Fiyat son high'a yakın veya üstünde
      if (rsi[idx] < rsi[highestPriceIdx] - 3) {
        // RSI daha düşük
        bearishDiv = true;
        double rsiDiff = rsi[highestPriceIdx] - rsi[idx];
        strength = Math.max(strength, Math.min(1.0, rsiDiff / 20.0));
      }
    }

    return new DivergenceResult(bullishDiv, bearishDiv, strength);
  }

  // ============================================================================
  // BOLLINGER BANDS
  // ============================================================================

  public static class BollingerResult {
    public final double[] upper;
    public final double[] middle;
    public final double[] lower;
    public final double[] bandwidth;

    public BollingerResult(double[] upper, double[] middle, double[] lower, double[] bandwidth) {
      this.upper = upper;
      this.middle = middle;
      this.lower = lower;
      this.bandwidth = bandwidth;
    }
  }

  public static BollingerResult bollinger(double[] closes, int period, double stdDevMult) {
    double[] middle = sma(closes, period);
    double[] upper = new double[closes.length];
    double[] lower = new double[closes.length];
    double[] bandwidth = new double[closes.length];

    for (int i = 0; i < closes.length; i++) {
      if (i < period - 1) {
        upper[i] = middle[i];
        lower[i] = middle[i];
        bandwidth[i] = 0;
        continue;
      }

      double sum = 0;
      for (int j = i - period + 1; j <= i; j++) {
        double diff = closes[j] - middle[i];
        sum += diff * diff;
      }
      double stdDev = Math.sqrt(sum / period);

      upper[i] = middle[i] + (stdDev * stdDevMult);
      lower[i] = middle[i] - (stdDev * stdDevMult);
      bandwidth[i] = (upper[i] - lower[i]) / middle[i];
    }

    return new BollingerResult(upper, middle, lower, bandwidth);
  }

  public static BollingerResult bollinger(double[] closes) {
    return bollinger(closes, 20, 2.0);
  }

  // ============================================================================
  // VOLUME ANALYSIS
  // ============================================================================

  /**
   * Volume Moving Average
   */
  public static double[] volumeMA(double[] volume, int period) {
    return sma(volume, period);
  }

  /**
   * Volume spike: current volume / average volume ratio (RVOL)
   * Rulebook sec. 2: RVOL = Volume_now / AvgVolume_20
   */
  public static double volumeRatio(double[] volume, int idx, int lookback) {
    if (idx < lookback) return 1.0;

    double sum = 0;
    for (int i = idx - lookback; i < idx; i++) {
      sum += volume[i];
    }
    double avg = sum / lookback;

    if (avg <= 0) return 1.0;
    return volume[idx] / avg;
  }

  /**
   * RVOL with default 20-bar lookback (rulebook standard)
   */
  public static double volumeRatio(double[] volume, int idx) {
    return volumeRatio(volume, idx, 20);
  }

  // ============================================================================
  // TREND STRENGTH
  // ============================================================================

  /**
   * ADX benzeri trend gücü hesaplaması (basitleştirilmiş).
   * 0-100 arası, 25+ = güçlü trend
   */
  public static double[] trendStrength(double[] highs, double[] lows, double[] closes, int period) {
    double[] out = new double[closes.length];
    if (closes.length < period + 1) {
      Arrays.fill(out, 25.0);
      return out;
    }

    double[] tr = new double[closes.length];
    double[] plusDM = new double[closes.length];
    double[] minusDM = new double[closes.length];

    tr[0] = highs[0] - lows[0];
    plusDM[0] = 0;
    minusDM[0] = 0;

    for (int i = 1; i < closes.length; i++) {
      double h = highs[i], l = lows[i], pc = closes[i - 1];
      double ph = highs[i - 1], pl = lows[i - 1];

      tr[i] = Math.max(h - l, Math.max(Math.abs(h - pc), Math.abs(l - pc)));

      double upMove = h - ph;
      double downMove = pl - l;

      plusDM[i] = (upMove > downMove && upMove > 0) ? upMove : 0;
      minusDM[i] = (downMove > upMove && downMove > 0) ? downMove : 0;
    }

    double[] atr = ema(tr, period);
    double[] plusDI = new double[closes.length];
    double[] minusDI = new double[closes.length];
    double[] dx = new double[closes.length];

    for (int i = period; i < closes.length; i++) {
      double sumPlusDM = 0, sumMinusDM = 0;
      for (int j = i - period + 1; j <= i; j++) {
        sumPlusDM += plusDM[j];
        sumMinusDM += minusDM[j];
      }

      if (atr[i] > 0) {
        plusDI[i] = (sumPlusDM / atr[i]) * 100 / period;
        minusDI[i] = (sumMinusDM / atr[i]) * 100 / period;
      }

      double diSum = plusDI[i] + minusDI[i];
      if (diSum > 0) {
        dx[i] = Math.abs(plusDI[i] - minusDI[i]) / diSum * 100;
      }
    }

    // ADX = EMA of DX
    out = ema(dx, period);
    return out;
  }
}
