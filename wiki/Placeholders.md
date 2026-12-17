# Placeholders

Show live playtime, AFK status, and top players on scoreboards, holograms, chat hovers, and menus. XaliPlaytime provides placeholders in four places: **PlaceholderAPI** (`%xplaytime_...%`), **XaliMenu**, **Velocity XaliStaff** (`{playtime-*}`), and **language files** (`language/<language>.yml`).

## Usage Examples

### Scoreboard / TAB Sidebar

**File:** `plugins/TAB/config.yml` (excerpt)
```yaml
scoreboards:
  default:
    title: "&d&lSERVER"
    lines:
      - "&d&lPlaytime &8(%xplaytime_server_display_name%)"
      - "&7Active: &a%xplaytime_active_formatted%"
      - "&7Today: &f%xplaytime_active_day_formatted%"
      - "&7This Week: &f%xplaytime_active_week_formatted% &8(#%xplaytime_position_week%)"
      - "&7AFK Now: &e%xplaytime_is_afk%"
```

**What you see in-game:**

```text
Playtime (Survival)
Active: 1 day, 4 hours, 12 minutes
Today: 42 minutes
This Week: 6 hours, 15 minutes (#3)
AFK Now: false
```

`%xplaytime_is_afk%` always prints `true` while the player is AFK or `false` while they are active.

### Weekly Top-5 Hologram

**File:** `plugins/DecentHolograms/holograms/top-playtime.yml` (excerpt)
```yaml
lines:
  - "&d&lTop Active (This Week)"
  - "&e#1 &f%xplaytime_top_week_1_name% &7- &a%xplaytime_top_week_1_time_formatted%"
  - "&f#2 &f%xplaytime_top_week_2_name% &7- &a%xplaytime_top_week_2_time_formatted%"
  - "&6#3 &f%xplaytime_top_week_3_name% &7- &a%xplaytime_top_week_3_time_formatted%"
  - "&7#4 &f%xplaytime_top_week_4_name% &7- &a%xplaytime_top_week_4_time_formatted%"
  - "&7#5 &f%xplaytime_top_week_5_name% &7- &a%xplaytime_top_week_5_time_formatted%"
```

**What you see in-game:**

```text
Top Active (This Week)
#1 Alex - 18 hours, 40 minutes
#2 Jordan - 14 hours, 5 minutes
#3 Sam - 6 hours, 15 minutes
#4 Riley - 5 hours, 50 minutes
#5 Taylor - 4 hours, 12 minutes
```

### Chat Hover Tooltip

**File:** `plugins/XaliChat/config.yml` (excerpt)
```yaml
hover:
  - "&d%player_name%'s Playtime"
  - "&7Network Active: &a%xplaytime_active_formatted% &8(#%xplaytime_position%)"
  - "&7This Server: &f%xplaytime_server_active_formatted%"
  - "&7Servers Played: &f%xplaytime_network_servers%"
```

**What you see in-game:**

```text
Alex's Playtime
Network Active: 4 days, 2 hours, 18 minutes (#1)
This Server: 3 days, 11 hours, 5 minutes
Servers Played: 3
```

## PlaceholderAPI Reference

- **Expansion ID:** `xplaytime` (stays registered after `/papi reload`).
- **Lag-free reads:** Every placeholder reads from memory so it never freezes Paper or Folia.

### How Caching Works

- **Live online totals:** `active`, `afk`, `total`, `connected`, and `server_*` update live every second for online players.
- **Background loads for offline and period stats:** Period placeholders (`active_<period>`, `afk_<period>`), `network_servers`, named-server stats (`server_<name>_*`), and offline totals load in the background the first time they are requested.
- **First-load display:** Until that first background lookup finishes, the placeholder shows `""` (empty). Once loaded, players with no saved data show `0`.
- **Cache refresh:** Saved copies refresh every **30 seconds** while in use and clear after **10 minutes** with no reads.
- **Live period updates:** For online players, `active_<period>` and `afk_<period>` add live unsaved time on top of database totals.
- **Offline AFK:** `is_afk` returns `false` for offline players.

### Server and Status Placeholders

Use these to show the server name, how many servers a player has visited, or whether they are AFK right now.

| Placeholder | Returns |
|---|---|
| `%xplaytime_server_name%` | Configured `server-name`. Works without a player. |
| `%xplaytime_server_display_name%` | Friendly display name (falls back to `server-name`). Works without a player. |
| `%xplaytime_is_afk%` | `true` or `false` showing whether the player is currently AFK on this server. |
| `%xplaytime_network_servers%` | Number of servers where the player has saved playtime. |

### Network Scope Placeholders

