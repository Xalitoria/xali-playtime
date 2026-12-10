# Troubleshooting

Common issues with XaliPlaytime and how to fix them quickly.

> [!TIP]
> To see detailed tracking, database, Plan, and Redis logs while testing a problem, run `/playtime admin debug` in game or set `debug: true` in Paper or Velocity `config.yml`.

## Active Time Tracking

### Players Lose Active Time During Repetitive Gameplay

**Why this happens:** With `counting.machines.enabled: true`, playtime is checked in 2-minute windows (`counting.machines.window`). If a player repeats only one action (like holding left-click at a mob farm), that window counts as AFK instead. The same happens if they stay inside a 6-block area without chatting, running a command, placing or breaking blocks, or moving inventory items. The only exception is doing at least 3 different activity types (or `min-variety`, if higher). Plain `INTERACT` clicks alone do not unlock a confined window, and actions canceled by protection plugins (like WorldGuard) do not count.

**How to fix it:** Make the check less strict (`min-variety: 1` or higher `afk-threshold`), or turn off `counting.machines.enabled` to test:

**File:** `plugins/XaliPlaytime/config.yml`
```yaml
counting:
  afk-threshold: 1m
  machines:
    enabled: true
    min-variety: 1
```

> [!NOTE]
> `/playtime admin reload` applies new `counting.*` rules to players who join after the reload. Players already online keep their current session's rules until they relog.

## Leaderboards

### Leaderboard Is Empty or Missing a New Player

**Why this happens:** Leaderboards stay cached in memory and refresh every `leaderboard.refresh` (default `5m`) plus right after midnight. A player must have saved active time in that period and rank within `leaderboard.size` (default `100`).

**How to fix it:** Save online players and refresh the boards right away:

```text
/playtime admin save
/playtime admin reload
```

### Staff or Operators Do Not Appear on Leaderboards

**Why this happens:** The player has `xaliplaytime.leaderboard.exempt`, either directly or through a wildcard permission like `*` or `xaliplaytime.*`. On a multi-server network, being exempt on any server hides them from network leaderboards.

**How to fix it:** Check the permission and set it to `false` globally or per-server (never use a `world` context, because LuckPerms cannot check worlds for offline players):

```text
/lp user <player> permission check xaliplaytime.leaderboard.exempt
/lp group admin permission set xaliplaytime.leaderboard.exempt false
```

Without LuckPerms, an offline player's exemption updates the next time they log in.

### Daily or Weekly Leaderboards Reset at the Wrong Time

**Why this happens:** If `leaderboard.time-zone` is blank, XaliPlaytime uses the host machine's system time zone (often `UTC`). Your `leaderboard.week-starts-on` day (default `monday`) may also differ from what your players expect.

**How to fix it:** Set a specific time zone (like `America/New_York` or `Europe/Paris`) and `week-starts-on` to the exact same values on every Paper server and on Velocity. Run `/playtime admin reload` on Paper and restart Velocity — all past 15-minute playtime history automatically recalculates under the new schedule.

## Network and Velocity

### Totals Differ Across Servers or Velocity Misses a Server

**Why this happens:** One of three things is usually out of sync:

- **SQLite is still selected:** SQLite files only live on one server, so servers cannot share them.
- **A server was renamed:** Each `server-name` keeps its own history, so renaming a server starts a new entry instead of continuing the old one.
- **Cache delay or unsaved session time:** Without Redis, offline caches can lag up to 30 seconds, leaderboards up to `leaderboard.refresh`, and XaliStaff up to 15 seconds. Online players also save every `counting.save-interval` (default `1m`).

**How to fix it:**

1. Point every Paper server and Velocity at the same MariaDB or MySQL database with the same `database.table-prefix`.
2. If you renamed a server, enable `admin.enable: true` on Velocity and merge the old server ID into the new one from the Velocity console:

   ```text
   xaliplaytimev merge old-survival survival confirm
   ```

