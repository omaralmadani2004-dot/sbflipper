package dev.sbflipper.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * AH flips, upgrade-aware. A listing's estimated value = the clean price of its item (lowest implied
 * clean price among the other listings, or the recent-sales median if lower) + the value of its own
 * upgrades. That covers both classic lowest-BIN snipes (clean item listed under the next one) and
 * upgraded items listed for less than their parts are worth.
 */
public final class AuctionFlipper {
	private AuctionFlipper() {}

	public record Flip(
			AuctionIndex.Listing listing,
			double value,           // estimated resale value: clean base + upgrades
			double base,            // clean price used
			double upgradeValue,    // this listing's upgrades
			double recentMedian,    // median recent clean sale price, NaN if unknown
			int listings,           // listings with the same clean key
			double profit,          // after AH fees
			double profitPct,
			List<UpgradeValuator.Line> upgrades,
			double salesPerDay,     // BIN sales per day seen for this key, NaN if not enough data
			double avg24,           // 24h / 7d average clean price, NaN if no history yet
			double avg7,
			boolean spike,          // clean price is far above its 7-day average (possible manipulation)
			int salesSeen,          // BIN sales with a price seen for this key in the last 7 days
			String evidence,        // what backs the value: "skycofl", "sales", "listings" or "unchecked"
			boolean checked) {      // SkyCofl has priced this exact item (the value is never above its median sale)

		/** Share of the estimated value that comes from upgrades (riskier to realise). */
		public double upgradeShare() {
			return value <= 0 ? 0 : upgradeValue / value;
		}
	}

	/** 4 while Derpy is mayor ("QUAD TAXES": the AH collection tax is quadrupled), else 1. */
	public static volatile double claimTaxMultiplier = 1;

	/** BIN listing fee (1% / 2% / 2.5% by price) plus the claim tax above 1M (1%, or 4% under Derpy). */
	public static double ahFee(double sellPrice) {
		double f = sellPrice < 10_000_000 ? 0.01 : sellPrice < 100_000_000 ? 0.02 : 0.025;
		if (sellPrice > 1_000_000) f += 0.01 * claimTaxMultiplier;
		return f;
	}

	public static Flip evaluate(AuctionIndex.Listing l, AuctionIndex.KeyStats s, double recentMedian,
								double upgradeValue, UpgradeValuator valuator, FlipConfig cfg) {
		return evaluate(l, s, recentMedian, upgradeValue, valuator, cfg, null, System.currentTimeMillis());
	}

	/** Like above, plus price-history spike checks, sell speed and your filters (history may be null). */
	public static Flip evaluate(AuctionIndex.Listing l, AuctionIndex.KeyStats s, double recentMedian,
								double upgradeValue, UpgradeValuator valuator, FlipConfig cfg, PriceHistory history, long now) {
		return evaluate(l, s, recentMedian, upgradeValue, valuator, cfg, history, now, cfg.minProfit);
	}

	/** Same, with its own minimum profit (snipe alerts use {@link FlipConfig#snipeMinProfit}). */
	public static Flip evaluate(AuctionIndex.Listing l, AuctionIndex.KeyStats s, double recentMedian, double upgradeValue,
								UpgradeValuator valuator, FlipConfig cfg, PriceHistory history, long now, double minProfit) {
		return evaluate(l, s, recentMedian, upgradeValue, valuator, cfg, history, now, minProfit, null);
	}

	/** Same, capped by what SkyCofl says the exact item sells for (null: not asked). */
	public static Flip evaluate(AuctionIndex.Listing l, AuctionIndex.KeyStats s, double recentMedian, double upgradeValue,
								UpgradeValuator valuator, FlipConfig cfg, PriceHistory history, long now, double minProfit, Cofl.Estimate est) {
		EnumSet<Reason> blocked = EnumSet.noneOf(Reason.class);
		Flip f = judge(l, s, recentMedian, upgradeValue, valuator, cfg, history, now, minProfit, false, blocked, est);
		return blocked.isEmpty() ? f : null;
	}

