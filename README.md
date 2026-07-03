# XPBoost

A Spigot/Paper plugin that multiplies XP dropped from mob kills, with
configurable multiplier tiers and durations, activated via command or
giveable voucher item.

## Default tiers (edit in `config.yml`)

| Tier   | Multiplier | Duration |
|--------|-----------|----------|
| small  | 1.5x      | 1 hour   |
| medium | 2.0x      | 30 min   |
| large  | 5.0x      | 5 min    |

You can rename these, change the numbers, or add entirely new tiers —
the plugin reads whatever is under `boosts:` in `config.yml` at startup
and on `/xpboost reload`. No code changes needed.

## Commands

All under `/xpboost` (alias `/xpb`):

- `/xpboost <tier>` — activate a boost for yourself (e.g. `/xpboost small`)
- `/xpboost <tier> <player>` — activate a boost for another player (needs `xpboost.others`)
- `/xpboost info [player]` — see remaining time/multiplier on an active boost (specifying another player needs `xpboost.others`)
- `/xpboost clear [player]` — remove an active boost early (specifying another player needs `xpboost.others`)
- `/xpboost list` — list all configured tiers
- `/xpboost reload` — reload `config.yml` (needs `xpboost.reload`)
- `/xpboost set <player> <tier> <time>` — force-set a player's boost to a tier's multiplier but with a custom duration, bypassing cooldown (needs `xpboost.set`). Time accepts plain seconds (`90`) or shorthand (`30s`, `10m`, `1h30m`).
- `/xpboost voucher <tier> [player]` — give an XP boost voucher item for yourself or another player (needs `xpboost.voucher`; targeting another player also needs `xpboost.others`)

Tab completion is included for tiers, sub-commands, and online player names.

## Permissions

- `xpboost.use` (default: everyone) — boost yourself, check your own info, clear your own boost
- `xpboost.others` (default: op) — boost/clear/info/voucher **other** players
- `xpboost.reload` (default: op) — reload config
- `xpboost.set` (default: op) — force-set a player's boost with a custom duration, bypassing cooldown
- `xpboost.cooldown.bypass` (default: op) — skip the activation cooldown (see "Cooldown" below)
- `xpboost.voucher` (default: op) — give XP boost voucher items
- `xpboost.update.notify` (default: op) — get notified on join when a newer version of XPBoost is available
- `xpboost.admin` (default: op) — all of the above

## Cooldown

Activating a boost via `/xpboost <tier> [player]` puts the *command user*
on a cooldown (`cooldown-seconds` in `config.yml`, default 5s) before they
can use the activation command again — this is separate from how long the
boost itself lasts, and just guards against accidental double-taps, macros,
or lag firing the command multiple times in a row. Set `cooldown-seconds`
to `0` to disable it entirely.

Players with `xpboost.cooldown.bypass` always skip it, and `/xpboost set`
always bypasses it regardless of this setting, since it's meant as an
admin override rather than a player-facing activation. Redeeming a
voucher is also unaffected by this cooldown.

## Boost stacking policy

If a player already has an active boost and someone (or they themselves)
runs `/xpboost <tier> [player]` again — or redeems a voucher — the plugin
doesn't just overwrite the existing boost. It compares by **multiplier
value**, not tier name — so two differently-named tiers with the same
multiplier are treated as the same strength boost:

- **Same multiplier already active** → the new duration is added on top
  of the existing boost's remaining time (`boost-stacked` /
  `boost-stacked-other`), rather than resetting it. E.g. two 1.5x boosts
  merge their durations together.
- **Different multiplier** → the new activation is blocked outright
  (`boost-blocked-stacking` / `boost-blocked-stacking-other`); the
  existing boost keeps running untouched. E.g. a 1.5x boost blocks a 2x
  activation until the 1.5x expires.

`/xpboost set` bypasses this entirely — it always force-overwrites
whatever boost (if any) the target currently has, which is the point of
the admin override. A voucher that gets blocked by this policy is **not**
consumed — the player keeps the item and can try redeeming it again once
their current boost expires.

## Vouchers

`/xpboost voucher <tier> [player]` (needs `xpboost.voucher`) hands out a
physical, giveable item — right-clicking it redeems the stamped tier's
multiplier/duration as a boost, same as typing the activation command
would.

- **Appearance** is configurable under `voucher:` in `config.yml` —
  `material`, `name`, `lore` (placeholders `%multiplier%`/`%duration%`
  are substituted), and `glow` (a purely cosmetic enchant-style shimmer,
  with the fake enchant hidden from the tooltip).
- **What's stamped onto the item** is the chosen tier's multiplier and
  duration *at the moment it's created*, not a live reference to the
  tier — so a voucher keeps working correctly even if that tier is later
  renamed, its numbers changed, or removed from `boosts:` entirely.
- **Anti-duplication**: every voucher gets a random ID stamped into it on
  creation. Only the first copy anyone right-clicks ever grants a boost —
  redemption is checked and recorded (to `vouchers.yml`, written
  immediately on every redeem, not just on shutdown) against that ID, not
  the item stack itself. If a voucher is ever duplicated by some exploit,
  every other copy reports "already redeemed" and is deleted on click.
