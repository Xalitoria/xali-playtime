# Troubleshooting

## AFK Detection & Time Feels Lower Than Expected

### Players report missing active time

1. **Anti-AFK-machine window rejection** — When `counting.machines.enabled: true` (default), time is evaluated in `counting.machines.window` (2-minute) windows. If a player performs only one kind of activity (e.g., holding left-click at a mob grinder) or stays within `counting.machines.radius` (6 blocks) without a deliberate action (`CHAT`, `COMMAND`, `BLOCK`, `INTERACT`, `INVENTORY`), the entire window converts to **AFK** time rather than active time.
   - To test whether machine filtering is causing the drop, relax `counting.machines.min-variety` to `1`, reduce `counting.machines.radius`, or temporarily set `counting.machines.enabled: false`.
   - Note that events canceled by protection plugins (such as WorldGuard) do not count as activity.
2. **AFK threshold** — After `counting.afk-threshold` (`30s` default) with no activity, time counts as AFK until the player acts again. Increase `afk-threshold` (for example, to `1m` or `2m`) if your gameplay involves long stretches of reading menus or watching cutscenes.
3. **Reload caveat** — Running `/playtime admin reload` applies new `counting.*` rules only to players who join **after** the reload; already-online sessions retain the rules they started with until they relog.
4. **Pending vs. failed window** — Live displays (`/playtime`, placeholders) include the currently open window optimistically. If that window subsequently fails the machine check, the displayed active time drops by the failed window's amount and shifts to AFK time.

---

## Leaderboard Issues

### The leaderboard is empty, or a new player is missing

- Leaderboards are cached in memory and refreshed every `leaderboard.refresh` (default `5m`) and at midnight.
- A player must have at least 1 ms of saved active time in the relevant period (and be within the top `leaderboard.size`, default `100`) to appear.
- Run `/playtime admin save` followed by `/playtime admin reload` to flush online sessions and refresh boards immediately.

### A staff member or operator is missing from leaderboards

Check whether the player has `xaliplaytime.leaderboard.exempt`—either directly or via a wildcard permission (`*`, `xaliplaytime.*`):

```console
user $ lp user <player> permission check xaliplaytime.leaderboard.exempt
```

If a wildcard granted it unintentionally, explicitly negate it:

```console
user $ lp group admin permission set xaliplaytime.leaderboard.exempt false
```

Also remember:

- On a network, being exempt on **any** server excludes the player from **network** leaderboards.
- LuckPerms cannot evaluate `world`-scoped contexts for offline players; grant or negate `xaliplaytime.leaderboard.exempt` globally (or per-server context).
- Without LuckPerms, an offline player's exemption status updates only the next time they log in.

---

## Time Zone & Week Boundary Surprises

### Daily or weekly leaderboards reset at the wrong time

- Check `leaderboard.time-zone` in `plugins/XaliPlaytime/config.yml`. When empty, XaliPlaytime uses the host JVM's system time zone (frequently `UTC` on hosted servers). Set an explicit IANA zone such as `America/New_York` or `Europe/Paris`.
- Check `leaderboard.week-starts-on` (defaults to `monday`). Set `sunday` if your community expects Sunday–Saturday weeks.
- On a multi-server network, verify that **every Paper server** (`leaderboard.time-zone` / `leaderboard.week-starts-on`) and **Velocity** (`time-zone` / `week-starts-on`) use identical values.
- Changing these settings takes effect retroactively on all stored 15-minute `timeline.at` slots after `/playtime admin reload` (and a proxy restart for Velocity).

---

## Velocity & Network Totals Mismatch

### Proxy totals don't include a backend server, or servers don't share totals

1. **SQLite instead of MariaDB/MySQL** — SQLite databases are local files. XaliPlaytime logs a warning if `proxy.enabled: true` with `database.type: sqlite`. Every Paper server and Velocity must point at the same MariaDB or MySQL instance with the same `database.table-prefix`.
2. **Duplicate or renamed `server-name`** — Each backend server needs a unique `server-name`. If you renamed a server's `server-name` after collecting data, its old history remains under the old key. Enable `admin.enable: true` on Velocity and merge the old data into the new name:
   ```console
   user $ xaliplaytimev merge old-survival survival confirm
   ```
3. **Stale in-memory caches between servers** — Without Redis, another server's offline cache can lag up to 30 seconds, leaderboards up to `leaderboard.refresh` (5 minutes), and XaliStaff values up to 15 seconds. Enable `redis.enable: true` with a shared `redis.prefix` for instant cross-server invalidation.
4. **Unsaved online time** — Other servers and the Velocity proxy only see time once the player's current server saves it (every `counting.save-interval`, default `1m`, or on server switch/quit).

---

## Plan Dashboard Issues

### XaliPlaytime card does not appear in Plan

- Confirm `plan.enable: true` in `config.yml` (on Paper and/or Velocity) and **restart** the server/proxy (`plan.*` is read only at startup).
- Check Plan's own `config.yml` under `Plugins.XaliPlaytime.Enabled`—Plan allows disabling individual extensions, in which case XaliPlaytime logs `"Plan has XaliPlaytime's extension switched off in its own config"` when `debug: true`.
- Verify Plan is recent enough to advertise the `DATA_EXTENSION_VALUES` and `DATA_EXTENSION_TABLES` capabilities.
- On Velocity, verify the proxy can reach the shared database (`database` in `plugins/xaliplaytime/config.yml`) and that at least one Paper server has started to create the tables. If the proxy connects before tables exist, Plan pages show `0` until Paper initializes the schema.
- Note that Plan refreshes player pages on join/leave and server/network pages periodically, so new data may take a few minutes to appear on the web UI.

---

## Database & Startup Issues

### Schema error when connecting to MariaDB

Set `database.type: mariadb` instead of `mysql`. MySQL Connector/J queries `INFORMATION_SCHEMA` metadata unsupported by MariaDB 11 and fails on startup.

### Changing `database.table-prefix` had no effect on reload

Table names are bound once at startup. If you change `database.table-prefix`, XaliPlaytime logs a warning and keeps the previous prefix until a full server restart. Changing the prefix also points the plugin at new, empty tables unless you rename or migrate the existing tables.

### Velocity fails on `/xaliplaytimev reset`, `purge`, or `merge`

Set `admin.enable: true` in `plugins/xaliplaytime/config.yml`, verify the database user has `INSERT`, `UPDATE`, and `DELETE` privileges (not just `SELECT`), and restart Velocity.

---

## API & Dependent Plugin Issues

### A dependent plugin (such as XaliRefer) fails with `XaliPlaytime is not enabled`

- Confirm `xali-playtime-<version>-paper.jar` is installed and enabled without config or database errors.
- Confirm the dependent plugin lists `XaliPlaytime` with `load: BEFORE` in `paper-plugin.yml` (or `depend: [XaliPlaytime]` in `plugin.yml`).
- Never shade `net.xalitoria.playtime:api` into your own plugin jar—always use `compileOnly`.

---

## Webhooks & Debug Logging

- **Incoming webhook refuses to start** — `webhooks.incoming.auth.type: none` is rejected for security. Configure `bearer`, `header`, `basic`, or `hmac-sha256` with non-empty credentials.
- **HMAC-SHA256 requests rejected** — Ensure the signature covers the canonical string `v1\n<METHOD>\n<TARGET>\n<BODY>` and that server clocks are within `webhooks.incoming.max-timestamp-skew-seconds` (default `300s`).
- **Enable debug logging** — Run `/playtime admin debug` (or set `debug: true` in Paper or Velocity `config.yml`) to inspect tracking, Plan reads, Redis sync, and database schema statements in the console.
