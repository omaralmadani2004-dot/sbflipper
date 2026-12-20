package dev.sbflipper.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpServer;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.GZIPOutputStream;

/** Auction prices stay right: clean prices, sales counted once, collectible variants, missing pages. No arguments. */
public class PricingTest {
	static int fails;
	static void check(boolean ok, String what) { System.out.println((ok ? "ok   " : "FAIL ") + what); if (!ok) fails++; }

	static volatile JsonArray[] pages;
	static volatile JsonArray ended = new JsonArray();
	static volatile int failPage = -1;
	static final AtomicInteger failuresLeft = new AtomicInteger();

	/** An item with potato books (the only upgrade used here) as Hypixel's gzipped NBT. */
	static String item(String id, int potatoBooks) throws Exception {
		ByteArrayOutputStream bos = new ByteArrayOutputStream();
		try (DataOutputStream o = new DataOutputStream(new GZIPOutputStream(bos))) {
			o.writeByte(10); o.writeUTF("");
			o.writeByte(9); o.writeUTF("i"); o.writeByte(10); o.writeInt(1);
			o.writeByte(10); o.writeUTF("tag");
			o.writeByte(10); o.writeUTF("ExtraAttributes");
			o.writeByte(8); o.writeUTF("id"); o.writeUTF(id);
			if (potatoBooks > 0) { o.writeByte(3); o.writeUTF("hot_potato_count"); o.writeInt(potatoBooks); }
			for (int i = 0; i < 4; i++) o.writeByte(0);
		}
		return Base64.getEncoder().encodeToString(bos.toByteArray());
	}

	static JsonObject auction(String uuid, String id, double price, int books, boolean sold) throws Exception {
		JsonObject a = new JsonObject();
		a.addProperty(sold ? "auction_id" : "uuid", uuid);
		a.addProperty(sold ? "price" : "starting_bid", price);
		a.addProperty("bin", true);
		a.addProperty("item_bytes", item(id, books));
		if (!sold) { a.addProperty("item_name", id); a.addProperty("tier", "RARE"); a.addProperty("start", 1L); a.addProperty("end", Long.MAX_VALUE); }
		return a;
	}

	static JsonArray list(JsonObject... os) { JsonArray r = new JsonArray(); for (JsonObject o : os) r.add(o); return r; }

