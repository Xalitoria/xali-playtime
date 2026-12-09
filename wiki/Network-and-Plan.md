# Network and Plan

XaliPlaytime scales from a single server to a multi-server **Velocity** network by sharing a MariaDB or MySQL database. Backend servers count players locally and append deltas under their own `server-name`, while the optional Velocity plugin reads that database to power **Plan** network pages, **XaliStaff** placeholders, and proxy-level server management.

## Multi-Server Architecture

1. **Shared database** — Point every Paper/Folia server at the same MariaDB or MySQL database with the same `database.table-prefix` (default `xaliplaytime_`).
2. **Unique `server-name`** — Give each backend server a unique `server-name` (matching `velocity.toml` is easiest to follow). Never share a `server-name` across two distinct servers unless you intentionally want them recorded as one server.
3. **Proxy mode** — Set `proxy.enabled: true` in each Paper server's `config.yml`. This splits local-server and whole-network tracking in `/playtime`, `/playtime top server`, `/playtime servers`, placeholders, Plan, and `XaliPlaytimeApi`.
4. **Additive writes** — Every save executes `active = active + ?` on both `<prefix>playtime` (whole-network totals) and `<prefix>timeline` (per-`(player, at, server)` 15-minute slot). Servers never overwrite another server's time, and the Velocity proxy never tracks playtime itself.
5. **Server display names** — Set `server-display-name` (for example, `"Survival"`) on each Paper server. On startup and reload, each server publishes its display name to `<prefix>server` so every other server, `/playtime servers`, XaliMenu, Plan, and Velocity display the friendly name automatically. Local `server-display-names` maps override the database table when needed.

### Optional Redis Sync

When `redis.enable: true` is configured with the same host and `redis.prefix` (default `xaliplaytime`) across Paper servers and Velocity:

- Paper servers publish mutation events (`UPDATED`, `ADJUSTED`, `RESET`, `PURGED`, `SERVER_PURGED`, `SERVER_MERGED`, `SERVER_IMPORTED`, `INACTIVE_PURGED`) on `<prefix>:events`.
- Other Paper servers immediately invalidate offline caches, resync affected online sessions (discarding pre-reset/pre-purge pending time cleanly), and trigger a debounced (500 ms) leaderboard refresh.
- Velocity invalidates its XaliStaff value cache on remote Paper events, and broadcasts `/xaliplaytimev reset`, `purge`, and `merge` back to Paper servers.
- Paper servers also sync `language/<language>.yml` across the network via `<prefix>:messages` (newest-save-wins).

> [!NOTE]
> Redis is optional. Without Redis, cross-server totals stay accurate through the shared database, while offline caches expire after 30 seconds, leaderboards refresh every `leaderboard.refresh`, and XaliStaff caches refresh every 15 seconds.

## Velocity Companion Plugin

Install `xali-playtime-<version>-velocity.jar` on the Velocity 4 proxy where Plan, XaliStaff, or proxy admin commands run.

- Writes `plugins/xaliplaytime/config.yml` on first start.
- Uses a **read-only** database pool (`SELECT` privileges are sufficient) unless `admin.enable: true`.
- Never creates or migrates tables—start at least one Paper server first so the schema exists.
- Stays idle if Plan is disabled/absent, XaliStaff is disabled/absent, and `admin.enable: false`.
- Cannot aggregate backend servers using local SQLite files.

### Proxy Administration (`/xaliplaytimev`)

Enable `admin.enable: true` in `plugins/xaliplaytime/config.yml` (requires `INSERT`, `UPDATE`, and `DELETE` database privileges and a proxy restart) to register the **console-only** `/xaliplaytimev` command (aliases `/playtimev`, `/xplaytimev`):

- `/xaliplaytimev servers` — Lists every server recorded in `<prefix>timeline` with its resolved display name, distinct player count, total active time, and total AFK time.
- `/xaliplaytimev reset <server> <player>` — Clears all playtime for `<player>` on `<server>`, subtracts it from `<prefix>playtime`, and writes a zero marker so vanilla stats are not re-imported.
- `/xaliplaytimev purge <server> [confirm]` — Previews or clears all playtime for every player on `<server>`.
- `/xaliplaytimev merge <from> <to> [confirm]` (alias `move`) — Previews or atomically merges every `<prefix>timeline` slot from `<from>` into `<to>` (summing colliding `(player, at)` slots), deletes `<from>` (along with its `<prefix>server` and `<prefix>exempt` entries), and leaves whole-network totals unchanged. Useful when renaming a server's `server-name` or retiring an old server.

