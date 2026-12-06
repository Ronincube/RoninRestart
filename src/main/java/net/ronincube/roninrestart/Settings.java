/*
 * RoninRestart - keeps players connected while a backend server restarts.
 * Copyright (C) 2026 Ronincube
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package net.ronincube.roninrestart;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import org.yaml.snakeyaml.Yaml;

/** Values read from config.yml. Immutable; a reload builds a new instance. */
final class Settings {

  final List<String> servers;
  final Pattern triggerMessage;
  final boolean catchConnectionLoss;
  final boolean freeze;
  final String dimension;
  final long checkIntervalMs;
  final long pingTimeoutMs;
  final long joinDelayMs;
  final long staggerMs;
  final long maxWaitSeconds;
  final String fallbackServer;
  final String bypassPermission;
  final boolean debug;

  final String waitingTitle;
  final String waitingSubtitle;
  final String connectingTitle;
  final String connectingSubtitle;
  final String fallbackMessage;
  final String timeoutKick;

  private Settings(Map<String, Object> root) {
    this.servers = lowerList(root.get("servers"));
    this.triggerMessage = Pattern.compile(str(root, "trigger-message",
        "(?i)^(server closed|server is restarting|multiplayer\\.disconnect\\.server_shutdown)$"));
    this.catchConnectionLoss = bool(root, "catch-connection-loss", true);
    this.freeze = bool(root, "freeze", true);
    this.dimension = str(root, "dimension", "OVERWORLD").toUpperCase(Locale.ROOT);
    this.checkIntervalMs = Math.max(500, num(root, "check-interval-ms", 3000));
    this.pingTimeoutMs = Math.max(200, num(root, "ping-timeout-ms", 2000));
    this.joinDelayMs = Math.max(0, num(root, "join-delay-ms", 3000));
    this.staggerMs = Math.max(0, num(root, "stagger-ms", 250));
    this.maxWaitSeconds = Math.max(10, num(root, "max-wait-seconds", 300));
    this.fallbackServer = str(root, "fallback-server", "");
    this.bypassPermission = str(root, "bypass-permission", "");
    this.debug = bool(root, "debug", false);

    Map<String, Object> msg = map(root.get("messages"));
    this.waitingTitle = str(msg, "waiting-title", "<red>Server is restarting");
    this.waitingSubtitle = str(msg, "waiting-subtitle", "<gray>You will be reconnected automatically <dark_gray>(<seconds>s)");
    this.connectingTitle = str(msg, "connecting-title", "<green>Server is back");
    this.connectingSubtitle = str(msg, "connecting-subtitle", "<gray>Reconnecting...");
    this.fallbackMessage = str(msg, "fallback-message", "<red>The server did not come back in time, you were moved to <server>.");
    this.timeoutKick = str(msg, "timeout-kick", "<red>The server did not come back in time. Please reconnect later.");
  }

  static Settings load(Path file) throws IOException {
    if (!Files.exists(file)) {
      Files.createDirectories(file.getParent());
      try (InputStream in = Settings.class.getResourceAsStream("/config.yml")) {
        if (in == null) {
          throw new IOException("config.yml is missing from the jar");
        }
        Files.copy(in, file);
      }
    }
    try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
      Object data = new Yaml().load(reader);
      return new Settings(map(data));
    }
  }

  boolean handles(String serverName) {
    return this.servers.isEmpty() || this.servers.contains(serverName.toLowerCase(Locale.ROOT));
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> map(Object o) {
    return o instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
  }

  private static List<String> lowerList(Object o) {
    List<String> out = new ArrayList<>();
    if (o instanceof List<?> list) {
      for (Object e : list) {
        out.add(String.valueOf(e).toLowerCase(Locale.ROOT));
      }
    }
    return List.copyOf(out);
  }

  private static String str(Map<String, Object> m, String key, String def) {
    Object v = m.get(key);
    return v == null ? def : String.valueOf(v);
  }

  private static boolean bool(Map<String, Object> m, String key, boolean def) {
    Object v = m.get(key);
    return v instanceof Boolean b ? b : v == null ? def : Boolean.parseBoolean(String.valueOf(v));
  }

  private static long num(Map<String, Object> m, String key, long def) {
    Object v = m.get(key);
    if (v instanceof Number n) {
      return n.longValue();
    }
    try {
      return v == null ? def : Long.parseLong(String.valueOf(v).trim());
    } catch (NumberFormatException e) {
      return def;
    }
  }
}
