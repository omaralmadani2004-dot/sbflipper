package dev.sbflipper.core;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** Unit tests: price history, sell speed, order tracker, filters, purse budget, Derpy fees, CSV export. */
public class FeaturesTest {
	static int failures = 0;

	static void check(boolean ok, String what) {
		System.out.println((ok ? "  PASS " : "  FAIL ") + what);
		if (!ok) failures++;
	}

	static boolean near(double a, double b) {
		return Math.abs(a - b) < 0.01 * Math.max(1, Math.abs(b) / 100);
	}

	static Bazaar bz(String id, double order, double offer, double week) {
		return new Bazaar(Map.of(id, new Bazaar.Product(id, order, offer, week, week, 5, 5)), 0);
	}

	public static void main(String[] a) throws Exception {
		long h = 3_600_000L;
		long real = System.currentTimeMillis();
		long t0 = (real - 49 * h) - ((real - 49 * h) % (2 * h)); // bucket-aligned, ending around now

		System.out.println("== price history");
		PriceHistory ph = new PriceHistory();
		for (int i = 0; i < 48; i++) ph.recordBazaar(bz("X", 90, 100, 1e6), t0 + i * h); // 2 days at 100
		long now = real;
		ph.recordBazaar(bz("X", 90, 160, 1e6), now);
		check(near(ph.bzSellAvg("X", 168, t0 + 47 * h), 100), "7-day average from 2h buckets: " + ph.bzSellAvg("X", 168, t0 + 47 * h));
		check(ph.bzCoverage("X", now) >= 48, "coverage hours: " + ph.bzCoverage("X", now));
		check(PriceHistory.isSpike(160, 100, 48, 40) && !PriceHistory.isSpike(130, 100, 48, 40) && !PriceHistory.isSpike(500, 100, 4, 40), "spike: 60% over avg flags, 30% doesn't, <6h data never flags");

		FlipConfig cfg = new FlipConfig();
		cfg.minWeeklyVolume = 1000;
		cfg.maxMarginPercent = 1000;
		Bazaar spiky = bz("X", 90, 160, 1e6);
		check(BazaarFlipper.find(spiky, cfg, ph, id -> id).isEmpty(), "bazaar flip on a spiked sell price is hidden");
		cfg.hideSpikes = false;
		var flips = BazaarFlipper.find(spiky, cfg, ph, id -> id);
		check(flips.size() == 1 && flips.get(0).spike() && near(flips.get(0).avg7Sell(), ph.bzSellAvg("X", 168, System.currentTimeMillis())), "...or tagged SPIKE when hiding is off");
		cfg.hideSpikes = true;

		System.out.println("== sell speed");
		PriceHistory sp = new PriceHistory();
		long n2 = System.currentTimeMillis();
		for (int i = 0; i < 120; i++) sp.recordPoll(n2 - (120 - i) * 60_000L); // watched 2 hours
		for (int i = 0; i < 10; i++) sp.recordSale("HYPERION", n2 - i * 600_000L);
		check(near(sp.salesPerDay("HYPERION", n2), 10 / 2.0 * 24), "10 sales in 2 watched hours = 120/day: " + sp.salesPerDay("HYPERION", n2));
		check(sp.salesPerDay("NOPE", n2) == 0 && Double.isNaN(new PriceHistory().salesPerDay("X", n2)), "unknown key 0/day; under 1h watched = no estimate");

		Path dir = Files.createTempDirectory("feat");
		ph.saveIfDirty(dir.resolve("history.json.gz"));
		PriceHistory loaded = new PriceHistory();
		loaded.load(dir.resolve("history.json.gz"));
		check(near(loaded.bzSellAvg("X", 168, t0 + 47 * h), 100), "history survives a restart (gzipped, " + Files.size(dir.resolve("history.json.gz")) + " bytes)");

		System.out.println("== orders");
		OrderTracker ot = new OrderTracker();
		ot.onChat("§6[Bazaar] §r§7Buy Order Setup! §r§a64§r§7x §r§fEnchanted Diamond §r§7for §r§683,206 coins§r§7.", 0.0125, n2);
		check(ot.orders().size() == 1 && ot.orders().get(0).buy && near(ot.orders().get(0).unitPrice, 83_206 / 64.0), "buy order setup parsed");
		var alerts = ot.check(bz("ENCHANTED_DIAMOND", 1301, 1400, 1e5), n -> "ENCHANTED_DIAMOND");
		check(alerts.size() == 1 && alerts.get(0).title().startsWith("Outbid"), "outbid alert when a higher buy order appears");
		check(ot.check(bz("ENCHANTED_DIAMOND", 1301, 1400, 1e5), n -> "ENCHANTED_DIAMOND").isEmpty() && ot.outbidCount() == 1, "no repeat alert while still outbid");
		ot.check(bz("ENCHANTED_DIAMOND", 1300.1, 1400, 1e5), n -> "ENCHANTED_DIAMOND");
		check(ot.orders().get(0).status == OrderTracker.Status.TOP, "back on top when yours is the best again");
		ot.onChat("[Bazaar] Sell Offer Setup! 64x Enchanted Diamond for 88,480 coins.", 0.0125, n2);
		var sell = ot.orders().stream().filter(o -> !o.buy).findFirst().orElseThrow();
		check(near(sell.unitPrice, 88_480 / 64.0 / 0.9875), "sell offer price = quoted coins / qty / (1 - tax): " + sell.unitPrice);
		alerts = ot.check(bz("ENCHANTED_DIAMOND", 1300.1, 1399, 1e5), n -> "ENCHANTED_DIAMOND");
		check(alerts.size() == 1 && alerts.get(0).title().startsWith("Undercut"), "undercut alert for the sell offer");
		ot.onChat("[Bazaar] Your Buy Order for 64x Enchanted Diamond was filled!", 0.0125, n2);
		check(ot.orders().stream().anyMatch(o -> o.buy && o.status == OrderTracker.Status.FILLED), "filled message marks the order");
		ot.onChat("[Bazaar] Claimed 64x Enchanted Diamond worth 83,206 coins bought for 1,300.1 each!", 0.0125, n2);
		check(ot.orders().stream().noneMatch(o -> o.buy), "claiming it removes the order");
		ot.onChat("[Bazaar] Cancelled! Refunded 64x Enchanted Diamond from cancelling Sell Offer!", 0.0125, n2);
		check(ot.orders().isEmpty(), "cancelled sell offer removed");

		System.out.println("== filters, purse, fees");
		FlipConfig f = new FlipConfig();
		f.hidden.add("aspect of the end");
		check(!f.allowed("ASPECT_OF_THE_END", "Aspect of the End") && f.allowed("HYPERION", "Hyperion"), "hidden item filtered");
		check(!f.allowed("PET_SKIN_ENDERMAN", "Enderman Skin") && f.allowed("PET:BAT:RARE:low", "Bat"), "cosmetics hidden by default, pets shown");
		f.hidePets = true;
		f.hideBooks = true;
		check(!f.allowed("PET:BAT:RARE:low", "Bat") && !f.allowed("ENCHANTED_BOOK:sharpness:6", "Enchanted Book") && !f.allowed("ENCHANTMENT_SHARPNESS_6", null), "pets and books can be hidden");
		f.budget = 50_000_000;
		f.purse = 12_000_000;
		check(f.effectiveBudget() == 50_000_000, "purse ignored unless switched on");
		f.budgetFromPurse = true;
		check(f.effectiveBudget() == 12_000_000, "budget capped at purse");
		AuctionFlipper.claimTaxMultiplier = 4;
		check(near(AuctionFlipper.ahFee(5_000_000), 0.05) && near(AuctionFlipper.ahFee(500_000), 0.01), "Derpy: claim tax 4% above 1M, no change below");
		AuctionFlipper.claimTaxMultiplier = 1;

		System.out.println("== profit chart and CSV");
		ProfitTracker pt = new ProfitTracker();
		pt.onChat("You purchased Aspect of the End for 200,000 coins!", n2);
		pt.onChat("You collected 300,000 coins from selling Aspect of the End, in an auction!", n2 + 1000);
		pt.onChat("You collected 300,000 coins from selling Aspect of the End to Bob in an auction!", n2 + 2000);
		List<Map.Entry<String, Double>> days = pt.daily(14, n2 + 3000);
		check(days.size() == 14 && near(days.get(13).getValue(), 97_000), "daily series: 14 days, today = 97k");
		pt.exportCsv(dir.resolve("profits.csv"));
		String csv = Files.readString(dir.resolve("profits.csv"));
		check(csv.startsWith("sold_at,item,qty") && csv.contains("Aspect of the End,1,AH,AH,200000,300000,3000,97000,false"), "CSV export has the flip");

		// snipe alerts use their own minimum profit
		{
			FlipConfig sc = new FlipConfig();
			sc.hidden = new java.util.ArrayList<>();
			sc.minProfit = 50_000; sc.minAhProfitPercent = 1; sc.minListings = 1; sc.requireEvidence = false;
			AuctionIndex.Listing cheap = new AuctionIndex.Listing("u1", "AOTE", "ASPECT_OF_THE_END", "Aspect of the End", "RARE", 300_000, 0, 0, 1, java.util.List.of());
			AuctionIndex.KeyStats ks = new AuctionIndex.KeyStats("AOTE", cheap, cheap, 300_000, 400_000, 2);
			long t = System.currentTimeMillis();
			AuctionFlipper.Flip listFlip = AuctionFlipper.evaluate(cheap, ks, Double.NaN, 0, null, sc, null, t);
			AuctionFlipper.Flip snipeHigh = AuctionFlipper.evaluate(cheap, ks, Double.NaN, 0, null, sc, null, t, 250_000);
			AuctionFlipper.Flip snipeLow = AuctionFlipper.evaluate(cheap, ks, Double.NaN, 0, null, sc, null, t, 10_000);
			check(listFlip != null && snipeHigh == null && snipeLow != null, "snipe threshold: 96k flip lists at 50k min, no alert at 250k snipe min, alerts at 10k");
		}
		// evidence: one overpriced ask can't make the value
		{
			FlipConfig ec = new FlipConfig();
			ec.hidden = new java.util.ArrayList<>();
			ec.minProfit = 10_000; ec.minAhProfitPercent = 1; ec.minListings = 1;
			long t = System.currentTimeMillis();
			java.util.function.Function<double[], AuctionFlipper.Flip> run = prices -> {
				AuctionIndex.Listing self = new AuctionIndex.Listing("me", "PUFFERFISH_HAT", "PUFFERFISH_HAT", "Pufferfish Mask", "UNCOMMON", 5_000_000, 0, 0, 1, java.util.List.of());
				double[] imp = new double[prices.length + 1];
				String[] ids = new String[prices.length + 1];
				imp[0] = 5_000_000; ids[0] = "me";
				for (int i = 0; i < prices.length; i++) { imp[i + 1] = prices[i]; ids[i + 1] = "o" + i; }
				AuctionIndex.KeyStats ks = new AuctionIndex.KeyStats("PUFFERFISH_HAT", self, self, 5_000_000, prices[0], prices.length + 1, imp, ids);
				return AuctionFlipper.evaluate(self, ks, Double.NaN, 0, null, ec, new PriceHistory(), t);
			};
			check(run.apply(new double[]{44e6, 60e6, 90e6}) == null, "evidence: 5M mask vs asks of 44M/60M/90M (no sales) is not a 44M flip");
			check(run.apply(new double[]{44e6}) == null, "evidence: one other listing is not enough");
			AuctionFlipper.Flip ok = run.apply(new double[]{6.5e6, 7e6, 7.2e6, 7.5e6});
			check(ok != null && ok.value() == 6.5e6 && "listings".equals(ok.evidence()), "evidence: asks of 6.5M/7M/7.2M agree -> value 6.5M, marked 'listings'");
			PriceHistory sales = new PriceHistory();
			sales.recordSalePrice("PUFFERFISH_HAT", 5.6e6, t - 3_600_000); sales.recordSalePrice("PUFFERFISH_HAT", 6.0e6, t - 1_800_000); sales.recordSalePrice("PUFFERFISH_HAT", 5.8e6, t - 600_000);
			AuctionIndex.Listing self = new AuctionIndex.Listing("me", "PUFFERFISH_HAT", "PUFFERFISH_HAT", "Pufferfish Mask", "UNCOMMON", 4_000_000, 0, 0, 1, java.util.List.of());
			AuctionIndex.KeyStats ks = new AuctionIndex.KeyStats("PUFFERFISH_HAT", self, self, 4_000_000, 44e6, 4, new double[]{4e6, 44e6, 60e6, 90e6}, new String[]{"me", "a", "b", "c"});
			AuctionFlipper.Flip sold = AuctionFlipper.evaluate(self, ks, Double.NaN, 0, null, ec, sales, t);
			check(sold != null && sold.value() == 5.8e6 && sold.salesSeen() == 3 && "sales".equals(sold.evidence()), "evidence: 3 real sales (~5.8M) beat 44M asks");
		}
		System.out.println(failures == 0 ? "ALL PASSED" : failures + " FAILED");
		System.exit(failures == 0 ? 0 : 1);
	}
}
