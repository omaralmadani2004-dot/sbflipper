package dev.sbflipper.core;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** User settings, saved as JSON in config/sbflipper/config.json. Changed in game with /flips set ... */
public final class FlipConfig {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

	/** Master switch for background polling. */
	public boolean enabled = true;
	/** Only poll while connected to a server whose address contains "hypixel". */
	public boolean onlyOnHypixel = true;

	/** Most coins you want tied up in one flip (filters out flips you can't afford). */
	public double budget = 10_000_000;
	/** Minimum profit per flip / per craft (coins, after tax). */
	public double minProfit = 50_000;

	// ---- Bazaar ----
	/** Bazaar sell tax in percent. 1.25 by default; 1.125 with the free Bazaar Flipper community upgrade. */
	public double bazaarTaxPercent = 1.25;
	/** Both sides of a bazaar flip need at least this many items traded per week. */
	public double minWeeklyVolume = 20_000;
	/** Skip bazaar spreads above this margin; huge spreads on thin items are usually manipulated. */
	public double maxMarginPercent = 60;
	/** Minimum profit per item for bazaar order flips (separate from minProfit, which is per flip). */
	public double minBazaarProfitPerItem = 1;

	// ---- Auction House ----
	/** A key needs at least this many BIN listings before its price is trusted. */
	public int minListings = 4;
	/** Minimum AH flip profit as a percent of the buy price. */
	public double minAhProfitPercent = 8;
	/** The Auctions list's own minimum profit (minProfit covers forge and craft; snipes have snipeMinProfit). */
	public double ahMinProfit = 100_000;
	/** Auctions list filters: an AhFilter.Type, a rarity from AhFilter.TIERS, an AhFilter.State. */
	public String ahType = "ALL", ahTier = "ANY", ahState = "ANY";
	/** Multiplies every upgrade's value (enchants, books, stars, gems...). Lower = more cautious. */
	public double upgradeValueFactor = 1.0;
	/** Upgrades can add at most this many times the item's cheapest listing (0.5 = up to +50%). */
	public double upgradeCap = 0.5;
	/** Only trust an AH value backed by 3+ real sales, or by 3 other listings within clusterPercent of each other. */
	public boolean requireEvidence = true;
	public double clusterPercent = 25;
	/** Snipe alerts, the HUD and pop-ups only in the Hub, your Private Island and the Garden. */
	public boolean alertsOnlySafeAreas = true;

	// ---- snipe alerts (each part can be switched off on its own; ahAlerts switches them all off)
	/** A new listing only alerts when it makes at least this much (separate from the list's Min profit). */
	public double snipeMinProfit = 100_000;
	public boolean snipeToast = true;
	public boolean snipeTitle = true;
	/** Title text size: 1.5 small, 2 medium, 3 large. */
	public double snipeTitleScale = 2.0;
	/** Title lines. & colour codes; {item} {profit} {price} {value} {pct} {key}. */
	public String snipeTitleText = DEFAULT_TITLE;
	public String snipeSubtitleText = DEFAULT_SUBTITLE;
	/** pling, bell, chime, levelup, orb, amethyst, anvil or off. */
	public String snipeSound = "pling";
	public double snipeVolume = 1.0;
	public int snipeRepeats = 2;
	/** Sounds for outbid and watch alerts. */
	public boolean alertSounds = true;
	/** Status pop-ups ("Auction index ready", fetch errors, Derpy notice). */
	public boolean noticeToasts = true;

	/** Your own stats for the Money Making "Your stats" row (0 = not set). */
	public double myFarmingFortune, myMiningSpeed, myMiningFortune, myPristine;
	/** Your magic find and shards/hr for loot and hunting methods; your pace (bosses, burrows, sea creatures /hr) per method id. */
	public double myMagicFind, myShardsPerHour;
	public java.util.Map<String, Double> myPace = new java.util.HashMap<>();

	public static final String DEFAULT_TITLE = "&d&lSNIPE &a+{profit}";
	public static final String DEFAULT_SUBTITLE = "&f{item}  &7{price} &8\u2192 &f{value}  &e[{key}] open";
	/** Pop-up (toast + sound) when a new BIN listing is a flip. */
	public boolean ahAlerts = true;
	/** Pop-up when a tracked flip finishes (you sold something you bought). */
	public boolean profitToasts = true;
	/** Also post snipe alerts and notices in chat. */
	public boolean chatAlerts = false;
	/** Seconds between incremental AH checks (newest page + recently ended). */
	public int ahPollSeconds = 60;
	/** Minutes between full AH rescans (all pages). Heavy: ~60+ requests, keep this high. */
	public int ahFullScanMinutes = 20;

	// ---- Crafting / forge ----
	/** "insta": ingredients bought instantly, output sold instantly. "order": buy orders and sell offers (cheaper, slower). */
	public String priceMode = "order";

	/** Seconds between bazaar refreshes. Hypixel updates bazaar data roughly once a minute. */
	public int bazaarPollSeconds = 60;
	/** How many lines each /flips list shows by default. */
	public int listSize = 8;

	// ---- Price history / manipulation ----
	/** Flag a flip when the price it relies on is this % above its 7-day average. */
	public double spikePercent = 40;
	/** Hide flagged (price spike) flips instead of just tagging them. */
	public boolean hideSpikes = true;

