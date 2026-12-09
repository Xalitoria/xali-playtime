# Installation

XaliPlaytime ships two runtime jars: a **Paper/Folia** plugin that tracks players and writes to the database, and an optional **Velocity** companion plugin that aggregates servers for Plan, XaliStaff, and proxy-level administration.

## Requirements

| Software | Needed | Purpose |
|---|---|---|
| Paper or Folia 26.x | Yes | Game server (`api-version: 26.2`, `folia-supported: true`). Requires **Java 25**. |
| MariaDB or MySQL | Multi-server networks | Shared database across backend servers and the proxy. Single servers default to SQLite. |
| Velocity 4 | Optional | Runs the proxy jar (`xaliplaytime`) for Plan network pages, XaliStaff `{playtime-*}` values, or `/xaliplaytimev`. |
| PlaceholderAPI | Optional | Registers `%xplaytime_...%` placeholders. Loads before XaliPlaytime. |
| Plan (Player Analytics) | Optional | Adds active/AFK playtime cards to player, server, and network dashboards. Hooked dynamically regardless of load order. |
| LuckPerms | Optional | Evaluates `xaliplaytime.leaderboard.exempt` for offline players at every leaderboard refresh. |
| XaliMenu | Optional | Registers shipped GUI menus (`xaliplaytime:playtime`, `xaliplaytime:top`, `xaliplaytime:servers`) and addon catalogs/actions/conditions/activators. |
| PremiumVanish / SuperVanish | Optional | Respects staff vanish in tab completion, live AFK/session stats, XaliMenu catalogs, and webhooks (falls back to `"vanished"` metadata + `Player.canSee`). |
| XaliStaff (Velocity) | Optional | Displays network and per-server `{playtime-*}` values in XaliStaff `modules.yml`. |
| Redis | Optional | Immediate cross-server cache invalidation, live session resyncs, and shared language files. |

> [!NOTE]
> XaliPlaytime uses Paper's plugin library loader (`loader.json`) to download runtime libraries (such as Exposed, `xalicraft-util`, and database/Redis helpers) on startup. Ensure the server has internet access on first launch or a pre-populated `libraries/` directory.

## Modules & Artifacts

| Artifact | Module | Description |
|---|---|---|
| `xali-playtime-<version>-paper.jar` | `playtime/paper` | Paper/Folia plugin (`mc.xalitoria.playtime.paper`). Bundles `playtime/api` and `playtime/common`. |
| `xali-playtime-<version>-velocity.jar` | `playtime/velocity` | Velocity proxy plugin (`mc.xalitoria.playtime.velocity`). Bundles `playtime/common`. |
| `net.xalitoria.playtime:api` | `playtime/api` | Compile-only Java/Bukkit API for third-party plugins. Never shaded into dependent plugins. |

## Installing on Paper / Folia

