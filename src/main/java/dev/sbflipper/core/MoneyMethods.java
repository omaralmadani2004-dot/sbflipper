package dev.sbflipper.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Money-making methods with coins per hour at each gear level, plus a step-by-step gear guide per method.
 *
 * - FARMING and GEMSTONE are calculated from game mechanics (fortune, mining speed, pristine).
 * - LOOT methods (slayers, Diana, lava fishing) use the NEU loot tables: expected loot per kill from every
 *   drop's chance x amount x live price (magic find raises drops at 5% or rarer), times an assumed pace
 *   you can change, minus the spawn cost.
 * - SHARDS prices hunting shards live; coins/hr needs your own shards per hour.
 * - ESTIMATE methods are too random to calculate and show a range from a guide.
 * - TRACKED methods show what SkyCofl measured from players (see {@link TrackedMethods}).
 *
 * Prices: bazaar insta-sell after tax, NPC price, the cheapest AH listing after fees, or a compressed form
 * from the recipes, whichever pays most. Big volumes (farming, mining) only count what the bazaar can
 * absorb: at most a quarter of an item's hourly insta-sell volume goes at the bazaar price, the rest at
 * the next-best form or the NPC price.
 */
public final class MoneyMethods {
	public static final String[] TIERS = {"Early", "Mid", "Late", "Max"};

	public enum Kind { FARMING, GEMSTONE, LOOT, SHARDS, ESTIMATE, TRACKED }

	/** One gear level (or, for SHARDS, one shard). For estimates coinsPerHour is the middle of low..high. */
	public record TierResult(String name, double coinsPerHour, double low, double high, boolean estimate,
							 List<String> stats, List<String> gear, List<String> breakdown) {}

	/** A piece of gear in a guide step. slot: helmet, chestplate, leggings, boots, necklace, cloak, belt, gloves, pet, pet2, hotbar1-4. */
	public record GearItem(String slot, String id, String why, String stat, List<String> enchants, List<String> upgrades) {}

	/** A checklist line; itemId (optional) ticks it when you own that item. */
	public record Task(String text, String itemId) {}

	/** What a step needs besides gear slots: accessory power, attributes, bait, consumables... */
	public record Extra(String label, String text) {}

	public record Step(String name, String level, List<GearItem> items, List<Task> tasks, List<Extra> extras) {}

	public record Guide(List<Step> steps, String goal, String credit) {}

	/** What SkyCofl knows about a method. setupSlug: whose gear levels to load (null: the mod has its own guide). few: hardly any data. */
	public record Tracked(String slug, String setupSlug, double hours, int players, boolean few, String warp, List<String> steps,
						  List<Cofl.Requirement> requirements, String icon) {}

	public record Result(String id, String name, String category, Kind kind, String where, String requirements,
						 String note, String source, List<TierResult> tiers, Guide guide, String paceUnit, List<String> sources, Tracked tracked) {
		public Result(String id, String name, String category, Kind kind, String where, String requirements, String note, String source,
					  List<TierResult> tiers, Guide guide, String paceUnit, List<String> sources) {
			this(id, name, category, kind, where, requirements, note, source, tiers, guide, paceUnit, sources, null);
		}

		/** The rate to rank by: the players' average, else Late gear, else the best known. */
		public TierResult main() {
			TierResult t = tier(TrackedMethods.AVERAGE);
			if (t == null) t = tier("Late");
			return t != null || tiers.isEmpty() ? t : tiers.get(tiers.size() - 1);
		}

		/** The tier with this name, or null if the method has none. */
		public TierResult tier(String name) {
			for (TierResult t : tiers) if (t.name().equals(name)) return t;
			return null;
		}

		public double best() {
			double b = Double.NaN;
			for (TierResult t : tiers) if (Double.isNaN(b) || t.coinsPerHour() > b) b = t.coinsPerHour();
			return b;
		}
	}

	private final JsonObject data;

	public MoneyMethods(JsonObject data) {
		this.data = data;
	}

	public static MoneyMethods load() {
		try (InputStream in = MoneyMethods.class.getResourceAsStream("/assets/sbflipper/money_methods.json")) {
			if (in == null) throw new IllegalStateException("money_methods.json missing from the mod jar");
			return new MoneyMethods(JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject());
		} catch (java.io.IOException e) {
			throw new java.io.UncheckedIOException(e);
		}
	}

	public String updated() {
		return data.has("updated") ? data.get("updated").getAsString() : "?";
	}

	public List<String> sources() {
		return strings(data.getAsJsonArray("sources"));
	}

	// ------------------------------------------------------------------ prices

	/** Prices NEU item ids: bazaar insta-sell after tax, NPC, AH (cheapest listing after fees), or a compressed form. */
	public static final class Pricer {
		private final Bazaar bz;
		private final HypixelItems items;
		private final Map<String, AuctionIndex.KeyStats> ah;
		private final int minListings;
		private final double tax;
		private final Map<String, String> names;
		private final java.util.function.ToDoubleFunction<String> soldMedian;
		private final Map<String, List<Map.Entry<String, Double>>> compress = new HashMap<>();
		private final Map<String, Double> cache = new HashMap<>();
		private final Map<String, String> via = new HashMap<>();

