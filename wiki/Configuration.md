# Configuration

XaliPlaytime writes YAML files with defaults on first launch and **never overwrites an existing file**. Your comments and formatting stay intact across upgrades; any newly added setting uses its built-in default until you add it manually (or rename the file and reload to inspect a fresh copy).

Durations use human-readable units (`d`, `h`, `m`, `s`) and combinations such as `30s`, `5m`, `2h`, or `1h 30m`. Invalid or out-of-range settings prevent the plugin from loading or reloading and report the offending key.

## Files

| File | Platform | Purpose |
|---|---|---|
| `plugins/XaliPlaytime/config.yml` | Paper / Folia | Main plugin settings, tracking rules, leaderboards, menus, Plan, database, Redis, and webhooks. |
| `plugins/XaliPlaytime/language/<language>.yml` | Paper / Folia | All player and admin messages plus duration unit words (`en-us.yml` by default). |
| `plugins/XaliPlaytime/menus/*.conf` | Paper / Folia | Shipped XaliMenu definitions (`playtime.conf`, `top.conf`, `servers.conf`), written when missing. |
| `plugins/XaliPlaytime/exports/*.json` | Paper / Folia | JSON exports produced by `/xaliplaytime admin export [filename]`. |
| `plugins/XaliPlaytime/xaliplaytime.db` | Paper / Folia | SQLite database file (when `database.type: sqlite`). |
| `plugins/xaliplaytime/config.yml` | Velocity | Proxy database connection, timezone, Plan, XaliStaff, Redis, and `/xaliplaytimev` toggles. |

---

## Paper `config.yml`

### Core & Multi-Server Settings

| Key | Default | Restart Required | Description |
|---|---|---|---|
| `debug` | `false` | No | Enables verbose logging. Toggle live with `/playtime admin debug`. |
| `language` | `en-us` | No | Language file loaded from `plugins/XaliPlaytime/language/<language>.yml`. |
| `server-name` | `server` | **Yes** | Storage key (1–64 chars) under which this server records time in `<prefix>timeline`. Must be unique per server sharing a database (matching `velocity.toml` is recommended). |
| `server-display-name` | `""` | No | Friendly display name (up to 128 chars) shown in `/playtime`, `/playtime servers`, `/playtime top server`, XaliMenu, and Plan. Published to the shared `<prefix>server` table; empty falls back to `server-name`. |
| `server-display-names` | `{}` | No | Local `server-name: "Display Name"` overrides (case-insensitive, keys 1–64 chars, values up to 128 chars). Takes precedence over the shared `<prefix>server` table; useful for retired servers or custom formatting. |
| `proxy.enabled` | `false` | No | Set to `true` on servers sharing a MariaDB/MySQL database in a proxy network. Tracks local active/AFK time separately under `server-name` while displaying both local and whole-network stats, leaderboards, placeholders, and API data. When `false` (standalone), this server is the entire network. |

### AFK Detection & Anti-AFK-Machine Rules (`counting`)

| Key | Default | Bounds | Description |
|---|---|---|---|
| `counting.afk-threshold` | `30s` | `> 0s` | Duration without any activity after which a player is marked AFK and stops earning active time. |
| `counting.check-interval` | `5s` | `>= 250ms` and `<= afk-threshold` | How often each online player's region-thread task samples position, view angle, vanish, and exempt status. |
| `counting.save-interval` | `1m` | `> 0s` | How often committed active, AFK, and connected deltas are batch-saved to the database and sent to `PlaytimeListener`s. |
| `counting.machines.enabled` | `true` | `true` / `false` | Evaluates play in windows to reject AFK machines. When `false`, active time credits immediately as it passes. |
| `counting.machines.window` | `2m` | Duration | Length of each evaluation window. Time earned in a failing window is converted to AFK time. |
| `counting.machines.radius` | `6` | `>= 1` | Horizontal span (blocks along X or Z) within which a player is considered confined/standing still for the window. |
| `counting.machines.min-variety` | `2` | `1`–`7` | Minimum distinct activity kinds required for a window to pass. |

#### How Activity Detection Works

XaliPlaytime listens to seven activity kinds (`Activity`) without hooking `PlayerMoveEvent`:

