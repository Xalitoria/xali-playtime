# Public API

`playtime/api` (`net.xalitoria.playtime:api`) exposes XaliPlaytime's public API through Bukkit's `ServicesManager`. All interfaces and enums use **JDK and Bukkit types only** (no Kotlin runtime types, function types, or default method bodies), so both Java plugins and Kotlin plugins shading their own Kotlin runtime can consume it safely.

All durations are in **milliseconds**, and timestamps (`firstSeen`, `lastSeen`) are UTC milliseconds since the Unix epoch.

## Gradle & Maven Setup

XaliPlaytime's API is published to `https://maven.xali.host/releases`. Always declare it as **`compileOnly`** (or Maven `provided`)—the XaliPlaytime plugin jar supplies the API classes at runtime.

### Gradle (Kotlin DSL)

```kotlin
repositories {
    maven("https://maven.xali.host/releases")
}

dependencies {
    compileOnly("net.xalitoria.playtime:api:0.4.3")
}
```

### Maven

```xml
<repositories>
    <repository>
        <id>xali-releases</id>
        <url>https://maven.xali.host/releases</url>
    </repository>
</repositories>

<dependencies>
    <dependency>
        <groupId>net.xalitoria.playtime</groupId>
        <artifactId>api</artifactId>
        <version>0.4.3</version>
        <scope>provided</scope>
    </dependency>
</dependencies>
```

### Plugin Dependency Declaration

Declare XaliPlaytime in your `paper-plugin.yml` (or `plugin.yml`) so it enables before your plugin calls `XaliPlaytimeApi.get()`:

```yaml
# paper-plugin.yml
dependencies:
  server:
    XaliPlaytime:
      load: BEFORE
      required: true # or false if optional
```

## Accessing the API

- **Required dependency:** `XaliPlaytimeApi.get()` returns the registered service or throws `IllegalStateException("XaliPlaytime is not enabled; add it as a dependency of your plugin")`.
- **Optional dependency:** Query `Bukkit.getServicesManager().load(XaliPlaytimeApi::class.java)` (`Bukkit.getServicesManager().load(XaliPlaytimeApi.class)` in Java), which returns `null` when XaliPlaytime is absent.

## `XaliPlaytimeApi` Reference

| Method | Return Type | Threading / Behavior |
|---|---|---|
| `isProxyMode()` | `Boolean` | Whether `proxy.enabled` is `true` on this server. |
| `serverName()` | `String` | This server's configured `server-name`. |
| `cachedActive(player)` / `cachedActive(player, scope)` | `Long` | Live active ms of an online player (network by default, or `PlaytimeScope`). Includes pending/unjudged time. Returns `-1` if not online here. |
| `cachedServerActive(player)` | `Long` | Shortcut for `cachedActive(player, PlaytimeScope.SERVER)`. Returns `-1` if offline. |
| `cachedAfk(player)` / `cachedAfk(player, scope)` / `cachedServerAfk(player)` | `Long` | Live AFK ms of an online player. Returns `-1` if offline. |
| `cachedTotal(player)` / `cachedTotal(player, scope)` / `cachedServerTotal(player)` | `Long` | Live total (active + AFK) ms of an online player. Returns `-1` if offline. |
| `cachedConnected(player)` / `cachedConnected(player, scope)` / `cachedServerConnected(player)` | `Long` | Live connected ms of an online player. Returns `-1` if offline. |
| `pendingActive(player)` | `Long` | Active ms earned since the last save/listener notification (useful for live progress messages between saves). Returns `0` if offline. |
| `isAfk(player)` | `Boolean` | Whether an online player is currently AFK (`false` if offline). |
| `stats(player)` / `stats(player, scope)` | `CompletableFuture<PlaytimeStats?>` | Async database lookup (network or `scope`), adding live unsaved time if online here. Completes with `null` if the player has never played. |
| `serverStats(player)` | `CompletableFuture<PlaytimeStats?>` | Async database lookup strictly for this server. |
| `serverStats(player, server)` | `CompletableFuture<PlaytimeStats?>` | Async database lookup for a specific named server in the shared database. |
| `playerServers(player)` | `CompletableFuture<List<ServerPlaytime>>` | Async lookup of every server where `player` has recorded playtime, sorted by longest active time first. |
| `top(period, limit)` / `top(period, limit, scope)` | `List<PlaytimeEntry>` | In-memory cached leaderboard for `period` (up to `limit` entries, capped by `leaderboard.size`). Instant, never blocks. |
| `position(player, period)` / `position(player, period, scope)` | `Int` | In-memory 1-based rank of `player` for `period` (`0` if not on the leaderboard or exempt). |
| `addListener(plugin, listener)` | `Unit` (`void`) | Registers a `PlaytimeListener` called whenever active time (`> 0`) is saved to the database. Automatically cleaned up when `plugin` disables. |
| `removeListeners(plugin)` | `Unit` (`void`) | Unregisters all listeners owned by `plugin`. |

