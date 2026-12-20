package dev.sbflipper.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/** Auction filters, what the settings hide, and the optional AI helper (against a fake Ollama). No arguments. */
public class FilterTest {
	static int fails;
	static void check(boolean ok, String what) { System.out.println((ok ? "ok   " : "FAIL ") + what); if (!ok) fails++; }

	static AuctionIndex.Listing listing(String id, String key, String tier, Upgrade... up) {
		return new AuctionIndex.Listing("u", key, id, id, tier, 1, 0, 0, 1, List.of(up));
	}

	static boolean is(AuctionIndex.Listing l, AhFilter.Type... want) {
		Map<String, String> cats = Map.of("HYPERION", "SWORD", "TITANIUM_DRILL_4", "DRILL", "SHADOW_ASSASSIN_HELMET", "HELMET", "MOLTEN_CLOAK", "CLOAK",
				"NEW_YEAR_CAKE", "NONE", "SPEED_TALISMAN", "ACCESSORY");
		var t = AhFilter.typesOf(l, cats);
		return t.size() == want.length + 1 && t.contains(AhFilter.Type.ALL) && t.containsAll(List.of(want));
	}

	/** One BIN auction for each price. */
	static void add(JsonArray page, String id, String tier, double... prices) throws Exception {
		for (double p : prices) {
			JsonObject a = PricingTest.auction(id + "-" + page.size(), id, p, 0, false);
			a.addProperty("tier", tier);
			page.add(a);
		}
	}

	static AuctionFlipper.Scan scan(AuctionIndex idx, FlipConfig cfg) {
		return AuctionFlipper.scan(idx, null, cfg, null, Map.of("CHEAP_SWORD", "SWORD", "BIG_SWORD", "SWORD", "SMALL_HELMET", "HELMET"));
	}

