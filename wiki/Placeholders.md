# Placeholders

XaliPlaytime provides placeholders across four integration surfaces: **PlaceholderAPI** (`%xplaytime_...%`), **Velocity XaliStaff** (`{playtime-*}`), **XaliMenu catalogs**, and **internal message templates** (`language/<language>.yml`).

---

## PlaceholderAPI (`%xplaytime_...%`)

- **Expansion identifier:** `xplaytime` (persists across `/papi reload`).
- **Thread safety:** All PlaceholderAPI requests read exclusively from in-memory sessions, cached leaderboards, and the non-blocking offline cache—they never block Folia region threads or run synchronous SQL queries.
- **Offline & period cache semantics:**
  - Online players' cumulative metrics (`active`, `afk`, `total`, `connected`, and `server_*` equivalents) are computed live to the second from their in-memory session.
  - Period metrics (`active_<period>`, `afk_<period>`), `network_servers`, named-server metrics (`server_<name>_*`), and offline player totals use `OfflineCache`: the first request schedules a background database read and returns an empty string `""` until it completes (`0` once loaded for a player who has never played). Cached entries refresh asynchronously after **30 seconds** while actively requested and are evicted after **10 minutes** of inactivity.
  - For online players, period metrics (`active_<period>`, `afk_<period>`) add live pending session time on top of the cached database value.
  - `is_afk` returns `false` for offline players.

### Server & Status Placeholders

| Placeholder | Returns |
|---|---|
| `%xplaytime_server_name%` | This server's configured `server-name`. Works without a player context. |
| `%xplaytime_server_display_name%` | This server's resolved display name (`server-display-name` / `server-display-names`, falling back to `server-name`). Works without a player context. |
| `%xplaytime_is_afk%` | `true` or `false`: whether the player is currently AFK on this server. |
| `%xplaytime_network_servers%` | Number of servers across the network where the player has recorded playtime. |

### Network Scope Placeholders

Unprefixed metrics default to **network** scope. Every placeholder below also accepts an explicit `network_` prefix (for example, `%xplaytime_network_active%`, `%xplaytime_network_active_week_formatted%`, `%xplaytime_network_position_month%`).

| Placeholder | Returns |
|---|---|
| `%xplaytime_active%` | Whole-network active time in seconds. |
| `%xplaytime_active_formatted%` | Whole-network active time in localized words (e.g., `1 hour, 25 minutes`). |
| `%xplaytime_afk%` | Whole-network AFK time in seconds. |
| `%xplaytime_afk_formatted%` | Whole-network AFK time in localized words. |
| `%xplaytime_total%` | Whole-network total time (active + AFK) in seconds. |
| `%xplaytime_total_formatted%` | Whole-network total time in localized words. |
| `%xplaytime_connected%` | Whole-network connected time in seconds. |
| `%xplaytime_connected_formatted%` | Whole-network connected time in localized words. |
| `%xplaytime_active_<period>%` | Whole-network active seconds in `<period>` (e.g., `active_day`, `active_week`, `active_rolling_month`). |
| `%xplaytime_active_<period>_formatted%` | Whole-network active time in `<period>` in localized words. |
| `%xplaytime_afk_<period>%` | Whole-network AFK seconds in `<period>` (e.g., `afk_day`, `afk_week`). |
| `%xplaytime_afk_<period>_formatted%` | Whole-network AFK time in `<period>` in localized words. |
| `%xplaytime_position%` | Player's all-time network leaderboard position (empty string if unranked or exempt). |
| `%xplaytime_position_<period>%` | Player's network leaderboard position for `<period>` (e.g., `position_week`, `position_rolling_day`). |

Valid `<period>` keys: `day`, `week`, `month`, `year`, `rolling_day`, `rolling_week`, `rolling_month`, `rolling_year`, `all`.

### Local Server Scope Placeholders

Prefix with `server_` to query **this server** alone (identical to network scope when `proxy.enabled: false`):

| Placeholder | Returns |
|---|---|
| `%xplaytime_server_active%`, `%xplaytime_server_active_formatted%` | Active time on this server (seconds / words). |
| `%xplaytime_server_afk%`, `%xplaytime_server_afk_formatted%` | AFK time on this server (seconds / words). |
| `%xplaytime_server_total%`, `%xplaytime_server_total_formatted%` | Total (active + AFK) time on this server (seconds / words). |
| `%xplaytime_server_connected%`, `%xplaytime_server_connected_formatted%` | Connected time on this server (seconds / words). |
| `%xplaytime_server_active_<period>%`, `%xplaytime_server_active_<period>_formatted%` | Active time on this server in `<period>` (seconds / words). |
| `%xplaytime_server_afk_<period>%`, `%xplaytime_server_afk_<period>_formatted%` | AFK time on this server in `<period>` (seconds / words). |
| `%xplaytime_server_position%`, `%xplaytime_server_position_<period>%` | Player's rank on this server's leaderboard (all-time or `<period>`). |

### Named Server Placeholders

Query a player's time on any named server in the shared database (case-insensitive match against `server-name`):

| Placeholder | Returns |
|---|---|
| `%xplaytime_server_<name>_active%`, `%xplaytime_server_<name>_active_formatted%` | Active time on `<name>` (e.g., `%xplaytime_server_survival_active_formatted%`). |
| `%xplaytime_server_<name>_afk%`, `%xplaytime_server_<name>_afk_formatted%` | AFK time on `<name>` (e.g., `%xplaytime_server_skyblock_afk%`). |
| `%xplaytime_server_<name>_total%`, `%xplaytime_server_<name>_total_formatted%` | Total (active + AFK) time on `<name>`. |
| `%xplaytime_server_<name>_connected%`, `%xplaytime_server_<name>_connected_formatted%` | Connected time on `<name>`. |

