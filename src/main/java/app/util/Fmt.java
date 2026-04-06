package app.util;

import app.config.*;
import app.domain.model.*;
import app.domain.indicator.*;
import app.domain.analysis.*;
import app.domain.service.*;
import app.infrastructure.api.*;
import app.infrastructure.store.*;
import app.application.strategy.*;
import app.application.backtest.*;
import app.application.report.*;
import app.application.notify.*;
import java.util.Locale;

public final class Fmt {
  private Fmt() {}

  public static String price(double x) {
    if (!Double.isFinite(x)) return "NaN";
    if (x >= 1000) return String.format(Locale.US, "%.2f", x);
    if (x >= 1) return String.format(Locale.US, "%.4f", x);
    return String.format(Locale.US, "%.6f", x);
  }

  public static String pct(double x) {
    return String.format(Locale.US, "%.2f%%", x * 100.0);
  }
}
