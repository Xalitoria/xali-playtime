# Commands and Permissions

All Paper commands run database lookups in the background so they never freeze the server. They also hide vanished staff (PremiumVanish, SuperVanish, and standard vanish checks) from tab completion and live AFK or session views.

## Common Examples

Player commands:

```text
/playtime                             # Check your own playtime and rank
/playtime info Alex                   # Check another player's playtime
/playtime top                         # All-time network leaderboard
/playtime top week                    # This week's leaderboard
/playtime top server rolling_month 2  # Page 2 of this server's last-30-days board
/playtime servers                     # Your playtime on each server
/playtime menu top                    # Open the XaliMenu leaderboard GUI
```

**What you see in-game for `/playtime servers`:**

```text
XALIPLAYTIME > Alex - Servers
Survival:
- Active: 3 days, 11 hours, 5 minutes
- AFK: 4 hours, 10 minutes
- Total: 3 days, 15 hours, 15 minutes
Skyblock:
- Active: 15 hours, 13 minutes
- AFK: 52 minutes
- Total: 16 hours, 5 minutes
Network:
- Active: 4 days, 2 hours, 18 minutes
- AFK: 5 hours, 2 minutes
- Total: 4 days, 7 hours, 20 minutes
```

Admin commands (require `xaliplaytime.admin`):

```text
/playtime admin add Alex 1h 30m       # Add 1h 30m of active time on this server
/playtime admin remove Alex 15m       # Remove 15m of active time on this server
/playtime admin set Alex 10h          # Set active time on this server to 10h
/playtime admin export weekly-backup  # Save plugins/XaliPlaytime/exports/weekly-backup.json
/playtime admin reload                # Save online players and reload configs
```

Console-only Paper commands:

```text
xaliplaytime admin reset Alex
xaliplaytime admin import-essentials confirm
```

> [!TIP]
> You do not need quotes around multi-part durations in `add`, `remove`, or `set`. Write `/playtime admin add Alex 1h 30m` directly.

## Paper Commands

**Root command:** `/xaliplaytime`  
**Aliases:** `/playtime`, `/xplaytime`, `/ptime`, `/xptime`

### Player Commands

