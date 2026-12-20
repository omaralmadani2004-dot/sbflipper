package dev.sbflipper.core;

import com.google.gson.Gson;

import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Local price history, built while you play: 2-hour averages for the last 7 days of bazaar prices
 * (lowest sell offer, highest buy order) and AH clean prices, plus every BIN sale seen, for
 * "sells N per day". Saved gzipped to config/sbflipper/history.json.gz.
 */
public final class PriceHistory {
	static final int BUCKET_HOURS = 2;
	static final int SLOTS = 7 * 24 / BUCKET_HOURS; // 84 buckets = 7 days
	private static final long DAY_MS = 86_400_000L;
	private static final int MAX_SALES_PER_KEY = 400;

	/** One price series: a ring of 2-hour averages plus the bucket being filled. */
	static final class Series {
		int[] bucketOf = filled(new int[SLOTS]);
		float[] vals = new float[SLOTS];
		int curBucket = -1;
		double curSum;
		int curCount;
		long lastUpdate;

		private static int[] filled(int[] a) {
			Arrays.fill(a, Integer.MIN_VALUE);
			return a;
		}

		void add(double v, long now) {
			if (!(v > 0) || Double.isInfinite(v)) return;
			int b = bucket(now);
			if (b != curBucket) {
				commit();
				curBucket = b;
				curSum = 0;
				curCount = 0;
			}
			curSum += v;
			curCount++;
			lastUpdate = now;
		}

		private void commit() {
			if (curBucket >= 0 && curCount > 0) {
				int i = Math.floorMod(curBucket, SLOTS);
				bucketOf[i] = curBucket;
				vals[i] = (float) (curSum / curCount);
			}
		}

		/** Average of bucket averages over the last {@code hours} (NaN if none). */
		double avg(long now, int hours) {
			int b = bucket(now);
			int n = Math.max(1, hours / BUCKET_HOURS);
			double sum = 0;
			int cnt = 0;
			for (int x = b; x > b - n; x--) {
				if (x == curBucket && curCount > 0) {
					sum += curSum / curCount;
					cnt++;
					continue;
				}
				int i = Math.floorMod(x, SLOTS);
				if (bucketOf[i] == x) {
					sum += vals[i];
					cnt++;
				}
			}
			return cnt == 0 ? Double.NaN : sum / cnt;
		}

		/** Hours of data in the last 7 days. */
		int coverageHours(long now) {
			int b = bucket(now), cnt = 0;
			for (int x = b; x > b - SLOTS; x--) {
				if ((x == curBucket && curCount > 0) || bucketOf[Math.floorMod(x, SLOTS)] == x) cnt++;
			}
			return cnt * BUCKET_HOURS;
		}
	}

	private static final class State {
		Map<String, Series> bz = new HashMap<>();
		Map<String, Series> ah = new HashMap<>();
		Map<String, ArrayDeque<Long>> sales = new HashMap<>();
		/** Clean prices of BIN sales seen (time, price), so sale prices survive a restart. Renamed from
		 *  "salePrices" in 1.6.1: those counted some sales twice and upgraded items as clean ones. */
		Map<String, ArrayDeque<double[]>> cleanSales = new HashMap<>();
		ArrayDeque<Long> polls = new ArrayDeque<>();
	}

	private State state = new State();
	private boolean dirty;

	static int bucket(long now) {
		return (int) (now / (BUCKET_HOURS * 3_600_000L));
	}

	// ------------------------------------------------------------------ recording

	public synchronized void recordBazaar(Bazaar bz, long now) {
		if (bz == null) return;
		for (Bazaar.Product p : bz.products.values()) {
			if (!p.hasBoth()) continue;
			state.bz.computeIfAbsent("S:" + p.id(), k -> new Series()).add(p.topSellOffer(), now);
			state.bz.computeIfAbsent("B:" + p.id(), k -> new Series()).add(p.topBuyOrder(), now);
		}
		dirty = true;
	}

	public synchronized void recordAuctions(Map<String, AuctionIndex.KeyStats> stats, int minListings, long now) {
		for (AuctionIndex.KeyStats s : stats.values()) {
			if (s.count() < minListings) continue;
			state.ah.computeIfAbsent(s.key(), k -> new Series()).add(Math.min(s.baseLow(), s.cheapest().price()), now);
		}
		dirty = true;
	}

	/** One AH poll happened (used to know how many hours of sales we've actually watched). */
	public synchronized void recordPoll(long now) {
		state.polls.addLast(now);
		while (!state.polls.isEmpty() && now - state.polls.peekFirst() > DAY_MS) state.polls.removeFirst();
	}

	public synchronized void recordSale(String key, long now) {
		Deque<Long> d = state.sales.computeIfAbsent(key, k -> new ArrayDeque<>());
		d.addLast(now);
		while (d.size() > MAX_SALES_PER_KEY || (!d.isEmpty() && now - d.peekFirst() > 7 * DAY_MS)) d.removeFirst();
		dirty = true;
	}

