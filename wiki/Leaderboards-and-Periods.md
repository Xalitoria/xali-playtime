# Leaderboards and Periods

XaliPlaytime does not reset counters to build daily, weekly, monthly, or yearly rankings. Each saved stretch of play is stored with its UTC timestamp in `<prefix>timeline`, and each leaderboard sums the rows whose timestamps fall inside the requested window.

## Calendar vs. Rolling Periods

XaliPlaytime supports **calendar** periods (`day`, `week`, `month`, `year`) and **rolling** periods (`rolling_day`, `rolling_week`, `rolling_month`, `rolling_year`).

Example: `leaderboard.time-zone: "America/New_York"`, `leaderboard.week-starts-on: monday`, current time **Wednesday 3:00 PM**.

| Property | Calendar Week (`week`) | Rolling Week (`rolling_week`) |
|---|---|---|
| **Window counted** | Monday 00:00 → Wednesday 15:00 (2 days, 15 hours) | Previous Wednesday 15:00 → Today 15:00 (always 168 hours) |
| **Behavior at Monday 00:00** | Starts from `0` for all players. | No reset; time older than 7 days drops off every 15 minutes. |
| **Typical use** | Weekly competitions, rewards, "Top Player This Week". | Recent activity rankings, staff/clan activity checks. |
| **Command** | `/playtime top week` | `/playtime top rolling_week` |
| **Placeholder** | `%xplaytime_top_week_1_name%` | `%xplaytime_top_rolling_week_1_name%` |

The same distinction applies to `day` vs. `rolling_day`: `day` begins at `00:00` in `leaderboard.time-zone`, while `rolling_day` always spans the preceding 24 hours.

> [!NOTE]
> Calendar days follow civil time in `leaderboard.time-zone`. On Daylight Saving Time transition days, a calendar `day` is **23 hours** or **25 hours** long, whereas `rolling_day` is always **24 hours**.

## All 9 Period Types

Every `/playtime top` command, period placeholder, and `XaliPlaytimeApi` leaderboard query accepts one of these nine values:

| Key | API Enum (`PlaytimePeriod`) | Type | Window (`[from, until)`) |
|---|---|---|---|
| `day` | `DAY` | Calendar | Today `00:00` to tomorrow `00:00` in the configured time zone. |
| `week` | `WEEK` | Calendar | `00:00` on `week-starts-on` to 7 days later. |
| `month` | `MONTH` | Calendar | `00:00` on day 1 of the current month to day 1 of next month. |
| `year` | `YEAR` | Calendar | `00:00` on January 1 to January 1 of next year. |
| `rolling_day` | `ROLLING_DAY` | Rolling | Last 24 hours ending now. |
| `rolling_week` | `ROLLING_WEEK` | Rolling | Last 7 days (168 hours) ending now. |
| `rolling_month` | `ROLLING_MONTH` | Rolling | Last 30 days (720 hours) ending now. |
| `rolling_year` | `ROLLING_YEAR` | Rolling | Last 365 days ending now. |
| `all` | `ALL` | All-time | All recorded active time. |

## How 15-Minute Slots Work

On each flush (every `counting.save-interval`, on quit, on shutdown, or via `/playtime admin save`), XaliPlaytime updates two tables in one transaction:

1. **`<prefix>playtime`** — Cumulative all-time network totals (`active`, `afk`, `connected`, `joins`).
2. **`<prefix>timeline`** — Keyed by `(player, at, server)`, where `at` is the start of the **15-minute UTC slot** (`900,000 ms`, computed as `floorDiv(epochMillis, 900_000) * 900_000`).

Writes use addition (`active = active + ?`) rather than overwrites, so multiple servers sharing a database never overwrite each other's updates.

Benefits of 15-minute slots:

- Every IANA time zone's midnight—including half-hour zones (`Asia/Kolkata`, UTC+05:30) and quarter-hour zones (`Asia/Kathmandu`, UTC+05:45)—aligns cleanly with a slot boundary.
- Rolling windows stay accurate to within 15 minutes without storing per-minute rows.
- Changing `leaderboard.time-zone` or `leaderboard.week-starts-on` applies retroactively to existing history after `/playtime admin reload`.

## Time Zones and Week Boundaries

**File:** `plugins/XaliPlaytime/config.yml`
```yaml
leaderboard:
  refresh: 5m
  per-page: 10
  size: 100
  time-zone: "America/New_York"
  week-starts-on: monday
```

