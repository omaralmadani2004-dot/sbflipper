package dev.sbflipper.core;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.zip.ZipFile;

/**
 * SkyCofl's methods next to ours, and the "My rate" sums, against hand-worked numbers.
 * Args: money_methods.json [neu-repo.zip [tasks.json setupsDir]] (the last ones check every id against real data).
 */
public class TrackedTest {
	static int failed;

	static void check(String what, boolean ok) {
		System.out.println((ok ? "ok   " : "FAIL ") + what);
		if (!ok) failed++;
	}

	static boolean near(double a, double b) {
		return Math.abs(a - b) < 1e-6 * Math.max(1, Math.abs(b));
	}

	static Cofl.Task task(String slug, String category, double rate, boolean formula, double hours, boolean available, String note, List<Cofl.Requirement> needs) {
		return new Cofl.Task(slug, slug.replace('-', ' '), category, "", "", rate, formula, hours, 12, "Dwarven Mines", "mines", List.of("Go there", "Kill things"),
				List.of(new Cofl.Drop("SORROW", "Sorrow", 1, rate, rate)), needs, available, note);
	}

	static MoneyMethods.Result byId(List<MoneyMethods.Result> l, String id) {
		return l.stream().filter(r -> r.id().equals(id)).findFirst().orElse(null);
	}

	static MoneyMethods.GearItem gear(String slot, String id) {
		return new MoneyMethods.GearItem(slot, id, "", null, List.of(), List.of());
	}

	static MoneyMethods.Step step(String name, String level, MoneyMethods.GearItem... items) {
		return new MoneyMethods.Step(name, level, List.of(items), List.of(), List.of());
	}

	static MoneyMethods.TierResult tier(String name, double rate) {
		return new MoneyMethods.TierResult(name, rate, rate, rate, false, List.of(), List.of(), List.of());
	}

	public static void main(String[] a) throws Exception {
		Cofl.base = "";
		JsonObject data = JsonParser.parseString(Files.readString(Path.of(a[0]))).getAsJsonObject();
		MoneyMethods mm = new MoneyMethods(data);
		merge(mm);
		rates();
		references(data, a);
		if (a.length > 3) real(mm, data, a);
		System.out.println(failed == 0 ? "ALL PASSED" : failed + " FAILED");
		System.exit(failed == 0 ? 0 : 1);
	}

	static void merge(MoneyMethods mm) {
		MoneyMethods.Result wheat = new MoneyMethods.Result("farm_wheat", "Wheat", "Farming", MoneyMethods.Kind.FARMING, "Garden", "-", null, "x", List.of(tier("Early", 1e6), tier("Late", 9e6)), null, null, List.of());
		List<Cofl.Task> tasks = List.of(task("wheat-farming", "Farming", 5e6, false, 100, true, null, List.of()),
				task("ghost-hunting", "Mob Farming", 8e6, false, 3, true, null, List.of()),
				task("slow", "Mining", 50_000, false, 900, true, null, List.of()),
				task("untested", "Mining", 9e6, false, 0.4, true, null, List.of()),
				task("sums", "Dungeon", 9e6, true, 0, true, null, List.of()),
				task("season", "Fishing", 2e6, false, 50, false, "Only during Spooky Festival", List.of()),
				task("own-gear", "Mining", 4e6, false, 50, true, null, List.of()));
		Map<String, List<Cofl.Setup>> setups = Map.of("own-gear", List.of(
				new Cofl.Setup("Starter", "baseline", 2.6e6, "medium", List.of(new Cofl.SetupItem("tool", "DRILL", "Drill", "fast"), new Cofl.SetupItem("helmet", "HAT", "Hat", "warm"), new Cofl.SetupItem("scroll1", "S", "Scroll", "")), List.of("https://a.example")),
				new Cofl.Setup("Top", "endgame", Double.NaN, "low", List.of(new Cofl.SetupItem("tool", "DRILL2", "Drill 2", "faster")), List.of())));
		Function<String, List<Cofl.Setup>> load = s -> setups.getOrDefault(s, List.of());
		check("without SkyCofl nothing changes", TrackedMethods.merge(List.of(wheat), List.of(), load, mm, x -> x).equals(List.of(wheat)));
		List<MoneyMethods.Result> l = TrackedMethods.merge(List.of(wheat), tasks, load, mm, x -> x);
		MoneyMethods.Result w = byId(l, "farm_wheat");
		check("our method keeps its levels and gets the players' average", w.tiers().size() == 3 && near(w.tier(TrackedMethods.AVERAGE).coinsPerHour(), 5e6) && near(w.main().coinsPerHour(), 5e6) && byId(l, "cofl_wheat-farming") == null);
		check("methods under 100k an hour or an hour of play are left out, calculated ones stay", byId(l, "cofl_slow") == null && byId(l, "cofl_untested") == null && byId(l, "cofl_sums") != null);
		MoneyMethods.Result ghost = byId(l, "cofl_ghost-hunting");
		check("few hours: marked and said", ghost.tracked().few() && ghost.note().contains("3.0 hours") && ghost.category().equals("Combat"));
		check("ghosts use the ghost guide", ghost.guide() != null && ghost.guide().steps().get(0).items().stream().anyMatch(i -> i.id().equals("EMERALD_BLADE")));
		check("out of season: says so first", byId(l, "cofl_season").note().startsWith("Only while"));
		MoneyMethods.Result own = byId(l, "cofl_own-gear");
		check("SkyCofl's own gear levels: known rate kept, locked one not invented", near(own.tier("Early").coinsPerHour(), 2.6e6) && own.tier("Max") == null && own.guide().steps().size() == 2);
		check("their slots fit ours, the rest goes to Extras", own.guide().steps().get(0).items().stream().map(MoneyMethods.GearItem::slot).toList().equals(List.of("hotbar1", "helmet")) && own.guide().steps().get(0).extras().get(0).text().equals("Scroll"));
		check("gear not loaded yet: no guide claimed", byId(TrackedMethods.merge(List.of(), tasks, s -> null, mm, x -> x), "cofl_own-gear").guide() == null);
	}