| Command | Permission | Description |
|---|---|---|
| `/playtime` | `xaliplaytime.use` | Shows your active, AFK, and total playtime, today/week/month/year stats, leaderboard rank, join count, first-seen date, and AFK status. In proxy mode, shows both this server and the whole network. Opens `menu.main` if `menu.open-on-root: true` and XaliMenu is installed. |
| `/playtime help` | `xaliplaytime.use` | Lists available commands (also shows admin commands if you have `xaliplaytime.admin`). |
| `/playtime info` | `xaliplaytime.use` | Prints your own playtime in chat even when `menu.open-on-root: true`. |
| `/playtime info <player>` | `xaliplaytime.use` + `xaliplaytime.others` | Shows playtime stats for another online or offline player. |
| `/playtime servers` | `xaliplaytime.use` | Lists your active, AFK, and total playtime per server, plus the network total. |
| `/playtime servers <player>` | `xaliplaytime.use` + `xaliplaytime.others` | Lists another player's per-server playtime breakdown. |
| `/playtime top [server\|network] [period] [page]` | `xaliplaytime.use` | Shows the active-time leaderboard. Defaults to `network` scope, `all` period, and page `1`. Accepts a page directly (`/playtime top 2`, `/playtime top server 2`) or any of the 9 [periods](Leaderboards-and-Periods#all-9-period-types). Unknown period names silently fall back to `all`. |
| `/playtime menu [top\|servers]` | `xaliplaytime.use` | Opens the configured XaliMenu screen (`menu.main` by default, or `menu.top` / `menu.servers`). Players only. |

### Admin Commands

All admin commands require `xaliplaytime.admin`. Commands marked **Console only** can only run from the server console, never by players or command blocks.

| Command | Console Only | Description |
|---|---|---|
| `/playtime admin` | No | Shows the full help list including admin commands. |
| `/playtime admin save` | No | Saves every online player's unsaved active, AFK, and connected time to the database right away. |
| `/playtime admin add <player> <time>` | No | Adds `<time>` (such as `30m`, `1h 30m`, or `2d`) to `<player>`'s active time **on this server** and refreshes leaderboards. |
| `/playtime admin remove <player> <time>` | No | Subtracts up to `<time>` from `<player>`'s active time **on this server** (newest time first, down to `0`). Warns if they had less time than requested. |
| `/playtime admin set <player> <time>` | No | Sets `<player>`'s active time **on this server** to `<time>`. Requires `<time>` to be greater than `0s` — use `reset` to clear a player's time to zero. |
| `/playtime admin reset <player>` | **Yes** | Clears `<player>`'s active, AFK, and connected time **on this server**. Keeps their other servers, join count, and profile, and prevents vanilla playtime re-import. |
| `/playtime admin purge-server [confirm]` | **Yes** | Without `confirm`, explains what will be cleared. With `confirm`, clears all playtime for every player **on this server**, resets live sessions, keeps other servers and joins, and blocks vanilla re-import. |
| `/playtime admin purge <player>` | No | Permanently deletes `<player>` and all their playtime across **every server**. Online players restart at `0`; offline players can re-import vanilla playtime on next join if `import.enable: true`. |
| `/playtime admin purge-inactive <days> [confirm]` | No | Without `confirm`, counts players not seen for at least `<days>` days (`>= 1`). With `confirm`, permanently deletes them. Online players are never deleted. |
| `/playtime admin export [filename]` | No | Saves online players and writes a full JSON backup to `plugins/XaliPlaytime/exports/<filename>.json`. Defaults to `playtime-export-YYYY-MM-DD_HH-mm-ss.json` (UTC). Filenames allow letters, numbers, `.`, `_`, and `-` (no `..` or leading `.`). |
| `/playtime admin import-essentials [confirm]` | **Yes** | Scans offline EssentialsX (`plugins/Essentials/userdata/*.yml`) and Minecraft playtime stats for players not yet recorded on this server. Previews without `confirm`; imports with `confirm` without overwriting existing records. |
| `/playtime admin menus reset [menu]` | No | Restores all default XaliMenu files (`playtime`, `top`, `servers`) or one `[menu]`, backs up existing files as `<menu>.conf.bak`, and refreshes XaliMenu. |
| `/playtime admin reload` | No | Saves online players, reloads `config.yml` and language files, reconnects the database, updates server display names, refreshes leaderboards, restarts Redis and webhooks, and reloads XaliMenu folders. |
| `/playtime admin debug` | No | Toggles detailed debug logging until the next reload. |

## Velocity Commands

Only active when `admin.enable: true` in `plugins/xaliplaytime/config.yml`. **Console only.**

**Root command:** `/xaliplaytimev`  
**Aliases:** `/playtimev`, `/xplaytimev`

| Command | Description |
|---|---|
| `/xaliplaytimev servers` | Lists all servers in the database with display name, player count, total active time, and total AFK time. |
| `/xaliplaytimev reset <server> <player>` | Clears `<player>`'s playtime on `<server>` (case-insensitive) and blocks vanilla re-import. |
| `/xaliplaytimev purge <server> [confirm]` | Previews or clears every player's playtime on `<server>` and blocks vanilla re-import. |
| `/xaliplaytimev merge <from> <to> [confirm]` (alias `move`) | Previews or merges all playtime from `<from>` into `<to>`, deletes `<from>`, and keeps network totals unchanged. |

## Permissions

| Permission | Default | Description |
|---|---|---|
| `xaliplaytime.use` | `true` | `/playtime`, `/playtime help`, `/playtime info` (self), `/playtime servers` (self), `/playtime top`, and `/playtime menu`. |
| `xaliplaytime.others` | `op` | Check other players with `/playtime info <player>` and `/playtime servers <player>`. |
| `xaliplaytime.admin` | `op` | All `/playtime admin ...` subcommands (console-only commands still require the console). |
| `xaliplaytime.vanish.bypass` | `op` | See vanished staff in tab completion, live AFK/session views, and the XaliMenu online-players list. |
| `xaliplaytime.leaderboard.exempt` | `false` | Hides the player from all leaderboards (commands, XaliMenu, placeholders, API, webhooks, and Plan top tables). Operators do not inherit this by default, but wildcards (`*`, `xaliplaytime.*`) grant it unless negated. |

## Quick LuckPerms Setup

Players already have `xaliplaytime.use` by default. Common LuckPerms commands:

```text
# Optional: let normal players check other players' playtime
/lp group default permission set xaliplaytime.others true

# Staff: inspect others, see vanished staff, stay off leaderboards
/lp group staff permission set xaliplaytime.others true
/lp group staff permission set xaliplaytime.vanish.bypass true
/lp group staff permission set xaliplaytime.leaderboard.exempt true

# Admins: allow admin commands
/lp group admin permission set xaliplaytime.admin true

# If admins have "*" but should still appear on leaderboards, negate exempt:
/lp group admin permission set xaliplaytime.leaderboard.exempt false
```

> [!NOTE]
> Set `xaliplaytime.leaderboard.exempt` globally or per-server without a `world` context. LuckPerms cannot evaluate `world` contexts for offline players.
