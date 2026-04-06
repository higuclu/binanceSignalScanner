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
import java.util.*;

/**
 * Minimal JSON parser (no external deps).
 * Parses into: Map<String,Object>, List<Object>, String, Double, Boolean, null
 */
public final class Json {
  private Json() {}

  public static Object parse(String s) { return new Parser(s).parseValue(); }

  public static String str(Object o) { return o == null ? "" : String.valueOf(o); }

  public static double toDoubleSafe(String s) {
    try { return Double.parseDouble(s); } catch (Exception e) { return Double.NaN; }
  }

  public static double num(Object o) {
    if (o instanceof Number n) return n.doubleValue();
    if (o instanceof String s) return Double.parseDouble(s);
    throw new IllegalArgumentException("Not a number: " + o);
  }

  @SuppressWarnings("unchecked")
  public static Map<?,?> asObj(Object o) {
    if (o instanceof Map<?,?> m) return m;
    throw new IllegalArgumentException("Expected object, got: " + (o==null?"null":o.getClass()));
  }

  @SuppressWarnings("unchecked")
  public static List<?> asArr(Object o) {
    if (o instanceof List<?> a) return a;
    throw new IllegalArgumentException("Expected array, got: " + (o==null?"null":o.getClass()));
  }

  static final class Parser {
    final String s;
    int i = 0;
    Parser(String s){ this.s=s; }

    Object parseValue() {
      skipWs();
      if (i >= s.length()) throw err("Unexpected end");
      char c = s.charAt(i);
      if (c == '{') return parseObject();
      if (c == '[') return parseArray();
      if (c == '"') return parseString();
      if (c == 't' || c == 'f') return parseBoolean();
      if (c == 'n') return parseNull();
      return parseNumber();
    }

    Map<String,Object> parseObject() {
      expect('{');
      LinkedHashMap<String,Object> m = new LinkedHashMap<>();
      skipWs();
      if (peek('}')) { i++; return m; }
      while (true) {
        skipWs();
        String key = parseString();
        skipWs();
        expect(':');
        Object val = parseValue();
        m.put(key, val);
        skipWs();
        if (peek('}')) { i++; break; }
        expect(',');
      }
      return m;
    }

    List<Object> parseArray() {
      expect('[');
      ArrayList<Object> a = new ArrayList<>();
      skipWs();
      if (peek(']')) { i++; return a; }
      while (true) {
        Object v = parseValue();
        a.add(v);
        skipWs();
        if (peek(']')) { i++; break; }
        expect(',');
      }
      return a;
    }

    String parseString() {
      expect('"');
      StringBuilder sb = new StringBuilder();
      while (i < s.length()) {
        char c = s.charAt(i++);
        if (c == '"') break;
        if (c == '\\') {
          if (i >= s.length()) throw err("Bad escape");
          char e = s.charAt(i++);
          switch (e) {
            case '"': sb.append('"'); break;
            case '\\': sb.append('\\'); break;
            case '/': sb.append('/'); break;
            case 'b': sb.append('\b'); break;
            case 'f': sb.append('\f'); break;
            case 'n': sb.append('\n'); break;
            case 'r': sb.append('\r'); break;
            case 't': sb.append('\t'); break;
            case 'u':
              if (i + 4 > s.length()) throw err("Bad unicode escape");
              String hex = s.substring(i, i+4);
              i += 4;
              sb.append((char) Integer.parseInt(hex, 16));
              break;
            default: throw err("Unknown escape: \\" + e);
          }
        } else {
          sb.append(c);
        }
      }
      return sb.toString();
    }

    Boolean parseBoolean() {
      if (s.startsWith("true", i)) { i += 4; return Boolean.TRUE; }
      if (s.startsWith("false", i)) { i += 5; return Boolean.FALSE; }
      throw err("Bad boolean");
    }

    Object parseNull() {
      if (s.startsWith("null", i)) { i += 4; return null; }
      throw err("Bad null");
    }

    Double parseNumber() {
      int start = i;
      if (peek('-')) i++;
      while (i < s.length() && Character.isDigit(s.charAt(i))) i++;
      if (i < s.length() && s.charAt(i) == '.') {
        i++;
        while (i < s.length() && Character.isDigit(s.charAt(i))) i++;
      }
      if (i < s.length() && (s.charAt(i) == 'e' || s.charAt(i) == 'E')) {
        i++;
        if (i < s.length() && (s.charAt(i) == '+' || s.charAt(i) == '-')) i++;
        while (i < s.length() && Character.isDigit(s.charAt(i))) i++;
      }
      String num = s.substring(start, i);
      try { return Double.valueOf(num); } catch (Exception e) { throw err("Bad number: " + num); }
    }

    void skipWs() {
      while (i < s.length()) {
        char c = s.charAt(i);
        if (c==' '||c=='\n'||c=='\r'||c=='\t') i++;
        else break;
      }
    }

    boolean peek(char c) { return i < s.length() && s.charAt(i) == c; }

    void expect(char c) {
      if (i >= s.length() || s.charAt(i) != c) throw err("Expected '" + c + "'");
      i++;
    }

    RuntimeException err(String msg) { return new RuntimeException(msg + " at pos " + i); }
  }
}
