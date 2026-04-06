package app.domain.model;

import app.config.*;
import app.domain.indicator.*;
import app.domain.analysis.*;
import app.domain.service.*;
import app.infrastructure.api.*;
import app.infrastructure.store.*;
import app.application.strategy.*;
import app.application.backtest.*;
import app.application.report.*;
import app.application.notify.*;
import app.util.*;

public enum Direction {
  LONG,
  SHORT,
  NEUTRAL;

  public boolean isLong() {
    return this == LONG;
  }

  public boolean isShort() {
    return this == SHORT;
  }

  public boolean isNeutral() {
    return this == NEUTRAL;
  }

  public String trendLabel() {
    return switch (this) {
      case LONG -> "BULLISH";
      case SHORT -> "BEARISH";
      case NEUTRAL -> "NEUTRAL";
    };
  }

  public String sideLabel() {
    return switch (this) {
      case LONG -> "LONG";
      case SHORT -> "SHORT";
      case NEUTRAL -> "NEUTRAL";
    };
  }
}
