package dev.sbflipper.core;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/** End-to-end test of the core against mock_server.py. Run: java -cp ... dev.sbflipper.core.CoreTest PORT */
public class CoreTest {
	static int failures = 0;

	static void check(boolean ok, String what) {
		System.out.println((ok ? "  PASS " : "  FAIL ") + what);
		if (!ok) failures++;
	}

	static boolean near(double a, double b) {
		return Math.abs(a - b) < 0.01 * Math.max(1, Math.abs(b) / 100);
	}

	public static void main(String[] args) throws Exception {
		int port = Integer.parseInt(args[0]);
		Http.hypixelBase = "http://127.0.0.1:" + port;
		Cofl.base = "";
		Http.neuRepoZip = "http://127.0.0.1:" + port + "/neu.zip";

		System.out.println("== unit");
		check(Fmt.parseCoins("10m") == 10_000_000, "parseCoins 10m");
		check(Fmt.parseCoins("1.5b") == 1_500_000_000, "parseCoins 1.5b");
		check(Fmt.parseCoins("500k") == 500_000, "parseCoins 500k");
		check(Fmt.parseCoins("2,500") == 2500, "parseCoins 2,500");
		check(Fmt.coins(1_234_567).equals("1.2M") && Fmt.coins(950).equals("950") && Fmt.coins(12_500).equals("12.5k"), "coins format");
		Map<String, Double> m = new LinkedHashMap<>();
		Recipes.addToken(m, "INK_SACK-3:32");
		Recipes.addToken(m, "INK_SACK-3:32.0");
		Recipes.addToken(m, "CHEST");
		check(m.get("INK_SACK-3") == 64.0 && m.get("CHEST") == 1.0, "recipe token parsing " + m);
		check(Bazaar.neuToBazaar("INK_SACK-3").equals("INK_SACK:3") && Bazaar.neuToBazaar("SHARPNESS;5").equals("ENCHANTMENT_SHARPNESS_5"), "id conversion");
		check(near(AuctionFlipper.ahFee(500_000), 0.01) && near(AuctionFlipper.ahFee(5_000_000), 0.02)
				&& near(AuctionFlipper.ahFee(50_000_000), 0.03) && near(AuctionFlipper.ahFee(500_000_000), 0.035), "AH fee tiers");

		System.out.println("== end to end");
		Path dir = Files.createTempDirectory("sbflipper");
		FlipConfig cfg = FlipConfig.load(dir.resolve("config.json"));
		check(Files.exists(dir.resolve("config.json")), "config written on first load");
		List<AuctionFlipper.Flip> alerts = new CopyOnWriteArrayList<>();
		List<String> notices = new CopyOnWriteArrayList<>();
		List<String> watchHits = new CopyOnWriteArrayList<>();
		FlipperService svc = new FlipperService(cfg, dir, new FlipperService.Listener() {
			public void onAhFlip(AuctionFlipper.Flip f) { alerts.add(f); }
			public void onNotice(String msg, boolean err) { notices.add((err ? "ERR " : "") + msg); }
			public void onWatchHit(String title, String message, String command, String item, double price) { watchHits.add(title + " | " + message + " | " + command); }
		});
		svc.start();
		svc.setActive(true);
		long t0 = System.currentTimeMillis();
		while (System.currentTimeMillis() - t0 < 60_000) {
			List<String> st = svc.status();
			if (svc.auctionIndex().ready() && !st.get(1).contains("not loaded") && st.get(3).contains("craft") && !st.get(4).contains("not loaded")) break;
			Thread.sleep(250);
		}
		Thread.sleep(500); // let the last revalue finish
		svc.status().forEach(s -> System.out.println("    " + s));
		System.out.println("    notices: " + notices);
		check(svc.auctionIndex().ready(), "auction index ready");
		check(svc.auctionIndex().size() == 18, "18 priceable BIN listings indexed (non-BIN and multi-enchant book skipped): " + svc.auctionIndex().size());
		check(Files.exists(dir.resolve("neu-repo.zip")), "NEU repo cached to disk");

		var bz = svc.bazaarFlips().get();
		bz.forEach(f -> System.out.printf("    BZ %-20s buy %.1f sell %.1f profit %.2f margin %.1f%% /hr %.0f%n", f.id(), f.buyAt(), f.sellAt(), f.profitPerItem(), f.margin() * 100, f.coinsPerHour()));
		var ed = bz.stream().filter(f -> f.id().equals("ENCHANTED_DIAMOND")).findFirst().orElseThrow();
		check(bz.get(0).id().equals("REFINED_DIAMOND") && near(bz.get(0).coinsPerHour(), 20 * bz.get(0).profitPerItem()), "bazaar: expensive item capped by budget (20 affordable)");
		check(bz.stream().noneMatch(f -> List.of("MANIP", "DEAD", "NO_OFFERS", "DIAMOND").contains(f.id())), "bazaar: manipulated/dead/one-sided/sub-1-coin filtered");
		check(near(ed.profitPerItem(), 1399.9 * 0.9875 - 1300.1), "bazaar: profit after 1.25% tax");
		check(near(ed.coinsPerHour(), ed.profitPerItem() * 400_000 / 168.0), "bazaar: coins/hr uses min weekly volume");

		cfg.budget = 1_000_000_000; // Hyperions are ~600M
		cfg.ahMinProfit = cfg.minProfit;
		var ah = svc.auctionFlips().get().flips();
		ah.forEach(f -> System.out.printf("    AH %s %s price %.0f base %.0f upgrades %.0f value %.0f profit %.0f (%.1f%%, %d listings) %s%n", f.listing().uuid(), f.listing().key(), f.listing().price(), f.base(), f.upgradeValue(), f.value(), f.profit(), f.profitPct() * 100, f.listings(), f.upgrades()));
		check(ah.size() == 2, "AH: two flips (cheap AOTE + underpriced upgraded Hyperion): " + ah.size());
		var aote = ah.stream().filter(f -> f.listing().id().equals("ASPECT_OF_THE_END")).findFirst();
		check(aote.isPresent() && aote.get().listing().uuid().equals("a0000000000000000000000000000001") && near(aote.get().profit(), 400_000 * 0.99 - 300_000), "AH: clean AOTE snipe unchanged");
		var hyp = ah.stream().filter(f -> f.listing().id().equals("HYPERION")).findFirst();
		// resale factors: essence stars 50%, recomb 50%, HPB 60%, fuming 40%, enchants 50%, gems 80%, reforges 0
		double stars = 5 * 150 * 2000 * 0.5, recomb = 7_000_000 * 0.5, hpb = 10 * 80_000 * 0.6, fuming = 5 * 1_200_000 * 0.4,
				sharp = 1_500_000 * 0.5, gem = 12_000_000 * 0.8, reforge = 0;
		double ups = stars + recomb + hpb + fuming + sharp + gem + reforge;
		check(hyp.isPresent() && hyp.get().listing().uuid().equals("h0000000000000000000000000000005"), "AH: loaded Hyperion found as upgrade flip");
		check(hyp.isPresent() && near(hyp.get().upgradeValue(), ups), "AH: upgrade value = stars+recomb+HPB+fuming+sharp6+gem (reforge 0) = " + ups);
		check(hyp.isPresent() && near(hyp.get().base(), 600_000_000), "AH: clean base = clean Hyperion 600M");
		check(hyp.isPresent() && near(hyp.get().profit(), (600_000_000 + ups) * 0.965 - 550_000_000), "AH: profit after 3.5% fee");
		check(hyp.isPresent() && hyp.get().upgrades().stream().noneMatch(l -> l.label().contains("Ultimate Wise")), "AH: unpriced upgrade (1 AH listing) counts as 0");
		check(hyp.isPresent() && hyp.get().upgrades().get(0).label().equals("Perfect Sapphire Gem"), "AH: breakdown sorted, gem first");
		var h1 = svc.auctionIndex().listings().stream().filter(l -> l.uuid().equals("h0000000000000000000000000000001")).findFirst().orElseThrow();
		check(near(svc.auctionIndex().upgradeValue(h1), stars), "AH: recomb on an unenchanted sword not counted (only stars)");
		var idx = svc.auctionIndex();
		var rosetta = idx.listings().stream().filter(l -> l.uuid().equals("r0000000000000000000000000000005")).findFirst().orElseThrow();
		double rosettaRaw = 7_000_000 * 0.5 + 2 * 300_000 * 0.5 + 10 * 80_000 * 0.6; // recomb + 2 enchants + HPB; Renowned = 0
		System.out.printf("    Rosetta loaded: on paper %.0f, counted %.0f (networth-style would be ~%.0f)%n", idx.rawUpgradeValue(rosetta), idx.upgradeValue(rosetta),
				7_000_000 * 0.8 + 8_000_000 + 2 * 300_000 * 0.85 + 10 * 80_000);
		check(near(idx.rawUpgradeValue(rosetta), rosettaRaw), "AH: Rosetta's Boots parts valued at resale rates (Renowned reforge = 0): " + rosettaRaw);
		check(near(idx.upgradeValue(rosetta), 75_000), "AH: upgrades capped at +50% of the cheapest boots (150k -> 75k)");
		check(ah.stream().noneMatch(f -> f.listing().id().equals("ROSETTA_BOOTS")), "AH: 2M loaded Rosetta's Boots is not a 14M flip");
		check(near(idx.stats().get("ROSETTA_BOOTS").baseLow(), 150_000 - 0) && idx.stats().get("ROSETTA_BOOTS").count() == 5, "AH: clean boots price stays 150k");
		java.nio.file.Path dbg = java.nio.file.Files.createTempFile("debug", ".txt");
		int dn = svc.debugDump("rosetta", dbg).get();
		String dump = java.nio.file.Files.readString(dbg);
		System.out.println(dump.lines().limit(14).map(l -> "    | " + l).collect(java.util.stream.Collectors.joining("\n")));
		check(dn == 5 && dump.contains("counted 75.0k") && dump.contains("KEY ROSETTA_BOOTS"), "debug dump lists the boots with their breakdown");
		var keys = svc.auctionIndex().stats().keySet();
		System.out.println("    keys: " + keys);
		check(keys.contains("PET:ENDER_DRAGON:LEGENDARY:100") && keys.contains("PET:ENDER_DRAGON:LEGENDARY:low"), "AH: pets bucketed by level");
		check(svc.auctionIndex().stats().get("HYPERION").count() == 5, "AH: all Hyperions share one clean key");
		check(keys.contains("ENCHANTED_BOOK:ultimate_wise:5"), "AH: single-enchant book key");
		cfg.upgradeValueFactor = 0.5;
		var cautious = svc.auctionFlips().get().flips();
		check(cautious.stream().noneMatch(f -> f.listing().id().equals("HYPERION")), "AH: upgradefactor 0.5 drops the upgrade-based flip");
		cfg.upgradeValueFactor = 1.0;

		var crafts = svc.craftFlips().get();
		crafts.stream().limit(6).forEach(f -> System.out.printf("    CRAFT %-22s cost %.0f rev %.0f profit %.1f batch %d -> %.0f via %s | %s%n", f.recipe().output(), f.cost(), f.revenue(), f.profit(), f.batch(), f.batchProfit(), f.sellTo(), f.breakdown()));
		var cocoa = crafts.stream().filter(f -> f.recipe().output().equals("ENCHANTED_COCOA")).findFirst();
		check(cocoa.isPresent() && near(cocoa.get().cost(), 160 * 2.1), "craft: Enchanted Cocoa costs 160 x 2.1");
		check(cocoa.isPresent() && cocoa.get().batch() == 14285, "craft: batch capped at ~1 day of output volume");
		check(crafts.stream().anyMatch(f -> f.recipe().output().equals("ENCHANTED_DIAMOND")), "craft: Enchanted Diamond found");
		check(cocoa.isPresent() && cocoa.get().recipe().requirement() != null && cocoa.get().recipe().requirement().contains("Cocoa"), "craft: collection requirement carried: " + cocoa.map(f -> f.recipe().requirement()).orElse(null));

		var forges = svc.forgeFlips().get();
		forges.forEach(f -> System.out.printf("    FORGE %s profit %.0f per hour %.0f (%s)%n", f.recipe().output(), f.profit(), f.profitPerHour(), Fmt.duration(f.recipe().durationSeconds())));
		check(forges.size() == 1 && forges.get(0).recipe().output().equals("REFINED_DIAMOND"), "forge: Refined Diamond found");
		check(!forges.isEmpty() && near(forges.get(0).profit(), 499_999.9 * 0.9875 - 2 * 200_000.1), "forge: profit");

		var npc = svc.npcShopFlips().get();
		npc.forEach(f -> System.out.printf("    NPC %s from %s profit %.2f batch %d -> %.0f%n", f.recipe().output(), f.recipe().requirement(), f.profit(), f.batch(), f.batchProfit()));
		check(npc.stream().anyMatch(f -> f.recipe().output().equals("SAND")) && npc.stream().allMatch(f -> f.recipe().output().equals("SAND") || f.recipe().output().equals("ROSETTA_BOOTS")), "npc shop: sand flips found (plus Rosetta boots from the fixture)");

		var b2n = svc.bazaarToNpcFlips().get();
		b2n.forEach(f -> System.out.printf("    BZ->NPC %s buy %.1f npc %.1f /day %.0f%n", f.bazaarId(), f.buyAt(), f.npcPrice(), f.dailyProfit()));
		check(b2n.size() == 1 && b2n.get(0).bazaarId().equals("INK_SACK:3") && near(b2n.get(0).dailyProfit(), 0.9 * 3_000_000 / 7.0), "bazaar->npc: cocoa");
		check(svc.name("INK_SACK:3").equals("Cocoa Beans") && svc.name("ENCHANTED_COCOA").equals("Enchanted Cocoa Beans"), "names: " + svc.name("ENCHANTED_COCOA"));

		System.out.println("== mayor, search, sell hints, history");
		check(svc.mayor().equals("Diana") && AuctionFlipper.claimTaxMultiplier == 1, "mayor read from the election endpoint: " + svc.mayor());
		var found = svc.search("aspect").get();
		check(!found.isEmpty() && found.get(0).id().equals("ASPECT_OF_THE_END") && !found.get(0).bazaar() && found.get(0).listings() == 5, "search finds AOTE on the AH: " + found);
		var dia = svc.search("enchanted dia").get();
		check(dia.stream().anyMatch(r -> r.id().equals("ENCHANTED_DIAMOND") && r.bazaar() && near(r.buy(), 1400)), "search finds Enchanted Diamond on the bazaar");
		var hintAh = svc.sellHint("Aspect of the End");
		check(hintAh != null && hintAh.market().equals("AH") && near(hintAh.listAt(), 299_999), "sell hint: lowest BIN minus 1 = " + (hintAh == null ? null : hintAh.listAt()));
		var hintBz = svc.sellHint("Enchanted Diamond");
		check(hintBz != null && hintBz.market().equals("BZ") && near(hintBz.listAt(), 1399.9), "sell hint: bazaar offer just under the lowest");
		check(svc.history().bzSellAvg("ENCHANTED_DIAMOND", 24, System.currentTimeMillis()) > 0, "bazaar prices recorded in history");

		System.out.println("== orders and watchlist");
		svc.onChat("[Bazaar] Buy Order Setup! 64x Enchanted Diamond for 83,206 coins.");
		check(svc.orders().orders().size() == 1, "order tracked from chat");
		svc.addWatch("Aspect of the End", "ASPECT_OF_THE_END", false, 250_000);
		svc.addWatch("Enchanted Diamond", "ENCHANTED_DIAMOND", true, 1500);
		check(cfg.watchlist.size() == 2 && Files.readString(dir.resolve("config.json")).contains("Enchanted Diamond"), "watchlist saved to config");

		System.out.println("== snipe alert");
		cfg.snipeMinProfit = 50_000; // this snipe makes ~97k; the 100k default would (rightly) skip it
		HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/add_listing")).POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
		svc.refreshNow();
		t0 = System.currentTimeMillis();
		while (alerts.isEmpty() && System.currentTimeMillis() - t0 < 15_000) Thread.sleep(200);
		alerts.forEach(f -> System.out.printf("    ALERT %s price %.0f value %.0f profit %.0f%n", f.listing().uuid(), f.listing().price(), f.value(), f.profit()));
		check(alerts.size() == 1 && alerts.get(0).listing().uuid().equals("a00000000000000000000000000000ff"), "alert fired once for the new 200k AOTE");
		check(!alerts.isEmpty() && near(alerts.get(0).value(), 300_000), "alert: value = next lowest (300k)");
		check(svc.auctionIndex().size() == 18, "ended auction removed, new one added: " + svc.auctionIndex().size());
		check(svc.auctionIndex().salesCount("ASPECT_OF_THE_END") == 1, "BIN sale recorded from auctions_ended");
		Thread.sleep(500);
		watchHits.forEach(w -> System.out.println("    WATCH " + w));
		check(watchHits.stream().anyMatch(w -> w.contains("Aspect of the End") && w.contains("viewauction a00000000000000000000000000000ff")), "AH watch hit for the new 200k listing");
		check(watchHits.stream().anyMatch(w -> w.contains("Enchanted Diamond") && w.contains("bz Enchanted Diamond")), "bazaar watch hit (sell offer 1.4k <= 1.5k target)");
		check(svc.orders().orders().get(0).status == OrderTracker.Status.TOP, "your 1,300.1 buy order is the top one");
		svc.refreshNow();
		Thread.sleep(3000);
		check(alerts.size() == 1, "no duplicate alert on next poll");

		svc.stop();
		System.out.println(failures == 0 ? "ALL PASSED" : failures + " FAILED");
		System.exit(failures == 0 ? 0 : 1);
	}
}