		public Pricer(Bazaar bz, HypixelItems items, Recipes recipes, double tax) {
			this(bz, items, recipes, tax, null, 4);
		}

		public Pricer(Bazaar bz, HypixelItems items, Recipes recipes, double tax, Map<String, AuctionIndex.KeyStats> ah, int minListings) {
			this(bz, items, recipes, tax, ah, minListings, k -> Double.NaN);
		}

		/** @param soldMedian median price of real AH sales for a key (NaN if not enough sales). */
		public Pricer(Bazaar bz, HypixelItems items, Recipes recipes, double tax, Map<String, AuctionIndex.KeyStats> ah, int minListings,
					  java.util.function.ToDoubleFunction<String> soldMedian) {
			this.soldMedian = soldMedian;
			this.bz = bz;
			this.items = items;
			this.tax = tax;
			this.ah = ah == null ? Map.of() : ah;
			this.minListings = Math.max(1, minListings);
			this.names = recipes == null ? Map.of() : recipes.names;
			if (recipes != null) {
				for (Recipes.Recipe r : recipes.recipes) {
					if (r.type() != Recipes.Type.CRAFT || r.inputs().size() != 1) continue;
					Map.Entry<String, Double> in = r.inputs().entrySet().iterator().next();
					if (in.getKey().equals(r.output()) || in.getValue() < 2) continue;
					compress.computeIfAbsent(in.getKey(), k -> new ArrayList<>()).add(Map.entry(r.output(), in.getValue() / r.outputCount()));
				}
			}
		}

		public String name(String neuId) {
			String n = names.get(neuId);
			if (n == null && items != null) n = items.names.get(Bazaar.neuToBazaar(neuId));
			return n != null ? cleanName(n, neuId) : Fmt.prettyId(neuId.replace("-3", "").replaceAll(";\\d+$", ""));
		}

		private boolean isPet(String neuId) {
			String n = names.get(neuId);
			return n != null && n.startsWith("[Lvl");
		}

		private Bazaar.Product product(String neuId) {
			return bz == null ? null : bz.get(Bazaar.neuToBazaar(neuId));
		}

		/** Coins one unit sells for directly: bazaar insta-sell after tax, NPC, or AH (cheapest BIN after fees). */
		public double direct(String neuId, double npcFallback) {
			double best = 0;
			Bazaar.Product p = product(neuId);
			if (p != null && !Double.isNaN(p.topBuyOrder()) && p.topBuyOrder() > 0) best = p.topBuyOrder() * (1 - tax);
			double npc = 0;
			if (items != null) {
				Double v = items.npcSell.get(Bazaar.neuToBazaar(neuId));
				if (v == null) v = items.npcSell.get(neuId);
				if (v != null) npc = v;
			}
			if (npc <= 0) npc = npcFallback;
			best = Math.max(best, npc);
			if (best <= 0) {
				double c = ahValue(neuId);
				if (c > 0) best = c * (1 - AuctionFlipper.ahFee(c));
			}
			return best;
		}

		/** Bazaar or NPC only: what compression targets are judged by (AH asks for rare forms are too unreliable). */
		private double directNoAh(String neuId) {
			double best = 0;
			Bazaar.Product p = product(neuId);
			if (p != null && !Double.isNaN(p.topBuyOrder()) && p.topBuyOrder() > 0) best = p.topBuyOrder() * (1 - tax);
			if (items != null) {
				Double v = items.npcSell.get(Bazaar.neuToBazaar(neuId));
				if (v == null) v = items.npcSell.get(neuId);
				if (v != null) best = Math.max(best, v);
			}
			return best;
		}

		/**
		 * What an AH-only item really sells for: the median of real sales, else the cheapest BIN only when
		 * three of the lowest listings sit within 25% of each other. A lone cheap-looking ask isn't a price.
		 */
		public double ahValue(String neuId) {
			String key = ahKey(neuId);
			double sold = soldMedian.applyAsDouble(key);
			AuctionIndex.KeyStats s = ah.get(key);
			if (!Double.isNaN(sold) && sold > 0) return s != null && s.cheapest() != null ? Math.min(sold, s.cheapest().price()) : sold;
			if (s == null || s.cheapest() == null || s.count() < Math.max(3, minListings)) return Double.NaN;
			double[] low = s.lowImplied();
			if (low == null || low.length < 3 || !AuctionFlipper.hasCluster(low, 25)) return Double.NaN;
			return s.cheapest().price();
		}

		/** What it costs to buy one: bazaar insta-buy, or the cheapest AH listing. NaN if unknown. */
		public double buyPrice(String neuId) {
			if (isPet(neuId)) { // NEU "GRIFFIN;4" = legendary Griffin; AH keys pets by type, rarity and level
				int semi = neuId.indexOf(';');
				int t = semi > 0 ? Fmt.parseInt(neuId.substring(semi + 1), -1) : -1;
				if (t < 0 || t >= PET_TIERS.length) return Double.NaN;
				String base = "PET:" + neuId.substring(0, semi) + ":" + PET_TIERS[t] + ":";
				for (String b : new String[]{"100", "200", "low"}) {
					AuctionIndex.KeyStats s = ah.get(base + b);
					if (s != null && s.cheapest() != null) return s.cheapest().price();
				}
				return Double.NaN;
			}
			Bazaar.Product p = product(neuId);
			if (p != null && !Double.isNaN(p.topSellOffer()) && p.topSellOffer() > 0) return p.topSellOffer();
			AuctionIndex.KeyStats s = ah.get(ahKey(neuId));
			if (s != null && s.cheapest() != null) return s.cheapest().price();
			return Double.NaN;
		}

