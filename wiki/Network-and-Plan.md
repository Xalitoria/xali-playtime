# Network and Plan

XaliPlaytime scales across a **Velocity** network by sharing one MariaDB or MySQL database. Backend Paper/Folia servers count playtime locally under their own `server-name`. The optional Velocity plugin reads that shared database to render **Plan** network pages, supply **XaliStaff** values, and provide proxy console administration.

## Multi-Server Architecture

1. **Shared database** — Point every Paper/Folia server at the same MariaDB or MySQL database with the same `database.table-prefix` (default `xaliplaytime_`).
2. **Unique `server-name`** — Assign each backend server a unique `server-name` (matching `velocity.toml` is recommended). Reuse a name only if two servers should combine into one history.
3. **Proxy mode** — Set `proxy.enabled: true` on each Paper server to separate local-server and whole-network totals across `/playtime`, `/playtime top server`, `/playtime servers`, placeholders, Plan, and `XaliPlaytimeApi`.
4. **Additive writes** — Every flush adds deltas (`active = active + ?`) to `<prefix>playtime` (network totals) and `<prefix>timeline` (per-`(player, at, server)` 15-minute slots). Servers do not overwrite each other, and Velocity does not track playtime.
5. **Server display names** — Set `server-display-name` (e.g., `"Survival"`) on each Paper server. On startup and reload, each server writes its display name to `<prefix>server` so all servers, `/playtime servers`, XaliMenu, Plan, and Velocity display it automatically. Local `server-display-names` entries override the table.

## Optional Redis Sync

Enabling `redis.enable: true` with a matching host and `redis.prefix` (default `xaliplaytime`) across Paper servers and Velocity adds immediate cross-server sync:

- Paper servers publish mutation events (`UPDATED`, `ADJUSTED`, `RESET`, `PURGED`, `SERVER_PURGED`, `SERVER_MERGED`, `SERVER_IMPORTED`, `INACTIVE_PURGED`) on `<prefix>:events`.
- Receiving Paper servers immediately invalidate offline caches, resync affected online sessions (discarding pre-reset/pre-purge unsaved deltas), and trigger a debounced (500 ms) leaderboard refresh.
- Velocity invalidates XaliStaff caches on remote Paper events and broadcasts `/xaliplaytimev reset`, `purge`, and `merge` back to Paper servers.
- Paper servers synchronize `language/<language>.yml` via `<prefix>:messages` (newest save wins).

> [!NOTE]
> Redis is optional. Without Redis, totals stay accurate via the shared database; offline caches refresh after 30 seconds, leaderboards after `leaderboard.refresh`, and XaliStaff caches after 15 seconds.

## Velocity Companion Plugin

