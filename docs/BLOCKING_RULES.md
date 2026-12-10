# Clogman Mode Blocking Rules

This document is the canonical specification of what Clogman Mode blocks and why.
It covers how the restriction data is built, the data file format, the plugin's
config options, the checks every data update must pass, and the limits of what a
RuneLite plugin can enforce.

## 1. Core principle

> An item is blocked if, and only if, **every** way to obtain it (directly or by
> crafting/upgrading) requires at least one Collection Log item the player has not
> unlocked, unless an Unlock Exception the player has turned on exempts that route.

Examples:

- **Tormented bracelet** needs Zenyte shard and Onyx. It stays blocked until both
  are unlocked.
- **Amulet of fury** needs Onyx. Manually locking Onyx keeps the amulet blocked
  too.
- **Onyx bolt tips** can be cut from Onyx, but they are also sold in a shop, so
  they are never blocked.

Everything follows from general rules that implement this principle. The engine
does not use per-item special cases, name-suffix regexes or hand-written
dependency lists. The only manual input is a small, auditable
`manual_recipe_additions.json` for real game mechanics that the OSRS Wiki's
recipe tables do not record (see Rule 2).

## 2. Data sources and ownership

| Source | Runs in | Produces |
|---|---|---|
| OSRS Wiki: `Module:Collection_log/data.json`, the Bucket API (`infobox_item`, `recipe` with `page_name_sub`, `storeline`, `dropsline`) and wikitext `options` for multi-page item titles | Daily GitHub Action (Python generator) | `v2/clog_restrictions.json` and a human-readable `CHANGELOG.md` on the `data` branch |
| Live OSRS client (Collection Log enums `2102` / `3721`, item set enum `1034`) | Plugin (Java 11) | Blocks any Collection Log slot added to the game after the last data refresh and every Grand Exchange item set with a restricted piece, tracks the player's unlocks and enforces restrictions |

The generator is the only source of item blocking rules. The plugin reads its
output and adds nothing except what it reads from the live client: brand-new
Collection Log slots, and the Grand Exchange item sets.