> [!WARNING]
> If Redis is disabled, `/xaliplaytimev` modifies the shared database without notifying running Paper servers; online players on the affected server may still hold up to `counting.save-interval` of unsaved time in memory. Stop the target server first or enable Redis for immediate resync.

## Plan (Player Analytics) Integration

Plan has its own built-in playtime metric that counts every second a player is connected. XaliPlaytime registers a **XaliPlaytime** `DataExtension` showing the **active** and **AFK** breakdown instead.

- Hooked automatically whenever Plan enables (regardless of plugin load order) and re-registered automatically if Plan reloads.
- Queries execute off the server/proxy main thread with a 5-second short-lived cache per lookup.
- Toggle with `plan.enable` in Paper `config.yml` (restart required) and Velocity `config.yml` (restart required).

### Paper / Folia Pages (`PlanExtension`)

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

### Velocity Network Pages (`ProxyPlanExtension`)

| Plan Page | Element | Details |
|---|---|---|
| **Network page** | Active time (today / this week / total) | Sum of active time across all servers sharing the database. |
| **Network page** | Servers counting | Count of distinct servers that have recorded playtime. |
| **Network page — *Servers* tab** | Per-server table (`plan.days`, default `7`, range `1`–`90`) | Columns: **Server** (display name), **Active**, **Active (*N* days)**, **Players**. |
| **Network page** | Most active table (`plan.top`, default `10`, range `1`–`100`) | Top active players across the whole network (excludes exempt players). |
| **Player page** | Active time (network) & Active time (network, this week) | Whole-network all-time and current calendar week active time. |
| **Player page** | AFK time (network) | Whole-network AFK time. |
| **Player page — *Servers* tab** | Per-server player table | Columns: **Server** (display name), **Active**, **AFK**, **Total**. |

Plan refreshes player data on `PLAYER_JOIN` and `PLAYER_LEAVE`, and refreshes server/network summaries on `SERVER_EXTENSION_REGISTER` and `SERVER_PERIODICAL`.

## XaliStaff Integration (Velocity)

When [XaliStaff](https://github.com/Xalitoria/xali-staff) is installed on the Velocity proxy and `staff.enable: true`, XaliPlaytime registers a non-blocking `StaffValueProvider` (`id: xaliplaytime`) supplying nine `{playtime-*}` values for XaliStaff's `modules.yml`:

| Placeholder | Value |
|---|---|
| `{playtime-active}` | Whole-network active playtime (compact units, e.g., `1d 4h`). |
| `{playtime-afk}` | Whole-network AFK time. |
| `{playtime-total}` | Whole-network total playtime (active + AFK). |
| `{playtime-today}` | Whole-network active playtime today (using Velocity `time-zone`). |
| `{playtime-week}` | Whole-network active playtime this calendar week (using Velocity `time-zone` and `week-starts-on`). |
| `{playtime-servers}` | Number of servers where the player has recorded playtime. |
| `{playtime-server-active}` | Active playtime on the player's current Velocity server. |
| `{playtime-server-afk}` | AFK time on the player's current Velocity server. |
| `{playtime-server-total}` | Total playtime (active + AFK) on the player's current Velocity server. |

Values are served from an in-memory cache (15-second TTL, 10-minute eviction, up to 512 entries) refreshed asynchronously on the Velocity scheduler and invalidated immediately via Redis when enabled.

## XaliRefer Integration

[XaliRefer](https://github.com/Xalitoria/xali-refer) hard-depends on XaliPlaytime to enforce its `playtime.requirement` (default `2h`) using **active** playtime rather than AFK time:

1. XaliPlaytime loads first and registers `XaliPlaytimeApi` with Bukkit's `ServicesManager`.
2. XaliRefer registers a `PlaytimeListener` via `XaliPlaytimeApi.addListener(plugin, listener)`.
3. Every `counting.save-interval` (default `1m`) and whenever a player quits, XaliPlaytime credits the newly saved `activeMillis` to XaliRefer's listener.
4. XaliRefer adds that active time to any open referral for that player and completes the referral once it reaches `playtime.requirement`.
5. Between saves, XaliRefer calls `XaliPlaytimeApi.pendingActive(uuid)` so `/refer`, `/refer list`, `/refer admin online`, and `%xrefer_...%` placeholders show live progress without waiting for the next save interval.

Because XaliPlaytime handles all AFK detection and anti-AFK-machine rules, tuning `counting.*` in XaliPlaytime's `config.yml` directly controls what counts toward referral completion in XaliRefer.
