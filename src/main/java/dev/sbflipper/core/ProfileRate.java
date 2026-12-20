package dev.sbflipper.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;

/**
 * Roughly what a method makes with the gear you have. Your own typed or tab-list stats win when the method is
 * calculated from stats. Otherwise each gear level's known rate counts for the share of that level's gear you own.
 */
public final class ProfileRate {
	/** Without any of the first level's gear you still make something: half of that level's rate. */
	static final double BARE = 0.5;
	/** SkyCofl's starter gear makes about this share of the players' average (median of 64 methods, December 2026). */
	static final double EARLY_OF_AVERAGE = 0.65;

	/** An item with nothing on it gives this share of what it gives with the guide's enchants and upgrades. Our assumption. */
	static final double PLAIN_SHARE = 0.6;

	/** A missing item, or (with enchants) books for one you have: what owning it adds an hour, its price (NaN unknown) and hours of play until it is paid back. */
	public record Upgrade(String id, String slot, String step, double gain, double price, double hours, List<String> enchants) {}

	/**
	 * @param coinsPerHour NaN when nothing is known
	 * @param high the same if you own everything that couldn't be checked
	 */
	public record Rate(double coinsPerHour, double high, boolean fromStats, String basis, int have, int total, int unchecked,
					   boolean capped, List<Upgrade> upgrades, List<String> unmet) {}

	private record Point(double rate, List<MoneyMethods.GearItem> items, String step, double power) {}

	private ProfileRate() {}

	public static Rate of(MoneyMethods.Result r, MoneyMethods.TierResult custom, Predicate<String> owns, Predicate<String> unknown,
						  ToDoubleFunction<String> price, Map<String, Double> levels) {
		return of(r, custom, owns, unknown, price, levels, null);
	}

	/**
	 * @param kits what is on your copy of an item, null for one that couldn't be read; null to ignore enchants altogether
	 * @param custom the method worked out from your own stats, or null
	 * @param unknown slots whose menu or profile hasn't been read (pets, equipment)
	 * @param levels your levels by requirement: "skill_level:mining", "catacombs_level", "magical_power"; empty if not known
	 */
	public static Rate of(MoneyMethods.Result r, MoneyMethods.TierResult custom, Predicate<String> owns, Predicate<String> unknown,
						  ToDoubleFunction<String> price, Map<String, Double> levels, Function<String, Kit> kits) {
		List<MoneyMethods.Step> steps = r.guide() == null ? List.of() : r.guide().steps();
		List<Point> points = points(r, steps);
		List<String> unmet = unmet(r, levels);
		boolean capped = !points.isEmpty() && points.size() < steps.size();
		int have = 0, total = 0, unchecked = 0;
		MoneyMethods.Step target = null; // the first level you haven't finished
		for (MoneyMethods.Step s : steps) {
			target = s;
			have = total = unchecked = 0;
			for (MoneyMethods.GearItem it : s.items()) {
				total++;
				if (has(it, steps, owns)) have++;
				else if (unknown.test(it.slot())) unchecked++;
			}
			if (have < total) break;
		}
		double low = Double.NaN, high = Double.NaN;
		List<Upgrade> upgrades = new ArrayList<>();
		if (!points.isEmpty()) {
			Predicate<MoneyMethods.GearItem> mine = it -> has(it, steps, owns);
			Function<String, Kit> kit = kits == null ? id -> null : kits;
			ToDoubleFunction<MoneyMethods.GearItem> score = it -> score(it, steps, owns, kit);
			double power = levels.getOrDefault("magical_power", Double.NaN);
			low = interpolate(points, score, power);
			high = interpolate(points, it -> !mine.test(it) && unknown.test(it.slot()) ? 1 : score.applyAsDouble(it), power);
			double base = low;
			for (Point p : points) {
				for (MoneyMethods.GearItem it : p.items()) {
					Kit have1 = owns.test(it.id()) ? kit.apply(it.id()) : null;
					List<String> books = have1 == null ? List.of() : have1.missingEnchants(it);
					if (!books.isEmpty() && upgrades.stream().noneMatch(u -> u.id().equals(it.id()))) {
						Kit then = have1.with(books);
						double gain = interpolate(points, x -> x.id().equals(it.id()) ? score(x, steps, owns, id -> then) : score.applyAsDouble(x), power) - base;
						if (gain >= 1000) {
							double cost = 0;
							for (String b : books) cost += book(b, price);
							upgrades.add(new Upgrade(it.id(), it.slot(), p.step(), gain, cost, cost / gain, books));
						}
					}
					if (mine.test(it) || unknown.test(it.slot()) || upgrades.stream().anyMatch(u -> u.id().equals(it.id()))) continue;
					Predicate<String> then = owns.or(it.id()::equals);
					Function<String, Kit> plain = id -> id.equals(it.id()) ? kits == null ? null : Kit.PLAIN : kit.apply(id);
					double gain = interpolate(points, x -> x.slot().equals(it.slot()) ? score(x, steps, then, plain) : score.applyAsDouble(x), power) - base;
					if (gain < 1000) continue;
					double cost = price.applyAsDouble(it.id());
					upgrades.add(new Upgrade(it.id(), it.slot(), p.step(), gain, cost, cost / gain, List.of()));
				}
			}
			upgrades.sort(Comparator.comparingDouble(u -> Double.isNaN(u.hours()) ? Double.MAX_VALUE : u.hours()));
		}
		if (custom != null) return new Rate(custom.coinsPerHour(), custom.coinsPerHour(), true, "from your stats", have, total, unchecked, false, upgrades, unmet);
		if (points.isEmpty()) {
			MoneyMethods.TierResult avg = r.tier(TrackedMethods.AVERAGE);
			return new Rate(avg == null ? Double.NaN : avg.coinsPerHour(), avg == null ? Double.NaN : avg.coinsPerHour(), false,
					avg == null ? "no rate known" : "players' average: there is no gear list to compare with", have, total, unchecked, false, upgrades, unmet);
		}
		return new Rate(low, Math.max(low, high), false, "from the share of each gear level you own", have, total, unchecked, capped, upgrades, unmet);
	}

