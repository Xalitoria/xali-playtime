# XaliPlaytime

**XaliPlaytime** tracks active and AFK playtime on **Paper** and **Folia** servers. It separates real gameplay from AFK machines, saves history in 15-minute slots, and builds daily, weekly, monthly, and yearly leaderboards without wiping totals.

An optional **Velocity** plugin reads the same database to add network pages to [Plan (Player Analytics)](https://github.com/plan-player-analytics/Plan), share `{playtime-*}` stats with XaliStaff, and run proxy admin commands. Plugins like [XaliRefer](https://wiki.xalitoria.com/xali-refer/) also read active playtime through its public Java API.

## Features

- **Active vs. AFK tracking** — Only real gameplay counts as active time. Water streams, minecart loops, jump bots, and auto-clickers are detected and counted as AFK instead.
- **No-reset leaderboards** — Playtime is saved in 15-minute slots per server. Daily, weekly, monthly, yearly, rolling, and all-time leaderboards calculate automatically with your own time zone and week start day.
- **Multi-server Velocity support** — Backend servers save their own playtime into one shared MariaDB or MySQL database. The optional Velocity plugin combines those numbers for Plan, XaliStaff, and proxy console commands.
- **Plan web dashboards** — Adds a **XaliPlaytime** card to Plan player, server, and network pages showing active and AFK totals, daily tables, and top players.
- **Server integrations** — Works with PlaceholderAPI (`%xplaytime_...%`), [XaliMenu](https://wiki.xalitoria.com/xali-menu/) GUIs, LuckPerms offline leaderboard exemptions, PremiumVanish and SuperVanish, optional Redis sync, and outgoing or incoming HTTP webhooks.
- **Public Java API** — Exposes `XaliPlaytimeApi` (`net.xalitoria.playtime:api`) so other plugins can read live playtime, check leaderboards, or react when active time is saved.

## Requirements

| Software | Required | Role |
|---|---|---|
| [Paper](https://papermc.io/downloads/paper) or [Folia](https://papermc.io/software/folia) 26.x (Java 25) | Yes | Runs `xali-playtime-<version>-paper.jar` (Folia-safe). |
| MariaDB or MySQL | Multi-server networks | Shared database for multiple Paper servers and Velocity. Single servers use SQLite. |
| [Velocity](https://papermc.io/downloads/velocity) 4 | Optional | Runs `xali-playtime-<version>-velocity.jar` for Plan network pages, XaliStaff values, and `/xaliplaytimev`. |
| [PlaceholderAPI](https://hangar.papermc.io/HelpChat/PlaceholderAPI) | Optional | Provides `%xplaytime_...%` placeholders. |
| [Plan (Player Analytics)](https://github.com/plan-player-analytics/Plan) | Optional | Shows active and AFK playtime on player, server, and network pages. |
| [LuckPerms](https://luckperms.net/download) | Optional | Checks `xaliplaytime.leaderboard.exempt` for offline players when leaderboards refresh. |
| [XaliMenu](https://wiki.xalitoria.com/xali-menu/) | Optional | Adds ready-made GUI menus (`xaliplaytime:playtime`, `xaliplaytime:top`, `xaliplaytime:servers`) and menu addons. |
| [PremiumVanish](https://www.spigotmc.org/resources/premiumvanish-stay-hidden-bungee-velocity-support.14404/) / [SuperVanish](https://www.spigotmc.org/resources/supervanish-be-invisible.1331/) | Optional | Hides vanished staff in tab completion, live AFK stats, menus, and the `/playtime/online` and `/playtime/stats` webhooks (not `/playtime/player`). |
| XaliStaff (Velocity) | Optional | Receives network and per-server `{playtime-*}` values for `modules.yml`. |
| Redis | Optional | Cache invalidation on player quit and admin edits, live session resyncs, and shared language files across servers. |

## Quick Start

1. Download `xali-playtime-<version>-paper.jar` from [Releases](https://github.com/Xalitoria/xali-playtime/releases) and place it in `plugins/`.
2. Start your server once to create `plugins/XaliPlaytime/config.yml` and `plugins/XaliPlaytime/language/en-us.yml`.
3. Set your server name and time zone, then restart if you changed the database settings:

   **File:** `plugins/XaliPlaytime/config.yml`
   ```yaml
   server-name: "survival"        # Unique ID for this server
   server-display-name: "Survival"

   database:
     type: sqlite                 # Change to mariadb or mysql on multi-server networks

   leaderboard:
     time-zone: "America/New_York" # Pick your server's local time zone
     week-starts-on: "monday"      # First day of the weekly leaderboard

   proxy:
     enabled: false               # Set to true when sharing a database on Velocity
   ```

4. Join the server and try the commands in game:

   ```text
   /playtime                      # Check your active and AFK playtime
   /playtime top week             # See this week's most active players
   ```

   **What you see in-game:**

   ```text
   XALIPLAYTIME > Alex
   - Active: 1 day, 4 hours, 12 minutes
   - AFK: 2 hours, 15 minutes
   - Total: 1 day, 6 hours, 27 minutes
   - Today: 42 minutes
   - Weekly: 6 hours, 15 minutes
   - Monthly: 18 hours, 30 minutes
   - Yearly: 1 day, 4 hours, 12 minutes
   - Position: #3
   Joined 14 times - First seen 2026-04-02
   ```

> [!TIP]
> Set `leaderboard.time-zone` in `plugins/XaliPlaytime/config.yml` (such as `America/New_York` or `Europe/London`) so daily and weekly boards reset at your local midnight.

## Documentation

| Page | Contents |
|---|---|
| [Installation](Installation) | Requirements, Paper and Velocity setup, SQLite/MariaDB/MySQL setup, and building from source. |
| [Configuration](Configuration) | Starter configs, AFK rules, menus, webhooks, language files, and Velocity settings. |
| [Leaderboards and Periods](Leaderboards-and-Periods) | Calendar vs. rolling periods, 15-minute slots, time zones, ties, and exemptions. |
| [Network and Plan](Network-and-Plan) | Multi-server database setup, Redis sync, Velocity `/xaliplaytimev`, Plan pages, XaliStaff, and XaliRefer. |
| [Commands and Permissions](Commands-and-Permissions) | Common examples, Paper and Velocity commands, permission nodes, and LuckPerms setup. |
| [Placeholders](Placeholders) | Scoreboard, hologram, chat, and XaliMenu examples, plus every `%xplaytime_...%` and message placeholder. |
| [Public API](Public-API) | Gradle and Maven setup, `XaliPlaytimeApi` reference, Kotlin and Java examples, and Folia threading rules. |
| [Troubleshooting](Troubleshooting) | Clear causes and fixes for AFK checks, leaderboards, time zones, network sync, Plan, and webhooks. |

## External Resources

- **GitHub**: [Xalitoria/xali-playtime](https://github.com/Xalitoria/xali-playtime) ([Releases](https://github.com/Xalitoria/xali-playtime/releases), [Issues](https://github.com/Xalitoria/xali-playtime/issues), [License](https://github.com/Xalitoria/xali-playtime/blob/main/LICENSE))
- **Maven Repository**: [maven.xali.host/releases](https://maven.xali.host/releases) (`net.xalitoria.playtime:api`)
- **Documentation**: [PaperMC Docs](https://docs.papermc.io/paper/), [Velocity Docs](https://docs.papermc.io/velocity/), [PlaceholderAPI Wiki](https://wiki.placeholderapi.com/), [LuckPerms Wiki](https://luckperms.net/wiki), [Plan Wiki](https://github.com/plan-player-analytics/Plan/wiki)