	public static void main(String[] args) throws Exception {
		// kinds
		check(is(listing("HYPERION", "HYPERION", "LEGENDARY"), AhFilter.Type.WEAPONS), "a Hyperion is a weapon");
		check(is(listing("HYPERION", "HYPERION:shiny", "LEGENDARY"), AhFilter.Type.WEAPONS, AhFilter.Type.SPECIAL), "a shiny one is also special");
		check(is(listing("SHADOW_ASSASSIN_HELMET", "SHADOW_ASSASSIN_HELMET:skin=X", "EPIC"), AhFilter.Type.ARMOR, AhFilter.Type.SPECIAL), "a skinned helmet: armor and special");
		check(is(listing("PET", "PET:ENDER_DRAGON:LEGENDARY:100", "LEGENDARY"), AhFilter.Type.PETS), "pets");
		check(is(listing("DYE_AQUAMARINE", "DYE_AQUAMARINE", "LEGENDARY"), AhFilter.Type.COSMETICS) && is(listing("RUNE", "RUNE:BLOOD:3", "RARE"), AhFilter.Type.COSMETICS), "dyes and runes are cosmetics");
		check(is(listing("NEW_YEAR_CAKE", "NEW_YEAR_CAKE:new_years_cake=1", "SPECIAL"), AhFilter.Type.OTHER, AhFilter.Type.SPECIAL), "New Year cakes are special");
		check(is(listing("X", "X", "VERY SPECIAL"), AhFilter.Type.OTHER, AhFilter.Type.SPECIAL), "Very Special rarity is special, with a space or not");
		check(is(listing("TITANIUM_DRILL_4", "TITANIUM_DRILL_4", "EPIC"), AhFilter.Type.TOOLS) && is(listing("MOLTEN_CLOAK", "MOLTEN_CLOAK", "EPIC"), AhFilter.Type.EQUIPMENT)
				&& is(listing("SPEED_TALISMAN", "SPEED_TALISMAN", "COMMON"), AhFilter.Type.ACCESSORIES) && is(listing("ENCHANTED_BOOK", "ENCHANTED_BOOK:ultimate_wise:5", "RARE"), AhFilter.Type.BOOKS), "tools, equipment, accessories, books");
		check(AhFilter.typesOf(listing("HYPERION", "HYPERION", null), null).contains(AhFilter.Type.OTHER), "item data not loaded yet: no crash");

		// the list, on a made-up auction house
		JsonArray page = new JsonArray();
		add(page, "CHEAP_SWORD", "EPIC", 1_000_000, 3_000_000, 3_050_000, 3_100_000, 3_150_000);          // ~2M profit
		add(page, "SMALL_HELMET", "RARE", 500_000, 800_000, 810_000, 820_000, 830_000);                   // ~290k profit
		add(page, "BIG_SWORD", "LEGENDARY", 50_000_000, 80_000_000, 81_000_000, 82_000_000, 83_000_000);  // ~29M profit, 50M price
		add(page, "DYE_TEST", "LEGENDARY", 2_000_000, 5_000_000, 5_050_000, 5_100_000, 5_150_000);        // cosmetic
		HttpServer srv = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		srv.createContext("/v2/skyblock", ex -> {
			JsonObject r = new JsonObject();
			r.addProperty("success", true);
			r.addProperty("totalPages", 1);
			r.addProperty("lastUpdated", 1);
			r.add("auctions", page);
			byte[] b = r.toString().getBytes(StandardCharsets.UTF_8);
			ex.sendResponseHeaders(200, b.length);
			ex.getResponseBody().write(b);
			ex.close();
		});
		AtomicReference<String> asked = new AtomicReference<>(), reply = new AtomicReference<>();
		int[] code = {200};
		srv.createContext("/api", ex -> {
			asked.set(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
			byte[] b = reply.get().getBytes(StandardCharsets.UTF_8);
			ex.sendResponseHeaders(code[0], b.length);
			ex.getResponseBody().write(b);
			ex.close();
		});
		srv.start();
		String base = "http://127.0.0.1:" + srv.getAddress().getPort();
		Http.hypixelBase = base;
		Cofl.base = "";
		AuctionIndex idx = new AuctionIndex();
		idx.fullScan();
		idx.recomputeStats(null);
		idx.recomputeStats(null);
		FlipConfig cfg = new FlipConfig();
		cfg.budget = 10_000_000;
		cfg.minProfit = 1_000_000;
		cfg.ahMinProfit = 1_000_000;
		cfg.hideCosmetics = true;
		var s = scan(idx, cfg);
		check(s.flips().size() == 1 && s.flips().get(0).listing().id().equals("CHEAP_SWORD"), "1M min profit, 10M budget: one flip " + s.flips().size());
		check(s.hidden().equals(Map.of(AuctionFlipper.Reason.MIN_PROFIT, 1, AuctionFlipper.Reason.BUDGET, 1, AuctionFlipper.Reason.HIDDEN, 1)), "says what hides the other three " + s.hidden());
		cfg.ahMinProfit = 100_000;
		check(scan(idx, cfg).flips().size() == 2 && AuctionFlipper.find(idx, null, cfg, null).size() == 1, "the list's own min profit doesn't change the general one");
		cfg.ahType = "COSMETICS";
		check(scan(idx, cfg).flips().size() == 1, "picking Cosmetics shows them even with Hide cosmetics on");
		cfg.hidden.add("dye_test");
		check(scan(idx, cfg).flips().isEmpty(), "but items you hid yourself stay hidden");
		cfg.ahType = "WEAPONS";
		check(scan(idx, cfg).flips().size() == 1 && scan(idx, cfg).hidden().equals(Map.of(AuctionFlipper.Reason.BUDGET, 1)), "Weapons: only weapons, also in the hidden count");
		cfg.ahType = "ALL";
		cfg.ahTier = "RARE";
		check(scan(idx, cfg).flips().size() == 1 && scan(idx, cfg).flips().get(0).listing().id().equals("SMALL_HELMET"), "rarity filter");
		cfg.ahTier = "ANY";
		cfg.ahState = "UPGRADED";
		check(scan(idx, cfg).flips().isEmpty(), "Upgraded hides clean items");
		Path dir = Files.createTempDirectory("filter");
		Files.writeString(dir.resolve("config.json"), "{\"ahType\":\"NOPE\",\"ahTier\":\"NOPE\",\"ahState\":null,\"minProfit\":1000000}");
		FlipConfig old = FlipConfig.load(dir.resolve("config.json"));
		check(old.ahType.equals("ALL") && old.ahTier.equals("ANY") && old.ahState.equals("ANY") && old.ahMinProfit == 100_000 && old.minProfit == 1_000_000, "old or damaged config: filters off, your min profit kept");

		// AI helper
		MarketAdvisor.base = base;
		String key = "qwen2.5:14b";
		MarketAdvisor.Market m = new MarketAdvisor.Market();
		m.add("auction", "Cheap Sword", 1e6, 2e6, "viewauction abc", null, "avg7", Double.NaN, "spike", false);
		m.add("method", "Pests", Double.NaN, Double.NaN, null, "pest");
		JsonObject market = m.json(1e7, "Finnegan");
		check(!market.toString().contains("NaN") && !market.toString().contains("avg7") && market.getAsJsonArray("auction").get(0).getAsJsonObject().get("ref").getAsString().equals("auction-1"), "unknown numbers are left out");
		reply.set(answer("{\\\"summary\\\":\\\"Two  good\\\\nones\\\",\\\"picks\\\":[" + pick("method-1") + "," + pick("auction-99") + "," + pick("auction-1") + "," + pick("auction-1") + "]}", "stop"));
		MarketAdvisor.Advice a = MarketAdvisor.ask(key, market, m.candidates);
		check(a.summary().equals("Two good ones") && a.picks().size() == 2, "picks not on the list, and repeats, are dropped " + a.picks().size());
		check("viewauction abc".equals(a.picks().get(1).item().command()) && a.picks().get(1).item().profit() == 2e6, "prices and the click come from the mod's own list");
		MarketAdvisor.Candidate risky = a.picks().get(1).item();
		check(risky.confidence().equals("low") && risky.warnings().size() == 2 && market.toString().contains("no real sales seen"), "confidence and warnings come from the data, and the AI sees them " + risky.warnings());
		MarketAdvisor.Market safe = new MarketAdvisor.Market();
		safe.add("auction", "Good", 5e6, 1e6, "viewauction x", null, "value", 6.2e6, "evidence", "sales", "sales_per_day", 12);
		MarketAdvisor.Candidate good = safe.candidates.get("auction-1");
		check(good.confidence().equals("high") && good.action().contains("5.0M") && good.action().contains("6.2M"), "a proven, fast seller is high: " + good.action());
		JsonObject body = JsonParser.parseString(asked.get()).getAsJsonObject();
		check(a.model().equals(key) && body.get("model").getAsString().equals(key) && !body.get("stream").getAsBoolean() && body.get("keep_alive").getAsInt() == 0, "request shape; the model is unloaded afterwards");
		String refs = body.getAsJsonObject("format").getAsJsonObject("properties").getAsJsonObject("picks").getAsJsonObject("items").getAsJsonObject("properties").getAsJsonObject("ref").get("enum").toString();
		check(refs.equals("[\"auction-1\",\"method-1\"]"), "only entries on the list can be picked " + refs);
		for (int i = 0; i < 400; i++) m.add("bazaar", "Some Enchanted Item " + i, 123456.7, 12345.6, "bz x", null, "items_per_hour", 12345);
		JsonObject big = m.json(1e7, null), bigBody = MarketAdvisor.requestBody(key, big, m.candidates);
		check(bigBody.getAsJsonObject("options").get("num_ctx").getAsInt() > big.toString().length() / 3 + 2500, "a longer list gets a bigger context, so nothing is cut off");
		for (int c : new int[]{404, 500}) {
			code[0] = c;
			reply.set("{\"error\":{\"message\":\"" + key + "\"}}");
			String msg = error(key, market, m);
			check(msg != null && !msg.contains("{"), "HTTP " + c + ": " + msg);
		}
		code[0] = 200;
		for (String stop : new String[]{"length"}) {
			reply.set(answer("", stop));
			check(error(key, market, m) != null, stop + ": " + error(key, market, m));
		}
		reply.set(answer("not json", "stop"));
		check(error(key, market, m) != null, "unreadable answer: a message, not a crash");
		FlipperService svc = new FlipperService(cfg, dir, new FlipperService.Listener() { public void onAhFlip(AuctionFlipper.Flip f) {} public void onNotice(String x, boolean e) {} });
		code[0] = 200;
		reply.set("{\"models\":[{\"name\":\"llama3.1:8b\",\"capabilities\":[\"completion\"]},{\"name\":\"embedder\",\"capabilities\":[\"embedding\"]},{\"name\":\"big:cloud\"},{\"name\":\"far\",\"remote_host\":\"https://ollama.com\"},{\"name\":\"qwen2.5:14b\"}]}");
		check(!svc.aiChecked() && svc.aiModel() == null, "nothing known before the first check");
		svc.checkAi().get();
		check(svc.aiRunning() && MarketAdvisor.models().equals(List.of("llama3.1:8b", "qwen2.5:14b")), "cloud models (they'd send data away) and ones that can't chat are left out");
		check("qwen2.5:14b".equals(svc.aiModel()), "Qwen is picked by default");
		svc.nextAiModel(1);
		check("llama3.1:8b".equals(svc.aiModel()) && FlipConfig.load(dir.resolve("config.json")).aiModel.equals("llama3.1:8b"), "your choice of model is saved");
		asked.set(null);
		svc.askAi();
		check(asked.get() == null && !svc.aiAsking() && svc.aiError() != null, "no prices yet: the AI isn't started");
		MarketAdvisor.base = "http://127.0.0.1:1";
		check(error(key, market, m).contains("isn't running"), "Ollama off: " + error(key, market, m));
		svc.checkAi().get();
		check(svc.aiChecked() && !svc.aiRunning() && svc.aiModel() == null, "Ollama off: noticed by the check");

		srv.stop(0);
		System.out.println(fails == 0 ? "ALL PASSED" : fails + " FAILED");
		System.exit(fails == 0 ? 0 : 1);
	}

	static String error(String key, JsonObject market, MarketAdvisor.Market m) throws Exception {
		try {
			MarketAdvisor.ask(key, market, m.candidates);
			return null;
		} catch (MarketAdvisor.AdvisorException e) {
			return e.getMessage();
		}
	}

	static String pick(String ref) {
		return "{\\\"ref\\\":\\\"" + ref + "\\\",\\\"why\\\":\\\"b\\\"}";
	}

	static String answer(String json, String stop) {
		return "{\"model\":\"x\",\"done\":true,\"done_reason\":\"" + stop + "\",\"message\":{\"role\":\"assistant\",\"content\":\"" + json + "\"}}";
	}
}
