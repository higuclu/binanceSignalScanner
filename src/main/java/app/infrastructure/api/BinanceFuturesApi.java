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
import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import java.util.stream.Collectors;

public final class BinanceFuturesApi implements MarketApi, FuturesDataProvider {
  private final String base;
  private HttpClient http;
  private long lastClientRefresh;

  // Her 5 dakikada bir HTTP client'ı yenile (GOAWAY hatasını önlemek için)
  private static final long CLIENT_REFRESH_MS = 5 * 60 * 1000;
  private static final int MAX_RETRIES = 3;
  private static final long RETRY_DELAY_MS = 1000;

  public BinanceFuturesApi(String base) {
    this.base = base;
    this.http = createHttpClient();
    this.lastClientRefresh = System.currentTimeMillis();
  }

  private HttpClient createHttpClient() {
    return HttpClient.newBuilder()
        .version(HttpClient.Version.HTTP_1_1) // HTTP/1.1 daha stabil uzun süreli bağlantılar için
        .connectTimeout(Duration.ofSeconds(10))
        .build();
  }

  private void refreshClientIfNeeded() {
    long now = System.currentTimeMillis();
    if (now - lastClientRefresh > CLIENT_REFRESH_MS) {
      this.http = createHttpClient();
      this.lastClientRefresh = now;
    }
  }

  public Set<String> fetchUsdtPerpetualSymbols() throws Exception {
    String body = getWithRetry(base + "/fapi/v1/exchangeInfo");
    Object json = Json.parse(body);
    Map<?,?> root = Json.asObj(json);
    List<?> syms = Json.asArr(root.get("symbols"));

    Set<String> out = new HashSet<>();
    for (Object el : syms) {
      Map<?,?> o = Json.asObj(el);
      String status = Json.str(o.get("status"));
      String contractType = Json.str(o.get("contractType"));
      String quoteAsset = Json.str(o.get("quoteAsset"));
      String symbol = Json.str(o.get("symbol"));
      if ("TRADING".equals(status) && "PERPETUAL".equals(contractType) && "USDT".equals(quoteAsset)) {
        out.add(symbol);
      }
    }
    return out;
  }

  @Override
  public Set<String> fetchUsdtSymbols() throws Exception {
    return fetchUsdtPerpetualSymbols();
  }

  @Override
  public List<String> fetchTopByQuoteVolume(Set<String> allowed, int topN, double minPrice) throws Exception {
    String body = getWithRetry(base + "/fapi/v1/ticker/24hr");
    Object json = Json.parse(body);
    List<?> arr = Json.asArr(json);

    class Row { final String sym; final double qv; final double last; Row(String s,double q,double l){sym=s;qv=q;last=l;} }

    List<Row> rows = new ArrayList<>();
    for (Object el : arr) {
      Map<?,?> o = Json.asObj(el);
      String sym = Json.str(o.get("symbol"));
      if (!allowed.contains(sym)) continue;

      double qv = Json.toDoubleSafe(Json.str(o.get("quoteVolume")));
      double last = Json.toDoubleSafe(Json.str(o.get("lastPrice")));
      if (!Double.isFinite(qv) || !Double.isFinite(last)) continue;
      if (last < minPrice) continue;

      rows.add(new Row(sym, qv, last));
    }

    rows.sort((a,b) -> Double.compare(b.qv, a.qv));
    return rows.stream().limit(topN).map(r -> r.sym).collect(Collectors.toList());
  }

  @Override
  public Map<String, BookTicker> fetchBookTickers(Collection<String> symbols) throws Exception {
    Set<String> allow = new HashSet<>(symbols);
    String body = getWithRetry(base + "/fapi/v1/ticker/bookTicker");
    Object json = Json.parse(body);
    List<?> arr = Json.asArr(json);

    Map<String, BookTicker> out = new HashMap<>();
    for (Object el : arr) {
      Map<?,?> o = Json.asObj(el);
      String sym = Json.str(o.get("symbol"));
      if (!allow.contains(sym)) continue;

      double bid = Json.toDoubleSafe(Json.str(o.get("bidPrice")));
      double ask = Json.toDoubleSafe(Json.str(o.get("askPrice")));
      if (!Double.isFinite(bid) || !Double.isFinite(ask)) continue;
      out.put(sym, new BookTicker(bid, ask));
    }
    return out;
  }

  @Override
  public List<Candle> fetchKlines(String symbol, String interval, int limit) throws Exception {
    return fetchKlines(symbol, interval, limit, null);
  }