	/** Your own filters, which can hide a real flip. (Too few listings or an unproven price is not a filter: there is no value to trust.) */
	public enum Reason {
		MIN_PROFIT("under your min profit"), BUDGET("over your budget"), MIN_PERCENT("under your min %"),
		HIDDEN("hidden items or kinds"), SPIKE("price spikes"), SLOW("selling too slowly");

		public final String label;

		Reason(String label) {
			this.label = label;
		}
	}

	/** Flips smaller than this aren't counted as "hidden by min profit". */
	private static final double WORTH_MENTIONING = 50_000;

	/** The flip this listing makes before your filters, adding every filter it fails to {@code blocked}; null if it isn't one. */
	private static Flip judge(AuctionIndex.Listing l, AuctionIndex.KeyStats s, double recentMedian, double upgradeValue, UpgradeValuator valuator,
							  FlipConfig cfg, PriceHistory history, long now, double minProfit, boolean anyKind, Set<Reason> blocked, Cofl.Estimate est) {
		if (l == null || s == null || s.count() < cfg.minListings) return null;
		double base = s.baseListing() != null && l.uuid().equals(s.baseListing().uuid()) ? s.baseSecond() : s.baseLow();
		if (Double.isNaN(base) || base + upgradeValue <= l.price()) return null; // later steps only lower the value
		// What real buyers paid beats what sellers ask: use saved sale prices, else this session's.
		double saleMedian = history == null ? Double.NaN : history.saleMedian(l.key(), now);
		int salesSeen = history == null ? 0 : history.saleCount(l.key(), now);
		if (Double.isNaN(saleMedian)) saleMedian = recentMedian;
		String evidence;
		if (!Double.isNaN(saleMedian)) {
			base = Math.min(base, saleMedian);
			evidence = "sales";
		} else if (cfg.requireEvidence) {
			// No sales seen: the next listings must agree with each other, or one overpriced ask
			// (a 44M "Pufferfish Mask" nobody buys) would become the value.
			double[] others = s.othersImplied(l.uuid());
			if (!hasCluster(others, cfg.clusterPercent)) return null;
			base = Math.min(base, others[0]); // buyers take the cheapest, so resell just under it
			evidence = "listings";
		} else {
			evidence = "unchecked";
		}
		double value = base + upgradeValue;
		boolean checked = est != null && est.known();
		if (checked && est.median() < value) {
			// the median sale of items with these stars, enchants and so on: never count on more than buyers have paid
			value = est.median();
			base = Math.min(base, value);
			upgradeValue = value - base;
			evidence = "skycofl";
		}
		if (value <= l.price()) return null;
		double profit = value * (1 - ahFee(value)) - l.price();
		double pct = profit / l.price();
		if (profit <= 0) return null;
		if (profit < minProfit) {
			if (profit < WORTH_MENTIONING) return null;
			blocked.add(Reason.MIN_PROFIT);
		}
		if (pct * 100 < cfg.minAhProfitPercent) blocked.add(Reason.MIN_PERCENT);
		if (l.price() > cfg.effectiveBudget()) blocked.add(Reason.BUDGET);
		if (!cfg.allowed("PET".equals(l.id()) ? l.key() : l.id(), l.name(), anyKind)) blocked.add(Reason.HIDDEN);
		double spd = Double.NaN, a24 = Double.NaN, a7 = Double.NaN;
		boolean spike = false;
		if (history != null) {
			spd = history.salesPerDay(l.key(), now);
			if (Double.isNaN(spd) && checked) spd = est.perDay();
			if (cfg.minSalesPerDay > 0 && !Double.isNaN(spd) && spd < cfg.minSalesPerDay) blocked.add(Reason.SLOW);
			a24 = history.ahAvg(l.key(), 24, now);
			a7 = history.ahAvg(l.key(), 168, now);
			spike = PriceHistory.isSpike(base, a7, history.ahCoverage(l.key(), now), cfg.spikePercent);
			if (spike && cfg.hideSpikes) blocked.add(Reason.SPIKE);
		}
		List<UpgradeValuator.Line> lines = valuator == null ? List.of() : valuator.breakdown(l.id(), l.upgrades());
		return new Flip(l, value, base, upgradeValue, saleMedian, s.count(), profit, pct, lines, spd, a24, a7, spike, salesSeen, evidence, checked);
	}

