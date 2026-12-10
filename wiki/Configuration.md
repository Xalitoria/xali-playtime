# Configuration

XaliPlaytime writes default YAML files on first start and **never overwrites existing files**. Comments and formatting remain intact across upgrades; newly introduced keys use built-in defaults until added manually.

Durations use `d`, `h`, `m`, and `s` units and accept combinations such as `30s`, `5m`, `2h`, or `1h 30m`. Invalid or out-of-range values stop the plugin from loading or reloading and log the offending key.

## Example Configurations

### Single Server (SQLite, Custom AFK, Time Zone)

SQLite storage, a 1-minute AFK threshold, anti-AFK-machine checks enabled, US Eastern time, and Sunday–Saturday weeks:

**File:** `plugins/XaliPlaytime/config.yml`
```yaml
language: en-us
server-name: survival
server-display-name: "Survival"

proxy:
  enabled: false

counting:
  afk-threshold: 1m
  check-interval: 5s
  save-interval: 1m
  machines:
    enabled: true
    window: 2m
    radius: 6
    min-variety: 2

leaderboard:
  refresh: 5m
  per-page: 10
  size: 100
  time-zone: "America/New_York"
  week-starts-on: sunday

import:
  enable: true

database:
  type: sqlite
  table-prefix: xaliplaytime_
  sqlite:
    filename: xaliplaytime.db
```

### Multi-Server Network (MariaDB, Redis, Velocity)

Configure each Paper backend with a unique `server-name` and `server-display-name` (for example, `survival`, `skyblock`, `lobby`):

**File:** `plugins/XaliPlaytime/config.yml`
```yaml
server-name: survival
server-display-name: "Survival"

proxy:
  enabled: true

leaderboard:
  refresh: 5m
  per-page: 10
  size: 100
  time-zone: "America/New_York"
  week-starts-on: monday

database:
  type: mariadb
  table-prefix: xaliplaytime_
  mysql:
    host: 127.0.0.1
    port: 3306
    database: xaliplaytime
    username: xaliplaytime
    password: "change-me"
    use-ssl: false
    pool-size: 10

redis:
  enable: true
  host: 127.0.0.1
  port: 6379
  password: "change-me"
  prefix: xaliplaytime
```

Match the database, Redis prefix, time zone, and week start day on Velocity:

**File:** `plugins/xaliplaytime/config.yml`
```yaml
time-zone: "America/New_York"
week-starts-on: monday

plan:
  enable: true
  days: 7
  top: 10

staff:
  enable: true

admin:
  enable: true

database:
  type: mariadb
  table-prefix: xaliplaytime_
  mysql:
    host: 127.0.0.1
    port: 3306
    database: xaliplaytime
    username: xaliplaytime
    password: "change-me"
    use-ssl: false
    pool-size: 3

redis:
  enable: true
  host: 127.0.0.1
  port: 6379
  password: "change-me"
  prefix: xaliplaytime
```

## Configuration Files

| File | Platform | Purpose |
|---|---|---|
| `plugins/XaliPlaytime/config.yml` | Paper / Folia | Main settings, AFK rules, leaderboards, menus, Plan, database, Redis, and webhooks. |
| `plugins/XaliPlaytime/language/<language>.yml` | Paper / Folia | Player/admin messages and duration unit words (`en-us.yml` by default). |
| `plugins/XaliPlaytime/menus/*.conf` | Paper / Folia | Shipped XaliMenu layouts (`playtime.conf`, `top.conf`, `servers.conf`), written when missing. |
| `plugins/XaliPlaytime/exports/*.json` | Paper / Folia | JSON exports written by `/xaliplaytime admin export [filename]`. |
| `plugins/XaliPlaytime/xaliplaytime.db` | Paper / Folia | SQLite database file (when `database.type: sqlite`). |
| `plugins/xaliplaytime/config.yml` | Velocity | Proxy database, time zone, Plan, XaliStaff, Redis, and `/xaliplaytimev` toggles. |

## Paper Configuration

Settings for `plugins/XaliPlaytime/config.yml`.

### Core and Multi-Server Settings

