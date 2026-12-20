package dev.sbflipper.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Public data from SkyCofl (sky.coflnet.com): what an exact auction item really sells for, craft and forge outputs,
 * bazaar manipulation, and money methods measured from players. Read only; the only thing sent is the public item data
 * of auctions to price. Everything keeps working without it.
 */
public final class Cofl {
	/** Overridable so tests can point the mod at a local server; "" turns it off. */
	public static volatile String base = "https://sky.coflnet.com/api";
	/** Pause between requests: their limit is about 100 a minute. */
	static volatile long spacingMs = 700;

	/** What one auction's exact item goes for (stars, enchants and all). 0 = unknown. perDay: sales a day of items like it. */
	public record Estimate(double median, double lowest, double perDay, long at) {
		public boolean known() {
			return median > 0;
		}
	}

	/** A plain item on the AH: median sale price and sales a day. */
	public record Market(double median, double lowest, double perDay) {}

	public record Spread(boolean manipulated, double buySeconds, double sellSeconds) {}

	public record Drop(String tag, String name, double perHour, double priceEach, double coinsPerHour) {}

	/** kind is "skill_level", "hotm_tier"...; key the skill's name or null. */
	public record Requirement(String label, String kind, String key, double target) {}

	/** A money method. coinsPerHour is what players made on average, over {@code hours} of play by {@code players}. */
	public record Task(String slug, String name, String category, String description, String type, double coinsPerHour, boolean formula,
					   double hours, int players, String where, String warp, List<String> steps, List<Drop> drops,
					   List<Requirement> requirements, boolean available, String note) {}

	public record SetupItem(String slot, String tag, String name, String reason) {}

	/** A gear level of a method. coinsPerHour is NaN when SkyCofl only shows it to premium users. */
	public record Setup(String name, String tier, double coinsPerHour, String confidence, List<SetupItem> items, List<String> sources) {}

	private static final long MIN = 60_000L;

	private volatile List<Task> tasks = List.of();
	private volatile Map<String, Double> dropPrices = Map.of();
	private volatile Map<String, Market> markets = Map.of();
	/** Items asked for one at a time because the craft list doesn't have them, and when. */
	private final Map<String, Market> single = new ConcurrentHashMap<>();
	private final Map<String, Long> singleAt = new ConcurrentHashMap<>();
	private volatile Map<String, Spread> spreads = Map.of();
	private final Map<String, List<Setup>> setups = new ConcurrentHashMap<>();
	private volatile long tasksAt, pausedUntil;
	private long nextCall;
	private volatile String problem;

	public boolean enabled() {
		return !base.isEmpty();
	}

	/** True while waiting after a "too many requests" answer. */
	public boolean paused() {
		return System.currentTimeMillis() < pausedUntil;
	}

	/** The last failure, or null when the last request worked. */
	public String problem() {
		return problem;
	}

	public List<Task> tasks() {
		return tasks;
	}

	public long tasksAt() {
		return tasksAt;
	}

	/** Median sale of a plain AH item by its Hypixel id, or null. */
	public Market market(String id) {
		if (id == null) return null;
		Market m = markets.get(id);
		return m != null ? m : single.get(id);
	}

	/** What SkyCofl counts a drop at (for drops nothing else can price), NaN if unknown. */
	public double dropPrice(String id) {
		return id == null ? Double.NaN : dropPrices.getOrDefault(id, Double.NaN);
	}

	public Spread spread(String bazaarId) {
		return spreads.get(bazaarId);
	}

	public Set<String> manipulated() {
		Set<String> out = new HashSet<>();
		spreads.forEach((k, v) -> { if (v.manipulated()) out.add(k); });
		return out;
	}

	/** The gear levels of a method if loaded (empty: SkyCofl has none), else null. */
	public List<Setup> setups(String slug) {
		return setups.get(slug);
	}

	// ------------------------------------------------------------------ requests

