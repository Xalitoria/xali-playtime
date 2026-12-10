# XaliPlaytime

**XaliPlaytime** tracks active and AFK playtime on **Paper** and **Folia** servers. It separates genuine gameplay from AFK machines, stores totals and 15-minute UTC history slots in SQLite, MariaDB, or MySQL, and computes calendar and rolling leaderboards without periodic resets.

An optional **Velocity** companion plugin reads the shared database to populate [Plan (Player Analytics)](https://github.com/plan-player-analytics/Plan) network pages, expose `{playtime-*}` values to XaliStaff, and provide proxy console administration. Other plugins such as [XaliRefer](https://github.com/Xalitoria/xali-refer) read playtime data through a pure Java/Bukkit API.

## Features

- **Active vs. AFK tracking** — Credits active time only during real gameplay (movement input, camera turns, chat, commands, block changes, interactions, inventory actions). Windowed variety and radius checks classify water streams, minecart loops, jump bots, and auto-clickers as AFK time.
- **Timestamped leaderboards** — Records time in 15-minute UTC slots (`timeline.at`) per server. Calendar (`day`, `week`, `month`, `year`), rolling (`rolling_day`, `rolling_week`, `rolling_month`, `rolling_year`), and all-time (`all`) leaderboards calculate directly from stored slots with configurable time zones and week start days.
- **Velocity network aggregation** — Backend servers write additively to a shared MariaDB or MySQL database under their own `server-name`. The Velocity plugin aggregates those records for Plan, XaliStaff, and `/xaliplaytimev`.
- **Plan integration** — Adds a **XaliPlaytime** card to Plan player, server, and network pages with active/AFK totals, daily tables, per-server breakdowns, and top active players.
- **Server integrations** — Supports PlaceholderAPI (`%xplaytime_...%`), XaliMenu (`xaliplaytime:playtime`, `xaliplaytime:top`, `xaliplaytime:servers`, plus catalogs, actions, conditions, completers, and activators), LuckPerms offline exemption checks, PremiumVanish/SuperVanish, optional Redis sync, and authenticated outgoing/incoming HTTP webhooks.
- **Public API** — Registers `XaliPlaytimeApi` (`net.xalitoria.playtime:api`) in Bukkit's `ServicesManager` using JDK and Bukkit types only.

## Platform Overview

| Software | Required | Role |
|---|---|---|
| [Paper](https://papermc.io/downloads/paper) or [Folia](https://papermc.io/software/folia) 26.x (Java 25) | Yes | Runs `xali-playtime-<version>-paper.jar` (Folia-safe). |
| MariaDB or MySQL | Multi-server networks | Shared storage across backend servers and Velocity. Single servers use SQLite. |
| [Velocity](https://papermc.io/downloads/velocity) 4 | Optional | Runs `xali-playtime-<version>-velocity.jar` for Plan network pages, XaliStaff values, and `/xaliplaytimev`. |
| [PlaceholderAPI](https://hangar.papermc.io/HelpChat/PlaceholderAPI) | Optional | Provides `%xplaytime_...%` placeholders. |
| [Plan (Player Analytics)](https://github.com/plan-player-analytics/Plan) | Optional | Displays active and AFK playtime on player, server, and network dashboards. |
| [LuckPerms](https://luckperms.net/download) | Optional | Refreshes offline `xaliplaytime.leaderboard.exempt` status on each leaderboard refresh. |
| [XaliMenu](https://wiki.xalitoria.com/xali-menu/) | Optional | Provides GUI menus, catalogs, actions, conditions, completers, and activators. |
| [PremiumVanish](https://www.spigotmc.org/resources/premiumvanish-stay-hidden-bungee-velocity-support.14404/) / [SuperVanish](https://www.spigotmc.org/resources/supervanish-be-invisible.1331/) | Optional | Hides vanished staff in tab completion, live AFK/session stats, menus, and webhooks. |
| XaliStaff (Velocity) | Optional | Receives network and current-server `{playtime-*}` values for `modules.yml`. |
| Redis | Optional | Cross-server cache invalidation, live session resync, and shared language files. |

## Quick Start

1. Download `xali-playtime-<version>-paper.jar` from [Releases](https://github.com/Xalitoria/xali-playtime/releases) and place it in `plugins/`.
2. Start the server once to generate `plugins/XaliPlaytime/config.yml` and `plugins/XaliPlaytime/language/en-us.yml`.
3. Configure your server name and leaderboard time zone, then restart if you changed `database`:

**File:** `plugins/XaliPlaytime/config.yml`
```yaml
server-name: "survival"

database:
  type: sqlite                 # Use mariadb or mysql across multiple servers

leaderboard:
  time-zone: "America/New_York"
  week-starts-on: "MONDAY"

proxy:
  enabled: false               # Set true on multi-server Velocity networks
```

4. Verify live tracking and leaderboards in game:

```text
/playtime                      # Check your active and AFK time
/playtime top week             # View this week's active leaderboard
```

> [!TIP]
> Set `leaderboard.time-zone` in `plugins/XaliPlaytime/config.yml` (for example, `America/New_York` or `Europe/London`) so daily and weekly leaderboards roll over at local midnight.

## Wiki Pages

| Page | Contents |
|---|---|
| [Installation](Installation) | Requirements, Paper and Velocity installation, SQLite/MariaDB/MySQL setup, and building from source. |
| [Configuration](Configuration) | Example configs and complete reference for Paper `config.yml`, language files, and Velocity `config.yml`. |
| [Leaderboards and Periods](Leaderboards-and-Periods) | Calendar vs. rolling periods, 15-minute UTC slots, time zones, week boundaries, ties, and exemptions. |
| [Network and Plan](Network-and-Plan) | Multi-server database setup, Redis sync, Velocity `/xaliplaytimev`, Plan pages, XaliStaff, and XaliRefer. |
| [Commands and Permissions](Commands-and-Permissions) | Common command examples, Paper and Velocity command tables, permission nodes, and LuckPerms setup. |
| [Placeholders](Placeholders) | Scoreboard, hologram, and chat examples, plus the full `%xplaytime_...%` and message placeholder reference. |
| [Public API](Public-API) | Gradle/Maven setup, `XaliPlaytimeApi` reference, Kotlin and Java examples, and Folia threading rules. |
| [Troubleshooting](Troubleshooting) | Problem/Fix entries for AFK filtering, leaderboards, time zones, network totals, Plan, and databases. |

## External Resources

- **GitHub**: [Xalitoria/xali-playtime](https://github.com/Xalitoria/xali-playtime) ([Releases](https://github.com/Xalitoria/xali-playtime/releases), [Issues](https://github.com/Xalitoria/xali-playtime/issues), [License](https://github.com/Xalitoria/xali-playtime/blob/main/LICENSE))
- **Maven Repository**: [maven.xali.host/releases](https://maven.xali.host/releases) (`net.xalitoria.playtime:api`)
- **Documentation**: [PaperMC Docs](https://docs.papermc.io/paper/), [Velocity Docs](https://docs.papermc.io/velocity/), [PlaceholderAPI Wiki](https://wiki.placeholderapi.com/), [LuckPerms Wiki](https://luckperms.net/wiki), [Plan Wiki](https://github.com/plan-player-analytics/Plan/wiki)