Install `xali-playtime-<version>-velocity.jar` on Velocity 4 (see [Installation](Installation#installing-on-velocity) and [Configuration](Configuration#velocity-configuration)):

- Creates `plugins/xaliplaytime/config.yml` on first start.
- Opens a **read-only** database pool (`SELECT` only) unless `admin.enable: true`.
- Does not create or migrate tables—start at least one Paper server first.
- Stays idle when Plan is absent/disabled, XaliStaff is absent/disabled, and `admin.enable: false`.
- Cannot aggregate local SQLite databases on backend servers.

### Proxy Admin Commands

Setting `admin.enable: true` in `plugins/xaliplaytime/config.yml` (requires `INSERT`, `UPDATE`, and `DELETE` database privileges and a proxy restart) registers the **console-only** `/xaliplaytimev` command (aliases: `/playtimev`, `/xplaytimev`):

- `/xaliplaytimev servers` — Lists every server in `<prefix>timeline` with its display name, player count, total active time, and total AFK time.
- `/xaliplaytimev reset <server> <player>` — Clears `<player>`'s time on `<server>`, subtracts it from `<prefix>playtime`, and writes a zero marker to prevent vanilla re-import.
- `/xaliplaytimev purge <server> [confirm]` — Previews or clears all playtime for every player on `<server>`.
- `/xaliplaytimev merge <from> <to> [confirm]` (alias `move`) — Previews or atomically merges `<prefix>timeline` slots from `<from>` into `<to>` (summing colliding `(player, at)` slots), deletes `<from>` (plus its `<prefix>server` and `<prefix>exempt` rows), and keeps whole-network totals unchanged.

#### Example: Merging a Renamed Server

To move history from `survival-s1` into `survival` from the Velocity console:

```console
user $ xaliplaytimev servers
user $ xaliplaytimev merge survival-s1 survival
user $ xaliplaytimev merge survival-s1 survival confirm
```

> [!WARNING]
> Without Redis, `/xaliplaytimev` edits the database without notifying running Paper servers; online players on the target server may still hold up to `counting.save-interval` of unsaved time in memory. Stop the target server first or enable Redis.

## Plan (Player Analytics) Integration

Plan's built-in playtime counts total connected time. XaliPlaytime registers a **XaliPlaytime** `DataExtension` displaying **active** and **AFK** time separately.

- Hooks automatically when Plan enables (regardless of load order) and re-registers on Plan reloads.
- Runs queries off the main thread with a 5-second short-lived cache per lookup.
- Controlled by `plan.enable` in Paper `config.yml` and Velocity `config.yml` (restart required).

### Paper and Folia Pages

| Plan Page | Element | Details |
|---|---|---|
| **Player page** | Active time | Whole-network all-time active playtime. |
| **Player page** | Active time (this week / this month / this year) | Whole-network active playtime for the current calendar week, month, and year. |
| **Player page** | AFK time | Whole-network all-time AFK time. |
| **Player page** | Active time (this server) & AFK time (this server) | Local-server active and AFK totals. |
| **Player page** | Place | Whole-network all-time leaderboard rank (`0` if unranked or exempt). |
| **Player page — *Days* tab** | Daily table (`plan.days`, default `14`, range `1`–`90`) | Columns: **Day**, **Active**, **AFK**, **Total**. Scoped to this server when `proxy.enabled: true`. |
| **Server page** | Active time (today / total) & AFK time (today / total) | Aggregate active and AFK time of all players on this server. |
| **Server page** | Most active table | Top 10 active players on this server (excludes exempt players). |

### Velocity Network Pages

| Plan Page | Element | Details |
|---|---|---|
| **Network page** | Active time (today / this week / total) | Sum of active time across all servers sharing the database. |
| **Network page** | Servers counting | Distinct servers with recorded playtime. |
| **Network page — *Servers* tab** | Per-server table (`plan.days`, default `7`, range `1`–`90`) | Columns: **Server** (display name), **Active**, **Active (*N* days)**, **Players**. |
| **Network page** | Most active table (`plan.top`, default `10`, range `1`–`100`) | Top active players across the network (excludes exempt players). |
| **Player page** | Active time (network) & Active time (network, this week) | Whole-network all-time and calendar week active time. |
| **Player page** | AFK time (network) | Whole-network AFK time. |
| **Player page — *Servers* tab** | Per-server player table | Columns: **Server** (display name), **Active**, **AFK**, **Total**. |

Plan refreshes player data on `PLAYER_JOIN` and `PLAYER_LEAVE`, and server/network summaries on `SERVER_EXTENSION_REGISTER` and `SERVER_PERIODICAL`.

## XaliStaff Integration (Velocity)

When XaliStaff is installed on Velocity and `staff.enable: true`, XaliPlaytime registers a non-blocking `StaffValueProvider` (`id: xaliplaytime`) supplying nine `{playtime-*}` values for `modules.yml`:

| Placeholder | Value |
|---|---|
| `{playtime-active}` | Whole-network active playtime (compact units, e.g., `1d 4h`). |
| `{playtime-afk}` | Whole-network AFK time. |
| `{playtime-total}` | Whole-network total playtime (active + AFK). |
| `{playtime-today}` | Whole-network active playtime today (Velocity `time-zone`). |
| `{playtime-week}` | Whole-network active playtime this calendar week (Velocity `time-zone` and `week-starts-on`). |
| `{playtime-servers}` | Number of servers with recorded playtime for the player. |
| `{playtime-server-active}` | Active playtime on the player's current Velocity server. |
| `{playtime-server-afk}` | AFK time on the player's current Velocity server. |
| `{playtime-server-total}` | Total playtime (active + AFK) on the player's current Velocity server. |

Values use an in-memory cache (15-second TTL, 10-minute eviction, up to 512 entries) refreshed asynchronously on Velocity's scheduler and invalidated via Redis when enabled.

**`plugins/xalistaff/modules.yml` (excerpt)**
```yaml
format: "&7Playtime: &a{playtime-active} &8(&7Week: &f{playtime-week}&7, Here: &f{playtime-server-active}&8)"
```

## XaliRefer Integration

[XaliRefer](https://github.com/Xalitoria/xali-refer) hard-depends on XaliPlaytime to enforce `playtime.requirement` (default `2h`) using **active** playtime:

1. XaliPlaytime starts first and registers `XaliPlaytimeApi` with Bukkit's `ServicesManager`.
2. XaliRefer registers a `PlaytimeListener` via `XaliPlaytimeApi.addListener(plugin, listener)`.
3. Every `counting.save-interval` (default `1m`) and on player quit, XaliPlaytime passes saved `activeMillis` to XaliRefer.
4. XaliRefer credits open referrals and completes them once `playtime.requirement` is met.
5. Between saves, XaliRefer reads `XaliPlaytimeApi.pendingActive(uuid)` so `/refer`, `/refer list`, `/refer admin online`, and `%xrefer_...%` placeholders show live progress.

Adjusting `counting.*` in XaliPlaytime directly governs what counts toward referral completion in XaliRefer.
