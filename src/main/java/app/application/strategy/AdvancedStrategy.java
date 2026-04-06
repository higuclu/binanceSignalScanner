package app.application.strategy;

import app.config.*;
import app.domain.model.*;
import app.domain.indicator.*;
import app.domain.analysis.*;
import app.domain.service.*;
import app.infrastructure.api.*;
import app.infrastructure.store.*;
import app.application.backtest.*;
import app.application.report.*;
import app.application.notify.*;
import app.util.*;
import java.util.*;

/**
 * Advanced Signal Strategy
 *
 * Uses AdvancedAnalysisEngine for comprehensive multi-criteria analysis.
 * Generates detailed signal reports with full reasoning.
 */
public final class AdvancedStrategy {
  private final MarketApi api;
  private final String market;
  private final boolean allowShort;
  private final String primaryTimeframe;

  public AdvancedStrategy(MarketApi api, String market, boolean allowShort, String primaryTimeframe) {
    this.api = api;
    this.market = market;
    this.allowShort = allowShort;
    this.primaryTimeframe = primaryTimeframe;
  }

  public List<AdvancedSignal> scan(List<String> symbols) throws Exception {
    List<AdvancedSignal> signals = new ArrayList<>();

    for (String symbol : symbols) {
      try {
        AdvancedAnalysisEngine engine = new AdvancedAnalysisEngine(api, symbol, allowShort);
        AdvancedAnalysisEngine.AnalysisResult analysis = engine.analyze(primaryTimeframe);

        // Only create signal if not NO TRADE
        if (!"NO TRADE".equals(analysis.signalType)) {
          AdvancedSignal signal = new AdvancedSignal();
          signal.symbol = symbol;
          signal.signalType = analysis.signalType;
          signal.entry = analysis.entry;
          signal.stopLoss = analysis.stopLoss;
          signal.tp1 = analysis.tp1;
          signal.tp2 = analysis.tp2;
          signal.tp3 = analysis.tp3;
          signal.riskReward = analysis.riskReward;
          signal.confidenceScore = analysis.confidenceScore;
          signal.reasoning = analysis.reasoning;
          signal.analysis = analysis;
          signal.market = market;

          signals.add(signal);
        }
      } catch (Exception e) {
        // Skip symbol on error
      }
    }

    return signals;
  }

  public static class AdvancedSignal {
    public String symbol;
    public String signalType;        // "SPOT LONG", "FUTURES LONG", "FUTURES SHORT"
    public double entry;
    public double stopLoss;
    public double tp1;
    public double tp2;
    public double tp3;
    public double riskReward;
    public double confidenceScore;   // 0-100
    public String reasoning;
    public AdvancedAnalysisEngine.AnalysisResult analysis;
    public String market;

