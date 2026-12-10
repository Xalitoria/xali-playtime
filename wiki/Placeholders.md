# Placeholders

XaliPlaytime provides placeholders across four interfaces: **PlaceholderAPI** (`%xplaytime_...%`), **XaliMenu catalogs and activators**, **Velocity XaliStaff** (`{playtime-*}`), and **language files** (`language/<language>.yml`).

## Usage Examples

### Scoreboard / TAB Sidebar

**Example scoreboard lines (e.g., TAB `config.yml`)**
```yaml
lines:
  - "&d&lPlaytime &8(%xplaytime_server_display_name%)"
  - "&7Active: &a%xplaytime_active_formatted%"
  - "&7Today: &f%xplaytime_active_day_formatted%"
  - "&7This Week: &f%xplaytime_active_week_formatted% &8(#%xplaytime_position_week%)"
  - "&7AFK: &e%xplaytime_is_afk%"
```

Rendered output:

```text
Playtime (Survival)
Active: 1 day, 4 hours, 12 minutes
Today: 42 minutes
This Week: 6 hours, 15 minutes (#3)
AFK: false
```

### Weekly Top-5 Hologram

**Example hologram lines (e.g., DecentHolograms / FancyHolograms)**
```yaml
lines:
  - "&d&lTop Active (This Week)"
  - "&e#1 &f%xplaytime_top_week_1_name% &7- &a%xplaytime_top_week_1_time_formatted%"
  - "&f#2 &f%xplaytime_top_week_2_name% &7- &a%xplaytime_top_week_2_time_formatted%"
  - "&6#3 &f%xplaytime_top_week_3_name% &7- &a%xplaytime_top_week_3_time_formatted%"
  - "&7#4 &f%xplaytime_top_week_4_name% &7- &a%xplaytime_top_week_4_time_formatted%"
  - "&7#5 &f%xplaytime_top_week_5_name% &7- &a%xplaytime_top_week_5_time_formatted%"
```

Rendered output:

```text
Top Active (This Week)
#1 Alex - 18 hours, 40 minutes
#2 Jordan - 14 hours, 5 minutes
#3 Sam - 6 hours, 15 minutes
#4 Riley - 5 hours, 50 minutes
#5 Taylor - 4 hours, 12 minutes
```

### Chat Hover Tooltip

**Example chat hover lines**
```yaml
hover:
  - "&d%player_name%'s Playtime"
  - "&7Network Active: &a%xplaytime_active_formatted% &8(#%xplaytime_position%)"
  - "&7This Server: &f%xplaytime_server_active_formatted%"
  - "&7Servers Played: &f%xplaytime_network_servers%"
```

Rendered output:

```text
Alex's Playtime
Network Active: 4 days, 2 hours, 18 minutes (#1)
This Server: 3 days, 11 hours, 5 minutes
Servers Played: 3
```

## PlaceholderAPI Reference

- **Expansion identifier:** `xplaytime` (persists across `/papi reload`).
- **Thread safety:** Reads strictly from in-memory sessions, cached leaderboards, and the non-blocking offline cache—never runs blocking SQL on Folia region threads.

### Caching Behavior

- **Live online totals:** `active`, `afk`, `total`, `connected`, and `server_*` equivalents compute live to the second from online sessions.
- **Offline and period cache (`OfflineCache`):** Period metrics (`active_<period>`, `afk_<period>`), `network_servers`, named-server metrics (`server_<name>_*`), and offline totals schedule a background query on first request and return `""` until ready (`0` once loaded for players with no record). Cached entries refresh asynchronously after **30 seconds** while active and evict after **10 minutes** of inactivity.
- **Live period addition:** Online players' `active_<period>` and `afk_<period>` include live unsaved session time on top of cached database totals.
- **Offline AFK:** `is_afk` returns `false` for offline players.

### Server and Status Placeholders

| Placeholder | Returns |
|---|---|
| `%xplaytime_server_name%` | Configured `server-name`. Works without a player context. |
| `%xplaytime_server_display_name%` | Resolved display name (`server-display-name` / `server-display-names`, falling back to `server-name`). Works without a player context. |
| `%xplaytime_is_afk%` | `true` or `false`: whether the player is currently AFK on this server. |
| `%xplaytime_network_servers%` | Count of servers where the player has recorded playtime. |

### Network Scope Placeholders

Unprefixed placeholders default to **network** scope. Every entry below also accepts an explicit `network_` prefix (e.g., `%xplaytime_network_active%`, `%xplaytime_network_active_week_formatted%`, `%xplaytime_network_position_month%`).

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
| `%xplaytime_position%` | All-time network leaderboard position (empty string if unranked or exempt). |
| `%xplaytime_position_<period>%` | Network leaderboard position for `<period>` (e.g., `position_week`, `position_rolling_day`). |