### Leaderboard Placeholders

Leaderboard placeholders work without a player context and return an empty string `""` if place `n` (1-based, up to `leaderboard.size`) is unoccupied.

| Scope | All-Time Pattern | Period Pattern |
|---|---|---|
| Network (default) | `%xplaytime_top_<n>_<field>%` | `%xplaytime_top_<period>_<n>_<field>%` |
| Network (explicit) | `%xplaytime_network_top_<n>_<field>%` | `%xplaytime_network_top_<period>_<n>_<field>%` |
| This server | `%xplaytime_server_top_<n>_<field>%` | `%xplaytime_server_top_<period>_<n>_<field>%` |

Supported `<field>` values:

| Field | Value |
|---|---|
| `name` | Player's last recorded username. |
| `time` | Active time in whole seconds. |
| `time_formatted` | Active time in localized words. |
| `position` | Competition rank number (ties share the same position, e.g., `1`, `2`, `2`, `4`). |

**Examples:**

- `%xplaytime_top_1_name%` — #1 player of all time across the network.
- `%xplaytime_top_week_3_time_formatted%` — #3 player's active time this calendar week.
- `%xplaytime_server_top_rolling_day_1_name%` — #1 player on this server in the last 24 hours.

---

## XaliMenu Catalog & Activator Placeholders

When XaliMenu is installed and `menu.enabled: true`, XaliPlaytime registers three catalogs and two activators with the following template variables:

| Component | Variables |
|---|---|
| Catalog `xaliplaytime:top` (`period`, `scope`) | `{position}`, `{name}`, `{uuid}`, `{time}`, `{seconds}` |
| Catalog `xaliplaytime:servers` | `{server}` (display name), `{server_id}` (raw key), `{active}`, `{afk}`, `{total}`, `{active_seconds}`, `{afk_seconds}`, `{total_seconds}` |
| Catalog `xaliplaytime:online` (`include-all`) | `{name}`, `{uuid}`, `{active}`, `{afk}`, `{total}`, `{is_afk}` (`yes`/`no`) |
| Activator `xaliplaytime:credited` (`min-seconds`) | `player`, `player_uuid`, `credited_seconds`, `total_seconds` |
| Activator `xaliplaytime:afk_changed` (`afk`) | `player`, `player_uuid`, `afk` (`true`/`false`) |

---

## Velocity XaliStaff Values

On Velocity with XaliStaff installed (`staff.enable: true`), `{playtime-active}`, `{playtime-afk}`, `{playtime-total}`, `{playtime-today}`, `{playtime-week}`, `{playtime-servers}`, `{playtime-server-active}`, `{playtime-server-afk}`, and `{playtime-server-total}` are registered for XaliStaff's `modules.yml`. See [Network and Plan](Network-and-Plan).

---

## Internal Message Placeholders (`language/<language>.yml`)

All templates in `language/<language>.yml` use named placeholders filled through `SafeFiller` (user-supplied strings are escaped against MiniMessage/color injection automatically). Count placeholders support `|number` and `|plural:one,many` modifiers (for example, `{joins|number} {joins|plural:time,times}`).

### `info.*` and `servers.*`

Every line in `info` (`header`, `server-title`, `network-title`, `summary`, `periods`, `position`, `details`, `afk-now`, `footer`) and `servers` (`header`, `empty`, `footer`) shares the full set of player/scope placeholders:

| Group | Placeholders |
|---|---|
| Identity & server | `{player}`, `{server}` (display name), `{server_id}` (raw key), `{servers}` (count of servers played on) |
| Active / AFK / Total | `{active}`, `{afk}`, `{total}`, `{connected}` |
| Calendar periods | `{day}`, `{week}`, `{month}`, `{year}` |
| Rolling periods | `{rolling_day}`, `{rolling_week}`, `{rolling_month}`, `{rolling_year}` |
| AFK calendar periods | `{afk_day}`, `{afk_week}`, `{afk_month}`, `{afk_year}` |
| Metadata & rank | `{position}` (empty when unranked), `{joins}`, `{first_seen}`, `{last_seen}` |
| Explicit local/network | `{server_active}`, `{server_afk}`, `{server_total}`, `{server_connected}`, `{server_position}`, `{network_active}`, `{network_afk}`, `{network_total}`, `{network_connected}`, `{network_position}` |
| Command context | `{label}` (`xaliplaytime`), `{command}` |

### `top.*` (Leaderboard & Clickable Page Buttons)

`top.header`, `top.entry`, `top.empty`, `top.yours`, and `top.footer` all share:

- **Scope & period:** `{scope}` (localized text from `top.scopes.*`), `{scope_key}` (`server` or `network`), `{period}` (localized text from `periods.*`), `{period_key}` (`day`, `week`, ..., `all`), `{server}`, `{server_id}`
- **Paging:** `{previous_page}`, `{current_page}`, `{next_page}`, `{last_page}`, `{per_page}`, `{elements}`
- **Commands:** `{label}`, `{command}` (current leaderboard command without page, e.g., `xaliplaytime top network all`)
- **Entry-only (`top.entry` and `top.yours`):** `{position}`, `{player}`, `{time}`

Because messages parse MiniMessage, you can add clickable pagination buttons using `{command}`:

```yaml
top:
  header: "&dMost active{scope}, {period} <click:run_command:'/{command} {previous_page}'>&c<<</click> &7{current_page}/{last_page} <click:run_command:'/{command} {next_page}'>&a>></click>"
```

On the first and last pages, `{previous_page}` and `{next_page}` clamp to the current page number.