		public boolean onBazaar(String neuId) {
			return product(neuId) != null;
		}

		/** AH key for a NEU id: books ENCHANTED_BOOK:name:lvl, runes RUNE:TYPE:lvl, pets by type, else the id. */
		static String ahKey(String neuId) {
			int semi = neuId.indexOf(';');
			if (semi > 0) {
				String name = neuId.substring(0, semi), lvl = neuId.substring(semi + 1);
				if (name.endsWith("_RUNE")) return "RUNE:" + name.substring(0, name.length() - 5) + ":" + lvl;
				return "ENCHANTED_BOOK:" + name.toLowerCase(Locale.ROOT) + ":" + lvl;
			}
			return neuId;
		}

		/** Coins per unit for a loot drop (books and runes included); 0 if it can't be priced. */
		public double loot(String neuId) {
			Double c = cache.get("loot:" + neuId);
			if (c != null) return c;
			double v;
			int semi = neuId.indexOf(';');
			if (neuId.startsWith("ATTRIBUTE_SHARD_")) v = shard(name(neuId));
			else if (semi > 0 && !neuId.substring(0, semi).endsWith("_RUNE")) {
				String bzId = "ENCHANTMENT_" + neuId.substring(0, semi) + "_" + neuId.substring(semi + 1);
				v = Math.max(direct(bzId, 0), direct(neuId, 0));
			} else v = unit(neuId, 0);
			cache.put("loot:" + neuId, v);
			return v;
		}

		/** NEU names a dropped shard by its attribute; the bazaar by its mob: "Packmaster Shard" is SHARD_PACKMASTER. */
		private double shard(String displayName) {
			String mob = displayName == null ? "" : displayName.replace(" Shard", "").trim().toUpperCase(Locale.ROOT).replace(' ', '_');
			return mob.isEmpty() ? 0 : Math.max(0, direct("SHARD_" + mob, 0));
		}

		/** Coins per unit, compressing first when that pays more. */
		public double unit(String neuId, double npcFallback) {
			Double c = cache.get(neuId);
			if (c != null) return c;
			double[] best = {direct(neuId, npcFallback)};
			String[] how = {neuId};
			walk(neuId, 1, 0, best, how);
			cache.put(neuId, best[0]);
			via.put(neuId, how[0]);
			return best[0];
		}

		public String soldAs(String neuId) {
			return via.getOrDefault(neuId, neuId);
		}

		private void walk(String id, double units, int depth, double[] best, String[] how) {
			if (depth >= 3) return;
			for (Map.Entry<String, Double> up : compress.getOrDefault(id, List.of())) {
				double u = units * up.getValue();
				double v = directNoAh(up.getKey()) / u;
				if (v > best[0]) {
					best[0] = v;
					how[0] = up.getKey() + " (x" + fmtQty(u) + ")";
				}
				walk(up.getKey(), u, depth + 1, best, how);
			}
		}

		/**
		 * Average coins per unit when selling {@code perHour} units an hour: each bazaar form takes at most a
		 * quarter of its hourly insta-sell volume, the rest goes to the next form or the NPC.
		 */
		public double unitAt(String neuId, double npcFallback, double perHour) {
			if (perHour <= 0) return unit(neuId, npcFallback);
			List<double[]> forms = new ArrayList<>(); // {value per raw, raw units per hour it can take}
			collect(neuId, 1, 0, forms);
			double npc = npcFallback;
			if (items != null) {
				Double v = items.npcSell.get(Bazaar.neuToBazaar(neuId));
				if (v != null && v > npc) npc = v;
			}
			forms.sort((a, b) -> Double.compare(b[0], a[0]));
			double left = perHour, coins = 0;
			for (double[] f : forms) {
				if (left <= 0 || f[0] <= npc) break;
				double take = Math.min(left, f[1]);
				coins += take * f[0];
				left -= take;
			}
			coins += Math.max(0, left) * npc;
			return coins / perHour;
		}

		private void collect(String id, double units, int depth, List<double[]> out) {
			Bazaar.Product p = product(id);
			if (p != null && !Double.isNaN(p.topBuyOrder()) && p.topBuyOrder() > 0) {
				double capacity = Math.max(0, p.instaSellWeek()) / 168.0 * 0.25 * units;
				out.add(new double[]{p.topBuyOrder() * (1 - tax) / units, capacity});
			}
			if (depth >= 3) return;
			for (Map.Entry<String, Double> up : compress.getOrDefault(id, List.of())) collect(up.getKey(), units * up.getValue(), depth + 1, out);
		}