	public static void main(String[] args) throws Exception {
		HttpServer srv = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		srv.createContext("/", ex -> {
			JsonObject r = new JsonObject();
			int code = 200;
			if (ex.getRequestURI().getPath().endsWith("auctions_ended")) r.add("auctions", ended);
			else {
				int p = Integer.parseInt(ex.getRequestURI().getQuery().replace("page=", ""));
				if (p == failPage && failuresLeft.getAndDecrement() > 0) code = 503;
				r.addProperty("totalPages", pages.length);
				r.add("auctions", pages[p]);
			}
			byte[] b = r.toString().getBytes(StandardCharsets.UTF_8);
			ex.sendResponseHeaders(code, b.length);
			ex.getResponseBody().write(b);
			ex.close();
		});
		srv.start();
		Http.hypixelBase = "http://127.0.0.1:" + srv.getAddress().getPort();
		Cofl.base = "";

		// 10 potato books = 10 x 8.33M x 0.6 = 50M of upgrades
		Bazaar bz = new Bazaar(Map.of("HOT_POTATO_BOOK", new Bazaar.Product("HOT_POTATO_BOOK", 50e6 / 6, 51e6 / 6, 1e6, 1e6, 10, 10)), 0);
		UpgradeValuator v = new UpgradeValuator(bz, Map.of(), null, null, 1);

		// one underpriced copy must not turn upgraded listings into expensive "clean" ones
		pages = new JsonArray[]{list(auction("a1", "STAFF", 20e6, 0, false), auction("a2", "STAFF", 150e6, 10, false),
				auction("a3", "STAFF", 152e6, 10, false), auction("a4", "STAFF", 154e6, 10, false))};
		AuctionIndex ix = new AuctionIndex();
		ix.fullScan();
		ix.recomputeStats(v);
		AuctionIndex.Listing snipe = ix.listings().stream().filter(l -> l.uuid().equals("a1")).findFirst().orElseThrow();
		FlipConfig cfg = new FlipConfig();
		cfg.budget = 1e9;
		AuctionFlipper.Flip f = AuctionFlipper.evaluate(snipe, ix.stats().get("STAFF"), Double.NaN, 0, v, cfg);
		check(f != null && Math.abs(f.value() - 100e6) < 1, "20M snipe among 150M copies with 50M of upgrades is worth 100M, not 140M: " + (f == null ? null : f.value()));

		// sales: counted once, and mostly-upgrade sales don't set the clean price
		ended = list(auction("s1", "STAFF", 100e6, 0, true), auction("s2", "STAFF", 150e6, 10, true), auction("s3", "STAFF", 60e6, 10, true));
		List<AuctionIndex.Sold> sold = ix.pollEnded(v);
		check(sold.size() == 3, "three sales seen");
		check(Math.abs(sold.get(1).cleanPrice() - 100e6) < 1, "150M sale with 50M of upgrades = 100M clean");
		check(Double.isNaN(sold.get(2).cleanPrice()), "sale that is mostly upgrades gives no clean price");
		check(ix.pollEnded(v).isEmpty() && ix.salesCount("STAFF") == 2, "the same ended batch again is not counted twice");
		PriceHistory h = new PriceHistory();
		for (AuctionIndex.Sold s : sold) h.recordSalePrice(s.key(), s.cleanPrice(), 1000);
		check(h.saleCount("STAFF", 1000) == 2, "unknown clean prices are not saved");

		// missing pages
		pages = new JsonArray[]{list(auction("b1", "HAT", 5e6, 0, false)), list(auction("b2", "HAT", 1e6, 0, false)),
				list(), list(), list(), list()};
		AuctionIndex ix2 = new AuctionIndex();
		failPage = 1; failuresLeft.set(1);
		check(ix2.fullScan() == 2, "a page that fails once is fetched again");
		failuresLeft.set(100);
		check(ix2.fullScan() == 2, "a page that keeps failing keeps its known listings");
		ended = list(auction("b2", "HAT", 1e6, 0, true));
		ix2.pollEnded(v);
		check(ix2.fullScan() == 1, "but not ones that were sold");
		srv.stop(0);

		// variants
		check(key("NEW_YEAR_CAKE", Map.of("new_years_cake", 1)).equals("NEW_YEAR_CAKE:new_years_cake=1"), "cakes priced per year");
		check(!key("PARTY_HAT_CRAB", Map.of("party_hat_color", "red")).equals(key("PARTY_HAT_CRAB", Map.of("party_hat_color", "black"))), "party hats priced per colour");
		check(!key("ABICASE", Map.of("model", "REZAR")).equals(key("ABICASE", Map.of("model", "SUMSUNG_1"))), "Abicases priced per model");
		check(key("NECRONS_LADDER", Map.of()).equals("NECRONS_LADDER") && key("NECRONS_LADDER", Map.of("handles_found", 3)).endsWith("=3"), "Necron's Ladder priced per handle count");
		check(key("MIDAS_SWORD", Map.of("winning_bid", 7_220_000)).equals("MIDAS_SWORD") && key("MIDAS_SWORD", Map.of("winning_bid", 250_520_000)).equals("MIDAS_SWORD:bid=250M")
				&& key("STARRED_MIDAS_STAFF", Map.of("winning_bid", 100_000_000, "additional_coins", 150_000_000)).endsWith("bid=250M"), "Midas weapons priced by bid");
		check(key("HYPERION", Map.of("upgrade_level", 5, "hot_potato_count", 10)).equals("HYPERION"), "upgrades still don't change the key");
		check(key("NECRONS_LADDER", Map.of("raffle_year", 500)).equals("NECRONS_LADDER"), "where an item was won does not change its key");

		System.out.println(fails == 0 ? "ALL PASSED" : fails + " FAILED");
		System.exit(fails == 0 ? 0 : 1);
	}

	static String key(String id, Map<String, Object> extra) { return ItemNbt.buildKey(id, extra, null, id, 1); }
}
