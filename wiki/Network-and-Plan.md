# Network and Plan

XaliPlaytime links multiple servers on a **Velocity** network through one shared MariaDB or MySQL database. Each Paper or Folia server tracks playtime under its own `server-name`. The optional Velocity plugin reads that same database to add **Plan** network dashboards, share **XaliStaff** values, and run proxy admin commands.

## Multi-Server Setup

1. **Share one database** — Point every Paper/Folia server at the same MariaDB or MySQL database using the same `database.table-prefix` (default `xaliplaytime_`).
2. **Give each server a unique `server-name`** — Matching the server name in `velocity.toml` keeps things tidy. Only reuse a name if you want two servers to combine into one playtime history.
3. **Turn on proxy mode** — Set `proxy.enabled: true` on every Paper server. This separates local-server and whole-network totals in `/playtime`, `/playtime top server`, `/playtime servers`, placeholders, Plan, and the public API.
4. **Safe multi-server saves** — Every save adds newly earned time onto the player's totals and this server's 15-minute slots. Servers never overwrite each other, and Velocity does not need to track playtime itself.
5. **Share friendly server names** — Set `server-display-name` on each server. On startup and reload, each server saves its display name to the database so `/playtime servers`, XaliMenu, Plan, and Velocity show nice names automatically.

Example two-server display-name setup:

**File:** `plugins/XaliPlaytime/config.yml` (Survival server)
```yaml
server-name: "survival"
server-display-name: "Survival SMP"
proxy:
  enabled: true
```

**File:** `plugins/XaliPlaytime/config.yml` (Skyblock server)
```yaml
server-name: "skyblock"
server-display-name: "Skyblock Islands"
proxy:
  enabled: true
```

If you want to override a server's name locally on one server or on Velocity, add it under `server-display-names`.

## Optional Redis Sync

Turn on `redis.enable: true` with the same host and `redis.prefix` (default `xaliplaytime`) across Paper servers and Velocity for cross-server sync:

- **What gets published:** Periodic saves (`counting.save-interval`) do **not** publish Redis events. Paper publishes an `UPDATED` event when a player **leaves**, plus events for admin edits (`add`, `remove`, `set`), resets, purges, server merges, and imports.
- **Offline caches:** When an event arrives, other Paper servers mark that player's offline cache stale. It reloads fresh data on the next read instead of fetching right away.
- **Online sessions:** Online sessions resync cleanly so a reset or purge from another server discards old unsaved session time.
- **Leaderboards:** Leaderboards refresh shortly after **admin edits, resets, purges, server merges, or imports** arrive. Player-quit (`UPDATED`) events do **not** trigger a leaderboard refresh.
- **Velocity and XaliStaff:** Velocity clears cached XaliStaff values when a player leaves or an admin changes playtime (not on periodic saves). Velocity also notifies Paper servers when you run `/xaliplaytimev reset`, `purge`, or `merge`.
- **Shared language files:** Paper publishes `language/<language>.yml` only when you run `/playtime admin reload` (not automatically on startup or when saving the file — there is no file watcher). Receiving servers apply the update **in memory only** (newest copy wins) without writing to disk.

> [!NOTE]
> Redis is completely optional. Without Redis, totals stay accurate through the shared database: offline caches update within 30 seconds, leaderboards within `leaderboard.refresh`, and XaliStaff values within 15 seconds.

## Velocity Companion Plugin

