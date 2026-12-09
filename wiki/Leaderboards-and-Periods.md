# Leaderboards and Periods

XaliPlaytime never resets counters to calculate daily, weekly, monthly, or yearly rankings. Instead, every saved stretch of play is recorded with its UTC timestamp in `<prefix>timeline`, and every period query sums the rows whose timestamps fall inside that period's window.

## How `timeline.at` Tracking Works

Whenever a player's time is flushed to the database (every `counting.save-interval`, on quit, on shutdown, or via `/playtime admin save`), XaliPlaytime adds the delta to two tables in a single transaction:

1. **`<prefix>playtime`** — Cumulative all-time network totals (`active`, `afk`, `connected`, `joins`).
2. **`<prefix>timeline`** — Keyed by `(player, at, server)`, where `at` is the start of the **15-minute UTC slot** (`900,000 ms`, computed as `floorDiv(epochMillis, 900_000) * 900_000`).

Because every write is an addition (`active = active + ?`) rather than an overwrite, multiple servers writing to a shared database never clobber each other's contributions.

Why 15-minute slots?

- Every IANA time zone's midnight—including half-hour offsets like `Asia/Kolkata` (UTC+05:30) and quarter-hour offsets like `Asia/Kathmandu` (UTC+05:45)—falls cleanly on a slot boundary.
- Rolling periods (`rolling_day`, `rolling_week`, etc.) stay accurate to within 15 minutes without storing one row per minute.
- Changing `leaderboard.time-zone` or `leaderboard.week-starts-on` retroactively applies to all previously stored history as soon as you run `/playtime admin reload`.

## Period Types

Every leaderboard, `/playtime top` command, period placeholder, and `XaliPlaytimeApi` leaderboard query accepts one of nine `Period` values:

| Key | API Enum (`PlaytimePeriod`) | Type | Window (`[from, until)`) |
|---|---|---|---|
| `day` | `DAY` | Calendar | Today from midnight (`00:00`) to tomorrow's midnight in the configured time zone. |
| `week` | `WEEK` | Calendar | From `00:00` on the configured `week-starts-on` day to 7 days later. |
| `month` | `MONTH` | Calendar | From `00:00` on the 1st of the current month to the 1st of next month. |
| `year` | `YEAR` | Calendar | From `00:00` on January 1 to January 1 of the next year. |
| `rolling_day` | `ROLLING_DAY` | Rolling | Last 24 hours ending now (`now - 24h` onward). |
| `rolling_week` | `ROLLING_WEEK` | Rolling | Last 7 days (`168h`) ending now. |
| `rolling_month` | `ROLLING_MONTH` | Rolling | Last 30 days (`720h`) ending now. |
| `rolling_year` | `ROLLING_YEAR` | Rolling | Last 365 days ending now. |
| `all` | `ALL` | All-time | All recorded active time since counting began. |

> [!NOTE]
> Calendar days follow civil time in `leaderboard.time-zone`. On Daylight Saving Time transition days, a calendar `day` is naturally **23 hours** or **25 hours** long, while `rolling_day` is always **24 hours**.

## Time Zones and Week Boundaries

Configure the leaderboard clock in `plugins/XaliPlaytime/config.yml`:

```yaml
leaderboard:
  refresh: 5m
  per-page: 10
  size: 100
  time-zone: "America/New_York"
  week-starts-on: monday
```

- **`leaderboard.time-zone`** — Accepts any standard IANA time zone ID (such as `UTC`, `America/New_York`, `Europe/Paris`, `Asia/Tokyo`). Leave empty `""` to use the server JVM's system time zone.
- **`leaderboard.week-starts-on`** — Accepts any day of the week (`monday`, `tuesday`, ..., `sunday`, case-insensitive). Defaults to `monday` (ISO 8601).

On a multi-server network, set the exact same `leaderboard.time-zone` and `leaderboard.week-starts-on` on every Paper server—and set matching `time-zone` and `week-starts-on` in Velocity's `plugins/xaliplaytime/config.yml`—so `/playtime`, placeholders, Plan pages, and XaliStaff all reset at the same instant.

## Cached Snapshots & Refresh Behavior

