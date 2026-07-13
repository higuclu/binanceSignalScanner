package app.application.backtest;

import static org.junit.jupiter.api.Assertions.assertEquals;

import app.domain.model.Direction;
import java.util.NavigableMap;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

class BacktestFundingTest {
  @Test
  void positiveFundingIsPaidByLongAndReceivedByShort() {
    NavigableMap<Long, Double> funding = new TreeMap<>();
    funding.put(200L, 0.0001);
    funding.put(300L, 0.0002);

    Backtest.BacktestTrade longTrade = trade(Direction.LONG);
    Backtest.applyFundingCashFlows(longTrade, funding);
    assertEquals(-0.0003, longTrade.fundingPnl, 1e-12);
    assertEquals(-0.0003, longTrade.pnl, 1e-12);

    Backtest.BacktestTrade shortTrade = trade(Direction.SHORT);
    Backtest.applyFundingCashFlows(shortTrade, funding);
    assertEquals(0.0003, shortTrade.fundingPnl, 1e-12);
    assertEquals(0.0003, shortTrade.pnl, 1e-12);
  }

  private static Backtest.BacktestTrade trade(Direction direction) {
    Backtest.BacktestTrade trade = new Backtest.BacktestTrade();
    trade.direction = direction;
    trade.entryTime = 100L;
    trade.exitTime = 400L;
    trade.pnl = 0.0;
    return trade;
  }
}
