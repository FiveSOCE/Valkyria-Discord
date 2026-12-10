# ValkyriaDiscord

Official network-aware Discord bot for Valkyria. The current release supports one active Minecraft server/gateway; distributed network transport is deferred.

## Download and compatibility

[Download ValkyriaDiscord — Paper 1.21.11–26.3](https://github.com/FiveSOCE/Valkyria-Discord/releases/download/valkyria-modern-1.21.11-26.3/ValkyriaDiscord_1.21.11-26.3.jar)

Source d8fb0d7 passed [CI run 48450607840](https://github.com/FiveSOCE/Valkyria-Discord/actions/runs/48450607840), including both Paper API targets, tests, publication and published asset verification. Runtime testing remains outstanding.

Java 21 bytecode baseline; Paper 26.3 requires Java 25. Requires ValkyriaCore (MiraCore compatibility alias). Paper downloads JDA and SQLite JDBC libraries at startup.

## Setup

1. Install the modern JAR and matching modern ValkyriaChats release for public chat.
2. Set VALKYRIA_DISCORD_TOKEN in the host environment, or on managed hosting (such as Apex) set `network.bot-token` in the server-local config.yml. A nonblank environment token takes priority. Existing installations can add `bot-token: ""` beneath `network:` manually. Never put the token in Git, share it publicly, or expose config backups.
3. Enable Guild Members and Message Content gateway intents. Invite the bot to the official guild with bot and applications.commands scopes.
4. Grant View Channel, Send Messages, Embed Links, Read Message History, Manage Roles and (for tickets) Manage Channels. Keep its role above managed player/notification roles and below staff. Never use Administrator.
5. Configure network.guild-id, network.server-id, channels, servers.<id>.channels, roles and feature toggles in config.yml. Keep staff and ticket channels private.
6. Restart and use /vdiscord status and /vdiscord test. Enable optional features after configuring their IDs and testing on staging.

## Features

- Public two-way chat: explicit ValkyriaChats Essentials global hook, guarded Paper fallback, linked Discord accounts by default, bans/mutes checks, bot/webhook loop suppression, rate limiting and no Discord mentions. Local, faction, restricted and vanished-player chat is intended to be excluded; verify privacy on staging.
- Account linking: private, expiring single-use codes, ephemeral Discord replies, unique UUID/Discord ID mapping in accounts.db.
- Rank sync: configured player rank and Verified roles, online checks and offline LuckPerms primary group checks (default 30 minutes). Unmapped offline groups are skipped; staff roles are not automatically assigned.
- Punishment, report, outpost capture and season event adapters; optional staff audit polling and restricted case/history lookup.
- Weekly F Top: cached land value standings, previous ranking positions, configurable schedule (default Sunday 18:00 Australia/Brisbane).
- Live server status: persistent editable message, player count excluding vanished staff, maintenance state, last update timestamp, recreation if deleted, bot activity and best-effort graceful shutdown update. A crash cannot be independently detected by the in-process bot.
- Tickets: private ticket channels with allowlisted staff, one open ticket per user, local archive of up to 5000 recent messages and attachment references before deletion. Failed archive leaves the ticket open.
- Notification preferences: opt-in configured announcement, event, giveaway and season roles.
- Store notifications: console-only purchase hook with persistent transaction ID deduplication. Failed requests release reservations; a crash during delivery can leave an ID reserved. Not a payment verification system.
- Bukkit DiscordApi service and logical per-gamemode channel routes.

## Commands

| Command | Purpose |
|---|---|
| /discord link | Generate a private verification code |
| /discord status | Check account link |
| /discord unlink | Remove account link |
| /vdiscord status | Check bot connection |
| /vdiscord test | Send a message to bot-logs |
| /vdiscord sync | Request online rank sync |
| /vdiscord purchase <player> <transaction-id> <package> | Console-only store announcement |
| Discord /link | Redeem verification code |
| Discord /history | Staff lookup by Minecraft UUID |
| Discord /case | Staff lookup by case ID |
| Discord /notifications | Toggle notification role |
| Discord /ticket | Open private support ticket |
| Discord /close-ticket | Archive and close ticket |

Moderation lookups require an allowlisted role and the configured punishment channel. Tickets need a dedicated category and staff role IDs. Many optional integrations are disabled by default.

## Data and security

Back up accounts.db, config.yml and ticket-transcripts; exclude them from seasonal resets. Restrict access to config.yml and its backups if they contain a bot token. Protect transcripts and set a retention policy; attachment files are not downloaded. Account unlink role removal is best effort. Audit notifications are best effort and not a durable queue. Validate integration accessors, role permissions, status counts and public chat privacy in a live staging environment before public deployment.

## Deferred

Distributed database and transport, additional event producers (including Airdrops, Piñatas and Crates), advanced delivery recovery, independent crash/offline monitoring, Raid Alerts and Twilight Traveler.