	static void rates() {
		// two levels: 2M with {blade, hat}, 10M with {claymore, crown}. weights: hotbar1 3, helmet 1
		List<MoneyMethods.Step> steps = List.of(step("One", "Early", gear("hotbar1", "BLADE"), gear("helmet", "HAT")), step("Two", "Late", gear("hotbar1", "CLAYMORE"), gear("helmet", "CROWN")));
		MoneyMethods.Result r = new MoneyMethods.Result("x", "X", "Combat", MoneyMethods.Kind.LOOT, "", "", null, "", List.of(tier("Early", 2e6), tier("Late", 10e6)), new MoneyMethods.Guide(steps, null, null), null, List.of());
		Map<String, Double> price = Map.of("BLADE", 1e6, "CLAYMORE", 60e6);
		Function<Set<String>, ProfileRate.Rate> with = own -> ProfileRate.of(r, null, own::contains, s -> false, id -> price.getOrDefault(id, Double.NaN), Map.of());
		check("nothing owned: half of the first level (1M)", near(with.apply(Set.of()).coinsPerHour(), 1e6));
		check("the blade is 3/4 of level one: 1M + 0.75 x 1M", near(with.apply(Set.of("BLADE")).coinsPerHour(), 1.75e6));
		check("all of level one: 2M", near(with.apply(Set.of("BLADE", "HAT")).coinsPerHour(), 2e6));
		check("plus the claymore: 2M + 0.75 x 8M", near(with.apply(Set.of("BLADE", "HAT", "CLAYMORE")).coinsPerHour(), 8e6));
		check("a later item counts for the earlier slot", near(with.apply(Set.of("CLAYMORE", "CROWN")).coinsPerHour(), 10e6));
		ProfileRate.Rate m = with.apply(Set.of("BLADE", "HAT"));
		ProfileRate.Upgrade u = m.upgrades().get(0);
		check("buy next: claymore adds 6M, costs 60M, back in 10 hours", u.id().equals("CLAYMORE") && near(u.gain(), 6e6) && near(u.hours(), 10) && m.have() == 0 && m.total() == 2);
		check("an item nobody sells comes last", m.upgrades().size() == 2 && Double.isNaN(m.upgrades().get(1).price()));
		ProfileRate.Rate half = ProfileRate.of(r, null, Set.of("BLADE")::contains, "helmet"::equals, id -> Double.NaN, Map.of());
		check("an unchecked slot gives a range and isn't called missing", half.high() > half.coinsPerHour() && half.unchecked() == 1 && half.upgrades().stream().noneMatch(x -> x.slot().equals("helmet")));
		MoneyMethods.Result hook = new MoneyMethods.Result("h", "H", "", MoneyMethods.Kind.LOOT, "", "", null, "", List.of(tier("Early", 2e6)), new MoneyMethods.Guide(List.of(step("One", "Early", gear("hotbar1", "BLADE"), gear("hotbar2", "GRAPPLING_HOOK"))), null, null), null, List.of());
		check("a grappling hook isn't sold as a way to earn more", ProfileRate.of(hook, null, x -> false, s -> false, id -> 1, Map.of()).upgrades().stream().map(ProfileRate.Upgrade::id).toList().equals(List.of("BLADE")));
		// enchants: the same two levels, the blade wants Sharpness VI and a Fabled reforge
		MoneyMethods.GearItem sharp = new MoneyMethods.GearItem("hotbar1", "BLADE", "", null, List.of("Sharpness VI"), List.of("Fabled reforge", "10 Hot Potato Books"));
		MoneyMethods.Result en = new MoneyMethods.Result("e", "E", "", MoneyMethods.Kind.LOOT, "", "", null, "", List.of(tier("Early", 2e6)),
				new MoneyMethods.Guide(List.of(new MoneyMethods.Step("One", "Early", List.of(sharp), List.of(), List.of(new MoneyMethods.Extra("Magical power", "Aim for about 1,000+ at this level")))), null, null), null, List.of());
		Function<Kit, ProfileRate.Rate> kit = k -> ProfileRate.of(en, null, "BLADE"::equals, s -> false, id -> id.equals("ENCHANTMENT_SHARPNESS_6") ? 2e6 : Double.NaN, Map.of(), id -> k);
		check("a plain blade: 1M + 0.6 x 1M", near(kit.apply(Kit.PLAIN).coinsPerHour(), 1.6e6));
		Kit good = Kit.of("\u00a76Fabled Blade \u272a\u272a", List.of("\u00a79Sharpness VI, Critical V", "\u00a77Expertise X 12,345", "a LEGENDARY SWORD a"), false);
		check("enchants, stars and recomb read from the description", good.enchants().equals(Map.of("sharpness", 6, "critical", 5, "expertise", 10)) && good.stars() == 2 && good.recombobulated());
		check("with both on it: the full 2M", near(kit.apply(good).coinsPerHour(), 2e6));
		check("unreadable: counted as the guide's", near(kit.apply(null).coinsPerHour(), 2e6));
		ProfileRate.Upgrade book = kit.apply(Kit.PLAIN).upgrades().get(0);
		check("buy next offers the missing book: +0.2M for 2M", book.enchants().equals(List.of("Sharpness VI")) && near(book.gain(), 0.2e6) && near(book.price(), 2e6));
		ProfileRate.Rate mp = ProfileRate.of(en, null, "BLADE"::equals, s -> false, id -> 1, Map.of("magical_power", 500.0), id -> good);
		check("half the magical power: 1M + (3 + 0.75) / 4.5 x 1M", near(mp.coinsPerHour(), 1e6 + 3.75 / 4.5 * 1e6));
		check("your own stats win over the gear", near(ProfileRate.of(r, tier("Your stats", 7e6), x -> false, s -> false, id -> 1, Map.of()).coinsPerHour(), 7e6));

		// tracked: only the average is known, so early gear is 0.65 of it and nothing goes above it
		Cofl.Task t = task("t", "Combat", 10e6, false, 100, true, null, List.of(new Cofl.Requirement("Combat 40", "skill_level", "combat", 40), new Cofl.Requirement("SkyBlock level 100", "skyblock_level", null, 100)));
		MoneyMethods.Tracked tr = new MoneyMethods.Tracked("t", null, 100, 12, false, null, List.of(), t.requirements(), null);
		MoneyMethods.Result tracked = new MoneyMethods.Result("cofl_t", "T", "Combat", MoneyMethods.Kind.TRACKED, "", "", null, "", List.of(tier(TrackedMethods.AVERAGE, 10e6)),
				new MoneyMethods.Guide(List.of(steps.get(0), steps.get(1), step("Three", "Max", gear("hotbar1", "GOD"))), null, null), null, List.of(), tr);
		ProfileRate.Rate low = ProfileRate.of(tracked, null, Set.of("BLADE", "HAT")::contains, s -> false, id -> 1, Map.of("skill_level:combat", 32.5, "skyblock_level", 120.0));
		check("only an average known: starter gear makes 65% of it", near(low.coinsPerHour(), 6.5e6));
		ProfileRate.Rate top = ProfileRate.of(tracked, null, Set.of("GOD", "CROWN")::contains, s -> false, id -> 1, Map.of());
		check("top gear isn't given a made-up rate", near(top.coinsPerHour(), 10e6) && top.capped());
		check("levels you lack are listed", low.unmet().equals(List.of("Combat 40 (you: 32)")) && top.unmet().isEmpty());
		ProfileRate.Rate none = ProfileRate.of(new MoneyMethods.Result("n", "N", "", MoneyMethods.Kind.TRACKED, "", "", null, "", List.of(tier(TrackedMethods.AVERAGE, 3e6)), null, null, List.of(), tr), null, x -> false, s -> false, id -> 1, Map.of());
		check("no gear list: the average, and it says so", near(none.coinsPerHour(), 3e6) && none.basis().contains("no gear list"));
	}

