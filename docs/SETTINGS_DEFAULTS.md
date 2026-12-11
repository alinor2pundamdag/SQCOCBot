# SETTINGS DEFAULTS — Phase A choices (checklist §1)

Rule (FULL_PARITY_PLAN): spending/action toggles OFF; read-only/collect/rewards/stats ON only
where §1 proves a default, else OFF. bot.json defaults = `bot.example.json` verbatim where
present, else checklist §1 proven value (marked [bot.json] in checklist). Personal bot.json
values were NOT copied (request army = example sample only).

## bot.json (45 checklist leaves; 44 schema fields — `villages.order` is one list of 2)
All from bot.example.json / checklist §1: watchdog.restart_after_crash=true, collect.on=true,
snacks.on=false (Builder Bite/Lab Licorice=true), request.on=false, settings.enabled=true,
remove="unneeded", army troops Dragon=1/Balloon=2/Electro Dragon=1, spells Freeze/Haste/
Ice Block/Poison=1, siege Log Launcher/Flame Flinger/Troop Launcher=1, donate.on=false,
reserve=0, order="bottom_first", max_taps=120, gem_donations=false, upgrades.on=false,
helper_hut=false, max_per_run=3, attacks.on=false, per_turn=1, strategy="drag",
builder_base.on=false, visit="star_bonus", plan="the_night_witches", clock=true,
every_minutes=240, max_battles=6, upgrades=false, walls.on=false, walls.pay="elixir",
walls.to_level=5, villages.on=false, order=[1,5], rule="turns", turns=1.
Note: `upgrades.helper_settings={}` kept as empty container (present in example, non-leaf).

## app-settings.json prefs.* (53 keys) — defaults chosen (checklist proves names only)
| key | default | rationale |
|---|---|---|
| lang | "en" | plan rule |
| theme | "gold" | plan rule; enum gold/blue/red |
| motion, notif, crashAuto, wdRestart | true | plan rule (§2 report default on) |
| wdBoot | false | plan rule (no auto-start surprise) |
| emPrev | true | read-only preview, harmless |
| emClaim, emTake, emTook, emDl | false | emulator actions, opt-in |
| reload, restart | false | action toggles |
| farmOn, ranked, Farming, Ranked | false | attacks = spending/action, OFF |
| request, castleReq | false | request = action, OFF |
| donate, gemDon | false | spending, OFF (gem donations never automatic) |
| bbOn, mvOn | false | action/rotation, OFF |
| rwCollect, rwDaily, rwFree, rwGraves | false | rewards claim actions, OFF (opt-in) |
| snOn | false | snack use, OFF |
| statsOn | true | read-only stats book |
| bbFF, beOn | false | battle behaviour, OFF |
| capAuto, cpForgeClaim, cpForgeCraft, cpContrib | false | capital/forge spending, OFF |
| gamesAuto | false | clan games action, OFF |
| apprentice, labAsst | false | helper spending, OFF |
| donTroops, donSpells, donSiege, donSuper | false | donation categories, OFF |
| bbWalls | false | BB wall spending, OFF |
| clock | true | free Clock Tower boost only (checklist bb_clock_d) |
| bbGems | false | gem mine collect, OFF (conservative) |
| bbColl | true | collect-only, mirrors collect.on=true |
| cart | false | Elixir Cart collect, OFF (conservative) |
| maxLvl | false | max-level-only filter, OFF |
| removeU | true | mirrors request.settings.remove="unneeded" |
| upKeep | 0 | loot reserve amount, none set |
| bbEvery | 240 | mirrors builder_base.every_minutes=240 |
| bbBusy | false | "go when home busy" trigger, OFF |

`derived.villages` = [] initially; rows {account, profile, ...} keep settings on reorder.

## extras.json
shop_free_gift=false (checklist §1 proven default).

## manager.json (11 keys)
frida_ports {0:41403, 1:41413, 2:41367, 3:41433} (shipped values, checklist §1),
auto_fix_root=true (proven), frida_port_base=0 meaning auto (base+10*idx, next-free),
keep_performance=false (no proven default; opt-in), memu_install_dir="", adb_path=""
(empty = auto-detect on desktop; unused on Android), scan_fixed_drives=true,
scan_depth=3 (sane scan bounds; Android semantics: instance slots 0..3).

## Per-village template
assets/settings/profiles/villages/<account>/ = bot.json-shaped settings.json (schema defaults),
village.json {name:"", row:0, profile:1, account:"<account>"}, empty reads/upgrades/
bb-upgrades/bb-status/capital-status/clan-games-status JSON objects, empty stats.jsonl.
