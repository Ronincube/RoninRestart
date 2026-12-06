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

import com.google.inject.Inject;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.player.KickedFromServerEvent;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.event.proxy.ProxyShutdownEvent;
import com.velocitypowered.api.plugin.PluginContainer;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import net.elytrium.limboapi.api.Limbo;
import net.elytrium.limboapi.api.LimboFactory;
import net.elytrium.limboapi.api.chunk.Dimension;
import net.elytrium.limboapi.api.chunk.VirtualWorld;
import net.elytrium.limboapi.api.event.LoginLimboRegisterEvent;
import net.elytrium.limboapi.api.player.GameMode;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.flattener.ComponentFlattener;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.slf4j.Logger;

/**
 * When a backend server shuts down, its players are moved into a LimboAPI virtual server instead of
 * being disconnected. With {@code freeze: true} no respawn is sent, so the client keeps showing the
 * last world and looks frozen. The proxy pings the backend and sends everyone back once it is up.
 */
public final class RoninRestart {

  private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.builder()
      .flattener(ComponentFlattener.basic()).build();

  final ProxyServer proxy;
  final Logger logger;
  final MiniMessage mm = MiniMessage.miniMessage();
  private final Path dataDirectory;
  private final LimboFactory factory;

  volatile Settings settings;
  private volatile Limbo limbo;
  final Map<UUID, WaitHandler> waiting = new ConcurrentHashMap<>();
  private final Map<String, AtomicInteger> slots = new ConcurrentHashMap<>();

  @Inject
  public RoninRestart(ProxyServer proxy, Logger logger, @DataDirectory Path dataDirectory) {
    this.proxy = proxy;
    this.logger = logger;
    this.dataDirectory = dataDirectory;
    this.factory = (LimboFactory) proxy.getPluginManager().getPlugin("limboapi")
        .flatMap(PluginContainer::getInstance)
        .orElseThrow(() -> new IllegalStateException("RoninRestart needs LimboAPI"));
  }

  @Subscribe
  public void onInit(ProxyInitializeEvent event) throws Exception {
    reload();
    this.proxy.getCommandManager().register(
        this.proxy.getCommandManager().metaBuilder("roninrestart").plugin(this).build(), new AdminCommand());
  }

  @Subscribe
  public void onShutdown(ProxyShutdownEvent event) {
    Limbo current = this.limbo;
    if (current != null) {
      current.dispose();
    }
  }

  /** Reloads config.yml and rebuilds the limbo. Refused while players are waiting in it. */
  synchronized void reload() throws Exception {
    if (!this.waiting.isEmpty()) {
      throw new IllegalStateException(this.waiting.size() + " player(s) are waiting, reload later");
    }
    Settings s = Settings.load(this.dataDirectory.resolve("config.yml"));
    VirtualWorld world = this.factory.createVirtualWorld(Dimension.valueOf(s.dimension), 0, 100, 0, 0f, 0f);
    Limbo fresh = this.factory.createLimbo(world)
        .setName("RoninRestart")
        // freeze: no JoinGame/Respawn, the client keeps rendering the world it was in
        .setShouldRejoin(!s.freeze)
        .setShouldRespawn(!s.freeze)
        .setGameMode(GameMode.ADVENTURE);
    Limbo old = this.limbo;
    this.limbo = fresh;
    this.settings = s;
    if (old != null) {
      old.dispose();
    }
    this.logger.info("Watching servers {} (freeze: {}, max wait: {}s, fallback: '{}')",
        s.servers.isEmpty() ? "ALL" : s.servers, s.freeze, s.maxWaitSeconds, s.fallbackServer);
  }

  @Subscribe
  public void onLoginLimboRegister(LoginLimboRegisterEvent event) {
    // Chain instead of overwrite, so another plugin's kick callback still works.
    Function<KickedFromServerEvent, Boolean> previous = event.getOnKickCallback();
    event.setOnKickCallback(kick -> {
      if (this.tryHold(kick)) {
        return true;
      }
      return previous != null && Boolean.TRUE.equals(previous.apply(kick));
    });
  }

