package app.util;

import java.nio.file.Path;

public final class PaperRuntimePaths {
  private PaperRuntimePaths() {}

  public static Path state(String market) {
    return isSpot(market) ? Path.of("paper-trades-state-spot.bin") : Path.of("paper-trades-state.bin");
  }

  public static Path health(String market) {
    return isSpot(market) ? Path.of("runtime", "health-spot.properties") : Path.of("runtime", "health.properties");
  }

  public static Path log(String market) {
    return isSpot(market) ? Path.of("logs", "spot-application.log") : Path.of("logs", "application.log");
  }

  public static Path lock(String market) {
    return isSpot(market)
        ? Path.of("runtime", "paper-spot-instance.lock")
        : Path.of("runtime", "paper-instance.lock");
  }

  private static boolean isSpot(String market) {
    return "SPOT".equalsIgnoreCase(market);
  }
}