- Vouchers still go through the same `max-multiplier` cap and stacking
  policy as any other activation (see above).

## Expiry warning

Once per boost, `warning.seconds-before-expiry` seconds before it runs
out, the plugin fires a one-time warning to give the player a chance to
squeeze in a few more kills before it lapses. Configurable in
`config.yml` under `warning:`:

- `enabled` — turn the whole feature on/off
- `chat-enabled` / `title-enabled` — toggle the chat message and the
  on-screen title independently
- `title-fade-in` / `title-stay` / `title-fade-out` — title timing, in
  ticks (20 ticks = 1 second)

The title uses its own `messages.boost-warning-title` /
`boost-warning-subtitle` entries (no chat prefix), separate from the
chat message at `messages.boost-warning-chat`.

## How it works

`MobDeathListener` listens for `EntityDeathEvent` at `EventPriority.HIGH`
with `ignoreCancelled = true`. If the killer is a player with an active
boost, whatever base XP value is present at that point gets multiplied
and written back via `event.setDroppedExp()`. Running at HIGH (rather than
MONITOR, which the Bukkit docs say shouldn't modify events, or LOWEST,
which could get overwritten by other plugins) means this plugin applies
its multiplier *after* most other plugins have already set their own
drop values, and never acts on a death that got cancelled.

## Persistence (survives relogging and crashes)

Active boosts are tracked in memory as `UUID -> ActiveBoost` (multiplier,
expiry timestamp, and — where known — the tier name), but every time a
boost is set, cleared, or naturally expires, that map is immediately
written to **`boosts.yml`** in the plugin's data folder — not just on a
clean shutdown. That means:

- Logging off and back on mid-boost: the boost is still there, and you'll
  get a reminder message with the time remaining. Logging off freezes the
  boost's remaining time rather than letting it burn down while you're
  offline; logging back in resumes it from where it left off.
- A server crash or force-kill: whatever was last written to `boosts.yml`
  is picked back up on the next boot. On enable, any entry whose expiry
  timestamp has already passed while the server was down is discarded.

`boosts.yml` looks like this:

```yaml
active-boosts:
  8b56cdb4-1a3e-4f1a-9c2e-2e0c1a2b3c4d:
    multiplier: 2.0
    expires-at: 1751500000000   # epoch millis
    tier: medium                # omitted if the tier isn't known (e.g. a raw multiplier/duration was applied directly)
paused-boosts:
  3f2c9a11-...:
    multiplier: 1.5
    remaining-millis: 842000
    tier: small
```

You generally shouldn't need to touch this file by hand, but it's plain
YAML if you ever want to script something around it. **All persistence is
local YAML — there's no MySQL, Redis, or other external database involved**,
so each server running this plugin keeps its own independent `boosts.yml`.

Redeemed vouchers are tracked separately in **`vouchers.yml`** (just a
flat list of spent voucher IDs) — see "Vouchers" above.

## Automatic cache purging

Since paused boosts (players who logged off mid-boost) don't expire on
their own — offline time shouldn't burn through a boost — a player who
quits and never comes back would otherwise leave a permanent entry in
`boosts.yml` forever. A periodic task sweeps the file to keep it lean,
configurable under `cache-purge:` in `config.yml`:

- `enabled` — turn the periodic sweep on/off
- `interval-hours` — how often the sweep runs (default: every 24 hours)
- `max-paused-age-days` — a paused boost is removed once its owner hasn't
  been seen on the server in this many days (default: 30). Set to `0` to
  keep paused boosts indefinitely and only clean up genuinely-expired
  active entries.

The sweep also acts as a safety net for active boosts that expired but
somehow weren't cleaned up by their own scheduled expiry task (e.g. after
a crash-recovery reload) — this is on top of, not instead of, the normal
per-boost expiry handling described above.

## Config migration

`config-version` at the top of `config.yml` tracks the config's
structure, not its values — don't edit it by hand. If you update the
plugin and it detects an older `config-version` on startup, it migrates
your config automatically before anything else loads:

- Your existing values are preserved wherever the corresponding setting
  still exists in the new version.
- Settings that no longer exist are dropped from the live file (but
  logged, and still recoverable — see below).
- The entire `boosts:` section is copied over as-is, so your custom tiers
  are never touched by a migration.
- The old file is always backed up first, as `config-old-v<N>.yml`, before
  anything is changed.
- The new file is built in a temporary file and only swapped in once the
  merge fully succeeds — if migration fails partway through, your
  original `config.yml` is left untouched and the plugin logs what to do
  next.

## Update checker

On startup, if `update-checker.enabled` is `true` (default), the plugin
checks Modrinth once, asynchronously, for a newer released version than
the one currently running. Nothing about this touches the main thread,
and nothing re-checks per player join — the result of that one startup
check is just cached and reused.

