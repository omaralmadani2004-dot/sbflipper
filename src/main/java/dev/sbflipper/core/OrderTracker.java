package dev.sbflipper.core;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Your bazaar buy orders and sell offers, from Hypixel's chat messages, checked against live bazaar
 * prices so you hear about it when someone outbids or undercuts you.
 *
 * Formats follow the Bazaar Utils parser: "Buy Order Setup! 64x X for N coins." (sell offers quote the
 * coins you get after tax), "Your Buy Order for 64x X was filled!", claims, and "Cancelled!".
 */
public final class OrderTracker {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

	static final Pattern SETUP = Pattern.compile("^\\[Bazaar] (?<side>Buy Order|Sell Offer) Setup! (?<amount>[\\d,]+)x (?<item>.+?) for (?<coins>[\\d,.]+) coins[.!]?$");
	static final Pattern FLIPPED = Pattern.compile("^\\[Bazaar] Order Flipped! (?<amount>[\\d,]+)x (?<item>.+?) for (?<coins>[\\d,.]+) coins.*$");
	static final Pattern FILLED = Pattern.compile("^\\[Bazaar] Your (?<side>Buy Order|Sell Offer) for (?<amount>[\\d,]+)x (?<item>.+?) was filled!$");
	static final Pattern CLAIM_BUY = Pattern.compile("^\\[Bazaar] Claimed (?<amount>[\\d,]+)x (?<item>.+?) worth [\\d,.]+ coins bought for [\\d,.]+ each!$");
	static final Pattern CLAIM_SELL = Pattern.compile("^\\[Bazaar] Claimed [\\d,.]+ coins from selling (?:(?<amount>[\\d,]+)x )?(?<item>.+?) at [\\d,.]+ each!$");
	static final Pattern CANCEL_SELL = Pattern.compile("^\\[Bazaar] Cancelled!.*?Refunded (?<amount>[\\d,]+)x (?<item>.+?) from cancelling.*$");
	static final Pattern CANCEL_BUY = Pattern.compile("^\\[Bazaar] Cancelled!.*?Refunded (?<coins>[\\d,.]+) coins from cancelling.*$");

	public enum Status { TOP, OUTBID, FILLED, UNKNOWN }

	public static final class Order {
		public String item;
		public boolean buy;
		public double amount;
		public double unitPrice;
		public long created;
		public Status status = Status.UNKNOWN;
		public double bestPrice;   // current best competing price
		public String bazaarId;
	}

	/** An order that just got outbid / undercut, or filled. */
	public record Alert(Order order, String title, String message) {}

	private List<Order> orders = new ArrayList<>();
	private boolean dirty;

	public synchronized boolean onChat(String raw, double bazaarTax, long now) {
		String msg = Fmt.stripColor(raw).trim();
		if (!msg.startsWith("[Bazaar]")) return false;
		Matcher m;
		if ((m = SETUP.matcher(msg)).matches()) {
			boolean buy = m.group("side").startsWith("Buy");
			double amount = num(m.group("amount")), coins = num(m.group("coins"));
			double unit = coins / amount;
			if (!buy) unit /= (1 - bazaarTax); // sell offers quote what you get after tax
			add(m.group("item"), buy, amount, unit, now);
			return true;
		}
		if ((m = FLIPPED.matcher(msg)).matches()) {
			double amount = num(m.group("amount"));
			add(m.group("item"), false, amount, num(m.group("coins")) / amount / (1 - bazaarTax), now);
			return true;
		}
		if ((m = FILLED.matcher(msg)).matches()) {
			Order o = find(m.group("item"), m.group("side").startsWith("Buy"));
			if (o != null) {
				o.status = Status.FILLED;
				dirty = true;
			}
			return true;
		}
		if ((m = CLAIM_BUY.matcher(msg)).matches()) {
			reduce(m.group("item"), true, num(m.group("amount")));
			return true;
		}
		if ((m = CLAIM_SELL.matcher(msg)).matches()) {
			reduce(m.group("item"), false, m.group("amount") == null ? Double.MAX_VALUE : num(m.group("amount")));
			return true;
		}
		if ((m = CANCEL_SELL.matcher(msg)).matches()) {
			Order o = find(m.group("item"), false);
			if (o != null) remove(o);
			return true;
		}
		if ((m = CANCEL_BUY.matcher(msg)).matches()) {
			double coins = num(m.group("coins"));
			Order best = null;
			double bestDiff = Double.MAX_VALUE;
			for (Order o : orders) {
				if (!o.buy) continue;
				double diff = Math.abs(o.amount * o.unitPrice - coins);
				if (diff < bestDiff) {
					bestDiff = diff;
					best = o;
				}
			}
			if (best != null && bestDiff <= Math.max(1, coins * 0.05)) remove(best);
			return true;
		}
		return false;
	}

