# Installation

To install XaliPlaytime, put the Paper jar on each game server. On a multi-server Velocity network, you can also add the optional Velocity jar for network dashboards and proxy commands.

- `xali-playtime-<version>-paper.jar` — Installs on Paper or Folia to track players and save playtime.
- `xali-playtime-<version>-velocity.jar` — Optional proxy jar for Velocity. It reads the shared database for Plan network pages, XaliStaff stats, and proxy admin commands.

## Requirements

| Software | Required | Purpose |
|---|---|---|
| [Paper](https://papermc.io/downloads/paper) or [Folia](https://papermc.io/software/folia) 26.x | Yes | Game server (`api-version: 26.2`, Folia-safe). Requires **Java 25**. |
| MariaDB or MySQL | Multi-server networks | Shared database for multiple Paper servers and Velocity. Single servers use SQLite by default. |
| [Velocity](https://papermc.io/downloads/velocity) 4 | Optional | Runs the Velocity jar for Plan network pages, XaliStaff `{playtime-*}`, or `/xaliplaytimev`. |
| [PlaceholderAPI](https://hangar.papermc.io/HelpChat/PlaceholderAPI) | Optional | Adds `%xplaytime_...%` placeholders. Loads before XaliPlaytime. |
| [Plan (Player Analytics)](https://github.com/plan-player-analytics/Plan) | Optional | Adds active and AFK playtime sections to player, server, and network dashboards. |
| [LuckPerms](https://luckperms.net/download) | Optional | Checks `xaliplaytime.leaderboard.exempt` for offline players when leaderboards refresh. |
| [XaliMenu](https://wiki.xalitoria.com/xali-menu/) | Optional | Registers default menus (`xaliplaytime:playtime`, `xaliplaytime:top`, `xaliplaytime:servers`) and menu addons. |
| [PremiumVanish](https://www.spigotmc.org/resources/premiumvanish-stay-hidden-bungee-velocity-support.14404/) / [SuperVanish](https://www.spigotmc.org/resources/supervanish-be-invisible.1331/) | Optional | Hides vanished staff in tab completion, live AFK stats, XaliMenu lists, and the `/playtime/online` and `/playtime/stats` webhooks (not `/playtime/player`). |
| XaliStaff (Velocity) | Optional | Shows network and current-server `{playtime-*}` values in XaliStaff `modules.yml`. |
| Redis | Optional | An optional fast shared memory server. Tells other servers right away when playtime changes (on player quit or admin edits) and shares language files. |

> [!NOTE]
> XaliPlaytime downloads its helper libraries automatically on first startup using Paper's library loader. Make sure the server has internet access on first boot, or copy the `libraries/` folder from another server that already downloaded the files.

## Plugin Jars and API

| Artifact | Module | Description |
|---|---|---|
| `xali-playtime-<version>-paper.jar` | `playtime/paper` | Paper and Folia plugin. Ready to drop into `plugins/`. |
| `xali-playtime-<version>-velocity.jar` | `playtime/velocity` | Optional Velocity proxy plugin. Ready to drop into Velocity's `plugins/`. |
| `net.xalitoria.playtime:api` | `playtime/api` | Compile-only Java API for developers (MPL-2.0). Never bundle it inside another plugin jar. |

## Installing on Paper or Folia

1. Download `xali-playtime-<version>-paper.jar` from [Releases](https://github.com/Xalitoria/xali-playtime/releases) or build it from source.
2. Drop the jar into your server's `plugins/` folder.
3. Start the server once. First launch creates:
   - `plugins/XaliPlaytime/config.yml`
   - `plugins/XaliPlaytime/language/en-us.yml`
   - `plugins/XaliPlaytime/xaliplaytime.db` (default SQLite database)
   - `plugins/XaliPlaytime/menus/{playtime,top,servers}.conf` (when XaliMenu is installed and `menu.write-menus: true`)
4. Edit `plugins/XaliPlaytime/config.yml` (see [Configuration](Configuration)) and run `/playtime admin reload`. Restart only if you changed `server-name`, `database.table-prefix`, or `plan.enable` (`plan.days` reloads without a restart).

> [!TIP]
> With `import.enable: true`, XaliPlaytime copies each player's built-in Minecraft playtime once on their first join (the same stat EssentialsX uses). To import offline players all at once, run `xaliplaytime admin import-essentials` in the console to preview, then `xaliplaytime admin import-essentials confirm`.

## Database Setup

XaliPlaytime creates five tables automatically under `database.table-prefix` (default `xaliplaytime_`). They store player profiles, network totals, 15-minute server history slots, server display names, and leaderboard exemptions.

### Single Server (SQLite)

Single servers work out of the box using a local SQLite file at `plugins/XaliPlaytime/xaliplaytime.db`:

**File:** `plugins/XaliPlaytime/config.yml`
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

2. Point every Paper server at that database and give each server its own unique `server-name`:

   **File:** `plugins/XaliPlaytime/config.yml`
   ```yaml
   server-name: survival           # Unique ID per server (match velocity.toml)
   server-display-name: "Survival"

   proxy:
     enabled: true                 # Separates local-server and whole-network stats

   database:
     type: mariadb                 # mariadb, mysql, or postgresql (postgres)
     table-prefix: xaliplaytime_
     remote:
       host: 127.0.0.1
       port: 3306
       database: xaliplaytime
       username: xaliplaytime
       password: "change-me"
       use-ssl: false
       pool-size: 10
   ```

> [!WARNING]
> Always set `database.type: mariadb` when connecting to **MariaDB**. Using `mysql` on MariaDB 11 causes a startup error because the MySQL driver expects MySQL-only columns.

## Installing on Velocity

The Velocity plugin does not track players directly. Instead, it reads the shared MariaDB or MySQL database written by your Paper servers.

1. Copy `xali-playtime-<version>-velocity.jar` into Velocity's `plugins/` folder.
2. Start Velocity once to create `plugins/xaliplaytime/config.yml`.
3. Match `database`, `time-zone`, and `week-starts-on` to your Paper servers:

   **File:** `plugins/xaliplaytime/config.yml`
   ```yaml
   time-zone: "America/New_York"   # Match Paper's leaderboard.time-zone
   week-starts-on: monday          # Match Paper's leaderboard.week-starts-on

   plan:
     enable: true
     days: 7
     top: 10

   staff:
     enable: true

   admin:
     enable: false                 # Set true to allow console /xaliplaytimev commands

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
   ```

4. Start at least one Paper server first so the database tables get created, then restart Velocity.

> [!NOTE]
> A `SELECT`-only database user is enough for Velocity unless `admin.enable: true`. The proxy plugin stays idle if Plan, XaliStaff, and `admin.enable` are all off or missing. Velocity cannot read local SQLite files on backend servers.

See [Network and Plan](Network-and-Plan) for Redis sync, Plan dashboards, XaliStaff values, and `/xaliplaytimev`.

## Building from Source

Building requires **Gradle** and **Java 25**:

```bash
git clone https://github.com/Xalitoria/xali-playtime.git
cd xali-playtime
./gradlew :paper:shadowJar :velocity:shadowJar
```

Output jars:

- `build/libs/xali-playtime-<version>-paper.jar`
- `build/libs/xali-playtime-<version>-velocity.jar`

Run unit tests without a Minecraft server:

```bash
./gradlew test
```

## Uninstalling

Delete the jar from `plugins/`. Your config folder (`plugins/XaliPlaytime/` on Paper, `plugins/xaliplaytime/` on Velocity) and database tables stay safe in case you reinstall later.
