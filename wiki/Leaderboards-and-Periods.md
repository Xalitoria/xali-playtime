# Leaderboards and Periods

XaliPlaytime never has to wipe counters to run daily, weekly, monthly, or yearly leaderboards. Every time playtime is saved, it is recorded under its 15-minute time slot. Each leaderboard simply adds up the slots inside that time window.

## Calendar vs. Rolling Periods

XaliPlaytime has **calendar** periods (`day`, `week`, `month`, `year`) and **rolling** periods (`rolling_day`, `rolling_week`, `rolling_month`, `rolling_year`).

Suppose your server uses `America/New_York`, weeks start on `monday`, and right now it is **Wednesday at 3:00 PM**:

| Property | Calendar Week (`week`) | Rolling Week (`rolling_week`) |
|---|---|---|
| **Time counted** | Monday 12:00 AM → Wednesday 3:00 PM (2 days, 15 hours) | Last Wednesday 3:00 PM → Today 3:00 PM (always 168 hours) |
| **What happens Monday at midnight** | Resets to `0` for everyone. | No reset; time older than 7 days falls off every 15 minutes. |
| **Best for** | Weekly events, prizes, and "Top Player This Week". | Recent activity checks for staff, clans, or active players. |
| **Command** | `/playtime top week` | `/playtime top rolling_week` |
| **Placeholder** | `%xplaytime_top_week_1_name%` | `%xplaytime_top_rolling_week_1_name%` |

Daily periods work the same way. `day` starts at midnight in your configured time zone, while `rolling_day` always looks back 24 hours.

> [!NOTE]
> Calendar days follow local clock time in `leaderboard.time-zone`. On Daylight Saving Time switch days, a calendar `day` lasts **23 hours** or **25 hours**, while `rolling_day` is always **24 hours**.

## All 9 Period Types

Every `/playtime top` command and period placeholder accepts these nine period keys (developers can see the matching Java API enum names in [Public API](Public-API)):

| Key | Type | Time Window |
|---|---|---|
| `day` | Calendar | Today at `00:00` until tomorrow at `00:00` in your time zone. |
| `week` | Calendar | `00:00` on `week-starts-on` until 7 days later. |
| `month` | Calendar | `00:00` on day 1 of this month until day 1 of next month. |
| `year` | Calendar | `00:00` on January 1 until January 1 of next year. |
| `rolling_day` | Rolling | Last 24 hours up to now. |
| `rolling_week` | Rolling | Last 7 days (168 hours) up to now. |
| `rolling_month` | Rolling | Last 30 days (720 hours) up to now. |
| `rolling_year` | Rolling | Last 365 days up to now. |
| `all` | All-time | All saved active playtime. |

## How 15-Minute Slots Work

XaliPlaytime saves every `counting.save-interval`, on quit, on shutdown, and when you run `/playtime admin save`. Each save adds the newly earned time to both the player's all-time network total and the current 15-minute slot for that server. Because each server adds to its own slots instead of overwriting totals, multiple servers sharing one database never clash.

Why 15-minute slots work so well:

- Every world time zone lines up cleanly with midnight, even half-hour zones (`Asia/Kolkata`, UTC+05:30) and quarter-hour zones (`Asia/Kathmandu`, UTC+05:45).
- Rolling windows stay accurate within 15 minutes without filling your database with per-minute rows.
- If you change `leaderboard.time-zone` or `leaderboard.week-starts-on` and reload, past playtime automatically recalculates under the new schedule.

## Time Zones and Week Boundaries

**File:** `plugins/XaliPlaytime/config.yml`
```yaml
leaderboard:
  refresh: 5m                   # How often cached boards update
  per-page: 10                  # Entries per page in /playtime top
  size: 100                     # Max ranks stored in memory
  time-zone: "America/New_York" # Blank "" uses the server's system zone
  week-starts-on: monday        # Any day from monday through sunday
```

On a multi-server network, use the exact same `leaderboard.time-zone` and `leaderboard.week-starts-on` on every Paper server, and match `time-zone` and `week-starts-on` in Velocity's `plugins/xaliplaytime/config.yml`.

## Refresh Behavior and Ties

Leaderboards are cached in memory so commands, placeholders, XaliMenu screens, and API calls stay instant and never freeze the server.

- **Scheduled refresh** — All 9 periods refresh together every `leaderboard.refresh` (default `5m`), storing up to `leaderboard.size` places (default `100`).
- **Midnight reset** — Calendar boards refresh automatically one second after midnight in `leaderboard.time-zone`. If midnight passes before the refresh finishes, yesterday's board is hidden instead of shown as today's.
- **Instant updates** — Admin edits (`add`, `remove`, `set`, `reset`, `purge`, `purge-server`, `purge-inactive`, `import-essentials`), `/playtime admin reload`, and Redis updates from admin or server-wide changes trigger a refresh automatically. Player-quit saves over Redis mark caches stale without forcing a board refresh.
- **Ranking and ties** — Leaderboards rank by **active time** only (players with `0` active time are skipped). Tied players share the same rank, and the next rank skips forward (`1, 2, 2, 4`).

**What you see in-game when two players tie for second place (`/playtime top week`):**

```text
XALIPLAYTIME > Most active, this week (1/2)
#1 Alex - 18 hours, 40 minutes
#2 Jordan - 14 hours, 5 minutes
#2 Sam - 14 hours, 5 minutes
#4 Riley - 6 hours, 15 minutes
```

## Network vs. Server Scopes

| Scope | Command Keyword | Behavior |
|---|---|---|
| Network | `network` (default) | Adds up playtime across all servers sharing the database. |
| Server | `server` | Counts only playtime earned on this server. Same as network scope when `proxy.enabled: false`. |

## Exempting Players from Leaderboards

Give the `xaliplaytime.leaderboard.exempt` permission to hide staff, bots, or test accounts from every leaderboard (commands, XaliMenu, placeholders, API, incoming webhooks, and Plan top tables):

```text
/lp group staff permission set xaliplaytime.leaderboard.exempt true
```

How exemptions work:

- Exempt players are still tracked and can still check `/playtime` and `/playtime info <player>`. They just do not appear on leaderboards, and their rank stays blank (`0` in the API).
- Nobody has this permission by default, **not even operators**. Wildcard permissions (`*`, `xaliplaytime.*`) still grant it unless you set it to `false`.
- Exemption status updates per server:
  - **Online players** — Updates within `counting.check-interval` (default `5s`).
  - **Offline players with LuckPerms** — Re-checked automatically in the background on every `leaderboard.refresh`. Do not add a `world` context to this permission, because LuckPerms cannot check world contexts for offline players.
  - **Offline players without LuckPerms** — Keeps the status they had when they were last online.
- Being exempt on **any** server hides a player from **network** leaderboards. Being exempt on **this** server hides them from this server's local leaderboards.

## Ways to Show Leaderboards

- **In-game command** — `/playtime top [server|network] [period] [page]` (for example, `/playtime top week` or `/playtime top server rolling_month 2`). See [Commands and Permissions](Commands-and-Permissions).
- **XaliMenu GUI** — `/playtime menu top` opens `xaliplaytime:top`.
- **PlaceholderAPI** — `%xplaytime_top_<n>_name%`, `%xplaytime_top_<period>_<n>_time_formatted%`, `%xplaytime_server_top_<period>_<n>_name%`, and `%xplaytime_position_<period>%`. See [Placeholders](Placeholders#leaderboard-placeholders).
- **Public API** — Read cached leaderboards and player ranks from another plugin. See [Public API](Public-API).
- **Incoming HTTP API** — `GET /playtime/leaderboard?scope=network&period=week&limit=10`.