| Key | Default | Restart | Description |
|---|---|---|---|
| `debug` | `false` | No | Enables verbose logging. Toggle live with `/playtime admin debug`. |
| `language` | `en-us` | No | Loads `plugins/XaliPlaytime/language/<language>.yml`. |
| `server-name` | `server` | **Yes** | Storage key (1–64 chars) written to `<prefix>timeline`. Must be unique per server sharing a database (matching `velocity.toml` is recommended). |
| `server-display-name` | `""` | No | Display name (up to 128 chars) shown in `/playtime`, `/playtime servers`, `/playtime top server`, XaliMenu, and Plan. Published to `<prefix>server`; falls back to `server-name` when empty. |
| `server-display-names` | `{}` | No | Local `server-name: "Display Name"` overrides (case-insensitive, keys 1–64 chars, values up to 128 chars). Overrides `<prefix>server`. |
| `proxy.enabled` | `false` | No | Set to `true` on servers sharing a MariaDB/MySQL database in a network. Separates local-server and whole-network stats, leaderboards, placeholders, and API results. When `false`, this server is the entire network. |

### AFK Detection and Anti-AFK-Machine Rules

Keys under `counting:`.

| Key | Default | Bounds | Description |
|---|---|---|---|
| `counting.afk-threshold` | `30s` | `> 0s` | Idle duration after which a player is marked AFK and stops earning active time. |
| `counting.check-interval` | `5s` | `>= 250ms` and `<= afk-threshold` | Interval for sampling each online player's position, view angle, vanish, and exempt status on their region thread. |
| `counting.save-interval` | `1m` | `> 0s` | Interval for batch-saving active, AFK, and connected deltas to the database and notifying `PlaytimeListener`s. |
| `counting.machines.enabled` | `true` | `true` / `false` | Evaluates play in time windows to reject AFK machines. When `false`, active time credits immediately. |
| `counting.machines.window` | `2m` | Duration | Length of each evaluation window. Time from a failing window converts to AFK time. |
| `counting.machines.radius` | `6` | `>= 1` | Horizontal span (blocks on X or Z) used to detect players confined to one small area. |
| `counting.machines.min-variety` | `2` | `1`–`7` | Minimum distinct activity kinds required for a window to pass. |

#### How Activity Detection Works

XaliPlaytime monitors seven activity kinds without listening to `PlayerMoveEvent`:

| Kind | Triggered By | Deliberate |
|---|---|---|
| `INPUT` | Movement keys, jump, sneak, sprint (`PlayerInputEvent`), or hotbar slot change (`PlayerItemHeldEvent`). | No |
| `LOOK` | Turning yaw or pitch by more than 1° between samples (ignored in vehicles). | No |
| `CHAT` | Sending a chat message (`AsyncChatEvent`). | **Yes** |
| `COMMAND` | Running a command (`PlayerCommandPreprocessEvent`). | **Yes** |
| `BLOCK` | Breaking or placing a block (`BlockBreakEvent`, `BlockPlaceEvent`). | **Yes** |
| `INTERACT` | Using blocks/entities or attacking (`PlayerInteractEvent` excluding physical pressure plates, `PlayerInteractEntityEvent`, `EntityDamageByEntityEvent`). | **Yes** |
| `INVENTORY` | Clicking in an inventory or dropping an item (`InventoryClickEvent`, `PlayerDropItemEvent`). | **Yes** |

Events canceled by another plugin (such as breaking a protected block) are ignored (`ignoreCancelled = true`). A window passes as active only when:

1. At least `counting.machines.min-variety` distinct activity kinds occurred in the window, **and**
2. If the player stayed within `counting.machines.radius` horizontal blocks for the whole window, at least one kind was **deliberate** (`CHAT`, `COMMAND`, `BLOCK`, `INTERACT`, or `INVENTORY`).

### Leaderboard Settings

