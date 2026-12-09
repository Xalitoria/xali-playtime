# XaliPlaytime Wiki

**XaliPlaytime** tracks how long players are genuinely playing on **Paper** and **Folia** servers, separating **active** time from **AFK** time and filtering out common AFK machines. It stores totals and 15-minute timestamped activity slots in SQLite, MariaDB, or MySQL, powers calendar and rolling leaderboards, adds [Plan (Player Analytics)](https://github.com/plan-player-analytics/Plan) pages, aggregates multi-server networks through a **Velocity** companion plugin, and exposes a pure Java/Bukkit API used by plugins such as [XaliRefer](https://github.com/Xalitoria/xali-refer).

## Key Features

- **Active vs. AFK tracking** — Counts active time only while a player shows real signs of play (movement keys, camera rotation, chat, commands, building, interactions, inventory actions). Uses windowed variety and movement-radius checks to classify water streams, minecart loops, jump bots, and auto-clickers as AFK time rather than active time.
- **Timestamped leaderboards** — Records earned time in 15-minute UTC slots (`timeline.at`) per server, enabling calendar (`day`, `week`, `month`, `year`), rolling (`rolling_day`, `rolling_week`, `rolling_month`, `rolling_year`), and all-time (`all`) rankings with configurable time zones and week start days—with zero periodic resets.
- **Velocity network aggregation** — Backend servers write to a shared MariaDB or MySQL database under their own `server-name`. The Velocity plugin reads that shared database to render network-wide Plan pages, expose `{playtime-*}` values to XaliStaff, and provide console server-management commands (`servers`, `reset`, `purge`, `merge`).
- **Plan integration** — Adds a **XaliPlaytime** card to Plan's player, server, and (with Velocity) network pages, showing active vs. AFK breakdowns, daily tables, per-server tables, and top active players.
- **Ecosystem integrations** — Ships PlaceholderAPI (`%xplaytime_...%`), XaliMenu (`xaliplaytime:playtime`, `xaliplaytime:top`, `xaliplaytime:servers` plus catalogs, actions, conditions, completers, and activators), LuckPerms offline leaderboard-exemption checks, PremiumVanish/SuperVanish respect, optional Redis cross-server sync, and authenticated outgoing/incoming HTTP webhooks.
- **Public API** — Exposes `XaliPlaytimeApi` (`net.xalitoria.playtime:api`) via Bukkit's `ServicesManager` using JDK and Bukkit types only, powering plugins like XaliRefer's active-playtime referral requirements.

## Platform & Dependency Summary

| Software | Required | Role |
|---|---|---|
| Paper or Folia 26.x (Java 25) | Yes | Runs `xali-playtime-<version>-paper.jar` (fully Folia-safe). |
| MariaDB or MySQL | Multi-server networks | Shared database across servers and Velocity. Single servers can use SQLite. |
| Velocity 4 | Optional | Runs `xali-playtime-<version>-velocity.jar` for Plan network pages, XaliStaff values, and `/xaliplaytimev`. |
| PlaceholderAPI | Optional | Provides `%xplaytime_...%` placeholders. |
| Plan (Player Analytics) | Optional | Displays active/AFK playtime on player, server, and network dashboards. |
| LuckPerms | Optional | Refreshes offline `xaliplaytime.leaderboard.exempt` status on each leaderboard refresh. |
| XaliMenu | Optional | Enables interactive GUI menus, catalogs, actions, conditions, completers, and activators. |
| PremiumVanish / SuperVanish | Optional | Hides vanished staff in tab completions, live AFK/session stats, menus, and webhooks. |
| XaliStaff (Velocity) | Optional | Receives network and current-server `{playtime-*}` values for `modules.yml`. |
| Redis | Optional | Real-time cross-server cache invalidation, live session resyncs, and shared language files. |

## Quick Start

1. Download `xali-playtime-<version>-paper.jar` from [Releases](https://github.com/Xalitoria/xali-playtime/releases) (or build from source) and place it in your server's `plugins/` folder.
2. Start the server once to generate `plugins/XaliPlaytime/config.yml` and `plugins/XaliPlaytime/language/en-us.yml`.
3. For a single server, SQLite works out of the box and vanilla/EssentialsX playtime statistics import automatically on a player's first join.
4. For a multi-server network, configure a shared `mariadb` or `mysql` database, set a unique `server-name` and `proxy.enabled: true` on each Paper server, and install `xali-playtime-<version>-velocity.jar` on your Velocity proxy if you use Plan, XaliStaff, or `/xaliplaytimev`.
5. Run `/playtime` in-game to verify tracking, or `/playtime top` to view the leaderboard.

## Documentation Index

| Page | Description |
|---|---|
| [Installation](Installation) | Requirements, Paper and Velocity jar setup, SQLite/MariaDB/MySQL configuration, proxy setup, and building from source. |
| [Configuration](Configuration) | Complete reference for Paper `config.yml`, `language/<lang>.yml`, Velocity `config.yml`, AFK/anti-machine rules, database, XaliMenu, Redis, and webhooks. |
| [Leaderboards and Periods](Leaderboards-and-Periods) | How 15-minute `timeline.at` slots work, all 9 period types, time zones, week boundaries, cached snapshots, tie ranking, and exemptions. |
| [Network and Plan](Network-and-Plan) | Multi-server database sharing, Velocity aggregation, `/xaliplaytimev`, Plan server/network pages, XaliStaff values, and XaliRefer integration. |
| [Commands and Permissions](Commands-and-Permissions) | Every `/xaliplaytime` (`/playtime`) and `/xaliplaytimev` subcommand, console-only guards, aliases, and permission nodes. |
| [Placeholders](Placeholders) | Full `%xplaytime_...%` PlaceholderAPI reference, offline cache semantics, XaliStaff values, XaliMenu catalog variables, and internal message placeholders. |
| [Public API](Public-API) | Maven/Gradle setup, `XaliPlaytimeApi` method reference, data interfaces, Kotlin and Java examples, and Folia threading guidelines. |
| [Troubleshooting](Troubleshooting) | Diagnosing AFK machine false positives, timezone/week shifts, missing leaderboard entries, network total mismatches, Plan visibility, and database errors. |