	/** A BIN sale's clean price (sale price minus counted upgrades). */
	public synchronized void recordSalePrice(String key, double price, long now) {
		if (key == null || !(price > 0)) return;
		Deque<double[]> d = state.cleanSales.computeIfAbsent(key, k -> new ArrayDeque<>());
		d.addLast(new double[]{now, price});
		while (d.size() > 40 || (!d.isEmpty() && now - d.peekFirst()[0] > 7 * DAY_MS)) d.removeFirst();
		dirty = true;
	}

	/** Median clean sale price over the last 7 days, NaN with fewer than 3 sales seen. */
	public synchronized double saleMedian(String key, long now) {
		Deque<double[]> d = key == null ? null : state.cleanSales.get(key);
		if (d == null) return Double.NaN;
		double[] v = d.stream().filter(e -> now - e[0] <= 7 * DAY_MS).mapToDouble(e -> e[1]).sorted().toArray();
		if (v.length < 3) return Double.NaN;
		return v.length % 2 == 1 ? v[v.length / 2] : (v[v.length / 2 - 1] + v[v.length / 2]) / 2;
	}

	public synchronized int saleCount(String key, long now) {
		Deque<double[]> d = key == null ? null : state.cleanSales.get(key);
		if (d == null) return 0;
		int n = 0;
		for (double[] e : d) if (now - e[0] <= 7 * DAY_MS) n++;
		return n;
	}

	// ------------------------------------------------------------------ queries

	public synchronized double bzSellAvg(String id, int hours, long now) {
		Series s = state.bz.get("S:" + id);
		return s == null ? Double.NaN : s.avg(now, hours);
	}

	public synchronized double bzBuyAvg(String id, int hours, long now) {
		Series s = state.bz.get("B:" + id);
		return s == null ? Double.NaN : s.avg(now, hours);
	}

	public synchronized int bzCoverage(String id, long now) {
		Series s = state.bz.get("S:" + id);
		return s == null ? 0 : s.coverageHours(now);
	}

	public synchronized double ahAvg(String key, int hours, long now) {
		Series s = state.ah.get(key);
		return s == null ? Double.NaN : s.avg(now, hours);
	}

	public synchronized int ahCoverage(String key, long now) {
		Series s = state.ah.get(key);
		return s == null ? 0 : s.coverageHours(now);
	}

	/** Hours in the last day the mod was watching auctions (about 1 poll per minute). */
	public synchronized double watchedHours(long now) {
		return Math.min(24, state.polls.size() / 60.0);
	}

	/** BIN sales per day for a key, from what we've watched; NaN with under an hour of watching. */
	public synchronized double salesPerDay(String key, long now) {
		double hours = Math.min(24, state.polls.size() / 60.0);
		if (hours < 1) return Double.NaN;
		Deque<Long> d = state.sales.get(key);
		if (d == null) return 0;
		int recent = 0;
		for (Long t : d) if (now - t <= DAY_MS) recent++;
		return recent / hours * 24;
	}

	/** True when {@code price} is more than {@code pct}% above the 7-day average (needs 6h+ of data). */
	public static boolean isSpike(double price, double avg7, int coverageHours, double pct) {
		return coverageHours >= 6 && !Double.isNaN(avg7) && avg7 > 0 && price > avg7 * (1 + pct / 100.0);
	}

	// ------------------------------------------------------------------ persistence

	public synchronized void load(Path file) {
		if (!Files.exists(file)) return;
		try (Reader r = new InputStreamReader(new GZIPInputStream(Files.newInputStream(file)), StandardCharsets.UTF_8)) {
			State s = new Gson().fromJson(r, State.class);
			if (s != null) {
				if (s.bz == null) s.bz = new HashMap<>();
				if (s.ah == null) s.ah = new HashMap<>();
				if (s.sales == null) s.sales = new HashMap<>();
				if (s.cleanSales == null) s.cleanSales = new HashMap<>();
				if (s.polls == null) s.polls = new ArrayDeque<>();
				state = s;
			}
		} catch (Exception e) {
			System.err.println("[SBFlipper] Could not read price history: " + e);
		}
	}

	public void saveIfDirty(Path file) {
		String json;
		synchronized (this) {
			if (!dirty) return;
			dirty = false;
			long now = System.currentTimeMillis();
			state.ah.values().removeIf(s -> now - s.lastUpdate > 7 * DAY_MS);
			state.bz.values().removeIf(s -> now - s.lastUpdate > 7 * DAY_MS);
			state.sales.values().removeIf(d -> d.isEmpty() || now - d.peekLast() > 7 * DAY_MS);
			json = new Gson().toJson(state);
		}
		try {
			Files.createDirectories(file.getParent());
			Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
			try (Writer w = new OutputStreamWriter(new GZIPOutputStream(Files.newOutputStream(tmp)), StandardCharsets.UTF_8)) {
				w.write(json);
			}
			Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
		} catch (Exception e) {
			System.err.println("[SBFlipper] Could not save price history: " + e);
		}
	}

	/** Test hook: list keys with AH history. */
	synchronized List<String> ahKeys() {
		return new ArrayList<>(state.ah.keySet());
	}
}
