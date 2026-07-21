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
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Map;

public final class PaperTradeStore {
  private final ConcurrentMap<String, PaperTrade> trades = new ConcurrentHashMap<>();
  private final Path statePath;

  public PaperTradeStore() {
    this(Path.of("paper-trades-state.bin"));
  }

  public PaperTradeStore(Path statePath) {
    this.statePath = statePath == null ? Path.of("paper-trades-state.bin") : statePath;
    loadState();
  }

  public void saveTrade(PaperTrade trade) {
    if (trade != null) {
      trades.put(trade.id, trade);
      persistState();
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
      persistState();
    }
  }

  public void cancelTrade(PaperTrade trade, String reason) {
    if (trade != null) {
      trade.status = PaperTrade.Status.CANCELLED;
      trade.closeReason = reason == null ? "" : reason;
      trades.put(trade.id, trade);
      persistState();
    }
  }

  public Collection<PaperTrade> listAllTrades() {
    return List.copyOf(trades.values());
  }

  @SuppressWarnings("unchecked")
  private synchronized void loadState() {
    if (!Files.isRegularFile(statePath)) return;
    try (ObjectInputStream input = new ObjectInputStream(Files.newInputStream(statePath))) {
      Object value = input.readObject();
      if (value instanceof Map<?, ?> map) {
        for (Map.Entry<?, ?> entry : map.entrySet()) {
          if (entry.getKey() instanceof String id && entry.getValue() instanceof PaperTrade trade) {
            // States written by the pre-chronological replay engine can be
            // identified by overshooting the configured maximum in one cycle.
            if (!trade.replayEvaluated && trade.barsOpen > Config.SCALP_BACKTEST_MAX_BARS_AFTER_SIGNAL) {
              trade.replayEvaluated = true;
              trade.replayedBars = trade.barsOpen;
            }
            trades.put(id, trade);
          }
        }
      }
    } catch (Exception e) {
      throw new IllegalStateException("Paper trade state could not be loaded: " + statePath, e);
    }
  }

  private synchronized void persistState() {
    Path absolute = statePath.toAbsolutePath();
    Path parent = absolute.getParent();
    Path temp = absolute.resolveSibling(absolute.getFileName() + ".tmp");
    try {
      if (parent != null) Files.createDirectories(parent);
      try (ObjectOutputStream output = new ObjectOutputStream(Files.newOutputStream(temp))) {
        output.writeObject(new HashMap<>(trades));
      }
      try {
        Files.move(temp, absolute, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
      } catch (java.nio.file.AtomicMoveNotSupportedException e) {
        Files.move(temp, absolute, StandardCopyOption.REPLACE_EXISTING);
      }
    } catch (Exception e) {
      throw new IllegalStateException("Paper trade state could not be persisted: " + statePath, e);
    }
  }
}
