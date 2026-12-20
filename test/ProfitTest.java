package dev.sbflipper.core;

import java.nio.file.Files;
import java.nio.file.Path;

/** Unit tests for ProfitTracker. Run: java -cp ... dev.sbflipper.core.ProfitTest */
public class ProfitTest {
	static int failures = 0;

	static void check(boolean ok, String what) {
		System.out.println((ok ? "  PASS " : "  FAIL ") + what);
		if (!ok) failures++;
	}

	static boolean near(double a, double b) {
		return Math.abs(a - b) < 0.01;
	}

	public static void main(String[] args) throws Exception {
		long t = 1_800_000_000_000L;
		ProfitTracker p = new ProfitTracker();

		check(p.onChat("§aYou have 5 new messages", t) == null, "unrelated message ignored");

		p.noteIntent("Aspect of the End", 200_000, t);
		var e = p.onChat("§eYou purchased §r§aAspect of the End §r§efor §r§6200,000 coins§r§e!", t + 1000);
		check(e != null && e.kind().equals("buy") && near(e.coins(), 200_000), "AH buy parsed (colour codes stripped)");
		check(p.open().size() == 1 && p.open().get(0).viaFlipper, "AH buy matched to the snipe it came from");

		e = p.onChat("You collected 300,000 coins from selling Aspect of the End to [MVP+] Bob in an auction!", t + 600_000);
		check(e != null && e.completed() != null, "AH sale collected -> completed flip");
		check(e != null && near(e.completed().profit, 300_000 - 3_000 - 200_000), "AH profit = collected - est. 1% listing fee - cost: " + (e == null ? 0 : e.completed().profit));
		check(e != null && e.completed().viaFlipper, "flip tagged as via flipper");
		check(p.open().isEmpty(), "lot used up");

		e = p.onChat("[Bazaar] Claimed 64x Enchanted Diamond worth 83,206 coins bought for 1,300.1 each!", t + 700_000);
		check(e != null && e.kind().equals("buy") && near(e.qty(), 64), "bazaar buy order claim parsed");
		e = p.onChat("[Bazaar] Claimed 88,710 coins from selling 64x Enchanted Diamond at 1,399.9 each!", t + 900_000);
		check(e != null && e.completed() != null && near(e.completed().profit, 88_710 - 83_206), "bazaar sell offer claim -> profit 5,504");
		check(e != null && !e.completed().viaFlipper, "not tagged without a matching intent");

		p.onChat("§6[Bazaar] §r§7Bought §r§a10§r§7x §r§fSand§r§7 for §r§660 coins§r§7!", t + 1_000_000);
		e = p.onChat("[Bazaar] Sold 15x Sand for 87 coins!", t + 1_100_000);
		check(e != null && e.completed() != null && near(e.completed().qty, 10) && near(e.completed().profit, 87 * 10 / 15.0 - 60), "partial match: 10 of 15 sold had a cost");
		check(near(p.summary(t).untrackedSales(), 87 * 5 / 15.0), "the other 5 count as untracked sales");

		e = p.onChat("You collected 9,900,000 coins from selling Juju Shortbow in an auction!", t + 1_200_000);
		check(e != null && e.completed() == null && near(p.summary(t).untrackedSales(), 29 + 9_900_000), "sale with no recorded buy: untracked, no profit");
		check(near(ProfitTracker.estimatedListingFee(9_900_000), 200_000), "fee estimate: 9.9M collected = 10M gross, 2% fee");

		e = p.onChat("[Bazaar] Claimed 5,000 coins from selling Enchanted Cocoa Beans at 500 each!", t + 1_300_000);
		check(e != null && near(e.qty(), 10), "sell offer claim without amount: qty from coins / each");

		p.tickActive(30 * 60_000L);
		var s = p.summary(t + 1_300_000);
		double expected = 97_000 + 5_504 + (87 * 10 / 15.0 - 60);
		check(near(s.sessionProfit(), expected) && s.sessionFlips() == 3, "session profit and flip count: " + s.sessionProfit());
		check(near(s.perHour(), expected * 2), "money/hr over 30 active minutes = 2x profit");
		check(near(s.sessionViaFlipper(), 97_000), "profit from flipper picks tracked separately");
		check(near(s.allTime(), expected) && s.allTimeFlips() == 3, "all-time totals");

		Path dir = Files.createTempDirectory("pt");
		Path f = dir.resolve("profits.json");
		p.onChat("You purchased Hyperion for 600,000,000 coins!", t + 1_400_000);
		p.saveIfDirty(f);
		ProfitTracker q = new ProfitTracker();
		q.load(f);
		var s2 = q.summary(t);
		check(near(s2.allTime(), expected) && s2.allTimeFlips() == 3 && s2.sessionFlips() == 0, "saved: all-time kept, session starts fresh");
		check(q.open().size() == 1 && q.open().get(0).item.equals("Hyperion"), "open lots survive a restart");
		e = q.onChat("You collected 693,000,000 coins from selling Hyperion to Steve in an auction!", t + 2_000_000);
		check(e != null && e.completed() != null && near(e.completed().profit, 693_000_000 - 700_000_000 * 0.025 - 600_000_000), "sold after restart, 2.5% fee above 100M");
		check(q.recent(5).size() == 4, "history keeps finished flips");

		System.out.println(failures == 0 ? "ALL PASSED" : failures + " FAILED");
		System.exit(failures == 0 ? 0 : 1);
	}
}