		/** Bazaar products whose id starts with a prefix, most valuable first (insta-sell after tax). */
		public List<Map.Entry<String, Double>> bazaarStartingWith(String prefix, int limit) {
			List<Map.Entry<String, Double>> out = new ArrayList<>();
			if (bz == null) return out;
			for (Bazaar.Product p : bz.products.values()) {
				if (!p.id().startsWith(prefix) || Double.isNaN(p.topBuyOrder()) || p.topBuyOrder() <= 0) continue;
				out.add(Map.entry(p.id(), p.topBuyOrder() * (1 - tax)));
			}
			out.sort(Map.Entry.<String, Double>comparingByValue().reversed());
			return out.size() > limit ? out.subList(0, limit) : out;
		}
	}

	private static final String[] PET_TIERS = {"COMMON", "UNCOMMON", "RARE", "EPIC", "LEGENDARY", "MYTHIC"};

	/** NEU display names: pets read "[Lvl {LVL}] Griffin"; books just "Enchanted Book". */
	public static String cleanName(String n, String id) {
		if (n.startsWith("[Lvl {LVL}] ")) {
			n = n.substring("[Lvl {LVL}] ".length());
			int semi = id.indexOf(';');
			int t = semi > 0 ? Fmt.parseInt(id.substring(semi + 1), -1) : -1;
			if (t >= 0 && t < PET_TIERS.length) n = Fmt.prettyId(PET_TIERS[t]) + " " + n;
			return n;
		}
		if (n.equals("Enchanted Book") && id.contains(";")) {
			int semi = id.indexOf(';');
			return Fmt.prettyId(id.substring(0, semi)) + " " + Fmt.roman(Fmt.parseInt(id.substring(semi + 1), 1)) + " (book)";
		}
		return n;
	}

	static String singular(String unit) {
		if (unit.endsWith("sses")) return unit.substring(0, unit.length() - 2);
		return unit.endsWith("s") ? unit.substring(0, unit.length() - 1) : unit;
	}

	private static String fmtQty(double q) {
		return q == Math.rint(q) ? String.format(Locale.ROOT, "%,d", (long) q) : String.format(Locale.ROOT, "%,.1f", q);
	}

	// ------------------------------------------------------------------ calculation

	public List<Result> compute(Pricer pricer) {
		return compute(pricer, null, null);
	}

	/** @param mobs NEU loot tables (null: loot methods price nothing); mayor: current mayor, for event methods. */
	public List<Result> compute(Pricer pricer, Map<String, Recipes.MobDrops> mobs, String mayor) {
		List<Result> out = new ArrayList<>();
		JsonObject farming = data.getAsJsonObject("farming");
		for (JsonElement e : farming.getAsJsonArray("crops")) out.add(farmingMethod(e.getAsJsonObject(), farming, pricer));
		JsonObject gems = data.getAsJsonObject("gemstones");
		for (JsonElement e : gems.getAsJsonArray("gems")) out.add(gemMethod(e.getAsJsonObject(), gems, pricer));
		if (data.has("loot")) for (JsonElement e : data.getAsJsonArray("loot")) out.add(lootMethod(e.getAsJsonObject(), pricer, mobs, mayor));
		if (data.has("shards")) out.add(shardMethod(data.getAsJsonObject("shards"), pricer, 0));
		for (JsonElement e : data.getAsJsonArray("estimates")) out.add(estimate(e.getAsJsonObject()));
		return out;
	}

	// ---- farming

	public TierResult farmingCustom(String cropId, double fortune, Pricer pricer) {
		JsonObject farming = data.getAsJsonObject("farming");
		for (JsonElement e : farming.getAsJsonArray("crops")) {
			JsonObject c = e.getAsJsonObject();
			if (c.get("id").getAsString().equals(cropId)) return farmingTier(c, farming, "Your stats", fortune, List.of(), pricer);
		}
		return null;
	}

	private Result farmingMethod(JsonObject c, JsonObject farming, Pricer pricer) {
		List<TierResult> tiers = new ArrayList<>();
		for (JsonElement te : farming.getAsJsonArray("tiers")) {
			JsonObject t = te.getAsJsonObject();
			JsonElement f = t.get("fortune");
			double fortune = f.isJsonPrimitive() && f.getAsJsonPrimitive().isString() ? c.get("max").getAsDouble() : f.getAsDouble();
			tiers.add(farmingTier(c, farming, t.get("name").getAsString(), fortune, strings(t.getAsJsonArray("gear")), pricer));
		}
		String name = c.get("name").getAsString();
		Map<String, String> vars = new HashMap<>();
		JsonArray tools = c.getAsJsonArray("tools");
		for (int i = 0; i < tools.size(); i++) vars.put("{tool" + (i + 1) + "}", tools.get(i).getAsString());
		vars.put("{pet}", c.has("pet") ? c.get("pet").getAsString() : "ELEPHANT;4");
		vars.put("{crop}", name);
		double bps = farming.get("blocksPerSecond").getAsDouble(), up = farming.get("uptime").getAsDouble();
		return new Result("farm_" + c.get("id").getAsString(), name + " farming", "Farming", Kind.FARMING,
				"The Garden (" + name + " plot)", "Garden level " + c.get("garden").getAsInt(),
				c.has("note") ? c.get("note").getAsString() : null,
				"Calculated: " + trim(bps) + " blocks/s, " + Math.round(up * 100) + "% uptime, live prices, no pests or visitors",
				tiers, guide("farming", vars), null, strings(farming.getAsJsonArray("sources")));
	}

