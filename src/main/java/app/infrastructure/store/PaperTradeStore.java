package app.infrastructure.store;

import app.config.*;
import app.domain.model.*;
import app.domain.indicator.*;
import app.domain.analysis.*;
import app.domain.service.*;
import app.infrastructure.api.*;
import app.application.strategy.*;
import app.application.backtest.*;
import app.application.report.*;
import app.application.notify.*;
import app.util.*;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

public final class PaperTradeStore {
  private final ConcurrentMap<String, PaperTrade> trades = new ConcurrentHashMap<>();

  public void saveTrade(PaperTrade trade) {
    if (trade != null) {
      trades.put(trade.id, trade);
    }
  }

  public List<PaperTrade> listPendingTrades() {
    List<PaperTrade> out = new ArrayList<>();
    for (PaperTrade trade : trades.values()) {
      if (trade.status == PaperTrade.Status.PENDING) {
        out.add(trade);
      }
    }
    out.sort(Comparator.comparingLong(t -> t.signalTime));
    return out;
  }

  public List<PaperTrade> listOpenTrades() {
    List<PaperTrade> out = new ArrayList<>();
    for (PaperTrade trade : trades.values()) {
      if (trade.status == PaperTrade.Status.OPEN) {
        out.add(trade);
      }
    }
    out.sort(Comparator.comparingLong(t -> t.entryTime));
    return out;
  }

  public Optional<PaperTrade> findActiveBySymbol(String symbol) {
    if (symbol == null) return Optional.empty();
    for (PaperTrade trade : trades.values()) {
      if ((trade.status == PaperTrade.Status.PENDING || trade.status == PaperTrade.Status.OPEN) &&
          symbol.equalsIgnoreCase(trade.symbol)) {
        return Optional.of(trade);
      }
    }
    return Optional.empty();
  }

  public void closeTrade(PaperTrade trade) {
    if (trade != null) {
      if (trade.status != PaperTrade.Status.CANCELLED) {
        trade.status = PaperTrade.Status.CLOSED;
      }
      trades.put(trade.id, trade);
    }
  }

  public void cancelTrade(PaperTrade trade, String reason) {
    if (trade != null) {
      trade.status = PaperTrade.Status.CANCELLED;
      trade.closeReason = reason == null ? "" : reason;
      trades.put(trade.id, trade);
    }
  }

  public Collection<PaperTrade> listAllTrades() {
    return trades.values();
  }
}