- `leaderboard.time-zone` — Any IANA time zone ID (`UTC`, `America/New_York`, `Europe/Paris`, `Asia/Tokyo`). Empty `""` uses the server JVM's system time zone.
- `leaderboard.week-starts-on` — Any day of the week (`monday` through `sunday`, case-insensitive). Defaults to `monday` (ISO 8601).

On a multi-server network, configure identical `leaderboard.time-zone` and `leaderboard.week-starts-on` values on every Paper server and matching `time-zone` / `week-starts-on` in Velocity's `plugins/xaliplaytime/config.yml`.

## Refresh Behavior and Ties

Leaderboards are cached in memory (`StateFlow<Map<Period, Snapshot<Ranked>>>`) so commands, placeholders, XaliMenu catalogs, and API calls never block region threads.

- **Periodic refresh** — All 9 periods (network scope, plus server scope when `proxy.enabled: true`) refresh together in one batched query every `leaderboard.refresh` (default `5m`), storing up to `leaderboard.size` places (default `100`).
- **Midnight boundary wake-up** — The scheduler refreshes automatically at `clock.nextBoundary(now) + 1s` (one second past midnight in `leaderboard.time-zone`).
- **Snapshot expiration** — Each board is stored as `Snapshot(window, entries)`. If `now` crosses midnight before the refresh completes, `snapshot.at(now)` returns an empty list rather than showing yesterday's board as today's.
- **On-demand refresh** — Admin edits (`add`, `remove`, `set`, `reset`, `purge`, `purge-server`, `purge-inactive`, `import-essentials`), `/playtime admin reload`, and debounced Redis events trigger refreshes automatically.
- **Ranking and ties** — Leaderboards rank by **active time** only (players with `0` ms are excluded). Identical active milliseconds receive the same rank using standard competition ranking (`1, 2, 2, 4`).

## Network vs. Server Scopes

| Scope | Command Keyword | API Enum (`PlaytimeScope`) | Behavior |
|---|---|---|---|
| Network | `network` (default) | `PlaytimeScope.NETWORK` | Sums `<prefix>timeline` (or `<prefix>playtime` for `all`) across all servers sharing the database. |
| Server | `server` | `PlaytimeScope.SERVER` | Sums `<prefix>timeline` rows for this server's `server-name`. Identical to network scope when `proxy.enabled: false`. |

## Exempting Players from Leaderboards

Grant `xaliplaytime.leaderboard.exempt` to exclude staff, bots, or test accounts from all leaderboards (commands, XaliMenu, placeholders, API, incoming webhooks, and Plan top tables):

```console
user $ lp group staff permission set xaliplaytime.leaderboard.exempt true
```

Behavior:

- Exempt players are still tracked and can run `/playtime` and `/playtime info <player>`, but they do not appear in rankings and their position is empty (`0` in the API).
- Defaults to `FALSE` for everyone, **including operators**. Wildcards (`*`, `xaliplaytime.*`) still match it unless negated.
- Exemption state is stored per `(player, server)` in `<prefix>exempt`:
  - **Online players** — Updated within `counting.check-interval` (default `5s`).
  - **Offline players with LuckPerms** — Re-checked asynchronously at each `leaderboard.refresh` (up to 5 passes). Grant without a `world` context because LuckPerms cannot evaluate world contexts offline.
  - **Offline players without LuckPerms** — Retain the state recorded when last online.
- Exempt status on **any** server excludes the player from **network** leaderboards; exempt status on **this** server excludes them from this server's local leaderboards.

## Querying Leaderboards

- **In-game command** — `/playtime top [server|network] [period] [page]` (e.g., `/playtime top week`, `/playtime top server rolling_month 2`). See [Commands and Permissions](Commands-and-Permissions).
- **XaliMenu** — `/playtime menu top` (`xaliplaytime:top`, backed by the `xaliplaytime:top` catalog).
- **PlaceholderAPI** — `%xplaytime_top_<n>_name%`, `%xplaytime_top_<period>_<n>_time_formatted%`, `%xplaytime_server_top_<period>_<n>_name%`, `%xplaytime_position_<period>%`. See [Placeholders](Placeholders#leaderboard-placeholders).
- **Public API** — `api.top(PlaytimePeriod.WEEK, 10, PlaytimeScope.NETWORK)` and `api.position(uuid, PlaytimePeriod.WEEK)`. See [Public API](Public-API).
- **Incoming HTTP API** — `GET /playtime/leaderboard?scope=network&period=week&limit=10`.