| Kind | Triggered By | Deliberate? |
|---|---|---|
| `INPUT` | Movement keys, jump, sneak, sprint (`PlayerInputEvent`), or hotbar slot change (`PlayerItemHeldEvent`). | No |
| `LOOK` | Turning yaw or pitch by more than 1° between samples (ignored while riding a vehicle). | No |
| `CHAT` | Sending a chat message (`AsyncChatEvent`). | **Yes** |
| `COMMAND` | Running a command (`PlayerCommandPreprocessEvent`). | **Yes** |
| `BLOCK` | Breaking or placing a block (`BlockBreakEvent`, `BlockPlaceEvent`). | **Yes** |
| `INTERACT` | Clicking/using blocks or entities, or attacking (`PlayerInteractEvent` excluding physical pressure plates, `PlayerInteractEntityEvent`, `EntityDamageByEntityEvent`). | **Yes** |
| `INVENTORY` | Clicking in an inventory or dropping an item (`InventoryClickEvent`, `PlayerDropItemEvent`). | **Yes** |

Events canceled by another plugin (such as breaking a protected block) are ignored (`ignoreCancelled = true`). A machine window passes only when:

1. At least `counting.machines.min-variety` distinct kinds occurred during the window, **and**
2. If the player stayed within `counting.machines.radius` blocks horizontally for the whole window, at least one of those kinds was **deliberate** (`CHAT`, `COMMAND`, `BLOCK`, `INTERACT`, or `INVENTORY`).

### Leaderboard Settings (`leaderboard`)

| Key | Default | Bounds | Description |
|---|---|---|---|
| `leaderboard.refresh` | `5m` | `> 0s` | Interval between database refreshes for `/playtime top`, placeholders, and `XaliPlaytimeApi.top(...)`. Calendar boards also refresh automatically at midnight. |
| `leaderboard.per-page` | `10` | `>= 1` | Entries displayed per page in `/playtime top`. |
| `leaderboard.size` | `100` | `>= 1` | Maximum ranked entries cached in memory per period and scope. |
| `leaderboard.time-zone` | `""` | Valid IANA zone ID or empty | Time zone for calendar periods (e.g., `America/New_York`, `Europe/Paris`). Empty uses the server JVM's system time zone. |
| `leaderboard.week-starts-on` | `monday` | Day of week | First day of the calendar week (`monday`, `sunday`, `saturday`, etc.). `monday` matches ISO 8601. |

### XaliMenu Integration (`menu`)

| Key | Default | Description |
|---|---|---|
| `menu.enabled` | `true` | Enables XaliMenu integration when XaliMenu is installed. |
| `menu.main` | `xaliplaytime:playtime` | Menu ID or name opened by `/playtime menu` (and `/playtime` when `open-on-root: true`). |
| `menu.top` | `xaliplaytime:top` | Menu ID or name opened by `/playtime menu top`. |
| `menu.servers` | `xaliplaytime:servers` | Menu ID or name opened by `/playtime menu servers`. |
| `menu.open-on-root` | `false` | When `true` and XaliMenu is installed, `/playtime` with no arguments opens `menu.main` instead of sending chat output. |
| `menu.write-menus` | `true` | Writes missing default `.conf` files to `plugins/XaliPlaytime/menus/`. Existing files are never overwritten unless you run `/playtime admin menus reset`. |

### Vanilla / EssentialsX Import (`import`)

| Key | Default | Description |
|---|---|---|
| `import.enable` | `true` | On a player's first join on this server (when they have no `<prefix>timeline` rows for this `server-name`), imports their vanilla `PLAY_ONE_MINUTE` statistic once as active time timestamped at `firstPlayed`. |

Because Minecraft does not track AFK time, imported time counts as active time. A server that already has any timeline row for that player—including a zero-value marker left by `/playtime admin reset` or `purge-server`—will not import again. Purging a player completely (`/playtime admin purge <player>`) allows re-import on next join.

### Plan Integration (`plan`)

| Key | Default | Restart Required | Description |
|---|---|---|---|
| `plan.enable` | `true` | **Yes** | Registers the **XaliPlaytime** extension with Plan when installed. |
| `plan.days` | `14` | No | Number of calendar days shown in the *Days* tab on a player's Plan page (`1`–`90`). |

### Database (`database`)

| Key | Default | Restart Required | Description |
|---|---|---|---|
| `database.type` | `sqlite` | No | `sqlite`, `mariadb`, or `mysql`. Use `mariadb` for MariaDB servers. |
| `database.table-prefix` | `xaliplaytime_` | **Yes** | Prefix for all five tables (letters, digits, and underscores only). |
| `database.sqlite.filename` | `xaliplaytime.db` | No | SQLite database file inside `plugins/XaliPlaytime/`. |
| `database.mysql.host` | `localhost` | No | Remote database host. |
| `database.mysql.port` | `3306` | No | Remote database port. |
| `database.mysql.database` | `xaliplaytime` | No | Remote database name. |
| `database.mysql.username` | `root` | No | Remote database username. |
| `database.mysql.password` | `""` | No | Remote database password. |
| `database.mysql.use-ssl` | `false` | No | Enables TLS (`sslMode=verify-full` for MariaDB, `useSSL=true` for MySQL). |
| `database.mysql.pool-size` | `10` | No | HikariCP maximum pool size. |

