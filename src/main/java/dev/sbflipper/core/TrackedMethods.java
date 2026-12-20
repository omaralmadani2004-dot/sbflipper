package dev.sbflipper.core;

import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.UnaryOperator;

/**
 * Adds what SkyCofl measured from real players to the methods: the average for the ones the mod calculates itself,
 * and every other tracked method as its own entry with gear, drops and steps. "tracked" in money_methods.json says
 * which is which.
 */
public final class TrackedMethods {
	/** Tier name of the players' average. */
	public static final String AVERAGE = "Average";
	/** Below this many hours of play a rate says nothing; below FEW it is shown with a warning. */
	private static final double MIN_HOURS = 1, FEW_HOURS = 5;
	/** Slower than this isn't a money method. */
	private static final double MIN_RATE = 100_000;

	private TrackedMethods() {}

	public static List<MoneyMethods.Result> merge(List<MoneyMethods.Result> own, List<Cofl.Task> tasks, Function<String, List<Cofl.Setup>> setups,
												  MoneyMethods methods, UnaryOperator<String> neuId) {
		if (tasks.isEmpty()) return own;
		JsonObject cfg = methods.tracked();
		Map<String, Cofl.Task> bySlug = new LinkedHashMap<>();
		for (Cofl.Task t : tasks) if (t.coinsPerHour() >= MIN_RATE && (t.formula() || t.hours() >= MIN_HOURS)) bySlug.put(t.slug(), t);
		Map<String, String> attach = map(cfg, "attach");
		Set<String> used = new HashSet<>();
		List<MoneyMethods.Result> out = new ArrayList<>();
		for (MoneyMethods.Result r : own) {
			Cofl.Task t = bySlug.get(attach.get(r.id()));
			if (t == null) {
				out.add(r);
				continue;
			}
			used.add(t.slug());
			List<MoneyMethods.TierResult> tiers = new ArrayList<>(r.tiers());
			tiers.add(average(t));
			out.add(new MoneyMethods.Result(r.id(), r.name(), r.category(), r.kind(), r.where(), r.requirements(), r.note(), r.source(), tiers,
					r.guide(), r.paceUnit(), r.sources(), tracked(t, null, neuId)));
		}
		Map<String, String> guides = map(cfg, "guides"), like = map(cfg, "like"), defaults = map(cfg, "defaults");
		JsonObject reports = cfg.getAsJsonObject("reports"); // what guide videos measured, for the Sources tab
		for (Cofl.Task t : bySlug.values()) {
			if (used.contains(t.slug())) continue;
			String setupSlug = like.getOrDefault(t.slug(), t.slug());
			List<Cofl.Setup> s = setups.apply(setupSlug);
			List<MoneyMethods.TierResult> tiers = new ArrayList<>();
			if (s != null && setupSlug.equals(t.slug())) { // rates of a similar method would be wrong here
				for (Cofl.Setup x : s) {
					if (Double.isNaN(x.coinsPerHour()) || x.coinsPerHour() <= 0) continue;
					tiers.add(new MoneyMethods.TierResult(level(x.tier()), x.coinsPerHour(), x.coinsPerHour(), x.coinsPerHour(), false,
							List.of(x.name()), List.of(), List.of("SkyCofl's estimate with this gear")));
				}
			}
			tiers.add(average(t));
			MoneyMethods.Guide g = guides.containsKey(t.slug()) ? methods.guide(guides.get(t.slug()), Map.of()) : null;
			if (g == null && s != null && !s.isEmpty()) g = guide(s, neuId);
			else if (g != null && s != null) g = withStart(g, s, neuId);
			// no gear of its own: the general guide for this kind of method (once we know SkyCofl has none)
			if (g == null && (s != null || !t.slug().equals(setupSlug)) && defaults.containsKey(t.category())) g = methods.guide(defaults.get(t.category()), Map.of());
			List<String> sources = new ArrayList<>();
			sources.add("sky.coflnet.com/tasks: " + measured(t));
			if (reports != null && reports.has(t.slug())) for (var e : reports.getAsJsonArray(t.slug())) sources.add(e.getAsString());
			if (s != null) for (Cofl.Setup x : s) for (String src : x.sources()) if (!sources.contains(src)) sources.add(src);
			String needs = t.requirements().isEmpty() ? "-" : String.join(", ", t.requirements().stream().map(Cofl.Requirement::label).toList());
			String note = t.note();
			if (note != null && !t.available()) note = "Only while it is active. " + note;
			else if (note == null && !t.available()) note = "Only while it is active, and it isn't right now.";
			if (few(t)) note = (note == null ? "" : note + " ") + "Only " + hours(t.hours()) + " of play measured so far: this rate can be far off.";
			out.add(new MoneyMethods.Result("cofl_" + t.slug(), t.name(), category(t), MoneyMethods.Kind.TRACKED, t.where(), needs, note,
					measured(t) + ", prices from SkyCofl", tiers, g, null, sources, tracked(t, setupSlug, neuId)));
		}
		return out;
	}

	private static boolean few(Cofl.Task t) {
		return !t.formula() && t.hours() < FEW_HOURS;
	}