The OSRS Wiki has no recipe for packing an item set at a Grand Exchange clerk,
so the data never restricts a set. The plugin reads the sets from the game's
own enum `1034` (set item -> an enum whose key `-1` is the set itself and keys
`0` and up are its pieces), the enum the Item Sets interfaces (`451` and its
inventory side `430`) use. A set needs every piece, so it becomes a derived
item whose ways to unlock it are every combination of one way for each
restricted piece, kept subset-minimal, smallest first and at most 50, as the
generator keeps them. A Collection Log piece needs itself; a derived piece
brings its strict and drop-free dependencies. A set with no restricted piece
(Rune armour, the plain d'hide and potion sets, the relic hunter sets, ...) is
never restricted, and a set whose ID the data already has is left to the data.
New Collection Log slots are added first, so a set of new items is restricted
too. A restricted set is blocked like any other item (buying, withdrawing,
using), but the Item Sets interfaces' `Pack`, `Unpack` and `Contents` options
are never blocked, so a locked set can always be unpacked.

Besides these, the plugin has three small static tables. The first
(`PrayerRestriction`) maps the prayers unlocked by Collection Log items to
those items (see Restrict Prayers in §6):

| Prayer | Collection Log item | Unlock varbit | Quick-prayer bit | Policy |
|---|---|---|---|---|
| Rigour | Dexterous prayer scroll (`21034`) | `5451` | `24` | Blocked |
| Augury | Arcane prayer scroll (`21079`) | `5452` | `27` | Blocked |
| Preserve | Torn prayer scroll (`21047`) | `5453` | `28` | Blocked |
| Zeal | Horn of Bran (`34679`) | `16578` | `26` (shared with Piety) | Warned about only |

The quick-prayer bit of a prayer is its prayer ID, param `630` of its prayer
object in the game cache.

The second (`PohFixture`) maps the player-owned house fixtures that only a
Collection Log item can build to the item that builds them (see Restrict POH
Fixtures in §6). A fixture is locked exactly when that item is locked, so its
dependencies, Unlock Exceptions and manual locks all come from the data file:

| Fixture | POH object IDs | Locked while this item is locked | Which needs |
|---|---|---|---|
| Ornate rejuvenation pool | `29241`, `40848` (Frozen), `49993` (Fiery) | Anti-venom(4) (`12905`) | Zulrah's scales |
| Occult altar | `31858`-`31861`, shown by the multiloc `29150` | Pharaoh's sceptre (uncharged) (`26945`) | itself |
| Ancient altar | `29147` | Pharaoh's sceptre (uncharged) (`26945`) | itself |
| Wilderness obelisk | `31554` | Ancient crystal (`21804`) | itself |
| Mounted Xeric's talisman | `33411`-`33415`, `33419` (wall decorations) | Xeric's talisman (inert) (`13392`) | itself |

Only these house objects are matched. The Desert Treasure ancient altar
(`6552`), the Wilderness obelisks, plain rejuvenation pools (`29239`, `40846`)
and the mounted Digsite pendants (`33416`-`33418`, `33420`) are never touched.
A house occult altar spawns as `29150`, whose impostor (chosen by the spellbook
varbit `4070`) is the altar shown, so the plugin always resolves an object's
impostor before matching it. `test_live_data.py` checks that each fixture's
wiki facility (`text:ornate rejuvenation pool`, `text:occult altar`,
`text:ancient altar`, `text:obelisk (construction)` and
`text:mounted xeric's talisman`) has the same strict and drop-free
dependencies as its item.

The third (`SailingFacility`) maps the boat facilities that only Collection
Log items can build to every item they need (see Restrict Sailing Facilities in
§6). A facility is locked while any of its items is locked. Each object ID is
one boat size or state, and every part is a `GameObject` in its boat's
WorldView. Interactive facilities are blocked; passive parts never are, because
blocking the helm, the sails or the cargo hold could strand a player at sea or
trap their cargo:

| Facility | Boat object IDs | Locked while any of these is locked | Kind |
|---|---|---|---|
| Dragon cannon | `59452` | Dragon nails (`31406`), Dragon metal sheet (`31996`), Dragon cannon barrel (`32115`) | interactive |
| Dragon salvaging hook | `60489` (raft), `60496`, `60509`, `60510` (large) | Dragon nails, Broken dragon hook (`31961`), Dragon metal sheet | interactive |
| Cotton trawling net | `59758`, `59762`, `59766` (large starboard and port) | Ray barbs (`31959`) | interactive |
| Hemp trawling net | `59757`, `59761`, `59765` | Ray barbs | interactive |
| Gale catcher | `59685` (off), `59686` (on) | Swift albatross feather (`31952`) | interactive |
| Fathom pearl | `59768` | Dragon nails, Echo pearl (`31946`), Dragon metal sheet | interactive |
| Chum spreader | `59751`-`59754` | Narwhal horn (`31954`) | interactive |
| Greater teleportation focus | `59716` | Bottled storm (`31949`) | passive: its only option is `Modify` |
| Dragon keel | `59522`, `59529` | Dragon keel parts (`32017`) | passive |
| Dragon helm (rosewood steering) | multilocs `59572`, `59594`, `59616`, shown as `59573`/`59574`, `59595`/`59596`, `59617`/`59618` (in use/idle) | Dragon metal sheet | passive |
| Rosewood mast and cotton sails | `59536`, `59543`, `59550` (the mast) | Dragon nails | passive |
| Fremennik sail | `63915`, `63917`, `63919` | Fremennik sail fabric (`35029`) | passive |
| Ghostly sail | `63916`, `63918`, `63920` | Ghostly sail fabric (`35031`) | passive |
| Rosewood cargo hold | multilocs `60257`, `60271`, `60285`, shown as `60601`/`60602`, `60627`/`60628`, `60641`/`60642` (empty/holding cargo) | Dragon nails | passive |

Lower tiers, the cotton sails objects (`29508`, `29518`, `29528`, shared with the
unrestricted ironwood mast), the rosewood hull (which logs can also build) and
the cosmetic trims, paints and flags are never touched. A Dragon keel can be
built from Dragon keel parts or Large dragon keel parts. Both drop and both
need Dragon metal sheet otherwise, so the smaller parts stand for both, and
Unlock All Drop-Obtainable Items frees the keel. `test_live_data.py` checks that
each facility's wiki facility has the strict and drop-free dependencies of
needing all of its items.

## 3. Data format: `v2/clog_restrictions.json`

The schema version is part of the path, so an older plugin can never misread
newer data. A future breaking change moves to `v3/`.

### Top level

| Field | Meaning |
|---|---|
| `schemaVersion` | Always `2` for this format. The plugin rejects any other value. |
| `revision` | Monotonic integer. `0` is the bootstrap copy bundled in the plugin jar. `1` and up are assigned only by the `data` branch publisher. |
| `generated` | UTC timestamp of the generator run. |
| `stats` | Source counts and summary counts used by the CI gates. |
| `collectionLogItems` | Map keyed by each Collection Log slot's primary item ID. |
| `derivedItems` | Array of non-clog items that are clog-restricted. |

The jar's bundled copy is always either the `revision: 0` bootstrap or a
byte-for-byte copy of a published `v2/clog_restrictions.json` from the `data`
branch, so a local build never claims a revision the `data` branch did not
publish.

### `collectionLogItems`

Keyed by primary item ID (a string), so same-named slots stay separate. For
example, the Graceful hood slots `11850` (Rooftop Agility), `21061` (Brimhaven
Agility Arena) and `30045` (Colossal Wyrm Agility) are three distinct entries.
Dependencies everywhere in the file refer to Collection Log items by these
primary IDs.

```json
"6573": {
  "name": "Onyx",
  "tabs": ["Chambers of Xeric"],
  "all_ids": [6573],
  "craftable_from": [[6571]]
}
```

| Field | Meaning |
|---|---|
| `name` | Display name. |
| `tabs` | Collection Log tabs the slot appears in. |
| `all_ids` | Every item ID that counts as this slot, such as charged or alternate versions. |
| `craftable_from` | Optional. Subset-minimal sets of *other* Collection Log items that can craft this one. Example: Onyx from Uncut onyx. |
| `shop_buyable` | Optional, present only when `true`. An NPC shop stocks the item. |

### `derivedItems`

An array sorted by `min(item_ids)`. Entries are not keyed by name, so no name
collisions or disambiguation strings are needed.

```json
{
  "name": "Tormented bracelet",
  "item_ids": [19544],
  "clog_dependencies": [[6573, 19529]]
}
```

| Field | Meaning |
|---|---|
| `name` | Display name. |
| `item_ids` | Item IDs this entry owns. |
| `clog_dependencies` | Subset-minimal alternative sets of Collection Log IDs. The item is unlocked when **any one** set is fully unlocked. Here: Onyx and Zenyte shard. |
| `drop_obtainable` | Optional, present only when `true`. The item also drops directly from a monster or reward. |
| `clog_dependencies_drop_free` | Optional. Dependencies when drop-obtainable derived items (the item itself or any intermediate) count as free. An empty array `[]` means the item is unrestricted in that mode. Absent means unchanged from `clog_dependencies`. |

## 4. How the blocklist is built

### Rule 1: Identity and disambiguation

- Every wiki item is identified by `(page_name, item_name)`, never by display name
  alone. Recipe outputs and materials are resolved with `page_name_sub` and the
  page they appear on.
- Same-named Collection Log slots stay distinct (the three Graceful sets, the
  Chompy bird hats, the two Rum slots). Each slot maps to its own identity, so
  `all_ids` never leak between slots.
- If a recipe names a material that matches several Collection Log slots by
  display name, the material resolves to an **OR** over those slots.
- Some Collection Log IDs are placeholder IDs that appear on no wiki item page.
  Each slot is mapped by item ID first, then by default-version display name (for
  example, the Coal bag slot `25627` maps to the real Coal bag `12019`; Gem bag,
  Plank sack and Unsired work the same way). If both fail, the slot maps to its
  own ID only and is logged. Today that applies only to the four Golden special
  attack slots (`24868`-`24871`).

### Rule 2: Building the dependency graph

The graph comes from four general sources:

1. **Wiki recipes**, disambiguated by `page_name_sub`.
2. **`manual_recipe_additions.json`**, for gates the wiki's material tables do not
   record. Examples:
   - Runescroll of bloodbark (`25481`) and Runescroll of swampbark (`25478`)
     depend on the Collection Log items Bloody notes (`25476`) and Tree wizards'
     journal (`25474`). Each Bloodbark and Swampbark armour piece requires having
     read its runescroll. The runescrolls' drop sources are ignored, so the Shade
     Catacombs chests cannot bypass the book when drops count as free.
   - Malformed infernal blend comes only from failed smithing with Oathplate
     shards.
3. **Wiki page siblings** (applied repeatedly until nothing changes). An item on
   the same wiki page as other versions, with no recipe of its own, inherits an
   OR over its siblings when every sibling with a known origin is clog-restricted
   and the item is neither shop-buyable nor an ingredient of its siblings. This
   covers charging, imbuing, decanting, pet transmogs and `(l)` / `(broken)` /
   `(inactive)` states without any name-suffix rules. These variants are
   recorded so that a direct drop of a charged or alternate form never counts as
   drop-free.
4. **Multi-page Revert / Dismantle links.** An item with no recipe, sibling link,
   shop or drop of its own, whose wiki `options` include `Revert` or `Dismantle`
   and whose display name matches restricted items on other pages, is linked as an
   OR over all of those items. Example: the Trailblazer Reloaded infernal
   cosmetics (`30342`, `30343`, `30345`-`30348`) revert to the restricted base
   items, so they inherit those restrictions. Gauntlet crystal tools, rotten weapons, Deadman weapons,
   Castle Wars cloaks and Graceful recolours are correctly left untouched by this
   rule.

### Rule 3: Cycles and minimal dependency sets

- **Unsourced cycles.** Items whose every recipe loops back with no outside entry
  point (dyed capes, elemental staves, Crystal crown recolours) must enter
  the game from some clog-free source the wiki does not record, so they are
  treated as free base items. The generator logs these items and CI gates any
  change to the set.
- **Cheapest-first fixpoint.** A recipe cannot satisfy itself through a cycle (for
  example, Crystal helm and Crystal helm (Iorwerth) do not unlock each other).
- **Subset-minimal sets.** Only strict supersets are dropped: `{A}` and `{B, C}`
  are both kept, `{A, B}` is dropped when `{A}` exists. Sets are put in a
  canonical order (smallest first, then by sorted members) before a cap of 50
  sets per item is applied.
- An item is restricted if no non-circular path resolves to the empty set.

### Rule 4: Alternative unlock routes

- **`craftable_from`**: subset-minimal sets of *other* Collection Log items that
  craft a Collection Log item, excluding self-loops.
- **`shop_buyable`**: set on any Collection Log item that an NPC shop stocks.
  Some reward shops credit the Collection Log on purchase (for example, Graceful
  from Grace's shop in the Rogues' Den); others do not.
- **Shop-sold non-clog items** (currently Crystal bow, Crystal shield and Onyx bolt
  tips) are treated as clog-free base items, so they and anything made only from
  them are never blocked.
- **`drop_obtainable`**: a second resolution pass over the same graph treats as
  free every item that drops directly, except Collection Log items, their
  variants and items whose drop sources are ignored by Rule 2. The result ships
  as `clog_dependencies_drop_free` only when it differs from
  `clog_dependencies`. Example: Splitbark body drops from the Chaos Fanatic, so in
  this pass Bloodbark body no longer needs Fine cloth.

### Rule 5: Pruning no-op restrictions

A derived item's restriction is dropped as pointless only when **all four** of
these hold:

1. The derived item has no tradeable IDs.
2. Every Collection Log item in its dependency sets is untradeable.
3. No recipe path below it passes through a tradeable, clog-gated intermediate.
   Example: plain Soulreaper axe stays restricted, so the untradeable Soulreaper
   axe (o) made from it stays restricted too.
4. None of its dependency Collection Log items is `shop_buyable`. Otherwise a
   player could buy the untradeable clog item from a shop that does not credit
   the log and freely use everything made from it (for example, the Golden
   prospector set, Abyssal lantern variants and the Gem sack).

If all four hold, the player can only ever own the item after unlocking its
dependencies, so the restriction adds nothing.

## 5. CI invariants

Every daily data run and every pull request touching the generator must pass:

1. **Unique ID ownership.** Every item ID belongs to at most one entry across
   `collectionLogItems` and `derivedItems`. IDs claimed by several wiki names or
   pages are assigned deterministically: default version first, then the lowest
   page title. A new ownership conflict puts publishing on a 3-day hold.
   At runtime, if a live Collection Log slot's ID also appears in `derivedItems`,
   the Collection Log entry wins and the derived entry is ignored for that ID.
2. **Bounded self-ID slots.** The set of Collection Log slots that map only to
   their own ID (today, the four Golden special attacks) may not grow.
   An unexpected collapse of an ambiguous material name onto Collection Log
   slots (Rule 1) also fails the run, and any change to the set of unsourced
   cycle items (Rule 3) is gated.
3. **Zero unresolved manual entries.** Every output and material in
   `manual_recipe_additions.json` must resolve to a wiki item.
4. **Zero unexpected restricted derived items without an item ID.** Only
   non-inventory POH and Sailing facilities are allowlisted.
5. **Tradeability is complete.** Every Grand Exchange tradeable item ID is known
   to the generator, so a missing wiki `tradeable` flag cannot silently enable
   Rule 5 pruning.
6. **Determinism.** Two runs with different `PYTHONHASHSEED` values produce
   byte-identical output.
7. **Source and diff gates.** The run fails on any API error, a truncated Bucket
   page, a loss of more than 50% of any source, or a reference to a Collection Log
   ID that does not exist. Large swings (more than 5% of IDs added, more than 2%
   removed, or more than 5% of entries changed) put publishing on a 3-day hold
   that clears on its own.

## 6. Plugin config

### Restrictions

Ticked means the restriction is enforced.

| Option | Default | Behaviour |
|---|---|---|
| Restrict Grand Exchange | On | Locked items are greyed out in Grand Exchange search results, and clicking one is blocked with a chat message listing what unlocks it (at the Grand Exchange, region `12598`). Confirming a buy offer for a locked item is also blocked, which covers the routes that skip the search results: "Buy again" from the offer history and modifying an offer. Selling is never restricted. Applies on standard worlds. |
| Restrict Item Usage | On | Locked items are greyed out and their restricted menu actions are blocked. A locked worn item, in the equipment tab or the bank's worn items view, keeps only `Remove`, `Bank`, `Examine`, `Check`, `Empty`, `Uncharge`, `Dismantle`, `Revert`, `Detach` and `Cancel`: every other option of the game's, such as `Operate` or a teleport destination, is greyed out, deprioritized and blocked. Options added by other plugins are left alone. The item is read from the worn items container by slot, as a worn slot's menu entry does not name it. |
| Restrict Bank Withdraw | On | `Withdraw` options are blocked for locked items in the bank, including the potion storage, where locked potions are dimmed like bank items. A potion storage row holds the `Withdraw` options and its sprite holds the potion, so the potion is found from the row clicked. Choosing which dose to withdraw (`1 Dose` to `4 Dose`), favouriting, depositing and examining are never blocked. |
| Restrict Prayers | On | While the account has Rigour, Augury or Preserve but its prayer scroll is locked, activating the prayer is blocked, as are ticking it in the quick-prayer setup and activating quick-prayers while it is ticked. The prayer is dimmed with a red lock. Zeal permanently replaces Piety, so it is never blocked: while the Horn of Bran is locked it gets an amber outline and tooltip and a chat warning once per session when it is on. Choosing "Yes." to give up a locked Horn of Bran (which unlocks Zeal) is blocked, and carrying one is warned about once per session. Deactivating prayers, untoggling quick-prayers and Setup are never blocked, and prayers are never turned off for the player. |
| Restrict POH Fixtures | On | While the item that builds a house fixture is locked (see §2), every option that uses it is greyed out, deprioritized and blocked with a chat message listing what unlocks it, in your own house and in anyone else's. `Examine`, `Remove`, `Revert`, `Remove-decorations`, `Walk here` and `Cancel` are never blocked. The fixture is also greyed out in the world with a translucent fill and a red padlock, and gets a red outline while hovered; the model itself is never changed, so this works with the GPU and 117 HD plugins. Applies on standard worlds. |
| Restrict Sailing Facilities | On | While any item a boat facility needs is locked (see §2), every option that uses an interactive facility, such as the dragon cannon's `Operate` or the gale catcher's `Activate`, is greyed out, deprioritized and blocked with a chat message naming the locked items and what unlocks them, on your boat and on anyone else's. `Examine`, `Remove`, `Walk here`, `Cancel`, `Modify`, `Check-ammunition`, `Reset-ammunition`, `Raise`, `Collect-from` and `Deactivate` are never blocked, so a net's catch, a cannon's ammunition and the facility itself can always be taken back. Locked interactive facilities are greyed out in the world like house fixtures. Passive parts (the dragon keel, helm, mast, sails, cargo hold and greater teleportation focus) are never blocked, so a player can always sail home and empty the hold. On your own boat they get an amber outline and a warning badge, with no fill, and a chat warning once per part per session. Boats hidden for overlapping another are not drawn. Applies on standard worlds. |

Outside worn equipment, restricted menu actions are verbs that gain value from an item: `Wear`,
`Wield`, `Equip`, `Eat`, `Drink`, `Use`, `Read`, `Open`, `Rub`, `Break`,
`Activate`, `Commune`, `Fill`, `Operate`, `Invigorate`, `Charge`, `Teleport` and
`Attach`. Verbs that extract resources (`Empty`, `Uncharge`, `Dismantle`,
`Revert`, `Detach`) are never blocked, so a data update or a manual lock can
never trap a player's materials inside an item.

### Unlock Exceptions

This section is collapsed by default. Every option has the same polarity:
unticked is strict, ticked relaxes the rules. Manual unlocks and manual locks
always override these options; a manually locked item stays locked along with
everything that depends on it.

| Option (`keyName`) | Default | Behaviour |
|---|---|---|
| Unlock When Craftable (`unlockCraftableClogItems`) | On | A Collection Log item unlocks once you have unlocked the Collection Log items needed to craft it. Example: Onyx unlocks with Uncut onyx. |
| Unlock All Clue Items (`unlockAllClueItems`) | Off | All Treasure Trail Collection Log items, and items made only from them, are unlocked. |
| Unlock All Shop-Buyable Items (`unlockAllShopBuyable`) | Off | Collection Log items stocked by an NPC shop are unlocked. Example: Uncut onyx, sold for Tokkul. Includes reward shops that do credit the log. |
| Unlock All Drop-Obtainable Derived Items (`unlockAllDropObtainable`) | Off | Derived items that also drop directly are unlocked and stop counting as dependencies for items made from them. Example: Splitbark body drops from the Chaos Fanatic, so Bloodbark body no longer needs Fine cloth. Never applies to Collection Log items, since getting one as a drop is what fills the slot. |

These options replace the older `restrict*` rule options, which had the opposite
polarity. On the first start after upgrading, the plugin migrates each legacy key
once to its exact inverse, so existing players keep identical behaviour.

### Data updates

| Option (`keyName`) | Default | Behaviour |
|---|---|---|
| Keep Data Up To Date (`keepUpToDate`) | On | Once a day, downloads `v2/clog_restrictions.json` from the `data` branch of `Dangeresque/clogman-mode`. A new file is applied only while logged out. If the download fails or the file fails validation, the plugin keeps the newest valid copy it has, falling back to the bundled one. |

Collection Log slots added to the game since the last data refresh, and the
Grand Exchange item sets, are read from the live client and blocked
immediately, whatever this option is set to.

## 7. Enforcement scope and honour-system limits

The plugin can only act on what RuneLite exposes: menu entries, widgets and item
containers. Some things cannot be prevented and rely on the player's honour:

- **Passive effects.** Items that work just by being carried (for example, a
  Rune pouch supplying runes, or tools such as a Dragon pickaxe used automatically
  by a skilling action) have no menu action to block.
- **Already-equipped items.** The plugin cannot unequip anything. When a locked
  item is equipped, it shows a chat warning once per item per session.
- **Existing Grand Exchange offers.** Confirming a new or modified buy offer for
  a locked item is blocked, but the plugin cannot abort offers. A buy offer
  placed before the item was locked (or with the plugin off) keeps running.
- **Boat parts already built.** A locked keel, helm, mast, sail or cargo hold
  keeps working: the plugin only marks it on your own boat and warns once per
  session, because blocking it could strand you at sea or trap your cargo.
  Cosmetic trims, paints and flags are never restricted.
- **Prayers already on.** The plugin never turns a prayer off. If a restricted
  prayer is already on, for example at login, it shows a chat warning once per
  prayer per session.
- **Horn of Bran by keyboard.** Choosing "Yes." in the Horn of Bran dialog with
  the keyboard (`1`) skips the menu, so only clicking it is
  blocked. Carrying a locked horn shows a warning to choose No.
- **Deadeye and Mystic Vigour.** Their prayer scrolls are untradeable, so an
  account can only have these prayers by getting the scroll, which fills its
  Collection Log slot. They are not restricted.
- **Other account unlocks.** Items such as the Rite of vile transference,
  Teleport anchoring scroll, Fractured Archive elemental fragments, Ash covered
  tome and Saradomin's light unlock something for the account when used.
  Restrict Item Usage covers the item itself while it is locked, but an unlock
  the account already has keeps working and has nothing left to block.
- **Trading, ground items and other players.** Picking up, trading for or
  receiving a locked item is not blocked. Using it is.
- **Manual overrides.** Players can unlock or lock any item by hand from the side
  panel. The rules in this document describe the default experience, not a
  tamper-proof one.
