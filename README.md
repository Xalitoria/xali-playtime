# XaliPlaytime

**XaliPlaytime** tracks how long players are genuinely playing on Paper and Folia. Standing in an AFK farm or leaving the game open does not count — only **active** playtime counts.

- **Tracks active, AFK, and connected time** in 15-minute database slots so nothing ever needs to be reset.
- **Ranks players automatically** across calendar days, weeks, months, years, rolling windows (24h, 7d, 30d, 365d), and all time.
- **Connects with your stack:** adds pages to [Plan](https://github.com/plan-player-analytics/Plan), provides interactive [XaliMenu](../menu/README.md) GUIs, exposes a Java API (used by [XaliRefer](../refer/README.md)), and includes a Velocity plugin for network-wide Plan totals and XaliStaff stats.

**AI assistance:** We use AI to help write code, tests, and docs. A human carefully reviews and tests everything before release.

> [!WARNING]
> **0.x.x versions can break things:** This project is still on a `0.x.x` version and in active development. Configs, commands, APIs, and saved data can change or break between updates, so always back up your server and check the release notes or recent commits before updating.

## Contents

- [Installation](#installation): [Requirements](#requirements), [Modules](#modules),
  [Building and installing](#building-and-installing), [Removal](#removal)
- [How time is counted](#how-time-is-counted)
- [Configuration](#configuration): [Files](#files), [config.yml](#configyml), [Messages](#messages), [Time from before the plugin](#time-from-before-the-plugin), [Database](#database), [Redis](#redis), [Webhooks](#webhooks)
- [Usage](#usage): [Commands](#commands), [Permissions](#permissions), [Placeholders](#placeholders), [XaliMenu](#xalimenu), [Plan](#plan),
  [Network](#network), [The API](#the-api)
- [Troubleshooting](#troubleshooting)
- [Development](#development)
- [See also](#see-also)
- [External resources](#external-resources)
- [License](#license)

## Installation

### Requirements

| Software | Needed | Purpose |
|---|---|---|
| Paper or Folia 26.x | Yes | The server. Java 25. |
| MariaDB or MySQL | For a network | The database that the servers share. SQLite is a file of one server. |
| PlaceholderAPI | No | The `%xplaytime_...%` placeholders. |
| LuckPerms | No | [Leaving offline players off the leaderboards](#leaving-players-off-the-leaderboards) as soon as the permission changes. |
| [XaliMenu](../menu/README.md) | No | Interactive menus (`xaliplaytime:playtime`, `xaliplaytime:top`, `xaliplaytime:servers`), catalogs, actions, conditions, completers, and activators. |
| PremiumVanish / SuperVanish | No | Staff vanish respect in tab completions, live AFK/session stats, XaliMenu online catalogs, and webhooks (falls back to `"vanished"` metadata + Bukkit `Player.canSee`). |
| Redis | No | Cross-server cache invalidation, live session resyncs on admin/proxy changes, and shared language files. |
| Velocity 4 | For a network page, XaliStaff values, or proxy commands | Where Plan, XaliStaff, or `/xaliplaytimev` runs, with the `velocity` jar. |
| Plan | No | Playtime stats on the player, server, and network pages, see [Plan](#plan). |
| [XaliStaff](../staff/README.md) | No | Exposes network-wide `{playtime-*}` values to XaliStaff's `modules.yml` on the proxy, see [Network](#network). |

### Modules

| Module | Description |
|---|---|
| `playtime/paper` | `mc.xalitoria.playtime.paper`: the plugin, `xali-playtime-<version>-paper.jar`. |
| `playtime/velocity` | `mc.xalitoria.playtime.velocity`: the proxy part, `xali-playtime-<version>-velocity.jar`. It adds the servers up for Plan. |
| `playtime/common` | `com.xalitoria.playtime`: the tables and the queries that add the servers up. Bundled by both jars. |
| `playtime/api` | `net.xalitoria.playtime`: what other plugins compile against. Bukkit and Java types only. |

### Building and installing

```console
user $ ./gradlew :playtime:paper:shadowJar :playtime:velocity:shadowJar
```

Copy `build/libs/playtime/xali-playtime-<version>-paper.jar` into the `plugins` folder of every server. The descriptor comes
from the [Gradle plugin](../xali-gradle/README.md); the `paper { }` block is in `playtime/build.gradle.kts`. The plugin loads
after PlaceholderAPI, and a plugin that uses it lists it as a dependency (`XaliRefer` does) so that it is enabled first. The
API is in the plugin's jar: a plugin that uses it compiles against `net.xalitoria.playtime:api` and does not bundle it.

The servers of a network share the database, and each one counts the players it has under its own `server-name`. The proxy part
counts nothing: copy `xali-playtime-<version>-velocity.jar` into the `plugins` folder of the proxy whose Plan shows the network, and
see [Network](#network).

### Removal

Delete the jar. `plugins/XaliPlaytime/` (`plugins/xaliplaytime/` on the proxy) and the five tables `<prefix>player`, `<prefix>playtime`, `<prefix>timeline`, `<prefix>server`, and `<prefix>exempt` stay.

## How time is counted

Every online player is watched by a lightweight task running on their own region thread (the Folia thread that owns that player or area, where their position can be safely read) every `counting.check-interval`. Each activity event costs only one lookup and one short lock.

**AFK.** Any sign of play keeps a player active for `counting.afk-threshold` (30 seconds by default). Past that with no
sign they are AFK and the time stops counting as **active** and counts as **AFK** time, until they do something. The signs are moving keys, turning the view, chat,
commands, building, using or hitting something, and clicking in an inventory or dropping or changing the held item.
Movement itself is not read from move events (they fire for every step of every player). It comes from the player's key
presses and from a look at their position and view every `counting.check-interval`, which reads a few numbers. Something that
another plugin cancels does not count, so a player pressing against a protected area is not building.

**AFK machines.** Something that moves the player or presses for them (a water stream, a minecart loop, a jump bot, an
auto-clicker, a bot pacing in a pen) shows as activity if only the position or one repeated action is looked at. So
`counting.machines` judges time in windows (2 minutes by default) and counts what a failing window earned as AFK time, since
nobody was playing. A window passes if

- it shows at least `min-variety` **different kinds** of activity (keys, looking, chat, commands, building, clicking, inventory), and
- if the player stayed within `radius` blocks the whole window, one of them was a **deliberate** one: chat, a command,
  building, using something or an inventory click.

A water stream or a vehicle loop sends no key presses and does not turn the view, so it earns nothing. A bot that repeats
one key or one click has one kind. A bot that presses keys and turns in a pen has no deliberate activity. A player who
builds, fights, talks or walks about passes without noticing. This is best effort: a machine that varies what it does and walks
over a wide area looks like a player. Raise `min-variety` or `radius`, or lengthen the window, to be stricter. With
`machines.enabled: false` time counts as it passes.

**Saving.** The time that passed the judge is added to the database every `counting.save-interval`, when the player leaves and
when the plugin stops, always as an addition (`active = active + ?`), so servers that share a database lose nothing of what
the others wrote. At each save the plugins that listen are told how much was added.

What is shown to a player is more up to date than the database: it adds what has been earned since the last save, calculated
from the timestamps of the activity at the moment of asking. A window that is still being judged is counted in full, so the
figure is the most a player will have: if the window fails, it drops again.

**Timestamps.** Playtime is saved in 15-minute buckets per server (`timeline`: player, bucket start time `at` in UTC milliseconds, server, active, AFK, and connected time). Any leaderboard, today's total, or Plan table simply sums the buckets inside that time range, so nothing ever needs to be reset (see [Periods](#periods)). Using 15-minute buckets means even time zones offset by 30 or 45 minutes align cleanly on midnight, and rolling 24-hour windows stay accurate within 15 minutes.

**Total.** Every second a player is online counts as either **active** or **AFK**, so **total playtime** equals **active + AFK** (which also matches their connected time, aside from the current unsaved minute). Leaderboards always rank by active time.

## Configuration

### Files

| File | Holds |
|---|---|
| `plugins/XaliPlaytime/config.yml` | Settings, see below. |
| `plugins/XaliPlaytime/language/<language>.yml` | Every message, written with the defaults on the first start. |
| `plugins/XaliPlaytime/menus/*.conf` | Shipped XaliMenu files (`playtime`, `top`, `servers`), written when missing and never overwritten unless reset. |
| `plugins/XaliPlaytime/exports/*.json` | JSON exports created by `/xaliplaytime admin export [filename]`. |
| `plugins/XaliPlaytime/xaliplaytime.db` | The data, with `database.type: sqlite`. |

A YAML file the plugin writes (the configuration, the language; on the proxy too) is written with its defaults when it is missing and
**never rewritten after**, so your comments and layout stay. A setting or message that a later version adds takes its default
until you add it yourself; to get a fresh file with everything in it, rename yours and reload.

Times are written like `30s`, `5m`, `2h` or `1h 30m`. A wrong value stops the plugin from loading, or from reloading, and
names the setting.

### config.yml

| Key | Default | Meaning |
|---|---|---|
| `debug` | `false` | Log what the plugin does. `/xaliplaytime admin debug` toggles it. |
| `server-name` | `server` | The storage key this server's time is kept under (up to 64 characters). Give each server of a network its own, the name in `velocity.toml` for one. Needs a restart. |
| `server-display-name` | *(empty)* | Friendly display name for this server shown in `/playtime`, `/playtime servers`, `/playtime top server`, XaliMenu, and Plan. Published to the shared `<prefix>server` table so other servers and the proxy display it automatically; empty falls back to `server-name`. |
| `server-display-names` | `{}` | Optional local map of `server-name: "Display Name"` overrides (case-insensitive), taking precedence over the shared database table. |
| `proxy.enabled` | `false` | Enable proxy mode when servers share a MariaDB/MySQL database: tracks local active and AFK time on this server separately while retrieving whole-network totals, per-server breakdowns, leaderboards, placeholders and API data. When `false` (standalone), this server is the whole network. |
| `language` | `en-us` | The file in `language/` that messages are read from. |
| `counting.afk-threshold` | `30s` | Time without a sign of play after which a player is AFK. |
| `counting.check-interval` | `5s` | How often players are looked at. Not longer than the AFK threshold. |
| `counting.save-interval` | `1m` | How often the time earned is written to the database and passed to the plugins that listen. |
| `counting.machines.enabled` | `true` | Judge windows for AFK machines. |
| `counting.machines.window` | `2m` | Length of a window. |
| `counting.machines.radius` | `6` | Blocks a player may range over and still count as standing still. |
| `counting.machines.min-variety` | `2` | Kinds of activity a window needs (1 to 7). |
| `import.enable` | `true` | Bring in the time a player had on this server before the plugin, see [Time from before the plugin](#time-from-before-the-plugin). |
| `leaderboard.refresh` | `5m` | How often the leaderboards are brought up to date from the database. |
| `leaderboard.per-page` | `10` | Lines per page of `/xaliplaytime top`. |
| `leaderboard.size` | `100` | Places each leaderboard keeps, for the pages, the placeholders and the API. |
| `leaderboard.time-zone` | *(empty)* | The clock the calendar periods follow, a time zone such as `Europe/Paris`. Empty is the server's own. See [Periods](#periods). |
| `leaderboard.week-starts-on` | `monday` | The first day of a calendar week: `monday` (ISO 8601, the week number calendars show), `sunday`... |
| `menu.enabled` | `true` | Enable XaliMenu integration when XaliMenu is installed. |
| `menu.main`, `menu.top`, `menu.servers` | `xaliplaytime:playtime`, `xaliplaytime:top`, `xaliplaytime:servers` | Menu IDs or names opened by `/playtime menu [top\|servers]`. |
| `menu.open-on-root` | `false` | When `true` and XaliMenu is installed, `/playtime` with no arguments opens `menu.main` instead of printing chat info. |
| `menu.write-menus` | `true` | Write missing default `.conf` files into `plugins/XaliPlaytime/menus`. |
| `plan.enable` | `true` | Add playtime stats to Plan. Needs a restart. |
| `plan.days` | `14` | Days in the table of a player's page (1 to 90). |
| `database` | | See [Database](#database). |
| `redis` | | Optional Redis pub/sub and locale sync (`RedisConfig`, prefix `xaliplaytime`), see [Redis](#redis). |
| `webhooks` | | Optional outgoing and incoming authenticated HTTP webhooks, see [Webhooks](#webhooks). |

`/xaliplaytime admin reload` saves the time of the players online, reads the files again, reconnects the database, restarts Redis and webhook servers, and refreshes leaderboards and display names. Players who are being counted keep the rules they started with. `database.table-prefix` and `plan` are read only when the plugin starts.

### Messages

`language/<language>.yml` is split into sections with **named, localized placeholders** (via `SafeFiller` and `LocalizedPlaceholders` in [util](../util/README.md)). Any line left empty (`""`) is skipped.

| Section | Purpose |
|---|---|
| `commands` | Shared command replies (`no-permission`, `player-only`, `player-not-found`, `unexpected-error`, `reload`, `reload-failed`, `menu-unavailable`, `debug`). |
| `help` | `header`, `lines`, `admin-lines` (added for admins without repeating the header/footer), and optional `footer`. |
| `info` | Layout for `/playtime` and `/playtime info <player>` (`header`, `server-title`, `network-title`, `summary`, `periods`, `position`, `details`, `afk-now`, `not-played`, optional `footer`). |
| `servers` | Layout for `/playtime servers [player]` (`header`, `empty`, optional `footer`), reusing `info.server-title`, `info.network-title`, and `info.summary`. |
| `top` | Leaderboard layout for `/playtime top` (`header`, `scopes.{default,server,network}`, `entry`, `empty`, optional `yours`, optional `footer`). |
| `periods` | Display names for the 9 leaderboard periods (`day` through `all`). |
| `admin` | Admin subcommand replies (including `export`, `import-essentials`, and `menus reset`). |
| `words` | Duration unit words and `separator` (default `", "`, e.g. `1 hour, 5 minutes`). |

**Placeholders by section:**

- **`info` and `servers`:**
  - Identity & navigation: `{player}`, `{server}`, `{server_id}`, `{servers}`, `{label}`, `{command}`
  - Totals & status: `{active}`, `{afk}`, `{total}`, `{connected}`, `{position}`, `{joins}`, `{first_seen}`, `{last_seen}`
  - Periods: `{day}`, `{week}`, `{month}`, `{year}`, `{rolling_day}`..`{rolling_year}`, `{afk_day}`..`{afk_year}`
  - Scoped values: `{server_*}` (this server) and `{network_*}` (whole network)
- **`top` (`header`, `entry`, `empty`, `yours`, `footer`):**
  - Scope & period: `{scope}`, `{scope_key}`, `{period}`, `{period_key}`, `{server}`, `{server_id}`
  - Pagination: `{previous_page}`, `{current_page}`, `{next_page}`, `{last_page}`, `{per_page}`, `{elements}`, `{label}`, `{command}` (see [page buttons](#page-buttons))

#### Page buttons

Messages are [MiniMessage](https://docs.advntr.dev/minimessage/format.html), so `top.header`, `top.footer`, `top.entry`, `top.yours`, and `info.*` can
hold clickable text. In `top.*`, `{command}` is the command of the leaderboard being shown without the page, such as
`xaliplaytime top network all`, and `{label}` is the base command (`xaliplaytime`); `{scope}` and `{period}` are the language's words for them and are not for commands (use `{scope_key}` and `{period_key}` in commands).

```yaml
top:
  header: "&dMost active{scope}, {period} <click:run_command:'/{command} {previous_page}'>&c<<</click> &7{current_page}/{last_page} <click:run_command:'/{command} {next_page}'>&a>></click>"
```

On the first and the last page, `{previous_page}` and `{next_page}` are the page itself.

### Time from before the plugin

Minecraft keeps a player's time on a server as a statistic, and that is what EssentialsX's `/playtime` shows, so a server that
has used Essentials already has it. When a player joins and this server has no time of theirs in the database, the statistic is
added to their time on this server once, and the log says so. It is put at the time they first played, so it counts for all time
and for the server's total, and not for today's or this week's leaderboard unless that was when they began. Minecraft does not know
AFK, so all of it counts as active. A player with nothing recorded gets nothing. EssentialsX itself does not have to be installed.

If a player already has a record on this server—even after a reset, which leaves a zero row—their Minecraft statistic is never imported a second time. Each server on a network imports its own statistic once. If you completely purge a player, they are imported again on their next join.

### Database

The `database` section is the one the other Xali plugins use (`DatabaseConfig` in [util](../util/README.md)):

| Key | Default | Meaning |
|---|---|---|
| `database.type` | `sqlite` | `sqlite`, `mariadb` or `mysql`. Use `mariadb` for MariaDB: it has its own driver. |
| `database.table-prefix` | `xaliplaytime_` | Prepended to every table name: letters, digits and underscores. A new prefix means new, empty tables. |
| `database.sqlite.filename` | `xaliplaytime.db` | The SQLite file. |
| `database.mysql` | | `host`, `port`, `database`, `username`, `password`, `use-ssl` and `pool-size`. |

Servers that point at one MariaDB/MySQL database share their players and their playtime. There are five tables:

- `player` — player names, plus first-seen and last-seen timestamps.
- `playtime` — active, AFK, and connected milliseconds plus join counts (one row per player).
- `timeline` — active, AFK, and connected milliseconds per 15-minute slot and server, with the slot timestamp.
- `server` — shared `server -> display_name` mappings.
- `exempt` — per-server leaderboard exemptions (`xaliplaytime.leaderboard.exempt`) cached for offline players.

### Redis

Redis is an optional fast shared memory server. Enabling `redis` (via `util/redis`, `RedisConfig`, default prefix `xaliplaytime`) adds live network sync:

**File** `plugins/XaliPlaytime/config.yml`

```yaml
redis:
  enable: true
  host: 127.0.0.1
  port: 6379
  username: "" # empty when Redis has no ACL users
  password: ""
  ssl: false
  prefix: xaliplaytime
```

- Broadcasts playtime changes (`UPDATED`, `ADJUSTED`, `RESET`, `PURGED`, `SERVER_PURGED`, `SERVER_MERGED`, `SERVER_IMPORTED`, `INACTIVE_PURGED`) on `<prefix>:events`. Other Paper servers immediately clear offline caches, resync affected live sessions, and refresh leaderboards, while the Velocity proxy clears its XaliStaff value cache.
- Shares `language/<language>.yml` across servers using `VersionedHash` (a version-checked Redis hash at `<prefix>:messages` where the newest save wins).

### Webhooks

Optional outgoing and incoming HTTP webhooks support five auth modes: `none`, `bearer`, `header`, `basic`, and `hmac-sha256` (a secret tamper-proof stamp sent in `X-XaliPlaytime-Timestamp` and `X-XaliPlaytime-Signature: sha256=<hex>`):

- **Outgoing (`webhooks.outgoing`):** Supports `format: json` or `format: discord` embeds and event filtering (`admin_added`, `admin_removed`, `admin_set`, `player_reset`, `server_purged`, `player_purged`, `inactive_purged`, `player_afk`, `player_active`). Runs on a bounded background queue, retries server (`5xx`) errors with backoff, and pauses automatically on HTTP `429 Retry-After` cooldowns.
- **Incoming (`webhooks.incoming`):** Listens on `127.0.0.1:8195` by default and refuses to start with `auth.type: none`. For `hmac-sha256`, sign `<timestamp>.v1\n<METHOD>\n<TARGET>\n<BODY>` (where `<TARGET>` is the raw path and query string). Endpoints:
  - `GET /health` (unauthenticated health probe)
  - `GET /playtime/player?player=<name|uuid>`
  - `GET /playtime/online[?all=true]` (hides vanished staff unless `all=true`)
  - `GET /playtime/leaderboard[?scope=network|server&period=all&limit=10]`
  - `GET /playtime/servers`
  - `GET /playtime/stats`
  - `POST /playtime/action` (`add`, `remove`, `set`, `reset`, `purge`, `save`)

```console
user $ curl -H "Authorization: Bearer my-secret-token" "http://127.0.0.1:8195/playtime/player?player=Steve"
```

## Usage

### Commands

`/xaliplaytime`, also `/playtime`, `/xplaytime`, `/ptime`, and `/xptime`.

| Command | Effect |
|---|---|
| `/playtime` | Show your active, AFK, and total playtime (today, this week, this month, this year, and all time) plus your rank. In proxy mode (`proxy.enabled: true`), shows both this server and the whole network. |
| `/playtime help` | Show the command help list (includes admin commands for staff). |
| `/playtime info [player]` | Show your own playtime stats, or another player's stats (`xaliplaytime.others`). |
| `/playtime servers [player]` | Show active, AFK, and total playtime broken down by server across the network, plus the network total. Looking up another player needs `xaliplaytime.others`. |
| `/playtime top [server\|network] [period] [page]` | Show who played the most across the network (default or `network`) or on this server (`server`). A [period](#periods) is `day`, `week`, `month`, `year`, `rolling_day`, `rolling_week`, `rolling_month`, `rolling_year`, or `all`. |
| `/playtime menu [top\|servers]` | Open the XaliMenu playtime hub, leaderboard, or per-server breakdown menu. |
| `/playtime admin save` | Save online players' playtime to the database right now and notify listeners. |
| `/playtime admin add <player> <time>`, `remove`, `set` | Change a player's playtime **on this server** (e.g. `1h 30m`). `remove` subtracts from the newest time first and never below zero on this server; `set` sets this server's total directly. Online players are saved first. |
| `/playtime admin reset <player>` | **Console only.** Clear a player's playtime on **this server** (active and AFK). Their time on other servers, join count, and name stay. Pre-plugin Minecraft stats are not re-imported. |
| `/playtime admin purge-server [confirm]` | **Console only.** Clear every player's playtime on **this server**. Without `confirm`, shows a preview. Players, join counts, and other servers' data stay, and pre-plugin stats are not re-imported. Online players are saved first and restart from zero. |
| `/playtime admin purge <player>` | Delete a player from the database completely (every server and their player row). They start fresh on their next join. |
| `/playtime admin purge-inactive <days>` | Show how many players have been away for at least that many days. Add `confirm` to delete them. Online players are untouched. |
| `/playtime admin export [filename]` | Save online players and export all player totals and per-server breakdowns (with display names) to `plugins/XaliPlaytime/exports/<filename>.json`. |
| `/playtime admin import-essentials [confirm]` | **Console only.** Scan offline EssentialsX (`plugins/Essentials/userdata/*.yml`) and Bukkit offline players (`PLAY_ONE_MINUTE` statistic) to preview or bulk-import missing server playtime without overwriting existing records. |
| `/playtime admin menus reset [menu]` | Restore shipped XaliMenu `.conf` files (`playtime`, `top`, `servers`), backing up modified admin files as `.conf.bak`. |
| `/playtime admin reload` | Save online players, reload config/messages, reconnect the database, restart Redis and webhooks, and refresh leaderboards. |
| `/playtime admin debug` | Toggle debug logging. |

The leaderboards are read from memory and brought up to date every `leaderboard.refresh`, so a new player is on them after a while,
and at midnight, when a calendar day (and a week, month or year that ends with it) starts over.

#### Leaving players off the leaderboards

A player with `xaliplaytime.leaderboard.exempt` is on no leaderboard (the command, the menus, the placeholders, the API,
the webhooks and Plan's top lists) and has no position. Their time is still counted and shown. Nobody has the permission
unless it is given, operators included, but a wildcard such as `*` or `xaliplaytime.*` includes it.

```console
user $ lp group staff permission set xaliplaytime.leaderboard.exempt true
```

An offline player has no permissions to ask the server for, so what each server found is kept in the database (`exempt`):

| Player | With LuckPerms | With another permissions plugin |
|---|---|---|
| Online on this server | Noticed within `counting.check-interval`. | The same. |
| Offline | Asked at every leaderboard refresh (`leaderboard.refresh`), groups and inheritance included. | As they were when last online. |

A server records only what its own permissions say. A player exempt on any server is left off the network's leaderboards,
and one exempt on this server off its leaderboards (`/playtime top server` in proxy mode). Give the permission without a
`world` context: LuckPerms can't apply one to an offline player. On a network where each server has its own LuckPerms
storage, give it on every server.

#### Periods

Every leaderboard, in the command, the placeholders and the API, is over one period of the server's clock, which is its time zone (or
`leaderboard.time-zone`) and `leaderboard.week-starts-on`.

| Period | Is |
|---|---|
| `day`, `week`, `month`, `year` | The **calendar** day, week, month and year the server is in now: the 25th week or the year 2026. They start over at midnight, on the first day of the week, on the 1st and on January 1, and a day is 23 or 25 hours long where the clocks change. |
| `rolling_day`, `rolling_week`, `rolling_month`, `rolling_year` | The **rolling** last 24 hours, 7 days, 30 days and 365 days, ending now, right to the quarter of an hour. |
| `all` | Since the plugin began to count. |

No data is reset: a period is the rows of `timeline` whose timestamp is inside it. A change of `leaderboard.time-zone` applies to what is
already kept, and takes effect on `/playtime admin reload`. The week only needs to know where it begins.

### Permissions

| Permission | Default | Allows |
|---|---|---|
| `xaliplaytime.use` | everyone | `/playtime`, `info` (self), `top`, `servers`, and `menu`. |
| `xaliplaytime.others` | operators | `/playtime info <player>` and `/playtime servers <player>`. |
| `xaliplaytime.leaderboard.exempt` | nobody | Not being on the leaderboards, see [Leaving players off the leaderboards](#leaving-players-off-the-leaderboards). |
| `xaliplaytime.admin` | operators | `/playtime admin ...`. The commands marked console only also need the console, whoever has the permission. |
| `xaliplaytime.vanish.bypass` | operators | See vanished staff members in tab completions, live AFK/session stats, and XaliMenu online catalogs. |

### Placeholders

With PlaceholderAPI, `%xplaytime_...%`. They answer from memory, never from the database: what the server has counted for
the player, and the leaderboards as of their last refresh.

They also work for a player who is not online. The first request for such a player reads their totals from the database in the
background and answers with nothing until it is done (`0` for a player who has never played); after that the answer comes from
memory, is read again when it is 30 seconds old while it keeps being asked for, and is dropped when nobody has asked for ten minutes.
`is_afk` is `false` for a player who is not online.

| Placeholder | Value |
|---|---|
| `active`, `active_formatted` | Whole-network seconds active, and in words. `network_active`, `network_active_formatted` are explicit aliases. |
| `afk`, `afk_formatted` | Whole-network seconds spent AFK, and in words (`network_afk`, `network_afk_formatted`). |
| `total`, `total_formatted` | Whole-network seconds played in all, active plus AFK, and in words (`network_total`, `network_total_formatted`). |
| `connected`, `connected_formatted` | Whole-network seconds connected, and in words (`network_connected`, `network_connected_formatted`). |
| `is_afk` | `true` or `false`: whether the player is AFK right now. |
| `active_<period>`, `active_<period>_formatted` | Whole-network seconds active in a [period](#periods), and in words: `active_week`, `network_active_rolling_day_formatted`. Read from the database like the time of a player who is not online, so up to a minute behind. |
| `afk_<period>`, `afk_<period>_formatted` | Whole-network seconds AFK in a [period](#periods), and in words (`network_afk_<period>...`). |
| `position`, `position_<period>` | Whole-network place on the leaderboard of all time, or of a [period](#periods): `position_year`, `network_position_week`; empty when not on it. |
| `top_<n>_name`, `top_<n>_time`, `top_<n>_time_formatted`, `top_<n>_position` | Place `n` (from 1) of the whole-network leaderboard of all time (`network_top_<n>_...`). `time` is in seconds. |
| `top_<period>_<n>_...` | The same for a period (`network_top_<period>_<n>_...`): `top_week_1_name`, `top_rolling_month_3_time_formatted`. |
| `network_servers` | Number of servers across the network where the player has recorded playtime. |
| `server_name` | This server's configured `server-name`. |
| `server_display_name` | This server's resolved display name (`server-display-name` / `server-display-names`, falling back to `server-name`). |
| `server_active`, `server_active_formatted` | Seconds active on **this server**, live for online players, and in words. |
| `server_afk`, `server_afk_formatted` | Seconds spent AFK on **this server**, live for online players, and in words. |
| `server_total`, `server_total_formatted` | Seconds played in all (active plus AFK) on **this server**, and in words. |
| `server_connected`, `server_connected_formatted` | Seconds connected on **this server**, and in words. |
| `server_active_<period>`, `server_active_<period>_formatted` | Seconds active on **this server** in a [period](#periods), and in words. |
| `server_afk_<period>`, `server_afk_<period>_formatted` | Seconds spent AFK on **this server** in a [period](#periods), and in words. |
| `server_position`, `server_position_<period>` | Place on **this server's** leaderboard of all time or of a [period](#periods). |
| `server_top_<n>_...`, `server_top_<period>_<n>_...` | Place `n` of **this server's** leaderboard (`name`, `time`, `time_formatted`, `position`). |
| `server_<name>_active`, `_afk`, `_total`, `_connected` (+ `_formatted`) | The player's time on a specific named server of the network (case-insensitive): e.g. `server_survival_active_formatted`, `server_skyblock_afk`. |

### XaliMenu

When [XaliMenu](../menu/README.md) is installed and `menu.enabled` is `true`, XaliPlaytime registers:

- **Shipped menus** in `plugins/XaliPlaytime/menus/` (namespace `xaliplaytime`): `playtime.conf`, `top.conf`, `servers.conf` (never overwritten once present; reset with `/playtime admin menus reset [menu]`).
- **Catalogs**:
  - `xaliplaytime:top` (`period`, `scope`) — yields `{position}`, `{name}`, `{uuid}`, `{time}`, `{seconds}`.
  - `xaliplaytime:servers` — yields `{server}` (display name), `{server_id}` (raw key), `{active}`, `{afk}`, `{total}`, `{active_seconds}`, `{afk_seconds}`, `{total_seconds}`.
  - `xaliplaytime:online` (`include-all`, vanish-respecting) — yields `{name}`, `{uuid}`, `{active}`, `{afk}`, `{total}`, `{is_afk}`.
- **Action**: `xaliplaytime:open` (`target`: `main`, `top`, `servers`).
- **Conditions**: `xaliplaytime:min_playtime` (`time`, `period`, `scope`) and `xaliplaytime:is_afk`.
- **Completers**: `xaliplaytime:periods` and `xaliplaytime:scopes`.
- **Activators**: `xaliplaytime:credited` (`min-seconds`; exposes `{seconds}`, `{total_seconds}`, `{server}`) and `xaliplaytime:afk_changed` (`afk`; exposes `{afk}`).

```hocon
items {
  veteran-badge {
    material = "clock"
    slot = 13
    name = "&a10-Hour Club"
    view.require = [{ condition = { type = "xaliplaytime:min_playtime", time = "10h", period = "all", scope = "network" } }]
    click.any.actions = [{ type = "xaliplaytime:open", target = "top" }]
  }
}
```

### Plan

With Plan installed and `plan.enable` on, XaliPlaytime adds an extension, **XaliPlaytime**, to Plan's plugin pages. It is hooked
whenever Plan enables, whichever of the two loads first, and again if Plan reloads. Plan has its own "playtime", which counts
every second connected; this is the part of it that was active.

| Where | What |
|---|---|
| Player page | Active time (all, this week, this month, this year), AFK time, active and AFK time on this server, and the place of all time. A *Days* tab lists the last `plan.days` calendar days (scoped to this server when `proxy.enabled` is true): active, AFK and total time. |
| Server page | Active and AFK time of everyone on this server, today and in all, and the ten players most active on it. |
| Network page | With the [proxy part](#network): the same for the whole network. |

Plan refreshes a player's data when they join and leave, and the server's now and then. Everyone who may see a player's page in Plan
sees their time.

### Network

The `velocity` jar connects to your shared MariaDB or MySQL database to combine playtime across all servers for **Plan** (`plan.enable`), **XaliStaff** (`staff.enable`), and proxy **console commands** (`admin.enable`). It never counts playtime itself — it stays idle only if all three features are disabled or absent. With `redis.enable: true`, it also subscribes to `<prefix>:events` so Paper updates clear proxy caches immediately. It does not work with SQLite, since SQLite files belong to individual servers.

On first start it writes `plugins/xaliplaytime/config.yml`. Give it the same `database` section as the servers, and a user that may
only SELECT will do; the proxy never creates or changes a table, unless you turn on [the console commands](#network-commands). A restart is needed for a change.

| Key | Default | Meaning |
|---|---|---|
| `debug` | `false` | Log more detail. |
| `server-display-names` | `{}` | Optional local `server-name: "Display Name"` overrides for Plan tables and `/xaliplaytimev servers`. |
| `time-zone` | *(empty)* | The clock today and this week follow on Plan's pages and in XaliStaff values. Empty uses the proxy's own clock; set it to match your servers' `leaderboard.time-zone`. |
| `week-starts-on` | `monday` | The first day of the calendar week. |
| `plan.enable` | `true` | Add the network's playtime to Plan. |
| `plan.days` | `7` | Calendar days of recent server playtime shown on Plan (1 to 90, starting with today). |
| `plan.top` | `10` | Number of top active network players listed on Plan. |
| `staff.enable` | `true` | Register network (`playtime-active`, `playtime-afk`, `playtime-total`, `playtime-today`, `playtime-week`, `playtime-servers`) and current-server (`playtime-server-active`, `playtime-server-afk`, `playtime-server-total`) placeholders with XaliStaff when it is on this proxy. |
| `admin.enable` | `false` | Register the [console commands](#network-commands). They write to the database, so the database user needs `INSERT`, `UPDATE`, and `DELETE`. |
| `database` | | Same as [Database](#database), with the same `table-prefix` as the servers. Defaults to `mariadb`. |
| `redis` | | Optional Redis pub/sub (`RedisConfig`, prefix `xaliplaytime`): broadcasts `/xaliplaytimev reset\|purge\|merge` to Paper servers and clears XaliStaff caches on remote updates. |

On Plan's web UI, the proxy plugin adds network playtime totals to these pages:

| Where | What |
|---|---|
| Network page | Active playtime of every server today, this week, and all time, the number of active servers, a *Servers* tab with each server's display name, total, recent time, and players, plus the network's most active players. |
| Player page | The player's active playtime across the network (all time and this week), their AFK time, and a *Servers* tab with their active, AFK, and total playtime on each server. |

#### Network commands

With `admin.enable` the proxy has `/xaliplaytimev`, also `/playtimev` and `/xplaytimev`, **for the console only** (a player does not see it).
It does what the console commands of a server do, for any server by its `server-name`:

| Command | Effect |
|---|---|
| `/xaliplaytimev servers` | Every server name (with its display name), player count, active time, and AFK time. |
| `/xaliplaytimev reset <server> <player>` | Take all the time of the player on that server. Their time on the other servers stays. |
| `/xaliplaytimev purge <server> [confirm]` | Take all the time of everyone on that server. Without `confirm` it only says what it does. |
| `/xaliplaytimev merge <from> <to> [confirm]` (also `move`) | Preview or atomically move/merge all playtime from `<from>` into `<to>` (summing colliding 15-minute slots, removing `<from>`, and preserving whole-network totals). |

Server names match the database (case-insensitive). When Redis is off, these commands update only the shared database and do not notify running servers — online servers keep up to `counting.save-interval` of unsaved time in memory and refresh leaderboards on their next cycle (so run on a stopped server if you need zero drift). With `redis.enable: true` on Velocity and Paper, live servers resync affected sessions and refresh caches immediately. Reset and purge leave a zero row so pre-plugin Minecraft stats are not re-imported.

A server shows up when it has added time for the first time. A server renamed in `server-name` is a new server: its earlier time
stays under the old name, in the network's total.

### The API

Other plugins read playtime through `XaliPlaytimeApi`, found in Bukkit's services manager. List XaliPlaytime as a dependency of
the plugin so it is enabled first, and compile against `net.xalitoria.playtime:api` (`libs.xali.playtime.api` in the workspace).
It is made of JDK and Bukkit types, and no Kotlin ones, so a plugin with its own copy of the Kotlin runtime can use it, and so can
one written in Java.

```kotlin
val playtime = XaliPlaytimeApi.get()

playtime.cachedActive(player.uniqueId)            // milliseconds, now; -1 when the player is not online here
playtime.isAfk(player.uniqueId)
playtime.top(PlaytimePeriod.WEEK, 10)             // this calendar week, as of its last refresh; ROLLING_WEEK is the last 7 days
playtime.stats(uuid).thenAccept { stats -> }      // from the database; null for a player who never played

playtime.addListener(plugin) { player, activeMillis -> }   // told at every save, with what was added
```

| Method | Answers |
|---|---|
| `isProxyMode()`, `serverName()` | Whether proxy mode is enabled on this server, and its configured `server-name`. |
| `cachedActive(player)`, `cachedAfk(player)`, `cachedTotal(player)`, `cachedConnected(player)` | Whole-network active, AFK, active plus AFK, and connected milliseconds of an online player, up to now; -1 when not online here. Each also has a `(player, PlaytimeScope)` overload. |
| `cachedServerActive(player)`, `cachedServerAfk(player)`, `cachedServerTotal(player)`, `cachedServerConnected(player)` | Local-server active, AFK, active plus AFK, and connected milliseconds of an online player on this server, up to now; -1 when not online here. |
| `pendingActive(player)` | What the player earned that the listeners have not been told yet: what a message such as "3 of 10 minutes" needs to be right between two saves. |
| `isAfk(player)` | Whether an online player is AFK. |
| `stats(player)`, `stats(player, scope)` | A future with the totals (active, AFK, total, connected), the active and AFK time of every `PlaytimePeriod` (`activeIn(period)`, `afkIn(period)`, and `activeTodayMillis` to `activeYearMillis`), the joins and the first and last time seen, for the network or this server. Do not wait for it on a region thread. |
| `serverStats(player)`, `serverStats(player, server)` | A future with `PlaytimeStats` strictly for this server or for a named server on the network. |
| `playerServers(player)` | A future with the player's `ServerPlaytime` breakdown (active, AFK, total, connected) across every server on the network. |
| `top(period, limit)`, `position(player, period)` | The leaderboard of a `PlaytimePeriod` (calendar `DAY`, `WEEK`, `MONTH`, `YEAR`, rolling `ROLLING_DAY` to `ROLLING_YEAR`, or `ALL`) in memory; pass `PlaytimeScope.SERVER` or `PlaytimeScope.NETWORK` to pick this server's or the network's board. |
| `addListener(plugin, listener)`, `removeListeners(plugin)` | Called from a thread of XaliPlaytime's own after the time was saved. Removed when the plugin disables. |

## Troubleshooting

### The leaderboard is empty, or a new player is not on it

Leaderboards load from the database at startup and refresh every `leaderboard.refresh` (5 minutes by default). Run `/playtime admin reload` to refresh them right away (it also saves online players first so newly earned time is included). A player needs at least one second of active playtime to appear.

### The time is less than the player says

Time that fell in a window that failed the [machine test](#how-time-is-counted) counts as AFK, not active. Try `counting.machines.min-variety: 1`,
a smaller `radius` or `counting.machines.enabled: false` to see whether that is it. A player is also AFK 30 seconds after the last sign of play.

### A plugin that uses the API does not enable

It has to list XaliPlaytime as a dependency, and the plugin must be installed on that server. `XaliPlaytimeApi.get()` fails with "XaliPlaytime
is not enabled" otherwise.

## Development

Sources are under `playtime/<module>/kotlin`, tests under `playtime/<module>/test`.

| Package | Holds |
|---|---|
| `api` (`net.xalitoria.playtime`) | `XaliPlaytimeApi` and what it returns. Bukkit and Java types only, no default method bodies. |
| `paper/.../tracking` | `Session.kt` (the pure AFK clock), `Rules.kt` (the settings and the machine test), `Activity.kt`, `PlaytimeTracker` (watches players on their own scheduler) and `ActivityListener` (feeds it). |
| `paper/.../service` | `PlaytimeService`: arriving, saving, the listeners of other plugins and the leaderboards. |
| `common` | `PlaytimeStorage` (prefix, server name, database), the five tables (`player`, `playtime`, `timeline`, `server`, `exempt`), `NetworkRepository` (blocking reads that add servers up), and `AdminRepository` (per-server resets, purges, and merges shared by Paper and Velocity). No platform API. |
| `paper/.../data` | `MainConfig` and `MessageConfig`, `PlaytimeRepository` (every change an addition) and the model. |
| `velocity` | The proxy part: `ProxyConfig`, `PlaytimeDatabase` (read-only unless `admin.enable`), `PlanHook`, `ProxyPlanExtension`, `StaffValuesHook` (XaliStaff `{playtime-*}` values) and `AdminCommand`. |
| `paper/.../command`, `listener`, `api` | The Brigadier command (Minecraft's command system), join/quit events, and the service for other plugins. |
| `paper/.../external` | PlaceholderAPI and Plan (`external/plan`). Only these touch the classes of those plugins, and only once the plugin is known to be there. |

```console
user $ ./gradlew :playtime:api:test :playtime:paper:test :playtime:common:test :playtime:velocity:test
```

| Test | Shows |
|---|---|
| `AddonSurface` (`api`) | Verifies `playtime/api` exposes only JDK, Bukkit, and Adventure types with no Kotlin runtime leakage or interface `$DefaultImpls`. |
| `PlaytimeRules` (`paper`) | The AFK threshold and the machine window with a hand-driven clock: a player who plays, one who stops, a water stream, a one-key bot, an auto-clicker, a bot in a pen. The time that is pending between saves, AFK time (between stretches of activity, after the last one, from a window that fails, and what is pending), connected time, and separate local-server vs network tracking in proxy mode. |
| `PlaytimeStore` (`paper`) | The database against SQLite: time added never set and kept in the slot it was earned in, the calendar and rolling periods and their edges, a clock in another time zone, the leaderboards and their equal places, names in any case; the servers kept apart; local-server vs whole-network stats, AFK periods, per-server breakdowns and scoped leaderboards; time brought in once; AFK time added and totaled; admin changes; the reset of a player and the purge of a server (the other servers and the joins stay, nothing is brought in again); the purge of a player. |
| `ConfigFile` (`paper`) | The defaults (`server-display-name`, `proxy`, `menu`, `redis`, `webhooks`), validation bounds, `MessageConfig` + `SafeFiller` escaping, clock, and `%xplaytime_*%` placeholder resolution. |
| `CommandAndServiceTest` (`paper`) | End-to-end tests of every `/xaliplaytime` player and admin command (including `export` and `import-essentials`), permissions, tab completion, staff vanish respect, server display names, reactive Flows, Redis remote events, and `PlaytimeApiImpl`. |
| `WebhookTest` (`paper`) | All 5 webhook auth schemes (including canonical HMAC-SHA256), outgoing JSON/Discord embeds, 5xx retries, 429 Retry-After, and incoming HTTP/1.1 server endpoints. |
| `ShippedMenusTest` (`paper`) | Bundled XaliMenu `.conf` resources, non-destructive writes, and `.conf.bak` backups on reset. |
| `PlanExtension` (`paper`) | Plan's own check of the Paper extension's annotations and return types. |
| `AdminCommandTest` (`velocity`) | Velocity Brigadier `/xaliplaytimev` (`servers`, `reset`, `purge`, `merge`, `move`), console-only guard, tab completion, and Redis event broadcast. |
| `ProxyPlanExtension` (`velocity`) | Plan's own check of the proxy's extension, duration formatting, and the proxy's `config.yml`. |
| `StaffValuesTest` (`velocity`) | Non-blocking cache, TTL refresh, formatting and registration of the XaliStaff `{playtime-*}` (network and current-server) value provider. |
| `ProxyConfigFile` (`velocity`) | The proxy's `config.yml` is written when it is missing, and one that is there is never written. |
| `NetworkRepository` (`common`) | The servers added up against SQLite: the network, one server, active and AFK totals, server display names, `AdminRepository.mergeServer`, each server's total and players, the top lists and a player's servers. |

The time rules know nothing of the server: `Session` takes the clock and what a player did. Test a rule change in `PlaytimeRules`
before running a server. Checked live on Folia with bots: the time counts while a bot walks and chats and a referral by
[XaliRefer](../refer/README.md) completes from it.

**Adding a setting**

1. Add the field, with a default, to `MainConfig` (or the message to `MessageConfig`). Times are read with `parseDuration`
   so a wrong value names the setting.
2. Use it where it matters, and add a case to `ConfigFile` for the default and for a wrong value.
3. Add a row to [config.yml](#configyml).

**Changing the API**

`api` is only ever added to: a plugin that uses it has its own copy of what it compiled against, and the interfaces are
implemented here. Keep to Bukkit and JDK types, and no default methods. A change is released and the pin `xali-playtime-api` in the
catalog is raised once it is published.

## See also

- [Public API Wiki](wiki/Public-API.md) — `XaliPlaytimeApi` usage examples
- [XaliRefer](../refer/README.md) — a referral completes after the referred player has played long enough
- [util](../util/README.md) — `DatabaseConfig`, messages and YAML files
- [Gradle plugin](../xali-gradle/README.md) — descriptors and loaders
- [Root README](../README.md) — the workspace

## External resources

- [Plan](https://github.com/plan-player-analytics/Plan) — Player Analytics, and its extension API
- [PlaceholderAPI](https://wiki.placeholderapi.com/) — the placeholders

## License

Copyright (C) 2026 Xalitoria. Licensed under the **GNU General Public License v3.0 or later** (`GPL-3.0-or-later`), see [`LICENSE`](LICENSE). The `api` module is licensed under the **Mozilla Public License Version 2.0** (`MPL-2.0`), see [`api/LICENSE`](api/LICENSE).