	/** True when 3 of these (sorted) clean prices sit within {@code pct}% of each other: a real market price. */
	static boolean hasCluster(double[] sorted, double pct) {
		double f = 1 + Math.max(5, pct) / 100.0;
		for (int i = 0; i + 2 < sorted.length; i++) if (sorted[i] > 0 && sorted[i + 2] <= sorted[i] * f) return true;
		return false;
	}

	/** Sort score: plain profit, or profit weighted by sell speed (full weight at 12+ sales/day). */
	public static double score(Flip f, FlipConfig cfg) {
		if (!cfg.sortBySpeed()) return f.profit();
		double w = Double.isNaN(f.salesPerDay()) ? 0.5 : Math.min(1, f.salesPerDay() / 12.0);
		return f.profit() * w;
	}

	public static List<Flip> find(AuctionIndex idx, UpgradeValuator valuator, FlipConfig cfg) {
		return find(idx, valuator, cfg, null);
	}

	public static List<Flip> find(AuctionIndex idx, UpgradeValuator valuator, FlipConfig cfg, PriceHistory history) {
		return scan(idx, valuator, cfg, history, null, AhFilter.Type.ALL, "ANY", AhFilter.State.ANY, cfg.minProfit).flips();
	}

	/**
	 * The Auctions list. {@code hidden} counts the flips that exactly one of your filters hides, so a short list can
	 * say why; {@code byType} counts the shown flips per kind (before the kind filter).
	 */
	public record Scan(List<Flip> flips, Map<Reason, Integer> hidden, Map<AhFilter.Type, Integer> byType) {
		public static final Scan EMPTY = new Scan(List.of(), Map.of(), Map.of());
	}

	/** Every listing through your settings and the Auctions tab's filters. */
	public static Scan scan(AuctionIndex idx, UpgradeValuator valuator, FlipConfig cfg, PriceHistory history, Map<String, String> categories) {
		return scan(idx, valuator, cfg, history, categories, AhFilter.type(cfg.ahType), cfg.ahTier, AhFilter.state(cfg.ahState), cfg.ahMinProfit);
	}

	private static Scan scan(AuctionIndex idx, UpgradeValuator valuator, FlipConfig cfg, PriceHistory history, Map<String, String> categories,
							 AhFilter.Type type, String tier, AhFilter.State state, double minProfit) {
		List<Flip> out = new ArrayList<>();
		Map<Reason, Integer> hidden = new EnumMap<>(Reason.class);
		Map<AhFilter.Type, Integer> byType = new EnumMap<>(AhFilter.Type.class);
		var stats = idx.stats();
		long now = System.currentTimeMillis();
		EnumSet<Reason> blocked = EnumSet.noneOf(Reason.class);
		for (AuctionIndex.Listing l : idx.listings()) {
			if (l.key() == null || l.id() == null) continue;
			AuctionIndex.KeyStats s = stats.get(l.key());
			if (s == null) continue;
			if (!tier.equals("ANY") && !tier.equals(AhFilter.tier(l))) continue;
			try {
				blocked.clear();
				Flip f = judge(l, s, idx.recentMedian(l.key()), idx.upgradeValue(l), valuator, cfg, history, now, minProfit, type != AhFilter.Type.ALL, blocked, idx.estimate(l.uuid()));
				if (f == null || blocked.size() > 1) continue;
				if (state == AhFilter.State.CLEAN && f.upgradeValue() > 0 || state == AhFilter.State.UPGRADED && f.upgradeValue() <= 0) continue;
				Set<AhFilter.Type> types = AhFilter.typesOf(l, categories);
				if (blocked.isEmpty()) for (AhFilter.Type t : types) byType.merge(t, 1, Integer::sum);
				if (!types.contains(type)) continue;
				if (blocked.isEmpty()) out.add(f);
				else hidden.merge(blocked.iterator().next(), 1, Integer::sum);
			} catch (RuntimeException e) {
				Errors.once("evaluate " + l.id(), e); // skip this one listing, keep the rest
			}
		}
		out.sort(Comparator.comparingDouble((Flip f) -> score(f, cfg)).reversed());
		return new Scan(out, hidden, byType);
	}
}