- If a newer version is found, it's logged to console immediately, and
  from then on any player with `xpboost.update.notify` (default: op) who
  joins gets a chat message with the new version and a download link
  (`messages.update-available`).
- Set `update-checker.notify-ops-on-join` to `false` to keep the console
  log but stop pinging players on join.
- Set `update-checker.enabled` to `false` to skip the check entirely (no
  network activity at all).

## PlaceholderAPI support

If [PlaceholderAPI](https://www.spigotmc.org/resources/placeholderapi.6245/)
is installed, XPBoost automatically registers placeholders for use in
scoreboards, tablists, action bars, or anywhere else your server displays
PlaceholderAPI placeholders. No configuration needed — it's detected and
registered automatically on enable, and skipped gracefully if
PlaceholderAPI isn't present.

| Placeholder                     | Returns                                                              |
|----------------------------------|-----------------------------------------------------------------------|
| `%xpboost_active%`               | `true` or `false`                                                    |
| `%xpboost_multiplier%`           | Current multiplier (e.g. `2.0`), or `1.0` if no boost is active      |
| `%xpboost_remaining%`            | Formatted time left (e.g. `4m 12s`), or empty if no boost is active  |
| `%xpboost_remaining_seconds%`    | Raw seconds left, or `0` if no boost is active                       |
| `%xpboost_tier%`                 | Tier name if known, otherwise empty                                  |

These only resolve meaningfully for **online** players — there's no
boost state worth displaying for a fully offline player on a
scoreboard/tablist.

## XP orb stacking (performance)

Vanilla Minecraft splits a large XP value into several separate orb
entities (there's a per-orb value cap), which gets worse the bigger a
boost multiplier is — a busy mob farm can end up with a lot of orb
entities sitting around, each one costing the server tick/collision/sync
work. `stack-orbs` in `config.yml` addresses this in two ways:

- `stack-orbs.enabled` — if `true`, every mob kill spawns exactly **one**
  orb carrying its full (boosted) XP value instead of letting vanilla
  split it up. Applies to all kills, not just boosted ones.
- `stack-orbs.merge-radius` — every `merge-interval-ticks`, any XP orbs
  within this many blocks of an online player get merged into one (catches
  orbs from simultaneous kills, TNT farms, other plugins, etc. — not just
  ones this plugin spawned). Set to `0` to disable this pass.
- `stack-orbs.merge-interval-ticks` — how often (in ticks, 20 = 1 second)
  the merge pass runs.

## Safety limit

`max-multiplier` in `config.yml` is a hard ceiling on any XP multiplier
the plugin will ever apply — whether from a tier, from `/xpboost set`,
from a voucher, or from anything already active/paused/saved on disk.
Anything above it gets capped down (with a warning logged) rather than
applied as-is, so a typo like `150` instead of `1.5` can't hand out an
absurd boost.

This setting itself can never exceed `10.0` — that ceiling is hard-coded
into the plugin, not configurable, so a mistake here can't compound into
an effectively-uncapped multiplier. Lowering `max-multiplier` and running
`/xpboost reload` retroactively re-caps anything already active or paused
for a player, including offline players' saved boosts, not just new
boosts going forward.

## Compatibility with other plugins (McMMO, economy plugins, etc.)

This plugin **only** reads and multiplies `EntityDeathEvent.getDroppedExp()`
— the plain vanilla XP orb value. It does not:

- Touch McMMO's internal skill XP/leveling system. McMMO tracks its own
  XP per skill separately from vanilla orb XP, so a boost here has no
  effect on McMMO skill gains (which is usually what you want — this is
  purely a "vanilla leveling" boost).
- Touch any economy balance (Vault or otherwise). Nothing in this plugin
  calls an economy API.
- Cancel or block the death event, so other plugins' loot/drop logic still
  runs normally.

If you're running other plugins that *also* modify vanilla dropped XP
(e.g. a custom loot or leveling plugin), this plugin's HIGH-priority
listener will multiply whatever value they've already set, rather than
overwriting it outright — so multiple such plugins should stack instead
of fighting each other. If you hit an actual conflict, the fix is usually
just to lower/raise this plugin's `EventPriority` in `MobDeathListener`
relative to the other plugin's, so ordering matches what you want.

XPBoost soft-depends on PlaceholderAPI (see above) — it's fully optional
and the plugin works normally without it, just without the placeholders.
The Modrinth update check (see above) is the only network activity this
plugin ever performs, and only if `update-checker.enabled` is left on.

## Building

Requires Java 17+ and Maven, with internet access to pull the Paper API:

```bash
mvn clean package
```

The compiled plugin will be at `target/XPBoost.jar` — drop that into
your server's `plugins/` folder and restart (or `/reload` if you don't
mind the quirks that comes with).

This plugin is built against `io.papermc.paper:paper-api` and is intended
to run on **Paper** (or a Paper fork like Purpur). It should also load on
plain Spigot since it only calls standard Bukkit API, but persistence and
timing were written/tested with Paper's scheduler behavior in mind.