	/** Every name in the "tracked" part points to something, and every item in the new guides exists. */
	static void references(JsonObject data, String[] a) throws Exception {
		JsonObject t = data.getAsJsonObject("tracked"), setups = data.getAsJsonObject("setups");
		List<String> bad = new ArrayList<>();
		for (String part : List.of("guides", "defaults")) for (Map.Entry<String, JsonElement> e : t.getAsJsonObject(part).entrySet()) if (!setups.has(e.getValue().getAsString())) bad.add(e.toString());
		check("every guide the mapping names exists " + bad, bad.isEmpty());
		if (a.length < 2) return;
		Set<String> ids = new HashSet<>();
		try (ZipFile z = new ZipFile(a[1])) {
			z.stream().map(e -> e.getName()).filter(n -> n.contains("/items/") && n.endsWith(".json")).forEach(n -> ids.add(n.substring(n.lastIndexOf('/') + 1, n.length() - 5)));
		}
		for (String g : List.of("ghost", "flint", "mob_farming", "metal", "copper", "safari", "thyst", "flare", "hoarder", "dive_ghast", "pest", "gemstone")) for (JsonElement s : setups.getAsJsonObject(g).getAsJsonArray("steps"))
			for (Map.Entry<String, JsonElement> e : s.getAsJsonObject().getAsJsonObject("items").entrySet()) {
				String id = e.getValue().getAsJsonObject().get("id").getAsString();
				if (!ids.contains(id)) bad.add(g + " " + e.getKey() + " " + id);
			}
		check("every item in the new guides exists " + bad, bad.isEmpty());
	}

