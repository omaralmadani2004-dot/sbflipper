package dev.sbflipper.core;

import java.util.Locale;
import java.util.Map;

/** Answers "what does it cost to get one X" and "what do I get for selling one X" across bazaar, AH and NPCs. */
public final class PriceBook {
	public enum Source { BZ, AH, NPC }

	public record Price(double value, Source source, double weeklyVolume, int listings) {
		public boolean ok() {
			return !Double.isNaN(value) && value > 0;
		}
	}

	private static final Price NONE = new Price(Double.NaN, null, 0, 0);

	private final Bazaar bz;
	private final Map<String, AuctionIndex.KeyStats> ah;
	private final HypixelItems items;
	private final FlipConfig cfg;
	private final java.util.function.Function<String, Cofl.Market> sold;

	public PriceBook(Bazaar bz, Map<String, AuctionIndex.KeyStats> ah, HypixelItems items, FlipConfig cfg) {
		this(bz, ah, items, cfg, id -> null);
	}

	/** @param sold what plain AH items really sell for (SkyCofl), by Hypixel id; null if unknown. */
	public PriceBook(Bazaar bz, Map<String, AuctionIndex.KeyStats> ah, HypixelItems items, FlipConfig cfg, java.util.function.Function<String, Cofl.Market> sold) {
		this.sold = sold;
		this.bz = bz;
		this.ah = ah;
		this.items = items;
		this.cfg = cfg;
	}

	/** Cost to acquire one unit of a NEU id. */
	public Price cost(String neuId) {
		Bazaar.Product p = bazaar(neuId);
		if (p != null) {
			double c = p.buyCost(cfg.orderMode());
			if (!Double.isNaN(c) && c > 0) return new Price(c, Source.BZ, p.minWeeklyVolume(), 0);
		}
		AuctionIndex.KeyStats s = auction(neuId);
		if (s != null) return new Price(s.cheapest().price(), Source.AH, 0, s.count());
		return NONE;
	}

	/** Coins received per unit after tax/fees, using the best of bazaar, AH and NPC. */
	public Price value(String neuId) {
		Price best = NONE;
		Bazaar.Product p = bazaar(neuId);
		if (p != null) {
			double v = p.sellValue(cfg.orderMode(), cfg.bazaarTax());
			if (!Double.isNaN(v) && v > 0) best = new Price(v, Source.BZ, p.minWeeklyVolume(), 0);
		}
		if (!best.ok()) { // not on the bazaar (or no usable price there): try the AH
			AuctionIndex.KeyStats s = auction(neuId);
			if (s != null) {
				// clean price: crafted/bought items come without upgrades
				double clean = Math.min(s.baseLow(), s.cheapest().price());
				Cofl.Market m = sold.apply(ahKey(neuId));
				if (m != null) clean = Math.min(clean, m.median()); // asks above what buyers pay aren't a price
				if (clean > 0) best = new Price(clean * (1 - AuctionFlipper.ahFee(clean)), Source.AH, 0, s.count());
			}
		}
		double npc = npcSell(neuId);
		if (npc > 0 && (!best.ok() || npc > best.value)) best = new Price(npc, Source.NPC, Double.MAX_VALUE, 0);
		return best;
	}

	/** AH sales a day of a plain item according to SkyCofl, NaN if unknown. */
	public double salesPerDay(String neuId) {
		Cofl.Market m = sold.apply(ahKey(neuId));
		return m == null || m.perDay() <= 0 ? Double.NaN : m.perDay();
	}

	public double npcSell(String neuId) {
		if (items == null) return 0;
		Double v = items.npcSell.get(Bazaar.neuToBazaar(neuId));
		if (v == null) v = items.npcSell.get(neuId);
		return v == null ? 0 : v;
	}

	public Bazaar.Product bazaar(String neuId) {
		return bz == null ? null : bz.get(Bazaar.neuToBazaar(neuId));
	}

	/** The auction key a NEU id is listed under (NEU enchant books look like SHARPNESS;5). */
	public String ahKey(String neuId) {
		int semi = neuId.indexOf(';');
		if (semi > 0) return "ENCHANTED_BOOK:" + neuId.substring(0, semi).toLowerCase(Locale.ROOT) + ":" + neuId.substring(semi + 1);
		return neuId;
	}

	private AuctionIndex.KeyStats auction(String neuId) {
		if (ah == null || ah.isEmpty() || neuId == null) return null;
		AuctionIndex.KeyStats s = ah.get(ahKey(neuId));
		return s != null && s.count() >= cfg.minListings ? s : null;
	}
}
