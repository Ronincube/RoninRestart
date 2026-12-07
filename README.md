# RoninRestart

A small [Velocity](https://papermc.io/software/velocity) plugin that keeps players connected while a backend server restarts.

Normally, when a backend server stops, its players are kicked to the fallback server or disconnected. With RoninRestart they stay where they are: the screen freezes on the last world, a title says the server is restarting, and they are sent back automatically as soon as it is up again.

Made for [Ronincube](https://ronincube.net).

## How it works

1. The backend kicks the player with its shutdown message (`Server closed`, the `/restart` message, or no message at all on a crash).
2. Instead of passing the kick on, the proxy moves the player into a [LimboAPI](https://github.com/Elytrium/LimboAPI) virtual server. With `freeze: true` no respawn is sent, so the client keeps rendering the world it was in.
3. The proxy pings the backend every few seconds. Once it answers, players are sent back in a staggered wave.
4. If the server does not come back within `max-wait-seconds`, players go to `fallback-server` (or are disconnected).

Kicks with any other message (bans, anti-cheat, `/kick`) are passed through untouched.

## Requirements

- Velocity 3.4+ (tested on Velocity 4.2)
- [LimboAPI](https://github.com/Elytrium/LimboAPI/releases) 1.1.27+ or 1.2.x (required, it handles the client protocol versions)

## Download

Grab the jar from [Releases](https://github.com/Ronincube/RoninRestart/releases).

## Install

1. Put LimboAPI and `RoninRestart-<version>.jar` into the proxy `plugins/` folder.
2. Start the proxy once, then edit `plugins/roninrestart/config.yml`:
   - `servers`: which backends to watch.
   - `trigger-message`: must match your backend's shutdown message (turn on `debug: true` and stop a server once to see what it sends).
3. `/roninrestart reload`.

The proxy itself must stay up: restarting Velocity disconnects everyone anyway.

## Commands and permissions

| command | permission | |
|---|---|---|
| `/roninrestart status` | `roninrestart.admin` | players waiting, per server |
| `/roninrestart reload` | `roninrestart.admin` | reload config (refused while players are waiting) |

`bypass-permission` (empty by default): players with it are kicked normally. Players with a `*` wildcard match any permission.

## Build

```
# LimboAPI is only needed to compile; drop its jar into libs/
mkdir -p libs && cp /path/to/limboapi-*.jar libs/
./gradlew build      # -> build/libs/RoninRestart-<version>.jar
```

## Credits

The kick callback and the "no respawn" freeze trick follow [LimboReconnect](https://github.com/Elytrium/LimboReconnect) by Elytrium. RoninRestart is a separate, smaller implementation.

## License

GPL-3.0, see [LICENSE](LICENSE).
