package dev.sbflipper.core;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Live index of active BIN auctions.
 *
 * Keeping it fresh without downloading ~60 pages every minute:
 *  - full scan of every page every N minutes (self-heals cancelled auctions),
 *  - every poll: the newest pages for new listings (the endpoint is sorted by last update),
 *  - every poll: /auctions_ended (last 60s) to drop sold auctions and record real BIN sale prices,
 *  - listings past their end time are dropped.
 *
 * Pricing with upgrades: each listing's upgrades get a value (see {@link UpgradeValuator}). Its
 * "implied base" = price - upgrade value is what the clean item cost in that listing. The lowest implied
 * base among the other listings of the same clean key is the market's clean price; a listing's estimated
 * value is that clean price plus its own upgrades.
 */
public final class AuctionIndex {
	private static final int MAX_SALES_PER_KEY = 30;
	private static final int PARALLEL_PAGES = 4;

	public record Listing(String uuid, String key, String id, String name, String tier,
						  double price, long start, long end, int count, List<Upgrade> upgrades, byte[] nbt) {
		/** nbt: the item's gzipped data, only kept for listings worth checking with SkyCofl. */
		public Listing(String uuid, String key, String id, String name, String tier, double price, long start, long end, int count, List<Upgrade> upgrades) {
			this(uuid, key, id, name, tier, price, start, end, count, upgrades, null);
		}
	}

	/** Listings under this price never get a SkyCofl check, so their item data isn't kept in memory. */
	private static final double KEEP_NBT = 20_000;

	/**
	 * Per clean key.
	 * @param cheapest     lowest raw price listing (what you'd pay for the cheapest copy)
	 * @param baseListing  listing with the lowest implied clean price
	 * @param baseLow      its implied clean price
	 * @param baseSecond   next lowest implied clean price (NaN if only one listing)
	 */
	/**
	 * Per clean key: the cheapest listing, the lowest and second-lowest clean (implied) prices, the count,
	 * and the lowest clean prices with their listing uuids (up to 6, cheapest first) for agreement checks.
	 */
	public record KeyStats(String key, Listing cheapest, Listing baseListing, double baseLow, double baseSecond, int count,
						   double[] lowImplied, String[] lowUuids) {
		public KeyStats(String key, Listing cheapest, Listing baseListing, double baseLow, double baseSecond, int count) {
			this(key, cheapest, baseListing, baseLow, baseSecond, count, new double[]{baseLow, baseSecond},
					new String[]{baseListing == null ? "" : baseListing.uuid(), ""});
		}

		/** The lowest clean prices of listings other than {@code uuid}, cheapest first. */
		public double[] othersImplied(String uuid) {
			double[] out = new double[lowImplied.length];
			int n = 0;
			for (int i = 0; i < lowImplied.length; i++) {
				if (uuid != null && uuid.equals(lowUuids[i])) continue;
				if (!Double.isNaN(lowImplied[i])) out[n++] = lowImplied[i];
			}
			return java.util.Arrays.copyOf(out, n);
		}
	}

	/** A BIN sale seen in auctions_ended: its clean key and implied clean price (NaN if mostly upgrades). */
	public record Sold(String key, double cleanPrice) {}

	private volatile Map<String, Listing> listings = new ConcurrentHashMap<>();
	private volatile Map<String, KeyStats> stats = Collections.emptyMap();
	private volatile Map<String, Double> upgradeValues = Collections.emptyMap();
	private volatile Map<String, Double> rawUpgradeValues = new HashMap<>();
	private final Map<String, Deque<Double>> sales = new ConcurrentHashMap<>();
	private final Set<String> alerted = ConcurrentHashMap.newKeySet();
	/** Sold/ended auction ids -> when we saw them end. The active list is cached for ~1 min, so sold
	 *  auctions can still show up there; without this they'd be re-added and show fake "lowest" prices. */
	private final Map<String, Long> ended = new ConcurrentHashMap<>();
	private final Map<String, Cofl.Estimate> estimates = new ConcurrentHashMap<>();
	private volatile long newestStartSeen;
	private volatile long lastFullScan;
	private volatile boolean ready;

	public boolean ready() { return ready; }
	public int size() { return listings.size(); }
	public long lastFullScan() { return lastFullScan; }
	public Map<String, KeyStats> stats() { return stats; }
	public Collection<Listing> listings() { return listings.values(); }

	/** Counted (capped) upgrade value of a listing, as used for flips. */
	public double upgradeValue(Listing l) {
		Double v = upgradeValues.get(l.uuid());
		return v == null ? 0 : v;
	}