    /**
     * Generate detailed report for Telegram (HTML format)
     */
    public String toDetailedReport() {
      StringBuilder sb = new StringBuilder();

      // Header
      sb.append("🎯 <b>").append(signalType).append("</b>\n");
      sb.append("Symbol: <code>").append(symbol).append("</code>\n");
      sb.append("Market: ").append(market.toUpperCase()).append("\n");
      sb.append("Confidence: ").append(String.format("%.0f%%", confidenceScore)).append("\n\n");

      // Market Regime
      sb.append("📊 <b>MARKET REGIME</b>\n");
      sb.append("• ").append(analysis.regime.description).append("\n");
      sb.append("• Trend: ").append(analysis.regime.trendDirection).append("\n\n");

      // Multi-Timeframe Summary
      sb.append("⏰ <b>MULTI TIMEFRAME</b>\n");
      String[] tfs = {"1d", "4h", "1h", "15m", "5m"};
      for (String tf : tfs) {
        AdvancedAnalysisEngine.TimeframeAnalysis ta = analysis.timeframes.get(tf);
        if (ta != null) {
          String emoji = "BULLISH".equals(ta.trend) ? "🟢" : "BEARISH".equals(ta.trend) ? "🔴" : "⚪";
          sb.append("• ").append(tf.toUpperCase()).append(": ").append(emoji).append(" ").append(ta.trend).append("\n");
        }
      }
      sb.append("\n");

      // Indicator Analysis
      sb.append("📈 <b>INDICATORS</b>\n");
      sb.append("• EMA: ").append(formatEMAStatus(analysis.emaStructure)).append("\n");
      sb.append("• RSI: ").append(String.format("%.1f", analysis.rsiAnalysis.rsi));
      if (analysis.rsiAnalysis.divergence.bullishDivergence) sb.append(" (Bullish Div)");
      if (analysis.rsiAnalysis.divergence.bearishDivergence) sb.append(" (Bearish Div)");
      sb.append("\n");
      sb.append("• MACD: ").append(formatMACDStatus(analysis.macdAnalysis)).append("\n");
      sb.append("• ADX: ").append(String.format("%.1f", analysis.adxAnalysis.adx));
      if (analysis.adxAnalysis.strongTrend) sb.append(" (Strong Trend)");
      if (analysis.adxAnalysis.weakTrend) sb.append(" (Weak Trend)");
      sb.append("\n");
      sb.append("• ATR: ").append(String.format("%.2f%%", analysis.atrAnalysis.atrPct)).append("\n");
      sb.append("• Volume: ").append(String.format("%.1fx", analysis.volumeAnalysis.volumeRatio));
      if (analysis.volumeAnalysis.spike) sb.append(" (Spike!)");
      sb.append("\n\n");

      // Support/Resistance
      if (!analysis.srLevels.supports.isEmpty() || !analysis.srLevels.resistances.isEmpty()) {
        sb.append("🎚 <b>S/R LEVELS</b>\n");
        SupportResistance.Level nearSupport = analysis.srLevels.getNearestSupport(entry, 0.05);
        SupportResistance.Level nearResistance = analysis.srLevels.getNearestResistance(entry, 0.05);
        if (nearSupport != null) {
          sb.append("• Support: ").append(String.format("%.6f", nearSupport.price)).append("\n");
        }
        if (nearResistance != null) {
          sb.append("• Resistance: ").append(String.format("%.6f", nearResistance.price)).append("\n");
        }
        sb.append("\n");
      }

      // Fibonacci
      if (analysis.fibLevels != null && analysis.fibLevels.isInGoldenZone(entry)) {
        sb.append("🌟 <b>FIBONACCI</b>\n");
        sb.append("• Price in Golden Zone (0.382-0.618)\n\n");
      }

      // Patterns
      if (analysis.patterns.hasBullishPattern() || analysis.patterns.hasBearishPattern()) {
        sb.append("🔍 <b>PATTERNS</b>\n");
        PatternDetector.Pattern bullish = analysis.patterns.getStrongestBullish();
        PatternDetector.Pattern bearish = analysis.patterns.getStrongestBearish();
        if (bullish != null) {
          sb.append("• ").append(bullish.name).append(" (").append(String.format("%.0f%%", bullish.confidence * 100)).append(")\n");
        }
        if (bearish != null) {
          sb.append("• ").append(bearish.name).append(" (").append(String.format("%.0f%%", bearish.confidence * 100)).append(")\n");
        }
        sb.append("\n");
      }

      // Futures Data
      if (analysis.futuresData != null) {
        sb.append("💰 <b>FUTURES DATA</b>\n");
        sb.append("• Funding Rate: ").append(String.format("%.4f%%", analysis.futuresData.fundingRatePct())).append("\n");
        sb.append("• OI: $").append(formatLargeNumber(analysis.futuresData.openInterestValue)).append("\n\n");
      }

      // Score
      sb.append("⚖️ <b>CONFLUENCE SCORE</b>\n");
      sb.append("• Total Score: ").append(analysis.totalScore).append("\n");
      sb.append("• Criteria: ").append(analysis.criteriaCount).append("\n");
      sb.append("• Confidence: ").append(String.format("%.0f/100", confidenceScore)).append("\n\n");

      // Trade Plan
      sb.append("💼 <b>TRADE PLAN</b>\n");
      sb.append("• Entry: <code>").append(String.format("%.6f", entry)).append("</code>\n");
      sb.append("• Stop: <code>").append(String.format("%.6f", stopLoss)).append("</code>");
      sb.append(" (").append(String.format("%.2f%%", Math.abs((entry - stopLoss) / entry * 100))).append(")\n");
      sb.append("• TP1: <code>").append(String.format("%.6f", tp1)).append("</code>\n");
      sb.append("• TP2: <code>").append(String.format("%.6f", tp2)).append("</code>\n");
      sb.append("• TP3: <code>").append(String.format("%.6f", tp3)).append("</code>\n");
      sb.append("• R:R: ").append(String.format("1:%.2f", riskReward)).append("\n\n");

      // Reasoning
      sb.append("💡 <b>REASONING</b>\n");
      sb.append(reasoning).append("\n\n");

      // Invalidation
      if (analysis.invalidationReason != null) {
        sb.append("⚠️ <b>WARNING</b>\n");
        sb.append(analysis.invalidationReason).append("\n\n");
      }

      sb.append("---\n");
      sb.append("Generated: ").append(new Date()).append("\n");

      return sb.toString();
    }

    private String formatEMAStatus(AdvancedAnalysisEngine.EMAStructure ema) {
      if (ema.strongBullish) return "Strong Bullish (20>50>100>200)";
      if (ema.strongBearish) return "Strong Bearish (20<50<100<200)";
      if (ema.ema20 > ema.ema50) return "Bullish (20>50)";
      if (ema.ema20 < ema.ema50) return "Bearish (20<50)";
      return "Neutral";
    }

    private String formatMACDStatus(AdvancedAnalysisEngine.MACDAnalysis macd) {
      if (macd.bullishCross) return "Bullish Cross";
      if (macd.bearishCross) return "Bearish Cross";
      if (macd.macdLine > macd.signalLine) return "Bullish";
      if (macd.macdLine < macd.signalLine) return "Bearish";
      return "Neutral";
    }

    private String formatLargeNumber(double num) {
      if (num > 1_000_000_000) return String.format("%.2fB", num / 1_000_000_000);
      if (num > 1_000_000) return String.format("%.2fM", num / 1_000_000);
      if (num > 1_000) return String.format("%.2fK", num / 1_000);
      return String.format("%.2f", num);
    }
  }
}