## Data Types (`net.xalitoria.playtime`)

### `PlaytimeListener` (Functional Interface)

```kotlin
fun interface PlaytimeListener {
    fun credited(player: UUID, activeMillis: Long)
}
```

Invoked off the server thread after each database save (`counting.save-interval` and player quit) whenever `activeMillis > 0`.

### `PlaytimePeriod`

`DAY`, `WEEK`, `MONTH`, `YEAR`, `ROLLING_DAY`, `ROLLING_WEEK`, `ROLLING_MONTH`, `ROLLING_YEAR`, `ALL`.

### `PlaytimeScope`

`NETWORK` (all servers sharing the database) and `SERVER` (only this server's `server-name`).

### `PlaytimeStats`

| Property / Method | Type | Description |
|---|---|---|
| `player` (`getPlayer()`) | `UUID` | Player UUID. |
| `name` (`getName()`) | `String` | Last recorded username. |
| `activeMillis` / `afkMillis` / `totalMillis` / `connectedMillis` | `Long` | Cumulative active, AFK, total (active + AFK), and connected ms. |
| `activeTodayMillis` / `activeWeekMillis` / `activeMonthMillis` / `activeYearMillis` | `Long` | Active ms in the current calendar day, week, month, and year. |
| `activeIn(period)` / `afkIn(period)` | `Long` | Active or AFK ms in any `PlaytimePeriod`. |
| `joins` (`getJoins()`) | `Int` | Total join count. |
| `firstSeen` / `lastSeen` | `Long` | First and last seen timestamps (UTC epoch ms). |

### `PlaytimeEntry`

| Property | Type | Description |
|---|---|---|
| `position` (`getPosition()`) | `Int` | 1-based rank (ties share a position, e.g., `1, 2, 2, 4`). |
| `player` (`getPlayer()`) | `UUID` | Player UUID. |
| `name` (`getName()`) | `String` | Last known username. |
| `activeMillis` (`getActiveMillis()`) | `Long` | Active ms in the queried period. |

### `ServerPlaytime`

| Property | Type | Description |
|---|---|---|
| `server` (`getServer()`) | `String` | Server storage key (`server-name`). |
| `activeMillis` / `afkMillis` / `totalMillis` / `connectedMillis` | `Long` | Player's totals on that server. |

---

## Examples

### Kotlin Example

```kotlin
import net.xalitoria.playtime.PlaytimePeriod
import net.xalitoria.playtime.PlaytimeScope
import net.xalitoria.playtime.XaliPlaytimeApi
import org.bukkit.entity.Player
import org.bukkit.plugin.java.JavaPlugin

class ExamplePlugin : JavaPlugin() {
    private lateinit var playtime: XaliPlaytimeApi

    override fun onEnable() {
        playtime = XaliPlaytimeApi.get()

        // React whenever active playtime is flushed to the database
        playtime.addListener(this) { playerUuid, activeMillis ->
            logger.info("$playerUuid earned ${activeMillis / 1000}s of active time")
        }
    }

    fun inspectOnline(player: Player) {
        val activeMs = playtime.cachedActive(player.uniqueId)
        val serverActiveMs = playtime.cachedServerActive(player.uniqueId)
        val afk = playtime.isAfk(player.uniqueId)
        val weeklyRank = playtime.position(player.uniqueId, PlaytimePeriod.WEEK)
        val top5ThisWeek = playtime.top(PlaytimePeriod.WEEK, 5, PlaytimeScope.NETWORK)

        player.sendMessage("Network active: ${activeMs / 60_000}m | Local: ${serverActiveMs / 60_000}m | AFK: $afk | Weekly rank: #$weeklyRank")
        top5ThisWeek.forEach { entry ->
            player.sendMessage("#${entry.position} ${entry.name}: ${entry.activeMillis / 60_000}m")
        }
    }

    fun inspectOfflineAsync(player: Player, targetUuid: java.util.UUID) {
        playtime.stats(targetUuid).thenAccept { stats ->
            if (stats == null) return@thenAccept
            val weekMinutes = stats.activeIn(PlaytimePeriod.ROLLING_WEEK) / 60_000
            // Hop back to the player's region thread before touching Bukkit/Folia entity APIs
            player.scheduler.run(this, { _ ->
                player.sendMessage("${stats.name} played ${weekMinutes}m in the last 7 days.")
            }, null)
        }
    }
}
```

### Java Example

```java
import net.xalitoria.playtime.PlaytimeEntry;
import net.xalitoria.playtime.PlaytimePeriod;
import net.xalitoria.playtime.PlaytimeScope;
import net.xalitoria.playtime.XaliPlaytimeApi;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.List;
import java.util.UUID;

public final class ExampleJavaPlugin extends JavaPlugin {
    private XaliPlaytimeApi playtime;

    @Override
    public void onEnable() {
        this.playtime = Bukkit.getServicesManager().load(XaliPlaytimeApi.class);
        if (this.playtime == null) {
            getLogger().warning("XaliPlaytime is not installed; playtime features disabled.");
            return;
        }

        this.playtime.addListener(this, (uuid, activeMillis) ->
            getLogger().info(uuid + " credited " + (activeMillis / 1000L) + "s active playtime")
        );
    }

    public void checkPlayer(Player viewer, UUID target) {
        long activeMs = playtime.cachedActive(target);
        boolean isAfk = playtime.isAfk(target);
        List<PlaytimeEntry> top = playtime.top(PlaytimePeriod.MONTH, 10, PlaytimeScope.NETWORK);

        playtime.playerServers(target).thenAccept(servers -> {
            viewer.getScheduler().run(this, task -> {
                viewer.sendMessage("Cached active: " + (activeMs / 1000L) + "s, AFK: " + isAfk);
                viewer.sendMessage("Monthly top size: " + top.size() + ", servers played: " + servers.size());
            }, null);
        });
    }
}
```

## Folia Threading Guidelines

> [!WARNING]
> **Never call `.join()` or `.get()`** on futures returned by `stats(...)`, `serverStats(...)`, or `playerServers(...)` from a Paper main thread or Folia region thread. Doing so blocks the tick loop and risks deadlocks.

- **Safe on any thread (zero I/O):** `isProxyMode()`, `serverName()`, `cached*()`, `pendingActive()`, `isAfk()`, `top()`, and `position()`.
- **Off-thread callbacks:** `CompletableFuture` callbacks (`thenAccept`, `thenApply`) and `PlaytimeListener.credited(...)` execute on XaliPlaytime's background coroutine/I/O threads. Always dispatch back to `player.scheduler.run(...)` or `Bukkit.getGlobalRegionScheduler()` before mutating world state, inventories, or non-thread-safe Bukkit APIs.
