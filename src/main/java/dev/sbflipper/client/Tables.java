package dev.sbflipper.client;

import dev.sbflipper.core.AuctionFlipper;
import dev.sbflipper.core.Bazaar;
import dev.sbflipper.core.BazaarFlipper;
import dev.sbflipper.core.CraftFlipper;
import dev.sbflipper.core.FlipperService;
import dev.sbflipper.core.Fmt;
import dev.sbflipper.core.MarketAdvisor;
import dev.sbflipper.core.MoneyMethods;
import dev.sbflipper.core.ProfitTracker;
import dev.sbflipper.core.UpgradeValuator;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Turns flip results into rows for the flipper screen. Plain Java (no Minecraft classes), so it
 * doesn't change between Minecraft versions.
 */
final class Tables {
	private Tables() {}

	static final int WHITE = 0xFFFFFFFF, GRAY = 0xFFAAAAAA, DIM = 0xFF808080, GREEN = 0xFF55FF55, DARK_GREEN = 0xFF00AA00,
			GOLD = 0xFFFFAA00, AQUA = 0xFF55FFFF, YELLOW = 0xFFFFFF55, PURPLE = 0xFFFF55FF, RED = 0xFFFF5555;

	/** A table cell. {@code sort} is the number the column sorts by (NaN = unknown, always sorted last). */
	record Cell(String text, int color, double sort) {
		Cell(String text, int color) {
			this(text, color, sortValue(text));
		}
	}

	private static final java.util.regex.Pattern NUMBER = java.util.regex.Pattern.compile("^[x~]?([+-]?)(\\d+(?:\\.\\d+)?)\\s*([kMB%hdms]?)");

	/** "+1.2M" -> 1200000, "45%" -> 45, "x64" -> 64, "2.5h" -> 9000 (seconds), "?" / "-" / words -> NaN. */
	static double sortValue(String text) {
		if (text == null) return Double.NaN;
		java.util.regex.Matcher m = NUMBER.matcher(text.trim().replace(",", ""));
		if (!m.find()) return Double.NaN;
		double v = Double.parseDouble(m.group(2));
		v *= switch (m.group(3)) {
			case "k" -> 1e3;
			case "M" -> 1e6;
			case "B" -> 1e9;
			case "m" -> 60;
			case "h" -> 3600;
			case "d" -> 86400;
			default -> 1;
		};
		return "-".equals(m.group(1)) ? -v : v;
	}

	/**
	 * @param tag         short label drawn after the name ("NEW", "UPG"), or null
	 * @param command     Hypixel command run when the row is clicked (no slash), or null
	 * @param intentPrice what you'd pay if you buy from this row (so the profit tracker can tag the buy), 0 if unknown
	 * @param key         item to stop tracking on right-click (holding rows), or null
	 */
	record Row(String name, String tag, int tagColor, List<Cell> cells, List<String> tooltip, String command,
			   double intentPrice, String key) {
		Row(String name, String tag, int tagColor, List<Cell> cells, List<String> tooltip, String command) {
			this(name, tag, tagColor, cells, tooltip, command, 0, null);
		}
	}

	record Table(List<String> headers, List<Row> rows, String empty) {
		static Table message(String text) {
			return new Table(List.of("Item"), List.of(), text);
		}
	}

	private static String speed(double perDay) {
		return perDay >= 10 ? String.valueOf(Math.round(perDay)) : String.format(Locale.ROOT, "%.1f", perDay);
	}

	private static String averages(String what, double a24, double a7) {
		if (Double.isNaN(a24) && Double.isNaN(a7)) return what + " history: collecting (needs a few hours)";
		return what + " avg: 24h " + (Double.isNaN(a24) ? "-" : Fmt.coins(a24)) + ", 7d " + (Double.isNaN(a7) ? "-" : Fmt.coins(a7));
	}

	private static String num(double v) {
		return String.format(Locale.ROOT, Math.abs(v) >= 100 ? "%,.0f" : "%,.1f", v);
	}

	// ------------------------------------------------------------------ bazaar

