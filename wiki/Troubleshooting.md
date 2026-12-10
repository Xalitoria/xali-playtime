# Troubleshooting

Common issues and direct fixes for XaliPlaytime.

## Active Time Lower Than Expected

### Problem: Players lose active time during repetitive gameplay

- **Cause:** With `counting.machines.enabled: true`, play is evaluated in 2-minute windows (`counting.machines.window`). Performing only one activity kind (e.g., holding left-click at a mob farm) or staying inside `counting.machines.radius` (6 blocks) without a deliberate action (`CHAT`, `COMMAND`, `BLOCK`, `INTERACT`, `INVENTORY`) converts the window to AFK time. Events canceled by protection plugins (such as WorldGuard) do not count. Live displays also include the current open window optimistically and drop if that window later fails.
- **Fix:** Relax `counting.machines.min-variety`, lower `counting.machines.radius`, raise `counting.afk-threshold` (default `30s`), or test with `counting.machines.enabled: false`:

**File:** `plugins/XaliPlaytime/config.yml`
```yaml
counting:
  afk-threshold: 1m
  machines:
    enabled: true
    min-variety: 1
```

> [!NOTE]
> `/playtime admin reload` applies updated `counting.*` rules only to players who join after the reload. Already-online players keep their session's original rules until they relog.

## Leaderboard Issues

### Problem: Leaderboard is empty or a new player is missing

- **Cause:** Leaderboards cache in memory and refresh every `leaderboard.refresh` (default `5m`) and at midnight. Players must have at least 1 ms of saved active time in the period and place inside `leaderboard.size` (default `100`).
- **Fix:** Flush online sessions and force a refresh:

```text
/playtime admin save
/playtime admin reload
```

### Problem: Staff or operators do not appear on leaderboards

- **Cause:** The player has `xaliplaytime.leaderboard.exempt`, either directly or via a wildcard (`*`, `xaliplaytime.*`). On a network, exemption on any server excludes the player from network leaderboards.
- **Fix:** Check and negate the permission globally or per-server (never with a `world` context, which LuckPerms cannot evaluate offline):

```console
user $ lp user <player> permission check xaliplaytime.leaderboard.exempt
user $ lp group admin permission set xaliplaytime.leaderboard.exempt false
```

Without LuckPerms, an offline player's exemption state updates only when they next log in.

## Time Zone and Week Boundaries

### Problem: Daily or weekly leaderboards reset at the wrong time

- **Cause:** Empty `leaderboard.time-zone` falls back to the host JVM's system zone (often `UTC`), or `leaderboard.week-starts-on` (default `monday`) differs from local expectations.
- **Fix:** Set an explicit IANA zone (such as `America/New_York` or `Europe/Paris`) and `week-starts-on` identically on every Paper server (`leaderboard.time-zone`, `leaderboard.week-starts-on`) and Velocity (`time-zone`, `week-starts-on`). Run `/playtime admin reload` on Paper and restart Velocity; changes apply retroactively to stored 15-minute `timeline.at` slots.

## Network and Velocity Mismatches

### Problem: Totals differ across servers or Velocity omits a server

- **Cause 1 (SQLite):** SQLite files are local. XaliPlaytime logs a warning if `proxy.enabled: true` with `database.type: sqlite`.
  - **Fix:** Point every Paper server and Velocity at the same MariaDB or MySQL database with the same `database.table-prefix`.
- **Cause 2 (Renamed or duplicate `server-name`):** Each server requires a unique `server-name`. Renaming a server leaves prior history under the old key.
  - **Fix:** Enable `admin.enable: true` on Velocity and merge the old key into the new one from the Velocity console:
    ```console
    user $ xaliplaytimev merge old-survival survival confirm
    ```
- **Cause 3 (Cache lag or unsaved time):** Without Redis, offline caches lag up to 30 seconds, leaderboards up to `leaderboard.refresh`, and XaliStaff up to 15 seconds. Online sessions also write only on `counting.save-interval` (default `1m`), server switch, or quit.
  - **Fix:** Enable `redis.enable: true` with the same `redis.prefix` on all servers and Velocity.

## Plan Dashboard Issues

### Problem: XaliPlaytime card does not appear in Plan

- **Fix:**
  1. Confirm `plan.enable: true` in Paper and/or Velocity `config.yml`, then **restart** (`plan.*` is startup-only).
  2. Check Plan's `config.yml` under `Plugins.XaliPlaytime.Enabled` (with `debug: true`, XaliPlaytime logs `"Plan has XaliPlaytime's extension switched off in its own config"` if disabled there).
  3. Confirm Plan supports `DATA_EXTENSION_VALUES` and `DATA_EXTENSION_TABLES`.
  4. On Velocity, confirm database connectivity and ensure at least one Paper server has started to create tables (otherwise Plan displays `0`).
  5. Wait for Plan's next refresh cycle (player pages refresh on join/leave; server/network pages refresh periodically).

## Database and Startup Errors

### Problem: Schema error on MariaDB

- **Cause:** `database.type: mysql` uses MySQL Connector/J, which queries `INFORMATION_SCHEMA` columns absent in MariaDB 11.
- **Fix:** Set `database.type: mariadb` in `config.yml`:

**File:** `plugins/XaliPlaytime/config.yml`
```yaml
database:
  type: mariadb
```

### Problem: Changing `database.table-prefix` had no effect after reload

- **Cause:** Table names bind once at startup. Reloading logs a warning and keeps the previous prefix.
- **Fix:** Perform a full server restart. Rename or migrate existing tables if keeping prior data under the new prefix.

### Problem: Velocity `/xaliplaytimev reset`, `purge`, or `merge` fails

- **Fix:** Set `admin.enable: true` in `plugins/xaliplaytime/config.yml`, grant `INSERT`, `UPDATE`, and `DELETE` privileges (not just `SELECT`) to the proxy's database user, and restart Velocity.

## Dependent Plugins

### Problem: A dependent plugin (e.g., XaliRefer) fails with `XaliPlaytime is not enabled`

- **Fix:**
  1. Confirm `xali-playtime-<version>-paper.jar` enabled without config or database errors.
  2. Declare `XaliPlaytime` with `load: BEFORE` in `paper-plugin.yml` (or `depend: [XaliPlaytime]` in `plugin.yml`). See [Public API](Public-API#adding-the-api-dependency).
  3. Use `compileOnly` for `net.xalitoria.playtime:api`—never shade it into another plugin jar.

## Webhooks and Debug Logging

### Problem: Incoming webhook server refuses to start

- **Cause:** `webhooks.incoming.auth.type: none` is rejected.
- **Fix:** Configure `bearer`, `header`, `basic`, or `hmac-sha256` with non-empty credentials.

### Problem: HMAC-SHA256 webhook requests are rejected

- **Fix:** Sign the canonical string `v1\n<METHOD>\n<TARGET>\n<BODY>` and keep server clocks within `webhooks.incoming.max-timestamp-skew-seconds` (default `300s`).

### Enabling Debug Logging

Run `/playtime admin debug` in-game or set `debug: true` in Paper or Velocity `config.yml` to log tracking events, Plan reads, Redis messages, and database statements.
