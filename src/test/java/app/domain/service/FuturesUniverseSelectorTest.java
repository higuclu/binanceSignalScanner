package app.domain.service;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import app.domain.model.BookTicker;
import org.junit.jupiter.api.Test;

class FuturesUniverseSelectorTest {
  @Test
  void excludesPeggedFiatAndLeveragedPairs() {
    assertFalse(FuturesUniverseSelector.isEligibleSymbol("USDCUSDT"));
    assertFalse(FuturesUniverseSelector.isEligibleSymbol("USD1USDT"));
    assertFalse(FuturesUniverseSelector.isEligibleSymbol("PAXGUSDT"));
    assertFalse(FuturesUniverseSelector.isEligibleSymbol("BTCUPUSDT"));
    assertTrue(FuturesUniverseSelector.isEligibleSymbol("BTCUSDT"));
    assertTrue(FuturesUniverseSelector.isEligibleSymbol("SOLUSDT"));
  }

  @Test
  void enforcesSpreadLimit() {
    assertTrue(FuturesUniverseSelector.hasAcceptableSpread(new BookTicker(100.00, 100.05)));
    assertFalse(FuturesUniverseSelector.hasAcceptableSpread(new BookTicker(100.00, 100.20)));
    assertFalse(FuturesUniverseSelector.hasAcceptableSpread(null));
  }
}
