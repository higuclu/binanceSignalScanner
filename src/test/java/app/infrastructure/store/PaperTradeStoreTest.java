package app.infrastructure.store;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import app.domain.model.Direction;
import app.domain.model.PaperTrade;
import app.domain.service.AdvancedAnalysisEngine;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PaperTradeStoreTest {
  @TempDir Path tempDir;

  @Test
  void activeTradeSurvivesStoreRestart() {
    Path state = tempDir.resolve("paper-state.bin");
    AdvancedAnalysisEngine.AnalysisResult analysis = new AdvancedAnalysisEngine.AnalysisResult();
    analysis.signalType = "FUTURES LONG";
    analysis.intendedDirection = Direction.LONG;
    analysis.entry = 100.0;
    analysis.stopLoss = 98.0;
    analysis.tp1 = 102.0;
    analysis.tp2 = 105.0;
    analysis.tp3 = 107.0;
    analysis.reasoning = "test";
    PaperTrade trade = PaperTrade.fromAnalysis("BTCUSDT", "FUTURES", analysis, 123L);

    PaperTradeStore first = new PaperTradeStore(state);
    first.saveTrade(trade);
    PaperTradeStore restarted = new PaperTradeStore(state);

    assertEquals(1, restarted.listPendingTrades().size());
    assertTrue(restarted.findActiveBySymbol("BTCUSDT").isPresent());
    assertEquals(100.0, restarted.findActiveBySymbol("BTCUSDT").orElseThrow().entryPrice);
  }

  @Test
  void replayMetadataSurvivesStoreRestart() {
    Path state = tempDir.resolve("replay-state.bin");
    AdvancedAnalysisEngine.AnalysisResult analysis = new AdvancedAnalysisEngine.AnalysisResult();
    analysis.signalType = "FUTURES LONG";
    analysis.intendedDirection = Direction.LONG;
    analysis.entry = 100.0;
    analysis.stopLoss = 98.0;
    analysis.tp1 = 102.0;
    analysis.tp2 = 105.0;
    analysis.tp3 = 107.0;
    analysis.reasoning = "test";
    PaperTrade trade = PaperTrade.fromAnalysis("ETHUSDT", "FUTURES", analysis, 123L);
    trade.replayEvaluated = true;
    trade.replayedBars = 12;

    new PaperTradeStore(state).saveTrade(trade);
    PaperTrade restored = new PaperTradeStore(state).findActiveBySymbol("ETHUSDT").orElseThrow();
    assertTrue(restored.replayEvaluated);
    assertEquals(12, restored.replayedBars);
  }
}
