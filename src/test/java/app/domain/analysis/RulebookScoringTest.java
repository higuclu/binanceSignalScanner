package app.domain.analysis;

import static org.junit.jupiter.api.Assertions.assertEquals;

import app.domain.indicator.Indicators;
import app.domain.model.Direction;
import app.domain.service.AdvancedAnalysisEngine;
import java.util.List;
import org.junit.jupiter.api.Test;

class RulebookScoringTest {
  @Test
  void bullishTrendCannotScoreForShortDirection() {
    AdvancedAnalysisEngine.EMAStructure ema = new AdvancedAnalysisEngine.EMAStructure();
    ema.ema20 = 120;
    ema.ema50 = 110;
    ema.ema100 = 100;
    ema.ema200 = 90;
    ema.strongBullish = true;

    assertEquals(25.0, RulebookScoring.calculateTrendScore(
        ema, tf(Direction.LONG), tf(Direction.LONG), tf(Direction.LONG), Direction.LONG));
    assertEquals(0.0, RulebookScoring.calculateTrendScore(
        ema, tf(Direction.LONG), tf(Direction.LONG), tf(Direction.LONG), Direction.SHORT));
  }

  @Test
  void bullishMomentumCannotScoreForShortDirection() {
    AdvancedAnalysisEngine.RSIAnalysis rsi = new AdvancedAnalysisEngine.RSIAnalysis();
    rsi.rsi = 62;
    rsi.divergence = new Indicators.DivergenceResult(false, false, 0);
    AdvancedAnalysisEngine.MACDAnalysis macd = new AdvancedAnalysisEngine.MACDAnalysis();
    macd.macdLine = 2;
    macd.signalLine = 1;
    macd.histogram = 1;

    assertEquals(20.0, RulebookScoring.calculateMomentumScore(rsi, macd, Direction.LONG));
    assertEquals(0.0, RulebookScoring.calculateMomentumScore(rsi, macd, Direction.SHORT));
  }

  @Test
  void formationScoreUsesRequestedSide() {
    PatternDetector.Pattern bullish = new PatternDetector.Pattern(
        "Bullish Engulfing", "BULLISH", 1, 2, 0.8, "test");
    PatternDetector.PatternResult patterns = new PatternDetector.PatternResult(
        List.of(bullish), List.of(), List.of());

    assertEquals(7.0, RulebookScoring.calculateFormationScore(patterns, Direction.LONG));
    assertEquals(0.0, RulebookScoring.calculateFormationScore(patterns, Direction.SHORT));
  }

  @Test
  void volumeWithoutDirectionalBreakoutIsCapped() {
    AdvancedAnalysisEngine.VolumeAnalysis volume = new AdvancedAnalysisEngine.VolumeAnalysis();
    volume.volumeRatio = 2.0;

    assertEquals(5.0, RulebookScoring.calculateVolumeScore(volume, false));
    assertEquals(15.0, RulebookScoring.calculateVolumeScore(volume, true));
  }

  private static AdvancedAnalysisEngine.TimeframeAnalysis tf(Direction direction) {
    AdvancedAnalysisEngine.TimeframeAnalysis tf = new AdvancedAnalysisEngine.TimeframeAnalysis();
    tf.direction = direction;
    return tf;
  }
}