	private static String hours(double h) {
		return h < 10 ? String.format(Locale.ROOT, "%.1f hours", h) : Math.round(h) + " hours";
	}

	private static String measured(Cofl.Task t) {
		return t.formula() ? "Calculated by SkyCofl, not measured" : "Average of " + t.players() + " players over " + hours(t.hours()) + " of play";
	}

	private static MoneyMethods.TierResult average(Cofl.Task t) {
		List<String> lines = new ArrayList<>();
		for (Cofl.Drop d : t.drops()) {
			if (lines.size() >= 8 || d.coinsPerHour() < 1000) break;
			lines.add(d.name() + ": " + Fmt.coins(d.coinsPerHour()) + "/hr");
		}
		return new MoneyMethods.TierResult(AVERAGE, t.coinsPerHour(), t.coinsPerHour(), t.coinsPerHour(), false,
				List.of(t.formula() ? "calculated by SkyCofl" : t.players() + " players, " + hours(t.hours())), List.of(), lines);
	}

	private static MoneyMethods.Tracked tracked(Cofl.Task t, String setupSlug, UnaryOperator<String> neuId) {
		return new MoneyMethods.Tracked(t.slug(), setupSlug, t.hours(), t.players(), few(t), t.warp(), t.steps(), t.requirements(),
				t.drops().isEmpty() ? null : neuId.apply(t.drops().get(0).tag()));
	}

	static String category(Cofl.Task t) {
		return switch (t.category()) {
			case "Kuudra", "Mob Farming", "Combat" -> "Combat";
			case "Dungeon" -> "Dungeons";
			case "Garden" -> "Farming";
			case "Slayer", "Mining", "Farming", "Fishing", "Foraging", "Hunting" -> t.category();
			default -> "Other";
		};
	}

	static String level(String tier) {
		return switch (tier) {
			case "baseline" -> "Early";
			case "budget" -> "Mid";
			case "endgame" -> "Max";
			default -> "Late";
		};
	}

	/** A guide that only starts at Late or Max (the videos show rich players) gets SkyCofl's cheaper gear in front. */
	private static MoneyMethods.Guide withStart(MoneyMethods.Guide g, List<Cofl.Setup> setups, UnaryOperator<String> neuId) {
		if (g.steps().isEmpty() || !List.of("Late", "Max").contains(g.steps().get(0).level())) return g;
		List<MoneyMethods.Step> steps = new ArrayList<>(guide(setups, neuId).steps());
		steps.removeIf(x -> x.items().isEmpty() || !List.of("Early", "Mid").contains(x.level()));
		if (steps.isEmpty()) return g;
		steps.addAll(g.steps());
		return new MoneyMethods.Guide(steps, g.goal(), g.credit() + ". First: SkyCofl");
	}

	/** SkyCofl's gear levels as guide steps. What has no slot on the page (gems, scrolls, accessories) goes to Extras. */
	private static MoneyMethods.Guide guide(List<Cofl.Setup> setups, UnaryOperator<String> neuId) {
		List<MoneyMethods.Step> steps = new ArrayList<>();
		for (Cofl.Setup s : setups) {
			List<MoneyMethods.GearItem> items = new ArrayList<>();
			List<String> accessories = new ArrayList<>(), gems = new ArrayList<>(), scrolls = new ArrayList<>();
			int hotbar = 0;
			for (Cofl.SetupItem i : s.items()) {
				String slot = switch (i.slot()) {
					case "helmet", "chestplate", "leggings", "boots", "necklace", "cloak", "belt", "gloves", "pet" -> i.slot();
					case "tool", "weapon", "rod" -> hotbar < 4 ? "hotbar" + ++hotbar : null;
					default -> null;
				};
				String name = i.name() == null ? Fmt.prettyId(i.tag()) : i.name();
				if (slot != null) items.add(new MoneyMethods.GearItem(slot, neuId.apply(i.tag()), i.reason(), null, List.of(), List.of()));
				else if (i.slot().startsWith("scroll")) scrolls.add(name);
				else if (i.slot().contains("gem")) gems.add(name);
				else accessories.add(name);
			}
			List<MoneyMethods.Extra> extras = new ArrayList<>();
			if (!accessories.isEmpty()) extras.add(new MoneyMethods.Extra("Accessories", String.join(", ", accessories)));
			if (!gems.isEmpty()) extras.add(new MoneyMethods.Extra("Gemstones", String.join(", ", new java.util.LinkedHashSet<>(gems))));
			if (!scrolls.isEmpty()) extras.add(new MoneyMethods.Extra("Scrolls", String.join(", ", scrolls)));
			steps.add(new MoneyMethods.Step(s.name(), level(s.tier()), items, List.of(), extras));
		}
		return new MoneyMethods.Guide(steps, null, "Gear: SkyCofl");
	}

	private static Map<String, String> map(JsonObject o, String key) {
		Map<String, String> m = new HashMap<>();
		if (o != null && o.has(key)) o.getAsJsonObject(key).entrySet().forEach(e -> m.put(e.getKey(), e.getValue().getAsString()));
		return m;
	}
}