	/** Today's answers from SkyCofl. */
	static void real(MoneyMethods mm, JsonObject data, String[] a) throws Exception {
		List<Cofl.Task> tasks = Cofl.parseTasks(JsonParser.parseString(Files.readString(Path.of(a[2]))));
		Set<String> slugs = new HashSet<>();
		tasks.forEach(t -> slugs.add(t.slug()));
		List<String> gone = new ArrayList<>();
		JsonObject tr = data.getAsJsonObject("tracked");
		tr.getAsJsonObject("attach").entrySet().forEach(e -> { if (!slugs.contains(e.getValue().getAsString())) gone.add(e.toString()); });
		for (String part : List.of("guides", "like", "reports")) tr.getAsJsonObject(part).keySet().forEach(k -> { if (!slugs.contains(k)) gone.add(part + " " + k); });
		check("every SkyCofl name in the mapping exists " + gone, gone.isEmpty());
		Function<String, List<Cofl.Setup>> load = s -> {
			try {
				Path f = Path.of(a[3], s + ".json");
				return Files.exists(f) ? Cofl.parseSetups(JsonParser.parseString(Files.readString(f)).getAsJsonObject()) : List.of();
			} catch (java.io.IOException e) {
				throw new RuntimeException(e);
			}
		};
		List<MoneyMethods.Result> l = TrackedMethods.merge(List.of(), tasks, load, mm, x -> x);
		Map<String, Integer> cats = new TreeMap<>();
		List<String> bare = new ArrayList<>();
		Set<String> ids = new HashSet<>();
		for (MoneyMethods.Result r : l) {
			cats.merge(r.category(), 1, Integer::sum);
			ids.add(r.id());
			if (r.guide() == null) bare.add(r.name());
			ProfileRate.Rate m = ProfileRate.of(r, null, x -> false, s -> false, x -> 1e6, Map.of());
			if (!(m.coinsPerHour() > 0) || m.coinsPerHour() > r.best() + 1) gone.add(r.id() + " " + m.coinsPerHour());
		}
		for (MoneyMethods.Result r : l) if (r.id().equals("cofl_umber-mining")) check("a video's measured rate is listed as a source, with its date", r.sources().get(1).contains("6 Dec 2026") && r.guide().credit().contains("sevyie") && r.guide().steps().get(0).level().equals("Early") && r.guide().steps().get(r.guide().steps().size() - 1).name().equals("Minmax"));
		check("ids are unique", ids.size() == l.size());
		check("every method gives a sane 'My rate' " + gone, gone.isEmpty());
		System.out.println("     " + l.size() + " of " + tasks.size() + " methods shown: " + cats + "; without gear: " + bare + "; few data: " + l.stream().filter(r -> r.tracked().few()).count());
	}
}