	private TierResult farmingTier(JsonObject c, JsonObject farming, String tierName, double fortune, List<String> gear, Pricer pricer) {
		double blocks = farming.get("blocksPerSecond").getAsDouble() * 3600 * farming.get("uptime").getAsDouble();
		List<String> lines = new ArrayList<>();
		double coins = 0;
		JsonArray raws = c.getAsJsonArray("raw");
		double drops = cropDrops(blocks, c.get("drops").getAsDouble(), fortune, c.has("replenish") && c.get("replenish").getAsBoolean());
		double npc = c.get("npc").getAsDouble();
		for (JsonElement r : raws) {
			String id = r.getAsString();
			double share = drops / raws.size();
			double unit = pricer.unitAt(id, npc, share);
			coins += share * unit;
			lines.add(fmtQty(Math.round(share)) + " " + pricer.name(id) + " x " + coinStr(unit));
		}
		if (c.has("extra")) {
			JsonObject x = c.getAsJsonObject("extra");
			String id = x.get("raw").getAsString();
			double xd = cropDrops(blocks, x.get("drops").getAsDouble(), fortune, x.has("replenish") && x.get("replenish").getAsBoolean());
			double unit = pricer.unitAt(id, x.get("npc").getAsDouble(), xd);
			coins += xd * unit;
			lines.add(fmtQty(Math.round(xd)) + " " + pricer.name(id) + " x " + coinStr(unit));
		}
		List<String> stats = List.of(Math.round(fortune) + " farming fortune", fmtQty(Math.round(blocks)) + " blocks/hr");
		return new TierResult(tierName, coins, coins, coins, false, stats, gear, lines);
	}

	/** EliteFarmers' formula: blocks x base drops x (100 + fortune)/100, minus one per block for replenish crops. */
	static double cropDrops(double blocks, double baseDrops, double fortune, boolean replenish) {
		double d = blocks * baseDrops * (Math.max(0, fortune) + 100) / 100.0;
		return replenish ? Math.max(0, d - blocks) : d;
	}

	// ---- gemstones

	public TierResult gemCustom(String gemId, double speed, double fortune, double pristine, Pricer pricer) {
		JsonObject gems = data.getAsJsonObject("gemstones");
		for (JsonElement e : gems.getAsJsonArray("gems")) {
			JsonObject g = e.getAsJsonObject();
			if (g.get("id").getAsString().equals(gemId)) return gemTier(g, gems, "Your stats", speed, fortune, pristine, List.of(), pricer);
		}
		return null;
	}

	private Result gemMethod(JsonObject g, JsonObject gems, Pricer pricer) {
		List<TierResult> tiers = new ArrayList<>();
		for (JsonElement te : gems.getAsJsonArray("tiers")) {
			JsonObject t = te.getAsJsonObject();
			tiers.add(gemTier(g, gems, t.get("name").getAsString(), t.get("speed").getAsDouble(), t.get("fortune").getAsDouble(),
					t.get("pristine").getAsDouble(), strings(t.getAsJsonArray("gear")), pricer));
		}
		String name = g.get("name").getAsString();
		return new Result("gem_" + g.get("id").getAsString(), name + " gemstone mining", "Mining", Kind.GEMSTONE,
				g.get("where").getAsString(), "Access to that mining area",
				"Late is set so the result is close to what players really collect per hour. The other levels are estimates: put in your own stats on the Rates tab.",
				"Calculated: wiki mining formula, " + Math.round(gems.get("uptime").getAsDouble() * 100) + "% uptime, live prices",
				tiers, guide("gemstone", Map.of("{gem}", name)), null, strings(gems.getAsJsonArray("sources")));
	}

	private TierResult gemTier(JsonObject g, JsonObject gems, String tierName, double speed, double fortune, double pristine,
							   List<String> gear, Pricer pricer) {
		double strength = g.get("strength").getAsDouble();
		int ticks = ticksToBreak(strength, speed);
		double blocks = 20.0 * 3600 / ticks * gems.get("uptime").getAsDouble();
		double rolls = blocks * gems.get("roughPerBlock").getAsDouble() * (1 + Math.max(0, fortune) / 100.0);
		double p = Math.max(0, Math.min(100, pristine)) / 100.0;
		String type = g.get("id").getAsString().toUpperCase(Locale.ROOT);
		String roughId = "ROUGH_" + type + "_GEM", flawedId = "FLAWED_" + type + "_GEM";
		double roughCount = rolls * (1 - p), flawedCount = rolls * p;
		double rough = pricer.unitAt(roughId, 0, roughCount), flawed = pricer.unitAt(flawedId, 0, flawedCount);
		double coins = roughCount * rough + flawedCount * flawed;
		String n = g.get("name").getAsString();
		List<String> lines = new ArrayList<>(List.of(fmtQty(Math.round(roughCount)) + " Rough " + n + " x " + coinStr(rough),
				fmtQty(Math.round(flawedCount)) + " Flawed " + n + " x " + coinStr(flawed)));
		if (gems.has("bonus")) { // Glossy Gemstones: a flat number per block, as measured
			JsonObject x = gems.getAsJsonObject("bonus");
			String id = x.get("id").getAsString();
			double count = blocks * x.get("perBlock").getAsDouble(), unit = pricer.unitAt(id, 0, count);
			if (unit > 0) {
				coins += count * unit;
				lines.add(fmtQty(Math.round(count * 10) / 10.0) + " " + pricer.name(id) + " x " + coinStr(unit));
			}
		}
		List<String> stats = List.of(fmtQty(Math.round(speed)) + " speed (" + ticks + " ticks)", Math.round(fortune) + " fortune, " + trim(pristine) + " pristine");
		return new TierResult(tierName, coins, coins, coins, false, stats, gear, lines);
	}

