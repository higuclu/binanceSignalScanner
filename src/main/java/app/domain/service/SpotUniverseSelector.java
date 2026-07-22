package app.domain.service;

import app.config.Config;
import app.domain.model.BookTicker;
import app.domain.model.Candle;
import app.infrastructure.api.MarketApi;
import app.util.Log;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class SpotUniverseSelector {
  private static final int CANDIDATE_LIMIT = 75;
  private static final int MIN_HISTORY_DAYS = 90;
  private static final Set<String> EXCLUDED_BASES = Set.of(
      "USDC", "FDUSD", "TUSD", "USDP", "DAI", "USD1", "RLUSD", "U", "USDE", "PYUSD",
      "EUR", "EURI", "AEUR", "TRY", "BRL", "GBP", "AUD", "BIDR", "IDRT", "UAH",
      "PLN", "RON", "CZK", "ZAR", "JPY", "RUB", "NGN", "BVND", "PAXG", "XAUT");

  private final MarketApi api;

  public SpotUniverseSelector(MarketApi api) {
    this.api = api;
  }

  public List<String> select(int targetCount) throws Exception {
    Set<String> available = api.fetchUsdtSymbols();
    Set<String> eligible = new HashSet<>();
    for (String symbol : available) {
      if (isEligibleSymbol(symbol)) eligible.add(symbol);
    }

    List<String> volumeRanked = api.fetchTopByQuoteVolume(
        eligible, Math.max(targetCount, CANDIDATE_LIMIT), Config.MIN_PRICE);
    Map<String, BookTicker> books = api.fetchBookTickers(volumeRanked);
    List<String> selected = new ArrayList<>();
    for (String symbol : volumeRanked) {
      if (selected.size() >= targetCount) break;
      BookTicker book = books.get(symbol);
      if (!hasAcceptableSpread(book)) continue;
      if (!hasMinimumHistory(symbol)) continue;
      selected.add(symbol);
    }
    Log.info("SPOT_UNIVERSE_SELECTED", "requested", targetCount, "selected", selected.size(),
        "symbols", String.join(",", selected), "minHistoryDays", MIN_HISTORY_DAYS,
        "maxSpreadPct", Config.SCALP_MAX_SPREAD_PCT);
    return List.copyOf(selected);
  }

  static boolean isEligibleSymbol(String symbol) {
    if (symbol == null || !symbol.endsWith("USDT") || symbol.length() <= 4) return false;
    String base = symbol.substring(0, symbol.length() - 4);
    if (EXCLUDED_BASES.contains(base)) return false;
    return !(base.endsWith("UP") || base.endsWith("DOWN") || base.endsWith("BULL") || base.endsWith("BEAR"));
  }

  static boolean hasAcceptableSpread(BookTicker book) {
    if (book == null || book.bid <= 0.0 || book.ask <= book.bid) return false;
    return (book.ask - book.bid) / book.mid() <= Config.SCALP_MAX_SPREAD_PCT;
  }

  private boolean hasMinimumHistory(String symbol) {
    try {
      List<Candle> daily = api.fetchKlines(symbol, "1d", MIN_HISTORY_DAYS + 1);
      if (daily.size() < MIN_HISTORY_DAYS) return false;
      long oldest = daily.get(0).openTime;
      return System.currentTimeMillis() - oldest >= Duration.ofDays(MIN_HISTORY_DAYS - 1L).toMillis();
    } catch (Exception e) {
      Log.warn("SPOT_UNIVERSE_HISTORY_FAILED", "symbol", symbol,
          "exception", e.getClass().getSimpleName(), "message", e.getMessage());
      return false;
    }
  }
}