### Redis (`redis`)

| Key | Default | Description |
|---|---|---|
| `redis.enable` | `false` | Enables Redis pub/sub (`<prefix>:events`) for instant cross-server cache invalidation, live session resyncs, and shared language files (`<prefix>:messages`). |
| `redis.host` | `localhost` | Redis server host. |
| `redis.port` | `6379` | Redis server port (`1`–`65535`). |
| `redis.username` | `""` | Optional Redis ACL username. |
| `redis.password` | `""` | Optional Redis password. |
| `redis.ssl` | `false` | Enables TLS for Redis connections. |
| `redis.prefix` | `xaliplaytime` | Key/channel prefix separating plugins or networks sharing one Redis instance. |

### Webhooks (`webhooks`)

XaliPlaytime supports optional outgoing event webhooks and an incoming authenticated HTTP API.

#### Outgoing (`webhooks.outgoing`)

| Key | Default | Description |
|---|---|---|
| `webhooks.outgoing.enabled` | `false` | Enables outgoing webhook delivery. |
| `webhooks.outgoing.url` | `""` | Destination `https://` URL (or Discord webhook URL when `format: discord`). |
| `webhooks.outgoing.allow-insecure-http` | `false` | Allows plain `http://` URLs (intended only for internal/local services). |
| `webhooks.outgoing.format` | `json` | `json` (structured event payload) or `discord` (Discord embed message). |
| `webhooks.outgoing.auth.type` | `none` | `none`, `bearer`, `header`, `basic`, or `hmac-sha256`. |
| `webhooks.outgoing.auth.token` | `""` | Token for `bearer` or `header` auth. |
| `webhooks.outgoing.auth.header-name` | `X-API-Key` | Header name when `auth.type: header`. |
| `webhooks.outgoing.auth.username` / `password` | `""` | Credentials for `basic` auth. |
| `webhooks.outgoing.auth.secret` | `""` | Shared secret for `hmac-sha256` (`X-XaliPlaytime-Timestamp` and `X-XaliPlaytime-Signature: sha256=<hex>`). |
| `webhooks.outgoing.events` | `[]` | Event filter (empty sends all): `admin_added`, `admin_removed`, `admin_set`, `player_reset`, `server_purged`, `player_purged`, `inactive_purged`, `player_afk`, `player_active`. |
| `webhooks.outgoing.timeout-seconds` | `10` | Per-request HTTP timeout (`>= 1`). |
| `webhooks.outgoing.max-retries` | `3` | Retry count on `5xx` with exponential backoff (`0`–`10`). Also honors RFC 9110 `429 Retry-After`. |

#### Incoming (`webhooks.incoming`)

| Key | Default | Description |
|---|---|---|
| `webhooks.incoming.enabled` | `false` | Starts the embedded HTTP/1.1 API server. |
| `webhooks.incoming.host` | `127.0.0.1` | Bind interface. Keep `127.0.0.1` unless behind a reverse proxy or firewall. |
| `webhooks.incoming.port` | `8195` | Bind port (`1`–`65535`). |
| `webhooks.incoming.auth` | `type: bearer` | Required authentication: `bearer`, `header`, `basic`, or `hmac-sha256`. Refuses to start with `type: none`. HMAC-SHA256 signs `v1\n<METHOD>\n<TARGET>\n<BODY>`. |
| `webhooks.incoming.max-timestamp-skew-seconds` | `300` | Maximum clock skew (`>= 1`) accepted for `hmac-sha256` timestamps. |

Available incoming endpoints:

- `GET /health` — Unauthenticated health probe.
- `GET /playtime/player?player=<name|uuid>` — Scoped network, local server, and per-server stats.
- `GET /playtime/online[?all=true]` — Tracked online players (hides vanished staff unless `all=true`).
- `GET /playtime/leaderboard[?scope=network|server&period=all&limit=10]` — Cached leaderboard entries (`limit` clamped `1`–`100`).
- `GET /playtime/servers` — All servers recorded in the database with display names, totals, and player counts.
- `GET /playtime/stats` — Aggregate database and visible online counts.
- `POST /playtime/action` — Executes `add`, `remove`, `set`, `reset`, `purge`, or `save` via JSON body.

