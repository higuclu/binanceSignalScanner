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
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/**
 * .env dosyasından environment variables okur.
 */
public final class EnvLoader {
  private static final Map<String, String> envVars = new HashMap<>();
  private static boolean loaded = false;

  private EnvLoader() {}

  /**
   * .env dosyasını yükler.
   */
  public static void load() {
    if (loaded) return;

    Path envFile = Path.of(".env");
    if (!Files.exists(envFile)) {
      envFile = Path.of(System.getProperty("user.dir"), ".env");
    }

    if (Files.exists(envFile)) {
      try {
        Files.readAllLines(envFile).forEach(line -> {
          line = line.trim();
          if (line.isEmpty() || line.startsWith("#")) return;

          int idx = line.indexOf('=');
          if (idx > 0) {
            String key = line.substring(0, idx).trim();
            String value = line.substring(idx + 1).trim();
            // Remove quotes if present
            if ((value.startsWith("\"") && value.endsWith("\"")) ||
                (value.startsWith("'") && value.endsWith("'"))) {
              value = value.substring(1, value.length() - 1);
            }
            envVars.put(key, value);
          }
        });
        System.out.println("[EnvLoader] Loaded .env file");
      } catch (IOException e) {
        System.err.println("[EnvLoader] Failed to load .env: " + e.getMessage());
      }
    }

    loaded = true;
  }

  /**
   * Environment variable değerini döndürür.
   * Önce .env'den, yoksa System.getenv'den bakar.
   */
  public static String get(String key) {
    load();
    String value = envVars.get(key);
    if (value != null) return value;
    return System.getenv(key);
  }

  /**
   * Environment variable değerini döndürür, yoksa default değer.
   */
  public static String get(String key, String defaultValue) {
    String value = get(key);
    return value != null ? value : defaultValue;
  }
}
