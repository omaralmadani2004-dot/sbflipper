package dev.sbflipper.core;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Tracks the profit you actually make, from Hypixel's own trade messages in chat:
 *  - buys (AH "You purchased", bazaar instant buys and claimed buy orders) become "lots" you hold,
 *  - sells (AH "You collected", bazaar instant sells and claimed sell offers) are matched to your
 *    oldest lots of the same item (first in, first out), and the difference is realised profit.
 *
 * Coins are taken from the messages as received. AH listing fees aren't in any message, so they're
 * estimated (1/2/2.5% of the sale). Sales of items bought before tracking started have no cost and
 * don't count as profit (they're shown separately as "untracked sales").
 */
public final class ProfitTracker {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final int MAX_HISTORY = 200;
	private static final long INTENT_TTL_MS = 30 * 60_000L;

	// Formats confirmed against SkyHanni / bazaar-utils parsers; colour codes are stripped first.
	static final Pattern AH_BUY = Pattern.compile("^You purchased (?<item>.+?) for (?<coins>[\\d,.]+) coins!$");
	static final Pattern AH_SOLD = Pattern.compile("^You collected (?<coins>[\\d,.]+) coins from selling (?<item>.+?)(?: to .+?)? in an auction!$");
	static final Pattern BZ_INSTA_BUY = Pattern.compile("^\\[Bazaar] Bought (?<amount>[\\d,]+)x (?<item>.+?) for (?<coins>[\\d,.]+) coins!$");
	static final Pattern BZ_INSTA_SELL = Pattern.compile("^\\[Bazaar] Sold (?<amount>[\\d,]+)x (?<item>.+?) for (?<coins>[\\d,.]+) coins!$");
	static final Pattern BZ_ORDER_CLAIM = Pattern.compile("^\\[Bazaar] Claimed (?<amount>[\\d,]+)x (?<item>.+?) worth (?<coins>[\\d,.]+) coins bought for [\\d,.]+ each!$");
	static final Pattern BZ_OFFER_CLAIM = Pattern.compile("^\\[Bazaar] Claimed (?<coins>[\\d,.]+) coins from selling (?:(?<amount>[\\d,]+)x )?(?<item>.+?) at (?<each>[\\d,.]+) each!$");

	/** Items you've bought and not yet sold. */
	public static final class Lot {
		public String item;
		public double qty;
		public double unitCost;
		public long time;
		public String market;
		public boolean viaFlipper;
	}

	/** A finished flip: something bought, then sold. */
	public static final class Flip {
		public String item;
		public double qty;
		public double cost;
		public double proceeds;
		public double fees;
		public double profit;
		public long boughtAt;
		public long soldAt;
		public String buyMarket;
		public String sellMarket;
		public boolean viaFlipper;
	}

	/** What was just parsed from a message (for pop-ups). */
	public record Event(String kind, String item, double qty, double coins, Flip completed) {}

	public record Summary(double sessionProfit, double perHour, long sessionActiveMs, int sessionFlips, double sessionViaFlipper,
						  double today, double allTime, int allTimeFlips, double allTimeViaFlipper,
						  int openLots, double openCost, double untrackedSales) {}

	private static final class State {
		Map<String, List<Lot>> lots = new LinkedHashMap<>();
		List<Flip> history = new ArrayList<>();
		Map<String, Double> daily = new TreeMap<>();
		double allTimeProfit;
		int allTimeFlips;
		double allTimeViaFlipper;
		double untrackedSales;
	}

	private record Intent(String item, double price, long time) {}

	private State state = new State();
	private final List<Intent> intents = new ArrayList<>();
	private double sessionProfit, sessionViaFlipper;
	private int sessionFlips;
	private long sessionActiveMs;
	private boolean dirty;

	// ------------------------------------------------------------------ input

	/** Remember that the flipper pointed you at this item (a snipe pop-up or a clicked row). */
	public synchronized void noteIntent(String item, double price, long now) {
		if (item == null) return;
		intents.removeIf(i -> now - i.time > INTENT_TTL_MS);
		intents.add(new Intent(norm(item), price, now));
	}

	/** Counts time spent playing (only while the flipper is active) for coins per hour. */
	public synchronized void tickActive(long deltaMs) {
		sessionActiveMs += deltaMs;
	}