	/** Wiki formula: round(strength x 30 / speed) ticks, at least 4; over 60x strength breaks in 1 tick. */
	static int ticksToBreak(double strength, double speed) {
		if (speed <= 0) return Integer.MAX_VALUE / 2;
		if (speed > 60 * strength) return 1;
		return (int) Math.max(4, Math.round(strength * 30 / speed));
	}

	// ---- loot tables (slayers, Diana, fishing)

	/** Coins/hr for a loot method at your own pace and magic find. */
	public TierResult lootCustom(String methodId, double perHour, double mf, Pricer pricer, Map<String, Recipes.MobDrops> mobs) {
		for (JsonElement e : data.getAsJsonArray("loot")) {
			JsonObject m = e.getAsJsonObject();
			if (m.get("id").getAsString().equals(methodId)) return lootTier(m, "Your stats", perHour, mf, List.of(), pricer, mobs);
		}
		return null;
	}

	private Result lootMethod(JsonObject m, Pricer pricer, Map<String, Recipes.MobDrops> mobs, String mayor) {
		List<TierResult> tiers = new ArrayList<>();
		for (JsonElement te : m.getAsJsonArray("tiers")) {
			JsonObject t = te.getAsJsonObject();
			JsonObject at = m; // a gear level may farm a lower boss tier than the method's own
			if (t.has("mobs")) {
				at = m.deepCopy();
				for (String k : new String[]{"mobs", "costPerUnit", "label"}) if (t.has(k)) at.add(k, t.get(k));
			}
			tiers.add(lootTier(at, t.get("name").getAsString(), t.get("perHour").getAsDouble(), t.has("mf") ? t.get("mf").getAsDouble() : 0,
					strings(t.getAsJsonArray("gear")), pricer, mobs));
		}
		String note = m.has("note") ? m.get("note").getAsString() : null;
		if (m.has("mayor")) {
			String need = m.get("mayor").getAsString();
			boolean active = mayor != null && mayor.toLowerCase(Locale.ROOT).contains(need.toLowerCase(Locale.ROOT));
			note = (active ? "Active now: " + need + " is mayor. " : "Only while " + need + " is mayor (now: " + (mayor == null || mayor.isBlank() ? "unknown" : mayor) + "). ")
					+ (note == null ? "" : note);
		}
		String unit = m.get("unit").getAsString();
		return new Result(m.get("id").getAsString(), m.get("name").getAsString(), m.get("category").getAsString(), Kind.LOOT,
				m.get("where").getAsString(), m.get("requirements").getAsString(), note,
				"Loot tables: NEU repo. Live prices. Pace (" + unit + "/hr): "
						+ (m.has("paceNote") ? m.get("paceNote").getAsString() : "an estimate, put in yours on the Rates tab."),
				tiers, guide(m.has("setup") ? m.get("setup").getAsString() : m.get("id").getAsString(), Map.of()), unit, strings(m.getAsJsonArray("sources")));
	}

