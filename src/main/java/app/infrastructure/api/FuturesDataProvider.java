package app.infrastructure.api;

import app.config.*;
import app.domain.model.*;
import app.domain.indicator.*;
import app.domain.analysis.*;
import app.domain.service.*;
import app.infrastructure.store.*;
import app.application.strategy.*;
import app.application.backtest.*;
import app.application.report.*;
import app.application.notify.*;
import app.util.*;

public interface FuturesDataProvider {
  FuturesData fetchFuturesData(String symbol) throws Exception;
}