	/** What SkyCofl says this listing's exact item sells for, or null if it wasn't asked yet. */
	public Cofl.Estimate estimate(String uuid) {
		return estimates.get(uuid);
	}

	public void addEstimates(Map<String, Cofl.Estimate> m) {
		estimates.putAll(m);
	}

	/** Upgrade value before the cap (what the parts are worth to a buyer on paper). */
	public double rawUpgradeValue(Listing l) {
		Double v = rawUpgradeValues.get(l.uuid());
		return v == null ? 0 : v;
	}

	/**
	 * Upgrades can add at most this many times the cheapest listing of the same item. Stops piles of
	 * upgrades on a cheap item (Rosetta's Boots with a recomb and a Dragon Horn) from looking like 14M.
	 */
	public volatile double upgradeCap = 0.5;

	/** Upgrades can explain at most this share of a price; beyond it the clean part is a guess. */
	static final double MAX_UPGRADE_SHARE = 0.5;

	/**
	 * What the clean item cost in a listing or sale: price minus its upgrades. Depends only on that listing.
	 * (It used to be capped by the key's cheapest listing, so one underpriced copy made every upgraded
	 * listing look like an expensive clean item.)
	 */
	static double impliedClean(double price, double rawUpgrades) {
		return Math.max(0, price - Math.min(Math.max(0, rawUpgrades), MAX_UPGRADE_SHARE * price));
	}

	/** Clean price of a sale, NaN when most of it paid for upgrades (a 148M maxed Storm's says nothing about a clean one). */
	static double saleClean(double price, double rawUpgrades) {
		return rawUpgrades > MAX_UPGRADE_SHARE * price ? Double.NaN : impliedClean(price, rawUpgrades);
	}

	// ------------------------------------------------------------------ fetching

	/** Downloads every page and replaces the index. Call {@link #recomputeStats} afterwards. */
	public int fullScan() throws Exception {
		JsonObject first = Http.getJson(Http.hypixelBase + "/v2/skyblock/auctions?page=0");
		int pages = first.get("totalPages").getAsInt();
		Map<String, Listing> fresh = new ConcurrentHashMap<>();
		AtomicLong newest = new AtomicLong();
		ingest(first, fresh, newest, 0, null, ended.keySet());

		Semaphore permits = new Semaphore(PARALLEL_PAGES);
		Set<Integer> failed = ConcurrentHashMap.newKeySet();
		List<CompletableFuture<Void>> futures = new ArrayList<>();
		for (int i = 1; i < pages; i++) {
			int p = i;
			permits.acquire();
			futures.add(Http.getJsonAsync(Http.hypixelBase + "/v2/skyblock/auctions?page=" + p)
					.thenAccept(page -> ingest(page, fresh, newest, 0, null, ended.keySet()))
					.exceptionally(t -> { failed.add(p); return null; })
					.whenComplete((v, t) -> permits.release()));
		}
		CompletableFuture.allOf(futures.toArray(CompletableFuture<?>[]::new)).get(5, TimeUnit.MINUTES);
		for (int p : List.copyOf(failed)) { // one more try each: a missing page hides ~1000 listings
			try {
				ingest(Http.getJson(Http.hypixelBase + "/v2/skyblock/auctions?page=" + p), fresh, newest, 0, null, ended.keySet());
				failed.remove(p);
			} catch (java.io.IOException | RuntimeException e) {
				Errors.once("auction page", e);
			}
		}
		if (pages > 1 && failed.size() > pages / 5) {
			throw new IllegalStateException(failed.size() + "/" + pages + " auction pages failed");
		}
		if (!failed.isEmpty()) { // keep what we knew, so prices don't jump because a page is missing
			listings.forEach((id, l) -> { if (!ended.containsKey(id)) fresh.putIfAbsent(id, l); });
		}
		listings = fresh;
		newestStartSeen = Math.max(newestStartSeen, newest.get());
		lastFullScan = System.currentTimeMillis();
		alerted.retainAll(fresh.keySet());
		estimates.keySet().retainAll(fresh.keySet());
		ready = true;
		return fresh.size();
	}

	/**
	 * Checks the newest pages for BIN listings that appeared since the last check.
	 * Stops at the first page that has nothing new (max 3 pages).
	 */
	public List<Listing> pollNew() throws Exception {
		List<Listing> added = new ArrayList<>();
		long since = newestStartSeen;
		AtomicLong newest = new AtomicLong(since);
		for (int p = 0; p < 3; p++) {
			JsonObject page = Http.getJson(Http.hypixelBase + "/v2/skyblock/auctions?page=" + p);
			int fresh = ingest(page, listings, newest, since, added, ended.keySet());
			if (fresh == 0) break;
			if (p + 1 >= page.get("totalPages").getAsInt()) break;
		}
		newestStartSeen = newest.get();
		return added;
	}

