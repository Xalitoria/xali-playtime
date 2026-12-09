# Commands and Permissions

All Paper commands run database operations asynchronously off Folia region threads and respect staff vanish (via PremiumVanish, SuperVanish, `"vanished"` metadata, and `Player.canSee`) in tab completion and live AFK/session views.

## Paper Commands

**Root command:** `/xaliplaytime`  
**Aliases:** `/playtime`, `/xplaytime`, `/ptime`, `/xptime`

### Player Commands

| Command | Permission | Description |
|---|---|---|
| `/playtime` | `xaliplaytime.use` | Shows your active, AFK, and total playtime, calendar period breakdowns (today, weekly, monthly, yearly), leaderboard position, join count, first seen date, and current AFK status. In proxy mode (`proxy.enabled: true`), displays both this server and the whole network. If `menu.open-on-root: true` and XaliMenu is installed, opens `menu.main` instead. |
| `/playtime help` | `xaliplaytime.use` | Displays command help (appends admin commands if the sender has `xaliplaytime.admin`). |
| `/playtime info` | `xaliplaytime.use` | Shows your own playtime (same as `/playtime`, always printed in chat even when `menu.open-on-root: true`). |
| `/playtime info <player>` | `xaliplaytime.use` + `xaliplaytime.others` | Displays playtime stats for another online or offline player. |
| `/playtime servers` | `xaliplaytime.use` | Lists your active, AFK, and total time broken down by server across the network, followed by your network total. |
| `/playtime servers <player>` | `xaliplaytime.use` + `xaliplaytime.others` | Lists another player's per-server playtime breakdown. |
| `/playtime top [server\|network] [period] [page]` | `xaliplaytime.use` | Displays the active-time leaderboard. Defaults to `network` scope (identical to local server in standalone mode), period `all`, page `1`. Accepts a page number directly (e.g., `/playtime top 2` or `/playtime top server 2`) or any of the 9 [periods](Leaderboards-and-Periods) (`day`, `week`, `month`, `year`, `rolling_day`, `rolling_week`, `rolling_month`, `rolling_year`, `all`). |
| `/playtime menu [top\|servers]` | `xaliplaytime.use` | Opens the configured XaliMenu GUI (`menu.main` by default, or `menu.top` / `menu.servers`). Player-only. |

### Admin Commands

All admin commands require `xaliplaytime.admin`. Commands marked **Console only** reject in-game players and command blocks regardless of permissions.