1. Download `xali-playtime-<version>-paper.jar` from [Releases](https://github.com/Xalitoria/xali-playtime/releases) or build it from source.
2. Drop the jar into your server's `plugins/` directory.
3. Start the server. On first launch, XaliPlaytime generates:
   - `plugins/XaliPlaytime/config.yml`
   - `plugins/XaliPlaytime/language/en-us.yml`
   - `plugins/XaliPlaytime/xaliplaytime.db` (when using default SQLite)
   - `plugins/XaliPlaytime/menus/{playtime,top,servers}.conf` (when XaliMenu is installed and `menu.write-menus: true`)
4. Review `plugins/XaliPlaytime/config.yml` (see [Configuration](Configuration)) and run `/playtime admin reload`—or restart the server if you changed `server-name`, `database.table-prefix`, or `plan.*`.

> [!TIP]
> XaliPlaytime automatically imports each player's existing Minecraft `PLAY_ONE_MINUTE` statistic (the same statistic EssentialsX `/playtime` uses) once on their first join when `import.enable: true`. To bulk-import offline players before they return, run `/xaliplaytime admin import-essentials` from the server console.

## Database Setup

XaliPlaytime creates and manages five tables under `database.table-prefix` (default `xaliplaytime_`):

| Table | Purpose |
|---|---|
| `<prefix>player` | Player UUID, last known name, lowercase name index, `first_seen`, and `last_seen` (UTC epoch ms). |
| `<prefix>playtime` | Whole-network cumulative `active`, `afk`, and `connected` milliseconds plus `joins` count. |
| `<prefix>timeline` | Per-`(player, at, server)` 15-minute UTC slots storing `active`, `afk`, and `connected` milliseconds. |
| `<prefix>server` | Shared `server -> display_name` mappings published by each server's `server-display-name`. |
| `<prefix>exempt` | Per-`(player, server)` records for players carrying `xaliplaytime.leaderboard.exempt`. |

### Single Server (SQLite)

No extra setup is needed. The default configuration uses `plugins/XaliPlaytime/xaliplaytime.db`:

```yaml
database:
  type: sqlite
  table-prefix: xaliplaytime_
  sqlite:
    filename: xaliplaytime.db
```

### Multi-Server Network (MariaDB / MySQL)

1. Create a database and user on your MariaDB or MySQL server:

```sql
CREATE DATABASE xaliplaytime CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE USER 'xaliplaytime'@'%' IDENTIFIED BY 'change-me';
GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, INDEX, ALTER ON xaliplaytime.* TO 'xaliplaytime'@'%';
FLUSH PRIVILEGES;
```

2. Configure the same `database` section on every Paper server:

```yaml
server-name: survival
server-display-name: "Survival"
proxy:
  enabled: true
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
```

> [!WARNING]
> Always set `database.type: mariadb` when connecting to **MariaDB**. The MySQL Connector/J driver queries `INFORMATION_SCHEMA` columns that MariaDB 11 does not expose and fails schema inspection.

## Installing on Velocity (Proxy Setup)

The Velocity plugin tracks nothing itself; it reads the shared MariaDB/MySQL database that your Paper servers write to.

1. Place `xali-playtime-<version>-velocity.jar` into your Velocity proxy's `plugins/` folder.
2. Start the proxy once to generate `plugins/xaliplaytime/config.yml`.
3. Configure `database` with the exact same `type`, `table-prefix`, host, database name, and credentials (a `SELECT`-only database user is sufficient unless you set `admin.enable: true`).
4. Match `time-zone` and `week-starts-on` to your Paper servers' `leaderboard.time-zone` and `leaderboard.week-starts-on` so Plan and XaliStaff numbers agree.
5. Restart the proxy.

> [!NOTE]
> The Velocity plugin stays idle if Plan is not loaded (or `plan.enable: false`), XaliStaff is not loaded (or `staff.enable: false`), and `admin.enable` is `false`. It also cannot aggregate SQLite files stored locally on backend servers.

See [Network and Plan](Network-and-Plan) for full multi-server, Redis, Plan, and XaliStaff setup details.

## Building from Source

XaliPlaytime is built with **Gradle** and **Java 25**.

```console
user $ git clone https://github.com/Xalitoria/xali-playtime.git
user $ cd xali-playtime
user $ ./gradlew :paper:shadowJar :velocity:shadowJar
```

When building inside the multi-repo Xali workspace root, include the `:playtime` prefix:

```console
user $ ./gradlew :playtime:paper:shadowJar :playtime:velocity:shadowJar
```

Built jars appear under `build/libs/` (or `build/libs/playtime/` in the workspace):

- `xali-playtime-<version>-paper.jar`
- `xali-playtime-<version>-velocity.jar`

To run the unit test suites without starting a Minecraft server:

```console
user $ ./gradlew :playtime:paper:test :playtime:common:test :playtime:velocity:test
```

## Removal

Delete the jar from `plugins/`. Your configuration directory (`plugins/XaliPlaytime/` on Paper, `plugins/xaliplaytime/` on Velocity) and database tables (`<prefix>player`, `<prefix>playtime`, `<prefix>timeline`, `<prefix>server`, `<prefix>exempt`) remain untouched so data is preserved if you reinstall later.
