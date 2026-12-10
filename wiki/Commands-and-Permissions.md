# Commands and Permissions

All Paper commands run database operations asynchronously off Folia region threads and respect staff vanish (PremiumVanish, SuperVanish, `"vanished"` metadata, and `Player.canSee`) in tab completion and live AFK/session views.

## Common Command Examples

In-game player commands:

```text
/playtime                             # View own active, AFK, total, and period stats
/playtime info Alex                   # View another player's stats (requires xaliplaytime.others)
/playtime top                         # All-time network leaderboard
/playtime top week                    # Current calendar week leaderboard
/playtime top server rolling_month 2  # Page 2 of this server's last-30-days leaderboard
/playtime servers                     # Own per-server playtime breakdown
/playtime menu top                    # Open the XaliMenu leaderboard GUI
```

Admin commands (require `xaliplaytime.admin`):

```text
/playtime admin add Alex 1h 30m       # Add 1h 30m of active time on this server
/playtime admin remove Alex 15m       # Remove 15m of active time on this server
/playtime admin set Alex 10h          # Set active time on this server to 10h
/playtime admin export weekly-backup  # Write plugins/XaliPlaytime/exports/weekly-backup.json
/playtime admin reload                # Save online players and reload config + language files
```

Console-only Paper commands:

```console
user $ xaliplaytime admin reset Alex
user $ xaliplaytime admin import-essentials confirm
```

> [!TIP]
> `<time>` in `add`, `remove`, and `set` parses the remainder of the command line, so spaces require no quotes (e.g., `/playtime admin add Alex 1h 30m`).

## Paper Commands

**Root command:** `/xaliplaytime`  
**Aliases:** `/playtime`, `/xplaytime`, `/ptime`, `/xptime`

### Player Commands

