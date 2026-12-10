# Installation

XaliPlaytime provides two runtime jars:

- `xali-playtime-<version>-paper.jar` — Runs on Paper or Folia to track players and write to the database.
- `xali-playtime-<version>-velocity.jar` — Optional Velocity plugin that reads the shared database for Plan network pages, XaliStaff values, and proxy administration.

## Requirements

| Software | Required | Purpose |
|---|---|---|
| [Paper](https://papermc.io/downloads/paper) or [Folia](https://papermc.io/software/folia) 26.x | Yes | Game server (`api-version: 26.2`, `folia-supported: true`). Requires **Java 25**. |
| MariaDB or MySQL | Multi-server networks | Shared database across Paper servers and Velocity. Single servers default to SQLite. |
| [Velocity](https://papermc.io/downloads/velocity) 4 | Optional | Runs the proxy jar (`xaliplaytime`) for Plan network pages, XaliStaff `{playtime-*}`, or `/xaliplaytimev`. |
| [PlaceholderAPI](https://hangar.papermc.io/HelpChat/PlaceholderAPI) | Optional | Registers `%xplaytime_...%` placeholders. Loads before XaliPlaytime. |
| [Plan (Player Analytics)](https://github.com/plan-player-analytics/Plan) | Optional | Adds active/AFK playtime cards to player, server, and network pages regardless of load order. |
| [LuckPerms](https://luckperms.net/download) | Optional | Evaluates `xaliplaytime.leaderboard.exempt` for offline players at every leaderboard refresh. |
| [XaliMenu](https://wiki.xalitoria.com/xali-menu/) | Optional | Registers default menus (`xaliplaytime:playtime`, `xaliplaytime:top`, `xaliplaytime:servers`) and addons. |
| [PremiumVanish](https://www.spigotmc.org/resources/premiumvanish-stay-hidden-bungee-velocity-support.14404/) / [SuperVanish](https://www.spigotmc.org/resources/supervanish-be-invisible.1331/) | Optional | Hides vanished staff in tab completion, live AFK/session stats, XaliMenu catalogs, and webhooks (falls back to `"vanished"` metadata + `Player.canSee`). |
| XaliStaff (Velocity) | Optional | Displays network and per-server `{playtime-*}` values in XaliStaff `modules.yml`. |
| Redis | Optional | Immediate cross-server cache invalidation, live session resyncs, and shared language files. |

> [!NOTE]
> XaliPlaytime uses Paper's plugin library loader (`loader.json`) to download runtime libraries (Exposed, `xalicraft-util`, database and Redis helpers) on startup. Ensure internet access on first boot or provide a pre-populated `libraries/` directory.

## Plugin Jars and API

| Artifact | Module | Description |
|---|---|---|
| `xali-playtime-<version>-paper.jar` | `playtime/paper` | Paper/Folia plugin (`mc.xalitoria.playtime.paper`). Bundles `playtime/api` and `playtime/common`. |
| `xali-playtime-<version>-velocity.jar` | `playtime/velocity` | Velocity plugin (`mc.xalitoria.playtime.velocity`). Bundles `playtime/common`. |
| `net.xalitoria.playtime:api` | `playtime/api` | Compile-only Java/Bukkit API for third-party plugins. Do not shade into dependent jars. |

## Installing on Paper or Folia

1. Download `xali-playtime-<version>-paper.jar` from [Releases](https://github.com/Xalitoria/xali-playtime/releases) or build from source.
2. Copy the jar into `plugins/`.
3. Start the server. First launch creates:
   - `plugins/XaliPlaytime/config.yml`
   - `plugins/XaliPlaytime/language/en-us.yml`
   - `plugins/XaliPlaytime/xaliplaytime.db` (default SQLite database)
   - `plugins/XaliPlaytime/menus/{playtime,top,servers}.conf` (when XaliMenu is present and `menu.write-menus: true`)
4. Edit `plugins/XaliPlaytime/config.yml` (see [Configuration](Configuration)) and run `/playtime admin reload`. Restart the server after changing `server-name`, `database.table-prefix`, or `plan.*`.

> [!TIP]
> When `import.enable: true`, XaliPlaytime imports each player's Minecraft `PLAY_ONE_MINUTE` statistic (the same statistic EssentialsX `/playtime` reads) once on first join. To bulk-import offline players beforehand, run `xaliplaytime admin import-essentials` in the server console to preview, then `xaliplaytime admin import-essentials confirm` to import.

## Database Setup

### Database Tables

XaliPlaytime creates five tables under `database.table-prefix` (default `xaliplaytime_`):

| Table | Contents |
|---|---|
| `<prefix>player` | Player UUID, last username, lowercase name index, `first_seen`, and `last_seen` (UTC epoch ms). |
| `<prefix>playtime` | Whole-network cumulative `active`, `afk`, and `connected` milliseconds plus `joins`. |
| `<prefix>timeline` | Per-`(player, at, server)` 15-minute UTC slots storing `active`, `afk`, and `connected` milliseconds. |
| `<prefix>server` | Shared `server -> display_name` entries published by each server's `server-display-name`. |
| `<prefix>exempt` | Per-`(player, server)` entries for players with `xaliplaytime.leaderboard.exempt`. |

### Single Server (SQLite)

Default configuration stores data in `plugins/XaliPlaytime/xaliplaytime.db`.

**File:** `plugins/XaliPlaytime/config.yml`
```yaml
database:
  type: sqlite
  table-prefix: xaliplaytime_
  sqlite:
    filename: xaliplaytime.db
```

### Multi-Server Network (MariaDB or MySQL)

1. Create a database and user on the MariaDB or MySQL server:

```sql
CREATE DATABASE xaliplaytime CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE USER 'xaliplaytime'@'%' IDENTIFIED BY 'change-me';
GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, INDEX, ALTER ON xaliplaytime.* TO 'xaliplaytime'@'%';
FLUSH PRIVILEGES;
```

2. Configure the same `database` section on each Paper server with a unique `server-name`:

**File:** `plugins/XaliPlaytime/config.yml`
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
> Set `database.type: mariadb` when connecting to **MariaDB**. The MySQL Connector/J driver queries `INFORMATION_SCHEMA` columns absent in MariaDB 11 and fails on startup.

## Installing on Velocity

The Velocity plugin tracks no players directly. It reads the shared MariaDB or MySQL database populated by Paper servers.

1. Copy `xali-playtime-<version>-velocity.jar` into Velocity's `plugins/` directory.
2. Start Velocity once to generate `plugins/xaliplaytime/config.yml`.
3. Configure `database` with the same `type`, `table-prefix`, host, database name, and credentials used on Paper servers. A `SELECT`-only database user suffices unless `admin.enable: true`.
4. Match `time-zone` and `week-starts-on` to the Paper servers' `leaderboard.time-zone` and `leaderboard.week-starts-on`.
5. Start at least one Paper server first to create the database tables, then restart Velocity.

> [!NOTE]
> The Velocity plugin remains idle if Plan is absent or disabled (`plan.enable: false`), XaliStaff is absent or disabled (`staff.enable: false`), and `admin.enable: false`. It cannot read SQLite files stored locally on backend servers.

See [Network and Plan](Network-and-Plan) for Redis, Plan, XaliStaff, and `/xaliplaytimev` details.

## Building from Source

Building requires **Gradle** and **Java 25**:

```console
user $ git clone https://github.com/Xalitoria/xali-playtime.git
user $ cd xali-playtime
user $ ./gradlew :paper:shadowJar :velocity:shadowJar
```

Output jars:

- `paper/build/libs/xali-playtime-<version>-paper.jar`
- `velocity/build/libs/xali-playtime-<version>-velocity.jar`

Run unit tests without a Minecraft server:

```console
user $ ./gradlew test
```

## Uninstalling

Delete the jar from `plugins/`. Configuration directories (`plugins/XaliPlaytime/` on Paper, `plugins/xaliplaytime/` on Velocity) and database tables (`<prefix>player`, `<prefix>playtime`, `<prefix>timeline`, `<prefix>server`, `<prefix>exempt`) remain untouched.
