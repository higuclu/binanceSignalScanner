package app.application.report;

import app.config.*;
import app.domain.model.*;
import app.domain.indicator.*;
import app.domain.analysis.*;
import app.domain.service.*;
import app.infrastructure.api.*;
import app.infrastructure.store.*;
import app.application.strategy.*;
import app.application.backtest.*;
import app.application.notify.*;
import app.util.*;
import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

public final class SignalReport {
  private SignalReport() {}

  public static void run(String pathStr) {
    Path path = Paths.get(pathStr);
    if (!Files.exists(path)) {
      System.out.println("Report: file not found: " + path);
      return;
    }

    int total = 0;
    int triggered = 0;
    int pending = 0;
    int noPrice = 0;
    int otherStatus = 0;

    double scoreSum = 0.0;
    int scoreCount = 0;
    double scoreTrigSum = 0.0;
    int scoreTrigCount = 0;

    double distSum = 0.0;
    int distCount = 0;
    double distTrigSum = 0.0;
    int distTrigCount = 0;

    Map<String, Integer> bySymbol = new HashMap<>();
    Map<String, Integer> bySide = new HashMap<>();

    String minTs = null;
    String maxTs = null;

    try (BufferedReader br = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
      String line;
      boolean first = true;
      while ((line = br.readLine()) != null) {
        if (first) { first = false; continue; }
        if (line.isBlank()) continue;

        List<String> f = parseCsvLine(line);
        if (f.size() < 15) continue;

        total++;
        String ts = f.get(0);
        if (minTs == null || ts.compareTo(minTs) < 0) minTs = ts;
        if (maxTs == null || ts.compareTo(maxTs) > 0) maxTs = ts;

        String symbol = f.get(3);
        String side = f.get(4);
        String status = f.get(11);

        bySymbol.put(symbol, bySymbol.getOrDefault(symbol, 0) + 1);
        bySide.put(side, bySide.getOrDefault(side, 0) + 1);

        if ("TRIGGERED".equals(status)) triggered++;
        else if ("PENDING".equals(status)) pending++;
        else if ("NO_PRICE".equals(status)) noPrice++;
        else otherStatus++;

        double score = parseDouble(f.get(10));
        if (Double.isFinite(score)) {
          scoreSum += score; scoreCount++;
          if ("TRIGGERED".equals(status)) { scoreTrigSum += score; scoreTrigCount++; }
        }

        double dist = parseDouble(f.get(13));
        if (Double.isFinite(dist)) {
          distSum += dist; distCount++;
          if ("TRIGGERED".equals(status)) { distTrigSum += dist; distTrigCount++; }
        }
      }
    } catch (IOException e) {
      System.out.println("Report error: " + e.getMessage());
      return;
    }

    System.out.println("Report: " + path);
    System.out.println("range=" + (minTs == null ? "-" : minTs) + " .. " + (maxTs == null ? "-" : maxTs));
    System.out.println("total=" + total
        + " | triggered=" + triggered
        + " | pending=" + pending
        + " | noPrice=" + noPrice
        + " | other=" + otherStatus);

    if (scoreCount > 0) {
      System.out.println("avgScore=" + fmt(scoreSum / scoreCount)
          + " | avgScoreTriggered=" + (scoreTrigCount == 0 ? "-" : fmt(scoreTrigSum / scoreTrigCount)));
    }
    if (distCount > 0) {
      System.out.println("avgDistPct=" + fmtPct(distSum / distCount)
          + " | avgDistPctTriggered=" + (distTrigCount == 0 ? "-" : fmtPct(distTrigSum / distTrigCount)));
    }

    System.out.println("bySide=" + topList(bySide, 4));
    System.out.println("topSymbols=" + topList(bySymbol, 8));
  }

  private static String topList(Map<String, Integer> map, int limit) {
    List<Map.Entry<String, Integer>> list = new ArrayList<>(map.entrySet());
    list.sort((a,b) -> Integer.compare(b.getValue(), a.getValue()));
    StringBuilder sb = new StringBuilder();
    int n = Math.min(limit, list.size());
    for (int i = 0; i < n; i++) {
      if (i > 0) sb.append(", ");
      Map.Entry<String, Integer> e = list.get(i);
      sb.append(e.getKey()).append("=").append(e.getValue());
    }
    return sb.toString();
  }

  private static String fmt(double x) {
    return String.format(Locale.US, "%.3f", x);
  }

  private static String fmtPct(double x) {
    return String.format(Locale.US, "%.3f%%", x * 100.0);
  }

  private static double parseDouble(String s) {
    if (s == null || s.isBlank()) return Double.NaN;
    try { return Double.parseDouble(s); } catch (Exception e) { return Double.NaN; }
  }

  private static List<String> parseCsvLine(String line) {
    List<String> out = new ArrayList<>();
    StringBuilder sb = new StringBuilder();
    boolean inQuotes = false;
    for (int i = 0; i < line.length(); i++) {
      char c = line.charAt(i);
      if (inQuotes) {
        if (c == '"') {
          if (i + 1 < line.length() && line.charAt(i + 1) == '"') {
            sb.append('"'); i++;
          } else {
            inQuotes = false;
          }
        } else {
          sb.append(c);
        }
      } else {
        if (c == '"') inQuotes = true;
        else if (c == ',') { out.add(sb.toString()); sb.setLength(0); }
        else sb.append(c);
      }
    }
    out.add(sb.toString());
    return out;
  }
}