	// ---- Sell speed ----
	/** AH flips: skip items that sold fewer times than this per day (0 = off). Needs a few hours of data. */
	public double minSalesPerDay = 0;
	/** AH flips order: "profit" or "speed" (profit weighted by how fast the item sells). */
	public String ahSort = "profit";

	// ---- Filters ----
	public boolean hidePets = false;
	public boolean hideCosmetics = true;
	public boolean hideBooks = false;
	/** Check prices with SkyCofl (sky.coflnet.com) and show its money methods. */
	public boolean useCofl = true;
	/** Your own SkyCrypt API key, typed in by you; only ever sent to api.shiiyu.moe. */
	public String skyCryptKey = "";
	/** Item names or ids (lowercase) you never want to see. Right-click a row to add one. */
	public java.util.List<String> hidden = new java.util.ArrayList<>();

	// ---- Purse ----
	/** Cap the budget at the coins in your purse (read from the sidebar). */
	public boolean budgetFromPurse = false;
	/** Purse read from the sidebar; not saved. */
	public transient double purse;

	// ---- Alerts and HUD ----
	public boolean orderAlerts = true;
	public boolean watchAlerts = true;
	public boolean hudEnabled = true;
	/** Ollama model for the AI helper; empty = picked automatically. */
	public String aiModel = "";
	/** The key and /flips open the main menu; off = the tab you used last. */
	public boolean openMenu = true;
	/** 0 top-left, 1 top-right, 2 bottom-left, 3 bottom-right. */
	public int hudCorner = 0;

	// ---- Watchlist ----
	public static final class Watch {
		public String name;      // display name, as shown in the AH / bazaar
		public String id;        // Hypixel id if known (bazaar or clean AH key)
		public boolean bazaar;   // true: bazaar sell offer; false: AH BIN
		public double target;    // alert at or below this price
	}

	public java.util.List<Watch> watchlist = new java.util.ArrayList<>();

	/** The budget the engines use: your setting, capped at your purse when that option is on. */
	public double effectiveBudget() {
		return budgetFromPurse && purse > 0 ? Math.min(budget, purse) : budget;
	}

	/** Filters: hidden items, plus pets / cosmetics / books if those are switched off. */
	public boolean allowed(String id, String name) {
		return allowed(id, name, false);
	}

	/** @param anyKind ignore the pet / cosmetic / book switches (you picked that kind yourself); hidden items stay hidden. */
	public boolean allowed(String id, String name, boolean anyKind) {
		String n = name == null ? "" : Fmt.stripColor(name).toLowerCase(java.util.Locale.ROOT);
		String i = id == null ? "" : id.toLowerCase(java.util.Locale.ROOT);
		for (String h : hidden) {
			if (h.isEmpty()) continue;
			if (n.equals(h) || i.equals(h) || (h.length() >= 4 && n.contains(h))) return false;
		}
		if (anyKind) return true;
		if (hidePets && (i.equals("pet") || i.startsWith("pet:") || i.startsWith("pet_"))) return false;
		if (hideBooks && (i.startsWith("enchanted_book") || i.startsWith("enchantment_"))) return false;
		if (hideCosmetics && (i.startsWith("pet_skin") || i.contains("_skin") || i.startsWith("dye_") || i.contains("rune") || n.contains(" skin") || n.endsWith(" dye"))) return false;
		return true;
	}

	public boolean sortBySpeed() {
		return "speed".equalsIgnoreCase(ahSort);
	}

	public boolean orderMode() {
		return !"insta".equalsIgnoreCase(priceMode);
	}

	public double bazaarTax() {
		return bazaarTaxPercent / 100.0;
	}

	public static FlipConfig load(Path file) {
		return fixNulls(loadRaw(file));
	}

	/** Older config files don't have the newer text fields. */
	private static FlipConfig fixNulls(FlipConfig c) {
		if (c.snipeTitleText == null) c.snipeTitleText = DEFAULT_TITLE;
		if (c.snipeSubtitleText == null) c.snipeSubtitleText = DEFAULT_SUBTITLE;
		if (c.snipeSound == null) c.snipeSound = "pling";
		c.ahType = AhFilter.type(c.ahType).name();
		c.ahState = AhFilter.state(c.ahState).name();
		if (c.ahTier == null || !AhFilter.TIERS.contains(c.ahTier)) c.ahTier = "ANY";
		if (c.skyCryptKey == null) c.skyCryptKey = "";
		if (c.myPace == null) c.myPace = new java.util.HashMap<>();
		return c;
	}

	private static FlipConfig loadRaw(Path file) {
		try {
			if (Files.exists(file)) {
				FlipConfig c = GSON.fromJson(Files.readString(file), FlipConfig.class);
				if (c != null) {
					if (c.hidden == null) c.hidden = new java.util.ArrayList<>();
					if (c.watchlist == null) c.watchlist = new java.util.ArrayList<>();
					return c;
				}
			}
		} catch (Exception e) {
			System.err.println("[SBFlipper] Could not read config, using defaults: " + e);
		}
		FlipConfig c = new FlipConfig();
		c.save(file);
		return c;
	}

	public void save(Path file) {
		try {
			Files.createDirectories(file.getParent());
			Files.writeString(file, GSON.toJson(this));
		} catch (IOException e) {
			System.err.println("[SBFlipper] Could not save config: " + e);
		}
	}
}
