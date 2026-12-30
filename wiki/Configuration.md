# Configuration

Use `config.yml` to control AFK rules, time zones, menus, databases, and webhooks. XaliPlaytime creates default YAML files on first start and **never overwrites your edits**. Any new option added in an update uses a safe built-in default until you add it.

Time settings accept `d`, `h`, `m`, `s`, and `ms`, plus combinations like `250ms`, `30s`, `5m`, `2h`, or `1h 30m`. If a setting is wrong or out of range, XaliPlaytime stops loading and prints the exact key to fix.

## Starter Configurations

### Single Server (SQLite)

A single server with a 1-minute AFK timer, anti-AFK-machine protection, US Eastern time, and Sunday–Saturday weeks:

**File:** `plugins/XaliPlaytime/config.yml`
```yaml
language: en-us
server-name: survival
server-display-name: "Survival"

proxy:
  enabled: false               # Standalone server

counting:
  afk-threshold: 1m            # Mark players AFK after 1 minute of no input
  check-interval: 5s
  save-interval: 1m
  machines:
    enabled: true              # Filter out AFK pools and jump bots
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
  enable: true                 # Import vanilla playtime once on first join

database:
  type: sqlite
  table-prefix: xaliplaytime_
  sqlite:
    filename: xaliplaytime.db
```

### Multi-Server Network (MariaDB + Redis)

Give each Paper server a unique `server-name` and `server-display-name` (like `survival`, `skyblock`, and `lobby`):

**File:** `plugins/XaliPlaytime/config.yml`
```yaml
server-name: survival
server-display-name: "Survival"

proxy:
  enabled: true                # Show both local-server and network playtime

leaderboard:
  refresh: 5m
  per-page: 10
  size: 100
  time-zone: "America/New_York"
  week-starts-on: monday

database:
  type: mariadb                # Shared MariaDB database across all servers
  table-prefix: xaliplaytime_
  remote:
    host: 127.0.0.1
    port: 3306
    database: xaliplaytime
    username: xaliplaytime
    password: "change-me"
    use-ssl: false
    pool-size: 10

redis:
  enable: true                 # Optional fast shared memory server for instant sync
  host: 127.0.0.1
  port: 6379
  password: "change-me"
  prefix: xaliplaytime
```

Use matching database, Redis, and time-zone settings on Velocity:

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
  enable: true                 # Enables console-only /xaliplaytimev commands

database:
  type: mariadb
  table-prefix: xaliplaytime_
  remote:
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
| `plugins/XaliPlaytime/language/<language>.yml` | Paper / Folia | Player messages, admin messages, and time unit words (`en-us.yml` by default). |
| `plugins/XaliPlaytime/menus/*.conf` | Paper / Folia | Default XaliMenu files (`playtime.conf`, `top.conf`, `servers.conf`), created when missing. |
| `plugins/XaliPlaytime/exports/*.json` | Paper / Folia | JSON backups saved by `/playtime admin export [filename]`. |
| `plugins/XaliPlaytime/xaliplaytime.db` | Paper / Folia | Local SQLite database file (when `database.type: sqlite`). |
| `plugins/xaliplaytime/config.yml` | Velocity | Proxy database, time zone, Plan, XaliStaff, Redis, and `/xaliplaytimev` settings. |

## Paper Configuration

All keys below live in `plugins/XaliPlaytime/config.yml`.

### Core and Multi-Server Settings