	private TierResult lootTier(JsonObject m, String tierName, double perHour, double mf, List<String> gear, Pricer pricer,
								Map<String, Recipes.MobDrops> mobs) {
		Map<String, Double> perItem = new LinkedHashMap<>(); // item -> coins per unit of pace
		double mobShare = m.has("treasureShare") ? 1 - m.get("treasureShare").getAsDouble() : 1;
		JsonArray list = m.getAsJsonArray("mobs");
		double totalWeight = 0;
		for (JsonElement e : list) totalWeight += e.getAsJsonObject().has("weight") ? e.getAsJsonObject().get("weight").getAsDouble() : 1;
		boolean mfOn = !m.has("mf") || m.get("mf").getAsBoolean();
		for (JsonElement e : list) {
			JsonObject mob = e.getAsJsonObject();
			double share = mobShare * (mob.has("weight") ? mob.get("weight").getAsDouble() : 1) / totalWeight;
			Recipes.MobDrops table = mobs == null ? null : mobs.get(mob.get("id").getAsString());
			if (table == null) continue;
			for (Recipes.Drop d : table.drops()) {
				double chance = d.chance();
				if (mfOn && chance <= 0.05) chance = Math.min(1, chance * (1 + Math.max(0, mf) / 100.0));
				double v = d.avgCount() * chance * pricer.loot(d.id()) * share;
				if (v > 0) perItem.merge(d.id(), v, Double::sum);
			}
		}
		if (m.has("treasure")) {
			double tShare = m.get("treasureShare").getAsDouble();
			JsonArray tr = m.getAsJsonArray("treasure");
			double tw = 0;
			for (JsonElement e : tr) tw += e.getAsJsonObject().get("weight").getAsDouble();
			for (JsonElement e : tr) {
				JsonObject t = e.getAsJsonObject();
				double share = tShare * t.get("weight").getAsDouble() / tw;
				if (t.has("coins")) perItem.merge("COINS", share * t.get("coins").getAsDouble(), Double::sum);
				else perItem.merge(t.get("id").getAsString(), share * pricer.loot(t.get("id").getAsString()), Double::sum);
			}
		}
		double cost = m.has("costPerUnit") ? m.get("costPerUnit").getAsDouble() : 0;
		double perUnit = 0;
		for (double v : perItem.values()) perUnit += v;
		double coins = Math.max(0, perHour) * (perUnit - cost);
		List<Map.Entry<String, Double>> top = new ArrayList<>(perItem.entrySet());
		top.sort(Map.Entry.<String, Double>comparingByValue().reversed());
		List<String> lines = new ArrayList<>();
		for (Map.Entry<String, Double> e : top) {
			if (lines.size() >= 6) break;
			String what = e.getKey().equals("COINS") ? "Coins from treasure" : pricer.name(e.getKey());
			lines.add(what + ": " + Fmt.coins(e.getValue() * perHour) + "/hr");
		}
		if (cost > 0) lines.add("Spawn cost: -" + Fmt.coins(cost * perHour) + "/hr");
		String unit = m.get("unit").getAsString();
		List<String> stats = new ArrayList<>();
		stats.add(trim(perHour) + " " + unit + "/hr");
		if (m.has("label")) stats.add(m.get("label").getAsString());
		if (mfOn) stats.add(Math.round(mf) + " magic find");
		stats.add(Fmt.coins(perUnit - cost) + " per " + singular(unit));
		return new TierResult(tierName, coins, coins, coins, false, stats, gear, lines);
	}

	// ---- shards (hunting)

	public Result shardMethod(JsonObject s, Pricer pricer, double shardsPerHour) {
		List<TierResult> tiers = new ArrayList<>();
		for (Map.Entry<String, Double> e : pricer.bazaarStartingWith(s.get("prefix").getAsString(), 8)) {
			String name = pricer.name(e.getKey());
			double perHour = shardsPerHour > 0 ? e.getValue() * shardsPerHour : e.getValue();
			tiers.add(new TierResult(name, perHour, perHour, perHour, false,
					List.of(Fmt.coins(e.getValue()) + " each" + (shardsPerHour > 0 ? ", " + trim(shardsPerHour) + "/hr" : "")),
					List.of(), List.of()));
		}
		return new Result(s.get("id").getAsString(), s.get("name").getAsString(), "Hunting", Kind.SHARDS, s.get("where").getAsString(),
				s.get("requirements").getAsString(),
				tiers.isEmpty() ? "No shard prices on the bazaar right now." : "No published hunting rates: these are the shards worth most now. Put in your shards/hr.",
				"Live bazaar prices", tiers, guide("hunting", Map.of()), "shards", strings(s.getAsJsonArray("sources")));
	}

	/** Item id to show as a method's icon (null if none). */
	public String iconFor(String methodId) {
		if (methodId == null) return null;
		if (methodId.startsWith("farm_")) {
			for (JsonElement e : data.getAsJsonObject("farming").getAsJsonArray("crops")) {
				JsonObject c = e.getAsJsonObject();
				if (("farm_" + c.get("id").getAsString()).equals(methodId)) return c.getAsJsonArray("raw").get(0).getAsString();
			}
			return null;
		}
		if (methodId.startsWith("gem_")) return "ROUGH_" + methodId.substring(4).toUpperCase(Locale.ROOT) + "_GEM";
		for (String group : new String[]{"loot", "estimates"}) {
			if (!data.has(group)) continue;
			for (JsonElement e : data.getAsJsonArray(group)) {
				JsonObject m = e.getAsJsonObject();
				if (m.get("id").getAsString().equals(methodId)) return m.has("icon") ? m.get("icon").getAsString() : null;
			}
		}
		JsonObject sh = shardsData();
		if (sh != null && sh.get("id").getAsString().equals(methodId) && sh.has("icon")) return sh.get("icon").getAsString();
		return null;
	}

	/** How SkyCofl's methods fit with ours; null if the data has none. */
	JsonObject tracked() {
		return data.has("tracked") ? data.getAsJsonObject("tracked") : null;
	}

	public JsonObject shardsData() {
		return data.has("shards") ? data.getAsJsonObject("shards") : null;
	}

	// ---- guide ranges

