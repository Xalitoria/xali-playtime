# XaliPlaytime

**XaliPlaytime** tracks active player playtime on Paper, Folia, and Velocity networks while pausing when players go AFK (idle). It supports rolling daily, weekly, monthly, and all-time leaderboards, XaliMenu GUIs, Plan web charts, webhooks, and a Java API (used by XaliRefer).

**AI assistance:** We use AI to help write code, tests, and docs. A human carefully reviews and tests everything before release.

> [!WARNING]
> **0.x.x — Early Development:** XaliPlaytime is on `0.4.4` and in active development. Configs, commands, APIs, and saved data can change between minor updates. Back up your server and check the release notes or commit log before updating.

## Documentation

Read the full guides on the **[Xalitoria Wiki](https://wiki.xalitoria.com/xali-playtime/)**, or browse the Markdown sources in [`wiki/`](wiki/):

- [Home](wiki/Home.md) — overview and quick start
- [Installation](wiki/Installation.md) — Paper, Folia, and Velocity setup
- [Configuration](wiki/Configuration.md) — `config.yml`, AFK detection, database, and webhooks
- [Leaderboards and Periods](wiki/Leaderboards-and-Periods.md) — rolling periods, snapshots, and XaliMenu leaderboards
- [Network and Plan](wiki/Network-and-Plan.md) — Velocity relay, Redis sync, and Plan analytics
- [Commands and Permissions](wiki/Commands-and-Permissions.md) — commands, aliases, and permission nodes
- [Placeholders](wiki/Placeholders.md) — PlaceholderAPI (`%xplaytime_...%`) and language placeholders
- [Public API](wiki/Public-API.md) — `net.xalitoria.playtime:api` (`0.4.4`, `MPL-2.0`)
- [Troubleshooting](wiki/Troubleshooting.md) — common fixes and diagnostics

## Features

- **Active playtime tracking:** pauses automatically when a player goes AFK using movement, chat, and interaction signals.
- **Event-backed leaderboards:** accurate daily, weekly, monthly, and all-time rankings without resettable counters.
- **Network-ready:** syncs across Paper/Folia servers via Velocity and shared SQL (SQLite or MariaDB/MySQL/PostgreSQL) with optional Redis.
- **Analytics and GUIs:** ships Plan web tables/charts, XaliMenu leaderboard menus, and signed HTTP webhooks.

## Requirements

- **Server:** Paper or Folia `26.2+` on **Java 25** (Velocity `4.x` optional for network sync).
- **Optional integrations:** PlaceholderAPI, XaliMenu, Plan, LuckPerms, XaliStaff, PremiumVanish, SuperVanish.

## Public API

Add `net.xalitoria.playtime:api:0.4.4` as `compileOnly` (never shade it). See [Public API](wiki/Public-API.md).

## Building

From the workspace root (see [`../README.md`](../README.md)):

```console
user $ scripts/xali build playtime --jar
```

Paper and Velocity jars are written to `build/libs/playtime/`.

## License

Copyright (C) 2026 Xalitoria. Licensed under the **GNU General Public License v3.0 or later** (`GPL-3.0-or-later`), see [`LICENSE`](LICENSE). The `api` module is licensed under the **Mozilla Public License Version 2.0** (`MPL-2.0`), see [`api/LICENSE`](api/LICENSE).
