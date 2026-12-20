package dev.sbflipper.core;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/** SkyCofl: what is sent, how answers are read, and that flips are never worth more than the median sale. */
public class CoflTest {
	static int failed;

	static void check(String what, boolean ok) {
		System.out.println((ok ? "ok   " : "FAIL ") + what);
		if (!ok) failed++;
	}

	/** An auction's item data: {i:[{id:"<name>"}]}. */
	static byte[] item(String id, int count) throws Exception {
		ByteArrayOutputStream b = new ByteArrayOutputStream();
		try (DataOutputStream out = new DataOutputStream(new GZIPOutputStream(b))) {
			out.write(new byte[]{10, 0, 0, 9, 0, 1, 'i', 10});
			out.writeInt(count);
			for (int i = 0; i < count; i++) {
				out.write(8);
				out.writeUTF("id");
				out.writeUTF(id);
				out.write(0);
			}
			out.write(0);
		}
		return b.toByteArray();
	}

	static AuctionIndex.Listing listing(String uuid, double price, byte[] nbt) {
		return new AuctionIndex.Listing(uuid, "EMERALD_CHESTPLATE", "EMERALD_CHESTPLATE", "Emerald Chestplate", "RARE", price, 0, 0, 1, List.of(), nbt);
	}

	public static void main(String[] a) throws Exception {
		Map<String, String> answers = new ConcurrentHashMap<>();
		AtomicInteger status = new AtomicInteger(200), calls = new AtomicInteger();
		StringBuffer sent = new StringBuffer();
		HttpServer srv = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		srv.createContext("/", ex -> {
			calls.incrementAndGet();
			sent.setLength(0);
			sent.append(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
			String body = answers.get(ex.getRequestURI().getPath());
			int code = status.get() != 200 ? status.get() : body == null ? 404 : 200;
			byte[] out = (body == null ? "{}" : body).getBytes(StandardCharsets.UTF_8);
			ex.sendResponseHeaders(code, out.length);
			ex.getResponseBody().write(out);
			ex.close();
		});
		srv.start();
		Cofl.base = "http://127.0.0.1:" + srv.getAddress().getPort();
		Cofl.spacingMs = 0;
		Cofl cofl = new Cofl();

		// ---- pricing exact auctions
		answers.put("/price/nbt", "[{\"median\":1500000,\"lbin\":1600000,\"volume\":3.5},{\"median\":0,\"lbin\":0,\"volume\":0}]");
		Map<String, Cofl.Estimate> est = cofl.estimate(List.of(listing("a", 1e6, item("ONE", 1)), listing("bad", 1e6, new byte[]{1, 2, 3}), listing("two", 1e6, item("X", 2)), listing("b", 1e6, item("LAST", 1)), listing("none", 1e6, null)));
		check("priced the two readable items, under their own ids", est.size() == 2 && est.get("a").median() == 1_500_000 && est.get("a").perDay() == 3.5 && !est.get("b").known());
		JsonObject body = JsonParser.parseString(sent.toString()).getAsJsonObject();
		byte[] raw = new GZIPInputStream(new ByteArrayInputStream(Base64.getDecoder().decode(body.get("fullInventoryNbt").getAsString()))).readAllBytes();
		String text = new String(raw, StandardCharsets.ISO_8859_1);
		check("one list with both items in order", raw[8 + 3] == 2 && text.indexOf("ONE") > 0 && text.indexOf("LAST") > text.indexOf("ONE") && raw[raw.length - 1] == 0);
		check("nothing else is sent", body.size() == 2 && body.get("chestName").getAsString().isEmpty() && !sent.toString().contains("Emerald"));
		answers.put("/price/nbt", "[{\"median\":1500000}]");
		boolean threw = false;
		try {
			cofl.estimate(List.of(listing("a", 1e6, item("ONE", 1)), listing("b", 1e6, item("LAST", 1))));
		} catch (java.io.IOException e) {
			threw = true;
		}
		check("a short answer isn't matched to the wrong items", threw);

		// ---- the flip itself
		FlipConfig cfg = new FlipConfig();
		cfg.minListings = 3;
		cfg.minProfit = 0;
		cfg.minAhProfitPercent = 0;
		AuctionIndex.Listing l = listing("a", 1_000_000, null);
		AuctionIndex.KeyStats ks = new AuctionIndex.KeyStats("EMERALD_CHESTPLATE", l, l, 1_000_000, 2_900_000, 5,
				new double[]{1_000_000, 2_900_000, 2_950_000, 3_000_000}, new String[]{"a", "x", "y", "z"});
		long now = System.currentTimeMillis();
		AuctionFlipper.Flip own = AuctionFlipper.evaluate(l, ks, Double.NaN, 0, null, cfg, null, now, 0, null);
		check("without SkyCofl: the next listings", own != null && own.value() == 2_900_000 && own.evidence().equals("listings") && !own.checked());
		AuctionFlipper.Flip capped = AuctionFlipper.evaluate(l, ks, Double.NaN, 500_000, null, cfg, null, now, 0, new Cofl.Estimate(1_500_000, 0, 4, now));
		check("never above the median sale", capped != null && capped.value() == 1_500_000 && capped.evidence().equals("skycofl") && capped.checked());
		check("its parts still add up", capped != null && Math.abs(capped.base() + capped.upgradeValue() - capped.value()) < 1);
		AuctionFlipper.Flip higher = AuctionFlipper.evaluate(l, ks, Double.NaN, 0, null, cfg, null, now, 0, new Cofl.Estimate(9_000_000, 0, 4, now));
		check("a higher median doesn't raise our value", higher != null && higher.value() == 2_900_000 && higher.checked() && higher.evidence().equals("listings"));
		check("not a flip when the median is at the price", AuctionFlipper.evaluate(l, ks, Double.NaN, 0, null, cfg, null, now, 0, new Cofl.Estimate(1_000_000, 0, 4, now)) == null);
		AuctionFlipper.Flip unknown = AuctionFlipper.evaluate(l, ks, Double.NaN, 0, null, cfg, null, now, 0, new Cofl.Estimate(0, 0, 0, now));
		check("no known median: our own value, marked unchecked", unknown != null && unknown.value() == 2_900_000 && !unknown.checked());
		AuctionFlipper.Flip speed = AuctionFlipper.evaluate(l, ks, Double.NaN, 0, null, cfg, new PriceHistory(), now, 0, new Cofl.Estimate(2_000_000, 0, 4, now));
		check("sell speed from SkyCofl until we have our own", speed != null && speed.salesPerDay() == 4);

		// ---- crafts
		answers.put("/craft/profit", "[{\"itemId\":\"EMERALD_CHESTPLATE\",\"sellPrice\":3000000,\"median\":1500000,\"volume\":12},{\"itemId\":\"NO_SALES\",\"sellPrice\":5,\"median\":0,\"volume\":0}]");
		answers.put("/flip/forge", "[{\"craftData\":{\"itemId\":\"UMBER_KEY\",\"sellPrice\":3694005,\"median\":3685096,\"volume\":484},\"duration\":30}]");
		cofl.loadMarkets();
		check("craft and forge outputs", cofl.market("EMERALD_CHESTPLATE").median() == 1_500_000 && cofl.market("UMBER_KEY").perDay() == 484 && cofl.market("NO_SALES") == null && cofl.market(null) == null);
		Map<String, AuctionIndex.KeyStats> stats = Map.of("EMERALD_CHESTPLATE", new AuctionIndex.KeyStats("EMERALD_CHESTPLATE", listing("x", 2_900_000, null), l, 2_900_000, 3_000_000, 5));
		double was = new PriceBook(null, stats, null, cfg).value("EMERALD_CHESTPLATE").value(), is = new PriceBook(null, stats, null, cfg, cofl::market).value("EMERALD_CHESTPLATE").value();
		check("a craft sells for the median, not the lowest ask", was > 2_800_000 && is < 1_500_000 && is > 1_400_000);
		check("craft sell speed", new PriceBook(null, stats, null, cfg, cofl::market).salesPerDay("EMERALD_CHESTPLATE") == 12 && Double.isNaN(new PriceBook(null, stats, null, cfg).salesPerDay("EMERALD_CHESTPLATE")));

		answers.put("/item/price/RARE_BOOTS", "{\"median\":700000,\"min\":500000,\"volume\":3}");
		cofl.loadMarket("RARE_BOOTS");
		int before = calls.get();
		cofl.loadMarket("RARE_BOOTS");
		cofl.loadMarket("UMBER_KEY");
		cofl.loadMarket("../x");
		check("one item, asked once", cofl.market("RARE_BOOTS").median() == 700_000 && calls.get() == before);

		// ---- bazaar
		answers.put("/flip/bazaar/spread", "[{\"flip\":{\"itemTag\":\"BAD\",\"estimatedBuyFillSeconds\":60,\"estimatedSellFillSeconds\":120},\"isManipulated\":true},{\"flip\":{\"itemTag\":\"GOOD\"},\"isManipulated\":false},{\"itemName\":\"broken\"}]");
		cofl.loadSpreads();
		check("manipulated items", cofl.manipulated().equals(java.util.Set.of("BAD")) && cofl.spread("BAD").sellSeconds() == 120);
		Bazaar.Product p = new Bazaar.Product("BAD", 100, 130, 1e6, 1e6, 5, 5);
		Bazaar bz = new Bazaar(Map.of("BAD", p), now);
		cfg.hideSpikes = true;
		check("hidden like a price spike", BazaarFlipper.find(bz, cfg).size() == 1 && BazaarFlipper.find(bz, cfg, null, x -> x, cofl.manipulated()).isEmpty());
		cfg.hideSpikes = false;
		check("or marked when you show spikes", BazaarFlipper.find(bz, cfg, null, x -> x, cofl.manipulated()).get(0).spike());

		// ---- methods
		answers.put("/tasks", """
				[{"slug":"ghost-the-mist","name":"Ghost (The Mist)","category":"Mob Farming","description":"x","type":"active","coinsPerHour":25100000,"source":"global",
				"communityTrackedHours":73.4,"contributors":93,"where":"The Mist","island":"Dwarven Mines","steps":[{"number":1,"text":"Go"}],
				"drops":[{"itemTag":"SORROW","itemName":"Sorrow","ratePerHour":8,"priceEach":500000,"contributionPerHour":4300000},{"itemTag":"PLASMA","itemName":"Plasma","ratePerHour":30,"priceEach":400000,"contributionPerHour":12000000}],
				"requirements":[{"label":"Heart of the Mountain 1","kind":"hotm_tier","key":null,"target":1}],"available":true},
				{"slug":"../bad","name":"Bad"},{"name":"no slug"},{"slug":"odd","name":"Odd","drops":[5]},
				{"slug":"small","name":"Small","category":null,"coinsPerHour":null,"drops":null,"requirements":null,"requiredEvent":"Jerry's Workshop"}]""");
		Path cache = Files.createTempDirectory("cofl").resolve("tasks.json");
		cofl.loadTasks(cache);
		check("methods, odd ones skipped", cofl.tasks().size() == 2);
		Cofl.Task g = cofl.tasks().get(0);
		check("rate, hours, place", g.coinsPerHour() == 25_100_000 && g.hours() == 73.4 && g.players() == 93 && g.where().equals("The Mist, Dwarven Mines"));
		check("drops, best first", g.drops().get(0).tag().equals("PLASMA") && g.requirements().get(0).target() == 1);
		check("event note", cofl.tasks().get(1).note().contains("Jerry") && cofl.tasks().get(1).category().equals("Other"));
		check("a price for drops nothing else prices", cofl.dropPrice("SORROW") == 500_000 && Double.isNaN(cofl.dropPrice("DIRT")));
		Cofl offline = new Cofl();
		offline.readTasks(cache);
		check("the saved list is there next time", offline.tasks().size() == 2 && offline.tasksAt() > 0);

		answers.put("/tasks/ruby-mining/setups", """
				{"slug":"ruby-mining","locked":true,"baseline":{"locked":false,"name":"Starter","tier":"baseline","coinsPerHour":11708632,"items":[{"slot":"tool","itemTag":"GEMSTONE_DRILL_1","itemName":"Drill","reason":"why"}]},
				"setups":[{"locked":true,"name":"Mid","tier":"mid","items":[{"slot":"helmet","itemTag":"SORROW_HELMET"}],"sources":["https://x"]},{"locked":true,"tier":"endgame"}]}""");
		check("not loaded yet", cofl.setups("ruby-mining") == null);
		cofl.loadSetups("ruby-mining");
		List<Cofl.Setup> s = cofl.setups("ruby-mining");
		check("gear levels; the premium one has no rate, the empty one is dropped", s.size() == 2 && s.get(0).coinsPerHour() == 11_708_632 && Double.isNaN(s.get(1).coinsPerHour()) && s.get(1).items().get(0).tag().equals("SORROW_HELMET"));
		cofl.loadSetups("nothing");
		int n = calls.get();
		cofl.loadSetups("nothing");
		check("no gear levels: remembered, not asked again", cofl.setups("nothing").isEmpty() && calls.get() == n);

		// ---- trouble
		status.set(429);
		try {
			cofl.loadSpreads();
			check("too many requests fails", false);
		} catch (java.io.IOException e) {
			check("too many requests fails", true);
		}
		n = calls.get();
		try {
			cofl.loadSpreads();
		} catch (java.io.IOException ignored) {
		}
		check("then it stays quiet for a while", cofl.paused() && calls.get() == n);
		check("and keeps what it had", cofl.manipulated().size() == 1 && cofl.tasks().size() == 2);
		Cofl.base = "";
		check("off means off", !new Cofl().enabled());
		srv.stop(0);
		System.exit(failed == 0 ? 0 : 1);
	}
}