	static Table bazaar(List<BazaarFlipper.Flip> flips, FlipperService svc) {
		List<Row> rows = new ArrayList<>();
		for (BazaarFlipper.Flip f : flips) {
			String name = svc.name(f.id());
			List<String> tip = new ArrayList<>(List.of(name,
					"Buy order at:  " + num(f.buyAt()),
					"Sell offer at: " + num(f.sellAt()),
					"Profit/item after tax: " + num(f.profitPerItem()) + " (" + Fmt.pct(f.margin()) + ")",
					"Volume: ~" + Fmt.coins(f.hourlyVolume()) + " items/hr (slower side)",
					"Competition: " + f.buyOrders() + " buy orders, " + f.sellOffers() + " sell offers",
					averages("Sell offer", f.avg24Sell(), f.avg7Sell())));
			dev.sbflipper.core.Cofl.Spread sp = svc.useCofl() ? svc.cofl().spread(f.id()) : null;
			if (sp != null && sp.buySeconds() > 0 && sp.sellSeconds() > 0) tip.add("Orders usually fill in: " + Fmt.duration((long) sp.buySeconds()) + " to buy, " + Fmt.duration((long) sp.sellSeconds()) + " to sell (SkyCofl)");
			if (sp != null && sp.manipulated()) tip.add("SkyCofl reports this price as manipulated.");
			else if (f.spike()) tip.add("Price spike: sell price is well above its 7-day average. It may drop before you sell.");
			tip.add("");
			tip.add("Click: /bz " + name + " (needs a Booster Cookie). Right-click: hide this item");
			rows.add(new Row(name, f.spike() ? "SPIKE" : null, RED, List.of(
					new Cell(Fmt.coins(f.buyAt()), GRAY),
					new Cell(Fmt.coins(f.sellAt()), GRAY),
					new Cell("+" + Fmt.coins(f.profitPerItem()), GREEN),
					new Cell(Fmt.pct(f.margin()), DARK_GREEN),
					new Cell(Fmt.coins(f.coinsPerHour()), GOLD)), tip, "bz " + name, f.buyAt(), null));
		}
		return new Table(List.of("Item", "Buy", "Sell", "Profit/ea", "Margin", "Profit/hr"), rows,
				"No bazaar flips match your filters. Try a lower min volume in Settings.");
	}

	// ------------------------------------------------------------------ auctions