Keys under `leaderboard:`. See [Leaderboards and Periods](Leaderboards-and-Periods#time-zones-and-week-boundaries) for clock details.

| Key | Default | Bounds | Description |
|---|---|---|---|
| `leaderboard.refresh` | `5m` | `> 0s` | Refresh interval for `/playtime top`, placeholders, and `XaliPlaytimeApi.top(...)`. Calendar boards also refresh right after midnight. |
| `leaderboard.per-page` | `10` | `>= 1` | Entries per page in `/playtime top`. |
| `leaderboard.size` | `100` | `>= 1` | Maximum ranked entries cached in memory per period and scope. |
| `leaderboard.time-zone` | `""` | Valid IANA zone ID or empty | Time zone for calendar resets (e.g., `America/New_York`, `Europe/Paris`). Empty uses the JVM system time zone. |
| `leaderboard.week-starts-on` | `monday` | Day of week | First day of the calendar week (`monday`, `sunday`, `saturday`, etc.). `monday` matches ISO 8601. |

### XaliMenu Integration

Keys under `menu:`.

| Key | Default | Description |
|---|---|---|
| `menu.enabled` | `true` | Enables XaliMenu integration when XaliMenu is installed. |
| `menu.main` | `xaliplaytime:playtime` | Menu ID or name opened by `/playtime menu` (and `/playtime` when `open-on-root: true`). |
| `menu.top` | `xaliplaytime:top` | Menu ID or name opened by `/playtime menu top`. |
| `menu.servers` | `xaliplaytime:servers` | Menu ID or name opened by `/playtime menu servers`. |
| `menu.open-on-root` | `false` | When `true` and XaliMenu is present, `/playtime` with no arguments opens `menu.main` instead of printing chat text. |
| `menu.write-menus` | `true` | Writes missing default `.conf` files to `plugins/XaliPlaytime/menus/`. Existing files are replaced only by `/playtime admin menus reset`. |

### Vanilla and EssentialsX Import

| Key | Default | Description |
|---|---|---|
| `import.enable` | `true` | On a player's first join on this server (no `<prefix>timeline` rows for this `server-name`), imports Minecraft's `PLAY_ONE_MINUTE` statistic once as active time timestamped at `firstPlayed`. |

Minecraft does not track AFK time, so imported time counts as active time. Any existing timeline row for this server—including a zero marker left by `/playtime admin reset` or `purge-server`—prevents re-import. Running `/playtime admin purge <player>` removes all rows and allows re-import on next join.

### Plan Integration

Keys under `plan:`.

| Key | Default | Restart | Description |
|---|---|---|---|
| `plan.enable` | `true` | **Yes** | Registers the **XaliPlaytime** extension with Plan when present. |
| `plan.days` | `14` | No | Calendar days shown in the *Days* tab on a player's Plan page (`1`–`90`). |

### Database

Keys under `database:`.

| Key | Default | Restart | Description |
|---|---|---|---|
| `database.type` | `sqlite` | No | `sqlite`, `mariadb`, or `mysql`. Use `mariadb` for MariaDB servers. |
| `database.table-prefix` | `xaliplaytime_` | **Yes** | Prefix for all five tables (letters, digits, underscores only). |
| `database.sqlite.filename` | `xaliplaytime.db` | No | SQLite file inside `plugins/XaliPlaytime/`. |
| `database.mysql.host` | `localhost` | No | Remote database host. |
| `database.mysql.port` | `3306` | No | Remote database port. |
| `database.mysql.database` | `xaliplaytime` | No | Remote database name. |
| `database.mysql.username` | `root` | No | Remote database username. |
| `database.mysql.password` | `""` | No | Remote database password. |
| `database.mysql.use-ssl` | `false` | No | Enables TLS (`sslMode=verify-full` for MariaDB, `useSSL=true` for MySQL). |
| `database.mysql.pool-size` | `10` | No | HikariCP maximum pool size. |

### Redis

Keys under `redis:`.

| Key | Default | Description |
|---|---|---|
| `redis.enable` | `false` | Enables Redis pub/sub (`<prefix>:events`) for instant cross-server cache invalidation, live session resyncs, and shared language files (`<prefix>:messages`). |
| `redis.host` | `localhost` | Redis server host. |
| `redis.port` | `6379` | Redis server port (`1`–`65535`). |
| `redis.username` | `""` | Optional Redis ACL username. |
| `redis.password` | `""` | Optional Redis password. |
| `redis.ssl` | `false` | Enables TLS for Redis connections. |
| `redis.prefix` | `xaliplaytime` | Channel/key prefix separating plugins or networks on a shared Redis instance. |

### Webhooks

Optional outgoing event webhooks (JSON or Discord embeds) and an incoming authenticated HTTP API.

#### Outgoing Webhooks (`webhooks.outgoing`)

| Key | Default | Description |
|---|---|---|
| `webhooks.outgoing.enabled` | `false` | Enables outgoing webhook delivery. |
| `webhooks.outgoing.url` | `""` | Target `https://` URL (or Discord webhook URL when `format: discord`). |
| `webhooks.outgoing.allow-insecure-http` | `false` | Permits plain `http://` URLs (local/internal networks only). |
| `webhooks.outgoing.format` | `json` | `json` (structured payload) or `discord` (Discord embed). |
| `webhooks.outgoing.auth.type` | `none` | `none`, `bearer`, `header`, `basic`, or `hmac-sha256`. |
| `webhooks.outgoing.auth.token` | `""` | Token for `bearer` or `header` auth. |
| `webhooks.outgoing.auth.header-name` | `X-API-Key` | Header name when `auth.type: header`. |
| `webhooks.outgoing.auth.username` / `password` | `""` | Credentials for `basic` auth. |
| `webhooks.outgoing.auth.secret` | `""` | Shared secret for `hmac-sha256` (`X-XaliPlaytime-Timestamp` and `X-XaliPlaytime-Signature: sha256=<hex>`). |
| `webhooks.outgoing.events` | `[]` | Event filter (empty sends all): `admin_added`, `admin_removed`, `admin_set`, `player_reset`, `server_purged`, `player_purged`, `inactive_purged`, `player_afk`, `player_active`. |
| `webhooks.outgoing.timeout-seconds` | `10` | Per-request timeout (`>= 1`). |
| `webhooks.outgoing.max-retries` | `3` | Retry count on `5xx` with exponential backoff (`0`–`10`). Honors RFC 9110 `429 Retry-After`. |

#### Incoming HTTP API (`webhooks.incoming`)

| Key | Default | Description |
|---|---|---|
| `webhooks.incoming.enabled` | `false` | Starts the embedded HTTP/1.1 API server. |
| `webhooks.incoming.host` | `127.0.0.1` | Bind address. Keep `127.0.0.1` unless behind a reverse proxy or firewall. |
| `webhooks.incoming.port` | `8195` | Bind port (`1`–`65535`). |
| `webhooks.incoming.auth` | `type: bearer` | Required auth: `bearer`, `header`, `basic`, or `hmac-sha256`. Refuses to start with `type: none`. HMAC-SHA256 signs `v1\n<METHOD>\n<TARGET>\n<BODY>`. |
| `webhooks.incoming.max-timestamp-skew-seconds` | `300` | Maximum clock skew (`>= 1`) accepted for `hmac-sha256` timestamps. |

Endpoints:

- `GET /health` — Unauthenticated health probe.
- `GET /playtime/player?player=<name|uuid>` — Network, local server, and per-server stats.
- `GET /playtime/online[?all=true]` — Tracked online players (hides vanished staff unless `all=true`).
- `GET /playtime/leaderboard[?scope=network|server&period=all&limit=10]` — Cached leaderboard entries (`limit` clamped to `1`–`100`).
- `GET /playtime/servers` — Recorded servers with display names, totals, and player counts.
- `GET /playtime/stats` — Aggregate database counts and visible online player count.
- `POST /playtime/action` — Executes `add`, `remove`, `set`, `reset`, `purge`, or `save` from JSON body.

> [!NOTE]
> `/playtime admin reload` saves online players, reloads `config.yml` and `language/<language>.yml`, reconnects the database, updates server display names, resyncs online sessions, refreshes leaderboards, restarts Redis and webhooks, and re-registers XaliMenu folders. Already-online players keep their session's original `counting` rules until relog. Changes to `server-name`, `database.table-prefix`, or `plan.*` require a restart.

## Language File

Stored at `plugins/XaliPlaytime/language/<language>.yml` (`en-us.yml` by default).

Messages support legacy `&` color codes, hex gradients (`{#a0a>}...{#fff<}`), and [MiniMessage](https://docs.advntr.dev/minimessage/format.html) tags. Templates use named placeholders filled through `SafeFiller` to prevent tag injection. Setting any optional line (`footer`, `top.yours`) to `""` omits it.

| Section | Contents |
|---|---|
| `commands` | General messages (`no-permission`, `player-only`, `player-not-found`, `unexpected-error`, `reload`, `reload-failed`, `menu-unavailable`, `debug.{on,off}`). |
| `help` | `/playtime help` layout: `header`, `lines`, `admin-lines` (requires `xaliplaytime.admin`), optional `footer`. |
| `info` | Shared layout for `/playtime` and `/playtime info <player>`: `header`, `server-title`, `network-title`, `summary`, `periods`, `position`, `details`, `afk-now`, `not-played`, optional `footer`. |
| `servers` | `/playtime servers [player]` (`header`, `empty`, `footer`), reusing `info.server-title`, `info.network-title`, and `info.summary`. |
| `top` | `/playtime top` (`header`, `scopes.{default,server,network}`, `entry`, `empty`, optional `yours`, optional `footer`). |
| `periods` | Localized names for all 9 periods (`day`, `week`, `month`, `year`, `rolling-day`, `rolling-week`, `rolling-month`, `rolling-year`, `all`). |
| `admin` | Responses for `/playtime admin ...` actions (`saved`, `added`, `removed`, `removed-less`, `set`, `reset`, `console-only`, `purge-server-*`, `purged`, `not-in-database`, `purge-inactive-*`, `invalid-time`, `menus-*`, `exported`, `export-invalid-filename`, `import-essentials-*`). |
| `words` | Duration words (`second`, `seconds`, `minute`, `minutes`, `hour`, `hours`, `day`, `days`, etc.) and `separator` (default `", "`). |

See [Placeholders](Placeholders#internal-message-placeholders) for available variables and clickable pagination buttons.

## Velocity Configuration

Stored at `plugins/xaliplaytime/config.yml`. Restart Velocity after changes.

| Key | Default | Bounds | Description |
|---|---|---|---|
| `debug` | `false` | | Enables verbose logging. |
| `time-zone` | `""` | Valid IANA zone ID or empty | Clock for "today" and "this week" on Plan and XaliStaff. Empty uses the proxy's system zone; match Paper's `leaderboard.time-zone`. |
| `week-starts-on` | `monday` | Day of week | First day of the calendar week. |
| `server-display-names` | `{}` | Keys 1–64 chars, values `<= 128` chars | Local `server-name: "Display Name"` overrides for Plan tables and `/xaliplaytimev servers`. Overrides `<prefix>server`. |
| `plan.enable` | `true` | | Registers network and player playtime pages with Plan on Velocity. |
| `plan.days` | `7` | `1`–`90` | Calendar days in the *Servers* tab's recent-activity column. |
| `plan.top` | `10` | `1`–`100` | Rows in the network *Most Active* table on Plan. |
| `staff.enable` | `true` | | Registers `{playtime-*}` values with XaliStaff on Velocity. |
| `admin.enable` | `false` | | Enables console-only `/xaliplaytimev` commands. Opens a writable database pool (`INSERT`, `UPDATE`, `DELETE` required). |
| `database` | `type: mariadb`, `table-prefix: xaliplaytime_`, `mysql.database: xaliplaytime`, `mysql.pool-size: 3` | | Shared database settings matching Paper servers. Read-only (`SELECT`) unless `admin.enable: true`. |
| `redis` | `enable: false`, `prefix: xaliplaytime` | | Optional Redis pub/sub: broadcasts `/xaliplaytimev reset\|purge\|merge` to Paper servers and invalidates XaliStaff caches on Paper updates. |
