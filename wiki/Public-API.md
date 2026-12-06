# XaliPlaytime Public API

`playtime/api` (`net.xalitoria.playtime:api`) exposes only JDK and Bukkit types via Bukkit's `ServicesManager`. All durations are in milliseconds.

```kotlin
val api = Bukkit.getServicesManager().load(XaliPlaytimeApi::class.java) ?: return

// Fast in-memory reads for online players (-1 if offline)
val activeMs = api.cachedActive(player.uniqueId)
val isAfk = api.isAfk(player.uniqueId)

// Async database lookup for any player
api.stats(player.uniqueId).thenAccept { stats ->
    if (stats != null) {
        // inspect active, afk, total, and first/last seen timestamps
    }
}
```