	static Table auctions(AuctionFlipper.Scan scan, boolean ready, Map<String, Long> recentSnipes, FlipperService svc) {
		if (!ready) return Table.message("First auction scan is running (about 30 seconds)...");
		List<Row> rows = new ArrayList<>();
		long now = System.currentTimeMillis();
		for (AuctionFlipper.Flip f : scan.flips()) {
			String name = f.listing().name() == null ? Fmt.prettyId(f.listing().id()) : f.listing().name();
			List<String> tip = new ArrayList<>();
			tip.add(name);
			tip.add("Listed at: " + num(f.listing().price()));
			tip.add("Clean price: " + num(f.base()) + " (" + f.listings() + " listed"
					+ (Double.isNaN(f.recentMedian()) ? ")" : ", recent sales " + num(f.recentMedian()) + ")"));
			double paper = 0;
			for (UpgradeValuator.Line u : f.upgrades()) paper += u.value();
			if (f.upgradeValue() > 0 || paper > 0) {
				tip.add("Upgrades: +" + num(f.upgradeValue()) + (paper > f.upgradeValue() + 1
						? " (capped; parts worth " + Fmt.coins(paper) + " to a buyer on paper)" : ""));
				int shown = 0;
				for (UpgradeValuator.Line u : f.upgrades()) {
					if (shown++ == 10) {
						tip.add("  +" + (f.upgrades().size() - 10) + " more");
						break;
					}
					tip.add("  " + u.label() + ": " + Fmt.coins(u.value()));
				}
			}
			tip.add(switch (f.evidence()) {
				case "skycofl" -> "Value: median sale of this exact item (SkyCofl)";
				case "sales" -> "Backed by real sales (" + (f.salesSeen() > 0 ? f.salesSeen() + " seen this week" : "this session") + ")";
				case "listings" -> "No sales seen yet: backed by 3+ listings priced close together";
				default -> "Unchecked: based on the next listing only";
			});
			if (f.checked() && !f.evidence().equals("skycofl")) tip.add("Checked with SkyCofl: this exact item sells for this or more");
			else if (!f.checked() && svc.useCofl()) tip.add("Not checked with SkyCofl yet");
			tip.add("Estimated value: " + num(f.value()));
			tip.add("Profit after AH fees: " + num(f.profit()) + " (" + Fmt.pct(f.profitPct()) + ")");
			tip.add(Double.isNaN(f.salesPerDay()) ? "Sell speed: still collecting data" : "Sells ~" + speed(f.salesPerDay()) + " per day");
			tip.add(averages("Clean price", f.avg24(), f.avg7()));
			if (f.spike()) tip.add("Price spike: clean price is well above its 7-day average. Possible manipulation.");
			if (f.upgradeShare() > 0.2) tip.add("Much of the value is upgrades: resale is slower and less certain.");
			tip.add("");
			tip.add("Check the item before buying. Click: /viewauction. Right-click: hide");

			Long alerted = recentSnipes.get(f.listing().uuid());
			String tag = null;
			int tagColor = 0;
			if (alerted != null && now - alerted < 5 * 60_000L) {
				tag = "NEW";
				tagColor = PURPLE;
			} else if (f.spike()) {
				tag = "SPIKE";
				tagColor = RED;
			} else if (f.upgradeShare() > 0.2) {
				tag = "UPG";
				tagColor = YELLOW;
			}
			rows.add(new Row(name, tag, tagColor, List.of(
					new Cell(Fmt.coins(f.listing().price()), GRAY),
					new Cell(Fmt.coins(f.value()), WHITE),
					new Cell("+" + Fmt.coins(f.profit()), GREEN),
					new Cell(Fmt.pct(f.profitPct()), DARK_GREEN),
					new Cell(Double.isNaN(f.salesPerDay()) ? "?" : speed(f.salesPerDay()) + "/d", Double.isNaN(f.salesPerDay()) ? DIM : f.salesPerDay() >= 12 ? GREEN : f.salesPerDay() >= 2 ? GRAY : YELLOW),
					new Cell(f.upgradeValue() > 0 ? "+" + Fmt.coins(f.upgradeValue()) : "-", f.upgradeShare() > 0.2 ? YELLOW : DIM)),
					tip, "viewauction " + f.listing().uuid(), f.listing().price(), null));
		}
		return new Table(List.of("Item", "Price", "Value", "Profit", "%", "Speed", "Upgrades"), rows,
				"No auction flips match these filters.");
	}

	/** What your own filters hide, most first: "32 over your budget". */
	static List<String> hiddenBy(AuctionFlipper.Scan scan) {
		return scan.hidden().entrySet().stream().sorted(Map.Entry.<AuctionFlipper.Reason, Integer>comparingByValue().reversed())
				.map(e -> e.getValue() + " " + e.getKey().label).toList();
	}

	// ------------------------------------------------------------------ AI helper

	static Table advice(MarketAdvisor.Advice a, boolean ready, boolean asking) {
		if (asking) return Table.message("The AI is reading the market. This can take a minute...");
		if (a == null) return Table.message(ready ? "Press Analyse market for ideas from the current prices." : "");
		List<Row> rows = new ArrayList<>();
		for (MarketAdvisor.Pick p : a.picks()) {
			MarketAdvisor.Candidate c = p.item();
			List<String> tip = new ArrayList<>();
			tip.add(c.name());
			tip.addAll(wrap(c.action(), 60));
			tip.add("");
			tip.addAll(wrap("AI says: " + p.why(), 60));
			for (String w : c.warnings()) tip.addAll(wrap("Careful: " + w, 60));
			tip.add("");
			tip.add("Suggestion by an AI (" + a.model() + "), often wrong: check it yourself. Prices are from when you asked.");
			if (c.guide() != null) tip.add("Click: open the gear guide");
			else if (c.command() != null) tip.add("Click: /" + c.command().split(" ")[0]);
			int color = switch (c.confidence()) {
				case "high" -> GREEN;
				case "medium" -> YELLOW;
				default -> GRAY;
			};
			rows.add(new Row(c.name(), null, 0, List.of(new Cell(Character.toUpperCase(c.kind().charAt(0)) + c.kind().substring(1), GRAY),
					Double.isNaN(c.price()) ? new Cell("-", DIM) : new Cell(Fmt.coins(c.price()), WHITE),
					Double.isNaN(c.profit()) ? new Cell("-", DIM) : new Cell("+" + Fmt.coins(c.profit()), GREEN),
					new Cell(c.confidence(), color)), tip, c.command(), Double.isNaN(c.price()) ? 0 : c.price(), c.guide()));
		}
		return new Table(List.of("AI picks, best first", "Type", "Price", "Profit/ea", "Sure?"), rows, "The AI found nothing worth doing right now.");
	}

