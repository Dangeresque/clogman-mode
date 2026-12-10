# Clogman Mode

A RuneLite plugin that restricts item usage (and more!) based on Collection Log (clog) unlocks. Unlike bronzeman, this plugin only restricts collection log items, as well as _clog derived_ items.

> I made this plugin to make the game more fun to play, I hope it does the same for you. If you have any suggestions to improve the experience, raise an issue on github and let me know!

## Features

- Automatic tracking of new collection log unlocks
- Configurable restrictions including item usage, bank withdrawal, grand exchange purchasing, etc.
- Plugin side panel which shows all unlocked clog items and allows manual addition and removals of unlocks; play however you want!
- Configurable locked item dimming and gold clogman helm icon next to user's name in chat.
- Chat notifications of newly unlocked items, including derived items which depend on new clog unlocks, as well as clog requirements upon attempted usage of restricted items.
- Toggleable on-screen unlock popup whenever an unlock makes additional items available, showing how many extra items were unlocked and their names.
- Export and import of unlocks and manual locks as a JSON file from the side panel, to back them up, share a ruleset with other players, or combine unlocks from several accounts.

## Syncing your collection log
When you first install the plugin, it doesn't know what you've already unlocked. To sync:

1. Open your Collection Log in-game
2. The plugin reads every obtained item in the log and syncs your unlocks

You'll see a message: "Clogman: Synced X new items from your collection log."

Collection logs viewed from another player's house are ignored, as are Leagues, Deadman and beta worlds.

New unlocks are detected automatically from the game's own new item notice: the "New item added to your collection log" chat message or the "Collection log" popup, whichever you have on (the in-game "Collection log - New addition notification" and "Collection log - New addition popup" settings). If both are off, the plugin reminds you once per session, and new items only unlock when you next open your Collection Log.

## Exporting and importing unlocks
The Export and Import buttons at the bottom of the side panel save and load your unlocks and manual locks as a JSON file. Importing only ever adds: imported unlocks are treated as manual, and imported locks never override your own.

## How it works

#### Collection Log items
Any item that appears in the Collection Log is restricted until you obtain it. Once you get the drop and it's added to your collection log, the item becomes unlocked.

#### Derived items
Items crafted from collection log items are also restricted until you unlock their dependencies. For example:

- Tormented bracelet requires: Zenyte shard, Onyx
- Confliction gauntlets requires: Zenyte shard, Onyx, Mokhaiotl cloth, Demon tear

#### Restriction logic
An item is only restricted if **every** way to get it requires collection log items. If there's any recipe that doesn't need a clog item, the item won't be restricted.

#### Unlock Exceptions
The **Unlock Exceptions** settings (collapsed by default) relax what counts as unlocked. Unticked is strict, ticked relaxes the rules. The defaults are recommended, but customise them however you like.

- **Unlock When Craftable** - a clog item unlocks once the clog items needed to craft it are unlocked, e.g. Onyx from Uncut onyx. On by default.
- **Unlock All Clue Items** - all Treasure Trail rewards. Off by default.
- **Unlock All Shop-Buyable Items** - clog items sold in shops, e.g. Uncut onyx for tokkul. Blanket: also covers reward shop gear like Graceful and Void, where buying *is* how you earn the slot. Off by default.
- **Unlock All Drop-Obtainable Derived Items** - derived items that also drop directly, e.g. Splitbark body from the Chaos Fanatic. Never applies to clog items, since obtaining one as a drop is what fills the slot. Off by default.

These replace the older **Unlock Rules** options, which had the opposite polarity. Your old settings are carried over the first time the new version starts.

Manual unlocks and locks override all of these. A manually locked item stays locked along with anything depending on it, so locking Onyx also keeps Amulet of fury locked.

Exactly what is blocked, and why, is specified in [docs/BLOCKING_RULES.md](docs/BLOCKING_RULES.md).

#### Restricted item data
The plugin includes a pre-generated JSON file (`clog_restrictions.json`) containing collection log items, derived items with their clog dependencies, and clog items craftable from other clog items. It is built by the generator in [`generator/`](generator/).

#### Data updates
The data is regenerated from the wiki every day. With **Keep Data Up To Date** on (the default, under **Data Updates**), the plugin checks once a day for a newer copy on the `data` branch of this repository on GitHub, instead of waiting for a plugin update. GitHub sees your IP address when it does; nothing about you or your account is sent. A download is only used if it passes the plugin's checks, and only while you are logged out, so nothing becomes locked in the middle of the game. You'll get a chat message on your next login when that happens. Turn the option off to go back to the data that came with the plugin; your unlocks are kept either way.

Collection log slots added to the game after the data was built are read from the game's own collection log on login and restricted right away, whatever this option is set to. Items made from them follow with the next data update.

#### Attribution
Item, recipe, shop and drop data comes from the [Old School RuneScape Wiki](https://oldschool.runescape.wiki/), licensed under [CC BY-NC-SA 3.0](https://creativecommons.org/licenses/by-nc-sa/3.0/).