	/** Feed every chat (game) message. Returns what was recognised, or null. */
	public synchronized Event onChat(String raw, long now) {
		String msg = Fmt.stripColor(raw).trim();
		if (!msg.startsWith("You ") && !msg.startsWith("[Bazaar]")) return null;
		Matcher m;
		if ((m = AH_BUY.matcher(msg)).matches()) return buy(m.group("item"), 1, num(m.group("coins")), "AH", now);
		if ((m = AH_SOLD.matcher(msg)).matches()) return sell(m.group("item"), 1, num(m.group("coins")), "AH", now);
		if ((m = BZ_INSTA_BUY.matcher(msg)).matches()) return buy(m.group("item"), num(m.group("amount")), num(m.group("coins")), "BZ", now);
		if ((m = BZ_ORDER_CLAIM.matcher(msg)).matches()) return buy(m.group("item"), num(m.group("amount")), num(m.group("coins")), "BZ", now);
		if ((m = BZ_INSTA_SELL.matcher(msg)).matches()) return sell(m.group("item"), num(m.group("amount")), num(m.group("coins")), "BZ", now);
		if ((m = BZ_OFFER_CLAIM.matcher(msg)).matches()) {
			double coins = num(m.group("coins"));
			double qty = m.group("amount") != null ? num(m.group("amount")) : Math.max(1, Math.round(coins / Math.max(0.1, num(m.group("each")))));
			return sell(m.group("item"), qty, coins, "BZ", now);
		}
		return null;
	}

	private Event buy(String item, double qty, double coins, String market, long now) {
		if (qty <= 0 || coins <= 0) return null;
		Lot lot = new Lot();
		lot.item = item.trim();
		lot.qty = qty;
		lot.unitCost = coins / qty;
		lot.time = now;
		lot.market = market;
		lot.viaFlipper = matchesIntent(lot.item, coins, qty, now);
		state.lots.computeIfAbsent(norm(lot.item), k -> new ArrayList<>()).add(lot);
		dirty = true;
		return new Event("buy", lot.item, qty, coins, null);
	}

	private Event sell(String item, double qty, double coins, String market, long now) {
		if (qty <= 0 || coins <= 0) return null;
		List<Lot> lots = state.lots.get(norm(item));
		double need = qty, cost = 0, matched = 0;
		long firstBuy = now;
		boolean via = false;
		String buyMarket = null;
		if (lots != null) {
			Iterator<Lot> it = lots.iterator();
			while (need > 1e-9 && it.hasNext()) {
				Lot l = it.next();
				double take = Math.min(need, l.qty);
				cost += take * l.unitCost;
				matched += take;
				need -= take;
				l.qty -= take;
				firstBuy = Math.min(firstBuy, l.time);
				via |= l.viaFlipper;
				if (buyMarket == null) buyMarket = l.market;
				if (l.qty <= 1e-9) it.remove();
			}
			if (lots.isEmpty()) state.lots.remove(norm(item));
		}
		dirty = true;
		double unmatchedShare = (qty - matched) / qty;
		if (unmatchedShare > 1e-9) state.untrackedSales += coins * unmatchedShare;
		if (matched <= 1e-9) return new Event("sell", item.trim(), qty, coins, null);

		double proceeds = coins * (matched / qty);
		double fees = market.equals("AH") ? estimatedListingFee(proceeds) : 0;
		Flip f = new Flip();
		f.item = item.trim();
		f.qty = matched;
		f.cost = cost;
		f.proceeds = proceeds;
		f.fees = fees;
		f.profit = proceeds - fees - cost;
		f.boughtAt = firstBuy;
		f.soldAt = now;
		f.buyMarket = buyMarket;
		f.sellMarket = market;
		f.viaFlipper = via;
		record(f, now);
		return new Event("sell", f.item, qty, coins, f);
	}

	/** BIN listing fee isn't in any message: 1% under 10M, 2% under 100M, 2.5% above (of the gross price). */
	static double estimatedListingFee(double collected) {
		double gross = collected > 990_000 ? collected / 0.99 : collected; // collected is after the 1% claim tax above 1M
		double rate = gross < 10_000_000 ? 0.01 : gross < 100_000_000 ? 0.02 : 0.025;
		return gross * rate;
	}

	private void record(Flip f, long now) {
		state.history.add(0, f);
		while (state.history.size() > MAX_HISTORY) state.history.remove(state.history.size() - 1);
		state.allTimeProfit += f.profit;
		state.allTimeFlips++;
		if (f.viaFlipper) state.allTimeViaFlipper += f.profit;
		state.daily.merge(today(now), f.profit, Double::sum);
		while (state.daily.size() > 60) state.daily.remove(state.daily.keySet().iterator().next());
		sessionProfit += f.profit;
		sessionFlips++;
		if (f.viaFlipper) sessionViaFlipper += f.profit;
	}

	private boolean matchesIntent(String item, double coins, double qty, long now) {
		String key = norm(item);
		intents.removeIf(i -> now - i.time > INTENT_TTL_MS);
		for (Intent i : intents) {
			if (!i.item.equals(key)) continue;
			if (i.price <= 0) return true;
			double unit = coins / qty;
			if (Math.abs(unit - i.price) <= Math.max(1, i.price * 0.02) || Math.abs(coins - i.price) <= Math.max(1, i.price * 0.02)) return true;
		}
		return false;
	}

	// ------------------------------------------------------------------ output