| Command | Console Only | Description |
|---|---|---|
| `/playtime admin` | No | Displays the full help menu including admin commands. |
| `/playtime admin save` | No | Immediately saves all online players' pending active, AFK, and connected time to the database and triggers API listeners. |
| `/playtime admin add <player> <time>` | No | Adds `<time>` (e.g., `30m`, `1h 30m`, `2d`) to `<player>`'s active time **on this server** and refreshes leaderboards. |
| `/playtime admin remove <player> <time>` | No | Removes up to `<time>` from `<player>`'s active time **on this server** (deducting from newest timeline slots first, never below `0`). Warns if less time was available than requested. |
| `/playtime admin set <player> <time>` | No | Sets `<player>`'s active time **on this server** to exactly `<time>` (adjusting by the difference). Online players are saved first. |
| `/playtime admin reset <player>` | **Yes** | Clears all active, AFK, and connected time of `<player>` **on this server**. Preserves their time on other servers, joins, and profile, and leaves a zero marker so vanilla stats are not re-imported. |
| `/playtime admin purge-server [confirm]` | **Yes** | Without `confirm`, explains the action. With `confirm`, clears all playtime for every player **on this server**, saves and resets online sessions, preserves other servers' data and joins, and leaves zero markers against re-import. |
| `/playtime admin purge <player>` | No | Permanently deletes `<player>` and all of their playtime across **every server** from the database. If online, they start fresh from `0`; if offline, vanilla stats will re-import if they join again while `import.enable: true`. |
| `/playtime admin purge-inactive <days> [confirm]` | No | Without `confirm`, reports how many players have not been seen for at least `<days>` days (`>= 1`). With `confirm`, permanently deletes those players from the database. Online players are never deleted. |
| `/playtime admin export [filename]` | No | Saves online players and writes a pretty-printed JSON export (all players, totals, and per-server breakdowns with display names) atomically to `plugins/XaliPlaytime/exports/<filename>.json`. Defaults to `playtime-export-YYYY-MM-DD_HH-mm-ss.json` (UTC). Allowed filename characters: `A-Z`, `a-z`, `0-9`, `.`, `_`, `-` (no `..` or leading `.`). |
| `/playtime admin import-essentials [confirm]` | **Yes** | Scans offline EssentialsX (`plugins/Essentials/userdata/*.yml`) and Bukkit offline players (`PLAY_ONE_MINUTE` statistic) for players missing timeline rows on this server. Without `confirm`, prints a dry-run count and total time; with `confirm`, bulk-imports without overwriting existing server records or inflating join counts. |
| `/playtime admin menus reset [menu]` | No | Restores all shipped XaliMenu files (`playtime`, `top`, `servers`) or a specific `[menu]`, backing up any modified admin file as `<menu>.conf.bak`, and re-registers the folder with XaliMenu. |
| `/playtime admin reload` | No | Saves online players, reloads `config.yml` and `language/<language>.yml`, reconnects the database, syncs server display names, resyncs online sessions, refreshes leaderboards, restarts Redis and webhooks, and re-registers XaliMenu. |
| `/playtime admin debug` | No | Toggles verbose debug logging on or off until the next reload. |

> [!TIP]
> `<time>` in `add`, `remove`, and `set` is parsed as the rest of the command line, so multi-part durations with spaces such as `/playtime admin add Alex 1h 30m` work without quotes.

---

## Velocity Commands

Registered only when `admin.enable: true` in `plugins/xaliplaytime/config.yml`. **Console only** — players cannot see or execute these commands.

**Root command:** `/xaliplaytimev`  
**Aliases:** `/playtimev`, `/xplaytimev`

| Command | Description |
|---|---|
| `/xaliplaytimev servers` | Lists every server in `<prefix>timeline` with its display name, player count, total active time, and total AFK time. |
| `/xaliplaytimev reset <server> <player>` | Clears `<player>`'s playtime on `<server>` (case-insensitive match against known DB server names) and leaves a zero marker against re-import. |
| `/xaliplaytimev purge <server> [confirm]` | Previews or clears every player's playtime on `<server>` and leaves zero markers. |
| `/xaliplaytimev merge <from> <to> [confirm]` (alias `move`) | Previews or atomically moves/merges all `<prefix>timeline` rows from `<from>` into `<to>`, summing colliding 15-minute slots, removing `<from>`, and preserving whole-network totals. |

---

## Permissions

| Permission | Default | Description |
|---|---|---|
| `xaliplaytime.use` | Everyone (`TRUE`) | Allows `/playtime`, `/playtime help`, `/playtime info` (self), `/playtime servers` (self), `/playtime top`, and `/playtime menu`. |
| `xaliplaytime.others` | Operators (`OP`) | Allows `/playtime info <player>` and `/playtime servers <player>` for other players. |
| `xaliplaytime.admin` | Operators (`OP`) | Allows `/playtime admin ...` subcommands (console-only subcommands still require the console). |
| `xaliplaytime.vanish.bypass` | Operators (`OP`) | Allows seeing vanished staff members in tab completion, live AFK/session stats, and XaliMenu `xaliplaytime:online` catalogs. |
| `xaliplaytime.leaderboard.exempt` | Nobody (`FALSE`) | Excludes the player from all leaderboards (commands, XaliMenu, placeholders, API, incoming webhooks, and Plan top tables). Operators do **not** inherit this by default, but wildcards like `*` or `xaliplaytime.*` include it unless negated. |
