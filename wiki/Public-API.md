# Public API

`playtime/api` (`net.xalitoria.playtime:api`) exposes XaliPlaytime through Bukkit's `ServicesManager`. All interfaces and enums use **JDK and Bukkit types only** (no Kotlin runtime types, function types, or default method bodies), keeping compatibility with both Java plugins and Kotlin plugins that shade their own Kotlin runtime.

All durations are in **milliseconds**. Timestamps (`firstSeen`, `lastSeen`) are UTC milliseconds since the Unix epoch.

## Adding the API Dependency

Published at `https://maven.xali.host/releases`. Declare as **`compileOnly`** (Gradle) or **`provided`** (Maven)—the XaliPlaytime plugin jar supplies the API classes at runtime.

### Gradle (Kotlin DSL)

**File:** `build.gradle.kts`
```kotlin
repositories {
    maven("https://maven.xali.host/releases")
}

dependencies {
    compileOnly("net.xalitoria.playtime:api:0.4.3")
}
```

### Maven

**File:** `pom.xml`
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

Load XaliPlaytime before plugins that call `XaliPlaytimeApi.get()`:

**File:** `paper-plugin.yml`
```yaml
dependencies:
  server:
    XaliPlaytime:
      load: BEFORE
      required: true # false if optional
```

## Accessing the API

- **Required dependency:** `XaliPlaytimeApi.get()` returns the registered service or throws `IllegalStateException("XaliPlaytime is not enabled; add it as a dependency of your plugin")`.
- **Optional dependency:** `Bukkit.getServicesManager().load(XaliPlaytimeApi::class.java)` (`XaliPlaytimeApi.class` in Java) returns `null` when XaliPlaytime is absent.

## API Method Reference

Methods on `net.xalitoria.playtime.XaliPlaytimeApi`:

| Method | Return Type | Behavior |
|---|---|---|
| `isProxyMode()` | `Boolean` | Whether `proxy.enabled` is `true` on this server. |
| `serverName()` | `String` | Configured `server-name`. |
| `cachedActive(player)` / `cachedActive(player, scope)` | `Long` | Live active ms of an online player (network by default, or `PlaytimeScope`). Includes pending/unjudged time. Returns `-1` if offline here. |
| `cachedServerActive(player)` | `Long` | Shortcut for `cachedActive(player, PlaytimeScope.SERVER)`. Returns `-1` if offline. |
| `cachedAfk(player)` / `cachedAfk(player, scope)` / `cachedServerAfk(player)` | `Long` | Live AFK ms of an online player. Returns `-1` if offline. |
| `cachedTotal(player)` / `cachedTotal(player, scope)` / `cachedServerTotal(player)` | `Long` | Live total (active + AFK) ms of an online player. Returns `-1` if offline. |
| `cachedConnected(player)` / `cachedConnected(player, scope)` / `cachedServerConnected(player)` | `Long` | Live connected ms of an online player. Returns `-1` if offline. |
| `pendingActive(player)` | `Long` | Active ms earned since the last save/listener callback. Returns `0` if offline. |
| `isAfk(player)` | `Boolean` | Whether an online player is currently AFK (`false` if offline). |
| `stats(player)` / `stats(player, scope)` | `CompletableFuture<PlaytimeStats?>` | Async database lookup (network or `scope`), adding live unsaved time if online here. Completes with `null` if never seen. |
| `serverStats(player)` | `CompletableFuture<PlaytimeStats?>` | Async database lookup for this server only. |
| `serverStats(player, server)` | `CompletableFuture<PlaytimeStats?>` | Async database lookup for a named server in the shared database. |
| `playerServers(player)` | `CompletableFuture<List<ServerPlaytime>>` | Async lookup of all servers with recorded playtime for `player`, sorted by active time descending. |
| `top(period, limit)` / `top(period, limit, scope)` | `List<PlaytimeEntry>` | In-memory cached leaderboard for `period` (up to `limit`, capped by `leaderboard.size`). Non-blocking. |
| `position(player, period)` / `position(player, period, scope)` | `Int` | In-memory 1-based rank of `player` for `period` (`0` if unranked or exempt). |
| `addListener(plugin, listener)` | `Unit` (`void`) | Registers a `PlaytimeListener` invoked whenever active time (`> 0`) saves. Automatically removed when `plugin` disables. |
| `removeListeners(plugin)` | `Unit` (`void`) | Unregisters all listeners owned by `plugin`. |

## Data Types

Package: `net.xalitoria.playtime`.

### `PlaytimeListener`

```kotlin
fun interface PlaytimeListener {
    fun credited(player: UUID, activeMillis: Long)
}
```

Called off the server thread after each database save (`counting.save-interval` and player quit) when `activeMillis > 0`.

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
| `position` (`getPosition()`) | `Int` | 1-based rank (ties share a rank, e.g., `1, 2, 2, 4`). |
| `player` (`getPlayer()`) | `UUID` | Player UUID. |
| `name` (`getName()`) | `String` | Last known username. |
| `activeMillis` (`getActiveMillis()`) | `Long` | Active ms in the queried period. |

### `ServerPlaytime`

| Property | Type | Description |
|---|---|---|
| `server` (`getServer()`) | `String` | Server storage key (`server-name`). |
| `activeMillis` / `afkMillis` / `totalMillis` / `connectedMillis` | `Long` | Player totals on that server. |

## Code Examples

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
> **Never call `.join()` or `.get()`** on futures returned by `stats(...)`, `serverStats(...)`, or `playerServers(...)` on a Paper main thread or Folia region thread. Blocking the tick loop causes stalls and deadlocks.

- **Safe on any thread (no I/O):** `isProxyMode()`, `serverName()`, `cached*()`, `pendingActive()`, `isAfk()`, `top()`, and `position()`.
- **Off-thread callbacks:** `CompletableFuture` callbacks (`thenAccept`, `thenApply`) and `PlaytimeListener.credited(...)` execute on background threads. Dispatch back with `player.scheduler.run(...)` or `Bukkit.getGlobalRegionScheduler()` before accessing players, worlds, or inventories.