3. Turn on `redis.enable: true` with the same `redis.prefix` on all Paper servers and Velocity. Player quits and admin edits then clear caches right away, while periodic saves still wait for each server's cache timer.

### Velocity `/xaliplaytimev reset`, `purge`, or `merge` Fails

**Why this happens:** Velocity connects in read-only mode by default, or its database user only has `SELECT` permission.

**How to fix it:** Set `admin.enable: true` in `plugins/xaliplaytime/config.yml`, grant `INSERT`, `UPDATE`, and `DELETE` to Velocity's database user, and restart Velocity.

## Plan Dashboard

### XaliPlaytime Card Does Not Show Up in Plan

**Why this happens:** Plan integration is disabled in either XaliPlaytime or Plan's own config, tables have not been created yet, or Plan has not refreshed the page yet.

**How to fix it:**

1. Confirm `plan.enable: true` in Paper and/or Velocity `config.yml`, then do a **full restart** (`plan.enable` only applies on startup; `plan.days` reloads live on Paper).
2. Check Plan's `config.yml` under `Plugins.XaliPlaytime.Enabled` and make sure it is `true`.
3. On Velocity, verify the database connection and make sure at least one Paper server has started first to create the database tables.
4. Wait for Plan's next refresh (player pages update on join/leave; server and network pages update on Plan's timer).

## Database and Startup

### Startup Error When Connecting to MariaDB

**Why this happens:** `database.type: mysql` uses the MySQL driver, which fails on MariaDB 11 during startup.

**How to fix it:** Change `database.type` to `mariadb`:

**File:** `plugins/XaliPlaytime/config.yml`
```yaml
database:
  type: mariadb
```

### Changing `database.table-prefix` Had No Effect After Reload

**Why this happens:** Table names lock in when the plugin starts, so reloading logs a warning and keeps the old prefix.

**How to fix it:** Restart the server completely. If you want to keep old data under the new prefix, rename the existing tables in your database before starting.

### Another Plugin Says `XaliPlaytime is not enabled`

**Why this happens:** The other plugin (such as XaliRefer) loaded before XaliPlaytime, XaliPlaytime failed to start, or the other plugin bundled a duplicate copy of the API jar.

**How to fix it:**

1. Check the startup log to make sure XaliPlaytime enabled cleanly with no config or database errors.
2. Make sure the dependent plugin declares `XaliPlaytime` with `load: BEFORE` in `paper-plugin.yml` (or `depend: [XaliPlaytime]` in `plugin.yml`).
3. Confirm the dependent plugin compiles against `net.xalitoria.playtime:api` as `compileOnly` / `provided` without shading it.

## Webhooks

### Incoming Webhook Server Refuses to Start

**Why this happens:** XaliPlaytime blocks starting the incoming HTTP API with `webhooks.incoming.auth.type: none` or empty credentials so your server cannot be left wide open.

**How to fix it:** Set `webhooks.incoming.auth.type` to `bearer`, `header`, `basic`, or `hmac-sha256` with a non-empty token, password, or secret, then reload.

### HMAC-SHA256 Incoming Requests Return `401 Unauthorized`

**Why this happens:** The signing string may be missing the `<timestamp>.v1` prefix, or the request target may not match the exact raw path and query string. It can also fail if the client and server clocks differ by more than `webhooks.incoming.max-timestamp-skew-seconds` (default `300s`).

**How to fix it:**

1. Sign this exact UTF-8 string with your `webhooks.incoming.auth.secret`:

   ```text
   <timestamp>.v1\n<METHOD>\n<TARGET>\n<BODY>
   ```

2. Send that same millisecond timestamp in `X-XaliPlaytime-Timestamp` and the lowercase hex digest as `X-XaliPlaytime-Signature: sha256=<hex>`.
3. Sync both servers' clocks with NTP (automatic network time sync) so timestamps stay within `max-timestamp-skew-seconds`.