> [!NOTE]
> Running `/playtime admin reload` saves online players, reloads `config.yml` and `language/<language>.yml`, reconnects the database, updates server display names, resyncs online sessions, refreshes leaderboards, restarts Redis and webhook servers, and re-registers XaliMenu folders. Already-online players keep the `counting` rules their session started with, and changes to `server-name`, `database.table-prefix`, or `plan.*` require a server restart.

---

## Language File (`language/<language>.yml`)

Messages support legacy `&` color codes, hex gradients (`{#a0a>}...{#fff<}`), and [MiniMessage](https://docs.advntr.dev/minimessage/format.html) tags (including clickable buttons). Every template uses **named placeholders** with automatic injection protection (`SafeFiller`). Setting any optional line (such as `footer` or `top.yours`) to `""` omits it.

| Section | Contents |
|---|---|
| `commands` | General responses (`no-permission`, `player-only`, `player-not-found`, `unexpected-error`, `reload`, `reload-failed`, `menu-unavailable`, `debug.{on,off}`). |
| `help` | `/playtime help` layout: `header`, `lines`, `admin-lines` (shown only with `xaliplaytime.admin`), and optional `footer`. |
| `info` | Shared layout for `/playtime` and `/playtime info <player>`: `header`, `server-title`, `network-title`, `summary`, `periods`, `position`, `details`, `afk-now`, `not-played`, and optional `footer`. |
| `servers` | `/playtime servers [player]` (`header`, `empty`, `footer`), reusing `info.server-title`, `info.network-title`, and `info.summary`. |
| `top` | `/playtime top` (`header`, `scopes.{default,server,network}`, `entry`, `empty`, optional `yours`, optional `footer`). |
| `periods` | Localized names for the 9 periods (`day`, `week`, `month`, `year`, `rolling-day`, `rolling-week`, `rolling-month`, `rolling-year`, `all`). |
| `admin` | Responses for all `/playtime admin ...` actions (`saved`, `added`, `removed`, `removed-less`, `set`, `reset`, `console-only`, `purge-server-*`, `purged`, `not-in-database`, `purge-inactive-*`, `invalid-time`, `menus-*`, `exported`, `export-invalid-filename`, `import-essentials-*`). |
| `words` | Duration unit words (`second`, `seconds`, `minute`, `minutes`, `hour`, `hours`, `day`, `days`, etc.) and `separator` (default `", "`). |

See [Placeholders](Placeholders) for the full list of internal message placeholders and clickable page button examples.

---

## Velocity `config.yml`

Located at `plugins/xaliplaytime/config.yml`. Changes require a proxy restart.

| Key | Default | Bounds | Description |
|---|---|---|---|
| `debug` | `false` | | Logs extra details when `true`. |
| `time-zone` | `""` | Valid IANA zone ID or empty | Clock used for "today" and "this week" on Plan and in XaliStaff values. Empty uses the proxy's system zone; match your Paper servers' `leaderboard.time-zone`. |
| `week-starts-on` | `monday` | Day of week | First day of the calendar week. |
| `server-display-names` | `{}` | Keys 1–64 chars, values `<= 128` chars | Local `server-name: "Display Name"` overrides for Plan tables and `/xaliplaytimev servers`. Overrides the shared `<prefix>server` table. |
| `plan.enable` | `true` | | Registers network and player playtime pages with Plan on Velocity. |
| `plan.days` | `7` | `1`–`90` | Calendar days included in the *Servers* tab's recent-activity column. |
| `plan.top` | `10` | `1`–`100` | Number of players in the network *Most Active* table on Plan. |
| `staff.enable` | `true` | | Registers `{playtime-*}` values with XaliStaff when XaliStaff is loaded on this proxy. |
| `admin.enable` | `false` | | Enables console-only `/xaliplaytimev` commands. Opens the database pool as writable (`INSERT`/`UPDATE`/`DELETE` required). |
| `database` | `type: mariadb`, `table-prefix: xaliplaytime_`, `mysql.database: xaliplaytime`, `mysql.pool-size: 3` | | Shared database settings matching your Paper servers. Read-only (`SELECT` only) unless `admin.enable: true`. |
| `redis` | `enable: false`, `prefix: xaliplaytime` | | Optional Redis pub/sub: broadcasts `/xaliplaytimev reset\|purge\|merge` to Paper servers and invalidates XaliStaff caches on remote Paper updates. |