Placeholders without a prefix default to **network** scope. Every placeholder below also accepts the full `network_` prefix (like `%xplaytime_network_active%`, `%xplaytime_network_active_week_formatted%`, or `%xplaytime_network_position_month%`).

| Placeholder | Returns |
|---|---|
| `%xplaytime_active%` | Whole-network active playtime in seconds. |
| `%xplaytime_active_formatted%` | Whole-network active playtime in readable words (like `1 hour, 25 minutes`). |
| `%xplaytime_afk%` | Whole-network AFK time in seconds. |
| `%xplaytime_afk_formatted%` | Whole-network AFK time in readable words. |
| `%xplaytime_total%` | Whole-network total time (active + AFK) in seconds. |
| `%xplaytime_total_formatted%` | Whole-network total time in readable words. |
| `%xplaytime_connected%` | Whole-network connected time in seconds. |
| `%xplaytime_connected_formatted%` | Whole-network connected time in readable words. |
| `%xplaytime_active_<period>%` | Whole-network active seconds in `<period>` (like `active_day`, `active_week`, `active_rolling_month`). |
| `%xplaytime_active_<period>_formatted%` | Whole-network active time in `<period>` in readable words. |
| `%xplaytime_afk_<period>%` | Whole-network AFK seconds in `<period>` (like `afk_day`, `afk_week`). |
| `%xplaytime_afk_<period>_formatted%` | Whole-network AFK time in `<period>` in readable words. |
| `%xplaytime_position%` | All-time network leaderboard rank (blank if unranked or exempt). |
| `%xplaytime_position_<period>%` | Network leaderboard rank for `<period>` (like `position_week` or `position_rolling_day`). |