	public synchronized Summary summary(long now) {
		double hours = Math.max(sessionActiveMs, 5 * 60_000L) / 3_600_000.0; // at least 5 min so early numbers don't explode
		int lots = 0;
		double openCost = 0;
		for (List<Lot> l : state.lots.values()) {
			for (Lot x : l) {
				lots++;
				openCost += x.qty * x.unitCost;
			}
		}
		return new Summary(sessionProfit, sessionProfit / hours, sessionActiveMs, sessionFlips, sessionViaFlipper,
				state.daily.getOrDefault(today(now), 0.0), state.allTimeProfit, state.allTimeFlips, state.allTimeViaFlipper,
				lots, openCost, state.untrackedSales);
	}

	public synchronized List<Flip> recent(int n) {
		return new ArrayList<>(state.history.subList(0, Math.min(n, state.history.size())));
	}

	public synchronized List<Lot> open() {
		List<Lot> out = new ArrayList<>();
		state.lots.values().forEach(out::addAll);
		out.sort((a, b) -> Long.compare(b.time, a.time));
		return out;
	}

	/** Profit per day for the last {@code days} days, oldest first (days with no flips are 0). */
	public synchronized List<Map.Entry<String, Double>> daily(int days, long now) {
		List<Map.Entry<String, Double>> out = new ArrayList<>();
		java.time.LocalDate d = java.time.Instant.ofEpochMilli(now).atZone(java.time.ZoneId.systemDefault()).toLocalDate();
		for (int i = days - 1; i >= 0; i--) {
			String key = d.minusDays(i).toString();
			out.add(Map.entry(key, state.daily.getOrDefault(key, 0.0)));
		}
		return out;
	}

	/** Writes finished flips and daily totals as CSV (opens in Excel / Google Sheets). */
	public void exportCsv(Path file) throws java.io.IOException {
		StringBuilder sb = new StringBuilder();
		List<Flip> flips;
		Map<String, Double> days;
		synchronized (this) {
			flips = new ArrayList<>(state.history);
			days = new TreeMap<>(state.daily);
		}
		java.time.format.DateTimeFormatter fmt = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
		java.util.function.LongFunction<String> time = t -> java.time.Instant.ofEpochMilli(t).atZone(java.time.ZoneId.systemDefault()).format(fmt);
		sb.append("sold_at,item,qty,bought_on,sold_on,cost,sold_for,ah_fee_est,profit,via_flipper,bought_at\n");
		for (Flip f : flips) {
			sb.append(time.apply(f.soldAt)).append(',').append(csv(f.item)).append(',').append((long) f.qty).append(',')
					.append(f.buyMarket).append(',').append(f.sellMarket).append(',')
					.append(Math.round(f.cost)).append(',').append(Math.round(f.proceeds)).append(',').append(Math.round(f.fees)).append(',')
					.append(Math.round(f.profit)).append(',').append(f.viaFlipper).append(',').append(time.apply(f.boughtAt)).append('\n');
		}
		sb.append("\ndate,profit\n");
		days.forEach((d, v) -> sb.append(d).append(',').append(Math.round(v)).append('\n'));
		Files.createDirectories(file.getParent());
		Files.writeString(file, sb.toString());
	}

	private static String csv(String s) {
		return s.contains(",") || s.contains("\"") ? "\"" + s.replace("\"", "\"\"") + "\"" : s;
	}

	public synchronized void resetSession() {
		sessionProfit = 0;
		sessionViaFlipper = 0;
		sessionFlips = 0;
		sessionActiveMs = 0;
	}

	/** Forget an item you're holding (gave it away, used it...), so it doesn't wait for a sale forever. */
	public synchronized void dropLots(String item) {
		if (state.lots.remove(norm(item)) != null) dirty = true;
	}

	// ------------------------------------------------------------------ persistence

	public synchronized void load(Path file) {
		try {
			if (Files.exists(file)) {
				State s = GSON.fromJson(Files.readString(file), State.class);
				if (s != null) {
					if (s.lots == null) s.lots = new LinkedHashMap<>();
					if (s.history == null) s.history = new ArrayList<>();
					if (s.daily == null) s.daily = new TreeMap<>();
					state = s;
				}
			}
		} catch (Exception e) {
			System.err.println("[SBFlipper] Could not read profit history: " + e);
		}
	}

	/** Saves if anything changed since the last save. */
	public void saveIfDirty(Path file) {
		String json;
		synchronized (this) {
			if (!dirty) return;
			dirty = false;
			json = GSON.toJson(state);
		}
		try {
			Files.createDirectories(file.getParent());
			Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
			Files.writeString(tmp, json);
			Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
		} catch (Exception e) {
			System.err.println("[SBFlipper] Could not save profit history: " + e);
		}
	}

	// ------------------------------------------------------------------ helpers

	static String norm(String item) {
		return Fmt.stripColor(item).trim().toLowerCase(Locale.ROOT);
	}

	private static double num(String s) {
		return s == null ? 0 : Double.parseDouble(s.replace(",", ""));
	}

	private static String today(long now) {
		return java.time.Instant.ofEpochMilli(now).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString();
	}
}