	/** Splits text into lines of at most {@code max} characters, at spaces. */
	static List<String> wrap(String text, int max) {
		List<String> out = new ArrayList<>();
		StringBuilder line = new StringBuilder();
		for (String w : text.split(" ")) {
			if (line.length() > 0 && line.length() + 1 + w.length() > max) {
				out.add(line.toString());
				line.setLength(0);
			}
			if (line.length() > 0) line.append(' ');
			line.append(w);
		}
		if (line.length() > 0) out.add(line.toString());
		return out;
	}

	// ------------------------------------------------------------------ money making

	static boolean isCombat(String category) {
		return switch (category) {
			case "Slayer", "Combat", "Dungeons", "Event" -> true;
			default -> false;
		};
	}

	static String categoryTag(String category) {
		return switch (category) {
			case "Farming" -> "FARM";
			case "Mining" -> "MINE";
			case "Dungeons" -> "DUNG";
			case "Fishing" -> "FISH";
			case "Slayer" -> "SLAY";
			case "Foraging" -> "FORAGE";
			case "Hunting" -> "HUNT";
			case "Event" -> "EVENT";
			case "Other" -> "OTHER";
			default -> "COMBAT";
		};
	}

	static int categoryColor(String category) {
		return switch (category) {
			case "Farming" -> GREEN;
			case "Mining" -> AQUA;
			case "Dungeons" -> PURPLE;
			case "Fishing" -> 0xFF5599FF;
			case "Foraging" -> 0xFF8FD15A;
			case "Hunting" -> 0xFFE0A050;
			case "Event" -> GOLD;
			case "Other" -> GRAY;
			default -> RED;
		};
	}

	static Table money(List<MoneyMethods.Result> all, FlipperScreen.Tab tab, boolean pricesReady) {
		List<MoneyMethods.Result> list = new ArrayList<>();
		for (MoneyMethods.Result r : all) {
			boolean keep = switch (tab) {
				case MONEY_FARMING -> r.category().equals("Farming");
				case MONEY_MINING -> r.category().equals("Mining");
				case MONEY_COMBAT -> isCombat(r.category());
				case MONEY_HUNTING -> r.category().equals("Hunting");
				case MONEY_OTHER -> !r.category().equals("Hunting") && !r.category().equals("Farming") && !r.category().equals("Mining") && !isCombat(r.category());
				default -> true;
			};
			if (keep) list.add(r);
		}
		// ranked by what players make on average (or the method at Late gear)
		list.sort(java.util.Comparator.comparingDouble((MoneyMethods.Result r) -> {
			double v = r.kind() == MoneyMethods.Kind.SHARDS || r.main() == null ? Double.NaN : r.main().coinsPerHour();
			return Double.isNaN(v) ? Double.NEGATIVE_INFINITY : v;
		}).reversed());
		List<Row> rows = new ArrayList<>();
		for (MoneyMethods.Result r : list) {
			boolean calc = r.kind() != MoneyMethods.Kind.ESTIMATE;
			List<String> tip = new ArrayList<>();
			tip.add(r.name());
			tip.add("Where: " + r.where());
			tip.add("Needs: " + r.requirements());
			for (MoneyMethods.TierResult t : r.tiers()) {
				String coins = t.estimate() ? Fmt.coins(t.low()) + " - " + Fmt.coins(t.high()) : Fmt.coins(t.coinsPerHour());
				tip.add("  " + t.name() + ": " + coins + "/hr" + (t.stats().isEmpty() || t.estimate() ? "" : "  (" + t.stats().get(0) + ")"));
			}
			if (r.note() != null) tip.add(r.note());
			tip.add(r.source());
			tip.add("");
			tip.add("Click for the gear at each level" + (calc ? ", drops and your own stats" : ""));
			List<Cell> cells = new ArrayList<>();
			for (String tierName : MoneyMethods.TIERS) {
				MoneyMethods.TierResult t = r.tier(tierName);
				if (t == null) cells.add(new Cell("-", DIM, Double.NaN));
				else if (t.estimate()) cells.add(new Cell("~" + Fmt.coins(t.coinsPerHour()), YELLOW, t.coinsPerHour()));
				else if (!pricesReady) cells.add(new Cell("...", DIM, Double.NaN));
				else cells.add(new Cell(Fmt.coins(t.coinsPerHour()), tierName.equals("Late") ? GOLD : WHITE, t.coinsPerHour()));
			}
			MoneyMethods.TierResult main = r.kind() == MoneyMethods.Kind.SHARDS ? null : r.main();
			cells.add(main == null ? new Cell("-", DIM, Double.NaN) : new Cell(Fmt.coins(main.coinsPerHour()), GOLD, main.coinsPerHour()));
			String tag = categoryTag(r.category());
			int color = categoryColor(r.category());
			rows.add(new Row(r.name(), tab == FlipperScreen.Tab.MONEY_ALL ? tag : (calc ? null : "GUIDE"), tab == FlipperScreen.Tab.MONEY_ALL ? color : YELLOW,
					cells, tip, null, 0, r.id()));
		}
		return new Table(List.of("Method (coins/hr by gear)", "Early", "Mid", "Late", "Max", "Average"), rows, "Loading methods...");
	}

