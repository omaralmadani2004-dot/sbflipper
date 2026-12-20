package dev.sbflipper.core;

import com.google.gson.JsonParser;
import java.nio.file.*;
import java.util.*;

/** Money Making v2: farming / gems / loot tables / Diana / shards / guides against hand-worked numbers. */
public class MoneyTest {
	static int fails;
	static void check(boolean ok, String what) { System.out.println((ok ? "ok   " : "FAIL ") + what); if (!ok) fails++; }
	static boolean near(double a, double b) { return Math.abs(a - b) <= Math.max(1e-6, Math.abs(b) * 1e-9); }
	static AuctionIndex.KeyStats stats(String key, double[] prices, int count) {
		AuctionIndex.Listing l = new AuctionIndex.Listing("u0", key, key, key, "RARE", prices[0], 0, 0, 1, List.of());
		String[] ids = new String[prices.length];
		java.util.Arrays.fill(ids, "u");
		return new AuctionIndex.KeyStats(key, l, l, prices[0], prices.length > 1 ? prices[1] : prices[0], count, prices, ids);
	}

	static Bazaar.Product bz(String id, double buyOrder, double weekly) { return new Bazaar.Product(id, buyOrder, buyOrder * 1.01, weekly, weekly, 10, 10); }

	public static void main(String[] a) throws Exception {
		MoneyMethods mm = new MoneyMethods(JsonParser.parseString(Files.readString(Path.of(a[0]))).getAsJsonObject());
		double tax = 0.0125;
		Map<String, Bazaar.Product> p = new HashMap<>();
		p.put("ENCHANTED_CARROT", bz("ENCHANTED_CARROT", 800, 1e9));     // deep market: everything sells at 5/carrot
		p.put("ROUGH_RUBY_GEM", bz("ROUGH_RUBY_GEM", 3, 1e9));
		p.put("FLAWED_RUBY_GEM", bz("FLAWED_RUBY_GEM", 400, 1e9));
		p.put("ENCHANTED_POTATO", bz("ENCHANTED_POTATO", 800, 168 * 400));  // thin: 400/hr, a quarter = 100/hr = 16,000 potatoes
		p.put("GLOSSY_GEMSTONE", bz("GLOSSY_GEMSTONE", 1_000_000, 1e9));
		p.put("SHARD_PACKMASTER", bz("SHARD_PACKMASTER", 40_000, 1e6));
		p.put("REVENANT_FLESH", bz("REVENANT_FLESH", 10, 1e9));
		p.put("ENCHANTMENT_SMITE_6", bz("ENCHANTMENT_SMITE_6", 1_000_000, 1e6));
		p.put("GRIFFIN_FEATHER", bz("GRIFFIN_FEATHER", 1000, 1e9));
		p.put("SHARD_TITANOBOA", bz("SHARD_TITANOBOA", 50_000, 1e6));
		p.put("SHARD_GROVE", bz("SHARD_GROVE", 100, 1e6));
		Bazaar bazaar = new Bazaar(p, System.currentTimeMillis());
		List<Recipes.Recipe> rs = new ArrayList<>();
		rs.add(new Recipes.Recipe(Recipes.Type.CRAFT, "ENCHANTED_CARROT", 1, Map.of("CARROT_ITEM", 160.0), 0, null, "x"));
		rs.add(new Recipes.Recipe(Recipes.Type.CRAFT, "ENCHANTED_POTATO", 1, Map.of("POTATO_ITEM", 160.0), 0, null, "x"));
		rs.add(new Recipes.Recipe(Recipes.Type.CRAFT, "FLAWED_RUBY_GEM", 1, Map.of("ROUGH_RUBY_GEM", 80.0), 0, null, "x"));
		Map<String, Recipes.MobDrops> mobs = new HashMap<>();
		mobs.put("REVENANT_HORROR_5_BOSS", new Recipes.MobDrops("REVENANT_HORROR_5_BOSS", "Revenant Horror V", List.of(
				new Recipes.Drop("REVENANT_FLESH", 32, 64, 1.0), new Recipes.Drop("SMITE;6", 1, 1, 0.0025))));
		mobs.put("SVEN_PACKMASTER_4_BOSS", new Recipes.MobDrops("SVEN_PACKMASTER_4_BOSS", "Sven IV", List.of(new Recipes.Drop("REVENANT_FLESH", 1, 1, 1.0))));
		mobs.put("SVEN_PACKMASTER_5_BOSS", new Recipes.MobDrops("SVEN_PACKMASTER_5_BOSS", "Sven V", List.of(new Recipes.Drop("ATTRIBUTE_SHARD_FRAGMENT_EXTRACT;1", 1, 1, 0.5))));
		mobs.put("MINOS_INQUISITOR_MONSTER", new Recipes.MobDrops("MINOS_INQUISITOR_MONSTER", "Inquisitor", List.of(new Recipes.Drop("SMITE;6", 1, 1, 0.02))));
		Map<String, String> itemNames = new HashMap<>(Map.of("ATTRIBUTE_SHARD_FRAGMENT_EXTRACT;1", "Packmaster Shard"));
		Recipes recipes = new Recipes(rs, itemNames, new HashMap<>(), mobs, new HashMap<>());
		MoneyMethods.Pricer pricer = new MoneyMethods.Pricer(bazaar, null, recipes, tax);

		List<MoneyMethods.Result> all = mm.compute(pricer, mobs, "Diana");
		MoneyMethods.Result carrot = all.stream().filter(r -> r.id().equals("farm_carrot")).findFirst().orElseThrow();
		double blocks = 20 * 3600 * 0.85;
		double drops = blocks * 3 * (1800 + 100) / 100.0 - blocks;
		check(near(carrot.tier("Late").coinsPerHour(), drops * 800 * (1 - tax) / 160), "carrot Late (1800 FF, 85% uptime, deep market): " + Fmt.coins(carrot.tier("Late").coinsPerHour()) + "/hr");

		MoneyMethods.Result potato = all.stream().filter(r -> r.id().equals("farm_potato")).findFirst().orElseThrow();
		double pd = blocks * 3 * 19 - blocks;
		double cap = 168 * 400 / 168.0 * 0.25 * 160; // raw potatoes/hr the thin market takes
		double expectPotato = cap * 800 * (1 - tax) / 160 + (pd - cap) * 3;
		check(near(potato.tier("Late").coinsPerHour(), expectPotato), "thin market: only " + (long) cap + " potatoes/hr at the enchanted price, rest at NPC 3: " + Fmt.coins(expectPotato));

		MoneyMethods.Result ruby = all.stream().filter(r -> r.id().equals("gem_ruby")).findFirst().orElseThrow();
		int ticks = MoneyMethods.ticksToBreak(2500, 9000);
		double rolls = 72000.0 / ticks * 0.5 * 4 * 20;
		check(near(ruby.tier("Late").coinsPerHour(), rolls * 0.72 * (400 * (1 - tax) / 80) + rolls * 0.28 * 400 * (1 - tax) + 72000.0 / ticks * 0.5 * 0.0035 * 1_000_000 * (1 - tax)), "ruby Late matches the mining formula");

		MoneyMethods.Result rev = all.stream().filter(r -> r.id().equals("slayer_revenant")).findFirst().orElseThrow();
		double fleshEv = 48 * 10 * (1 - tax), smiteEv = 0.0025 * (1 + 160 / 100.0) * 1_000_000 * (1 - tax);
		double revExpect = 120 * (fleshEv + smiteEv - 100_000);
		check(near(rev.tier("Late").coinsPerHour(), revExpect), "Revenant Late: 120/hr x (flesh + Smite VI with 160 MF - 100k spawn), a loss shows as negative = " + Fmt.coins(revExpect));
		check(rev.tier("Late").breakdown().stream().anyMatch(l -> l.startsWith("Spawn cost")), "spawn cost shown in the breakdown");
		MoneyMethods.TierResult myRev = mm.lootCustom("slayer_revenant", 50, 300, pricer, mobs);
		check(near(myRev.coinsPerHour(), 50 * (fleshEv + 0.0025 * 4 * 1_000_000 * (1 - tax) - 100_000)), "your pace and magic find for a slayer");

		MoneyMethods.Result sven = all.stream().filter(r -> r.id().equals("slayer_sven")).findFirst().orElseThrow();
		check(near(sven.tier("Mid").coinsPerHour(), 85 * (10 * (1 - tax) - 50_000)) && sven.tier("Mid").stats().contains("Tier IV"), "Sven Mid farms Tier IV at 50k each");
		check(near(sven.tier("Max").coinsPerHour(), 145 * (0.5 * 40_000 * (1 - tax) - 100_000)) && sven.tier("Max").stats().contains("Tier V"), "Sven Max farms Tier V at 100k; a dropped shard gets its bazaar price");

		MoneyMethods.Result diana = all.stream().filter(r -> r.id().equals("diana")).findFirst().orElseThrow();
		double inqShare = 0.75 * 75 / 5780.0;
		double inq = inqShare * 0.02 * (1 + 300 / 100.0) * 1_000_000 * (1 - tax);
		double treasure = 0.25 * (2020 * 1000 * (1 - tax) + 500 * 10_000 + 200 * 25_000 + 100 * 50_000 + 50 * 100_000 + 25 * 250_000 + 15 * 500_000 + 10 * 1_000_000) / 3220.0;
		check(near(diana.tier("Late").coinsPerHour(), 300 * (inq + treasure)), "Diana Late: 300 burrows x (75% mobs by weight + 25% Deific treasure) = " + Fmt.coins(300 * (inq + treasure)));
		check(diana.note().startsWith("Active now"), "Diana marked active when she's mayor");
		MoneyMethods.Result dianaOff = mm.compute(pricer, mobs, "Paul").stream().filter(r -> r.id().equals("diana")).findFirst().orElseThrow();
		check(dianaOff.note().startsWith("Only while Diana is mayor (now: Paul)"), "Diana marked inactive otherwise");

		MoneyMethods.Result shards = all.stream().filter(r -> r.kind() == MoneyMethods.Kind.SHARDS).findFirst().orElseThrow();
		check(shards.tiers().size() == 3 && shards.tiers().get(0).name().contains("Titanoboa") && near(shards.tiers().get(0).coinsPerHour(), 50_000 * (1 - tax)), "shards: most valuable first, live price");
		MoneyMethods.Result shards60 = mm.shardMethod(mm.shardsData(), pricer, 60);
		check(near(shards60.tiers().get(0).coinsPerHour(), 60 * 50_000 * (1 - tax)), "shards: your shards/hr x price");

		MoneyMethods.Guide g = carrot.guide();
		check(g != null && g.steps().size() == 4 && g.steps().get(0).name().equals("Haymaker"), "farming guide has 4 steps");
		MoneyMethods.Step late = g.steps().get(2);
		check(late.items().stream().anyMatch(i -> i.id().equals("FERMENTO_HELMET")) && late.items().stream().anyMatch(i -> i.id().equals("THEORETICAL_HOE_CARROT_3"))
				&& late.items().stream().anyMatch(i -> i.id().equals("ELEPHANT;4")), "steps build on each other; the crop's own tool and pet fill in");
		MoneyMethods.Result mush = all.stream().filter(r -> r.id().equals("farm_mushroom")).findFirst().orElseThrow();
		check(mush.guide().steps().get(1).items().stream().anyMatch(i -> i.id().equals("MOOSHROOM_COW;4") && i.slot().equals("pet")), "mushroom guide uses the Mooshroom Cow");
		MoneyMethods.Guide dg = diana.guide();
		check(dg.credit() != null && dg.credit().contains("worldcraft_uwu") && dg.goal().startsWith("Minotaurs in 2 hits")
				&& dg.steps().get(1).items().stream().anyMatch(i -> i.id().equals("CROWN_OF_AVARICE") && i.enchants().contains("Growth VII")), "Diana guide steps, goal and credit");

		// every step of every method tells you what goes in each slot, and what else you need
		List<String> slots = List.of("helmet", "chestplate", "leggings", "boots", "necklace", "cloak", "belt", "gloves", "pet", "pet2", "hotbar1", "hotbar2", "hotbar3", "hotbar4");
		List<String> gaps = new ArrayList<>();
		int steps = 0;
		for (MoneyMethods.Result r : all) {
			if (r.sources().isEmpty()) gaps.add(r.id() + ": no sources");
			if (r.guide() == null) { gaps.add(r.id() + ": no guide"); continue; }
			for (MoneyMethods.Step st : r.guide().steps()) {
				steps++;
				for (String slot : slots) {
					if (st.items().stream().filter(i -> i.slot().equals(slot) && !i.id().contains("{") && i.why() != null).count() != 1) gaps.add(r.id() + " / " + st.name() + ": " + slot);
				}
				if (st.extras().isEmpty() || st.tasks().isEmpty()) gaps.add(r.id() + " / " + st.name() + ": no extras or tasks");
				if (r.kind() != MoneyMethods.Kind.SHARDS && r.kind() != MoneyMethods.Kind.ESTIMATE && r.tier(st.level()) == null) gaps.add(r.id() + " / " + st.name() + ": no coins/hr for " + st.level());
			}
		}
		check(gaps.isEmpty(), "all 14 slots, extras, tasks, sources and a rate in each of " + steps + " steps " + gaps);
		check(rev.source().contains("SkyCofl") && rev.sources().stream().anyMatch(s -> s.contains("Foul Flesh")), "Revenant says where its pace comes from");
		check(diana.source().contains("assumption"), "a pace nobody has published is called an assumption");
		check(near(mm.lootCustom("slayer_inferno", 1, 0, pricer, mobs).coinsPerHour(), -150_000), "Tier IV blazes cost 150k to spawn");

		long kinds = all.stream().map(MoneyMethods.Result::kind).distinct().count();
		check(kinds == 5 && all.size() == 13 + 12 + 8 + 1 + 8, "5 kinds: 13 crops, 12 gems, 8 loot methods, shards, 8 guide methods (" + all.size() + ")");
		check(all.stream().allMatch(r -> r.guide() != null), "every method has a gear guide");
		check(MoneyMethods.Pricer.ahKey("ZOMBIE_SLAYER_RUNE;1").equals("RUNE:ZOMBIE_SLAYER:1") && MoneyMethods.Pricer.ahKey("SMITE;6").equals("ENCHANTED_BOOK:smite:6"), "rune and book AH keys");

		Map<String, Double> tab = MoneyMethods.parseTabStats(List.of(" Farming Fortune: \u2618 1,234", " Magic Find: \u272f312", "Speed: 400"));
		check(tab.get("Farming Fortune") == 1234 && tab.get("Magic Find") == 312 && tab.size() == 2, "tab list stats parsed: " + tab);
		// AH-only loot needs proof: real sales, or 3 of the lowest listings close together
		Map<String, AuctionIndex.KeyStats> ah = new HashMap<>();
		ah.put("LONE_ASK", stats("LONE_ASK", new double[]{50_000_000, 400_000_000, 900_000_000}, 3));
		ah.put("CLUSTER", stats("CLUSTER", new double[]{1_000_000, 1_100_000, 1_200_000, 5_000_000}, 4));
		ah.put("SOLD", stats("SOLD", new double[]{3_000_000, 9_000_000, 20_000_000}, 3));
		ah.put("MAGMA_FISH_DIAMOND", stats("MAGMA_FISH_DIAMOND", new double[]{900_000_000, 950_000_000, 990_000_000}, 3));
		Map<String, Bazaar.Product> bzp = new HashMap<>(p);
		bzp.put("MAGMA_FISH", bz("MAGMA_FISH", 60, 1e9));
		List<Recipes.Recipe> magma = List.of(new Recipes.Recipe(Recipes.Type.CRAFT, "MAGMA_FISH_SILVER", 1, Map.of("MAGMA_FISH", 20.0), 0, null, "x"),
				new Recipes.Recipe(Recipes.Type.CRAFT, "MAGMA_FISH_GOLD", 1, Map.of("MAGMA_FISH_SILVER", 20.0), 0, null, "x"),
				new Recipes.Recipe(Recipes.Type.CRAFT, "MAGMA_FISH_DIAMOND", 1, Map.of("MAGMA_FISH_GOLD", 20.0), 0, null, "x"));
		Recipes magmaRecipes = new Recipes(magma, new HashMap<>(), new HashMap<>(), new HashMap<>(), new HashMap<>());
		MoneyMethods.Pricer ahp = new MoneyMethods.Pricer(new Bazaar(bzp, 0), null, magmaRecipes, tax, ah, 3, k -> k.equals("SOLD") ? 2_500_000 : Double.NaN);
		check(Double.isNaN(ahp.ahValue("LONE_ASK")) && ahp.loot("LONE_ASK") == 0, "a lone 50M ask with no sales isn't a price (Pufferfish Mask case)");
		check(ahp.ahValue("CLUSTER") == 1_000_000, "3 listings within 25% count: cheapest 1M");
		check(ahp.ahValue("SOLD") == 2_500_000, "real sales win: median 2.5M");
		check(ahp.unit("MAGMA_FISH", 0) < 100, "compressing never assumes an AH ask for a rarer form (Magmafish stays a bazaar price)");
		System.out.println(fails == 0 ? "ALL PASSED" : fails + " FAILED");
		System.exit(fails == 0 ? 0 : 1);
	}
}