Valid `<period>` keys: `day`, `week`, `month`, `year`, `rolling_day`, `rolling_week`, `rolling_month`, `rolling_year`, `all`. See [Leaderboards and Periods](Leaderboards-and-Periods#all-9-period-types).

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
| `%xplaytime_server_position%`, `%xplaytime_server_position_<period>%` | Rank on this server's leaderboard (all-time or `<period>`). |

### Named Server Placeholders

Query any named server in the shared database (case-insensitive match against `server-name`):

| Placeholder | Returns |
|---|---|
| `%xplaytime_server_<name>_active%`, `%xplaytime_server_<name>_active_formatted%` | Active time on `<name>` (e.g., `%xplaytime_server_survival_active_formatted%`). |
| `%xplaytime_server_<name>_afk%`, `%xplaytime_server_<name>_afk_formatted%` | AFK time on `<name>` (e.g., `%xplaytime_server_skyblock_afk%`). |
| `%xplaytime_server_<name>_total%`, `%xplaytime_server_<name>_total_formatted%` | Total (active + AFK) time on `<name>`. |
| `%xplaytime_server_<name>_connected%`, `%xplaytime_server_<name>_connected_formatted%` | Connected time on `<name>`. |

### Leaderboard Placeholders

Work without a player context and return `""` if place `n` (1-based, up to `leaderboard.size`) is unoccupied.

| Scope | All-Time Pattern | Period Pattern |
|---|---|---|
| Network (default) | `%xplaytime_top_<n>_<field>%` | `%xplaytime_top_<period>_<n>_<field>%` |
| Network (explicit) | `%xplaytime_network_top_<n>_<field>%` | `%xplaytime_network_top_<period>_<n>_<field>%` |
| This server | `%xplaytime_server_top_<n>_<field>%` | `%xplaytime_server_top_<period>_<n>_<field>%` |

Fields:

| Field | Value |
|---|---|
| `name` | Player's last recorded username. |
| `time` | Active time in whole seconds. |
| `time_formatted` | Active time in localized words. |
| `position` | Competition rank number (ties share a position, e.g., `1`, `2`, `2`, `4`). |

Examples:

- `%xplaytime_top_1_name%` — #1 all-time player across the network.
- `%xplaytime_top_week_3_time_formatted%` — #3 player's active time this calendar week.
- `%xplaytime_server_top_rolling_day_1_name%` — #1 player on this server in the last 24 hours.

## XaliMenu Catalog and Activator Variables

Registered when XaliMenu is installed and `menu.enabled: true`:

| Component | Variables |
|---|---|
| Catalog `xaliplaytime:top` (`period`, `scope`) | `{position}`, `{name}`, `{uuid}`, `{time}`, `{seconds}` |
| Catalog `xaliplaytime:servers` | `{server}` (display name), `{server_id}` (raw key), `{active}`, `{afk}`, `{total}`, `{active_seconds}`, `{afk_seconds}`, `{total_seconds}` |
| Catalog `xaliplaytime:online` (`include-all`) | `{name}`, `{uuid}`, `{active}`, `{afk}`, `{total}`, `{is_afk}` (`yes`/`no`) |
| Activator `xaliplaytime:credited` (`min-seconds`) | `player`, `player_uuid`, `credited_seconds`, `total_seconds` |
| Activator `xaliplaytime:afk_changed` (`afk`) | `player`, `player_uuid`, `afk` (`true`/`false`) |

## Velocity XaliStaff Placeholders

When XaliStaff is installed on Velocity (`staff.enable: true`), `{playtime-active}`, `{playtime-afk}`, `{playtime-total}`, `{playtime-today}`, `{playtime-week}`, `{playtime-servers}`, `{playtime-server-active}`, `{playtime-server-afk}`, and `{playtime-server-total}` are available in `modules.yml`. See [Network and Plan](Network-and-Plan#xalistaff-integration-velocity).

## Internal Message Placeholders

Templates in `plugins/XaliPlaytime/language/<language>.yml` use named placeholders filled through `SafeFiller` (user-controlled strings are escaped against MiniMessage/color injection). Count placeholders support `|number` and `|plural:one,many` (e.g., `{joins|number} {joins|plural:time,times}`).

### Player and Server Messages

Available in `info` (`header`, `server-title`, `network-title`, `summary`, `periods`, `position`, `details`, `afk-now`, `footer`) and `servers` (`header`, `empty`, `footer`):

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

### Leaderboard Messages and Clickable Buttons

Available in `top.header`, `top.entry`, `top.empty`, `top.yours`, and `top.footer`:

- **Scope & period:** `{scope}` (localized text from `top.scopes.*`), `{scope_key}` (`server` or `network`), `{period}` (localized text from `periods.*`), `{period_key}` (`day`, `week`, ..., `all`), `{server}`, `{server_id}`
- **Paging:** `{previous_page}`, `{current_page}`, `{next_page}`, `{last_page}`, `{per_page}`, `{elements}`
- **Commands:** `{label}`, `{command}` (leaderboard command without page number, e.g., `xaliplaytime top network all`)
- **Entry-only (`top.entry`, `top.yours`):** `{position}`, `{player}`, `{time}`

Clickable MiniMessage pagination example:

**`plugins/XaliPlaytime/language/en-us.yml` (excerpt)**
```yaml
top:
  header: "&dMost active{scope}, {period} <click:run_command:'/{command} {previous_page}'>&c<<</click> &7{current_page}/{last_page} <click:run_command:'/{command} {next_page}'>&a>></click>"
```

On the first and last pages, `{previous_page}` and `{next_page}` clamp to the current page number.
