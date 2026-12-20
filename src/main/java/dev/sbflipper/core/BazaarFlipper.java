package dev.sbflipper.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Classic bazaar order flips: place the top buy order, then the lowest sell offer. */
public final class BazaarFlipper {
	private BazaarFlipper() {}

	public record Flip(
			String id,
			double buyAt,
			double sellAt,
			double profitPerItem,   // after tax
			double margin,          // profit / buyAt
			double hourlyVolume,    // min of both sides, per hour
			double coinsPerHour,    // profit x min(hourly volume, what your budget can hold)
			int buyOrders,
			int sellOffers,
			double avg24Sell,       // average lowest sell offer, last 24h / 7d (NaN if no history yet)
			double avg7Sell,
			boolean spike) {}       // sell price far above its 7-day average: it may drop before you sell

	public static List<Flip> find(Bazaar bz, FlipConfig cfg) {
		return find(bz, cfg, null, id -> id);
	}

	public static List<Flip> find(Bazaar bz, FlipConfig cfg, PriceHistory history, java.util.function.Function<String, String> names) {
		return find(bz, cfg, history, names, java.util.Set.of());
	}

	/** @param manipulated bazaar ids SkyCofl reports as manipulated: treated like price spikes. */
	public static List<Flip> find(Bazaar bz, FlipConfig cfg, PriceHistory history, java.util.function.Function<String, String> names, java.util.Set<String> manipulated) {
		List<Flip> out = new ArrayList<>();
		if (bz == null) return out;
		double tax = cfg.bazaarTax();
		double budget = cfg.effectiveBudget();
		long now = System.currentTimeMillis();
		for (Bazaar.Product p : bz.products.values()) {
			if (!p.hasBoth()) continue;
			double buyAt = p.topBuyOrder() + Bazaar.STEP;
			double sellAt = p.topSellOffer() - Bazaar.STEP;
			if (buyAt <= 0 || buyAt > budget) continue;
			double profit = sellAt * (1 - tax) - buyAt;
			if (profit < cfg.minBazaarProfitPerItem) continue;
			double margin = profit / buyAt;
			if (margin * 100 > cfg.maxMarginPercent) continue; // likely manipulated or dead item
			if (p.minWeeklyVolume() < cfg.minWeeklyVolume) continue;
			if (!cfg.allowed(p.id(), names.apply(p.id()))) continue;
			double a24 = Double.NaN, a7 = Double.NaN;
			boolean spike = manipulated.contains(p.id());
			if (spike && cfg.hideSpikes) continue;
			if (history != null) {
				a24 = history.bzSellAvg(p.id(), 24, now);
				a7 = history.bzSellAvg(p.id(), 168, now);
				spike |= PriceHistory.isSpike(sellAt, a7, history.bzCoverage(p.id(), now), cfg.spikePercent);
				if (spike && cfg.hideSpikes) continue;
			}
			double hourly = p.minWeeklyVolume() / 168.0;
			double affordable = Math.floor(budget / buyAt);
			double perHour = profit * Math.min(hourly, affordable);
			out.add(new Flip(p.id(), buyAt, sellAt, profit, margin, hourly, perHour, p.buyOrderCount(), p.sellOfferCount(), a24, a7, spike));
		}
		out.sort(Comparator.comparingDouble(Flip::coinsPerHour).reversed());
		return out;
	}
}