Leaderboards are read from memory (`StateFlow<Map<Period, Snapshot<Ranked>>>`) so commands, placeholders, XaliMenu catalogs, and API calls never block region threads.

- **Periodic refresh** — All 9 periods (for network scope, plus local server scope when `proxy.enabled: true`) are fetched together in a single batched transaction every `leaderboard.refresh` (default `5m`), keeping up to `leaderboard.size` places (default `100`).
- **Midnight boundary alignment** — The refresh scheduler automatically wakes up at `clock.nextBoundary(now) + 1s` (just past midnight in `leaderboard.time-zone`), even if `leaderboard.refresh` would not fire until later.
- **Snapshot expiration** — Each cached board is wrapped in a `Snapshot(window, entries)`. If `now` passes the end of a calendar window before the midnight refresh completes, `snapshot.at(now)` returns an empty list rather than showing yesterday's rankings as today's.
- **On-demand refreshes** — Admin modifications (`add`, `remove`, `set`, `reset`, `purge`, `purge-server`, `purge-inactive`, `import-essentials`), `/playtime admin reload`, and debounced cross-server Redis events trigger refreshes automatically.
- **Ranking & ties** — Leaderboards rank by **active time** only (players with 0 ms are excluded). Players with identical active milliseconds share the same position using standard competition ranking (`1, 2, 2, 4`).

## Scopes: Network vs. Server

| Scope | Command Keyword | API Enum (`PlaytimeScope`) | Behavior |
|---|---|---|---|
| Network | `network` (default) | `PlaytimeScope.NETWORK` | Sums `<prefix>timeline` (or `<prefix>playtime` for `all`) across every server sharing the database. |
| Server | `server` | `PlaytimeScope.SERVER` | Sums `<prefix>timeline` rows matching this server's `server-name`. In standalone mode (`proxy.enabled: false`), server and network leaderboards are identical. |

## Exempting Players from Leaderboards

Grant `xaliplaytime.leaderboard.exempt` to keep staff accounts, bots, or test accounts off all leaderboards (commands, XaliMenu, placeholders, API, incoming webhooks, and Plan top lists):

```console
user $ lp group staff permission set xaliplaytime.leaderboard.exempt true
```

- Their playtime is still tracked and viewable via `/playtime` and `/playtime info <player>`, but they do not appear in rankings and their position is empty (`0` in the API).
- The permission defaults to `FALSE` for everyone, **including operators**, though wildcard permissions such as `*` or `xaliplaytime.*` will match it unless explicitly negated.
- Because offline players cannot be queried through Bukkit's permission API, each server stores exemption status per `(player, server)` in `<prefix>exempt`:
  - **Online players** — Updated within `counting.check-interval` (default `5s`).
  - **Offline players with LuckPerms** — Re-checked asynchronously at each `leaderboard.refresh` (up to 5 passes so newly promoted players into the top `leaderboard.size` are also checked). Grant the permission **without a `world` context**, since LuckPerms cannot evaluate world contexts for offline players.
  - **Offline players without LuckPerms** — Retain the exemption state observed when they were last online.
- A player marked exempt on **any** server is excluded from **network** leaderboards; a player marked exempt on **this** server is excluded from this server's local leaderboards.

## Querying Top Rankings

- **In-game command**: `/playtime top [server|network] [period] [page]` (for example, `/playtime top week`, `/playtime top server rolling_month 2`). See [Commands and Permissions](Commands-and-Permissions).
- **XaliMenu**: `/playtime menu top` (opens `xaliplaytime:top`, backed by the `xaliplaytime:top` catalog).
- **PlaceholderAPI**: `%xplaytime_top_<n>_name%`, `%xplaytime_top_<period>_<n>_time_formatted%`, `%xplaytime_server_top_<period>_<n>_name%`, `%xplaytime_position_<period>%`. See [Placeholders](Placeholders).
- **Public API**: `api.top(PlaytimePeriod.WEEK, 10, PlaytimeScope.NETWORK)` and `api.position(uuid, PlaytimePeriod.WEEK)`. See [Public API](Public-API).
- **Incoming HTTP Webhook**: `GET /playtime/leaderboard?scope=network&period=week&limit=10`.
