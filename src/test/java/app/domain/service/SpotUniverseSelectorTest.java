package app.domain.service;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import app.domain.model.BookTicker;
import org.junit.jupiter.api.Test;

class SpotUniverseSelectorTest {
  @Test
  void excludesPeggedFiatAndLeveragedPairs() {
    assertFalse(SpotUniverseSelector.isEligibleSymbol("USDCUSDT"));
    assertFalse(SpotUniverseSelector.isEligibleSymbol("USD1USDT"));
    assertFalse(SpotUniverseSelector.isEligibleSymbol("EURUSDT"));
    assertFalse(SpotUniverseSelector.isEligibleSymbol("PAXGUSDT"));
    assertFalse(SpotUniverseSelector.isEligibleSymbol("BTCUPUSDT"));
    assertTrue(SpotUniverseSelector.isEligibleSymbol("BTCUSDT"));
    assertTrue(SpotUniverseSelector.isEligibleSymbol("SOLUSDT"));
  }

  @Test
  void enforcesSpreadLimit() {
    assertTrue(SpotUniverseSelector.hasAcceptableSpread(new BookTicker(100.00, 100.05)));
    assertFalse(SpotUniverseSelector.hasAcceptableSpread(new BookTicker(100.00, 100.20)));
    assertFalse(SpotUniverseSelector.hasAcceptableSpread(null));
  }
}
