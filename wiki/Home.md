# XaliPlaytime

**XaliPlaytime** tracks real playtime and AFK time on **Paper** and **Folia** servers. Players can check their stats and climb daily, weekly, monthly, or yearly leaderboards. Admins get fair rankings because AFK machines count as AFK, and totals never need to be wiped.

An optional **Velocity** plugin reads the same shared database. It adds network dashboards to [Plan (Player Analytics)](https://github.com/plan-player-analytics/Plan), sends `{playtime-*}` stats to XaliStaff, and adds proxy console commands. Plugins like [XaliRefer](https://wiki.xalitoria.com/xali-refer/) also read active playtime through its public Java API.

## Features

- **Active vs. AFK tracking** — Only real gameplay counts as active time. Water pools, minecart loops, jump bots, and auto-clickers are caught and counted as AFK instead.
- **No-reset leaderboards** — Playtime saves in 15-minute time slots per server. Daily, weekly, monthly, yearly, rolling, and all-time boards calculate on their own using your time zone and week start day.
- **Multi-server Velocity support** — Each Paper server saves into one shared MariaDB or MySQL database. The optional Velocity plugin combines those totals for Plan, XaliStaff, and proxy admin commands.
- **Plan web dashboards** — Adds a **XaliPlaytime** section to Plan player, server, and network pages showing active and AFK totals, daily tables, and top players.
- **Server integrations** — Works with PlaceholderAPI (`%xplaytime_...%`), [XaliMenu](https://wiki.xalitoria.com/xali-menu/) GUIs, LuckPerms offline leaderboard exemptions, PremiumVanish and SuperVanish, optional Redis sync, and outgoing or incoming HTTP webhooks.
- **Public Java API** — Exposes `XaliPlaytimeApi` (`net.xalitoria.playtime:api`) so other plugins can read live playtime, check leaderboards, or react when active time is saved.

## Requirements

| Software | Required | Role |
|---|---|---|
| [Paper](https://papermc.io/downloads/paper) or [Folia](https://papermc.io/software/folia) 26.x (Java 25) | Yes | Runs `xali-playtime-<version>-paper.jar` (Folia-safe). |
| MariaDB or MySQL | Multi-server networks | Shared database for multiple Paper servers and Velocity. Single servers use SQLite. |
| [Velocity](https://papermc.io/downloads/velocity) 4 | Optional | Runs `xali-playtime-<version>-velocity.jar` for Plan network pages, XaliStaff values, and `/xaliplaytimev`. |
| [PlaceholderAPI](https://hangar.papermc.io/HelpChat/PlaceholderAPI) | Optional | Provides `%xplaytime_...%` placeholders. |
| [Plan (Player Analytics)](https://github.com/plan-player-analytics/Plan) | Optional | Adds active and AFK playtime sections to player, server, and network pages. |
| [LuckPerms](https://luckperms.net/download) | Optional | Checks `xaliplaytime.leaderboard.exempt` for offline players when leaderboards refresh. |
| [XaliMenu](https://wiki.xalitoria.com/xali-menu/) | Optional | Adds ready-made GUI menus (`xaliplaytime:playtime`, `xaliplaytime:top`, `xaliplaytime:servers`) and menu addons. |
| [PremiumVanish](https://www.spigotmc.org/resources/premiumvanish-stay-hidden-bungee-velocity-support.14404/) / [SuperVanish](https://www.spigotmc.org/resources/supervanish-be-invisible.1331/) | Optional | Hides vanished staff in tab completion, live AFK stats, menus, and the `/playtime/online` and `/playtime/stats` webhooks (not `/playtime/player`). |
| XaliStaff (Velocity) | Optional | Shows network and per-server `{playtime-*}` values in `modules.yml`. |
| Redis | Optional | An optional fast shared memory server. Tells other servers right away when playtime changes (on player quit or admin edits) and shares language files. |

## Quick Start

1. Download `xali-playtime-<version>-paper.jar` from [Releases](https://github.com/Xalitoria/xali-playtime/releases) and drop it into `plugins/`.
2. Start your server once to create `plugins/XaliPlaytime/config.yml` and `plugins/XaliPlaytime/language/en-us.yml`.
3. Set your server name and time zone, then run `/playtime admin reload`. Restart only if you changed `server-name`, `database.table-prefix`, or `plan.enable`:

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

4. Join the server and try these commands in game:

   - Check your active and AFK playtime: `/playtime`
   - See this week's most active players: `/playtime top week`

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
- **License**: The plugin is licensed under **GPL-3.0-or-later**. The public API (`net.xalitoria.playtime:api`) is licensed under **MPL-2.0**.
- **Maven Repository**: [maven.xali.host/releases](https://maven.xali.host/releases) (`net.xalitoria.playtime:api`)
- **Documentation**: [PaperMC Docs](https://docs.papermc.io/paper/), [Velocity Docs](https://docs.papermc.io/velocity/), [PlaceholderAPI Wiki](https://wiki.placeholderapi.com/), [LuckPerms Wiki](https://luckperms.net/wiki), [Plan Wiki](https://github.com/plan-player-analytics/Plan/wiki)