	// ------------------------------------------------------------------ craft / forge / npc

	private static List<String> recipeTip(CraftFlipper.Flip f, String name, boolean npc) {
		List<String> tip = new ArrayList<>();
		tip.add(name);
		tip.addAll(f.breakdown());
		tip.add("Cost: " + num(f.cost()) + "   Revenue: " + num(f.revenue()));
		tip.add("Profit: " + num(f.profit()) + " (" + Fmt.pct(f.margin()) + ")");
		if (f.recipe().requirement() != null) tip.add((npc ? "Sold by: " : "") + f.recipe().requirement());
		if (npc) tip.add("NPCs have daily buy limits.");
		return tip;
	}

	private static String hypixelId(String neuId) {
		return neuId.indexOf(';') >= 0 ? neuId : Bazaar.neuToBazaar(neuId);
	}

	static Table crafts(List<CraftFlipper.Flip> flips, FlipperService svc) {
		List<Row> rows = new ArrayList<>();
		for (CraftFlipper.Flip f : flips) {
			String name = svc.name(f.recipe().output());
			List<String> tip = recipeTip(f, name, false);
			tip.add(f.ingredients() + (f.ingredients() == 1 ? " ingredient" : " different ingredients"));
			if (!Double.isNaN(f.craftsPerHour())) {
				tip.add("Up to " + rate(f.craftsPerHour()) + " crafts/hr (how fast it sells, ingredient supply, your budget)");
				tip.add("Profit/hr: " + num(f.profitPerHour()) + (f.speedGuessed() ? " (guess: no AH sales seen yet, assumes 1/hr)" : ""));
			}
			tip.add("Batch: x" + String.format(Locale.ROOT, "%,d", f.batch()) + " = " + num(f.batchProfit()) + " (about a day of volume)");
			tip.add("");
			tip.add("Click: /viewrecipe " + hypixelId(f.recipe().output()) + ". Right-click: hide");
			String perHour = Double.isNaN(f.profitPerHour()) ? "?" : (f.speedGuessed() ? "~" : "") + Fmt.coins(f.profitPerHour());
			rows.add(new Row(name, f.ingredients() > 1 ? f.ingredients() + " items" : null, DIM, List.of(
					new Cell(Fmt.coins(f.cost()), GRAY),
					new Cell("+" + Fmt.coins(f.profit()), GREEN),
					new Cell(perHour, f.speedGuessed() ? YELLOW : GOLD, f.profitPerHour()),
					new Cell(Fmt.pct(f.margin()), DARK_GREEN, f.margin()),
					new Cell("x" + String.format(Locale.ROOT, "%,d", f.batch()), GRAY, f.batch()),
					new Cell(f.sellTo().name(), DIM)), tip, "viewrecipe " + hypixelId(f.recipe().output())));
		}
		return new Table(List.of("Item", "Cost", "Profit", "Profit/hr", "Margin", "Batch", "Sell"), rows,
				"No craft flips match. Recipes load ~10s after joining; try mode Insta in Settings.");
	}