	private JsonElement call(String path, String body) throws IOException, InterruptedException {
		if (!enabled()) throw new IOException("SkyCofl is off");
		long wait;
		synchronized (this) {
			long now = System.currentTimeMillis();
			if (now < pausedUntil) throw new IOException("SkyCofl asked for a pause");
			long at = Math.max(now, nextCall);
			nextCall = at + spacingMs;
			wait = at - now;
		}
		if (wait > 0) Thread.sleep(wait);
		try {
			JsonElement e = body == null ? Http.getElement(base + path, Map.of()) : Http.postJson(base + path, body);
			problem = null;
			return e;
		} catch (Http.StatusException e) {
			if (e.status == 429) pausedUntil = System.currentTimeMillis() + MIN;
			if (e.status != 404) problem = "HTTP " + e.status;
			throw e;
		} catch (IOException e) {
			problem = Errors.describe(e);
			throw e;
		}
	}

	/** Money methods. Also kept in {@code cache}, so the list is there at once next time. */
	public void loadTasks(Path cache) throws IOException, InterruptedException {
		JsonElement e = call("/tasks", null);
		List<Task> t = parseTasks(e);
		if (t.isEmpty()) throw new IOException("SkyCofl sent no methods");
		setTasks(t);
		tasksAt = System.currentTimeMillis();
		if (cache != null) {
			Files.createDirectories(cache.getParent());
			Files.writeString(cache, e.toString());
		}
	}

	public void readTasks(Path cache) {
		if (!enabled() || !Files.exists(cache)) return;
		try {
			setTasks(parseTasks(JsonParser.parseString(Files.readString(cache))));
			tasksAt = Files.getLastModifiedTime(cache).toMillis();
		} catch (IOException | RuntimeException e) {
			Errors.once("saved SkyCofl methods", e);
		}
	}

	private void setTasks(List<Task> t) {
		Map<String, Double> prices = new HashMap<>();
		for (Task x : t) for (Drop d : x.drops()) if (d.priceEach() > 0) prices.merge(d.tag(), d.priceEach(), Math::min);
		dropPrices = prices;
		tasks = t;
	}

	/** Craft and forge outputs: what they sell for and how often. */
	public void loadMarkets() throws IOException, InterruptedException {
		Map<String, Market> m = new HashMap<>();
		for (JsonElement e : call("/craft/profit", null).getAsJsonArray()) market(m, e.getAsJsonObject());
		for (JsonElement e : call("/flip/forge", null).getAsJsonArray()) if (e.getAsJsonObject().has("craftData")) market(m, e.getAsJsonObject().getAsJsonObject("craftData"));
		markets = m;
	}

	/** The last two days' sales of one plain item, unless we know them already. */
	public void loadMarket(String id) throws IOException, InterruptedException {
		Long at = singleAt.get(id);
		if (markets.containsKey(id) || !id.matches("[A-Z0-9_]+") || at != null && System.currentTimeMillis() - at < 2 * 60 * MIN) return;
		try {
			JsonObject o = call("/item/price/" + id, null).getAsJsonObject();
			if (num(o, "median") > 0) single.put(id, new Market(num(o, "median"), num(o, "min"), num(o, "volume")));
		} catch (Http.StatusException e) {
			if (e.status == 429) throw e;
		}
		singleAt.put(id, System.currentTimeMillis());
	}

	private static void market(Map<String, Market> into, JsonObject o) {
		String id = str(o, "itemId");
		double median = num(o, "median");
		if (id != null && median > 0) into.put(id, new Market(median, num(o, "sellPrice"), num(o, "volume")));
	}

	public void loadSpreads() throws IOException, InterruptedException {
		Map<String, Spread> m = new HashMap<>();
		for (JsonElement e : call("/flip/bazaar/spread", null).getAsJsonArray()) {
			JsonObject o = e.getAsJsonObject();
			if (!o.has("flip") || !o.get("flip").isJsonObject()) continue;
			JsonObject f = o.getAsJsonObject("flip");
			String tag = str(f, "itemTag");
			if (tag != null) m.put(tag, new Spread(o.has("isManipulated") && o.get("isManipulated").getAsBoolean(), num(f, "estimatedBuyFillSeconds"), num(f, "estimatedSellFillSeconds")));
		}
		spreads = m;
	}