Valid `<period>` keys: `day`, `week`, `month`, `year`, `rolling_day`, `rolling_week`, `rolling_month`, `rolling_year`, `all`. See [Leaderboards and Periods](Leaderboards-and-Periods#all-9-period-types).

### Local Server Scope Placeholders

Add `server_` to check **this server** alone (same as network scope when `proxy.enabled: false`):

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

Query any server in the shared database by its `server-name` (capital letters don't matter):

| Placeholder | Returns |
|---|---|
| `%xplaytime_server_<name>_active%`, `%xplaytime_server_<name>_active_formatted%` | Active time on `<name>` (like `%xplaytime_server_survival_active_formatted%`). |
| `%xplaytime_server_<name>_afk%`, `%xplaytime_server_<name>_afk_formatted%` | AFK time on `<name>` (like `%xplaytime_server_skyblock_afk%`). |
| `%xplaytime_server_<name>_total%`, `%xplaytime_server_<name>_total_formatted%` | Total (active + AFK) time on `<name>`. |
| `%xplaytime_server_<name>_connected%`, `%xplaytime_server_<name>_connected_formatted%` | Connected time on `<name>`. |

### Leaderboard Placeholders

These work without a player and return `""` if place `n` (starting at `1`, up to `leaderboard.size`) is empty.

| Scope | All-Time Pattern | Period Pattern |
|---|---|---|
| Network (default) | `%xplaytime_top_<n>_<field>%` | `%xplaytime_top_<period>_<n>_<field>%` |
| Network (with prefix) | `%xplaytime_network_top_<n>_<field>%` | `%xplaytime_network_top_<period>_<n>_<field>%` |
| This server | `%xplaytime_server_top_<n>_<field>%` | `%xplaytime_server_top_<period>_<n>_<field>%` |

Replace `<field>` with one of these four values:

| Field | Value |
|---|---|
| `name` | Player's last known username. |
| `time` | Active time in whole seconds. |
| `time_formatted` | Active time in readable words. |
| `position` | Rank number (ties share the same number, like `1`, `2`, `2`, `4`). |

Examples:

- `%xplaytime_top_1_name%` — #1 all-time player across the network.
- `%xplaytime_top_week_3_time_formatted%` — #3 player's active time this week.
- `%xplaytime_server_top_rolling_day_1_name%` — #1 player on this server in the last 24 hours.

## XaliMenu Catalog and Activator Variables

Available when [XaliMenu](https://wiki.xalitoria.com/xali-menu/) is installed and `menu.enabled: true`. A **catalog** is a dynamic list that fills menu pages, and an **activator** runs actions automatically when an event happens.

| Component | Variables |
|---|---|
| Catalog `xaliplaytime:top` (`period`, `scope`) | `{position}`, `{name}`, `{uuid}`, `{time}`, `{seconds}` |
| Catalog `xaliplaytime:servers` | `{server}` (display name), `{server_id}` (raw key), `{active}`, `{afk}`, `{total}`, `{active_seconds}`, `{afk_seconds}`, `{total_seconds}` |
| Catalog `xaliplaytime:online` (`include-all`) | `{name}`, `{uuid}`, `{active}`, `{afk}`, `{total}`, `{is_afk}` (`yes`/`no`) |
| Activator `xaliplaytime:credited` (`min-seconds`) | `player`, `player_uuid`, `credited_seconds`, `total_seconds` |
| Activator `xaliplaytime:afk_changed` (`afk`) | `player`, `player_uuid`, `afk` (`true`/`false`) |

Example XaliMenu leaderboard section showing this week's top players:

**File:** `plugins/XaliPlaytime/menus/top.conf` (excerpt)
```hocon
title = "&8Weekly Top Playtime &7({page}/{pages})"
size = 54
refresh = 30s
pages {
  catalog { type = "xaliplaytime:top", period = "week", scope = "network" }
  # `x` marks the slots where catalog items appear (pair with a matching `matrix` block in the full menu)
  layout = ["#########", "#xxxxxxx#", "#xxxxxxx#", "#xxxxxxx#", "#xxxxxxx#", "####p####"]
  cell = "x"
  item {
    material = "head:{name}"
    name = "&d#{position} &f{name}"
    lore = [
      "&7- Active: &f{time}"
    ]
    update = true
  }
}
```

## Velocity XaliStaff Placeholders

When XaliStaff is installed on Velocity (`staff.enable: true`), nine `{playtime-*}` values are available in `modules.yml`: `{playtime-active}`, `{playtime-afk}`, `{playtime-total}`, `{playtime-today}`, `{playtime-week}`, `{playtime-servers}`, `{playtime-server-active}`, `{playtime-server-afk}`, and `{playtime-server-total}`. See [Network and Plan](Network-and-Plan#xalistaff-integration-velocity).

## Internal Message Placeholders

Messages in `plugins/XaliPlaytime/language/<language>.yml` use named placeholders. Untrusted player input is escaped automatically so players cannot inject colors or click actions. Number placeholders support `|number` (adds commas) and `|plural:one,other` (for example, `{joins|number} {joins|plural:time,times}`).

### Player and Server Messages

Available in `info` (`header`, `server-title`, `network-title`, `summary`, `periods`, `position`, `details`, `afk-now`, `footer`) and `servers` (`header`, `empty`, `footer`):

| Group | Placeholders |
|---|---|
| Identity & server | `{player}`, `{server}` (display name), `{server_id}` (raw key), `{servers}` (count of servers played on) |
| Active / AFK / Total | `{active}`, `{afk}`, `{total}`, `{connected}` |
| Calendar periods | `{day}`, `{week}`, `{month}`, `{year}` |
| Rolling periods | `{rolling_day}`, `{rolling_week}`, `{rolling_month}`, `{rolling_year}` |
| AFK calendar periods | `{afk_day}`, `{afk_week}`, `{afk_month}`, `{afk_year}` |
| Metadata & rank | `{position}` (blank when unranked), `{joins}`, `{first_seen}`, `{last_seen}` |
| Local server (`server_`) | `{server_active}`, `{server_afk}`, `{server_total}`, `{server_connected}`, `{server_position}` |
| Whole network (`network_`) | `{network_active}`, `{network_afk}`, `{network_total}`, `{network_connected}`, `{network_position}` |
| Command context | `{label}` (`xaliplaytime`), `{command}` |

### Leaderboard Messages and Clickable Buttons

Available in `top.header`, `top.entry`, `top.empty`, `top.yours`, and `top.footer`:

- **Scope & period:** `{scope}` (text from `top.scopes.*`), `{scope_key}` (`server` or `network`), `{period}` (text from `periods.*`), `{period_key}` (`day`, `week`, ..., `all`), `{server}`, `{server_id}`
- **Paging:** `{previous_page}`, `{current_page}`, `{next_page}`, `{last_page}`, `{per_page}`, `{elements}`
- **Commands:** `{label}`, `{command}` (leaderboard command without page number, like `xaliplaytime top network all`)
- **Entry-only (`top.entry`, `top.yours`):** `{position}`, `{player}`, `{time}`

Clickable MiniMessage pagination example:

**File:** `plugins/XaliPlaytime/language/en-us.yml` (excerpt)
```yaml
top:
  header: "&dMost active{scope}, {period} <click:run_command:'/{command} {previous_page}'>&c<<</click> &7{current_page}/{last_page} <click:run_command:'/{command} {next_page}'>&a>></click>"
```

On the first and last pages, `{previous_page}` and `{next_page}` stay at the current page number.
