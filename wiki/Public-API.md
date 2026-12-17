# Public API

Plugin developers can use `playtime/api` (`net.xalitoria.playtime:api`) to read playtime stats, check leaderboards, and react when active time is saved through Bukkit's `ServicesManager`. Every method uses standard **Java and Bukkit types only**, so it works cleanly in both Java and Kotlin plugins.

All durations are in **milliseconds**. Timestamps (`firstSeen`, `lastSeen`) are milliseconds since January 1, 1970 UTC (standard Java epoch time).

## Adding the API Dependency

Published on `https://maven.xali.host/releases`. Always add it as **`compileOnly`** (Gradle) or **`provided`** (Maven) — the XaliPlaytime plugin jar supplies the API classes at runtime.

> [!NOTE]
> The public API (`net.xalitoria.playtime:api`) is licensed under **MPL-2.0**, while the XaliPlaytime plugin itself is licensed under **GPL-3.0-or-later**.

### Gradle (Kotlin DSL)

**File:** `build.gradle.kts`
```kotlin
repositories {
    maven("https://maven.xali.host/releases")
}

dependencies {
    compileOnly("net.xalitoria.playtime:api:0.4.4")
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
        <version>0.4.4</version>
        <scope>provided</scope>
    </dependency>
</dependencies>
```

### Plugin Dependency Declaration

Make sure XaliPlaytime loads before your plugin calls `XaliPlaytimeApi.get()`:

**File:** `paper-plugin.yml`
```yaml
dependencies:
  server:
    XaliPlaytime:
      load: BEFORE
      required: true # Change to false if XaliPlaytime is optional
```

## Accessing the API

- **Required dependency:** Call `XaliPlaytimeApi.get()`. It returns the active service, or throws an `IllegalStateException` if XaliPlaytime is not enabled.
- **Optional dependency:** Call `Bukkit.getServicesManager().load(XaliPlaytimeApi::class.java)` (`XaliPlaytimeApi.class` in Java). It returns `null` when XaliPlaytime is not installed.

## API Method Reference

Methods on `net.xalitoria.playtime.XaliPlaytimeApi`:

| Method | Return Type | Behavior |
|---|---|---|
| `isProxyMode()` | `boolean` | Whether `proxy.enabled` is `true` on this server. |
| `serverName()` | `String` | Configured `server-name`. |
| `cachedActive(player)` / `cachedActive(player, scope)` | `long` | Live active ms for an online player (network by default, or `PlaytimeScope`). Returns `-1` if offline here. |
| `cachedServerActive(player)` | `long` | Shortcut for `cachedActive(player, PlaytimeScope.SERVER)`. Returns `-1` if offline. |
| `cachedAfk(player)` / `cachedAfk(player, scope)` / `cachedServerAfk(player)` | `long` | Live AFK ms for an online player. Returns `-1` if offline. |
| `cachedTotal(player)` / `cachedTotal(player, scope)` / `cachedServerTotal(player)` | `long` | Live total (active + AFK) ms for an online player. Returns `-1` if offline. |
| `cachedConnected(player)` / `cachedConnected(player, scope)` / `cachedServerConnected(player)` | `long` | Live connected ms for an online player. Returns `-1` if offline. |
| `pendingActive(player)` | `long` | Active ms earned since the last save and listener callback. Returns `0` if offline. |
| `isAfk(player)` | `boolean` | Whether an online player is currently AFK (`false` if offline). |
| `stats(player)` / `stats(player, scope)` | `CompletableFuture<@Nullable PlaytimeStats>` | Background database lookup (network or `scope`), adding live unsaved time if online here. Completes with `null` if never seen. |
| `serverStats(player)` | `CompletableFuture<@Nullable PlaytimeStats>` | Background database lookup for this server alone. Completes with `null` if never seen. |
| `serverStats(player, server)` | `CompletableFuture<@Nullable PlaytimeStats>` | Background database lookup for any named server in the shared database. Completes with `null` if never seen. |
| `playerServers(player)` | `CompletableFuture<List<ServerPlaytime>>` | Background list of every server where `player` has playtime, sorted by highest active time first. |
| `top(period, limit)` / `top(period, limit, scope)` | `List<PlaytimeEntry>` | Cached leaderboard for `period` (up to `limit`, capped by `leaderboard.size`). Instant and non-blocking. |
| `position(player, period)` / `position(player, period, scope)` | `int` | Cached 1-based rank of `player` for `period` (`0` if unranked or exempt). |
| `addListener(plugin, listener)` | `void` | Registers a `PlaytimeListener` called whenever active time (`> 0`) saves. Auto-removed when `plugin` disables. |
| `removeListeners(plugin)` | `void` | Removes all listeners owned by `plugin`. |

## Data Types

All types live in package `net.xalitoria.playtime`.

### `PlaytimeListener`

Called on a background thread after each database save (`counting.save-interval` and player quit) whenever `activeMillis > 0`.