	private Result estimate(JsonObject m) {
		List<TierResult> tiers = new ArrayList<>();
		for (JsonElement te : m.getAsJsonArray("tiers")) {
			JsonObject t = te.getAsJsonObject();
			double low = t.get("low").getAsDouble(), high = t.get("high").getAsDouble();
			tiers.add(new TierResult(t.get("name").getAsString(), (low + high) / 2, low, high, true,
					List.of(low == high ? "About " + Fmt.coins(low) + "/hr" : "Guide range " + Fmt.coins(low) + " - " + Fmt.coins(high) + "/hr"),
					strings(t.getAsJsonArray("gear")), List.of()));
		}
		return new Result(m.get("id").getAsString(), m.get("name").getAsString(), m.get("category").getAsString(), Kind.ESTIMATE,
				m.get("where").getAsString(), m.get("requirements").getAsString(),
				"Too random to calculate: a range from a guide, not live prices.", "Guide: " + m.get("source").getAsString(),
				tiers, guide(m.has("setup") ? m.get("setup").getAsString() : m.get("id").getAsString(), Map.of()), null, strings(m.getAsJsonArray("sources")));
	}

	// ---- gear guides

	/** Builds a method's guide; each step's loadout starts from the previous step and replaces the slots it lists. */
	Guide guide(String setupId, Map<String, String> vars) {
		if (!data.has("setups") || !data.getAsJsonObject("setups").has(setupId)) return null;
		JsonObject s = data.getAsJsonObject("setups").getAsJsonObject(setupId);
		List<Step> steps = new ArrayList<>();
		Map<String, GearItem> loadout = new LinkedHashMap<>();
		for (JsonElement se : s.getAsJsonArray("steps")) {
			JsonObject st = se.getAsJsonObject();
			if (st.has("items")) {
				for (Map.Entry<String, JsonElement> it : st.getAsJsonObject("items").entrySet()) {
					String slot = it.getKey();
					if (it.getValue().isJsonNull()) {
						loadout.remove(slot);
						continue;
					}
					JsonObject o = it.getValue().getAsJsonObject();
					loadout.put(slot, new GearItem(slot, sub(o.get("id").getAsString(), vars), o.has("why") ? sub(o.get("why").getAsString(), vars) : null,
							o.has("stat") ? o.get("stat").getAsString() : null, strings(o.getAsJsonArray("enchants")), strings(o.getAsJsonArray("upgrades"))));
				}
			}
			List<Task> tasks = new ArrayList<>();
			if (st.has("tasks")) {
				for (JsonElement te : st.getAsJsonArray("tasks")) {
					if (te.isJsonPrimitive()) tasks.add(new Task(sub(te.getAsString(), vars), null));
					else {
						JsonObject t = te.getAsJsonObject();
						tasks.add(new Task(sub(t.get("text").getAsString(), vars), t.has("item") ? sub(t.get("item").getAsString(), vars) : null));
					}
				}
			}
			List<Extra> extras = new ArrayList<>();
			if (st.has("extras")) {
				for (JsonElement xe : st.getAsJsonArray("extras")) {
					JsonObject x = xe.getAsJsonObject();
					extras.add(new Extra(x.get("label").getAsString(), sub(x.get("text").getAsString(), vars)));
				}
			}
			steps.add(new Step(st.get("name").getAsString(), st.get("level").getAsString(), new ArrayList<>(loadout.values()), tasks, extras));
		}
		return new Guide(steps, s.has("goal") ? sub(s.get("goal").getAsString(), vars) : null, s.has("credit") ? s.get("credit").getAsString() : null);
	}

	private static String sub(String s, Map<String, String> vars) {
		for (Map.Entry<String, String> v : vars.entrySet()) s = s.replace(v.getKey(), v.getValue());
		return s;
	}

	private static List<String> strings(JsonArray a) {
		List<String> out = new ArrayList<>();
		if (a != null) for (JsonElement e : a) out.add(e.getAsString());
		return out;
	}

	private static String coinStr(double v) {
		return v >= 100 ? Fmt.coins(v) : String.format(Locale.ROOT, "%.2f", v);
	}

	private static String trim(double v) {
		return v == Math.rint(v) ? String.valueOf((long) v) : String.format(Locale.ROOT, "%.1f", v);
	}

	/** Reads stats from Hypixel's tab list Stats widget lines, e.g. "Farming Fortune: ☘1,234". */
	public static Map<String, Double> parseTabStats(List<String> lines) {
		Map<String, Double> out = new LinkedHashMap<>();
		java.util.regex.Pattern p = java.util.regex.Pattern.compile("^\\s*(Farming Fortune|Mining Speed|Mining Fortune|Gemstone Fortune|Pristine|Magic Find)\\s*:\\s*[^\\d-]*([\\d,]+(?:\\.\\d+)?)");
		for (String raw : lines) {
			java.util.regex.Matcher m = p.matcher(Fmt.stripColor(raw));
			if (m.find()) out.put(m.group(1), Double.parseDouble(m.group(2).replace(",", "")));
		}
		return out;
	}

	static Comparator<Result> byLate() {
		return Comparator.comparingDouble((Result r) -> {
			TierResult late = r.tier("Late");
			double v = late != null ? late.coinsPerHour() : r.best();
			return Double.isNaN(v) ? Double.NEGATIVE_INFINITY : v;
		}).reversed();
	}
}