	private static String rate(double perHour) {
		if (Double.isInfinite(perHour)) return "unlimited";
		return perHour >= 10 ? String.format(Locale.ROOT, "%,d", Math.round(perHour)) : String.format(Locale.ROOT, "%.1f", perHour);
	}

	static Table forges(List<CraftFlipper.Flip> flips, FlipperService svc) {
		List<Row> rows = new ArrayList<>();
		for (CraftFlipper.Flip f : flips) {
			String name = svc.name(f.recipe().output());
			List<String> tip = recipeTip(f, name, false);
			tip.add("Forge time: " + Fmt.duration(f.recipe().durationSeconds()));
			tip.add("");
			tip.add("Click: /viewrecipe " + hypixelId(f.recipe().output()));
			rows.add(new Row(name, null, 0, List.of(
					new Cell(Fmt.coins(f.cost()), GRAY),
					new Cell("+" + Fmt.coins(f.profit()), GREEN),
					new Cell(Fmt.duration(f.recipe().durationSeconds()), GRAY, f.recipe().durationSeconds()),
					new Cell(Fmt.coins(f.profitPerHour()), GOLD, f.profitPerHour())), tip, "viewrecipe " + hypixelId(f.recipe().output())));
		}
		return new Table(List.of("Item", "Cost", "Profit", "Time", "Profit/hr"), rows,
				"No forge flips match your filters.");
	}

	static Table npc(List<CraftFlipper.Flip> shop, List<FlipperService.NpcFlip> toNpc, FlipperService svc) {
		List<Row> rows = new ArrayList<>();
		for (CraftFlipper.Flip f : shop) {
			String name = svc.name(f.recipe().output());
			String npcName = f.recipe().requirement() == null ? "NPC" : f.recipe().requirement().replace(" (NPC)", "");
			rows.add(new Row(name + " (" + npcName + ")", "SHOP", AQUA, List.of(
					new Cell(Fmt.coins(f.cost()), GRAY),
					new Cell(Fmt.coins(f.revenue()), GRAY),
					new Cell("+" + Fmt.coins(f.profit()), GREEN),
					new Cell(Fmt.coins(f.batchProfit()), GOLD)), recipeTip(f, name, true), null));
		}
		for (FlipperService.NpcFlip f : toNpc) {
			String name = svc.name(f.bazaarId());
			List<String> tip = List.of(name, "Buy on the bazaar at: " + num(f.buyAt()), "NPC pays: " + num(f.npcPrice()),
					"Profit/item: " + num(f.profit()) + " (" + Fmt.pct(f.margin()) + "), no tax",
					"~" + Fmt.coins(f.unitsPerDay()) + " items/day (volume or budget)", "", "Click: /bz " + name);
			rows.add(new Row(name, "BZ>NPC", GOLD, List.of(
					new Cell(num(f.buyAt()), GRAY),
					new Cell(num(f.npcPrice()), GRAY),
					new Cell("+" + num(f.profit()), GREEN),
					new Cell(Fmt.coins(f.dailyProfit()), GOLD)), tip, "bz " + name, f.buyAt(), null));
		}
		return new Table(List.of("Item", "Buy", "Sell", "Profit", "Per day"), rows,
				"No NPC flips right now.");
	}

	// ------------------------------------------------------------------ profit tracker

	static String ago(long ms) {
		return Fmt.duration(Math.max(0, ms / 1000)) + " ago";
	}

	static Table profitRecent(List<ProfitTracker.Flip> flips, long now) {
		List<Row> rows = new ArrayList<>();
		for (ProfitTracker.Flip f : flips) {
			String qty = f.qty > 1 ? (long) f.qty + "x " : "";
			List<String> tip = new ArrayList<>();
			tip.add(qty + f.item);
			tip.add("Bought (" + f.buyMarket + "): " + num(f.cost) + (f.qty > 1 ? "  (" + num(f.cost / f.qty) + " each)" : ""));
			tip.add("Sold (" + f.sellMarket + "): " + num(f.proceeds) + (f.qty > 1 ? "  (" + num(f.proceeds / f.qty) + " each)" : ""));
			if (f.fees > 0) tip.add("AH listing fee (estimated): -" + num(f.fees));
			tip.add("Profit: " + (f.profit >= 0 ? "+" : "") + num(f.profit) + " (" + Fmt.pct(f.cost > 0 ? f.profit / f.cost : 0) + ")");
			tip.add("Held for " + Fmt.duration(Math.max(0, (f.soldAt - f.boughtAt) / 1000)) + ", sold " + ago(now - f.soldAt));
			if (f.viaFlipper) tip.add("Picked from the flipper (snipe or clicked row)");
			rows.add(new Row(qty + f.item, f.viaFlipper ? "PICK" : null, PURPLE, List.of(
					new Cell(Fmt.coins(f.cost), GRAY),
					new Cell(Fmt.coins(f.proceeds), GRAY),
					new Cell((f.profit >= 0 ? "+" : "") + Fmt.coins(f.profit), f.profit >= 0 ? GREEN : RED),
					new Cell(Fmt.duration(Math.max(0, (now - f.soldAt) / 1000)), DIM)), tip, null));
		}
		return new Table(List.of("Finished flips", "Cost", "Sold for", "Profit", "When"), rows,
				"No finished flips yet. Buys and sales are picked up from Hypixel's chat messages.");
	}