  private boolean tryHold(KickedFromServerEvent kick) {
    Settings s = this.settings;
    Player player = kick.getPlayer();
    String serverName = kick.getServer().getServerInfo().getName();
    if (kick.kickedDuringServerConnect() || !s.handles(serverName)) {
      return false;
    }
    if (!s.bypassPermission.isEmpty() && player.hasPermission(s.bypassPermission)) {
      return false;
    }
    Optional<Component> reason = kick.getServerKickReason();
    boolean match = reason.isPresent()
        ? s.triggerMessage.matcher(PLAIN.serialize(reason.get()).trim()).matches()
        : s.catchConnectionLoss;
    if (s.debug) {
      this.logger.info("{} kicked from {}: '{}' -> hold={}", player.getUsername(), serverName,
          reason.map(PLAIN::serialize).orElse("<connection lost>"), match);
    }
    if (!match) {
      return false;
    }
    hold(player, kick.getServer());
    return true;
  }

  private void hold(Player player, RegisteredServer server) {
    clearServerBossBars(player);
    player.getTabList().clearAll();
    this.logger.info("{} is waiting for {} to come back", player.getUsername(), server.getServerInfo().getName());
    this.limbo.spawnPlayer(player, new WaitHandler(this, server));
  }

  /**
   * Server boss bars would otherwise stay on screen and be duplicated after the reconnect. Velocity has
   * no API for this, so the proxy internals are reached by reflection (no compile-time dependency on
   * velocity-proxy). Failure is harmless: at worst an old boss bar stays visible.
   */
  @SuppressWarnings("unchecked")
  private void clearServerBossBars(Player player) {
    try {
      Object connection = player.getClass().getMethod("getConnection").invoke(player);
      Object handler = connection.getClass().getMethod("getActiveSessionHandler").invoke(connection);
      if (handler == null) {
        return;
      }
      java.lang.reflect.Method getBars = handler.getClass().getMethod("getServerBossBars");
      java.util.List<UUID> bars = (java.util.List<UUID>) getBars.invoke(handler);
      if (bars.isEmpty()) {
        return;
      }
      ClassLoader loader = handler.getClass().getClassLoader();
      Class<?> packetClass = Class.forName("com.velocitypowered.proxy.protocol.packet.BossBarPacket", true, loader);
      int remove = packetClass.getField("REMOVE").getInt(null);
      java.lang.reflect.Method write = connection.getClass().getMethod("delayedWrite", Object.class);
      for (UUID bar : bars) {
        Object packet = packetClass.getConstructor().newInstance();
        packetClass.getMethod("setUuid", UUID.class).invoke(packet, bar);
        packetClass.getMethod("setAction", int.class).invoke(packet, remove);
        write.invoke(connection, packet);
      }
      bars.clear();
    } catch (ReflectiveOperationException | RuntimeException e) {
      if (this.settings.debug) {
        this.logger.warn("Could not clear boss bars of {}: {}", player.getUsername(), e.toString());
      }
    }
  }

  /** Order of a player in the reconnect wave for a server, so they do not all join in the same tick. */
  int nextSlot(String server) {
    return this.slots.computeIfAbsent(server, k -> new AtomicInteger()).getAndIncrement();
  }

  void left(UUID uuid, String server) {
    this.waiting.remove(uuid);
    if (this.waiting.values().stream().noneMatch(h -> h.serverName().equals(server))) {
      this.slots.remove(server);
    }
  }

  Component text(String miniMessage, TagResolver... tags) {
    return this.mm.deserialize(miniMessage, tags);
  }

  private final class AdminCommand implements SimpleCommand {

    @Override
    public void execute(Invocation invocation) {
      String sub = invocation.arguments().length > 0 ? invocation.arguments()[0] : "status";
      if (sub.equalsIgnoreCase("reload")) {
        try {
          reload();
          invocation.source().sendMessage(text("<green>RoninRestart reloaded."));
        } catch (Exception e) {
          invocation.source().sendMessage(text("<red>Reload failed: <msg>",
              net.kyori.adventure.text.minimessage.tag.resolver.Placeholder.unparsed("msg", String.valueOf(e.getMessage()))));
        }
        return;
      }
      StringBuilder sb = new StringBuilder("<gray>Waiting: <white>" + waiting.size());
      waiting.values().stream()
          .collect(java.util.stream.Collectors.groupingBy(WaitHandler::serverName, java.util.stream.Collectors.counting()))
          .forEach((server, count) -> sb.append("<gray>, ").append(server).append(": <white>").append(count));
      invocation.source().sendMessage(text(sb.toString()));
    }

    @Override
    public boolean hasPermission(Invocation invocation) {
      return invocation.source().hasPermission("roninrestart.admin");
    }

    @Override
    public java.util.List<String> suggest(Invocation invocation) {
      return java.util.List.of("status", "reload");
    }
  }
}