| Command | Permission | Description |
|---|---|---|
| `/playtime` | `xaliplaytime.use` | Displays own active, AFK, and total playtime, period breakdowns (today, weekly, monthly, yearly), leaderboard rank, join count, first seen date, and AFK status. In proxy mode (`proxy.enabled: true`), displays both this server and the whole network. Opens `menu.main` when `menu.open-on-root: true` and XaliMenu is installed. |
| `/playtime help` | `xaliplaytime.use` | Shows command help (includes admin commands if the sender has `xaliplaytime.admin`). |
| `/playtime info` | `xaliplaytime.use` | Prints own playtime in chat (even when `menu.open-on-root: true`). |
| `/playtime info <player>` | `xaliplaytime.use` + `xaliplaytime.others` | Shows playtime stats for another online or offline player. |
| `/playtime servers` | `xaliplaytime.use` | Lists own active, AFK, and total time per server, followed by the network total. |
| `/playtime servers <player>` | `xaliplaytime.use` + `xaliplaytime.others` | Lists another player's per-server playtime breakdown. |
| `/playtime top [server\|network] [period] [page]` | `xaliplaytime.use` | Shows the active-time leaderboard. Defaults to `network` scope (same as local server in standalone mode), period `all`, page `1`. Accepts a page directly (`/playtime top 2`, `/playtime top server 2`) or any of the 9 [periods](Leaderboards-and-Periods#all-9-period-types). |
| `/playtime menu [top\|servers]` | `xaliplaytime.use` | Opens the configured XaliMenu GUI (`menu.main` default, or `menu.top` / `menu.servers`). Player-only. |

### Admin Commands

All admin commands require `xaliplaytime.admin`. Commands marked **Console only** reject players and command blocks regardless of permissions.

| Command | Console Only | Description |
|---|---|---|
| `/playtime admin` | No | Displays full help including admin commands. |
| `/playtime admin save` | No | Saves all online players' pending active, AFK, and connected time to the database and notifies API listeners. |
| `/playtime admin add <player> <time>` | No | Adds `<time>` (e.g., `30m`, `1h 30m`, `2d`) to `<player>`'s active time **on this server** and refreshes leaderboards. |
| `/playtime admin remove <player> <time>` | No | Removes up to `<time>` from `<player>`'s active time **on this server** (newest timeline slots first, minimum `0`). Warns if less time was available. |
| `/playtime admin set <player> <time>` | No | Sets `<player>`'s active time **on this server** to `<time>`. Online players are saved first. |
| `/playtime admin reset <player>` | **Yes** | Clears `<player>`'s active, AFK, and connected time **on this server**. Preserves other servers, joins, and profile, and writes a zero marker against vanilla re-import. |
| `/playtime admin purge-server [confirm]` | **Yes** | Without `confirm`, explains the action. With `confirm`, clears all playtime for every player **on this server**, resets online sessions, preserves other servers and joins, and writes zero markers. |
| `/playtime admin purge <player>` | No | Permanently deletes `<player>` and all playtime across **every server**. Online players restart at `0`; offline players re-import vanilla stats on next join while `import.enable: true`. |
| `/playtime admin purge-inactive <days> [confirm]` | No | Without `confirm`, counts players unseen for at least `<days>` days (`>= 1`). With `confirm`, deletes them permanently. Online players are never deleted. |
| `/playtime admin export [filename]` | No | Saves online players and atomically writes a JSON export (all players, totals, per-server breakdowns with display names) to `plugins/XaliPlaytime/exports/<filename>.json`. Defaults to `playtime-export-YYYY-MM-DD_HH-mm-ss.json` (UTC). Allowed filename characters: `A-Z`, `a-z`, `0-9`, `.`, `_`, `-` (no `..` or leading `.`). |
| `/playtime admin import-essentials [confirm]` | **Yes** | Scans offline EssentialsX (`plugins/Essentials/userdata/*.yml`) and Bukkit offline `PLAY_ONE_MINUTE` stats for players without timeline rows on this server. Dry-run without `confirm`; bulk-imports with `confirm` without overwriting existing records or inflating joins. |
| `/playtime admin menus reset [menu]` | No | Restores all shipped XaliMenu files (`playtime`, `top`, `servers`) or `[menu]`, backing up existing files as `<menu>.conf.bak`, and re-registers the folder with XaliMenu. |
| `/playtime admin reload` | No | Saves online players, reloads `config.yml` and `language/<language>.yml`, reconnects the database, updates server display names, resyncs online sessions, refreshes leaderboards, restarts Redis and webhooks, and re-registers XaliMenu. |
| `/playtime admin debug` | No | Toggles verbose debug logging until the next reload. |

## Velocity Commands

Registered only when `admin.enable: true` in `plugins/xaliplaytime/config.yml`. **Console only**.

**Root command:** `/xaliplaytimev`  
**Aliases:** `/playtimev`, `/xplaytimev`

| Command | Description |
|---|---|
| `/xaliplaytimev servers` | Lists all servers in `<prefix>timeline` with display name, player count, total active time, and total AFK time. |
| `/xaliplaytimev reset <server> <player>` | Clears `<player>`'s playtime on `<server>` (case-insensitive match) and leaves a zero marker against re-import. |
| `/xaliplaytimev purge <server> [confirm]` | Previews or clears every player's playtime on `<server>` and leaves zero markers. |
| `/xaliplaytimev merge <from> <to> [confirm]` (alias `move`) | Previews or atomically moves all `<prefix>timeline` rows from `<from>` into `<to>`, summing colliding 15-minute slots, deleting `<from>`, and preserving network totals. |

## Permissions

| Permission | Default | Description |
|---|---|---|
| `xaliplaytime.use` | Everyone (`TRUE`) | `/playtime`, `/playtime help`, `/playtime info` (self), `/playtime servers` (self), `/playtime top`, and `/playtime menu`. |
| `xaliplaytime.others` | Operators (`OP`) | `/playtime info <player>` and `/playtime servers <player>` for other players. |
| `xaliplaytime.admin` | Operators (`OP`) | `/playtime admin ...` subcommands (console-only commands still require the console). |
| `xaliplaytime.vanish.bypass` | Operators (`OP`) | Shows vanished staff in tab completion, live AFK/session stats, and XaliMenu `xaliplaytime:online` catalogs. |
| `xaliplaytime.leaderboard.exempt` | Nobody (`FALSE`) | Excludes the player from all leaderboards (commands, XaliMenu, placeholders, API, incoming webhooks, Plan top tables). Operators do not inherit this by default, but wildcards (`*`, `xaliplaytime.*`) match it unless negated. |

## Quick LuckPerms Setup

Players receive `xaliplaytime.use` by default. Common LuckPerms assignments:

```console
# Optional: allow regular players to inspect other players' playtime
user $ lp group default permission set xaliplaytime.others true

# Staff: inspect others, see vanished staff, stay off leaderboards
user $ lp group staff permission set xaliplaytime.others true
user $ lp group staff permission set xaliplaytime.vanish.bypass true
user $ lp group staff permission set xaliplaytime.leaderboard.exempt true

# Admins: grant admin commands
user $ lp group admin permission set xaliplaytime.admin true

# If admins have "*" but should remain on leaderboards, negate exempt:
user $ lp group admin permission set xaliplaytime.leaderboard.exempt false
```

> [!NOTE]
> Set `xaliplaytime.leaderboard.exempt` globally or per-server without a `world` context. LuckPerms cannot evaluate `world` contexts for offline players.