Install `xali-playtime-<version>-velocity.jar` on Velocity 4 (see [Installation](Installation#installing-on-velocity) and [Configuration](Configuration#velocity-configuration)):

- Creates `plugins/xaliplaytime/config.yml` on first start.
- Uses a read-only database connection (`SELECT` only) unless `admin.enable: true`.
- Does not create database tables — start at least one Paper server first.
- Stays idle when Plan, XaliStaff, and `admin.enable` are all absent or disabled.
- Cannot read local SQLite files stored on backend servers.

### Proxy Admin Commands

Set `admin.enable: true` in `plugins/xaliplaytime/config.yml`, grant `INSERT`, `UPDATE`, and `DELETE` on the database, and restart Velocity to unlock the **console-only** `/xaliplaytimev` command (aliases: `/playtimev`, `/xplaytimev`):

- `/xaliplaytimev servers` — Lists every server in the database with its display name, player count, total active time, and total AFK time.
- `/xaliplaytimev reset <server> <player>` — Clears `<player>`'s playtime on `<server>`, subtracts it from their network total, and prevents vanilla playtime re-import.
- `/xaliplaytimev purge <server> [confirm]` — Previews or clears every player's playtime on `<server>`.
- `/xaliplaytimev merge <from> <to> [confirm]` (alias `move`) — Previews or merges all history from `<from>` into `<to>`, combining overlapping 15-minute slots, removing `<from>`, and keeping network totals unchanged.

#### Example: Merging a Renamed Server

To move old history from `survival-s1` into `survival` from the Velocity console:

```text
xaliplaytimev servers
xaliplaytimev merge survival-s1 survival
xaliplaytimev merge survival-s1 survival confirm
```

> [!WARNING]
> Without Redis, `/xaliplaytimev` edits the database directly without telling running Paper servers. Online players on that server could still have unsaved time in memory. Stop the target server first or enable Redis.

## Plan (Player Analytics) Integration

Plan's built-in playtime counts total connected time, including AFK time. XaliPlaytime adds a **XaliPlaytime** section to Plan that shows **active** and **AFK** time separately.

- Hooks into Plan automatically whenever Plan starts or reloads.
- Runs all lookups in the background with a short 5-second cache so it never lags the server.
- Toggle with `plan.enable` in Paper `config.yml` or Velocity `config.yml` (restart required).

### Paper and Folia Pages

| Plan Page | Element | Details |
|---|---|---|
| **Player page** | Active time | Whole-network all-time active playtime. |
| **Player page** | Active time (this week / this month / this year) | Whole-network active playtime for the current calendar week, month, and year. |
| **Player page** | AFK time | Whole-network all-time AFK time. |
| **Player page** | Active time (this server) & AFK time (this server) | Local-server active and AFK totals. |
| **Player page** | Place | Whole-network all-time leaderboard rank (`0` if unranked or exempt). |
| **Player page — *Days* tab** | Daily table (`plan.days`, default `14`, range `1`–`90`) | Columns: **Day**, **Active**, **AFK**, **Total**. Shows this server when `proxy.enabled: true`. |
| **Server page** | Active time (today / total) & AFK time (today / total) | Combined active and AFK time of all players on this server. |
| **Server page** | Most active table | Top 10 active players on this server (skips exempt players). |

### Velocity Network Pages

| Plan Page | Element | Details |
|---|---|---|
| **Network page** | Active time (today / this week / total) | Total active time across every server sharing the database. |
| **Network page** | Servers counting | Number of servers with saved playtime. |
| **Network page — *Servers* tab** | Per-server table (`plan.days`, default `7`, range `1`–`90`) | Columns: **Server** (display name), **Active**, **Active (*N* days)**, **Players**. |
| **Network page** | Most active table (`plan.top`, default `10`, range `1`–`100`) | Top active players across the network (skips exempt players). |
| **Player page** | Active time (network) & Active time (network, this week) | Whole-network all-time and calendar week active time. |
| **Player page** | AFK time (network) | Whole-network AFK time. |
| **Player page — *Servers* tab** | Per-server player table | Columns: **Server** (display name), **Active**, **AFK**, **Total**. |

Plan refreshes player pages when players join or leave, and updates server and network summaries automatically on its regular refresh schedule.

## XaliStaff Integration (Velocity)

When XaliStaff is installed on Velocity and `staff.enable: true`, XaliPlaytime provides nine `{playtime-*}` placeholders for `modules.yml`:

| Placeholder | Value |
|---|---|
| `{playtime-active}` | Whole-network active playtime (short format, like `1d 4h`). |
| `{playtime-afk}` | Whole-network AFK time. |
| `{playtime-total}` | Whole-network total playtime (active + AFK). |
| `{playtime-today}` | Whole-network active playtime today (using Velocity's `time-zone`). |
| `{playtime-week}` | Whole-network active playtime this calendar week (using Velocity's `time-zone` and `week-starts-on`). |
| `{playtime-servers}` | Number of servers where the player has saved playtime. |
| `{playtime-server-active}` | Active playtime on the player's current Velocity server. |
| `{playtime-server-afk}` | AFK time on the player's current Velocity server. |
| `{playtime-server-total}` | Total playtime (active + AFK) on the player's current Velocity server. |

Values stay cached in memory for 15 seconds so lookups never block Velocity. With Redis sync enabled, they clear right away on player quit or admin edits (periodic saves do not clear them).

**File:** `plugins/xalistaff/modules.yml` (excerpt)
```yaml
format: "&7Playtime: &a{playtime-active} &8(&7Week: &f{playtime-week}&7, Here: &f{playtime-server-active}&8)"
```

## XaliRefer Integration

[XaliRefer](https://wiki.xalitoria.com/xali-refer/) requires XaliPlaytime to check `playtime.requirement` (default `2h`) using **active** playtime:

1. XaliPlaytime starts first and provides its public API.
2. XaliRefer listens for newly saved active playtime.
3. Every `counting.save-interval` (default `1m`) and whenever a player leaves, XaliPlaytime sends their saved active time to XaliRefer.
4. XaliRefer adds that time to open referrals and completes them once `playtime.requirement` is reached.
5. Between saves, XaliRefer reads live unsaved active time so `/refer`, `/refer list`, `/refer admin online`, and `%xrefer_...%` stay up to date.

Because XaliRefer relies on XaliPlaytime's active-time filter, changing `counting.*` in XaliPlaytime directly controls what counts toward referral completion.
