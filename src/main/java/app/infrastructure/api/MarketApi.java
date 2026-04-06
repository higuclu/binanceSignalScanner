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
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;

public interface MarketApi {
  Set<String> fetchUsdtSymbols() throws Exception;
  List<String> fetchTopByQuoteVolume(Set<String> allowed, int topN, double minPrice) throws Exception;
  Map<String, BookTicker> fetchBookTickers(Collection<String> symbols) throws Exception;
  List<Candle> fetchKlines(String symbol, String interval, int limit) throws Exception;
  default List<Candle> fetchKlines(String symbol, String interval, int limit, Long endTimeExclusive) throws Exception {
    return fetchKlines(symbol, interval, limit);
  }
}