#### Kotlin

```kotlin
fun interface PlaytimeListener {
    fun credited(player: UUID, activeMillis: Long)
}
```

#### Java

```java
@FunctionalInterface
public interface PlaytimeListener {
    void credited(UUID player, long activeMillis);
}
```

### `PlaytimePeriod`

`DAY`, `WEEK`, `MONTH`, `YEAR`, `ROLLING_DAY`, `ROLLING_WEEK`, `ROLLING_MONTH`, `ROLLING_YEAR`, `ALL`.

### `PlaytimeScope`

`NETWORK` (all servers sharing the database) and `SERVER` (only this server's `server-name`).

### `PlaytimeStats`

| Property / Method | Type | Description |
|---|---|---|
| `player` (`getPlayer()`) | `UUID` | Player UUID. |
| `name` (`getName()`) | `String` | Last recorded username. |
| `activeMillis` / `afkMillis` / `totalMillis` / `connectedMillis` | `long` | All-time active, AFK, total (active + AFK), and connected ms. |
| `activeTodayMillis` / `activeWeekMillis` / `activeMonthMillis` / `activeYearMillis` | `long` | Active ms in the current calendar day, week, month, and year. |
| `activeIn(period)` / `afkIn(period)` | `long` | Active or AFK ms in any `PlaytimePeriod`. |
| `joins` (`getJoins()`) | `int` | Total join count. |
| `firstSeen` / `lastSeen` | `long` | First-seen and last-seen timestamps (milliseconds since Jan 1, 1970 UTC). |

### `PlaytimeEntry`

| Property | Type | Description |
|---|---|---|
| `position` (`getPosition()`) | `int` | 1-based rank (ties share a rank, like `1, 2, 2, 4`). |
| `player` (`getPlayer()`) | `UUID` | Player UUID. |
| `name` (`getName()`) | `String` | Last known username. |
| `activeMillis` (`getActiveMillis()`) | `long` | Active ms in the requested period. |

### `ServerPlaytime`

| Property | Type | Description |
|---|---|---|
| `server` (`getServer()`) | `String` | Server storage ID (`server-name`). |
| `activeMillis` / `afkMillis` / `totalMillis` / `connectedMillis` | `long` | Player totals on that server. |

## Code Examples

Always check `cached >= 0` before turning a `cached*()` result into seconds or minutes. A `-1` result means the player is not currently online on this server.

### Kotlin

**File:** `ExamplePlugin.kt`
```kotlin
import net.xalitoria.playtime.PlaytimePeriod
import net.xalitoria.playtime.PlaytimeScope
import net.xalitoria.playtime.XaliPlaytimeApi
import org.bukkit.entity.Player
import org.bukkit.plugin.java.JavaPlugin
import java.util.UUID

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

        val activeText = if (activeMs >= 0) "${activeMs / 60_000}m" else "offline"
        val localText = if (serverActiveMs >= 0) "${serverActiveMs / 60_000}m" else "offline"
        val rankText = if (weeklyRank > 0) "#$weeklyRank" else "unranked"

        player.sendMessage("Network active: $activeText | Local: $localText | AFK: $afk | Weekly rank: $rankText")
        top5ThisWeek.forEach { entry ->
            player.sendMessage("#${entry.position} ${entry.name}: ${entry.activeMillis / 60_000}m")
        }
    }

    fun inspectOfflineAsync(player: Player, targetUuid: UUID) {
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

### Java

**File:** `ExampleJavaPlugin.java`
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
        String activeText = activeMs >= 0 ? (activeMs / 1000L) + "s" : "offline";
        boolean isAfk = playtime.isAfk(target);
        List<PlaytimeEntry> top = playtime.top(PlaytimePeriod.MONTH, 10, PlaytimeScope.NETWORK);

        playtime.playerServers(target).thenAccept(servers -> {
            viewer.getScheduler().run(this, task -> {
                viewer.sendMessage("Cached active: " + activeText + ", AFK: " + isAfk);
                viewer.sendMessage("Monthly top size: " + top.size() + ", servers played: " + servers.size());
            }, null);
        });
    }
}
```

## Folia Threading Rules

> [!WARNING]
> **Never call `.join()` or `.get()`** on futures from `stats(...)`, `serverStats(...)`, or `playerServers(...)` on a Paper main thread or Folia region thread. Waiting for a database lookup on a game thread freezes the server.

- **Safe on any thread (instant, reads memory only):** `isProxyMode()`, `serverName()`, `cached*()`, `pendingActive()`, `isAfk()`, `top()`, and `position()`.
- **Background callbacks:** `CompletableFuture` callbacks (`thenAccept`, `thenApply`) and `PlaytimeListener.credited(...)` run on background threads. Switch back to the player's scheduler (`player.scheduler.run(...)`) or `Bukkit.getGlobalRegionScheduler()` before touching players, worlds, or inventories.
