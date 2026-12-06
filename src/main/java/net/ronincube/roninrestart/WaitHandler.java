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

import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.server.PingOptions;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import net.elytrium.limboapi.api.Limbo;
import net.elytrium.limboapi.api.LimboSessionHandler;
import net.elytrium.limboapi.api.player.LimboPlayer;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.title.Title;

/** One waiting player: pings the backend, shows a countdown title, sends the player back. */
final class WaitHandler implements LimboSessionHandler {

  private final RoninRestart plugin;
  private final Settings settings;
  private final RegisteredServer server;
  private final PingOptions pingOptions;
  private final long startedAt = System.currentTimeMillis();
  private LimboPlayer player;
  private volatile boolean active = true;
  private volatile boolean connecting;

  WaitHandler(RoninRestart plugin, RegisteredServer server) {
    this.plugin = plugin;
    this.settings = plugin.settings;
    this.server = server;
    this.pingOptions = PingOptions.builder().timeout(Duration.ofMillis(this.settings.pingTimeoutMs)).build();
  }

  String serverName() {
    return this.server.getServerInfo().getName();
  }

  @Override
  public void onSpawn(Limbo limbo, LimboPlayer player) {
    this.player = player;
    Player proxyPlayer = player.getProxyPlayer();
    this.plugin.waiting.put(proxyPlayer.getUniqueId(), this);
    if (!this.settings.freeze) {
      player.disableFalling();
    }
    this.titleLoop();
    player.getScheduledExecutor().schedule(this::check, this.settings.checkIntervalMs, TimeUnit.MILLISECONDS);
  }

  @Override
  public void onDisconnect() {
    this.active = false;
    if (this.player != null) {
      this.plugin.left(this.player.getProxyPlayer().getUniqueId(), serverName());
    }
  }

  private long waitedSeconds() {
    return (System.currentTimeMillis() - this.startedAt) / 1000;
  }

  private void check() {
    if (!this.active || this.connecting) {
      return;
    }
    if (waitedSeconds() >= this.settings.maxWaitSeconds) {
      this.giveUp();
      return;
    }
    this.server.ping(this.pingOptions).whenComplete((ping, error) -> this.player.getScheduledExecutor().execute(() -> {
      if (!this.active || this.connecting) {
        return;
      }
      if (error != null) {
        this.player.getScheduledExecutor().schedule(this::check, this.settings.checkIntervalMs, TimeUnit.MILLISECONDS);
        return;
      }
      // Server answers pings: give it a moment to finish starting, then join in a staggered wave.
      this.connecting = true;
      long delay = this.settings.joinDelayMs + this.plugin.nextSlot(serverName()) * this.settings.staggerMs;
      this.showTitle();
      this.player.getScheduledExecutor().schedule(this::reconnect, delay, TimeUnit.MILLISECONDS);
    }));
  }

  private void reconnect() {
    if (!this.active) {
      return;
    }
    this.player.getProxyPlayer().resetTitle();
    if (this.settings.debug) {
      this.plugin.logger.info("Sending {} back to {}", this.player.getProxyPlayer().getUsername(), serverName());
    }
    this.player.disconnect(this.server);
  }

  private void giveUp() {
    Player proxyPlayer = this.player.getProxyPlayer();
    proxyPlayer.resetTitle();
    String fallbackName = this.settings.fallbackServer;
    Optional<RegisteredServer> fallback = fallbackName.isEmpty() || fallbackName.equalsIgnoreCase(serverName())
        ? Optional.empty()
        : this.plugin.proxy.getServer(fallbackName);
    this.plugin.logger.info("{} waited {}s for {}, giving up ({})", proxyPlayer.getUsername(), waitedSeconds(),
        serverName(), fallback.isPresent() ? "-> " + fallbackName : "disconnect");
    if (fallback.isPresent()) {
      proxyPlayer.sendMessage(this.plugin.text(this.settings.fallbackMessage, Placeholder.unparsed("server", fallbackName)));
      this.player.disconnect(fallback.get());
    } else {
      proxyPlayer.disconnect(this.plugin.text(this.settings.timeoutKick));
    }
  }

  private void titleLoop() {
    if (!this.active) {
      return;
    }
    this.showTitle();
    this.player.getScheduledExecutor().schedule(this::titleLoop, 1, TimeUnit.SECONDS);
  }

  private void showTitle() {
    var seconds = Placeholder.unparsed("seconds", Long.toString(waitedSeconds()));
    var server = Placeholder.unparsed("server", serverName());
    String title = this.connecting ? this.settings.connectingTitle : this.settings.waitingTitle;
    String subtitle = this.connecting ? this.settings.connectingSubtitle : this.settings.waitingSubtitle;
    this.player.getProxyPlayer().showTitle(Title.title(
        this.plugin.text(title, seconds, server),
        this.plugin.text(subtitle, seconds, server),
        Title.Times.times(Duration.ZERO, Duration.ofSeconds(3), Duration.ZERO)));
  }
}
