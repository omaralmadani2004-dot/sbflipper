package dev.sbflipper.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Puts a coin value on an item's upgrades, networth-calculator style:
 * value = sum of (upgrade price x count x worth factor) x your global upgrade factor.
 *
 * Upgrade prices: bazaar insta-sell price (what you'd get selling one now), else the cheapest AH listing.
 * Unpriced upgrades count as 0, which keeps estimates on the safe side.
 */
public final class UpgradeValuator {
	private static final String[] MASTER_STARS = {"FIRST_MASTER_STAR", "SECOND_MASTER_STAR", "THIRD_MASTER_STAR", "FOURTH_MASTER_STAR", "FIFTH_MASTER_STAR"};
	/** Recombs only add value on these (or on enchanted items); elsewhere they often come for free. */
	private static final Set<String> RECOMB_CATEGORIES = Set.of("ACCESSORY", "NECKLACE", "GLOVES", "BRACELET", "BELT", "CLOAK", "VACUUM");
	private static final Set<String> RECOMB_IDS = Set.of("DIVAN_HELMET", "DIVAN_CHESTPLATE", "DIVAN_LEGGINGS", "DIVAN_BOOTS",
			"FERMENTO_HELMET", "FERMENTO_CHESTPLATE", "FERMENTO_LEGGINGS", "FERMENTO_BOOTS", "SHADOW_ASSASSIN_CLOAK", "STARRED_SHADOW_ASSASSIN_CLOAK");
	private static final int MIN_AH_LISTINGS_FOR_UPGRADE = 2;

	public record Line(String label, double value) {}

	private final Bazaar bz;
	private final Map<String, AuctionIndex.KeyStats> ah;
	private final HypixelItems items;
	private final Map<String, String> reforgeStones;
	private final double factor;

	public UpgradeValuator(Bazaar bz, Map<String, AuctionIndex.KeyStats> ah, HypixelItems items,
						   Map<String, String> reforgeStones, double factor) {
		this.bz = bz;
		this.ah = ah == null ? Map.of() : ah;
		this.items = items;
		this.reforgeStones = reforgeStones == null ? Map.of() : reforgeStones;
		this.factor = factor;
	}

	public double value(String itemId, List<Upgrade> ups) {
		return compute(itemId, ups, null);
	}

	/** Priced upgrades, most valuable first. */
	public List<Line> breakdown(String itemId, List<Upgrade> ups) {
		List<Line> out = new ArrayList<>();
		compute(itemId, ups, out);
		out.sort(Comparator.comparingDouble(Line::value).reversed());
		return out;
	}

	private double compute(String itemId, List<Upgrade> ups, List<Line> out) {
		if (ups == null || ups.isEmpty()) return 0;
		boolean enchanted = false;
		for (Upgrade u : ups) if (u != null && u.kind() == Upgrade.Kind.ENCHANT) { enchanted = true; break; }
		String category = items == null || itemId == null ? null : items.categories.get(itemId);
		double total = 0;
		for (Upgrade u : ups) {
			if (u == null || u.kind() == null) continue;
			double v;
			switch (u.kind()) {
				case STARS -> v = stars(itemId, (int) u.count());
				case REFORGE -> {
					if ("ACCESSORY".equals(category)) continue;
					if (u.worth() <= 0) continue; // reforges count 0 by default: the stone is used up
					String stone = u.priceId() == null ? null : reforgeStones.get(u.priceId());
					v = stone == null ? 0 : price(stone) * u.worth();
				}
				case RECOMBOBULATOR -> {
					// Set.of(...).contains(null) throws, and many items have no category in Hypixel's list
					boolean recombCounts = enchanted || (category != null && RECOMB_CATEGORIES.contains(category))
							|| (itemId != null && RECOMB_IDS.contains(itemId));
					if (!recombCounts) continue;
					v = price(u.priceId()) * ("BONE_BOOMERANG".equals(itemId) ? u.worth() * 0.5 : u.worth());
				}
				case ENCHANT -> v = enchantPrice(u.priceId()) * u.worth();
				default -> v = price(u.priceId()) * u.count() * u.worth();
			}
			v *= factor;
			if (v > 0) {
				total += v;
				if (out != null) out.add(new Line(u.label(), v));
			}
		}
		return total;
	}

	/** Essence (x0.75) and item costs for each applied star, plus master stars for 6-10 stars. */
	private double stars(String itemId, int level) {
		if (items == null || itemId == null || level <= 0) return 0;
		List<List<HypixelItems.StarCost>> costs = items.starCosts.get(itemId);
		if (costs == null || costs.isEmpty()) return 0;
		double v = 0;
		for (int i = 0; i < Math.min(level, costs.size()); i++) {
			for (HypixelItems.StarCost c : costs.get(i)) {
				if (c.essenceType() != null) v += price("ESSENCE_" + c.essenceType()) * c.amount() * Upgrade.Kind.STARS.worth;
				else v += price(c.itemId()) * c.amount() * 0.8;
			}
		}
		if (level > 5 && costs.size() <= 5) {
			for (int i = 0; i < Math.min(level - 5, 5); i++) v += price(MASTER_STARS[i]) * 0.8;
		}
		return v;
	}

	/** ENCHANTMENT_SHARPNESS_6 on the bazaar, else an ENCHANTED_BOOK:sharpness:6 AH listing. */
	private double enchantPrice(String bazaarId) {
		if (bazaarId == null || !bazaarId.startsWith("ENCHANTMENT_")) return price(bazaarId);
		double p = price(bazaarId);
		if (p > 0) return p;
		String rest = bazaarId.substring("ENCHANTMENT_".length());
		int us = rest.lastIndexOf('_');
		if (us <= 0) return 0;
		String key = "ENCHANTED_BOOK:" + rest.substring(0, us).toLowerCase(java.util.Locale.ROOT) + ":" + rest.substring(us + 1);
		AuctionIndex.KeyStats s = ah.get(key);
		return s != null && s.count() >= MIN_AH_LISTINGS_FOR_UPGRADE ? s.cheapest().price() : 0;
	}

	/** Coins one unit of an upgrade item is worth right now. */
	public double price(String id) {
		if (id == null) return 0;
		if (bz != null) {
			Bazaar.Product p = bz.get(id);
			if (p != null) {
				if (!Double.isNaN(p.topBuyOrder()) && p.topBuyOrder() > 0) return p.topBuyOrder();
				if (!Double.isNaN(p.topSellOffer()) && p.topSellOffer() > 0) return p.topSellOffer() * 0.9;
			}
		}
		AuctionIndex.KeyStats s = ah.get(id);
		return s != null && s.count() >= MIN_AH_LISTINGS_FOR_UPGRADE ? s.cheapest().price() : 0;
	}
}
