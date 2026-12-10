# ValkyriaDiscord
Network-aware official Discord bot for Valkyria. Initial foundation, not a completed multi-server platform.

## Installation
Paper 1.21.11–26.3, Java 21 baseline, matching ValkyriaCore. Paper 26.3 requires Java 25. Install only the modern JAR. Paper loads JDA and SQLite JDBC via plugin libraries. Set the environment variable VALKYRIA_DISCORD_TOKEN on the Minecraft host; never commit tokens. Configure the official guild ID, channel IDs, server ID and rank role IDs in config.yml. Enable Guild Members and Message Content intents. Grant View Channel, Send Messages, Embed Links and Manage Roles; position bot above managed player ranks but below staff. Only enable gateway on one server; other nodes are not connected to a shared transport yet.

[Modern JAR (available after successful CI publication)](https://github.com/FiveSOCE/Valkyria-Discord/releases/download/valkyria-modern-1.21.11-26.3/ValkyriaDiscord_1.21.11-26.3.jar)

## Implemented foundation
- Official guild-only two-way chat (linked accounts required by default); suppress mentions, bots and webhook loops; check bans/mutes on Discord ingress.
- /discord link, status, unlink and Discord /link with ephemeral responses, single-use expiring private codes and unique UUID/Discord ID mapping in accounts.db.
- Online rank role reconciliation and Verified role, configured player rank roles only; no staff role assignments.
- /vdiscord status, test, sync.
- Optional typed event adapters for punishment, report, outpost capture and season events. Core maintenance polling and editable server status message.
- Bukkit DiscordApi service for configured routes. No raw arbitrary Discord channel routing.
- Separate logical network and per-server routes; config toggles.

## Not yet implemented
Shared database/transport, non-gateway node delivery, weekly F Top snapshots, tickets, notification preferences, comprehensive audit/store/event producers, offline rank reconciliation, standalone status while Minecraft is offline, Raid Alerts and Twilight Traveler. Chat routing must be tested against ValkyriaChat (private faction/staff chat must never be bridged). Verify all optional adapter accessors on staging. Account unlink role removal is best effort when Discord is available. Back up accounts.db and exclude it from season resets.

## Security
Keep staff channels private, bot below staff roles, use a dedicated token environment variable. No token in source or config. Use only trusted role/channel IDs. Test all permissions and linking before public launch.

## Integration expansion
Staff-only `/history` (Minecraft UUID) and `/case` require an allowlisted Discord role and the configured punishment channel. `/notifications` toggles configured notification roles. Staff audit polling starts at the current recent history, not a historical backfill. Weekly F Top uses cached faction land value; default Sunday 18:00 Brisbane, stores previous ranks. Enable the features individually. Raw Paper chat fallback is disabled and refuses to operate when faction/chat plugins are installed; explicit public chat producer still required. Audit delivery is best-effort, not a durable queue. Store notifications, tickets and distributed transport remain outstanding.

## Support tickets and store hooks
Enable tickets and configure a dedicated private ticket category plus allowed staff roles. `/ticket reason` creates a private channel; `/close-ticket` deletes it (no transcript retention yet). Bot requires Manage Channels. Store providers may use console command `vdiscord purchase <player> <transaction-id> <package name>` to notify configured private store logs; this is a notification hook, not payment verification or duplicate protection. The publicChat API is available to trusted producers, but chat routing must still be wired and validated. Multi-server transport and offline rank reconciliation remain outstanding.

## Reliability update
Store notifications reserve transaction IDs in SQLite before posting; successful IDs persist across restarts. Failed requests release the reservation for a retry; a crash while a request is pending leaves the reservation blocked to avoid duplicate announcements. Offline rank reconciliation uses LuckPerms primary group and skips unmapped groups (e.g. staff); default every 30 minutes. Ticket closure archives up to 5000 recent messages and attachment references locally in ticket-transcripts before deletion; a failed archive leaves the channel open. Protect transcript files and apply an appropriate retention policy. Attachment files themselves are not downloaded.

## Public chat and live status
Paper public chat forwards only uncancelled messages with the full online recipient set and validated public faction/channel mode. Essentials global chat requires the matching ValkyriaChats update; local and restricted messages are excluded. Discord ingress requires a linked account by default, checks punishments, rate-limits messages and ignores bot/webhook messages. Vanished staff are excluded from player count and outbound chat. Status edits a persistent Discord message, recreates it if deleted, updates the bot activity, and attempts an Offline update at graceful shutdown. A crash or lost internet connection cannot be independently detected by the in-process bot; the last-updated timestamp exposes stale data. External monitoring remains deferred.
