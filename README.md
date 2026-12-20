# SkyBlock Flipper (Fabric, Minecraft 26.1.2 and 26.2)

A client-side flip finder for Hypixel SkyBlock. It reads Hypixel's public price data and shows flips in its own in-game window. Clicking a row opens the matching Hypixel menu (`/viewauction`, `/bz`, `/viewrecipe`), and new auction snipes pop up as toasts.

**It never buys, sells, lists or clicks anything for you.** You do every purchase yourself. Don't add auto-buying or auto-relisting: that counts as a macro and gets accounts banned. Hypixel doesn't approve specific mods, so like any third-party mod, use it at your own risk.

## Build and install

1. Install **JDK 25** (for example Eclipse Temurin 25).
2. In this folder run **`build-all.bat`** (Windows) or **`./build-all.sh`** (Mac/Linux). That builds one jar per Minecraft version into `dist/`:
   - `sbflipper-mc26.1.2-1.9.1.jar`
   - `sbflipper-mc26.2-1.9.1.jar`

   To build a single version: `gradlew build -Pmc=26.2` (or `-Pmc=26.1.2`). The first build downloads Minecraft and Fabric and takes a few minutes.
3. Copy the jar for your version into `.minecraft/mods`, together with **Fabric Loader 0.20.1+** and the **Fabric API** for that version.

To add another version, copy a file in `versions/`, fill in the values from https://fabricmc.net/develop, and point `compat=` at the matching folder in `src/compat/`. That folder holds the only class that differs between versions: 26.2 moved screens, chat and toasts under `gui`.

## The window

The window has two parts: **Flipping** (everything below) and **Money Making** (see further down). On a wide enough window (576+ GUI pixels, e.g. 1080p at GUI scale 3) both are groups in a sidebar, like SkyBlock Overhaul's settings; on a smaller one they're two buttons next to the title with tabs under them.

Press **B** (rebind it in Options > Controls > SkyBlock Flipper) or type `/flips` to open the **menu**: a card for each tool, plus the top flips and the best coins/hr right now (click one to open it). The Menu button in the window brings you back. To skip the menu, set "Start on" to Last tab in Settings.

