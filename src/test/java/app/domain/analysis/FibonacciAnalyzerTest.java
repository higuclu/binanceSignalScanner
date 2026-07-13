package app.domain.analysis;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class FibonacciAnalyzerTest {
  @Test
  void lowBeforeHighIsAnUpImpulse() {
    double[] highs = series(60, 100);
    double[] lows = series(60, 99);
    double[] closes = series(60, 99.5);
    lows[15] = 80;
    highs[45] = 130;

    FibonacciAnalyzer.FibResult result = FibonacciAnalyzer.calculate(highs, lows, closes, 50);

    assertNotNull(result);
    assertTrue(result.isUptrend);
  }

  @Test
  void highBeforeLowIsADownImpulse() {
    double[] highs = series(60, 100);
    double[] lows = series(60, 99);
    double[] closes = series(60, 99.5);
    highs[15] = 130;
    lows[45] = 80;

    FibonacciAnalyzer.FibResult result = FibonacciAnalyzer.calculate(highs, lows, closes, 50);

    assertNotNull(result);
    assertFalse(result.isUptrend);
  }

  private static double[] series(int size, double value) {
    double[] values = new double[size];
    java.util.Arrays.fill(values, value);
    return values;
  }
}