| Key | Default | Restart | Description |
|---|---|---|---|
| `debug` | `false` | No | Prints detailed debug logs. You can also toggle it live with `/playtime admin debug`. |
| `language` | `en-us` | No | Loads `plugins/XaliPlaytime/language/<language>.yml`. |
| `server-name` | `server` | **Yes** | Unique ID (1–64 characters) for this server's playtime history. Use the exact same name as this server's entry under `[servers]` in `velocity.toml`. |
| `server-display-name` | `""` | No | Friendly name (up to 128 characters) shown in chat, XaliMenu, and Plan. Shared through the database; falls back to `server-name` if blank. |
| `server-display-names` | `{}` | No | Local `server-name: "Display Name"` overrides (capital letters don't matter). Takes priority over shared display names. |
| `proxy.enabled` | `false` | No | Set to `true` on servers sharing a database in a network. Separates local-server and whole-network stats. When `false`, this server counts as the whole network. |

Example display-name setup for a server named `survival-1`:

**File:** `plugins/XaliPlaytime/config.yml` (excerpt)
```yaml
server-name: "survival-1"
server-display-name: "Survival"
server-display-names:
  skyblock-1: "Skyblock"
  lobby-1: "Main Hub"
```

### AFK Detection and Anti-AFK-Machine Rules

Keys under `counting:`:

| Key | Default | Bounds | Description |
|---|---|---|---|
| `counting.afk-threshold` | `30s` | `> 0s` | How long a player can stay still before they are marked AFK and stop earning active time. |
| `counting.check-interval` | `5s` | `>= 250ms` and `<= afk-threshold` | How often online players are checked for movement, camera turns, vanish, and leaderboard exemption. |
| `counting.save-interval` | `1m` | `> 0s` | How often active, AFK, and connected time saves to the database and alerts API listeners. |
| `counting.machines.enabled` | `true` | `true` / `false` | Checks play in short windows to block AFK machines. When `false`, all active time counts right away. |
| `counting.machines.window` | `2m` | Duration | Length of each check window. If a window fails the check, its time counts as AFK instead. |
| `counting.machines.radius` | `6` | `>= 1` | Horizontal distance (in blocks on X or Z) used to spot players staying inside one small area. |
| `counting.machines.min-variety` | `2` | `1`–`7` | Minimum number of different activity types needed for a window to count as active. |

#### How Activity Detection Works

XaliPlaytime watches seven types of gameplay actions without lagging the server on every step:

| Type | What Counts | Counts Alone in a Small Area? |
|---|---|---|
| `INPUT` | Pressing movement keys, jumping, sneaking, sprinting, or switching hotbar slots. | No |
| `LOOK` | Turning the camera more than 1° between checks (ignored while riding vehicles). | No |
| `CHAT` | Sending a chat message. | **Yes** |
| `COMMAND` | Running a command. | **Yes** |
| `BLOCK` | Breaking or placing a block. | **Yes** |
| `INTERACT` | Using blocks or mobs, or attacking. Stepping on pressure plates and punching air are ignored. | No *(still counts toward variety)* |
| `INVENTORY` | Clicking items in an inventory or dropping an item. Clicking empty slots with an empty hand is ignored. | **Yes** |

Actions blocked by another plugin (like trying to break blocks in a protected spawn) do not count. Each check window counts as active based on whether the player moved around:

- **Moving around** (left the `radius`-block area): Do at least `min-variety` different activity types (default `2`).
- **Standing in a small area** (stayed inside `radius` blocks the whole window): You still need `min-variety` types, **plus** either one real action (`CHAT`, `COMMAND`, `BLOCK`, or `INVENTORY`) **or** at least `3` different activity types (`min-variety` if higher). Plain `INTERACT` clicks alone do not pass this check.

Quick examples (with the default `min-variety: 2` and `radius: 6`):

| What the Player Did | Stayed in 6-Block Area? | Result | Why |
|---|---|---|---|
| Walked around and turned the camera (`INPUT` + `LOOK`) | No | **Pass** | Left the 6-block area and did 2 types. |
| Jumped in an AFK pool and swung at a mob (`INPUT` + `INTERACT`) | Yes | **Fail (AFK)** | Only 2 types, and neither is a strong action. |
| Stood at a farm: moved, looked, and attacked (`INPUT` + `LOOK` + `INTERACT`) | Yes | **Pass** | Hit 3 different activity types. |
| Stood still while chatting and moving (`CHAT` + `INPUT`) | Yes | **Pass** | Did 2 types including `CHAT`. |

### Leaderboard Settings

Keys under `leaderboard:` (see [Leaderboards and Periods](Leaderboards-and-Periods) for full details):

| Key | Default | Bounds | Description |
|---|---|---|---|
| `leaderboard.refresh` | `5m` | `> 0s` | How often `/playtime top`, placeholders, and API leaderboards refresh. Daily boards also refresh right after midnight. |
| `leaderboard.per-page` | `10` | `>= 1` | Number of players shown per page in `/playtime top`. |
| `leaderboard.size` | `100` | `>= 1` | Maximum ranked players kept ready in memory per period and scope. |
| `leaderboard.time-zone` | `""` | Standard time zone name or empty | Time zone for daily, weekly, monthly, and yearly resets (for example, `America/New_York` or `Europe/Paris`). Blank uses the server's clock zone. |
| `leaderboard.week-starts-on` | `monday` | Day of week | First day of the weekly leaderboard (`monday` through `sunday`). |

### XaliMenu Integration

Keys under `menu:`:

| Key | Default | Description |
|---|---|---|
| `menu.enabled` | `true` | Turns on XaliMenu integration when [XaliMenu](https://wiki.xalitoria.com/xali-menu/) is installed. |
| `menu.main` | `xaliplaytime:playtime` | Menu opened by `/playtime menu` (and `/playtime` when `open-on-root: true`). |
| `menu.top` | `xaliplaytime:top` | Menu opened by `/playtime menu top`. |
| `menu.servers` | `xaliplaytime:servers` | Menu opened by `/playtime menu servers`. |
| `menu.open-on-root` | `false` | When `true` and XaliMenu is installed, `/playtime` opens `menu.main` instead of sending chat lines. |
| `menu.write-menus` | `true` | Writes missing default menu files into `plugins/XaliPlaytime/menus/`. Existing files are only replaced by `/playtime admin menus reset`. |

Example config that opens the playtime GUI whenever players type `/playtime`:

**File:** `plugins/XaliPlaytime/config.yml` (excerpt)
```yaml
menu:
  enabled: true
  open-on-root: true
  main: "xaliplaytime:playtime"
  top: "xaliplaytime:top"
  servers: "xaliplaytime:servers"
```

### Vanilla and EssentialsX Import

| Key | Default | Description |
|---|---|---|
| `import.enable` | `true` | Copies each player's built-in Minecraft playtime once on their first join on this server. |

Minecraft does not track AFK time separately, so imported time counts as active time from the player's first-played date. Once a player has any record on this server (even after `/playtime admin reset` or `purge-server`), they won't be imported again. Running `/playtime admin purge <player>` wipes all their data, so they can be imported again if `import.enable: true`.

### Plan Integration

Keys under `plan:`:

| Key | Default | Restart | Description |
|---|---|---|---|
| `plan.enable` | `true` | **Yes** | Adds the **XaliPlaytime** section to Plan when Plan is installed. |
| `plan.days` | `14` | No | Number of days shown in the *Days* tab on a player's Plan page (`1`–`90`). |

### Database

Keys under `database:`:

| Key | Default | Restart | Description |
|---|---|---|---|
| `database.type` | `sqlite` | No | `sqlite`, `mariadb`, `mysql`, or `postgresql` (`postgres`). Always use `mariadb` for MariaDB servers. |
| `database.table-prefix` | `xaliplaytime_` | **Yes** | Prefix added to all five table names (letters, digits, and underscores only). |
| `database.sqlite.filename` | `xaliplaytime.db` | No | SQLite file path inside `plugins/XaliPlaytime/`. |
| `database.remote.host` | `localhost` | No | Remote database host. |
| `database.remote.port` | `3306` | No | Remote database port (`3306` for MariaDB/MySQL, `5432` for PostgreSQL). |
| `database.remote.database` | `xaliplaytime` | No | Remote database name. |
| `database.remote.username` | `root` | No | Remote database username (`root` for MariaDB/MySQL, `postgres` for PostgreSQL). |
| `database.remote.password` | `""` | No | Remote database password. |
| `database.remote.use-ssl` | `false` | No | Encrypts database traffic with TLS (secure encrypted connection). |
| `database.remote.pool-size` | `10` | No | Maximum simultaneous database connections. |

### Redis

Redis is an optional fast shared memory server that lets your servers pass instant updates to each other. Keys under `redis:`:

| Key | Default | Description |
|---|---|---|
| `redis.enable` | `false` | Turns on Redis sync. Clears old cached stats on player quit or admin edits, keeps live sessions in sync, refreshes leaderboards after admin edits, and shares language files on reload. |
| `redis.host` | `localhost` | Redis server host. |
| `redis.port` | `6379` | Redis server port (`1`–`65535`). |
| `redis.username` | `""` | Optional Redis username (if your Redis server uses named user accounts). |
| `redis.password` | `""` | Optional Redis password. |
| `redis.ssl` | `false` | Encrypts the Redis connection with TLS. |
| `redis.prefix` | `xaliplaytime` | Prefix that keeps XaliPlaytime keys separate from other plugins on the same Redis server. |

### Webhooks

Webhooks let XaliPlaytime talk to outside tools. **Outgoing webhooks** send updates to Discord or a website. The **incoming HTTP API** lets your website or bot read playtime or run admin actions.

#### Outgoing Webhooks (`webhooks.outgoing`)

| Key | Default | Description |
|---|---|---|
| `webhooks.outgoing.enabled` | `false` | Turns on outgoing webhook notifications. |
| `webhooks.outgoing.url` | `""` | Target `https://` URL (or a Discord webhook URL when `format: discord`). |
| `webhooks.outgoing.allow-insecure-http` | `false` | Allows plain `http://` URLs for local or private networks only. |
| `webhooks.outgoing.format` | `json` | `json` (raw JSON data) or `discord` (ready-to-read Discord embed). |
| `webhooks.outgoing.auth.type` | `none` | `none`, `bearer`, `header`, `basic`, or `hmac-sha256` (signed requests; see below). |
| `webhooks.outgoing.auth.token` | `""` | Secret token for `bearer` or `header` auth. |
| `webhooks.outgoing.auth.header-name` | `X-API-Key` | Custom header name when `auth.type: header`. |
| `webhooks.outgoing.auth.username` / `password` | `""` | Login details when `auth.type: basic`. |
| `webhooks.outgoing.auth.secret` | `""` | Shared secret password used when `auth.type: hmac-sha256` (see **Advanced: Signed Requests** below). |
| `webhooks.outgoing.events` | `[]` | Events to send (empty sends all): `admin_added`, `admin_removed`, `admin_set`, `player_reset`, `server_purged`, `player_purged`, `inactive_purged`, `player_afk`, `player_active`. |
| `webhooks.outgoing.timeout-seconds` | `10` | Per-request timeout (`>= 1`). |
| `webhooks.outgoing.max-retries` | `3` | Retry attempts on server errors (`0`–`10`) with longer waits between tries. Respects `429 Retry-After` cooldowns. |

Example Discord webhook that logs admin playtime changes:

**File:** `plugins/XaliPlaytime/config.yml` (excerpt)
```yaml
webhooks:
  outgoing:
    enabled: true
    url: "https://discord.com/api/webhooks/YOUR_ID/YOUR_TOKEN"
    format: discord
    events:
      - admin_added
      - admin_removed
      - admin_set
      - player_reset
      - player_purged
```

#### Incoming HTTP API (`webhooks.incoming`)

| Key | Default | Description |
|---|---|---|
| `webhooks.incoming.enabled` | `false` | Starts the built-in HTTP API server. |
| `webhooks.incoming.host` | `127.0.0.1` | Address to listen on. Keep `127.0.0.1` unless behind a firewall or web proxy (like Nginx or Caddy). |
| `webhooks.incoming.port` | `8195` | Port to listen on (`1`–`65535`). |
| `webhooks.incoming.auth` | `type: bearer` | Required auth: `bearer`, `header`, `basic`, or `hmac-sha256`. Refuses to start with `type: none` or blank passwords. |
| `webhooks.incoming.max-timestamp-skew-seconds` | `300` | Maximum clock difference (`>= 1`) allowed for signed (`hmac-sha256`) requests. |

Available endpoints:

- `GET /health` — Open health check (`{"ok":true,"status":"ok"}`).
- `GET /playtime/player?player=<name|uuid>` — Network, local server, and per-server stats for one player. Returns the requested player directly, including vanished staff and live AFK status.
- `GET /playtime/online[?all=true]` — Online tracked players (hides vanished staff unless `all=true`).
- `GET /playtime/leaderboard[?scope=network|server&period=all&limit=10]` — Cached leaderboard (`limit` is `1`–`100`).
- `GET /playtime/servers` — Every server in the database with display names, totals, and player counts.
- `GET /playtime/stats` — Overall player counts, playtime totals, and visible online count.
- `POST /playtime/action` — Runs `add`, `remove`, `set`, `reset`, `purge`, or `save` using a JSON body:
  - `action` *(required)*: `"add"`, `"remove"`, `"set"`, `"reset"`, `"purge"`, or `"save"`.
  - `player` *(required except for `save`)*: Player username or UUID.
  - `duration` *(for `add`, `remove`, `set`)*: Time string like `"30m"` or `"1h 30m"`.
  - `millis` *(optional, for `add`, `remove`, `set`)*: Whole milliseconds (used instead of `duration` if both are sent).
  - For `add` and `remove`, the amount must be greater than `0`. For `set`, `0` is allowed (unlike `/playtime admin set`, which requires `> 0s`).

#### Advanced: Signed Requests

A signature proves the request really came from your app and wasn't changed along the way. Instead of sending your secret password over the internet, both sides use it to compute a matching HMAC-SHA256 stamp (a unique fingerprint made from the secret and the message).

- **Outgoing webhooks (`webhooks.outgoing.auth.type: hmac-sha256`):** XaliPlaytime sends `X-XaliPlaytime-Timestamp` (current time in milliseconds since 1970) and `X-XaliPlaytime-Signature: sha256=<hex>` (lowercase letters and digits), signed over `<timestamp>.<body>`.
- **Incoming requests (`webhooks.incoming.auth.type: hmac-sha256`):** Send those same two headers, with the signature computed over this exact text:

```text
<timestamp>.v1\n<METHOD>\n<TARGET>\n<BODY>
```

- `<timestamp>` — The exact same millisecond number sent in `X-XaliPlaytime-Timestamp`.
- `<METHOD>` — Uppercase HTTP method (`GET` or `POST`).
- `<TARGET>` — The raw path plus query string (for example, `/playtime/action` or `/playtime/player?player=Alex`).
- `<BODY>` — The exact request body text (UTF-8; empty string for `GET`).

Example `POST /playtime/action` request signed with HMAC-SHA256:

```bash
SECRET="your-shared-secret"
TS=$(python3 -c 'import time; print(time.time_ns() // 1_000_000)') # Portable; on Linux you can also use GNU: $(date +%s%3N)
METHOD="POST"
TARGET="/playtime/action"
BODY='{"action":"add","player":"Alex","duration":"30m"}'

SIG=$(printf '%s.v1\n%s\n%s\n%s' "$TS" "$METHOD" "$TARGET" "$BODY" \
  | openssl dgst -sha256 -hmac "$SECRET" -hex | awk '{print $NF}')

curl -X POST "http://127.0.0.1:8195${TARGET}" \
  -H "Content-Type: application/json" \
  -H "X-XaliPlaytime-Timestamp: ${TS}" \
  -H "X-XaliPlaytime-Signature: sha256=${SIG}" \
  -d "$BODY"
```

Example JSON response:

```json
{"ok":true,"message":"Added 1800000ms to Alex (total 103320000ms)"}
```

> [!NOTE]
> Running `/playtime admin reload` saves online players, reloads configs and language files, reconnects the database, updates server display names, refreshes leaderboards, restarts Redis and webhooks, and refreshes XaliMenu folders. Already-online players keep their current `counting` rules until they rejoin. Changing `server-name`, `database.table-prefix`, or `plan.enable` requires a full restart (`plan.days` applies on reload).

## Language File

Messages live in `plugins/XaliPlaytime/language/<language>.yml` (`en-us.yml` by default).

You can use `&` color codes, hex gradients (`{#a0a>}...{#fff<}`), and [MiniMessage](https://docs.advntr.dev/minimessage/format.html) tags. Player-typed text is safely escaped so players cannot sneak in clickable links or fake colors. Set any optional line (`footer`, `top.yours`) to `""` to hide it.

| Section | Contents |
|---|---|
| `commands` | General replies (`no-permission`, `player-only`, `player-not-found`, `unexpected-error`, `reload`, `reload-failed`, `menu-unavailable`, `debug.{true,false}`). |
| `help` | `/playtime help` layout: `header`, `lines`, `admin-lines` (shown to admins), and optional `footer`. |
| `info` | Shared layout for `/playtime` and `/playtime info <player>`: `header`, `server-title`, `network-title`, `summary`, `periods`, `position`, `details`, `afk-now`, `not-played`, and optional `footer`. |
| `servers` | `/playtime servers [player]` (`header`, `empty`, `footer`), reusing `info.server-title`, `info.network-title`, and `info.summary`. |
| `top` | `/playtime top` (`header`, `scopes.{default,server,network}`, `entry`, `empty`, optional `yours`, optional `footer`). |
| `periods` | Display names for all 9 periods (`day`, `week`, `month`, `year`, `rolling-day`, `rolling-week`, `rolling-month`, `rolling-year`, `all`). |
| `admin` | Replies for `/playtime admin ...` commands (adjustments, resets, purges, exports, imports, and menu resets). |
| `words` | Time words (`second`, `seconds`, `minute`, `minutes`, `hour`, `hours`, `day`, `days`, etc.) and `separator` (default `", "`). |

Example that shows the player's own rank at the bottom of `/playtime top` and adds clickable page buttons:

**File:** `plugins/XaliPlaytime/language/en-us.yml` (excerpt)
```yaml
top:
  header: "&dMost active{scope}, {period} &7({current_page}/{last_page})"
  entry: "&d#{position} &f{player} &7- &a{time}"
  yours: "&7Your rank: &d#{position} &7(&a{time}&7)"
  footer: "<click:run_command:'/{command} {previous_page}'>&e[Previous]</click> &7Page {current_page}/{last_page} <click:run_command:'/{command} {next_page}'>&e[Next]</click>"
```

See [Placeholders](Placeholders#internal-message-placeholders) for every available message variable.

## Velocity Configuration

Settings live in `plugins/xaliplaytime/config.yml`. Restart Velocity after making changes.

| Key | Default | Bounds | Description |
|---|---|---|---|
| `debug` | `false` | | Prints detailed debug logs on the proxy. |
| `time-zone` | `""` | Standard time zone name or empty | Time zone for "today" and "this week" in Plan and XaliStaff. Blank uses the proxy's clock zone; match Paper's `leaderboard.time-zone`. |
| `week-starts-on` | `monday` | Day of week | First day of the calendar week. |
| `server-display-names` | `{}` | Keys 1–64 chars, values `<= 128` chars | Local `server-name: "Display Name"` overrides for Plan tables and `/xaliplaytimev servers`. |
| `plan.enable` | `true` | | Adds network and player playtime sections to Plan on Velocity. |
| `plan.days` | `7` | `1`–`90` | Days counted in the *Servers* tab's recent-activity column. |
| `plan.top` | `10` | `1`–`100` | Number of players in Plan's network *Most Active* table. |
| `staff.enable` | `true` | | Shares `{playtime-*}` values with XaliStaff on Velocity. |
| `admin.enable` | `false` | | Turns on console-only `/xaliplaytimev` commands. Needs `INSERT`, `UPDATE`, and `DELETE` database permissions. |
| `database` | `type: mariadb`, `table-prefix: xaliplaytime_`, `mysql.database: xaliplaytime`, `mysql.pool-size: 3` | | Shared database settings matching your Paper servers. Read-only (`SELECT`) unless `admin.enable: true`. |
| `redis` | `enable: false`, `prefix: xaliplaytime` | | Optional Redis sync so `/xaliplaytimev` alerts Paper servers, and quits or admin edits clear Velocity's cached XaliStaff values (periodic saves do not publish). |