	static Table profitHolding(List<ProfitTracker.Lot> lots, FlipperService svc, long now) {
		List<Row> rows = new ArrayList<>();
		for (ProfitTracker.Lot l : lots) {
			double cost = l.qty * l.unitCost;
			FlipperService.SellHint hint = svc.sellHint(l.item);
			double net = hint == null ? 0 : hint.net() * l.qty;
			String qty = l.qty > 1 ? (long) l.qty + "x " : "";
			List<String> tip = new ArrayList<>();
			tip.add(qty + l.item);
			tip.add("Bought (" + l.market + ") " + ago(now - l.time) + " for " + num(cost) + (l.qty > 1 ? "  (" + num(l.unitCost) + " each)" : ""));
			if (hint != null) {
				tip.add("List at " + num(hint.listAt()) + " on the " + (hint.market().equals("BZ") ? "bazaar" : "AH") + ": " + hint.note());
				tip.add("You'd get " + num(net) + " after fees: " + (net >= cost ? "+" : "") + num(net - cost));
			} else {
				tip.add("No current price for this exact name (renamed items can't be matched)");
			}
			if (l.viaFlipper) tip.add("Picked from the flipper");
			tip.add("");
			tip.add("Right-click to stop tracking it (if you used or gave it away)");
			rows.add(new Row(qty + l.item, l.viaFlipper ? "PICK" : null, PURPLE, List.of(
					new Cell(Fmt.coins(cost), GRAY),
					new Cell(hint != null ? Fmt.coins(hint.listAt()) + " " + hint.market() : "?", hint != null ? WHITE : DIM),
					new Cell(hint != null ? (net >= cost ? "+" : "") + Fmt.coins(net - cost) : "-", hint == null ? DIM : net >= cost ? GREEN : RED),
					new Cell(Fmt.duration(Math.max(0, (now - l.time) / 1000)), DIM)), tip, null, 0, l.item));
		}
		return new Table(List.of("Holding", "Cost", "List at", "If sold", "Held"), rows,
				"Nothing held. Items you buy show here until you sell them.");
	}

	// ------------------------------------------------------------------ orders

	static Table orders(List<dev.sbflipper.core.OrderTracker.Order> orders, long now) {
		List<Row> rows = new ArrayList<>();
		for (var o : orders) {
			String status;
			int color;
			switch (o.status) {
				case TOP -> { status = "Top"; color = GREEN; }
				case OUTBID -> { status = o.buy ? "Outbid" : "Undercut"; color = RED; }
				case FILLED -> { status = "Filled"; color = GOLD; }
				default -> { status = "?"; color = DIM; }
			}
			List<String> tip = new ArrayList<>();
			tip.add((o.buy ? "Buy order: " : "Sell offer: ") + (long) o.amount + "x " + o.item);
			tip.add("Your price: " + num(o.unitPrice) + " each (" + num(o.unitPrice * o.amount) + " total)");
			if (o.bestPrice > 0) tip.add("Best " + (o.buy ? "buy order" : "sell offer") + " now: " + num(o.bestPrice));
			if (o.status == dev.sbflipper.core.OrderTracker.Status.OUTBID) tip.add(o.buy ? "Someone pays more: relist above " + num(o.bestPrice) : "Someone sells cheaper: relist below " + num(o.bestPrice));
			if (o.status == dev.sbflipper.core.OrderTracker.Status.FILLED) tip.add("Filled: claim it in the bazaar");
			if (o.status == dev.sbflipper.core.OrderTracker.Status.UNKNOWN) tip.add("No live price for this name yet");
			tip.add("Placed " + ago(now - o.created));
			tip.add("");
			tip.add("Click: /bz " + o.item + ". Right-click: remove from the list");
			rows.add(new Row((long) o.amount + "x " + o.item, null, 0, List.of(
					new Cell(o.buy ? "Buy" : "Sell", o.buy ? AQUA : GOLD),
					new Cell(Fmt.coins(o.unitPrice), WHITE),
					new Cell(o.bestPrice > 0 ? Fmt.coins(o.bestPrice) : "-", GRAY),
					new Cell(status, color)), tip, "bz " + o.item, 0, "order"));
		}
		return new Table(List.of("Your orders", "Side", "Yours", "Best now", "Status"), rows,
				"No open orders. Bazaar buy orders and sell offers you place show here.");
	}