  @Override
  public List<Candle> fetchKlines(String symbol, String interval, int limit, Long endTimeExclusive) throws Exception {
    int safeLimit = Math.min(Math.max(limit, 1), 1000);
    String url = base + "/fapi/v1/klines?symbol=" + symbol + "&interval=" + interval + "&limit=" + safeLimit;
    if (endTimeExclusive != null && endTimeExclusive > 0L) {
      url += "&endTime=" + (endTimeExclusive - 1L);
    }
    String body = getWithRetry(url);

    Object json = Json.parse(body);
    List<?> arr = Json.asArr(json);

    List<Candle> out = new ArrayList<>(arr.size());
    for (Object rowObj : arr) {
      List<?> row = Json.asArr(rowObj);
      long openTime = ((Number) row.get(0)).longValue();
      double open = Json.num(row.get(1));
      double high = Json.num(row.get(2));
      double low  = Json.num(row.get(3));
      double close= Json.num(row.get(4));
      double volume = Json.num(row.get(5));
      out.add(new Candle(openTime, open, high, low, close, volume));
    }
    return out;
  }

  private String getWithRetry(String url) throws Exception {
    refreshClientIfNeeded();

    Exception lastError = null;

    for (int attempt = 1; attempt <= MAX_RETRIES; attempt++) {
      try {
        return get(url);
      } catch (IOException e) {
        lastError = e;
        String msg = e.getMessage();

        // GOAWAY veya connection reset hatalarında client'ı yenile
        if (msg != null && (msg.contains("GOAWAY") || msg.contains("reset") || msg.contains("closed"))) {
          this.http = createHttpClient();
          this.lastClientRefresh = System.currentTimeMillis();
        }

        if (attempt < MAX_RETRIES) {
          Thread.sleep(RETRY_DELAY_MS * attempt);
        }
      }
    }

    throw lastError != null ? lastError : new IOException("Request failed after " + MAX_RETRIES + " attempts");
  }

  private String get(String url) throws Exception {
    HttpRequest req = HttpRequest.newBuilder()
        .uri(URI.create(url))
        .timeout(Duration.ofSeconds(15))
        .GET()
        .header("User-Agent", "signal-scanner/2.0")
        .build();

    HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());

    if (resp.statusCode() != 200) {
      throw new IOException("HTTP " + resp.statusCode() + " for " + url + " -> " + shorten(resp.body(), 200));
    }
    return resp.body();
  }

  /**
   * Fetch funding rate, mark price, and other futures-specific data.
   * Uses /fapi/v1/premiumIndex endpoint.
   */
  public FuturesData fetchFuturesData(String symbol) throws Exception {
    String url = base + "/fapi/v1/premiumIndex?symbol=" + symbol;
    String body = getWithRetry(url);

    Object json = Json.parse(body);
    Map<?,?> root = Json.asObj(json);

    String sym = Json.str(root.get("symbol"));
    double markPrice = Json.toDoubleSafe(Json.str(root.get("markPrice")));
    double indexPrice = Json.toDoubleSafe(Json.str(root.get("indexPrice")));
    double fundingRate = Json.toDoubleSafe(Json.str(root.get("lastFundingRate")));
    long fundingTime = root.get("nextFundingTime") != null
        ? ((Number) root.get("nextFundingTime")).longValue()
        : 0L;

    // For lastPrice, we'll use indexPrice as fallback (mark price is close enough)
    double lastPrice = indexPrice > 0 ? indexPrice : markPrice;

    // Fetch open interest separately
    double openInterest = 0.0;
    double openInterestValue = 0.0;
    try {
      String oiUrl = base + "/fapi/v1/openInterest?symbol=" + symbol;
      String oiBody = getWithRetry(oiUrl);
      Object oiJson = Json.parse(oiBody);
      Map<?,?> oiRoot = Json.asObj(oiJson);

      openInterest = Json.toDoubleSafe(Json.str(oiRoot.get("openInterest")));

      // Calculate OI value (openInterest * markPrice)
      openInterestValue = openInterest * markPrice;
    } catch (Exception e) {
      // If OI fetch fails, continue with 0 values
    }

    return new FuturesData(sym, fundingRate, fundingTime, markPrice, lastPrice, openInterest, openInterestValue);
  }

  /**
   * Fetch funding rate history for a symbol.
   * Returns list of [timestamp, fundingRate] pairs.
   * Limit: max 1000 records.
   */
  public List<double[]> fetchFundingRateHistory(String symbol, int limit) throws Exception {
    String url = base + "/fapi/v1/fundingRate?symbol=" + symbol + "&limit=" + Math.min(limit, 1000);
    String body = getWithRetry(url);

    Object json = Json.parse(body);
    List<?> arr = Json.asArr(json);

    List<double[]> out = new ArrayList<>();
    for (Object el : arr) {
      Map<?,?> o = Json.asObj(el);
      long time = ((Number) o.get("fundingTime")).longValue();
      double rate = Json.toDoubleSafe(Json.str(o.get("fundingRate")));
      out.add(new double[]{time, rate});
    }
    return out;
  }

  private static String shorten(String s, int max) {
    if (s == null) return "";
    return s.length() <= max ? s : s.substring(0, max) + "...";
  }

}