	/**
	 * Removes auctions that ended in the last minute, records BIN sales as implied clean prices, returns sold keys.
	 * Hypixel replaces this list every 60s with no overlap: call it more often than that (so no batch is
	 * missed); sales already seen are skipped.
	 */
	public List<Sold> pollEnded(UpgradeValuator valuator) throws Exception {
		JsonObject root = Http.getJson(Http.hypixelBase + "/v2/skyblock/auctions_ended");
		long now = System.currentTimeMillis();
		ended.values().removeIf(t -> now - t > 10 * 60_000L);
		List<Sold> sold = new ArrayList<>();
		for (JsonElement el : root.getAsJsonArray("auctions")) {
			JsonObject a = el.getAsJsonObject();
			String id = normalize(str(a, "auction_id"));
			if (id != null && ended.putIfAbsent(id, now) != null) continue;
			Listing l = id == null ? null : listings.remove(id);
			if (!a.has("bin") || !a.get("bin").getAsBoolean() || !a.has("price")) continue;
			String key;
			double upgrades;
			try {
				if (l != null) {
					key = l.key();
					upgrades = valuator.value(l.id(), l.upgrades());
				} else {
					ItemNbt.ItemInfo info = ItemNbt.describe(itemBytes(a), null);
					if (info == null) continue;
					key = info.key();
					upgrades = valuator.value(info.id(), info.upgrades());
				}
			} catch (RuntimeException e) {
				Errors.once("value sold auction", e);
				continue;
			}
			double clean = saleClean(a.get("price").getAsDouble(), upgrades);
			recordSale(key, clean);
			sold.add(new Sold(key, clean));
		}
		return sold;
	}

	public void expire(long nowMs) {
		listings.values().removeIf(l -> l.end() > 0 && l.end() < nowMs);
	}

	/** Parses one page into {@code into}. Counts auctions whose start is after {@code since}. */
	private static int ingest(JsonObject page, Map<String, Listing> into, AtomicLong newest, long since,
							  List<Listing> added, Set<String> skip) {
		int fresh = 0;
		for (JsonElement el : page.getAsJsonArray("auctions")) {
			JsonObject a = el.getAsJsonObject();
			long start = a.has("start") ? a.get("start").getAsLong() : 0;
			if (start > since) fresh++;
			if (!a.has("bin") || !a.get("bin").getAsBoolean()) continue;
			if (a.has("claimed") && a.get("claimed").getAsBoolean()) continue;
			String uuid = normalize(str(a, "uuid"));
			if (uuid == null || skip.contains(uuid) || (added != null && into.containsKey(uuid))) continue;
			String name = Fmt.stripColor(str(a, "item_name"));
			String bytes = itemBytes(a);
			ItemNbt.ItemInfo info = ItemNbt.describe(bytes, name);
			if (info == null) continue;
			double price = a.get("starting_bid").getAsDouble();
			Listing l = new Listing(uuid, info.key(), info.id(), name, str(a, "tier"),
					price, start,
					a.has("end") ? a.get("end").getAsLong() : 0, info.count(), List.copyOf(info.upgrades()),
					price >= KEEP_NBT ? decode(bytes) : null);
			into.put(uuid, l);
			newest.accumulateAndGet(start, Math::max);
			if (added != null && start > since) added.add(l);
		}
		return fresh;
	}

	private static byte[] decode(String base64) {
		try {
			return java.util.Base64.getMimeDecoder().decode(base64);
		} catch (IllegalArgumentException e) {
			return null;
		}
	}

	/** item_bytes is a plain string in v2; older responses wrapped it as {type, data}. */
	private static String itemBytes(JsonObject a) {
		JsonElement e = a.get("item_bytes");
		if (e == null || e.isJsonNull()) return "";
		if (e.isJsonPrimitive()) return e.getAsString();
		if (e.isJsonObject() && e.getAsJsonObject().has("data")) return e.getAsJsonObject().get("data").getAsString();
		return "";
	}

	// ------------------------------------------------------------------ stats