	/** Loads a method's gear levels (once per game session). */
	public void loadSetups(String slug) throws IOException, InterruptedException {
		if (setups.containsKey(slug)) return;
		try {
			setups.put(slug, parseSetups(call("/tasks/" + slug + "/setups", null).getAsJsonObject()));
		} catch (Http.StatusException e) {
			if (e.status != 404) throw e;
			setups.put(slug, List.of());
		}
	}

	/** Prices up to 50 auctions in one request, by auction id. Ones whose item can't be read are left out. */
	public Map<String, Estimate> estimate(List<AuctionIndex.Listing> listings) throws IOException, InterruptedException {
		List<String> ids = new ArrayList<>();
		List<byte[]> items = new ArrayList<>();
		for (AuctionIndex.Listing l : listings) {
			byte[] item = element(l.nbt());
			if (item == null || ids.size() >= 50) continue;
			ids.add(l.uuid());
			items.add(item);
		}
		Map<String, Estimate> out = new HashMap<>();
		if (ids.isEmpty()) return out;
		JsonObject body = new JsonObject();
		body.addProperty("chestName", "");
		body.addProperty("fullInventoryNbt", Base64.getEncoder().encodeToString(inventory(items)));
		JsonArray res = call("/price/nbt", body.toString()).getAsJsonArray();
		if (res.size() != ids.size()) throw new IOException("SkyCofl priced " + res.size() + " of " + ids.size() + " items");
		long now = System.currentTimeMillis();
		for (int i = 0; i < ids.size(); i++) {
			JsonElement e = res.get(i);
			JsonObject o = e.isJsonObject() ? e.getAsJsonObject() : new JsonObject();
			out.put(ids.get(i), new Estimate(num(o, "median"), num(o, "lbin"), num(o, "volume"), now));
		}
		return out;
	}

	// ------------------------------------------------------------------ item data

	/** The start of an auction's item data: a compound with the list "i" of one item. */
	private static final byte[] LIST = {9, 0, 1, 'i', 10};