- **Tabs:** Bazaar, Auctions, Craft, Forge, NPC, Orders, Search, Profit, AI helper, Settings.
- **Auction filters:** kind of item (weapons, armor, equipment, talismans, pets, tools, books, cosmetics, special, other), rarity, clean or upgraded, and a minimum profit for this list only (100k by default). Click a button for the next value, right-click for the previous one. Grey text next to them says how many flips your settings hide, and why.
- **AI helper tab (optional, free):** an AI model on your own PC picks the best of the current flips, bazaar movers and money methods for your budget and says why. It needs [Ollama](https://ollama.com) running with at least one model (`ollama pull qwen2.5:7b` is about 5 GB; `qwen2.5:14b` picks better but needs about 12 GB of graphics memory). No account, key or cost, and nothing is sent to the internet. The steps, warnings and "Sure?" column come from the mod's own numbers, not from the AI. It only suggests; nothing is bought for you. The game may stutter while it thinks.
- **Proven AH prices:** an item's value must be backed by at least 3 real sales (the median of what it sold for), or by 3 other listings priced within 25% of each other. A lone overpriced listing is never taken as the value, so a Pufferfish Mask with one 44M ask and no sales doesn't show a 44M flip. Hover a row to see which proof was used ("sales" or "listings"). Turn it off with "Proven prices only" in Settings.
- **Checked with SkyCofl:** before a flip is shown, its item is priced by [SkyCofl](https://sky.coflnet.com) and the value is capped at the median of what it really sold for (proof "skycofl"). Craft and forge outputs are capped the same way, and bazaar items SkyCofl marks as manipulated count as spikes. Turn it off with "SkyCofl" in Settings.
- **Title bar:** your session profit and money/hr, always visible.
- **Sorting:** click any column header to sort by it (high to low; names A to Z). Click again to reverse, a third time to go back to the tab's own ranking. Unknown values ("?") always stay at the bottom. Each tab remembers its sort until you restart the game.
- **Rows** are ranked best first. Hover a row for the full breakdown (prices, upgrades, recipe, fees). Click it to close the window and run the Hypixel command: `/viewauction`, `/bz` (needs a Booster Cookie) or `/viewrecipe`.
- **Tags:** `NEW` marks a listing that popped up as a snipe in the last 5 minutes. `SPIKE` means the price you'd sell at is well above its 7-day average, so it may be manipulated (these are hidden by default). `UPG` means most of its value is upgrades.
- **Speed column (Auctions):** how many of that item sold per day while the mod was watching. Hover a row for the 24h and 7-day average prices too. Set "Sort AH by" to speed in Settings to rank fast sellers first.
- **Right-click a row** on a flip tab to hide that item from every list. "Hidden items" in Settings shows how many and clears them.
- **Refresh** fetches prices now. The list also refreshes itself every 15 seconds while the window is open.
- **Settings tab** (several pages, use the Page button): budget, min profit, min AH profit %, upgrade value, min bazaar volume, min AH sales/day, spike limit, bazaar tax, craft pricing, AH sort, hide spikes/pets/cosmetics/books, cap budget at purse, snipe/order/watch pop-ups, HUD on/off and corner, alerts in chat, polling, only on Hypixel. Changes save straight away.
- The game keeps running behind the window; it doesn't pause.

**Profit tab:** tracks the coins you actually make.

- **Stats:** session profit, money/hr, time played, flips done, today, all time, profit from flipper picks, and what you're holding. Hover the stats for how they're counted.
- **Finished flips:** each sale matched to what you paid, with the profit. `PICK` marks items you bought from a snipe pop-up or a clicked row.
- **Holding:** items you've bought and not sold yet, with a suggested list price (lowest BIN − 1, or the best bazaar sell offer − 0.1), what you'd get after fees, and how long you've held it. Right-click one to stop tracking it (if you used it or gave it away).
- **Chart:** profit per day for the last 14 days (cycle the view button: Finished, Holding, Chart).
- **Export CSV** saves every finished flip to `config/sbflipper/profits.csv` for a spreadsheet.
- **Reset session** starts session profit and money/hr from zero. All-time totals stay.
- A "Flip done: +X" pop-up shows when you sell something you bought. You can turn it off in Settings.

How it works: the mod reads Hypixel's own trade messages in chat:

- AH buys: "You purchased X for N coins!"
- AH sales: "You collected N coins from selling X ... in an auction!"
- Bazaar: "[Bazaar] Bought / Sold Nx X for N coins!" and "[Bazaar] Claimed ..." for buy orders and sell offers

Each sale is matched to your oldest buy of the same item name (first in, first out). Profit = coins received − coins paid − an estimated AH listing fee (1/2/2.5%; listing fees aren't in any message). Money/hr counts only time spent on Hypixel. Sales of items you bought before tracking started, or that changed name (reforged, renamed), have no matching buy: they're listed as "untracked sales" and don't count as profit. History is saved to `config/sbflipper/profits.json`.

**Snipe alerts:** when a new BIN listing makes at least "Min snipe profit" (100k by default, separate from the lists' Min profit), you get:

- a big title in the middle of the screen ("SNIPE +97.0k" / item, price → value, [J] open), fading out after ~3 seconds;
- an alert sound (Pling, Bell, Chime, Level up, XP orb, Amethyst or Anvil; volume and 1-5 repeats);
- a small pop-up in the corner.

Press **J** to open the last snipe or watch alert. Each part has its own switch in Settings, and "Snipe alerts" turns them all off at once; "Test snipe alert" shows a made-up one with your settings. The title text is yours to change: `/flips set snipetitle &6&lSNIPE &a+{profit}` and `/flips set snipesubtitle {item} for {price}` (placeholders `{item} {profit} {price} {value} {pct} {key}`, `&` colour codes, `reset` for the default, `none` for no subtitle).

**Where alerts show:** snipes, the HUD and all pop-ups only appear in the Hub, on your Private Island and in the Garden (read from the tab list's "Area:" line), so they don't distract you in dungeons, Kuudra or slayer fights. Set "Alerts where" to Everywhere to change that.

**Everything can be switched off** in Settings: snipe alerts (and separately their title, sound, pop-up), outbid pop-ups, watch pop-ups, flip-done pop-ups, other alert sounds, status pop-ups, alerts in chat, the HUD, and background polling.

**Orders tab:** your bazaar buy orders and sell offers, picked up from Hypixel's "[Bazaar] Buy Order Setup!" / "Sell Offer Setup!" messages. Each shows your price, the best price now and a status: `TOP`, `OUTBID` or `FILLED`. When someone beats your price you get an "Outbid" or "Undercut" pop-up so you can go and fix it yourself. Click a row to open that item's bazaar page; right-click to remove it. Orders you claim or cancel drop off by themselves. An order placed before this version, or from another device, isn't known until you place a new one.

**Search tab:** type any item name to see its bazaar buy/sell or lowest BIN, plus the 7-day average. Right-click a result to watch it at 95% of the current price, or use `/flips watch 600m Hyperion` for an exact target. When a listing or bazaar price drops to your target you get a pop-up (and J opens it). With the box empty the tab lists your watches; right-click one to remove it.

**HUD:** a small card (top-left by default) with session profit, money/hr, how many orders are outbid, and the last alert for 2 minutes. Turn it off or move it to another corner in Settings.

**Mayor-aware fees:** the mod reads the current mayor from Hypixel. When Derpy is mayor (quadruple taxes) the AH claim tax counts as 4%, and a notice tells you.

**Budget from purse:** turn on "Cap budget at purse" and the budget per flip becomes whichever is lower, your setting or the purse shown in the scoreboard sidebar.

## Money Making

Method cards with coins per hour, ranked by what players really make on average, measured by SkyCofl ("Rank by" at the bottom: also Early, Mid, Late, Max or name). Tabs: All, Farming, Mining, Slayer & combat, Hunting, Fishing & more. 42 methods of its own, and about 150 more from SkyCofl:

- **Farming (13 crops)** and **gemstone mining (12 gems)**, calculated live from the formulas below.
- **Slayers (6):** Revenant V, Tarantula V, Sven IV and V, Voidgloom IV, Inferno IV, Riftstalker V. **Diana** (shows "active now" only while Diana is mayor). **Lava fishing** (Thunder / Lord Jawbus). These are calculated from the NEU repo's real drop tables: each drop's chance (raised by your magic find for rare drops), times what it sells for now, times bosses / burrows / sea creatures per hour, minus the slayer quest cost. Revenant and Tarantula can show a loss at low gear; that's real, they're mostly done for XP.
- **Hunting:** the attribute shards worth most on the bazaar right now; type in your shards per hour for coins/hr.
- **Guide ranges** where the drops are too random to calculate: pest farming, fig foraging, hotspot fishing, Kuudra, dungeons, Deep Caverns, mob drops (marked "~", with the source on the page).

- **From SkyCofl:** every method it tracks that makes at least 100k an hour and has an hour or more of play behind it. "few data" means under 5 hours: the rate can be far off. "Only while" means an event that isn't on right now. Gear comes from the mod's own guides where one fits, else from SkyCofl's gear levels (rates for its top levels are only for paying users there, so they're left out), else the page shows the steps.

Click a card to open its guide, laid out like SkyBlock Overhaul's Diana Guide:

- **Loadout:** ARMOR, EQUIPMENT, PETS and HOTBAR slots with item icons. Green tick = you have it, faded with a red plus = missing. Click a slot for its card: stat, price, a **Buy** chip that opens `/bz` or `/ahs` for it, enchants (green = already on yours) and upgrades; hover for the full explanation. Below are **Steps 1-4**, a checklist with icons and the **Goal**. The page opens on the first step you haven't finished.
- **Rates:** coins/hr at each gear level with the stats behind it, the drops per hour and what each sells for, and **Your stats** boxes: fortune (farming), speed / fortune / pristine (mining), bosses-or-burrows per hour and magic find (slayer, Diana, fishing), shards per hour (hunting). "Read tab list" fills them in from Hypixel's Stats widget.
- **Extras:** attributes as cards with their shard, your level out of 10 (click one to look the shard up on the bazaar), then accessory power, potions and other buffs.
- **My rate:** roughly what you'd make an hour with the gear you have now, next to the players' average, what you still need, and which missing items pay for themselves first. Your own stats are used when known (typed on Rates, or from the tab list). Otherwise each gear step's rate counts for the share of its gear you own: the tool or weapon counts most, then armor and pet, then equipment. Your copy's enchants, reforge, stars and recombobulator count too: a plain item gives 60% of one with everything the guide puts on it (our assumption). With SkyCrypt your magical power counts as well. Buy next also lists missing enchant books. Potato books, gems and how you play can't be seen, so take it as an estimate (marked "~").
- **Sources:** the guides this method follows, how it is worked out and which numbers are assumptions.

**Checking what you have:** worn and carried items are seen at once. For the rest, press **Pets**, **Equipment** or **Armor** (wardrobe) in the Loadout, or **Check my levels** in Extras: the mod opens that SkyBlock menu, reads the items on it, and shows the guide again when you close it. Turn the pages yourself if there is more than one. Your ender chest, backpacks and accessory bag count too once you've opened them. Everything is kept per SkyBlock profile in `config/sbflipper/gear.json`, on your PC only.

**SkyCrypt (optional):** the My rate tab can read your whole profile from [SkyCrypt](https://sky.shiiyu.moe) instead of menu by menu. SkyCrypt only answers programs with a key, which you request yourself on its developer page; paste it on the tab (or `/flips set skycryptkey <key>`). It only knows profiles that were opened on its site lately: press "My SkyCrypt" once if it says so. Without a key the tab works from your inventory and the menus you've opened.

**Resource packs:** item icons use your resource packs, including packs that texture SkyBlock items by id (such as FurSky Reborn with the Catharsis mod). Items a pack doesn't cover use the textures of Hypixel's own SkyBlock pack, which the server gives you when you join.

How the numbers are made:

- **Farming:** blocks per hour (20 blocks/s, 85% uptime) × base drops × (100 + fortune)/100, minus one per block for replenish crops (EliteFarmers' formula). Each drop is priced at the best of bazaar insta-sell after tax, NPC price, or its enchanted / compacted form, and big amounts are spread over forms the bazaar can actually absorb (each form takes at most a quarter of its hourly volume).
- **Gemstone mining:** mining time from the wiki formula (strength × 30 / speed ticks, 4-tick minimum), 4 rough per block × (1 + fortune/100), pristine turning rolls into Flawed gems (80 rough), Glossy Gemstones, and 50% uptime for walking between veins. Late stats are set so the result is close to what SkyCofl's tracked players collect.
- **AH-only drops** (Judgement Core, Scythe Blade, runes...) count only with proof: their median sale price, or 3 listings within 25%. Compacting (Magmafish into Silver, Gold, Diamond) only counts bazaar or NPC prices, never one AH listing of a rare form.
- **Pace** (bosses, burrows, sea creatures per hour) and magic find per gear level are partly measured (averages of players tracked by SkyCofl) and partly assumptions; each Sources tab says which. Put in your own pace on the Rates tab for a real number.

Numbers are before costs like fuel, pests or gear wear (except slayer quest costs, which are taken off). Sources are listed on each page's Sources tab and in `money_methods.json` inside the jar. The Diana gear steps follow the Diana Guide by worldcraft_uwu (SkyBlock Overhaul).

## Commands

| Command | What it does |
|---|---|
| `/flips` | Open the menu (or the last tab, see "Start on" in Settings) |
| `/flips menu` | Open the menu |
| `/flips bz`, `ah`, `craft`, `forge`, `npc`, `orders`, `profit`, `ai`, `settings` | Open on that tab |
| `/flips money` (`farming`, `mining`, `combat`, `hunting`, `fishing`) | Open Money Making |
| `/flips search hyperion` | Open Search with that name filled in |
| `/flips watch 600m Hyperion` / `/flips unwatch Hyperion` | Alert when it's at or below a price / stop |
| `/flips hide <item>` / `unhide <item>` / `hidden` | Hide an item from all lists / show it again / list hidden |
| `/flips profit reset` | Start session profit and money/hr from zero |
| `/flips profit export` | Save finished flips to `profits.csv` |
| `/flips debug <item>` | Write that item's listings and price breakdown to `debug.txt` |
| `/flips set snipeprofit 500k` | Only alert for snipes making at least this |
| `/flips set snipetitle <text>` / `snipesubtitle <text>` | Custom snipe title (see Snipe alerts) |
| `/flips set snipesound bell` | pling, bell, chime, levelup, orb, amethyst, anvil, off |
| `/flips set skycryptkey <key>` / `none` | Your own SkyCrypt key / remove it |
| `/flips refresh` | Refresh prices now |
| `/flips rescan` | Force a full AH rescan |
| `/flips status` | What data is loaded (in chat) |
| `/flips alerts on/off` | Snipe pop-ups on/off |
| `/flips on/off` | Pause or resume all polling |
| `/flips set budget 10m` (also `minprofit`, `minvolume`, `tax`, `minpercent`, `maxmargin`, `upgradefactor`, `minlistings`, `mode order\|insta`) | Change a setting from chat |
| `/flips help` | List commands |

Settings save to `config/sbflipper/config.json`.

## How each flip is calculated

- **Bazaar:** buy at the top buy order + 0.1, sell at the lowest sell offer − 0.1, minus the bazaar tax on the sale. Rows are ranked by profit × min(hourly volume of the slower side, how many your budget can hold). Spreads wider than `maxmargin` are skipped because they're usually manipulated or dead items.
- **AH flips (with upgrades):** each BIN listing is grouped by its clean identity: item id plus attributes, skin, shiny and stack size. Pets are grouped by type, tier, max-level-or-not and candied. Books are grouped only when they carry a single enchant. The upgrades on each listing are then priced separately (see below), and:
  - *clean price* = the lowest (listing price − upgrade value) among the other listings of that item, or the median of recent BIN sales worked out the same way, whichever is lower;
  - *estimated value* = clean price + this listing's upgrades;
  - it's a flip when the estimated value beats the price after AH fees (a 1/2/2.5% listing fee plus a 1% claim tax above 1M, 4% under Derpy), clears `minprofit` and `minpercent`, the item has at least `minlistings` listings and sells at least "min AH sales/day" (when set), and the clean price isn't a spike above the 7-day average.

  That finds both kinds of deal: a clean item listed under the next one, and an upgraded item listed for less than the item plus its parts. Rows tagged **[+X upgrades]** in yellow get most of their value from upgrades, which sell slower and less reliably.
- **Craft / forge / NPC shop:** recipes come from the NotEnoughUpdates item repo, every recipe including multi-ingredient ones (the "N items" tag shows how many different ingredients). Duplicate recipes are merged.
  - *Craft profit/hr* = profit per craft × crafts per hour, where crafts per hour is the lowest of: how fast the output sells (bazaar hourly volume, or AH sales/day ÷ 24), how fast the bazaar can supply each ingredient, and how many crafts your budget covers. AH outputs with no sales data yet assume 1 sale an hour and show "~" in yellow. It's an upper bound: it assumes you can craft and sell that fast. The Craft tab is ranked by profit/hr by default. Ingredients are priced from the bazaar, or the AH lowest BIN if the item isn't on the bazaar. Outputs use the best of bazaar, AH and NPC sell price. Craft batches are capped by your budget and about one day of the output's bazaar volume.
- **Bazaar → NPC:** a bazaar buy price below an NPC's sell price. NPC sales have no tax.

## How upgrades are valued

Upgrades count at what a buyer actually pays for them when the item resells, not what they cost to apply (networth calculators count the second, which makes upgraded cheap items look like millions). Each upgrade counts at its current price × how many were applied × a resale factor:

| Upgrade | Counts as |
|---|---|
| Reforges | 0% (the stone is used up, buyers reforge themselves) |
| Enchantments, Recombobulator, Sil Ex, essence stars | 50% |
| Hot Potato Books / Fuming Potato Books | 60% / 40% |
| Gemstones, star item costs, master stars, drill parts, pet items, Etherwarp | 80% |
| Ability scrolls | 90% |
| Art of War / Art of Peace, Transmission Tuners, Mana Disintegrators, Jalapeno, dyes, runes, enrichments, Farming for Dummies, power scrolls | 30-60% |

**Upgrade cap:** on top of that, upgrades can add at most +50% of the item's cheapest listing. A Rosetta's Boots with a recomb, Renowned and enchants listed at 2M is valued about like clean boots, not 14M. Change it in Settings ("Upgrade cap": Off, +25%, +50%, +100%, +200%) or with `/flips set upgradecap 1`. Hover a row to see both the counted value and what the parts are worth on paper.

Upgrade prices come from the bazaar insta-sell price, or else the cheapest AH listing (it needs at least 2 listings). Anything unpriced counts as 0, so estimates lean low. `/flips set upgradefactor` scales the whole upgrade total.

**Odd estimate?** Run `/flips debug <item>` (for example `/flips debug rosetta`). It writes every listing of that item with its key, clean price, each upgrade and the flip maths to `config/sbflipper/debug.txt`.

## Price history

The mod keeps its own price history while you play: bazaar buy/sell and AH clean prices in 2-hour buckets for 7 days, plus how often each AH item sells. It's saved to `config/sbflipper/history.json.gz` (a few MB at most) and loaded on the next start. Averages and spike warnings need at least 12 hours of watching for an item; until then they show as "-" and nothing is flagged. Sales per day count only the time the mod was polling.

## Data and network use

- Hypixel public API, no key needed: `/v2/skyblock/bazaar` (every 60s), `/v2/skyblock/auctions` (newest pages every 60s, all pages every 20 min), `/v2/skyblock/auctions_ended` (every 25s, because Hypixel replaces it every 60s; drops sold items and records real sale prices) and `/v2/resources/skyblock/items` (NPC prices, every 6h) and `/v2/resources/skyblock/election` (current mayor, hourly).
- NEU repo zip from GitHub, about 10 MB, re-downloaded once a day and cached in `config/sbflipper/neu-repo.zip`.
- SkyCofl (`sky.coflnet.com/api`), no key: money methods and craft prices every 30 min, bazaar spreads every 10 min, a method's gear when you open it, and prices for the flips on your list. For those it sends the item data of those public auctions, nothing about you.
- SkyCrypt (`api.shiiyu.moe`), only with your own key: your player id, when you open My rate (at most every 15 min by itself) or press Update. The key is saved as plain text in `config/sbflipper/config.json`, so don't share that file. It is never logged and only sent to that address.
- Polling only runs while you're connected to a server with "hypixel" in its address (`/flips set onlyhypixel off` to change that).

## Things to know before buying

- Crafts need the recipe or collection unlocked (shown in the hover). Forge recipes need the right Heart of the Mountain tier.
- Upgrade values are estimates. Hover a row to see exactly what was counted, and check the item before buying.
- A new BIN can't be bought during its first 20 seconds.
- Recent-sale medians, averages and sales/day build up while you play, so AH estimates get better the longer the mod runs.
- Outbid alerts compare your price with the bazaar data, which Hypixel updates about once a minute, so they can lag a little.

## Tests

`test/` has an end-to-end test of the core logic against a mock Hypixel API, plus `ProfitTest` (profit tracker) and `FeaturesTest` (price history, spikes, order tracking, filters, purse budget, Derpy fees, CSV). `MoneyTest` checks the money-making maths, `CoflTest` and `SkyCryptTest` talk to local stand-ins for those sites, `TrackedTest` checks the SkyCofl methods and the My rate sums, and `test/client` has layout and click tests for the window (`UiTest`: every guide page in every view at several window sizes, no text drawn outside the window or on top of other text), run against small Minecraft stubs with `test/client/build_stub.sh`. None need Minecraft:

```
python3 test/mock_server.py 18777 /path/to/NotEnoughUpdates-REPO/items &
javac -cp gson.jar -d out src/main/java/dev/sbflipper/core/*.java test/CoreTest.java
java -cp out:gson.jar dev.sbflipper.core.CoreTest 18777
javac -cp gson.jar -d out src/main/java/dev/sbflipper/core/*.java test/ProfitTest.java test/FeaturesTest.java
java -cp out:gson.jar dev.sbflipper.core.ProfitTest && java -cp out:gson.jar dev.sbflipper.core.FeaturesTest
```

## Credits

Farming rates use EliteFarmers' [farming-weight](https://github.com/EliteFarmers/FarmingWeight) crop data and formula (MIT). Mining and fortune mechanics come from the [community SkyBlock wiki](https://hypixelskyblock.minecraft.wiki). Trade message formats were checked against the parsers in SkyHanni, Skyblocker and Bazaar Utils. Upgrade resale factors and the list of reforge names that differ from their stone come from [SkyHelper-Networth](https://github.com/Altpapier/SkyHelper-Networth) (MIT). Average rates, many methods, their gear levels and the sale medians come from [SkyCofl](https://sky.coflnet.com). Profile lookups use [SkyCrypt](https://sky.shiiyu.moe). Recipes, reforge stones, item icons and mob drop tables come from the [NotEnoughUpdates repo](https://github.com/NotEnoughUpdates/NotEnoughUpdates-REPO). The window's look and the Diana gear steps follow SkyBlock Overhaul's menus and its Diana Guide by worldcraft_uwu.

## Layout

- `core/`: plain Java with no Minecraft imports: API client, NBT decoder, flip engines and the background `FlipperService`.
- `client/`: the Fabric entrypoint, keybinds, chat hook, purse reading and pop-ups (`SbFlipperClient`), the window (`FlipperScreen`), its rows (`Tables`), money-method guide pages (`GuidePage`), the theme (`Ui`), item icons and owned-item checks (`Icons`), the `Hud`, and `/flips` commands.
- `core/ProfitTracker`: trade-message parsing, buy/sell matching, totals, daily series, CSV and saving.
- `core/PriceHistory`: 7-day price buckets, sales/day and spike checks. `core/OrderTracker`: bazaar orders from chat and outbid checks.
- `src/compat/v26_1`, `src/compat/v26_2`: the one class that differs per Minecraft version. 26.2 moved screens, chat and toasts under `gui` and renamed the sidebar slot.
- `versions/*.properties`: Minecraft + Fabric API versions per build target.