	/** Values every listing's upgrades and rebuilds the per-key stats. */
	public void recomputeStats(UpgradeValuator valuator) {
		Map<String, Double> values = new HashMap<>(listings.size() * 2);
		Map<String, Double> raws = new HashMap<>(listings.size() * 2);
		Map<String, Double> cheapestPrice = new HashMap<>();
		for (Listing l : listings.values()) {
			if (l.key() != null) cheapestPrice.merge(l.key(), l.price(), Math::min);
		}
		double cap = Math.max(0, upgradeCap);
		Map<String, Listing> cheapest = new HashMap<>();
		Map<String, Listing> baseListing = new HashMap<>();
		Map<String, Double> baseLow = new HashMap<>();
		Map<String, Double> baseSecond = new HashMap<>();
		Map<String, Integer> counts = new HashMap<>();
		Map<String, java.util.PriorityQueue<Object[]>> lows = new HashMap<>(); // max-heap of the 6 lowest (implied, uuid)
		for (Listing l : listings.values()) {
			if (l.key() == null) continue;
			double raw;
			try {
				raw = valuator == null ? 0 : valuator.value(l.id(), l.upgrades());
			} catch (RuntimeException e) {
				Errors.once("value upgrades of " + l.id(), e);
				raw = 0; // price it as a clean item rather than drop the whole scan
			}
			double up = Math.min(raw, cap * cheapestPrice.getOrDefault(l.key(), 0.0));
			if (raw > 0) raws.put(l.uuid(), raw);
			if (up > 0) values.put(l.uuid(), up);
			double implied = impliedClean(l.price(), raw);
			String k = l.key();
			counts.merge(k, 1, Integer::sum);
			java.util.PriorityQueue<Object[]> q = lows.computeIfAbsent(k, x -> new java.util.PriorityQueue<>((a, b) -> Double.compare((double) b[0], (double) a[0])));
			q.add(new Object[]{implied, l.uuid()});
			if (q.size() > 6) q.poll();
			Listing c = cheapest.get(k);
			if (c == null || l.price() < c.price()) cheapest.put(k, l);
			Double low = baseLow.get(k);
			if (low == null) {
				baseLow.put(k, implied);
				baseListing.put(k, l);
			} else if (implied < low) {
				baseSecond.put(k, low);
				baseLow.put(k, implied);
				baseListing.put(k, l);
			} else {
				baseSecond.merge(k, implied, Math::min);
			}
		}
		Map<String, KeyStats> out = new HashMap<>(cheapest.size() * 2);
		cheapest.forEach((k, c) -> {
			List<Object[]> lo = new ArrayList<>(lows.get(k));
			lo.sort((a, b) -> Double.compare((double) a[0], (double) b[0]));
			double[] imp = new double[lo.size()];
			String[] ids = new String[lo.size()];
			for (int i = 0; i < lo.size(); i++) {
				imp[i] = (double) lo.get(i)[0];
				ids[i] = (String) lo.get(i)[1];
			}
			out.put(k, new KeyStats(k, c, baseListing.get(k), baseLow.get(k), baseSecond.getOrDefault(k, Double.NaN), counts.get(k), imp, ids));
		});
		upgradeValues = values;
		rawUpgradeValues = raws;
		stats = out;
	}

	private void recordSale(String key, double impliedBase) {
		if (key == null || Double.isNaN(impliedBase)) return;
		Deque<Double> d = sales.computeIfAbsent(key, k -> new ArrayDeque<>());
		synchronized (d) {
			d.addLast(impliedBase);
			while (d.size() > MAX_SALES_PER_KEY) d.removeFirst();
		}
	}

	/** Median clean price of recent BIN sales for a key (since the game started), NaN with fewer than 3. */
	public double recentMedian(String key) {
		if (key == null) return Double.NaN;
		Deque<Double> d = sales.get(key);
		if (d == null) return Double.NaN;
		double[] arr;
		synchronized (d) {
			if (d.size() < 3) return Double.NaN;
			arr = d.stream().mapToDouble(Double::doubleValue).toArray();
		}
		Arrays.sort(arr);
		return arr.length % 2 == 1 ? arr[arr.length / 2] : (arr[arr.length / 2 - 1] + arr[arr.length / 2]) / 2;
	}

	public int salesCount(String key) {
		if (key == null) return 0;
		Deque<Double> d = sales.get(key);
		return d == null ? 0 : d.size();
	}

	/** True the first time it's called for a uuid (so each listing is alerted once). */
	public boolean markAlerted(String uuid) {
		return alerted.add(uuid);
	}

	static String normalize(String uuid) {
		return uuid == null ? null : uuid.replace("-", "").toLowerCase(Locale.ROOT);
	}

	private static String str(JsonObject o, String k) {
		JsonElement e = o.get(k);
		return e == null || e.isJsonNull() ? null : e.getAsString();
	}
}
