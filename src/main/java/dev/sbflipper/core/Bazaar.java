package dev.sbflipper.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.HashMap;
import java.util.Map;

/**
 * Snapshot of /v2/skyblock/bazaar.
 *
 * Hypixel's naming is inverted from what you'd expect:
 *  - sell_summary = BUY ORDERS (what insta-sellers receive). Top entry = highest buy order.
 *  - buy_summary  = SELL OFFERS (what insta-buyers pay). Top entry = lowest sell offer.
 *  - sellMovingWeek = items insta-sold into buy orders over 7 days (fills YOUR buy order).
 *  - buyMovingWeek  = items insta-bought from sell offers over 7 days (fills YOUR sell offer).
 */
public final class Bazaar {
	/** One coin step used to outbid/undercut the current best order. */
	public static final double STEP = 0.1;

	public record Product(
			String id,
			double topBuyOrder,   // highest buy order, NaN if none
			double topSellOffer,  // lowest sell offer, NaN if none
			double instaSellWeek, // fills buy orders
			double instaBuyWeek,  // fills sell offers
			int buyOrderCount,
			int sellOfferCount) {

		public boolean hasBoth() {
			return !Double.isNaN(topBuyOrder) && !Double.isNaN(topSellOffer) && topBuyOrder > 0 && topSellOffer > 0;
		}

		/** Coins to acquire one unit: outbid the top buy order (order) or insta-buy (insta). */
		public double buyCost(boolean orderMode) {
			if (orderMode && !Double.isNaN(topBuyOrder) && topBuyOrder > 0) return topBuyOrder + STEP;
			return topSellOffer;
		}

		/** Coins received per unit after tax: undercut the lowest sell offer (order) or insta-sell (insta). */
		public double sellValue(boolean orderMode, double tax) {
			double gross;
			if (orderMode && !Double.isNaN(topSellOffer) && topSellOffer > STEP) gross = topSellOffer - STEP;
			else gross = topBuyOrder;
			return Double.isNaN(gross) ? Double.NaN : gross * (1 - tax);
		}

		public double minWeeklyVolume() {
			return Math.min(instaSellWeek, instaBuyWeek);
		}
	}

	public final Map<String, Product> products;
	public final long lastUpdated;
	public final long fetchedAt;

	public Bazaar(Map<String, Product> products, long lastUpdated) {
		this.products = products;
		this.lastUpdated = lastUpdated;
		this.fetchedAt = System.currentTimeMillis();
	}

	public Product get(String bazaarId) {
		return products.get(bazaarId);
	}

	public static Bazaar parse(JsonObject root) {
		Map<String, Product> map = new HashMap<>();
		JsonObject products = root.getAsJsonObject("products");
		for (Map.Entry<String, JsonElement> e : products.entrySet()) {
			JsonObject p = e.getValue().getAsJsonObject();
			JsonObject q = p.has("quick_status") ? p.getAsJsonObject("quick_status") : new JsonObject();
			map.put(e.getKey(), new Product(
					e.getKey(),
					topPrice(p.getAsJsonArray("sell_summary")),
					topPrice(p.getAsJsonArray("buy_summary")),
					num(q, "sellMovingWeek"),
					num(q, "buyMovingWeek"),
					(int) num(q, "sellOrders"),
					(int) num(q, "buyOrders")));
		}
		long updated = root.has("lastUpdated") ? root.get("lastUpdated").getAsLong() : System.currentTimeMillis();
		return new Bazaar(map, updated);
	}

	private static double topPrice(JsonArray arr) {
		if (arr == null || arr.isEmpty()) return Double.NaN;
		return arr.get(0).getAsJsonObject().get("pricePerUnit").getAsDouble();
	}

	private static double num(JsonObject o, String key) {
		JsonElement e = o.get(key);
		return e == null || e.isJsonNull() ? 0 : e.getAsDouble();
	}

	// ---- ID conversion between NEU repo ids and Hypixel bazaar ids ----

	/** NEU "INK_SACK-3" -> bazaar "INK_SACK:3"; NEU "SHARPNESS;5" -> bazaar "ENCHANTMENT_SHARPNESS_5". */
	public static String neuToBazaar(String neuId) {
		if (neuId.indexOf(';') >= 0) return "ENCHANTMENT_" + neuId.replace(';', '_');
		return neuId.replace('-', ':');
	}

	/** Bazaar "INK_SACK:3" -> NEU "INK_SACK-3". */
	public static String bazaarToNeu(String bazaarId) {
		return bazaarId.replace(':', '-');
	}
}