	/** The gear levels with a rate, from low to high. */
	private static List<Point> points(MoneyMethods.Result r, List<MoneyMethods.Step> steps) {
		MoneyMethods.TierResult avg = r.kind() == MoneyMethods.Kind.TRACKED ? r.tier(TrackedMethods.AVERAGE) : null;
		List<Point> out = new ArrayList<>();
		double best = 0;
		for (MoneyMethods.Step s : steps) {
			MoneyMethods.TierResult t = r.tier(s.level());
			double rate = t != null ? t.coinsPerHour() : Double.NaN;
			// no rate per level: starters make part of the average, the next level up about the average
			if (t == null && avg != null) rate = s.level().equals("Early") && steps.size() > 1 ? avg.coinsPerHour() * EARLY_OF_AVERAGE : avg.coinsPerHour();
			if (Double.isNaN(rate) || rate <= best) continue;
			best = rate;
			out.add(new Point(rate, s.items(), s.name(), power(s)));
		}
		return out;
	}

	private static double book(String enchant, ToDoubleFunction<String> price) {
		for (String id : Kit.books(enchant)) {
			double p = price.applyAsDouble(id);
			if (p > 0) return p;
		}
		return Double.NaN;
	}

	/** The magical power a guide step aims for ("Aim for about 1,300+ at this level"), NaN if it names none. */
	private static double power(MoneyMethods.Step s) {
		for (MoneyMethods.Extra e : s.extras()) {
			String n = e.text().replaceAll("[^0-9]", "");
			if (e.label().equals("Magical power") && !n.isEmpty() && n.length() < 6) return Double.parseDouble(n);
		}
		return Double.NaN;
	}

	/** 0 without the item, 1 with it and all its enchants and upgrades (or when yours can't be read, or is a better one). */
	private static double score(MoneyMethods.GearItem it, List<MoneyMethods.Step> steps, Predicate<String> owns, Function<String, Kit> kits) {
		if (!has(it, steps, owns)) return 0;
		if (!owns.test(it.id()) || has(it, steps, owns.and(id -> !id.equals(it.id())))) return 1;
		Kit k = kits.apply(it.id());
		return k == null ? 1 : PLAIN_SHARE + (1 - PLAIN_SHARE) * k.quality(it);
	}

	private static double interpolate(List<Point> points, ToDoubleFunction<MoneyMethods.GearItem> score, double power) {
		double cur = points.get(0).rate() * BARE;
		for (Point p : points) {
			double have = 0, all = 0;
			for (MoneyMethods.GearItem it : p.items()) {
				double w = weight(it);
				all += w;
				have += w * score.applyAsDouble(it);
			}
			if (p.power() > 0 && !Double.isNaN(power)) { // as much as a good pet
				all += 1.5;
				have += 1.5 * Math.min(1, power / p.power());
			}
			if (all > 0 && p.rate() > cur) cur += have / all * (p.rate() - cur);
		}
		return cur;
	}

	/** Getting around and healing: handy, but not what decides the coins. */
	private static final java.util.regex.Pattern UTILITY = java.util.regex.Pattern.compile("ASPECT_OF_THE_(END|VOID)|GRAPPLING_HOOK|ROYAL_PIGEON|LARGE_SCAFFOLDING|SQUEAKY_MOUSEMAT|UMBERELLA|WAND_OF_.*|.*_POWER_ORB|.*_FLARE|.*_MELON");

	/** The tool or weapon matters most, then armor and the pet, then equipment. */
	private static double weight(MoneyMethods.GearItem it) {
		if (!it.slot().equals("hotbar1") && UTILITY.matcher(it.id()).matches()) return 0;
		return switch (it.slot()) {
			case "hotbar1" -> 3;
			case "pet" -> 1.5;
			case "helmet", "chestplate", "leggings", "boots" -> 1;
			case "hotbar3", "hotbar4", "pet2" -> 0.25;
			default -> 0.5;
		};
	}

	/** You have the item, or what a later level puts in its slot. */
	private static boolean has(MoneyMethods.GearItem it, List<MoneyMethods.Step> steps, Predicate<String> owns) {
		if (owns.test(it.id())) return true;
		for (int i = steps.size() - 1; i >= 0; i--) {
			for (MoneyMethods.GearItem x : steps.get(i).items()) {
				if (!x.slot().equals(it.slot())) continue;
				if (x.id().equals(it.id())) return false; // only older ones below
				if (owns.test(x.id())) return true;
			}
		}
		return false;
	}

	private static List<String> unmet(MoneyMethods.Result r, Map<String, Double> levels) {
		List<String> out = new ArrayList<>();
		if (r.tracked() == null) return out;
		for (Cofl.Requirement q : r.tracked().requirements()) {
			Double have = levels.get(q.key() == null ? q.kind() : q.kind() + ":" + q.key());
			if (have != null && have < q.target()) out.add(q.label() + " (you: " + (int) Math.floor(have) + ")");
		}
		return out;
	}
}