	/** The single item inside an auction's gzipped item data, or null. */
	static byte[] element(byte[] gz) {
		if (gz == null) return null;
		try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(gz))) {
			byte[] raw = in.readAllBytes();
			int k = 3; // root compound: 0A, then an empty name
			if (raw.length < k + 10 || raw[0] != 10 || raw[1] != 0 || raw[2] != 0 || !Arrays.equals(raw, k, k + 5, LIST, 0, 5)) return null;
			if (raw[k + 5] != 0 || raw[k + 6] != 0 || raw[k + 7] != 0 || raw[k + 8] != 1 || raw[raw.length - 1] != 0) return null;
			return Arrays.copyOfRange(raw, k + 9, raw.length - 1);
		} catch (IOException e) {
			return null;
		}
	}

	static byte[] inventory(List<byte[]> items) throws IOException {
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		try (DataOutputStream out = new DataOutputStream(new GZIPOutputStream(bytes))) {
			out.write(new byte[]{10, 0, 0});
			out.write(LIST);
			out.writeInt(items.size());
			for (byte[] b : items) out.write(b);
			out.write(0);
		}
		return bytes.toByteArray();
	}

	// ------------------------------------------------------------------ parsing

	static List<Task> parseTasks(JsonElement root) {
		List<Task> out = new ArrayList<>();
		for (JsonElement e : root.getAsJsonArray()) {
			try {
				JsonObject o = e.getAsJsonObject();
				List<String> steps = new ArrayList<>();
				for (JsonElement s : list(o, "steps")) {
					String text = clean(s.isJsonObject() ? str(s.getAsJsonObject(), "text") : s.getAsString());
					if (text != null && !text.contains("/cofl")) steps.add(text); // about their own mod
				}
				List<Drop> drops = new ArrayList<>();
				for (JsonElement d : list(o, "drops")) {
					JsonObject x = d.getAsJsonObject();
					String tag = str(x, "itemTag");
					if (tag != null) drops.add(new Drop(tag, clean(str(x, "itemName")), num(x, "ratePerHour"), num(x, "priceEach"), num(x, "contributionPerHour")));
				}
				drops.sort((a, b) -> Double.compare(b.coinsPerHour(), a.coinsPerHour()));
				List<Requirement> reqs = new ArrayList<>();
				for (JsonElement r : list(o, "requirements")) {
					JsonObject x = r.getAsJsonObject();
					if (str(x, "label") != null) reqs.add(new Requirement(clean(str(x, "label")), str(x, "kind"), str(x, "key"), num(x, "target")));
				}
				String slug = str(o, "slug"), name = clean(str(o, "name"));
				if (slug == null || !slug.matches("[a-z0-9-]+") || name == null) continue;
				String where = str(o, "where"), island = str(o, "island");
				if (where == null || where.isBlank()) where = island;
				else if (island != null && !where.contains(island)) where += ", " + island;
				String note = str(o, "availabilityNote"), event = str(o, "requiredEvent");
				if ((note == null || note.isBlank()) && event != null) note = "Only during " + event;
				boolean available = !o.has("available") || o.get("available").isJsonNull() || o.get("available").getAsBoolean();
				out.add(new Task(slug, name, or(str(o, "category"), "Other"), clean(str(o, "description")), or(str(o, "type"), "active"), num(o, "coinsPerHour"),
						"formula".equals(str(o, "source")), num(o, "communityTrackedHours"), (int) num(o, "contributors"), or(clean(where), "?"), str(o, "warp"),
						steps, drops, reqs, available, clean(note)));
			} catch (RuntimeException ex) {
				Errors.once("SkyCofl method", ex); // skip the odd one
			}
		}
		return out;
	}

	static List<Setup> parseSetups(JsonObject o) {
		List<JsonObject> all = new ArrayList<>();
		if (o.has("baseline") && o.get("baseline").isJsonObject()) all.add(o.getAsJsonObject("baseline"));
		for (JsonElement e : list(o, "setups")) all.add(e.getAsJsonObject());
		Map<String, Setup> out = new LinkedHashMap<>();
		for (JsonObject s : all) {
			List<SetupItem> items = new ArrayList<>();
			for (JsonElement e : list(s, "items")) {
				JsonObject i = e.getAsJsonObject();
				if (str(i, "slot") != null && str(i, "itemTag") != null) items.add(new SetupItem(str(i, "slot"), str(i, "itemTag"), clean(str(i, "itemName")), clean(str(i, "reason"))));
			}
			if (items.isEmpty()) continue; // the endgame level is premium only
			double coins = s.has("coinsPerHour") && !s.get("coinsPerHour").isJsonNull() ? num(s, "coinsPerHour") : Double.NaN;
			List<String> sources = new ArrayList<>();
			for (JsonElement e : list(s, "sources")) if (e.isJsonPrimitive()) sources.add(e.getAsString());
			String tier = or(str(s, "tier"), "mid");
			out.putIfAbsent(tier, new Setup(or(clean(str(s, "name")), tier), tier, coins, str(s, "confidence"), items, sources));
		}
		return new ArrayList<>(out.values());
	}

	private static String or(String a, String b) {
		return a == null || a.isBlank() ? b : a;
	}

	private static String clean(String s) {
		return s == null ? null : Fmt.stripColor(s).trim();
	}

	private static JsonArray list(JsonObject o, String key) {
		JsonElement e = o.get(key);
		return e != null && e.isJsonArray() ? e.getAsJsonArray() : new JsonArray();
	}

	private static String str(JsonObject o, String key) {
		JsonElement e = o.get(key);
		return e == null || !e.isJsonPrimitive() ? null : e.getAsString();
	}

	private static double num(JsonObject o, String key) {
		JsonElement e = o.get(key);
		return e == null || !e.isJsonPrimitive() ? 0 : e.getAsDouble();
	}
}