	private void add(String item, boolean buy, double amount, double unit, long now) {
		Order o = new Order();
		o.item = item.trim();
		o.buy = buy;
		o.amount = amount;
		o.unitPrice = unit;
		o.created = now;
		orders.add(o);
		dirty = true;
	}

	private Order find(String item, boolean buy) {
		String n = norm(item);
		for (Order o : orders) if (o.buy == buy && norm(o.item).equals(n)) return o;
		return null;
	}

	private void reduce(String item, boolean buy, double amount) {
		Order o = find(item, buy);
		if (o == null) return;
		o.amount -= amount;
		if (o.amount <= 1e-6) remove(o);
		dirty = true;
	}

	private void remove(Order o) {
		orders.remove(o);
		dirty = true;
	}

	/**
	 * Compares every open order with the live bazaar. Returns alerts for orders that just lost the top
	 * spot (outbid / undercut). {@code idForName} maps "Enchanted Diamond" -> ENCHANTED_DIAMOND.
	 */
	public synchronized List<Alert> check(Bazaar bz, Function<String, String> idForName) {
		List<Alert> out = new ArrayList<>();
		if (bz == null) return out;
		for (Order o : orders) {
			if (o.status == Status.FILLED) continue;
			if (o.bazaarId == null) o.bazaarId = idForName.apply(o.item);
			Bazaar.Product p = o.bazaarId == null ? null : bz.get(o.bazaarId);
			if (p == null) {
				o.status = Status.UNKNOWN;
				continue;
			}
			Status before = o.status;
			double best = o.buy ? p.topBuyOrder() : p.topSellOffer();
			if (Double.isNaN(best)) continue;
			o.bestPrice = best;
			boolean beaten = o.buy ? best > o.unitPrice + 0.05 : best < o.unitPrice - 0.05;
			o.status = beaten ? Status.OUTBID : Status.TOP;
			if (beaten && before != Status.OUTBID) {
				String what = o.buy ? "Outbid" : "Undercut";
				out.add(new Alert(o, what + ": " + o.item,
						"yours " + Fmt.coins(o.unitPrice) + ", best now " + Fmt.coins(best)));
			}
		}
		return out;
	}

	public synchronized List<Order> orders() {
		return new ArrayList<>(orders);
	}

	public synchronized int outbidCount() {
		int n = 0;
		for (Order o : orders) if (o.status == Status.OUTBID) n++;
		return n;
	}

	public synchronized void removeOrder(Order o) {
		if (orders.remove(o)) dirty = true;
	}

	public synchronized void clearFilled() {
		if (orders.removeIf(o -> o.status == Status.FILLED)) dirty = true;
	}

	// ------------------------------------------------------------------ persistence

	public synchronized void load(Path file) {
		try {
			if (Files.exists(file)) {
				Order[] arr = GSON.fromJson(Files.readString(file), Order[].class);
				if (arr != null) orders = new ArrayList<>(List.of(arr));
			}
		} catch (Exception e) {
			System.err.println("[SBFlipper] Could not read orders: " + e);
		}
	}

	public void saveIfDirty(Path file) {
		String json;
		synchronized (this) {
			if (!dirty) return;
			dirty = false;
			json = GSON.toJson(orders);
		}
		try {
			Files.createDirectories(file.getParent());
			Files.writeString(file, json);
		} catch (Exception e) {
			System.err.println("[SBFlipper] Could not save orders: " + e);
		}
	}

	private static String norm(String s) {
		return Fmt.stripColor(s).trim().toLowerCase(Locale.ROOT);
	}

	private static double num(String s) {
		return Double.parseDouble(s.replace(",", ""));
	}
}