	// ------------------------------------------------------------------ search and watchlist

	static Table search(List<FlipperService.SearchResult> results, FlipperService svc) {
		List<Row> rows = new ArrayList<>();
		for (FlipperService.SearchResult r : results) {
			boolean watched = svc.findWatch(r.name()) != null;
			List<String> tip = new ArrayList<>();
			tip.add(r.name());
			if (r.bazaar()) {
				tip.add("Bazaar: buy instantly " + num(r.buy()) + ", sell instantly " + num(r.sell()));
			} else {
				tip.add("AH: cheapest BIN " + num(r.buy()) + " (" + r.listings() + " listed), clean price " + num(r.sell()));
				tip.add(Double.isNaN(r.salesPerDay()) ? "Sell speed: collecting data" : "Sells ~" + speed(r.salesPerDay()) + " per day");
			}
			tip.add(averages("Price", r.avg24(), Double.NaN));
			tip.add("");
			tip.add("Click: open it" + (r.bazaar() ? " (/bz)" : " (/ahs)") + ". Right-click: " + (watched ? "stop watching" : "watch it (alert at 95% of now)"));
			rows.add(new Row(r.name(), watched ? "WATCH" : r.bazaar() ? "BZ" : "AH", watched ? PURPLE : DIM, List.of(
					new Cell(Fmt.coins(r.buy()), WHITE),
					new Cell(Fmt.coins(r.sell()), GRAY),
					new Cell(Double.isNaN(r.avg24()) ? "-" : Fmt.coins(r.avg24()), DIM),
					new Cell(r.bazaar() ? "-" : Double.isNaN(r.salesPerDay()) ? "?" : speed(r.salesPerDay()) + "/d", GRAY)),
					tip, (r.bazaar() ? "bz " : "ahs ") + r.name(), r.buy(), r.id() + "|" + r.bazaar()));
		}
		return new Table(List.of("Results", "Buy", "Sell", "24h avg", "Speed"), rows, "No items match. Try part of the name, like \"hyperion\".");
	}

	static Table watchlist(List<dev.sbflipper.core.FlipConfig.Watch> watches, FlipperService svc) {
		List<Row> rows = new ArrayList<>();
		for (var w : watches) {
			double now = svc.currentPrice(w);
			boolean hit = !Double.isNaN(now) && now <= w.target;
			List<String> tip = List.of(w.name, (w.bazaar ? "Bazaar lowest sell offer" : "Cheapest BIN") + " now: " + (Double.isNaN(now) ? "unknown" : num(now)),
					"Alert at or below: " + num(w.target), "Change it: /flips watch <price> " + w.name, "",
					"Click: open it. Right-click: stop watching");
			rows.add(new Row(w.name, hit ? "HIT" : null, GREEN, List.of(
					new Cell(Fmt.coins(w.target), WHITE),
					new Cell(Double.isNaN(now) ? "?" : Fmt.coins(now), hit ? GREEN : GRAY),
					new Cell(w.bazaar ? "Bazaar" : "AH", DIM)), tip, (w.bazaar ? "bz " : "ahs ") + w.name, 0, "watch"));
		}
		return new Table(List.of("Watching (type above to search)", "Target", "Now", "Where"), rows,
				"Type an item name above. Right-click a result to watch it.");
	}
}
